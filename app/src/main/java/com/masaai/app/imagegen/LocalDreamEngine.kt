package com.masaai.app.imagegen

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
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
import java.io.ByteArrayOutputStream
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
 * Embedded Local Dream (xororz/local-dream v3.0.0-alpha.10) inference engine running
 * libstable_diffusion_core.so (+ libdit_engine.so for DiT models) as an isolated child process
 * with Qualcomm QAIRT 2.51.0 QNN NPU runtime libraries, img2img, full modern schedulers, and
 * proper SDXL/SD1.5/DiT resolution & aspect-ratio handling.
 */
class LocalDreamEngine(
    private val context: Context,
    private val logStore: CrashAndLogStore,
    private val onBeforeStartHeavyEngine: suspend () -> Unit,
) {
    private val modelsRootDir = File(context.filesDir, "local_dream_models").apply { mkdirs() }
    private val galleryDir = File(context.filesDir, "generated_images").apply { mkdirs() }
    private val qnnRuntimeDir = File(context.filesDir, "qnn_runtime").apply { mkdirs() }
    private val img2ImgCacheDir = File(context.cacheDir, "img2img_inputs").apply { mkdirs() }
    private val galleryIndexFile = File(galleryDir, "history.json")

    private val lifecycleMutex = Mutex()
    private var currentProcess: Process? = null
    private var currentPort: Int = 0
    private var loadedModelId: String? = null
    private var loadedBackendSignature: String? = null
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
        .writeTimeout(120, TimeUnit.SECONDS)
        .build()

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    init {
        refreshModels()
        loadGalleryHistory()
    }

    fun isCoreBinaryAvailable(): Boolean =
        File(context.applicationInfo.nativeLibraryDir, CORE_BINARY_NAME).exists()

    fun isDitEngineAvailable(): Boolean =
        File(context.applicationInfo.nativeLibraryDir, DIT_ENGINE_LIB).exists()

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
     * Stages a user-selected image URI into local cache for img2img generation.
     */
    suspend fun stageInputImage(uri: Uri): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            img2ImgCacheDir.mkdirs()
            val out = File(img2ImgCacheDir, "src_${System.currentTimeMillis()}.png")
            val bmp = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
                ?: throw IllegalStateException("تعذّر قراءة الصورة المختارة")
            FileOutputStream(out).use { fos ->
                bmp.compress(Bitmap.CompressFormat.PNG, 100, fos)
            }
            bmp.recycle()
            out.absolutePath
        }
    }

    /**
     * Imports a Local Dream QNN/MNN/DiT .zip package (either downloaded for Local Dream or exported by NPU Forge).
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

                val hasBin = targetDir.listFiles().orEmpty().any { it.isFile && it.name.endsWith(".bin", true) }
                if (hasBin) {
                    runCatching { File(targetDir, "npucustom").createNewFile() }
                }

                val entry = scanModelDirectory(targetDir, preferredName = rawName)
                    ?: throw IllegalStateException(
                        "لم يتم العثور على ملفات نموذج QNN (.bin) أو MNN (.mnn) أو DiT (.safetensors/.gguf) داخل ZIP. الملفات: ${extractedNames.joinToString(", ")}",
                    )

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

    /**
     * Prepares the shared QAIRT 2.51.0 + DiT Hexagon FastRPC skels runtime directory.
     * Shared by Local Dream (image) and FastWan2.2 (NPU video).
     */
    fun prepareSharedRuntimeDir(): File {
        val stampFile = File(qnnRuntimeDir, ".runtime_stamp")
        val targetStamp = "localdream_qnn_v300a10_dit_qairt251"
        val qnnAssets = runCatching { context.assets.list("qnnlibs") }.getOrNull().orEmpty()
        val ditAssets = runCatching { context.assets.list("ditlibs") }.getOrNull().orEmpty()
        if (qnnAssets.isEmpty() && ditAssets.isEmpty()) {
            return File(context.applicationInfo.nativeLibraryDir)
        }
        if (runCatching { stampFile.readText() }.getOrNull() != targetStamp) {
            qnnRuntimeDir.listFiles()?.forEach { runCatching { it.delete() } }
        }
        for (dirName in listOf("qnnlibs", "ditlibs")) {
            val list = if (dirName == "qnnlibs") qnnAssets else ditAssets
            for (fileName in list) {
                val dst = File(qnnRuntimeDir, fileName)
                if (!dst.exists() || dst.length() == 0L) {
                    runCatching {
                        context.assets.open("$dirName/$fileName").use { input ->
                            FileOutputStream(dst).use { output -> input.copyTo(output) }
                        }
                    }
                }
                dst.setReadable(true, false)
                dst.setExecutable(true, false)
            }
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
            val modelDir = File(model.dirPath)
            val patchFile = if (model.backend == ImageModelBackend.SD15_NPU && (resolution.width != 512 || resolution.height != 512)) {
                findPatchFile(modelDir, resolution)
            } else {
                null
            }
            val sig = "${model.id}|${patchFile?.name ?: "base"}|$lowRam"

            val proc = currentProcess
            if (proc != null && proc.isAlive && loadedModelId == model.id && loadedBackendSignature == sig && currentPort > 0) {
                _snapshot.value = _snapshot.value.copy(
                    state = LocalDreamState.READY,
                    activeModel = model,
                    activeResolution = resolution,
                    errorMessage = null,
                )
                return@withContext Result.success(currentPort)
            }

            // Enforce one heavy engine in memory: unload LLM/Video before starting Local Dream
            onBeforeStartHeavyEngine()
            stopProcessLocked()

            val coreBin = File(context.applicationInfo.nativeLibraryDir, CORE_BINARY_NAME)
            if (!coreBin.exists()) {
                val err = "محرك Local Dream ($CORE_BINARY_NAME) غير مدمج في هذه النسخة (يُدمج تلقائياً في بناء GitHub Actions)."
                _snapshot.value = _snapshot.value.copy(state = LocalDreamState.ERROR, errorMessage = err)
                return@withContext Result.failure(IllegalStateException(err))
            }

            val runtimeDir = prepareSharedRuntimeDir()
            val nativeDir = File(context.applicationInfo.nativeLibraryDir)
            val port = ServerSocket(0).use { it.localPort }

            val cmd = mutableListOf(
                coreBin.absolutePath,
                "--type", model.backend.cliType,
                "--model_dir", modelDir.absolutePath,
                "--port", port.toString(),
            )

            if (model.backend.isDit) {
                if (!isDitEngineAvailable()) {
                    val err = "محرك DiT NPU ($DIT_ENGINE_LIB) غير مدمج في هذه النسخة."
                    _snapshot.value = _snapshot.value.copy(state = LocalDreamState.ERROR, errorMessage = err)
                    return@withContext Result.failure(IllegalStateException(err))
                }
                cmd += listOf("--lib_dir", nativeDir.absolutePath)
                cmd += listOf("--qnn_lib_dir", runtimeDir.absolutePath)
                if (File(modelDir, "dit-convrot.safetensors").isFile) {
                    cmd += "--dit_convrot"
                }
                if (lowRam) cmd += "--lowram"
            } else if (model.backend.isNpu) {
                cmd += listOf("--lib_dir", runtimeDir.absolutePath)
            }

            // img2img is enabled natively (do NOT pass --no_img2img)
            if (patchFile != null) {
                cmd += listOf("--patch", patchFile.absolutePath)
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
                    env["TMPDIR"] = context.cacheDir.absolutePath
                    env["LD_LIBRARY_PATH"] = "${runtimeDir.absolutePath}:${nativeDir.absolutePath}:/system/lib64:/vendor/lib64:/vendor/lib64/egl"
                    env["DSP_LIBRARY_PATH"] = runtimeDir.absolutePath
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

            val deadline = System.currentTimeMillis() + 95_000L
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
            loadedBackendSignature = sig
            _snapshot.value = _snapshot.value.copy(
                state = LocalDreamState.READY,
                activeModel = model,
                activeResolution = resolution,
                errorMessage = null,
            )
            logStore.log("LOCAL_DREAM", "محرك Local Dream جاهز لـ ${model.name} ($resolution)")
            Result.success(port)
        }
    }

    suspend fun generateImage(
        model: ImageModelEntry,
        params: ImageGenParams,
    ): Result<GeneratedImageRecord> = withContext(Dispatchers.IO) {
        val modelDir = File(model.dirPath)
        val requestedRes = ImageResolution(params.width, params.height, params.aspectRatio)
        val portRes = ensureBackendRunning(model, requestedRes, lowRam = params.lowRam)
        if (portRes.isFailure) {
            return@withContext Result.failure(portRes.exceptionOrNull() ?: IllegalStateException("فشل تشغيل محرك الصور"))
        }
        val port = portRes.getOrThrow()

        // Compute exact canvas dimensions vs target visible dimensions matching xororz/local-dream:
        // - SDXL / Anima: UNet runs on fixed 1024x1024 canvas and crops via `aspect_ratio` ("16:9", "3:4", etc.)
        // - SD 1.5 NPU: uses native 512x512 or matching .patch size; if no .patch exists for non-512, crops cleanly post-decode
        // - SD 1.5 CPU & DiT (Z-Image, FLUX.2 Klein, AnimaDiT): accept arbitrary width x height directly!
        val hasMatchingSd15Patch = model.backend == ImageModelBackend.SD15_NPU &&
            (params.width == 512 && params.height == 512 || findPatchFile(modelDir, requestedRes) != null)

        val (canvasW, canvasH) = when {
            model.backend.usesFixedCanvas -> 1024 to 1024
            model.backend == ImageModelBackend.SD15_NPU && !hasMatchingSd15Patch -> 512 to 512
            else -> params.width to params.height
        }

        val aspectStr = params.aspectRatio.ifBlank { ImageResolution.computeGcdAspect(params.width, params.height) }
        val (effectiveW, effectiveH) = if (model.backend.usesFixedCanvas) {
            computeAspectTargetSize(aspectStr, canvasMax = 1024) ?: (1024 to 1024)
        } else if (model.backend == ImageModelBackend.SD15_NPU && !hasMatchingSd15Patch) {
            computeAspectTargetSize(aspectStr, canvasMax = 512) ?: (512 to 512)
        } else {
            params.width to params.height
        }

        val encodedInputImage = params.inputImagePath?.takeIf { File(it).isFile }?.let { path ->
            encodeImg2ImgPngBase64(
                imagePath = path,
                targetW = effectiveW,
                targetH = effectiveH,
                canvasW = canvasW,
                canvasH = canvasH,
            )
        }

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
            put("width", canvasW)
            put("height", canvasH)
            put("scheduler", params.scheduler)
            put("preview_format", "jpeg")
            put("output_format", "jpeg")
            put("show_diffusion_process", params.showPreview)
            put("show_diffusion_stride", 2)
            put("use_opencl", false)
            put("denoise_strength", params.denoiseStrength.toDouble().coerceIn(0.1, 1.0))
            put("aspect_ratio", aspectStr)
            params.seed?.let { put("seed", it) }
            if (encodedInputImage != null) {
                put("image", encodedInputImage)
            }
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
                                        width = effectiveW,
                                        height = effectiveH,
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
                                val w = msg.optInt("width", effectiveW)
                                val h = msg.optInt("height", effectiveH)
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

            var bmp = finalBitmap ?: throw IOException("انتهى الاتصال قبل اكتمال الصورة")
            // For SD 1.5 NPU without a matching .patch file, if user chose a non-1:1 aspect ratio and backend returned 512x512,
            // center-crop cleanly to the exact chosen aspect ratio so resolution selection ALWAYS works predictably!
            if (model.backend == ImageModelBackend.SD15_NPU && !hasMatchingSd15Patch && aspectStr != "1:1") {
                if (bmp.width == 512 && bmp.height == 512 && (effectiveW != 512 || effectiveH != 512)) {
                    val left = ((bmp.width - effectiveW) / 2).coerceAtLeast(0)
                    val top = ((bmp.height - effectiveH) / 2).coerceAtLeast(0)
                    val cropped = Bitmap.createBitmap(bmp, left, top, effectiveW.coerceAtMost(bmp.width - left), effectiveH.coerceAtMost(bmp.height - top))
                    bmp.recycle()
                    bmp = cropped
                }
            }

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
                isImg2Img = encodedInputImage != null,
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
            logStore.log(
                "LOCAL_DREAM",
                "تم توليد صورة ${bmp.width}×${bmp.height} (${if (record.isImg2Img) "img2img" else "txt2img"}, ${params.scheduler}) في ${durationMs / 1000.0}s",
            )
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
        loadedBackendSignature = null
        if (p != null) {
            runCatching { p.destroy() }
            if (!runCatching { p.waitFor(2, TimeUnit.SECONDS) }.getOrDefault(false)) {
                runCatching { p.destroyForcibly() }
            }
        }
    }

    private fun encodeImg2ImgPngBase64(
        imagePath: String,
        targetW: Int,
        targetH: Int,
        canvasW: Int,
        canvasH: Int,
    ): String? {
        val src = BitmapFactory.decodeFile(imagePath) ?: return null
        return try {
            // Center-crop source to match target aspect ratio so image isn't squished
            val targetRatio = targetW.toFloat() / targetH.coerceAtLeast(1).toFloat()
            val srcRatio = src.width.toFloat() / src.height.coerceAtLeast(1).toFloat()
            val cropped = if (kotlin.math.abs(srcRatio - targetRatio) > 0.02f) {
                if (srcRatio > targetRatio) {
                    val cropW = (src.height * targetRatio).toInt().coerceIn(1, src.width)
                    val x = (src.width - cropW) / 2
                    Bitmap.createBitmap(src, x, 0, cropW, src.height)
                } else {
                    val cropH = (src.width / targetRatio).toInt().coerceIn(1, src.height)
                    val y = (src.height - cropH) / 2
                    Bitmap.createBitmap(src, 0, y, src.width, cropH)
                }
            } else {
                src
            }
            val scaled = if (cropped.width != targetW || cropped.height != targetH) {
                Bitmap.createScaledBitmap(cropped, targetW, targetH, true)
            } else {
                cropped
            }
            val finalBmp = if (scaled.width != canvasW || scaled.height != canvasH) {
                val canvasBmp = Bitmap.createBitmap(canvasW, canvasH, Bitmap.Config.ARGB_8888)
                val c = Canvas(canvasBmp)
                c.drawColor(Color.BLACK)
                val left = ((canvasW - scaled.width) / 2).toFloat()
                val top = ((canvasH - scaled.height) / 2).toFloat()
                c.drawBitmap(scaled, left, top, null)
                canvasBmp
            } else {
                scaled
            }
            val baos = ByteArrayOutputStream()
            finalBmp.compress(Bitmap.CompressFormat.PNG, 100, baos)
            if (finalBmp !== scaled) finalBmp.recycle()
            if (scaled !== cropped) scaled.recycle()
            if (cropped !== src) cropped.recycle()
            Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
        } finally {
            src.recycle()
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

        val hasDitWeights = File(dir, "dit.safetensors").exists() ||
            File(dir, "dit-convrot.safetensors").exists() ||
            File(dir, "dit.gguf").exists()
        val hasLlmGguf = File(dir, "llm.gguf").exists()
        val hasVaeSt = File(dir, "vae.safetensors").exists()

        val nameHint = (preferredName ?: dir.name).lowercase()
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
            hasDitWeights && hasLlmGguf && hasVaeSt -> when {
                nameHint.contains("klein") || nameHint.contains("flux") -> ImageModelBackend.KLEIN_NPU
                nameHint.contains("anima") -> ImageModelBackend.ANIMA_DIT_NPU
                else -> ImageModelBackend.ZIMAGE_NPU
            }
            hasAnimaMarker -> ImageModelBackend.ANIMA_NPU
            hasSdxlMarker && !hasUnetMnn -> ImageModelBackend.SDXL_NPU
            hasSdxlMarker && hasUnetMnn -> ImageModelBackend.SDXL_CPU
            hasAnyBin -> ImageModelBackend.SD15_NPU
            hasAnyMnn -> ImageModelBackend.SD15_CPU
            else -> return null
        }

        val resolutions = buildAvailableResolutions(dir, backend)
        val defaultRes = resolutions.first()

        var defaultSteps = when {
            backend.isDit -> 8
            backend.usesFixedCanvas -> 20
            else -> 25
        }
        var defaultCfg = when {
            backend.isDit -> 1.0f
            backend.usesFixedCanvas -> 5.5f
            else -> 7.0f
        }
        var defaultScheduler = if (backend.isDit) "euler" else "dpm_karras"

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
            defaultWidth = defaultRes.width,
            defaultHeight = defaultRes.height,
            availableResolutions = resolutions,
            useVPred = File(dir, "V_PRED").exists(),
            defaultSteps = defaultSteps,
            defaultCfg = defaultCfg,
            defaultScheduler = defaultScheduler,
            totalSizeBytes = totalSize,
            createdAt = dir.lastModified(),
        )
    }

    private fun buildAvailableResolutions(dir: File, backend: ImageModelBackend): List<ImageResolution> {
        val list = mutableListOf<ImageResolution>()
        when {
            backend.usesFixedCanvas -> {
                // SDXL / Anima: fixed 1024 canvas with native aspect-ratio padding (11 rich ratios!)
                list += listOf(
                    ImageResolution(1024, 1024, "1:1", hasNativePatch = true),
                    ImageResolution(768, 1024, "3:4", hasNativePatch = true),
                    ImageResolution(1024, 768, "4:3", hasNativePatch = true),
                    ImageResolution(680, 1024, "2:3", hasNativePatch = true),
                    ImageResolution(1024, 680, "3:2", hasNativePatch = true),
                    ImageResolution(576, 1024, "9:16", hasNativePatch = true),
                    ImageResolution(1024, 576, "16:9", hasNativePatch = true),
                    ImageResolution(816, 1024, "4:5", hasNativePatch = true),
                    ImageResolution(1024, 816, "5:4", hasNativePatch = true),
                    ImageResolution(432, 1024, "9:21", hasNativePatch = true),
                    ImageResolution(1024, 432, "21:9", hasNativePatch = true),
                )
            }
            backend.isDit -> {
                // DiT models (Z-Image, FLUX.2 Klein, Anima DiT) support free multiples of 32 up to 1280
                list += listOf(
                    ImageResolution(1024, 1024, "1:1", hasNativePatch = true),
                    ImageResolution(768, 1024, "3:4", hasNativePatch = true),
                    ImageResolution(1024, 768, "4:3", hasNativePatch = true),
                    ImageResolution(704, 1024, "2:3", hasNativePatch = true),
                    ImageResolution(1024, 704, "3:2", hasNativePatch = true),
                    ImageResolution(576, 1024, "9:16", hasNativePatch = true),
                    ImageResolution(1024, 576, "16:9", hasNativePatch = true),
                    ImageResolution(768, 768, "1:1 سريع", hasNativePatch = true),
                    ImageResolution(512, 768, "2:3 سريع", hasNativePatch = true),
                    ImageResolution(768, 512, "3:2 سريع", hasNativePatch = true),
                )
            }
            backend == ImageModelBackend.SD15_CPU -> {
                list += listOf(
                    ImageResolution(512, 512, "1:1", hasNativePatch = true),
                    ImageResolution(384, 512, "3:4", hasNativePatch = true),
                    ImageResolution(512, 384, "4:3", hasNativePatch = true),
                    ImageResolution(512, 768, "2:3", hasNativePatch = true),
                    ImageResolution(768, 512, "3:2", hasNativePatch = true),
                    ImageResolution(384, 640, "9:16", hasNativePatch = true),
                    ImageResolution(640, 384, "16:9", hasNativePatch = true),
                    ImageResolution(640, 640, "1:1 وسط", hasNativePatch = true),
                    ImageResolution(768, 768, "1:1 HD", hasNativePatch = true),
                )
            }
            else -> {
                // SD 1.5 NPU: always include 512x512 + any discovered .patch resolutions + rich aspect-ratio presets!
                list += ImageResolution(512, 512, "1:1", hasNativePatch = true)
                val squareRe = Regex("^(\\d+)\\.patch$")
                val rectRe = Regex("^(\\d+)x(\\d+)\\.patch$")
                dir.listFiles()?.forEach { f ->
                    if (!f.isFile) return@forEach
                    squareRe.matchEntire(f.name)?.let { m ->
                        val s = m.groupValues[1].toIntOrNull()
                        if (s != null && s > 0) {
                            list += ImageResolution(s, s, "1:1 (Patch)", hasNativePatch = true)
                        }
                    }
                    rectRe.matchEntire(f.name)?.let { m ->
                        val w = m.groupValues[1].toIntOrNull()
                        val h = m.groupValues[2].toIntOrNull()
                        if (w != null && h != null && w > 0 && h > 0) {
                            list += ImageResolution(w, h, ImageResolution.computeGcdAspect(w, h) + " (Patch)", hasNativePatch = true)
                        }
                    }
                }
                val standardSd15Aspects = listOf(
                    ImageResolution(384, 512, "3:4"),
                    ImageResolution(512, 384, "4:3"),
                    ImageResolution(336, 512, "2:3"),
                    ImageResolution(512, 336, "3:2"),
                    ImageResolution(288, 512, "9:16"),
                    ImageResolution(512, 288, "16:9"),
                    ImageResolution(408, 512, "4:5"),
                    ImageResolution(512, 408, "5:4"),
                )
                for (preset in standardSd15Aspects) {
                    if (list.none { it.width == preset.width && it.height == preset.height }) {
                        list += preset
                    }
                }
            }
        }
        return list.distinctBy { "${it.width}x${it.height}" }
    }

    private fun computeAspectTargetSize(aspectRatio: String, canvasMax: Int): Pair<Int, Int>? {
        val clean = aspectRatio.substringBefore(' ').trim()
        val parts = clean.split(":")
        if (parts.size != 2) return null
        val rw = parts[0].toIntOrNull() ?: return null
        val rh = parts[1].toIntOrNull() ?: return null
        if (rw <= 0 || rh <= 0 || rw == rh) return null
        return if (rw >= rh) {
            val th = ((canvasMax.toDouble() * rh / rw).toInt() / 8 * 8).coerceAtLeast(8)
            canvasMax to th
        } else {
            val tw = ((canvasMax.toDouble() * rw / rh).toInt() / 8 * 8).coerceAtLeast(8)
            tw to canvasMax
        }
    }

    private fun findPatchFile(modelDir: File, res: ImageResolution): File? {
        if (res.width == res.height) {
            val sq = File(modelDir, "${res.width}.patch")
            if (sq.exists()) return sq
        }
        val rect = File(modelDir, "${res.width}x${res.height}.patch")
        return if (rect.exists()) rect else null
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

    private fun isPortListening(port: Int): Boolean = runCatching {
        Socket().use { s ->
            s.connect(InetSocketAddress("127.0.0.1", port), 500)
            true
        }
    }.getOrDefault(false)

    companion object {
        const val CORE_BINARY_NAME = "libstable_diffusion_core.so"
        const val DIT_ENGINE_LIB = "libdit_engine.so"
    }
}
