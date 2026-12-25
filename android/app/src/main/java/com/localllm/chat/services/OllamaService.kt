package com.localllm.chat.services

import com.localllm.chat.models.AppJson
import com.localllm.chat.models.Message
import com.localllm.chat.models.ThoughtTagger
import com.localllm.chat.models.ToolCallRecord
import com.localllm.chat.models.prompt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.util.UUID
import java.util.concurrent.TimeUnit

data class OllamaModelInfo(
    val name: String,
    val parameterSize: String? = null,
    val quantization: String? = null,
    val contextLength: Int? = null,
    val capabilities: List<String> = emptyList(),
) {
    val supportsTools: Boolean get() = "tools" in capabilities
    val supportsVision: Boolean get() = "vision" in capabilities
    val supportsThinking: Boolean get() = "thinking" in capabilities
}

class OllamaService(
    private val host: HttpUrl,
    private val model: String,
    private val attachments: AttachmentStore,
) : ChatService {

    override fun stream(messages: List<Message>): Flow<String> =
        streamWithTools(messages, emptyList(), thinkingEnabled = true).mapNotNull { (it as? ChatEvent.Text)?.token }

    override fun streamWithTools(
        messages: List<Message>,
        tools: List<AgentTool>,
        thinkingEnabled: Boolean,
    ): Flow<ChatEvent> = flow {
        val wireMessages = buildInitialMessages(messages).toMutableList()
        var includeTools = tools.isNotEmpty()
        var sendThinkOff = !thinkingEnabled
        val guard = ToolCallGuard()
        var round = 0
        var needsFinalAnswer = false

        while (round < MAX_TOOL_ROUNDS) {
            currentCoroutineContext().ensureActive()
            val body = buildRequestBody(wireMessages, if (includeTools) tools else emptyList(), disableThinking = sendThinkOff)
            val request = Request.Builder()
                .url(host.endpoint("api/chat"))
                .post(body.toRequestBody("application/json".toMediaType()))
                .build()

            val call = httpClient.newCall(request)
            var roundContent = ""
            val roundToolCalls = mutableListOf<ToolCallChunk>()
            var retry = false

            try {
                call.execute().use { response ->
                    // If the chosen Ollama model doesn't support tools or `think`, retry cleanly without them.
                    if (response.code == 400 && (includeTools || sendThinkOff)) {
                        if (includeTools) includeTools = false else sendThinkOff = false
                        retry = true
                        return@use
                    }
                    validate(response)
                    val tagger = ThoughtTagger()
                    val source = response.body.source()
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val line = source.readUtf8Line() ?: break
                        val chunk = runCatching { AppJson.decodeFromString<StreamChunk>(line) }.getOrNull() ?: continue
                        chunk.error?.let { error(it) }
                        val rendered = tagger.render(chunk.message?.thinking, chunk.message?.content)
                        if (rendered.isNotEmpty()) {
                            roundContent += rendered
                            emit(ChatEvent.Text(rendered))
                        }
                        chunk.message?.toolCalls?.let { roundToolCalls.addAll(it) }
                    }
                    val tail = tagger.finish()
                    if (tail.isNotEmpty()) emit(ChatEvent.Text(tail))
                }
            } catch (e: CancellationException) {
                call.cancel()
                throw e
            }

            if (retry) continue
            round++
            if (roundToolCalls.isEmpty()) {
                needsFinalAnswer = false
                break
            }

            wireMessages.add(
                buildJsonObject {
                    put("role", "assistant")
                    put("content", roundContent)
                    putJsonArray("tool_calls") {
                        for (tc in roundToolCalls) {
                            addJsonObject {
                                putJsonObject("function") {
                                    put("name", tc.function.name)
                                    put("arguments", tc.function.arguments ?: JsonObject(emptyMap()))
                                }
                            }
                        }
                    }
                },
            )

            for (tc in roundToolCalls) {
                currentCoroutineContext().ensureActive()
                val args = tc.function.arguments.orEmpty().mapValues { (_, v) ->
                    (v as? JsonPrimitive)?.contentOrNull ?: v.toString()
                }
                val tool = tools.firstOrNull { it.name == tc.function.name }
                val result = guard.execute(tool, tc.function.name, args) { emit(it) }
                wireMessages.add(
                    buildJsonObject {
                        put("role", "tool")
                        put("content", result)
                    },
                )
            }
            needsFinalAnswer = true
        }

        // If we hit the tool-round cap while the model was still requesting tools,
        // run one final tool-free pass so the user always gets a complete reply.
        if (needsFinalAnswer) {
            currentCoroutineContext().ensureActive()
            val body = buildRequestBody(wireMessages, emptyList(), disableThinking = sendThinkOff)
            val request = Request.Builder()
                .url(host.endpoint("api/chat"))
                .post(body.toRequestBody("application/json".toMediaType()))
                .build()
            val call = httpClient.newCall(request)
            try {
                call.execute().use { response ->
                    validate(response)
                    val tagger = ThoughtTagger()
                    val source = response.body.source()
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val line = source.readUtf8Line() ?: break
                        val chunk = runCatching { AppJson.decodeFromString<StreamChunk>(line) }.getOrNull() ?: continue
                        chunk.error?.let { error(it) }
                        val rendered = tagger.render(chunk.message?.thinking, chunk.message?.content)
                        if (rendered.isNotEmpty()) emit(ChatEvent.Text(rendered))
                    }
                    val tail = tagger.finish()
                    if (tail.isNotEmpty()) emit(ChatEvent.Text(tail))
                }
            } catch (e: CancellationException) {
                call.cancel()
                throw e
            }
        }
    }.flowOn(Dispatchers.IO)

    private fun buildInitialMessages(messages: List<Message>): List<JsonObject> = messages.map { message ->
        buildJsonObject {
            put("role", message.role.name.lowercase())
            put("content", message.prompt)
            val images = attachments.base64Images(message.attachments)
            if (images.isNotEmpty()) putJsonArray("images") { images.forEach { add(it) } }
        }
    }

    private fun buildRequestBody(
        wireMessages: List<JsonObject>,
        tools: List<AgentTool>,
        disableThinking: Boolean,
    ): String = buildJsonObject {
        put("model", model)
        put("stream", true)
        putJsonArray("messages") { wireMessages.forEach { add(it) } }
        if (tools.isNotEmpty()) {
            putJsonArray("tools") { tools.forEach { add(it.ollamaSchema()) } }
        }
        if (disableThinking) {
            put("think", false)
        }
    }.toString()

    companion object {
        private const val MAX_TOOL_ROUNDS = 5
        private val discoveryClient = httpClient.newBuilder().callTimeout(5, TimeUnit.SECONDS).build()

        fun url(host: String) = host.trim().toHttpUrlOrNull()
            ?: error("\"$host\" is not a valid Ollama host. Use a form like http://192.168.1.10:11434.")

        suspend fun fetchModels(host: String): List<String> = withContext(Dispatchers.IO) {
            val request = Request.Builder().url(url(host).endpoint("api/tags")).build()
            discoveryClient.newCall(request).execute().use { response ->
                validate(response)
                AppJson.decodeFromString<TagsResponse>(response.body.string()).models.map { it.name }
            }
        }

        suspend fun fetchModelDetails(host: String): List<OllamaModelInfo> = withContext(Dispatchers.IO) {
            val base = url(host)
            val tags = discoveryClient.newCall(Request.Builder().url(base.endpoint("api/tags")).build()).execute().use { response ->
                validate(response)
                AppJson.decodeFromString<TagsResponse>(response.body.string()).models
            }
            coroutineScope {
                tags.map { tag ->
                    async {
                        val show = fetchShowInfo(base, tag.name)
                        OllamaModelInfo(
                            name = tag.name,
                            parameterSize = tag.details?.parameterSize?.trim()?.ifEmpty { null },
                            quantization = tag.details?.quantizationLevel?.trim()?.ifEmpty { null },
                            contextLength = show.second,
                            capabilities = show.first,
                        )
                    }
                }.awaitAll()
            }
        }

        private fun fetchShowInfo(base: HttpUrl, modelName: String): Pair<List<String>, Int?> = runCatching {
            val body = buildJsonObject { put("name", modelName) }.toString()
            val request = Request.Builder()
                .url(base.endpoint("api/show"))
                .post(body.toRequestBody("application/json".toMediaType()))
                .build()
            discoveryClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return emptyList<String>() to null
                val decoded = AppJson.decodeFromString<ShowResponse>(response.body.string())
                val context = decoded.modelInfo?.entries
                    ?.firstOrNull { it.key.endsWith(".context_length") }
                    ?.value?.let { (it as? JsonPrimitive)?.intOrNull }
                decoded.capabilities to context
            }
        }.getOrDefault(emptyList<String>() to null)

        private fun HttpUrl.endpoint(path: String) = newBuilder().addPathSegments(path).build()

        private fun validate(response: Response) {
            check(response.isSuccessful) { "The server responded with status ${response.code}." }
        }
    }

    @Serializable
    private data class StreamChunk(val message: MessageChunk? = null, val error: String? = null)

    @Serializable
    private data class MessageChunk(
        val content: String? = null,
        val thinking: String? = null,
        @SerialName("tool_calls") val toolCalls: List<ToolCallChunk>? = null,
    )

    @Serializable
    private data class ToolCallChunk(val function: FunctionChunk)

    @Serializable
    private data class FunctionChunk(val name: String, val arguments: JsonObject? = null)

    @Serializable
    private data class TagsResponse(val models: List<Tag>) {
        @Serializable
        data class Details(
            @SerialName("parameter_size") val parameterSize: String? = null,
            @SerialName("quantization_level") val quantizationLevel: String? = null,
        )

        @Serializable
        data class Tag(val name: String, val details: Details? = null)
    }

    @Serializable
    private data class ShowResponse(
        val capabilities: List<String> = emptyList(),
        @SerialName("model_info") val modelInfo: JsonObject? = null,
    )
}
