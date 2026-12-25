package com.localllm.chat.ui

import android.content.ClipData
import android.text.format.DateFormat
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.StartOffset
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Calculate
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.localllm.chat.models.Attachment
import com.localllm.chat.models.AttachmentType
import com.localllm.chat.models.Message
import com.localllm.chat.models.MessageSegmentKind
import com.localllm.chat.models.Role
import com.localllm.chat.models.TeX
import com.localllm.chat.models.ThoughtParser
import com.localllm.chat.models.ToolCallRecord
import com.localllm.chat.models.answerText
import com.localllm.chat.services.AttachmentStore
import com.localllm.chat.ui.theme.AppTheme
import com.mikepenz.markdown.compose.LocalMarkdownColors
import com.mikepenz.markdown.compose.components.markdownComponents
import com.mikepenz.markdown.compose.elements.MarkdownCodeBackground
import com.mikepenz.markdown.compose.elements.MarkdownCodeFence
import com.mikepenz.markdown.m3.Markdown
import com.mikepenz.markdown.m3.elements.MarkdownCheckBox
import com.mikepenz.markdown.m3.markdownColor
import com.mikepenz.markdown.model.markdownAnnotator
import com.mikepenz.markdown.model.markdownAnnotatorConfig
import com.mikepenz.markdown.model.rememberMarkdownState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Date

@Composable
fun MessageBubble(message: Message, attachments: AttachmentStore) {
    val isUser = message.role == Role.User
    val colors = MaterialTheme.colorScheme
    var previewAttachment by remember { mutableStateOf<Attachment?>(null) }

    Row(
        horizontalArrangement = Arrangement.spacedBy(12.dp, if (isUser) Alignment.End else Alignment.Start),
        modifier = Modifier.fillMaxWidth().padding(start = if (isUser) 44.dp else 0.dp),
    ) {
        if (!isUser) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .background(colors.onSurface.copy(alpha = 0.08f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Default.AutoAwesome,
                    contentDescription = null,
                    tint = colors.onSurface,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
        Column(
            horizontalAlignment = if (isUser) Alignment.End else Alignment.Start,
            verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.weight(1f, fill = !isUser),
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = if (isUser) {
                    Modifier
                        .clip(RoundedCornerShape(18.dp))
                        .background(colors.primary)
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                } else {
                    Modifier.padding(vertical = 2.dp)
                },
            ) {
                if (message.isStreaming && message.content.isEmpty() && message.toolCalls.isEmpty() && message.segments.isEmpty()) {
                    TypingIndicator()
                }
                if (message.attachments.isNotEmpty()) {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        message.attachments.forEach { attachment ->
                            if (attachment.type == AttachmentType.Image) {
                                AttachmentThumbnail(attachment, attachments, 150.dp)
                            } else {
                                DocumentChip(attachment, onUserBubble = isUser) {
                                    previewAttachment = attachment
                                }
                            }
                        }
                    }
                }

                if (isUser) {
                    if (message.content.isNotEmpty()) {
                        SelectionContainer { MarkdownText(message.content, Color.White) }
                    }
                } else if (message.segments.isNotEmpty()) {
                    message.segments.forEach { segment ->
                        when (segment.kind) {
                            MessageSegmentKind.Thought -> {
                                val trimmed = segment.text.trim()
                                val active = message.isStreaming && segment.durationMillis == null
                                if (trimmed.isNotEmpty() || active) {
                                    ThoughtSection(
                                        id = segment.id,
                                        thought = trimmed,
                                        durationMillis = segment.durationMillis,
                                        isThinking = active,
                                    )
                                }
                            }
                            MessageSegmentKind.ToolCall -> {
                                segment.toolCall?.let { ToolCallPill(it) }
                            }
                            MessageSegmentKind.Text -> {
                                val trimmed = segment.text.trim()
                                if (trimmed.isNotEmpty()) {
                                    SelectionContainer { MarkdownText(trimmed, colors.onSurface) }
                                }
                            }
                        }
                    }
                } else {
                    // Legacy fallback for conversations saved before chronological segments.
                    val parsed = remember(message.content) { ThoughtParser.parse(message.content) }
                    if (message.toolCalls.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            message.toolCalls.forEach { ToolCallPill(it) }
                        }
                    }
                    parsed.thought?.let {
                        ThoughtSection(
                            id = message.id,
                            thought = it,
                            durationMillis = message.thoughtMillis,
                            isThinking = message.isStreaming && parsed.answer.isEmpty(),
                        )
                    }
                    if (parsed.answer.isNotEmpty()) {
                        SelectionContainer { MarkdownText(parsed.answer, colors.onSurface) }
                    }
                }

                if (message.isCancelled) Text("(cancelled)", style = MaterialTheme.typography.bodySmall, color = colors.error)
                message.errorMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = colors.error) }
            }
            val hasContent = message.content.isNotEmpty() || message.segments.isNotEmpty() || message.toolCalls.isNotEmpty()
            if (!message.isStreaming || hasContent) Footer(message, message.answerText, isUser)
        }
    }

    previewAttachment?.let { attachment ->
        DocumentPreviewDialog(attachment) { previewAttachment = null }
    }
}

private val annotator = markdownAnnotator(markdownAnnotatorConfig(eolAsNewLine = true))

private val components = markdownComponents(
    codeFence = { model ->
        MarkdownCodeFence(model.content, model.node, model.typography.code) { code, language, style ->
            MarkdownCodeBackground(
                LocalMarkdownColors.current.codeBackground,
                Modifier.fillMaxWidth().padding(vertical = 6.dp),
                RoundedCornerShape(10.dp),
                showHeader = true,
                language = language,
                code = code,
            ) {
                Text(code, Modifier.horizontalScroll(rememberScrollState()).padding(10.dp), LocalMarkdownColors.current.text, style = style)
            }
        }
    },
    checkbox = { MarkdownCheckBox(it.content, it.node, it.typography.text) },
)

@Composable
private fun MarkdownText(text: String, color: Color) = Markdown(
    // Retained so a streaming reply doesn't flash empty while it is re-parsed.
    rememberMarkdownState(remember(text) { TeX.substitute(text) }, retainState = true),
    colors = markdownColor(text = color),
    annotator = annotator,
    components = components,
    modifier = Modifier,
)

@Composable
private fun ThoughtSection(id: String, thought: String, durationMillis: Long?, isThinking: Boolean) {
    var isExpanded by rememberSaveable(id) { mutableStateOf(false) }
    val secondary = MaterialTheme.colorScheme.onSurfaceVariant

    Column(
        Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f))
            .clickable { isExpanded = !isExpanded }
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .animateContentSize(),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(Icons.Outlined.Psychology, null, tint = secondary, modifier = Modifier.size(16.dp))
            if (isThinking) {
                ThinkingLabel()
            } else {
                Text(
                    if (durationMillis != null) {
                        "Thought for %.1fs".format(durationMillis / 1000.0)
                    } else {
                        "Thought Process"
                    },
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium, fontSize = 13.sp),
                    color = secondary,
                )
            }
            Icon(
                if (isExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                contentDescription = null,
                tint = secondary,
                modifier = Modifier.size(16.dp),
            )
        }
        if (isExpanded && thought.isNotEmpty()) {
            Box(Modifier.padding(top = 6.dp)) {
                MarkdownText(thought, secondary)
            }
        }
    }
}

@Composable
private fun ThinkingLabel() {
    val secondary = MaterialTheme.colorScheme.onSurfaceVariant
    val glow = pulse(durationMillis = 1000, min = 0.65f)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        modifier = Modifier.graphicsLayer { alpha = glow.value },
    ) {
        Text(
            "Thinking",
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium, fontSize = 13.sp),
            color = secondary,
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            modifier = Modifier.padding(top = 4.dp),
        ) {
            repeat(3) { index ->
                val dotAlpha = pulse(delayMillis = index * 200)
                Box(
                    Modifier
                        .size(3.dp)
                        .graphicsLayer { alpha = dotAlpha.value }
                        .background(secondary, CircleShape),
                )
            }
        }
    }
}

@Composable
private fun Footer(message: Message, answer: String, isUser: Boolean) {
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var isCopied by remember { mutableStateOf(false) }
    val appColors = AppTheme.colors

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.padding(horizontal = if (isUser) 4.dp else 0.dp),
    ) {
        Text(
            DateFormat.getTimeFormat(context).format(Date(message.timestamp)),
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (!isUser) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable {
                        scope.launch {
                            clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("Message", answer)))
                            isCopied = true
                            delay(2000)
                            isCopied = false
                        }
                    }
                    .padding(horizontal = 4.dp, vertical = 2.dp),
            ) {
                Icon(
                    if (isCopied) Icons.Default.Check else Icons.Default.ContentCopy,
                    contentDescription = "Copy message",
                    tint = if (isCopied) appColors.success else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(13.dp),
                )
                if (isCopied) {
                    Text(
                        "Copied",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, fontWeight = FontWeight.Medium),
                        color = appColors.success,
                    )
                }
            }
        }
    }
}

@Composable
fun DocumentChip(attachment: Attachment, onUserBubble: Boolean = false, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val appColors = AppTheme.colors
    val isPdf = attachment.type == AttachmentType.Pdf
    val chars = attachment.extractedText?.length ?: 0
    val kind = if (isPdf) "PDF" else "Text"
    val subtitle = when {
        chars >= 1000 -> "$kind · %.1fk chars".format(chars / 1000.0)
        chars > 0 -> "$kind · $chars chars"
        else -> kind
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .widthIn(max = 220.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (onUserBubble) Color.White.copy(alpha = 0.18f) else appColors.pillSurface)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Icon(
            if (isPdf) Icons.Outlined.PictureAsPdf else Icons.Outlined.Description,
            contentDescription = null,
            tint = when {
                onUserBubble -> Color.White
                isPdf -> colors.error
                else -> colors.onSurfaceVariant
            },
            modifier = Modifier.size(20.dp),
        )
        Column {
            Text(
                attachment.label,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                color = if (onUserBubble) Color.White else colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                subtitle,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                color = if (onUserBubble) Color.White.copy(alpha = 0.8f) else colors.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}

@Composable
fun DocumentPreviewDialog(attachment: Attachment, onDismiss: () -> Unit) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var isCopied by remember { mutableStateOf(false) }
    val text = attachment.extractedText.orEmpty()

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = AppTheme.colors.cardSurface,
        shape = RoundedCornerShape(18.dp),
        title = {
            Text(
                attachment.label,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
        text = {
            Box(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 380.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                SelectionContainer {
                    Text(
                        text.ifEmpty { "No text content available." },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Done", fontWeight = FontWeight.SemiBold) }
        },
        dismissButton = if (text.isNotEmpty()) {
            {
                TextButton(
                    onClick = {
                        scope.launch {
                            clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(attachment.label, text)))
                            isCopied = true
                            delay(2000)
                            isCopied = false
                        }
                    },
                ) {
                    Text(if (isCopied) "Copied" else "Copy")
                }
            }
        } else {
            null
        },
    )
}

@Composable
fun AttachmentThumbnail(attachment: Attachment, store: AttachmentStore, size: Dp) {
    val modifier = Modifier.size(size).clip(RoundedCornerShape(10.dp)).background(AppTheme.colors.pillSurface)
    when (attachment.type) {
        AttachmentType.Image -> AsyncImage(
            model = attachment.filename?.let(store::file),
            contentDescription = "Attached image",
            contentScale = ContentScale.Crop,
            modifier = modifier,
        )
        AttachmentType.Pdf, AttachmentType.Text -> Box(modifier, contentAlignment = Alignment.Center) {
            Icon(
                if (attachment.type == AttachmentType.Pdf) Icons.Outlined.PictureAsPdf else Icons.Outlined.Description,
                contentDescription = "Attached document",
                tint = if (attachment.type == AttachmentType.Pdf) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(24.dp),
            )
        }
    }
}

@Composable
private fun TypingIndicator() {
    Row(Modifier.padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        repeat(3) { index ->
            val progress = pulse(index * 200)
            Box(
                Modifier
                    .size(6.dp)
                    .graphicsLayer {
                        alpha = progress.value
                        val scale = 0.55f + (progress.value * 0.45f)
                        scaleX = scale
                        scaleY = scale
                    }
                    .background(MaterialTheme.colorScheme.onSurface, CircleShape),
            )
        }
    }
}

@Composable
private fun ToolCallPill(record: ToolCallRecord) {
    var isExpanded by rememberSaveable(record.id) { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val icon = when (record.name) {
        "web_search" -> Icons.Outlined.Search
        "fetch_webpage" -> Icons.Outlined.Language
        "get_current_datetime" -> Icons.Outlined.Schedule
        "calculate" -> Icons.Outlined.Calculate
        else -> Icons.Outlined.Build
    }

    Column(
        Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(colors.onSurface.copy(alpha = 0.06f))
            .clickable { isExpanded = !isExpanded }
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .animateContentSize(),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (record.isRunning) {
                CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = colors.primary)
            } else {
                Icon(
                    icon,
                    contentDescription = null,
                    tint = if (record.isError) colors.error else colors.primary,
                    modifier = Modifier.size(15.dp),
                )
            }
            Text(
                record.summary,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium, fontSize = 13.sp),
                color = colors.onSurfaceVariant,
                maxLines = 1,
                modifier = Modifier.weight(1f, fill = false),
            )
            Icon(
                if (isExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                contentDescription = null,
                tint = colors.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
        }
        if (isExpanded) {
            Column(Modifier.padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (record.arguments.isNotEmpty()) {
                    Text(
                        record.arguments,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
                record.result?.takeIf { it.isNotEmpty() }?.let { result ->
                    SelectionContainer {
                        Text(
                            if (result.length > 600) result.take(600) + "…" else result,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (record.isError) colors.error else colors.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun pulse(delayMillis: Int = 0, durationMillis: Int = 600, min: Float = 0.3f) =
    rememberInfiniteTransition(label = "pulse").animateFloat(
        initialValue = min,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(durationMillis), RepeatMode.Reverse, StartOffset(delayMillis)),
        label = "alpha",
    )
