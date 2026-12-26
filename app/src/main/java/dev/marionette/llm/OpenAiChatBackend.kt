package dev.marionette.llm

import dev.marionette.core.CallObserver
import dev.marionette.core.AppJson
import dev.marionette.core.Http
import dev.marionette.core.arr
import dev.marionette.core.Logger
import dev.marionette.core.await
import dev.marionette.core.int
import dev.marionette.core.obj
import dev.marionette.core.parseObject
import dev.marionette.core.readCancellable
import dev.marionette.core.string
import dev.marionette.core.text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArrayBuilder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

data class Reasoning(val level: Thinking, val nested: Boolean)

class OpenAiChatBackend(
    private val baseUrl: String,
    private val apiKey: String,
    private val model: String,
    private val sessionUser: String? = null,
    private val reasoning: Reasoning? = null,
    private val modelHeader: String? = null,
    private val emptyParameters: Boolean = false,
    private val emptyText: String? = null,
    private val client: OkHttpClient = Http.agent,
) : LlmBackend {

    override suspend fun complete(
        system: String,
        messages: List<ChatMessage>,
        tools: List<ToolSpec>,
        noTools: Boolean,
        onAccepted: () -> Unit,
        onUpload: (written: Long, total: Long) -> Unit,
        onRun: (String) -> Unit,
        onText: (String) -> Unit,
    ): LlmReply = withContext(Dispatchers.IO) {
        val body = requestBody(system, messages, tools, noTools)
        val request = authorized(Request.Builder().url("${baseUrl.trimEnd('/')}/chat/completions"))
            .tag(CallObserver::class.java, coroutineContext[CallObserver])
            .header("Accept", "text/event-stream")
            .post(ProgressBody(AppJson.encodeToString(JsonObject.serializer(), body).toByteArray().also { Logger.i("Agent request ${it.size} bytes") }, Http.JSON, onUpload))
            .build()
        client.newCall(request).readCancellable { response ->
            if (!response.isSuccessful) throw response.toLlmException()
            onAccepted()
            val accumulator = Accumulator(emptyText)
            val contentType = response.header("Content-Type").orEmpty()
            if (contentType.contains("event-stream")) {
                var finished = false
                var run: String? = null
                response.body.source().forEachSseEvent { event ->
                    if (event.data == "[DONE]") {
                        finished = true
                        return@forEachSseEvent
                    }
                    val chunk = parseObject(event.data)
                    chunk["error"].obj()?.let { throw LlmException(null, it.string("message") ?: event.data) }
                    if (run == null) run = chunk.string("id")?.also(onRun)
                    accumulator.chunk(chunk, onText)
                }
                if (!finished && !accumulator.finished) throw StreamCut()
            } else {
                val raw = response.body.string()
                val json = parseObject(raw)
                if (json.isEmpty()) throw LlmException(response.code, "Unexpected response (${contentType.ifBlank { "no content type" }}): ${raw.trim().take(UNEXPECTED_CHARS)}")
                accumulator.full(json, onText)
            }
            accumulator.reply()
        }
    }

    override suspend fun listModels(): List<String> = withContext(Dispatchers.IO) {
        val request = authorized(Request.Builder().url("${baseUrl.trimEnd('/')}/models")).get().build()
        client.newCall(request).await().use { response ->
            if (!response.isSuccessful) throw response.toLlmException()
            parseObject(response.body.string())["data"].arr().orEmpty()
                .mapNotNull { it.obj()?.string("id") }
                .map { it.removePrefix("models/") }
                .sorted()
        }
    }

    private fun authorized(builder: Request.Builder): Request.Builder {
        if (apiKey.isNotBlank()) builder.header("Authorization", "Bearer $apiKey")
        modelHeader?.let { builder.header(MODEL_HEADER, it) }
        return builder
    }

    fun requestBody(system: String, messages: List<ChatMessage>, tools: List<ToolSpec>, noTools: Boolean = false): JsonObject = buildJsonObject {
        put("model", model)
        put("stream", true)
        putJsonObject("stream_options") { put("include_usage", true) }
        sessionUser?.let { put("user", it) }
        reasoning?.let {
            if (it.nested) putJsonObject("reasoning") { put("effort", it.level.effort) } else put("reasoning_effort", it.level.effort)
        }
        putJsonArray("messages") {
            if (system.isNotBlank()) {
                addJsonObject {
                    put("role", "system")
                    put("content", system)
                }
            }
            messages.forEachIndexed { index, message ->
                when (message) {
                    is ChatMessage.User -> addJsonObject {
                        put("role", "user")
                        if (message.imagesJpeg.isEmpty()) {
                            put("content", message.text)
                        } else {
                            putJsonArray("content") {
                                addJsonObject {
                                    put("type", "text")
                                    put("text", message.text)
                                }
                                message.imagesJpeg.forEach { jpeg ->
                                    addJsonObject {
                                        put("type", "image_url")
                                        putJsonObject("image_url") { put("url", "data:image/jpeg;base64,$jpeg") }
                                    }
                                }
                            }
                        }
                    }
                    is ChatMessage.Assistant -> addJsonObject {
                        put("role", "assistant")
                        put("content", message.text)
                        if (message.toolCalls.isNotEmpty()) {
                            putJsonArray("tool_calls") {
                                message.toolCalls.forEach { call ->
                                    addJsonObject {
                                        put("id", call.id)
                                        put("type", "function")
                                        putJsonObject("function") {
                                            put("name", call.name)
                                            put("arguments", call.arguments)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    is ChatMessage.ToolResult -> {
                        addJsonObject {
                            put("role", "tool")
                            put("tool_call_id", message.callId)
                            put("content", message.content)
                        }
                        if (messages.getOrNull(index + 1) !is ChatMessage.ToolResult) addToolImages(messages, index)
                    }
                }
            }
        }
        if (tools.isNotEmpty()) {
            putJsonArray("tools") {
                tools.forEach { tool ->
                    addJsonObject {
                        put("type", "function")
                        putJsonObject("function") {
                            put("name", tool.name)
                            put("description", tool.description)
                            if (emptyParameters || tool.parameters["properties"]?.let { it as? kotlinx.serialization.json.JsonObject }?.isNotEmpty() == true) put("parameters", tool.parameters)
                        }
                    }
                }
            }
            put("tool_choice", if (noTools) "none" else "auto")
        }
    }

    private fun JsonArrayBuilder.addToolImages(messages: List<ChatMessage>, last: Int) {
        val results = messages.subList(0, last + 1).takeLastWhile { it is ChatMessage.ToolResult }.filterIsInstance<ChatMessage.ToolResult>()
        val keep = messages.filterIsInstance<ChatMessage.ToolResult>().filter { it.imageJpeg != null }.takeLast(MAX_IMAGES).map { it.callId }.toSet()
        val images = results.filter { it.imageJpeg != null && it.callId in keep }
        if (images.isEmpty()) return
        addJsonObject {
            put("role", "user")
            putJsonArray("content") {
                images.forEach { result ->
                    addJsonObject {
                        put("type", "text")
                        put("text", "Image from ${result.name} (${result.callId}):")
                    }
                    addJsonObject {
                        put("type", "image_url")
                        putJsonObject("image_url") { put("url", "data:image/jpeg;base64,${result.imageJpeg}") }
                    }
                }
            }
        }
    }

    private class PartialCall(var id: String = "", var name: String = "", val arguments: StringBuilder = StringBuilder())

    private class Accumulator(private val emptyText: String?) {
        private val text = StringBuilder()
        private var runId: String? = null
        private val calls = sortedMapOf<Int, PartialCall>()
        private var usage: Usage? = null
        private var stopReason: String? = null
        val finished get() = stopReason != null

        fun chunk(chunk: JsonObject, onText: (String) -> Unit) {
            readUsage(chunk)
            chunk.string("id")?.let { runId = it }
            val choice = chunk["choices"].arr()?.firstOrNull().obj() ?: return
            choice.string("finish_reason")?.let { stopReason = it }
            val delta = choice["delta"].obj() ?: return
            delta["content"].text()?.takeIf { it.isNotEmpty() && it.trim() != emptyText }?.let {
                text.append(it)
                onText(it)
            }
            delta["tool_calls"].arr()?.forEachIndexed { position, element ->
                val call = element.obj() ?: return@forEachIndexed
                val index = call.int("index") ?: position
                val partial = calls.getOrPut(index) { PartialCall() }
                call.string("id")?.takeIf { it.isNotEmpty() }?.let { partial.id = it }
                call["function"].obj()?.let { function ->
                    function.string("name")?.takeIf { it.isNotEmpty() }?.let { partial.name = it }
                    function.string("arguments")?.let { partial.arguments.append(it) }
                }
            }
        }

        fun full(body: JsonObject, onText: (String) -> Unit) {
            readUsage(body)
            body.string("id")?.let { runId = it }
            val choice = body["choices"].arr()?.firstOrNull().obj() ?: return
            choice.string("finish_reason")?.let { stopReason = it }
            val message = choice["message"].obj() ?: return
            message.string("content")?.takeIf { it.isNotEmpty() && it.trim() != emptyText }?.let {
                text.append(it)
                onText(it)
            }
            message["tool_calls"].arr()?.forEachIndexed { index, element ->
                val call = element.obj() ?: return@forEachIndexed
                val function = call["function"].obj() ?: return@forEachIndexed
                calls[index] = PartialCall(
                    call.string("id").orEmpty(),
                    function.string("name").orEmpty(),
                    StringBuilder(function.string("arguments").orEmpty()),
                )
            }
        }

        private fun readUsage(json: JsonObject) {
            val u = json["usage"].obj() ?: return
            usage = Usage(u.int("prompt_tokens") ?: 0, u.int("completion_tokens") ?: 0)
        }

        fun reply(): LlmReply = LlmReply(
            text.toString(),
            calls.values.filter { it.name.isNotEmpty() }.mapIndexed { i, c ->
                ToolCall(c.id.ifEmpty { "call_$i" }, c.name, c.arguments.toString().ifBlank { "{}" })
            },
            usage,
            stopReason = stopReason,
            runId = runId,
        )
    }

    companion object {
        const val MODEL_HEADER = "x-openclaw-model"
        private const val MAX_IMAGES = 2
        private const val UNEXPECTED_CHARS = 120
    }
}

