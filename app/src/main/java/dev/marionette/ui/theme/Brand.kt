package dev.marionette.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

object Brand {
    val Gold = Color(0xFFE2A93F)
    val Amber = Color(0xFFF0803C)
    val Rose = Color(0xFFE0567A)
    val Violet = Color(0xFF8B5CF6)

    val glowColors = listOf(Gold, Amber, Rose, Violet)

    @Composable
    @ReadOnlyComposable
    fun textBrush(): Brush = Brush.linearGradient(listOf(Gold, Amber, Rose))
}

@Immutable
class FramePalette(val colors: List<Color>, val error: Color, val gone: Color, val under: Color, val halo: Float, val shade: Float) {
    companion object {
        val Light = FramePalette(
            colors = listOf(Color(0xFFD98A00), Color(0xFFE8641B), Color(0xFFD13A66)),
            error = Color(0xFFBA1A1A),
            gone = Color(0xFF827568),
            under = Color(0xFFFFF8F4),
            halo = 0.72f,
            shade = 0.75f,
        )
        val Dark = FramePalette(
            colors = listOf(Color(0xFFFFC04D), Color(0xFFFF8A45), Color(0xFFF0608A)),
            error = Color(0xFFFF5449),
            gone = Color(0xFF9D8E81),
            under = Color(0xFF120D07),
            halo = 0.62f,
            shade = 0.6f,
        )
    }
}
