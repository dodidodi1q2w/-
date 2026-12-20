package com.example.ui.components

import android.icu.util.HebrewCalendar
import android.os.Build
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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
import com.example.ui.theme.EditorialCorner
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
                    .background(accentColor, RoundedCornerShape(1.dp))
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
 * Hairline horizontal rule (1.dp warm divider separating editorial sections).
 */
@Composable
fun HairlineRule(modifier: Modifier = Modifier) {
    HorizontalDivider(
        thickness = 1.dp,
        color = MaterialTheme.colorScheme.outline,
        modifier = modifier,
    )
}

/**
 * Static, spacious, high-contrast breaking headline banner (NO horizontal scrolling,
 * NO sliding/fading animations that cause smearing or ghosting).
 * Readers can tap the headline to open it, or tap prev/next arrows to browse.
 */
@Composable
fun BreakingTickerStrip(
    headlines: List<NewsArticle>,
    darkMode: Boolean,
    onHeadlineClick: (NewsArticle) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (headlines.isEmpty()) return

    val bg = if (darkMode) TickerBackgroundDark else TickerBackgroundLight
    val fg = if (darkMode) TickerForegroundDark else TickerForegroundLight
    val accent = if (darkMode) TickerAccentDark else TickerAccentLight

    var currentIndex by remember(headlines.size) { mutableIntStateOf(0) }
    val safeIndex = currentIndex.coerceIn(0, headlines.lastIndex)
    val article = headlines[safeIndex]

    Surface(
        color = bg,
        tonalElevation = 0.dp,
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 54.dp)
                .padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clickable { onHeadlineClick(article) }
                    .padding(vertical = 4.dp)
                    .testTag("ticker_item_$safeIndex"),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .background(accent, RoundedCornerShape(1.dp))
                    )
                    Text(
                        text = "מבזק  ·  ${safeIndex + 1}/${headlines.size}",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = HeeboFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                        ),
                        color = accent,
                        maxLines = 1,
                    )
                    if (article.publishedTimeLabel.isNotBlank()) {
                        Text(
                            text = "·  ${article.publishedTimeLabel}",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.Normal,
                                fontSize = 12.sp,
                            ),
                            color = fg.copy(alpha = 0.78f),
                            maxLines = 1,
                        )
                    }
                }
                Text(
                    text = article.title,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp,
                        lineHeight = 22.sp,
                    ),
                    color = fg,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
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
 * server URL is missing, generic stock/people, or fails to load.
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
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val resolved = remember(imageUrl, credit, category, contentDescription, summary) {
        resolveArticleImage(
            rawUrl = imageUrl,
            rawCredit = credit,
            category = category,
            title = contentDescription,
            summary = summary,
        )
    }
    var remoteFailed by remember(resolved.remoteUrl) { mutableStateOf(false) }

    Column(modifier = modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(aspectRatio)
                .clip(EditorialCorner)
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
 * Opaque, crisp editorial error notice with hairline border.
 */
@Composable
fun ErrorRetryCard(
    message: String,
    onRetry: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 0.dp,
        modifier = modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outline, EditorialCorner),
    ) {
        Column(
            modifier = Modifier.padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            KickerLabel(text = "הודעת מערכת")
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (onRetry != null) {
                Button(
                    onClick = onRetry,
                    shape = EditorialCorner,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.onBackground,
                        contentColor = MaterialTheme.colorScheme.background,
                    ),
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("retry_button"),
                ) {
                    Text("נסו שוב", style = MaterialTheme.typography.labelLarge)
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
