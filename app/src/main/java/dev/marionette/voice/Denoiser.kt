package dev.marionette.voice

import dev.marionette.core.Logger

class Denoiser private constructor(private var handle: Long) {
    private var output = ShortArray(0)

    fun process(pcm: ShortArray, count: Int): ShortArray? {
        if (handle == 0L || count % BLOCK != 0) return null
        if (output.size < count) output = ShortArray(count)
        return output.takeIf { nativeProcess(handle, pcm, it, count) }
    }

    fun close() {
        if (handle != 0L) nativeDestroy(handle)
        handle = 0L
    }

    companion object {
        private const val BLOCK = AudioSpec.SAMPLE_RATE / 100

        private val loaded: Boolean = runCatching { System.loadLibrary("echo") }
            .onFailure { Logger.w("Denoiser library unavailable", it) }.isSuccess

        fun create(): Denoiser? = if (!loaded) null else nativeCreate(AudioSpec.SAMPLE_RATE).takeIf { it != 0L }?.let(::Denoiser)

        @JvmStatic private external fun nativeCreate(rate: Int): Long
        @JvmStatic private external fun nativeProcess(handle: Long, input: ShortArray, output: ShortArray, samples: Int): Boolean
        @JvmStatic private external fun nativeDestroy(handle: Long)
    }
}
