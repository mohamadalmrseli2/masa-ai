package com.masaai.app.videogen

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
import com.masaai.app.imagegen.LocalDreamEngine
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
 * Multi-model on-device Video Generation Engine supporting TWO native Android ARM64 backends:
 * 1. Hexagon NPU DiT Engine (`libstable_diffusion_core.so` + `libdit_engine.so`) -> FastWan2.2 TI2V 5B (3 steps, T2V & I2V).
 * 2. Universal GGUF Engine (`libmasa_sd_cli.so` from leejet/stable-diffusion.cpp, Vulkan + CPU) ->
 *    Wan 2.1 T2V 1.3B (GGUF ~1.2 GB), LTX-Video 2B 0.9.8 Distilled / LTX-2.3 (GGUF), Wan 2.2 TI2V 5B (GGUF).
 */
class VideoGenEngine(
    private val context: Context,
    private val logStore: CrashAndLogStore,
    private val localDreamEngine: LocalDreamEngine,
    private val onBeforeStartHeavyEngine: suspend () -> Unit,
) {
    private val modelsRootDir = File(context.filesDir, "video_models").apply { mkdirs() }
    private val galleryDir = File(context.filesDir, "generated_videos").apply { mkdirs() }
    private val galleryIndexFile = File(galleryDir, "video_history.json")
    private val initImgCacheDir = File(context.cacheDir, "video_init_images").apply { mkdirs() }

    private val lifecycleMutex = Mutex()
    private var activeProcess: Process? = null
    private val activeCallRef = AtomicReference<Call?>(null)

    private val _snapshot = MutableStateFlow(VideoGenSnapshot())
    val snapshot: StateFlow<VideoGenSnapshot> = _snapshot.asStateFlow()

    private val _models = MutableStateFlow<List<VideoModelEntry>>(emptyList())
    val models: StateFlow<List<VideoModelEntry>> = _models.asStateFlow()

    private val _gallery = MutableStateFlow<List<GeneratedVideoRecord>>(emptyList())
    val gallery: StateFlow<List<GeneratedVideoRecord>> = _gallery.asStateFlow()

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .build()

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    init {
        refreshModels()
        loadGalleryHistory()
    }

    fun isNpuDitVideoAvailable(): Boolean =
        File(context.applicationInfo.nativeLibraryDir, LocalDreamEngine.CORE_BINARY_NAME).exists() &&
            File(context.applicationInfo.nativeLibraryDir, LocalDreamEngine.DIT_ENGINE_LIB).exists()

    fun isSdCppVideoAvailable(): Boolean =
        File(context.applicationInfo.nativeLibraryDir, SD_CLI_BINARY_NAME).exists()

    fun refreshModels() {
        val dirs = modelsRootDir.listFiles()?.filter { it.isDirectory }?.sortedByDescending { it.lastModified() } ?: emptyList()
        val scanned = dirs.mapNotNull { readModelEntry(it) }
        _models.value = scanned
    }

    private fun loadGalleryHistory() {
        if (!galleryIndexFile.exists()) return
        val loaded = runCatching {
            MasaJson.decodeFromString<List<GeneratedVideoRecord>>(galleryIndexFile.readText())
                .filter { File(it.filePath).exists() }
        }.getOrDefault(emptyList())
        _gallery.value = loaded
    }

    private fun saveGalleryHistory(list: List<GeneratedVideoRecord>) {
        _gallery.value = list
        runCatching { galleryIndexFile.writeText(MasaJson.encodeToString(list)) }
    }

    suspend fun stageInitImage(uri: Uri): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            initImgCacheDir.mkdirs()
            val out = File(initImgCacheDir, "i2v_${System.currentTimeMillis()}.png")
            val bmp = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
                ?: throw IllegalStateException("تعذّر قراءة صورة البداية")
            FileOutputStream(out).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bmp.recycle()
            out.absolutePath
        }
    }

    /**
     * Imports a video model bundle from a .zip archive (auto-detecting FastWan2.2 NPU vs Wan 2.1 / LTX-Video GGUF).
     */
    suspend fun importVideoZip(
        uri: Uri,
        preferredBackend: VideoEngineBackend? = null,
        onStatus: (String) -> Unit,
    ): Result<VideoModelEntry> = withContext(Dispatchers.IO) {
        runCatching {
            val rawName = queryDisplayName(uri).removeSuffix(".zip").ifBlank { "video_model_${System.currentTimeMillis()}" }
            val targetDir = uniqueModelDir(sanitizeId(rawName))
            targetDir.mkdirs()
            onStatus("جاري فك ضغط حزمة نموذج الفيديو: $rawName ...")
            try {
                var count = 0
                context.contentResolver.openInputStream(uri)?.use { rawIn ->
                    ZipInputStream(BufferedInputStream(rawIn, 256 * 1024)).use { zis ->
                        val buf = ByteArray(128 * 1024)
                        while (true) {
                            val entry = zis.nextEntry ?: break
                            val norm = entry.name.replace('\\', '/').trimStart('/')
                            if (entry.isDirectory || norm.isEmpty() || norm.contains("..") || norm.contains("__MACOSX")) {
                                zis.closeEntry()
                                continue
                            }
                            val base = norm.substringAfterLast('/')
                            if (base.isEmpty() || base.startsWith(".")) {
                                zis.closeEntry()
                                continue
                            }
                            val outFile = File(targetDir, base)
                            FileOutputStream(outFile).use { fos ->
                                while (true) {
                                    val n = zis.read(buf)
                                    if (n <= 0) break
                                    fos.write(buf, 0, n)
                                }
                            }
                            count++
                            onStatus("تم استخراج $count ملفاً ($base)...")
                            zis.closeEntry()
                        }
                    }
                } ?: throw IllegalStateException("تعذّر فتح ملف ZIP")

                val meta = detectAndSaveMetadata(targetDir, rawName, preferredBackend)
                    ?: throw IllegalStateException("لم يتم العثور على ملفات نموذج فيديو صالحة (.gguf / .safetensors) داخل الأرشيف.")
                refreshModels()
                logStore.log("VIDEO", "تم استيراد نموذج الفيديو ${meta.name} (${meta.backend.labelAr})")
                meta
            } catch (t: Throwable) {
                runCatching { targetDir.deleteRecursively() }
                throw t
            }
        }
    }

    /**
     * Imports separate model files (DiT/Main model + VAE + Text Encoder) chosen directly from Android storage!
     * Ideal for Hugging Face downloads of Wan 2.1 1.3B GGUF, LTX-Video 2B 0.9.8 Distilled GGUF, or FastWan2.2 NPU.
     */
    suspend fun importSeparateFiles(
        name: String,
        backend: VideoEngineBackend,
        ditUri: Uri,
        vaeUri: Uri?,
        textEncoderUri: Uri?,
        onStatus: (String) -> Unit,
    ): Result<VideoModelEntry> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanName = name.trim().ifBlank { "${backend.id}_${System.currentTimeMillis() % 10000}" }
            val targetDir = uniqueModelDir(sanitizeId(cleanName))
            targetDir.mkdirs()
            try {
                val ditOrigName = queryDisplayName(ditUri).ifBlank { "dit.gguf" }
                val ditTargetName = if (backend.isNpuDit) {
                    if (ditOrigName.contains("convrot", true)) "dit-convrot.safetensors" else "dit.safetensors"
                } else {
                    ditOrigName
                }
                onStatus("جاري نسخ نموذج الفيديو الرئيسي ($ditOrigName)...")
                copyUriToFile(ditUri, File(targetDir, ditTargetName))

                var vaeTargetName = ""
                if (vaeUri != null) {
                    val vaeOrig = queryDisplayName(vaeUri).ifBlank { "vae.safetensors" }
                    vaeTargetName = if (backend.isNpuDit) "vae.safetensors" else vaeOrig
                    onStatus("جاري نسخ ملف VAE ($vaeOrig)...")
                    copyUriToFile(vaeUri, File(targetDir, vaeTargetName))
                }

                var teTargetName = ""
                if (textEncoderUri != null) {
                    val teOrig = queryDisplayName(textEncoderUri).ifBlank { "llm.gguf" }
                    teTargetName = if (backend.isNpuDit) "llm.gguf" else teOrig
                    onStatus("جاري نسخ ملف Text Encoder ($teOrig)...")
                    copyUriToFile(textEncoderUri, File(targetDir, teTargetName))
                }

                val entry = VideoModelEntry(
                    id = targetDir.name,
                    name = cleanName,
                    dirPath = targetDir.absolutePath,
                    backend = backend,
                    ditFileName = ditTargetName,
                    vaeFileName = vaeTargetName,
                    textEncoderFileName = teTargetName,
                    totalSizeBytes = targetDir.walkTopDown().filter { it.isFile }.sumOf { it.length() },
                )
                File(targetDir, ".masa_video_meta.json").writeText(MasaJson.encodeToString(entry))
                refreshModels()
                logStore.log("VIDEO", "تم إعداد نموذج الفيديو ${entry.name} (${entry.backend.labelAr})")
                entry
            } catch (t: Throwable) {
                runCatching { targetDir.deleteRecursively() }
                throw t
            }
        }
    }

    suspend fun deleteModel(model: VideoModelEntry) = withContext(Dispatchers.IO) {
        abortAndStop()
        runCatching { File(model.dirPath).deleteRecursively() }
        refreshModels()
        logStore.log("VIDEO", "تم حذف نموذج الفيديو: ${model.name}")
    }

    suspend fun deleteGalleryVideo(record: GeneratedVideoRecord) = withContext(Dispatchers.IO) {
        runCatching { File(record.filePath).delete() }
        record.thumbnailPath?.let { runCatching { File(it).delete() } }
        saveGalleryHistory(_gallery.value.filterNot { it.id == record.id })
    }

    suspend fun saveVideoToDeviceGallery(record: GeneratedVideoRecord): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val src = File(record.filePath)
            if (!src.exists()) throw IllegalStateException("ملف الفيديو غير موجود")
            val filename = "MasaAi_Video_${record.id.take(8)}.mp4"
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, filename)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/MasaAi")
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("تعذّر الحفظ في معرض الفيديو")
            resolver.openOutputStream(uri)?.use { out ->
                src.inputStream().use { input -> input.copyTo(out) }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Video.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            }
            filename
        }
    }

    suspend fun generateVideo(
        model: VideoModelEntry,
        params: VideoGenParams,
    ): Result<GeneratedVideoRecord> = lifecycleMutex.withLock {
        withContext(Dispatchers.IO) {
            // Strictly enforce one heavy engine in memory (unload LLM + Local Dream first)
            onBeforeStartHeavyEngine()
            stopProcessLocked()

            if (model.backend.isNpuDit) {
                generateWithFastWanNpu(model, params)
            } else {
                generateWithStableDiffusionCpp(model, params)
            }
        }
    }

    /**
     * Engine 1: FastWan2.2 TI2V 5B on Snapdragon 8 Gen 3 Hexagon NPU via libstable_diffusion_core.so + libdit_engine.so.
     */
    private suspend fun generateWithFastWanNpu(
        model: VideoModelEntry,
        params: VideoGenParams,
    ): Result<GeneratedVideoRecord> {
        val nativeDir = File(context.applicationInfo.nativeLibraryDir)
        val coreBin = File(nativeDir, LocalDreamEngine.CORE_BINARY_NAME)
        val ditLib = File(nativeDir, LocalDreamEngine.DIT_ENGINE_LIB)
        if (!coreBin.exists() || !ditLib.exists()) {
            val err = "محرك فيديو NPU (libdit_engine.so) غير مدمج في هذه النسخة."
            _snapshot.value = _snapshot.value.copy(state = VideoGenState.ERROR, errorMessage = err)
            return Result.failure(IllegalStateException(err))
        }

        val modelDir = File(model.dirPath)
        val runtimeDir = localDreamEngine.prepareSharedRuntimeDir()
        val port = ServerSocket(0).use { it.localPort }

        val cmd = mutableListOf(
            coreBin.absolutePath,
            "--type", "fastwan",
            "--model_dir", modelDir.absolutePath,
            "--port", port.toString(),
            "--lib_dir", nativeDir.absolutePath,
            "--qnn_lib_dir", runtimeDir.absolutePath,
        )
        if (File(modelDir, "dit-convrot.safetensors").isFile) {
            cmd += "--dit_convrot"
        }
        if (params.lowRam) {
            cmd += "--lowram"
        }

        _snapshot.value = _snapshot.value.copy(
            state = VideoGenState.STARTING,
            activeModel = model,
            progressFraction = 0.05f,
            statusDetail = "جاري تشغيل FastWan2.2 على Hexagon NPU...",
            errorMessage = null,
        )
        logStore.log("VIDEO", "تشغيل FastWan2.2 NPU (port=$port): ${cmd.drop(1).joinToString(" ")}")

        val recentErr = StringBuilder()
        val process = try {
            ProcessBuilder(cmd).apply {
                directory(modelDir)
                redirectErrorStream(true)
                val env = environment()
                env["TMPDIR"] = context.cacheDir.absolutePath
                env["GGML_HEXAGON_MBUF"] = "512"
                env["LD_LIBRARY_PATH"] = "${runtimeDir.absolutePath}:${nativeDir.absolutePath}:/system/lib64:/vendor/lib64:/vendor/lib64/egl"
                env["DSP_LIBRARY_PATH"] = runtimeDir.absolutePath
                env["ADSP_LIBRARY_PATH"] = "${runtimeDir.absolutePath};/system/lib/rfsa/adsp;/system/vendor/lib/rfsa/adsp;/dsp"
            }.start()
        } catch (t: Throwable) {
            val err = "فشل إطلاق محرك الفيديو NPU: ${t.message}"
            _snapshot.value = _snapshot.value.copy(state = VideoGenState.ERROR, errorMessage = err)
            return Result.failure(t)
        }

        activeProcess = process
        Thread({
            runCatching {
                process.inputStream.bufferedReader().useLines { lines ->
                    lines.forEach { raw ->
                        val clean = raw.trim()
                        if (clean.isNotEmpty()) {
                            val isErr = clean.contains("error", true) || clean.contains("fail", true)
                            logStore.log("VIDEO_NPU", clean, level = if (isErr) "WARN" else "INFO")
                            if (isErr && recentErr.length < 800) {
                                synchronized(recentErr) { recentErr.appendLine(clean) }
                            }
                        }
                    }
                }
            }
        }, "masa-video-npu-stdout").apply { isDaemon = true; start() }

        val startMs = System.currentTimeMillis()
        try {
            val deadline = System.currentTimeMillis() + 120_000L
            var ready = false
            while (System.currentTimeMillis() < deadline) {
                if (!process.isAlive) {
                    val code = runCatching { process.exitValue() }.getOrDefault(-1)
                    val detail = synchronized(recentErr) { recentErr.toString().trim() }
                    throw IOException("توقف محرك FastWan NPU (code=$code)${if (detail.isNotBlank()) ": ${detail.lines().last()}" else ""}")
                }
                if (isPortListening(port)) {
                    ready = true
                    break
                }
                delay(400L)
            }
            if (!ready) throw IOException("انتهت مهلة تهيئة محرك FastWan NPU")

            val frames = (params.durationSeconds.coerceIn(1, 5) * 24) + 1
            val w = (params.width / 32) * 32
            val h = (params.height / 32) * 32

            val initImgB64 = params.initImagePath?.takeIf { File(it).isFile }?.let { path ->
                val src = BitmapFactory.decodeFile(path) ?: return@let null
                val scaled = Bitmap.createScaledBitmap(src, w, h, true)
                val baos = ByteArrayOutputStream()
                scaled.compress(Bitmap.CompressFormat.PNG, 100, baos)
                if (scaled !== src) scaled.recycle()
                src.recycle()
                Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
            }

            val payload = JSONObject().apply {
                put("prompt", params.prompt)
                put("negative_prompt", params.negativePrompt)
                put("steps", params.steps.coerceIn(1, 20))
                put("cfg", params.cfg.toDouble())
                put("width", w)
                put("height", h)
                put("video_frames", frames)
                put("scheduler", params.scheduler.ifBlank { "lcm" })
                put("preview_format", "jpeg")
                put("output_format", "jpeg")
                put("show_diffusion_process", false)
                put("use_opencl", false)
                put("denoise_strength", 0.85)
                params.seed?.let { put("seed", it) }
                if (initImgB64 != null) put("image", initImgB64)
            }

            _snapshot.value = _snapshot.value.copy(
                state = VideoGenState.GENERATING,
                progressFraction = 0.1f,
                statusDetail = "جاري توليد $frames إطاراً على NPU...",
            )

            val id = UUID.randomUUID().toString()
            val outMp4 = File(galleryDir, "vid_${id.take(10)}.mp4")
            val thumbFile = File(galleryDir, "thumb_${id.take(10)}.png")
            var finalSeed = params.seed ?: 0L
            var hasVideoBytes = false

            val req = Request.Builder()
                .url("http://127.0.0.1:$port/generate")
                .post(payload.toString().toRequestBody(jsonMediaType))
                .build()
            val call = httpClient.newCall(req)
            activeCallRef.set(call)

            FileOutputStream(outMp4).use { mp4Out ->
                call.execute().use { resp ->
                    if (!resp.isSuccessful) throw IOException("فشل توليد الفيديو (HTTP ${resp.code})")
                    val body = resp.body ?: throw IOException("استجابة فارغة من محرك الفيديو")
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
                                    _snapshot.value = _snapshot.value.copy(
                                        progressFraction = (step.toFloat() / total.toFloat()).coerceIn(0.05f, 0.96f),
                                        statusDetail = "خطوة الانتشار $step / $total على Hexagon NPU",
                                    )
                                }
                                "video" -> {
                                    val chunk = Base64.decode(msg.optString("data"), Base64.DEFAULT)
                                    if (chunk.isNotEmpty()) {
                                        mp4Out.write(chunk)
                                        hasVideoBytes = true
                                    }
                                }
                                "complete" -> {
                                    finalSeed = msg.optLong("seed", finalSeed)
                                    val thumbB64 = msg.optString("image")
                                    if (thumbB64.isNotEmpty()) {
                                        runCatching {
                                            val bytes = Base64.decode(thumbB64, Base64.DEFAULT)
                                            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                                            if (bmp != null) {
                                                FileOutputStream(thumbFile).use { bmp.compress(Bitmap.CompressFormat.PNG, 90, it) }
                                                bmp.recycle()
                                            }
                                        }
                                    }
                                }
                                "error" -> throw IOException(msg.optString("message").ifBlank { "خطأ في توليد الفيديو" })
                            }
                        }
                    }
                }
            }

            if (!hasVideoBytes || outMp4.length() < 1024L) {
                runCatching { outMp4.delete() }
                throw IOException("لم يُستلم ملف فيديو MP4 صالح من محرك NPU")
            }

            val record = GeneratedVideoRecord(
                id = id,
                modelName = model.name,
                backendLabel = model.backend.labelAr,
                prompt = params.prompt,
                width = w,
                height = h,
                fps = 24,
                durationSeconds = params.durationSeconds,
                steps = params.steps,
                seed = finalSeed,
                filePath = outMp4.absolutePath,
                thumbnailPath = thumbFile.takeIf { it.exists() }?.absolutePath,
                generationMs = System.currentTimeMillis() - startMs,
            )
            saveGalleryHistory(listOf(record) + _gallery.value)
            _snapshot.value = _snapshot.value.copy(
                state = VideoGenState.IDLE,
                progressFraction = 1f,
                statusDetail = "اكتمل توليد الفيديو!",
                latestRecord = record,
                errorMessage = null,
            )
            logStore.log("VIDEO", "اكتمل توليد فيديو FastWan NPU (${w}×${h}, ${record.generationMs / 1000.0}s)")
            return Result.success(record)
        } catch (ce: CancellationException) {
            activeCallRef.getAndSet(null)?.cancel()
            _snapshot.value = _snapshot.value.copy(state = VideoGenState.IDLE, statusDetail = "تم الإيقاف")
            throw ce
        } catch (t: Throwable) {
            val msg = t.message ?: "فشل توليد الفيديو على NPU"
            logStore.log("VIDEO", "خطأ FastWan NPU: $msg", level = "ERR")
            _snapshot.value = _snapshot.value.copy(state = VideoGenState.ERROR, errorMessage = msg)
            return Result.failure(t)
        } finally {
            activeCallRef.set(null)
            stopProcessLocked()
        }
    }

    /**
     * Engine 2: Universal GGUF Video Engine via leejet/stable-diffusion.cpp (`libmasa_sd_cli.so`, Vulkan + CPU).
     * Supports Wan 2.1 T2V 1.3B GGUF (~1.2 GB), LTX-Video 2B 0.9.8 Distilled / LTX-2.3 GGUF, and Wan 2.2 GGUF!
     */
    private suspend fun generateWithStableDiffusionCpp(
        model: VideoModelEntry,
        params: VideoGenParams,
    ): Result<GeneratedVideoRecord> {
        val nativeDir = File(context.applicationInfo.nativeLibraryDir)
        val sdCli = File(nativeDir, SD_CLI_BINARY_NAME)
        if (!sdCli.exists()) {
            val err = "محرك الفيديو GGUF ($SD_CLI_BINARY_NAME) غير مدمج في هذه النسخة (يُبنى تلقائياً في GitHub Actions)."
            _snapshot.value = _snapshot.value.copy(state = VideoGenState.ERROR, errorMessage = err)
            return Result.failure(IllegalStateException(err))
        }

        val modelDir = File(model.dirPath)
        val ditFile = File(modelDir, model.ditFileName)
        if (!ditFile.exists()) {
            val err = "ملف النموذج الرئيسي غير موجود: ${model.ditFileName}"
            _snapshot.value = _snapshot.value.copy(state = VideoGenState.ERROR, errorMessage = err)
            return Result.failure(IllegalStateException(err))
        }

        val id = UUID.randomUUID().toString()
        val framesDir = File(context.cacheDir, "sd_video_frames_${id.take(8)}").apply {
            deleteRecursively()
            mkdirs()
        }
        val outPattern = File(framesDir, "frame_%03d.png")
        val w = (params.width / 32) * 32
        val h = (params.height / 32) * 32
        val fps = params.fps.coerceIn(8, 24)
        // Wan & LTX prefer frame counts of 4k+1 (e.g., 17, 25, 33, 49)
        val rawFrames = (params.durationSeconds.coerceIn(1, 5) * fps).coerceIn(9, 65)
        val alignedFrames = (((rawFrames - 1) / 4) * 4 + 1).coerceAtLeast(9)

        val cmd = mutableListOf(
            sdCli.absolutePath,
            "-M", "vid_gen",
            "--diffusion-model", ditFile.absolutePath,
            "-p", params.prompt,
            "-n", params.negativePrompt,
            "-W", w.toString(),
            "-H", h.toString(),
            "--video-frames", alignedFrames.toString(),
            "--fps", fps.toString(),
            "--steps", params.steps.coerceIn(1, 50).toString(),
            "--cfg-scale", String.format(java.util.Locale.US, "%.2f", params.cfg),
            "--sampling-method", params.scheduler.ifBlank { "euler" },
            "--flow-shift", String.format(java.util.Locale.US, "%.1f", params.flowShift),
            "--threads", "6",
            "--vae-tiling",
            "-o", outPattern.absolutePath,
        )

        if (model.vaeFileName.isNotBlank()) {
            val vaeFile = File(modelDir, model.vaeFileName)
            if (vaeFile.exists()) {
                cmd += listOf("--vae", vaeFile.absolutePath)
            }
        }
        if (model.textEncoderFileName.isNotBlank()) {
            val teFile = File(modelDir, model.textEncoderFileName)
            if (teFile.exists()) {
                val teNameLower = teFile.name.lowercase()
                val teFlag = if (teNameLower.contains("t5") || model.backend == VideoEngineBackend.WAN21_GGUF || model.backend == VideoEngineBackend.WAN22_GGUF) {
                    "--t5xxl"
                } else {
                    "--llm"
                }
                cmd += listOf(teFlag, teFile.absolutePath)
            }
        }
        if (params.seed != null) {
            cmd += listOf("-s", params.seed.toString())
        }
        if (!params.initImagePath.isNullOrBlank() && File(params.initImagePath).isFile) {
            cmd += listOf("--init-img", params.initImagePath)
        }
        if (params.lowRam) {
            cmd += "--offload-to-cpu"
            cmd += "--clip-on-cpu"
            cmd += "--vae-on-cpu"
        }
        if (!params.useVulkan) {
            cmd += listOf("--backend", "cpu")
        }

        _snapshot.value = _snapshot.value.copy(
            state = VideoGenState.GENERATING,
            activeModel = model,
            progressFraction = 0.05f,
            statusDetail = "جاري تشغيل ${model.backend.labelAr} ($alignedFrames إطاراً، ${w}×${h})...",
            errorMessage = null,
        )
        logStore.log("VIDEO", "تشغيل stable-diffusion.cpp: ${cmd.drop(1).joinToString(" ")}")

        val startMs = System.currentTimeMillis()
        val recentErr = StringBuilder()
        val progressRe = Regex("(\\d+)\\s*/\\s*(\\d+)")

        try {
            val process = ProcessBuilder(cmd).apply {
                directory(framesDir)
                redirectErrorStream(true)
                val env = environment()
                env["TMPDIR"] = context.cacheDir.absolutePath
                env["LD_LIBRARY_PATH"] = "${nativeDir.absolutePath}:/vendor/lib64:/system/lib64"
                if (params.useVulkan) {
                    env["GGML_VK_FORCE_MMVQ"] = "1"
                }
            }.start()
            activeProcess = process

            BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    val clean = line.trim()
                    if (clean.isEmpty()) continue
                    val isErr = clean.contains("error", true) || clean.contains("fail", true)
                    logStore.log("SD_VID", clean, level = if (isErr) "WARN" else "INFO")
                    if (isErr && recentErr.length < 800) {
                        recentErr.appendLine(clean)
                    }
                    progressRe.find(clean)?.let { m ->
                        val cur = m.groupValues[1].toIntOrNull() ?: return@let
                        val tot = m.groupValues[2].toIntOrNull()?.coerceAtLeast(1) ?: return@let
                        if (tot <= 100 && cur <= tot) {
                            _snapshot.value = _snapshot.value.copy(
                                progressFraction = (cur.toFloat() / tot.toFloat()).coerceIn(0.05f, 0.92f),
                                statusDetail = "خطوة الانتشار $cur / $tot (${if (params.useVulkan) "Vulkan GPU" else "CPU"})",
                            )
                        }
                    }
                }
            }

            val exitCode = process.waitFor()
            if (exitCode != 0) {
                val detail = recentErr.toString().trim().lines().lastOrNull().orEmpty()
                throw IOException("فشل محرك stable-diffusion.cpp (code=$exitCode)${if (detail.isNotBlank()) ": $detail" else ""}")
            }

            val frameFiles = framesDir.listFiles()
                ?.filter { it.isFile && (it.name.endsWith(".png", true) || it.name.endsWith(".jpg", true)) }
                ?.sortedBy { it.name }
                .orEmpty()
            if (frameFiles.isEmpty()) {
                throw IOException("اكتمل التنفيذ بدون إنتاج إطارات فيديو — تحقق من اكتمال ملفات DiT و VAE و Text Encoder.")
            }

            _snapshot.value = _snapshot.value.copy(
                state = VideoGenState.ENCODING,
                progressFraction = 0.95f,
                statusDetail = "جاري ترميز ${frameFiles.size} إطاراً إلى MP4 (H.264)...",
            )

            val outMp4 = File(galleryDir, "vid_${id.take(10)}.mp4")
            val thumbFile = File(galleryDir, "thumb_${id.take(10)}.png")
            runCatching { frameFiles.first().copyTo(thumbFile, overwrite = true) }

            val ok = Mp4FrameMuxer.encodeFramesToMp4(frameFiles, outMp4, fps)
            if (!ok) {
                throw IOException("تعذّر ترميز إطارات الفيديو إلى ملف MP4")
            }

            val record = GeneratedVideoRecord(
                id = id,
                modelName = model.name,
                backendLabel = model.backend.labelAr,
                prompt = params.prompt,
                width = w,
                height = h,
                fps = fps,
                durationSeconds = params.durationSeconds,
                steps = params.steps,
                seed = params.seed ?: 0L,
                filePath = outMp4.absolutePath,
                thumbnailPath = thumbFile.takeIf { it.exists() }?.absolutePath,
                generationMs = System.currentTimeMillis() - startMs,
            )
            saveGalleryHistory(listOf(record) + _gallery.value)
            _snapshot.value = _snapshot.value.copy(
                state = VideoGenState.IDLE,
                progressFraction = 1f,
                statusDetail = "اكتمل توليد الفيديو (${frameFiles.size} إطاراً)!",
                latestRecord = record,
                errorMessage = null,
            )
            logStore.log("VIDEO", "اكتمل توليد فيديو GGUF (${w}×${h}, ${frameFiles.size} إطاراً في ${record.generationMs / 1000.0}s)")
            return Result.success(record)
        } catch (ce: CancellationException) {
            stopProcessLocked()
            _snapshot.value = _snapshot.value.copy(state = VideoGenState.IDLE, statusDetail = "تم الإيقاف")
            throw ce
        } catch (t: Throwable) {
            val msg = t.message ?: "فشل توليد الفيديو"
            logStore.log("VIDEO", "خطأ GGUF Video: $msg", level = "ERR")
            _snapshot.value = _snapshot.value.copy(state = VideoGenState.ERROR, errorMessage = msg)
            return Result.failure(t)
        } finally {
            stopProcessLocked()
            runCatching { framesDir.deleteRecursively() }
        }
    }

    fun abortAndStop() {
        activeCallRef.getAndSet(null)?.cancel()
        stopProcessLocked()
        _snapshot.value = _snapshot.value.copy(
            state = VideoGenState.IDLE,
            progressFraction = 0f,
            statusDetail = "",
        )
    }

    private fun stopProcessLocked() {
        val p = activeProcess
        activeProcess = null
        if (p != null) {
            runCatching { p.destroy() }
            if (!runCatching { p.waitFor(2, TimeUnit.SECONDS) }.getOrDefault(false)) {
                runCatching { p.destroyForcibly() }
            }
        }
    }

    private fun readModelEntry(dir: File): VideoModelEntry? {
        val metaFile = File(dir, ".masa_video_meta.json")
        if (metaFile.isFile) {
            val decoded = runCatching { MasaJson.decodeFromString<VideoModelEntry>(metaFile.readText()) }.getOrNull()
            if (decoded != null) return decoded.copy(dirPath = dir.absolutePath)
        }
        return detectAndSaveMetadata(dir, dir.name, null)
    }

    private fun detectAndSaveMetadata(
        dir: File,
        displayName: String,
        preferredBackend: VideoEngineBackend?,
    ): VideoModelEntry? {
        val files = dir.listFiles().orEmpty().filter { it.isFile && !it.name.startsWith(".") }
        if (files.isEmpty()) return null

        val lowerName = displayName.lowercase()
        val hasConvRot = files.any { it.name.contains("convrot", true) }
        val vae = files.firstOrNull { it.name.contains("vae", true) }
        val te = files.firstOrNull {
            it.name.contains("t5", true) || it.name.contains("llm", true) || it.name.contains("encoder", true) || it.name.contains("gemma", true)
        }
        val dit = files.firstOrNull {
            it !== vae && it !== te && (it.name.endsWith(".gguf", true) || it.name.endsWith(".safetensors", true))
        } ?: files.maxByOrNull { it.length() } ?: return null

        val backend = preferredBackend ?: when {
            hasConvRot || (File(dir, "dit.safetensors").exists() && File(dir, "llm.gguf").exists()) -> VideoEngineBackend.FASTWAN_NPU
            lowerName.contains("ltx") || dit.name.contains("ltx", true) -> VideoEngineBackend.LTX_VIDEO_GGUF
            lowerName.contains("wan2.2") || lowerName.contains("wan_2.2") || dit.name.contains("wan2.2", true) -> VideoEngineBackend.WAN22_GGUF
            else -> VideoEngineBackend.WAN21_GGUF
        }

        val entry = VideoModelEntry(
            id = dir.name,
            name = displayName,
            dirPath = dir.absolutePath,
            backend = backend,
            ditFileName = dit.name,
            vaeFileName = vae?.name.orEmpty(),
            textEncoderFileName = te?.name.orEmpty(),
            totalSizeBytes = files.sumOf { it.length() },
            createdAt = dir.lastModified(),
        )
        runCatching { File(dir, ".masa_video_meta.json").writeText(MasaJson.encodeToString(entry)) }
        return entry
    }

    private fun copyUriToFile(uri: Uri, dst: File) {
        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(dst).use { out ->
                val buf = ByteArray(256 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    out.write(buf, 0, n)
                }
            }
        } ?: throw IllegalStateException("تعذّر فتح الملف المختار")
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
        raw.replace(Regex("[^a-zA-Z0-9._\\-]"), "_").trim('_').take(48).ifBlank { "video_model" }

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
        const val SD_CLI_BINARY_NAME = "libmasa_sd_cli.so"
    }
}
