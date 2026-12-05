package dev.marionette.agent

import android.content.Context
import dev.marionette.core.AppJson
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.io.File

@Serializable
data class ActionEntry(
    val timestamp: Long,
    val tool: String,
    val arguments: String,
    val result: String,
    val ok: Boolean,
    val durationMillis: Long,
)

class ActionLog(context: Context) {
    private val file = File(context.filesDir, "action-log.jsonl")
    private val _entries = MutableStateFlow<List<ActionEntry>>(emptyList())
    val entries: StateFlow<List<ActionEntry>>
        get() {
            loading()
            return _entries.asStateFlow()
        }

    private val scope = CoroutineScope(io)
    @Volatile private var loader: Job? = null

    private fun loading(): Job = loader ?: synchronized(this) {
        loader ?: scope.launch {
            val loaded = load()
            _entries.update { current -> (current + loaded).take(MAX_ENTRIES) }
        }.also { loader = it }
    }

    suspend fun append(full: ActionEntry) = withContext(io) {
        loading().join()
        val entry = full.copy(arguments = full.arguments.take(MAX_FIELD_CHARS), result = full.result.take(MAX_FIELD_CHARS))
        file.appendText(AppJson.encodeToString(ActionEntry.serializer(), entry) + "\n")
        _entries.update { (listOf(entry) + it).take(MAX_ENTRIES) }
        if (file.length() > MAX_FILE_BYTES) {
            file.writeText(_entries.value.reversed().joinToString("") { AppJson.encodeToString(ActionEntry.serializer(), it) + "\n" })
        }
    }

    suspend fun clear() = withContext(io) {
        loading().join()
        file.delete()
        _entries.value = emptyList()
    }

    private fun load(): List<ActionEntry> = runCatching {
        file.takeIf { it.exists() }?.readLines().orEmpty()
            .mapNotNull { line -> runCatching { AppJson.decodeFromString(ActionEntry.serializer(), line) }.getOrNull() }
            .reversed()
            .take(MAX_ENTRIES)
    }.getOrDefault(emptyList())

    companion object {
        private val io = Dispatchers.IO.limitedParallelism(1)
        private const val MAX_ENTRIES = 300
        private const val MAX_FILE_BYTES = 512 * 1024
        private const val MAX_FIELD_CHARS = 4_000
    }
}
