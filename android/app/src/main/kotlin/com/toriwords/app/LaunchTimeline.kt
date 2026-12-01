package com.toriwords.app

import androidx.compose.animation.core.CubicBezierEasing
import com.toriwords.designsystem.GrowthEasing
import com.toriwords.designsystem.Haptics
import com.toriwords.designsystem.LogoDrawing

/**
 * Launch animation timings (ui.md §5.1, architecture.md §8) as pure functions of the elapsed time in ms since the
 * overlay started. [reduced] is "Remove animations": the finished mark fades in instead of growing.
 */
class LaunchTimeline(val reduced: Boolean) {
    /** The finished mark may leave from here on (drawing or fade-in, then the 400 ms hold). */
    val drawnAt: Long = (if (reduced) FADE_IN else LEAF_START + LEAF_LENGTH) + HOLD

    /** The roll's last tap lands at about 70 % of the leaf unfold, or as the fade-in ends; it can't start before 0. */
    val rollStart: Long = maxOf(0L, (if (reduced) FADE_IN else LEAF_START + LEAF_LENGTH * 7 / 10) - Haptics.ROLL_LENGTH_MS)

    val leaveLength: Long = if (reduced) 200 else 300

    fun drawing(t: Long): LogoDrawing = if (reduced) {
        LogoDrawing.Finished
    } else {
        LogoDrawing(
            w = EaseOut.transform(progress(t, 0, 500)),
            stem = GrowthEasing.transform(progress(t, 300, 700)),
            bar = GrowthEasing.transform(progress(t, 850, 550)),
            leaf = GrowthEasing.transform(progress(t, LEAF_START, LEAF_LENGTH)),
        )
    }

    fun markAlpha(t: Long): Float = if (reduced) EaseOut.transform(progress(t, 0, FADE_IN)) else 1f

    /**
     * Position of the dim band's centre across the mark, in mark widths from its centre (−0.8 … 0.8), while waiting
     * for the data after the hold: a 1.1 s pass, then a 0.5 s pause. Null when there is no band.
     */
    fun band(t: Long): Float? {
        if (reduced || t < drawnAt) return null
        val p = minOf(((t - drawnAt) % 1600) / 1100f, 1f)
        return -0.8f + 1.6f * p * p * (3 - 2 * p)
    }

    /** Overlay alpha and upward offset (dp) at [sinceLeave] ms after the leave started. */
    fun leave(sinceLeave: Long): Pair<Float, Float> {
        val p = EaseOut.transform(progress(sinceLeave, 0, leaveLength))
        return (1 - p) to if (reduced) 0f else 8f * p
    }

    private fun progress(t: Long, start: Long, length: Long) = ((t - start).toFloat() / length).coerceIn(0f, 1f)

    companion object {
        /** Strong ease-out, cubic-bezier(0.23, 1, 0.32, 1): the W and the exit. */
        val EaseOut = CubicBezierEasing(0.23f, 1f, 0.32f, 1f)
        const val LEAF_START = 1250L
        const val LEAF_LENGTH = 450L
        const val FADE_IN = 250L
        const val HOLD = 400L
    }
}
