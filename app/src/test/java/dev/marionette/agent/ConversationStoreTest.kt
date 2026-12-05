package dev.marionette.agent

import dev.marionette.core.AppJson
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ConversationStoreTest {
    private val dir: File = Files.createTempDirectory("chats").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @After
    fun tearDown() {
        scope.cancel()
        dir.deleteRecursively()
    }

    private fun settle(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 3_000
        while (!condition() && System.currentTimeMillis() < deadline) Thread.sleep(10)
        Thread.sleep(50)
    }

    @Test
    fun firstAnswerFiresOncePerChat() {
        val store = Conversation()
        val fired = mutableListOf<String>()
        store.onFirstAnswer = { fired += it.id }
        store.start(Turn(1, "hello", TurnSource.TEXT))
        store.update(1) { it.copy(reply = "partial") }
        store.update(1) { it.copy(reply = "done", status = TurnStatus.ANSWERED) }
        store.update(1) { it.copy(reply = "done again") }
        store.start(Turn(2, "more", TurnSource.TEXT))
        store.update(2) { it.copy(reply = "second", status = TurnStatus.ANSWERED) }
        assertEquals(listOf(store.current.value.id), fired.distinct())
        assertEquals(1, fired.size)
    }

    @Test
    fun savesTheLatestReply() {
        val store = Conversation(dir, scope)
        store.start(Turn(1, "hello", TurnSource.TEXT))
        repeat(20) { n -> store.update(1) { it.copy(reply = "reply $n", status = TurnStatus.ANSWERED) } }
        val file = File(dir, "${store.current.value.id}.json")
        settle { file.exists() && file.readText().contains("reply 19") }
        val saved = AppJson.decodeFromString(Chat.serializer(), file.readText())
        assertEquals("reply 19", saved.turns.single().reply)
        assertFalse(File(dir, "${store.current.value.id}.json.tmp").exists())
    }

    @Test
    fun clearedChatKeepsItsPlaceAndStartsANewSession() {
        val store = Conversation(dir, scope)
        store.start(Turn(1, "hello", TurnSource.VOICE))
        val id = store.current.value.id
        store.update(1) { it.copy(reply = "done", status = TurnStatus.ANSWERED) }
        store.pin(id, true)
        store.clear(id)
        val cleared = store.current.value
        assertEquals(id, cleared.id)
        assertTrue(cleared.turns.isEmpty())
        assertTrue(cleared.pinned)
        assertTrue(cleared.voice)
        assertEquals(1, cleared.session)
        assertEquals("marionette-$id-1", Agent.sessionUser(cleared))
        val file = File(dir, "$id.json")
        settle { file.exists() && AppJson.decodeFromString(Chat.serializer(), file.readText()).turns.isEmpty() }
        assertTrue(store.chats.value.any { it.id == id && it.turns.isEmpty() })
    }

    @Test
    fun deletedChatStaysDeleted() {
        val store = Conversation(dir, scope)
        store.start(Turn(1, "hello", TurnSource.TEXT))
        val id = store.current.value.id
        store.update(1) { it.copy(reply = "done", status = TurnStatus.ANSWERED) }
        store.delete(id)
        settle { false }
        assertFalse(File(dir, "$id.json").exists())
    }

    @Test
    fun replyReachesItsChatAfterSwitching() {
        val store = Conversation(dir, scope)
        store.start(Turn(1, "hello", TurnSource.VOICE))
        val first = store.current.value.id
        store.newChat()
        store.update(1) { it.copy(reply = "done", status = TurnStatus.ANSWERED) }
        assertEquals("done", store.chats.value.first { it.id == first }.turns.single().reply)
        assertTrue(store.current.value.turns.isEmpty())
    }

    @Test
    fun restoresRecentChatAfterRestart() {
        val first = Conversation(dir, scope)
        first.start(Turn(1, "hello", TurnSource.TEXT))
        first.update(1) { it.copy(reply = "done", status = TurnStatus.ANSWERED) }
        val id = first.current.value.id
        settle { File(dir, "$id.json").exists() }
        val restored = Conversation(dir, scope) { true }
        settle { restored.current.value.id == id }
        assertEquals(id, restored.current.value.id)
        val fresh = Conversation(dir, scope) { false }
        settle { false }
        assertTrue(fresh.current.value.turns.isEmpty())
    }

    @Test
    fun switchingChatsKeepsTheRunningTurnSteps() {
        val store = Conversation()
        store.start(Turn(1, "first", TurnSource.TEXT))
        store.update(1) { it.copy(reply = "a", status = TurnStatus.ANSWERED) }
        val first = store.current.value.id
        store.newChat()
        store.start(Turn(2, "second", TurnSource.TEXT))
        store.update(2) { it.copy(steps = it.steps + Note("working")) }
        store.open(first)
        store.update(2) { it.copy(reply = "done", status = TurnStatus.ANSWERED) }
        val second = store.chats.value.first { chat -> chat.turns.any { it.id == 2L } }
        assertEquals(listOf<TurnStep>(Note("working")), second.turns.single().steps)
        assertEquals("done", second.turns.single().reply)
    }

    @Test
    fun editingASettledTurnKeepsTheChatTime() {
        val store = Conversation()
        store.start(Turn(1, "hello", TurnSource.TEXT))
        store.update(1) { it.copy(reply = "done", status = TurnStatus.ANSWERED) }
        val settled = store.current.value.updated
        Thread.sleep(5)
        store.update(1) { it.copy(reply = "done", steps = it.steps + Note("tick")) }
        assertEquals(settled, store.current.value.updated)
    }

    @Test
    fun openBeforeLoadSelectsTheChatOnceLoaded() {
        val saved = Chat("saved-chat", title = "old", updated = 1, turns = listOf(Turn(1, "hi", TurnSource.TEXT, reply = "yo", status = TurnStatus.ANSWERED)))
        File(dir, "saved-chat.json").writeText(AppJson.encodeToString(Chat.serializer(), saved))
        val store = Conversation(dir, scope)
        store.open("saved-chat")
        settle { store.current.value.id == "saved-chat" }
        assertEquals("saved-chat", store.current.value.id)
    }
}
