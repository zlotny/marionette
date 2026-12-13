package dev.marionette.tools

import android.Manifest
import android.content.ContentUris
import android.content.ContentResolver
import android.content.ContentValues
import android.provider.CalendarContract
import android.content.res.Resources
import dev.marionette.R
import dev.marionette.core.arr
import dev.marionette.core.boolean
import dev.marionette.core.int
import dev.marionette.core.string
import dev.marionette.core.text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

object LocalTimes {
    private val zone: ZoneId get() = ZoneId.systemDefault()

    fun parse(text: String?): LocalDateTime? {
        val t = text?.trim()?.replace(' ', 'T')?.takeIf { it.isNotEmpty() } ?: return null
        return runCatching { LocalDateTime.parse(t) }.getOrNull()
            ?: runCatching { LocalDateTime.parse(t.take(16)) }.getOrNull()
            ?: runCatching { LocalDate.parse(t.take(10)).atStartOfDay() }.getOrNull()
    }

    fun isDateOnly(text: String?): Boolean = text?.trim()?.length == 10

    fun millis(time: LocalDateTime): Long = time.atZone(zone).toInstant().toEpochMilli()

    fun format(time: LocalDateTime, allDay: Boolean): String =
        if (allDay) time.toLocalDate().toString() else time.format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm"))

    fun format(millis: Long, allDay: Boolean): String {
        val z = if (allDay) ZoneOffset.UTC else zone
        val time = java.time.Instant.ofEpochMilli(millis).atZone(z).toLocalDateTime()
        return if (allDay) time.toLocalDate().toString() else time.format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm"))
    }
}

class ListEventsTool : Tool {
    override val name = "list_events"
    override val readOnly = true
    override val category = ToolCategory.CALENDAR
    override val permissions = listOf(Manifest.permission.READ_CALENDAR)
    override val description =
        "List calendar events between two local times. Default: from now to the end of tomorrow; with query, or limit without to, the next 365 days. " +
            "query matches every word in the title or location; with query, a repeating event shows once, at its next repeat."
    override val parameters = schema {
        string("since", "Start, local yyyy-MM-ddTHH:mm or yyyy-MM-dd. Default now.")
        string("until", "End; a date includes that whole day. Default end of tomorrow.")
        string("query", "Only events whose title contains this text.")
        string("calendar", "Only the calendar with this name, e.g. \"trabajo\".")
        integer("calendar_id", "Only this calendar, from list_calendars.")
        integer("limit", "Maximum results. Default 20.")
    }

    override fun summary(args: JsonObject) = listOfNotNull(humanTime(args.firstString("since", "from")), humanTime(args.firstString("until", "to"))).joinToString(" – ")

    override suspend fun execute(args: JsonObject, ctx: ToolContext): JsonObject = withContext(Dispatchers.IO) {
        val from = LocalTimes.parse(args.firstString("since", "from")) ?: LocalDateTime.now()
        val farDefault = args.string("query") != null || args.int("limit") != null
        val untilText = args.firstString("until", "to")
        val to = LocalTimes.parse(untilText)?.let { if (LocalTimes.isDateOnly(untilText)) it.plusDays(1) else it }
            ?: if (farDefault) from.plusDays(FAR_DAYS) else LocalDate.now().plusDays(2).atStartOfDay()
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, LocalTimes.millis(from))
            ContentUris.appendId(it, LocalTimes.millis(to))
        }.build()
        val projection = arrayOf(
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.ALL_DAY,
            CalendarContract.Instances.EVENT_LOCATION,
            CalendarContract.Instances.CALENDAR_DISPLAY_NAME,
            CalendarContract.Instances.EVENT_ID,
            CalendarContract.Instances.RRULE,
            CalendarContract.Instances.DESCRIPTION,
            CalendarContract.Instances.STATUS,
        )
        val calendarId = args.long("calendar_id") ?: args.string("calendar")?.takeIf { it.isNotBlank() }?.let { name ->
            val calendars = Calendars.writable(ctx.context.contentResolver)
            Calendars.byName(calendars, name)?.id
                ?: return@withContext ToolResults.error("not_found", "No calendar named \"$name\". Calendars: ${calendars.joinToString { it.name }}.")
        }
        val selection = calendarId?.let { "${CalendarContract.Instances.CALENDAR_ID} = ?" }
        val selectionArgs = calendarId?.let { arrayOf(it.toString()) }
        val query = args.string("query")?.takeIf { it.isNotBlank() }
        val events = mutableListOf<Map<String, Any?>>()
        ctx.context.contentResolver.query(uri, projection, selection, selectionArgs, "${CalendarContract.Instances.BEGIN} ASC")?.use { c ->
            while (c.moveToNext()) {
                val title = c.getString(0).orEmpty()
                if (!c.isNull(9) && c.getInt(9) == CalendarContract.Events.STATUS_CANCELED) continue
                if (query != null && !EventMatch.matches("$title ${c.getString(4).orEmpty()}", query)) continue
                val allDay = c.getInt(3) == 1
                events += mapOf(
                    "id" to c.getLong(6),
                    "title" to title,
                    "start" to LocalTimes.format(c.getLong(1), allDay),
                    "end" to LocalTimes.format(c.getLong(2), allDay),
                    "all_day" to allDay,
                    "location" to c.getString(4)?.takeIf { it.isNotBlank() },
                    "calendar" to c.getString(5),
                    "repeats" to c.getString(7)?.isNotBlank()?.takeIf { it },
                    "notes" to c.getString(8)?.trim()?.takeIf { it.isNotEmpty() }?.let { if (it.length > NOTES_CHARS) it.take(NOTES_CHARS) + "…" else it },
                    "links" to c.getString(8)?.let { notes -> LINK.findAll(notes).map { it.value }.distinct().take(MAX_LINKS).toList().takeIf { it.isNotEmpty() } },
                ).filterValues { it != null }
            }
        }
        val limit = (args.int("limit") ?: 20).coerceIn(1, 100)
        val shown = if (query != null) events.distinctBy { it["id"] } else events
        ToolResults.ok("count" to shown.size, "events" to shown.take(limit))
    }

    companion object {
        private const val FAR_DAYS = 365L
        private const val NOTES_CHARS = 300
        private const val MAX_LINKS = 3
        private val LINK = Regex("""https?://[^\s<>"]+""")
    }
}

class CreateEventTool : Tool {
    override val name = "create_event"
    override val category = ToolCategory.CALENDAR
    override val permissions = listOf(Manifest.permission.WRITE_CALENDAR, Manifest.permission.READ_CALENDAR)
    override val description =
        "Add an event or reminder to the user's primary calendar, or to a calendar by name. repeat_days makes it weekly on those days. " +
            "The result lists events at the same time in overlaps; tell the user about them."
    override val parameters = schema {
        string("title", "Event title in the user's own words and language.", required = true)
        string("start", "Local start as yyyy-MM-ddTHH:mm, or yyyy-MM-dd for an all-day event.", required = true)
        string("end", "Local end. Default: start plus 1 hour, or one day for all-day events.")
        string("location", "Optional location.")
        string("description", "Optional notes.")
        integer("reminder_minutes", "Minutes before start for a notification reminder. Default 10. For \"remind me\", use 0.")
        string("calendar", "Calendar name or account, e.g. \"trabajo\". Default: the primary calendar.")
        integer("calendar_id", "Calendar id from list_calendars, instead of calendar.")
        stringArray("repeat_days", "Repeat every week on these days.", enum = listOf("mon", "tue", "wed", "thu", "fri", "sat", "sun"))
        string("repeat_until", "Last date of the repeat, yyyy-MM-dd. Default: no end.")
    }

    override fun summary(args: JsonObject) = listOfNotNull(args.string("title"), humanTime(args.string("start"))).joinToString(" · ")

    override fun spoken(args: JsonObject, result: JsonObject, res: Resources): String? {
        val title = result.string("title") ?: return null
        if (result.string("status") == "exists") return res.getString(R.string.spoken_event_exists, listOfNotNull(title, humanTime(result.string("start"), res.spokenLocale(), long = true)).joinToString(", "))
        val repeats = args["repeat_days"].arr()?.mapNotNull { it.text() }?.takeIf { result.boolean("repeats") == true }?.let { res.days(it) }
        val created = res.getString(R.string.spoken_event_created, listOfNotNull(title, humanTime(result.string("start"), res.spokenLocale(), long = true), repeats?.let { res.getString(R.string.spoken_repeats, it) }).joinToString(", "))
        val overlaps = result["overlaps"].arr()?.mapNotNull { it.text() }.orEmpty()
        val past = res.getString(R.string.spoken_event_past).takeIf { result.string("warning") != null }
        val overlap = overlaps.takeIf { it.isNotEmpty() }?.let { res.getString(R.string.spoken_event_overlaps, it.joinToString(", ")) }
        return listOfNotNull(created, past, overlap).joinToString(" ")
    }

    override fun endsTurn(args: JsonObject, result: JsonObject) = result.isDone()

    override suspend fun execute(args: JsonObject, ctx: ToolContext): JsonObject = withContext(Dispatchers.IO) {
        val title = args.string("title")?.takeIf { it.isNotBlank() } ?: return@withContext ToolResults.error("bad_arguments", "title is required.")
        val startText = args.string("start")
        val start = LocalTimes.parse(startText) ?: return@withContext ToolResults.error("bad_arguments", "start must be yyyy-MM-ddTHH:mm or yyyy-MM-dd.")
        val allDay = LocalTimes.isDateOnly(startText)
        val end = LocalTimes.parse(args.string("end"))?.takeIf { it.isAfter(start) } ?: if (allDay) start.plusDays(1) else start.plusHours(1)
        val calendars = Calendars.writable(ctx.context.contentResolver)
        val calendarId = args.long("calendar_id")?.let { id ->
            calendars.firstOrNull { it.id == id }?.id ?: return@withContext ToolResults.error("not_found", "No writable calendar with id $id. Use list_calendars.")
        } ?: args.string("calendar")?.takeIf { it.isNotBlank() }?.let { name ->
            Calendars.byName(calendars, name)?.id
                ?: return@withContext ToolResults.error("not_found", "No calendar named \"$name\". Calendars: ${calendars.joinToString { it.name }}.")
        } ?: Calendars.primary(calendars)?.id ?: return@withContext ToolResults.error("no_calendar", "No writable calendar on this phone.")
        val rule = args["repeat_days"].arr()?.mapNotNull { it.text() }?.takeIf { it.isNotEmpty() }?.let { days ->
            Recurrence.weekly(days, args.string("repeat_until")) ?: return@withContext ToolResults.error("bad_arguments", "repeat_days must be mon to sun; repeat_until yyyy-MM-dd.")
        }
        if (rule == null) Calendars.identical(ctx.context.contentResolver, title, spanMillis(start, allDay), spanMillis(end, allDay))?.let { existing ->
            return@withContext ToolResults.ok(
                "status" to "exists", "id" to existing, "title" to title, "start" to LocalTimes.format(start, allDay),
                "message" to "An event with this title and time is already in the calendar. Nothing was added.",
            )
        }
        val values = ContentValues().apply {
            put(CalendarContract.Events.CALENDAR_ID, calendarId)
            put(CalendarContract.Events.TITLE, title)
            args.string("location")?.let { put(CalendarContract.Events.EVENT_LOCATION, it) }
            args.string("description")?.let { put(CalendarContract.Events.DESCRIPTION, it) }
            putTimes(this, start, end, allDay)
            if (rule != null) {
                put(CalendarContract.Events.RRULE, rule)
                put(CalendarContract.Events.DURATION, Recurrence.duration(getAsLong(CalendarContract.Events.DTEND) - getAsLong(CalendarContract.Events.DTSTART)))
                remove(CalendarContract.Events.DTEND)
            }
        }
        val uri = ctx.context.contentResolver.insert(CalendarContract.Events.CONTENT_URI, values)
            ?: return@withContext ToolResults.error("insert_failed", "The calendar rejected the event.")
        val eventId = ContentUris.parseId(uri)
        Calendars.setReminder(ctx.context.contentResolver, eventId, args.int("reminder_minutes") ?: 10)
        val multiDay = allDay && end.toLocalDate().isAfter(start.toLocalDate().plusDays(1))
        val overlaps = if (multiDay) emptyList() else Calendars.overlaps(ctx.context.contentResolver, eventId, spanMillis(start, allDay), spanMillis(end, allDay))
        ToolResults.ok(
            "status" to "created", "id" to eventId, "title" to title,
            "overlaps" to overlaps.takeIf { it.isNotEmpty() },
            "start" to LocalTimes.format(start, allDay), "end" to LocalTimes.format(end, allDay),
            "calendar" to calendars.firstOrNull { it.id == calendarId }?.name,
            "all_day" to allDay.takeIf { it }, "repeats" to (rule != null).takeIf { it },
            "warning" to "The event is in the past. Tell the user.".takeIf { rule == null && LocalTimes.millis(end) < System.currentTimeMillis() },
        )
    }
}

data class CalendarInfo(val id: Long, val name: String, val account: String, val primary: Boolean, val visible: Boolean)

object Calendars {
    fun writable(resolver: ContentResolver): List<CalendarInfo> {
        val projection = arrayOf(
            CalendarContract.Calendars._ID,
            CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
            CalendarContract.Calendars.ACCOUNT_NAME,
            CalendarContract.Calendars.IS_PRIMARY,
            CalendarContract.Calendars.VISIBLE,
        )
        val selection = "${CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL} >= ${CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR}"
        val out = mutableListOf<CalendarInfo>()
        resolver.query(CalendarContract.Calendars.CONTENT_URI, projection, selection, null, null)?.use { c ->
            while (c.moveToNext()) out += CalendarInfo(c.getLong(0), c.getString(1).orEmpty(), c.getString(2).orEmpty(), c.getInt(3) == 1, c.getInt(4) == 1)
        }
        return out
    }

    fun byName(calendars: List<CalendarInfo>, name: String): CalendarInfo? {
        val folded = InstalledApps.fold(name)
        return calendars.firstOrNull { InstalledApps.fold(it.name) == folded }
            ?: calendars.firstOrNull { folded in InstalledApps.fold(it.name) || folded in InstalledApps.fold(it.account) }
    }

    fun primary(calendars: List<CalendarInfo>): CalendarInfo? =
        calendars.firstOrNull { it.primary && it.visible } ?: calendars.firstOrNull { it.visible } ?: calendars.firstOrNull()

    fun overlaps(resolver: ContentResolver, eventId: Long, begin: Long, end: Long): List<String> {
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, begin - 1)
            ContentUris.appendId(it, end + 1)
        }.build()
        val projection = arrayOf(CalendarContract.Instances.TITLE, CalendarContract.Instances.EVENT_ID, CalendarContract.Instances.BEGIN, CalendarContract.Instances.END, CalendarContract.Instances.STATUS)
        val out = linkedSetOf<String>()
        runCatching {
            resolver.query(uri, projection, null, null, "${CalendarContract.Instances.BEGIN} ASC")?.use { c ->
                while (c.moveToNext() && out.size < MAX_OVERLAPS) {
                    if (c.getLong(1) == eventId || (!c.isNull(4) && c.getInt(4) == CalendarContract.Events.STATUS_CANCELED)) continue
                    if (c.getLong(2) < end && c.getLong(3) > begin) c.getString(0)?.takeIf { it.isNotBlank() }?.let(out::add)
                }
            }
        }
        return out.toList()
    }

    fun identical(resolver: ContentResolver, title: String, begin: Long, end: Long): Long? {
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, begin)
            ContentUris.appendId(it, end)
        }.build()
        val wanted = InstalledApps.fold(title)
        val projection = arrayOf(CalendarContract.Instances.TITLE, CalendarContract.Instances.EVENT_ID, CalendarContract.Instances.BEGIN, CalendarContract.Instances.END, CalendarContract.Instances.STATUS)
        return runCatching {
            resolver.query(uri, projection, null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    if (!c.isNull(4) && c.getInt(4) == CalendarContract.Events.STATUS_CANCELED) continue
                    if (c.getLong(2) == begin && c.getLong(3) == end && InstalledApps.fold(c.getString(0).orEmpty()) == wanted) return@use c.getLong(1)
                }
                null
            }
        }.getOrNull()
    }

    private const val MAX_OVERLAPS = 3

    fun setReminder(resolver: ContentResolver, eventId: Long, minutes: Int) {
        resolver.delete(CalendarContract.Reminders.CONTENT_URI, "${CalendarContract.Reminders.EVENT_ID} = ?", arrayOf(eventId.toString()))
        resolver.insert(
            CalendarContract.Reminders.CONTENT_URI,
            ContentValues().apply {
                put(CalendarContract.Reminders.EVENT_ID, eventId)
                put(CalendarContract.Reminders.MINUTES, minutes.coerceIn(0, 40_320))
                put(CalendarContract.Reminders.METHOD, CalendarContract.Reminders.METHOD_ALERT)
            },
        )
    }
}

private fun spanMillis(time: LocalDateTime, allDay: Boolean): Long =
    if (allDay) time.toLocalDate().atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli() else LocalTimes.millis(time)

private fun putTimes(values: ContentValues, start: LocalDateTime, end: LocalDateTime, allDay: Boolean) = values.apply {
    if (allDay) {
        put(CalendarContract.Events.ALL_DAY, 1)
        put(CalendarContract.Events.EVENT_TIMEZONE, "UTC")
        put(CalendarContract.Events.DTSTART, start.toLocalDate().atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli())
        put(CalendarContract.Events.DTEND, end.toLocalDate().atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli())
    } else {
        put(CalendarContract.Events.ALL_DAY, 0)
        put(CalendarContract.Events.EVENT_TIMEZONE, ZoneId.systemDefault().id)
        put(CalendarContract.Events.DTSTART, LocalTimes.millis(start))
        put(CalendarContract.Events.DTEND, LocalTimes.millis(end))
    }
}

object Recurrence {
    private val DAYS = mapOf("mon" to "MO", "tue" to "TU", "wed" to "WE", "thu" to "TH", "fri" to "FR", "sat" to "SA", "sun" to "SU")

    fun weekly(days: List<String>, until: String?): String? {
        val codes = days.map { DAYS[it.trim().lowercase().take(3)] ?: return null }.distinct()
        val end = until?.takeIf { it.isNotBlank() }?.let { text ->
            val date = runCatching { LocalDate.parse(text.trim().take(10)) }.getOrNull() ?: return null
            ";UNTIL=${untilStamp(date)}"
        }.orEmpty()
        return "FREQ=WEEKLY;BYDAY=${codes.joinToString(",")}$end"
    }

    fun duration(millis: Long): String = "P${(millis / 1000).coerceAtLeast(60)}S"

    private val RFC_DURATION = Regex("""^([+-])?P(?:(\d+)W)?(?:(\d+)D)?(?:T(?:(\d+)H)?(?:(\d+)M)?(?:(\d+)S)?)?$|^P(\d+)S$""")

    fun durationMillis(text: String): Long {
        val m = RFC_DURATION.find(text.trim().uppercase()) ?: return 0L
        val g = m.groupValues.map { it.toLongOrNull() ?: 0L }
        val seconds = g[2] * 604_800 + g[3] * 86_400 + g[4] * 3_600 + g[5] * 60 + g[6] + g[7]
        return seconds * 1000 * if (m.groupValues[1] == "-") -1 else 1
    }

    fun until(rule: String, lastDay: LocalDate): String {
        val parts = rule.split(';').filterNot { it.startsWith("UNTIL=") || it.startsWith("COUNT=") }
        return (parts + "UNTIL=${untilStamp(lastDay)}").joinToString(";")
    }

    fun untilStamp(lastDay: LocalDate, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): String =
        lastDay.plusDays(1).atStartOfDay(zone).minusSeconds(1).withZoneSameInstant(ZoneOffset.UTC)
            .format(DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'"))
}

object SeriesEdit {
    private val instanceProjection = arrayOf(CalendarContract.Instances.BEGIN, CalendarContract.Instances.END, CalendarContract.Instances.ALL_DAY)

    private fun instance(resolver: ContentResolver, id: Long, whenText: String?): Triple<Long, Long, Boolean>? {
        val day = whenText?.let { LocalTimes.parse(it) }?.toLocalDate() ?: return null
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, LocalTimes.millis(day.minusDays(1).atStartOfDay()))
            ContentUris.appendId(it, LocalTimes.millis(day.plusDays(2).atStartOfDay()))
        }.build()
        return resolver.query(uri, instanceProjection, "${CalendarContract.Instances.EVENT_ID} = ?", arrayOf(id.toString()), "${CalendarContract.Instances.BEGIN} ASC")?.use { c ->
            while (c.moveToNext()) {
                val allDay = c.getInt(2) == 1
                if (LocalTimes.parse(LocalTimes.format(c.getLong(0), allDay))?.toLocalDate() == day) return@use Triple(c.getLong(0), c.getLong(1), allDay)
            }
            null
        }
    }

    private val STAMP = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'")

    data class Series(val start: Long, val duration: String, val rule: String, val exdates: List<Long>, val zone: String, val allDay: Boolean)

    fun read(resolver: ContentResolver, id: Long): Series? = resolver.query(
        ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, id),
        arrayOf(CalendarContract.Events.DTSTART, CalendarContract.Events.DURATION, CalendarContract.Events.RRULE, CalendarContract.Events.EXDATE, CalendarContract.Events.EVENT_TIMEZONE, CalendarContract.Events.ALL_DAY),
        null, null, null,
    )?.use { c ->
        if (!c.moveToFirst() || c.getString(2).isNullOrBlank()) return@use null
        val exdates = c.getString(3).orEmpty().split(',').mapNotNull { stamp ->
            runCatching { LocalDateTime.parse(stamp.trim().removeSuffix("Z"), DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss")).toInstant(ZoneOffset.UTC).toEpochMilli() }.getOrNull()
        }
        Series(c.getLong(0), c.getString(1) ?: "P3600S", c.getString(2), exdates, c.getString(4) ?: ZoneId.systemDefault().id, c.getInt(5) == 1)
    }

    fun write(resolver: ContentResolver, id: Long, series: Series, extra: ContentValues = ContentValues()): Boolean {
        val values = ContentValues(extra).apply {
            put(CalendarContract.Events.DTSTART, series.start)
            putNull(CalendarContract.Events.DTEND)
            put(CalendarContract.Events.DURATION, series.duration)
            put(CalendarContract.Events.RRULE, series.rule)
            put(CalendarContract.Events.EVENT_TIMEZONE, series.zone)
            put(CalendarContract.Events.ALL_DAY, if (series.allDay) 1 else 0)
            if (series.exdates.isEmpty()) putNull(CalendarContract.Events.EXDATE)
            else put(CalendarContract.Events.EXDATE, series.exdates.distinct().sorted().joinToString(",") { java.time.Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).format(STAMP) })
        }
        return resolver.update(ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, id), values, null, null) > 0
    }

    private fun exclude(resolver: ContentResolver, id: Long, begin: Long): Boolean {
        val series = read(resolver, id) ?: return false
        return write(resolver, id, series.copy(exdates = series.exdates + begin))
    }

    fun cancelOne(resolver: ContentResolver, id: Long, whenText: String?): JsonObject {
        val (begin, _, allDay) = instance(resolver, id, whenText) ?: return ToolResults.error("bad_arguments", "Pass on with the date of the repeat to delete.")
        if (!exclude(resolver, id, begin)) return ToolResults.error("delete_failed", "The calendar rejected the change.")
        return ToolResults.ok("status" to "deleted", "id" to id, "date" to LocalTimes.format(begin, allDay).take(10), "series" to "the other repeats stay")
    }

    fun endBefore(resolver: ContentResolver, id: Long, whenText: String?): JsonObject {
        val found = instance(resolver, id, whenText)
        val begin = found?.first ?: whenText?.let { LocalTimes.parse(it) }?.toLocalDate()?.atStartOfDay()?.let(LocalTimes::millis)
            ?: return ToolResults.error("bad_arguments", "Pass on with the first date to delete.")
        val allDay = found?.third ?: false
        val uri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, id)
        val (rule, firstStart) = resolver.query(uri, arrayOf(CalendarContract.Events.RRULE, CalendarContract.Events.DTSTART), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0).orEmpty() to c.getLong(1) else null
        } ?: return ToolResults.error("not_found", "No event with id $id.")
        val day = LocalTimes.parse(LocalTimes.format(begin, allDay))!!.toLocalDate()
        if (begin <= firstStart) {
            resolver.delete(uri, null, null)
            return ToolResults.ok("status" to "deleted", "id" to id, "series" to "the whole series, it had no earlier repeats")
        }
        val series = read(resolver, id) ?: return ToolResults.error("not_found", "No event with id $id.")
        if (!write(resolver, id, series.copy(rule = Recurrence.until(rule, day.minusDays(1))))) return ToolResults.error("delete_failed", "The calendar rejected the change.")
        return ToolResults.ok("status" to "ended", "id" to id, "last_date" to day.minusDays(1).toString(), "series" to "earlier repeats stay")
    }

    fun updateOne(resolver: ContentResolver, id: Long, current: EventRow, whenText: String?, startText: String?, endText: String?, changes: ContentValues): JsonObject {
        val (begin, end, allDay) = instance(resolver, id, whenText) ?: return ToolResults.error("bad_arguments", "Pass on with the date of the repeat to change.")
        val copy = resolver.query(
            ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, id),
            arrayOf(CalendarContract.Events.CALENDAR_ID, CalendarContract.Events.TITLE, CalendarContract.Events.EVENT_LOCATION, CalendarContract.Events.DESCRIPTION),
            null, null, null,
        )?.use { c -> if (c.moveToFirst()) ContentValues().apply {
            put(CalendarContract.Events.CALENDAR_ID, c.getLong(0))
            put(CalendarContract.Events.TITLE, c.getString(1))
            c.getString(2)?.let { put(CalendarContract.Events.EVENT_LOCATION, it) }
            c.getString(3)?.let { put(CalendarContract.Events.DESCRIPTION, it) }
        } else null } ?: return ToolResults.error("not_found", "No event with id $id.")
        copy.putAll(changes)
        copy.remove(CalendarContract.Events.DURATION)
        copy.remove(CalendarContract.Events.RRULE)
        val one = current.copy(start = begin, end = end, allDay = allDay, repeats = false)
        val times = if (startText != null || endText != null) {
            one.retime(startText, endText) ?: return ToolResults.error("bad_arguments", "start and end must be yyyy-MM-ddTHH:mm or yyyy-MM-dd, end after start.")
        } else {
            Triple(LocalTimes.parse(LocalTimes.format(begin, allDay))!!, LocalTimes.parse(LocalTimes.format(end, allDay))!!, allDay)
        }
        putTimes(copy, times.first, times.second, times.third)
        val created = resolver.insert(CalendarContract.Events.CONTENT_URI, copy) ?: return ToolResults.error("update_failed", "The calendar rejected the change.")
        if (!exclude(resolver, id, begin)) {
            resolver.delete(created, null, null)
            return ToolResults.error("update_failed", "The calendar rejected the change.")
        }
        return ToolResults.ok(
            "status" to "updated", "id" to ContentUris.parseId(created), "scope" to "this", "title" to copy.getAsString(CalendarContract.Events.TITLE),
            "start" to LocalTimes.format(copy.getAsLong(CalendarContract.Events.DTSTART), times.third), "end" to LocalTimes.format(copy.getAsLong(CalendarContract.Events.DTEND), times.third),
            "series" to "the other repeats stay",
        )
    }
}

object EventMatch {
    fun dateScope(args: JsonObject): JsonObject =
        if (!args.string("on").isNullOrBlank() && args.string("scope").isNullOrBlank()) JsonObject(args + ("scope" to JsonPrimitive("this"))) else args

    suspend fun resolve(args: JsonObject, ctx: ToolContext, addTitle: Boolean = true): Resolution {
        args.long("id")?.let { id ->
            val on = args.string("on")?.let { LocalTimes.parse(it) }?.toLocalDate()
            val occurrence = on?.let { day ->
                withContext(Dispatchers.IO) { instances(ctx.context.contentResolver, day.atStartOfDay(), day.plusDays(1).atStartOfDay()) }.firstOrNull { it.first == id }?.third
            }
            if (on != null && occurrence == null && args.string("scope") != "from") {
                return Resolution.Failed(ToolResults.error("not_found", "Event $id has no repeat on $on. Use list_events."))
            }
            val onWhen = occurrence ?: on?.toString()
            if (!addTitle) return Resolution.Ready(onWhen?.let { JsonObject(args + ("when" to JsonPrimitive(it))) } ?: args)
            val row = withContext(Dispatchers.IO) {
                ctx.context.contentResolver.query(
                    ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, id),
                    arrayOf(CalendarContract.Events.TITLE, CalendarContract.Events.DTSTART, CalendarContract.Events.ALL_DAY, CalendarContract.Events.RRULE),
                    null, null, null,
                )?.use { c -> if (c.moveToFirst()) Triple(c.getString(0).orEmpty(), LocalTimes.format(c.getLong(1), c.getInt(2) == 1), !c.getString(3).isNullOrBlank()) else null }
            } ?: return Resolution.Failed(ToolResults.error("not_found", "No event with id $id. Use list_events."))
            return Resolution.Ready(JsonObject(args + ("title" to JsonPrimitive(row.first)) + ("when" to JsonPrimitive(onWhen ?: row.second)) + ("repeats" to JsonPrimitive(row.third))))
        }
        val match = args.string("match")?.takeIf { it.isNotBlank() } ?: return Resolution.Failed(ToolResults.error("bad_arguments", "Give id or match."))
        val on = args.string("on")?.let { LocalTimes.parse(it) }?.toLocalDate()
        val from = on?.atStartOfDay() ?: LocalDateTime.now().minusHours(2)
        val to = on?.plusDays(1)?.atStartOfDay() ?: LocalDateTime.now().plusDays(SEARCH_DAYS)
        val found = withContext(Dispatchers.IO) { instances(ctx.context.contentResolver, from, to) }.filter { matches(it.second, match) }
        val distinct = found.distinctBy { it.first }
        val events = if (distinct.size > 1 && args.string("scope") in SERIES_SCOPES) {
            withContext(Dispatchers.IO) { distinct.filter { repeats(ctx.context.contentResolver, it.first) } }.ifEmpty { distinct }
        } else {
            distinct
        }
        return when (events.size) {
            0 -> Resolution.Failed(ToolResults.error("not_found", "No event matches \"$match\"${on?.let { " on $it" }.orEmpty()}. Use list_events."))
            1 -> {
                val repeats = withContext(Dispatchers.IO) { repeats(ctx.context.contentResolver, events[0].first) }
                Resolution.Ready(
                    JsonObject(
                        args + ("id" to JsonPrimitive(events[0].first)) + ("when" to JsonPrimitive(events[0].third)) + ("repeats" to JsonPrimitive(repeats)) +
                            listOfNotNull(if (addTitle) "title" to JsonPrimitive(events[0].second) else null),
                    ),
                )
            }
            else -> Resolution.Failed(
                ToolResults.error("ambiguous", "Several events match: ${events.take(6).joinToString("; ") { "id ${it.first}: ${it.second} ${it.third}" }}. Ask which one, then pass its id."),
            )
        }
    }

    suspend fun resolveAll(args: JsonObject, ctx: ToolContext): Resolution {
        val match = args.string("match")?.takeIf { it.isNotBlank() } ?: return Resolution.Failed(ToolResults.error("bad_arguments", "all needs match."))
        val from = args.string("from")?.let { LocalTimes.parse(it) }?.toLocalDate()?.atStartOfDay() ?: LocalDateTime.now().minusHours(2)
        val to = args.string("to")?.let { LocalTimes.parse(it) }?.toLocalDate()?.plusDays(1)?.atStartOfDay() ?: from.plusDays(SEARCH_DAYS)
        val found = withContext(Dispatchers.IO) { instances(ctx.context.contentResolver, from, to) }.filter { matches(it.second, match) }.distinctBy { it.first }
        val single = withContext(Dispatchers.IO) { found.filterNot { repeats(ctx.context.contentResolver, it.first) } }
        if (single.isEmpty()) {
            val hint = if (found.isNotEmpty()) " Only repeating events match; delete them with scope instead." else ""
            return Resolution.Failed(ToolResults.error("not_found", "No single event matches \"$match\" in that range.$hint"))
        }
        return Resolution.Ready(JsonObject(args + ("ids" to JsonArray(single.map { JsonPrimitive(it.first.toString()) }))))
    }

    fun details(resolver: ContentResolver, id: Long): Map<String, Any?>? = resolver.query(
        ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, id),
        arrayOf(CalendarContract.Events.TITLE, CalendarContract.Events.DTSTART, CalendarContract.Events.DTEND, CalendarContract.Events.ALL_DAY, CalendarContract.Events.EVENT_LOCATION, CalendarContract.Events.RRULE, CalendarContract.Events.DURATION),
        null, null, null,
    )?.use { c ->
        if (!c.moveToFirst()) return@use null
        val allDay = c.getInt(3) == 1
        val end = if (c.isNull(2) || c.getLong(2) == 0L) c.getLong(1) + Recurrence.durationMillis(c.getString(6).orEmpty()) else c.getLong(2)
        mapOf(
            "title" to c.getString(0), "start" to LocalTimes.format(c.getLong(1), allDay), "end" to LocalTimes.format(end, allDay),
            "location" to c.getString(4)?.takeIf { it.isNotBlank() }, "rule" to c.getString(5)?.takeIf { it.isNotBlank() },
        ).filterValues { it != null }
    }

    suspend fun nextWithLocation(resolver: ContentResolver, words: String): Pair<String, String>? = withContext(Dispatchers.IO) {
        val now = LocalDateTime.now()
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, LocalTimes.millis(now.minusHours(2)))
            ContentUris.appendId(it, LocalTimes.millis(now.plusDays(NEXT_DAYS)))
        }.build()
        val projection = arrayOf(CalendarContract.Instances.TITLE, CalendarContract.Instances.EVENT_LOCATION)
        resolver.query(uri, projection, null, null, "${CalendarContract.Instances.BEGIN} ASC")?.use { c ->
            while (c.moveToNext()) {
                val title = c.getString(0).orEmpty()
                val location = c.getString(1)?.takeIf { it.isNotBlank() } ?: continue
                if (matches(title, words)) return@withContext title to location
            }
            null
        }
    }

    private fun repeats(resolver: ContentResolver, id: Long): Boolean =
        resolver.query(ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, id), arrayOf(CalendarContract.Events.RRULE), null, null, null)
            ?.use { c -> c.moveToFirst() && !c.getString(0).isNullOrBlank() } == true

    fun matches(title: String, match: String): Boolean {
        val folded = InstalledApps.fold(title)
        val words = InstalledApps.fold(match).split(' ').filter { it.isNotBlank() }
        if (words.isEmpty()) return false
        return words.filter { it.length > 2 }.ifEmpty { words }.all { it in folded }
    }

    private fun instances(resolver: ContentResolver, from: LocalDateTime, to: LocalDateTime): List<Triple<Long, String, String>> {
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, LocalTimes.millis(from))
            ContentUris.appendId(it, LocalTimes.millis(to))
        }.build()
        val projection = arrayOf(CalendarContract.Instances.EVENT_ID, CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN, CalendarContract.Instances.ALL_DAY)
        val out = mutableListOf<Triple<Long, String, String>>()
        resolver.query(uri, projection, null, null, "${CalendarContract.Instances.BEGIN} ASC")?.use { c ->
            while (c.moveToNext()) out += Triple(c.getLong(0), c.getString(1).orEmpty(), LocalTimes.format(c.getLong(2), c.getInt(3) == 1))
        }
        return out
    }

    private const val SEARCH_DAYS = 90L
    private const val NEXT_DAYS = 7L
    private val SERIES_SCOPES = setOf("series", "from")
}

class ListCalendarsTool : Tool {
    override val name = "list_calendars"
    override val readOnly = true
    override val category = ToolCategory.CALENDAR
    override val permissions = listOf(Manifest.permission.READ_CALENDAR)
    override val description = "List the calendars the user can add events to, with ids for create_event and list_events."
    override val parameters = schema {}

    override suspend fun execute(args: JsonObject, ctx: ToolContext): JsonObject = withContext(Dispatchers.IO) {
        val calendars = Calendars.writable(ctx.context.contentResolver)
        val primary = Calendars.primary(calendars)?.id
        ToolResults.ok(
            "calendars" to calendars.map {
                mapOf("id" to it.id, "name" to it.name, "account" to it.account, "primary" to (it.id == primary), "visible" to it.visible)
            },
        )
    }
}

class UpdateEventTool : Tool {
    override val name = "update_event"
    override val category = ToolCategory.CALENDAR
    override val permissions = listOf(Manifest.permission.WRITE_CALENDAR, Manifest.permission.READ_CALENDAR)
    override val description =
        "Change an event: by id from list_events, or directly by match (words of its title) and optionally on (its date), without listing first. " +
            "Pass only the fields to change. A new start without end keeps the duration. " +
            "For a repeating event, scope picks what changes: series (every repeat; a new start changes only the time of day), or this (only the repeat on the date in on). To move one repeat to another day, use on with move_to_date: never create a new event and delete the old one."
    override val parameters = schema {
        integer("id", "Event id from list_events.")
        string("match", "Words of the event title, e.g. \"dentista\". The next 90 days are searched.")
        string("on", "Date of the event, yyyy-MM-dd, when match alone is ambiguous.")
        string("title", "New title.")
        string("move_to_date", "New date, yyyy-MM-dd, keeping the start time and duration (\"move it to Friday\"). The current date goes in on.")
        string("start", "New local start as yyyy-MM-ddTHH:mm, or yyyy-MM-dd for all day.")
        string("end", "New local end.")
        string("location", "New location. Empty text clears it.")
        string("description", "New notes. Empty text clears them.")
        integer("reminder_minutes", "New reminder, minutes before start.")
        string("scope", "Repeating events only. Default: this when on is given, else series.", enum = listOf("series", "this"))
    }

    override fun summary(args: JsonObject) = args.string("title") ?: args.string("match") ?: humanTime(args.string("start")) ?: args.long("id")?.toString().orEmpty()

    override suspend fun resolve(args: JsonObject, ctx: ToolContext): Resolution = EventMatch.resolve(EventMatch.dateScope(args), ctx, addTitle = false)

    override fun spoken(args: JsonObject, result: JsonObject, res: Resources): String? {
        val title = result.string("title") ?: return null
        return res.getString(R.string.spoken_event_updated, listOfNotNull(title, humanTime(result.string("start"), res.spokenLocale(), long = true)).joinToString(", "))
    }

    override fun endsTurn(args: JsonObject, result: JsonObject) = result.isDone()

    override suspend fun execute(args: JsonObject, ctx: ToolContext): JsonObject = withContext(Dispatchers.IO) {
        val id = args.long("id") ?: return@withContext ToolResults.error("bad_arguments", "id is required.")
        val resolver = ctx.context.contentResolver
        val uri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, id)
        val projection = arrayOf(
            CalendarContract.Events.TITLE,
            CalendarContract.Events.DTSTART,
            CalendarContract.Events.DTEND,
            CalendarContract.Events.ALL_DAY,
            CalendarContract.Events.RRULE,
            CalendarContract.Events.DURATION,
        )
        val current = resolver.query(uri, projection, null, null, null)?.use { c ->
            if (!c.moveToFirst()) return@use null
            val end = if (c.isNull(2) || c.getLong(2) == 0L) c.getLong(1) + Recurrence.durationMillis(c.getString(5).orEmpty()) else c.getLong(2)
            EventRow(c.getString(0).orEmpty(), c.getLong(1), end, c.getInt(3) == 1, !c.getString(4).isNullOrBlank())
        } ?: return@withContext ToolResults.error("not_found", "No event with id $id. Use list_events.")
        val values = ContentValues()
        args.string("title")?.takeIf { it.isNotBlank() }?.let { values.put(CalendarContract.Events.TITLE, it) }
        args.string("location")?.let { values.put(CalendarContract.Events.EVENT_LOCATION, it) }
        args.string("description")?.let { values.put(CalendarContract.Events.DESCRIPTION, it) }
        val dateText = args.string("move_to_date")?.takeIf { it.isNotBlank() }
        val startText = args.string("start") ?: dateText?.let { current.onDate(it) ?: return@withContext ToolResults.error("bad_arguments", "move_to_date must be yyyy-MM-dd.") }
        val endText = args.string("end")
        var written = false
        if (current.repeats && args.string("scope") == "this") {
            return@withContext SeriesEdit.updateOne(resolver, id, current, args.string("when"), startText, endText, values)
        }
        if (startText != null || endText != null) {
            if (current.repeats) {
                if (dateText != null) return@withContext ToolResults.error("bad_arguments", "A whole series cannot move to another date. Use scope this for one repeat.")
                val times = current.retime(startText?.let { current.onDate(LocalTimes.format(current.start, current.allDay).take(10), it) }, endText?.let { current.onDate(LocalTimes.format(current.start, current.allDay).take(10), it) })
                    ?: return@withContext ToolResults.error("bad_arguments", "start and end must be yyyy-MM-ddTHH:mm, end after start.")
                if (times.third != current.allDay) return@withContext ToolResults.error("bad_arguments", "A series cannot switch between all day and timed.")
                val series = SeriesEdit.read(resolver, id) ?: return@withContext ToolResults.error("not_found", "No event with id $id.")
                val newStart = LocalTimes.millis(times.first)
                val shift = newStart - series.start
                val moved = series.copy(start = newStart, duration = Recurrence.duration(LocalTimes.millis(times.second) - newStart), exdates = series.exdates.map { it + shift })
                if (!SeriesEdit.write(resolver, id, moved, values)) return@withContext ToolResults.error("update_failed", "The calendar rejected the change.")
                values.clear()
                values.put(CalendarContract.Events.DTSTART, moved.start)
                values.put(CalendarContract.Events.DURATION, moved.duration)
                written = true
            } else {
                val times = current.retime(startText, endText) ?: return@withContext ToolResults.error("bad_arguments", "start and end must be yyyy-MM-ddTHH:mm or yyyy-MM-dd, end after start.")
                putTimes(values, times.first, times.second, times.third)
            }
        }
        val reminder = args.int("reminder_minutes")
        if (values.size() == 0 && reminder == null) return@withContext ToolResults.error("bad_arguments", "Nothing to change.")
        if (!written && values.size() > 0 && resolver.update(uri, values, null, null) == 0) {
            return@withContext ToolResults.error("update_failed", "The calendar rejected the change.")
        }
        reminder?.let { Calendars.setReminder(resolver, id, it) }
        val start = values.getAsLong(CalendarContract.Events.DTSTART) ?: current.start
        val end = values.getAsLong(CalendarContract.Events.DTEND)
            ?: values.getAsString(CalendarContract.Events.DURATION)?.let { start + Recurrence.durationMillis(it) } ?: current.end
        val allDay = values.getAsInteger(CalendarContract.Events.ALL_DAY)?.let { it == 1 } ?: current.allDay
        ToolResults.ok(
            "status" to "updated", "id" to id, "title" to (values.getAsString(CalendarContract.Events.TITLE) ?: current.title),
            "start" to LocalTimes.format(start, allDay), "end" to LocalTimes.format(end, allDay),
            "scope" to "series".takeIf { current.repeats },
        )
    }
}

data class EventRow(val title: String, val start: Long, val end: Long, val allDay: Boolean, val repeats: Boolean) {
    fun onDate(date: String): String? {
        val day = runCatching { LocalDate.parse(date.trim().take(10)) }.getOrNull() ?: return null
        if (allDay) return day.toString()
        val time = LocalTimes.parse(LocalTimes.format(start, false))!!.toLocalTime()
        return day.atTime(time).format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm"))
    }

    fun onDate(date: String, timeText: String): String? {
        if (LocalTimes.isDateOnly(timeText)) return date
        val time = LocalTimes.parse(timeText)?.toLocalTime() ?: return null
        return LocalDate.parse(date).atTime(time).format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm"))
    }

    fun retime(startText: String?, endText: String?): Triple<LocalDateTime, LocalDateTime, Boolean>? {
        val oldStart = LocalTimes.parse(LocalTimes.format(start, allDay))!!
        val oldEnd = LocalTimes.parse(LocalTimes.format(end.coerceAtLeast(start), allDay))!!
        val newStart = if (startText != null) LocalTimes.parse(startText) ?: return null else oldStart
        val allDayNow = if (startText != null) LocalTimes.isDateOnly(startText) else allDay
        val newEnd = when {
            endText != null -> LocalTimes.parse(endText) ?: return null
            else -> newStart.plus(java.time.Duration.between(oldStart, oldEnd))
        }
        val fixedEnd = if (allDayNow && !newEnd.isAfter(newStart)) newStart.plusDays(1) else newEnd
        if (!fixedEnd.isAfter(newStart)) return null
        return Triple(newStart, fixedEnd, allDayNow)
    }
}

class DeleteEventTool : Tool {
    override val name = "delete_event"
    override val category = ToolCategory.CALENDAR
    override val requiresConfirmation = true
    override val permissions = listOf(Manifest.permission.WRITE_CALENDAR, Manifest.permission.READ_CALENDAR)
    override val description =
        "Delete an event: by id from list_events, or directly by match (words of its title) and optionally on (its date). " +
            "For a repeating event, scope picks what goes: series (every repeat), this (only the repeat on the date in on), " +
            "or from (the repeat on the date in on and every later one; earlier ones stay). " +
            "Several events at once (\"all my January shifts\"): match with from and to, and all true; the user confirms once. " +
            "The result lists what was deleted, so it can be created again if the user asks to undo."
    override val parameters = schema {
        integer("id", "Event id from list_events.")
        string("match", "Words of the event title. The next 90 days are searched.")
        string("on", "Date of the event, yyyy-MM-dd.")
        string("from", "With all: first date, yyyy-MM-dd.")
        string("to", "With all: last date, yyyy-MM-dd.")
        boolean("all", "Delete every event that matches in the range, with one confirmation.")
        string("scope", "Repeating events only. Default: this when on is given, else series.", enum = listOf("series", "this", "from"))
    }

    override fun summary(args: JsonObject) = args.string("title") ?: args.string("match") ?: args.long("id")?.toString().orEmpty()

    override suspend fun resolve(args: JsonObject, ctx: ToolContext): Resolution =
        if (args.boolean("all") == true) EventMatch.resolveAll(args, ctx) else EventMatch.resolve(EventMatch.dateScope(args), ctx)

    override fun confirmationPrompt(args: JsonObject, res: Resources): String {
        args["ids"].arr()?.size?.let { count -> return res.getQuantityString(R.plurals.confirm_delete_events, count, count, args.string("match").orEmpty()) }
        val name = summary(args)
        val time = args.string("when")
        val day = time?.take(10)
        return when {
            args.boolean("repeats") == true && args.string("scope") == "this" && day != null -> res.getString(R.string.confirm_delete_event_on, name, day)
            args.boolean("repeats") == true && args.string("scope") == "from" && day != null -> res.getString(R.string.confirm_delete_event_from, name, day)
            args.boolean("repeats") == true -> res.getString(R.string.confirm_delete_event_series, name)
            time != null -> res.getString(R.string.confirm_delete_event_on, name, time.replace('T', ' '))
            else -> res.getString(R.string.confirm_delete_event, name)
        }
    }

    override fun endsTurn(args: JsonObject, result: JsonObject) = result.isDone()

    override fun spoken(args: JsonObject, result: JsonObject, res: Resources): String? {
        val title = result.string("title") ?: return null
        val count = result.int("count")
        if (count != null && count > 1) return res.getString(R.string.spoken_deleted_many, count, title)
        val day = result.string("date") ?: (result["deleted"] as? kotlinx.serialization.json.JsonArray)?.firstOrNull()?.let { (it as? JsonObject)?.string("start") }
        if (result.string("status") == "ended") return res.getString(R.string.spoken_series_ended, title, humanTime(result.string("last_date"), res.spokenLocale(), long = true))
        val series = (result["deleted"] as? kotlinx.serialization.json.JsonArray)?.firstOrNull()?.let { (it as? JsonObject)?.string("rule") } != null
        if (series && result.string("date") == null) return res.getString(R.string.spoken_series_deleted, title)
        return res.getString(R.string.spoken_deleted, listOfNotNull(title, humanTime(day, res.spokenLocale(), long = true)).joinToString(", "))
    }

    override suspend fun execute(args: JsonObject, ctx: ToolContext): JsonObject {
        val result = delete(args, ctx)
        val title = args.string("title") ?: (result["deleted"] as? kotlinx.serialization.json.JsonArray)?.firstOrNull()?.let { (it as? JsonObject)?.string("title") }
        return if (result.isDone() && result["title"] == null && title != null) JsonObject(result + ("title" to JsonPrimitive(title))) else result
    }

    private suspend fun delete(args: JsonObject, ctx: ToolContext): JsonObject = withContext(Dispatchers.IO) {
        args["ids"].arr()?.let { ids ->
            val resolver = ctx.context.contentResolver
            val gone = ids.mapNotNull { it.text()?.toLongOrNull() }.mapNotNull { id ->
                val details = EventMatch.details(resolver, id)
                details.takeIf { resolver.delete(ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, id), null, null) > 0 }
            }
            return@withContext ToolResults.ok("status" to "deleted", "count" to gone.size, "deleted" to gone)
        }
        val id = args.long("id") ?: return@withContext ToolResults.error("bad_arguments", "id is required.")
        val details = EventMatch.details(ctx.context.contentResolver, id)
        when (args.string("scope")?.takeIf { args.boolean("repeats") == true }) {
            "this" -> return@withContext SeriesEdit.cancelOne(ctx.context.contentResolver, id, args.string("when"))
            "from" -> return@withContext SeriesEdit.endBefore(ctx.context.contentResolver, id, args.string("when"))
        }
        val deleted = ctx.context.contentResolver.delete(ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, id), null, null)
        if (deleted == 0) ToolResults.error("not_found", "No event with id $id. Use list_events.") else ToolResults.ok("status" to "deleted", "id" to id, "deleted" to listOfNotNull(details))
    }
}
