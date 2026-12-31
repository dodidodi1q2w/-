package com.example.ui.screens

import android.content.Intent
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.FavoriteItem
import com.example.data.NewsCategory
import com.example.ui.components.ErrorRetryCard
import com.example.ui.components.HairlineRule
import com.example.ui.components.KickerLabel
import com.example.ui.components.MarkdownText
import com.example.ui.components.SourceLinksRow
import com.example.ui.theme.EditorialDialogCorner
import com.example.ui.theme.EditorialPanelCorner
import com.example.viewmodel.DataState

@Composable
fun FavoritesScreen(
    favoritesState: DataState<List<FavoriteItem>>,
    onDeleteFavorite: (String) -> Unit,
    onBack: () -> Unit,
    isGuest: Boolean = false,
) {
    BackHandler(onBack = onBack)

    val context = LocalContext.current
    var expandedId by remember { mutableStateOf<String?>(null) }
    var pendingDeleteId by remember { mutableStateOf<String?>(null) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentAlignment = Alignment.TopCenter,
    ) {
        when (favoritesState) {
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
                    ErrorRetryCard(message = favoritesState.message, onRetry = null)
                }
            }
            is DataState.Success -> {
                val items = favoritesState.data
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 960.dp),
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 22.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    item(key = "fav_header") {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = "שמורים",
                                style = MaterialTheme.typography.headlineLarge,
                                color = MaterialTheme.colorScheme.onBackground,
                            )
                            Text(
                                text = if (isGuest) {
                                    "${items.size} כתבות ברשימת הקריאה · נשמר במכשיר זה בלבד"
                                } else {
                                    "${items.size} כתבות ברשימת הקריאה"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(6.dp))
                            HairlineRule()
                        }
                    }

                    if (items.isEmpty()) {
                        item(key = "fav_empty") {
                            Surface(
                                color = MaterialTheme.colorScheme.surface,
                                shape = EditorialPanelCorner,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                tonalElevation = 0.dp,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.padding(28.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    KickerLabel(text = "רשימת הקריאה ריקה")
                                    Text(
                                        text = "שמרו כתבות מתוך העמוד הראשי או ממסך הקריאה כדי לחזור אליהן כאן.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    } else {
                        itemsIndexed(items, key = { _, fav -> fav.id }) { idx, fav ->
                            val isExpanded = expandedId == fav.id
                            val category = NewsCategory.fromId(fav.section)

                            Column(modifier = Modifier.fillMaxWidth()) {
                                if (idx > 0) {
                                    HairlineRule()
                                    Spacer(Modifier.height(8.dp))
                                }
                                Surface(
                                    color = MaterialTheme.colorScheme.surface,
                                    shape = EditorialPanelCorner,
                                    border = if (isExpanded) BorderStroke(1.dp, MaterialTheme.colorScheme.outline) else null,
                                    tonalElevation = 0.dp,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(EditorialPanelCorner)
                                        .clickable { expandedId = if (isExpanded) null else fav.id }
                                        .testTag("favorite_item_${fav.id}"),
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = if (isExpanded) 16.dp else 4.dp, vertical = 12.dp),
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            KickerLabel(text = category.labelHebrew)
                                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                                TextButton(
                                                    onClick = {
                                                        val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                                            type = "text/plain"
                                                            putExtra(Intent.EXTRA_SUBJECT, fav.title)
                                                            putExtra(
                                                                Intent.EXTRA_TEXT,
                                                                "${fav.title}\n\n${fav.content.take(400)}\n— AI Pulse"
                                                            )
                                                        }
                                                        context.startActivity(Intent.createChooser(sendIntent, "שיתוף"))
                                                    }
                                                ) {
                                                    Text(
                                                        "שיתוף",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    )
                                                }
                                                TextButton(onClick = { pendingDeleteId = fav.id }) {
                                                    Text(
                                                        "הסרה",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.primary,
                                                    )
                                                }
                                            }
                                        }

                                        Text(
                                            text = fav.title,
                                            style = MaterialTheme.typography.titleLarge,
                                            color = MaterialTheme.colorScheme.onBackground,
                                            maxLines = if (isExpanded) 4 else 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )

                                        if (isExpanded) {
                                            Column(modifier = Modifier.padding(top = 14.dp)) {
                                                MarkdownText(markdown = fav.content)
                                                SourceLinksRow(sources = fav.sources)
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
    }

    if (pendingDeleteId != null) {
        AlertDialog(
            onDismissRequest = { pendingDeleteId = null },
            shape = EditorialDialogCorner,
            title = { Text("הסרה מרשימת הקריאה") },
            text = { Text("הכתבה תוסר מרשימת הכתבות השמורות.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDeleteId?.let(onDeleteFavorite)
                        pendingDeleteId = null
                    }
                ) {
                    Text("הסרה", color = MaterialTheme.colorScheme.primary)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteId = null }) {
                    Text("ביטול")
                }
            },
        )
    }
}
