package com.example.ui.theme

import androidx.compose.ui.graphics.Color

// Single restrained editorial accent (The Atlantic / Bloomberg / Economist)
// NO gradients, NO rainbow, NO neon, NO per-category colors.
val EditorialAccentLight = Color(0xFFB3261E) // Deep crimson
val EditorialAccentDark = Color(0xFFD85A52)  // Slightly lighter crimson for warm charcoal
val EditorialAccentSoftLight = Color(0xFFF6EBE9)
val EditorialAccentSoftDark = Color(0xFF281B19)

// Light mode — warm broadsheet paper
val LightBackground = Color(0xFFFAF8F4)
val LightSurface = Color(0xFFFAF8F4)
val LightSurfaceMuted = Color(0xFFF3EFE8) // Quiet aside / skeleton fill
val LightTextPrimary = Color(0xFF141414)  // Ink
val LightTextSecondary = Color(0xFF6B675F) // Warm gray
val LightBorder = Color(0xFFE4DFD6)       // 1px hairline rule

// Dark mode — warm charcoal (NOT pure black)
val DarkBackground = Color(0xFF141312)
val DarkSurface = Color(0xFF141312)
val DarkSurfaceMuted = Color(0xFF1D1B19)  // Quiet aside / skeleton fill
val DarkTextPrimary = Color(0xFFF2EFE9)
val DarkTextSecondary = Color(0xFFA19C92)
val DarkBorder = Color(0xFF2B2825)        // 1px hairline rule

// Breaking ticker strip (minimal ink strip)
val TickerBackgroundLight = Color(0xFF141414)
val TickerForegroundLight = Color(0xFFFAF8F4)
val TickerBackgroundDark = Color(0xFF1E1C1A)
val TickerForegroundDark = Color(0xFFF2EFE9)
