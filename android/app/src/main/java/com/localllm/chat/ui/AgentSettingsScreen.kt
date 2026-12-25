package com.localllm.chat.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.localllm.chat.models.WebSearchProvider

@Composable
fun AgentSettingsScreen(viewModel: ChatViewModel, onBack: () -> Unit) {
    val settings = viewModel.settings
    val colors = MaterialTheme.colorScheme
    val promptScroll = rememberScrollState()

    DetailScaffold("Tools & Instructions", onBack) {
        item {
            FormSection(
                title = "Custom Instructions",
                footer = "Guides how the assistant responds (tone, language, formatting).",
            ) {
                FormRow {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(140.dp)
                            .verticalScroll(promptScroll)
                            .padding(vertical = 2.dp),
                    ) {
                        if (settings.systemPrompt.isEmpty()) {
                            Text(
                                "Optional instructions sent with every chat…",
                                style = MaterialTheme.typography.bodyLarge,
                                color = colors.onSurfaceVariant.copy(alpha = 0.6f),
                            )
                        }
                        BasicTextField(
                            value = settings.systemPrompt,
                            onValueChange = { prompt -> viewModel.updateSettings { it.copy(systemPrompt = prompt) } },
                            textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
                            cursorBrush = SolidColor(colors.primary),
                            modifier = Modifier.fillMaxWidth().heightIn(min = 140.dp),
                        )
                    }
                }
            }
        }

        item {
            val webFooter = when (settings.webSearchProvider) {
                WebSearchProvider.DuckDuckGo ->
                    "Works out of the box with no API key. Enable Web Search from the Tools menu in chat."
                WebSearchProvider.SearXNG ->
                    "Enter the base URL of your self-hosted SearXNG instance with JSON format enabled."
                WebSearchProvider.Tavily ->
                    "Uses Tavily Search API (tavily.com)."
                WebSearchProvider.Brave ->
                    "Uses Brave Search API (api.search.brave.com)."
            }
            FormSection(title = "Web Search", footer = webFooter) {
                SegmentedControl(
                    options = WebSearchProvider.entries,
                    selected = settings.webSearchProvider,
                    label = { it.label },
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                ) { provider -> viewModel.updateSettings { it.copy(webSearchProvider = provider) } }

                when (settings.webSearchProvider) {
                    WebSearchProvider.DuckDuckGo -> Unit
                    WebSearchProvider.SearXNG -> {
                        FormDivider()
                        FormRow {
                            Box(Modifier.fillMaxWidth()) {
                                if (settings.searxngUrl.isEmpty()) {
                                    Text(
                                        "http://192.168.1.10:8080",
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = colors.onSurfaceVariant.copy(alpha = 0.6f),
                                    )
                                }
                                BasicTextField(
                                    value = settings.searxngUrl,
                                    onValueChange = { url -> viewModel.updateSettings { it.copy(searxngUrl = url) } },
                                    singleLine = true,
                                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
                                    cursorBrush = SolidColor(colors.primary),
                                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }
                    WebSearchProvider.Tavily, WebSearchProvider.Brave -> {
                        FormDivider()
                        FormRow {
                            Box(Modifier.fillMaxWidth()) {
                                if (settings.webSearchApiKey.isEmpty()) {
                                    Text(
                                        "API Key",
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = colors.onSurfaceVariant.copy(alpha = 0.6f),
                                    )
                                }
                                BasicTextField(
                                    value = settings.webSearchApiKey,
                                    onValueChange = { key -> viewModel.updateSettings { it.copy(webSearchApiKey = key) } },
                                    singleLine = true,
                                    visualTransformation = PasswordVisualTransformation(),
                                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
                                    cursorBrush = SolidColor(colors.primary),
                                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
