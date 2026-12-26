package dev.marionette.media

import dev.marionette.audio.CallModes
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.session.MediaController
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import dev.marionette.MarionetteApp
import dev.marionette.core.Logger
import dev.marionette.voice.CueChannel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class PlaybackHold(private val context: Context) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build(),
        )
        .build()

    @Volatile private var paused: MediaController? = null
    @Volatile private var focusHeld = false
    @Volatile private var keepPaused = false
    @Volatile private var privateOutput = false
    @Volatile private var actedAt = 0L
    @Volatile private var turn = false
    private val acting = AtomicInteger()
    private val owners = AtomicLong()
    @Volatile private var owner = 0L
    private var guard: Guard? = null

    fun reserve(): Long = owners.incrementAndGet().also { owner = it }

    suspend fun hold() {
        turn = true
        if (paused != null || focusHeld) return
        endGuard()
        keepPaused = false
        privateOutput = hasPrivateOutput()
        val playing = playingController()
        if (playing != null) {
            playing.transportControls.pause()
            paused = playing
            guard(playing, "turn")
            val landed = withTimeoutOrNull(PAUSE_LAND_MILLIS) {
                while (playing.playbackState?.state == PlaybackState.STATE_PLAYING) delay(POLL_MILLIS)
            } != null
            Logger.i("Media hold: paused ${playing.packageName}" + if (landed) "" else ", still playing after $PAUSE_LAND_MILLIS ms")
        } else if (audio.isMusicActive) {
            val result = audio.requestAudioFocus(focus)
            focusHeld = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            Logger.i("Media hold: no playing session, focus request $result")
        }
    }

    fun heldPackage(): String? = paused?.packageName

    fun isHeld(packageName: String?): Boolean = focusHeld || (packageName != null && paused?.packageName == packageName)

    fun stayPaused(controller: MediaController? = null) {
        val target = controller ?: paused
        paused = null
        keepPaused = true
        target?.let { guard(it, "user") }
        if (!turn) closeGuard()
    }

    fun handOver() {
        paused = null
        keepPaused = false
        endGuard()
    }

    suspend fun <T> act(block: suspend () -> T): T {
        acting.incrementAndGet()
        try {
            return block()
        } finally {
            actedAt = SystemClock.elapsedRealtime()
            acting.decrementAndGet()
        }
    }

    suspend fun release(token: Long) {
        if (token != owner) return
        turn = false
        if (privateOutput && !hasPrivateOutput()) paused = null
        val resume = paused
        paused = null
        if (resume != null) {
            endGuard()
            if (audio.mode in CallModes.ANY) MarionetteApp.graph.scope.launch { resumeAfterCall(resume) } else resume.transportControls.play()
        } else {
            closeGuard()
        }
        if (focusHeld) {
            audio.abandonAudioFocusRequest(focus)
            focusHeld = false
            if (keepPaused) {
                delay(FOCUS_SETTLE_MILLIS)
                sendKey(KeyEvent.KEYCODE_MEDIA_PAUSE)
            }
        }
        keepPaused = false
    }

    private suspend fun resumeAfterCall(controller: MediaController) {
        withTimeoutOrNull(CALL_WAIT_MILLIS) { while (audio.mode in CallModes.ANY) delay(CallModes.POLL_MILLIS) } ?: return
        delay(FOCUS_SETTLE_MILLIS)
        if (controller.playbackState?.state == PlaybackState.STATE_PAUSED && playingController() == null) controller.transportControls.play()
    }

    private fun guard(controller: MediaController, reason: String) {
        synchronized(this) {
            guard?.let { it.controller.unregisterCallback(it) }
            guard = Guard(controller, reason).also { controller.registerCallback(it, handler) }
        }
    }

    private fun closeGuard() {
        synchronized(this) { guard?.let { current -> current.until = SystemClock.elapsedRealtime() + AFTER_TURN_MILLIS } }
        handler.postDelayed(::expireGuard, AFTER_TURN_MILLIS + POLL_MILLIS)
    }

    private fun endGuard() {
        synchronized(this) {
            guard?.let { it.controller.unregisterCallback(it) }
            guard = null
        }
    }

    private fun expireGuard() {
        synchronized(this) {
            val current = guard ?: return
            if (SystemClock.elapsedRealtime() < current.until) return
            current.controller.unregisterCallback(current)
            guard = null
        }
    }

    private inner class Guard(val controller: MediaController, val reason: String) : MediaController.Callback() {
        @Volatile var until = Long.MAX_VALUE
        private var repauses = 0

        override fun onPlaybackStateChanged(state: PlaybackState?) {
            if (state?.state != PlaybackState.STATE_PLAYING) return
            val now = SystemClock.elapsedRealtime()
            if (now > until) return expireGuard()
            if (acting.get() > 0 || now - actedAt < ACT_SETTLE_MILLIS) return
            if (repauses++ >= MAX_REPAUSES) return
            Logger.i("Media hold: ${controller.packageName} resumed without a request ($reason), paused again")
            controller.transportControls.pause()
        }
    }

    private fun playingController(): MediaController? =
        MediaSessions.active(context).firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }

    private fun hasPrivateOutput(): Boolean =
        audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.type in PRIVATE_OUTPUTS }

    private fun sendKey(code: Int) {
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }

    companion object {
        private const val FOCUS_SETTLE_MILLIS = 400L
        private const val PAUSE_LAND_MILLIS = 150L
        private const val POLL_MILLIS = 10L
        private const val ACT_SETTLE_MILLIS = 1_500L
        private const val AFTER_TURN_MILLIS = CueChannel.LINGER_MILLIS + 3_000L
        private const val MAX_REPAUSES = 5
        private const val CALL_WAIT_MILLIS = 2 * 3_600_000L
        private val PRIVATE_OUTPUTS = setOf(
            AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_HEARING_AID,
        )
    }
}
