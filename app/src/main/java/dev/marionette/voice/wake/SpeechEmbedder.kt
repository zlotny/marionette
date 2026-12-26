package dev.marionette.voice.wake

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.content.res.AssetManager
import dev.marionette.core.Logger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.sqrt

class SpeechEmbedder(assets: AssetManager) : AutoCloseable {
    private val env = OrtEnvironment.getEnvironment()
    private val options = OrtSession.SessionOptions().apply {
        setIntraOpNumThreads(1)
        runCatching { addXnnpack(mapOf("intra_op_num_threads" to "1")) }.onFailure { Logger.w("XNNPACK unavailable", it) }
    }
    private val melSession = env.createSession(assets.open("oww/melspectrogram.onnx").readBytes(), options)
    private val embeddingSession = env.createSession(assets.open("wake/embedding_stream.onnx").readBytes(), options)

    @Synchronized
    fun mel(samples: FloatArray): List<FloatArray> {
        OnnxTensor.createTensor(env, FloatBuffer.wrap(samples), longArrayOf(1, samples.size.toLong())).use { input ->
            melSession.run(mapOf("input" to input)).use { result ->
                val tensor = result[0] as OnnxTensor
                val frames = tensor.info.shape[2].toInt()
                val buffer = tensor.floatBuffer
                return List(frames) { FloatArray(MEL_BINS) { buffer.get() / 10f + 2f } }
            }
        }
    }

    private var hopInput: FloatBuffer? = null
    private var hopShape = longArrayOf()

    @Synchronized
    fun melTail(samples: FloatArray, tail: List<FloatArray>) {
        val input = hopInput?.takeIf { it.capacity() == samples.size }
            ?: floats(samples.size).also {
                hopInput = it
                hopShape = longArrayOf(1, samples.size.toLong())
            }
        input.clear()
        input.put(samples)
        input.rewind()
        OnnxTensor.createTensor(env, input, hopShape).use { tensor ->
            melSession.run(mapOf("input" to tensor)).use { result ->
                val output = result[0] as OnnxTensor
                val frames = output.info.shape[2].toInt()
                val buffer = output.floatBuffer
                buffer.position((frames - tail.size) * MEL_BINS)
                tail.forEach { target -> for (i in 0 until MEL_BINS) target[i] = buffer.get() / 10f + 2f }
            }
        }
    }

    private val stateShapes = embeddingSession.inputInfo.filterKeys { it != INPUT }.mapValues { (it.value.info as TensorInfo).shape }

    inner class Stream {
        private val input = floats(STRIDE * MEL_BINS)
        private val states = stateShapes.mapValues { (_, shape) -> floats(shape.fold(1L) { size, side -> size * side }.toInt()) }

        fun reset() {
            states.values.forEach { state -> for (i in 0 until state.capacity()) state.put(i, 0f) }
        }

        fun push(frames: List<FloatArray>): FloatArray = synchronized(this@SpeechEmbedder) {
            input.clear()
            frames.forEach { input.put(it) }
            input.rewind()
            val tensors = HashMap<String, OnnxTensor>()
            try {
                tensors[INPUT] = OnnxTensor.createTensor(env, input, INPUT_SHAPE)
                states.forEach { (name, state) -> tensors[name] = OnnxTensor.createTensor(env, state, stateShapes.getValue(name)) }
                embeddingSession.run(tensors).use { result ->
                    val embedding = FloatArray(DIM)
                    (result[0] as OnnxTensor).floatBuffer.get(embedding)
                    states.forEach { (name, state) ->
                        state.clear()
                        state.put((result.get("${name}_out").get() as OnnxTensor).floatBuffer)
                        state.rewind()
                    }
                    normalize(embedding)
                }
            } finally {
                tensors.values.forEach { it.close() }
            }
        }
    }

    fun embeddings(samples: FloatArray): List<FloatArray> {
        val frames = List(WARM_FRAMES - WINDOW) { FloatArray(MEL_BINS) } + mel(samples)
        if (frames.size < WARM_FRAMES) return emptyList()
        val stream = Stream()
        return (0..frames.size - STRIDE step STRIDE).map { stream.push(frames.subList(it, it + STRIDE)) }.drop(WARM_HOPS - 1)
    }

    @Synchronized
    override fun close() {
        melSession.close()
        embeddingSession.close()
    }

    companion object {
        const val MEL_BINS = 32
        const val WINDOW = 76
        const val STRIDE = 8
        const val WARM_HOPS = (WINDOW + STRIDE - 1) / STRIDE
        private const val WARM_FRAMES = WARM_HOPS * STRIDE
        private const val INPUT = "input_1"
        private val INPUT_SHAPE = longArrayOf(1, STRIDE.toLong(), MEL_BINS.toLong(), 1)
        const val DIM = 96
        const val STEP_SECONDS = 0.08f

        private fun floats(size: Int): FloatBuffer =
            ByteBuffer.allocateDirect(size * Float.SIZE_BYTES).order(ByteOrder.nativeOrder()).asFloatBuffer()

        fun normalize(v: FloatArray): FloatArray {
            var sum = 0f
            for (x in v) sum += x * x
            val norm = sqrt(sum) + 1e-9f
            return FloatArray(v.size) { v[it] / norm }
        }
    }
}
