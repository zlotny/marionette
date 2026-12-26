package dev.marionette.ui.home

import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import kotlinx.coroutines.flow.map
import dev.marionette.voice.QuietHours
import dev.marionette.MarionetteApp
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Hearing
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.VoiceOverOff
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.PauseCircle
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.SignalWifiOff
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.layout.widthIn
import androidx.core.content.ContextCompat
import dev.marionette.R
import dev.marionette.ui.components.AppSheet
import dev.marionette.core.EngineFailures
import dev.marionette.health.BackendHealth
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.marionette.core.ModelDownload
import dev.marionette.core.ModelState
import dev.marionette.settings.AppSettings
import dev.marionette.settings.Credential
import dev.marionette.settings.SttEngine
import dev.marionette.settings.TtsEngine
import dev.marionette.voice.phonon.Phonon
import dev.marionette.voice.stt.GeminiOnDevice
import dev.marionette.voice.stt.OnDeviceState
import dev.marionette.voice.stt.Parakeet
import dev.marionette.settings.Languages
import dev.marionette.ui.agentName
import dev.marionette.voice.VoicePhase
import dev.marionette.voice.VoiceService
import dev.marionette.voice.VoiceStatus
import dev.marionette.voice.stt.AndroidSpeechToText
import kotlinx.coroutines.delay
import java.net.URI

enum class Issue { NOT_SET_UP, OFFLINE, UNREACHABLE, REJECTED, FAILING, VOICE_OFF, QUIET, PAUSED, SPEECH_LANGUAGE, HEARING, SPEAKING, NO_WAKE }

private const val VOICE_SETTLE_MILLIS = 2_500L

@Composable
fun rememberIssue(backend: BackendHealth, voice: VoiceStatus, settings: AppSettings): Issue? {
    var settled by remember { mutableStateOf(backend) }
    LaunchedEffect(backend) { if (backend != BackendHealth.Checking) settled = backend }
    var voiceOff by remember { mutableStateOf(false) }
    var noWake by remember { mutableStateOf(false) }
    val off = voice.phase == VoicePhase.OFF
    val missingWake = settings.wakeEnabled && !off && voice.phase != VoicePhase.ENROLLING && voice.templateCount == 0
    LaunchedEffect(off, missingWake) {
        voiceOff = false
        noWake = false
        delay(VOICE_SETTLE_MILLIS)
        voiceOff = off
        noWake = missingWake
    }
    val hearing = hearingProblem(settings)
    val speaking = speakingProblem(settings)
    return when {
        !settings.isBackendConfigured -> Issue.NOT_SET_UP
        settled == BackendHealth.Offline -> Issue.OFFLINE
        settled == BackendHealth.Unreachable -> Issue.UNREACHABLE
        settled == BackendHealth.Rejected -> Issue.REJECTED
        settled is BackendHealth.Failing -> Issue.FAILING
        voiceOff -> Issue.VOICE_OFF
        voice.phase == VoicePhase.PAUSED && voice.quiet -> Issue.QUIET
        voice.phase == VoicePhase.PAUSED -> Issue.PAUSED
        voice.speechLanguageMissing && !off -> Issue.SPEECH_LANGUAGE
        hearing != null && !off -> Issue.HEARING
        speaking != null && !off -> Issue.SPEAKING
        noWake -> Issue.NO_WAKE
        else -> null
    }
}

private data class IssuePresentation(val icon: ImageVector, val pill: Int, val title: Int)

private val Issue.presentation: IssuePresentation
    get() = when (this) {
        Issue.NOT_SET_UP -> IssuePresentation(Icons.Rounded.LinkOff, R.string.health_setup_pill, R.string.health_setup_title)
        Issue.HEARING -> IssuePresentation(Icons.Rounded.Hearing, R.string.health_hearing_pill, R.string.health_hearing_title)
        Issue.SPEAKING -> IssuePresentation(Icons.Rounded.VoiceOverOff, R.string.health_speaking_pill, R.string.health_speaking_title)
        Issue.OFFLINE -> IssuePresentation(Icons.Rounded.SignalWifiOff, R.string.health_offline_pill, R.string.health_offline_title)
        Issue.UNREACHABLE -> IssuePresentation(Icons.Rounded.CloudOff, R.string.health_unreachable_pill, R.string.health_unreachable_title)
        Issue.REJECTED -> IssuePresentation(Icons.Rounded.Key, R.string.health_auth_pill, R.string.health_auth_title)
        Issue.FAILING -> IssuePresentation(Icons.Rounded.Warning, R.string.health_error_pill, R.string.health_error_title)
        Issue.VOICE_OFF -> IssuePresentation(Icons.Rounded.MicOff, R.string.status_voice_off, R.string.health_voice_off_title)
        Issue.PAUSED -> IssuePresentation(Icons.Rounded.PauseCircle, R.string.health_paused_pill, R.string.health_paused_title)
        Issue.QUIET -> IssuePresentation(Icons.Rounded.Bedtime, R.string.health_quiet_pill, R.string.health_quiet_title)
        Issue.SPEECH_LANGUAGE -> IssuePresentation(Icons.Rounded.Translate, R.string.health_language_pill, R.string.health_language_title)
        Issue.NO_WAKE -> IssuePresentation(Icons.Rounded.RecordVoiceOver, R.string.health_wake_pill, R.string.health_wake_title)
    }

private val Issue.severe: Boolean get() = this !in setOf(Issue.NO_WAKE, Issue.PAUSED, Issue.QUIET, Issue.HEARING, Issue.SPEAKING, Issue.NOT_SET_UP, Issue.OFFLINE, Issue.UNREACHABLE)

@Composable
fun HealthBadge(issue: Issue, onClick: () -> Unit) {
    val severe = issue.severe
    val quietEnd by remember { MarionetteApp.graph.settings.settings.map { it.quietEnd } }.collectAsStateWithLifecycle(0)
    val label = if (issue == Issue.QUIET) stringResource(R.string.health_quiet_pill, QuietHours.label(quietEnd)) else stringResource(issue.presentation.pill)
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = animateColorAsState(if (severe) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer, label = "pill").value,
        contentColor = animateColorAsState(if (severe) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSecondaryContainer, label = "pillContent").value,
        modifier = Modifier.padding(start = 4.dp, end = 12.dp).heightIn(min = 40.dp).widthIn(max = 180.dp),
    ) {
        Row(Modifier.padding(start = 10.dp, end = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            AnimatedContent(issue.presentation.icon, transitionSpec = { (scaleIn(initialScale = 0.6f) + fadeIn()) togetherWith (scaleOut(targetScale = 0.6f) + fadeOut()) }, label = "pillIcon") {
                Icon(it, null, Modifier.size(18.dp))
            }
            Spacer(Modifier.width(6.dp))
            Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun HealthSheet(
    issue: Issue,
    backend: BackendHealth,
    settings: AppSettings,
    onDismiss: () -> Unit,
    onRetry: () -> Unit,
    onOpenBackend: () -> Unit,
    onOpenWake: () -> Unit,
    onOpenPermissions: () -> Unit,
    onOpenRecognition: () -> Unit,
    onOpenSpeech: () -> Unit,
) {
    val context = LocalContext.current
    val hearing = hearingProblem(settings)
    val speaking = speakingProblem(settings)
    val name = agentName()
    val host = remember(settings.baseUrl) { runCatching { URI(settings.baseUrl).host }.getOrNull() ?: settings.baseUrl }
    val body = when (issue) {
        Issue.NOT_SET_UP -> stringResource(R.string.health_setup_body, name)
        Issue.HEARING -> stringResource(
            if (AndroidSpeechToText(LocalContext.current).isAvailable()) R.string.health_hearing_body else R.string.health_hearing_body_none,
            hearing?.text().orEmpty(),
        )
        Issue.SPEAKING -> stringResource(R.string.health_speaking_body, speaking?.text().orEmpty())
        Issue.OFFLINE -> stringResource(R.string.health_offline_body, name)
        Issue.UNREACHABLE -> stringResource(R.string.health_unreachable_body, host)
        Issue.REJECTED -> stringResource(R.string.health_auth_body, host)
        Issue.FAILING -> stringResource(R.string.health_error_body, host, (backend as? BackendHealth.Failing)?.message.orEmpty())
        Issue.VOICE_OFF -> stringResource(
            if (ContextCompat.checkSelfPermission(LocalContext.current, android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) R.string.health_voice_off_stopped
            else R.string.health_voice_off_body,
        )
        Issue.PAUSED -> stringResource(R.string.health_paused_body, name)
        Issue.QUIET -> stringResource(R.string.health_quiet_body, name, QuietHours.label(settings.quietEnd))
        Issue.SPEECH_LANGUAGE -> stringResource(R.string.health_language_body, Languages.displayName(settings.language.ifBlank { LocalConfiguration.current.locales[0].toLanguageTag() }))
        Issue.NO_WAKE -> stringResource(R.string.health_wake_body, name)
    }
    val backendIssue = issue in setOf(Issue.OFFLINE, Issue.UNREACHABLE, Issue.REJECTED, Issue.FAILING)
    val checking = backend == BackendHealth.Checking
    AppSheet(onDismiss) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 24.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Icon(issue.presentation.icon, null, Modifier.size(32.dp), tint = if (issue.severe) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary)
            Text(stringResource(issue.presentation.title, name), style = MaterialTheme.typography.headlineSmall)
            Text(body, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.size(4.dp))
            when (issue) {
                Issue.NOT_SET_UP -> SheetButton(R.string.health_action_connection) {
                    onDismiss()
                    onOpenBackend()
                }
                Issue.HEARING, Issue.SPEAKING -> {
                    val problem = if (issue == Issue.HEARING) hearing else speaking
                    problem?.download?.let { model -> SheetButton(R.string.health_action_download_now) { model.download() } }
                    OutlinedButton(onClick = {
                        onDismiss()
                        if (issue == Issue.HEARING) onOpenRecognition() else onOpenSpeech()
                    }, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(if (issue == Issue.HEARING) R.string.health_action_hearing else R.string.health_action_speaking))
                    }
                }
                Issue.OFFLINE -> SheetButton(R.string.health_action_network) {
                    runCatching { context.startActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS)) }
                }
                Issue.UNREACHABLE, Issue.REJECTED, Issue.FAILING -> SheetButton(R.string.health_action_connection) {
                    onDismiss()
                    onOpenBackend()
                }
                Issue.VOICE_OFF -> SheetButton(R.string.health_action_voice) {
                    val mic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                    onDismiss()
                    if (mic) VoiceService.send(context, VoiceService.ACTION_START) else onOpenPermissions()
                }
                Issue.PAUSED, Issue.QUIET -> SheetButton(R.string.health_action_resume) {
                    onDismiss()
                    VoiceService.send(context, VoiceService.ACTION_RESUME)
                }
                Issue.SPEECH_LANGUAGE -> SheetButton(R.string.health_action_download) {
                    AndroidSpeechToText.downloadLanguage(context, settings.language)
                    onDismiss()
                }
                Issue.NO_WAKE -> SheetButton(R.string.health_action_wake) {
                    onDismiss()
                    onOpenWake()
                }
            }
            if (backendIssue) {
                OutlinedButton(onClick = onRetry, enabled = !checking, modifier = Modifier.fillMaxWidth()) {
                    AnimatedContent(checking, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "retry") { busy ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (busy) {
                                LoadingIndicator(Modifier.size(20.dp))
                                Spacer(Modifier.size(8.dp))
                                Text(stringResource(R.string.health_checking))
                            } else {
                                Text(stringResource(R.string.health_action_retry))
                            }
                        }
                    }
                }
            }
        }
    }
}

private sealed interface EngineProblem {
    val download: ModelDownload? get() = null

    data class Downloading(val label: String, val percent: Int) : EngineProblem
    data class Missing(val label: String, override val download: ModelDownload) : EngineProblem
    data class Failed(val label: String, override val download: ModelDownload) : EngineProblem
    data object NoKey : EngineProblem
    data class Rejected(val status: Int) : EngineProblem
    data object Unavailable : EngineProblem
}

@Composable
private fun EngineProblem.text(): String = when (this) {
    is EngineProblem.Downloading -> stringResource(R.string.health_engine_downloading, label, percent)
    is EngineProblem.Missing -> stringResource(R.string.health_engine_missing, label)
    is EngineProblem.Failed -> stringResource(R.string.health_engine_failed, label)
    EngineProblem.NoKey -> stringResource(R.string.health_engine_no_key)
    is EngineProblem.Rejected -> stringResource(R.string.health_engine_rejected, status)
    EngineProblem.Unavailable -> stringResource(R.string.health_engine_unavailable)
}

private fun modelProblem(label: String, model: ModelDownload, state: ModelState): EngineProblem? = when (state) {
    ModelState.Ready -> null
    is ModelState.Downloading -> EngineProblem.Downloading(label, (state.bytes * 100 / model.totalBytes.coerceAtLeast(1)).toInt())
    is ModelState.Failed -> EngineProblem.Failed(label, model)
    ModelState.Missing -> EngineProblem.Missing(label, model)
}

@Composable
private fun hearingProblem(settings: AppSettings): EngineProblem? {
    val parakeet by Parakeet.state.collectAsStateWithLifecycle()
    val parakeetUsable by Parakeet.usable.collectAsStateWithLifecycle(Parakeet.installed())
    val gemini by GeminiOnDevice.speech.collectAsStateWithLifecycle()
    val rejected by EngineFailures.stt.collectAsStateWithLifecycle()
    return when (settings.sttEngine) {
        SttEngine.PARAKEET -> if (parakeetUsable) null else modelProblem(stringResource(R.string.voice_parakeet_title), Parakeet.model, parakeet)
        SttEngine.CLOUD -> if (settings.key(Credential.of(settings.sttCloud.provider)).isBlank()) EngineProblem.NoKey else rejected?.let { EngineProblem.Rejected(it) }
        SttEngine.GEMINI -> EngineProblem.Unavailable.takeIf { gemini == OnDeviceState.UNAVAILABLE }
        else -> null
    }
}

@Composable
private fun speakingProblem(settings: AppSettings): EngineProblem? {
    val phonon by Phonon.state.collectAsStateWithLifecycle()
    val rejected by EngineFailures.tts.collectAsStateWithLifecycle()
    return when (settings.ttsEngine) {
        TtsEngine.PHONON -> modelProblem(stringResource(R.string.voice_phonon_title), Phonon.model, phonon)
        TtsEngine.CLOUD -> if (settings.ttsKey.isBlank()) EngineProblem.NoKey else rejected?.let { EngineProblem.Rejected(it) }
        else -> null
    }
}

@Composable
private fun SheetButton(label: Int, onClick: () -> Unit) {
    Button(onClick = onClick, modifier = Modifier.fillMaxWidth()) { Text(stringResource(label)) }
}
