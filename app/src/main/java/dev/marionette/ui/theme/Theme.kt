package dev.marionette.ui.theme

import dev.marionette.ui.ProvideAppHaptics

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import dev.marionette.ui.components.LocalMotion
import dev.marionette.ui.components.rememberMotion

private val LightBrand = lightColorScheme(
    primary = Color(0xFF855400),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFFDDB3),
    onPrimaryContainer = Color(0xFF2A1800),
    secondary = Color(0xFF6F5B40),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFFBDEBC),
    onSecondaryContainer = Color(0xFF271904),
    tertiary = Color(0xFF9C4058),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFD9DF),
    onTertiaryContainer = Color(0xFF400016),
    background = Color(0xFFFFF8F4),
    onBackground = Color(0xFF211A14),
    surface = Color(0xFFFFF8F4),
    onSurface = Color(0xFF211A14),
    surfaceVariant = Color(0xFFF0E0D0),
    onSurfaceVariant = Color(0xFF50453A),
    outline = Color(0xFF827568),
    outlineVariant = Color(0xFFD4C4B5),
    inversePrimary = Color(0xFFFFB951),
    inverseSurface = Color(0xFF372F28),
    inverseOnSurface = Color(0xFFFCEEE4),
    surfaceTint = Color(0xFF855400),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFFCF2EA),
    surfaceContainer = Color(0xFFF6ECE4),
    surfaceContainerHigh = Color(0xFFF0E6DE),
    surfaceContainerHighest = Color(0xFFEBE0D9),
)

private val DarkBrand = darkColorScheme(
    primary = Color(0xFFFFB951),
    onPrimary = Color(0xFF462A00),
    primaryContainer = Color(0xFF643F00),
    onPrimaryContainer = Color(0xFFFFDDB3),
    secondary = Color(0xFFDEC2A2),
    onSecondary = Color(0xFF3E2D16),
    secondaryContainer = Color(0xFF56432A),
    onSecondaryContainer = Color(0xFFFBDEBC),
    tertiary = Color(0xFFFFB1C1),
    onTertiary = Color(0xFF5F112A),
    tertiaryContainer = Color(0xFF7D2940),
    onTertiaryContainer = Color(0xFFFFD9DF),
    background = Color(0xFF18120C),
    onBackground = Color(0xFFEDE0D5),
    surface = Color(0xFF18120C),
    onSurface = Color(0xFFEDE0D5),
    surfaceVariant = Color(0xFF50453A),
    onSurfaceVariant = Color(0xFFD4C4B5),
    outline = Color(0xFF9D8E81),
    outlineVariant = Color(0xFF50453A),
    inversePrimary = Color(0xFF855400),
    inverseSurface = Color(0xFFEDE0D5),
    inverseOnSurface = Color(0xFF372F28),
    surfaceTint = Color(0xFFFFB951),
    surfaceContainerLowest = Color(0xFF120D07),
    surfaceContainerLow = Color(0xFF211A13),
    surfaceContainer = Color(0xFF251E17),
    surfaceContainerHigh = Color(0xFF302821),
    surfaceContainerHighest = Color(0xFF3B332B),
)

@Composable
fun colorScheme(dark: Boolean = isSystemInDarkTheme()): ColorScheme = if (dark) DarkBrand else LightBrand

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun MarionetteTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalMotion provides rememberMotion(), LocalExtendedColors provides extendedColors(dark)) {
        MaterialExpressiveTheme(
            colorScheme = colorScheme(dark),
            motionScheme = MotionScheme.expressive(),
            typography = MarionetteTypography,
            shapes = MarionetteShapes,
        ) { ProvideAppHaptics(content) }
    }
}
