package com.masaai.app.data

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

data class ImportProgress(
    val fileName: String,
    val bytesCopied: Long,
    val totalBytes: Long,
) {
    val fraction: Float
        get() = if (totalBytes > 0L) (bytesCopied.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
}

data class RamCheckResult(
    val estimatedRequiredMb: Long,
    val availableRamMb: Long,
    val totalRamMb: Long,
    val shouldWarn: Boolean,
)

class ModelRepository(
    private val context: Context,
    private val db: MasaDatabase,
) {
    val modelsDir: File = File(context.filesDir, "models").apply { mkdirs() }
    val attachmentsDir: File = File(context.filesDir, "attachments").apply { mkdirs() }
    val promptCacheDir: File = File(context.filesDir, "prompt_cache").apply { mkdirs() }

    fun getAllModels(): List<ImportedModel> = db.getAllModels().filter { File(it.filePath).exists() }

    fun getModel(id: String): ImportedModel? = db.getModel(id)?.takeIf { File(it.filePath).exists() }

    fun updateModel(model: ImportedModel) = db.upsertModel(model)

    fun deleteModel(model: ImportedModel) {
        runCatching { File(model.filePath).delete() }
        model.mmprojPath?.let { path ->
            // Only delete mmproj if no other model references it
            val othersUsing = db.getAllModels().any { it.id != model.id && it.mmprojPath == path }
            if (!othersUsing) {
                runCatching { File(path).delete() }
            }
        }
        db.deleteModel(model.id)
    }

    suspend fun importGgufModel(
        uri: Uri,
        onProgress: (ImportProgress) -> Unit,
    ): ImportedModel = withContext(Dispatchers.IO) {
        val (displayName, reportedSize) = queryUriMetadata(uri)
        val safeName = sanitizeFileName(displayName.ifBlank { "model-${System.currentTimeMillis()}.gguf" })
        val id = UUID.randomUUID().toString()
        val targetFile = File(modelsDir, "${id.take(8)}_$safeName")

        copyUriToFile(uri, targetFile, safeName, reportedSize, onProgress)

        val parsed = GgufMetadataParser.parse(targetFile)
        val isDory = parsed.capabilities.isDory
        val defaultCtx = parsed.contextLength.coerceAtMost(8192).coerceAtLeast(2048)

        val isMoe = parsed.capabilities.isMoe
        val isLargeMoe = isMoe && targetFile.length() > 4_500_000_000L

        val initialSettings = ModelSettings(
            engineChoice = if (isDory) EngineChoice.DORY else EngineChoice.AUTO,
            backendChoice = if (isDory) BackendChoice.CPU else BackendChoice.AUTO,
            threads = 6,
            gpuLayers = if (isDory) 0 else 99,
            contextSize = defaultCtx.coerceAtMost(4096),
            doryLoops = 2,
            thinkingMode = if (parsed.capabilities.supportsThinking) ThinkingMode.MEDIUM else ThinkingMode.OFF,
            moeCpuOffload = isLargeMoe,
            flashAttention = true,
            kvCacheQuant = if (isMoe) "Q8_0" else "F16",
        )

        val model = ImportedModel(
            id = id,
            name = parsed.modelName.ifBlank { targetFile.nameWithoutExtension },
            fileName = safeName,
            filePath = targetFile.absolutePath,
            fileSizeBytes = targetFile.length(),
            architecture = parsed.architecture,
            quantization = parsed.quantization,
            layerCount = parsed.layerCount,
            defaultContextLength = parsed.contextLength,
            parameterLabel = parsed.parameterLabel,
            chatTemplate = parsed.chatTemplate,
            capabilities = parsed.capabilities,
            settings = initialSettings,
            importedAt = System.currentTimeMillis(),
        )
        db.upsertModel(model)
        model
    }

    suspend fun importMmprojForModel(
        model: ImportedModel,
        uri: Uri,
        onProgress: (ImportProgress) -> Unit,
    ): ImportedModel = withContext(Dispatchers.IO) {
        val (displayName, reportedSize) = queryUriMetadata(uri)
        val safeName = sanitizeFileName(displayName.ifBlank { "mmproj-${System.currentTimeMillis()}.gguf" })
        val targetFile = File(modelsDir, "mmproj_${model.id.take(8)}_$safeName")

        copyUriToFile(uri, targetFile, safeName, reportedSize, onProgress)

        // Remove previous mmproj file if replaced
        model.mmprojPath?.let { old ->
            if (old != targetFile.absolutePath) {
                runCatching { File(old).delete() }
            }
        }

        val updated = model.copy(
            mmprojPath = targetFile.absolutePath,
            mmprojFileName = safeName,
            capabilities = model.capabilities.copy(supportsVision = true),
        )
        db.upsertModel(updated)
        updated
    }

    suspend fun importAttachment(uri: Uri): Attachment = withContext(Dispatchers.IO) {
        val (displayName, reportedSize) = queryUriMetadata(uri)
        val mime = context.contentResolver.getType(uri) ?: guessMime(displayName)
        val safeName = sanitizeFileName(displayName.ifBlank { "file_${System.currentTimeMillis()}" })
        val id = UUID.randomUUID().toString()
        val targetFile = File(attachmentsDir, "${id.take(8)}_$safeName")
        copyUriToFile(uri, targetFile, safeName, reportedSize) {}

        val isImage = mime.startsWith("image/") ||
            safeName.endsWith(".png", true) ||
            safeName.endsWith(".jpg", true) ||
            safeName.endsWith(".jpeg", true) ||
            safeName.endsWith(".webp", true)

        val textContent = if (!isImage && targetFile.length() <= 256 * 1024) {
            runCatching { targetFile.readText(Charsets.UTF_8).take(24_000) }.getOrNull()
        } else {
            null
        }

        Attachment(
            id = id,
            name = safeName,
            mimeType = mime,
            localPath = targetFile.absolutePath,
            isImage = isImage,
            sizeBytes = targetFile.length(),
            textContent = textContent,
        )
    }

    fun checkMemoryBeforeLoad(model: ImportedModel): RamCheckResult {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am.getMemoryInfo(memInfo)

        val totalMb = memInfo.totalMem / (1024L * 1024L)
        val availMb = memInfo.availMem / (1024L * 1024L)

        val modelMb = model.fileSizeBytes / (1024L * 1024L)
        val mmprojMb = model.mmprojPath?.let { File(it).length() / (1024L * 1024L) } ?: 0L
        // Conservative estimate: model weights + mmproj + KV cache & compute buffers (~25% + context overhead)
        val kvEstimateMb = ((model.settings.contextSize.toLong() / 1024L) * 48L).coerceAtLeast(128L)
        val estimatedRequiredMb = ((modelMb + mmprojMb) * 1.22).toLong() + kvEstimateMb + 200L

        // Warn when estimated RAM exceeds 88% of currently available RAM or exceeds 85% of total RAM
        val shouldWarn = estimatedRequiredMb > (availMb * 0.88).toLong() || estimatedRequiredMb > (totalMb * 0.85).toLong()
        return RamCheckResult(
            estimatedRequiredMb = estimatedRequiredMb,
            availableRamMb = availMb,
            totalRamMb = totalMb,
            shouldWarn = shouldWarn,
        )
    }

    private suspend fun copyUriToFile(
        uri: Uri,
        target: File,
        fileName: String,
        totalBytes: Long,
        onProgress: (ImportProgress) -> Unit,
    ) = withContext(Dispatchers.IO) {
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(target).use { output ->
                    val buffer = ByteArray(256 * 1024)
                    var copied = 0L
                    var lastReport = 0L
                    while (true) {
                        ensureActive()
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        copied += read
                        val now = System.currentTimeMillis()
                        if (now - lastReport >= 150L || (totalBytes > 0 && copied >= totalBytes)) {
                            lastReport = now
                            onProgress(ImportProgress(fileName, copied, totalBytes))
                        }
                    }
                    output.flush()
                    onProgress(ImportProgress(fileName, copied, maxOf(totalBytes, copied)))
                }
            } ?: throw IllegalStateException("تعذّر فتح الملف المحدد للقراءة")
        } catch (t: Throwable) {
            runCatching { target.delete() }
            throw t
        }
    }

    private fun queryUriMetadata(uri: Uri): Pair<String, Long> {
        var name = ""
        var size = 0L
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = c.getColumnIndex(OpenableColumns.SIZE)
                if (nameIdx >= 0) name = c.getString(nameIdx) ?: ""
                if (sizeIdx >= 0 && !c.isNull(sizeIdx)) size = c.getLong(sizeIdx)
            }
        }
        return name to size
    }

    private fun sanitizeFileName(raw: String): String =
        raw.replace(Regex("[^a-zA-Z0-9._\\-\\u0600-\\u06FF]"), "_").take(120)

    private fun guessMime(name: String): String = when {
        name.endsWith(".png", true) -> "image/png"
        name.endsWith(".jpg", true) || name.endsWith(".jpeg", true) -> "image/jpeg"
        name.endsWith(".webp", true) -> "image/webp"
        name.endsWith(".json", true) -> "application/json"
        name.endsWith(".html", true) -> "text/html"
        else -> "text/plain"
    }
}
