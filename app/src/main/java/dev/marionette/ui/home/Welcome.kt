package dev.marionette.ui.home

import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.text.format.DateFormat
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material.icons.rounded.BatteryAlert
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.MarkChatUnread
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import dev.marionette.MarionetteApp
import dev.marionette.R
import dev.marionette.agent.Chat
import dev.marionette.agent.PhoneActivity
import dev.marionette.tools.ClockTimers
import dev.marionette.ui.components.LocalMotion
import dev.marionette.ui.theme.Extended
import dev.marionette.ui.theme.Space
import dev.marionette.ui.withTap
import dev.marionette.voice.VoiceBus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.time.LocalTime
import java.util.Date
import java.util.TimeZone

internal enum class DayPart(@StringRes val greeting: Int, val suggestions: List<Pair<Int, String>>) {
    MORNING(R.string.greeting_morning, listOf(R.string.suggestion_calendar to "list_events", R.string.suggestion_music to "play_media", R.string.suggestion_recipe to "show_recipe")),
    AFTERNOON(R.string.greeting_afternoon, listOf(R.string.suggestion_calendar to "list_events", R.string.suggestion_place to "find_places", R.string.suggestion_timer to "set_timer")),
    EVENING(R.string.greeting_evening, listOf(R.string.suggestion_recipe to "show_recipe", R.string.suggestion_music to "play_media", R.string.suggestion_timer to "set_timer")),
    NIGHT(R.string.greeting_night, listOf(R.string.suggestion_alarm to "set_alarm", R.string.suggestion_tomorrow to "list_events", R.string.suggestion_music to "play_media"));

    fun offered(disabled: Set<String>, alarmSet: Boolean): List<Int> =
        (suggestions + entries.flatMap { it.suggestions }).filter { it.second !in disabled && !(alarmSet && it.second == "set_alarm") }.map { it.first }.distinct()

    companion object {
        fun at(hour: Int): DayPart = when (hour) {
            in 6..11 -> MORNING
            in 12..17 -> AFTERNOON
            in 18..20 -> EVENING
            else -> NIGHT
        }
    }
}

internal data class Resumable(val id: String, val title: String, val unread: Boolean)

private const val RESUME_WITHIN_MILLIS = 12 * 3_600_000L

internal fun resumable(chats: List<Chat>, currentId: String, now: Long): Resumable? = chats
    .filter { it.id != currentId && !it.archived && it.title.isNotBlank() && now - it.updated < RESUME_WITHIN_MILLIS }
    .mapNotNull { chat ->
        chat.takeIf { it.turns.isNotEmpty() && (it.unread || !it.voice || it.turns.size > 1) }?.let { it.updated to Resumable(it.id, it.title, it.unread) }
    }
    .maxWithOrNull(compareBy({ it.second.unread }, { it.first }))?.second

private sealed interface Notice {
    data class Battery(val percent: Int) : Notice
    data class TimerEnds(val at: Long) : Notice
    data class Event(val title: String, val at: Long) : Notice
    data class NextAlarm(val at: Long) : Notice
}

private data class Welcome(val part: DayPart, val notices: List<Notice>, val alarmSet: Boolean)

private const val LOW_BATTERY = 15
private const val EVENT_WITHIN_MILLIS = 2 * 3_600_000L
private const val ALARM_WITHIN_MILLIS = 12 * 3_600_000L
private const val REFRESH_MILLIS = 10_000L
private const val MAX_NOTICES = 2

private fun readWelcome(context: Context): Welcome {
    val now = System.currentTimeMillis()
    val part = DayPart.at(LocalTime.now().hour)
    val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    val percent = battery?.let { it.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * 100 / it.getIntExtra(BatteryManager.EXTRA_SCALE, 100) } ?: 0
    val plugged = battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
    val alarm = context.getSystemService(AlarmManager::class.java).nextAlarmClock?.triggerTime?.takeIf { it - now in 0..ALARM_WITHIN_MILLIS }
    val notices = listOfNotNull(
        percent.takeIf { it in 1..LOW_BATTERY && !plugged }?.let(Notice::Battery),
        runCatching { ClockTimers.merged(context).timers.mapNotNull { it.endsAt }.filter { it > now }.minOrNull() }.getOrNull()?.let(Notice::TimerEnds),
        runCatching { PhoneActivity.nextEvent(context, EVENT_WITHIN_MILLIS) }.getOrNull()?.let { (title, at) -> Notice.Event(title, at) },
        alarm?.takeIf { part == DayPart.NIGHT }?.let(Notice::NextAlarm),
    )
    return Welcome(part, notices.take(MAX_NOTICES), alarm != null)
}

@Composable
internal fun rememberSky(shown: Boolean): State<Sky?> {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    return produceState<Sky?>(null, shown, lifecycle) {
        if (!shown) return@produceState
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val offset = TimeZone.getDefault().rawOffset
            val place = MarionetteApp.graph.device.knownPlace()?.let { Place(it.latitude, it.longitude) }?.takeIf { it.fits(offset) } ?: Place.guess(offset)
            while (true) {
                value = SkyClock.at(System.currentTimeMillis(), place)
                delay(REFRESH_MILLIS)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun Welcome(chats: List<Chat>, currentId: String, onOpen: (String) -> Unit, onSuggestion: (String) -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val welcome by produceState<Welcome?>(null, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                value = withContext(Dispatchers.IO) { readWelcome(context) }
                delay(REFRESH_MILLIS)
            }
        }
    }
    val part = welcome?.part ?: DayPart.at(LocalTime.now().hour)
    val disabled by remember { MarionetteApp.graph.settings.settings.map { it.disabledTools } }.collectAsStateWithLifecycle(emptySet())
    val resume = remember(chats, currentId, welcome) { resumable(chats, currentId, System.currentTimeMillis()) }
    BoxWithConstraints(modifier.fillMaxSize()) {
        val short = maxHeight < SHORT_HEIGHT
        val minHeight = maxHeight
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .wrapContentWidth()
                .widthIn(max = Space.readable)
                .fillMaxWidth()
                .heightIn(min = minHeight)
                .padding(vertical = Space.m),
            verticalArrangement = Arrangement.Bottom,
        ) {
            val type = MaterialTheme.typography.displaySmall
            val headline = if (short) type.copy(fontSize = 32.sp, lineHeight = 38.sp, letterSpacing = (-0.8).sp) else type.copy(fontSize = 40.sp, lineHeight = 46.sp, letterSpacing = (-1.1).sp)
            Text(stringResource(part.greeting), style = headline, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.padding(horizontal = Space.xl).rise(0))
            Text(stringResource(R.string.home_subtitle), style = headline, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = Space.xl).alpha(QUESTION_ALPHA).rise(0))
            Spacer(Modifier.height(Space.l))
            AnimatedContent(welcome?.notices.orEmpty(), Modifier.padding(horizontal = Space.xl).rise(1), transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "notices") { notices ->
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (notices.isEmpty()) WakeHint() else notices.forEach { NoticeLine(it) }
                }
            }
            Spacer(Modifier.height(if (short) Space.l else 28.dp))
            val texts = part.offered(disabled, welcome?.alarmSet == true).map { stringResource(it) }.filter { it != resume?.title }.take(if (resume != null) 2 else 3)
            val chips: @Composable () -> Unit = {
                resume?.let { Chip(stringResource(if (it.unread) R.string.home_resume_unread else R.string.home_resume, it.title), 2, if (it.unread) Icons.Rounded.MarkChatUnread else Icons.Rounded.History) { onOpen(it.id) } }
                texts.forEachIndexed { index, text -> Chip(text, 3 + index) { onSuggestion(text) } }
            }
            if (short) {
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = Space.l), horizontalArrangement = Arrangement.spacedBy(Space.s)) { chips() }
            } else {
                FlowRow(Modifier.padding(horizontal = Space.l), horizontalArrangement = Arrangement.spacedBy(Space.s), verticalArrangement = Arrangement.spacedBy(Space.s)) { chips() }
            }
        }
    }
}

@Composable
private fun WakeHint() {
    val phrase by remember { MarionetteApp.graph.settings.settings.map { it.wakePhrase.takeIf { _ -> it.wakeEnabled }.orEmpty() } }.collectAsStateWithLifecycle("")
    val voice by VoiceBus.status.collectAsStateWithLifecycle()
    Text(
        if (phrase.isNotBlank() && voice.wakeListening) stringResource(R.string.home_hint_wake, phrase) else stringResource(R.string.home_hint_mic),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun NoticeLine(notice: Notice) {
    val context = LocalContext.current
    fun hour(at: Long): String = DateFormat.getTimeFormat(context).format(Date(at))
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(notice) {
        while (true) {
            now = System.currentTimeMillis()
            delay(if (notice is Notice.TimerEnds) 1_000L - now % 1_000L else REFRESH_MILLIS)
        }
    }
    val (icon, text) = when (notice) {
        is Notice.Battery -> Icons.Rounded.BatteryAlert to stringResource(R.string.notice_battery, notice.percent)
        is Notice.TimerEnds -> Icons.Rounded.Timer to stringResource(R.string.notice_timer, countdown(notice.at - now))
        is Notice.Event -> Icons.Rounded.Event to stringResource(R.string.notice_event, notice.title, hour(notice.at), PhoneActivity.minutesText(notice.at - now))
        is Notice.NextAlarm -> Icons.Rounded.Alarm to stringResource(R.string.notice_alarm, hour(notice.at))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(Space.s), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(18.dp), tint = if (notice is Notice.Battery) Extended.colors.warning else MaterialTheme.colorScheme.primary)
        Text(text, style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"), color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

internal fun countdown(millis: Long): String {
    val seconds = (millis + 999).coerceAtLeast(0) / 1000
    val (h, m, s) = Triple(seconds / 3600, seconds / 60 % 60, seconds % 60)
    fun two(n: Long) = n.toString().padStart(2, '0')
    return if (h > 0) "$h:${two(m)}:${two(s)}" else "$m:${two(s)}"
}

@Composable
private fun Chip(text: String, index: Int, icon: ImageVector? = null, onClick: () -> Unit) {
    Surface(
        onClick = withTap(action = onClick),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = CHIP_ALPHA),
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.rise(index),
    ) {
        Row(Modifier.heightIn(min = 48.dp).padding(horizontal = Space.l), horizontalArrangement = Arrangement.spacedBy(Space.s), verticalAlignment = Alignment.CenterVertically) {
            icon?.let { Icon(it, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary) }
            Text(text, Modifier.widthIn(max = 320.dp), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Modifier.rise(index: Int): Modifier {
    if (LocalMotion.current.reduced) return this
    val progress = remember { Animatable(0f) }
    val spec = MaterialTheme.motionScheme.slowSpatialSpec<Float>()
    LaunchedEffect(Unit) {
        delay(RISE_STAGGER_MILLIS * index)
        progress.animateTo(1f, spec)
    }
    return graphicsLayer {
        alpha = progress.value.coerceIn(0f, 1f)
        translationY = (1 - progress.value) * 16.dp.toPx()
    }
}

private val SHORT_HEIGHT = 430.dp
private const val QUESTION_ALPHA = 0.66f
private const val CHIP_ALPHA = 0.5f
private const val RISE_STAGGER_MILLIS = 50L
