package com.vega.media.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

// Vega brand palette: indigo primary, warm gold secondary (same as the web client).
val Accent = Color(0xFF4F5BD5)
val AccentSoft = Color(0xFF8D96F5)
val Gold = Color(0xFFE8A33D)
val GoldDeep = Color(0xFFB9801F)
val GoodGreen = Color(0xFF2FA36B)
val WarnOrange = Color(0xFFE8A33D)

private val LightColors = lightColorScheme(
    primary = Accent,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE4E7FF),
    onPrimaryContainer = Color(0xFF1B2270),
    secondary = Color(0xFF8A6A2F),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFFBEED3),
    onSecondaryContainer = Color(0xFF4A3308),
    tertiary = Color(0xFF2E8B72),
    onTertiary = Color.White,
    background = Color(0xFFF5F6FA),
    onBackground = Color(0xFF16181D),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF16181D),
    surfaceVariant = Color(0xFFECEEF4),
    onSurfaceVariant = Color(0xFF5F6470),
    outline = Color(0xFFD3D7E0),
    outlineVariant = Color(0xFFE4E7EE),
    error = Color(0xFFD23B3B),
    onError = Color.White,
    surfaceTint = Accent,
    surfaceContainerLowest = Color(0xFFF5F6FA),
    surfaceContainerLow = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFFFFFFF),
    surfaceContainerHigh = Color(0xFFFFFFFF),
    surfaceContainerHighest = Color(0xFFEDEFF5),
)

private val DarkColors = darkColorScheme(
    primary = AccentSoft,
    onPrimary = Color(0xFF10143F),
    primaryContainer = Color(0xFF2A3180),
    onPrimaryContainer = Color(0xFFDDE1FF),
    secondary = Color(0xFFE8B45A),
    onSecondary = Color(0xFF2E2005),
    secondaryContainer = Color(0xFF3B2E12),
    onSecondaryContainer = Color(0xFFFFE3B0),
    tertiary = Color(0xFF5CC7A5),
    onTertiary = Color(0xFF06281E),
    background = Color(0xFF0F1117),
    onBackground = Color(0xFFECEEF4),
    surface = Color(0xFF171A21),
    onSurface = Color(0xFFECEEF4),
    surfaceVariant = Color(0xFF232833),
    onSurfaceVariant = Color(0xFFA6ACBA),
    outline = Color(0xFF3A4150),
    outlineVariant = Color(0xFF262B35),
    error = Color(0xFFFF6B6B),
    onError = Color(0xFF3A0000),
    surfaceTint = AccentSoft,
    surfaceContainerLowest = Color(0xFF0F1117),
    surfaceContainerLow = Color(0xFF171A21),
    surfaceContainer = Color(0xFF171A21),
    surfaceContainerHigh = Color(0xFF232833),
    surfaceContainerHighest = Color(0xFF2C3240),
)

private val Base = Typography()

private val VegaTypography = Base.copy(
    headlineLarge = Base.headlineLarge.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.8).sp),
    headlineMedium = Base.headlineMedium.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp),
    headlineSmall = Base.headlineSmall.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp),
    titleLarge = Base.titleLarge.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp),
    titleMedium = Base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
    titleSmall = Base.titleSmall.copy(fontWeight = FontWeight.SemiBold),
    bodyLarge = Base.bodyLarge.copy(lineHeight = 23.sp),
    bodyMedium = Base.bodyMedium.copy(lineHeight = 20.sp),
    labelLarge = Base.labelLarge.copy(fontWeight = FontWeight.SemiBold),
    labelMedium = Base.labelMedium.copy(fontWeight = FontWeight.Medium),
)

@Composable
fun VegaTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        typography = VegaTypography,
        content = content,
    )
}

/** Accent colour for each resource library, tuned for the current theme. */
@Composable
fun libColor(lib: String): Color {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    return when (lib) {
        "movies" -> if (dark) Color(0xFF9AA3FF) else Color(0xFF4F5BD5)
        "series" -> if (dark) Color(0xFF7DB6FF) else Color(0xFF2F7BD8)
        "audiobooks" -> if (dark) Color(0xFFF0B45C) else Color(0xFFB9801F)
        else -> MaterialTheme.colorScheme.primary
    }
}

/** Soft background tint matching [libColor]. */
@Composable
fun libSoft(lib: String): Color = libColor(lib).copy(alpha = 0.14f)
