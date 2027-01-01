package com.masaai.app.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

val MasaJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    prettyPrint = false
}

val MasaPrettyJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    prettyPrint = true
}

@Serializable
enum class EngineChoice(val labelAr: String) {
    AUTO("تلقائي"),
    OFFICIAL("llama.cpp الرسمي"),
    DORY("محرك Dory (CPU)"),
}

@Serializable
enum class BackendChoice(val labelAr: String) {
    AUTO("تلقائي (الأسرع)"),
    CPU("CPU"),
    VULKAN("Vulkan (Adreno GPU)"),
    OPENCL("OpenCL (Adreno GPU)"),
    HEXAGON("Hexagon (NPU)"),
}

@Serializable
enum class ThinkingMode(val labelAr: String) {
    OFF("إيقاف"),
    MEDIUM("متوسط"),
    FULL("كامل"),
}

@Serializable
enum class ProfilePreset(
    val labelAr: String,
    val temperature: Float,
    val topP: Float,
    val defaultContext: Int,
    val thinkingMode: ThinkingMode,
    val systemPrompt: String,
) {
    CODING(
        labelAr = "برمجة",
        temperature = 0.2f,
        topP = 0.9f,
        defaultContext = 8192,
        thinkingMode = ThinkingMode.MEDIUM,
        systemPrompt = "أنت مساعد برمجة محلي دقيق ومحترف. اكتب كوداً نظيفاً وكاملاً وقابلاً للتشغيل مباشرة دون اختصارات أو نصوص مؤقتة، مع شرح مختصر باللغة العربية عند الحاجة.",
    ),
    CHAT(
        labelAr = "شات",
        temperature = 0.7f,
        topP = 0.95f,
        defaultContext = 4096,
        thinkingMode = ThinkingMode.MEDIUM,
        systemPrompt = "أنت Masa Ai، مساعد ذكي محلي يعمل على الجهاز. أجب بوضوح ودقة باللغة العربية ما لم يطلب المستخدم لغة أخرى.",
    ),
    FAST(
        labelAr = "سريع",
        temperature = 0.45f,
        topP = 0.9f,
        defaultContext = 2048,
        thinkingMode = ThinkingMode.OFF,
        systemPrompt = "أجب باختصار مباشر وسريع دون إطالة.",
    ),
    CUSTOM(
        labelAr = "مخصص",
        temperature = 0.6f,
        topP = 0.92f,
        defaultContext = 4096,
        thinkingMode = ThinkingMode.MEDIUM,
        systemPrompt = "أنت Masa Ai، مساعد شخصي محلي.",
    ),
}

@Serializable
data class GgufCapabilities(
    val supportsTools: Boolean = false,
    val supportsThinking: Boolean = false,
    val supportsVision: Boolean = false,
    val isDory: Boolean = false,
    val isMoe: Boolean = false,
    val expertCount: Int = 0,
    val expertUsedCount: Int = 0,
    val hasChatTemplate: Boolean = false,
    val chatTemplatePreview: String = "",
)

@Serializable
data class ModelSettings(
    val engineChoice: EngineChoice = EngineChoice.AUTO,
    val backendChoice: BackendChoice = BackendChoice.AUTO,
    val threads: Int = 6,
    val gpuLayers: Int = 99,
    val contextSize: Int = 4096,
    val temperature: Float = 0.7f,
    val topP: Float = 0.95f,
    val systemPrompt: String = ProfilePreset.CHAT.systemPrompt,
    val doryLoops: Int = 2, // 1..4, default 2 per SPEC
    val thinkingMode: ThinkingMode = ThinkingMode.MEDIUM,
    val activeProfile: ProfilePreset = ProfilePreset.CHAT,
    val detectedFastestBackend: BackendChoice? = null,
    val moeCpuOffload: Boolean = false,
    val moeCpuLayers: Int = 0,
    val flashAttention: Boolean = true,
    val kvCacheQuant: String = "F16", // F16, Q8_0, Q4_0
) {
    fun applyProfile(preset: ProfilePreset): ModelSettings = copy(
        activeProfile = preset,
        temperature = preset.temperature,
        topP = preset.topP,
        contextSize = preset.defaultContext,
        thinkingMode = preset.thinkingMode,
        systemPrompt = preset.systemPrompt,
    )
}

@Serializable
data class ImportedModel(
    val id: String,
    val name: String,
    val fileName: String,
    val filePath: String,
    val mmprojPath: String? = null,
    val mmprojFileName: String? = null,
    val fileSizeBytes: Long,
    val architecture: String = "unknown",
    val quantization: String = "unknown",
    val layerCount: Int = 0,
    val defaultContextLength: Int = 4096,
    val parameterLabel: String = "",
    val chatTemplate: String = "",
    val capabilities: GgufCapabilities = GgufCapabilities(),
    val settings: ModelSettings = ModelSettings(),
    val importedAt: Long = System.currentTimeMillis(),
) {
    val hasLinkedMmproj: Boolean
        get() = !mmprojPath.isNullOrBlank() && java.io.File(mmprojPath).exists()

    val effectiveCapabilities: GgufCapabilities
        get() = capabilities.copy(
            supportsVision = capabilities.supportsVision || hasLinkedMmproj,
        )
}

@Serializable
data class Attachment(
    val id: String,
    val name: String,
    val mimeType: String,
    val localPath: String,
    val isImage: Boolean,
    val sizeBytes: Long = 0L,
    val textContent: String? = null,
)

@Serializable
enum class MessageRole {
    USER,
    ASSISTANT,
    SYSTEM,
}

@Serializable
enum class MessageStatus {
    COMPLETED,
    GENERATING,
    INTERRUPTED,
    STOPPED,
    ERROR,
}

@Serializable
data class ChatMessage(
    val id: String,
    val conversationId: String,
    val role: MessageRole,
    val content: String,
    val thinkingContent: String = "",
    val status: MessageStatus = MessageStatus.COMPLETED,
    val attachments: List<Attachment> = emptyList(),
    val modelId: String? = null,
    val modelName: String? = null,
    val settingsSnapshotJson: String? = null,
    val tokensPerSecond: Double = 0.0,
    val promptTokens: Int = 0,
    val completionTokens: Int = 0,
    val errorMessage: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)

@Serializable
data class Conversation(
    val id: String,
    val title: String,
    val modelId: String? = null,
    val summaryContext: String = "",
    val summarizedUpToMessageId: String? = null,
    val promptCacheFile: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)

@Serializable
data class BenchmarkResult(
    val id: String,
    val modelId: String,
    val modelName: String,
    val engineLabel: String,
    val backend: BackendChoice,
    val promptTokPerSec: Double,
    val genTokPerSec: Double,
    val ttftMs: Long,
    val peakRamMb: Long,
    val timestamp: Long = System.currentTimeMillis(),
)

@Serializable
data class AppSettings(
    val autoResumeOnInterrupt: Boolean = false,
    val localServerEnabled: Boolean = false,
    val localServerPort: Int = 8080,
    val localServerApiKey: String = "",
    val thermalGuardEnabled: Boolean = true,
    val thermalWarnCelsius: Float = 43.0f,
    val thermalPauseCelsius: Float = 46.0f,
    val batteryGuardEnabled: Boolean = true,
    val batteryWarnPercent: Int = 15,
    val batteryPausePercent: Int = 10,
    val autoSummarizeEnabled: Boolean = true,
    val autoSummarizeThresholdPercent: Int = 78,
    val lastLoadedModelId: String? = null,
    val themeId: String = "CYAN_GOLD",
)

@Serializable
data class BackupPayload(
    val schemaVersion: Int = 1,
    val exportedAt: Long = System.currentTimeMillis(),
    val appSettings: AppSettings,
    val models: List<ImportedModel>,
    val conversations: List<Conversation>,
    val messages: List<ChatMessage>,
    val benchmarks: List<BenchmarkResult>,
)
