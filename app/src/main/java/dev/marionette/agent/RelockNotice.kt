package dev.marionette.agent

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import dev.marionette.MarionetteApp
import dev.marionette.R

object RelockNotice {
    private const val NOTIFICATION_ID = 4108

    fun post(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (!manager.areNotificationsEnabled()) return
        val notification = Notification.Builder(context, MarionetteApp.CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.relock_failed_title))
            .setContentText(context.getString(R.string.relock_failed_text))
            .setAutoCancel(true)
            .build()
        manager.notify(NOTIFICATION_ID, notification)
    }
}
