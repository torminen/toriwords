package com.toriwords.designsystem

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The ToriWords mark (ui.md §7.1, iOS `LogoMark`): a "T" tree growing out of an accent "W", with a gap cut out of the W
 * around the stem. Coordinates are fractions of the square frame; the stroke is 0.12 of the side. Static: the sway and
 * launch animation come later.
 */
@Composable
fun LogoMark(size: Dp = 32.dp, modifier: Modifier = Modifier) {
    val c = LocalToriColors.current
    Canvas(modifier.size(size).graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)) {
        val side = this.size.minDimension
        fun p(x: Float, y: Float) = Offset(side * x, side * y)
        val line = side * 0.12f
        val stroke = Stroke(line, cap = StrokeCap.Round, join = StrokeJoin.Round)

        val w = Path().apply {
            moveTo(side * 0.17f, side * 0.30f)
            listOf(0.31f to 0.90f, 0.50f to 0.30f, 0.69f to 0.90f, 0.83f to 0.30f).forEach { (x, y) -> lineTo(side * x, side * y) }
        }
        drawPath(w, c.accent, style = stroke)
        // The gap: a wider stroke along the stem clears the W so the background shows through.
        drawLine(Color.Black, p(0.5f, 0.90f), p(0.5f, 0.14f), line * 1.9f, StrokeCap.Round, blendMode = BlendMode.Clear)
        drawLine(c.text, p(0.5f, 0.90f), p(0.5f, 0.14f), line, StrokeCap.Round)

        val branch = Path().apply {
            moveTo(side * 0.5f, side * 0.14f)
            cubicTo(side * 0.40f, side * 0.08f, side * 0.24f, side * 0.08f, side * 0.12f, side * 0.16f)
            moveTo(side * 0.5f, side * 0.14f)
            cubicTo(side * 0.58f, side * 0.20f, side * 0.66f, side * 0.22f, side * 0.74f, side * 0.20f)
        }
        drawPath(branch, c.text, style = stroke)

        val leaf = Path().apply {
            moveTo(side * 0.72f, side * 0.21f)
            cubicTo(side * 0.74f, side * 0.08f, side * 0.84f, side * 0.03f, side * 0.96f, side * 0.03f)
            cubicTo(side * 0.95f, side * 0.15f, side * 0.86f, side * 0.23f, side * 0.72f, side * 0.21f)
            close()
        }
        drawPath(leaf, c.accent)
    }
}
