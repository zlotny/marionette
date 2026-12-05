package dev.marionette.voice.stt

import android.media.AudioFormat
import android.os.Build
import android.os.ParcelFileDescriptor
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.audio.AudioSource
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.GenerativeModel
import com.google.mlkit.genai.speechrecognition.SpeechRecognition
import com.google.mlkit.genai.speechrecognition.SpeechRecognizer
import com.google.mlkit.genai.speechrecognition.SpeechRecognizerOptions
import com.google.mlkit.genai.speechrecognition.SpeechRecognizerResponse
import com.google.mlkit.genai.speechrecognition.speechRecognizerOptions
import com.google.mlkit.genai.speechrecognition.speechRecognizerRequest
import dev.marionette.core.Logger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.io.OutputStream
import java.util.Locale

enum class OnDeviceState { CHECKING, UNAVAILABLE, DOWNLOADABLE, DOWNLOADING, AVAILABLE }

object GeminiOnDevice {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private var recognizer: Pair<String, SpeechRecognizer>? = null
    private var model: GenerativeModel? = null

    private val _speech = MutableStateFlow(OnDeviceState.CHECKING)
    val speech: StateFlow<OnDeviceState> = _speech.asStateFlow()
    private val _cleanup = MutableStateFlow(OnDeviceState.CHECKING)
    val cleanup: StateFlow<OnDeviceState> = _cleanup.asStateFlow()

    val supported: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    fun refresh(language: String) {
        if (!supported) {
            _speech.value = OnDeviceState.UNAVAILABLE
            _cleanup.value = OnDeviceState.UNAVAILABLE
            return
        }
        scope.launch {
            _speech.value = runCatching { state(recognizer(language).checkStatus()) }
                .onFailure { Logger.w("On-device speech status failed", it) }.getOrDefault(OnDeviceState.UNAVAILABLE)
            _cleanup.value = runCatching { state(generator().checkStatus()) }
                .onFailure { Logger.w("Gemini Nano status failed", it) }.getOrDefault(OnDeviceState.UNAVAILABLE)
            Logger.i("On-device Gemini: speech ${_speech.value}, Nano ${_cleanup.value}")
        }
    }

    fun downloadSpeech(language: String) = scope.launch {
        runCatching { recognizer(language).download().collect { _speech.value = progress(it) ?: _speech.value } }
            .onFailure { Logger.w("On-device speech download failed", it) }
        refresh(language)
    }

    fun downloadCleanup(language: String) = scope.launch {
        runCatching { generator().download().collect { _cleanup.value = progress(it) ?: _cleanup.value } }
            .onFailure { Logger.w("Gemini Nano download failed", it) }
        refresh(language)
    }

    private fun progress(status: DownloadStatus): OnDeviceState? = when (status) {
        is DownloadStatus.DownloadCompleted -> OnDeviceState.AVAILABLE
        is DownloadStatus.DownloadFailed -> OnDeviceState.DOWNLOADABLE
        else -> OnDeviceState.DOWNLOADING
    }

    private fun state(status: Int): OnDeviceState = when (status) {
        FeatureStatus.AVAILABLE -> OnDeviceState.AVAILABLE
        FeatureStatus.DOWNLOADABLE -> OnDeviceState.DOWNLOADABLE
        FeatureStatus.DOWNLOADING -> OnDeviceState.DOWNLOADING
        else -> OnDeviceState.UNAVAILABLE
    }

    private fun locale(language: String): Locale = language.takeIf { it.isNotBlank() }?.let(Locale::forLanguageTag) ?: Locale.getDefault()

    suspend fun recognizer(language: String): SpeechRecognizer = lock.withLock {
        val tag = locale(language).toLanguageTag()
        recognizer?.takeIf { it.first == tag }?.let { return it.second }
        recognizer?.second?.let { runCatching { it.close() } }
        val options = speechRecognizerOptions {
            locale = locale(language)
            preferredMode = SpeechRecognizerOptions.Mode.MODE_ADVANCED
        }
        SpeechRecognition.getClient(options).also { recognizer = tag to it }
    }

    private fun generator(): GenerativeModel = model ?: Generation.getClient().also { model = it }

    suspend fun clean(text: String): String {
        if (_cleanup.value != OnDeviceState.AVAILABLE || text.split(' ').count { it.isNotBlank() } < MIN_CLEAN_WORDS) return text
        val started = System.currentTimeMillis()
        val cleaned = withTimeoutOrNull(CLEAN_TIMEOUT_MILLIS) {
            runCatching { generator().generateContent(CLEAN_PROMPT + text).candidates.firstOrNull()?.text?.trim() }
                .onFailure { Logger.w("Gemini Nano cleanup failed", it) }.getOrNull()
        }
        Logger.i("Transcript cleanup ${if (cleaned.isNullOrBlank()) "skipped" else "done"} in ${System.currentTimeMillis() - started} ms")
        return cleaned?.takeIf { it.isNotBlank() && it.length <= text.length * 2 } ?: text
    }

    suspend fun title(input: String, reply: String): String? {
        if (_cleanup.value != OnDeviceState.AVAILABLE) return null
        val prompt = TITLE_PROMPT + "User: " + input.take(TITLE_INPUT_CHARS) + "\nAssistant: " + reply.take(TITLE_INPUT_CHARS)
        return withTimeoutOrNull(TITLE_TIMEOUT_MILLIS) {
            runCatching { generator().generateContent(prompt).candidates.firstOrNull()?.text }
                .onFailure { Logger.w("Gemini Nano title failed", it) }.getOrNull()
        }?.lineSequence()?.firstOrNull()?.trim()?.trim('"', '*', '.', ' ')?.takeIf { it.isNotBlank() && it.length <= TITLE_MAX_CHARS }
    }

    private const val TITLE_INPUT_CHARS = 600
    private const val TITLE_MAX_CHARS = 60
    private const val TITLE_TIMEOUT_MILLIS = 10_000L
    private val TITLE_PROMPT = "Write a title of 2 to 6 words for this conversation, in the language of the user's message. Output only the title, with no quotes or final period.\n\n"
    private const val MIN_CLEAN_WORDS = 6
    private const val CLEAN_TIMEOUT_MILLIS = 4_000L
    private val CLEAN_PROMPT = """
        Clean up this speech transcript of a request to a phone assistant. Remove fillers, false starts, repetitions and self-corrections (keep the corrected version). Fix punctuation and obvious recognition errors. Keep the language, the meaning, every name, number and detail. Do not answer, summarize or add anything. Output only the cleaned text.

        Transcript:
    """.trimIndent() + "\n"
}

class MlKitSpeechToText(private val cacheDir: File) : SpeechToText {
    override val name = "Gemini on device"

    override fun isAvailable(): Boolean = GeminiOnDevice.speech.value == OnDeviceState.AVAILABLE

    override suspend fun start(language: String, extraLanguages: List<String>, onPartial: (String) -> Unit): SttSession =
        Session(GeminiOnDevice.recognizer(language), onPartial, cacheDir)

    private class Stream(val out: OutputStream, val source: AudioSource, val after: Stream?) {
        val blocks = Channel<ByteArray>(Channel.UNLIMITED)
        val done = CompletableDeferred<Unit>()
        @Volatile var failed = false
        @Volatile var partial = ""
        @Volatile var partials = 0
    }

    private class Session(
        private val recognizer: SpeechRecognizer,
        private val onPartial: (String) -> Unit,
        private val cacheDir: File,
    ) : SttSession {
        private val started = System.currentTimeMillis()
        private val audio = ByteArrayOutputStream()
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val finals = StringBuilder()
        @Volatile private var error: Throwable? = null
        @Volatile private var closed = false
        @Volatile private var stream: Stream? = null
        @Volatile private var cancelled = false
        private val streams = ArrayList<Stream>()
        private var closeOffset = 0
        private var reopens = 0
        private var attempts = 0
        private var loudChunks = 0
        private val bytes = ByteArray(AUDIO_CHUNK_BYTES)
        private val block = ByteArrayOutputStream()

        private fun text(): String = synchronized(finals) { listOf(finals.toString(), stream?.partial.orEmpty()).filter { it.isNotBlank() }.joinToString(" ") }

        private fun begin(from: Int? = null) {
            val pipe = ParcelFileDescriptor.createPipe()
            val format = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(SAMPLE_RATE).setChannelMask(AudioFormat.CHANNEL_IN_MONO).build()
            val previous = stream ?: streams.lastOrNull()
            val current = Stream(ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]), AudioSource.fromPfd(pipe[0], AudioSource.Mode.STREAMING, format), previous)
            stream = current
            synchronized(streams) { streams += current }
            block.reset()
            val preroll = synchronized(audio) { audio.toByteArray().let { it.copyOfRange(from?.coerceIn(0, it.size) ?: maxOf(0, it.size - PREROLL_BYTES), it.size) } }
            current.blocks.trySend(preroll)
            val at = System.currentTimeMillis() - started
            Logger.i("Gemini on device stream ${streams.size} starts at $at ms${if (from != null) " (resumed)" else ""}")
            scope.launch {
                try {
                    for (chunk in current.blocks) {
                        if (current.failed || current.done.isCompleted) break
                        current.out.write(chunk)
                    }
                } catch (e: IOException) {
                    current.failed = true
                } finally {
                    runCatching { current.out.close() }
                }
            }
            scope.launch {
                try {
                    current.after?.let { withTimeoutOrNull(PREVIOUS_WAIT_MILLIS) { it.done.await() } }
                    recognizer.startRecognition(speechRecognizerRequest { audioSource = current.source }).collect { response ->
                        when (response) {
                            is SpeechRecognizerResponse.PartialTextResponse -> {
                                current.partials++
                                current.partial = response.text
                                onPartial(text())
                            }
                            is SpeechRecognizerResponse.FinalTextResponse -> {
                                synchronized(finals) {
                                    if (response.text.isNotBlank()) finals.append(if (finals.isEmpty()) "" else " ").append(response.text.trim())
                                    current.partial = ""
                                }
                                onPartial(text())
                            }
                            is SpeechRecognizerResponse.ErrorResponse -> {
                                current.failed = true
                                error = response.e
                                Logger.w("Gemini on device stream ${streams.size} error after ${System.currentTimeMillis() - started} ms: ${response.e.message}")
                            }
                            else -> Unit
                        }
                    }
                } catch (e: Exception) {
                    if (e !is kotlinx.coroutines.CancellationException) error = e
                    current.failed = true
                } finally {
                    Logger.i("Gemini on device stream ended: ${current.partials} partials, failed=${current.failed}")
                    current.done.complete(Unit)
                    current.blocks.close()
                    runCatching { current.source.close() }
                    if (stream === current && current.failed) {
                        stream = null
                        loudChunks = 0
                    }
                }
            }
        }

        override fun accept(pcm: ShortArray, count: Int) {
            val size = minOf(count * 2, bytes.size)
            var sum = 0.0
            for (i in 0 until size / 2) {
                val s = pcm[i].toInt()
                sum += (s / 32768.0) * (s / 32768.0)
                bytes[2 * i] = s.toByte()
                bytes[2 * i + 1] = (s shr 8).toByte()
            }
            synchronized(audio) { audio.write(bytes, 0, size) }
            val loud = size > 0 && System.currentTimeMillis() - started >= BEEP_IGNORE_MILLIS && kotlin.math.sqrt(sum / (size / 2)) >= SPEECH_RMS
            if (closed) {
                if (cancelled || reopens >= MAX_REOPENS) return
                loudChunks = if (loud) loudChunks + 1 else 0
                if (loudChunks >= SPEECH_CHUNKS) {
                    reopens++
                    loudChunks = 0
                    closed = false
                    begin(from = closeOffset)
                }
                return
            }
            val current = stream
            if (current == null) {
                loudChunks = if (loud) loudChunks + 1 else 0
                if (loudChunks >= SPEECH_CHUNKS && attempts < MAX_ATTEMPTS) {
                    attempts++
                    begin()
                }
                return
            }
            if (current.failed || current.done.isCompleted) return
            block.write(bytes, 0, size)
            if (block.size() < BLOCK_BYTES) return
            current.blocks.trySend(block.toByteArray())
            block.reset()
        }

        private fun closeInput() {
            if (closed) return
            closed = true
            loudChunks = 0
            closeOffset = synchronized(audio) { audio.size() }
            stream?.let { current ->
                if (block.size() > 0) current.blocks.trySend(block.toByteArray())
                current.blocks.close()
            }
        }

        override val resumable: Boolean get() = true

        override suspend fun finish(): String {
            delay(SETTLE_MILLIS)
            closeInput()
            val all = synchronized(streams) { streams.toList() }
            if (all.isNotEmpty() && withTimeoutOrNull(FINISH_TIMEOUT_MILLIS) { all.forEach { it.done.await() } } == null) {
                runCatching { recognizer.stopRecognition() }
                withTimeoutOrNull(STOP_WAIT_MILLIS) { all.forEach { it.done.await() } }
            }
            cancelled = true
            scope.cancel()
            val streamed = text()
            Logger.i("Gemini on device streamed ${streamed.length} chars from ${audio.size()} bytes in ${streams.size} streams")
            if (streamed.isNotBlank()) return streamed
            val whole = oneShot()
            Logger.i("Gemini on device one-shot gave ${whole.length} chars")
            if (whole.isNotBlank()) return whole
            error?.let { throw SttException(it.message ?: "On-device recognition failed") }
            return ""
        }

        override fun cancel() {
            cancelled = true
            closeInput()
            val active = stream != null
            scope.launch { if (active) runCatching { recognizer.stopRecognition() } }.invokeOnCompletion { scope.cancel() }
        }

        private suspend fun oneShot(): String {
            val pcm = synchronized(audio) { audio.toByteArray() }
            if (pcm.isEmpty()) return ""
            val file = File(cacheDir, "gemini-${System.nanoTime()}.wav")
            return try {
                file.writeBytes(wav(pcm))
                val source = AudioSource.fromFile(file)
                val parts = StringBuilder()
                try {
                    withTimeoutOrNull(ONE_SHOT_TIMEOUT_MILLIS) {
                        recognizer.startRecognition(speechRecognizerRequest { audioSource = source }).collect { response ->
                            when (response) {
                                is SpeechRecognizerResponse.FinalTextResponse -> if (response.text.isNotBlank()) parts.append(if (parts.isEmpty()) "" else " ").append(response.text.trim())
                                is SpeechRecognizerResponse.ErrorResponse -> Logger.w("Gemini on device one-shot error: ${response.e.message}")
                                else -> Unit
                            }
                        }
                    }
                } finally {
                    runCatching { source.close() }
                }
                parts.toString()
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                Logger.w("Gemini on device one-shot failed", e)
                ""
            } finally {
                file.delete()
            }
        }

        private fun wav(pcm: ByteArray): ByteArray {
            val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
                put("RIFF".toByteArray()); putInt(36 + pcm.size); put("WAVE".toByteArray())
                put("fmt ".toByteArray()); putInt(16); putShort(1); putShort(1); putInt(SAMPLE_RATE); putInt(SAMPLE_RATE * 2); putShort(2); putShort(16)
                put("data".toByteArray()); putInt(pcm.size)
            }
            return header.array() + pcm
        }

        private companion object {
            const val AUDIO_CHUNK_BYTES = 16_000
            const val FINISH_TIMEOUT_MILLIS = 4_000L
            const val STOP_WAIT_MILLIS = 1_000L
            const val ONE_SHOT_TIMEOUT_MILLIS = 8_000L
            const val BLOCK_BYTES = 3_200
            const val SETTLE_MILLIS = 400L
            const val PREROLL_BYTES = 25_600
            const val BEEP_IGNORE_MILLIS = 700L
            const val SPEECH_RMS = 0.02
            const val SPEECH_CHUNKS = 2
            const val MAX_ATTEMPTS = 2
            const val MAX_REOPENS = 6
            const val PREVIOUS_WAIT_MILLIS = 2_000L
            const val SAMPLE_RATE = 16_000
        }
    }
}
