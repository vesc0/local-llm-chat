package com.localllm.chat.ui

import android.text.format.DateFormat
import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import coil3.compose.AsyncImage
import com.localllm.chat.models.Attachment
import com.localllm.chat.models.AttachmentType
import com.localllm.chat.ui.theme.AppTheme
import java.io.File
import java.util.Date

@Composable
fun ImagesScreen(viewModel: ChatViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    var images by remember { mutableStateOf(emptyList<File>()) }
    var preview by remember { mutableStateOf<File?>(null) }
    val colors = MaterialTheme.colorScheme
    val appColors = AppTheme.colors

    LaunchedEffect(Unit) { images = viewModel.attachments.listImages() }

    fun delete(file: File) {
        images -= file
        viewModel.deleteAttachments(listOf(file.name))
    }

    DetailScaffold("Uploaded Images", onBack) {
        if (images.isEmpty()) {
            item {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 64.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(
                        Icons.Outlined.Image,
                        contentDescription = null,
                        tint = colors.onSurfaceVariant.copy(alpha = 0.6f),
                        modifier = Modifier.size(44.dp),
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "No Images",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.onSurfaceVariant,
                    )
                }
            }
        } else {
            item {
                FormSection {
                    images.forEachIndexed { index, file ->
                        if (index > 0) FormDivider()
                        FormRow(
                            onClick = { preview = file },
                            leading = {
                                AsyncImage(
                                    model = file,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.size(56.dp).clip(RoundedCornerShape(10.dp)),
                                )
                            },
                            trailing = {
                                IconButton(
                                    onClick = { delete(file) },
                                    modifier = Modifier.size(32.dp),
                                ) {
                                    Icon(
                                        Icons.Outlined.Delete,
                                        contentDescription = "Delete",
                                        tint = colors.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            },
                        ) {
                            Text(
                                file.name,
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                "${Formatter.formatShortFileSize(context, file.length())} • ${DateFormat.getDateFormat(context).format(Date(file.lastModified()))}",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }

    preview?.let { file ->
        Dialog(onDismissRequest = { preview = null }) {
            Surface(
                color = appColors.cardSurface,
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        TextButton(onClick = { preview = null }) {
                            Text("Done", fontWeight = FontWeight.SemiBold)
                        }
                        Text(
                            "Image",
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.onSurface,
                        )
                        IconButton(onClick = {
                            delete(file)
                            preview = null
                        }) {
                            Icon(Icons.Outlined.Delete, "Delete", tint = colors.error)
                        }
                    }
                    HorizontalDivider(thickness = 0.5.dp, color = appColors.separator)
                    AsyncImage(
                        model = file,
                        contentDescription = "Image preview",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxWidth().padding(16.dp).clip(RoundedCornerShape(12.dp)),
                    )
                }
            }
        }
    }
}

private data class UploadedFileEntry(
    val conversationId: String,
    val conversationTitle: String,
    val messageId: String,
    val timestamp: Long,
    val attachment: Attachment,
)

@Composable
fun UploadedFilesScreen(viewModel: ChatViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val appColors = AppTheme.colors
    var previewAttachment by remember { mutableStateOf<Attachment?>(null) }

    val entries = remember(viewModel.conversations) {
        viewModel.conversations.flatMap { conversation ->
            conversation.messages.flatMap { message ->
                message.attachments
                    .filter { it.type != AttachmentType.Image }
                    .map { attachment ->
                        UploadedFileEntry(
                            conversationId = conversation.id,
                            conversationTitle = conversation.title,
                            messageId = message.id,
                            timestamp = message.timestamp,
                            attachment = attachment,
                        )
                    }
            }
        }.sortedByDescending { it.timestamp }
    }

    DetailScaffold("Uploaded Files", onBack) {
        if (entries.isEmpty()) {
            item {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 64.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(
                        Icons.Outlined.Description,
                        contentDescription = null,
                        tint = colors.onSurfaceVariant.copy(alpha = 0.6f),
                        modifier = Modifier.size(44.dp),
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "No Uploaded Files",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.onSurfaceVariant,
                    )
                }
            }
        } else {
            item {
                FormSection {
                    entries.forEachIndexed { index, entry ->
                        if (index > 0) FormDivider()
                        val isPdf = entry.attachment.type == AttachmentType.Pdf
                        val chars = entry.attachment.extractedText?.length ?: 0
                        val sizeText = if (chars >= 1000) "%.1fk chars".format(chars / 1000.0) else "$chars chars"
                        val dateText = DateFormat.getDateFormat(context).format(Date(entry.timestamp))

                        FormRow(
                            onClick = { previewAttachment = entry.attachment },
                            leading = {
                                Box(
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(appColors.pillSurface),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        if (isPdf) Icons.Outlined.PictureAsPdf else Icons.Outlined.Description,
                                        contentDescription = null,
                                        tint = if (isPdf) colors.error else colors.onSurfaceVariant,
                                        modifier = Modifier.size(22.dp),
                                    )
                                }
                            },
                            trailing = {
                                IconButton(
                                    onClick = {
                                        viewModel.deleteDocumentAttachment(
                                            entry.conversationId,
                                            entry.messageId,
                                            entry.attachment.id,
                                        )
                                    },
                                    modifier = Modifier.size(32.dp),
                                ) {
                                    Icon(
                                        Icons.Outlined.Delete,
                                        contentDescription = "Delete",
                                        tint = colors.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            },
                        ) {
                            Text(
                                entry.attachment.label,
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                color = colors.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                "${if (isPdf) "PDF" else "Text"} · $sizeText • $dateText",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                entry.conversationTitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.onSurfaceVariant.copy(alpha = 0.7f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }

    previewAttachment?.let { attachment ->
        DocumentPreviewDialog(attachment) { previewAttachment = null }
    }
}
