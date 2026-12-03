package dev.marionette.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class PlaybackTapTest {
    private fun tone(rate: Int, seconds: Double, hz: Double = 440.0): ByteArray {
        val n = (rate * seconds).toInt()
        val buffer = ByteBuffer.allocate(n * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until n) buffer.putShort((sin(2 * PI * hz * i / rate) * 10_000).toInt().toShort())
        return buffer.array()
    }

    @Test
    fun resamplesToSixteenKilohertz() {
        val tap = PlaybackTap()
        var head = 0L
        tap.start(24_000) { head }
        val bytes = tone(24_000, 2.0)
        bytes.toList().chunked(4096).forEach { tap.write(it.toByteArray(), it.size) }
        head = 48_000
        val recent = tap.recent(AudioSpec.SAMPLE_RATE * 3, 0)!!
        assertEquals(32_000.0, recent.size.toDouble(), 10.0)
        val expected = (sin(2 * PI * 440.0 * 1000 / 16_000) * 10_000).toFloat()
        assertEquals(expected, recent[1000], 150f)
        assertEquals(0, recent.count { abs(it) > 10_100 })
    }

    @Test
    fun windowEndsAtThePlaybackHead() {
        val tap = PlaybackTap()
        var head = 0L
        tap.start(16_000) { head }
        val bytes = tone(16_000, 3.0)
        tap.write(bytes, bytes.size)
        head = 32_000
        assertEquals(16_000 + 1_600, tap.recent(16_000, 1_600)!!.size)
    }

    @Test
    fun expiresAfterTheTail() {
        val tap = PlaybackTap()
        assertNull(tap.recent(16_000, 0))
        tap.start(16_000) { 0L }
        val bytes = tone(16_000, 2.0)
        tap.write(bytes, bytes.size)
        tap.end()
        val now = System.currentTimeMillis()
        assertNotNull(tap.recent(16_000, 0, now))
        assertNull(tap.recent(16_000, 0, now + PlaybackTap.TAIL_MILLIS + 1))
    }
}
