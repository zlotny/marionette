package dev.marionette.agent

import dev.marionette.llm.ChatMessage
import java.util.Locale
import kotlin.math.abs

class ContextDiff(private val clock: () -> Long = System::currentTimeMillis) {
    private class Sent(val known: Map<String, String>, val fullAt: Long, val turns: Int, val fullMessage: ChatMessage.User?)

    private val state = mutableMapOf<String, Sent>()
    private var pendingKey: String? = null
    private var pendingKnown: Map<String, String>? = null
    private var pendingFull = false

    @Synchronized
    fun block(key: String, full: String, history: List<ChatMessage>?): String {
        val lines = parse(full)
        val last = state[key]
        val now = clock()
        val lost = history != null && last?.fullMessage != null && history.none { it === last.fullMessage }
        val refresh = last == null || lost || now - last.fullAt >= REFRESH_MILLIS || last.turns >= REFRESH_TURNS
        pendingKey = key
        pendingFull = refresh
        pendingKnown = lines
        if (refresh) return full
        val changed = lines.filter { (field, line) -> field in ALWAYS || !same(field, last!!.known[field], line) }
        val cleared = last!!.known.keys.filter { it !in lines && it !in ALWAYS }
        pendingKnown = last.known.filterKeys { it !in cleared } + changed
        return (changed.values + cleared.map { "$it: none" } + NOTE).joinToString("\n")
    }

    @Synchronized
    fun sent(message: ChatMessage.User) {
        val key = pendingKey ?: return
        val known = pendingKnown ?: return
        val last = state[key]
        state[key] = if (pendingFull || last == null) Sent(known, clock(), 0, message) else Sent(known, last.fullAt, last.turns + 1, last.fullMessage)
        pendingKey = null
        pendingKnown = null
    }

    @Synchronized
    fun forget(key: String) {
        state.remove(key)
    }

    private fun parse(block: String): Map<String, String> = block.lineSequence()
        .filter { it.isNotBlank() }
        .associateBy { it.substringBefore(':').trim() }

    private fun same(field: String, before: String?, now: String): Boolean {
        before ?: return false
        return when (field) {
            "location" -> place(before) == place(now)
            "battery" -> battery(before)?.let { b -> battery(now)?.let { n -> b.second == n.second && abs(b.first - n.first) < BATTERY_STEP } } ?: (before == now)
            else -> before == now
        }
    }

    private fun place(line: String): String {
        val value = line.substringAfter(':').trim()
        val coords = COORDS.find(value)?.let { m -> "%.3f,%.3f".format(Locale.US, m.groupValues[1].toDouble(), m.groupValues[2].toDouble()) }
        val name = value.substringAfter(", ", "").replace(AGE, "").trim()
        return "$coords|$name"
    }

    private fun battery(line: String): Pair<Int, Boolean>? {
        val percent = BATTERY.find(line)?.groupValues?.get(1)?.toIntOrNull() ?: return null
        return percent to line.contains("not charging").not()
    }

    companion object {
        const val NOTE = "note: only fields that changed; the rest are as in the previous phone_context"
        private val ALWAYS = setOf("input", "time")
        private const val REFRESH_MILLIS = 30 * 60_000L
        private const val REFRESH_TURNS = 10
        private const val BATTERY_STEP = 5
        private val COORDS = Regex("(-?\\d+\\.\\d+),(-?\\d+\\.\\d+)")
        private val AGE = Regex("\\(\\d+s old\\)")
        private val BATTERY = Regex("(\\d+)%")
    }
}
