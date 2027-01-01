package com.masaai.app.imagegen

import android.graphics.Bitmap
import kotlinx.serialization.Serializable

@Serializable
enum class ImageModelBackend(
    val cliType: String,
    val labelAr: String,
    val isNpu: Boolean,
    val isDit: Boolean = false,
    val usesFixedCanvas: Boolean = false,
) {
    SD15_NPU("sd15npu", "SD 1.5 (NPU QNN)", isNpu = true),
    SDXL_NPU("sdxl", "SDXL (NPU QNN)", isNpu = true, usesFixedCanvas = true),
    ANIMA_NPU("anima", "Anima (NPU QNN)", isNpu = true, usesFixedCanvas = true),
    ZIMAGE_NPU("zimage", "Z-Image (DiT NPU)", isNpu = true, isDit = true),
    KLEIN_NPU("klein", "FLUX.2 Klein (DiT NPU)", isNpu = true, isDit = true),
    ANIMA_DIT_NPU("animadit", "Anima DiT (NPU)", isNpu = true, isDit = true),
    SD15_CPU("sd15cpu", "SD 1.5 (CPU MNN)", isNpu = false),
    SDXL_CPU("sdxlmnn", "SDXL (CPU MNN)", isNpu = false, usesFixedCanvas = true),
}

@Serializable
data class ImageResolution(
    val width: Int,
    val height: Int,
    val aspectLabel: String = "",
    val hasNativePatch: Boolean = false,
) {
    val effectiveAspectRatio: String
        get() = aspectLabel.ifBlank { computeGcdAspect(width, height) }

    override fun toString(): String = if (aspectLabel.isNotBlank()) {
        "$aspectLabel (${width}×${height})"
    } else {
        "${width}×${height}"
    }

    companion object {
        fun computeGcdAspect(w: Int, h: Int): String {
            if (w <= 0 || h <= 0) return "1:1"
            var a = w
            var b = h
            while (b != 0) {
                val t = b
                b = a % b
                a = t
            }
            return "${w / a}:${h / a}"
        }
    }
}

data class LocalDreamSchedulerOption(
    val id: String,
    val label: String,
    val badge: String = "",
)

object LocalDreamSchedulers {
    val ALL: List<LocalDreamSchedulerOption> = listOf(
        LocalDreamSchedulerOption("dpm", "DPM++ 2M", "متوازن"),
        LocalDreamSchedulerOption("dpm_karras", "DPM++ 2M Karras", "جودة عالية"),
        LocalDreamSchedulerOption("dpm_sde", "DPM++ 2M SDE", "تفاصيل"),
        LocalDreamSchedulerOption("dpm_sde_karras", "DPM++ 2M SDE Karras", "واقعي"),
        LocalDreamSchedulerOption("euler_a", "Euler A", "إبداعي"),
        LocalDreamSchedulerOption("euler_a_karras", "Euler A Karras", "ناعم"),
        LocalDreamSchedulerOption("euler", "Euler", "سريع"),
        LocalDreamSchedulerOption("euler_karras", "Euler Karras", "مستقر"),
        LocalDreamSchedulerOption("lcm", "LCM", "تيربو 4-8 خطوات"),
    )

    fun labelFor(id: String): String = ALL.firstOrNull { it.id == id }?.label ?: id
}

@Serializable
data class ImageModelEntry(
    val id: String,
    val name: String,
    val dirPath: String,
    val backend: ImageModelBackend,
    val defaultWidth: Int = 512,
    val defaultHeight: Int = 512,
    val availableResolutions: List<ImageResolution> = listOf(ImageResolution(512, 512, "1:1")),
    val useVPred: Boolean = false,
    val defaultSteps: Int = 25,
    val defaultCfg: Float = 7.0f,
    val defaultScheduler: String = "dpm_karras",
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
    val isImg2Img: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
)

data class ImageGenParams(
    val prompt: String,
    val negativePrompt: String = "lowres, bad anatomy, bad hands, text, error, blurry, cropped, worst quality, low quality",
    val steps: Int = 25,
    val cfg: Float = 7.0f,
    val width: Int = 512,
    val height: Int = 512,
    val aspectRatio: String = "1:1",
    val seed: Long? = null,
    val scheduler: String = "dpm_karras",
    val showPreview: Boolean = true,
    val lowRam: Boolean = true,
    val inputImagePath: String? = null,
    val denoiseStrength: Float = 0.65f,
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
