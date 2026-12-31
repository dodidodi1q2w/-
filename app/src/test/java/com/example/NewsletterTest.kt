package com.example

import com.example.data.NewsArticle
import com.example.data.FollowPreferences
import com.example.data.articleMatchesFollow
import com.example.data.isValidNewsletterEmail
import com.example.data.newsletterDocumentId
import com.example.data.normalizeNewsletterEmail
import com.example.data.sanitizeDigestLength
import com.example.data.sanitizeFollowKeywords
import com.example.data.sanitizeNewsletterTopics
import com.example.data.textMatchesFollow
import com.example.data.toggleNewsletterTopic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NewsletterTest {
    @Test
    fun normalize_trimsAndLowercases() {
        assertEquals(
            "test@example.com",
            normalizeNewsletterEmail("  Test@Example.COM "),
        )
    }

    @Test
    fun documentId_isSha256HexOfNormalizedEmail() {
        // Known SHA-256 test vector for "abc".
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            newsletterDocumentId("abc"),
        )
        // Same mailbox typed differently must map to the same document.
        assertEquals(
            newsletterDocumentId(normalizeNewsletterEmail("Test@Example.com")),
            newsletterDocumentId(normalizeNewsletterEmail(" test@example.COM ")),
        )
        assertTrue(newsletterDocumentId("a@b.co").matches(Regex("^[0-9a-f]{64}$")))
    }

    @Test
    fun validation_acceptsNormalAndRejectsBroken() {
        assertTrue(isValidNewsletterEmail("reader.name+ai@example.co.il"))
        assertFalse(isValidNewsletterEmail(""))
        assertFalse(isValidNewsletterEmail("not-an-email"))
        assertFalse(isValidNewsletterEmail("a@b"))
        assertFalse(isValidNewsletterEmail("a b@example.com"))
        assertFalse(isValidNewsletterEmail("@example.com"))
    }

    @Test
    fun topics_sanitizeAndToggle() {
        assertEquals(listOf("all"), sanitizeNewsletterTopics(emptyList()))
        assertEquals(listOf("all"), sanitizeNewsletterTopics(listOf("all", "models")))
        assertEquals(
            listOf("models", "security"),
            sanitizeNewsletterTopics(listOf("security", "bogus", "models", "models")),
        )
        assertEquals(listOf("models"), toggleNewsletterTopic(listOf("all"), "models"))
        assertEquals(listOf("all"), toggleNewsletterTopic(listOf("models"), "models"))
        assertEquals(listOf("all"), toggleNewsletterTopic(listOf("models", "tools"), "all"))
        assertEquals("short", sanitizeDigestLength("bogus"))
        assertEquals("full", sanitizeDigestLength("FULL"))
    }

    @Test
    fun keywords_sanitizeCapsAndDedupes() {
        val many = (1..15).map { "word$it" } + listOf(" Word1 ", "x", "  ")
        val cleaned = sanitizeFollowKeywords(many)
        assertEquals(10, cleaned.size)
        assertEquals("word1", cleaned.first())
    }

    @Test
    fun companyMatching_englishWordBoundariesAndHebrewAliases() {
        assertTrue(textMatchesFollow("Meta הציגה מודל חדש", listOf("meta"), emptyList()))
        assertTrue(textMatchesFollow("חדשות ממטא היום", listOf("meta"), emptyList()))
        assertFalse(textMatchesFollow("מטאור נראה בשמיים", listOf("meta"), emptyList()))
        assertFalse(textMatchesFollow("Metadata is not a company", listOf("meta"), emptyList()))
        assertTrue(textMatchesFollow("גוגל ו-Gemini בעדכון", listOf("google"), emptyList()))
        assertTrue(textMatchesFollow("לגוגל יש כלי חדש", listOf("google"), emptyList()))
        assertTrue(textMatchesFollow("Claude של Anthropic", listOf("anthropic"), emptyList()))
        assertTrue(textMatchesFollow("שבב NVIDIA חדש", listOf("nvidia"), emptyList()))
        assertTrue(textMatchesFollow("אנבידיה הכריזה", listOf("nvidia"), emptyList()))
        assertFalse(textMatchesFollow("אפליקציה חדשה יצאה", listOf("apple"), emptyList()))
        assertTrue(textMatchesFollow("אפל הכריזה על מכשיר", listOf("apple"), emptyList()))
    }

    @Test
    fun keywordAndArticleMatching() {
        assertTrue(textMatchesFollow("פריצת דרך ברובוטיקה", emptyList(), listOf("רובוטיקה")))
        assertTrue(textMatchesFollow("New robot arm", emptyList(), listOf("robot")))
        assertFalse(textMatchesFollow("Robotics weekly", emptyList(), listOf("robot")))
        val article = NewsArticle(
            id = "a1",
            title = "כותרת רגילה",
            summary = "תקציר",
            bodyMarkdown = "בגוף מוזכר Copilot בהרחבה",
            sourceName = "מקור",
        )
        assertTrue(
            articleMatchesFollow(article, FollowPreferences(companies = setOf("microsoft")))
        )
        assertFalse(
            articleMatchesFollow(article, FollowPreferences(companies = setOf("openai")))
        )
        assertFalse(articleMatchesFollow(article, FollowPreferences()))
    }
}
