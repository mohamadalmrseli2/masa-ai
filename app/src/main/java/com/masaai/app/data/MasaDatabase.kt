package com.masaai.app.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.security.SecureRandom
import kotlinx.serialization.encodeToString

class MasaDatabase(context: Context) : SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {

    init {
        setWriteAheadLoggingEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE models (
                id TEXT PRIMARY KEY,
                json_data TEXT NOT NULL,
                imported_at INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE conversations (
                id TEXT PRIMARY KEY,
                title TEXT NOT NULL,
                model_id TEXT,
                summary_context TEXT NOT NULL DEFAULT '',
                summarized_up_to_message_id TEXT,
                prompt_cache_file TEXT,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE messages (
                id TEXT PRIMARY KEY,
                conversation_id TEXT NOT NULL,
                role TEXT NOT NULL,
                content TEXT NOT NULL,
                thinking_content TEXT NOT NULL DEFAULT '',
                status TEXT NOT NULL,
                attachments_json TEXT NOT NULL DEFAULT '[]',
                model_id TEXT,
                model_name TEXT,
                settings_snapshot_json TEXT,
                tokens_per_second REAL NOT NULL DEFAULT 0,
                prompt_tokens INTEGER NOT NULL DEFAULT 0,
                completion_tokens INTEGER NOT NULL DEFAULT 0,
                error_message TEXT,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX idx_messages_conv ON messages(conversation_id, created_at)")
        db.execSQL(
            """
            CREATE TABLE benchmarks (
                id TEXT PRIMARY KEY,
                json_data TEXT NOT NULL,
                timestamp INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE kv_store (
                k TEXT PRIMARY KEY,
                v TEXT NOT NULL
            )
            """.trimIndent(),
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Initial schema version 1
    }

    // ---- App Settings ----

    fun getAppSettings(): AppSettings {
        val raw = readableDatabase.rawQuery("SELECT v FROM kv_store WHERE k = ?", arrayOf(KEY_APP_SETTINGS)).use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
        val parsed = if (raw != null) {
            runCatching { MasaJson.decodeFromString<AppSettings>(raw) }.getOrElse { AppSettings() }
        } else {
            AppSettings()
        }
        return if (parsed.localServerApiKey.isBlank()) {
            val initialized = parsed.copy(localServerApiKey = generateApiKey())
            saveAppSettings(initialized)
            initialized
        } else {
            parsed
        }
    }

    fun saveAppSettings(settings: AppSettings) {
        val cv = ContentValues().apply {
            put("k", KEY_APP_SETTINGS)
            put("v", MasaJson.encodeToString(settings))
        }
        writableDatabase.insertWithOnConflict("kv_store", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    // ---- Models ----

    fun getAllModels(): List<ImportedModel> {
        val list = mutableListOf<ImportedModel>()
        readableDatabase.rawQuery("SELECT json_data FROM models ORDER BY imported_at DESC", null).use { c ->
            while (c.moveToNext()) {
                runCatching { MasaJson.decodeFromString<ImportedModel>(c.getString(0)) }
                    .onSuccess { list.add(it) }
            }
        }
        return list
    }

    fun getModel(id: String): ImportedModel? {
        return readableDatabase.rawQuery("SELECT json_data FROM models WHERE id = ?", arrayOf(id)).use { c ->
            if (c.moveToFirst()) {
                runCatching { MasaJson.decodeFromString<ImportedModel>(c.getString(0)) }.getOrNull()
            } else {
                null
            }
        }
    }

    fun upsertModel(model: ImportedModel) {
        val cv = ContentValues().apply {
            put("id", model.id)
            put("json_data", MasaJson.encodeToString(model))
            put("imported_at", model.importedAt)
        }
        writableDatabase.insertWithOnConflict("models", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun deleteModel(id: String) {
        writableDatabase.delete("models", "id = ?", arrayOf(id))
    }

    // ---- Conversations ----

    fun getAllConversations(query: String = ""): List<Conversation> {
        val trimmed = query.trim()
        val sql: String
        val args: Array<String>?
        if (trimmed.isEmpty()) {
            sql = "SELECT id, title, model_id, summary_context, summarized_up_to_message_id, prompt_cache_file, created_at, updated_at FROM conversations ORDER BY updated_at DESC"
            args = null
        } else {
            val pattern = "%$trimmed%"
            sql = """
                SELECT DISTINCT c.id, c.title, c.model_id, c.summary_context, c.summarized_up_to_message_id, c.prompt_cache_file, c.created_at, c.updated_at
                FROM conversations c
                LEFT JOIN messages m ON m.conversation_id = c.id
                WHERE c.title LIKE ? OR m.content LIKE ?
                ORDER BY c.updated_at DESC
            """.trimIndent()
            args = arrayOf(pattern, pattern)
        }
        val list = mutableListOf<Conversation>()
        readableDatabase.rawQuery(sql, args).use { c ->
            while (c.moveToNext()) {
                list.add(
                    Conversation(
                        id = c.getString(0),
                        title = c.getString(1),
                        modelId = c.getString(2),
                        summaryContext = c.getString(3) ?: "",
                        summarizedUpToMessageId = c.getString(4),
                        promptCacheFile = c.getString(5),
                        createdAt = c.getLong(6),
                        updatedAt = c.getLong(7),
                    ),
                )
            }
        }
        return list
    }

    fun getConversation(id: String): Conversation? {
        return readableDatabase.rawQuery(
            "SELECT id, title, model_id, summary_context, summarized_up_to_message_id, prompt_cache_file, created_at, updated_at FROM conversations WHERE id = ?",
            arrayOf(id),
        ).use { c ->
            if (c.moveToFirst()) {
                Conversation(
                    id = c.getString(0),
                    title = c.getString(1),
                    modelId = c.getString(2),
                    summaryContext = c.getString(3) ?: "",
                    summarizedUpToMessageId = c.getString(4),
                    promptCacheFile = c.getString(5),
                    createdAt = c.getLong(6),
                    updatedAt = c.getLong(7),
                )
            } else {
                null
            }
        }
    }

    fun upsertConversation(conv: Conversation) {
        val cv = ContentValues().apply {
            put("id", conv.id)
            put("title", conv.title)
            put("model_id", conv.modelId)
            put("summary_context", conv.summaryContext)
            put("summarized_up_to_message_id", conv.summarizedUpToMessageId)
            put("prompt_cache_file", conv.promptCacheFile)
            put("created_at", conv.createdAt)
            put("updated_at", conv.updatedAt)
        }
        writableDatabase.insertWithOnConflict("conversations", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun deleteConversation(id: String) {
        writableDatabase.beginTransaction()
        try {
            writableDatabase.delete("messages", "conversation_id = ?", arrayOf(id))
            writableDatabase.delete("conversations", "id = ?", arrayOf(id))
            writableDatabase.setTransactionSuccessful()
        } finally {
            writableDatabase.endTransaction()
        }
    }

    // ---- Messages ----

    fun getMessages(conversationId: String): List<ChatMessage> {
        val list = mutableListOf<ChatMessage>()
        readableDatabase.rawQuery(
            """
            SELECT id, conversation_id, role, content, thinking_content, status, attachments_json,
                   model_id, model_name, settings_snapshot_json, tokens_per_second,
                   prompt_tokens, completion_tokens, error_message, created_at, updated_at
            FROM messages
            WHERE conversation_id = ?
            ORDER BY created_at ASC
            """.trimIndent(),
            arrayOf(conversationId),
        ).use { c ->
            while (c.moveToNext()) {
                list.add(readMessageRow(c))
            }
        }
        return list
    }

    fun getAllMessages(): List<ChatMessage> {
        val list = mutableListOf<ChatMessage>()
        readableDatabase.rawQuery(
            """
            SELECT id, conversation_id, role, content, thinking_content, status, attachments_json,
                   model_id, model_name, settings_snapshot_json, tokens_per_second,
                   prompt_tokens, completion_tokens, error_message, created_at, updated_at
            FROM messages
            ORDER BY created_at ASC
            """.trimIndent(),
            null,
        ).use { c ->
            while (c.moveToNext()) {
                list.add(readMessageRow(c))
            }
        }
        return list
    }

    private fun readMessageRow(c: android.database.Cursor): ChatMessage {
        val attachmentsRaw = c.getString(6) ?: "[]"
        val attachments = runCatching { MasaJson.decodeFromString<List<Attachment>>(attachmentsRaw) }.getOrElse { emptyList() }
        return ChatMessage(
            id = c.getString(0),
            conversationId = c.getString(1),
            role = runCatching { MessageRole.valueOf(c.getString(2)) }.getOrDefault(MessageRole.USER),
            content = c.getString(3) ?: "",
            thinkingContent = c.getString(4) ?: "",
            status = runCatching { MessageStatus.valueOf(c.getString(5)) }.getOrDefault(MessageStatus.COMPLETED),
            attachments = attachments,
            modelId = c.getString(7),
            modelName = c.getString(8),
            settingsSnapshotJson = c.getString(9),
            tokensPerSecond = c.getDouble(10),
            promptTokens = c.getInt(11),
            completionTokens = c.getInt(12),
            errorMessage = c.getString(13),
            createdAt = c.getLong(14),
            updatedAt = c.getLong(15),
        )
    }

    fun upsertMessage(msg: ChatMessage) {
        val cv = ContentValues().apply {
            put("id", msg.id)
            put("conversation_id", msg.conversationId)
            put("role", msg.role.name)
            put("content", msg.content)
            put("thinking_content", msg.thinkingContent)
            put("status", msg.status.name)
            put("attachments_json", MasaJson.encodeToString(msg.attachments))
            put("model_id", msg.modelId)
            put("model_name", msg.modelName)
            put("settings_snapshot_json", msg.settingsSnapshotJson)
            put("tokens_per_second", msg.tokensPerSecond)
            put("prompt_tokens", msg.promptTokens)
            put("completion_tokens", msg.completionTokens)
            put("error_message", msg.errorMessage)
            put("created_at", msg.createdAt)
            put("updated_at", msg.updatedAt)
        }
        writableDatabase.insertWithOnConflict("messages", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    /**
     * Marks any in-flight GENERATING messages from a crashed/killed prior session as INTERRUPTED
     * so the user immediately sees the Resume ("أكمل") option (or auto-resume triggers).
     */
    fun markStaleGeneratingAsInterrupted(): Int {
        val cv = ContentValues().apply {
            put("status", MessageStatus.INTERRUPTED.name)
            put("updated_at", System.currentTimeMillis())
        }
        return writableDatabase.update(
            "messages",
            cv,
            "status = ?",
            arrayOf(MessageStatus.GENERATING.name),
        )
    }

    fun deleteMessagesAfter(conversationId: String, createdAtExclusive: Long) {
        writableDatabase.delete(
            "messages",
            "conversation_id = ? AND created_at > ?",
            arrayOf(conversationId, createdAtExclusive.toString()),
        )
    }

    fun deleteMessage(messageId: String) {
        writableDatabase.delete("messages", "id = ?", arrayOf(messageId))
    }

    // ---- Benchmarks ----

    fun getAllBenchmarks(): List<BenchmarkResult> {
        val list = mutableListOf<BenchmarkResult>()
        readableDatabase.rawQuery("SELECT json_data FROM benchmarks ORDER BY timestamp DESC", null).use { c ->
            while (c.moveToNext()) {
                runCatching { MasaJson.decodeFromString<BenchmarkResult>(c.getString(0)) }
                    .onSuccess { list.add(it) }
            }
        }
        return list
    }

    fun insertBenchmark(result: BenchmarkResult) {
        val cv = ContentValues().apply {
            put("id", result.id)
            put("json_data", MasaJson.encodeToString(result))
            put("timestamp", result.timestamp)
        }
        writableDatabase.insertWithOnConflict("benchmarks", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun clearBenchmarks() {
        writableDatabase.delete("benchmarks", null, null)
    }

    // ---- Backup / Restore ----

    fun exportBackupPayload(): BackupPayload = BackupPayload(
        appSettings = getAppSettings(),
        models = getAllModels(),
        conversations = getAllConversations(),
        messages = getAllMessages(),
        benchmarks = getAllBenchmarks(),
    )

    fun restoreBackupPayload(payload: BackupPayload) {
        writableDatabase.beginTransaction()
        try {
            saveAppSettings(payload.appSettings)
            // Restore conversations & messages (merge/replace by ID)
            payload.conversations.forEach { upsertConversation(it) }
            payload.messages.forEach { upsertMessage(it) }
            payload.benchmarks.forEach { insertBenchmark(it) }
            // Update settings for models whose file exists locally
            val existingById = getAllModels().associateBy { it.id }
            val existingByName = getAllModels().associateBy { it.fileName }
            payload.models.forEach { backedUp ->
                val localMatch = existingById[backedUp.id] ?: existingByName[backedUp.fileName]
                if (localMatch != null) {
                    upsertModel(localMatch.copy(settings = backedUp.settings))
                }
            }
            writableDatabase.setTransactionSuccessful()
        } finally {
            writableDatabase.endTransaction()
        }
    }

    companion object {
        private const val DB_NAME = "masa_ai.db"
        private const val DB_VERSION = 1
        private const val KEY_APP_SETTINGS = "app_settings"

        fun generateApiKey(): String {
            val bytes = ByteArray(24)
            SecureRandom().nextBytes(bytes)
            val hex = bytes.joinToString("") { "%02x".format(it) }
            return "masa-sk-$hex"
        }
    }
}
