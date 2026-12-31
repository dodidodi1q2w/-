package com.example.ui.components

import android.content.Context
import android.net.ConnectivityManager
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import coil.Coil
import coil.ImageLoader
import coil.disk.DiskCache
import coil.memory.MemoryCache
import coil.request.CachePolicy
import coil.request.ErrorResult
import coil.request.ImageRequest
import coil.request.SuccessResult
import coil.size.Precision
import coil.size.Scale
import com.example.data.LocalArticleCache
import com.example.data.NewsArticle
import java.util.concurrent.TimeUnit
import okhttp3.Dispatcher
import okhttp3.OkHttpClient

/**
 * Shared Coil configuration used by the UI, FCM-triggered WorkManager and
 * periodic prefetch. Configuring it here (not only in MainActivity) means a
 * worker that starts while the app UI is closed writes to the exact same
 * 150MB disk cache the feed/reader later read from.
 */
object AiPulseImageLoader {
    @Volatile
    private var configured = false

    fun ensure(context: Context) {
        if (configured) return
        synchronized(this) {
            if (configured) return
            val appCtx = context.applicationContext
            val dispatcher = Dispatcher().apply {
                maxRequests = 6
                maxRequestsPerHost = 3
            }
            val okHttpClient = OkHttpClient.Builder()
                .dispatcher(dispatcher)
                // Wikimedia and several publisher CDNs return 403 to OkHttp's
                // generic UA. A browser-like UA + image Accept is required for
                // source/fallback images to load at all on the tablet.
                .addInterceptor { chain ->
                    val request = chain.request().newBuilder()
                        .header(
                            "User-Agent",
                            "Mozilla/5.0 (Linux; Android 11; SM-T545) AppleWebKit/537.36 " +
                                "(KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36 AI-Pulse/1.5",
                        )
                        .header("Accept", "image/webp,image/jpeg,image/png,image/*,*/*;q=0.8")
                        .build()
                    chain.proceed(request)
                }
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .writeTimeout(15, TimeUnit.SECONDS)
                .retryOnConnectionFailure(true)
                .build()
            Coil.setImageLoader(
                ImageLoader.Builder(appCtx)
                    .okHttpClient(okHttpClient)
                    .memoryCache {
                        MemoryCache.Builder(appCtx)
                            .maxSizePercent(0.25)
                            .strongReferencesEnabled(true)
                            .build()
                    }
                    .diskCache {
                        DiskCache.Builder()
                            .directory(appCtx.cacheDir.resolve("image_cache"))
                            .maxSizeBytes(150L * 1024L * 1024L)
                            .build()
                    }
                    // Article image identities are registered and effectively immutable;
                    // ignoring short publisher cache headers avoids slow revalidation.
                    .respectCacheHeaders(false)
                    .crossfade(120)
                    .build(),
            )
            configured = true
        }
    }
}

private fun imageIdentityBase(
    articleId: String,
    imageIdentity: String,
    imageUrl: String,
): String = when {
    imageIdentity.isNotBlank() -> imageIdentity.trim()
    articleId.isNotBlank() -> "article:$articleId"
    else -> "url:${imageUrl.hashCode()}"
}

fun articleImageCacheKey(article: NewsArticle, reader: Boolean): String =
    "aipulse:${imageIdentityBase(article.id, article.imageIdentity, article.imageUrl)}:" +
        if (reader) "reader" else "home"

internal data class ImagePrefetchItem(
    val articleId: String,
    val imageIdentity: String,
    val imageUrl: String,
    val thumbnailUrl: String = "",
    val fallbackImageUrl: String = "",
    val fallbackThumbnailUrl: String = "",
    val sourceUrl: String = "",
) {
    val baseKey: String get() = imageIdentityBase(articleId, imageIdentity, imageUrl)
    fun diskKey(reader: Boolean): String =
        "aipulse:$baseKey:${if (reader) "reader" else "home"}"
}

internal fun NewsArticle.toPrefetchItem(): ImagePrefetchItem = ImagePrefetchItem(
    articleId = id,
    imageIdentity = imageIdentity,
    imageUrl = imageUrl,
    thumbnailUrl = imageThumbnailUrl,
    fallbackImageUrl = fallbackImageUrl,
    fallbackThumbnailUrl = fallbackImageThumbnailUrl,
    sourceUrl = sourceUrl,
)

private object PrefetchMarks {
    private const val PREFS = "image_prefetch_marks"
    private const val KEY = "downloaded_keys"
    private const val MAX_MARKS = 700
    private const val MAX_AGE_MS = 14L * 24L * 60L * 60L * 1000L

    private fun load(context: Context): MutableMap<String, Long> {
        val raw = context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getStringSet(KEY, emptySet())
            .orEmpty()
        val now = System.currentTimeMillis()
        val map = mutableMapOf<String, Long>()
        raw.forEach { entry ->
            val key = entry.substringBeforeLast('|')
            val ts = entry.substringAfterLast('|').toLongOrNull() ?: 0L
            if (key.isNotBlank() && now - ts <= MAX_AGE_MS) map[key] = ts
        }
        return map
    }

    private fun save(context: Context, map: Map<String, Long>) {
        val trimmed = map.entries
            .sortedByDescending { it.value }
            .take(MAX_MARKS)
            .map { "${it.key}|${it.value}" }
            .toSet()
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putStringSet(KEY, trimmed)
            .apply()
    }

    fun isMarked(context: Context, diskKey: String): Boolean =
        load(context).containsKey(diskKey)

    fun mark(context: Context, diskKeys: Collection<String>) {
        if (diskKeys.isEmpty()) return
        val map = load(context)
        val now = System.currentTimeMillis()
        diskKeys.forEach { map[it] = now }
        save(context, map)
    }
}

/** WorkManager network constraint for the "prefetch only on Wi-Fi" toggle. */
internal fun prefetchNetworkType(wifiOnly: Boolean): NetworkType =
    if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED

internal fun prefetchConstraints(wifiOnly: Boolean): Constraints = Constraints.Builder()
    .setRequiredNetworkType(prefetchNetworkType(wifiOnly))
    .setRequiresBatteryNotLow(true)
    .setRequiresStorageNotLow(true)
    .build()

object ImagePrefetchManager {
    private const val BATCH_SIZE = 5
    private const val MAX_ARTICLES = 30
    private const val TAG = "image_prefetch"
    private const val PERIODIC_NAME = "image-prefetch-periodic"
    // Synchronous mirror of the DataStore toggle: WorkManager enqueue calls
    // (FCM service, MainActivity) cannot suspend to read DataStore, and the
    // constraint must be right at enqueue time, not after a later fix-up.
    private const val SETTINGS_PREFS = "image_prefetch_settings"
    private const val KEY_WIFI_ONLY = "prefetch_wifi_only"

    /** Last toggle value applied to WorkManager; default matches ReaderSettings. */
    fun wifiOnlySetting(context: Context): Boolean =
        context.applicationContext
            .getSharedPreferences(SETTINGS_PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_WIFI_ONLY, true)

    private fun storedWifiOnlySetting(context: Context): Boolean? {
        val prefs = context.applicationContext
            .getSharedPreferences(SETTINGS_PREFS, Context.MODE_PRIVATE)
        return if (prefs.contains(KEY_WIFI_ONLY)) {
            prefs.getBoolean(KEY_WIFI_ONLY, true)
        } else {
            null
        }
    }

    private fun rememberWifiOnlySetting(context: Context, wifiOnly: Boolean) {
        context.applicationContext
            .getSharedPreferences(SETTINGS_PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_WIFI_ONLY, wifiOnly)
            .apply()
    }

    private fun inputData(items: List<ImagePrefetchItem>): Data = workDataOf(
        ImagePrefetchWorker.KEY_IDS to items.map { it.articleId }.toTypedArray(),
        ImagePrefetchWorker.KEY_IDENTITIES to items.map { it.imageIdentity }.toTypedArray(),
        ImagePrefetchWorker.KEY_IMAGE_URLS to items.map { it.imageUrl }.toTypedArray(),
        ImagePrefetchWorker.KEY_THUMBNAIL_URLS to items.map { it.thumbnailUrl }.toTypedArray(),
        ImagePrefetchWorker.KEY_FALLBACK_URLS to items.map { it.fallbackImageUrl }.toTypedArray(),
        ImagePrefetchWorker.KEY_FALLBACK_THUMBNAIL_URLS to
            items.map { it.fallbackThumbnailUrl }.toTypedArray(),
        ImagePrefetchWorker.KEY_SOURCE_URLS to items.map { it.sourceUrl }.toTypedArray(),
    )

    private fun needsDownload(context: Context, item: ImagePrefetchItem): Boolean {
        if (item.imageUrl.isBlank() && item.thumbnailUrl.isBlank() &&
            item.fallbackImageUrl.isBlank() && item.fallbackThumbnailUrl.isBlank()
        ) {
            return false
        }
        return !PrefetchMarks.isMarked(context, item.diskKey(reader = false)) ||
            !PrefetchMarks.isMarked(context, item.diskKey(reader = true))
    }

    /**
     * Called when feed articles arrive (cache-first open, cloud refresh,
     * pagination). Downloads home (720px) then reader (1080px) variants in
     * priority order, in small unique batches, without blocking the UI.
     */
    fun enqueueArticles(
        context: Context,
        articles: List<NewsArticle>,
        wifiOnly: Boolean = wifiOnlySetting(context),
        replaceExisting: Boolean = false,
    ) {
        val appCtx = context.applicationContext
        AiPulseImageLoader.ensure(appCtx)
        val items = articles
            .take(MAX_ARTICLES)
            .map { it.toPrefetchItem() }
            .filter { needsDownload(appCtx, it) }
        if (items.isEmpty()) return

        val workManager = WorkManager.getInstance(appCtx)
        // Each batch is its own unique work. Chaining with then() appended a
        // fresh copy of batches 2..n to the existing chain on every feed
        // refresh, so duplicate downloads accumulated in WorkManager.
        items.chunked(BATCH_SIZE).forEach { batch ->
            val uniqueName = "image-prefetch-" + batch.joinToString("-") {
                "${it.articleId}:${it.baseKey}"
            }.hashCode()
            val request = OneTimeWorkRequestBuilder<ImagePrefetchWorker>()
                .setInputData(inputData(batch))
                .setConstraints(prefetchConstraints(wifiOnly))
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .addTag(TAG)
                .build()
            workManager.enqueueUniqueWork(
                uniqueName,
                if (replaceExisting) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,
                request,
            )
        }
    }

    /** FCM path: start as soon as Android delivers the message, even if UI is closed. */
    fun enqueueSingle(
        context: Context,
        articleId: String,
        imageIdentity: String,
        imageUrl: String,
        thumbnailUrl: String = "",
        fallbackImageUrl: String = "",
        fallbackThumbnailUrl: String = "",
        sourceUrl: String = "",
        wifiOnly: Boolean = wifiOnlySetting(context),
    ) {
        val appCtx = context.applicationContext
        AiPulseImageLoader.ensure(appCtx)
        val item = ImagePrefetchItem(
            articleId = articleId,
            imageIdentity = imageIdentity,
            imageUrl = imageUrl,
            thumbnailUrl = thumbnailUrl,
            fallbackImageUrl = fallbackImageUrl,
            fallbackThumbnailUrl = fallbackThumbnailUrl,
            sourceUrl = sourceUrl,
        )
        if (!needsDownload(appCtx, item)) return
        val request = OneTimeWorkRequestBuilder<ImagePrefetchWorker>()
            .setInputData(inputData(listOf(item)))
            .setConstraints(prefetchConstraints(wifiOnly))
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .addTag(TAG)
            .addTag("image_prefetch_fcm")
            .build()
        WorkManager.getInstance(appCtx).enqueueUniqueWork(
            "image-prefetch-fcm-${item.baseKey.hashCode()}",
            ExistingWorkPolicy.KEEP,
            request,
        )
    }

    /** Safety net: every 12h, fill any missing images for the latest cached 30. */
    fun schedulePeriodic(
        context: Context,
        wifiOnly: Boolean = wifiOnlySetting(context),
        replaceExisting: Boolean = false,
    ) {
        val appCtx = context.applicationContext
        AiPulseImageLoader.ensure(appCtx)
        val request = PeriodicWorkRequestBuilder<ImagePrefetchWorker>(12, TimeUnit.HOURS)
            .setConstraints(prefetchConstraints(wifiOnly))
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .addTag(TAG)
            .addTag("image_prefetch_periodic")
            .build()
        WorkManager.getInstance(appCtx).enqueueUniquePeriodicWork(
            PERIODIC_NAME,
            if (replaceExisting) {
                ExistingPeriodicWorkPolicy.UPDATE
            } else {
                ExistingPeriodicWorkPolicy.KEEP
            },
            request,
        )
    }

    /**
     * Applies a toggle change to WorkManager, not just to preferences:
     * cancels every pending prefetch (one-time batches, FCM singles and the
     * periodic job, which may carry the old network constraint), then
     * re-schedules the periodic job and the currently visible articles with
     * the new constraint. A no-op when the value is unchanged, except on the
     * first run after upgrade (no stored value), where pre-existing work may
     * still carry the old always-CONNECTED constraint and must be replaced.
     */
    fun applyWifiOnlySetting(
        context: Context,
        wifiOnly: Boolean,
        articlesToReschedule: List<NewsArticle> = emptyList(),
    ) {
        val appCtx = context.applicationContext
        val previous = storedWifiOnlySetting(appCtx)
        rememberWifiOnlySetting(appCtx, wifiOnly)
        if (previous == wifiOnly) return
        WorkManager.getInstance(appCtx).cancelAllWorkByTag(TAG)
        // REPLACE/UPDATE (not KEEP) so a not-yet-processed cancellation can
        // never leave the old-constraint work in place under the same name.
        schedulePeriodic(appCtx, wifiOnly = wifiOnly, replaceExisting = true)
        if (articlesToReschedule.isNotEmpty()) {
            enqueueArticles(
                appCtx,
                articlesToReschedule,
                wifiOnly = wifiOnly,
                replaceExisting = true,
            )
        }
    }
}

class ImagePrefetchWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        // Belt and braces: the UNMETERED constraint should already prevent
        // this, but work enqueued before a toggle flip (or by an older app
        // version) must not download on a metered connection either.
        if (ImagePrefetchManager.wifiOnlySetting(applicationContext)) {
            val cm = applicationContext
                .getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            if (cm?.isActiveNetworkMetered == true) return Result.retry()
        }
        AiPulseImageLoader.ensure(applicationContext)
        val items = itemsFromInput().ifEmpty {
            // Periodic run: latest cached articles only, no Firestore read.
            runCatching {
                LocalArticleCache(applicationContext).load().articles
                    .take(30)
                    .map { it.toPrefetchItem() }
            }.getOrDefault(emptyList())
        }
        if (items.isEmpty()) return Result.success()

        var failures = 0
        // Pass 1: home images for the whole batch (what the user sees first).
        // Pass 2: reader images, so opening an article is already cached.
        for (reader in listOf(false, true)) {
            for (item in items) {
                if (!downloadVariant(item, reader)) failures++
            }
        }
        return if (failures > 0 && runAttemptCount < 3) Result.retry() else Result.success()
    }

    private fun itemsFromInput(): List<ImagePrefetchItem> {
        val ids = inputData.getStringArray(KEY_IDS).orEmpty()
        if (ids.isEmpty()) return emptyList()
        val identities = inputData.getStringArray(KEY_IDENTITIES).orEmpty()
        val imageUrls = inputData.getStringArray(KEY_IMAGE_URLS).orEmpty()
        val thumbnailUrls = inputData.getStringArray(KEY_THUMBNAIL_URLS).orEmpty()
        val fallbackUrls = inputData.getStringArray(KEY_FALLBACK_URLS).orEmpty()
        val fallbackThumbnailUrls =
            inputData.getStringArray(KEY_FALLBACK_THUMBNAIL_URLS).orEmpty()
        val sourceUrls = inputData.getStringArray(KEY_SOURCE_URLS).orEmpty()
        return ids.indices.map { i ->
            ImagePrefetchItem(
                articleId = ids.getOrElse(i) { "" },
                imageIdentity = identities.getOrElse(i) { "" },
                imageUrl = imageUrls.getOrElse(i) { "" },
                thumbnailUrl = thumbnailUrls.getOrElse(i) { "" },
                fallbackImageUrl = fallbackUrls.getOrElse(i) { "" },
                fallbackThumbnailUrl = fallbackThumbnailUrls.getOrElse(i) { "" },
                sourceUrl = sourceUrls.getOrElse(i) { "" },
            )
        }
    }

    private suspend fun downloadVariant(item: ImagePrefetchItem, reader: Boolean): Boolean {
        val diskKey = item.diskKey(reader)
        if (PrefetchMarks.isMarked(applicationContext, diskKey)) return true

        val loader = Coil.imageLoader(applicationContext)
        val alreadyOnDisk = runCatching {
            loader.diskCache?.openSnapshot(diskKey)?.use { true } ?: false
        }.getOrDefault(false)
        if (alreadyOnDisk) {
            PrefetchMarks.mark(applicationContext, listOf(diskKey))
            return true
        }

        val width = if (reader) 1080 else 720
        val height = if (reader) 608 else 405
        val candidates = buildList<Pair<String, Boolean>> {
            fun add(raw: String, optimize: Boolean, isFallback: Boolean) {
                val clean = raw.trim()
                if (clean.isBlank() || !isUsableArticleImageUrl(clean)) return
                val url = if (optimize) optimizedImageUrl(clean, width, height) else clean
                if (none { it.first == url }) add(url to isFallback)
                if (url != clean && none { it.first == clean }) add(clean to isFallback)
            }
            if (!reader) add(item.thumbnailUrl, optimize = false, isFallback = false)
            add(item.imageUrl, optimize = true, isFallback = false)
            if (!reader) add(item.fallbackThumbnailUrl, optimize = false, isFallback = true)
            add(item.fallbackImageUrl, optimize = true, isFallback = true)
        }
        if (candidates.isEmpty()) return true

        for ((url, isFallback) in candidates) {
            val candidateDiskKey = if (isFallback) "$diskKey:fallback" else diskKey
            val request = ImageRequest.Builder(applicationContext)
                .data(url)
                .size(width, height)
                .scale(Scale.FILL)
                .precision(Precision.INEXACT)
                .memoryCachePolicy(CachePolicy.ENABLED)
                .diskCachePolicy(CachePolicy.ENABLED)
                .networkCachePolicy(CachePolicy.ENABLED)
                .diskCacheKey(candidateDiskKey)
                .memoryCacheKey("$candidateDiskKey:${width}x$height")
                .crossfade(false)
                .apply {
                    // Hotlink-protected publisher CDNs often require the article
                    // page as Referer; harmless for Wikimedia/Openverse.
                    if (item.sourceUrl.startsWith("https://")) {
                        setHeader("Referer", item.sourceUrl)
                    }
                }
                .build()
            when (loader.execute(request)) {
                is SuccessResult -> {
                    PrefetchMarks.mark(applicationContext, listOf(diskKey))
                    return true
                }
                is ErrorResult -> Unit // try next candidate (original / unique fallback)
            }
        }
        return false
    }

    companion object {
        const val KEY_IDS = "ids"
        const val KEY_IDENTITIES = "identities"
        const val KEY_IMAGE_URLS = "imageUrls"
        const val KEY_THUMBNAIL_URLS = "thumbnailUrls"
        const val KEY_FALLBACK_URLS = "fallbackUrls"
        const val KEY_FALLBACK_THUMBNAIL_URLS = "fallbackThumbnailUrls"
        const val KEY_SOURCE_URLS = "sourceUrls"
    }
}
