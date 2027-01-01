package com.masaai.app.videogen

import kotlinx.serialization.Serializable

@Serializable
enum class VideoEngineBackend(
    val id: String,
    val labelAr: String,
    val shortBadge: String,
    val isNpuDit: Boolean,
    val defaultFps: Int,
    val defaultSteps: Int,
    val defaultCfg: Float,
    val defaultScheduler: String,
    val defaultFlowShift: Float,
) {
    FASTWAN_NPU(
        id = "fastwan",
        labelAr = "FastWan2.2 TI2V 5B (Hexagon NPU)",
        shortBadge = "NPU • 3 خطوات",
        isNpuDit = true,
        defaultFps = 24,
        defaultSteps = 3,
        defaultCfg = 1.0f,
        defaultScheduler = "lcm",
        defaultFlowShift = 3.0f,
    ),
    WAN21_GGUF(
        id = "wan21",
        labelAr = "Wan 2.1 1.3B (GGUF Vulkan/CPU)",
        shortBadge = "GGUF • 1.2GB",
        isNpuDit = false,
        defaultFps = 16,
        defaultSteps = 18,
        defaultCfg = 6.0f,
        defaultScheduler = "euler",
        defaultFlowShift = 5.0f,
    ),
    LTX_VIDEO_GGUF(
        id = "ltx",
        labelAr = "LTX-Video 2B 0.9.8 Distilled / LTX-2.3 (GGUF)",
        shortBadge = "GGUF • 2B سريع",
        isNpuDit = false,
        defaultFps = 24,
        defaultSteps = 8,
        defaultCfg = 3.0f,
        defaultScheduler = "euler",
        defaultFlowShift = 2.0f,
    ),
    WAN22_GGUF(
        id = "wan22",
        labelAr = "Wan 2.2 TI2V 5B (GGUF Vulkan/CPU)",
        shortBadge = "GGUF • 5B",
        isNpuDit = false,
        defaultFps = 24,
        defaultSteps = 12,
        defaultCfg = 5.0f,
        defaultScheduler = "euler",
        defaultFlowShift = 5.0f,
    ),
}

@Serializable
data class VideoResolution(
    val width: Int,
    val height: Int,
    val label: String,
) {
    override fun toString(): String = "$label (${width}×${height})"
}

object VideoPresets {
    val RESOLUTIONS_GGUF = listOf(
        VideoResolution(480, 320, "3:2 سريع جداً"),
        VideoResolution(512, 320, "16:10 خفيف"),
        VideoResolution(512, 512, "1:1 مربع"),
        VideoResolution(640, 384, "16:9 متوازن"),
        VideoResolution(384, 640, "9:16 طولي"),
        VideoResolution(768, 512, "3:2 (LTX)"),
        VideoResolution(832, 480, "16:9 HD"),
        VideoResolution(480, 832, "9:16 HD"),
    )

    val RESOLUTIONS_FASTWAN_NPU = listOf(
        VideoResolution(640, 384, "16:9 سريع"),
        VideoResolution(384, 640, "9:16 سريع"),
        VideoResolution(832, 480, "16:9 قياسي"),
        VideoResolution(480, 832, "9:16 قياسي"),
        VideoResolution(704, 704, "1:1 مربع"),
        VideoResolution(1280, 704, "16:9 HD أصلي"),
        VideoResolution(704, 1280, "9:16 HD أصلي"),
    )

    val SD_CPP_SCHEDULERS = listOf(
        "euler" to "Euler",
        "euler_a" to "Euler A",
        "heun" to "Heun",
        "dpm++2m" to "DPM++ 2M",
        "dpm++2mv2" to "DPM++ 2M v2",
        "dpm++2s_a" to "DPM++ 2S A",
        "lcm" to "LCM (سريع)",
        "ipndm" to "iPNDM",
        "tcd" to "TCD",
    )
}

@Serializable
data class VideoModelEntry(
    val id: String,
    val name: String,
    val dirPath: String,
    val backend: VideoEngineBackend,
    val ditFileName: String,
    val vaeFileName: String,
    val textEncoderFileName: String,
    val totalSizeBytes: Long = 0L,
    val createdAt: Long = System.currentTimeMillis(),
)

@Serializable
data class GeneratedVideoRecord(
    val id: String,
    val modelName: String,
    val backendLabel: String,
    val prompt: String,
    val width: Int,
    val height: Int,
    val fps: Int,
    val durationSeconds: Int,
    val steps: Int,
    val seed: Long,
    val filePath: String,
    val thumbnailPath: String? = null,
    val generationMs: Long,
    val createdAt: Long = System.currentTimeMillis(),
)

data class VideoGenParams(
    val prompt: String,
    val negativePrompt: String = "low quality, blurry, jittery, distorted, watermark, text, static",
    val width: Int = 640,
    val height: Int = 384,
    val durationSeconds: Int = 2,
    val fps: Int = 16,
    val steps: Int = 12,
    val cfg: Float = 5.0f,
    val seed: Long? = null,
    val scheduler: String = "euler",
    val flowShift: Float = 5.0f,
    val useVulkan: Boolean = true,
    val lowRam: Boolean = true,
    val initImagePath: String? = null,
)

enum class VideoGenState(val labelAr: String) {
    IDLE("جاهز"),
    STARTING("جاري تهيئة محرك الفيديو..."),
    GENERATING("جاري توليد إطارات الفيديو..."),
    ENCODING("جاري ترميز ملف MP4..."),
    ERROR("خطأ"),
}

data class VideoGenSnapshot(
    val state: VideoGenState = VideoGenState.IDLE,
    val activeModel: VideoModelEntry? = null,
    val progressFraction: Float = 0f,
    val statusDetail: String = "",
    val latestRecord: GeneratedVideoRecord? = null,
    val errorMessage: String? = null,
)
