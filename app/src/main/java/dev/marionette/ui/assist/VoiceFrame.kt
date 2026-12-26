package dev.marionette.ui.assist

import android.graphics.RuntimeShader
import android.os.Build
import android.view.RoundedCorner
import android.view.View
import androidx.annotation.RequiresApi
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.compose.material3.MaterialTheme
import dev.marionette.settings.OverlayStyle
import dev.marionette.ui.components.LocalMotion
import dev.marionette.ui.theme.FramePalette
import dev.marionette.voice.VoiceBus
import kotlin.math.min
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

private const val SHADER = """
uniform float2 size;
uniform float dp;
uniform float radius;
uniform float time;
uniform float level;
uniform float open;
uniform float ring;
uniform float comet;
uniform float speak;
uniform float ask;
uniform float error;
uniform float alpha;
uniform float fading;
uniform float gone;
uniform float mist;
uniform float still;
uniform float haloAlpha;
uniform float shadeAlpha;
layout(color) uniform half4 c0;
layout(color) uniform half4 c1;
layout(color) uniform half4 c2;
layout(color) uniform half4 cError;
layout(color) uniform half4 cGone;
layout(color) uniform half4 cShade;

const float TAU = 6.2831853;

float3 flow(float at) {
    float f = fract(at) * 3.0;
    if (f < 1.0) return mix(float3(c0.rgb), float3(c1.rgb), smoothstep(0.0, 1.0, f));
    if (f < 2.0) return mix(float3(c1.rgb), float3(c2.rgb), smoothstep(0.0, 1.0, f - 1.0));
    return mix(float3(c2.rgb), float3(c0.rgb), smoothstep(0.0, 1.0, f - 2.0));
}

half4 main(float2 xy) {
    float2 b = size * 0.5;
    float2 p = xy - b;
    float2 q = abs(p) - b + radius;
    float d = (radius - length(max(q, 0.0)) - min(max(q.x, q.y), 0.0)) / dp;
    if (d > 130.0) return half4(0.0);

    float turn = min(max(radius, 130.0 * dp), min(b.x, b.y));
    q = abs(p) - b + turn;
    float2 side = b - turn;
    float arc = 1.5707963 * turn;
    float total = 2.0 * (side.x + side.y + arc);
    float along;
    if (q.x > 0.0 && q.y > 0.0) {
        float bend = side.x + turn * atan(q.x, q.y);
        along = p.y > 0.0 ? bend : total - bend;
    } else if (q.x > q.y) {
        along = side.x + arc + side.y - p.y;
    } else {
        along = p.y > 0.0 ? abs(p.x) : total - abs(p.x);
    }
    float h = along / total;
    float s = p.x > 0.0 ? h * 0.5 : 1.0 - h * 0.5;

    float wave = (sin(TAU * s * 9.0 - time * 3.4) * 0.5 + sin(TAU * s * 16.0 + time * 4.6) * 0.3 + sin(TAU * s * 27.0 - time * 7.1) * 0.2) * (1.0 - still);
    float breath = mix(0.5 - 0.5 * cos(time * TAU / 2.4), 0.6, still) * (1.0 - level);
    float ringCore = 7.0 + 6.0 * breath + level * (20.0 + 12.0 * wave);
    float ringReach = 20.0 + 24.0 * breath + level * 50.0;

    float behind = fract(mix(fract(time * 0.42), 0.57, still) - s);
    float head = max(exp(-behind * 5.0), 1.0 - smoothstep(0.0, mix(0.02, 0.07, mist), 1.0 - behind));
    float cometCore = 1.5 + 25.0 * head;
    float cometReach = 4.0 + 56.0 * head;

    float bottom = exp(-(h / 0.15) * (h / 0.15));
    float speakCore = bottom * (24.0 + 58.0 * level * (0.85 + 0.25 * wave));
    float speakReach = 6.0 + bottom * (60.0 + 40.0 * level);

    float sides = smoothstep(0.115, 0.15, h) * smoothstep(0.10, 0.135, 1.0 - h);
    float dash = fract(h * 6.5);
    float dashes = smoothstep(0.0, 0.03, dash - 0.16) * smoothstep(0.0, 0.03, 0.84 - dash);

    float core = ringCore * ring + cometCore * comet + speakCore * speak + (ringCore + 4.0) * ask + 10.0 * error;
    float reach = ringReach * ring + cometReach * comet + speakReach * speak + ringReach * ask + 12.0 * error;
    float mask = ring + (0.3 + 0.7 * head) * comet + (1.0 - smoothstep(0.13, 0.32, h)) * speak + sides * ask + dashes * error;
    core *= (1.0 - 0.62 * fading) * (1.0 - gone);
    reach *= 1.0 - 0.5 * fading;
    mask *= smoothstep(0.0, 0.07, open * 1.08 - h);

    float solid = (1.0 - smoothstep(core - 0.7, core + 0.7, d)) * (1.0 - mist);
    float away = max(d - core * (1.0 - mist), 0.0);
    float edge = 1.0 - smoothstep(70.0, 130.0, d);
    float halo = exp(-away / (reach + core * mist) * 2.3) * edge * mix(haloAlpha, 0.94, mist);
    float shade = exp(-away / (reach * 1.7) * 2.0) * edge * shadeAlpha * mask;

    float3 color = flow(s + time * 0.05 * (1.0 - still));
    color = mix(color, p.x > 0.0 ? float3(c0.rgb) : float3(c2.rgb), ask);
    color = mix(color, float3(cError.rgb), error);
    color = mix(color, float3(cGone.rgb), gone);
    float light = max(solid, halo) * mask;
    float under = shade * (1.0 - light);
    float out_ = (light + under) * alpha;
    float noise = (fract(sin(dot(xy, float2(12.9898, 78.233))) * 43758.5453) - 0.5) / 255.0;
    float3 rgb = (color * light + float3(cShade.rgb) * under) * alpha;
    return half4(half3(clamp(rgb + noise * step(0.004, out_), 0.0, out_)), half(out_));
}
"""

private val BAND = 130.dp
private val FALLBACK_RADIUS = 28.dp
private const val LIVE_FRAME_NANOS = 14_000_000L
private const val REDUCED_LEVEL = 0.45f

@Composable
fun VoiceFrame(state: FrameState, style: OverlayStyle, modifier: Modifier = Modifier) {
    val motion = LocalMotion.current
    val view = LocalView.current
    val voice = rememberSpeechEnergy(enabled = state == FrameState.SPEAK && !motion.reduced)
    val currentState = rememberUpdatedState(state)
    val frame = remember { FrameMotion() }
    val tick = remember { mutableLongStateOf(0L) }
    val palette = if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) FramePalette.Dark else FramePalette.Light

    LaunchedEffect(state, motion) {
        if (motion.reduced) {
            VoiceBus.hearing.map { it.level > 0.2f }.distinctUntilChanged().collect { heard ->
                frame.settle(state, if (heard && (state == FrameState.LISTEN || state == FrameState.ASK)) REDUCED_LEVEL else 0f)
                tick.longValue++
            }
        }
        var last = withFrameNanos { it }
        do {
            withFrameNanos { now ->
                val calm = state == FrameState.LISTEN && frame.open >= 1f && frame.level < 0.02f && VoiceBus.hearing.value.level < 0.02f && frame.weight(FrameState.LISTEN) > 0.99f
                val gap = if (calm) maxOf(motion.minFrameNanos, CALM_GAP_NANOS) else maxOf(motion.minFrameNanos, LIVE_FRAME_NANOS)
                if (now - last >= gap) {
                    val target = when (currentState.value) {
                        FrameState.LISTEN, FrameState.ASK -> if (VoiceBus.status.value.phase.orbMode() == OrbMode.LISTENING) VoiceBus.hearing.value.level else 0f
                        FrameState.SPEAK -> voice.value
                        else -> 0f
                    }
                    frame.step(min(now - last, 50_000_000L) / 1e9f, currentState.value, target)
                    last = now
                    tick.longValue++
                }
            }
        } while (state.lit || frame.visible)
    }

    val shader = remember { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) FrameShader() else null }
    val corner = remember(view) { CornerCache(view) }
    Canvas(modifier.clearAndSetSemantics {}) {
        tick.longValue
        if (!frame.visible) return@Canvas
        val radius = corner.radius() ?: FALLBACK_RADIUS.toPx()
        val fading = if (state == FrameState.LISTEN) VoiceBus.hearing.value.fading else 0f
        if (shader != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            shader.draw(this, frame, palette, radius, fading, style, motion.reduced)
        } else {
            drawPlain(frame, state, palette, radius, style)
        }
    }
}

private const val CALM_GAP_NANOS = 30_000_000L

private class CornerCache(private val view: View) {
    private var value: Float? = null

    fun radius(): Float? {
        value?.let { return it }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        val insets = view.rootWindowInsets ?: return null
        return (insets.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)?.radius?.toFloat() ?: 0f).also { value = it }
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private class FrameShader {
    private val shader = RuntimeShader(SHADER)
    private val brush = ShaderBrush(shader)

    fun draw(scope: DrawScope, frame: FrameMotion, palette: FramePalette, radius: Float, fading: Float, style: OverlayStyle, still: Boolean) = with(scope) {
        shader.setFloatUniform("size", size.width, size.height)
        shader.setFloatUniform("dp", density)
        shader.setFloatUniform("radius", radius)
        shader.setFloatUniform("time", frame.time)
        shader.setFloatUniform("level", frame.level)
        shader.setFloatUniform("open", frame.open)
        shader.setFloatUniform("ring", frame.weight(FrameState.LISTEN))
        shader.setFloatUniform("comet", frame.weight(FrameState.THINK))
        shader.setFloatUniform("speak", frame.weight(FrameState.SPEAK))
        shader.setFloatUniform("ask", frame.weight(FrameState.ASK))
        shader.setFloatUniform("error", frame.weight(FrameState.ERROR))
        shader.setFloatUniform("alpha", frame.alpha)
        shader.setFloatUniform("fading", fading)
        shader.setFloatUniform("gone", frame.gone)
        shader.setFloatUniform("mist", if (style == OverlayStyle.MIST) 1f else 0f)
        shader.setFloatUniform("still", if (still) 1f else 0f)
        shader.setFloatUniform("haloAlpha", palette.halo)
        shader.setFloatUniform("shadeAlpha", palette.shade)
        shader.setColorUniform("c0", palette.colors[0].toArgb())
        shader.setColorUniform("c1", palette.colors[1].toArgb())
        shader.setColorUniform("c2", palette.colors[2].toArgb())
        shader.setColorUniform("cError", palette.error.toArgb())
        shader.setColorUniform("cGone", palette.gone.toArgb())
        shader.setColorUniform("cShade", palette.under.toArgb())
        val band = min(BAND.toPx(), min(size.width, size.height) / 2)
        drawRect(brush, size = Size(size.width, band))
        drawRect(brush, topLeft = Offset(0f, size.height - band), size = Size(size.width, band))
        drawRect(brush, topLeft = Offset(0f, band), size = Size(band, size.height - 2 * band))
        drawRect(brush, topLeft = Offset(size.width - band, band), size = Size(band, size.height - 2 * band))
    }
}

private fun DrawScope.drawPlain(frame: FrameMotion, state: FrameState, palette: FramePalette, radius: Float, style: OverlayStyle) {
    val outline = Path().apply { addRoundRect(RoundRect(Rect(Offset.Zero, size), CornerRadius(radius))) }
    val brush: Brush = if (state == FrameState.ERROR) Brush.linearGradient(List(2) { palette.error }) else Brush.sweepGradient(palette.colors + palette.colors.first(), Offset(size.width / 2, size.height / 2))
    val path = if (state == FrameState.THINK) {
        val measure = PathMeasure().apply { setPath(outline, true) }
        val from = (frame.time * 0.42f % 1f) * measure.length
        Path().also { part ->
            measure.getSegment(from, from + measure.length * 0.22f, part)
            if (from > measure.length * 0.78f) measure.getSegment(0f, from - measure.length * 0.78f, part)
        }
    } else {
        outline
    }
    val top = when (state) {
        FrameState.SPEAK -> size.height * 0.8f
        FrameState.ASK -> size.height * 0.12f
        else -> size.height * (1 - frame.open)
    }
    val bottom = if (state == FrameState.ASK) size.height * 0.88f else size.height
    val dashes = if (state == FrameState.ERROR) PathEffect.dashPathEffect(floatArrayOf(72.dp.toPx(), 40.dp.toPx())) else null
    val width = (12 + 40 * frame.level).dp.toPx()
    val layers = if (style == OverlayStyle.MIST) listOf(1f to 0.55f, 2f to 0.3f, 3.4f to 0.16f) else listOf(1.6f to 1f, 3f to 0.25f)
    clipRect(top = top, bottom = bottom) {
        layers.forEach { (scale, alpha) -> drawPath(path, brush, alpha = alpha * frame.alpha, style = Stroke(width * scale, pathEffect = dashes)) }
    }
}
