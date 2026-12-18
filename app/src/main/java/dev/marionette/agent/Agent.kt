package dev.marionette.agent

import android.content.Context
import android.content.res.Resources
import dev.marionette.R
import dev.marionette.core.LinkSpeed
import dev.marionette.core.Logger
import dev.marionette.core.isJsonObject
import dev.marionette.core.jsonOf
import dev.marionette.core.parseObject
import dev.marionette.core.string
import dev.marionette.launch.Launcher
import dev.marionette.media.PlaybackHold
import dev.marionette.llm.BackendConfig
import dev.marionette.llm.BackendFactory
import dev.marionette.llm.ChatMessage
import dev.marionette.llm.DeviceIdentity
import dev.marionette.llm.LinkEvent
import dev.marionette.llm.LinkException
import dev.marionette.llm.LinkResult
import dev.marionette.llm.LlmException
import dev.marionette.llm.StreamCut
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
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
import kotlinx.coroutines.withTimeoutOrNull
import dev.marionette.llm.LlmReply
import kotlinx.coroutines.delay
import kotlinx.coroutines.selects.select
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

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
    private val notices: ChatNotices? = null,
) {
    private val history = mutableListOf<ChatMessage>()
    private var historyChat = ""
    private val lock = Mutex()
    private var current: Job? = null
    private var delivering: Job? = null
    @Volatile private var deliveredText: String? = null
    private val carried: MutableList<ChatMessage> = Collections.synchronizedList(mutableListOf())
    @Volatile private var carriedChat: String? = null
    @Volatile private var turnChat: String? = null
    @Volatile private var freshAfter: String? = null
    @Volatile private var linkPausedUntil = 0L
    @Volatile private var unsentResults: List<ChatMessage> = emptyList()
    private var toolsRan = false
    @Volatile private var affirmed: String? = null
    private var turnMessage: ChatMessage.User? = null
    private val contextDiff = ContextDiff()
    private var contextUser: String? = null
    @Volatile private var presync: Job? = null
    private val diskWrites = Dispatchers.IO.limitedParallelism(1)
    @Volatile private var lastRequest = 0L
    @Volatile private var running: Job? = null

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val courier = Courier()
    val delivery: StateFlow<Delivery> = courier.state

    fun submit(input: String, source: TurnSource, onReply: suspend (Turn) -> Unit = {}) {
        current?.cancel()
        current = scope.launch {
            val turn = run(input, source)
            onReply(turn)
        }
    }

    fun cancel() {
        current?.cancel()
        running?.cancel()
    }

    fun warmUp() {
        val s = settings.current
        val now = System.currentTimeMillis()
        if (s.provider == Provider.OPENCLAW && s.isBackendConfigured && !lock.isLocked) presyncThinking(s)
        if (!s.warmOnWake || !s.isBackendConfigured || now - lastRequest < WARM_GAP_MILLIS) return
        if (LinkSpeed.slow(context)) {
            Logger.i("Warm-up skipped: slow link (${LinkSpeed.uploadKbps?.toInt()} kbit/s up)")
            return
        }
        val previous = lastRequest
        lastRequest = now
        val freshChat = startsNewChat(TurnSource.VOICE, s)
        val config = if (freshChat) s.backendFor(null, null) else backendConfig(s, conversation.current.value)
        val session = if (freshChat || conversation.current.value.turns.isEmpty()) "$WARM_SESSION-$now" else "$WARM_SESSION-${java.time.LocalDate.now()}"
        scope.launch(Dispatchers.IO) {
            try {
                val backend = BackendFactory.create(config, sessionUser = session)
                backend.complete(prompt.build(s), listOf(ChatMessage.User(WARM_PROMPT)), registry.specs(s.offTools(typed = false)))
                Logger.i("Warm-up done in ${System.currentTimeMillis() - now} ms")
            } catch (e: Exception) {
                if (lastRequest == now) lastRequest = previous
                if (e is CancellationException) throw e
                Logger.w("Warm-up failed", e)
            }
        }
    }

    fun resetSession() {
        conversation.newChat()
    }

    fun deleteChat(id: String) {
        if (turnChat == id && running != null) cancel()
        conversation.delete(id)
    }

    fun clearChat(id: String) {
        if (conversation.current.value.id == id) cancel()
        synchronized(carried) { if (carriedChat == id) carried.clear() }
        conversation.clear(id)
    }


    private fun startsNewChat(source: TurnSource, s: AppSettings): Boolean {
        val chat = conversation.current.value
        if (chat.turns.isNotEmpty() && freshAfter == chat.id) return true
        return source != TurnSource.TEXT && chat.turns.isNotEmpty() && !chat.pinned &&
            s.conversationExpired(System.currentTimeMillis() - chat.updated)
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

    suspend fun run(input: String, source: TurnSource, onProgress: (String) -> Unit = {}, onQuiet: () -> Unit = {}): Turn = lock.withLock {
        coroutineScope {
            running = coroutineContext[Job]
            try {
                turn(input, source, onProgress, onQuiet)
            } finally {
                running = null
            }
        }
    }

    private suspend fun turn(input: String, source: TurnSource, onProgress: (String) -> Unit, onQuiet: () -> Unit): Turn {
        val id = System.currentTimeMillis()
        if (startsNewChat(source, settings.current)) conversation.newChat()
        freshAfter = null
        syncHistory(conversation.current.value)
        turnChat = conversation.current.value.id
        val attached = Attachments.take()
        conversation.start(Turn(id, input, source, attachments = attached.map { it.label }))
        _busy.value = true
        val trace = TraceBuilder(id, input, source)
        try {
            unsentResults = emptyList()
            toolsRan = false
            turnMessage = null
            contextUser = null
            MarionetteAccessibilityService.instance?.forgetScreen()
            delivering?.let { withTimeoutOrNull(DELIVERY_WAIT_MILLIS) { it.join() } }
            val result = loop(id, input, source, trace, onProgress, onQuiet, attached)
            conversation.update(id) { turn ->
                val steps = if (result.spoken) turn.steps.filterNot { it is Note && it.text == result.text } else turn.steps
                turn.copy(reply = result.text, status = TurnStatus.ANSWERED, replySpoken = result.spoken, steps = steps)
            }
            trace.reply = result.text
            trace.endedEarly = result.spoken
            turnMessage?.let(contextDiff::sent)
        } catch (e: Exception) {
            if (e is CancellationException || !currentCoroutineContext().isActive) {
                if (settings.current.provider.isAgent) carry(unsentResults)
                closeOpenCalls()
                settleHistory()
                conversation.update(id) { it.copy(status = TurnStatus.CANCELLED) }
                trace.error = "cancelled"
                contextUser?.let(contextDiff::forget)
                throw e
            }
            Logger.w("Turn failed", e)
            closeOpenCalls()
            settleHistory()
            val message = if (toolsRan && e is IOException) spokenResources().getString(R.string.error_not_finished) else friendlyError(e)
            if (settings.current.provider.isAgent) carry(unsentResults)
            conversation.update(id) { it.copy(reply = message, status = TurnStatus.FAILED, error = errorDetail(e), undelivered = e is NotDelivered && !toolsRan) }
            trace.error = e.message ?: e.javaClass.simpleName
            trace.reply = message
            contextUser?.let(contextDiff::forget)
        } finally {
            courier.idle()
            _busy.value = false
            val built = trace.build()
            scope.launch(diskWrites) { runCatching { traces.write(id, built) } }
        }
        val owner = chatOf(id)
        val finished = owner?.turns?.firstOrNull { it.id == id }
        if (owner != null && finished != null) notices?.finished(owner, finished)
        return finished ?: Turn(id, input, source, reply = trace.reply, status = if (trace.error == null) TurnStatus.ANSWERED else TurnStatus.FAILED)
    }

    private fun chatOf(turnId: Long): Chat? = (listOf(conversation.current.value) + conversation.chats.value).firstOrNull { chat -> chat.turns.any { it.id == turnId } }

    private class Reply(val text: String, val spoken: Boolean = false)

    private suspend fun loop(id: Long, input: String, source: TurnSource, trace: TraceBuilder, onProgress: (String) -> Unit, onQuiet: () -> Unit, attached: List<PendingAttachment>): Reply {
        val s = settings.current
        val chat = conversation.current.value
        val config = backendConfig(s, chat)
        trace.backend = s.provider.name + " " + listOf(config.model, config.agentModel, config.thinking?.id.orEmpty()).filter { it.isNotBlank() }.joinToString(" · ")
        val statsModel = if (s.provider.isAgent) config.agentModel else config.model
        val user = sessionUser(chat)
        val backend = BackendFactory.create(config, sessionUser = user)
        val toolContext = ToolContext(context, device, launcher, s, playback)
        val specs = registry.specs(s.offTools(source == TurnSource.TEXT), typed = source == TurnSource.TEXT)
        trace.offeredTools = specs.map { it.name }
        val pending = mutableListOf<ChatMessage>()
        synchronized(carried) {
            if (s.provider.isAgent && carriedChat == chat.id) pending += carried
            carried.clear()
        }
        unsentResults = pending.filterIsInstance<ChatMessage.ToolResult>()
        val outgoing = { if (s.provider.isAgent) pending.toList() else history.toList() }
        val said = Collections.synchronizedSet(mutableSetOf<String>())
        val roundNotes = Collections.synchronizedList(mutableListOf<String>())
        val serverNotes = Collections.synchronizedSet(mutableSetOf<String>())
        var quiet = false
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
                conversation.update(id) { it.copy(steps = it.steps + Note(text)) }
                if (!quiet) onProgress(text)
            }
        }
        val narration = Narration(progress) { conversation.update(id) { it.copy(reply = unspoken()) } }
        val linkEvent = { event: LinkEvent ->
            when (event) {
                is LinkEvent.Progress -> {
                    val text = withoutSilent(event.text)
                    if (text.isNotEmpty() && !staleDelivery(text)) {
                        serverNotes += text.trim()
                        progress(text)
                    }
                }
                is LinkEvent.Tool -> if (registry[event.name] == null) {
                    showAgentTool(id, event)
                    narration.tool(event.id, running = !event.done && !event.failed)
                }
            }
        }
        var watcher: Job? = null
        val contextBlock = try {
            coroutineScope {
                val block = async(Dispatchers.Default) {
                    val phone = if (s.sendContext) ContextBlock.render(device.snapshot(s.contextFields, s.language), s.contextFields) else ""
                    listOf(ContextBlock.input(source), phone).filter { it.isNotBlank() }.joinToString("\n")
                }
                launch {
                    if (s.provider == Provider.OPENCLAW) {
                        presync?.join()
                        syncSessionThinking(s, conversation.current.value.takeIf { it.id == chat.id } ?: chat, config.thinking, user)
                    }
                    if (s.liveProgress) watcher = watchProgress(s, user, linkEvent)
                }
                block.await()
            }
        } catch (e: Throwable) {
            watcher?.cancel()
            throw e
        }
        contextUser = user
        val sentBlock = if (s.sendContext) contextDiff.block(user, contextBlock, if (s.provider.isAgent) null else history) else contextBlock
        val message = ChatMessage.User(SystemPrompt.withContext(Attachments.prompt(input, attached), sentBlock), attached.mapNotNull { it.jpeg })
        pending += message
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
                val started = System.currentTimeMillis()
                lastRequest = started
                val streamed = StringBuilder()
                narration.reset()
                var firstText: Long? = null
                var shownAt = 0L
                var trailing: Job? = null
                val showReply = { conversation.update(id) { it.copy(reply = narration.unspoken()) } }
                val request: suspend (Upload) -> LlmReply = { upload ->
                    try {
                        backend.complete(system, outgoing(), specs, onAccepted = { delivered(upload) }, onUpload = upload::progress) { delta ->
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
                        showReply()
                    }
                }
                val reply = try {
                    courier.send(request)
                } catch (e: LlmException) {
                    val kept = history.toList()
                    if (e.status !in HISTORY_REJECTED || s.provider.isAgent || !dropOlderHistory()) throw e
                    Logger.w("Backend rejected the history (HTTP ${e.status}), retrying with this turn only", e)
                    streamed.clear()
                    narration.reset()
                    try {
                        courier.send(request)
                    } catch (retry: Exception) {
                        history.clear()
                        history += kept
                        throw retry
                    }
                } catch (e: StreamCut) {
                    if (s.provider.isAgent) throw e
                    Logger.w("Reply stream cut, asking again", e)
                    streamed.clear()
                    narration.reset()
                    conversation.update(id) { it.copy(reply = "") }
                    courier.send(request)
                }
                val elapsed = System.currentTimeMillis() - started
                trace.round(round, elapsed, firstText, reply.text, reply.toolCalls, reply.usage?.inputTokens, reply.usage?.outputTokens)
                scope.launch(diskWrites) { modelStats.record(s.provider.name, statsModel, config.thinking?.id.orEmpty(), elapsed, reply.usage?.inputTokens, reply.usage?.outputTokens) }
                if (reply.toolCalls.isEmpty() && reply.text.isBlank() && !toolsRan) {
                    throw LlmException(null, if (reply.stopReason in REFUSALS) "The model refused to answer" else "The model returned an empty reply (${reply.stopReason ?: "no reason"})")
                }
                val assistant = ChatMessage.Assistant(reply.text, reply.toolCalls, reply.native)
                history += assistant
                pending.clear()
                if (reply.toolCalls.isEmpty()) return Reply(withoutNotes(withoutSilent(narration.withoutSpoken(reply.text)), said))
                if (!s.provider.isAgent) pending += assistant
                withoutSilent(narration.withoutSpoken(reply.text)).takeIf { it.isNotEmpty() }?.let(progress)
                conversation.update(id) { it.copy(reply = "") }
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
                    executed[index] = result
                    val message = ChatMessage.ToolResult(call.id, call.name, result.withoutImage().toString(), result.imageJpeg())
                    history += message
                    pending += message
                    toolsRan = true
                    unsentResults = pending.filterIsInstance<ChatMessage.ToolResult>()
                }
                val results = reply.toolCalls.mapIndexed { index, call -> call to executed[index]!! }
                val outcomes = results.map { (call, result) -> outcome(call, result) }
                val reset = results.any { (call, result) -> call.name == NewConversationTool.NAME && !result.isError() }
                if (reset) freshAfter = chat.id
                val inline = results.all { (call, _) -> call.name in TEXT_INLINE_TOOLS }
                if (Outcome.OTHER !in outcomes && (source != TurnSource.TEXT || inline)) {
                    val anyDone = Outcome.DONE in outcomes
                    if (anyDone && roundNotes.isEmpty() && s.provider.isAgent && watcher != null) withTimeoutOrNull(LATE_NOTE_MILLIS) { while (roundNotes.isEmpty()) delay(NOTE_POLL_MILLIS) }
                    val notes = when {
                        !anyDone -> ""
                        source == TurnSource.TEXT && inline -> withoutSilent(narration.withoutSpoken(reply.text)).split(PARAGRAPH).dropWhile { it.trim() in serverNotes }.joinToString("\n\n").trim()
                        else -> roundNotes.joinToString(" ").trim()
                    }
                    val needsText = results.zip(outcomes).any { (pair, o) -> o == Outcome.DONE && registry[pair.first.name]?.endsTurnOnlyWithText == true }
                    val res = spokenResources()
                    val extra = when {
                        Outcome.UNLOCK in outcomes -> res.getString(R.string.voice_unlock_to_continue)
                        Outcome.NO_ANSWER in outcomes -> res.getString(R.string.voice_no_answer)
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
                            }.takeIf { null !in it }?.filterNotNull()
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
            }
            lastRequest = System.currentTimeMillis()
            val finalTools = if (s.provider.isAgent) emptyList() else specs
            val final = courier.send { upload -> backend.complete(system, outgoing(), finalTools, noTools = true, onAccepted = { delivered(upload) }, onUpload = upload::progress) }
            history += ChatMessage.Assistant(final.text)
            return Reply(withoutSilent(final.text))
        } finally {
            watcher?.cancel()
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

    private fun carry(results: List<ChatMessage>, chatId: String? = turnChat) {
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
            history += ChatMessage.Assistant(spoken)
            return
        }
        val chatId = turnChat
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

    private fun showAgentTool(id: Long, event: LinkEvent.Tool) {
        val status = when {
            event.failed -> StepStatus.FAILED
            event.done -> StepStatus.DONE
            else -> StepStatus.RUNNING
        }
        conversation.update(id) { turn ->
            val known = turn.steps.any { it is ToolStep && it.callId == event.id }
            val steps = if (known) {
                turn.steps.map { if (it is ToolStep && it.callId == event.id) it.copy(status = status) else it }
            } else {
                turn.steps + ToolStep(event.id, event.name, event.summary, status)
            }
            turn.copy(steps = steps)
        }
    }

    private fun presyncThinking(s: AppSettings) {
        if (presync?.isActive == true) return
        if (startsNewChat(TurnSource.VOICE, s)) conversation.newChat()
        val chat = conversation.current.value
        val thinking = backendConfig(s, chat).thinking
        if (thinking?.id.orEmpty() == chat.sessionThinking) return
        presync = scope.launch(Dispatchers.IO) { syncSessionThinking(s, chat, thinking, sessionUser(chat)) }
    }

    private suspend fun syncSessionThinking(s: AppSettings, chat: Chat, thinking: Thinking?, user: String) {
        val wanted = thinking?.id.orEmpty()
        if (wanted == chat.sessionThinking || !s.liveProgress || System.currentTimeMillis() < linkPausedUntil) return
        val identity = DeviceIdentity.parse(s.gatewayDeviceKey) ?: return
        val result = withTimeoutOrNull(PATCH_MILLIS) {
            OpenClawLink.setThinking(s.baseUrl, identity, s.gatewayDeviceToken, user, OpenClawGateway.agentName(s.model), thinking)
        }
        if (result is LinkResult.Paired) conversation.setSessionThinking(chat.id, wanted) else Logger.w("Thinking not applied: $result")
    }

    private fun watchProgress(s: AppSettings, user: String, onEvent: (LinkEvent) -> Unit): Job? {
        if (System.currentTimeMillis() < linkPausedUntil) return null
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
                if (result is LinkResult.TokenOutdated || result is LinkResult.PairingRequired) linkPausedUntil = System.currentTimeMillis() + LINK_PAUSE_MILLIS
            }
        }
    }

    private suspend fun executeTool(id: Long, call: ToolCall, ctx: ToolContext, source: TurnSource, trace: TraceBuilder): JsonObject {
        val tool = registry[call.name]
        val typed = source == TurnSource.TEXT
        if (tool != null && (call.name in ctx.settings.offTools(typed) || (tool.textOnly && !typed))) {
            Logger.w("Model called ${call.name}, which is off for this turn")
            return ToolResults.error("tool_disabled", "The user turned off ${call.name} for this kind of chat. Do not call it again.")
        }
        if (!isJsonObject(call.arguments)) {
            Logger.w("Tool ${call.name} got invalid arguments: ${call.arguments.take(200)}")
            return ToolResults.error("invalid_arguments", "The arguments were not a complete JSON object (the reply may have been cut). Call the tool again with valid arguments.")
        }
        val requested = parseObject(call.arguments)
        conversation.update(id) { it.copy(steps = it.steps + ToolStep(call.id, call.name, tool?.summary(requested) ?: call.name, StepStatus.RUNNING)) }
        val started = System.currentTimeMillis()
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
                        val notice = if (source == TurnSource.VOICE) null else notices?.needsAnswer(chatOf(id) ?: conversation.current.value, question)
                        try {
                            confirmations.confirm(call.name, question, viaVoice = source == TurnSource.VOICE)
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
                        answer.unanswered -> ToolResults.error("no_answer", "Not done: the user gave no clear answer to the confirmation. Do not call it again, in this turn or later, unless the user asks for it again.")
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
            turn.copy(steps = turn.steps.map { if (it is ToolStep && it.callId == call.id) it.copy(status = status, detail = if (call.name in INLINE_TOOLS) stored.toString() else null) else it })
        }
        val entry = ActionEntry(System.currentTimeMillis(), call.name, call.arguments, stored.toString(), !result.isError(), duration)
        scope.launch(diskWrites) { actionLog.append(entry) }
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
        e is LlmException && (e.status == 401 || e.status == 403) -> spokenResources().getString(R.string.error_backend_auth)
        e is LlmException && e.status == 429 && e.retryAfterSeconds != null ->
            spokenResources().getString(R.string.error_backend_rate_limit_wait, e.retryAfterSeconds.coerceAtLeast(1))
        e is LlmException && e.status == 429 -> spokenResources().getString(R.string.error_backend_rate_limit)
        e is LlmException -> spokenResources().getString(R.string.error_backend)
        e is NotDelivered && e.cause is NotAccepted -> spokenResources().getString(R.string.error_no_answer)
        e is NotDelivered -> spokenResources().getString(R.string.error_not_delivered)
        e is IOException -> spokenResources().getString(R.string.error_network_cut)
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
        private const val TURN_CLOSED_NOTE = "closed: the app already showed or said the result. Reply only: $SILENT_REPLY"
        private val SILENT = Regex("""(^|\n)\s*$SILENT_REPLY\s*(?=\n|$)""")
        private const val DELIVERY_MILLIS = 60_000L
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

internal class Narration(private val speak: (String) -> Unit, private val shown: Narration.() -> Unit = {}) {
    private val text = StringBuilder()
    private var spoken = 0
    private val running = mutableSetOf<String>()
    @Volatile private var visible = ""

    @Synchronized
    fun reset() {
        text.clear()
        spoken = 0
        running.clear()
        visible = ""
    }

    fun append(delta: String) {
        val said = synchronized(this) {
            text.append(delta)
            val said = if (running.isNotEmpty()) flush() else null
            visible = text.substring(spoken)
            said
        }
        said?.let(::announce)
    }

    fun tool(id: String, running: Boolean) {
        val said = synchronized(this) {
            if (running) this.running += id else this.running -= id
            if (running) flush() else null
        }
        said?.let(::announce)
    }

    fun unspoken(): String = visible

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
        return pending.substring(0, end + 1).trim()
    }

    private fun sentenceEnd(text: String, i: Int): Boolean {
        if (text[i] !in SENTENCE_ENDS) return false
        if (i < text.lastIndex) return text[i + 1].isWhitespace()
        return !(text[i] == '.' && i > 0 && text[i - 1].isDigit())
    }

    private companion object {
        const val SENTENCE_ENDS = ".!?…"
    }
}
