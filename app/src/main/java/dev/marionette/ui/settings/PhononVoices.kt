package dev.marionette.ui.settings

import androidx.compose.animation.Crossfade
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.marionette.MarionetteApp
import dev.marionette.R
import dev.marionette.settings.AppSettings
import dev.marionette.ui.agentName
import dev.marionette.ui.components.ChoiceDetail
import dev.marionette.ui.components.ChoiceDialog
import dev.marionette.ui.components.SettingsIcon
import dev.marionette.ui.components.SettingsRow
import dev.marionette.ui.voice.localizedString
import dev.marionette.ui.voice.rememberSpeaker
import dev.marionette.settings.Languages
import dev.marionette.voice.PhononVoice
import dev.marionette.voice.phonon.Phonon
import kotlinx.coroutines.launch

fun phononLanguages(settings: AppSettings): List<String> =
    (listOf(settings.language) + settings.extraLanguages).distinctBy { Phonon.code(it) }

fun phononUnmatched(settings: AppSettings): List<String> =
    phononLanguages(settings).filter { !Phonon.supports(it) && Phonon.code(it) != Phonon.code(settings.language) && settings.phononVoices[Phonon.code(it)].isNullOrEmpty() }

private fun languageName(tag: String): String = Languages.locale(Phonon.code(tag)).displayLanguage

@Composable
fun PhononVoiceRow(index: Int, count: Int, tag: String, rate: Float) {
    val settings by MarionetteApp.graph.settings.settings.collectAsStateWithLifecycle()
    var open by rememberSaveable { mutableStateOf(false) }
    val name = settings.phononVoices[Phonon.code(tag)].orEmpty()
    val missing = tag in phononUnmatched(settings)
    val voice = Phonon.catalog().firstOrNull { it.name == name }
    SettingsRow(
        index, count,
        headline = stringResource(R.string.voice_phonon_voice, languageName(tag)),
        supporting = when {
            missing -> stringResource(R.string.voice_phonon_missing_body, languageName(settings.language))
            name == PhononVoice.SAME_AS_MAIN -> stringResource(R.string.voice_phonon_same, languageName(settings.language))
            voice != null -> "${voice.name} · ${languageName(voice.language)}"
            else -> stringResource(R.string.voice_default)
        },
        supportingColor = if (missing) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        leading = { SettingsIcon(if (missing) Icons.Rounded.Warning else Icons.Rounded.RecordVoiceOver) },
        onClick = { open = true },
    )
    if (open) PhononVoiceDialog(tag, rate) { open = false }
}

@Composable
fun PhononVoiceDialog(tag: String, rate: Float, onDismiss: () -> Unit) {
    val speaker = rememberSpeaker()
    val settings by MarionetteApp.graph.settings.settings.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val agent = agentName()
    var preview by remember { mutableStateOf<String?>(null) }
    val code = Phonon.code(tag)
    val catalog = remember { Phonon.catalog().sortedWith(compareBy({ it.language != Phonon.language(code) }, { it.language }, { it.name })) }
    val own = Phonon.supports(code) || code == Phonon.code(settings.language)
    val first = if (own) "" to stringResource(R.string.voice_default) else PhononVoice.SAME_AS_MAIN to stringResource(R.string.voice_phonon_same, languageName(settings.language))
    ChoiceDialog(
        headline = stringResource(R.string.voice_phonon_voice, languageName(tag)),
        options = listOf(first) + catalog.map { it.name to it.name },
        selected = settings.phononVoices[code].orEmpty(),
        onSelect = { name ->
            speaker.stop()
            updateSettings { it.copy(phononVoices = if (name.isEmpty()) it.phononVoices - code else it.phononVoices + (code to name)) }
            onDismiss()
        },
        onDismiss = {
            speaker.stop()
            onDismiss()
        },
        describe = { name ->
            catalog.firstOrNull { it.name == name }?.let { ChoiceDetail(listOf(languageName(it.language), it.description).filter { s -> s.isNotBlank() }.joinToString(" · ")) }
        },
        trailing = { name ->
            val playing = preview == name
            IconButton(onClick = {
                speaker.stop()
                if (playing) {
                    preview = null
                } else {
                    preview = name
                    scope.launch {
                        val route = MarionetteApp.graph.audioRoutes.route()
                        try {
                            speaker.speak(
                                localizedString(context, tag, R.string.voice_test_phrase, agent), tag, "", rate,
                                PhononVoice(mapOf(code to name), settings.language), route,
                                gain = route.speechGain(settings.phoneVolume),
                            )
                        } finally {
                            if (preview == name) preview = null
                        }
                    }
                }
            }) {
                Crossfade(playing, label = "preview") { on ->
                    Icon(if (on) Icons.Rounded.Stop else Icons.Rounded.PlayArrow, stringResource(if (on) R.string.voice_preview_stop else R.string.voice_preview_play))
                }
            }
        },
    )
}
