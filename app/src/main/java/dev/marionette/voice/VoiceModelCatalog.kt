package dev.marionette.voice

enum class Accuracy { EXCELLENT, GOOD, FAIR, POOR }

enum class ModelTag { RECOMMENDED, FASTEST, CHEAPEST, SLOW }

data class SttBenchmark(val id: String, val errorPercent: Double, val latencySeconds: Double, val usdPerHour: Double, val tags: Set<ModelTag> = emptySet()) {
    val accuracy: Accuracy get() = when {
        errorPercent <= 3.5 -> Accuracy.EXCELLENT
        errorPercent <= 5.0 -> Accuracy.GOOD
        errorPercent <= 8.0 -> Accuracy.FAIR
        else -> Accuracy.POOR
    }
}

data class TtsBenchmark(val id: String, val firstAudioSeconds: Double, val usdPer1kChars: Double, val englishOnly: Boolean = false, val tags: Set<ModelTag> = emptySet()) {
    val usdPerHour: Double get() = usdPer1kChars * VoiceModelCatalog.CHARS_PER_HOUR / 1000
    val allTags: Set<ModelTag> get() = if (firstAudioSeconds >= VoiceModelCatalog.SLOW_SECONDS) tags + ModelTag.SLOW else tags
}

object VoiceModelCatalog {
    const val CHARS_PER_HOUR = 54_000
    const val SLOW_SECONDS = 1.5
    private const val AUDIO_TOKENS_PER_SECOND = 25
    private const val CHARS_PER_TOKEN = 4

    val stt = listOf(
        SttBenchmark("cohere/transcribe-2", 3.1, 0.69, 0.09, setOf(ModelTag.RECOMMENDED)),
        SttBenchmark("assemblyai/universal-3-6-pro", 4.2, 0.54, 0.30, setOf(ModelTag.FASTEST)),
        SttBenchmark("cohere/transcribe-2-nano", 4.5, 0.61, 0.03),
        SttBenchmark("openai/gpt-transcribe", 4.5, 0.82, 0.27),
        SttBenchmark("assemblyai/universal-3-5-pro", 4.5, 0.63, 0.30),
        SttBenchmark("google/chirp-3", 4.5, 2.76, 0.96),
        SttBenchmark("mistralai/voxtral-mini-transcribe-3-0", 5.2, 0.67, 0.21),
        SttBenchmark("mistralai/voxtral-small-transcribe-3-0", 5.2, 0.69, 0.24),
        SttBenchmark("openai/gpt-4o-mini-transcribe", 5.5, 0.82, 0.13),
        SttBenchmark("qwen/qwen-audio-3.1-asr-flash", 5.9, 3.0, 0.013, setOf(ModelTag.CHEAPEST)),
        SttBenchmark("openai/whisper-1", 5.9, 1.49, 0.36),
        SttBenchmark("microsoft/mai-transcribe-2.5", 6.2, 0.58, 0.10),
        SttBenchmark("microsoft/mai-transcribe-2", 6.6, 0.79, 0.10),
        SttBenchmark("google/gemini-3.5-transcribe", 6.9, 2.21, 0.32),
        SttBenchmark("mistralai/voxtral-mini-transcribe", 7.3, 0.61, 0.18),
        SttBenchmark("openai/gpt-4o-transcribe", 7.6, 0.93, 0.25),
        SttBenchmark("openai/whisper-large-v3", 7.6, 1.58, 0.027),
        SttBenchmark("qwen/qwen3-asr-1.7b", 8.0, 1.14, 0.027),
        SttBenchmark("elevenlabs/scribe-v2", 9.0, 0.84, 0.22),
        SttBenchmark("openai/whisper-large-v3-turbo", 9.0, 2.27, 0.024),
        SttBenchmark("nvidia/nemotron-3.5-transcribe", 10.0, 0.70, 0.06),
        SttBenchmark("x-ai/grok-stt-2.0", 10.7, 0.82, 0.10),
        SttBenchmark("fish-audio/transcribe-1-pro", 40.1, 0.82, 0.36),
    )

    val tts = listOf(
        TtsBenchmark("hexgrad/kokoro-82m", 0.30, 0.0006, englishOnly = true, tags = setOf(ModelTag.FASTEST, ModelTag.CHEAPEST)),
        TtsBenchmark("elevenlabs/eleven-turbo-v2.5", 0.33, 0.02),
        TtsBenchmark("fish-audio/s1", 0.36, 0.015),
        TtsBenchmark("fish-audio/s2-pro", 0.37, 0.015),
        TtsBenchmark("fish-audio/s2.1-pro", 0.37, 0.015),
        TtsBenchmark("x-ai/grok-voice-tts-1.0", 0.38, 0.015, tags = setOf(ModelTag.RECOMMENDED)),
        TtsBenchmark("elevenlabs/eleven-flash-v2.5", 0.43, 0.02),
        TtsBenchmark("elevenlabs/eleven-flash-v2", 0.45, 0.02, englishOnly = true),
        TtsBenchmark("elevenlabs/eleven-turbo-v2", 0.49, 0.02, englishOnly = true),
        TtsBenchmark("mistralai/voxtral-mini-tts-2603", 0.50, 0.016),
        TtsBenchmark("qwen/qwen-audio-3.0-tts-plus", 0.69, 0.02),
        TtsBenchmark("microsoft/mai-voice-2.1-flash", 0.72, 0.015),
        TtsBenchmark("deepgram/aura-2", 0.72, 0.03, englishOnly = true),
        TtsBenchmark("deepgram/flux-tts", 0.72, 0.045, englishOnly = true),
        TtsBenchmark("elevenlabs/eleven-v3-conversational", 0.81, 0.02),
        TtsBenchmark("elevenlabs/eleven-v4-turbo", 0.87, 0.02),
        TtsBenchmark("microsoft/mai-voice-2.1", 1.0, 0.022),
        TtsBenchmark("microsoft/mai-voice-2-flash", 1.05, 0.015),
        TtsBenchmark("microsoft/mai-voice-2", 1.09, 0.022),
        TtsBenchmark("elevenlabs/eleven-multilingual-v2", 1.18, 0.04),
        TtsBenchmark("elevenlabs/eleven-v4", 1.31, 0.04),
        TtsBenchmark("elevenlabs/eleven-v3", 1.35, 0.04),
        TtsBenchmark("qwen/qwen-audio-3.0-tts-flash", 1.6, 0.015),
        TtsBenchmark("google/gemini-3.8-flash-lite-tts", 1.99, 0.011),
        TtsBenchmark("canopylabs/orpheus-3b-0.1-ft", 2.3, 0.007, englishOnly = true),
        TtsBenchmark("google/gemini-3.8-flash-tts", 2.51, 0.015),
        TtsBenchmark("google/gemini-3.1-flash-tts-preview", 3.4, 0.033),
        TtsBenchmark("sesame/csm-1b", 14.7, 0.007, englishOnly = true),
    )

    fun stt(ref: String): SttBenchmark? = find(stt, ref) { it.id }

    fun tts(ref: String): TtsBenchmark? = find(tts, ref) { it.id }

    fun ttsUsdPerHour(promptPrice: Double?, completionPrice: Double?): Double? {
        val prompt = promptPrice ?: return null
        val completion = completionPrice ?: 0.0
        if (prompt <= 0 && completion <= 0) return null
        return if (completion > 0) {
            completion * AUDIO_TOKENS_PER_SECOND * 3600 + prompt * CHARS_PER_HOUR / CHARS_PER_TOKEN
        } else {
            prompt * CHARS_PER_HOUR
        }
    }

    private fun <T> find(items: List<T>, ref: String, id: (T) -> String): T? {
        val key = ref.trim().lowercase()
        if (key.isEmpty()) return null
        return items.firstOrNull { id(it) == key } ?: items.firstOrNull { !key.contains('/') && id(it).substringAfter('/') == key }
    }
}
