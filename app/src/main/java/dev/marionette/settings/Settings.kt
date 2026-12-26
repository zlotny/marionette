package dev.marionette.settings

import dev.marionette.llm.BackendConfig
import dev.marionette.llm.Provider
import dev.marionette.llm.Thinking

enum class SttEngine { ANDROID_ON_DEVICE, PARAKEET, CLOUD, GEMINI }

enum class SttCloud(val title: String, val baseUrl: String, val provider: Provider, val models: List<String>) {
    OPENAI("OpenAI", "https://api.openai.com/v1", Provider.OPENAI, listOf("gpt-4o-mini-transcribe", "gpt-4o-transcribe", "whisper-1")),
    OPENROUTER(
        "OpenRouter", "https://openrouter.ai/api/v1", Provider.OPENROUTER,
        listOf(
            "cohere/transcribe-2", "assemblyai/universal-3-6-pro", "cohere/transcribe-2-nano", "openai/gpt-transcribe",
            "mistralai/voxtral-mini-transcribe-3-0", "openai/gpt-4o-mini-transcribe", "microsoft/mai-transcribe-2.5",
            "qwen/qwen-audio-3.1-asr-flash", "openai/gpt-4o-transcribe", "elevenlabs/scribe-v2", "google/gemini-3.5-transcribe",
            "microsoft/mai-transcribe-2", "mistralai/voxtral-mini-transcribe", "assemblyai/universal-3-5-pro", "qwen/qwen3-asr-1.7b",
            "openai/whisper-large-v3-turbo",
        ),
    ),
}

enum class TtsEngine { SYSTEM, CLOUD, PHONON }

enum class TtsCloud(
    val title: String,
    val baseUrl: String,
    val provider: Provider,
    val defaultModel: String,
    val defaultVoice: String,
    val models: List<String>,
    val voices: List<String>,
) {
    OPENAI(
        "OpenAI", "https://api.openai.com/v1", Provider.OPENAI, "gpt-4o-mini-tts", "marin",
        listOf("gpt-4o-mini-tts", "tts-1", "tts-1-hd"),
        listOf("marin", "cedar", "alloy", "ash", "ballad", "coral", "echo", "fable", "nova", "onyx", "sage", "shimmer", "verse"),
    ),
    OPENROUTER(
        "OpenRouter", "https://openrouter.ai/api/v1", Provider.OPENROUTER, "x-ai/grok-voice-tts-1.0", "eve",
        listOf("x-ai/grok-voice-tts-1.0", "elevenlabs/eleven-flash-v2.5", "microsoft/mai-voice-2.1-flash", "hexgrad/kokoro-82m", "google/gemini-3.8-flash-tts"),
        emptyList(),
    ),
}

enum class TextSize(val scale: Float) { SMALL(0.9f), NORMAL(1f), LARGE(1.12f) }

enum class OverlayStyle { MIST, FRAME }

enum class SilenceButton { POWER, VOLUME_UP, VOLUME_DOWN }

enum class ContextField { TIME, LOCATION, MOTION, BATTERY, AUDIO, SCREEN, NETWORK, ACTIVITY }

data class AppSettings(
    val onboarded: Boolean = false,
    val agentName: String = DEFAULT_AGENT_NAME,
    val provider: Provider = Provider.OPENCLAW,
    val baseUrl: String = Provider.OPENCLAW.defaultBaseUrl,
    val model: String = Provider.OPENCLAW.suggestedModel,
    val agentModel: String = "",
    val thinking: String = "",
    val recentModels: List<String> = emptyList(),
    val credentials: Map<Credential, String> = emptyMap(),
    val continueConversation: Boolean = false,
    val conversationMinutes: Int = ConversationIdle.DEFAULT_MINUTES,
    val gatewayDeviceKey: String = "",
    val gatewayDeviceToken: String = "",
    val gatewayPairedUrl: String = "",
    val sendContext: Boolean = true,
    val sendInstructions: Boolean = true,
    val instructions: String = "",
    val unlockTipsShown: Int = 0,
    val wakeEnabled: Boolean = true,
    val wakeThreshold: Float = 0.14f,
    val wakePhrase: String = "",
    val headsetTrigger: Boolean = true,
    val listeningPaused: Boolean = false,
    val quietHours: Boolean = false,
    val quietStart: Int = 60,
    val quietEnd: Int = 480,
    val notificationTalk: Boolean = false,
    val wakeOverlay: Boolean = true,
    val overlayStyle: OverlayStyle = OverlayStyle.MIST,
    val overlayText: TextSize = TextSize.NORMAL,
    val wakeScreenOn: Boolean = true,
    val speakerEnd: Boolean = true,
    val sttEngine: SttEngine = SttEngine.ANDROID_ON_DEVICE,
    val sttCloud: SttCloud = SttCloud.OPENAI,
    val sttModel: String = "",
    val extraLanguages: List<String> = emptyList(),
    val language: String = "",
    val ttsVoice: String = "",
    val ttsEngine: TtsEngine = TtsEngine.SYSTEM,
    val phononVoices: Map<String, String> = emptyMap(),
    val ttsCloud: TtsCloud = TtsCloud.OPENROUTER,
    val ttsModel: String = "",
    val ttsCloudVoice: String = "",
    val speechRate: Float = 1.2f,
    val silenceMillis: Int = 700,
    val levelVoice: Boolean = true,
    val reduceNoise: Boolean = true,
    val labsAudio: Boolean = false,
    val labsCommands: Boolean = false,
    val labsLogs: Boolean = false,
    val followUpSeconds: Int = 6,
    val spokenReplies: Boolean = true,
    val holdPhrases: List<String>? = null,
    val holdSeconds: Int = 3,
    val earcons: Boolean = true,
    val earconVolume: Int = 0,
    val phoneVolume: Int = 0,
    val warmOnWake: Boolean = true,
    val silenceButtons: Set<SilenceButton> = SilenceButton.entries.toSet(),
    val buttonFollowUp: Boolean = false,
    val enterSends: Boolean = false,
    val hideKeyboardOnSend: Boolean = true,
    val voiceChatsFirst: Boolean = false,
    val sttCleanup: Boolean = false,
    val headerFade: Boolean = true,
    val settingsInHeader: Boolean = false,
    val newChatInHeader: Boolean = true,
    val modelInHeader: Boolean = false,
    val collapsedChatSections: Set<String> = emptySet(),
    val notifyReplies: Boolean = true,
    val speakAllUpdates: Boolean = false,
    val hapticTouch: Boolean = true,
    val hapticMessages: Boolean = true,
    val hapticVoice: Boolean = true,
    val notifyVoiceReplies: Boolean = false,
    val notifyQuestions: Boolean = true,
    val notifyAttention: Boolean = true,
    val notifyErrors: Boolean = false,
    val notifyPreview: Boolean = true,
    val drawerActionsBottom: Boolean = true,
    val chatListText: TextSize = TextSize.SMALL,
    val chatListPreview: Boolean = true,
    val messageText: TextSize = TextSize.NORMAL,
    val contextFields: Set<ContextField> = ContextField.entries.toSet(),
    val confirmationDisabled: Set<String> = emptySet(),
    val disabledTools: Set<String> = emptySet(),
    val voiceOffTools: Set<String> = emptySet(),
    val typedOffTools: Set<String> = emptySet(),
    val uiAutomationBlocklist: Set<String> = DEFAULT_BLOCKLIST,
    val relockAfterScreenControl: Boolean = true,
) {
    fun offTools(typed: Boolean): Set<String> = disabledTools + if (typed) typedOffTools else voiceOffTools

    val apiKey: String get() = key(Credential.of(provider))
    val googlePlacesKey: String get() = key(Credential.GOOGLE_PLACES)
    val isBackendConfigured: Boolean get() = onboarded && baseUrl.isNotBlank() && model.isNotBlank() && (!provider.keyRequired || apiKey.isNotBlank())
    val backend: BackendConfig get() = BackendConfig(provider, baseUrl, model, apiKey, Thinking.of(thinking), agentModel)
    val ttsKey: String get() = key(Credential.of(ttsCloud.provider))
    val cloudSpeech: Boolean get() = ttsEngine == TtsEngine.CLOUD && ttsKey.isNotBlank()
    val effectiveSttModel: String get() = sttModel.takeIf { it in sttCloud.models } ?: sttCloud.models.first()

    fun conversationExpired(idleMillis: Long): Boolean =
        !continueConversation && idleMillis > conversationMinutes * 60_000L

    fun backendFor(chatModel: String?, chatThinking: String?): BackendConfig {
        val base = backend
        val thinkingLevel = Thinking.of(chatThinking ?: thinking)?.takeIf { it in Thinking.levels(provider) }
        return when {
            provider.isAgent -> base.copy(agentModel = chatModel ?: agentModel, thinking = thinkingLevel)
            else -> base.copy(model = chatModel?.takeIf { it.isNotBlank() } ?: model, thinking = thinkingLevel)
        }
    }

    fun withRecentModel(ref: String): AppSettings =
        if (ref.isBlank()) this else copy(recentModels = (listOf(ref) + recentModels.filterNot { it == ref }).take(MAX_RECENT_MODELS))

    fun key(credential: Credential): String = credentials[credential].orEmpty()

    fun withKey(credential: Credential, value: String): AppSettings =
        copy(credentials = if (value.isBlank()) credentials - credential else credentials + (credential to value.trim()))
    val liveProgress: Boolean get() = provider == Provider.OPENCLAW && gatewayDeviceToken.isNotBlank() && gatewayPairedUrl == baseUrl

    companion object {
        const val DEFAULT_AGENT_NAME = "Marionette"
        const val MAX_AGENT_NAME = 24
        const val MAX_RECENT_MODELS = 6

        val DEFAULT_BLOCKLIST = setOf(
            "com.google.android.apps.walletnfcrel",
            "com.paypal.android.p2pmobile",
            "com.google.android.apps.authenticator2",
            "com.azure.authenticator",
            "com.authy.authy",
            "es.bancosantander.apps",
            "com.bbva.bbvacontigo",
            "es.lacaixa.mobile.android.newwapicon",
            "com.ingdirect.android",
            "com.revolut.revolut",
            "de.number26.android",
        )
    }
}

object ConversationIdle {
    const val DEFAULT_MINUTES = 20
    val STOPS = listOf(5, 10, 15, 20, 30, 45, 60, 90, 120, 180, 240)

    fun stopOf(minutes: Int): Int = STOPS.indices.minBy { kotlin.math.abs(STOPS[it] - minutes) }
}
