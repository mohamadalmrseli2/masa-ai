package com.masaai.app.engine

import com.masaai.app.data.Attachment
import com.masaai.app.data.BackendChoice
import com.masaai.app.data.ImportedModel
import com.masaai.app.data.MessageRole
import com.masaai.app.data.ModelSettings
import kotlinx.coroutines.flow.StateFlow

enum class EngineRuntimeState(val labelAr: String) {
    STOPPED("متوقف"),
    STARTING("جاري تحميل النموذج..."),
    READY("جاهز"),
    ERROR("خطأ"),
}

data class DetectedDevice(
    val id: String,
    val description: String,
    val backend: BackendChoice,
)

data class EngineSnapshot(
    val state: EngineRuntimeState = EngineRuntimeState.STOPPED,
    val activeModel: ImportedModel? = null,
    val activeEngineId: EngineId? = null,
    val activeBackend: BackendChoice = BackendChoice.CPU,
    val internalPort: Int = 0,
    val processPid: Long? = null,
    val fallbackNotice: String? = null,
    val errorMessage: String? = null,
    val detectedDevices: List<DetectedDevice> = emptyList(),
)

data class ChatTurnInput(
    val role: MessageRole,
    val content: String,
    val attachments: List<Attachment> = emptyList(),
)

data class StreamChunk(
    val contentDelta: String = "",
    val thinkingDelta: String = "",
    val tokensPerSecond: Double = 0.0,
    val promptTokens: Int = 0,
    val completionTokens: Int = 0,
    val finished: Boolean = false,
    val finishReason: String? = null,
)

data class BenchmarkRunOutput(
    val promptTokPerSec: Double,
    val genTokPerSec: Double,
    val ttftMs: Long,
    val peakRamMb: Long,
    val backendUsed: BackendChoice,
    val engineLabel: String,
)

/**
 * Unified interface for all local LLM engines (Official llama.cpp, Dory, and future engines like QNN).
 */
interface LlmEngine {
    val snapshot: StateFlow<EngineSnapshot>
    val internalBaseUrl: String?
    val internalApiKey: String

    suspend fun detectDevices(): List<DetectedDevice>

    suspend fun loadModel(
        model: ImportedModel,
        backendOverride: BackendChoice? = null,
        allowCpuFallback: Boolean = true,
    ): Result<EngineSnapshot>

    fun updateActiveModelSettings(updatedModel: ImportedModel)

    suspend fun unloadModel()

    suspend fun streamChat(
        turns: List<ChatTurnInput>,
        systemPrompt: String,
        settings: ModelSettings,
        visionEnabled: Boolean,
        onChunk: suspend (StreamChunk) -> Unit,
    ): Result<StreamChunk>

    /**
     * Continues an interrupted assistant response from the exact last saved character
     * (prefilling the assistant turn rather than starting a new message).
     */
    suspend fun streamResumeContinuation(
        turnsBeforeAssistant: List<ChatTurnInput>,
        systemPrompt: String,
        partialThinking: String,
        partialContent: String,
        settings: ModelSettings,
        visionEnabled: Boolean,
        onChunk: suspend (StreamChunk) -> Unit,
    ): Result<StreamChunk>

    suspend fun summarizeContext(
        existingSummary: String,
        transcriptToCompress: String,
    ): Result<String>

    suspend fun savePromptCache(slotFileName: String): Boolean

    suspend fun restorePromptCache(slotFileName: String): Boolean

    suspend fun runBenchmark(
        model: ImportedModel,
        backend: BackendChoice,
    ): Result<BenchmarkRunOutput>

    fun abortCurrentGeneration()

    fun clearFallbackNotice()
}
