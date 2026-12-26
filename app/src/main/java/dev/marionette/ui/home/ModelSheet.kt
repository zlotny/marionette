package dev.marionette.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.marionette.R
import dev.marionette.ui.components.AppSheet
import dev.marionette.agent.Chat
import dev.marionette.agent.ModelStats
import dev.marionette.agent.StepStats
import dev.marionette.llm.AgentModels
import dev.marionette.llm.ModelPrice
import dev.marionette.llm.ModelPrices
import dev.marionette.llm.Provider
import dev.marionette.llm.Thinking
import dev.marionette.settings.AppSettings
import dev.marionette.ui.components.formatSeconds
import dev.marionette.ui.components.formatStepUsd
import dev.marionette.ui.components.formatUsd
import dev.marionette.ui.settings.CommandBox
import dev.marionette.ui.withTap

private val GUTTER = 16.dp
private val MARK = 32.dp

@Composable
fun thinkingLabel(id: String): String = when (Thinking.of(id)) {
    Thinking.OFF -> stringResource(R.string.thinking_off)
    Thinking.LOW -> stringResource(R.string.thinking_low)
    Thinking.MEDIUM -> stringResource(R.string.thinking_medium)
    Thinking.HIGH -> stringResource(R.string.thinking_high)
    Thinking.MAX -> stringResource(R.string.thinking_max)
    null -> if (id.isBlank()) stringResource(R.string.thinking_auto) else id.replaceFirstChar { it.uppercase() }
}

@Composable
private fun thinkingSegment(id: String): String = when (Thinking.of(id)) {
    Thinking.OFF -> stringResource(R.string.thinking_off_short)
    Thinking.MAX -> stringResource(R.string.thinking_max_short)
    null -> stringResource(R.string.thinking_auto_short)
    else -> thinkingLabel(id)
}

fun modelLabel(ref: String): String = ref.substringAfterLast('/')

@Composable
fun modelSubtitle(settings: AppSettings, choice: ModelChoice, agent: AgentModels): String? {
    val ref = agent.resolve(choice.model)
    val model = ref.takeIf { it.isNotBlank() }?.let { AgentModels.shortName(agent.model(it)?.name ?: modelLabel(it)) }
    val thinking = choice.thinking.takeIf { Thinking.of(it) in Thinking.levels(settings.provider) } ?: agent.thinkingFor(choice.model)
    return listOfNotNull(model, thinking.takeIf { it.isNotBlank() }?.let { thinkingLabel(it) }).joinToString(" · ").ifBlank { null }
}

private class StepUsage(val seconds: Double?, val usd: Double?)

private class ModelLine(val ref: String, val title: String, val note: String?, val selected: Boolean, val usage: StepUsage, val onClick: () -> Unit)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelSheet(picker: ModelPicker, settings: AppSettings, chat: Chat, onOpenBackend: () -> Unit, onDismiss: () -> Unit) {
    val models by picker.models.collectAsStateWithLifecycle()
    val prices by picker.prices.collectAsStateWithLifecycle()
    val stats by picker.stats.collectAsStateWithLifecycle()
    val sync by picker.sync.collectAsStateWithLifecycle()
    val known by picker.agentModels.collectAsStateWithLifecycle()
    val agent = picker.agentModels(settings, known)
    val choice = picker.choice(settings, chat)
    var browsing by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(settings.provider, settings.baseUrl, settings.liveProgress) { picker.load() }

    val options = (models as? ModelList.Loaded)?.options.orEmpty()
    val byRef = remember(options) { options.associateBy { it.ref } }
    val paired = settings.provider != Provider.OPENCLAW || settings.liveProgress
    val agentRef = agent.default?.model
    val current = agent.resolve(choice.model)
    val quick = buildList {
        add(agent.resolve(if (settings.provider.isAgent) "" else settings.model))
        add(current)
        if (settings.provider.isAgent && settings.agentModel.isNotBlank()) add(settings.agentModel)
        addAll(picker.recents(settings))
    }.distinct()
    val first = remember(agentRef) { quick }
    val levels = Thinking.levels(settings.provider).filter { level -> byRef[current]?.let { level in it.thinking } ?: true }
    val defaultThinking = agent.thinkingFor(choice.model)
    val thinking = Thinking.of(choice.thinking)?.id ?: defaultThinking
    val usage = stepUsage(stats, prices, settings.provider, thinking)
    val agentTag = stringResource(R.string.model_agent_tag)
    val agentTitle = stringResource(R.string.model_agent_default)
    fun line(ref: String, title: String, note: String? = null, then: () -> Unit = {}) = ModelLine(
        ref = ref,
        title = title,
        note = agentTag.takeIf { ref == agentRef } ?: note,
        selected = ref == current,
        usage = usage(ref),
        onClick = {
            picker.selectModel(if (ref == agentRef) "" else ref)
            then()
        },
    )

    AppSheet(onDismiss, typing = browsing) {
        BackHandler(browsing) { browsing = false }
        AnimatedContent(browsing && paired, transitionSpec = { fadeIn() togetherWith fadeOut() using SizeTransform(clip = false) }, label = "modelPage") { all ->
            if (all) {
                AllModels(models, onBack = { browsing = false }, onRetry = picker::load, line = { option, note -> line(option.ref, option.label, note) { browsing = false } })
                return@AnimatedContent
            }
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = GUTTER).padding(bottom = 16.dp)) {
                Header(paired)
                if (!paired) {
                    Notice(stringResource(R.string.model_pair_needed))
                    OutlinedButton(onClick = withTap(action = onOpenBackend), modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) { Text(stringResource(R.string.model_pair_open)) }
                    return@Column
                }
                ColumnTitles(null)
                Column(Modifier.clip(MaterialTheme.shapes.large).background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
                    (first + quick).distinct().forEach { ref ->
                        ModelRow(line(ref, if (ref.isBlank()) agentTitle else byRef[ref]?.label ?: agent.model(ref)?.name ?: modelLabel(ref)))
                        HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerLow)
                    }
                    Row(
                        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = withTap { browsing = true }).heightIn(min = 52.dp).padding(start = MARK + 12.dp, end = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(stringResource(R.string.model_all), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
                        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.primary)
                    }
                }
                Text(stringResource(R.string.thinking_section), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(start = 8.dp, top = 20.dp, bottom = 8.dp).semantics { heading() })
                ThinkingPicker(levels, thinking, defaultThinking) { picker.selectThinking(if (it == defaultThinking) "" else it) }
                Text(
                    listOfNotNull(
                        defaultThinking.takeIf { it.isNotBlank() }?.let { stringResource(R.string.thinking_agent_default, thinkingLabel(it)) },
                        stringResource(R.string.thinking_body),
                    ).joinToString(" "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 8.dp, end = 8.dp, top = 8.dp),
                )
                SyncStatus(sync, picker::applyThinking)
                AnimatedVisibility(
                    choice.onlyHere,
                    enter = fadeIn(MaterialTheme.motionScheme.defaultEffectsSpec()) + expandVertically(MaterialTheme.motionScheme.defaultSpatialSpec()),
                    exit = fadeOut(MaterialTheme.motionScheme.fastEffectsSpec()) + shrinkVertically(MaterialTheme.motionScheme.defaultSpatialSpec()),
                ) {
                    Column {
                        HorizontalDivider(Modifier.padding(top = 16.dp, bottom = 8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.model_only_here), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f).padding(start = 8.dp))
                            TextButton(onClick = withTap { picker.reset() }) { Text(stringResource(R.string.model_reset)) }
                            FilledTonalButton(onClick = withTap { picker.useInNewChats() }) { Text(stringResource(R.string.model_use_new)) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Header(about: Boolean) {
    var open by rememberSaveable { mutableStateOf(false) }
    Row(Modifier.heightIn(min = 48.dp).padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.model_section), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f).semantics { heading() })
        if (about) IconButton(onClick = withTap { open = !open }) { Icon(Icons.Rounded.Info, stringResource(R.string.model_about), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
    AnimatedVisibility(open) {
        Text(stringResource(R.string.model_latency_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 8.dp, end = 8.dp, bottom = 8.dp))
    }
}

@Composable
private fun AllModels(models: ModelList, onBack: () -> Unit, onRetry: () -> Unit, line: (ModelOption, String?) -> ModelLine) {
    var query by rememberSaveable { mutableStateOf("") }
    val options = (models as? ModelList.Loaded)?.options.orEmpty()
    val groups = remember(options, query) {
        val words = query.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        options.filter { option -> words.all { option.ref.contains(it, true) || option.label.contains(it, true) } }.groupBy { it.ref.substringBefore('/', "") }
    }
    val repeated = remember(options) { options.groupingBy { it.label }.eachCount().filterValues { it > 1 }.keys }
    Column(Modifier.fillMaxWidth().fillMaxHeight().imePadding().padding(horizontal = GUTTER)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = withTap(action = onBack)) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.model_back)) }
            Text(stringResource(R.string.model_all), style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(start = 4.dp).semantics { heading() })
        }
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            leadingIcon = { Icon(Icons.Rounded.Search, null) },
            placeholder = { Text(stringResource(R.string.model_search)) },
            singleLine = true,
            shape = RoundedCornerShape(28.dp),
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        )
        when (models) {
            ModelList.Loading, ModelList.Idle -> Column(Modifier.padding(8.dp)) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Spacer(Modifier.size(8.dp))
                Text(stringResource(R.string.model_loading), style = MaterialTheme.typography.bodySmall)
            }
            is ModelList.Failed -> {
                Notice(stringResource(R.string.model_load_failed) + "\n" + models.message)
                TextButton(onClick = withTap(action = onRetry)) { Text(stringResource(R.string.thinking_check_again)) }
            }
            else -> LazyColumn(contentPadding = PaddingValues(bottom = 24.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding())) {
                if (groups.isEmpty()) item(key = "none") { Text(stringResource(R.string.model_none_found), Modifier.padding(8.dp), style = MaterialTheme.typography.bodyMedium) }
                groups.forEach { (group, items) ->
                    item(key = "group-$group", contentType = "group") { ColumnTitles(groupName(group)) }
                    itemsIndexed(items, key = { _, it -> it.ref }, contentType = { _, _ -> "model" }) { index, option ->
                        val shape = groupShape(index == 0, index == items.lastIndex)
                        Column(Modifier.clip(shape).background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
                            ModelRow(line(option, option.ref.takeIf { option.label in repeated }))
                            if (index < items.lastIndex) HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerLow)
                        }
                    }
                }
            }
        }
    }
}

private fun groupName(prefix: String): String = when (prefix) {
    "openrouter" -> "OpenRouter"
    "openai" -> "OpenAI"
    else -> prefix.replaceFirstChar { it.uppercase() }
}

private fun groupShape(first: Boolean, last: Boolean): Shape {
    val top = if (first) 16.dp else 0.dp
    val bottom = if (last) 16.dp else 0.dp
    return RoundedCornerShape(top, top, bottom, bottom)
}

@Composable
private fun columnWidth(): Dp = with(LocalDensity.current) { 58.sp.toDp() }

@Composable
private fun ColumnTitles(group: String?) {
    val width = columnWidth()
    Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 12.dp, top = if (group == null) 4.dp else 12.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(group.orEmpty(), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).then(if (group == null) Modifier.clearAndSetSemantics { } else Modifier.semantics { heading() }))
        listOf(R.string.model_seconds_column, R.string.model_cost_column).forEach {
            Text(stringResource(it), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline, textAlign = TextAlign.End, maxLines = 1, modifier = Modifier.width(width).clearAndSetSemantics { })
        }
    }
}

@Composable
private fun ModelRow(line: ModelLine) {
    val colors = MaterialTheme.colorScheme
    val width = columnWidth()
    val content = if (line.selected) colors.onSecondaryContainer else colors.onSurface
    val muted = if (line.selected) colors.onSecondaryContainer else colors.onSurfaceVariant
    Row(
        Modifier
            .fillMaxWidth()
            .background(if (line.selected) colors.secondaryContainer else colors.surfaceContainerHigh)
            .selectable(line.selected, role = Role.RadioButton, onClick = withTap(action = line.onClick))
            .heightIn(min = 56.dp)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(MARK)) {
            androidx.compose.animation.AnimatedVisibility(line.selected, enter = scaleIn(initialScale = 0.4f) + fadeIn(), exit = scaleOut(targetScale = 0.4f) + fadeOut()) {
                Icon(Icons.Rounded.Check, null, Modifier.size(20.dp), tint = content)
            }
        }
        Column(Modifier.weight(1f)) {
            Text(line.title, style = MaterialTheme.typography.bodyLarge, color = content, maxLines = 1, overflow = TextOverflow.Ellipsis)
            line.note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        val time = line.usage.seconds?.let(::formatSeconds)
        val cost = line.usage.usd
        val timeSpoken = time?.let { stringResource(R.string.model_time_step, it) }.orEmpty()
        val costSpoken = cost?.let { stringResource(R.string.model_cost_step, formatUsd(it)) }.orEmpty()
        Text(time.orEmpty(), style = MaterialTheme.typography.bodyMedium, color = muted, textAlign = TextAlign.End, maxLines = 1, modifier = Modifier.width(width).semantics { contentDescription = timeSpoken })
        Text(cost?.let(::formatStepUsd).orEmpty(), style = MaterialTheme.typography.bodyMedium, color = muted, textAlign = TextAlign.End, maxLines = 1, modifier = Modifier.width(width).semantics { contentDescription = costSpoken })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ThinkingPicker(levels: List<Thinking>, selected: String, default: String, onSelect: (String) -> Unit) {
    val ids = levels.map { it.id }.let { if (default in it) it else listOf(default) + it }
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        ids.forEachIndexed { index, id ->
            val label = thinkingLabel(id)
            SegmentedButton(
                selected = id == selected,
                onClick = withTap { onSelect(id) },
                shape = SegmentedButtonDefaults.itemShape(index, ids.size),
                contentPadding = PaddingValues(horizontal = 4.dp),
                icon = {},
                label = {
                    Text(
                        thinkingSegment(id),
                        maxLines = 1,
                        softWrap = false,
                        autoSize = TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = 14.sp, stepSize = 0.5.sp),
                        modifier = Modifier.semantics { contentDescription = label },
                    )
                },
            )
        }
    }
}

@Composable
private fun SyncStatus(sync: ThinkingSync, onRetry: () -> Unit) {
    AnimatedContent(sync, contentKey = { it::class }, transitionSpec = { fadeIn() togetherWith fadeOut() using SizeTransform(clip = false) }, label = "sync") { state ->
        Column(Modifier.padding(top = if (state == ThinkingSync.Idle) 0.dp else 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when (state) {
                ThinkingSync.Applying -> LinearProgressIndicator(Modifier.fillMaxWidth())
                is ThinkingSync.NeedsApproval -> {
                    Notice(stringResource(R.string.thinking_approval_body))
                    CommandBox("openclaw devices approve ${state.requestId}")
                    TextButton(onClick = withTap(action = onRetry)) { Text(stringResource(R.string.thinking_check_again)) }
                }
                is ThinkingSync.Failed -> Notice(stringResource(R.string.thinking_failed) + "\n" + state.message)
                ThinkingSync.Idle -> Unit
            }
        }
    }
}

@Composable
private fun Notice(text: String) {
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSecondaryContainer, modifier = Modifier.padding(16.dp))
    }
}

@Composable
private fun stepUsage(stats: Map<String, StepStats>, prices: Map<String, ModelPrice>, provider: Provider, thinking: String): (String) -> StepUsage {
    val fallback = remember(stats, provider) {
        val measured = ModelStats.merge(ModelStats.forProvider(stats, provider.name))
        val defaultInput = if (provider.isAgent) AGENT_INPUT_TOKENS else PLAIN_INPUT_TOKENS
        (measured?.inputTokens?.takeUnless { provider.isAgent } ?: defaultInput) to (measured?.outputTokens ?: DEFAULT_OUTPUT_TOKENS)
    }
    return remember(stats, prices, provider, thinking) {
        { ref ->
            val perLevel = ModelStats.forModel(stats, provider.name, ref)
            val merged = ModelStats.merge(perLevel.values)
            val input = merged?.inputTokens?.takeUnless { provider.isAgent } ?: fallback.first
            StepUsage(
                seconds = (perLevel[thinking] ?: merged)?.let { it.millis / 1000 },
                usd = ref.takeIf { it.isNotBlank() }?.let { ModelPrices.find(prices, it, provider) }?.request(input.toInt(), (merged?.outputTokens ?: fallback.second).toInt()),
            )
        }
    }
}

private const val AGENT_INPUT_TOKENS = 12_000.0
private const val PLAIN_INPUT_TOKENS = 4_000.0
private const val DEFAULT_OUTPUT_TOKENS = 300.0
