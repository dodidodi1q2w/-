package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.ServerHealth
import com.example.data.UserProfile
import com.example.ui.components.ErrorRetryCard
import com.example.ui.components.HairlineRule
import com.example.ui.components.KickerLabel
import com.example.ui.components.SectionHeading
import com.example.ui.components.UserAvatarCircle
import com.example.ui.theme.EditorialCorner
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
    onRefresh: () -> Unit,
    onBack: () -> Unit,
) {
    BackHandler(onBack = onBack)

    var searchQuery by remember { mutableStateOf("") }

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
                                shape = EditorialCorner,
                                colors = OutlinedTextFieldDefaults.colors(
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
}

@Composable
private fun AdminKpiBox(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .background(MaterialTheme.colorScheme.surface, EditorialCorner)
            .border(1.dp, MaterialTheme.colorScheme.outline, EditorialCorner)
            .padding(16.dp),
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

@Composable
private fun ServerHealthCard(
    state: DataState<ServerHealth?>,
    dateFmt: SimpleDateFormat,
) {
    var showErrors by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface, EditorialCorner)
            .border(1.dp, MaterialTheme.colorScheme.outline, EditorialCorner)
            .padding(16.dp)
            .testTag("admin_server_health_card"),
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

@Composable
private fun HealthMetric(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .background(MaterialTheme.colorScheme.surfaceVariant, EditorialCorner)
            .padding(horizontal = 10.dp, vertical = 8.dp),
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
