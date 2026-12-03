package dev.marionette.ui

import android.app.Activity
import android.content.Context
import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import dev.marionette.MarionetteApp
import dev.marionette.R
import dev.marionette.core.Logger
import dev.marionette.voice.TriggerSource
import dev.marionette.voice.VoiceService

class ShortcutActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val graph = MarionetteApp.graph
        when (intent.action) {
            TALK -> VoiceService.send(this, VoiceService.ACTION_TALK, TriggerSource.BUTTON)
            NEW_CHAT -> {
                graph.conversation.newChat()
                startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(AppRequests.EXTRA_OPEN, OpenTarget.KEYBOARD.name))
            }
            PAUSE -> VoiceService.send(this, if (graph.settings.current.listeningPaused) VoiceService.ACTION_RESUME else VoiceService.ACTION_PAUSE)
        }
        finish()
    }

    companion object {
        const val TALK = "dev.marionette.shortcut.TALK"
        const val NEW_CHAT = "dev.marionette.shortcut.NEW_CHAT"
        const val PAUSE = "dev.marionette.shortcut.PAUSE"

        fun pending(context: Context, action: String, code: Int): PendingIntent = PendingIntent.getActivity(
            context, code, Intent(context, ShortcutActivity::class.java).setAction(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE,
        )

        fun publish(context: Context) {
            fun shortcut(id: String, action: String, label: Int, icon: Int) = ShortcutInfoCompat.Builder(context, id)
                .setShortLabel(context.getString(label))
                .setIcon(IconCompat.createWithResource(context, icon))
                .setIntent(Intent(context, ShortcutActivity::class.java).setAction(action))
                .build()
            runCatching {
                ShortcutManagerCompat.setDynamicShortcuts(
                    context,
                    listOf(
                        shortcut("talk", TALK, R.string.shortcut_talk, R.drawable.ic_shortcut_mic),
                        shortcut("new_chat", NEW_CHAT, R.string.shortcut_new_chat, R.drawable.ic_shortcut_chat),
                        shortcut("pause", PAUSE, R.string.shortcut_pause, R.drawable.ic_shortcut_pause),
                    ),
                )
            }.onFailure { Logger.w("Shortcuts not published", it) }
        }
    }
}
