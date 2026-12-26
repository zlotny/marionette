package dev.marionette.voice

import dev.marionette.audio.CallModes
import android.content.Context
import dev.marionette.voice.phonon.Phonon
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.AudioFormat
import android.media.AudioTrack
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import dev.marionette.audio.AudioRoute
import dev.marionette.audio.AudioRoutes
import dev.marionette.core.Logger
import dev.marionette.voice.wake.StopText
import android.os.Build
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.ChannelResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class Speaker(private val context: Context, private val routes: AudioRoutes? = null) {
    private val voiceCache = java.util.concurrent.ConcurrentHashMap<String, android.speech.tts.Voice>()

    @Volatile private var tts: TextToSpeech? = null
    @Volatile private var ready = CompletableDeferred<Boolean>()
    private val waiting = ConcurrentHashMap<String, CompletableDeferred<Unit>>()
    @Volatile private var stopSignal = CompletableDeferred<Unit>()
    @Volatile private var systemText = ""
    @Volatile private var cloudChunk = ""
    @Volatile private var window: String? = null
    @Volatile private var epoch = 0
    @Volatile private var rangeBase = -1
    private val spoken = ArrayDeque<Pair<Long, String>>()
    private val audio = context.getSystemService(AudioManager::class.java)
    private val defaultAttributes = attributes(AudioAttributes.USAGE_ASSISTANT)

    fun warmUp() {
        if (tts != null) return
        val init = CompletableDeferred<Boolean>().also { ready = it }
        tts = TextToSpeech(context) { status ->
            init.complete(status == TextToSpeech.SUCCESS)
        }.apply {
            setAudioAttributes(defaultAttributes)
            setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) = Unit

                override fun onRangeStart(utteranceId: String?, start: Int, end: Int, frame: Int) {
                    systemText.takeIf { end <= it.length }?.let { remember(it.substring(start, end)) }
                    val base = rangeBase
                    if (base >= 0) {
                        VoiceBus.speech { it.copy(spokenTo = base + start, aheadTo = base + end) }
                        VoiceBus.speechLevel(0.55f + 0.45f * ((end - start) / 8f).coerceAtMost(1f))
                    }
                }
                override fun onDone(utteranceId: String?) {
                    utteranceId?.let { waiting.remove(it)?.complete(Unit) }
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    utteranceId?.let { waiting.remove(it)?.complete(Unit) }
                }

                override fun onStop(utteranceId: String?, interrupted: Boolean) {
                    utteranceId?.let { waiting.remove(it)?.complete(Unit) }
                }
            })
        }
    }

    private val tap = PlaybackTap()

    fun recentPlayback(): FloatArray? = tap.recent(ECHO_BEFORE_SAMPLES, ECHO_AFTER_SAMPLES)

    fun echoReference(out: ShortArray, count: Int): Boolean = tap.reference(out, count)

    fun spokePhrase(words: Set<String>): Boolean {
        if (words.isEmpty()) return false
        val since = System.currentTimeMillis() - ECHO_MILLIS
        val heard = StopText.words(window ?: cloudChunk).toMutableSet()
        synchronized(spoken) { spoken.filter { it.first >= since }.forEach { heard += StopText.words(it.second) } }
        return heard.containsAll(words)
    }

    fun spokeRecently(words: Set<String>): Boolean {
        if (words.isEmpty()) return false
        if (StopText.words(window ?: cloudChunk).any { it in words }) return true
        val since = System.currentTimeMillis() - ECHO_MILLIS
        return synchronized(spoken) { spoken.any { (at, text) -> at >= since && StopText.words(text).any { it in words } } }
    }

    private fun remember(text: String) = synchronized(spoken) {
        val now = System.currentTimeMillis()
        spoken.addLast(now to text)
        while (spoken.isNotEmpty() && spoken.first().first < now - ECHO_MILLIS) spoken.removeFirst()
    }

    suspend fun voices(): List<Voice> {
        warmUp()
        if (withTimeoutOrNull(ENGINE_READY_MILLIS) { ready.await() } != true) return emptyList()
        return runCatching { tts?.voices?.filterNot { it.isNetworkConnectionRequired }?.sortedBy { it.name } }.getOrNull().orEmpty()
    }

    suspend fun speaks(language: String): Boolean {
        warmUp()
        if (withTimeoutOrNull(ENGINE_READY_MILLIS) { ready.await() } != true) return false
        val locale = language.takeIf { it.isNotBlank() }?.let(Locale::forLanguageTag) ?: Locale.getDefault()
        return (tts?.isLanguageAvailable(locale) ?: TextToSpeech.LANG_NOT_SUPPORTED) >= TextToSpeech.LANG_AVAILABLE
    }

    fun ticket(): Int = epoch

    @Volatile var silent = false
        private set

    @Volatile var cut = false
        private set

    suspend fun speak(text: String, language: String, voiceName: String, rate: Float, cloud: SpeechSource? = null, route: AudioRoute = AudioRoute.PHONE, ticket: Int = epoch, gain: Float = 1f) {
        silent = false
        cut = false
        if (text.isBlank()) return
        val stop = CompletableDeferred<Unit>().also { stopSignal = it }
        if (ticket != epoch) return
        if (audio.mode in CallModes.PHONE) {
            cut = true
            return
        }
        val output = Output(route, attributes(route.speechUsage), routes?.info(route.output), gain) { change ->
            if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) stop.complete(Unit)
        }
        VoiceBus.speech { SpeechProgress(text, rate = rate) }
        Logger.i("Speech route: ${route.device?.id ?: "phone"}, usage ${route.speechUsage}, output ${route.output?.type}")
        Logger.ux("route", "${route.device?.id ?: "phone"} ${route.speechUsage} ${route.output?.type}")
        try {
            if (cloud != null) {
                audio.requestAudioFocus(output.focus)
                val rest = try {
                    speakCloud(text, language, cloud, rate, stop, output)
                } finally {
                    audio.abandonAudioFocusRequest(output.focus)
                }
                if (rest.isEmpty() || stop.isCompleted) return
                speakSystem(rest.joinToString(" "), language, voiceName, rate, output, stop, base = text.indexOf(rest.first().take(12)).coerceAtLeast(0))
                return
            }
            speakSystem(text, language, voiceName, rate, output, stop)
        } finally {
            cut = stop.isCompleted && ticket == epoch
            rangeBase = -1
            VoiceBus.speechLevel(0f)
            VoiceBus.speech { SpeechProgress() }
        }
    }

    private class Output(val route: AudioRoute, val attributes: AudioAttributes, val device: AudioDeviceInfo?, val gain: Float, onFocus: (Int) -> Unit = {}) {
        val focus: AudioFocusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(attributes)
            .setOnAudioFocusChangeListener(onFocus)
            .build()
        val tailMillis: Long get() = Earcons.latencyMillis(route, device).toLong()
    }

    private suspend fun speakCloud(text: String, language: String, cloud: SpeechSource, rate: Float, stop: CompletableDeferred<Unit>, output: Output): List<String> = coroutineScope {
        val chunks = CloudSpeech.chunks(text)
        val offsets = chunkOffsets(text, chunks)
        val started = System.currentTimeMillis()
        val streams = Channel<SpeechStream>(capacity = 1)
        val producer = launch {
            chunks.forEach { chunk ->
                val stream = SpeechStream()
                streams.send(stream)
                val result = runCatching {
                    when (cloud) {
                        is CloudVoice -> CloudSpeech.stream(cloud, chunk, stream)
                        is PhononVoice -> cloud.resolve(language).let { (lang, name) -> Phonon.stream(chunk, lang, name, stream) }
                    }
                }
                if (result.isFailure) {
                    result.exceptionOrNull()?.takeIf { cloud is PhononVoice }?.let { Logger.w("Phonon speech failed", it) }
                    return@launch
                }
            }
            streams.close()
        }
        var played = 0
        val player = Player(output, rate, tap)
        val meter = launch(Dispatchers.Default) { meter(player) }
        try {
            while (!stop.isCompleted) {
                val stream = select<SpeechStream?> {
                    streams.onReceiveCatching { it.getOrNull() }
                    stop.onAwait { null }
                } ?: break
                cloudChunk = chunks.getOrElse(played) { "" }
                val ok = try {
                    val at = offsets.getOrElse(played) { 0 }
                    val length = chunks.getOrElse(played) { "" }.length
                    play(stream, player, stop, firstWaitMillis = if (played == 0) FIRST_AUDIO_MILLIS else null, mark = at to length) {
                        if (played == 0) Logger.i("Cloud speech first audio after ${System.currentTimeMillis() - started} ms")
                    }
                } finally {
                    cloudChunk = ""
                }
                if (!ok) {
                    withContext(Dispatchers.IO) { player.finish(stop) }
                    val from = nextSentence(text, player.spokenChar() ?: offsets.getOrElse(played) { 0 }, offsets.getOrElse(played) { 0 })
                    return@coroutineScope listOf(text.substring(from).trim()).filter { it.isNotEmpty() }
                }
                played++
            }
            withContext(Dispatchers.IO) { player.finish(stop) }
        } finally {
            producer.cancel()
            meter.cancel()
            player.release()
        }
        if (stop.isCompleted) emptyList() else chunks.drop(played)
    }

    private fun nextSentence(text: String, spoken: Int, chunkStart: Int): Int {
        if (spoken <= chunkStart) return chunkStart.coerceIn(0, text.length)
        val end = (minOf(spoken, text.length) - 1 downTo chunkStart).firstOrNull { i -> text[i] in SENTENCE_ENDS && (i == text.lastIndex || text[i + 1].isWhitespace()) }
        return if (end == null) chunkStart else end + 1
    }

    private class Mark(val start: Long, val textStart: Int, val textLength: Int, @Volatile var end: Long? = null)

    private inner class Player(private val output: Output, private val rate: Float, private val tap: PlaybackTap) {
        private fun onRelease() {
            window?.let { remember(it) }
            window = null
        }

        @Volatile private var track: AudioTrack? = null
        private val marks = ArrayList<Mark>()
        private var plannedFrames = 0L

        fun mark(textStart: Int, textLength: Int) = synchronized(marks) {
            marks.lastOrNull()?.let { if (it.end == null) it.end = frames }
            marks.add(Mark(frames, textStart, textLength))
        }

        fun endMark() = synchronized(marks) { marks.lastOrNull()?.let { if (it.end == null) it.end = frames } }

        fun plan(textStart: Int, textLength: Int, count: Long) = synchronized(marks) {
            marks.add(Mark(plannedFrames, textStart, textLength, plannedFrames + count))
            plannedFrames += count
        }

        fun spokenChar(): Int? {
            val current = track ?: return null
            val head = current.playbackHeadPosition.toLong() and 0xFFFFFFFFL
            synchronized(marks) {
                val mark = marks.lastOrNull { it.start <= head } ?: return null
                val written = frames - mark.start
                val total = mark.end?.let { it - mark.start } ?: maxOf(written, estimateFrames(mark.textLength))
                if (total <= 0) return mark.textStart
                val limit = if (mark.end == null) written.toFloat() / total else 1f
                val share = ((head - mark.start).toFloat() / total).coerceIn(0f, limit)
                return mark.textStart + (share * mark.textLength).toInt()
            }
        }

        private fun estimateFrames(chars: Int): Long {
            val done = marks.filter { it.end != null && it.textLength > 0 }
            val perChar = if (done.isEmpty()) sampleRate / NATURAL_CHARS_PER_SECOND else done.sumOf { it.end!! - it.start }.toFloat() / done.sumOf { it.textLength }
            return (chars * perChar).toLong()
        }
        private val levels = ArrayDeque<Pair<Long, Float>>()
        private var boost: SpeechBoost? = null

        fun boost(bytes: ByteArray, size: Int) {
            boost?.process(bytes, size)
        }

        fun measure(bytes: ByteArray, size: Int) {
            val window = (sampleRate / 50).coerceAtLeast(1)
            val samples = size / 2
            synchronized(levels) {
                var start = 0
                while (start < samples) {
                    val end = minOf(start + window, samples)
                    var sum = 0.0
                    for (i in start until end) {
                        val v = ((bytes[2 * i + 1].toInt() shl 8) or (bytes[2 * i].toInt() and 0xFF)).toShort() / 32768.0
                        sum += v * v
                    }
                    levels.addLast((frames + end) to kotlin.math.sqrt(sum / (end - start)).toFloat())
                    start = end
                }
            }
        }

        fun level(): Float? {
            val head = (track ?: return null).playbackHeadPosition.toLong() and 0xFFFFFFFFL
            var last: Float? = null
            synchronized(levels) { while (levels.isNotEmpty() && levels.first().first <= head) last = levels.removeFirst().second }
            return last
        }
        private var sampleRate = 0
        private var frames = 0L

        fun track(rate: Int): AudioTrack {
            track?.takeIf { sampleRate == rate }?.let { return it }
            if (track != null) synchronized(marks) { marks.clear() }
            release()
            val format = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(rate)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build()
            val minBuffer = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
            return AudioTrack.Builder()
                .setAudioAttributes(output.attributes)
                .setAudioFormat(format)
                .setBufferSizeInBytes(minBuffer * 4)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
                .also { created ->
                    output.device?.let(created::setPreferredDevice)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) runCatching { created.setStartThresholdInFrames(minBuffer / 2 / 2) }
                    created.play()
                    tap.start(rate) { created.playbackHeadPosition.toLong() and 0xFFFFFFFFL }
                    track = created
                    sampleRate = rate
                    if (output.gain != 1f) boost = boost ?: SpeechBoost(output.gain)
                    stretcher = if (this.rate != 1f) Stretcher(rate, this.rate) else null
                    frames = 0L
                    synchronized(levels) { levels.clear() }
                }
        }

        private var stretcher: Stretcher? = null

        fun emit(bytes: ByteArray, size: Int, stop: CompletableDeferred<Unit>) {
            val stretch = stretcher
            if (stretch == null) write(bytes, size, stop) else stretch.process(bytes, size)?.let { write(it, it.size, stop) }
        }

        private fun write(bytes: ByteArray, size: Int, stop: CompletableDeferred<Unit>) {
            val current = track ?: return
            boost(bytes, size)
            measure(bytes, size)
            tap.write(bytes, size)
            var offset = 0
            while (offset < size && !stop.isCompleted) {
                val count = current.write(bytes, offset, size - offset)
                if (count <= 0) break
                offset += count
            }
            frames += size / 2
        }

        suspend fun finish(stop: CompletableDeferred<Unit>) {
            val current = track ?: return
            if (!stop.isCompleted) stretcher?.end()?.let { write(it, it.size, stop) }
            if (!stop.isCompleted && frames > 0) {
                val drainMillis = (frames * 1000 / sampleRate).toLong() + DRAIN_MARGIN_MILLIS
                withTimeoutOrNull(drainMillis) {
                    while (current.playbackHeadPosition < frames && !stop.isCompleted) delay(POLL_MILLIS)
                }
                if (!stop.isCompleted && output.tailMillis > 0) withTimeoutOrNull(output.tailMillis) { stop.await() }
            }
            release()
        }

        fun release() {
            tap.end()
            onRelease()
            boost?.let {
                Logger.i("Speech level: ${it.summary()}")
                Logger.ux("speech_level", it.summary())
            }
            boost = null
            synchronized(levels) { levels.clear() }
            val current = track ?: return
            track = null
            runCatching { current.pause(); current.flush() }
            current.release()
        }
    }

    private suspend fun play(
        stream: SpeechStream,
        player: Player,
        stop: CompletableDeferred<Unit>,
        firstWaitMillis: Long? = null,
        mark: Pair<Int, Int>? = null,
        onFirstAudio: () -> Unit = {},
    ): Boolean = withContext(Dispatchers.IO) {
        val sampleRate = try {
            val waited = withTimeoutOrNull(firstWaitMillis ?: Long.MAX_VALUE) {
                select<Int?> {
                    stream.rate.onAwait { it }
                    stop.onAwait { null }
                } ?: return@withTimeoutOrNull null
            }
            if (waited == null && !stop.isCompleted && firstWaitMillis != null) {
                Logger.w("Cloud speech gave no audio in $firstWaitMillis ms, using the phone voice")
                return@withContext false
            }
            waited ?: return@withContext true
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Logger.w("Cloud speech failed", e)
            return@withContext false
        }
        player.track(sampleRate)
        mark?.let { (start, length) -> player.mark(start, length) }
        var written = 0L
        var carry: Byte? = null
        while (!stop.isCompleted) {
            val received = select<ChannelResult<ByteArray>?> {
                stream.data.onReceiveCatching { it }
                stop.onAwait { null }
            } ?: break
            if (received.isClosed) {
                received.exceptionOrNull()?.let {
                    Logger.w("Cloud speech failed", it)
                    return@withContext false
                }
                break
            }
            var bytes = received.getOrThrow()
            carry?.let { bytes = byteArrayOf(it) + bytes }
            carry = if (bytes.size % 2 == 1) bytes.last() else null
            val size = bytes.size - bytes.size % 2
            if (written == 0L && size > 0) onFirstAudio()
            player.emit(bytes, size, stop)
            written += size / 2
        }
        if (mark != null) player.endMark()
        true
    }

    private suspend fun speakSystem(text: String, language: String, voiceName: String, rate: Float, output: Output, stop: CompletableDeferred<Unit>, retry: Boolean = true, base: Int = 0) {
        warmUp()
        if (withTimeoutOrNull(ENGINE_READY_MILLIS) { ready.await() } != true) {
            Logger.w("Speech engine unavailable")
            reconnect()
            if (retry) {
                delay(RECONNECT_DELAY_MILLIS)
                speakSystem(text, language, voiceName, rate, output, stop, retry = false, base = base)
            } else {
                silent = true
            }
            return
        }
        val engine = tts ?: return
        val locale = language.takeIf { it.isNotBlank() }?.let(Locale::forLanguageTag) ?: Locale.getDefault()
        val voice = voiceName.takeIf { it.isNotBlank() }?.let { name ->
            voiceCache[name] ?: runCatching { engine.voices?.firstOrNull { it.name == name } }.getOrNull()?.also { voiceCache[name] = it }
        }
        if (voice != null) engine.voice = voice else engine.language = locale
        engine.setSpeechRate(rate)
        engine.setAudioAttributes(output.attributes)
        val own = output.gain != 1f || (output.device != null && (output.route.car || routes?.systemPlaysOn(output.route, output.attributes) == false))
        val id = UUID.randomUUID().toString()
        val done = CompletableDeferred<Unit>()
        waiting[id] = done
        audio.requestAudioFocus(output.focus)
        systemText = text
        val accepted = try {
            if (own) speakToDevice(engine, text, id, output, stop, base)
            else {
                rangeBase = base
                VoiceBus.speech { it.copy(spokenTo = base, aheadTo = base + text.length) }
                (engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, id) == TextToSpeech.SUCCESS).also { accepted ->
                    if (accepted) {
                        withTimeoutOrNull(speechLimit(text, rate)) { select<Unit> { done.onAwait {}; stop.onAwait {} } }
                        if (!done.isCompleted) runCatching { engine.stop() }
                    }
                }
            }
        } catch (e: CancellationException) {
            runCatching { engine.stop() }
            throw e
        } finally {
            rangeBase = -1
            waiting.remove(id)
            audio.abandonAudioFocusRequest(output.focus)
        }
        if (!accepted) {
            Logger.w("Speech engine rejected the text, reconnecting")
            reconnect()
            if (retry) speakSystem(text, language, voiceName, rate, output, stop, retry = false, base = base)
        }
    }

    private suspend fun speakToDevice(engine: TextToSpeech, text: String, id: String, output: Output, stop: CompletableDeferred<Unit>, base: Int): Boolean {
        val chunks = CloudSpeech.chunks(text).ifEmpty { listOf(text) }
        val offsets = chunkOffsets(text, chunks)
        val stream = SpeechStream()
        val player = Player(output, 1f, tap)
        return coroutineScope {
            val producer = async(Dispatchers.IO) { synthesizeChunks(engine, chunks, offsets, id, stream, stop, base, player) }
            val meter = launch(Dispatchers.Default) { meter(player) }
            try {
                val played = play(stream, player, stop)
                withContext(Dispatchers.IO) { player.finish(stop) }
                played && producer.await()
            } finally {
                meter.cancel()
                producer.cancel()
                player.release()
            }
        }
    }

    private suspend fun synthesizeChunks(
        engine: TextToSpeech,
        chunks: List<String>,
        offsets: IntArray,
        id: String,
        stream: SpeechStream,
        stop: CompletableDeferred<Unit>,
        base: Int,
        player: Player,
    ): Boolean {
        try {
            chunks.forEachIndexed { index, chunk ->
                if (stop.isCompleted) return true
                val chunkId = "$id-$index"
                val file = File(context.cacheDir, "speech-$chunkId.wav")
                val finished = CompletableDeferred<Unit>()
                waiting[chunkId] = finished
                try {
                    val pcm = if (engine.synthesizeToFile(chunk, null, file, chunkId) == TextToSpeech.SUCCESS) {
                        withTimeoutOrNull(speechLimit(chunk, 1f)) { finished.await() }?.let { Wav.read(file) }
                    } else {
                        null
                    }
                    if (pcm == null) {
                        if (index == 0) stream.rate.completeExceptionally(IllegalStateException("Speech synthesis failed"))
                        return index > 0
                    }
                    stream.rate.complete(pcm.first)
                    player.plan(base + offsets[index], chunk.length, pcm.second.size / 2L)
                    stream.data.trySend(pcm.second)
                } finally {
                    waiting.remove(chunkId)
                    file.delete()
                }
            }
            return true
        } finally {
            stream.data.close()
        }
    }

    private fun reconnect() {
        runCatching { tts?.shutdown() }
        tts = null
    }

    private suspend fun meter(player: Player) {
        while (true) {
            player.level()?.let { VoiceBus.speechLevel((it * SPEECH_GAIN).coerceIn(0f, 1f)) }
            player.spokenChar()?.let { at ->
                VoiceBus.speech { if (at > it.spokenTo || !it.timed) it.copy(spokenTo = at, aheadTo = at, timed = true) else it }
                val text = VoiceBus.speech.value.text
                window = text.substring((at - WINDOW_BEFORE_CHARS).coerceIn(0, text.length), (at + WINDOW_AFTER_CHARS).coerceIn(0, text.length))
            }
            delay(METER_MILLIS)
        }
    }

    private fun chunkOffsets(text: String, chunks: List<String>): IntArray {
        var cursor = 0
        return IntArray(chunks.size) { i ->
            val at = text.indexOf(chunks[i].take(12), cursor).takeIf { it >= 0 } ?: cursor
            cursor = at + chunks[i].length
            at
        }
    }

    private fun speechLimit(text: String, rate: Float): Long = MIN_SPEECH_MILLIS + (text.length * MILLIS_PER_CHAR / rate.coerceAtLeast(0.5f)).toLong()

    fun stop() {
        epoch++
        stopSignal.complete(Unit)
        runCatching { tts?.stop() }
        waiting.values.forEach { it.complete(Unit) }
        waiting.clear()
    }

    fun shutdown() {
        stop()
        tts?.shutdown()
        tts = null
    }

    companion object {
        private const val SENTENCE_ENDS = ".!?…"
        fun attributes(usage: Int): AudioAttributes = AudioAttributes.Builder()
            .setUsage(usage)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()

        private const val MIN_SPEECH_MILLIS = 10_000L
        private const val METER_MILLIS = 33L
        private const val SPEECH_GAIN = 5f
        const val NATURAL_CHARS_PER_SECOND = 14f
        private const val WINDOW_BEFORE_CHARS = 24
        private const val WINDOW_AFTER_CHARS = 6
        private const val MILLIS_PER_CHAR = 120f
        private const val FIRST_AUDIO_MILLIS = 2_000L
        private const val RECONNECT_DELAY_MILLIS = 1_000L
        private const val ENGINE_READY_MILLIS = 5_000L
        private const val ECHO_MILLIS = 1_500L
        private const val ECHO_BEFORE_SAMPLES = AudioSpec.SAMPLE_RATE * 5 / 2
        private const val ECHO_AFTER_SAMPLES = AudioSpec.SAMPLE_RATE * 3 / 10
        private const val DRAIN_MARGIN_MILLIS = 500L
        private const val POLL_MILLIS = 20L
    }
}

