package dev.marionette.agent

import android.os.SystemClock

object SharedContent {
    private const val TTL_MILLIS = 3 * 60_000L
    private const val MAX_CHARS = 8_000

    @Volatile private var pending: Pair<String, Long>? = null

    fun offer(text: String, source: String?) {
        val body = text.trim().take(MAX_CHARS)
        if (body.isEmpty()) return
        pending = (if (source.isNullOrBlank()) body else "From $source:\n$body") to SystemClock.elapsedRealtime()
    }

    fun take(): String? {
        val (text, at) = pending ?: return null
        pending = null
        return text.takeIf { SystemClock.elapsedRealtime() - at < TTL_MILLIS }
    }

    fun prompt(input: String, shared: String?): String = if (shared == null) input else "The user shared this content with you:\n$shared\n\nThe user's request about it: $input"
}
