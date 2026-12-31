package com.masaai.app.system

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.masaai.app.data.BackupPayload
import com.masaai.app.data.MasaDatabase
import com.masaai.app.data.MasaPrettyJson
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString

data class KeystoreInfo(
    val exists: Boolean,
    val fileName: String = "",
    val sizeBytes: Long = 0L,
)

data class BackupSummary(
    val conversationsCount: Int,
    val messagesCount: Int,
    val modelsConfigCount: Int,
    val benchmarksCount: Int,
    val includedKeystore: Boolean,
)

class BackupManager(
    private val context: Context,
    private val db: MasaDatabase,
) {
    val keystoreDir: File = File(context.filesDir, "keystore").apply { mkdirs() }

    fun getKeystoreInfo(): KeystoreInfo {
        val file = keystoreDir.listFiles()?.firstOrNull {
            it.isFile && (it.name.endsWith(".jks", true) || it.name.endsWith(".keystore", true) || it.name.endsWith(".p12", true) || it.name.endsWith(".pk8", true))
        }
        return if (file != null) {
            KeystoreInfo(exists = true, fileName = file.name, sizeBytes = file.length())
        } else {
            KeystoreInfo(exists = false)
        }
    }

    suspend fun importSigningKeystore(uri: Uri): KeystoreInfo = withContext(Dispatchers.IO) {
        var displayName = "masa-signing.keystore"
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && !c.isNull(idx)) {
                    displayName = c.getString(idx)
                }
            }
        }
        val safeName = displayName.replace(Regex("[^a-zA-Z0-9._\\-]"), "_")
        // Clear previous keystore files so backup contains the active signing key
        keystoreDir.listFiles()?.forEach { runCatching { it.delete() } }
        val target = File(keystoreDir, safeName)
        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(target).use { output ->
                input.copyTo(output)
            }
        } ?: throw IllegalStateException("تعذّر قراءة ملف مفتاح التوقيع")
        getKeystoreInfo()
    }

    suspend fun exportBackupZip(destinationUri: Uri): BackupSummary = withContext(Dispatchers.IO) {
        val payload = db.exportBackupPayload()
        val jsonBytes = MasaPrettyJson.encodeToString(payload).toByteArray(Charsets.UTF_8)
        val keystoreFiles = keystoreDir.listFiles()?.filter { it.isFile } ?: emptyList()

        context.contentResolver.openOutputStream(destinationUri)?.use { rawOut ->
            ZipOutputStream(BufferedOutputStream(rawOut)).use { zos ->
                // 1. Database & settings JSON
                zos.putNextEntry(ZipEntry("masa_backup.json"))
                zos.write(jsonBytes)
                zos.closeEntry()

                // 2. APK signing keystore files (if present)
                for (kf in keystoreFiles) {
                    zos.putNextEntry(ZipEntry("keystore/${kf.name}"))
                    FileInputStream(kf).use { fis -> fis.copyTo(zos) }
                    zos.closeEntry()
                }
            }
        } ?: throw IllegalStateException("تعذّر فتح وجهة حفظ النسخة الاحتياطية")

        BackupSummary(
            conversationsCount = payload.conversations.size,
            messagesCount = payload.messages.size,
            modelsConfigCount = payload.models.size,
            benchmarksCount = payload.benchmarks.size,
            includedKeystore = keystoreFiles.isNotEmpty(),
        )
    }

    suspend fun restoreBackupZip(sourceUri: Uri): BackupSummary = withContext(Dispatchers.IO) {
        var payload: BackupPayload? = null
        var restoredKeystore = false

        context.contentResolver.openInputStream(sourceUri)?.use { rawIn ->
            ZipInputStream(BufferedInputStream(rawIn)).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    val name = entry.name
                    if (!entry.isDirectory) {
                        when {
                            name == "masa_backup.json" -> {
                                val text = zis.readBytes().toString(Charsets.UTF_8)
                                payload = MasaPrettyJson.decodeFromString<BackupPayload>(text)
                            }
                            name.startsWith("keystore/") && !name.contains("..") -> {
                                val baseName = File(name).name
                                if (baseName.isNotBlank()) {
                                    val out = File(keystoreDir, baseName)
                                    FileOutputStream(out).use { fos -> zis.copyTo(fos) }
                                    restoredKeystore = true
                                }
                            }
                        }
                    }
                    zis.closeEntry()
                }
            }
        } ?: throw IllegalStateException("تعذّر قراءة ملف النسخة الاحتياطية")

        val resolved = payload ?: throw IllegalStateException("ملف النسخة الاحتياطية لا يحتوي على masa_backup.json")
        db.restoreBackupPayload(resolved)

        BackupSummary(
            conversationsCount = resolved.conversations.size,
            messagesCount = resolved.messages.size,
            modelsConfigCount = resolved.models.size,
            benchmarksCount = resolved.benchmarks.size,
            includedKeystore = restoredKeystore,
        )
    }
}
