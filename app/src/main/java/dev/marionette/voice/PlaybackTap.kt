package dev.marionette.voice

import kotlin.math.floor

class PlaybackTap(seconds: Int = SECONDS) {
    private val ring = FloatArray(AudioSpec.SAMPLE_RATE * seconds)
    private var written = 0L
    private var trackBase = 0L
    private var trackRate = 0
    private var head: (() -> Long)? = null
    private var endedAt = 0L
    private var position = 0.0
    private var last = 0f
    private var cursor = -1L

    @Synchronized
    fun start(rate: Int, headFrames: () -> Long) {
        trackBase = written
        trackRate = rate
        head = headFrames
        position = 0.0
        last = 0f
    }

    @Synchronized
    fun write(bytes: ByteArray, size: Int) {
        if (trackRate <= 0) return
        val samples = size / 2
        val step = trackRate.toDouble() / AudioSpec.SAMPLE_RATE
        if (samples == 0) return
        while (position < samples - 1) {
            val base = floor(position).toInt()
            val frac = (position - base).toFloat()
            val a = if (base < 0) last else sample(bytes, base)
            val b = sample(bytes, base + 1)
            ring[(written % ring.size).toInt()] = a + (b - a) * frac
            written++
            position += step
        }
        last = sample(bytes, samples - 1)
        position -= samples
    }

    @Synchronized
    fun end() {
        if (head == null) return
        head = null
        trackRate = 0
        endedAt = System.currentTimeMillis()
    }

    @Synchronized
    fun recent(beforeSamples: Int, afterSamples: Int, now: Long = System.currentTimeMillis()): FloatArray? {
        val provider = head
        if (provider == null && now - endedAt > TAIL_MILLIS) return null
        val played = provider?.let { trackBase + runCatching { it() }.getOrDefault(0L) * AudioSpec.SAMPLE_RATE / trackRate.coerceAtLeast(1) } ?: written
        val to = minOf(written, played + afterSamples)
        val from = maxOf(written - ring.size + 1, played - beforeSamples, 0L)
        if (to - from < MIN_SAMPLES) return null
        return FloatArray((to - from).toInt()) { ring[((from + it) % ring.size).toInt()] }
    }

    @Synchronized
    fun reference(out: ShortArray, count: Int, now: Long = System.currentTimeMillis()): Boolean {
        val provider = head
        if (provider == null && now - endedAt > TAIL_MILLIS) {
            cursor = -1L
            return false
        }
        val played = provider?.let { trackBase + runCatching { it() }.getOrDefault(0L) * AudioSpec.SAMPLE_RATE / trackRate.coerceAtLeast(1) } ?: written
        val target = played - count
        if (cursor < 0 || (provider != null && kotlin.math.abs(cursor - target) > RESYNC_SAMPLES)) cursor = target
        val oldest = written - ring.size + 1
        for (i in 0 until count) {
            val at = cursor + i
            out[i] = if (at < 0 || at < oldest || at >= written) 0 else ring[(at % ring.size).toInt()].toInt().coerceIn(-32768, 32767).toShort()
        }
        cursor += count
        return true
    }

    private fun sample(bytes: ByteArray, index: Int): Float =
        ((bytes[2 * index + 1].toInt() shl 8) or (bytes[2 * index].toInt() and 0xFF)).toShort().toFloat()

    companion object {
        const val SECONDS = 5
        const val TAIL_MILLIS = 1_500L
        const val MIN_SAMPLES = AudioSpec.SAMPLE_RATE
        const val RESYNC_SAMPLES = AudioSpec.SAMPLE_RATE * 30 / 1000
    }
}
