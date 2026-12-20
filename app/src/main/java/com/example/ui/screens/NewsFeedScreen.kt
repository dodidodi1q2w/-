package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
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

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun NewsFeedScreen(
    articlesState: DataState<List<NewsArticle>>,
    filteredArticles: List<NewsArticle>,
    breakingHeadlines: List<NewsArticle>,
    mostReadArticles: List<NewsArticle>,
    longReadArticles: List<NewsArticle>,
    morningDigestArticles: List<NewsArticle>,
    glossaryTerms: List<GlossaryEntry>,
    selectedCategory: NewsCategory,
    selectedInterests: Set<String>,
    onboardingDone: Boolean,
    readingProgress: ReadingProgressState,
    isRefreshing: Boolean,
    darkMode: Boolean,
    isArticleSaved: (NewsArticle) -> Boolean,
    onSelectCategory: (NewsCategory) -> Unit,
    onToggleInterest: (String) -> Unit,
    onCompleteOnboarding: (Set<String>) -> Unit,
    onArticleClick: (NewsArticle) -> Unit,
    onResumeArticle: (String) -> Unit,
    onSaveClick: (NewsArticle) -> Unit,
    onRefresh: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val dateLine = remember { formatMastheadDateLine() }
    val weeklyCount = readingProgress.readArticleIdsThisWeek.size
    var glossaryExpanded by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        // Luxury broadsheet masthead
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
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
                        text = dateLine,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (weeklyCount > 0) {
                        Text(
                            text = "קראת $weeklyCount השבוע",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Normal),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(end = 4.dp),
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
                }
            }
        }

        HairlineRule()

        // Single-row calm category navigation
        CategoryTabStrip(
            selectedCategory = selectedCategory,
            onSelectCategory = onSelectCategory,
        )

        // Thin breaking news ink strip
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
                            onOpenSettings = onOpenSettings,
                        )
                    } else {
                        BoxWithConstraints(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.TopCenter,
                        ) {
                            val isWide = maxWidth >= 720.dp
                            val lead = filteredArticles.first()
                            val secondaryThree = filteredArticles.drop(1).take(3)
                            val remaining = filteredArticles.drop(4)

                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .widthIn(max = 1080.dp),
                                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 22.dp),
                                verticalArrangement = Arrangement.spacedBy(26.dp),
                            ) {
                                // Subtle interest picker on first launch (non-blocking)
                                if (!onboardingDone && selectedCategory == NewsCategory.ALL) {
                                    item(key = "interest_picker") {
                                        InterestOnboardingStrip(
                                            selected = selectedInterests,
                                            onToggle = onToggleInterest,
                                            onDone = { onCompleteOnboarding(selectedInterests) },
                                        )
                                    }
                                }

                                // Ethical "המשך קריאה" resume strip
                                if (readingProgress.lastArticleId.isNotBlank() &&
                                    readingProgress.lastArticleTitle.isNotBlank() &&
                                    selectedCategory == NewsCategory.ALL
                                ) {
                                    item(key = "continue_reading") {
                                        ContinueReadingStrip(
                                            title = readingProgress.lastArticleTitle,
                                            onClick = { onResumeArticle(readingProgress.lastArticleId) },
                                        )
                                    }
                                }

                                // "סיפור היום" — Lead story
                                item(key = "lead_story_${lead.id}") {
                                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                        KickerLabel(text = "סיפור היום  ·  ${lead.categoryEnum.labelHebrew}")
                                        LeadEditorialStory(
                                            article = lead,
                                            isWide = isWide,
                                            saved = isArticleSaved(lead),
                                            onClick = { onArticleClick(lead) },
                                            onSave = { onSaveClick(lead) },
                                        )
                                    }
                                }

                                // Three secondary stories in asymmetric newspaper grid
                                if (secondaryThree.isNotEmpty()) {
                                    item(key = "asymmetric_trio") {
                                        Column {
                                            HairlineRule()
                                            Spacer(Modifier.height(18.dp))
                                            AsymmetricTrioSection(
                                                articles = secondaryThree,
                                                isWide = isWide,
                                                onArticleClick = onArticleClick,
                                                isArticleSaved = isArticleSaved,
                                                onSaveClick = onSaveClick,
                                            )
                                        }
                                    }
                                }

                                // Only show curated magazine blocks on the front page ("הכול")
                                if (selectedCategory == NewsCategory.ALL) {
                                    // Morning digest — concise 3-minute briefing
                                    if (morningDigestArticles.isNotEmpty()) {
                                        item(key = "morning_digest") {
                                            MorningDigestBlock(
                                                articles = morningDigestArticles,
                                                onArticleClick = onArticleClick,
                                            )
                                        }
                                    }

                                    // "הנקראים ביותר" — numbered typography-only list
                                    if (mostReadArticles.isNotEmpty()) {
                                        item(key = "most_read") {
                                            MostReadBlock(
                                                articles = mostReadArticles,
                                                onArticleClick = onArticleClick,
                                            )
                                        }
                                    }

                                    // "המבט הארוך" — weekly deep reads
                                    if (longReadArticles.isNotEmpty()) {
                                        item(key = "long_read") {
                                            LongReadBlock(
                                                articles = longReadArticles,
                                                isWide = isWide,
                                                onArticleClick = onArticleClick,
                                            )
                                        }
                                    }

                                    // "מילון המונחים" — accumulated personal vocabulary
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

                                // Remaining edition list separated strictly by 1px hairline rules
                                if (remaining.isNotEmpty()) {
                                    item(key = "more_heading") {
                                        SectionHeading(
                                            title = if (selectedCategory == NewsCategory.ALL) {
                                                "עוד בגיליון"
                                            } else {
                                                selectedCategory.labelHebrew
                                            },
                                        )
                                    }
                                    items(remaining, key = { it.id }) { article ->
                                        Column {
                                            EditorialRowStory(
                                                article = article,
                                                saved = isArticleSaved(article),
                                                onClick = { onArticleClick(article) },
                                                onSave = { onSaveClick(article) },
                                            )
                                            Spacer(Modifier.height(16.dp))
                                            HairlineRule()
                                        }
                                    }
                                }

                                item(key = "edition_footer") {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(top = 8.dp, bottom = 20.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                    ) {
                                        HairlineRule()
                                        Spacer(Modifier.height(14.dp))
                                        Text(
                                            text = "AI Pulse  ·  מגזין טכנולוגיה ובינה מלאכותית",
                                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Normal),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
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
                    .clickable { onSelectCategory(category) }
                    .padding(top = 12.dp, bottom = 10.dp)
                    .testTag("category_tab_${category.id}"),
                horizontalAlignment = Alignment.CenterHorizontally,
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
        Text(
            text = "בחרו את הנושאים המעניינים אתכם כדי לסדר את העמוד הראשון בהתאם.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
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
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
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
            Text(
                text = "לכתבה",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = 10.dp),
            )
        }
        HairlineRule()
    }
}

@Composable
private fun LeadEditorialStory(
    article: NewsArticle,
    isWide: Boolean,
    saved: Boolean,
    onClick: () -> Unit,
    onSave: () -> Unit,
) {
    val content: @Composable (Modifier) -> Unit = { mod ->
        Column(
            modifier = mod.clickable(onClick = onClick),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = article.title,
                style = MaterialTheme.typography.displaySmall,
                color = MaterialTheme.colorScheme.onBackground,
            )
            if (article.summary.isNotBlank()) {
                Text(
                    text = article.summary,
                    style = EditorialDeckStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            ArticleBylineRow(article = article, saved = saved, onSave = onSave)
        }
    }

    if (isWide && article.hasValidImageUrl) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("lead_article_card"),
            horizontalArrangement = Arrangement.spacedBy(24.dp),
            verticalAlignment = Alignment.Top,
        ) {
            content(Modifier.weight(1.05f))
            ArticleImage(
                imageUrl = article.imageUrl,
                contentDescription = article.title,
                credit = article.imageCredit,
                aspectRatio = 16f / 10f,
                modifier = Modifier
                    .weight(1f)
                    .clickable(onClick = onClick),
            )
        }
    } else {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("lead_article_card"),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (article.hasValidImageUrl) {
                ArticleImage(
                    imageUrl = article.imageUrl,
                    contentDescription = article.title,
                    credit = article.imageCredit,
                    aspectRatio = 16f / 9f,
                    modifier = Modifier.clickable(onClick = onClick),
                )
            }
            content(Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun AsymmetricTrioSection(
    articles: List<NewsArticle>,
    isWide: Boolean,
    onArticleClick: (NewsArticle) -> Unit,
    isArticleSaved: (NewsArticle) -> Boolean,
    onSaveClick: (NewsArticle) -> Unit,
) {
    val first = articles.getOrNull(0) ?: return
    val rest = articles.drop(1)

    if (isWide && rest.isNotEmpty()) {
        // Asymmetric magazine layout: wide dominant story + stacked right column separated by hairline rule
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Column(
                modifier = Modifier
                    .weight(1.25f)
                    .clickable { onArticleClick(first) }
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
                    Spacer(Modifier.height(2.dp))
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
                modifier = Modifier.height(280.dp),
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
                            .clickable { onArticleClick(article) }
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
                    )
                }
            }
        }
    }
}

@Composable
private fun EditorialRowStory(
    article: NewsArticle,
    saved: Boolean,
    onClick: () -> Unit,
    onSave: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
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
                modifier = Modifier.width(106.dp),
            )
        }
    }
}

@Composable
private fun MorningDigestBlock(
    articles: List<NewsArticle>,
    onArticleClick: (NewsArticle) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant, EditorialCorner)
            .border(1.dp, MaterialTheme.colorScheme.outline, EditorialCorner)
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom,
        ) {
            KickerLabel(text = "סיכום בוקר")
            Text(
                text = "3 דקות קריאה",
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Normal),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        articles.forEachIndexed { idx, article ->
            if (idx > 0) HairlineRule()
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onArticleClick(article) }
                    .padding(vertical = 2.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = article.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    text = "${article.sourceName}  ·  ${article.publishedTimeLabel.ifBlank { article.publishedDateLabel }}",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Normal),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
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
                append("${article.readTimeMinutes} דק׳ קריאה")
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
    onOpenSettings: () -> Unit,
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
            KickerLabel(text = if (hasAnyArticles) selectedCategory.labelHebrew else "מהדורת הפתיחה")
            Text(
                text = if (hasAnyArticles) {
                    "אין כרגע כתבות במדור זה"
                } else {
                    "הגיליון ממתין לעדכון הראשון"
                },
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onBackground,
                textAlign = TextAlign.Center,
            )
            Text(
                text = if (hasAnyArticles) {
                    "ניתן לחזור למדור הכול כדי לקרוא את יתר הידיעות העדכניות."
                } else {
                    "האפליקציה מחוברת ל-Firestore במצב חינמי (Spark). לאחר הפעלת ה-Workflow ב-GitHub Actions יופיעו כאן כתבות אמיתיות מ-11 מקורות חדשות."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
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
                if (!hasAnyArticles) {
                    TextButton(
                        onClick = onOpenSettings,
                        modifier = Modifier.height(48.dp),
                    ) {
                        Text("הגדרות", color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }
}
