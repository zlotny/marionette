package dev.marionette.core

import okhttp3.Call
import okhttp3.Connection
import okhttp3.EventListener
import okhttp3.Protocol
import kotlin.coroutines.CoroutineContext

interface CallObserver : CoroutineContext.Element {
    override val key: CoroutineContext.Key<*> get() = Key

    fun connected(http2: Boolean)

    fun uploading()

    fun uploaded()

    companion object Key : CoroutineContext.Key<CallObserver> {
        val listeners = EventListener.Factory { call -> call.request().tag(CallObserver::class.java)?.let(::Listener) ?: EventListener.NONE }
    }

    private class Listener(private val observer: CallObserver) : EventListener() {
        override fun connectionAcquired(call: Call, connection: Connection) = observer.connected(connection.protocol() == Protocol.HTTP_2)

        override fun requestHeadersStart(call: Call) = observer.uploading()

        override fun requestBodyEnd(call: Call, byteCount: Long) = observer.uploaded()
    }
}

fun monotonicMillis(): Long = System.nanoTime() / 1_000_000
