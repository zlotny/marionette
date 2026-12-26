package dev.marionette.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AgentInboxTest {
    private val id = "c0d73a02-bebb-400b-959f-82a1db10c969"

    @Test
    fun parseUserMatchesSessionUser() {
        assertEquals(id to 0, AgentInbox.parseUser(Agent.sessionUser(Chat(id))))
        assertEquals(id to 2, AgentInbox.parseUser(Agent.sessionUser(Chat(id, session = 2))))
    }

    @Test
    fun parseUserSkipsOtherSessions() {
        assertNull(AgentInbox.parseUser("marionette-warm-2026-12-16"))
        assertNull(AgentInbox.parseUser("marionette-announce-probe"))
        assertNull(AgentInbox.parseUser("marionette-$id-x"))
        assertNull(AgentInbox.parseUser(id))
    }

    @Test
    fun receivedTurnLandsInItsChat() {
        val conversation = Conversation()
        conversation.start(Turn(1, "hola", TurnSource.VOICE, status = TurnStatus.ANSWERED))
        val chatId = conversation.current.value.id
        conversation.receive(chatId, 0, Turn(2, "", TurnSource.AGENT, reply = "Listo", status = TurnStatus.ANSWERED))
        assertEquals(listOf("hola", ""), conversation.current.value.turns.map { it.input })
        conversation.receive(id, 1, Turn(3, "", TurnSource.AGENT, reply = "Otro", status = TurnStatus.ANSWERED))
        val other = conversation.chats.value.first { it.id == id }
        assertEquals(1, other.session)
        assertEquals("Otro", other.turns.single().reply)
    }

    @Test
    fun theAgentPicksTheChannel() {
        assertEquals(UpdateChannel.NOTIFICATION to "Terminado.", AgentInbox.channelOf("Terminado.", speakAll = false))
        assertEquals(UpdateChannel.VOICE to "Terminado.", AgentInbox.channelOf("Terminado.", speakAll = true))
        assertEquals(UpdateChannel.VOICE to "Terminado.", AgentInbox.channelOf("[[voice]]\nTerminado.", speakAll = false))
        assertEquals(UpdateChannel.VOICE to "Terminado.", AgentInbox.channelOf("[[Voice]] Terminado.", speakAll = false))
        assertEquals(UpdateChannel.CHAT to "Terminado.", AgentInbox.channelOf("[[chat]]\n\nTerminado.", speakAll = true))
        assertEquals(UpdateChannel.NOTIFICATION to "Terminado.", AgentInbox.channelOf("[[notification]] Terminado.", speakAll = true))
        assertEquals("", AgentInbox.channelOf("[[voice]]", speakAll = false).second)
    }
}
