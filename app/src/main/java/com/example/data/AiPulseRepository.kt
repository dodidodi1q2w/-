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
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

const val ADMIN_EMAIL = "d0527102665@gmail.com"
const val ARTICLES_PAGE_SIZE = 20
const val COMMENTS_PAGE_SIZE = 20
const val COMMENT_MAX_LENGTH = 1000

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
 * - Loads articles in pages of 20 with `startAfter(publishedAtMs)`.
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
            val snap = db.collection(path)
                .orderBy("publishedAtMs", Query.Direction.DESCENDING)
                .limit(pageSize.toLong())
                .get()
                .await()
            val list = snap.toObjects(NewsArticle::class.java)
                .filter { it.title.isNotBlank() && it.hasValidSourceUrl }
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
            val snap = db.collection(path)
                .orderBy("publishedAtMs", Query.Direction.DESCENDING)
                .startAfter(startAfterMs)
                .limit(pageSize.toLong())
                .get()
                .await()
            val list = snap.toObjects(NewsArticle::class.java)
                .filter { it.title.isNotBlank() && it.hasValidSourceUrl }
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
            val snap = db.collection("articles").document(articleId).get().await()
            val article = if (snap.exists()) snap.toObject(NewsArticle::class.java) else null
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
