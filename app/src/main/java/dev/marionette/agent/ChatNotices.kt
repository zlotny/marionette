package dev.marionette.agent

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import dev.marionette.MarionetteApp
import dev.marionette.R
import dev.marionette.ui.ToolPresentations
import dev.marionette.settings.SettingsStore
import dev.marionette.tools.AskChoiceTool
import dev.marionette.tools.Question
import dev.marionette.ui.AppRequests
import dev.marionette.ui.MainActivity
import dev.marionette.ui.OpenTarget

class ChatNotices(private val context: Context, private val settings: SettingsStore) {
    private val manager get() = context.getSystemService(NotificationManager::class.java)

    fun finished(chat: Chat, turn: Turn) {
        val s = settings.current
        val hidden = MainActivity.visible && MarionetteApp.graph.conversation.current.value.id == chat.id
        val question = turn.steps.filterIsInstance<ToolStep>().lastOrNull { it.tool in AskChoiceTool.NAMES && it.status == StepStatus.DONE }?.let { Question.parse(it.detail) }
        when {
            turn.status == TurnStatus.FAILED -> if (s.notifyErrors) post(chat, context.getString(R.string.notice_failed), turn.reply, hidden)
            question != null -> if (s.notifyQuestions) post(chat, context.getString(R.string.notice_question), question.question, hidden)
            turn.status != TurnStatus.ANSWERED || turn.reply.isBlank() -> Unit
            turn.source == TurnSource.VOICE -> if (s.notifyVoiceReplies && turn.quiet) post(chat, chat.title, turn.reply, hidden)
            else -> if (s.notifyReplies) post(chat, chat.title, turn.reply, hidden)
        }
    }

    fun unheard(chat: Chat, turn: Turn) {
        val s = settings.current
        when {
            turn.status == TurnStatus.FAILED -> Unit
            turn.reply.isNotBlank() && (s.notifyVoiceReplies || s.notifyReplies) -> post(chat, context.getString(R.string.notice_unheard), turn.reply)
        }
    }

    fun dropped(request: String) {
        if (settings.current.notifyErrors) post(null, context.getString(R.string.notice_resend_dropped), request)
    }

    fun scheduledFailed(label: String, tool: String) {
        post(null, context.getString(R.string.notice_scheduled_failed, label), context.getString(R.string.notice_scheduled_failed_body, context.getString(ToolPresentations.of(tool).label)))
    }

    fun scheduledMissed(label: String) {
        post(null, context.getString(R.string.notice_scheduled_failed, label), context.getString(R.string.notice_scheduled_missed))
    }

    fun smsFailed(to: String) {
        post(null, context.getString(R.string.notice_sms_failed), to)
    }

    fun update(chat: Chat, text: String, onScreen: Boolean) {
        post(chat, chat.title, text, hidden = MainActivity.visible && onScreen)
    }

    fun needsAnswer(chat: Chat, question: String): Int? {
        if (!settings.current.notifyAttention) return null
        return post(chat, context.getString(R.string.notice_attention), question)
    }

    fun cancel(id: Int?) {
        id?.let { manager.cancel(it) }
    }

    private fun post(chat: Chat?, title: String, body: String, hidden: Boolean = MainActivity.visible): Int? {
        if (hidden || !manager.areNotificationsEnabled()) return null
        val id = if (chat == null) DROPPED_ID else noticeId(chat.id)
        val text = if (settings.current.notifyPreview) body.lineSequence().joinToString(" ").take(PREVIEW_LENGTH) else context.getString(R.string.notice_hidden)
        val notification = Notification.Builder(context, MarionetteApp.CHANNEL_CHAT)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title.ifBlank { context.getString(R.string.chats_new) })
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(open(id, chat))
            .setAutoCancel(true)
            .setCategory(Notification.CATEGORY_MESSAGE)
            .setGroup(GROUP)
            .setGroupAlertBehavior(Notification.GROUP_ALERT_CHILDREN)
            .build()
        manager.notify(id, notification)
        manager.notify(SUMMARY_ID, summary(chat))
        return id
    }

    fun opened(chatId: String) {
        val id = noticeId(chatId)
        manager.cancel(id)
        if (manager.activeNotifications.none { it.notification.group == GROUP && it.id != id && it.id != SUMMARY_ID }) manager.cancel(SUMMARY_ID)
    }

    private fun noticeId(chatId: String): Int = NOTICE_BASE + (chatId.hashCode() and 0xFFFF)

    private fun open(id: Int, chat: Chat?): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (chat != null) intent.putExtra(AppRequests.EXTRA_OPEN, OpenTarget.CHAT.name).putExtra(AppRequests.EXTRA_CHAT, chat.id)
        return PendingIntent.getActivity(context, id, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun summary(latest: Chat?): Notification = Notification.Builder(context, MarionetteApp.CHANNEL_CHAT)
        .setSmallIcon(R.drawable.ic_notification)
        .setGroup(GROUP)
        .setGroupSummary(true)
        .setGroupAlertBehavior(Notification.GROUP_ALERT_CHILDREN)
        .setContentIntent(open(SUMMARY_ID, latest))
        .setCategory(Notification.CATEGORY_MESSAGE)
        .build()

    private companion object {
        const val GROUP = "chats"
        const val NOTICE_BASE = 0x50000
        const val DROPPED_ID = NOTICE_BASE - 1
        const val SUMMARY_ID = NOTICE_BASE - 2
        const val PREVIEW_LENGTH = 600
    }
}
