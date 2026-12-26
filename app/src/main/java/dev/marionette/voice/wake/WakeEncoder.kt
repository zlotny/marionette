package dev.marionette.voice.wake

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.content.res.AssetManager
import dev.marionette.core.Logger
import java.nio.ByteBuffer
import java.nio.ByteOrder

class WakeEncoder(assets: AssetManager) : AutoCloseable {
    private val env = OrtEnvironment.getEnvironment()
    private val options = OrtSession.SessionOptions().apply {
        setIntraOpNumThreads(1)
        runCatching { addXnnpack(mapOf("intra_op_num_threads" to "1")) }.onFailure { Logger.w("XNNPACK unavailable", it) }
    }
    private val session = env.createSession(assets.open("wake/wake_encoder.onnx").readBytes(), options)
    private val infos = session.inputInfo.filterKeys { it != INPUT }.mapValues { it.value.info as TensorInfo }
    private val input = buffer(HOP_SAMPLES * Float.SIZE_BYTES)
    private val silence = infos.mapValues { (_, info) -> buffer(bytes(info)) }

    init {
        val warm = Stream(silence)
        repeat(WARM_HOPS) { warm.push(FloatArray(HOP_SAMPLES), 0) }
    }

    fun stream(): Stream = Stream(
        silence.mapValues { (_, warm) ->
            buffer(warm.capacity()).also {
                it.put(warm.duplicate())
                it.rewind()
            }
        },
    )

    inner class Stream(private val states: Map<String, ByteBuffer>) {
        fun push(samples: FloatArray, from: Int): FloatArray = synchronized(this@WakeEncoder) {
            input.asFloatBuffer().put(samples, from, HOP_SAMPLES)
            val tensors = HashMap<String, OnnxTensor>()
            try {
                tensors[INPUT] = OnnxTensor.createTensor(env, input.asFloatBuffer(), INPUT_SHAPE)
                infos.forEach { (name, info) ->
                    val state = states.getValue(name)
                    tensors[name] = if (info.type == OnnxJavaType.INT64) OnnxTensor.createTensor(env, state.asLongBuffer(), info.shape) else OnnxTensor.createTensor(env, state.asFloatBuffer(), info.shape)
                }
                session.run(tensors).use { result ->
                    infos.keys.forEach { name ->
                        val state = states.getValue(name)
                        state.clear()
                        state.put((result.get("${name}_out").get() as OnnxTensor).byteBuffer)
                        state.rewind()
                    }
                    val embedding = FloatArray(SpeechEmbedder.DIM)
                    (result.get(OUTPUT).get() as OnnxTensor).floatBuffer.get(embedding)
                    SpeechEmbedder.normalize(embedding)
                }
            } finally {
                tensors.values.forEach { it.close() }
            }
        }
    }

    @Synchronized
    override fun close() = session.close()

    companion object {
        const val HOP_SAMPLES = 1280
        private const val WARM_HOPS = 25
        private const val INPUT = "chunk"
        private const val OUTPUT = "embedding"
        private val INPUT_SHAPE = longArrayOf(1, HOP_SAMPLES.toLong())

        private fun buffer(size: Int): ByteBuffer = ByteBuffer.allocateDirect(size).order(ByteOrder.nativeOrder())

        private fun bytes(info: TensorInfo): Int = info.shape.fold(1L) { size, side -> size * side }.toInt() * info.type.size
    }
}
