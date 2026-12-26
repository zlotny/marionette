package dev.marionette.agent

import dev.marionette.core.CallObserver
import dev.marionette.core.Logger
import dev.marionette.core.monotonicMillis
import dev.marionette.llm.LlmException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicLong

enum class Delivery { IDLE, SENDING, RETRYING, ACCEPTED }

enum class WaitCause { CONNECTING, UPLOADING, SERVER, RETRY_NETWORK, RETRY_SERVER, RECONNECTING }

data class Wait(val request: Long, val attempt: Int, val cause: WaitCause, val since: Long)

class NotAccepted(val sent: Boolean) : IOException(if (sent) "The agent backend did not answer" else "The request upload stalled")

class Offline : IOException("No network")

enum class DeliveryFailure { OFFLINE, UNREACHABLE, STALLED }

class NotDelivered(cause: IOException) : IOException(cause.message, cause) {
    val offline: Boolean get() = cause is Offline

    val failure: DeliveryFailure? get() = when (val c = cause) {
        is Offline -> DeliveryFailure.OFFLINE
        is NotAccepted -> if (c.sent) null else DeliveryFailure.STALLED
        else -> DeliveryFailure.UNREACHABLE
    }
}

interface Upload : CallObserver {
    fun accepted()

    fun progress(written: Long, total: Long)
}

class Courier(
    private val acceptMillis: Long = 15_000L,
    private val stallMillis: Long = 20_000L,
    private val retries: Int = 2,
    private val retryMillis: Long = 1_500L,
    private val uploadMillis: (Long) -> Long? = { null },
    private val online: () -> Boolean = { true },
) {
    private val _state = MutableStateFlow(Delivery.IDLE)
    val state: StateFlow<Delivery> = _state.asStateFlow()
    private val _wait = MutableStateFlow<Wait?>(null)
    val wait: StateFlow<Wait?> = _wait.asStateFlow()
    private val requests = AtomicLong()

    fun idle() {
        _state.value = Delivery.IDLE
        _wait.value = null
    }

    fun reconnecting(since: Long) {
        _state.value = Delivery.RETRYING
        _wait.value = Wait(requests.get(), 0, WaitCause.RECONNECTING, since)
    }

    fun working() {
        _state.value = Delivery.ACCEPTED
        _wait.value = null
    }

    suspend fun <T> send(again: Boolean = false, call: suspend (Upload) -> T): T {
        val request = requests.incrementAndGet()
        try {
            return attempts(request, again, call)
        } finally {
            if (_wait.value?.request == request) _wait.value = null
        }
    }

    private suspend fun <T> attempts(request: Long, again: Boolean, call: suspend (Upload) -> T): T {
        var attempt = 0
        var retryCause: WaitCause? = if (again) WaitCause.RECONNECTING else null
        while (true) {
            if (!online()) throw NotDelivered(Offline())
            _state.value = if (attempt == 0) Delivery.SENDING else Delivery.RETRYING
            _wait.value = Wait(request, attempt, retryCause ?: WaitCause.CONNECTING, monotonicMillis())
            val accepted = CompletableDeferred<Unit>()
            val upload = object : Upload {
                @Volatile var lastProgress = monotonicMillis()
                @Volatile var sentAt = 0L
                @Volatile var wait = acceptMillis
                @Volatile var http2 = false

                private fun phase(cause: WaitCause) {
                    if (accepted.isCompleted) return
                    val current = _wait.value
                    val keep = current != null && current.request == request && current.attempt == attempt &&
                        current.cause == WaitCause.CONNECTING && cause == WaitCause.UPLOADING
                    _wait.value = Wait(request, attempt, cause, if (keep) current!!.since else monotonicMillis())
                }

                override fun connected(http2: Boolean) {
                    this.http2 = http2
                }

                override fun uploading() = phase(WaitCause.UPLOADING)

                override fun uploaded() = phase(WaitCause.SERVER)

                override fun accepted() {
                    accepted.complete(Unit)
                    _state.value = Delivery.ACCEPTED
                    _wait.value = null
                }

                override fun progress(written: Long, total: Long) {
                    lastProgress = monotonicMillis()
                    if (written >= total && sentAt == 0L) {
                        sentAt = lastProgress
                        wait = acceptMillis + 2 * (uploadMillis(total) ?: 0L)
                    }
                }

                fun stalled(now: Long) = when {
                    sentAt == 0L -> now - lastProgress > stallMillis
                    http2 -> false
                    else -> now - sentAt > wait
                }
            }
            try {
                return coroutineScope {
                    val reply = async(upload) { call(upload) }
                    while (!accepted.isCompleted && !reply.isCompleted) {
                        withTimeoutOrNull(WATCH_MILLIS) {
                            select<Unit> {
                                accepted.onAwait {}
                                reply.onAwait {}
                            }
                        }
                        if (!accepted.isCompleted && !reply.isCompleted && upload.stalled(monotonicMillis())) {
                            reply.cancel()
                            throw NotAccepted(sent = upload.sentAt > 0)
                        }
                    }
                    reply.await()
                }
            } catch (e: IOException) {
                if (accepted.isCompleted) throw e
                if (!online()) throw NotDelivered(Offline())
                if (++attempt > retries || connectTimedOut(e)) throw NotDelivered(e)
                Logger.w("Agent request not delivered, attempt $attempt", e)
                retryCause = WaitCause.RETRY_NETWORK
                _state.value = Delivery.RETRYING
                _wait.value = Wait(request, attempt, WaitCause.RETRY_NETWORK, monotonicMillis())
                delay(retryMillis * attempt)
            } catch (e: LlmException) {
                val wait = retryWait(e)
                if (accepted.isCompleted || wait == null || ++attempt > retries) throw e
                Logger.w("Agent backend busy (${e.status}), attempt $attempt", e)
                retryCause = WaitCause.RETRY_SERVER
                _state.value = Delivery.RETRYING
                _wait.value = Wait(request, attempt, WaitCause.RETRY_SERVER, monotonicMillis())
                delay(maxOf(wait, retryMillis * attempt))
            }
        }
    }

    companion object {
        private const val WATCH_MILLIS = 250L
        private const val MAX_RETRY_AFTER_SECONDS = 5L
        private val RETRY_STATUSES = setOf(502, 503, 520, 521, 522, 523, 529)

        fun connectTimedOut(e: IOException): Boolean =
            e is SocketTimeoutException && e.message.orEmpty().contains("connect", ignoreCase = true)

        fun retryWait(e: LlmException): Long? = when (e.status) {
            in RETRY_STATUSES -> 0L
            429 -> e.retryAfterSeconds?.takeIf { it <= MAX_RETRY_AFTER_SECONDS }?.let { it * 1000 }
            else -> null
        }
    }
}
