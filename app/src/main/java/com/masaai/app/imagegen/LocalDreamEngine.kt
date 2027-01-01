package com.masaai.app.imagegen

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Base64
import com.masaai.app.data.MasaJson
import com.masaai.app.system.CrashAndLogStore
import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStreamReader
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.ZipInputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

/**
 * Embedded Local Dream (xororz/local-dream) inference engine running libstable_diffusion_core.so
 * as an isolated child process with Qualcomm QNN NPU runtime libraries and MNN CPU support.
 */
class LocalDreamEngine(
    private val context: Context,
    private val logStore: CrashAndLogStore,
    private val onBeforeStartHeavyEngine: suspend () -> Unit,
) {
    private val modelsRootDir = File(context.filesDir, "local_dream_models").apply { mkdirs() }
    private val galleryDir = File(context.filesDir, "generated_images").apply { mkdirs() }
    private val qnnRuntimeDir = File(context.filesDir, "qnn_runtime").apply { mkdirs() }
    private val galleryIndexFile = File(galleryDir, "history.json")

    private val lifecycleMutex = Mutex()
    private var currentProcess: Process? = null
    private var currentPort: Int = 0
    private var loadedModelId: String? = null
    private var loadedResolution: ImageResolution? = null
    private val activeCallRef = AtomicReference<Call?>(null)

    private val _snapshot = MutableStateFlow(LocalDreamSnapshot())
    val snapshot: StateFlow<LocalDreamSnapshot> = _snapshot.asStateFlow()

    private val _models = MutableStateFlow<List<ImageModelEntry>>(emptyList())
    val models: StateFlow<List<ImageModelEntry>> = _models.asStateFlow()

    private val _gallery = MutableStateFlow<List<GeneratedImageRecord>>(emptyList())
    val gallery: StateFlow<List<GeneratedImageRecord>> = _gallery.asStateFlow()

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    init {
        refreshModels()
        loadGalleryHistory()
    }

    fun isCoreBinaryAvailable(): Boolean =
        File(context.applicationInfo.nativeLibraryDir, CORE_BINARY_NAME).exists()

    fun refreshModels() {
        val dirs = modelsRootDir.listFiles()?.filter { it.isDirectory }?.sortedByDescending { it.lastModified() } ?: emptyList()
        val scanned = dirs.mapNotNull { scanModelDirectory(it) }
        _models.value = scanned
    }

    private fun loadGalleryHistory() {
        if (!galleryIndexFile.exists()) return
        val loaded = runCatching {
            MasaJson.decodeFromString<List<GeneratedImageRecord>>(galleryIndexFile.readText())
                .filter { File(it.filePath).exists() }
        }.getOrDefault(emptyList())
        _gallery.value = loaded
    }

    private fun saveGalleryHistory(list: List<GeneratedImageRecord>) {
        _gallery.value = list
        runCatching {
            galleryIndexFile.writeText(MasaJson.encodeToString(list))
        }
    }

    /**
     * Imports a Local Dream QNN/MNN .zip package (either downloaded for Local Dream or exported by NPU Forge).
     */
    suspend fun importQnnZip(
        uri: Uri,
        onStatus: (String) -> Unit,
    ): Result<ImageModelEntry> = withContext(Dispatchers.IO) {
        runCatching {
            val rawName = queryDisplayName(uri).removeSuffix(".zip").ifBlank { "sd_model_${System.currentTimeMillis()}" }
            val safeId = sanitizeId(rawName)
            val targetDir = uniqueModelDir(safeId)
            targetDir.mkdirs()

            onStatus("جاري فك ضغط حزمة QNN ZIP: $rawName ...")
            try {
                var extractedFiles = 0
                val extractedNames = mutableListOf<String>()
                context.contentResolver.openInputStream(uri)?.use { rawIn ->
                    ZipInputStream(BufferedInputStream(rawIn, 256 * 1024)).use { zis ->
                        val buffer = ByteArray(128 * 1024)
                        while (true) {
                            val entry = zis.nextEntry ?: break
                            val normalized = entry.name.replace('\\', '/').trimStart('/')
                            if (entry.isDirectory ||
                                normalized.isEmpty() ||
                                normalized.contains("..") ||
                                normalized.startsWith("__MACOSX") ||
                                normalized.contains("/__MACOSX/")
                            ) {
                                zis.closeEntry()
                                continue
                            }
                            // Match xororz/local-dream extractNpuModel(): flatten all files into targetDir
                            val baseName = normalized.substringAfterLast('/')
                            if (baseName.isEmpty() || baseName.startsWith(".") || baseName.equals("Thumbs.db", true)) {
                                zis.closeEntry()
                                continue
                            }
                            val outFile = File(targetDir, baseName)
                            FileOutputStream(outFile).use { fos ->
                                while (true) {
                                    val n = zis.read(buffer)
                                    if (n <= 0) break
                                    fos.write(buffer, 0, n)
                                }
                            }
                            extractedFiles++
                            if (extractedNames.size < 12) extractedNames.add(baseName)
                            if (extractedFiles % 5 == 0) {
                                onStatus("تم استخراج $extractedFiles ملفاً من $rawName ...")
                            }
                            zis.closeEntry()
                        }
                    }
                } ?: throw IllegalStateException("تعذّر فتح ملف ZIP المختار")

                if (extractedFiles == 0) {
                    throw IllegalStateException("ملف ZIP فارغ أو غير صالح.")
                }

                // Write Local Dream npucustom marker if it contains QNN binaries
                val hasBin = targetDir.listFiles().orEmpty().any { it.isFile && it.name.endsWith(".bin", true) }
                if (hasBin) {
                    runCatching { File(targetDir, "npucustom").createNewFile() }
                }

                val entry = scanModelDirectory(targetDir, preferredName = rawName)
                    ?: throw IllegalStateException(
                        "لم يتم العثور على ملفات نموذج QNN (.bin) أو MNN (.mnn) داخل ZIP. الملفات المستخرجة: ${extractedNames.joinToString(", ")}",
                    )

                // Save display name metadata
                File(targetDir, ".masa_model_name").writeText(entry.name)
                refreshModels()
                logStore.log("LOCAL_DREAM", "تم استيراد نموذج الصور ${entry.name} (${entry.backend.labelAr}, $extractedFiles ملفاً)")
                entry
            } catch (t: Throwable) {
                runCatching { targetDir.deleteRecursively() }
                throw t
            }
        }
    }

    /**
     * Imports a directory directly (e.g. from NPU Forge folder output) or a local ZIP file path.
     */
    suspend fun importLocalZipFile(
        zipFile: File,
        displayName: String,
        onStatus: (String) -> Unit,
    ): Result<ImageModelEntry> = withContext(Dispatchers.IO) {
        importQnnZip(Uri.fromFile(zipFile), onStatus).map { entry ->
            val dir = File(entry.dirPath)
            File(dir, ".masa_model_name").writeText(displayName)
            refreshModels()
            entry.copy(name = displayName)
        }
    }

    suspend fun deleteModel(model: ImageModelEntry) = withContext(Dispatchers.IO) {
        if (loadedModelId == model.id) {
            stopBackend()
        }
        runCatching { File(model.dirPath).deleteRecursively() }
        refreshModels()
        logStore.log("LOCAL_DREAM", "تم حذف نموذج الصور: ${model.name}")
    }

    suspend fun deleteGalleryImage(record: GeneratedImageRecord) = withContext(Dispatchers.IO) {
        runCatching { File(record.filePath).delete() }
        saveGalleryHistory(_gallery.value.filterNot { it.id == record.id })
    }

    suspend fun saveToDeviceGallery(record: GeneratedImageRecord): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val src = File(record.filePath)
            if (!src.exists()) throw IllegalStateException("ملف الصورة غير موجود")
            val filename = "MasaAi_${record.id.take(8)}.png"
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, filename)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/MasaAi")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("تعذّر الحفظ في معرض الصور")
            resolver.openOutputStream(uri)?.use { out ->
                src.inputStream().use { input -> input.copyTo(out) }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            }
            filename
        }
    }

    private fun prepareQnnRuntimeLibs(): File {
        val stampFile = File(qnnRuntimeDir, ".runtime_stamp")
        val targetStamp = "localdream_qnn_v300a10_qairt251"
        val assetList = runCatching { context.assets.list("qnnlibs") }.getOrNull().orEmpty()
        if (assetList.isEmpty()) {
            // Fallback to nativeLibraryDir where NPU Forge's QNN libraries also live
            return File(context.applicationInfo.nativeLibraryDir)
        }
        if (runCatching { stampFile.readText() }.getOrNull() != targetStamp) {
            qnnRuntimeDir.listFiles()?.forEach { runCatching { it.delete() } }
        }
        for (fileName in assetList) {
            val dst = File(qnnRuntimeDir, fileName)
            if (!dst.exists() || dst.length() == 0L) {
                context.assets.open("qnnlibs/$fileName").use { input ->
                    FileOutputStream(dst).use { output -> input.copyTo(output) }
                }
            }
            // FastRPC DSP runs outside the app UID and needs world-readable + executable permissions
            dst.setReadable(true, false)
            dst.setExecutable(true, false)
        }
        qnnRuntimeDir.setReadable(true, false)
        qnnRuntimeDir.setExecutable(true, false)
        runCatching { stampFile.writeText(targetStamp) }
        return qnnRuntimeDir
    }

    suspend fun ensureBackendRunning(
        model: ImageModelEntry,
        resolution: ImageResolution,
        lowRam: Boolean = true,
    ): Result<Int> = lifecycleMutex.withLock {
        withContext(Dispatchers.IO) {
            val proc = currentProcess
            if (proc != null && proc.isAlive && loadedModelId == model.id && loadedResolution == resolution && currentPort > 0) {
                _snapshot.value = _snapshot.value.copy(
                    state = LocalDreamState.READY,
                    activeModel = model,
                    activeResolution = resolution,
                    errorMessage = null,
                )
                return@withContext Result.success(currentPort)
            }

            // Enforce one heavy engine in memory: unload LLM before starting Stable Diffusion NPU/CPU server
            onBeforeStartHeavyEngine()
            stopProcessLocked()

            val coreBin = File(context.applicationInfo.nativeLibraryDir, CORE_BINARY_NAME)
            if (!coreBin.exists()) {
                val err = "محرك Local Dream ($CORE_BINARY_NAME) غير مدمج في هذه النسخة (يُدمج تلقائياً في بناء GitHub Actions)."
                _snapshot.value = _snapshot.value.copy(state = LocalDreamState.ERROR, errorMessage = err)
                return@withContext Result.failure(IllegalStateException(err))
            }

            val runtimeDir = prepareQnnRuntimeLibs()
            val port = ServerSocket(0).use { it.localPort }
            val modelDir = File(model.dirPath)

            val cmd = mutableListOf(
                coreBin.absolutePath,
                "--type", model.backend.cliType,
                "--model_dir", modelDir.absolutePath,
                "--port", port.toString(),
            )
            if (model.backend.isNpu) {
                cmd += listOf("--lib_dir", runtimeDir.absolutePath)
            }
            cmd += "--no_img2img"

            // Resolution patch for non-512x512 SD 1.5 NPU models
            if (model.backend == ImageModelBackend.SD15_NPU && (resolution.width != 512 || resolution.height != 512)) {
                val patchFile = findPatchFile(modelDir, resolution)
                if (patchFile != null) {
                    cmd += listOf("--patch", patchFile.absolutePath)
                }
            }
            if (model.useVPred || File(modelDir, "V_PRED").exists()) {
                cmd += "--use_v_pred"
            }
            if ((model.backend == ImageModelBackend.SDXL_NPU ||
                    model.backend == ImageModelBackend.SDXL_CPU ||
                    model.backend == ImageModelBackend.ANIMA_NPU) && lowRam
            ) {
                cmd += "--lowram"
            }

            _snapshot.value = _snapshot.value.copy(
                state = LocalDreamState.STARTING,
                activeModel = model,
                activeResolution = resolution,
                errorMessage = null,
            )
            logStore.log("LOCAL_DREAM", "تشغيل Local Dream (${model.backend.labelAr}, port=$port): ${cmd.drop(1).joinToString(" ")}")

            val recentErr = StringBuilder()
            val process = try {
                ProcessBuilder(cmd).apply {
                    directory(modelDir)
                    redirectErrorStream(true)
                    val env = environment()
                    val nativeDir = context.applicationInfo.nativeLibraryDir
                    env["LD_LIBRARY_PATH"] = "${runtimeDir.absolutePath}:$nativeDir:/system/lib64:/vendor/lib64:/vendor/lib64/egl"
                    env["ADSP_LIBRARY_PATH"] = "${runtimeDir.absolutePath};/system/lib/rfsa/adsp;/system/vendor/lib/rfsa/adsp;/dsp"
                }.start()
            } catch (t: Throwable) {
                val err = "فشل تشغيل محرك الصور: ${t.message}"
                logStore.recordCrash("LocalDream start failed", t)
                _snapshot.value = _snapshot.value.copy(state = LocalDreamState.ERROR, errorMessage = err)
                return@withContext Result.failure(t)
            }

            currentProcess = process
            Thread({
                runCatching {
                    process.inputStream.bufferedReader().useLines { lines ->
                        lines.forEach { raw ->
                            val clean = raw.trim()
                            if (clean.isNotEmpty()) {
                                val isErr = clean.contains("error", true) || clean.contains("fail", true)
                                logStore.log("SD", clean, level = if (isErr) "WARN" else "INFO")
                                if (isErr && recentErr.length < 800) {
                                    synchronized(recentErr) { recentErr.appendLine(clean) }
                                }
                            }
                        }
                    }
                }
            }, "masa-localdream-stdout").apply { isDaemon = true; start() }

            // Wait for TCP/HTTP readiness (up to 90s for SDXL NPU context load)
            val deadline = System.currentTimeMillis() + 90_000L
            var ready = false
            while (System.currentTimeMillis() < deadline) {
                if (!process.isAlive) {
                    val code = runCatching { process.exitValue() }.getOrDefault(-1)
                    val detail = synchronized(recentErr) { recentErr.toString().trim() }
                    val msg = "توقف محرك Local Dream (code=$code)${if (detail.isNotBlank()) ": ${detail.lines().last()}" else ""}"
                    logStore.log("LOCAL_DREAM", msg, level = "ERR")
                    _snapshot.value = _snapshot.value.copy(state = LocalDreamState.ERROR, errorMessage = msg)
                    return@withContext Result.failure(IllegalStateException(msg))
                }
                if (isPortListening(port)) {
                    ready = true
                    break
                }
                delay(350L)
            }

            if (!ready) {
                stopProcessLocked()
                val msg = "انتهت مهلة تحميل نموذج الصور"
                _snapshot.value = _snapshot.value.copy(state = LocalDreamState.ERROR, errorMessage = msg)
                return@withContext Result.failure(IllegalStateException(msg))
            }

            currentPort = port
            loadedModelId = model.id
            loadedResolution = resolution
            _snapshot.value = _snapshot.value.copy(
                state = LocalDreamState.READY,
                activeModel = model,
                activeResolution = resolution,
                errorMessage = null,
            )
            logStore.log("LOCAL_DREAM", "محرك Local Dream جاهز لـ ${model.name} (${resolution})")
            Result.success(port)
        }
    }

    suspend fun generateImage(
        model: ImageModelEntry,
        params: ImageGenParams,
    ): Result<GeneratedImageRecord> = withContext(Dispatchers.IO) {
        val resolution = ImageResolution(params.width, params.height)
        val portRes = ensureBackendRunning(model, resolution, lowRam = params.lowRam)
        if (portRes.isFailure) {
            return@withContext Result.failure(portRes.exceptionOrNull() ?: IllegalStateException("فشل تشغيل محرك الصور"))
        }
        val port = portRes.getOrThrow()

        _snapshot.value = _snapshot.value.copy(
            state = LocalDreamState.GENERATING,
            progressFraction = 0f,
            progressStep = 0,
            progressTotalSteps = params.steps,
            previewBitmap = null,
            errorMessage = null,
        )

        val payload = JSONObject().apply {
            put("prompt", params.prompt)
            put("negative_prompt", params.negativePrompt)
            put("steps", params.steps)
            put("cfg", params.cfg.toDouble())
            put("width", params.width)
            put("height", params.height)
            put("scheduler", params.scheduler)
            put("preview_format", "jpeg")
            put("output_format", "jpeg")
            put("show_diffusion_process", params.showPreview)
            put("show_diffusion_stride", 2)
            put("use_opencl", false)
            put("denoise_strength", 0.6)
            put("aspect_ratio", aspectRatioLabel(params.width, params.height))
            params.seed?.let { put("seed", it) }
        }

        val request = Request.Builder()
            .url("http://127.0.0.1:$port/generate")
            .post(payload.toString().toRequestBody(jsonMediaType))
            .build()

        val call = httpClient.newCall(request)
        activeCallRef.set(call)
        val startMs = System.currentTimeMillis()

        try {
            var finalBitmap: Bitmap? = null
            var finalSeed: Long = params.seed ?: 0L

            call.execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException("فشل توليد الصورة (HTTP ${response.code})")
                }
                val body = response.body ?: throw IOException("استجابة فارغة من محرك الصور")
                BufferedReader(InputStreamReader(body.byteStream())).use { reader ->
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (!line.startsWith("data:")) continue
                        val data = line.removePrefix("data:").trim()
                        if (data.isEmpty() || data == "[DONE]") break

                        val msg = runCatching { JSONObject(data) }.getOrNull() ?: continue
                        when (msg.optString("type")) {
                            "progress" -> {
                                val step = msg.optInt("step", 0)
                                val total = msg.optInt("total_steps", params.steps).coerceAtLeast(1)
                                val previewB64 = msg.optString("image")
                                val previewBmp = if (previewB64.isNotEmpty()) {
                                    decodeImagePayload(
                                        b64 = previewB64,
                                        format = msg.optString("format", "jpeg"),
                                        width = params.width,
                                        height = params.height,
                                        channels = msg.optInt("channels", 3),
                                    )
                                } else {
                                    null
                                }
                                _snapshot.value = _snapshot.value.copy(
                                    progressFraction = (step.toFloat() / total.toFloat()).coerceIn(0f, 1f),
                                    progressStep = step,
                                    progressTotalSteps = total,
                                    previewBitmap = previewBmp ?: _snapshot.value.previewBitmap,
                                )
                            }
                            "complete" -> {
                                val b64 = msg.optString("image")
                                if (b64.isEmpty()) throw IOException("لم تُستلم بيانات الصورة النهائية")
                                val w = msg.optInt("width", params.width)
                                val h = msg.optInt("height", params.height)
                                val ch = msg.optInt("channels", 3)
                                val fmt = msg.optString("format", "raw")
                                finalSeed = msg.optLong("seed", finalSeed)
                                finalBitmap = decodeImagePayload(b64, fmt, w, h, ch)
                                    ?: throw IOException("تعذّر فك ترميز الصورة المولّدة")
                            }
                            "error" -> {
                                val errText = msg.optString("message").ifBlank { "خطأ غير معروف أثناء التوليد" }
                                throw IOException(errText)
                            }
                        }
                    }
                }
            }

            val bmp = finalBitmap ?: throw IOException("انتهى الاتصال قبل اكتمال الصورة")
            val durationMs = System.currentTimeMillis() - startMs
            val id = UUID.randomUUID().toString()
            val outFile = File(galleryDir, "img_${id.take(10)}.png")
            FileOutputStream(outFile).use { fos ->
                bmp.compress(Bitmap.CompressFormat.PNG, 100, fos)
            }

            val record = GeneratedImageRecord(
                id = id,
                modelName = model.name,
                backendLabel = model.backend.labelAr,
                prompt = params.prompt,
                negativePrompt = params.negativePrompt,
                width = bmp.width,
                height = bmp.height,
                steps = params.steps,
                cfg = params.cfg,
                seed = finalSeed,
                scheduler = params.scheduler,
                filePath = outFile.absolutePath,
                durationMs = durationMs,
            )
            saveGalleryHistory(listOf(record) + _gallery.value)

            _snapshot.value = _snapshot.value.copy(
                state = LocalDreamState.READY,
                progressFraction = 1f,
                latestBitmap = bmp,
                latestRecord = record,
                previewBitmap = null,
                errorMessage = null,
            )
            logStore.log("LOCAL_DREAM", "تم توليد صورة ${bmp.width}x${bmp.height} في ${durationMs / 1000.0}s (seed=$finalSeed)")
            Result.success(record)
        } catch (ce: CancellationException) {
            call.cancel()
            _snapshot.value = _snapshot.value.copy(state = LocalDreamState.READY, previewBitmap = null)
            throw ce
        } catch (t: Throwable) {
            val msg = t.message ?: "فشل توليد الصورة"
            logStore.log("LOCAL_DREAM", "خطأ التوليد: $msg", level = "ERR")
            _snapshot.value = _snapshot.value.copy(state = LocalDreamState.ERROR, errorMessage = msg, previewBitmap = null)
            Result.failure(t)
        } finally {
            activeCallRef.compareAndSet(call, null)
        }
    }

    fun abortGeneration() {
        activeCallRef.getAndSet(null)?.cancel()
    }

    suspend fun stopBackend() {
        lifecycleMutex.withLock {
            withContext(Dispatchers.IO) {
                abortGeneration()
                stopProcessLocked()
                _snapshot.value = _snapshot.value.copy(
                    state = LocalDreamState.IDLE,
                    activeModel = null,
                    activeResolution = null,
                    progressFraction = 0f,
                    previewBitmap = null,
                )
                logStore.log("LOCAL_DREAM", "تم إيقاف محرك Local Dream وتفريغ الذاكرة.")
            }
        }
    }

    private fun stopProcessLocked() {
        val p = currentProcess
        currentProcess = null
        currentPort = 0
        loadedModelId = null
        loadedResolution = null
        if (p != null) {
            runCatching { p.destroy() }
            if (!runCatching { p.waitFor(2, TimeUnit.SECONDS) }.getOrDefault(false)) {
                runCatching { p.destroyForcibly() }
            }
        }
    }

    private fun decodeImagePayload(
        b64: String,
        format: String,
        width: Int,
        height: Int,
        channels: Int,
    ): Bitmap? {
        val bytes = Base64.decode(b64, Base64.DEFAULT)
        if (format != "raw") {
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }
        val expected = width * height * channels
        if (bytes.size < expected || (channels != 3 && channels != 4)) return null
        val pixels = IntArray(width * height)
        var offset = 0
        for (i in pixels.indices) {
            val r = bytes[offset].toInt() and 0xFF
            val g = bytes[offset + 1].toInt() and 0xFF
            val b = bytes[offset + 2].toInt() and 0xFF
            val a = if (channels == 4) (bytes[offset + 3].toInt() and 0xFF) else 0xFF
            pixels[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
            offset += channels
        }
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
            setPixels(pixels, 0, width, 0, 0, width, height)
        }
    }

    private fun scanModelDirectory(dir: File, preferredName: String? = null): ImageModelEntry? {
        val files = dir.listFiles().orEmpty().filter { it.isFile }
        if (files.isEmpty()) return null

        val hasAnimaMarker = File(dir, "ANIMA").exists()
        val hasSdxlMarker = File(dir, "SDXL").exists() ||
            File(dir, "clip_2.mnn").exists() ||
            File(dir, "clip_2.bin").exists() ||
            File(dir, "text_encoder_2.mnn").exists() ||
            File(dir, "text_encoder_2.bin").exists() ||
            (File(dir, "swap_features.json").isFile &&
                runCatching { File(dir, "swap_features.json").readText().contains("sdxl", ignoreCase = true) }.getOrDefault(false))

        val hasUnetMnn = files.any { it.name.equals("unet.mnn", ignoreCase = true) }
        val hasAnyBin = files.any { it.name.endsWith(".bin", ignoreCase = true) }
        val hasAnyMnn = files.any { it.name.endsWith(".mnn", ignoreCase = true) }

        val backend = when {
            hasAnimaMarker -> ImageModelBackend.ANIMA_NPU
            hasSdxlMarker && !hasUnetMnn -> ImageModelBackend.SDXL_NPU
            hasSdxlMarker && hasUnetMnn -> ImageModelBackend.SDXL_CPU
            hasAnyBin -> ImageModelBackend.SD15_NPU
            hasAnyMnn -> ImageModelBackend.SD15_CPU
            else -> return null
        }

        val defaultSize = if (backend == ImageModelBackend.SDXL_NPU ||
            backend == ImageModelBackend.SDXL_CPU ||
            backend == ImageModelBackend.ANIMA_NPU
        ) 1024 else 512
        val resolutions = mutableListOf(ImageResolution(defaultSize, defaultSize))

        if (backend == ImageModelBackend.SD15_NPU) {
            val squareRe = Regex("^(\\d+)\\.patch$")
            val rectRe = Regex("^(\\d+)x(\\d+)\\.patch$")
            dir.listFiles()?.forEach { f ->
                if (!f.isFile) return@forEach
                squareRe.matchEntire(f.name)?.let { m ->
                    val s = m.groupValues[1].toIntOrNull()
                    if (s != null && s > 0) resolutions += ImageResolution(s, s)
                }
                rectRe.matchEntire(f.name)?.let { m ->
                    val w = m.groupValues[1].toIntOrNull()
                    val h = m.groupValues[2].toIntOrNull()
                    if (w != null && h != null && w > 0 && h > 0) resolutions += ImageResolution(w, h)
                }
            }
        } else if (backend == ImageModelBackend.SDXL_NPU || backend == ImageModelBackend.ANIMA_NPU) {
            resolutions += listOf(
                ImageResolution(896, 1152),
                ImageResolution(1152, 896),
                ImageResolution(768, 1024),
                ImageResolution(1024, 768),
            )
        }

        var defaultSteps = if (defaultSize == 1024) 20 else 25
        var defaultCfg = if (defaultSize == 1024) 5.5f else 7.0f
        var defaultScheduler = "dpm"

        val configFile = File(dir, "config.json")
        if (configFile.isFile) {
            runCatching {
                val obj = JSONObject(configFile.readText())
                obj.optDouble("default_steps").takeIf { !it.isNaN() }?.let { defaultSteps = it.toInt().coerceIn(1, 50) }
                obj.optDouble("default_cfg").takeIf { !it.isNaN() }?.let { defaultCfg = it.toFloat().coerceIn(1f, 20f) }
                obj.optString("default_scheduler").takeIf { it.isNotBlank() }?.let { defaultScheduler = it }
            }
        }

        val nameFile = File(dir, ".masa_model_name")
        val displayName = preferredName
            ?: (if (nameFile.isFile) runCatching { nameFile.readText().trim() }.getOrNull() else null)
            ?: dir.name

        val totalSize = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }

        return ImageModelEntry(
            id = dir.name,
            name = displayName,
            dirPath = dir.absolutePath,
            backend = backend,
            defaultWidth = defaultSize,
            defaultHeight = defaultSize,
            availableResolutions = resolutions.distinct(),
            useVPred = File(dir, "V_PRED").exists(),
            defaultSteps = defaultSteps,
            defaultCfg = defaultCfg,
            defaultScheduler = defaultScheduler,
            totalSizeBytes = totalSize,
            createdAt = dir.lastModified(),
        )
    }

    private fun findPatchFile(modelDir: File, res: ImageResolution): File? {
        if (res.width == res.height) {
            val sq = File(modelDir, "${res.width}.patch")
            if (sq.exists()) return sq
        }
        val rect = File(modelDir, "${res.width}x${res.height}.patch")
        return if (rect.exists()) rect else null
    }

    private fun flattenSingleSubdirectory(root: File) {
        val children = root.listFiles()?.filterNot { it.name.startsWith(".") } ?: return
        if (children.size == 1 && children[0].isDirectory) {
            val sub = children[0]
            sub.listFiles()?.forEach { child ->
                child.renameTo(File(root, child.name))
            }
            sub.delete()
        }
    }

    private fun uniqueModelDir(baseId: String): File {
        var candidate = File(modelsRootDir, baseId)
        var n = 2
        while (candidate.exists()) {
            candidate = File(modelsRootDir, "${baseId}_$n")
            n++
        }
        return candidate
    }

    private fun sanitizeId(raw: String): String =
        raw.replace(Regex("[^a-zA-Z0-9._\\-]"), "_").trim('_').take(48).ifBlank { "sd_model" }

    private fun queryDisplayName(uri: Uri): String {
        if (uri.scheme == "file") return File(uri.path.orEmpty()).name
        var name = ""
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) name = c.getString(idx) ?: ""
            }
        }
        return name
    }

    private fun isPortListening(port: Int): Boolean {
        return runCatching {
            Socket().use { s ->
                s.connect(InetSocketAddress("127.0.0.1", port), 500)
                true
            }
        }.getOrDefault(false)
    }

    private fun aspectRatioLabel(w: Int, h: Int): String = when {
        w == h -> "1:1"
        w * 4 == h * 3 -> "4:3"
        w * 3 == h * 4 -> "3:4"
        w * 3 == h * 2 -> "3:2"
        w * 2 == h * 3 -> "2:3"
        else -> "$w:$h"
    }

    companion object {
        const val CORE_BINARY_NAME = "libstable_diffusion_core.so"
    }
}
