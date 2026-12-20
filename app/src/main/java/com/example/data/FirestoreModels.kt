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

