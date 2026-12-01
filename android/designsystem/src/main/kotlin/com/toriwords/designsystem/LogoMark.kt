package com.toriwords.designsystem

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.tan

/** How far each part is drawn, 0..1 (the launch grows the mark in). `leaf` unfolds the leaf from its base. */
@Immutable
data class LogoDrawing(val w: Float, val stem: Float, val bar: Float, val leaf: Float) {
    companion object {
        val Finished = LogoDrawing(1f, 1f, 1f, 1f)
    }
}

/**
 * The header's sway in degrees, positive clockwise: the crown (branch and leaf) turns about the stem top, the leaf about
 * its base on top of that, the W skews from its baseline. The stem and the gap stay put.
 */
@Immutable
data class LogoPose(val crown: Float = 0f, val leaf: Float = 0f, val grass: Float = 0f) {
    companion object {
        val Still = LogoPose()
    }
}

/** A leaf falling from the pose it had when it came off; [progress] runs 0..1 over the fall. */
@Immutable
data class LogoFall(val progress: Float, val from: LogoPose)

/**
 * The ToriWords mark (ui.md §7.1, iOS `LogoMark`): a "T" tree growing out of an accent "W", with a gap cut out of the W
 * around the stem. Coordinates are fractions of the square frame; the stroke is 0.12 of the side. The falling leaf is
 * drawn outside the frame, over whatever lies below.
 */
@Composable
fun LogoMark(
    size: Dp = 32.dp,
    modifier: Modifier = Modifier,
    drawing: LogoDrawing = LogoDrawing.Finished,
    pose: LogoPose = LogoPose.Still,
    fall: LogoFall? = null,
) {
    val c = LocalToriColors.current
    Box(
        modifier.size(size)
            .drawWithContent {
                drawContent()
                if (fall != null) drawFall(fall, c.accent)
            }
            .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
            .drawBehind { drawMark(drawing, pose, c.accent, c.text) },
    )
}

private const val TOP = 0.14f
private val leafBase = 0.72f to 0.21f

private fun DrawScope.p(x: Float, y: Float) = Offset(size.minDimension * x, size.minDimension * y)

private fun DrawScope.drawMark(d: LogoDrawing, pose: LogoPose, accent: Color, text: Color) {
    val side = size.minDimension
    val line = side * 0.12f
    val stroke = Stroke(line, cap = StrokeCap.Round, join = StrokeJoin.Round)

    if (d.w > 0f) {
        val w = Path().apply {
            moveTo(side * 0.17f, side * 0.30f)
            listOf(0.31f to 0.90f, 0.50f to 0.30f, 0.69f to 0.90f, 0.83f to 0.30f).forEach { (x, y) -> lineTo(side * x, side * y) }
        }
        val t = tan(-pose.grass * PI / 180).toFloat()
        withTransform({
            if (t != 0f) {
                transform(
                    Matrix().apply {
                        values[Matrix.SkewX] = t
                        values[Matrix.TranslateX] = -t * side * 0.90f
                    },
                )
            }
        }) {
            drawPath(w.trimmed(d.w), accent, style = stroke)
        }
    }
    if (d.stem > 0f) {
        // The gap shares the stem's path and trim, so while the stem grows it cuts the W just ahead of its tip.
        val stem = Path().apply {
            moveTo(side * 0.5f, side * 0.90f)
            lineTo(side * 0.5f, side * TOP)
        }.trimmed(d.stem)
        drawPath(stem, Color.Black, style = Stroke(line * 1.9f, cap = StrokeCap.Round), blendMode = BlendMode.Clear)
        drawPath(stem, text, style = Stroke(line, cap = StrokeCap.Round))
    }
    rotate(pose.crown, p(0.5f, TOP)) {
        if (d.bar > 0f) {
            // Both halves start at the stem top, so the branch grows out both ways at once.
            val left = Path().apply {
                moveTo(side * 0.5f, side * TOP)
                cubicTo(side * 0.40f, side * 0.08f, side * 0.24f, side * 0.08f, side * 0.12f, side * 0.16f)
            }
            val right = Path().apply {
                moveTo(side * 0.5f, side * TOP)
                cubicTo(side * 0.58f, side * 0.20f, side * 0.66f, side * 0.22f, side * 0.74f, side * 0.20f)
            }
            drawPath(left.trimmed(d.bar), text, style = Stroke(line, cap = StrokeCap.Round))
            drawPath(right.trimmed(d.bar), text, style = Stroke(line, cap = StrokeCap.Round))
        }
        if (d.leaf > 0f) {
            val base = p(leafBase.first, leafBase.second)
            // Unfolds from its base on the branch end: grows from a tenth of its size, turning down from 45°.
            rotate(pose.leaf, base) {
                rotate(45f * (1 - d.leaf), base) {
                    scale(0.1f + 0.9f * d.leaf, base) { drawPath(leafPath(side), accent) }
                }
            }
        }
    }
}

/** Drops about 1.5 mark sizes, drifting side to side and spinning about the leaf's centre; fades over the last 40 %. */
private fun DrawScope.drawFall(fall: LogoFall, accent: Color) {
    val t = fall.progress.coerceIn(0f, 1f)
    if (t >= 1f) return
    val side = size.minDimension
    val sway = sin(t * PI * 2.4).toFloat()
    val alpha = if (t < 0.6f) 1f else 1 - (t - 0.6f) / 0.4f
    translate(side * (0.10f * t + 0.14f * sway), side * 1.5f * (0.35f * t * t + 0.65f * t)) {
        rotate(fall.from.crown, p(0.5f, TOP)) {
            rotate(fall.from.leaf, p(leafBase.first, leafBase.second)) {
                rotate(160 * t + 25 * sway, p(0.84f, 0.12f)) { drawPath(leafPath(side), accent, alpha = alpha) }
            }
        }
    }
}

/** A filled leaf from its base on the branch end (0.72, 0.21) up to its tip (0.96, 0.03). */
private fun leafPath(side: Float) = Path().apply {
    moveTo(side * 0.72f, side * 0.21f)
    cubicTo(side * 0.74f, side * 0.08f, side * 0.84f, side * 0.03f, side * 0.96f, side * 0.03f)
    cubicTo(side * 0.95f, side * 0.15f, side * 0.86f, side * 0.23f, side * 0.72f, side * 0.21f)
    close()
}

/** The first [fraction] of a single-contour path, by length. */
private fun Path.trimmed(fraction: Float): Path {
    if (fraction >= 1f) return this
    val measure = PathMeasure().apply { setPath(this@trimmed, false) }
    return Path().also { measure.getSegment(0f, measure.length * fraction, it, true) }
}
