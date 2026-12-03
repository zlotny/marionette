package dev.marionette.ui.theme

import androidx.compose.runtime.Composable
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
