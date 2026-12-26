package dev.marionette.ui.home

import androidx.compose.ui.unit.sp
import androidx.compose.ui.draw.clip
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.OutlinedTextFieldDefaults
import android.content.Context
import dev.marionette.ui.components.ContentDirection
import android.content.Intent
import android.net.Uri
import android.provider.AlarmClock
import android.speech.tts.TextToSpeech
import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.ListAlt
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Directions
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.Restaurant
import androidx.compose.material.icons.rounded.School
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material.icons.rounded.ViewDay
import androidx.compose.material.icons.rounded.Mail
import androidx.compose.material.icons.rounded.Sms
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.marionette.R
import dev.marionette.agent.ToolStep
import dev.marionette.tools.Cards
import dev.marionette.tools.DraftMessageTool
import dev.marionette.tools.ShowChecklistTool
import dev.marionette.tools.ShowLinksTool
import dev.marionette.tools.ShowPlacesTool
import dev.marionette.tools.ShowQuizTool
import dev.marionette.tools.ShowRecipeTool
import dev.marionette.tools.ShowStepsTool
import dev.marionette.tools.ShowTranslationTool
import kotlinx.serialization.KSerializer
import dev.marionette.tools.Checklist
import dev.marionette.tools.Links
import dev.marionette.tools.MessageDraft
import dev.marionette.tools.Place
import dev.marionette.tools.Places
import dev.marionette.tools.Quiz
import dev.marionette.tools.Recipe
import dev.marionette.tools.Steps
import dev.marionette.tools.Translation
import dev.marionette.ui.Haptic
import dev.marionette.ui.theme.Space
import dev.marionette.ui.withTap
import dev.marionette.ui.components.rememberTransitions
import dev.marionette.ui.copyText
import dev.marionette.ui.launch
import dev.marionette.ui.openUrl
import dev.marionette.ui.shareText
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun ToolCard(step: ToolStep, onSend: (String) -> Unit, onUpdate: (String) -> Unit) {
    val detail = step.detail
    @Composable
    fun <T> card(serializer: KSerializer<T>): T? = remember(detail) { Cards.parse(detail, serializer) }
    ContentDirection(detail) {
        when (step.tool) {
            DraftMessageTool.NAME -> card(MessageDraft.serializer())?.let { DraftCard(it, onSend) }
            ShowPlacesTool.NAME -> card(Places.serializer())?.let { PlacesCard(it) }
            ShowStepsTool.NAME -> card(Steps.serializer())?.let { StepsCard(it) }
            ShowRecipeTool.NAME -> card(Recipe.serializer())?.let { RecipeCard(it) }
            ShowChecklistTool.NAME -> card(Checklist.serializer())?.let { list -> ChecklistCard(list) { detail?.let { d -> onUpdate(Cards.update(d, Checklist.serializer(), it)) } } }
            ShowQuizTool.NAME -> card(Quiz.serializer())?.let { QuizCard(it) }
            ShowTranslationTool.NAME -> card(Translation.serializer())?.let { TranslationCard(it) }
            ShowLinksTool.NAME -> card(Links.serializer())?.let { LinksCard(it) }
            else -> null
        } ?: StepLine(step)
    }
}

@Composable
private fun ChatCard(icon: ImageVector, title: String, trailing: (@Composable () -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    Surface(shape = CARD_SHAPE, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth().animateContentSize(MaterialTheme.motionScheme.defaultSpatialSpec())) {
        Column(Modifier.padding(Space.l), verticalArrangement = Arrangement.spacedBy(Space.m)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(start = Space.s).weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                trailing?.invoke()
            }
            content()
        }
    }
}


@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DraftCard(draft: MessageDraft, onSend: (String) -> Unit) {
    val motion = rememberTransitions()
    val context = LocalContext.current
    var selected by rememberSaveable { mutableIntStateOf(0) }
    var bodies by rememberSaveable { mutableStateOf(draft.variants.map { it.body }) }
    val variant = draft.variants[selected.coerceIn(draft.variants.indices)]
    val body = bodies.getOrElse(selected) { variant.body }
    val title = when (draft.kind) {
        "email" -> R.string.draft_title_email
        "message" -> R.string.draft_title_message
        "post" -> R.string.draft_title_post
        else -> R.string.draft_title_other
    }
    ChatCard(Icons.Rounded.EditNote, listOfNotNull(stringResource(title), draft.to).joinToString(" · ")) {
        if (draft.variants.size > 1) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                draft.variants.forEachIndexed { index, v ->
                    FilterChip(
                        selected = index == selected,
                        onClick = withTap(Haptic.TICK) { selected = index },
                        label = { Text(v.label.ifEmpty { "${index + 1}" }) },
                    )
                }
            }
        }
        variant.subject?.let { Text(stringResource(R.string.draft_subject, it), style = MaterialTheme.typography.labelLarge) }
        AnimatedContent(selected, transitionSpec = { fadeIn(motion.effects) togetherWith fadeOut(motion.fast) }, label = "draftVariant") { index ->
            OutlinedTextField(
                value = bodies.getOrElse(index) { "" },
                onValueChange = { text -> bodies = bodies.toMutableList().also { it[index] = text } },
                textStyle = MaterialTheme.typography.bodyMedium.copy(fontSize = 15.sp, lineHeight = 22.sp),
                shape = MaterialTheme.shapes.large,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surface,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                    unfocusedBorderColor = Color.Transparent,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.s), verticalAlignment = Alignment.CenterVertically) {
            CardIcon(Icons.Rounded.ContentCopy, stringResource(R.string.reply_copy)) { context.copyText(body) }
            CardIcon(Icons.Rounded.Share, stringResource(R.string.draft_share)) { context.shareText(body, variant.subject) }
            when (draft.kind) {
                "email" -> CardIcon(Icons.Rounded.Mail, stringResource(R.string.draft_open_mail)) {
                    val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:"))
                        .putExtra(Intent.EXTRA_TEXT, body)
                        .apply {
                            variant.subject?.let { putExtra(Intent.EXTRA_SUBJECT, it) }
                            draft.to?.takeIf { "@" in it }?.let { putExtra(Intent.EXTRA_EMAIL, arrayOf(it)) }
                        }
                    context.launch(intent)
                }
                "message" -> CardIcon(Icons.Rounded.Sms, stringResource(R.string.draft_open_messages)) {
                    val number = draft.to?.takeIf { it.matches(PHONE) }.orEmpty()
                    context.launch(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${Uri.encode(number)}")).putExtra("sms_body", body))
                }
            }
            Spacer(Modifier.weight(1f))
            draft.to?.takeIf { draft.kind != "post" }?.let { to ->
                val request = stringResource(R.string.draft_send_request, to, body)
                Button(onClick = withTap(Haptic.SEND) { onSend(request) }) {
                    Icon(Icons.AutoMirrored.Rounded.Send, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(Space.s))
                    Text(stringResource(R.string.draft_send))
                }
            }
        }
    }
}

@Composable
private fun CardIcon(icon: ImageVector, label: String, onClick: () -> Unit) {
    FilledTonalIconButton(
        onClick = withTap(action = onClick),
        modifier = Modifier.size(44.dp),
        colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHighest, contentColor = MaterialTheme.colorScheme.onSurface),
    ) { Icon(icon, label, Modifier.size(20.dp)) }
}

@Composable
private fun CardAction(icon: ImageVector, label: String, onClick: () -> Unit) {
    FilledTonalButton(onClick = withTap(action = onClick), colors = ButtonDefaults.filledTonalButtonColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHighest, contentColor = MaterialTheme.colorScheme.onSurface)) {
        Icon(icon, null, Modifier.size(18.dp))
        Spacer(Modifier.width(Space.s))
        Text(label)
    }
}

@Composable
fun PlacesCard(places: Places) {
    ChatCard(Icons.Rounded.Place, places.title ?: stringResource(R.string.places_card_title)) {
        places.places.forEachIndexed { index, place ->
            if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            PlaceRow(place)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlaceRow(place: Place) {
    val context = LocalContext.current
    val target = place.latitude?.let { lat -> place.longitude?.let { lon -> "$lat,$lon" } } ?: listOfNotNull(place.name, place.address).joinToString(", ")
    Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(place.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            place.rating?.let {
                Spacer(Modifier.width(Space.s))
                Icon(Icons.Rounded.Star, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                Text(String.format(LocalConfiguration.current.locales[0], "%.1f", it), style = MaterialTheme.typography.labelLarge)
            }
        }
        place.note?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        place.address?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        Row(Modifier.padding(top = Space.xs), horizontalArrangement = Arrangement.spacedBy(Space.s), verticalAlignment = Alignment.CenterVertically) {
            FilledTonalButton(colors = accentButton(), onClick = withTap { context.launch(Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=${Uri.encode(target)}"))) || context.launch(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=${Uri.encode(target)}"))) }) {
                Icon(Icons.Rounded.Directions, null, Modifier.size(18.dp))
                Spacer(Modifier.width(Space.s))
                Text(stringResource(R.string.places_navigate))
            }
            place.phone?.let { phone ->
                CardIcon(Icons.Rounded.Call, stringResource(R.string.places_call)) { context.launch(Intent(Intent.ACTION_DIAL, Uri.parse("tel:${Uri.encode(phone)}"))) }
            }
            CardIcon(Icons.Rounded.Map, stringResource(R.string.places_map)) { context.launch(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=${Uri.encode(if (place.latitude != null) "$target(${place.name})" else target)}"))) }
        }
    }
}

@Composable
fun StepsCard(steps: Steps) {
    val motion = rememberTransitions()
    var index by rememberSaveable { mutableIntStateOf(0) }
    var all by rememberSaveable { mutableStateOf(false) }
    val count = steps.steps.size
    val progress by animateFloatAsState((index + 1f) / count, MaterialTheme.motionScheme.defaultSpatialSpec(), label = "stepsProgress")
    ChatCard(
        Icons.AutoMirrored.Rounded.ListAlt,
        steps.title ?: stringResource(R.string.steps_title),
        trailing = {
            TextButton(onClick = withTap(Haptic.TICK) { all = !all }) {
                Icon(if (all) Icons.Rounded.ViewDay else Icons.AutoMirrored.Rounded.ListAlt, null, Modifier.size(18.dp))
                Spacer(Modifier.width(Space.xs))
                Text(stringResource(if (all) R.string.steps_one else R.string.steps_all))
            }
        },
    ) {
        AnimatedContent(all, transitionSpec = { fadeIn(motion.effects) togetherWith fadeOut(motion.fast) }, label = "stepsMode") { list ->
            if (list) {
                Column(verticalArrangement = Arrangement.spacedBy(Space.m)) {
                    steps.steps.forEachIndexed { i, step -> StepBody(i + 1, step.title, step.detail) }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(Space.m)) {
                    LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                    Text(stringResource(R.string.steps_of, index + 1, count), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    AnimatedContent(
                        index,
                        transitionSpec = {
                            val forward = targetState > initialState
                            slideInHorizontally(motion.offset) { if (forward) it / 3 else -it / 3 } + fadeIn(motion.effects) togetherWith slideOutHorizontally(motion.offset) { if (forward) -it / 3 else it / 3 } + fadeOut(motion.fast)
                        },
                        label = "step",
                    ) { i ->
                        val step = steps.steps[i]
                        StepBody(null, step.title, step.detail)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton(onClick = withTap(Haptic.TICK) { index-- }, enabled = index > 0) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(Space.xs))
                            Text(stringResource(R.string.steps_prev))
                        }
                        if (index < count - 1) {
                            Button(onClick = withTap(Haptic.TICK) { index++ }) {
                                Text(stringResource(R.string.steps_next))
                                Spacer(Modifier.width(Space.xs))
                                Icon(Icons.AutoMirrored.Rounded.ArrowForward, null, Modifier.size(18.dp))
                            }
                        } else {
                            FilledTonalButton(onClick = withTap(Haptic.TICK) { index = 0 }) {
                                Icon(Icons.Rounded.CheckCircle, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(Space.xs))
                                Text(stringResource(R.string.steps_done))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StepBody(number: Int?, title: String, detail: String?) {
    Row {
        number?.let {
            Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.size(24.dp)) {
                Box(contentAlignment = Alignment.Center) { Text("$it", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onPrimaryContainer) }
            }
            Spacer(Modifier.width(Space.m))
        }
        Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
            Text(title, style = if (number == null) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyLarge)
            detail?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

@Composable
fun RecipeCard(recipe: Recipe) {
    val context = LocalContext.current
    var servings by rememberSaveable { mutableIntStateOf(recipe.servings) }
    val factor = if (recipe.servings > 0) servings.toDouble() / recipe.servings else 1.0
    ChatCard(Icons.Rounded.Restaurant, recipe.title) {
        if (recipe.servings > 0) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.recipe_servings, servings), style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                IconButton(onClick = withTap(Haptic.TICK) { servings-- }, enabled = servings > 1) { Icon(Icons.Rounded.Remove, stringResource(R.string.recipe_less)) }
                IconButton(onClick = withTap(Haptic.TICK) { servings++ }, enabled = servings < Recipe.MAX_SERVINGS) { Icon(Icons.Rounded.Add, stringResource(R.string.recipe_more)) }
            }
        }
        Text(stringResource(R.string.recipe_ingredients), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = Space.m), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                recipe.ingredients.forEach { ingredient ->
                    Row {
                        Text("•", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(end = Space.s))
                        val amount = ingredient.amount?.let { amountText(it * factor, factor) }
                        Text(listOfNotNull(listOfNotNull(amount, ingredient.unit).joinToString(" ").ifEmpty { null }, ingredient.name).joinToString(" "), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
        Text(stringResource(R.string.recipe_steps), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = Space.s))
        recipe.steps.forEachIndexed { i, step ->
            Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                StepBody(i + 1, step.text, null)
                step.timerSeconds?.let { seconds ->
                    FilledTonalButton(
                        onClick = withTap {
                            context.launch(
                                Intent(AlarmClock.ACTION_SET_TIMER)
                                    .putExtra(AlarmClock.EXTRA_LENGTH, seconds)
                                    .putExtra(AlarmClock.EXTRA_MESSAGE, recipe.title)
                                    .putExtra(AlarmClock.EXTRA_SKIP_UI, true),
                            )
                        },
                        modifier = Modifier.padding(start = 36.dp),
                    ) {
                        Icon(Icons.Rounded.Timer, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(Space.s))
                        Text(stringResource(R.string.recipe_timer, durationText(seconds)))
                    }
                }
            }
        }
        recipe.notes?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, fontStyle = FontStyle.Italic, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = Space.s))
        }
    }
}

private fun amountText(value: Double, factor: Double): String {
    val shown = when {
        factor == 1.0 -> value
        value >= 10 -> value.roundToInt().toDouble()
        else -> (value * 10).roundToInt() / 10.0
    }.takeIf { it > 0 } ?: value
    return if (shown % 1.0 == 0.0) shown.toLong().toString() else String.format(Locale.getDefault(), "%.2f", shown).trimEnd('0').trimEnd(',', '.')
}

private fun durationText(seconds: Int): String {
    val h = seconds / 3600
    val m = seconds % 3600 / 60
    val s = seconds % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

@Composable
fun ChecklistCard(list: Checklist, onChange: (Checklist) -> Unit) {
    val motion = rememberTransitions()
    val haptics = LocalHapticFeedback.current
    val done = list.checked.count { it in list.items.indices }
    ChatCard(
        Icons.Rounded.Checklist,
        list.title ?: stringResource(R.string.checklist_title),
        trailing = {
            AnimatedContent(done, label = "checklistProgress") {
                Text(stringResource(R.string.checklist_progress, it, list.items.size), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
    ) {
        list.items.forEachIndexed { index, item ->
            val checked = index in list.checked
            val color by animateColorAsState(animationSpec = motion.color, targetValue = if (checked) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface, label = "checkItem")
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 44.dp)
                    .toggleable(checked, role = Role.Checkbox) {
                        haptics.performHapticFeedback(if (it) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff)
                        onChange(list.copy(checked = if (it) list.checked + index else list.checked - index))
                    },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked = checked, onCheckedChange = null)
                Text(
                    item,
                    style = MaterialTheme.typography.bodyLarge,
                    color = color,
                    textDecoration = if (checked) TextDecoration.LineThrough else null,
                    modifier = Modifier.padding(start = Space.s),
                )
            }
        }
    }
}

@Composable
fun QuizCard(quiz: Quiz) {
    if (quiz.flashcards) Flashcards(quiz) else QuizQuestions(quiz)
}

@Composable
private fun QuizQuestions(quiz: Quiz) {
    val motion = rememberTransitions()
    var index by rememberSaveable { mutableIntStateOf(0) }
    var picks by rememberSaveable { mutableStateOf(List(quiz.questions.size) { -1 }) }
    val count = quiz.questions.size
    val finished = index >= count
    val score = quiz.questions.indices.count { picks[it] == quiz.questions[it].correct }
    val haptics = LocalHapticFeedback.current
    ChatCard(
        Icons.Rounded.School,
        quiz.title ?: stringResource(R.string.quiz_title),
        trailing = { if (!finished) Text(stringResource(R.string.quiz_progress, index + 1, count), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant) },
    ) {
        AnimatedContent(
            index,
            transitionSpec = { slideInHorizontally(motion.offset) { it / 3 } + fadeIn(motion.effects) togetherWith slideOutHorizontally(motion.offset) { -it / 3 } + fadeOut(motion.fast) },
            label = "quizQuestion",
        ) { i ->
            if (i >= count) {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Space.m)) {
                    Text(stringResource(R.string.quiz_score, score, count), style = MaterialTheme.typography.headlineSmall)
                    FilledTonalButton(onClick = withTap(Haptic.TICK) { picks = List(count) { -1 }; index = 0 }) {
                        Icon(Icons.Rounded.Replay, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(Space.s))
                        Text(stringResource(R.string.quiz_restart))
                    }
                }
            } else {
                val question = quiz.questions[i]
                val pick = picks[i]
                Column(verticalArrangement = Arrangement.spacedBy(Space.s)) {
                    Text(question.prompt, style = MaterialTheme.typography.titleMedium)
                    question.options.forEachIndexed { o, option ->
                        val state = when {
                            pick < 0 -> 0
                            o == question.correct -> 1
                            o == pick -> 2
                            else -> 3
                        }
                        val container by animateColorAsState(animationSpec = motion.color, targetValue = 
                            when (state) {
                                1 -> MaterialTheme.colorScheme.primaryContainer
                                2 -> MaterialTheme.colorScheme.errorContainer
                                else -> MaterialTheme.colorScheme.surface
                            },
                            label = "quizOption",
                        )
                        Button(
                            shape = RoundedCornerShape(16.dp),
                            onClick = {
                                haptics.performHapticFeedback(if (o == question.correct) HapticFeedbackType.Confirm else HapticFeedbackType.Reject)
                                picks = picks.toMutableList().also { it[i] = o }
                            },
                            enabled = pick < 0,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = container,
                                contentColor = MaterialTheme.colorScheme.onSurface,
                                disabledContainerColor = container,
                                disabledContentColor = if (state == 3) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                            ),
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        ) {
                            Text(option, style = MaterialTheme.typography.bodyMedium.copy(fontSize = 15.sp), modifier = Modifier.weight(1f))
                            when (state) {
                                1 -> Icon(Icons.Rounded.CheckCircle, stringResource(R.string.quiz_correct), Modifier.size(18.dp))
                                2 -> Icon(Icons.Rounded.Cancel, stringResource(R.string.quiz_wrong), Modifier.size(18.dp))
                            }
                        }
                    }
                    AnimatedVisibility(pick >= 0, enter = expandVertically(motion.size) + fadeIn(motion.effects), exit = shrinkVertically(motion.size) + fadeOut(motion.fast)) {
                        Column(verticalArrangement = Arrangement.spacedBy(Space.s)) {
                            Text(
                                stringResource(if (pick == question.correct) R.string.quiz_correct else R.string.quiz_wrong),
                                style = MaterialTheme.typography.titleSmall,
                                color = if (pick == question.correct) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                            )
                            question.explanation?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                            Button(onClick = withTap(Haptic.TICK) { index++ }, modifier = Modifier.align(Alignment.End)) {
                                Text(stringResource(if (i == count - 1) R.string.quiz_finish else R.string.steps_next))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Flashcards(quiz: Quiz) {
    var index by rememberSaveable { mutableIntStateOf(0) }
    var flipped by rememberSaveable { mutableStateOf(false) }
    val count = quiz.questions.size
    val question = quiz.questions[index.coerceIn(0, count - 1)]
    val rotation by animateFloatAsState(if (flipped) 180f else 0f, MaterialTheme.motionScheme.defaultSpatialSpec(), label = "flip")
    ChatCard(
        Icons.Rounded.School,
        quiz.title ?: stringResource(R.string.flashcards_title),
        trailing = { Text(stringResource(R.string.quiz_progress, index + 1, count), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant) },
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = if (rotation > 90f) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 140.dp)
                .graphicsLayer {
                    rotationY = rotation
                    cameraDistance = 12f * density
                }
                .clickable(role = Role.Button, onClickLabel = stringResource(R.string.flashcard_flip), onClick = withTap(Haptic.TICK) { flipped = !flipped }),
        ) {
            Box(Modifier.padding(Space.l).graphicsLayer { rotationY = if (rotation > 90f) 180f else 0f }, contentAlignment = Alignment.Center) {
                if (rotation <= 90f) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Space.s)) {
                        Text(question.prompt, style = MaterialTheme.typography.titleMedium)
                        Text(stringResource(R.string.flashcard_flip), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Space.s)) {
                        Text(question.options[question.correct], style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
                        question.explanation?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onPrimaryContainer) }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = withTap(Haptic.TICK) { flipped = false; index-- }, enabled = index > 0) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, null, Modifier.size(18.dp))
                Spacer(Modifier.width(Space.xs))
                Text(stringResource(R.string.steps_prev))
            }
            TextButton(onClick = withTap(Haptic.TICK) { flipped = false; index = (index + 1) % count }) {
                Text(stringResource(if (index < count - 1) R.string.steps_next else R.string.quiz_restart))
                Spacer(Modifier.width(Space.xs))
                Icon(if (index < count - 1) Icons.AutoMirrored.Rounded.ArrowForward else Icons.Rounded.Replay, null, Modifier.size(18.dp))
            }
        }
    }
}

@Composable
fun TranslationCard(translation: Translation) {
    val context = LocalContext.current
    val speaker = remember { TranslationVoice(context) }
    DisposableEffect(speaker) { onDispose { speaker.close() } }
    val target = Locale.forLanguageTag(translation.to)
    val source = translation.from?.let(Locale::forLanguageTag)
    ChatCard(Icons.Rounded.Translate, listOfNotNull(source?.displayLanguage?.takeIf { it.isNotEmpty() }, target.displayLanguage).joinToString(" → ")) {
        Text(translation.text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        SelectionContainer { Text(translation.translation, style = MaterialTheme.typography.titleLarge) }
        translation.pronunciation?.let { Text(it, style = MaterialTheme.typography.bodyMedium, fontStyle = FontStyle.Italic, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
            FilledTonalButton(onClick = withTap { speaker.speak(translation.translation, target) }) {
                Icon(Icons.Rounded.VolumeUp, null, Modifier.size(18.dp))
                Spacer(Modifier.width(Space.s))
                Text(stringResource(R.string.translation_speak))
            }
            CardAction(Icons.Rounded.ContentCopy, stringResource(R.string.reply_copy)) { context.copyText(translation.translation) }
        }
    }
}

private class TranslationVoice(private val context: Context) {
    private var pending: Pair<String, Locale>? = null
    private var ready = false
    private var tts: TextToSpeech? = null

    fun speak(text: String, locale: Locale) {
        val engine = tts
        if (engine == null) {
            pending = text to locale
            tts = TextToSpeech(context.applicationContext) { status ->
                ready = status == TextToSpeech.SUCCESS
                pending?.let { (t, l) -> if (ready) say(t, l) }
                pending = null
            }
        } else if (ready) {
            say(text, locale)
        } else {
            pending = text to locale
        }
    }

    private fun say(text: String, locale: Locale) {
        val engine = tts ?: return
        if (engine.isLanguageAvailable(locale) < TextToSpeech.LANG_AVAILABLE) {
            Toast.makeText(context, context.getString(R.string.translation_no_voice, locale.displayLanguage), Toast.LENGTH_SHORT).show()
            return
        }
        engine.language = locale
        engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "translation")
    }

    fun close() {
        tts?.shutdown()
        tts = null
    }
}

@Composable
fun LinksCard(links: Links) {
    val context = LocalContext.current
    ChatCard(Icons.Rounded.Language, stringResource(R.string.links_title)) {
        links.links.forEach { link ->
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable(role = Role.Button, onClickLabel = stringResource(R.string.action_open), onClick = withTap { context.openUrl(link.url) }),
            ) {
                Column(Modifier.padding(Space.m), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(link.source ?: Uri.parse(link.url).host.orEmpty().removePrefix("www."), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    Text(link.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    link.snippet?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                }
            }
        }
    }
}

internal val CARD_SHAPE = RoundedCornerShape(24.dp)

@Composable
private fun accentButton() = ButtonDefaults.filledTonalButtonColors(containerColor = MaterialTheme.colorScheme.primaryContainer, contentColor = MaterialTheme.colorScheme.onPrimaryContainer)

private val PHONE = Regex("\\+?[0-9 ()-]{3,}")
