package dev.marionette.llm

import com.google.crypto.tink.subtle.Ed25519Sign
import dev.marionette.core.AppJson
import dev.marionette.core.Http
import dev.marionette.core.arr
import dev.marionette.core.boolean
import dev.marionette.core.obj
import dev.marionette.core.parseObject
import dev.marionette.core.string
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.IOException
import java.security.MessageDigest
import java.util.Base64

class DeviceIdentity(private val publicKey: ByteArray, private val privateKey: ByteArray) {
    val id: String = MessageDigest.getInstance("SHA-256").digest(publicKey).joinToString("") { "%02x".format(it) }
    val publicKeyText: String = encode(publicKey)

    fun sign(payload: String): String = encode(Ed25519Sign(privateKey).sign(payload.toByteArray()))

    fun serialize(): String = "${encode(privateKey)}.${encode(publicKey)}"

    companion object {
        fun create(): DeviceIdentity = Ed25519Sign.KeyPair.newKeyPair().let { DeviceIdentity(it.publicKey, it.privateKey) }

        fun parse(text: String): DeviceIdentity? = runCatching {
            val (private, public) = text.split('.').also { require(it.size == 2) }
            DeviceIdentity(decode(public), decode(private))
        }.getOrNull()

        private fun encode(bytes: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        private fun decode(text: String) = Base64.getUrlDecoder().decode(text)
    }
}

sealed interface LinkResult {
    data class Paired(val token: String) : LinkResult
    data class PairingRequired(val requestId: String) : LinkResult
    data class Failed(val message: String) : LinkResult
    data object TokenOutdated : LinkResult
}

sealed interface LinkEvent {
    data class Progress(val text: String) : LinkEvent
    data class Tool(val id: String, val name: String, val summary: String, val done: Boolean, val failed: Boolean, val millis: Long? = null) : LinkEvent
    data class ToolData(val id: String, val args: JsonObject?, val result: String?, val exitCode: Int? = null) : LinkEvent
}

data class BackgroundReply(val sessionKey: String, val runId: String, val text: String, val at: Long) {
    val user: String get() = sessionKey.substringAfter(OpenClawLink.USER_KEY_PREFIX, "")
}

class LinkException(val result: LinkResult) : IOException(result.toString())

@Serializable
data class GatewayModel(val ref: String, val name: String, val thinking: List<Thinking>, val defaultThinking: String = "")

@Serializable
data class AgentDefault(val model: String, val thinking: String = "")

sealed interface RunOutcome {
    data object Running : RunOutcome
    data class Finished(val reply: LlmReply) : RunOutcome
    data object Stopped : RunOutcome
    data object Missing : RunOutcome
}

data class SentRequest(val run: String?, val tail: String, val at: Long, val pastRuns: Set<String> = emptySet())

object OpenClawLink {
    const val READ = "operator.read"
    const val USER_KEY_PREFIX = "openai-user:"
    private const val HTTP_RUN_PREFIX = "chatcmpl_"
    private const val HISTORY_LIMIT = 30
    private const val YIELD_TOOL = "sessions_yield"
    private const val OUTCOME_LIMIT = 100
    private const val SETTLE_POLL_MILLIS = 2_000L
    private const val CLOCK_SKEW_MILLIS = 5 * 60_000L
    private const val DELEGATED = "delegated to client"
    private val ENDED = setOf("stop", "length", "end_turn")
    private val SPACES = Regex("\\s+")
    private const val TOOL_EVENT = "session.tool"
    private const val SUBSCRIBE_RETRIES = 5
    private const val SUBSCRIBE_RETRY_MILLIS = 200L
    const val WRITE = "operator.write"
    val PAIR_SCOPES = listOf(READ, WRITE)
    private const val CLIENT_ID = "cli"
    private const val CLIENT_MODE = "cli"
    private const val ROLE = "operator"
    private const val PLATFORM = "android"
    private const val PROTOCOL = 4
    private const val HANDSHAKE_MILLIS = 10_000L
    private const val TICK_MILLIS = 30_000L
    private const val MISSED_TICKS = 3
    private val OUTDATED_TOKEN_CODES = setOf("AUTH_SCOPE_MISMATCH", "AUTH_DEVICE_TOKEN_MISMATCH")

    fun socketUrl(baseUrl: String): String = OpenClawGateway.root(baseUrl).let {
        when {
            it.startsWith("https://") -> "wss://" + it.removePrefix("https://")
            it.startsWith("http://") -> "ws://" + it.removePrefix("http://")
            else -> it
        }
    }

    fun sessionKey(user: String): String = "$USER_KEY_PREFIX$user"

    fun signaturePayload(deviceId: String, signedAt: Long, token: String, nonce: String, scopes: List<String> = listOf(READ)): String =
        listOf("v3", deviceId, CLIENT_ID, CLIENT_MODE, ROLE, scopes.joinToString(","), signedAt.toString(), token, nonce, PLATFORM, "").joinToString("|")

    fun connectParams(identity: DeviceIdentity, nonce: String, signedAt: Long, secret: String, token: String, scopes: List<String> = listOf(READ)): JsonObject = buildJsonObject {
        put("minProtocol", PROTOCOL)
        put("maxProtocol", PROTOCOL)
        putJsonObject("client") {
            put("id", CLIENT_ID)
            put("version", "0.1")
            put("platform", PLATFORM)
            put("mode", CLIENT_MODE)
            put("displayName", "Marionette")
        }
        put("role", ROLE)
        putJsonArray("scopes") { scopes.forEach { add(JsonPrimitive(it)) } }
        putJsonArray("caps") {}
        putJsonObject("auth") { if (token.isNotBlank()) put("token", token) else put("password", secret) }
        putJsonObject("device") {
            put("id", identity.id)
            put("publicKey", identity.publicKeyText)
            put("signature", identity.sign(signaturePayload(identity.id, signedAt, token, nonce, scopes)))
            put("signedAt", signedAt)
            put("nonce", nonce)
        }
    }

    fun connectResult(frame: JsonObject, token: String): LinkResult {
        if (frame.boolean("ok") == true) {
            val issued = frame["payload"].obj()?.get("auth").obj()?.string("deviceToken")
            return LinkResult.Paired(issued ?: token)
        }
        val error = frame["error"].obj()
        val details = error?.get("details").obj()
        if (error?.string("code") == "NOT_PAIRED" || details?.string("code") == "PAIRING_REQUIRED") {
            details?.string("requestId")?.let { return LinkResult.PairingRequired(it) }
        }
        if (details?.string("code") in OUTDATED_TOKEN_CODES) return LinkResult.TokenOutdated
        return LinkResult.Failed(error?.string("message") ?: "connect failed")
    }

    fun tickMillis(hello: JsonObject): Long? = hello["payload"].obj()?.get("policy").obj()?.long("tickIntervalMs")?.takeIf { it > 0 }

    fun event(frame: JsonObject, key: String? = null): LinkEvent? {
        if (frame.string("type") != "event") return null
        val name = frame.string("event")
        if (name != "agent" && name != TOOL_EVENT) return null
        val payload = frame["payload"].obj() ?: return null
        val from = payload.string("sessionKey")
        if (key != null && from != null && !from.endsWith(key)) return null
        val data = payload["data"].obj() ?: return null
        if (name == TOOL_EVENT) return if (key != null && from == null) null else toolData(data)
        if (payload.string("stream") != "item") return null
        val phase = data.string("phase")
        return when (data.string("kind")) {
            "preamble" -> data.string("progressText")?.trim()?.takeIf { it.isNotEmpty() && phase == "end" }?.let { LinkEvent.Progress(it) }
            "tool" -> {
                val id = data.string("toolCallId") ?: return null
                val name = data.string("name") ?: return null
                val summary = data.string("meta")?.removePrefix("for ")?.trim('"', ' ') ?: data.string("title").orEmpty()
                val status = data.string("status")
                val millis = data.long("endedAt")?.let { end -> data.long("startedAt")?.let { end - it } }
                LinkEvent.Tool(id, name, summary, done = phase == "end", failed = status == "failed" || status == "error", millis = millis)
            }
            else -> null
        }
    }

    private fun toolData(data: JsonObject): LinkEvent.ToolData? {
        val id = data.string("toolCallId") ?: return null
        val args = data["args"].obj()?.takeIf { it.isNotEmpty() }
        val output = data["result"].obj()?.takeIf { data.string("phase") == "result" }
        val result = output?.let { messageText(it).ifEmpty { it["details"].obj()?.toString() } }
        val exitCode = output?.takeIf { data.boolean("isError") != true }?.let(::exitCode)
        return if (args == null && result == null) null else LinkEvent.ToolData(id, args, result, exitCode)
    }

    private fun exitCode(output: JsonObject): Int? {
        val details = output["details"].obj()?.takeIf { it.string("status") == "completed" } ?: return null
        return details.long("exitCode")?.toInt()?.takeIf { it != 0 }
    }

    fun backgroundReply(frame: JsonObject): BackgroundReply? {
        if (frame.string("type") != "event" || frame.string("event") != "agent") return null
        val payload = frame["payload"].obj() ?: return null
        if (payload.string("stream") != "lifecycle") return null
        val data = payload["data"].obj() ?: return null
        if (data.string("phase") != "end" || data.boolean("aborted") == true) return null
        val runId = payload.string("runId")?.takeUnless { it.startsWith(HTTP_RUN_PREFIX) } ?: return null
        val key = payload.string("sessionKey") ?: return null
        val reply = data["terminalReply"].obj()?.takeIf { it.string("disposition") == "visible" } ?: return null
        val text = reply.string("text")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val at = data.long("endedAt") ?: payload.long("ts") ?: System.currentTimeMillis()
        return BackgroundReply(key, runId, text, at)
    }

    fun historyReplies(frame: JsonObject, key: String): List<BackgroundReply> {
        val messages = frame["payload"].obj()?.get("messages").arr() ?: return emptyList()
        val byRun = LinkedHashMap<String, BackgroundReply>()
        for (element in messages) {
            val message = element.obj() ?: continue
            if (message.string("role") != "assistant") continue
            val runId = message["__openclaw"].obj()?.string("runId")?.takeUnless { it.startsWith(HTTP_RUN_PREFIX) } ?: continue
            val text = messageText(message).takeIf { it.isNotEmpty() } ?: continue
            byRun[runId] = BackgroundReply(key, runId, text, message.long("timestamp") ?: 0L)
        }
        return byRun.values.toList()
    }

    private fun messageText(message: JsonObject): String = when (val content = message["content"]) {
        is JsonPrimitive -> content.content
        else -> content.arr()?.mapNotNull { block -> block.obj()?.takeIf { it.string("type") == "text" }?.string("text") }?.joinToString("\n").orEmpty()
    }.trim()

    private fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull

    suspend fun inbox(
        baseUrl: String,
        identity: DeviceIdentity,
        token: String,
        agentId: String?,
        users: Flow<Set<String>>,
        onReady: (LinkResult.Paired) -> Unit,
        onReply: suspend (BackgroundReply) -> Unit,
        client: OkHttpClient = Http.quiet,
    ) {
        Connection.open(socketUrl(baseUrl), client).use { connection ->
            val result = connection.handshake(identity, "", token)
            if (result !is LinkResult.Paired) throw LinkException(result)
            onReady(result)
            val subscribing = HashMap<String, String>()
            val reading = HashMap<String, String>()
            val subscribed = HashSet<String>()
            coroutineScope {
                launch {
                    users.collect { wanted ->
                        for (user in wanted) {
                            if (!synchronized(subscribed) { subscribed.add(user) }) continue
                            val id = connection.send("sessions.messages.subscribe", buildJsonObject {
                                put("key", sessionKey(user))
                                agentId?.let { put("agentId", it) }
                            })
                            synchronized(subscribing) { subscribing[id] = user }
                        }
                    }
                }
                while (true) {
                    val frame = withTimeoutOrNull(connection.silenceMillis) { connection.next() } ?: throw IOException("no events for ${connection.silenceMillis} ms")
                    if (frame.string("type") == "res") {
                        val id = frame.string("id") ?: continue
                        synchronized(subscribing) { subscribing.remove(id) }?.let { user ->
                            val key = frame["payload"].obj()?.string("key")
                            if (frame.boolean("ok") != true || key == null) {
                                synchronized(subscribed) { subscribed.remove(user) }
                                throw LinkException(LinkResult.Failed(error(frame) ?: "subscribe failed"))
                            }
                            reading[connection.send("chat.history", buildJsonObject {
                                put("sessionKey", key)
                                put("limit", HISTORY_LIMIT)
                            })] = key
                        }
                        reading.remove(id)?.let { key -> historyReplies(frame, key).forEach { onReply(it) } }
                        continue
                    }
                    backgroundReply(frame)?.let { onReply(it) }
                }
            }
        }
    }

    suspend fun pair(baseUrl: String, secret: String, identity: DeviceIdentity, token: String, client: OkHttpClient = Http.client): LinkResult =
        runCatching { Connection.open(socketUrl(baseUrl), client).use { it.handshake(identity, secret, token, PAIR_SCOPES) } }
            .getOrElse { LinkResult.Failed(it.message ?: it.javaClass.simpleName) }

    fun models(frame: JsonObject): List<GatewayModel> = frame["payload"].obj()?.get("models").arr().orEmpty().mapNotNull { element ->
        val model = element.obj() ?: return@mapNotNull null
        if (model.boolean("available") == false) return@mapNotNull null
        val id = model.string("id") ?: return@mapNotNull null
        val provider = model.string("provider") ?: return@mapNotNull null
        val levels = model["thinkingLevels"].arr()?.mapNotNull { Thinking.of(it.obj()?.string("id")) }
        val thinking = if (model.boolean("reasoning") == false) listOf(Thinking.OFF) else levels ?: Thinking.entries
        GatewayModel("$provider/$id", model.string("name") ?: id, thinking, model.string("thinkingDefault").orEmpty())
    }

    fun agentDefault(frame: JsonObject, agentId: String?): AgentDefault? {
        val payload = frame["payload"].obj() ?: return null
        val id = agentId ?: payload.string("defaultId")
        val agent = payload["agents"].arr().orEmpty().mapNotNull { it.obj() }.firstOrNull { it.string("id") == id } ?: return null
        val model = agent["model"].obj()?.string("primary") ?: return null
        return AgentDefault(model, agent.string("thinkingDefault").orEmpty())
    }

    suspend fun yieldNotice(
        baseUrl: String,
        identity: DeviceIdentity,
        token: String,
        user: String,
        agentId: String?,
        runId: String,
        client: OkHttpClient = Http.client,
    ): String? {
        val key = agentId?.let { "agent:$it:${sessionKey(user)}" } ?: sessionKey(user)
        val frame = call(baseUrl, identity, token, "chat.history", buildJsonObject {
            put("sessionKey", key)
            put("limit", HISTORY_LIMIT)
        }, listOf(READ), client)
        error(frame)?.let { throw IOException(it) }
        return yieldNotice(frame, runId)
    }

    fun yieldNotice(frame: JsonObject, runId: String): String? =
        frame["payload"].obj()?.get("messages").arr().orEmpty()
            .mapNotNull { it.obj() }
            .filter { it.string("role") == "assistant" && it["__openclaw"].obj()?.string("runId") == runId }
            .flatMap { it["content"].arr().orEmpty() }
            .mapNotNull { it.obj() }
            .filter { it.string("type") == "toolCall" && it.string("name") == YIELD_TOOL }
            .mapNotNull { call ->
                val arguments = call["arguments"].obj() ?: call.string("arguments")?.let { runCatching { parseObject(it) }.getOrNull() }
                arguments?.string("acknowledgment")?.trim()?.takeIf { it.isNotEmpty() }
            }
            .lastOrNull()

    suspend fun settle(
        baseUrl: String,
        identity: DeviceIdentity,
        token: String,
        user: String,
        agentId: String?,
        request: SentRequest,
        onRunning: () -> Unit,
        client: OkHttpClient = Http.client,
    ): RunOutcome = try {
        val key = agentId?.let { "agent:$it:${sessionKey(user)}" } ?: sessionKey(user)
        Connection.open(socketUrl(baseUrl), client).use { connection ->
            val result = connection.handshake(identity, "", token)
            if (result !is LinkResult.Paired) throw LinkException(result)
            suspend fun history(limit: Int): JsonObject {
                val frame = withTimeout(HANDSHAKE_MILLIS) {
                    connection.request("chat.history", buildJsonObject {
                        put("sessionKey", key)
                        put("limit", limit)
                    })
                }
                error(frame)?.let { throw IOException(it) }
                return frame
            }
            var outcome: RunOutcome = RunOutcome.Running
            while (outcome == RunOutcome.Running) {
                if (!activeRun(history(1))) outcome = runOutcome(history(OUTCOME_LIMIT), request)
                if (outcome == RunOutcome.Running) {
                    onRunning()
                    delay(SETTLE_POLL_MILLIS)
                }
            }
            outcome
        }
    } catch (e: TimeoutCancellationException) {
        throw IOException("The gateway did not answer", e)
    }

    private fun activeRun(frame: JsonObject): Boolean = frame["payload"].obj()?.get("sessionInfo").obj()?.boolean("hasActiveRun") == true

    fun runOutcome(frame: JsonObject, request: SentRequest): RunOutcome {
        if (activeRun(frame)) return RunOutcome.Running
        val messages = frame["payload"].obj()?.get("messages").arr().orEmpty().mapNotNull { it.obj() }
        val asked = messages.indexOfLast { message ->
            message.string("role") == "user" && (message.long("timestamp") ?: Long.MAX_VALUE) > request.at - CLOCK_SKEW_MILLIS &&
                collapse(messageText(message)).contains(request.tail)
        }
        val answering = if (asked < 0) null else messages.drop(asked + 1).firstNotNullOfOrNull { runOf(it) }
        val run = request.run ?: answering?.takeUnless { it in request.pastRuns }
        val own = if (run == null) emptyList() else messages.filter { runOf(it) == run }
        if (own.isEmpty()) return if (asked >= 0 && answering == null) RunOutcome.Stopped else RunOutcome.Missing
        val last = own.lastOrNull { it.string("role") == "assistant" } ?: return RunOutcome.Stopped
        val text = messageText(last)
        val calls = last["content"].arr().orEmpty().mapNotNull { it.obj() }.filter { it.string("type") == "toolCall" }.mapNotNull { call ->
            val id = call.string("id") ?: return@mapNotNull null
            val name = call.string("name") ?: return@mapNotNull null
            ToolCall(id, name, call["arguments"].obj()?.toString() ?: call.string("arguments").orEmpty().ifBlank { "{}" })
        }
        if (calls.isEmpty()) return if (last.string("stopReason") in ENDED && text.isNotEmpty()) RunOutcome.Finished(LlmReply(text, emptyList(), null, stopReason = "stop", runId = run)) else RunOutcome.Stopped
        val delegated = own.filter { it.string("role") == "toolResult" && messageText(it).contains(DELEGATED) }.mapNotNull { it.string("toolCallId") }.toSet()
        val phone = calls.filter { it.id in delegated }
        if (phone.isNotEmpty()) return RunOutcome.Finished(LlmReply(text, phone, null, stopReason = "tool_calls", runId = run))
        val closed = frame["payload"].obj()?.get("sessionInfo").obj()?.let { it.string("lastRunId") == run && it.boolean("abortedLastRun") != true } == true
        return if (closed && calls.any { it.name == YIELD_TOOL }) RunOutcome.Finished(LlmReply(text, emptyList(), null, stopReason = "stop", runId = run)) else RunOutcome.Stopped
    }

    private fun runOf(message: JsonObject): String? = message["__openclaw"].obj()?.string("runId")

    fun collapse(text: String): String = text.replace(SPACES, " ").trim()

    fun error(frame: JsonObject): String? = frame["error"].obj()?.let { it.string("message") ?: it.toString() }

    fun thinkingPatch(user: String, agentId: String?, thinking: Thinking?): JsonObject = buildJsonObject {
        put("key", sessionKey(user))
        agentId?.let { put("agentId", it) }
        put("thinkingLevel", thinking?.let { JsonPrimitive(it.id) } ?: JsonNull)
    }

    suspend fun listModels(baseUrl: String, identity: DeviceIdentity, token: String, client: OkHttpClient = Http.client): List<GatewayModel> {
        val frame = call(baseUrl, identity, token, "models.list", buildJsonObject {}, listOf(READ), client)
        error(frame)?.let { throw IOException(it) }
        return models(frame)
    }

    suspend fun agentDefault(baseUrl: String, identity: DeviceIdentity, token: String, agentId: String?, client: OkHttpClient = Http.client): AgentDefault? {
        val frame = call(baseUrl, identity, token, "agents.list", buildJsonObject {}, listOf(READ), client)
        error(frame)?.let { throw IOException(it) }
        return agentDefault(frame, agentId)
    }

    suspend fun setThinking(
        baseUrl: String,
        identity: DeviceIdentity,
        token: String,
        user: String,
        agentId: String?,
        thinking: Thinking?,
        client: OkHttpClient = Http.client,
    ): LinkResult = runCatching {
        val frame = call(baseUrl, identity, token, "sessions.patch", thinkingPatch(user, agentId, thinking), PAIR_SCOPES, client)
        error(frame)?.let { LinkResult.Failed(it) } ?: LinkResult.Paired(token)
    }.getOrElse { (it as? LinkException)?.result ?: LinkResult.Failed(it.message ?: it.javaClass.simpleName) }

    private suspend fun call(
        baseUrl: String,
        identity: DeviceIdentity,
        token: String,
        method: String,
        params: JsonObject,
        scopes: List<String>,
        client: OkHttpClient,
    ): JsonObject = Connection.open(socketUrl(baseUrl), client).use { connection ->
        val result = connection.handshake(identity, "", token, scopes)
        if (result !is LinkResult.Paired) throw LinkException(result)
        withTimeout(HANDSHAKE_MILLIS) { connection.request(method, params) }
    }

    suspend fun watch(
        baseUrl: String,
        identity: DeviceIdentity,
        token: String,
        user: String,
        agentId: String?,
        onReady: (LinkResult.Paired) -> Unit,
        onEvent: (LinkEvent) -> Unit,
        client: OkHttpClient = Http.client,
    ) {
        Connection.open(socketUrl(baseUrl), client).use { connection ->
            val result = connection.handshake(identity, "", token)
            if (result !is LinkResult.Paired) throw LinkException(result)
            val target = buildJsonObject {
                put("key", sessionKey(user))
                agentId?.let { put("agentId", it) }
            }
            var subscribed = connection.request("sessions.messages.subscribe", target)
            for (attempt in 1..SUBSCRIBE_RETRIES) {
                if (subscribed["error"].obj()?.string("code") != "UNAVAILABLE") break
                delay(SUBSCRIBE_RETRY_MILLIS * attempt)
                subscribed = connection.request("sessions.messages.subscribe", target)
            }
            if (subscribed.boolean("ok") != true) throw LinkException(LinkResult.Failed(subscribed["error"].obj()?.string("message") ?: "subscribe failed"))
            onReady(result)
            connection.send("sessions.subscribe", buildJsonObject {})
            val key = sessionKey(user)
            while (true) event(connection.next(), key)?.let(onEvent)
        }
    }

    private class Connection(private val frames: Channel<JsonObject>) : AutoCloseable {
        lateinit var socket: WebSocket
        private var ids = 0
        var silenceMillis = TICK_MILLIS * MISSED_TICKS
            private set

        suspend fun next(): JsonObject = frames.receive()

        suspend fun handshake(identity: DeviceIdentity, secret: String, token: String, scopes: List<String> = listOf(READ)): LinkResult = withTimeout(HANDSHAKE_MILLIS) {
            var challenge: JsonObject
            do challenge = next() while (challenge.string("event") != "connect.challenge")
            val payload = challenge["payload"].obj()
            val nonce = payload?.string("nonce").orEmpty()
            val signedAt = payload?.get("ts")?.toString()?.trim('"')?.toLongOrNull() ?: System.currentTimeMillis()
            val hello = request("connect", connectParams(identity, nonce, signedAt, secret, token, scopes))
            tickMillis(hello)?.let { silenceMillis = it * MISSED_TICKS }
            connectResult(hello, token)
        }

        @Synchronized
        fun send(method: String, params: JsonObject): String {
            val id = (++ids).toString()
            val frame = buildJsonObject {
                put("type", "req")
                put("id", id)
                put("method", method)
                put("params", params)
            }
            socket.send(AppJson.encodeToString(JsonObject.serializer(), frame))
            return id
        }

        suspend fun request(method: String, params: JsonObject): JsonObject {
            val id = send(method, params)
            while (true) {
                val next = next()
                if (next.string("type") == "res" && next.string("id") == id) return next
            }
        }

        override fun close() {
            socket.close(1000, null)
            frames.close()
        }

        companion object {
            suspend fun open(url: String, client: OkHttpClient): Connection {
                val frames = Channel<JsonObject>(Channel.UNLIMITED)
                val opened = CompletableDeferred<Unit>()
                val connection = Connection(frames)
                connection.socket = client.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        opened.complete(Unit)
                    }

                    override fun onMessage(webSocket: WebSocket, text: String) {
                        frames.trySend(parseObject(text))
                    }

                    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                        frames.close(IOException("closed $code $reason"))
                    }

                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                        val error = IOException(response?.let { "HTTP ${it.code}" } ?: t.message, t)
                        opened.completeExceptionally(error)
                        frames.close(error)
                    }
                })
                try {
                    withTimeout(HANDSHAKE_MILLIS) { opened.await() }
                } catch (e: Exception) {
                    connection.socket.cancel()
                    throw e
                }
                return connection
            }
        }
    }
}
