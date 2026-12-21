package com.example.data

import java.util.Calendar
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.min

enum class SearchDateFilter(val labelHebrew: String) {
    ALL("הכול"),
    TODAY("היום"),
    THIS_WEEK("השבוע"),
}

data class SearchFilterState(
    val dateFilter: SearchDateFilter = SearchDateFilter.ALL,
    val sourceFilter: String? = null,
)

/**
 * 100% on-device bilingual Hebrew + English smart search over cached/loaded articles.
 * Zero extra Firestore reads:
 * - Expands Hebrew/English model & company aliases (GPT <-> ג'יפיטי, Gemini <-> ג'מיני, Claude <-> קלוד, etc.).
 * - Handles typos via bounded Levenshtein edit distance.
 * - Searches title, summary, bodyMarkdown, terms, sourceName, and category label.
 * - Ranks by field match weight + importance + freshness.
 */
object SmartNewsSearch {

    private val aliasGroups: List<Set<String>> = listOf(
        setOf("gpt", "chatgpt", "ג'יפיטי", "גיפיטי", "צאט גיפיטי", "צ'אט ג'יפיטי", "אופן אי איי", "openai"),
        setOf("gemini", "ג'מיני", "גמיני", "google ai", "בארד"),
        setOf("claude", "קלוד", "anthropic", "אנתרופיק"),
        setOf("groq", "גרוק"),
        setOf("grok", "גרוק", "xai"),
        setOf("llama", "לאמה", "למה", "meta", "מטא"),
        setOf("deepmind", "דיפמיינד", "דיפ מיינד"),
        setOf("deepseek", "דיפסיק", "דיפ סיק"),
        setOf("mistral", "מיסטרל"),
        setOf("qwen", "קוון", "alibaba"),
        setOf("google", "גוגל"),
        setOf("apple", "אפל", "iphone", "אייפון", "mac", "מק"),
        setOf("microsoft", "מיקרוסופט", "copilot", "קופילוט"),
        setOf("nvidia", "אנבידיה", "אנווידיה", "gpu", "כרטיס מסך"),
        setOf("amazon", "אמזון", "aws"),
        setOf("hugging face", "huggingface", "האגינג פייס"),
        setOf("ai", "בינה מלאכותית", "אינטליגנציה מלאכותית", "מלאכותית"),
        setOf("model", "models", "מודל", "מודלים"),
        setOf("agent", "agents", "סוכן", "סוכנים"),
        setOf("robot", "robotics", "רובוט", "רובוטיקה"),
        setOf("chip", "chips", "semiconductor", "שבב", "שבבים", "מעבד", "מעבדים"),
        setOf("security", "cyber", "cybersecurity", "אבטחה", "סייבר", "פריצה", "חולשה"),
        setOf("code", "coding", "programming", "קוד", "תכנות", "פיתוח", "מפתחים"),
        setOf("space", "nasa", "חלל", "נאסא"),
        setOf("voice", "audio", "speech", "קול", "דיבור"),
        setOf("video", "sora", "veo", "וידאו", "סרטון"),
    )

    private fun normalize(text: String): String = text
        .lowercase()
        .replace('׳', '\'')
        .replace('״', '"')
        .replace(Regex("[\"'`.,!?;:()\\[\\]{}/\\\\\\-–—]+"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()

    private fun expandToken(token: String): Set<String> {
        val norm = normalize(token)
        if (norm.isEmpty()) return emptySet()
        val variants = linkedSetOf(norm)
        for (group in aliasGroups) {
            val matched = group.any { alias ->
                val a = normalize(alias)
                a == norm || (norm.length >= 3 && (a.contains(norm) || norm.contains(a)))
            }
            if (matched) {
                group.forEach { variants.add(normalize(it)) }
            }
        }
        return variants
    }

    private fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        val prev = IntArray(b.length + 1) { it }
        val curr = IntArray(b.length + 1)
        for (i in a.indices) {
            curr[0] = i + 1
            for (j in b.indices) {
                val cost = if (a[i] == b[j]) 0 else 1
                curr[j + 1] = min(
                    min(curr[j] + 1, prev[j + 1] + 1),
                    prev[j] + cost
                )
            }
            System.arraycopy(curr, 0, prev, 0, prev.size)
        }
        return prev[b.length]
    }

    private fun fuzzyTokenMatch(queryVariant: String, fieldWords: List<String>, fullNormalizedField: String): Int {
        if (queryVariant.isEmpty() || fullNormalizedField.isEmpty()) return 0
        if (fullNormalizedField.contains(queryVariant)) return 10
        if (queryVariant.length < 3) return 0

        val maxDist = if (queryVariant.length <= 5) 1 else 2
        for (word in fieldWords) {
            if (word.startsWith(queryVariant) && queryVariant.length >= 3) return 7
            if (abs(word.length - queryVariant.length) <= maxDist && word.length >= 3) {
                val dist = levenshtein(queryVariant, word)
                if (dist <= maxDist) return if (dist == 1) 5 else 3
            }
        }
        return 0
    }

    private val stopWords = setOf(
        "של", "על", "את", "עם", "אל", "מן", "או", "גם", "רק", "לא", "כן", "זה", "זו", "הוא", "היא",
        "הם", "הן", "כי", "כך", "כמו", "בין", "אחרי", "לפני", "מתוך", "לפי", "עבור", "חדש", "חדשה",
        "חדשות", "the", "and", "for", "with", "from", "that", "this", "into", "over", "new",
    )

    internal fun findMatchingAliasGroupIndices(text: String): Set<Int> {
        val norm = normalize(text)
        if (norm.isEmpty()) return emptySet()
        val matched = linkedSetOf<Int>()
        aliasGroups.forEachIndexed { index, group ->
            if (group.any { alias ->
                    val a = normalize(alias)
                    a.length >= 2 && (norm == a || " $norm ".contains(" $a ") || (a.length >= 4 && norm.contains(a)))
                }
            ) {
                matched.add(index)
            }
        }
        return matched
    }

    internal fun extractKeywords(text: String): Set<String> =
        normalize(text)
            .split(" ")
            .asSequence()
            .filter { it.length >= 3 && it !in stopWords }
            .toSet()

    fun applyFiltersAndSearch(
        articles: List<NewsArticle>,
        rawQuery: String,
        filterState: SearchFilterState,
        nowMs: Long = System.currentTimeMillis(),
    ): List<NewsArticle> {
        val israelTz = TimeZone.getTimeZone("Asia/Jerusalem")
        val todayStartMs = Calendar.getInstance(israelTz).apply {
            timeInMillis = nowMs
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val weekStartMs = nowMs - 7L * 24L * 60L * 60L * 1000L

        val base = articles
            .filter { article ->
                val dateOk = when (filterState.dateFilter) {
                    SearchDateFilter.ALL -> true
                    SearchDateFilter.TODAY -> article.publishedAtMs >= todayStartMs
                    SearchDateFilter.THIS_WEEK -> article.publishedAtMs >= weekStartMs
                }
                val srcOk = filterState.sourceFilter.isNullOrBlank() ||
                    article.sourceName.equals(filterState.sourceFilter, ignoreCase = true)
                dateOk && srcOk
            }
            .sortedByDescending { it.publishedAtMs }

        val dedupedBase = ArticleDeduplicator.deduplicate(base)
        val normalizedQuery = normalize(rawQuery)
        if (normalizedQuery.isEmpty()) return dedupedBase

        val tokens = normalizedQuery.split(" ").filter { it.length >= 2 }.ifEmpty { listOf(normalizedQuery) }
        val expandedTokens = tokens.map { expandToken(it) }

        val scored = dedupedBase.mapNotNull { article ->
            val normTitle = normalize(article.title)
            val normSummary = normalize(article.summary)
            val normTerms = normalize(article.terms.joinToString(" ") { "${it.term} ${it.simple}" })
            val normSource = normalize("${article.sourceName} ${article.categoryEnum.labelHebrew}")
            val normBody = normalize(article.bodyMarkdown.take(1500))

            val titleWords = normTitle.split(" ").filter { it.isNotBlank() }
            val summaryWords = normSummary.split(" ").filter { it.isNotBlank() }
            val termWords = normTerms.split(" ").filter { it.isNotBlank() }
            val sourceWords = normSource.split(" ").filter { it.isNotBlank() }
            val bodyWords = normBody.split(" ").filter { it.isNotBlank() }

            var totalScore = 0
            var matchedTokens = 0

            for (variants in expandedTokens) {
                var bestTokenScore = 0
                for (v in variants) {
                    val s =
                        fuzzyTokenMatch(v, titleWords, normTitle) * 6 +
                        fuzzyTokenMatch(v, summaryWords, normSummary) * 4 +
                        fuzzyTokenMatch(v, termWords, normTerms) * 3 +
                        fuzzyTokenMatch(v, sourceWords, normSource) * 3 +
                        fuzzyTokenMatch(v, bodyWords, normBody) * 1
                    if (s > bestTokenScore) bestTokenScore = s
                }
                if (bestTokenScore > 0) {
                    matchedTokens++
                    totalScore += bestTokenScore
                }
            }

            // Require at least 1 token match (or majority if multi-word)
            val minRequired = if (tokens.size <= 1) 1 else (tokens.size + 1) / 2
            if (matchedTokens < minRequired || totalScore <= 0) {
                null
            } else {
                val ageDays = ((nowMs - article.publishedAtMs).coerceAtLeast(0L) / (24L * 60L * 60L * 1000L)).toInt()
                val freshnessBonus = (14 - ageDays).coerceAtLeast(0)
                val importanceBonus = article.importance
                val rank = matchedTokens * 1000 + totalScore * 10 + importanceBonus * 2 + freshnessBonus
                article to rank
            }
        }

        return ArticleDeduplicator.deduplicate(
            scored
                .sortedWith(compareByDescending<Pair<NewsArticle, Int>> { it.second }.thenByDescending { it.first.publishedAtMs })
                .map { it.first }
        )
    }

    fun generateSuggestions(articles: List<NewsArticle>, rawQuery: String): List<String> {
        val q = normalize(rawQuery)
        if (q.length < 2) {
            return listOf("GPT", "Gemini", "Claude", "אנבידיה", "סוכני AI", "אבטחה")
        }
        val pool = linkedSetOf<String>()
        // Suggest canonical terms, sources, aliases, and short article phrases
        aliasGroups.forEach { group ->
            if (group.any { normalize(it).contains(q) }) {
                group.take(2).forEach { pool.add(it) }
            }
        }
        articles.forEach { a ->
            if (normalize(a.sourceName).contains(q)) pool.add(a.sourceName)
            a.terms.forEach { t ->
                if (normalize(t.term).contains(q)) pool.add(t.term)
            }
            if (normalize(a.title).contains(q) && pool.size < 8) {
                pool.add(a.title.take(48))
            }
        }
        return pool.take(6).toList()
    }
}

/**
 * Finds related articles strictly from already-loaded/cached articles (zero extra Firestore reads).
 * Ranks by shared entities/models/companies, shared glossary terms, same category, keywords, and recency.
 */
object RelatedArticlesFinder {
    fun findRelated(
        current: NewsArticle,
        candidates: List<NewsArticle>,
        maxCount: Int = 3,
        nowMs: Long = System.currentTimeMillis(),
    ): List<NewsArticle> {
        if (candidates.isEmpty() || maxCount <= 0) return emptyList()

        val currentTitleNorm = current.title.trim().lowercase()
        val currentUrlNorm = current.sourceUrl.trim().lowercase()
        val currentAliases = SmartNewsSearch.findMatchingAliasGroupIndices(
            "${current.title} ${current.summary} ${current.terms.joinToString(" ") { it.term }}"
        )
        val currentTerms = current.terms
            .map { it.term.trim().lowercase() }
            .filter { it.length >= 2 }
            .toSet()
        val currentKeywords = SmartNewsSearch.extractKeywords("${current.title} ${current.summary}")

        val seenTitles = hashSetOf(currentTitleNorm)
        val seenUrls = hashSetOf<String>().apply {
            if (currentUrlNorm.isNotEmpty()) add(currentUrlNorm)
        }

        val currentFp = ArticleDeduplicator.fingerprint(current)
        val scored = candidates.mapNotNull { candidate ->
            if (candidate.id.isBlank() || candidate.id == current.id || candidate.title.isBlank()) {
                return@mapNotNull null
            }
            if (ArticleDeduplicator.areSameStory(currentFp, ArticleDeduplicator.fingerprint(candidate))) {
                return@mapNotNull null
            }
            val titleNorm = candidate.title.trim().lowercase()
            val urlNorm = candidate.sourceUrl.trim().lowercase()
            if (titleNorm in seenTitles || (urlNorm.isNotEmpty() && urlNorm in seenUrls)) {
                return@mapNotNull null
            }

            val candAliases = SmartNewsSearch.findMatchingAliasGroupIndices(
                "${candidate.title} ${candidate.summary} ${candidate.terms.joinToString(" ") { it.term }}"
            )
            val candTerms = candidate.terms
                .map { it.term.trim().lowercase() }
                .filter { it.length >= 2 }
                .toSet()
            val candKeywords = SmartNewsSearch.extractKeywords("${candidate.title} ${candidate.summary}")

            val aliasOverlap = currentAliases.intersect(candAliases).size
            val termOverlap = currentTerms.intersect(candTerms).size
            val keywordOverlap = currentKeywords.intersect(candKeywords).size
            val sameCategory = candidate.categoryEnum == current.categoryEnum
            val sameSource = current.sourceName.isNotBlank() &&
                candidate.sourceName.equals(current.sourceName, ignoreCase = true)

            val hasTopicalConnection =
                aliasOverlap > 0 || termOverlap > 0 || sameCategory || keywordOverlap >= 2
            if (!hasTopicalConnection) return@mapNotNull null

            var score = 0
            score += (aliasOverlap * 35).coerceAtMost(70)
            score += (termOverlap * 25).coerceAtMost(50)
            if (sameCategory) score += 20
            score += (keywordOverlap * 8).coerceAtMost(24)
            if (sameSource) score += 5

            val ageDays = ((nowMs - candidate.publishedAtMs).coerceAtLeast(0L) / (24L * 60L * 60L * 1000L)).toInt()
            val freshnessBonus = (14 - ageDays).coerceIn(0, 14)
            score += freshnessBonus

            if (score < 20) return@mapNotNull null
            candidate to score
        }

        val picked = mutableListOf<Pair<NewsArticle, ArticleDeduplicator.Fingerprint>>()
        for ((article, _) in scored.sortedWith(
            compareByDescending<Pair<NewsArticle, Int>> { it.second }
                .thenByDescending { it.first.publishedAtMs }
        )) {
            val candFp = ArticleDeduplicator.fingerprint(article)
            if (picked.any { (_, existingFp) -> ArticleDeduplicator.areSameStory(candFp, existingFp) }) continue
            picked.add(article to candFp)
            if (picked.size >= maxCount) break
        }
        return picked.map { it.first }
    }
}

