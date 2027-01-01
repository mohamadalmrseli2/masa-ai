package com.masaai.app.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.masaai.app.MasaApplication
import com.masaai.app.SystemEvent
import com.masaai.app.data.AppSettings
import com.masaai.app.data.Attachment
import com.masaai.app.data.BackendChoice
import com.masaai.app.data.BenchmarkResult
import com.masaai.app.data.ChatMessage
import com.masaai.app.data.Conversation
import com.masaai.app.data.ImportProgress
import com.masaai.app.data.ImportedModel
import com.masaai.app.data.MasaDatabase
import com.masaai.app.data.MasaJson
import com.masaai.app.data.MasaPrettyJson
import com.masaai.app.data.MessageRole
import com.masaai.app.data.MessageStatus
import com.masaai.app.data.ModelSettings
import com.masaai.app.data.ProfilePreset
import com.masaai.app.data.RamCheckResult
import com.masaai.app.engine.ChatTurnInput
import com.masaai.app.engine.EngineId
import com.masaai.app.engine.EngineProbeOutput
import com.masaai.app.engine.EngineRuntimeState
import com.masaai.app.engine.NativeEngineProbe
import com.masaai.app.service.MasaEngineService
import com.masaai.app.system.KeystoreInfo
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString

data class PendingRamWarning(
    val model: ImportedModel,
    val check: RamCheckResult,
)

data class MasaUiState(
    val appSettings: AppSettings = AppSettings(),
    val models: List<ImportedModel> = emptyList(),
    val conversations: List<Conversation> = emptyList(),
    val conversationSearchQuery: String = "",
    val activeConversation: Conversation? = null,
    val messages: List<ChatMessage> = emptyList(),
    val pendingAttachments: List<Attachment> = emptyList(),
    val isGenerating: Boolean = false,
    val isSummarizing: Boolean = false,
    val importProgress: ImportProgress? = null,
    val pendingRamWarning: PendingRamWarning? = null,
    val benchmarks: List<BenchmarkResult> = emptyList(),
    val isBenchmarking: Boolean = false,
    val benchmarkStatusText: String? = null,
    val keystoreInfo: KeystoreInfo = KeystoreInfo(false),
    val bannerMessage: String? = null,
    val isErrorBanner: Boolean = false,
    val estimatedContextUsedTokens: Int = 0,
    val probeResults: List<EngineProbeOutput> = emptyList(),
    val isProbingHardware: Boolean = false,
    val localDreamImportStatus: String? = null,
    val videoImportStatus: String? = null,
)

class MasaViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as MasaApplication
    val container = app.container
    private val db = container.db
    private val repo = container.modelRepository
    val engine = container.engine
    val localDreamEngine = container.localDreamEngine
    val videoGenEngine = container.videoGenEngine
    val openCodeEngine = container.openCodeEngine
    val localServer = container.localServer
    val systemMonitor = container.systemMonitor
    val logStore = container.logStore
    private val backupManager = container.backupManager

    private val _uiState = MutableStateFlow(MasaUiState())
    val uiState: StateFlow<MasaUiState> = _uiState.asStateFlow()

    private var generationJob: Job? = null
    private var autoResumeAttemptedIds = HashSet<String>()

    init {
        refreshAllFromDb()
        observeSystemEvents()
        viewModelScope.launch {
            engine.detectDevices()
        }
    }

    private fun observeSystemEvents() {
        viewModelScope.launch {
            container.systemEvents.collect { ev ->
                when (ev) {
                    is SystemEvent.GuardAutoPause -> {
                        markActiveGenerationInterrupted(ev.reason)
                        showBanner(ev.reason, isError = true)
                    }
                    is SystemEvent.EngineUnexpectedExit -> {
                        markActiveGenerationInterrupted(ev.reason)
                        showBanner(ev.reason, isError = true)
                    }
                }
            }
        }
        // Auto-resume if enabled and engine becomes READY while an INTERRUPTED message is awaiting continuation
        viewModelScope.launch {
            engine.snapshot.collect { snap ->
                if (snap.state == EngineRuntimeState.READY && _uiState.value.appSettings.autoResumeOnInterrupt && !_uiState.value.isGenerating) {
                    val interrupted = _uiState.value.messages.lastOrNull {
                        it.role == MessageRole.ASSISTANT && it.status == MessageStatus.INTERRUPTED
                    }
                    if (interrupted != null && autoResumeAttemptedIds.add(interrupted.id)) {
                        logStore.log("RESUME", "بدء الاستكمال التلقائي للرسالة ${interrupted.id.take(8)}")
                        resumeMessage(interrupted.id)
                    }
                }
            }
        }
    }

    fun refreshAllFromDb() {
        viewModelScope.launch(Dispatchers.IO) {
            val settings = db.getAppSettings()
            val models = repo.getAllModels()
            val convs = db.getAllConversations(_uiState.value.conversationSearchQuery)
            val benchmarks = db.getAllBenchmarks()
            val ksInfo = backupManager.getKeystoreInfo()

            var activeConv = _uiState.value.activeConversation?.let { cur -> convs.firstOrNull { it.id == cur.id } }
                ?: convs.firstOrNull()
            if (activeConv == null) {
                activeConv = createNewConversationInternal(settings.lastLoadedModelId)
            }
            val updatedConvs = if (convs.isEmpty()) listOf(activeConv) else convs
            val msgs = db.getMessages(activeConv.id)

            _uiState.update {
                it.copy(
                    appSettings = settings,
                    models = models,
                    conversations = updatedConvs,
                    activeConversation = activeConv,
                    messages = msgs,
                    benchmarks = benchmarks,
                    keystoreInfo = ksInfo,
                    estimatedContextUsedTokens = estimateContextTokens(activeConv, msgs),
                )
            }
        }
    }

    fun showBanner(message: String, isError: Boolean = false) {
        _uiState.update { it.copy(bannerMessage = message, isErrorBanner = isError) }
    }

    fun clearBanner() {
        _uiState.update { it.copy(bannerMessage = null, isErrorBanner = false) }
    }

    // =========================================================
    // Models & Engine Management
    // =========================================================

    fun importGgufModel(uri: Uri) {
        viewModelScope.launch {
            try {
                val model = repo.importGgufModel(uri) { prog ->
                    _uiState.update { it.copy(importProgress = prog) }
                }
                _uiState.update { it.copy(importProgress = null) }
                refreshAllFromDb()
                showBanner("تم استيراد النموذج بنجاح: ${model.name} (${model.architecture} / ${model.quantization})")
                logStore.log("MODELS", "تم استيراد ${model.name} (${model.architecture}, ${model.quantization}, layers=${model.layerCount})")
            } catch (t: Throwable) {
                _uiState.update { it.copy(importProgress = null) }
                showBanner("فشل استيراد النموذج: ${t.message}", isError = true)
            }
        }
    }

    fun importMmprojForModel(model: ImportedModel, uri: Uri) {
        viewModelScope.launch {
            try {
                val updated = repo.importMmprojForModel(model, uri) { prog ->
                    _uiState.update { it.copy(importProgress = prog) }
                }
                _uiState.update { it.copy(importProgress = null) }
                refreshAllFromDb()
                showBanner("تم ربط ملف الرؤية (mmproj) بالنموذج ${updated.name}.")
            } catch (t: Throwable) {
                _uiState.update { it.copy(importProgress = null) }
                showBanner("فشل استيراد mmproj: ${t.message}", isError = true)
            }
        }
    }

    fun updateModelSettings(model: ImportedModel, newSettings: ModelSettings) {
        viewModelScope.launch(Dispatchers.IO) {
            val oldSettings = model.settings
            val updated = model.copy(settings = newSettings)
            repo.updateModel(updated)
            engine.updateActiveModelSettings(updated)
            refreshAllFromDb()

            val isActive = engine.snapshot.value.activeModel?.id == model.id &&
                engine.snapshot.value.state == EngineRuntimeState.READY
            val needsReload = isActive && (
                oldSettings.engineChoice != newSettings.engineChoice ||
                    oldSettings.backendChoice != newSettings.backendChoice ||
                    oldSettings.threads != newSettings.threads ||
                    oldSettings.gpuLayers != newSettings.gpuLayers ||
                    oldSettings.contextSize != newSettings.contextSize ||
                    oldSettings.doryLoops != newSettings.doryLoops ||
                    oldSettings.thinkingMode != newSettings.thinkingMode ||
                    oldSettings.moeCpuOffload != newSettings.moeCpuOffload ||
                    oldSettings.moeCpuLayers != newSettings.moeCpuLayers ||
                    oldSettings.flashAttention != newSettings.flashAttention ||
                    oldSettings.kvCacheQuant != newSettings.kvCacheQuant
                )

            if (needsReload) {
                val contextIncreased = newSettings.contextSize > oldSettings.contextSize
                showBanner("تم حفظ إعدادات ${model.name} — جاري إعادة تحميل المحرك لتطبيقها...")
                val res = engine.loadModel(updated)
                res.onSuccess { snap ->
                    if (contextIncreased) {
                        autoResumeAttemptedIds.clear()
                        showBanner(
                            snap.fallbackNotice
                                ?: "تم رفع السياق إلى ${newSettings.contextSize} توكن — يمكنك الآن الضغط على (أكمل) لمتابعة المحادثة من آخر حرف.",
                        )
                    } else {
                        showBanner(snap.fallbackNotice ?: "تم تطبيق الإعدادات الجديدة على ${model.name}.")
                    }
                }.onFailure { err ->
                    showBanner("تعذّر إعادة تحميل النموذج بالإعدادات الجديدة: ${err.message}", isError = true)
                }
            } else {
                showBanner("تم حفظ إعدادات ${model.name}.")
            }
        }
    }

    fun applyProfileToModel(model: ImportedModel, preset: ProfilePreset) {
        val updated = model.settings.applyProfile(preset)
        updateModelSettings(model, updated)
    }

    fun deleteModel(model: ImportedModel) {
        viewModelScope.launch(Dispatchers.IO) {
            if (engine.snapshot.value.activeModel?.id == model.id) {
                engine.unloadModel()
            }
            repo.deleteModel(model)
            refreshAllFromDb()
            showBanner("تم حذف النموذج: ${model.name}")
        }
    }

    fun requestLoadModel(model: ImportedModel, forceSkipRamWarning: Boolean = false) {
        val ramCheck = repo.checkMemoryBeforeLoad(model)
        if (!forceSkipRamWarning && ramCheck.shouldWarn) {
            _uiState.update { it.copy(pendingRamWarning = PendingRamWarning(model, ramCheck)) }
            return
        }
        _uiState.update { it.copy(pendingRamWarning = null) }

        viewModelScope.launch {
            localDreamEngine.stopBackend()
            MasaEngineService.start(app)
            val result = engine.loadModel(model)
            result.onSuccess { snap ->
                withContext(Dispatchers.IO) {
                    val newSettings = db.getAppSettings().copy(lastLoadedModelId = model.id)
                    db.saveAppSettings(newSettings)
                    _uiState.update { it.copy(appSettings = newSettings) }
                }
                // Restore prompt cache for active conversation if available
                _uiState.value.activeConversation?.promptCacheFile?.let { cacheFile ->
                    engine.restorePromptCache(cacheFile)
                }
                if (snap.fallbackNotice != null) {
                    showBanner(snap.fallbackNotice, isError = true)
                } else {
                    showBanner("تم تحميل ${model.name} على ${snap.activeBackend.labelAr}.")
                }
            }.onFailure { err ->
                showBanner("فشل تحميل النموذج: ${err.message}", isError = true)
            }
        }
    }

    fun dismissRamWarning() {
        _uiState.update { it.copy(pendingRamWarning = null) }
    }

    fun unloadCurrentModel() {
        viewModelScope.launch {
            saveActivePromptCache()
            engine.unloadModel()
            if (!localServer.status.value.running) {
                MasaEngineService.stop(app)
            }
            showBanner("تم تفريغ النموذج من الذاكرة.")
        }
    }

    fun autoTuneFastestBackend(model: ImportedModel) {
        if (_uiState.value.isBenchmarking) return
        viewModelScope.launch {
            _uiState.update { it.copy(isBenchmarking = true, benchmarkStatusText = "جاري فحص الأجهزة المتاحة...") }
            try {
                MasaEngineService.start(app)
                val devices = engine.detectDevices()
                val candidates = mutableListOf(BackendChoice.CPU)
                if (!model.capabilities.isDory) {
                    if (devices.any { it.backend == BackendChoice.HEXAGON }) candidates += BackendChoice.HEXAGON
                    if (devices.any { it.backend == BackendChoice.VULKAN }) candidates += BackendChoice.VULKAN
                    if (devices.any { it.backend == BackendChoice.OPENCL }) candidates += BackendChoice.OPENCL
                }

                var bestBackend = BackendChoice.CPU
                var bestGenTps = -1.0

                for (backend in candidates) {
                    _uiState.update { it.copy(benchmarkStatusText = "جاري قياس سرعة ${backend.labelAr} على ${model.name}...") }
                    val res = engine.runBenchmark(model, backend)
                    res.onSuccess { out ->
                        val record = BenchmarkResult(
                            id = UUID.randomUUID().toString(),
                            modelId = model.id,
                            modelName = model.name,
                            engineLabel = out.engineLabel,
                            backend = out.backendUsed,
                            promptTokPerSec = out.promptTokPerSec,
                            genTokPerSec = out.genTokPerSec,
                            ttftMs = out.ttftMs,
                            peakRamMb = out.peakRamMb,
                        )
                        withContext(Dispatchers.IO) { db.insertBenchmark(record) }
                        if (out.backendUsed == backend && out.genTokPerSec > bestGenTps) {
                            bestGenTps = out.genTokPerSec
                            bestBackend = out.backendUsed
                        }
                    }
                }

                val updatedSettings = model.settings.copy(
                    backendChoice = bestBackend,
                    detectedFastestBackend = bestBackend,
                    gpuLayers = if (bestBackend == BackendChoice.CPU) 0 else model.settings.gpuLayers.coerceAtLeast(99),
                )
                withContext(Dispatchers.IO) { repo.updateModel(model.copy(settings = updatedSettings)) }
                // Leave the fastest backend loaded and ready
                engine.loadModel(model.copy(settings = updatedSettings), backendOverride = bestBackend)
                refreshAllFromDb()
                showBanner("تم الضبط التلقائي: أسرع خلفية لـ ${model.name} هي ${bestBackend.labelAr} (${String.format("%.1f", bestGenTps.coerceAtLeast(0.0))} tok/s).")
            } catch (t: Throwable) {
                showBanner("تعذّر إكمال الضبط التلقائي: ${t.message}", isError = true)
            } finally {
                _uiState.update { it.copy(isBenchmarking = false, benchmarkStatusText = null) }
            }
        }
    }

    fun runSingleBenchmark(model: ImportedModel, backend: BackendChoice) {
        if (_uiState.value.isBenchmarking) return
        viewModelScope.launch {
            _uiState.update { it.copy(isBenchmarking = true, benchmarkStatusText = "جاري تشغيل Benchmark على ${backend.labelAr}...") }
            try {
                MasaEngineService.start(app)
                val res = engine.runBenchmark(model, backend)
                res.onSuccess { out ->
                    val record = BenchmarkResult(
                        id = UUID.randomUUID().toString(),
                        modelId = model.id,
                        modelName = model.name,
                        engineLabel = out.engineLabel,
                        backend = out.backendUsed,
                        promptTokPerSec = out.promptTokPerSec,
                        genTokPerSec = out.genTokPerSec,
                        ttftMs = out.ttftMs,
                        peakRamMb = out.peakRamMb,
                    )
                    withContext(Dispatchers.IO) { db.insertBenchmark(record) }
                    refreshAllFromDb()
                    showBanner(
                        "نتيجة Benchmark (${out.backendUsed.labelAr}): توليد ${String.format("%.1f", out.genTokPerSec)} tok/s • معالجة ${String.format("%.1f", out.promptTokPerSec)} tok/s",
                    )
                }.onFailure { err ->
                    showBanner("فشل Benchmark: ${err.message}", isError = true)
                }
            } finally {
                _uiState.update { it.copy(isBenchmarking = false, benchmarkStatusText = null) }
            }
        }
    }

    fun clearBenchmarks() {
        viewModelScope.launch(Dispatchers.IO) {
            db.clearBenchmarks()
            refreshAllFromDb()
        }
    }

    // =========================================================
    // Conversations & Chat + Streaming + Exact Resume
    // =========================================================

    private fun createNewConversationInternal(modelId: String? = null): Conversation {
        val now = System.currentTimeMillis()
        val id = UUID.randomUUID().toString()
        val conv = Conversation(
            id = id,
            title = "محادثة جديدة",
            modelId = modelId ?: engine.snapshot.value.activeModel?.id,
            promptCacheFile = "slot_${id.take(12)}.bin",
            createdAt = now,
            updatedAt = now,
        )
        db.upsertConversation(conv)
        return conv
    }

    fun createNewConversation() {
        viewModelScope.launch(Dispatchers.IO) {
            saveActivePromptCache()
            val conv = createNewConversationInternal()
            val all = db.getAllConversations(_uiState.value.conversationSearchQuery)
            _uiState.update {
                it.copy(
                    conversations = all,
                    activeConversation = conv,
                    messages = emptyList(),
                    pendingAttachments = emptyList(),
                    estimatedContextUsedTokens = 0,
                )
            }
        }
    }

    fun selectConversation(conversation: Conversation) {
        viewModelScope.launch(Dispatchers.IO) {
            saveActivePromptCache()
            val msgs = db.getMessages(conversation.id)
            _uiState.update {
                it.copy(
                    activeConversation = conversation,
                    messages = msgs,
                    pendingAttachments = emptyList(),
                    estimatedContextUsedTokens = estimateContextTokens(conversation, msgs),
                )
            }
            conversation.promptCacheFile?.let { engine.restorePromptCache(it) }
        }
    }

    fun searchConversations(query: String) {
        _uiState.update { it.copy(conversationSearchQuery = query) }
        viewModelScope.launch(Dispatchers.IO) {
            val filtered = db.getAllConversations(query)
            _uiState.update { it.copy(conversations = filtered) }
        }
    }

    fun deleteConversation(conversation: Conversation) {
        viewModelScope.launch(Dispatchers.IO) {
            db.deleteConversation(conversation.id)
            refreshAllFromDb()
        }
    }

    fun addAttachment(uri: Uri) {
        viewModelScope.launch {
            try {
                val att = repo.importAttachment(uri)
                _uiState.update { it.copy(pendingAttachments = it.pendingAttachments + att) }
                val activeModel = engine.snapshot.value.activeModel
                if (att.isImage && activeModel != null && !activeModel.hasLinkedMmproj) {
                    showBanner("تم إرفاق الصورة، لكن يجب ربط ملف mmproj للنموذج أولاً من تبويب (النماذج) لتفعيل تحليل الصور.", isError = true)
                }
            } catch (t: Throwable) {
                showBanner("تعذّر إرفاق الملف: ${t.message}", isError = true)
            }
        }
    }

    fun removePendingAttachment(id: String) {
        _uiState.update { st -> st.copy(pendingAttachments = st.pendingAttachments.filterNot { it.id == id }) }
    }

    fun sendMessage(rawText: String) {
        val text = rawText.trim()
        val attachments = _uiState.value.pendingAttachments
        if (text.isEmpty() && attachments.isEmpty()) return
        if (_uiState.value.isGenerating) return

        val activeModel = engine.snapshot.value.activeModel
        if (activeModel == null || engine.snapshot.value.state != EngineRuntimeState.READY) {
            showBanner("حمّل نموذج GGUF أولاً من تبويب (النماذج) قبل إرسال الرسالة.", isError = true)
            return
        }

        val currentConv = _uiState.value.activeConversation ?: return
        val now = System.currentTimeMillis()
        val userMsg = ChatMessage(
            id = UUID.randomUUID().toString(),
            conversationId = currentConv.id,
            role = MessageRole.USER,
            content = text,
            status = MessageStatus.COMPLETED,
            attachments = attachments,
            createdAt = now,
            updatedAt = now,
        )
        val assistantMsg = ChatMessage(
            id = UUID.randomUUID().toString(),
            conversationId = currentConv.id,
            role = MessageRole.ASSISTANT,
            content = "",
            thinkingContent = "",
            status = MessageStatus.GENERATING,
            modelId = activeModel.id,
            modelName = activeModel.name,
            settingsSnapshotJson = MasaJson.encodeToString(activeModel.settings),
            createdAt = now + 1L,
            updatedAt = now + 1L,
        )

        val updatedTitle = if (currentConv.title == "محادثة جديدة" && text.isNotBlank()) {
            text.replace('\n', ' ').take(42)
        } else {
            currentConv.title
        }
        val updatedConv = currentConv.copy(title = updatedTitle, modelId = activeModel.id, updatedAt = now)

        _uiState.update { it.copy(pendingAttachments = emptyList()) }
        viewModelScope.launch(Dispatchers.IO) {
            db.upsertConversation(updatedConv)
            db.upsertMessage(userMsg)
            db.upsertMessage(assistantMsg)
            val allMsgs = db.getMessages(updatedConv.id)
            val allConvs = db.getAllConversations(_uiState.value.conversationSearchQuery)
            _uiState.update {
                it.copy(
                    activeConversation = updatedConv,
                    conversations = allConvs,
                    messages = allMsgs,
                    estimatedContextUsedTokens = estimateContextTokens(updatedConv, allMsgs),
                )
            }
            launchGeneration(
                conversation = updatedConv,
                targetAssistantMessage = assistantMsg,
                model = activeModel,
                isResume = false,
            )
        }
    }

    /**
     * Exact character-level Resume: continues from the last saved character inside the SAME assistant message!
     */
    fun resumeMessage(messageId: String) {
        if (_uiState.value.isGenerating) return
        val conv = _uiState.value.activeConversation ?: return
        val target = _uiState.value.messages.firstOrNull { it.id == messageId } ?: return
        if (target.role != MessageRole.ASSISTANT) return

        viewModelScope.launch {
            var activeModel = engine.snapshot.value.activeModel
            if (activeModel == null || engine.snapshot.value.state != EngineRuntimeState.READY) {
                val neededModel = target.modelId?.let { repo.getModel(it) } ?: _uiState.value.models.firstOrNull()
                if (neededModel == null) {
                    showBanner("لا يوجد نموذج متاح للاستكمال.", isError = true)
                    return@launch
                }
                showBanner("جاري تحميل ${neededModel.name} لاستكمال الرد المقطوع...")
                MasaEngineService.start(app)
                val loaded = engine.loadModel(neededModel)
                if (loaded.isFailure) {
                    showBanner("فشل تحميل النموذج للاستكمال: ${loaded.exceptionOrNull()?.message}", isError = true)
                    return@launch
                }
                activeModel = neededModel
            }

            val updatedMsg = target.copy(
                status = MessageStatus.GENERATING,
                errorMessage = null,
                updatedAt = System.currentTimeMillis(),
            )
            withContext(Dispatchers.IO) { db.upsertMessage(updatedMsg) }
            updateMessageInUi(updatedMsg)
            launchGeneration(
                conversation = conv,
                targetAssistantMessage = updatedMsg,
                model = activeModel,
                isResume = true,
            )
        }
    }

    fun regenerateLastResponse() {
        if (_uiState.value.isGenerating) return
        val conv = _uiState.value.activeConversation ?: return
        val activeModel = engine.snapshot.value.activeModel
        if (activeModel == null || engine.snapshot.value.state != EngineRuntimeState.READY) {
            showBanner("حمّل نموذجاً أولاً لإعادة التوليد.", isError = true)
            return
        }
        val msgs = _uiState.value.messages
        val lastUser = msgs.lastOrNull { it.role == MessageRole.USER } ?: return

        viewModelScope.launch(Dispatchers.IO) {
            db.deleteMessagesAfter(conv.id, lastUser.createdAt)
            val now = System.currentTimeMillis()
            val assistantMsg = ChatMessage(
                id = UUID.randomUUID().toString(),
                conversationId = conv.id,
                role = MessageRole.ASSISTANT,
                content = "",
                thinkingContent = "",
                status = MessageStatus.GENERATING,
                modelId = activeModel.id,
                modelName = activeModel.name,
                settingsSnapshotJson = MasaJson.encodeToString(activeModel.settings),
                createdAt = maxOf(now, lastUser.createdAt + 1L),
                updatedAt = now,
            )
            db.upsertMessage(assistantMsg)
            val refreshed = db.getMessages(conv.id)
            _uiState.update { it.copy(messages = refreshed) }
            launchGeneration(conv, assistantMsg, activeModel, isResume = false)
        }
    }

    fun editUserMessageAndResend(messageId: String, newText: String) {
        val trimmed = newText.trim()
        if (trimmed.isEmpty() || _uiState.value.isGenerating) return
        val conv = _uiState.value.activeConversation ?: return
        val activeModel = engine.snapshot.value.activeModel
        if (activeModel == null || engine.snapshot.value.state != EngineRuntimeState.READY) {
            showBanner("حمّل نموذجاً أولاً لتعديل الرسالة وإعادة الإرسال.", isError = true)
            return
        }
        val original = _uiState.value.messages.firstOrNull { it.id == messageId && it.role == MessageRole.USER } ?: return

        viewModelScope.launch(Dispatchers.IO) {
            val edited = original.copy(content = trimmed, updatedAt = System.currentTimeMillis())
            db.upsertMessage(edited)
            db.deleteMessagesAfter(conv.id, original.createdAt)
            val now = System.currentTimeMillis()
            val assistantMsg = ChatMessage(
                id = UUID.randomUUID().toString(),
                conversationId = conv.id,
                role = MessageRole.ASSISTANT,
                content = "",
                thinkingContent = "",
                status = MessageStatus.GENERATING,
                modelId = activeModel.id,
                modelName = activeModel.name,
                settingsSnapshotJson = MasaJson.encodeToString(activeModel.settings),
                createdAt = maxOf(now, original.createdAt + 1L),
                updatedAt = now,
            )
            db.upsertMessage(assistantMsg)
            val refreshed = db.getMessages(conv.id)
            _uiState.update { it.copy(messages = refreshed) }
            launchGeneration(conv, assistantMsg, activeModel, isResume = false)
        }
    }

    fun stopGeneration() {
        engine.abortCurrentGeneration()
        generationJob?.cancel()
        generationJob = null
        viewModelScope.launch(Dispatchers.IO) {
            val generating = _uiState.value.messages.lastOrNull { it.status == MessageStatus.GENERATING }
            if (generating != null) {
                val stopped = generating.copy(
                    status = MessageStatus.STOPPED,
                    updatedAt = System.currentTimeMillis(),
                )
                db.upsertMessage(stopped)
                updateMessageInUi(stopped)
            }
            _uiState.update { it.copy(isGenerating = false) }
        }
    }

    fun summarizeActiveConversationNow() {
        val conv = _uiState.value.activeConversation ?: return
        if (_uiState.value.isSummarizing || _uiState.value.isGenerating) return
        if (engine.snapshot.value.state != EngineRuntimeState.READY) {
            showBanner("حمّل نموذجاً أولاً لتلخيص السياق.", isError = true)
            return
        }
        viewModelScope.launch {
            performContextSummarization(conv, force = true)
        }
    }

    private fun launchGeneration(
        conversation: Conversation,
        targetAssistantMessage: ChatMessage,
        model: ImportedModel,
        isResume: Boolean,
    ) {
        generationJob?.cancel()
        generationJob = viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(isGenerating = true) }
            var currentConv = conversation
            var currentMsg = targetAssistantMessage
            // Always use live model.settings on resume so raising contextSize or tweaking settings takes effect immediately!
            val settings = if (isResume) {
                model.settings
            } else {
                targetAssistantMessage.settingsSnapshotJson?.let {
                    runCatching { MasaJson.decodeFromString<ModelSettings>(it) }.getOrNull()
                } ?: model.settings
            }

            try {
                // Auto-summarize older turns before context fills up (skip during explicit Resume so continuation stays verbatim)
                val allBefore = db.getMessages(currentConv.id).filter { it.createdAt < currentMsg.createdAt }
                val estimated = estimateContextTokens(currentConv, allBefore)
                val threshold = (settings.contextSize * (_uiState.value.appSettings.autoSummarizeThresholdPercent / 100.0)).toInt()
                if (!isResume && _uiState.value.appSettings.autoSummarizeEnabled && estimated >= threshold && allBefore.size >= 4) {
                    currentConv = performContextSummarization(currentConv, force = false) ?: currentConv
                }

                val turnsBefore = buildContextTurns(currentConv, allBefore)
                val effectiveSystemPrompt = buildString {
                    if (settings.systemPrompt.isNotBlank()) append(settings.systemPrompt)
                    if (currentConv.summaryContext.isNotBlank()) {
                        if (isNotEmpty()) append("\n\n")
                        append("ملخص السياق السابق لهذه المحادثة:\n")
                        append(currentConv.summaryContext)
                    }
                }

                var lastDbPersistMs = System.currentTimeMillis()
                var pendingTokensSinceSave = 0
                val contentBuilder = StringBuilder(currentMsg.content)
                val thinkBuilder = StringBuilder(currentMsg.thinkingContent)

                val onChunk: suspend (com.masaai.app.engine.StreamChunk) -> Unit = { chunk ->
                    if (chunk.thinkingDelta.isNotEmpty()) thinkBuilder.append(chunk.thinkingDelta)
                    if (chunk.contentDelta.isNotEmpty()) contentBuilder.append(chunk.contentDelta)
                    pendingTokensSinceSave++

                    val now = System.currentTimeMillis()
                    currentMsg = currentMsg.copy(
                        content = contentBuilder.toString(),
                        thinkingContent = thinkBuilder.toString(),
                        tokensPerSecond = if (chunk.tokensPerSecond > 0) chunk.tokensPerSecond else currentMsg.tokensPerSecond,
                        promptTokens = if (chunk.promptTokens > 0) chunk.promptTokens else currentMsg.promptTokens,
                        completionTokens = if (chunk.completionTokens > 0) chunk.completionTokens else currentMsg.completionTokens,
                        updatedAt = now,
                    )
                    updateMessageInUi(currentMsg)

                    // Instant incremental persistence every ~120ms or 6 tokens for crash-proof Resume!
                    if (now - lastDbPersistMs >= 120L || pendingTokensSinceSave >= 6) {
                        lastDbPersistMs = now
                        pendingTokensSinceSave = 0
                        db.upsertMessage(currentMsg)
                    }
                }

                val result = if (isResume) {
                    engine.streamResumeContinuation(
                        turnsBeforeAssistant = turnsBefore,
                        systemPrompt = effectiveSystemPrompt,
                        partialThinking = currentMsg.thinkingContent,
                        partialContent = currentMsg.content,
                        settings = settings,
                        visionEnabled = model.hasLinkedMmproj,
                        onChunk = onChunk,
                    )
                } else {
                    engine.streamChat(
                        turns = turnsBefore,
                        systemPrompt = effectiveSystemPrompt,
                        settings = settings,
                        visionEnabled = model.hasLinkedMmproj,
                        onChunk = onChunk,
                    )
                }

                result.onSuccess { finalChunk ->
                    val hitLengthLimit = finalChunk.finishReason.equals("length", ignoreCase = true)
                    val finalMsg = currentMsg.copy(
                        status = if (hitLengthLimit) MessageStatus.INTERRUPTED else MessageStatus.COMPLETED,
                        errorMessage = if (hitLengthLimit) {
                            "امتلأ حد السياق (${settings.contextSize}) — ارفع حجم السياق من تبويب النماذج ثم اضغط (أكمل) لمتابعة الرد."
                        } else {
                            null
                        },
                        tokensPerSecond = if (finalChunk.tokensPerSecond > 0) finalChunk.tokensPerSecond else currentMsg.tokensPerSecond,
                        promptTokens = if (finalChunk.promptTokens > 0) finalChunk.promptTokens else currentMsg.promptTokens,
                        completionTokens = if (finalChunk.completionTokens > 0) finalChunk.completionTokens else currentMsg.completionTokens,
                        updatedAt = System.currentTimeMillis(),
                    )
                    db.upsertMessage(finalMsg)
                    val refreshed = db.getMessages(currentConv.id)
                    _uiState.update {
                        it.copy(
                            messages = refreshed,
                            estimatedContextUsedTokens = estimateContextTokens(currentConv, refreshed),
                        )
                    }
                    if (hitLengthLimit) {
                        showBanner("امتلأ السياق — ارفع حجم السياق من إعدادات النموذج ثم اضغط (أكمل) دون إعادة توليد.", isError = true)
                    }
                    saveActivePromptCache()
                }.onFailure { err ->
                    val interrupted = currentMsg.copy(
                        status = MessageStatus.INTERRUPTED,
                        errorMessage = err.message,
                        updatedAt = System.currentTimeMillis(),
                    )
                    db.upsertMessage(interrupted)
                    updateMessageInUi(interrupted)
                    showBanner("توقف الرد — محفوظ حتى آخر حرف ويمكنك الضغط على (أكمل): ${err.message}", isError = true)
                }
            } catch (_: CancellationException) {
                val stopped = currentMsg.copy(
                    status = MessageStatus.STOPPED,
                    updatedAt = System.currentTimeMillis(),
                )
                db.upsertMessage(stopped)
                updateMessageInUi(stopped)
            } finally {
                _uiState.update { it.copy(isGenerating = false) }
            }
        }
    }

    private suspend fun performContextSummarization(conv: Conversation, force: Boolean): Conversation? {
        val msgs = withContext(Dispatchers.IO) { db.getMessages(conv.id) }
        val keepRecent = if (msgs.size > 4) 2 else 0
        val toCompress = if (keepRecent > 0) msgs.dropLast(keepRecent) else msgs
        if (toCompress.isEmpty()) {
            if (force) showBanner("لا توجد رسائل كافية للتلخيص بعد.")
            return null
        }

        val startIdx = conv.summarizedUpToMessageId?.let { id ->
            val found = toCompress.indexOfFirst { it.id == id }
            if (found >= 0) found + 1 else 0
        } ?: 0
        val slice = toCompress.drop(startIdx)
        if (slice.isEmpty()) {
            if (force) showBanner("تم تلخيص الرسائل السابقة بالفعل.")
            return conv
        }

        _uiState.update { it.copy(isSummarizing = true) }
        val transcript = slice.joinToString("\n\n") { m ->
            val who = if (m.role == MessageRole.USER) "المستخدم" else "المساعد"
            "$who: ${m.content.take(2000)}"
        }
        val res = engine.summarizeContext(conv.summaryContext, transcript)
        _uiState.update { it.copy(isSummarizing = false) }

        return res.fold(
            onSuccess = { summary ->
                val updated = conv.copy(
                    summaryContext = summary,
                    summarizedUpToMessageId = slice.last().id,
                    updatedAt = System.currentTimeMillis(),
                )
                withContext(Dispatchers.IO) { db.upsertConversation(updated) }
                _uiState.update {
                    it.copy(
                        activeConversation = updated,
                        estimatedContextUsedTokens = estimateContextTokens(updated, msgs),
                    )
                }
                showBanner("تم تلخيص السياق القديم تلقائياً للحفاظ على مساحة الذاكرة.")
                updated
            },
            onFailure = { err ->
                if (force) showBanner("تعذّر تلخيص السياق: ${err.message}", isError = true)
                null
            },
        )
    }

    private fun buildContextTurns(conv: Conversation, allMessages: List<ChatMessage>): List<ChatTurnInput> {
        val afterSummary = conv.summarizedUpToMessageId?.let { lastSumId ->
            val idx = allMessages.indexOfFirst { it.id == lastSumId }
            if (idx >= 0) allMessages.drop(idx + 1) else allMessages
        } ?: allMessages
        return afterSummary
            .filter { it.role != MessageRole.SYSTEM && (it.content.isNotBlank() || it.attachments.isNotEmpty()) }
            .map { ChatTurnInput(role = it.role, content = it.content, attachments = it.attachments) }
    }

    private fun estimateContextTokens(conv: Conversation, msgs: List<ChatMessage>): Int {
        val activeTurns = buildContextTurns(conv, msgs)
        val chars = conv.summaryContext.length + activeTurns.sumOf { t ->
            t.content.length + t.attachments.sumOf { it.textContent?.length ?: 0 }
        }
        return (chars / 3).coerceAtLeast(0)
    }

    private suspend fun saveActivePromptCache() {
        val cacheFile = _uiState.value.activeConversation?.promptCacheFile ?: return
        if (engine.snapshot.value.state == EngineRuntimeState.READY) {
            engine.savePromptCache(cacheFile)
        }
    }

    private fun markActiveGenerationInterrupted(reason: String) {
        generationJob?.cancel()
        generationJob = null
        viewModelScope.launch(Dispatchers.IO) {
            val generating = _uiState.value.messages.lastOrNull { it.status == MessageStatus.GENERATING }
            if (generating != null) {
                val interrupted = generating.copy(
                    status = MessageStatus.INTERRUPTED,
                    errorMessage = reason,
                    updatedAt = System.currentTimeMillis(),
                )
                db.upsertMessage(interrupted)
                updateMessageInUi(interrupted)
            }
            _uiState.update { it.copy(isGenerating = false) }
        }
    }

    private fun updateMessageInUi(updated: ChatMessage) {
        _uiState.update { state ->
            val list = state.messages.toMutableList()
            val idx = list.indexOfFirst { it.id == updated.id }
            if (idx >= 0) {
                list[idx] = updated
            } else {
                list.add(updated)
            }
            state.copy(messages = list)
        }
    }

    // ---- Conversation Export (Markdown / JSON) ----

    fun exportActiveConversation(uri: Uri, asJson: Boolean) {
        val conv = _uiState.value.activeConversation ?: return
        val msgs = _uiState.value.messages
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val text = if (asJson) {
                    MasaPrettyJson.encodeToString(msgs)
                } else {
                    buildString {
                        appendLine("# ${conv.title}")
                        appendLine()
                        if (conv.summaryContext.isNotBlank()) {
                            appendLine("> **ملخص السياق:** ${conv.summaryContext}")
                            appendLine()
                        }
                        for (m in msgs) {
                            val header = if (m.role == MessageRole.USER) "## المستخدم" else "## Masa Ai (${m.modelName ?: ""})"
                            appendLine(header)
                            if (m.thinkingContent.isNotBlank()) {
                                appendLine("<details><summary>التفكير</summary>\n\n${m.thinkingContent}\n\n</details>\n")
                            }
                            appendLine(m.content)
                            appendLine()
                            appendLine("---")
                            appendLine()
                        }
                    }
                }
                app.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(text.toByteArray(Charsets.UTF_8))
                } ?: throw IllegalStateException("تعذّر الكتابة إلى الملف")
                showBanner("تم تصدير المحادثة بنجاح.")
            } catch (t: Throwable) {
                showBanner("فشل تصدير المحادثة: ${t.message}", isError = true)
            }
        }
    }

    // =========================================================
    // Local OpenAI Server (127.0.0.1) + API Key
    // =========================================================

    fun toggleLocalServer(enable: Boolean, port: Int = _uiState.value.appSettings.localServerPort) {
        viewModelScope.launch(Dispatchers.IO) {
            val safePort = port.coerceIn(1024, 65535)
            val updatedSettings = _uiState.value.appSettings.copy(
                localServerEnabled = enable,
                localServerPort = safePort,
            )
            db.saveAppSettings(updatedSettings)
            _uiState.update { it.copy(appSettings = updatedSettings) }

            if (enable) {
                MasaEngineService.start(app)
                val res = localServer.start(safePort)
                res.onSuccess {
                    showBanner("تم تشغيل السيرفر المحلي على http://127.0.0.1:$safePort/v1")
                }.onFailure { err ->
                    showBanner("تعذّر تشغيل السيرفر: ${err.message}", isError = true)
                }
            } else {
                localServer.stop()
                if (engine.snapshot.value.state == EngineRuntimeState.STOPPED) {
                    MasaEngineService.stop(app)
                }
                showBanner("تم إيقاف السيرفر المحلي.")
            }
        }
    }

    fun regenerateLocalApiKey() {
        viewModelScope.launch(Dispatchers.IO) {
            val newKey = MasaDatabase.generateApiKey()
            val updated = _uiState.value.appSettings.copy(localServerApiKey = newKey)
            db.saveAppSettings(updated)
            _uiState.update { it.copy(appSettings = updated) }
            showBanner("تم تجديد المفتاح المحلي بنجاح (يطبق فوراً دون إعادة تشغيل المحرك).")
        }
    }

    // =========================================================
    // System Settings, Guards, Logs, Backup, Hardware Probe
    // =========================================================

    fun updateAppSettings(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch(Dispatchers.IO) {
            val updated = transform(_uiState.value.appSettings)
            db.saveAppSettings(updated)
            _uiState.update { it.copy(appSettings = updated) }
        }
    }

    fun exportBackupZip(uri: Uri) {
        viewModelScope.launch {
            try {
                val summary = backupManager.exportBackupZip(uri)
                showBanner(
                    "تم حفظ النسخة الاحتياطية: ${summary.conversationsCount} محادثة، ${summary.messagesCount} رسالة" +
                        if (summary.includedKeystore) " + مفتاح توقيع APK." else ".",
                )
            } catch (t: Throwable) {
                showBanner("فشل إنشاء النسخة الاحتياطية: ${t.message}", isError = true)
            }
        }
    }

    fun restoreBackupZip(uri: Uri) {
        viewModelScope.launch {
            try {
                val summary = backupManager.restoreBackupZip(uri)
                refreshAllFromDb()
                showBanner(
                    "تمت الاستعادة: ${summary.conversationsCount} محادثة، ${summary.messagesCount} رسالة" +
                        if (summary.includedKeystore) " + مفتاح توقيع APK." else ".",
                )
            } catch (t: Throwable) {
                showBanner("فشل استعادة النسخة الاحتياطية: ${t.message}", isError = true)
            }
        }
    }

    fun importSigningKeystore(uri: Uri) {
        viewModelScope.launch {
            try {
                val info = backupManager.importSigningKeystore(uri)
                _uiState.update { it.copy(keystoreInfo = info) }
                showBanner("تم حفظ مفتاح توقيع APK (${info.fileName}) وسيُضمّن تلقائياً في النسخ الاحتياطي.")
            } catch (t: Throwable) {
                showBanner("فشل استيراد مفتاح التوقيع: ${t.message}", isError = true)
            }
        }
    }

    fun runHardwareProbe() {
        if (_uiState.value.isProbingHardware) return
        viewModelScope.launch {
            _uiState.update { it.copy(isProbingHardware = true, probeResults = emptyList()) }
            val results = listOf(
                NativeEngineProbe.runEngineCheck(app, EngineId.OFFICIAL, listOf("--version")),
                NativeEngineProbe.runEngineCheck(app, EngineId.OFFICIAL, listOf("--list-devices")),
                NativeEngineProbe.runEngineCheck(app, EngineId.DORY, listOf("--version")),
            )
            engine.detectDevices()
            _uiState.update { it.copy(isProbingHardware = false, probeResults = results) }
        }
    }

    // =========================================================
    // Local Dream (QNN Image Generation) & NPU Forge Integration
    // =========================================================

    fun importLocalDreamQnnZip(uri: Uri) {
        viewModelScope.launch {
            _uiState.update { it.copy(localDreamImportStatus = "جاري فحص وفك ضغط حزمة QNN ZIP...") }
            val res = localDreamEngine.importQnnZip(uri) { msg ->
                _uiState.update { it.copy(localDreamImportStatus = msg) }
            }
            _uiState.update { it.copy(localDreamImportStatus = null) }
            res.onSuccess { model ->
                showBanner("تم استيراد نموذج الصور: ${model.name} (${model.backend.labelAr})")
            }.onFailure { err ->
                showBanner("فشل استيراد حزمة QNN ZIP: ${err.message}", isError = true)
            }
        }
    }

    fun importLocalDreamZipFromPath(
        file: java.io.File,
        displayName: String,
        onImported: () -> Unit,
    ) {
        viewModelScope.launch {
            _uiState.update { it.copy(localDreamImportStatus = "جاري إضافة $displayName إلى Local Dream...") }
            val res = localDreamEngine.importLocalZipFile(file, displayName) { msg ->
                _uiState.update { it.copy(localDreamImportStatus = msg) }
            }
            _uiState.update { it.copy(localDreamImportStatus = null) }
            res.onSuccess { model ->
                showBanner("تمت إضافة ${model.name} إلى Local Dream وهو جاهز لتوليد الصور!")
                onImported()
            }.onFailure { err ->
                showBanner("فشل استيراد الناتج إلى Local Dream: ${err.message}", isError = true)
            }
        }
    }

    fun generateLocalDreamImage(
        model: com.masaai.app.imagegen.ImageModelEntry,
        params: com.masaai.app.imagegen.ImageGenParams,
    ) {
        viewModelScope.launch {
            val res = localDreamEngine.generateImage(model, params)
            res.onSuccess { rec ->
                showBanner("تم توليد الصورة (${rec.width}×${rec.height}) في ${String.format("%.1fs", rec.durationMs / 1000.0)}.")
            }.onFailure { err ->
                showBanner("فشل توليد الصورة: ${err.message}", isError = true)
            }
        }
    }

    fun abortLocalDreamGeneration() {
        localDreamEngine.abortGeneration()
    }

    fun stopLocalDreamBackend() {
        viewModelScope.launch {
            localDreamEngine.stopBackend()
            showBanner("تم تفريغ نموذج الصور من الذاكرة.")
        }
    }

    fun deleteLocalDreamModel(model: com.masaai.app.imagegen.ImageModelEntry) {
        viewModelScope.launch {
            localDreamEngine.deleteModel(model)
            showBanner("تم حذف نموذج الصور: ${model.name}")
        }
    }

    fun saveGeneratedImageToGallery(record: com.masaai.app.imagegen.GeneratedImageRecord) {
        viewModelScope.launch {
            val res = localDreamEngine.saveToDeviceGallery(record)
            res.onSuccess { name ->
                showBanner("تم حفظ الصورة في المعرض: Pictures/MasaAi/$name")
            }.onFailure { err ->
                showBanner("فشل حفظ الصورة في المعرض: ${err.message}", isError = true)
            }
        }
    }

    fun deleteGeneratedImage(record: com.masaai.app.imagegen.GeneratedImageRecord) {
        viewModelScope.launch {
            localDreamEngine.deleteGalleryImage(record)
        }
    }

    fun unloadAllHeavyEnginesForNpuForge(onReady: () -> Unit) {
        viewModelScope.launch {
            saveActivePromptCache()
            engine.unloadModel()
            localDreamEngine.stopBackend()
            videoGenEngine.abortAndStop()
            openCodeEngine.stop()
            onReady()
        }
    }

    // =========================================================
    // Multi-Model Video Generation (FastWan NPU + sd.cpp GGUF)
    // =========================================================

    fun importVideoZip(uri: Uri) {
        viewModelScope.launch {
            _uiState.update { it.copy(videoImportStatus = "جاري فحص وفك ضغط حزمة نموذج الفيديو...") }
            val res = videoGenEngine.importVideoZip(uri) { msg ->
                _uiState.update { it.copy(videoImportStatus = msg) }
            }
            _uiState.update { it.copy(videoImportStatus = null) }
            res.onSuccess { model ->
                showBanner("تم استيراد نموذج الفيديو: ${model.name} (${model.backend.labelAr})")
            }.onFailure { err ->
                showBanner("فشل استيراد حزمة الفيديو: ${err.message}", isError = true)
            }
        }
    }

    fun importVideoSeparateFiles(
        name: String,
        backend: com.masaai.app.videogen.VideoEngineBackend,
        ditUri: Uri,
        vaeUri: Uri?,
        teUri: Uri?,
    ) {
        viewModelScope.launch {
            _uiState.update { it.copy(videoImportStatus = "جاري استيراد ملفات نموذج الفيديو ($name)...") }
            val res = videoGenEngine.importSeparateFiles(name, backend, ditUri, vaeUri, teUri) { msg ->
                _uiState.update { it.copy(videoImportStatus = msg) }
            }
            _uiState.update { it.copy(videoImportStatus = null) }
            res.onSuccess { model ->
                showBanner("تم إعداد نموذج الفيديو ${model.name} بنجاح!")
            }.onFailure { err ->
                showBanner("فشل استيراد ملفات الفيديو: ${err.message}", isError = true)
            }
        }
    }

    fun generateVideo(
        model: com.masaai.app.videogen.VideoModelEntry,
        params: com.masaai.app.videogen.VideoGenParams,
    ) {
        viewModelScope.launch {
            val res = videoGenEngine.generateVideo(model, params)
            res.onSuccess { rec ->
                showBanner("تم توليد الفيديو (${rec.width}×${rec.height}, ${rec.fps}fps) بنجاح!")
            }.onFailure { err ->
                showBanner("فشل توليد الفيديو: ${err.message}", isError = true)
            }
        }
    }

    fun abortVideoGeneration() {
        videoGenEngine.abortAndStop()
    }

    fun deleteVideoModel(model: com.masaai.app.videogen.VideoModelEntry) {
        viewModelScope.launch {
            videoGenEngine.deleteModel(model)
            showBanner("تم حذف نموذج الفيديو: ${model.name}")
        }
    }

    fun saveGeneratedVideoToGallery(record: com.masaai.app.videogen.GeneratedVideoRecord) {
        viewModelScope.launch {
            val res = videoGenEngine.saveVideoToDeviceGallery(record)
            res.onSuccess { name ->
                showBanner("تم حفظ الفيديو في المعرض: Movies/MasaAi/$name")
            }.onFailure { err ->
                showBanner("فشل حفظ الفيديو: ${err.message}", isError = true)
            }
        }
    }

    fun deleteGeneratedVideo(record: com.masaai.app.videogen.GeneratedVideoRecord) {
        viewModelScope.launch {
            videoGenEngine.deleteGalleryVideo(record)
        }
    }

    // =========================================================
    // OpenCode Embedded Coding Agent (Native Bionic ARM64)
    // =========================================================

    fun startOpenCode() {
        viewModelScope.launch {
            // Wire OpenCode to Masa Ai's local OpenAI server if enabled, or directly to internal llama-server /v1
            val settings = _uiState.value.appSettings
            val activeModel = engine.snapshot.value.activeModel
            val baseUrl: String?
            val apiKey: String?
            if (localServer.status.value.running) {
                baseUrl = "http://127.0.0.1:${localServer.status.value.port}/v1"
                apiKey = settings.localServerApiKey
            } else if (engine.internalBaseUrl != null) {
                baseUrl = "${engine.internalBaseUrl}/v1"
                apiKey = engine.internalApiKey
            } else {
                baseUrl = null
                apiKey = null
            }

            val res = openCodeEngine.start(
                localApiBaseUrl = baseUrl,
                localApiKey = apiKey,
                activeLocalModelName = activeModel?.name,
            )
            res.onSuccess {
                showBanner("تم تشغيل OpenCode بنجاح وهو جاهز للبرمجة!")
            }.onFailure { err ->
                showBanner("تعذّر تشغيل OpenCode: ${err.message}", isError = true)
            }
        }
    }

    fun stopOpenCode() {
        viewModelScope.launch {
            openCodeEngine.stop()
            showBanner("تم إيقاف خادم OpenCode.")
        }
    }
}
