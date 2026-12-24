package com.example.ui.screens

import android.app.TimePickerDialog
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.outlined.AccessTime
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.CloudQueue
import androidx.compose.material.icons.outlined.EventBusy
import androidx.compose.material.icons.outlined.FormatSize
import androidx.compose.material.icons.outlined.Interests
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.NotificationsPaused
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.PauseCircleOutline
import androidx.compose.material.icons.outlined.PersonOutline
import androidx.compose.material.icons.outlined.PlayCircleOutline
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material.icons.outlined.WbTwilight
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.MAX_DAILY_NOTIFICATION_LIMIT
import com.example.data.MIN_DAILY_NOTIFICATION_LIMIT
import com.example.data.NotificationPauseMode
import com.example.data.NotificationSettings
import com.example.data.ReaderInterest
import com.example.data.TextScaleOption
import com.example.data.ThemeMode
import com.example.notifications.describeNotificationStatus
import com.example.ui.components.HairlineRule
import com.example.ui.theme.EditorialCorner
import com.example.ui.theme.EditorialPanelCorner
import com.example.ui.theme.EditorialPillCorner
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NotificationSettingsScreen(
    settings: NotificationSettings,
    themeMode: ThemeMode,
    textScale: TextScaleOption,
    selectedInterests: Set<String>,
    userEmail: String?,
    onSetThemeMode: (ThemeMode) -> Unit,
    onSetTextScale: (TextScaleOption) -> Unit,
    onToggleInterest: (String) -> Unit,
    onSetNewsTopic: (Boolean) -> Unit,
    onSetMorningDigest: (Boolean) -> Unit,
    onSetWonderTopic: (Boolean) -> Unit,
    onSetImportantOnly: (Boolean) -> Unit,
    onPauseOneHour: () -> Unit,
    onPauseUntilMorning: () -> Unit,
    onTurnOffUntilReenabled: () -> Unit,
    onResumeNotifications: () -> Unit,
    onSetDailyLimit: (Int) -> Unit,
    onSetQuietHoursEnabled: (Boolean) -> Unit,
    onSetQuietStart: (Int, Int) -> Unit,
    onSetQuietEnd: (Int, Int) -> Unit,
    onSetShabbatQuiet: (Boolean) -> Unit,
    onSendTestNotification: () -> Unit,
    onSignOut: () -> Unit,
    onBack: () -> Unit,
) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current

    fun formatTime(hour: Int, minute: Int): String =
        String.format(Locale.US, "%02d:%02d", hour, minute)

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
                modifier = Modifier.testTag("settings_back_button"),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "חזרה",
                    tint = MaterialTheme.colorScheme.onBackground,
                )
            }
            Text(
                text = "הגדרות",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onBackground,
            )
        }
        HairlineRule()

        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.TopCenter,
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 1000.dp),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(26.dp),
            ) {
                item(key = "header") {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "הגדרות",
                            style = MaterialTheme.typography.headlineLarge,
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                        Text(
                            text = "מראה, תחומי עניין, התראות וחשבון",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                // 1. מראה (מצב תצוגה וגודל טקסט) — רצועות סגמנט רכות ללא קופסאות מרובעות
                item(key = "appearance") {
                    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        SettingsSectionHeader(
                            icon = Icons.Outlined.Palette,
                            title = "מראה וקריאה",
                        )

                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "מצב תצוגה",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onBackground,
                            )
                            Surface(
                                color = MaterialTheme.colorScheme.surface,
                                shape = EditorialCorner,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                tonalElevation = 0.dp,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(4.dp),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    ThemeMode.entries.forEach { mode ->
                                        val selected = mode == themeMode
                                        EditorialSegmentOption(
                                            label = mode.labelHebrew,
                                            selected = selected,
                                            onClick = { onSetThemeMode(mode) },
                                            modifier = Modifier
                                                .weight(1f)
                                                .testTag("theme_mode_${mode.name}"),
                                        )
                                    }
                                }
                            }
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.FormatSize,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    text = "גודל טקסט",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onBackground,
                                )
                            }
                            Surface(
                                color = MaterialTheme.colorScheme.surface,
                                shape = EditorialCorner,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                tonalElevation = 0.dp,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(4.dp),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    TextScaleOption.entries.forEach { opt ->
                                        val selected = opt == textScale
                                        EditorialSegmentOption(
                                            label = opt.labelHebrew,
                                            selected = selected,
                                            onClick = { onSetTextScale(opt) },
                                            modifier = Modifier
                                                .weight(1f)
                                                .testTag("text_scale_${opt.name}"),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // 2. תחומי עניין — גלולות בחירה רכות
                item(key = "interests") {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        HairlineRule()
                        SettingsSectionHeader(
                            icon = Icons.Outlined.Interests,
                            title = "תחומי עניין",
                            subtitle = "משפיע על סדר הגיליון",
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            ReaderInterest.entries.forEach { interest ->
                                val selected = interest.id in selectedInterests
                                Surface(
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.onBackground
                                    } else {
                                        MaterialTheme.colorScheme.surface
                                    },
                                    shape = EditorialPillCorner,
                                    border = if (selected) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                    tonalElevation = 0.dp,
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .clip(EditorialPillCorner)
                                        .clickable { onToggleInterest(interest.id) }
                                        .testTag("interest_${interest.id}"),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        if (selected) {
                                            Icon(
                                                imageVector = Icons.Rounded.Check,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.background,
                                                modifier = Modifier.size(16.dp),
                                            )
                                        }
                                        Text(
                                            text = interest.labelHebrew,
                                            style = MaterialTheme.typography.labelMedium.copy(
                                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                            ),
                                            color = if (selected) {
                                                MaterialTheme.colorScheme.background
                                            } else {
                                                MaterialTheme.colorScheme.onSurface
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // 3. בקרת התראות מהירה — משטח טונאלי נקי ללא מסגרת חדה
                item(key = "notification_pause_controls") {
                    val (isPausedNow, statusLine) = remember(settings) {
                        describeNotificationStatus(settings)
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        HairlineRule()
                        SettingsSectionHeader(
                            icon = if (isPausedNow) Icons.Outlined.NotificationsPaused else Icons.Outlined.NotificationsActive,
                            title = "בקרת התראות מהירה",
                        )

                        Surface(
                            color = MaterialTheme.colorScheme.surface,
                            shape = EditorialPanelCorner,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            tonalElevation = 0.dp,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = if (isPausedNow) "מצב כעת: מושהה / כבוי" else "מצב כעת: פעיל",
                                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                        color = if (isPausedNow) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onBackground
                                        },
                                    )
                                    Text(
                                        text = statusLine,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    FilledTonalButton(
                                        onClick = onPauseOneHour,
                                        shape = EditorialPillCorner,
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 48.dp)
                                            .testTag("notif_pause_1h_button"),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.PauseCircleOutline,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            text = "עצירה לשעה",
                                            style = MaterialTheme.typography.labelMedium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    FilledTonalButton(
                                        onClick = onPauseUntilMorning,
                                        shape = EditorialPillCorner,
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 48.dp)
                                            .testTag("notif_pause_morning_button"),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.WbTwilight,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            text = "עד מחר בבוקר",
                                            style = MaterialTheme.typography.labelMedium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    FilledTonalButton(
                                        onClick = onTurnOffUntilReenabled,
                                        shape = EditorialPillCorner,
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 48.dp)
                                            .testTag("notif_pause_off_button"),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.NotificationsOff,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            text = "כיבוי עד הדלקה",
                                            style = MaterialTheme.typography.labelMedium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    if (settings.pauseMode != NotificationPauseMode.NONE) {
                                        Button(
                                            onClick = onResumeNotifications,
                                            shape = EditorialPillCorner,
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = MaterialTheme.colorScheme.onBackground,
                                                contentColor = MaterialTheme.colorScheme.background,
                                            ),
                                            modifier = Modifier
                                                .weight(1f)
                                                .heightIn(min = 48.dp)
                                                .testTag("notif_resume_button"),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Outlined.PlayCircleOutline,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp),
                                            )
                                            Spacer(Modifier.width(6.dp))
                                            Text(
                                                text = "הפעל מחדש",
                                                style = MaterialTheme.typography.labelMedium,
                                                maxLines = 1,
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        SettingsToggleRow(
                            icon = Icons.Outlined.StarOutline,
                            title = "רק חידושים ומודלים חשובים",
                            subtitle = "שלח התראה רק על מודל חדש, כלי משמעותי או פריצת דרך (חשיבות 8+)",
                            checked = settings.importantOnlyNotifications,
                            onCheckedChange = onSetImportantOnly,
                            testTag = "toggle_important_only",
                        )
                    }
                }

                // 4. התראות — רשימת הגדרות נקייה עם מפרידים דקים
                item(key = "notifications") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        HairlineRule()
                        SettingsSectionHeader(
                            icon = Icons.Outlined.Bolt,
                            title = "נושאי התראות ותזמון",
                            subtitle = "שורה עובדתית אחת, ללא אימוג׳י",
                        )

                        SettingsToggleRow(
                            icon = Icons.Outlined.Bolt,
                            title = "מבזקים",
                            subtitle = "ידיעות מרכזיות מחוללות שינוי בעולם הבינה המלאכותית",
                            checked = settings.newsTopicEnabled,
                            onCheckedChange = onSetNewsTopic,
                            testTag = "toggle_topic_news",
                        )
                        HairlineRule()
                        SettingsToggleRow(
                            icon = Icons.Outlined.WbSunny,
                            title = "סיכום בוקר",
                            subtitle = "תמצית יומית קצרה ב-3 דקות קריאה",
                            checked = settings.morningDigestEnabled,
                            onCheckedChange = onSetMorningDigest,
                            testTag = "toggle_morning_digest",
                        )
                        HairlineRule()
                        SettingsToggleRow(
                            icon = Icons.Outlined.AutoAwesome,
                            title = "דברים יפים",
                            subtitle = "מדע, חלל, רובוטיקה וסיפורים מעוררי עניין",
                            checked = settings.wonderTopicEnabled,
                            onCheckedChange = onSetWonderTopic,
                            testTag = "toggle_topic_wonder",
                        )
                        HairlineRule()

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "מגבלה יומית",
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                    color = MaterialTheme.colorScheme.onBackground,
                                )
                                Text(
                                    text = "${settings.dailyLimit} ביום",
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                            Slider(
                                value = settings.dailyLimit.toFloat(),
                                onValueChange = { onSetDailyLimit(it.roundToInt()) },
                                valueRange = MIN_DAILY_NOTIFICATION_LIMIT.toFloat()..MAX_DAILY_NOTIFICATION_LIMIT.toFloat(),
                                colors = SliderDefaults.colors(
                                    thumbColor = MaterialTheme.colorScheme.primary,
                                    activeTrackColor = MaterialTheme.colorScheme.primary,
                                    inactiveTrackColor = MaterialTheme.colorScheme.surfaceVariant,
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("daily_limit_slider"),
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = "1",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Normal),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    text = "נשלחו היום: ${settings.notificationsSentToday} מתוך ${settings.dailyLimit}",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Normal),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    text = "100",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Normal),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }

                        HairlineRule()
                        SettingsToggleRow(
                            icon = Icons.Outlined.Bedtime,
                            title = "שעות שקט",
                            subtitle = "ללא התראות בין ${formatTime(settings.quietStartHour, settings.quietStartMinute)} ל-${formatTime(settings.quietEndHour, settings.quietEndMinute)}",
                            checked = settings.quietHoursEnabled,
                            onCheckedChange = onSetQuietHoursEnabled,
                            testTag = "toggle_quiet_hours",
                        )
                        if (settings.quietHoursEnabled) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                QuietTimeButton(
                                    label = "התחלה",
                                    value = formatTime(settings.quietStartHour, settings.quietStartMinute),
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        TimePickerDialog(
                                            context,
                                            { _, h, m -> onSetQuietStart(h, m) },
                                            settings.quietStartHour,
                                            settings.quietStartMinute,
                                            true,
                                        ).show()
                                    },
                                )
                                QuietTimeButton(
                                    label = "סיום",
                                    value = formatTime(settings.quietEndHour, settings.quietEndMinute),
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        TimePickerDialog(
                                            context,
                                            { _, h, m -> onSetQuietEnd(h, m) },
                                            settings.quietEndHour,
                                            settings.quietEndMinute,
                                            true,
                                        ).show()
                                    },
                                )
                            }
                        }

                        HairlineRule()
                        SettingsToggleRow(
                            icon = Icons.Outlined.EventBusy,
                            title = "שקט בשבת",
                            subtitle = "ללא התראות משישי ב-16:00 עד מוצאי שבת ב-20:30",
                            checked = settings.shabbatQuietEnabled,
                            onCheckedChange = onSetShabbatQuiet,
                            testTag = "toggle_shabbat_quiet",
                        )

                        Spacer(Modifier.height(6.dp))
                        Button(
                            onClick = onSendTestNotification,
                            shape = EditorialPillCorner,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.onBackground,
                                contentColor = MaterialTheme.colorScheme.background,
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("send_test_notification_button"),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.Send,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text("שלח התראת ניסיון", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }

                // 5. שירות ותשתית
                item(key = "infrastructure") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        HairlineRule()
                        SettingsSectionHeader(
                            icon = Icons.Outlined.CloudQueue,
                            title = "שירות ותשתית",
                        )
                        Text(
                            text = "המהדורה פועלת על תוכנית Spark החינמית של Firebase. איסוף הכתבות מבוצע אוטומטית כל 5 דקות באמצעות GitHub Actions.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                // 6. חשבון
                item(key = "account") {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        HairlineRule()
                        SettingsSectionHeader(
                            icon = Icons.Outlined.PersonOutline,
                            title = "חשבון",
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "חשבון Google",
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                    color = MaterialTheme.colorScheme.onBackground,
                                )
                                Text(
                                    text = userEmail ?: "—",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Spacer(Modifier.width(12.dp))
                            FilledTonalButton(
                                onClick = onSignOut,
                                shape = EditorialPillCorner,
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("sign_out_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.Logout,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(6.dp))
                                Text("התנתקות", style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsSectionHeader(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(19.dp),
            )
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.primary,
            )
        }
        if (!subtitle.isNullOrBlank()) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Normal),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun EditorialSegmentOption(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = if (selected) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(9.dp),
        tonalElevation = 0.dp,
        modifier = modifier
            .height(48.dp)
            .clip(RoundedCornerShape(9.dp))
            .clickable(onClick = onClick),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                ),
                color = if (selected) {
                    MaterialTheme.colorScheme.background
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun SettingsToggleRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onBackground,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = MaterialTheme.colorScheme.background,
                checkedTrackColor = MaterialTheme.colorScheme.primary,
                uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
                uncheckedTrackColor = MaterialTheme.colorScheme.surfaceVariant,
                uncheckedBorderColor = MaterialTheme.colorScheme.outline,
            ),
            modifier = Modifier.testTag(testTag),
        )
    }
}

@Composable
private fun QuietTimeButton(
    label: String,
    value: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = EditorialCorner,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        tonalElevation = 0.dp,
        modifier = modifier
            .height(48.dp)
            .clip(EditorialCorner)
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.AccessTime,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = value,
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onBackground,
            )
        }
    }
}
