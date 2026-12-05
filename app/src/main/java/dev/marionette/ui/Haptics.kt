package dev.marionette.ui

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import dev.marionette.MarionetteApp
import dev.marionette.settings.AppSettings

enum class Haptic(val type: HapticFeedbackType) {
    TAP(HapticFeedbackType.VirtualKey),
    TICK(HapticFeedbackType.SegmentTick),
    SEND(HapticFeedbackType.Confirm),
    RECEIVE(HapticFeedbackType.SegmentFrequentTick),
    ERROR(HapticFeedbackType.Reject),
}

class AppHaptics internal constructor(private val raw: HapticFeedback, private val settings: () -> AppSettings) {
    fun tap(kind: Haptic = Haptic.TAP) {
        if (settings().hapticTouch) raw.performHapticFeedback(kind.type)
    }

    fun message(kind: Haptic) {
        if (settings().hapticMessages) raw.performHapticFeedback(kind.type)
    }
}

private class TouchHaptics(private val raw: HapticFeedback, private val settings: () -> AppSettings) : HapticFeedback {
    override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
        if (settings().hapticTouch) raw.performHapticFeedback(hapticFeedbackType)
    }
}

val LocalAppHaptics = staticCompositionLocalOf<AppHaptics?> { null }

@Composable
fun rememberAppHaptics(): AppHaptics {
    LocalAppHaptics.current?.let { return it }
    val raw = LocalHapticFeedback.current
    return remember(raw) { AppHaptics(raw) { AppSettings() } }
}

@Composable
fun ProvideAppHaptics(content: @Composable () -> Unit) {
    val raw = LocalHapticFeedback.current
    val settings = { MarionetteApp.graph.settings.current }
    val app = remember(raw) { AppHaptics(raw, settings) }
    val touch = remember(raw) { TouchHaptics(raw, settings) }
    CompositionLocalProvider(LocalHapticFeedback provides touch, LocalAppHaptics provides app, content = content)
}

object DeviceHaptics {
    fun wake(context: Context) = play(context, VibrationEffect.Composition.PRIMITIVE_CLICK, VibrationEffect.EFFECT_CLICK, 0.7f)

    fun stop(context: Context) = play(context, VibrationEffect.Composition.PRIMITIVE_TICK, VibrationEffect.EFFECT_TICK, 1f, twice = true)

    fun sent(context: Context) = play(context, VibrationEffect.Composition.PRIMITIVE_TICK, VibrationEffect.EFFECT_TICK, 0.6f)

    private fun play(context: Context, primitive: Int, fallback: Int, scale: Float, twice: Boolean = false) {
        if (!MarionetteApp.graph.settings.current.hapticVoice) return
        val vibrator = context.getSystemService(Vibrator::class.java)?.takeIf { it.hasVibrator() } ?: return
        val effect = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && vibrator.areAllPrimitivesSupported(primitive)) {
            VibrationEffect.startComposition().addPrimitive(primitive, scale).apply { if (twice) addPrimitive(primitive, scale, TWICE_GAP_MILLIS) }.compose()
        } else {
            VibrationEffect.createPredefined(fallback)
        }
        runCatching { vibrator.vibrate(effect) }
    }

    private const val TWICE_GAP_MILLIS = 70
}

@Composable
fun withTap(kind: Haptic = Haptic.TAP, action: () -> Unit): () -> Unit {
    val feedback = LocalHapticFeedback.current
    return { feedback.performHapticFeedback(kind.type); action() }
}
