package dev.marionette.llm

import dev.marionette.core.AppJson
import dev.marionette.core.Logger
import dev.marionette.settings.AppSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.io.File

@Serializable
data class AgentModels(val source: String = "", val default: AgentDefault? = null, val models: List<GatewayModel> = emptyList()) {
    fun model(ref: String): GatewayModel? = models.firstOrNull { it.ref == ref }

    fun resolve(ref: String): String = ref.ifBlank { default?.model.orEmpty() }

    fun thinkingFor(ref: String): String {
        val known = default?.takeIf { resolve(ref) == it.model }?.thinking.orEmpty()
        return known.ifBlank { model(resolve(ref))?.defaultThinking.orEmpty() }
    }

    companion object {
        fun shortName(name: String): String = name.substringAfter(": ").removePrefix("Claude ")
    }
}

class AgentCatalog(private val file: File?, scope: CoroutineScope) {
    private val _state = MutableStateFlow(AgentModels())
    val state: StateFlow<AgentModels> = _state.asStateFlow()
    private val lock = Mutex()
    private val restored = scope.launch(Dispatchers.IO) {
        file?.takeIf { it.exists() }
            ?.let { runCatching { AppJson.decodeFromString(AgentModels.serializer(), it.readText()) }.getOrNull() }
            ?.let { _state.value = it }
    }
    private var checkedAt = 0L

    fun of(s: AppSettings, state: AgentModels = _state.value): AgentModels =
        state.takeIf { s.liveProgress && it.source == source(s) } ?: AgentModels()

    suspend fun refresh(s: AppSettings, models: Boolean = false) {
        if (!s.liveProgress) return
        restored.join()
        lock.withLock {
            val known = of(s)
            val now = System.currentTimeMillis()
            if (!models && known.default != null && now - checkedAt in 0 until MIN_REFRESH_MILLIS) return
            val identity = DeviceIdentity.parse(s.gatewayDeviceKey) ?: error("not paired")
            val default = OpenClawLink.agentDefault(s.baseUrl, identity, s.gatewayDeviceToken, OpenClawGateway.agentName(s.model))
            val list = if (models || default != null && known.model(default.model) == null) {
                OpenClawLink.listModels(s.baseUrl, identity, s.gatewayDeviceToken)
            } else {
                known.models
            }
            checkedAt = now
            save(AgentModels(source(s), default, list))
        }
    }

    suspend fun refreshQuietly(s: AppSettings) {
        try {
            refresh(s)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.w("Agent model unavailable", e)
        }
    }

    private suspend fun save(next: AgentModels) {
        if (next == _state.value) return
        _state.value = next
        file ?: return
        withContext(Dispatchers.IO) {
            runCatching {
                val temp = File(file.parentFile, file.name + ".tmp")
                temp.writeText(AppJson.encodeToString(AgentModels.serializer(), next))
                temp.renameTo(file)
            }
        }
    }

    private companion object {
        const val MIN_REFRESH_MILLIS = 60_000L

        fun source(s: AppSettings) = s.baseUrl + "|" + s.model
    }
}
