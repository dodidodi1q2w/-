package com.example.data

import android.content.Context
import com.example.R
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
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

/**
 * Cloud repository backed exclusively by the provisioned named Firestore database
 * (100% Firebase Spark free tier).
 *
 * - Reads shared `/articles` populated by GitHub Actions RSS server.
 * - Reads & writes per-user `/users/{uid}/favorites`.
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
            ?: throw IllegalStateException("יש להתחבר עם Google כדי לשמור כתבות.")
        if (expectedUserId != null) {
            check(uid == expectedUserId) { "המשתמש המחובר השתנה; הפעולה בוטלה." }
        }
        return uid
    }

    private fun sanitizeSources(sources: List<String>): List<String> =
        sources.map { it.trim().take(1000) }.filter { it.startsWith("https://", ignoreCase = true) }.distinct().take(15)

    // ---- Shared Newsroom Articles (Real-time read-only from Firestore) ----

    fun observeArticles(limit: Int = 80): Flow<List<NewsArticle>> = flow {
        val path = "articles"
        val uid = auth.currentUser?.uid.orEmpty()
        emitAll(
            db.collection(path)
                .orderBy("publishedAtMs", Query.Direction.DESCENDING)
                .limit(limit.toLong())
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(NewsArticle::class.java)
                        .filter { it.title.isNotBlank() && it.hasValidSourceUrl }
                }
                .catch { error ->
                    logFlowError(error, OperationType.LIST, path, uid)
                    throw error
                }
        )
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
