package com.example.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

private val Context.aiPulseDataStore by preferencesDataStore(name = "ai_pulse_prefs")

const val MIN_DAILY_NOTIFICATION_LIMIT = 1
const val MAX_DAILY_NOTIFICATION_LIMIT = 100
const val DEFAULT_DAILY_NOTIFICATION_LIMIT = 15

enum class ThemeMode(val labelHebrew: String) {
    LIGHT("בהיר"),
    DARK("כהה"),
    AUTO("אוטומטי"),
}

// 4 accessible text-size levels
enum class TextScaleOption(val labelHebrew: String, val scale: Float) {
    COMPACT("קטן", 0.92f),
    NORMAL("רגיל", 1.0f),
    LARGE("גדול", 1.12f),
    XLARGE("גדול מאוד", 1.26f),
}

// Editorial interest topics selectable by the reader
enum class ReaderInterest(val id: String, val labelHebrew: String, val mappedCategories: Set<String>) {
    AI("ai", "בינה מלאכותית", setOf("ai", "models", "tools")),
    COMPUTERS("computers", "מחשבים", setOf("hardware", "tools")),
    SECURITY("security", "אבטחה", setOf("security")),
    CODING("coding", "תכנות", setOf("tools", "models", "ai")),
    HARDWARE("hardware", "חומרה", setOf("hardware")),
}

val ALL_INTEREST_IDS: Set<String> = ReaderInterest.entries.map { it.id }.toSet()

data class ReadingProgressState(
    val lastArticleId: String = "",
    val lastArticleTitle: String = "",
    val scrollFractionById: Map<String, Float> = emptyMap(),
    val readArticleIdsThisWeek: Set<String> = emptySet(),
    val weekKey: String = "",
)

data class NotificationSettings(
    val newsTopicEnabled: Boolean = true,
    val morningDigestEnabled: Boolean = true,
    val wonderTopicEnabled: Boolean = true,
    val dailyLimit: Int = DEFAULT_DAILY_NOTIFICATION_LIMIT,
    val quietHoursEnabled: Boolean = false,
    val quietStartHour: Int = 22,
    val quietStartMinute: Int = 0,
    val quietEndHour: Int = 7,
    val quietEndMinute: Int = 0,
    val shabbatQuietEnabled: Boolean = true,
    val notificationsSentToday: Int = 0,
    val notifCountDateKey: String = "",
    val sentArticleIds: Set<String> = emptySet(),
    val permissionPromptShown: Boolean = false,
)

class PreferencesManager(private val context: Context) {
    private val themeModeKey = stringPreferencesKey("theme_mode")
    private val darkModeLegacyKey = booleanPreferencesKey("dark_mode_enabled")
    private val textScaleKey = stringPreferencesKey("article_text_scale")
    private val newsTopicKey = booleanPreferencesKey("fcm_topic_news_enabled")
    private val morningDigestKey = booleanPreferencesKey("morning_digest_enabled")
    private val wonderTopicKey = booleanPreferencesKey("fcm_topic_wonder_enabled")
    private val dailyLimitKey = intPreferencesKey("daily_notification_limit")
    private val quietHoursEnabledKey = booleanPreferencesKey("quiet_hours_enabled")
    private val quietStartHourKey = intPreferencesKey("quiet_start_hour")
    private val quietStartMinuteKey = intPreferencesKey("quiet_start_minute")
    private val quietEndHourKey = intPreferencesKey("quiet_end_hour")
    private val quietEndMinuteKey = intPreferencesKey("quiet_end_minute")
    private val shabbatQuietKey = booleanPreferencesKey("shabbat_quiet_enabled")
    private val notifSentCountKey = intPreferencesKey("notif_sent_today_count")
    private val notifDateKey = stringPreferencesKey("notif_count_date_key")
    private val sentArticleIdsKey = stringSetPreferencesKey("sent_article_ids")
    private val permissionPromptShownKey = booleanPreferencesKey("notif_permission_prompt_shown")

    // Reader preferences & ethical reading progress
    private val selectedInterestsKey = stringSetPreferencesKey("reader_selected_interests")
    private val onboardingDoneKey = booleanPreferencesKey("reader_onboarding_done")
    private val lastArticleIdKey = stringPreferencesKey("last_read_article_id")
    private val lastArticleTitleKey = stringPreferencesKey("last_read_article_title")
    private val readWeekKey = stringPreferencesKey("read_week_key")
    private val readThisWeekIdsKey = stringSetPreferencesKey("read_this_week_ids")
    private val savedScrollEntriesKey = stringSetPreferencesKey("article_scroll_entries")
    private val lastSeenSyncMsKey = androidx.datastore.preferences.core.longPreferencesKey("last_seen_sync_ms")
    private val lastSeenSyncUidKey = stringPreferencesKey("last_seen_sync_uid")
    private val lastFeedFetchMsKey = androidx.datastore.preferences.core.longPreferencesKey("last_feed_fetch_ms")

    private val israelTz: TimeZone = TimeZone.getTimeZone("Asia/Jerusalem")

    private fun todayKey(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
        timeZone = israelTz
    }.format(Date())

    private fun currentWeekKey(): String {
        val cal = Calendar.getInstance(israelTz)
        return "${cal.get(Calendar.YEAR)}-W${cal.get(Calendar.WEEK_OF_YEAR)}"
    }

    val themeModeFlow: Flow<ThemeMode> = context.aiPulseDataStore.data.map { prefs ->
        val raw = prefs[themeModeKey]
        when (raw) {
            ThemeMode.LIGHT.name -> ThemeMode.LIGHT
            ThemeMode.DARK.name -> ThemeMode.DARK
            ThemeMode.AUTO.name -> ThemeMode.AUTO
            else -> if (prefs[darkModeLegacyKey] == true) ThemeMode.DARK else ThemeMode.AUTO
        }
    }

    val textScaleFlow: Flow<TextScaleOption> = context.aiPulseDataStore.data.map { prefs ->
        val raw = prefs[textScaleKey]
        TextScaleOption.entries.firstOrNull { it.name == raw } ?: TextScaleOption.NORMAL
    }

    val selectedInterestsFlow: Flow<Set<String>> = context.aiPulseDataStore.data.map { prefs ->
        prefs[selectedInterestsKey]?.takeIf { it.isNotEmpty() } ?: ALL_INTEREST_IDS
    }

    val onboardingDoneFlow: Flow<Boolean> = context.aiPulseDataStore.data.map { prefs ->
        prefs[onboardingDoneKey] ?: false
    }

    val readingProgressFlow: Flow<ReadingProgressState> = context.aiPulseDataStore.data.map { prefs ->
        val wk = currentWeekKey()
        val storedWk = prefs[readWeekKey].orEmpty()
        val rawScroll = prefs[savedScrollEntriesKey].orEmpty()
        val map = buildMap {
            rawScroll.forEach { entry ->
                val parts = entry.split(":")
                if (parts.size == 2) {
                    parts[1].toFloatOrNull()?.let { put(parts[0], it.coerceIn(0f, 1f)) }
                }
            }
        }
        ReadingProgressState(
            lastArticleId = prefs[lastArticleIdKey].orEmpty(),
            lastArticleTitle = prefs[lastArticleTitleKey].orEmpty(),
            scrollFractionById = map,
            readArticleIdsThisWeek = if (storedWk == wk) prefs[readThisWeekIdsKey].orEmpty() else emptySet(),
            weekKey = wk,
        )
    }

    val notificationSettingsFlow: Flow<NotificationSettings> = context.aiPulseDataStore.data.map { prefs ->
        val today = todayKey()
        val storedNotifDate = prefs[notifDateKey].orEmpty()
        NotificationSettings(
            newsTopicEnabled = prefs[newsTopicKey] ?: true,
            morningDigestEnabled = prefs[morningDigestKey] ?: true,
            wonderTopicEnabled = prefs[wonderTopicKey] ?: true,
            dailyLimit = (prefs[dailyLimitKey] ?: DEFAULT_DAILY_NOTIFICATION_LIMIT)
                .coerceIn(MIN_DAILY_NOTIFICATION_LIMIT, MAX_DAILY_NOTIFICATION_LIMIT),
            quietHoursEnabled = prefs[quietHoursEnabledKey] ?: false,
            quietStartHour = prefs[quietStartHourKey] ?: 22,
            quietStartMinute = prefs[quietStartMinuteKey] ?: 0,
            quietEndHour = prefs[quietEndHourKey] ?: 7,
            quietEndMinute = prefs[quietEndMinuteKey] ?: 0,
            shabbatQuietEnabled = prefs[shabbatQuietKey] ?: true,
            notificationsSentToday = if (storedNotifDate == today) prefs[notifSentCountKey] ?: 0 else 0,
            notifCountDateKey = today,
            sentArticleIds = prefs[sentArticleIdsKey] ?: emptySet(),
            permissionPromptShown = prefs[permissionPromptShownKey] ?: false,
        )
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.aiPulseDataStore.edit {
            it[themeModeKey] = mode.name
            it[darkModeLegacyKey] = mode == ThemeMode.DARK
        }
    }

    suspend fun setTextScale(option: TextScaleOption) {
        context.aiPulseDataStore.edit { it[textScaleKey] = option.name }
    }

    suspend fun toggleInterest(interestId: String) {
        context.aiPulseDataStore.edit { prefs ->
            val current = (prefs[selectedInterestsKey]?.takeIf { it.isNotEmpty() } ?: ALL_INTEREST_IDS).toMutableSet()
            if (interestId in current && current.size > 1) {
                current.remove(interestId)
            } else {
                current.add(interestId)
            }
            prefs[selectedInterestsKey] = current
        }
    }

    suspend fun completeInterestOnboarding(interests: Set<String>) {
        context.aiPulseDataStore.edit {
            it[selectedInterestsKey] = interests.ifEmpty { ALL_INTEREST_IDS }
            it[onboardingDoneKey] = true
        }
    }

    suspend fun recordArticleOpened(articleId: String, title: String) {
        val wk = currentWeekKey()
        context.aiPulseDataStore.edit { prefs ->
            prefs[lastArticleIdKey] = articleId
            prefs[lastArticleTitleKey] = title.take(120)
            val existing = if (prefs[readWeekKey] == wk) prefs[readThisWeekIdsKey].orEmpty() else emptySet()
            prefs[readWeekKey] = wk
            prefs[readThisWeekIdsKey] = existing + articleId
        }
    }

    suspend fun saveArticleScrollFraction(articleId: String, fraction: Float) {
        val clamped = fraction.coerceIn(0f, 1f)
        context.aiPulseDataStore.edit { prefs ->
            val map = prefs[savedScrollEntriesKey].orEmpty()
                .mapNotNull { entry ->
                    val idx = entry.indexOf(':')
                    if (idx > 0) entry.substring(0, idx) to entry.substring(idx + 1) else null
                }
                .toMap()
                .toMutableMap()
            map[articleId] = String.format(Locale.US, "%.2f", clamped)
            prefs[savedScrollEntriesKey] = map.entries
                .toList()
                .takeLast(50)
                .map { "${it.key}:${it.value}" }
                .toSet()
        }
    }

    suspend fun setNewsTopicEnabled(enabled: Boolean) {
        context.aiPulseDataStore.edit { it[newsTopicKey] = enabled }
    }

    suspend fun setMorningDigestEnabled(enabled: Boolean) {
        context.aiPulseDataStore.edit { it[morningDigestKey] = enabled }
    }

    suspend fun setWonderTopicEnabled(enabled: Boolean) {
        context.aiPulseDataStore.edit { it[wonderTopicKey] = enabled }
    }

    suspend fun setDailyLimit(limit: Int) {
        context.aiPulseDataStore.edit {
            it[dailyLimitKey] = limit.coerceIn(MIN_DAILY_NOTIFICATION_LIMIT, MAX_DAILY_NOTIFICATION_LIMIT)
        }
    }

    suspend fun setQuietHoursEnabled(enabled: Boolean) {
        context.aiPulseDataStore.edit { it[quietHoursEnabledKey] = enabled }
    }

    suspend fun setQuietStartTime(hour: Int, minute: Int) {
        context.aiPulseDataStore.edit {
            it[quietStartHourKey] = hour.coerceIn(0, 23)
            it[quietStartMinuteKey] = minute.coerceIn(0, 59)
        }
    }

    suspend fun setQuietEndTime(hour: Int, minute: Int) {
        context.aiPulseDataStore.edit {
            it[quietEndHourKey] = hour.coerceIn(0, 23)
            it[quietEndMinuteKey] = minute.coerceIn(0, 59)
        }
    }

    suspend fun setShabbatQuietEnabled(enabled: Boolean) {
        context.aiPulseDataStore.edit { it[shabbatQuietKey] = enabled }
    }

    suspend fun markPermissionPromptShown() {
        context.aiPulseDataStore.edit { it[permissionPromptShownKey] = true }
    }

    suspend fun recordNotificationSent(articleId: String? = null): Boolean {
        val today = todayKey()
        var allowed = false
        context.aiPulseDataStore.edit { prefs ->
            val existing = prefs[sentArticleIdsKey] ?: emptySet()
            if (articleId != null && articleId in existing) {
                allowed = false
                return@edit
            }
            val limit = (prefs[dailyLimitKey] ?: DEFAULT_DAILY_NOTIFICATION_LIMIT)
                .coerceIn(MIN_DAILY_NOTIFICATION_LIMIT, MAX_DAILY_NOTIFICATION_LIMIT)
            val count = if (prefs[notifDateKey] == today) prefs[notifSentCountKey] ?: 0 else 0
            if (count >= limit) {
                allowed = false
                return@edit
            }
            prefs[notifDateKey] = today
            prefs[notifSentCountKey] = count + 1
            if (articleId != null) {
                prefs[sentArticleIdsKey] = (existing + articleId).toList().takeLast(300).toSet()
            }
            allowed = true
        }
        return allowed
    }

    suspend fun readSnapshotSettings(): NotificationSettings {
        val prefs = context.aiPulseDataStore.data.first()
        val today = todayKey()
        val storedNotifDate = prefs[notifDateKey].orEmpty()
        return NotificationSettings(
            newsTopicEnabled = prefs[newsTopicKey] ?: true,
            morningDigestEnabled = prefs[morningDigestKey] ?: true,
            wonderTopicEnabled = prefs[wonderTopicKey] ?: true,
            dailyLimit = (prefs[dailyLimitKey] ?: DEFAULT_DAILY_NOTIFICATION_LIMIT)
                .coerceIn(MIN_DAILY_NOTIFICATION_LIMIT, MAX_DAILY_NOTIFICATION_LIMIT),
            quietHoursEnabled = prefs[quietHoursEnabledKey] ?: false,
            quietStartHour = prefs[quietStartHourKey] ?: 22,
            quietStartMinute = prefs[quietStartMinuteKey] ?: 0,
            quietEndHour = prefs[quietEndHourKey] ?: 7,
            quietEndMinute = prefs[quietEndMinuteKey] ?: 0,
            shabbatQuietEnabled = prefs[shabbatQuietKey] ?: true,
            notificationsSentToday = if (storedNotifDate == today) prefs[notifSentCountKey] ?: 0 else 0,
            notifCountDateKey = today,
            sentArticleIds = prefs[sentArticleIdsKey] ?: emptySet(),
            permissionPromptShown = prefs[permissionPromptShownKey] ?: false,
        )
    }

    suspend fun readLastSeenSyncInfo(): Pair<String, Long> {
        val prefs = context.aiPulseDataStore.data.first()
        return (prefs[lastSeenSyncUidKey].orEmpty()) to (prefs[lastSeenSyncMsKey] ?: 0L)
    }

    suspend fun markLastSeenSynced(uid: String, nowMs: Long = System.currentTimeMillis()) {
        context.aiPulseDataStore.edit {
            it[lastSeenSyncUidKey] = uid
            it[lastSeenSyncMsKey] = nowMs
        }
    }

    suspend fun readLastFeedFetchMs(): Long {
        return context.aiPulseDataStore.data.first()[lastFeedFetchMsKey] ?: 0L
    }

    suspend fun markFeedFetched(nowMs: Long = System.currentTimeMillis()) {
        context.aiPulseDataStore.edit { it[lastFeedFetchMsKey] = nowMs }
    }
}
