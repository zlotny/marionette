package dev.marionette.tools

import org.junit.Assert.assertEquals
import org.junit.Test

class ClockTimerStateTest {
    @Test
    fun readsStateFromButtons() {
        assertEquals("running", ClockTimers.state(listOf("Pause", "+1:00")))
        assertEquals("paused", ClockTimers.state(listOf("Resume", "Reset")))
        assertEquals("ringing", ClockTimers.state(listOf("Stop", "+1:00")))
        assertEquals("paused", ClockTimers.state(listOf("Reanudar", "Restablecer")))
        assertEquals("running", ClockTimers.state(listOf("Detener", "Pausar")))
    }

    @Test
    fun matchesWholeWordsNotParts() {
        assertEquals("running", ClockTimers.state(listOf("Pausar", "Reiniciar")))
        assertEquals("running", ClockTimers.state(listOf("Pause", "Restart")))
    }

    @Test
    fun readsTimeLeftFromTheSortKey() {
        assertEquals(600L, ClockTimers.leftSeconds("1 0|↺23|RUNNING|▶12:32:24.649|Σ0:10:00|Δ0:00:00|⏳0:10:00"))
        assertEquals(596L, ClockTimers.leftSeconds("1 0|↺23|PAUSED|Σ0:10:00|Δ0:00:04|⏳0:09:56"))
        assertEquals(-5L, ClockTimers.leftSeconds("0 0|↺22|EXPIRED|Σ0:00:05|⏳-0:00:05"))
        assertEquals(null, ClockTimers.leftSeconds("0 0"))
    }
}
