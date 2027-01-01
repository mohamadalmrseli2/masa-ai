package com.masaai.app.imagegen

import android.graphics.Bitmap
import kotlinx.serialization.Serializable

@Serializable
enum class ImageModelBackend(val cliType: String, val labelAr: String, val isNpu: Boolean) {
    SD15_NPU("sd15npu", "SD 1.5 (NPU QNN)", true),
    SDXL_NPU("sdxl", "SDXL (NPU QNN)", true),
    ANIMA_NPU("anima", "Anima (NPU QNN)", true),
    SD15_CPU("sd15cpu", "SD 1.5 (CPU MNN)", false),
    SDXL_CPU("sdxlmnn", "SDXL (CPU MNN)", false),
}

@Serializable
data class ImageResolution(val width: Int, val height: Int) {
    override fun toString(): String = "${width}×${height}"
}

@Serializable
data class ImageModelEntry(
    val id: String,
    val name: String,
    val dirPath: String,
    val backend: ImageModelBackend,
    val defaultWidth: Int = 512,
    val defaultHeight: Int = 512,
    val availableResolutions: List<ImageResolution> = listOf(ImageResolution(512, 512)),
    val useVPred: Boolean = false,
    val defaultSteps: Int = 25,
    val defaultCfg: Float = 7.0f,
    val defaultScheduler: String = "dpm",
    val totalSizeBytes: Long = 0L,
    val createdAt: Long = System.currentTimeMillis(),
)

@Serializable
data class GeneratedImageRecord(
    val id: String,
    val modelName: String,
    val backendLabel: String,
    val prompt: String,
    val negativePrompt: String,
    val width: Int,
    val height: Int,
    val steps: Int,
    val cfg: Float,
    val seed: Long,
    val scheduler: String,
    val filePath: String,
    val durationMs: Long,
    val createdAt: Long = System.currentTimeMillis(),
)

data class ImageGenParams(
    val prompt: String,
    val negativePrompt: String = "lowres, bad anatomy, bad hands, text, error, blurry, cropped, worst quality, low quality",
    val steps: Int = 25,
    val cfg: Float = 7.0f,
    val width: Int = 512,
    val height: Int = 512,
    val seed: Long? = null,
    val scheduler: String = "dpm",
    val showPreview: Boolean = true,
    val lowRam: Boolean = true,
)

enum class LocalDreamState(val labelAr: String) {
    IDLE("متوقف"),
    STARTING("جاري تحميل نموذج الصور..."),
    READY("جاهز للتوليد"),
    GENERATING("جاري توليد الصورة..."),
    ERROR("خطأ"),
}

data class LocalDreamSnapshot(
    val state: LocalDreamState = LocalDreamState.IDLE,
    val activeModel: ImageModelEntry? = null,
    val activeResolution: ImageResolution? = null,
    val progressFraction: Float = 0f,
    val progressStep: Int = 0,
    val progressTotalSteps: Int = 0,
    val previewBitmap: Bitmap? = null,
    val latestBitmap: Bitmap? = null,
    val latestRecord: GeneratedImageRecord? = null,
    val errorMessage: String? = null,
)
