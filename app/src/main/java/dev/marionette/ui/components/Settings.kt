package dev.marionette.ui.components

import androidx.compose.foundation.shape.RoundedCornerShape

import dev.marionette.ui.withTap
import androidx.compose.material3.SliderDefaults
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.key
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.togetherWith
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import dev.marionette.R
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface

private val ROW_GAP = 12.dp
private const val ROW_FADE_MILLIS = 260
private val DIGITS = Regex("[0-9.,:%]")

@Composable
private fun Supporting(text: String, content: @Composable (String) -> Unit) {
    val enter = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val exit = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    AnimatedContent(
        text,
        contentKey = { it.replace(DIGITS, "") },
        transitionSpec = { fadeIn(enter) togetherWith fadeOut(exit) using SizeTransform(clip = false) },
        label = "supporting",
    ) { content(it) }
}

class SettingsGroupScope internal constructor() {
    internal val items = mutableListOf<@Composable (index: Int, count: Int) -> Unit>()

    fun item(content: @Composable (index: Int, count: Int) -> Unit) {
        items += content
    }
}

@Composable
fun SettingsGroup(title: String?, modifier: Modifier = Modifier, block: SettingsGroupScope.() -> Unit) {
    val scope = SettingsGroupScope().apply(block)
    var settled by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { settled = true }
    Column(modifier) {
        if (title != null) {
            val flash = rememberFlash(title)
            Text(
                title,
                style = MaterialTheme.typography.labelLarge,
                color = flash.tint(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.onSurface),
                modifier = flash.modifier.padding(start = 16.dp, bottom = 8.dp, top = 8.dp).semantics { heading() },
            )
        }
        Column(Modifier.animateContentSize(MaterialTheme.motionScheme.defaultSpatialSpec()), verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
            scope.items.forEachIndexed { index, item ->
                key(index) {
                    val shown = remember { Animatable(if (settled) 0f else 1f) }
                    LaunchedEffect(Unit) { shown.animateTo(1f, tween(ROW_FADE_MILLIS)) }
                    Box(Modifier.graphicsLayer { alpha = shown.value }) { item(index, scope.items.size) }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SettingsRow(
    index: Int,
    count: Int,
    headline: String,
    supporting: String? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    tapHaptic: Boolean = true,
    supportingColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    onClick: (() -> Unit)? = null,
) {
    val flash = rememberFlash(headline)
    val tapFeedback = LocalHapticFeedback.current
    val container = flash.tint(ListItemDefaults.segmentedColors().containerColor, MaterialTheme.colorScheme.primary)
    if (onClick == null) {
        Surface(
            shape = ListItemDefaults.segmentedShapes(index, count).shape,
            color = container,
            modifier = modifier.then(flash.modifier).fillMaxWidth(),
        ) {
            Row(Modifier.heightIn(min = if (supporting == null) 56.dp else 72.dp).padding(ListItemDefaults.ContentPadding), verticalAlignment = Alignment.CenterVertically) {
                leading?.let {
                    it()
                    Spacer(Modifier.size(ROW_GAP))
                }
                Column(Modifier.weight(1f)) {
                    Text(headline, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                    supporting?.let { Supporting(it) { text -> Text(text, style = MaterialTheme.typography.bodyMedium, color = supportingColor) } }
                }
                trailing?.let {
                    Spacer(Modifier.size(ROW_GAP))
                    it()
                }
            }
        }
        return
    }
    SegmentedListItem(
        onClick = {
            if (tapHaptic) tapFeedback.performHapticFeedback(HapticFeedbackType.VirtualKey)
            onClick()
        },
        shapes = ListItemDefaults.segmentedShapes(index, count),
        enabled = enabled,
        leadingContent = leading,
        trailingContent = trailing,
        supportingContent = supporting?.let { { Supporting(it) { text -> Text(text, color = supportingColor) } } },
        verticalAlignment = Alignment.CenterVertically,
        colors = ListItemDefaults.segmentedColors(containerColor = container),
        modifier = modifier.then(flash.modifier),
    ) {
        Text(headline)
    }
}

@Composable
fun SwitchRow(
    index: Int,
    count: Int,
    headline: String,
    supporting: String? = null,
    checked: Boolean,
    leading: (@Composable () -> Unit)? = null,
    enabled: Boolean = true,
    debug: Boolean = false,
    onCheckedChange: (Boolean) -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    SettingsRow(
        index = index,
        count = count,
        headline = headline,
        supporting = supporting,
        leading = leading,
        enabled = enabled,
        modifier = Modifier.semantics { role = Role.Switch; toggleableState = ToggleableState(checked) },
        tapHaptic = false,
        trailing = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (debug) DebugPill()
                Switch(checked = checked, onCheckedChange = null, enabled = enabled)
            }
        },
        onClick = {
            haptics.performHapticFeedback(if (checked) HapticFeedbackType.ToggleOff else HapticFeedbackType.ToggleOn)
            onCheckedChange(!checked)
        },
    )
}

private val DEBUG_PILL_COLOR = Color(0xFFC2410C)

@Composable
fun DebugPill() {
    Text(
        stringResource(R.string.debug_pill),
        style = MaterialTheme.typography.labelMedium,
        color = Color.White,
        maxLines = 1,
        modifier = Modifier.clip(CircleShape).background(DEBUG_PILL_COLOR).padding(horizontal = 10.dp, vertical = 4.dp),
    )
}

@Composable
fun SettingsIcon(icon: ImageVector, container: Color = MaterialTheme.colorScheme.primaryContainer, content: Color = MaterialTheme.colorScheme.onPrimaryContainer) {
    val effects = MaterialTheme.motionScheme.defaultEffectsSpec<Color>()
    val fill by animateColorAsState(container, effects, label = "iconFill")
    val tint by animateColorAsState(content, effects, label = "iconTint")
    Box(Modifier.size(40.dp).clip(CircleShape).background(fill), contentAlignment = Alignment.Center) {
        Crossfade(icon, animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec(), label = "icon") {
            Icon(it, null, Modifier.size(24.dp), tint = tint)
        }
    }
}

@Composable
fun RadioCardRow(
    index: Int,
    count: Int,
    headline: String,
    supporting: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    SettingsRow(
        index, count,
        headline = headline,
        supporting = supporting,
        leading = { RadioButton(selected = selected, onClick = null) },
        modifier = Modifier.semantics { role = Role.RadioButton; this.selected = selected },
        tapHaptic = false,
        onClick = {
            haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
            onClick()
        },
    )
}

data class ChoiceDetail(val text: String, val badge: String? = null)

@Composable
fun <T> ChoiceRow(
    index: Int,
    count: Int,
    headline: String,
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    leading: (@Composable () -> Unit)? = null,
    enabled: Boolean = true,
    describe: (@Composable (T) -> ChoiceDetail?)? = null,
    trailing: (@Composable (T) -> Unit)? = null,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    val selectedLabel = options.firstOrNull { it.first == selected }?.second
    val selectedDetail = describe?.invoke(selected)?.text
    SettingsRow(
        index, count,
        headline = headline,
        supporting = listOfNotNull(selectedLabel, selectedDetail).joinToString("\n").ifBlank { null },
        leading = leading,
        enabled = enabled,
        onClick = { open = true },
    )
    if (open) ChoiceDialog(headline, options, selected, { onSelect(it); open = false }, { open = false }, describe, trailing)
}

@Composable
fun <T> ChoiceDialog(
    headline: String,
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    onDismiss: () -> Unit,
    describe: (@Composable (T) -> ChoiceDetail?)? = null,
    trailing: (@Composable (T) -> Unit)? = null,
) {
    val haptics = LocalHapticFeedback.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(headline) },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp).selectableGroup()) {
                items(options) { (value, label) ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 56.dp)
                            .selectable(
                                selected = value == selected,
                                role = Role.RadioButton,
                                onClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                                    onSelect(value)
                                },
                            ),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = value == selected, onClick = null)
                        val detail = describe?.invoke(value)
                        Column(Modifier.weight(1f).padding(start = 16.dp, top = 8.dp, bottom = 8.dp)) {
                            Text(label, style = MaterialTheme.typography.bodyLarge)
                            detail?.let {
                                Text(it.text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                it.badge?.let { badge -> ChoiceBadge(badge) }
                            }
                        }
                        trailing?.invoke(value)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
fun <T> MultiChoiceRow(
    index: Int,
    count: Int,
    headline: String,
    options: List<Pair<T, String>>,
    selected: List<T>,
    onChange: (List<T>) -> Unit,
    none: String,
    leading: (@Composable () -> Unit)? = null,
    label: (index: Int, name: String) -> String = { _, name -> name },
) {
    var open by rememberSaveable { mutableStateOf(false) }
    SettingsRow(
        index, count,
        headline = headline,
        supporting = selected.mapNotNull { value -> options.firstOrNull { it.first == value }?.second }
            .mapIndexed(label).joinToString().ifBlank { none },
        leading = leading,
        onClick = { open = true },
    )
    if (open) {
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(headline) },
            text = {
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(options) { (value, label) ->
                        val checked = value in selected
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 56.dp)
                                .toggleable(
                                    value = checked,
                                    role = Role.Checkbox,
                                    onValueChange = { on -> onChange(if (on) selected + value else selected - value) },
                                ),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = checked, onCheckedChange = null)
                            Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 16.dp))
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { open = false }) { Text(stringResource(R.string.action_done)) } },
        )
    }
}

@Composable
private fun ChoiceBadge(text: String) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.tertiaryContainer,
        modifier = Modifier.padding(top = 4.dp),
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onTertiaryContainer,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SliderRow(
    index: Int,
    count: Int,
    headline: String,
    valueLabel: String,
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    supporting: String? = null,
    onValueChangeFinished: () -> Unit = {},
) {
    val haptics = LocalHapticFeedback.current
    val flash = rememberFlash(headline)
    SettingsCard(index, count, flash) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(headline, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                Text(valueLabel, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            }
            supporting?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            Slider(
                value = value,
                onValueChange = {
                    if (steps > 0) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                    onValueChange(it)
                },
                valueRange = valueRange,
                steps = steps,
                onValueChangeFinished = onValueChangeFinished,
                colors = if (steps > MAX_VISIBLE_TICKS) {
                    SliderDefaults.colors(activeTickColor = Color.Transparent, inactiveTickColor = Color.Transparent)
                } else {
                    SliderDefaults.colors()
                },
                modifier = Modifier.semantics { stateDescription = valueLabel },
            )
        }
    }
}

@Composable
fun SettingsNote(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(horizontal = 16.dp),
    )
}

@Composable
fun TextRow(
    index: Int,
    count: Int,
    headline: String,
    value: String,
    onSave: (String) -> Unit,
    leading: (@Composable () -> Unit)? = null,
    label: String = headline,
    maxLength: Int = Int.MAX_VALUE,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    SettingsRow(index, count, headline = headline, supporting = value, leading = leading, onClick = { open = true })
    if (open) {
        TextDialog(
            title = headline,
            initial = value,
            label = label,
            maxLength = maxLength,
            onDismiss = { open = false },
            onSave = {
                onSave(it)
                open = false
            },
        )
    }
}

@Composable
fun TextDialog(
    title: String,
    initial: String,
    label: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
    maxLength: Int = Int.MAX_VALUE,
    capitalization: KeyboardCapitalization = KeyboardCapitalization.Words,
) {
    var draft by remember { mutableStateOf(TextFieldValue(initial, TextRange(0, initial.length))) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = draft,
                onValueChange = { if (it.text.length <= maxLength) draft = it },
                label = { Text(label) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = capitalization),
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
        },
        confirmButton = {
            TextButton(onClick = { onSave(draft.text.trim()) }, enabled = draft.text.isNotBlank()) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun settingsPanelColor(): Color = ListItemDefaults.segmentedColors().containerColor

@Composable
fun SettingsPanel(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Surface(shape = RoundedCornerShape(PANEL_RADIUS), color = settingsPanelColor(), modifier = modifier, content = content)
}

private val PANEL_RADIUS = 28.dp

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SettingsCard(index: Int, count: Int, flash: Flash? = null, content: @Composable ColumnScope.() -> Unit) {
    val base = ListItemDefaults.segmentedColors().containerColor
    Surface(
        shape = ListItemDefaults.segmentedShapes(index, count).shape,
        color = flash?.tint(base, MaterialTheme.colorScheme.primary) ?: base,
        modifier = (flash?.modifier ?: Modifier).fillMaxWidth(),
    ) {
        Column(content = content)
    }
}

@Composable
fun NestedRow(
    headline: String,
    supporting: String? = null,
    icon: ImageVector,
    enabled: Boolean = true,
    trailing: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    val alpha by animateFloatAsState(if (enabled) 1f else 0.38f, MaterialTheme.motionScheme.defaultEffectsSpec(), label = "nestedAlpha")
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(enabled = enabled, onClick = withTap(action = onClick))
            .padding(start = 72.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary.copy(alpha = alpha))
        Spacer(Modifier.size(12.dp))
        Column(Modifier.weight(1f)) {
            Text(headline, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface.copy(alpha = alpha))
            supporting?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha))
            }
        }
        trailing?.let {
            Spacer(Modifier.size(12.dp))
            it()
        }
    }
}

@Composable
fun NestedDivider() {
    HorizontalDivider(Modifier.padding(start = 72.dp, end = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
fun CardRow(
    headline: String,
    supporting: String? = null,
    leading: @Composable () -> Unit,
    trailing: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .clickable(onClick = withTap(action = onClick))
            .padding(ListItemDefaults.ContentPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leading()
        Spacer(Modifier.size(ROW_GAP))
        Column(Modifier.weight(1f)) {
            Text(headline, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
            supporting?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        trailing?.let {
            Spacer(Modifier.size(12.dp))
            it()
        }
    }
}

private const val MAX_VISIBLE_TICKS = 10
