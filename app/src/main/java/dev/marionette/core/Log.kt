package dev.marionette.core

import android.os.SystemClock
import android.util.Log
import dev.marionette.BuildConfig

object Logger {
    private const val TAG = "Marionette"
    private const val UX_TAG = "MarionetteUX"

    @Volatile var verbose = false
    @Volatile var sink: ((level: Char, message: String, error: Throwable?) -> Unit)? = null

    fun i(message: String) {
        Log.i(TAG, message)
        sink?.invoke('I', message, null)
    }

    fun content(label: String, text: String?) {
        i(if (BuildConfig.DEBUG || verbose) "$label: $text" else "$label (${text?.length ?: 0} chars)")
    }

    fun ux(event: String, detail: Any? = null) {
        if (!BuildConfig.DEBUG && !verbose) return
        val line = "UXE ${SystemClock.elapsedRealtime()} $event ${detail ?: ""}".trimEnd()
        Log.i(UX_TAG, line)
        sink?.invoke('U', line, null)
    }

    fun w(message: String, error: Throwable? = null) {
        Log.w(TAG, message, error)
        sink?.invoke('W', message, error)
    }

    fun e(message: String, error: Throwable? = null) {
        Log.e(TAG, message, error)
        sink?.invoke('E', message, error)
    }
}
