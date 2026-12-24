package com.example.ui.screens

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Done
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.FormatSize
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import kotlinx.coroutines.launch
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.R
import com.example.data.AdminAiRequest
import com.example.data.AdminSuggestedAction
import com.example.data.ArticleComment
import com.example.data.ArticleReportReason
import com.example.data.NewsArticle
import com.example.data.REPORT_DETAILS_MAX_LENGTH
import com.example.ui.components.ArticleImage
import com.example.ui.components.articleImageCacheKey
import com.example.ui.components.CommentsSection
import com.example.ui.components.HairlineRule
import com.example.ui.components.KickerLabel
import com.example.ui.components.MarkdownText
import com.example.ui.components.SectionHeading
import com.example.ui.theme.EditorialCorner
import com.example.ui.theme.EditorialDeckStyle
import com.example.ui.theme.EditorialDialogCorner
import com.example.ui.theme.EditorialImageCorner
import com.example.ui.theme.EditorialPanelCorner
import com.example.ui.theme.EditorialPillCorner
import com.example.ui.theme.categoryAccentColor
import com.example.viewmodel.DataState
import java.net.URLEncoder

@Composable
fun ArticleReaderScreen(
    article: NewsArticle,
    relatedArticles: List<NewsArticle>,
    readArticleIds: Set<String>,
    darkMode: Boolean,
    isSaved: Boolean,
    initialScrollFraction: Float,
    commentsState: DataState<List<ArticleComment>>,
    commentsCount: Int,
    commentsHasMore: Boolean,
    isLoadingMoreComments: Boolean,
    isPostingComment: Boolean,
    isSubmittingReport: Boolean,
    currentUserUid: String?,
    isAdmin: Boolean,
    adminAiRequests: List<AdminAiRequest>,
    isSubmittingAdminAi: Boolean,
    onAskAdminAi: (String, NewsArticle?) -> Unit,
    onConfirmAdminAction: (String, String?, String?, String?) -> Unit,
    onOpenRelatedArticle: (NewsArticle) -> Unit,
    onSubmitMistakeReport: (ArticleReportReason, String, () -> Unit) -> Unit,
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
    val displayArticle = remember(article) { article.sanitizedDisplayCopy() }
    val accent = categoryAccentColor(displayArticle.categoryEnum, darkMode)
    var showAdminAiDialog by remember { mutableStateOf(false) }
    var showDeleteArticleDialog by remember { mutableStateOf(false) }
    var showYouTubePlayerDialog by remember { mutableStateOf(false) }
    var showReportDialog by remember { mutableStateOf(false) }
    var pendingSuggestedAction by remember { mutableStateOf<AdminSuggestedAction?>(null) }
    var adminQuestion by remember { mutableStateOf("") }

    val openYouTubeExternal: () -> Unit = {
        if (displayArticle.hasValidYouTubeVideo) {
            try {
                uriHandler.openUri(displayArticle.videoWatchUrl)
            } catch (_: Exception) {
                try {
                    context.startActivity(
                        Intent(Intent.ACTION_VIEW, Uri.parse(displayArticle.videoWatchUrl))
                    )
                } catch (_: Exception) {
                }
            }
        }
    }

    val shareArticle: () -> Unit = {
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, displayArticle.title)
            putExtra(Intent.EXTRA_TEXT, displayArticle.toShareText())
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
                    KickerLabel(text = displayArticle.categoryEnum.labelHebrew, accentColor = accent)
                    if (displayArticle.importance >= 8) {
                        Text(
                            text = "·  ידיעה מרכזית",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Normal),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                // Giant authoritative serif headline
                Text(
                    text = displayArticle.title,
                    style = MaterialTheme.typography.displaySmall,
                    color = MaterialTheme.colorScheme.onBackground,
                )

                // Subhead / deck
                if (displayArticle.summary.isNotBlank()) {
                    Text(
                        text = displayArticle.summary,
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
                            text = "מערכת AI Pulse  ·  מקור: ${displayArticle.sourceName.ifBlank { "מקור חיצוני" }}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                        Text(
                            text = buildString {
                                if (displayArticle.publishedDateLabel.isNotBlank()) {
                                    append("עודכן: ${displayArticle.publishedDateLabel}")
                                }
                                if (displayArticle.publishedTimeLabel.isNotBlank()) {
                                    append(" בשעה ${displayArticle.publishedTimeLabel}")
                                }
                                if (isNotEmpty()) append("  ·  ")
                                append("${displayArticle.readTimeMinutes} דקות קריאה")
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Surface(
                        color = MaterialTheme.colorScheme.surface,
                        shape = EditorialPillCorner,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        tonalElevation = 0.dp,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .clip(EditorialPillCorner)
                            .clickable {
                                coroutineScope.launch {
                                    scrollState.animateScrollTo(scrollState.maxValue)
                                }
                            }
                            .testTag("jump_to_comments_button"),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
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
                }

                // High-resolution photography or clean zero-people tech fallback illustration
                ArticleImage(
                    imageUrl = displayArticle.imageUrl,
                    contentDescription = displayArticle.title,
                    credit = displayArticle.imageCredit,
                    license = displayArticle.imageLicense,
                    origin = displayArticle.imageOrigin,
                    fallbackImageUrl = displayArticle.fallbackImageUrl,
                    fallbackImageCredit = displayArticle.fallbackImageCredit,
                    fallbackImageLicense = displayArticle.fallbackImageLicense,
                    aspectRatio = 16f / 9f,
                    maxWidthPx = 1080,
                    maxHeightPx = 608,
                    cacheKey = articleImageCacheKey(displayArticle, reader = true),
                    sourceUrl = displayArticle.sourceUrl,
                )

                // Section 1: מה קרה (factual summary)
                if (displayArticle.summary.isNotBlank()) {
                    Surface(
                        color = MaterialTheme.colorScheme.surface,
                        shape = EditorialPanelCorner,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        tonalElevation = 0.dp,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            KickerLabel(text = "מה קרה", accentColor = accent)
                            Text(
                                text = displayArticle.summary,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }

                // Section 2 & 3: Uniform clean typography (no drop cap)
                if (displayArticle.bodyMarkdown.isNotBlank()) {
                    MarkdownText(
                        markdown = displayArticle.bodyMarkdown,
                        accentColor = accent,
                        enableDropCap = false,
                    )
                }

                // Official YouTube video related to this article ONLY (never a separate tab)
                if (displayArticle.hasValidYouTubeVideo) {
                    ArticleYouTubeVideoCard(
                        article = displayArticle,
                        accentColor = accent,
                        onPlayEmbedded = { showYouTubePlayerDialog = true },
                        onOpenExternal = openYouTubeExternal,
                    )
                }

                // Multi-source Consensus Section ("מה אומרים על זה") — ONLY if >= 3 independent sources agree
                if (displayArticle.hasValidConsensusOpinions) {
                    Surface(
                        color = MaterialTheme.colorScheme.surface,
                        shape = EditorialPanelCorner,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        tonalElevation = 0.dp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("reader_consensus_section"),
                    ) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                KickerLabel(text = "מה אומרים על זה", accentColor = accent)
                                Text(
                                    text = "סנטימנט כללי: ${displayArticle.consensusSentimentHebrew}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onBackground,
                                )
                            }
                            Text(
                                text = displayArticle.opinionSummary,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "מקורות בלתי תלויים (${displayArticle.distinctOpinionSources.size}): ${displayArticle.distinctOpinionSources.joinToString(" · ")}",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Normal),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                // Section 4: הסבר בפשטות — editorial newspaper aside
                if (displayArticle.terms.isNotEmpty()) {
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
                                    .clip(CircleShape)
                                    .background(accent)
                            )
                            Spacer(Modifier.width(10.dp))
                            KickerLabel(text = "הסבר בפשטות  ·  מושגים מהכתבה", accentColor = accent)
                        }
                        Spacer(Modifier.height(10.dp))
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
                                displayArticle.terms.forEachIndexed { idx, term ->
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
                }

                // Section 5: כדי להעמיק — mandatory real source link
                if (displayArticle.hasValidSourceUrl) {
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
                                        uriHandler.openUri(displayArticle.sourceUrl)
                                    } catch (_: Exception) {
                                    }
                                }
                                .testTag("open_source_button"),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            Text(
                                text = "לקריאת הדיווח המלא במקור (${displayArticle.sourceName.ifBlank { "מקור חיצוני" }})",
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    textDecoration = TextDecoration.Underline,
                                ),
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text(
                            text = displayArticle.sourceUrl,
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Normal),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                Spacer(Modifier.height(6.dp))
                HairlineRule()

                // Icon-only Save / Share / WhatsApp actions (48.dp touch targets, clean pill spacing)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(
                        onClick = onSave,
                        shape = EditorialPillCorner,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("reader_save_button"),
                    ) {
                        Icon(
                            imageVector = if (isSaved) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,
                            contentDescription = if (isSaved) "הכתבה שמורה" else "שמירת כתבה",
                            tint = if (isSaved) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onBackground,
                            modifier = Modifier.size(22.dp),
                        )
                    }

                    OutlinedButton(
                        onClick = shareArticle,
                        shape = EditorialPillCorner,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("reader_share_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Share,
                            contentDescription = "שיתוף כתבה",
                            tint = MaterialTheme.colorScheme.onBackground,
                            modifier = Modifier.size(22.dp),
                        )
                    }

                    OutlinedButton(
                        onClick = {
                            val shareText = displayArticle.toShareText()
                            val encoded = URLEncoder.encode(shareText, "UTF-8")
                            val waIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/?text=$encoded"))
                            try {
                                context.startActivity(waIntent)
                            } catch (_: Exception) {
                                val fallback = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_TEXT, shareText)
                                }
                                context.startActivity(Intent.createChooser(fallback, "שיתוף בוואטסאפ"))
                            }
                        },
                        shape = EditorialPillCorner,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("reader_whatsapp_button"),
                    ) {
                        Icon(
                            painter = painterResource(id = R.drawable.ic_whatsapp),
                            contentDescription = "שיתוף בוואטסאפ",
                            tint = Color.Unspecified,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }

                // Quiet, unobtrusive mistake reporting affordance
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Start,
                ) {
                    TextButton(
                        onClick = { showReportDialog = true },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("report_article_mistake_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Flag,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "דיווח על טעות בכתבה",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                // Admin-only tools (d0527102665@gmail.com ONLY)
                if (isAdmin) {
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Button(
                            onClick = { showAdminAiDialog = true },
                            shape = EditorialPillCorner,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.onBackground,
                                contentColor = MaterialTheme.colorScheme.background,
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("admin_ask_ai_article_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Psychology,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("שאל את ה-AI", style = MaterialTheme.typography.labelLarge)
                        }

                        OutlinedButton(
                            onClick = { showDeleteArticleDialog = true },
                            shape = EditorialPillCorner,
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("admin_delete_article_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = "מחיקת כתבה מהמאגר",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(4.dp))
                            Text("מחק כתבה", color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }

                if (relatedArticles.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    RelatedArticlesSection(
                        articles = relatedArticles,
                        heroArticle = displayArticle,
                        readArticleIds = readArticleIds,
                        darkMode = darkMode,
                        onArticleClick = onOpenRelatedArticle,
                    )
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

    if (showDeleteArticleDialog && isAdmin) {
        AlertDialog(
            onDismissRequest = { showDeleteArticleDialog = false },
            shape = EditorialDialogCorner,
            title = { Text("מחיקת כתבה מהשרת") },
            text = {
                Text("האם למחוק לצמיתות את \"${displayArticle.title}\" ממאגר Firestore לכל המשתמשים?")
            },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteArticleDialog = false
                        onConfirmAdminAction("delete_article", displayArticle.id, null, "מחיקת כתבה")
                    },
                    shape = EditorialPillCorner,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                ) {
                    Text("מחק לצמיתות")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteArticleDialog = false }) {
                    Text("ביטול")
                }
            },
        )
    }

    if (showAdminAiDialog && isAdmin) {
        val articleRequests = remember(adminAiRequests, displayArticle.id) {
            adminAiRequests.filter { it.articleId == displayArticle.id }.take(4)
        }
        AlertDialog(
            onDismissRequest = { showAdminAiDialog = false },
            shape = EditorialDialogCorner,
            title = { Text("עוזר AI למנהל · על כתבה זו") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "השאלה נשמרת בתור Firestore ומעובדת אוטומטית על ידי שרת GitHub Actions (עד כ-5 דקות).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = adminQuestion,
                        onValueChange = { adminQuestion = it },
                        placeholder = { Text("למשל: סכם בפשטות או בדוק אמינות…") },
                        singleLine = false,
                        maxLines = 3,
                        shape = EditorialCorner,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (isSubmittingAdminAi) {
                        CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                    }
                    articleRequests.forEach { req ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, MaterialTheme.colorScheme.outline, EditorialCorner)
                                .background(MaterialTheme.colorScheme.surface, EditorialCorner)
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = "שאלה: ${req.question}",
                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onBackground,
                            )
                            when (req.status) {
                                "pending", "processing" -> {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        CircularProgressIndicator(
                                            color = MaterialTheme.colorScheme.primary,
                                            strokeWidth = 2.dp,
                                            modifier = Modifier.size(14.dp),
                                        )
                                        Text(
                                            text = "ה-AI חושב… התשובה תופיע כאן אוטומטית.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                }
                                "error" -> {
                                    Text(
                                        text = req.errorMessage.ifBlank { "שגיאה בעיבוד הבקשה בשרת." },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                                else -> {
                                    if (req.answer.isNotBlank()) {
                                        Text(
                                            text = req.answer,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurface,
                                        )
                                    }
                                    val sug = req.suggestedAction
                                    if (sug != null) {
                                        OutlinedButton(
                                            onClick = { pendingSuggestedAction = sug },
                                            shape = EditorialPillCorner,
                                            modifier = Modifier.heightIn(min = 48.dp),
                                        ) {
                                            Text(sug.label, style = MaterialTheme.typography.labelMedium)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val q = adminQuestion.trim()
                        if (q.isNotEmpty()) {
                            onAskAdminAi(q, displayArticle)
                            adminQuestion = ""
                        }
                    },
                    enabled = adminQuestion.isNotBlank() && !isSubmittingAdminAi,
                    shape = EditorialPillCorner,
                ) {
                    Text("שלח שאלה")
                }
            },
            dismissButton = {
                TextButton(onClick = { showAdminAiDialog = false }) {
                    Text("סגירה")
                }
            },
        )
    }

    val pendingSug = pendingSuggestedAction
    if (pendingSug != null && isAdmin) {
        AlertDialog(
            onDismissRequest = { pendingSuggestedAction = null },
            shape = EditorialDialogCorner,
            title = { Text("אישור פעולת מנהל") },
            text = { Text("להפעיל את הפעולה המוצעת: \"${pendingSug.label}\"?") },
            confirmButton = {
                Button(
                    onClick = {
                        val act = pendingSug
                        pendingSuggestedAction = null
                        showAdminAiDialog = false
                        onConfirmAdminAction(
                            act.type,
                            act.articleId ?: displayArticle.id,
                            act.commentId,
                            act.label,
                        )
                    },
                    shape = EditorialPillCorner,
                ) {
                    Text("אישור וביצוע")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingSuggestedAction = null }) {
                    Text("ביטול")
                }
            },
        )
    }

    if (showReportDialog) {
        ArticleReportDialog(
            articleTitle = displayArticle.title,
            isSubmitting = isSubmittingReport,
            onSubmit = { reason, details ->
                onSubmitMistakeReport(reason, details) {
                    showReportDialog = false
                }
            },
            onDismiss = { if (!isSubmittingReport) showReportDialog = false },
        )
    }

    if (showYouTubePlayerDialog && displayArticle.hasValidYouTubeVideo) {
        YouTubeEmbedDialog(
            videoId = displayArticle.videoId.trim(),
            videoTitle = displayArticle.videoTitle.ifBlank { displayArticle.title },
            videoChannel = displayArticle.videoChannel,
            onOpenExternal = openYouTubeExternal,
            onDismiss = { showYouTubePlayerDialog = false },
        )
    }
}

@Composable
private fun RelatedArticlesSection(
    articles: List<NewsArticle>,
    heroArticle: NewsArticle,
    readArticleIds: Set<String>,
    darkMode: Boolean,
    onArticleClick: (NewsArticle) -> Unit,
) {
    val imageDedupe = remember(heroArticle, articles) {
        val heroIdentity = com.example.data.ArticleDeduplicator.effectiveImageIdentity(heroArticle)
        val reserved = if (heroIdentity.isNotEmpty()) setOf(heroIdentity) else emptySet()
        com.example.ui.components.computeDisplayImageDedupe(articles, reservedIdentities = reserved)
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("related_articles_section"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SectionHeading(
            title = "כתבות קשורות",
            subtitle = "מתוך הכתבות הטעונות",
        )
        articles.forEachIndexed { idx, rel ->
            val accent = categoryAccentColor(rel.categoryEnum, darkMode)
            val isRead = rel.id in readArticleIds
            if (idx > 0) HairlineRule()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .semantics {
                        stateDescription = if (isRead) "כתבה שנקראה" else "כתבה שלא נקראה"
                    }
                    .clickable { onArticleClick(rel) }
                    .padding(vertical = 4.dp)
                    .testTag("related_article_$idx"),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    KickerLabel(
                        text = buildString {
                            rel.headlineBadgeLabel.takeIf { it.isNotBlank() }?.let {
                                append(it)
                                append("  ·  ")
                            }
                            append(rel.categoryEnum.labelHebrew)
                        },
                        accentColor = accent,
                    )
                    Text(
                        text = rel.title,
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontWeight = if (isRead) FontWeight.Normal else FontWeight.Bold,
                        ),
                        color = if (isRead) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onBackground,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = buildString {
                                if (rel.sourceName.isNotBlank()) append(rel.sourceName)
                                val time = rel.publishedTimeLabel.ifBlank { rel.publishedDateLabel }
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
                        if (isRead) {
                            Icon(
                                imageVector = Icons.Rounded.Done,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(12.dp),
                            )
                            Text(
                                text = "נקרא",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                ArticleImage(
                    imageUrl = rel.imageUrl,
                    contentDescription = rel.title,
                    credit = rel.imageCredit,
                    license = rel.imageLicense,
                    origin = rel.imageOrigin,
                    thumbnailUrl = rel.imageThumbnailUrl,
                    fallbackImageUrl = rel.fallbackImageUrl,
                    fallbackThumbnailUrl = rel.fallbackImageThumbnailUrl,
                    fallbackImageCredit = rel.fallbackImageCredit,
                    fallbackImageLicense = rel.fallbackImageLicense,
                    aspectRatio = 4f / 3f,
                    showCredit = false,
                    forceFallback = rel.id in imageDedupe.forceFallbackIds,
                    suppressImage = rel.id in imageDedupe.suppressImageIds,
                    maxWidthPx = 720,
                    maxHeightPx = 540,
                    cacheKey = articleImageCacheKey(rel, reader = false),
                    sourceUrl = rel.sourceUrl,
                    modifier = Modifier.width(128.dp),
                )
            }
        }
    }
}

@Composable
private fun ArticleReportDialog(
    articleTitle: String,
    isSubmitting: Boolean,
    onSubmit: (ArticleReportReason, String) -> Unit,
    onDismiss: () -> Unit,
) {
    var selectedReason by remember { mutableStateOf(ArticleReportReason.FACTUAL) }
    var details by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = EditorialDialogCorner,
        containerColor = MaterialTheme.colorScheme.surface,
        title = { Text("דיווח על טעות בכתבה") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = articleTitle,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    ArticleReportReason.entries.forEach { reason ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clickable(
                                    enabled = !isSubmitting,
                                    role = Role.RadioButton,
                                ) { selectedReason = reason }
                                .testTag("report_reason_${reason.id}"),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = selectedReason == reason,
                                onClick = { if (!isSubmitting) selectedReason = reason },
                            )
                            Text(
                                text = reason.labelHebrew,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = details,
                    onValueChange = { if (it.length <= REPORT_DETAILS_MAX_LENGTH) details = it },
                    label = { Text("פירוט קצר (רשות)") },
                    placeholder = { Text("מה לא מדויק בכתבה?") },
                    maxLines = 3,
                    enabled = !isSubmitting,
                    shape = EditorialCorner,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("report_details_input"),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSubmit(selectedReason, details) },
                enabled = !isSubmitting,
                shape = EditorialPillCorner,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.onBackground,
                    contentColor = MaterialTheme.colorScheme.background,
                ),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("submit_article_report_button"),
            ) {
                if (isSubmitting) {
                    CircularProgressIndicator(
                        color = MaterialTheme.colorScheme.background,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(18.dp),
                    )
                } else {
                    Text("שליחת דיווח")
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !isSubmitting,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text("ביטול")
            }
        },
    )
}

@Composable
private fun ArticleYouTubeVideoCard(
    article: NewsArticle,
    accentColor: Color,
    onPlayEmbedded: () -> Unit,
    onOpenExternal: () -> Unit,
) {
    val context = LocalContext.current
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = EditorialPanelCorner,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        tonalElevation = 0.dp,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("article_youtube_section"),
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
                KickerLabel(text = "סרטון קשור  ·  YouTube", accentColor = accentColor)
                if (article.videoDurationLabel.isNotBlank()) {
                    Text(
                        text = article.videoDurationLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .background(MaterialTheme.colorScheme.surface, EditorialPillCorner)
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .clip(EditorialImageCorner)
                    .background(Color(0xFF141414))
                    .clickable(onClick = onPlayEmbedded)
                    .testTag("article_youtube_thumbnail_button"),
                contentAlignment = Alignment.Center,
            ) {
            AsyncImage(
                model = ImageRequest.Builder(context)
                    .data(article.resolvedVideoThumbnailUrl)
                    .crossfade(false)
                    .build(),
                contentDescription = article.videoTitle.ifBlank { "תמונת סרטון YouTube רשמי" },
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.28f)),
            )
            Surface(
                shape = CircleShape,
                color = Color(0xE6141414),
                modifier = Modifier
                    .size(56.dp)
                    .border(1.5.dp, Color.White.copy(alpha = 0.9f), CircleShape),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = "נגן סרטון YouTube",
                        tint = Color.White,
                        modifier = Modifier.size(32.dp),
                    )
                }
            }
        }

        if (article.videoTitle.isNotBlank() || article.videoChannel.isNotBlank()) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (article.videoTitle.isNotBlank()) {
                    Text(
                        text = article.videoTitle,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (article.videoChannel.isNotBlank()) {
                    Text(
                        text = "ערוץ רשמי: ${article.videoChannel}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Button(
                onClick = onPlayEmbedded,
                shape = EditorialPillCorner,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.onBackground,
                    contentColor = MaterialTheme.colorScheme.background,
                ),
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("article_youtube_play_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "צפייה בכתבה",
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            OutlinedButton(
                onClick = onOpenExternal,
                shape = EditorialPillCorner,
                modifier = Modifier
                    .height(48.dp)
                    .testTag("article_youtube_external_button"),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                    contentDescription = "פתיחה באפליקציית YouTube",
                    tint = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "ב-YouTube",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                )
            }
        }
        }
    }
}

private val SAFE_YOUTUBE_ID_PATTERN = Regex("^[A-Za-z0-9_-]{11}$")

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun YouTubeEmbedDialog(
    videoId: String,
    videoTitle: String,
    videoChannel: String,
    onOpenExternal: () -> Unit,
    onDismiss: () -> Unit,
) {
    if (!SAFE_YOUTUBE_ID_PATTERN.matches(videoId)) return

    var webViewRef by remember(videoId) { mutableStateOf<WebView?>(null) }
    val embedHtml = remember(videoId) {
        """
        <!DOCTYPE html>
        <html>
        <head>
          <meta charset="utf-8" />
          <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no" />
          <meta name="referrer" content="strict-origin-when-cross-origin" />
          <style>
            html, body { margin: 0; padding: 0; width: 100%; height: 100%; background: #000000; overflow: hidden; }
            iframe { border: 0; width: 100%; height: 100%; display: block; }
          </style>
        </head>
        <body>
          <iframe
            src="https://www.youtube-nocookie.com/embed/$videoId?autoplay=1&rel=0&playsinline=1"
            title="YouTube video player"
            allow="accelerometer; autoplay; clipboard-write; encrypted-media; gyroscope; picture-in-picture; web-share"
            allowfullscreen>
          </iframe>
        </body>
        </html>
        """.trimIndent()
    }

    DisposableEffect(videoId) {
        onDispose {
            webViewRef?.apply {
                stopLoading()
                loadUrl("about:blank")
                destroy()
            }
            webViewRef = null
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surface,
            shape = EditorialDialogCorner,
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .widthIn(max = 720.dp)
                .testTag("youtube_embed_dialog"),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = videoTitle.ifBlank { "נגן YouTube רשמי" },
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onBackground,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (videoChannel.isNotBlank()) {
                            Text(
                                text = videoChannel,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    TextButton(
                        onClick = onOpenExternal,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("youtube_dialog_open_external_button"),
                    ) {
                        Text("פתח ב-YouTube", style = MaterialTheme.typography.labelMedium)
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("youtube_player_close_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "סגירת נגן הווידאו",
                            tint = MaterialTheme.colorScheme.onBackground,
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 9f)
                        .background(Color.Black),
                ) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            WebView(ctx).apply {
                                layoutParams = ViewGroup.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                )
                                setBackgroundColor(android.graphics.Color.BLACK)
                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                settings.mediaPlaybackRequiresUserGesture = false
                                settings.loadsImagesAutomatically = true
                                webChromeClient = WebChromeClient()
                                webViewClient = WebViewClient()
                                loadDataWithBaseURL(
                                    "https://www.youtube.com",
                                    embedHtml,
                                    "text/html",
                                    "utf-8",
                                    null,
                                )
                                webViewRef = this
                            }
                        },
                    )
                }
            }
        }
    }
}
