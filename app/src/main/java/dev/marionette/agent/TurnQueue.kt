package dev.marionette.agent

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network as AndroidNetwork
import android.net.NetworkCapabilities
import dev.marionette.core.Logger
import dev.marionette.core.Network
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap

class TurnQueue(
    private val context: Context,
    private val scope: CoroutineScope,
    private val conversation: Conversation,
    private val agent: Agent,
    private val reachable: suspend () -> Boolean,
) {
    private val signal = Channel<Unit>(Channel.CONFLATED)
    private val notBefore = ConcurrentHashMap<Long, Long>()
    private val resuming = ConcurrentHashMap.newKeySet<Long>()
    private val misses = ConcurrentHashMap<Long, Int>()
    private val _online = MutableStateFlow(Network.present(context))
    val online: StateFlow<Boolean> = _online.asStateFlow()

    fun start() {
        runCatching {
            context.getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                private var usable: AndroidNetwork? = null

                override fun onCapabilitiesChanged(network: AndroidNetwork, caps: NetworkCapabilities) {
                    _online.value = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    if (network == usable || !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) return
                    usable = network
                    now()
                }

                override fun onLost(network: AndroidNetwork) {
                    usable = null
                    _online.value = false
                }
            })
        }.onFailure { Logger.w("Turn queue network callback failed", it) }
        scope.launch {
            combine(conversation.current, conversation.chats) { _, _ -> conversation.waiting().filterNot { it.second.undelivered }.map { it.second.id } }
                .distinctUntilChanged()
                .collect { signal.trySend(Unit) }
        }
        scope.launch { agent.busyChats.collect { signal.trySend(Unit) } }
        scope.launch { run() }
    }

    fun now() {
        notBefore.clear()
        misses.clear()
        signal.trySend(Unit)
    }

    private suspend fun run() {
        while (true) {
            val now = System.currentTimeMillis()
            val waiting = conversation.waiting().filterNot { it.second.undelivered }
            val (old, fresh) = waiting.partition { now - it.second.since > WINDOW_MILLIS }
            old.forEach { (_, turn) -> conversation.update(turn.id) { it.copy(status = TurnStatus.CANCELLED, stopReason = StopReason.EXPIRED) } }
            val busy = agent.busyChats.value
            val heads = fresh.distinctBy { it.first.id }.filterNot { it.first.id in busy }.map { it.second }.filterNot { it.id in resuming }
            if (heads.isEmpty()) {
                if (fresh.isEmpty()) {
                    notBefore.clear()
                    misses.clear()
                }
                signal.receive()
                continue
            }
            val next = heads.firstOrNull { (notBefore[it.id] ?: 0L) <= now }
            if (next == null || !Network.present(context)) {
                val pause = heads.minOf { (notBefore[it.id] ?: 0L) - now }.takeIf { next == null } ?: IDLE_CHECK_MILLIS
                withTimeoutOrNull(pause.coerceIn(MIN_PAUSE_MILLIS, IDLE_CHECK_MILLIS)) { signal.receive() }
                continue
            }
            if (next.failure != null && !reachable()) {
                postpone(next.id)
                continue
            }
            Logger.i("Resuming turn ${next.id}, attempt ${next.tries + 1}")
            resuming += next.id
            scope.launch { agent.resume(next.id) }.invokeOnCompletion {
                postpone(next.id)
                resuming -= next.id
                signal.trySend(Unit)
            }
        }
    }

    private fun postpone(id: Long) {
        val missed = misses.merge(id, 1, Int::plus) ?: 1
        notBefore[id] = System.currentTimeMillis() + BACKOFF_MILLIS[(missed - 1).coerceAtMost(BACKOFF_MILLIS.lastIndex)]
    }

    companion object {
        const val MAX_RESTARTS = 6
        const val WINDOW_MILLIS = 60 * 60_000L
        private const val IDLE_CHECK_MILLIS = 60_000L
        private const val MIN_PAUSE_MILLIS = 200L
        private val BACKOFF_MILLIS = longArrayOf(3_000, 10_000, 30_000, 60_000, 120_000, 300_000)
    }
}
