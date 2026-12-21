package com.example.ui.components

import android.icu.util.HebrewCalendar
import android.os.Build
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.data.NewsArticle
import com.example.data.NewsCategory
import com.example.ui.theme.EditorialImageCorner
import com.example.ui.theme.EditorialPanelCorner
import com.example.ui.theme.EditorialPillCorner
import com.example.ui.theme.HeeboFontFamily
import com.example.ui.theme.TickerAccentDark
import com.example.ui.theme.TickerAccentLight
import com.example.ui.theme.TickerBackgroundDark
import com.example.ui.theme.TickerBackgroundLight
import com.example.ui.theme.TickerForegroundDark
import com.example.ui.theme.TickerForegroundLight
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val HEBREW_MONTHS = arrayOf(
    "תשרי", "חשוון", "כסלו", "טבת", "שבט", "אדר א׳",
    "אדר", "ניסן", "אייר", "סיוון", "תמוז", "אב", "אלול"
)

private fun toHebrewDayNumeral(day: Int): String = when (day) {
    1 -> "א׳"
    2 -> "ב׳"
    3 -> "ג׳"
    4 -> "ד׳"
    5 -> "ה׳"
    6 -> "ו׳"
    7 -> "ז׳"
    8 -> "ח׳"
    9 -> "ט׳"
    10 -> "י׳"
    11 -> "י״א"
    12 -> "י״ב"
    13 -> "י״ג"
    14 -> "י״ד"
    15 -> "ט״ו"
    16 -> "ט״ז"
    17 -> "י״ז"
    18 -> "י״ח"
    19 -> "י״ט"
    20 -> "כ׳"
    21 -> "כ״א"
    22 -> "כ״ב"
    23 -> "כ״ג"
    24 -> "כ״ד"
    25 -> "כ״ה"
    26 -> "כ״ו"
    27 -> "כ״ז"
    28 -> "כ״ח"
    29 -> "כ״ט"
    30 -> "ל׳"
    else -> day.toString()
}

private fun toHebrewYearShort(year: Int): String {
    val letters = mapOf(
        400 to "ת", 300 to "ש", 200 to "ר", 100 to "ק",
        90 to "צ", 80 to "פ", 70 to "ע", 60 to "ס", 50 to "נ",
        40 to "מ", 30 to "ל", 20 to "כ", 10 to "י",
        9 to "ט", 8 to "ח", 7 to "ז", 6 to "ו", 5 to "ה",
        4 to "ד", 3 to "ג", 2 to "ב", 1 to "א",
    )
    var rem = year % 1000
    val sb = StringBuilder()
    for ((value, glyph) in letters) {
        while (rem >= value) {
            sb.append(glyph)
            rem -= value
        }
    }
    val raw = sb.toString()
    return if (raw.length >= 2) {
        "${raw.dropLast(1)}״${raw.last()}"
    } else {
        raw
    }
}

/**
 * Returns both Hebrew calendar date and Gregorian date for the magazine masthead.
 */
fun formatMastheadDateLine(date: Date = Date()): String {
    val gregorian = SimpleDateFormat("EEEE, d בMMMM yyyy", Locale("he", "IL")).format(date)
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return gregorian
    return try {
        val hc = HebrewCalendar()
        hc.time = date
        val day = hc.get(HebrewCalendar.DAY_OF_MONTH)
        val monthIdx = hc.get(HebrewCalendar.MONTH)
        val isLeap = hc.getActualMaximum(HebrewCalendar.MONTH) == 12
        val monthName = if (monthIdx == HebrewCalendar.ADAR && isLeap) {
            "אדר ב׳"
        } else {
            HEBREW_MONTHS.getOrElse(monthIdx) { "" }
        }
        val year = hc.get(HebrewCalendar.YEAR)
        val hebrewStr = "${toHebrewDayNumeral(day)} ב$monthName ${toHebrewYearShort(year)}"
        "$gregorian  ·  $hebrewStr"
    } catch (_: Exception) {
        gregorian
    }
}

/**
 * Restrained magazine section kicker with a subtle colored square marker.
 * Zero loud pills, crisp contrast on both white and slate surfaces.
 */
@Composable
fun KickerLabel(
    text: String,
    modifier: Modifier = Modifier,
    emphasized: Boolean = true,
    accentColor: Color = MaterialTheme.colorScheme.primary,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (emphasized) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .background(accentColor, CircleShape)
            )
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = HeeboFontFamily,
                fontWeight = FontWeight.Bold,
            ),
            color = if (emphasized) accentColor else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Hairline horizontal rule (subtle divider separating editorial sections).
 */
@Composable
fun HairlineRule(modifier: Modifier = Modifier) {
    HorizontalDivider(
        thickness = 1.dp,
        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.65f),
        modifier = modifier,
    )
}

/**
 * TV-news-channel style Breaking Strip ("מבזקים"):
 * - Prominent red banner with clear white typography and opaque surface (zero ghosting).
 * - Highlights major model/innovation badges ("מודל חדש", "כלי חדש", "חידוש חשוב").
 * - NO article count and NO 1/5 counter.
 * - Auto-rotates cleanly every 3 seconds with pause-on-touch/hold and manual chevrons.
 */
@Composable
fun BreakingTickerStrip(
    headlines: List<NewsArticle>,
    darkMode: Boolean,
    onHeadlineClick: (NewsArticle) -> Unit,
    modifier: Modifier = Modifier,
) {
    val bannerBg = if (darkMode) Color(0xFF9F1D19) else Color(0xFFB3261E)
    val labelBg = if (darkMode) Color(0xFF6B100E) else Color(0xFF7F1611)
    val fg = Color.White
    val badgeBg = Color(0xFFFFE082)
    val badgeFg = Color(0xFF1A1614)

    if (headlines.isEmpty()) {
        Surface(
            color = bannerBg,
            tonalElevation = 0.dp,
            modifier = modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 60.dp)
                    .padding(start = 14.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier
                        .background(labelBg, RoundedCornerShape(8.dp))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .background(Color(0xFFFF5252), CircleShape)
                    )
                    Text(
                        text = "מבזקים",
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontFamily = HeeboFontFamily,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 13.sp,
                        ),
                        color = fg,
                        maxLines = 1,
                    )
                }
                Text(
                    text = "מערכת AI Pulse סורקת מקורות מידע ומתעדכנת ברציפות…",
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontFamily = HeeboFontFamily,
                        fontWeight = FontWeight.Medium,
                        fontSize = 14.sp,
                    ),
                    color = fg.copy(alpha = 0.92f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        return
    }

    var currentIndex by remember(headlines.size) { mutableIntStateOf(0) }
    var isTouchPaused by remember { mutableStateOf(false) }

    LaunchedEffect(headlines.size, isTouchPaused) {
        if (headlines.size <= 1 || isTouchPaused) return@LaunchedEffect
        while (true) {
            kotlinx.coroutines.delay(3000L)
            currentIndex = (currentIndex + 1) % headlines.size
        }
    }

    val safeIndex = currentIndex.coerceIn(0, headlines.lastIndex)
    val article = headlines[safeIndex]

    Surface(
        color = bannerBg,
        tonalElevation = 0.dp,
        modifier = modifier
            .fillMaxWidth()
            .pointerInput(headlines.size) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        val anyPressed = event.changes.any { it.pressed }
                        isTouchPaused = anyPressed
                    }
                }
            },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 66.dp)
                .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Bold TV-style "מבזקים" tag block with live dot
            Row(
                modifier = Modifier
                    .background(labelBg, RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .background(Color(0xFFFF5252), CircleShape)
                )
                Text(
                    text = "מבזקים",
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontFamily = HeeboFontFamily,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 13.sp,
                    ),
                    color = fg,
                    maxLines = 1,
                )
            }

            // Clean, crisp animated transition on opaque surface (zero text ghosting/overlapping)
            androidx.compose.animation.AnimatedContent(
                targetState = safeIndex,
                transitionSpec = {
                    val enter = androidx.compose.animation.fadeIn(
                        animationSpec = androidx.compose.animation.core.tween(200)
                    )
                    val exit = androidx.compose.animation.fadeOut(
                        animationSpec = androidx.compose.animation.core.tween(150)
                    )
                    enter togetherWith exit
                },
                label = "tv_breaking_ticker",
                modifier = Modifier
                    .weight(1f)
                    .background(bannerBg)
                    .clickable { onHeadlineClick(article) }
                    .testTag("ticker_item_$safeIndex"),
            ) { idx ->
                val item = headlines.getOrElse(idx) { article }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(bannerBg),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val badge = item.headlineBadgeLabel ?: when {
                            item.hasInnovationPriority -> "חידוש חשוב"
                            item.categoryEnum == NewsCategory.MODELS -> "מודל חדש"
                            else -> null
                        }
                        if (!badge.isNullOrBlank()) {
                            Box(
                                modifier = Modifier
                                    .background(badgeBg, RoundedCornerShape(6.dp))
                                    .padding(horizontal = 6.dp, vertical = 1.dp),
                            ) {
                                Text(
                                    text = badge,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 11.sp,
                                    ),
                                    color = badgeFg,
                                    maxLines = 1,
                                )
                            }
                        }
                        val metaLine = listOfNotNull(
                            item.publishedTimeLabel.takeIf { it.isNotBlank() },
                            item.sourceName.takeIf { it.isNotBlank() },
                        ).joinToString("  ·  ")
                        if (metaLine.isNotBlank()) {
                            Text(
                                text = metaLine,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = FontWeight.Medium,
                                    fontSize = 12.sp,
                                ),
                                color = fg.copy(alpha = 0.88f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp,
                            lineHeight = 22.sp,
                        ),
                        color = fg,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (headlines.size > 1) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = {
                            currentIndex = if (safeIndex == 0) headlines.lastIndex else safeIndex - 1
                        },
                        modifier = Modifier.testTag("ticker_prev_button"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                            contentDescription = "מבזק קודם",
                            tint = fg,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    IconButton(
                        onClick = {
                            currentIndex = (safeIndex + 1) % headlines.size
                        },
                        modifier = Modifier.testTag("ticker_next_button"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                            contentDescription = "מבזק הבא",
                            tint = fg,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
            }
        }
    }
}

/**
 * High-performance editorial image using Coil AsyncImage (NO SubcomposeAsyncImage
 * to prevent flickering, layout jumps, and ghosting during fast scrolling).
 * Automatically falls back to bespoke zero-people local tech artwork when the
 * server URL is missing, duplicate, generic stock/people, or fails to load.
 */
@Composable
fun ArticleImage(
    imageUrl: String,
    contentDescription: String,
    credit: String = "",
    category: NewsCategory = NewsCategory.AI,
    summary: String = "",
    aspectRatio: Float = 16f / 9f,
    showCredit: Boolean = true,
    forceFallback: Boolean = false,
    seed: Int = 0,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val resolved = remember(imageUrl, credit, category, contentDescription, summary, forceFallback, seed) {
        resolveArticleImage(
            rawUrl = imageUrl,
            rawCredit = credit,
            category = category,
            title = contentDescription,
            summary = summary,
            forceFallback = forceFallback,
            seed = seed,
        )
    }
    var remoteFailed by remember(resolved.remoteUrl) { mutableStateOf(false) }

    Column(modifier = modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(aspectRatio)
                .clip(EditorialImageCorner)
                .background(MaterialTheme.colorScheme.surfaceVariant),
        ) {
            if (resolved.remoteUrl != null && !remoteFailed) {
                val request = remember(resolved.remoteUrl, context) {
                    ImageRequest.Builder(context)
                        .data(resolved.remoteUrl)
                        .crossfade(false) // Zero crossfade ghosting during fast scrolling
                        .build()
                }
                AsyncImage(
                    model = request,
                    contentDescription = contentDescription,
                    contentScale = ContentScale.Crop,
                    placeholder = painterResource(resolved.fallbackResId),
                    error = painterResource(resolved.fallbackResId),
                    fallback = painterResource(resolved.fallbackResId),
                    onError = { remoteFailed = true },
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Image(
                    painter = painterResource(resolved.fallbackResId),
                    contentDescription = contentDescription,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        val finalCredit = if (remoteFailed || resolved.isUsingLocalFallback) {
            "איור מערכת: AI Pulse"
        } else {
            resolved.creditLabel
        }
        if (showCredit && finalCredit.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = finalCredit,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontWeight = FontWeight.Normal,
                    fontSize = 11.5.sp,
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Editorial section header with crisp top accent bar and optional subtitle.
 */
@Composable
fun SectionHeading(
    title: String,
    subtitle: String? = null,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        HorizontalDivider(thickness = 2.dp, color = accentColor)
        Spacer(Modifier.height(9.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                color = accentColor,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Normal),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * Opaque, crisp editorial error or offline notice with hairline border and retry CTA.
 */
@Composable
fun ErrorRetryCard(
    message: String,
    onRetry: (() -> Unit)?,
    modifier: Modifier = Modifier,
    isOffline: Boolean = false,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = EditorialPanelCorner,
        tonalElevation = 0.dp,
        modifier = modifier
            .fillMaxWidth()
            .testTag(if (isOffline) "offline_error_card" else "error_retry_card"),
    ) {
        Column(
            modifier = Modifier.padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (isOffline) {
                    Icon(
                        imageVector = Icons.Rounded.CloudOff,
                        contentDescription = "אין חיבור לאינטרנט",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                }
                KickerLabel(
                    text = if (isOffline) "אין חיבור לאינטרנט" else "הודעת מערכת",
                )
            }
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (onRetry != null) {
                Button(
                    onClick = onRetry,
                    shape = EditorialPillCorner,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.onBackground,
                        contentColor = MaterialTheme.colorScheme.background,
                    ),
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("retry_button"),
                ) {
                    Text("ניסיון חוזר", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

/**
 * Quiet editorial category kicker helper for backward compatibility.
 */
@Composable
fun CategoryPill(
    category: NewsCategory,
    modifier: Modifier = Modifier,
    emphasized: Boolean = false,
) {
    KickerLabel(
        text = category.labelHebrew,
        emphasized = emphasized || true,
        modifier = modifier,
    )
}
