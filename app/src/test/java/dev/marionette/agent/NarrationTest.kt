package dev.marionette.agent

import org.junit.Assert.assertEquals
import org.junit.Test

class NarrationTest {
    private val spoken = mutableListOf<String>()
    private val narration = Narration { spoken += it }

    @Test
    fun speaksTextThatStreamsWhileAServerToolRuns() {
        narration.tool("t1", running = true)
        narration.append("Busco el precio.")
        assertEquals(listOf("Busco el precio."), spoken)
        narration.tool("t1", running = false)
        narration.append("\n\nCuesta cuarenta euros.")
        assertEquals(1, spoken.size)
        assertEquals("Cuesta cuarenta euros.", narration.withoutSpoken("Busco el precio.\n\nCuesta cuarenta euros."))
    }

    @Test
    fun waitsAfterAFullStopThatFollowsADigit() {
        narration.tool("t1", running = true)
        narration.append("Cuesta 3.")
        assertEquals(emptyList<String>(), spoken)
        narration.append("5 euros. ")
        assertEquals(listOf("Cuesta 3.5 euros."), spoken)
    }

    @Test
    fun keepsTheWholeReplyWhenNothingWasSpoken() {
        narration.append("Hola.")
        assertEquals(emptyList<String>(), spoken)
        assertEquals("Hola.", narration.withoutSpoken("Hola."))
    }
}
