package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.focus.onFocusEvent
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.AdminAiRequest
import com.example.data.AdminAiChat
import com.example.data.AdminAiChatMessage
import com.example.data.AdminAiMemory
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
import com.example.ui.theme.AiPulseIconCoral
import com.example.ui.theme.AiPulseIconCyan
import com.example.ui.theme.AiPulseIconPink
import com.example.ui.theme.AiPulseIconViolet
import com.example.ui.theme.AiPulseMastheadCoral
import com.example.ui.theme.AiPulseMastheadCyan
import com.example.ui.theme.AiPulseMastheadPink
import com.example.ui.theme.AiPulseMastheadViolet
import com.example.ui.theme.EditorialRankStyle
import com.example.viewmodel.AdminAiQueueOffer
import com.example.viewmodel.AdminAiStreamUiState
import com.example.viewmodel.DataState
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlinx.coroutines.launch

@Composable
fun AdminUsersScreen(
    usersState: DataState<List<UserProfile>>,
    serverHealthState: DataState<ServerHealth?>,
    reportsState: DataState<List<ArticleReport>>,
    adminAiRequests: List<AdminAiRequest>,
    adminAiChats: List<AdminAiChat>,
    adminAiChatMessages: List<AdminAiChatMessage>,
    selectedAdminAiChatId: String?,
    isSubmittingAdminAi: Boolean,
    adminAiSubmissionError: String?,
    onAskAdminAi: (String, () -> Unit) -> Unit,
    onSelectAdminAiChat: (String?) -> Unit,
    onNewAdminAiChat: () -> Unit,
    onDeleteAdminAiChat: (String) -> Unit,
    onRetryAdminAiMessage: (AdminAiChatMessage) -> Unit,
    adminAiInstantConfigured: Boolean = false,
    adminAiStreamState: AdminAiStreamUiState = AdminAiStreamUiState(),
    adminAiQueueOffer: AdminAiQueueOffer? = null,
    onConfirmAdminAiQueue: () -> Unit = {},
    onDismissAdminAiQueue: () -> Unit = {},
    onStopAdminAiStream: () -> Unit = {},
    onConfirmAdminAction: (String, String?, String?, String?) -> Unit,
    onUpdateReportStatus: (String, Boolean) -> Unit,
    onDeleteReport: (String) -> Unit,
    onRefresh: () -> Unit,
    onBack: () -> Unit,
) {
    BackHandler(onBack = onBack)

    var searchQuery by remember { mutableStateOf("") }
    var aiPrompt by remember { mutableStateOf("") }
    var pendingAdminAiPrompt by remember { mutableStateOf<String?>(null) }
    var pendingAction by remember { mutableStateOf<AdminSuggestedAction?>(null) }

    LaunchedEffect(adminAiSubmissionError) {
        if (adminAiSubmissionError != null) pendingAdminAiPrompt = null
    }
    LaunchedEffect(adminAiQueueOffer) {
        if (adminAiQueueOffer != null) pendingAdminAiPrompt = null
    }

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
        modifier = Modifier.fillMaxSize().imePadding().navigationBarsPadding(),
    ) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.horizontalGradient(
                        listOf(AiPulseMastheadCyan, AiPulseMastheadViolet, AiPulseMastheadPink),
                    ),
                )
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.testTag("admin_back_button"),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "חזרה",
                    tint = Color.White,
                )
            }
            Surface(
                color = Color.White,
                shape = EditorialCorner,
                modifier = Modifier.size(40.dp),
            ) {
                androidx.compose.foundation.Image(
                    painter = painterResource(R.drawable.img_ai_pulse_logo),
                    contentDescription = "אייקון AI Pulse",
                    modifier = Modifier.padding(3.dp),
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "AI Pulse · ניהול",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                )
                Text(
                    text = "משתמשים, שרת ועוזר AI למנהל",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.85f),
                )
            }
            IconButton(
                onClick = onRefresh,
                modifier = Modifier.testTag("admin_refresh_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = "רענון",
                    tint = Color.White,
                )
            }
        }
        Box(
            Modifier
                .fillMaxWidth()
                .height(4.dp)
                .background(
                    Brush.horizontalGradient(
                        listOf(AiPulseIconCyan, AiPulseIconViolet, AiPulseIconPink),
                    ),
                ),
        )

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
                            .widthIn(max = 1120.dp),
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
                                chats = adminAiChats,
                                messages = adminAiChatMessages,
                                selectedChatId = selectedAdminAiChatId,
                                isSubmitting = isSubmittingAdminAi,
                                submissionError = adminAiSubmissionError,
                                dateFmt = dateFmt,
                                prompt = aiPrompt,
                                optimisticPrompt = pendingAdminAiPrompt,
                                onPromptChange = { aiPrompt = it },
                                onSendPrompt = {
                                    val clean = aiPrompt.trim()
                                    if (clean.isNotEmpty()) {
                                        pendingAdminAiPrompt = clean
                                        onAskAdminAi(clean) {
                                            aiPrompt = ""
                                            pendingAdminAiPrompt = null
                                        }
                                    }
                                },
                                onQuickPrompt = { quick ->
                                    pendingAdminAiPrompt = quick
                                    onAskAdminAi(quick) { pendingAdminAiPrompt = null }
                                },
                                onRequestAction = { action -> pendingAction = action },
                                onSelectChat = onSelectAdminAiChat,
                                onNewChat = onNewAdminAiChat,
                                onDeleteChat = onDeleteAdminAiChat,
                                onRetryMessage = onRetryAdminAiMessage,
                                instantConfigured = adminAiInstantConfigured,
                                streamState = adminAiStreamState,
                                queueOffer = adminAiQueueOffer,
                                onConfirmQueue = onConfirmAdminAiQueue,
                                onDismissQueue = onDismissAdminAiQueue,
                                onStopStream = onStopAdminAiStream,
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
                                    focusedContainerColor = MaterialTheme.colorScheme.surface,
                                    unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                                    focusedBorderColor = MaterialTheme.colorScheme.onBackground,
                                    unfocusedBorderColor = MaterialTheme.colorScheme.outline,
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
    chats: List<AdminAiChat>,
    messages: List<AdminAiChatMessage>,
    selectedChatId: String?,
    isSubmitting: Boolean,
    submissionError: String?,
    dateFmt: SimpleDateFormat,
    prompt: String,
    optimisticPrompt: String?,
    onPromptChange: (String) -> Unit,
    onSendPrompt: () -> Unit,
    onQuickPrompt: (String) -> Unit,
    onRequestAction: (AdminSuggestedAction) -> Unit,
    onSelectChat: (String?) -> Unit,
    onNewChat: () -> Unit,
    onDeleteChat: (String) -> Unit,
    onRetryMessage: (AdminAiChatMessage) -> Unit,
    instantConfigured: Boolean = false,
    streamState: AdminAiStreamUiState = AdminAiStreamUiState(),
    queueOffer: AdminAiQueueOffer? = null,
    onConfirmQueue: () -> Unit = {},
    onDismissQueue: () -> Unit = {},
    onStopStream: () -> Unit = {},
) {
    val hasWaiting = remember(messages, requests) {
        messages.any { it.role == "user" && it.status in setOf("pending", "processing") } ||
            requests.any { it.chatId.isBlank() && it.isWaiting }
    }
    var pendingDeleteChat by remember { mutableStateOf<AdminAiChat?>(null) }
    val bringIntoViewRequester = remember { BringIntoViewRequester() }
    val scope = rememberCoroutineScope()

    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = EditorialPanelCorner,
        border = BorderStroke(1.5.dp, AiPulseIconViolet.copy(alpha = 0.55f)),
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
                subtitle = when {
                    streamState.isStreaming -> "ה-AI כותב עכשיו… אפשר לשאול שוב באותה שיחה"
                    hasWaiting -> "נשלח, ה-AI חושב וממתין לעדכון מהשרת"
                    instantConfigured ->
                        "תשובה מיידית · שיחות שמורות בחשבון המנהל · ללא מפתחות באפליקציה"
                    else -> "שיחות שמורות בחשבון המנהל · ללא מפתחות באפליקציה"
                },
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("שיחות קודמות", style = MaterialTheme.typography.titleSmall)
                OutlinedButton(
                    onClick = onNewChat,
                    shape = EditorialPillCorner,
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = AiPulseIconViolet.copy(alpha = 0.12f),
                        contentColor = AiPulseMastheadViolet,
                    ),
                    border = BorderStroke(1.dp, AiPulseIconViolet.copy(alpha = 0.6f)),
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("שיחה חדשה")
                }
            }

            androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
                if (maxWidth >= 680.dp) {
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        ChatHistoryList(
                            chats, selectedChatId, dateFmt, onSelectChat,
                            { pendingDeleteChat = it }, Modifier.weight(0.35f),
                        )
                        ChatTranscript(
                            messages, isSubmitting, optimisticPrompt, onRetryMessage, Modifier.weight(0.65f),
                        )
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        ChatHistoryList(
                            chats, selectedChatId, dateFmt, onSelectChat,
                            { pendingDeleteChat = it }, Modifier.fillMaxWidth(),
                        )
                        ChatTranscript(
                            messages, isSubmitting, optimisticPrompt, onRetryMessage, Modifier.fillMaxWidth(),
                        )
                    }
                }
            }

            if (!instantConfigured) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = EditorialCorner,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth().testTag("admin_ai_not_connected"),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            "התשובה המיידית עוד לא חוברה",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                        if (queueOffer == null) {
                            Text(
                                "כתבו שאלה למטה ולחצו שלח. אז תתבקשו לאשר שליחה דרך התור; התשובה עלולה לקחת כמה דקות, לא מיידית.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            Text(
                                "לשלוח את השאלה ״${queueOffer.question}״ דרך התור הקיים? " +
                                    "התשובה עלולה לקחת כמה דקות.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = onConfirmQueue,
                                    shape = EditorialPillCorner,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .testTag("admin_ai_queue_confirm_button"),
                                ) {
                                    Text("שלח דרך התור")
                                }
                                OutlinedButton(
                                    onClick = onDismissQueue,
                                    shape = EditorialPillCorner,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp),
                                ) { Text("ביטול") }
                            }
                        }
                    }
                }
            }

            if (streamState.isStreaming || streamState.partialText.isNotBlank() ||
                streamState.errorMessage != null || streamState.stopped ||
                streamState.suggestion != null
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = EditorialCorner,
                    border = BorderStroke(1.dp, AiPulseIconViolet.copy(alpha = 0.55f)),
                    modifier = Modifier.fillMaxWidth().testTag("admin_ai_stream_surface"),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            "AI Pulse · עוזר מנהל",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        if (streamState.pendingQuestion.isNotBlank()) {
                            Text(
                                "אתה: ${streamState.pendingQuestion}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (streamState.partialText.isNotBlank()) {
                            Text(
                                streamState.partialText,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                        when {
                            streamState.isStreaming -> Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                )
                                Text(
                                    if (streamState.partialText.isBlank()) {
                                        "ה-AI מקליד…"
                                    } else {
                                        "ה-AI ממשיך לכתוב…"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Spacer(Modifier.weight(1f))
                                OutlinedButton(
                                    onClick = onStopStream,
                                    shape = EditorialPillCorner,
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("admin_ai_stop_button"),
                                ) { Text("עצור") }
                            }
                            streamState.stopped -> Text(
                                if (streamState.partialText.isBlank()) "התשובה נעצרה. החלק שהתקבל נשמר בשיחה." else "התשובה נעצרה, אך לא נשמרה בהיסטוריה.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            streamState.errorMessage != null -> Text(
                                streamState.errorMessage,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        if (!streamState.isStreaming &&
                            streamState.retryUserMessage != null
                        ) {
                            OutlinedButton(
                                onClick = { onRetryMessage(streamState.retryUserMessage) },
                                enabled = !isSubmitting,
                                shape = EditorialPillCorner,
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("admin_ai_stream_retry_button"),
                            ) { Text("נסה שוב (בלי לשכפל את השאלה)") }
                        }
                        val suggestion = streamState.suggestion
                        if (suggestion != null && !streamState.isStreaming) {
                            OutlinedButton(
                                onClick = { onRequestAction(suggestion) },
                                shape = EditorialPillCorner,
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("admin_ai_suggestion_button"),
                            ) {
                                Text(
                                    "פעולה מוצעת: ${suggestion.label} (דורש אישור)",
                                    style = MaterialTheme.typography.labelMedium,
                                )
                            }
                        }
                    }
                }
            }

            if (chats.isEmpty() && requests.any { it.chatId.isBlank() }) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("בקשות ישנות", style = MaterialTheme.typography.titleSmall)
                    requests.filter { it.chatId.isBlank() }.take(3).forEach { request ->
                        Surface(
                            color = MaterialTheme.colorScheme.surface,
                            shape = EditorialCorner,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    request.question.ifBlank { request.prompt.ifBlank { request.actionLabel } },
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                Text(
                                    text = when (request.status) {
                                        "pending" -> "ממתין לעיבוד"
                                        "processing" -> "בעיבוד"
                                        "done" -> request.answer.ifBlank { request.response.ifBlank { "הושלם" } }
                                        else -> adminAiErrorMessage(request.errorMessage)
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }

            // Confirmed management actions (NEVER run without confirmation dialog)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = AiPulseIconViolet.copy(alpha = 0.10f),
                        contentColor = AiPulseMastheadViolet,
                    ),
                    border = BorderStroke(1.dp, AiPulseIconViolet.copy(alpha = 0.55f)),
                    onClick = { onRequestAction(AdminSuggestedAction("check_server", "בדיקת שרת")) },
                    shape = EditorialPillCorner,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) { Text("בדיקת שרת", style = MaterialTheme.typography.labelMedium) }
                OutlinedButton(
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = AiPulseIconViolet.copy(alpha = 0.10f),
                        contentColor = AiPulseMastheadViolet,
                    ),
                    border = BorderStroke(1.dp, AiPulseIconViolet.copy(alpha = 0.55f)),
                    onClick = { onRequestAction(AdminSuggestedAction("trigger_scan", "הפעלת סריקת כתבות")) },
                    shape = EditorialPillCorner,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) { Text("הפעל סריקה", style = MaterialTheme.typography.labelMedium) }
                OutlinedButton(
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = AiPulseIconViolet.copy(alpha = 0.10f),
                        contentColor = AiPulseMastheadViolet,
                    ),
                    border = BorderStroke(1.dp, AiPulseIconViolet.copy(alpha = 0.55f)),
                    onClick = { onRequestAction(AdminSuggestedAction("pause_notifications", "עצירת התראות לשעה")) },
                    shape = EditorialPillCorner,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) { Text("עצור התראות", style = MaterialTheme.typography.labelMedium) }
            }

            if (requests.any { it.type == "action" || it.chatId.isBlank() }) {
                HairlineRule()
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    requests.filter { it.type == "action" || it.chatId.isBlank() }.take(6).forEach { req ->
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
                                text = req.question.ifBlank { req.prompt.ifBlank { req.actionLabel } },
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
                                        text = adminAiErrorMessage(req.errorMessage),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                                else -> {
                                    if (req.answer.isNotBlank()) {
                                        Text(
                                            text = req.answer.ifBlank { req.response },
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

            if (submissionError != null) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = EditorialCorner,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = submissionError,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }

            if (queueOffer != null) {
                Text(
                    "אשרו או בטלו את שליחת התור למעלה כדי לכתוב שאלה חדשה.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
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
                    // Typing the next question is allowed while an answer
                    // streams; sending is blocked until it finishes/stops.
                    enabled = true,
                    shape = EditorialPillCorner,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(
                        onSend = { if (prompt.isNotBlank() && !isSubmitting) onSendPrompt() },
                    ),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surface,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                        focusedBorderColor = MaterialTheme.colorScheme.onBackground,
                        unfocusedBorderColor = MaterialTheme.colorScheme.outline,
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 56.dp)
                        .bringIntoViewRequester(bringIntoViewRequester)
                        .onFocusEvent { state ->
                            if (state.isFocused) scope.launch { bringIntoViewRequester.bringIntoView() }
                        }
                        .testTag("admin_ai_prompt_input"),
                )
                Button(
                    onClick = onSendPrompt,
                    enabled = prompt.isNotBlank() && !isSubmitting,
                    shape = EditorialPillCorner,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AiPulseMastheadViolet,
                        contentColor = Color.White,
                        disabledContainerColor = AiPulseIconViolet.copy(alpha = 0.35f),
                        disabledContentColor = Color.White,
                    ),
                    modifier = Modifier.heightIn(min = 56.dp).testTag("admin_ai_send_button"),
                ) {
                    if (isSubmitting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                            color = Color.White,
                        )
                    } else {
                        Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text(if (submissionError != null) "נסה שוב" else "שלח")
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = AiPulseIconCyan.copy(alpha = 0.12f),
                        contentColor = AiPulseMastheadCyan,
                    ),
                    border = BorderStroke(1.dp, AiPulseIconCyan.copy(alpha = 0.65f)),
                    onClick = { onQuickPrompt("סכם את מצב השרת והשגיאות האחרונות") },
                    enabled = !isSubmitting,
                    shape = EditorialPillCorner,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) { Text("סיכום שרת", style = MaterialTheme.typography.labelSmall) }
                OutlinedButton(
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = AiPulseIconPink.copy(alpha = 0.10f),
                        contentColor = AiPulseMastheadPink,
                    ),
                    border = BorderStroke(1.dp, AiPulseIconPink.copy(alpha = 0.55f)),
                    onClick = { onQuickPrompt("בדוק אם יש עומס או בעיות בקריאת המקורות") },
                    enabled = !isSubmitting,
                    shape = EditorialPillCorner,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) { Text("אבחון מקורות", style = MaterialTheme.typography.labelSmall) }
            }

            }

            val deleteTarget = pendingDeleteChat
            if (deleteTarget != null) {
                AlertDialog(
                    onDismissRequest = { pendingDeleteChat = null },
                    shape = EditorialDialogCorner,
                    title = { Text("מחיקת שיחה") },
                    text = { Text("למחוק לצמיתות את השיחה ״${deleteTarget.title}״ ואת כל ההודעות שבה?") },
                    confirmButton = {
                        Button(
                            onClick = {
                                pendingDeleteChat = null
                                onDeleteChat(deleteTarget.id)
                            },
                            shape = EditorialPillCorner,
                        ) { Text("מחק שיחה") }
                    },
                    dismissButton = {
                        TextButton(onClick = { pendingDeleteChat = null }) { Text("ביטול") }
                    },
                )
            }
        }
    }
}

@Composable
private fun ChatHistoryList(
    chats: List<AdminAiChat>,
    selectedChatId: String?,
    dateFmt: SimpleDateFormat,
    onSelectChat: (String?) -> Unit,
    onDeleteChat: (AdminAiChat) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .heightIn(max = 280.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (chats.isEmpty()) {
            Text(
                "אין שיחות שמורות עדיין. שליחת שאלה תיצור שיחה חדשה.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            chats.forEach { chat ->
                val selected = chat.id == selectedChatId
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = EditorialCorner,
                    border = BorderStroke(
                        width = 1.dp,
                        color = if (selected) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.outline,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelectChat(chat.id) },
                ) {
                    Row(
                        modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                chat.title.ifBlank { "שיחה ללא כותרת" },
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = buildString {
                                    if (chat.articleTitle.isNotBlank()) {
                                        append("על כתבה: ${chat.articleTitle} · ")
                                    }
                                    append(chat.updatedAt?.toDate()?.let(dateFmt::format) ?: "עכשיו")
                                    append(" · ")
                                    append(chat.lastMessagePreview)
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        IconButton(
                            onClick = { onDeleteChat(chat) },
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(Icons.Rounded.DeleteOutline, contentDescription = "מחיקת שיחה")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatTranscript(
    messages: List<AdminAiChatMessage>,
    isSubmitting: Boolean,
    optimisticPrompt: String?,
    onRetryMessage: (AdminAiChatMessage) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scrollState = rememberScrollState()
    LaunchedEffect(messages.size, scrollState.maxValue) {
        scrollState.animateScrollTo(scrollState.maxValue)
    }
    Column(
        modifier = modifier
            .heightIn(min = 110.dp, max = 420.dp)
            .verticalScroll(scrollState)
            .background(AiPulseIconViolet.copy(alpha = 0.05f), EditorialCorner)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (messages.isEmpty()) {
            Text(
                "כתבו שאלה למנהל כדי להתחיל. ההודעות והתשובות יישמרו כאן.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            messages.forEachIndexed { messageIndex, message ->
                val isUser = message.role == "user"
                val previousUserMessage = messages
                    .take(messageIndex)
                    .lastOrNull { it.role == "user" }
                Surface(
                    color = if (isUser) AiPulseIconViolet.copy(alpha = 0.13f) else MaterialTheme.colorScheme.surface,
                    shape = EditorialCorner,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            if (isUser) "דודי" else "AI Pulse · עוזר מנהל",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        if (message.content.isNotBlank()) {
                            Text(message.content, style = MaterialTheme.typography.bodySmall)
                        }
                        val isStuck = message.status in setOf("pending", "processing") &&
                            message.createdAt?.toDate()?.time?.let {
                                System.currentTimeMillis() - it > 10L * 60L * 1000L
                            } == true
                        when (message.status) {
                            "pending" -> Text(
                                if (isStuck) "הבקשה מתעכבת. אפשר לנסות שוב." else "נשלח, ה-AI חושב… ממתין לעיבוד",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isStuck) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            "processing" -> Text(
                                if (isStuck) "העיבוד נתקע. אפשר לנסות שוב." else "ה-AI מעבד את הבקשה…",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isStuck) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            "stopped" -> {
                                Text(
                                    "התשובה נעצרה.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                if (!isUser && previousUserMessage != null) {
                                    OutlinedButton(
                                        onClick = { onRetryMessage(previousUserMessage) },
                                        enabled = !isSubmitting,
                                        shape = EditorialPillCorner,
                                        modifier = Modifier.heightIn(min = 48.dp),
                                    ) { Text("נסה שוב") }
                                }
                            }
                            "error" -> {
                                Text(
                                    adminAiErrorMessage(message.errorMessage),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.error,
                                )
                                val retryTarget = if (isUser) message else previousUserMessage
                                if (retryTarget != null) {
                                    OutlinedButton(
                                        onClick = { onRetryMessage(retryTarget) },
                                        enabled = !isSubmitting,
                                        shape = EditorialPillCorner,
                                        modifier = Modifier.heightIn(min = 48.dp),
                                    ) {
                                        Text("נסה שוב")
                                    }
                                }
                                if (isSubmitting && !optimisticPrompt.isNullOrBlank() &&
                                    messages.none { it.role == "user" && it.content == optimisticPrompt }
                                ) {
                                    Surface(
                                        color = MaterialTheme.colorScheme.surfaceVariant,
                                        shape = EditorialCorner,
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Text("דודי", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                            Text(optimisticPrompt, style = MaterialTheme.typography.bodySmall)
                                            Text("נשלח, ה-AI חושב…", style = MaterialTheme.typography.labelSmall)
                                        }
                                    }
                                }
                            }
                        }
                        if (isStuck && isUser) {
                            OutlinedButton(
                                onClick = { onRetryMessage(message) },
                                enabled = !isSubmitting,
                                shape = EditorialPillCorner,
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) { Text("נסה שוב") }
                        }
                    }
                }
            }
        }
    }
}

private fun adminAiErrorMessage(raw: String): String =
    raw.takeIf { message -> message.any { it in '\u0590'..'\u05FF' } }
        ?: "עיבוד הבקשה נכשל בשרת. אפשר לנסות שוב."

@Composable
private fun AdminKpiBox(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = AiPulseIconViolet.copy(alpha = 0.07f),
        shape = EditorialPanelCorner,
        border = BorderStroke(1.dp, AiPulseIconViolet.copy(alpha = 0.35f)),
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
                color = AiPulseMastheadViolet,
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
        color = MaterialTheme.colorScheme.surface,
        shape = EditorialPanelCorner,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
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
        color = MaterialTheme.colorScheme.surface,
        shape = EditorialPanelCorner,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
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


/**
 * General free-form AI chat for the admin only, opened from the AI tab next to
 * "קריאה" and "שמורים". Same queue/history/memory as the admin screen; not
 * limited to articles or management actions. Callers must only show this to
 * the verified admin, and Firestore rules block everyone else regardless.
 */
@Composable
fun AdminAiChatScreen(
    adminAiRequests: List<AdminAiRequest>,
    adminAiChats: List<AdminAiChat>,
    adminAiChatMessages: List<AdminAiChatMessage>,
    selectedAdminAiChatId: String?,
    adminAiMemory: AdminAiMemory?,
    isSubmittingAdminAi: Boolean,
    adminAiSubmissionError: String?,
    onAskAdminAi: (String, () -> Unit) -> Unit,
    onSelectAdminAiChat: (String?) -> Unit,
    onNewAdminAiChat: () -> Unit,
    onDeleteAdminAiChat: (String) -> Unit,
    onRetryAdminAiMessage: (AdminAiChatMessage) -> Unit,
    adminAiInstantConfigured: Boolean = false,
    adminAiStreamState: AdminAiStreamUiState = AdminAiStreamUiState(),
    adminAiQueueOffer: AdminAiQueueOffer? = null,
    onConfirmAdminAiQueue: () -> Unit = {},
    onDismissAdminAiQueue: () -> Unit = {},
    onStopAdminAiStream: () -> Unit = {},
    onConfirmAdminAction: (String, String?, String?, String?) -> Unit,
    onDeleteAdminAiMemory: () -> Unit,
) {
    var aiPrompt by remember { mutableStateOf("") }
    var pendingAdminAiPrompt by remember { mutableStateOf<String?>(null) }
    var pendingAction by remember { mutableStateOf<AdminSuggestedAction?>(null) }
    var confirmDeleteMemory by remember { mutableStateOf(false) }
    val dateFmt = remember {
        SimpleDateFormat("dd/MM/yyyy HH:mm", Locale("he", "IL")).apply {
            timeZone = TimeZone.getTimeZone("Asia/Jerusalem")
        }
    }
    LaunchedEffect(adminAiSubmissionError) {
        if (adminAiSubmissionError != null) pendingAdminAiPrompt = null
    }
    LaunchedEffect(adminAiQueueOffer) {
        if (adminAiQueueOffer != null) pendingAdminAiPrompt = null
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .imePadding()
            .navigationBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.horizontalGradient(
                        listOf(
                            AiPulseMastheadCyan,
                            AiPulseMastheadViolet,
                            AiPulseMastheadPink,
                            AiPulseMastheadCoral,
                        )
                    )
                )
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Surface(
                color = Color.White,
                shape = EditorialCorner,
                modifier = Modifier.size(52.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = "אייקון AI",
                        tint = AiPulseIconViolet,
                        modifier = Modifier.size(30.dp),
                    )
                }
            }
            Column {
                Text(
                    text = "AI למנהל",
                    style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                    color = Color.White,
                )
                Text(
                    text = "אפשר לשאול כל דבר. השיחות והזיכרון נשמרים רק עבורך.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White.copy(alpha = 0.88f),
                )
            }
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .widthIn(max = 1120.dp)
                .align(Alignment.CenterHorizontally),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item(key = "admin_ai_memory") {
                Surface(
                    color = AiPulseIconViolet.copy(alpha = 0.07f),
                    shape = EditorialPanelCorner,
                    border = BorderStroke(1.dp, AiPulseIconViolet.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth().testTag("admin_ai_memory_card"),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "מה ה-AI זוכר",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                color = AiPulseMastheadViolet,
                            )
                            if (!adminAiMemory?.summary.isNullOrBlank()) {
                                TextButton(onClick = { confirmDeleteMemory = true }) {
                                    Icon(
                                        imageVector = Icons.Rounded.DeleteOutline,
                                        contentDescription = null,
                                        tint = AiPulseMastheadPink,
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text("מחק זיכרון", color = AiPulseMastheadPink)
                                }
                            }
                        }
                        val summary = adminAiMemory?.summary?.trim().orEmpty()
                        Text(
                            text = if (summary.isBlank()) {
                                "עדיין אין זיכרון שמור. אחרי שיחות, ה-AI ישמור כאן תקציר קצר כדי להמשיך איתך טבעי. סיסמאות ומפתחות לא נשמרים."
                            } else {
                                summary
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        val updated = adminAiMemory?.updatedAt?.toDate()
                        if (updated != null && summary.isNotBlank()) {
                            Text(
                                text = "עודכן: ${dateFmt.format(updated)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            item(key = "admin_ai_general_chat") {
                AdminAiAssistantCard(
                    requests = adminAiRequests,
                    chats = adminAiChats,
                    messages = adminAiChatMessages,
                    selectedChatId = selectedAdminAiChatId,
                    isSubmitting = isSubmittingAdminAi,
                    submissionError = adminAiSubmissionError,
                    dateFmt = dateFmt,
                    prompt = aiPrompt,
                    optimisticPrompt = pendingAdminAiPrompt,
                    onPromptChange = { aiPrompt = it },
                    onSendPrompt = {
                        val clean = aiPrompt.trim()
                        if (clean.isNotEmpty()) {
                            pendingAdminAiPrompt = clean
                            onAskAdminAi(clean) {
                                aiPrompt = ""
                                pendingAdminAiPrompt = null
                            }
                        }
                    },
                    onQuickPrompt = { quick ->
                        pendingAdminAiPrompt = quick
                        onAskAdminAi(quick) { pendingAdminAiPrompt = null }
                    },
                    onRequestAction = { action -> pendingAction = action },
                    onSelectChat = onSelectAdminAiChat,
                    onNewChat = onNewAdminAiChat,
                    onDeleteChat = onDeleteAdminAiChat,
                    onRetryMessage = onRetryAdminAiMessage,
                    instantConfigured = adminAiInstantConfigured,
                    streamState = adminAiStreamState,
                    queueOffer = adminAiQueueOffer,
                    onConfirmQueue = onConfirmAdminAiQueue,
                    onDismissQueue = onDismissAdminAiQueue,
                    onStopStream = onStopAdminAiStream,
                )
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
                ) { Text("אישור וביצוע") }
            },
            dismissButton = {
                TextButton(onClick = { pendingAction = null }) { Text("ביטול") }
            },
        )
    }

    if (confirmDeleteMemory) {
        AlertDialog(
            onDismissRequest = { confirmDeleteMemory = false },
            shape = EditorialDialogCorner,
            title = { Text("למחוק את זיכרון ה-AI?") },
            text = { Text("התקציר שה-AI זוכר יימחק. היסטוריית השיחות עצמה לא תימחק.") },
            confirmButton = {
                Button(
                    onClick = {
                        confirmDeleteMemory = false
                        onDeleteAdminAiMemory()
                    },
                    shape = EditorialPillCorner,
                    colors = ButtonDefaults.buttonColors(containerColor = AiPulseMastheadPink),
                ) { Text("מחק זיכרון") }
            },
            dismissButton = {
                TextButton(onClick = { confirmDeleteMemory = false }) { Text("ביטול") }
            },
        )
    }
}
