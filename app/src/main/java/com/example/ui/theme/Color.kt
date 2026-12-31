package com.example.ui.theme

import androidx.compose.ui.graphics.Color
import com.example.data.NewsCategory

// Clean white minimalist palette inspired by modern public broadcast newsrooms:
// White surfaces, crisp black headlines, thin light dividers, and one restrained slate accent for small labels only.
val EditorialAccentLight = Color(0xFF2B4C65)
val EditorialAccentDark = Color(0xFF9FB8CC)
val EditorialAccentSoftLight = Color(0xFFF3F5F7)
val EditorialAccentSoftDark = Color(0xFF1F2429)

val LightBackground = Color(0xFFFFFFFF)
val LightSurface = Color(0xFFFFFFFF)
val LightSurfaceMuted = Color(0xFFF6F7F8)
val LightTextPrimary = Color(0xFF111316)
val LightTextSecondary = Color(0xFF525866)
val LightBorder = Color(0xFFE3E6EA)

val DarkBackground = Color(0xFF0E1012)
val DarkSurface = Color(0xFF14171A)
val DarkSurfaceMuted = Color(0xFF1D2126)
val DarkTextPrimary = Color(0xFFF3F4F6)
val DarkTextSecondary = Color(0xFFAEB5C0)
val DarkBorder = Color(0xFF2E333A)

val ErrorMutedLight = Color(0xFF5C2B29)
val ErrorMutedDark = Color(0xFFE2B4B1)

// Exact colors from the AI Pulse launcher icon (pulse wave + spark).
val AiPulseIconCyan = Color(0xFF00D4FF)
val AiPulseIconViolet = Color(0xFF8B5CF6)
val AiPulseIconPink = Color(0xFFEC4899)
val AiPulseIconCoral = Color(0xFFFF6B6B)

// Deeper versions of the same icon hues for the colorful home masthead,
// so white title/search controls stay readable on top of the gradient.
val AiPulseMastheadCyan = Color(0xFF0E7490)
val AiPulseMastheadViolet = Color(0xFF6D28D9)
val AiPulseMastheadPink = Color(0xFFBE185D)
val AiPulseMastheadCoral = Color(0xFFC2410C)

/**
 * One consistent, muted color per category — used only for the small kicker
 * label/dot, the selected category underline, the reading-progress bar and
 * image-placeholder gradients. Everything else stays clean white/gray
 * (Kan 11 style); there is no red ticker and no rainbow card background.
 * Light values are deep enough for text on white; dark values are light
 * enough for text on the dark background.
 */
fun categoryAccentColor(category: NewsCategory, darkTheme: Boolean): Color = when (category) {
    NewsCategory.ALL -> if (darkTheme) EditorialAccentDark else EditorialAccentLight
    NewsCategory.AI -> if (darkTheme) Color(0xFFC4B5FD) else Color(0xFF6D28D9)
    NewsCategory.MODELS -> if (darkTheme) Color(0xFF7DD3E8) else Color(0xFF0E7490)
    NewsCategory.TOOLS -> if (darkTheme) Color(0xFF86EFAC) else Color(0xFF15803D)
    NewsCategory.HARDWARE -> if (darkTheme) Color(0xFF93C5FD) else Color(0xFF1D4ED8)
    NewsCategory.SECURITY -> if (darkTheme) Color(0xFFFCD34D) else Color(0xFFB45309)
    NewsCategory.WONDER -> if (darkTheme) Color(0xFFF9A8D4) else Color(0xFFBE185D)
}

// Very light tint of the category color for quiet surfaces (placeholder /
// selected chips); never a saturated card background.
fun categoryTintSurface(category: NewsCategory, darkTheme: Boolean): Color =
    categoryAccentColor(category, darkTheme).copy(alpha = if (darkTheme) 0.16f else 0.08f)
