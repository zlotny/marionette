package dev.marionette.agent

import org.junit.Assert.assertEquals
import org.junit.Test

class NarrationTest {
    private val spoken = mutableListOf<String>()
    private val shown = mutableListOf<String>()
    private val narration = Narration({ spoken += it }) { shown += unspoken() }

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

    @Test
    fun showsOnlyTheUnspokenRestWhenAServerToolStarts() {
        narration.append("Lo compruebo rápido. Y")
        narration.tool("t1", running = true)
        assertEquals(listOf("Lo compruebo rápido."), spoken)
        assertEquals(listOf(" Y"), shown)
        assertEquals(" Y", narration.unspoken())
    }

    @Test(timeout = 10_000)
    fun callbacksNeverRunUnderTheNarrationLock() {
        val store = Any()
        val narration = Narration({ synchronized(store) { } }) { synchronized(store) { unspoken() } }
        val writer = Thread {
            repeat(20_000) { i ->
                narration.tool("t", running = i % 2 == 0)
                narration.append("Frase $i. ")
            }
        }
        val reader = Thread { repeat(20_000) { synchronized(store) { narration.unspoken() } } }
        writer.start()
        reader.start()
        writer.join()
        reader.join()
    }
}
