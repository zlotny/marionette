package dev.marionette.llm

import dev.marionette.core.parseObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RunOutcomeTest {
    private val now = 1_798_239_926_000L

    private fun frame(vararg messages: String, info: String = """"hasActiveRun":false"""): kotlinx.serialization.json.JsonObject =
        parseObject("""{"type":"res","ok":true,"payload":{"sessionInfo":{$info},"messages":[${messages.joinToString(",")}]}}""")

    private fun user(text: String, at: Long = now) = """{"role":"user","timestamp":$at,"content":[{"type":"text","text":"$text"}],"__openclaw":{"seq":1}}"""

    private fun said(run: String, text: String, stop: String = "stop", calls: String = "") =
        """{"role":"assistant","stopReason":"$stop","timestamp":$now,"content":[{"type":"text","text":"$text"}$calls],"__openclaw":{"runId":"$run"}}"""

    private fun call(id: String, name: String, args: String = "{}") = """,{"type":"toolCall","id":"$id","name":"$name","arguments":$args}"""

    private fun result(run: String, id: String, text: String) = """{"role":"toolResult","toolCallId":"$id","content":[{"type":"text","text":"$text"}],"__openclaw":{"runId":"$run"}}"""

    private fun request(run: String?, tail: String = "corte mandato", past: Set<String> = emptySet()) = SentRequest(run, tail, now, past)

    @Test
    fun activeRunIsStillWorking() {
        val frame = frame(user("corte mandato"), said("r1", "Voy.", "toolUse", call("c1", "exec")), info = """"hasActiveRun":true""")
        assertEquals(RunOutcome.Running, OpenClawLink.runOutcome(frame, request("r1")))
    }

    @Test
    fun answerWrittenDuringTheCutIsRecovered() {
        val frame = frame(user("<phone_context>x</phone_context> corte   mandato"), said("r1", "Voy.", "toolUse", call("c1", "exec")), result("r1", "c1", "HECHO"), said("r1", "Listo."), said("wake", "Otra cosa."))
        assertEquals("Listo.", (OpenClawLink.runOutcome(frame, request("r1")) as RunOutcome.Finished).reply.text)
        assertEquals("Listo.", (OpenClawLink.runOutcome(frame, request(null)) as RunOutcome.Finished).reply.text)
    }

    @Test
    fun cancelledServerToolMeansStopped() {
        val frame = frame(user("corte mandato"), said("r1", "Voy.", "toolUse", call("c1", "exec")), info = """"hasActiveRun":false,"abortedLastRun":true,"lastRunId":"r1"""")
        assertEquals(RunOutcome.Stopped, OpenClawLink.runOutcome(frame, request("r1")))
    }

    @Test
    fun requestThatLeftNoTraceIsMissing() {
        assertEquals(RunOutcome.Missing, OpenClawLink.runOutcome(frame(), request("r1")))
        assertEquals(RunOutcome.Missing, OpenClawLink.runOutcome(frame(user("hola"), said("r0", "Vale.")), request("r1")))
    }

    @Test
    fun sameWordsOfAnOlderTurnAreNotTheAnswer() {
        val frame = frame(user("corte mandato"), said("r0", "Respuesta vieja."))
        assertEquals(RunOutcome.Missing, OpenClawLink.runOutcome(frame, request("r1", past = setOf("r0"))))
        assertEquals(RunOutcome.Missing, OpenClawLink.runOutcome(frame, request(null, past = setOf("r0"))))
        assertEquals(RunOutcome.Missing, OpenClawLink.runOutcome(frame(user("corte mandato", now - 3_600_000), said("r9", "Vieja.")), request(null)))
    }

    @Test
    fun recordedRequestWithoutAnswerIsStopped() {
        assertEquals(RunOutcome.Stopped, OpenClawLink.runOutcome(frame(user("corte mandato")), request("r1")))
    }

    @Test
    fun phoneCallThatNeverArrivedIsRecovered() {
        val frame = frame(user("corte mandato"), said("r1", "", "toolUse", call("c1", "set_timer", """{"minutes":5}""")), result("r1", "c1", "{\\\"status\\\":\\\"pending\\\",\\\"message\\\":\\\"Tool execution delegated to client\\\"}"))
        val reply = (OpenClawLink.runOutcome(frame, request("r1")) as RunOutcome.Finished).reply
        assertEquals("set_timer", reply.toolCalls.single().name)
        assertEquals("""{"minutes":5}""", reply.toolCalls.single().arguments)
    }

    @Test
    fun yieldedRunKeepsItsRunForTheNotice() {
        val frame = frame(user("corte mandato"), said("r1", "", "toolUse", call("c1", "sessions_yield")), result("r1", "c1", "ok"), info = """"hasActiveRun":false,"lastRunId":"r1","abortedLastRun":false""")
        val reply = (OpenClawLink.runOutcome(frame, request("r1")) as RunOutcome.Finished).reply
        assertTrue(reply.text.isEmpty())
        assertEquals("r1", reply.runId)
    }
}
