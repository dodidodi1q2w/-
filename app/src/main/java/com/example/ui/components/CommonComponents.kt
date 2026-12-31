package com.example.ui.components

import android.icu.util.HebrewCalendar
import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Precision
import coil.size.Scale
import com.example.R
import com.example.data.NewsArticle
import com.example.data.NewsCategory
import com.example.ui.theme.AiPulseIconCyan
import com.example.ui.theme.AiPulseIconPink
import com.example.ui.theme.AiPulseIconViolet
import com.example.ui.theme.EditorialImageCorner
import com.example.ui.theme.EditorialPanelCorner
import com.example.ui.theme.EditorialPillCorner
import com.example.ui.theme.HeeboFontFamily
import com.example.ui.theme.categoryAccentColor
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
 * Clean minimal white "הכי חדש" row replacing the old red TV breaking banner:
 * - Uniform white surface, thin bottom hairline divider, ZERO red background or live dot.
 * - Shows one latest headline + time; tapping opens the article.
 */
@Composable
fun LatestHeadlineRow(
    article: NewsArticle?,
    onHeadlineClick: (NewsArticle) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (article == null) return
    val timeLabel = article.publishedTimeLabel.ifBlank { article.publishedDateLabel }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable { onHeadlineClick(article) }
                .padding(horizontal = 16.dp, vertical = 10.dp)
                .testTag("latest_headline_row"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "הכי חדש",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = HeeboFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.5.sp,
                ),
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
            )
            Text(
                text = article.title,
                style = MaterialTheme.typography.bodySmall.copy(
                    fontFamily = HeeboFontFamily,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.5.sp,
                ),
                color = MaterialTheme.colorScheme.onBackground,
                // Two lines so an important latest headline is not cut mid-thought.
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (timeLabel.isNotBlank()) {
                Text(
                    text = timeLabel,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = FontWeight.Normal,
                        fontSize = 11.5.sp,
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
        HairlineRule()
    }
}

/**
 * High-performance editorial image using Coil AsyncImage:
 * - Zero Picsum, zero repeating 6 local drawable illustrations.
 * - Loads primary source/registered image; if duplicate (`forceFallback`) or load fails,
 *   seamlessly switches to the article's own unique server-registered `fallbackImageUrl`.
 * - Only if both fail or collide with an already-shown identity (`suppressImage`), shows
 *   a clean neutral white frame with subtle hairline border (never a repeating image).
 */
@Composable
fun ArticleImage(
    imageUrl: String,
    contentDescription: String,
    credit: String = "",
    license: String = "",
    origin: String = "",
    thumbnailUrl: String = "",
    fallbackImageUrl: String = "",
    fallbackThumbnailUrl: String = "",
    fallbackImageCredit: String = "",
    fallbackImageLicense: String = "",
    aspectRatio: Float = 16f / 9f,
    showCredit: Boolean = true,
    forceFallback: Boolean = false,
    suppressImage: Boolean = false,
    maxWidthPx: Int = 960,
    maxHeightPx: Int = 540,
    cacheKey: String = "",
    sourceUrl: String = "",
    /** Drives the placeholder/fallback gradient tint; null keeps the brand gradient. */
    category: NewsCategory? = null,
    darkMode: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val resolved = remember(
        imageUrl,
        credit,
        license,
        origin,
        fallbackImageUrl,
        fallbackImageCredit,
        fallbackImageLicense,
        forceFallback,
    ) {
        resolveArticleImage(
            rawUrl = imageUrl,
            rawCredit = credit,
            rawLicense = license,
            rawOrigin = origin,
            rawFallbackUrl = fallbackImageUrl,
            rawFallbackCredit = fallbackImageCredit,
            rawFallbackLicense = fallbackImageLicense,
            forceFallback = forceFallback,
        )
    }

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        // Decode close to the real on-screen size. The network variant below is
        // also shrunk when the source CDN supports it, so home cards do not
        // download a full-size article/OG image just to show a thumbnail.
        val rawTargetWidthPx = if (constraints.hasBoundedWidth) {
            constraints.maxWidth.coerceIn(240, maxWidthPx)
        } else {
            maxWidthPx
        }
        // Bucket widths so background prefetch (720 home / 1080 reader) and
        // on-screen display share the same CDN variant and Coil cache entry.
        val targetWidthPx = listOf(320, 480, 640, 720, 900, 1080, 1280)
            .firstOrNull { it >= rawTargetWidthPx }
            ?.coerceAtMost(maxWidthPx)
            ?: maxWidthPx
        val targetHeightPx = (targetWidthPx / aspectRatio).toInt().coerceIn(135, maxHeightPx)

        val candidates = remember(
            resolved,
            suppressImage,
            thumbnailUrl,
            fallbackThumbnailUrl,
            targetWidthPx,
            targetHeightPx,
        ) {
            buildList<Triple<String, String, Boolean>> {
                fun addCandidate(
                    raw: String?,
                    creditLabel: String,
                    optimize: Boolean,
                    isFallback: Boolean,
                ) {
                    val clean = raw?.trim().orEmpty()
                    if (clean.isBlank() || !isUsableArticleImageUrl(clean)) return
                    // Server thumbnailUrl is already the exact 720px home variant
                    // prefetched in the background; do not rewrite it to another size.
                    val first = if (optimize) {
                        optimizedImageUrl(clean, targetWidthPx, targetHeightPx)
                    } else {
                        clean
                    }
                    if (none { it.first == first }) add(Triple(first, creditLabel, isFallback))
                    if (first != clean && none { it.first == clean }) {
                        add(Triple(clean, creditLabel, isFallback))
                    }
                }
                if (!suppressImage && !resolved.useFallbackImmediately) {
                    addCandidate(thumbnailUrl, resolved.primaryCreditLabel, optimize = false, isFallback = false)
                    addCandidate(resolved.primaryUrl, resolved.primaryCreditLabel, optimize = true, isFallback = false)
                }
                if (!suppressImage) {
                    addCandidate(fallbackThumbnailUrl, resolved.fallbackCreditLabel, optimize = false, isFallback = true)
                    addCandidate(resolved.fallbackUrl, resolved.fallbackCreditLabel, optimize = true, isFallback = true)
                }
            }
        }

        var candidateIndex by remember(candidates) { mutableStateOf(0) }
        val active = candidates.getOrNull(candidateIndex)
        // Same aspect ratio as the loaded image (the Box below), so the
        // skeleton/placeholder never shifts layout. Tint = category color.
        val placeholderBrush = remember(category, darkMode) {
            if (category != null) {
                val accent = categoryAccentColor(category, darkMode)
                Brush.linearGradient(
                    colors = listOf(
                        accent.copy(alpha = 0.30f),
                        accent.copy(alpha = 0.12f),
                    ),
                )
            } else {
                Brush.linearGradient(
                    colors = listOf(
                        AiPulseIconCyan.copy(alpha = 0.20f),
                        AiPulseIconViolet.copy(alpha = 0.20f),
                        AiPulseIconPink.copy(alpha = 0.18f),
                    ),
                )
            }
        }

        Column(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(aspectRatio)
                    .clip(EditorialImageCorner)
                    .background(placeholderBrush)
                    .then(
                        if (active == null) {
                            Modifier.border(
                                1.dp,
                                MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
                                EditorialImageCorner,
                            )
                        } else {
                            Modifier
                        },
                    )
                    .testTag(if (active == null) "article_image_placeholder" else "article_image"),
                contentAlignment = Alignment.Center,
            ) {
                // Colorful branded placeholder: visible while loading and if every
                // candidate fails — never a blank white rectangle.
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Image(
                        painter = painterResource(R.drawable.img_ai_pulse_logo),
                        contentDescription = null,
                        alpha = 0.55f,
                        modifier = Modifier.size(56.dp),
                    )
                    if (active == null && origin == "illustration") {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "איור AI Pulse" + (category?.let { " · ${it.labelHebrew}" } ?: ""),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (active != null) {
                    val request = remember(active.first, active.third, cacheKey, targetWidthPx, targetHeightPx, context) {
                        ImageRequest.Builder(context)
                            .data(active.first)
                            .apply {
                                if (cacheKey.isNotBlank()) {
                                    val diskKey = if (active.third) "$cacheKey:fallback" else cacheKey
                                    diskCacheKey(diskKey)
                                    memoryCacheKey("$diskKey:${targetWidthPx}x$targetHeightPx")
                                }
                            }
                            .size(targetWidthPx, targetHeightPx)
                            .scale(Scale.FILL)
                            .precision(Precision.INEXACT)
                            .memoryCachePolicy(CachePolicy.ENABLED)
                            .diskCachePolicy(CachePolicy.ENABLED)
                            .networkCachePolicy(CachePolicy.ENABLED)
                            .crossfade(120)
                            .apply {
                                if (sourceUrl.startsWith("https://")) {
                                    setHeader("Referer", sourceUrl)
                                }
                            }
                            .build()
                    }
                    AsyncImage(
                        model = request,
                        contentDescription = contentDescription,
                        // Crop (never stretch), anchored top-center so faces
                        // and logos near the top of the source image survive.
                        contentScale = ContentScale.Crop,
                        alignment = Alignment.TopCenter,
                        onError = {
                            if (candidateIndex < candidates.lastIndex) candidateIndex++
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }

            val activeCredit = active?.second.orEmpty()
            if (showCredit && activeCredit.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = activeCredit,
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
        HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.onBackground)
        Spacer(Modifier.height(9.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onBackground,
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
        color = MaterialTheme.colorScheme.surface,
        shape = EditorialPanelCorner,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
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
