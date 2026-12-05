package dev.marionette.ui

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class OpenTarget { KEYBOARD, ACTIVITY, SCHEDULED, ATTACH, CHAT }

object AppRequests {
    const val EXTRA_OPEN = "dev.marionette.OPEN"
    const val EXTRA_CHAT = "dev.marionette.CHAT"

    private val _open = MutableStateFlow<Pair<OpenTarget, Long>?>(null)
    val open: StateFlow<Pair<OpenTarget, Long>?> = _open.asStateFlow()

    fun request(target: OpenTarget) {
        _open.value = target to System.nanoTime()
    }

    fun consume() {
        _open.value = null
    }
}
