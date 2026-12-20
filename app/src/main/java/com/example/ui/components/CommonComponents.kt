package com.example.ui.components

import android.icu.util.HebrewCalendar
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImagePainter
import coil.compose.SubcomposeAsyncImage
import coil.compose.SubcomposeAsyncImageContent
import com.example.data.NewsArticle
import com.example.data.NewsCategory
import com.example.ui.theme.EditorialCorner
import com.example.ui.theme.HeeboFontFamily
import com.example.ui.theme.TickerBackgroundDark
import com.example.ui.theme.TickerBackgroundLight
import com.example.ui.theme.TickerForegroundDark
import com.example.ui.theme.TickerForegroundLight
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val SharpCorner = RoundedCornerShape(2.dp)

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
 * Restrained magazine section kicker — crimson typography only, zero pills or boxes.
 */
@Composable
fun KickerLabel(
    text: String,
    modifier: Modifier = Modifier,
    emphasized: Boolean = true,
) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall.copy(
            fontFamily = HeeboFontFamily,
            fontWeight = FontWeight.Bold,
        ),
        color = if (emphasized) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )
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
 * Minimal ink ticker bar with latest factual news lines. No blinking dots or emojis.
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
    val scrollState = rememberScrollState()

    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(bg)
            .padding(vertical = 8.dp, horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "מבזקים",
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = HeeboFontFamily,
                fontWeight = FontWeight.Bold,
            ),
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
        )
        Spacer(Modifier.width(12.dp))
        Box(
            modifier = Modifier
                .width(1.dp)
                .height(14.dp)
                .background(fg.copy(alpha = 0.25f))
        )
        Spacer(Modifier.width(12.dp))

        Row(
            modifier = Modifier
                .weight(1f)
                .horizontalScroll(scrollState),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            headlines.forEachIndexed { index, article ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(SharpCorner)
                        .clickable { onHeadlineClick(article) }
                        .padding(vertical = 2.dp)
                        .testTag("ticker_item_$index"),
                ) {
                    if (article.publishedTimeLabel.isNotBlank()) {
                        Text(
                            text = article.publishedTimeLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = fg.copy(alpha = 0.65f),
                        )
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(
                        text = article.title,
                        style = MaterialTheme.typography.labelMedium,
                        color = fg,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (index < headlines.lastIndex) {
                        Spacer(Modifier.width(16.dp))
                        Text(
                            text = "|",
                            style = MaterialTheme.typography.labelSmall,
                            color = fg.copy(alpha = 0.28f),
                        )
                    }
                }
            }
        }
    }
}

/**
 * Editorial photography with consistent aspect ratio, quiet gray skeleton while loading,
 * minimal credit underneath, and complete collapse if missing or failed (no empty boxes).
 */
@Composable
fun ArticleImage(
    imageUrl: String,
    contentDescription: String,
    credit: String = "",
    aspectRatio: Float = 16f / 9f,
    modifier: Modifier = Modifier,
) {
    val safeUrl = remember(imageUrl) {
        imageUrl.trim().takeIf { it.startsWith("https://", ignoreCase = true) }
    }
    var loadFailed by remember(safeUrl) { mutableStateOf(false) }

    if (safeUrl == null || loadFailed) return

    Column(modifier = modifier.fillMaxWidth()) {
        SubcomposeAsyncImage(
            model = safeUrl,
            contentDescription = contentDescription,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(aspectRatio)
                .clip(EditorialCorner),
        ) {
            when (painter.state) {
                is AsyncImagePainter.State.Loading -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                    )
                }
                is AsyncImagePainter.State.Error -> {
                    loadFailed = true
                }
                else -> SubcomposeAsyncImageContent()
            }
        }
        if (credit.isNotBlank() && !loadFailed) {
            Spacer(Modifier.height(5.dp))
            Text(
                text = credit,
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Normal),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Editorial section header with thick hairline accent bar above and thin rule underneath.
 */
@Composable
fun SectionHeading(
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        HorizontalDivider(thickness = 2.dp, color = MaterialTheme.colorScheme.onBackground)
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.primary,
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
 * Quiet, polite editorial error notice with hairline top rule.
 */
@Composable
fun ErrorRetryCard(
    message: String,
    onRetry: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant, EditorialCorner)
            .border(1.dp, MaterialTheme.colorScheme.outline, EditorialCorner)
            .padding(20.dp),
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
