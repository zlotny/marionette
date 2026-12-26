package dev.marionette.voice

import dev.marionette.core.Logger
import dev.marionette.labs.Labs
import dev.marionette.voice.stt.OpenAiSpeechToText
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File

class CommandRecorder {
    private class Take(val at: Long, val meta: JSONObject) {
        val raw = ByteArrayOutputStream()
        val heard = ByteArrayOutputStream()
        val events = JSONArray()
        var samples = 0L
    }

    @Volatile private var take: Take? = null

    init {
        current = this
    }

    fun start(meta: JSONObject) {
        take = Take(System.currentTimeMillis(), meta)
    }

    fun push(raw: ShortArray, heard: ShortArray, n: Int) {
        val t = take ?: return
        synchronized(t) {
            if (t.samples >= MAX_SAMPLES) return
            write(t.raw, raw, n)
            write(t.heard, heard, n)
            t.samples += n
        }
    }

    fun event(name: String, value: Any? = null) {
        val t = take ?: return
        synchronized(t) { t.events.put(JSONObject().put("ms", t.samples * 1000 / AudioSpec.SAMPLE_RATE).put("event", name).put("value", value)) }
    }

    fun put(key: String, value: Any?) {
        val t = take ?: return
        synchronized(t) { t.meta.put(key, value) }
    }

    fun finish(transcript: String?) {
        val t = take ?: return
        take = null
        runCatching {
            val dir = Labs.dir("commands")
            val name = t.at.toString()
            synchronized(t) {
                t.meta.put("transcript", transcript).put("events", t.events).put("seconds", t.samples.toDouble() / AudioSpec.SAMPLE_RATE)
                File(dir, "$name-raw.wav").writeBytes(OpenAiSpeechToText.wav(t.raw.toByteArray()))
                File(dir, "$name-heard.wav").writeBytes(OpenAiSpeechToText.wav(t.heard.toByteArray()))
                File(dir, "$name.json").writeText(t.meta.toString(2))
            }
            dir.listFiles { f -> f.name.endsWith(".json") }?.sortedByDescending { it.name }?.drop(MAX_TAKES)?.forEach { old ->
                val stem = old.name.removeSuffix(".json")
                listOf("$stem.json", "$stem-raw.wav", "$stem-heard.wav").forEach { File(dir, it).delete() }
            }
        }.onFailure { Logger.w("Command recording failed", it) }
    }

    private fun write(out: ByteArrayOutputStream, pcm: ShortArray, n: Int) {
        for (i in 0 until n) {
            val s = pcm[i].toInt()
            out.write(s and 0xff)
            out.write((s shr 8) and 0xff)
        }
    }

    companion object {
        @Volatile private var current: CommandRecorder? = null

        fun note(name: String, value: Any? = null) = current?.event(name, value)

        private const val MAX_TAKES = 1_000
        private const val MAX_SAMPLES = AudioSpec.SAMPLE_RATE * 60L
    }
}
