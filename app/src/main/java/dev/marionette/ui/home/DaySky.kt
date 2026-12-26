package dev.marionette.ui.home

import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import dev.marionette.ui.components.LocalMotion
import dev.marionette.ui.components.Motion
import dev.marionette.ui.components.rememberMicEnergy
import dev.marionette.ui.home.SkyClock.smooth
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

private class SkyPalette(val dawn: Pair<Color, Color>, val noon: Pair<Color, Color>, val dusk: Pair<Color, Color>, val moon: Pair<Color, Color>, val star: Color, val glow: Float) {
    fun sun(progress: Float): Pair<Color, Color> {
        val (from, to, t) = if (progress < 0.5f) Triple(dawn, noon, smooth(progress, 0.07f, 0.34f)) else Triple(noon, dusk, smooth(progress, 0.63f, 0.9f))
        return lerp(from.first, to.first, t) to lerp(from.second, to.second, t)
    }
}

private val LightSky = SkyPalette(
    dawn = Color(0xFFFF9E80) to Color(0xFFF9B6C8),
    noon = Color(0xFFFFC23D) to Color(0xFFFFDD8A),
    dusk = Color(0xFFFF7E4D) to Color(0xFFEE8FB4),
    moon = Color(0xFFA9A0EE) to Color(0xFFC9C4F7),
    star = Color(0xFF6258AA),
    glow = 0.5f,
)
private val DarkSky = SkyPalette(
    dawn = Color(0xFFE8764A) to Color(0xFF8C3B58),
    noon = Color(0xFFEBA52E) to Color(0xFF8A5A16),
    dusk = Color(0xFFF0653A) to Color(0xFF8A2F5C),
    moon = Color(0xFFA79FF0) to Color(0xFF4A4497),
    star = Color(0xFFEDE0D5),
    glow = 0.36f,
)

@Composable
fun DaySky(sky: Sky, active: Boolean, modifier: Modifier = Modifier) {
    val palette = if (isSystemInDarkTheme()) DarkSky else LightSky
    val motion = LocalMotion.current
    val seconds = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(motion.reduced) {
        if (motion.reduced) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (true) {
            withFrameNanos { now ->
                if (now - last >= Motion.CALM_FRAME_NANOS) {
                    seconds.floatValue += min(now - last, 50_000_000L) / 1e9f
                    last = now
                }
            }
        }
    }
    val energy by rememberMicEnergy(9f, spring(dampingRatio = 0.5f, stiffness = 300f), enabled = active && !motion.reduced)
    val ime = WindowInsets.ime
    val density = LocalDensity.current
    val moon = remember(sky.moonPhase) { moonPaths(sky.moonPhase) }
    Canvas(modifier) {
        val height = size.height - ime.getBottom(density)
        val unit = min(size.width, height * 0.6f)
        val t = seconds.floatValue
        sky.moon?.let { body ->
            stars(body.presence, t, palette.star, height)
            val center = place(body, height, unit)
            val radius = unit * 0.195f * (1f + energy * 0.07f)
            glow(center, radius * (2.7f + energy * 0.8f), palette.moon.second, palette.glow * body.presence)
            translate(center.x, center.y) {
                scale(radius, radius, Offset.Zero) {
                    drawCircle(palette.moon.first.copy(alpha = 0.14f * body.presence), 1f, Offset.Zero)
                    val mirrored = sky.moonPhase > 0.5f != sky.southern
                    rotate(if (mirrored) MOON_TILT else -MOON_TILT, Offset.Zero) {
                        scale(if (mirrored) -1f else 1f, 1f, Offset.Zero) {
                            drawContext.canvas.saveLayer(Rect(-1f, -1f, 1f, 1f), Paint())
                            moon.forEach { drawPath(it, palette.moon.first.copy(alpha = MOON_LAYER)) }
                            val shade = Brush.linearGradient(
                                listOf(Color.Black.copy(alpha = MOON_SHADE * body.presence), Color.Black.copy(alpha = body.presence)),
                                start = Offset(-1f, 0f),
                                end = Offset(1f, 0f),
                            )
                            drawRect(shade, Offset(-1f, -1f), Size(2f, 2f), blendMode = BlendMode.DstIn)
                            drawContext.canvas.restore()
                        }
                    }
                }
            }
        }
        sky.sun?.let { body ->
            val (core, halo) = palette.sun(body.progress)
            val center = place(body, height, unit)
            val radius = unit * 0.27f * (1f + energy * 0.07f)
            glow(center, radius * (2.7f + energy * 0.8f), halo, palette.glow * body.presence)
            val angle = -1.15f + sin(t * 0.16f) * 0.22f + (body.progress - 0.5f) * 0.9f
            val reach = Offset(cos(angle) * radius, sin(angle) * radius)
            drawCircle(
                Brush.linearGradient(
                    0f to core.copy(alpha = 0.95f * body.presence),
                    0.35f to core.copy(alpha = 0.62f * body.presence),
                    0.75f to core.copy(alpha = 0.14f * body.presence),
                    1f to core.copy(alpha = 0f),
                    start = center + reach,
                    end = center - reach,
                ),
                radius,
                center,
            )
        }
    }
}

private fun DrawScope.place(body: SkyBody, height: Float, unit: Float): Offset {
    val top = maxOf(118.dp.toPx(), height * 0.21f)
    return Offset(size.width - unit * (0.08f + 0.17f * body.height.pow(0.8f)), height * 0.55f + (top - height * 0.55f) * body.height.pow(0.7f))
}

private fun DrawScope.glow(center: Offset, radius: Float, color: Color, alpha: Float) {
    val end = exp(-GLOW_FALLOFF)
    val stops = Array(GLOW_STEPS + 1) { i ->
        val at = i / GLOW_STEPS.toFloat()
        at to color.copy(alpha = (alpha * (exp(-GLOW_FALLOFF * at * at) - end) / (1 - end)).coerceIn(0f, 1f))
    }
    drawCircle(Brush.radialGradient(*stops, center = center, radius = radius), radius, center)
}

private fun DrawScope.stars(presence: Float, seconds: Float, color: Color, height: Float) = STARS.forEachIndexed { i, (x, y) ->
    val twinkle = 0.55f + 0.45f * sin(seconds * 0.6f + i * 2.4f)
    drawCircle(color.copy(alpha = 0.5f * presence * twinkle), (0.8f + i % 3 * 0.35f).dp.toPx(), Offset(size.width * x, height * y))
}

private fun moonPaths(phase: Float): List<Path> {
    val lit = cos(2 * PI * if (phase > 0.5f) 1 - phase else phase).toFloat()
    return List(MOON_LAYERS) { i ->
        val edge = (lit + (i / (MOON_LAYERS - 1f) - 0.5f) * MOON_SOFTNESS * (1 - lit * lit)).coerceIn(-1f, 1f)
        Path().apply {
            arcTo(Rect(-1f, -1f, 1f, 1f), -90f, 180f, true)
            arcTo(Rect(-abs(edge), -1f, abs(edge), 1f), 90f, if (edge > 0) -180f else 180f, false)
            close()
        }
    }
}

private const val MOON_TILT = 28f
private const val MOON_LAYERS = 17
private const val MOON_LAYER = 0.13f
private const val MOON_SHADE = 0.45f
private const val MOON_SOFTNESS = 0.5f
private const val GLOW_STEPS = 10
private const val GLOW_FALLOFF = 4.2f
private val STARS = listOf(
    0.13f to 0.17f, 0.27f to 0.11f, 0.38f to 0.24f, 0.52f to 0.09f, 0.18f to 0.33f, 0.61f to 0.31f, 0.46f to 0.39f,
    0.08f to 0.45f, 0.93f to 0.36f, 0.33f to 0.47f, 0.72f to 0.44f, 0.56f to 0.19f, 0.88f to 0.06f, 0.24f to 0.24f,
)
