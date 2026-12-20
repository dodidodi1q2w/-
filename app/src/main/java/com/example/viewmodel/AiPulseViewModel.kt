package com.example.viewmodel

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.ALL_INTEREST_IDS
import com.example.data.AiPulseRepository
import com.example.data.FavoriteItem
import com.example.data.NewsArticle
import com.example.data.NewsCategory
import com.example.data.NotificationSettings
import com.example.data.PreferencesManager
import com.example.data.ReaderInterest
import com.example.data.ReadingProgressState
import com.example.data.TermExplanation
import com.example.data.TextScaleOption
import com.example.data.ThemeMode
import com.example.notifications.ensureNotificationChannels
import com.example.notifications.syncFcmTopics
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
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

/**
 * Pure real-time Firestore ViewModel (100% Firebase Spark free tier).
 * Preserves all existing functionality while adding editorial curation state:
 * ThemeMode (Light/Dark/Auto), 4 text scales, ReaderInterest personalization,
 * reading progress / resume, weekly read count, most read, long reads, and glossary.
 */
class AiPulseViewModel(application: Application) : AndroidViewModel(application) {
    private val context = application.applicationContext
    private val repository = AiPulseRepository(context)
    private val prefs = PreferencesManager(context)
    private val auth = Firebase.auth

    private var articlesListenerJob: Job? = null
    private var favoritesListenerJob: Job? = null
    private var activeUserId: String? = null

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

    private val _selectedCategory = MutableStateFlow(NewsCategory.ALL)
    val selectedCategory: StateFlow<NewsCategory> = _selectedCategory.asStateFlow()

    private val _selectedArticle = MutableStateFlow<NewsArticle?>(null)
    val selectedArticle: StateFlow<NewsArticle?> = _selectedArticle.asStateFlow()

    private val _favoritesState = MutableStateFlow<DataState<List<FavoriteItem>>>(DataState.Loading)
    val favoritesState: StateFlow<DataState<List<FavoriteItem>>> = _favoritesState.asStateFlow()

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

    private val _statusBanner = MutableStateFlow<String?>(null)
    val statusBanner: StateFlow<String?> = _statusBanner.asStateFlow()

    // Personalized ordering within "הכול" based on selected ReaderInterests
    val filteredArticles: StateFlow<List<NewsArticle>> = combine(
        _articlesState,
        _selectedCategory,
        selectedInterests,
    ) { state, category, interests ->
        val list = (state as? DataState.Success)?.data.orEmpty()
        if (category != NewsCategory.ALL) {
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

    val morningDigestArticles: StateFlow<List<NewsArticle>> = _articlesState.map { state ->
        val list = (state as? DataState.Success)?.data.orEmpty()
        list.sortedWith(compareByDescending<NewsArticle> { it.importance }.thenByDescending { it.publishedAtMs })
            .take(3)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // Accumulated personal vocabulary of every explained term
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
        val uid = auth.currentUser?.uid ?: return
        if (activeUserId == uid && articlesListenerJob != null) return
        activeUserId = uid

        articlesListenerJob?.cancel()
        favoritesListenerJob?.cancel()

        startArticlesListener()

        favoritesListenerJob = viewModelScope.launch {
            _favoritesState.value = DataState.Loading
            repository.observeFavorites(uid)
                .catch { e ->
                    _favoritesState.value = DataState.Error(
                        "לא הצלחנו לטעון את הכתבות השמורות. נסו שוב בעוד רגע."
                    )
                    android.util.Log.w("AiPulseVM", "observeFavorites error", e)
                }
                .collect { items ->
                    _favoritesState.value = DataState.Success(items)
                }
        }
    }

    private fun startArticlesListener() {
        articlesListenerJob?.cancel()
        articlesListenerJob = viewModelScope.launch {
            if (_articlesState.value !is DataState.Success) {
                _articlesState.value = DataState.Loading
            }
            repository.observeArticles(limit = 80)
                .catch { e ->
                    val message = if (!isNetworkAvailable()) {
                        "אין חיבור לרשת כרגע. בדקו את החיבור ונסו שוב."
                    } else {
                        "לא הצלחנו לטעון את הכתבות. נסו שוב בעוד רגע."
                    }
                    _articlesState.value = DataState.Error(message)
                    _isRefreshing.value = false
                    android.util.Log.w("AiPulseVM", "observeArticles error", e)
                }
                .collect { list ->
                    _articlesState.value = DataState.Success(list)
                    _isRefreshing.value = false
                }
        }
    }

    fun refreshArticles() {
        _isRefreshing.value = true
        if (!isNetworkAvailable()) {
            _isRefreshing.value = false
            _statusBanner.value = "אין חיבור לרשת כרגע. בדקו את החיבור ונסו שוב."
            return
        }
        startArticlesListener()
    }

    fun detachUserSession() {
        articlesListenerJob?.cancel()
        favoritesListenerJob?.cancel()
        articlesListenerJob = null
        favoritesListenerJob = null
        activeUserId = null
        _articlesState.value = DataState.Loading
        _favoritesState.value = DataState.Loading
        _selectedArticle.value = null
    }

    fun selectCategory(category: NewsCategory) {
        _selectedCategory.value = category
    }

    fun openArticle(article: NewsArticle) {
        _selectedArticle.value = article
        viewModelScope.launch {
            prefs.recordArticleOpened(article.id, article.title)
        }
    }

    fun openArticleById(articleId: String) {
        val existing = (_articlesState.value as? DataState.Success)?.data
            ?.firstOrNull { it.id == articleId }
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
        _selectedArticle.value = null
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
