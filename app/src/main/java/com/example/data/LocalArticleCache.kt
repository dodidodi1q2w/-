package com.example.data

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

const val MAX_CACHED_ARTICLES = 300
const val CACHE_RETENTION_DAYS = 30L
const val CACHE_RETENTION_MS = CACHE_RETENTION_DAYS * 24L * 60L * 60L * 1000L

data class CachedFeedSnapshot(
    val articles: List<NewsArticle>,
    val hiddenIds: Set<String>,
    val lastSyncedAtMs: Long,
    val prunedCount: Int = 0,
    val recoveredFromCorrupt: Boolean = false,
)

/**
 * Device-local JSON cache for AI Pulse articles.
 * - Never deletes or modifies Firestore documents.
 * - Auto-prunes cached entries older than 30 days or above 300 total articles.
 * - Auto-recovers by deleting a corrupted cache file so future launches stay clean.
 * - Tracks per-device hidden article IDs (manual swipe/long-press removal with undo).
 */
class LocalArticleCache(context: Context) {
    private val cacheFile = File(context.applicationContext.filesDir, "articles_cache_v1.json")

    suspend fun load(): CachedFeedSnapshot = withContext(Dispatchers.IO) {
        if (!cacheFile.exists()) {
            return@withContext CachedFeedSnapshot(emptyList(), emptySet(), 0L, 0, false)
        }
        try {
            val raw = cacheFile.readText(Charsets.UTF_8)
            val root = JSONObject(raw)
            val lastSynced = root.optLong("lastSyncedAtMs", 0L)

            val hiddenSet = mutableSetOf<String>()
            val hiddenArr = root.optJSONArray("hiddenIds") ?: JSONArray()
            for (i in 0 until hiddenArr.length()) {
                val id = hiddenArr.optString(i)
                if (id.isNotBlank()) hiddenSet.add(id)
            }

            val parsed = mutableListOf<NewsArticle>()
            val arr = root.optJSONArray("articles") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val termsList = mutableListOf<TermExplanation>()
                val tArr = obj.optJSONArray("terms") ?: JSONArray()
                for (j in 0 until tArr.length()) {
                    val tObj = tArr.optJSONObject(j) ?: continue
                    val term = tObj.optString("term")
                    val simple = tObj.optString("simple")
                    if (term.isNotBlank() && simple.isNotBlank()) {
                        termsList.add(TermExplanation(term, simple))
                    }
                }
                val opSources = mutableListOf<String>()
                val opArr = obj.optJSONArray("opinionSources") ?: JSONArray()
                for (j in 0 until opArr.length()) {
                    val src = opArr.optString(j)
                    if (src.isNotBlank()) opSources.add(src)
                }

                val article = NewsArticle(
                    id = obj.optString("id"),
                    title = obj.optString("title"),
                    summary = obj.optString("summary"),
                    bodyMarkdown = obj.optString("bodyMarkdown"),
                    category = obj.optString("category", "ai"),
                    importance = obj.optInt("importance", 5),
                    isNewModel = obj.optBoolean("isNewModel", false),
                    isNewTool = obj.optBoolean("isNewTool", false),
                    isResearch = obj.optBoolean("isResearch", false),
                    isBeautiful = obj.optBoolean("isBeautiful", false),
                    opinionSummary = obj.optString("opinionSummary"),
                    opinionSentiment = obj.optString("opinionSentiment"),
                    opinionSources = opSources,
                    videoId = obj.optString("videoId"),
                    videoTitle = obj.optString("videoTitle"),
                    videoChannel = obj.optString("videoChannel"),
                    videoThumbnailUrl = obj.optString("videoThumbnailUrl"),
                    videoDurationSec = obj.optInt("videoDurationSec", 0),
                    sourceName = obj.optString("sourceName"),
                    sourceTitle = obj.optString("sourceTitle"),
                    storyKey = obj.optString("storyKey"),
                    sourceUrl = obj.optString("sourceUrl"),
                    imageUrl = obj.optString("imageUrl"),
                    imageThumbnailUrl = obj.optString("imageThumbnailUrl"),
                    imageIdentity = obj.optString("imageIdentity"),
                    imageOrigin = obj.optString("imageOrigin"),
                    imageKind = obj.optString("imageKind"),
                    imageCredit = obj.optString("imageCredit"),
                    imageLicense = obj.optString("imageLicense"),
                    imageAlt = obj.optString("imageAlt"),
                    imageCaption = obj.optString("imageCaption"),
                    imageSourceKind = obj.optString("imageSourceKind"),
                    imageRelevanceScore = obj.optInt("imageRelevanceScore", 0),
                    imageRelevanceReason = obj.optString("imageRelevanceReason"),
                    imageNeedsRepair = obj.optBoolean("imageNeedsRepair", false),
                    fallbackImageUrl = obj.optString("fallbackImageUrl"),
                    fallbackImageThumbnailUrl = obj.optString("fallbackImageThumbnailUrl"),
                    fallbackImageIdentity = obj.optString("fallbackImageIdentity"),
                    fallbackImageOrigin = obj.optString("fallbackImageOrigin"),
                    fallbackImageKind = obj.optString("fallbackImageKind"),
                    fallbackImageCredit = obj.optString("fallbackImageCredit"),
                    fallbackImageLicense = obj.optString("fallbackImageLicense"),
                    fallbackImageAlt = obj.optString("fallbackImageAlt"),
                    fallbackImageCaption = obj.optString("fallbackImageCaption"),
                    fallbackImageSourceKind = obj.optString("fallbackImageSourceKind"),
                    fallbackImageRelevanceScore = obj.optInt("fallbackImageRelevanceScore", 0),
                    fallbackImageRelevanceReason = obj.optString("fallbackImageRelevanceReason"),
                    fallbackImageNeedsRepair = obj.optBoolean("fallbackImageNeedsRepair", false),
                    readTimeMinutes = obj.optInt("readTimeMinutes", 2),
                    publishedAtMs = obj.optLong("publishedAtMs", 0L),
                    publishedDateLabel = obj.optString("publishedDateLabel"),
                    publishedTimeLabel = obj.optString("publishedTimeLabel"),
                    terms = termsList,
                    notified = obj.optBoolean("notified", false),
                ).sanitizedDisplayCopy()
                if (article.id.isNotBlank() && article.title.isNotBlank() && article.hasValidSourceUrl) {
                    parsed.add(article)
                }
            }

            val (pruned, removedCount) = prune(parsed)
            if (removedCount > 0) {
                writeInternal(pruned, hiddenSet, lastSynced)
            }
            CachedFeedSnapshot(pruned, hiddenSet, lastSynced, removedCount, false)
        } catch (e: Exception) {
            Log.w("LocalArticleCache", "Corrupted cache detected, deleting and recovering cleanly", e)
            try {
                if (cacheFile.exists()) cacheFile.delete()
            } catch (delErr: Exception) {
                Log.w("LocalArticleCache", "Failed deleting corrupted cache file", delErr)
            }
            CachedFeedSnapshot(emptyList(), emptySet(), 0L, 0, recoveredFromCorrupt = true)
        }
    }

    suspend fun save(
        articles: List<NewsArticle>,
        hiddenIds: Set<String>,
        lastSyncedAtMs: Long,
    ): List<NewsArticle> = withContext(Dispatchers.IO) {
        val (pruned, _) = prune(articles)
        writeInternal(pruned, hiddenIds, lastSyncedAtMs)
        pruned
    }

    suspend fun clearAll() = withContext(Dispatchers.IO) {
        try {
            if (cacheFile.exists()) {
                cacheFile.delete()
            }
        } catch (e: Exception) {
            Log.w("LocalArticleCache", "Failed clearing cache", e)
        }
    }

    private fun prune(articles: List<NewsArticle>): Pair<List<NewsArticle>, Int> {
        val cutoffMs = System.currentTimeMillis() - CACHE_RETENTION_MS
        val deduped = ArticleDeduplicator.deduplicate(
            articles.filter { it.id.isNotBlank() && it.hasValidSourceUrl }
        )

        val fresh = deduped.filter { it.publishedAtMs == 0L || it.publishedAtMs >= cutoffMs }
        val capped = fresh.take(MAX_CACHED_ARTICLES)
        val removed = (articles.size - capped.size).coerceAtLeast(0)
        return capped to removed
    }

    private fun writeInternal(
        articles: List<NewsArticle>,
        hiddenIds: Set<String>,
        lastSyncedAtMs: Long,
    ) {
        try {
            val root = JSONObject()
            root.put("lastSyncedAtMs", lastSyncedAtMs)

            val hiddenArr = JSONArray()
            hiddenIds.toList().takeLast(500).forEach { hiddenArr.put(it) }
            root.put("hiddenIds", hiddenArr)

            val arr = JSONArray()
            articles.forEach { a ->
                val obj = JSONObject().apply {
                    put("id", a.id)
                    put("title", a.title)
                    put("summary", a.summary)
                    put("bodyMarkdown", a.bodyMarkdown)
                    put("category", a.category)
                    put("importance", a.importance)
                    put("isNewModel", a.isNewModel)
                    put("isNewTool", a.isNewTool)
                    put("isResearch", a.isResearch)
                    put("isBeautiful", a.isBeautiful)
                    put("opinionSummary", a.opinionSummary)
                    put("opinionSentiment", a.opinionSentiment)
                    val opArr = JSONArray()
                    a.opinionSources.forEach { opArr.put(it) }
                    put("opinionSources", opArr)
                    put("videoId", a.videoId)
                    put("videoTitle", a.videoTitle)
                    put("videoChannel", a.videoChannel)
                    put("videoThumbnailUrl", a.videoThumbnailUrl)
                    put("videoDurationSec", a.videoDurationSec)
                    put("sourceName", a.sourceName)
                    put("sourceTitle", a.sourceTitle)
                    put("storyKey", a.storyKey)
                    put("sourceUrl", a.sourceUrl)
                    put("imageUrl", a.imageUrl)
                    put("imageThumbnailUrl", a.imageThumbnailUrl)
                    put("imageIdentity", a.imageIdentity)
                    put("imageOrigin", a.imageOrigin)
                    put("imageKind", a.imageKind)
                    put("imageCredit", a.imageCredit)
                    put("imageLicense", a.imageLicense)
                    put("imageAlt", a.imageAlt)
                    put("imageCaption", a.imageCaption)
                    put("imageSourceKind", a.imageSourceKind)
                    put("imageRelevanceScore", a.imageRelevanceScore)
                    put("imageRelevanceReason", a.imageRelevanceReason)
                    put("imageNeedsRepair", a.imageNeedsRepair)
                    put("fallbackImageUrl", a.fallbackImageUrl)
                    put("fallbackImageThumbnailUrl", a.fallbackImageThumbnailUrl)
                    put("fallbackImageIdentity", a.fallbackImageIdentity)
                    put("fallbackImageOrigin", a.fallbackImageOrigin)
                    put("fallbackImageKind", a.fallbackImageKind)
                    put("fallbackImageCredit", a.fallbackImageCredit)
                    put("fallbackImageLicense", a.fallbackImageLicense)
                    put("fallbackImageAlt", a.fallbackImageAlt)
                    put("fallbackImageCaption", a.fallbackImageCaption)
                    put("fallbackImageSourceKind", a.fallbackImageSourceKind)
                    put("fallbackImageRelevanceScore", a.fallbackImageRelevanceScore)
                    put("fallbackImageRelevanceReason", a.fallbackImageRelevanceReason)
                    put("fallbackImageNeedsRepair", a.fallbackImageNeedsRepair)
                    put("readTimeMinutes", a.readTimeMinutes)
                    put("publishedAtMs", a.publishedAtMs)
                    put("publishedDateLabel", a.publishedDateLabel)
                    put("publishedTimeLabel", a.publishedTimeLabel)
                    put("notified", a.notified)
                    val tArr = JSONArray()
                    a.terms.forEach { t ->
                        tArr.put(JSONObject().apply {
                            put("term", t.term)
                            put("simple", t.simple)
                        })
                    }
                    put("terms", tArr)
                }
                arr.put(obj)
            }
            root.put("articles", arr)

            val tempFile = File(cacheFile.parentFile, "${cacheFile.name}.tmp")
            tempFile.writeText(root.toString(), Charsets.UTF_8)
            if (!tempFile.renameTo(cacheFile)) {
                cacheFile.writeText(root.toString(), Charsets.UTF_8)
                tempFile.delete()
            }
        } catch (e: Exception) {
            Log.w("LocalArticleCache", "Failed writing cache", e)
        }
    }
}
