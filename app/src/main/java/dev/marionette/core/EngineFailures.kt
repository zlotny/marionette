package dev.marionette.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

object EngineFailures {
    private val PERMANENT = setOf(401, 402, 403, 404)
    private val _stt = MutableStateFlow<Int?>(null)
    val stt: StateFlow<Int?> = _stt.asStateFlow()
    private val _tts = MutableStateFlow<Int?>(null)
    val tts: StateFlow<Int?> = _tts.asStateFlow()

    fun stt(status: Int?) {
        _stt.value = status?.takeIf { it in PERMANENT }
    }

    fun tts(status: Int?) {
        _tts.value = status?.takeIf { it in PERMANENT }
    }
}
