package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Done
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.ARTICLES_PAGE_SIZE
import com.example.data.LeadStorySelector
import com.example.data.NewsArticle
import com.example.data.NewsCategory
import com.example.data.ReaderInterest
import com.example.data.ReadingProgressState
import com.example.data.SearchDateFilter
import com.example.data.SearchFilterState
import com.example.ui.components.AccountAvatarMenu
import com.example.ui.components.ArticleImage
import com.example.ui.components.ErrorRetryCard
import com.example.ui.components.HairlineRule
import com.example.ui.components.KickerLabel
import com.example.ui.components.LatestHeadlineRow
import com.example.ui.components.articleImageCacheKey
import com.example.ui.components.SectionHeading
import com.example.ui.components.formatMastheadDateLine
import com.example.ui.theme.AiPulseIconCoral
import com.example.ui.theme.AiPulseIconCyan
import com.example.ui.theme.AiPulseIconPink
import com.example.ui.theme.AiPulseIconViolet
import com.example.ui.theme.AiPulseMastheadCoral
import com.example.ui.theme.AiPulseMastheadCyan
import com.example.ui.theme.AiPulseMastheadPink
import com.example.ui.theme.AiPulseMastheadViolet
import com.example.ui.theme.EditorialCorner
import com.example.ui.theme.EditorialDeckStyle
import com.example.ui.theme.EditorialDialogCorner
import com.example.ui.theme.EditorialPanelCorner
import com.example.ui.theme.EditorialPillCorner
import com.example.ui.theme.EditorialRankStyle
import com.example.ui.theme.FrankRuhlLibreFontFamily
import com.example.ui.theme.categoryAccentColor
import com.example.viewmodel.DataState
import com.example.viewmodel.GlossaryEntry
import com.google.firebase.auth.FirebaseUser

@OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalLayoutApi::class,
    ExperimentalFoundationApi::class,
)
@Composable
fun NewsFeedScreen(
    currentUser: FirebaseUser?,
    articlesState: DataState<List<NewsArticle>>,
    filteredArticles: List<NewsArticle>,
    newSinceLastVisitArticles: List<NewsArticle>,
    breakingHeadlines: List<NewsArticle>,
    dailyBriefingArticles: List<NewsArticle>,
    mostReadArticles: List<NewsArticle>,
    longReadArticles: List<NewsArticle>,
    duplicateImageArticleIds: Set<String> = emptySet(),
    suppressedImageArticleIds: Set<String> = emptySet(),
    followedArticles: List<NewsArticle> = emptyList(),
    followedArticleIds: Set<String> = emptySet(),
    hasFollowPreferences: Boolean = false,
    glossaryTerms: List<GlossaryEntry>,
    selectedCategory: NewsCategory,
    searchQuery: String,
    searchFilterState: SearchFilterState,
    availableSources: List<String>,
    searchSuggestions: List<String>,
    recentSearches: List<String>,
    selectedInterests: Set<String>,
    onboardingDone: Boolean,
    readingProgress: ReadingProgressState,
    lastUpdatedLabel: String,
    lastSyncedFullLabel: String,
    isOffline: Boolean,
    isRefreshing: Boolean,
    isLoadingMore: Boolean,
    hasMoreArticles: Boolean,
    darkMode: Boolean,
    isArticleSaved: (NewsArticle) -> Boolean,
    onSelectCategory: (NewsCategory) -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onSubmitSearch: (String) -> Unit,
    onDateFilterChange: (SearchDateFilter) -> Unit,
    onSourceFilterChange: (String?) -> Unit,
    onClearRecentSearches: () -> Unit,
    onToggleInterest: (String) -> Unit,
    onCompleteOnboarding: (Set<String>) -> Unit,
    onArticleClick: (NewsArticle) -> Unit,
    onResumeArticle: (String) -> Unit,
    onSaveClick: (NewsArticle) -> Unit,
    onHideArticle: (NewsArticle) -> Unit,
    onRefresh: () -> Unit,
    onLoadMore: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenNotifications: () -> Unit,
    onClearDeviceCache: () -> Unit,
    onOpenAdminUsers: () -> Unit,
    onSignOut: () -> Unit,
    onSignIn: () -> Unit = {},
    listState: LazyListState = rememberLazyListState(),
    readerSettings: com.example.data.ReaderSettings = com.example.data.ReaderSettings(),
) {
    val dateLine = remember { formatMastheadDateLine() }
    val weeklyCount = readingProgress.readArticleIdsThisWeek.size
    val readIds = readingProgress.readArticleIds
    var glossaryExpanded by remember { mutableStateOf(false) }
    val hasActiveFilters = searchFilterState.dateFilter != SearchDateFilter.ALL || searchFilterState.sourceFilter != null
    val hasActiveSearch = searchQuery.isNotBlank() || hasActiveFilters
    var searchFiltersExpanded by remember { mutableStateOf(hasActiveSearch) }
    var searchFocused by remember { mutableStateOf(false) }
    var pendingHideArticle by remember { mutableStateOf<NewsArticle?>(null) }
    // Smart masthead: full colorful header at the top of the feed; once the
    // reader scrolls into the edition it collapses (animated, no jump) to a
    // small sticky row with logo/name, a search button and the profile menu.
    // An active/focused search always keeps it expanded.
    var headerSearchExpanded by remember { mutableStateOf(false) }
    val scrolledPastMasthead by remember {
        derivedStateOf {
            listState.firstVisibleItemIndex > 0 ||
                listState.firstVisibleItemScrollOffset > 160
        }
    }
    val mastheadCollapsed = scrolledPastMasthead && !searchFocused &&
        !headerSearchExpanded && !hasActiveSearch
    LaunchedEffect(scrolledPastMasthead) {
        if (!scrolledPastMasthead) headerSearchExpanded = false
    }
    var leadEvalNowMs by remember(filteredArticles) { mutableStateOf(System.currentTimeMillis()) }

    LaunchedEffect(Unit) {
        while (true) {
            delay(5L * 60L * 1000L)
            leadEvalNowMs = System.currentTimeMillis()
        }
    }

    val coroutineScope = rememberCoroutineScope()

    // Automatically trigger next 20-article Firestore page when nearing the bottom
    // Auto-pagination only in the unfiltered feed. In a category/search the
    // filtered list can stay short while older pages keep arriving, which
    // used to auto-walk the whole archive (12 billed reads per page) until
    // it ran out; there the manual "load more" button remains available.
    val autoPaginate = selectedCategory == NewsCategory.ALL && !hasActiveSearch
    val shouldLoadMore by remember(hasMoreArticles, isLoadingMore, autoPaginate) {
        derivedStateOf {
            val total = listState.layoutInfo.totalItemsCount
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            autoPaginate && hasMoreArticles && !isLoadingMore && total > 4 &&
                lastVisible >= total - 3
        }
    }
    LaunchedEffect(shouldLoadMore) {
        if (shouldLoadMore) {
            onLoadMore()
        }
    }

    val mastheadGradient = remember {
        Brush.linearGradient(
            colors = listOf(
                AiPulseMastheadCyan,
                AiPulseMastheadViolet,
                AiPulseMastheadPink,
                AiPulseMastheadCoral,
            ),
        )
    }
    val mastheadAccentGradient = remember {
        Brush.horizontalGradient(
            colors = listOf(
                AiPulseIconCyan,
                AiPulseIconViolet,
                AiPulseIconPink,
                AiPulseIconCoral,
            ),
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        // Colorful masthead in the exact AI Pulse launcher-icon hues.
        // The article body below stays clean white; no red ticker banner.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(mastheadGradient),
        ) {
            Column(modifier = Modifier.animateContentSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            start = 16.dp,
                            end = 8.dp,
                            top = if (mastheadCollapsed) 6.dp else 14.dp,
                            bottom = if (mastheadCollapsed) 6.dp else 8.dp,
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(if (mastheadCollapsed) 38.dp else 58.dp)
                            .clip(RoundedCornerShape(if (mastheadCollapsed) 12.dp else 18.dp))
                            .background(Color.White.copy(alpha = 0.96f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Image(
                            painter = painterResource(R.drawable.img_ai_pulse_logo),
                            contentDescription = "אייקון AI Pulse",
                            modifier = Modifier.size(if (mastheadCollapsed) 32.dp else 50.dp),
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "AI Pulse",
                            style = if (mastheadCollapsed) {
                                MaterialTheme.typography.titleLarge.copy(
                                    fontFamily = FrankRuhlLibreFontFamily,
                                    fontWeight = FontWeight.Black,
                                )
                            } else {
                                MaterialTheme.typography.displaySmall.copy(
                                    fontFamily = FrankRuhlLibreFontFamily,
                                    fontWeight = FontWeight.Black,
                                )
                            },
                            color = Color.White,
                            maxLines = 1,
                        )
                        AnimatedVisibility(
                            visible = !mastheadCollapsed,
                            enter = expandVertically() + fadeIn(),
                            exit = shrinkVertically() + fadeOut(),
                        ) {
                        Column {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = buildString {
                                append(dateLine)
                                if (lastUpdatedLabel.isNotBlank()) {
                                    append("  ·  עודכן $lastUpdatedLabel")
                                }
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.88f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        }
                        }
                    }

                    if (mastheadCollapsed) {
                        IconButton(
                            onClick = { headerSearchExpanded = true },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("masthead_search_expand_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Search,
                                contentDescription = "פתיחת חיפוש וקטגוריות",
                                tint = Color.White,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    } else {
                    IconButton(
                        onClick = onRefresh,
                        modifier = Modifier.testTag("masthead_refresh_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "רענון",
                            tint = Color.White,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    }

                    // Gmail-style circular account menu (no prominent Settings button)
                    AccountAvatarMenu(
                        user = currentUser,
                        onSignIn = onSignIn,
                        onOpenSettings = onOpenSettings,
                        onOpenNotifications = onOpenNotifications,
                        onClearDeviceCache = onClearDeviceCache,
                        onOpenAdminUsers = onOpenAdminUsers,
                        onSignOut = onSignOut,
                    )
                }

                // Editorial pill search + category strip: full at the top,
                // collapsed away while scrolling (search stays one tap away
                // in the sticky row above; profile stays visible there too).
                AnimatedVisibility(
                    visible = !mastheadCollapsed,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut(),
                ) {
                Column {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { next ->
                            onSearchQueryChange(next)
                            if (next.isNotBlank()) searchFiltersExpanded = true
                        },
                        placeholder = {
                            Text(
                                text = "חיפוש כתבות, מודלים או חברות…",
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.Search,
                                contentDescription = "חיפוש",
                                tint = if (searchQuery.isNotBlank() || searchFocused) {
                                    AiPulseMastheadViolet
                                } else {
                                    Color(0xFF525866)
                                },
                            )
                        },
                        trailingIcon = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (searchQuery.isNotBlank()) {
                                    IconButton(
                                        onClick = { onSearchQueryChange("") },
                                        modifier = Modifier.testTag("clear_search_button"),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Close,
                                            contentDescription = "ניקוי חיפוש",
                                            tint = Color(0xFF525866),
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = { searchFiltersExpanded = !searchFiltersExpanded },
                                    modifier = Modifier.testTag("masthead_search_button"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Tune,
                                        contentDescription = if (searchFiltersExpanded) "הסתרת מסנני חיפוש" else "מסנני חיפוש",
                                        tint = if (searchFiltersExpanded || hasActiveFilters) {
                                            AiPulseMastheadViolet
                                        } else {
                                            Color(0xFF525866)
                                        },
                                    )
                                }
                            }
                        },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(
                            onSearch = { onSubmitSearch(searchQuery) },
                        ),
                        singleLine = true,
                        shape = EditorialPillCorner,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = Color.White,
                            unfocusedContainerColor = Color.White,
                            focusedTextColor = Color(0xFF111316),
                            unfocusedTextColor = Color(0xFF111316),
                            focusedPlaceholderColor = Color(0xFF6B7280),
                            unfocusedPlaceholderColor = Color(0xFF6B7280),
                            cursorColor = AiPulseMastheadViolet,
                            focusedBorderColor = Color.White,
                            unfocusedBorderColor = Color.White.copy(alpha = 0.65f),
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 50.dp)
                            .onFocusChanged { state ->
                                searchFocused = state.isFocused
                                if (state.isFocused) {
                                    searchFiltersExpanded = true
                                } else if (searchQuery.isBlank()) {
                                    // Done searching while scrolled: collapse
                                    // back to the small sticky row.
                                    headerSearchExpanded = false
                                }
                            }
                            .testTag("feed_search_input"),
                    )

                    if (searchFiltersExpanded || hasActiveSearch) {
                        // Smart Search: Date range + Source filters (soft pills, zero square borders)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            SearchDateFilter.entries.forEach { df ->
                                val selected = searchFilterState.dateFilter == df
                                Surface(
                                    color = if (selected) Color(0xFF111316) else Color.White,
                                    shape = EditorialPillCorner,
                                    border = if (selected) null else BorderStroke(1.dp, Color.White.copy(alpha = 0.55f)),
                                    tonalElevation = 0.dp,
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .clip(EditorialPillCorner)
                                        .clickable { onDateFilterChange(df) }
                                        .testTag("search_date_${df.name.lowercase()}"),
                                ) {
                                    Box(
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = df.labelHebrew,
                                            style = MaterialTheme.typography.labelMedium.copy(
                                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                            ),
                                            color = if (selected) Color.White else Color(0xFF111316),
                                        )
                                    }
                                }
                            }

                            availableSources.take(10).forEach { source ->
                                val selected = searchFilterState.sourceFilter == source
                                Surface(
                                    color = if (selected) Color(0xFF111316) else Color.White,
                                    shape = EditorialPillCorner,
                                    border = if (selected) null else BorderStroke(1.dp, Color.White.copy(alpha = 0.55f)),
                                    tonalElevation = 0.dp,
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .clip(EditorialPillCorner)
                                        .clickable { onSourceFilterChange(source) },
                                ) {
                                    Box(
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = source,
                                            style = MaterialTheme.typography.labelMedium.copy(
                                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                            ),
                                            color = if (selected) Color.White else Color(0xFF111316),
                                        )
                                    }
                                }
                            }
                        }

                        // Live suggestions when typing OR recent searches when query is empty
                        if (searchSuggestions.isNotEmpty()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = if (searchQuery.isBlank() && recentSearches.isNotEmpty()) "אחרונים:" else "הצעות:",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White.copy(alpha = 0.92f),
                                )
                                val chipItems = if (searchQuery.isBlank() && recentSearches.isNotEmpty()) {
                                    recentSearches
                                } else {
                                    searchSuggestions
                                }
                                chipItems.forEach { term ->
                                    Surface(
                                        color = Color.White,
                                        shape = EditorialPillCorner,
                                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.55f)),
                                        tonalElevation = 0.dp,
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .clip(EditorialPillCorner)
                                            .clickable {
                                                onSearchQueryChange(term)
                                                onSubmitSearch(term)
                                            },
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            if (searchQuery.isBlank() && recentSearches.isNotEmpty()) {
                                                Icon(
                                                    imageVector = Icons.Rounded.History,
                                                    contentDescription = null,
                                                    tint = Color(0xFF525866),
                                                    modifier = Modifier.size(14.dp),
                                                )
                                            }
                                            Text(
                                                text = term,
                                                style = MaterialTheme.typography.labelMedium,
                                                color = Color(0xFF111316),
                                            )
                                        }
                                    }
                                }
                                if (searchQuery.isBlank() && recentSearches.isNotEmpty()) {
                                    TextButton(
                                        onClick = onClearRecentSearches,
                                        modifier = Modifier.heightIn(min = 48.dp),
                                    ) {
                                        Text("נקה", style = MaterialTheme.typography.labelMedium, color = Color.White)
                                    }
                                }
                            }
                        }
                    }
                }

                HairlineRule()

                // Category tabs with muted editorial section colors
                CategoryTabStrip(
                    selectedCategory = selectedCategory,
                    darkMode = darkMode,
                    onSelectCategory = onSelectCategory,
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .background(mastheadAccentGradient),
                )
                }
                }
            }
        }

        // Minimal clean white "הכי חדש" row (zero red TV banner, zero live dot)
        AnimatedVisibility(
            visible = !mastheadCollapsed,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) {
            LatestHeadlineRow(
                article = breakingHeadlines.firstOrNull(),
                onHeadlineClick = onArticleClick,
            )
        }

        if (isOffline && articlesState is DataState.Success && articlesState.data.isNotEmpty()) {
            OfflineCacheBanner(
                lastSyncedFullLabel = lastSyncedFullLabel,
                onRetry = onRefresh,
            )
        }

        PullToRefreshBox(
            isRefreshing = isRefreshing,
            onRefresh = onRefresh,
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
        ) {
            when (articlesState) {
                is DataState.Loading -> {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .widthIn(max = 1120.dp)
                                .padding(horizontal = 16.dp, vertical = 18.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            repeat(3) { index ->
                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    shape = EditorialPanelCorner,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(if (index == 0) 320.dp else 190.dp),
                                ) {}
                            }
                        }
                    }
                }
                is DataState.Error -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(20.dp),
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        ErrorRetryCard(
                            message = articlesState.message,
                            onRetry = onRefresh,
                            isOffline = isOffline,
                            modifier = Modifier.widthIn(max = 640.dp),
                        )
                    }
                }
                is DataState.Success -> {
                    if (filteredArticles.isEmpty()) {
                        EmptyEditionState(
                            hasAnyArticles = articlesState.data.isNotEmpty(),
                            isSearching = hasActiveSearch,
                            isOffline = isOffline,
                            selectedCategory = selectedCategory,
                            darkMode = darkMode,
                            onRefresh = onRefresh,
                            onResetCategory = {
                                if (hasActiveSearch) {
                                    onSearchQueryChange("")
                                    onDateFilterChange(SearchDateFilter.ALL)
                                    onSourceFilterChange(null)
                                } else {
                                    onSelectCategory(NewsCategory.ALL)
                                }
                            },
                        )
                    } else {
                        BoxWithConstraints(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.TopCenter,
                        ) {
                            val isWide = maxWidth >= 700.dp
                            val leadSelection = remember(filteredArticles, hasActiveSearch, leadEvalNowMs) {
                                if (hasActiveSearch) {
                                    com.example.data.LeadSelectionResult(
                                        lead = filteredArticles.first(),
                                        rest = filteredArticles.drop(1),
                                    )
                                } else {
                                    LeadStorySelector.selectLeadAndRest(
                                        articles = filteredArticles,
                                        nowMs = leadEvalNowMs,
                                    )
                                }
                            }
                            val lead = leadSelection.lead!!
                            val feedAfterLead = leadSelection.rest
                            // "הכי חדש": the four newest after the lead, beside
                            // it on wide/tablet-landscape and below it in
                            // portrait (HeroWithHeadlinesSection layout).
                            val sideHeadlines = feedAfterLead
                                .sortedByDescending { it.publishedAtMs }
                                .take(4)
                            val sideIds = sideHeadlines.mapTo(mutableSetOf()) { it.id }
                            val afterSide = feedAfterLead.filterNot { it.id in sideIds }
                            val asymmetricTrio = afterSide.take(3)
                            val remaining = afterSide.drop(3)

                            LazyColumn(
                                state = listState,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .widthIn(max = 1120.dp),
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 18.dp),
                                verticalArrangement = Arrangement.spacedBy(readerSettings.cardDensity.spacingDp.dp),
                            ) {
                                if (!onboardingDone && selectedCategory == NewsCategory.ALL && !hasActiveSearch) {
                                    item(key = "interest_picker") {
                                        InterestOnboardingStrip(
                                            selected = selectedInterests,
                                            onToggle = onToggleInterest,
                                            onDone = { onCompleteOnboarding(selectedInterests) },
                                        )
                                    }
                                }

                                if (hasActiveSearch) {
                                    item(key = "search_summary") {
                                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Text(
                                                    text = buildString {
                                                        append("נמצאו ${filteredArticles.size} כתבות")
                                                        if (searchQuery.isNotBlank()) append(" עבור ״${searchQuery.trim()}״")
                                                        if (searchFilterState.dateFilter != SearchDateFilter.ALL) {
                                                            append(" · ${searchFilterState.dateFilter.labelHebrew}")
                                                        }
                                                        if (!searchFilterState.sourceFilter.isNullOrBlank()) {
                                                            append(" · ${searchFilterState.sourceFilter}")
                                                        }
                                                    },
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.weight(1f),
                                                )
                                                TextButton(
                                                    onClick = {
                                                        onSearchQueryChange("")
                                                        onDateFilterChange(SearchDateFilter.ALL)
                                                        onSourceFilterChange(null)
                                                    },
                                                    modifier = Modifier.testTag("search_reset_button"),
                                                ) {
                                                    Text("נקה הכול", style = MaterialTheme.typography.labelLarge)
                                                }
                                            }
                                            HairlineRule()
                                        }
                                    }
                                }

                                if (newSinceLastVisitArticles.isNotEmpty() &&
                                    selectedCategory == NewsCategory.ALL &&
                                    !hasActiveSearch
                                ) {
                                    item(key = "new_since_last_visit") {
                                        NewSinceLastVisitBlock(
                                            articles = newSinceLastVisitArticles.take(4),
                                            readIds = readIds,
                                            darkMode = darkMode,
                                            onArticleClick = onArticleClick,
                                        )
                                    }
                                }

                                // Honest freshness note: when nothing genuinely new
                                // arrived for hours (e.g. Shabbat quiet), say so
                                // instead of letting the same lead look frozen.
                                val newestArticleMs = filteredArticles.maxOfOrNull { it.publishedAtMs } ?: 0L
                                val newestAgeHours = if (newestArticleMs > 0L) {
                                    (leadEvalNowMs - newestArticleMs).coerceAtLeast(0L) / 3_600_000L
                                } else {
                                    0L
                                }
                                if (!hasActiveSearch && newestAgeHours >= 4L) {
                                    item(key = "freshness_note") {
                                        Text(
                                            text = "אין כתבה חדשה מהשעות האחרונות · הכתבה האחרונה מלפני כ־$newestAgeHours שעות",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }

                                // Hero: Opaque elevated lead card + independent side headlines card
                                item(key = "hero_lead_${lead.id}") {
                                    HeroWithHeadlinesSection(
                                        showImages = readerSettings.showImages && !readerSettings.dataSaver,
                                        lead = lead,
                                        sideHeadlines = sideHeadlines,
                                        readIds = readIds,
                                        isWide = isWide,
                                        darkMode = darkMode,
                                        leadSaved = isArticleSaved(lead),
                                        followedArticleIds = followedArticleIds,
                                        duplicateImageIds = duplicateImageArticleIds,
                                        suppressedImageIds = suppressedImageArticleIds,
                                        onArticleClick = onArticleClick,
                                        onSaveLead = { onSaveClick(lead) },
                                        onLongPress = { pendingHideArticle = it },
                                    )
                                }

                                // Keep the compact daily briefing directly below the lead and its side headlines.
                                if (dailyBriefingArticles.isNotEmpty() &&
                                    selectedCategory == NewsCategory.ALL &&
                                    !hasActiveSearch
                                ) {
                                    item(key = "daily_briefing") {
                                        DailyBriefingCard(
                                            articles = dailyBriefingArticles.take(3),
                                            readIds = readIds,
                                            darkMode = darkMode,
                                            onArticleClick = onArticleClick,
                                        )
                                    }
                                }

                                // "במעקב שלי": matching articles get their own
                                // area; nothing else is hidden or reordered.
                                if (hasFollowPreferences &&
                                    selectedCategory == NewsCategory.ALL &&
                                    !hasActiveSearch
                                ) {
                                    item(key = "followed_articles") {
                                        FollowedArticlesBlock(
                                            articles = followedArticles.take(4),
                                            readIds = readIds,
                                            darkMode = darkMode,
                                            onArticleClick = onArticleClick,
                                            onOpenSettings = onOpenSettings,
                                        )
                                    }
                                }

                                // Asymmetric grid of distinct opaque cards
                                if (asymmetricTrio.isNotEmpty()) {
                                    item(key = "asymmetric_trio") {
                                        AsymmetricTrioSection(
                                            showImages = readerSettings.showImages && !readerSettings.dataSaver,
                                            articles = asymmetricTrio,
                                            readIds = readIds,
                                            isWide = isWide,
                                            darkMode = darkMode,
                                            followedArticleIds = followedArticleIds,
                                            duplicateImageIds = duplicateImageArticleIds,
                                            suppressedImageIds = suppressedImageArticleIds,
                                            onArticleClick = onArticleClick,
                                            isArticleSaved = isArticleSaved,
                                            onSaveClick = onSaveClick,
                                            onLongPress = { pendingHideArticle = it },
                                        )
                                    }
                                }

                                if (selectedCategory == NewsCategory.ALL) {
                                    if (mostReadArticles.isNotEmpty()) {
                                        item(key = "most_read") {
                                            MostReadBlock(
                                                articles = mostReadArticles,
                                                readIds = readIds,
                                                darkMode = darkMode,
                                                onArticleClick = onArticleClick,
                                            )
                                        }
                                    }

                                    if (longReadArticles.isNotEmpty()) {
                                        item(key = "long_read") {
                                            LongReadBlock(
                                                articles = longReadArticles,
                                                readIds = readIds,
                                                isWide = isWide,
                                                darkMode = darkMode,
                                                onArticleClick = onArticleClick,
                                            )
                                        }
                                    }

                                    if (glossaryTerms.isNotEmpty()) {
                                        item(key = "glossary") {
                                            GlossaryBlock(
                                                terms = glossaryTerms,
                                                expanded = glossaryExpanded,
                                                onToggleExpand = { glossaryExpanded = !glossaryExpanded },
                                            )
                                        }
                                    }
                                }

                                if (remaining.isNotEmpty()) {
                                    item(key = "more_heading") {
                                        val headingAccent = categoryAccentColor(selectedCategory, darkMode)
                                        SectionHeading(
                                            title = if (selectedCategory == NewsCategory.ALL) {
                                                "עוד מהגיליון"
                                            } else {
                                                selectedCategory.labelHebrew
                                            },
                                            subtitle = "החלקה או לחיצה ארוכה להסרה מהמכשיר",
                                            accentColor = headingAccent,
                                            modifier = Modifier.padding(top = 4.dp),
                                        )
                                    }

                                    itemsIndexed(
                                        remaining,
                                        key = { _, article -> article.id },
                                    ) { index, article ->
                                        SwipeableArticleRow(
                                            showImages = readerSettings.showImages && !readerSettings.dataSaver,
                                            article = article,
                                            patternIndex = index,
                                            isRead = article.id in readIds,
                                            isFollowed = article.id in followedArticleIds,
                                            darkMode = darkMode,
                                            saved = isArticleSaved(article),
                                            forceFallback = article.id in duplicateImageArticleIds,
                                            suppressImage = article.id in suppressedImageArticleIds,
                                            onClick = { onArticleClick(article) },
                                            onSave = { onSaveClick(article) },
                                            onDismissFromDevice = { onHideArticle(article) },
                                            onLongPress = { pendingHideArticle = article },
                                        )
                                    }
                                }

                                // Pagination footer (startAfter 20 at a time)
                                item(key = "pagination_footer") {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(top = 6.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        HairlineRule()
                                        Spacer(Modifier.height(4.dp))
                                        when {
                                            isLoadingMore -> {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                                ) {
                                                    CircularProgressIndicator(
                                                        color = MaterialTheme.colorScheme.primary,
                                                        strokeWidth = 2.dp,
                                                        modifier = Modifier.size(18.dp),
                                                    )
                                                    Text(
                                                        text = "טוען $ARTICLES_PAGE_SIZE כתבות נוספות",
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    )
                                                }
                                            }
                                            hasMoreArticles -> {
                                                OutlinedButton(
                                                    onClick = onLoadMore,
                                                    shape = EditorialPillCorner,
                                                    modifier = Modifier
                                                        .height(48.dp)
                                                        .testTag("load_more_articles_button"),
                                                ) {
                                                    Text(
                                                        text = "טען עוד כתבות",
                                                        style = MaterialTheme.typography.labelLarge,
                                                    )
                                                }
                                            }
                                            else -> {
                                                Text(
                                                    text = "הצגת ${filteredArticles.size} כתבות  ·  הגעת לסוף הארכיון הזמין",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                        }
                                        Text(
                                            text = "AI Pulse  ·  מטמון מקומי שמור עד 30 יום / 300 כתבות",
                                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Normal),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        TextButton(
                                            onClick = {
                                                coroutineScope.launch {
                                                    listState.animateScrollToItem(0)
                                                }
                                            },
                                            modifier = Modifier
                                                .heightIn(min = 48.dp)
                                                .testTag("back_to_top_button"),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.KeyboardArrowUp,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp),
                                            )
                                            Spacer(Modifier.width(4.dp))
                                            Text("חזרה לראש הגיליון", style = MaterialTheme.typography.labelLarge)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (pendingHideArticle != null) {
        val target = pendingHideArticle!!
        AlertDialog(
            onDismissRequest = { pendingHideArticle = null },
            shape = EditorialDialogCorner,
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text("הסרת כתבה מהמכשיר") },
            text = {
                Text(
                    "להסיר את ״${target.title}״ מהתצוגה במכשיר זה בלבד? הכתבה נשארת בשרת ואינה נמחקת למשתמשים אחרים."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingHideArticle = null
                        onHideArticle(target)
                    },
                    modifier = Modifier.testTag("confirm_hide_article_button"),
                ) {
                    Text("הסר מהמכשיר", color = MaterialTheme.colorScheme.primary)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingHideArticle = null }) {
                    Text("ביטול")
                }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun SwipeableArticleRow(
    article: NewsArticle,
    patternIndex: Int = 0,
    isRead: Boolean,
    isFollowed: Boolean = false,
    darkMode: Boolean,
    saved: Boolean,
    forceFallback: Boolean = false,
    suppressImage: Boolean = false,
    onClick: () -> Unit,
    onSave: () -> Unit,
    onDismissFromDevice: () -> Unit,
    onLongPress: () -> Unit,
    showImages: Boolean = true,
) {
    val dismissState = rememberSwipeToDismissBoxState(
        confirmValueChange = { value ->
            if (value == SwipeToDismissBoxValue.StartToEnd || value == SwipeToDismissBoxValue.EndToStart) {
                onDismissFromDevice()
                true
            } else {
                false
            }
        }
    )

    val isActivelySwiping =
        dismissState.targetValue != SwipeToDismissBoxValue.Settled ||
            dismissState.currentValue != SwipeToDismissBoxValue.Settled

    SwipeToDismissBox(
        state = dismissState,
        backgroundContent = {
            // Render delete text ONLY while actively swiping to prevent ghost text bleeding behind cards
            if (isActivelySwiping) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.primaryContainer, EditorialCorner)
                        .padding(horizontal = 20.dp),
                    contentAlignment = Alignment.CenterEnd,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "הסרה מהמכשיר",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Icon(
                            imageVector = Icons.Outlined.DeleteOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background)
                )
            }
        },
        content = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.background),
            ) {
                Box(modifier = Modifier.padding(vertical = 12.dp)) {
                    EditorialRowStory(
                        showImages = showImages,
                        article = article,
                        isRead = isRead,
                        isFollowed = isFollowed,
                        darkMode = darkMode,
                        saved = saved,
                        forceFallback = forceFallback,
                        suppressImage = suppressImage,
                        // Planned magazine rhythm in the long tail:
                        // standard, standard, compact, standard, wide
                        // feature, compact — never an equal grid.
                        layout = when (patternIndex % 6) {
                            2, 5 -> RowStoryLayout.COMPACT
                            4 -> RowStoryLayout.FEATURE
                            else -> RowStoryLayout.STANDARD
                        },
                        onClick = onClick,
                        onSave = onSave,
                        onLongPress = onLongPress,
                    )
                }
                HairlineRule()
            }
        },
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HeroWithHeadlinesSection(
    lead: NewsArticle,
    sideHeadlines: List<NewsArticle>,
    readIds: Set<String>,
    isWide: Boolean,
    darkMode: Boolean,
    leadSaved: Boolean,
    followedArticleIds: Set<String> = emptySet(),
    duplicateImageIds: Set<String> = emptySet(),
    suppressedImageIds: Set<String> = emptySet(),
    onArticleClick: (NewsArticle) -> Unit,
    onSaveLead: () -> Unit,
    onLongPress: (NewsArticle) -> Unit,
    showImages: Boolean = true,
) {
    val leadAccent = categoryAccentColor(lead.categoryEnum, darkMode)
    val leadIsRead = lead.id in readIds

    val leadColumn: @Composable (Modifier) -> Unit = { mod ->
        Column(
            modifier = mod
                .background(MaterialTheme.colorScheme.background)
                .semantics {
                    stateDescription = if (leadIsRead) "כתבה שנקראה" else "כתבה שלא נקראה"
                }
                .combinedClickable(
                    onClick = { onArticleClick(lead) },
                    onLongClick = { onLongPress(lead) },
                )
                .testTag("lead_article_card"),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ArticleImage(
                imageUrl = if (showImages) lead.imageUrl else "",
                contentDescription = lead.title,
                credit = lead.imageCredit,
                license = lead.imageLicense,
                origin = lead.imageOrigin,
                thumbnailUrl = lead.imageThumbnailUrl,
                fallbackImageUrl = lead.fallbackImageUrl,
                fallbackThumbnailUrl = lead.fallbackImageThumbnailUrl,
                fallbackImageCredit = lead.fallbackImageCredit,
                fallbackImageLicense = lead.fallbackImageLicense,
                aspectRatio = if (isWide) 2.15f else 16f / 10f,
                forceFallback = lead.id in duplicateImageIds,
                suppressImage = lead.id in suppressedImageIds,
                maxWidthPx = 1080,
                maxHeightPx = 675,
                cacheKey = articleImageCacheKey(lead, reader = false),
                sourceUrl = lead.sourceUrl,
                category = lead.categoryEnum,
                darkMode = darkMode,
            )
            KickerLabel(
                text = buildString {
                    append(lead.headlineBadgeLabel.ifBlank { "כותרת ראשית" })
                    append("  ·  ")
                    append(lead.categoryEnum.labelHebrew)
                    if (lead.id in followedArticleIds) append("  ·  במעקב")
                },
                accentColor = leadAccent,
            )
            Text(
                text = lead.title,
                style = MaterialTheme.typography.displaySmall.copy(
                    fontWeight = if (leadIsRead) FontWeight.SemiBold else FontWeight.Black,
                ),
                color = if (leadIsRead) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onBackground,
            )
            if (lead.summary.isNotBlank()) {
                Text(
                    text = lead.summary,
                    style = EditorialDeckStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            ArticleBylineRow(
                article = lead,
                isRead = leadIsRead,
                saved = leadSaved,
                onSave = onSaveLead,
            )
            HairlineRule()
        }
    }

    val sideColumn: @Composable (Modifier) -> Unit = { mod ->
        Column(
            modifier = mod.background(MaterialTheme.colorScheme.background),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SectionHeading(
                title = "הכי חדש",
                accentColor = categoryAccentColor(NewsCategory.ALL, darkMode),
            )
            sideHeadlines.forEachIndexed { idx, article ->
                val accent = categoryAccentColor(article.categoryEnum, darkMode)
                val isRead = article.id in readIds
                if (idx > 0) HairlineRule()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics {
                            stateDescription = if (isRead) "כתבה שנקראה" else "כתבה שלא נקראה"
                        }
                        .combinedClickable(
                            onClick = { onArticleClick(article) },
                            onLongClick = { onLongPress(article) },
                        )
                        .padding(vertical = 4.dp)
                        .testTag("side_headline_$idx"),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        KickerLabel(
                            text = buildString {
                                article.headlineBadgeLabel.takeIf { it.isNotBlank() }?.let {
                                    append(it)
                                    append(" · ")
                                }
                                append(article.categoryEnum.labelHebrew)
                                if (article.id in followedArticleIds) append(" · במעקב")
                            },
                            accentColor = accent,
                        )
                        Text(
                            text = article.title,
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontWeight = if (isRead) FontWeight.Normal else FontWeight.Bold,
                            ),
                            color = if (isRead) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onBackground,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = buildString {
                                append(article.displaySourceName)
                                val time = article.publishedTimeLabel.ifBlank { article.publishedDateLabel }
                                if (time.isNotBlank()) {
                                    if (isNotEmpty()) append("  ·  ")
                                    append(time)
                                }
                                if (isRead) {
                                    if (isNotEmpty()) append("  ·  ")
                                    append("נקרא")
                                }
                            },
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Normal),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    ArticleImage(
                        imageUrl = if (showImages) article.imageUrl else "",
                        contentDescription = article.title,
                        credit = article.imageCredit,
                        license = article.imageLicense,
                        origin = article.imageOrigin,
                        thumbnailUrl = article.imageThumbnailUrl,
                        fallbackImageUrl = article.fallbackImageUrl,
                        fallbackThumbnailUrl = article.fallbackImageThumbnailUrl,
                        fallbackImageCredit = article.fallbackImageCredit,
                        fallbackImageLicense = article.fallbackImageLicense,
                        aspectRatio = 16f / 10f,
                        showCredit = false,
                        forceFallback = article.id in duplicateImageIds,
                        suppressImage = article.id in suppressedImageIds,
                        maxWidthPx = 720,
                        maxHeightPx = 450,
                        cacheKey = articleImageCacheKey(article, reader = false),
                        sourceUrl = article.sourceUrl,
                        category = article.categoryEnum,
                        darkMode = darkMode,
                        modifier = Modifier.width(138.dp),
                    )
                }
            }
            HairlineRule()
        }
    }

    if (isWide && sideHeadlines.isNotEmpty()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            verticalAlignment = Alignment.Top,
        ) {
            leadColumn(Modifier.weight(1.42f))
            VerticalDivider(
                thickness = 1.dp,
                color = MaterialTheme.colorScheme.outline,
                modifier = Modifier.heightIn(min = 380.dp),
            )
            sideColumn(Modifier.weight(1f))
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            leadColumn(Modifier.fillMaxWidth())
            if (sideHeadlines.isNotEmpty()) {
                sideColumn(Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun CategoryTabStrip(
    selectedCategory: NewsCategory,
    darkMode: Boolean,
    onSelectCategory: (NewsCategory) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        NewsCategory.entries.forEach { category ->
            val selected = category == selectedCategory
            Column(
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .clickable { onSelectCategory(category) }
                    .padding(top = 10.dp, bottom = 8.dp)
                    .testTag("category_tab_${category.id}"),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = category.labelHebrew,
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    ),
                    color = if (selected) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
                Spacer(Modifier.height(6.dp))
                Box(
                    modifier = Modifier
                        .width(28.dp)
                        .height(3.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(
                            if (selected) categoryAccentColor(category, darkMode)
                            else Color.Transparent
                        )
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InterestOnboardingStrip(
    selected: Set<String>,
    onToggle: (String) -> Unit,
    onDone: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = EditorialPanelCorner,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        tonalElevation = 0.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                KickerLabel(text = "התאמה אישית של הגיליון")
                TextButton(
                    onClick = onDone,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("interests_done_button"),
                ) {
                    Text("סיום", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                }
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ReaderInterest.entries.forEach { interest ->
                    val isSelected = interest.id in selected
                    Surface(
                        color = if (isSelected) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.surface,
                        shape = EditorialPillCorner,
                        border = if (isSelected) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        tonalElevation = 0.dp,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .clip(EditorialPillCorner)
                            .clickable { onToggle(interest.id) },
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = interest.labelHebrew,
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                ),
                                color = if (isSelected) MaterialTheme.colorScheme.background else MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ContinueReadingStrip(
    title: String,
    weeklyCount: Int,
    onClick: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = EditorialCorner,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        tonalElevation = 0.dp,
        modifier = Modifier
            .fillMaxWidth()
            .clip(EditorialCorner)
            .clickable(enabled = title.isNotBlank(), onClick = onClick)
            .testTag("continue_reading_strip"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            if (title.isNotBlank()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f),
                ) {
                    KickerLabel(text = "המשך קריאה")
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = title,
                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            } else {
                Spacer(Modifier.weight(1f))
            }
            if (weeklyCount > 0) {
                Text(
                    text = "קראת $weeklyCount השבוע",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Normal),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 10.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AsymmetricTrioSection(
    articles: List<NewsArticle>,
    readIds: Set<String>,
    isWide: Boolean,
    darkMode: Boolean,
    followedArticleIds: Set<String> = emptySet(),
    duplicateImageIds: Set<String> = emptySet(),
    suppressedImageIds: Set<String> = emptySet(),
    onArticleClick: (NewsArticle) -> Unit,
    isArticleSaved: (NewsArticle) -> Boolean,
    onSaveClick: (NewsArticle) -> Unit,
    onLongPress: (NewsArticle) -> Unit,
    showImages: Boolean = true,
) {
    val first = articles.getOrNull(0) ?: return
    val rest = articles.drop(1)
    val firstAccent = categoryAccentColor(first.categoryEnum, darkMode)
    val firstIsRead = first.id in readIds

    if (isWide && rest.isNotEmpty()) {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(20.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Column(
                    modifier = Modifier
                        .weight(1.22f)
                        .semantics {
                            stateDescription = if (firstIsRead) "כתבה שנקראה" else "כתבה שלא נקראה"
                        }
                        .combinedClickable(
                            onClick = { onArticleClick(first) },
                            onLongClick = { onLongPress(first) },
                        )
                        .testTag("article_card_${first.id}"),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    ArticleImage(
                        imageUrl = if (showImages) first.imageUrl else "",
                        contentDescription = first.title,
                        credit = first.imageCredit,
                        license = first.imageLicense,
                        origin = first.imageOrigin,
                        thumbnailUrl = first.imageThumbnailUrl,
                        fallbackImageUrl = first.fallbackImageUrl,
                        fallbackThumbnailUrl = first.fallbackImageThumbnailUrl,
                        fallbackImageCredit = first.fallbackImageCredit,
                        fallbackImageLicense = first.fallbackImageLicense,
                        aspectRatio = 4f / 3f,
                        forceFallback = first.id in duplicateImageIds,
                        suppressImage = first.id in suppressedImageIds,
                        maxWidthPx = 1080,
                        maxHeightPx = 810,
                        cacheKey = articleImageCacheKey(first, reader = false),
                        sourceUrl = first.sourceUrl,
                        category = first.categoryEnum,
                        darkMode = darkMode,
                    )
                    KickerLabel(
                        text = buildString {
                            first.headlineBadgeLabel.takeIf { it.isNotBlank() }?.let { append("$it  ·  ") }
                            append(first.categoryEnum.labelHebrew)
                            if (first.id in followedArticleIds) append("  ·  במעקב")
                        },
                        accentColor = firstAccent,
                    )
                    Text(
                        text = first.title,
                        style = MaterialTheme.typography.headlineMedium.copy(
                            fontWeight = if (firstIsRead) FontWeight.Medium else FontWeight.Bold,
                        ),
                        color = if (firstIsRead) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onBackground,
                    )
                    if (first.summary.isNotBlank()) {
                        Text(
                            text = first.summary,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    ArticleBylineRow(
                        article = first,
                        isRead = firstIsRead,
                        saved = isArticleSaved(first),
                        onSave = { onSaveClick(first) },
                    )
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    rest.forEachIndexed { idx, article ->
                        if (idx > 0) HairlineRule()
                        EditorialRowStory(
                            article = article,
                            isRead = article.id in readIds,
                            isFollowed = article.id in followedArticleIds,
                            darkMode = darkMode,
                            saved = isArticleSaved(article),
                            forceFallback = article.id in duplicateImageIds,
                            suppressImage = article.id in suppressedImageIds,
                            onClick = { onArticleClick(article) },
                            onSave = { onSaveClick(article) },
                            onLongPress = { onLongPress(article) },
                        )
                    }
                }
            }
            HairlineRule()
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            articles.forEachIndexed { idx, article ->
                val isRead = article.id in readIds
                if (idx > 0) HairlineRule()
                if (idx == 0) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .semantics {
                                stateDescription = if (isRead) "כתבה שנקראה" else "כתבה שלא נקראה"
                            }
                            .combinedClickable(
                                onClick = { onArticleClick(article) },
                                onLongClick = { onLongPress(article) },
                            )
                            .testTag("article_card_${article.id}"),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        ArticleImage(
                            imageUrl = if (showImages) article.imageUrl else "",
                            contentDescription = article.title,
                            credit = article.imageCredit,
                            license = article.imageLicense,
                            origin = article.imageOrigin,
                            thumbnailUrl = article.imageThumbnailUrl,
                            fallbackImageUrl = article.fallbackImageUrl,
                            fallbackThumbnailUrl = article.fallbackImageThumbnailUrl,
                            fallbackImageCredit = article.fallbackImageCredit,
                            fallbackImageLicense = article.fallbackImageLicense,
                            aspectRatio = 4f / 3f,
                            forceFallback = article.id in duplicateImageIds,
                            suppressImage = article.id in suppressedImageIds,
                            maxWidthPx = 1080,
                            maxHeightPx = 810,
                            cacheKey = articleImageCacheKey(article, reader = false),
                            sourceUrl = article.sourceUrl,
                            category = article.categoryEnum,
                            darkMode = darkMode,
                        )
                        KickerLabel(
                            text = buildString {
                                article.headlineBadgeLabel.takeIf { it.isNotBlank() }?.let { append("$it  ·  ") }
                                append(article.categoryEnum.labelHebrew)
                                if (article.id in followedArticleIds) append("  ·  במעקב")
                            },
                            accentColor = categoryAccentColor(article.categoryEnum, darkMode),
                        )
                        Text(
                            text = article.title,
                            style = MaterialTheme.typography.headlineSmall.copy(
                                fontWeight = if (isRead) FontWeight.Medium else FontWeight.Bold,
                            ),
                            color = if (isRead) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onBackground,
                        )
                        if (article.summary.isNotBlank()) {
                            Text(
                                text = article.summary,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        ArticleBylineRow(
                            article = article,
                            isRead = isRead,
                            saved = isArticleSaved(article),
                            onSave = { onSaveClick(article) },
                        )
                    }
                } else {
                    EditorialRowStory(
                        article = article,
                        isRead = isRead,
                        isFollowed = article.id in followedArticleIds,
                        darkMode = darkMode,
                        saved = isArticleSaved(article),
                        forceFallback = article.id in duplicateImageIds,
                        suppressImage = article.id in suppressedImageIds,
                        onClick = { onArticleClick(article) },
                        onSave = { onSaveClick(article) },
                        onLongPress = { onLongPress(article) },
                    )
                }
            }
            HairlineRule()
        }
    }
}

private enum class RowStoryLayout { STANDARD, COMPACT, FEATURE }

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EditorialRowStory(
    article: NewsArticle,
    isRead: Boolean,
    isFollowed: Boolean = false,
    darkMode: Boolean,
    saved: Boolean,
    forceFallback: Boolean = false,
    suppressImage: Boolean = false,
    layout: RowStoryLayout = RowStoryLayout.STANDARD,
    onClick: () -> Unit,
    onSave: () -> Unit,
    onLongPress: () -> Unit,
    showImages: Boolean = true,
) {
    val accent = categoryAccentColor(article.categoryEnum, darkMode)

    val textColumn: @Composable (Modifier) -> Unit = { mod ->
        Column(
            modifier = mod,
            verticalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            KickerLabel(
                text = buildString {
                    article.headlineBadgeLabel.takeIf { it.isNotBlank() }?.let { append("$it  ·  ") }
                    append(article.categoryEnum.labelHebrew)
                    if (isFollowed) append("  ·  במעקב")
                },
                accentColor = accent,
            )
            Text(
                text = article.title,
                style = when (layout) {
                    RowStoryLayout.FEATURE -> MaterialTheme.typography.headlineMedium
                    RowStoryLayout.COMPACT -> MaterialTheme.typography.titleMedium
                    RowStoryLayout.STANDARD -> MaterialTheme.typography.titleLarge
                }.copy(
                    fontWeight = if (isRead) FontWeight.Medium else FontWeight.Bold,
                ),
                color = if (isRead) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onBackground,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            if (article.summary.isNotBlank()) {
                Text(
                    text = article.summary,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            ArticleBylineRow(article = article, isRead = isRead, saved = saved, onSave = onSave)
        }
    }

    val image: @Composable (Modifier) -> Unit = { mod ->
        ArticleImage(
            imageUrl = if (showImages) article.imageUrl else "",
            contentDescription = article.title,
            credit = article.imageCredit,
            license = article.imageLicense,
            origin = article.imageOrigin,
            thumbnailUrl = article.imageThumbnailUrl,
            fallbackImageUrl = article.fallbackImageUrl,
            fallbackThumbnailUrl = article.fallbackImageThumbnailUrl,
            fallbackImageCredit = article.fallbackImageCredit,
            fallbackImageLicense = article.fallbackImageLicense,
            aspectRatio = if (layout == RowStoryLayout.FEATURE) 2.15f else 16f / 9f,
            showCredit = layout == RowStoryLayout.FEATURE,
            forceFallback = forceFallback,
            suppressImage = suppressImage,
            maxWidthPx = 1080,
            maxHeightPx = 608,
            cacheKey = articleImageCacheKey(article, reader = false),
            sourceUrl = article.sourceUrl,
            category = article.categoryEnum,
            darkMode = darkMode,
            modifier = mod,
        )
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .semantics {
                stateDescription = if (isRead) "כתבה שנקראה" else "כתבה שלא נקראה"
            }
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongPress,
            )
            .testTag("article_card_${article.id}"),
    ) {
        val rowMaxWidth = maxWidth
        when {
            layout == RowStoryLayout.FEATURE -> {
                // Wide feature card: full-width image above a larger headline.
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    image(Modifier.fillMaxWidth())
                    textColumn(Modifier.fillMaxWidth())
                }
            }
            layout == RowStoryLayout.COMPACT -> {
                // Compact card: small fixed-ratio thumb beside the text.
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    textColumn(Modifier.weight(1f))
                    image(Modifier.width(if (rowMaxWidth >= 700.dp) 240.dp else 132.dp))
                }
            }
            rowMaxWidth >= 700.dp -> {
                // Tablet: large 340dp image beside the text, still a clean white row.
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    textColumn(Modifier.weight(1f))
                    image(Modifier.width(340.dp))
                }
            }
            else -> {
                // Narrow: full-width 16:9 image above the headline.
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    image(Modifier.fillMaxWidth())
                    textColumn(Modifier.fillMaxWidth())
                }
            }
        }
    }
}

@Composable
private fun MostReadBlock(
    articles: List<NewsArticle>,
    readIds: Set<String>,
    darkMode: Boolean,
    onArticleClick: (NewsArticle) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SectionHeading(
            title = "הנקראים ביותר",
            subtitle = "דירוג עורכים",
            accentColor = MaterialTheme.colorScheme.onBackground,
        )
        articles.forEachIndexed { index, article ->
            val accent = categoryAccentColor(article.categoryEnum, darkMode)
            val isRead = article.id in readIds
            if (index > 0) HairlineRule()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics {
                        stateDescription = if (isRead) "כתבה שנקראה" else "כתבה שלא נקראה"
                    }
                    .clickable { onArticleClick(article) }
                    .padding(vertical = 4.dp)
                    .testTag("most_read_$index"),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text(
                    text = String.format("%02d", index + 1),
                    style = EditorialRankStyle,
                    color = accent,
                    modifier = Modifier.width(38.dp),
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = article.title,
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = if (isRead) FontWeight.Normal else FontWeight.Bold,
                        ),
                        color = if (isRead) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onBackground,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = buildString {
                            append("${article.displaySourceName}  ·  ${article.readTimeMinutes} דקות קריאה")
                            if (isRead) append("  ·  נקרא")
                        },
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Normal),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        HairlineRule()
    }
}

@Composable
private fun LongReadBlock(
    articles: List<NewsArticle>,
    readIds: Set<String>,
    isWide: Boolean,
    darkMode: Boolean,
    onArticleClick: (NewsArticle) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        SectionHeading(
            title = "המבט הארוך",
            subtitle = "קריאת עומק",
            accentColor = MaterialTheme.colorScheme.onBackground,
        )
        val chunkSize = if (isWide) 2 else 1
        articles.chunked(chunkSize).forEachIndexed { rowIdx, row ->
            if (rowIdx > 0) HairlineRule()
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                row.forEach { article ->
                    val accent = categoryAccentColor(article.categoryEnum, darkMode)
                    val isRead = article.id in readIds
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .semantics {
                                stateDescription = if (isRead) "כתבה שנקראה" else "כתבה שלא נקראה"
                            }
                            .clickable { onArticleClick(article) }
                            .padding(vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        KickerLabel(
                            text = buildString {
                                append("${article.categoryEnum.labelHebrew}  ·  ${article.readTimeMinutes} דקות")
                                if (isRead) append("  ·  נקרא")
                            },
                            accentColor = accent,
                        )
                        Text(
                            text = article.title,
                            style = MaterialTheme.typography.titleLarge.copy(
                                fontWeight = if (isRead) FontWeight.Normal else FontWeight.Bold,
                            ),
                            color = if (isRead) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onBackground,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (article.summary.isNotBlank()) {
                            Text(
                                text = article.summary,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                if (row.size < chunkSize) Spacer(Modifier.weight(1f))
            }
        }
        HairlineRule()
    }
}

@Composable
private fun GlossaryBlock(
    terms: List<GlossaryEntry>,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
) {
    val shown = if (expanded) terms else terms.take(4)
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SectionHeading(title = "מילון המונחים", subtitle = "${terms.size} מונחים שנאספו")
        shown.forEachIndexed { idx, entry ->
            if (idx > 0) HairlineRule()
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = entry.term,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = entry.simple,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
        if (terms.size > 4) {
            TextButton(
                onClick = onToggleExpand,
                modifier = Modifier.testTag("glossary_toggle_button"),
            ) {
                Text(
                    text = if (expanded) "הצג פחות" else "הצג את כל ${terms.size} המונחים",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                )
            }
        }
        HairlineRule()
    }
}

@Composable
private fun ArticleBylineRow(
    article: NewsArticle,
    isRead: Boolean,
    saved: Boolean,
    onSave: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = buildString {
                append(article.displaySourceName)
                val timeLabel = article.publishedTimeLabel
                    .ifBlank { article.publishedDateLabel }
                if (timeLabel.isNotBlank()) {
                    if (isNotEmpty()) append("  ·  ")
                    append(timeLabel)
                }
                if (isNotEmpty()) append("  ·  ")
                append("${article.readTimeMinutes} דק׳")
            },
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Normal),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (isRead) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                modifier = Modifier
                    .background(MaterialTheme.colorScheme.surfaceVariant, EditorialCorner)
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Done,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(12.dp),
                )
                Text(
                    text = "נקרא",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        IconButton(
            onClick = onSave,
            modifier = Modifier
                .size(48.dp)
                .testTag("save_article_btn_${article.id}"),
        ) {
            Icon(
                imageVector = if (saved) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,
                contentDescription = if (saved) "נשמר" else "שמור",
                tint = if (saved) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun EmptyEditionState(
    hasAnyArticles: Boolean,
    isSearching: Boolean,
    isOffline: Boolean,
    selectedCategory: NewsCategory,
    darkMode: Boolean,
    onRefresh: () -> Unit,
    onResetCategory: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surface,
            shape = EditorialPanelCorner,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            tonalElevation = 0.dp,
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 520.dp),
        ) {
            Column(
                modifier = Modifier.padding(28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                if (isOffline && !hasAnyArticles) {
                    Icon(
                        imageVector = Icons.Rounded.CloudOff,
                        contentDescription = "אין חיבור לאינטרנט",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(28.dp),
                    )
                }
                KickerLabel(
                    text = when {
                        isOffline && !hasAnyArticles -> "אין חיבור לאינטרנט"
                        isSearching -> "חיפוש בגיליון"
                        hasAnyArticles -> selectedCategory.labelHebrew
                        else -> "מהדורת היום"
                    },
                    accentColor = categoryAccentColor(selectedCategory, darkMode),
                )
                Text(
                    text = when {
                        isOffline && !hasAnyArticles -> "המכשיר מנותק מהרשת כרגע"
                        isSearching -> "לא נמצאו כתבות תואמות לחיפוש"
                        hasAnyArticles -> "אין כרגע כתבות במדור זה"
                        else -> "אין כתבות במטמון המכשיר"
                    },
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onBackground,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = when {
                        isOffline && !hasAnyArticles -> "אין כתבות שמורות במטמון. התחברו ל-Wi‑Fi או לרשת הסלולרית ולחצו על ניסיון חוזר."
                        isSearching -> "נסו מילה קצרה יותר או נקו את החיפוש כדי לחזור לגיליון."
                        hasAnyArticles -> "ניתן לחזור למדור הכול כדי לקרוא את יתר הידיעות העדכניות."
                        else -> "לחצו על רענון או משכו למטה כדי לטעון את $ARTICLES_PAGE_SIZE הכתבות העדכניות מהשרת."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Button(
                    onClick = if (isSearching || hasAnyArticles) onResetCategory else onRefresh,
                    shape = EditorialPillCorner,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.onBackground,
                        contentColor = MaterialTheme.colorScheme.background,
                    ),
                    modifier = Modifier.height(48.dp),
                ) {
                    Text(
                        when {
                            isOffline && !hasAnyArticles -> "ניסיון חוזר"
                            isSearching -> "נקה חיפוש"
                            hasAnyArticles -> "לכל המדורים"
                            else -> "רענון"
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun OfflineCacheBanner(
    lastSyncedFullLabel: String,
    onRetry: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 0.dp,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("offline_cache_banner"),
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.CloudOff,
                    contentDescription = "מצב לא מקוון",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "אין חיבור לאינטרנט · מוצגות כתבות שמורות מהמכשיר",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (lastSyncedFullLabel.isNotBlank()) {
                        Text(
                            text = "סנכרון אחרון: $lastSyncedFullLabel",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Normal),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                }
                TextButton(
                    onClick = onRetry,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("offline_banner_retry_button"),
                ) {
                    Text("ניסיון חוזר", style = MaterialTheme.typography.labelLarge)
                }
            }
            HairlineRule()
        }
    }
}

@Composable
private fun NewSinceLastVisitBlock(
    articles: List<NewsArticle>,
    readIds: Set<String>,
    darkMode: Boolean,
    onArticleClick: (NewsArticle) -> Unit,
) {
    if (articles.isEmpty()) return
    val accent = categoryAccentColor(NewsCategory.MODELS, darkMode)
    val bg = MaterialTheme.colorScheme.surface

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(bg)
            .padding(vertical = 4.dp)
            .testTag("new_since_last_visit_section"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Intentionally shows NO article count or numeric badge per user request
        SectionHeading(
            title = "מה חדש מאז שנכנסת",
            subtitle = "עדכונים אחרונים",
            accentColor = MaterialTheme.colorScheme.onBackground,
        )
        articles.forEachIndexed { idx, article ->
            val isRead = article.id in readIds
            val itemAccent = categoryAccentColor(article.categoryEnum, darkMode)
            if (idx > 0) HairlineRule()
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .semantics {
                        stateDescription = if (isRead) "כתבה שנקראה" else "כתבה שלא נקראה"
                    }
                    .clickable { onArticleClick(article) }
                    .padding(vertical = 4.dp)
                    .testTag("new_since_visit_item_$idx"),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                KickerLabel(
                    text = buildString {
                        article.headlineBadgeLabel.takeIf { it.isNotBlank() }?.let {
                            append(it)
                            append("  ·  ")
                        }
                        append(article.categoryEnum.labelHebrew)
                    },
                    accentColor = itemAccent,
                )
                Text(
                    text = article.title,
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = if (isRead) FontWeight.Normal else FontWeight.Bold,
                    ),
                    color = if (isRead) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onBackground,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = buildString {
                        append(article.displaySourceName)
                        val time = article.publishedTimeLabel.ifBlank { article.publishedDateLabel }
                        if (time.isNotBlank()) {
                            if (isNotEmpty()) append("  ·  ")
                            append(time)
                        }
                        if (isRead) {
                            if (isNotEmpty()) append("  ·  ")
                            append("נקרא")
                        }
                    },
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Normal),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun DailyBriefingCard(
    articles: List<NewsArticle>,
    readIds: Set<String>,
    darkMode: Boolean,
    onArticleClick: (NewsArticle) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .padding(vertical = 4.dp)
            .testTag("daily_briefing_card"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SectionHeading(
            title = "חידושי היום ותקציר המהדורה",
            subtitle = "הכותרות והמחקרים הבולטים",
            accentColor = MaterialTheme.colorScheme.onBackground,
        )
        articles.forEachIndexed { idx, article ->
            val itemAccent = categoryAccentColor(article.categoryEnum, darkMode)
            val isRead = article.id in readIds
            if (idx > 0) HairlineRule()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .semantics {
                        stateDescription = if (isRead) "כתבה שנקראה" else "כתבה שלא נקראה"
                    }
                    .clickable { onArticleClick(article) }
                    .padding(vertical = 2.dp)
                    .testTag("daily_briefing_item_$idx"),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "${idx + 1}",
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Black),
                    color = itemAccent,
                    modifier = Modifier.width(20.dp),
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(
                        text = article.title,
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontWeight = if (isRead) FontWeight.Normal else FontWeight.Bold,
                        ),
                        color = if (isRead) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = buildString {
                            article.headlineBadgeLabel.takeIf { it.isNotBlank() }?.let {
                                append(it)
                                append("  ·  ")
                            }
                            append(article.categoryEnum.labelHebrew)
                            append("  ·  ${article.displaySourceName}")
                            if (article.publishedTimeLabel.isNotBlank()) append("  ·  ${article.publishedTimeLabel}")
                            if (isRead) append("  ·  נקרא")
                        },
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Normal),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        HairlineRule()
    }
}


@Composable
private fun FollowedArticlesBlock(
    articles: List<NewsArticle>,
    readIds: Set<String>,
    darkMode: Boolean,
    onArticleClick: (NewsArticle) -> Unit,
    onOpenSettings: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionHeading(
            title = "במעקב שלי",
            subtitle = "כתבות שמתאימות לחברות ולמילות המפתח שבחרתם",
            accentColor = categoryAccentColor(NewsCategory.AI, darkMode),
            modifier = Modifier.padding(top = 4.dp),
        )
        if (articles.isEmpty()) {
            Text(
                text = "אין כרגע כתבות מתאימות בגיליון שנטען. שאר הכתבות ממשיכות להופיע כרגיל.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(
                onClick = onOpenSettings,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("followed_open_settings_button"),
            ) {
                Text("עריכת המעקב שלי", style = MaterialTheme.typography.labelLarge)
            }
        } else {
            articles.forEachIndexed { idx, article ->
                if (idx > 0) HairlineRule()
                val isRead = article.id in readIds
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onArticleClick(article) }
                        .padding(vertical = 4.dp)
                        .testTag("followed_article_${article.id}"),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Surface(
                            color = MaterialTheme.colorScheme.onBackground,
                            shape = EditorialPillCorner,
                            tonalElevation = 0.dp,
                        ) {
                            Text(
                                text = "במעקב",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = FontWeight.Bold,
                                ),
                                color = MaterialTheme.colorScheme.background,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                        }
                        KickerLabel(
                            text = article.categoryEnum.labelHebrew,
                            accentColor = categoryAccentColor(article.categoryEnum, darkMode),
                        )
                    }
                    Text(
                        text = article.title,
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = if (isRead) FontWeight.Normal else FontWeight.Bold,
                        ),
                        color = if (isRead) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.onBackground
                        },
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (article.summary.isNotBlank()) {
                        Text(
                            text = article.summary,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        text = buildString {
                            append(article.displaySourceName)
                            val time = article.publishedTimeLabel
                                .ifBlank { article.publishedDateLabel }
                            if (time.isNotBlank()) {
                                if (isNotEmpty()) append("  ·  ")
                                append(time)
                            }
                            if (isRead) {
                                if (isNotEmpty()) append("  ·  ")
                                append("נקרא")
                            }
                        },
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.Normal,
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        HairlineRule()
    }
}
