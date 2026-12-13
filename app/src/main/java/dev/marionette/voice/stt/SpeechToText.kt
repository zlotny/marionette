package dev.marionette.voice.stt

interface SttSession {
    fun accept(pcm: ShortArray, count: Int)

    suspend fun finish(): String

    fun cancel()

    fun speech() = Unit

    fun speculate() = Unit

    fun dropSpeculation() = Unit

    fun endAudioAt(sample: Long?) = Unit

    val resumable: Boolean get() = false

    fun recorded(): ShortArray? = null
}

interface SpeechToText {
    val name: String

    fun isAvailable(): Boolean

    suspend fun start(language: String, extraLanguages: List<String>, onPartial: (String) -> Unit): SttSession
}

class SttException(message: String, val languageMissing: Boolean = false) : Exception(message)
