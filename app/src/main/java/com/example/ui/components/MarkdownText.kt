package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.ui.theme.EditorialDropCapStyle
import com.example.ui.theme.FrankRuhlLibreFontFamily
import com.example.ui.theme.JetBrainsMonoFontFamily
import kotlinx.coroutines.delay
import java.net.URI

private val FlatCorner = RoundedCornerShape(3.dp)

private sealed interface MdBlock {
    data class Heading(val level: Int, val text: String) : MdBlock
    data class Bullet(val text: String, val marker: String) : MdBlock
    data class Quote(val text: String) : MdBlock
    data class CodeBlock(val language: String, val code: String) : MdBlock
    data class Paragraph(val text: String) : MdBlock
}

private fun parseMarkdownBlocks(raw: String): List<MdBlock> {
    val sanitized = raw.replace("\r\n", "\n")
    val lines = sanitized.split("\n")
    val blocks = mutableListOf<MdBlock>()
    var i = 0
    while (i < lines.size) {
        val trimmed = lines[i].trim()
        when {
            trimmed.startsWith("```") -> {
                val lang = trimmed.removePrefix("```").trim()
                val codeLines = mutableListOf<String>()
                i++
                while (i < lines.size && !lines[i].trim().startsWith("```")) {
                    codeLines.add(lines[i])
                    i++
                }
                blocks.add(MdBlock.CodeBlock(lang, codeLines.joinToString("\n")))
            }
            trimmed.isEmpty() -> { /* skip */ }
            trimmed.startsWith("> ") -> blocks.add(MdBlock.Quote(trimmed.removePrefix("> ").trim()))
            trimmed.startsWith("### ") -> blocks.add(MdBlock.Heading(3, trimmed.removePrefix("### ").trim()))
            trimmed.startsWith("## ") -> blocks.add(MdBlock.Heading(2, trimmed.removePrefix("## ").trim()))
            trimmed.startsWith("# ") -> blocks.add(MdBlock.Heading(1, trimmed.removePrefix("# ").trim()))
            trimmed.startsWith("- ") || trimmed.startsWith("* ") || trimmed.startsWith("• ") -> {
                blocks.add(MdBlock.Bullet(trimmed.drop(2).trim(), "—"))
            }
            Regex("^\\d+\\.\\s+.*").matches(trimmed) -> {
                val dotIdx = trimmed.indexOf('.')
                blocks.add(MdBlock.Bullet(trimmed.substring(dotIdx + 1).trim(), trimmed.substring(0, dotIdx + 1)))
            }
            else -> {
                // Long-form bodies may wrap one paragraph over several lines:
                // merge consecutive plain lines until a blank line / heading / list.
                val parts = mutableListOf(trimmed)
                while (i + 1 < lines.size) {
                    val next = lines[i + 1].trim()
                    if (
                        next.isEmpty() || next.startsWith("#") || next.startsWith("> ") ||
                        next.startsWith("- ") || next.startsWith("* ") || next.startsWith("• ") ||
                        next.startsWith("```") || Regex("^\\d+\\.\\s+.*").matches(next)
                    ) break
                    parts.add(next)
                    i++
                }
                blocks.add(MdBlock.Paragraph(parts.joinToString(" ")))
            }
        }
        i++
    }
    return blocks
}

private fun buildInlineAnnotated(
    text: String,
    codeBg: Color,
    accentColor: Color,
): AnnotatedString = buildAnnotatedString {
    var idx = 0
    while (idx < text.length) {
        when {
            text.startsWith("**", idx) -> {
                val end = text.indexOf("**", idx + 2)
                if (end > idx + 2) {
                    pushStyle(SpanStyle(fontWeight = FontWeight.Bold))
                    append(text.substring(idx + 2, end))
                    pop()
                    idx = end + 2
                } else {
                    append("**")
                    idx += 2
                }
            }
            text[idx] == '`' -> {
                val end = text.indexOf('`', idx + 1)
                if (end > idx + 1) {
                    pushStyle(
                        SpanStyle(
                            fontFamily = JetBrainsMonoFontFamily,
                            background = codeBg,
                            color = accentColor,
                            fontSize = 14.sp,
                        )
                    )
                    append(" ${text.substring(idx + 1, end)} ")
                    pop()
                    idx = end + 1
                } else {
                    append('`')
                    idx++
                }
            }
            text[idx] == '*' && (idx + 1 < text.length && text[idx + 1] != ' ') -> {
                val end = text.indexOf('*', idx + 1)
                if (end > idx + 1) {
                    pushStyle(SpanStyle(fontStyle = FontStyle.Italic))
                    append(text.substring(idx + 1, end))
                    pop()
                    idx = end + 1
                } else {
                    append('*')
                    idx++
                }
            }
            text[idx] == '[' -> {
                val close = text.indexOf("](", idx + 1)
                val end = if (close > idx) text.indexOf(')', close + 2) else -1
                if (close > idx + 1 && end > close + 2 &&
                    text.substring(close + 2, end).startsWith("https://", ignoreCase = true)
                ) {
                    pushStyle(SpanStyle(color = accentColor, textDecoration = TextDecoration.Underline))
                    append(text.substring(idx + 1, close))
                    pop()
                    idx = end + 1
                } else {
                    append(text[idx])
                    idx++
                }
            }
            text.startsWith("https://", idx, ignoreCase = true) ||
                text.startsWith("http://", idx, ignoreCase = true) -> {
                var end = idx
                while (end < text.length && !text[end].isWhitespace() && text[end] !in ")]}>\"") end++
                val url = text.substring(idx, end).trimEnd('.', ',', ';', ':')
                val host = try {
                    URI(url).host?.removePrefix("www.").orEmpty()
                } catch (_: Exception) {
                    ""
                }
                pushStyle(SpanStyle(color = accentColor, textDecoration = TextDecoration.Underline))
                append(
                    when {
                        host.equals("news.google.com", ignoreCase = true) -> "Google News"
                        host.isNotBlank() -> host
                        else -> "קישור"
                    },
                )
                pop()
                // Keep any trailing punctuation that was trimmed from the URL.
                idx += url.length
            }
            else -> {
                append(text[idx])
                idx++
            }
        }
    }
}

@Composable
fun MarkdownText(
    markdown: String,
    modifier: Modifier = Modifier,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    enableDropCap: Boolean = false,
) {
    val blocks = remember(markdown) { parseMarkdownBlocks(markdown) }
    val codeBg = MaterialTheme.colorScheme.surfaceVariant
    var dropCapUsed = false

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        blocks.forEach { block ->
            when (block) {
                is MdBlock.Heading -> {
                    val style = when (block.level) {
                        1 -> MaterialTheme.typography.headlineSmall
                        2 -> MaterialTheme.typography.titleLarge
                        else -> MaterialTheme.typography.titleMedium
                    }
                    Row(
                        modifier = Modifier.padding(top = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .width(4.dp)
                                .height(24.dp)
                                .background(
                                    com.example.ui.theme.AiPulseIconViolet,
                                    RoundedCornerShape(2.dp),
                                ),
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = buildInlineAnnotated(block.text, codeBg, accentColor),
                            style = style.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                    }
                }
                is MdBlock.Quote -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .width(2.dp)
                                .height(46.dp)
                                .background(accentColor)
                        )
                        Spacer(Modifier.width(14.dp))
                        Text(
                            text = buildInlineAnnotated(block.text, codeBg, accentColor),
                            style = MaterialTheme.typography.titleLarge.copy(
                                fontFamily = FrankRuhlLibreFontFamily,
                                fontWeight = FontWeight.Medium,
                                fontStyle = FontStyle.Italic,
                            ),
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
                is MdBlock.Bullet -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Text(
                            text = block.marker,
                            style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Bold),
                            color = accentColor,
                            modifier = Modifier.padding(end = 10.dp),
                        )
                        Text(
                            text = buildInlineAnnotated(block.text, codeBg, accentColor),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                is MdBlock.CodeBlock -> CodeBlockCard(language = block.language, code = block.code)
                is MdBlock.Paragraph -> {
                    Text(
                        text = buildInlineAnnotated(block.text, codeBg, accentColor),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
private fun CodeBlockCard(language: String, code: String) {
    val clipboard = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1800)
            copied = false
        }
    }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF191B1E), FlatCorner)
                .border(1.dp, MaterialTheme.colorScheme.outline, FlatCorner),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = language.ifBlank { "code" },
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFFB4B8BF),
                )
                IconButton(
                    onClick = {
                        clipboard.setText(AnnotatedString(code))
                        copied = true
                    }
                ) {
                    Icon(
                        imageVector = if (copied) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                        contentDescription = stringResource(if (copied) R.string.copied else R.string.copy_code),
                        tint = if (copied) Color(0xFFF5F6F7) else Color(0xFFB4B8BF),
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
            HorizontalDivider(thickness = 1.dp, color = Color(0xFF30343A))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(14.dp),
            ) {
                Text(
                    text = code,
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                    color = Color(0xFFF5F6F7),
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SourceLinksRow(
    sources: List<String>,
    modifier: Modifier = Modifier,
) {
    val safeSources = remember(sources) {
        sources.filter { it.startsWith("https://", ignoreCase = true) }.distinct().take(3)
    }
    if (safeSources.isEmpty()) return

    val uriHandler = LocalUriHandler.current

    Column(modifier = modifier.fillMaxWidth()) {
        Spacer(Modifier.height(10.dp))
        Text(
            text = stringResource(R.string.sources_title),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(6.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            safeSources.forEach { url ->
                val hostLabel = remember(url) {
                    try {
                        URI(url).host?.removePrefix("www.")?.let { if (it.equals("news.google.com", ignoreCase = true)) "Google News" else it } ?: "למקור"
                    } catch (_: Exception) {
                        url.take(32)
                    }
                }
                Text(
                    text = hostLabel,
                    style = MaterialTheme.typography.labelLarge.copy(
                        textDecoration = TextDecoration.Underline,
                    ),
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .clickable {
                            try {
                                uriHandler.openUri(url)
                            } catch (_: Exception) {
                            }
                        }
                        .padding(vertical = 4.dp),
                )
            }
        }
    }
}
