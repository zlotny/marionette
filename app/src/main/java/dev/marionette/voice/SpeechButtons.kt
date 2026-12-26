package dev.marionette.voice

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.PowerManager
import android.view.KeyEvent
import androidx.core.content.ContextCompat
import dev.marionette.core.Logger
import dev.marionette.core.SelfEvents
import dev.marionette.screen.MarionetteAccessibilityService
import dev.marionette.settings.SilenceButton

class SpeechButtons(private val context: Context, private val onPress: (SilenceButton) -> Unit) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private var buttons: Set<SilenceButton> = emptySet()
    private var phoneOutput = true
    private var registered = false
    private val power = context.getSystemService(PowerManager::class.java)
    private var screenHold: PowerManager.WakeLock? = null

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, intent: Intent) {
            if (buttons.isEmpty()) return
            when (intent.action) {
                Intent.ACTION_SCREEN_ON -> when {
                    SilenceButton.POWER !in buttons -> Unit
                    SelfEvents.ownScreenOn() -> holdScreen()
                    else -> press(SilenceButton.POWER)
                }
                Intent.ACTION_SCREEN_OFF -> if (SilenceButton.POWER in buttons && !SelfEvents.ownScreenOff()) press(SilenceButton.POWER)
                VOLUME_CHANGED -> volumeChanged(intent)
            }
        }
    }

    fun arm(enabled: Set<SilenceButton>, phone: Boolean) {
        if (enabled.isEmpty()) return
        buttons = enabled
        phoneOutput = phone && !wirelessConnected()
        if (SilenceButton.POWER in enabled) holdScreen()
        if (!registered) {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(VOLUME_CHANGED)
            }
            ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            registered = true
        }
        if (SilenceButton.VOLUME_UP in enabled || SilenceButton.VOLUME_DOWN in enabled) {
            MarionetteAccessibilityService.keyFilter = ::onKey
        }
    }

    @Suppress("DEPRECATION")
    private fun holdScreen() {
        if (screenHold?.isHeld == true || !power.isInteractive) return
        screenHold = power.newWakeLock(PowerManager.SCREEN_DIM_WAKE_LOCK or PowerManager.ON_AFTER_RELEASE, "marionette:speech-screen").apply {
            setReferenceCounted(false)
            acquire(SCREEN_HOLD_MAX_MILLIS)
        }
    }

    private fun releaseScreen() {
        screenHold?.takeIf { it.isHeld }?.release()
        screenHold = null
    }

    private fun wirelessConnected(): Boolean = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.type in WIRELESS }

    fun disarm() {
        buttons = emptySet()
        releaseScreen()
        MarionetteAccessibilityService.keyFilter = null
        if (registered) {
            runCatching { context.unregisterReceiver(receiver) }
            registered = false
        }
    }

    private fun onKey(event: KeyEvent): Boolean {
        val button = when (event.keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> SilenceButton.VOLUME_UP
            KeyEvent.KEYCODE_VOLUME_DOWN -> SilenceButton.VOLUME_DOWN
            else -> return false
        }
        if (button !in buttons || event.device?.isExternal == true) return false
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) press(button)
        return true
    }

    private fun volumeChanged(intent: Intent) {
        if (!phoneOutput) return
        if (power.isInteractive && MarionetteAccessibilityService.filtersKeys) return
        val stream = intent.getIntExtra(EXTRA_STREAM, -1)
        if (SelfEvents.ownVolume(stream)) return
        val value = intent.getIntExtra(EXTRA_VALUE, -1)
        val previous = intent.getIntExtra(EXTRA_PREVIOUS, -1)
        if (stream < 0 || value < 0 || previous < 0 || value == previous) return
        val button = if (value > previous) SilenceButton.VOLUME_UP else SilenceButton.VOLUME_DOWN
        if (button !in buttons) return
        runCatching { audio.setStreamVolume(stream, previous, 0) }
        Logger.i("Volume change on stream $stream from $previous to $value")
        press(button)
    }

    private fun press(button: SilenceButton) {
        if (buttons.isEmpty()) return
        Logger.i("Speech silenced by $button")
        Logger.ux("silence", button)
        disarm()
        onPress(button)
    }

    private companion object {
        const val SCREEN_HOLD_MAX_MILLIS = 10 * 60_000L
        const val VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION"
        const val EXTRA_STREAM = "android.media.EXTRA_VOLUME_STREAM_TYPE"
        const val EXTRA_VALUE = "android.media.EXTRA_VOLUME_STREAM_VALUE"
        const val EXTRA_PREVIOUS = "android.media.EXTRA_PREV_VOLUME_STREAM_VALUE"
        val WIRELESS = setOf(
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_BLE_SPEAKER,
            AudioDeviceInfo.TYPE_HEARING_AID,
        )
    }
}
