package dev.marionette.ui.voice

import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.listSaver
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.marionette.R
import dev.marionette.voice.Earcon
import dev.marionette.voice.Earcons
import dev.marionette.voice.VoiceBus
import dev.marionette.voice.VoicePhase
import dev.marionette.voice.VoiceService
import kotlinx.coroutines.delay

const val ENROLL_STEP_TARGET = 3

internal enum class EnrollDistance(@StringRes val title: Int, @StringRes val body: Int, val countdown: Int) {
    CLOSE(R.string.wake_step_close, R.string.wake_step_close_body, 0),
    ARM(R.string.wake_step_arm, R.string.wake_step_arm_body, 5),
    FAR(R.string.wake_step_far, R.string.wake_step_far_body, 10),
}

@Stable
internal class GuidedEnrollment {
    var step by mutableIntStateOf(-1)
    var countdown by mutableIntStateOf(0)
    var rejected by mutableStateOf(false)
    var failed by mutableStateOf(false)
    var unheard by mutableStateOf(false)
    var saving by mutableStateOf(false)
    internal var appendFirst = false
    internal var start: (Boolean) -> Unit = {}
    internal var done: () -> Unit = {}

    val active: Boolean get() = step >= 0

    internal fun append(index: Int) = index > 0 || appendFirst

    fun begin(append: Boolean) {
        appendFirst = append
        startStep(0)
    }

    fun end() {
        step = -1
        done()
    }

    fun startStep(index: Int) {
        step = index
        rejected = false
        countdown = EnrollDistance.entries[index].countdown
        if (countdown == 0) start(append(index))
    }

    companion object {
        val Saver = listSaver<GuidedEnrollment, Any>(
            save = { listOf(it.step, it.countdown, it.rejected, it.saving, it.appendFirst) },
            restore = {
                GuidedEnrollment().apply {
                    step = it[0] as Int
                    countdown = it[1] as Int
                    rejected = it[2] as Boolean
                    saving = it[3] as Boolean
                    appendFirst = it[4] as Boolean
                }
            },
        )
    }
}

@Composable
internal fun rememberGuidedEnrollment(start: (append: Boolean) -> Unit, onDone: () -> Unit = {}): GuidedEnrollment {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val state = rememberSaveable(saver = GuidedEnrollment.Saver) { GuidedEnrollment() }
    val currentStart by rememberUpdatedState(start)
    val currentDone by rememberUpdatedState(onDone)
    state.start = { currentStart(it) }
    state.done = { currentDone() }
    val voice by VoiceBus.status.collectAsStateWithLifecycle()
    val enrolling = voice.phase == VoicePhase.ENROLLING

    LaunchedEffect(voice.phase) {
        if (voice.phase == VoicePhase.ENROLLING) return@LaunchedEffect
        if (state.active) {
            if (!state.saving) {
                state.end()
            } else {
                state.rejected = voice.enrollRejected
                state.failed = voice.enrollFailed
                state.unheard = voice.enrollUnheard
                if (!state.rejected) state.step++
                if (state.step >= EnrollDistance.entries.size) state.end()
            }
        }
        state.saving = false
    }
    LaunchedEffect(state.countdown) {
        if (state.countdown <= 0) return@LaunchedEffect
        delay(1_000)
        if (state.countdown == 1) {
            Earcons.play(Earcon.WAKE)
            delay(400)
            currentStart(state.append(state.step))
        }
        state.countdown--
    }
    LaunchedEffect(voice.enrolledPhrases) {
        if (state.active && enrolling && !state.saving && voice.enrolledPhrases >= ENROLL_STEP_TARGET) {
            delay(500)
            state.saving = true
            VoiceService.send(context, VoiceService.ACTION_ENROLL_FINISH)
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            if (activity?.isChangingConfigurations != true && VoiceBus.status.value.phase == VoicePhase.ENROLLING) {
                VoiceService.send(context, VoiceService.ACTION_ENROLL_CANCEL)
            }
        }
    }
    val view = LocalView.current
    val busy = enrolling || state.saving || state.active
    DisposableEffect(busy) {
        view.keepScreenOn = busy
        onDispose { view.keepScreenOn = false }
    }
    BackHandler(enabled = enrolling || state.countdown > 0) {}
    return state
}

@Composable
internal fun GuidedEnrollmentContent(state: GuidedEnrollment, phrase: String, unguidedMinimum: Int = 1) {
    val context = LocalContext.current
    val voice by VoiceBus.status.collectAsStateWithLifecycle()
    val distances = EnrollDistance.entries
    val mode = when {
        voice.phase == VoicePhase.ENROLLING || state.saving -> GuidedMode.RECORDING
        state.active -> GuidedMode.STEP
        else -> GuidedMode.NONE
    }
    AnimatedContent(mode, transitionSpec = { fadeIn(tween(220, delayMillis = 60)) togetherWith fadeOut(tween(120)) using SizeTransform(clip = false) }, label = "guided") { shown ->
    when (shown) {
    GuidedMode.RECORDING -> {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (state.active) {
                Text(
                    stringResource(R.string.wake_step, state.step + 1, distances.size) + " · " + stringResource(distances[state.step].title),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Center,
                )
            }
            Recording(
                phrase = phrase,
                count = voice.enrolledPhrases,
                minimum = if (!state.active) unguidedMinimum else if (state.step > 0) 0 else 1,
                target = if (state.active) ENROLL_STEP_TARGET else ENROLL_TARGET,
                saving = state.saving,
                onFinish = {
                    state.saving = true
                    VoiceService.send(context, VoiceService.ACTION_ENROLL_FINISH)
                },
                onCancel = { VoiceService.send(context, VoiceService.ACTION_ENROLL_CANCEL) },
            )
        }
    }
    GuidedMode.NONE -> Unit
    GuidedMode.STEP -> {
    val distance = distances[state.step]
    Column(Modifier.animateContentSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.wake_step, state.step + 1, distances.size), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        Text(stringResource(distance.title), style = MaterialTheme.typography.titleLarge)
        Text(stringResource(distance.body, ENROLL_STEP_TARGET), style = MaterialTheme.typography.bodyMedium)
        AnimatedVisibility(state.rejected, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
            val problem = when {
                state.failed -> stringResource(R.string.wake_step_save_failed)
                state.unheard -> stringResource(R.string.stop_step_unheard, phrase)
                else -> stringResource(R.string.wake_step_rejected)
            }
            Text(problem, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        }
        AnimatedContent(state.countdown, transitionSpec = { (scaleIn(initialScale = 1.4f) + fadeIn()) togetherWith (scaleOut(targetScale = 0.6f) + fadeOut()) using SizeTransform(clip = false) }, label = "countdown") { countdown ->
        if (countdown > 0) {
            Text(stringResource(R.string.wake_step_starts_in, countdown), style = MaterialTheme.typography.headlineSmall)
        } else {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            AnimatedVisibility(state.step > 0) { TextButton(onClick = state::end) { Text(stringResource(R.string.wake_finish)) } }
            Spacer(Modifier.size(8.dp))
            Button(onClick = { state.startStep(state.step) }) {
                AnimatedContent(state.rejected, transitionSpec = { fadeIn() togetherWith fadeOut() using SizeTransform(clip = false) }, label = "stepLabel") { rejected ->
                    Text(stringResource(if (rejected) R.string.wake_step_repeat else R.string.wake_step_start))
                }
            }
        }
        }
        }
    }
    }
    }
    }
}

private enum class GuidedMode { NONE, RECORDING, STEP }
