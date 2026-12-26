package dev.marionette.tools

import dev.marionette.R
import android.content.res.Resources
import android.app.NotificationManager
import android.bluetooth.BluetoothManager
import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.provider.Settings
import dev.marionette.MarionetteApp
import dev.marionette.core.SelfEvents
import dev.marionette.core.int
import dev.marionette.core.string
import dev.marionette.settings.AppSettings
import dev.marionette.settings.ConversationIdle
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlin.math.roundToInt

object Torch {
    @Volatile
    var on = false
        private set

    fun set(context: Context, enabled: Boolean): Boolean {
        val camera = context.getSystemService(CameraManager::class.java)
        val id = camera.cameraIdList.firstOrNull { camera.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
            ?: return false
        camera.setTorchMode(id, enabled)
        on = enabled
        return true
    }
}

class DeviceSettingTool : Tool {
    override val name = "device_setting"
    override val category = ToolCategory.DEVICE
    override val description =
        "Read or change phone settings: volume (per stream), ringer mode, do not disturb, flashlight, screen brightness, " +
            "or status for all of them plus Wi-Fi and Bluetooth state. Wi-Fi, mobile data and Bluetooth cannot be switched by apps: use open_settings."
    override val parameters = schema {
        string("setting", "Which setting.", required = true, enum = listOf("status", "volume", "ringer_mode", "do_not_disturb", "flashlight", "brightness"))
        string(
            "value",
            "New value. volume: 0-100, +N or -N percent points, up, down, mute, unmute. ringer_mode: normal, vibrate, silent. do_not_disturb: on or priority (calls and messages from favourites, alarms and timers still ring), alarms (only alarms and timers), silence (nothing rings, not even alarms or timers), off. " +
                "flashlight: on, off. brightness: 0-100 or auto.",
        )
        string("stream", "Volume stream. Default media.", enum = STREAMS.keys.toList())
    }

    override fun summary(args: JsonObject) = listOfNotNull(args.string("setting")?.replace('_', ' '), args.string("value")).joinToString(" ")

    override fun endsTurn(args: JsonObject, result: JsonObject) = args.string("setting") != "status" && result.isDone()

    override fun spoken(args: JsonObject, result: JsonObject, res: Resources): String? {
        when (args.string("setting")) {
            "ringer_mode" -> return result.string("ringer_mode")?.let { res.getString(R.string.spoken_ringer, it) }
            "flashlight" -> return result.string("flashlight")?.let { res.getString(if (it == "on") R.string.spoken_flashlight_on else R.string.spoken_flashlight_off) }
            "volume" -> return result.int("volume")?.let { res.getString(R.string.spoken_volume, result.string("stream") ?: "media", it) }
            "do_not_disturb" -> Unit
            else -> return null
        }
        return when (result.string("do_not_disturb")) {
            "off" -> res.getString(R.string.spoken_dnd_off)
            "alarms" -> res.getString(R.string.spoken_dnd_alarms)
            "priority" -> res.getString(R.string.spoken_dnd_priority)
            "silence" -> res.getString(R.string.spoken_dnd_silence)
            else -> null
        }
    }

    override suspend fun execute(args: JsonObject, ctx: ToolContext): JsonObject {
        val c = ctx.context
        val value = args.string("value")?.trim()?.lowercase()
        return when (args.string("setting")) {
            "status" -> status(c)
            "volume" -> volume(c, args.string("stream") ?: "media", value)
            "ringer_mode" -> ringer(c, value)
            "do_not_disturb" -> dnd(c, value)
            "flashlight" -> when (value) {
                "on", "off" -> if (Torch.set(c, value == "on")) ToolResults.ok("flashlight" to value) else ToolResults.error("no_flash", "This phone has no flashlight.")
                else -> ToolResults.error("bad_arguments", "value must be on or off.")
            }
            "brightness" -> brightness(c, value)
            else -> ToolResults.error("bad_arguments", "Unknown setting.")
        }
    }

    private fun audio(c: Context) = c.getSystemService(AudioManager::class.java)

    private fun volumePercent(a: AudioManager, stream: Int): Int {
        val max = a.getStreamMaxVolume(stream).coerceAtLeast(1)
        return (a.getStreamVolume(stream) * 100f / max).roundToInt()
    }

    private fun status(c: Context): JsonObject {
        val a = audio(c)
        val nm = c.getSystemService(NotificationManager::class.java)
        val battery = c.getSystemService(BatteryManager::class.java)
        return ToolResults.ok(
            "volume" to STREAMS.mapValues { volumePercent(a, it.value) },
            "ringer_mode" to RINGER_NAMES[a.ringerMode],
            "do_not_disturb" to DND_NAMES[nm.currentInterruptionFilter],
            "flashlight" to if (Torch.on) "on" else "off",
            "brightness" to runCatching {
                if (Settings.System.getInt(c.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE) == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC) {
                    "auto"
                } else {
                    (Settings.System.getInt(c.contentResolver, Settings.System.SCREEN_BRIGHTNESS) * 100 / 255).toString()
                }
            }.getOrNull(),
            "wifi_enabled" to runCatching { c.getSystemService(WifiManager::class.java).isWifiEnabled }.getOrNull(),
            "bluetooth_enabled" to runCatching { c.getSystemService(BluetoothManager::class.java).adapter?.isEnabled }.getOrNull(),
            "battery_percent" to battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY),
            "charging" to battery.isCharging,
        )
    }

    private fun volume(c: Context, streamName: String, value: String?): JsonObject {
        val stream = STREAMS[streamName] ?: return ToolResults.error("bad_arguments", "Unknown stream.")
        val a = audio(c)
        val previous = volumePercent(a, stream)
        SelfEvents.volume(stream)
        try {
            val relative = value?.takeIf { RELATIVE.matches(it) }?.trimEnd('%')?.toInt()
            if (relative != null) {
                val target = (previous + relative).coerceIn(0, 100)
                a.setStreamVolume(stream, (target / 100f * a.getStreamMaxVolume(stream)).roundToInt(), 0)
            } else when (value) {
                "up" -> a.adjustStreamVolume(stream, AudioManager.ADJUST_RAISE, 0)
                "down" -> a.adjustStreamVolume(stream, AudioManager.ADJUST_LOWER, 0)
                "mute" -> a.adjustStreamVolume(stream, AudioManager.ADJUST_MUTE, 0)
                "unmute" -> a.adjustStreamVolume(stream, AudioManager.ADJUST_UNMUTE, 0)
                else -> {
                    val percent = value?.trimEnd('%')?.toIntOrNull()?.coerceIn(0, 100)
                        ?: return ToolResults.error("bad_arguments", "value must be 0-100, up, down, mute or unmute.")
                    a.setStreamVolume(stream, (percent / 100f * a.getStreamMaxVolume(stream)).roundToInt(), 0)
                }
            }
        } catch (e: SecurityException) {
            return ToolResults.error("not_allowed", "Changing this volume needs do not disturb access. Ask the user to grant it in Marionette settings.")
        }
        return ToolResults.ok("stream" to streamName, "volume" to volumePercent(a, stream), "previous" to previous, "note" to "Volume moves in steps of ${100 / a.getStreamMaxVolume(stream).coerceAtLeast(1)}%, so it may differ slightly from the request.")
    }

    private fun ringer(c: Context, value: String?): JsonObject {
        val mode = RINGER_NAMES.entries.firstOrNull { it.value == value }?.key ?: return ToolResults.error("bad_arguments", "value must be normal, vibrate or silent.")
        return try {
            val previous = RINGER_NAMES[audio(c).ringerMode]
            audio(c).ringerMode = mode
            ToolResults.ok("ringer_mode" to value, "previous" to previous)
        } catch (e: SecurityException) {
            ToolResults.error("not_allowed", "Silent mode needs do not disturb access. Set ringer_mode vibrate now, and tell the user to grant that access in Marionette settings.")
        }
    }

    private suspend fun dnd(c: Context, value: String?): JsonObject {
        val nm = c.getSystemService(NotificationManager::class.java)
        if (!nm.isNotificationPolicyAccessGranted) {
            return ToolResults.error("missing_permission", "Do not disturb access is off. Ask the user to grant it in Marionette settings.")
        }
        val filter = when (value) {
            "on", "priority" -> NotificationManager.INTERRUPTION_FILTER_PRIORITY
            "alarms" -> NotificationManager.INTERRUPTION_FILTER_ALARMS
            "silence", "none" -> NotificationManager.INTERRUPTION_FILTER_NONE
            "off" -> NotificationManager.INTERRUPTION_FILTER_ALL
            else -> return ToolResults.error("bad_arguments", "value must be on, off, priority, alarms or silence.")
        }
        val previous = DND_NAMES[nm.currentInterruptionFilter]
        nm.setInterruptionFilter(filter)
        if (filter == NotificationManager.INTERRUPTION_FILTER_ALL && withTimeoutOrNull(DND_SETTLE_MILLIS) { while (nm.currentInterruptionFilter != filter) delay(50) } == null) {
            return ToolResults.error("user_dnd", "Do not disturb is still on: the user or a schedule turned it on. Tell the user to turn it off in quick settings or Settings > Modes.")
        }
        return ToolResults.ok("do_not_disturb" to DND_NAMES[filter], "previous" to previous)
    }

    private fun brightness(c: Context, value: String?): JsonObject {
        if (!Settings.System.canWrite(c)) {
            return ToolResults.error("missing_permission", "Changing brightness needs the modify system settings permission. Ask the user to grant it in Marionette settings.")
        }
        val r = c.contentResolver
        val previous = if (Settings.System.getInt(r, Settings.System.SCREEN_BRIGHTNESS_MODE, 0) == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC) "auto"
            else (Settings.System.getInt(r, Settings.System.SCREEN_BRIGHTNESS, 128) * 100 / 255).toString()
        if (value == "auto") {
            Settings.System.putInt(r, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC)
            return ToolResults.ok("brightness" to "auto", "previous" to previous)
        }
        val percent = value?.trimEnd('%')?.toIntOrNull()?.coerceIn(0, 100) ?: return ToolResults.error("bad_arguments", "value must be 0-100 or auto.")
        Settings.System.putInt(r, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
        Settings.System.putInt(r, Settings.System.SCREEN_BRIGHTNESS, (percent * 255 / 100).coerceAtLeast(1))
        return ToolResults.ok("brightness" to percent, "previous" to previous)
    }

    companion object {
        private val RELATIVE = Regex("[+-]\\d{1,3}%?")
        private const val DND_SETTLE_MILLIS = 1_000L
        val STREAMS = linkedMapOf(
            "media" to AudioManager.STREAM_MUSIC,
            "ring" to AudioManager.STREAM_RING,
            "notification" to AudioManager.STREAM_NOTIFICATION,
            "alarm" to AudioManager.STREAM_ALARM,
            "call" to AudioManager.STREAM_VOICE_CALL,
        )
        private val RINGER_NAMES = mapOf(
            AudioManager.RINGER_MODE_NORMAL to "normal",
            AudioManager.RINGER_MODE_VIBRATE to "vibrate",
            AudioManager.RINGER_MODE_SILENT to "silent",
        )
        private val DND_NAMES = mapOf(
            NotificationManager.INTERRUPTION_FILTER_ALL to "off",
            NotificationManager.INTERRUPTION_FILTER_PRIORITY to "priority",
            NotificationManager.INTERRUPTION_FILTER_ALARMS to "alarms",
            NotificationManager.INTERRUPTION_FILTER_NONE to "silence",
            NotificationManager.INTERRUPTION_FILTER_UNKNOWN to "unknown",
        )
    }
}

class AssistantSettingTool : Tool {
    override val name = "assistant_setting"
    override val category = ToolCategory.DEVICE
    override val description =
        "Read or change how this assistant behaves: speech_rate (how fast it talks), spoken_replies (off: voice replies show on screen only), " +
            "follow_up (seconds it keeps listening after a reply, 0 to stop), earcons (listening sounds), listening (pause or resume the wake word), " +
            "quiet_hours (no wake word at night), conversation_minutes (idle minutes before a voice request starts a new chat). status reads them all."
    override val parameters = schema {
        string("setting", "Which setting.", required = true, enum = listOf("status", "speech_rate", "spoken_replies", "follow_up", "earcons", "listening", "quiet_hours", "conversation_minutes"))
        string("value", "speech_rate: 0.5 to 2.0, slower, faster or normal. spoken_replies, earcons: on or off. quiet_hours: on, off, or a range HH:mm-HH:mm. listening: pause or resume. follow_up: 0 to 15. conversation_minutes: 5 to 240.")
    }

    override fun summary(args: JsonObject) = listOfNotNull(args.string("setting")?.replace('_', ' '), args.string("value")).joinToString(" ")

    override fun endsTurn(args: JsonObject, result: JsonObject) = args.string("setting") != "status" && result.isDone()

    override suspend fun execute(args: JsonObject, ctx: ToolContext): JsonObject {
        val store = MarionetteApp.graph.settings
        val value = args.string("value")?.trim()?.lowercase()
        val on = when (value) {
            "on", "true", "yes" -> true
            "off", "false", "no" -> false
            else -> null
        }
        val setting = args.string("setting") ?: return ToolResults.error("bad_arguments", "setting is required.")
        if (setting == "status") return status(store.current)
        val update: (AppSettings) -> AppSettings = when (setting) {
            "speech_rate" -> {
                val now = store.current.speechRate
                val rate = when (value) {
                    "slower" -> now - RATE_STEP
                    "faster" -> now + RATE_STEP
                    "normal" -> AppSettings().speechRate
                    else -> value?.toFloatOrNull() ?: return ToolResults.error("bad_arguments", "speech_rate needs 0.5 to 2.0, slower, faster or normal.")
                }.coerceIn(MIN_RATE, MAX_RATE)
                val change: (AppSettings) -> AppSettings = { s -> s.copy(speechRate = rate) }
                change
            }
            "spoken_replies" -> on?.let { v -> { s: AppSettings -> s.copy(spokenReplies = v) } } ?: return ToolResults.error("bad_arguments", "spoken_replies needs on or off.")
            "earcons" -> on?.let { v -> { s: AppSettings -> s.copy(earcons = v) } } ?: return ToolResults.error("bad_arguments", "earcons needs on or off.")
            "quiet_hours" -> quietRange(value)?.let { (start, end) -> { s: AppSettings -> s.copy(quietHours = true, quietStart = start, quietEnd = end) } }
                ?: on?.let { v -> { s: AppSettings -> s.copy(quietHours = v) } }
                ?: return ToolResults.error("bad_arguments", "quiet_hours needs on, off, or a range like 22:00-06:00.")
            "listening" -> when (value) {
                "pause", "off" -> { s: AppSettings -> s.copy(listeningPaused = true) }
                "resume", "on" -> { s: AppSettings -> s.copy(listeningPaused = false) }
                else -> return ToolResults.error("bad_arguments", "listening needs pause or resume.")
            }
            "follow_up" -> value?.toIntOrNull()?.coerceIn(0, MAX_FOLLOW_UP)?.let { v -> { s: AppSettings -> s.copy(followUpSeconds = v) } }
                ?: return ToolResults.error("bad_arguments", "follow_up needs 0 to 15 seconds.")
            "conversation_minutes" -> value?.toIntOrNull()?.let { ConversationIdle.STOPS[ConversationIdle.stopOf(it)] }?.let { v -> { s: AppSettings -> s.copy(conversationMinutes = v) } }
                ?: return ToolResults.error("bad_arguments", "conversation_minutes needs a number of minutes.")
            else -> return ToolResults.error("bad_arguments", "Unknown setting $setting.")
        }
        store.update(update)
        return status(update(store.current), changed = setting)
    }

    private fun quietRange(value: String?): Pair<Int, Int>? {
        val parts = value?.split('-', '–')?.map { it.trim() }?.takeIf { it.size == 2 } ?: return null
        val minutes = parts.map { part ->
            val (h, m) = part.split(':').let { it.getOrNull(0)?.toIntOrNull() to (it.getOrNull(1)?.toIntOrNull() ?: 0) }
            h?.takeIf { it in 0..23 && m in 0..59 }?.let { it * 60 + m } ?: return null
        }
        return minutes[0] to minutes[1]
    }

    private fun clock(minutes: Int) = "%02d:%02d".format(java.util.Locale.ROOT, minutes / 60, minutes % 60)

    private fun status(s: AppSettings, changed: String? = null): JsonObject = ToolResults.ok(
        "changed" to changed,
        "speech_rate" to "%.1f".format(java.util.Locale.ROOT, s.speechRate),
        "spoken_replies" to s.spokenReplies,
        "follow_up_seconds" to s.followUpSeconds,
        "earcons" to s.earcons,
        "listening" to if (s.listeningPaused) "paused" else "on",
        "quiet_hours" to if (s.quietHours) "${clock(s.quietStart)}-${clock(s.quietEnd)}" else "off",
        "conversation_minutes" to s.conversationMinutes,
    )

    companion object {
        private const val RATE_STEP = 0.15f
        private const val MIN_RATE = 0.5f
        private const val MAX_RATE = 2.0f
        private const val MAX_FOLLOW_UP = 15
    }
}
