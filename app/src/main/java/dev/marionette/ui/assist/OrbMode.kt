package dev.marionette.ui.assist

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import dev.marionette.voice.VoiceBus
import dev.marionette.voice.VoicePhase
import kotlinx.coroutines.flow.collectLatest

enum class OrbMode { IDLE, LISTENING, TRANSCRIBING, THINKING, SPEAKING }

fun VoicePhase.orbMode(): OrbMode = when (this) {
    VoicePhase.LISTENING -> OrbMode.LISTENING
    VoicePhase.TRANSCRIBING -> OrbMode.TRANSCRIBING
    VoicePhase.THINKING -> OrbMode.THINKING
    VoicePhase.SPEAKING -> OrbMode.SPEAKING
    else -> OrbMode.IDLE
}

@Composable
internal fun rememberSpeechEnergy(enabled: Boolean): State<Float> {
    val energy = remember { Animatable(0f) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(enabled, lifecycle) {
        if (!enabled) {
            energy.animateTo(0f, tween(300))
            return@LaunchedEffect
        }
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            VoiceBus.speechLevel.collectLatest {
                energy.animateTo(it, spring(dampingRatio = 0.55f, stiffness = 500f))
                energy.animateTo(it * 0.3f, tween(260))
            }
        }
    }
    return energy.asState()
}
