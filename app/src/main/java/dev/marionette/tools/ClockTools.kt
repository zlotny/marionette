package dev.marionette.tools

import android.app.AlarmManager
import dev.marionette.R
import android.content.res.Resources
import android.app.Notification
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.service.notification.StatusBarNotification
import android.provider.AlarmClock
import dev.marionette.core.arr
import dev.marionette.core.boolean
import dev.marionette.core.int
import dev.marionette.core.string
import dev.marionette.core.text
import dev.marionette.launch.LaunchStatus
import dev.marionette.notifications.MarionetteNotificationListener
import dev.marionette.screen.MarionetteAccessibilityService
import dev.marionette.notifications.body
import dev.marionette.notifications.title
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import java.util.Calendar
import java.util.Locale

object ClockDates {
    fun at(date: String, hour: Int, minute: Int): Long? =
        runCatching { java.time.LocalDate.parse(date.trim().take(10)).atTime(hour, minute).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli() }.getOrNull()
}

object ClockTimes {
    private val PATTERN = Regex("""^(\d{1,2})[:.h](\d{2})$""")

    fun parse(text: String?): Pair<Int, Int>? {
        val match = PATTERN.find(text.orEmpty().trim()) ?: return null
        val hour = match.groupValues[1].toInt()
        val minute = match.groupValues[2].toInt()
        return if (hour in 0..23 && minute in 0..59) hour to minute else null
    }
}

class SetTimerTool : Tool {
    override val name = "set_timer"
    override val category = ToolCategory.TIME
    override val description = "Start a countdown timer in the clock app."
    override val parameters = schema {
        integer("seconds", "Duration in seconds, 1 to 86400.", required = true)
        string("label", "Only when the user names one: their own words, in their language. Omit otherwise.")
    }

    override fun summary(args: JsonObject): String {
        val seconds = args.int("seconds") ?: 0
        return if (seconds >= 60 && seconds % 60 == 0) "${seconds / 60} min" else "$seconds s"
    }

    override fun spoken(args: JsonObject, result: JsonObject, res: Resources): String? {
        val seconds = result.int("seconds") ?: return null
        return res.getString(R.string.spoken_timer, listOfNotNull(res.duration(seconds), args.string("label")).joinToString(", "))
    }

    override fun endsTurn(args: JsonObject, result: JsonObject) = result.isDone()

    override suspend fun execute(args: JsonObject, ctx: ToolContext): JsonObject {
        val seconds = args.int("seconds")?.takeIf { it in 1..86_400 } ?: return ToolResults.error("bad_arguments", "seconds must be 1 to 86400.")
        val intent = Intent(AlarmClock.ACTION_SET_TIMER)
            .putExtra(AlarmClock.EXTRA_LENGTH, seconds)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        args.string("label")?.let { intent.putExtra(AlarmClock.EXTRA_MESSAGE, it) }
        val checkable = MarionetteNotificationListener.instance != null && !ClockTimers.clockVisible()
        val before = if (checkable) ClockTimers.list().size else 0
        return when (ctx.launcher.launch(intent, "timer", unlock = false)) {
            LaunchStatus.FAILED -> ToolResults.error("no_clock_app", "No clock app accepted the timer.")
            else -> {
                val target = System.currentTimeMillis() + seconds * 1000L
                val seen = !checkable || ClockTimers.clockVisible() || Verify.within {
                    val now = ClockTimers.list()
                    now.size > before || now.any { t -> t.endsAt?.let { kotlin.math.abs(it - target) < TIMER_MATCH_MILLIS } == true }
                }
                if (!seen) return ToolResults.error("not_confirmed", "The clock app got the request, but no new timer appeared within ${Verify.WAIT_MILLIS / 1000} s. Tell the user you could not confirm the timer and suggest checking the clock app.")
                TimerLedger.add(ctx.context, seconds, args.string("label"))
                ToolResults.ok("seconds" to seconds, "ends_at" to endTime(seconds))
            }
        }
    }

    private companion object {
        const val TIMER_MATCH_MILLIS = 3_000L
    }

    private fun endTime(seconds: Int): String {
        val c = Calendar.getInstance().apply { add(Calendar.SECOND, seconds) }
        return "%02d:%02d".format(c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE))
    }
}

class SetAlarmTool : Tool {
    override val name = "set_alarm"
    override val category = ToolCategory.TIME
    override val description = "Set an alarm in the clock app at a local time, optionally repeating on weekdays."
    override val parameters = schema {
        string("time", "Local time as HH:mm, 24-hour.")
        integer("in_minutes", "Ring this many minutes from now, instead of time.")
        string("label", "Only when the user names one: their own words, in their language. Omit otherwise.")
        stringArray("days", "Repeat days. Omit for a one-time alarm.", enum = listOf("mon", "tue", "wed", "thu", "fri", "sat", "sun"))
        string("date", "One-time alarm on this date, yyyy-MM-dd, with time. A date more than a day ahead is set by the app the day before.")
    }

    override fun summary(args: JsonObject) = listOfNotNull(humanTime(args.string("date")), args.string("time") ?: args.int("in_minutes")?.let { "+$it min" }).joinToString(" ")

    override fun spoken(args: JsonObject, result: JsonObject, res: Resources): String? {
        val time = (if (result.string("status") == "scheduled") humanTime(result.string("rings_at"), res.spokenLocale(), long = true) else result.string("time")) ?: return null
        return res.getString(R.string.spoken_alarm, listOfNotNull(time, res.days(args["days"].arr()?.mapNotNull { it.toString().trim('"') }.orEmpty()), args.string("label")).joinToString(", "))
    }

    override fun spokenAll(calls: List<Pair<JsonObject, JsonObject>>, res: Resources): String? {
        if (calls.size < 2 || calls.any { (_, result) -> result.string("status") == "scheduled" }) return super.spokenAll(calls, res)
        val times = calls.map { (_, result) -> result.string("time") ?: return null }
        val labels = calls.mapNotNull { (args, _) -> args.string("label") }.distinct()
        val list = times.dropLast(1).joinToString(", ") + res.getString(R.string.spoken_and) + times.last()
        return res.getString(R.string.spoken_alarms, listOfNotNull(list, labels.singleOrNull()).joinToString(", "))
    }

    override fun endsTurn(args: JsonObject, result: JsonObject) = result.isDone()

    override suspend fun execute(args: JsonObject, ctx: ToolContext): JsonObject {
        args.int("in_minutes")?.let { if (it > 1440) return ToolResults.error("bad_arguments", "in_minutes must be 1 to 1440. For a later day, use time with date.") }
        val days = args["days"].arr()?.map { it.text().orEmpty() }.orEmpty().map { DAY_CODES[InstalledApps.fold(it).take(3)] ?: return ToolResults.error("bad_arguments", "Unknown day \"$it\". Use mon, tue, wed, thu, fri, sat, sun.") }.distinct()
        val (hour, minute) = args.int("in_minutes")?.takeIf { it > 0 }?.let { minutes ->
            Calendar.getInstance().apply { add(Calendar.MINUTE, minutes) }.let { it.get(Calendar.HOUR_OF_DAY) to it.get(Calendar.MINUTE) }
        } ?: ClockTimes.parse(args.string("time")) ?: return ToolResults.error("bad_arguments", "Give time as HH:mm, 00:00 to 23:59, or in_minutes.")
        args.string("date")?.takeIf { it.isNotBlank() }?.let { text ->
            if (days.isNotEmpty() || args.int("in_minutes") != null) return ToolResults.error("bad_arguments", "date works only with time and no days.")
            val target = ClockDates.at(text, hour, minute) ?: return ToolResults.error("bad_arguments", "date must be yyyy-MM-dd.")
            val now = System.currentTimeMillis()
            if (target <= now) return ToolResults.error("bad_arguments", "That date and time are in the past.")
            if (target - now > DAY_MILLIS) {
                val at = java.time.Instant.ofEpochMilli(target).atZone(java.time.ZoneId.systemDefault()).minusDays(1).plusMinutes(1).toInstant().toEpochMilli()
                ScheduledActions.add(ctx.context, at, "alarm ${LocalTimes.format(target, false)}", listOf(ScheduledCall(name, JsonObject(args - "date"))), target)
                return ToolResults.ok("status" to "scheduled", "time" to "%02d:%02d".format(Locale.ROOT, hour, minute), "rings_at" to LocalTimes.format(target, false), "set_in_clock_at" to LocalTimes.format(at, false))
            }
        }
        val ringsAt = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            if (timeInMillis <= System.currentTimeMillis()) add(Calendar.DAY_OF_YEAR, 1)
            while (days.isNotEmpty() && get(Calendar.DAY_OF_WEEK) !in days) add(Calendar.DAY_OF_YEAR, 1)
        }.timeInMillis
        val intent = Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, hour)
            .putExtra(AlarmClock.EXTRA_MINUTES, minute)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        args.string("label")?.let { intent.putExtra(AlarmClock.EXTRA_MESSAGE, it) }
        if (days.isNotEmpty()) intent.putExtra(AlarmClock.EXTRA_DAYS, ArrayList(days))
        val alarms = ctx.context.getSystemService(AlarmManager::class.java)
        val nextBefore = alarms.nextAlarmClock?.triggerTime
        val becomesNext = nextBefore == null || ringsAt < nextBefore - MINUTE_MILLIS
        return when (ctx.launcher.launch(intent, "alarm", unlock = false)) {
            LaunchStatus.FAILED -> ToolResults.error("no_clock_app", "No clock app accepted the alarm.")
            else -> if (becomesNext && !Verify.within { alarms.nextAlarmClock?.triggerTime?.let { kotlin.math.abs(it - ringsAt) < MINUTE_MILLIS } == true }) {
                ToolResults.error("not_confirmed", "The clock app got the request, but Android does not show the new alarm as the next one. Tell the user you could not confirm the alarm and suggest checking the clock app.")
            } else ToolResults.ok("time" to "%02d:%02d".format(Locale.ROOT, hour, minute), "rings_at" to LocalTimes.format(ringsAt, false), "repeats" to days.isNotEmpty().takeIf { it })
        }
    }

    companion object {
        private const val DAY_MILLIS = 24 * 60 * 60 * 1000L
        private const val MINUTE_MILLIS = 60_000L
        private val DAY_CODES = mapOf(
            "mon" to Calendar.MONDAY, "tue" to Calendar.TUESDAY, "wed" to Calendar.WEDNESDAY, "thu" to Calendar.THURSDAY,
            "fri" to Calendar.FRIDAY, "sat" to Calendar.SATURDAY, "sun" to Calendar.SUNDAY,
            "lun" to Calendar.MONDAY, "mar" to Calendar.TUESDAY, "mie" to Calendar.WEDNESDAY, "jue" to Calendar.THURSDAY,
            "vie" to Calendar.FRIDAY, "sab" to Calendar.SATURDAY, "dom" to Calendar.SUNDAY,
        )
    }
}

class NextAlarmTool : Tool {
    override val name = "next_alarm"
    override val readOnly = true
    override val category = ToolCategory.TIME
    override val description = "When the next alarm rings, and which app set it. Only when the context has no clock line. Android shows only the next alarm."
    override val parameters = schema {}

    override suspend fun execute(args: JsonObject, ctx: ToolContext): JsonObject {
        val next = ctx.context.getSystemService(AlarmManager::class.java).nextAlarmClock
            ?: return ToolResults.ok("alarm" to null, "message" to "No alarm is set.")
        val pkg = next.showIntent?.creatorPackage
        val pm = ctx.context.packageManager
        val app = pkg?.let { runCatching { pm.getApplicationLabel(pm.getApplicationInfo(it, 0)).toString() }.getOrNull() ?: it }
        val minutes = ((next.triggerTime - System.currentTimeMillis()) / 60_000L).coerceAtLeast(0)
        return ToolResults.ok("time" to LocalTimes.format(next.triggerTime, false), "in_minutes" to minutes, "app" to app)
    }
}

class DismissAlarmTool : Tool {
    override val name = "dismiss_alarm"
    override val category = ToolCategory.TIME
    override val description =
        "Dismiss the alarm that is ringing now. To skip or turn off an upcoming alarm, give its time or label, or next true. " +
            "Dismissing an upcoming alarm skips it or turns it off, as the clock app decides."
    override val parameters = schema {
        string("time", "Local time of the alarm as HH:mm, 24-hour.")
        string("label", "Label of the alarm.")
        boolean("next", "Dismiss the next upcoming alarm even if none is ringing.")
        string("date", "With time: skip the alarm only on this date, yyyy-MM-dd. The clock app skips alarms only within 24 hours, so a later date is skipped by the app the day before.")
    }

    override fun summary(args: JsonObject) = args.string("time") ?: args.string("label").orEmpty()

    override fun spoken(args: JsonObject, result: JsonObject, res: Resources): String? = when (result.string("status")) {
        "scheduled" -> humanTime(result.string("skips"), res.spokenLocale(), long = true)?.let { res.getString(R.string.spoken_alarm_skipped, it) }
        "removed" -> humanTime(result.string("alarm"), res.spokenLocale(), long = true)?.let { res.getString(R.string.spoken_alarm_removed, it) }
        else -> null
    }

    override fun endsTurn(args: JsonObject, result: JsonObject) = result.isDone()

    override suspend fun execute(args: JsonObject, ctx: ToolContext): JsonObject {
        val intent = Intent(AlarmClock.ACTION_DISMISS_ALARM)
        val timeText = args.string("time")?.takeIf { it.isNotBlank() }
        val label = args.string("label")?.takeIf { it.isNotBlank() }
        when {
            timeText != null -> {
                val (hour, minute) = ClockTimes.parse(timeText) ?: return ToolResults.error("bad_arguments", "time must be HH:mm, 00:00 to 23:59.")
                args.string("date")?.takeIf { it.isNotBlank() }?.let { text ->
                    val target = ClockDates.at(text, hour, minute) ?: return ToolResults.error("bad_arguments", "date must be yyyy-MM-dd.")
                    val now = System.currentTimeMillis()
                    if (target <= now) return ToolResults.error("bad_arguments", "That date and time are in the past.")
                    val pendingSet = ScheduledActions.all(ctx.context).firstOrNull { action ->
                        action.at in (target - ALARM_DAY_MILLIS)..target && action.calls.any { call ->
                            call.tool == "set_alarm" && ClockTimes.parse(call.arguments.string("time")) == (hour to minute)
                        }
                    }
                    if (pendingSet != null) {
                        ScheduledActions.remove(ctx.context, pendingSet.id)
                        return ToolResults.ok("status" to "removed", "alarm" to LocalTimes.format(target, false), "message" to "That alarm was not set in the clock app yet; its pending set is removed.")
                    }
                    if (target - now > SKIP_WINDOW_MILLIS) {
                        val at = target - SKIP_WINDOW_MILLIS
                        ScheduledActions.add(ctx.context, at, "skip alarm ${LocalTimes.format(target, false)}", listOf(ScheduledCall(name, JsonObject(args - "date"))), target)
                        return ToolResults.ok("status" to "scheduled", "skips" to LocalTimes.format(target, false), "skipped_by_app_at" to LocalTimes.format(at, false))
                    }
                }
                intent.putExtra(AlarmClock.EXTRA_ALARM_SEARCH_MODE, AlarmClock.ALARM_SEARCH_MODE_TIME)
                    .putExtra(AlarmClock.EXTRA_HOUR, hour)
                    .putExtra(AlarmClock.EXTRA_MINUTES, minute)
            }
            label != null -> intent.putExtra(AlarmClock.EXTRA_ALARM_SEARCH_MODE, AlarmClock.ALARM_SEARCH_MODE_LABEL)
                .putExtra(AlarmClock.EXTRA_MESSAGE, label)
            else -> {
                if (args.boolean("next") != true && ClockAlarms.ringing() == false) {
                    if (ClockAlarms.timerRinging()) return stopTimer(ctx)
                    return ToolResults.error("not_ringing", "No alarm is ringing. To skip the next one, pass next true or its time.")
                }
                intent.putExtra(AlarmClock.EXTRA_ALARM_SEARCH_MODE, AlarmClock.ALARM_SEARCH_MODE_NEXT)
            }
        }
        val searched = timeText != null || label != null
        val wasRinging = !searched && ClockAlarms.ringing() == true
        val alarms = ctx.context.getSystemService(AlarmManager::class.java)
        val nextBefore = alarms.nextAlarmClock?.triggerTime
        return when (ctx.launcher.launch(intent, "alarm", unlock = false)) {
            LaunchStatus.FAILED -> ToolResults.error("no_clock_app", "No clock app accepted the request.")
            else -> {
                if (searched && withTimeoutOrNull(PICKER_WAIT_MILLIS) { while (!ClockTimers.clockVisible()) delay(PICKER_POLL_MILLIS); true } == true) {
                    MarionetteAccessibilityService.instance?.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME)
                    return ToolResults.error(
                        "no_single_match",
                        "The clock app opened its alarm list instead of acting, so no single alarm matched (none, or several). Nothing was dismissed. Ask the user which alarm (label or days), or check next_alarm, then call again.",
                    )
                }
                when {
                    wasRinging -> if (Verify.within { ClockAlarms.ringing() == false }) ToolResults.ok("status" to "dismissed")
                        else ToolResults.error("not_confirmed", "The clock app got the request, but the alarm still rings. Tell the user.")
                    !searched && nextBefore != null -> if (Verify.within { alarms.nextAlarmClock?.triggerTime != nextBefore }) ToolResults.ok("status" to "dismissed")
                        else ToolResults.error("not_confirmed", "The clock app got the request, but Android still shows the same next alarm. Tell the user you could not confirm it.")
                    else -> ToolResults.ok("status" to "sent to the clock app")
                }
            }
        }
    }

    companion object {
        private const val PICKER_WAIT_MILLIS = 900L
        private const val PICKER_POLL_MILLIS = 100L
    }
}

private const val SKIP_WINDOW_MILLIS = 23 * 60 * 60 * 1000L
private const val ALARM_DAY_MILLIS = 24 * 60 * 60 * 1000L

private suspend fun stopTimer(ctx: ToolContext): JsonObject =
    when (ctx.launcher.launch(Intent(AlarmClock.ACTION_DISMISS_TIMER), "timer", unlock = false)) {
        LaunchStatus.FAILED -> ToolResults.error("no_clock_app", "No clock app accepted the request.")
        else -> ToolResults.ok("status" to "stopped the ringing timer", "note" to "A timer was ringing, not an alarm. No alarm was changed.")
    }

object Verify {
    const val WAIT_MILLIS = 2_000L
    private const val POLL_MILLIS = 50L

    suspend fun within(check: () -> Boolean): Boolean =
        withTimeoutOrNull(WAIT_MILLIS) { while (!check()) delay(POLL_MILLIS); true } == true
}

object ClockAlarms {
    fun ringing(): Boolean? {
        val listener = MarionetteNotificationListener.instance ?: return null
        val timers = ClockTimers.active().map { it.key }.toSet()
        return listener.activeNotifications.orEmpty().any { sbn ->
            sbn.notification.category == Notification.CATEGORY_ALARM && sbn.key !in timers &&
                sbn.notification.flags and (Notification.FLAG_ONGOING_EVENT or Notification.FLAG_NO_CLEAR or Notification.FLAG_FOREGROUND_SERVICE) != 0
        }
    }

    fun timerRinging(): Boolean = ClockTimers.list().any { it.state == "ringing" }
}

class SnoozeAlarmTool : Tool {
    override val name = "snooze_alarm"
    override val category = ToolCategory.TIME
    override val description = "Snooze the alarm that is ringing now."
    override val parameters = schema {
        integer("minutes", "Snooze length. Default: the clock app setting.")
    }

    override fun summary(args: JsonObject) = args.int("minutes")?.let { "$it min" }.orEmpty()

    override fun endsTurn(args: JsonObject, result: JsonObject) = result.isDone()

    override suspend fun execute(args: JsonObject, ctx: ToolContext): JsonObject {
        val ringing = ClockAlarms.ringing()
        if (ringing == false) return ToolResults.error("not_ringing", "No alarm is ringing, so there is nothing to snooze.")
        val intent = Intent(AlarmClock.ACTION_SNOOZE_ALARM)
        args.int("minutes")?.coerceIn(1, 60)?.let { intent.putExtra(AlarmClock.EXTRA_ALARM_SNOOZE_DURATION, it) }
        return when (ctx.launcher.launch(intent, "alarm", unlock = false)) {
            LaunchStatus.FAILED -> ToolResults.error("no_clock_app", "No clock app accepted the request.")
            else -> when {
                ringing == null -> ToolResults.ok("status" to "sent to the clock app")
                Verify.within { ClockAlarms.ringing() == false } -> ToolResults.ok("status" to "snoozed")
                else -> ToolResults.error("not_confirmed", "The clock app got the request, but the alarm still rings. Tell the user.")
            }
        }
    }
}

data class ClockTimer(
    val key: String,
    val label: String?,
    val text: String?,
    val state: String,
    val endsAt: Long?,
    val actions: List<String>,
    val notificationKey: String = key,
    val grouped: Boolean = false,
    val started: Long? = null,
    val unverified: Boolean = false,
)

object ClockTimers {
    val PACKAGES = setOf("com.google.android.deskclock", "com.android.deskclock", "com.sec.android.app.clockpackage", "com.oneplus.deskclock", "com.coloros.alarmclock", "com.huawei.deskclock", "com.miui.clock")
    private val PAUSE = listOf("pause", "pausar", "pausa")
    private val RESUME = listOf("resume", "reanudar", "continuar", "start", "iniciar", "seguir")
    private val RESET = listOf("reset", "restablecer", "eliminar", "delete", "cancel", "borrar", "restaurar", "quitar")
    private val STOP = listOf("stop", "detener", "parar", "dismiss", "descartar", "apagar")
    private val SORT_STATE = Regex("""\|(RUNNING|PAUSED|EXPIRED|MISSED)\|""")
    private val SORT_LEFT = Regex("""⏳(-?)(\d+(?::\d+)*)""")
    private val ALL = listOf("all", "both", "todos", "ambos")
    private const val METRICS = "android.metrics"
    private const val LEAVE_WAIT_MILLIS = 1_500L
    private const val LEAVE_POLL_MILLIS = 50L

    fun active(): List<StatusBarNotification> {
        val listener = MarionetteNotificationListener.instance ?: return emptyList()
        return listener.activeNotifications.orEmpty()
            .filter { it.packageName in PACKAGES && it.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0 }
            .filter { sbn ->
                sbn.notification.actions.orEmpty().any { isAdd(it.title) } ||
                    sbn.notification.extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN) ||
                    SORT_STATE.containsMatchIn(sbn.notification.sortKey.orEmpty()) ||
                    metrics(sbn).isNotEmpty()
            }
    }

    fun list(): List<ClockTimer> = active().flatMap(::expand)

    class Merged(val timers: List<ClockTimer>, val note: String?)

    fun clockVisible(): Boolean = MarionetteAccessibilityService.instance?.visiblePackages().orEmpty().any { it in PACKAGES }

    suspend fun leaveClock() {
        val service = MarionetteAccessibilityService.instance ?: return
        if (!clockVisible()) return
        service.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME)
        withTimeoutOrNull(LEAVE_WAIT_MILLIS) { while (clockVisible() || active().isEmpty()) delay(LEAVE_POLL_MILLIS) }
    }

    fun merged(context: Context): Merged {
        val shown = list()
        val ledger = TimerLedger.all(context)
        val matched = shown.associateWith { t -> TimerLedger.match(ledger, t.started) ?: TimerLedger.matchEnd(ledger, t.endsAt) }
        val labeled = shown.map { t -> if (t.label != null) t else t.copy(label = matched[t]?.label) }
        val partial = shown.any { it.grouped } && shown.none { it.key != it.notificationKey }
        val clockOpen = clockVisible()
        val now = System.currentTimeMillis()
        val open = ledger.filter { e -> e.endsAt > now && e !in matched.values }
        val unlabeled = labeled.filter { it.label == null && !it.grouped }
        if (!partial && open.size == 1 && unlabeled.size == 1) {
            val only = unlabeled.single()
            return Merged(labeled.map { if (it === only) it.copy(label = open.single().label) else it }, null)
        }
        val unseen = open
            .map { e -> ClockTimer("ledger#${e.startedAt}", e.label, null, "running", e.endsAt, emptyList(), "ledger#${e.startedAt}", grouped = true, started = e.startedAt, unverified = true) }
        if (unseen.isEmpty() && !partial) return Merged(labeled, null)
        val why = when {
            clockOpen -> "The clock app is open on screen and hides its timer notifications."
            else -> "The clock app shows only some of several timers."
        }
        return Merged(labeled + unseen, "$why unverified timers come from Marionette's record of the timers it set; one cancelled in the clock app may still appear.")
    }

    fun expand(sbn: StatusBarNotification): List<ClockTimer> {
        val metrics = metrics(sbn)
        if (metrics.isEmpty()) return listOf(describe(sbn))
        val titles = sbn.notification.actions.orEmpty().mapNotNull { it.title?.toString() }
        val now = System.currentTimeMillis()
        return metrics.mapIndexed { index, metric ->
            val value = metric.getBundle("value")
            val zero = value?.getLong("zeroElapsedRealtime", 0L) ?: 0L
            val endsAt = if (value?.getBoolean("countDown") == true && zero > 0) now + (zero - SystemClock.elapsedRealtime()) else null
            val state = when {
                endsAt == null -> "paused"
                endsAt <= now -> "ringing"
                else -> "running"
            }
            ClockTimer("${sbn.key}#$index", metric.getString("label"), null, state, endsAt?.takeIf { it > now }, titles, sbn.key, grouped = true)
        }
    }

    fun describe(sbn: StatusBarNotification): ClockTimer {
        val n = sbn.notification
        val titles = n.actions.orEmpty().mapNotNull { it.title?.toString() }
        val sortKey = n.sortKey.orEmpty()
        val state = when (SORT_STATE.find(sortKey)?.groupValues?.get(1)) {
            "RUNNING" -> "running"
            "PAUSED" -> "paused"
            "EXPIRED", "MISSED" -> "ringing"
            else -> state(titles)
        }
        val countDown = n.extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN) && n.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER)
        val endsAt = when {
            state != "running" -> null
            countDown -> n.`when`
            else -> leftSeconds(sortKey)?.let { sbn.postTime + it * 1000 }
        }
        return ClockTimer(sbn.key, sbn.title, sbn.body, state, endsAt, titles, grouped = titles.any { has(it, ALL) }, started = TimerLedger.startedAt(sortKey))
    }

    fun leftSeconds(sortKey: String): Long? {
        val match = SORT_LEFT.find(sortKey) ?: return null
        val seconds = match.groupValues[2].split(':').fold(0L) { total, part -> total * 60 + (part.toLongOrNull() ?: return null) }
        return if (match.groupValues[1] == "-") -seconds else seconds
    }

    @Suppress("DEPRECATION")
    private fun metrics(sbn: StatusBarNotification): List<Bundle> =
        runCatching { sbn.notification.extras.getParcelableArrayList<Bundle>(METRICS) }.getOrNull().orEmpty()

    fun state(titles: List<String>): String = when {
        titles.any { has(it, STOP) } && titles.none { has(it, PAUSE) } -> "ringing"
        titles.any { has(it, RESUME) } -> "paused"
        else -> "running"
    }

    fun button(sbn: StatusBarNotification, kind: String): Notification.Action? = sbn.notification.actions.orEmpty().firstOrNull { action ->
        val title = action.title
        when (kind) {
            "add" -> isAdd(title)
            "pause" -> has(title, PAUSE)
            "resume" -> has(title, RESUME)
            "reset" -> has(title, RESET)
            "stop" -> has(title, STOP)
            else -> false
        }
    }

    fun isAdd(title: CharSequence?): Boolean {
        val t = title?.toString().orEmpty().trim().lowercase()
        return t.startsWith("+") || ("1" in t && ("min" in t || ":" in t))
    }

    private fun has(title: CharSequence?, words: List<String>): Boolean {
        val parts = InstalledApps.fold(title?.toString().orEmpty()).split(' ')
        return parts.any { part -> words.any { part.startsWith(it) } }
    }
}

class TimersTool : Tool {
    override val name = "timers"
    override val category = ToolCategory.TIME
    override val description =
        "Manage timers already set in the clock app: list (time left), add minutes, pause, resume, cancel a running or paused timer, " +
            "or stop one that is ringing. With several timers, pick one by label. Start new timers with set_timer."
    override val parameters = schema {
        string("action", "What to do.", required = true, enum = listOf("list", "add", "pause", "resume", "cancel", "stop"))
        integer("minutes", "Minutes to add, for add. 1 to 60.")
        string("label", "Label or text of the timer, when there are several.")
        boolean("all", "Apply the action to every timer, e.g. cancel all.")
        boolean("newest", "Pick the most recently set timer (\"the last one\").")
    }

    override fun summary(args: JsonObject) = listOfNotNull(args.string("action"), args.int("minutes")?.let { "+$it min" }).joinToString(" ")

    override fun endsTurn(args: JsonObject, result: JsonObject) = args.string("action") != "list" && result.isDone()

    override suspend fun execute(args: JsonObject, ctx: ToolContext): JsonObject {
        if (Access.listener(ctx.context) == null) return Access.listenerMissing(ctx.context)
        val action = args.string("action") ?: return ToolResults.error("bad_arguments", "action is required.")
        ClockTimers.leaveClock()
        val merged = ClockTimers.merged(ctx.context)
        val all = merged.timers
        if (action == "list") return ToolResults.ok("count" to all.size, "timers" to all.map(::view), "note" to merged.note)
        if (action == "stop" && all.none { it.state == "ringing" }) {
            if (MarionetteNotificationListener.instance != null && !ClockTimers.clockVisible()) return ToolResults.error("not_ringing", "No timer is ringing.")
            return dismissRinging(ctx)
        }
        val label = args.string("label")?.takeIf { it.isNotBlank() }?.let(InstalledApps::fold)
        val byLabel = all.filter { label == null || label in InstalledApps.fold("${it.label.orEmpty()} ${it.text.orEmpty()}") }
            .ifEmpty { all.takeIf { it.size == 1 && it[0].label == null }.orEmpty() }
        val candidates = byLabel.filter { timer ->
            when (action) {
                "stop" -> timer.state == "ringing"
                "pause" -> timer.state == "running"
                "resume" -> timer.state == "paused"
                else -> true
            }
        }
        if (candidates.isEmpty()) return ToolResults.error("not_found", if (all.isEmpty()) "No timer is set." else "No timer matches. Timers: ${all.map(::view)}.")
        val picked = if (args.boolean("newest") == true && args.boolean("all") != true) listOfNotNull(candidates.lastOrNull()) else candidates
        if (picked.size > 1 && args.boolean("all") != true) {
            return ToolResults.error("ambiguous", "Several timers: ${candidates.map(::view)}. Pass label, or all.")
        }
        if (picked.any { it.grouped }) {
            val shared = picked.firstOrNull { !it.unverified }?.notificationKey
            val everyTimer = when (action) {
                "cancel" -> picked.size == all.size
                "stop" -> picked.size == all.count { it.state == "ringing" }
                else -> false
            }
            if (everyTimer && (shared == null || !press(shared, if (action == "stop") "stop" else "reset", 1))) {
                val buttons = ClockTimers.active().firstOrNull { it.key == shared }?.notification?.actions?.mapNotNull { it.title?.toString() }.orEmpty()
                return ToolResults.error(
                    "clock_ui_needed",
                    "The clock app's shared timer notification offers no ${if (action == "stop") "stop" else "reset"} button now (buttons: ${buttons.ifEmpty { listOf("none") }.joinToString()}). " +
                        "Open the clock app with open_app, go to its Timer tab and use ui_act. Element ids change after each tap: read the new elements before the next tap.",
                )
            }
            val direct = if (picked.size == 1 && action in setOf("pause", "resume", "add", "stop")) {
                ClockTimers.active().filter { sbn -> ClockTimers.button(sbn, action) != null && ClockTimers.expand(sbn).none { it.grouped } }.singleOrNull()
            } else {
                null
            }
            if (!everyTimer && direct != null) {
                val minutes = (args.int("minutes") ?: 1).coerceIn(1, MAX_ADD_MINUTES)
                if (press(direct.key, action, if (action == "add") minutes else 1)) {
                    return ToolResults.ok("status" to "done", "action" to action, "minutes_added" to minutes.takeIf { action == "add" }, "timers" to ClockTimers.list().filter { it.key == direct.key }.map(::view))
                }
            }
            if (!everyTimer) {
                return ToolResults.error(
                    "clock_ui_needed",
                    "With several timers the clock app shows one shared notification without buttons for each timer. " +
                        "To ${if (action == "add") "add time to" else action} one timer, open the clock app with open_app, go to its Timer tab and use ui_act. To cancel every timer, or stop every ringing one, call timers with all true.",
                )
            }
            if (action == "cancel") TimerLedger.clear(ctx.context)
            return ToolResults.ok("status" to "done", "action" to action, "timers" to picked.size)
        }
        val minutes = (args.int("minutes") ?: 1).coerceIn(1, MAX_ADD_MINUTES)
        val done = picked.map { target ->
            val pressed = when (action) {
                "add" -> press(target.key, "add", minutes)
                "pause", "resume", "stop" -> press(target.key, action, 1)
                "cancel" -> cancel(target.key)
                else -> return ToolResults.error("bad_arguments", "Unknown action $action.")
            }
            if (!pressed) return ToolResults.error("no_button", "The clock app shows no button for $action. Buttons: ${target.actions.joinToString()}.")
            target.key
        }
        if (action == "cancel" && picked.size == all.size) TimerLedger.clear(ctx.context)
        else if (action == "cancel" || action == "stop") TimerLedger.remove(ctx.context, picked.map { it.started })
        val after = ClockTimers.list().filter { it.notificationKey in done }.map(::view)
        return ToolResults.ok("status" to "done", "action" to action, "minutes_added" to minutes.takeIf { action == "add" }, "timers" to after)
    }

    private suspend fun press(key: String, kind: String, times: Int): Boolean {
        repeat(times) { index ->
            val sbn = ClockTimers.active().firstOrNull { it.key == key } ?: return index > 0
            val button = ClockTimers.button(sbn, kind) ?: return index > 0
            button.actionIntent.send()
            withTimeoutOrNull(PRESS_WAIT_MILLIS) {
                while (ClockTimers.active().firstOrNull { it.key == key }?.let { it.notification.`when` == sbn.notification.`when` && it.postTime == sbn.postTime } == true) delay(POLL_MILLIS)
            } ?: return false
        }
        return true
    }

    private suspend fun cancel(key: String): Boolean {
        if (press(key, "reset", 1)) return true
        if (!press(key, "pause", 1)) return false
        val reset = withTimeoutOrNull(UPDATE_WAIT_MILLIS) {
            var found: Notification.Action? = null
            while (found == null) {
                found = ClockTimers.active().firstOrNull { it.key == key }?.let { ClockTimers.button(it, "reset") }
                if (found == null) delay(POLL_MILLIS)
            }
            found
        } ?: return false
        reset.actionIntent.send()
        return true
    }

    private suspend fun dismissRinging(ctx: ToolContext): JsonObject =
        when (ctx.launcher.launch(Intent(AlarmClock.ACTION_DISMISS_TIMER), "timer", unlock = false)) {
            LaunchStatus.FAILED -> ToolResults.error("no_clock_app", "No clock app accepted the request.")
            else -> ToolResults.ok("status" to "sent to the clock app")
        }

    private fun view(timer: ClockTimer): Map<String, Any?> = mapOf(
        "label" to timer.label,
        "state" to timer.state,
        "ends_at" to timer.endsAt?.let { LocalTimes.format(it, false).substringAfter('T') },
        "left_seconds" to timer.endsAt?.let { ((it - System.currentTimeMillis()) / 1000).coerceAtLeast(0) },
        "shows" to timer.text,
        "unverified" to true.takeIf { timer.unverified },
    ).filterValues { it != null }

    companion object {
        private const val MAX_ADD_MINUTES = 60
        private const val PRESS_WAIT_MILLIS = 1_500L
        private const val UPDATE_WAIT_MILLIS = 2_500L
        private const val POLL_MILLIS = 40L
    }
}
