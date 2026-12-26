package dev.marionette.ui

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import dev.marionette.MarionetteApp
import dev.marionette.R
import dev.marionette.voice.VoicePhase
import dev.marionette.voice.VoiceBus
import dev.marionette.agent.TurnStatus

class MarionetteWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        update(context)
    }

    companion object {
        fun update(context: Context) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            val ids = manager.getAppWidgetIds(ComponentName(context, MarionetteWidget::class.java))
            if (ids.isEmpty()) return
            val graph = MarionetteApp.graph
            val paused = graph.settings.current.listeningPaused
            val reply = graph.conversation.chats.value.flatMap { it.turns }.filter { it.status == TurnStatus.ANSWERED && it.reply.isNotBlank() }
                .maxByOrNull { it.id }?.reply?.lineSequence()?.firstOrNull()?.trim()
            val views = RemoteViews(context.packageName, R.layout.widget_marionette).apply {
                val voice = VoiceBus.status.value
                val status = when {
                    paused -> R.string.widget_paused
                    voice.wakeListening || (voice.phase != VoicePhase.WAITING && voice.phase != VoicePhase.OFF) -> R.string.widget_listening
                    else -> R.string.widget_not_listening
                }
                setTextViewText(R.id.widget_status, context.getString(status))
                setTextViewText(R.id.widget_reply, reply ?: context.getString(R.string.widget_hint))
                setImageViewResource(R.id.widget_pause, if (paused) R.drawable.ic_widget_play else R.drawable.ic_widget_pause)
                setOnClickPendingIntent(R.id.widget_talk, ShortcutActivity.pending(context, ShortcutActivity.TALK, 1))
                setOnClickPendingIntent(R.id.widget_pause, ShortcutActivity.pending(context, ShortcutActivity.PAUSE, 2))
                setOnClickPendingIntent(
                    R.id.widget_root,
                    PendingIntent.getActivity(context, 3, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE),
                )
            }
            manager.updateAppWidget(ids, views)
        }
    }
}
