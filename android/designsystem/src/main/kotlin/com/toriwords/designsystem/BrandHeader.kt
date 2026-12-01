package com.toriwords.designsystem

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

private const val NAME = "ToriWords"
private const val LEAF_EVERY = 5
private const val FALL_S = 1.2
private const val REGROW_S = 0.45

/** The launch leaf unfold curve, cubic-bezier(0.4, 0, 0.2, 1). */
val GrowthEasing = CubicBezierEasing(0.4f, 0f, 0.2f, 1f)

/**
 * The Home header (ui.md §4.1.1, §5.2; iOS `BrandHeader`): the 32 dp mark and "ToriWords". A tap is decorative: a gust
 * sways the tree and grass ([SwayModel]) and runs a wave along the name; every 5th tap the leaf falls, the next grows a
 * new one. Frames run only while something moves. Remove animations is deliberately not checked: the motion only follows
 * the user's own tap and stays small and local.
 */
@Composable
fun BrandHeader(modifier: Modifier = Modifier) {
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val state = remember { HeaderState() }
    var now by remember { mutableLongStateOf(0L) }
    var loop by remember { mutableStateOf<Job?>(null) }

    fun tap() {
        val t = System.nanoTime()
        now = t
        Haptics.headerTap(view)
        if (state.tap(t)) Haptics.leafFall(view)
        if (loop?.isActive != true) {
            loop = scope.launch {
                var last = t
                while (true) {
                    val frame = withFrameNanos { it }
                    state.model.step(min(0.05, (frame - last).coerceAtLeast(0) / 1e9))
                    last = frame
                    now = frame
                    if (state.settled(frame)) {
                        state.rest()
                        break
                    }
                }
            }
        }
    }

    val textStyle = MaterialTheme.typography.titleLarge
    val measurer = rememberTextMeasurer()
    val layout = remember(textStyle, measurer) { measurer.measure(NAME, textStyle) }
    val color = LocalToriColors.current.text
    val density = LocalDensity.current
    val lift = with(density) { 2.dp.toPx() }
    val pad = lift * 1.5f

    Row(
        modifier
            .heightIn(min = 48.dp)
            .clearAndSetSemantics {
                heading()
                contentDescription = NAME
            }
            .pointerInput(Unit) { detectTapGestures(onTap = { tap() }) },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        LogoMark(
            32.dp,
            drawing = LogoDrawing(1f, 1f, 1f, state.leaf(now)),
            pose = state.model.pose.takeIf { now != 0L } ?: LogoPose.Still,
            fall = state.fall(now),
        )
        val offsets = state.waveOffsets(now)
        Canvas(
            Modifier.size(
                with(density) { layout.size.width.toDp() },
                with(density) { (layout.size.height + pad).toDp() },
            ),
        ) {
            if (offsets == null) {
                drawText(layout, color, Offset(0f, pad))
            } else {
                // Each glyph drawn from the same layout, clipped to its box and lifted by its own offset.
                for (i in NAME.indices) {
                    val box = layout.getBoundingBox(i)
                    clipRect(box.left, 0f, box.right, size.height) {
                        drawText(layout, color, Offset(0f, pad - lift * offsets[i]))
                    }
                }
            }
        }
    }
}

/** Header state between frames; read during composition through `now`, which changes every frame while moving. */
private class HeaderState {
    val model = SwayModel()
    private var taps = 0
    private val waves = ArrayList<Long>()
    private var drop: Pair<Long, LogoPose>? = null

    /** The leaf has fallen; the next tap grows a new one. */
    private var bare = false
    private var regrowStart: Long? = null

    /** Returns true when this tap makes the leaf fall. */
    fun tap(t: Long): Boolean {
        taps++
        model.kick()
        waves.removeAll { seconds(t - it) >= Wave.DURATION }
        waves += t
        val falling = drop?.let { seconds(t - it.first) < FALL_S } == true
        if (bare) {
            bare = false
            regrowStart = t
        } else if (!falling && taps % LEAF_EVERY == 0) {
            // The falling copy starts from the leaf's current pose, so the leaf on the branch hides at once.
            bare = true
            regrowStart = null
            drop = t to model.pose
            return true
        }
        return false
    }

    fun leaf(now: Long): Float = when {
        bare -> 0f
        else -> regrowStart?.let { GrowthEasing.transform((seconds(now - it) / REGROW_S).toFloat().coerceIn(0f, 1f)) } ?: 1f
    }

    fun fall(now: Long): LogoFall? = drop?.let { (start, from) ->
        val p = (seconds(now - start) / FALL_S).toFloat()
        if (p < 1f) LogoFall(p, from) else null
    }

    /** Letter lifts in units of the 2 dp lift; null at rest. */
    fun waveOffsets(now: Long): FloatArray? {
        if (waves.isEmpty()) return null
        return FloatArray(NAME.length) { i ->
            val y = waves.sumOf { t ->
                val x = (seconds(now - t) - Wave.DELAY - Wave.STAGGER * i) / Wave.LENGTH
                if (x <= 0 || x >= 1) 0.0 else sin(PI * x).pow(2)
            }
            min(y, 1.5).toFloat()
        }
    }

    fun settled(now: Long): Boolean = model.isSettled &&
        drop.let { it == null || seconds(now - it.first) >= FALL_S } &&
        regrowStart.let { it == null || seconds(now - it) >= REGROW_S } &&
        waves.all { seconds(now - it) >= Wave.DURATION }

    fun rest() {
        model.reset()
        waves.clear()
        drop = null
        regrowStart = null
    }

    private fun seconds(nanos: Long) = nanos / 1e9

    /** 80 ms after a tap the letters rise and settle, left to right, 30 ms apart, 280 ms each; waves add up. */
    private object Wave {
        const val DELAY = 0.08
        const val STAGGER = 0.03
        const val LENGTH = 0.28
        val DURATION = DELAY + STAGGER * NAME.length + LENGTH
    }
}
