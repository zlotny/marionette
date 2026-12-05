package dev.marionette.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import kotlinx.coroutines.delay
import kotlin.reflect.KClass

object SearchHighlight {
    data class Target(val screen: KClass<*>, val headline: String)

    var target by mutableStateOf<Target?>(null)
        private set

    fun show(screen: KClass<*>, headline: String) {
        target = Target(screen, headline)
    }

    fun clear() {
        target = null
    }
}

val LocalSettingsScreen = compositionLocalOf<KClass<*>?> { null }

class Flash(val modifier: Modifier, private val amount: () -> Float) {
    fun tint(base: Color, accent: Color): Color = amount().let { if (it == 0f) base else lerp(base, accent, it * 0.35f) }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun rememberFlash(headline: String): Flash {
    val screen = LocalSettingsScreen.current
    val target = SearchHighlight.target
    val requester = remember { BringIntoViewRequester() }
    val amount = remember { Animatable(0f) }
    var flashes by remember { mutableIntStateOf(0) }
    if (target != null && screen != null && target.screen == screen && target.headline == headline) {
        SideEffect {
            SearchHighlight.clear()
            flashes++
        }
    }
    LaunchedEffect(flashes) {
        if (flashes == 0) return@LaunchedEffect
        delay(FLASH_DELAY_MILLIS)
        requester.bringIntoView()
        repeat(2) {
            amount.animateTo(1f, tween(FLASH_MILLIS))
            amount.animateTo(0f, tween(FLASH_MILLIS))
        }
    }
    return remember(requester) { Flash(Modifier.bringIntoViewRequester(requester)) { amount.value } }
}

private const val FLASH_DELAY_MILLIS = 150L
private const val FLASH_MILLIS = 450
