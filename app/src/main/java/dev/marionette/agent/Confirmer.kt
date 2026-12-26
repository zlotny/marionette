package dev.marionette.agent

import android.os.SystemClock
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class Unanswered { NO_ANSWER, IN_CALL, STOPPED, NOT_UNDERSTOOD, EXPIRED }

data class ConfirmationRequest(val id: Long, val tool: String, val prompt: String, val answer: CompletableDeferred<Boolean>, val chatId: String? = null, val viaVoice: Boolean = false) {
    @Volatile var remark: String? = null
    @Volatile var unanswered: Unanswered? = null
}

data class ConfirmationAnswer(val approved: Boolean, val remark: String?, val waitedMillis: Long = 0, val unanswered: Unanswered? = null) {
    val stale: Boolean get() = approved && waitedMillis > STALE_MILLIS

    companion object {
        const val STALE_MILLIS = 10 * 60_000L
    }
}

class ConfirmationBroker {
    private val waiting = mutableListOf<ConfirmationRequest>()
    private val _pending = MutableStateFlow<ConfirmationRequest?>(null)
    val pending: StateFlow<ConfirmationRequest?> = _pending.asStateFlow()

    var voiceHandler: (suspend (ConfirmationRequest) -> Unit)? = null

    suspend fun confirm(tool: String, prompt: String, viaVoice: Boolean, chatId: String? = null): ConfirmationAnswer {
        val request = ConfirmationRequest(System.nanoTime(), tool, prompt, CompletableDeferred(), chatId, viaVoice)
        val asked = SystemClock.elapsedRealtime()
        show { waiting += request }
        try {
            val voice = voiceHandler
            return coroutineScope {
                val listening = if (viaVoice && voice != null) launch { voice(request) } else null
                val expiry = launch {
                    delay(ConfirmationAnswer.STALE_MILLIS)
                    request.unanswered = Unanswered.EXPIRED
                    request.answer.complete(false)
                }
                val approved = request.answer.await()
                listening?.cancel()
                expiry.cancel()
                ConfirmationAnswer(approved, request.remark, SystemClock.elapsedRealtime() - asked, unanswered = request.unanswered.takeIf { !approved })
            }
        } finally {
            show { waiting -= request }
        }
    }

    fun answer(id: Long, approved: Boolean) {
        synchronized(waiting) { waiting.firstOrNull { it.id == id } }?.answer?.complete(approved)
    }

    private fun show(change: () -> Unit) = synchronized(waiting) {
        change()
        _pending.value = waiting.firstOrNull { it.viaVoice } ?: waiting.firstOrNull()
    }
}
