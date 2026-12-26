package dev.marionette.ui.components

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.marionette.ui.theme.Brand

private const val VIEW_LEFT = 190f
private const val VIEW_TOP = 180f
private const val VIEW_SIZE = 644f
private const val STROKE = 42f
private const val MARK =
    "M210,220Q512,380 814,220M338,273L228,649.5A40.5,40.5 0 0,0 309,649.5L309,615.5A40.5,40.5 0 0,1 390,615.5" +
        "L390,729.5A40.5,40.5 0 0,0 471,729.5L471,555.5A40.5,40.5 0 0,1 553,555.5L553,729.5A40.5,40.5 0 0,0 634,729.5" +
        "L634,615.5A40.5,40.5 0 0,1 715,615.5L715,649.5A40.5,40.5 0 0,0 796,649.5L686,273"
private val markPath = PathParser().parsePathString(MARK).toPath()

@Composable
fun PuppetMark(modifier: Modifier = Modifier, size: Dp = 24.dp) {
    Spacer(
        modifier.size(size).drawWithCache {
            val scale = this.size.minDimension / VIEW_SIZE
            val path = Path().apply {
                addPath(markPath)
                transform(Matrix().apply { scale(scale, scale); translate(-VIEW_LEFT, -VIEW_TOP) })
            }
            val fill = Brush.linearGradient(
                listOf(Brand.Gold, Brand.Amber, Brand.Rose),
                start = Offset(0f, this.size.height),
                end = Offset(this.size.width, 0f),
            )
            val stroke = Stroke(width = STROKE * scale, cap = StrokeCap.Round, join = StrokeJoin.Round)
            onDrawBehind { drawPath(path, fill, style = stroke) }
        },
    )
}
