package com.example.ui.screens

import android.app.TimePickerDialog
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.MAX_DAILY_NOTIFICATION_LIMIT
import com.example.data.MIN_DAILY_NOTIFICATION_LIMIT
import com.example.data.NotificationSettings
import com.example.data.ReaderInterest
import com.example.data.TextScaleOption
import com.example.data.ThemeMode
import com.example.ui.components.HairlineRule
import com.example.ui.components.SectionHeading
import com.example.ui.theme.EditorialCorner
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
                    .widthIn(max = 680.dp),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(24.dp),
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

            // 1. מראה (בהיר, כהה, אוטומטי; 4 דרגות גודל טקסט)
            item(key = "appearance") {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    SectionHeading(title = "מראה")

                    Text(
                        text = "מצב תצוגה",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ThemeMode.entries.forEach { mode ->
                            val selected = mode == themeMode
                            EditorialChoiceButton(
                                label = mode.labelHebrew,
                                selected = selected,
                                onClick = { onSetThemeMode(mode) },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("theme_mode_${mode.name}"),
                            )
                        }
                    }

                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "גודל טקסט",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        TextScaleOption.entries.forEach { opt ->
                            val selected = opt == textScale
                            EditorialChoiceButton(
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

            // 2. תחומי עניין
            item(key = "interests") {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SectionHeading(title = "תחומי עניין", subtitle = "משפיע על סדר הגיליון")
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ReaderInterest.entries.forEach { interest ->
                            val selected = interest.id in selectedInterests
                            Box(
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .border(
                                        1.dp,
                                        if (selected) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.outline,
                                        EditorialCorner,
                                    )
                                    .background(
                                        if (selected) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.background,
                                        EditorialCorner,
                                    )
                                    .clickable { onToggleInterest(interest.id) }
                                    .padding(horizontal = 14.dp, vertical = 12.dp)
                                    .testTag("interest_${interest.id}"),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = interest.labelHebrew,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (selected) MaterialTheme.colorScheme.background else MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        }
                    }
                }
            }

            // 3. התראות
            item(key = "notifications") {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SectionHeading(title = "התראות", subtitle = "שורה עובדתית אחת, ללא אימוג׳י")

                    SettingsToggleRow(
                        title = "מבזקים",
                        subtitle = "ידיעות מרכזיות מחוללות שינוי בעולם הבינה המלאכותית",
                        checked = settings.newsTopicEnabled,
                        onCheckedChange = onSetNewsTopic,
                        testTag = "toggle_topic_news",
                    )
                    HairlineRule()
                    SettingsToggleRow(
                        title = "סיכום בוקר",
                        subtitle = "תמצית יומית קצרה ב-3 דקות קריאה",
                        checked = settings.morningDigestEnabled,
                        onCheckedChange = onSetMorningDigest,
                        testTag = "toggle_morning_digest",
                    )
                    HairlineRule()
                    SettingsToggleRow(
                        title = "דברים יפים",
                        subtitle = "מדע, חלל, רובוטיקה וסיפורים מעוררי עניין",
                        checked = settings.wonderTopicEnabled,
                        onCheckedChange = onSetWonderTopic,
                        testTag = "toggle_topic_wonder",
                    )
                    HairlineRule()

                    // Daily limit slider 1..100 (default 15)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp),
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
                            style = MaterialTheme.typography.labelLarge,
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
                            inactiveTrackColor = MaterialTheme.colorScheme.outline,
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

                    HairlineRule()
                    SettingsToggleRow(
                        title = "שעות שקט",
                        subtitle = "ללא התראות בין ${formatTime(settings.quietStartHour, settings.quietStartMinute)} ל-${formatTime(settings.quietEndHour, settings.quietEndMinute)}",
                        checked = settings.quietHoursEnabled,
                        onCheckedChange = onSetQuietHoursEnabled,
                        testTag = "toggle_quiet_hours",
                    )
                    if (settings.quietHoursEnabled) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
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
                        title = "שקט בשבת",
                        subtitle = "ללא התראות משישי ב-16:00 עד מוצאי שבת ב-20:30",
                        checked = settings.shabbatQuietEnabled,
                        onCheckedChange = onSetShabbatQuiet,
                        testTag = "toggle_shabbat_quiet",
                    )

                    Spacer(Modifier.height(6.dp))
                    Button(
                        onClick = onSendTestNotification,
                        shape = EditorialCorner,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.onBackground,
                            contentColor = MaterialTheme.colorScheme.background,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("send_test_notification_button"),
                    ) {
                        Text("שלח התראת ניסיון", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }

            // 4. שירות ותשתית
            item(key = "infrastructure") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionHeading(title = "שירות")
                    Text(
                        text = "המהדורה פועלת על תוכנית Spark החינמית של Firebase. איסוף הכתבות מבוצע אוטומטית כל 5 דקות באמצעות GitHub Actions.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // 5. חשבון
            item(key = "account") {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SectionHeading(title = "חשבון")
                    Row(
                        modifier = Modifier.fillMaxWidth(),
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
                            )
                        }
                        OutlinedButton(
                            onClick = onSignOut,
                            shape = EditorialCorner,
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("sign_out_button"),
                        ) {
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
private fun EditorialChoiceButton(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .height(48.dp)
            .border(
                1.dp,
                if (selected) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.outline,
                EditorialCorner,
            )
            .background(
                if (selected) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.background,
                EditorialCorner,
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            ),
            color = if (selected) MaterialTheme.colorScheme.background else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
        )
    }
}

@Composable
private fun SettingsToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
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
    Row(
        modifier = modifier
            .height(48.dp)
            .border(1.dp, MaterialTheme.colorScheme.outline, EditorialCorner)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onBackground,
        )
    }
}
