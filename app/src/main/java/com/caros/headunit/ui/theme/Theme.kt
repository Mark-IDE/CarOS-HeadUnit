package com.caros.headunit.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** CarOS 车载配色：深色底 + 青色主色，适配夜间驾驶与车机大屏。 */
object CarColors {
    val Background = Color(0xFF080B12)
    val Surface = Color(0xFF111725)
    val SurfaceHigh = Color(0xFF1A2333)
    val SurfaceElevated = Color(0xFF222E42)
    val Outline = Color(0xFF2C3A52)

    val Accent = Color(0xFF00E5FF)
    val AccentDim = Color(0xFF0A7C8C)
    val AccentGlow = Color(0x3300E5FF)

    val Success = Color(0xFF34D399)
    val Warning = Color(0xFFFBBF24)
    val Danger = Color(0xFFF87171)

    val TextPrimary = Color(0xFFEAF2FF)
    val TextSecondary = Color(0xFF8FA3BF)
    val TextTertiary = Color(0xFF5C6E88)
}

private val CarColorScheme = darkColorScheme(
    primary = CarColors.Accent,
    onPrimary = Color(0xFF00141A),
    primaryContainer = CarColors.AccentDim,
    onPrimaryContainer = CarColors.TextPrimary,
    secondary = CarColors.Accent,
    background = CarColors.Background,
    onBackground = CarColors.TextPrimary,
    surface = CarColors.Surface,
    onSurface = CarColors.TextPrimary,
    surfaceVariant = CarColors.SurfaceHigh,
    onSurfaceVariant = CarColors.TextSecondary,
    outline = CarColors.Outline,
    error = CarColors.Danger,
)

private val CarTypography = Typography(
    displayLarge = TextStyle(fontSize = 64.sp, fontWeight = FontWeight.Bold, letterSpacing = (-1).sp),
    displayMedium = TextStyle(fontSize = 44.sp, fontWeight = FontWeight.Bold),
    headlineLarge = TextStyle(fontSize = 32.sp, fontWeight = FontWeight.SemiBold),
    headlineMedium = TextStyle(fontSize = 26.sp, fontWeight = FontWeight.SemiBold),
    titleLarge = TextStyle(fontSize = 21.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.Medium),
    bodyLarge = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.Normal),
    bodyMedium = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Normal),
    labelLarge = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.5.sp),
    labelMedium = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.6.sp),
)

@Composable
fun CarOSTheme(content: @Composable () -> Unit) {
    @Suppress("UNUSED_EXPRESSION")
    isSystemInDarkTheme()
    MaterialTheme(
        colorScheme = CarColorScheme,
        typography = CarTypography,
        content = content,
    )
}
