package dev.marionette.agent

import android.content.Context
import dev.marionette.launch.Launcher
import dev.marionette.llm.AgentCatalog
import dev.marionette.llm.Provider
import dev.marionette.media.PlaybackHold
import dev.marionette.settings.AppSettings
import dev.marionette.settings.SettingsStore
import dev.marionette.tools.ToolRegistry
import dev.marionette.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class Agent(
    private val context: Context,
    private val scope: CoroutineScope,
    private val settings: SettingsStore,
    private val registry: ToolRegistry,
    private val device: DeviceSnapshotProvider,
    private val launcher: Launcher,
    private val playback: PlaybackHold,
    private val prompt: SystemPrompt,
    private val confirmations: ConfirmationBroker,
    private val actionLog: ActionLog,
    private val traces: TraceWriter,
    val conversation: Conversation,
    private val unlockTip: UnlockTip,
    private val modelStats: ModelStats,
    private val catalog: AgentCatalog,
    private val notices: ChatNotices? = null,
) {
    val shared = AgentShared()
    private val agents = LinkedHashMap<String, ChatAgent>()
    @Volatile private var voiceAgent: ChatAgent? = null

    private val _busyChats = MutableStateFlow<Set<String>>(emptySet())
    val busyChats: StateFlow<Set<String>> = _busyChats.asStateFlow()

    private val _delivery = MutableStateFlow(Delivery.IDLE)
    val delivery: StateFlow<Delivery> = _delivery.asStateFlow()
    private val _wait = MutableStateFlow<Wait?>(null)
    val wait: StateFlow<Wait?> = _wait.asStateFlow()

    val attended: Boolean get() = voiceAgent != null || (MainActivity.chatOnScreen && conversation.current.value.id in _busyChats.value)

    private fun of(chatId: String): ChatAgent = synchronized(agents) {
        agents[chatId] ?: run {
            if (agents.size >= MAX_AGENTS) agents.entries.firstOrNull { it.value.disposable }?.let { agents.remove(it.key) }
            ChatAgent(
                chatId, shared, { busy -> _busyChats.update { if (busy) it + chatId else it - chatId } }, context, scope, settings, registry, device, launcher, playback, prompt, confirmations, actionLog, traces,
                conversation, unlockTip, modelStats, catalog, notices,
            ).also { agents[chatId] = it }
        }
    }

    private fun known(chatId: String?): ChatAgent? = synchronized(agents) { agents[chatId] }

    fun waitOf(turnId: Long): StateFlow<Wait?> = known(conversation.owner(turnId)?.id)?.wait ?: NO_WAIT

    fun working(): Turn? = _busyChats.value.mapNotNull { conversation.of(it)?.turns?.lastOrNull { turn -> turn.status == TurnStatus.THINKING } }.maxByOrNull { it.id }

    fun missed(request: String?, askedAt: Long) {
        shared.missed += AgentShared.Missed(request?.takeIf { it.isNotBlank() }, askedAt)
    }

    fun unheard(turn: Turn) {
        val chat = conversation.owner(turn.id) ?: return
        notices?.unheard(chat, chat.turns.firstOrNull { it.id == turn.id } ?: turn)
    }

    fun submit(input: String, source: TurnSource, onReply: suspend (Turn) -> Unit = {}) {
        if (startsNewChat(source, settings.current, sameChat = false)) conversation.newChat()
        val chat = conversation.current.value
        val agent = of(chat.id)
        val answering = confirmations.pending.value?.chatId == chat.id
        if (source == TurnSource.TEXT && !answering && (agent.busy.value || conversation.waiting().any { it.first.id == chat.id })) {
            begin(agent, input, source, TurnStatus.WAITING)
            return
        }
        agent.cancel()
        agent.launch(begin(agent, input, source), input, source, onReply)
    }

    suspend fun run(
        input: String,
        source: TurnSource,
        sameChat: Boolean = false,
        onProgress: (String) -> Unit = {},
        onQuiet: () -> Unit = {},
        beforeQuiet: suspend (String) -> Unit = {},
    ): Turn {
        if (startsNewChat(source, settings.current, sameChat)) conversation.newChat()
        known(conversation.current.value.id)?.takeIf { it.busy.value }?.let { if (it.voiceTurn) it.cancel(StopReason.VOICE) else conversation.newChat() }
        val agent = of(conversation.current.value.id)
        val id = begin(agent, input, source)
        val mirror = scope.launch {
            launch { agent.delivery.collect { _delivery.value = it } }
            agent.wait.collect { _wait.value = it }
        }
        voiceAgent = agent
        try {
            return agent.run(id, input, source, onProgress, onQuiet, beforeQuiet)
        } finally {
            mirror.cancel()
            if (voiceAgent === agent) {
                voiceAgent = null
                _delivery.value = Delivery.IDLE
                _wait.value = null
            }
        }
    }

    private fun begin(agent: ChatAgent, input: String, source: TurnSource, status: TurnStatus = TurnStatus.THINKING): Long {
        shared.freshAfter = null
        val id = conversation.nextId()
        val attached = Attachments.take(visible = source == TurnSource.TEXT)
        if (attached.isNotEmpty()) agent.hold(id, attached)
        conversation.start(Turn(id, input, source, attachments = attached.map { it.label }, status = status, since = if (status == TurnStatus.WAITING) id else 0))
        return id
    }

    suspend fun resume(id: Long) {
        of(conversation.owner(id)?.id ?: return).resume(id)
    }

    fun canRetry(turn: Turn): Boolean = turn.source != TurnSource.AGENT && (turn.answerable || known(conversation.owner(turn.id)?.id)?.holds(turn.id) == true)

    fun retry(id: Long) = conversation.update(id) { it.copy(status = TurnStatus.WAITING, since = System.currentTimeMillis(), reply = "", error = null, stopReason = null, undelivered = false, tries = 0) }

    fun withdraw(id: Long) {
        known(conversation.owner(id)?.id)?.release(id)
        conversation.update(id) { it.copy(status = TurnStatus.CANCELLED, stopReason = StopReason.USER) }
    }

    fun cancel(chatId: String = conversation.current.value.id) {
        known(chatId)?.cancel()
    }

    fun cancelAttended() {
        voiceAgent?.cancel()
        if (MainActivity.chatOnScreen) cancel()
    }

    fun warmUp(sameChat: Boolean = false) {
        val s = settings.current
        val fresh = startsNewChat(TurnSource.VOICE, s, sameChat)
        if (fresh && s.provider == Provider.OPENCLAW && s.isBackendConfigured) conversation.newChat()
        of(conversation.current.value.id).warmUp(fresh)
    }

    fun resetSession() {
        conversation.newChat()
    }

    fun deleteChat(id: String) {
        drop(id)
        conversation.delete(id)
    }

    fun clearChat(id: String) {
        drop(id)
        conversation.clear(id)
    }

    private fun drop(id: String) {
        synchronized(agents) { agents.remove(id) }?.cancel()
    }

    private fun startsNewChat(source: TurnSource, s: AppSettings, sameChat: Boolean): Boolean {
        val chat = conversation.current.value
        if (chat.turns.isNotEmpty() && shared.freshAfter == chat.id) return true
        return !sameChat && source != TurnSource.TEXT && chat.turns.isNotEmpty() && !chat.pinned &&
            s.conversationExpired(System.currentTimeMillis() - chat.updated)
    }

    companion object {
        private const val MAX_AGENTS = 8
        private val NO_WAIT = MutableStateFlow<Wait?>(null).asStateFlow()

        fun sessionUser(chat: Chat): String = ChatAgent.sessionUser(chat)
    }
}
