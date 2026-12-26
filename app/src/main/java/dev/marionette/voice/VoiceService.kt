package dev.marionette.voice

import dev.marionette.audio.CallModes
import dev.marionette.ui.MarionetteWidget
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import dev.marionette.agent.Note
import dev.marionette.agent.ToolStep
import kotlinx.coroutines.flow.collectLatest
import dev.marionette.core.monotonicMillis
import dev.marionette.core.Lab
import dev.marionette.voice.speaker.SpeakerGate
import dev.marionette.voice.speaker.SpeakerProfile
import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.KeyguardManager
import android.app.NotificationManager
import dev.marionette.agent.AgentInbox
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.content.res.Resources
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.os.Build
import android.media.AudioRecord
import android.media.AudioRecordingConfiguration
import android.net.NetworkCapabilities
import android.net.Network
import android.net.ConnectivityManager
import dev.marionette.agent.Delivery
import dev.marionette.agent.DeliveryFailure
import dev.marionette.core.Network as NetworkInfo
import dev.marionette.agent.WaitCause
import dev.marionette.audio.AudioRoute
import dev.marionette.audio.Port
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.os.Bundle
import android.os.PerformanceHintManager
import android.os.PowerManager
import android.os.SystemClock
import org.json.JSONObject
import dev.marionette.labs.Labs
import dev.marionette.labs.LabsAudio
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import dev.marionette.BuildConfig
import dev.marionette.MarionetteApp
import dev.marionette.R
import dev.marionette.settings.Languages
import dev.marionette.settings.AppSettings
import dev.marionette.agent.ConfirmationRequest
import dev.marionette.agent.Unanswered
import dev.marionette.agent.Turn
import dev.marionette.agent.TurnSource
import dev.marionette.agent.StopReason
import dev.marionette.agent.TurnStatus
import dev.marionette.assist.AssistantSession
import dev.marionette.assist.MarionetteVoiceInteractionService
import dev.marionette.core.Http
import dev.marionette.core.LinkSpeed
import dev.marionette.core.Logger
import dev.marionette.settings.Credential
import dev.marionette.settings.SttEngine
import dev.marionette.settings.TtsEngine
import dev.marionette.voice.stt.Parakeet
import dev.marionette.voice.phonon.Phonon
import dev.marionette.voice.stt.ParakeetSpeechToText
import dev.marionette.voice.stt.GeminiOnDevice
import dev.marionette.voice.stt.MlKitSpeechToText
import dev.marionette.voice.stt.OnDeviceState
import dev.marionette.core.ModelDownload
import dev.marionette.core.ModelState
import dev.marionette.ui.AppKeyboard
import dev.marionette.ui.MainActivity
import dev.marionette.voice.stt.AndroidSpeechToText
import dev.marionette.voice.stt.FallbackSpeechToText
import dev.marionette.voice.stt.JunkTranscript
import dev.marionette.voice.stt.OpenAiSpeechToText
import dev.marionette.voice.stt.SpeechToText
import dev.marionette.voice.stt.SttException
import dev.marionette.voice.stt.SttSession
import dev.marionette.voice.wake.AcousticWakeDetector
import dev.marionette.voice.wake.Detection
import dev.marionette.voice.wake.FalseWakes
import dev.marionette.voice.wake.SpeechEmbedder
import dev.marionette.voice.wake.WakeEncoder
import dev.marionette.voice.wake.WakeVerifier
import dev.marionette.voice.wake.StopPhrases
import dev.marionette.voice.wake.StopText
import dev.marionette.voice.wake.UtteranceCounter
import dev.marionette.voice.wake.WakeHitRecorder
import dev.marionette.ui.DeviceHaptics
import dev.marionette.voice.wake.WakeSpeech
import dev.marionette.voice.wake.WakeTemplates
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.LocalTime
import java.util.concurrent.ConcurrentLinkedQueue
import java.io.IOException
import java.util.concurrent.Executors
import kotlin.math.sqrt

class VoiceService : LifecycleService() {

    private enum class Mode { WAKE, COMMAND, ENROLL, BUSY }

    private enum class Endpoint { SPEECH_END, NO_SPEECH, MAX_LENGTH, CANCELLED, SEND_NOW, VOICE_GONE }

    private val graph get() = MarionetteApp.graph
    private val templates by lazy { WakeTemplates(this) }
    private val userSpeech by lazy { WakeSpeech(this) }
    private val hits by lazy { WakeHitRecorder(WakeHitRecorder.dir(this)) }
    private val falseWakes by lazy { FalseWakes(this) }
    private val falseStops by lazy { FalseWakes(this, "false-stops") }
    private val stopPhrases by lazy { StopPhrases(this) }
    private val speaker by lazy { Speaker(this, graph.audioRoutes) }
    private val cues by lazy { CueChannel(this, graph.scope) }
    private val audio by lazy { getSystemService(AudioManager::class.java) }

    private val micExecutor = Executors.newSingleThreadExecutor { Thread(it, "mic") }
    private val micDispatcher = micExecutor.asCoroutineDispatcher()
    private val pace by lazy { MicPace(this, AudioSpec.CHUNK_SAMPLES * 1_000_000_000L / AudioSpec.SAMPLE_RATE) }
    private val detectorLock = Mutex()
    private val speech = Mutex()
    private val micDemand = Channel<Unit>(Channel.CONFLATED)
    @Volatile private var quietSkipUntil = 0L
    private var quietCheckedAt = Long.MIN_VALUE / 2
    private var quietCached = false
    private var quietKey = 0 to 0
    private val marking = Mutex()
    private val speakerLock = Mutex()
    private val leveler = VoiceLeveler()
    private val meter = VoiceMeter()
    private val commandRecorder = CommandRecorder()
    private val labsAudio = LabsAudio("audio")
    private val labsHeard = LabsAudio("heard")
    @Volatile private var micChunks = 0L
    @Volatile private var micNanos = 0L
    @Volatile private var lastListenEndAt = 0L
    private val cuesPlaying = java.util.concurrent.atomic.AtomicInteger()
    @Volatile private var cueEndAt = 0L

    @Volatile private var mode = Mode.WAKE
    @Volatile private var turnEndedAt = 0L
    @Volatile private var detector: AcousticWakeDetector? = null
    private var pendingWake: Job? = null
    @Volatile private var commandSink: CommandSink? = null
    @Volatile private var record: AudioRecord? = null
    @Volatile private var requestMic: (() -> Unit)? = null
    @Volatile private var lastVoiceActivity = monotonicMillis()
    @Volatile private var sttProblem: SttProblem? = null

    private enum class SttProblem { UNAVAILABLE, FAILED }
    private class Resend(
        val text: String?,
        val audio: ShortArray?,
        val at: Long,
        val reason: DeliveryFailure,
        val sttDown: Boolean = false,
        val askedAt: Long = System.currentTimeMillis(),
        val attempts: Int = 0,
        val chatId: String? = null,
        val turnId: Long? = null,
    ) {
        fun retry(reason: DeliveryFailure = this.reason, text: String? = this.text, audio: ShortArray? = this.audio, sttDown: Boolean = this.sttDown, turnId: Long? = this.turnId) =
            Resend(text, audio, at, reason, sttDown, askedAt, attempts + 1, chatId, turnId)
    }
    @Volatile private var resending = false
    @Volatile private var sameChat = false
    @Volatile private var failedAudio: ShortArray? = null
    @Volatile private var warmOnSpeech = false
    @Volatile private var latestPartial = ""
    @Volatile private var confirming = false
    @Volatile private var muted = false
    @Volatile private var endedByButton = false
    @Volatile private var asking: ConfirmationRequest? = null
    private var echoCanceller: EchoCanceller? = null
    @Volatile private var echoActive = false
    private var echoIn = 0.0
    private var echoOut = 0.0
    private var echoRef = 0.0
    private var echoChunks = 0
    private val cleanPcm = ShortArray(AudioSpec.CHUNK_SAMPLES)
    private val cleanSamples = FloatArray(AudioSpec.CHUNK_SAMPLES)
    private val quietPcm = ShortArray(AudioSpec.CHUNK_SAMPLES)
    private val quietSamples = FloatArray(AudioSpec.CHUNK_SAMPLES)
    private var denoiser: Denoiser? = null
    @Volatile private var holdForAttach = false
    private var heldText = ""
    private var heldAt = 0L
    private val buttons by lazy { SpeechButtons(this) { silence(byButton = true) } }
    private val resends = java.util.concurrent.ConcurrentLinkedDeque<Resend>()
    private var resendJob: Job? = null
    private val resendSignal = Channel<Unit>(Channel.CONFLATED)
    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        private var validated = true
        private var present = true
        private var current: Network? = null

        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            val now = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            val internet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            if (now && current != null && network != current) Http.dropConnections()
            if (now) current = network
            if (((internet && !present) || (now && !validated)) && resends.isNotEmpty()) resendSignal.trySend(Unit)
            present = internet
            if (now && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)) fetchSelectedModels()
            validated = now
        }

        override fun onLost(network: Network) {
            validated = false
            present = false
            if (network == current) Http.cancelAgentCalls()
            Http.dropConnections()
        }
    }
    private var embedder: SpeechEmbedder? = null
    private var encoder: WakeEncoder? = null
    @Volatile private var verifier: WakeVerifier? = null
    private var verifierKey: String? = null
    private val verifierLock = Mutex()
    @Volatile private var speakerProfile: SpeakerProfile? = null
    @Volatile private var vad: Vad? = null
    private var captureJob: Job? = null
    private var commandJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null

    @Volatile private var enrollBuffer = EMPTY_PCM
    private var enrollSamples = 0
    private var enrollAppend = false
    private var enrollStop: Pair<String, String>? = null
    private var enrollSpeech = false
    private var lastHoldPhrase: String? = null
    private var enrollCounter: UtteranceCounter? = null
    private var enrollMutedUntil = 0L

    private class CommandSink(
        val session: SttSession,
        val noSpeechMillis: Long,
        val beepMillis: Long = 0,
        val quickAnswer: Boolean = false,
        val endpoint: CompletableDeferred<Endpoint> = CompletableDeferred(),
        val resumed: CompletableDeferred<Unit> = CompletableDeferred(),
        @Volatile var inGrace: Boolean = false,
        @Volatile var sendNow: Boolean = false,
        val gate: SpeakerGate? = null,
        var resumedSpeechMillis: Long = 0,
        var speechStarted: Boolean = false,
        var silenceMillis: Long = 0,
        var elapsedMillis: Long = 0,
    )

    override fun onCreate() {
        super.onCreate()
        running = true
        graph.inbox.speaker = true
        Labs.source("mic") {
            JSONObject().put("chunks", micChunks).put("workMillis", micNanos / 1_000_000)
                .put("hops", detector?.hops).put("modelHops", detector?.modelHops).put("modelMillis", detector?.modelNanos?.div(1_000_000))
                .put("checks", verifier?.checks).put("checkHops", verifier?.checkedHops).put("checkMillis", verifier?.checkNanos?.div(1_000_000))
        }
        speaker.warmUp()
        graph.confirmations.voiceHandler = ::confirmByVoice
        lifecycleScope.launch(guard) { graph.settings.settings.map { it.language }.distinctUntilChanged().collect { GeminiOnDevice.refresh(it) } }
        lifecycleScope.launch(guard) {
            VoiceBus.status.map { it.phase }.distinctUntilChanged().collect { updateNotification() }
        }
        lifecycleScope.launch(guard) {
            graph.settings.settings.map { it.wakeEnabled }.distinctUntilChanged().drop(1).collect { reloadDetector() }
        }
        lifecycleScope.launch(guard) {
            graph.settings.settings.map { listOf(it.listeningPaused, it.notificationTalk, it.quietHours, it.quietStart, it.quietEnd) }.distinctUntilChanged().collect {
                micDemand.trySend(Unit)
                updateNotification()
            }
        }
        lifecycleScope.launch(guard) { AppKeyboard.open.collect { micDemand.trySend(Unit) } }
        lifecycleScope.launch(guard) {
            combine(graph.settings.settings.map { Triple(it.language, it.sttEngine, it.sttCloud) }, Parakeet.state) { settings, state -> settings to state }.distinctUntilChanged().collect { checkSpeechLanguage() }
        }
        lifecycleScope.launch(guard) {
            combine(graph.settings.settings.map { it.sttEngine == SttEngine.PARAKEET }, Parakeet.usable) { on, usable -> on && usable }
                .distinctUntilChanged()
                .collect { if (it) Parakeet.preload() else Parakeet.release() }
        }
        lifecycleScope.launch(guard) {
            combine(graph.settings.settings.map { it.sttEngine == SttEngine.PARAKEET }, Parakeet.state) { on, state -> on && state == ModelState.Missing }
                .distinctUntilChanged()
                .collect { if (it) fetchWhenUnmetered(Parakeet.model) }
        }
        lifecycleScope.launch(guard) {
            combine(graph.settings.settings.map { it.ttsEngine == TtsEngine.PHONON }, Phonon.state) { on, state -> on && state == ModelState.Missing }
                .distinctUntilChanged()
                .collect { if (it) fetchWhenUnmetered(Phonon.model) }
        }
        lifecycleScope.launch(guard) {
            graph.settings.settings.map { it.ttsEngine == TtsEngine.PHONON }.distinctUntilChanged()
                .collect { if (it) Phonon.preload() else Phonon.release() }
        }
        lifecycleScope.launch(guard) {
            graph.agent.busyChats.map { it.isNotEmpty() }.distinctUntilChanged().collectLatest { busy ->
                if (busy) trackProgress() else clearProgress()
                if (!busy) MarionetteWidget.update(this@VoiceService)
            }
        }
        lifecycleScope.launch(guard) {
            graph.settings.settings.map { it.listeningPaused }.distinctUntilChanged().collect { MarionetteWidget.update(this@VoiceService) }
        }
        lifecycleScope.launch(guard) {
            VoiceBus.status.map { it.wakeListening || it.phase != VoicePhase.WAITING }.distinctUntilChanged().collect { MarionetteWidget.update(this@VoiceService) }
        }
        lifecycleScope.launch(guard) { deliverUpdates() }
        runCatching { getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(networkCallback) }
        lifecycleScope.launch(guard) {
            combine(graph.audioRoutes.devices, graph.audioRoutes.connected) { _, _ -> }.collect { if (mode == Mode.WAKE) useMic(graph.audioRoutes.route().wakeInput) }
        }
    }

    private fun useMic(port: Port?) {
        val current = record ?: return
        current.setPreferredDevice(graph.audioRoutes.info(port))
        VoiceBus.update { it.copy(inputDevice = (current.preferredDevice ?: current.routedDevice)?.productName?.toString()) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (!startInForeground()) {
            stopSelf()
            return START_NOT_STICKY
        }
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_TALK -> trigger(TriggerSource.entries[intent.getIntExtra(EXTRA_SOURCE, TriggerSource.BUTTON.ordinal)])
            ACTION_PAUSE -> if (SystemClock.elapsedRealtime() - turnEndedAt < PAUSE_GRACE_MILLIS) Logger.i("Pause ignored right after a turn") else setPaused(true)
            ACTION_RESUME -> {
                skipQuietHours()
                setPaused(false)
            }
            ACTION_READ_ALOUD -> intent.getStringExtra(EXTRA_TEXT)?.takeIf { it.isNotBlank() }?.let {
                trigger(TriggerSource.CHAT, readAloud = it, followUp = intent.getBooleanExtra(EXTRA_FOLLOW_UP, false))
            }
            ACTION_CANCEL -> cancelCommand()
            ACTION_QUIET_EDGE -> {
                quietCheckedAt = Long.MIN_VALUE / 2
                micDemand.trySend(Unit)
            }
            ACTION_SEND_NOW -> sendNow()
            ACTION_SILENCE -> silence()
            ACTION_HOLD_FOR_ATTACH -> holdForAttach()
            ACTION_ENROLL_START -> startEnrollment(
                append = intent.getBooleanExtra(EXTRA_APPEND, false),
                stop = intent.getStringExtra(EXTRA_STOP_ID)?.let { it to intent.getStringExtra(EXTRA_STOP_LABEL).orEmpty() },
                speech = intent.getBooleanExtra(EXTRA_SPEECH, false),
            )
            ACTION_STOP_PHRASE_DELETE -> intent.getStringExtra(EXTRA_STOP_ID)?.let(::deleteStopPhrase)
            ACTION_STOP_TEST_START -> stopTests++
            ACTION_STOP_TEST_STOP -> stopTests = (stopTests - 1).coerceAtLeast(0)
            ACTION_ENROLL_FINISH -> finishEnrollment(save = true)
            ACTION_ENROLL_CANCEL -> finishEnrollment(save = false)
            ACTION_RELOAD -> reloadDetector()
            ACTION_WAKE_TEST_START -> wakeTests++
            ACTION_WAKE_TEST_STOP -> wakeTests = (wakeTests - 1).coerceAtLeast(0)
            ACTION_ENROLL_CLEAR -> clearEnrollment()
            ACTION_MARK_FALSE -> markWake(intent.getStringExtra(EXTRA_HIT), intent.getBooleanExtra(EXTRA_FALSE, true))
        }
        ensureCapture()
        micDemand.trySend(Unit)
        return START_STICKY
    }

    override fun onDestroy() {
        resends.forEach { pending -> pending.turnId?.let { id -> graph.conversation.update(id) { it.copy(undelivered = false) } } }
        resends.clear()
        running = false
        graph.inbox.speaker = false
        graph.inbox.pending.value.forEach(graph.inbox::notifyOnly)
        wakeTests = 0
        stopTests = 0
        graph.confirmations.voiceHandler = null
        runCatching { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(networkCallback) }
        resendJob?.cancel()
        commandJob?.cancel()
        captureJob?.cancel()
        commandSink?.session?.cancel()
        cues.closeNow()
        buttons.disarm()
        speaker.shutdown()
        verifier?.close()
        verifier = null
        micExecutor.execute {
            encoder?.close()
            synchronized(vadLock) { listOfNotNull(embedder, vad) }.forEach { runCatching { it.close() } }
            echoCanceller?.close()
            echoCanceller = null
            denoiser?.close()
            denoiser = null
            pace.close()
        }
        micExecutor.shutdown()
        hits.close()
        wakeLock?.takeIf { it.isHeld }?.release()
        VoiceBus.update { VoiceStatus(templateCount = it.templateCount) }
        super.onDestroy()
    }

    private fun startInForeground(): Boolean = try {
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        getSystemService(NotificationManager::class.java).cancel(STOPPED_NOTIFICATION_ID)
        true
    } catch (e: Exception) {
        Logger.e("Cannot start microphone foreground service", e)
        VoiceBus.update { it.copy(lastError = e.message) }
        notifyStopped(this)
        false
    }

    private fun ensureCapture() {
        if (captureJob?.isActive == true) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            VoiceBus.update { it.copy(lastError = getString(R.string.error_mic_permission), micError = getString(R.string.error_mic_permission)) }
            notifyStopped(this)
            stopSelf()
            return
        }
        captureJob = lifecycleScope.launch(micDispatcher + guard) {
            runCatching { pace.attach() }.onFailure { Logger.w("Performance hint unavailable", it) }
            try {
                reloadDetectorNow()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Logger.e("Wake detector load failed", e)
            }
            VoiceBus.update { it.copy(lastError = null, micError = null) }
            while (isActive) {
                if (inCall()) {
                    delay(CallModes.POLL_MILLIS)
                    continue
                }
                if (idlePaused()) {
                    VoiceBus.level(0f)
                    var shown: Triple<VoicePhase, Boolean, Boolean>? = null
                    while (idlePaused()) {
                        val paused = graph.settings.current.listeningPaused
                        val quiet = !paused && quietNow()
                        val typing = !paused && !quiet
                        val state = Triple(if (typing) VoicePhase.WAITING else VoicePhase.PAUSED, quiet, typing)
                        if (state != shown) {
                            shown = state
                            VoiceBus.update { it.copy(phase = state.first, quiet = quiet, typing = typing) }
                            updateNotification()
                            Logger.i("Microphone released: ${if (typing) "keyboard open" else if (quiet) "quiet hours" else "paused"}")
                            if (quiet) armQuietEnd()
                        }
                        withTimeoutOrNull(PAUSE_POLL_MILLIS) { micDemand.receive() }
                    }
                    continue
                }
                VoiceBus.update {
                    val idle = it.phase == VoicePhase.OFF || it.phase == VoicePhase.PAUSED
                    it.copy(phase = if (mode == Mode.ENROLL) VoicePhase.ENROLLING else if (idle) VoicePhase.WAITING else it.phase, quiet = false, typing = false)
                }
                val captured = try {
                    capture()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    Logger.e("Microphone capture failed", e)
                    false
                }
                if (captured) {
                    micRetryMillis = MIC_RETRY_MIN_MILLIS
                } else {
                    Logger.w("Microphone unavailable, retrying in $micRetryMillis ms")
                    delay(micRetryMillis)
                    micRetryMillis = (micRetryMillis * 2).coerceAtMost(MIC_RETRY_MAX_MILLIS)
                }
            }
        }
    }

    private var micRetryMillis = MIC_RETRY_MIN_MILLIS
    private val guard = CoroutineExceptionHandler { _, e -> Logger.e("Voice service task failed", e) }

    private fun idlePaused(): Boolean =
        (graph.settings.current.listeningPaused || quietNow() || AppKeyboard.open.value) && mode == Mode.WAKE && commandJob?.isActive != true && wakeTests == 0 && stopTests == 0

    private fun quietNow(): Boolean {
        val s = graph.settings.current
        if (!s.quietHours) return false
        val now = SystemClock.elapsedRealtime()
        if (now < quietSkipUntil) return false
        if (now - quietCheckedAt >= QUIET_CHECK_MILLIS || quietKey != s.quietStart to s.quietEnd) {
            val time = LocalTime.now()
            quietCached = QuietHours.contains(time.hour * 60 + time.minute, s.quietStart, s.quietEnd)
            quietCheckedAt = now
            quietKey = s.quietStart to s.quietEnd
        }
        return quietCached
    }

    private fun armQuietEnd() {
        val s = graph.settings.current
        if (!s.quietHours || !quietNow()) return
        val now = java.time.ZonedDateTime.now()
        val minutes = QuietHours.minutesUntilEnd(now.hour * 60 + now.minute, s.quietEnd)
        val at = now.withSecond(0).withNano(0).plusMinutes(minutes.toLong()).toInstant().toEpochMilli()
        val alarms = getSystemService(android.app.AlarmManager::class.java)
        val intent = PendingIntent.getForegroundService(this, QUIET_EDGE_REQUEST, Intent(this, VoiceService::class.java).setAction(ACTION_QUIET_EDGE), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        if (androidx.core.app.AlarmManagerCompat.canScheduleExactAlarms(alarms)) alarms.setExactAndAllowWhileIdle(android.app.AlarmManager.RTC_WAKEUP, at, intent)
        else alarms.setAndAllowWhileIdle(android.app.AlarmManager.RTC_WAKEUP, at, intent)
    }

    private fun skipQuietHours() {
        val s = graph.settings.current
        val time = LocalTime.now()
        val minute = time.hour * 60 + time.minute
        if (!s.quietHours || !QuietHours.contains(minute, s.quietStart, s.quietEnd)) return
        quietSkipUntil = SystemClock.elapsedRealtime() + minOf(QuietHours.minutesUntilEnd(minute, s.quietEnd), QuietHours.SKIP_MINUTES) * 60_000L
        quietCheckedAt = Long.MIN_VALUE / 2
        Logger.i("Quiet hours skipped for up to ${QuietHours.SKIP_MINUTES} min")
    }

    private fun setPaused(paused: Boolean) {
        Logger.i("Listening ${if (paused) "paused" else "resumed"} from the notification")
        lifecycleScope.launch(guard) { graph.settings.update { it.copy(listeningPaused = paused) } }
    }

    private fun reloadDetector() {
        lifecycleScope.launch(Dispatchers.IO + guard) { reloadDetectorNow() }
    }

    private val vadLock = Any()

    private fun obtainVad(): Vad? = synchronized(vadLock) {
        vad ?: if (!running) null else runCatching { Vad(assets) }.onFailure { Logger.e("VAD load failed", it) }.getOrNull()?.also { vad = it }
    }

    private suspend fun reloadDetectorNow() = detectorLock.withLock {
        val settings = graph.settings.current
        val loaded = templates.load()
        obtainVad()
        val embedder = embedder ?: runCatching { SpeechEmbedder(assets) }.onFailure { Logger.e("Embedder load failed", it) }.getOrNull()
        this.embedder = embedder
        val wake = if (settings.wakeEnabled) loaded else emptyList()
        val stops = stopPhrases.loadAll()
        val speech = userSpeech.load()
        val talk = speech + falseWakes.load()
        val minLevel = templates.minPhraseDbfs()
        detector = if ((wake.isNotEmpty() || stops.isNotEmpty()) && embedder != null) AcousticWakeDetector(embedder, wake, stops, talk, minLevel, falseStops.load()) else null
        val armed = detector?.wakeArmed == true
        val usable = detector?.wakeUsable ?: 0
        VoiceBus.update {
            it.copy(templateCount = loaded.size, usableTemplates = usable, speechRecordings = speech.size, falseWakes = falseWakes.count(), wakeArmed = armed, stopPhrases = stopPhrases.list())
        }
        Labs.copyVoice()
        Logger.i("Wake detector: ${loaded.size} templates, $usable usable, speech ${talk.size}, min level $minLevel dBFS, armed=$armed, stop templates ${stops.size}")
        if (Lab.ON) lifecycleScope.launch(Dispatchers.IO + guard) { reloadSpeakerProfile() }
        lifecycleScope.launch(Dispatchers.Default + guard) { reloadVerifier(wake.isNotEmpty()) }
    }

    private suspend fun reloadVerifier(armed: Boolean) = verifierLock.withLock {
        val takes = if (armed) templates.samplesDir.listFiles { f -> f.name.startsWith("enroll-") || f.name.startsWith("speech-") }.orEmpty() else emptyArray()
        val key = takes.map { "${it.name}:${it.length()}" }.sorted().joinToString()
        if (key == verifierKey || !running) return@withLock
        val started = SystemClock.elapsedRealtime()
        val next = if (takes.isEmpty()) null else runCatching {
            val encoder = encoder ?: WakeEncoder(assets).also { encoder = it }
            WakeVerifier.profile(encoder, templates.samplesDir)?.let { profile ->
                Logger.i("Wake check: ${profile.templates.size} templates, ${profile.rules}, worst enrolled ${profile.worstEnrolled}, nearest speech ${profile.nearestSpeech}, built in ${SystemClock.elapsedRealtime() - started} ms")
                val hints = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) getSystemService(PerformanceHintManager::class.java) else null
                WakeVerifier(encoder, profile.rules, profile.templates, hints, ::onWakeChecked) { hit, score -> hits.veto(hit, System.currentTimeMillis(), score) }
            }
        }.onFailure { Logger.e("Wake check load failed", it) }.getOrNull()
        if (next == null) Logger.i("Wake check off")
        verifier?.close()
        verifier = next
        verifierKey = key
    }

    private fun onWakeChecked(hit: Detection, score: Float) {
        if (mode != Mode.WAKE || !running) return
        val now = System.currentTimeMillis()
        hits.record(hit, now, check = score)
        onWakeWord(hit.score, now, deferred = false)
    }

    private suspend fun reloadSpeakerProfile() = speakerLock.withLock {
        speakerProfile = runCatching { SpeakerProfile.load(this) }.onFailure { Logger.w("Speaker profile failed", it) }.getOrNull()
        Logger.ux("speaker_profile", speakerProfile?.kind ?: "none")
    }

    @Volatile private var micTaken = false

    private fun inCall(): Boolean = audio.mode in CallModes.PHONE || (requestMic == null && audio.mode in CallModes.ANY)

    @SuppressLint("MissingPermission")
    private suspend fun capture(): Boolean {
        val minBuffer = AudioRecord.getMinBufferSize(AudioSpec.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val record = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            AudioSpec.SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            maxOf(minBuffer, AudioSpec.SAMPLE_RATE * 2 * RECORD_BUFFER_SECONDS),
        )
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            VoiceBus.update { it.copy(lastError = getString(R.string.error_mic_unavailable), micError = getString(R.string.error_mic_unavailable)) }
            return false
        }
        val pcm = ShortArray(AudioSpec.CHUNK_SAMPLES)
        val samples = FloatArray(AudioSpec.CHUNK_SAMPLES)
        val leveledPcm = ShortArray(AudioSpec.CHUNK_SAMPLES)
        val leveled = FloatArray(AudioSpec.CHUNK_SAMPLES)
        var lastLevelPublish = 0L
        var lastCallCheck = 0L
        val echo = if (AcousticEchoCanceler.isAvailable()) runCatching { AcousticEchoCanceler.create(record.audioSessionId) }.getOrNull() else null
        Logger.i("Echo canceller: available=${AcousticEchoCanceler.isAvailable()}, attached=${echo != null}")
        var echoOn = false
        var labsAudioOn = false
        val highPass = HighPass(HIGH_PASS_HZ)
        record.startRecording()
        detector?.reset()
        this.record = record
        val session = record.audioSessionId
        val silencing = object : AudioManager.AudioRecordingCallback() {
            override fun onRecordingConfigChanged(configs: MutableList<AudioRecordingConfiguration>) {
                micSilenced(configs.any { it.clientAudioSessionId == session && it.isClientSilenced })
            }
        }
        audio.registerAudioRecordingCallback(silencing, null)
        micSilenced(audio.activeRecordingConfigurations.any { it.clientAudioSessionId == session && it.isClientSilenced })
        useMic(graph.audioRoutes.route().wakeInput)
        try {
            while (kotlin.coroutines.coroutineContext.isActive) {
                val n = record.read(pcm, 0, pcm.size)
                if (n < 0) {
                    Logger.w("Microphone read failed ($n), reopening")
                    return false
                }
                if (n == 0) continue
                if (idlePaused()) return true
                val workStart = System.nanoTime()
                if (BuildConfig.DEBUG) injected.poll()?.let { it.copyInto(pcm, 0, 0, minOf(it.size, n)) }
                if (Lab.ON) tap?.invoke(pcm, n)
                if (graph.settings.current.labsAudio) {
                    labsAudio.push(pcm, n)
                    labsAudioOn = true
                } else if (labsAudioOn) {
                    labsAudio.cut()
                    labsHeard.cut()
                    labsAudioOn = false
                }
                val reduceNoise = graph.settings.current.reduceNoise
                if (reduceNoise) highPass.process(pcm, n)
                var sum = 0.0
                for (i in 0 until n) {
                    val s = pcm[i] / 32768f
                    samples[i] = s
                    sum += s * s
                }
                val chunk = if (n == samples.size) samples else samples.copyOf(n)
                val levelVoice = graph.settings.current.levelVoice
                val leveling = mode == Mode.COMMAND && levelVoice
                val ownSound = cuesPlaying.get() > 0 || SystemClock.elapsedRealtime() < cueEndAt || VoiceBus.status.value.speaking
                meter.push(sum / n, n.toFloat() / AudioSpec.SAMPLE_RATE, ownSound)
                if (levelVoice && mode == Mode.WAKE || leveling) leveler.process(chunk, n, if (leveling) leveled else null, track = !ownSound)
                val now = System.currentTimeMillis()
                if (now - lastCallCheck > CallModes.POLL_MILLIS) {
                    lastCallCheck = now
                    if (inCall()) {
                        Logger.i("Call in progress, microphone released")
                        commandSink?.endpoint?.complete(Endpoint.CANCELLED)
                        VoiceBus.level(0f)
                        return true
                    }
                }
                val busy = when (mode) {
                    Mode.WAKE -> graph.agent.attended
                    Mode.ENROLL -> enrollStop != null
                    else -> true
                }
                if (echo != null && busy != echoOn) {
                    echoOn = busy
                    runCatching { echo.enabled = busy }.onFailure { Logger.w("Echo canceller toggle failed", it) }
                }
                if (now - lastLevelPublish > 60) {
                    VoiceBus.level(sqrt(sum / n).toFloat())
                    lastLevelPublish = now
                }
                when (mode) {
                    Mode.WAKE, Mode.BUSY -> detector?.let { d ->
                        val working = mode == Mode.BUSY || graph.agent.attended
                        val clean = if (working) cancelEcho(pcm, n) else null
                        val source = clean?.let { cleanPcm } ?: pcm
                        val quiet = if (reduceNoise) suppressNoise(source, n) else null
                        val heard = quiet ?: clean ?: chunk
                        val heardPcm = if (quiet != null) quietPcm else source
                        hits.push(heardPcm, n)
                        if (labsAudioOn) labsHeard.push(heardPcm, n)
                        val detected = d.accept(heard, graph.settings.current.wakeThreshold, listenForStop = working || stopTests > 0)
                        val hit = if (detected?.wake == true && !voiced()) detected.copy(wake = false, blocked = true) else detected
                        val check = verifier
                        if (working) check?.reset() else check?.accept(heard, n, hit) { hits.recent(WakeVerifier.CONTEXT_SAMPLES) }
                        if (hit != null) {
                            val checking = hit.wake && !working && check != null
                            if (hit.stop) onStopHit(d, hit, now, working) else if (!checking) hits.record(hit, now, idle = !working)
                            if (hit.wake && !checking) onWakeWord(hit.score, now, deferred = working && d.stopArmed)
                        }
                    }
                    Mode.COMMAND -> {
                        commandSink?.let { sink ->
                            if (leveling) {
                                for (i in 0 until n) leveledPcm[i] = (leveled[i] * 32768f).coerceIn(-32768f, 32767f).toInt().toShort()
                                feedCommand(sink, leveledPcm, n, if (n == leveled.size) leveled else leveled.copyOf(n), chunk)
                            } else {
                                feedCommand(sink, pcm, n, chunk, chunk)
                            }
                            commandRecorder.push(pcm, if (leveling) leveledPcm else pcm, n)
                        }
                        hits.push(pcm, n)
                        verifier?.reset()
                        detector?.let { d ->
                            val quiet = if (reduceNoise) suppressNoise(pcm, n) else null
                            val heard = quiet ?: chunk
                            if (labsAudioOn) labsHeard.push(if (quiet != null) quietPcm else pcm, n)
                            d.accept(heard, graph.settings.current.wakeThreshold, listenForStop = true, listenForWake = false)
                                ?.takeIf { it.stop }?.let { onStopHit(d, it, now, working = true) }
                        }
                    }
                    Mode.ENROLL -> {
                        labsHeard.cut()
                        feedEnrollment(pcm, n, chunk)
                    }
                }
                pace.preferEfficiency(mode == Mode.WAKE && !graph.agent.attended)
                val worked = System.nanoTime() - workStart
                micChunks++
                micNanos += worked
                pace.report(worked, n)
            }
        } finally {
            audio.unregisterAudioRecordingCallback(silencing)
            micSilenced(false)
            labsAudio.cut()
            labsHeard.cut()
            this.record = null
            echo?.release()
            runCatching { record.stop() }
            record.release()
        }
        return false
    }

    private fun cancelEcho(pcm: ShortArray, n: Int): FloatArray? {
        if (n != AudioSpec.CHUNK_SAMPLES) return null
        val canceller = echoCanceller ?: (if (running) EchoCanceller.create()?.also { echoCanceller = it } else null) ?: return null
        val ref = canceller.referenceBuffer(n)
        if (!speaker.echoReference(ref, n)) {
            if (echoActive) {
                echoActive = false
                val reduction = if (echoOut > 0) 10 * kotlin.math.log10(echoIn / echoOut) else 0.0
                val samples = (echoChunks * AudioSpec.CHUNK_SAMPLES).coerceAtLeast(1)
                fun db(energy: Double) = 10 * kotlin.math.log10(energy / samples + 1e-9) - 90.3
                Logger.i("Echo canceller idle: ${"%.1f".format(reduction)} dB less over ${samples / AudioSpec.SAMPLE_RATE.toFloat()} s (mic ${"%.1f".format(db(echoIn))} dBFS, reference ${"%.1f".format(db(echoRef))} dBFS)")
                echoRef = 0.0
                echoIn = 0.0
                echoOut = 0.0
                echoChunks = 0
            }
            return null
        }
        if (!echoActive) {
            echoActive = true
            Logger.i("Echo canceller active")
        }
        val out = canceller.process(pcm, n, ref) ?: return null
        for (i in 0 until n) {
            echoIn += pcm[i].toDouble() * pcm[i]
            echoOut += out[i].toDouble() * out[i]
            echoRef += ref[i].toDouble() * ref[i]
        }
        echoChunks++
        out.copyInto(cleanPcm, 0, 0, n)
        for (i in 0 until n) cleanSamples[i] = out[i] / 32768f
        return cleanSamples
    }

    private fun suppressNoise(pcm: ShortArray, n: Int): FloatArray? {
        if (n != AudioSpec.CHUNK_SAMPLES) return null
        val suppressor = denoiser ?: Denoiser.create()?.also { denoiser = it } ?: return null
        val out = suppressor.process(pcm, n) ?: return null
        out.copyInto(quietPcm, 0, 0, n)
        for (i in 0 until n) quietSamples[i] = out[i] / 32768f
        return quietSamples
    }

    private fun voiced(samples: Int = VOICED_SAMPLES, what: String = "Wake"): Boolean {
        val vad = vad ?: return true
        val windows = runCatching { vad.speechWindows(hits.recent(samples), GATE_SPEECH_PROBABILITY) }
            .onFailure { Logger.w("$what voice check failed", it) }.getOrNull() ?: return true
        if (windows < MIN_VOICED_WINDOWS) Logger.i("$what ignored: no voice ($windows speech windows)")
        return windows >= MIN_VOICED_WINDOWS
    }

    private fun onWakeWord(score: Float, now: Long, deferred: Boolean) {
        Logger.i("Wake word detected (score $score)")
        if (stopTests > 0) return
        if (speaker.spokePhrase(StopText.words(graph.settings.current.wakePhrase).toSet())) {
            Logger.i("Wake ignored: the agent just said the wake phrase")
            return
        }
        VoiceBus.update { it.copy(lastWakeAt = now) }
        if (wakeTests > 0) {
            lifecycleScope.launch(guard) { playEarcon(Earcon.DONE) }
            return
        }
        lifecycleScope.launch(guard) {
            pendingWake?.cancel()
            pendingWake = lifecycleScope.launch(guard) {
                if (deferred) delay(STOP_GRACE_MILLIS)
                DeviceHaptics.wake(this@VoiceService)
                trigger(TriggerSource.WAKE_WORD)
            }
        }
    }

    private fun onStopPhrase(now: Long, working: Boolean) {
        Logger.i("Stop phrase detected, working=$working")
        DeviceHaptics.stop(this)
        VoiceBus.update { it.copy(lastStopAt = now) }
        lifecycleScope.launch(guard) {
            pendingWake?.cancel()
            dropResend()
            if (working) {
                cancelCommand()
                AssistantSession.hideShown()
            }
            playEarcon(if (working) Earcon.CLOSE else Earcon.DONE)
        }
    }

    private fun feedCommand(sink: CommandSink, pcm: ShortArray, n: Int, chunk: FloatArray, raw: FloatArray) {
        if (sink.endpoint.isCompleted && !sink.inGrace) return
        sink.session.accept(pcm, n)
        val vad = obtainVad()
        val detected = vad?.accept(chunk) ?: energyProbability(chunk)
        val chunkMillis = n * 1000L / AudioSpec.SAMPLE_RATE
        val inBeep = sink.elapsedMillis < sink.beepMillis
        VoiceBus.hearing(
            Hearing(
                level = if (inBeep) 0f else meter.level(detected >= SPEECH_PROBABILITY),
                voice = sink.speechStarted,
                fading = if (sink.speechStarted) 0f else (1 - (sink.noSpeechMillis - sink.elapsedMillis) / FADING_MILLIS).coerceIn(0f, 1f),
            ),
        )
        val probability = if (inBeep) (SILENCE_PROBABILITY + SPEECH_PROBABILITY) / 2 else detected
        sink.gate?.accept(raw.takeUnless { inBeep }, n, !inBeep && detected >= GATE_SPEECH_PROBABILITY)
        if (sink.gate?.gone == true && sink.endpoint.isCompleted) {
            if (sink.gate.voiceBack) sink.resumed.complete(Unit)
            return
        }
        if (sink.endpoint.isCompleted) {
            sink.resumedSpeechMillis = if (probability >= SPEECH_PROBABILITY) sink.resumedSpeechMillis + chunkMillis else 0
            if (sink.resumedSpeechMillis >= RESUME_SPEECH_MILLIS) sink.resumed.complete(Unit)
            return
        }
        sink.elapsedMillis += chunkMillis
        val silenceSetting = graph.settings.current.silenceMillis.toLong()
        val silenceLimit = if (sink.session.resumable) maxOf(silenceSetting - EARLY_END_MILLIS, minOf(silenceSetting, SPECULATE_MILLIS)) else silenceSetting
        if (probability >= SILENCE_PROBABILITY && sink.silenceMillis >= SPECULATE_MILLIS) sink.session.dropSpeculation()
        if (probability >= SPEECH_PROBABILITY) {
            sink.session.speech()
            if (warmOnSpeech) {
                warmOnSpeech = false
                lifecycleScope.launch(guard) { graph.agent.warmUp(sameChat) }
            }
            sink.speechStarted = true
            sink.silenceMillis = 0
        } else if (sink.speechStarted && probability < SILENCE_PROBABILITY) {
            sink.silenceMillis += chunkMillis
            if (sink.silenceMillis >= SPECULATE_MILLIS && silenceLimit > SPECULATE_MILLIS) sink.session.speculate()
        }
        when {
            sink.speechStarted && sink.silenceMillis >= silenceLimit -> sink.endpoint.complete(Endpoint.SPEECH_END)
            sink.quickAnswer && sink.speechStarted && sink.silenceMillis >= QUICK_ANSWER_SILENCE_MILLIS && isBareAnswer(latestPartial) ->
                sink.endpoint.complete(Endpoint.SPEECH_END)
            sink.speechStarted && sink.gate?.gone == true && graph.settings.current.speakerEnd -> sink.endpoint.complete(Endpoint.VOICE_GONE)
            !sink.speechStarted && sink.elapsedMillis >= sink.noSpeechMillis -> sink.endpoint.complete(Endpoint.NO_SPEECH)
            sink.elapsedMillis >= MAX_COMMAND_MILLIS -> sink.endpoint.complete(Endpoint.MAX_LENGTH)
        }
    }

    private fun isBareAnswer(text: String): Boolean = YesNo.parse(text) == true && YesNo.isBare(text)

    private fun energyProbability(chunk: FloatArray): Float {
        var sum = 0.0
        for (s in chunk) sum += s * s
        return if (sqrt(sum / chunk.size) > 0.02) 1f else 0f
    }

    private fun trigger(source: TriggerSource, readAloud: String? = null, followUp: Boolean = true) {
        if (mode == Mode.ENROLL) return
        if (inCall()) {
            Logger.i("Ignored $source trigger during a call")
            return
        }
        val previous = commandJob
        VoiceBus.update { it.copy(lastTrigger = source) }
        speaker.stop()
        val hold = graph.playback.reserve()
        val chatOpen = MainActivity.chatOnScreen && !getSystemService(KeyguardManager::class.java).isKeyguardLocked
        commandJob = lifecycleScope.launch(guard) {
            previous?.cancelAndJoin()
            runCommand(source, readAloud, followUp, hold, chatOpen)
        }
        micDemand.trySend(Unit)
        val settings = graph.settings.current
        if (source != TriggerSource.AGENT) {
            if (settings.listeningPaused) lifecycleScope.launch(guard) { graph.settings.update { it.copy(listeningPaused = false) } }
            skipQuietHours()
        }
        if (settings.wakeOverlay && source in OVERLAY_SOURCES && (source != TriggerSource.CHAT || readAloud == null)) showOverlay(screenOn = source in SCREEN_ON_SOURCES && settings.wakeScreenOn)
    }

    private suspend fun deliverUpdates() {
        while (true) {
            val update = graph.inbox.pending.first { it.isNotEmpty() }.first()
            val s = graph.settings.current
            when {
                !s.spokenReplies || System.currentTimeMillis() - update.receivedAt > AgentInbox.SPEAK_WITHIN_MILLIS -> graph.inbox.notifyOnly(update)
                quietNow() || doNotDisturb() -> {
                    Logger.i("Agent update not spoken: quiet hours or Do not disturb")
                    graph.inbox.notifyOnly(update)
                }
                mode == Mode.ENROLL || commandJob?.isActive == true || graph.agent.attended || inCall() -> delay(UPDATE_RETRY_MILLIS)
                graph.inbox.take(update) -> {
                    Logger.i("Agent update spoken")
                    graph.conversation.open(update.chatId)
                    trigger(TriggerSource.AGENT, readAloud = update.text, followUp = true)
                }
            }
        }
    }

    private fun doNotDisturb(): Boolean =
        getSystemService(NotificationManager::class.java).currentInterruptionFilter !in setOf(NotificationManager.INTERRUPTION_FILTER_ALL, NotificationManager.INTERRUPTION_FILTER_UNKNOWN)

    private fun showOverlay(screenOn: Boolean, followUp: Boolean = false) {
        val service = MarionetteVoiceInteractionService.instance ?: return
        val args = Bundle().apply {
            putBoolean(AssistantSession.EXTRA_ATTACH, true)
            putBoolean(AssistantSession.EXTRA_SCREEN_ON, screenOn)
            putBoolean(AssistantSession.EXTRA_FOLLOW_UP, followUp)
        }
        runCatching { service.showSession(args, 0) }
            .onSuccess { AssistantSession.expect() }
            .onFailure { Logger.w("Overlay showSession failed", it) }
    }

    private fun showFollowUpOverlay() {
        if (graph.settings.current.wakeOverlay && !AssistantSession.isShown && getSystemService(PowerManager::class.java).isInteractive) showOverlay(screenOn = false, followUp = true)
    }

    private fun sendNow() {
        val sink = commandSink ?: return
        Logger.ux("send_now")
        sink.sendNow = true
        sink.endpoint.complete(Endpoint.SEND_NOW)
    }

    private fun silence(byButton: Boolean = false) {
        val status = VoiceBus.status.value
        if (!status.speaking && status.phase != VoicePhase.SPEAKING) return
        Logger.i("Speech silenced")
        Logger.ux("silenced")
        muted = true
        if (byButton && !graph.settings.current.buttonFollowUp) {
            Logger.i("Turn ended by button")
            endedByButton = true
            asking?.let {
                it.unanswered = Unanswered.STOPPED
                it.answer.complete(false)
            }
        }
        speaker.stop()
    }

    private fun holdForAttach() {
        val sink = commandSink ?: return
        Logger.ux("hold_for_attach")
        holdForAttach = true
        sink.sendNow = true
        sink.endpoint.complete(if (sink.speechStarted) Endpoint.SEND_NOW else Endpoint.CANCELLED)
    }

    private fun takeHeld(text: String): String {
        val held = heldText.takeIf { SystemClock.elapsedRealtime() - heldAt < HELD_TEXT_MILLIS }.orEmpty()
        heldText = ""
        return listOf(held, text).filter { it.isNotBlank() }.joinToString(" ")
    }

    private fun cancelCommand() {
        pendingWake?.cancel()
        Logger.i("Turn cancelled")
        Logger.ux("cancel")
        VoiceBus.update { it.copy(lastCancelAt = SystemClock.elapsedRealtime()) }
        dropResend()
        commandJob?.cancel()
        graph.agent.cancelAttended()
        graph.launcher.cancelPending()
        speaker.stop()
    }

    private suspend fun runCommand(source: TriggerSource, readAloud: String?, followUp: Boolean, hold: Long, chatOpen: Boolean) {
        acquireWakeLock()
        try {
            Logger.i("Voice turn from $source")
            Logger.ux("turn_start", source)
            muted = false
            endedByButton = false
            holdForAttach = false
            sameChat = chatOpen || source == TriggerSource.CHAT || source == TriggerSource.AGENT
            graph.settings.current.let { s ->
                if (s.sendContext) lifecycleScope.launch(guard) { graph.device.prefetch(s.contextFields, s.language) }
                if (s.sttEngine == SttEngine.GEMINI) lifecycleScope.launch(Dispatchers.IO + guard) { runCatching { GeminiOnDevice.recognizer(s.language).warmup() } }
                Http.warm(listOfNotNull(s.sttCloud.baseUrl.takeIf { s.sttEngine == SttEngine.CLOUD }, s.baseUrl, s.ttsCloud.baseUrl.takeIf { s.cloudSpeech }))
                warmOnSpeech = true
            }
            graph.playback.hold()
            graph.audioRoutes.route().let { route ->
                if (readAloud != null || route.requestInput?.needsCommunication != true) cues.open(route, graph.audioRoutes.info(route.output))
            }
            var text = if (readAloud == null) {
                takeHeld(listen(NO_SPEECH_MILLIS, earcon = true))
            } else {
                VoiceBus.update { it.copy(phase = VoicePhase.SPEAKING) }
                if (source == TriggerSource.AGENT) playEarcon(Earcon.NOTICE)
                val skipped = muted || !graph.settings.current.spokenReplies
                val cut = speak(readAloud)
                if (source == TriggerSource.AGENT && (skipped || cut || speaker.silent)) {
                    graph.notices.update(graph.conversation.current.value, readAloud, onScreen = true)
                    return
                }
                val seconds = graph.settings.current.followUpSeconds.takeIf { it > 0 } ?: if (muted) SILENCED_LISTEN_SECONDS else 0
                if (!muted && (!followUp || seconds <= 0)) return
                if (inCall() || endedByButton) return
                muted = false
                showFollowUpOverlay()
                listen(seconds * 1000L, earcon = true, followUp = true).also { if (it.isBlank() && failedAudio == null) return }
            }
            if (holdForAttach) {
                heldText = text
                heldAt = SystemClock.elapsedRealtime()
                Logger.content("Held for an attachment", text)
                return
            }
            val settings = graph.settings.current
            val languages = listOf(settings.language) + settings.extraLanguages
            val junk = when {
                text.isBlank() -> false
                source == TriggerSource.WAKE_WORD && readAloud == null -> JunkTranscript.isJunk(text, languages)
                source == TriggerSource.AGENT -> JunkTranscript.isNoise(text, languages)
                else -> false
            }
            if (junk) {
                Logger.content("Turn dropped, no request in", text)
                playEarcon(Earcon.CLOSE)
                return
            }
            var sttRetried = false
            while (true) {
                acquireWakeLock()
                muted = false
                val unsent = failedAudio
                failedAudio = null
                if (text.isBlank() && unsent != null) {
                    val offline = !NetworkInfo.present(this@VoiceService)
                    queueResend(Resend(null, unsent, SystemClock.elapsedRealtime(), if (offline) DeliveryFailure.OFFLINE else DeliveryFailure.UNREACHABLE, sttDown = !offline, chatId = openChat()))
                    speak(spoken(if (offline) R.string.voice_resend_queued else R.string.voice_resend_queued_stt), force = true)
                    break
                }
                if (text.isBlank()) {
                    val problem = sttProblem
                    if (problem == SttProblem.FAILED && !sttRetried && !inCall()) {
                        sttRetried = true
                        text = takeHeld(listen(NO_SPEECH_MILLIS, earcon = true))
                        if (text.isNotBlank() || failedAudio != null) continue
                    } else if (problem == null && !inCall()) {
                        noRequest()
                    }
                    break
                }
                if (isStopText(text)) {
                    Logger.content("Stop phrase in transcript", text)
                    dropResend()
                    playEarcon(Earcon.CLOSE)
                    break
                }
                if (isRepeatText(text)) {
                    Logger.content("Repeat request", text)
                    val last = graph.conversation.current.value.turns.lastOrNull { it.status == TurnStatus.ANSWERED && it.reply.isNotBlank() }
                    VoiceBus.update { it.copy(phase = VoicePhase.SPEAKING) }
                    speak(last?.reply ?: spoken(R.string.voice_nothing_to_repeat), force = true)
                    break
                }
                VoiceBus.update { it.copy(phase = VoicePhase.THINKING, partial = text) }
                val spokeBefore = graph.settings.current.spokenReplies
                val turn = runWithHold(text)
                if (spokeBefore && !graph.settings.current.spokenReplies) speak(spoken(R.string.voice_replies_off), force = true)
                if (turn.quiet) break
                if (turn.ended && turn.status == TurnStatus.ANSWERED && turn.reply.isBlank()) {
                    Logger.ux("conversation_end")
                    VoiceBus.update { it.copy(lastCancelAt = SystemClock.elapsedRealtime()) }
                    playEarcon(Earcon.CLOSE)
                    break
                }
                VoiceBus.update { it.copy(phase = VoicePhase.SPEAKING) }
                if (turn.undelivered) {
                    val reason = turn.failure ?: DeliveryFailure.UNREACHABLE
                    queueResend(Resend(text, null, SystemClock.elapsedRealtime(), reason, chatId = openChat(), turnId = turn.id))
                    speak(spoken(queuedMessage(reason)), force = true)
                    break
                }
                if (turn.status == TurnStatus.WAITING) {
                    speak(spoken(R.string.voice_will_continue), force = true)
                    break
                }
                if (!turn.replySpoken && speak(if (turn.status == TurnStatus.FAILED) turn.reply.ifBlank { spoken(R.string.voice_error_check_chat) } else turn.reply, force = turn.status == TurnStatus.FAILED && !muted)) graph.agent.unheard(turn)
                if (turn.ended) {
                    Logger.ux("conversation_end")
                    playEarcon(Earcon.CLOSE)
                    break
                }
                val silenced = muted
                val followUp = graph.settings.current.followUpSeconds.takeIf { it > 0 } ?: if (silenced) SILENCED_LISTEN_SECONDS else 0
                if (!silenced && (turn.status != TurnStatus.ANSWERED || followUp <= 0)) break
                if (inCall() || endedByButton) break
                muted = false
                showFollowUpOverlay()
                Logger.ux("follow_up", followUp)
                sameChat = true
                text = listen(followUp * 1000L, earcon = true, followUp = true)
                if (holdForAttach) {
                    heldText = text
                    heldAt = SystemClock.elapsedRealtime()
                    break
                }
                if (text.isBlank() && failedAudio == null) {
                    playEarcon(Earcon.DONE)
                    break
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.w("Voice turn failed", e)
            VoiceBus.update { it.copy(lastError = e.message) }
            playEarcon(Earcon.ERROR)
            runCatching { speak(spoken(R.string.voice_error_spoken)) }
        } finally {
            Logger.i("Voice turn done")
            Logger.ux("turn_end")
            failedAudio = null
            endedByButton = false
            cues.close()
            mode = Mode.WAKE
            turnEndedAt = SystemClock.elapsedRealtime()
            commandSink?.session?.cancel()
            commandSink = null
            VoiceBus.update { it.copy(phase = if (running) VoicePhase.WAITING else VoicePhase.OFF, partial = "") }
            micDemand.trySend(Unit)
            withContext(NonCancellable) { graph.playback.release(hold) }
            releaseWakeLock()
        }
    }

    private suspend fun runWithHold(text: String): Turn = coroutineScope {
        lastVoiceActivity = monotonicMillis()
        val lines = Channel<Line>(Channel.UNLIMITED)
        var spoken = false
        var talking = false
        var holdLine: String? = null
        var current: String? = null
        val voice = launch {
            for (line in lines) {
                if (confirming) continue
                spoken = true
                talking = true
                current = line.text
                speak(line.text, local = line.local)
                current = null
                talking = false
            }
        }
        val thinking = { VoiceBus.status.value.phase == VoicePhase.THINKING }
        val agentWorking = { thinking() && graph.agent.delivery.value == Delivery.ACCEPTED }
        val pulse = launch {
            waitingCues(onlyWhen = { !talking && thinking() && (!resending || graph.agent.delivery.value == Delivery.ACCEPTED) })
        }
        val notices = launch {
            if (resending) return@launch
            val given = mutableSetOf<Long>()
            graph.agent.wait.collectLatest { wait ->
                if (wait == null || wait.request in given) return@collectLatest
                val id = when (wait.cause) {
                    WaitCause.RETRY_NETWORK -> R.string.voice_retry_network
                    WaitCause.RETRY_SERVER -> R.string.voice_retry_server
                    WaitCause.CONNECTING, WaitCause.UPLOADING -> {
                        delay((wait.since + SLOW_NETWORK_MILLIS - monotonicMillis()).coerceAtLeast(0))
                        R.string.voice_network_slow
                    }
                    WaitCause.RECONNECTING -> {
                        delay((wait.since + SLOW_NETWORK_MILLIS - monotonicMillis()).coerceAtLeast(0))
                        R.string.voice_reconnecting
                    }
                    WaitCause.SERVER -> return@collectLatest
                }
                given += wait.request
                lines.trySend(Line(spoken(id), local = true))
            }
        }
        val hold = launch {
            delay(graph.settings.current.holdSeconds * 1000L)
            graph.agent.delivery.first { it == Delivery.ACCEPTED }
            if (!spoken && agentWorking()) {
                holdPhrase()?.let {
                    holdLine = it
                    lines.trySend(Line(it))
                }
            }
        }
        val lateHold = launch {
            if (graph.settings.current.holdPhrases?.isEmpty() == true) return@launch
            val late = spoken(R.string.voice_hold_late)
            while (true) {
                delay(LATE_HOLD_CHECK_MILLIS)
                if (talking || !agentWorking() || monotonicMillis() - lastVoiceActivity < LATE_HOLD_MILLIS) continue
                holdLine = late
                lines.trySend(Line(late))
                return@launch
            }
        }
        val sentTick = launch {
            if (resending) return@launch
            graph.agent.delivery.first { it == Delivery.ACCEPTED }
            DeviceHaptics.sent(this@VoiceService)
        }
        val turn = graph.agent.run(
            text, TurnSource.VOICE, sameChat,
            onProgress = { line ->
                hold.cancel()
                lines.trySend(Line(line))
            },
            beforeQuiet = { line ->
                hold.cancel()
                lateHold.cancel()
                notices.cancel()
                speak(line)
            },
            onQuiet = {
                hold.cancel()
                lateHold.cancel()
                notices.cancel()
                pulse.cancel()
                lines.close()
                voice.cancel()
                speaker.stop()
                VoiceBus.update { it.copy(phase = VoicePhase.WAITING, partial = "") }
            },
        )
        notices.cancel()
        sentTick.cancel()
        hold.cancel()
        lateHold.cancel()
        pulse.cancel()
        lines.close()
        if (current != null && current == holdLine) {
            val at = VoiceBus.speech.value.spokenTo
            withTimeoutOrNull(HOLD_WORD_END_MILLIS) { VoiceBus.speech.first { it.spokenTo != at || it.text.isEmpty() } }
            if (current != null && current == holdLine) speaker.stop()
        }
        voice.join()
        turn
    }

    private suspend fun listen(noSpeechMillis: Long, earcon: Boolean, quickAnswer: Boolean = false, followUp: Boolean = false): String {
        VoiceBus.hearing(Hearing())
        VoiceBus.update { it.copy(phase = VoicePhase.LISTENING, partial = "", lastError = null, followUp = followUp) }
        mode = Mode.BUSY
        val route = graph.audioRoutes.route()
        val usesComm = route.requestInput?.needsCommunication == true
        if (usesComm) cues.closeNow()
        val opened = graph.audioRoutes.openRequestMic(route)
        requestMic = opened?.close
        useMic(route.requestInput)
        val earconDevice = opened?.output ?: graph.audioRoutes.info(route.output)
        var beep: Job? = null
        val closeMic = {
            if (requestMic != null) {
                useMic(graph.audioRoutes.route().wakeInput)
                requestMic?.invoke()
                requestMic = null
            }
        }
        try {
            val beepMillis = if (earcon && graph.settings.current.earcons) Earcons.durationMillis(Earcon.WAKE, route, earconDevice) else 0L
            return transcribe(
                noSpeechMillis,
                beepMillis,
                quickAnswer,
                onListening = { if (earcon) beep = lifecycleScope.launch(guard) { playEarcon(Earcon.WAKE, route, earconDevice) } },
                onListenEnd = { cancelled ->
                    beep?.cancel()
                    closeMic()
                    if (usesComm && !cancelled) graph.audioRoutes.route().let { r -> cues.open(r, graph.audioRoutes.info(r.output)) }
                },
            )
        } catch (e: CancellationException) {
            beep?.cancel()
            throw e
        } finally {
            useMic(graph.audioRoutes.route().wakeInput)
            requestMic?.invoke()
            requestMic = null
        }
    }

    private suspend fun transcribe(noSpeechMillis: Long, beepMillis: Long, quickAnswer: Boolean, onListening: () -> Unit, onListenEnd: (Boolean) -> Unit = {}): String {
        val settings = graph.settings.current
        val engine = sttEngine()
        latestPartial = ""
        sttProblem = null
        val session = try {
            engine.start(settings.language, settings.extraLanguages) { partial ->
                latestPartial = partial
                VoiceBus.update { it.copy(partial = partial) }
            }
        } catch (e: Exception) {
            Logger.w("STT start failed", e)
            VoiceBus.update { it.copy(lastError = e.message) }
            sttProblem = SttProblem.UNAVAILABLE
            if (!holdForAttach) speak(spoken(R.string.voice_stt_unavailable), force = true)
            return ""
        }
        vad?.reset()
        if (settings.labsCommands) commandRecorder.start(
            JSONObject()
                .put("engine", engine.name)
                .put("trigger", VoiceBus.status.value.lastTrigger?.name)
                .put("screenOn", getSystemService(PowerManager::class.java).isInteractive)
                .put("sinceLastListenSeconds", if (lastListenEndAt == 0L) null else (SystemClock.elapsedRealtime() - lastListenEndAt) / 1000)
                .put("levelVoice", settings.levelVoice)
                .put("noiseReduction", settings.reduceNoise)
                .put("gainDbAtStart", leveler.gainDb.toDouble())
                .put("floorDbAtStart", leveler.floorDb.toDouble())
                .put("silenceMillis", settings.silenceMillis)
                .put("route", graph.audioRoutes.describe())
                .put("audioMode", audio.mode),
        )
        val micRoute = graph.audioRoutes.route()
        val phoneMic = !micRoute.car && micRoute.requestInput?.type.let { it == null || it == AudioDeviceInfo.TYPE_BUILTIN_MIC }
        val gate = speakerProfile?.takeIf { Lab.ON && phoneMic }?.let { SpeakerGate(this, it) }
        var sink = CommandSink(session, noSpeechMillis, beepMillis = beepMillis, quickAnswer = quickAnswer, gate = gate)
        var early: Deferred<Result<String>>? = null
        var grace: Deferred<Result<String>>? = null
        var cancelled = false
        try {
            commandSink = sink
            mode = Mode.COMMAND
            onListening()
            while (true) {
                commandSink = sink
                mode = Mode.COMMAND
                val endpoint = sink.endpoint.await()
                Logger.i("Endpoint $endpoint after ${sink.elapsedMillis} ms")
                commandRecorder.event("endpoint", endpoint.name)
                gate?.endpoint = endpoint.name
                val voiceGone = endpoint == Endpoint.VOICE_GONE
                if (voiceGone) {
                    session.dropSpeculation()
                    session.endAudioAt(gate?.cutSample)
                    Logger.ux("voice_gone", gate?.cutSample?.let { it * 1000 / AudioSpec.SAMPLE_RATE })
                }
                if (endpoint == Endpoint.NO_SPEECH || endpoint == Endpoint.CANCELLED) {
                    cancelled = endpoint == Endpoint.CANCELLED
                    session.cancel()
                    commandRecorder.finish(null)
                    return ""
                }
                if ((endpoint != Endpoint.SPEECH_END && !voiceGone) || !session.resumable) break
                sink.inGrace = true
                val pending = lifecycleScope.async { runCatching { session.finish() } }
                grace = pending
                val graceStart = SystemClock.elapsedRealtime()
                val graceLimit = if (voiceGone) VOICE_GONE_GRACE_MILLIS else RESUME_GRACE_MILLIS
                val minGrace = if (voiceGone) VOICE_GONE_GRACE_MILLIS else MIN_GRACE_MILLIS
                val resumed = withTimeoutOrNull(graceLimit) {
                    while (!sink.sendNow && !sink.resumed.isCompleted && !(pending.isCompleted && SystemClock.elapsedRealtime() - graceStart >= minGrace)) delay(GRACE_POLL_MILLIS)
                    sink.resumed.isCompleted && !sink.sendNow
                } == true
                if (!resumed) {
                    sink.inGrace = false
                    early = pending
                    break
                }
                pending.cancel()
                session.dropSpeculation()
                session.endAudioAt(null)
                gate?.rearm()
                Logger.i("Speech resumed after the endpoint")
                commandRecorder.event("resumed")
                sink = CommandSink(session, noSpeechMillis, quickAnswer = quickAnswer, speechStarted = true, elapsedMillis = sink.elapsedMillis, gate = gate)
            }
        } catch (e: CancellationException) {
            cancelled = true
            grace?.cancel()
            session.cancel()
            commandRecorder.finish(null)
            throw e
        } finally {
            mode = Mode.BUSY
            commandSink = null
            gate?.close()
            lastListenEndAt = SystemClock.elapsedRealtime()
            lastVoiceActivity = monotonicMillis()
            commandRecorder.put("gainDbAtEnd", leveler.gainDb.toDouble())
            onListenEnd(cancelled)
        }
        val cues = lifecycleScope.launch(guard) {
            playEarcon(Earcon.WORKING)
            waitingCues { true }
        }
        VoiceBus.update { it.copy(phase = VoicePhase.TRANSCRIBING) }
        val transcribing = System.currentTimeMillis()
        return runCatching {
            try {
                early?.await()?.getOrThrow() ?: session.finish()
            } catch (e: CancellationException) {
                early?.cancel()
                session.cancel()
                throw e
            } finally {
                cues.cancel()
            }
        }
            .onFailure { if (it is CancellationException) throw it }
            .also { Logger.i("Transcript ready ${System.currentTimeMillis() - transcribing} ms after endpoint") }
            .onSuccess { VoiceBus.update { s -> s.copy(speechLanguageMissing = false) } }
            .onFailure {
                Logger.w("STT failed", it)
                val missing = (it as? SttException)?.languageMissing == true
                VoiceBus.update { s -> s.copy(lastError = it.message, speechLanguageMissing = missing || s.speechLanguageMissing) }
                failedAudio = session.recorded()?.takeIf { _ -> !missing && it is IOException }
                if (failedAudio == null) sttProblem = if (missing) SttProblem.UNAVAILABLE else SttProblem.FAILED
                if (failedAudio == null && !holdForAttach) speak(spoken(if (missing) R.string.voice_language_missing else R.string.voice_stt_failed), force = true)
            }
            .getOrDefault("")
            .let { text -> if (JunkTranscript.isHallucination(text)) "".also { Logger.i("Dropped a known STT hallucination") } else text }
            .also { text -> Logger.content("Heard", text) }
            .also { text -> commandRecorder.finish(text) }
            .let { text ->
                if (settings.sttCleanup && !quickAnswer && !holdForAttach && text.isNotBlank()) {
                    val cleaning = lifecycleScope.launch(guard) { waitingCues { true } }
                    try {
                        GeminiOnDevice.clean(text).also { Logger.content("Cleaned", it) }
                    } finally {
                        cleaning.cancel()
                    }
                } else {
                    text
                }
            }
    }

    private fun agentSaidStop(): Boolean {
        val s = graph.settings.current
        val ignored = (StopText.words(s.agentName) + StopText.words(s.wakePhrase)).toSet()
        val words = VoiceBus.status.value.stopPhrases.flatMap { StopText.words(it.label) }.filter { it !in ignored }.toSet()
        return speaker.spokeRecently(words).also { if (it) Logger.i("Stop phrase ignored: the agent just said it") }
    }

    private fun onStopHit(detector: AcousticWakeDetector, hit: Detection, now: Long, working: Boolean) {
        val cleaned = echoActive
        if (!cleaned && agentSaidStop()) {
            hits.record(hit, now, idle = !working, echo = true)
            return
        }
        val listening = mode == Mode.COMMAND
        lifecycleScope.launch(Dispatchers.Default + guard) {
            val echo = !cleaned && agentVoiceMatches(detector, hit)
            hits.record(hit, now, idle = !working, echo = echo)
            if (echo) return@launch
            if (!listening && !voiced(STOP_VOICED_SAMPLES, "Stop phrase")) return@launch
            if (listening && !partialHasStopPhrase()) return@launch
            if (!listening && !cleaned && stopTests == 0 && !clipHasStopPhrase()) return@launch
            withContext(Dispatchers.Main) { onStopPhrase(now, working) }
        }
    }

    private suspend fun clipHasStopPhrase(): Boolean {
        val s = graph.settings.current
        return clipHas(VoiceBus.status.value.stopPhrases.map { it.label }, listOf(s.agentName, s.wakePhrase), "Stop phrase")
    }

    private suspend fun clipHas(labels: List<String>, ignored: List<String>, what: String): Boolean {
        delay(PHRASE_AFTER_MILLIS)
        val clip = hits.recent(PHRASE_CLIP_SAMPLES).let { f -> ShortArray(f.size) { (f[it] * 32768f).coerceIn(-32768f, 32767f).toInt().toShort() } }
        val text = transcribeClip(clip) ?: return true
        return StopText.contains(text, labels, ignored)
            .also { if (!it) Logger.content("$what ignored: the audio does not contain it", text) }
    }

    private suspend fun partialHasStopPhrase(): Boolean {
        val s = graph.settings.current
        val labels = VoiceBus.status.value.stopPhrases.map { it.label }
        val ignored = listOf(s.agentName, s.wakePhrase)
        var sawText = false
        val deadline = SystemClock.elapsedRealtime() + STOP_TRANSCRIPT_WAIT_MILLIS
        var found = false
        while (!found && SystemClock.elapsedRealtime() < deadline) {
            val partial = latestPartial
            if (partial.isNotBlank()) sawText = true
            found = StopText.contains(partial, labels, ignored)
            if (!found) delay(GRACE_POLL_MILLIS)
        }
        if (!found && sawText) Logger.i("Stop phrase ignored: the live transcript does not contain it")
        return found || (!sawText && clipHasStopPhrase())
    }

    private fun agentVoiceMatches(detector: AcousticWakeDetector, hit: Detection): Boolean {
        val played = speaker.recentPlayback() ?: return false
        val embedder = embedder ?: return false
        val score = runCatching { detector.stopScore(embedder.embeddings(played)) }.onFailure { Logger.w("Agent voice check failed", it) }.getOrNull() ?: return false
        val limit = minOf(detector.stopThreshold(graph.settings.current.wakeThreshold) + AGENT_VOICE_MARGIN, hit.score + AGENT_VOICE_OVER_MIC)
        Logger.i("Stop phrase check: mic ${"%.3f".format(hit.score)}, agent voice ${"%.3f".format(score)}, limit ${"%.3f".format(limit)}")
        return (score < limit).also { if (it) Logger.i("Stop phrase ignored: the agent's own voice matches it") }
    }

    private fun isStopText(text: String): Boolean {
        val s = graph.settings.current
        return StopText.matches(text, VoiceBus.status.value.stopPhrases.map { it.label }, listOf(s.agentName, s.wakePhrase))
    }

    private fun isRepeatText(text: String): Boolean {
        val s = graph.settings.current
        val phrases = (listOf(s.language) + s.extraLanguages).flatMap { Languages.resources(this, it).getStringArray(R.array.voice_repeat_phrases).toList() }
        return StopText.matches(text, phrases, listOf(s.agentName, s.wakePhrase))
    }

    private suspend fun confirmByVoice(request: ConfirmationRequest) {
        confirming = true
        try {
            askByVoice(request)
        } finally {
            confirming = false
        }
    }

    private suspend fun askByVoice(request: ConfirmationRequest) {
        val previous = VoiceBus.status.value.phase
        try {
            askAndListen(request)
        } finally {
            VoiceBus.update { it.copy(phase = previous) }
        }
    }

    private suspend fun askAndListen(request: ConfirmationRequest) {
        if (endedByButton || inCall()) {
            request.unanswered = if (inCall()) Unanswered.IN_CALL else Unanswered.STOPPED
            request.answer.complete(false)
            return
        }
        asking = request
        try {
            askAndListenNow(request)
        } finally {
            asking = null
        }
    }

    private suspend fun askAndListenNow(request: ConfirmationRequest) {
        VoiceBus.update { it.copy(phase = VoicePhase.SPEAKING) }
        speak(request.prompt, force = true)
        var reprompted = true
        var failures = 0
        repeat(2) {
            if (!reprompted) speak(spoken(R.string.voice_confirm_again), force = true)
            reprompted = false
            if (inCall()) {
                request.unanswered = Unanswered.IN_CALL
                request.answer.complete(false)
                return
            }
            val heard = listen(CONFIRM_TIMEOUT_MILLIS, earcon = true, quickAnswer = true)
            holdForAttach = false
            if (failedAudio != null || sttProblem != null) {
                failedAudio = null
                failures++
                if (sttProblem == null) speak(spoken(R.string.voice_stt_failed), force = true)
                reprompted = true
                return@repeat
            }
            val answer = YesNo.parse(heard)
            if (answer == true && YesNo.isBare(heard)) {
                request.answer.complete(true)
                return
            }
            if (answer != null || YesNo.isCorrection(heard)) {
                val correction = when (answer) {
                    true -> true
                    false -> YesNo.changesRequest(heard) || YesNo.startsYes(heard)
                    null -> true
                }
                if (correction && !YesNo.isBare(heard)) request.remark = heard.trim()
                request.answer.complete(false)
                return
            }
        }
        request.unanswered = if (failures >= 2) Unanswered.NOT_UNDERSTOOD else Unanswered.NO_ANSWER
        request.answer.complete(false)
    }

    private suspend fun speak(raw: String, force: Boolean = false, local: Boolean = false): Boolean {
        if ((muted || !graph.settings.current.spokenReplies) && !force) return false
        val ticket = speaker.ticket()
        val text = SpeechText.clean(raw)
        if (text.isBlank()) return false
        val settings = graph.settings.current
        val cloud = SpeechSource.from(settings)?.takeUnless { local || (it is CloudVoice && LinkSpeed.slowDownlink(this)) }
        val language = if (settings.extraLanguages.isEmpty() || text.length < SHORT_REPLY_CHARS) settings.language else {
            ReplyLanguage.detect(this, text, listOf(settings.language) + settings.extraLanguages)
                .takeIf { it == settings.language || cloud != null || speaker.speaks(it) } ?: settings.language
        }
        val voice = settings.ttsVoice.takeIf { language == settings.language }.orEmpty()
        speech.withLock {
            Logger.ux("speak_start", text.length)
            val route = graph.audioRoutes.route()
            VoiceBus.update { it.copy(speaking = true) }
            buttons.arm(settings.silenceButtons, phone = route.output == null && !route.car)
            detector?.bestStopScore = Float.POSITIVE_INFINITY
            try {
                speaker.speak(text, language, voice, settings.speechRate, cloud, route, ticket, route.speechGain(settings.phoneVolume))
                if (speaker.silent) playEarcon(Earcon.ERROR, route)
                return speaker.cut
            } finally {
                detector?.let { d ->
                    if (VoiceBus.status.value.stopPhrases.isNotEmpty()) {
                        Logger.i("Stop phrase best score while speaking: ${"%.3f".format(d.bestStopScore)}, threshold ${"%.3f".format(d.stopThreshold(settings.wakeThreshold))}")
                    }
                }
                buttons.disarm()
                cueEndAt = SystemClock.elapsedRealtime() + CUE_ECHO_MILLIS
                lastVoiceActivity = monotonicMillis()
                VoiceBus.update { it.copy(speaking = false) }
                Logger.ux("speak_end")
            }
        }
    }

    private suspend fun waitingCues(onlyWhen: () -> Boolean) {
        while (true) {
            delay(PULSE_MILLIS)
            if (!onlyWhen()) continue
            val waiting = VoiceBus.status.value.phase == VoicePhase.TRANSCRIBING || graph.agent.wait.value != null
            val route = graph.audioRoutes.route()
            playEarcon(if (waiting) Earcon.WAITING else Earcon.PULSE, route, boost = if (route.car || route.output != null) EXTERNAL_PULSE_BOOST else 1f)
        }
    }

    private class Line(val text: String, val local: Boolean = false)

    private fun openChat(): String? = if (sameChat) graph.conversation.current.value.id else null

    private fun dropResend() {
        resends.forEach {
            Logger.content("Queued resend dropped", it.text ?: "audio")
            it.turnId?.let(graph.agent::withdraw)
        }
        resends.clear()
    }

    private fun queuedMessage(reason: DeliveryFailure): Int = when (reason) {
        DeliveryFailure.OFFLINE -> R.string.voice_resend_queued
        DeliveryFailure.UNREACHABLE -> R.string.voice_resend_queued_unreachable
        DeliveryFailure.STALLED -> R.string.voice_resend_queued_stalled
    }

    private fun queueResend(pending: Resend, now: Boolean = true, first: Boolean = false) {
        if (first) resends.addFirst(pending) else resends.addLast(pending)
        if (now) resendSignal.trySend(Unit)
        if (resendJob?.isActive == true) return
        resendJob = lifecycleScope.launch(guard) {
            while (true) {
                val waiting = resends.peekFirst() ?: break
                if (SystemClock.elapsedRealtime() - waiting.at > RESEND_WINDOW_MILLIS) {
                    Logger.i("Resend window over, dropping: ${waiting.text ?: "audio"}")
                    resends.remove(waiting)
                    waiting.turnId?.let { id -> graph.conversation.update(id) { it.copy(status = TurnStatus.CANCELLED, stopReason = StopReason.EXPIRED) } }
                    graph.agent.missed(waiting.text, waiting.askedAt)
                    graph.notices.dropped(waiting.text ?: spoken(R.string.voice_resend_dropped_audio))
                    continue
                }
                withTimeoutOrNull(RESEND_BACKOFF_MILLIS[minOf(waiting.attempts, RESEND_BACKOFF_MILLIS.lastIndex)]) { resendSignal.receive() }
                val next = resends.peekFirst() ?: break
                if (askedAgain(next)) {
                    Logger.content("Queued request asked again, dropped", next.text.orEmpty())
                    resends.remove(next)
                    next.turnId?.let(graph.conversation::drop)
                    continue
                }
                if (commandJob?.isActive == true || graph.agent.attended || inCall() || !ready(next)) continue
                resends.remove(next)
                val hold = graph.playback.reserve()
                commandJob = lifecycleScope.launch(guard) { runResend(next, hold) }
                commandJob?.join()
            }
        }
    }

    private fun askedAgain(pending: Resend): Boolean {
        val text = pending.text?.let(::normalized) ?: return false
        return (listOf(graph.conversation.current.value) + graph.conversation.chats.value)
            .flatMap { it.turns }
            .any { it.id > pending.askedAt && it.status == TurnStatus.ANSWERED && normalized(it.input) == text }
    }

    private fun normalized(text: String): String = text.lowercase().filter { it.isLetterOrDigit() }

    private suspend fun ready(pending: Resend): Boolean {
        if (!NetworkInfo.present(this)) return false
        if (pending.reason == DeliveryFailure.OFFLINE) return true
        val settings = graph.settings.current
        return Http.reachable(if (pending.sttDown) settings.sttCloud.baseUrl else settings.baseUrl)
    }

    private suspend fun runResend(pending: Resend, hold: Long) {
        acquireWakeLock()
        resending = true
        try {
            Logger.content("Resending (attempt ${pending.attempts + 1})", pending.text ?: "${pending.audio?.size} samples")
            val text = pending.text ?: pending.audio?.let { audio ->
                val heard = transcribeLater(audio)
                if (heard == null) {
                    val offline = !NetworkInfo.present(this)
                    return queueResend(pending.retry(if (offline) DeliveryFailure.OFFLINE else DeliveryFailure.UNREACHABLE, sttDown = !offline), now = false, first = true)
                }
                heard
            } ?: return
            if (text.isBlank()) {
                if (pending.audio != null) graph.notices.dropped(spoken(R.string.voice_resend_dropped_audio))
                return
            }
            pending.chatId?.let(graph.conversation::open)
            pending.turnId?.let(graph.conversation::drop)
            sameChat = pending.chatId != null && graph.conversation.current.value.id == pending.chatId
            val gated = quietNow() || doNotDisturb()
            graph.playback.hold()
            val turn = coroutineScope {
                val announce = launch {
                    graph.agent.delivery.first { it == Delivery.ACCEPTED }
                    if (gated) return@launch
                    speak(
                        spoken(
                            when {
                                pending.sttDown || pending.reason == DeliveryFailure.STALLED -> R.string.voice_resend_sent
                                pending.reason == DeliveryFailure.OFFLINE -> R.string.voice_resend_now
                                else -> R.string.voice_resend_now_reachable
                            },
                        ),
                    )
                }
                VoiceBus.update { it.copy(phase = VoicePhase.THINKING, partial = text) }
                runWithHold(text).also { announce.cancel() }
            }
            if (turn.undelivered) return queueResend(pending.retry(turn.failure ?: DeliveryFailure.UNREACHABLE, text = text, audio = null, sttDown = false, turnId = turn.id), now = false, first = true)
            if (turn.quiet || turn.status == TurnStatus.WAITING) return
            if (gated) {
                if (!turn.replySpoken) graph.agent.unheard(turn)
                return
            }
            VoiceBus.update { it.copy(phase = VoicePhase.SPEAKING) }
            if (!turn.replySpoken && speak(spoken(R.string.voice_resend_reply, text.take(RESEND_QUOTE_CHARS), turn.reply))) graph.agent.unheard(turn)
        } finally {
            resending = false
            mode = Mode.WAKE
            VoiceBus.update { it.copy(phase = if (running) VoicePhase.WAITING else VoicePhase.OFF, partial = "") }
            withContext(NonCancellable) { graph.playback.release(hold) }
            releaseWakeLock()
        }
    }

    private suspend fun transcribe(audio: ShortArray): String {
        val settings = graph.settings.current
        val session = sttEngine().start(settings.language, settings.extraLanguages) {}
        var offset = 0
        while (offset < audio.size) {
            val size = minOf(AudioSpec.CHUNK_SAMPLES, audio.size - offset)
            session.accept(audio.copyOfRange(offset, offset + size), size)
            offset += size
        }
        return session.finish().also { Logger.content("Heard later", it) }
    }

    private suspend fun transcribeClip(audio: ShortArray): String? = try {
        transcribe(audio)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Logger.w("Clip transcription failed", e)
        null
    }

    private suspend fun transcribeLater(audio: ShortArray): String? {
        return try {
            transcribe(audio)
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            Logger.i("Late transcription still offline")
            null
        } catch (e: Exception) {
            Logger.w("Late transcription failed", e)
            ""
        }
    }

    private fun fetchSelectedModels() {
        val settings = graph.settings.current
        if (settings.sttEngine == SttEngine.PARAKEET && Parakeet.state.value == ModelState.Missing) Parakeet.model.download()
        if (settings.ttsEngine == TtsEngine.PHONON && Phonon.state.value == ModelState.Missing) Phonon.model.download()
    }

    private fun fetchWhenUnmetered(model: ModelDownload) {
        val connectivity = getSystemService(ConnectivityManager::class.java)
        val caps = connectivity.getNetworkCapabilities(connectivity.activeNetwork) ?: return
        if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)) model.download()
    }

    private suspend fun noRequest() {
        val prefs = getSharedPreferences(HINT_PREFS, MODE_PRIVATE)
        val told = prefs.getInt(KEY_NO_REQUEST_HINTS, 0)
        if (told < NO_REQUEST_HINTS) {
            prefs.edit().putInt(KEY_NO_REQUEST_HINTS, told + 1).apply()
            speak(spoken(R.string.voice_no_request), force = true)
        } else {
            playEarcon(Earcon.CLOSE)
        }
    }

    private fun holdPhrase(): String? {
        val phrases = graph.settings.current.holdPhrases ?: localizedResources().getStringArray(R.array.voice_hold_phrases).toList()
        return HoldPhrases.pick(phrases, lastHoldPhrase)?.also { lastHoldPhrase = it }
    }

    private fun localizedResources(): Resources = Languages.resources(this, graph.settings.current.language)

    private fun spoken(id: Int): String = localizedResources().getString(id)

    private fun spoken(id: Int, vararg args: Any): String = localizedResources().getString(id, *args)

    private suspend fun playEarcon(earcon: Earcon, route: AudioRoute = graph.audioRoutes.route(), device: android.media.AudioDeviceInfo? = graph.audioRoutes.info(route.output), boost: Float = 1f) {
        if (!graph.settings.current.earcons) return
        cuesPlaying.incrementAndGet()
        try {
            runCatching { Earcons.play(earcon, route, device, graph.settings.current.let { route.cueGain(it.phoneVolume, it.earconVolume) } * boost) }
                .onFailure { if (it !is CancellationException) Logger.w("Earcon $earcon failed", it) }
        } finally {
            cueEndAt = SystemClock.elapsedRealtime() + CUE_ECHO_MILLIS
            cuesPlaying.decrementAndGet()
        }
    }

    private suspend fun checkSpeechLanguage() {
        if (sttEngine() !is AndroidSpeechToText) return VoiceBus.update { it.copy(speechLanguageMissing = false) }
        val installed = AndroidSpeechToText.languageInstalled(this, graph.settings.current.language) ?: return
        VoiceBus.update { it.copy(speechLanguageMissing = !installed) }
    }

    private fun sttEngine(): SpeechToText {
        val settings = graph.settings.current
        val cloud = settings.sttCloud
        val remote = OpenAiSpeechToText(
            apiKey = { graph.settings.current.key(Credential.of(cloud.provider)) },
            baseUrl = sttUrlOverride?.takeIf { BuildConfig.DEBUG } ?: cloud.baseUrl,
            model = if (BuildConfig.DEBUG && sttUrlOverride != null) settings.sttModel.ifBlank { cloud.models.first() } else settings.effectiveSttModel,
            cacheDir = cacheDir,
        )
        return when {
            settings.sttEngine == SttEngine.CLOUD && remote.isAvailable() -> FallbackSpeechToText(remote, AndroidSpeechToText(this))
            settings.sttEngine == SttEngine.PARAKEET && Parakeet.installed() -> FallbackSpeechToText(ParakeetSpeechToText(), AndroidSpeechToText(this))
            settings.sttEngine == SttEngine.GEMINI && GeminiOnDevice.speech.value == OnDeviceState.AVAILABLE -> FallbackSpeechToText(MlKitSpeechToText(cacheDir), AndroidSpeechToText(this))
            else -> AndroidSpeechToText(this)
        }
    }

    private fun clearEnrollment() {
        lifecycleScope.launch(Dispatchers.IO + guard) {
            templates.clear()
            userSpeech.clear()
            falseWakes.clear()
            falseStops.clear()
            reloadDetectorNow()
        }
    }

    private fun markWake(key: String?, falseWake: Boolean) {
        lifecycleScope.launch(Dispatchers.IO + guard) { marking.withLock { markWakeNow(key, falseWake) } }
    }

    private suspend fun markWakeNow(key: String?, falseWake: Boolean) {
        val dir = WakeHitRecorder.dir(this) ?: return
        val hit = (if (key == null) WakeHitRecorder.lastWake(dir) else WakeHitRecorder.find(dir, key)) ?: return
        val marked = WakeHitRecorder.mark(hit, falseWake) ?: return
        val store = if (marked.kind == "wake") falseWakes else falseStops
        if (falseWake) {
            val frames = withContext(Dispatchers.Default) {
                val e = detectorLock.withLock { embedder ?: SpeechEmbedder(assets).also { embedder = it } }
                e.embeddings(WakeHitRecorder.samples(marked.file))
            }
            store.add(marked.key, frames)
        } else {
            store.remove(marked.key)
        }
        Logger.i("${marked.kind} ${marked.key} marked ${if (falseWake) "false" else "true"}")
        reloadDetectorNow()
        VoiceBus.update { it.copy(wakeMarks = it.wakeMarks + 1) }
    }

    private fun deleteStopPhrase(id: String) {
        lifecycleScope.launch(Dispatchers.IO + guard) {
            stopPhrases.delete(id)
            reloadDetectorNow()
        }
    }

    private fun startEnrollment(append: Boolean, stop: Pair<String, String>?, speech: Boolean) {
        val turn = commandJob
        if (turn?.isActive == true) {
            lifecycleScope.launch(guard) {
                turn.cancelAndJoin()
                startEnrollment(append, stop, speech)
            }
            return
        }
        enrollAppend = append
        enrollStop = stop
        enrollSpeech = speech
        enrollSamples = 0
        enrollBuffer = ShortArray(AudioSpec.SAMPLE_RATE * MAX_ENROLL_SECONDS)
        enrollCounter = UtteranceCounter(AudioSpec.SAMPLE_RATE)
        mode = Mode.ENROLL
        VoiceBus.update { it.copy(phase = VoicePhase.ENROLLING, enrolledPhrases = 0, enrollRejected = false, enrollFailed = false, enrollUnheard = false, enrollingSpeech = speech) }
    }

    private fun feedEnrollment(pcm: ShortArray, n: Int, chunk: FloatArray) {
        val enrollBuffer = enrollBuffer
        if (enrollBuffer.isEmpty() || SystemClock.elapsedRealtime() < enrollMutedUntil) return
        val copy = minOf(n, enrollBuffer.size - enrollSamples)
        if (copy > 0) {
            pcm.copyInto(enrollBuffer, enrollSamples, 0, copy)
            enrollSamples += copy
        }
        if (!enrollSpeech && enrollCounter?.accept(chunk) == true) {
            VoiceBus.update { it.copy(enrolledPhrases = it.enrolledPhrases + 1) }
            if (graph.settings.current.earcons) {
                enrollMutedUntil = SystemClock.elapsedRealtime() + EARCON_MUTE_MILLIS
                lifecycleScope.launch(guard) { runCatching { Earcons.play(Earcon.DONE) } }
            }
        }
        if (enrollSamples >= enrollBuffer.size) lifecycleScope.launch(guard) { finishEnrollment(save = true) }
    }

    private fun finishEnrollment(save: Boolean) {
        if (mode != Mode.ENROLL) return
        mode = Mode.BUSY
        val audio = enrollBuffer.copyOf(enrollSamples)
        enrollBuffer = EMPTY_PCM
        enrollCounter = null
        lifecycleScope.launch(guard) {
            try {
                saveEnrollment(save, audio)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.e("Enrollment save failed", e)
                VoiceBus.update { it.copy(enrollRejected = true, enrollFailed = true) }
            } finally {
                withContext(NonCancellable + Dispatchers.IO) { runCatching { reloadDetectorNow() }.onFailure { Logger.e("Wake detector load failed", it) } }
                if (mode == Mode.BUSY) {
                    mode = Mode.WAKE
                    VoiceBus.update { it.copy(phase = VoicePhase.WAITING) }
                }
            }
        }
    }

    private suspend fun saveEnrollment(save: Boolean, audio: ShortArray) {
        if (save && audio.isNotEmpty() && enrollSpeech) {
            val frames = withContext(Dispatchers.Default) {
                val e = detectorLock.withLock { embedder ?: SpeechEmbedder(assets).also { embedder = it } }
                e.embeddings(FloatArray(audio.size) { audio[it].toFloat() })
            }
            withContext(Dispatchers.IO) {
                userSpeech.add(frames)
                saveSample(audio, "speech")
            }
            Logger.i("Speech recording: ${frames.size} frames")
        } else if (save && audio.isNotEmpty()) {
            val stop = enrollStop
            val takes = withContext(Dispatchers.Default) {
                val e = detectorLock.withLock { embedder ?: SpeechEmbedder(assets).also { embedder = it } }
                AcousticWakeDetector.buildTakes(e, audio)
            }
            val built = (if (stop != null) takes.filter { saysPhrase(it.pcm, stop.second) } else takes).map { it.template }
            if (built.isNotEmpty()) {
                withContext(Dispatchers.IO) {
                    if (stop != null) {
                        stopPhrases.save(stop.first, stop.second, built, enrollAppend)
                    } else {
                        if (!enrollAppend) templates.clearSamples()
                        templates.save(if (enrollAppend) WakeTemplates.merge(templates.load(), built) else built)
                        saveSample(audio, "enroll")
                    }
                }
            }
            if (built.isEmpty()) VoiceBus.update { it.copy(enrollRejected = true, enrollUnheard = takes.isNotEmpty()) }
            Logger.i("Enrollment built ${built.size} templates from ${takes.size} takes")
        }
    }

    private suspend fun saysPhrase(audio: ShortArray, label: String): Boolean {
        val s = graph.settings.current
        val text = transcribeClip(audio) ?: return true
        return StopText.contains(text, listOf(label), listOf(s.agentName, s.wakePhrase))
    }

    private fun saveSample(pcm: ShortArray, kind: String) {
        val bytes = ByteBuffer.allocate(pcm.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        pcm.forEach { bytes.putShort(it) }
        val name = "$kind-${System.currentTimeMillis()}.wav"
        val temp = File(templates.samplesDir, "$name.tmp")
        temp.writeBytes(OpenAiSpeechToText.wav(bytes.array()))
        temp.renameTo(File(templates.samplesDir, name))
    }

    private fun acquireWakeLock() {
        val lock = wakeLock ?: getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "marionette:turn")
            .apply { setReferenceCounted(false) }
            .also { wakeLock = it }
        lock.acquire(TURN_WAKE_LOCK_MILLIS)
    }

    private fun releaseWakeLock() {
        wakeLock?.takeIf { it.isHeld }?.release()
    }

    private fun micSilenced(silenced: Boolean) {
        if (micTaken == silenced) return
        micTaken = silenced
        VoiceBus.update { it.copy(micTaken = silenced) }
        Logger.i(if (silenced) "Microphone taken by another app" else "Microphone back")
        updateNotification()
    }

    private fun updateNotification() {
        if (!running) return
        runCatching { getSystemService(android.app.NotificationManager::class.java).notify(NOTIFICATION_ID, notification()) }
    }

    private fun notification(): Notification {
        val status = VoiceBus.status.value
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val text = when {
            micTaken -> getString(R.string.notification_mic_taken)
            status.micError != null -> status.micError
            else -> when (status.phase) {
            VoicePhase.LISTENING -> getString(R.string.notification_listening)
            VoicePhase.TRANSCRIBING -> getString(R.string.notification_transcribing)
            VoicePhase.THINKING -> getString(R.string.notification_thinking)
            VoicePhase.SPEAKING -> getString(R.string.notification_speaking)
            VoicePhase.ENROLLING -> getString(R.string.notification_enrolling)
            VoicePhase.PAUSED -> if (status.quiet) getString(R.string.notification_quiet, QuietHours.label(graph.settings.current.quietEnd)) else getString(R.string.notification_paused)
            else -> if (status.wakeListening) getString(R.string.notification_waiting_wake) else getString(R.string.notification_waiting)
            }
        }
        val builder = NotificationCompat.Builder(this, MarionetteApp.CHANNEL_LISTENER)
            .setSmallIcon(if (status.phase == VoicePhase.PAUSED) R.drawable.ic_notification_paused else R.drawable.ic_notification)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        when (status.phase) {
            VoicePhase.LISTENING, VoicePhase.TRANSCRIBING, VoicePhase.THINKING, VoicePhase.SPEAKING ->
                builder.addAction(0, getString(R.string.action_cancel), serviceIntent(5, ACTION_CANCEL))
            VoicePhase.PAUSED -> builder.addAction(0, getString(R.string.action_listen), serviceIntent(4, ACTION_RESUME))
            VoicePhase.ENROLLING -> Unit
            else -> builder.addAction(0, getString(R.string.action_pause), serviceIntent(3, ACTION_PAUSE))
        }
        if (graph.settings.current.notificationTalk) {
            val talk = intent(this, ACTION_TALK).putExtra(EXTRA_SOURCE, TriggerSource.NOTIFICATION.ordinal)
            builder.addAction(0, getString(R.string.action_talk), PendingIntent.getForegroundService(this, 1, talk, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        }
        builder.addAction(0, getString(R.string.action_turn_off), serviceIntent(2, ACTION_STOP))
        return builder.build()
    }

    private suspend fun trackProgress() {
        var shown: String? = null
        try {
            while (true) {
                val turn = graph.agent.working()
                val step = turn?.steps?.lastOrNull()?.let { if (it is ToolStep) it.summary.ifBlank { it.tool } else (it as? Note)?.text }
                val text = step ?: turn?.input
                val appVisible = ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
                val title = when (graph.agent.wait.value?.cause) {
                    WaitCause.CONNECTING, WaitCause.UPLOADING -> R.string.progress_title_sending
                    WaitCause.RETRY_NETWORK, WaitCause.RETRY_SERVER, WaitCause.RECONNECTING -> R.string.progress_title_retrying
                    else -> R.string.progress_title
                }
                if (AssistantSession.isShown || appVisible || text.isNullOrBlank()) {
                    if (shown != null) clearProgress()
                    shown = null
                } else if ("$title$text" != shown) {
                    shown = "$title$text"
                    postProgress(title, text)
                }
                delay(PROGRESS_POLL_MILLIS)
            }
        } finally {
            clearProgress()
        }
    }

    private fun postProgress(title: Int, text: String) {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val open = PendingIntent.getActivity(this, 1, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(this, MarionetteApp.CHANNEL_TIPS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(title, graph.settings.current.agentName))
            .setContentText(text)
            .setProgress(0, 0, true)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setContentIntent(open)
            .addAction(0, getString(R.string.action_cancel), serviceIntent(6, ACTION_CANCEL))
            .build()
        runCatching { getSystemService(NotificationManager::class.java).notify(PROGRESS_NOTIFICATION_ID, notification) }
    }

    private fun clearProgress() {
        runCatching { getSystemService(NotificationManager::class.java).cancel(PROGRESS_NOTIFICATION_ID) }
    }

    private fun serviceIntent(code: Int, action: String): PendingIntent =
        PendingIntent.getForegroundService(this, code, intent(this, action), PendingIntent.FLAG_IMMUTABLE)

    companion object {
        private val EMPTY_PCM = ShortArray(0)
        fun notifyStopped(context: Context) {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
            val open = PendingIntent.getActivity(
                context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE,
            )
            val notification = NotificationCompat.Builder(context, MarionetteApp.CHANNEL_ALERTS)
                .setSmallIcon(R.drawable.ic_notification_paused)
                .setContentTitle(context.getString(R.string.listening_stopped_title))
                .setContentText(context.getString(R.string.listening_stopped_text))
                .setContentIntent(open)
                .setAutoCancel(true)
                .setCategory(NotificationCompat.CATEGORY_ERROR)
                .build()
            context.getSystemService(NotificationManager::class.java).notify(STOPPED_NOTIFICATION_ID, notification)
        }

        private const val PAUSE_POLL_MILLIS = 60_000L
        private const val QUIET_CHECK_MILLIS = 30_000L
        private const val QUIET_EDGE_REQUEST = 41
        const val ACTION_START = "dev.marionette.voice.START"
        const val ACTION_STOP = "dev.marionette.voice.STOP"
        const val ACTION_TALK = "dev.marionette.voice.TALK"
        const val ACTION_PAUSE = "dev.marionette.voice.PAUSE"
        const val ACTION_RESUME = "dev.marionette.voice.RESUME"
        const val ACTION_READ_ALOUD = "dev.marionette.voice.READ_ALOUD"
        const val EXTRA_TEXT = "text"
        const val EXTRA_HIT = "hit"
        const val EXTRA_FALSE = "false_wake"
        const val EXTRA_FOLLOW_UP = "follow_up"
        const val ACTION_CANCEL = "dev.marionette.voice.CANCEL"
        const val ACTION_QUIET_EDGE = "dev.marionette.voice.QUIET_EDGE"
        const val ACTION_SEND_NOW = "dev.marionette.voice.SEND_NOW"
        const val ACTION_SILENCE = "dev.marionette.voice.SILENCE"
        const val ACTION_HOLD_FOR_ATTACH = "dev.marionette.voice.HOLD_FOR_ATTACH"
        const val ACTION_ENROLL_START = "dev.marionette.voice.ENROLL_START"
        const val EXTRA_APPEND = "append"
        const val ACTION_ENROLL_FINISH = "dev.marionette.voice.ENROLL_FINISH"
        const val ACTION_ENROLL_CANCEL = "dev.marionette.voice.ENROLL_CANCEL"
        const val ACTION_RELOAD = "dev.marionette.voice.RELOAD"
        const val ACTION_ENROLL_CLEAR = "dev.marionette.voice.ENROLL_CLEAR"
        const val ACTION_MARK_FALSE = "dev.marionette.voice.MARK_FALSE"
        const val ACTION_WAKE_TEST_START = "dev.marionette.voice.WAKE_TEST_START"
        const val ACTION_WAKE_TEST_STOP = "dev.marionette.voice.WAKE_TEST_STOP"
        const val ACTION_STOP_TEST_START = "dev.marionette.voice.STOP_TEST_START"
        const val ACTION_STOP_TEST_STOP = "dev.marionette.voice.STOP_TEST_STOP"
        const val ACTION_STOP_PHRASE_DELETE = "dev.marionette.voice.STOP_PHRASE_DELETE"
        const val EXTRA_STOP_ID = "stop_id"
        const val EXTRA_STOP_LABEL = "stop_label"
        const val EXTRA_SPEECH = "speech"
        const val EXTRA_SOURCE = "source"

        private const val NOTIFICATION_ID = 7
        private const val MAX_ENROLL_SECONDS = 90
        private const val EARCON_MUTE_MILLIS = 700L
        private const val NO_SPEECH_MILLIS = 6_000L
        private const val PULSE_MILLIS = 1_600L
        private const val RESEND_QUOTE_CHARS = 80
        private const val HINT_PREFS = "voice_hints"
        private const val KEY_NO_REQUEST_HINTS = "no_request"
        private const val NO_REQUEST_HINTS = 3
        private const val EXTERNAL_PULSE_BOOST = 2.5f
        private const val LATE_HOLD_CHECK_MILLIS = 1_000L
        private const val HOLD_WORD_END_MILLIS = 200L
        private const val LATE_HOLD_MILLIS = 15_000L
        private const val SLOW_NETWORK_MILLIS = 5_000L
        private const val RESUME_GRACE_MILLIS = 700L
        private const val CUE_ECHO_MILLIS = 150L
        private const val VOICE_GONE_GRACE_MILLIS = 1_000L
        private const val GATE_SPEECH_PROBABILITY = 0.5f
        private const val HIGH_PASS_HZ = 120.0
        private const val STOPPED_NOTIFICATION_ID = 17
        private const val PROGRESS_NOTIFICATION_ID = 18
        private const val PROGRESS_POLL_MILLIS = 500L
        private const val VOICED_SAMPLES = AudioSpec.SAMPLE_RATE * 3 / 2
        private const val STOP_VOICED_SAMPLES = AudioSpec.SAMPLE_RATE * 2
        private const val PHRASE_CLIP_SAMPLES = AudioSpec.SAMPLE_RATE * 9 / 2
        private const val PHRASE_AFTER_MILLIS = 1_500L
        private const val MIN_VOICED_WINDOWS = 4
        private const val MIC_RETRY_MIN_MILLIS = 500L
        private const val MIC_RETRY_MAX_MILLIS = 30_000L
        private const val MIN_GRACE_MILLIS = 350L
        private const val EARLY_END_MILLIS = 250L
        private const val GRACE_POLL_MILLIS = 25L
        private const val RESEND_WINDOW_MILLIS = 5 * 60_000L
        private val RESEND_BACKOFF_MILLIS = longArrayOf(1_000L, 15_000L, 30_000L, 60_000L)
        private const val RESUME_SPEECH_MILLIS = 160L
        private const val CONFIRM_TIMEOUT_MILLIS = 5_000L
        private const val MAX_COMMAND_MILLIS = 120_000L
        private const val TURN_WAKE_LOCK_MILLIS = 5 * 60_000L
        private val IDLE_ONLY_ACTIONS = setOf(ACTION_STOP, ACTION_CANCEL, ACTION_SEND_NOW, ACTION_SILENCE, ACTION_HOLD_FOR_ATTACH)
        private const val HELD_TEXT_MILLIS = 5 * 60_000L
        private const val SILENCED_LISTEN_SECONDS = 8
        private const val SPEECH_PROBABILITY = 0.55f
        private const val FADING_MILLIS = 1_600f
        private const val SILENCE_PROBABILITY = 0.35f
        private const val SPECULATE_MILLIS = 320L
        private const val QUICK_ANSWER_SILENCE_MILLIS = 250L
        private const val STOP_GRACE_MILLIS = 600L
        private const val AGENT_VOICE_MARGIN = 0.04f
        private const val AGENT_VOICE_OVER_MIC = 0.015f
        private const val STOP_TRANSCRIPT_WAIT_MILLIS = 1_200L
        private const val PAUSE_GRACE_MILLIS = 1_000L
        private val OVERLAY_SOURCES = setOf(TriggerSource.CHAT, TriggerSource.WAKE_WORD, TriggerSource.HEADSET, TriggerSource.NOTIFICATION, TriggerSource.AGENT)
        private val SCREEN_ON_SOURCES = setOf(TriggerSource.WAKE_WORD, TriggerSource.AGENT)
        private const val UPDATE_RETRY_MILLIS = 2_000L
        private const val SHORT_REPLY_CHARS = 20
        private const val RECORD_BUFFER_SECONDS = 3

        @Volatile
        var running = false
            private set

        @Volatile
        private var wakeTests = 0

        @Volatile
        private var stopTests = 0
        private val injected = ConcurrentLinkedQueue<ShortArray>()

        @Volatile
        var tap: ((ShortArray, Int) -> Unit)? = null

        @Volatile
        var sttUrlOverride: String? = null

        fun inject(pcm: ShortArray) {
            if (!BuildConfig.DEBUG) return
            for (start in pcm.indices step AudioSpec.CHUNK_SAMPLES) {
                injected += ShortArray(AudioSpec.CHUNK_SAMPLES).also { pcm.copyInto(it, 0, start, minOf(start + AudioSpec.CHUNK_SAMPLES, pcm.size)) }
            }
        }

        fun intent(context: Context, action: String): Intent = Intent(context, VoiceService::class.java).setAction(action)

        fun readAloud(context: Context, text: String, followUp: Boolean) =
            start(context, intent(context, ACTION_READ_ALOUD).putExtra(EXTRA_TEXT, text).putExtra(EXTRA_FOLLOW_UP, followUp))

        fun enroll(context: Context, append: Boolean) = start(context, intent(context, ACTION_ENROLL_START).putExtra(EXTRA_APPEND, append))

        fun enrollSpeech(context: Context) = start(context, intent(context, ACTION_ENROLL_START).putExtra(EXTRA_SPEECH, true))

        fun enrollStopPhrase(context: Context, id: String, label: String, append: Boolean) = start(
            context,
            intent(context, ACTION_ENROLL_START).putExtra(EXTRA_APPEND, append).putExtra(EXTRA_STOP_ID, id).putExtra(EXTRA_STOP_LABEL, label),
        )

        fun markWake(context: Context, hit: String? = null, falseWake: Boolean = true) =
            start(context, intent(context, ACTION_MARK_FALSE).putExtra(EXTRA_HIT, hit).putExtra(EXTRA_FALSE, falseWake))

        fun deleteStopPhrase(context: Context, id: String) = start(context, intent(context, ACTION_STOP_PHRASE_DELETE).putExtra(EXTRA_STOP_ID, id))

        fun send(context: Context, action: String, source: TriggerSource? = null) {
            val intent = intent(context, action)
            source?.let { intent.putExtra(EXTRA_SOURCE, it.ordinal) }
            start(context, intent)
        }

        private fun start(context: Context, intent: Intent) {
            if (!running && intent.action in IDLE_ONLY_ACTIONS) return
            if (!running && ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                Logger.w("Voice service not started for ${intent.action}: no microphone permission")
                if (MarionetteApp.graph.settings.current.onboarded) notifyStopped(context)
                return
            }
            runCatching { if (running) context.startService(intent) else ContextCompat.startForegroundService(context, intent) }
                .onFailure {
                    Logger.w("Cannot start voice service for ${intent.action}", it)
                    if (intent.action != ACTION_STOP) notifyStopped(context)
                }
        }
    }
}
