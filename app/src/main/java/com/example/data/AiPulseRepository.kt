package com.example.data

import android.content.Context
import android.os.Build
import com.example.BuildConfig
import com.example.R
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import com.google.firebase.firestore.AggregateSource
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import java.security.MessageDigest
import java.util.UUID

const val ADMIN_EMAIL = "d0527102665@gmail.com"

/** Admin identity must match Firestore rules: exact email AND verified. */
fun FirebaseUser?.isVerifiedAdmin(): Boolean =
    this != null && isEmailVerified && email.equals(ADMIN_EMAIL, ignoreCase = true)
const val ARTICLES_PAGE_SIZE = 12
const val COMMENTS_PAGE_SIZE = 20
const val COMMENT_MAX_LENGTH = 2000
const val REPORT_DETAILS_MAX_LENGTH = 500
private val VALID_DOC_ID_REGEX = Regex("^[a-zA-Z0-9_\\-]{1,128}$")

/**
 * Details line for a comment report in the admin `article_reports` queue:
 * identifies the exact comment/author for the admin and carries a short
 * excerpt, always within the rules' 500-char details cap. Pure/testable.
 */
internal fun buildCommentReportDetails(comment: ArticleComment): String {
    val header = "דיווח על תגובה | commentId=${comment.id} | " +
        "authorUid=${comment.authorUid} | ${comment.authorName.take(60)}: "
    val excerpt = comment.text.replace(Regex("\\s+"), " ").trim()
    return (header + excerpt).take(REPORT_DETAILS_MAX_LENGTH)
}

data class ArticlesPageResult(
    val articles: List<NewsArticle>,
    val lastPublishedAtMs: Long?,
    val hasMore: Boolean,
)

enum class NewsletterSubscribeOutcome {
    /** A new pending document was created; a confirmation email will be sent. */
    CREATED_PENDING,

    /** The document already existed; nothing was created or overwritten. */
    ALREADY_REGISTERED,
}

data class NewsletterSubscribeResult(
    val outcome: NewsletterSubscribeOutcome,
    /** Device-local management token; only set when a new document was created. */
    val unsubscribeToken: String? = null,
)

/** A subscriber document as its verified owner is allowed to read it. */
data class NewsletterSubscription(
    val email: String,
    val status: String,
    val topics: List<String>,
    val digestLength: String,
    val followCompanies: List<String>,
    val followKeywords: List<String>,
)

data class CloudPreferences(
    val themeMode: String?,
    val textScale: Double?,
    val interests: List<String>,
    val followCompanies: List<String>,
    val followKeywords: List<String>,
    val updatedAtMs: Long?,
)

data class CloudReadingState(
    val readIds: List<String>,
    val hiddenIds: List<String>,
    val lastArticleId: String,
    val updatedAtMs: Long?,
)

data class CommentsPageResult(
    val comments: List<ArticleComment>,
    val lastSnapshot: DocumentSnapshot?,
    val hasMore: Boolean,
)

/**
 * Cloud repository backed by the provisioned named Firestore database (Spark free tier).
 *
 * Cost-optimized for 200+ users:
 * - Loads articles in pages of 12 with `startAfter(publishedAtMs)`.
 * - NEVER loads all historical articles at once.
 * - Client never creates/modifies/deletes `/articles`.
 * - User profiles stored in `/users/{uid}` (no passwords, no location); list is admin-only.
 */
class AiPulseRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth,
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun requireUserId(expectedUserId: String? = null): String {
        val uid = auth.currentUser?.uid
            ?: throw IllegalStateException("יש להתחבר עם Google כדי להמשיך.")
        if (expectedUserId != null) {
            check(uid == expectedUserId) { "המשתמש המחובר השתנה; הפעולה בוטלה." }
        }
        return uid
    }

    private fun sanitizeSources(sources: List<String>): List<String> =
        sources.map { it.trim().take(1000) }.filter { it.startsWith("https://", ignoreCase = true) }.distinct().take(15)

    // ---- Shared Newsroom Articles (Paginated 20 at a time, read-only) ----

    suspend fun fetchLatestArticlesPage(pageSize: Int = ARTICLES_PAGE_SIZE): Result<ArticlesPageResult> {
        val path = "articles"
        return try {
            val snap = kotlinx.coroutines.withTimeout(9000L) {
                db.collection(path)
                    .orderBy("publishedAtMs", Query.Direction.DESCENDING)
                    .limit(pageSize.toLong())
                    .get()
                    .await()
            }
            val list = snap.documents.mapNotNull { doc ->
                try {
                    doc.toObject(NewsArticle::class.java)?.copy(id = doc.id)?.sanitizedDisplayCopy()
                } catch (e: Exception) {
                    android.util.Log.w("AiPulseRepo", "Skipping malformed article document ${doc.id}", e)
                    null
                }
            }.filter { it.title.isNotBlank() && it.hasValidSourceUrl }

            val lastMs = snap.documents.lastOrNull()?.getLong("publishedAtMs")
                ?: list.lastOrNull()?.publishedAtMs
            Result.success(
                ArticlesPageResult(
                    articles = list,
                    lastPublishedAtMs = lastMs,
                    hasMore = snap.documents.size >= pageSize,
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, path)
            Result.failure(e)
        }
    }

    suspend fun fetchOlderArticlesPage(
        startAfterMs: Long,
        pageSize: Int = ARTICLES_PAGE_SIZE,
    ): Result<ArticlesPageResult> {
        val path = "articles"
        return try {
            val snap = kotlinx.coroutines.withTimeout(9000L) {
                db.collection(path)
                    .orderBy("publishedAtMs", Query.Direction.DESCENDING)
                    .startAfter(startAfterMs)
                    .limit(pageSize.toLong())
                    .get()
                    .await()
            }
            val list = snap.documents.mapNotNull { doc ->
                try {
                    doc.toObject(NewsArticle::class.java)?.copy(id = doc.id)?.sanitizedDisplayCopy()
                } catch (e: Exception) {
                    android.util.Log.w("AiPulseRepo", "Skipping malformed older article document ${doc.id}", e)
                    null
                }
            }.filter { it.title.isNotBlank() && it.hasValidSourceUrl }

            val lastMs = snap.documents.lastOrNull()?.getLong("publishedAtMs")
                ?: list.lastOrNull()?.publishedAtMs
            Result.success(
                ArticlesPageResult(
                    articles = list,
                    lastPublishedAtMs = lastMs,
                    hasMore = snap.documents.size >= pageSize,
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, path)
            Result.failure(e)
        }
    }

    suspend fun fetchArticleById(articleId: String): Result<NewsArticle?> {
        if (!VALID_DOC_ID_REGEX.matches(articleId)) return Result.success(null)
        val docPath = "articles/$articleId"
        return try {
            val snap = kotlinx.coroutines.withTimeout(8000L) {
                db.collection("articles").document(articleId).get().await()
            }
            val article = if (snap.exists()) {
                try {
                    snap.toObject(NewsArticle::class.java)?.copy(id = snap.id)?.sanitizedDisplayCopy()
                } catch (e: Exception) {
                    android.util.Log.w("AiPulseRepo", "Failed to deserialize article doc $articleId", e)
                    null
                }
            } else {
                null
            }
            Result.success(article)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, docPath)
            Result.failure(e)
        }
    }

    // ---- User Profiles & Admin Directory (no passwords, no location) ----

    suspend fun upsertUserProfile(user: FirebaseUser): Result<Unit> {
        val uid = user.uid
        val docPath = "users/$uid"
        return try {
            val email = user.email?.trim().orEmpty()
            if (email.isBlank()) return Result.success(Unit)

            val docRef = db.collection("users").document(uid)
            val existingSnap = docRef.get().await()
            val deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}".trim().take(120)
            val appVersion = BuildConfig.VERSION_NAME.take(40)
            val displayName = user.displayName?.trim().orEmpty().take(120)
            val photoUrl = user.photoUrl?.toString()?.trim().orEmpty().take(1000)

            if (existingSnap.exists()) {
                docRef.update(
                    mapOf(
                        "displayName" to displayName,
                        "email" to email,
                        "photoUrl" to photoUrl,
                        "lastSeen" to FieldValue.serverTimestamp(),
                        "deviceModel" to deviceModel,
                        "appVersion" to appVersion,
                    )
                ).await()
            } else {
                docRef.set(
                    mapOf(
                        "uid" to uid,
                        "displayName" to displayName,
                        "email" to email,
                        "photoUrl" to photoUrl,
                        "firstSeen" to FieldValue.serverTimestamp(),
                        "lastSeen" to FieldValue.serverTimestamp(),
                        "deviceModel" to deviceModel,
                        "appVersion" to appVersion,
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    suspend fun fetchAllUsersForAdmin(): Result<List<UserProfile>> {
        val path = "users"
        return try {
            if (!auth.currentUser.isVerifiedAdmin()) {
                return Result.failure(SecurityException("אין הרשאת מנהל לצפייה ברשימת המשתמשים."))
            }
            val snap = db.collection(path)
                .orderBy("lastSeen", Query.Direction.DESCENDING)
                .limit(500)
                .get()
                .await()
            val users = snap.toObjects(
                UserProfile::class.java,
                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
            )
            Result.success(users)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, path)
            Result.failure(e)
        }
    }

    suspend fun fetchServerHealthForAdmin(): Result<ServerHealth?> {
        val docPath = "meta/health"
        return try {
            if (!auth.currentUser.isVerifiedAdmin()) {
                return Result.failure(SecurityException("אין הרשאת מנהל לצפייה במצב השרת."))
            }
            val snap = db.collection("meta").document("health").get().await()
            val health = if (snap.exists()) snap.toObject(ServerHealth::class.java) else null
            Result.success(health)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteArticleForAdmin(articleId: String): Result<Unit> {
        val docPath = "articles/$articleId"
        return try {
            if (!auth.currentUser.isVerifiedAdmin()) {
                return Result.failure(SecurityException("מחיקת כתבות מותרת למנהל בלבד."))
            }
            require(VALID_DOC_ID_REGEX.matches(articleId)) { "מזהה כתבה חסר." }
            db.collection("articles").document(articleId).delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    // ---- Admin AI Assistant & Confirmed Server Actions (Firestore Queue -> GitHub Actions) ----

    fun observeAdminAiRequests(): Flow<List<AdminAiRequest>> = flow {
        val currentUser = auth.currentUser
        val uid = currentUser?.uid.orEmpty()
        val email = currentUser?.email.orEmpty()
        if (!currentUser.isVerifiedAdmin() || !VALID_DOC_ID_REGEX.matches(uid)) {
            emit(emptyList())
            return@flow
        }
        val path = "adminAiRequests"
        val collection = db.collection(path)
        val byCurrentUid = collection.whereEqualTo("adminUid", uid).limit(30).snapshots()
        val legacyByUid = collection.whereEqualTo("requestedBy", uid).limit(10).snapshots()
        val legacyByEmail = collection.whereEqualTo("requestedBy", ADMIN_EMAIL).limit(10).snapshots()
        emitAll(
            combine(byCurrentUid, legacyByUid, legacyByEmail) { current, oldUid, oldEmail ->
                (current.documents + oldUid.documents + oldEmail.documents)
                    .distinctBy { it.id }
                    .mapNotNull { doc ->
                        try {
                            doc.toObject(
                                AdminAiRequest::class.java,
                                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
                            )?.copy(id = doc.id)
                        } catch (e: Exception) {
                            android.util.Log.w("AiPulseRepo", "Skipping malformed admin AI request ${doc.id}", e)
                            null
                        }
                    }
                    .sortedByDescending { req ->
                        req.createdAt?.toDate()?.time ?: req.completedAtMs.takeIf { it > 0L } ?: 0L
                    }
                }
                .catch { error ->
                    logFlowError(error, OperationType.LIST, path, "")
                    throw error
                }
        )
    }

    fun observeAdminAiChats(): Flow<List<AdminAiChat>> = flow {
        val uid = requireAdminUidOrNull()
        if (uid == null) {
            emit(emptyList())
            return@flow
        }
        emitAll(
            db.collection("adminAiChats")
                .whereEqualTo("adminUid", uid)
                .limit(50)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        AdminAiChat::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
                    ).sortedByDescending { it.updatedAt?.toDate()?.time ?: 0L }
                }
                .catch { error ->
                    logFlowError(error, OperationType.LIST, "adminAiChats", "")
                    throw error
                }
        )
    }

    fun observeAdminAiChatMessages(chatId: String): Flow<List<AdminAiChatMessage>> = flow {
        val uid = requireAdminUidOrNull()
        if (uid == null || !VALID_DOC_ID_REGEX.matches(chatId)) {
            emit(emptyList())
            return@flow
        }
        emitAll(
            db.collection("adminAiChats").document(chatId).collection("messages")
                .orderBy("createdAt", Query.Direction.ASCENDING)
                // Newest 200, still ascending: plain limit(200) would freeze
                // the chat on its oldest messages once it grows past 200.
                .limitToLast(200)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        AdminAiChatMessage::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
                    )
                }
                .catch { error ->
                    logFlowError(error, OperationType.LIST, "adminAiChats/$chatId/messages", "")
                    throw error
                }
        )
    }

    suspend fun deleteAdminAiChat(chatId: String): Result<Unit> {
        val path = "adminAiChats/$chatId"
        return try {
            val uid = requireAdminUidOrNull()
                ?: return Result.failure(SecurityException("מחיקת שיחות מותרת למנהל בלבד."))
            require(VALID_DOC_ID_REGEX.matches(chatId)) { "מזהה השיחה אינו תקין." }
            val chatRef = db.collection("adminAiChats").document(chatId)
            val chat = chatRef.get().await()
            check(chat.exists() && chat.getString("adminUid") == uid) {
                "השיחה אינה קיימת או שאינה שייכת למנהל."
            }
            while (true) {
                val messages = chatRef.collection("messages").limit(400).get().await()
                if (messages.isEmpty) break
                val batch = db.batch()
                messages.documents.forEach { batch.delete(it.reference) }
                batch.commit().await()
                if (messages.size() < 400) break
            }
            chatRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    /** Long-term memory for the admin-only general AI chat (adminAiMemory/{uid}). */
    fun observeAdminAiMemory(): Flow<AdminAiMemory?> = flow {
        val uid = requireAdminUidOrNull()
        if (uid == null) {
            emit(null)
            return@flow
        }
        emitAll(
            db.collection("adminAiMemory").document(uid)
                .snapshots()
                .map { doc ->
                    if (!doc.exists()) {
                        null
                    } else {
                        try {
                            doc.toObject(
                                AdminAiMemory::class.java,
                                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
                            )?.copy(id = doc.id)
                        } catch (e: Exception) {
                            android.util.Log.w("AiPulseRepo", "Malformed admin AI memory", e)
                            null
                        }
                    }
                }
                .catch { error ->
                    logFlowError(error, OperationType.GET, "adminAiMemory/$uid", "")
                    throw error
                }
        )
    }

    suspend fun deleteAdminAiMemory(): Result<Unit> {
        val uid = requireAdminUidOrNull()
            ?: return Result.failure(SecurityException("מחיקת זיכרון ה-AI מותרת למנהל בלבד."))
        return try {
            db.collection("adminAiMemory").document(uid).delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, "adminAiMemory/$uid")
            Result.failure(e)
        }
    }

    suspend fun submitAdminAiQuestion(
        question: String,
        chatId: String? = null,
        article: NewsArticle? = null,
        submissionId: String = UUID.randomUUID().toString(),
    ): Result<AdminAiSubmission> {
        var docPath = "adminAiRequests"
        return try {
            val currentUser = auth.currentUser
                ?: return Result.failure(IllegalStateException("יש להתחבר כמנהל המערכת."))
            if (!currentUser.isVerifiedAdmin()) {
                return Result.failure(SecurityException("עוזר ה-AI זמין למנהל המערכת בלבד."))
            }
            require(VALID_DOC_ID_REGEX.matches(currentUser.uid)) { "מזהה מנהל אינו תקין." }
            val cleanQuestion = question.trim().take(30000)
            require(cleanQuestion.isNotEmpty()) { "השאלה ריקה." }

            // Deterministic ids: pressing "נסה שוב" for the same draft reuses the
            // same chat/message/request documents instead of creating duplicates.
            fun stableId(prefix: String, seed: String): String {
                val digest = MessageDigest.getInstance("SHA-256")
                    .digest(seed.toByteArray(Charsets.UTF_8))
                    .joinToString("") { "%02x".format(it) }
                return prefix + digest.take(32)
            }
            val isNewChat = chatId.isNullOrBlank()
            val resolvedChatId = if (isNewChat) {
                stableId("chat_", "$submissionId|chat")
            } else {
                require(VALID_DOC_ID_REGEX.matches(chatId)) { "מזהה השיחה אינו תקין." }
                chatId
            }
            val messageId = stableId("msg_", "$submissionId|message")
            val requestId = stableId("req_", "$submissionId|request")
            val chatRef = db.collection("adminAiChats").document(resolvedChatId)
            val messageRef = chatRef.collection("messages").document(messageId)
            val requestRef = db.collection("adminAiRequests").document(requestId)
            docPath = requestRef.path

            // Idempotency: if a previous attempt actually reached Firestore but
            // the response was lost, do not create a second request.
            val alreadySubmitted = runCatching { requestRef.get().await() }
                .getOrNull()
                ?.let { snap ->
                    snap.exists() &&
                        (snap.getString("adminUid") == currentUser.uid ||
                            snap.getString("requestedBy") == currentUser.uid ||
                            snap.getString("requestedBy") == ADMIN_EMAIL)
                } == true
            if (alreadySubmitted) {
                return Result.success(AdminAiSubmission(resolvedChatId, messageId, requestId))
            }

            val now = FieldValue.serverTimestamp()
            val payload = mutableMapOf<String, Any>(
                "type" to "question",
                "question" to cleanQuestion,
                "adminEmail" to ADMIN_EMAIL,
                "adminUid" to currentUser.uid,
                "status" to "pending",
                "chatId" to resolvedChatId,
                "messageId" to messageId,
                "createdAt" to now,
            )
            if (article != null) {
                val cleanArticleId = article.id.trim()
                if (VALID_DOC_ID_REGEX.matches(cleanArticleId)) {
                    payload["articleId"] = cleanArticleId
                }
                val cleanContext = buildAdminAiArticleContext(article)
                if (cleanContext.isNotEmpty()) {
                    payload["articleContext"] = cleanContext
                }
            }

            try {
                val batch = db.batch()
                if (isNewChat) {
                    batch.set(
                        chatRef,
                        mapOf(
                            "adminUid" to currentUser.uid,
                            "title" to cleanQuestion.take(120),
                            "lastMessagePreview" to cleanQuestion.take(240),
                            "createdAt" to now,
                            "updatedAt" to now,
                        ),
                    )
                } else {
                    batch.update(
                        chatRef,
                        mapOf(
                            "lastMessagePreview" to cleanQuestion.take(240),
                            "updatedAt" to now,
                        ),
                    )
                }
                batch.set(
                    messageRef,
                    mapOf(
                        "role" to "user",
                        "content" to cleanQuestion,
                        "status" to "pending",
                        "errorMessage" to "",
                        "requestId" to requestId,
                        "createdAt" to now,
                        "updatedAt" to now,
                    ),
                )
                batch.set(requestRef, payload)
                batch.commit().await()
                Result.success(AdminAiSubmission(resolvedChatId, messageId, requestId))
            } catch (batchError: FirebaseFirestoreException) {
                if (batchError.code != FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                    throw batchError
                }
                // Production rules on the named database may predate the chat-history
                // collections. The batch is atomic, so one denied collection used to
                // block the whole question. Fall back to the request queue alone:
                // current schema first, then the legacy prompt schema the server
                // still processes. Same requestId keeps retries duplicate-free.
                android.util.Log.w(
                    "AiPulseRepo",
                    "Admin AI history batch denied; retrying request-only. " +
                        "Publish firestore.rules to the named AI Pulse database for history.",
                    batchError,
                )
                val requestOnly = payload.toMutableMap().apply {
                    remove("chatId")
                    remove("messageId")
                }
                try {
                    requestRef.set(requestOnly).await()
                } catch (requestError: FirebaseFirestoreException) {
                    if (requestError.code != FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                        throw requestError
                    }
                    requestRef.set(
                        mapOf(
                            "prompt" to cleanQuestion,
                            "status" to "pending",
                            "requestedBy" to currentUser.uid,
                            "createdAt" to FieldValue.serverTimestamp(),
                        ),
                    ).await()
                }
                Result.success(
                    AdminAiSubmission(
                        chatId = "",
                        messageId = "",
                        requestId = requestId,
                        usedRequestOnlyFallback = true,
                    ),
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    /** Article context sent to the admin AI, capped at the Worker limit. */
    fun buildAdminAiArticleContext(article: NewsArticle): String = buildString {
        appendLine("כותרת: ${article.title.trim()}")
        if (article.sourceName.isNotBlank()) appendLine("מקור: ${article.sourceName.trim()}")
        if (article.summary.isNotBlank()) appendLine("תקציר: ${article.summary.trim()}")
        if (article.bodyMarkdown.isNotBlank()) appendLine(article.bodyMarkdown.trim().take(8000))
    }.trim().take(10000)

    private fun stableAdminAiId(prefix: String, seed: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(seed.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return prefix + digest.take(32)
    }

    /**
     * Fresh Firebase ID token for the instant Worker call. Admin only; the
     * token is returned to the caller for one Authorization header and is
     * never logged or stored here.
     */
    suspend fun adminAiIdToken(forceRefresh: Boolean = false): String? {
        val user = auth.currentUser ?: return null
        if (!user.isVerifiedAdmin()) return null
        return try {
            user.getIdToken(forceRefresh).await()?.token?.takeIf { it.isNotBlank() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Builds the instant-question preparation LOCALLY, with no Firestore
     * read or write, so the Cloudflare stream can start immediately.
     * History comes from the messages already observed in the UI and the
     * article context from the article / the selected chat's saved context.
     * Ids are the same deterministic ids [prepareAdminAiStreamQuestion]
     * derives from [submissionId], so persisting history after the answer
     * lands in exactly this chat/message instead of duplicating it.
     * Pure and synchronous; safe to call before any network work.
     */
    fun buildLocalAdminAiPreparation(
        question: String,
        chatId: String? = null,
        article: NewsArticle? = null,
        submissionId: String,
        existingUserMessage: AdminAiChatMessage? = null,
        localHistory: List<AdminAiChatMessage> = emptyList(),
        savedArticleId: String = "",
        savedArticleContext: String = "",
    ): AdminAiStreamPreparation {
        val cleanQuestion = question.trim().take(30000)
        val resolvedChatId = chatId?.takeIf {
            it.isNotBlank() && VALID_DOC_ID_REGEX.matches(it)
        } ?: stableAdminAiId("chat_", "$submissionId|chat")
        val userMessageId = existingUserMessage?.id?.takeIf {
            VALID_DOC_ID_REGEX.matches(it)
        } ?: stableAdminAiId("msg_", "$submissionId|message")
        val requestId = existingUserMessage?.requestId?.takeIf { it.isNotBlank() }
            ?: stableAdminAiId("req_", "$submissionId|request")
        val userMessage = existingUserMessage?.copy(content = cleanQuestion)
            ?: AdminAiChatMessage(
                id = userMessageId,
                role = "user",
                content = cleanQuestion,
                status = "done",
                requestId = requestId,
            )
        val history = if (existingUserMessage != null) {
            // Retry: context is everything up to and including that message.
            if (localHistory.any { it.id == userMessageId }) {
                localHistory.takeWhile { it.id != userMessageId } + userMessage
            } else {
                listOf(userMessage)
            }
        } else {
            localHistory.filterNot { it.id == userMessageId } + userMessage
        }
        return AdminAiStreamPreparation(
            chatId = resolvedChatId,
            userMessageId = userMessageId,
            requestId = requestId,
            history = history,
            articleId = article?.id?.trim()
                ?.takeIf { VALID_DOC_ID_REGEX.matches(it) }
                ?: savedArticleId,
            articleContext = article?.let { buildAdminAiArticleContext(it) }
                ?.takeIf { it.isNotEmpty() }
                ?: savedArticleContext.take(10000),
        )
    }

    /**
     * Persists one instant question's history WITHOUT creating an
     * adminAiRequests queue document: ensures the chat document (title from
     * the first question, article context saved on the chat) and saves the
     * user message with status=done. The instant path calls this only AFTER
     * the Cloudflare answer, so Firestore latency/quota can never delay or
     * block the reply; the returned history is then unused by the caller.
     * Deterministic ids from [submissionId] make a retry of the same draft
     * reuse the same chat/user message instead of duplicating it. When
     * [existingUserMessage] is given (retry), that exact message is reused
     * and history is everything up to and including it.
     */
    suspend fun prepareAdminAiStreamQuestion(
        question: String,
        chatId: String? = null,
        article: NewsArticle? = null,
        submissionId: String = UUID.randomUUID().toString(),
        existingUserMessage: AdminAiChatMessage? = null,
    ): Result<AdminAiStreamPreparation> {
        var docPath = "adminAiChats"
        return try {
            val currentUser = auth.currentUser
                ?: return Result.failure(IllegalStateException("יש להתחבר כמנהל המערכת."))
            if (!currentUser.isVerifiedAdmin()) {
                return Result.failure(SecurityException("עוזר ה-AI זמין למנהל המערכת בלבד."))
            }
            require(VALID_DOC_ID_REGEX.matches(currentUser.uid)) { "מזהה מנהל אינו תקין." }
            val cleanQuestion = question.trim().take(30000)
            require(cleanQuestion.isNotEmpty()) { "השאלה ריקה." }

            val resolvedChatId = when {
                !chatId.isNullOrBlank() -> {
                    require(VALID_DOC_ID_REGEX.matches(chatId)) { "מזהה השיחה אינו תקין." }
                    chatId
                }
                else -> stableAdminAiId("chat_", "$submissionId|chat")
            }
            val userMessageId = existingUserMessage?.id?.takeIf {
                VALID_DOC_ID_REGEX.matches(it)
            } ?: stableAdminAiId("msg_", "$submissionId|message")
            val requestId = existingUserMessage?.requestId?.takeIf { it.isNotBlank() }
                ?: stableAdminAiId("req_", "$submissionId|request")
            val chatRef = db.collection("adminAiChats").document(resolvedChatId)
            val messageRef = chatRef.collection("messages").document(userMessageId)
            docPath = messageRef.path

            val chatSnap = chatRef.get().await()
            val chatExists = chatSnap.exists()
            if (chatExists) {
                check(chatSnap.getString("adminUid") == currentUser.uid) {
                    "השיחה אינה שייכת למנהל."
                }
            }
            val messageExists = messageRef.get().await().exists()

            val articleId = article?.id?.trim()
                ?.takeIf { VALID_DOC_ID_REGEX.matches(it) }
                ?: chatSnap.getString("articleId").orEmpty()
            val articleTitle = article?.title?.trim()?.take(300)
                ?: chatSnap.getString("articleTitle").orEmpty()
            val articleContext = article?.let { buildAdminAiArticleContext(it) }
                ?.takeIf { it.isNotEmpty() }
                ?: chatSnap.getString("articleContext").orEmpty().take(10000)

            val now = FieldValue.serverTimestamp()
            val batch = db.batch()
            if (!chatExists) {
                val chatPayload = mutableMapOf<String, Any>(
                    "adminUid" to currentUser.uid,
                    // Title comes from the first question of the chat.
                    "title" to cleanQuestion.take(120),
                    "lastMessagePreview" to cleanQuestion.take(240),
                    "createdAt" to now,
                    "updatedAt" to now,
                )
                if (articleId.isNotEmpty()) chatPayload["articleId"] = articleId
                if (articleTitle.isNotEmpty()) chatPayload["articleTitle"] = articleTitle
                if (articleContext.isNotEmpty()) chatPayload["articleContext"] = articleContext
                batch.set(chatRef, chatPayload)
            } else {
                val chatUpdate = mutableMapOf<String, Any>(
                    "lastMessagePreview" to cleanQuestion.take(240),
                    "updatedAt" to now,
                )
                if (article != null) {
                    if (articleId.isNotEmpty()) chatUpdate["articleId"] = articleId
                    if (articleTitle.isNotEmpty()) chatUpdate["articleTitle"] = articleTitle
                    if (articleContext.isNotEmpty()) {
                        chatUpdate["articleContext"] = articleContext
                    }
                }
                batch.update(chatRef, chatUpdate)
            }
            if (!messageExists) {
                batch.set(
                    messageRef,
                    mapOf(
                        "role" to "user",
                        "content" to cleanQuestion,
                        "status" to "done",
                        "errorMessage" to "",
                        "requestId" to requestId,
                        "createdAt" to now,
                        "updatedAt" to now,
                    ),
                )
            }
            batch.commit().await()

            // History: last messages of this chat, with the (possibly reused)
            // user question forced last so the Worker always ends on "user".
            val stored = chatRef.collection("messages")
                .orderBy("createdAt", Query.Direction.ASCENDING)
                .limitToLast(24)
                .get().await()
                .toObjects(
                    AdminAiChatMessage::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
                )
            val userMessage = stored.firstOrNull { it.id == userMessageId }
                ?: AdminAiChatMessage(
                    id = userMessageId,
                    role = "user",
                    content = cleanQuestion,
                    status = "done",
                    requestId = requestId,
                )
            val history = if (existingUserMessage != null) {
                if (stored.any { it.id == userMessageId }) {
                    stored.takeWhile { it.id != userMessageId } + userMessage
                } else {
                    listOf(userMessage)
                }
            } else {
                stored.filterNot { it.id == userMessageId } + userMessage
            }
            Result.success(
                AdminAiStreamPreparation(
                    chatId = resolvedChatId,
                    userMessageId = userMessageId,
                    requestId = requestId,
                    history = history,
                    articleId = articleId,
                    articleContext = articleContext,
                ),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    /**
     * Saves the assistant side of one instant answer as a NEW message document
     * (message update is forbidden by the rules): status done | stopped |
     * error, partial content kept, errorMessage capped at 500. A retry after
     * an error/stop creates another assistant document with the same
     * requestId; the user message is never duplicated.
     */
    suspend fun saveAdminAiAssistantMessage(
        chatId: String,
        requestId: String,
        content: String,
        status: String,
        errorMessage: String = "",
    ): Result<String> {
        var docPath = "adminAiChats/$chatId/messages"
        return try {
            val uid = requireAdminUidOrNull()
                ?: return Result.failure(SecurityException("עוזר ה-AI זמין למנהל המערכת בלבד."))
            require(VALID_DOC_ID_REGEX.matches(chatId)) { "מזהה השיחה אינו תקין." }
            require(status in setOf("done", "stopped", "error")) { "מצב הודעה אינו תקין." }
            val chatRef = db.collection("adminAiChats").document(chatId)
            val chatSnap = chatRef.get().await()
            check(chatSnap.exists() && chatSnap.getString("adminUid") == uid) {
                "השיחה אינה קיימת או שאינה שייכת למנהל."
            }
            val messageRef = chatRef.collection("messages").document()
            docPath = messageRef.path
            val cleanError = errorMessage.trim().take(500)
            // Rules require non-empty content; an error/stop before the first
            // token must still be saveable instead of failing the whole batch.
            val cleanContent = content.take(60000).ifBlank {
                cleanError.ifBlank {
                    if (status == "stopped") "התשובה נעצרה לפני שהתקבל טקסט."
                    else "התשובה לא התקבלה. אפשר לנסות שוב."
                }
            }
            val cleanRequestId = requestId.takeIf { VALID_DOC_ID_REGEX.matches(it) }
                ?: stableAdminAiId("req_", "$chatId|$requestId")
            val now = FieldValue.serverTimestamp()
            val batch = db.batch()
            batch.set(
                messageRef,
                mapOf(
                    "role" to "assistant",
                    "content" to cleanContent,
                    "status" to status,
                    "errorMessage" to cleanError,
                    "requestId" to cleanRequestId,
                    "createdAt" to now,
                    "updatedAt" to now,
                ),
            )
            batch.update(
                chatRef,
                mapOf(
                    "lastMessagePreview" to cleanContent.ifBlank { cleanError }.take(240),
                    "updatedAt" to now,
                ),
            )
            batch.commit().await()
            Result.success(messageRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    private fun requireAdminUidOrNull(): String? {
        val currentUser = auth.currentUser ?: return null
        return currentUser.uid.takeIf {
            currentUser.isVerifiedAdmin() &&
                VALID_DOC_ID_REGEX.matches(it)
        }
    }

    suspend fun submitConfirmedAdminAction(
        actionType: String,
        actionLabel: String,
        articleId: String? = null,
        commentId: String? = null,
    ): Result<String> {
        var docPath = "adminAiRequests"
        return try {
            val currentUser = auth.currentUser
                ?: return Result.failure(IllegalStateException("יש להתחבר כמנהל המערכת."))
            if (!currentUser.isVerifiedAdmin()) {
                return Result.failure(SecurityException("פעולת ניהול זמינה למנהל בלבד."))
            }
            require(VALID_DOC_ID_REGEX.matches(currentUser.uid)) { "מזהה מנהל אינו תקין." }
            val allowedActions = setOf(
                "delete_article",
                "delete_comment",
                "pause_notifications",
                "check_server",
                "trigger_scan",
            )
            require(actionType in allowedActions) { "סוג פעולה אינו נתמך." }
            val safeLabel = actionLabel.trim().ifBlank { actionType }.take(160)

            val docRef = db.collection("adminAiRequests").document()
            docPath = docRef.path
            val payload = mutableMapOf<String, Any>(
                "type" to "action",
                "question" to safeLabel,
                "adminEmail" to ADMIN_EMAIL,
                "adminUid" to currentUser.uid,
                "status" to "pending",
                "approved" to true,
                "actionType" to actionType,
                "actionLabel" to safeLabel,
                "createdAt" to FieldValue.serverTimestamp(),
            )
            val cleanArticleId = articleId?.trim().orEmpty()
            if (cleanArticleId.isNotEmpty() && VALID_DOC_ID_REGEX.matches(cleanArticleId)) {
                payload["articleId"] = cleanArticleId
            }
            val cleanCommentId = commentId?.trim().orEmpty()
            if (cleanCommentId.isNotEmpty() && VALID_DOC_ID_REGEX.matches(cleanCommentId)) {
                payload["commentId"] = cleanCommentId
            }

            docRef.set(payload).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    // ---- Open Article Comments (NO content moderation; technical limits only) ----

    suspend fun fetchCommentsPage(
        articleId: String,
        startAfter: DocumentSnapshot? = null,
        pageSize: Int = COMMENTS_PAGE_SIZE,
    ): Result<CommentsPageResult> {
        if (!VALID_DOC_ID_REGEX.matches(articleId)) {
            return Result.failure(IllegalArgumentException("מזהה כתבה אינו תקין."))
        }
        val path = "articles/$articleId/comments"
        return try {
            var query: Query = db.collection("articles")
                .document(articleId)
                .collection("comments")
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .limit(pageSize.toLong())
            if (startAfter != null) {
                query = query.startAfter(startAfter)
            }
            val snap = query.get().await()
            val list = snap.toObjects(
                ArticleComment::class.java,
                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
            ).filter { it.text.isNotBlank() && (auth.currentUser.isVerifiedAdmin() || it.status != "hidden") }
            Result.success(
                CommentsPageResult(
                    comments = list,
                    lastSnapshot = snap.documents.lastOrNull(),
                    hasMore = snap.documents.size >= pageSize,
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, path)
            Result.failure(e)
        }
    }

    suspend fun fetchCommentsCount(articleId: String): Int? {
        if (!VALID_DOC_ID_REGEX.matches(articleId)) return null
        return try {
            val snap = db.collection("articles")
                .document(articleId)
                .collection("comments")
                .count()
                .get(AggregateSource.SERVER)
                .await()
            snap.count.toInt()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    suspend fun postComment(articleId: String, rawText: String): Result<ArticleComment> {
        var docPath = "articles/$articleId/comments"
        return try {
            require(VALID_DOC_ID_REGEX.matches(articleId)) { "מזהה כתבה אינו תקין." }
            val user = auth.currentUser
                ?: throw IllegalStateException("יש להתחבר עם Google כדי להגיב.")
            val trimmed = rawText.trim()
            require(trimmed.isNotEmpty()) { "התגובה ריקה." }
            require(trimmed.length <= COMMENT_MAX_LENGTH) { "אורך התגובה המרבי הוא $COMMENT_MAX_LENGTH תווים." }

            val displayName = user.displayName?.trim().takeUnless { it.isNullOrBlank() }
                ?: user.email?.substringBefore("@")?.take(40)
                ?: "קורא"
            val photoUrl = user.photoUrl?.toString()?.trim().orEmpty().take(1000)

            val docRef = db.collection("articles")
                .document(articleId)
                .collection("comments")
                .document()
            docPath = docRef.path

            val payload = mutableMapOf<String, Any>(
                "articleId" to articleId,
                "authorUid" to user.uid,
                "authorName" to displayName.take(120),
                "text" to trimmed,
                "createdAt" to FieldValue.serverTimestamp(),
                "status" to "visible",
            )
            if (photoUrl.isNotEmpty()) {
                payload["authorPhotoUrl"] = photoUrl
            }
            docRef.set(payload).await()

            Result.success(
                ArticleComment(
                    id = docRef.id,
                    articleId = articleId,
                    authorUid = user.uid,
                    authorName = displayName.take(120),
                    authorPhotoUrl = photoUrl,
                    text = trimmed,
                    createdAt = Timestamp.now(),
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteComment(articleId: String, commentId: String): Result<Unit> {
        val docPath = "articles/$articleId/comments/$commentId"
        return try {
            requireUserId()
            require(VALID_DOC_ID_REGEX.matches(articleId)) { "מזהה כתבה אינו תקין." }
            require(VALID_DOC_ID_REGEX.matches(commentId)) { "מזהה תגובה חסר." }
            db.collection("articles")
                .document(articleId)
                .collection("comments")
                .document(commentId)
                .delete()
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    suspend fun setCommentHidden(articleId: String, commentId: String, hidden: Boolean): Result<Unit> {
        val docPath = "articles/$articleId/comments/$commentId"
        return try {
            require(auth.currentUser.isVerifiedAdmin()) { "רק מנהל יכול להסתיר או לשחזר תגובה." }
            require(VALID_DOC_ID_REGEX.matches(articleId)) { "מזהה כתבה אינו תקין." }
            require(VALID_DOC_ID_REGEX.matches(commentId)) { "מזהה תגובה חסר." }
            db.collection("articles").document(articleId).collection("comments").document(commentId)
                .update(mapOf("status" to if (hidden) "hidden" else "visible", "moderatedAt" to FieldValue.serverTimestamp()))
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { handleFirestoreError(e, OperationType.UPDATE, docPath); Result.failure(e) }
    }

    suspend fun setAuthorBlocked(authorUid: String, blocked: Boolean): Result<Unit> {
        val docPath = "blockedUsers/$authorUid"
        return try {
            require(auth.currentUser.isVerifiedAdmin()) { "רק מנהל יכול לחסום מגיב." }
            require(VALID_DOC_ID_REGEX.matches(authorUid)) { "מזהה מגיב אינו תקין." }
            val ref = db.collection("blockedUsers").document(authorUid)
            if (blocked) ref.set(mapOf("reason" to "comment_moderation", "createdAt" to FieldValue.serverTimestamp())).await()
            else ref.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { handleFirestoreError(e, OperationType.UPDATE, docPath); Result.failure(e) }
    }

    // ---- Privacy-Preserving Article Mistake Reports ----

    suspend fun submitArticleReport(
        article: NewsArticle,
        reason: ArticleReportReason,
        rawDetails: String,
    ): Result<Unit> {
        var docPath = "article_reports"
        return try {
            val user = auth.currentUser
                ?: throw IllegalStateException("יש להתחבר עם Google כדי לשלוח דיווח.")
            val cleanArticleId = article.id.trim()
            require(VALID_DOC_ID_REGEX.matches(cleanArticleId)) {
                "לא ניתן לדווח על כתבה ללא מזהה תקין."
            }
            val cleanTitle = article.title.trim().take(200)
            require(cleanTitle.isNotEmpty()) { "כותרת הכתבה חסרה." }
            val cleanDetails = rawDetails.trim().take(REPORT_DETAILS_MAX_LENGTH)

            val docRef = db.collection("article_reports").document()
            docPath = docRef.path
            val payload = mutableMapOf<String, Any>(
                "articleId" to cleanArticleId,
                "articleTitle" to cleanTitle,
                "reason" to reason.id,
                "reporterUid" to user.uid,
                "status" to "open",
                "createdAt" to FieldValue.serverTimestamp(),
            )
            if (cleanDetails.isNotEmpty()) {
                payload["details"] = cleanDetails
            }
            docRef.set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    /**
     * Reports a reader comment to the admin queue. Reuses the existing
     * `article_reports` collection and its exact rules shape (reason=other,
     * details <= 500) because there is no comment-report collection and the
     * rules forbid comment updates (no hidden/status field) and have no
     * blockedUsers collection — hide/block cannot be enforced from the app
     * alone. The comment itself stays visible (open comments, no
     * pre-approval); the admin reviews the report and can delete the
     * comment, which the rules already allow for the verified admin.
     */
    suspend fun submitCommentReport(
        article: NewsArticle,
        comment: ArticleComment,
    ): Result<Unit> {
        var docPath = "article_reports"
        return try {
            val user = auth.currentUser
                ?: throw IllegalStateException("יש להתחבר עם Google כדי לשלוח דיווח.")
            require(VALID_DOC_ID_REGEX.matches(article.id.trim())) {
                "לא ניתן לדווח על תגובה בכתבה ללא מזהה תקין."
            }
            require(VALID_DOC_ID_REGEX.matches(comment.id)) { "מזהה תגובה חסר." }
            require(comment.authorUid != user.uid) {
                "אפשר למחוק את התגובה שלכם במקום לדווח עליה."
            }
            val cleanTitle = article.title.trim().take(200)
            require(cleanTitle.isNotEmpty()) { "כותרת הכתבה חסרה." }
            val docRef = db.collection("article_reports").document()
            docPath = docRef.path
            docRef.set(
                mapOf(
                    "articleId" to article.id.trim(),
                    "articleTitle" to cleanTitle,
                    "reason" to ArticleReportReason.OTHER.id,
                    "details" to buildCommentReportDetails(comment),
                    "reporterUid" to user.uid,
                    "status" to "open",
                    "createdAt" to FieldValue.serverTimestamp(),
                ),
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun fetchArticleReportsForAdmin(): Result<List<ArticleReport>> {
        val path = "article_reports"
        return try {
            if (!auth.currentUser.isVerifiedAdmin()) {
                return Result.failure(SecurityException("אין הרשאת מנהל לצפייה בדיווחי טעויות."))
            }
            val snap = db.collection(path)
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .limit(50)
                .get()
                .await()
            val list = snap.toObjects(
                ArticleReport::class.java,
                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
            ).toMutableList()
            // Website/guest reports live in adminReports; show one admin queue.
            runCatching {
                val webSnap = db.collection("adminReports")
                    .orderBy("createdAt", Query.Direction.DESCENDING)
                    .limit(50)
                    .get()
                    .await()
                webSnap.documents.forEach { doc ->
                    list += ArticleReport(
                        id = "web:" + doc.id,
                        articleId = doc.getString("articleId").orEmpty(),
                        articleTitle = doc.getString("url").orEmpty().take(200).ifBlank { "דיווח מהאתר" },
                        reason = doc.getString("type").orEmpty().ifBlank { "other" },
                        details = listOfNotNull(
                            doc.getString("details"),
                            doc.getString("commentId")?.let { "commentId=$it" },
                            doc.getString("requested")?.let { "requested=$it" },
                        ).joinToString(" | ").take(1000),
                        status = if (doc.getString("status") == "resolved") "resolved" else "open",
                        createdAt = doc.getTimestamp("createdAt"),
                    )
                }
            }
            Result.success(list.sortedByDescending { it.createdAt?.seconds ?: 0L })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, path)
            Result.failure(e)
        }
    }

    suspend fun updateArticleReportStatusForAdmin(
        reportId: String,
        resolved: Boolean,
    ): Result<Unit> {
        val docPath = "article_reports/$reportId"
        return try {
            if (!auth.currentUser.isVerifiedAdmin()) {
                return Result.failure(SecurityException("עדכון דיווחים מותר למנהל בלבד."))
            }
            val isWeb = reportId.startsWith("web:")
            val cleanId = reportId.removePrefix("web:")
            require(VALID_DOC_ID_REGEX.matches(cleanId)) { "מזהה דיווח חסר." }
            db.collection(if (isWeb) "adminReports" else "article_reports")
                .document(cleanId)
                .update("status", if (resolved) "resolved" else if (isWeb) "reported" else "open")
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteArticleReportForAdmin(reportId: String): Result<Unit> {
        val docPath = "article_reports/$reportId"
        return try {
            if (!auth.currentUser.isVerifiedAdmin()) {
                return Result.failure(SecurityException("מחיקת דיווחים מותרת למנהל בלבד."))
            }
            val isWeb = reportId.startsWith("web:")
            val cleanId = reportId.removePrefix("web:")
            require(VALID_DOC_ID_REGEX.matches(cleanId)) { "מזהה דיווח חסר." }
            db.collection(if (isWeb) "adminReports" else "article_reports").document(cleanId).delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    // ---- Favorites ----

    fun observeFavorites(userId: String): Flow<List<FavoriteItem>> = flow {
        val path = "users/$userId/favorites"
        emitAll(
            db.collection("users").document(userId).collection("favorites")
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .limit(100)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        FavoriteItem::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedByDescending { it.createdAt ?: Timestamp(0, 0) }
                }
                .catch { error ->
                    logFlowError(error, OperationType.LIST, path, userId)
                    throw error
                }
        )
    }

    suspend fun saveFavorite(
        userId: String,
        title: String,
        content: String,
        section: String,
        sources: List<String>,
    ): Result<String> {
        var docPath = "users/$userId/favorites"
        return try {
            val uid = requireUserId(userId)
            val safeTitle = title.trim().ifBlank { "כתבה שמורה" }.take(160)
            val safeContent = content.trim().take(24000)
            require(safeContent.isNotEmpty()) { "לא ניתן לשמור כתבה ריקה" }
            val safeSection = section.trim().ifBlank { "ai" }.take(60)
            val docRef = db.collection("users").document(uid).collection("favorites").document()
            docPath = docRef.path
            val payload = mapOf(
                "userId" to uid,
                "title" to safeTitle,
                "content" to safeContent,
                "section" to safeSection,
                "sources" to sanitizeSources(sources),
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp(),
            )
            docRef.set(payload).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteFavorite(userId: String, favoriteId: String): Result<Unit> {
        val docPath = "users/$userId/favorites/$favoriteId"
        return try {
            val uid = requireUserId(userId)
            require(favoriteId.isNotBlank()) { "מזהה כתבה שמורה חסר" }
            db.collection("users").document(uid).collection("favorites")
                .document(favoriteId)
                .delete()
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    // ---- Thursday newsletter (guests and signed-in users) ----
    // Schema is shared exactly with the website: collection
    // `newsletterSubscribers`, doc id = SHA-256 hex of normalized email.
    // A new signup is `pending` until the reader confirms from the email
    // link (confirmation happens on the website only). The client never
    // lists subscribers and never overwrites an existing document: a plain
    // set() on an existing doc is an *update* under Firestore rules, so a
    // create-only rule rejects it with PERMISSION_DENIED, which we surface
    // as "already registered" without exposing or replacing stored data.
    // Management updates (unsubscribe / resubscribe / resend / preferences)
    // carry `unsubscribeTokenAttempt` as '<token>:<fresh nonce>'; rules
    // accept them with the correct token prefix (and a nonce different from
    // the stored attempt) or from the verified Google owner of the email.

    suspend fun subscribeNewsletter(
        rawEmail: String,
        topics: Collection<String> = DEFAULT_NEWSLETTER_TOPICS,
        digestLength: String = DEFAULT_DIGEST_LENGTH,
        followCompanies: Collection<String> = emptyList(),
        followKeywords: Collection<String> = emptyList(),
    ): Result<NewsletterSubscribeResult> {
        val email = normalizeNewsletterEmail(rawEmail)
        if (!isValidNewsletterEmail(email)) {
            return Result.failure(IllegalArgumentException("כתובת המייל אינה תקינה."))
        }
        val docRef = db.collection("newsletterSubscribers")
            .document(newsletterDocumentId(email))
        val unsubscribeToken = UUID.randomUUID().toString()
        return try {
            val now = FieldValue.serverTimestamp()
            docRef.set(
                mapOf<String, Any?>(
                    "email" to email,
                    "status" to "pending",
                    "consent" to true,
                    "consentAt" to now,
                    "createdAt" to now,
                    "updatedAt" to now,
                    "source" to "app",
                    "locale" to "he",
                    "frequency" to "weekly-thursday",
                    "unsubscribeToken" to unsubscribeToken,
                    "confirmationToken" to UUID.randomUUID().toString(),
                    "confirmationSentAt" to null,
                    "confirmedAt" to null,
                    "welcomeSentAt" to null,
                    "confirmationRequestedAt" to now,
                    "topics" to sanitizeNewsletterTopics(topics),
                    "digestLength" to sanitizeDigestLength(digestLength),
                    "followCompanies" to sanitizeFollowCompanies(followCompanies),
                    "followKeywords" to sanitizeFollowKeywords(followKeywords),
                )
            ).await()
            Result.success(
                NewsletterSubscribeResult(
                    outcome = NewsletterSubscribeOutcome.CREATED_PENDING,
                    unsubscribeToken = unsubscribeToken,
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: FirebaseFirestoreException) {
            if (e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED ||
                e.code == FirebaseFirestoreException.Code.ALREADY_EXISTS
            ) {
                Result.success(
                    NewsletterSubscribeResult(NewsletterSubscribeOutcome.ALREADY_REGISTERED)
                )
            } else {
                android.util.Log.w("AiPulseRepo", "Newsletter subscribe failed: ${e.code}")
                Result.failure(e)
            }
        } catch (e: Exception) {
            android.util.Log.w("AiPulseRepo", "Newsletter subscribe failed", e)
            Result.failure(e)
        }
    }

    private fun newsletterDocRef(email: String) =
        db.collection("newsletterSubscribers").document(newsletterDocumentId(email))

    private fun stringListField(data: Map<String, Any?>?, key: String): List<String> =
        (data?.get(key) as? List<*>)?.filterIsInstance<String>().orEmpty()

    /**
     * Reads the signed-in verified owner's own subscriber document.
     * Returns null when no document exists for that email. Callers must only
     * use this for the current user's own verified email; rules allow get
     * for the owner only and never list.
     */
    suspend fun fetchOwnNewsletterSubscription(): Result<NewsletterSubscription?> {
        val user = auth.currentUser
        val email = user?.email?.let { normalizeNewsletterEmail(it) }
        if (user == null || email.isNullOrBlank() || !user.isEmailVerified) {
            return Result.failure(
                IllegalStateException("אין חשבון Google מאומת מחובר.")
            )
        }
        return try {
            val snap = newsletterDocRef(email).get().await()
            if (!snap.exists()) {
                Result.success(null)
            } else {
                val data = snap.data
                Result.success(
                    NewsletterSubscription(
                        email = (data?.get("email") as? String)
                            ?.let { normalizeNewsletterEmail(it) } ?: email,
                        status = (data?.get("status") as? String)
                            ?.takeIf { it in setOf("pending", "subscribed", "unsubscribed") }
                            ?: "pending",
                        topics = sanitizeNewsletterTopics(stringListField(data, "topics")),
                        digestLength = sanitizeDigestLength(data?.get("digestLength") as? String),
                        followCompanies = sanitizeFollowCompanies(
                            stringListField(data, "followCompanies")
                        ),
                        followKeywords = sanitizeFollowKeywords(
                            stringListField(data, "followKeywords")
                        ),
                    )
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: FirebaseFirestoreException) {
            // Rules deny get() on a non-existent subscriber doc (resource is
            // null and ownership cannot be proven), so PERMISSION_DENIED here
            // is how "not registered" surfaces for the verified owner.
            if (e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                Result.success(null)
            } else {
                android.util.Log.w("AiPulseRepo", "Newsletter own-doc fetch failed", e)
                Result.failure(e)
            }
        } catch (e: Exception) {
            android.util.Log.w("AiPulseRepo", "Newsletter own-doc fetch failed", e)
            Result.failure(e)
        }
    }

    private suspend fun updateNewsletterDoc(
        email: String,
        fields: Map<String, Any?>,
    ): Result<Unit> {
        val normalized = normalizeNewsletterEmail(email)
        if (!isValidNewsletterEmail(normalized)) {
            return Result.failure(IllegalArgumentException("כתובת המייל אינה תקינה."))
        }
        // Proof format: '<unsubscribeToken>:<fresh random nonce>'. The nonce
        // is generated per request and never stored on the device, so an old
        // attempt value left in the document proves nothing on its own.
        // Blank stays blank: that path relies on the verified-owner rule.
        val proofFields = fields.toMutableMap()
        val attempt = proofFields["unsubscribeTokenAttempt"] as? String
        if (!attempt.isNullOrBlank()) {
            proofFields["unsubscribeTokenAttempt"] = "$attempt:${UUID.randomUUID()}"
        }
        return try {
            newsletterDocRef(normalized).update(proofFields).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Never log the token attempt or the document contents.
            val code = (e as? FirebaseFirestoreException)?.code
            android.util.Log.w("AiPulseRepo", "Newsletter update failed: $code")
            Result.failure(e)
        }
    }

    suspend fun unsubscribeNewsletter(
        email: String,
        unsubscribeTokenAttempt: String?,
    ): Result<Unit> = updateNewsletterDoc(
        email,
        mapOf(
            "status" to "unsubscribed",
            "updatedAt" to FieldValue.serverTimestamp(),
            "unsubscribeTokenAttempt" to unsubscribeTokenAttempt.orEmpty(),
        ),
    )

    /** Re-subscribing an unsubscribed address, with fresh explicit consent. */
    suspend fun resubscribeNewsletter(
        email: String,
        unsubscribeTokenAttempt: String?,
    ): Result<Unit> {
        val now = FieldValue.serverTimestamp()
        return updateNewsletterDoc(
            email,
            mapOf(
                "status" to "subscribed",
                "consent" to true,
                "consentAt" to now,
                "confirmedAt" to now,
                "updatedAt" to now,
                "unsubscribeTokenAttempt" to unsubscribeTokenAttempt.orEmpty(),
            ),
        )
    }

    /** Asks the server to resend the confirmation email (rules: once / 15 min). */
    suspend fun requestNewsletterConfirmationResend(
        email: String,
        unsubscribeTokenAttempt: String?,
    ): Result<Unit> {
        val now = FieldValue.serverTimestamp()
        return updateNewsletterDoc(
            email,
            mapOf(
                "confirmationRequestedAt" to now,
                "updatedAt" to now,
                "unsubscribeTokenAttempt" to unsubscribeTokenAttempt.orEmpty(),
            ),
        )
    }

    /** Preference update only; never changes the subscription status. */
    suspend fun updateNewsletterPreferences(
        email: String,
        unsubscribeTokenAttempt: String?,
        topics: Collection<String>,
        digestLength: String,
        followCompanies: Collection<String>,
        followKeywords: Collection<String>,
    ): Result<Unit> = updateNewsletterDoc(
        email,
        mapOf(
            "topics" to sanitizeNewsletterTopics(topics),
            "digestLength" to sanitizeDigestLength(digestLength),
            "followCompanies" to sanitizeFollowCompanies(followCompanies),
            "followKeywords" to sanitizeFollowKeywords(followKeywords),
            "updatedAt" to FieldValue.serverTimestamp(),
            "unsubscribeTokenAttempt" to unsubscribeTokenAttempt.orEmpty(),
        ),
    )

    // ---- Signed-in cloud sync: users/{uid}/settings/preferences ----
    // ---- and users/{uid}/reading/state (owner-only in rules) ----

    suspend fun fetchCloudPreferences(userId: String): Result<CloudPreferences?> {
        return try {
            val uid = requireUserId(userId)
            val snap = db.collection("users").document(uid)
                .collection("settings").document("preferences")
                .get().await()
            if (!snap.exists()) {
                Result.success(null)
            } else {
                val data = snap.data
                Result.success(
                    CloudPreferences(
                        themeMode = (data?.get("themeMode") as? String)
                            ?.trim()?.lowercase()
                            ?.takeIf { it in setOf("auto", "light", "dark") },
                        textScale = (data?.get("textScale") as? Number)?.toDouble(),
                        interests = stringListField(data, "interests"),
                        followCompanies = sanitizeFollowCompanies(
                            stringListField(data, "followCompanies")
                        ),
                        followKeywords = sanitizeFollowKeywords(
                            stringListField(data, "followKeywords")
                        ),
                        updatedAtMs = (data?.get("updatedAt") as? Timestamp)
                            ?.toDate()?.time,
                    )
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w("AiPulseRepo", "Cloud preferences fetch failed", e)
            Result.failure(e)
        }
    }

    suspend fun saveCloudPreferences(
        userId: String,
        themeMode: String,
        textScale: Double,
        interests: Collection<String>,
        followCompanies: Collection<String>,
        followKeywords: Collection<String>,
    ): Result<Unit> {
        return try {
            val uid = requireUserId(userId)
            val safeThemeMode: String = themeMode.trim().lowercase()
                .takeIf { it in setOf("auto", "light", "dark") } ?: "auto"
            db.collection("users").document(uid)
                .collection("settings").document("preferences")
                .set(
                    mapOf<String, Any>(
                        "themeMode" to safeThemeMode,
                        "textScale" to ((textScale.takeIf { it.isFinite() }?.coerceIn(0.8, 1.5) ?: 1.0) as Any),
                        "interests" to interests.map { it.trim().lowercase() }
                            .filter { it in ALL_INTEREST_IDS }.distinct(),
                        "followCompanies" to sanitizeFollowCompanies(followCompanies),
                        "followKeywords" to sanitizeFollowKeywords(followKeywords),
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w("AiPulseRepo", "Cloud preferences save failed", e)
            Result.failure(e)
        }
    }

    suspend fun fetchCloudReadingState(userId: String): Result<CloudReadingState?> {
        return try {
            val uid = requireUserId(userId)
            val snap = db.collection("users").document(uid)
                .collection("reading").document("state")
                .get().await()
            if (!snap.exists()) {
                Result.success(null)
            } else {
                val data = snap.data
                Result.success(
                    CloudReadingState(
                        readIds = stringListField(data, "readIds"),
                        hiddenIds = stringListField(data, "hiddenIds"),
                        lastArticleId = (data?.get("lastArticleId") as? String).orEmpty(),
                        updatedAtMs = (data?.get("updatedAt") as? Timestamp)
                            ?.toDate()?.time,
                    )
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w("AiPulseRepo", "Cloud reading fetch failed", e)
            Result.failure(e)
        }
    }

    suspend fun saveCloudReadingState(
        userId: String,
        readIds: Collection<String>,
        hiddenIds: Collection<String>,
        lastArticleId: String,
    ): Result<Unit> {
        return try {
            val uid = requireUserId(userId)
            db.collection("users").document(uid)
                .collection("reading").document("state")
                .set(
                    mapOf<String, Any?>(
                        "readIds" to readIds.filter { VALID_DOC_ID_REGEX.matches(it) }
                            .distinct().takeLast(500),
                        "hiddenIds" to hiddenIds.filter { VALID_DOC_ID_REGEX.matches(it) }
                            .distinct().takeLast(500),
                        // Rules reject "" here; blank must be stored as null.
                        "lastArticleId" to lastArticleId.trim()
                            .takeIf { VALID_DOC_ID_REGEX.matches(it) },
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w("AiPulseRepo", "Cloud reading save failed", e)
            Result.failure(e)
        }
    }

    /** One-shot favorites read, used by the guest -> account migration dedupe. */
    suspend fun fetchFavoritesOnce(userId: String): Result<List<FavoriteItem>> {
        return try {
            val uid = requireUserId(userId)
            val snap = db.collection("users").document(uid)
                .collection("favorites").limit(500).get().await()
            Result.success(
                snap.toObjects(
                    FavoriteItem::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w("AiPulseRepo", "Favorites fetch failed", e)
            Result.failure(e)
        }
    }

    private fun logFlowError(
        error: Throwable,
        operation: OperationType,
        path: String,
        uid: String,
    ) {
        val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (firestoreError == null && error is CancellationException) return
        val toLog = firestoreError ?: (error as? Exception) ?: return
        if (uid.isEmpty() || auth.currentUser?.uid == uid) {
            handleFirestoreError(toLog, operation, path)
        }
    }
}
