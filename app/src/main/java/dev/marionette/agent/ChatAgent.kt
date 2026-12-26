package dev.marionette.agent

import android.content.Context
import android.content.res.Resources
import dev.marionette.R
import dev.marionette.ui.ToolPresentations
import dev.marionette.core.Network
import dev.marionette.core.LinkSpeed
import dev.marionette.core.Logger
import dev.marionette.core.isJsonObject
import dev.marionette.core.monotonicMillis
import dev.marionette.core.jsonOf
import dev.marionette.core.parseObject
import dev.marionette.core.string
import dev.marionette.launch.Launcher
import dev.marionette.media.PlaybackHold
import dev.marionette.llm.AgentCatalog
import dev.marionette.llm.BackendConfig
import dev.marionette.llm.BackendFactory
import dev.marionette.llm.ChatMessage
import dev.marionette.llm.DeviceIdentity
import dev.marionette.llm.LinkEvent
import dev.marionette.llm.LinkException
import dev.marionette.llm.LinkResult
import dev.marionette.llm.LlmException
import dev.marionette.llm.RunOutcome
import dev.marionette.llm.SentRequest
import dev.marionette.llm.OpenClawGateway
import dev.marionette.llm.OpenClawLink
import dev.marionette.llm.Provider
import dev.marionette.llm.Thinking
import dev.marionette.llm.LlmBackend
import dev.marionette.llm.ToolCall
import dev.marionette.screen.MarionetteAccessibilityService
import dev.marionette.settings.AppSettings
import dev.marionette.settings.Languages
import dev.marionette.settings.SettingsStore
import dev.marionette.tools.EndConversationTool
import dev.marionette.tools.NewConversationTool
import dev.marionette.tools.Resolution
import dev.marionette.tools.INLINE_TOOLS
import dev.marionette.tools.TEXT_INLINE_TOOLS
import dev.marionette.tools.ToolContext
import dev.marionette.tools.ToolRegistry
import dev.marionette.tools.ToolResults
import dev.marionette.tools.imageJpeg
import dev.marionette.tools.isError
import dev.marionette.voice.YesNo
import dev.marionette.tools.withoutImage
import java.io.IOException
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import dev.marionette.llm.LlmReply
import kotlinx.coroutines.delay
import kotlinx.coroutines.selects.select
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

class ChatAgent(
    val chatId: String,
    private val shared: AgentShared,
    private val onBusy: (Boolean) -> Unit,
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
    private val conversation: Conversation,
    private val unlockTip: UnlockTip,
    private val modelStats: ModelStats,
    private val catalog: AgentCatalog,
    private val notices: ChatNotices? = null,
) {
    private val history = mutableListOf<ChatMessage>()
    private var historyChat = ""
    private val lock = Mutex()
    private var current: Job? = null
    @Volatile private var turnSource: TurnSource? = null
    private var delivering: Job? = null
    private class Held(val attached: List<PendingAttachment>, val results: List<ChatMessage> = emptyList())
    private val held = ConcurrentHashMap<Long, Held>()
    @Volatile private var deliveredText: String? = null
    @Volatile private var stopReason = StopReason.USER
    private val carried: MutableList<ChatMessage> = Collections.synchronizedList(mutableListOf())
    @Volatile private var carriedChat: String? = null
    @Volatile private var unsentResults: List<ChatMessage> = emptyList()
    private var toolsRan = false
    private val turnResults = mutableListOf<Pair<ToolCall, JsonObject>>()
    @Volatile private var affirmed: String? = null
    private var turnMessage: ChatMessage.User? = null
    private val contextDiff = ContextDiff()
    private var turnMissed: List<AgentShared.Missed> = emptyList()
    private var contextUser: String? = null
    private var contextSent = true
    @Volatile private var presync: Job? = null
    @Volatile private var running: Job? = null

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private fun setBusy(value: Boolean) {
        _busy.value = value
        onBusy(value)
    }

    val voiceTurn: Boolean get() = _busy.value && turnSource == TurnSource.VOICE

    val disposable: Boolean get() = !_busy.value && delivering?.isActive != true && held.isEmpty()

    private val courier = Courier(online = { Network.present(context) })
    val delivery: StateFlow<Delivery> = courier.state
    val wait: StateFlow<Wait?> = courier.wait

    private fun restoreMissed() {
        synchronized(shared.missed) { shared.missed.addAll(0, turnMissed) }
        turnMissed = emptyList()
    }

    private fun missedBlock(now: Long): String = turnMissed.joinToString("\n") { m ->
        val minutes = ((now - m.askedAt) / 60_000L).coerceAtLeast(0)
        val what = m.text?.let { "\"${it.replace('"', '\'')}\"" } ?: "a voice request that could not be transcribed"
        "missed_request: $what (asked $minutes min ago; a connection failure kept it from reaching you, so it was not done)"
    }

    fun hold(id: Long, attached: List<PendingAttachment>) {
        held[id] = Held(attached)
    }

    fun holds(id: Long): Boolean = held.containsKey(id)

    fun release(id: Long) {
        held -= id
    }

    fun launch(id: Long, input: String, source: TurnSource, onReply: suspend (Turn) -> Unit) {
        setBusy(true)
        turnSource = source
        current = scope.launch { onReply(run(id, input, source)) }.also { job -> job.invokeOnCompletion { if (!lock.isLocked) setBusy(false) } }
    }

    suspend fun resume(id: Long) = lock.withLock {
        val turn = chatOf(id)?.turns?.firstOrNull { it.id == id }?.takeIf { it.status == TurnStatus.WAITING } ?: return@withLock
        coroutineScope {
            running = coroutineContext[Job]
            try {
                turn(id, turn.input, turn.source, onProgress = {}, onQuiet = {}, beforeQuiet = {}, resume = turn)
            } finally {
                running = null
            }
        }
        Unit
    }

    fun cancel(reason: StopReason = StopReason.USER) {
        if (current?.isActive == true || running?.isActive == true) stopReason = reason
        current?.cancel()
        running?.cancel()
    }

    fun warmUp(fresh: Boolean) {
        val s = settings.current
        val now = System.currentTimeMillis()
        val chat = conversation.of(chatId)
        if (s.provider == Provider.OPENCLAW && s.isBackendConfigured && !lock.isLocked) presyncThinking(s)
        if (!s.warmOnWake || !s.isBackendConfigured || now - shared.lastRequest < WARM_GAP_MILLIS) return
        if (LinkSpeed.slowUplink(context)) {
            Logger.i("Warm-up skipped: slow link")
            return
        }
        val previous = shared.lastRequest
        shared.lastRequest = now
        val config = if (fresh || chat == null) s.backendFor(null, null) else backendConfig(s, chat)
        val session = if (fresh || chat == null || chat.turns.isEmpty()) "$WARM_SESSION-$now" else "$WARM_SESSION-${java.time.LocalDate.now()}"
        scope.launch(Dispatchers.IO) {
            try {
                val backend = BackendFactory.create(config, sessionUser = session)
                backend.complete(prompt.build(s), listOf(ChatMessage.User(WARM_PROMPT)), registry.specs(s.offTools(typed = false)))
                Logger.i("Warm-up done in ${System.currentTimeMillis() - now} ms")
            } catch (e: Exception) {
                if (shared.lastRequest == now) shared.lastRequest = previous
                if (e is CancellationException) throw e
                Logger.w("Warm-up failed", e)
            }
        }
    }

    private fun backendConfig(s: AppSettings, chat: Chat): BackendConfig {
        val own = chat.overrideProvider == s.provider.name
        return s.backendFor(chat.model.takeIf { own }, chat.thinking.takeIf { own })
    }

    private fun syncHistory(chat: Chat) {
        if ("${chat.id}#${chat.session}" == historyChat) return
        history.clear()
        chat.turns.filter { it.status == TurnStatus.ANSWERED && it.reply.isNotBlank() }.forEach {
            history += ChatMessage.User(it.input)
            history += ChatMessage.Assistant(it.reply)
        }
        historyChat = "${chat.id}#${chat.session}"
    }

    suspend fun run(id: Long, input: String, source: TurnSource, onProgress: (String) -> Unit = {}, onQuiet: () -> Unit = {}, beforeQuiet: suspend (String) -> Unit = {}): Turn = lock.withLock {
        coroutineScope {
            running = coroutineContext[Job]
            try {
                turn(id, input, source, onProgress, onQuiet, beforeQuiet)
            } finally {
                running = null
            }
        }
    }

    private suspend fun turn(id: Long, input: String, source: TurnSource, onProgress: (String) -> Unit, onQuiet: () -> Unit, beforeQuiet: suspend (String) -> Unit, resume: Turn? = null): Turn {
        stopReason = StopReason.USER
        val chat = conversation.of(chatId)
        if (chat != null) syncHistory(chat)
        val attached = held[id]?.attached.orEmpty()
        if (resume != null) conversation.update(id) { it.copy(status = TurnStatus.THINKING, reply = "", error = null, failure = null, tries = it.tries + 1) }
        turnSource = if (resume == null) source else TurnSource.TEXT
        setBusy(true)
        val trace = TraceBuilder(id, input, source)
        try {
            unsentResults = emptyList()
            toolsRan = false
            turnResults.clear()
            turnMessage = null
            turnMissed = emptyList()
            contextUser = null
            contextSent = true
            delivering?.let { withTimeoutOrNull(DELIVERY_WAIT_MILLIS) { it.join() } }
            val result = loop(id, input, if (resume == null) source else TurnSource.TEXT, trace, onProgress, onQuiet, beforeQuiet, attached, resume)
            conversation.update(id) { turn ->
                val steps = if (result.spoken) turn.steps.filterNot { it is Note && it.text == result.text } else turn.steps
                turn.copy(reply = result.text, status = TurnStatus.ANSWERED, replySpoken = result.spoken, steps = steps.map { if (it is ToolStep && it.status == StepStatus.RUNNING) it.copy(status = StepStatus.DONE) else it })
            }
            trace.reply = result.text
            trace.endedEarly = result.spoken
            if (contextSent) turnMessage?.let(contextDiff::sent) else contextUser?.let(contextDiff::forget)
            held -= id
        } catch (e: Exception) {
            if (e is CancellationException || !currentCoroutineContext().isActive) {
                if (settings.current.provider.isAgent) carry(unsentResults)
                if (courier.state.value != Delivery.ACCEPTED) restoreMissed()
                closeOpenCalls()
                settleHistory()
                val reason = stopReason
                if (resume != null && reason == StopReason.VOICE) {
                    conversation.update(id) { it.copy(status = TurnStatus.WAITING, reply = "") }
                } else {
                    held -= id
                    conversation.update(id) { it.copy(status = TurnStatus.CANCELLED, stopReason = reason) }
                }
                trace.error = "cancelled"
                contextUser?.let(contextDiff::forget)
                throw e
            }
            val queued = e is NotDelivered && e.failure != null
            if (e is Interrupted || queued) {
                Logger.w("Turn waits for the connection", e)
                if (courier.state.value != Delivery.ACCEPTED && !toolsRan) restoreMissed()
                settleHistory()
                held[id] = Held(attached, (e as? Interrupted)?.pending.orEmpty().filterIsInstance<ChatMessage.ToolResult>())
                conversation.update(id) {
                    it.copy(
                        status = TurnStatus.WAITING, reply = "", since = if (it.since > 0) it.since else System.currentTimeMillis(),
                        failure = (e as? Interrupted)?.failure ?: (e as? NotDelivered)?.failure, undelivered = queued,
                    )
                }
                trace.error = e.message ?: e.javaClass.simpleName
                contextUser?.let(contextDiff::forget)
                return chatOf(id)?.turns?.firstOrNull { it.id == id } ?: Turn(id, input, source, status = TurnStatus.WAITING, undelivered = queued)
            }
            Logger.w("Turn failed", e)
            held[id] = Held(attached)
            closeOpenCalls()
            settleHistory()
            val failure = friendlyError(e)
            val message = describe(turnResults, spokenResources(), failures = false)?.let { "$failure ${spokenResources().getString(R.string.error_done_so_far, it)}" } ?: failure
            if (settings.current.provider.isAgent) carry(unsentResults)
            conversation.update(id) { it.copy(reply = message, status = TurnStatus.FAILED, error = errorDetail(e)) }
            trace.error = e.message ?: e.javaClass.simpleName
            trace.reply = message
            contextUser?.let(contextDiff::forget)
        } finally {
            courier.idle()
            shared.releaseScreen(id)
            setBusy(false)
            val built = trace.build()
            scope.launch(shared.diskWrites) { runCatching { traces.write(id, built) } }
        }
        val owner = chatOf(id)
        val finished = owner?.turns?.firstOrNull { it.id == id }
        if (owner != null && finished != null) {
            if (resume != null && source != TurnSource.TEXT && finished.status == TurnStatus.ANSWERED) shared.resumed(owner, finished) else notices?.finished(owner, finished)
        }
        return finished ?: Turn(id, input, source, reply = trace.reply, status = if (trace.error == null) TurnStatus.ANSWERED else TurnStatus.FAILED)
    }

    private suspend fun awaitNetwork(patienceMillis: Long): Boolean =
        Network.present(context) || withTimeoutOrNull(patienceMillis.coerceAtLeast(0)) { while (!Network.present(context)) delay(NETWORK_POLL_MILLIS) } != null

    private fun chatOf(turnId: Long): Chat? = (listOf(conversation.current.value) + conversation.chats.value).firstOrNull { chat -> chat.turns.any { it.id == turnId } }

    private inner class Leave {
        val signal = CompletableDeferred<Unit>()
        private val calls: MutableSet<String> = Collections.synchronizedSet(mutableSetOf())

        fun called(tool: String) {
            calls += tool
            if (tool != EndConversationTool.NAME) return
            scope.launch {
                delay(LEAVE_GRACE_MILLIS)
                if (calls.toList().all { it == EndConversationTool.NAME }) signal.complete(Unit)
            }
        }
    }

    private class Reply(val text: String, val spoken: Boolean = false)

    private inner class Exchange(val id: Long, val s: AppSettings, chat: Chat, val user: String, val source: TurnSource, val input: String) {
        val pending = mutableListOf<ChatMessage>()
        @Volatile var left = false
        @Volatile var watcher: Job? = null
        var onLink: (LinkEvent) -> Unit = {}
        private var runId: String? = null
        private var tail = ""
        private var accepted = false
        private var requestAt = 0L
        private val pastRuns = chat.turns.filter { it.id != id }.flatMap { it.runs }.toSet()

        fun outgoing(): List<ChatMessage> = if (s.provider.isAgent) pending.toList() else history.toList()

        fun onAccepted(upload: Upload): () -> Unit = {
            accepted = true
            val at = requestAt
            val end = tail
            conversation.update(id) { it.copy(sent = true, sentAt = at, sentTail = end, run = null) }
            delivered(upload)
        }

        val onRun = { value: String ->
            runId = value
            conversation.update(id) { it.copy(run = value, runs = it.runs + value) }
        }

        suspend fun open(resume: Turn?, attached: List<PendingAttachment>, sentBlock: String): Pair<ChatMessage.User, LlmReply?> {
            val phoneTool = { name: String -> registry[name] != null }
            val unreported = resume?.steps.orEmpty().any { it is ToolStep && phoneTool(it.tool) && it.at > resume!!.sentAt }
            val results = held[id]?.results.orEmpty().takeIf { resume != null && s.provider.isAgent }.orEmpty()
            val settleUntil = monotonicMillis() + Recovery.INLINE_MILLIS
            val before = resume?.takeIf { s.provider.isAgent && it.sent && !unreported && results.isEmpty() }
            val settled = before?.let { cut -> outcome(SentRequest(cut.run, cut.sentTail, cut.sentAt, pastRuns + cut.runs.filter { it != cut.run })) { settleUntil - monotonicMillis() } }
            val known = (settled as? RunOutcome.Finished)?.reply
            val goesOn = if (before != null) settled != RunOutcome.Missing else resume?.sent == true && s.provider.isAgent && results.isEmpty()
            val lines = listOfNotNull(
                Recovery.cutLine(input.takeIf { settled == null }).takeIf { goesOn },
            ) + resume?.let { Recovery.doneLines(it, System.currentTimeMillis(), phoneTool) }.orEmpty()
            val block = (listOf(sentBlock) + lines).filter { it.isNotBlank() }.joinToString("\n")
            pending += results
            unsentResults = pending.filterIsInstance<ChatMessage.ToolResult>()
            val message = if (goesOn) ChatMessage.User(SystemPrompt.withContext(Recovery.CONTINUE, block))
            else ChatMessage.User(SystemPrompt.withContext(Attachments.prompt(input, attached), block), attached.mapNotNull { it.jpeg })
            if (results.isEmpty()) pending += message
            contextSent = results.isEmpty() && known == null
            return message to known
        }

        private suspend fun outcome(sent: SentRequest, patience: () -> Long): RunOutcome? {
            if (s.provider != Provider.OPENCLAW || !s.liveProgress) return null
            val identity = DeviceIdentity.parse(s.gatewayDeviceKey) ?: return null
            while (true) {
                try {
                    return withContext(Dispatchers.IO) {
                        OpenClawLink.settle(s.baseUrl, identity, s.gatewayDeviceToken, user, OpenClawGateway.agentName(s.model), sent, onRunning = courier::working)
                    }.also { Logger.i("Cut run: ${it.javaClass.simpleName}") }
                } catch (e: LinkException) {
                    Logger.w("Cut run unknown", e)
                    return null
                } catch (e: IOException) {
                    Logger.w("Cut run not read yet", e)
                    courier.reconnecting(monotonicMillis())
                    if (patience() <= 0 || !awaitNetwork(patience())) throw Interrupted(e, pending.toList())
                    delay(Recovery.pauseMillis(2))
                }
            }
        }

        suspend fun ask(clear: () -> Unit, send: suspend (Upload) -> LlmReply): LlmReply {
            var cuts = 0
            var since = 0L
            while (true) {
                accepted = false
                runId = null
                requestAt = System.currentTimeMillis()
                tail = Recovery.tail(outgoing())
                val cut = try {
                    return courier.send(again = cuts > 0, send)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (!Recovery.transient(e)) throw e
                    e
                }
                if (source == TurnSource.VOICE && !toolsRan && !left && cut is NotDelivered && cut.failure != null) throw cut
                Logger.w("Connection cut (accepted=$accepted), recovering", cut)
                clear()
                if (since == 0L || accepted) since = monotonicMillis()
                val patience = { since + (if (left) LEFT_MILLIS else Recovery.INLINE_MILLIS) - monotonicMillis() }
                courier.reconnecting(since)
                if (++cuts > Recovery.MAX_CUTS || !awaitNetwork(patience())) throw Interrupted(cut, pending.toList())
                delay(Recovery.pauseMillis(cuts))
                if (patience() <= 0) throw Interrupted(cut, pending.toList())
                if (s.liveProgress && !left && watcher?.isActive != true) watcher = watchProgress(s, user, onLink)
                if (!s.provider.isAgent) continue
                val arrived = accepted || (cut is NotDelivered && cut.failure == null)
                val ownRuns = chatOf(id)?.turns?.firstOrNull { it.id == id }?.runs.orEmpty().filter { it != runId }
                val outcome = outcome(SentRequest(runId, tail, requestAt, pastRuns + ownRuns), patience)
                if (outcome is RunOutcome.Finished) return outcome.reply
                if (outcome == RunOutcome.Missing || (outcome == null && !arrived)) continue
                conversation.update(id) { turn -> turn.cut() }
                val line = Recovery.cutLine(input.takeIf { outcome == null })
                if (outcome != null) pending.clear()
                pending += ChatMessage.User(SystemPrompt.withContext(Recovery.CONTINUE, line))
            }
        }
    }

    private suspend fun loop(id: Long, input: String, source: TurnSource, trace: TraceBuilder, onProgress: (String) -> Unit, onQuiet: () -> Unit, beforeQuiet: suspend (String) -> Unit, attached: List<PendingAttachment>, resume: Turn?): Reply {
        val s = settings.current
        val chat = conversation.of(chatId) ?: Chat(chatId)
        val config = backendConfig(s, chat)
        trace.backend = s.provider.name + " " + listOf(config.model, config.agentModel, config.thinking?.id.orEmpty()).filter { it.isNotBlank() }.joinToString(" · ")
        val agentDefault = catalog.of(s).default
        val statsModel = if (s.provider.isAgent) config.agentModel.ifBlank { agentDefault?.model.orEmpty() } else config.model
        val statsThinking = config.thinking?.id ?: catalog.of(s).thinkingFor(statsModel)
        val user = sessionUser(chat)
        val backend = BackendFactory.create(config, sessionUser = user)
        val toolContext = ToolContext(context, device, launcher, s, playback)
        val specs = registry.specs(s.offTools(source == TurnSource.TEXT), typed = source == TurnSource.TEXT)
        trace.offeredTools = specs.map { it.name }
        val exchange = Exchange(id, s, chat, user, source, input)
        val pending = exchange.pending
        synchronized(carried) {
            if (s.provider.isAgent && carriedChat == chat.id) pending += carried
            carried.clear()
        }
        unsentResults = pending.filterIsInstance<ChatMessage.ToolResult>()
        val said = Collections.synchronizedSet(mutableSetOf<String>())
        val roundNotes = Collections.synchronizedList(mutableListOf<String>())
        val serverNotes = Collections.synchronizedSet(mutableSetOf<String>())
        var quiet = false
        var leave = Leave()
        affirmed = null
        val failedCalls = Collections.synchronizedMap(mutableMapOf<String, JsonObject>())
        suspend fun run(call: ToolCall): JsonObject {
            val key = call.name + (runCatching { parseObject(call.arguments).toString() }.getOrDefault(call.arguments))
            failedCalls[key]?.let { return JsonObject(it + ("repeated" to JsonPrimitive("This exact call already failed in this turn and was not run again. Do not repeat it. Change the arguments or tell the user."))) }
            return executeTool(id, call, toolContext, source, trace).also { if (it.isError()) failedCalls[key] = it }
        }
        val progress = { text: String ->
            if (said.add(text)) {
                roundNotes += text
                conversation.update(id) { it.copy(steps = it.steps.withNote(text)) }
                if (!quiet) onProgress(text)
            }
        }
        val narration = Narration(progress) { conversation.update(id) { it.copy(reply = unspoken()) } }
        val earlyArgs = Collections.synchronizedMap(mutableMapOf<String, String>())
        exchange.onLink = { event: LinkEvent ->
            when (event) {
                is LinkEvent.Progress -> {
                    val text = withoutSilent(event.text)
                    if (text.isNotEmpty() && !staleDelivery(text)) {
                        serverNotes += text.trim()
                        progress(text)
                    }
                }
                is LinkEvent.Tool -> if (registry[event.name] == null) {
                    showAgentTool(id, event, earlyArgs.remove(event.id))
                    narration.tool(event.id, running = !event.done && !event.failed)
                } else {
                    leave.called(event.name)
                }
                is LinkEvent.ToolData -> {
                    val args = event.args?.let(ToolStep::input)
                    val result = event.result?.let(ToolStep::clip)
                    if (args != null) earlyArgs[event.id] = args
                    conversation.update(id) { turn ->
                        turn.copy(steps = turn.steps.map { step ->
                            if (step is ToolStep && step.callId == event.id && registry[step.tool] == null) step.copy(args = args ?: step.args, result = result ?: step.result).ended(step.status, event.exitCode ?: step.exitCode) else step
                        })
                    }
                }
            }
        }
        val contextBlock = try {
            coroutineScope {
                val block = async(Dispatchers.Default) {
                    val phone = if (s.sendContext) ContextBlock.render(device.snapshot(s.contextFields, s.language), s.contextFields) else ""
                    listOf(ContextBlock.input(source), phone).filter { it.isNotBlank() }.joinToString("\n")
                }
                launch {
                    if (s.provider == Provider.OPENCLAW) {
                        presync?.join()
                        syncSessionThinking(s, conversation.of(chatId) ?: chat, config.thinking, user)
                    }
                    if (s.liveProgress) exchange.watcher = watchProgress(s, user, exchange.onLink)
                }
                block.await()
            }
        } catch (e: Throwable) {
            exchange.watcher?.cancel()
            throw e
        }
        contextUser = user
        turnMissed = synchronized(shared.missed) { shared.missed.toList().also { shared.missed.clear() } }
        val sentBlock = listOf(
            if (s.sendContext) contextDiff.block(user, contextBlock, if (s.provider.isAgent) null else history) else contextBlock,
            missedBlock(id),
        ).filter { it.isNotBlank() }.joinToString("\n")
        val (message, reply) = try {
            exchange.open(resume, attached, sentBlock)
        } catch (e: Throwable) {
            exchange.watcher?.cancel()
            throw e
        }
        var known = reply
        history.replaceAll { compact(it) }
        history += message
        turnMessage = message
        trimHistory()
        val system = prompt.build(s)
        trace.contextBlock = sentBlock
        trace.system = system
        trace.setupMillis = System.currentTimeMillis() - id
        try {
            repeat(MAX_ROUNDS) { round ->
                roundNotes.clear()
                leave = Leave()
                val started = System.currentTimeMillis()
                shared.lastRequest = started
                val streamed = StringBuilder()
                narration.reset()
                var firstText: Long? = null
                var shownAt = 0L
                var trailing: Job? = null
                val showReply = { conversation.update(id) { it.copy(reply = narration.unspoken()) } }
                val request: suspend (Upload) -> LlmReply = { upload ->
                    try {
                        backend.complete(system, exchange.outgoing(), specs, onAccepted = exchange.onAccepted(upload), onUpload = upload::progress, onRun = exchange.onRun) { delta ->
                            if (exchange.left) return@complete
                            if (firstText == null) firstText = System.currentTimeMillis() - started
                            streamed.append(delta)
                            narration.append(delta)
                            val now = System.currentTimeMillis()
                            val wait = shownAt + STREAM_UI_MILLIS - now
                            if (wait <= 0) {
                                shownAt = now
                                showReply()
                            } else if (trailing?.isActive != true) {
                                trailing = scope.launch {
                                    delay(wait)
                                    shownAt = System.currentTimeMillis()
                                    showReply()
                                }
                            }
                        }
                    } finally {
                        trailing?.cancel()
                        if (!exchange.left) showReply()
                    }
                }
                val clear = {
                    streamed.clear()
                    narration.reset()
                    if (!exchange.left) conversation.update(id) { it.copy(reply = "") }
                }
                val recovered = known.also { known = null }
                val sending = if (recovered == null && source == TurnSource.VOICE && exchange.watcher != null) scope.async { exchange.ask(clear, request) } else null
                var reply = try {
                    if (recovered != null) {
                        recovered
                    } else if (sending == null) {
                        exchange.ask(clear, request)
                    } else {
                        select {
                            sending.onAwait { it }
                            leave.signal.onAwait { null }
                        } ?: run {
                            exchange.left = true
                            conversation.update(id) { it.copy(ended = true) }
                            val notes = roundNotes.joinToString(" ").trim()
                            val text = notes.ifEmpty { withoutSilent(narration.unspoken()) }
                            history += ChatMessage.Assistant(text.ifBlank { SILENT_REPLY })
                            trace.round(round, System.currentTimeMillis() - started, firstText, text, emptyList(), null, null)
                            finishInBackground(sending, chat) { results ->
                                pending.clear()
                                pending += results
                                exchange.ask({}) { upload -> backend.complete(system, exchange.outgoing(), emptyList(), onAccepted = exchange.onAccepted(upload), onUpload = upload::progress, onRun = exchange.onRun) }
                            }
                            return Reply(text, spoken = notes.isNotEmpty())
                        }
                    }
                } catch (e: CancellationException) {
                    sending?.cancel()
                    throw e
                } catch (e: LlmException) {
                    val kept = history.toList()
                    if (e.status !in HISTORY_REJECTED || s.provider.isAgent || !dropOlderHistory()) throw e
                    Logger.w("Backend rejected the history (HTTP ${e.status}), retrying with this turn only", e)
                    streamed.clear()
                    narration.reset()
                    try {
                        exchange.ask(clear, request)
                    } catch (retry: Exception) {
                        history.clear()
                        history += kept
                        throw retry
                    }
                }
                val elapsed = System.currentTimeMillis() - started
                trace.round(round, elapsed, firstText, reply.text, reply.toolCalls, reply.usage?.inputTokens, reply.usage?.outputTokens)
                scope.launch(shared.diskWrites) { modelStats.record(s.provider.name, statsModel, statsThinking, elapsed, reply.usage?.inputTokens, reply.usage?.outputTokens) }
                if (reply.toolCalls.isEmpty() && reply.text.isBlank() && s.provider == Provider.OPENCLAW) {
                    reply.runId?.let { run -> yieldNotice(s, user, run) }?.let { reply = reply.copy(text = it) }
                }
                if (reply.toolCalls.isEmpty() && reply.text.isBlank() && !toolsRan) {
                    throw LlmException(null, if (reply.stopReason in REFUSALS) "The model refused to answer" else "The model returned an empty reply (${reply.stopReason ?: "no reason"})")
                }
                val assistant = ChatMessage.Assistant(reply.text, reply.toolCalls, reply.native)
                history += assistant
                pending.clear()
                if (reply.toolCalls.isEmpty()) {
                    val answer = withoutNotes(withoutSilent(narration.withoutSpoken(reply.text)), said)
                    val spoken = withoutSilent(narration.lastSpoken())
                    return if (answer.isBlank() && spoken.isNotEmpty()) Reply(spoken, spoken = true) else Reply(answer)
                }
                if (!s.provider.isAgent) pending += assistant
                val sentence = withoutSilent(narration.withoutSpoken(reply.text)).takeIf { it.isNotEmpty() }
                val held = sentence?.takeIf { reply.toolCalls.any { it.name in ToolRegistry.QUICK_ACTIONS } }
                val answered = sentence?.takeIf { source == TurnSource.TEXT && reply.toolCalls.all { it.name in TEXT_INLINE_TOOLS } }
                if (held == null && answered == null) sentence?.let(progress)
                if (answered == null) conversation.update(id) { it.copy(reply = "") }
                val parallel = reply.toolCalls.size > 1 && reply.toolCalls.all { registry[it.name]?.readOnly == true }
                val early = if (parallel) {
                    coroutineScope {
                        val runs = reply.toolCalls.distinctBy { it.name to it.arguments }.associate { call -> (call.name to call.arguments) to async { run(call) } }
                        reply.toolCalls.map { runs.getValue(it.name to it.arguments) }.awaitAll()
                    }
                } else {
                    null
                }
                val order = reply.toolCalls.indices.sortedBy { if (endsSilent(reply.toolCalls[it])) 1 else 0 }
                val executed = arrayOfNulls<JsonObject>(reply.toolCalls.size)
                for (index in order) {
                    val call = reply.toolCalls[index]
                    if (!quiet && source == TurnSource.VOICE && endsSilent(call)) {
                        val before = reply.toolCalls.indices.mapNotNull { i -> executed[i]?.let { reply.toolCalls[i] to it } }
                        describe(before, spokenResources(), failures = true)?.let { beforeQuiet(it) }
                    }
                    var result = early?.get(index) ?: run(call)
                    if (UnlockTip.isUnlockBlock(result)) unlockTip.offer()
                    if (registry[call.name]?.silencesTurn(parseObject(call.arguments), result) == true) {
                        result = JsonObject(result + ("voice" to JsonPrimitive(QUIET_NOTE)))
                        if (!quiet) {
                            quiet = true
                            conversation.update(id) { it.copy(quiet = true) }
                            onQuiet()
                        }
                    }
                    if (registry[call.name]?.endsConversation(parseObject(call.arguments), result) == true) conversation.update(id) { it.copy(ended = true) }
                    executed[index] = result
                    turnResults += call to result
                    val message = ChatMessage.ToolResult(call.id, call.name, result.withoutImage().toString(), result.imageJpeg())
                    history += message
                    pending += message
                    toolsRan = true
                    unsentResults = pending.filterIsInstance<ChatMessage.ToolResult>()
                }
                val results = reply.toolCalls.mapIndexed { index, call -> call to executed[index]!! }
                if (held != null && results.none { it.second.isError() }) progress(held)
                val outcomes = results.map { (call, result) -> outcome(call, result) }
                val reset = results.any { (call, result) -> call.name == NewConversationTool.NAME && !result.isError() }
                if (reset) shared.freshAfter = chat.id
                val inline = results.all { (call, _) -> call.name in TEXT_INLINE_TOOLS }
                if (Outcome.OTHER !in outcomes && (source != TurnSource.TEXT || inline)) {
                    val anyDone = Outcome.DONE in outcomes
                    if (anyDone && answered == null && roundNotes.isEmpty() && s.provider.isAgent && exchange.watcher != null) withTimeoutOrNull(LATE_NOTE_MILLIS) { while (roundNotes.isEmpty()) delay(NOTE_POLL_MILLIS) }
                    val notes = when {
                        !anyDone -> ""
                        source == TurnSource.TEXT && inline -> withoutSilent(narration.withoutSpoken(reply.text)).split(PARAGRAPH).dropWhile { it.trim() in serverNotes }.joinToString("\n\n").trim()
                        else -> roundNotes.joinToString(" ").trim()
                    }
                    val needsText = results.zip(outcomes).any { (pair, o) -> o == Outcome.DONE && registry[pair.first.name]?.endsTurnOnlyWithText == true }
                    val res = spokenResources()
                    val extra = when {
                        Outcome.UNLOCK in outcomes -> res.getString(R.string.voice_unlock_to_continue)
                        Outcome.NO_ANSWER in outcomes -> res.getString(
                            when (results.firstNotNullOfOrNull { (_, r) -> r.string("reason")?.takeIf { r.string("error") == "no_answer" } }) {
                                Unanswered.IN_CALL.name -> R.string.voice_not_asked_call
                                Unanswered.STOPPED.name -> R.string.voice_stopped_no_action
                                Unanswered.NOT_UNDERSTOOD.name -> R.string.voice_answer_not_understood
                                else -> R.string.voice_no_answer
                            },
                        )
                        Outcome.DECLINED in outcomes && anyDone -> res.getString(R.string.voice_partly_declined)
                        Outcome.DECLINED in outcomes -> res.getString(R.string.voice_declined)
                        else -> null
                    }
                    if (extra != null || notes.isNotEmpty() || !needsText) {
                        val confirmed = results.zip(outcomes).any { (pair, o) ->
                            o == Outcome.DONE && registry[pair.first.name]?.let { it.requiresConfirmation || it.needsConfirmation(parseObject(pair.first.arguments)) } == true
                        }
                        val described = if (outcomes.all { it == Outcome.DONE }) {
                            results.groupBy { it.first.name }.map { (name, calls) ->
                                registry[name]?.spokenAll(calls.map { (call, result) -> parseObject(call.arguments) to result }, res)
                            }.takeIf { null !in it }?.filterNotNull()?.filter { it.isNotBlank() }
                        } else {
                            null
                        }
                        val done = described?.takeIf { notes.isEmpty() }?.joinToString(" ") ?: res.getString(R.string.voice_done)
                        val fresh = extra ?: if ((notes.isEmpty() && !inline) || confirmed) done else null
                        if (fresh != null && notes.isNotEmpty() && !quiet) onProgress(fresh)
                        val text = listOfNotNull(notes.ifEmpty { null }, fresh).joinToString(" ")
                        if (!reset) deliverInBackground(s, backend, system, pending.toList(), text)
                        return Reply(text, spoken = quiet || notes.isNotEmpty())
                    }
                }
                if (answered != null) {
                    progress(answered)
                    conversation.update(id) { it.copy(reply = "") }
                }
            }
            shared.lastRequest = System.currentTimeMillis()
            val finalTools = if (s.provider.isAgent) emptyList() else specs
            val final = exchange.ask({}) { upload -> backend.complete(system, exchange.outgoing(), finalTools, noTools = true, onAccepted = exchange.onAccepted(upload), onUpload = upload::progress, onRun = exchange.onRun) }
            history += ChatMessage.Assistant(final.text)
            return Reply(withoutSilent(final.text))
        } finally {
            exchange.watcher?.cancel()
            if (toolContext.dismissedKeyguard && s.relockAfterScreenControl && !MarionetteAccessibilityService.lockScreen()) RelockNotice.post(context)
        }
    }

    private fun withoutNotes(reply: String, notes: Set<String>): String {
        val parts = reply.split(PARAGRAPH)
        val kept = parts.dropWhile { it.trim() in notes }
        return if (kept.isEmpty()) reply else kept.joinToString("\n\n").trim()
    }

    private fun withoutSilent(text: String): String = text.replace(SILENT, "\n").replace(TOOL_ECHO, "").replace(TAG_BLOCK, "").trim()

    private fun staleDelivery(text: String): Boolean {
        val stale = deliveredText
        if (stale.isNullOrEmpty() || text.trim() != stale) return false
        deliveredText = null
        return true
    }

    private fun carry(results: List<ChatMessage>, chatId: String? = this.chatId) {
        if (results.isEmpty() || chatId == null) return
        synchronized(carried) {
            if (carriedChat != chatId) carried.clear()
            carriedChat = chatId
            carried += results
        }
    }

    private fun delivered(upload: Upload) {
        unsentResults = emptyList()
        upload.accepted()
    }

    private enum class Outcome { DONE, DECLINED, NO_ANSWER, UNLOCK, OTHER }

    private fun outcome(call: ToolCall, result: JsonObject): Outcome = when {
        registry[call.name]?.endsTurn(parseObject(call.arguments), result) == true -> Outcome.DONE
        result.string("error") == "declined_by_user" -> Outcome.DECLINED
        result.string("error") == "no_answer" -> Outcome.NO_ANSWER
        result.string("status") == "waiting_for_unlock" -> Outcome.UNLOCK
        else -> Outcome.OTHER
    }

    private fun describe(results: List<Pair<ToolCall, JsonObject>>, res: Resources, failures: Boolean): String? {
        val done = results.filter { (call, result) -> !result.isError() && outcome(call, result) == Outcome.DONE }
            .groupBy { it.first.name }
            .mapNotNull { (name, calls) -> registry[name]?.spokenAll(calls.map { (call, result) -> parseObject(call.arguments) to result }, res)?.ifBlank { null } }
        val failed = if (failures) results.filter { it.second.isError() }.map { res.getString(ToolPresentations.of(it.first.name).label) }.distinct() else emptyList()
        val parts = done + listOfNotNull(failed.takeIf { it.isNotEmpty() }?.let { res.getString(R.string.voice_steps_failed, it.joinToString(", ")) })
        return parts.joinToString(" ").ifBlank { null }
    }

    private fun endsSilent(call: ToolCall): Boolean =
        call.name in SILENT_TOOLS || (call.name == "media_control" && parseObject(call.arguments).string("action") in setOf("play", "next", "previous", "toggle"))

    private fun dropOlderHistory(): Boolean {
        val start = turnMessage?.let { m -> history.indexOfLast { it === m } } ?: return false
        if (start <= 0) return false
        repeat(start) { history.removeAt(0) }
        return true
    }

    private fun settleHistory() {
        val start = turnMessage?.let { m -> history.indexOfLast { it === m } } ?: return
        if (start < 0) return
        if (!toolsRan) {
            while (history.size > start) history.removeAt(history.lastIndex)
        } else if (history.last() !is ChatMessage.Assistant || (history.last() as ChatMessage.Assistant).toolCalls.isNotEmpty()) {
            history += ChatMessage.Assistant(CANCELLED_REPLY)
        }
    }

    private fun closeOpenCalls() {
        val last = history.indexOfLast { it is ChatMessage.Assistant && it.toolCalls.isNotEmpty() }
        if (last < 0) return
        val answered = history.drop(last + 1).filterIsInstance<ChatMessage.ToolResult>().map { it.callId }.toSet()
        val missing = (history[last] as ChatMessage.Assistant).toolCalls.filter { it.id !in answered }
        if (missing.isEmpty()) return
        val results = missing.map { ChatMessage.ToolResult(it.id, it.name, CANCELLED_RESULT) }
        history += results
        history += ChatMessage.Assistant(CANCELLED_REPLY)
        carry(results)
    }

    private fun deliverInBackground(s: AppSettings, backend: LlmBackend, system: String, results: List<ChatMessage>, spoken: String) {
        if (!s.provider.isAgent) {
            history += ChatMessage.Assistant(spoken.ifBlank { SILENT_REPLY })
            return
        }
        val chatId = chatId
        val last = results.indexOfLast { it is ChatMessage.ToolResult }
        val outgoing = results.mapIndexed { index, message ->
            if (index != last || message !is ChatMessage.ToolResult) return@mapIndexed message
            val marked = runCatching { JsonObject(parseObject(message.content) + ("turn" to JsonPrimitive(TURN_CLOSED_NOTE))).toString() }.getOrDefault(message.content)
            message.copy(content = marked)
        }
        delivering = scope.launch(Dispatchers.IO) {
            var accepted = false
            try {
                val final = withTimeout(DELIVERY_MILLIS) { backend.complete(system, outgoing, emptyList(), onAccepted = { accepted = true }) }
                deliveredText = final.text.trim()
                Logger.content("Tool results delivered after early end; agent added", final.text.take(80))
            } catch (e: Exception) {
                if (e is CancellationException && e !is TimeoutCancellationException) throw e
                Logger.w("Tool results not delivered after early end (accepted=$accepted)", e)
                if (!accepted) carry(results.filterIsInstance<ChatMessage.ToolResult>(), chatId)
            }
        }
        history += ChatMessage.Assistant(spoken)
    }

    private fun finishInBackground(sending: Deferred<LlmReply>, chat: Chat, deliver: suspend (List<ChatMessage>) -> LlmReply) {
        Logger.i("Turn closed while the agent works")
        delivering = scope.launch(Dispatchers.IO) {
            try {
                val final = withTimeout(LEFT_MILLIS) {
                    val reply = sending.await()
                    if (reply.toolCalls.isEmpty()) {
                        reply
                    } else {
                        val results = reply.toolCalls.map { ChatMessage.ToolResult(it.id, it.name, ToolResults.ok("turn" to TURN_LEFT_NOTE).toString()) }
                        deliver(results)
                    }
                }
                val text = withoutSilent(final.text)
                Logger.content("Agent finished after the turn closed", text.take(80))
                if (text.isNotEmpty()) shared.lateReply(chat.id, chat.session, text)
            } catch (e: Exception) {
                sending.cancel()
                if (e is CancellationException && e !is TimeoutCancellationException) throw e
                Logger.w("Agent work lost after the turn closed", e)
                shared.lateReply(chat.id, chat.session, spokenResources().getString(R.string.error_background_lost))
            }
        }
    }

    private fun showAgentTool(id: Long, event: LinkEvent.Tool, args: String?) {
        val status = when {
            event.failed -> StepStatus.FAILED
            event.done -> StepStatus.DONE
            else -> StepStatus.RUNNING
        }
        conversation.update(id) { turn ->
            val known = turn.steps.any { it is ToolStep && it.callId == event.id }
            val steps = if (known) {
                turn.steps.map {
                    if (it is ToolStep && it.callId == event.id) {
                        it.ended(status).copy(millis = if (status == StepStatus.RUNNING) null else event.millis ?: (System.currentTimeMillis() - it.at))
                    } else {
                        it
                    }
                }
            } else {
                turn.steps + ToolStep(event.id, event.name, event.summary, status, args = args, at = System.currentTimeMillis())
            }
            turn.copy(steps = steps)
        }
    }

    private fun presyncThinking(s: AppSettings) {
        if (presync?.isActive == true) return
        val chat = conversation.of(chatId) ?: return
        val thinking = backendConfig(s, chat).thinking
        if (thinking?.id.orEmpty() == chat.sessionThinking) return
        presync = scope.launch(Dispatchers.IO) { syncSessionThinking(s, chat, thinking, sessionUser(chat)) }
    }

    private suspend fun syncSessionThinking(s: AppSettings, chat: Chat, thinking: Thinking?, user: String) {
        val wanted = thinking?.id.orEmpty()
        if (wanted == chat.sessionThinking || !s.liveProgress || System.currentTimeMillis() < shared.linkPausedUntil) return
        val identity = DeviceIdentity.parse(s.gatewayDeviceKey) ?: return
        val result = withTimeoutOrNull(PATCH_MILLIS) {
            OpenClawLink.setThinking(s.baseUrl, identity, s.gatewayDeviceToken, user, OpenClawGateway.agentName(s.model), thinking)
        }
        if (result is LinkResult.Paired) conversation.setSessionThinking(chat.id, wanted) else Logger.w("Thinking not applied: $result")
    }

    private suspend fun yieldNotice(s: AppSettings, user: String, runId: String): String? {
        val identity = DeviceIdentity.parse(s.gatewayDeviceKey) ?: return null
        return withContext(Dispatchers.IO) {
            withTimeoutOrNull(PATCH_MILLIS) {
                runCatching { OpenClawLink.yieldNotice(s.baseUrl, identity, s.gatewayDeviceToken, user, OpenClawGateway.agentName(s.model), runId) }
                    .onFailure { Logger.w("Yield notice unavailable", it) }.getOrNull()
            }
        }.also { Logger.content("Yield notice", it.orEmpty()) }
    }

    private fun watchProgress(s: AppSettings, user: String, onEvent: (LinkEvent) -> Unit): Job? {
        if (System.currentTimeMillis() < shared.linkPausedUntil) return null
        val identity = DeviceIdentity.parse(s.gatewayDeviceKey) ?: return null
        return scope.launch(Dispatchers.IO) {
            try {
                OpenClawLink.watch(
                    s.baseUrl, identity, s.gatewayDeviceToken, user, OpenClawGateway.agentName(s.model),
                    onReady = { paired ->
                        Logger.i("Live progress linked")
                        if (paired.token != s.gatewayDeviceToken) scope.launch { settings.update { it.copy(gatewayDeviceToken = paired.token) } }
                    },
                    onEvent = onEvent,
                )
            } catch (e: Exception) {
                if (e is CancellationException && e !is TimeoutCancellationException) throw e
                Logger.w("Live progress unavailable", e)
                val result = (e as? LinkException)?.result
                if (result is LinkResult.PairingRequired) settings.update { it.copy(gatewayDeviceToken = "") }
                if (result is LinkResult.TokenOutdated || result is LinkResult.PairingRequired) shared.linkPausedUntil = System.currentTimeMillis() + LINK_PAUSE_MILLIS
            }
        }
    }

    private suspend fun executeTool(id: Long, call: ToolCall, ctx: ToolContext, source: TurnSource, trace: TraceBuilder): JsonObject {
        val tool = registry[call.name]
        val typed = source == TurnSource.TEXT
        if (tool != null && (call.name in ctx.settings.offTools(typed) || (if (typed) tool.voiceOnly else tool.textOnly))) {
            Logger.w("Model called ${call.name}, which is off for this turn")
            return ToolResults.error("tool_disabled", "The user turned off ${call.name} for this kind of chat. Do not call it again.")
        }
        if (!isJsonObject(call.arguments)) {
            Logger.w("Tool ${call.name} got invalid arguments: ${call.arguments.take(200)}")
            return ToolResults.error("invalid_arguments", "The arguments were not a complete JSON object (the reply may have been cut). Call the tool again with valid arguments.")
        }
        if (call.name in SCREEN_TOOLS && !shared.takeScreen(id, first = source == TurnSource.VOICE)) {
            return ToolResults.error("screen_busy", "Another chat is using the phone screen. Do something else first, or tell the user.")
        }
        val requested = parseObject(call.arguments)
        val started = System.currentTimeMillis()
        conversation.update(id) { it.copy(steps = it.steps + ToolStep(call.id, call.name, tool?.summary(requested) ?: call.name, StepStatus.RUNNING, args = ToolStep.input(requested), at = started)) }
        val result = when (val resolution = registry.resolve(call.name, requested, ctx)) {
            is Resolution.Failed -> resolution.result
            is Resolution.Ready -> {
                val args = resolution.args
                val needsConfirmation = tool != null && tool.needsConfirmation(args) && call.name !in ctx.settings.confirmationDisabled
                if (needsConfirmation) {
                    val res = spokenResources()
                    val summary = tool!!.summary(args)
                    val question = tool.confirmationPrompt(args, res) ?: res.getString(R.string.confirm_generic, summary.ifBlank { call.name })
                    val key = "${call.name}\n$question"
                    val answer = if (affirmed == key) {
                        affirmed = null
                        ConfirmationAnswer(approved = true, remark = null)
                    } else {
                        val notice = if (source == TurnSource.VOICE) null else notices?.needsAnswer(chatOf(id) ?: Chat(chatId), question)
                        try {
                            confirmations.confirm(call.name, question, viaVoice = source == TurnSource.VOICE, chatId = chatId)
                        } finally {
                            notices?.cancel(notice)
                        }
                    }
                    answer.remark?.takeIf { YesNo.startsYes(it) && !YesNo.changesRequest(it) }?.let { affirmed = key }
                    when {
                        answer.stale -> ToolResults.error(
                            "confirmation_expired",
                            "Not done. The user approved ${answer.waitedMillis / 60_000} minutes after the question, so the request may be out of date. Ask again before doing it.",
                        )
                        answer.approved -> registry.execute(call.name, args, ctx)
                        answer.remark != null -> ToolResults.error(
                            "declined_with_correction",
                            "Not done. At the confirmation the user said: \"${answer.remark}\". Apply that change and call the tool again, or follow the new request. " +
                                "If the words only approve, call it again with the same arguments: it runs without a new question.",
                        )
                        answer.unanswered != null -> ToolResults.error("no_answer", when (answer.unanswered) {
                            Unanswered.IN_CALL -> "Not done: a phone call started, so the user was not asked. Do not call it again unless the user asks for it again."
                            Unanswered.STOPPED -> "Not done: the user stopped the assistant before answering. Do not call it again unless the user asks for it again."
                            Unanswered.NOT_UNDERSTOOD -> "Not done: speech recognition failed on the user's answer twice. Do not call it again unless the user asks for it again."
                            Unanswered.EXPIRED -> "Not done: the confirmation expired after ${ConfirmationAnswer.STALE_MILLIS / 60_000} minutes without an answer. Do not call it again unless the user asks for it again."
                            Unanswered.NO_ANSWER -> "Not done: the user gave no clear answer to the confirmation. Do not call it again, in this turn or later, unless the user asks for it again."
                        }).let { JsonObject(it + ("reason" to JsonPrimitive(answer.unanswered.name))) }
                        else -> ToolResults.error("declined_by_user", "The user said no. Do not retry.")
                    }
                } else {
                    registry.execute(call.name, args, ctx)
                }
            }
        }
        val duration = System.currentTimeMillis() - started
        val stored = result.withoutImage()
        val declined = result.string("error") in setOf("declined_by_user", "no_answer")
        val status = when {
            declined -> StepStatus.DECLINED
            result.isError() -> StepStatus.FAILED
            else -> StepStatus.DONE
        }
        conversation.update(id) { turn ->
            turn.copy(steps = turn.steps.map { if (it is ToolStep && it.callId == call.id) it.copy(status = status, detail = if (call.name in INLINE_TOOLS) stored.toString() else null, result = if (call.name in INLINE_TOOLS) null else ToolStep.output(stored), millis = duration) else it })
        }
        val entry = ActionEntry(System.currentTimeMillis(), call.name, call.arguments, stored.toString(), !result.isError(), duration)
        scope.launch(shared.diskWrites) { actionLog.append(entry) }
        trace.tool(call, stored, duration)
        return result
    }

    private fun spokenResources(): Resources = Languages.resources(context, settings.current.language)

    private fun trimHistory() {
        if (history.size <= MAX_HISTORY) return
        while (history.size > MAX_HISTORY / 2) {
            history.removeAt(0)
            while (history.isNotEmpty() && history.first() !is ChatMessage.User) history.removeAt(0)
        }
    }

    private fun compact(message: ChatMessage): ChatMessage = when {
        message is ChatMessage.User && message.imagesJpeg.isNotEmpty() -> message.copy(text = message.text + "\n(${message.imagesJpeg.size} image(s) were attached earlier.)", imagesJpeg = emptyList())
        message is ChatMessage.Assistant && message.native.any { it.string("type") in THINKING_BLOCKS } ->
            message.copy(native = message.native.filterNot { it.string("type") in THINKING_BLOCKS })
        message !is ChatMessage.ToolResult -> message
        message.name in SCREEN_TOOLS && message.content.length > OLD_SCREEN_CHARS ->
            message.copy(content = """{"ok":true,"note":"older screen content dropped"}""", imageJpeg = null)
        message.imageJpeg != null -> message.copy(imageJpeg = null)
        else -> message
    }

    private fun errorDetail(e: Exception): String {
        val message = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
        val status = (e as? LlmException)?.status
        return if (status != null) "HTTP $status · $message" else message
    }

    private fun friendlyError(e: Exception): String = when {
        e is LlmException && e.status == 401 -> spokenResources().getString(R.string.error_backend_auth)
        e is LlmException && (e.status == 402 || QUOTA.containsMatchIn(e.reason)) -> spokenResources().getString(R.string.error_backend_credit)
        e is LlmException && e.status == 403 -> spokenResources().getString(R.string.error_backend_forbidden)
        e is LlmException && e.status == 429 && e.retryAfterSeconds != null && e.retryAfterSeconds >= 120 ->
            spokenResources().getString(R.string.error_backend_rate_limit_minutes, (e.retryAfterSeconds + 59) / 60)
        e is LlmException && e.status == 429 && e.retryAfterSeconds != null ->
            spokenResources().getString(R.string.error_backend_rate_limit_wait, e.retryAfterSeconds.coerceAtLeast(1))
        e is LlmException && e.status == 429 -> spokenResources().getString(R.string.error_backend_rate_limit)
        e is LlmException && CONTEXT_FULL.containsMatchIn(e.reason) -> spokenResources().getString(R.string.error_backend_context)
        e is LlmException && (e.status == 404 || e.status == 410) && MODEL_MISSING.containsMatchIn(e.reason) -> spokenResources().getString(R.string.error_backend_model)
        e is LlmException && (e.status == 404 || e.status == 410) -> spokenResources().getString(R.string.error_backend_not_found)
        e is LlmException && e.status == 413 -> spokenResources().getString(R.string.error_backend_too_large)
        e is LlmException && e.status == 400 -> spokenResources().getString(R.string.error_backend_bad_request)
        e is LlmException && (e.status ?: 0) >= 500 -> spokenResources().getString(R.string.error_backend_server)
        e is LlmException -> spokenResources().getString(R.string.error_backend)
        e is NotDelivered -> spokenResources().getString(
            when (e.failure) {
                null -> R.string.error_no_answer
                DeliveryFailure.OFFLINE -> R.string.error_not_delivered
                DeliveryFailure.UNREACHABLE -> R.string.error_unreachable
                DeliveryFailure.STALLED -> R.string.error_upload_stalled
            },
        )
        e is IOException -> spokenResources().getString(R.string.error_unreachable)
        else -> spokenResources().getString(R.string.error_generic)
    }

    private class TraceBuilder(val id: Long, val input: String, val source: TurnSource) {
        var contextBlock = ""
        var system = ""
        var backend = ""
        var offeredTools: List<String> = emptyList()
        var reply = ""
        var error: String? = null
        var setupMillis: Long? = null
        var endedEarly = false
        private val rounds = mutableListOf<Map<String, Any?>>()
        private val tools = mutableListOf<Map<String, Any?>>()

        fun round(index: Int, millis: Long, firstTextMillis: Long?, text: String, calls: List<ToolCall>, input: Int?, output: Int?) {
            rounds += mapOf(
                "round" to index, "millis" to millis, "first_text_millis" to firstTextMillis, "text" to text,
                "tool_calls" to calls.map { mapOf("id" to it.id, "name" to it.name, "arguments" to parseObject(it.arguments)) },
                "input_tokens" to input, "output_tokens" to output,
            )
        }

        fun tool(call: ToolCall, result: JsonObject, millis: Long) {
            tools += mapOf("name" to call.name, "arguments" to parseObject(call.arguments), "result" to result, "millis" to millis)
        }

        fun build(): JsonObject = jsonOf(
            "turn" to id, "source" to source.name, "input" to input, "backend" to backend, "offered_tools" to offeredTools,
            "system" to system, "context_block" to contextBlock, "rounds" to rounds, "tools" to tools, "reply" to reply, "error" to error,
            "setup_millis" to setupMillis, "ended_early" to endedEarly, "total_millis" to System.currentTimeMillis() - id,
        )
    }

    companion object {
        private val QUOTA = Regex("insufficient_quota|quota|billing|credit")
        private val CONTEXT_FULL = Regex("context_length|context length|context window|too many tokens|maximum context")
        private val MODEL_MISSING = Regex("model")
        fun sessionUser(chat: Chat): String = "marionette-${chat.id}" + if (chat.session > 0) "-${chat.session}" else ""

        private const val MAX_ROUNDS = 8
        private const val STREAM_UI_MILLIS = 50L
        private val SILENT_TOOLS = setOf("play_media", "call")
        private const val CANCELLED_RESULT = """{"ok":false,"error":"cancelled_by_user","message":"The user cancelled the turn. Do not run this again."}"""
        private const val CANCELLED_REPLY = "(cancelled)"
        private val REFUSALS = setOf("refusal", "content_filter")
        private val THINKING_BLOCKS = setOf("thinking", "redacted_thinking")
        private val HISTORY_REJECTED = setOf(400, 413)
        private const val LATE_NOTE_MILLIS = 600L
        private const val NOTE_POLL_MILLIS = 50L
        private const val DELIVERY_WAIT_MILLIS = 8_000L
        private val PARAGRAPH = Regex("\n\\s*\n")
        private val TAG_BLOCK = Regex("(?s)<([\\p{Lu}][\\p{Lu}_]{3,})>.*?</\\1>")
        private val TOOL_ECHO = Regex("(?m)^(\\[tool (call|result) id=[^\\]\n]*\\]|⚠️ [^\n]{1,80} failed: ).*\n?")
        private const val SILENT_REPLY = "NO_REPLY"
        private const val TURN_LEFT_NOTE = "closed: the app closed while your tools ran. If the task is not finished, finish it now. " +
            "Your reply reaches the user as a notification of this chat. Start it with ${AgentInbox.VOICE_TAG} when the user asked to be told out loud. With nothing to tell, reply only: $SILENT_REPLY"
        private const val TURN_CLOSED_NOTE = "closed: the app already showed or said the result. Reply only: $SILENT_REPLY"
        private val SILENT = Regex("""(^|\n)\s*$SILENT_REPLY\s*(?=\n|$)""")
        private const val DELIVERY_MILLIS = 60_000L
        private const val LEAVE_GRACE_MILLIS = 700L
        private const val NETWORK_POLL_MILLIS = 250L
        private const val LEFT_MILLIS = 60 * 60_000L
        private const val MAX_HISTORY = 40
        private const val OLD_SCREEN_CHARS = 1_500
        private val SCREEN_TOOLS = setOf("ui_read", "ui_act", "open_app", "open_url", "open_settings", "screen_capture")
        private const val PATCH_MILLIS = 4_000L
        private const val WARM_GAP_MILLIS = 4 * 60_000L
        private const val WARM_SESSION = "marionette-warm"
        private const val LINK_PAUSE_MILLIS = 10 * 60_000L
        private const val WARM_PROMPT = "Reply with only: ok"
        private const val QUIET_NOTE = "muted: the user is listening to the music or the call now, so the rest of this turn is shown on screen and not spoken"
    }
}

internal class Narration(
    private val speak: (String) -> Unit,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
    private val shown: Narration.() -> Unit = {},
) {
    private val text = StringBuilder()
    private var spoken = 0
    private val running = mutableSetOf<String>()
    private val seen = mutableSetOf<String>()
    private var startedAt = 0L
    private var last = ""
    @Volatile private var visible = ""

    @Synchronized
    fun reset() {
        text.clear()
        spoken = 0
        running.clear()
        seen.clear()
        last = ""
        visible = ""
    }

    fun append(delta: String) {
        val said = synchronized(this) {
            text.append(delta)
            val said = if (announcing()) flush() else null
            visible = text.substring(spoken)
            said
        }
        said?.let(::announce)
    }

    fun tool(id: String, running: Boolean) {
        val said = synchronized(this) {
            if (running) this.running += id else this.running -= id
            if (running && seen.add(id)) startedAt = clock()
            if (running && announcing()) flush() else null
        }
        said?.let(::announce)
    }

    fun unspoken(): String = visible

    private fun announcing(): Boolean = running.isNotEmpty() && clock() - startedAt < ANNOUNCE_MILLIS

    @Synchronized
    fun lastSpoken(): String = last

    @Synchronized
    fun withoutSpoken(reply: String): String {
        val said = text.substring(0, spoken).trim()
        val answer = reply.trim()
        return (if (said.isNotEmpty() && answer.startsWith(said)) answer.substring(said.length) else answer).trim()
    }

    private fun announce(said: String) {
        said.takeIf { it.isNotEmpty() }?.let(speak)
        shown()
    }

    private fun flush(): String? {
        val pending = text.substring(spoken)
        val end = (pending.length - 1 downTo 0).firstOrNull { i -> sentenceEnd(pending, i) } ?: return null
        spoken += end + 1
        visible = text.substring(spoken)
        return pending.substring(0, end + 1).trim().also { if (it.isNotEmpty()) last = it }
    }

    private fun sentenceEnd(text: String, i: Int): Boolean {
        if (text[i] !in SENTENCE_ENDS) return false
        if (i < text.lastIndex) return text[i + 1].isWhitespace()
        return !(text[i] == '.' && i > 0 && text[i - 1].isDigit())
    }

    private companion object {
        const val SENTENCE_ENDS = ".!?…"
        const val ANNOUNCE_MILLIS = 1_500L
    }
}
