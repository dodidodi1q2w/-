package com.example.ui.theme

import androidx.compose.ui.graphics.Color
import com.example.data.NewsCategory

// High-contrast newsroom red, paper-white surfaces, and clean black.
val EditorialAccentLight = Color(0xFFC8102E)
val EditorialAccentDark = Color(0xFFFF4B5C)
val EditorialAccentSoftLight = Color(0xFFFFE8EB)
val EditorialAccentSoftDark = Color(0xFF3A151B)

val LightBackground = Color(0xFFFFFFFF)
val LightSurface = Color(0xFFFFFFFF)
val LightSurfaceMuted = Color(0xFFF3F4F6)
val LightTextPrimary = Color(0xFF101114)
val LightTextSecondary = Color(0xFF4D5158)
val LightBorder = Color(0xFFD9DCE1)

val DarkBackground = Color(0xFF08090B)
val DarkSurface = Color(0xFF111316)
val DarkSurfaceMuted = Color(0xFF1B1E22)
val DarkTextPrimary = Color(0xFFF5F6F7)
val DarkTextSecondary = Color(0xFFB4B8BF)
val DarkBorder = Color(0xFF30343A)

val TickerBackgroundLight = Color(0xFFC8102E)
val TickerForegroundLight = Color(0xFFFFFFFF)
val TickerAccentLight = Color(0xFFFFFFFF)
val TickerBackgroundDark = Color(0xFF8F0D22)
val TickerForegroundDark = Color(0xFFFFFFFF)
val TickerAccentDark = Color(0xFFFFC7CE)

// Restrained, mature mineral category colors (zero neon, zero rainbow)
fun categoryAccentColor(category: NewsCategory, darkTheme: Boolean): Color = when (category) {
    NewsCategory.ALL -> if (darkTheme) EditorialAccentDark else EditorialAccentLight
    NewsCategory.AI -> if (darkTheme) Color(0xFFFF4B5C) else Color(0xFFC8102E)
    NewsCategory.MODELS -> if (darkTheme) Color(0xFF9DBBFF) else Color(0xFF334F91)
    NewsCategory.TOOLS -> if (darkTheme) Color(0xFF75D0BE) else Color(0xFF176B5D)
    NewsCategory.HARDWARE -> if (darkTheme) Color(0xFF9FC6E5) else Color(0xFF466985)
    NewsCategory.SECURITY -> if (darkTheme) Color(0xFFE2A8D4) else Color(0xFF713A68)
    NewsCategory.WONDER -> if (darkTheme) Color(0xFF7EC1EA) else Color(0xFF1F5B82)
}

fun categoryTintSurface(category: NewsCategory, darkTheme: Boolean): Color = when (category) {
    NewsCategory.ALL -> if (darkTheme) Color(0xFF32171D) else Color(0xFFFFEAED)
    NewsCategory.AI -> if (darkTheme) Color(0xFF32171D) else Color(0xFFFFEAED)
    NewsCategory.MODELS -> if (darkTheme) Color(0xFF1C263C) else Color(0xFFEAF0FF)
    NewsCategory.TOOLS -> if (darkTheme) Color(0xFF172D29) else Color(0xFFE5F5F1)
    NewsCategory.HARDWARE -> if (darkTheme) Color(0xFF1E2A34) else Color(0xFFEAF1F6)
    NewsCategory.SECURITY -> if (darkTheme) Color(0xFF2C1D2A) else Color(0xFFF7EAF4)
    NewsCategory.WONDER -> if (darkTheme) Color(0xFF1B2933) else Color(0xFFE8F3F9)
}
