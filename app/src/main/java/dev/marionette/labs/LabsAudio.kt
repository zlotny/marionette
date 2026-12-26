package dev.marionette.labs

import dev.marionette.core.Logger
import dev.marionette.voice.AudioSpec
import java.io.BufferedOutputStream
import java.io.File
import java.io.OutputStream
import java.util.concurrent.LinkedBlockingQueue

class LabsAudio(private val folder: String) {
    private val queue = LinkedBlockingQueue<ShortArray>(MAX_QUEUED)
    @Volatile private var started = false

    fun push(pcm: ShortArray, n: Int) {
        if (!started) start()
        queue.offer(pcm.copyOf(n))
    }

    fun cut() {
        if (started) queue.offer(CUT)
    }

    @Synchronized
    private fun start() {
        if (started) return
        started = true
        Thread(::run, "labs-$folder").apply { isDaemon = true }.start()
    }

    private fun run() {
        var out: OutputStream? = null
        var samples = 0L
        var generation = Labs.generation
        val bytes = ByteArray(AudioSpec.CHUNK_SAMPLES * 2)
        while (true) {
            val chunk = queue.take()
            if (chunk === CUT || samples >= SEGMENT_SAMPLES || generation != Labs.generation) {
                runCatching { out?.close() }
                out = null
                samples = 0
                generation = Labs.generation
                if (chunk === CUT) continue
            }
            if (out == null) {
                out = runCatching {
                    val dir = Labs.dir(folder)
                    dir.listFiles { f -> f.name.endsWith(".pcm") }?.sortedByDescending { it.name }?.drop((if (dir.usableSpace > MIN_FREE_BYTES) MAX_SEGMENTS else LOW_SPACE_SEGMENTS) - 1)?.forEach { it.delete() }
                    BufferedOutputStream(File(dir, "${System.currentTimeMillis() - chunk.size * 1000L / AudioSpec.SAMPLE_RATE}.pcm").outputStream(), 64 * 1024)
                }.onFailure { Logger.w("Labs audio segment failed", it) }.getOrNull() ?: continue
            }
            val buffer = if (chunk.size * 2 <= bytes.size) bytes else ByteArray(chunk.size * 2)
            for (i in chunk.indices) {
                val s = chunk[i].toInt()
                buffer[2 * i] = s.toByte()
                buffer[2 * i + 1] = (s shr 8).toByte()
            }
            val stream = out
            try {
                stream.write(buffer, 0, chunk.size * 2)
            } catch (e: java.io.IOException) {
                runCatching { stream.close() }
                out = null
            }
            samples += chunk.size
        }
    }

    private companion object {
        val CUT = ShortArray(0)
        const val MAX_QUEUED = 500
        const val SEGMENT_SAMPLES = AudioSpec.SAMPLE_RATE * 300L
        const val MAX_SEGMENTS = 288
        const val LOW_SPACE_SEGMENTS = 48
        const val MIN_FREE_BYTES = 8L * 1024 * 1024 * 1024
    }
}
