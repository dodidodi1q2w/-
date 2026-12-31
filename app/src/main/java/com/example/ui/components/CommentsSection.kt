package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.ArticleComment
import com.example.data.COMMENT_MAX_LENGTH
import com.example.ui.theme.EditorialCorner
import com.example.ui.theme.EditorialDialogCorner
import com.example.ui.theme.EditorialPanelCorner
import com.example.ui.theme.EditorialPillCorner
import com.example.viewmodel.DataState
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * Open comments section for every article:
 * - NO profanity/spam/link filtering and NO pre-approval.
 * - Technical limits only: 1..2000 chars, incremental 20-item pagination.
 * - Delete button shown strictly to comment author or verified admin.
 * - Signed-in readers can report someone else's comment to the admin queue;
 *   reporting never hides the comment by itself.
 */
@Composable
fun CommentsSection(
    commentsState: DataState<List<ArticleComment>>,
    commentsCount: Int,
    hasMore: Boolean,
    isLoadingMore: Boolean,
    isPosting: Boolean,
    currentUserUid: String?,
    isAdmin: Boolean,
    onPostComment: (String, () -> Unit) -> Unit,
    onSignInClick: () -> Unit = {},
    onDeleteComment: (String) -> Unit,
    onReportComment: (ArticleComment) -> Unit = {},
    onToggleCommentHidden: (ArticleComment) -> Unit = {},
    onToggleAuthorBlocked: (ArticleComment) -> Unit = {},
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var draft by remember { mutableStateOf("") }
    var commentToDelete by remember { mutableStateOf<ArticleComment?>(null) }
    var commentToReport by remember { mutableStateOf<ArticleComment?>(null) }

    val dateFmt = remember {
        SimpleDateFormat("dd/MM/yyyy · HH:mm", Locale("he", "IL")).apply {
            timeZone = TimeZone.getTimeZone("Asia/Jerusalem")
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .padding(top = 8.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        SectionHeading(
            title = "תגובות קוראים",
            subtitle = if (commentsCount > 0) "$commentsCount תגובות" else "פתוח לכולם",
        )

        // Composer — open to any signed-in user (no content filtering).
        // Guests can read every comment; writing needs a Google sign-in.
        if (currentUserUid.isNullOrBlank()) {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = EditorialPanelCorner,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                tonalElevation = 0.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "אפשר לקרוא את כל התגובות בלי חשבון. כדי לכתוב תגובה צריך להתחבר עם Google.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(
                        onClick = onSignInClick,
                        shape = EditorialPillCorner,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.onBackground,
                            contentColor = MaterialTheme.colorScheme.background,
                        ),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("comment_sign_in_button"),
                    ) {
                        Text("כניסה עם Google", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
        if (!currentUserUid.isNullOrBlank()) {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = EditorialPanelCorner,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                tonalElevation = 0.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedTextField(
                        value = draft,
                        onValueChange = { next ->
                            if (next.length <= COMMENT_MAX_LENGTH) {
                                draft = next
                            }
                        },
                        placeholder = {
                            Text(
                                text = "כתבו תגובה פתוחה לכתבה…",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        },
                        minLines = 2,
                        maxLines = 5,
                        enabled = !isPosting,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(
                            onSend = {
                                val trimmed = draft.trim()
                                if (trimmed.isNotEmpty() && !isPosting) onPostComment(trimmed) { draft = "" }
                            },
                        ),
                        shape = EditorialCorner,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = MaterialTheme.colorScheme.surface,
                            unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                            focusedBorderColor = MaterialTheme.colorScheme.onBackground,
                            unfocusedBorderColor = MaterialTheme.colorScheme.outline,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("comment_input"),
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "${draft.length} / $COMMENT_MAX_LENGTH",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Normal),
                            color = if (draft.length >= COMMENT_MAX_LENGTH - 50) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                        Button(
                            onClick = {
                                val trimmed = draft.trim()
                                if (trimmed.isNotEmpty()) {
                                    onPostComment(trimmed) { draft = "" }
                                }
                            },
                            enabled = !isPosting && draft.isNotBlank(),
                            shape = EditorialPillCorner,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.onBackground,
                                contentColor = MaterialTheme.colorScheme.background,
                            ),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("comment_submit_button"),
                        ) {
                            if (isPosting) {
                                CircularProgressIndicator(
                                    color = MaterialTheme.colorScheme.background,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(18.dp),
                                )
                            } else {
                                Text("פרסם תגובה", style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                }
            }
        }

        // Comments list
        when (commentsState) {
            is DataState.Loading -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 20.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(
                        color = MaterialTheme.colorScheme.primary,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
            is DataState.Error -> {
                ErrorRetryCard(
                    message = commentsState.message,
                    onRetry = onRetry,
                )
            }
            is DataState.Success -> {
                val list = commentsState.data
                if (list.isEmpty()) {
                    Text(
                        text = if (currentUserUid.isNullOrBlank()) {
                            "עדיין אין תגובות לכתבה זו."
                        } else {
                            "עדיין אין תגובות לכתבה זו. אפשר להגיב ראשונים."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 6.dp),
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        list.forEachIndexed { idx, comment ->
                            if (idx > 0) HairlineRule()
                            val canDelete = isAdmin || (currentUserUid != null && currentUserUid == comment.authorUid)
                            val canReport = !isAdmin && !currentUserUid.isNullOrBlank() &&
                                currentUserUid != comment.authorUid
                            val dateStr = comment.createdAt?.toDate()?.let { dateFmt.format(it) }.orEmpty()

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = if (idx > 0) 6.dp else 0.dp)
                                    .testTag("comment_row_${comment.id}"),
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                UserAvatarCircle(
                                    displayName = comment.authorName,
                                    email = "",
                                    photoUrl = comment.authorPhotoUrl,
                                    size = 38.dp,
                                )
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = comment.authorName.ifBlank { "קורא" },
                                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                                color = MaterialTheme.colorScheme.onBackground,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            if (dateStr.isNotBlank()) {
                                                Text(
                                                    text = dateStr,
                                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Normal),
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                        }
                                        if (canReport) {
                                            IconButton(
                                                onClick = { commentToReport = comment },
                                                modifier = Modifier.testTag("comment_report_button_${comment.id}"),
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Flag,
                                                    contentDescription = "דיווח על תגובה למנהל",
                                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.size(20.dp),
                                                )
                                            }
                                        }
                                        if (canDelete) {
                                            IconButton(
                                                onClick = { commentToDelete = comment },
                                                modifier = Modifier.testTag("comment_delete_button_${comment.id}"),
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.DeleteOutline,
                                                    contentDescription = "מחיקת תגובה",
                                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.size(20.dp),
                                                )
                                            }
                                        }
                                    }
                                    if (isAdmin && comment.status == "hidden") {
                                        Text("מוסתרת מהקוראים", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                    }
                                    Text(
                                        text = comment.text,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    if (isAdmin) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            TextButton(onClick = { onToggleCommentHidden(comment) }, modifier = Modifier.testTag("comment_hide_button_${comment.id}")) {
                                                Text(if (comment.status == "hidden") "שחזר" else "הסתר")
                                            }
                                            TextButton(onClick = { onToggleAuthorBlocked(comment) }, modifier = Modifier.testTag("comment_block_button_${comment.id}")) {
                                                Text("חסום מגיב")
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        if (hasMore) {
                            Spacer(Modifier.height(4.dp))
                            OutlinedButton(
                                onClick = onLoadMore,
                                enabled = !isLoadingMore,
                                shape = EditorialPillCorner,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("comments_load_more_button"),
                            ) {
                                if (isLoadingMore) {
                                    CircularProgressIndicator(
                                        color = MaterialTheme.colorScheme.onBackground,
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(18.dp),
                                    )
                                } else {
                                    Text("טען תגובות נוספות", style = MaterialTheme.typography.labelLarge)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (commentToDelete != null) {
        val target = commentToDelete!!
        AlertDialog(
            onDismissRequest = { commentToDelete = null },
            shape = EditorialDialogCorner,
            title = { Text("מחיקת תגובה") },
            text = { Text("האם למחוק את התגובה לצמיתות?") },
            confirmButton = {
                Button(
                    onClick = {
                        commentToDelete = null
                        onDeleteComment(target.id)
                    },
                    shape = EditorialPillCorner,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                    modifier = Modifier.testTag("confirm_delete_comment_button"),
                ) {
                    Text("מחק")
                }
            },
            dismissButton = {
                TextButton(onClick = { commentToDelete = null }) {
                    Text("ביטול")
                }
            },
        )
    }

    if (commentToReport != null) {
        val target = commentToReport!!
        AlertDialog(
            onDismissRequest = { commentToReport = null },
            shape = EditorialDialogCorner,
            title = { Text("דיווח על תגובה") },
            text = {
                Text(
                    "הדיווח יישלח למנהל לבדיקה. התגובה לא תוסתר אוטומטית; " +
                        "המנהל יחליט אם למחוק אותה."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        commentToReport = null
                        onReportComment(target)
                    },
                    shape = EditorialPillCorner,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.onBackground,
                        contentColor = MaterialTheme.colorScheme.background,
                    ),
                    modifier = Modifier.testTag("confirm_report_comment_button"),
                ) {
                    Text("שלח דיווח")
                }
            },
            dismissButton = {
                TextButton(onClick = { commentToReport = null }) {
                    Text("ביטול")
                }
            },
        )
    }
}
