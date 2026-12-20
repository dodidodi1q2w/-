package com.example.viewmodel

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.ALL_INTEREST_IDS
import com.example.data.ADMIN_EMAIL
import com.example.data.ARTICLES_PAGE_SIZE
import com.example.data.AiPulseRepository
import com.example.data.ArticleComment
import com.example.data.COMMENTS_PAGE_SIZE
import com.example.data.FavoriteItem
import com.example.data.LocalArticleCache
import com.example.data.NewsArticle
import com.example.data.NewsCategory
import com.example.data.NotificationSettings
import com.example.data.PreferencesManager
import com.example.data.ReaderInterest
import com.example.data.ReadingProgressState
import com.example.data.ServerHealth
import com.example.data.TermExplanation
import com.example.data.TextScaleOption
import com.example.data.ThemeMode
import com.example.data.UserProfile
import com.example.notifications.ensureNotificationChannels
import com.example.notifications.syncFcmTopics
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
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
 * - Paginates Firestore `/articles` strictly 20 items at a time using `startAfter(publishedAtMs)`.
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
    private var activeUserId: String? = null

    private var rawArticles: List<NewsArticle> = emptyList()
    private var hiddenIds: Set<String> = emptySet()
    private var lastCursorMs: Long? = null
    private var lastSyncedAtMs: Long = 0L

    val themeMode: StateFlow<ThemeMode> = prefs.themeModeFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ThemeMode.AUTO)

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

    private val _selectedCategory = MutableStateFlow(NewsCategory.ALL)
    val selectedCategory: StateFlow<NewsCategory> = _selectedCategory.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _selectedArticle = MutableStateFlow<NewsArticle?>(null)
    val selectedArticle: StateFlow<NewsArticle?> = _selectedArticle.asStateFlow()

    private val _favoritesState = MutableStateFlow<DataState<List<FavoriteItem>>>(DataState.Loading)
    val favoritesState: StateFlow<DataState<List<FavoriteItem>>> = _favoritesState.asStateFlow()

    private val _adminUsersState = MutableStateFlow<DataState<List<UserProfile>>>(DataState.Loading)
    val adminUsersState: StateFlow<DataState<List<UserProfile>>> = _adminUsersState.asStateFlow()

    private val _serverHealthState = MutableStateFlow<DataState<ServerHealth?>>(DataState.Loading)
    val serverHealthState: StateFlow<DataState<ServerHealth?>> = _serverHealthState.asStateFlow()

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

    val filteredArticles: StateFlow<List<NewsArticle>> = combine(
        _articlesState,
        _selectedCategory,
        selectedInterests,
        _searchQuery,
    ) { state, category, interests, rawQuery ->
        val list = (state as? DataState.Success)?.data.orEmpty()
        val byCategory = if (category != NewsCategory.ALL) {
            list.filter { it.categoryEnum == category }
        } else {
            val preferredCategories = ReaderInterest.entries
                .filter { it.id in interests }
                .flatMap { it.mappedCategories }
                .toSet()
            if (preferredCategories.isEmpty() || preferredCategories.size >= 5) {
                list
            } else {
                list.sortedByDescending { article ->
                    val matchesInterest = if (article.categoryEnum.id in preferredCategories) 1 else 0
                    matchesInterest * 100 + article.importance
                }
            }
        }
        val query = rawQuery.trim().lowercase()
        if (query.isEmpty()) {
            byCategory
        } else {
            byCategory.filter { a ->
                a.title.lowercase().contains(query) ||
                    a.summary.lowercase().contains(query) ||
                    a.sourceName.lowercase().contains(query) ||
                    a.categoryEnum.labelHebrew.lowercase().contains(query)
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val dailyBriefingArticles: StateFlow<List<NewsArticle>> = _articlesState.map { state ->
        val list = (state as? DataState.Success)?.data.orEmpty()
        val todayMs = System.currentTimeMillis() - 24L * 60L * 60L * 1000L
        val fresh = list.filter { it.publishedAtMs >= todayMs }
        val pool = if (fresh.size >= 3) fresh else list
        pool.sortedWith(
            compareByDescending<NewsArticle> { it.importance }
                .thenByDescending { it.publishedAtMs }
        ).take(3)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val breakingHeadlines: StateFlow<List<NewsArticle>> = _articlesState.map { state ->
        val list = (state as? DataState.Success)?.data.orEmpty()
        val urgent = list.filter { it.isBreaking }
        (if (urgent.isNotEmpty()) urgent else list).take(6)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val mostReadArticles: StateFlow<List<NewsArticle>> = _articlesState.map { state ->
        val list = (state as? DataState.Success)?.data.orEmpty()
        list.sortedWith(compareByDescending<NewsArticle> { it.importance }.thenByDescending { it.publishedAtMs })
            .take(5)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val longReadArticles: StateFlow<List<NewsArticle>> = _articlesState.map { state ->
        val list = (state as? DataState.Success)?.data.orEmpty()
        val deep = list.filter { it.readTimeMinutes >= 3 || it.bodyMarkdown.length >= 600 }
        (if (deep.isNotEmpty()) deep else list).take(4)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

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
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    init {
        ensureNotificationChannels(context)
        viewModelScope.launch {
            val snapshot = prefs.readSnapshotSettings()
            syncFcmTopics(
                newsEnabled = snapshot.newsTopicEnabled,
                wonderEnabled = snapshot.wonderTopicEnabled,
            )
        }
    }

    fun attachUserSession() {
        val user = auth.currentUser ?: return
        val uid = user.uid
        if (activeUserId == uid && _articlesState.value is DataState.Success) {
            maybeSyncUserProfile(force = false)
            return
        }
        activeUserId = uid

        maybeSyncUserProfile(force = false)
        loadInitialArticlesCacheFirst()

        favoritesListenerJob?.cancel()
        favoritesListenerJob = viewModelScope.launch {
            _favoritesState.value = DataState.Loading
            repository.observeFavorites(uid)
                .catch { e ->
                    _favoritesState.value = DataState.Error(
                        "לא הצלחנו לטעון את הכתבות השמורות. נסו שוב בעוד רגע."
                    )
                    Log.w("AiPulseVM", "observeFavorites error", e)
                }
                .collect { items ->
                    _favoritesState.value = DataState.Success(items)
                }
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

    private fun publishVisibleArticles() {
        val visible = rawArticles
            .filter { it.id !in hiddenIds }
            .sortedByDescending { it.publishedAtMs }
        _articlesState.value = DataState.Success(visible)
        _lastUpdatedLabel.value = formatUpdateTime(lastSyncedAtMs)
    }

    private fun loadInitialArticlesCacheFirst() {
        viewModelScope.launch {
            val cached = cache.load()
            rawArticles = cached.articles
            hiddenIds = cached.hiddenIds
            lastSyncedAtMs = cached.lastSyncedAtMs
            lastCursorMs = rawArticles.minOfOrNull { it.publishedAtMs }

            if (cached.recoveredFromCorrupt) {
                _statusBanner.value = "המטמון המקומי שוחזר אוטומטית. נטענות כתבות מעודכנות."
            }

            if (rawArticles.isNotEmpty()) {
                publishVisibleArticles()
            } else {
                _articlesState.value = DataState.Loading
            }

            val lastFetch = prefs.readLastFeedFetchMs()
            val isStale = System.currentTimeMillis() - lastFetch >= CACHE_STALE_MS
            if (cached.recoveredFromCorrupt || rawArticles.isEmpty() || isStale) {
                fetchFirstPageFromCloud(showRefreshSpinner = false)
            }
        }
    }

    fun refreshArticles() {
        if (!isNetworkAvailable()) {
            _isRefreshing.value = false
            _statusBanner.value = "אין חיבור לרשת כרגע. מוצגות כתבות שמורות מהמכשיר."
            return
        }
        fetchFirstPageFromCloud(showRefreshSpinner = true)
    }

    private fun fetchFirstPageFromCloud(showRefreshSpinner: Boolean) {
        viewModelScope.launch {
            if (showRefreshSpinner) _isRefreshing.value = true
            val res = repository.fetchLatestArticlesPage(pageSize = ARTICLES_PAGE_SIZE)
            res.onSuccess { page ->
                val merged = (page.articles + rawArticles)
                    .distinctBy { it.id }
                    .sortedByDescending { it.publishedAtMs }
                lastSyncedAtMs = System.currentTimeMillis()
                rawArticles = cache.save(merged, hiddenIds, lastSyncedAtMs)
                lastCursorMs = rawArticles.minOfOrNull { it.publishedAtMs }
                _hasMoreArticles.value = page.hasMore
                prefs.markFeedFetched(lastSyncedAtMs)
                publishVisibleArticles()
            }.onFailure {
                if (rawArticles.isEmpty()) {
                    _articlesState.value = DataState.Error(
                        if (!isNetworkAvailable()) {
                            "אין חיבור לרשת כרגע. בדקו את החיבור ונסו שוב."
                        } else {
                            "לא הצלחנו לטעון את הכתבות. נסו שוב בעוד רגע."
                        }
                    )
                } else {
                    _statusBanner.value = "לא הצלחנו לרענן כרגע. מוצגות כתבות שמורות מהמכשיר."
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
                val merged = (rawArticles + trulyNew)
                    .distinctBy { it.id }
                    .sortedByDescending { it.publishedAtMs }
                rawArticles = cache.save(merged, hiddenIds, lastSyncedAtMs)
                val nextCursor = page.lastPublishedAtMs ?: rawArticles.minOfOrNull { it.publishedAtMs }
                val stuckCursor = nextCursor == cursor && trulyNew.isEmpty()
                lastCursorMs = nextCursor
                _hasMoreArticles.value = page.hasMore && trulyNew.isNotEmpty() && !stuckCursor
                publishVisibleArticles()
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
            cache.save(rawArticles, hiddenIds, lastSyncedAtMs)
            _lastHiddenArticleId.value = articleId
            publishVisibleArticles()
        }
    }

    fun undoHideLastArticle() {
        val id = _lastHiddenArticleId.value ?: return
        viewModelScope.launch {
            hiddenIds = hiddenIds - id
            cache.save(rawArticles, hiddenIds, lastSyncedAtMs)
            _lastHiddenArticleId.value = null
            publishVisibleArticles()
        }
    }

    fun clearLastHiddenMarker() {
        _lastHiddenArticleId.value = null
    }

    fun clearAllDeviceArticles() {
        viewModelScope.launch {
            cache.clearAll()
            rawArticles = emptyList()
            hiddenIds = emptySet()
            lastCursorMs = null
            lastSyncedAtMs = 0L
            _hasMoreArticles.value = true
            _lastUpdatedLabel.value = ""
            prefs.markFeedFetched(0L)
            _articlesState.value = DataState.Success(emptyList())
            _statusBanner.value = "מטמון הכתבות במכשיר נוקה. אפשר למשוך למטה כדי לטעון מחדש."
        }
    }

    // ---- Admin Users Directory (d0527102665@gmail.com only) ----

    fun loadAdminUsers() {
        val email = auth.currentUser?.email
        if (!email.equals(ADMIN_EMAIL, ignoreCase = true)) {
            val msg = "אין הרשאת מנהל לצפייה במסך זה."
            _adminUsersState.value = DataState.Error(msg)
            _serverHealthState.value = DataState.Error(msg)
            return
        }
        viewModelScope.launch {
            _adminUsersState.value = DataState.Loading
            _serverHealthState.value = DataState.Loading

            val healthJob = launch {
                val hRes = repository.fetchServerHealthForAdmin()
                hRes.onSuccess { h ->
                    _serverHealthState.value = DataState.Success(h)
                }.onFailure { err ->
                    _serverHealthState.value = DataState.Error(
                        err.localizedMessage ?: "לא הצלחנו לטעון את מצב השרת."
                    )
                }
            }

            val res = repository.fetchAllUsersForAdmin()
            res.onSuccess { list ->
                _adminUsersState.value = DataState.Success(list)
            }.onFailure { err ->
                _adminUsersState.value = DataState.Error(
                    err.localizedMessage ?: "לא הצלחנו לטעון את רשימת המשתמשים. ודאו שכללי האבטחה פורסמו."
                )
            }
            healthJob.join()
        }
    }

    fun detachUserSession() {
        favoritesListenerJob?.cancel()
        favoritesListenerJob = null
        commentsFetchJob?.cancel()
        commentsFetchJob = null
        activeUserId = null
        activeCommentArticleId = null
        commentsCache.clear()
        _favoritesState.value = DataState.Loading
        _adminUsersState.value = DataState.Loading
        _serverHealthState.value = DataState.Loading
        _commentsState.value = DataState.Loading
        _commentsCount.value = 0
        _commentsHasMore.value = false
        _selectedArticle.value = null
        _selectedCategory.value = NewsCategory.ALL
        _searchQuery.value = ""
        _statusBanner.value = null
        _lastHiddenArticleId.value = null
    }

    fun selectCategory(category: NewsCategory) {
        _selectedCategory.value = category
    }

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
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
        viewModelScope.launch {
            val res = repository.fetchArticleById(articleId)
            res.getOrNull()?.let { openArticle(it) }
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
                    val existingIds = current.comments.map { it.id }.toSet()
                    val trulyNew = page.comments.filter { it.id !in existingIds }
                    val merged = (current.comments + trulyNew).distinctBy { it.id }
                    val hasMoreNext = page.hasMore && trulyNew.isNotEmpty() && page.lastSnapshot != cursor
                    val updatedEntry = current.copy(
                        comments = merged,
                        lastSnapshot = page.lastSnapshot ?: current.lastSnapshot,
                        hasMore = hasMoreNext,
                        totalCount = maxOf(current.totalCount, merged.size),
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
                _statusBanner.value = err.localizedMessage ?: "לא הצלחנו לפרסם את התגובה. נסו שוב."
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
                val current = commentsCache[articleId] ?: return@onSuccess
                val filtered = current.comments.filterNot { it.id == commentId }
                val newCount = (current.totalCount - 1).coerceAtLeast(filtered.size)
                val updated = current.copy(comments = filtered, totalCount = newCount)
                commentsCache[articleId] = updated
                if (activeCommentArticleId == articleId) {
                    _commentsState.value = DataState.Success(filtered)
                    _commentsCount.value = newCount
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
