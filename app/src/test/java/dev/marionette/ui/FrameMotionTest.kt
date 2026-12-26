package dev.marionette.ui

import dev.marionette.ui.assist.FrameMotion
import dev.marionette.ui.assist.FrameState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameMotionTest {
    private val frame = FrameMotion()

    private fun run(state: FrameState, millis: Long, level: Float = 0f) = repeat((millis / 16).toInt()) { frame.step(0.016f, state, level) }

    @Test
    fun secondListenOpensLikeTheFirst() {
        run(FrameState.LISTEN, 800)
        assertEquals(1f, frame.open, 0f)
        run(FrameState.SPEAK, 2_000)
        assertTrue(frame.open < 0.4f)
        run(FrameState.LISTEN, 800, level = 0.5f)
        assertEquals(1f, frame.open, 0f)
        assertEquals(1f, frame.weight(FrameState.LISTEN), 0.01f)
        assertEquals(0.5f, frame.level, 0.01f)
    }

    @Test
    fun endsWithinTheExitTimes() {
        run(FrameState.LISTEN, 800)
        run(FrameState.CLOSE, FrameMotion.CLOSE_MILLIS)
        assertFalse(frame.visible)
        run(FrameState.LISTEN, 800)
        assertTrue(frame.visible)
        run(FrameState.CANCEL, FrameMotion.CANCEL_MILLIS)
        assertFalse(frame.visible)
    }

    @Test
    fun idleShowsNothing() {
        run(FrameState.CLOSE, 500)
        assertFalse(frame.visible)
    }
}
