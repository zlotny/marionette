package dev.marionette.llm

import kotlinx.serialization.json.JsonObject
import java.io.IOException

data class ToolCall(val id: String, val name: String, val arguments: String)

sealed interface ChatMessage {
    data class User(val text: String, val imagesJpeg: List<String> = emptyList()) : ChatMessage
    data class Assistant(val text: String, val toolCalls: List<ToolCall> = emptyList(), val native: List<JsonObject> = emptyList()) : ChatMessage
    data class ToolResult(val callId: String, val name: String, val content: String, val imageJpeg: String? = null) : ChatMessage
}

data class ToolSpec(val name: String, val description: String, val parameters: JsonObject)

data class Usage(val inputTokens: Int, val outputTokens: Int)

data class LlmReply(val text: String, val toolCalls: List<ToolCall>, val usage: Usage?, val native: List<JsonObject> = emptyList(), val stopReason: String? = null, val runId: String? = null)

class LlmException(val status: Int?, message: String, val retryAfterSeconds: Long? = null, val code: String? = null) : Exception(message) {
    val reason: String get() = listOfNotNull(code, message).joinToString(" ").lowercase()
}

class StreamCut : IOException("The reply stream ended before it finished")

interface LlmBackend {
    suspend fun complete(
        system: String,
        messages: List<ChatMessage>,
        tools: List<ToolSpec>,
        noTools: Boolean = false,
        onAccepted: () -> Unit = {},
        onUpload: (written: Long, total: Long) -> Unit = { _, _ -> },
        onRun: (String) -> Unit = {},
        onText: (String) -> Unit = {},
    ): LlmReply

    suspend fun listModels(): List<String>
}
