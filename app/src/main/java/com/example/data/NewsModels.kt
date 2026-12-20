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
 * Editorial news categories (monochrome + single crimson accent styling in UI;
 * NO rainbow colors).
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
 * Beginner-friendly technical term explanation written by GitHub Actions Gemini pipeline.
 */
@Keep
@IgnoreExtraProperties
data class TermExplanation(
    val term: String = "",
    val simple: String = "",
)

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
    val sourceName: String = "",
    val sourceUrl: String = "",
    val imageUrl: String = "",
    val imageCredit: String = "",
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

    val hasValidImageUrl: Boolean
        get() = imageUrl.startsWith("https://", ignoreCase = true)

    val isBreaking: Boolean
        get() = importance >= 8

    val isWonder: Boolean
        get() = categoryEnum == NewsCategory.WONDER

    val simplyExplainedMarkdown: String
        get() {
            if (terms.isEmpty()) return ""
            return terms.joinToString("\n\n") { t ->
                "**${t.term}**: ${t.simple}"
            }
        }

    fun toShareText(): String = buildString {
        appendLine(title)
        appendLine()
        appendLine(summary)
        if (hasValidSourceUrl) {
            appendLine()
            appendLine("מקור ($sourceName): $sourceUrl")
        }
        appendLine()
        append("— מתוך AI Pulse")
    }
}
