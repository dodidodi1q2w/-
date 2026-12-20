package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.FormatSize
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import kotlinx.coroutines.launch
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.ArticleComment
import com.example.data.NewsArticle
import com.example.ui.components.ArticleImage
import com.example.ui.components.CommentsSection
import com.example.ui.components.HairlineRule
import com.example.ui.components.KickerLabel
import com.example.ui.components.MarkdownText
import com.example.ui.theme.EditorialCorner
import com.example.ui.theme.EditorialDeckStyle
import com.example.ui.theme.categoryAccentColor
import com.example.ui.theme.categoryTintSurface
import com.example.viewmodel.DataState
import java.net.URLEncoder

@Composable
fun ArticleReaderScreen(
    article: NewsArticle,
    darkMode: Boolean,
    isSaved: Boolean,
    initialScrollFraction: Float,
    commentsState: DataState<List<ArticleComment>>,
    commentsCount: Int,
    commentsHasMore: Boolean,
    isLoadingMoreComments: Boolean,
    isPostingComment: Boolean,
    currentUserUid: String?,
    isAdmin: Boolean,
    onPostComment: (String, () -> Unit) -> Unit,
    onDeleteComment: (String) -> Unit,
    onLoadMoreComments: () -> Unit,
    onRetryComments: () -> Unit,
    onSaveScrollFraction: (Float) -> Unit,
    textScaleLabel: String,
    onCycleTextScale: () -> Unit,
    onBack: () -> Unit,
    onSave: () -> Unit,
) {
    BackHandler(onBack = onBack)

    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val scrollState = rememberScrollState()
    val coroutineScope = rememberCoroutineScope()
    val accent = categoryAccentColor(article.categoryEnum, darkMode)
    val softTint = categoryTintSurface(article.categoryEnum, darkMode)

    val shareArticle: () -> Unit = {
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, article.title)
            putExtra(Intent.EXTRA_TEXT, article.toShareText())
        }
        context.startActivity(Intent.createChooser(sendIntent, "שיתוף"))
    }

    val readingProgress by remember {
        derivedStateOf {
            if (scrollState.maxValue <= 0) 0f
            else (scrollState.value.toFloat() / scrollState.maxValue.toFloat()).coerceIn(0f, 1f)
        }
    }

    // Restore reading position once content has measured
    LaunchedEffect(article.id, scrollState.maxValue) {
        if (initialScrollFraction in 0.05f..0.95f && scrollState.value == 0 && scrollState.maxValue > 0) {
            scrollState.scrollTo((scrollState.maxValue * initialScrollFraction).toInt())
        }
    }

    DisposableEffect(article.id) {
        onDispose {
            val frac = if (scrollState.maxValue > 0) {
                (scrollState.value.toFloat() / scrollState.maxValue.toFloat()).coerceIn(0f, 1f)
            } else 0f
            onSaveScrollFraction(frac)
        }
    }

    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 0.dp,
        modifier = Modifier.fillMaxSize(),
    ) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface),
    ) {
        // Minimal opaque editorial header with quick text-size, share, and save controls
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.testTag("reader_back_button"),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "חזרה",
                    tint = MaterialTheme.colorScheme.onBackground,
                )
            }
            Text(
                text = "קריאה  ·  $textScaleLabel",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            IconButton(
                onClick = onCycleTextScale,
                modifier = Modifier.testTag("reader_text_size_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.FormatSize,
                    contentDescription = "שינוי גודל טקסט ($textScaleLabel)",
                    tint = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.size(22.dp),
                )
            }
            IconButton(
                onClick = shareArticle,
                modifier = Modifier.testTag("reader_top_share_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Share,
                    contentDescription = "שיתוף",
                    tint = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.size(21.dp),
                )
            }
            IconButton(
                onClick = onSave,
                modifier = Modifier.testTag("reader_save_icon"),
            ) {
                Icon(
                    imageVector = if (isSaved) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,
                    contentDescription = if (isSaved) "נשמר" else "שמור",
                    tint = if (isSaved) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onBackground,
                )
            }
        }

        // Thin reading progress bar pinned at top of article
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(3.dp)
                .background(MaterialTheme.colorScheme.outline),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(readingProgress)
                    .fillMaxHeight()
                    .background(accent),
            )
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scrollState),
            contentAlignment = Alignment.TopCenter,
        ) {
            // Comfortable 60-70 char line measure
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 650.dp)
                    .padding(horizontal = 24.dp, vertical = 28.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                // Kicker + optional factual correction indicator
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    KickerLabel(text = article.categoryEnum.labelHebrew, accentColor = accent)
                    if (article.importance >= 8) {
                        Text(
                            text = "·  ידיעה מרכזית",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Normal),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                // Giant authoritative serif headline
                Text(
                    text = article.title,
                    style = MaterialTheme.typography.displaySmall,
                    color = MaterialTheme.colorScheme.onBackground,
                )

                // Subhead / deck
                if (article.summary.isNotBlank()) {
                    Text(
                        text = article.summary,
                        style = EditorialDeckStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                HairlineRule()

                // Quiet newspaper byline, update date, and jump-to-comments button
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = "מערכת AI Pulse  ·  מקור: ${article.sourceName.ifBlank { "מקור חיצוני" }}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                        Text(
                            text = buildString {
                                if (article.publishedDateLabel.isNotBlank()) {
                                    append("עודכן: ${article.publishedDateLabel}")
                                }
                                if (article.publishedTimeLabel.isNotBlank()) {
                                    append(" בשעה ${article.publishedTimeLabel}")
                                }
                                if (isNotEmpty()) append("  ·  ")
                                append("${article.readTimeMinutes} דקות קריאה")
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Row(
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .background(MaterialTheme.colorScheme.surfaceVariant, EditorialCorner)
                            .border(1.dp, MaterialTheme.colorScheme.outline, EditorialCorner)
                            .clickable {
                                coroutineScope.launch {
                                    scrollState.animateScrollTo(scrollState.maxValue)
                                }
                            }
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                            .testTag("jump_to_comments_button"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ChatBubbleOutline,
                            contentDescription = "קפוץ לתגובות",
                            tint = accent,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = if (commentsCount > 0) "תגובות ($commentsCount)" else "תגובות",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                    }
                }

                // High-resolution photography or clean zero-people tech fallback illustration
                ArticleImage(
                    imageUrl = article.imageUrl,
                    contentDescription = article.title,
                    credit = article.imageCredit,
                    category = article.categoryEnum,
                    summary = article.summary,
                    aspectRatio = 16f / 9f,
                )

                // Section 1: מה קרה (factual summary)
                if (article.summary.isNotBlank()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(softTint, EditorialCorner)
                            .border(1.dp, MaterialTheme.colorScheme.outline, EditorialCorner)
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        KickerLabel(text = "מה קרה", accentColor = accent)
                        Text(
                            text = article.summary,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }

                // Section 2 & 3: Body (with drop cap on longer articles)
                if (article.bodyMarkdown.isNotBlank()) {
                    val isLong = article.readTimeMinutes >= 2 || article.bodyMarkdown.length >= 260
                    MarkdownText(
                        markdown = article.bodyMarkdown,
                        accentColor = accent,
                        enableDropCap = isLong,
                    )
                }

                // Section 4: הסבר בפשטות — editorial newspaper aside
                if (article.terms.isNotEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(3.dp)
                                    .height(22.dp)
                                    .background(accent)
                            )
                            Spacer(Modifier.width(10.dp))
                            KickerLabel(text = "הסבר בפשטות  ·  מושגים מהכתבה", accentColor = accent)
                        }
                        Spacer(Modifier.height(10.dp))
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(MaterialTheme.colorScheme.surfaceVariant, EditorialCorner)
                                .border(1.dp, MaterialTheme.colorScheme.outline, EditorialCorner)
                                .padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            article.terms.forEachIndexed { idx, term ->
                                if (idx > 0) HairlineRule()
                                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(
                                        text = term.term,
                                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                        color = MaterialTheme.colorScheme.onBackground,
                                    )
                                    Text(
                                        text = term.simple,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }

                // Section 5: כדי להעמיק — mandatory real source link
                if (article.hasValidSourceUrl) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        HairlineRule()
                        KickerLabel(text = "כדי להעמיק")
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clickable {
                                    try {
                                        uriHandler.openUri(article.sourceUrl)
                                    } catch (_: Exception) {
                                    }
                                }
                                .testTag("open_source_button"),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            Text(
                                text = "לקריאת הדיווח המלא במקור (${article.sourceName.ifBlank { "מקור חיצוני" }})",
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    textDecoration = TextDecoration.Underline,
                                ),
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text(
                            text = article.sourceUrl,
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Normal),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                Spacer(Modifier.height(6.dp))
                HairlineRule()

                // Quiet, sharp editorial action buttons
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(
                        onClick = onSave,
                        shape = EditorialCorner,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("reader_save_button"),
                    ) {
                        Text(if (isSaved) "נשמר" else "שמור", style = MaterialTheme.typography.labelLarge)
                    }

                    OutlinedButton(
                        onClick = {
                            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_SUBJECT, article.title)
                                putExtra(Intent.EXTRA_TEXT, article.toShareText())
                            }
                            context.startActivity(Intent.createChooser(sendIntent, "שיתוף"))
                        },
                        shape = EditorialCorner,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("reader_share_button"),
                    ) {
                        Text("שיתוף", style = MaterialTheme.typography.labelLarge)
                    }

                    Button(
                        onClick = {
                            val encoded = URLEncoder.encode(article.toShareText(), "UTF-8")
                            val waIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/?text=$encoded"))
                            try {
                                context.startActivity(waIntent)
                            } catch (_: Exception) {
                                val fallback = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_TEXT, article.toShareText())
                                }
                                context.startActivity(Intent.createChooser(fallback, "וואטסאפ"))
                            }
                        },
                        shape = EditorialCorner,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.onBackground,
                            contentColor = MaterialTheme.colorScheme.background,
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("reader_whatsapp_button"),
                    ) {
                        Text("וואטסאפ", style = MaterialTheme.typography.labelLarge)
                    }
                }

                Spacer(Modifier.height(10.dp))
                HairlineRule()

                CommentsSection(
                    commentsState = commentsState,
                    commentsCount = commentsCount,
                    hasMore = commentsHasMore,
                    isLoadingMore = isLoadingMoreComments,
                    isPosting = isPostingComment,
                    currentUserUid = currentUserUid,
                    isAdmin = isAdmin,
                    onPostComment = onPostComment,
                    onDeleteComment = onDeleteComment,
                    onLoadMore = onLoadMoreComments,
                    onRetry = onRetryComments,
                )

                Spacer(Modifier.height(28.dp))
            }
        }
    }
    }
}
