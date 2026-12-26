package dev.marionette.ui.assist

import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

enum class FrameState(val lit: Boolean) { LISTEN(true), THINK(true), SPEAK(true), ASK(true), ERROR(true), CANCEL(false), CLOSE(false) }

internal class FrameMotion {
    private val weights = FloatArray(FrameState.entries.size)
    var open = 0f
        private set
    var alpha = 0f
        private set
    var gone = 0f
        private set
    var level = 0f
        private set
    var time = 0f
        private set

    val visible: Boolean get() = alpha > 0f

    fun weight(state: FrameState): Float = weights[state.ordinal]

    fun step(dt: Float, state: FrameState, target: Float) {
        time += dt
        level = ease(level, target, dt, if (target > level) ATTACK else DECAY)
        if (state.lit) light(dt, state) else fade(dt, state)
    }

    fun settle(state: FrameState, target: Float) {
        level = target
        gone = 0f
        alpha = if (state.lit) 1f else 0f
        open = if (state == FrameState.SPEAK) SPEAK_OPEN else 1f
        if (state.lit) only(state)
    }

    private fun light(dt: Float, state: FrameState) {
        if (!visible) {
            only(state)
            open = 0f
        } else {
            for (i in weights.indices) weights[i] = ease(weights[i], if (i == state.ordinal) 1f else 0f, dt, BLEND)
        }
        gone = 0f
        alpha = min(1f, alpha + dt / APPEAR)
        open = if (state == FrameState.SPEAK) ease(open, SPEAK_OPEN, dt, SETTLE) else min(1f, open + dt / OPEN_SECONDS * (1.15f - 0.75f * open))
    }

    private fun fade(dt: Float, state: FrameState) {
        if (!visible) return
        if (state == FrameState.CANCEL) {
            gone = min(1f, gone + dt / GONE_SECONDS)
            if (gone >= 1f) alpha = max(0f, alpha - dt / APPEAR)
        } else {
            open = max(0f, open - dt / OPEN_SECONDS)
            if (open < 0.12f) alpha = max(0f, alpha - dt / APPEAR)
        }
    }

    private fun only(state: FrameState) = weights.indices.forEach { weights[it] = if (it == state.ordinal) 1f else 0f }

    private fun ease(from: Float, to: Float, dt: Float, tau: Float) = from + (to - from) * (1 - exp(-dt / tau))

    companion object {
        const val CANCEL_MILLIS = 380L
        const val CLOSE_MILLIS = 620L
        private const val ATTACK = 0.07f
        private const val DECAY = 0.18f
        private const val BLEND = 0.11f
        private const val SETTLE = 0.16f
        private const val APPEAR = 0.12f
        private const val OPEN_SECONDS = 0.5f
        private const val GONE_SECONDS = 0.22f
        private const val SPEAK_OPEN = 0.32f
    }
}
