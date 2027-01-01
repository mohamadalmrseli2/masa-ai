package com.masaai.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection

@Immutable
data class MasaPalette(
    val id: String,
    val nameAr: String,
    val subtitleAr: String,
    val isLight: Boolean = false,
    val background: Color,
    val surface: Color,
    val surfaceVariant: Color,
    val primary: Color,
    val onPrimary: Color,
    val secondary: Color,
    val onSecondary: Color,
    val userBubbleBg: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val border: Color,
    val success: Color = Color(0xFF34D399),
    val warning: Color = Color(0xFFFBBF24),
    val error: Color = Color(0xFFF87171),
)

enum class MasaThemePreset(val palette: MasaPalette) {
    CYAN_GOLD(
        MasaPalette(
            id = "CYAN_GOLD",
            nameAr = "الماس السماوي والذهبي",
            subtitleAr = "هوية Masa Ai الأصلية",
            background = Color(0xFF060E1A),
            surface = Color(0xFF0D1A2B),
            surfaceVariant = Color(0xFF15273E),
            primary = Color(0xFF38D4FF),
            onPrimary = Color(0xFF031724),
            secondary = Color(0xFFE6C884),
            onSecondary = Color(0xFF1F1604),
            userBubbleBg = Color(0xFF132E47),
            textPrimary = Color(0xFFF2F7FC),
            textSecondary = Color(0xFF9CB3C9),
            border = Color(0xFF213A56),
        ),
    ),
    AMETHYST_ROSE(
        MasaPalette(
            id = "AMETHYST_ROSE",
            nameAr = "أرجواني ووردي نيون",
            subtitleAr = "ليلي أنيق عالي التباين",
            background = Color(0xFF0B0817),
            surface = Color(0xFF151029),
            surfaceVariant = Color(0xFF211A3D),
            primary = Color(0xFFA78BFA),
            onPrimary = Color(0xFF150B2E),
            secondary = Color(0xFFF472B6),
            onSecondary = Color(0xFF2A081A),
            userBubbleBg = Color(0xFF251A45),
            textPrimary = Color(0xFFF5F3FF),
            textSecondary = Color(0xFFB5A9D6),
            border = Color(0xFF34295C),
        ),
    ),
    EMERALD_AMBER(
        MasaPalette(
            id = "EMERALD_AMBER",
            nameAr = "زمردي وذهبي دافئ",
            subtitleAr = "هادئ ومريح للعين",
            background = Color(0xFF061310),
            surface = Color(0xFF0D201B),
            surfaceVariant = Color(0xFF143028),
            primary = Color(0xFF34D399),
            onPrimary = Color(0xFF042016),
            secondary = Color(0xFFFBBF24),
            onSecondary = Color(0xFF241802),
            userBubbleBg = Color(0xFF10332A),
            textPrimary = Color(0xFFECFDF5),
            textSecondary = Color(0xFF96BFB1),
            border = Color(0xFF1E4439),
        ),
    ),
    CRIMSON_ICE(
        MasaPalette(
            id = "CRIMSON_ICE",
            nameAr = "ياقوتي وأزرق جليدي",
            subtitleAr = "جريء وعصري",
            background = Color(0xFF12080D),
            surface = Color(0xFF1E1017),
            surfaceVariant = Color(0xFF2D1924),
            primary = Color(0xFFFB7185),
            onPrimary = Color(0xFF2B060E),
            secondary = Color(0xFF7DD3FC),
            onSecondary = Color(0xFF061E2B),
            userBubbleBg = Color(0xFF331724),
            textPrimary = Color(0xFFFFF1F2),
            textSecondary = Color(0xFFCFAAB6),
            border = Color(0xFF472536),
        ),
    ),
    COBALT_SUNSET(
        MasaPalette(
            id = "COBALT_SUNSET",
            nameAr = "كوبالت وبرتقالي غروب",
            subtitleAr = "تباين احترافي للبرمجة",
            background = Color(0xFF080E1A),
            surface = Color(0xFF111B2E),
            surfaceVariant = Color(0xFF1A2945),
            primary = Color(0xFF60A5FA),
            onPrimary = Color(0xFF06162B),
            secondary = Color(0xFFFB923C),
            onSecondary = Color(0xFF291202),
            userBubbleBg = Color(0xFF182C4C),
            textPrimary = Color(0xFFF0F6FF),
            textSecondary = Color(0xFF9BB0CF),
            border = Color(0xFF273D63),
        ),
    ),
    MINT_INDIGO(
        MasaPalette(
            id = "MINT_INDIGO",
            nameAr = "نعناعي ونيلي سماوي",
            subtitleAr = "مظهر مستقبلي ناعم",
            background = Color(0xFF051215),
            surface = Color(0xFF0C1E24),
            surfaceVariant = Color(0xFF142E38),
            primary = Color(0xFF2DD4BF),
            onPrimary = Color(0xFF031F1C),
            secondary = Color(0xFF818CF8),
            onSecondary = Color(0xFF0D1133),
            userBubbleBg = Color(0xFF10303A),
            textPrimary = Color(0xFFECFEFF),
            textSecondary = Color(0xFF93BCC4),
            border = Color(0xFF1E4350),
        ),
    ),
    CYBER_NEON(
        MasaPalette(
            id = "CYBER_NEON",
            nameAr = "سايبربانك أصفر وبنفسجي",
            subtitleAr = "طابع تقني نابض بالحيوية",
            background = Color(0xFF0C0914),
            surface = Color(0xFF171226),
            surfaceVariant = Color(0xFF241D3B),
            primary = Color(0xFFFACC15),
            onPrimary = Color(0xFF241C02),
            secondary = Color(0xFFC084FC),
            onSecondary = Color(0xFF210A38),
            userBubbleBg = Color(0xFF292142),
            textPrimary = Color(0xFFFAF8FF),
            textSecondary = Color(0xFFB7AED1),
            border = Color(0xFF392E5C),
        ),
    ),
    OBSIDIAN_COPPER(
        MasaPalette(
            id = "OBSIDIAN_COPPER",
            nameAr = "أوكسيديان ونحاسي فاخر",
            subtitleAr = "رمادي فحمي مع لمسة نحاسية",
            background = Color(0xFF100E0D),
            surface = Color(0xFF1C1816),
            surfaceVariant = Color(0xFF2B2420),
            primary = Color(0xFFE89A68),
            onPrimary = Color(0xFF261206),
            secondary = Color(0xFF93C5FD),
            onSecondary = Color(0xFF0A1D36),
            userBubbleBg = Color(0xFF30241D),
            textPrimary = Color(0xFFFAF6F2),
            textSecondary = Color(0xFFC4B6AA),
            border = Color(0xFF42362F),
        ),
    ),
    AMOLED_CYAN(
        MasaPalette(
            id = "AMOLED_CYAN",
            nameAr = "AMOLED أسود نقي وسماوي",
            subtitleAr = "أسود #000000 لتوفير البطارية",
            background = Color(0xFF000000),
            surface = Color(0xFF0B0E14),
            surfaceVariant = Color(0xFF141A24),
            primary = Color(0xFF00E5FF),
            onPrimary = Color(0xFF001C21),
            secondary = Color(0xFFFFD54F),
            onSecondary = Color(0xFF241A00),
            userBubbleBg = Color(0xFF0B2230),
            textPrimary = Color(0xFFFFFFFF),
            textSecondary = Color(0xFF9BA8B8),
            border = Color(0xFF1E2A38),
        ),
    ),
    AMOLED_EMERALD(
        MasaPalette(
            id = "AMOLED_EMERALD",
            nameAr = "AMOLED أسود نقي وزمردي",
            subtitleAr = "تباين حاد مع توفير OLED",
            background = Color(0xFF000000),
            surface = Color(0xFF09110E),
            surfaceVariant = Color(0xFF11211B),
            primary = Color(0xFF10B981),
            onPrimary = Color(0xFF021F15),
            secondary = Color(0xFF38BDF8),
            onSecondary = Color(0xFF041C2B),
            userBubbleBg = Color(0xFF0A261E),
            textPrimary = Color(0xFFFFFFFF),
            textSecondary = Color(0xFF94B8AB),
            border = Color(0xFF1A362C),
        ),
    ),
    DAYLIGHT_AZURE(
        MasaPalette(
            id = "DAYLIGHT_AZURE",
            nameAr = "نهاري سماوي وذهبي (فاتح)",
            subtitleAr = "ثيم فاتح واضح للإضاءة القوية",
            isLight = true,
            background = Color(0xFFF3F7FB),
            surface = Color(0xFFFFFFFF),
            surfaceVariant = Color(0xFFE5EEF8),
            primary = Color(0xFF0284C7),
            onPrimary = Color(0xFFFFFFFF),
            secondary = Color(0xFFB45309),
            onSecondary = Color(0xFFFFFFFF),
            userBubbleBg = Color(0xFFDCEEFB),
            textPrimary = Color(0xFF0F172A),
            textSecondary = Color(0xFF475569),
            border = Color(0xFFCBD5E1),
            success = Color(0xFF059669),
            warning = Color(0xFFD97706),
            error = Color(0xFFDC2626),
        ),
    ),
    PAPER_SAGE(
        MasaPalette(
            id = "PAPER_SAGE",
            nameAr = "ورقي دافئ وزيتوني (فاتح)",
            subtitleAr = "مريح جداً للقراءة والبرمجة الطويلة",
            isLight = true,
            background = Color(0xFFF8F5EE),
            surface = Color(0xFFFFFDF9),
            surfaceVariant = Color(0xFFEDE7DA),
            primary = Color(0xFF0F766E),
            onPrimary = Color(0xFFFFFFFF),
            secondary = Color(0xFFC2410C),
            onSecondary = Color(0xFFFFFFFF),
            userBubbleBg = Color(0xFFDFEFEA),
            textPrimary = Color(0xFF1C1917),
            textSecondary = Color(0xFF57534E),
            border = Color(0xFFD6CEC0),
            success = Color(0xFF15803D),
            warning = Color(0xFFB45309),
            error = Color(0xFFB91C1C),
        ),
    );

    companion object {
        fun fromId(id: String?): MasaThemePreset =
            entries.firstOrNull { it.palette.id == id } ?: CYAN_GOLD
    }
}

/**
 * Snapshot-backed dynamic color palette: changing [activePalette] recomposes the entire app
 * instantaneously across dark, pure AMOLED, and light dual-color themes.
 */
object MasaColors {
    var activePalette by mutableStateOf(MasaThemePreset.CYAN_GOLD.palette)

    val Background: Color get() = activePalette.background
    val Surface: Color get() = activePalette.surface
    val SurfaceVariant: Color get() = activePalette.surfaceVariant
    val CyanPrimary: Color get() = activePalette.primary
    val OnPrimary: Color get() = activePalette.onPrimary
    val GoldSecondary: Color get() = activePalette.secondary
    val OnSecondary: Color get() = activePalette.onSecondary
    val UserBubbleBg: Color get() = activePalette.userBubbleBg
    val TextPrimary: Color get() = activePalette.textPrimary
    val TextSecondary: Color get() = activePalette.textSecondary
    val Border: Color get() = activePalette.border
    val Success: Color get() = activePalette.success
    val Warning: Color get() = activePalette.warning
    val Error: Color get() = activePalette.error

    fun dualAccentBrush(): Brush = Brush.horizontalGradient(
        colors = listOf(activePalette.primary, activePalette.secondary),
    )
}

@Composable
fun MasaAiTheme(
    themeId: String = "CYAN_GOLD",
    content: @Composable () -> Unit,
) {
    val preset = MasaThemePreset.fromId(themeId)
    val palette = preset.palette
    if (MasaColors.activePalette.id != palette.id) {
        MasaColors.activePalette = palette
    }

    val colorScheme = if (palette.isLight) {
        lightColorScheme(
            primary = palette.primary,
            onPrimary = palette.onPrimary,
            secondary = palette.secondary,
            onSecondary = palette.onSecondary,
            background = palette.background,
            onBackground = palette.textPrimary,
            surface = palette.surface,
            onSurface = palette.textPrimary,
            surfaceVariant = palette.surfaceVariant,
            onSurfaceVariant = palette.textSecondary,
            outline = palette.border,
            error = palette.error,
            onError = Color.White,
        )
    } else {
        darkColorScheme(
            primary = palette.primary,
            onPrimary = palette.onPrimary,
            secondary = palette.secondary,
            onSecondary = palette.onSecondary,
            background = palette.background,
            onBackground = palette.textPrimary,
            surface = palette.surface,
            onSurface = palette.textPrimary,
            surfaceVariant = palette.surfaceVariant,
            onSurfaceVariant = palette.textSecondary,
            outline = palette.border,
            error = palette.error,
            onError = Color(0xFF2B0606),
        )
    }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        MaterialTheme(
            colorScheme = colorScheme,
            content = content,
        )
    }
}
