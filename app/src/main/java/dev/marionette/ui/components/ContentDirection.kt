package dev.marionette.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection

object TextDirections {
    fun mostlyRtl(text: String): Boolean {
        var rtl = 0
        var ltr = 0
        text.forEach { c ->
            when (Character.getDirectionality(c)) {
                Character.DIRECTIONALITY_RIGHT_TO_LEFT, Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC -> rtl++
                Character.DIRECTIONALITY_LEFT_TO_RIGHT -> ltr++
            }
        }
        return rtl > ltr
    }
}

@Composable
fun ContentDirection(text: String?, content: @Composable () -> Unit) {
    val rtl = remember(text) { text != null && TextDirections.mostlyRtl(text) }
    if (rtl) CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl, content = content) else content()
}
