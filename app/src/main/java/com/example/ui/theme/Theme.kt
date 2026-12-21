package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

// Soft, refined editorial curvature across surfaces, cards, pills, and media
val EditorialCorner = RoundedCornerShape(12.dp)
val EditorialImageCorner = RoundedCornerShape(12.dp)
val EditorialPanelCorner = RoundedCornerShape(16.dp)
val EditorialPillCorner = RoundedCornerShape(24.dp)
val EditorialDialogCorner = RoundedCornerShape(20.dp)

val EditorialShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(24.dp),
)

private val DarkColorScheme = darkColorScheme(
    primary = EditorialAccentDark,
    onPrimary = Color(0xFF141312),
    primaryContainer = EditorialAccentSoftDark,
    onPrimaryContainer = Color(0xFFF3B8B4),
    secondary = DarkTextSecondary,
    onSecondary = DarkBackground,
    secondaryContainer = DarkSurfaceMuted,
    onSecondaryContainer = DarkTextPrimary,
    tertiary = DarkTextPrimary,
    onTertiary = DarkBackground,
    background = DarkBackground,
    onBackground = DarkTextPrimary,
    surface = DarkSurface,
    onSurface = DarkTextPrimary,
    surfaceVariant = DarkSurfaceMuted,
    onSurfaceVariant = DarkTextSecondary,
    outline = DarkBorder,
    outlineVariant = DarkBorder,
    error = EditorialAccentDark,
    onError = DarkBackground,
)

private val LightColorScheme = lightColorScheme(
    primary = EditorialAccentLight,
    onPrimary = Color.White,
    primaryContainer = EditorialAccentSoftLight,
    onPrimaryContainer = EditorialAccentLight,
    secondary = LightTextSecondary,
    onSecondary = Color.White,
    secondaryContainer = LightSurfaceMuted,
    onSecondaryContainer = LightTextPrimary,
    tertiary = LightTextPrimary,
    onTertiary = Color.White,
    background = LightBackground,
    onBackground = LightTextPrimary,
    surface = LightSurface,
    onSurface = LightTextPrimary,
    surfaceVariant = LightSurfaceMuted,
    onSurfaceVariant = LightTextSecondary,
    outline = LightBorder,
    outlineVariant = LightBorder,
    error = EditorialAccentLight,
    onError = Color.White,
)

@Composable
fun AiPulseTheme(
    darkTheme: Boolean = false,
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        shapes = EditorialShapes,
        content = content,
    )
}
