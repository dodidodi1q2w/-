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
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.runtime.setValue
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
    mostReadArticles: List<NewsArticle>,
    longReadArticles: List<NewsArticle>,
    glossaryTerms: List<GlossaryEntry>,
    selectedCategory: NewsCategory,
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
    var pendingHideArticle by remember { mutableStateOf<NewsArticle?>(null) }

    val listState = rememberLazyListState()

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
        // Authoritative broadsheet masthead with Gmail-style account avatar menu
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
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
                onClick = onRefresh,
                modifier = Modifier.testTag("masthead_refresh_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = "רענון",
                    tint = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.size(20.dp),
                )
            }

            // Gmail-style account circle replacing any prominent Settings button
            AccountAvatarMenu(
                user = currentUser,
                onOpenSettings = onOpenSettings,
                onOpenNotifications = onOpenNotifications,
                onClearDeviceCache = onClearDeviceCache,
                onOpenAdminUsers = onOpenAdminUsers,
                onSignOut = onSignOut,
            )
        }

        HairlineRule()

        // Single-row clear category navigation
        CategoryTabStrip(
            selectedCategory = selectedCategory,
            onSelectCategory = onSelectCategory,
        )

        // Thin ink breaking-news ticker strip
        BreakingTickerStrip(
            headlines = breakingHeadlines,
            darkMode = darkMode,
            onHeadlineClick = onArticleClick,
        )

        PullToRefreshBox(
            isRefreshing = isRefreshing,
            onRefresh = onRefresh,
            modifier = Modifier.fillMaxSize(),
        ) {
            when (articlesState) {
                is DataState.Loading -> {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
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
                            selectedCategory = selectedCategory,
                            onRefresh = onRefresh,
                            onResetCategory = { onSelectCategory(NewsCategory.ALL) },
                        )
                    } else {
                        BoxWithConstraints(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.TopCenter,
                        ) {
                            val isWide = maxWidth >= 700.dp
                            val lead = filteredArticles.first()
                            // Side headlines next to the lead story (important stories)
                            val sideHeadlines = filteredArticles.drop(1).take(4)
                            // Asymmetric feature trio below lead block
                            val asymmetricTrio = filteredArticles.drop(5).take(3)
                            // Remaining stories (supports swipe & long-press hide from device)
                            val remaining = filteredArticles.drop(8)

                            LazyColumn(
                                state = listState,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .widthIn(max = 1120.dp),
                                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 20.dp),
                                verticalArrangement = Arrangement.spacedBy(24.dp),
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

                                // Quiet "המשך קריאה" + weekly read count line
                                if ((readingProgress.lastArticleId.isNotBlank() &&
                                        readingProgress.lastArticleTitle.isNotBlank()) || weeklyCount > 0
                                ) {
                                    if (selectedCategory == NewsCategory.ALL) {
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
                                }

                                // Hero: Large lead story WITH image + important headlines alongside
                                item(key = "hero_lead_${lead.id}") {
                                    HeroWithHeadlinesSection(
                                        lead = lead,
                                        sideHeadlines = sideHeadlines,
                                        isWide = isWide,
                                        leadSaved = isArticleSaved(lead),
                                        onArticleClick = onArticleClick,
                                        onSaveLead = { onSaveClick(lead) },
                                        onLongPress = { pendingHideArticle = it },
                                    )
                                }

                                // Asymmetric grid of varying sizes (NOT identical cards)
                                if (asymmetricTrio.isNotEmpty()) {
                                    item(key = "asymmetric_trio") {
                                        Column {
                                            HairlineRule()
                                            Spacer(Modifier.height(18.dp))
                                            AsymmetricTrioSection(
                                                articles = asymmetricTrio,
                                                isWide = isWide,
                                                onArticleClick = onArticleClick,
                                                isArticleSaved = isArticleSaved,
                                                onSaveClick = onSaveClick,
                                                onLongPress = { pendingHideArticle = it },
                                            )
                                        }
                                    }
                                }

                                // Front-page curated editorial blocks
                                if (selectedCategory == NewsCategory.ALL) {
                                    if (mostReadArticles.isNotEmpty()) {
                                        item(key = "most_read") {
                                            MostReadBlock(
                                                articles = mostReadArticles,
                                                onArticleClick = onArticleClick,
                                            )
                                        }
                                    }

                                    if (longReadArticles.isNotEmpty()) {
                                        item(key = "long_read") {
                                            LongReadBlock(
                                                articles = longReadArticles,
                                                isWide = isWide,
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

                                // Remaining edition stories: swipe-to-dismiss OR long-press hides from device only
                                if (remaining.isNotEmpty()) {
                                    item(key = "more_heading") {
                                        SectionHeading(
                                            title = if (selectedCategory == NewsCategory.ALL) {
                                                "עוד מהגיליון"
                                            } else {
                                                selectedCategory.labelHebrew
                                            },
                                            subtitle = "החלקה או לחיצה ארוכה להסרה מהמכשיר",
                                        )
                                    }

                                    items(remaining, key = { it.id }) { article ->
                                        SwipeableArticleRow(
                                            article = article,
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
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 12.dp),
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
                                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Normal),
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                        }
                                        Text(
                                            text = "AI Pulse  ·  מטמון מקומי שמור עד 30 יום / 300 כתבות",
                                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Normal),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                                        )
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
            containerColor = MaterialTheme.colorScheme.background,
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

    SwipeToDismissBox(
        state = dismissState,
        backgroundContent = {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.primaryContainer)
                    .padding(horizontal = 20.dp),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "הסרה מהמכשיר",
                        style = MaterialTheme.typography.labelMedium,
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
        },
        content = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.background),
            ) {
                EditorialRowStory(
                    article = article,
                    saved = saved,
                    onClick = onClick,
                    onSave = onSave,
                    onLongPress = onLongPress,
                )
                Spacer(Modifier.height(16.dp))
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
    isWide: Boolean,
    leadSaved: Boolean,
    onArticleClick: (NewsArticle) -> Unit,
    onSaveLead: () -> Unit,
    onLongPress: (NewsArticle) -> Unit,
) {
    val leadColumn: @Composable (Modifier) -> Unit = { mod ->
        Column(
            modifier = mod
                .combinedClickable(
                    onClick = { onArticleClick(lead) },
                    onLongClick = { onLongPress(lead) },
                )
                .testTag("lead_article_card"),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (lead.hasValidImageUrl) {
                ArticleImage(
                    imageUrl = lead.imageUrl,
                    contentDescription = lead.title,
                    credit = lead.imageCredit,
                    aspectRatio = 16f / 9f,
                )
            }
            KickerLabel(text = "כותרת ראשית  ·  ${lead.categoryEnum.labelHebrew}")
            Text(
                text = lead.title,
                style = MaterialTheme.typography.displaySmall,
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
            ArticleBylineRow(article = lead, saved = leadSaved, onSave = onSaveLead)
        }
    }

    val sideList: @Composable (Modifier) -> Unit = { mod ->
        Column(
            modifier = mod,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            SectionHeading(title = "כותרות חשובות")
            sideHeadlines.forEachIndexed { idx, article ->
                if (idx > 0) HairlineRule()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .combinedClickable(
                            onClick = { onArticleClick(article) },
                            onLongClick = { onLongPress(article) },
                        )
                        .testTag("side_headline_$idx"),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        KickerLabel(text = article.categoryEnum.labelHebrew)
                        Text(
                            text = article.title,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onBackground,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "${article.sourceName}  ·  ${article.publishedTimeLabel.ifBlank { article.publishedDateLabel }}",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Normal),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (article.hasValidImageUrl) {
                        ArticleImage(
                            imageUrl = article.imageUrl,
                            contentDescription = article.title,
                            aspectRatio = 4f / 3f,
                            modifier = Modifier.width(82.dp),
                        )
                    }
                }
            }
        }
    }

    if (isWide && sideHeadlines.isNotEmpty()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(22.dp),
            verticalAlignment = Alignment.Top,
        ) {
            leadColumn(Modifier.weight(1.45f))
            VerticalDivider(
                thickness = 1.dp,
                color = MaterialTheme.colorScheme.outline,
                modifier = Modifier.height(420.dp),
            )
            sideList(Modifier.weight(1f))
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            leadColumn(Modifier.fillMaxWidth())
            if (sideHeadlines.isNotEmpty()) {
                sideList(Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun CategoryTabStrip(
    selectedCategory: NewsCategory,
    onSelectCategory: (NewsCategory) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        NewsCategory.entries.forEach { category ->
            val selected = category == selectedCategory
            Column(
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .clickable { onSelectCategory(category) }
                    .padding(top = 12.dp, bottom = 10.dp)
                    .testTag("category_tab_${category.id}"),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = category.labelHebrew,
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                    ),
                    color = if (selected) {
                        MaterialTheme.colorScheme.onBackground
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                )
                Spacer(Modifier.height(6.dp))
                Box(
                    modifier = Modifier
                        .width(24.dp)
                        .height(2.dp)
                        .background(
                            if (selected) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.background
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
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant, EditorialCorner)
            .border(1.dp, MaterialTheme.colorScheme.outline, EditorialCorner)
            .padding(16.dp),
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
                        .border(
                            1.dp,
                            if (isSelected) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.outline,
                            EditorialCorner,
                        )
                        .background(
                            if (isSelected) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.background,
                            EditorialCorner,
                        )
                        .clickable { onToggle(interest.id) }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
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

@Composable
private fun ContinueReadingStrip(
    title: String,
    weeklyCount: Int,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = title.isNotBlank(), onClick = onClick)
            .testTag("continue_reading_strip"),
    ) {
        HairlineRule()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 10.dp),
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
        HairlineRule()
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AsymmetricTrioSection(
    articles: List<NewsArticle>,
    isWide: Boolean,
    onArticleClick: (NewsArticle) -> Unit,
    isArticleSaved: (NewsArticle) -> Boolean,
    onSaveClick: (NewsArticle) -> Unit,
    onLongPress: (NewsArticle) -> Unit,
) {
    val first = articles.getOrNull(0) ?: return
    val rest = articles.drop(1)

    if (isWide && rest.isNotEmpty()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Column(
                modifier = Modifier
                    .weight(1.25f)
                    .combinedClickable(
                        onClick = { onArticleClick(first) },
                        onLongClick = { onLongPress(first) },
                    )
                    .testTag("article_card_${first.id}"),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (first.hasValidImageUrl) {
                    ArticleImage(
                        imageUrl = first.imageUrl,
                        contentDescription = first.title,
                        credit = first.imageCredit,
                        aspectRatio = 4f / 3f,
                    )
                }
                KickerLabel(text = first.categoryEnum.labelHebrew)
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

            VerticalDivider(
                thickness = 1.dp,
                color = MaterialTheme.colorScheme.outline,
                modifier = Modifier.height(290.dp),
            )

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                rest.forEachIndexed { idx, article ->
                    if (idx > 0) HairlineRule()
                    EditorialRowStory(
                        article = article,
                        saved = isArticleSaved(article),
                        onClick = { onArticleClick(article) },
                        onSave = { onSaveClick(article) },
                        onLongPress = { onLongPress(article) },
                    )
                }
            }
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
            articles.forEachIndexed { idx, article ->
                if (idx > 0) HairlineRule()
                if (idx == 0 && article.hasValidImageUrl) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .combinedClickable(
                                onClick = { onArticleClick(article) },
                                onLongClick = { onLongPress(article) },
                            )
                            .testTag("article_card_${article.id}"),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ArticleImage(
                            imageUrl = article.imageUrl,
                            contentDescription = article.title,
                            credit = article.imageCredit,
                            aspectRatio = 16f / 10f,
                        )
                        KickerLabel(text = article.categoryEnum.labelHebrew)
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
                    EditorialRowStory(
                        article = article,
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EditorialRowStory(
    article: NewsArticle,
    saved: Boolean,
    onClick: () -> Unit,
    onSave: () -> Unit,
    onLongPress: () -> Unit,
) {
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
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            KickerLabel(text = article.categoryEnum.labelHebrew)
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

        if (article.hasValidImageUrl) {
            ArticleImage(
                imageUrl = article.imageUrl,
                contentDescription = article.title,
                aspectRatio = 4f / 3f,
                modifier = Modifier.width(108.dp),
            )
        }
    }
}

@Composable
private fun MostReadBlock(
    articles: List<NewsArticle>,
    onArticleClick: (NewsArticle) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        SectionHeading(title = "הנקראים ביותר", subtitle = "דירוג עורכים")
        articles.forEachIndexed { index, article ->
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
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.width(34.dp),
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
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

@Composable
private fun LongReadBlock(
    articles: List<NewsArticle>,
    isWide: Boolean,
    onArticleClick: (NewsArticle) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        SectionHeading(title = "המבט הארוך", subtitle = "קריאת עומק")
        val chunkSize = if (isWide) 2 else 1
        articles.chunked(chunkSize).forEachIndexed { rowIdx, row ->
            if (rowIdx > 0) HairlineRule()
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                row.forEach { article ->
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clickable { onArticleClick(article) }
                            .padding(vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        KickerLabel(text = "${article.categoryEnum.labelHebrew}  ·  ${article.readTimeMinutes} דקות")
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

@Composable
private fun GlossaryBlock(
    terms: List<GlossaryEntry>,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
) {
    val shown = if (expanded) terms else terms.take(4)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outline, EditorialCorner)
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SectionHeading(title = "מילון המונחים", subtitle = "${terms.size} מונחים שנאספו")
        shown.forEachIndexed { idx, entry ->
            if (idx > 0) HairlineRule()
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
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
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun EmptyEditionState(
    hasAnyArticles: Boolean,
    selectedCategory: NewsCategory,
    onRefresh: () -> Unit,
    onResetCategory: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 520.dp)
                .border(1.dp, MaterialTheme.colorScheme.outline, EditorialCorner)
                .padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            KickerLabel(text = if (hasAnyArticles) selectedCategory.labelHebrew else "מהדורת היום")
            Text(
                text = if (hasAnyArticles) {
                    "אין כרגע כתבות במדור זה"
                } else {
                    "אין כתבות במטמון המכשיר"
                },
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onBackground,
                textAlign = TextAlign.Center,
            )
            Text(
                text = if (hasAnyArticles) {
                    "ניתן לחזור למדור הכול כדי לקרוא את יתר הידיעות העדכניות."
                } else {
                    "לחצו על רענון או משכו למטה כדי לטעון את 20 הכתבות העדכניות מהשרת."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Button(
                onClick = if (hasAnyArticles) onResetCategory else onRefresh,
                shape = EditorialCorner,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.onBackground,
                    contentColor = MaterialTheme.colorScheme.background,
                ),
                modifier = Modifier.height(48.dp),
            ) {
                Text(if (hasAnyArticles) "לכל המדורים" else "רענון")
            }
        }
    }
}
