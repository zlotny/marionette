package dev.marionette.ui.home

import dev.marionette.agent.Agent
import dev.marionette.agent.Chat
import dev.marionette.agent.Conversation
import dev.marionette.agent.ModelStats
import dev.marionette.agent.StepStats
import dev.marionette.llm.ModelPrice
import dev.marionette.llm.ModelPrices
import dev.marionette.llm.AgentCatalog
import dev.marionette.llm.AgentModels
import dev.marionette.llm.BackendFactory
import dev.marionette.llm.GatewayModel
import dev.marionette.llm.DeviceIdentity
import dev.marionette.llm.LinkResult
import dev.marionette.llm.OpenClawGateway
import dev.marionette.llm.OpenClawLink
import dev.marionette.llm.Provider
import dev.marionette.llm.Thinking
import dev.marionette.settings.AppSettings
import dev.marionette.settings.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class ModelOption(val ref: String, val label: String, val thinking: List<Thinking>)

sealed interface ModelList {
    data object Idle : ModelList
    data object Loading : ModelList
    data object NeedsPairing : ModelList
    data class Loaded(val options: List<ModelOption>) : ModelList
    data class Failed(val message: String) : ModelList
}

sealed interface ThinkingSync {
    data object Idle : ThinkingSync
    data object Applying : ThinkingSync
    data class NeedsApproval(val requestId: String) : ThinkingSync
    data class Failed(val message: String) : ThinkingSync
}

data class ModelChoice(val model: String, val thinking: String, val onlyHere: Boolean)

class ModelPicker(
    private val settings: SettingsStore,
    private val conversation: Conversation,
    private val scope: CoroutineScope,
    private val modelPrices: ModelPrices,
    modelStats: ModelStats,
    private val catalog: AgentCatalog,
) {
    private val _prices = MutableStateFlow<Map<String, ModelPrice>>(emptyMap())
    val prices: StateFlow<Map<String, ModelPrice>> = _prices.asStateFlow()
    val stats: StateFlow<Map<String, StepStats>> = modelStats.stats
    val agentModels: StateFlow<AgentModels> = catalog.state

    private val _models = MutableStateFlow<ModelList>(ModelList.Idle)
    val models: StateFlow<ModelList> = _models.asStateFlow()

    private val _sync = MutableStateFlow<ThinkingSync>(ThinkingSync.Idle)
    val sync: StateFlow<ThinkingSync> = _sync.asStateFlow()

    private var loadedFor = ""
    private var loading: Job? = null

    fun load() {
        if (_prices.value.isEmpty()) scope.launch { _prices.value = modelPrices.load() }
        val s = settings.current
        val key = listOf(s.provider.name, s.baseUrl, s.model, s.liveProgress).joinToString("|")
        if (key == loadedFor && _models.value is ModelList.Loaded) return
        if (s.provider == Provider.OPENCLAW && !s.liveProgress) {
            _models.value = ModelList.NeedsPairing
            return
        }
        loading?.cancel()
        val cached = catalog.of(s).models
        _models.value = if (cached.isEmpty()) ModelList.Loading else ModelList.Loaded(cached.map(::option))
        loading = scope.launch {
            _models.value = runCatching { options(s) }
                .fold({ loadedFor = key; ModelList.Loaded(it) }, { ModelList.Failed(it.message ?: it.javaClass.simpleName) })
        }
    }

    private suspend fun options(s: AppSettings): List<ModelOption> = if (s.provider == Provider.OPENCLAW) {
        catalog.refresh(s, models = true)
        catalog.of(s).models.map(::option)
    } else {
        BackendFactory.create(s.backend).listModels().map { ModelOption(it, modelLabel(it), Thinking.levels(s.provider)) }
    }

    private fun option(model: GatewayModel) = ModelOption(model.ref, model.name, model.thinking)

    fun agentModels(s: AppSettings, state: AgentModels): AgentModels = catalog.of(s, state)

    fun refreshAgent() = scope.launch { catalog.refreshQuietly(settings.current) }

    fun selectModel(value: String) = scope.launch {
        val s = settings.current
        settings.update { it.withRecentModel(recentKey(it.provider, value)) }
        conversation.setOverrides(s.provider.name, value.takeIf { it != newChatModel(s) }, conversation.current.value.own(s)?.thinking)
    }

    fun selectThinking(value: String) = scope.launch {
        val s = settings.current
        conversation.setOverrides(s.provider.name, conversation.current.value.own(s)?.model, value.takeIf { it != s.thinking })
        applyThinking()
    }

    fun useInNewChats() = scope.launch {
        val s = settings.current
        val choice = choice(s, conversation.current.value)
        settings.update {
            (if (it.provider.isAgent) it.copy(agentModel = choice.model) else it.copy(model = choice.model)).copy(thinking = choice.thinking)
        }
        conversation.setOverrides(s.provider.name, null, null)
    }

    fun reset() = scope.launch {
        conversation.setOverrides(settings.current.provider.name, null, null)
        applyThinking()
    }

    fun applyThinking() {
        scope.launch {
            val s = settings.current
            if (s.provider != Provider.OPENCLAW || !s.liveProgress) return@launch
            val chat = conversation.current.value
            val level = s.backendFor(null, chat.own(s)?.thinking).thinking
            val identity = DeviceIdentity.parse(s.gatewayDeviceKey) ?: return@launch
            _sync.value = ThinkingSync.Applying
            suspend fun patch(token: String) =
                OpenClawLink.setThinking(s.baseUrl, identity, token, Agent.sessionUser(chat), OpenClawGateway.agentName(s.model), level)
            var result = patch(s.gatewayDeviceToken)
            if (result == LinkResult.TokenOutdated) {
                result = when (val paired = OpenClawLink.pair(s.baseUrl, s.apiKey.trim(), identity, "")) {
                    is LinkResult.Paired -> {
                        settings.update { it.copy(gatewayDeviceToken = paired.token) }
                        patch(paired.token)
                    }
                    else -> paired
                }
            }
            _sync.value = when (result) {
                is LinkResult.Paired -> {
                    conversation.setSessionThinking(chat.id, level?.id.orEmpty())
                    ThinkingSync.Idle
                }
                is LinkResult.PairingRequired -> ThinkingSync.NeedsApproval(result.requestId)
                is LinkResult.Failed -> ThinkingSync.Failed(result.message)
                LinkResult.TokenOutdated -> ThinkingSync.Failed("token outdated")
            }
        }
    }

    fun choice(s: AppSettings, chat: Chat): ModelChoice {
        val own = chat.own(s)
        val model = own?.model ?: newChatModel(s)
        val thinking = own?.thinking ?: s.thinking
        return ModelChoice(model, thinking, onlyHere = model != newChatModel(s) || thinking != s.thinking)
    }

    fun recents(s: AppSettings): List<String> {
        val prefix = s.provider.name + ":"
        return s.recentModels.filter { it.startsWith(prefix) }.map { it.removePrefix(prefix) }
    }

    companion object {
        fun recentKey(provider: Provider, value: String): String = if (value.isBlank()) "" else "${provider.name}:$value"

        private fun newChatModel(s: AppSettings): String = if (s.provider.isAgent) s.agentModel else s.model

        private fun Chat.own(s: AppSettings): Chat? = takeIf { it.overrideProvider == s.provider.name }
    }
}
