package dev.marionette.agent

import android.graphics.Bitmap
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class AttachmentType { IMAGE, TEXT }

data class PendingAttachment(
    val type: AttachmentType,
    val label: String,
    val text: String? = null,
    val jpeg: String? = null,
    val thumbnail: Bitmap? = null,
    val id: Long = SystemClock.elapsedRealtimeNanos(),
)

object Attachments {
    private const val TTL_MILLIS = 15 * 60_000L
    const val MAX_ITEMS = 6

    private val _pending = MutableStateFlow<List<PendingAttachment>>(emptyList())
    val pending: StateFlow<List<PendingAttachment>> = _pending.asStateFlow()
    @Volatile private var touchedAt = 0L

    fun add(items: List<PendingAttachment>) {
        if (items.isEmpty()) return
        touchedAt = SystemClock.elapsedRealtime()
        _pending.update { (it + items).takeLast(MAX_ITEMS) }
    }

    fun remove(id: Long) = _pending.update { list -> list.filterNot { it.id == id } }

    fun take(visible: Boolean): List<PendingAttachment> {
        val items = _pending.value
        _pending.value = emptyList()
        return items.takeIf { visible || SystemClock.elapsedRealtime() - touchedAt < TTL_MILLIS }.orEmpty()
    }

    fun prompt(input: String, items: List<PendingAttachment>): String {
        if (items.isEmpty()) return input
        val parts = items.map { item ->
            when (item.type) {
                AttachmentType.IMAGE -> "[${item.label}: image attached]"
                AttachmentType.TEXT -> "[${item.label}]\n${item.text.orEmpty()}"
            }
        }
        val request = input.ifBlank { "Look at what I attached and help me with it." }
        return "The user attached:\n${parts.joinToString("\n\n")}\n\nThe user's request: $request"
    }
}
