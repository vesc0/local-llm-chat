package com.localllm.chat.ui

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.Calculate
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.localllm.chat.models.Attachment
import com.localllm.chat.models.AttachmentType
import com.localllm.chat.ui.theme.AppTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun ChatInput(viewModel: ChatViewModel, modifier: Modifier = Modifier) {
    var text by rememberSaveable { mutableStateOf("") }
    var showMenu by remember { mutableStateOf(false) }
    var showToolsMenu by remember { mutableStateOf(false) }
    var previewAttachment by remember { mutableStateOf<Attachment?>(null) }
    val canSend = text.isNotBlank() || viewModel.pendingAttachments.isNotEmpty()
    val appColors = AppTheme.colors
    val colors = MaterialTheme.colorScheme

    val resolver = LocalContext.current.contentResolver
    val scope = rememberCoroutineScope()
    fun queryDisplayName(uri: Uri): String? = runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && cursor.moveToFirst()) cursor.getString(idx) else null
        }
    }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')

    fun read(uri: Uri?, then: (ByteArray, String?, String?) -> Unit) {
        uri ?: return
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                val bytes = runCatching { resolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
                bytes?.let { Triple(it, resolver.getType(uri), queryDisplayName(uri)) }
            }
            result?.let { (bytes, mime, name) -> then(bytes, mime, name) }
        }
    }
    val pickImage = rememberLauncherForActivityResult(PickVisualMedia()) { uri ->
        read(uri) { bytes, _, _ -> viewModel.attachImage(bytes) }
    }
    val pickDocument = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        read(uri) { bytes, type, name ->
            viewModel.attachDocument(
                bytes,
                isPdf = type == "application/pdf" || name?.lowercase()?.endsWith(".pdf") == true,
                displayName = name,
            )
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(colors.background)
            .padding(top = 6.dp),
    ) {
        if (viewModel.pendingAttachments.isNotEmpty()) {
            LazyRow(
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(viewModel.pendingAttachments, key = { it.id }) { attachment ->
                    Box {
                        if (attachment.type == AttachmentType.Image) {
                            AttachmentThumbnail(attachment, viewModel.attachments, 60.dp)
                        } else {
                            DocumentChip(attachment) { previewAttachment = attachment }
                        }
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .offset(x = 6.dp, y = (-6).dp)
                                .size(20.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.72f))
                                .clickable { viewModel.removePendingAttachment(attachment) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Default.Close,
                                contentDescription = "Remove attachment",
                                tint = Color.White,
                                modifier = Modifier.size(12.dp),
                            )
                        }
                    }
                }
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(Modifier.padding(bottom = 2.dp)) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(appColors.pillSurface)
                        .border(0.5.dp, appColors.pillBorder, CircleShape)
                        .clickable { showMenu = !showMenu },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Default.Add,
                        contentDescription = "Add attachment",
                        tint = colors.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
                if (showMenu) {
                    val yOffsetPx = -with(LocalDensity.current) { 52.dp.roundToPx() }
                    Popup(
                        alignment = Alignment.BottomStart,
                        offset = IntOffset(0, yOffsetPx),
                        onDismissRequest = { showMenu = false },
                        properties = PopupProperties(
                            focusable = false,
                            dismissOnBackPress = true,
                            dismissOnClickOutside = true,
                        ),
                    ) {
                        Surface(
                            color = appColors.cardSurface,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(0.5.dp, appColors.pillBorder),
                            shadowElevation = 6.dp,
                            modifier = Modifier.width(188.dp),
                        ) {
                            Column {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            showMenu = false
                                            pickImage.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly))
                                        }
                                        .padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(Icons.Outlined.Image, null, tint = colors.onSurface, modifier = Modifier.size(20.dp))
                                    Spacer(Modifier.width(12.dp))
                                    Text("Photo Library", style = MaterialTheme.typography.bodyMedium, color = colors.onSurface)
                                }
                                HorizontalDivider(thickness = 0.5.dp, color = appColors.separator)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            showMenu = false
                                            pickDocument.launch(arrayOf("application/pdf", "text/*"))
                                        }
                                        .padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(Icons.Outlined.Description, null, tint = colors.onSurface, modifier = Modifier.size(20.dp))
                                    Spacer(Modifier.width(12.dp))
                                    Text("Choose File", style = MaterialTheme.typography.bodyMedium, color = colors.onSurface)
                                }
                            }
                        }
                    }
                }
            }

            Box(Modifier.padding(bottom = 2.dp)) {
                val options = viewModel.toolOptions
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(appColors.pillSurface)
                        .border(0.5.dp, appColors.pillBorder, CircleShape)
                        .clickable {
                            showMenu = false
                            showToolsMenu = !showToolsMenu
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Outlined.Tune,
                        contentDescription = "Tools and options",
                        tint = colors.onSurfaceVariant,
                        modifier = Modifier.size(19.dp),
                    )
                }
                if (showToolsMenu) {
                    val yOffsetPx = -with(LocalDensity.current) { 52.dp.roundToPx() }
                    Popup(
                        alignment = Alignment.BottomStart,
                        offset = IntOffset(0, yOffsetPx),
                        onDismissRequest = { showToolsMenu = false },
                        properties = PopupProperties(
                            focusable = false,
                            dismissOnBackPress = true,
                            dismissOnClickOutside = true,
                        ),
                    ) {
                        Surface(
                            color = appColors.cardSurface,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(0.5.dp, appColors.pillBorder),
                            shadowElevation = 6.dp,
                            modifier = Modifier.width(232.dp),
                        ) {
                            Column {
                                ToolToggleRow("Web Search", Icons.Outlined.Language, options.webSearch) {
                                    viewModel.toolOptions = options.copy(webSearch = !options.webSearch)
                                }
                                HorizontalDivider(thickness = 0.5.dp, color = appColors.separator)
                                ToolToggleRow("Date & Time", Icons.Outlined.Schedule, options.dateTime) {
                                    viewModel.toolOptions = options.copy(dateTime = !options.dateTime)
                                }
                                HorizontalDivider(thickness = 0.5.dp, color = appColors.separator)
                                ToolToggleRow("Math", Icons.Outlined.Calculate, options.calculator) {
                                    viewModel.toolOptions = options.copy(calculator = !options.calculator)
                                }
                                HorizontalDivider(thickness = 0.5.dp, color = appColors.separator)
                                ToolToggleRow("Thinking", Icons.Outlined.Psychology, options.thinking) {
                                    viewModel.toolOptions = options.copy(thinking = !options.thinking)
                                }
                            }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(22.dp))
                    .background(appColors.pillSurface)
                    .border(0.5.dp, appColors.pillBorder, RoundedCornerShape(22.dp))
                    .padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .padding(vertical = 7.dp, horizontal = 2.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (text.isEmpty()) {
                        Text(
                            "Type a message…",
                            style = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp),
                            color = colors.onSurfaceVariant.copy(alpha = 0.7f),
                        )
                    }
                    BasicTextField(
                        value = text,
                        onValueChange = { text = it },
                        textStyle = MaterialTheme.typography.bodyLarge.copy(
                            color = colors.onSurface,
                            fontSize = 16.sp,
                        ),
                        cursorBrush = SolidColor(colors.primary),
                        maxLines = 5,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                if (viewModel.isGenerating) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(colors.onSurface)
                            .clickable(onClick = viewModel::stop),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Default.Stop,
                            contentDescription = "Stop generating",
                            tint = colors.background,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                } else {
                    val buttonBg = if (canSend) colors.primary else colors.onSurfaceVariant.copy(alpha = 0.28f)
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(buttonBg)
                            .clickable(enabled = canSend) {
                                viewModel.send(text)
                                text = ""
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Default.ArrowUpward,
                            contentDescription = "Send message",
                            tint = Color.White,
                            modifier = Modifier.size(17.dp),
                        )
                    }
                }
            }
        }
    }

    previewAttachment?.let { attachment ->
        DocumentPreviewDialog(attachment) { previewAttachment = null }
    }
}

@Composable
private fun ToolToggleRow(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    enabled: Boolean,
    onToggle: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = if (enabled) colors.primary else colors.onSurfaceVariant.copy(alpha = 0.55f),
            modifier = Modifier.size(19.dp),
        )
        Spacer(Modifier.width(12.dp))
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = if (enabled) colors.onSurface else colors.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Box(
            modifier = Modifier
                .size(width = 36.dp, height = 22.dp)
                .clip(CircleShape)
                .background(if (enabled) colors.primary else colors.onSurfaceVariant.copy(alpha = 0.28f))
                .padding(2.dp),
            contentAlignment = if (enabled) Alignment.CenterEnd else Alignment.CenterStart,
        ) {
            Box(
                modifier = Modifier
                    .size(18.dp)
                    .clip(CircleShape)
                    .background(Color.White),
            )
        }
    }
}
