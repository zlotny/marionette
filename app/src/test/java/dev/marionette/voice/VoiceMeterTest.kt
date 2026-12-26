package dev.marionette.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

class VoiceMeterTest {
    private val meter = VoiceMeter()

    private fun hear(db: Float, seconds: Float, own: Boolean = false) =
        repeat((seconds / 0.08f).toInt()) { meter.push(10.0.pow(db / 10.0), 0.08f, own) }

    @Test
    fun quietRoomStaysAtZero() {
        hear(-60f, 5f)
        assertEquals(0f, meter.level(speech = false), 0f)
    }

    @Test
    fun farSpeechMovesTheLight() {
        hear(-60f, 5f)
        hear(-50f, 0.5f)
        assertTrue(meter.level(speech = true) > 0.4f)
    }

    @Test
    fun nearSpeechIsStrongerThanFar() {
        hear(-60f, 5f)
        hear(-40f, 0.3f)
        assertTrue(meter.level(speech = true) > 0.6f)
    }

    @Test
    fun ownSoundIsNotHeardAndKeepsTheFloor() {
        hear(-60f, 5f)
        hear(-14f, 20f, own = true)
        assertEquals(0f, meter.level(speech = false), 0f)
        hear(-40f, 0.3f)
        assertTrue(meter.level(speech = true) > 0.6f)
    }
}
