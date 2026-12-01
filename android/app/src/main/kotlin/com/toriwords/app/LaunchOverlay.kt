package com.toriwords.app

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.toriwords.designsystem.Haptics
import com.toriwords.designsystem.LocalToriColors
import com.toriwords.designsystem.LogoMark
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val MarkSize = 150.dp

/**
 * Cold-start overlay (ui.md §5.1, architecture.md §8) over the nav host, in the splash colour: the mark grows in with the
 * launch roll, holds, sweeps a dim band while [ready] is pending, then fades out and calls [onFinished]. If [ready]
 * fails it stays, showing "ToriWords could not open its data". [startedAt] (uptime ms) is kept by the app, so an
 * activity recreated mid-launch resumes rather than restarts; the roll is only scheduled if it has not started yet.
 * Time comes from frames, not from Compose animations, so the system animator scale can't collapse it.
 */
@Composable
fun LaunchOverlay(ready: Deferred<Unit>, startedAt: Long, reduced: Boolean, onFinished: () -> Unit) {
    val timeline = remember(reduced) { LaunchTimeline(reduced) }
    val context = LocalContext.current
    var t by remember { mutableLongStateOf(SystemClock.uptimeMillis() - startedAt) }
    var dataReady by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var leaveAt by remember { mutableStateOf<Long?>(null) }

    LaunchedEffect(ready) {
        try {
            ready.await()
            dataReady = true
        } catch (e: Exception) {
            failed = true
        }
    }
    LaunchedEffect(Unit) {
        val base = t
        if (base < timeline.rollStart) {
            launch {
                delay(timeline.rollStart - base)
                Haptics.launchRoll(context)
            }
        }
        var first = -1L
        // On failure the mark still finishes drawing, then frames stop.
        while (!(failed && t >= timeline.drawnAt)) {
            val frame = withFrameNanos { it }
            if (first < 0) first = frame
            t = base + (frame - first) / 1_000_000
            if (leaveAt == null && dataReady && t >= timeline.drawnAt) leaveAt = t
            if (leaveAt?.let { t - it >= timeline.leaveLength } == true) {
                onFinished()
                break
            }
        }
    }

    val colors = LocalToriColors.current
    val (alpha, lift) = leaveAt?.let { timeline.leave(t - it) } ?: (1f to 0f)
    val band = if (dataReady || failed) null else timeline.band(t)
    Box(
        Modifier
            .fillMaxSize()
            .testTag("launchOverlay")
            .graphicsLayer {
                this.alpha = alpha
                translationY = -lift * density
            }
            .background(colors.background)
            .pointerInput(Unit) {}, // the screen below takes no input until the overlay has left
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(24.dp)) {
            LogoMark(
                MarkSize,
                Modifier
                    .clearAndSetSemantics { contentDescription = "ToriWords" }
                    .graphicsLayer {
                        this.alpha = timeline.markAlpha(t)
                        compositingStrategy = CompositingStrategy.Offscreen
                    }
                    .drawWithContent {
                        drawContent()
                        if (band != null) {
                            // A band at 40 % opacity masks the mark; the gradient spans three mark widths.
                            val centre = size.width / 2 + band * size.width
                            drawRect(
                                Brush.horizontalGradient(
                                    0.44f to Color.White,
                                    0.5f to Color.White.copy(alpha = 0.4f),
                                    0.56f to Color.White,
                                    startX = centre - 1.5f * size.width,
                                    endX = centre + 1.5f * size.width,
                                ),
                                blendMode = BlendMode.DstIn,
                            )
                        }
                    },
                drawing = timeline.drawing(t),
            )
            if (failed) {
                Text(
                    stringResource(R.string.launch_failed),
                    Modifier.padding(horizontal = 32.dp),
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.text,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}
