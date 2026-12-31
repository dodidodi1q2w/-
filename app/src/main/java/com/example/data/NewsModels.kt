package com.example.data

import androidx.annotation.Keep
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Newspaper
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Star
import androidx.compose.ui.graphics.vector.ImageVector
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties

/**
 * Editorial news categories (monochrome + restrained editorial accents).
 */
enum class NewsCategory(
    val id: String,
    val labelHebrew: String,
    val icon: ImageVector,
) {
    ALL("all", "הכול", Icons.Rounded.Newspaper),
    AI("ai", "בינה מלאכותית", Icons.Rounded.Psychology),
    MODELS("models", "מודלים חדשים", Icons.Rounded.AutoAwesome),
    TOOLS("tools", "כלים חדשים", Icons.Rounded.Build),
    HARDWARE("hardware", "מחשבים וחומרה", Icons.Rounded.Memory),
    SECURITY("security", "אבטחה", Icons.Rounded.Security),
    WONDER("wonder", "דברים יפים", Icons.Rounded.Star);

    companion object {
        val selectableInterests: List<NewsCategory> = entries.filter { it != ALL }

        fun fromId(id: String): NewsCategory =
            entries.firstOrNull { it.id == id.lowercase() } ?: AI
    }
}

/**
 * Beginner-friendly technical term explanation written by GitHub Actions Gemini/Groq pipeline.
 */
@Keep
@IgnoreExtraProperties
data class TermExplanation(
    val term: String = "",
    val simple: String = "",
)

/**
 * Client-side display defense that strips any legacy personalized addressing
 * from older articles so every reader gets neutral editorial Hebrew.
 */
object ReaderTextSanitizer {
    private val replacements: List<Pair<Regex, String>> = listOf(
        Regex("(?<![\\u0590-\\u05FF])למה זה שווה לדודי(?![\\u0590-\\u05FF])") to "למה זה חשוב",
        Regex("(?<![\\u0590-\\u05FF])למה זה חשוב לדודי(?![\\u0590-\\u05FF])") to "למה זה חשוב",
        Regex("(?<![\\u0590-\\u05FF])למה זה משנה לדודי(?![\\u0590-\\u05FF])") to "למה זה משנה",
        Regex("(?<![\\u0590-\\u05FF])למה זה רלוונטי לדודי(?![\\u0590-\\u05FF])") to "למה זה חשוב",
        Regex("(?<![\\u0590-\\u05FF])למה זה מעניין את דודי(?![\\u0590-\\u05FF])") to "למה זה מעניין",
        Regex("(?<![\\u0590-\\u05FF])מה זה אומר לדודי(?![\\u0590-\\u05FF])") to "מה זה אומר למשתמשים",
        Regex("(?<![\\u0590-\\u05FF])מה זה אומר עבור דודי(?![\\u0590-\\u05FF])") to "מה זה אומר למשתמשים",
        Regex("(?<![\\u0590-\\u05FF])מה זה נותן לדודי(?![\\u0590-\\u05FF])") to "מה זה נותן למשתמשים",
        Regex("(?<![\\u0590-\\u05FF])מה דודי צריך לדעת(?![\\u0590-\\u05FF])") to "מה חשוב לדעת",
        Regex("(?<![\\u0590-\\u05FF])בשבילך[, ]+דודי(?![\\u0590-\\u05FF])") to "לקוראים",
        Regex("(?<![\\u0590-\\u05FF])עבורך[, ]+דודי(?![\\u0590-\\u05FF])") to "לקוראים",
        Regex("(?<![\\u0590-\\u05FF])(?:שלום|היי)[, ]+דודי(?![\\u0590-\\u05FF])") to "",
        Regex("(?<![\\u0590-\\u05FF])עבור דודי(?![\\u0590-\\u05FF])") to "עבור המשתמשים",
        Regex("(?<![\\u0590-\\u05FF])בשביל דודי(?![\\u0590-\\u05FF])") to "עבור המשתמשים",
        Regex("(?<![\\u0590-\\u05FF])את דודי(?![\\u0590-\\u05FF])") to "את המשתמשים",
        Regex("(?<![\\u0590-\\u05FF])של דודי(?![\\u0590-\\u05FF])") to "של המשתמשים",
        Regex("(?<![\\u0590-\\u05FF])לדודי(?![\\u0590-\\u05FF])") to "למשתמשים",
        Regex("(?<![\\u0590-\\u05FF])בדודי(?![\\u0590-\\u05FF])") to "במשתמשים",
        Regex("(?<![\\u0590-\\u05FF])מדודי(?![\\u0590-\\u05FF])") to "מהמשתמשים",
        Regex("(?<![\\u0590-\\u05FF])ודודי(?![\\u0590-\\u05FF])") to "ומשתמשים",
        Regex("(?<![\\u0590-\\u05FF])דודי(?![\\u0590-\\u05FF])") to "המשתמשים",
        Regex("(?<![A-Za-z])for Dudi(?![A-Za-z])", RegexOption.IGNORE_CASE) to "for readers",
        Regex("(?<![A-Za-z])Dudi(?![A-Za-z])", RegexOption.IGNORE_CASE) to "readers",
    )

    fun clean(raw: String): String {
        if (raw.isBlank()) return raw
        if (!raw.contains("דודי") && !raw.contains("dudi", ignoreCase = true)) return raw
        var out = raw
        for ((regex, target) in replacements) {
            out = out.replace(regex, target)
        }
        return out.replace(Regex("[ \\t]{2,}"), " ").replace(Regex(" +\\n"), "\n").trim()
    }
}

private val YOUTUBE_ID_REGEX = Regex("^[A-Za-z0-9_-]{11}$")

/**
 * Verified news article stored in Firestore `/articles/{articleId}` by the free
 * GitHub Actions RSS server. All fields have defaults for Firestore POJO mapping.
 */
@Keep
@IgnoreExtraProperties
data class NewsArticle(
    @DocumentId val id: String = "",
    val title: String = "",
    val summary: String = "",
    val bodyMarkdown: String = "",
    val category: String = "ai",
    val importance: Int = 5,
    val isNewModel: Boolean = false,
    val isNewTool: Boolean = false,
    val isResearch: Boolean = false,
    val isBeautiful: Boolean = false,
    val opinionSummary: String = "",
    val opinionSentiment: String = "",
    val opinionSources: List<String> = emptyList(),
    val videoId: String = "",
    val videoTitle: String = "",
    val videoChannel: String = "",
    val videoThumbnailUrl: String = "",
    val videoDurationSec: Int = 0,
    val sourceName: String = "",
    val sourceTitle: String = "",
    val storyKey: String = "",
    val sourceUrl: String = "",
    val imageUrl: String = "",
    val imageThumbnailUrl: String = "",
    val imageIdentity: String = "",
    val imageOrigin: String = "",
    val imageKind: String = "",
    val imageCredit: String = "",
    val imageLicense: String = "",
    val imageAlt: String = "",
    val imageCaption: String = "",
    val imageSourceKind: String = "",
    val imageRelevanceScore: Int = 0,
    val imageRelevanceReason: String = "",
    val imageNeedsRepair: Boolean = false,
    val fallbackImageUrl: String = "",
    val fallbackImageThumbnailUrl: String = "",
    val fallbackImageIdentity: String = "",
    val fallbackImageOrigin: String = "",
    val fallbackImageKind: String = "",
    val fallbackImageCredit: String = "",
    val fallbackImageLicense: String = "",
    val fallbackImageAlt: String = "",
    val fallbackImageCaption: String = "",
    val fallbackImageSourceKind: String = "",
    val fallbackImageRelevanceScore: Int = 0,
    val fallbackImageRelevanceReason: String = "",
    val fallbackImageNeedsRepair: Boolean = false,
    val readTimeMinutes: Int = 2,
    val publishedAtMs: Long = 0L,
    val publishedDateLabel: String = "",
    val publishedTimeLabel: String = "",
    val terms: List<TermExplanation> = emptyList(),
    val notified: Boolean = false,
) {
    val categoryEnum: NewsCategory
        get() = NewsCategory.fromId(category)

    val hasValidSourceUrl: Boolean
        get() = sourceUrl.startsWith("https://", ignoreCase = true)

    /** Clean source label for readers: never a raw tracking/RSS URL. */
    val displaySourceName: String
        get() {
            val name = sourceName.trim()
            if (name.isNotBlank() && !name.contains("://") &&
                !name.startsWith("www.", ignoreCase = true)
            ) return name
            val host = try {
                java.net.URI(sourceUrl).host?.removePrefix("www.").orEmpty()
            } catch (_: Exception) {
                ""
            }
            return when {
                host.equals("news.google.com", ignoreCase = true) -> "Google News"
                host.isNotBlank() -> host
                else -> "מקור חיצוני"
            }
        }

    val hasValidImageUrl: Boolean
        get() = imageUrl.startsWith("https://", ignoreCase = true)

    val hasValidYouTubeVideo: Boolean
        get() = YOUTUBE_ID_REGEX.matches(videoId.trim())

    val resolvedVideoThumbnailUrl: String
        get() = videoThumbnailUrl.trim().takeIf { it.startsWith("https://", ignoreCase = true) }
            ?: "https://i.ytimg.com/vi/${videoId.trim()}/hqdefault.jpg"

    val videoWatchUrl: String
        get() = "https://www.youtube.com/watch?v=${videoId.trim()}"

    val videoDurationLabel: String
        get() {
            if (videoDurationSec <= 0) return ""
            val hours = videoDurationSec / 3600
            val mins = (videoDurationSec % 3600) / 60
            val secs = videoDurationSec % 60
            return if (hours > 0) {
                String.format(java.util.Locale.US, "%d:%02d:%02d", hours, mins, secs)
            } else {
                String.format(java.util.Locale.US, "%d:%02d", mins, secs)
            }
        }

    val isBreaking: Boolean
        get() = importance >= 8 || isNewModel || isNewTool

    val isWonder: Boolean
        get() = categoryEnum == NewsCategory.WONDER || isBeautiful

    val hasInnovationPriority: Boolean
        get() = isNewModel || isNewTool || isResearch || importance >= 8

    val headlineBadgeLabel: String
        get() = when {
            isNewModel -> "מודל חדש"
            isNewTool -> "כלי חדש"
            isResearch -> "מחקר"
            importance >= 8 -> "חידוש חשוב"
            categoryEnum == NewsCategory.WONDER -> "דברים יפים"
            else -> ""
        }

    val distinctOpinionSources: List<String>
        get() = opinionSources
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinctBy { it.lowercase() }

    val hasValidConsensusOpinions: Boolean
        get() = opinionSummary.isNotBlank() &&
            distinctOpinionSources.size >= 3 &&
            opinionSentiment.lowercase() in setOf("positive", "negative", "mixed")

    val consensusSentimentHebrew: String
        get() = when (opinionSentiment.lowercase()) {
            "positive" -> "חיובי"
            "negative" -> "שלילי"
            "mixed" -> "חלוק"
            else -> ""
        }

    val simplyExplainedMarkdown: String
        get() {
            if (terms.isEmpty()) return ""
            return terms.joinToString("\n\n") { t ->
                "**${ReaderTextSanitizer.clean(t.term)}**: ${ReaderTextSanitizer.clean(t.simple)}"
            }
        }

    fun sanitizedDisplayCopy(): NewsArticle = copy(
        title = ReaderTextSanitizer.clean(title),
        summary = ReaderTextSanitizer.clean(summary),
        bodyMarkdown = ReaderTextSanitizer.clean(bodyMarkdown),
        opinionSummary = ReaderTextSanitizer.clean(opinionSummary),
        terms = terms.map {
            TermExplanation(
                term = ReaderTextSanitizer.clean(it.term),
                simple = ReaderTextSanitizer.clean(it.simple),
            )
        },
    )

    fun toShareText(): String = buildString {
        appendLine(ReaderTextSanitizer.clean(title))
        appendLine()
        appendLine(ReaderTextSanitizer.clean(summary))
        if (hasValidSourceUrl) {
            appendLine()
            appendLine("מקור ($displaySourceName): $sourceUrl")
        }
        appendLine()
        append("— מתוך AI Pulse")
    }
}
