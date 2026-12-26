package dev.marionette.core

import android.content.Context
import android.net.ConnectivityManager

object LinkSpeed {
    private const val SLOW_UP_KBPS = 400
    private const val SLOW_DOWN_KBPS = 400

    fun slowUplink(context: Context): Boolean = bandwidth(context)?.first?.let { it in 1 until SLOW_UP_KBPS } == true

    fun slowDownlink(context: Context): Boolean = bandwidth(context)?.second?.let { it in 1 until SLOW_DOWN_KBPS } == true

    private fun bandwidth(context: Context): Pair<Int, Int>? {
        val connectivity = context.getSystemService(ConnectivityManager::class.java) ?: return null
        val caps = connectivity.getNetworkCapabilities(connectivity.activeNetwork) ?: return null
        return caps.linkUpstreamBandwidthKbps to caps.linkDownstreamBandwidthKbps
    }
}
