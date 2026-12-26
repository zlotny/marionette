package dev.marionette.ui.home

import dev.marionette.R
import dev.marionette.agent.Chat
import dev.marionette.agent.Turn
import dev.marionette.agent.TurnSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class WelcomeTest {
    private val now = 1_800_000_000_000L
    private val hour = 3_600_000L

    private fun chat(id: String, updated: Long, vararg sources: TurnSource, seen: Long = 0, archived: Boolean = false) =
        Chat(id, title = id, updated = updated, archived = archived, seen = seen, turns = sources.mapIndexed { i, s -> Turn(updated + i, "x", s) })

    @Test
    fun resumesTheLatestTypedOrLongVoiceChat() {
        val oneShot = chat("timer", now - 1, TurnSource.VOICE)
        val typed = chat("recipe", now - hour, TurnSource.TEXT)
        val talk = chat("talk", now - 2 * hour, TurnSource.VOICE, TurnSource.VOICE)
        assertEquals("recipe", resumable(listOf(oneShot, typed, talk), "now", now)?.id)
        assertEquals("talk", resumable(listOf(oneShot, typed, talk), "recipe", now)?.id)
        assertNull(resumable(listOf(oneShot, chat("old", now - 13 * hour, TurnSource.TEXT), chat("gone", now, TurnSource.TEXT, archived = true)), "now", now))
    }

    @Test
    fun unseenAgentRepliesComeFirst() {
        val typed = chat("recipe", now, TurnSource.TEXT)
        val answered = chat("build", now - hour, TurnSource.VOICE, TurnSource.AGENT)
        assertTrue(resumable(listOf(typed, answered), "now", now)!!.unread)
        assertFalse(resumable(listOf(typed, answered.copy(seen = now)), "now", now)!!.unread)
    }

    @Test
    fun suggestionsSkipDisabledToolsAndASetAlarm() {
        assertEquals(R.string.suggestion_alarm, DayPart.NIGHT.offered(emptySet(), alarmSet = false).first())
        assertFalse(R.string.suggestion_alarm in DayPart.NIGHT.offered(emptySet(), alarmSet = true))
        assertFalse(R.string.suggestion_calendar in DayPart.MORNING.offered(setOf("list_events"), alarmSet = false))
    }

    @Test
    fun countdownShowsHoursOnlyWhenNeeded() {
        assertEquals("4:32", countdown(272_000))
        assertEquals("1:00:05", countdown(3_605_000))
        assertEquals("0:00", countdown(-5_000))
    }

    private fun times(date: String, place: Place, zone: String): Pair<String, String> {
        val sun = SkyClock.sunTimes(Instant.parse("${date}T12:00:00Z").toEpochMilli() / 86_400_000.0 + 2440587.5, place)
        fun text(julian: Double) = Instant.ofEpochMilli(((julian - 2440587.5) * 86_400_000).toLong()).atZone(ZoneId.of(zone)).toLocalTime().toString().take(5)
        return text(sun.noon - sun.halfDay) to text(sun.noon + sun.halfDay)
    }

    private fun near(expected: String, actual: String) {
        fun minutes(t: String) = t.take(2).toInt() * 60 + t.drop(3).toInt()
        assertTrue("$actual is not near $expected", kotlin.math.abs(minutes(expected) - minutes(actual)) <= 4)
    }

    @Test
    fun sunTimesFollowThePlace() {
        val (rise, set) = times("2026-06-21", Place(40.4168, -3.7038), "Europe/Madrid")
        near("06:45", rise)
        near("21:49", set)
        val (winterRise, winterSet) = times("2026-12-25", Place(43.37, -8.40), "Europe/Madrid")
        near("09:03", winterRise)
        near("18:06", winterSet)
    }

    @Test
    fun dayHasASunAndNightHasAMoon() {
        val coruna = Place(43.37, -8.40)
        val noon = SkyClock.at(Instant.parse("2026-12-25T12:30:00Z").toEpochMilli(), coruna)
        assertTrue(noon.sun!!.height > 0.9f)
        assertNull(noon.moon)
        listOf("2026-12-25T23:30:00Z", "2026-12-26T03:00:00Z").forEach {
            val night = SkyClock.at(Instant.parse(it).toEpochMilli(), coruna)
            assertNull(night.sun)
            assertTrue(night.moon!!.height > 0.7f)
        }
        val arctic = Place(78.0, 15.0)
        assertNotNull(SkyClock.at(Instant.parse("2026-06-21T23:00:00Z").toEpochMilli(), arctic).sun)
        assertNull(SkyClock.at(Instant.parse("2026-12-21T11:00:00Z").toEpochMilli(), arctic).sun)
        assertNotNull(SkyClock.at(Instant.parse("2026-12-21T11:30:00Z").toEpochMilli(), arctic).moon)
    }

    @Test
    fun aPlaceFromAnotherZoneIsIgnored() {
        assertTrue(Place(43.37, -8.40).fits(3_600_000))
        assertTrue(Place(-17.7, 178.0).fits(-11 * 3_600_000))
        assertFalse(Place(37.4, -122.0).fits(3_600_000))
    }

    @Test
    fun moonPhaseMatchesTheAlmanac() {
        assertEquals(0.5f, SkyClock.moonPhase(Instant.parse("2025-01-13T22:27:00Z").toEpochMilli()), 0.03f)
        assertEquals(0.25f, SkyClock.moonPhase(Instant.parse("2024-03-17T04:11:00Z").toEpochMilli()), 0.03f)
        assertEquals(0.5f, SkyClock.moonPhase(Instant.parse("2024-04-23T23:49:00Z").toEpochMilli()), 0.03f)
    }
}
