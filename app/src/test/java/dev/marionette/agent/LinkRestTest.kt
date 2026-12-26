package dev.marionette.agent

import org.junit.Assert.assertEquals
import org.junit.Test

class LinkRestTest {
    private val now = 1_798_000_000_000L

    @Test
    fun waitsForThirtyMinutesAfterTheLastChat() {
        assertEquals(LinkRest.ACTIVE_MILLIS, LinkRest.waitMillis(now, now))
        assertEquals(60_000L, LinkRest.waitMillis(now, now - 29 * 60_000L))
        assertEquals(0L, LinkRest.waitMillis(now, now - LinkRest.ACTIVE_MILLIS))
        assertEquals(0L, LinkRest.waitMillis(now, 0L))
    }

    @Test
    fun aClockChangeNeverExtendsTheWait() {
        assertEquals(LinkRest.ACTIVE_MILLIS, LinkRest.waitMillis(now, now + 5 * 60 * 60_000L))
    }
}
