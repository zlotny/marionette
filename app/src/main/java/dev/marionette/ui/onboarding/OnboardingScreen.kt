package dev.marionette.ui.onboarding

import androidx.compose.animation.SizeTransform
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.layout.Box
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import dev.marionette.ui.components.PuppetMark
import dev.marionette.voice.TriggerSource
import dev.marionette.voice.VoiceService
import dev.marionette.agent.TurnStatus
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Surface
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.marionette.MarionetteApp
import dev.marionette.R
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.ButtonDefaults
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import dev.marionette.ui.agentName
import dev.marionette.access.Access
import dev.marionette.settings.AppSettings
import dev.marionette.ui.access.AccessList
import dev.marionette.ui.access.rememberAccessState
import dev.marionette.ui.components.ChoiceRow
import dev.marionette.ui.components.SettingsGroup
import dev.marionette.ui.components.SettingsIcon
import dev.marionette.ui.components.VoiceOrb
import dev.marionette.ui.voice.VoiceTestButton
import dev.marionette.ui.voice.SpeechEnrollment
import dev.marionette.ui.voice.WakeEnrollment
import dev.marionette.ui.voice.languageOptions
import dev.marionette.voice.VoiceBus
import dev.marionette.voice.VoicePhase
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.ui.platform.LocalContext
import dev.marionette.ui.settings.BackendSetup
import dev.marionette.ui.settings.ProviderPicker
import dev.marionette.ui.settings.actions
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import dev.marionette.ui.settings.BackendViewModel
import dev.marionette.ui.theme.Brand
import kotlinx.coroutines.launch

enum class OnboardingStep { WELCOME, NAME, PROVIDER, BACKEND, PERMISSIONS, VOICE, WAKE, DONE }

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun OnboardingScreen(onDone: () -> Unit, backend: BackendViewModel = viewModel()) {
    var index by rememberSaveable { mutableIntStateOf(0) }
    val step = OnboardingStep.entries[index]
    val form by backend.form.collectAsStateWithLifecycle()
    val backendActions = remember(backend) { backend.actions() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val settings by MarionetteApp.graph.settings.settings.collectAsStateWithLifecycle()
    val voice by VoiceBus.status.collectAsStateWithLifecycle()
    val access = rememberAccessState()
    BackHandler(enabled = index > 0 && voice.phase != VoicePhase.ENROLLING) { index-- }

    val accesses = Access.relevant(context, settings)
    var name by rememberSaveable { mutableStateOf(settings.agentName) }
    var later by rememberSaveable { mutableStateOf(false) }
    var advanceOnPass by rememberSaveable { mutableStateOf(false) }
    val turns by MarionetteApp.graph.conversation.turns.collectAsStateWithLifecycle()
    val canContinue = when (step) {
        OnboardingStep.NAME -> name.isNotBlank()
        OnboardingStep.BACKEND -> form.passed || later
        OnboardingStep.PERMISSIONS -> accesses.filter { it.essential }.all { access.isGranted(it) || access.skippable(it) }
        OnboardingStep.WAKE -> voice.phase != VoicePhase.ENROLLING
        else -> true
    }
    val testAndContinue = step == OnboardingStep.BACKEND && !form.passed && !later
    val primaryEnabled = canContinue || (testAndContinue && (form.canTest || form.testing))
    val blocker = when {
        primaryEnabled -> null
        step == OnboardingStep.NAME -> R.string.onboarding_missing_name
        step == OnboardingStep.BACKEND -> R.string.onboarding_missing_backend
        step == OnboardingStep.PERMISSIONS -> R.string.onboarding_missing_access
        step == OnboardingStep.WAKE -> R.string.onboarding_missing_recording
        else -> null
    }
    LaunchedEffect(form.passed, form.testing) {
        if (!advanceOnPass || form.testing) return@LaunchedEffect
        advanceOnPass = false
        if (form.passed && step == OnboardingStep.BACKEND) index++
    }
    val update: ((AppSettings) -> AppSettings) -> Unit = { transform ->
        scope.launch { MarionetteApp.graph.settings.update { transform(it) } }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        val progress by animateFloatAsState(index / (OnboardingStep.entries.size - 1f), MaterialTheme.motionScheme.slowSpatialSpec(), label = "progress")
        AnimatedVisibility(step != OnboardingStep.WELCOME, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
            LinearWavyProgressIndicator(
                progress = { progress },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp),
            )
        }
        val dir = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1 else 1
        val scheme = MaterialTheme.motionScheme
        AnimatedContent(
            targetState = step,
            transitionSpec = {
                val forward = if (targetState.ordinal > initialState.ordinal) dir else -dir
                (slideInHorizontally(scheme.defaultSpatialSpec()) { forward * it / 3 } + fadeIn(scheme.defaultEffectsSpec())) togetherWith
                    (slideOutHorizontally(scheme.defaultSpatialSpec()) { -forward * it / 3 } + fadeOut(scheme.fastEffectsSpec()))
            },
            modifier = Modifier.weight(1f),
            label = "onboarding",
        ) { current ->
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 16.dp),
                verticalArrangement = if (current == OnboardingStep.WELCOME || current == OnboardingStep.DONE) Arrangement.Center else Arrangement.Top,
            ) {
                when (current) {
                    OnboardingStep.WELCOME -> Hero(R.string.onboarding_welcome_title, R.string.onboarding_welcome_body, mark = true)
                    OnboardingStep.NAME -> {
                        StepHeader(R.string.onboarding_name_title, R.string.onboarding_name_body)
                        OutlinedTextField(
                            value = name,
                            onValueChange = { value ->
                                name = value.take(AppSettings.MAX_AGENT_NAME)
                                name.trim().takeIf { it.isNotEmpty() }?.let { trimmed -> update { it.copy(agentName = trimmed) } }
                            },
                            label = { Text(stringResource(R.string.agent_name_label)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    OnboardingStep.PROVIDER -> {
                        StepHeader(R.string.onboarding_provider_title, R.string.onboarding_provider_body)
                        ProviderPicker(form.provider, backend::selectProvider)
                    }
                    OnboardingStep.BACKEND -> {
                        Text(stringResource(R.string.onboarding_backend_title, form.provider.title), style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onSurface)
                        Spacer(Modifier.height(24.dp))
                        BackendSetup(form, backendActions, compact = true)
                        AnimatedVisibility(!form.passed, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                          Column {
                            Spacer(Modifier.height(24.dp))
                            Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    val (noKeyTitle, noKeyBody) = when {
                                        form.isGateway -> R.string.onboarding_no_gateway_title to R.string.onboarding_no_gateway_body
                                        form.provider.keyUrl == null -> R.string.onboarding_no_server_title to R.string.onboarding_no_server_body
                                        else -> R.string.onboarding_no_key_title to R.string.onboarding_no_key_body
                                    }
                                    Text(stringResource(noKeyTitle), style = MaterialTheme.typography.titleMedium)
                                    Text(stringResource(noKeyBody, agentName()), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    TextButton(onClick = {
                                        later = true
                                        index++
                                    }) { Text(stringResource(R.string.onboarding_later)) }
                                }
                            }
                          }
                        }
                    }
                    OnboardingStep.PERMISSIONS -> {
                        StepHeader(R.string.onboarding_permissions_title, R.string.onboarding_permissions_body)
                        AccessList(stringResource(R.string.access_group_essential), accesses.filter { it.essential }, access)
                        Spacer(Modifier.height(16.dp))
                        AccessList(stringResource(R.string.access_group_optional), accesses.filterNot { it.essential }, access)
                    }
                    OnboardingStep.VOICE -> {
                        StepHeader(R.string.onboarding_voice_title, R.string.onboarding_voice_body)
                        SettingsGroup(null) {
                            item { i, n ->
                                ChoiceRow(
                                    i, n,
                                    headline = stringResource(R.string.voice_language),
                                    options = languageOptions(),
                                    selected = settings.language,
                                    onSelect = { tag -> update { it.copy(language = tag, ttsVoice = "") } },
                                    leading = { SettingsIcon(Icons.Rounded.Translate) },
                                )
                            }
                        }
                        Spacer(Modifier.height(16.dp))
                        VoiceTestButton(settings.language, settings.ttsVoice, settings.speechRate)
                    }
                    OnboardingStep.WAKE -> {
                        StepHeader(R.string.onboarding_wake_title, R.string.onboarding_wake_body)
                        WakeEnrollment(
                            savedPhrase = settings.wakePhrase,
                            onPhrase = { phrase -> update { it.copy(wakePhrase = phrase) } },
                        )
                        AnimatedVisibility(voice.templateCount > 0, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                            Column {
                                Spacer(Modifier.height(16.dp))
                                SpeechEnrollment()
                            }
                        }
                    }
                    OnboardingStep.DONE -> {
                        Hero(R.string.onboarding_done_title, if (form.passed || settings.isBackendConfigured) R.string.onboarding_done_try else R.string.onboarding_done_later)
                        if (form.passed || settings.isBackendConfigured) {
                            Spacer(Modifier.height(24.dp))
                            val shownAt = remember { System.currentTimeMillis() }
                            val answered = turns.any { it.status == TurnStatus.ANSWERED && it.id >= shownAt }
                            AnimatedContent(answered, Modifier.fillMaxWidth(), transitionSpec = { (fadeIn() + scaleIn(initialScale = 0.85f)) togetherWith fadeOut() }, contentAlignment = Alignment.Center, label = "tried") { worked ->
                            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            if (worked) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Rounded.CheckCircle, null, tint = MaterialTheme.colorScheme.primary)
                                    Spacer(Modifier.width(8.dp))
                                    Text(stringResource(R.string.onboarding_done_worked), style = MaterialTheme.typography.titleMedium)
                                }
                            } else {
                                FilledTonalButton(
                                    onClick = { VoiceService.send(context, VoiceService.ACTION_TALK, TriggerSource.BUTTON) },
                                    enabled = !voice.phase.let { it == VoicePhase.LISTENING || it == VoicePhase.THINKING || it == VoicePhase.TRANSCRIBING || it == VoicePhase.SPEAKING },
                                    modifier = Modifier.heightIn(min = 56.dp),
                                ) {
                                    Icon(Icons.Rounded.Mic, null)
                                    Spacer(Modifier.width(8.dp))
                                    Text(stringResource(R.string.onboarding_try_now))
                                }
                            }
                            }
                            }
                        }
                    }
                }
            }
        }
        AnimatedVisibility(blocker != null, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
            var shown by remember { mutableIntStateOf(R.string.onboarding_missing_name) }
            blocker?.let { shown = it }
            Text(
                stringResource(shown),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.End,
                modifier = Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 8.dp),
            )
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AnimatedVisibility(index > 0, enter = fadeIn() + expandHorizontally(), exit = fadeOut() + shrinkHorizontally()) {
                TextButton(onClick = { index-- }, enabled = voice.phase != VoicePhase.ENROLLING, modifier = Modifier.heightIn(min = 56.dp)) { Text(stringResource(R.string.action_back)) }
            }
            Spacer(Modifier.weight(1f))
            Button(
                onClick = {
                    if (step == OnboardingStep.DONE) {
                        scope.launch {
                            MarionetteApp.graph.settings.update { it.copy(onboarded = true) }
                            onDone()
                        }
                    } else if (testAndContinue && !canContinue) {
                        advanceOnPass = !form.testing
                        backendActions.onTest()
                    } else {
                        index++
                    }
                },
                enabled = primaryEnabled,
                shapes = ButtonDefaults.shapes(),
                modifier = Modifier.heightIn(min = 56.dp),
            ) {
                val primaryLabel = when (step) {
                    OnboardingStep.WELCOME -> R.string.onboarding_start
                    OnboardingStep.DONE -> R.string.onboarding_finish
                    OnboardingStep.BACKEND -> when {
                        form.testing -> R.string.backend_test_cancel
                        testAndContinue -> R.string.onboarding_test_continue
                        else -> R.string.action_continue
                    }
                    OnboardingStep.WAKE -> if (voice.templateCount > 0) R.string.action_continue else R.string.action_skip
                    else -> R.string.action_continue
                }
                AnimatedContent(primaryLabel, transitionSpec = { (slideInVertically { it } + fadeIn()) togetherWith (slideOutVertically { -it } + fadeOut()) using SizeTransform(clip = false) }, label = "primary") { label ->
                    Text(stringResource(label, agentName()))
                }
            }
        }
    }
}

@Composable
private fun Hero(title: Int, body: Int, mark: Boolean = false) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        if (mark) PuppetMark(size = 140.dp) else VoiceOrb(size = 180.dp)
        Spacer(Modifier.height(40.dp))
        Text(
            stringResource(title, agentName()),
            style = MaterialTheme.typography.displaySmall.copy(brush = Brand.textBrush()),
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.height(12.dp))
        Text(
            stringResource(body, agentName()),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
fun StepHeader(title: Int, body: Int) {
    Text(stringResource(title, agentName()), style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.semantics { heading() })
    Spacer(Modifier.height(8.dp))
    Text(stringResource(body, agentName()), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.height(24.dp))
}
