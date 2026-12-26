package dev.marionette.agent

import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ParallelChatsTest {
    @Test
    fun oneChatUsesTheScreenAtATimeAndVoiceGoesFirst() = runBlocking {
        val shared = AgentShared()
        assertTrue(shared.takeScreen(1, first = false))
        assertTrue(shared.takeScreen(1, first = false))
        assertFalse(shared.takeScreen(2, first = false, waitMillis = 50))
        assertTrue(shared.takeScreen(3, first = true, waitMillis = 50))
        assertFalse(shared.takeScreen(1, first = false, waitMillis = 50))
        shared.releaseScreen(1)
        assertFalse(shared.takeScreen(1, first = false, waitMillis = 50))
        shared.releaseScreen(3)
        assertTrue(shared.takeScreen(1, first = false))
    }

    @Test
    fun answerInAnotherChatIsNewUntilItIsOpened() {
        val store = Conversation()
        store.start(Turn(1, "largo", TurnSource.TEXT))
        val first = store.current.value.id
        store.newChat()
        store.start(Turn(2, "corto", TurnSource.TEXT))
        store.update(2) { it.copy(reply = "ya", status = TurnStatus.ANSWERED) }
        assertFalse(store.current.value.unread)
        store.update(1) { it.copy(reply = "hecho", status = TurnStatus.ANSWERED) }
        assertTrue(store.of(first)!!.unread)
        store.open(first)
        assertFalse(store.current.value.unread)
    }

    @Test
    fun turnsStartedTogetherHaveDifferentIds() {
        val store = Conversation()
        assertEquals(50, List(50) { store.nextId() }.toSet().size)
    }

    @Test
    fun twoConfirmationsWaitTogetherAndVoiceIsShownFirst() = runBlocking {
        val broker = ConfirmationBroker()
        val typed = async { broker.confirm("sms", "¿Envío el mensaje?", viaVoice = false, chatId = "a") }
        while (broker.pending.value == null) yield()
        val spoken = async { broker.confirm("call", "¿Llamo?", viaVoice = true, chatId = "b") }
        while (broker.pending.value?.chatId != "b") yield()
        broker.answer(broker.pending.value!!.id, true)
        assertTrue(withTimeout(1_000) { spoken.await() }.approved)
        assertEquals("a", broker.pending.value?.chatId)
        broker.answer(broker.pending.value!!.id, false)
        assertFalse(withTimeout(1_000) { typed.await() }.approved)
        assertEquals(null, broker.pending.value)
    }
}
