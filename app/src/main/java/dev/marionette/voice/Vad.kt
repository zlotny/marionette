package dev.marionette.voice

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.res.AssetManager
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.LongBuffer

class Vad(assets: AssetManager) : AutoCloseable {
    private val env = OrtEnvironment.getEnvironment()
    private val session = env.createSession(
        assets.open("vad/silero_vad.onnx").readBytes(),
        OrtSession.SessionOptions().apply { setIntraOpNumThreads(1) },
    )
    private val state = direct(STATE_SIZE)
    private val audio = direct(CONTEXT + WINDOW)
    private val context = FloatArray(CONTEXT)
    private val pending = FloatArray(WINDOW)
    private var filled = 0
    private val audioShape = longArrayOf(1, (CONTEXT + WINDOW).toLong())
    private val stateShape = longArrayOf(2, 1, 128)
    private val rate = OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(AudioSpec.SAMPLE_RATE.toLong())), longArrayOf())

    @Synchronized
    fun reset() {
        state.clear()
        repeat(STATE_SIZE) { state.put(0f) }
        context.fill(0f)
        filled = 0
    }

    @Synchronized
    fun accept(samples: FloatArray): Float? {
        var maxProbability: Float? = null
        var offset = 0
        while (offset < samples.size) {
            val take = minOf(WINDOW - filled, samples.size - offset)
            samples.copyInto(pending, filled, offset, offset + take)
            filled += take
            offset += take
            if (filled == WINDOW) {
                val p = infer(pending, 0)
                filled = 0
                maxProbability = maxOf(maxProbability ?: p, p)
            }
        }
        return maxProbability
    }

    @Synchronized
    fun speechWindows(samples: FloatArray, threshold: Float): Int {
        reset()
        var count = 0
        for (start in 0..samples.size - WINDOW step WINDOW) {
            if (infer(samples, start) >= threshold) count++
        }
        reset()
        return count
    }

    private fun infer(samples: FloatArray, start: Int): Float {
        audio.clear()
        audio.put(context)
        audio.put(samples, start, WINDOW)
        audio.rewind()
        samples.copyInto(context, 0, start + WINDOW - CONTEXT, start + WINDOW)
        state.rewind()
        OnnxTensor.createTensor(env, audio, audioShape).use { audioTensor ->
            OnnxTensor.createTensor(env, state, stateShape).use { stateTensor ->
                session.run(mapOf("input" to audioTensor, "state" to stateTensor, "sr" to rate)).use { result ->
                    val probability = (result[0] as OnnxTensor).floatBuffer.get(0)
                    val next = (result[1] as OnnxTensor).floatBuffer
                    state.clear()
                    state.put(next)
                    return probability
                }
            }
        }
    }

    override fun close() {
        rate.close()
        session.close()
    }

    companion object {
        private fun direct(size: Int): FloatBuffer = ByteBuffer.allocateDirect(size * Float.SIZE_BYTES).order(ByteOrder.nativeOrder()).asFloatBuffer()

        private const val WINDOW = 512
        private const val CONTEXT = 64
        private const val STATE_SIZE = 2 * 128
    }
}
