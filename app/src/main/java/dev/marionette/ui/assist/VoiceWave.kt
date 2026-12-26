package dev.marionette.ui.assist

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.material3.MaterialTheme
import dev.marionette.ui.components.LocalMotion
import dev.marionette.ui.theme.FramePalette
import dev.marionette.voice.VoiceBus
import kotlinx.coroutines.delay

private const val BARS = 44
private const val SAMPLE_MILLIS = 60L
private const val REDUCED_MILLIS = 400L

@Composable
fun VoiceWave(modifier: Modifier = Modifier) {
    val reduced = LocalMotion.current.reduced
    val levels = remember { ArrayDeque(List(BARS) { 0f }) }
    val tick = remember { mutableLongStateOf(0L) }
    val palette = if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) FramePalette.Dark else FramePalette.Light
    LaunchedEffect(reduced) {
        while (true) {
            delay(if (reduced) REDUCED_MILLIS else SAMPLE_MILLIS)
            levels.removeFirst()
            levels.addLast(VoiceBus.hearing.value.level)
            tick.longValue++
        }
    }
    Canvas(modifier.clearAndSetSemantics {}) {
        tick.longValue
        val step = size.width / BARS
        val bar = step * 0.58f
        val brush = Brush.horizontalGradient(palette.colors.reversed(), endX = size.width)
        levels.forEachIndexed { i, level ->
            val h = maxOf(bar, level * size.height)
            drawRoundRect(brush, Offset(i * step, (size.height - h) / 2), Size(bar, h), CornerRadius(bar / 2), alpha = 0.25f + 0.75f * i / BARS)
        }
    }
}
