package dev.marionette.tools

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class RecurrenceTest {
    @Test
    fun readsRfcDurations() {
        assertEquals(3_600_000L, Recurrence.durationMillis("P3600S"))
        assertEquals(5_400_000L, Recurrence.durationMillis("PT1H30M"))
        assertEquals(86_400_000L, Recurrence.durationMillis("P1D"))
        assertEquals(0L, Recurrence.durationMillis("nonsense"))
    }

    @Test
    fun endsASeriesBeforeADate() {
        assertEquals("FREQ=WEEKLY;BYDAY=TU,TH;UNTIL=${Recurrence.untilStamp(LocalDate.of(2026, 12, 30))}", Recurrence.until("FREQ=WEEKLY;BYDAY=TU,TH;COUNT=10", LocalDate.of(2026, 12, 30)))
    }

    @Test
    fun untilEndsAtLocalMidnight() {
        assertEquals("20261213T225959Z", Recurrence.untilStamp(LocalDate.of(2026, 12, 13), java.time.ZoneId.of("Europe/Madrid")))
        assertEquals("20261213T235959Z", Recurrence.untilStamp(LocalDate.of(2026, 12, 13), java.time.ZoneOffset.UTC))
    }
}
