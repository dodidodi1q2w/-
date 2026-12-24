package com.example.viewmodel

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.ALL_INTEREST_IDS
import com.example.data.ADMIN_EMAIL
import com.example.data.ARTICLES_PAGE_SIZE
import com.example.data.AdminAiRequest
import com.example.data.AdminAiChat
import com.example.data.AdminAiChatMessage
import com.example.data.AdminAiMemory
import com.example.data.AiPulseRepository
import com.example.data.ArticleComment
import com.example.data.ArticleDeduplicator
import com.example.data.ArticleReport
import com.example.data.ArticleReportReason
import com.example.data.COMMENTS_PAGE_SIZE
import com.example.data.FavoriteItem
import com.example.data.LocalArticleCache
import com.example.data.NewsArticle
import com.example.data.NewsCategory
import com.example.data.NotificationSettings
import com.example.data.PreferencesManager
import com.example.data.ReadingProgressState
import com.example.data.RelatedArticlesFinder
import com.example.data.SearchDateFilter
import com.example.data.SearchFilterState
import com.example.data.ServerHealth
import com.example.data.SmartNewsSearch
import com.example.data.TermExplanation
import com.example.data.TextScaleOption
import com.example.data.ThemeMode
import com.example.data.UserProfile
import com.example.notifications.ensureNotificationChannels
import com.example.notifications.syncFcmTopics
import com.example.ui.components.ImagePrefetchManager
import com.example.ui.components.computeDisplayImageDedupe
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestoreException
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

sealed interface DataState<out T> {
    data object Loading : DataState<Nothing>
    data class Success<T>(val data: T) : DataState<T>
    data class Error(val message: String) : DataState<Nothing>
}

data class GlossaryEntry(
    val term: String,
    val simple: String,
    val articleTitle: String,
    val sourceName: String,
)

private const val LAST_SEEN_THROTTLE_MS = 30L * 60L * 1000L // 30 minutes
private const val CACHE_STALE_MS = 10L * 60L * 1000L        // 10 minutes

/**
 * Spark-optimized ViewModel designed for 200+ users:
 * - Cache-first startup (reads local JSON cache immediately; auto-prunes >30 days or >300 items).
 * - Paginates Firestore `/articles` strictly 12 items at a time using `startAfter(publishedAtMs)`.
 * - Supports device-only hide/delete (with undo) and full local cache wipe without touching Firestore.
 * - Throttles `users/{uid}.lastSeen` updates (max once every 30 minutes).
 * - Gates `/users` listing strictly to admin `d0527102665@gmail.com`.
 */
class AiPulseViewModel(application: Application) : AndroidViewModel(application) {
    private val context = application.applicationContext
    private val repository = AiPulseRepository(context)
    private val cache = LocalArticleCache(context)
    private val prefs = PreferencesManager(context)
    private val auth = Firebase.auth

    private var favoritesListenerJob: Job? = null
    private var adminAiListenerJob: Job? = null
    private var adminAiChatsListenerJob: Job? = null
    private var adminAiMessagesListenerJob: Job? = null
    private var adminAiMemoryListenerJob: Job? = null
    private var firstPageFetchJob: Job? = null
    private var cacheLoadJob: Job? = null
    private var activeUserId: String? = null
    private var cacheLoadCompleted = false
    private var userRequestedNewAdminAiChat = false
    // Same draft + same chat retry reuses one submission id (no duplicate requests).
    private var pendingAdminAiSubmissionKey: String? = null
    private var pendingAdminAiSubmissionId: String? = null

    private var rawArticles: List<NewsArticle> = emptyList()
    private var hiddenIds: Set<String> = emptySet()
    private var lastCursorMs: Long? = null
    private var lastSyncedAtMs: Long = 0L
    private var visitRotatedThisSession = false
    private var backgroundedAtMs: Long = 0L
    private var networkCallbackRegistered = false

    private val _isOffline = MutableStateFlow(!isNetworkAvailable())
    val isOffline: StateFlow<Boolean> = _isOffline.asStateFlow()

    private val _previousVisitAtMs = MutableStateFlow(0L)

    private val _lastSyncedFullLabel = MutableStateFlow("")
    val lastSyncedFullLabel: StateFlow<String> = _lastSyncedFullLabel.asStateFlow()

    val themeMode: StateFlow<ThemeMode> = prefs.themeModeFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ThemeMode.LIGHT)

    val textScale: StateFlow<TextScaleOption> = prefs.textScaleFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), TextScaleOption.NORMAL)

    val selectedInterests: StateFlow<Set<String>> = prefs.selectedInterestsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ALL_INTEREST_IDS)

    val onboardingDone: StateFlow<Boolean> = prefs.onboardingDoneFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    val readingProgress: StateFlow<ReadingProgressState> = prefs.readingProgressFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ReadingProgressState())

    val notificationSettings: StateFlow<NotificationSettings> = prefs.notificationSettingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), NotificationSettings())

    private val _articlesState = MutableStateFlow<DataState<List<NewsArticle>>>(DataState.Loading)
    val articlesState: StateFlow<DataState<List<NewsArticle>>> = _articlesState.asStateFlow()

    private val _lastUpdatedLabel = MutableStateFlow("")
    val lastUpdatedLabel: StateFlow<String> = _lastUpdatedLabel.asStateFlow()

    private val _isLoadingMore = MutableStateFlow(false)
    val isLoadingMore: StateFlow<Boolean> = _isLoadingMore.asStateFlow()

    private val _hasMoreArticles = MutableStateFlow(true)
    val hasMoreArticles: StateFlow<Boolean> = _hasMoreArticles.asStateFlow()

    val recentSearches: StateFlow<List<String>> = prefs.recentSearchesFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _selectedCategory = MutableStateFlow(NewsCategory.ALL)
    val selectedCategory: StateFlow<NewsCategory> = _selectedCategory.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _searchFilterState = MutableStateFlow(SearchFilterState())
    val searchFilterState: StateFlow<SearchFilterState> = _searchFilterState.asStateFlow()

    private val _selectedArticle = MutableStateFlow<NewsArticle?>(null)
    val selectedArticle: StateFlow<NewsArticle?> = _selectedArticle.asStateFlow()

    private val _favoritesState = MutableStateFlow<DataState<List<FavoriteItem>>>(DataState.Loading)
    val favoritesState: StateFlow<DataState<List<FavoriteItem>>> = _favoritesState.asStateFlow()

    private val _adminUsersState = MutableStateFlow<DataState<List<UserProfile>>>(DataState.Loading)
    val adminUsersState: StateFlow<DataState<List<UserProfile>>> = _adminUsersState.asStateFlow()

    private val _serverHealthState = MutableStateFlow<DataState<ServerHealth?>>(DataState.Loading)
    val serverHealthState: StateFlow<DataState<ServerHealth?>> = _serverHealthState.asStateFlow()

    private val _adminReportsState = MutableStateFlow<DataState<List<ArticleReport>>>(DataState.Loading)
    val adminReportsState: StateFlow<DataState<List<ArticleReport>>> = _adminReportsState.asStateFlow()

    private val _isSubmittingReport = MutableStateFlow(false)
    val isSubmittingReport: StateFlow<Boolean> = _isSubmittingReport.asStateFlow()

    // In-memory comments cache per article (minimizes Spark reads when revisiting articles)
    private data class CachedComments(
        val comments: List<ArticleComment>,
        val lastSnapshot: DocumentSnapshot?,
        val hasMore: Boolean,
        val totalCount: Int,
        val fetchedAtMs: Long,
    )
    private val commentsCache = LinkedHashMap<String, CachedComments>()
    private var activeCommentArticleId: String? = null
    private var commentsFetchJob: Job? = null

    private val _commentsState = MutableStateFlow<DataState<List<ArticleComment>>>(DataState.Loading)
    val commentsState: StateFlow<DataState<List<ArticleComment>>> = _commentsState.asStateFlow()

    private val _commentsCount = MutableStateFlow(0)
    val commentsCount: StateFlow<Int> = _commentsCount.asStateFlow()

    private val _commentsHasMore = MutableStateFlow(false)
    val commentsHasMore: StateFlow<Boolean> = _commentsHasMore.asStateFlow()

    private val _isLoadingMoreComments = MutableStateFlow(false)
    val isLoadingMoreComments: StateFlow<Boolean> = _isLoadingMoreComments.asStateFlow()

    private val _isPostingComment = MutableStateFlow(false)
    val isPostingComment: StateFlow<Boolean> = _isPostingComment.asStateFlow()

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

    private val _statusBanner = MutableStateFlow<String?>(null)
    val statusBanner: StateFlow<String?> = _statusBanner.asStateFlow()

    private val _lastHiddenArticleId = MutableStateFlow<String?>(null)
    val lastHiddenArticleId: StateFlow<String?> = _lastHiddenArticleId.asStateFlow()

    private val _adminAiRequests = MutableStateFlow<List<AdminAiRequest>>(emptyList())
    val adminAiRequests: StateFlow<List<AdminAiRequest>> = _adminAiRequests.asStateFlow()

    private val _adminAiChats = MutableStateFlow<List<AdminAiChat>>(emptyList())
    val adminAiChats: StateFlow<List<AdminAiChat>> = _adminAiChats.asStateFlow()

    private val _adminAiChatMessages = MutableStateFlow<List<AdminAiChatMessage>>(emptyList())
    val adminAiChatMessages: StateFlow<List<AdminAiChatMessage>> = _adminAiChatMessages.asStateFlow()

    private val _selectedAdminAiChatId = MutableStateFlow<String?>(null)
    val selectedAdminAiChatId: StateFlow<String?> = _selectedAdminAiChatId.asStateFlow()

    private val _adminAiSubmissionError = MutableStateFlow<String?>(null)
    val adminAiSubmissionError: StateFlow<String?> = _adminAiSubmissionError.asStateFlow()

    private val _isSubmittingAdminAi = MutableStateFlow(false)
    val isSubmittingAdminAi: StateFlow<Boolean> = _isSubmittingAdminAi.asStateFlow()

    private val _adminAiMemory = MutableStateFlow<AdminAiMemory?>(null)
    val adminAiMemory: StateFlow<AdminAiMemory?> = _adminAiMemory.asStateFlow()

    val availableSources: StateFlow<List<String>> = _articlesState.map { state ->
        val list = (state as? DataState.Success)?.data.orEmpty()
        list.map { it.sourceName.trim() }
            .filter { it.isNotBlank() }
            .distinct()
            .sorted()
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    @OptIn(FlowPreview::class)
    private val debouncedSearchQuery = _searchQuery
        .debounce { query -> if (query.isBlank()) 0L else 160L }

    val searchSuggestions: StateFlow<List<String>> = combine(
        _articlesState,
        debouncedSearchQuery,
    ) { state, query ->
        val list = (state as? DataState.Success)?.data.orEmpty()
        SmartNewsSearch.generateSuggestions(list, query)
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val filteredArticles: StateFlow<List<NewsArticle>> = combine(
        _articlesState,
        _selectedCategory,
        debouncedSearchQuery,
        _searchFilterState,
    ) { state, category, rawQuery, filters ->
        val list = (state as? DataState.Success)?.data.orEmpty()
        // Always prioritize newest articles first (`publishedAtMs` desc) across the feed
        val byCategory = if (category != NewsCategory.ALL) {
            list.filter { it.categoryEnum == category }.sortedByDescending { it.publishedAtMs }
        } else {
            list.sortedByDescending { it.publishedAtMs }
        }
        SmartNewsSearch.applyFiltersAndSearch(
            articles = byCategory,
            rawQuery = rawQuery,
            filterState = filters,
        )
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // New articles published since the user's previous visit (strictly newest-first, no counters shown)
    val newSinceLastVisitArticles: StateFlow<List<NewsArticle>> = combine(
        _articlesState,
        _previousVisitAtMs,
    ) { state, prevVisitMs ->
        if (prevVisitMs <= 0L) {
            emptyList()
        } else {
            val list = (state as? DataState.Success)?.data.orEmpty()
            list.filter { it.publishedAtMs > prevVisitMs }
        }
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // Related articles derived purely from already-loaded/cached articles (zero extra Firestore reads)
    val relatedArticles: StateFlow<List<NewsArticle>> = combine(
        _selectedArticle,
        _articlesState,
    ) { selected, state ->
        val list = (state as? DataState.Success)?.data.orEmpty()
        if (selected == null || list.isEmpty()) {
            emptyList()
        } else {
            RelatedArticlesFinder.findRelated(
                current = selected,
                candidates = list,
                maxCount = 3,
            )
        }
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _dailyBriefingArticles = MutableStateFlow<List<NewsArticle>>(emptyList())
    val dailyBriefingArticles: StateFlow<List<NewsArticle>> = _dailyBriefingArticles.asStateFlow()

    private val _breakingHeadlines = MutableStateFlow<List<NewsArticle>>(emptyList())
    val breakingHeadlines: StateFlow<List<NewsArticle>> = _breakingHeadlines.asStateFlow()

    private val _mostReadArticles = MutableStateFlow<List<NewsArticle>>(emptyList())
    val mostReadArticles: StateFlow<List<NewsArticle>> = _mostReadArticles.asStateFlow()

    private val _longReadArticles = MutableStateFlow<List<NewsArticle>>(emptyList())
    val longReadArticles: StateFlow<List<NewsArticle>> = _longReadArticles.asStateFlow()

    private val _duplicateImageArticleIds = MutableStateFlow<Set<String>>(emptySet())
    val duplicateImageArticleIds: StateFlow<Set<String>> = _duplicateImageArticleIds.asStateFlow()

    private val _suppressedImageArticleIds = MutableStateFlow<Set<String>>(emptySet())
    val suppressedImageArticleIds: StateFlow<Set<String>> = _suppressedImageArticleIds.asStateFlow()

    val glossaryTerms: StateFlow<List<GlossaryEntry>> = _articlesState.map { state ->
        val list = (state as? DataState.Success)?.data.orEmpty()
        val seen = LinkedHashMap<String, GlossaryEntry>()
        list.forEach { article ->
            article.terms.forEach { t: TermExplanation ->
                val key = t.term.trim().lowercase()
                if (key.isNotEmpty() && !seen.containsKey(key)) {
                    seen[key] = GlossaryEntry(
                        term = t.term.trim(),
                        simple = t.simple.trim(),
                        articleTitle = article.title,
                        sourceName = article.sourceName,
                    )
                }
            }
        }
        seen.values.toList()
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            _isOffline.value = false
        }

        override fun onLost(network: Network) {
            _isOffline.value = !isNetworkAvailable()
        }

        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            _isOffline.value = !networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }
    }

    init {
        // 1. Immediately read local cache off the main thread so cached articles render on open
        //    without waiting for auth, settings DataStore, or notification setup.
        loadLocalCacheImmediately()

        // 2. Defer non-critical initializations (network callback, channels, FCM topic sync) until after first frame.
        viewModelScope.launch(Dispatchers.IO) {
            delay(350L)
            try {
                val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
                cm.registerDefaultNetworkCallback(networkCallback)
                networkCallbackRegistered = true
            } catch (_: Exception) {
            }
            ensureNotificationChannels(context)
            val snapshot = prefs.readSnapshotSettings()
            syncFcmTopics(
                newsEnabled = snapshot.newsTopicEnabled,
                wonderEnabled = snapshot.wonderTopicEnabled,
            )
        }
    }

    override fun onCleared() {
        super.onCleared()
        if (networkCallbackRegistered) {
            try {
                val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
                cm.unregisterNetworkCallback(networkCallback)
            } catch (_: Exception) {
            }
            networkCallbackRegistered = false
        }
    }

    fun onAppBackgrounded() {
        backgroundedAtMs = System.currentTimeMillis()
        viewModelScope.launch {
            prefs.updateLastVisitAtMs(backgroundedAtMs)
        }
    }

    fun onAppForegrounded() {
        val now = System.currentTimeMillis()
        val offlineNow = !isNetworkAvailable()
        _isOffline.value = offlineNow
        if (backgroundedAtMs > 0L && now - backgroundedAtMs >= 15L * 60L * 1000L) {
            viewModelScope.launch {
                val prev = prefs.readAndRotateLastVisitMs(now)
                if (prev > 0L) _previousVisitAtMs.value = prev
            }
            backgroundedAtMs = 0L
            if (activeUserId != null && !offlineNow) {
                fetchFirstPageFromCloud(showRefreshSpinner = false)
            }
        } else {
            backgroundedAtMs = 0L
        }
    }

    fun attachUserSession() {
        val user = auth.currentUser ?: return
        val uid = user.uid
        _isOffline.value = !isNetworkAvailable()
        if (activeUserId == uid && _articlesState.value is DataState.Success) {
            refreshFromCloudIfNeeded()
            viewModelScope.launch(Dispatchers.IO) {
                delay(400L)
                maybeSyncUserProfile(force = false)
            }
            return
        }
        if (activeUserId != null && activeUserId != uid) {
            detachUserSession()
        }
        activeUserId = uid

        // Kick off cloud refresh immediately (cache already started loading in init) without waiting for profile sync
        loadInitialArticlesCacheFirst()
        viewModelScope.launch(Dispatchers.IO) {
            delay(400L)
            maybeSyncUserProfile(force = false)
        }

        favoritesListenerJob?.cancel()
        favoritesListenerJob = viewModelScope.launch {
            _favoritesState.value = DataState.Loading
            repository.observeFavorites(uid)
                .catch { e ->
                    _favoritesState.value = DataState.Error(
                        if (!isNetworkAvailable()) {
                            "אין חיבור לאינטרנט כרגע. התחברו לרשת כדי לצפות בכתבות השמורות."
                        } else {
                            "לא הצלחנו לטעון את הכתבות השמורות. נסו שוב בעוד רגע."
                        }
                    )
                    Log.w("AiPulseVM", "observeFavorites error", e)
                }
                .collect { items ->
                    _favoritesState.value = DataState.Success(items)
                }
        }

        adminAiListenerJob?.cancel()
        if (user.email.equals(ADMIN_EMAIL, ignoreCase = true)) {
            adminAiListenerJob = viewModelScope.launch {
                repository.observeAdminAiRequests()
                    .catch { e ->
                        Log.w("AiPulseVM", "observeAdminAiRequests error", e)
                    }
                    .collect { requests ->
                        _adminAiRequests.value = requests
                    }
            }
            adminAiMemoryListenerJob?.cancel()
            adminAiMemoryListenerJob = viewModelScope.launch {
                repository.observeAdminAiMemory()
                    .catch { e -> Log.w("AiPulseVM", "observeAdminAiMemory error", e) }
                    .collect { memory -> _adminAiMemory.value = memory }
            }
            adminAiChatsListenerJob?.cancel()
            adminAiChatsListenerJob = viewModelScope.launch {
                repository.observeAdminAiChats()
                    .catch { e -> Log.w("AiPulseVM", "observeAdminAiChats error", e) }
                    .collect { chats ->
                        _adminAiChats.value = chats
                        val selected = _selectedAdminAiChatId.value
                        val selectedMissing = selected != null && chats.none { it.id == selected }
                        val shouldAutoSelectInitial = selected == null && !userRequestedNewAdminAiChat
                        if (selectedMissing || shouldAutoSelectInitial) {
                            selectAdminAiChat(chats.firstOrNull()?.id)
                        }
                    }
            }
        } else {
            adminAiChatsListenerJob?.cancel()
            adminAiChatsListenerJob = null
            adminAiMessagesListenerJob?.cancel()
            adminAiMessagesListenerJob = null
            adminAiMemoryListenerJob?.cancel()
            adminAiMemoryListenerJob = null
            _adminAiMemory.value = null
            _adminAiRequests.value = emptyList()
            _adminAiChats.value = emptyList()
            _adminAiChatMessages.value = emptyList()
            _selectedAdminAiChatId.value = null
        }
    }

    private fun maybeSyncUserProfile(force: Boolean) {
        val user = auth.currentUser ?: return
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val (lastUid, lastSync) = prefs.readLastSeenSyncInfo()
            if (!force && lastUid == user.uid && now - lastSync < LAST_SEEN_THROTTLE_MS) return@launch
            val result = repository.upsertUserProfile(user)
            if (result.isSuccess) {
                prefs.markLastSeenSynced(user.uid, now)
            }
        }
    }

    private fun formatUpdateTime(ms: Long): String {
        if (ms <= 0L) return ""
        val fmt = SimpleDateFormat("HH:mm", Locale("he", "IL")).apply {
            timeZone = TimeZone.getTimeZone("Asia/Jerusalem")
        }
        return fmt.format(Date(ms))
    }

    private fun formatUpdateDateTime(ms: Long): String {
        if (ms <= 0L) return ""
        val fmt = SimpleDateFormat("dd/MM בשעה HH:mm", Locale("he", "IL")).apply {
            timeZone = TimeZone.getTimeZone("Asia/Jerusalem")
        }
        return fmt.format(Date(ms))
    }

    private fun friendlyHebrewError(err: Throwable?, fallback: String): String {
        val raw = err?.localizedMessage?.trim().orEmpty()
        return if (raw.any { it in '\u0590'..'\u05FF' }) raw else fallback
    }

    /** Precise Hebrew admin-AI error; never swallow the Firebase code. */
    private fun adminAiSubmitError(err: Throwable): String {
        val code = (err as? FirebaseFirestoreException)?.code
        return when (code) {
            FirebaseFirestoreException.Code.PERMISSION_DENIED ->
                "Firestore דחה את השליחה בגלל הרשאות (PERMISSION_DENIED). " +
                    "כנראה כללי האבטחה במסד AI Pulse עדיין לא פורסמו בגרסה החדשה, " +
                    "או שהחשבון המחובר אינו המנהל המאומת. הטיוטה נשמרה."
            FirebaseFirestoreException.Code.UNAUTHENTICATED ->
                "החיבור לחשבון פג (UNAUTHENTICATED). התחברו מחדש כמנהל ונסו שוב. הטיוטה נשמרה."
            FirebaseFirestoreException.Code.UNAVAILABLE,
            FirebaseFirestoreException.Code.DEADLINE_EXCEEDED ->
                "השרת לא זמין כרגע (${code.name}). בדקו חיבור ונסו שוב. הטיוטה נשמרה."
            FirebaseFirestoreException.Code.RESOURCE_EXHAUSTED ->
                "מכסת Firestore החינמית נוצלה כרגע (RESOURCE_EXHAUSTED). נסו שוב מאוחר יותר. הטיוטה נשמרה."
            FirebaseFirestoreException.Code.INVALID_ARGUMENT ->
                "הבקשה נדחתה בגלל שדה לא תקין (INVALID_ARGUMENT). קצרו את השאלה ונסו שוב. הטיוטה נשמרה."
            null -> friendlyHebrewError(err, "לא הצלחנו לשלוח את השאלה לשרת. הטיוטה נשמרה.")
            else -> "השליחה נכשלה (${code.name}). הטיוטה נשמרה, אפשר לנסות שוב."
        }
    }

    private suspend fun publishVisibleArticles(
        articles: List<NewsArticle> = rawArticles,
        hidden: Set<String> = hiddenIds,
        syncMs: Long = lastSyncedAtMs,
    ) = withContext(Dispatchers.Default) {
        val visible = ArticleDeduplicator.deduplicate(
            articles.filter { it.id !in hidden }
        )
        val updatedLabel = formatUpdateTime(syncMs)
        val syncedFullLabel = formatUpdateDateTime(syncMs)

        val urgent = visible.filter { it.isBreaking }.sortedByDescending { it.publishedAtMs }
        val breaking = if (urgent.isNotEmpty()) urgent.take(6) else visible.take(6)

        val todayMs = System.currentTimeMillis() - 24L * 60L * 60L * 1000L
        val fresh = visible.filter { it.publishedAtMs >= todayMs }
        val briefingPool = if (fresh.size >= 3) fresh else visible
        val briefing = briefingPool.sortedWith(
            compareByDescending<NewsArticle> { it.publishedAtMs }
                .thenByDescending { it.hasInnovationPriority }
                .thenByDescending { it.importance }
        ).take(4)

        val recentWindowMs = System.currentTimeMillis() - 48L * 60L * 60L * 1000L
        val recent = visible.filter { it.publishedAtMs >= recentWindowMs }
        val mostReadPool = if (recent.size >= 5) recent else visible
        val mostRead = mostReadPool.sortedWith(
            compareByDescending<NewsArticle> { it.importance }
                .thenByDescending { it.publishedAtMs }
        ).take(5)

        val deep = visible.filter { it.readTimeMinutes >= 3 || it.bodyMarkdown.length >= 600 }
        val longRead = (if (deep.isNotEmpty()) deep else visible).take(4)

        val displayImgDedupe = computeDisplayImageDedupe(visible)

        withContext(Dispatchers.Main.immediate) {
            _breakingHeadlines.value = breaking
            _dailyBriefingArticles.value = briefing
            _mostReadArticles.value = mostRead
            _longReadArticles.value = longRead
            _duplicateImageArticleIds.value = displayImgDedupe.forceFallbackIds
            _suppressedImageArticleIds.value = displayImgDedupe.suppressImageIds
            _articlesState.value = DataState.Success(visible)
            _lastUpdatedLabel.value = updatedLabel
            _lastSyncedFullLabel.value = syncedFullLabel
        }
    }

    private fun loadLocalCacheImmediately() {
        if (cacheLoadJob != null) return
        cacheLoadJob = viewModelScope.launch {
            val cached = withContext(Dispatchers.IO) { cache.load() }
            if (rawArticles.isEmpty()) {
                rawArticles = cached.articles
                hiddenIds = cached.hiddenIds
                lastSyncedAtMs = cached.lastSyncedAtMs
                lastCursorMs = rawArticles.minOfOrNull { it.publishedAtMs }
            }
            cacheLoadCompleted = true

            if (cached.recoveredFromCorrupt) {
                _statusBanner.value = "המטמון המקומי שוחזר אוטומטית. נטענות כתבות מעודכנות."
            }

            val visibleCached = rawArticles.filter { it.id !in hiddenIds }
            if (visibleCached.isNotEmpty()) {
                publishVisibleArticles(rawArticles, hiddenIds, lastSyncedAtMs)
                // Cache-first UI is already visible; download home+reader images
                // for the latest 30 in the background so opening is instant.
                ImagePrefetchManager.enqueueArticles(context, visibleCached.take(30))
            }
        }
    }

    private fun refreshFromCloudIfNeeded() {
        viewModelScope.launch {
            val networkReady = isNetworkAvailable()
            _isOffline.value = !networkReady
            if (!networkReady) return@launch
            val lastFetch = withContext(Dispatchers.IO) { prefs.readLastFeedFetchMs() }
            val isStale = System.currentTimeMillis() - lastFetch >= CACHE_STALE_MS
            val hasVisible = rawArticles.any { it.id !in hiddenIds }
            if (!hasVisible || isStale) {
                fetchFirstPageFromCloud(showRefreshSpinner = false)
            }
        }
    }

    private fun loadInitialArticlesCacheFirst() {
        viewModelScope.launch {
            // Join the in-flight init cache read instead of reading disk twice
            if (!cacheLoadCompleted) {
                loadLocalCacheImmediately()
                cacheLoadJob?.join()
            }

            val visibleCached = rawArticles.any { it.id !in hiddenIds }
            val networkReady = isNetworkAvailable()
            _isOffline.value = !networkReady

            if (!visibleCached && !networkReady) {
                _articlesState.value = DataState.Error(
                    "אין חיבור לאינטרנט כרגע.\nהמכשיר מנותק ואין כתבות שמורות במטמון. התחברו לרשת ונסו שוב."
                )
                return@launch
            } else if (!visibleCached) {
                _articlesState.value = DataState.Loading
            }

            // Refresh silently in background if empty or stale
            val lastFetch = withContext(Dispatchers.IO) { prefs.readLastFeedFetchMs() }
            val isStale = System.currentTimeMillis() - lastFetch >= CACHE_STALE_MS
            if (networkReady && (!visibleCached || isStale)) {
                fetchFirstPageFromCloud(showRefreshSpinner = false)
            }

            // Rotate "what's new since last visit" AFTER cache is already visible on screen
            if (!visitRotatedThisSession) {
                visitRotatedThisSession = true
                val prevVisit = withContext(Dispatchers.IO) { prefs.readAndRotateLastVisitMs() }
                _previousVisitAtMs.value = prevVisit
            }
        }
    }

    fun refreshArticles() {
        val online = isNetworkAvailable()
        _isOffline.value = !online
        if (!online) {
            _isRefreshing.value = false
            val visibleCached = rawArticles.any { it.id !in hiddenIds }
            if (!visibleCached) {
                _articlesState.value = DataState.Error(
                    "אין חיבור לאינטרנט כרגע.\nהמכשיר מנותק ואין כתבות שמורות במטמון. התחברו לרשת ונסו שוב."
                )
            } else {
                _statusBanner.value = "אין חיבור לאינטרנט כרגע. מוצגות כתבות שמורות מהמכשיר."
            }
            return
        }
        fetchFirstPageFromCloud(showRefreshSpinner = true)
    }

    private fun fetchFirstPageFromCloud(showRefreshSpinner: Boolean) {
        // Deduplicate in-flight first-page requests so init/foreground/refresh never double-query Firestore
        if (firstPageFetchJob?.isActive == true) {
            if (showRefreshSpinner) _isRefreshing.value = true
            return
        }
        firstPageFetchJob = viewModelScope.launch {
            if (showRefreshSpinner) _isRefreshing.value = true
            val res = repository.fetchLatestArticlesPage(pageSize = ARTICLES_PAGE_SIZE)
            res.onSuccess { page ->
                _isOffline.value = false
                val merged = withContext(Dispatchers.Default) {
                    ArticleDeduplicator.deduplicate(page.articles + rawArticles)
                }
                lastSyncedAtMs = System.currentTimeMillis()
                rawArticles = withContext(Dispatchers.IO) {
                    cache.save(merged, hiddenIds, lastSyncedAtMs)
                }
                lastCursorMs = rawArticles.minOfOrNull { it.publishedAtMs }
                _hasMoreArticles.value = page.hasMore
                withContext(Dispatchers.IO) { prefs.markFeedFetched(lastSyncedAtMs) }
                publishVisibleArticles(rawArticles, hiddenIds, lastSyncedAtMs)
                // Articles just arrived: prefetch their images now, not on open.
                ImagePrefetchManager.enqueueArticles(
                    context,
                    (page.articles + rawArticles).distinctBy { it.id }.take(30),
                )
            }.onFailure {
                val networkNow = isNetworkAvailable()
                _isOffline.value = !networkNow
                val hasVisibleCache = rawArticles.any { it.id !in hiddenIds }
                if (!hasVisibleCache) {
                    _articlesState.value = DataState.Error(
                        if (!networkNow) {
                            "אין חיבור לאינטרנט כרגע.\nהמכשיר מנותק ואין כתבות שמורות במטמון. התחברו לרשת ונסו שוב."
                        } else {
                            "לא הצלחנו לטעון את הכתבות מהשרת. בדקו את החיבור ונסו שוב בעוד רגע."
                        }
                    )
                } else {
                    _statusBanner.value = if (!networkNow) {
                        "אין חיבור לאינטרנט כרגע. מוצגות כתבות שמורות מהמכשיר."
                    } else {
                        "לא הצלחנו לרענן מהשרת כרגע. מוצגות כתבות שמורות מהמכשיר."
                    }
                }
            }
            _isRefreshing.value = false
        }
    }

    fun loadMoreArticles() {
        if (_isLoadingMore.value || !_hasMoreArticles.value) return
        val cursor = lastCursorMs ?: rawArticles.minOfOrNull { it.publishedAtMs } ?: return
        if (!isNetworkAvailable()) {
            _statusBanner.value = "אין חיבור לרשת לטעינת כתבות ישנות יותר."
            return
        }

        viewModelScope.launch {
            _isLoadingMore.value = true
            val res = repository.fetchOlderArticlesPage(
                startAfterMs = cursor,
                pageSize = ARTICLES_PAGE_SIZE,
            )
            res.onSuccess { page ->
                val existingIds = rawArticles.map { it.id }.toSet()
                val trulyNew = page.articles.filter { it.id !in existingIds }
                val merged = withContext(Dispatchers.Default) {
                    ArticleDeduplicator.deduplicate(rawArticles + trulyNew)
                }
                rawArticles = withContext(Dispatchers.IO) {
                    cache.save(merged, hiddenIds, lastSyncedAtMs)
                }
                val nextCursor = page.lastPublishedAtMs ?: rawArticles.minOfOrNull { it.publishedAtMs }
                val stuckCursor = nextCursor == cursor && trulyNew.isEmpty()
                lastCursorMs = nextCursor
                _hasMoreArticles.value = page.hasMore && trulyNew.isNotEmpty() && !stuckCursor
                publishVisibleArticles(rawArticles, hiddenIds, lastSyncedAtMs)
                if (trulyNew.isNotEmpty()) {
                    ImagePrefetchManager.enqueueArticles(context, trulyNew.take(30))
                }
            }.onFailure {
                _statusBanner.value = "לא הצלחנו לטעון כתבות נוספות. נסו שוב בעוד רגע."
            }
            _isLoadingMore.value = false
        }
    }

    // ---- Device-only delete/hide (NEVER deletes from Firestore) ----

    fun hideArticleFromDevice(articleId: String) {
        viewModelScope.launch {
            hiddenIds = hiddenIds + articleId
            withContext(Dispatchers.IO) {
                cache.save(rawArticles, hiddenIds, lastSyncedAtMs)
            }
            _lastHiddenArticleId.value = articleId
            publishVisibleArticles(rawArticles, hiddenIds, lastSyncedAtMs)
        }
    }

    fun undoHideLastArticle() {
        val id = _lastHiddenArticleId.value ?: return
        viewModelScope.launch {
            hiddenIds = hiddenIds - id
            withContext(Dispatchers.IO) {
                cache.save(rawArticles, hiddenIds, lastSyncedAtMs)
            }
            _lastHiddenArticleId.value = null
            publishVisibleArticles(rawArticles, hiddenIds, lastSyncedAtMs)
        }
    }

    fun clearLastHiddenMarker() {
        _lastHiddenArticleId.value = null
    }

    fun clearAllDeviceArticles() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { cache.clearAll() }
            rawArticles = emptyList()
            hiddenIds = emptySet()
            lastCursorMs = null
            lastSyncedAtMs = 0L
            _hasMoreArticles.value = true
            _lastUpdatedLabel.value = ""
            prefs.markFeedFetched(0L)
            _breakingHeadlines.value = emptyList()
            _dailyBriefingArticles.value = emptyList()
            _mostReadArticles.value = emptyList()
            _longReadArticles.value = emptyList()
            _articlesState.value = DataState.Success(emptyList())
            _statusBanner.value = "מטמון הכתבות במכשיר נוקה. אפשר למשוך למטה כדי לטעון מחדש."
        }
    }

    // ---- Admin Users Directory & Mistake Reports (d0527102665@gmail.com only) ----

    fun loadAdminUsers() {
        val email = auth.currentUser?.email
        if (!email.equals(ADMIN_EMAIL, ignoreCase = true)) {
            val msg = "אין הרשאת מנהל לצפייה במסך זה."
            _adminUsersState.value = DataState.Error(msg)
            _serverHealthState.value = DataState.Error(msg)
            _adminReportsState.value = DataState.Error(msg)
            return
        }
        viewModelScope.launch {
            _adminUsersState.value = DataState.Loading
            _serverHealthState.value = DataState.Loading
            _adminReportsState.value = DataState.Loading

            val healthJob = launch {
                val hRes = repository.fetchServerHealthForAdmin()
                hRes.onSuccess { h ->
                    _serverHealthState.value = DataState.Success(h)
                }.onFailure { err ->
                    _serverHealthState.value = DataState.Error(
                        friendlyHebrewError(err, "לא הצלחנו לטעון את מצב השרת.")
                    )
                }
            }

            val reportsJob = launch {
                val repRes = repository.fetchArticleReportsForAdmin()
                repRes.onSuccess { reports ->
                    _adminReportsState.value = DataState.Success(reports)
                }.onFailure { err ->
                    _adminReportsState.value = DataState.Error(
                        friendlyHebrewError(err, "לא הצלחנו לטעון את דיווחי הטעויות.")
                    )
                }
            }

            val res = repository.fetchAllUsersForAdmin()
            res.onSuccess { list ->
                _adminUsersState.value = DataState.Success(list)
            }.onFailure { err ->
                _adminUsersState.value = DataState.Error(
                    friendlyHebrewError(err, "לא הצלחנו לטעון את רשימת המשתמשים. ודאו שכללי האבטחה פורסמו.")
                )
            }
            healthJob.join()
            reportsJob.join()
        }
    }

    fun submitArticleReport(
        article: NewsArticle,
        reason: ArticleReportReason,
        details: String,
        onSubmitted: () -> Unit,
    ) {
        if (_isSubmittingReport.value) return
        if (!isNetworkAvailable()) {
            _isOffline.value = true
            _statusBanner.value = "אין חיבור לאינטרנט כרגע. ניתן לשלוח דיווח כשהחיבור יתחדש."
            return
        }
        viewModelScope.launch {
            _isSubmittingReport.value = true
            val res = repository.submitArticleReport(
                article = article,
                reason = reason,
                rawDetails = details,
            )
            res.onSuccess {
                onSubmitted()
                _statusBanner.value = "הדיווח נשלח ונרשם לבדיקה במערכת. תודה על תשומת הלב."
            }.onFailure { err ->
                _statusBanner.value = friendlyHebrewError(
                    err,
                    "לא הצלחנו לשלוח את הדיווח כרגע. נסו שוב בעוד רגע.",
                )
            }
            _isSubmittingReport.value = false
        }
    }

    fun updateReportStatusForAdmin(reportId: String, resolved: Boolean) {
        if (!isNetworkAvailable()) {
            _statusBanner.value = "אין חיבור לאינטרנט כרגע."
            return
        }
        viewModelScope.launch {
            val res = repository.updateArticleReportStatusForAdmin(reportId, resolved)
            res.onSuccess {
                val current = (_adminReportsState.value as? DataState.Success)?.data.orEmpty()
                val nextStatus = if (resolved) "resolved" else "open"
                _adminReportsState.value = DataState.Success(
                    current.map { if (it.id == reportId) it.copy(status = nextStatus) else it }
                )
                _statusBanner.value = if (resolved) "הדיווח סומן כטופל." else "הדיווח הוחזר למצב פתוח."
            }.onFailure { err ->
                _statusBanner.value = friendlyHebrewError(err, "לא הצלחנו לעדכן את מצב הדיווח.")
            }
        }
    }

    fun deleteReportForAdmin(reportId: String) {
        if (!isNetworkAvailable()) {
            _statusBanner.value = "אין חיבור לאינטרנט כרגע."
            return
        }
        viewModelScope.launch {
            val res = repository.deleteArticleReportForAdmin(reportId)
            res.onSuccess {
                val current = (_adminReportsState.value as? DataState.Success)?.data.orEmpty()
                _adminReportsState.value = DataState.Success(current.filterNot { it.id == reportId })
                _statusBanner.value = "הדיווח נמחק."
            }.onFailure { err ->
                _statusBanner.value = friendlyHebrewError(err, "לא הצלחנו למחוק את הדיווח.")
            }
        }
    }

    fun detachUserSession() {
        firstPageFetchJob?.cancel()
        firstPageFetchJob = null
        favoritesListenerJob?.cancel()
        favoritesListenerJob = null
        adminAiListenerJob?.cancel()
        adminAiListenerJob = null
        adminAiChatsListenerJob?.cancel()
        adminAiChatsListenerJob = null
        adminAiMessagesListenerJob?.cancel()
        adminAiMessagesListenerJob = null
        adminAiMemoryListenerJob?.cancel()
        adminAiMemoryListenerJob = null
        _adminAiMemory.value = null
        commentsFetchJob?.cancel()
        commentsFetchJob = null
        activeUserId = null
        activeCommentArticleId = null
        userRequestedNewAdminAiChat = false
        commentsCache.clear()
        _favoritesState.value = DataState.Loading
        _adminUsersState.value = DataState.Loading
        _serverHealthState.value = DataState.Loading
        _adminReportsState.value = DataState.Loading
        _isSubmittingReport.value = false
        _commentsState.value = DataState.Loading
        _commentsCount.value = 0
        _commentsHasMore.value = false
        _selectedArticle.value = null
        _selectedCategory.value = NewsCategory.ALL
        _searchQuery.value = ""
        _searchFilterState.value = SearchFilterState()
        _adminAiRequests.value = emptyList()
        _adminAiChats.value = emptyList()
        _adminAiChatMessages.value = emptyList()
        _selectedAdminAiChatId.value = null
        _adminAiSubmissionError.value = null
        _isSubmittingAdminAi.value = false
        _statusBanner.value = null
        _lastHiddenArticleId.value = null
    }

    fun selectCategory(category: NewsCategory) {
        _selectedCategory.value = category
    }

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun submitSearchQuery(query: String = _searchQuery.value) {
        val trimmed = query.trim()
        _searchQuery.value = trimmed
        if (trimmed.length >= 2) {
            viewModelScope.launch { prefs.addRecentSearch(trimmed) }
        }
    }

    fun setSearchDateFilter(filter: SearchDateFilter) {
        _searchFilterState.value = _searchFilterState.value.copy(dateFilter = filter)
    }

    fun setSearchSourceFilter(source: String?) {
        _searchFilterState.value = _searchFilterState.value.copy(
            sourceFilter = if (_searchFilterState.value.sourceFilter == source) null else source
        )
    }

    fun clearRecentSearches() {
        viewModelScope.launch { prefs.clearRecentSearches() }
    }

    // ---- Admin AI Assistant & Confirmed Mutations via Firestore Queue (d0527102665@gmail.com only) ----

    fun askAdminAi(
        question: String,
        article: NewsArticle? = null,
        onSubmitted: (() -> Unit)? = null,
    ) {
        val clean = question.trim()
        if (clean.isEmpty() || _isSubmittingAdminAi.value) return
        val email = auth.currentUser?.email
        if (!email.equals(ADMIN_EMAIL, ignoreCase = true)) {
            _adminAiSubmissionError.value = "עוזר ה-AI זמין למנהל המערכת בלבד."
            _statusBanner.value = _adminAiSubmissionError.value
            return
        }
        if (!isNetworkAvailable()) {
            _isOffline.value = true
            _adminAiSubmissionError.value = "אין חיבור לאינטרנט לשליחת הבקשה לשרת."
            _statusBanner.value = _adminAiSubmissionError.value
            return
        }

        val submissionKey =
            "${_selectedAdminAiChatId.value.orEmpty()}|${article?.id.orEmpty()}|$clean"
        if (pendingAdminAiSubmissionKey != submissionKey) {
            pendingAdminAiSubmissionKey = submissionKey
            pendingAdminAiSubmissionId = UUID.randomUUID().toString()
        }
        val submissionId = pendingAdminAiSubmissionId ?: UUID.randomUUID().toString()
        viewModelScope.launch {
            _isSubmittingAdminAi.value = true
            _adminAiSubmissionError.value = null
            val res = repository.submitAdminAiQuestion(
                question = clean,
                chatId = _selectedAdminAiChatId.value,
                article = article,
                submissionId = submissionId,
            )
            res.onSuccess { submission ->
                pendingAdminAiSubmissionKey = null
                pendingAdminAiSubmissionId = null
                if (submission.chatId.isNotBlank()) {
                    userRequestedNewAdminAiChat = false
                    _selectedAdminAiChatId.value = submission.chatId
                    observeSelectedAdminAiChat(submission.chatId)
                }
                onSubmitted?.invoke()
                _statusBanner.value = if (submission.usedRequestOnlyFallback) {
                    "הבקשה נשלחה לשרת וה-AI חושב. שימו לב: היסטוריית הצ'אט תישמר רק אחרי פרסום כללי Firestore החדשים במסד AI Pulse."
                } else {
                    "הבקשה נשלחה לשרת ונכנסה לתור. ה-AI חושב ויעדכן את התשובה אוטומטית, בדרך כלל בתוך כ-2 דקות."
                }
            }.onFailure { err ->
                val message = adminAiSubmitError(err)
                _adminAiSubmissionError.value = message
                _statusBanner.value = message
            }
            _isSubmittingAdminAi.value = false
        }
    }

    fun selectAdminAiChat(chatId: String?) {
        if (chatId == null) {
            userRequestedNewAdminAiChat = true
            _selectedAdminAiChatId.value = null
            observeSelectedAdminAiChat(null)
            return
        }
        val validId = chatId.takeIf { id -> _adminAiChats.value.any { it.id == id } }
        userRequestedNewAdminAiChat = false
        if (validId == _selectedAdminAiChatId.value && adminAiMessagesListenerJob?.isActive == true) {
            return
        }
        _selectedAdminAiChatId.value = validId
        observeSelectedAdminAiChat(validId)
    }

    private fun observeSelectedAdminAiChat(chatId: String?) {
        adminAiMessagesListenerJob?.cancel()
        _adminAiChatMessages.value = emptyList()
        if (chatId.isNullOrBlank()) return
        adminAiMessagesListenerJob = viewModelScope.launch {
            repository.observeAdminAiChatMessages(chatId)
                .catch { e -> Log.w("AiPulseVM", "observeAdminAiChatMessages error", e) }
                .collect { messages -> _adminAiChatMessages.value = messages }
        }
    }

    fun retryAdminAiMessage(content: String) {
        askAdminAi(content)
    }

    fun deleteAdminAiChat(chatId: String) {
        if (_isSubmittingAdminAi.value) {
            _statusBanner.value = "ממתינים לסיום שליחת הודעת ה-AI."
            return
        }
        viewModelScope.launch {
            repository.deleteAdminAiChat(chatId).onSuccess {
                if (_selectedAdminAiChatId.value == chatId) selectAdminAiChat(null)
                _statusBanner.value = "השיחה נמחקה."
            }.onFailure { error ->
                _statusBanner.value = friendlyHebrewError(error, "לא הצלחנו למחוק את השיחה.")
            }
        }
    }

    fun deleteAdminAiMemory() {
        val email = auth.currentUser?.email
        if (!email.equals(ADMIN_EMAIL, ignoreCase = true)) {
            _statusBanner.value = "זיכרון ה-AI זמין למנהל בלבד."
            return
        }
        viewModelScope.launch {
            repository.deleteAdminAiMemory().onSuccess {
                _adminAiMemory.value = null
                _statusBanner.value = "זיכרון ה-AI נמחק. השיחות עצמן נשארו בהיסטוריה."
            }.onFailure { error ->
                _statusBanner.value = friendlyHebrewError(error, "לא הצלחנו למחוק את זיכרון ה-AI.")
            }
        }
    }

    fun executeConfirmedAdminAction(
        actionType: String,
        articleId: String? = null,
        commentId: String? = null,
        actionLabel: String? = null,
    ) {
        val email = auth.currentUser?.email
        if (!email.equals(ADMIN_EMAIL, ignoreCase = true)) {
            _statusBanner.value = "פעולה זו מותרת למנהל בלבד."
            return
        }

        when (actionType) {
            "pause_notifications" -> {
                pauseNotificationsForOneHour()
                if (isNetworkAvailable()) {
                    viewModelScope.launch {
                        val res = repository.submitConfirmedAdminAction(
                            actionType = "pause_notifications",
                            actionLabel = actionLabel ?: "עצירת התראות שרת לשעה",
                        )
                        res.onSuccess {
                            _statusBanner.value = "ההתראות הושהו במכשיר ובקשת עצירת התראות נשלחה לשרת."
                        }.onFailure { err ->
                            _statusBanner.value = friendlyHebrewError(err, "ההתראות הושהו במכשיר, אך שליחת הבקשה לשרת נכשלה.")
                        }
                    }
                }
            }
            "check_server" -> {
                loadAdminUsers()
                if (!isNetworkAvailable()) {
                    _statusBanner.value = "אין חיבור לרשת לבדיקת השרת."
                    return
                }
                viewModelScope.launch {
                    val res = repository.submitConfirmedAdminAction(
                        actionType = "check_server",
                        actionLabel = actionLabel ?: "בדיקת שרת",
                    )
                    res.onSuccess {
                        _statusBanner.value = "נתוני Firestore רועננו ובקשת בדיקת שרת נשלחה ל-GitHub Actions."
                    }.onFailure { err ->
                        _statusBanner.value = friendlyHebrewError(err, "נתוני השרת רועננו מהמאגר.")
                    }
                }
            }
            "trigger_scan" -> {
                if (!isNetworkAvailable()) {
                    _statusBanner.value = "אין חיבור לרשת להפעלת סריקה."
                    return
                }
                viewModelScope.launch {
                    val res = repository.submitConfirmedAdminAction(
                        actionType = "trigger_scan",
                        actionLabel = actionLabel ?: "הפעלת סריקת כתבות",
                    )
                    res.onSuccess {
                        _statusBanner.value = "בקשת סריקה חדשה נשלחה לתור השרת ותופעל בריצה הקרובה."
                    }.onFailure { err ->
                        _statusBanner.value = friendlyHebrewError(err, "לא הצלחנו לשלוח את בקשת הסריקה לשרת.")
                    }
                }
            }
            "delete_article" -> {
                val targetId = articleId?.trim().takeIf { !it.isNullOrBlank() } ?: return
                viewModelScope.launch {
                    val res = repository.deleteArticleForAdmin(targetId)
                    res.onSuccess {
                        rawArticles = withContext(Dispatchers.IO) {
                            cache.save(
                                articles = rawArticles.filterNot { it.id == targetId },
                                hiddenIds = hiddenIds,
                                lastSyncedAtMs = lastSyncedAtMs,
                            )
                        }
                        if (_selectedArticle.value?.id == targetId) {
                            closeArticle()
                        }
                        publishVisibleArticles(rawArticles, hiddenIds, lastSyncedAtMs)
                        _statusBanner.value = "הכתבה נמחקה לצמיתות ממאגר השרת."
                    }.onFailure { err ->
                        _statusBanner.value = friendlyHebrewError(err, "לא הצלחנו למחוק את הכתבה.")
                    }
                }
            }
            "delete_comment" -> {
                val artId = articleId?.trim().takeIf { !it.isNullOrBlank() } ?: return
                val comId = commentId?.trim().takeIf { !it.isNullOrBlank() } ?: return
                deleteComment(artId, comId)
            }
        }
    }

    fun openArticle(article: NewsArticle) {
        _selectedArticle.value = article
        openCommentsForArticle(article.id, forceRefresh = false)
        viewModelScope.launch {
            prefs.recordArticleOpened(article.id, article.title)
        }
    }

    fun openArticleById(articleId: String) {
        val existing = rawArticles.firstOrNull { it.id == articleId }
        if (existing != null) {
            openArticle(existing)
            return
        }
        if (!isNetworkAvailable()) {
            _isOffline.value = true
            _statusBanner.value = "אין חיבור לאינטרנט לפתיחת כתבה שאינה שמורה במכשיר."
            return
        }
        viewModelScope.launch {
            val res = repository.fetchArticleById(articleId)
            res.onSuccess { loaded ->
                if (loaded != null) {
                    openArticle(loaded)
                } else {
                    _statusBanner.value = "הכתבה המבוקשת לא נמצאה."
                }
            }.onFailure {
                _statusBanner.value = "לא הצלחנו לטעון את הכתבה כרגע. נסו שוב בעוד רגע."
            }
        }
    }

    fun saveScrollProgress(articleId: String, fraction: Float) {
        viewModelScope.launch {
            prefs.saveArticleScrollFraction(articleId, fraction)
        }
    }

    fun closeArticle() {
        commentsFetchJob?.cancel()
        activeCommentArticleId = null
        _selectedArticle.value = null
    }

    // ---- Open Article Comments (paginated 20 at a time + in-memory cache) ----

    fun openCommentsForArticle(articleId: String, forceRefresh: Boolean = false) {
        activeCommentArticleId = articleId
        val cached = commentsCache[articleId]
        val isFresh = cached != null && (System.currentTimeMillis() - cached.fetchedAtMs < 2 * 60 * 1000L)
        if (!forceRefresh && cached != null && isFresh) {
            _commentsState.value = DataState.Success(cached.comments)
            _commentsHasMore.value = cached.hasMore
            _commentsCount.value = cached.totalCount
            return
        }
        commentsFetchJob?.cancel()
        commentsFetchJob = viewModelScope.launch {
            _commentsState.value = if (cached != null) DataState.Success(cached.comments) else DataState.Loading
            if (!isNetworkAvailable()) {
                if (cached == null) {
                    _commentsState.value = DataState.Error("אין חיבור לרשת לטעינת התגובות.")
                }
                return@launch
            }
            val pageRes = repository.fetchCommentsPage(articleId, startAfter = null, pageSize = COMMENTS_PAGE_SIZE)
            val countVal = repository.fetchCommentsCount(articleId)
            if (activeCommentArticleId != articleId) return@launch
            pageRes.onSuccess { page ->
                val deduped = page.comments.distinctBy { it.id }
                val resolvedCount = maxOf(countVal ?: deduped.size, deduped.size)
                val entry = CachedComments(
                    comments = deduped,
                    lastSnapshot = page.lastSnapshot,
                    hasMore = page.hasMore,
                    totalCount = resolvedCount,
                    fetchedAtMs = System.currentTimeMillis(),
                )
                commentsCache[articleId] = entry
                if (commentsCache.size > 30) {
                    val oldestKey = commentsCache.entries.firstOrNull()?.key
                    if (oldestKey != null) commentsCache.remove(oldestKey)
                }
                _commentsState.value = DataState.Success(deduped)
                _commentsHasMore.value = page.hasMore
                _commentsCount.value = resolvedCount
            }.onFailure {
                if (cached == null) {
                    _commentsState.value = DataState.Error("לא הצלחנו לטעון את התגובות כרגע. נסו שוב.")
                } else {
                    _statusBanner.value = "לא הצלחנו לרענן את התגובות כרגע."
                }
            }
        }
    }

    fun refreshComments() {
        val articleId = activeCommentArticleId ?: return
        openCommentsForArticle(articleId, forceRefresh = true)
    }

    fun loadMoreComments() {
        val articleId = activeCommentArticleId ?: return
        if (_isLoadingMoreComments.value || !_commentsHasMore.value) return
        val current = commentsCache[articleId] ?: return
        val cursor = current.lastSnapshot ?: return
        if (!isNetworkAvailable()) {
            _statusBanner.value = "אין חיבור לרשת לטעינת תגובות נוספות."
            return
        }
        viewModelScope.launch {
            _isLoadingMoreComments.value = true
            val res = repository.fetchCommentsPage(articleId, startAfter = cursor, pageSize = COMMENTS_PAGE_SIZE)
            if (activeCommentArticleId == articleId) {
                res.onSuccess { page ->
                    val latest = commentsCache[articleId] ?: current
                    val existingIds = latest.comments.map { it.id }.toSet()
                    val trulyNew = page.comments.filter { it.id !in existingIds }
                    val merged = (latest.comments + trulyNew).distinctBy { it.id }
                    val hasMoreNext = page.hasMore && trulyNew.isNotEmpty() && page.lastSnapshot != cursor
                    val updatedEntry = latest.copy(
                        comments = merged,
                        lastSnapshot = page.lastSnapshot ?: latest.lastSnapshot,
                        hasMore = hasMoreNext,
                        totalCount = maxOf(latest.totalCount, merged.size),
                    )
                    commentsCache[articleId] = updatedEntry
                    _commentsState.value = DataState.Success(merged)
                    _commentsHasMore.value = hasMoreNext
                    _commentsCount.value = updatedEntry.totalCount
                }.onFailure {
                    _statusBanner.value = "לא הצלחנו לטעון תגובות נוספות."
                }
            }
            _isLoadingMoreComments.value = false
        }
    }

    fun postComment(articleId: String, text: String, onPosted: () -> Unit) {
        if (_isPostingComment.value) return
        if (!isNetworkAvailable()) {
            _statusBanner.value = "אין חיבור לרשת לשליחת התגובה."
            return
        }
        viewModelScope.launch {
            _isPostingComment.value = true
            val res = repository.postComment(articleId, text)
            res.onSuccess { created ->
                val current = commentsCache[articleId]
                val merged = (listOf(created) + current?.comments.orEmpty()).distinctBy { it.id }
                val newCount = maxOf((current?.totalCount ?: 0) + 1, merged.size)
                val updated = CachedComments(
                    comments = merged,
                    lastSnapshot = current?.lastSnapshot,
                    hasMore = current?.hasMore ?: false,
                    totalCount = newCount,
                    fetchedAtMs = System.currentTimeMillis(),
                )
                commentsCache[articleId] = updated
                if (activeCommentArticleId == articleId) {
                    _commentsState.value = DataState.Success(merged)
                    _commentsCount.value = newCount
                }
                onPosted()
            }.onFailure { err ->
                _statusBanner.value = friendlyHebrewError(err, "לא הצלחנו לפרסם את התגובה. נסו שוב.")
            }
            _isPostingComment.value = false
        }
    }

    fun deleteComment(articleId: String, commentId: String) {
        if (!isNetworkAvailable()) {
            _statusBanner.value = "אין חיבור לרשת למחיקת התגובה."
            return
        }
        viewModelScope.launch {
            val res = repository.deleteComment(articleId, commentId)
            res.onSuccess {
                val current = commentsCache[articleId]
                if (current != null) {
                    val filtered = current.comments.filterNot { it.id == commentId }
                    val newCount = (current.totalCount - 1).coerceAtLeast(filtered.size)
                    val updated = current.copy(comments = filtered, totalCount = newCount)
                    commentsCache[articleId] = updated
                    if (activeCommentArticleId == articleId) {
                        _commentsState.value = DataState.Success(filtered)
                        _commentsCount.value = newCount
                    }
                } else if (activeCommentArticleId == articleId) {
                    val visible = (_commentsState.value as? DataState.Success)?.data
                    if (visible != null) {
                        val filtered = visible.filterNot { it.id == commentId }
                        _commentsState.value = DataState.Success(filtered)
                        _commentsCount.value = (_commentsCount.value - 1).coerceAtLeast(filtered.size)
                    }
                }
                _statusBanner.value = "התגובה נמחקה."
            }.onFailure {
                _statusBanner.value = "לא ניתן למחוק את התגובה. נסו שוב."
            }
        }
    }

    fun isArticleSaved(article: NewsArticle): Boolean {
        val list = (_favoritesState.value as? DataState.Success)?.data.orEmpty()
        return list.any { it.title == article.title }
    }

    fun saveArticle(article: NewsArticle) {
        val uid = auth.currentUser?.uid ?: return
        if (isArticleSaved(article)) {
            _statusBanner.value = "הכתבה כבר נמצאת בשמורים."
            return
        }
        val contentToSave = buildString {
            appendLine(article.summary)
            if (article.bodyMarkdown.isNotBlank()) {
                appendLine()
                appendLine(article.bodyMarkdown)
            }
            if (article.simplyExplainedMarkdown.isNotBlank()) {
                appendLine()
                appendLine("### הסבר בפשטות")
                appendLine(article.simplyExplainedMarkdown)
            }
        }
        viewModelScope.launch {
            val result = repository.saveFavorite(
                userId = uid,
                title = article.title,
                content = contentToSave,
                section = article.categoryEnum.id,
                sources = listOfNotNull(article.sourceUrl.takeIf { it.startsWith("https://") }),
            )
            _statusBanner.value = if (result.isSuccess) {
                "הכתבה נשמרה."
            } else {
                "לא הצלחנו לשמור את הכתבה. נסו שוב בעוד רגע."
            }
        }
    }

    fun deleteFavorite(favoriteId: String) {
        val uid = auth.currentUser?.uid ?: return
        viewModelScope.launch {
            val result = repository.deleteFavorite(uid, favoriteId)
            if (result.isFailure) {
                _statusBanner.value = "לא הצלחנו להסיר את הכתבה. נסו שוב בעוד רגע."
            }
        }
    }

    // ---- Preferences & FCM Topics ----

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch { prefs.setThemeMode(mode) }
    }

    fun setTextScale(option: TextScaleOption) {
        viewModelScope.launch { prefs.setTextScale(option) }
    }

    fun toggleInterest(interestId: String) {
        viewModelScope.launch { prefs.toggleInterest(interestId) }
    }

    fun completeInterestOnboarding(interests: Set<String>) {
        viewModelScope.launch { prefs.completeInterestOnboarding(interests) }
    }

    fun setNewsTopicEnabled(enabled: Boolean) {
        viewModelScope.launch {
            prefs.setNewsTopicEnabled(enabled)
            syncFcmTopics(
                newsEnabled = enabled,
                wonderEnabled = notificationSettings.value.wonderTopicEnabled,
            )
        }
    }

    fun setMorningDigestEnabled(enabled: Boolean) {
        viewModelScope.launch { prefs.setMorningDigestEnabled(enabled) }
    }

    fun setWonderTopicEnabled(enabled: Boolean) {
        viewModelScope.launch {
            prefs.setWonderTopicEnabled(enabled)
            syncFcmTopics(
                newsEnabled = notificationSettings.value.newsTopicEnabled,
                wonderEnabled = enabled,
            )
        }
    }

    fun setImportantOnlyNotifications(enabled: Boolean) {
        viewModelScope.launch {
            prefs.setImportantOnlyNotifications(enabled)
            _statusBanner.value = if (enabled) {
                "מופעל: התראות על חידושים ומודלים חשובים בלבד."
            } else {
                "מופעל: כל העדכונים לפי ההעדפות שלך."
            }
        }
    }

    fun pauseNotificationsForOneHour() {
        viewModelScope.launch {
            prefs.pauseNotificationsForOneHour()
            _statusBanner.value = "ההתראות הושהו לשעה. הכתבות ממשיכות להתעדכן באפליקציה."
        }
    }

    fun pauseNotificationsUntilTomorrowMorning() {
        viewModelScope.launch {
            prefs.pauseNotificationsUntilTomorrowMorning()
            _statusBanner.value = "ההתראות הושהו עד מחר ב-08:00."
        }
    }

    fun turnOffNotificationsUntilReenabled() {
        viewModelScope.launch {
            prefs.turnOffNotificationsUntilReenabled()
            _statusBanner.value = "ההתראות כובו עד שתדליק מחדש."
        }
    }

    fun resumeAllNotifications() {
        viewModelScope.launch {
            prefs.resumeAllNotifications()
            _statusBanner.value = "ההתראות הופעלו מחדש."
        }
    }

    fun setDailyLimit(limit: Int) {
        viewModelScope.launch { prefs.setDailyLimit(limit) }
    }

    fun setQuietHoursEnabled(enabled: Boolean) {
        viewModelScope.launch { prefs.setQuietHoursEnabled(enabled) }
    }

    fun setQuietStartTime(hour: Int, minute: Int) {
        viewModelScope.launch { prefs.setQuietStartTime(hour, minute) }
    }

    fun setQuietEndTime(hour: Int, minute: Int) {
        viewModelScope.launch { prefs.setQuietEndTime(hour, minute) }
    }

    fun setShabbatQuietEnabled(enabled: Boolean) {
        viewModelScope.launch { prefs.setShabbatQuietEnabled(enabled) }
    }

    fun markPermissionPromptShown() {
        viewModelScope.launch { prefs.markPermissionPromptShown() }
    }

    fun clearStatusBanner() {
        _statusBanner.value = null
    }

    private fun isNetworkAvailable(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }
}
