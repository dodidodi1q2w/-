package com.example.ui.theme

import androidx.compose.ui.graphics.Color
import com.example.data.NewsCategory

// Primary editorial accent (deep crimson, high-contrast in both light & dark modes)
val EditorialAccentLight = Color(0xFFA62626)
val EditorialAccentDark = Color(0xFFE07E76)
val EditorialAccentSoftLight = Color(0xFFF6EAEA)
val EditorialAccentSoftDark = Color(0xFF352422)

// Light mode — crisp white editorial cards over warm sunlit newsprint paper
val LightBackground = Color(0xFFF4EFE6)     // Warm newsprint canvas
val LightSurface = Color(0xFFFFFFFF)        // Crisp white card/masthead surface
val LightSurfaceMuted = Color(0xFFEBE4D7)   // Distinct warm sand feature band
val LightTextPrimary = Color(0xFF141619)    // High-contrast ink
val LightTextSecondary = Color(0xFF4F4B43)  // Clear warm slate gray
val LightBorder = Color(0xFFD6CEC0)         // Crisp 1dp hairline rule

// Dark mode — restful deep newsroom slate (NOT muddy black) with distinct elevated cards
val DarkBackground = Color(0xFF1F2227)      // Balanced slate-stone base
val DarkSurface = Color(0xFF282C33)         // Elevated card & masthead surface
val DarkSurfaceMuted = Color(0xFF333841)    // Secondary feature band / controls
val DarkTextPrimary = Color(0xFFF6F4EE)     // Crisp warm white ink
val DarkTextSecondary = Color(0xFFC8C4BA)   // Readable warm silver-gray
val DarkBorder = Color(0xFF454B55)          // Visible hairline border

// Editorial briefing banner (rich newsroom navy-slate)
val TickerBackgroundLight = Color(0xFF1D3248)
val TickerForegroundLight = Color(0xFFF8F6F0)
val TickerAccentLight = Color(0xFFF0B475)
val TickerBackgroundDark = Color(0xFF2C4056)
val TickerForegroundDark = Color(0xFFF6F4EE)
val TickerAccentDark = Color(0xFFF2C48D)

// Restrained, mature mineral category colors (zero neon, zero rainbow)
fun categoryAccentColor(category: NewsCategory, darkTheme: Boolean): Color = when (category) {
    NewsCategory.ALL -> if (darkTheme) EditorialAccentDark else EditorialAccentLight
    NewsCategory.AI -> if (darkTheme) Color(0xFFE07E76) else Color(0xFFA62626)       // Editorial crimson
    NewsCategory.MODELS -> if (darkTheme) Color(0xFF8FB4E8) else Color(0xFF2B4E80)   // Indigo slate
    NewsCategory.TOOLS -> if (darkTheme) Color(0xFF70C4B7) else Color(0xFF1E655B)    // Forest teal
    NewsCategory.HARDWARE -> if (darkTheme) Color(0xFFE3AA66) else Color(0xFF8A5416) // Burnished bronze
    NewsCategory.SECURITY -> if (darkTheme) Color(0xFFD1A1C6) else Color(0xFF6C2E5D) // Deep plum
    NewsCategory.WONDER -> if (darkTheme) Color(0xFF7EC1EA) else Color(0xFF1F5B82)   // Petrol blue
}

fun categoryTintSurface(category: NewsCategory, darkTheme: Boolean): Color = when (category) {
    NewsCategory.ALL -> if (darkTheme) Color(0xFF332726) else Color(0xFFF5ECEC)
    NewsCategory.AI -> if (darkTheme) Color(0xFF342524) else Color(0xFFF6EBEB)
    NewsCategory.MODELS -> if (darkTheme) Color(0xFF222B37) else Color(0xFFEDF2F8)
    NewsCategory.TOOLS -> if (darkTheme) Color(0xFF1F2E2C) else Color(0xFFEAF4F2)
    NewsCategory.HARDWARE -> if (darkTheme) Color(0xFF322A21) else Color(0xFFF7F1E7)
    NewsCategory.SECURITY -> if (darkTheme) Color(0xFF2F242D) else Color(0xFFF4ECF2)
    NewsCategory.WONDER -> if (darkTheme) Color(0xFF1F2D37) else Color(0xFFEBF3F8)
}
