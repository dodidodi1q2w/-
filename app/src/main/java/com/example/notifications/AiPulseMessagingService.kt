package com.example.notifications

import android.util.Log
import com.example.data.PreferencesManager
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.runBlocking

/**
 * Native Android FCM push handler for topics `news` ("חדשות") and `wonder` ("דברים יפים").
 * Respects per-device topic toggles, Israel quiet hours, Shabbat quiet mode,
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

        val prefs = PreferencesManager(applicationContext)
        val shouldShow = runBlocking {
            val settings = prefs.readSnapshotSettings()
            if (topic == FcmTopics.WONDER && !settings.wonderTopicEnabled) {
                Log.d("AiPulseFCM", "Skipping wonder push (disabled by user)")
                return@runBlocking false
            }
            if (topic == FcmTopics.NEWS && !settings.newsTopicEnabled) {
                Log.d("AiPulseFCM", "Skipping news push (disabled by user)")
                return@runBlocking false
            }
            if (isQuietWindowActive(settings)) {
                Log.d("AiPulseFCM", "Skipping push (quiet hours or Shabbat)")
                return@runBlocking false
            }
            prefs.recordNotificationSent(articleId)
        }

        if (!shouldShow) return

        val bitmap = if (imageUrl.isNotBlank()) downloadNotificationBitmap(imageUrl) else null
        val channelId = if (topic == FcmTopics.WONDER) {
            NotificationChannels.WONDER
        } else {
            NotificationChannels.BREAKING
        }
        val notifId = (articleId ?: title).hashCode()

        showArticleNotification(
            context = applicationContext,
            channelId = channelId,
            notificationId = notifId,
            title = title,
            body = body,
            articleId = articleId,
            imageBitmap = bitmap,
        )
    }
}
