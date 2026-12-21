package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.AdminAiRequest
import com.example.data.AdminSuggestedAction
import com.example.data.ArticleReport
import com.example.data.ServerHealth
import com.example.data.UserProfile
import com.example.ui.components.ErrorRetryCard
import com.example.ui.components.HairlineRule
import com.example.ui.components.KickerLabel
import com.example.ui.components.SectionHeading
import com.example.ui.components.UserAvatarCircle
import com.example.ui.theme.EditorialCorner
import com.example.ui.theme.EditorialDialogCorner
import com.example.ui.theme.EditorialPanelCorner
import com.example.ui.theme.EditorialPillCorner
import com.example.ui.theme.EditorialRankStyle
import com.example.viewmodel.DataState
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

@Composable
fun AdminUsersScreen(
    usersState: DataState<List<UserProfile>>,
    serverHealthState: DataState<ServerHealth?>,
    reportsState: DataState<List<ArticleReport>>,
    adminAiRequests: List<AdminAiRequest>,
    isSubmittingAdminAi: Boolean,
    onAskAdminAi: (String) -> Unit,
    onConfirmAdminAction: (String, String?, String?, String?) -> Unit,
    onUpdateReportStatus: (String, Boolean) -> Unit,
    onDeleteReport: (String) -> Unit,
    onRefresh: () -> Unit,
    onBack: () -> Unit,
) {
    BackHandler(onBack = onBack)

    var searchQuery by remember { mutableStateOf("") }
    var aiPrompt by remember { mutableStateOf("") }
    var pendingAction by remember { mutableStateOf<AdminSuggestedAction?>(null) }

    LaunchedEffect(Unit) {
        onRefresh()
    }

    val israelTz = remember { TimeZone.getTimeZone("Asia/Jerusalem") }
    val dateFmt = remember {
        SimpleDateFormat("dd/MM/yyyy HH:mm", Locale("he", "IL")).apply { timeZone = israelTz }
    }

    fun isTodayIsrael(date: Date?): Boolean {
        if (date == null) return false
        val now = Calendar.getInstance(israelTz)
        val then = Calendar.getInstance(israelTz).apply { time = date }
        return now.get(Calendar.YEAR) == then.get(Calendar.YEAR) &&
            now.get(Calendar.DAY_OF_YEAR) == then.get(Calendar.DAY_OF_YEAR)
    }

    Surface(
        color = MaterialTheme.colorScheme.background,
        tonalElevation = 0.dp,
        modifier = Modifier.fillMaxSize(),
    ) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.testTag("admin_back_button"),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "חזרה",
                    tint = MaterialTheme.colorScheme.onBackground,
                )
            }
            Text(
                text = "ניהול משתמשים",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.weight(1f),
            )
            IconButton(
                onClick = onRefresh,
                modifier = Modifier.testTag("admin_refresh_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = "רענון",
                    tint = MaterialTheme.colorScheme.onBackground,
                )
            }
        }
        HairlineRule()

        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.TopCenter,
        ) {
            when (usersState) {
                is DataState.Loading -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(
                            color = MaterialTheme.colorScheme.primary,
                            strokeWidth = 2.dp,
                        )
                    }
                }
                is DataState.Error -> {
                    Box(modifier = Modifier.padding(20.dp)) {
                        ErrorRetryCard(
                            message = usersState.message,
                            onRetry = onRefresh,
                            modifier = Modifier.widthIn(max = 640.dp),
                        )
                    }
                }
                is DataState.Success -> {
                    val allUsers = usersState.data
                    val activeToday = remember(allUsers) {
                        allUsers.count { isTodayIsrael(it.lastSeen?.toDate()) }
                    }
                    val filtered = remember(allUsers, searchQuery) {
                        val q = searchQuery.trim().lowercase()
                        if (q.isEmpty()) allUsers
                        else allUsers.filter {
                            it.displayName.lowercase().contains(q) ||
                                it.email.lowercase().contains(q)
                        }
                    }

                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(max = 760.dp),
                        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(18.dp),
                    ) {
                        item(key = "admin_server_health") {
                            ServerHealthCard(
                                state = serverHealthState,
                                dateFmt = dateFmt,
                            )
                        }

                        item(key = "admin_ai_assistant") {
                            AdminAiAssistantCard(
                                requests = adminAiRequests,
                                isSubmitting = isSubmittingAdminAi,
                                dateFmt = dateFmt,
                                prompt = aiPrompt,
                                onPromptChange = { aiPrompt = it },
                                onSendPrompt = {
                                    val clean = aiPrompt.trim()
                                    if (clean.isNotEmpty()) {
                                        onAskAdminAi(clean)
                                        aiPrompt = ""
                                    }
                                },
                                onQuickPrompt = { quick -> onAskAdminAi(quick) },
                                onRequestAction = { action -> pendingAction = action },
                            )
                        }

                        item(key = "admin_mistake_reports") {
                            AdminArticleReportsCard(
                                state = reportsState,
                                dateFmt = dateFmt,
                                onUpdateStatus = onUpdateReportStatus,
                                onDelete = onDeleteReport,
                            )
                        }

                        item(key = "admin_kpis") {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                AdminKpiBox(
                                    label = "סך משתמשים",
                                    value = allUsers.size.toString(),
                                    modifier = Modifier.weight(1f),
                                )
                                AdminKpiBox(
                                    label = "פעילים היום",
                                    value = activeToday.toString(),
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }

                        item(key = "admin_search") {
                            OutlinedTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                placeholder = { Text("חיפוש לפי שם או מייל") },
                                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                                singleLine = true,
                                shape = EditorialPillCorner,
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                                    focusedBorderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.55f),
                                    unfocusedBorderColor = Color.Transparent,
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("admin_search_input"),
                            )
                        }

                        item(key = "admin_list_header") {
                            SectionHeading(
                                title = "רשימת משתמשים",
                                subtitle = "${filtered.size} תוצאות",
                            )
                        }

                        if (filtered.isEmpty()) {
                            item(key = "admin_empty") {
                                Text(
                                    text = "לא נמצאו משתמשים תואמים.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        } else {
                            items(filtered, key = { it.uid.ifBlank { it.email } }) { u ->
                                val firstStr = u.firstSeen?.toDate()?.let { dateFmt.format(it) } ?: "—"
                                val lastStr = u.lastSeen?.toDate()?.let { dateFmt.format(it) } ?: "—"
                                val activeNow = isTodayIsrael(u.lastSeen?.toDate())

                                Column {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.Top,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        UserAvatarCircle(
                                            displayName = u.displayName,
                                            email = u.email,
                                            photoUrl = u.photoUrl,
                                            size = 40.dp,
                                        )
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(2.dp),
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            ) {
                                                Text(
                                                    text = u.displayName.ifBlank { "משתמש" },
                                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                                    color = MaterialTheme.colorScheme.onBackground,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                                if (activeNow) {
                                                    KickerLabel(text = "פעיל היום")
                                                }
                                            }
                                            Text(
                                                text = u.email,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Spacer(Modifier.height(4.dp))
                                            Text(
                                                text = "התחברות ראשונה: $firstStr  ·  פעילות אחרונה: $lastStr",
                                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Normal),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                            if (u.deviceModel.isNotBlank() || u.appVersion.isNotBlank()) {
                                                Text(
                                                    text = buildString {
                                                        if (u.deviceModel.isNotBlank()) append(u.deviceModel)
                                                        if (u.appVersion.isNotBlank()) {
                                                            if (isNotEmpty()) append("  ·  ")
                                                            append("גרסה ${u.appVersion}")
                                                        }
                                                    },
                                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Normal),
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                        }
                                    }
                                    Spacer(Modifier.height(14.dp))
                                    HairlineRule()
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    }

    val confirmTarget = pendingAction
    if (confirmTarget != null) {
        AlertDialog(
            onDismissRequest = { pendingAction = null },
            shape = EditorialDialogCorner,
            title = { Text("אישור פעולת מנהל") },
            text = { Text("לאשר ביצוע פעולה: \"${confirmTarget.label}\"?") },
            confirmButton = {
                Button(
                    onClick = {
                        pendingAction = null
                        onConfirmAdminAction(
                            confirmTarget.type,
                            confirmTarget.articleId,
                            confirmTarget.commentId,
                            confirmTarget.label,
                        )
                    },
                    shape = EditorialPillCorner,
                ) {
                    Text("אישור וביצוע")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingAction = null }) {
                    Text("ביטול")
                }
            },
        )
    }
}

@Composable
private fun AdminAiAssistantCard(
    requests: List<AdminAiRequest>,
    isSubmitting: Boolean,
    dateFmt: SimpleDateFormat,
    prompt: String,
    onPromptChange: (String) -> Unit,
    onSendPrompt: () -> Unit,
    onQuickPrompt: (String) -> Unit,
    onRequestAction: (AdminSuggestedAction) -> Unit,
) {
    val hasWaiting = remember(requests) { requests.any { it.isWaiting } }

    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = EditorialPanelCorner,
        tonalElevation = 0.dp,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("admin_ai_assistant_card"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SectionHeading(
                title = "עוזר AI למנהל",
                subtitle = if (hasWaiting) {
                    "ה-AI חושב… ממתין לעדכון אוטומטי מ-GitHub Actions"
                } else {
                    "מופעל דרך Firestore ו-GitHub Actions · ללא מפתחות באפליקציה"
                },
            )

            // Confirmed management actions (NEVER run without confirmation dialog)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = { onRequestAction(AdminSuggestedAction("check_server", "בדיקת שרת")) },
                    shape = EditorialPillCorner,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp),
                ) {
                    Text("בדיקת שרת", style = MaterialTheme.typography.labelMedium)
                }
                OutlinedButton(
                    onClick = { onRequestAction(AdminSuggestedAction("trigger_scan", "הפעלת סריקת כתבות")) },
                    shape = EditorialPillCorner,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp),
                ) {
                    Text("הפעל סריקה", style = MaterialTheme.typography.labelMedium)
                }
                OutlinedButton(
                    onClick = { onRequestAction(AdminSuggestedAction("pause_notifications", "עצירת התראות לשעה")) },
                    shape = EditorialPillCorner,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp),
                ) {
                    Text("עצור התראות", style = MaterialTheme.typography.labelMedium)
                }
            }

            if (requests.isNotEmpty()) {
                HairlineRule()
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    requests.take(6).forEach { req ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(MaterialTheme.colorScheme.background, EditorialCorner)
                                .padding(12.dp)
                                .testTag("admin_ai_request_${req.id}"),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                KickerLabel(
                                    text = if (req.type == "action") "פעולת מנהל מאושרת" else "שאלת מנהל",
                                    accentColor = if (req.status == "error") {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onBackground
                                    },
                                )
                                val timeLabel = req.createdAt?.toDate()?.let { dateFmt.format(it) }.orEmpty()
                                if (timeLabel.isNotBlank()) {
                                    Text(
                                        text = timeLabel,
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Normal),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }

                            Text(
                                text = req.question.ifBlank { req.actionLabel },
                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onBackground,
                            )

                            when (req.status) {
                                "pending", "processing" -> {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.padding(vertical = 2.dp),
                                    ) {
                                        CircularProgressIndicator(
                                            color = MaterialTheme.colorScheme.primary,
                                            strokeWidth = 2.dp,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Text(
                                            text = if (req.status == "processing") {
                                                "ה-AI חושב ומעבד כעת בשרת…"
                                            } else {
                                                "ה-AI חושב… ממתין לריצת השרת הקרובה (עד 5 דקות)"
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                }
                                "error" -> {
                                    Text(
                                        text = req.errorMessage.ifBlank { "עיבוד הבקשה נכשל בשרת. ניתן לשלוח שוב." },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                                else -> {
                                    if (req.answer.isNotBlank()) {
                                        Text(
                                            text = req.answer,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurface,
                                        )
                                    }
                                    if (req.provider.isNotBlank()) {
                                        Text(
                                            text = req.provider,
                                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Normal),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    val sug = req.suggestedAction
                                    if (sug != null) {
                                        OutlinedButton(
                                            onClick = { onRequestAction(sug) },
                                            shape = EditorialPillCorner,
                                            modifier = Modifier.heightIn(min = 48.dp),
                                        ) {
                                            Text(sug.label, style = MaterialTheme.typography.labelMedium)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = prompt,
                    onValueChange = onPromptChange,
                    placeholder = { Text("שאל את עוזר המנהל…") },
                    singleLine = true,
                    shape = EditorialPillCorner,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surface,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                        focusedBorderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.55f),
                        unfocusedBorderColor = Color.Transparent,
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("admin_ai_prompt_input"),
                )
                IconButton(
                    onClick = onSendPrompt,
                    enabled = prompt.isNotBlank() && !isSubmitting,
                    modifier = Modifier.testTag("admin_ai_send_button"),
                ) {
                    if (isSubmitting) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Send,
                            contentDescription = "שלח שאלה לעוזר המנהל",
                            tint = MaterialTheme.colorScheme.onBackground,
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = { onQuickPrompt("סכם את מצב השרת והשגיאות האחרונות") },
                    enabled = !isSubmitting,
                    shape = EditorialPillCorner,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) {
                    Text("סיכום שרת", style = MaterialTheme.typography.labelSmall)
                }
                OutlinedButton(
                    onClick = { onQuickPrompt("בדוק אם יש עומס או בעיות בקריאת המקורות") },
                    enabled = !isSubmitting,
                    shape = EditorialPillCorner,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) {
                    Text("אבחון מקורות", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

@Composable
private fun AdminKpiBox(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = EditorialPanelCorner,
        tonalElevation = 0.dp,
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = value,
                style = EditorialRankStyle,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ServerHealthCard(
    state: DataState<ServerHealth?>,
    dateFmt: SimpleDateFormat,
) {
    var showErrors by remember { mutableStateOf(false) }

    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = EditorialPanelCorner,
        tonalElevation = 0.dp,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("admin_server_health_card"),
    ) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SectionHeading(title = "מצב שרת")

        when (state) {
            is DataState.Loading -> {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    CircularProgressIndicator(
                        color = MaterialTheme.colorScheme.primary,
                        strokeWidth = 2.dp,
                        modifier = Modifier.width(18.dp).height(18.dp),
                    )
                    Text(
                        text = "טוען נתוני שרת…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            is DataState.Error -> {
                Text(
                    text = state.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            is DataState.Success -> {
                val health = state.data
                if (health == null) {
                    Text(
                        text = "טרם נרשם דוח ריצה ב-meta/health. הנתונים יופיעו לאחר הריצה הבאה של השרת.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    val statusLabel = when (health.status.lowercase()) {
                        "ok" -> "תקין"
                        "degraded" -> "חלקי"
                        "error" -> "שגיאה"
                        else -> health.status
                    }
                    val lastRunText = when {
                        health.lastRunDateLabel.isNotBlank() && health.lastRunTimeLabel.isNotBlank() ->
                            "${health.lastRunDateLabel} בשעה ${health.lastRunTimeLabel}"
                        health.lastRunAtMs > 0L -> dateFmt.format(Date(health.lastRunAtMs))
                        else -> "לא ידוע"
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        KickerLabel(
                            text = "סטטוס: $statusLabel",
                            accentColor = if (health.status == "ok") {
                                MaterialTheme.colorScheme.onBackground
                            } else {
                                MaterialTheme.colorScheme.primary
                            },
                        )
                        Text(
                            text = "ריצה אחרונה: $lastRunText",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Normal),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    HairlineRule()

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        HealthMetric(
                            label = "מקורות תקינים",
                            value = "${health.healthyFeeds} / ${health.totalFeeds}",
                            modifier = Modifier.weight(1f),
                        )
                        HealthMetric(
                            label = "התראות היום",
                            value = "${health.sentToday} / ${health.dailyPushLimit}",
                            modifier = Modifier.weight(1f),
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        HealthMetric(
                            label = "כתבות בריצה אחרונה",
                            value = health.articlesSaved.toString(),
                            modifier = Modifier.weight(1f),
                        )
                        HealthMetric(
                            label = "תמונות שתוקנו",
                            value = health.imagesBackfilled.toString(),
                            modifier = Modifier.weight(1f),
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        HealthMetric(
                            label = "כפילויות שנמנעו / הוסרו",
                            value = "${health.duplicatesPrevented} / ${health.duplicatesDeleted}",
                            modifier = Modifier.weight(1f),
                        )
                        val providerLabel = when (health.aiProviderUsed.lowercase()) {
                            "groq" -> "Groq"
                            "gemini" -> "Gemini"
                            else -> if (health.geminiModelUsed.isNotBlank()) "Gemini" else "—"
                        }
                        HealthMetric(
                            label = "ספק AI / מודל",
                            value = if (health.geminiModelUsed.isNotBlank()) {
                                "$providerLabel · ${health.geminiModelUsed}"
                            } else {
                                providerLabel
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        HealthMetric(
                            label = "גיבוי Groq",
                            value = if (health.groqConfigured) "מוגדר (פעיל כגיבוי)" else "לא מוגדר (מדלג בשקט)",
                            modifier = Modifier.weight(1f),
                        )
                    }

                    if (health.failedFeedNames.isNotEmpty()) {
                        Text(
                            text = "מקורות שנכשלו: ${health.failedFeedNames.joinToString(", ")}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }

                    if (health.lastMaintenanceAtMs > 0L) {
                        Text(
                            text = "תחזוקה תקופתית אחרונה: ${dateFmt.format(Date(health.lastMaintenanceAtMs))}  ·  שדות שתוקנו: ${health.fieldsRepaired}",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Normal),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    if (health.recentErrors.isNotEmpty()) {
                        HairlineRule()
                        androidx.compose.material3.TextButton(
                            onClick = { showErrors = !showErrors },
                            modifier = Modifier.testTag("admin_toggle_errors_button"),
                        ) {
                            Text(
                                text = if (showErrors) {
                                    "הסתר שגיאות אחרונות (${health.recentErrors.size})"
                                } else {
                                    "הצג שגיאות אחרונות (${health.recentErrors.size})"
                                },
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                        if (showErrors) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                health.recentErrors.forEach { err ->
                                    Text(
                                        text = "• $err",
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Normal),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    }
}

@Composable
private fun HealthMetric(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .background(MaterialTheme.colorScheme.surface, EditorialCorner)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Normal),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun AdminArticleReportsCard(
    state: DataState<List<ArticleReport>>,
    dateFmt: SimpleDateFormat,
    onUpdateStatus: (String, Boolean) -> Unit,
    onDelete: (String) -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = EditorialPanelCorner,
        tonalElevation = 0.dp,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("admin_article_reports_card"),
    ) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SectionHeading(title = "דיווחי טעויות בכתבות")

        when (state) {
            is DataState.Loading -> {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    CircularProgressIndicator(
                        color = MaterialTheme.colorScheme.primary,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = "טוען דיווחים…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            is DataState.Error -> {
                Text(
                    text = state.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            is DataState.Success -> {
                val reports = state.data
                if (reports.isEmpty()) {
                    Text(
                        text = "אין כרגע דיווחי טעויות פתוחים או שמורים.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    val sorted = remember(reports) {
                        reports.sortedWith(
                            compareBy<ArticleReport> { it.isResolved }
                                .thenByDescending { it.createdAt?.toDate()?.time ?: 0L }
                        )
                    }
                    sorted.forEachIndexed { idx, rep ->
                        if (idx > 0) HairlineRule()
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("admin_report_item_${rep.id}"),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                KickerLabel(
                                    text = rep.reasonEnum.labelHebrew,
                                    accentColor = if (rep.isResolved) {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    } else {
                                        MaterialTheme.colorScheme.primary
                                    },
                                )
                                Text(
                                    text = if (rep.isResolved) "טופל" else "פתוח",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (rep.isResolved) {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    } else {
                                        MaterialTheme.colorScheme.primary
                                    },
                                )
                            }
                            Text(
                                text = rep.articleTitle,
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                color = if (rep.isResolved) {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                } else {
                                    MaterialTheme.colorScheme.onBackground
                                },
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (rep.details.isNotBlank()) {
                                Text(
                                    text = rep.details,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                            val createdLabel = rep.createdAt?.toDate()?.let { dateFmt.format(it) }.orEmpty()
                            if (createdLabel.isNotBlank()) {
                                Text(
                                    text = "נשלח: $createdLabel",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Normal),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                OutlinedButton(
                                    onClick = { onUpdateStatus(rep.id, !rep.isResolved) },
                                    shape = EditorialPillCorner,
                                    modifier = Modifier.heightIn(min = 48.dp),
                                ) {
                                    Text(
                                        text = if (rep.isResolved) "פתח מחדש" else "סמן כטופל",
                                        style = MaterialTheme.typography.labelMedium,
                                    )
                                }
                                TextButton(
                                    onClick = { onDelete(rep.id) },
                                    modifier = Modifier.heightIn(min = 48.dp),
                                ) {
                                    Text(
                                        text = "מחק",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    }
}

