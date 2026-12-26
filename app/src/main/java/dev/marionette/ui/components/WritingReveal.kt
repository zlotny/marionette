package dev.marionette.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.first

@Composable
fun WritingReveal(animate: Boolean, onCaughtUp: (Boolean) -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val caughtUp by rememberUpdatedState(onCaughtUp)
    val moving = remember { animate }
    if (!moving || LocalMotion.current.reduced) {
        LaunchedEffect(Unit) { caughtUp(true) }
        Box(modifier) { content() }
        return
    }
    val density = LocalDensity.current
    val line = with(density) { LINE.toPx() }
    val edge = with(density) { EDGE.toPx() }
    val pace = with(density) { PACE.toPx() }
    val height = remember { mutableIntStateOf(0) }
    val front = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(line, edge, pace) {
        fun goal() = if (height.intValue == 0) 0f else height.intValue + line + edge
        while (true) {
            snapshotFlow { goal() }.first { it != front.floatValue }
            if (goal() < front.floatValue) {
                front.floatValue = goal()
                continue
            }
            caughtUp(false)
            var target = 0f
            var speed = 0f
            var last = withFrameNanos { it }
            while (front.floatValue < goal()) {
                val now = withFrameNanos { it }
                if (goal() != target) {
                    target = goal()
                    val left = target - front.floatValue
                    speed = left / (left / pace).coerceIn(MIN_SECONDS, MAX_SECONDS)
                }
                front.floatValue = (front.floatValue + speed * (now - last) / 1e9f).coerceAtMost(target)
                last = now
            }
            caughtUp(true)
        }
    }
    Box(
        modifier
            .clipToBounds()
            .layout { measurable, constraints ->
                val placeable = measurable.measure(constraints)
                if (placeable.height > 0) height.intValue = placeable.height
                layout(placeable.width, front.floatValue.roundToInt().coerceIn(0, placeable.height)) { placeable.place(0, 0) }
            }
            .drawWithContent {
                val at = front.floatValue
                if (at >= height.intValue + line + edge || size.width <= 0f) return@drawWithContent drawContent()
                val top = (at - line - edge).coerceIn(0f, size.height)
                val bottom = at.coerceIn(top, size.height)
                clipRect(bottom = top) { this@drawWithContent.drawContent() }
                val slope = line / size.width
                val norm = 1f + slope * slope
                fun along(position: Float): Offset {
                    val x = position * slope / norm
                    return Offset(if (layoutDirection == LayoutDirection.Rtl) size.width - x else x, position / norm)
                }
                val fade = Brush.linearGradient(listOf(Color.Black, Color.Transparent), start = along(at - edge), end = along(at))
                drawIntoCanvas { canvas ->
                    canvas.saveLayer(Rect(0f, top, size.width, bottom), Paint())
                    clipRect(top = top, bottom = bottom) {
                        this@drawWithContent.drawContent()
                        drawRect(fade, blendMode = BlendMode.DstIn)
                    }
                    canvas.restore()
                }
            },
    ) { content() }
}

private val LINE = 26.dp
private val EDGE = 28.dp
private val PACE = 650.dp
private const val MIN_SECONDS = 0.35f
private const val MAX_SECONDS = 1.8f
