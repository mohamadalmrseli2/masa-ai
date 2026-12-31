package com.masaai.app.engine

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class EngineId(
    val binaryName: String,
    val displayNameAr: String,
    val descriptionAr: String,
) {
    OFFICIAL(
        binaryName = "libmasa_llama_official.so",
        displayNameAr = "llama.cpp الرسمي",
        descriptionAr = "CPU + OpenCL + Hexagon",
    ),
    DORY(
        binaryName = "libmasa_llama_dory.so",
        displayNameAr = "محرك Dory (PR #32766)",
        descriptionAr = "Dory2 على CPU",
    ),
}

data class EngineBinaryStatus(
    val engineId: EngineId,
    val path: String,
    val exists: Boolean,
    val canExecute: Boolean,
    val sizeBytes: Long,
)

data class DeviceHardwareInfo(
    val deviceName: String,
    val socModel: String,
    val androidVersion: String,
    val primaryAbi: String,
    val totalRamMb: Long,
    val availableRamMb: Long,
    val nativeLibDir: String,
)

data class EngineProbeOutput(
    val engineId: EngineId,
    val command: String,
    val exitCode: Int?,
    val output: String,
    val durationMs: Long,
    val error: String? = null,
)

data class NativeInventory(
    val device: DeviceHardwareInfo,
    val engines: List<EngineBinaryStatus>,
    val backendLibraries: List<String>,
)

object NativeEngineProbe {

    fun inspectInventory(context: Context): NativeInventory {
        val nativeLibDir = context.applicationInfo.nativeLibraryDir
        val dir = File(nativeLibDir)
        val allLibs = dir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".so") }
            ?.sortedBy { it.name }
            ?: emptyList()

        val engines = EngineId.entries.map { id ->
            val file = File(dir, id.binaryName)
            EngineBinaryStatus(
                engineId = id,
                path = file.absolutePath,
                exists = file.exists(),
                canExecute = file.exists() && file.canExecute(),
                sizeBytes = if (file.exists()) file.length() else 0L,
            )
        }

        val engineNames = EngineId.entries.map { it.binaryName }.toSet()
        val backendLibs = allLibs
            .filterNot { it.name in engineNames }
            .map { "${it.name} (${formatSize(it.length())})" }

        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(memInfo)

        val socModel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Build.SOC_MODEL.ifBlank { Build.HARDWARE }
        } else {
            Build.HARDWARE
        }

        val device = DeviceHardwareInfo(
            deviceName = "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
            socModel = socModel,
            androidVersion = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            primaryAbi = Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown",
            totalRamMb = memInfo.totalMem / (1024L * 1024L),
            availableRamMb = memInfo.availMem / (1024L * 1024L),
            nativeLibDir = nativeLibDir,
        )

        return NativeInventory(
            device = device,
            engines = engines,
            backendLibraries = backendLibs,
        )
    }

    suspend fun runEngineCheck(
        context: Context,
        engineId: EngineId,
        args: List<String>,
        timeoutSeconds: Long = 15L,
    ): EngineProbeOutput = withContext(Dispatchers.IO) {
        val nativeLibDir = context.applicationInfo.nativeLibraryDir
        val binary = File(nativeLibDir, engineId.binaryName)
        val commandLabel = "${engineId.binaryName} ${args.joinToString(" ")}".trim()

        if (!binary.exists()) {
            return@withContext EngineProbeOutput(
                engineId = engineId,
                command = commandLabel,
                exitCode = null,
                output = "",
                durationMs = 0L,
                error = "الملف غير موجود داخل الحزمة: ${binary.absolutePath}",
            )
        }

        val startMs = System.currentTimeMillis()
        try {
            val openClCacheDir = File(context.cacheDir, "opencl-cache").apply { mkdirs() }
            val processBuilder = ProcessBuilder(listOf(binary.absolutePath) + args).apply {
                directory(context.cacheDir)
                redirectErrorStream(true)
                val env = environment()
                env["LD_LIBRARY_PATH"] = "$nativeLibDir:/vendor/lib64:/system/vendor/lib64"
                env["ADSP_LIBRARY_PATH"] = "$nativeLibDir;/vendor/lib/rfsa/adsp;/system/lib/rfsa/adsp;/dsp"
                env["GGML_HEXAGON_LIBHTP_DIR"] = nativeLibDir
                env["GGML_OPENCL_KERNEL_CACHE_DIR"] = openClCacheDir.absolutePath
            }

            val process = processBuilder.start()
            val outputBuilder = StringBuilder()
            val readerThread = Thread {
                process.inputStream.bufferedReader().useLines { lines ->
                    lines.forEach { line ->
                        if (outputBuilder.length < 16_000) {
                            outputBuilder.appendLine(line)
                        }
                    }
                }
            }
            readerThread.start()

            val finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                readerThread.join(1_000)
                return@withContext EngineProbeOutput(
                    engineId = engineId,
                    command = commandLabel,
                    exitCode = null,
                    output = outputBuilder.toString().trim(),
                    durationMs = System.currentTimeMillis() - startMs,
                    error = "انتهت مهلة الفحص (${timeoutSeconds}s)",
                )
            }

            readerThread.join(2_000)
            EngineProbeOutput(
                engineId = engineId,
                command = commandLabel,
                exitCode = process.exitValue(),
                output = outputBuilder.toString().trim(),
                durationMs = System.currentTimeMillis() - startMs,
            )
        } catch (t: Throwable) {
            EngineProbeOutput(
                engineId = engineId,
                command = commandLabel,
                exitCode = null,
                output = "",
                durationMs = System.currentTimeMillis() - startMs,
                error = "${t.javaClass.simpleName}: ${t.message}",
            )
        }
    }

    fun formatSize(bytes: Long): String {
        val kb = 1024.0
        val mb = kb * 1024.0
        return when {
            bytes >= mb -> String.format("%.2f MB", bytes / mb)
            bytes >= kb -> String.format("%.1f KB", bytes / kb)
            else -> "$bytes B"
        }
    }
}
