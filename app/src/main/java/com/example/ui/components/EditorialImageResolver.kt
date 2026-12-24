package com.example.ui.components

import com.example.data.ArticleDeduplicator
import com.example.data.NewsArticle

/**
 * Resolution result for an article image slot.
 *
 * STRICT POLICY:
 * - Zero Picsum URLs.
 * - Zero repeating 6 local drawable illustrations.
 * - Primary remote URL is preferred; on duplicate or runtime failure, the article's
 *   own server-registered unique `fallbackImageUrl` is used.
 * - Only if both primary and unique registered fallback fail/are blocked/collide is
 *   the clean white neutral surface shown (never a repeating image).
 */
data class ResolvedArticleImage(
    val primaryUrl: String?,
    val fallbackUrl: String?,
    val primaryCreditLabel: String,
    val fallbackCreditLabel: String,
    val useFallbackImmediately: Boolean,
)

private val BLOCKED_IMAGE_EXTENSIONS_RE = Regex("\\.(?:svg|ico|bmp|tiff?|gif)(?:$|[?#])", RegexOption.IGNORE_CASE)
private val BLOCKED_IMAGE_PATH_RE = Regex(
    "(?:^|[\\/._-])(?:logo|logos|favicon|apple-touch-icon|touch-icon|avatar|avatars|sprite|spacer|blank|transparent|pixel|tracking|tracker|1x1|2x2|placeholder|no[-_]?image|default[-_]?og|og[-_]?default|site[-_]?logo|wordmark)(?:$|[\\/._-])",
    RegexOption.IGNORE_CASE,
)

fun isUsableArticleImageUrl(rawUrl: String): Boolean {
    val clean = rawUrl.trim()
    if (!clean.startsWith("https://", ignoreCase = true)) return false
    if (ArticleDeduplicator.isLegacyGenericImage(clean)) return false
    val lower = clean.lowercase()
    if (lower.contains("picsum.photos") || lower.contains("source.unsplash.com") || lower.contains("via.placeholder.com")) {
        return false
    }
    if (BLOCKED_IMAGE_EXTENSIONS_RE.containsMatchIn(lower)) return false
    val pathPart = lower.substringAfter("://").substringAfter('/', "").substringBefore('?')
    if (pathPart.isNotEmpty() && BLOCKED_IMAGE_PATH_RE.containsMatchIn("/$pathPart")) return false
    return true
}

fun formatImageCreditLabel(
    rawCredit: String,
    rawLicense: String = "",
    origin: String = "",
): String {
    val credit = rawCredit.trim()
    val license = rawLicense.trim()
    return when {
        credit.isNotEmpty() && license.isNotEmpty() -> "$credit · $license"
        credit.isNotEmpty() -> credit
        license.isNotEmpty() -> license
        origin == "fallback" -> "תמונת ארכיון מורשית"
        else -> ""
    }
}

fun resolveArticleImage(
    rawUrl: String,
    rawCredit: String = "",
    rawLicense: String = "",
    rawOrigin: String = "",
    rawFallbackUrl: String = "",
    rawFallbackCredit: String = "",
    rawFallbackLicense: String = "",
    forceFallback: Boolean = false,
): ResolvedArticleImage {
    val validPrimary = rawUrl.trim().takeIf { isUsableArticleImageUrl(it) }
    val validFallback = rawFallbackUrl.trim().takeIf { isUsableArticleImageUrl(it) }

    val primaryKey = validPrimary?.let { ArticleDeduplicator.normalizeImageKey(it) }.orEmpty()
    val fallbackKey = validFallback?.let { ArticleDeduplicator.normalizeImageKey(it) }.orEmpty()
    val distinctFallback = if (validFallback != null && (fallbackKey.isEmpty() || fallbackKey != primaryKey)) {
        validFallback
    } else {
        null
    }

    val primaryCredit = formatImageCreditLabel(rawCredit, rawLicense, rawOrigin)
    val fallbackCredit = formatImageCreditLabel(rawFallbackCredit, rawFallbackLicense, "fallback")

    return when {
        forceFallback -> ResolvedArticleImage(
            primaryUrl = null,
            fallbackUrl = distinctFallback ?: validFallback,
            primaryCreditLabel = "",
            fallbackCreditLabel = fallbackCredit,
            useFallbackImmediately = true,
        )
        validPrimary != null -> ResolvedArticleImage(
            primaryUrl = validPrimary,
            fallbackUrl = distinctFallback,
            primaryCreditLabel = primaryCredit,
            fallbackCreditLabel = fallbackCredit,
            useFallbackImmediately = false,
        )
        validFallback != null -> ResolvedArticleImage(
            primaryUrl = null,
            fallbackUrl = validFallback,
            primaryCreditLabel = "",
            fallbackCreditLabel = fallbackCredit,
            useFallbackImmediately = true,
        )
        else -> ResolvedArticleImage(
            primaryUrl = null,
            fallbackUrl = null,
            primaryCreditLabel = "",
            fallbackCreditLabel = "",
            useFallbackImmediately = false,
        )
    }
}

/**
 * Computes which articles must switch to their unique `fallbackImageUrl` (or clean white
 * if even that collides) so no two visible articles ever share the same image identity.
 */
data class DisplayImageDedupeResult(
    val forceFallbackIds: Set<String> = emptySet(),
    val suppressImageIds: Set<String> = emptySet(),
)

fun computeDisplayImageDedupe(
    articles: List<NewsArticle>,
    reservedIdentities: Set<String> = emptySet(),
): DisplayImageDedupeResult {
    val seen = reservedIdentities.toMutableSet()
    val forceFallbackIds = mutableSetOf<String>()
    val suppressImageIds = mutableSetOf<String>()

    for (article in articles) {
        val primaryId = ArticleDeduplicator.effectiveImageIdentity(article)
        val primaryUsable = isUsableArticleImageUrl(article.imageUrl) && primaryId.isNotEmpty()
        val fallbackId = ArticleDeduplicator.effectiveFallbackIdentity(article)
        val fallbackUsable = isUsableArticleImageUrl(article.fallbackImageUrl) && fallbackId.isNotEmpty()

        if (primaryUsable && seen.add(primaryId)) {
            continue
        }

        // Primary is missing/legacy/duplicate -> try this article's own unique registered fallbackImageUrl
        forceFallbackIds.add(article.id)
        if (fallbackUsable && seen.add(fallbackId)) {
            continue
        }

        // Even fallback is missing or already visible on screen -> suppress to avoid any repeat
        suppressImageIds.add(article.id)
    }
    return DisplayImageDedupeResult(
        forceFallbackIds = forceFallbackIds,
        suppressImageIds = suppressImageIds,
    )
}
