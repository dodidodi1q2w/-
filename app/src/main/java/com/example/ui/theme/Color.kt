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

// One restrained muted slate accent for small category/section labels only (no rainbow, no red).
@Suppress("UNUSED_PARAMETER")
fun categoryAccentColor(category: NewsCategory, darkTheme: Boolean): Color =
    if (darkTheme) EditorialAccentDark else EditorialAccentLight

// Clean uniform surface — no colorful or tinted card backgrounds.
@Suppress("UNUSED_PARAMETER")
fun categoryTintSurface(category: NewsCategory, darkTheme: Boolean): Color =
    if (darkTheme) DarkSurface else LightSurface
