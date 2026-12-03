package dev.marionette.ui.assist

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.marionette.ui.components.LocalMotion
import dev.marionette.ui.components.rememberMicEnergy
import dev.marionette.ui.theme.Brand
import kotlin.math.min
import kotlin.math.sin

private val SHAPE = floatArrayOf(0.4f, 0.73f, 1f, 0.73f, 0.4f)
private const val CALM_FRAME_NANOS = 33_000_000L

@Composable
fun VoiceBars(mode: OrbMode, modifier: Modifier = Modifier, size: Dp = 56.dp) {
    val motion = LocalMotion.current
    val transition = updateTransition(mode, label = "bars")
    val spec = spring<Float>(dampingRatio = 0.7f, stiffness = Spring.StiffnessMediumLow)
    val listen = transition.animateFloat({ spec }, "listen") { if (it == OrbMode.LISTENING) 1f else 0f }
    val speak = transition.animateFloat({ spec }, "speak") { if (it == OrbMode.SPEAKING) 1f else 0f }
    val think = transition.animateFloat({ spec }, "think") { if (it == OrbMode.THINKING || it == OrbMode.TRANSCRIBING) 1f else 0f }
    val mic = rememberMicEnergy(9f, spring(0.55f, 420f), enabled = mode == OrbMode.LISTENING && !motion.reduced)
    val voice = rememberSpeechEnergy(enabled = mode == OrbMode.SPEAKING && !motion.reduced)
    val seconds = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(mode, motion) {
        if (motion.reduced || mode == OrbMode.IDLE) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (true) {
            withFrameNanos { now ->
                val dt = now - last
                if (dt >= if (motion.calm) CALM_FRAME_NANOS else 0L) {
                    seconds.floatValue += min(dt, 50_000_000L) / 1e9f
                    last = now
                }
            }
        }
    }
    Canvas(modifier.size(size).clearAndSetSemantics {}) {
        val t = seconds.floatValue
        val bar = this.size.width * 0.11f
        val gap = (this.size.width * 0.8f - bar * SHAPE.size) / (SHAPE.size - 1)
        val left = this.size.width * 0.1f
        val brush = Brush.verticalGradient(Brand.glowColors, startY = 0f, endY = this.size.height)
        val idle = (1f - listen.value - speak.value - think.value).coerceIn(0f, 1f)
        SHAPE.forEachIndexed { i, shape ->
            val wobble = 0.75f + 0.25f * sin(t * 7f + i * 1.3f)
            val heard = shape * (0.22f + 0.78f * mic.value * wobble)
            val spoken = shape * (0.22f + 0.78f * voice.value * wobble)
            val wave = 0.2f + 0.3f * (0.5f + 0.5f * sin(t * 5.5f - i * 0.95f))
            val rest = shape * 0.55f
            val h = (heard * listen.value + spoken * speak.value + wave * think.value + rest * idle).coerceIn(0.12f, 1f) * this.size.height * 0.86f
            drawRoundRect(
                brush = brush,
                topLeft = Offset(left + i * (bar + gap), (this.size.height - h) / 2),
                size = Size(bar, maxOf(h, bar)),
                cornerRadius = CornerRadius(bar / 2),
            )
        }
    }
}
