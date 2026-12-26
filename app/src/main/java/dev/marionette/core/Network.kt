package dev.marionette.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

enum class NetworkState { NONE, UNVALIDATED, VALIDATED }

object Network {
    fun state(context: Context): NetworkState {
        val connectivity = context.getSystemService(ConnectivityManager::class.java) ?: return NetworkState.VALIDATED
        val caps = connectivity.getNetworkCapabilities(connectivity.activeNetwork) ?: return NetworkState.NONE
        if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return NetworkState.NONE
        return if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) NetworkState.VALIDATED else NetworkState.UNVALIDATED
    }

    fun present(context: Context): Boolean = state(context) != NetworkState.NONE
}
