package com.example

import com.example.data.ArticleDeduplicator
import com.example.data.LeadStorySelector
import com.example.data.NewsArticle
import com.example.data.NotificationPauseMode
import com.example.data.NotificationSettings
import com.example.data.ReaderTextSanitizer
import com.example.data.RelatedArticlesFinder
import com.example.data.SearchFilterState
import com.example.data.SmartNewsSearch
import com.example.data.TermExplanation
import com.example.notifications.CLIENT_STANDARD_PUSH_SPACING_MS
import com.example.notifications.FcmTopics
import com.example.notifications.evaluateNotificationDispatch
import com.example.notifications.normalizeNotificationTitleKey
import com.example.ui.components.computeDisplayImageDedupe
import com.example.ui.components.resolveArticleImage
import org.junit.Assert.*
import org.junit.Test
import java.util.Base64

class ExampleUnitTest {
  @Test
  fun readerTextSanitizer_neutralizesPersonalAddressingWithoutTouchingUnrelatedWords() {
    assertEquals("למה זה חשוב", ReaderTextSanitizer.clean("למה זה שווה לדודי"))
    assertEquals("מה זה אומר למשתמשים", ReaderTextSanitizer.clean("מה זה אומר לדודי"))
    assertEquals("לקוראים: עדכון חדש", ReaderTextSanitizer.clean("בשבילך, דודי: עדכון חדש"))
    assertEquals("הסבר חשוב למשתמשים", ReaderTextSanitizer.clean("הסבר חשוב לדודי"))
    // Does not corrupt substrings inside other words like "דודים"
    assertEquals("דודים במפעל", ReaderTextSanitizer.clean("דודים במפעל"))
  }

  @Test
  fun newsArticle_sanitizedDisplayCopy_cleansTermsAndFields() {
    val dirty = NewsArticle(
      id = "a1",
      title = "חדשות AI לדודי",
      summary = "מה זה אומר לדודי ביום יום",
      bodyMarkdown = "## למה זה שווה לדודי\nתוכן מקצועי.",
      opinionSummary = "תגובות חזקות עבור דודי",
      terms = listOf(TermExplanation("מודל", "הסבר קצר לדודי")),
      videoId = "dQw4w9WgXcQ",
      videoDurationSec = 185,
    )
    val clean = dirty.sanitizedDisplayCopy()
    assertFalse(clean.title.contains("דודי"))
    assertFalse(clean.summary.contains("דודי"))
    assertFalse(clean.bodyMarkdown.contains("דודי"))
    assertFalse(clean.opinionSummary.contains("דודי"))
    assertFalse(clean.terms.first().simple.contains("דודי"))
    assertTrue(clean.hasValidYouTubeVideo)
    assertEquals("3:05", clean.videoDurationLabel)
    assertEquals("https://www.youtube.com/watch?v=dQw4w9WgXcQ", clean.videoWatchUrl)
  }

  @Test
  fun newsArticle_rejectsInvalidYouTubeIds() {
    assertFalse(NewsArticle(videoId = "").hasValidYouTubeVideo)
    assertFalse(NewsArticle(videoId = "short").hasValidYouTubeVideo)
    assertFalse(NewsArticle(videoId = "abc<script>").hasValidYouTubeVideo)
    assertTrue(NewsArticle(videoId = "abcdefghijk").hasValidYouTubeVideo)
  }

  @Test
  fun smartSearch_preservesNewestFirstOrderingWhenNoQuery() {
    val older = NewsArticle(id = "old", title = "כתבה ישנה", importance = 10, publishedAtMs = 1_000L)
    val newer = NewsArticle(id = "new", title = "כתבה חדשה", importance = 4, publishedAtMs = 9_000L)
    val mid = NewsArticle(id = "mid", title = "כתבה ביניים", importance = 7, publishedAtMs = 5_000L)

    val ordered = SmartNewsSearch.applyFiltersAndSearch(
      articles = listOf(older, mid, newer),
      rawQuery = "",
      filterState = SearchFilterState(),
      nowMs = 10_000L,
    )

    assertEquals(listOf("new", "mid", "old"), ordered.map { it.id })
  }

  @Test
  fun relatedArticlesFinder_ranksRelatedWithoutCurrentOrDuplicates() {
    val now = 1_760_000_000_000L
    val current = NewsArticle(
      id = "cur",
      title = "OpenAI משיקה מודל GPT חדש למהירות",
      summary = "עדכון משמעותי ב-ChatGPT עבור מפתחים",
      category = "models",
      sourceName = "TechCrunch",
      sourceUrl = "https://example.com/cur",
      publishedAtMs = now,
      terms = listOf(TermExplanation("GPT", "מודל שפה")),
    )
    val strongMatch = NewsArticle(
      id = "rel1",
      title = "מדריך עבודה עם GPT וכלים מ-OpenAI",
      summary = "שיפורים בביצועי OpenAI",
      category = "models",
      sourceName = "The Verge",
      sourceUrl = "https://example.com/rel1",
      publishedAtMs = now - 10_000L,
      terms = listOf(TermExplanation("GPT", "מודל")),
    )
    val categoryMatch = NewsArticle(
      id = "rel2",
      title = "פריצת דרך במודלים פתוחים למפתחים",
      summary = "סקירת מודלים חדשה",
      category = "models",
      sourceName = "VentureBeat",
      sourceUrl = "https://example.com/rel2",
      publishedAtMs = now - 20_000L,
    )
    val unrelated = NewsArticle(
      id = "unrel",
      title = "טלסקופ חדש מצלם גלקסיה רחוקה",
      summary = "אסטרונומיה ומדע בחלל",
      category = "wonder",
      sourceName = "NASA",
      sourceUrl = "https://example.com/unrel",
      publishedAtMs = now - 5_000L,
    )

    val related = RelatedArticlesFinder.findRelated(
      current = current,
      candidates = listOf(current, unrelated, categoryMatch, strongMatch),
      maxCount = 3,
      nowMs = now,
    )

    assertEquals(listOf("rel1", "rel2"), related.map { it.id })
    assertFalse(related.any { it.id == "cur" || it.id == "unrel" })
  }

  @Test
  fun notificationDispatch_preventsFloodingAndDuplicatesWhileAllowingBreaking() {
    val now = 1_760_000_000_000L // Deterministic weekday timestamp
    val base = NotificationSettings(
      newsTopicEnabled = true,
      wonderTopicEnabled = true,
      shabbatQuietEnabled = false,
      quietHoursEnabled = false,
      dailyLimit = 10,
      notificationsSentToday = 1,
      sentArticleIds = setOf("seen-id"),
      sentNotifTitleKeys = setOf(normalizeNotificationTitleKey("מבזק · מודל כפול חשוב")),
      lastNotifPostedAtMs = now - 3 * 60 * 1000L, // 3 min ago (< 12 min standard spacing)
    )

    // Duplicate ID suppressed
    assertFalse(
      evaluateNotificationDispatch(
        settings = base,
        topic = FcmTopics.NEWS,
        articleId = "seen-id",
        title = "כותרת חדשה",
        isBreakingOrMajor = true,
        isResearch = false,
        nowMs = now,
      ).shouldDeliver
    )

    // Duplicate title suppressed
    assertFalse(
      evaluateNotificationDispatch(
        settings = base,
        topic = FcmTopics.NEWS,
        articleId = "new-id",
        title = "מודל כפול חשוב",
        isBreakingOrMajor = true,
        isResearch = false,
        nowMs = now,
      ).shouldDeliver
    )

    // Non-breaking alert spaced < 12 min is suppressed to avoid flooding
    assertFalse(
      evaluateNotificationDispatch(
        settings = base,
        topic = FcmTopics.NEWS,
        articleId = "routine-id",
        title = "כתבה רגילה",
        isBreakingOrMajor = false,
        isResearch = false,
        nowMs = now,
      ).shouldDeliver
    )

    // Breaking/major news still delivers
    val breakingDecision = evaluateNotificationDispatch(
      settings = base,
      topic = FcmTopics.NEWS,
      articleId = "breaking-id",
      title = "מודל פורץ דרך הוכרז",
      isBreakingOrMajor = true,
      isResearch = false,
      nowMs = now,
    )
    assertTrue(breakingDecision.shouldDeliver)
    assertFalse(breakingDecision.silentAlert)

    // Urgent burst within 90 seconds delivers silently
    val burstSettings = base.copy(lastNotifPostedAtMs = now - 30_000L)
    val burstDecision = evaluateNotificationDispatch(
      settings = burstSettings,
      topic = FcmTopics.NEWS,
      articleId = "burst-id",
      title = "מבזק נוסף דחוף",
      isBreakingOrMajor = true,
      isResearch = false,
      nowMs = now,
    )
    assertTrue(burstDecision.shouldDeliver)
    assertTrue(burstDecision.silentAlert)

    // Pause mode suppresses all alerts
    val paused = base.copy(pauseMode = NotificationPauseMode.OFF, lastNotifPostedAtMs = 0L)
    assertFalse(
      evaluateNotificationDispatch(
        settings = paused,
        topic = FcmTopics.NEWS,
        articleId = "any",
        title = "מבזק דחוף",
        isBreakingOrMajor = true,
        isResearch = true,
        nowMs = now,
      ).shouldDeliver
    )
  }

  @Test
  fun articleDeduplicator_normalizesGoogleNewsAmpAndTrackingUrls() {
    val canonical = "https://techcrunch.com/2026/12/20/openai-gpt5-release"
    val ampVariant = "https://m.techcrunch.com/2026/12/20/openai-gpt5-release/amp/?utm_source=rss&fbclid=abc123&gclid=xyz"
    val rawProtoPayload = byteArrayOf(0x08, 0x13, 0x22) +
      "https://techcrunch.com/2026/12/20/openai-gpt5-release?utm_medium=social".toByteArray(Charsets.ISO_8859_1)
    val b64 = Base64.getUrlEncoder().withoutPadding().encodeToString(rawProtoPayload)
    val gnewsUrl = "https://news.google.com/rss/articles/$b64?oc=5"

    assertEquals(canonical, ArticleDeduplicator.normalizeUrlKey(canonical))
    assertEquals(canonical, ArticleDeduplicator.normalizeUrlKey(ampVariant))
    assertEquals(canonical, ArticleDeduplicator.normalizeUrlKey(gnewsUrl))
  }

  @Test
  fun articleDeduplicator_collapsesCrossSourceParaphrasedDuplicatesKeepingRichestCopy() {
    val now = 1_760_000_000_000L
    val thinGnews = NewsArticle(
      id = "g1",
      title = "OpenAI השיקה רשמית את GPT-5 עבור מפתחים",
      sourceTitle = "OpenAI officially launches GPT-5 model",
      summary = "עדכון חדש של OpenAI זמין עכשיו.",
      bodyMarkdown = "פסקה קצרה.",
      sourceName = "Google News",
      sourceUrl = "https://news.google.com/rss/articles/CBMfake1",
      imageUrl = "https://images.unsplash.com/photo-1677442136019-21780ecad995?w=1080",
      importance = 7,
      publishedAtMs = now,
    )
    val richDirect = NewsArticle(
      id = "tc1",
      title = "אופן אי איי משיקה את מודל הדגל GPT-5 לכלל המשתמשים",
      sourceTitle = "OpenAI unveils flagship GPT-5 with faster coding tools",
      summary = "מודל השפה החדש מביא שיפור משמעותי בקוד ובזמן התגובה עבור מפתחים וארגונים.",
      bodyMarkdown = "פירוט מלא ומקצועי על ההשקה, ביצועים, מחירים וזמינות לכל המפתחים. ".repeat(12),
      sourceName = "TechCrunch",
      sourceUrl = "https://techcrunch.com/2026/12/20/openai-gpt5",
      imageUrl = "https://cdn.techcrunch.com/uploads/gpt5-hero.jpg?w=1200",
      importance = 9,
      publishedAtMs = now - 60_000L,
    )
    val thirdOutlet = NewsArticle(
      id = "vb1",
      title = "דיווח: המודל GPT-5 הושק על ידי OpenAI היום",
      sourceTitle = "OpenAI rolls out GPT-5 today",
      summary = "עדכון קצר מהמערכת.",
      sourceName = "VentureBeat",
      sourceUrl = "https://venturebeat.com/ai/gpt-5-release",
      importance = 6,
      publishedAtMs = now - 120_000L,
    )
    val distinctStory = NewsArticle(
      id = "nasa1",
      title = "טלסקופ ווב תיעד גלקסיה עתיקה במרחק שיא",
      sourceTitle = "James Webb telescope spots distant early galaxy",
      summary = "תגלית מדעית חדשה בחלל העמוק.",
      category = "wonder",
      sourceName = "NASA",
      sourceUrl = "https://science.nasa.gov/webb-galaxy",
      imageUrl = "https://science.nasa.gov/images/webb-galaxy.jpg",
      importance = 8,
      publishedAtMs = now - 30_000L,
    )

    val deduped = ArticleDeduplicator.deduplicate(listOf(thinGnews, richDirect, thirdOutlet, distinctStory))
    assertEquals(2, deduped.size)
    // Should preserve richest GPT-5 copy (tc1) and newest timestamp, plus distinct NASA story
    val gptEntry = deduped.first { it.id == "tc1" }
    assertEquals(now, gptEntry.publishedAtMs)
    assertTrue(deduped.any { it.id == "nasa1" })
  }

  @Test
  fun articleDeduplicator_handlesFallbackVsRealImagesSafely() {
    val now = 1_760_000_000_000L
    // Same real image URL with different resize query params -> collapsed
    val sameImgA = NewsArticle(
      id = "imgA",
      title = "עדכון ראשון במחקר רובוטיקה",
      sourceUrl = "https://example.com/a",
      imageUrl = "https://cdn.example.org/photos/robot-arm.jpg?w=800&q=80",
      publishedAtMs = now,
    )
    val sameImgB = NewsArticle(
      id = "imgB",
      title = "סיקור נוסף מאתר טכנולוגי אחר",
      sourceUrl = "https://other.example.net/b",
      imageUrl = "https://cdn.example.org/photos/robot-arm.jpg?w=1600&auto=format",
      publishedAtMs = now - 10_000L,
    )
    assertEquals(1, ArticleDeduplicator.deduplicate(listOf(sameImgA, sameImgB)).size)

    // Same Unsplash fallback photo across unrelated stories -> NOT collapsed
    val fallbackUrl = "https://images.unsplash.com/photo-1677442136019-21780ecad995?w=1080&q=80"
    val story1 = NewsArticle(
      id = "fb1",
      title = "אנבידיה מכריזה על שבב חדש לשרתי נתונים",
      sourceUrl = "https://example.com/nvidia",
      imageUrl = fallbackUrl,
      publishedAtMs = now,
    )
    val story2 = NewsArticle(
      id = "fb2",
      title = "מיקרוסופט מרחיבה כלי אבטחה ארגוניים בענן",
      sourceUrl = "https://example.com/microsoft",
      imageUrl = fallbackUrl,
      publishedAtMs = now - 10_000L,
    )
    assertEquals(2, ArticleDeduplicator.deduplicate(listOf(story1, story2)).size)
  }

  @Test
  fun smartSearchAndRelatedFinder_neverReturnDuplicateStories() {
    val now = 1_760_000_000_000L
    val current = NewsArticle(
      id = "cur",
      title = "אנתרופיק משיקה את Claude 4 למפתחים",
      sourceTitle = "Anthropic launches Claude 4",
      summary = "מודל Claude 4 זמין עכשיו עם חלון הקשר מורחב",
      category = "models",
      sourceName = "Anthropic",
      sourceUrl = "https://anthropic.com/news/claude-4",
      publishedAtMs = now,
    )
    val sameStoryVariant = NewsArticle(
      id = "cur_dupe",
      title = "מודל Claude 4 של Anthropic הושק היום למפתחים",
      sourceTitle = "Anthropic unveils Claude 4 model",
      summary = "זמין מהיום למפתחים",
      category = "models",
      sourceName = "The Verge",
      sourceUrl = "https://theverge.com/anthropic-claude-4",
      publishedAtMs = now - 5_000L,
    )
    val genuinelyRelated = NewsArticle(
      id = "rel_real",
      title = "השוואת כלי פיתוח ו-Claude לסוכני קוד אוטונומיים",
      summary = "מדריך עומק לכלי תכנות של אנתרופיק",
      category = "models",
      sourceName = "InfoQ",
      sourceUrl = "https://infoq.com/claude-coding-agents",
      publishedAtMs = now - 10_000L,
    )

    val searchResults = SmartNewsSearch.applyFiltersAndSearch(
      articles = listOf(current, sameStoryVariant, genuinelyRelated),
      rawQuery = "",
      filterState = SearchFilterState(),
      nowMs = now,
    )
    assertEquals(2, searchResults.size)

    val related = RelatedArticlesFinder.findRelated(
      current = current,
      candidates = listOf(current, sameStoryVariant, genuinelyRelated),
      maxCount = 3,
      nowMs = now,
    )
    assertEquals(listOf("rel_real"), related.map { it.id })
  }

  @Test
  fun leadStorySelector_replacesStaleHighImportanceHeroWithFreshStoryWithoutDuplication() {
    val now = 1_760_000_000_000L
    val staleVeryImportant = NewsArticle(
      id = "stale-10",
      title = "השקת ענק מלפני 4.5 שעות",
      importance = 10,
      isNewModel = true,
      publishedAtMs = now - (4.5 * 3_600_000L).toLong(),
    )
    val freshImportant = NewsArticle(
      id = "fresh-7",
      title = "כלי פיתוח חדש שפורסם לפני חצי שעה",
      importance = 7,
      isNewTool = false,
      publishedAtMs = now - 30 * 60_000L,
    )
    val freshMinor = NewsArticle(
      id = "fresh-4",
      title = "דיווח שולי מלפני דקה",
      importance = 4,
      publishedAtMs = now - 60_000L,
    )

    val selection = LeadStorySelector.selectLeadAndRest(
      articles = listOf(freshMinor, freshImportant, staleVeryImportant),
      nowMs = now,
    )

    assertEquals("fresh-7", selection.lead?.id)
    assertEquals(2, selection.rest.size)
    assertFalse(selection.rest.any { it.id == "fresh-7" })
    assertTrue(selection.rest.any { it.id == "stale-10" })
  }

  @Test
  fun leadStorySelector_preservesEditorialImportanceAmongFreshArticlesAndDuringQuietGaps() {
    val now = 1_760_000_000_000L
    val freshMajorModel = NewsArticle(
      id = "fresh-model-9",
      title = "מודל AI חדש פורץ דרך",
      importance = 9,
      isNewModel = true,
      publishedAtMs = now - 35 * 60_000L,
    )
    val freshRoutine = NewsArticle(
      id = "fresh-routine-5",
      title = "עדכון שגרתי מלפני 3 דקות",
      importance = 5,
      publishedAtMs = now - 3 * 60_000L,
    )

    val freshSelection = LeadStorySelector.selectLeadAndRest(
      articles = listOf(freshRoutine, freshMajorModel),
      nowMs = now,
    )
    assertEquals("fresh-model-9", freshSelection.lead?.id)
    assertEquals(listOf("fresh-routine-5"), freshSelection.rest.map { it.id })

    // Quiet gap (>8 hours since any article): highest importance old article still leads safely
    val quietImportant = freshMajorModel.copy(id = "quiet-9", publishedAtMs = now - 10L * 3_600_000L)
    val quietMinor = freshRoutine.copy(id = "quiet-5", publishedAtMs = now - 8L * 3_600_000L)
    val quietSelection = LeadStorySelector.selectLeadAndRest(
      articles = listOf(quietMinor, quietImportant),
      nowMs = now,
    )
    assertEquals("quiet-5", quietSelection.lead?.id)
    assertEquals(listOf("quiet-9"), quietSelection.rest.map { it.id })
  }

  @Test
  fun articleImageResolver_andDisplayDedupe_preventDuplicatesAndNeverUsePicsumOrLegacyStock() {
    // Normalization parity: proxy, query, WP size suffix, and _thumb collapse to same key
    val baseUrl = "https://cdn.example.com/2026/hero-photo.jpg"
    val wpSize = "https://cdn.example.com/2026/hero-photo-300x200.jpg"
    val thumb = "https://cdn.example.com/2026/hero-photo_thumb.jpg"
    val nextProxy = "https://site.example.org/_next/image?url=https%3A%2F%2Fcdn.example.com%2F2026%2Fhero-photo.jpg&w=640&q=75"
    val distinct = "https://cdn.example.com/2026/hero-photo-2.jpg"

    val kBase = ArticleDeduplicator.normalizeImageKey(baseUrl)
    assertEquals(kBase, ArticleDeduplicator.normalizeImageKey(wpSize))
    assertEquals(kBase, ArticleDeduplicator.normalizeImageKey(thumb))
    assertEquals(kBase, ArticleDeduplicator.normalizeImageKey(nextProxy))
    assertNotEquals(kBase, ArticleDeduplicator.normalizeImageKey(distinct))

    // Legacy Unsplash and Picsum are never usable as article images
    val blockedPicsum = resolveArticleImage(
      rawUrl = "https://picsum.photos/seed/abc/1200/800",
      rawFallbackUrl = "https://upload.wikimedia.org/wikipedia/commons/thumb/1/11/Unique_Fallback.jpg/1200px-Unique_Fallback.jpg",
      rawFallbackCredit = "Wikimedia Commons",
      rawFallbackLicense = "CC BY 4.0",
    )
    assertNull(blockedPicsum.primaryUrl)
    assertTrue(blockedPicsum.useFallbackImmediately)
    assertTrue(blockedPicsum.fallbackUrl!!.contains("Unique_Fallback.jpg"))
    assertTrue(blockedPicsum.fallbackCreditLabel.contains("CC BY 4.0"))

    // forceFallback (duplicate primary) switches straight to unique server-registered fallbackImageUrl
    val switched = resolveArticleImage(
      rawUrl = "https://cdn.example.com/2026/shared-hero.jpg",
      rawFallbackUrl = "https://live.staticflickr.com/65535/unique_backup_1.jpg",
      forceFallback = true,
    )
    assertNull(switched.primaryUrl)
    assertTrue(switched.useFallbackImmediately)
    assertEquals("https://live.staticflickr.com/65535/unique_backup_1.jpg", switched.fallbackUrl)

    // Display dedupe across feed + Reader hero vs related ensures no identity appears twice
    val hero = NewsArticle(
      id = "hero_1",
      imageUrl = "https://cdn.example.com/2026/shared-hero.jpg",
      imageIdentity = "id_shared",
      fallbackImageUrl = "https://live.staticflickr.com/65535/backup_hero.jpg",
      fallbackImageIdentity = "id_backup_hero",
    )
    val dupWithUniqueFallback = NewsArticle(
      id = "art_2",
      imageUrl = "https://cdn.example.com/2026/shared-hero.jpg?w=640",
      imageIdentity = "id_shared",
      fallbackImageUrl = "https://live.staticflickr.com/65535/backup_art_2.jpg",
      fallbackImageIdentity = "id_backup_2",
    )
    val dupWithCollidingFallback = NewsArticle(
      id = "art_3",
      imageUrl = "https://cdn.example.com/2026/shared-hero.jpg",
      imageIdentity = "id_shared",
      fallbackImageUrl = "https://live.staticflickr.com/65535/backup_art_2.jpg",
      fallbackImageIdentity = "id_backup_2",
    )

    val dedupe = computeDisplayImageDedupe(listOf(hero, dupWithUniqueFallback, dupWithCollidingFallback))
    assertFalse("hero_1" in dedupe.forceFallbackIds)
    assertTrue("art_2" in dedupe.forceFallbackIds)
    assertFalse("art_2" in dedupe.suppressImageIds)
    assertTrue("art_3" in dedupe.forceFallbackIds)
    assertTrue("art_3" in dedupe.suppressImageIds)
  }

  @Test
  fun leadStorySelector_dayOldMajorDoesNotBeatNewerStory() {
    val now = 1_760_000_000_000L
    val dayOldMajor = NewsArticle(
      id = "day-old-10",
      title = "הכרזה גדולה מאתמול",
      importance = 10,
      isNewModel = true,
      publishedAtMs = now - 26L * 3_600_000L,
    )
    val newerStory = NewsArticle(
      id = "newer-6",
      title = "ידיעה חדשה מהבוקר",
      importance = 6,
      publishedAtMs = now - 6L * 3_600_000L,
    )
    val selection = LeadStorySelector.selectLeadAndRest(
      articles = listOf(dayOldMajor, newerStory),
      nowMs = now,
    )
    assertEquals("newer-6", selection.lead?.id)
  }
}
