package com.localllm.chat.models

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.UUID

val AppJson = Json { ignoreUnknownKeys = true }

private fun newId() = UUID.randomUUID().toString()

@Serializable
enum class Role {
    @SerialName("user") User,
    @SerialName("assistant") Assistant,
    @SerialName("system") System,
}

@Serializable
enum class AttachmentType { Image, Pdf, Text }

@Serializable
data class Attachment(
    val id: String = newId(),
    val type: AttachmentType,
    /** Name of the file inside the attachments directory (for images). */
    val filename: String? = null,
    /** User-facing name for attached documents (e.g. `Report.pdf`). */
    val displayName: String? = null,
    val extractedText: String? = null,
) {
    val label: String
        get() = displayName?.takeIf { it.isNotBlank() } ?: when (type) {
            AttachmentType.Image -> "Image"
            AttachmentType.Pdf -> "Document.pdf"
            AttachmentType.Text -> "Document.txt"
        }
}

@Serializable
data class ToolCallRecord(
    val id: String = newId(),
    val name: String,
    val summary: String,
    val arguments: String,
    val result: String? = null,
    val isError: Boolean = false,
) {
    val isRunning: Boolean get() = result == null
}

@Serializable
enum class MessageSegmentKind { Thought, ToolCall, Text }

@Serializable
data class MessageSegment(
    val id: String = newId(),
    val kind: MessageSegmentKind,
    val text: String = "",
    val startedAt: Long? = null,
    val durationMillis: Long? = null,
    val toolCall: ToolCallRecord? = null,
)

@Serializable
data class Message(
    val id: String = newId(),
    val role: Role,
    val content: String,
    val timestamp: Long = System.currentTimeMillis(),
    val isStreaming: Boolean = false,
    val isCancelled: Boolean = false,
    val thoughtMillis: Long? = null,
    val errorMessage: String? = null,
    val attachments: List<Attachment> = emptyList(),
    val toolCalls: List<ToolCallRecord> = emptyList(),
    val segments: List<MessageSegment> = emptyList(),
)

/** The text sent to a model: the typed content followed by any attached documents. */
val Message.prompt: String
    get() {
        val documents = attachments.mapNotNull { attachment ->
            val text = attachment.extractedText?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val name = attachment.displayName?.takeIf { it.isNotBlank() }
            if (name != null) "[$name]\n$text" else text
        }
        if (documents.isEmpty()) return content
        val body = documents.joinToString("\n\n---\n\n")
        return if (content.isEmpty()) "Here are the attached documents:\n\n$body"
        else "$content\n\nAttached documents:\n\n$body"
    }

val Message.answerText: String
    get() {
        if (segments.isNotEmpty()) {
            val texts = segments
                .filter { it.kind == MessageSegmentKind.Text }
                .map { ThoughtParser.stripArtifacts(it.text).trim() }
                .filter { it.isNotEmpty() }
            if (texts.isNotEmpty()) return texts.joinToString("\n\n")
        }
        return ThoughtParser.parse(content).answer
    }

val Message.allToolCalls: List<ToolCallRecord>
    get() {
        val fromSegments = segments.mapNotNull { it.toolCall }
        return if (fromSegments.isNotEmpty()) fromSegments else toolCalls
    }

fun Message.appendStreamToken(token: String, now: Long = System.currentTimeMillis()): Message {
    val updatedContent = content + token
    val list = segments.toMutableList()
    val last = list.lastOrNull()
    if (last != null && (last.kind == MessageSegmentKind.Text || (last.kind == MessageSegmentKind.Thought && last.durationMillis == null))) {
        list[list.lastIndex] = last.copy(text = last.text + token)
    } else {
        list.add(MessageSegment(kind = MessageSegmentKind.Text, text = token, startedAt = now))
    }
    normalizeTail(list, now)
    val updatedThoughtMillis = thoughtMillis
        ?: list.firstOrNull { it.kind == MessageSegmentKind.Thought && it.durationMillis != null }?.durationMillis
    return copy(content = updatedContent, segments = list, thoughtMillis = updatedThoughtMillis)
}

fun Message.recordToolStarted(record: ToolCallRecord, now: Long = System.currentTimeMillis()): Message {
    val list = segments.toMutableList()
    closeTailForTool(list, now)
    list.add(MessageSegment(kind = MessageSegmentKind.ToolCall, toolCall = record))
    return copy(toolCalls = toolCalls + record, segments = list)
}

fun Message.recordToolFinished(id: String, result: String, isError: Boolean): Message = copy(
    toolCalls = toolCalls.map { call ->
        if (call.id == id) call.copy(result = result, isError = isError) else call
    },
    segments = segments.map { seg ->
        if (seg.toolCall?.id == id) seg.copy(toolCall = seg.toolCall.copy(result = result, isError = isError)) else seg
    },
)

fun Message.finishStreaming(now: Long = System.currentTimeMillis()): Message {
    if (segments.isEmpty()) return copy(isStreaming = false)
    val list = segments.toMutableList()
    normalizeTail(list, now)
    val cleaned = list.mapNotNull { seg ->
        when (seg.kind) {
            MessageSegmentKind.Thought -> {
                val text = ThoughtParser.stripArtifacts(seg.text).trim()
                if (text.isEmpty()) null
                else seg.copy(
                    text = text,
                    durationMillis = seg.durationMillis ?: (now - (seg.startedAt ?: now)).coerceAtLeast(0L),
                )
            }
            MessageSegmentKind.Text -> {
                val text = ThoughtParser.stripArtifacts(seg.text).trim()
                if (text.isEmpty()) null else seg.copy(text = text)
            }
            MessageSegmentKind.ToolCall -> seg
        }
    }
    return copy(isStreaming = false, segments = cleaned)
}

private fun closeTailForTool(list: MutableList<MessageSegment>, now: Long) {
    normalizeTail(list, now)
    val last = list.lastOrNull() ?: return
    when {
        last.kind == MessageSegmentKind.Thought && last.durationMillis == null -> {
            val cleaned = ThoughtParser.stripArtifacts(last.text).trim()
            if (cleaned.isEmpty()) {
                list.removeAt(list.lastIndex)
            } else {
                val start = last.startedAt ?: now
                list[list.lastIndex] = last.copy(text = cleaned, durationMillis = (now - start).coerceAtLeast(0L))
            }
        }
        last.kind == MessageSegmentKind.Text -> {
            val cleaned = ThoughtParser.stripArtifacts(last.text).trim()
            if (cleaned.isEmpty()) list.removeAt(list.lastIndex)
            else list[list.lastIndex] = last.copy(text = cleaned)
        }
    }
}

private fun normalizeTail(list: MutableList<MessageSegment>, now: Long) {
    while (list.isNotEmpty()) {
        val idx = list.lastIndex
        var current = list[idx]

        val stripped = ThoughtParser.stripArtifacts(current.text)
        if (stripped != current.text) {
            current = current.copy(text = stripped)
            list[idx] = current
        }

        when {
            current.kind == MessageSegmentKind.Text -> {
                val openMatch = ThoughtParser.firstOpenTag(current.text)
                if (openMatch != null) {
                    val before = current.text.substring(0, openMatch.range.first)
                    val after = current.text.substring(openMatch.range.last + 1)
                    list.removeAt(idx)
                    if (before.isNotBlank()) {
                        list.add(MessageSegment(kind = MessageSegmentKind.Text, text = before, startedAt = current.startedAt))
                    }
                    list.add(MessageSegment(kind = MessageSegmentKind.Thought, text = after, startedAt = now))
                    continue
                }
                val closeMatch = ThoughtParser.firstCloseTag(current.text)
                if (closeMatch != null) {
                    val before = current.text.substring(0, closeMatch.range.first).trim()
                    val after = current.text.substring(closeMatch.range.last + 1).trimStart('\n', '\r')
                    val start = current.startedAt ?: now
                    list.removeAt(idx)
                    if (before.isNotEmpty()) {
                        list.add(
                            MessageSegment(
                                kind = MessageSegmentKind.Thought,
                                text = before,
                                startedAt = start,
                                durationMillis = (now - start).coerceAtLeast(0L),
                            ),
                        )
                    }
                    if (after.isNotEmpty()) {
                        list.add(MessageSegment(kind = MessageSegmentKind.Text, text = after, startedAt = now))
                        continue
                    }
                    break
                }
                break
            }
            current.kind == MessageSegmentKind.Thought && current.durationMillis == null -> {
                val closeMatch = ThoughtParser.firstCloseTag(current.text)
                if (closeMatch != null) {
                    val before = current.text.substring(0, closeMatch.range.first).trim()
                    val after = current.text.substring(closeMatch.range.last + 1).trimStart('\n', '\r')
                    val start = current.startedAt ?: now
                    list.removeAt(idx)
                    if (before.isNotEmpty()) {
                        list.add(
                            MessageSegment(
                                kind = MessageSegmentKind.Thought,
                                text = before,
                                startedAt = start,
                                durationMillis = (now - start).coerceAtLeast(0L),
                            ),
                        )
                    }
                    if (after.isNotEmpty()) {
                        list.add(MessageSegment(kind = MessageSegmentKind.Text, text = after, startedAt = now))
                        continue
                    }
                    break
                }
                break
            }
            else -> break
        }
    }
}

@Serializable
data class Conversation(
    val id: String = newId(),
    val title: String,
    val messages: List<Message> = emptyList(),
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
) {
    val attachmentFilenames
        get() = messages.flatMap { it.attachments }
            .filter { it.type == AttachmentType.Image }
            .mapNotNull { it.filename }
}

@Serializable
enum class ThemeMode { Dark, Light, Auto }

@Serializable
enum class InferenceEngine(val label: String) {
    Ollama("Ollama"),
    LiteRt("LiteRT"),
    GeminiNano("Gemini Nano"),
}

@Serializable
enum class WebSearchProvider(val label: String) {
    DuckDuckGo("DuckDuckGo"),
    SearXNG("SearXNG"),
    Tavily("Tavily"),
    Brave("Brave"),
}

@Serializable
data class AppSettings(
    val ollamaHost: String = "",
    val selectedModel: String = "",
    val localModel: String = "",
    val engine: InferenceEngine = InferenceEngine.LiteRt,
    val themeMode: ThemeMode = ThemeMode.Auto,
    val systemPrompt: String = "",
    val webSearchProvider: WebSearchProvider = WebSearchProvider.DuckDuckGo,
    val searxngUrl: String = "",
    val webSearchApiKey: String = "",
) {
    /** The active model's short name, without its Hugging Face namespace. */
    val activeModelName: String?
        get() = when (engine) {
            InferenceEngine.Ollama -> selectedModel
            InferenceEngine.LiteRt -> localModel
            InferenceEngine.GeminiNano -> "Gemini Nano"
        }.substringAfterLast('/').ifEmpty { null }
}
