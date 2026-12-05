package dev.marionette.ui.assist

import dev.marionette.ui.Haptic
import dev.marionette.ui.withTap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.animateFloatAsState
import dev.marionette.ui.OpenTarget
import dev.marionette.ui.MainActivity
import dev.marionette.ui.AppRequests
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.Brush
import androidx.compose.material3.TextButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.AssistChip
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.rounded.History
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.animation.core.Animatable
import android.content.Intent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.marionette.MarionetteApp
import dev.marionette.R
import dev.marionette.agent.Note
import dev.marionette.agent.StepStatus
import dev.marionette.agent.ToolStep
import dev.marionette.agent.TurnStatus
import dev.marionette.ui.components.LocalMotion
import dev.marionette.ui.components.Motion
import dev.marionette.ui.components.TranscriptText
import dev.marionette.ui.components.rememberShimmerSweep
import dev.marionette.ui.components.shimmer
import dev.marionette.voice.TriggerSource
import dev.marionette.voice.VoiceBus
import dev.marionette.voice.VoicePhase
import dev.marionette.voice.VoiceService
import dev.marionette.voice.idle
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

private const val AUTO_HIDE_MILLIS = 5_000L
private const val SCREEN_ON_IDLE_MILLIS = 120_000L
private const val NEVER_ENGAGED_MILLIS = 8_000L
private const val FOLLOW_UP_HIDE_MILLIS = 600L
private const val FALSE_WAKE_WINDOW_MILLIS = 15_000L
private const val EXIT_MAX_MILLIS = 700L
private const val SCRIM_ALPHA = 0.45f
private val GLOW_MARGIN = 18.dp
private val DRAG_DISMISS = 96.dp
private const val DRAG_FLING_VELOCITY = 1_800f

@OptIn(ExperimentalAnimationApi::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun AssistOverlay(sinceTurnId: Long, onCancelTurn: () -> Unit, onDismiss: () -> Unit, followUp: Boolean = false) {
    val graph = MarionetteApp.graph
    val motion = LocalMotion.current
    val voice by remember { VoiceBus.status.map { it.copy(partial = "") }.distinctUntilChanged() }.collectAsStateWithLifecycle(remember { VoiceBus.status.value.copy(partial = "") })
    val turns by graph.conversation.turns.collectAsStateWithLifecycle()
    val confirmation by graph.confirmations.pending.collectAsStateWithLifecycle()
    val turn = turns.lastOrNull()?.takeIf { it.id > sinceTurnId }
    val mode = voice.phase.orbMode()
    var engaged by remember { mutableStateOf(false) }
    val busy = !voice.phase.idle || confirmation != null
    val view = LocalView.current
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val fromWake = remember {
        VoiceBus.status.value.let { it.lastTrigger == TriggerSource.WAKE_WORD && System.currentTimeMillis() - it.lastWakeAt < FALSE_WAKE_WINDOW_MILLIS }
    }
    var askFalse by remember { mutableStateOf(false) }

    val visible = remember { MutableTransitionState(motion.reduced).apply { targetState = true } }
    val transition = rememberTransition(visible, label = "overlay")
    val scrim = transition.animateFloat(
        { if (targetState) spring(stiffness = Spring.StiffnessMediumLow) else tween(180) },
        label = "scrim",
    ) { if (it) 1f else 0f }
    val scope = rememberCoroutineScope()
    var closing by remember { mutableStateOf(false) }

    fun close(action: () -> Unit) {
        if (closing) return
        closing = true
        if (motion.reduced) return action()
        visible.targetState = false
        scope.launch {
            withTimeoutOrNull(EXIT_MAX_MILLIS) { snapshotFlow { visible.isIdle && !visible.currentState }.first { it } }
            action()
        }
    }
    val dismiss = { close(onDismiss) }
    val cancel = {
        haptics.performHapticFeedback(HapticFeedbackType.Reject)
        onCancelTurn()
        close(onDismiss)
    }
    val currentDismiss by rememberUpdatedState(dismiss)

    val cancelAtShow = remember { voice.lastCancelAt }
    LaunchedEffect(voice.phase) { if (!voice.phase.idle) engaged = true }
    LaunchedEffect(voice.lastCancelAt) { if (voice.lastCancelAt != cancelAtShow) currentDismiss() }
    LaunchedEffect(engaged, busy) {
        if (engaged && !busy) {
            delay(if (followUp && turn == null) FOLLOW_UP_HIDE_MILLIS else AUTO_HIDE_MILLIS)
            currentDismiss()
        }
    }
    DisposableEffect(busy) {
        view.keepScreenOn = busy
        onDispose { view.keepScreenOn = false }
    }
    LaunchedEffect(busy, turn?.steps?.size, turn?.reply?.length) {
        if (busy) {
            delay(SCREEN_ON_IDLE_MILLIS)
            view.keepScreenOn = false
        }
    }
    LaunchedEffect(Unit) {
        delay(NEVER_ENGAGED_MILLIS)
        if (!engaged) currentDismiss()
    }
    AssistHaptics(
        mode = mode,
        failedSteps = turn?.steps.orEmpty().count { it is ToolStep && (it.status == StepStatus.FAILED || it.status == StepStatus.DECLINED) },
        failed = turn?.status == TurnStatus.FAILED,
        confirming = confirmation != null,
    )

    val drag = remember { Animatable(0f) }
    val dragThreshold = with(LocalDensity.current) { DRAG_DISMISS.toPx() }
    val openApp = { target: OpenTarget ->
        if (target == OpenTarget.KEYBOARD && voice.phase == VoicePhase.LISTENING) onCancelTurn()
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(AppRequests.EXTRA_OPEN, target.name)
        scope.launch { graph.launcher.launch(intent, target.name.lowercase()) }
        Unit
    }

    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .drawBehind {
                    drawRect(
                        Brush.verticalGradient(0f to Color.Transparent, 0.45f to Color.Transparent, 1f to Color.Black.copy(alpha = SCRIM_ALPHA)),
                        alpha = scrim.value,
                    )
                }
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, enabled = !closing, onClick = dismiss)
                .clearAndSetSemantics {},
        )
        transition.AnimatedVisibility(
            visible = { it },
            enter = cardEnter(motion),
            exit = cardExit(motion),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal + WindowInsetsSides.Top)),
        ) {
            val steps = turn?.steps.orEmpty()
            val tools = steps.filterIsInstance<ToolStep>()
            val reply = turn?.reply.orEmpty()
            val failed = turn?.status == TurnStatus.FAILED
            val glowTint = when {
                confirmation != null -> MaterialTheme.colorScheme.primary
                failed -> MaterialTheme.colorScheme.error
                else -> null
            }
            Box(
                Modifier
                    .widthIn(max = 584.dp)
                    .fillMaxWidth()
                    .offset { IntOffset(0, drag.value.roundToInt()) }
                    .draggable(
                        orientation = Orientation.Vertical,
                        enabled = !closing,
                        state = rememberDraggableState { delta -> scope.launch { drag.snapTo((drag.value + delta).coerceAtLeast(0f)) } },
                        onDragStopped = { velocity ->
                            if (drag.value > dragThreshold || velocity > DRAG_FLING_VELOCITY) dismiss() else drag.animateTo(0f, spring(dampingRatio = 0.8f))
                        },
                    ),
            ) {
                val glowAlpha by animateFloatAsState(if (closing) 0f else 1f, tween(160), label = "glow")
                if (glowAlpha > 0f) EdgeGlow(mode, glowTint, cornerRadius = 28.dp, margin = GLOW_MARGIN, modifier = Modifier.matchParentSize().graphicsLayer { alpha = glowAlpha })
                Surface(
                    shape = MaterialTheme.shapes.extraLarge,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth().padding(GLOW_MARGIN),
                ) {
                    Column(Modifier.animateContentSize(MaterialTheme.motionScheme.defaultSpatialSpec()).padding(start = 20.dp, end = 12.dp, top = 12.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(verticalAlignment = Alignment.Top) {
                            VoiceBars(
                                mode,
                                size = 48.dp,
                                modifier = Modifier.padding(top = 8.dp).animateEnterExit(
                                    enter = if (motion.reduced) EnterTransition.None else scaleIn(spring(dampingRatio = 0.45f, stiffness = 420f), initialScale = 0.3f) + fadeIn(tween(150)),
                                    exit = if (motion.reduced) ExitTransition.None else scaleOut(targetScale = 0.6f) + fadeOut(tween(120)),
                                ),
                            )
                            Spacer(Modifier.size(14.dp))
                            Column(
                                Modifier.weight(1f).padding(top = 8.dp).animateEnterExit(
                                    enter = if (motion.reduced) EnterTransition.None else fadeIn(tween(220, delayMillis = 90)) + slideInHorizontally(spring(dampingRatio = 0.85f, stiffness = 380f)) { it / 8 },
                                    exit = ExitTransition.None,
                                ),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                val effects = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
                                val quick = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
                                AnimatedContent(
                                    confirmation,
                                    contentKey = { it?.id },
                                    transitionSpec = { fadeIn(effects) togetherWith fadeOut(quick) using SizeTransform(clip = false) },
                                    label = "header",
                                ) { request ->
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                if (request != null) {
                                    Text(stringResource(R.string.confirm_say_yes_no), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                                    Text(request.prompt, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive })
                                } else {
                                    val partial by remember { VoiceBus.status.map { it.partial }.distinctUntilChanged() }.collectAsStateWithLifecycle(remember { VoiceBus.status.value.partial })
                                    val transcript = transcriptOf(voice.phase, partial, turn?.input)
                                    val answered = reply.isNotBlank() && mode != OrbMode.LISTENING
                                    AnimatedVisibility(!answered, enter = fadeIn(effects) + expandVertically(), exit = fadeOut(quick) + shrinkVertically()) {
                                        PhaseLabel(mode, idleHint = turn == null, big = transcript.isBlank(), motion = motion)
                                    }
                                    if (transcript.isNotBlank()) {
                                        TranscriptText(
                                            transcript,
                                            style = if (answered) {
                                                MaterialTheme.typography.labelLarge.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            } else {
                                                MaterialTheme.typography.titleLarge
                                            },
                                            maxLines = if (answered) 2 else 3,
                                            animate = !motion.reduced,
                                            shimmer = rememberShimmerSweep(mode == OrbMode.TRANSCRIBING),
                                        )
                                    }
                                }
                                }
                                }
                            }
                            FilledTonalIconButton(
                                onClick = cancel,
                                enabled = !closing,
                                shapes = IconButtonDefaults.shapes(),
                                modifier = Modifier.size(48.dp),
                                colors = IconButtonDefaults.filledTonalIconButtonColors(
                                    containerColor = MaterialTheme.colorScheme.errorContainer,
                                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                                ),
                            ) { Icon(Icons.Rounded.Close, stringResource(R.string.home_cancel)) }
                        }
                        Column(
                            Modifier
                                .padding(end = 8.dp)
                                .verticalScroll(rememberScrollState())
                                .animateContentSize(MaterialTheme.motionScheme.defaultSpatialSpec()),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            AnimatedVisibility(
                                visible = confirmation == null && tools.isNotEmpty() && (mode == OrbMode.THINKING || reply.isBlank()),
                                enter = fadeIn() + expandVertically(MaterialTheme.motionScheme.defaultSpatialSpec()),
                                exit = fadeOut() + shrinkVertically(MaterialTheme.motionScheme.defaultSpatialSpec()),
                            ) { StepChips(tools) }
                            val note = steps.filterIsInstance<Note>().lastOrNull()?.text?.takeIf { mode == OrbMode.THINKING && confirmation == null }
                            AnimatedContent(
                                note,
                                transitionSpec = {
                                    if (motion.reduced) {
                                        EnterTransition.None togetherWith ExitTransition.None
                                    } else {
                                        (fadeIn(tween(220, delayMillis = 80)) togetherWith fadeOut(tween(120))) using SizeTransform(clip = false)
                                    }
                                },
                                label = "note",
                            ) { text ->
                                if (text != null) Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            AnimatedVisibility(
                                visible = reply.isNotBlank() && confirmation == null,
                                enter = fadeIn(tween(200)) + expandVertically(MaterialTheme.motionScheme.defaultSpatialSpec()),
                                exit = fadeOut(tween(120)) + shrinkVertically(),
                            ) {
                                key(turn?.id) {
                                    ReplyText(
                                        reply,
                                        speaking = mode == OrbMode.SPEAKING,
                                        color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                                        modifier = if ((turn?.status == TurnStatus.ANSWERED || failed) && mode != OrbMode.SPEAKING) {
                                            Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                                        } else {
                                            Modifier
                                        },
                                    )
                                }
                            }
                            var lastRequest by remember { mutableStateOf(confirmation) }
                            if (confirmation != null) lastRequest = confirmation
                            AnimatedVisibility(confirmation != null, enter = fadeIn() + scaleIn(initialScale = 0.9f) + expandVertically(), exit = fadeOut() + shrinkVertically()) {
                                val request = lastRequest ?: return@AnimatedVisibility
                                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    OutlinedButton(
                                        onClick = {
                                            haptics.performHapticFeedback(HapticFeedbackType.Reject)
                                            graph.confirmations.answer(request.id, false)
                                        },
                                        shapes = ButtonDefaults.shapes(),
                                        modifier = Modifier.weight(1f).heightIn(min = 64.dp),
                                    ) { Text(stringResource(R.string.confirm_no), style = MaterialTheme.typography.titleMedium) }
                                    Button(
                                        onClick = {
                                            haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                                            graph.confirmations.answer(request.id, true)
                                        },
                                        shapes = ButtonDefaults.shapes(),
                                        modifier = Modifier.weight(1f).heightIn(min = 64.dp),
                                    ) { Text(stringResource(R.string.confirm_yes), style = MaterialTheme.typography.titleMedium) }
                                }
                            }
                            AnimatedVisibility(askFalse, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
                              Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text(stringResource(R.string.overlay_false_wake_confirm), style = MaterialTheme.typography.bodyLarge)
                                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    OutlinedButton(onClick = withTap { askFalse = false }, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.confirm_no)) }
                                    Spacer(Modifier.weight(0.6f))
                                    Button(
                                        onClick = {
                                            VoiceService.markWake(context)
                                            cancel()
                                        },
                                        modifier = Modifier.weight(1f),
                                    ) { Text(stringResource(R.string.confirm_yes)) }
                                }
                              }
                            }
                        }
                        AnimatedVisibility(!askFalse && confirmation == null, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
                            Row(Modifier.fillMaxWidth().padding(end = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                if (fromWake) {
                                    TextButton(onClick = withTap { askFalse = true }) {
                                        Icon(Icons.Rounded.Flag, null, Modifier.size(ButtonDefaults.IconSize))
                                        Spacer(Modifier.size(ButtonDefaults.IconSpacing))
                                        Text(stringResource(R.string.overlay_false_wake), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                                AnimatedVisibility(reply.isNotBlank() && tools.isNotEmpty(), enter = fadeIn() + scaleIn(initialScale = 0.8f), exit = fadeOut() + scaleOut(targetScale = 0.8f)) {
                                    AssistChip(
                                        onClick = withTap { openApp(OpenTarget.ACTIVITY) },
                                        label = { Text(pluralStringResource(R.plurals.overlay_actions, tools.size, tools.size)) },
                                        leadingIcon = { Icon(Icons.Rounded.History, null, Modifier.size(AssistChipDefaults.IconSize)) },
                                    )
                                }
                                Spacer(Modifier.weight(1f))
                                AnimatedVisibility(voice.phase == VoicePhase.LISTENING || voice.phase.idle, enter = fadeIn() + scaleIn(initialScale = 0.6f), exit = fadeOut() + scaleOut(targetScale = 0.6f)) {
                                    IconButton(
                                        onClick = withTap {
                                            if (voice.phase == VoicePhase.LISTENING) VoiceService.send(context, VoiceService.ACTION_HOLD_FOR_ATTACH)
                                            openApp(OpenTarget.ATTACH)
                                        },
                                        enabled = !closing,
                                    ) { Icon(Icons.Rounded.Add, stringResource(R.string.overlay_attach)) }
                                }
                                IconButton(onClick = withTap { openApp(OpenTarget.KEYBOARD) }, enabled = !closing) {
                                    Icon(Icons.Rounded.Keyboard, stringResource(R.string.overlay_keyboard))
                                }
                                SendNowButton(
                                    visible = voice.phase == VoicePhase.LISTENING && !closing,
                                    motion = motion,
                                    onClick = withTap(Haptic.SEND) { VoiceService.send(context, VoiceService.ACTION_SEND_NOW) },
                                )
                                OverlayActionButton(
                                    visible = voice.speaking && !closing,
                                    motion = motion,
                                    icon = Icons.AutoMirrored.Rounded.VolumeOff,
                                    label = stringResource(R.string.overlay_silence),
                                    onClick = {
                                        haptics.performHapticFeedback(HapticFeedbackType.ToggleOff)
                                        VoiceService.send(context, VoiceService.ACTION_SILENCE)
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SendNowButton(visible: Boolean, motion: Motion, onClick: () -> Unit) {
    AnimatedVisibility(
        visible = visible,
        enter = if (motion.reduced) EnterTransition.None else fadeIn(tween(150)) + scaleIn(initialScale = 0.8f),
        exit = if (motion.reduced) ExitTransition.None else fadeOut(tween(120)) + scaleOut(targetScale = 0.8f),
    ) {
        Button(onClick = onClick, shapes = ButtonDefaults.shapes(), modifier = Modifier.heightIn(min = 56.dp)) {
            Icon(Icons.AutoMirrored.Rounded.Send, null, Modifier.size(ButtonDefaults.IconSize))
            Spacer(Modifier.size(ButtonDefaults.IconSpacing))
            Text(stringResource(R.string.overlay_send_now), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun OverlayActionButton(visible: Boolean, motion: Motion, icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    AnimatedVisibility(
        visible = visible,
        enter = if (motion.reduced) EnterTransition.None else fadeIn(tween(150)) + scaleIn(initialScale = 0.8f),
        exit = if (motion.reduced) ExitTransition.None else fadeOut(tween(120)) + scaleOut(targetScale = 0.8f),
    ) {
        Button(onClick = onClick, shapes = ButtonDefaults.shapes(), modifier = Modifier.heightIn(min = 56.dp)) {
            Icon(icon, null, Modifier.size(ButtonDefaults.IconSize))
            Spacer(Modifier.size(ButtonDefaults.IconSpacing))
            Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun PhaseLabel(mode: OrbMode, idleHint: Boolean, big: Boolean, motion: Motion) {
    val text = when (mode) {
        OrbMode.LISTENING -> stringResource(R.string.home_listening)
        OrbMode.TRANSCRIBING -> stringResource(R.string.home_transcribing)
        OrbMode.THINKING -> stringResource(R.string.home_thinking)
        OrbMode.SPEAKING -> null
        OrbMode.IDLE -> if (idleHint) stringResource(R.string.assist_prompt) else null
    }
    val sweep = rememberShimmerSweep(mode == OrbMode.TRANSCRIBING || mode == OrbMode.THINKING)
    AnimatedContent(
        targetState = text to big,
        transitionSpec = {
            if (motion.reduced) {
                EnterTransition.None togetherWith ExitTransition.None
            } else {
                (fadeIn(tween(220, delayMillis = 60)) + slideInVertically(spring(dampingRatio = 0.8f, stiffness = 400f)) { it / 3 }) togetherWith
                    (fadeOut(tween(120)) + slideOutVertically(tween(160)) { -it / 3 }) using SizeTransform(clip = false)
            }
        },
        label = "phase",
    ) { (label, large) ->
        if (label != null) {
            Text(
                label,
                style = if (large) MaterialTheme.typography.titleLarge else MaterialTheme.typography.labelLarge,
                color = if (large) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .shimmer(sweep)
                    .then(if (mode != OrbMode.LISTENING) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier),
            )
        }
    }
}

@Composable
private fun AssistHaptics(mode: OrbMode, failedSteps: Int, failed: Boolean, confirming: Boolean) {
    val haptics = LocalHapticFeedback.current
    var previous by remember { mutableStateOf(mode) }
    LaunchedEffect(mode) {
        if (previous == OrbMode.LISTENING && (mode == OrbMode.TRANSCRIBING || mode == OrbMode.THINKING)) haptics.performHapticFeedback(HapticFeedbackType.GestureEnd)
        previous = mode
    }
    LaunchedEffect(failedSteps) { if (failedSteps > 0) haptics.performHapticFeedback(HapticFeedbackType.Reject) }
    LaunchedEffect(failed) { if (failed) haptics.performHapticFeedback(HapticFeedbackType.Reject) }
    LaunchedEffect(confirming) { if (confirming) haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate) }
}

private fun cardEnter(motion: Motion): EnterTransition = if (motion.reduced) {
    EnterTransition.None
} else {
    fadeIn(spring(stiffness = Spring.StiffnessMediumLow)) +
        scaleIn(spring(dampingRatio = 0.72f, stiffness = 380f), initialScale = 0.9f, transformOrigin = TransformOrigin(0.5f, 1f)) +
        slideInVertically(spring(dampingRatio = 0.8f, stiffness = 380f)) { it / 4 }
}

private fun cardExit(motion: Motion): ExitTransition = if (motion.reduced) {
    ExitTransition.None
} else {
    fadeOut(tween(160, delayMillis = 40)) +
        scaleOut(spring(stiffness = Spring.StiffnessMedium), targetScale = 0.94f, transformOrigin = TransformOrigin(0.5f, 1f)) +
        slideOutVertically(spring(dampingRatio = 1f, stiffness = Spring.StiffnessMedium)) { it / 3 }
}

private fun transcriptOf(phase: VoicePhase, partial: String, input: String?): String = when (phase) {
    VoicePhase.LISTENING, VoicePhase.TRANSCRIBING -> partial
    VoicePhase.THINKING -> input ?: partial
    else -> input.orEmpty()
}
