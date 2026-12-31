package com.masaai.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection

object MasaColors {
    val Background = Color(0xFF07101C)
    val Surface = Color(0xFF0E1B2B)
    val SurfaceVariant = Color(0xFF15263B)
    val CyanPrimary = Color(0xFF38D4FF)
    val GoldSecondary = Color(0xFFE6C884)
    val TextPrimary = Color(0xFFF1F6FC)
    val TextSecondary = Color(0xFF9EB4CA)
    val Border = Color(0xFF223954)
    val Success = Color(0xFF34D399)
    val Warning = Color(0xFFFBBF24)
    val Error = Color(0xFFF87171)
}

private val MasaDarkColorScheme = darkColorScheme(
    primary = MasaColors.CyanPrimary,
    onPrimary = Color(0xFF031724),
    secondary = MasaColors.GoldSecondary,
    onSecondary = Color(0xFF1F1604),
    background = MasaColors.Background,
    onBackground = MasaColors.TextPrimary,
    surface = MasaColors.Surface,
    onSurface = MasaColors.TextPrimary,
    surfaceVariant = MasaColors.SurfaceVariant,
    onSurfaceVariant = MasaColors.TextSecondary,
    outline = MasaColors.Border,
    error = MasaColors.Error,
    onError = Color(0xFF2B0606),
)

@Composable
fun MasaAiTheme(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        MaterialTheme(
            colorScheme = MasaDarkColorScheme,
            content = content,
        )
    }
}
