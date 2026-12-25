package com.localllm.chat.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.localllm.chat.models.InferenceEngine
import com.localllm.chat.services.OllamaModelInfo
import com.localllm.chat.services.OllamaService
import com.localllm.chat.ui.theme.AppTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OllamaModelsScreen(viewModel: ChatViewModel, onBack: () -> Unit) {
    val settings = viewModel.settings
    var models by remember { mutableStateOf<List<OllamaModelInfo>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var isConnecting by remember { mutableStateOf(false) }
    val canConnect = settings.ollamaHost.isNotBlank() && !isConnecting
    val colors = MaterialTheme.colorScheme
    val appColors = AppTheme.colors

    val scope = rememberCoroutineScope()
    fun connect() = scope.launch {
        isConnecting = true
        error = null
        try {
            models = OllamaService.fetchModelDetails(viewModel.settings.ollamaHost)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The saved selection is left alone: a transient failure must not discard it.
            models = null
            error = e.message ?: e.toString()
        }
        isConnecting = false
    }
    LaunchedEffect(Unit) { if (canConnect) connect() }

    DetailScaffold("Ollama", onBack) {
        item {
            FormSection(
                title = "Server",
                footer = "Start Ollama with OLLAMA_HOST=0.0.0.0 so it accepts connections from your network.",
            ) {
                FormRow {
                    Box(Modifier.fillMaxWidth()) {
                        if (settings.ollamaHost.isEmpty()) {
                            Text(
                                "http://192.168.1.10:11434",
                                style = MaterialTheme.typography.bodyLarge,
                                color = colors.onSurfaceVariant.copy(alpha = 0.6f),
                            )
                        }
                        BasicTextField(
                            value = settings.ollamaHost,
                            onValueChange = { host -> viewModel.updateSettings { it.copy(ollamaHost = host) } },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
                            cursorBrush = SolidColor(colors.primary),
                            keyboardOptions = KeyboardOptions(
                                autoCorrectEnabled = false,
                                keyboardType = KeyboardType.Uri,
                                imeAction = ImeAction.Go,
                            ),
                            keyboardActions = KeyboardActions(onGo = { if (canConnect) connect() }),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }

                FormDivider()

                val actionColor = if (canConnect) colors.primary else colors.onSurfaceVariant
                FormRow(
                    onClick = { connect() },
                    enabled = canConnect,
                    leading = { Icon(Icons.Default.Wifi, null, tint = actionColor, modifier = Modifier.size(20.dp)) },
                    trailing = {
                        if (isConnecting) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    },
                ) {
                    Text("Connect", style = MaterialTheme.typography.bodyLarge, color = actionColor)
                }
            }
        }

        error?.let { message ->
            item {
                FormSection {
                    FormRow {
                        Text(
                            "Could not reach Ollama.",
                            style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.error,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Check that Ollama is running and that the address above is correct.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            message,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.error.copy(alpha = 0.8f),
                        )
                    }
                }
            }
        }

        models?.let { availableModels ->
            item {
                FormSection(
                    title = "Models",
                    footer = if (availableModels.isNotEmpty()) "Tap a model to select it." else null,
                ) {
                    if (availableModels.isEmpty()) {
                        FormRow {
                            Text(
                                "No models found on the server.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.onSurfaceVariant,
                            )
                        }
                    } else {
                        availableModels.forEachIndexed { index, model ->
                            if (index > 0) FormDivider()
                            val isSelected = model.name == settings.selectedModel && settings.engine == InferenceEngine.Ollama
                            FormRow(
                                onClick = {
                                    viewModel.updateSettings { it.copy(selectedModel = model.name, engine = InferenceEngine.Ollama) }
                                    onBack()
                                },
                                trailing = {
                                    if (isSelected) {
                                        Icon(
                                            Icons.Default.CheckCircle,
                                            contentDescription = "Selected",
                                            tint = colors.primary,
                                            modifier = Modifier.size(20.dp),
                                        )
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
                                val paramSize = model.parameterSize?.trim()?.takeIf { it.isNotEmpty() }
                                val quant = model.quantization?.trim()?.takeIf { it.isNotEmpty() }
                                val context = model.contextLength?.takeIf { it >= 1024 }
                                val hasCapability = model.supportsTools || model.supportsThinking || model.supportsVision
                                Spacer(Modifier.height(4.dp))
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    verticalArrangement = Arrangement.spacedBy(5.dp),
                                ) {
                                    if (model.supportsTools) ModelBadge("Tools", appColors.badgeBlue)
                                    if (model.supportsThinking) ModelBadge("Thinking", Color(0xFF5856D6))
                                    if (model.supportsVision) ModelBadge("Vision", Color(0xFFAF52DE))
                                    if (!hasCapability) ModelBadge("Text", colors.onSurfaceVariant)
                                    context?.let { ModelBadge("${it / 1024}k context", Color(0xFF34C759)) }
                                    paramSize?.let { ModelBadge("$it params", Color(0xFFFF9500)) }
                                    quant?.let { ModelBadge("$it quant", colors.onSurfaceVariant) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
