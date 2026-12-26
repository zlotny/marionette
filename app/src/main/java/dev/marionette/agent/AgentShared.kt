package dev.marionette.agent

import dev.marionette.screen.MarionetteAccessibilityService
import java.util.Collections
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

class AgentShared {
    class Missed(val text: String?, val askedAt: Long)

    val missed: MutableList<Missed> = Collections.synchronizedList(mutableListOf())
    val diskWrites = Dispatchers.IO.limitedParallelism(1)
    @Volatile var freshAfter: String? = null
    @Volatile var linkPausedUntil = 0L
    @Volatile var lastRequest = 0L
    var resumed: (chat: Chat, turn: Turn) -> Unit = { _, _ -> }
    var lateReply: suspend (chatId: String, session: Int, text: String) -> Unit = { _, _, _ -> }

    private var screenOwner: Long? = null
    private var screenFirst = false

    suspend fun takeScreen(turn: Long, first: Boolean, waitMillis: Long = SCREEN_WAIT_MILLIS): Boolean =
        claimScreen(turn, first) || withTimeoutOrNull(waitMillis) { while (!claimScreen(turn, first)) delay(SCREEN_POLL_MILLIS) } != null

    @Synchronized
    private fun claimScreen(turn: Long, first: Boolean): Boolean {
        if (screenOwner == turn) return true
        if (screenOwner != null && !(first && !screenFirst)) return false
        screenOwner = turn
        screenFirst = first
        MarionetteAccessibilityService.instance?.forgetScreen()
        return true
    }

    @Synchronized
    fun releaseScreen(turn: Long) {
        if (screenOwner == turn) screenOwner = null
    }

    private companion object {
        const val SCREEN_WAIT_MILLIS = 10_000L
        const val SCREEN_POLL_MILLIS = 200L
    }
}
