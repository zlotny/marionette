package dev.marionette.voice

import dev.marionette.core.Logger

class EchoCanceller private constructor(private var handle: Long) {
    private var reference = ShortArray(0)
    private var output = ShortArray(0)

    fun process(mic: ShortArray, count: Int, ref: ShortArray): ShortArray? {
        if (handle == 0L || count % BLOCK != 0) return null
        if (output.size < count) output = ShortArray(count)
        return output.takeIf { nativeProcess(handle, mic, ref, it, count) }
    }

    fun referenceBuffer(count: Int): ShortArray {
        if (reference.size < count) reference = ShortArray(count)
        return reference
    }

    fun close() {
        if (handle != 0L) nativeDestroy(handle)
        handle = 0L
    }

    companion object {
        private const val BLOCK = AudioSpec.SAMPLE_RATE / 100

        private val loaded: Boolean = runCatching { System.loadLibrary("echo") }
            .onFailure { Logger.w("Echo canceller library unavailable", it) }.isSuccess

        fun create(): EchoCanceller? = if (!loaded) null else nativeCreate(AudioSpec.SAMPLE_RATE).takeIf { it != 0L }?.let(::EchoCanceller)

        @JvmStatic private external fun nativeCreate(rate: Int): Long
        @JvmStatic private external fun nativeProcess(handle: Long, mic: ShortArray, ref: ShortArray, out: ShortArray, samples: Int): Boolean
        @JvmStatic private external fun nativeDestroy(handle: Long)
    }
}
