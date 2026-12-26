package dev.marionette.ui.home

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.foundation.ScrollState
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.marionette.R
import dev.marionette.agent.Note
import dev.marionette.agent.StepStatus
import dev.marionette.agent.ToolStep
import dev.marionette.agent.Turn
import dev.marionette.agent.TurnStatus
import dev.marionette.agent.TurnStep
import dev.marionette.tools.AskChoiceTool
import dev.marionette.tools.CARD_TOOLS
import dev.marionette.tools.ShowInChatTool
import dev.marionette.tools.SuggestRepliesTool
import dev.marionette.ui.Haptic
import dev.marionette.ui.ToolPresentations
import dev.marionette.ui.assist.label
import dev.marionette.ui.components.LocalMotion
import dev.marionette.ui.components.rememberShimmerSweep
import dev.marionette.ui.components.shimmer
import dev.marionette.ui.copyText
import dev.marionette.ui.theme.Space
import dev.marionette.ui.withTap
import kotlin.math.roundToInt

internal data class WorkGroup(val note: Note?, val tools: List<ToolStep>)

private val CHAT_TOOLS = CARD_TOOLS + AskChoiceTool.NAMES + ShowInChatTool.NAME + SuggestRepliesTool.NAME

internal val ToolStep.logged: Boolean get() = tool !in CHAT_TOOLS || status == StepStatus.FAILED || status == StepStatus.DECLINED

internal fun workGroups(steps: List<TurnStep>): List<WorkGroup> = buildList {
    steps.forEach { step ->
        when (step) {
            is Note -> add(WorkGroup(step, emptyList()))
            is ToolStep -> if (step.logged) {
                val open = lastOrNull()
                if (open == null) add(WorkGroup(null, listOf(step))) else set(lastIndex, open.copy(tools = open.tools + step))
            }
        }
    }
}

internal fun workMillis(tools: List<ToolStep>, from: Long): Long? =
    tools.filter { it.at > 0 && it.millis != null }.maxOfOrNull { it.at + it.millis!! }?.let { (it - from).coerceAtLeast(0) }

internal fun Turn.workClosed(): Boolean = (status != TurnStatus.THINKING && status != TurnStatus.WAITING) || reply.length > FOLD_REPLY_CHARS

@Composable
internal fun WorkLog(turn: Turn, live: Boolean) {
    val groups = remember(turn.steps) { workGroups(turn.steps) }
    if (groups.isEmpty()) return
    val tools = groups.flatMap { it.tools }
    val closed = turn.workClosed() && tools.isNotEmpty()
    val single = tools.singleOrNull()?.takeIf { groups.size == 1 && groups[0].note == null }
    var open by rememberSaveable(turn.id) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        Fold(closed) { FoldLine(tools, single?.millis ?: workMillis(tools, turn.id), open) { open = !open } }
        Fold(!closed || open) {
            if (closed && single != null) {
                StepDetail(single, Modifier.padding(bottom = Space.s))
            } else {
                Column {
                    groups.forEachIndexed { index, group ->
                        key(index) {
                            Appear(live) { WorkGroupView(group, past = closed || index < groups.lastIndex, flat = closed && tools.size <= FLAT_TOOLS, live = live) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WorkGroupView(group: WorkGroup, past: Boolean, flat: Boolean, live: Boolean) {
    val folds = past && !flat && group.tools.size > 1
    var open by rememberSaveable { mutableStateOf(false) }
    var all by rememberSaveable { mutableStateOf(false) }
    val hidden = if (all || open || (past && !folds) || group.tools.size <= LIVE_TOOLS) 0 else group.tools.size - LIVE_TOOLS + 1
    Column {
        group.note?.let { NoteQuote(it.text) }
        Fold(folds) { FoldLine(group.tools, workMillis(group.tools, group.tools.firstOrNull()?.at ?: 0), open) { open = !open } }
        Fold(!folds || open) {
            Column {
                Fold(hidden > 0) {
                    Text(
                        pluralStringResource(R.plurals.work_earlier, hidden, hidden),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .padding(start = TEXT_START - Space.s)
                            .clip(MaterialTheme.shapes.small)
                            .clickable(role = Role.Button, onClick = withTap(Haptic.TICK) { all = true })
                            .heightIn(min = 36.dp)
                            .padding(horizontal = Space.s, vertical = Space.s),
                    )
                }
                group.tools.forEachIndexed { index, step ->
                    key(step.callId) {
                        Appear(live) {
                            Fold(index >= hidden) { StepRow(step, first = index == hidden, last = index == group.tools.lastIndex) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FoldLine(tools: List<ToolStep>, millis: Long?, open: Boolean, onClick: () -> Unit) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val faint = MaterialTheme.colorScheme.outline
    val failed = tools.count { it.status == StepStatus.FAILED }
    val single = tools.singleOrNull()
    val title = single?.let { stepTitle(it) } ?: pluralStringResource(R.plurals.work_used, tools.size, tools.size)
    val failure = if (failed > 0) pluralStringResource(R.plurals.work_failed, failed, failed) else null
    val time = millis?.let { workTime(it) }
    val error = MaterialTheme.colorScheme.error
    Row(
        Modifier
            .clip(MaterialTheme.shapes.medium)
            .clickable(role = Role.Button, onClickLabel = stringResource(if (open) R.string.work_hide else R.string.work_show), onClick = withTap(Haptic.TICK, onClick))
            .heightIn(min = 40.dp)
            .padding(end = Space.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy((-6).dp)) {
            tools.map { ToolPresentations.of(it.tool).icon }.distinct().take(MAX_ICONS).forEach { icon ->
                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surface) {
                    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.padding(1.5.dp).size(24.dp)) {
                        Box(contentAlignment = Alignment.Center) { Icon(icon, null, Modifier.size(14.dp), tint = muted) }
                    }
                }
            }
        }
        Spacer(Modifier.width(Space.s))
        Text(
            buildAnnotatedString {
                append(title)
                failure?.let {
                    withStyle(SpanStyle(color = faint)) { append(" · ") }
                    withStyle(SpanStyle(color = error)) { append(it) }
                }
                time?.let { withStyle(SpanStyle(color = faint, fontWeight = FontWeight.Normal)) { append(" · $it") } }
            },
            style = MaterialTheme.typography.labelLarge,
            color = muted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        Chevron(open)
    }
}

@Composable
private fun StepRow(step: ToolStep, first: Boolean, last: Boolean) {
    var open by rememberSaveable { mutableStateOf(false) }
    val running = step.status == StepStatus.RUNNING
    val expandable = !running && (step.args != null || step.result != null)
    val state = stringResource(step.status.label())
    val rail = MaterialTheme.colorScheme.outlineVariant
    val shown = open && expandable
    Column(
        Modifier.fillMaxWidth().drawBehind {
            val x = railX(ICON_BOX.toPx() / 2)
            val middle = ROW_HEIGHT.toPx() / 2
            val gap = ICON_BOX.toPx() / 2
            if (!first) drawLine(rail, Offset(x, 0f), Offset(x, middle - gap), 1.5.dp.toPx())
            if (!last || shown) drawLine(rail, Offset(x, middle + gap), Offset(x, size.height), 1.5.dp.toPx())
        },
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.medium)
                .then(if (expandable) Modifier.clickable(role = Role.Button, onClickLabel = stringResource(if (open) R.string.work_hide else R.string.work_show), onClick = withTap(Haptic.TICK) { open = !open }) else Modifier)
                .heightIn(min = ROW_HEIGHT)
                .semantics(mergeDescendants = true) { stateDescription = state },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(ICON_BOX), contentAlignment = Alignment.Center) { StepIcon(step) }
            Spacer(Modifier.width(TEXT_START - ICON_BOX))
            Text(
                stepTitle(step, faint = MaterialTheme.colorScheme.outline),
                style = MaterialTheme.typography.bodyMedium,
                color = if (step.status == StepStatus.DECLINED) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).shimmer(rememberShimmerSweep(running)),
            )
            when (step.status) {
                StepStatus.FAILED -> Text(state, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(start = Space.s))
                StepStatus.RUNNING -> Unit
                StepStatus.CUT -> Text(state, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.outline, modifier = Modifier.padding(start = Space.s))
                else -> ended(step)?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.outline, modifier = Modifier.padding(start = Space.s)) }
            }
            if (expandable) Chevron(open)
        }
        Fold(shown) { StepDetail(step, Modifier.padding(start = TEXT_START, top = 2.dp, bottom = Space.s)) }
    }
}

@Composable
internal fun StepLine(step: ToolStep) = StepRow(step, first = true, last = true)

@Composable
private fun StepIcon(step: ToolStep) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    when (step.status) {
        StepStatus.RUNNING -> WorkingRing()
        StepStatus.FAILED -> Icon(Icons.Rounded.Error, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.error)
        StepStatus.DECLINED -> Icon(Icons.Rounded.Block, null, Modifier.size(18.dp), tint = muted)
        StepStatus.DONE, StepStatus.CUT -> Icon(ToolPresentations.of(step.tool).icon, null, Modifier.size(18.dp), tint = muted)
    }
}

@Composable
internal fun WorkingRing() {
    if (LocalMotion.current.reduced) {
        CircularProgressIndicator(progress = { 0.7f }, modifier = Modifier.size(18.dp), strokeWidth = 2.5.dp, trackColor = MaterialTheme.colorScheme.outlineVariant)
    } else {
        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.5.dp, trackColor = MaterialTheme.colorScheme.outlineVariant)
    }
}

@Composable
private fun StepDetail(step: ToolStep, modifier: Modifier = Modifier) {
    val command = step.tool in COMMAND_TOOLS
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer, modifier = modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 14.dp, end = Space.xs, top = Space.xs, bottom = Space.m)) {
            step.args?.let { DetailSection(if (command) ToolPresentations.label(step.tool) else stringResource(R.string.work_input), it, mono = command) }
            if (step.args != null && step.result != null) HorizontalDivider(Modifier.padding(top = 10.dp, end = 10.dp), color = MaterialTheme.colorScheme.outlineVariant)
            step.result?.let { DetailSection(stringResource(R.string.work_result), it, mono = command) }
            if (step.args == null && step.result == null) {
                Text(stringResource(R.string.reply_details_missing), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = Space.s))
            }
            if (step.status == StepStatus.FAILED || step.status == StepStatus.DECLINED || step.exitCode != null) {
                Text(
                    listOfNotNull(step.exitCode?.let { stringResource(R.string.work_exit, it) } ?: stringResource(step.status.label()), step.millis?.let { workTime(it, fine = true) }).joinToString(" · "),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (step.status == StepStatus.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = Space.s),
                )
            }
        }
    }
}

@Composable
private fun ended(step: ToolStep): String? =
    listOfNotNull(step.exitCode?.let { stringResource(R.string.work_exit, it) }, step.millis?.let { workTime(it, fine = true) }).joinToString(" · ").ifEmpty { null }

@Composable
private fun Modifier.moreBelow(scroll: ScrollState): Modifier {
    val surface = MaterialTheme.colorScheme.surfaceContainer
    val shade by animateFloatAsState(if (scroll.canScrollForward) 1f else 0f, MaterialTheme.motionScheme.fastEffectsSpec(), label = "moreBelow")
    return drawWithContent {
        drawContent()
        val height = 36.dp.toPx()
        drawRect(Brush.verticalGradient(listOf(Color.Transparent, surface), startY = size.height - height, endY = size.height), Offset(0f, size.height - height), Size(size.width, height), alpha = shade)
    }
}

@Composable
private fun DetailSection(title: String, body: String, mono: Boolean) {
    val context = LocalContext.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        IconButton(onClick = { context.copyText(body) }, modifier = Modifier.size(36.dp)) {
            Icon(Icons.Rounded.ContentCopy, stringResource(R.string.reply_copy), Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    val scroll = rememberScrollState()
    SelectionContainer(Modifier.padding(end = 10.dp).heightIn(max = 200.dp).moreBelow(scroll).verticalScroll(scroll)) {
        Text(
            body,
            style = MaterialTheme.typography.bodySmall.let { if (mono) it.copy(fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 18.sp, letterSpacing = 0.sp) else it.copy(fontSize = 13.sp, lineHeight = 19.sp) },
        )
    }
}

@Composable
internal fun NoteQuote(text: String) {
    val bar = MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium.copy(fontSize = 15.sp, lineHeight = 22.sp),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = Space.xs)
            .drawBehind {
                val width = 4.dp.toPx()
                drawRoundRect(bar, Offset(railX(ICON_BOX.toPx() / 2) - width / 2, 2.dp.toPx()), Size(width, size.height - 4.dp.toPx()), CornerRadius(width / 2))
            }
            .padding(start = TEXT_START, top = 5.dp, bottom = 5.dp),
    )
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.railX(x: Float) = if (layoutDirection == LayoutDirection.Rtl) size.width - x else x

@Composable
private fun Chevron(open: Boolean) {
    val turn by animateFloatAsState(if (open) 90f else 0f, MaterialTheme.motionScheme.fastEffectsSpec(), label = "chevron")
    Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, Modifier.padding(start = 2.dp).size(20.dp).rotate(turn), tint = MaterialTheme.colorScheme.outline)
}

@Composable
private fun stepTitle(step: ToolStep, faint: Color = Color.Unspecified) = buildAnnotatedString {
    val label = ToolPresentations.label(step.tool)
    val summary = step.summary.trim()
    if (summary.isEmpty() || summary == step.tool) {
        append(label)
        return@buildAnnotatedString
    }
    if (step.tool !in COMMAND_TOOLS) withStyle(SpanStyle(color = faint)) { append("$label · ") }
    append(summary)
}

@Composable
private fun workTime(millis: Long, fine: Boolean = false): String {
    val seconds = (millis / 1000.0).roundToInt()
    return when {
        millis < 1000 || (fine && millis < 60_000) -> stringResource(R.string.reply_details_seconds, millis / 1000.0)
        seconds < 60 -> stringResource(R.string.work_seconds, seconds)
        else -> stringResource(R.string.work_minutes, seconds / 60, seconds % 60)
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun Fold(visible: Boolean, content: @Composable () -> Unit) {
    val scheme = MaterialTheme.motionScheme
    AnimatedVisibility(
        visible,
        enter = expandVertically(scheme.defaultEffectsSpec<IntSize>(), expandFrom = Alignment.Top) + fadeIn(scheme.defaultEffectsSpec()),
        exit = shrinkVertically(scheme.defaultEffectsSpec<IntSize>(), shrinkTowards = Alignment.Top) + fadeOut(scheme.fastEffectsSpec()),
    ) { content() }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun Appear(animate: Boolean, content: @Composable () -> Unit) {
    val reduced = LocalMotion.current.reduced
    val state = remember { MutableTransitionState(!animate || reduced).apply { targetState = true } }
    val scheme = MaterialTheme.motionScheme
    AnimatedVisibility(
        state,
        enter = expandVertically(scheme.defaultEffectsSpec<IntSize>(), expandFrom = Alignment.Top) + fadeIn(scheme.defaultEffectsSpec()),
    ) { content() }
}

private val COMMAND_TOOLS = setOf("exec", "process")
private val ICON_BOX = 24.dp
private val TEXT_START = 36.dp
private val ROW_HEIGHT = 40.dp
private const val MAX_ICONS = 3
private const val LIVE_TOOLS = 5
private const val FLAT_TOOLS = 8
private const val FOLD_REPLY_CHARS = 240
