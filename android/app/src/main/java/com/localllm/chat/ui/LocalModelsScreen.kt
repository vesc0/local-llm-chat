package com.localllm.chat.ui

import android.text.format.Formatter
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.localllm.chat.models.InferenceEngine
import com.localllm.chat.services.LocalModel
import com.localllm.chat.ui.theme.AppTheme

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LocalModelsScreen(viewModel: ChatViewModel, onBack: () -> Unit) {
    val manager = viewModel.models
    val settings = viewModel.settings
    val context = LocalContext.current
    fun size(bytes: Long) = Formatter.formatShortFileSize(context, bytes)
    var repoId by rememberSaveable { mutableStateOf("") }
    var deleting by remember { mutableStateOf<LocalModel?>(null) }
    val canDownload = repoId.isNotBlank()
    val colors = MaterialTheme.colorScheme
    val appColors = AppTheme.colors

    LaunchedEffect(Unit) {
        manager.clearStatus()
        manager.refresh()
    }

    DetailScaffold("Models", onBack) {
        item {
            FormSection("Download") {
                FormRow {
                    Box(Modifier.fillMaxWidth()) {
                        if (repoId.isEmpty()) {
                            Text(
                                "litert-community/Qwen2.5-1.5B-Instruct",
                                style = MaterialTheme.typography.bodyLarge,
                                color = colors.onSurfaceVariant.copy(alpha = 0.6f),
                            )
                        }
                        BasicTextField(
                            value = repoId,
                            onValueChange = { repoId = it },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
                            cursorBrush = SolidColor(colors.primary),
                            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }

                FormDivider()

                if (manager.downloadJob != null) {
                    val total = manager.totalBytes
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            LinearProgressIndicator(
                                progress = { if (total > 0) manager.downloadedBytes.toFloat() / total else 0f },
                                color = colors.primary,
                                trackColor = appColors.segmentedTrack,
                                modifier = Modifier.weight(1f).clip(RoundedCornerShape(4.dp)),
                            )
                            IconButton(onClick = manager::cancelDownload, modifier = Modifier.size(32.dp)) {
                                Icon(Icons.Default.Cancel, "Cancel download", tint = colors.error, modifier = Modifier.size(20.dp))
                            }
                        }
                        val progress = if (total > 0) {
                            " ${manager.downloadedBytes * 100 / total}% (${size(manager.downloadedBytes)} / ${size(total)})"
                        } else {
                            ""
                        }
                        Text(
                            "Downloading…$progress",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                } else {
                    val actionColor = if (canDownload) colors.primary else colors.onSurfaceVariant
                    FormRow(
                        onClick = {
                            viewModel.downloadModel(repoId)
                            repoId = ""
                        },
                        enabled = canDownload,
                        leading = { Icon(Icons.Default.Download, null, tint = actionColor, modifier = Modifier.size(20.dp)) },
                    ) {
                        Text("Download", style = MaterialTheme.typography.bodyLarge, color = actionColor)
                    }
                }

                if (manager.status.isNotEmpty()) {
                    FormDivider()
                    FormRow {
                        Text(manager.status, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    }
                }
            }
        }

        item {
            FormSection(
                title = "Downloaded",
                footer = if (manager.models.isNotEmpty()) "Tap a model to select it." else null,
            ) {
                if (manager.models.isEmpty()) {
                    FormRow {
                        Text(
                            "No models downloaded yet.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurfaceVariant,
                        )
                    }
                } else {
                    manager.models.forEachIndexed { index, model ->
                        if (index > 0) FormDivider()
                        val isSelected = model.repoId == settings.localModel && settings.engine == InferenceEngine.LiteRt
                        FormRow(
                            onClick = {
                                viewModel.updateSettings { it.copy(localModel = model.repoId, engine = InferenceEngine.LiteRt) }
                                onBack()
                            },
                            trailing = {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    if (isSelected) {
                                        Icon(
                                            Icons.Default.CheckCircle,
                                            contentDescription = "Selected",
                                            tint = colors.primary,
                                            modifier = Modifier.size(20.dp),
                                        )
                                    }
                                    IconButton(
                                        onClick = { deleting = model },
                                        modifier = Modifier.size(32.dp),
                                    ) {
                                        Icon(
                                            Icons.Outlined.Delete,
                                            contentDescription = "Delete",
                                            tint = colors.onSurfaceVariant,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                }
                            },
                        ) {
                            Text(
                                model.name,
                                style = MaterialTheme.typography.bodyLarge.copy(
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                ),
                                color = if (isSelected) colors.primary else colors.onSurface,
                            )
                            Text(
                                model.namespace,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(4.dp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                verticalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                ModelBadge("Text", colors.onSurfaceVariant)
                                model.parameterCount?.takeIf { it.isNotBlank() }?.let {
                                    ModelBadge("$it params", Color(0xFFFF9500))
                                }
                                ModelBadge("${size(model.sizeBytes)} on disk", Color(0xFF00A8B5))
                            }
                        }
                    }
                }
            }
        }
    }

    deleting?.let { model ->
        ConfirmDialog("Delete ${model.name}?", { viewModel.deleteModel(model) }) { deleting = null }
    }
}
