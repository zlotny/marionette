package dev.marionette.voice.stt

import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import dev.marionette.core.Logger
import dev.marionette.voice.AudioSpec
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.concurrent.LinkedBlockingQueue

class AndroidSpeechToText(private val context: Context) : SpeechToText {
    override val name = "android"
    private val main = Handler(Looper.getMainLooper())

    override fun isAvailable(): Boolean = Build.VERSION.SDK_INT >= 33 &&
        (SpeechRecognizer.isOnDeviceRecognitionAvailable(context) || SpeechRecognizer.isRecognitionAvailable(context))

    override suspend fun start(language: String, extraLanguages: List<String>, onPartial: (String) -> Unit): SttSession = withContext(Dispatchers.Main) {
        if (Build.VERSION.SDK_INT < 33) throw SttException("Android 13 or newer is required for on-device speech recognition.")
        val onDevice = SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
        val session = Session(onDevice, language, extraLanguages, onPartial)
        session.begin()
        Logger.i("Android STT started (onDevice=$onDevice, language=${language.ifBlank { "default" }}, switch=${extraLanguages.joinToString().ifBlank { "off" }})")
        session
    }

    private fun intent(onDevice: Boolean, language: String, extraLanguages: List<String>, source: ParcelFileDescriptor): Intent {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, source)
            .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
            .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
            .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, AudioSpec.SAMPLE_RATE)
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 10_000L)
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 10_000L)
        if (language.isNotBlank()) intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
        if (onDevice) intent.putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        if (extraLanguages.isNotEmpty() && Build.VERSION.SDK_INT >= 34) {
            val primary = language.ifBlank { Locale.getDefault().toLanguageTag() }
            intent.putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_SWITCH, RecognizerIntent.LANGUAGE_SWITCH_HIGH_PRECISION)
            intent.putStringArrayListExtra(RecognizerIntent.EXTRA_LANGUAGE_SWITCH_ALLOWED_LANGUAGES, ArrayList(listOf(primary) + extraLanguages))
        }
        return intent
    }

    private inner class Session(
        private val onDevice: Boolean,
        private val language: String,
        private val extraLanguages: List<String>,
        private val onPartial: (String) -> Unit,
    ) : SttSession {
        private val result = CompletableDeferred<String>()
        private val heard = mutableListOf<String>()
        @Volatile private var segment: Segment? = null
        @Volatile private var closed = false
        @Volatile private var cancelled = false
        private var restarts = 0

        fun begin() {
            val next = Segment()
            segment = next
            try {
                next.recognizer.setRecognitionListener(next.listener)
                next.recognizer.startListening(intent(onDevice, language, extraLanguages, next.readSide))
            } catch (e: Exception) {
                next.close()
                throw SttException("Speech recognition did not start: ${e.message}")
            }
        }

        private fun joined(partial: String = ""): String = (heard + partial).filter { it.isNotBlank() }.joinToString(" ").trim()

        private fun ended(segment: Segment, text: String) {
            if (segment !== this.segment || result.isCompleted || cancelled) return
            if (closed || restarts >= MAX_RESTARTS) {
                result.complete(joined(text))
                return
            }
            if (text.isNotBlank()) heard += text
            restarts++
            Logger.i("Android STT ended before the app endpoint, listening again")
            segment.close()
            runCatching { begin() }.onFailure {
                Logger.w("Android STT restart failed", it)
                result.complete(joined())
            }
        }

        private inner class Segment {
            val recognizer: SpeechRecognizer = if (onDevice) SpeechRecognizer.createOnDeviceSpeechRecognizer(context) else SpeechRecognizer.createSpeechRecognizer(context)
            private val pipe = ParcelFileDescriptor.createPipe()
            val readSide: ParcelFileDescriptor = pipe[0]
            private val output: OutputStream = ParcelFileDescriptor.AutoCloseOutputStream(pipe[1])
            @Volatile var latestPartial = ""
            @Volatile private var audioClosed = false
            private val queue = LinkedBlockingQueue<ByteArray>()
            private val writer = Thread({
                try {
                    while (true) {
                        val chunk = queue.take()
                        if (chunk.isEmpty()) break
                        output.write(chunk)
                    }
                } catch (_: IOException) {
                } catch (_: InterruptedException) {
                } finally {
                    runCatching { output.close() }
                }
            }, "stt-writer").apply { start() }

            val listener = object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) = Unit
                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() = Unit
                override fun onEvent(eventType: Int, params: Bundle?) = Unit

                override fun onPartialResults(partialResults: Bundle?) {
                    if (result.isCompleted || cancelled || segment !== this@Segment) return
                    text(partialResults)?.takeIf { it.isNotBlank() }?.let {
                        latestPartial = it
                        onPartial(joined(it))
                    }
                }

                override fun onResults(results: Bundle?) {
                    ended(this@Segment, text(results)?.takeIf { it.isNotBlank() } ?: latestPartial)
                }

                override fun onError(error: Int) {
                    Logger.w("Android STT error $error")
                    if (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT || (closed && latestPartial.isNotBlank())) {
                        ended(this@Segment, latestPartial)
                    } else if (!result.isCompleted && segment === this@Segment) {
                        if (heard.isNotEmpty() || latestPartial.isNotBlank()) result.complete(joined(latestPartial))
                        else result.completeExceptionally(SttException(errorName(error), languageMissing = error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE))
                    }
                }
            }

            fun offer(bytes: ByteArray) {
                if (!audioClosed) queue.offer(bytes)
            }

            fun closeAudio() {
                if (audioClosed) return
                audioClosed = true
                queue.offer(ByteArray(0))
            }

            fun close() {
                closeAudio()
                main.post {
                    runCatching { recognizer.cancel() }
                    runCatching { recognizer.destroy() }
                    runCatching { readSide.close() }
                }
            }
        }

        override fun accept(pcm: ShortArray, count: Int) {
            if (closed) return
            val bytes = ByteBuffer.allocate(count * 2).order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until count) bytes.putShort(pcm[i])
            segment?.offer(bytes.array())
        }

        override suspend fun finish(): String {
            closed = true
            val last = segment
            last?.closeAudio()
            main.post { runCatching { last?.recognizer?.stopListening() } }
            try {
                val text = withTimeoutOrNull(FINISH_TIMEOUT_MILLIS) { result.await() } ?: joined(segment?.latestPartial.orEmpty())
                return text.trim()
            } finally {
                segment?.close()
            }
        }

        override fun cancel() {
            cancelled = true
            closed = true
            result.cancel()
            segment?.close()
        }

        private fun text(bundle: Bundle?): String? =
            bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
    }

    companion object {
        private const val FINISH_TIMEOUT_MILLIS = 6_000L
        private const val MAX_RESTARTS = 5
        private const val SUPPORT_TIMEOUT_MILLIS = 3_000L

        fun downloadLanguage(context: Context, language: String): Boolean {
            if (Build.VERSION.SDK_INT < 33 || !SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) return false
            val recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            return runCatching { recognizer.triggerModelDownload(languageIntent(language)) }
                .onFailure { Logger.w("Speech model download failed", it) }
                .also { recognizer.destroy() }
                .isSuccess
        }

        suspend fun languageInstalled(context: Context, language: String): Boolean? = withContext(Dispatchers.Main) {
            if (Build.VERSION.SDK_INT < 34 || !SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) return@withContext null
            val recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            val tag = language.ifBlank { Locale.getDefault().toLanguageTag() }
            val answer = CompletableDeferred<Boolean?>()
            recognizer.checkRecognitionSupport(languageIntent(language), context.mainExecutor, object : RecognitionSupportCallback {
                override fun onSupportResult(support: RecognitionSupport) {
                    answer.complete(support.installedOnDeviceLanguages.any { it.equals(tag, ignoreCase = true) })
                }

                override fun onError(error: Int) {
                    answer.complete(null)
                }
            })
            try {
                withTimeoutOrNull(SUPPORT_TIMEOUT_MILLIS) { answer.await() }
            } finally {
                recognizer.destroy()
            }
        }

        private fun languageIntent(language: String) = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .apply { if (language.isNotBlank()) putExtra(RecognizerIntent.EXTRA_LANGUAGE, language) }

        fun errorName(code: Int): String = when (code) {
            SpeechRecognizer.ERROR_AUDIO -> "audio error"
            SpeechRecognizer.ERROR_CLIENT -> "client error"
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "missing permission"
            SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "network error"
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "recognizer busy"
            SpeechRecognizer.ERROR_SERVER -> "server error"
            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> "language not supported"
            SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "language not downloaded"
            SpeechRecognizer.ERROR_TOO_MANY_REQUESTS -> "too many requests"
            else -> "error $code"
        }
    }
}
