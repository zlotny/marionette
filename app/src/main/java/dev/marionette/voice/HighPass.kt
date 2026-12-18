package dev.marionette.voice

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

class HighPass(cutoffHz: Double, rate: Int = AudioSpec.SAMPLE_RATE) {
    private val stages = BUTTERWORTH_4_Q.map { q -> Biquad(cutoffHz, q, rate) }

    fun process(pcm: ShortArray, count: Int) {
        for (i in 0 until count) {
            var x = pcm[i].toDouble()
            for (stage in stages) x = stage.next(x)
            pcm[i] = x.coerceIn(-32768.0, 32767.0).toInt().toShort()
        }
    }

    fun reset() = stages.forEach { it.reset() }

    private class Biquad(cutoff: Double, q: Double, rate: Int) {
        private val b0: Double
        private val b1: Double
        private val b2: Double
        private val a1: Double
        private val a2: Double
        private var x1 = 0.0
        private var x2 = 0.0
        private var y1 = 0.0
        private var y2 = 0.0

        init {
            val w = 2 * PI * cutoff / rate
            val alpha = sin(w) / (2 * q)
            val a0 = 1 + alpha
            b0 = (1 + cos(w)) / 2 / a0
            b1 = -(1 + cos(w)) / a0
            b2 = b0
            a1 = -2 * cos(w) / a0
            a2 = (1 - alpha) / a0
        }

        fun next(x: Double): Double {
            val y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
            x2 = x1
            x1 = x
            y2 = y1
            y1 = y
            return y
        }

        fun reset() {
            x1 = 0.0
            x2 = 0.0
            y1 = 0.0
            y2 = 0.0
        }
    }

    companion object {
        private val BUTTERWORTH_4_Q = listOf(0.5411961, 1.3065630)
    }
}
