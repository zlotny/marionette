package dev.marionette

import dev.marionette.labs.Labs
import dev.marionette.core.Http
import dev.marionette.core.UpdateCheck
import android.content.Context
import dev.marionette.agent.TurnQueue
import dev.marionette.agent.ActionLog
import dev.marionette.agent.Agent
import dev.marionette.agent.AgentInbox
import dev.marionette.agent.ChatNotices
import dev.marionette.agent.ConfirmationBroker
import dev.marionette.agent.Conversation
import dev.marionette.agent.DeviceSnapshotProvider
import dev.marionette.agent.ModelStats
import dev.marionette.agent.SystemPrompt
import dev.marionette.agent.TraceWriter
import dev.marionette.agent.UnlockTip
import dev.marionette.audio.AudioRoute
import dev.marionette.audio.AudioRoutes
import dev.marionette.health.HealthMonitor
import dev.marionette.launch.Launcher
import dev.marionette.voice.stt.GeminiOnDevice
import kotlinx.coroutines.launch
import dev.marionette.llm.AgentCatalog
import dev.marionette.llm.ModelPrices
import dev.marionette.media.PlaybackHold
import dev.marionette.settings.SettingsStore
import dev.marionette.tools.ToolRegistry
import dev.marionette.tools.Tools
import java.io.File
import java.util.UUID
import dev.marionette.core.Logger
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class AppGraph(context: Context) {
    val app: Context = context.applicationContext
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + CoroutineExceptionHandler { _, e -> Logger.e("App task failed", e) })
    val settings = SettingsStore(app, scope).also { Labs.start(app, scope, it.settings) }
    val audioRoutes = AudioRoutes(app, scope, File(app.filesDir, "audio-devices.json")).also { it.start() }
    val device = DeviceSnapshotProvider(app, { AudioRoute.ANDROID_AUTO_ID in audioRoutes.connected.value }, audioRoutes::describe) { playback.isHeld(it) }
    val launcher = Launcher(app) { device.isKeyguardShowing }
    val conversation = Conversation(File(app.filesDir, "chats"), scope) { idle -> !settings.current.conversationExpired(idle) }.apply {
        onFirstAnswer = { chat ->
            scope.launch {
                GeminiOnDevice.title(chat.turns.first().input, chat.turns.first().reply)?.let { title ->
                    if (chats.value.firstOrNull { it.id == chat.id }?.title == Conversation.titleFrom(chat.turns.first().input)) rename(chat.id, title)
                }
            }
        }
    }
    val playback = PlaybackHold(app)
    val updates = UpdateCheck(app)
    val confirmations = ConfirmationBroker()
    val actionLog = ActionLog(app)
    val traces = TraceWriter(app)
    val registry = ToolRegistry(Tools.all())
    val prompt = SystemPrompt(app)
    val modelStats = ModelStats(File(app.filesDir, "model-stats.json"))
    val catalog = AgentCatalog(File(app.filesDir, "agent-models.json"), scope)
    val modelPrices = ModelPrices(File(app.cacheDir, "openrouter-models.json"))
    val notices = ChatNotices(app, settings)
    val agent = Agent(
        context = app,
        scope = scope,
        settings = settings,
        registry = registry,
        device = device,
        launcher = launcher,
        playback = playback,
        prompt = prompt,
        confirmations = confirmations,
        actionLog = actionLog,
        traces = traces,
        conversation = conversation,
        unlockTip = UnlockTip(app, settings, scope),
        modelStats = modelStats,
        catalog = catalog,
        notices = notices,
    )
    val inbox = AgentInbox(app, scope, settings, conversation, notices, File(app.filesDir, "agent-inbox.json")).also { inbox ->
        agent.shared.lateReply = { chatId, session, text -> inbox.deliver(chatId, session, text, runId = UUID.randomUUID().toString()) }
        agent.shared.resumed = inbox::announce
        inbox.start()
    }
    val queue = TurnQueue(app, scope, conversation, agent) { Http.reachable(settings.current.baseUrl) }.also { it.start() }
    val health = HealthMonitor(app, settings, conversation.turns, scope)
}
