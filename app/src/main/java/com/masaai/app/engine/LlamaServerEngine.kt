package com.masaai.app.engine

import android.content.Context
import android.util.Base64
import com.masaai.app.data.BackendChoice
import com.masaai.app.data.EngineChoice
import com.masaai.app.data.ImportedModel
import com.masaai.app.data.MasaJson
import com.masaai.app.data.MessageRole
import com.masaai.app.data.ModelSettings
import com.masaai.app.data.ThinkingMode
import com.masaai.app.system.CrashAndLogStore
import com.masaai.app.system.SystemMonitor
import java.io.File
import java.io.IOException
import java.net.ServerSocket
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

class LlamaServerEngine(
    private val context: Context,
    private val logStore: CrashAndLogStore,
    private val promptCacheDir: File,
    private val onEngineUnexpectedExit: (String) -> Unit,
    private val systemMonitorProvider: () -> SystemMonitor?,
) : LlmEngine {

    private val lifecycleMutex = Mutex()
    private var currentProcess: Process? = null
    private var stdoutThread: Thread? = null
    private var watcherThread: Thread? = null
    private val activeCallRef = AtomicReference<Call?>(null)
    private val helpCache = HashMap<EngineId, String>()

    @Volatile
    private var intentionalStop = false

    private val _snapshot = MutableStateFlow(EngineSnapshot())
    override val snapshot: StateFlow<EngineSnapshot> = _snapshot.asStateFlow()

    override val internalApiKey: String = ByteArray(16).let { bytes ->
        SecureRandom().nextBytes(bytes)
        "internal-" + bytes.joinToString("") { "%02x".format(it) }
    }

    override val internalBaseUrl: String?
        get() {
            val s = _snapshot.value
            return if (s.state == EngineRuntimeState.READY && s.internalPort > 0) {
                "http://127.0.0.1:${s.internalPort}"
            } else {
                null
            }
        }

    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS) // Unlimited for long SSE streaming
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    private val quickHttpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .build()

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    override suspend fun detectDevices(): List<DetectedDevice> = withContext(Dispatchers.IO) {
        val probe = NativeEngineProbe.runEngineCheck(
            context = context,
            engineId = EngineId.OFFICIAL,
            args = listOf("--list-devices"),
            timeoutSeconds = 12L,
        )
        val devices = mutableListOf<DetectedDevice>()
        if (probe.error == null && probe.output.isNotBlank()) {
            val lines = probe.output.lines()
            for (raw in lines) {
                val line = raw.trim()
                // Typical llama.cpp --list-devices format:
                //   GPUOpenCL: QUALCOMM Adreno(TM) 750 ...
                //   HTP0:0: Hexagon ...
                val match = Regex("^([A-Za-z0-9_:\\-]+)\\s*:\\s*(.+)$").find(line) ?: continue
                val id = match.groupValues[1].trim()
                val desc = match.groupValues[2].trim()
                if (id.equals("Available devices", true)) continue
                val backend = when {
                    id.contains("HTP", true) || desc.contains("Hexagon", true) -> BackendChoice.HEXAGON
                    id.contains("Vulkan", true) || desc.contains("Vulkan", true) -> BackendChoice.VULKAN
                    id.contains("OpenCL", true) || desc.contains("Adreno", true) || desc.contains("OpenCL", true) -> BackendChoice.OPENCL
                    id.equals("CPU", true) -> BackendChoice.CPU
                    else -> continue
                }
                if (devices.none { it.id == id }) {
                    devices.add(DetectedDevice(id = id, description = desc, backend = backend))
                }
            }
        }
        if (devices.none { it.backend == BackendChoice.CPU }) {
            devices.add(DetectedDevice(id = "CPU", description = "ARM64 CPU (Snapdragon)", backend = BackendChoice.CPU))
        }
        _snapshot.value = _snapshot.value.copy(detectedDevices = devices)
        logStore.log("ENGINE", "الأجهزة المكتشفة: ${devices.joinToString { "${it.id}(${it.backend.name})" }}")
        devices
    }

    override suspend fun loadModel(
        model: ImportedModel,
        backendOverride: BackendChoice?,
        allowCpuFallback: Boolean,
    ): Result<EngineSnapshot> = lifecycleMutex.withLock {
        withContext(Dispatchers.IO) {
            // Strictly enforce one heavy engine & one model in memory
            stopProcessLocked(intentional = true)

            val modelFile = File(model.filePath)
            if (!modelFile.exists()) {
                val msg = "ملف النموذج غير موجود: ${model.filePath}"
                _snapshot.value = _snapshot.value.copy(state = EngineRuntimeState.ERROR, errorMessage = msg)
                return@withContext Result.failure(IllegalStateException(msg))
            }

            val resolvedEngine = resolveEngineId(model)
            val devices = _snapshot.value.detectedDevices.ifEmpty { detectDevices() }
            val requestedBackend = when {
                resolvedEngine == EngineId.DORY -> BackendChoice.CPU
                backendOverride != null -> backendOverride
                model.settings.backendChoice != BackendChoice.AUTO -> model.settings.backendChoice
                model.settings.detectedFastestBackend != null -> model.settings.detectedFastestBackend
                else -> pickDefaultAutoBackend(devices)
            }

            var firstAttempt = startProcessAndWaitHealth(
                model = model,
                engineId = resolvedEngine,
                backend = requestedBackend,
                devices = devices,
            )

            if (firstAttempt.isSuccess) {
                return@withContext firstAttempt
            }

            // If OpenCL failed to compile kernels (err=-6) or hit LMK OOM (code=137),
            // wipe opencl-cache and retry with split programs + disabled fusion + conservative offload!
            val firstErrMsg = firstAttempt.exceptionOrNull()?.message.orEmpty()
            var openClSafeMode = false
            if (requestedBackend == BackendChoice.OPENCL &&
                (firstErrMsg.contains("kernel compile", true) ||
                    firstErrMsg.contains("err=-6", true) ||
                    firstErrMsg.contains("code=1", true) ||
                    firstErrMsg.contains("code=137", true))
            ) {
                openClSafeMode = true
                val safeLayers = if (model.layerCount > 8) (model.layerCount / 3).coerceIn(6, 14) else 10
                logStore.log(
                    "ENGINE",
                    "فشل OpenCL ($firstErrMsg) — جاري مسح الكاش وإعادة المحاولة بالوضع الآمن (ngl=$safeLayers, SPLIT_PROGRAMS=1)...",
                    level = "WARN",
                )
                runCatching { File(context.cacheDir, "opencl-cache").deleteRecursively() }
                stopProcessLocked(intentional = true)
                val safeModel = model.copy(
                    settings = model.settings.copy(
                        gpuLayers = minOf(model.settings.gpuLayers, safeLayers),
                        kvCacheQuant = if (model.settings.kvCacheQuant == "F16") "Q8_0" else model.settings.kvCacheQuant,
                    ),
                )
                val safeAttempt = startProcessAndWaitHealth(
                    model = safeModel,
                    engineId = resolvedEngine,
                    backend = requestedBackend,
                    devices = devices,
                    fallbackNotice = "تم تشغيل OpenCL (Adreno GPU) بالوضع الآمن ($safeLayers طبقة) لتفادي ضغط الذاكرة.",
                    openClSafeMode = true,
                )
                if (safeAttempt.isSuccess) {
                    return@withContext safeAttempt
                }
                firstAttempt = safeAttempt
            }

            // If Vulkan, OpenCL, or Hexagon hit memory/IOVA pressure at high ngl, retry with conservative partial offload before falling back to CPU
            if ((requestedBackend == BackendChoice.VULKAN ||
                    requestedBackend == BackendChoice.OPENCL ||
                    requestedBackend == BackendChoice.HEXAGON) &&
                model.settings.gpuLayers > 8
            ) {
                val partialLayers = when {
                    requestedBackend == BackendChoice.OPENCL -> 6
                    model.layerCount > 8 -> (model.layerCount / 2).coerceIn(12, 24)
                    else -> 16
                }
                logStore.log(
                    "ENGINE",
                    "إعادة محاولة ${requestedBackend.labelAr} بتفريغ جزئي للطبقات (ngl=$partialLayers, KV=Q8_0) لتفادي ضغط الذاكرة...",
                    level = "WARN",
                )
                stopProcessLocked(intentional = true)
                val partialModel = model.copy(
                    settings = model.settings.copy(
                        gpuLayers = partialLayers,
                        kvCacheQuant = if (model.settings.kvCacheQuant == "F16") "Q8_0" else model.settings.kvCacheQuant,
                    ),
                )
                val partialAttempt = startProcessAndWaitHealth(
                    model = partialModel,
                    engineId = resolvedEngine,
                    backend = requestedBackend,
                    devices = devices,
                    fallbackNotice = "تم تحميل ${requestedBackend.labelAr} بتفريغ جزئي ($partialLayers طبقة) للحفاظ على الذاكرة.",
                    openClSafeMode = openClSafeMode,
                )
                if (partialAttempt.isSuccess) {
                    return@withContext partialAttempt
                }
                firstAttempt = partialAttempt
            }

            // Automatic fallback to CPU if Vulkan, OpenCL, or Hexagon failed (per SPEC), unless disabled for explicit benchmark
            if (allowCpuFallback && requestedBackend != BackendChoice.CPU) {
                val failureReason = firstAttempt.exceptionOrNull()?.message ?: "تعذّر تهيئة الخلفية"
                val openClQuantHint = if (requestedBackend == BackendChoice.OPENCL &&
                    !model.quantization.equals("Q4_0", true) &&
                    !model.quantization.equals("Q8_0", true)
                ) {
                    " (تلميح: OpenCL Adreno يستهلك ذاكرة مضاعفة مع ${model.quantization} — يُفضّل Q4_0 أو استخدام Hexagon NPU / Vulkan)"
                } else {
                    ""
                }
                val notice = "فشل تشغيل ${requestedBackend.labelAr} ($failureReason)$openClQuantHint — تم الرجوع تلقائياً إلى CPU."
                logStore.log("ENGINE", notice, level = "WARN")
                stopProcessLocked(intentional = true)

                val cpuAttempt = startProcessAndWaitHealth(
                    model = model,
                    engineId = resolvedEngine,
                    backend = BackendChoice.CPU,
                    devices = devices,
                    fallbackNotice = notice,
                )
                return@withContext cpuAttempt
            }

            return@withContext firstAttempt
        }
    }

    override fun updateActiveModelSettings(updatedModel: ImportedModel) {
        val current = _snapshot.value
        if (current.activeModel?.id == updatedModel.id) {
            _snapshot.value = current.copy(activeModel = updatedModel)
        }
    }

    override suspend fun unloadModel() {
        lifecycleMutex.withLock {
            withContext(Dispatchers.IO) {
                abortCurrentGeneration()
                stopProcessLocked(intentional = true)
                _snapshot.value = _snapshot.value.copy(
                    state = EngineRuntimeState.STOPPED,
                    activeModel = null,
                    activeEngineId = null,
                    internalPort = 0,
                    processPid = null,
                    errorMessage = null,
                )
                systemMonitorProvider()?.updateLiveTokPerSec(0.0)
                logStore.log("ENGINE", "تم تفريغ النموذج وإيقاف عملية المحرك.")
            }
        }
    }

    override fun abortCurrentGeneration() {
        activeCallRef.getAndSet(null)?.cancel()
    }

    override fun clearFallbackNotice() {
        _snapshot.value = _snapshot.value.copy(fallbackNotice = null)
    }

    private fun resolveEngineId(model: ImportedModel): EngineId {
        val doryBin = File(context.applicationInfo.nativeLibraryDir, EngineId.DORY.binaryName)
        return when (model.settings.engineChoice) {
            EngineChoice.DORY -> if (doryBin.exists()) EngineId.DORY else EngineId.OFFICIAL
            EngineChoice.OFFICIAL -> EngineId.OFFICIAL
            EngineChoice.AUTO -> if (model.capabilities.isDory && doryBin.exists()) EngineId.DORY else EngineId.OFFICIAL
        }
    }

    private fun pickDefaultAutoBackend(devices: List<DetectedDevice>): BackendChoice {
        return when {
            devices.any { it.backend == BackendChoice.HEXAGON } -> BackendChoice.HEXAGON
            devices.any { it.backend == BackendChoice.VULKAN } -> BackendChoice.VULKAN
            devices.any { it.backend == BackendChoice.OPENCL } -> BackendChoice.OPENCL
            else -> BackendChoice.CPU
        }
    }

    private suspend fun startProcessAndWaitHealth(
        model: ImportedModel,
        engineId: EngineId,
        backend: BackendChoice,
        devices: List<DetectedDevice>,
        fallbackNotice: String? = null,
        openClSafeMode: Boolean = false,
    ): Result<EngineSnapshot> {
        val nativeLibDir = context.applicationInfo.nativeLibraryDir
        val binary = File(nativeLibDir, engineId.binaryName)
        if (!binary.exists()) {
            val err = "ثنائي المحرك غير موجود: ${binary.name}"
            _snapshot.value = _snapshot.value.copy(state = EngineRuntimeState.ERROR, errorMessage = err)
            return Result.failure(IllegalStateException(err))
        }

        val port = findFreeLoopbackPort()
        val helpText = getEngineHelpText(engineId)
        val args = buildServerArgs(
            binaryPath = binary.absolutePath,
            port = port,
            model = model,
            engineId = engineId,
            backend = backend,
            devices = devices,
            helpText = helpText,
        )

        _snapshot.value = _snapshot.value.copy(
            state = EngineRuntimeState.STARTING,
            activeModel = model,
            activeEngineId = engineId,
            activeBackend = backend,
            internalPort = port,
            fallbackNotice = fallbackNotice,
            errorMessage = null,
        )

        logStore.log("ENGINE", "تشغيل ${engineId.displayNameAr} على ${backend.labelAr} (port=$port): ${args.drop(1).joinToString(" ")}")

        val openClCacheDir = File(context.cacheDir, "opencl-cache").apply { mkdirs() }
        promptCacheDir.mkdirs()

        val recentErrors = StringBuilder()
        intentionalStop = false

        val process = try {
            ProcessBuilder(args).apply {
                directory(context.cacheDir)
                redirectErrorStream(true)
                val env = environment()
                env["TMPDIR"] = context.cacheDir.absolutePath
                env["LD_LIBRARY_PATH"] = "$nativeLibDir:/vendor/lib64:/system/vendor/lib64"
                env["ADSP_LIBRARY_PATH"] = "$nativeLibDir;/vendor/lib/rfsa/adsp;/system/lib/rfsa/adsp;/dsp"
                env["GGML_HEXAGON_LIBHTP_DIR"] = nativeLibDir
                if (backend == BackendChoice.VULKAN) {
                    // Adreno 750 Vulkan speed tuning: force quantized vector matmul shaders & steady command submission
                    env["GGML_VK_FORCE_MMVQ"] = "1"
                    env["GGML_VK_SUBALLOCATION_BLOCK_SIZE"] = "256"
                    env["GGML_VK_MAX_NODES_PER_SUBMIT"] = "64"
                }
                if (backend == BackendChoice.OPENCL) {
                    // Split kernel programs + disable xmem GEMM scratch buffers to prevent Adreno err=-6 & Android LMK code=137
                    env["GGML_OPENCL_PIN_DRIVER_CORES"] = "0"
                    env["GGML_OPENCL_SPLIT_PROGRAMS"] = "1"
                    env["GGML_OPENCL_ADRENO_XMEM_GEMM"] = "0"
                    if (openClSafeMode) {
                        env["GGML_OPENCL_DISABLE_FUSION"] = "1"
                        env["GGML_OPENCL_KERNEL_CACHE_DIR"] = "off"
                    } else {
                        env["GGML_OPENCL_KERNEL_CACHE_DIR"] = openClCacheDir.absolutePath
                    }
                }
                if (backend == BackendChoice.HEXAGON) {
                    env["GGML_HEXAGON_HOSTBUF"] = "0"
                    env["GGML_HEXAGON_DMA64"] = "1"
                    env["GGML_HEXAGON_POWER_MODE"] = "burst"
                }
            }.start()
        } catch (t: Throwable) {
            val err = "فشل إطلاق عملية المحرك: ${t.message}"
            logStore.recordCrash("Engine ProcessBuilder start failed", t)
            _snapshot.value = _snapshot.value.copy(state = EngineRuntimeState.ERROR, errorMessage = err)
            return Result.failure(t)
        }

        currentProcess = process
        val pid = extractPid(process)

        stdoutThread = Thread({
            runCatching {
                process.inputStream.bufferedReader().useLines { lines ->
                    lines.forEach { line ->
                        val clean = line.trim()
                        if (clean.isNotEmpty()) {
                            val isErr = clean.contains("error", true) || clean.contains("failed", true) || clean.contains("fatal", true)
                            logStore.log("LLAMA", clean, level = if (isErr) "WARN" else "INFO")
                            if (isErr && recentErrors.length < 1000) {
                                synchronized(recentErrors) {
                                    recentErrors.appendLine(clean)
                                }
                            }
                        }
                    }
                }
            }
        }, "masa-llama-stdout").apply { isDaemon = true; start() }

        // Poll /health until 200 OK (model fully loaded) or process dies or timeout (150s for huge models)
        val deadline = System.currentTimeMillis() + 150_000L
        var ready = false
        while (System.currentTimeMillis() < deadline) {
            if (!process.isAlive) {
                val exit = runCatching { process.exitValue() }.getOrDefault(-1)
                val detail = synchronized(recentErrors) { recentErrors.toString().trim() }
                val errMsg = "توقفت عملية المحرك مبكراً (code=$exit)${if (detail.isNotBlank()) ": ${detail.lines().last()}" else ""}"
                logStore.log("ENGINE", errMsg, level = "ERR")
                _snapshot.value = _snapshot.value.copy(state = EngineRuntimeState.ERROR, errorMessage = errMsg, processPid = null)
                return Result.failure(IllegalStateException(errMsg))
            }
            if (checkHealthEndpoint(port)) {
                ready = true
                break
            }
            delay(400L)
        }

        if (!ready) {
            stopProcessLocked(intentional = true)
            val errMsg = "انتهت مهلة تحميل النموذج قبل جاهزية الخادم"
            _snapshot.value = _snapshot.value.copy(state = EngineRuntimeState.ERROR, errorMessage = errMsg, processPid = null)
            return Result.failure(IllegalStateException(errMsg))
        }

        // Start crash watcher so if the isolated llama-server process crashes later, the UI stays alive and recovers cleanly!
        watcherThread = Thread({
            val exitCode = runCatching { process.waitFor() }.getOrDefault(-1)
            if (!intentionalStop && currentProcess === process) {
                val reason = "انهارت عملية المحرك المنفصلة بشكل مفاجئ (code=$exitCode). التطبيق سليم ويمكنك استكمال الرد."
                logStore.recordCrash("llama-server unexpected exit", detail = reason)
                _snapshot.value = _snapshot.value.copy(
                    state = EngineRuntimeState.ERROR,
                    errorMessage = reason,
                    processPid = null,
                    internalPort = 0,
                )
                systemMonitorProvider()?.updateLiveTokPerSec(0.0)
                onEngineUnexpectedExit(reason)
            }
        }, "masa-llama-watcher").apply { isDaemon = true; start() }

        val readySnap = _snapshot.value.copy(
            state = EngineRuntimeState.READY,
            activeModel = model,
            activeEngineId = engineId,
            activeBackend = backend,
            internalPort = port,
            processPid = pid,
            fallbackNotice = fallbackNotice,
            errorMessage = null,
        )
        _snapshot.value = readySnap
        logStore.log("ENGINE", "المحرك جاهز: ${model.name} (${engineId.displayNameAr} / ${backend.labelAr} / PID=$pid)")
        return Result.success(readySnap)
    }

    private fun buildServerArgs(
        binaryPath: String,
        port: Int,
        model: ImportedModel,
        engineId: EngineId,
        backend: BackendChoice,
        devices: List<DetectedDevice>,
        helpText: String,
    ): List<String> {
        val s = model.settings
        val args = mutableListOf(
            binaryPath,
            "--host", "127.0.0.1",
            "--port", port.toString(),
            "--api-key", internalApiKey,
            "-m", model.filePath,
            "-c", s.contextSize.coerceIn(512, 65536).toString(),
            "-t", s.threads.coerceIn(1, 12).toString(),
            "--jinja",
            "--slot-save-path", promptCacheDir.absolutePath,
            "--parallel", "1",
        )

        // Vision multimodal projector (mmproj) if actually linked on disk
        if (model.hasLinkedMmproj && model.mmprojPath != null) {
            args += listOf("--mmproj", model.mmprojPath)
        }

        // Backend selection with Snapdragon 8 Gen 3 memory & bandwidth optimizations
        when (backend) {
            BackendChoice.CPU -> {
                if (helpText.contains("--device")) {
                    args += listOf("--device", "none")
                }
                args += listOf("-ngl", "0")
            }
            BackendChoice.VULKAN -> {
                val devId = devices.firstOrNull { it.backend == BackendChoice.VULKAN }?.id ?: "Vulkan0"
                if (helpText.contains("--device")) {
                    args += listOf("--device", devId)
                }
                if (helpText.contains("--no-mmap")) {
                    args += "--no-mmap"
                }
                args += listOf("-b", "512", "-ub", "256")
                args += listOf("-ngl", s.gpuLayers.coerceIn(0, 999).toString())
            }
            BackendChoice.OPENCL -> {
                val devId = devices.firstOrNull { it.backend == BackendChoice.OPENCL }?.id ?: "GPUOpenCL"
                if (helpText.contains("--device")) {
                    args += listOf("--device", devId)
                }
                // --no-mmap + smaller batch buffers prevent Android LMK OOM (code=137) in unified LPDDR5X RAM
                if (helpText.contains("--no-mmap")) {
                    args += "--no-mmap"
                }
                args += listOf("-b", "256", "-ub", "128")
                args += listOf("-ngl", s.gpuLayers.coerceIn(0, 999).toString())
            }
            BackendChoice.HEXAGON -> {
                val devId = devices.firstOrNull { it.backend == BackendChoice.HEXAGON }?.id ?: "HTP0"
                if (helpText.contains("--device")) {
                    args += listOf("--device", devId)
                }
                // Fixes "ggml-hex: HTP0 possibly out of IOVA space, try --no-host" on Snapdragon 8 Gen 3!
                if (helpText.contains("--no-host")) {
                    args += "--no-host"
                }
                if (helpText.contains("--no-mmap")) {
                    args += "--no-mmap"
                }
                args += listOf("-ngl", s.gpuLayers.coerceIn(0, 999).toString())
            }
            BackendChoice.AUTO -> {
                args += listOf("-ngl", s.gpuLayers.coerceIn(0, 999).toString())
            }
        }

        // MoE (Mixture-of-Experts) expert offloading to CPU so large MoE models run smoothly inside 12 GB RAM
        if (backend != BackendChoice.CPU) {
            if (s.moeCpuLayers > 0 && helpText.contains("--n-cpu-moe")) {
                args += listOf("--n-cpu-moe", s.moeCpuLayers.coerceIn(1, 128).toString())
            } else if (s.moeCpuOffload) {
                when {
                    helpText.contains("--cpu-moe") -> args += "--cpu-moe"
                    helpText.contains("-ot,") || helpText.contains("--override-tensor") -> {
                        args += listOf("-ot", ".ffn_.*_exps.=CPU")
                    }
                }
            }
        }

        // Flash Attention & KV Cache Quantization: auto-enable on Vulkan & OpenCL to cut Adreno memory bandwidth & RAM
        val isGpuBackend = backend == BackendChoice.VULKAN || backend == BackendChoice.OPENCL
        val autoGpuKvQ8 = isGpuBackend && s.kvCacheQuant.equals("F16", true) && model.fileSizeBytes >= 2_500_000_000L
        val effectiveKvQuant = if (autoGpuKvQ8) "Q8_0" else s.kvCacheQuant
        val wantKvQuant = effectiveKvQuant.equals("Q8_0", true) || effectiveKvQuant.equals("Q4_0", true)
        if ((s.flashAttention || isGpuBackend || wantKvQuant) && (helpText.contains("--flash-attn") || helpText.contains("-fa,"))) {
            args += listOf("-fa", "on")
        }
        if (wantKvQuant && helpText.contains("--cache-type-k")) {
            val kvType = effectiveKvQuant.lowercase()
            args += listOf("--cache-type-k", kvType)
            if (helpText.contains("--cache-type-v")) {
                args += listOf("--cache-type-v", kvType)
            }
        }

        // Dory2 loop count override (1..4, default 2 per SPEC)
        if (model.capabilities.isDory || engineId == EngineId.DORY) {
            val archKey = if (model.architecture.isNotBlank() && model.architecture != "unknown") {
                model.architecture
            } else {
                "dory2"
            }
            val loops = s.doryLoops.coerceIn(1, 4)
            args += listOf("--override-kv", "$archKey.num_loops=int:$loops")
        }

        // Thinking / Reasoning configuration (always enforce OFF even if metadata didn't explicitly flag thinking)
        when (s.thinkingMode) {
            ThinkingMode.OFF -> {
                if (helpText.contains("--reasoning ")) {
                    args += listOf("--reasoning", "off")
                }
                if (helpText.contains("--no-reasoning-preserve")) {
                    args += "--no-reasoning-preserve"
                }
                if (helpText.contains("--reasoning-budget")) {
                    args += listOf("--reasoning-budget", "0")
                }
            }
            ThinkingMode.MEDIUM -> {
                if (model.capabilities.supportsThinking) {
                    if (helpText.contains("--reasoning-format")) {
                        args += listOf("--reasoning-format", "deepseek")
                    }
                    if (helpText.contains("--reasoning ")) {
                        args += listOf("--reasoning", "on")
                    }
                    if (helpText.contains("--reasoning-effort")) {
                        args += listOf("--reasoning-effort", "medium")
                    }
                }
            }
            ThinkingMode.FULL -> {
                if (model.capabilities.supportsThinking) {
                    if (helpText.contains("--reasoning-format")) {
                        args += listOf("--reasoning-format", "deepseek")
                    }
                    if (helpText.contains("--reasoning ")) {
                        args += listOf("--reasoning", "on")
                    }
                    if (helpText.contains("--reasoning-effort")) {
                        args += listOf("--reasoning-effort", "high")
                    }
                }
            }
        }

        return args
    }

    private suspend fun getEngineHelpText(engineId: EngineId): String {
        helpCache[engineId]?.let { return it }
        val probe = NativeEngineProbe.runEngineCheck(context, engineId, listOf("--help"), timeoutSeconds = 8L)
        val txt = probe.output
        if (txt.isNotBlank()) {
            helpCache[engineId] = txt
        }
        return txt
    }

    private fun checkHealthEndpoint(port: Int): Boolean {
        val req = Request.Builder()
            .url("http://127.0.0.1:$port/health")
            .get()
            .build()
        return runCatching {
            quickHttpClient.newCall(req).execute().use { resp ->
                resp.code == 200
            }
        }.getOrDefault(false)
    }

    private fun stopProcessLocked(intentional: Boolean) {
        intentionalStop = intentional
        val proc = currentProcess
        currentProcess = null
        if (proc != null) {
            runCatching { proc.destroy() }
            val exited = runCatching { proc.waitFor(2, TimeUnit.SECONDS) }.getOrDefault(false)
            if (!exited) {
                runCatching { proc.destroyForcibly() }
            }
        }
        stdoutThread = null
        watcherThread = null
    }

    // ---- Chat Streaming ----

    override suspend fun streamChat(
        turns: List<ChatTurnInput>,
        systemPrompt: String,
        settings: ModelSettings,
        visionEnabled: Boolean,
        onChunk: suspend (StreamChunk) -> Unit,
    ): Result<StreamChunk> = withContext(Dispatchers.IO) {
        val baseUrl = internalBaseUrl
            ?: return@withContext Result.failure(IllegalStateException("لا يوجد نموذج محمّل حالياً."))

        val messagesArray = buildOpenAiMessages(turns, systemPrompt, visionEnabled)
        val bodyJson = buildJsonObject {
            put("model", _snapshot.value.activeModel?.name ?: "local-model")
            put("messages", messagesArray)
            put("stream", true)
            put("temperature", settings.temperature.toDouble())
            put("top_p", settings.topP.toDouble())
            put("cache_prompt", true)
            put("timings_per_token", true)
            put("stream_options", buildJsonObject { put("include_usage", true) })
            put("chat_template_kwargs", buildThinkingTemplateKwargs(settings.thinkingMode))
            if (settings.thinkingMode == ThinkingMode.OFF) {
                put("enable_thinking", false)
                put("reasoning_budget", 0)
            }
        }

        val request = Request.Builder()
            .url("$baseUrl/v1/chat/completions")
            .header("Authorization", "Bearer $internalApiKey")
            .post(bodyJson.toString().toRequestBody(jsonMediaType))
            .build()

        executeSseChatRequest(
            request = request,
            initialInThink = false,
            suppressThinking = settings.thinkingMode == ThinkingMode.OFF,
            onChunk = onChunk,
        )
    }

    private fun buildThinkingTemplateKwargs(mode: ThinkingMode): JsonObject = buildJsonObject {
        when (mode) {
            ThinkingMode.OFF -> {
                put("enable_thinking", false)
                put("thinking", false)
                put("preserve_reasoning", false)
            }
            ThinkingMode.MEDIUM -> {
                put("enable_thinking", true)
                put("reasoning_effort", "medium")
            }
            ThinkingMode.FULL -> {
                put("enable_thinking", true)
                put("reasoning_effort", "high")
            }
        }
    }

    // ---- Exact Character-Level Resume Continuation ----

    override suspend fun streamResumeContinuation(
        turnsBeforeAssistant: List<ChatTurnInput>,
        systemPrompt: String,
        partialThinking: String,
        partialContent: String,
        settings: ModelSettings,
        visionEnabled: Boolean,
        onChunk: suspend (StreamChunk) -> Unit,
    ): Result<StreamChunk> = withContext(Dispatchers.IO) {
        val baseUrl = internalBaseUrl
            ?: return@withContext Result.failure(IllegalStateException("لا يوجد نموذج محمّل حالياً للاستكمال."))

        val messagesArray = buildOpenAiMessages(turnsBeforeAssistant, systemPrompt, visionEnabled)

        // Step 1: Ask llama-server to render the exact Jinja prompt ending at assistant turn start via /apply-template
        val renderedPrompt = applyTemplate(baseUrl, messagesArray)
        if (renderedPrompt != null) {
            val stillInThinking = partialThinking.isNotBlank() && partialContent.isBlank()
            val assistantPrefix = buildString {
                if (partialThinking.isNotBlank()) {
                    append("<think>")
                    append(partialThinking)
                    if (!stillInThinking) {
                        append("</think>")
                    }
                }
                append(partialContent)
            }
            val fullPrompt = renderedPrompt + assistantPrefix

            val bodyJson = buildJsonObject {
                put("prompt", fullPrompt)
                put("stream", true)
                put("cache_prompt", true)
                put("temperature", settings.temperature.toDouble())
                put("top_p", settings.topP.toDouble())
                put("n_predict", -1)
                put("timings_per_token", true)
            }

            val request = Request.Builder()
                .url("$baseUrl/completion")
                .header("Authorization", "Bearer $internalApiKey")
                .post(bodyJson.toString().toRequestBody(jsonMediaType))
                .build()

            logStore.log("RESUME", "استكمال حرفي عبر /apply-template + /completion (بادئة=${assistantPrefix.length} حرف)")
            return@withContext executeSseRawCompletionRequest(
                request = request,
                initialInThink = stillInThinking,
                onChunk = onChunk,
            )
        }

        // Fallback: trailing assistant prefill message via /v1/chat/completions
        logStore.log("RESUME", "الانتقال للبديل: استكمال عبر assistant prefill في /v1/chat/completions", level = "WARN")
        val prefillMessages = buildJsonArray {
            messagesArray.forEach { add(it) }
            add(
                buildJsonObject {
                    put("role", "assistant")
                    put("content", partialContent)
                },
            )
        }
        val bodyJson = buildJsonObject {
            put("model", _snapshot.value.activeModel?.name ?: "local-model")
            put("messages", prefillMessages)
            put("stream", true)
            put("temperature", settings.temperature.toDouble())
            put("top_p", settings.topP.toDouble())
            put("cache_prompt", true)
            put("continue_final_message", true)
            put("add_generation_prompt", false)
            put("timings_per_token", true)
            put("chat_template_kwargs", buildThinkingTemplateKwargs(settings.thinkingMode))
            if (settings.thinkingMode == ThinkingMode.OFF) {
                put("enable_thinking", false)
                put("reasoning_budget", 0)
            }
        }
        val request = Request.Builder()
            .url("$baseUrl/v1/chat/completions")
            .header("Authorization", "Bearer $internalApiKey")
            .post(bodyJson.toString().toRequestBody(jsonMediaType))
            .build()

        executeSseChatRequest(
            request = request,
            initialInThink = false,
            suppressThinking = settings.thinkingMode == ThinkingMode.OFF,
            onChunk = onChunk,
        )
    }

    private fun applyTemplate(baseUrl: String, messagesArray: JsonArray): String? {
        val body = buildJsonObject {
            put("messages", messagesArray)
        }
        val req = Request.Builder()
            .url("$baseUrl/apply-template")
            .header("Authorization", "Bearer $internalApiKey")
            .post(body.toString().toRequestBody(jsonMediaType))
            .build()
        return runCatching {
            quickHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val raw = resp.body?.string() ?: return@use null
                val obj = MasaJson.parseToJsonElement(raw).jsonObject
                obj["prompt"]?.jsonPrimitive?.contentOrNull
            }
        }.getOrNull()
    }

    private suspend fun executeSseChatRequest(
        request: Request,
        initialInThink: Boolean,
        suppressThinking: Boolean = false,
        onChunk: suspend (StreamChunk) -> Unit,
    ): Result<StreamChunk> {
        val call = httpClient.newCall(request)
        activeCallRef.set(call)
        val thinkSplitter = InlineThinkSplitter(initialInThink)
        val startMs = System.currentTimeMillis()
        var tokenCount = 0
        var lastTps = 0.0
        var promptTokens = 0
        var completionTokens = 0
        var finishReason: String? = null

        return try {
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    val errBody = response.body?.string()?.take(500).orEmpty()
                    return Result.failure(IOException("خطأ من المحرك (HTTP ${response.code}): $errBody"))
                }
                val source = response.body?.charStream()?.buffered()
                    ?: return Result.failure(IOException("رد فارغ من المحرك"))

                while (true) {
                    val line = source.readLine() ?: break
                    if (!line.startsWith("data:")) continue
                    val data = line.removePrefix("data:").trim()
                    if (data.isEmpty()) continue
                    if (data == "[DONE]") break

                    val root = runCatching { MasaJson.parseToJsonElement(data).jsonObject }.getOrNull() ?: continue
                    // Usage stats if present
                    root["usage"]?.jsonObject?.let { usage ->
                        usage["prompt_tokens"]?.jsonPrimitive?.intOrNull?.let { promptTokens = it }
                        usage["completion_tokens"]?.jsonPrimitive?.intOrNull?.let { completionTokens = it }
                    }
                    // llama-server timings
                    root["timings"]?.jsonObject?.let { timings ->
                        timings["predicted_per_second"]?.jsonPrimitive?.doubleOrNull?.let {
                            if (it > 0.0) lastTps = it
                        }
                        timings["prompt_n"]?.jsonPrimitive?.intOrNull?.let { if (it > 0) promptTokens = it }
                        timings["predicted_n"]?.jsonPrimitive?.intOrNull?.let { if (it > 0) completionTokens = it }
                    }

                    val choice = root["choices"]?.jsonArray?.firstOrNull()?.jsonObject ?: continue
                    choice["finish_reason"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() && it != "null" }?.let {
                        finishReason = it
                    }
                    val delta = choice["delta"]?.jsonObject ?: continue
                    val reasoningPiece = delta["reasoning_content"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val rawContentPiece = delta["content"]?.jsonPrimitive?.contentOrNull.orEmpty()

                    val (splitThink, splitContent) = if (rawContentPiece.isNotEmpty()) {
                        thinkSplitter.feed(rawContentPiece)
                    } else {
                        "" to ""
                    }
                    val totalThink = if (suppressThinking) "" else (reasoningPiece + splitThink)

                    if (totalThink.isNotEmpty() || splitContent.isNotEmpty()) {
                        tokenCount++
                        val elapsedSec = ((System.currentTimeMillis() - startMs).coerceAtLeast(1L)) / 1000.0
                        val tps = if (lastTps > 0.0) lastTps else (tokenCount / elapsedSec)
                        lastTps = tps
                        systemMonitorProvider()?.updateLiveTokPerSec(tps)
                        onChunk(
                            StreamChunk(
                                contentDelta = splitContent,
                                thinkingDelta = totalThink,
                                tokensPerSecond = tps,
                                promptTokens = promptTokens,
                                completionTokens = if (completionTokens > 0) completionTokens else tokenCount,
                                finished = false,
                            ),
                        )
                    }
                }
            }
            val (flushedThink, flushedContent) = thinkSplitter.flush()
            val finalChunk = StreamChunk(
                contentDelta = flushedContent,
                thinkingDelta = flushedThink,
                tokensPerSecond = lastTps,
                promptTokens = promptTokens,
                completionTokens = if (completionTokens > 0) completionTokens else tokenCount,
                finished = true,
                finishReason = finishReason,
            )
            if (flushedThink.isNotEmpty() || flushedContent.isNotEmpty()) {
                onChunk(finalChunk)
            }
            systemMonitorProvider()?.updateLiveTokPerSec(0.0)
            Result.success(finalChunk)
        } catch (ce: CancellationException) {
            call.cancel()
            throw ce
        } catch (t: Throwable) {
            systemMonitorProvider()?.updateLiveTokPerSec(0.0)
            Result.failure(t)
        } finally {
            activeCallRef.compareAndSet(call, null)
        }
    }

    private suspend fun executeSseRawCompletionRequest(
        request: Request,
        initialInThink: Boolean,
        onChunk: suspend (StreamChunk) -> Unit,
    ): Result<StreamChunk> {
        val call = httpClient.newCall(request)
        activeCallRef.set(call)
        val thinkSplitter = InlineThinkSplitter(initialInThink)
        val startMs = System.currentTimeMillis()
        var tokenCount = 0
        var lastTps = 0.0
        var promptTokens = 0
        var completionTokens = 0
        var finishReason: String? = null

        return try {
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    val errBody = response.body?.string()?.take(500).orEmpty()
                    return Result.failure(IOException("خطأ في الاستكمال (HTTP ${response.code}): $errBody"))
                }
                val source = response.body?.charStream()?.buffered()
                    ?: return Result.failure(IOException("رد فارغ أثناء الاستكمال"))

                while (true) {
                    val line = source.readLine() ?: break
                    if (!line.startsWith("data:")) continue
                    val data = line.removePrefix("data:").trim()
                    if (data.isEmpty() || data == "[DONE]") continue

                    val root = runCatching { MasaJson.parseToJsonElement(data).jsonObject }.getOrNull() ?: continue
                    root["timings"]?.jsonObject?.let { timings ->
                        timings["predicted_per_second"]?.jsonPrimitive?.doubleOrNull?.let { if (it > 0.0) lastTps = it }
                        timings["prompt_n"]?.jsonPrimitive?.intOrNull?.let { if (it > 0) promptTokens = it }
                        timings["predicted_n"]?.jsonPrimitive?.intOrNull?.let { if (it > 0) completionTokens = it }
                    }
                    if (root["stopped_limit"]?.jsonPrimitive?.contentOrNull == "true" ||
                        root["truncated"]?.jsonPrimitive?.contentOrNull == "true"
                    ) {
                        finishReason = "length"
                    }
                    val piece = root["content"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    if (piece.isNotEmpty()) {
                        val (tDelta, cDelta) = thinkSplitter.feed(piece)
                        tokenCount++
                        val elapsedSec = ((System.currentTimeMillis() - startMs).coerceAtLeast(1L)) / 1000.0
                        val tps = if (lastTps > 0.0) lastTps else (tokenCount / elapsedSec)
                        lastTps = tps
                        systemMonitorProvider()?.updateLiveTokPerSec(tps)
                        if (tDelta.isNotEmpty() || cDelta.isNotEmpty()) {
                            onChunk(
                                StreamChunk(
                                    contentDelta = cDelta,
                                    thinkingDelta = tDelta,
                                    tokensPerSecond = tps,
                                    promptTokens = promptTokens,
                                    completionTokens = if (completionTokens > 0) completionTokens else tokenCount,
                                    finished = false,
                                ),
                            )
                        }
                    }
                    if (root["stop"]?.jsonPrimitive?.contentOrNull == "true") {
                        break
                    }
                }
            }
            val (ft, fc) = thinkSplitter.flush()
            val finalChunk = StreamChunk(
                contentDelta = fc,
                thinkingDelta = ft,
                tokensPerSecond = lastTps,
                promptTokens = promptTokens,
                completionTokens = if (completionTokens > 0) completionTokens else tokenCount,
                finished = true,
                finishReason = finishReason,
            )
            if (ft.isNotEmpty() || fc.isNotEmpty()) {
                onChunk(finalChunk)
            }
            systemMonitorProvider()?.updateLiveTokPerSec(0.0)
            Result.success(finalChunk)
        } catch (ce: CancellationException) {
            call.cancel()
            throw ce
        } catch (t: Throwable) {
            systemMonitorProvider()?.updateLiveTokPerSec(0.0)
            Result.failure(t)
        } finally {
            activeCallRef.compareAndSet(call, null)
        }
    }

    override suspend fun summarizeContext(
        existingSummary: String,
        transcriptToCompress: String,
    ): Result<String> = withContext(Dispatchers.IO) {
        val baseUrl = internalBaseUrl
            ?: return@withContext Result.failure(IllegalStateException("لا يوجد نموذج محمّل للتلخيص."))

        val prompt = buildString {
            appendLine("لخّص المحادثة التالية بإيجاز شديد ودقة عالية مع الحفاظ على الحقائق والقرارات والكود والأسماء المهمة:")
            if (existingSummary.isNotBlank()) {
                appendLine()
                appendLine("الملخص السابق:")
                appendLine(existingSummary)
            }
            appendLine()
            appendLine("الرسائل الجديدة المراد ضغطها:")
            appendLine(transcriptToCompress.take(12_000))
        }

        val body = buildJsonObject {
            put("model", _snapshot.value.activeModel?.name ?: "local-model")
            put("stream", false)
            put("temperature", 0.2)
            put("max_tokens", 512)
            put(
                "messages",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("role", "system")
                            put("content", "أنت ملخّص سياق دقيق. أخرج ملخصاً منظماً ومباشراً دون مقدمات.")
                        },
                    )
                    add(
                        buildJsonObject {
                            put("role", "user")
                            put("content", prompt)
                        },
                    )
                },
            )
        }

        val req = Request.Builder()
            .url("$baseUrl/v1/chat/completions")
            .header("Authorization", "Bearer $internalApiKey")
            .post(body.toString().toRequestBody(jsonMediaType))
            .build()

        runCatching {
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw IOException("فشل تلخيص السياق (HTTP ${resp.code})")
                val root = MasaJson.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
                val content = root["choices"]?.jsonArray?.firstOrNull()?.jsonObject
                    ?.get("message")?.jsonObject
                    ?.get("content")?.jsonPrimitive?.contentOrNull
                    ?.trim()
                    .orEmpty()
                if (content.isBlank()) throw IOException("أرجع النموذج ملخصاً فارغاً")
                content
            }
        }
    }

    // ---- Prompt Cache Save / Restore ----

    override suspend fun savePromptCache(slotFileName: String): Boolean = withContext(Dispatchers.IO) {
        val baseUrl = internalBaseUrl ?: return@withContext false
        val safeName = File(slotFileName).name
        val body = buildJsonObject { put("filename", safeName) }
        val req = Request.Builder()
            .url("$baseUrl/slots/0?action=save")
            .header("Authorization", "Bearer $internalApiKey")
            .post(body.toString().toRequestBody(jsonMediaType))
            .build()
        val ok = runCatching {
            quickHttpClient.newCall(req).execute().use { it.isSuccessful }
        }.getOrDefault(false)
        if (ok) logStore.log("CACHE", "تم حفظ prompt cache في $safeName")
        ok
    }

    override suspend fun restorePromptCache(slotFileName: String): Boolean = withContext(Dispatchers.IO) {
        val baseUrl = internalBaseUrl ?: return@withContext false
        val safeName = File(slotFileName).name
        if (!File(promptCacheDir, safeName).exists()) return@withContext false
        val body = buildJsonObject { put("filename", safeName) }
        val req = Request.Builder()
            .url("$baseUrl/slots/0?action=restore")
            .header("Authorization", "Bearer $internalApiKey")
            .post(body.toString().toRequestBody(jsonMediaType))
            .build()
        val ok = runCatching {
            quickHttpClient.newCall(req).execute().use { it.isSuccessful }
        }.getOrDefault(false)
        if (ok) logStore.log("CACHE", "تم استعادة prompt cache من $safeName")
        ok
    }

    // ---- Benchmark ----

    override suspend fun runBenchmark(
        model: ImportedModel,
        backend: BackendChoice,
    ): Result<BenchmarkRunOutput> = withContext(Dispatchers.IO) {
        val loadRes = loadModel(model, backendOverride = backend, allowCpuFallback = false)
        if (loadRes.isFailure) {
            return@withContext Result.failure(loadRes.exceptionOrNull() ?: IllegalStateException("فشل تحميل النموذج للاختبار"))
        }
        val activeSnap = loadRes.getOrThrow()
        val baseUrl = internalBaseUrl ?: return@withContext Result.failure(IllegalStateException("المحرك غير جاهز"))

        val benchPrompt = buildString {
            append("Write a clean Kotlin function that computes Fibonacci numbers iteratively with memoization, ")
            append("explain its time and space complexity in three bullet points, and show a short HTML table example.")
        }

        val body = buildJsonObject {
            put("prompt", benchPrompt)
            put("stream", true)
            put("cache_prompt", false)
            put("n_predict", 96)
            put("temperature", 0.0)
            put("timings_per_token", true)
        }

        val req = Request.Builder()
            .url("$baseUrl/completion")
            .header("Authorization", "Bearer $internalApiKey")
            .post(body.toString().toRequestBody(jsonMediaType))
            .build()

        val startMs = System.currentTimeMillis()
        var firstTokenMs = 0L
        var promptTps = 0.0
        var genTps = 0.0
        var tokenCount = 0
        var peakRamMb = systemMonitorProvider()?.readSnapshot()?.engineRssMb ?: 0L

        try {
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@withContext Result.failure(IOException("فشل Benchmark (HTTP ${resp.code})"))
                }
                val reader = resp.body?.charStream()?.buffered() ?: throw IOException("رد فارغ")
                while (true) {
                    val line = reader.readLine() ?: break
                    if (!line.startsWith("data:")) continue
                    val data = line.removePrefix("data:").trim()
                    if (data.isEmpty() || data == "[DONE]") continue
                    val obj = runCatching { MasaJson.parseToJsonElement(data).jsonObject }.getOrNull() ?: continue
                    val piece = obj["content"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    if (piece.isNotEmpty()) {
                        if (firstTokenMs == 0L) firstTokenMs = System.currentTimeMillis() - startMs
                        tokenCount++
                    }
                    obj["timings"]?.jsonObject?.let { timings ->
                        timings["prompt_per_second"]?.jsonPrimitive?.doubleOrNull?.let { if (it > 0) promptTps = it }
                        timings["predicted_per_second"]?.jsonPrimitive?.doubleOrNull?.let { if (it > 0) genTps = it }
                    }
                    val rss = systemMonitorProvider()?.readSnapshot()?.engineRssMb ?: 0L
                    if (rss > peakRamMb) peakRamMb = rss
                }
            }
            val totalSec = ((System.currentTimeMillis() - startMs).coerceAtLeast(1L)) / 1000.0
            if (genTps <= 0.0 && tokenCount > 0) genTps = tokenCount / totalSec
            if (promptTps <= 0.0) promptTps = genTps * 3.0

            val out = BenchmarkRunOutput(
                promptTokPerSec = promptTps,
                genTokPerSec = genTps,
                ttftMs = if (firstTokenMs > 0) firstTokenMs else (System.currentTimeMillis() - startMs),
                peakRamMb = peakRamMb,
                backendUsed = activeSnap.activeBackend,
                engineLabel = activeSnap.activeEngineId?.displayNameAr ?: "llama.cpp",
            )
            logStore.log("BENCH", "${model.name} [${out.backendUsed.labelAr}]: pp=${String.format("%.1f", out.promptTokPerSec)} t/s, tg=${String.format("%.1f", out.genTokPerSec)} t/s, TTFT=${out.ttftMs}ms")
            Result.success(out)
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    // ---- Helpers ----

    private fun buildOpenAiMessages(
        turns: List<ChatTurnInput>,
        systemPrompt: String,
        visionEnabled: Boolean,
    ): JsonArray = buildJsonArray {
        if (systemPrompt.isNotBlank()) {
            add(
                buildJsonObject {
                    put("role", "system")
                    put("content", systemPrompt)
                },
            )
        }
        for (turn in turns) {
            val roleStr = when (turn.role) {
                MessageRole.USER -> "user"
                MessageRole.ASSISTANT -> "assistant"
                MessageRole.SYSTEM -> "system"
            }
            val imageAttachments = if (visionEnabled && turn.role == MessageRole.USER) {
                turn.attachments.filter { it.isImage && File(it.localPath).exists() }
            } else {
                emptyList()
            }
            val textAttachments = turn.attachments.filter { !it.isImage && !it.textContent.isNullOrBlank() }

            val combinedText = buildString {
                if (turn.content.isNotBlank()) append(turn.content)
                for (att in textAttachments) {
                    if (isNotEmpty()) append("\n\n")
                    append("--- ملف مرفق: ${att.name} ---\n")
                    append(att.textContent)
                }
            }

            if (imageAttachments.isEmpty()) {
                add(
                    buildJsonObject {
                        put("role", roleStr)
                        put("content", combinedText)
                    },
                )
            } else {
                add(
                    buildJsonObject {
                        put("role", roleStr)
                        put(
                            "content",
                            buildJsonArray {
                                if (combinedText.isNotBlank()) {
                                    add(
                                        buildJsonObject {
                                            put("type", "text")
                                            put("text", combinedText)
                                        },
                                    )
                                }
                                for (img in imageAttachments) {
                                    val bytes = runCatching { File(img.localPath).readBytes() }.getOrNull() ?: continue
                                    val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
                                    val mime = img.mimeType.ifBlank { "image/jpeg" }
                                    add(
                                        buildJsonObject {
                                            put("type", "image_url")
                                            put(
                                                "image_url",
                                                buildJsonObject {
                                                    put("url", "data:$mime;base64,$b64")
                                                },
                                            )
                                        },
                                    )
                                }
                            },
                        )
                    },
                )
            }
        }
    }

    private fun findFreeLoopbackPort(): Int = ServerSocket(0).use { it.localPort }

    private fun extractPid(process: Process): Long? {
        return runCatching {
            // Android's UNIXProcess exposes private field "pid"
            val field = process.javaClass.getDeclaredField("pid")
            field.isAccessible = true
            (field.get(process) as? Number)?.toLong()
        }.getOrNull()
    }

    /**
     * Splits inline <think>...</think> tags cleanly during streaming without splitting partial tags.
     */
    private class InlineThinkSplitter(private var inThink: Boolean) {
        private val pending = StringBuilder()

        fun feed(chunk: String): Pair<String, String> {
            pending.append(chunk)
            val thinkOut = StringBuilder()
            val contentOut = StringBuilder()

            while (pending.isNotEmpty()) {
                val str = pending.toString()
                if (!inThink) {
                    val openIdx = str.indexOf("<think>")
                    if (openIdx >= 0) {
                        if (openIdx > 0) contentOut.append(str, 0, openIdx)
                        pending.delete(0, openIdx + "<think>".length)
                        inThink = true
                    } else {
                        val keep = longestPrefixOverlap(str, "<think>")
                        val emitLen = str.length - keep
                        if (emitLen > 0) {
                            contentOut.append(str, 0, emitLen)
                            pending.delete(0, emitLen)
                        }
                        break
                    }
                } else {
                    val closeIdx = str.indexOf("</think>")
                    if (closeIdx >= 0) {
                        if (closeIdx > 0) thinkOut.append(str, 0, closeIdx)
                        pending.delete(0, closeIdx + "</think>".length)
                        inThink = false
                    } else {
                        val keep = longestPrefixOverlap(str, "</think>")
                        val emitLen = str.length - keep
                        if (emitLen > 0) {
                            thinkOut.append(str, 0, emitLen)
                            pending.delete(0, emitLen)
                        }
                        break
                    }
                }
            }
            return thinkOut.toString() to contentOut.toString()
        }

        fun flush(): Pair<String, String> {
            val rem = pending.toString()
            pending.clear()
            return if (inThink) rem to "" else "" to rem
        }

        private fun longestPrefixOverlap(text: String, tag: String): Int {
            val max = minOf(text.length, tag.length - 1)
            for (len in max downTo 1) {
                if (text.endsWith(tag.substring(0, len))) return len
            }
            return 0
        }
    }
}
