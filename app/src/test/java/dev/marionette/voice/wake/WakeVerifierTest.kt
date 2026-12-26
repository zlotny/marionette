package dev.marionette.voice.wake

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WakeVerifierTest {
    private fun unit(i: Int) = FloatArray(SpeechEmbedder.DIM) { if (it == i) 1f else 0f }

    private val phrase = listOf(unit(0), unit(1), unit(2), unit(3))

    @Test
    fun rulesFollowTheEnrollment() {
        val usual = WakeVerifier.rules(0.20f, 0.50f)
        assertEquals(0.38f, usual.veto, 1e-6f)
        assertEquals(0.30f, usual.rescue, 1e-6f)
        val varied = WakeVerifier.rules(0.40f, 0.30f)
        assertEquals(0.47f, varied.veto, 1e-6f)
        assertEquals(0.25f, varied.rescue, 1e-6f)
    }

    @Test
    fun scoreNeedsTwoTemplates() {
        val one = WakeVerifier.Scorer(listOf(phrase, listOf(unit(7), unit(8), unit(9)), listOf(unit(10), unit(11), unit(12))))
        assertTrue(phrase.minOf { one.push(it) } > 0.9f)
        val two = WakeVerifier.Scorer(listOf(phrase, phrase, listOf(unit(10), unit(11), unit(12))))
        assertEquals(0f, phrase.minOf { two.push(it) }, 1e-6f)
    }
}
