package dev.marionette.ui.assist

import androidx.compose.animation.core.snap
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.material3.FilledTonalButton
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.onSizeChanged
import dev.marionette.ui.Haptic
import dev.marionette.ui.withTap
import androidx.compose.animation.core.animateFloatAsState
import dev.marionette.ui.OpenTarget
import dev.marionette.ui.MainActivity
import dev.marionette.ui.AppRequests
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.Brush
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.material3.Text
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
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
import dev.marionette.settings.TextSize
import dev.marionette.ui.components.LocalMotion
import dev.marionette.ui.theme.scaled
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
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private const val AUTO_HIDE_MILLIS = 5_000L
private const val SCREEN_ON_IDLE_MILLIS = 120_000L
private const val NEVER_ENGAGED_MILLIS = 8_000L
private const val FOLLOW_UP_HIDE_MILLIS = 600L
private const val FALSE_WAKE_WINDOW_MILLIS = 15_000L
private val FOG_BELOW = 36.dp
private val FOG_FADE = 150.dp
private const val COMPACT_WIDTH = 330
private const val REPLY_SHARE = 0.42f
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
    var closing by remember { mutableStateOf<FrameState?>(null) }

    fun close(how: FrameState, action: () -> Unit) {
        if (closing != null) return
        closing = how
        if (motion.reduced) return action()
        visible.targetState = false
        scope.launch {
            delay(if (how == FrameState.CANCEL) FrameMotion.CANCEL_MILLIS else FrameMotion.CLOSE_MILLIS)
            action()
        }
    }
    val dismiss = { close(FrameState.CLOSE, onDismiss) }
    val cancel = {
        haptics.performHapticFeedback(HapticFeedbackType.Reject)
        onCancelTurn()
        close(FrameState.CANCEL, onDismiss)
    }
    val currentDismiss by rememberUpdatedState(dismiss)

    val cancelAtShow = remember { voice.lastCancelAt }
    LaunchedEffect(voice.phase) { if (!voice.phase.idle) engaged = true }
    LaunchedEffect(voice.lastCancelAt) { if (voice.lastCancelAt != cancelAtShow) close(FrameState.CANCEL, onDismiss) }
    LaunchedEffect(engaged, busy) {
        if (engaged && !busy) {
            delay(if (MainActivity.chatOnScreen || (followUp && turn == null)) FOLLOW_UP_HIDE_MILLIS else AUTO_HIDE_MILLIS)
            currentDismiss()
        }
    }
    DisposableEffect(busy) {
        view.keepScreenOn = busy
        OverlayScreen.heldOn = busy
        onDispose {
            view.keepScreenOn = false
            OverlayScreen.heldOn = false
        }
    }
    LaunchedEffect(busy, turn?.steps?.size, turn?.reply?.length) {
        if (busy) {
            view.keepScreenOn = true
            OverlayScreen.heldOn = true
            delay(SCREEN_ON_IDLE_MILLIS)
            view.keepScreenOn = false
            OverlayScreen.heldOn = false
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

    val settings by graph.settings.settings.collectAsStateWithLifecycle()
    val enabled = closing == null
    val failed = turn?.status == TurnStatus.FAILED
    val finished = turn != null && turn.status != TurnStatus.THINKING
    val partialNow = VoiceBus.status.value.partial
    val nextRequest = confirmation == null && finished && when (mode) {
        OrbMode.LISTENING, OrbMode.TRANSCRIBING -> true
        OrbMode.THINKING -> partialNow.isNotBlank() && partialNow != turn?.input
        else -> false
    }
    val current = turn.takeIf { !nextRequest }
    val reply = current?.reply.orEmpty()
    val previousReply = turn?.reply?.takeIf { nextRequest }.orEmpty()
    val steps = current?.steps.orEmpty()
    val tools = steps.filterIsInstance<ToolStep>()
    val answered = reply.isNotBlank() && mode != OrbMode.LISTENING
    val frameState = closing ?: when {
        confirmation != null -> if (mode == OrbMode.SPEAKING) FrameState.SPEAK else FrameState.ASK
        mode == OrbMode.LISTENING -> FrameState.LISTEN
        failed && !nextRequest -> FrameState.ERROR
        mode == OrbMode.TRANSCRIBING || mode == OrbMode.THINKING -> FrameState.THINK
        mode == OrbMode.SPEAKING -> FrameState.SPEAK
        else -> FrameState.CLOSE
    }
    val density = LocalDensity.current
    var contentHeight by remember { mutableIntStateOf(0) }
    val fogHeight by animateFloatAsState(contentHeight.toFloat(), if (motion.reduced) snap() else spring(dampingRatio = 1f, stiffness = 220f), label = "fog")
    val fogBelow = WindowInsets.safeDrawing.getBottom(density) + with(density) { FOG_BELOW.toPx() }
    val fogFade = with(density) { FOG_FADE.toPx() }
    val fog = MaterialTheme.colorScheme.surface

    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .drawBehind {
                    val solid = minOf(fogHeight + fogBelow, size.height)
                    val height = minOf(solid + fogFade, size.height)
                    val fade = (height - solid) / height
                    drawRect(
                        Brush.verticalGradient(
                            0f to fog.copy(alpha = 0f),
                            fade * 0.3f to fog.copy(alpha = 0.18f),
                            fade * 0.6f to fog.copy(alpha = 0.58f),
                            fade * 0.85f to fog.copy(alpha = 0.9f),
                            fade to fog.copy(alpha = 0.985f),
                            1f to fog,
                            startY = size.height - height,
                            endY = size.height,
                        ),
                        topLeft = Offset(0f, size.height - height),
                        size = Size(size.width, height),
                        alpha = scrim.value,
                    )
                }
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, enabled = enabled, onClick = dismiss)
                .clearAndSetSemantics {},
        )
        VoiceFrame(frameState, settings.overlayStyle, Modifier.fillMaxSize())
        transition.AnimatedVisibility(
            visible = { it },
            enter = contentEnter(motion),
            exit = contentExit(motion),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.safeDrawing),
        ) {
            BoxWithConstraints(
                Modifier
                    .widthIn(max = 584.dp)
                    .fillMaxWidth()
                    .offset { IntOffset(0, drag.value.roundToInt()) }
                    .draggable(
                        orientation = Orientation.Vertical,
                        enabled = enabled,
                        state = rememberDraggableState { delta -> scope.launch { drag.snapTo((drag.value + delta).coerceAtLeast(0f)) } },
                        onDragStopped = { velocity ->
                            if (drag.value > dragThreshold || velocity > DRAG_FLING_VELOCITY) dismiss() else drag.animateTo(0f, spring(dampingRatio = 0.8f))
                        },
                    )
                    .padding(start = 28.dp, end = 28.dp, top = 28.dp, bottom = 20.dp),
            ) {
                val compact = maxWidth < COMPACT_WIDTH.dp
                val replyHeight = maxHeight * REPLY_SHARE
                MaterialTheme(typography = MaterialTheme.typography.scaled(settings.overlayText.overlayScale)) {
                CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
                Column(Modifier.fillMaxWidth().onSizeChanged { contentHeight = it.height }) {
                    val effects = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
                    val quick = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
                    AnimatedContent(
                        confirmation,
                        contentKey = { it?.id },
                        transitionSpec = { fadeIn(effects) togetherWith fadeOut(quick) using SizeTransform(clip = false) },
                        label = "header",
                    ) { request ->
                        Column(Modifier.fillMaxWidth()) {
                            if (request != null) {
                                Text(stringResource(R.string.confirm_say_yes_no), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(request.prompt, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive })
                            } else {
                                val partial by remember { VoiceBus.status.map { it.partial }.distinctUntilChanged() }.collectAsStateWithLifecycle(remember { VoiceBus.status.value.partial })
                                val heard by remember { VoiceBus.hearing.map { it.voice }.distinctUntilChanged() }.collectAsStateWithLifecycle(false)
                                val transcript = transcriptOf(voice.phase, partial, current?.input)
                                var lastPrevious by remember { mutableStateOf(previousReply) }
                                if (previousReply.isNotBlank()) lastPrevious = previousReply
                                AnimatedVisibility(previousReply.isNotBlank(), enter = fadeIn(effects) + expandVertically(), exit = fadeOut(quick) + shrinkVertically()) {
                                    Text(
                                        lastPrevious,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(bottom = 12.dp).clearAndSetSemantics {},
                                    )
                                }
                                AnimatedVisibility(!answered, enter = fadeIn(effects) + expandVertically(), exit = fadeOut(quick) + shrinkVertically()) {
                                    PhaseLabel(mode, idleHint = turn == null, big = transcript.isBlank(), motion = motion, heard = heard)
                                }
                                if (transcript.isNotBlank()) {
                                    TranscriptText(
                                        transcript,
                                        style = if (answered) {
                                            MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        } else {
                                            MaterialTheme.typography.titleLarge.copy(color = MaterialTheme.colorScheme.onSurface)
                                        },
                                        maxLines = if (answered) 2 else 4,
                                        animate = !motion.reduced,
                                        shimmer = rememberShimmerSweep(mode == OrbMode.TRANSCRIBING),
                                    )
                                }
                                AnimatedVisibility(mode == OrbMode.LISTENING && transcript.isBlank(), enter = fadeIn(effects) + expandVertically(), exit = fadeOut(quick) + shrinkVertically()) {
                                    VoiceWave(Modifier.fillMaxWidth().padding(top = 8.dp).height(44.dp))
                                }
                            }
                        }
                    }
                    Column(
                        Modifier
                            .weight(1f, fill = false)
                            .verticalScroll(rememberScrollState())
                            .animateContentSize(MaterialTheme.motionScheme.defaultSpatialSpec()),
                    ) {
                        AnimatedVisibility(
                            visible = confirmation == null && tools.isNotEmpty() && mode != OrbMode.LISTENING && (mode == OrbMode.THINKING || reply.isBlank()),
                            enter = fadeIn() + expandVertically(MaterialTheme.motionScheme.defaultSpatialSpec()),
                            exit = fadeOut() + shrinkVertically(MaterialTheme.motionScheme.defaultSpatialSpec()),
                        ) { StepList(tools, Modifier.padding(top = 14.dp)) }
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
                            if (text != null) Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 12.dp))
                        }
                        var lastReply by remember { mutableStateOf(reply) }
                        if (reply.isNotBlank()) lastReply = reply
                        AnimatedVisibility(
                            visible = answered && confirmation == null,
                            enter = fadeIn(tween(200)) + expandVertically(MaterialTheme.motionScheme.defaultSpatialSpec()),
                            exit = fadeOut(tween(120)) + shrinkVertically(),
                        ) {
                            key(turn?.id) {
                                ReplyText(
                                    lastReply,
                                    speaking = mode == OrbMode.SPEAKING,
                                    color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                                    maxHeight = replyHeight,
                                    modifier = Modifier.padding(top = 8.dp).then(
                                        if (finished && mode != OrbMode.SPEAKING) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier,
                                    ),
                                )
                            }
                        }
                        var lastRequest by remember { mutableStateOf(confirmation) }
                        if (confirmation != null) lastRequest = confirmation
                        AnimatedVisibility(confirmation != null, enter = fadeIn() + scaleIn(initialScale = 0.9f) + expandVertically(), exit = fadeOut() + shrinkVertically()) {
                            val request = lastRequest ?: return@AnimatedVisibility
                            Row(Modifier.padding(top = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                FilledTonalButton(
                                    onClick = {
                                        haptics.performHapticFeedback(HapticFeedbackType.Reject)
                                        graph.confirmations.answer(request.id, false)
                                    },
                                    shapes = ButtonDefaults.shapes(),
                                    modifier = Modifier.weight(1f).heightIn(min = 60.dp),
                                ) { Text(stringResource(R.string.confirm_no), style = MaterialTheme.typography.titleMedium) }
                                Button(
                                    onClick = {
                                        haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                                        graph.confirmations.answer(request.id, true)
                                    },
                                    shapes = ButtonDefaults.shapes(),
                                    modifier = Modifier.weight(1f).heightIn(min = 60.dp),
                                ) { Text(stringResource(R.string.confirm_yes), style = MaterialTheme.typography.titleMedium) }
                            }
                        }
                        AnimatedVisibility(askFalse, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
                            Column(Modifier.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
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
                    Row(Modifier.fillMaxWidth().padding(top = 20.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        val plain = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        FilledTonalIconButton(
                            onClick = cancel,
                            enabled = enabled,
                            shapes = IconButtonDefaults.shapes(),
                            modifier = Modifier.size(48.dp),
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = MaterialTheme.colorScheme.errorContainer,
                                contentColor = MaterialTheme.colorScheme.onErrorContainer,
                            ),
                        ) { Icon(Icons.Rounded.Close, stringResource(R.string.home_cancel)) }
                        val controls = !askFalse && confirmation == null
                        val show = fadeIn() + scaleIn(initialScale = 0.6f)
                        val hide = fadeOut() + scaleOut(targetScale = 0.6f)
                        AnimatedVisibility(fromWake && controls, enter = show, exit = hide) {
                            FilledTonalIconButton(onClick = withTap { askFalse = true }, enabled = enabled, shapes = IconButtonDefaults.shapes(), modifier = Modifier.size(48.dp), colors = plain) {
                                Icon(Icons.Rounded.Flag, stringResource(R.string.overlay_false_wake))
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        AnimatedVisibility(controls && (voice.phase == VoicePhase.LISTENING || voice.phase.idle), enter = show, exit = hide) {
                            FilledTonalIconButton(
                                onClick = withTap {
                                    if (voice.phase == VoicePhase.LISTENING) VoiceService.send(context, VoiceService.ACTION_HOLD_FOR_ATTACH)
                                    openApp(OpenTarget.ATTACH)
                                },
                                enabled = enabled,
                                shapes = IconButtonDefaults.shapes(),
                                modifier = Modifier.size(48.dp),
                                colors = plain,
                            ) { Icon(Icons.Rounded.Add, stringResource(R.string.overlay_attach)) }
                        }
                        AnimatedVisibility(controls, enter = show, exit = hide) {
                            FilledTonalIconButton(onClick = withTap { openApp(OpenTarget.KEYBOARD) }, enabled = enabled, shapes = IconButtonDefaults.shapes(), modifier = Modifier.size(48.dp), colors = plain) {
                                Icon(Icons.Rounded.Keyboard, stringResource(R.string.overlay_keyboard))
                            }
                        }
                        val action = when {
                            !controls || !enabled -> null
                            voice.phase == VoicePhase.LISTENING -> MainAction.SEND
                            voice.speaking -> MainAction.SILENCE
                            else -> null
                        }
                        AnimatedContent(
                            action,
                            transitionSpec = {
                                if (motion.reduced) {
                                    EnterTransition.None togetherWith ExitTransition.None
                                } else {
                                    (fadeIn(tween(150)) + scaleIn(initialScale = 0.8f)) togetherWith (fadeOut(tween(120)) + scaleOut(targetScale = 0.8f)) using SizeTransform(clip = false)
                                }
                            },
                            contentAlignment = Alignment.CenterEnd,
                            label = "action",
                        ) { shown ->
                            when (shown) {
                                MainAction.SEND -> SendNowButton(compact, withTap(Haptic.SEND) { VoiceService.send(context, VoiceService.ACTION_SEND_NOW) })
                                MainAction.SILENCE -> SilenceButton {
                                    haptics.performHapticFeedback(HapticFeedbackType.ToggleOff)
                                    VoiceService.send(context, VoiceService.ACTION_SILENCE)
                                }
                                null -> Unit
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

private val TextSize.overlayScale: Float
    get() = when (this) {
        TextSize.SMALL -> 0.88f
        TextSize.NORMAL -> 1f
        TextSize.LARGE -> 1.3f
    }

private enum class MainAction { SEND, SILENCE }

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SendNowButton(compact: Boolean, onClick: () -> Unit) {
    Button(onClick = onClick, shapes = ButtonDefaults.shapes(), contentPadding = PaddingValues(horizontal = 18.dp), modifier = Modifier.heightIn(min = 56.dp)) {
        if (!compact) {
            Icon(Icons.AutoMirrored.Rounded.Send, null, Modifier.size(ButtonDefaults.IconSize))
            Spacer(Modifier.size(ButtonDefaults.IconSpacing))
        }
        Text(stringResource(R.string.overlay_send_now), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SilenceButton(onClick: () -> Unit) {
    Button(
        onClick = onClick,
        shapes = ButtonDefaults.shapes(),
        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError),
        contentPadding = PaddingValues(horizontal = 18.dp),
        modifier = Modifier.heightIn(min = 56.dp),
    ) {
        Icon(Icons.AutoMirrored.Rounded.VolumeOff, null, Modifier.size(ButtonDefaults.IconSize))
        Spacer(Modifier.size(ButtonDefaults.IconSpacing))
        Text(stringResource(R.string.overlay_silence), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun PhaseLabel(mode: OrbMode, idleHint: Boolean, big: Boolean, motion: Motion, heard: Boolean) {
    val text = when (mode) {
        OrbMode.LISTENING -> stringResource(if (heard && big) R.string.overlay_hearing else R.string.overlay_listening)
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

private fun contentEnter(motion: Motion): EnterTransition = if (motion.reduced) {
    EnterTransition.None
} else {
    fadeIn(spring(stiffness = Spring.StiffnessMediumLow)) + slideInVertically(spring(dampingRatio = 0.85f, stiffness = 380f)) { it / 5 }
}

private fun contentExit(motion: Motion): ExitTransition = if (motion.reduced) {
    ExitTransition.None
} else {
    fadeOut(tween(200)) + slideOutVertically(spring(dampingRatio = 1f, stiffness = Spring.StiffnessMedium)) { it / 5 }
}

private fun transcriptOf(phase: VoicePhase, partial: String, input: String?): String = when (phase) {
    VoicePhase.LISTENING, VoicePhase.TRANSCRIBING -> partial
    VoicePhase.THINKING -> input ?: partial
    else -> input.orEmpty()
}

object OverlayScreen {
    @Volatile var heldOn = false
}
