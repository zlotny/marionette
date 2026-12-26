package dev.marionette.ui.home

import dev.marionette.agent.Attachments
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.marionette.MarionetteApp
import dev.marionette.agent.TurnSource
import dev.marionette.agent.ToolStep
import dev.marionette.agent.Turn
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class HomeViewModel : ViewModel() {
    private val graph = MarionetteApp.graph

    val turns = graph.conversation.turns
    val chats = graph.conversation.chats
    val chat = graph.conversation.current
    val busyChats = graph.agent.busyChats
    val busyHere = combine(graph.agent.busyChats, graph.conversation.current) { busy, current -> current.id in busy }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)
    val confirmation = graph.confirmations.pending
    val settings = graph.settings.settings
    val health = graph.health.backend
    val picker = ModelPicker(graph.settings, graph.conversation, viewModelScope, graph.modelPrices, graph.modelStats, graph.catalog)

    fun checkHealth() = graph.health.check()

    fun warmUp() {
        val s = settings.value
        if (s.sendContext) viewModelScope.launch { graph.device.prefetch(s.contextFields, s.language) }
    }

    fun send(text: String) {
        val trimmed = text.trim()
        if (trimmed.isNotEmpty() || Attachments.pending.value.isNotEmpty()) graph.agent.submit(trimmed, TurnSource.TEXT)
    }

    fun retry(id: Long) = graph.agent.retry(id)

    fun withdraw(id: Long) = graph.agent.withdraw(id)

    fun canRetry(turn: Turn) = graph.agent.canRetry(turn)

    fun stop() = graph.agent.cancel()

    fun newConversation() = graph.agent.resetSession()

    val chatActions = ChatActions(
        onNew = ::newConversation,
        onOpen = graph.conversation::open,
        onRename = graph.conversation::rename,
        onArchive = graph.conversation::archive,
        onDelete = graph.agent::deleteChat,
        onDeleteArchived = graph.conversation::deleteArchived,
        onPin = graph.conversation::pin,
        onClear = graph.agent::clearChat,
    )

    fun updateCard(turnId: Long, callId: String, detail: String) = graph.conversation.update(turnId) { turn ->
        turn.copy(steps = turn.steps.map { if (it is ToolStep && it.callId == callId) it.copy(detail = detail) else it })
    }

    fun answer(id: Long, approved: Boolean) = graph.confirmations.answer(id, approved)
}
