package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.outlined.AdminPanelSettings
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Precision
import com.example.BuildConfig
import com.example.data.isVerifiedAdmin
import com.example.ui.theme.EditorialDialogCorner
import com.example.ui.theme.EditorialPanelCorner
import com.example.ui.theme.HeeboFontFamily
import com.google.firebase.auth.FirebaseUser

/**
 * Reusable circular account avatar (Google photo or crisp first initial).
 */
@Composable
fun UserAvatarCircle(
    displayName: String?,
    email: String?,
    photoUrl: String?,
    size: Dp = 36.dp,
    modifier: Modifier = Modifier,
) {
    val initial = remember(displayName, email) {
        val raw = displayName?.trim()?.takeIf { it.isNotEmpty() }
            ?: email?.trim()?.takeIf { it.isNotEmpty() }
            ?: "A"
        raw.first().uppercase()
    }
    val safePhoto = remember(photoUrl) {
        photoUrl?.trim()?.takeIf { it.startsWith("https://", ignoreCase = true) }
    }

    val context = LocalContext.current
    val sizePx = with(LocalDensity.current) { size.roundToPx().coerceAtLeast(64) }
    var imageFailed by remember(safePhoto) { mutableStateOf(false) }

    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.onBackground)
            .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = initial,
            style = MaterialTheme.typography.labelLarge.copy(
                fontFamily = HeeboFontFamily,
                fontWeight = FontWeight.Bold,
            ),
            color = MaterialTheme.colorScheme.background,
        )
        if (safePhoto != null && !imageFailed) {
            val request = remember(safePhoto, sizePx, context) {
                ImageRequest.Builder(context)
                    .data(safePhoto)
                    .size(sizePx, sizePx)
                    .precision(Precision.INEXACT)
                    .memoryCachePolicy(CachePolicy.ENABLED)
                    .diskCachePolicy(CachePolicy.ENABLED)
                    .crossfade(false)
                    .build()
            }
            AsyncImage(
                model = request,
                contentDescription = displayName ?: email ?: "חשבון",
                contentScale = ContentScale.Crop,
                onError = { imageFailed = true },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/**
 * Gmail-style account avatar button replacing a prominent Settings button.
 * Opens a clean dropdown menu:
 * - החשבון שלי
 * - הגדרות
 * - התראות
 * - ניקוי כתבות מהמכשיר
 * - ניהול משתמשים (ONLY for admin d0527102665@gmail.com)
 * - התנתקות
 */
@Composable
fun AccountAvatarMenu(
    user: FirebaseUser?,
    onSignIn: () -> Unit = {},
    onOpenSettings: () -> Unit,
    onOpenNotifications: () -> Unit,
    onClearDeviceCache: () -> Unit,
    onOpenAdminUsers: () -> Unit,
    onSignOut: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    var showAccountDialog by remember { mutableStateOf(false) }
    var showClearCacheConfirm by remember { mutableStateOf(false) }

    val isAdmin = remember(user?.email, user?.isEmailVerified) {
        user.isVerifiedAdmin()
    }

    Box(contentAlignment = Alignment.Center) {
        // Reserve full 48.dp touch target around 34.dp visual circle
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .semantics {
                    contentDescription = "תפריט חשבון והגדרות"
                    role = Role.Button
                }
                .clickable { expanded = true }
                .testTag("account_avatar_button"),
            contentAlignment = Alignment.Center,
        ) {
            UserAvatarCircle(
                displayName = user?.displayName ?: if (user == null) "אורח" else null,
                email = user?.email,
                photoUrl = user?.photoUrl?.toString(),
                size = 34.dp,
            )
        }

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            shape = EditorialPanelCorner,
            containerColor = MaterialTheme.colorScheme.surface,
        ) {
            // Account header row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                UserAvatarCircle(
                    displayName = user?.displayName ?: if (user == null) "אורח" else null,
                    email = user?.email,
                    photoUrl = user?.photoUrl?.toString(),
                    size = 38.dp,
                )
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.width(176.dp)) {
                    Text(
                        text = user?.displayName?.takeIf { it.isNotBlank() }
                            ?: if (user == null) "אורח" else "קורא AI Pulse",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = user?.email?.takeIf { it.isNotBlank() }
                            ?: "קורא בלי חשבון — אפשר להתחבר בכל עת",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            HairlineRule(modifier = Modifier.padding(vertical = 4.dp))

            DropdownMenuItem(
                text = { Text("החשבון שלי", style = MaterialTheme.typography.bodyMedium) },
                leadingIcon = { Icon(Icons.Outlined.Person, contentDescription = null, modifier = Modifier.size(20.dp)) },
                onClick = {
                    expanded = false
                    showAccountDialog = true
                },
                modifier = Modifier.testTag("menu_my_account"),
            )
            DropdownMenuItem(
                text = { Text("הגדרות", style = MaterialTheme.typography.bodyMedium) },
                leadingIcon = { Icon(Icons.Outlined.Settings, contentDescription = null, modifier = Modifier.size(20.dp)) },
                onClick = {
                    expanded = false
                    onOpenSettings()
                },
                modifier = Modifier.testTag("menu_settings"),
            )
            DropdownMenuItem(
                text = { Text("התראות", style = MaterialTheme.typography.bodyMedium) },
                leadingIcon = { Icon(Icons.Outlined.Notifications, contentDescription = null, modifier = Modifier.size(20.dp)) },
                onClick = {
                    expanded = false
                    onOpenNotifications()
                },
                modifier = Modifier.testTag("menu_notifications"),
            )
            DropdownMenuItem(
                text = { Text("ניקוי כתבות מהמכשיר", style = MaterialTheme.typography.bodyMedium) },
                leadingIcon = { Icon(Icons.Outlined.DeleteSweep, contentDescription = null, modifier = Modifier.size(20.dp)) },
                onClick = {
                    expanded = false
                    showClearCacheConfirm = true
                },
                modifier = Modifier.testTag("menu_clear_cache"),
            )

            if (isAdmin) {
                HairlineRule(modifier = Modifier.padding(vertical = 4.dp))
                DropdownMenuItem(
                    text = {
                        Text(
                            "ניהול משתמשים",
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.primary,
                        )
                    },
                    leadingIcon = {
                        Icon(
                            Icons.Outlined.AdminPanelSettings,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp),
                        )
                    },
                    onClick = {
                        expanded = false
                        onOpenAdminUsers()
                    },
                    modifier = Modifier.testTag("menu_admin_users"),
                )
            }

            HairlineRule(modifier = Modifier.padding(vertical = 4.dp))
            if (user == null) {
                DropdownMenuItem(
                    text = { Text("כניסה עם Google", style = MaterialTheme.typography.bodyMedium) },
                    leadingIcon = { Icon(Icons.Outlined.Person, contentDescription = null, modifier = Modifier.size(20.dp)) },
                    onClick = {
                        expanded = false
                        onSignIn()
                    },
                    modifier = Modifier.testTag("menu_sign_in"),
                )
            } else {
                DropdownMenuItem(
                    text = { Text("התנתקות", style = MaterialTheme.typography.bodyMedium) },
                    leadingIcon = { Icon(Icons.AutoMirrored.Rounded.Logout, contentDescription = null, modifier = Modifier.size(20.dp)) },
                    onClick = {
                        expanded = false
                        onSignOut()
                    },
                    modifier = Modifier.testTag("menu_sign_out"),
                )
            }
        }
    }

    if (showAccountDialog) {
        AlertDialog(
            onDismissRequest = { showAccountDialog = false },
            shape = EditorialDialogCorner,
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text("החשבון שלי") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        UserAvatarCircle(
                            displayName = user?.displayName ?: if (user == null) "אורח" else null,
                            email = user?.email,
                            photoUrl = user?.photoUrl?.toString(),
                            size = 48.dp,
                        )
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(
                                text = user?.displayName?.takeIf { it.isNotBlank() }
                                    ?: if (user == null) "אורח" else "קורא AI Pulse",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onBackground,
                            )
                            Text(
                                text = user?.email?.takeIf { it.isNotBlank() }
                                    ?: "קורא בלי חשבון. הכתבות השמורות נשמרות במכשיר זה בלבד.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    HairlineRule()
                    Text(
                        text = "גרסת אפליקציה: ${BuildConfig.VERSION_NAME}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (user == null) {
                        Text(
                            text = "כניסה עם Google מאפשרת לכתוב תגובות ולסנכרן כתבות שמורות בין מכשירים. הקריאה עצמה חופשית בלי חשבון.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (isAdmin) {
                        Text(
                            text = "הרשאה: מנהל מערכת",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            },
            confirmButton = {
                if (user == null) {
                    TextButton(
                        onClick = {
                            showAccountDialog = false
                            onSignIn()
                        },
                        modifier = Modifier.testTag("account_dialog_sign_in_button"),
                    ) {
                        Text("כניסה עם Google", color = MaterialTheme.colorScheme.onBackground)
                    }
                } else {
                    TextButton(onClick = { showAccountDialog = false }) {
                        Text("סגירה", color = MaterialTheme.colorScheme.onBackground)
                    }
                }
            },
            dismissButton = if (user == null) {
                {
                    TextButton(onClick = { showAccountDialog = false }) {
                        Text("סגירה", color = MaterialTheme.colorScheme.onBackground)
                    }
                }
            } else {
                null
            },
        )
    }

    if (showClearCacheConfirm) {
        AlertDialog(
            onDismissRequest = { showClearCacheConfirm = false },
            shape = EditorialDialogCorner,
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text("ניקוי כתבות מהמכשיר") },
            text = {
                Text(
                    "פעולה זו מוחקת את עותק הכתבות השמור במכשיר זה בלבד ומפנה מקום. הכתבות בשרת אינן נמחקות ואפשר למשוך למטה כדי לטעון מחדש."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearCacheConfirm = false
                        onClearDeviceCache()
                    },
                    modifier = Modifier.testTag("confirm_clear_cache_button"),
                ) {
                    Text("נקה מהמכשיר", color = MaterialTheme.colorScheme.primary)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearCacheConfirm = false }) {
                    Text("ביטול")
                }
            },
        )
    }
}
