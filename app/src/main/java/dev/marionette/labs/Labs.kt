package dev.marionette.labs

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import dev.marionette.BuildConfig
import dev.marionette.core.Logger
import dev.marionette.settings.AppSettings
import dev.marionette.voice.VoiceBus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object Labs {
    private const val SNAPSHOT_MILLIS = 30_000L
    private const val LOG_FILE_BYTES = 4L * 1024 * 1024
    private const val LOG_FILES = 40

    private lateinit var app: Context
    private val io = java.util.concurrent.Executors.newSingleThreadExecutor()
    private var snapshots: Job? = null
    private val _bytes = MutableStateFlow(0L)
    val bytes: StateFlow<Long> = _bytes.asStateFlow()

    @Volatile var logs = false
        private set
    @Volatile var generation = 0
        private set

    val root: File get() = File(app.getExternalFilesDir(null) ?: app.filesDir, "labs")

    fun dir(name: String): File = File(root, name).apply { mkdirs() }

    fun start(context: Context, scope: CoroutineScope, settings: StateFlow<AppSettings>) {
        app = context.applicationContext
        scope.launch(Dispatchers.IO) { refreshSize() }
        scope.launch(Dispatchers.IO) {
            settings.map { it.labsLogs }.distinctUntilChanged().collect { on ->
                logs = on
                Logger.verbose = on
                if (on) {
                    startLog()
                    writeDevice(settings.value)
                    snapshots = scope.launch(Dispatchers.IO) {
                        while (isActive) {
                            snapshot("periodic")
                            delay(SNAPSHOT_MILLIS)
                        }
                    }
                } else {
                    snapshots?.cancel()
                    snapshots = null
                    stopLog()
                }
            }
        }
    }

    fun mark(note: String? = null) {
        runCatching {
            val line = JSONObject().put("at", stamp()).put("epochMillis", System.currentTimeMillis()).put("note", note)
            File(root.apply { mkdirs() }, "markers.jsonl").appendText(line.toString() + "\n")
            Logger.i("LABS MARK ${note.orEmpty()}")
            snapshot("mark")
        }.onFailure { Logger.w("Labs mark failed", it) }
        refreshSize()
    }

    fun markers(): Int = runCatching { File(root, "markers.jsonl").readLines().count { it.isNotBlank() } }.getOrDefault(0)

    fun clear() {
        generation++
        io.execute {
            logFile = null
            root.deleteRecursively()
            refreshSize()
        }
        refreshSize()
    }

    fun refreshSize() {
        _bytes.value = runCatching { root.walkTopDown().filter { it.isFile }.sumOf { it.length() } }.getOrDefault(0L)
    }

    fun trace(turnId: Long, text: String) {
        if (!logs) return
        runCatching { File(dir("traces"), "turn-$turnId.json").writeText(text) }
    }

    private fun startLog() {
        Logger.sink = { level, message, error ->
            val time = System.currentTimeMillis()
            val thread = Thread.currentThread().name
            io.execute { appendLog(time, level, thread, message, error) }
        }
    }

    private fun stopLog() {
        Logger.sink = null
    }

    private var logFile: File? = null

    private fun appendLog(time: Long, level: Char, thread: String, message: String, error: Throwable?) {
        runCatching {
            val file = logFile?.takeIf { it.exists() && it.length() < LOG_FILE_BYTES } ?: File(dir("log"), "log-${fileStamp()}.txt").also { fresh ->
                logFile = fresh
                dir("log").listFiles()?.sortedByDescending { it.name }?.drop(LOG_FILES)?.forEach { it.delete() }
            }
            val text = buildString {
                append(SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(Date(time))).append(' ').append(level).append(' ').append(thread).append(": ").append(message).append('\n')
                error?.let { append(android.util.Log.getStackTraceString(it)).append('\n') }
            }
            file.appendText(text)
        }
    }

    private fun writeDevice(settings: AppSettings) {
        runCatching {
            val info = JSONObject()
                .put("at", stamp())
                .put("app", "${BuildConfig.APPLICATION_ID} ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
                .put("device", "${Build.MANUFACTURER} ${Build.MODEL}")
                .put("android", "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) ${Build.DISPLAY}")
                .put("sttEngine", settings.sttEngine.name)
                .put("sttModel", settings.sttModel)
                .put("ttsEngine", settings.ttsEngine.name)
                .put("ttsModel", settings.ttsModel)
                .put("language", settings.language)
                .put("extraLanguages", JSONArray(settings.extraLanguages))
                .put("wakeThreshold", settings.wakeThreshold.toDouble())
                .put("silenceMillis", settings.silenceMillis)
                .put("levelVoice", settings.levelVoice)
                .put("followUpSeconds", settings.followUpSeconds)
                .put("earcons", settings.earcons)
                .put("speakerEnd", settings.speakerEnd)
                .put("sttCleanup", settings.sttCleanup)
                .put("labsAudio", settings.labsAudio)
                .put("labsCommands", settings.labsCommands)
            File(dir("state"), "device-${fileStamp()}.json").writeText(info.toString(2))
        }.onFailure { Logger.w("Labs device info failed", it) }
    }

    fun event(reason: String) {
        if (!logs) return
        Logger.i("LABS EVENT $reason")
        io.execute { snapshot(reason) }
    }

    @SuppressLint("MissingPermission")
    fun snapshot(reason: String) {
        if (!logs && reason != "mark") return
        runCatching {
            val audio = app.getSystemService(AudioManager::class.java)
            val power = app.getSystemService(PowerManager::class.java)
            val battery = app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val connectivity = app.getSystemService(ConnectivityManager::class.java)
            val caps = connectivity.activeNetwork?.let { connectivity.getNetworkCapabilities(it) }
            fun devices(flag: Int) = JSONArray(audio.getDevices(flag).map { "${it.type}:${it.productName}:${it.address}" })
            val status = VoiceBus.status.value
            val line = JSONObject()
                .put("at", stamp())
                .put("reason", reason)
                .put("phase", status.phase.name)
                .put("speaking", status.speaking)
                .put("screenOn", power.isInteractive)
                .put("powerSave", power.isPowerSaveMode)
                .put("thermal", power.currentThermalStatus)
                .put("battery", battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1))
                .put("plugged", battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1))
                .put("audioMode", audio.mode)
                .put("musicActive", audio.isMusicActive)
                .put("communicationDevice", if (Build.VERSION.SDK_INT >= 31) audio.communicationDevice?.let { "${it.type}:${it.productName}" } else null)
                .put("inputs", devices(AudioManager.GET_DEVICES_INPUTS))
                .put("outputs", devices(AudioManager.GET_DEVICES_OUTPUTS))
                .put("recordings", JSONArray(audio.activeRecordingConfigurations.map { "source ${it.clientAudioSource} silenced ${it.isClientSilenced} device ${it.audioDevice?.productName}" }))
                .put("volumes", JSONObject().apply {
                    listOf("music" to AudioManager.STREAM_MUSIC, "call" to AudioManager.STREAM_VOICE_CALL, "ring" to AudioManager.STREAM_RING, "notification" to AudioManager.STREAM_NOTIFICATION, "alarm" to AudioManager.STREAM_ALARM)
                        .forEach { (name, stream) -> put(name, "${audio.getStreamVolume(stream)}/${audio.getStreamMaxVolume(stream)}") }
                })
                .put("network", caps?.let {
                    listOfNotNull(
                        "wifi".takeIf { _ -> it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) },
                        "cellular".takeIf { _ -> it.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) },
                        "validated".takeIf { _ -> it.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) },
                        "down ${it.linkDownstreamBandwidthKbps} kbps, up ${it.linkUpstreamBandwidthKbps} kbps",
                    ).joinToString(", ")
                } ?: "none")
                .put("freeMemoryMb", Runtime.getRuntime().let { (it.maxMemory() - it.totalMemory() + it.freeMemory()) / 1_048_576 })
            File(dir("state"), "state.jsonl").appendText(line.toString() + "\n")
        }.onFailure { Logger.w("Labs snapshot failed", it) }
    }

    private fun stamp(): String = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())

    private fun fileStamp(): String = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
}
