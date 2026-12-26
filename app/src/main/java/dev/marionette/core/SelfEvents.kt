package dev.marionette.core

import android.os.SystemClock
import java.util.concurrent.ConcurrentHashMap

object SelfEvents {
    private const val ECHO_MILLIS = 5_000L

    @Volatile private var screenOffAt = 0L
    @Volatile private var screenOnAt = 0L
    private val volumes = ConcurrentHashMap<Int, Long>()

    fun screenOff() {
        screenOffAt = SystemClock.elapsedRealtime()
    }

    fun screenOn() {
        screenOnAt = SystemClock.elapsedRealtime()
    }

    fun volume(stream: Int) {
        volumes[stream] = SystemClock.elapsedRealtime()
    }

    fun ownScreenOff(): Boolean = fresh(screenOffAt)

    fun ownScreenOn(): Boolean = fresh(screenOnAt)

    fun ownVolume(stream: Int): Boolean = fresh(volumes[stream] ?: 0L)

    private fun fresh(at: Long) = at > 0 && SystemClock.elapsedRealtime() - at < ECHO_MILLIS
}
