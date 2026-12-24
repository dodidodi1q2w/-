package com.example.data

import java.net.URI
import java.net.URLDecoder
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Client-side last-line deduplication guard across feed, local cache, breaking ticker,
 * daily briefing, search results, and related articles.
 * Mirrors server/dedup-utils.mjs rules: canonicalized decoded URLs, AMP/mobile stripping,
 * non-fallback image matching, bilingual story fingerprinting, and title/summary similarity.
 */
object ArticleDeduplicator {
    private const val SAME_STORY_WINDOW_MS = 48L * 60L * 60L * 1000L

    private val legacyGenericImageSignatures = setOf(
        "1677442136019-21780ecad995",
        "1620712943543-bcc4688e7485",
        "1551288049-bebda4e38f71",
        "1518770660439-4636190af475",
        "1563986768609-322da13575f3",
        "1446776811953-b23d57bd21aa",
        "1618005182384-a83a8bd57fbe",
        "1634017839464-5c339ebe3cb4",
        "1633493106115-f53856ebfe96",
        "1555066931-4365d14bab8c",
        "1526374965328-7f61d4dc18c5",
        "1542831371-29b0f74f9713",
        "1591488320449-011701bb6704",
        "1550751827-4bd374c3f58b",
        "1525547719571-a2d4ac8945e2",
        "1614064641938-3bbee52942c7",
        "1451187580459-43490279c0fa",
        "1462331940025-496dfbfc7564",
        "1506703719100-a0f3a48c0f86",
    )

    private val trackingParams = setOf(
        "ref", "ref_src", "fbclid", "gclid", "mc_cid", "mc_eid", "igshid",
        "si", "ved", "usg", "oc", "guccounter", "guce_referrer", "guce_referrer_sig",
        "srsltid", "ncid", "cmpid", "taid", "mkt_tok", "yclid", "spm", "s",
        "output", "outputtype", "amp", "hl", "gl", "ceid", "_hsenc", "_hsmi",
    )

    private val imageStripParams = setOf(
        "w", "width", "h", "height", "q", "quality", "auto", "fit",
        "crop", "dpr", "format", "fm", "s", "resize", "size", "imwidth",
        "imdensity", "output", "ssl", "strip", "lossy", "sharp", "blur",
        "bg", "pad", "trim", "fp-x", "fp-y", "rect", "ar", "cs", "ch",
        "cb", "v", "ver", "version", "t", "ts", "cache", "cachebust", "_",
    ) + trackingParams

    private val proxyUrlParams = listOf("url", "u", "image", "img", "src", "target", "media", "redirect", "dest")
    private val photonHostRegex = Regex("^i[0-3]\\.wp\\.com$", RegexOption.IGNORE_CASE)
    private val transformSegmentRegex = Regex("^(?:[a-z]{1,3}_[^,/]+)(?:,[a-z]{1,3}_[^,/]+)*$", RegexOption.IGNORE_CASE)
    private val transformMarkerRegex = Regex("(?:^|,)(?:w|h|q|f|c|g|dpr|ar|fl|e|b|bo|r|t)_", RegexOption.IGNORE_CASE)
    private val wpSizeSuffixRegex = Regex("-(?:\\d{2,4}x\\d{2,4}|scaled)(?=\\.(?:jpe?g|png|webp|avif)$)", RegexOption.IGNORE_CASE)
    private val wordSizeSuffixRegex = Regex("_(?:thumb|thumbnail|small|medium|large|orig|original|scaled|preview)(?=\\.(?:jpe?g|png|webp|avif)$)", RegexOption.IGNORE_CASE)
    private val retinaSuffixRegex = Regex("@[234]x(?=\\.(?:jpe?g|png|webp|avif)$)", RegexOption.IGNORE_CASE)
    private val ratioSegmentRegex = Regex("^(?:16:9|4:3|3:2|1:1|master|pass)$", RegexOption.IGNORE_CASE)

    private val entityCanonGroups: List<Pair<String, List<String>>> = listOf(
        "ent_openai" to listOf("openai", "chatgpt", "gpt", "אופן אי איי", "ג'יפיטי", "גיפיטי", "צאט גיפיטי", "צ'אט גיפיטי", "sora", "סורה"),
        "ent_anthropic" to listOf("anthropic", "claude", "אנתרופיק", "קלוד"),
        "ent_google" to listOf("google", "gemini", "deepmind", "gemma", "veo", "גוגל", "ג'מיני", "גמיני", "דיפמיינד", "דיפ מיינד"),
        "ent_meta" to listOf("meta", "llama", "מטא", "לאמה"),
        "ent_nvidia" to listOf("nvidia", "blackwell", "rubin", "cuda", "אנבידיה", "אנווידיה"),
        "ent_microsoft" to listOf("microsoft", "copilot", "azure", "מיקרוסופט", "קופילוט", "אז'ור"),
        "ent_apple" to listOf("apple", "siri", "iphone", "ios", "macbook", "אפל", "סירי", "אייפון"),
        "ent_deepseek" to listOf("deepseek", "דיפסיק", "דיפ סיק"),
        "ent_mistral" to listOf("mistral", "מיסטרל"),
        "ent_xai" to listOf("xai", "grok", "גרוק"),
        "ent_qwen" to listOf("qwen", "alibaba", "קוון", "עליבאבא"),
        "ent_huggingface" to listOf("huggingface", "hugging face", "האגינג פייס"),
        "ent_amazon" to listOf("amazon", "aws", "אמזון"),
        "ent_tesla_spacex" to listOf("tesla", "spacex", "טסלה", "ספייס אקס"),
        "ent_nasa" to listOf("nasa", "נאסא", "טלסקופ"),
        "ent_perplexity" to listOf("perplexity", "פרפלקסיטי"),
        "ent_cursor" to listOf("cursor", "קרסור"),
    )

    private val topicCanonGroups: List<Pair<String, List<String>>> = listOf(
        "top_launch" to listOf("launch", "launches", "launched", "release", "releases", "released", "unveil", "unveils", "introduces", "announces", "announce", "משיקה", "השיקה", "השקה", "חשפה", "מציגה", "הכריזה", "משוחרר", "זמין"),
        "top_opensource" to listOf("open source", "opensource", "open-source", "open weights", "קוד פתוח", "משקלים פתוחים"),
        "top_security" to listOf("breach", "hack", "hacked", "vulnerability", "exploit", "ransomware", "zero-day", "malware", "פגיעות", "חולשה", "פריצה", "סייבר", "התקפה", "מתקפה", "כופרה"),
        "top_funding" to listOf("funding", "raises", "raised", "valuation", "billion", "invest", "investment", "גיוס", "מיליארד", "השקעה", "שווי"),
        "top_acquire" to listOf("acquire", "acquires", "acquired", "acquisition", "merger", "רוכשת", "רכישה", "מיזוג"),
        "top_benchmark" to listOf("benchmark", "benchmarks", "outperforms", "leaderboard", "בנצ׳מרק", "מבחן", "ביצועים"),
        "top_agent" to listOf("agent", "agents", "agentic", "סוכן", "סוכנים", "סוכני"),
        "top_chip" to listOf("chip", "chips", "gpu", "gpus", "tpu", "semiconductor", "processor", "שבב", "שבבים", "מעבד", "מעבדים"),
        "top_robot" to listOf("robot", "robots", "robotics", "humanoid", "רובוט", "רובוטים", "רובוטיקה"),
        "top_voice" to listOf("voice", "audio", "speech", "whisper", "קול", "שמע", "דיבור"),
        "top_video" to listOf("video", "sora", "veo", "וידאו", "סרטון"),
        "top_code" to listOf("coding", "code", "developer", "developers", "ide", "cli", "sdk", "תכנות", "קוד", "מפתחים"),
        "top_regulation" to listOf("lawsuit", "sues", "ban", "banned", "antitrust", "regulation", "copyright", "תביעה", "איסור", "חוק", "רגולציה", "זכויות יוצרים"),
    )

    private val stopWords = setOf(
        "the", "and", "for", "with", "from", "that", "this", "into", "over", "after", "about", "using",
        "their", "your", "have", "will", "just", "more", "than", "what", "when", "where", "how", "why",
        "news", "blog", "report", "says", "said", "could", "would", "make", "makes", "new", "now", "here",
        "article", "post", "tech", "technology", "artificial", "intelligence",
        "של", "על", "את", "עם", "אל", "מן", "או", "גם", "רק", "לא", "כן", "זה", "זו", "הוא", "היא",
        "הם", "הן", "כי", "כך", "כמו", "בין", "אחרי", "לפני", "מתוך", "לפי", "עבור", "חדש", "חדשה",
        "חדשות", "מודל", "בינה", "מלאכותית", "טכנולוגיה", "מערכת", "קוראים", "היום", "כעת", "עוד",
        "מאמר", "דיווח", "חברת", "החברה", "משתמשים", "למשתמשים", "אפשר", "יכול", "באמצעות",
    )

    private val specificModelRegex = Regex(
        "\\b(?:gpt\\d+[a-z0-9]*|claude\\d+[a-z0-9]*|gemini\\d+[a-z0-9]*|llama\\d+[a-z0-9]*|grok\\d+[a-z0-9]*|o[134](?:mini|pro)?|r1|v3|b\\d{3}|h\\d{3}|ios\\d+|iphone\\d+)\\b"
    )
    private val embeddedHttpsRegex = Regex("https?://[A-Za-z0-9\\-._~:/?#\\[\\]@!$&'()*+,;=%]{8,}")

    private fun decodeBase64UrlRaw(token: String): ByteArray {
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
        val clean = token.replace('-', '+').replace('_', '/').filter { it != '=' }
        val out = ArrayList<Byte>(clean.length * 3 / 4)
        var buffer = 0
        var bitsLeft = 0
        for (ch in clean) {
            val idx = alphabet.indexOf(ch)
            if (idx < 0) continue
            buffer = (buffer shl 6) or idx
            bitsLeft += 6
            if (bitsLeft >= 8) {
                bitsLeft -= 8
                out.add(((buffer shr bitsLeft) and 0xFF).toByte())
            }
        }
        return out.toByteArray()
    }

    fun decodeGoogleNewsUrlFast(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return ""
        return try {
            val uri = URI(trimmed)
            val host = (uri.host ?: "").lowercase()
            if (!host.endsWith("news.google.com")) return trimmed

            val query = uri.rawQuery.orEmpty()
            query.split('&').forEach { pair ->
                val parts = pair.split('=', limit = 2)
                val key = parts.getOrNull(0)?.lowercase().orEmpty()
                if (key == "url" || key == "q") {
                    val decoded = URLDecoder.decode(parts.getOrNull(1).orEmpty(), "UTF-8")
                    if (decoded.startsWith("https://", ignoreCase = true)) return decoded
                }
            }

            val segments = (uri.path ?: "").split('/').filter { it.isNotBlank() }
            val artIdx = segments.indexOf("articles")
            val token = if (artIdx >= 0 && artIdx + 1 < segments.size) {
                segments[artIdx + 1]
            } else {
                segments.lastOrNull().orEmpty()
            }
            if (token.length < 16) return trimmed

            val decodedBytes = decodeBase64UrlRaw(token)
            val latin = decodedBytes.toString(Charsets.ISO_8859_1)
            val match = embeddedHttpsRegex.find(latin)?.value ?: return trimmed
            val clean = match.takeWhile { it.code in 0x20..0x7E }
            if (clean.startsWith("http://", ignoreCase = true)) {
                "https://${clean.removePrefix("http://").removePrefix("HTTP://")}"
            } else if (clean.startsWith("https://", ignoreCase = true) && !clean.contains("news.google.com")) {
                clean
            } else {
                trimmed
            }
        } catch (_: Exception) {
            trimmed
        }
    }

    fun normalizeUrlKey(rawUrl: String): String {
        if (rawUrl.isBlank()) return ""
        return try {
            val decoded = decodeGoogleNewsUrlFast(rawUrl)
            val uri = URI(decoded)
            if (!"https".equals(uri.scheme, ignoreCase = true)) return ""
            var host = (uri.host ?: "").lowercase().removePrefix("www.")
            if ((host.startsWith("m.") || host.startsWith("mobile.") || host.startsWith("amp.")) &&
                host.count { it == '.' } >= 2
            ) {
                host = host.removePrefix("m.").removePrefix("mobile.").removePrefix("amp.")
            }
            if (host.isBlank()) return ""

            var path = (uri.rawPath ?: "/")
                .replace(Regex("/amp/?$", RegexOption.IGNORE_CASE), "")
                .replace(Regex("\\.amp$", RegexOption.IGNORE_CASE), "")
            if (path.isBlank()) path = "/"
            path = path.trimEnd('/').ifEmpty { "/" }

            val queryPairs = (uri.rawQuery ?: "")
                .split('&')
                .mapNotNull { part ->
                    if (part.isBlank()) return@mapNotNull null
                    val eq = part.indexOf('=')
                    val key = if (eq >= 0) part.substring(0, eq) else part
                    val kLow = key.lowercase()
                    if (kLow.startsWith("utm_") || kLow.startsWith("fb_") || kLow.startsWith("guce_") || kLow in trackingParams) {
                        null
                    } else {
                        part
                    }
                }
                .sorted()

            val portPart = if (uri.port > 0 && uri.port != 443) ":${uri.port}" else ""
            val queryStr = if (queryPairs.isNotEmpty()) "?${queryPairs.joinToString("&")}" else ""
            val basePath = if (path == "/" && queryStr.isEmpty()) "" else path
            "https://$host$portPart$basePath$queryStr"
        } catch (_: Exception) {
            ""
        }
    }

    fun isLegacyGenericImage(rawImageUrl: String): Boolean {
        val s = rawImageUrl.trim().lowercase()
        if (s.isEmpty()) return false
        if (s.contains("picsum.photos") || s.contains("source.unsplash.com") || s.contains("via.placeholder.com")) {
            return true
        }
        return legacyGenericImageSignatures.any { s.contains(it) }
    }

    fun unwrapProxyImageUrl(rawImageUrl: String): String {
        var current = rawImageUrl.trim()
        if (current.isEmpty()) return ""
        if (current.startsWith("http://", ignoreCase = true)) {
            current = "https://${current.substring(7)}"
        }
        repeat(3) {
            val uri = try {
                URI(current)
            } catch (_: Exception) {
                return current
            }
            val host = (uri.host ?: "").lowercase()
            var next = ""

            if (photonHostRegex.matches(host)) {
                val inner = (uri.rawPath ?: "").trimStart('/')
                if (inner.contains('/')) next = "https://$inner"
            }
            if (next.isEmpty() && (uri.rawPath ?: "").contains("/cdn-cgi/image/")) {
                val match = Regex("/cdn-cgi/image/[^/]+/(https?://.+)$", RegexOption.IGNORE_CASE).find(uri.rawPath ?: "")
                val extracted = match?.groupValues?.getOrNull(1)?.let {
                    try { URLDecoder.decode(it, "UTF-8") } catch (_: Exception) { it }
                }.orEmpty()
                if (extracted.startsWith("http", ignoreCase = true)) {
                    next = if (extracted.startsWith("http://", ignoreCase = true)) "https://${extracted.substring(7)}" else extracted
                }
            }
            if (next.isEmpty()) {
                val path = uri.rawPath.orEmpty()
                val isProxyPath = path.contains("/_next/image") || path.contains("/image-proxy") ||
                    path.contains("/img-proxy") || path.contains("/proxy") || path.contains("/resize") ||
                    host.contains("wsrv.nl") || host.contains("weserv.nl")
                val query = uri.rawQuery.orEmpty()
                if (query.isNotEmpty()) {
                    for (pair in query.split('&')) {
                        val eq = pair.indexOf('=')
                        if (eq <= 0) continue
                        val k = pair.substring(0, eq).lowercase()
                        if (k !in proxyUrlParams) continue
                        val decoded = try { URLDecoder.decode(pair.substring(eq + 1), "UTF-8") } catch (_: Exception) { "" }
                        if (decoded.isBlank()) continue
                        if (!isProxyPath && !decoded.startsWith("http", ignoreCase = true)) continue
                        val cand = when {
                            decoded.startsWith("https://", ignoreCase = true) -> decoded
                            decoded.startsWith("http://", ignoreCase = true) -> "https://${decoded.substring(7)}"
                            host.contains("wsrv.nl") || host.contains("weserv.nl") -> "https://$decoded"
                            else -> ""
                        }
                        if (cand.isNotEmpty() && cand != current) {
                            next = cand
                            break
                        }
                    }
                }
            }
            if (next.isEmpty() || next == current) return current
            current = next
        }
        return current
    }

    fun normalizeImageKey(rawImageUrl: String): String {
        if (rawImageUrl.isBlank()) return ""
        val unwrapped = unwrapProxyImageUrl(rawImageUrl)
        return try {
            val uri = URI(unwrapped)
            if (!"https".equals(uri.scheme, ignoreCase = true)) return ""
            val host = (uri.host ?: "").lowercase().removePrefix("www.")
            if (host.isBlank()) return ""
            val segments = (uri.path ?: "").split('/').filterIndexed { idx, seg ->
                if (seg.isEmpty()) return@filterIndexed idx == 0
                val isTransform = transformSegmentRegex.matches(seg) && transformMarkerRegex.containsMatchIn(seg)
                val isCloudinaryVersion = host.contains("cloudinary.com") && Regex("^v\\d{6,}$").matches(seg)
                val isRatio = ratioSegmentRegex.matches(seg) && (host.contains("wired.com") || host.contains("condenast"))
                !isTransform && !isCloudinaryVersion && !isRatio
            }
            val cleanedPath = segments.joinToString("/")
                .replace(Regex("/unsafe/(?:fit-in/)?\\d*x\\d*/(?:filters:[^/]+/)?", RegexOption.IGNORE_CASE), "/")
                .replace(Regex("/fit-in/\\d+x\\d+/", RegexOption.IGNORE_CASE), "/")
                .replace(retinaSuffixRegex, "")
                .replace(wpSizeSuffixRegex, "")
                .replace(wordSizeSuffixRegex, "")
                .replace(Regex("/{2,}"), "/")
                .trimEnd('/')
            val queryPairs = (uri.rawQuery ?: "")
                .split('&')
                .mapNotNull { part ->
                    if (part.isBlank()) return@mapNotNull null
                    val eq = part.indexOf('=')
                    val key = if (eq >= 0) part.substring(0, eq) else part
                    val kLow = key.lowercase()
                    if (kLow in imageStripParams || kLow.startsWith("utm_") || kLow.startsWith("fb_") || kLow.startsWith("guce_") || kLow.startsWith("ga_")) {
                        null
                    } else {
                        part
                    }
                }
                .sorted()
            val queryStr = if (queryPairs.isNotEmpty()) "?${queryPairs.joinToString("&")}" else ""
            "$host$cleanedPath$queryStr"
        } catch (_: Exception) {
            ""
        }
    }

    fun effectiveImageIdentity(article: NewsArticle): String =
        article.imageIdentity.trim().ifEmpty { normalizeImageKey(article.imageUrl) }

    fun effectiveFallbackIdentity(article: NewsArticle): String =
        article.fallbackImageIdentity.trim().ifEmpty { normalizeImageKey(article.fallbackImageUrl) }

    fun normalizeText(text: String): String = text
        .lowercase()
        .replace('׳', '\'')
        .replace('״', '"')
        .replace("'", "")
        .replace("\"", "")
        .replace(Regex("gpt[\\s-]+(\\d)")) { "gpt${it.groupValues[1]}" }
        .replace(Regex("claude[\\s-]+(\\d)")) { "claude${it.groupValues[1]}" }
        .replace(Regex("gemini[\\s-]+(\\d)")) { "gemini${it.groupValues[1]}" }
        .replace(Regex("llama[\\s-]+(\\d)")) { "llama${it.groupValues[1]}" }
        .replace(Regex("grok[\\s-]+(\\d)")) { "grok${it.groupValues[1]}" }
        .replace(Regex("[^\\p{L}\\p{N} ]+"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()

    private fun tokenizeKeywords(text: String): Set<String> =
        normalizeText(text)
            .split(' ')
            .asSequence()
            .filter { it.length >= 2 && it !in stopWords }
            .toSet()

    private data class OverlapStats(
        val jaccard: Double,
        val containment: Double,
        val inter: Int,
    )

    private fun overlap(a: Set<String>, b: Set<String>): OverlapStats {
        if (a.isEmpty() || b.isEmpty()) return OverlapStats(0.0, 0.0, 0)
        var inter = 0
        for (item in a) {
            if (item in b) inter++
        }
        val minSize = min(a.size, b.size)
        return OverlapStats(
            jaccard = inter.toDouble() / (a.size + b.size - inter).toDouble(),
            containment = inter.toDouble() / minSize.toDouble(),
            inter = inter,
        )
    }

    private fun levenshteinRatio(aNorm: String, bNorm: String): Double {
        if (aNorm.isEmpty() || bNorm.isEmpty()) return 0.0
        if (aNorm == bNorm) return 1.0
        val maxLen = max(aNorm.length, bNorm.length)
        if (maxLen < 10) return 0.0
        if (abs(aNorm.length - bNorm.length).toDouble() / maxLen.toDouble() > 0.30) return 0.0

        // Cap evaluation string lengths to first 80 characters to prevent quadratic CPU blowup
        val aSub = if (aNorm.length > 80) aNorm.substring(0, 80) else aNorm
        val bSub = if (bNorm.length > 80) bNorm.substring(0, 80) else bNorm
        val subMaxLen = max(aSub.length, bSub.length)

        var prev = IntArray(bSub.length + 1) { it }
        var curr = IntArray(bSub.length + 1)
        for (i in 1..aSub.length) {
            curr[0] = i
            for (j in 1..bSub.length) {
                val cost = if (aSub[i - 1] == bSub[j - 1]) 0 else 1
                curr[j] = min(min(curr[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost)
            }
            val tmp = prev
            prev = curr
            curr = tmp
        }
        return 1.0 - prev[bSub.length].toDouble() / subMaxLen.toDouble()
    }

    private fun matchGroups(normHay: String, groups: List<Pair<String, List<String>>>): Set<String> {
        val out = linkedSetOf<String>()
        for ((key, terms) in groups) {
            val matched = terms.any { rawTerm ->
                val nt = normalizeText(rawTerm)
                nt.isNotEmpty() && (
                    normHay == nt ||
                        " $normHay ".contains(" $nt ") ||
                        (nt.length >= 5 && normHay.contains(nt))
                    )
            }
            if (matched) out.add(key)
        }
        return out
    }

    private fun extractVersions(normHay: String, entities: Set<String>): Set<String> {
        val anchors = linkedSetOf<String>()
        specificModelRegex.findAll(normHay).forEach { anchors.add(it.value) }
        if (entities.isNotEmpty()) {
            val nums = Regex("\\b\\d+(?:\\.\\d+)?\\b").findAll(normHay).map { it.value }.filter { it.length <= 4 }.toList()
            for (ent in entities) {
                for (num in nums) anchors.add("${ent}_$num")
            }
        }
        return anchors
    }

    data class Fingerprint(
        val id: String,
        val urlKey: String,
        val imageKey: String,
        val isLegacyImage: Boolean,
        val normTitle: String,
        val normSourceTitle: String,
        val titleTokens: Set<String>,
        val sourceTitleTokens: Set<String>,
        val kwTokens: Set<String>,
        val allTokens: Set<String>,
        val entities: Set<String>,
        val topics: Set<String>,
        val versions: Set<String>,
        val storyKey: String,
        val publishedAtMs: Long,
    )

    fun fingerprint(article: NewsArticle): Fingerprint {
        val combinedTitle = "${article.title} ${article.sourceTitle}".trim()
        val normAll = normalizeText("$combinedTitle ${article.summary}")
        val entities = matchGroups(normAll, entityCanonGroups)
        val topics = matchGroups(normAll, topicCanonGroups)
        val versions = extractVersions(normAll, entities)

        val kwTokens = tokenizeKeywords(combinedTitle) + entities + topics + versions
        val allTokens = tokenizeKeywords("$combinedTitle ${article.summary}") + entities + topics + versions

        val computedStoryKey = if (article.storyKey.isNotBlank()) {
            article.storyKey.trim()
        } else {
            val anchorParts = (entities.sorted().take(2) + versions.sorted().take(2) + topics.sorted().take(2))
            if (anchorParts.size >= 2) {
                anchorParts.joinToString("|")
            } else {
                (anchorParts + tokenizeKeywords(combinedTitle).filter { it.length >= 4 }.take(4))
                    .distinct()
                    .take(4)
                    .joinToString("|")
            }
        }

        return Fingerprint(
            id = article.id.trim(),
            urlKey = normalizeUrlKey(article.sourceUrl),
            imageKey = normalizeImageKey(article.imageUrl),
            isLegacyImage = isLegacyGenericImage(article.imageUrl),
            normTitle = normalizeText(article.title),
            normSourceTitle = normalizeText(article.sourceTitle),
            titleTokens = tokenizeKeywords(article.title),
            sourceTitleTokens = tokenizeKeywords(article.sourceTitle),
            kwTokens = kwTokens,
            allTokens = allTokens,
            entities = entities,
            topics = topics,
            versions = versions,
            storyKey = computedStoryKey,
            publishedAtMs = article.publishedAtMs,
        )
    }

    fun areSameStory(a: NewsArticle, b: NewsArticle): Boolean =
        areSameStory(fingerprint(a), fingerprint(b))

    fun areSameStory(a: Fingerprint, b: Fingerprint): Boolean {
        if (a.id.isNotEmpty() && b.id.isNotEmpty() && a.id == b.id) return true
        if (a.urlKey.isNotEmpty() && b.urlKey.isNotEmpty() && a.urlKey == b.urlKey) return true
        if (!a.isLegacyImage && !b.isLegacyImage && a.imageKey.isNotEmpty() && b.imageKey.isNotEmpty() && a.imageKey == b.imageKey) return true
        if (a.normTitle.isNotEmpty() && b.normTitle.isNotEmpty() && a.normTitle == b.normTitle) return true
        if (a.normSourceTitle.isNotEmpty() && b.normSourceTitle.isNotEmpty() && a.normSourceTitle == b.normSourceTitle) return true

        // Time window short-circuit: stories outside 48 hours are distinct unless identical keys above
        val bothTimed = a.publishedAtMs > 0L && b.publishedAtMs > 0L
        if (bothTimed && abs(a.publishedAtMs - b.publishedAtMs) > SAME_STORY_WINDOW_MS) {
            return false
        }

        // Fast token overlap checks BEFORE running Levenshtein dynamic programming
        val titleOverlap = overlap(a.titleTokens, b.titleTokens)
        if ((titleOverlap.inter >= 2 && titleOverlap.jaccard >= 0.50) || (titleOverlap.inter >= 3 && titleOverlap.containment >= 0.65)) return true

        val srcOverlap = overlap(a.sourceTitleTokens, b.sourceTitleTokens)
        if ((srcOverlap.inter >= 2 && srcOverlap.jaccard >= 0.50) || (srcOverlap.inter >= 3 && srcOverlap.containment >= 0.65)) return true

        // Only run Levenshtein if there is already at least 1 overlapping word or string is very short
        if (titleOverlap.inter >= 1 || a.normTitle.length <= 30) {
            if (levenshteinRatio(a.normTitle, b.normTitle) >= 0.78) return true
        }
        if (srcOverlap.inter >= 1 || a.normSourceTitle.length <= 30) {
            if (levenshteinRatio(a.normSourceTitle, b.normSourceTitle) >= 0.78) return true
        }

        val kwOverlap = overlap(a.kwTokens, b.kwTokens)
        if ((kwOverlap.inter >= 3 && kwOverlap.jaccard >= 0.55) || (kwOverlap.inter >= 4 && kwOverlap.containment >= 0.70)) return true

        if (a.storyKey.isNotEmpty() && b.storyKey.isNotEmpty() && a.storyKey == b.storyKey) {
            val partsCount = a.storyKey.split('|').count { it.isNotBlank() }
            if (partsCount >= 3 || (a.versions.isNotEmpty() && partsCount >= 2)) {
                return true
            }
        }

        val sharedEntities = a.entities.intersect(b.entities)
        val sharedVersions = a.versions.intersect(b.versions)
        val sharedTopics = a.topics.intersect(b.topics)
        val allOverlap = overlap(a.allTokens, b.allTokens)

        if (sharedEntities.isNotEmpty() && sharedVersions.isNotEmpty() && allOverlap.inter >= 3) return true
        if (sharedEntities.isNotEmpty() && sharedTopics.isNotEmpty() && (allOverlap.containment >= 0.42 || allOverlap.jaccard >= 0.34)) return true
        if (allOverlap.inter >= 5 && allOverlap.containment >= 0.50) return true

        return false
    }

    fun qualityScore(article: NewsArticle): Int {
        val realImg = if (article.hasValidImageUrl && !isLegacyGenericImage(article.imageUrl) && article.imageOrigin != "fallback") 20 else if (article.hasValidImageUrl) 5 else 0
        val vid = if (article.hasValidYouTubeVideo) 10 else 0
        val body = when {
            article.bodyMarkdown.length > 350 -> 12
            article.bodyMarkdown.length > 120 -> 6
            else -> 0
        }
        val summary = if (article.summary.length >= 40) 6 else 0
        val consensus = if (article.hasValidConsensusOpinions) 5 else 0
        val imp = article.importance.coerceIn(1, 10)
        return realImg + vid + body + summary + consensus + imp
    }

    /**
     * Collapses all duplicates while keeping newest-first feed ordering and selecting the
     * highest-quality copy from each story cluster.
     */
    fun deduplicate(articles: List<NewsArticle>): List<NewsArticle> {
        if (articles.size <= 1) return articles
        val sorted = articles.sortedWith(
            compareByDescending<NewsArticle> { it.publishedAtMs }
                .thenByDescending { qualityScore(it) }
        )
        // Precompute fingerprints once to avoid repeated allocations in candidate comparisons
        val sortedWithFps = sorted.map { it to fingerprint(it) }
        val kept = mutableListOf<Pair<NewsArticle, Fingerprint>>()
        for ((candidate, fp) in sortedWithFps) {
            val matchIdx = kept.indexOfFirst { (_, existingFp) -> areSameStory(fp, existingFp) }
            if (matchIdx < 0) {
                kept.add(candidate to fp)
            } else {
                val (existingArticle, _) = kept[matchIdx]
                if (qualityScore(candidate) > qualityScore(existingArticle)) {
                    // Preserve newest cluster timestamp when upgrading to higher-quality duplicate
                    val upgraded = candidate.copy(
                        publishedAtMs = maxOf(candidate.publishedAtMs, existingArticle.publishedAtMs)
                    )
                    kept[matchIdx] = upgraded to fingerprint(upgraded)
                }
            }
        }
        return kept
            .map { it.first }
            .sortedByDescending { it.publishedAtMs }
    }
}
