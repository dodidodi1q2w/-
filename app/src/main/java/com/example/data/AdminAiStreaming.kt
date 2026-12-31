package com.example.data

import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Instant admin-AI endpoint (Cloudflare Worker).
 *
 * After the Worker is deployed, paste its base URL between the quotes below,
 * WITHOUT a trailing "/chat" — e.g. "https://ai-pulse-admin-ai.<account>.workers.dev".
 * The app then POSTs to "$ADMIN_AI_ENDPOINT_URL/chat".
 * This is a public URL, not a secret: authentication is the signed-in admin's
 * Firebase ID token, sent only in the Authorization header and never stored
 * or logged. While this stays empty the app says the instant answer is not
 * connected yet and offers the existing Firestore queue explicitly.
 */
const val ADMIN_AI_ENDPOINT_URL: String = "https://ai-pulse-admin-ai.rwznpld76.workers.dev"

/** True only when a real https Worker base URL was pasted above. */
val isAdminAiInstantConfigured: Boolean
    get() = ADMIN_AI_ENDPOINT_URL.trim().startsWith("https://", ignoreCase = true) &&
        ADMIN_AI_ENDPOINT_URL.trim().length > "https://".length

/** One event from the Worker's SSE stream. */
sealed interface AdminAiStreamEvent {
    data class Delta(val text: String) : AdminAiStreamEvent
    data class Suggestion(
        val actionType: String,
        val actionLabel: String,
        val articleId: String? = null,
        val commentId: String? = null,
    ) : AdminAiStreamEvent
    data object Done : AdminAiStreamEvent
    data class Error(val message: String) : AdminAiStreamEvent
}

class AdminAiStreamException(
    val hebrewMessage: String,
    val httpCode: Int = 0,
) : Exception(hebrewMessage)

/** Hebrew user-facing message for a Worker HTTP error code. */
fun adminAiHttpErrorHebrew(code: Int, serverMessage: String = ""): String {
    val clean = serverMessage.trim().take(300)
    if (clean.any { it in '\u0590'..'\u05FF' }) return clean
    return when (code) {
        401 -> "ההתחברות פגה. התחברו מחדש כמנהל ונסו שוב."
        403 -> "הגישה נדחתה: עוזר ה-AI זמין למנהל המערכת בלבד."
        400 -> "הבקשה לא תקינה. נסו לנסח את השאלה מחדש."
        413 -> "השאלה או ההקשר ארוכים מדי. קצרו ונסו שוב."
        429 -> "יש עומס כרגע על שירות ה-AI. חכו רגע ונסו שוב."
        504 -> "התשובה לקחה יותר מדי זמן. אפשר לנסות שוב."
        502 -> "שירות ה-AI לא זמין כרגע. אפשר לנסות שוב בעוד רגע."
        else -> "החיבור לשירות ה-AI נכשל (קוד $code). אפשר לנסות שוב."
    }
}

/** Extracts a JSON string field, decoding the standard escapes. Pure/testable. */
internal fun extractJsonStringField(json: String, key: String): String? {
    val keyToken = "\"$key\""
    var index = json.indexOf(keyToken)
    if (index < 0) return null
    index += keyToken.length
    while (index < json.length && (json[index] == ' ' || json[index] == ':')) index++
    if (index >= json.length || json[index] != '"') return null
    index++
    val out = StringBuilder()
    while (index < json.length) {
        val ch = json[index]
        when {
            ch == '"' -> return out.toString()
            ch == '\\' && index + 1 < json.length -> {
                when (val esc = json[index + 1]) {
                    'n' -> { out.append('\n'); index += 2 }
                    'r' -> { out.append('\r'); index += 2 }
                    't' -> { out.append('\t'); index += 2 }
                    'b' -> { out.append('\b'); index += 2 }
                    'f' -> { out.append('\u000C'); index += 2 }
                    'u' -> {
                        val hex = json.substring(index + 2, minOf(index + 6, json.length))
                        val code = hex.toIntOrNull(16)
                        if (code != null && hex.length == 4) {
                            out.append(code.toChar()); index += 6
                        } else {
                            out.append(esc); index += 2
                        }
                    }
                    else -> { out.append(esc); index += 2 }
                }
            }
            else -> { out.append(ch); index++ }
        }
    }
    return out.toString()
}

/**
 * Parses one SSE line ("data: {...}"). Returns null for comments, keep-alives,
 * blank lines and unknown event types. Pure/testable.
 */
fun parseAdminAiSseLine(line: String): AdminAiStreamEvent? {
    val trimmed = line.trim()
    if (!trimmed.startsWith("data:")) return null
    val payload = trimmed.removePrefix("data:").trim()
    if (payload.isEmpty() || payload == "[DONE]") {
        return if (payload == "[DONE]") AdminAiStreamEvent.Done else null
    }
    return when (extractJsonStringField(payload, "type")) {
        "delta" -> AdminAiStreamEvent.Delta(extractJsonStringField(payload, "text").orEmpty())
        "suggestion" -> {
            val type = extractJsonStringField(payload, "suggestedActionType").orEmpty()
            val label = extractJsonStringField(payload, "suggestedActionLabel").orEmpty()
            if (type.isBlank() || label.isBlank()) null
            else AdminAiStreamEvent.Suggestion(
                actionType = type,
                actionLabel = label,
                articleId = extractJsonStringField(payload, "suggestedArticleId"),
                commentId = extractJsonStringField(payload, "suggestedCommentId"),
            )
        }
        "done" -> AdminAiStreamEvent.Done
        "error" -> AdminAiStreamEvent.Error(
            extractJsonStringField(payload, "message")
                ?.takeIf { it.isNotBlank() }
                ?: "שירות ה-AI החזיר שגיאה. אפשר לנסות שוב.",
        )
        else -> null
    }
}

internal fun jsonEscape(raw: String): String = buildString(raw.length + 16) {
    for (ch in raw) {
        when (ch) {
            '"' -> append("\\\"")
            '\\' -> append("\\\\")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            '\b' -> append("\\b")
            '\u000C' -> append("\\f")
            else -> if (ch < ' ') append("\\u%04x".format(ch.code)) else append(ch)
        }
    }
}

/**
 * Builds the Worker request body:
 * {chatId, messages:[{role,content}] (<=20, last is user), articleContext? (<=10000)}.
 * Pure/testable; contains no token.
 */
fun buildAdminAiChatRequestJson(
    chatId: String,
    messages: List<Pair<String, String>>,
    articleContext: String? = null,
): String = buildString {
    append("{\"chatId\":\"").append(jsonEscape(chatId)).append("\",\"messages\":[")
    messages.takeLast(20).forEachIndexed { index, (role, content) ->
        if (index > 0) append(',')
        append("{\"role\":\"")
            .append(if (role == "assistant") "assistant" else "user")
            .append("\",\"content\":\"")
            .append(jsonEscape(content))
            .append("\"}")
    }
    append(']')
    val context = articleContext?.trim()?.take(10000).orEmpty()
    if (context.isNotEmpty()) {
        append(",\"articleContext\":\"").append(jsonEscape(context)).append('"')
    }
    append('}')
}

/**
 * Picks the history sent to the Worker: at most the last 20 messages, blank
 * and failed (error) messages excluded, and the list trimmed so it starts
 * with a user message and ends with the latest user question. A stopped
 * partial answer is real context and is kept. Pure/testable.
 */
fun selectAdminAiHistory(
    messages: List<AdminAiChatMessage>,
    limit: Int = 20,
): List<Pair<String, String>> {
    val usable = messages.filter {
        it.content.isNotBlank() && it.status != "error" &&
            (it.role == "user" || it.role == "assistant")
    }
    val tail = usable.takeLast(limit).toMutableList()
    // Bound the request body: 20 long answers can otherwise exceed the
    // Worker payload limit and make every follow-up in the chat fail.
    while (tail.size > 1 && tail.sumOf { it.content.length } > 120_000) {
        tail.removeAt(0)
    }
    while (tail.isNotEmpty() && tail.first().role != "user") tail.removeAt(0)
    while (tail.isNotEmpty() && tail.last().role != "user") tail.removeAt(tail.lastIndex)
    return tail.map { it.role to it.content.take(if (it.role == "user") 30000 else 60000) }
}

/**
 * Streams one admin-AI answer from the Worker over HttpURLConnection (no new
 * dependency). [cancel] disconnects the socket so the stop button works even
 * while blocked reading a line. The ID token is used only for the
 * Authorization header of this single request.
 */
class AdminAiStreamClient(
    private val endpointBaseUrl: String = ADMIN_AI_ENDPOINT_URL,
) {
    @Volatile
    private var connection: HttpURLConnection? = null

    fun cancel() {
        try {
            connection?.disconnect()
        } catch (_: Exception) {
        }
    }

    suspend fun stream(
        idToken: String,
        chatId: String,
        messages: List<Pair<String, String>>,
        articleContext: String?,
        onEvent: (AdminAiStreamEvent) -> Unit,
    ) {
        withContext(Dispatchers.IO) {
            val url = URL(endpointBaseUrl.trim().trimEnd('/') + "/chat")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15_000
                readTimeout = 120_000
                doOutput = true
                setRequestProperty("Authorization", "Bearer $idToken")
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Accept", "text/event-stream")
            }
            connection = conn
            try {
                val body = buildAdminAiChatRequestJson(chatId, messages, articleContext)
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                if (code !in 200..299) {
                    val errorBody = try {
                        conn.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                            .orEmpty()
                    } catch (_: Exception) {
                        ""
                    }
                    val serverMessage = extractJsonStringField(errorBody, "error").orEmpty()
                    throw AdminAiStreamException(adminAiHttpErrorHebrew(code, serverMessage), code)
                }
                BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { reader ->
                    while (true) {
                        val line = reader.readLine() ?: break
                        parseAdminAiSseLine(line)?.let(onEvent)
                    }
                }
            } finally {
                connection = null
                try {
                    conn.disconnect()
                } catch (_: Exception) {
                }
            }
        }
    }
}
