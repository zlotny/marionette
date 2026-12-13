package dev.marionette.ui.settings

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Alignment
import kotlinx.coroutines.launch
import dev.marionette.voice.Earcons
import dev.marionette.voice.Earcon
import dev.marionette.audio.VolumeOverride
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.KeyboardReturn
import dev.marionette.settings.SilenceButton
import dev.marionette.voice.stt.GeminiOnDevice
import dev.marionette.voice.stt.OnDeviceState
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.KeyboardHide
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.HourglassTop
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.marionette.MarionetteApp
import dev.marionette.R
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Cloud
import dev.marionette.ui.agentName
import dev.marionette.settings.Credential
import dev.marionette.settings.Languages
import dev.marionette.settings.SttCloud
import dev.marionette.settings.SttEngine
import dev.marionette.voice.SpeechSource
import dev.marionette.voice.PhononVoice
import dev.marionette.ui.voice.localizedString
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import dev.marionette.voice.phonon.Phonon
import dev.marionette.voice.stt.Parakeet
import dev.marionette.core.ModelDownload
import dev.marionette.core.ModelState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import dev.marionette.settings.TtsCloud
import dev.marionette.settings.TtsEngine
import dev.marionette.voice.CloudSpeech
import dev.marionette.voice.CloudVoice
import dev.marionette.voice.SpeechModel
import dev.marionette.voice.Accuracy
import dev.marionette.voice.ModelTag
import dev.marionette.voice.SttBenchmark
import dev.marionette.voice.TtsBenchmark
import dev.marionette.voice.VoiceModelCatalog
import dev.marionette.ui.components.ChoiceDetail
import dev.marionette.ui.components.formatSeconds
import dev.marionette.ui.components.formatUsd
import dev.marionette.ui.components.ChoiceRow
import dev.marionette.ui.components.MultiChoiceRow
import dev.marionette.ui.components.RadioCardRow
import dev.marionette.ui.components.SettingsGroup
import dev.marionette.ui.components.SettingsIcon
import dev.marionette.ui.components.SettingsNote
import dev.marionette.ui.components.SettingsRow
import dev.marionette.ui.components.SettingsScaffold
import dev.marionette.ui.components.SliderRow
import dev.marionette.ui.components.SwitchRow
import dev.marionette.ui.voice.VoiceTestButton
import dev.marionette.ui.voice.languageOptions
import dev.marionette.ui.voice.rememberSpeaker
import kotlin.math.roundToInt

@Composable
fun RecognitionScreen(onBack: () -> Unit) {
    val settings by MarionetteApp.graph.settings.settings.collectAsStateWithLifecycle()
    val parakeet by Parakeet.state.collectAsStateWithLifecycle()
    val gemini by GeminiOnDevice.speech.collectAsStateWithLifecycle()
    val nano by GeminiOnDevice.cleanup.collectAsStateWithLifecycle()
    LaunchedEffect(settings.language) { GeminiOnDevice.refresh(settings.language) }

    SettingsScaffold(title = stringResource(R.string.voice_group_recognition), onBack = onBack) {
        item {
            SettingsGroup(stringResource(R.string.voice_engine)) {
                item { i, n ->
                    RadioCardRow(
                        i, n,
                        headline = stringResource(R.string.voice_engine_device),
                        supporting = stringResource(R.string.voice_engine_device_body),
                        selected = settings.sttEngine == SttEngine.ANDROID_ON_DEVICE,
                        onClick = { updateSettings { it.copy(sttEngine = SttEngine.ANDROID_ON_DEVICE) } },
                    )
                }
                item { i, n ->
                    RadioCardRow(
                        i, n,
                        headline = stringResource(R.string.voice_engine_parakeet),
                        supporting = stringResource(R.string.voice_engine_parakeet_body),
                        selected = settings.sttEngine == SttEngine.PARAKEET,
                        onClick = {
                            updateSettings { it.copy(sttEngine = SttEngine.PARAKEET) }
                            if (parakeet == ModelState.Missing) Parakeet.model.download()
                        },
                    )
                }
                if (gemini != OnDeviceState.UNAVAILABLE) item { i, n ->
                    RadioCardRow(
                        i, n,
                        headline = stringResource(R.string.voice_engine_gemini),
                        supporting = stringResource(R.string.voice_engine_gemini_body) + "\n" + onDeviceLabel(gemini),
                        selected = settings.sttEngine == SttEngine.GEMINI,
                        onClick = {
                            updateSettings { it.copy(sttEngine = SttEngine.GEMINI) }
                            if (gemini == OnDeviceState.DOWNLOADABLE) GeminiOnDevice.downloadSpeech(settings.language)
                        },
                    )
                }
                item { i, n ->
                    RadioCardRow(
                        i, n,
                        headline = stringResource(R.string.voice_engine_cloud),
                        supporting = stringResource(R.string.voice_engine_cloud_body),
                        selected = settings.sttEngine == SttEngine.CLOUD,
                        onClick = { updateSettings { it.copy(sttEngine = SttEngine.CLOUD) } },
                    )
                }
            }
        }
        if (settings.sttEngine == SttEngine.PARAKEET) {
            item {
                SettingsGroup(stringResource(R.string.voice_parakeet_model)) {
                    item { i, n -> ModelRow(i, n, stringResource(R.string.voice_parakeet_title), Parakeet.model, parakeet, Parakeet::delete) }
                }
            }
            item { SettingsNote(stringResource(R.string.voice_parakeet_note)) }
        }
        if (settings.sttEngine == SttEngine.CLOUD) {
            item {
                SettingsGroup(stringResource(R.string.voice_group_cloud)) {
                    item { i, n ->
                        ChoiceRow(
                            i, n,
                            headline = stringResource(R.string.voice_cloud_service),
                            leading = { SettingsIcon(Icons.Rounded.Cloud) },
                            options = SttCloud.entries.map { it to it.title },
                            selected = settings.sttCloud,
                            onSelect = { cloud -> updateSettings { it.copy(sttCloud = cloud, sttModel = "") } },
                        )
                    }
                    item { i, n ->
                        ChoiceRow(
                            i, n,
                            headline = stringResource(R.string.voice_cloud_model),
                            leading = { SettingsIcon(Icons.Rounded.Memory) },
                            options = settings.sttCloud.models.map { it to it },
                            selected = settings.sttModel.takeIf { it in settings.sttCloud.models } ?: settings.sttCloud.models.first(),
                            onSelect = { model -> updateSettings { it.copy(sttModel = model) } },
                            describe = { model -> VoiceModelCatalog.stt(model)?.let { sttDetail(it) } },
                        )
                    }
                    item { i, n ->
                        CredentialRow(i, n, Credential.of(settings.sttCloud.provider), headline = stringResource(R.string.voice_cloud_key, settings.sttCloud.title))
                    }
                }
            }
            item { SettingsNote(stringResource(R.string.voice_stt_models_note)) }
        }
        item {
            SettingsGroup(stringResource(R.string.voice_group_language)) {
                item { i, n ->
                    val main = stringResource(R.string.voice_language_main)
                    MultiChoiceRow(
                        i, n,
                        headline = stringResource(R.string.voice_languages),
                        options = languageOptions().filter { (tag, _) -> tag.isNotBlank() },
                        selected = listOfNotNull(settings.language.ifBlank { null }) + settings.extraLanguages,
                        onChange = { tags ->
                            updateSettings {
                                val language = tags.firstOrNull().orEmpty()
                                it.copy(language = language, extraLanguages = tags.drop(1), ttsVoice = if (language == it.language) it.ttsVoice else "")
                            }
                        },
                        none = stringResource(R.string.voice_language_system),
                        leading = { SettingsIcon(Icons.Rounded.Translate) },
                        label = { index, name -> if (index == 0) main.format(name) else name },
                    )
                }
            }
        }
        item { SettingsNote(stringResource(R.string.voice_languages_note)) }
        if (nano != OnDeviceState.UNAVAILABLE) {
            item {
                SettingsGroup(null) {
                    item { i, n ->
                        SwitchRow(
                            i, n,
                            headline = stringResource(R.string.voice_cleanup),
                            supporting = stringResource(R.string.voice_cleanup_body) + "\n" + onDeviceLabel(nano),
                            checked = settings.sttCleanup,
                            leading = { SettingsIcon(Icons.Rounded.AutoFixHigh) },
                            onCheckedChange = { on ->
                                updateSettings { it.copy(sttCleanup = on) }
                                if (on && nano == OnDeviceState.DOWNLOADABLE) GeminiOnDevice.downloadCleanup(settings.language)
                            },
                        )
                    }
                }
            }
        }
        item {
            SettingsGroup(null) {
                item { i, n ->
                    SwitchRow(
                        i, n,
                        headline = stringResource(R.string.voice_level),
                        supporting = stringResource(R.string.voice_level_body),
                        checked = settings.levelVoice,
                        leading = { SettingsIcon(Icons.Rounded.GraphicEq) },
                        onCheckedChange = { on -> updateSettings { it.copy(levelVoice = on) } },
                    )
                }
            }
        }
    }
}

@Composable
private fun onDeviceLabel(state: OnDeviceState): String = stringResource(
    when (state) {
        OnDeviceState.CHECKING -> R.string.on_device_checking
        OnDeviceState.UNAVAILABLE -> R.string.on_device_unavailable
        OnDeviceState.DOWNLOADABLE -> R.string.on_device_downloadable
        OnDeviceState.DOWNLOADING -> R.string.on_device_downloading
        OnDeviceState.AVAILABLE -> R.string.on_device_ready
    },
)

@Composable
fun ModelRow(index: Int, count: Int, title: String, model: ModelDownload, state: ModelState, onDelete: () -> Unit) {
    val size = megabytes(model.totalBytes)
    SettingsRow(
        index, count,
        headline = title,
        supporting = when (state) {
            ModelState.Missing -> stringResource(R.string.model_missing, size)
            is ModelState.Downloading -> stringResource(R.string.model_downloading, megabytes(state.bytes), size)
            ModelState.Ready -> stringResource(R.string.model_ready, size)
            is ModelState.Failed -> stringResource(R.string.model_failed, state.message)
        },
        leading = { SettingsIcon(Icons.Rounded.Memory) },
        trailing = {
            when (state) {
                ModelState.Missing, is ModelState.Failed -> TextButton(onClick = model::download) { Text(stringResource(R.string.model_download)) }
                is ModelState.Downloading -> Row(verticalAlignment = Alignment.CenterVertically) {
                    val fraction by animateFloatAsState((state.bytes.toFloat() / model.totalBytes.coerceAtLeast(1)).coerceIn(0f, 1f), label = "download")
                    CircularProgressIndicator(progress = { fraction }, modifier = Modifier.size(24.dp), strokeWidth = 3.dp)
                    TextButton(onClick = model::cancel) { Text(stringResource(R.string.model_cancel)) }
                }
                ModelState.Ready -> TextButton(onClick = onDelete) { Text(stringResource(R.string.model_delete)) }
            }
        },
    )
}

private fun megabytes(bytes: Long): Long = bytes / 1_000_000

@Composable
fun SpeechScreen(onBack: () -> Unit) {
    val settings by MarionetteApp.graph.settings.settings.collectAsStateWithLifecycle()
    val speaker = rememberSpeaker()
    var voices by remember { mutableStateOf(emptyList<Pair<String, String>>()) }
    var rate by remember { mutableFloatStateOf(settings.speechRate) }
    val defaultVoice = stringResource(R.string.voice_default)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val agentNameValue = agentName()
    var preview by remember { mutableStateOf<Pair<String, String>?>(null) }
    val phonon by Phonon.state.collectAsStateWithLifecycle()
    val catalog = remember(phonon) { Phonon.catalog() }

    LaunchedEffect(settings.language) {
        val locale = Languages.locale(settings.language)
        voices = speaker.voices()
            .filter { it.locale.language == locale.language && (locale.country.isEmpty() || it.locale.country == locale.country) }
            .map { it.name to voiceLabel(it.name, it.locale.toLanguageTag()) }
    }

    var models by remember { mutableStateOf(emptyList<SpeechModel>()) }
    LaunchedEffect(settings.ttsCloud, settings.ttsEngine) {
        if (settings.ttsEngine == TtsEngine.CLOUD) {
            models = settings.ttsCloud.models.map { SpeechModel(it, it, settings.ttsCloud.voices) }
            runCatching { CloudSpeech.models(settings.ttsCloud) }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { models = it }
        }
    }
    val cloud = settings.ttsCloud
    val model = settings.ttsModel.ifBlank { cloud.defaultModel }
    val modelVoices = models.firstOrNull { it.id == model }?.voices.orEmpty()
    val english = Languages.locale(settings.language).language == "en"
    val modelOptions = (models.map { it.id to it.name } + (model to model)).distinctBy { it.first }
        .sortedBy { (id, _) -> VoiceModelCatalog.tts(id)?.firstAudioSeconds ?: Double.MAX_VALUE }
    val livePrices = models.associate { it.id to it.usdPerHour }

    SettingsScaffold(title = stringResource(R.string.voice_group_speech), onBack = onBack) {
        item {
            SettingsGroup(stringResource(R.string.voice_speech_engine)) {
                item { i, n ->
                    RadioCardRow(
                        i, n,
                        headline = stringResource(R.string.voice_speech_system),
                        supporting = stringResource(R.string.voice_speech_system_body),
                        selected = settings.ttsEngine == TtsEngine.SYSTEM,
                        onClick = { updateSettings { it.copy(ttsEngine = TtsEngine.SYSTEM) } },
                    )
                }
                item { i, n ->
                    RadioCardRow(
                        i, n,
                        headline = stringResource(R.string.voice_speech_cloud),
                        supporting = stringResource(R.string.voice_speech_cloud_body),
                        selected = settings.ttsEngine == TtsEngine.CLOUD,
                        onClick = { updateSettings { it.copy(ttsEngine = TtsEngine.CLOUD) } },
                    )
                }
                item { i, n ->
                    RadioCardRow(
                        i, n,
                        headline = stringResource(R.string.voice_speech_phonon),
                        supporting = stringResource(R.string.voice_speech_phonon_body),
                        selected = settings.ttsEngine == TtsEngine.PHONON,
                        onClick = {
                            updateSettings { it.copy(ttsEngine = TtsEngine.PHONON) }
                            if (phonon == ModelState.Missing) Phonon.model.download()
                        },
                    )
                }
            }
        }
        item {
            SettingsGroup(null) {
                if (settings.ttsEngine == TtsEngine.CLOUD) {
                    item { i, n ->
                        ChoiceRow(
                            i, n,
                            headline = stringResource(R.string.voice_cloud_service),
                            leading = { SettingsIcon(Icons.Rounded.Cloud) },
                            options = TtsCloud.entries.map { it to it.title },
                            selected = cloud,
                            onSelect = { choice -> updateSettings { it.copy(ttsCloud = choice, ttsModel = "", ttsCloudVoice = "") } },
                        )
                    }
                    item { i, n ->
                        ChoiceRow(
                            i, n,
                            headline = stringResource(R.string.voice_cloud_model),
                            leading = { SettingsIcon(Icons.Rounded.Memory) },
                            options = modelOptions,
                            selected = model,
                            describe = { id -> ttsDetail(VoiceModelCatalog.tts(id), livePrices[id], english) },
                            onSelect = { id ->
                                val first = models.firstOrNull { it.id == id }?.voices?.firstOrNull().orEmpty()
                                updateSettings { it.copy(ttsModel = id, ttsCloudVoice = if (id == cloud.defaultModel) cloud.defaultVoice else first) }
                            },
                        )
                    }
                    item { i, n ->
                        val selectedVoice = settings.ttsCloudVoice.ifBlank { if (model == cloud.defaultModel) cloud.defaultVoice else "" }
                        ChoiceRow(
                            i, n,
                            headline = stringResource(R.string.voice_voice),
                            options = (listOf("" to defaultVoice) + modelVoices.map { it to it } + listOfNotNull(selectedVoice.takeIf { it.isNotBlank() }?.let { it to it }))
                                .distinctBy { it.first },
                            selected = selectedVoice,
                            onSelect = { name -> updateSettings { it.copy(ttsCloudVoice = name) } },
                            leading = { SettingsIcon(Icons.Rounded.RecordVoiceOver) },
                        )
                    }
                    item { i, n ->
                        CredentialRow(i, n, Credential.of(cloud.provider), headline = stringResource(R.string.voice_cloud_key, cloud.title))
                    }
                } else if (settings.ttsEngine == TtsEngine.PHONON) {
                    val agent = agentNameValue
                    item { i, n -> ModelRow(i, n, stringResource(R.string.voice_phonon_title), Phonon.model, phonon, Phonon::delete) }
                    val languages = ((listOf(settings.language) + settings.extraLanguages).map { Phonon.language(it) } + catalog.map { it.language }).distinct()
                    languages.forEach { lang ->
                        item { i, n ->
                            ChoiceRow(
                                i, n,
                                headline = stringResource(R.string.voice_phonon_voice, Languages.locale(lang).displayLanguage),
                                options = listOf("" to defaultVoice) + catalog.filter { it.language == lang }.map { it.name to it.name },
                                selected = settings.phononVoices[lang].orEmpty(),
                                describe = { name -> catalog.firstOrNull { it.name == name }?.let { ChoiceDetail(it.description) } },
                                onSelect = { name -> updateSettings { it.copy(phononVoices = if (name.isEmpty()) it.phononVoices - lang else it.phononVoices + (lang to name)) } },
                                leading = { SettingsIcon(Icons.Rounded.RecordVoiceOver) },
                                trailing = { name ->
                                    val playing = preview == lang to name
                                    IconButton(onClick = {
                                        speaker.stop()
                                        if (playing) {
                                            preview = null
                                        } else {
                                            preview = lang to name
                                            scope.launch {
                                                val route = MarionetteApp.graph.audioRoutes.route()
                                                try {
                                                    speaker.speak(
                                                        localizedString(context, lang, R.string.voice_test_phrase, agent), lang, "", rate,
                                                        PhononVoice(mapOf(lang to name), name), route,
                                                        gain = route.speechGain(settings.phoneVolume),
                                                    )
                                                } finally {
                                                    if (preview == lang to name) preview = null
                                                }
                                            }
                                        }
                                    }) {
                                        Crossfade(playing, label = "preview") { on -> Icon(if (on) Icons.Rounded.Stop else Icons.Rounded.PlayArrow, stringResource(if (on) R.string.voice_preview_stop else R.string.voice_preview_play)) }
                                    }
                                },
                            )
                        }
                    }
                } else {
                    item { i, n ->
                        ChoiceRow(
                            i, n,
                            headline = stringResource(R.string.voice_voice),
                            options = listOf("" to defaultVoice) + voices,
                            selected = settings.ttsVoice.takeIf { name -> voices.any { it.first == name } }.orEmpty(),
                            onSelect = { name -> updateSettings { it.copy(ttsVoice = name) } },
                            leading = { SettingsIcon(Icons.Rounded.RecordVoiceOver) },
                        )
                    }
                }
                item { i, n ->
                    SliderRow(
                        i, n,
                        headline = stringResource(R.string.voice_rate),
                        valueLabel = "%.1f×".format(rate),
                        value = rate,
                        valueRange = 0.5f..2f,
                        steps = 14,
                        onValueChange = { rate = it },
                        onValueChangeFinished = { updateSettings { it.copy(speechRate = rate) } },
                    )
                }
            }
        }
        if (settings.ttsEngine == TtsEngine.PHONON) {
            item { SettingsNote(stringResource(R.string.voice_phonon_note)) }
        }
        if (settings.ttsEngine == TtsEngine.CLOUD) {
            item {
                SettingsNote(
                    stringResource(if (settings.ttsKey.isBlank()) R.string.voice_speech_cloud_needs_key else R.string.voice_speech_cloud_note, cloud.title),
                )
            }
            item { SettingsNote(stringResource(R.string.voice_tts_models_note)) }
        }
        item {
            VoiceTestButton(settings.language, settings.ttsVoice, rate, Modifier.fillMaxWidth(), cloud = SpeechSource.from(settings.copy(speechRate = rate)))
        }
    }
}

@Composable
fun ConversationScreen(onBack: () -> Unit, onOpenHoldPhrases: () -> Unit) {
    val settings by MarionetteApp.graph.settings.settings.collectAsStateWithLifecycle()
    var silence by remember { mutableFloatStateOf(settings.silenceMillis.toFloat()) }
    var followUp by remember { mutableFloatStateOf(settings.followUpSeconds.toFloat()) }
    val holdCount = settings.holdPhrases?.size ?: stringArrayResource(R.array.voice_hold_phrases).size

    SettingsScaffold(title = stringResource(R.string.voice_group_conversation), onBack = onBack) {
        item {
            SettingsGroup(null) {
                item { i, n ->
                    SliderRow(
                        i, n,
                        headline = stringResource(R.string.voice_silence),
                        supporting = stringResource(R.string.voice_silence_body, agentName()),
                        valueLabel = stringResource(R.string.unit_s_decimal, silence.roundToInt() / 1000f),
                        value = silence,
                        valueRange = 400f..1500f,
                        steps = 10,
                        onValueChange = { silence = it },
                        onValueChangeFinished = { updateSettings { it.copy(silenceMillis = silence.roundToInt()) } },
                    )
                }
                item { i, n ->
                    SliderRow(
                        i, n,
                        headline = stringResource(R.string.voice_follow_up),
                        supporting = stringResource(R.string.voice_follow_up_body),
                        valueLabel = if (followUp.roundToInt() == 0) stringResource(R.string.state_off) else stringResource(R.string.unit_s, followUp.roundToInt()),
                        value = followUp,
                        valueRange = 0f..15f,
                        steps = 14,
                        onValueChange = { followUp = it },
                        onValueChangeFinished = { updateSettings { it.copy(followUpSeconds = followUp.roundToInt()) } },
                    )
                }
                item { i, n ->
                    SettingsRow(
                        i, n,
                        headline = stringResource(R.string.voice_hold_title),
                        supporting = holdCount.let { count ->
                            if (count == 0) {
                                stringResource(R.string.voice_hold_off)
                            } else {
                                pluralStringResource(R.plurals.voice_hold_summary, count, count) + " · " + stringResource(R.string.voice_hold_after, settings.holdSeconds)
                            }
                        },
                        leading = { SettingsIcon(Icons.Rounded.HourglassTop) },
                        onClick = onOpenHoldPhrases,
                    )
                }
                item { i, n ->
                    SwitchRow(
                        i, n,
                        headline = stringResource(R.string.voice_spoken_replies),
                        supporting = stringResource(R.string.voice_spoken_replies_body),
                        checked = settings.spokenReplies,
                        leading = { SettingsIcon(Icons.Rounded.RecordVoiceOver) },
                        onCheckedChange = { on -> updateSettings { it.copy(spokenReplies = on) } },
                    )
                }
                item { i, n ->
                    SwitchRow(
                        i, n,
                        headline = stringResource(R.string.voice_earcons),
                        supporting = stringResource(R.string.voice_earcons_body, agentName()),
                        checked = settings.earcons,
                        leading = { SettingsIcon(Icons.Rounded.MusicNote) },
                        onCheckedChange = { on -> updateSettings { it.copy(earcons = on) } },
                    )
                }
                if (settings.earcons) item { i, n -> EarconVolumeRow(i, n, settings.earconVolume, settings.phoneVolume) }
                item { i, n ->
                    SwitchRow(
                        i, n,
                        headline = stringResource(R.string.voice_warm_up),
                        supporting = stringResource(R.string.voice_warm_up_body),
                        checked = settings.warmOnWake,
                        leading = { SettingsIcon(Icons.Rounded.Bolt) },
                        onCheckedChange = { on -> updateSettings { it.copy(warmOnWake = on) } },
                    )
                }
            }
        }
        item {
            SettingsGroup(stringResource(R.string.voice_silence_buttons)) {
                listOf(
                    Triple(SilenceButton.POWER, R.string.voice_silence_power, Icons.Rounded.PowerSettingsNew),
                    Triple(SilenceButton.VOLUME_UP, R.string.voice_silence_volume_up, Icons.AutoMirrored.Rounded.VolumeUp),
                    Triple(SilenceButton.VOLUME_DOWN, R.string.voice_silence_volume_down, Icons.AutoMirrored.Rounded.VolumeDown),
                ).forEachIndexed { index, (button, label, icon) ->
                    item { i, n ->
                        SwitchRow(
                            i, n,
                            headline = stringResource(label),
                            supporting = if (index == 0) stringResource(R.string.voice_silence_buttons_body, agentName()) else null,
                            checked = button in settings.silenceButtons,
                            leading = { SettingsIcon(icon) },
                            onCheckedChange = { on -> updateSettings { it.copy(silenceButtons = if (on) it.silenceButtons + button else it.silenceButtons - button) } },
                        )
                    }
                }
            }
        }
        item { SettingsNote(stringResource(R.string.voice_silence_volume_note)) }
        item {
            SettingsGroup(null) {
                item { i, n ->
                    SwitchRow(
                        i, n,
                        headline = stringResource(R.string.settings_enter_sends),
                        supporting = stringResource(R.string.settings_enter_sends_body),
                        checked = settings.enterSends,
                        leading = { SettingsIcon(Icons.AutoMirrored.Rounded.KeyboardReturn) },
                        onCheckedChange = { on -> updateSettings { it.copy(enterSends = on) } },
                    )
                }
                item { i, n ->
                    SwitchRow(
                        i, n,
                        headline = stringResource(R.string.settings_hide_keyboard),
                        supporting = stringResource(R.string.settings_hide_keyboard_body),
                        checked = settings.hideKeyboardOnSend,
                        leading = { SettingsIcon(Icons.Rounded.KeyboardHide) },
                        onCheckedChange = { on -> updateSettings { it.copy(hideKeyboardOnSend = on) } },
                    )
                }
            }
        }
    }
}

@Composable
private fun sttDetail(benchmark: SttBenchmark): ChoiceDetail {
    val accuracy = when (benchmark.accuracy) {
        Accuracy.EXCELLENT -> stringResource(R.string.voice_accuracy_excellent)
        Accuracy.GOOD -> stringResource(R.string.voice_accuracy_good)
        Accuracy.FAIR -> stringResource(R.string.voice_accuracy_fair)
        Accuracy.POOR -> stringResource(R.string.voice_accuracy_poor)
    }
    val text = listOf(
        accuracy,
        stringResource(R.string.voice_seconds, formatSeconds(benchmark.latencySeconds)),
        stringResource(R.string.voice_cost_hour, formatUsd(benchmark.usdPerHour)),
    ).joinToString(" · ")
    return ChoiceDetail(text, tagLabels(benchmark.tags))
}

@Composable
private fun ttsDetail(benchmark: TtsBenchmark?, liveUsdPerHour: Double?, english: Boolean): ChoiceDetail? {
    val cost = liveUsdPerHour ?: benchmark?.usdPerHour
    val parts = listOfNotNull(
        benchmark?.let { stringResource(R.string.voice_first_audio, formatSeconds(it.firstAudioSeconds)) },
        cost?.let { stringResource(R.string.voice_cost_hour, formatUsd(it)) },
        stringResource(R.string.voice_english_only).takeIf { benchmark?.englishOnly == true && !english },
    )
    if (parts.isEmpty()) return null
    return ChoiceDetail(parts.joinToString(" · "), tagLabels(benchmark?.allTags.orEmpty()))
}

@Composable
private fun tagLabels(tags: Set<ModelTag>): String? = ModelTag.entries.filter { it in tags }.map { tag ->
    when (tag) {
        ModelTag.RECOMMENDED -> stringResource(R.string.voice_tag_recommended)
        ModelTag.FASTEST -> stringResource(R.string.voice_tag_fastest)
        ModelTag.CHEAPEST -> stringResource(R.string.voice_tag_cheapest)
        ModelTag.SLOW -> stringResource(R.string.voice_tag_slow)
    }
}.joinToString(" · ").ifBlank { null }

private fun voiceLabel(name: String, tag: String): String {
    val variant = name.substringAfter("-x-", "").substringBefore('-').ifBlank { name }
    return "$tag · ${variant.uppercase()}"
}

@Composable
private fun EarconVolumeRow(index: Int, count: Int, percent: Int, phoneVolume: Int) {
    val scope = rememberCoroutineScope()
    val routes = MarionetteApp.graph.audioRoutes
    var value by remember(percent) { mutableFloatStateOf(percent.toFloat()) }
    SliderRow(
        index, count,
        headline = stringResource(R.string.voice_earcons_volume),
        supporting = stringResource(R.string.voice_earcons_volume_body),
        valueLabel = value.roundToInt().let {
            when (it) {
                VolumeOverride.MIN -> stringResource(R.string.volume_muted)
                0 -> stringResource(R.string.volume_normal)
                else -> VolumeOverride.label(it)
            }
        },
        value = value,
        valueRange = VolumeOverride.MIN.toFloat()..VolumeOverride.MAX.toFloat(),
        steps = (VolumeOverride.MAX - VolumeOverride.MIN) / VolumeOverride.STEP - 1,
        onValueChange = { value = it },
        onValueChangeFinished = {
            val chosen = value.roundToInt()
            updateSettings { it.copy(earconVolume = chosen) }
            val route = routes.route()
            scope.launch { runCatching { Earcons.play(Earcon.WAKE, route, routes.info(route.output), route.cueGain(phoneVolume, chosen)) } }
        },
    )
}
