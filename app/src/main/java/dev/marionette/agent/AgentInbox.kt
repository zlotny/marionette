package dev.marionette.agent

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import dev.marionette.core.AppJson
import dev.marionette.core.Logger
import dev.marionette.llm.BackgroundReply
import dev.marionette.llm.DeviceIdentity
import dev.marionette.llm.LinkException
import dev.marionette.llm.LinkResult
import dev.marionette.llm.OpenClawGateway
import dev.marionette.llm.OpenClawLink
import dev.marionette.labs.Labs
import dev.marionette.settings.AppSettings
import dev.marionette.settings.SettingsStore
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import org.json.JSONObject

enum class UpdateChannel { NOTIFICATION, VOICE, CHAT }

data class AgentUpdate(val chatId: String, val text: String, val runId: String, val receivedAt: Long)

class AgentInbox(
    private val context: Context,
    private val scope: CoroutineScope,
    private val settings: SettingsStore,
    private val conversation: Conversation,
    private val notices: ChatNotices,
    private val file: File,
) {
    private data class Link(val baseUrl: String, val key: String, val token: String, val agentId: String?)

    @Serializable
    private data class Ledger(val since: Long = 0L, val handled: List<String> = emptyList())

    private val _pending = MutableStateFlow<List<AgentUpdate>>(emptyList())
    val pending: StateFlow<List<AgentUpdate>> = _pending.asStateFlow()

    @Volatile var speaker: Boolean = false

    private val online = Channel<Unit>(Channel.CONFLATED)
    private val lock = Mutex()
    private var ledger: Ledger? = null

    @Volatile var linked = false
        private set

    val rest = LinkRest(context, scope) { (listOf(conversation.current.value) + conversation.chats.value).maxOf { if (it.turns.isEmpty()) 0L else it.updated } }

    private fun link(s: AppSettings): Link? =
        if (s.liveProgress) Link(s.baseUrl, s.gatewayDeviceKey, s.gatewayDeviceToken, OpenClawGateway.agentName(s.model)) else null

    private val users = combine(conversation.current, conversation.chats) { current, chats ->
        val now = System.currentTimeMillis()
        (listOf(current) + chats).filter { it.turns.isNotEmpty() && now - it.updated < WATCH_MILLIS }.map { Agent.sessionUser(it) }.toSet()
    }.distinctUntilChanged()

    private fun keepToken(paired: LinkResult.Paired) {
        if (paired.token != settings.current.gatewayDeviceToken) scope.launch { settings.update { it.copy(gatewayDeviceToken = paired.token) } }
    }

    fun start() {
        rest.start()
        Labs.source("link") { JSONObject().put("linked", linked).put("resting", rest.resting.value) }
        runCatching {
            context.getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    online.trySend(Unit)
                }
            })
        }.onFailure { Logger.w("Agent inbox network callback failed", it) }
        scope.launch(Dispatchers.IO) {
            combine(settings.settings.map(::link).distinctUntilChanged { a, b -> a?.copy(token = "") == b?.copy(token = "") }, rest.resting) { link, resting -> link.takeUnless { resting } }
                .collectLatest { link -> if (link != null) keepLinked(link) }
        }
    }

    fun take(update: AgentUpdate): Boolean {
        var taken = false
        _pending.update { list -> list.filterNot { it.runId == update.runId }.also { taken = it.size != list.size } }
        return taken
    }

    fun notifyOnly(update: AgentUpdate) {
        if (take(update)) notify(update)
    }

    private fun notify(update: AgentUpdate) {
        val current = conversation.current.value
        val chat = (listOf(current) + conversation.chats.value).firstOrNull { it.id == update.chatId } ?: return
        notices.update(chat, update.text, onScreen = chat.id == current.id)
    }

    private suspend fun keepLinked(link: Link) {
        val identity = DeviceIdentity.parse(link.key) ?: return
        loadLedger()
        var backoff = MIN_RETRY_MILLIS
        while (true) {
            try {
                OpenClawLink.inbox(
                    link.baseUrl, identity, settings.current.gatewayDeviceToken.ifBlank { link.token }, link.agentId, users,
                    onReady = { paired ->
                        backoff = MIN_RETRY_MILLIS
                        linked = true
                        Logger.i("Agent inbox linked")
                        keepToken(paired)
                    },
                    onReply = ::receive,
                )
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Logger.w("Agent inbox dropped", e)
                val result = (e as? LinkException)?.result
                if (result is LinkResult.PairingRequired || result is LinkResult.TokenOutdated) backoff = MAX_RETRY_MILLIS
            } finally {
                linked = false
            }
            online.tryReceive()
            withTimeoutOrNull(backoff) { online.receive() }
            backoff = (backoff * 2).coerceAtMost(MAX_RETRY_MILLIS)
        }
    }

    private suspend fun receive(reply: BackgroundReply) {
        val (chatId, session) = parseUser(reply.user) ?: return
        if (reply.text == SILENT_REPLY) return
        val now = System.currentTimeMillis()
        val fresh = lock.withLock {
            val current = ledger ?: Ledger(since = now)
            if (reply.runId in current.handled || reply.at < current.since) return
            ledger = current.copy(handled = (current.handled + reply.runId).takeLast(HANDLED_LIMIT))
            saveLedger()
            now - reply.at < SPEAK_WITHIN_MILLIS
        }
        deliver(chatId, session, reply.text, reply.runId, reply.at, fresh)
    }

    fun deliver(chatId: String, session: Int, reply: String, runId: String, at: Long = System.currentTimeMillis(), fresh: Boolean = true) {
        val (channel, text) = channelOf(reply, settings.current.speakAllUpdates)
        if (text.isEmpty()) return
        Logger.content("Agent update for chat $chatId, $channel", text)
        conversation.receive(chatId, session, Turn(at, "", TurnSource.AGENT, reply = text, status = TurnStatus.ANSWERED))
        val update = AgentUpdate(chatId, text, runId, System.currentTimeMillis())
        when {
            channel == UpdateChannel.CHAT -> Unit
            channel == UpdateChannel.VOICE && fresh && speaker -> _pending.update { it + update }
            else -> notify(update)
        }
    }

    fun announce(chat: Chat, turn: Turn) {
        if (turn.reply.isBlank()) return
        val update = AgentUpdate(chat.id, turn.reply, "turn-${turn.id}", System.currentTimeMillis())
        if (speaker) _pending.update { it + update } else notify(update)
    }

    private suspend fun loadLedger() = lock.withLock {
        if (ledger != null) return@withLock
        val stored = runCatching { AppJson.decodeFromString(Ledger.serializer(), file.readText()) }.getOrNull()
        ledger = stored ?: Ledger(since = System.currentTimeMillis())
        if (stored == null) saveLedger()
    }

    private fun saveLedger() {
        val current = ledger ?: return
        runCatching {
            val temp = File(file.path + ".tmp")
            temp.writeText(AppJson.encodeToString(Ledger.serializer(), current))
            if (!temp.renameTo(file)) error("rename failed")
        }.onFailure { Logger.w("Agent inbox ledger not saved", it) }
    }

    companion object {
        private const val SILENT_REPLY = "NO_REPLY"
        private const val USER_PREFIX = "marionette-"
        private const val ID_LENGTH = 36
        private const val HANDLED_LIMIT = 200
        private const val MIN_RETRY_MILLIS = 5_000L
        private const val MAX_RETRY_MILLIS = 300_000L
        private const val WATCH_MILLIS = 24 * 60 * 60_000L
        const val SPEAK_WITHIN_MILLIS = 15 * 60_000L

        const val VOICE_TAG = "[[voice]]"
        const val CHAT_TAG = "[[chat]]"
        private val CHANNEL_TAG = Regex("(?i)\\[\\[(voice|chat|notification)]]")

        fun channelOf(reply: String, speakAll: Boolean): Pair<UpdateChannel, String> {
            val channel = when (CHANNEL_TAG.find(reply)?.groupValues?.get(1)?.lowercase()) {
                "voice" -> UpdateChannel.VOICE
                "chat" -> UpdateChannel.CHAT
                "notification" -> UpdateChannel.NOTIFICATION
                else -> if (speakAll) UpdateChannel.VOICE else UpdateChannel.NOTIFICATION
            }
            return channel to reply.replace(CHANNEL_TAG, "").trim()
        }

        fun parseUser(user: String): Pair<String, Int>? {
            if (!user.startsWith(USER_PREFIX)) return null
            val rest = user.removePrefix(USER_PREFIX)
            if (rest.length < ID_LENGTH) return null
            val id = rest.take(ID_LENGTH).takeIf { runCatching { java.util.UUID.fromString(it) }.isSuccess } ?: return null
            val tail = rest.drop(ID_LENGTH)
            val session = if (tail.isEmpty()) 0 else tail.removePrefix("-").toIntOrNull()?.takeIf { tail.startsWith("-") } ?: return null
            return id to session
        }
    }
}
