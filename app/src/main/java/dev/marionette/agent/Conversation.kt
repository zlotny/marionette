package dev.marionette.agent

import dev.marionette.core.AppJson
import dev.marionette.core.Logger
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

@Serializable
enum class TurnSource { TEXT, VOICE, DEBUG, AGENT }

@Serializable
enum class TurnStatus { THINKING, ANSWERED, FAILED, CANCELLED }

private fun Turn.settled(): Turn =
    if (status != TurnStatus.CANCELLED && status != TurnStatus.FAILED) this
    else copy(steps = steps.map { if (it is ToolStep && it.status == StepStatus.RUNNING) it.copy(status = StepStatus.FAILED) else it })

@Serializable
enum class StepStatus { RUNNING, DONE, FAILED, DECLINED }

@Serializable
sealed interface TurnStep

@Serializable
data class Note(val text: String) : TurnStep

@Serializable
data class ToolStep(val callId: String, val tool: String, val summary: String, val status: StepStatus, val detail: String? = null) : TurnStep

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
    val undelivered: Boolean = false,
    val replySpoken: Boolean = false,
    val attachments: List<String> = emptyList(),
)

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
) {
    val voice: Boolean get() = turns.firstOrNull()?.let { it.source == TurnSource.VOICE } ?: wasVoice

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
        val apply = { chat: Chat ->
            val before = chat.turns.firstOrNull { it.id == id }?.status
            val turns = chat.turns.map { turn -> if (turn.id == id) transform(turn).settled() else turn }
            val after = turns.firstOrNull { it.id == id }?.status
            val settledNow = before == TurnStatus.THINKING && after != null && after != TurnStatus.THINKING
            chat.copy(turns = turns, updated = if (settledNow) System.currentTimeMillis() else chat.updated).also { next ->
                val first = next.turns.singleOrNull()
                if (first != null && first.id == id && settledNow && first.status == TurnStatus.ANSWERED && next.title == titleFrom(first.input)) answered = next
            }
        }
        val persist = { chat: Chat -> chat.turns.any { it.id == id && it.status != TurnStatus.THINKING } }
        if (_current.value.turns.any { it.id == id }) {
            edit(persist = persist, transform = apply)
        } else {
            _chats.value.firstOrNull { chat -> chat.turns.any { it.id == id } }?.let { change(it.id, persist, apply) }
        }
        return answered
    }

    @Synchronized
    fun receive(chatId: String, session: Int, turn: Turn) {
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
        if (chat != null) select(chat) else if (!ready) pendingOpen = id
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

    fun delete(id: String) {
        _chats.update { list -> list.filterNot { it.id == id } }
        if (id == _current.value.id) select(Chat(newId()), keepOutgoing = false)
        directory?.let { dir -> scope?.launch(Dispatchers.IO) { io.withLock { File(dir, "$id.json").delete() } } }
    }

    fun deleteArchived() = _chats.value.filter { it.archived }.forEach { delete(it.id) }

    @Synchronized
    private fun select(chat: Chat, keepOutgoing: Boolean = true) {
        val outgoing = _current.value
        if (keepOutgoing && outgoing.id != chat.id && outgoing.turns.isNotEmpty()) {
            _chats.update { list -> (list.filterNot { it.id == outgoing.id } + outgoing).sortedByDescending { it.updated } }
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
                    ?.let { chat -> chat.copy(turns = chat.turns.map { if (it.status == TurnStatus.THINKING) it.copy(status = TurnStatus.CANCELLED).settled() else it }) }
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

        fun newId(): String = UUID.randomUUID().toString()

        fun titleFrom(input: String): String {
            val line = input.trim().lineSequence().firstOrNull().orEmpty()
            return if (line.length <= TITLE_LENGTH) line else line.take(TITLE_LENGTH).substringBeforeLast(' ').ifBlank { line.take(TITLE_LENGTH) } + "…"
        }
    }
}
