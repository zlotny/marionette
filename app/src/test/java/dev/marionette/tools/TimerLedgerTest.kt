package dev.marionette.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneOffset

class TimerLedgerTest {
    private val zone = ZoneOffset.UTC
    private fun at(text: String) = LocalDateTime.parse(text).toInstant(zone).toEpochMilli()

    @Test
    fun readsStartFromSortKey() {
        val now = at("2026-12-10T01:40:00")
        assertEquals(at("2026-12-10T01:35:22.772"), TimerLedger.startedAt("1 1|↺23|RUNNING|▶01:35:22.772|Σ0:12:00|Δ0:03:16|⏳0:08:44", now, zone))
    }

    @Test
    fun startAfterNowIsYesterday() {
        val now = at("2026-12-10T00:10:00")
        assertEquals(at("2026-12-09T23:50:00"), TimerLedger.startedAt("|RUNNING|▶23:50:00.000|", now, zone))
    }

    @Test
    fun matchesClosestEntryWithinFiveSeconds() {
        val start = at("2026-12-10T01:35:22")
        val entries = listOf(LedgerTimer(start - 60_000, 720, "pasta"), LedgerTimer(start - 900, 720, "empanadas"))
        assertEquals("empanadas", TimerLedger.match(entries, start)?.label)
        assertNull(TimerLedger.match(entries, start + 30_000))
        assertNull(TimerLedger.match(entries, null))
    }
}
