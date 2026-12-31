package com.example.data

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties

@Keep
@IgnoreExtraProperties
data class FavoriteItem(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "",
    val content: String = "",
    val section: String = "ai",
    val sources: List<String> = emptyList(),
    val createdAt: Timestamp? = null,
    val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class UserProfile(
    val uid: String = "",
    val displayName: String = "",
    val email: String = "",
    val photoUrl: String = "",
    val firstSeen: Timestamp? = null,
    val lastSeen: Timestamp? = null,
    val deviceModel: String = "",
    val appVersion: String = "",
)

@Keep
@IgnoreExtraProperties
data class ArticleComment(
    @DocumentId val id: String = "",
    val articleId: String = "",
    val authorUid: String = "",
    val authorName: String = "",
    val authorPhotoUrl: String = "",
    val text: String = "",
    val createdAt: Timestamp? = null,
    // visible | hidden; missing in old docs = visible.
    val status: String = "visible",
    val moderatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class ServerHealth(
    val status: String = "ok",
    val lastRunAtMs: Long = 0L,
    val lastRunDateLabel: String = "",
    val lastRunTimeLabel: String = "",
    val totalFeeds: Long = 0L,
    val healthyFeeds: Long = 0L,
    val failedFeeds: Long = 0L,
    val failedFeedNames: List<String> = emptyList(),
    val articlesSaved: Long = 0L,
    val imagesBackfilled: Long = 0L,
    val imageAuditChecked: Long = 0L,
    val imageAuditDuplicates: Long = 0L,
    val imageAuditReplacedSource: Long = 0L,
    val imageAuditReplacedFallback: Long = 0L,
    val imageAuditRemaining: Long = 0L,
    val fieldsRepaired: Long = 0L,
    val duplicatesPrevented: Long = 0L,
    val duplicatesDeleted: Long = 0L,
    val geminiModelUsed: String = "",
    val aiProviderUsed: String = "",
    val groqConfigured: Boolean = false,
    val sentToday: Long = 0L,
    val dailyPushLimit: Long = 300L,
    val lastMaintenanceAtMs: Long = 0L,
    val recentErrors: List<String> = emptyList(),
)

enum class ArticleReportReason(
    val id: String,
    val labelHebrew: String,
) {
    FACTUAL("factual", "עובדה שגויה או לא מעודכנת"),
    TRANSLATION("translation", "תרגום או ניסוח לא מדויק"),
    BROKEN_MEDIA("broken_media", "קישור, תמונה או סרטון שבורים"),
    CATEGORY("category", "סיווג קטגוריה שגוי"),
    OTHER("other", "אחר");

    companion object {
        fun fromId(id: String): ArticleReportReason =
            entries.firstOrNull { it.id == id.lowercase() } ?: OTHER
    }
}

@Keep
@IgnoreExtraProperties
data class ArticleReport(
    @DocumentId val id: String = "",
    val articleId: String = "",
    val articleTitle: String = "",
    val reason: String = "factual",
    val details: String = "",
    val status: String = "open",
    val createdAt: Timestamp? = null,
) {
    val reasonEnum: ArticleReportReason
        get() = ArticleReportReason.fromId(reason)

    val isResolved: Boolean
        get() = status == "resolved"
}

data class AdminSuggestedAction(
    val type: String = "",
    val label: String = "",
    val articleId: String? = null,
    val commentId: String? = null,
)

@Keep
@IgnoreExtraProperties
data class AdminAiRequest(
    @DocumentId val id: String = "",
    val type: String = "question",
    val question: String = "",
    val prompt: String = "",
    val articleId: String = "",
    val articleContext: String = "",
    val chatId: String = "",
    val messageId: String = "",
    val adminEmail: String = "",
    val adminUid: String = "",
    val requestedBy: String = "",
    val status: String = "pending",
    val approved: Boolean = false,
    val actionType: String = "",
    val actionLabel: String = "",
    val commentId: String = "",
    val answer: String = "",
    val response: String = "",
    val provider: String = "",
    val errorMessage: String = "",
    val suggestedActionType: String = "",
    val suggestedActionLabel: String = "",
    val suggestedArticleId: String = "",
    val createdAt: Timestamp? = null,
    val completedAt: Timestamp? = null,
    val completedAtMs: Long = 0L,
) {
    val isWaiting: Boolean
        get() = status == "pending" || status == "processing"

    val suggestedAction: AdminSuggestedAction?
        get() = if (suggestedActionType.isNotBlank() && suggestedActionLabel.isNotBlank()) {
            AdminSuggestedAction(
                type = suggestedActionType,
                label = suggestedActionLabel,
                articleId = suggestedArticleId.takeIf { it.isNotBlank() },
            )
        } else {
            null
        }
}

@Keep
@IgnoreExtraProperties
data class AdminAiChat(
    @DocumentId val id: String = "",
    val adminUid: String = "",
    val title: String = "",
    val lastMessagePreview: String = "",
    /** Article this chat is about, if it was started from an article. */
    val articleId: String = "",
    val articleTitle: String = "",
    /** Saved article context, resent with every question in this chat. */
    val articleContext: String = "",
    val createdAt: Timestamp? = null,
    val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class AdminAiChatMessage(
    @DocumentId val id: String = "",
    val role: String = "user",
    val content: String = "",
    /** pending | done | stopped | error */
    val status: String = "done",
    val errorMessage: String = "",
    val requestId: String = "",
    val createdAt: Timestamp? = null,
    val updatedAt: Timestamp? = null,
)

/** Result of preparing one instant (streaming) admin-AI question in Firestore. */
data class AdminAiStreamPreparation(
    val chatId: String,
    val userMessageId: String,
    val requestId: String,
    /** Chat history including the new user message (last), oldest first. */
    val history: List<AdminAiChatMessage>,
    val articleId: String = "",
    val articleContext: String = "",
)

@Keep
@IgnoreExtraProperties
data class AdminAiMemory(
    @DocumentId val id: String = "",
    val adminUid: String = "",
    val summary: String = "",
    val updatedAt: Timestamp? = null,
    val updatedAtMs: Long = 0L,
)

data class AdminAiSubmission(
    val chatId: String,
    val messageId: String,
    val requestId: String = "",
    /** True when history collections were denied and only the request queue write succeeded. */
    val usedRequestOnlyFallback: Boolean = false,
)

