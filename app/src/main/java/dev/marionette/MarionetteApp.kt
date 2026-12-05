package dev.marionette

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import dev.marionette.core.Logger
import dev.marionette.tools.ScheduledActions
import dev.marionette.ui.ShortcutActivity
import dev.marionette.voice.stt.Parakeet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import dev.marionette.voice.phonon.Phonon

class MarionetteApp : Application() {
    override fun onCreate() {
        super.onCreate()
        graph = AppGraph(this)
        Parakeet.init(this)
        Phonon.init(this)
        graph.scope.launch(Dispatchers.Default) { ShortcutActivity.publish(this@MarionetteApp) }
        graph.scope.launch(Dispatchers.IO) { runCatching { ScheduledActions.rearm(this@MarionetteApp) }.onFailure { Logger.w("Scheduled actions not re-armed", it) } }
        getSystemService(NotificationManager::class.java).createNotificationChannels(
            listOf(
                NotificationChannel(CHANNEL_LISTENER, getString(R.string.channel_listener), NotificationManager.IMPORTANCE_LOW).apply {
                    setShowBadge(false)
                },
                NotificationChannel(CHANNEL_ALERTS, getString(R.string.channel_alerts), NotificationManager.IMPORTANCE_HIGH),
                NotificationChannel(CHANNEL_TIPS, getString(R.string.channel_tips), NotificationManager.IMPORTANCE_DEFAULT),
                NotificationChannel(CHANNEL_CHAT, getString(R.string.channel_chat), NotificationManager.IMPORTANCE_HIGH),
            ),
        )
    }

    companion object {
        const val CHANNEL_LISTENER = "listener"
        const val CHANNEL_ALERTS = "alerts"
        const val CHANNEL_TIPS = "tips"
        const val CHANNEL_CHAT = "chat"

        lateinit var graph: AppGraph
            private set
    }
}
