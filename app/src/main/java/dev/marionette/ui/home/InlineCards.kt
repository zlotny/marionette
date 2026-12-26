package dev.marionette.ui.home

import androidx.compose.material.icons.rounded.Check
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.animateBounds
import androidx.compose.ui.layout.LookaheadScope
import androidx.compose.ui.geometry.Rect
import androidx.compose.runtime.key
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import kotlinx.coroutines.delay
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.scaleOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.expandVertically
import androidx.compose.animation.AnimatedVisibility
import dev.marionette.ui.withTap
import dev.marionette.ui.components.rememberTransitions
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Quiz
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import dev.marionette.ui.Haptic
import dev.marionette.R
import dev.marionette.tools.Question
import dev.marionette.tools.Suggestions
import dev.marionette.ui.theme.Space

@Composable
fun QuestionCard(question: Question, active: Boolean, onAnswer: (String) -> Unit) {
    val motion = rememberTransitions()
    var picked by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var other by rememberSaveable { mutableStateOf("") }
    var answered by rememberSaveable { mutableStateOf<String?>(null) }
    val haptics = LocalHapticFeedback.current
    val dim by animateFloatAsState(if (active) 1f else 0.6f, MaterialTheme.motionScheme.defaultEffectsSpec(), label = "answered")
    Surface(shape = CARD_SHAPE, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth().animateContentSize().graphicsLayer { alpha = dim }) {
        Column(Modifier.padding(Space.l), verticalArrangement = Arrangement.spacedBy(Space.s)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Quiz, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                Text(question.question, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(start = Space.s))
            }
            if (question.rank) {
                RankList(question.options, active, onAnswer)
            } else if (question.multiple) {
                question.options.forEach { option ->
                    val checked = option in picked
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 44.dp)
                            .toggleable(checked, enabled = active, role = Role.Checkbox) { haptics.performHapticFeedback(if (it) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff); picked = if (it) picked + option else picked - option },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = checked, onCheckedChange = null, enabled = active)
                        Text(option, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = Space.s))
                    }
                }
            } else {
                question.options.forEach { option ->
                    val chosen = option == answered
                    val container by animateColorAsState(if (chosen) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface, motion.color, label = "option")
                    Surface(
                        onClick = withTap(Haptic.TICK) { answered = option; onAnswer(option) },
                        enabled = active,
                        shape = RoundedCornerShape(16.dp),
                        color = container,
                        contentColor = if (chosen) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(Modifier.heightIn(min = 48.dp).padding(horizontal = Space.l, vertical = Space.s), verticalAlignment = Alignment.CenterVertically) {
                            Text(option, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                            if (chosen) Icon(Icons.Rounded.Check, null, Modifier.size(20.dp))
                        }
                    }
                }
            }
            AnimatedVisibility(question.other && active, enter = expandVertically(motion.size) + fadeIn(motion.effects), exit = shrinkVertically(motion.size) + fadeOut(motion.fast)) {
                OutlinedTextField(
                    value = other,
                    onValueChange = { other = it },
                    placeholder = { Text(stringResource(R.string.question_other)) },
                    shape = RoundedCornerShape(16.dp),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { if (other.isNotBlank() && !question.multiple) onAnswer(other.trim()) }),
                    trailingIcon = if (!question.multiple) {
                        { IconButton(onClick = { onAnswer(other.trim()) }, enabled = other.isNotBlank()) { Icon(Icons.AutoMirrored.Rounded.Send, stringResource(R.string.question_send)) } }
                    } else {
                        null
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            AnimatedVisibility(question.multiple && active, modifier = Modifier.align(Alignment.End), enter = fadeIn(motion.effects) + scaleIn(motion.effects), exit = fadeOut(motion.fast) + scaleOut(motion.fast)) {
                val answer = (picked + listOfNotNull(other.trim().takeIf { it.isNotEmpty() })).joinToString(", ")
                Button(onClick = withTap(Haptic.SEND) { onAnswer(answer) }, enabled = answer.isNotEmpty()) {
                    Text(stringResource(R.string.question_send))
                }
            }
        }
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun RankList(options: List<String>, active: Boolean, onAnswer: (String) -> Unit) {
    val motion = rememberTransitions()
    var order by rememberSaveable { mutableStateOf(options) }
    val bounds = MaterialTheme.motionScheme.defaultSpatialSpec<Rect>()
    Text(stringResource(R.string.question_rank_hint), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    LookaheadScope {
        Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
            order.forEachIndexed { index, option ->
                key(option) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxWidth().animateBounds(this@LookaheadScope, boundsTransform = { _, _ -> bounds }),
                    ) {
                        Row(Modifier.padding(start = Space.m), verticalAlignment = Alignment.CenterVertically) {
                            Text("${index + 1}", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                            Text(option, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = Space.m).weight(1f))
                            IconButton(onClick = withTap(Haptic.TICK) { order = order.swap(index, index - 1) }, enabled = active && index > 0) {
                                Icon(Icons.Rounded.KeyboardArrowUp, stringResource(R.string.question_move_up))
                            }
                            IconButton(onClick = withTap(Haptic.TICK) { order = order.swap(index, index + 1) }, enabled = active && index < order.lastIndex) {
                                Icon(Icons.Rounded.KeyboardArrowDown, stringResource(R.string.question_move_down))
                            }
                        }
                    }
                }
            }
        }
    }
    AnimatedVisibility(active, enter = fadeIn(motion.effects) + scaleIn(motion.effects), exit = fadeOut(motion.fast) + scaleOut(motion.fast)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Button(onClick = withTap(Haptic.SEND) { onAnswer(order.mapIndexed { i, o -> "${i + 1}. $o" }.joinToString("\n")) }) {
                Text(stringResource(R.string.question_send))
            }
        }
    }
}

private fun List<String>.swap(a: Int, b: Int): List<String> = toMutableList().also { val t = it[a]; it[a] = it[b]; it[b] = t }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SuggestionRow(suggestions: Suggestions, onPick: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.s), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
        suggestions.replies.forEachIndexed { index, reply ->
            val shown = remember { Animatable(0f) }
            LaunchedEffect(Unit) {
                delay(index * STAGGER_MILLIS)
                shown.animateTo(1f, spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessMediumLow))
            }
            SuggestionChip(
                onClick = withTap(Haptic.TICK) { onPick(reply) },
                label = { Text(reply, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.graphicsLayer {
                    alpha = shown.value.coerceIn(0f, 1f)
                    val scale = 0.85f + 0.15f * shown.value
                    scaleX = scale
                    scaleY = scale
                    translationY = (1f - shown.value) * 12.dp.toPx()
                },
            )
        }
    }
}

private const val STAGGER_MILLIS = 60L
