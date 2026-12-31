package com.example.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.data.NotificationSettings
import com.google.firebase.Firebase
import com.google.firebase.messaging.messaging
import java.net.HttpURLConnection
import java.net.URL
import java.util.Calendar
import java.util.TimeZone

object NotificationChannels {
    const val BREAKING = "ai_pulse_breaking"
    const val WONDER = "ai_pulse_wonder"
    const val TEST = "ai_pulse_test"
}

object FcmTopics {
    const val NEWS = "news"
    const val WONDER = "wonder"
}

const val EXTRA_TARGET_ARTICLE_ID = "extra_target_article_id"
const val GROUP_KEY_AI_PULSE_NEWS = "ai_pulse_news_group"
const val SUMMARY_NOTIFICATION_ID = 9100
const val CLIENT_STANDARD_PUSH_SPACING_MS = 12L * 60L * 1000L // 12 min between non-urgent alerts
const val CLIENT_URGENT_BURST_SILENT_WINDOW_MS = 90L * 1000L // 90s burst -> stack silently

data class NotificationDispatchDecision(
    val shouldDeliver: Boolean,
    val silentAlert: Boolean = false,
)

fun ensureNotificationChannels(context: Context) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
    val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    val breaking = NotificationChannel(
        NotificationChannels.BREAKING,
        "חדשות ופריצות דרך",
        NotificationManager.IMPORTANCE_HIGH,
    ).apply {
        description = "התראות על חדשות חשובות מעולם ה-AI והטכנולוגיה"
    }

    val wonder = NotificationChannel(
        NotificationChannels.WONDER,
        "דברים יפים",
        NotificationManager.IMPORTANCE_DEFAULT,
    ).apply {
        description = "סיפורים מעוררי השראה, מדע ורובוטיקה מדהימה"
    }

    val test = NotificationChannel(
        NotificationChannels.TEST,
        "התראת ניסיון",
        NotificationManager.IMPORTANCE_HIGH,
    ).apply {
        description = "בדיקה שהתראות פועלות במכשיר שלך"
    }

    manager.createNotificationChannels(listOf(breaking, wonder, test))
}

fun syncFcmTopics(newsEnabled: Boolean, wonderEnabled: Boolean) {
    val messaging = Firebase.messaging
    if (newsEnabled) {
        messaging.subscribeToTopic(FcmTopics.NEWS)
            .addOnSuccessListener { Log.d("AiPulseFCM", "Subscribed to topic: ${FcmTopics.NEWS}") }
            .addOnFailureListener { Log.w("AiPulseFCM", "Failed subscribing to ${FcmTopics.NEWS}", it) }
    } else {
        messaging.unsubscribeFromTopic(FcmTopics.NEWS)
            .addOnFailureListener { Log.w("AiPulseFCM", "Failed unsubscribing from ${FcmTopics.NEWS}", it) }
    }

    if (wonderEnabled) {
        messaging.subscribeToTopic(FcmTopics.WONDER)
            .addOnSuccessListener { Log.d("AiPulseFCM", "Subscribed to topic: ${FcmTopics.WONDER}") }
            .addOnFailureListener { Log.w("AiPulseFCM", "Failed subscribing to ${FcmTopics.WONDER}", it) }
    } else {
        messaging.unsubscribeFromTopic(FcmTopics.WONDER)
            .addOnFailureListener { Log.w("AiPulseFCM", "Failed unsubscribing from ${FcmTopics.WONDER}", it) }
    }
}

fun isQuietWindowActive(settings: NotificationSettings): Boolean {
    val cal = Calendar.getInstance(TimeZone.getTimeZone("Asia/Jerusalem"))
    val dayOfWeek = cal.get(Calendar.DAY_OF_WEEK)
    val mins = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)

    // Shabbat quiet: Friday 16:00 -> Saturday 20:30 (Israel time)
    if (settings.shabbatQuietEnabled) {
        if (dayOfWeek == Calendar.FRIDAY && mins >= 16 * 60) return true
        if (dayOfWeek == Calendar.SATURDAY && mins < 20 * 60 + 30) return true
    }

    if (settings.quietHoursEnabled) {
        val start = settings.quietStartHour * 60 + settings.quietStartMinute
        val end = settings.quietEndHour * 60 + settings.quietEndMinute
        val inQuiet = if (start <= end) {
            mins in start until end
        } else {
            mins >= start || mins < end
        }
        if (inQuiet) return true
    }

    return false
}

fun normalizeNotificationTitleKey(rawTitle: String): String = rawTitle
    .lowercase()
    .replace(Regex("^(?:מבזק|מודל חדש|כלי חדש|יפה לדעת)\\s*[·:\\-–—]\\s*"), "")
    .replace(Regex("\\s+"), " ")
    .trim()
    .take(120)

fun evaluateNotificationDispatch(
    settings: NotificationSettings,
    topic: String,
    articleId: String?,
    title: String,
    isBreakingOrMajor: Boolean,
    isResearch: Boolean,
    nowMs: Long = System.currentTimeMillis(),
): NotificationDispatchDecision {
    if (topic == FcmTopics.WONDER && !settings.wonderTopicEnabled) {
        return NotificationDispatchDecision(shouldDeliver = false)
    }
    if (topic == FcmTopics.NEWS && !settings.newsTopicEnabled) {
        return NotificationDispatchDecision(shouldDeliver = false)
    }
    val isImportantInnovation = isBreakingOrMajor || isResearch
    if (isNotificationSuppressed(settings, isImportantInnovation = isImportantInnovation, nowMs = nowMs)) {
        return NotificationDispatchDecision(shouldDeliver = false)
    }
    if (settings.notificationsSentToday >= settings.dailyLimit) {
        return NotificationDispatchDecision(shouldDeliver = false)
    }
    if (!articleId.isNullOrBlank() && articleId in settings.sentArticleIds) {
        return NotificationDispatchDecision(shouldDeliver = false)
    }
    val titleKey = normalizeNotificationTitleKey(title)
    if (titleKey.length >= 6 && titleKey in settings.sentNotifTitleKeys) {
        return NotificationDispatchDecision(shouldDeliver = false)
    }
    val elapsedSinceLast = if (settings.lastNotifPostedAtMs > 0L) {
        (nowMs - settings.lastNotifPostedAtMs).coerceAtLeast(0L)
    } else Long.MAX_VALUE

    // Avoid flooding: routine pushes spaced at least 12 minutes apart (articles still arrive in app)
    if (!isBreakingOrMajor && elapsedSinceLast < CLIENT_STANDARD_PUSH_SPACING_MS) {
        return NotificationDispatchDecision(shouldDeliver = false)
    }
    // Even if breaking/major, stack silently if another alert just rang in the last 90 seconds
    val silentBurst = elapsedSinceLast < CLIENT_URGENT_BURST_SILENT_WINDOW_MS
    return NotificationDispatchDecision(shouldDeliver = true, silentAlert = silentBurst)
}

fun isNotificationSuppressed(
    settings: NotificationSettings,
    isImportantInnovation: Boolean = true,
    nowMs: Long = System.currentTimeMillis(),
): Boolean {
    if (settings.pauseMode == com.example.data.NotificationPauseMode.OFF) return true
    if ((settings.pauseMode == com.example.data.NotificationPauseMode.ONE_HOUR ||
            settings.pauseMode == com.example.data.NotificationPauseMode.UNTIL_MORNING) &&
        settings.pauseUntilMs > nowMs
    ) {
        return true
    }
    if (settings.importantOnlyNotifications && !isImportantInnovation) {
        return true
    }
    return isQuietWindowActive(settings)
}

/**
 * Returns Pair(isPaused, clearHebrewStatus) showing exact resume time in Israel timezone.
 */
fun describeNotificationStatus(
    settings: NotificationSettings,
    nowMs: Long = System.currentTimeMillis(),
): Pair<Boolean, String> {
    val israelTz = TimeZone.getTimeZone("Asia/Jerusalem")
    val timeFmt = java.text.SimpleDateFormat("HH:mm", java.util.Locale("he", "IL")).apply {
        timeZone = israelTz
    }
    val dateTimeFmt = java.text.SimpleDateFormat("dd/MM בשעה HH:mm", java.util.Locale("he", "IL")).apply {
        timeZone = israelTz
    }

    return when (settings.pauseMode) {
        com.example.data.NotificationPauseMode.OFF ->
            true to "כבוי עד שתפעילו מחדש (הכתבות ממשיכות להתעדכן)"

        com.example.data.NotificationPauseMode.ONE_HOUR -> {
            if (settings.pauseUntilMs > nowMs) {
                true to "מושהה לשעה · יתחדש ב-${timeFmt.format(java.util.Date(settings.pauseUntilMs))}"
            } else {
                false to activeFilterLabel(settings)
            }
        }

        com.example.data.NotificationPauseMode.UNTIL_MORNING -> {
            if (settings.pauseUntilMs > nowMs) {
                true to "מושהה עד מחר בבוקר · יתחדש ב-${dateTimeFmt.format(java.util.Date(settings.pauseUntilMs))}"
            } else {
                false to activeFilterLabel(settings)
            }
        }

        com.example.data.NotificationPauseMode.NONE -> {
            if (isQuietWindowActive(settings)) {
                true to "מושהה זמנית בגלל שעות שקט / שבת"
            } else {
                false to activeFilterLabel(settings)
            }
        }
    }
}

private fun activeFilterLabel(settings: NotificationSettings): String = when {
    !settings.newsTopicEnabled && !settings.wonderTopicEnabled ->
        "כל נושאי ההתראות כבויים כרגע"
    settings.importantOnlyNotifications ->
        "פעיל · חידושים ומודלים חשובים בלבד"
    else ->
        "פעיל · כל העדכונים הנבחרים"
}

fun canPostNotifications(context: Context): Boolean {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) return false
    }
    return NotificationManagerCompat.from(context).areNotificationsEnabled()
}

fun downloadNotificationBitmap(imageUrl: String): Bitmap? {
    if (!imageUrl.startsWith("https://", ignoreCase = true)) return null
    return try {
        val conn = (URL(imageUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 3000
            readTimeout = 3000
            doInput = true
            instanceFollowRedirects = true
        }
        conn.connect()
        if (conn.responseCode !in 200..299) {
            conn.disconnect()
            return null
        }
        // Bounded read + sampled decode: a huge publisher image must not
        // OOM the FCM service or outlive its delivery window.
        val bytes = conn.inputStream.use { input ->
            val buffer = ByteArray(8192)
            val out = java.io.ByteArrayOutputStream()
            var total = 0
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                if (total > 5 * 1024 * 1024) return null
                out.write(buffer, 0, read)
            }
            out.toByteArray()
        }
        conn.disconnect()
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (bounds.outWidth / sample > 1080 || bounds.outHeight / sample > 1080) {
            sample *= 2
        }
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    } catch (_: Exception) {
        null
    }
}

fun showArticleNotification(
    context: Context,
    channelId: String,
    notificationId: Int,
    title: String,
    body: String,
    articleId: String? = null,
    imageBitmap: Bitmap? = null,
    silentUpdate: Boolean = false,
) {
    ensureNotificationChannels(context)
    if (!canPostNotifications(context)) return

    val intent = Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        if (!articleId.isNullOrBlank()) {
            putExtra(EXTRA_TARGET_ARTICLE_ID, articleId)
        }
    }
    val pendingIntent = PendingIntent.getActivity(
        context,
        notificationId,
        intent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    val builder = NotificationCompat.Builder(context, channelId)
        .setSmallIcon(R.drawable.ic_stat_ai_pulse)
        .setContentTitle(title)
        .setContentText(body)
        .setAutoCancel(true)
        .setOnlyAlertOnce(true)
        .setSilent(silentUpdate)
        .setGroup(GROUP_KEY_AI_PULSE_NEWS)
        .setPriority(
            if (channelId == NotificationChannels.BREAKING && !silentUpdate) {
                NotificationCompat.PRIORITY_HIGH
            } else {
                NotificationCompat.PRIORITY_DEFAULT
            }
        )
        .setContentIntent(pendingIntent)

    if (imageBitmap != null) {
        builder.setStyle(
            NotificationCompat.BigPictureStyle()
                .bigPicture(imageBitmap)
                .setBigContentTitle(title)
                .setSummaryText(body)
        )
    } else {
        builder.setStyle(NotificationCompat.BigTextStyle().bigText(body))
    }

    try {
        val compatManager = NotificationManagerCompat.from(context)
        compatManager.notify(notificationId, builder.build())

        // Stack multiple active notifications neatly into one summary group on Android N+
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            val sysManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val childCount = sysManager.activeNotifications.count {
                it.id != SUMMARY_NOTIFICATION_ID && it.notification.group == GROUP_KEY_AI_PULSE_NEWS
            }
            if (childCount >= 2) {
                val summaryIntent = Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                }
                val summaryPending = PendingIntent.getActivity(
                    context,
                    SUMMARY_NOTIFICATION_ID,
                    summaryIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                val summaryNotif = NotificationCompat.Builder(context, NotificationChannels.BREAKING)
                    .setSmallIcon(R.drawable.ic_stat_ai_pulse)
                    .setContentTitle("AI Pulse · עדכונים חדשים")
                    .setContentText(title)
                    .setStyle(NotificationCompat.InboxStyle().setSummaryText("עדכוני טכנולוגיה ו-AI"))
                    .setGroup(GROUP_KEY_AI_PULSE_NEWS)
                    .setGroupSummary(true)
                    .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
                    .setAutoCancel(true)
                    .setContentIntent(summaryPending)
                    .build()
                compatManager.notify(SUMMARY_NOTIFICATION_ID, summaryNotif)
            }
        }
    } catch (e: SecurityException) {
        Log.w("AiPulseNotif", "Notification permission missing", e)
    }
}

/**
 * Triggers a local test notification so Dudi can verify alerts immediately on his tablet.
 */
fun sendTestNotification(context: Context): Boolean {
    if (!canPostNotifications(context)) return false
    showArticleNotification(
        context = context,
        channelId = NotificationChannels.TEST,
        notificationId = 9001,
        title = "מבזק בדיקה — AI Pulse",
        body = "מערכת ההתראות פעילה במכשיר. העדכונים הבאים יישלחו בשורה עובדתית אחת עם מקור.",
        articleId = null,
        imageBitmap = null,
    )
    return true
}
