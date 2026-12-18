package dev.marionette.voice

import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertTrue
import org.junit.Test

class HighPassTest {
    private fun gainDb(hz: Double): Double {
        val filter = HighPass(120.0)
        val n = AudioSpec.SAMPLE_RATE
        val pcm = ShortArray(n) { (10_000 * sin(2 * PI * hz * it / AudioSpec.SAMPLE_RATE)).toInt().toShort() }
        val input = rms(pcm, n / 2)
        filter.process(pcm, n)
        return 20 * kotlin.math.log10(rms(pcm, n / 2) / input)
    }

    private fun rms(pcm: ShortArray, from: Int): Double = sqrt((from until pcm.size).sumOf { pcm[it].toDouble() * pcm[it] } / (pcm.size - from))

    @Test
    fun removesRumbleAndKeepsVoice() {
        assertTrue(gainDb(40.0) < -35)
        assertTrue(gainDb(120.0) in -4.0..-2.0)
        assertTrue(gainDb(300.0) > -0.5)
        assertTrue(gainDb(1000.0) > -0.1)
    }
}
