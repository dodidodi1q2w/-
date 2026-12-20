package com.example.ui.components

import androidx.annotation.DrawableRes
import com.example.R
import com.example.data.NewsCategory

data class ResolvedArticleImage(
    val remoteUrl: String?,
    @DrawableRes val fallbackResId: Int,
    val creditLabel: String,
    val isUsingLocalFallback: Boolean,
)

// Known generic server Unsplash fallback photo IDs (replaced client-side with bespoke zero-people editorial tech art)
private val GENERIC_UNSPLASH_IDS = listOf(
    "photo-1677442136019",
    "photo-1620712943543",
    "photo-1551288049",
    "photo-1518770660439",
    "photo-1563986768609",
    "photo-1446776811953",
)

// Patterns that commonly indicate generic stock portraits or author headshots
private val GENERIC_PEOPLE_URL_HINTS = listOf(
    "portrait",
    "headshot",
    "selfie",
    "author",
    "profile-pic",
    "avatar",
    "smiling",
    "stock-photo",
    "shutterstock",
    "istockphoto",
    "gettyimages",
    "people-",
    "person-",
    "woman-",
    "man-working",
    "businesswoman",
    "businessman",
)

// When an article IS genuinely about a person/executive/interview, allow its real editorial photo
private val ARTICLE_ABOUT_PERSON_HINTS = listOf(
    "מנכ״ל",
    "מנכ\"ל",
    "מייסד",
    "ראיון",
    "אלטמן",
    "מאסק",
    "זאקרברג",
    "פייצ׳אי",
    "פייצ'אי",
    "אמודיי",
    "הואנג",
    "גייטס",
    "נדלה",
    "ceo",
    "founder",
    "interview",
    "altman",
    "musk",
    "zuckerberg",
    "pichai",
    "amodei",
    "jensen huang",
    "nadella",
    "gates",
)

@DrawableRes
fun selectTechFallbackDrawable(
    category: NewsCategory,
    title: String,
    summary: String = "",
): Int {
    val text = "$title $summary".lowercase()
    return when {
        listOf("סייבר", "אבטחה", "פישינג", "פריצה", "דליפת", "פרטיות", "הצפנה", "security", "cyber", "hack", "breach", "vulnerability", "malware", "privacy", "encryption")
            .any { it in text } -> R.drawable.img_fallback_security_1797789303372

        listOf("שבב", "מעבד", "חומרה", "כרטיס מסך", "מחשב", "אנבידיה", "אינטל", "אפל", "טלפון", "אייפון", "gpu", "cpu", "chip", "nvidia", "intel", "amd", "apple", "hardware", "silicon", "semiconductor", "data center", "iphone", "smartphone")
            .any { it in text } -> R.drawable.img_fallback_hardware_1797789302154

        listOf("חלל", "נאס״א", "נאס\"א", "מדע", "גלקסיה", "כוכב", "לוויין", "מחקר", "תגלית", "רפואה", "פיזיקה", "space", "nasa", "planet", "galaxy", "science", "discovery", "astronomy", "satellite", "physics", "biology")
            .any { it in text } -> R.drawable.img_fallback_wonder_1797789303629

        listOf("קוד", "תכנות", "פיתוח", "כלי", "אפליקציה", "דפדפן", "ענן", "גיטהאב", "api", "tool", "coding", "developer", "github", "software", "app", "browser", "cloud", "workflow", "open source")
            .any { it in text } -> R.drawable.img_fallback_tools_1797789303673

        else -> when (category) {
            NewsCategory.SECURITY -> R.drawable.img_fallback_security_1797789303372
            NewsCategory.HARDWARE -> R.drawable.img_fallback_hardware_1797789302154
            NewsCategory.WONDER -> R.drawable.img_fallback_wonder_1797789303629
            NewsCategory.TOOLS -> R.drawable.img_fallback_tools_1797789303673
            NewsCategory.AI, NewsCategory.MODELS, NewsCategory.ALL -> R.drawable.img_fallback_ai_1797789303611
        }
    }
}

/**
 * Client-side image resolver (does NOT modify the server image fetcher).
 * - Filters out missing URLs, generic server stock fallbacks, and unrelated people/stock portraits
 *   when the article is not about a person.
 * - Falls back to clean, bespoke, zero-people editorial tech illustrations with proper credit.
 */
fun resolveArticleImage(
    rawUrl: String,
    rawCredit: String,
    category: NewsCategory,
    title: String,
    summary: String = "",
): ResolvedArticleImage {
    val fallbackRes = selectTechFallbackDrawable(category, title, summary)
    val cleanUrl = rawUrl.trim()
    if (!cleanUrl.startsWith("https://", ignoreCase = true)) {
        return ResolvedArticleImage(
            remoteUrl = null,
            fallbackResId = fallbackRes,
            creditLabel = "איור מערכת: AI Pulse",
            isUsingLocalFallback = true,
        )
    }

    val lowerUrl = cleanUrl.lowercase()
    val isGenericServerUnsplash = GENERIC_UNSPLASH_IDS.any { it in lowerUrl }
    if (isGenericServerUnsplash) {
        return ResolvedArticleImage(
            remoteUrl = null,
            fallbackResId = fallbackRes,
            creditLabel = "איור מערכת: AI Pulse",
            isUsingLocalFallback = true,
        )
    }

    val text = "$title $summary".lowercase()
    val isAboutPerson = ARTICLE_ABOUT_PERSON_HINTS.any { it in text }
    val looksLikeGenericPersonPhoto = GENERIC_PEOPLE_URL_HINTS.any { it in lowerUrl }
    if (looksLikeGenericPersonPhoto && !isAboutPerson) {
        return ResolvedArticleImage(
            remoteUrl = null,
            fallbackResId = fallbackRes,
            creditLabel = "איור מערכת: AI Pulse",
            isUsingLocalFallback = true,
        )
    }

    return ResolvedArticleImage(
        remoteUrl = cleanUrl,
        fallbackResId = fallbackRes,
        creditLabel = rawCredit.takeIf { it.isNotBlank() && !it.equals("Unsplash", ignoreCase = true) }
            ?: "צילום: מקור הכתבה",
        isUsingLocalFallback = false,
    )
}
