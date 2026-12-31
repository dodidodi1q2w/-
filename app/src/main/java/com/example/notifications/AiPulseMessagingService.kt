package com.example.notifications

import android.util.Log
import com.example.data.PreferencesManager
import com.example.data.ReaderTextSanitizer
import com.example.data.textMatchesFollow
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
        // DataStore reads must not block the FCM callback thread.
        Thread {
            val prefs = PreferencesManager(applicationContext)
            runBlocking {
                val settings = prefs.readSnapshotSettings()
                syncFcmTopics(
                    newsEnabled = settings.newsTopicEnabled,
                    wonderEnabled = settings.wonderTopicEnabled,
                )
            }
        }.start()
    }

    override fun onMessageReceived(remoteMessage: RemoteMessage) {
        super.onMessageReceived(remoteMessage)
        // Settings reads + image download can take seconds; doing them on
        // the callback thread risks ANR / the process being killed before
        // the notification is posted. goAsync keeps the service alive
        // while a worker thread handles the message.
        Thread {
            try {
                handleMessage(remoteMessage)
            } catch (e: Exception) {
                Log.w("AiPulseFCM", "Failed handling push", e)
            }
        }.start()
    }

    private fun handleMessage(remoteMessage: RemoteMessage) {
        val data = remoteMessage.data
        val title = data["title"] ?: remoteMessage.notification?.title ?: return
        val body = data["body"] ?: remoteMessage.notification?.body ?: ""
        val articleId = data["articleId"]?.takeIf { it.isNotBlank() }
        val topic = data["topic"] ?: FcmTopics.NEWS
        val imageUrl = data["imageUrl"]
            ?: remoteMessage.notification?.imageUrl?.toString().orEmpty()
        val imageThumbnailUrl = data["imageThumbnailUrl"].orEmpty()
        val imageIdentity = data["imageIdentity"].orEmpty()

        val cleanTitle = ReaderTextSanitizer.clean(title)
        val cleanBody = ReaderTextSanitizer.clean(body)
        val importance = data["importance"]?.toIntOrNull() ?: 5
        val isNewModel = data["isNewModel"]?.equals("true", ignoreCase = true) == true
        val isNewTool = data["isNewTool"]?.equals("true", ignoreCase = true) == true
        val isResearch = data["isResearch"]?.equals("true", ignoreCase = true) == true
        val isBreakingOrMajor = importance >= 8 || isNewModel || isNewTool

        val prefs = PreferencesManager(applicationContext)
        val decision = runBlocking {
            // Never record "sent" (dedupe + daily cap) for a notification
            // Android will not let us post.
            if (!canPostNotifications(applicationContext)) {
                return@runBlocking NotificationDispatchDecision(shouldDeliver = false)
            }
            val nowMs = System.currentTimeMillis()
            val settings = prefs.readSnapshotSettings()
            // "Followed only" filter, checked on-device. The current server
            // payload carries title + body (summary), topic and flags, which
            // is enough for company/keyword matching; category/sourceName/
            // companies are also read if the server adds them later.
            if (settings.followOnlyNotifications) {
                val follows = prefs.readFollowPreferences()
                val matchText = listOf(
                    cleanTitle,
                    cleanBody,
                    data["category"].orEmpty(),
                    data["sourceName"].orEmpty(),
                    data["company"].orEmpty(),
                    data["companies"].orEmpty(),
                ).joinToString("\n")
                if (!follows.hasAny ||
                    !textMatchesFollow(matchText, follows.companies, follows.keywords)
                ) {
                    Log.d("AiPulseFCM", "Skipping push (not in the reader's follow list)")
                    return@runBlocking NotificationDispatchDecision(shouldDeliver = false)
                }
            }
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

        // Only for pushes that will actually be shown: prefetching images
        // for paused/filtered/disabled-topic pushes wastes data and battery.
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
                // Read the real toggle (already on a background thread):
                // Wi-Fi-only must also bind FCM-triggered prefetch.
                wifiOnly = runBlocking { prefs.readPrefetchWifiOnly() },
            )
        }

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
