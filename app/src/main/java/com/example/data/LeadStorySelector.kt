package com.example.data

import kotlin.math.exp

data class LeadSelectionResult(
    val lead: NewsArticle?,
    val rest: List<NewsArticle>,
)

/**
 * Selects the hero/lead story using freshness-first editorial scoring with strong exponential
 * time decay, preventing an older high-importance story from monopolizing the hero slot for hours
 * while fresh news is available, and guaranteeing zero duplication between hero and feed rows.
 */
object LeadStorySelector {
    private const val STALE_LEAD_HOURS = 3.5
    private const val DECAY_TAU_HOURS = 2.2
    private const val FRESHNESS_TAU_HOURS = 1.8
    private const val MIN_REASONABLE_FRESH_IMPORTANCE = 5

    fun scoreForLead(article: NewsArticle, nowMs: Long = System.currentTimeMillis()): Double {
        val ageHours = computeAgeHours(article, nowMs)
        val importance = article.importance.coerceIn(1, 10).toDouble()
        val innovationBonus =
            (if (article.isNewModel) 2.2 else 0.0) +
                (if (article.isNewTool) 1.4 else 0.0) +
                (if (article.isResearch) 0.9 else 0.0) +
                (if (article.importance >= 8) 0.8 else 0.0)
        val editorialStrength = importance + innovationBonus
        val timeDecay = exp(-ageHours / DECAY_TAU_HOURS)
        val freshnessBoost = 8.0 * exp(-ageHours / FRESHNESS_TAU_HOURS)
        return editorialStrength * timeDecay + freshnessBoost
    }

    fun selectLeadAndRest(
        articles: List<NewsArticle>,
        nowMs: Long = System.currentTimeMillis(),
    ): LeadSelectionResult {
        if (articles.isEmpty()) return LeadSelectionResult(lead = null, rest = emptyList())
        if (articles.size == 1) return LeadSelectionResult(lead = articles.first(), rest = emptyList())

        val freshReasonablePool = articles.filter { candidate ->
            val ageHours = computeAgeHours(candidate, nowMs)
            ageHours <= STALE_LEAD_HOURS &&
                (candidate.importance >= MIN_REASONABLE_FRESH_IMPORTANCE || candidate.hasInnovationPriority)
        }
        val eligiblePool = if (freshReasonablePool.isNotEmpty()) freshReasonablePool else articles

        val lead = eligiblePool.maxWithOrNull(
            compareBy<NewsArticle> { scoreForLead(it, nowMs) }
                .thenBy { it.publishedAtMs }
                .thenBy { it.importance }
        ) ?: articles.first()

        val rest = articles.filterNot { candidate ->
            if (lead.id.isNotBlank() && candidate.id.isNotBlank()) {
                candidate.id == lead.id
            } else {
                candidate === lead
            }
        }

        return LeadSelectionResult(lead = lead, rest = rest)
    }

    private fun computeAgeHours(article: NewsArticle, nowMs: Long): Double {
        val pub = article.publishedAtMs
        if (pub <= 0L) return 48.0
        val diffMs = (nowMs - pub).coerceAtLeast(0L)
        return diffMs.toDouble() / 3_600_000.0
    }
}
