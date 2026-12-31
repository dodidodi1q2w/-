package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.data.FollowCompany
import com.example.data.FollowPreferences
import com.example.data.MAX_FOLLOW_KEYWORDS
import com.example.data.NewsletterTopic
import com.example.data.sanitizeNewsletterTopics
import com.example.data.toggleNewsletterTopic
import com.example.ui.theme.EditorialCorner
import com.example.ui.theme.EditorialDialogCorner
import com.example.ui.theme.EditorialPanelCorner
import com.example.ui.theme.EditorialPillCorner
import com.example.viewmodel.NewsletterProfileSource
import com.example.viewmodel.NewsletterProfileStatus
import com.example.viewmodel.NewsletterProfileUiState
import com.example.viewmodel.NewsletterUiState

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChoiceChip(
    label: String,
    selected: Boolean,
    enabled: Boolean = true,
    testTag: String? = null,
    onClick: () -> Unit,
) {
    Surface(
        color = if (selected) {
            MaterialTheme.colorScheme.onBackground
        } else {
            MaterialTheme.colorScheme.surface
        },
        shape = EditorialPillCorner,
        border = if (selected) {
            null
        } else {
            BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
        },
        tonalElevation = 0.dp,
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clip(EditorialPillCorner)
            .clickable(enabled = enabled, onClick = onClick)
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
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
                text = label,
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

/** Multi-select newsletter topics; "הכול" is exclusive. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NewsletterTopicsSelector(
    topics: List<String>,
    enabled: Boolean = true,
    onTopicsChange: (List<String>) -> Unit,
) {
    val selected = sanitizeNewsletterTopics(topics).toSet()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "אילו נושאים לכלול בתמצית?",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onBackground,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            NewsletterTopic.entries.forEach { topic ->
                ChoiceChip(
                    label = topic.labelHebrew,
                    selected = topic.id in selected,
                    enabled = enabled,
                    testTag = "newsletter_topic_${topic.id}",
                    onClick = { onTopicsChange(toggleNewsletterTopic(selected, topic.id)) },
                )
            }
        }
    }
}

@Composable
fun DigestLengthSelector(
    digestLength: String,
    enabled: Boolean = true,
    onDigestLengthChange: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "אורך התמצית",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ChoiceChip(
                label = "קצרה",
                selected = digestLength != "full",
                enabled = enabled,
                testTag = "newsletter_digest_short",
                onClick = { onDigestLengthChange("short") },
            )
            ChoiceChip(
                label = "מלאה",
                selected = digestLength == "full",
                enabled = enabled,
                testTag = "newsletter_digest_full",
                onClick = { onDigestLengthChange("full") },
            )
        }
        Text(
            text = if (digestLength == "full") {
                "מלאה: יותר כתבות ויותר פרטים בכל כתבה."
            } else {
                "קצרה: רק החשובות ביותר, בכמה שורות לכל אחת."
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * Thursday newsletter signup, available to guests and signed-in users alike.
 * A new signup stays pending until the confirmation link in the email is
 * clicked. Consent is an explicit, initially-unchecked checkbox.
 */
@Composable
fun NewsletterSignupSection(
    state: NewsletterUiState,
    onSubscribe: (email: String, consent: Boolean, topics: List<String>, digestLength: String) -> Unit,
    onResetState: () -> Unit,
    modifier: Modifier = Modifier,
    initialEmail: String = "",
    topics: List<String> = listOf("all"),
    digestLength: String = "short",
    onDraftChange: (topics: List<String>, digestLength: String) -> Unit = { _, _ -> },
) {
    var email by rememberSaveable(initialEmail) { mutableStateOf(initialEmail) }
    // Explicit consent: never pre-checked.
    var consent by rememberSaveable { mutableStateOf(false) }
    val isLoading = state is NewsletterUiState.Loading

    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = EditorialPanelCorner,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        tonalElevation = 0.dp,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "תמצית חדשות במייל",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onBackground,
            )
            Text(
                text = "כל יום חמישי נשלח למייל תמצית של חדשות ה־AI החשובות של השבוע. " +
                    "אחרי ההרשמה יישלח מייל אישור — ההרשמה נכנסת לתוקף רק אחרי לחיצה על הקישור שבו. " +
                    "בלי ספאם, ואפשר לבטל בכל עת.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            OutlinedTextField(
                value = email,
                onValueChange = { next ->
                    email = next
                    if (state !is NewsletterUiState.Idle && state !is NewsletterUiState.Loading) {
                        onResetState()
                    }
                },
                label = { Text("כתובת מייל") },
                placeholder = { Text("name@example.com") },
                singleLine = true,
                enabled = !isLoading,
                isError = state is NewsletterUiState.Error,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Email,
                    imeAction = ImeAction.Done,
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
                    .testTag("newsletter_email_input"),
            )

            NewsletterTopicsSelector(
                topics = topics,
                enabled = !isLoading,
                onTopicsChange = { onDraftChange(it, digestLength) },
            )
            DigestLengthSelector(
                digestLength = digestLength,
                enabled = !isLoading,
                onDigestLengthChange = { onDraftChange(topics, it) },
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = !isLoading) {
                        consent = !consent
                        if (state is NewsletterUiState.Error) onResetState()
                    }
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(
                    checked = consent,
                    onCheckedChange = { checked ->
                        consent = checked
                        if (state is NewsletterUiState.Error) onResetState()
                    },
                    enabled = !isLoading,
                    modifier = Modifier.testTag("newsletter_consent_checkbox"),
                )
                Text(
                    text = "אני מסכים/ה לקבל את תמצית החדשות במייל כל יום חמישי.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
            }

            Button(
                onClick = { onSubscribe(email, consent, topics, digestLength) },
                enabled = !isLoading,
                shape = EditorialPillCorner,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.onBackground,
                    contentColor = MaterialTheme.colorScheme.background,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .testTag("newsletter_submit_button"),
            ) {
                if (isLoading) {
                    CircularProgressIndicator(
                        color = MaterialTheme.colorScheme.background,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.size(8.dp))
                    Text("נרשם…", style = MaterialTheme.typography.labelLarge)
                } else {
                    Text("הרשמה לתמצית של יום חמישי", style = MaterialTheme.typography.labelLarge)
                }
            }

            val statusText: String? = when (state) {
                NewsletterUiState.Idle, NewsletterUiState.Loading -> null
                NewsletterUiState.Success ->
                    "ההרשמה נקלטה ומחכה לאישור. מייל אישור יישלח לכתובת שהזנתם — " +
                        "זה עלול לקחת זמן קצר. פתחו אותו ולחצו על קישור האישור כדי להשלים את ההרשמה. " +
                        "אם המייל לא הגיע, בדקו גם בתיקיית הספאם."
                NewsletterUiState.AlreadyRegistered ->
                    "הכתובת הזו כבר קיימת במערכת, ולכן לא יצרנו הרשמה חדשה ולא שינינו את הקיימת. " +
                        "אם עדיין לא אישרתם, חפשו את מייל האישור (גם בספאם). " +
                        "הרשמה שנעשתה ממכשיר אחר אפשר לנהל בכניסה עם אותו חשבון Google מאומת, " +
                        "או דרך קישור ההסרה שבתחתית המייל."
                is NewsletterUiState.Error -> state.message
            }
            if (statusText != null) {
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                    color = if (state is NewsletterUiState.Error) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                    modifier = Modifier.testTag("newsletter_status_message"),
                )
            }
        }
    }
}

/**
 * Newsletter status + management in settings. Shows the real status when it
 * is known (verified account or this device), otherwise the plain signup
 * form. Management actions only appear when this device/account may manage
 * the document.
 */
@Composable
fun NewsletterProfileSection(
    profile: NewsletterProfileUiState,
    signupState: NewsletterUiState,
    accountEmail: String?,
    draftTopics: List<String>,
    draftDigestLength: String,
    onSubscribe: (email: String, consent: Boolean, topics: List<String>, digestLength: String) -> Unit,
    onResetSignupState: () -> Unit,
    onDraftChange: (topics: List<String>, digestLength: String) -> Unit,
    onSavePreferences: (topics: List<String>, digestLength: String) -> Unit,
    onUnsubscribe: () -> Unit,
    onResubscribe: (consent: Boolean) -> Unit,
    onResendConfirmation: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val status = profile.status
    if (status == NewsletterProfileStatus.UNKNOWN ||
        status == NewsletterProfileStatus.NOT_REGISTERED
    ) {
        Column(
            modifier = modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (status == NewsletterProfileStatus.NOT_REGISTERED) {
                Text(
                    text = "לא רשום" +
                        (profile.email?.let { " לכתובת $it" } ?: "") +
                        ". אפשר להירשם במייל של החשבון או בכתובת אחרת.",
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.testTag("newsletter_profile_status"),
                )
            }
            profile.message?.let { message ->
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            NewsletterSignupSection(
                state = signupState,
                onSubscribe = onSubscribe,
                onResetState = onResetSignupState,
                initialEmail = profile.email ?: accountEmail.orEmpty(),
                topics = draftTopics,
                digestLength = draftDigestLength,
                onDraftChange = onDraftChange,
            )
            Text(
                text = "נרשמתם ממכשיר אחר? כאן לא רואים את זה בלי כניסה עם אותו חשבון Google מאומת " +
                    "של אותה כתובת. לביטול אפשר גם להשתמש בקישור ההסרה שבתחתית כל מייל תמצית.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }

    var topics by remember(profile.email, profile.topics) {
        mutableStateOf(sanitizeNewsletterTopics(profile.topics))
    }
    var digestLength by remember(profile.email, profile.digestLength) {
        mutableStateOf(profile.digestLength)
    }
    var resubscribeConsent by rememberSaveable { mutableStateOf(false) }
    var showUnsubscribeDialog by remember { mutableStateOf(false) }
    val busy = profile.isBusy

    LaunchedEffect(profile.topics, profile.digestLength) {
        topics = sanitizeNewsletterTopics(profile.topics)
        digestLength = profile.digestLength
    }

    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = EditorialPanelCorner,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        tonalElevation = 0.dp,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "תמצית חדשות במייל",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onBackground,
            )
            Text(
                text = when (status) {
                    NewsletterProfileStatus.PENDING ->
                        "מחכה לאישור: נשלח מייל אישור לכתובת ${profile.email.orEmpty()}. " +
                            "ההרשמה תיכנס לתוקף רק אחרי לחיצה על קישור האישור שבמייל. " +
                            "המייל עלול לקחת זמן קצר להגיע; בדקו גם בתיקיית הספאם."
                    NewsletterProfileStatus.SUBSCRIBED ->
                        "רשום: התמצית של יום חמישי נשלחת לכתובת ${profile.email.orEmpty()}."
                    NewsletterProfileStatus.UNSUBSCRIBED ->
                        "בוטל: לא נשלחת תמצית לכתובת ${profile.email.orEmpty()}."
                    else -> ""
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("newsletter_profile_status"),
            )
            Text(
                text = when (profile.source) {
                    NewsletterProfileSource.VERIFIED_ACCOUNT ->
                        "המצב נבדק לפי חשבון Google המחובר."
                    NewsletterProfileSource.THIS_DEVICE ->
                        "המצב האחרון הידוע במכשיר זה, מההרשמה שנעשתה כאן. " +
                            "אם אישרתם או ביטלתם ממקום אחר, המצב כאן עלול להיות לא מעודכן; " +
                            "כניסה עם אותו חשבון Google מאומת תראה את המצב האמיתי."
                    NewsletterProfileSource.NONE -> ""
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            NewsletterTopicsSelector(
                topics = topics,
                enabled = !busy,
                onTopicsChange = { topics = it },
            )
            DigestLengthSelector(
                digestLength = digestLength,
                enabled = !busy,
                onDigestLengthChange = { digestLength = it },
            )
            Text(
                text = "החברות ומילות המפתח מהמעקב שלי נכללות גם בתמצית.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FilledTonalButton(
                onClick = { onSavePreferences(topics, digestLength) },
                enabled = !busy,
                shape = EditorialPillCorner,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("newsletter_save_preferences_button"),
            ) {
                Text("שמירת העדפות התמצית", style = MaterialTheme.typography.labelLarge)
            }

            if (status == NewsletterProfileStatus.PENDING && profile.canManage) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(
                        onClick = onResendConfirmation,
                        enabled = !busy,
                        shape = EditorialPillCorner,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("newsletter_resend_button"),
                    ) {
                        Text("שליחת מייל האישור שוב", style = MaterialTheme.typography.labelLarge)
                    }
                    Text(
                        text = "אפשר לבקש שליחה חוזרת רק אחרי 15 דקות מהבקשה האחרונה.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (status == NewsletterProfileStatus.UNSUBSCRIBED && profile.canManage) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = !busy) { resubscribeConsent = !resubscribeConsent }
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = resubscribeConsent,
                        onCheckedChange = { resubscribeConsent = it },
                        enabled = !busy,
                        modifier = Modifier.testTag("newsletter_resubscribe_consent_checkbox"),
                    )
                    Text(
                        text = "אני מסכים/ה מחדש לקבל את תמצית החדשות במייל כל יום חמישי.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                }
                Button(
                    onClick = { onResubscribe(resubscribeConsent) },
                    enabled = !busy,
                    shape = EditorialPillCorner,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.onBackground,
                        contentColor = MaterialTheme.colorScheme.background,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .testTag("newsletter_resubscribe_button"),
                ) {
                    Text("הרשמה מחדש", style = MaterialTheme.typography.labelLarge)
                }
            }

            if (status != NewsletterProfileStatus.UNSUBSCRIBED && profile.canManage) {
                TextButton(
                    onClick = { showUnsubscribeDialog = true },
                    enabled = !busy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("newsletter_unsubscribe_button"),
                ) {
                    Text(
                        text = if (status == NewsletterProfileStatus.PENDING) {
                            "ביטול ההרשמה שמחכה לאישור"
                        } else {
                            "ביטול ההרשמה לתמצית"
                        },
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }

            if (!profile.canManage) {
                Text(
                    text = "מהמכשיר הזה אי אפשר לנהל את ההרשמה הזו. אפשר להיכנס עם אותו חשבון Google " +
                        "מאומת של אותה כתובת, או להשתמש בקישור ההסרה שבתחתית המייל.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (busy) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CircularProgressIndicator(
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = "מעדכן…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            profile.message?.let { message ->
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.testTag("newsletter_profile_message"),
                )
            }
            Text(
                text = "נרשמתם ממכשיר אחר? בלי אותו חשבון Google מאומת אי אפשר לראות או לנהל כאן " +
                    "הרשמה של כתובת אחרת. תמיד אפשר לבטל דרך קישור ההסרה שבתחתית המייל.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    if (showUnsubscribeDialog) {
        AlertDialog(
            onDismissRequest = { showUnsubscribeDialog = false },
            shape = EditorialDialogCorner,
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text("ביטול הרשמה לתמצית") },
            text = {
                Text(
                    "לבטל את ההרשמה של ${profile.email.orEmpty()} לתמצית של יום חמישי? " +
                        "אפשר להירשם מחדש בכל עת."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showUnsubscribeDialog = false
                        onUnsubscribe()
                    },
                    modifier = Modifier.testTag("newsletter_unsubscribe_confirm_button"),
                ) {
                    Text("כן, לבטל", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showUnsubscribeDialog = false }) {
                    Text("לא עכשיו")
                }
            },
        )
    }
}

/**
 * Followed companies + keywords. Guests keep this on the device; signed-in
 * users sync it to their account, and it also feeds the newsletter digest.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FollowPreferencesSection(
    follows: FollowPreferences,
    isSignedIn: Boolean,
    onToggleCompany: (String) -> Unit,
    onAddKeyword: (String) -> Unit,
    onRemoveKeyword: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var keywordInput by rememberSaveable { mutableStateOf("") }

    fun submitKeyword() {
        val clean = keywordInput.trim()
        if (clean.length >= 2) {
            onAddKeyword(clean)
            keywordInput = ""
        }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = "כתבות שמתאימות למעקב יסומנו בתג «במעקב» ויופיעו באזור «במעקב שלי» בגיליון, " +
                "בלי להסתיר כתבות אחרות. " +
                if (isSignedIn) {
                    "המעקב מסונכרן לחשבון שלכם ונכלל גם בתמצית המייל אם אתם רשומים."
                } else {
                    "כאורחים המעקב נשמר במכשיר זה בלבד; בכניסה עם Google הוא יסונכרן לחשבון. " +
                        "בהרשמה לתמצית המייל הוא ייכלל בה."
                },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Text(
            text = "חברות במעקב",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onBackground,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FollowCompany.entries.forEach { company ->
                ChoiceChip(
                    label = company.label,
                    selected = company.id in follows.companies,
                    testTag = "follow_company_${company.id}",
                    onClick = { onToggleCompany(company.id) },
                )
            }
        }

        Text(
            text = "מילות מפתח במעקב (${follows.keywords.size}/$MAX_FOLLOW_KEYWORDS)",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onBackground,
        )
        if (follows.keywords.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                follows.keywords.forEach { keyword ->
                    Surface(
                        color = MaterialTheme.colorScheme.onBackground,
                        shape = EditorialPillCorner,
                        tonalElevation = 0.dp,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .clip(EditorialPillCorner)
                            .clickable { onRemoveKeyword(keyword) }
                            .testTag("follow_keyword_chip"),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = keyword,
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = FontWeight.Bold,
                                ),
                                color = MaterialTheme.colorScheme.background,
                            )
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "הסרת $keyword מהמעקב",
                                tint = MaterialTheme.colorScheme.background,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = keywordInput,
                onValueChange = { keywordInput = it.take(40) },
                label = { Text("מילת מפתח חדשה") },
                placeholder = { Text("למשל: רובוטיקה") },
                singleLine = true,
                enabled = follows.keywords.size < MAX_FOLLOW_KEYWORDS,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submitKeyword() }),
                shape = EditorialCorner,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surface,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                    focusedBorderColor = MaterialTheme.colorScheme.onBackground,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outline,
                ),
                modifier = Modifier
                    .weight(1f)
                    .testTag("follow_keyword_input"),
            )
            FilledTonalButton(
                onClick = { submitKeyword() },
                enabled = keywordInput.trim().length >= 2 &&
                    follows.keywords.size < MAX_FOLLOW_KEYWORDS,
                shape = EditorialPillCorner,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("follow_keyword_add_button"),
            ) {
                Text("הוספה", style = MaterialTheme.typography.labelLarge)
            }
        }
        if (follows.keywords.size >= MAX_FOLLOW_KEYWORDS) {
            Text(
                text = "הגעתם למקסימום של $MAX_FOLLOW_KEYWORDS מילות מפתח. לחצו על מילה כדי להסיר אותה.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
