package com.localllm.chat.services

import com.localllm.chat.models.AppSettings
import com.localllm.chat.models.ToolCallRecord
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.UUID

/** Streamed events emitted by a `ChatService` during an agent turn. */
sealed interface ChatEvent {
    data class Text(val token: String) : ChatEvent
    data class ToolStarted(val record: ToolCallRecord) : ChatEvent
    data class ToolFinished(val id: String, val result: String, val isError: Boolean) : ChatEvent
}

/** Per-chat capability toggles controlled from the composer's Tools menu. */
data class ToolOptions(
    val webSearch: Boolean = false,
    val dateTime: Boolean = true,
    val calculator: Boolean = true,
    val thinking: Boolean = true,
) {
    val hasActiveOverride: Boolean get() = webSearch || !thinking
}

data class ToolParameter(
    val name: String,
    val type: String,
    val description: String,
    val required: Boolean,
)

/** A single capability that an LLM can invoke during a turn. */
interface AgentTool {
    val name: String
    val description: String
    val parameters: List<ToolParameter>

    /** Short, user-facing description for the UI pill (e.g. `Searched "Android 16"`). */
    fun summary(arguments: Map<String, String>): String

    suspend fun execute(arguments: Map<String, String>): String

    fun ollamaSchema(): JsonObject = buildJsonObject {
        put("type", "function")
        putJsonObject("function") {
            put("name", name)
            put("description", description)
            putJsonObject("parameters") {
                put("type", "object")
                putJsonObject("properties") {
                    for (param in parameters) {
                        putJsonObject(param.name) {
                            put("type", param.type)
                            put("description", param.description)
                        }
                    }
                }
                putJsonArray("required") {
                    for (param in parameters) if (param.required) add(param.name)
                }
            }
        }
    }
}

class CalculateTool : AgentTool {
    override val name = "calculate"
    override val description =
        "ONLY call when the user explicitly asks to compute an arithmetic or mathematical expression. Accepts pure numbers and math operators only (no units, currency symbols, or HH:MM clock times)."
    override val parameters = listOf(
        ToolParameter(
            "expression",
            "string",
            "A pure numeric math expression using +, -, *, /, %, ^, parentheses, sqrt, abs, sin, cos, tan, log, ln, pi, or e.",
            true,
        ),
    )

    override fun summary(arguments: Map<String, String>): String {
        val expr = arguments["expression"].orEmpty()
        return if (expr.isEmpty()) "Calculated" else "Calculated $expr"
    }

    override suspend fun execute(arguments: Map<String, String>): String =
        MathEvaluator.evaluate(arguments["expression"].orEmpty())
}

class WebSearchTool(private val settings: AppSettings) : AgentTool {
    override val name = "web_search"
    override val description =
        "ONLY call when you need up-to-date, live, or external facts from the internet that you do not already know."
    override val parameters = listOf(
        ToolParameter("query", "string", "Concise web search query.", true),
    )

    override fun summary(arguments: Map<String, String>): String {
        val q = arguments["query"].orEmpty()
        return if (q.isEmpty()) "Searched the web" else "Searched \"$q\""
    }

    override suspend fun execute(arguments: Map<String, String>): String =
        WebSearchService.search(arguments["query"].orEmpty(), settings)
}

class FetchWebpageTool(private val maxChars: Int = 4500) : AgentTool {
    override val name = "fetch_webpage"
    override val description =
        "Fetch and read the main text of a specific webpage URL (for example a link from web_search or pasted by the user)."
    override val parameters = listOf(
        ToolParameter("url", "string", "The http or https URL to fetch.", true),
    )

    override fun summary(arguments: Map<String, String>): String {
        val raw = arguments["url"].orEmpty()
        val host = raw.toHttpUrlOrNull()?.host ?: raw
        return if (host.isEmpty()) "Read webpage" else "Read $host"
    }

    override suspend fun execute(arguments: Map<String, String>): String =
        WebSearchService.fetchWebpage(arguments["url"].orEmpty(), maxChars = maxChars)
}

object ToolRegistry {
    fun currentDateTimeString(now: ZonedDateTime = ZonedDateTime.now()): String {
        val pretty = now.format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.FULL, FormatStyle.SHORT))
        return "$pretty (${now.zone.id})"
    }

    fun activeTools(settings: AppSettings, options: ToolOptions): List<AgentTool> = buildList {
        if (options.calculator) add(CalculateTool())
        if (options.webSearch) {
            add(WebSearchTool(settings))
            add(FetchWebpageTool())
        }
    }
}

/** Guards a single assistant turn against runaway or duplicate failing tool calls. */
class ToolCallGuard(private val maxCallsPerTurn: Int = 8) {
    private var callCount = 0
    private val cachedResults = mutableMapOf<String, Pair<String, Boolean>>()

    suspend fun execute(
        tool: AgentTool?,
        name: String,
        arguments: Map<String, String>,
        onEvent: suspend (ChatEvent) -> Unit,
    ): String {
        val argsText = arguments.entries.sortedBy { it.key }.joinToString("\n") { "${it.key}: ${it.value}" }
        val key = "$name|$argsText"

        cachedResults[key]?.let { (cached, wasError) ->
            return if (wasError) {
                "This exact tool call already failed ($cached). Do not retry it; answer the user directly."
            } else {
                cached
            }
        }

        if (callCount >= maxCallsPerTurn) {
            return "Tool call limit reached for this turn. Stop calling tools and answer the user directly."
        }
        callCount++

        val recordId = UUID.randomUUID().toString()
        val summary = tool?.summary(arguments) ?: "Called $name"
        onEvent(ChatEvent.ToolStarted(ToolCallRecord(recordId, name, summary, argsText)))

        val (result, isError) = if (tool != null) {
            try {
                tool.execute(arguments) to false
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                "Tool error: ${e.message ?: e}" to true
            }
        } else {
            "Unknown tool: $name" to true
        }

        cachedResults[key] = result to isError
        onEvent(ChatEvent.ToolFinished(recordId, result, isError))
        return result
    }
}
