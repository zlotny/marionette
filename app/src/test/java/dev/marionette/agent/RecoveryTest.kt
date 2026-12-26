package dev.marionette.agent

import dev.marionette.llm.ChatMessage
import dev.marionette.llm.LlmException
import dev.marionette.llm.StreamCut
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.SocketException

class RecoveryTest {
    private val now = 10_000_000_000L

    private fun step(id: String, tool: String, status: StepStatus, args: String? = null, result: String? = null) = ToolStep(id, tool, tool, status, args = args, result = result)

    @Test
    fun networkFailuresAreTransientAndConfigurationFailuresAreNot() {
        assertTrue(Recovery.transient(SocketException("Software caused connection abort")))
        assertTrue(Recovery.transient(StreamCut()))
        assertTrue(Recovery.transient(NotDelivered(Offline())))
        assertTrue(Recovery.transient(LlmException(503, "busy")))
        assertFalse(Recovery.transient(LlmException(401, "bad key")))
        assertFalse(Recovery.transient(LlmException(null, "The model refused to answer")))
        assertFalse(Recovery.transient(IllegalStateException("bug")))
    }

    @Test
    fun tailIdentifiesTheRequest() {
        assertEquals("pon un temporizador", Recovery.tail(listOf(ChatMessage.User("pon   un\ntemporizador "))))
        assertEquals("Tool:c2", Recovery.tail(listOf(ChatMessage.ToolResult("c1", "a", "{}"), ChatMessage.ToolResult("c2", "b", "{}"))))
    }

    @Test
    fun finishedPhoneActionsAreReportedAndUnknownOnesAreMarked() {
        val turn = Turn(now - 600_000, "x", TurnSource.TEXT, steps = listOf(step("1", "set_timer", StepStatus.DONE, "5 min", "timer set"), step("2", "send_sms", StepStatus.CUT, "Ana"), step("3", "exec", StepStatus.DONE)))
        val lines = Recovery.doneLines(turn, now) { it != "exec" }
        assertEquals(3, lines.size)
        assertTrue(lines[0].contains("asked 10 min ago"))
        assertEquals("already_done: set_timer 5 min -> timer set", lines[1])
        assertTrue(lines[2].startsWith("maybe_done: send_sms Ana"))
    }

    @Test
    fun turnCutByTheEndOfTheAppWaitsInsteadOfFailing() {
        val turn = Turn(now - 60_000, "hola", TurnSource.TEXT, reply = "a medias", steps = listOf(step("1", "exec", StepStatus.RUNNING)))
        val back = turn.reloaded(now)
        assertEquals(TurnStatus.WAITING, back.status)
        assertEquals("", back.reply)
        assertEquals(StepStatus.CUT, (back.steps.single() as ToolStep).status)
    }

    @Test
    fun oldOrUnrepeatableTurnsAreNotResumedAlone() {
        assertEquals(StopReason.CLOSED, Turn(now - TurnQueue.WINDOW_MILLIS - 1, "hola", TurnSource.TEXT).reloaded(now).stopReason)
        assertEquals(StopReason.EXPIRED, Turn(1, "hola", TurnSource.TEXT, status = TurnStatus.WAITING, since = now - TurnQueue.WINDOW_MILLIS - 1).reloaded(now).stopReason)
        assertEquals(TurnStatus.CANCELLED, Turn(now, "mira", TurnSource.TEXT, attachments = listOf("foto")).reloaded(now).status)
        assertEquals(TurnStatus.WAITING, Turn(now, "mira", TurnSource.TEXT, attachments = listOf("foto"), sent = true).reloaded(now).status)
        assertEquals(StopReason.CLOSED, Turn(now, "hola", TurnSource.TEXT, tries = TurnQueue.MAX_RESTARTS).reloaded(now).stopReason)
        assertEquals(TurnStatus.ANSWERED, Turn(now, "hola", TurnSource.TEXT, status = TurnStatus.ANSWERED).reloaded(now).status)
    }

    @Test
    fun waitingTurnsKeepTheirOrder() {
        val store = Conversation()
        store.start(Turn(1, "a", TurnSource.TEXT, status = TurnStatus.WAITING))
        store.start(Turn(2, "b", TurnSource.TEXT, status = TurnStatus.WAITING))
        store.newChat()
        store.start(Turn(3, "c", TurnSource.TEXT, status = TurnStatus.WAITING))
        assertEquals(listOf(1L, 2L, 3L), store.waiting().map { it.second.id })
        store.drop(2)
        assertEquals(listOf(1L, 3L), store.waiting().map { it.second.id })
    }
}
