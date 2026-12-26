package dev.marionette.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import dev.marionette.R

private val Base = Typography()

val Geist = FontFamily(
    Font(R.font.geist, FontWeight.Normal, variationSettings = FontVariation.Settings(FontVariation.weight(400))),
    Font(R.font.geist, FontWeight.Medium, variationSettings = FontVariation.Settings(FontVariation.weight(500))),
    Font(R.font.geist, FontWeight.SemiBold, variationSettings = FontVariation.Settings(FontVariation.weight(600))),
)

val MarionetteTypography = Base.copy(
    displayLarge = Base.displayLarge.copy(fontFamily = Geist, fontWeight = FontWeight.Medium, letterSpacing = (-0.75).sp),
    displayMedium = Base.displayMedium.copy(fontFamily = Geist, fontWeight = FontWeight.Medium, letterSpacing = (-0.5).sp),
    displaySmall = Base.displaySmall.copy(fontFamily = Geist, fontWeight = FontWeight.Medium, letterSpacing = (-0.25).sp),
    headlineLarge = Base.headlineLarge.copy(fontFamily = Geist, fontWeight = FontWeight.Medium, letterSpacing = (-0.25).sp),
    headlineMedium = Base.headlineMedium.copy(fontFamily = Geist, fontWeight = FontWeight.Medium),
    headlineSmall = Base.headlineSmall.copy(fontFamily = Geist, fontWeight = FontWeight.Medium),
    titleLarge = Base.titleLarge.copy(fontFamily = Geist, fontWeight = FontWeight.Medium),
    bodyLarge = Base.bodyLarge.copy(lineHeight = 26.sp),
)

fun Typography.scaled(scale: Float): Typography {
    if (scale == 1f) return this
    fun TextStyle.scaled() = copy(fontSize = fontSize * scale, lineHeight = lineHeight * scale)
    return copy(
        bodyLarge = bodyLarge.scaled(), bodyMedium = bodyMedium.scaled(), bodySmall = bodySmall.scaled(),
        titleLarge = titleLarge.scaled(), titleMedium = titleMedium.scaled(), titleSmall = titleSmall.scaled(),
        labelLarge = labelLarge.scaled(), labelMedium = labelMedium.scaled(), labelSmall = labelSmall.scaled(),
        headlineSmall = headlineSmall.scaled(), headlineMedium = headlineMedium.scaled(), headlineLarge = headlineLarge.scaled(),
    )
}
