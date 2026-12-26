package dev.marionette.voice.wake

import dev.marionette.voice.AudioSpec
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import kotlin.math.log10
import kotlin.math.sqrt

data class Detection(val score: Float, val wake: Boolean, val stop: Boolean, val wakeVotes: Int = 0, val blocked: Boolean = false, val near: Boolean = false)

class AcousticWakeDetector(
    private val embedder: SpeechEmbedder,
    wakeTemplates: List<List<FloatArray>>,
    stopTemplates: List<List<FloatArray>> = emptyList(),
    speech: List<List<FloatArray>> = emptyList(),
    private val minPhraseDbfs: Float = Float.NEGATIVE_INFINITY,
    stopSpeech: List<List<FloatArray>> = emptyList(),
) {

    class Track(val template: List<FloatArray>, val limit: Float = Float.POSITIVE_INFINITY) {
        var lastHit = Int.MIN_VALUE / 2
        var lastNear = Int.MIN_VALUE / 2
        var previous = FloatArray(template.size) { Float.POSITIVE_INFINITY }
        var beforePrevious = FloatArray(template.size) { Float.POSITIVE_INFINITY }
        private var spare = FloatArray(template.size)

        fun push(frame: FloatArray): Float {
            val column = spare
            for (i in template.indices) {
                val cost = 1f - dot(template[i], frame)
                column[i] = if (i == 0) cost else cost + minOf(column[i - 1], previous[i - 1], beforePrevious[i - 1])
            }
            spare = beforePrevious
            beforePrevious = previous
            previous = column
            return column.last() / template.size
        }

        fun reset() {
            previous.fill(Float.POSITIVE_INFINITY)
            beforePrevious.fill(Float.POSITIVE_INFINITY)
        }
    }

    private val noise = NoiseProbe.embeddings(embedder)
    private val wakeTracks = wakeTemplates.filter { it.size >= MIN_TEMPLATE_FRAMES }.map { Track(it, limit(it, noise, speech)) }
    private val stopTracks = stopTemplates.filter { it.size >= MIN_TEMPLATE_FRAMES }.map { Track(it, limit(it, noise, speech + stopSpeech)) }
    private var hop = 0

    @Volatile var hops = 0L
        private set
    @Volatile var modelHops = 0L
        private set
    @Volatile var modelNanos = 0L
        private set
    private val levels = ArrayDeque<Float>()
    private val loud = ArrayDeque<Boolean>()
    private val pending = FloatArray(HOP_SAMPLES * 4)
    private var pendingCount = 0
    private val melInput = FloatArray(MEL_CONTEXT_SAMPLES + HOP_SAMPLES)
    private val melFrames = List(SpeechEmbedder.STRIDE) { FloatArray(SpeechEmbedder.MEL_BINS) }
    private val audio = FloatArray(MEL_CONTEXT_SAMPLES + SpeechEmbedder.WARM_HOPS * HOP_SAMPLES)
    private val stream = embedder.Stream()
    private var heardHops = 0
    private var unreadHops = 0
    private var framesSinceWake = Int.MAX_VALUE / 2
    private var framesSinceStop = Int.MAX_VALUE / 2
    private var quietHops = Int.MAX_VALUE / 2
    private val gate = SilenceGate(HOP_SAMPLES.toFloat() / AudioSpec.SAMPLE_RATE)

    val wakeArmed: Boolean get() = wakeTracks.isNotEmpty()

    fun reset() {
        wakeTracks.forEach { it.reset() }
        stopTracks.forEach { it.reset() }
        stream.reset()
        audio.fill(0f)
        heardHops = 0
        unreadHops = 0
        levels.clear()
        loud.clear()
        pendingCount = 0
        quietHops = Int.MAX_VALUE / 2
    }

    val stopArmed: Boolean get() = stopTracks.isNotEmpty()

    @Volatile var bestStopScore = Float.POSITIVE_INFINITY

    fun stopThreshold(threshold: Float): Float = maxOf(threshold, STOP_THRESHOLD)

    fun stopScore(frames: List<FloatArray>): Float = stopTracks.minOfOrNull { track ->
        val probe = Track(track.template)
        frames.minOfOrNull { probe.push(it) } ?: Float.POSITIVE_INFINITY
    } ?: Float.POSITIVE_INFINITY

    val wakeUsable: Int get() = wakeTracks.count { it.limit >= WakeSensitivity.MIN_THRESHOLD }

    fun accept(samples: FloatArray, threshold: Float, listenForStop: Boolean = false, listenForWake: Boolean = true): Detection? {
        var best: Float? = null
        var wake = false
        var stop = false
        var votes = 0
        var blocked = false
        var near = false
        var offset = 0
        while (offset < samples.size) {
            val take = minOf(samples.size - offset, pending.size - pendingCount)
            for (i in 0 until take) pending[pendingCount + i] = samples[offset + i] * 32768f
            pendingCount += take
            offset += take
            while (pendingCount >= HOP_SAMPLES) {
                processHop(threshold, listenForStop, listenForWake)?.let { hop ->
                    best = minOf(best ?: hop.score, hop.score)
                    wake = wake || hop.wake
                    stop = stop || hop.stop
                    votes = maxOf(votes, hop.wakeVotes)
                    blocked = blocked || hop.blocked
                    near = near || hop.near
                }
                pending.copyInto(pending, 0, HOP_SAMPLES, pendingCount)
                pendingCount -= HOP_SAMPLES
            }
        }
        return best?.let { Detection(it, wake && !stop, stop, votes, blocked && !wake && !stop, near && !stop) }
    }

    private fun processHop(threshold: Float, listenForStop: Boolean, listenForWake: Boolean): Detection? {
        audio.copyInto(audio, 0, HOP_SAMPLES, audio.size)
        pending.copyInto(audio, audio.size - HOP_SAMPLES, 0, HOP_SAMPLES)
        heardHops = minOf(heardHops + 1, SpeechEmbedder.WARM_HOPS)
        unreadHops = minOf(unreadHops + 1, SpeechEmbedder.WARM_HOPS + 1)
        hops++
        val quiet = gate.isQuiet(pending, HOP_SAMPLES)
        quietHops = if (quiet) quietHops + 1 else 0
        loud.addLast(!quiet)
        while (loud.size > SUSTAIN_HOPS) loud.removeFirst()
        levels.addLast(levelDbfs(pending, HOP_SAMPLES))
        while (levels.size > LEVEL_HOPS) levels.removeFirst()
        framesSinceWake++
        framesSinceStop++
        hop++
        if (heardHops < SpeechEmbedder.WARM_HOPS) return null
        if (!listenForStop) stopTracks.forEach { it.reset() }
        if (quietHops > WINDOW_HOPS) {
            wakeTracks.forEach { it.reset() }
            stopTracks.forEach { it.reset() }
            return null
        }
        val stopping = listenForStop && stopTracks.isNotEmpty()
        val waking = listenForWake && wakeTracks.isNotEmpty()
        if (!listenForWake) wakeTracks.forEach { it.reset() }
        if (!waking && !stopping) return null
        val frame = readAudio()
        val wakeScores = if (waking) wakeTracks.map { it.push(frame) } else emptyList()
        val stopScores = if (stopping) stopTracks.map { it.push(frame) } else emptyList()
        val wakeScore = wakeScores.minOrNull() ?: Float.POSITIVE_INFINITY
        val stopScore = stopScores.minOrNull() ?: Float.POSITIVE_INFINITY
        if (stopScore < bestStopScore) bestStopScore = stopScore
        val stopVotes = votes(stopTracks, stopScores, stopThreshold(threshold))
        val wakeVotes = if (waking) votes(wakeTracks, wakeScores, threshold) else 0
        val stopHit = stopVotes > 0
        val audible = levels.max() >= minPhraseDbfs && loud.count { it } >= MIN_LOUD_HOPS
        val wakeHit = wakeVotes >= minOf(VOTES, wakeTracks.size) && audible
        val near = waking && audible && nearVotes(wakeScores, maxOf(threshold, NEAR_THRESHOLD)) >= VOTES
        val stop = stopVotes > 0 && stopHit && framesSinceStop * SpeechEmbedder.STEP_SECONDS > REFRACTORY_SECONDS
        val wake = !stop && wakeVotes > 0 && wakeHit && framesSinceWake * SpeechEmbedder.STEP_SECONDS > REFRACTORY_SECONDS
        if (stop) framesSinceStop = 0
        if (wake) framesSinceWake = 0
        val blocked = !wake && framesSinceWake * SpeechEmbedder.STEP_SECONDS > REFRACTORY_SECONDS &&
            wakeScores.any { it < threshold }
        return Detection(minOf(wakeScore, stopScore), wake, stop, wakeVotes, blocked, near)
    }

    private fun readAudio(): FloatArray {
        val started = System.nanoTime()
        if (unreadHops > SpeechEmbedder.WARM_HOPS) stream.reset()
        var frame = FloatArray(0)
        for (back in minOf(unreadHops, SpeechEmbedder.WARM_HOPS) downTo 1) {
            val start = audio.size - back * HOP_SAMPLES - MEL_CONTEXT_SAMPLES
            audio.copyInto(melInput, 0, start, start + melInput.size)
            embedder.melTail(melInput, melFrames)
            frame = stream.push(melFrames)
            modelHops++
        }
        unreadHops = 0
        modelNanos += System.nanoTime() - started
        return frame
    }

    private fun votes(tracks: List<Track>, scores: List<Float>, threshold: Float): Int {
        scores.indices.forEach { if (scores[it] < minOf(threshold, tracks[it].limit)) tracks[it].lastHit = hop }
        return tracks.count { hop - it.lastHit < VOTE_HOPS }
    }

    private fun nearVotes(scores: List<Float>, threshold: Float): Int {
        scores.forEachIndexed { i, score -> if (score < threshold) wakeTracks[i].lastNear = hop }
        return wakeTracks.count { hop - it.lastNear < VOTE_HOPS }
    }

    companion object {
        private const val NEAR_THRESHOLD = 0.17f
        private const val HOP_SAMPLES = 1280
        private const val MEL_CONTEXT_SAMPLES = 480
        private const val MIN_TEMPLATE_FRAMES = 3
        private const val REFRACTORY_SECONDS = 1.5f
        private const val WINDOW_HOPS = SpeechEmbedder.WINDOW * 160 / HOP_SAMPLES + 1
        private const val NOISE_MARGIN = 0.05f
        private const val SPEECH_MARGIN = 0f
        private const val VOTES = 2
        private const val STOP_THRESHOLD = 0.16f
        private const val VOTE_HOPS = 4
        private const val LEVEL_HOPS = 20
        private const val SUSTAIN_HOPS = 12
        private const val MIN_LOUD_HOPS = 3
        fun levelDbfs(pcm: FloatArray, count: Int, offset: Int = 0): Float {
            var sum = 0.0
            for (i in offset until offset + count) {
                val s = pcm[i] / 32768f
                sum += s * s
            }
            return 20 * log10(sqrt(sum / count).toFloat() + 1e-9f)
        }

        fun noiseLimit(template: List<FloatArray>, noise: List<FloatArray>, margin: Float = NOISE_MARGIN): Float {
            val track = Track(template)
            return noise.minOfOrNull { track.push(it) }?.minus(margin) ?: Float.POSITIVE_INFINITY
        }

        fun limit(template: List<FloatArray>, noise: List<FloatArray>, speech: List<List<FloatArray>>): Float =
            speech.fold(noiseLimit(template, noise)) { acc, frames -> minOf(acc, noiseLimit(template, frames, SPEECH_MARGIN)) }

        private fun dot(a: FloatArray, b: FloatArray): Float {
            var s = 0f
            for (i in a.indices) s += a[i] * b[i]
            return s
        }

        class Take(val pcm: ShortArray, val template: List<FloatArray>)

        fun buildTakes(embedder: SpeechEmbedder, pcm: ShortArray): List<Take> {
            val samples = FloatArray(pcm.size) { pcm[it].toFloat() }
            val rate = AudioSpec.SAMPLE_RATE
            val noise = NoiseProbe.embeddings(embedder)
            return EnergySegmenter.segments(samples, rate).map { (start, end) ->
                val a = maxOf(0, ((start - 0.5f) * rate).toInt())
                val b = minOf(samples.size, ((end + 0.2f) * rate).toInt())
                Take(pcm.copyOfRange(a, b), embedder.embeddings(samples.copyOfRange(a, b)))
            }.filter { it.template.size >= MIN_TEMPLATE_FRAMES && noiseLimit(it.template, noise) >= WakeSensitivity.MIN_THRESHOLD }
        }

        fun save(file: File, templates: List<List<FloatArray>>) {
            val temp = File(file.parentFile, "${file.name}.tmp")
            DataOutputStream(temp.outputStream().buffered()).use { out ->
                out.writeInt(templates.size)
                templates.forEach { t ->
                    out.writeInt(t.size)
                    t.forEach { frame -> frame.forEach(out::writeFloat) }
                }
            }
            temp.renameTo(file)
        }

        fun load(file: File): List<List<FloatArray>> {
            if (!file.exists()) return emptyList()
            DataInputStream(file.inputStream().buffered()).use { input ->
                return List(input.readInt()) {
                    List(input.readInt()) { FloatArray(SpeechEmbedder.DIM) { input.readFloat() } }
                }
            }
        }
    }
}
