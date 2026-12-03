package dev.marionette.ui.assist

import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.marionette.ui.components.LocalMotion
import dev.marionette.ui.components.rememberMicEnergy
import dev.marionette.ui.theme.Brand
import kotlin.math.min

private const val CALM_FRAME_NANOS = 33_000_000L

private const val SHADER = """
uniform float2 origin;
uniform float2 box;
uniform float radius;
uniform float reach;
uniform float time;
uniform float level;
uniform float sweep;
uniform float alpha;
layout(color) uniform half4 c0;
layout(color) uniform half4 c1;
layout(color) uniform half4 c2;

float roundRect(float2 p, float2 b, float r) {
    float2 q = abs(p) - b + r;
    return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
}

half4 main(float2 xy) {
    float2 p = xy - origin - box * 0.5;
    float d = roundRect(p, box * 0.5, radius);
    if (d < -1.0) return half4(0.0);
    float width = reach * (0.35 + 0.65 * level);
    float glow = exp(-max(d, 0.0) / max(width, 1.0) * 2.4);
    float turn = atan(p.y, p.x) / 6.2831853 + 0.5;
    float flow = fract(turn + time * 0.07);
    half3 color = mix(mix(c0.rgb, c1.rgb, smoothstep(0.0, 0.5, flow)), c2.rgb, smoothstep(0.5, 1.0, flow));
    float head = smoothstep(0.7, 1.0, fract(turn - time * 0.45));
    float strength = mix(0.6 + 0.4 * level, 0.3 + 0.7 * head, sweep);
    float a = glow * strength * alpha;
    return half4(color * a, a);
}
"""

@Composable
fun EdgeGlow(mode: OrbMode, tint: Color?, cornerRadius: Dp, margin: Dp, modifier: Modifier = Modifier) {
    val motion = LocalMotion.current
    val transition = updateTransition(mode, label = "edge")
    val spec = spring<Float>(dampingRatio = 0.8f, stiffness = Spring.StiffnessLow)
    val sweep = transition.animateFloat({ spec }, "sweep") { if (it == OrbMode.THINKING || it == OrbMode.TRANSCRIBING) 1f else 0f }
    val presence = transition.animateFloat({ tween(450) }, "presence") { if (it == OrbMode.IDLE) 0.35f else 1f }
    val mic = rememberMicEnergy(8f, spring(0.6f, 260f), enabled = mode == OrbMode.LISTENING && !motion.reduced)
    val voice = rememberSpeechEnergy(enabled = mode == OrbMode.SPEAKING && !motion.reduced)
    val flash = remember { Animatable(0f) }
    LaunchedEffect(tint) { if (tint != null) flash.animateTo(1f, tween(300)) else flash.animateTo(0f, tween(300)) }
    val time = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(motion) {
        if (motion.reduced) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (true) {
            withFrameNanos { now ->
                val dt = now - last
                if (dt >= if (motion.calm) CALM_FRAME_NANOS else 0L) {
                    time.floatValue += min(dt, 50_000_000L) / 1e9f
                    last = now
                }
            }
        }
    }
    val shader = remember { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) GlowShader() else null }
    Canvas(modifier.clearAndSetSemantics {}) {
        val inset = margin.toPx()
        val level = if (motion.reduced) 0.5f else min(1f, mic.value + voice.value).coerceAtLeast(0.15f)
        val colors = tint?.let { listOf(it, it, it) } ?: listOf(Brand.glowColors[0], Brand.glowColors[1], Brand.glowColors[2])
        val alpha = presence.value * (if (tint != null) 0.7f + 0.3f * flash.value else 1f)
        if (shader != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            shader.draw(this, inset, cornerRadius.toPx(), time.floatValue, level, if (tint != null) 0f else sweep.value, alpha, colors)
        } else {
            fallback(inset, cornerRadius.toPx(), level, alpha, colors)
        }
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private class GlowShader {
    private val shader = RuntimeShader(SHADER)
    private val brush = ShaderBrush(shader)

    fun draw(scope: DrawScope, inset: Float, radius: Float, time: Float, level: Float, sweep: Float, alpha: Float, colors: List<Color>) = with(scope) {
        shader.setFloatUniform("origin", inset, inset)
        shader.setFloatUniform("box", size.width - 2 * inset, size.height - 2 * inset)
        shader.setFloatUniform("radius", radius)
        shader.setFloatUniform("reach", inset)
        shader.setFloatUniform("time", time)
        shader.setFloatUniform("level", level)
        shader.setFloatUniform("sweep", sweep)
        shader.setFloatUniform("alpha", alpha)
        listOf("c0", "c1", "c2").zip(colors).forEach { (name, color) -> shader.setColorUniform(name, color.toArgb()) }
        drawRect(brush)
    }
}

private fun DrawScope.fallback(inset: Float, radius: Float, level: Float, alpha: Float, colors: List<Color>) {
    val brush = Brush.sweepGradient(colors + colors.first(), center = Offset(size.width / 2, size.height / 2))
    repeat(3) { ring ->
        val grow = inset * (0.3f + 0.35f * ring) * (0.4f + 0.6f * level)
        drawRoundRect(
            brush = brush,
            topLeft = Offset(inset - grow, inset - grow),
            size = Size(size.width - 2 * (inset - grow), size.height - 2 * (inset - grow)),
            cornerRadius = CornerRadius(radius + grow),
            style = Stroke(width = 2.dp.toPx()),
            alpha = alpha * (0.6f - ring * 0.18f),
        )
    }
}
