package com.localllm.chat.services

import com.localllm.chat.models.AppSettings
import com.localllm.chat.models.ToolCallRecord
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

class CurrentDateTimeTool : AgentTool {
    override val name = "get_current_datetime"
    override val description = "Get the user's current local date, time, day of the week, and timezone."
    override val parameters = emptyList<ToolParameter>()

    override fun summary(arguments: Map<String, String>) = "Checked date & time"

    override suspend fun execute(arguments: Map<String, String>): String {
        val now = ZonedDateTime.now()
        val pretty = now.format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.FULL, FormatStyle.MEDIUM))
        val iso = now.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
        return "$pretty (${now.zone.id}, ISO: $iso)"
    }
}

class CalculateTool : AgentTool {
    override val name = "calculate"
    override val description =
        "Evaluate a mathematical expression safely (supports +, -, *, /, %, ^, parentheses, sqrt, abs, sin, cos, tan, log, ln, pi, e)."
    override val parameters = listOf(
        ToolParameter("expression", "string", "The math expression to evaluate, e.g. '(1250 * 0.18) + sqrt(144)'.", true),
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
    override val description = "Search the internet for up-to-date information, news, facts, or documentation."
    override val parameters = listOf(
        ToolParameter("query", "string", "The search query.", true),
    )

    override fun summary(arguments: Map<String, String>): String {
        val q = arguments["query"].orEmpty()
        return if (q.isEmpty()) "Searched the web" else "Searched \"$q\""
    }

    override suspend fun execute(arguments: Map<String, String>): String =
        WebSearchService.search(arguments["query"].orEmpty(), settings)
}

class FetchWebpageTool : AgentTool {
    override val name = "fetch_webpage"
    override val description = "Fetch and read the main text content of a webpage URL."
    override val parameters = listOf(
        ToolParameter("url", "string", "The http or https URL to fetch.", true),
    )

    override fun summary(arguments: Map<String, String>): String {
        val raw = arguments["url"].orEmpty()
        val host = raw.toHttpUrlOrNull()?.host ?: raw
        return if (host.isEmpty()) "Read webpage" else "Read $host"
    }

    override suspend fun execute(arguments: Map<String, String>): String =
        WebSearchService.fetchWebpage(arguments["url"].orEmpty())
}

object ToolRegistry {
    fun activeTools(settings: AppSettings, options: ToolOptions): List<AgentTool> = buildList {
        if (options.dateTime) add(CurrentDateTimeTool())
        if (options.calculator) add(CalculateTool())
        if (options.webSearch) {
            add(WebSearchTool(settings))
            add(FetchWebpageTool())
        }
    }
}
