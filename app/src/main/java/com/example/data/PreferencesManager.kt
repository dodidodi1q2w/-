package com.example.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import com.google.firebase.Timestamp
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

private val Context.aiPulseDataStore by preferencesDataStore(name = "ai_pulse_prefs")

const val MIN_DAILY_NOTIFICATION_LIMIT = 1
const val MAX_DAILY_NOTIFICATION_LIMIT = 100
const val DEFAULT_DAILY_NOTIFICATION_LIMIT = 15
const val GUEST_FAVORITES_MAX = 50
const val GUEST_FAVORITE_CONTENT_MAX = 12000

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

enum class CardDensity(val labelHebrew: String, val spacingDp: Int) {
    COMPACT("צפוף", 10), NORMAL("רגיל", 20), ROOMY("מרווח", 30),
}
data class ReaderSettings(
    val cardDensity: CardDensity = CardDensity.NORMAL,
    val showImages: Boolean = true,
    val openLastScreen: Boolean = false,
    val lastTabRoute: String = "read",
    val hiddenCategories: Set<String> = emptySet(),
    val blockedWords: List<String> = emptyList(),
    val importantOnlyReading: Boolean = false,
    val prefetchWifiOnly: Boolean = true,
    val dataSaver: Boolean = false,
)
enum class NotificationPauseMode(val labelHebrew: String) {
    NONE("פעיל"),
    ONE_HOUR("עצירה לשעה"),
    UNTIL_MORNING("עד מחר בבוקר"),
    OFF("כבוי עד הפעלה מחדש"),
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
    val readArticleIds: Set<String> = emptySet(),
    val weekKey: String = "",
)

data class NotificationSettings(
    val newsTopicEnabled: Boolean = true,
    val morningDigestEnabled: Boolean = true,
    val wonderTopicEnabled: Boolean = true,
    val importantOnlyNotifications: Boolean = false,
    val pauseMode: NotificationPauseMode = NotificationPauseMode.NONE,
    val pauseUntilMs: Long = 0L,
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
    val sentNotifTitleKeys: Set<String> = emptySet(),
    val lastNotifPostedAtMs: Long = 0L,
    val permissionPromptShown: Boolean = false,
    /** When true, pushes are shown only if title/body match the follow list. */
    val followOnlyNotifications: Boolean = false,
)

/**
 * Device-local newsletter record. The unsubscribe token stays on this device
 * only: it is never shown in the UI and never written to logs. It lets this
 * device manage (unsubscribe / resend / preferences) a subscription that was
 * created here, without an account.
 */
data class LocalNewsletterState(
    val email: String,
    /** pending | subscribed | unsubscribed (last status known on this device) */
    val status: String,
    val unsubscribeToken: String,
    val topics: List<String> = DEFAULT_NEWSLETTER_TOPICS,
    val digestLength: String = DEFAULT_DIGEST_LENGTH,
    val followCompanies: List<String> = emptyList(),
    val followKeywords: List<String> = emptyList(),
)

/** Local values used for the one-time guest -> account merge and cloud sync. */
data class LocalSyncSnapshot(
    val themeMode: ThemeMode,
    val textScale: TextScaleOption,
    val interests: Set<String>,
    val follows: FollowPreferences,
    val readArticleIds: Set<String>,
    val lastArticleId: String,
    val lastArticleTitle: String,
    val preferencesUpdatedAtMs: Long,
    val guestFavorites: List<FavoriteItem>,
    val migratedUids: Set<String>,
)

class PreferencesManager(private val context: Context) {
    private val themeModeKey = stringPreferencesKey("theme_mode")
    private val darkModeLegacyKey = booleanPreferencesKey("dark_mode_enabled")
    private val textScaleKey = stringPreferencesKey("article_text_scale")
    private val newsTopicKey = booleanPreferencesKey("fcm_topic_news_enabled")
    private val morningDigestKey = booleanPreferencesKey("morning_digest_enabled")
    private val wonderTopicKey = booleanPreferencesKey("fcm_topic_wonder_enabled")
    private val importantOnlyKey = booleanPreferencesKey("notif_important_only")
    private val pauseModeKey = stringPreferencesKey("notif_pause_mode")
    private val pauseUntilMsKey = longPreferencesKey("notif_pause_until_ms")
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
    private val sentNotifTitleKeysKey = stringSetPreferencesKey("notif_sent_title_keys")
    private val lastNotifPostedAtMsKey = longPreferencesKey("notif_last_posted_at_ms")
    private val permissionPromptShownKey = booleanPreferencesKey("notif_permission_prompt_shown")

    // Reader preferences & smart search history
    private val selectedInterestsKey = stringSetPreferencesKey("reader_selected_interests")
    private val onboardingDoneKey = booleanPreferencesKey("reader_onboarding_done")
    private val lastArticleIdKey = stringPreferencesKey("last_read_article_id")
    private val lastArticleTitleKey = stringPreferencesKey("last_read_article_title")
    private val readWeekKey = stringPreferencesKey("read_week_key")
    private val readThisWeekIdsKey = stringSetPreferencesKey("read_this_week_ids")
    private val readArticleIdsPersistentKey = stringSetPreferencesKey("read_article_ids_persistent")
    private val lastVisitAtMsKey = longPreferencesKey("reader_last_visit_at_ms")
    private val savedScrollEntriesKey = stringSetPreferencesKey("article_scroll_entries")
    private val recentSearchesJsonKey = stringPreferencesKey("recent_searches_json")
    private val lastSeenSyncMsKey = longPreferencesKey("last_seen_sync_ms")
    private val lastSeenSyncUidKey = stringPreferencesKey("last_seen_sync_uid")
    private val lastFeedFetchMsKey = longPreferencesKey("last_feed_fetch_ms")
    private val guestFavoritesJsonKey = stringPreferencesKey("guest_favorites_json")
    private val followOnlyNotificationsKey = booleanPreferencesKey("notif_follow_only")
    private val followCompaniesKey = stringSetPreferencesKey("follow_companies")
    private val followKeywordsJsonKey = stringPreferencesKey("follow_keywords_json")
    private val newsletterDraftTopicsKey = stringSetPreferencesKey("newsletter_draft_topics")
    private val newsletterDraftDigestKey = stringPreferencesKey("newsletter_draft_digest_length")
    private val localNewsletterEmailKey = stringPreferencesKey("newsletter_local_email")
    private val localNewsletterStatusKey = stringPreferencesKey("newsletter_local_status")
    private val localNewsletterTokenKey = stringPreferencesKey("newsletter_local_unsubscribe_token")
    private val localNewsletterTopicsKey = stringSetPreferencesKey("newsletter_local_topics")
    private val localNewsletterDigestKey = stringPreferencesKey("newsletter_local_digest_length")
    private val localNewsletterCompaniesKey = stringSetPreferencesKey("newsletter_local_follow_companies")
    private val localNewsletterKeywordsJsonKey = stringPreferencesKey("newsletter_local_follow_keywords_json")
    private val preferencesUpdatedAtMsKey = longPreferencesKey("preferences_updated_at_ms")
    private val cardDensityKey = stringPreferencesKey("reader_card_density")
    private val showImagesKey = booleanPreferencesKey("reader_show_images")
    private val openLastScreenKey = booleanPreferencesKey("reader_open_last_screen")
    private val lastTabRouteKey = stringPreferencesKey("reader_last_tab_route")
    private val hiddenCategoriesKey = stringSetPreferencesKey("reader_hidden_categories")
    private val blockedWordsKey = stringPreferencesKey("reader_blocked_words_json")
    private val importantOnlyReadingKey = booleanPreferencesKey("reader_important_only")
    private val prefetchWifiOnlyKey = booleanPreferencesKey("reader_prefetch_wifi_only")
    private val dataSaverKey = booleanPreferencesKey("reader_data_saver")
    private val migratedUidsKey = stringSetPreferencesKey("cloud_migrated_uids")

    private val israelTz: TimeZone = TimeZone.getTimeZone("Asia/Jerusalem")

    private fun todayKey(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
        timeZone = israelTz
    }.format(Date())

    private fun currentWeekKey(): String {
        val cal = Calendar.getInstance(israelTz)
        return "${cal.get(Calendar.YEAR)}-W${cal.get(Calendar.WEEK_OF_YEAR)}"
    }

    val themeModeFlow: Flow<ThemeMode> = context.aiPulseDataStore.data.map { prefs ->
        when (prefs[themeModeKey]) {
            ThemeMode.LIGHT.name -> ThemeMode.LIGHT
            ThemeMode.DARK.name -> ThemeMode.DARK
            ThemeMode.AUTO.name -> ThemeMode.AUTO
            else -> if (prefs[darkModeLegacyKey] == true) ThemeMode.DARK else ThemeMode.LIGHT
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

    val recentSearchesFlow: Flow<List<String>> = context.aiPulseDataStore.data.map { prefs ->
        parseRecentSearches(prefs[recentSearchesJsonKey].orEmpty())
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
        val weekRead = if (storedWk == wk) prefs[readThisWeekIdsKey].orEmpty() else emptySet()
        val persistentRead = prefs[readArticleIdsPersistentKey].orEmpty() + weekRead
        ReadingProgressState(
            lastArticleId = prefs[lastArticleIdKey].orEmpty(),
            lastArticleTitle = prefs[lastArticleTitleKey].orEmpty(),
            scrollFractionById = map,
            readArticleIdsThisWeek = weekRead,
            readArticleIds = persistentRead,
            weekKey = wk,
        )
    }

    private fun parseNotificationSettings(prefs: androidx.datastore.preferences.core.Preferences): NotificationSettings {
        val today = todayKey()
        val storedNotifDate = prefs[notifDateKey].orEmpty()
        val rawMode = prefs[pauseModeKey]
        var pauseMode = NotificationPauseMode.entries.firstOrNull { it.name == rawMode }
            ?: NotificationPauseMode.NONE
        var pauseUntil = prefs[pauseUntilMsKey] ?: 0L
        if ((pauseMode == NotificationPauseMode.ONE_HOUR || pauseMode == NotificationPauseMode.UNTIL_MORNING) &&
            pauseUntil > 0L && System.currentTimeMillis() >= pauseUntil
        ) {
            pauseMode = NotificationPauseMode.NONE
            pauseUntil = 0L
        }
        return NotificationSettings(
            newsTopicEnabled = prefs[newsTopicKey] ?: true,
            morningDigestEnabled = prefs[morningDigestKey] ?: true,
            wonderTopicEnabled = prefs[wonderTopicKey] ?: true,
            importantOnlyNotifications = prefs[importantOnlyKey] ?: false,
            pauseMode = pauseMode,
            pauseUntilMs = pauseUntil,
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
            sentNotifTitleKeys = prefs[sentNotifTitleKeysKey] ?: emptySet(),
            lastNotifPostedAtMs = prefs[lastNotifPostedAtMsKey] ?: 0L,
            permissionPromptShown = prefs[permissionPromptShownKey] ?: false,
            followOnlyNotifications = prefs[followOnlyNotificationsKey] ?: false,
        )
    }

    val readerSettingsFlow: Flow<ReaderSettings> = context.aiPulseDataStore.data.map { prefs ->
        ReaderSettings(
            cardDensity = CardDensity.entries.firstOrNull { it.name == prefs[cardDensityKey] } ?: CardDensity.NORMAL,
            showImages = prefs[showImagesKey] ?: true,
            openLastScreen = prefs[openLastScreenKey] ?: false,
            lastTabRoute = prefs[lastTabRouteKey] ?: "read",
            hiddenCategories = prefs[hiddenCategoriesKey].orEmpty(),
            blockedWords = parseStringListJson(prefs[blockedWordsKey].orEmpty()),
            importantOnlyReading = prefs[importantOnlyReadingKey] ?: false,
            prefetchWifiOnly = prefs[prefetchWifiOnlyKey] ?: true,
            dataSaver = prefs[dataSaverKey] ?: false,
        )
    }
    suspend fun setCardDensity(v: CardDensity) { context.aiPulseDataStore.edit { it[cardDensityKey]=v.name } }
    suspend fun setShowImages(v: Boolean) { context.aiPulseDataStore.edit { it[showImagesKey]=v } }
    suspend fun setOpenLastScreen(v: Boolean) { context.aiPulseDataStore.edit { it[openLastScreenKey]=v } }
    suspend fun setLastTabRoute(v: String) { context.aiPulseDataStore.edit { it[lastTabRouteKey]=v } }
    suspend fun toggleHiddenCategory(id: String) { context.aiPulseDataStore.edit { val c=it[hiddenCategoriesKey].orEmpty().toMutableSet(); if(id in c) c.remove(id) else c.add(id); it[hiddenCategoriesKey]=c } }
    suspend fun setBlockedWords(words: List<String>) { context.aiPulseDataStore.edit { it[blockedWordsKey]=stringListToJson(words.map{it.trim()}.filter{it.length>=2}.distinct().take(30)) } }
    suspend fun setImportantOnlyReading(v: Boolean) { context.aiPulseDataStore.edit { it[importantOnlyReadingKey]=v } }
    suspend fun setPrefetchWifiOnly(v: Boolean) { context.aiPulseDataStore.edit { it[prefetchWifiOnlyKey]=v } }
    suspend fun readPrefetchWifiOnly(): Boolean =
        context.aiPulseDataStore.data.first()[prefetchWifiOnlyKey] ?: true
    suspend fun setDataSaver(v: Boolean) { context.aiPulseDataStore.edit { it[dataSaverKey]=v; if(v) it[showImagesKey]=false } }
    suspend fun resetReaderPreferences() { context.aiPulseDataStore.edit { prefs ->
        listOf(cardDensityKey,showImagesKey,openLastScreenKey,hiddenCategoriesKey,blockedWordsKey,importantOnlyReadingKey,prefetchWifiOnlyKey,dataSaverKey).forEach{prefs.remove(it)}
        prefs[themeModeKey]=ThemeMode.LIGHT.name; prefs[textScaleKey]=TextScaleOption.NORMAL.name; prefs[selectedInterestsKey]=ALL_INTEREST_IDS
    } }
    val notificationSettingsFlow: Flow<NotificationSettings> = context.aiPulseDataStore.data.map { prefs ->
        parseNotificationSettings(prefs)
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.aiPulseDataStore.edit {
            it[themeModeKey] = mode.name
            it[darkModeLegacyKey] = mode == ThemeMode.DARK
            it[preferencesUpdatedAtMsKey] = System.currentTimeMillis()
        }
    }

    suspend fun setTextScale(option: TextScaleOption) {
        context.aiPulseDataStore.edit {
            it[textScaleKey] = option.name
            it[preferencesUpdatedAtMsKey] = System.currentTimeMillis()
        }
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
            prefs[preferencesUpdatedAtMsKey] = System.currentTimeMillis()
        }
    }

    suspend fun completeInterestOnboarding(interests: Set<String>) {
        context.aiPulseDataStore.edit {
            it[selectedInterestsKey] = interests.ifEmpty { ALL_INTEREST_IDS }
            it[onboardingDoneKey] = true
            it[preferencesUpdatedAtMsKey] = System.currentTimeMillis()
        }
    }

    suspend fun addRecentSearch(rawQuery: String) {
        val clean = rawQuery.trim()
        if (clean.length < 2) return
        context.aiPulseDataStore.edit { prefs ->
            val current = parseRecentSearches(prefs[recentSearchesJsonKey].orEmpty())
                .filterNot { it.equals(clean, ignoreCase = true) }
            val updated = (listOf(clean) + current).take(8)
            val arr = JSONArray()
            updated.forEach { arr.put(it) }
            prefs[recentSearchesJsonKey] = arr.toString()
        }
    }

    suspend fun clearRecentSearches() {
        context.aiPulseDataStore.edit { it.remove(recentSearchesJsonKey) }
    }

    private fun parseRecentSearches(raw: String): List<String> {
        if (raw.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val v = arr.optString(i).trim()
                    if (v.isNotEmpty()) add(v)
                }
            }
        } catch (_: Exception) {
            emptyList()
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
            val persistent = prefs[readArticleIdsPersistentKey].orEmpty() + existing + articleId
            prefs[readArticleIdsPersistentKey] = persistent.toList().takeLast(500).toSet()
        }
    }

    suspend fun readAndRotateLastVisitMs(nowMs: Long = System.currentTimeMillis()): Long {
        var previousVisit = 0L
        context.aiPulseDataStore.edit { prefs ->
            previousVisit = prefs[lastVisitAtMsKey] ?: 0L
            prefs[lastVisitAtMsKey] = nowMs
        }
        return previousVisit
    }

    suspend fun updateLastVisitAtMs(nowMs: Long = System.currentTimeMillis()) {
        context.aiPulseDataStore.edit { prefs ->
            prefs[lastVisitAtMsKey] = nowMs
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

    suspend fun setImportantOnlyNotifications(enabled: Boolean) {
        context.aiPulseDataStore.edit { it[importantOnlyKey] = enabled }
    }

    suspend fun pauseNotificationsForOneHour(nowMs: Long = System.currentTimeMillis()): Long {
        val untilMs = nowMs + 60L * 60L * 1000L
        context.aiPulseDataStore.edit {
            it[pauseModeKey] = NotificationPauseMode.ONE_HOUR.name
            it[pauseUntilMsKey] = untilMs
        }
        return untilMs
    }

    suspend fun pauseNotificationsUntilTomorrowMorning(nowMs: Long = System.currentTimeMillis()): Long {
        val cal = Calendar.getInstance(israelTz).apply {
            timeInMillis = nowMs
            add(Calendar.DAY_OF_YEAR, 1)
            set(Calendar.HOUR_OF_DAY, 8)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val untilMs = cal.timeInMillis
        context.aiPulseDataStore.edit {
            it[pauseModeKey] = NotificationPauseMode.UNTIL_MORNING.name
            it[pauseUntilMsKey] = untilMs
        }
        return untilMs
    }

    suspend fun turnOffNotificationsUntilReenabled() {
        context.aiPulseDataStore.edit {
            it[pauseModeKey] = NotificationPauseMode.OFF.name
            it[pauseUntilMsKey] = 0L
        }
    }

    suspend fun resumeAllNotifications() {
        context.aiPulseDataStore.edit {
            it[pauseModeKey] = NotificationPauseMode.NONE.name
            it[pauseUntilMsKey] = 0L
        }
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

    suspend fun recordNotificationSent(
        articleId: String? = null,
        titleKey: String? = null,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        val today = todayKey()
        var allowed = false
        context.aiPulseDataStore.edit { prefs ->
            val existing = prefs[sentArticleIdsKey] ?: emptySet()
            if (articleId != null && articleId in existing) {
                allowed = false
                return@edit
            }
            val existingTitles = prefs[sentNotifTitleKeysKey] ?: emptySet()
            val normTitle = titleKey?.trim()?.lowercase()?.takeIf { it.length >= 6 }
            if (normTitle != null && normTitle in existingTitles) {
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
            prefs[lastNotifPostedAtMsKey] = nowMs
            if (articleId != null) {
                prefs[sentArticleIdsKey] = (existing + articleId).toList().takeLast(300).toSet()
            }
            if (normTitle != null) {
                prefs[sentNotifTitleKeysKey] = (existingTitles + normTitle).toList().takeLast(120).toSet()
            }
            allowed = true
        }
        return allowed
    }

    // ---- Guest favorites: device-only, never synced to Firestore ----
    // Signed-in users keep using users/{uid}/favorites exactly as before;
    // this local list is only shown while no account is connected.

    val guestFavoritesFlow: Flow<List<FavoriteItem>> = context.aiPulseDataStore.data.map { prefs ->
        parseGuestFavorites(prefs[guestFavoritesJsonKey].orEmpty())
    }

    private fun parseGuestFavorites(raw: String): List<FavoriteItem> {
        if (raw.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val title = obj.optString("title").trim()
                    if (title.isEmpty()) continue
                    val sourcesArr = obj.optJSONArray("sources")
                    val sources = buildList {
                        if (sourcesArr != null) {
                            for (j in 0 until sourcesArr.length()) {
                                sourcesArr.optString(j).trim()
                                    .takeIf { it.startsWith("https://", ignoreCase = true) }
                                    ?.let { add(it) }
                            }
                        }
                    }
                    val createdMs = obj.optLong("createdAtMs", 0L)
                    add(
                        FavoriteItem(
                            id = obj.optString("id").ifBlank { "guest_${title.hashCode()}" },
                            userId = "",
                            title = title,
                            content = obj.optString("content"),
                            section = obj.optString("section").ifBlank { "ai" },
                            sources = sources,
                            createdAt = if (createdMs > 0L) Timestamp(java.util.Date(createdMs)) else null,
                            updatedAt = if (createdMs > 0L) Timestamp(java.util.Date(createdMs)) else null,
                        )
                    )
                }
            }.sortedByDescending { it.createdAt?.toDate()?.time ?: 0L }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun serializeGuestFavorites(items: List<FavoriteItem>): String {
        val arr = JSONArray()
        items.take(GUEST_FAVORITES_MAX).forEach { item ->
            val sources = JSONArray()
            item.sources.forEach { sources.put(it) }
            arr.put(
                JSONObject()
                    .put("id", item.id)
                    .put("title", item.title)
                    .put("content", item.content.take(GUEST_FAVORITE_CONTENT_MAX))
                    .put("section", item.section)
                    .put("sources", sources)
                    .put("createdAtMs", item.createdAt?.toDate()?.time ?: System.currentTimeMillis())
            )
        }
        return arr.toString()
    }

    suspend fun addGuestFavorite(item: FavoriteItem) {
        context.aiPulseDataStore.edit { prefs ->
            val current = parseGuestFavorites(prefs[guestFavoritesJsonKey].orEmpty())
                .filterNot { it.title == item.title || it.id == item.id }
            prefs[guestFavoritesJsonKey] = serializeGuestFavorites(listOf(item) + current)
        }
    }

    suspend fun removeGuestFavorite(favoriteId: String) {
        context.aiPulseDataStore.edit { prefs ->
            val current = parseGuestFavorites(prefs[guestFavoritesJsonKey].orEmpty())
                .filterNot { it.id == favoriteId }
            prefs[guestFavoritesJsonKey] = serializeGuestFavorites(current)
        }
    }


    // ---- Followed companies / keywords (guest: device only; signed-in: synced) ----

    private fun parseStringListJson(raw: String): List<String> {
        if (raw.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    arr.optString(i).trim().takeIf { it.isNotEmpty() }?.let { add(it) }
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun stringListToJson(items: List<String>): String {
        val arr = JSONArray()
        items.forEach { arr.put(it) }
        return arr.toString()
    }

    private fun parseFollowPreferences(
        prefs: androidx.datastore.preferences.core.Preferences,
    ): FollowPreferences = FollowPreferences(
        companies = sanitizeFollowCompanies(prefs[followCompaniesKey].orEmpty()).toSet(),
        keywords = sanitizeFollowKeywords(parseStringListJson(prefs[followKeywordsJsonKey].orEmpty())),
    )

    val followPreferencesFlow: Flow<FollowPreferences> = context.aiPulseDataStore.data.map { prefs ->
        parseFollowPreferences(prefs)
    }

    suspend fun readFollowPreferences(): FollowPreferences =
        parseFollowPreferences(context.aiPulseDataStore.data.first())

    suspend fun setFollowPreferences(follows: FollowPreferences) {
        val clean = follows.sanitized()
        context.aiPulseDataStore.edit { prefs ->
            prefs[followCompaniesKey] = clean.companies
            prefs[followKeywordsJsonKey] = stringListToJson(clean.keywords)
            prefs[preferencesUpdatedAtMsKey] = System.currentTimeMillis()
        }
    }

    suspend fun setFollowOnlyNotifications(enabled: Boolean) {
        context.aiPulseDataStore.edit { it[followOnlyNotificationsKey] = enabled }
    }

    // ---- Newsletter draft choices (topics/digest chosen before subscribing) ----

    val newsletterDraftTopicsFlow: Flow<List<String>> = context.aiPulseDataStore.data.map { prefs ->
        sanitizeNewsletterTopics(prefs[newsletterDraftTopicsKey].orEmpty())
    }

    val newsletterDraftDigestFlow: Flow<String> = context.aiPulseDataStore.data.map { prefs ->
        sanitizeDigestLength(prefs[newsletterDraftDigestKey])
    }

    suspend fun setNewsletterDraft(topics: Collection<String>, digestLength: String) {
        context.aiPulseDataStore.edit { prefs ->
            prefs[newsletterDraftTopicsKey] = sanitizeNewsletterTopics(topics).toSet()
            prefs[newsletterDraftDigestKey] = sanitizeDigestLength(digestLength)
        }
    }

    // ---- Device-local newsletter record (email + token + last known status) ----

    private fun parseLocalNewsletter(
        prefs: androidx.datastore.preferences.core.Preferences,
    ): LocalNewsletterState? {
        val email = prefs[localNewsletterEmailKey]?.trim()?.lowercase().orEmpty()
        if (email.isEmpty()) return null
        val status = prefs[localNewsletterStatusKey]
            ?.takeIf { it in setOf("pending", "subscribed", "unsubscribed") }
            ?: return null
        return LocalNewsletterState(
            email = email,
            status = status,
            unsubscribeToken = prefs[localNewsletterTokenKey].orEmpty(),
            topics = sanitizeNewsletterTopics(prefs[localNewsletterTopicsKey].orEmpty()),
            digestLength = sanitizeDigestLength(prefs[localNewsletterDigestKey]),
            followCompanies = sanitizeFollowCompanies(prefs[localNewsletterCompaniesKey].orEmpty()),
            followKeywords = sanitizeFollowKeywords(
                parseStringListJson(prefs[localNewsletterKeywordsJsonKey].orEmpty())
            ),
        )
    }

    val localNewsletterFlow: Flow<LocalNewsletterState?> =
        context.aiPulseDataStore.data.map { prefs -> parseLocalNewsletter(prefs) }

    suspend fun readLocalNewsletter(): LocalNewsletterState? =
        parseLocalNewsletter(context.aiPulseDataStore.data.first())

    suspend fun saveLocalNewsletter(state: LocalNewsletterState) {
        context.aiPulseDataStore.edit { prefs ->
            prefs[localNewsletterEmailKey] = state.email.trim().lowercase()
            prefs[localNewsletterStatusKey] = state.status
            // A blank token must never erase a stored one for the same email.
            if (state.unsubscribeToken.isNotBlank()) {
                prefs[localNewsletterTokenKey] = state.unsubscribeToken
            }
            prefs[localNewsletterTopicsKey] = sanitizeNewsletterTopics(state.topics).toSet()
            prefs[localNewsletterDigestKey] = sanitizeDigestLength(state.digestLength)
            prefs[localNewsletterCompaniesKey] =
                sanitizeFollowCompanies(state.followCompanies).toSet()
            prefs[localNewsletterKeywordsJsonKey] =
                stringListToJson(sanitizeFollowKeywords(state.followKeywords))
            prefs[newsletterDraftTopicsKey] = sanitizeNewsletterTopics(state.topics).toSet()
            prefs[newsletterDraftDigestKey] = sanitizeDigestLength(state.digestLength)
        }
    }

    // ---- Cloud sync snapshot / applying cloud values locally ----

    suspend fun readLocalSyncSnapshot(): LocalSyncSnapshot {
        val prefs = context.aiPulseDataStore.data.first()
        val theme = when (prefs[themeModeKey]) {
            ThemeMode.LIGHT.name -> ThemeMode.LIGHT
            ThemeMode.DARK.name -> ThemeMode.DARK
            ThemeMode.AUTO.name -> ThemeMode.AUTO
            else -> if (prefs[darkModeLegacyKey] == true) ThemeMode.DARK else ThemeMode.LIGHT
        }
        val textScale = TextScaleOption.entries
            .firstOrNull { it.name == prefs[textScaleKey] } ?: TextScaleOption.NORMAL
        val weekRead = if (prefs[readWeekKey] == currentWeekKey()) {
            prefs[readThisWeekIdsKey].orEmpty()
        } else {
            emptySet()
        }
        return LocalSyncSnapshot(
            themeMode = theme,
            textScale = textScale,
            interests = prefs[selectedInterestsKey]?.takeIf { it.isNotEmpty() }
                ?: ALL_INTEREST_IDS,
            follows = parseFollowPreferences(prefs),
            readArticleIds = prefs[readArticleIdsPersistentKey].orEmpty() + weekRead,
            lastArticleId = prefs[lastArticleIdKey].orEmpty(),
            lastArticleTitle = prefs[lastArticleTitleKey].orEmpty(),
            preferencesUpdatedAtMs = prefs[preferencesUpdatedAtMsKey] ?: 0L,
            guestFavorites = parseGuestFavorites(prefs[guestFavoritesJsonKey].orEmpty()),
            migratedUids = prefs[migratedUidsKey].orEmpty(),
        )
    }

    /**
     * Applies cloud preferences locally without stamping "now": the stored
     * timestamp becomes the cloud one, so the next merge does not ping-pong.
     * Null/empty cloud fields leave the local value untouched.
     */
    suspend fun applyCloudPreferences(
        themeMode: ThemeMode?,
        textScale: TextScaleOption?,
        interests: Set<String>,
        follows: FollowPreferences?,
        cloudUpdatedAtMs: Long,
    ) {
        context.aiPulseDataStore.edit { prefs ->
            if (themeMode != null) {
                prefs[themeModeKey] = themeMode.name
                prefs[darkModeLegacyKey] = themeMode == ThemeMode.DARK
            }
            if (textScale != null) {
                prefs[textScaleKey] = textScale.name
            }
            if (interests.isNotEmpty()) {
                prefs[selectedInterestsKey] = interests.intersect(ALL_INTEREST_IDS)
                    .ifEmpty { ALL_INTEREST_IDS }
            }
            if (follows != null) {
                val clean = follows.sanitized()
                prefs[followCompaniesKey] = clean.companies
                prefs[followKeywordsJsonKey] = stringListToJson(clean.keywords)
            }
            if (cloudUpdatedAtMs > 0L) {
                prefs[preferencesUpdatedAtMsKey] = cloudUpdatedAtMs
            }
        }
    }

    /** Union-merges cloud read ids into the local reading state. */
    suspend fun applyCloudReadingState(readIds: Set<String>, lastArticleId: String) {
        if (readIds.isEmpty() && lastArticleId.isBlank()) return
        context.aiPulseDataStore.edit { prefs ->
            val merged = (prefs[readArticleIdsPersistentKey].orEmpty() + readIds)
                .toList().takeLast(500).toSet()
            prefs[readArticleIdsPersistentKey] = merged
            if (prefs[lastArticleIdKey].isNullOrBlank() && lastArticleId.isNotBlank()) {
                prefs[lastArticleIdKey] = lastArticleId
            }
        }
    }

    suspend fun markUidMigrated(uid: String) {
        context.aiPulseDataStore.edit { prefs ->
            prefs[migratedUidsKey] = prefs[migratedUidsKey].orEmpty() + uid
        }
    }

    suspend fun readSnapshotSettings(): NotificationSettings {
        val prefs = context.aiPulseDataStore.data.first()
        return parseNotificationSettings(prefs)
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
