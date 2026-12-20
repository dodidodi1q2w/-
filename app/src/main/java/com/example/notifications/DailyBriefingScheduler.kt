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
    }

    if (wonderEnabled) {
        messaging.subscribeToTopic(FcmTopics.WONDER)
            .addOnSuccessListener { Log.d("AiPulseFCM", "Subscribed to topic: ${FcmTopics.WONDER}") }
            .addOnFailureListener { Log.w("AiPulseFCM", "Failed subscribing to ${FcmTopics.WONDER}", it) }
    } else {
        messaging.unsubscribeFromTopic(FcmTopics.WONDER)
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
            connectTimeout = 5000
            readTimeout = 5000
            doInput = true
            instanceFollowRedirects = true
        }
        conn.connect()
        if (conn.responseCode !in 200..299) {
            conn.disconnect()
            return null
        }
        val bitmap = conn.inputStream.use { BitmapFactory.decodeStream(it) }
        conn.disconnect()
        bitmap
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
        .setPriority(NotificationCompat.PRIORITY_HIGH)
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
        NotificationManagerCompat.from(context).notify(notificationId, builder.build())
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
