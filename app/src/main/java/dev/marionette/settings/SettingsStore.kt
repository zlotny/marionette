package dev.marionette.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dev.marionette.llm.Provider
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.emptyPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.runBlocking

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(
    name = "settings",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

class SettingsStore(context: Context, scope: CoroutineScope) {
    private val store = context.dataStore

    private object Keys {
        val onboarded = booleanPreferencesKey("onboarded")
        val agentName = stringPreferencesKey("agent_name")
        val provider = stringPreferencesKey("provider")
        val baseUrl = stringPreferencesKey("base_url")
        val model = stringPreferencesKey("model")
        val agentModel = stringPreferencesKey("agent_model")
        val thinking = stringPreferencesKey("thinking")
        val recentModels = stringPreferencesKey("recent_models")
        val legacyApiKey = stringPreferencesKey("api_key_sealed")
        val continueConversation = booleanPreferencesKey("continue_conversation")
        val conversationMinutes = intPreferencesKey("conversation_minutes")
        val gatewayDeviceKey = stringPreferencesKey("gateway_device_key_sealed")
        val gatewayDeviceToken = stringPreferencesKey("gateway_device_token_sealed")
        val gatewayPairedUrl = stringPreferencesKey("gateway_paired_url")
        val sendContext = booleanPreferencesKey("send_context")
        val sendInstructions = booleanPreferencesKey("send_instructions")
        val instructions = stringPreferencesKey("instructions")
        val unlockTipsShown = intPreferencesKey("unlock_tips_shown")
        val wakeEnabled = booleanPreferencesKey("wake_enabled")
        val wakeThreshold = floatPreferencesKey("wake_threshold")
        val wakePhrase = stringPreferencesKey("wake_phrase")
        val headsetTrigger = booleanPreferencesKey("headset_trigger")
        val listeningPaused = booleanPreferencesKey("listening_paused")
        val quietHours = booleanPreferencesKey("quiet_hours")
        val quietStart = intPreferencesKey("quiet_start")
        val quietEnd = intPreferencesKey("quiet_end")
        val notificationTalk = booleanPreferencesKey("notification_talk")
        val wakeOverlay = booleanPreferencesKey("wake_overlay")
        val overlayStyle = stringPreferencesKey("overlay_style")
        val overlayText = stringPreferencesKey("overlay_text")
        val wakeScreenOn = booleanPreferencesKey("wake_screen_on")
        val speakerEnd = booleanPreferencesKey("speaker_end")
        val sttEngine = stringPreferencesKey("stt_engine")
        val legacySttApiKey = stringPreferencesKey("stt_api_key_sealed")
        val sttCloud = stringPreferencesKey("stt_cloud")
        val sttModel = stringPreferencesKey("stt_model")
        val extraLanguages = stringPreferencesKey("second_language")
        val language = stringPreferencesKey("language")
        val ttsVoice = stringPreferencesKey("tts_voice")
        val ttsEngine = stringPreferencesKey("tts_engine")
        val phononVoices = stringPreferencesKey("phonon_voices")
        val ttsCloud = stringPreferencesKey("tts_cloud")
        val ttsModel = stringPreferencesKey("tts_model")
        val ttsCloudVoice = stringPreferencesKey("tts_cloud_voice")
        val speechRate = floatPreferencesKey("speech_rate")
        val silenceMillis = intPreferencesKey("silence_millis")
        val levelVoice = booleanPreferencesKey("level_voice")
        val labsAudio = booleanPreferencesKey("labs_audio")
        val reduceNoise = booleanPreferencesKey("reduce_noise")
        val buttonFollowUp = booleanPreferencesKey("button_follow_up")
        val labsCommands = booleanPreferencesKey("labs_commands")
        val labsLogs = booleanPreferencesKey("labs_logs")
        val followUpSeconds = intPreferencesKey("follow_up_seconds")
        val spokenReplies = booleanPreferencesKey("spoken_replies")
        val holdPhrases = stringPreferencesKey("hold_phrases")
        val holdSeconds = intPreferencesKey("hold_seconds")
        val earcons = booleanPreferencesKey("earcons")
        val silenceButtons = stringSetPreferencesKey("silence_buttons")
        val enterSends = booleanPreferencesKey("enter_sends")
        val hideKeyboardOnSend = booleanPreferencesKey("hide_keyboard_on_send")
        val voiceChatsFirst = booleanPreferencesKey("voice_chats_first")
        val sttCleanup = booleanPreferencesKey("stt_cleanup")
        val headerFade = booleanPreferencesKey("header_fade")
        val settingsInHeader = booleanPreferencesKey("settings_in_header")
        val newChatInHeader = booleanPreferencesKey("new_chat_in_header")
        val modelInHeader = booleanPreferencesKey("model_in_header")
        val collapsedChatSections = stringSetPreferencesKey("collapsed_chat_sections")
        val notifyReplies = booleanPreferencesKey("notify_replies")
        val speakAllUpdates = booleanPreferencesKey("speak_all_updates")
        val hapticTouch = booleanPreferencesKey("haptic_touch")
        val hapticMessages = booleanPreferencesKey("haptic_messages")
        val hapticVoice = booleanPreferencesKey("haptic_voice")
        val notifyVoiceReplies = booleanPreferencesKey("notify_voice_replies")
        val notifyQuestions = booleanPreferencesKey("notify_questions")
        val notifyAttention = booleanPreferencesKey("notify_attention")
        val notifyErrors = booleanPreferencesKey("notify_errors")
        val notifyPreview = booleanPreferencesKey("notify_preview")
        val drawerActionsBottom = booleanPreferencesKey("drawer_actions_bottom")
        val chatListText = stringPreferencesKey("chat_list_text")
        val chatListPreview = booleanPreferencesKey("chat_list_preview")
        val messageText = stringPreferencesKey("message_text")
        val earconVolume = intPreferencesKey("earcon_volume")
        val phoneVolume = intPreferencesKey("phone_volume")
        val relock = booleanPreferencesKey("relock_after_screen_control")
        val warmOnWake = booleanPreferencesKey("warm_on_wake")
        val contextFields = stringSetPreferencesKey("context_fields")
        val contextOff = stringSetPreferencesKey("context_fields_off")
        val confirmationDisabled = stringSetPreferencesKey("confirmation_disabled")
        val disabledTools = stringSetPreferencesKey("disabled_tools")
        val voiceOffTools = stringSetPreferencesKey("voice_off_tools")
        val typedOffTools = stringSetPreferencesKey("typed_off_tools")
        val legacyGooglePlacesKey = stringPreferencesKey("google_places_key_sealed")
        val credentials = Credential.entries.associateWith { stringPreferencesKey("credential_${it.name.lowercase()}_sealed") }
        val blocklist = stringSetPreferencesKey("ui_blocklist")
    }

    val settings: StateFlow<AppSettings> = store.data
        .map(::read)
        .stateIn(scope, SharingStarted.Eagerly, runBlocking { read(store.data.first()) })

    val current: AppSettings get() = settings.value

    suspend fun update(transform: (AppSettings) -> AppSettings) {
        store.edit { prefs -> write(prefs, transform(read(prefs))) }
    }

    private fun read(p: Preferences): AppSettings {
        val defaults = AppSettings()
        val provider = Provider.of(p[Keys.provider])
        return AppSettings(
            onboarded = p[Keys.onboarded] ?: false,
            agentName = p[Keys.agentName]?.takeIf { it.isNotBlank() } ?: defaults.agentName,
            provider = provider,
            baseUrl = p[Keys.baseUrl] ?: provider.defaultBaseUrl,
            model = p[Keys.model] ?: provider.suggestedModel,
            agentModel = p[Keys.agentModel] ?: defaults.agentModel,
            thinking = p[Keys.thinking] ?: defaults.thinking,
            recentModels = p[Keys.recentModels]?.split('\n')?.filter { it.isNotBlank() } ?: defaults.recentModels,
            credentials = readCredentials(p, provider),
            continueConversation = p[Keys.continueConversation] ?: defaults.continueConversation,
            conversationMinutes = p[Keys.conversationMinutes] ?: defaults.conversationMinutes,
            gatewayDeviceKey = SecretStore.decrypt(p[Keys.gatewayDeviceKey].orEmpty()),
            gatewayDeviceToken = SecretStore.decrypt(p[Keys.gatewayDeviceToken].orEmpty()),
            gatewayPairedUrl = p[Keys.gatewayPairedUrl] ?: defaults.gatewayPairedUrl,
            sendContext = p[Keys.sendContext] ?: defaults.sendContext,
            sendInstructions = p[Keys.sendInstructions] ?: defaults.sendInstructions,
            instructions = p[Keys.instructions] ?: defaults.instructions,
            unlockTipsShown = p[Keys.unlockTipsShown] ?: defaults.unlockTipsShown,
            wakeEnabled = p[Keys.wakeEnabled] ?: defaults.wakeEnabled,
            wakeThreshold = p[Keys.wakeThreshold] ?: defaults.wakeThreshold,
            wakePhrase = p[Keys.wakePhrase] ?: defaults.wakePhrase,
            headsetTrigger = p[Keys.headsetTrigger] ?: defaults.headsetTrigger,
            listeningPaused = p[Keys.listeningPaused] ?: defaults.listeningPaused,
            quietHours = p[Keys.quietHours] ?: defaults.quietHours,
            quietStart = p[Keys.quietStart] ?: defaults.quietStart,
            quietEnd = p[Keys.quietEnd] ?: defaults.quietEnd,
            notificationTalk = p[Keys.notificationTalk] ?: defaults.notificationTalk,
            wakeOverlay = p[Keys.wakeOverlay] ?: defaults.wakeOverlay,
            overlayStyle = p[Keys.overlayStyle]?.let { v -> OverlayStyle.entries.firstOrNull { it.name == v } } ?: defaults.overlayStyle,
            overlayText = p[Keys.overlayText]?.let { v -> TextSize.entries.firstOrNull { it.name == v } } ?: defaults.overlayText,
            wakeScreenOn = p[Keys.wakeScreenOn] ?: defaults.wakeScreenOn,
            speakerEnd = p[Keys.speakerEnd] ?: defaults.speakerEnd,
            sttEngine = p[Keys.sttEngine]?.let { if (it == "OPENAI_CLOUD") SttEngine.CLOUD else runCatching { SttEngine.valueOf(it) }.getOrNull() } ?: defaults.sttEngine,
            sttCloud = p[Keys.sttCloud]?.let { runCatching { SttCloud.valueOf(it) }.getOrNull() } ?: defaults.sttCloud,
            sttModel = p[Keys.sttModel] ?: defaults.sttModel,
            extraLanguages = p[Keys.extraLanguages]?.split(',')?.filter { it.isNotBlank() } ?: defaults.extraLanguages,
            language = p[Keys.language] ?: defaults.language,
            ttsVoice = p[Keys.ttsVoice] ?: defaults.ttsVoice,
            ttsEngine = p[Keys.ttsEngine]?.let { runCatching { TtsEngine.valueOf(it) }.getOrNull() } ?: defaults.ttsEngine,
            phononVoices = p[Keys.phononVoices]?.split(';')?.mapNotNull { pair -> pair.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] } }?.toMap() ?: defaults.phononVoices,
            ttsCloud = p[Keys.ttsCloud]?.let { runCatching { TtsCloud.valueOf(it) }.getOrNull() } ?: defaults.ttsCloud,
            ttsModel = p[Keys.ttsModel] ?: defaults.ttsModel,
            ttsCloudVoice = p[Keys.ttsCloudVoice] ?: defaults.ttsCloudVoice,
            speechRate = p[Keys.speechRate] ?: defaults.speechRate,
            silenceMillis = p[Keys.silenceMillis] ?: defaults.silenceMillis,
            levelVoice = p[Keys.levelVoice] ?: defaults.levelVoice,
            labsAudio = p[Keys.labsAudio] ?: defaults.labsAudio,
            reduceNoise = p[Keys.reduceNoise] ?: defaults.reduceNoise,
            buttonFollowUp = p[Keys.buttonFollowUp] ?: defaults.buttonFollowUp,
            labsCommands = p[Keys.labsCommands] ?: defaults.labsCommands,
            labsLogs = p[Keys.labsLogs] ?: defaults.labsLogs,
            followUpSeconds = p[Keys.followUpSeconds] ?: defaults.followUpSeconds,
            spokenReplies = p[Keys.spokenReplies] ?: defaults.spokenReplies,
            holdPhrases = p[Keys.holdPhrases]?.split('\n')?.filter { it.isNotBlank() },
            holdSeconds = p[Keys.holdSeconds] ?: defaults.holdSeconds,
            earcons = p[Keys.earcons] ?: defaults.earcons,
            earconVolume = p[Keys.earconVolume] ?: defaults.earconVolume,
            phoneVolume = p[Keys.phoneVolume] ?: defaults.phoneVolume,
            warmOnWake = p[Keys.warmOnWake] ?: defaults.warmOnWake,
            silenceButtons = p[Keys.silenceButtons]?.mapNotNull { name -> SilenceButton.entries.firstOrNull { it.name == name } }?.toSet() ?: defaults.silenceButtons,
            enterSends = p[Keys.enterSends] ?: defaults.enterSends,
            hideKeyboardOnSend = p[Keys.hideKeyboardOnSend] ?: defaults.hideKeyboardOnSend,
            voiceChatsFirst = p[Keys.voiceChatsFirst] ?: defaults.voiceChatsFirst,
            sttCleanup = p[Keys.sttCleanup] ?: defaults.sttCleanup,
            headerFade = p[Keys.headerFade] ?: defaults.headerFade,
            settingsInHeader = p[Keys.settingsInHeader] ?: defaults.settingsInHeader,
            newChatInHeader = p[Keys.newChatInHeader] ?: defaults.newChatInHeader,
            modelInHeader = p[Keys.modelInHeader] ?: defaults.modelInHeader,
            collapsedChatSections = p[Keys.collapsedChatSections] ?: defaults.collapsedChatSections,
            notifyReplies = p[Keys.notifyReplies] ?: defaults.notifyReplies,
            speakAllUpdates = p[Keys.speakAllUpdates] ?: defaults.speakAllUpdates,
            hapticTouch = p[Keys.hapticTouch] ?: defaults.hapticTouch,
            hapticMessages = p[Keys.hapticMessages] ?: defaults.hapticMessages,
            hapticVoice = p[Keys.hapticVoice] ?: defaults.hapticVoice,
            notifyVoiceReplies = p[Keys.notifyVoiceReplies] ?: defaults.notifyVoiceReplies,
            notifyQuestions = p[Keys.notifyQuestions] ?: defaults.notifyQuestions,
            notifyAttention = p[Keys.notifyAttention] ?: defaults.notifyAttention,
            notifyErrors = p[Keys.notifyErrors] ?: defaults.notifyErrors,
            notifyPreview = p[Keys.notifyPreview] ?: defaults.notifyPreview,
            drawerActionsBottom = p[Keys.drawerActionsBottom] ?: defaults.drawerActionsBottom,
            chatListText = p[Keys.chatListText]?.let { v -> TextSize.entries.firstOrNull { it.name == v } } ?: defaults.chatListText,
            chatListPreview = p[Keys.chatListPreview] ?: defaults.chatListPreview,
            messageText = p[Keys.messageText]?.let { v -> TextSize.entries.firstOrNull { it.name == v } } ?: defaults.messageText,
            contextFields = contextFields(p[Keys.contextOff], p[Keys.contextFields]) ?: defaults.contextFields,
            confirmationDisabled = p[Keys.confirmationDisabled] ?: defaults.confirmationDisabled,
            disabledTools = p[Keys.disabledTools] ?: defaults.disabledTools,
            voiceOffTools = p[Keys.voiceOffTools] ?: defaults.voiceOffTools,
            typedOffTools = p[Keys.typedOffTools] ?: defaults.typedOffTools,
            uiAutomationBlocklist = p[Keys.blocklist] ?: defaults.uiAutomationBlocklist,
            relockAfterScreenControl = p[Keys.relock] ?: defaults.relockAfterScreenControl,
        )
    }

    private fun readCredentials(p: Preferences, provider: Provider): Map<Credential, String> {
        val stored = Keys.credentials.mapValues { (_, key) -> SecretStore.decrypt(p[key].orEmpty()) }
        val sttCloud = p[Keys.sttCloud]?.let { runCatching { SttCloud.valueOf(it) }.getOrNull() } ?: AppSettings().sttCloud
        val legacy = listOf(
            Credential.of(provider) to p[Keys.legacyApiKey],
            Credential.of(sttCloud.provider) to p[Keys.legacySttApiKey],
            Credential.GOOGLE_PLACES to p[Keys.legacyGooglePlacesKey],
        ).mapNotNull { (credential, sealed) -> SecretStore.decrypt(sealed.orEmpty()).takeIf { it.isNotBlank() }?.let { credential to it } }
        val merged = stored.filterValues { it.isNotBlank() }.toMutableMap()
        legacy.forEach { (credential, value) -> merged.putIfAbsent(credential, value) }
        return merged
    }

    private fun write(p: MutablePreferences, s: AppSettings) {
        p[Keys.onboarded] = s.onboarded
        p[Keys.agentName] = s.agentName
        p[Keys.provider] = s.provider.name
        p[Keys.baseUrl] = s.baseUrl
        p[Keys.model] = s.model
        p[Keys.agentModel] = s.agentModel
        p[Keys.thinking] = s.thinking
        p[Keys.recentModels] = s.recentModels.joinToString("\n")
        Keys.credentials.forEach { (credential, key) ->
            s.credentials[credential]?.takeIf { it.isNotBlank() }?.let { p[key] = SecretStore.seal(it, p[key]) } ?: run { if (!SecretStore.unreadable(p[key])) p.remove(key) }
        }
        p.remove(Keys.legacyApiKey)
        p.remove(Keys.legacySttApiKey)
        p.remove(Keys.legacyGooglePlacesKey)
        p[Keys.continueConversation] = s.continueConversation
        p[Keys.conversationMinutes] = s.conversationMinutes
        p[Keys.gatewayDeviceKey] = SecretStore.seal(s.gatewayDeviceKey, p[Keys.gatewayDeviceKey])
        p[Keys.gatewayDeviceToken] = SecretStore.seal(s.gatewayDeviceToken, p[Keys.gatewayDeviceToken])
        p[Keys.gatewayPairedUrl] = s.gatewayPairedUrl
        p[Keys.sendContext] = s.sendContext
        p[Keys.sendInstructions] = s.sendInstructions
        p[Keys.instructions] = s.instructions
        p[Keys.unlockTipsShown] = s.unlockTipsShown
        p[Keys.wakeEnabled] = s.wakeEnabled
        p[Keys.wakeThreshold] = s.wakeThreshold
        p[Keys.wakePhrase] = s.wakePhrase
        p[Keys.headsetTrigger] = s.headsetTrigger
        p[Keys.listeningPaused] = s.listeningPaused
        p[Keys.quietHours] = s.quietHours
        p[Keys.quietStart] = s.quietStart
        p[Keys.quietEnd] = s.quietEnd
        p[Keys.notificationTalk] = s.notificationTalk
        p[Keys.wakeOverlay] = s.wakeOverlay
        p[Keys.overlayStyle] = s.overlayStyle.name
        p[Keys.overlayText] = s.overlayText.name
        p[Keys.wakeScreenOn] = s.wakeScreenOn
        p[Keys.speakerEnd] = s.speakerEnd
        p[Keys.sttEngine] = s.sttEngine.name
        p[Keys.sttCloud] = s.sttCloud.name
        p[Keys.sttModel] = s.sttModel
        p[Keys.extraLanguages] = s.extraLanguages.joinToString(",")
        p[Keys.language] = s.language
        p[Keys.ttsVoice] = s.ttsVoice
        p[Keys.ttsEngine] = s.ttsEngine.name
        p[Keys.phononVoices] = s.phononVoices.entries.joinToString(";") { "${it.key}=${it.value}" }
        p[Keys.ttsCloud] = s.ttsCloud.name
        p[Keys.ttsModel] = s.ttsModel
        p[Keys.ttsCloudVoice] = s.ttsCloudVoice
        p[Keys.speechRate] = s.speechRate
        p[Keys.silenceMillis] = s.silenceMillis
        p[Keys.levelVoice] = s.levelVoice
        p[Keys.labsAudio] = s.labsAudio
        p[Keys.reduceNoise] = s.reduceNoise
        p[Keys.buttonFollowUp] = s.buttonFollowUp
        p[Keys.labsCommands] = s.labsCommands
        p[Keys.labsLogs] = s.labsLogs
        p[Keys.followUpSeconds] = s.followUpSeconds
        p[Keys.spokenReplies] = s.spokenReplies
        s.holdPhrases?.let { p[Keys.holdPhrases] = it.joinToString("\n") } ?: p.remove(Keys.holdPhrases)
        p[Keys.holdSeconds] = s.holdSeconds
        p[Keys.earcons] = s.earcons
        p[Keys.silenceButtons] = s.silenceButtons.map { it.name }.toSet()
        p[Keys.enterSends] = s.enterSends
        p[Keys.hideKeyboardOnSend] = s.hideKeyboardOnSend
        p[Keys.voiceChatsFirst] = s.voiceChatsFirst
        p[Keys.sttCleanup] = s.sttCleanup
        p[Keys.headerFade] = s.headerFade
        p[Keys.settingsInHeader] = s.settingsInHeader
        p[Keys.newChatInHeader] = s.newChatInHeader
        p[Keys.modelInHeader] = s.modelInHeader
        p[Keys.collapsedChatSections] = s.collapsedChatSections
        p[Keys.notifyReplies] = s.notifyReplies
        p[Keys.speakAllUpdates] = s.speakAllUpdates
        p[Keys.hapticTouch] = s.hapticTouch
        p[Keys.hapticMessages] = s.hapticMessages
        p[Keys.hapticVoice] = s.hapticVoice
        p[Keys.notifyVoiceReplies] = s.notifyVoiceReplies
        p[Keys.notifyQuestions] = s.notifyQuestions
        p[Keys.notifyAttention] = s.notifyAttention
        p[Keys.notifyErrors] = s.notifyErrors
        p[Keys.notifyPreview] = s.notifyPreview
        p[Keys.drawerActionsBottom] = s.drawerActionsBottom
        p[Keys.chatListText] = s.chatListText.name
        p[Keys.chatListPreview] = s.chatListPreview
        p[Keys.messageText] = s.messageText.name
        p[Keys.earconVolume] = s.earconVolume
        p[Keys.phoneVolume] = s.phoneVolume
        p[Keys.warmOnWake] = s.warmOnWake
        p[Keys.contextFields] = s.contextFields.map { it.name }.toSet()
        p[Keys.contextOff] = (ContextField.entries - s.contextFields).map { it.name }.toSet()
        p[Keys.confirmationDisabled] = s.confirmationDisabled
        p[Keys.disabledTools] = s.disabledTools
        p[Keys.voiceOffTools] = s.voiceOffTools
        p[Keys.typedOffTools] = s.typedOffTools
        p[Keys.blocklist] = s.uiAutomationBlocklist
        p[Keys.relock] = s.relockAfterScreenControl
    }

    private fun fields(names: Set<String>) = names.mapNotNull { runCatching { ContextField.valueOf(it) }.getOrNull() }.toSet()

    private fun contextFields(off: Set<String>?, on: Set<String>?): Set<ContextField>? = when {
        off != null -> ContextField.entries.toSet() - fields(off)
        on != null -> fields(on) + (ContextField.entries - LEGACY_CONTEXT_FIELDS)
        else -> null
    }
}

private val LEGACY_CONTEXT_FIELDS = setOf(ContextField.TIME, ContextField.LOCATION, ContextField.MOTION, ContextField.BATTERY, ContextField.AUDIO, ContextField.SCREEN)
