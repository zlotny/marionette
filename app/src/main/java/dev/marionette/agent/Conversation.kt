package dev.marionette.agent

import dev.marionette.core.AppJson
import dev.marionette.core.Logger
import dev.marionette.core.string
import dev.marionette.ui.activity.ActionText
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

@Serializable
enum class TurnSource { TEXT, VOICE, DEBUG, AGENT }

@Serializable
enum class TurnStatus { THINKING, WAITING, ANSWERED, FAILED, CANCELLED }

enum class StopReason { USER, VOICE, CLOSED, EXPIRED }

private fun Turn.settled(): Turn =
    if (status == TurnStatus.THINKING || status == TurnStatus.ANSWERED) this else cut()

fun Turn.cut(): Turn = copy(steps = steps.map { if (it is ToolStep && it.status == StepStatus.RUNNING) it.copy(status = StepStatus.CUT) else it })

fun Turn.reloaded(now: Long): Turn {
    if (status != TurnStatus.THINKING && status != TurnStatus.WAITING) return this
    val from = if (status == TurnStatus.WAITING) since else id
    val lost = !sent && attachments.isNotEmpty()
    return when {
        lost || (status == TurnStatus.THINKING && tries >= TurnQueue.MAX_RESTARTS) || (input.isBlank() && attachments.isEmpty()) -> copy(status = TurnStatus.CANCELLED, stopReason = StopReason.CLOSED)
        now - from > TurnQueue.WINDOW_MILLIS -> copy(status = TurnStatus.CANCELLED, stopReason = if (status == TurnStatus.WAITING) StopReason.EXPIRED else StopReason.CLOSED)
        else -> copy(status = TurnStatus.WAITING, since = from, reply = "", undelivered = false, tries = if (status == TurnStatus.THINKING) tries + 1 else tries)
    }.cut()
}

@Serializable
enum class StepStatus { RUNNING, DONE, FAILED, DECLINED, CUT }

@Serializable
sealed interface TurnStep

@Serializable
data class Note(val text: String) : TurnStep

@Serializable
data class ToolStep(
    val callId: String,
    val tool: String,
    val summary: String,
    val status: StepStatus,
    val detail: String? = null,
    val args: String? = null,
    val result: String? = null,
    val at: Long = 0,
    val millis: Long? = null,
    val exitCode: Int? = null,
) : TurnStep {
    fun ended(status: StepStatus, exitCode: Int? = this.exitCode): ToolStep =
        copy(status = if (status == StepStatus.FAILED && exitCode != null) StepStatus.DONE else status, exitCode = exitCode)

    companion object {
        private const val MAX_CHARS = 2_000

        fun input(args: JsonObject): String? = clip(args.string("command") ?: ActionText.readable(args))

        fun output(result: JsonObject): String? = clip(ActionText.readable(result, setOf("ok")))

        fun clip(text: String): String? = text.trim().ifEmpty { null }?.let { if (it.length > MAX_CHARS) it.take(MAX_CHARS) + "…" else it }
    }
}

fun List<TurnStep>.withNote(text: String): List<TurnStep> {
    val at = indexOfLast { it !is ToolStep || it.status != StepStatus.RUNNING } + 1
    return take(at) + Note(text) + drop(at)
}

@Serializable
data class Turn(
    val id: Long,
    val input: String,
    val source: TurnSource,
    val steps: List<TurnStep> = emptyList(),
    val reply: String = "",
    val status: TurnStatus = TurnStatus.THINKING,
    val error: String? = null,
    val quiet: Boolean = false,
    val ended: Boolean = false,
    val undelivered: Boolean = false,
    val failure: DeliveryFailure? = null,
    val replySpoken: Boolean = false,
    val attachments: List<String> = emptyList(),
    val stopReason: StopReason? = null,
    val sent: Boolean = false,
    val sentAt: Long = 0,
    val sentTail: String = "",
    val run: String? = null,
    val runs: List<String> = emptyList(),
    val since: Long = 0,
    val tries: Int = 0,
) {
    val answerable: Boolean get() = sent || attachments.isEmpty()
}

@Serializable
data class Chat(
    val id: String,
    val title: String = "",
    val created: Long = System.currentTimeMillis(),
    val updated: Long = created,
    val archived: Boolean = false,
    val model: String? = null,
    val thinking: String? = null,
    val overrideProvider: String? = null,
    val sessionThinking: String = "",
    val turns: List<Turn> = emptyList(),
    val pinned: Boolean = false,
    val session: Int = 0,
    val wasVoice: Boolean = false,
    val seen: Long = System.currentTimeMillis(),
    val news: Boolean = false,
) {
    val voice: Boolean get() = turns.firstOrNull()?.let { it.source == TurnSource.VOICE } ?: wasVoice

    val unread: Boolean get() = news || turns.lastOrNull()?.let { it.source == TurnSource.AGENT && it.id > seen } == true

    fun matches(query: String): Boolean = query.isBlank() ||
        title.contains(query, ignoreCase = true) ||
        turns.any { it.input.contains(query, ignoreCase = true) || it.reply.contains(query, ignoreCase = true) }
}

class Conversation(
    private val directory: File? = null,
    private val scope: CoroutineScope? = null,
    private val resumes: (idleMillis: Long) -> Boolean = { false },
) {
    var onFirstAnswer: (Chat) -> Unit = {}

    private val _chats = MutableStateFlow<List<Chat>>(emptyList())
    val chats: StateFlow<List<Chat>> = _chats.asStateFlow()

    private val _current = MutableStateFlow(Chat(newId()))
    val current: StateFlow<Chat> = _current.asStateFlow()

    private val _turns = MutableStateFlow<List<Turn>>(emptyList())
    val turns: StateFlow<List<Turn>> = _turns.asStateFlow()

    private val io = Mutex()
    private var ready = false
    private var pendingOpen: String? = null

    init {
        directory?.mkdirs()
        scope?.launch(Dispatchers.IO) { load() }
    }

    fun start(turn: Turn) = edit { chat ->
        chat.copy(title = chat.title.ifBlank { titleFrom(turn.input) }, turns = chat.turns + turn, updated = System.currentTimeMillis())
    }

    fun update(id: Long, transform: (Turn) -> Turn) {
        updateLocked(id, transform)?.let(onFirstAnswer)
    }

    @Synchronized
    private fun updateLocked(id: Long, transform: (Turn) -> Turn): Chat? {
        var answered: Chat? = null
        var worked = false
        val apply = { chat: Chat ->
            val old = chat.turns.firstOrNull { it.id == id }
            val before = old?.status
            val turns = chat.turns.map { turn -> if (turn.id == id) transform(turn).settled() else turn }
            val new = turns.firstOrNull { it.id == id }
            val after = new?.status
            worked = old != null && new != null && (old.sent != new.sent || old.run != new.run || old.steps.progress() != new.steps.progress())
            val settledNow = before == TurnStatus.THINKING && after != null && after != TurnStatus.THINKING
            chat.copy(
                turns = turns,
                updated = if (settledNow) System.currentTimeMillis() else chat.updated,
                news = chat.news || (settledNow && after == TurnStatus.ANSWERED && new.reply.isNotBlank() && chat.id != _current.value.id),
            ).also { next ->
                val first = next.turns.singleOrNull()
                if (first != null && first.id == id && settledNow && first.status == TurnStatus.ANSWERED && next.title == titleFrom(first.input)) answered = next
            }
        }
        val persist = { chat: Chat -> worked || chat.turns.any { it.id == id && it.status != TurnStatus.THINKING } }
        if (_current.value.turns.any { it.id == id }) {
            edit(persist = persist, transform = apply)
        } else {
            _chats.value.firstOrNull { chat -> chat.turns.any { it.id == id } }?.let { change(it.id, persist, apply) }
        }
        return answered
    }

    private fun List<TurnStep>.progress(): List<Pair<String, StepStatus>> = filterIsInstance<ToolStep>().map { it.callId to it.status }

    fun waiting(): List<Pair<Chat, Turn>> = (listOf(_current.value) + _chats.value).distinctBy { it.id }
        .flatMap { chat -> chat.turns.filter { it.status == TurnStatus.WAITING }.map { chat to it } }
        .sortedBy { it.second.id }

    fun of(chatId: String): Chat? = _current.value.takeIf { it.id == chatId } ?: _chats.value.firstOrNull { it.id == chatId }

    fun owner(turnId: Long): Chat? = (listOf(_current.value) + _chats.value).firstOrNull { chat -> chat.turns.any { it.id == turnId } }

    private var lastId = 0L

    @Synchronized
    fun nextId(): Long = maxOf(System.currentTimeMillis(), lastId + 1).also { lastId = it }

    fun drop(turnId: Long) {
        val owner = owner(turnId) ?: return
        change(owner.id) { chat -> chat.copy(turns = chat.turns.filterNot { it.id == turnId }) }
    }

    @Synchronized
    fun receive(chatId: String, session: Int, turn: Turn) {
        if (synchronized(deleted) { chatId in deleted }) return
        val known = _current.value.id == chatId || _chats.value.any { it.id == chatId }
        if (known) {
            change(chatId) { it.copy(turns = it.turns + turn, updated = System.currentTimeMillis(), archived = false) }
            return
        }
        val chat = Chat(chatId, title = titleFrom(turn.reply), session = session, turns = listOf(turn))
        _chats.update { list -> (list + chat).sortedByDescending { it.updated } }
        save(chat)
    }

    fun newChat() {
        if (_current.value.turns.isEmpty()) return
        select(Chat(newId()))
    }

    @Synchronized
    fun open(id: String) {
        if (id == _current.value.id) return
        val chat = _chats.value.firstOrNull { it.id == id }
        if (chat == null) {
            if (!ready) pendingOpen = id
            return
        }
        select(chat)
        if (chat.unread) edit { it.copy(seen = System.currentTimeMillis(), news = false) }
    }

    fun rename(id: String, title: String) = change(id) { it.copy(title = title.trim()) }

    fun archive(id: String, archived: Boolean) {
        change(id) { it.copy(archived = archived) }
        if (archived && id == _current.value.id) select(Chat(newId()))
    }

    fun setOverrides(provider: String, model: String?, thinking: String?) = edit {
        it.copy(model = model, thinking = thinking, overrideProvider = provider.takeIf { model != null || thinking != null })
    }

    fun pin(id: String, pinned: Boolean) = change(id) { it.copy(pinned = pinned) }

    @Synchronized
    fun clear(id: String) {
        val chat = if (id == _current.value.id) _current.value else _chats.value.firstOrNull { it.id == id } ?: return
        if (chat.turns.isEmpty()) return
        val cleared = chat.copy(turns = emptyList(), session = chat.session + 1, sessionThinking = "", wasVoice = chat.voice, updated = System.currentTimeMillis())
        if (id == _current.value.id) select(cleared)
        _chats.update { list -> (list.filterNot { it.id == id } + cleared).sortedByDescending { it.updated } }
        save(cleared)
    }

    fun setSessionThinking(id: String, thinking: String) = change(id) { it.copy(sessionThinking = thinking) }

    private val deletedFile = directory?.parentFile?.let { File(it, "deleted-chats.txt") }
    private val deleted: MutableSet<String> by lazy {
        deletedFile?.takeIf { it.exists() }?.let { file -> runCatching { file.readLines().filter { it.isNotBlank() } }.getOrNull() }.orEmpty().toMutableSet()
    }

    fun delete(id: String) {
        synchronized(deleted) {
            deleted += id
            val kept = deleted.toList().takeLast(DELETED_LIMIT)
            deletedFile?.let { file -> scope?.launch(Dispatchers.IO) { runCatching { file.writeText(kept.joinToString("\n")) } } }
        }
        _chats.update { list -> list.filterNot { it.id == id } }
        if (id == _current.value.id) select(Chat(newId()), keepOutgoing = false)
        directory?.let { dir -> scope?.launch(Dispatchers.IO) { io.withLock { File(dir, "$id.json").delete() } } }
    }

    fun deleteArchived() = _chats.value.filter { it.archived }.forEach { delete(it.id) }

    @Synchronized
    private fun select(chat: Chat, keepOutgoing: Boolean = true) {
        val current = _current.value
        val outgoing = if (current.unread) current.copy(seen = System.currentTimeMillis(), news = false) else current
        if (keepOutgoing && outgoing.id != chat.id && outgoing.turns.isNotEmpty()) {
            _chats.update { list -> (list.filterNot { it.id == outgoing.id } + outgoing).sortedByDescending { it.updated } }
            if (current.unread) save(outgoing)
        }
        _current.value = chat
        _turns.value = chat.turns
    }

    @Synchronized
    private fun change(id: String, persist: (Chat) -> Boolean = { true }, transform: (Chat) -> Chat) {
        if (id == _current.value.id) {
            edit(persist, transform)
            return
        }
        val changed = _chats.value.firstOrNull { it.id == id }?.let(transform) ?: return
        _chats.update { list -> list.map { if (it.id == id) changed else it } }
        if (persist(changed)) save(changed)
    }

    @Synchronized
    private fun edit(persist: (Chat) -> Boolean = { true }, transform: (Chat) -> Chat) {
        val next = _current.updateAndGet(transform)
        _turns.value = _current.value.turns
        if (next.turns.isEmpty()) return
        val settled = persist(next)
        if (!settled && _chats.value.any { it.id == next.id }) return
        _chats.update { list -> (list.filterNot { it.id == next.id } + next).sortedByDescending { it.updated } }
        if (settled) save(next)
    }

    private fun save(chat: Chat) {
        val dir = directory ?: return
        scope?.launch(Dispatchers.IO) {
            io.withLock {
                val latest = _chats.value.firstOrNull { it.id == chat.id } ?: return@withLock
                runCatching {
                    val temp = File(dir, "${chat.id}.json.tmp")
                    temp.writeText(AppJson.encodeToString(Chat.serializer(), latest))
                    if (!temp.renameTo(File(dir, "${chat.id}.json"))) error("rename failed")
                }.onFailure { Logger.w("Chat save failed", it) }
            }
        }
    }

    private suspend fun load() {
        val dir = directory ?: return
        val loaded = io.withLock {
            dir.listFiles { file -> file.extension == "json" }.orEmpty().mapNotNull { file ->
                runCatching { AppJson.decodeFromString(Chat.serializer(), file.readText()) }
                    .onFailure { Logger.w("Chat load failed: ${file.name}", it) }
                    .getOrNull()
                    ?.let { chat -> chat.copy(turns = chat.turns.map { it.reloaded(System.currentTimeMillis()) }) }
            }
        }
        _chats.update { current -> (current + loaded.filterNot { chat -> current.any { it.id == chat.id } }).sortedByDescending { it.updated } }
        synchronized(this) {
            ready = true
            pendingOpen?.let { id ->
                pendingOpen = null
                _chats.value.firstOrNull { it.id == id }?.let {
                    select(it)
                    return
                }
            }
            if (_current.value.turns.isNotEmpty()) return
            _chats.value.firstOrNull { !it.archived }?.takeIf { resumes(System.currentTimeMillis() - it.updated) }?.let(::select)
        }
    }

    companion object {
        private const val TITLE_LENGTH = 48
        private const val DELETED_LIMIT = 200

        fun newId(): String = UUID.randomUUID().toString()

        fun titleFrom(input: String): String {
            val line = input.trim().lineSequence().firstOrNull().orEmpty()
            return if (line.length <= TITLE_LENGTH) line else line.take(TITLE_LENGTH).substringBeforeLast(' ').ifBlank { line.take(TITLE_LENGTH) } + "…"
        }
    }
}
