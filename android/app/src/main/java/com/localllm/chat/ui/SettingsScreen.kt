package com.localllm.chat.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.localllm.chat.models.InferenceEngine
import com.localllm.chat.models.ThemeMode
import com.localllm.chat.services.GeminiNanoService
import com.localllm.chat.services.OllamaService
import kotlinx.coroutines.CancellationException

@Composable
fun SettingsScreen(viewModel: ChatViewModel, onNavigate: (String) -> Unit, onBack: () -> Unit) {
    val settings = viewModel.settings
    val colors = MaterialTheme.colorScheme
    var confirmingClear by remember { mutableStateOf(false) }
    var nanoReason by remember { mutableStateOf<String?>(null) }

    // A model counts as active only while it can be used: downloaded for LiteRT,
    // served by a reachable host for Ollama. The stored selection is never discarded.
    val isAvailable by produceState<Boolean?>(null, settings.engine, settings.ollamaHost, settings.selectedModel, settings.localModel) {
        value = null
        value = when (settings.engine) {
            InferenceEngine.Ollama -> runCatching { settings.selectedModel in OllamaService.fetchModels(settings.ollamaHost) }
                .getOrElse { if (it is CancellationException) throw it else false }
            InferenceEngine.LiteRt -> viewModel.models.file(settings.localModel) != null
            InferenceEngine.GeminiNano -> GeminiNanoService.status().also { nanoReason = it.second }.first
        }
    }

    DetailScaffold("Settings", onBack) {
        item {
            FormSection("Model Manager") {
                SegmentedControl(
                    options = InferenceEngine.entries,
                    selected = settings.engine,
                    label = { it.label },
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                ) { engine -> viewModel.updateSettings { it.copy(engine = engine) } }

                FormDivider()

                FormRow(
                    trailing = {
                        when (isAvailable) {
                            null -> CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            true -> Text(
                                settings.activeModelName.orEmpty(),
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.primary,
                            )
                            false -> Text(
                                "None",
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.error,
                            )
                        }
                    },
                ) {
                    Text("Active Model", style = MaterialTheme.typography.bodyLarge, color = colors.onSurface)
                }

                when (settings.engine) {
                    InferenceEngine.Ollama -> {
                        FormDivider()
                        NavigationRow("Select Ollama Model") { onNavigate("ollama") }
                    }
                    InferenceEngine.LiteRt -> {
                        FormDivider()
                        NavigationRow("Manage Models") { onNavigate("models") }
                    }
                    InferenceEngine.GeminiNano -> nanoReason?.let { reason ->
                        FormDivider()
                        FormRow {
                            Text(
                                reason,
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }

        item {
            FormSection("Assistant") {
                NavigationRow("Tools & Instructions") { onNavigate("agent") }
            }
        }

        item {
            FormSection("Storage") {
                NavigationRow("Manage Uploaded Images") { onNavigate("images") }
                FormDivider()
                NavigationRow("Manage Uploaded Files") { onNavigate("files") }
                FormDivider()
                FormRow(onClick = { confirmingClear = true }) {
                    Text(
                        "Delete All Downloaded Models",
                        style = MaterialTheme.typography.bodyLarge,
                        color = colors.error,
                    )
                }
            }
        }

        item {
            FormSection("Appearance") {
                SegmentedControl(
                    options = ThemeMode.entries,
                    selected = settings.themeMode,
                    label = { it.name },
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                ) { mode -> viewModel.updateSettings { it.copy(themeMode = mode) } }
            }
        }
    }

    if (confirmingClear) {
        ConfirmDialog("Delete all downloaded models?", viewModel::deleteAllModels) { confirmingClear = false }
    }
}
