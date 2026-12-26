package dev.marionette.tools

import android.content.Context
import android.service.notification.NotificationListenerService
import dev.marionette.notifications.MarionetteNotificationListener
import dev.marionette.screen.MarionetteAccessibilityService
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject

object Access {
    private const val REBIND_MILLIS = 2_000L
    private const val POLL_MILLIS = 50L

    suspend fun listener(context: Context): MarionetteNotificationListener? {
        MarionetteNotificationListener.instance?.let { return it }
        if (!MarionetteNotificationListener.isEnabled(context)) return null
        runCatching { NotificationListenerService.requestRebind(MarionetteNotificationListener.component(context)) }
        return withTimeoutOrNull(REBIND_MILLIS) {
            var found = MarionetteNotificationListener.instance
            while (found == null) {
                delay(POLL_MILLIS)
                found = MarionetteNotificationListener.instance
            }
            found
        }
    }

    fun listenerMissing(context: Context): JsonObject =
        if (MarionetteNotificationListener.isEnabled(context)) {
            ToolResults.error("service_not_connected", "Notification access is on, but Android has not connected Marionette's notification listener yet. Tell the user to try again in a moment. If it keeps failing, turn notification access off and on again.")
        } else {
            ToolResults.error("missing_permission", "Notification access is off. Ask the user to enable it in Marionette settings.")
        }

    fun screenMissing(context: Context): JsonObject =
        if (MarionetteAccessibilityService.isEnabled(context)) {
            ToolResults.error("service_not_connected", "Screen control is on, but Android has not connected Marionette's accessibility service yet. Tell the user to try again in a moment. If it keeps failing, turn the Marionette accessibility service off and on again.")
        } else {
            ToolResults.error("missing_permission", "Screen control is off. Ask the user to enable the Marionette accessibility service in Marionette settings.")
        }
}
