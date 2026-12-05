package dev.marionette.agent

import dev.marionette.llm.ChatMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ContextDiffTest {
    private var now = 0L
    private val diff = ContextDiff { now }

    private fun block(time: String, battery: Int = 80, media: String? = "Song", place: String = "43.11391,-9.02718 accuracy 100m, Vimianzo") = listOfNotNull(
        "input: voice",
        "time: $time",
        "location: $place",
        "battery: $battery%, not charging",
        media?.let { "media: $it" },
    ).joinToString("\n")

    private fun send(key: String, text: String, history: List<ChatMessage>? = null): String {
        val sent = diff.block(key, text, history)
        diff.sent(ChatMessage.User(sent))
        return sent
    }

    @Test
    fun firstBlockIsFullThenOnlyChangesAndTime() {
        val first = send("chat", block("10:00"))
        assertEquals(block("10:00"), first)
        val second = send("chat", block("10:01", place = "43.11392,-9.02719 accuracy 30m (40s old), Vimianzo"))
        assertEquals("input: voice\ntime: 10:01\n${ContextDiff.NOTE}", second)
    }

    @Test
    fun sendsChangedAndClearedFields() {
        send("chat", block("10:00"))
        val next = send("chat", block("10:02", battery = 70, media = null))
        assertTrue(next.contains("battery: 70%"))
        assertTrue(next.contains("media: none"))
        assertFalse(next.contains("location"))
    }

    @Test
    fun smallBatteryChangesWait() {
        send("chat", block("10:00", battery = 80))
        assertFalse(send("chat", block("10:01", battery = 78)).contains("battery"))
    }

    @Test
    fun refreshesAfterTimeOrAnotherSession() {
        send("chat", block("10:00"))
        now += 31 * 60_000L
        assertEquals(block("10:31"), send("chat", block("10:31")))
        assertEquals(block("10:32"), send("chat-2", block("10:32")))
    }

    @Test
    fun refreshesWhenTheFullBlockLeftTheHistory() {
        val history = mutableListOf<ChatMessage>()
        val sent = diff.block("chat", block("10:00"), history)
        val message = ChatMessage.User(sent)
        history += message
        diff.sent(message)
        assertTrue(diff.block("chat", block("10:01"), history).contains(ContextDiff.NOTE))
        history.clear()
        assertEquals(block("10:02"), diff.block("chat", block("10:02"), history))
    }

    @Test
    fun forgetSendsFullNextTime() {
        send("chat", block("10:00"))
        diff.forget("chat")
        assertEquals(block("10:01"), send("chat", block("10:01")))
    }
}
