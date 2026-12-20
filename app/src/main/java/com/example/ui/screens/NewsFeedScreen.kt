package com.example.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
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
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.NewsArticle
import com.example.data.NewsCategory
import com.example.data.ReaderInterest
import com.example.data.ReadingProgressState
import com.example.ui.components.AccountAvatarMenu
import com.example.ui.components.ArticleImage
import com.example.ui.components.BreakingTickerStrip
import com.example.ui.components.ErrorRetryCard
import com.example.ui.components.HairlineRule
import com.example.ui.components.KickerLabel
import com.example.ui.components.SectionHeading
import com.example.ui.components.formatMastheadDateLine
import com.example.ui.theme.EditorialCorner
import com.example.ui.theme.EditorialDeckStyle
import com.example.ui.theme.EditorialRankStyle
import com.example.ui.theme.FrankRuhlLibreFontFamily
import com.example.ui.theme.categoryAccentColor
import com.example.ui.theme.categoryTintSurface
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
    breakingHeadlines: List<NewsArticle>,
    dailyBriefingArticles: List<NewsArticle>,
    mostReadArticles: List<NewsArticle>,
    longReadArticles: List<NewsArticle>,
    glossaryTerms: List<GlossaryEntry>,
    selectedCategory: NewsCategory,
    searchQuery: String,
    selectedInterests: Set<String>,
    onboardingDone: Boolean,
    readingProgress: ReadingProgressState,
    lastUpdatedLabel: String,
    isRefreshing: Boolean,
    isLoadingMore: Boolean,
    hasMoreArticles: Boolean,
    darkMode: Boolean,
    isArticleSaved: (NewsArticle) -> Boolean,
    onSelectCategory: (NewsCategory) -> Unit,
    onSearchQueryChange: (String) -> Unit,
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
) {
    val dateLine = remember { formatMastheadDateLine() }
    val weeklyCount = readingProgress.readArticleIdsThisWeek.size
    var glossaryExpanded by remember { mutableStateOf(false) }
    var searchExpanded by remember { mutableStateOf(searchQuery.isNotBlank()) }
    var pendingHideArticle by remember { mutableStateOf<NewsArticle?>(null) }

    val listState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()

    // Automatically trigger next 20-article Firestore page when nearing the bottom
    val shouldLoadMore by remember(hasMoreArticles, isLoadingMore) {
        derivedStateOf {
            val total = listState.layoutInfo.totalItemsCount
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            hasMoreArticles && !isLoadingMore && total > 4 && lastVisible >= total - 3
        }
    }
    LaunchedEffect(shouldLoadMore) {
        if (shouldLoadMore) {
            onLoadMore()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        // Elevated opaque masthead band for crisp visual hierarchy
        Surface(
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 0.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column {
                // Subtle top editorial accent bar
                HorizontalDivider(
                    thickness = 3.dp,
                    color = categoryAccentColor(selectedCategory, darkMode),
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 20.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "AI Pulse",
                            style = MaterialTheme.typography.displaySmall.copy(
                                fontFamily = FrankRuhlLibreFontFamily,
                                fontWeight = FontWeight.Black,
                            ),
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = buildString {
                                append(dateLine)
                                if (lastUpdatedLabel.isNotBlank()) {
                                    append("  ·  עודכן $lastUpdatedLabel")
                                }
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    IconButton(
                        onClick = {
                            if (searchExpanded && searchQuery.isNotBlank()) {
                                onSearchQueryChange("")
                            }
                            searchExpanded = !searchExpanded
                        },
                        modifier = Modifier.testTag("masthead_search_button"),
                    ) {
                        Icon(
                            imageVector = if (searchExpanded) Icons.Rounded.Close else Icons.Rounded.Search,
                            contentDescription = if (searchExpanded) "סגירת חיפוש" else "חיפוש כתבות",
                            tint = if (searchExpanded) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onBackground,
                            modifier = Modifier.size(22.dp),
                        )
                    }

                    IconButton(
                        onClick = onRefresh,
                        modifier = Modifier.testTag("masthead_refresh_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "רענון",
                            tint = MaterialTheme.colorScheme.onBackground,
                            modifier = Modifier.size(22.dp),
                        )
                    }

                    // Gmail-style circular account menu (no prominent Settings button)
                    AccountAvatarMenu(
                        user = currentUser,
                        onOpenSettings = onOpenSettings,
                        onOpenNotifications = onOpenNotifications,
                        onClearDeviceCache = onClearDeviceCache,
                        onOpenAdminUsers = onOpenAdminUsers,
                        onSignOut = onSignOut,
                    )
                }

                if (searchExpanded) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surface)
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                    ) {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = onSearchQueryChange,
                            placeholder = {
                                Text(
                                    text = "חיפוש לפי כותרת, תקציר או מקור…",
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.Search,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            },
                            trailingIcon = {
                                if (searchQuery.isNotBlank()) {
                                    IconButton(
                                        onClick = { onSearchQueryChange("") },
                                        modifier = Modifier.testTag("clear_search_button"),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Close,
                                            contentDescription = "ניקוי חיפוש",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            },
                            singleLine = true,
                            shape = EditorialCorner,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                                focusedBorderColor = MaterialTheme.colorScheme.onBackground,
                                unfocusedBorderColor = MaterialTheme.colorScheme.outline,
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("feed_search_input"),
                        )
                    }
                }

                HairlineRule()

                // Category tabs with muted editorial section colors
                CategoryTabStrip(
                    selectedCategory = selectedCategory,
                    darkMode = darkMode,
                    onSelectCategory = onSelectCategory,
                )
            }
        }

        // Static, spacious, high-contrast breaking headline banner (ZERO scrolling/smearing)
        BreakingTickerStrip(
            headlines = breakingHeadlines,
            darkMode = darkMode,
            onHeadlineClick = onArticleClick,
        )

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
                        Surface(
                            color = MaterialTheme.colorScheme.surface,
                            tonalElevation = 0.dp,
                            modifier = Modifier.border(1.dp, MaterialTheme.colorScheme.outline, EditorialCorner),
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 32.dp, vertical = 24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                CircularProgressIndicator(
                                    color = MaterialTheme.colorScheme.primary,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(28.dp),
                                )
                                Text(
                                    text = "טוען את הגיליון",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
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
                            modifier = Modifier.widthIn(max = 640.dp),
                        )
                    }
                }
                is DataState.Success -> {
                    if (filteredArticles.isEmpty()) {
                        EmptyEditionState(
                            hasAnyArticles = articlesState.data.isNotEmpty(),
                            isSearching = searchQuery.isNotBlank(),
                            selectedCategory = selectedCategory,
                            darkMode = darkMode,
                            onRefresh = onRefresh,
                            onResetCategory = {
                                if (searchQuery.isNotBlank()) onSearchQueryChange("")
                                else onSelectCategory(NewsCategory.ALL)
                            },
                        )
                    } else {
                        BoxWithConstraints(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.TopCenter,
                        ) {
                            val isWide = maxWidth >= 700.dp
                            val lead = filteredArticles.first()
                            val sideHeadlines = filteredArticles.drop(1).take(4)
                            val asymmetricTrio = filteredArticles.drop(5).take(3)
                            val remaining = filteredArticles.drop(8)

                            LazyColumn(
                                state = listState,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .widthIn(max = 1120.dp),
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 18.dp),
                                verticalArrangement = Arrangement.spacedBy(18.dp),
                            ) {
                                if (!onboardingDone && selectedCategory == NewsCategory.ALL) {
                                    item(key = "interest_picker") {
                                        InterestOnboardingStrip(
                                            selected = selectedInterests,
                                            onToggle = onToggleInterest,
                                            onDone = { onCompleteOnboarding(selectedInterests) },
                                        )
                                    }
                                }

                                if (searchQuery.isNotBlank()) {
                                    item(key = "search_summary") {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                text = "נמצאו ${filteredArticles.size} כתבות עבור ״${searchQuery.trim()}״",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                            TextButton(
                                                onClick = { onSearchQueryChange("") },
                                                modifier = Modifier.testTag("search_reset_button"),
                                            ) {
                                                Text("נקה", style = MaterialTheme.typography.labelLarge)
                                            }
                                        }
                                    }
                                }

                                if (dailyBriefingArticles.isNotEmpty() &&
                                    selectedCategory == NewsCategory.ALL &&
                                    searchQuery.isBlank()
                                ) {
                                    item(key = "daily_briefing") {
                                        DailyBriefingCard(
                                            articles = dailyBriefingArticles,
                                            darkMode = darkMode,
                                            onArticleClick = onArticleClick,
                                        )
                                    }
                                }

                                if (((readingProgress.lastArticleId.isNotBlank() &&
                                        readingProgress.lastArticleTitle.isNotBlank()) || weeklyCount > 0) &&
                                    selectedCategory == NewsCategory.ALL &&
                                    searchQuery.isBlank()
                                ) {
                                    item(key = "continue_reading") {
                                        ContinueReadingStrip(
                                            title = readingProgress.lastArticleTitle,
                                            weeklyCount = weeklyCount,
                                            onClick = {
                                                if (readingProgress.lastArticleId.isNotBlank()) {
                                                    onResumeArticle(readingProgress.lastArticleId)
                                                }
                                            },
                                        )
                                    }
                                }

                                // Hero: Opaque elevated lead card + independent side headlines card
                                item(key = "hero_lead_${lead.id}") {
                                    HeroWithHeadlinesSection(
                                        lead = lead,
                                        sideHeadlines = sideHeadlines,
                                        isWide = isWide,
                                        darkMode = darkMode,
                                        leadSaved = isArticleSaved(lead),
                                        onArticleClick = onArticleClick,
                                        onSaveLead = { onSaveClick(lead) },
                                        onLongPress = { pendingHideArticle = it },
                                    )
                                }

                                // Asymmetric grid of distinct opaque cards
                                if (asymmetricTrio.isNotEmpty()) {
                                    item(key = "asymmetric_trio") {
                                        AsymmetricTrioSection(
                                            articles = asymmetricTrio,
                                            isWide = isWide,
                                            darkMode = darkMode,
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
                                                darkMode = darkMode,
                                                onArticleClick = onArticleClick,
                                            )
                                        }
                                    }

                                    if (longReadArticles.isNotEmpty()) {
                                        item(key = "long_read") {
                                            LongReadBlock(
                                                articles = longReadArticles,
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

                                    items(remaining, key = { it.id }) { article ->
                                        SwipeableArticleRow(
                                            article = article,
                                            darkMode = darkMode,
                                            saved = isArticleSaved(article),
                                            onClick = { onArticleClick(article) },
                                            onSave = { onSaveClick(article) },
                                            onDismissFromDevice = { onHideArticle(article) },
                                            onLongPress = { pendingHideArticle = article },
                                        )
                                    }
                                }

                                // Pagination footer (startAfter 20 at a time)
                                item(key = "pagination_footer") {
                                    Surface(
                                        color = MaterialTheme.colorScheme.surface,
                                        tonalElevation = 0.dp,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .border(1.dp, MaterialTheme.colorScheme.outline, EditorialCorner),
                                    ) {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(vertical = 18.dp, horizontal = 16.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(10.dp),
                                        ) {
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
                                                            text = "טוען 20 כתבות נוספות",
                                                            style = MaterialTheme.typography.bodySmall,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        )
                                                    }
                                                }
                                                hasMoreArticles -> {
                                                    OutlinedButton(
                                                        onClick = onLoadMore,
                                                        shape = EditorialCorner,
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
    }

    if (pendingHideArticle != null) {
        val target = pendingHideArticle!!
        AlertDialog(
            onDismissRequest = { pendingHideArticle = null },
            shape = EditorialCorner,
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
    darkMode: Boolean,
    saved: Boolean,
    onClick: () -> Unit,
    onSave: () -> Unit,
    onDismissFromDevice: () -> Unit,
    onLongPress: () -> Unit,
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
            Surface(
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 0.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MaterialTheme.colorScheme.outline, EditorialCorner),
            ) {
                Box(modifier = Modifier.padding(16.dp)) {
                    EditorialRowStory(
                        article = article,
                        darkMode = darkMode,
                        saved = saved,
                        onClick = onClick,
                        onSave = onSave,
                        onLongPress = onLongPress,
                    )
                }
            }
        },
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HeroWithHeadlinesSection(
    lead: NewsArticle,
    sideHeadlines: List<NewsArticle>,
    isWide: Boolean,
    darkMode: Boolean,
    leadSaved: Boolean,
    onArticleClick: (NewsArticle) -> Unit,
    onSaveLead: () -> Unit,
    onLongPress: (NewsArticle) -> Unit,
) {
    val leadAccent = categoryAccentColor(lead.categoryEnum, darkMode)

    val leadCard: @Composable (Modifier) -> Unit = { mod ->
        Surface(
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 0.dp,
            modifier = mod.border(1.dp, MaterialTheme.colorScheme.outline, EditorialCorner),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .combinedClickable(
                        onClick = { onArticleClick(lead) },
                        onLongClick = { onLongPress(lead) },
                    )
                    .testTag("lead_article_card"),
            ) {
                HorizontalDivider(thickness = 3.dp, color = leadAccent)
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    ArticleImage(
                        imageUrl = lead.imageUrl,
                        contentDescription = lead.title,
                        credit = lead.imageCredit,
                        category = lead.categoryEnum,
                        summary = lead.summary,
                        aspectRatio = 16f / 9f,
                    )
                    KickerLabel(
                        text = "כותרת ראשית  ·  ${lead.categoryEnum.labelHebrew}",
                        accentColor = leadAccent,
                    )
                    Text(
                        text = lead.title,
                        style = MaterialTheme.typography.headlineLarge,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    if (lead.summary.isNotBlank()) {
                        Text(
                            text = lead.summary,
                            style = EditorialDeckStyle,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    HairlineRule()
                    ArticleBylineRow(article = lead, saved = leadSaved, onSave = onSaveLead)
                }
            }
        }
    }

    val sideCard: @Composable (Modifier) -> Unit = { mod ->
        Surface(
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 0.dp,
            modifier = mod.border(1.dp, MaterialTheme.colorScheme.outline, EditorialCorner),
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                SectionHeading(
                    title = "כותרות חשובות",
                    accentColor = categoryAccentColor(NewsCategory.MODELS, darkMode),
                )
                sideHeadlines.forEachIndexed { idx, article ->
                    val accent = categoryAccentColor(article.categoryEnum, darkMode)
                    if (idx > 0) HairlineRule()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .combinedClickable(
                                onClick = { onArticleClick(article) },
                                onLongClick = { onLongPress(article) },
                            )
                            .padding(vertical = 2.dp)
                            .testTag("side_headline_$idx"),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            KickerLabel(text = article.categoryEnum.labelHebrew, accentColor = accent)
                            Text(
                                text = article.title,
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onBackground,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = buildString {
                                    if (article.sourceName.isNotBlank()) append(article.sourceName)
                                    val time = article.publishedTimeLabel.ifBlank { article.publishedDateLabel }
                                    if (time.isNotBlank()) {
                                        if (isNotEmpty()) append("  ·  ")
                                        append(time)
                                    }
                                },
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Normal),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        ArticleImage(
                            imageUrl = article.imageUrl,
                            contentDescription = article.title,
                            category = article.categoryEnum,
                            summary = article.summary,
                            aspectRatio = 4f / 3f,
                            showCredit = false,
                            modifier = Modifier.width(92.dp),
                        )
                    }
                }
            }
        }
    }

    if (isWide && sideHeadlines.isNotEmpty()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(18.dp),
            verticalAlignment = Alignment.Top,
        ) {
            leadCard(Modifier.weight(1.38f))
            sideCard(Modifier.weight(1f))
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
            leadCard(Modifier.fillMaxWidth())
            if (sideHeadlines.isNotEmpty()) {
                sideCard(Modifier.fillMaxWidth())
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
            val accent = categoryAccentColor(category, darkMode)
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
                    color = if (selected) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
                Spacer(Modifier.height(6.dp))
                Box(
                    modifier = Modifier
                        .width(28.dp)
                        .height(3.dp)
                        .background(
                            if (selected) accent
                            else MaterialTheme.colorScheme.surface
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
        tonalElevation = 0.dp,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outline, EditorialCorner),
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
                TextButton(onClick = onDone, modifier = Modifier.testTag("interests_done_button")) {
                    Text("סיום", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                }
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ReaderInterest.entries.forEach { interest ->
                    val isSelected = interest.id in selected
                    Box(
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .border(
                                1.dp,
                                if (isSelected) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.outline,
                                EditorialCorner,
                            )
                            .background(
                                if (isSelected) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.surfaceVariant,
                                EditorialCorner,
                            )
                            .clickable { onToggle(interest.id) }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = interest.labelHebrew,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (isSelected) MaterialTheme.colorScheme.background else MaterialTheme.colorScheme.onSurface,
                        )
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
        tonalElevation = 0.dp,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outline, EditorialCorner)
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
    isWide: Boolean,
    darkMode: Boolean,
    onArticleClick: (NewsArticle) -> Unit,
    isArticleSaved: (NewsArticle) -> Boolean,
    onSaveClick: (NewsArticle) -> Unit,
    onLongPress: (NewsArticle) -> Unit,
) {
    val first = articles.getOrNull(0) ?: return
    val rest = articles.drop(1)
    val firstAccent = categoryAccentColor(first.categoryEnum, darkMode)

    if (isWide && rest.isNotEmpty()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(18.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 0.dp,
                modifier = Modifier
                    .weight(1.22f)
                    .border(1.dp, MaterialTheme.colorScheme.outline, EditorialCorner),
            ) {
                Column(
                    modifier = Modifier
                        .combinedClickable(
                            onClick = { onArticleClick(first) },
                            onLongClick = { onLongPress(first) },
                        )
                        .padding(16.dp)
                        .testTag("article_card_${first.id}"),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    ArticleImage(
                        imageUrl = first.imageUrl,
                        contentDescription = first.title,
                        credit = first.imageCredit,
                        category = first.categoryEnum,
                        summary = first.summary,
                        aspectRatio = 4f / 3f,
                    )
                    KickerLabel(text = first.categoryEnum.labelHebrew, accentColor = firstAccent)
                    Text(
                        text = first.title,
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    if (first.summary.isNotBlank()) {
                        Text(
                            text = first.summary,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    ArticleBylineRow(
                        article = first,
                        saved = isArticleSaved(first),
                        onSave = { onSaveClick(first) },
                    )
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                rest.forEach { article ->
                    Surface(
                        color = MaterialTheme.colorScheme.surface,
                        tonalElevation = 0.dp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, MaterialTheme.colorScheme.outline, EditorialCorner),
                    ) {
                        Box(modifier = Modifier.padding(16.dp)) {
                            EditorialRowStory(
                                article = article,
                                darkMode = darkMode,
                                saved = isArticleSaved(article),
                                onClick = { onArticleClick(article) },
                                onSave = { onSaveClick(article) },
                                onLongPress = { onLongPress(article) },
                            )
                        }
                    }
                }
            }
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            articles.forEachIndexed { idx, article ->
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 0.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, MaterialTheme.colorScheme.outline, EditorialCorner),
                ) {
                    if (idx == 0) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .combinedClickable(
                                    onClick = { onArticleClick(article) },
                                    onLongClick = { onLongPress(article) },
                                )
                                .padding(16.dp)
                                .testTag("article_card_${article.id}"),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            ArticleImage(
                                imageUrl = article.imageUrl,
                                contentDescription = article.title,
                                credit = article.imageCredit,
                                category = article.categoryEnum,
                                summary = article.summary,
                                aspectRatio = 16f / 10f,
                            )
                            KickerLabel(
                                text = article.categoryEnum.labelHebrew,
                                accentColor = categoryAccentColor(article.categoryEnum, darkMode),
                            )
                            Text(
                                text = article.title,
                                style = MaterialTheme.typography.headlineSmall,
                                color = MaterialTheme.colorScheme.onBackground,
                            )
                            ArticleBylineRow(
                                article = article,
                                saved = isArticleSaved(article),
                                onSave = { onSaveClick(article) },
                            )
                        }
                    } else {
                        Box(modifier = Modifier.padding(16.dp)) {
                            EditorialRowStory(
                                article = article,
                                darkMode = darkMode,
                                saved = isArticleSaved(article),
                                onClick = { onArticleClick(article) },
                                onSave = { onSaveClick(article) },
                                onLongPress = { onLongPress(article) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EditorialRowStory(
    article: NewsArticle,
    darkMode: Boolean,
    saved: Boolean,
    onClick: () -> Unit,
    onSave: () -> Unit,
    onLongPress: () -> Unit,
) {
    val accent = categoryAccentColor(article.categoryEnum, darkMode)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongPress,
            )
            .testTag("article_card_${article.id}"),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            KickerLabel(text = article.categoryEnum.labelHebrew, accentColor = accent)
            Text(
                text = article.title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 3,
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
            ArticleBylineRow(article = article, saved = saved, onSave = onSave)
        }

        ArticleImage(
            imageUrl = article.imageUrl,
            contentDescription = article.title,
            category = article.categoryEnum,
            summary = article.summary,
            aspectRatio = 4f / 3f,
            showCredit = false,
            modifier = Modifier.width(106.dp),
        )
    }
}

@Composable
private fun MostReadBlock(
    articles: List<NewsArticle>,
    darkMode: Boolean,
    onArticleClick: (NewsArticle) -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 0.dp,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outline, EditorialCorner),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            SectionHeading(
                title = "הנקראים ביותר",
                subtitle = "דירוג עורכים",
                accentColor = categoryAccentColor(NewsCategory.AI, darkMode),
            )
            articles.forEachIndexed { index, article ->
                val accent = categoryAccentColor(article.categoryEnum, darkMode)
                if (index > 0) HairlineRule()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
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
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onBackground,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "${article.sourceName}  ·  ${article.readTimeMinutes} דקות קריאה",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Normal),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LongReadBlock(
    articles: List<NewsArticle>,
    isWide: Boolean,
    darkMode: Boolean,
    onArticleClick: (NewsArticle) -> Unit,
) {
    Surface(
        color = categoryTintSurface(NewsCategory.MODELS, darkMode),
        tonalElevation = 0.dp,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outline, EditorialCorner),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            SectionHeading(
                title = "המבט הארוך",
                subtitle = "קריאת עומק",
                accentColor = categoryAccentColor(NewsCategory.MODELS, darkMode),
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
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clickable { onArticleClick(article) }
                                .padding(vertical = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            KickerLabel(
                                text = "${article.categoryEnum.labelHebrew}  ·  ${article.readTimeMinutes} דקות",
                                accentColor = accent,
                            )
                            Text(
                                text = article.title,
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onBackground,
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
        }
    }
}

@Composable
private fun GlossaryBlock(
    terms: List<GlossaryEntry>,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
) {
    val shown = if (expanded) terms else terms.take(4)
    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 0.dp,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outline, EditorialCorner),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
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
        }
    }
}

@Composable
private fun ArticleBylineRow(
    article: NewsArticle,
    saved: Boolean,
    onSave: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = buildString {
                if (article.sourceName.isNotBlank()) append(article.sourceName)
                if (article.publishedTimeLabel.isNotBlank()) {
                    if (isNotEmpty()) append("  ·  ")
                    append(article.publishedTimeLabel)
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
        IconButton(
            onClick = onSave,
            modifier = Modifier.testTag("save_article_btn_${article.id}"),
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
            tonalElevation = 0.dp,
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 520.dp)
                .border(1.dp, MaterialTheme.colorScheme.outline, EditorialCorner),
        ) {
            Column(
                modifier = Modifier.padding(28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                KickerLabel(
                    text = if (isSearching) "חיפוש בגיליון" else if (hasAnyArticles) selectedCategory.labelHebrew else "מהדורת היום",
                    accentColor = categoryAccentColor(selectedCategory, darkMode),
                )
                Text(
                    text = when {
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
                        isSearching -> "נסו מילה קצרה יותר או נקו את החיפוש כדי לחזור לגיליון."
                        hasAnyArticles -> "ניתן לחזור למדור הכול כדי לקרוא את יתר הידיעות העדכניות."
                        else -> "לחצו על רענון או משכו למטה כדי לטעון את 20 הכתבות העדכניות מהשרת."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Button(
                    onClick = if (isSearching || hasAnyArticles) onResetCategory else onRefresh,
                    shape = EditorialCorner,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.onBackground,
                        contentColor = MaterialTheme.colorScheme.background,
                    ),
                    modifier = Modifier.height(48.dp),
                ) {
                    Text(
                        when {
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
private fun DailyBriefingCard(
    articles: List<NewsArticle>,
    darkMode: Boolean,
    onArticleClick: (NewsArticle) -> Unit,
) {
    val accent = categoryAccentColor(NewsCategory.AI, darkMode)
    val bg = categoryTintSurface(NewsCategory.TOOLS, darkMode)

    Surface(
        color = bg,
        tonalElevation = 0.dp,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outline, EditorialCorner)
            .testTag("daily_briefing_card"),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SectionHeading(
                title = "תקציר היום ב-3 כותרות",
                subtitle = "הידיעות המרכזיות",
                accentColor = accent,
            )
            articles.forEachIndexed { idx, article ->
                val itemAccent = categoryAccentColor(article.categoryEnum, darkMode)
                if (idx > 0) HairlineRule()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clickable { onArticleClick(article) }
                        .padding(vertical = 4.dp)
                        .testTag("daily_briefing_item_$idx"),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = "${idx + 1}",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Black),
                        color = itemAccent,
                        modifier = Modifier.width(20.dp),
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Text(
                            text = article.title,
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onBackground,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = buildString {
                                append(article.categoryEnum.labelHebrew)
                                if (article.sourceName.isNotBlank()) append("  ·  ${article.sourceName}")
                                if (article.publishedTimeLabel.isNotBlank()) append("  ·  ${article.publishedTimeLabel}")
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
    }
}
