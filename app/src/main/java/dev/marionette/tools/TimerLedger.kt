package dev.marionette.tools

import android.content.Context
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.abs

data class LedgerTimer(val startedAt: Long, val seconds: Int, val label: String?) {
    val endsAt: Long get() = startedAt + seconds * 1000L
}

object TimerLedger {
    private const val PREFS = "timer_ledger"
    private const val KEY = "timers"
    private const val KEEP_MILLIS = 60 * 60 * 1000L
    private const val MATCH_MILLIS = 5_000L
    private val STARTED = Regex("""▶(\d{1,2}):(\d{2}):(\d{2})(?:\.(\d{1,3}))?""")

    @Synchronized
    fun add(context: Context, seconds: Int, label: String?, now: Long = System.currentTimeMillis()) {
        save(context, all(context, now) + LedgerTimer(now, seconds, label?.trim()?.takeIf(String::isNotEmpty)))
    }

    @Synchronized
    fun clear(context: Context) = save(context, emptyList())

    @Synchronized
    fun remove(context: Context, started: Collection<Long?>) {
        val drop = started.filterNotNull()
        if (drop.isEmpty()) return
        save(context, all(context).filterNot { e -> drop.any { abs(it - e.startedAt) <= MATCH_MILLIS } })
    }

    @Synchronized
    fun all(context: Context, now: Long = System.currentTimeMillis()): List<LedgerTimer> =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null).orEmpty()
            .lineSequence().mapNotNull(::parse).filter { it.endsAt + KEEP_MILLIS > now }.toList()

    fun startedAt(sortKey: String, now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): Long? {
        val m = STARTED.find(sortKey) ?: return null
        val (h, min, s) = m.groupValues.drop(1).take(3).map { it.toInt() }
        val millis = m.groupValues[4].padEnd(3, '0').toIntOrNull() ?: 0
        val time = runCatching { LocalTime.of(h, min, s, millis * 1_000_000) }.getOrNull() ?: return null
        val today = LocalDate.ofInstant(java.time.Instant.ofEpochMilli(now), zone).atTime(time).atZone(zone).toInstant().toEpochMilli()
        return if (today > now + MATCH_MILLIS) today - 24 * 60 * 60 * 1000L else today
    }

    fun match(entries: List<LedgerTimer>, started: Long?): LedgerTimer? =
        started?.let { s -> entries.filter { abs(it.startedAt - s) <= MATCH_MILLIS }.minByOrNull { abs(it.startedAt - s) } }

    fun matchEnd(entries: List<LedgerTimer>, endsAt: Long?): LedgerTimer? =
        endsAt?.let { end -> entries.filter { abs(it.endsAt - end) <= MATCH_MILLIS }.minByOrNull { abs(it.endsAt - end) } }

    private fun parse(line: String): LedgerTimer? {
        val parts = line.split('|', limit = 3)
        if (parts.size < 2) return null
        return LedgerTimer(parts[0].toLongOrNull() ?: return null, parts[1].toIntOrNull() ?: return null, parts.getOrNull(2)?.takeIf(String::isNotEmpty))
    }

    private fun save(context: Context, entries: List<LedgerTimer>) {
        val text = entries.joinToString("\n") { "${it.startedAt}|${it.seconds}|${it.label.orEmpty().replace('\n', ' ')}" }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, text).apply()
    }
}
