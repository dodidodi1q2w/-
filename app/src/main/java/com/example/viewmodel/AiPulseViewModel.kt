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
import com.example.data.isVerifiedAdmin
import com.example.data.ARTICLES_PAGE_SIZE
import com.example.data.AdminAiRequest
import com.example.data.AdminAiChat
import com.example.data.AdminAiChatMessage
import com.example.data.AdminAiMemory
import com.example.data.AdminAiStreamClient
import com.example.data.AdminAiStreamEvent
import com.example.data.AdminAiStreamException
import com.example.data.AdminAiStreamPreparation
import com.example.data.AdminSuggestedAction
import com.example.data.isAdminAiInstantConfigured
import com.example.data.selectAdminAiHistory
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
import com.example.data.FollowPreferences
import com.example.data.LocalNewsletterState
import com.example.data.MAX_FOLLOW_KEYWORDS
import com.example.data.NewsletterSubscribeOutcome
import com.example.data.articleMatchesFollow
import com.example.data.isValidNewsletterEmail
import com.example.data.normalizeNewsletterEmail
import com.example.data.sanitizeDigestLength
import com.example.data.sanitizeFollowKeywords
import com.example.data.sanitizeNewsletterTopics
import com.example.data.toggleNewsletterTopic
import com.example.data.NotificationSettings
import com.example.data.ReaderSettings
import com.example.data.CardDensity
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
import com.google.firebase.Timestamp
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestoreException
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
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
import kotlinx.coroutines.withTimeoutOrNull
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

sealed interface DataState<out T> {
    data object Loading : DataState<Nothing>
    data class Success<T>(val data: T) : DataState<T>
    data class Error(val message: String) : DataState<Nothing>
}

sealed interface NewsletterUiState {
    data object Idle : NewsletterUiState
    data object Loading : NewsletterUiState

    /** New pending signup created; confirmation email still has to be clicked. */
    data object Success : NewsletterUiState
    data object AlreadyRegistered : NewsletterUiState
    data class Error(val message: String) : NewsletterUiState
}

enum class NewsletterProfileStatus {
    /** Not known on this device and no verified account to check with. */
    UNKNOWN,
    NOT_REGISTERED,
    PENDING,
    SUBSCRIBED,
    UNSUBSCRIBED,
}

enum class NewsletterProfileSource {
    NONE,

    /** Checked against the verified Google account's own document. */
    VERIFIED_ACCOUNT,

    /** Last status known on this device (signed up here). */
    THIS_DEVICE,
}

/**
 * What the settings/profile area shows about the Thursday newsletter.
 * Never carries the unsubscribe token.
 */
data class NewsletterProfileUiState(
    val status: NewsletterProfileStatus = NewsletterProfileStatus.UNKNOWN,
    val email: String? = null,
    val source: NewsletterProfileSource = NewsletterProfileSource.NONE,
    val topics: List<String> = listOf("all"),
    val digestLength: String = "short",
    /** True when this device/account may manage the existing document. */
    val canManage: Boolean = false,
    val isBusy: Boolean = false,
    val message: String? = null,
)

/** Live state of one instant (streaming) admin-AI answer. */
data class AdminAiStreamUiState(
    val isStreaming: Boolean = false,
    val chatId: String? = null,
    /** Answer text received so far, before it is saved to Firestore. */
    val partialText: String = "",
    /**
     * The question being answered, shown until history is saved (the saved
     * message then appears in the chat list). Empty on retry, where the
     * original question is already in the list.
     */
    val pendingQuestion: String = "",
    /** Suggested management action; runs only after explicit admin approval. */
    val suggestion: AdminSuggestedAction? = null,
    val errorMessage: String? = null,
    val stopped: Boolean = false,
    /** The exact user message to retry (same messageId/requestId, no duplicate). */
    val retryUserMessage: AdminAiChatMessage? = null,
)

/**
 * Shown when the instant Worker endpoint is not connected yet: the admin
 * explicitly chooses whether to send through the existing Firestore queue.
 */
data class AdminAiQueueOffer(
    val question: String,
    val articleTitle: String = "",
)

data class GlossaryEntry(
    val term: String,
    val simple: String,
    val articleTitle: String,
    val sourceName: String,
)

private const val LAST_SEEN_THROTTLE_MS = 30L * 60L * 1000L // 30 minutes
private const val CACHE_STALE_MS = 3L * 60L * 1000L         // 3 minutes: entry refreshes sooner, lead changes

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
    private var guestFavoritesJob: Job? = null
    private var adminAiListenerJob: Job? = null
    private var adminAiChatsListenerJob: Job? = null
    private var adminAiMessagesListenerJob: Job? = null
    private var adminAiMemoryListenerJob: Job? = null
    private var firstPageFetchJob: Job? = null
    private var cacheLoadJob: Job? = null
    private var userSyncJob: Job? = null
    private var cloudPreferencesSaveJob: Job? = null
    private var cloudReadingSaveJob: Job? = null
    private var newsletterFollowSyncJob: Job? = null
    private var newsletterProfileJob: Job? = null
    private var adminLoadJob: Job? = null
    private var lastAdminLoadMs: Long = 0L
    private val savingArticleTitles = mutableSetOf<String>()
    private var syncedUserId: String? = null
    private var activeUserId: String? = null
    private var cacheLoadCompleted = false
    private var userRequestedNewAdminAiChat = false
    // Same draft + same chat retry reuses one submission id (no duplicate requests).
    private var pendingAdminAiSubmissionKey: String? = null
    private var pendingAdminAiSubmissionId: String? = null
    private var adminAiStreamJob: Job? = null
    private val adminAiStreamClient = AdminAiStreamClient()
    @Volatile private var adminAiStopRequested = false
    private var pendingQueueArticle: NewsArticle? = null
    private var pendingQueueOnSubmitted: (() -> Unit)? = null

    private var rawArticles: List<NewsArticle> = emptyList()
    private var hiddenIds: Set<String> = emptySet()
    private var lastCursorMs: Long? = null
    private var lastSyncedAtMs: Long = 0L
    private var visitRotatedThisSession = false
    private var backgroundedAtMs: Long = 0L
    private var networkCallbackRegistered = false

    private val _isOffline = MutableStateFlow(!isNetworkAvailable())
    val isOffline: StateFlow<Boolean> = _isOffline.asStateFlow()

    /** True once, for guests too, until the prompt was shown/dismissed. */
    private val _notificationPermissionPromptNeeded = MutableStateFlow(false)
    val notificationPermissionPromptNeeded: StateFlow<Boolean> =
        _notificationPermissionPromptNeeded.asStateFlow()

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

    val readerSettings: StateFlow<ReaderSettings> = prefs.readerSettingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ReaderSettings())
    fun setCardDensity(v: CardDensity)=viewModelScope.launch{prefs.setCardDensity(v)}
    fun setShowImages(v:Boolean)=viewModelScope.launch{prefs.setShowImages(v)}
    fun setOpenLastScreen(v:Boolean)=viewModelScope.launch{prefs.setOpenLastScreen(v)}
    fun setLastTabRoute(v:String)=viewModelScope.launch{prefs.setLastTabRoute(v)}
    fun toggleHiddenCategory(id:String)=viewModelScope.launch{prefs.toggleHiddenCategory(id)}
    fun setBlockedWords(words:List<String>)=viewModelScope.launch{prefs.setBlockedWords(words)}
    fun setImportantOnlyReading(v:Boolean)=viewModelScope.launch{prefs.setImportantOnlyReading(v)}
    fun setPrefetchWifiOnly(v:Boolean)=viewModelScope.launch{
        prefs.setPrefetchWifiOnly(v)
        // Enforce in WorkManager now: cancel pending prefetch that carries
        // the old network constraint and re-schedule with the new one.
        val visible = (_articlesState.value as? DataState.Success)?.data.orEmpty()
        ImagePrefetchManager.applyWifiOnlySetting(context, v, visible.take(12))
    }
    fun setDataSaver(v:Boolean)=viewModelScope.launch{prefs.setDataSaver(v)}
    fun resetReaderPreferences()=viewModelScope.launch{
        prefs.resetReaderPreferences()
        // Reset restores the Wi-Fi-only default (true); enforce it too.
        val visible = (_articlesState.value as? DataState.Success)?.data.orEmpty()
        ImagePrefetchManager.applyWifiOnlySetting(context, true, visible.take(12))
        _statusBanner.value="ההעדפות אופסו."
    }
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

    // True only for the current opening when it came from a related-article
    // tap at the bottom of the reader: that opening always starts at the top,
    // ignoring any saved reading position. Feed/resume openings keep it false.
    private val _selectedArticleStartsFromTop = MutableStateFlow(false)
    val selectedArticleStartsFromTop: StateFlow<Boolean> =
        _selectedArticleStartsFromTop.asStateFlow()

    private val _newsletterState = MutableStateFlow<NewsletterUiState>(NewsletterUiState.Idle)
    val newsletterState: StateFlow<NewsletterUiState> = _newsletterState.asStateFlow()

    private val _newsletterProfile = MutableStateFlow(NewsletterProfileUiState())
    val newsletterProfile: StateFlow<NewsletterProfileUiState> =
        _newsletterProfile.asStateFlow()

    val followPreferences: StateFlow<FollowPreferences> = prefs.followPreferencesFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), FollowPreferences())

    val newsletterDraftTopics: StateFlow<List<String>> = prefs.newsletterDraftTopicsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), listOf("all"))

    val newsletterDraftDigest: StateFlow<String> = prefs.newsletterDraftDigestFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "short")

    /** Loaded articles matching the follow list; the rest of the feed is untouched. */
    val followedArticles: StateFlow<List<NewsArticle>> = combine(
        _articlesState,
        followPreferences,
    ) { state, follows ->
        if (!follows.hasAny) {
            emptyList()
        } else {
            val list = (state as? DataState.Success)?.data.orEmpty()
            list.filter { articleMatchesFollow(it, follows) }
                .sortedByDescending { it.publishedAtMs }
        }
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val followedArticleIds: StateFlow<Set<String>> = followedArticles
        .map { list -> list.map { it.id }.toSet() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())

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

    private val _adminAiStreamState = MutableStateFlow(AdminAiStreamUiState())
    val adminAiStreamState: StateFlow<AdminAiStreamUiState> = _adminAiStreamState.asStateFlow()

    private val _adminAiQueueOffer = MutableStateFlow<AdminAiQueueOffer?>(null)
    val adminAiQueueOffer: StateFlow<AdminAiQueueOffer?> = _adminAiQueueOffer.asStateFlow()

    /** False until the Worker URL is pasted into ADMIN_AI_ENDPOINT_URL. */
    val adminAiInstantConfigured: Boolean = isAdminAiInstantConfigured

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
        readerSettings,
    ) { state, category, rawQuery, filters, reader ->
        val list = (state as? DataState.Success)?.data.orEmpty().filter { a ->
            a.category !in reader.hiddenCategories &&
            (!reader.importantOnlyReading || a.importance >= 8 || a.isBreaking) &&
            reader.blockedWords.none { w -> (a.title+" "+a.summary).contains(w, ignoreCase=true) }
        }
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
        refreshNewsletterProfile()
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
            // Sync the Wi-Fi-only prefetch toggle into WorkManager: fixes
            // work enqueued by older versions / before the toggle existed,
            // and the periodic job MainActivity scheduled from the mirror.
            runCatching {
                val wifiOnly = prefs.readPrefetchWifiOnly()
                val visible = (_articlesState.value as? DataState.Success)
                    ?.data.orEmpty()
                ImagePrefetchManager.applyWifiOnlySetting(
                    context, wifiOnly, visible.take(12),
                )
            }
            val snapshot = prefs.readSnapshotSettings()
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU &&
                !snapshot.permissionPromptShown &&
                androidx.core.content.ContextCompat.checkSelfPermission(
                    context,
                    android.Manifest.permission.POST_NOTIFICATIONS,
                ) != android.content.pm.PackageManager.PERMISSION_GRANTED
            ) {
                _notificationPermissionPromptNeeded.value = true
            }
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
        if (backgroundedAtMs > 0L && now - backgroundedAtMs >= 5L * 60L * 1000L) {
            viewModelScope.launch {
                val prev = prefs.readAndRotateLastVisitMs(now)
                if (prev > 0L) _previousVisitAtMs.value = prev
            }
            backgroundedAtMs = 0L
            if (!offlineNow) {
                fetchFirstPageFromCloud(showRefreshSpinner = false)
            }
        } else {
            backgroundedAtMs = 0L
        }
    }

    fun attachUserSession() {
        val user = auth.currentUser ?: return
        val uid = user.uid
        guestFavoritesJob?.cancel()
        guestFavoritesJob = null
        _isOffline.value = !isNetworkAvailable()
        if (activeUserId == uid && _articlesState.value is DataState.Success) {
            refreshNewsletterProfile()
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
        syncUserData(uid)
        refreshNewsletterProfile()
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
        if (user.isVerifiedAdmin()) {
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
                        if (chats.isEmpty()) return@collect
                        val selected = _selectedAdminAiChatId.value
                        val selectedMissing = selected != null && chats.none { it.id == selected }
                        val shouldAutoSelectInitial = selected == null && !userRequestedNewAdminAiChat
                        if (selectedMissing || shouldAutoSelectInitial) {
                            selectAdminAiChat(chats.first().id)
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
            cancelAdminAiStreamForSessionEnd()
        }
    }

    /**
     * Guest mode: feed, articles and reading comments work with no account.
     * Articles/comments repository calls never required a uid; only the
     * blocking Auth screen and the attach-only feed load kept guests out.
     * Favorites fall back to the device-only list. Admin data/listeners are
     * cleared, but the current article, search and comments stay untouched
     * so signing out mid-read does not kick the reader out of the article.
     */
    fun enterGuestMode() {
        if (auth.currentUser != null) return
        // Back to guest: cloud data is left exactly as it is, nothing deleted.
        userSyncJob?.cancel()
        userSyncJob = null
        cloudPreferencesSaveJob?.cancel()
        cloudPreferencesSaveJob = null
        cloudReadingSaveJob?.cancel()
        cloudReadingSaveJob = null
        newsletterFollowSyncJob?.cancel()
        newsletterFollowSyncJob = null
        syncedUserId = null
        refreshNewsletterProfile()
        _isOffline.value = !isNetworkAvailable()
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
        _adminAiRequests.value = emptyList()
        _adminAiChats.value = emptyList()
        _adminAiChatMessages.value = emptyList()
        _selectedAdminAiChatId.value = null
        _adminAiSubmissionError.value = null
        _isSubmittingAdminAi.value = false
        cancelAdminAiStreamForSessionEnd()
        _adminUsersState.value = DataState.Loading
        _serverHealthState.value = DataState.Loading
        _adminReportsState.value = DataState.Loading
        activeUserId = null
        userRequestedNewAdminAiChat = false

        if (guestFavoritesJob?.isActive != true) {
            guestFavoritesJob = viewModelScope.launch {
                prefs.guestFavoritesFlow.collect { items ->
                    // A sign-in may have raced this collection; cloud
                    // favorites own the state from then on.
                    if (auth.currentUser == null) {
                        _favoritesState.value = DataState.Success(items)
                    }
                }
            }
        }
        loadInitialArticlesCacheFirst()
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
        // Already deduplicated when merged/cached; a cheap id-distinct + sort
        // here keeps cache-first paint near-instant instead of re-running the
        // O(n^2) story deduper over the whole cache on every entry.
        val visible = articles
            .filter { it.id !in hidden }
            .distinctBy { it.id.ifBlank { it.title } }
            .sortedByDescending { it.publishedAtMs }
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
                // Read the toggle from DataStore: the StateFlow may still hold
                // its default at this point in startup.
                ImagePrefetchManager.enqueueArticles(
                    context,
                    visibleCached.take(12),
                    wifiOnly = prefs.readPrefetchWifiOnly(),
                )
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
                rawArticles = merged
                lastCursorMs = rawArticles.minOfOrNull { it.publishedAtMs }
                _hasMoreArticles.value = page.hasMore
                // Paint first; rewriting the full cache JSON must not delay
                // fresh articles reaching the screen.
                publishVisibleArticles(rawArticles, hiddenIds, lastSyncedAtMs)
                val saved = withContext(Dispatchers.IO) {
                    prefs.markFeedFetched(lastSyncedAtMs)
                    cache.save(merged, hiddenIds, lastSyncedAtMs)
                }
                rawArticles = saved
                lastCursorMs = rawArticles.minOfOrNull { it.publishedAtMs }
                // Articles just arrived: prefetch their images now, not on open.
                ImagePrefetchManager.enqueueArticles(
                    context,
                    (page.articles + rawArticles).distinctBy { it.id }.take(12),
                    wifiOnly = readerSettings.value.prefetchWifiOnly,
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

        _isLoadingMore.value = true
        viewModelScope.launch {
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
                rawArticles = merged
                val nextCursor = page.lastPublishedAtMs ?: rawArticles.minOfOrNull { it.publishedAtMs }
                val stuckCursor = nextCursor == cursor && trulyNew.isEmpty()
                lastCursorMs = nextCursor
                _hasMoreArticles.value = page.hasMore && trulyNew.isNotEmpty() && !stuckCursor
                publishVisibleArticles(rawArticles, hiddenIds, lastSyncedAtMs)
                rawArticles = withContext(Dispatchers.IO) {
                    cache.save(merged, hiddenIds, lastSyncedAtMs)
                }
                lastCursorMs = page.lastPublishedAtMs
                    ?: rawArticles.minOfOrNull { it.publishedAtMs }
                if (trulyNew.isNotEmpty()) {
                    ImagePrefetchManager.enqueueArticles(
                        context,
                        trulyNew.take(12),
                        wifiOnly = readerSettings.value.prefetchWifiOnly,
                    )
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
            scheduleCloudReadingSave()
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
            scheduleCloudReadingSave()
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

    fun loadAdminUsers(force: Boolean = false) {
        if (!auth.currentUser.isVerifiedAdmin()) {
            val msg = "אין הרשאת מנהל לצפייה במסך זה."
            _adminUsersState.value = DataState.Error(msg)
            _serverHealthState.value = DataState.Error(msg)
            _adminReportsState.value = DataState.Error(msg)
            return
        }
        // Entry + refresh + check-server used to each re-read up to
        // 500 users + 50 reports. One in-flight load, 60s freshness.
        if (adminLoadJob?.isActive == true) return
        if (!force && _adminUsersState.value is DataState.Success &&
            System.currentTimeMillis() - lastAdminLoadMs < 60_000L
        ) return
        lastAdminLoadMs = System.currentTimeMillis()
        adminLoadJob = viewModelScope.launch {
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
        _isSubmittingReport.value = true
        viewModelScope.launch {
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
        userSyncJob?.cancel()
        userSyncJob = null
        cloudPreferencesSaveJob?.cancel()
        cloudPreferencesSaveJob = null
        cloudReadingSaveJob?.cancel()
        cloudReadingSaveJob = null
        newsletterFollowSyncJob?.cancel()
        newsletterFollowSyncJob = null
        syncedUserId = null
        guestFavoritesJob?.cancel()
        guestFavoritesJob = null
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
        cancelAdminAiStreamForSessionEnd()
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

    /**
     * Entry point for every admin-AI question (general chat + article dialog).
     * With a configured Worker endpoint the answer streams instantly and no
     * adminAiRequests document is created. Without one, nothing is sent
     * silently: the UI shows "התשובה המיידית עוד לא חוברה" and the admin
     * explicitly chooses the existing queue via [confirmAdminAiQueueFallback].
     */
    fun askAdminAi(
        question: String,
        article: NewsArticle? = null,
        onSubmitted: (() -> Unit)? = null,
    ) {
        val clean = question.trim()
        if (clean.isEmpty() || _isSubmittingAdminAi.value) return
        if (!auth.currentUser.isVerifiedAdmin()) {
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
        if (!adminAiInstantConfigured) {
            pendingQueueArticle = article
            pendingQueueOnSubmitted = onSubmitted
            _adminAiQueueOffer.value = AdminAiQueueOffer(
                question = clean,
                articleTitle = article?.title.orEmpty(),
            )
            return
        }
        streamAdminAiQuestion(clean, article, onSubmitted, existingUserMessage = null)
    }

    /** Admin explicitly chose the existing Firestore/Actions queue. */
    fun confirmAdminAiQueueFallback() {
        val offer = _adminAiQueueOffer.value ?: return
        val article = pendingQueueArticle
        val onSubmitted = pendingQueueOnSubmitted
        _adminAiQueueOffer.value = null
        pendingQueueArticle = null
        pendingQueueOnSubmitted = null
        askAdminAiViaQueue(offer.question, article, onSubmitted)
    }

    fun dismissAdminAiQueueOffer() {
        _adminAiQueueOffer.value = null
        pendingQueueArticle = null
        pendingQueueOnSubmitted = null
    }

    /** Stop button: disconnects the stream; the partial answer is saved as stopped. */
    fun stopAdminAiStream() {
        if (!_adminAiStreamState.value.isStreaming) return
        adminAiStopRequested = true
        adminAiStreamClient.cancel()
        adminAiStreamJob?.cancel()
    }

    private fun cancelAdminAiStreamForSessionEnd() {
        adminAiStopRequested = true
        adminAiStreamClient.cancel()
        adminAiStreamJob?.cancel()
        adminAiStreamJob = null
        _adminAiStreamState.value = AdminAiStreamUiState()
        _adminAiQueueOffer.value = null
        pendingQueueArticle = null
        pendingQueueOnSubmitted = null
    }

    private fun streamAdminAiQuestion(
        question: String,
        article: NewsArticle?,
        onSubmitted: (() -> Unit)?,
        existingUserMessage: AdminAiChatMessage?,
    ) {
        if (_isSubmittingAdminAi.value) return
        val selectedChat = _adminAiChats.value
            .firstOrNull { it.id == _selectedAdminAiChatId.value }
        // An article question continues that article's chat, or starts a new
        // chat carrying the article context; a general question continues the
        // selected chat (whose saved article context, if any, is resent).
        val chatIdForQuestion = when {
            existingUserMessage != null -> _selectedAdminAiChatId.value
            article != null && selectedChat?.articleId != article.id -> null
            else -> _selectedAdminAiChatId.value
        }
        val submissionKey =
            "${chatIdForQuestion.orEmpty()}|${article?.id.orEmpty()}|${existingUserMessage?.id.orEmpty()}|$question"
        if (pendingAdminAiSubmissionKey != submissionKey) {
            pendingAdminAiSubmissionKey = submissionKey
            pendingAdminAiSubmissionId = UUID.randomUUID().toString()
        }
        val submissionId = pendingAdminAiSubmissionId ?: UUID.randomUUID().toString()

        adminAiStopRequested = false
        _isSubmittingAdminAi.value = true
        _adminAiSubmissionError.value = null
        _adminAiQueueOffer.value = null
        _adminAiStreamState.value = AdminAiStreamUiState(
            isStreaming = true,
            chatId = chatIdForQuestion,
            pendingQuestion = if (existingUserMessage == null) question else "",
        )

        val partial = StringBuilder()
        fun partialText(): String = synchronized(partial) { partial.toString() }
        var preparation: AdminAiStreamPreparation? = null
        var suggestion: AdminSuggestedAction? = null
        var sawDone = false

        // Best-effort history save AFTER the Cloudflare stream: first the
        // chat + user message, then the assistant message. Returns false on
        // any Firestore failure; the caller keeps the answer visible.
        suspend fun persistAdminAiHistory(
            prep: AdminAiStreamPreparation,
            answer: String,
            status: String,
            errorMessage: String = "",
        ): Boolean = withTimeoutOrNull(15_000L) {
            // Bounded wait: a hung Firestore write must not block the next
            // question. The write itself may still land after the timeout.
            val userSaved = repository.prepareAdminAiStreamQuestion(
                question = question,
                chatId = prep.chatId,
                article = article,
                submissionId = submissionId,
                existingUserMessage = existingUserMessage,
            )
            if (userSaved.isFailure) {
                Log.w(
                    "AiPulseVM",
                    "Admin AI history save failed (user message)",
                    userSaved.exceptionOrNull(),
                )
                return@withTimeoutOrNull false
            }
            val assistantSaved = repository.saveAdminAiAssistantMessage(
                chatId = prep.chatId,
                requestId = prep.requestId,
                content = answer,
                status = status,
                errorMessage = errorMessage,
            )
            if (assistantSaved.isFailure) {
                Log.w(
                    "AiPulseVM",
                    "Admin AI history save failed (assistant message)",
                    assistantSaved.exceptionOrNull(),
                )
            }
            assistantSaved.isSuccess
        } ?: false

        adminAiStreamJob = viewModelScope.launch {
            try {
                // Cloudflare FIRST, Firestore history after: preparation is
                // purely local (observed messages + saved article context),
                // so Firestore latency or a RESOURCE_EXHAUSTED quota can
                // never delay or block the answer. History is persisted by
                // persistAdminAiHistory() once the stream ends; if that
                // save fails the answer stays visible with a notice.
                val continuingChat = selectedChat
                    ?.takeIf { it.id == chatIdForQuestion }
                val prep = repository.buildLocalAdminAiPreparation(
                    question = question,
                    chatId = chatIdForQuestion,
                    article = article,
                    submissionId = submissionId,
                    existingUserMessage = existingUserMessage,
                    localHistory = if (continuingChat != null ||
                        existingUserMessage != null
                    ) {
                        _adminAiChatMessages.value
                    } else {
                        emptyList()
                    },
                    savedArticleId = continuingChat?.articleId.orEmpty(),
                    savedArticleContext = continuingChat?.articleContext.orEmpty(),
                )
                preparation = prep
                userRequestedNewAdminAiChat = false
                if (_selectedAdminAiChatId.value != prep.chatId) {
                    _selectedAdminAiChatId.value = prep.chatId
                    observeSelectedAdminAiChat(prep.chatId)
                }
                _adminAiStreamState.value =
                    _adminAiStreamState.value.copy(chatId = prep.chatId)
                // Clear the input now so the next question can be typed in
                // the same chat while this answer streams.
                onSubmitted?.invoke()

                val history = selectAdminAiHistory(prep.history)
                check(history.lastOrNull()?.first == "user") {
                    "היסטוריית השיחה לא תקינה לשליחה."
                }
                val allowedActions = setOf(
                    "delete_article", "delete_comment", "pause_notifications",
                    "check_server", "trigger_scan",
                )
                suspend fun runStream(token: String) {
                    adminAiStreamClient.stream(
                        idToken = token,
                        chatId = prep.chatId,
                        messages = history,
                        articleContext = prep.articleContext.takeIf { it.isNotBlank() },
                    ) { event ->
                        when (event) {
                            is AdminAiStreamEvent.Delta -> {
                                val text = synchronized(partial) {
                                    if (partial.length < 60000) {
                                        partial.append(event.text.take(60000 - partial.length))
                                    }
                                    partial.toString()
                                }
                                _adminAiStreamState.value =
                                    _adminAiStreamState.value.copy(partialText = text)
                            }
                            is AdminAiStreamEvent.Suggestion -> {
                                if (event.actionType in allowedActions) {
                                    suggestion = AdminSuggestedAction(
                                        type = event.actionType,
                                        label = event.actionLabel.take(160),
                                        articleId = event.articleId?.takeIf { it.isNotBlank() }
                                            ?: prep.articleId.takeIf { it.isNotBlank() },
                                        commentId = event.commentId?.takeIf { it.isNotBlank() },
                                    )
                                    _adminAiStreamState.value =
                                        _adminAiStreamState.value.copy(suggestion = suggestion)
                                }
                            }
                            AdminAiStreamEvent.Done -> sawDone = true
                            is AdminAiStreamEvent.Error ->
                                throw AdminAiStreamException(event.message)
                        }
                    }
                }
                var token = repository.adminAiIdToken(forceRefresh = false)
                    ?: throw AdminAiStreamException(
                        "לא הצלחנו לאמת את ההתחברות. התחברו מחדש כמנהל ונסו שוב.",
                        httpCode = 401,
                    )
                try {
                    runStream(token)
                } catch (e: AdminAiStreamException) {
                    // One silent retry with a force-refreshed token on 401,
                    // only before any answer text arrived.
                    if (e.httpCode == 401 && partialText().isEmpty() && !adminAiStopRequested) {
                        token = repository.adminAiIdToken(forceRefresh = true) ?: throw e
                        runStream(token)
                    } else {
                        throw e
                    }
                }
                if (adminAiStopRequested) throw CancellationException("stopped by admin")
                val answer = partialText()
                if (!sawDone && answer.isBlank()) {
                    throw AdminAiStreamException(
                        "התשובה נקטעה לפני שהתקבל טקסט. אפשר לנסות שוב.",
                    )
                }
                // Answer first, history second: a save failure never hides
                // or blocks the reply that already streamed in.
                val saved = persistAdminAiHistory(prep, answer, status = "done")
                pendingAdminAiSubmissionKey = null
                pendingAdminAiSubmissionId = null
                _adminAiStreamState.value = AdminAiStreamUiState(
                    chatId = prep.chatId,
                    // Keep the text visible only if saving to history failed.
                    partialText = if (saved) "" else answer,
                    pendingQuestion = if (saved || existingUserMessage != null) "" else question,
                    suggestion = suggestion,
                    errorMessage = if (saved) null else
                        "התשובה התקבלה אך לא נשמרה בהיסטוריית השיחה.",
                )
            } catch (e: CancellationException) {
                val prep = preparation
                if (adminAiStopRequested && prep != null &&
                    auth.currentUser.isVerifiedAdmin()
                ) {
                    val answer = partialText()
                    val saved = withContext(NonCancellable) {
                        persistAdminAiHistory(prep, answer, status = "stopped")
                    }
                    _adminAiStreamState.value = AdminAiStreamUiState(
                        chatId = prep.chatId,
                        partialText = if (saved) "" else answer,
                        pendingQuestion = if (saved || existingUserMessage != null) "" else question,
                        suggestion = suggestion,
                        stopped = true,
                        retryUserMessage = AdminAiChatMessage(
                            id = prep.userMessageId,
                            role = "user",
                            content = question,
                            status = "done",
                            requestId = prep.requestId,
                        ),
                    )
                }
                if (adminAiStopRequested && prep == null &&
                    auth.currentUser.isVerifiedAdmin()
                ) {
                    _adminAiStreamState.value = AdminAiStreamUiState(stopped = true)
                }
                // Not rethrown: stop/session-end already handled the outcome.
            } catch (e: Exception) {
                val message = (e as? AdminAiStreamException)?.hebrewMessage
                    ?: adminAiSubmitError(e)
                val prep = preparation
                if (prep != null) {
                    val answer = partialText()
                    val saved = persistAdminAiHistory(
                        prep, answer, status = "error", errorMessage = message,
                    )
                    _adminAiStreamState.value = AdminAiStreamUiState(
                        chatId = prep.chatId,
                        partialText = if (saved) "" else answer,
                        pendingQuestion = if (saved || existingUserMessage != null) "" else question,
                        suggestion = suggestion,
                        errorMessage = message,
                        retryUserMessage = AdminAiChatMessage(
                            id = prep.userMessageId,
                            role = "user",
                            content = question,
                            status = "done",
                            requestId = prep.requestId,
                        ),
                    )
                } else {
                    // Question was not saved yet; the draft stays in the input.
                    _adminAiSubmissionError.value = message
                    _statusBanner.value = message
                    _adminAiStreamState.value = AdminAiStreamUiState(errorMessage = message)
                }
            } finally {
                _isSubmittingAdminAi.value = false
                _adminAiStreamState.value =
                    _adminAiStreamState.value.copy(isStreaming = false)
                adminAiStreamJob = null
            }
        }
    }

    /** Existing Firestore queue -> GitHub Actions path (explicit fallback only). */
    private fun askAdminAiViaQueue(
        question: String,
        article: NewsArticle? = null,
        onSubmitted: (() -> Unit)? = null,
    ) {
        val clean = question.trim()
        if (clean.isEmpty() || _isSubmittingAdminAi.value) return
        if (!auth.currentUser.isVerifiedAdmin()) {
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

        // Same rule as the instant path: an article question must not be
        // appended to an unrelated selected chat.
        val selectedChat = _adminAiChats.value
            .firstOrNull { it.id == _selectedAdminAiChatId.value }
        val chatIdForQuestion = when {
            article != null && selectedChat?.articleId != article.id -> null
            else -> _selectedAdminAiChatId.value
        }
        val submissionKey =
            "${chatIdForQuestion.orEmpty()}|${article?.id.orEmpty()}|$clean"
        if (pendingAdminAiSubmissionKey != submissionKey) {
            pendingAdminAiSubmissionKey = submissionKey
            pendingAdminAiSubmissionId = UUID.randomUUID().toString()
        }
        val submissionId = pendingAdminAiSubmissionId ?: UUID.randomUUID().toString()
        _isSubmittingAdminAi.value = true
        viewModelScope.launch {
            _adminAiSubmissionError.value = null
            val res = repository.submitAdminAiQuestion(
                question = clean,
                chatId = chatIdForQuestion,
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
        if (_adminAiStreamState.value.isStreaming &&
            chatId != _selectedAdminAiChatId.value
        ) {
            _statusBanner.value = "התשובה עדיין נכתבת. עצרו אותה לפני מעבר לשיחה אחרת."
            return
        }
        if (!_adminAiStreamState.value.isStreaming) {
            _adminAiStreamState.value = AdminAiStreamUiState(chatId = chatId)
        }
        if (chatId == null) {
            userRequestedNewAdminAiChat = true
            _selectedAdminAiChatId.value = null
            observeSelectedAdminAiChat(null)
            return
        }
        // A just-created chat may not be in the listener list yet; selecting
        // it must still observe its messages instead of clearing selection.
        userRequestedNewAdminAiChat = false
        if (chatId == _selectedAdminAiChatId.value && adminAiMessagesListenerJob?.isActive == true) {
            return
        }
        _selectedAdminAiChatId.value = chatId
        observeSelectedAdminAiChat(chatId)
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

    /**
     * Retry reuses the exact same user message (same messageId/requestId):
     * the question is not duplicated in the chat, only a new assistant
     * answer is produced. Without a connected endpoint it offers the queue
     * explicitly, like a fresh question.
     */
    fun retryAdminAiMessage(message: AdminAiChatMessage) {
        if (_isSubmittingAdminAi.value || message.content.isBlank()) return
        if (!auth.currentUser.isVerifiedAdmin()) {
            _adminAiSubmissionError.value = "עוזר ה-AI זמין למנהל המערכת בלבד."
            return
        }
        if (!isNetworkAvailable()) {
            _isOffline.value = true
            _adminAiSubmissionError.value = "אין חיבור לאינטרנט לשליחת הבקשה לשרת."
            return
        }
        if (!adminAiInstantConfigured) {
            pendingQueueArticle = null
            pendingQueueOnSubmitted = null
            _adminAiQueueOffer.value = AdminAiQueueOffer(question = message.content)
            return
        }
        streamAdminAiQuestion(
            question = message.content,
            article = null,
            onSubmitted = null,
            existingUserMessage = message,
        )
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
        if (!auth.currentUser.isVerifiedAdmin()) {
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
        if (!auth.currentUser.isVerifiedAdmin()) {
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
                loadAdminUsers(force = true)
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
                val targetId = articleId?.trim().takeIf { !it.isNullOrBlank() }
                if (targetId == null) {
                    _statusBanner.value = "ההצעה לא כללה מזהה כתבה, ולכן לא בוצעה מחיקה."
                    return
                }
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
                val artId = articleId?.trim().takeIf { !it.isNullOrBlank() }
                val comId = commentId?.trim().takeIf { !it.isNullOrBlank() }
                if (artId == null || comId == null) {
                    _statusBanner.value = "ההצעה לא כללה מזהה תגובה, ולכן לא בוצעה מחיקה."
                    return
                }
                deleteComment(artId, comId)
            }
        }
    }

    fun openArticle(article: NewsArticle, startFromTop: Boolean = false) {
        _selectedArticleStartsFromTop.value = startFromTop
        _selectedArticle.value = article
        openCommentsForArticle(article.id, forceRefresh = false)
        viewModelScope.launch {
            prefs.recordArticleOpened(article.id, article.title)
            scheduleCloudReadingSave()
        }
    }

    /** Related-article tap at the bottom of the reader: always from the top. */
    fun openRelatedArticle(article: NewsArticle) {
        openArticle(article, startFromTop = true)
    }

    fun openArticleById(articleId: String) {
        val existing = rawArticles.firstOrNull { it.id == articleId }
        if (existing != null) {
            openArticle(existing)
            return
        }
        viewModelScope.launch {
            // Cold start from a notification: the disk cache may still be
            // loading and already hold this article (also works offline and
            // when the Firestore read quota is exhausted).
            if (!cacheLoadCompleted) cacheLoadJob?.join()
            val cached = rawArticles.firstOrNull { it.id == articleId }
            if (cached != null) {
                openArticle(cached)
                return@launch
            }
            if (!isNetworkAvailable()) {
                _isOffline.value = true
                _statusBanner.value = "אין חיבור לאינטרנט לפתיחת כתבה שאינה שמורה במכשיר."
                return@launch
            }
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
        _selectedArticleStartsFromTop.value = false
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
            // Count aggregation is a billed read; a non-full first page
            // already tells us the total.
            val countVal = if (pageRes.getOrNull()?.hasMore == true) {
                repository.fetchCommentsCount(articleId)
            } else {
                null
            }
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
        _isLoadingMoreComments.value = true
        viewModelScope.launch {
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
        if (auth.currentUser == null) {
            _statusBanner.value = "כדי לכתוב תגובה צריך להתחבר עם Google. אפשר להמשיך לקרוא תגובות בלי חשבון."
            return
        }
        if (!isNetworkAvailable()) {
            _statusBanner.value = "אין חיבור לרשת לשליחת התגובה."
            return
        }
        _isPostingComment.value = true
        viewModelScope.launch {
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

    /**
     * Reports someone else's comment to the admin queue. The comment stays
     * visible (open comments); the admin reviews and may delete it.
     */
    fun reportComment(article: NewsArticle, comment: ArticleComment) {
        if (auth.currentUser == null) {
            _statusBanner.value = "כדי לדווח על תגובה צריך להתחבר עם Google."
            return
        }
        if (!isNetworkAvailable()) {
            _statusBanner.value = "אין חיבור לרשת לשליחת הדיווח."
            return
        }
        viewModelScope.launch {
            repository.submitCommentReport(article, comment).onSuccess {
                _statusBanner.value = "הדיווח נשלח למנהל לבדיקה. תודה."
            }.onFailure { err ->
                _statusBanner.value = friendlyHebrewError(
                    err, "לא הצלחנו לשלוח את הדיווח. נסו שוב.",
                )
            }
        }
    }

    fun toggleCommentHidden(articleId: String, comment: ArticleComment) {
        viewModelScope.launch {
            val hidden = comment.status != "hidden"
            repository.setCommentHidden(articleId, comment.id, hidden).onSuccess {
                val current = commentsCache[articleId]
                if (current != null) {
                    val updatedList = current.comments.map { if (it.id == comment.id) it.copy(status = if (hidden) "hidden" else "visible") else it }
                    commentsCache[articleId] = current.copy(comments = updatedList)
                    if (activeCommentArticleId == articleId) _commentsState.value = DataState.Success(updatedList)
                }
                _statusBanner.value = if (hidden) "התגובה הוסתרה מהקוראים." else "התגובה שוחזרה."
            }.onFailure { _statusBanner.value = "לא ניתן לעדכן את התגובה. נסו שוב." }
        }
    }

    fun blockCommentAuthor(comment: ArticleComment) {
        viewModelScope.launch {
            repository.setAuthorBlocked(comment.authorUid, true).onSuccess {
                _statusBanner.value = "המגיב נחסם מפרסום תגובות נוספות."
            }.onFailure { _statusBanner.value = "לא ניתן לחסום את המגיב. נסו שוב." }
        }
    }

    fun isArticleSaved(article: NewsArticle): Boolean {
        val list = (_favoritesState.value as? DataState.Success)?.data.orEmpty()
        return list.any {
            it.title == article.title &&
                (it.sources.isEmpty() || article.sourceUrl in it.sources)
        }
    }

    fun saveArticle(article: NewsArticle) {
        if (!savingArticleTitles.add(article.title)) return
        if (isArticleSaved(article)) {
            savingArticleTitles.remove(article.title)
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
        val uid = auth.currentUser?.uid
        if (uid == null) {
            // Guest: device-only saved list, no Firestore write and no
            // interference with the signed-in users/{uid}/favorites sync.
            viewModelScope.launch {
              try {
                prefs.addGuestFavorite(
                    FavoriteItem(
                        id = "guest_" + article.id.ifBlank { article.title.hashCode().toString() },
                        userId = "",
                        title = article.title,
                        content = contentToSave,
                        section = article.categoryEnum.id,
                        sources = listOfNotNull(
                            article.sourceUrl.takeIf { it.startsWith("https://") }
                        ),
                        createdAt = Timestamp.now(),
                        updatedAt = Timestamp.now(),
                    )
                )
                _statusBanner.value = "הכתבה נשמרה במכשיר זה."
              } finally {
                savingArticleTitles.remove(article.title)
              }
            }
            return
        }
        viewModelScope.launch {
          try {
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
          } finally {
            savingArticleTitles.remove(article.title)
          }
        }
    }

    fun deleteFavorite(favoriteId: String) {
        val uid = auth.currentUser?.uid
        if (uid == null) {
            viewModelScope.launch { prefs.removeGuestFavorite(favoriteId) }
            return
        }
        viewModelScope.launch {
            val result = repository.deleteFavorite(uid, favoriteId)
            if (result.isFailure) {
                _statusBanner.value = "לא הצלחנו להסיר את הכתבה. נסו שוב בעוד רגע."
            }
        }
    }

    // ---- Thursday newsletter (guest or signed-in) ----
    // New signup = pending until the confirmation link in the email is
    // clicked (website). This device keeps email + token + last known status
    // locally so it can manage its own subscription; a verified Google
    // account can also read/manage the document of its own email.

    fun subscribeNewsletter(
        rawEmail: String,
        consent: Boolean,
        topics: Collection<String> = newsletterDraftTopics.value,
        digestLength: String = newsletterDraftDigest.value,
    ) {
        if (_newsletterState.value is NewsletterUiState.Loading) return
        if (!consent) {
            _newsletterState.value = NewsletterUiState.Error(
                "צריך לסמן הסכמה לקבלת התמצית במייל כדי להירשם."
            )
            return
        }
        val email = normalizeNewsletterEmail(rawEmail)
        if (!isValidNewsletterEmail(email)) {
            _newsletterState.value = NewsletterUiState.Error(
                "כתובת המייל אינה תקינה. בדקו אותה ונסו שוב."
            )
            return
        }
        if (!isNetworkAvailable()) {
            _isOffline.value = true
            _newsletterState.value = NewsletterUiState.Error(
                "אין חיבור לאינטרנט כרגע. התחברו לרשת ונסו שוב."
            )
            return
        }
        val cleanTopics = sanitizeNewsletterTopics(topics)
        val cleanDigest = sanitizeDigestLength(digestLength)
        _newsletterState.value = NewsletterUiState.Loading
        viewModelScope.launch {
            prefs.setNewsletterDraft(cleanTopics, cleanDigest)
            val follows = prefs.readFollowPreferences()
            val result = repository.subscribeNewsletter(
                rawEmail = email,
                topics = cleanTopics,
                digestLength = cleanDigest,
                followCompanies = follows.companies,
                followKeywords = follows.keywords,
            )
            result.onSuccess { outcome ->
                when (outcome.outcome) {
                    NewsletterSubscribeOutcome.CREATED_PENDING -> {
                        // Keep the management token on this device only.
                        prefs.saveLocalNewsletter(
                            LocalNewsletterState(
                                email = email,
                                status = "pending",
                                unsubscribeToken = outcome.unsubscribeToken.orEmpty(),
                                topics = cleanTopics,
                                digestLength = cleanDigest,
                                followCompanies = follows.companies.toList(),
                                followKeywords = follows.keywords,
                            )
                        )
                        _newsletterState.value = NewsletterUiState.Success
                        _newsletterProfile.value = NewsletterProfileUiState(
                            status = NewsletterProfileStatus.PENDING,
                            email = email,
                            source = NewsletterProfileSource.THIS_DEVICE,
                            topics = cleanTopics,
                            digestLength = cleanDigest,
                            canManage = !outcome.unsubscribeToken.isNullOrBlank(),
                            message = "ההרשמה נקלטה ומחכה לאישור במייל.",
                        )
                    }
                    NewsletterSubscribeOutcome.ALREADY_REGISTERED -> {
                        // Honest state: the address already exists, we created
                        // nothing and do not know its status from here. A
                        // verified owner check (refresh) can still reveal it.
                        _newsletterState.value = NewsletterUiState.AlreadyRegistered
                        refreshNewsletterProfile()
                    }
                }
            }.onFailure {
                _newsletterState.value = NewsletterUiState.Error(
                    "לא הצלחנו להשלים את ההרשמה כרגע. נסו שוב בעוד רגע."
                )
            }
        }
    }

    fun resetNewsletterState() {
        if (_newsletterState.value !is NewsletterUiState.Loading) {
            _newsletterState.value = NewsletterUiState.Idle
        }
    }

    /** Guest topic/digest choices persist locally and join the signup. */
    fun setNewsletterDraft(topics: Collection<String>, digestLength: String) {
        viewModelScope.launch { prefs.setNewsletterDraft(topics, digestLength) }
    }

    fun toggleNewsletterDraftTopic(topicId: String) {
        val next = toggleNewsletterTopic(newsletterDraftTopics.value, topicId)
        setNewsletterDraft(next, newsletterDraftDigest.value)
    }

    /**
     * Resolves what to show in settings: verified account document first,
     * then this device's local record, otherwise unknown (plain form).
     */
    fun refreshNewsletterProfile() {
        newsletterProfileJob?.cancel()
        newsletterProfileJob = viewModelScope.launch {
            val local = prefs.readLocalNewsletter()
            val user = auth.currentUser
            val verifiedEmail = user?.email
                ?.takeIf { user.isEmailVerified }
                ?.let { normalizeNewsletterEmail(it) }
            if (verifiedEmail != null) {
                val result = repository.fetchOwnNewsletterSubscription()
                result.onSuccess { doc ->
                    if (auth.currentUser?.uid != user.uid) return@onSuccess
                    if (doc == null) {
                        _newsletterProfile.value = NewsletterProfileUiState(
                            status = NewsletterProfileStatus.NOT_REGISTERED,
                            email = verifiedEmail,
                            source = NewsletterProfileSource.VERIFIED_ACCOUNT,
                            topics = local?.takeIf { it.email == verifiedEmail }?.topics
                                ?: newsletterDraftTopics.value,
                            digestLength = local?.takeIf { it.email == verifiedEmail }
                                ?.digestLength ?: newsletterDraftDigest.value,
                            canManage = false,
                            message = local
                                ?.takeIf { it.email != verifiedEmail }
                                ?.let {
                                    "במכשיר זה יש הרשמה אחרת לכתובת ${it.email} " +
                                        "(מצב אחרון ידוע: ${localStatusHebrew(it.status)}). " +
                                        "היא אינה של חשבון Google המחובר, ולכן אינה מוצגת כאן " +
                                        "כמצב החשבון; לניהולה התנתקו מהחשבון או היכנסו עם " +
                                        "אותו חשבון Google מאומת."
                                },
                        )
                    } else {
                        // Mirror the real status locally when it is the same
                        // address this device signed up with (token preserved).
                        if (local != null && local.email == doc.email) {
                            prefs.saveLocalNewsletter(
                                local.copy(
                                    status = doc.status,
                                    topics = doc.topics,
                                    digestLength = doc.digestLength,
                                    followCompanies = doc.followCompanies,
                                    followKeywords = doc.followKeywords,
                                )
                            )
                        }
                        _newsletterProfile.value = NewsletterProfileUiState(
                            status = when (doc.status) {
                                "subscribed" -> NewsletterProfileStatus.SUBSCRIBED
                                "unsubscribed" -> NewsletterProfileStatus.UNSUBSCRIBED
                                else -> NewsletterProfileStatus.PENDING
                            },
                            email = doc.email,
                            source = NewsletterProfileSource.VERIFIED_ACCOUNT,
                            topics = doc.topics,
                            digestLength = doc.digestLength,
                            canManage = true,
                            message = local
                                ?.takeIf { it.email != doc.email }
                                ?.let {
                                    "במכשיר זה יש גם הרשמה אחרת לכתובת ${it.email} " +
                                        "(מצב אחרון ידוע: ${localStatusHebrew(it.status)}); " +
                                        "לניהולה התנתקו מהחשבון או היכנסו עם אותו חשבון Google מאומת."
                                },
                        )
                    }
                }.onFailure {
                    // Could not check: fall back to the device record and say
                    // so, instead of claiming "not registered".
                    _newsletterProfile.value = localProfileState(local).copy(
                        message = if (local == null) {
                            "לא הצלחנו לבדוק כרגע את מצב ההרשמה של החשבון. " +
                                "אפשר לנסות שוב בעוד רגע."
                        } else {
                            "לא הצלחנו לבדוק מול החשבון כרגע; מוצג המצב האחרון הידוע במכשיר זה."
                        },
                    )
                }
            } else {
                _newsletterProfile.value = localProfileState(local)
            }
        }
    }

    private fun localStatusHebrew(status: String): String = when (status) {
        "subscribed" -> "רשום"
        "unsubscribed" -> "בוטל"
        else -> "מחכה לאישור"
    }

    private fun localProfileState(local: LocalNewsletterState?): NewsletterProfileUiState {
        if (local == null) {
            return NewsletterProfileUiState(
                status = NewsletterProfileStatus.UNKNOWN,
                topics = newsletterDraftTopics.value,
                digestLength = newsletterDraftDigest.value,
            )
        }
        return NewsletterProfileUiState(
            status = when (local.status) {
                "subscribed" -> NewsletterProfileStatus.SUBSCRIBED
                "unsubscribed" -> NewsletterProfileStatus.UNSUBSCRIBED
                else -> NewsletterProfileStatus.PENDING
            },
            email = local.email,
            source = NewsletterProfileSource.THIS_DEVICE,
            topics = local.topics,
            digestLength = local.digestLength,
            canManage = local.unsubscribeToken.isNotBlank(),
        )
    }

    /** Token attempt for managing [email] from this device, if we hold one. */
    private suspend fun newsletterTokenAttempt(email: String): String? =
        prefs.readLocalNewsletter()
            ?.takeIf { it.email == normalizeNewsletterEmail(email) }
            ?.unsubscribeToken
            ?.takeIf { it.isNotBlank() }

    private fun newsletterActionFailedMessage(error: Throwable, fallback: String): String {
        val code = (error as? FirebaseFirestoreException)?.code
        return when (code) {
            FirebaseFirestoreException.Code.PERMISSION_DENIED ->
                "הפעולה לא אושרה. ייתכן שהמצב כבר השתנה, או שההרשמה נעשתה ממכשיר אחר. " +
                    "אפשר לנהל אותה בכניסה עם אותו חשבון Google מאומת או דרך קישור ההסרה שבמייל."
            FirebaseFirestoreException.Code.UNAVAILABLE ->
                "אין חיבור יציב לשרת כרגע. נסו שוב בעוד רגע."
            else -> fallback
        }
    }

    fun unsubscribeNewsletter() {
        val profile = _newsletterProfile.value
        val email = profile.email ?: return
        if (profile.isBusy || !profile.canManage) return
        if (!isNetworkAvailable()) {
            _newsletterProfile.value = profile.copy(
                message = "אין חיבור לאינטרנט כרגע. התחברו לרשת ונסו שוב."
            )
            return
        }
        viewModelScope.launch {
            _newsletterProfile.value = profile.copy(isBusy = true, message = null)
            val result = repository.unsubscribeNewsletter(
                email = email,
                unsubscribeTokenAttempt = newsletterTokenAttempt(email),
            )
            result.onSuccess {
                prefs.readLocalNewsletter()
                    ?.takeIf { it.email == normalizeNewsletterEmail(email) }
                    ?.let { prefs.saveLocalNewsletter(it.copy(status = "unsubscribed")) }
                _newsletterProfile.value = _newsletterProfile.value.copy(
                    status = NewsletterProfileStatus.UNSUBSCRIBED,
                    isBusy = false,
                    message = "ההרשמה בוטלה. לא יישלחו עוד תמציות לכתובת זו.",
                )
            }.onFailure { error ->
                _newsletterProfile.value = _newsletterProfile.value.copy(
                    isBusy = false,
                    message = newsletterActionFailedMessage(
                        error,
                        "לא הצלחנו לבטל את ההרשמה כרגע. נסו שוב בעוד רגע.",
                    ),
                )
                refreshNewsletterProfile()
            }
        }
    }

    fun resubscribeNewsletter(consent: Boolean) {
        val profile = _newsletterProfile.value
        val email = profile.email ?: return
        if (profile.isBusy || !profile.canManage) return
        if (!consent) {
            _newsletterProfile.value = profile.copy(
                message = "כדי להירשם מחדש צריך לסמן הסכמה מחודשת לקבלת התמצית."
            )
            return
        }
        if (!isNetworkAvailable()) {
            _newsletterProfile.value = profile.copy(
                message = "אין חיבור לאינטרנט כרגע. התחברו לרשת ונסו שוב."
            )
            return
        }
        viewModelScope.launch {
            _newsletterProfile.value = profile.copy(isBusy = true, message = null)
            val result = repository.resubscribeNewsletter(
                email = email,
                unsubscribeTokenAttempt = newsletterTokenAttempt(email),
            )
            result.onSuccess {
                prefs.readLocalNewsletter()
                    ?.takeIf { it.email == normalizeNewsletterEmail(email) }
                    ?.let { prefs.saveLocalNewsletter(it.copy(status = "subscribed")) }
                _newsletterProfile.value = _newsletterProfile.value.copy(
                    status = NewsletterProfileStatus.SUBSCRIBED,
                    isBusy = false,
                    message = "נרשמתם מחדש. התמצית הבאה תישלח ביום חמישי.",
                )
            }.onFailure { error ->
                _newsletterProfile.value = _newsletterProfile.value.copy(
                    isBusy = false,
                    message = newsletterActionFailedMessage(
                        error,
                        "לא הצלחנו להשלים את ההרשמה מחדש כרגע. נסו שוב בעוד רגע.",
                    ),
                )
                refreshNewsletterProfile()
            }
        }
    }

    fun resendNewsletterConfirmation() {
        val profile = _newsletterProfile.value
        val email = profile.email ?: return
        if (profile.isBusy || !profile.canManage) return
        if (!isNetworkAvailable()) {
            _newsletterProfile.value = profile.copy(
                message = "אין חיבור לאינטרנט כרגע. התחברו לרשת ונסו שוב."
            )
            return
        }
        viewModelScope.launch {
            _newsletterProfile.value = profile.copy(isBusy = true, message = null)
            val result = repository.requestNewsletterConfirmationResend(
                email = email,
                unsubscribeTokenAttempt = newsletterTokenAttempt(email),
            )
            result.onSuccess {
                _newsletterProfile.value = _newsletterProfile.value.copy(
                    isBusy = false,
                    message = "בקשת השליחה נקלטה. מייל אישור חדש יישלח בקרוב; " +
                        "זה עלול לקחת זמן קצר. בדקו גם בתיקיית הספאם.",
                )
            }.onFailure { error ->
                val code = (error as? FirebaseFirestoreException)?.code
                _newsletterProfile.value = _newsletterProfile.value.copy(
                    isBusy = false,
                    message = if (code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                        "אפשר לבקש שליחה חוזרת רק אחרי 15 דקות מהבקשה האחרונה. " +
                            "בינתיים בדקו את תיבת הדואר וגם את הספאם."
                    } else {
                        newsletterActionFailedMessage(
                            error,
                            "לא הצלחנו לבקש שליחה חוזרת כרגע. נסו שוב בעוד רגע.",
                        )
                    },
                )
            }
        }
    }

    /**
     * Saves topic/digest choices: always locally, and to the subscriber
     * document when this device/account may manage it. Follows are included
     * from the current follow list. Status is never changed here.
     */
    fun saveNewsletterPreferences(topics: Collection<String>, digestLength: String) {
        val profile = _newsletterProfile.value
        if (profile.isBusy) return
        val cleanTopics = sanitizeNewsletterTopics(topics)
        val cleanDigest = sanitizeDigestLength(digestLength)
        viewModelScope.launch {
            prefs.setNewsletterDraft(cleanTopics, cleanDigest)
            val follows = prefs.readFollowPreferences()
            val email = profile.email
            val local = prefs.readLocalNewsletter()
            if (local != null && (email == null || local.email == normalizeNewsletterEmail(email))) {
                prefs.saveLocalNewsletter(
                    local.copy(
                        topics = cleanTopics,
                        digestLength = cleanDigest,
                        followCompanies = follows.companies.toList(),
                        followKeywords = follows.keywords,
                    )
                )
            }
            if (email == null || !profile.canManage ||
                profile.status == NewsletterProfileStatus.NOT_REGISTERED ||
                profile.status == NewsletterProfileStatus.UNKNOWN
            ) {
                _newsletterProfile.value = _newsletterProfile.value.copy(
                    topics = cleanTopics,
                    digestLength = cleanDigest,
                    message = if (profile.status == NewsletterProfileStatus.NOT_REGISTERED ||
                        profile.status == NewsletterProfileStatus.UNKNOWN
                    ) {
                        "הבחירות נשמרו במכשיר זה וייכללו בהרשמה."
                    } else {
                        "הבחירות נשמרו במכשיר בלבד. לעדכון ההרשמה עצמה צריך כניסה עם " +
                            "אותו חשבון Google מאומת, או ניהול דרך קישור ההסרה שבמייל."
                    },
                )
                return@launch
            }
            if (!isNetworkAvailable()) {
                _newsletterProfile.value = _newsletterProfile.value.copy(
                    topics = cleanTopics,
                    digestLength = cleanDigest,
                    message = "הבחירות נשמרו במכשיר, אבל אין חיבור לעדכון ההרשמה בשרת. " +
                        "נסו לשמור שוב כשיהיה חיבור.",
                )
                return@launch
            }
            _newsletterProfile.value = _newsletterProfile.value.copy(isBusy = true, message = null)
            val result = repository.updateNewsletterPreferences(
                email = email,
                unsubscribeTokenAttempt = newsletterTokenAttempt(email),
                topics = cleanTopics,
                digestLength = cleanDigest,
                followCompanies = follows.companies,
                followKeywords = follows.keywords,
            )
            result.onSuccess {
                _newsletterProfile.value = _newsletterProfile.value.copy(
                    topics = cleanTopics,
                    digestLength = cleanDigest,
                    isBusy = false,
                    message = "העדפות התמצית נשמרו.",
                )
            }.onFailure { error ->
                _newsletterProfile.value = _newsletterProfile.value.copy(
                    topics = cleanTopics,
                    digestLength = cleanDigest,
                    isBusy = false,
                    message = newsletterActionFailedMessage(
                        error,
                        "הבחירות נשמרו במכשיר, אבל עדכון ההרשמה בשרת נכשל. נסו שוב בעוד רגע.",
                    ),
                )
            }
        }
    }

    // ---- Followed companies / keywords ----

    fun toggleFollowCompany(companyId: String) {
        viewModelScope.launch {
            val current = prefs.readFollowPreferences()
            val next = if (companyId in current.companies) {
                current.copy(companies = current.companies - companyId)
            } else {
                current.copy(companies = current.companies + companyId)
            }
            applyFollowPreferences(next)
        }
    }

    fun addFollowKeyword(rawKeyword: String) {
        val clean = rawKeyword.trim().replace(Regex("\\s+"), " ")
        if (clean.length < 2) {
            _statusBanner.value = "מילת מעקב צריכה לפחות שתי אותיות."
            return
        }
        viewModelScope.launch {
            val current = prefs.readFollowPreferences()
            if (current.keywords.any { it.equals(clean, ignoreCase = true) }) {
                _statusBanner.value = "המילה הזו כבר במעקב."
                return@launch
            }
            if (current.keywords.size >= MAX_FOLLOW_KEYWORDS) {
                _statusBanner.value =
                    "אפשר לעקוב אחרי עד $MAX_FOLLOW_KEYWORDS מילות מפתח. הסירו מילה כדי להוסיף אחרת."
                return@launch
            }
            applyFollowPreferences(
                current.copy(keywords = sanitizeFollowKeywords(current.keywords + clean))
            )
        }
    }

    fun removeFollowKeyword(keyword: String) {
        viewModelScope.launch {
            val current = prefs.readFollowPreferences()
            applyFollowPreferences(
                current.copy(keywords = current.keywords.filterNot { it == keyword })
            )
        }
    }

    /**
     * Follows live locally for guests; signed-in they also sync to
     * settings/preferences, and to the subscriber document when manageable.
     */
    private suspend fun applyFollowPreferences(follows: FollowPreferences) {
        prefs.setFollowPreferences(follows)
        scheduleCloudPreferencesSave()
        scheduleNewsletterFollowSync()
    }

    private fun scheduleNewsletterFollowSync() {
        val profile = _newsletterProfile.value
        val email = profile.email ?: return
        if (!profile.canManage ||
            profile.status == NewsletterProfileStatus.NOT_REGISTERED ||
            profile.status == NewsletterProfileStatus.UNKNOWN
        ) {
            return
        }
        newsletterFollowSyncJob?.cancel()
        newsletterFollowSyncJob = viewModelScope.launch {
            delay(700L)
            if (!isNetworkAvailable()) return@launch
            val follows = prefs.readFollowPreferences()
            val current = _newsletterProfile.value
            repository.updateNewsletterPreferences(
                email = email,
                unsubscribeTokenAttempt = newsletterTokenAttempt(email),
                topics = current.topics,
                digestLength = current.digestLength,
                followCompanies = follows.companies,
                followKeywords = follows.keywords,
            ).onSuccess {
                prefs.readLocalNewsletter()
                    ?.takeIf { it.email == normalizeNewsletterEmail(email) }
                    ?.let {
                        prefs.saveLocalNewsletter(
                            it.copy(
                                followCompanies = follows.companies.toList(),
                                followKeywords = follows.keywords,
                            )
                        )
                    }
            }.onFailure {
                _statusBanner.value =
                    "המעקב נשמר במכשיר, אבל עדכון התמצית במייל נכשל. אפשר לנסות שוב מההגדרות."
            }
        }
    }

    fun setFollowOnlyNotifications(enabled: Boolean) {
        viewModelScope.launch {
            prefs.setFollowOnlyNotifications(enabled)
            _statusBanner.value = when {
                !enabled -> "התראות יחזרו לכל העדכונים לפי ההעדפות."
                followPreferences.value.hasAny ->
                    "מופעל: התראות רק על כתבות שמתאימות למעקב שלי."
                else ->
                    "מופעל, אבל עדיין אין חברות או מילות מפתח במעקב — " +
                        "עד שתוסיפו, התראות כתבות לא יוצגו."
            }
        }
    }

    // ---- Signed-in cloud sync + one-time guest merge ----

    private fun scheduleCloudPreferencesSave() {
        val uid = auth.currentUser?.uid ?: return
        cloudPreferencesSaveJob?.cancel()
        cloudPreferencesSaveJob = viewModelScope.launch {
            delay(800L)
            if (auth.currentUser?.uid != uid || !isNetworkAvailable()) return@launch
            val snapshot = prefs.readLocalSyncSnapshot()
            repository.saveCloudPreferences(
                userId = uid,
                themeMode = snapshot.themeMode.name.lowercase(),
                textScale = snapshot.textScale.scale.toDouble(),
                interests = snapshot.interests,
                followCompanies = snapshot.follows.companies,
                followKeywords = snapshot.follows.keywords,
            )
        }
    }

    private fun scheduleCloudReadingSave() {
        val uid = auth.currentUser?.uid ?: return
        cloudReadingSaveJob?.cancel()
        cloudReadingSaveJob = viewModelScope.launch {
            delay(800L)
            if (auth.currentUser?.uid != uid || !isNetworkAvailable()) return@launch
            if (!cacheLoadCompleted) cacheLoadJob?.join()
            val snapshot = prefs.readLocalSyncSnapshot()
            repository.saveCloudReadingState(
                userId = uid,
                readIds = snapshot.readArticleIds,
                hiddenIds = hiddenIds,
                lastArticleId = snapshot.lastArticleId,
            )
        }
    }

    /**
     * On Google sign-in: merge guest/local state with the account's cloud
     * state. Preferences follow the newer updatedAt (an untouched local
     * state never overwrites the cloud), read/hidden are unioned, and guest
     * favorites upload once per uid without title/link duplicates.
     */
    private fun syncUserData(uid: String) {
        if (syncedUserId == uid && userSyncJob?.isActive == true) return
        syncedUserId = uid
        userSyncJob?.cancel()
        userSyncJob = viewModelScope.launch {
            if (!cacheLoadCompleted) cacheLoadJob?.join()
            if (auth.currentUser?.uid != uid) return@launch
            val local = prefs.readLocalSyncSnapshot()

            // Preferences merge
            repository.fetchCloudPreferences(uid).onSuccess { cloud ->
                if (auth.currentUser?.uid != uid) return@onSuccess
                when {
                    cloud == null -> {
                        // First sign-in for this account: seed the cloud from
                        // this device (guest choices included).
                        repository.saveCloudPreferences(
                            userId = uid,
                            themeMode = local.themeMode.name.lowercase(),
                            textScale = local.textScale.scale.toDouble(),
                            interests = local.interests,
                            followCompanies = local.follows.companies,
                            followKeywords = local.follows.keywords,
                        )
                    }
                    local.preferencesUpdatedAtMs > (cloud.updatedAtMs ?: 0L) &&
                        local.preferencesUpdatedAtMs > 0L -> {
                        repository.saveCloudPreferences(
                            userId = uid,
                            themeMode = local.themeMode.name.lowercase(),
                            textScale = local.textScale.scale.toDouble(),
                            interests = local.interests,
                            followCompanies = local.follows.companies,
                            followKeywords = local.follows.keywords,
                        )
                    }
                    else -> {
                        prefs.applyCloudPreferences(
                            themeMode = when (cloud.themeMode) {
                                "light" -> ThemeMode.LIGHT
                                "dark" -> ThemeMode.DARK
                                "auto" -> ThemeMode.AUTO
                                else -> null
                            },
                            textScale = cloud.textScale?.let { scale ->
                                TextScaleOption.entries.minByOrNull {
                                    kotlin.math.abs(it.scale.toDouble() - scale)
                                }
                            },
                            interests = cloud.interests.toSet(),
                            follows = FollowPreferences(
                                companies = cloud.followCompanies.toSet(),
                                keywords = cloud.followKeywords,
                            ),
                            cloudUpdatedAtMs = cloud.updatedAtMs ?: 0L,
                        )
                    }
                }
            }

            // Reading merge: union, never shrink either side.
            repository.fetchCloudReadingState(uid).onSuccess { cloud ->
                if (auth.currentUser?.uid != uid) return@onSuccess
                // Cap before comparing/saving, otherwise a union over the
                // 500-id storage cap re-saves on every sign-in forever.
                val mergedRead = (local.readArticleIds + cloud?.readIds.orEmpty())
                    .toList().takeLast(500).toSet()
                val mergedHidden = (hiddenIds + cloud?.hiddenIds.orEmpty())
                    .toList().takeLast(500).toSet()
                val mergedLast = local.lastArticleId.ifBlank { cloud?.lastArticleId.orEmpty() }
                prefs.applyCloudReadingState(mergedRead, mergedLast)
                if (mergedHidden != hiddenIds) {
                    hiddenIds = mergedHidden
                    withContext(Dispatchers.IO) {
                        cache.save(rawArticles, hiddenIds, lastSyncedAtMs)
                    }
                    if (rawArticles.isNotEmpty()) {
                        publishVisibleArticles(rawArticles, hiddenIds, lastSyncedAtMs)
                    }
                }
                val cloudRead = cloud?.readIds.orEmpty().toSet()
                val cloudHidden = cloud?.hiddenIds.orEmpty().toSet()
                if (cloud == null || mergedRead != cloudRead ||
                    mergedHidden != cloudHidden ||
                    mergedLast != cloud.lastArticleId
                ) {
                    repository.saveCloudReadingState(
                        userId = uid,
                        readIds = mergedRead,
                        hiddenIds = mergedHidden,
                        lastArticleId = mergedLast,
                    )
                }
            }

            // One-time guest favorites upload for this uid.
            if (uid !in local.migratedUids) {
                if (local.guestFavorites.isEmpty()) {
                    prefs.markUidMigrated(uid)
                } else {
                    repository.fetchFavoritesOnce(uid).onSuccess { cloudFavorites ->
                        if (auth.currentUser?.uid != uid) return@onSuccess
                        val cloudTitles = cloudFavorites
                            .map { it.title.trim().lowercase() }.toSet()
                        val cloudLinks = cloudFavorites
                            .flatMap { it.sources }
                            .map { it.trim().lowercase() }.toSet()
                        var allUploaded = true
                        for (guest in local.guestFavorites) {
                            val duplicate = guest.title.trim().lowercase() in cloudTitles ||
                                guest.sources.any { it.trim().lowercase() in cloudLinks }
                            if (duplicate) continue
                            val saved = repository.saveFavorite(
                                userId = uid,
                                title = guest.title,
                                content = guest.content.ifBlank { guest.title },
                                section = guest.section,
                                sources = guest.sources,
                            )
                            if (saved.isFailure) allUploaded = false
                        }
                        // Only mark done when everything landed; otherwise a
                        // later sign-in retries (dedupe prevents doubles).
                        if (allUploaded && auth.currentUser?.uid == uid) {
                            prefs.markUidMigrated(uid)
                        }
                    }
                    // Fetch failure: leave unmarked so the next sign-in retries.
                }
            }
        }
    }

    // ---- Preferences & FCM Topics ----

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch {
            prefs.setThemeMode(mode)
            scheduleCloudPreferencesSave()
        }
    }

    fun setTextScale(option: TextScaleOption) {
        viewModelScope.launch {
            prefs.setTextScale(option)
            scheduleCloudPreferencesSave()
        }
    }

    fun toggleInterest(interestId: String) {
        viewModelScope.launch {
            prefs.toggleInterest(interestId)
            scheduleCloudPreferencesSave()
        }
    }

    fun completeInterestOnboarding(interests: Set<String>) {
        viewModelScope.launch {
            prefs.completeInterestOnboarding(interests)
            scheduleCloudPreferencesSave()
        }
    }

    fun setNewsTopicEnabled(enabled: Boolean) {
        viewModelScope.launch {
            prefs.setNewsTopicEnabled(enabled)
            val snapshot = prefs.readSnapshotSettings()
            syncFcmTopics(
                newsEnabled = snapshot.newsTopicEnabled,
                wonderEnabled = snapshot.wonderTopicEnabled,
            )
        }
    }

    fun setMorningDigestEnabled(enabled: Boolean) {
        viewModelScope.launch { prefs.setMorningDigestEnabled(enabled) }
    }

    fun setWonderTopicEnabled(enabled: Boolean) {
        viewModelScope.launch {
            prefs.setWonderTopicEnabled(enabled)
            val snapshot = prefs.readSnapshotSettings()
            syncFcmTopics(
                newsEnabled = snapshot.newsTopicEnabled,
                wonderEnabled = snapshot.wonderTopicEnabled,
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
        _notificationPermissionPromptNeeded.value = false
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
