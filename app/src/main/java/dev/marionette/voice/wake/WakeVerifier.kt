package dev.marionette.voice.wake

import android.os.Build
import android.os.PerformanceHintManager
import android.os.Process
import android.os.SystemClock
import dev.marionette.core.Logger
import dev.marionette.labs.Labs
import dev.marionette.voice.AudioSpec
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.ceil
import org.json.JSONObject

class WakeVerifier(
    private val encoder: WakeEncoder,
    private val rules: Rules,
    private val templates: List<List<FloatArray>>,
    private val hints: PerformanceHintManager?,
    private val onWake: (hit: Detection, score: Float) -> Unit,
    private val onVeto: (hit: Detection, score: Float) -> Unit,
) : AutoCloseable {
    data class Rules(val veto: Float, val rescue: Float)

    class Profile(val templates: List<List<FloatArray>>, val rules: Rules, val worstEnrolled: Float, val nearestSpeech: Float)

    private var pace: PerformanceHintManager.Session? = null
    private val worker = Executors.newSingleThreadExecutor { task ->
        Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                pace = runCatching { hints?.createHintSession(intArrayOf(Process.myTid()), TARGET_NANOS) }.getOrNull()
            }
            task.run()
            pace?.close()
        }, "wake-check")
    }
    private var hopsLeft = 0
    private var session: Session? = null
    private var wokeAt = 0L

    @Volatile var checks = 0L
        private set
    @Volatile var checkedHops = 0L
        private set
    @Volatile var checkNanos = 0L
        private set

    private inner class Session {
        val stream = encoder.stream()
        val scorer = Scorer(templates)
        var hit: Detection? = null
        var near: Detection? = null
        var score = Float.POSITIVE_INFINITY
        var best = Float.POSITIVE_INFINITY
        var done = false
        var openNanos = 0L
    }

    fun accept(chunk: FloatArray, count: Int, detection: Detection?, recent: () -> FloatArray) {
        val near = detection?.near == true || detection?.wake == true
        if (near) {
            if (hopsLeft == 0) start(recent()) else push(chunk.copyOf(count))
            hopsLeft = TAIL_HOPS
        } else if (hopsLeft > 0) {
            push(chunk.copyOf(count))
            hopsLeft--
        } else {
            return
        }
        val ends = hopsLeft == 0
        submit {
            val s = session ?: return@submit
            if (detection?.wake == true) s.hit = detection
            if (near) s.near = detection
            decide(s)
            if (ends) finish(s)
        }
    }

    fun reset() {
        if (hopsLeft == 0) return
        hopsLeft = 0
        submit { session = null }
    }

    private fun start(samples: FloatArray) {
        checks++
        submit {
            session = Session()
            read(samples)
        }
    }

    private fun push(samples: FloatArray) = submit { read(samples) }

    private fun read(samples: FloatArray) {
        val s = session ?: return
        if (s.done) return
        val started = System.nanoTime()
        for (from in 0..samples.size - WakeEncoder.HOP_SAMPLES step WakeEncoder.HOP_SAMPLES) {
            s.score = s.scorer.push(s.stream.push(samples, from))
            checkedHops++
        }
        s.best = minOf(s.best, s.score)
        val worked = System.nanoTime() - started
        checkNanos += worked
        if (samples.size == CONTEXT_SAMPLES) s.openNanos = worked
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) runCatching { pace?.reportActualWorkDuration(worked.coerceAtLeast(1)) }
    }

    private fun decide(s: Session) {
        if (s.done || SystemClock.elapsedRealtime() - wokeAt < REFRACTORY_MILLIS) return
        val hit = s.hit
        val source = hit ?: s.near ?: return
        if (hit != null && s.score < rules.veto || s.score < rules.rescue) {
            s.done = true
            wokeAt = SystemClock.elapsedRealtime()
            Logger.i("Wake check passed: ${s.score} (${if (hit != null) "both stages" else "second stage"}, first stage ${source.score})")
            note(s, "wake")
            onWake(source.copy(wake = true, blocked = false), s.score)
        }
    }

    private fun finish(s: Session) {
        val hit = s.hit
        if (!s.done) note(s, if (hit != null) "veto" else "near")
        if (!s.done && hit != null) {
            Logger.i("Wake check failed: best ${s.best}, first stage ${hit.score}")
            onVeto(hit, s.best)
        }
        session = null
    }

    private fun note(s: Session, result: String) {
        if (Labs.logs) Labs.append("wake-checks.jsonl", JSONObject().put("result", result).put("first", (s.hit ?: s.near)?.score).put("votes", s.hit?.wakeVotes).put("second", s.score).put("best", s.best).put("openMillis", s.openNanos / 1_000_000))
    }

    private fun submit(task: () -> Unit) {
        if (!worker.isShutdown) worker.execute { runCatching(task).onFailure { Logger.e("Wake check failed", it) } }
    }

    override fun close() {
        worker.shutdown()
    }

    class Scorer(private val templates: List<List<FloatArray>>) {
        private val tracks = templates.map { AcousticWakeDetector.Track(it) }
        private val recent = ArrayDeque<FloatArray>()

        fun push(frame: FloatArray): Float {
            recent.addLast(FloatArray(tracks.size) { tracks[it].push(frame) })
            while (recent.size > VOTE_HOPS) recent.removeFirst()
            val lowest = FloatArray(tracks.size) { track -> recent.minOf { it[track] } }
            lowest.sort()
            return lowest[minOf(VOTES - 1, lowest.size - 1)]
        }
    }

    companion object {
        const val CONTEXT_SAMPLES = 10 * WakeEncoder.HOP_SAMPLES
        const val MIN_TEMPLATES = 3
        private const val TAIL_HOPS = 6
        private const val TARGET_NANOS = 10_000_000L
        private const val REFRACTORY_MILLIS = 1_500L
        private const val VOTES = 2
        private const val VOTE_HOPS = 4
        private const val VETO = 0.38f
        private const val RESCUE = 0.30f
        private const val VETO_MARGIN = 0.07f
        private const val SPEECH_MARGIN = 0.05f
        private const val PROBE_LEAD_HOPS = 4
        private const val PROBE_TAIL_HOPS = 3

        fun profile(encoder: WakeEncoder, folder: File): Profile? {
            val takes = folder.listFiles { f -> f.name.startsWith("enroll-") && f.extension == "wav" }.orEmpty().sortedBy { it.name }
            val templates = mutableListOf<List<FloatArray>>()
            val probes = mutableListOf<List<FloatArray>>()
            for (take in takes) {
                val pcm = WakeHitRecorder.samples(take)
                val stream = encoder.stream()
                val padded = FloatArray(pcm.size + PROBE_TAIL_HOPS * WakeEncoder.HOP_SAMPLES) { if (it < pcm.size) pcm[it] / 32768f else 0f }
                val frames = (0..padded.size - WakeEncoder.HOP_SAMPLES step WakeEncoder.HOP_SAMPLES).map { stream.push(padded, it) }
                for ((start, end) in EnergySegmenter.segments(pcm, AudioSpec.SAMPLE_RATE)) {
                    val from = (start / SpeechEmbedder.STEP_SECONDS).toInt()
                    val to = minOf(ceil(end / SpeechEmbedder.STEP_SECONDS).toInt(), frames.size)
                    templates += frames.subList(from, to)
                    probes += frames.subList(maxOf(0, from - PROBE_LEAD_HOPS), minOf(frames.size, to + PROBE_TAIL_HOPS))
                }
            }
            if (templates.size < MIN_TEMPLATES) return null
            val worst = probes.indices.maxOf { i -> best(templates.filterIndexed { j, _ -> j != i }, probes[i]) }
            val speech = folder.listFiles { f -> f.name.startsWith("speech-") && f.extension == "wav" }.orEmpty().minOfOrNull { file ->
                val pcm = WakeHitRecorder.samples(file)
                val stream = encoder.stream()
                val samples = FloatArray(pcm.size) { pcm[it] / 32768f }
                best(templates, (0..samples.size - WakeEncoder.HOP_SAMPLES step WakeEncoder.HOP_SAMPLES).map { stream.push(samples, it) })
            } ?: Float.POSITIVE_INFINITY
            return Profile(templates, rules(worst, speech), worst, speech)
        }

        fun rules(worstEnrolled: Float, nearestSpeech: Float): Rules =
            Rules(veto = maxOf(VETO, worstEnrolled + VETO_MARGIN), rescue = minOf(RESCUE, nearestSpeech - SPEECH_MARGIN))

        private fun best(templates: List<List<FloatArray>>, frames: List<FloatArray>): Float {
            val scorer = Scorer(templates)
            return frames.minOf { scorer.push(it) }
        }
    }
}
