package com.example.data

/**
 * Shared personalization vocabulary, identical to the website/newsletter
 * schema: newsletter topics, followed companies and followed keywords.
 * Ids are stored in Firestore; Hebrew labels are display-only.
 */

enum class NewsletterTopic(val id: String, val labelHebrew: String) {
    ALL("all", "הכול"),
    MODELS("models", "מודלים"),
    TOOLS("tools", "כלים"),
    RESEARCH("research", "מחקר"),
    AI("ai", "בינה מלאכותית"),
    HARDWARE("hardware", "חומרה"),
    SECURITY("security", "אבטחה"),
    WONDER("wonder", "דברים יפים"),
}

val DEFAULT_NEWSLETTER_TOPICS: List<String> = listOf(NewsletterTopic.ALL.id)
const val DEFAULT_DIGEST_LENGTH = "short"
val DIGEST_LENGTHS: Set<String> = setOf("short", "full")
const val MAX_FOLLOW_KEYWORDS = 10
const val MAX_FOLLOW_KEYWORD_LENGTH = 40

/** Empty or "all" always normalizes to exactly ["all"]. */
fun sanitizeNewsletterTopics(raw: Collection<String>): List<String> {
    val valid = NewsletterTopic.entries.map { it.id }.toSet()
    val cleaned = raw.map { it.trim().lowercase() }
        .filter { it in valid }
        .distinct()
    return if (cleaned.isEmpty() || NewsletterTopic.ALL.id in cleaned) {
        DEFAULT_NEWSLETTER_TOPICS
    } else {
        // Keep the canonical topic order, not tap order.
        NewsletterTopic.entries.map { it.id }.filter { it in cleaned }
    }
}

/** Toggle helper for the multi-select topic chips. */
fun toggleNewsletterTopic(current: Collection<String>, topicId: String): List<String> {
    val selected = sanitizeNewsletterTopics(current).toMutableSet()
    when {
        topicId == NewsletterTopic.ALL.id -> return DEFAULT_NEWSLETTER_TOPICS
        topicId in selected -> selected.remove(topicId)
        else -> {
            selected.remove(NewsletterTopic.ALL.id)
            selected.add(topicId)
        }
    }
    return sanitizeNewsletterTopics(selected)
}

fun sanitizeDigestLength(raw: String?): String =
    raw?.trim()?.lowercase()?.takeIf { it in DIGEST_LENGTHS } ?: DEFAULT_DIGEST_LENGTH

enum class FollowCompany(
    val id: String,
    val label: String,
    val aliases: List<String>,
) {
    OPENAI("openai", "OpenAI", listOf("OpenAI")),
    GOOGLE("google", "Google", listOf("Google", "גוגל", "Gemini", "גמיני", "ג׳מיני")),
    ANTHROPIC("anthropic", "Anthropic", listOf("Anthropic", "Claude", "קלוד")),
    META("meta", "Meta", listOf("Meta", "מטא")),
    MICROSOFT("microsoft", "Microsoft", listOf("Microsoft", "מיקרוסופט", "Copilot")),
    APPLE("apple", "Apple", listOf("Apple", "אפל")),
    XAI("xai", "xAI", listOf("xAI", "Grok", "גרוק")),
    NVIDIA("nvidia", "NVIDIA", listOf("NVIDIA", "אנבידיה")),
}

fun sanitizeFollowCompanies(raw: Collection<String>): List<String> {
    val cleaned = raw.map { it.trim().lowercase() }.toSet()
    return FollowCompany.entries.map { it.id }.filter { it in cleaned }
}

fun sanitizeFollowKeywords(raw: Collection<String>): List<String> {
    val seen = HashSet<String>()
    val out = ArrayList<String>()
    for (item in raw) {
        val clean = item.trim().replace(Regex("\\s+"), " ")
            .take(MAX_FOLLOW_KEYWORD_LENGTH)
        if (clean.length < 2) continue
        if (!seen.add(clean.lowercase())) continue
        out.add(clean)
        if (out.size >= MAX_FOLLOW_KEYWORDS) break
    }
    return out
}

data class FollowPreferences(
    val companies: Set<String> = emptySet(),
    val keywords: List<String> = emptyList(),
) {
    val hasAny: Boolean get() = companies.isNotEmpty() || keywords.isNotEmpty()

    fun sanitized(): FollowPreferences = FollowPreferences(
        companies = sanitizeFollowCompanies(companies).toSet(),
        keywords = sanitizeFollowKeywords(keywords),
    )
}

private fun aliasRegex(alias: String): Regex {
    val escaped = Regex.escape(alias)
    return if (alias.all { it.code < 128 }) {
        // English/Latin names need word boundaries so "Meta" does not match
        // inside another Latin word and "Apple" stays a company mention.
        Regex("(?<![A-Za-z0-9])$escaped(?![A-Za-z0-9])", RegexOption.IGNORE_CASE)
    } else {
        // Hebrew: allow one attached prefix letter (לגוגל, במטא, האפל) but
        // require a non-Hebrew boundary after the name (מטאור is not מטא).
        Regex("(?<![\\u0590-\\u05FF])[ובהלמשכ]?$escaped(?![\\u0590-\\u05FF])")
    }
}

private val companyAliasRegexes: Map<String, List<Regex>> =
    FollowCompany.entries.associate { company ->
        company.id to company.aliases.map { aliasRegex(it) }
    }

private fun keywordMatches(text: String, keyword: String): Boolean {
    val clean = keyword.trim()
    if (clean.length < 2) return false
    return if (clean.all { it.code < 128 }) {
        Regex(
            "(?<![A-Za-z0-9])${Regex.escape(clean)}(?![A-Za-z0-9])",
            RegexOption.IGNORE_CASE,
        ).containsMatchIn(text)
    } else {
        text.contains(clean, ignoreCase = true)
    }
}

/** True when free text (article fields or a push title+body) matches the follow list. */
fun textMatchesFollow(
    text: String,
    companies: Collection<String>,
    keywords: Collection<String>,
): Boolean {
    if (text.isBlank()) return false
    val companyIds = sanitizeFollowCompanies(companies)
    for (id in companyIds) {
        val regexes = companyAliasRegexes[id].orEmpty()
        if (regexes.any { it.containsMatchIn(text) }) return true
    }
    return sanitizeFollowKeywords(keywords).any { keywordMatches(text, it) }
}

fun articleMatchesFollow(article: NewsArticle, follows: FollowPreferences): Boolean {
    if (!follows.hasAny) return false
    val text = buildString {
        append(article.title).append('\n')
        append(article.summary).append('\n')
        append(article.bodyMarkdown).append('\n')
        append(article.sourceName).append('\n')
        append(article.sourceTitle).append('\n')
        article.terms.forEach { term ->
            append(term.term).append(' ').append(term.simple).append('\n')
        }
    }
    return textMatchesFollow(text, follows.companies, follows.keywords)
}
