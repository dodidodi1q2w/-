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
const val ARTICLES_PAGE_SIZE = 12
const val COMMENTS_PAGE_SIZE = 20
const val COMMENT_MAX_LENGTH = 1000
const val REPORT_DETAILS_MAX_LENGTH = 500
private val VALID_DOC_ID_REGEX = Regex("^[a-zA-Z0-9_\\-]{1,128}$")

data class ArticlesPageResult(
    val articles: List<NewsArticle>,
    val lastPublishedAtMs: Long?,
    val hasMore: Boolean,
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
            val currentEmail = auth.currentUser?.email
            if (!currentEmail.equals(ADMIN_EMAIL, ignoreCase = true)) {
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
            val currentEmail = auth.currentUser?.email
            if (!currentEmail.equals(ADMIN_EMAIL, ignoreCase = true)) {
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
            val currentEmail = auth.currentUser?.email
            if (!currentEmail.equals(ADMIN_EMAIL, ignoreCase = true)) {
                return Result.failure(SecurityException("מחיקת כתבות מותרת למנהל בלבד."))
            }
            require(articleId.isNotBlank()) { "מזהה כתבה חסר." }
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
        if (!email.equals(ADMIN_EMAIL, ignoreCase = true) || !VALID_DOC_ID_REGEX.matches(uid)) {
            emit(emptyList())
            return@flow
        }
        val path = "adminAiRequests"
        val collection = db.collection(path)
        val byCurrentUid = collection.whereEqualTo("adminUid", uid).limit(30).snapshots()
        val legacyByUid = collection.whereEqualTo("requestedBy", uid).limit(30).snapshots()
        val legacyByEmail = collection.whereEqualTo("requestedBy", ADMIN_EMAIL).limit(30).snapshots()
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
                .limit(200)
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
            if (!currentUser.email.equals(ADMIN_EMAIL, ignoreCase = true)) {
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
                val cleanContext = buildString {
                    appendLine("כותרת: ${article.title.trim()}")
                    if (article.sourceName.isNotBlank()) appendLine("מקור: ${article.sourceName.trim()}")
                    if (article.summary.isNotBlank()) appendLine("תקציר: ${article.summary.trim()}")
                    if (article.bodyMarkdown.isNotBlank()) appendLine(article.bodyMarkdown.trim().take(8000))
                }.trim().take(10000)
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

    private fun requireAdminUidOrNull(): String? {
        val currentUser = auth.currentUser ?: return null
        return currentUser.uid.takeIf {
            currentUser.email.equals(ADMIN_EMAIL, ignoreCase = true) &&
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
            if (!currentUser.email.equals(ADMIN_EMAIL, ignoreCase = true)) {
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
            ).filter { it.text.isNotBlank() }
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
            require(commentId.isNotBlank()) { "מזהה תגובה חסר." }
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

    suspend fun fetchArticleReportsForAdmin(): Result<List<ArticleReport>> {
        val path = "article_reports"
        return try {
            val currentEmail = auth.currentUser?.email
            if (!currentEmail.equals(ADMIN_EMAIL, ignoreCase = true)) {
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
            )
            Result.success(list)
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
            val currentEmail = auth.currentUser?.email
            if (!currentEmail.equals(ADMIN_EMAIL, ignoreCase = true)) {
                return Result.failure(SecurityException("עדכון דיווחים מותר למנהל בלבד."))
            }
            require(VALID_DOC_ID_REGEX.matches(reportId)) { "מזהה דיווח חסר." }
            db.collection("article_reports")
                .document(reportId)
                .update("status", if (resolved) "resolved" else "open")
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
            val currentEmail = auth.currentUser?.email
            if (!currentEmail.equals(ADMIN_EMAIL, ignoreCase = true)) {
                return Result.failure(SecurityException("מחיקת דיווחים מותרת למנהל בלבד."))
            }
            require(VALID_DOC_ID_REGEX.matches(reportId)) { "מזהה דיווח חסר." }
            db.collection("article_reports").document(reportId).delete().await()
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
