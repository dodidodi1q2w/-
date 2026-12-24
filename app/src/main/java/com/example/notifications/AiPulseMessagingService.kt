package com.example.notifications

import android.util.Log
import com.example.data.PreferencesManager
import com.example.data.ReaderTextSanitizer
import com.example.ui.components.ImagePrefetchManager
import com.example.ui.components.optimizedImageUrl
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.runBlocking

/**
 * Native Android FCM push handler for topics `news` ("חדשות") and `wonder` ("דברים יפים").
 * Respects per-device topic toggles, manual pause modes (1h / tomorrow 08:00 / off),
 * important-innovations-only filter, Israel quiet hours, Shabbat quiet mode,
 * daily cap slider (1..100, default 15), and article deduplication.
 */
class AiPulseMessagingService : FirebaseMessagingService() {

    override fun onNewToken(token: String) {
        super.onNewToken(token)
        Log.d("AiPulseFCM", "FCM token refreshed")
        val prefs = PreferencesManager(applicationContext)
        runBlocking {
            val settings = prefs.readSnapshotSettings()
            syncFcmTopics(
                newsEnabled = settings.newsTopicEnabled,
                wonderEnabled = settings.wonderTopicEnabled,
            )
        }
    }

    override fun onMessageReceived(remoteMessage: RemoteMessage) {
        super.onMessageReceived(remoteMessage)
        val data = remoteMessage.data
        val title = data["title"] ?: remoteMessage.notification?.title ?: return
        val body = data["body"] ?: remoteMessage.notification?.body ?: ""
        val articleId = data["articleId"]?.takeIf { it.isNotBlank() }
        val topic = data["topic"] ?: FcmTopics.NEWS
        val imageUrl = data["imageUrl"]
            ?: remoteMessage.notification?.imageUrl?.toString().orEmpty()
        val imageThumbnailUrl = data["imageThumbnailUrl"].orEmpty()
        val imageIdentity = data["imageIdentity"].orEmpty()

        // The article just arrived: download its home+reader images to the Coil
        // disk cache right now via WorkManager, even if the notification itself
        // is paused/filtered and even if the user never opens the article yet.
        if (imageUrl.isNotBlank() || imageThumbnailUrl.isNotBlank()) {
            ImagePrefetchManager.enqueueSingle(
                context = applicationContext,
                articleId = articleId.orEmpty(),
                imageIdentity = imageIdentity,
                imageUrl = imageUrl,
                thumbnailUrl = imageThumbnailUrl,
                fallbackImageUrl = data["fallbackImageUrl"].orEmpty(),
                fallbackThumbnailUrl = data["fallbackImageThumbnailUrl"].orEmpty(),
                sourceUrl = data["sourceUrl"].orEmpty(),
            )
        }

        val cleanTitle = ReaderTextSanitizer.clean(title)
        val cleanBody = ReaderTextSanitizer.clean(body)
        val importance = data["importance"]?.toIntOrNull() ?: 5
        val isNewModel = data["isNewModel"]?.equals("true", ignoreCase = true) == true
        val isNewTool = data["isNewTool"]?.equals("true", ignoreCase = true) == true
        val isResearch = data["isResearch"]?.equals("true", ignoreCase = true) == true
        val isBreakingOrMajor = importance >= 8 || isNewModel || isNewTool

        val prefs = PreferencesManager(applicationContext)
        val decision = runBlocking {
            val nowMs = System.currentTimeMillis()
            val settings = prefs.readSnapshotSettings()
            val eval = evaluateNotificationDispatch(
                settings = settings,
                topic = topic,
                articleId = articleId,
                title = cleanTitle,
                isBreakingOrMajor = isBreakingOrMajor,
                isResearch = isResearch,
                nowMs = nowMs,
            )
            if (!eval.shouldDeliver) {
                Log.d("AiPulseFCM", "Skipping push (anti-flood spacing, pause, quiet window, or duplicate)")
                return@runBlocking NotificationDispatchDecision(shouldDeliver = false)
            }
            val recorded = prefs.recordNotificationSent(
                articleId = articleId,
                titleKey = normalizeNotificationTitleKey(cleanTitle),
                nowMs = nowMs,
            )
            if (recorded) eval else NotificationDispatchDecision(shouldDeliver = false)
        }

        if (!decision.shouldDeliver) return

        val bitmap = if (imageUrl.isNotBlank() || imageThumbnailUrl.isNotBlank()) {
            downloadNotificationBitmap(
                imageThumbnailUrl.ifBlank { optimizedImageUrl(imageUrl, 720, 405) }
            )
        } else {
            null
        }
        val channelId = if (topic == FcmTopics.WONDER) {
            NotificationChannels.WONDER
        } else {
            NotificationChannels.BREAKING
        }
        val notifId = (articleId ?: normalizeNotificationTitleKey(cleanTitle)).hashCode()

        showArticleNotification(
            context = applicationContext,
            channelId = channelId,
            notificationId = notifId,
            title = cleanTitle,
            body = cleanBody,
            articleId = articleId,
            imageBitmap = bitmap,
            silentUpdate = decision.silentAlert,
        )
    }
}
