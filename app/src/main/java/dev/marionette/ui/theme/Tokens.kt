package dev.marionette.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

object Space {
    val xs = 4.dp
    val s = 8.dp
    val m = 12.dp
    val l = 16.dp
    val xl = 24.dp
    val xxl = 32.dp
    val readable = 720.dp
}

val MarionetteShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Immutable
data class ExtendedColors(
    val success: Color,
    val onSuccess: Color,
    val successContainer: Color,
    val warning: Color,
    val warningContainer: Color,
    val onWarningContainer: Color,
)

private val LightExtended = ExtendedColors(
    success = Color(0xFF1E7A3C),
    onSuccess = Color.White,
    successContainer = Color(0xFFB7F1C4),
    warning = Color(0xFFB45309),
    warningContainer = Color(0xFFFFE7C2),
    onWarningContainer = Color(0xFF5C2800),
)
private val DarkExtended = ExtendedColors(
    success = Color(0xFF7FDB98),
    onSuccess = Color(0xFF00391A),
    successContainer = Color(0xFF005228),
    warning = Color(0xFFFFB74D),
    warningContainer = Color(0xFF4A2800),
    onWarningContainer = Color(0xFFFFDDB3),
)

val LocalExtendedColors = staticCompositionLocalOf { LightExtended }

fun extendedColors(dark: Boolean) = if (dark) DarkExtended else LightExtended

object Extended {
    val colors: ExtendedColors
        @Composable
        @ReadOnlyComposable
        get() = LocalExtendedColors.current
}
