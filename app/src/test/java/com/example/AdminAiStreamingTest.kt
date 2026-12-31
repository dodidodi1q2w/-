package com.example

import com.example.data.ADMIN_AI_ENDPOINT_URL
import com.example.data.AdminAiChatMessage
import com.example.data.AdminAiStreamEvent
import com.example.data.adminAiHttpErrorHebrew
import com.example.data.buildAdminAiChatRequestJson
import com.example.data.isAdminAiInstantConfigured
import com.example.data.parseAdminAiSseLine
import com.example.data.selectAdminAiHistory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AdminAiStreamingTest {

    @Test
    fun endpoint_pointsAtDeployedWorker() {
        // The Cloudflare Worker is deployed, so the instant path is on and
        // the Firestore queue is only an explicit fallback.
        assertTrue(ADMIN_AI_ENDPOINT_URL.startsWith("https://"))
        assertTrue(ADMIN_AI_ENDPOINT_URL.endsWith(".workers.dev"))
        assertTrue(isAdminAiInstantConfigured)
    }

    @Test
    fun sse_parsesDeltaSuggestionDoneAndError() {
        assertEquals(
            AdminAiStreamEvent.Delta("שלום\nעולם \"AI\""),
            parseAdminAiSseLine(
                "data: {\"type\":\"delta\",\"text\":\"שלום\\nעולם \\\"AI\\\"\"}",
            ),
        )
        assertEquals(
            AdminAiStreamEvent.Suggestion("check_server", "בדיקת שרת"),
            parseAdminAiSseLine(
                "data: {\"type\":\"suggestion\",\"suggestedActionType\":\"check_server\"," +
                    "\"suggestedActionLabel\":\"בדיקת שרת\"}",
            ),
        )
        assertEquals(AdminAiStreamEvent.Done, parseAdminAiSseLine("data: {\"type\":\"done\"}"))
        assertEquals(
            AdminAiStreamEvent.Error("משהו השתבש"),
            parseAdminAiSseLine("data: {\"type\":\"error\",\"message\":\"משהו השתבש\"}"),
        )
        assertNull(parseAdminAiSseLine(": keep-alive"))
        assertNull(parseAdminAiSseLine(""))
        assertNull(parseAdminAiSseLine("data: {\"type\":\"unknown\"}"))
    }

    @Test
    fun requestJson_escapesAndCapsContext() {
        val json = buildAdminAiChatRequestJson(
            chatId = "chat_1",
            messages = listOf(
                "user" to "שאלה \"ראשונה\"",
                "assistant" to "תשובה\nשורה",
                "user" to "עוד שאלה",
            ),
            articleContext = "א".repeat(12000),
        )
        assertTrue(json.startsWith("{\"chatId\":\"chat_1\",\"messages\":["))
        assertTrue(json.contains("\\\"ראשונה\\\""))
        assertTrue(json.contains("תשובה\\nשורה"))
        // articleContext is capped at 10000 chars (the questions above
        // contain three more 'א' letters, so count the context run itself).
        assertTrue(json.contains("א".repeat(10000)))
        assertFalse(json.contains("א".repeat(10001)))
        assertFalse(json.contains("Authorization"))
    }

    @Test
    fun history_last20ExcludesBlankAndErrorEndsWithUser() {
        val messages = buildList {
            repeat(15) { i ->
                add(AdminAiChatMessage(id = "u$i", role = "user", content = "שאלה $i"))
                add(AdminAiChatMessage(id = "a$i", role = "assistant", content = "תשובה $i"))
            }
            add(AdminAiChatMessage(id = "err", role = "assistant", content = "חלקי", status = "error"))
            add(AdminAiChatMessage(id = "blank", role = "assistant", content = "  "))
            add(
                AdminAiChatMessage(
                    id = "stop",
                    role = "assistant",
                    content = "תשובה שנעצרה",
                    status = "stopped",
                ),
            )
            add(AdminAiChatMessage(id = "last", role = "user", content = "שאלה אחרונה"))
        }
        val history = selectAdminAiHistory(messages)
        assertTrue(history.size <= 20)
        assertEquals("user", history.first().first)
        assertEquals("user" to "שאלה אחרונה", history.last())
        assertFalse(history.any { it.second == "חלקי" })
        assertTrue(history.any { it.second == "תשובה שנעצרה" })
    }

    @Test
    fun httpErrors_areHebrewAndPreferServerHebrew() {
        assertTrue(adminAiHttpErrorHebrew(401).any { it in '\u0590'..'\u05FF' })
        assertTrue(adminAiHttpErrorHebrew(429).contains("עומס"))
        assertEquals("הודעת שרת בעברית", adminAiHttpErrorHebrew(502, "הודעת שרת בעברית"))
        assertFalse(adminAiHttpErrorHebrew(502, "internal boom").contains("boom"))
    }
}
