package dev.marionette.voice

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder

@OptIn(UnstableApi::class)
class Stretcher(sampleRate: Int, speed: Float) {
    private val sonic = SonicAudioProcessor().apply {
        setSpeed(speed)
        configure(AudioProcessor.AudioFormat(sampleRate, 1, C.ENCODING_PCM_16BIT))
        flush(AudioProcessor.StreamMetadata.DEFAULT)
    }

    fun process(bytes: ByteArray, size: Int): ByteArray? {
        val input = ByteBuffer.allocateDirect(size).order(ByteOrder.nativeOrder())
        input.put(bytes, 0, size).flip()
        while (input.hasRemaining()) sonic.queueInput(input)
        return drain()
    }

    fun end(): ByteArray? {
        sonic.queueEndOfStream()
        return drain()
    }

    private fun drain(): ByteArray? {
        val out = sonic.output
        if (!out.hasRemaining()) return null
        return ByteArray(out.remaining()).also { out.get(it) }
    }
}
