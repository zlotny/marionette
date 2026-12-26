package dev.marionette.agent

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.content.ContextCompat
import dev.marionette.MarionetteApp
import dev.marionette.core.Logger
import dev.marionette.labs.Labs
import dev.marionette.voice.VoiceBus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class LinkRest(
    private val context: Context,
    private val scope: CoroutineScope,
    private val lastChat: () -> Long,
) {
    private val power = context.getSystemService(PowerManager::class.java)
    private val alarms = context.getSystemService(AlarmManager::class.java)
    private val alarm by lazy {
        PendingIntent.getBroadcast(context, 0, Intent(context, LinkRestReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }
    private val _resting = MutableStateFlow(false)
    val resting: StateFlow<Boolean> = _resting.asStateFlow()

    fun start() {
        ContextCompat.registerReceiver(context, object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = evaluate()
        }, IntentFilter(Intent.ACTION_SCREEN_ON).apply { addAction(Intent.ACTION_SCREEN_OFF) }, ContextCompat.RECEIVER_NOT_EXPORTED)
        scope.launch(Dispatchers.Default) {
            VoiceBus.status.map { it.quiet }.distinctUntilChanged().collect { evaluate() }
        }
    }

    @Synchronized
    fun evaluate() {
        val asleep = VoiceBus.status.value.quiet && !power.isInteractive
        val wait = if (asleep) waitMillis(System.currentTimeMillis(), lastChat()) else 0L
        if (wait > 0) alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + wait, alarm) else alarms.cancel(alarm)
        val rest = asleep && wait == 0L
        if (rest == _resting.value) return
        _resting.value = rest
        Logger.i("Agent link ${if (rest) "at rest" else "open"}")
        Labs.event("link ${if (rest) "rest" else "open"}")
    }

    companion object {
        const val ACTIVE_MILLIS = 30 * 60_000L

        fun waitMillis(now: Long, lastChat: Long): Long = (lastChat + ACTIVE_MILLIS - now).coerceIn(0L, ACTIVE_MILLIS)
    }
}

class LinkRestReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = MarionetteApp.graph.inbox.rest.evaluate()
}
