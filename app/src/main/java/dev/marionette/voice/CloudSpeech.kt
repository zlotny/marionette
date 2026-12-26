package dev.marionette.voice

import dev.marionette.core.EngineFailures
import dev.marionette.core.AppJson
import dev.marionette.core.Http
import dev.marionette.core.arr
import dev.marionette.core.await
import dev.marionette.core.obj
import dev.marionette.core.parseObject
import dev.marionette.core.string
import dev.marionette.core.strings
import dev.marionette.llm.toLlmException
import dev.marionette.settings.AppSettings
import dev.marionette.settings.TtsCloud
import dev.marionette.settings.TtsEngine
import dev.marionette.voice.phonon.Phonon
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

sealed interface SpeechSource {
    companion object {
        fun from(s: AppSettings): SpeechSource? = if (s.ttsEngine == TtsEngine.PHONON) PhononVoice.from(s) else CloudVoice.from(s)
    }
}

data class PhononVoice(val voices: Map<String, String>, val main: String) : SpeechSource {
    fun resolve(language: String): Pair<String, String> {
        val code = Phonon.code(language)
        voices[code]?.takeIf { it.isNotEmpty() && it != SAME_AS_MAIN }?.let { name -> return (Phonon.voiceLanguage(name) ?: Phonon.language(code)) to name }
        if (Phonon.supports(code)) return code to ""
        return if (code != Phonon.code(main)) resolve(main) else Phonon.language(code) to ""
    }

    companion object {
        const val SAME_AS_MAIN = "="

        fun from(s: AppSettings): PhononVoice? {
            if (!Phonon.installed()) return null
            return PhononVoice(s.phononVoices, s.language)
        }
    }
}

data class CloudVoice(val baseUrl: String, val key: String, val model: String, val voice: String) : SpeechSource {
    companion object {
        fun from(s: AppSettings): CloudVoice? {
            if (!s.cloudSpeech) return null
            val cloud = s.ttsCloud
            val model = s.ttsModel.ifBlank { cloud.defaultModel }
            val voice = s.ttsCloudVoice.ifBlank { if (model == cloud.defaultModel) cloud.defaultVoice else "" }
            return CloudVoice(cloud.baseUrl, s.ttsKey, model, voice)
        }
    }
}

class SpeechStream {
    val rate = CompletableDeferred<Int>()
    val data = Channel<ByteArray>(Channel.UNLIMITED)
}

data class SpeechModel(val id: String, val name: String, val voices: List<String>, val usdPerHour: Double? = null)

object CloudSpeech {
    private const val FIRST_CHUNK = 160
    private const val CHUNK = 600
    private const val SAMPLE_RATE = 24_000
    private const val READ_BYTES = 4096

    fun requestBody(voice: CloudVoice, text: String): JsonObject = buildJsonObject {
        put("model", voice.model)
        put("input", text)
        if (voice.voice.isNotBlank()) put("voice", voice.voice)
        put("response_format", "pcm")
    }

    suspend fun stream(voice: CloudVoice, text: String, target: SpeechStream, client: OkHttpClient = Http.tts) = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("${voice.baseUrl.trimEnd('/')}/audio/speech")
            .header("Authorization", "Bearer ${voice.key}")
            .post(AppJson.encodeToString(JsonObject.serializer(), requestBody(voice, text)).toRequestBody(Http.JSON))
            .build()
        try {
            client.newCall(request).await().use { response ->
                EngineFailures.tts(response.code.takeIf { !response.isSuccessful })
                if (!response.isSuccessful) throw response.toLlmException()
                target.rate.complete(sampleRate(response.header("Content-Type")))
                val source = response.body.source()
                val buffer = ByteArray(READ_BYTES)
                while (true) {
                    val read = source.read(buffer)
                    if (read < 0) break
                    if (read > 0) target.data.send(buffer.copyOf(read))
                }
            }
            target.data.close()
        } catch (e: Throwable) {
            target.rate.completeExceptionally(e)
            target.data.close(e)
            throw e
        }
    }

    fun sampleRate(contentType: String?): Int =
        contentType?.split(';')?.map { it.trim() }?.firstOrNull { it.startsWith("rate=") }?.removePrefix("rate=")?.toIntOrNull() ?: SAMPLE_RATE

    suspend fun models(cloud: TtsCloud, client: OkHttpClient = Http.client): List<SpeechModel> {
        if (cloud != TtsCloud.OPENROUTER) return cloud.models.map { SpeechModel(it, it, cloud.voices) }
        return withContext(Dispatchers.IO) {
            val request = Request.Builder().url("${cloud.baseUrl}/models?output_modalities=speech").get().build()
            client.newCall(request).await().use { response ->
                if (!response.isSuccessful) throw response.toLlmException()
                parseModels(response.body.string())
            }
        }
    }

    fun parseModels(body: String): List<SpeechModel> = parseObject(body)["data"].arr().orEmpty().mapNotNull { element ->
        val model = element.obj() ?: return@mapNotNull null
        val id = model.string("id") ?: return@mapNotNull null
        val pricing = model["pricing"].obj()
        SpeechModel(
            id,
            model.string("name") ?: id,
            model.strings("supported_voices"),
            VoiceModelCatalog.ttsUsdPerHour(pricing?.string("prompt")?.toDoubleOrNull(), pricing?.string("completion")?.toDoubleOrNull()),
        )
    }

    fun chunks(text: String): List<String> {
        val sentences = Regex("(?<=[.!?…;:])\\s+|\\n+").split(text.trim()).map { it.trim() }.filter { it.isNotEmpty() }
        val result = mutableListOf<String>()
        val current = StringBuilder()
        sentences.forEach { sentence ->
            val limit = if (result.isEmpty()) FIRST_CHUNK else CHUNK
            if (current.isNotEmpty() && current.length + sentence.length + 1 > limit) {
                result += current.toString()
                current.clear()
            }
            if (current.isNotEmpty()) current.append(' ')
            current.append(sentence)
        }
        if (current.isNotEmpty()) result += current.toString()
        return result
    }
}
