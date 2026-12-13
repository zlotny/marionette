package dev.marionette.ui.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Badge
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.DataObject
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.PanTool
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.ImeAction
import dev.marionette.ui.components.settingsPanelColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalResources
import dev.marionette.ui.components.SearchHighlight
import dev.marionette.ui.components.SettingsNote
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.marionette.BuildConfig
import dev.marionette.MarionetteApp
import dev.marionette.R
import dev.marionette.ui.agentName
import dev.marionette.access.Access
import dev.marionette.settings.AppSettings
import dev.marionette.settings.Languages
import dev.marionette.settings.SttEngine
import dev.marionette.settings.TtsEngine
import dev.marionette.ui.ActivityRoute
import dev.marionette.ui.access.rememberAccessState
import dev.marionette.ui.components.SettingsGroup
import dev.marionette.ui.components.SettingsIcon
import dev.marionette.ui.components.SettingsRow
import dev.marionette.ui.components.SettingsScaffold
import dev.marionette.ui.components.TextRow
import dev.marionette.voice.VoiceBus

@Composable
fun SettingsScreen(onBack: () -> Unit, onOpen: (Any) -> Unit) {
    val context = LocalContext.current
    val graph = MarionetteApp.graph
    val settings by graph.settings.settings.collectAsStateWithLifecycle()
    val update by MarionetteApp.graph.updates.available.collectAsStateWithLifecycle()
    val voice by VoiceBus.status.collectAsStateWithLifecycle()
    val audioDevices by graph.audioRoutes.devices.collectAsStateWithLifecycle()
    val audioConnected by graph.audioRoutes.connected.collectAsStateWithLifecycle()
    val access = rememberAccessState()
    val accesses = Access.relevant(context, settings)
    val granted = accesses.count(access::isGranted)
    val missingEssential = accesses.any { it.essential && !access.isGranted(it) }
    val toolCount = graph.registry.tools.size
    val enabledTools = graph.registry.tools.count { it.name !in settings.disabledTools }
    val off = stringResource(R.string.state_off)
    val on = stringResource(R.string.state_on)

    var query by rememberSaveable { mutableStateOf("") }
    val resources = LocalResources.current
    val results = remember(query, resources) { SettingsIndex.search(query) { resources.getString(it) } }

    SettingsScaffold(title = stringResource(R.string.settings_title), onBack = onBack) {
        item { SettingsSearchField(query, onQuery = { query = it }) }
        if (query.isNotBlank()) {
            item(key = "results") {
                if (results.isEmpty()) {
                    SettingsNote(stringResource(R.string.settings_search_empty))
                } else {
                    SettingsGroup(null) {
                        results.forEach { entry ->
                            item { i, n ->
                                SettingsRow(
                                    i, n,
                                    headline = stringResource(entry.title),
                                    supporting = entry.path.map { stringResource(it) }.joinToString(" › "),
                                    leading = { SettingsIcon(entry.icon) },
                                    onClick = {
                                        val headline = resources.getString(entry.title)
                                        query = ""
                                        if (entry.path.size > 1 || entry.route == SettingsNavigation.Root) SearchHighlight.show(entry.route::class, headline)
                                        if (entry.route != SettingsNavigation.Root) onOpen(entry.route)
                                    },
                                )
                            }
                        }
                    }
                }
            }
            return@SettingsScaffold
        }
        item(key = "assistant") {
            SettingsGroup(stringResource(R.string.settings_group_assistant)) {
                item { i, n ->
                    TextRow(
                        i, n,
                        headline = stringResource(R.string.settings_agent_name),
                        value = settings.agentName,
                        label = stringResource(R.string.agent_name_label),
                        maxLength = AppSettings.MAX_AGENT_NAME,
                        leading = { SettingsIcon(Icons.Rounded.Badge) },
                        onSave = { name -> if (name.isNotBlank()) updateSettings { it.copy(agentName = name) } },
                    )
                }
                item { i, n ->
                    SettingsRow(
                        i, n,
                        headline = stringResource(R.string.settings_backend),
                        supporting = "${settings.provider.title} · ${settings.model}",
                        leading = { SettingsIcon(Icons.Rounded.Cloud) },
                        onClick = { onOpen(SettingsNavigation.Backend) },
                    )
                }
                item { i, n ->
                    SettingsRow(
                        i, n,
                        headline = stringResource(R.string.settings_instructions),
                        supporting = when {
                            settings.provider.isAgent -> stringResource(R.string.instructions_summary_agent)
                            !settings.sendInstructions -> off
                            settings.instructions.isBlank() -> stringResource(R.string.instructions_summary_default)
                            else -> stringResource(R.string.instructions_summary_custom)
                        },
                        leading = { SettingsIcon(Icons.Rounded.Description) },
                        onClick = { onOpen(SettingsNavigation.Instructions) },
                    )
                }
                item { i, n ->
                    SettingsRow(
                        i, n,
                        headline = stringResource(R.string.settings_context),
                        supporting = stringResource(R.string.settings_context_summary, settings.contextFields.size),
                        leading = { SettingsIcon(Icons.Rounded.DataObject) },
                        onClick = { onOpen(SettingsNavigation.Context) },
                    )
                }
            }
        }
        item(key = "voice") {
            SettingsGroup(stringResource(R.string.settings_group_voice)) {
                item { i, n ->
                    SettingsRow(
                        i, n,
                        headline = stringResource(R.string.settings_wake),
                        supporting = when {
                            !settings.wakeEnabled -> off
                            voice.templateCount == 0 -> stringResource(R.string.wake_not_set)
                            else -> settings.wakePhrase.ifBlank { on }
                        },
                        leading = { SettingsIcon(Icons.Rounded.RecordVoiceOver) },
                        onClick = { onOpen(SettingsNavigation.Wake) },
                    )
                }
                item { i, n ->
                    SettingsRow(
                        i, n,
                        headline = stringResource(R.string.settings_stop_phrases),
                        supporting = voice.stopPhrases.takeIf { it.isNotEmpty() }?.joinToString(" · ") { it.label } ?: stringResource(R.string.wake_not_set),
                        leading = { SettingsIcon(Icons.Rounded.PanTool) },
                        onClick = { onOpen(SettingsNavigation.StopPhrases) },
                    )
                }
                item { i, n ->
                    SettingsRow(
                        i, n,
                        headline = stringResource(R.string.voice_group_recognition),
                        supporting = listOf(
                            if (settings.language.isBlank()) stringResource(R.string.voice_language_system) else Languages.displayName(settings.language),
                            stringResource(
                                when (settings.sttEngine) {
                                    SttEngine.CLOUD -> R.string.voice_engine_cloud
                                    SttEngine.PARAKEET -> R.string.voice_engine_parakeet
                                    SttEngine.ANDROID_ON_DEVICE -> R.string.voice_engine_device
                                    SttEngine.GEMINI -> R.string.voice_engine_gemini
                                },
                            ),
                        ).joinToString(" · "),
                        leading = { SettingsIcon(Icons.Rounded.Translate) },
                        onClick = { onOpen(SettingsNavigation.Recognition) },
                    )
                }
                item { i, n ->
                    SettingsRow(
                        i, n,
                        headline = stringResource(R.string.voice_group_speech),
                        supporting = listOf(
                            when (settings.ttsEngine) {
                                TtsEngine.CLOUD -> settings.ttsCloud.title
                                TtsEngine.PHONON -> "Phonon"
                                TtsEngine.SYSTEM -> stringResource(R.string.voice_speech_system)
                            },
                            "%.1f×".format(settings.speechRate),
                        ).joinToString(" · "),
                        leading = { SettingsIcon(Icons.Rounded.GraphicEq) },
                        onClick = { onOpen(SettingsNavigation.Speech) },
                    )
                }
                item { i, n ->
                    SettingsRow(
                        i, n,
                        headline = stringResource(R.string.audio_devices_title),
                        supporting = audioDevices.firstOrNull { it.enabled && it.id in audioConnected }?.let { deviceName(it) } ?: stringResource(R.string.audio_devices_phone),
                        leading = { SettingsIcon(Icons.Rounded.Headphones) },
                        onClick = { onOpen(SettingsNavigation.AudioDevices) },
                    )
                }
                item { i, n ->
                    SettingsRow(
                        i, n,
                        headline = stringResource(R.string.voice_group_conversation),
                        supporting = stringResource(
                            R.string.settings_conversation_summary,
                            if (settings.followUpSeconds == 0) off else stringResource(R.string.unit_s, settings.followUpSeconds),
                            if (settings.earcons) stringResource(R.string.voice_earcons) else off,
                        ),
                        leading = { SettingsIcon(Icons.Rounded.Forum) },
                        onClick = { onOpen(SettingsNavigation.Conversation) },
                    )
                }
            }
        }
        item(key = "phone") {
            SettingsGroup(stringResource(R.string.settings_group_phone)) {
                item { i, n ->
                    SettingsRow(
                        i, n,
                        headline = stringResource(R.string.settings_tools),
                        supporting = stringResource(R.string.settings_tools_summary, enabledTools, toolCount),
                        leading = { SettingsIcon(Icons.Rounded.Build) },
                        onClick = { onOpen(SettingsNavigation.Tools) },
                    )
                }
                item { i, n ->
                    SettingsRow(
                        i, n,
                        headline = stringResource(R.string.settings_permissions),
                        supporting = if (granted == accesses.size) {
                            stringResource(R.string.permissions_summary_all)
                        } else {
                            stringResource(R.string.permissions_summary_missing, granted, accesses.size)
                        },
                        leading = {
                            if (missingEssential) {
                                SettingsIcon(Icons.Rounded.Shield, MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer)
                            } else {
                                SettingsIcon(Icons.Rounded.Shield)
                            }
                        },
                        onClick = { onOpen(SettingsNavigation.Permissions) },
                    )
                }
                item { i, n ->
                    SettingsRow(
                        i, n,
                        headline = stringResource(R.string.settings_screen_control),
                        supporting = if (access.isGranted(Access.SCREEN_CONTROL)) on else off,
                        leading = { SettingsIcon(Icons.Rounded.TouchApp) },
                        onClick = { onOpen(SettingsNavigation.ScreenControl) },
                    )
                }
            }
        }
        item(key = "app") {
            SettingsGroup(stringResource(R.string.settings_group_app)) {
                item { i, n ->
                    SettingsRow(
                        i, n,
                        headline = stringResource(R.string.appearance_title),
                        supporting = stringResource(R.string.appearance_summary),
                        leading = { SettingsIcon(Icons.Rounded.Palette) },
                        onClick = { onOpen(SettingsNavigation.Appearance) },
                    )
                }
                item { i, n ->
                    SettingsRow(
                        i, n,
                        headline = stringResource(R.string.notifications_title),
                        supporting = listOfNotNull(
                            stringResource(R.string.notify_replies).takeIf { settings.notifyReplies },
                            stringResource(R.string.notify_questions).takeIf { settings.notifyQuestions },
                            stringResource(R.string.notify_attention).takeIf { settings.notifyAttention },
                        ).joinToString(" · ").ifBlank { off },
                        leading = { SettingsIcon(Icons.Rounded.Notifications) },
                        onClick = { onOpen(SettingsNavigation.Notifications) },
                    )
                }
                item { i, n ->
                    SettingsRow(
                        i, n,
                        headline = stringResource(R.string.settings_credentials),
                        supporting = pluralStringResource(R.plurals.settings_credentials_summary, settings.credentials.size, settings.credentials.size),
                        leading = { SettingsIcon(Icons.Rounded.Key) },
                        onClick = { onOpen(SettingsNavigation.Credentials) },
                    )
                }
                item { i, n ->
                    SettingsRow(
                        i, n,
                        headline = stringResource(R.string.activity_title),
                        supporting = stringResource(R.string.settings_activity_summary, agentName()),
                        leading = { SettingsIcon(Icons.Rounded.History) },
                        onClick = { onOpen(ActivityRoute) },
                    )
                }
                item { i, n ->
                    SettingsRow(
                        i, n,
                        headline = stringResource(R.string.labs_title),
                        supporting = if (settings.labsAudio || settings.labsCommands || settings.labsLogs) stringResource(R.string.labs_recording) else stringResource(R.string.labs_summary_off),
                        leading = { SettingsIcon(Icons.Rounded.Science) },
                        onClick = { onOpen(SettingsNavigation.Labs) },
                    )
                }
                item { i, n ->
                    SettingsRow(
                        i, n,
                        headline = stringResource(R.string.settings_about),
                        supporting = update?.let { stringResource(R.string.about_update_available, it.version) } ?: stringResource(R.string.settings_about_summary, BuildConfig.VERSION_NAME),
                        leading = { SettingsIcon(Icons.Rounded.Info) },
                        onClick = { onOpen(SettingsNavigation.About) },
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsSearchField(query: String, onQuery: (String) -> Unit) {
    TextField(
        value = query,
        onValueChange = onQuery,
        placeholder = { Text(stringResource(R.string.settings_search_hint)) },
        leadingIcon = { Icon(Icons.Rounded.Search, null) },
        trailingIcon = {
            androidx.compose.animation.AnimatedVisibility(query.isNotEmpty(), enter = androidx.compose.animation.scaleIn() + androidx.compose.animation.fadeIn(), exit = androidx.compose.animation.scaleOut() + androidx.compose.animation.fadeOut()) {
                IconButton(onClick = { onQuery("") }) { Icon(Icons.Rounded.Close, stringResource(R.string.settings_search_clear)) }
            }
        },
        singleLine = true,
        shape = CircleShape,
        colors = TextFieldDefaults.colors(
            focusedContainerColor = settingsPanelColor(),
            unfocusedContainerColor = settingsPanelColor(),
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
        ),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        modifier = Modifier.fillMaxWidth(),
    )
}
