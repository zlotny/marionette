package dev.marionette.agent

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import dev.marionette.MarionetteApp
import dev.marionette.R
import dev.marionette.settings.SettingsStore
import dev.marionette.tools.AskUserTool
import dev.marionette.tools.Question
import dev.marionette.ui.AppRequests
import dev.marionette.ui.MainActivity
import dev.marionette.ui.OpenTarget

class ChatNotices(private val context: Context, private val settings: SettingsStore) {
    private val manager get() = context.getSystemService(NotificationManager::class.java)

    fun finished(chat: Chat, turn: Turn) {
        val s = settings.current
        val question = turn.steps.filterIsInstance<ToolStep>().lastOrNull { it.tool == AskUserTool.NAME && it.status == StepStatus.DONE }?.let { Question.parse(it.detail) }
        when {
            turn.status == TurnStatus.FAILED -> if (s.notifyErrors && (turn.source != TurnSource.VOICE || turn.quiet)) post(chat, context.getString(R.string.notice_failed), turn.reply)
            question != null -> if (s.notifyQuestions) post(chat, context.getString(R.string.notice_question), question.question)
            turn.status != TurnStatus.ANSWERED || turn.reply.isBlank() -> Unit
            turn.source == TurnSource.VOICE -> if (s.notifyVoiceReplies && turn.quiet) post(chat, chat.title, turn.reply)
            else -> if (s.notifyReplies) post(chat, chat.title, turn.reply)
        }
    }

    fun update(chat: Chat, text: String) {
        post(chat, chat.title, text)
    }

    fun needsAnswer(chat: Chat, question: String): Int? {
        if (!settings.current.notifyAttention) return null
        return post(chat, context.getString(R.string.notice_attention), question)
    }

    fun cancel(id: Int?) {
        id?.let { manager.cancel(it) }
    }

    private fun post(chat: Chat, title: String, body: String): Int? {
        if (MainActivity.visible || !manager.areNotificationsEnabled()) return null
        val id = NOTICE_BASE + (chat.id.hashCode() and 0xFFFF)
        val open = PendingIntent.getActivity(
            context, id,
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(AppRequests.EXTRA_OPEN, OpenTarget.CHAT.name)
                .putExtra(AppRequests.EXTRA_CHAT, chat.id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val text = if (settings.current.notifyPreview) body.lineSequence().joinToString(" ").take(PREVIEW_LENGTH) else context.getString(R.string.notice_hidden)
        val notification = Notification.Builder(context, MarionetteApp.CHANNEL_CHAT)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title.ifBlank { context.getString(R.string.chats_new) })
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setCategory(Notification.CATEGORY_MESSAGE)
            .build()
        manager.notify(id, notification)
        return id
    }

    private companion object {
        const val NOTICE_BASE = 0x50000
        const val PREVIEW_LENGTH = 600
    }
}
