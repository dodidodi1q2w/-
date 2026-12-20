package com.example.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.example.R

// Frank Ruhl Libre (serif, 700-900) for masthead, headlines, pull quotes, drop caps
val FrankRuhlLibreFontFamily = FontFamily(
    Font(resId = R.font.frank_ruhl_libre, weight = FontWeight.Normal),
    Font(resId = R.font.frank_ruhl_libre, weight = FontWeight.Medium),
    Font(resId = R.font.frank_ruhl_libre, weight = FontWeight.SemiBold),
    Font(resId = R.font.frank_ruhl_libre, weight = FontWeight.Bold),
    Font(resId = R.font.frank_ruhl_libre, weight = FontWeight.ExtraBold),
    Font(resId = R.font.frank_ruhl_libre, weight = FontWeight.Black),
)

// Assistant for comfortable long-form body reading when preferred
val AssistantFontFamily = FontFamily(
    Font(resId = R.font.assistant, weight = FontWeight.Normal),
    Font(resId = R.font.assistant, weight = FontWeight.Medium),
    Font(resId = R.font.assistant, weight = FontWeight.SemiBold),
    Font(resId = R.font.assistant, weight = FontWeight.Bold),
)

// Heebo for crisp UI controls, kickers, buttons, metadata & tabular numerals
val HeeboFontFamily = FontFamily(
    Font(resId = R.font.heebo, weight = FontWeight.Normal),
    Font(resId = R.font.heebo, weight = FontWeight.Medium),
    Font(resId = R.font.heebo, weight = FontWeight.SemiBold),
    Font(resId = R.font.heebo, weight = FontWeight.Bold),
)

val JetBrainsMonoFontFamily = FontFamily(
    Font(resId = R.font.jetbrains_mono, weight = FontWeight.Normal),
    Font(resId = R.font.jetbrains_mono, weight = FontWeight.Medium),
)

val Typography = Typography(
    // Giant display headline (masthead & lead story)
    displaySmall = TextStyle(
        fontFamily = FrankRuhlLibreFontFamily,
        fontWeight = FontWeight.Black,
        fontSize = 35.sp,
        lineHeight = 43.sp,
        letterSpacing = (-0.3).sp,
    ),
    headlineLarge = TextStyle(
        fontFamily = FrankRuhlLibreFontFamily,
        fontWeight = FontWeight.ExtraBold,
        fontSize = 30.sp,
        lineHeight = 38.sp,
        letterSpacing = (-0.2).sp,
    ),
    headlineMedium = TextStyle(
        fontFamily = FrankRuhlLibreFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 25.sp,
        lineHeight = 33.sp,
        letterSpacing = (-0.1).sp,
    ),
    headlineSmall = TextStyle(
        fontFamily = FrankRuhlLibreFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 22.sp,
        lineHeight = 30.sp,
    ),
    titleLarge = TextStyle(
        fontFamily = FrankRuhlLibreFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 21.sp,
        lineHeight = 29.sp,
    ),
    titleMedium = TextStyle(
        fontFamily = FrankRuhlLibreFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 18.5.sp,
        lineHeight = 26.sp,
    ),
    titleSmall = TextStyle(
        fontFamily = HeeboFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 22.sp,
        letterSpacing = 0.1.sp,
    ),
    // Article body: generous serif readability
    bodyLarge = TextStyle(
        fontFamily = FrankRuhlLibreFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 19.sp,
        lineHeight = 34.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = HeeboFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 15.5.sp,
        lineHeight = 24.sp,
    ),
    bodySmall = TextStyle(
        fontFamily = HeeboFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 21.sp,
        fontFeatureSettings = "tnum",
    ),
    labelLarge = TextStyle(
        fontFamily = HeeboFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.5.sp,
        lineHeight = 20.sp,
        fontFeatureSettings = "tnum",
    ),
    labelMedium = TextStyle(
        fontFamily = HeeboFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 13.5.sp,
        lineHeight = 19.sp,
        fontFeatureSettings = "tnum",
    ),
    labelSmall = TextStyle(
        fontFamily = HeeboFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 12.5.sp,
        lineHeight = 18.sp,
        letterSpacing = 0.2.sp,
        fontFeatureSettings = "tnum",
    ),
)

// Dedicated deck/summary style (readable serif subheadline)
val EditorialDeckStyle = TextStyle(
    fontFamily = FrankRuhlLibreFontFamily,
    fontWeight = FontWeight.Normal,
    fontSize = 18.sp,
    lineHeight = 28.sp,
)

// Dedicated numbered-list numeral style ("הנקראים ביותר")
val EditorialRankStyle = TextStyle(
    fontFamily = FrankRuhlLibreFontFamily,
    fontWeight = FontWeight.Bold,
    fontSize = 28.sp,
    lineHeight = 32.sp,
    fontFeatureSettings = "tnum",
)

// Drop cap opening character style
val EditorialDropCapStyle = TextStyle(
    fontFamily = FrankRuhlLibreFontFamily,
    fontWeight = FontWeight.Black,
    fontSize = 52.sp,
    lineHeight = 46.sp,
)
