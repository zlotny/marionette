package dev.marionette.voice

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class StretcherTest {
    @Test
    fun speedsUpByTheRate() {
        val rate = 24_000
        val stretch = Stretcher(rate, 1.2f)
        val chunk = ByteArray(4_800)
        var total = 0
        var t = 0
        repeat(50) {
            for (i in 0 until chunk.size / 2) {
                val v = (sin(2 * PI * 220 * t++ / rate) * 8_000).toInt()
                chunk[2 * i] = v.toByte()
                chunk[2 * i + 1] = (v shr 8).toByte()
            }
            total += stretch.process(chunk, chunk.size)?.size ?: 0
        }
        total += stretch.end()?.size ?: 0
        assertEquals(50 * 4_800 / 1.2, total.toDouble(), 50 * 4_800 * 0.02)
    }
}
