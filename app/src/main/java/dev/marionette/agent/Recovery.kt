package dev.marionette.agent

import dev.marionette.llm.ChatMessage
import dev.marionette.llm.LinkException
import dev.marionette.llm.LlmException
import dev.marionette.llm.OpenClawLink
import java.io.IOException
import java.net.UnknownServiceException
import javax.net.ssl.SSLPeerUnverifiedException

class Interrupted(cause: Exception, val pending: List<ChatMessage>) : IOException(cause.message, cause) {
    val failure: DeliveryFailure = (cause as? NotDelivered)?.failure ?: DeliveryFailure.UNREACHABLE
}

object Recovery {
    const val INLINE_MILLIS = 20_000L
    const val MAX_CUTS = 12
    private const val TAIL_CHARS = 80
    private const val DELAYED_MINUTES = 2
    private const val STEP_CHARS = 400
    private val BUSY_STATUSES = setOf(502, 503, 504, 520, 521, 522, 523, 524, 529)

    const val CONTINUE = "Continue with the last request."

    fun transient(e: Exception): Boolean = when (e) {
        is LinkException, is UnknownServiceException, is SSLPeerUnverifiedException -> false
        is NotDelivered -> (e.cause as? Exception)?.let(::transient) ?: true
        is IOException -> true
        is LlmException -> e.status in BUSY_STATUSES
        else -> false
    }

    fun pauseMillis(cuts: Int): Long = (250L shl cuts.coerceIn(0, 5)).coerceAtMost(5_000L)

    fun tail(messages: List<ChatMessage>): String = when (val last = messages.lastOrNull()) {
        is ChatMessage.User -> OpenClawLink.collapse(last.text).takeLast(TAIL_CHARS).trim()
        is ChatMessage.ToolResult -> "Tool:${last.callId}"
        else -> ""
    }

    fun cutLine(request: String? = null): String =
        "interrupted: a connection failure stopped your last run before its answer reached the user. Continue from the point where it stopped. " +
            "Check the state of an unfinished step before you repeat it." + request?.let { " The request was: \"${it.replace('"', '\'')}\"" }.orEmpty()

    fun doneLines(turn: Turn, now: Long, phoneTool: (String) -> Boolean): List<String> = buildList {
        val minutes = (now - turn.id) / 60_000
        if (minutes >= DELAYED_MINUTES) add("request_time: asked $minutes min ago; a connection failure delayed it")
        turn.steps.filterIsInstance<ToolStep>().filter { phoneTool(it.tool) }.forEach { step ->
            val call = listOfNotNull(step.tool, step.args?.let(OpenClawLink::collapse)).joinToString(" ").take(STEP_CHARS)
            when (step.status) {
                StepStatus.DONE -> add("already_done: $call" + (step.result ?: step.detail)?.let { " -> ${OpenClawLink.collapse(it).take(STEP_CHARS)}" }.orEmpty())
                StepStatus.CUT, StepStatus.RUNNING -> add("maybe_done: $call (interrupted; check before you repeat it)")
                else -> Unit
            }
        }
    }
}
