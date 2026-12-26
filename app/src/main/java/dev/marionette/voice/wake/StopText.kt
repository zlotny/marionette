package dev.marionette.voice.wake

import android.icu.text.Transliterator
import java.text.Normalizer

object StopText {
    private const val MAX_WORDS = 6
    private const val MAX_ERROR = 0.35f
    private val latin: Transliterator? by lazy { runCatching { Transliterator.getInstance("Any-Latin; Latin-ASCII") }.getOrNull() }

    fun matches(transcript: String, labels: List<String>, ignored: List<String>): Boolean {
        val skip = ignored.flatMap(::words).toSet()
        val heard = collapse(words(transcript).filter { it !in skip })
        if (heard.isEmpty() || words(transcript).size > MAX_WORDS) return false
        return labels.any { label -> collapse(words(label).filter { it !in skip }).let { it.isNotEmpty() && it == heard } }
    }

    fun contains(transcript: String, labels: List<String>, ignored: List<String>): Boolean {
        val skip = ignored.flatMap(::words).toSet()
        val heard = words(transcript).filter { it !in skip }
        return labels.any { label ->
            val phrase = words(label).filter { it !in skip }
            val target = phrase.joinToString("")
            target.isNotEmpty() && (maxOf(1, phrase.size - 1)..phrase.size + 1).any { size ->
                heard.windowed(size).any { distance(target, it.joinToString("")) <= MAX_ERROR * target.length }
            }
        }
    }

    private fun distance(a: String, b: String): Int {
        var previous = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val current = IntArray(b.length + 1)
            current[0] = i
            for (j in 1..b.length) current[j] = minOf(previous[j] + 1, current[j - 1] + 1, previous[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            previous = current
        }
        return previous[b.length]
    }

    fun words(text: String): List<String> =
        Normalizer.normalize(romanize(text).lowercase(), Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.isNotEmpty() }

    private fun romanize(text: String): String = latin?.let { synchronized(it) { it.transliterate(text) } } ?: text

    private fun collapse(words: List<String>): List<String> = words.filterIndexed { i, w -> i == 0 || words[i - 1] != w }
}
