package com.toriwords.designsystem

import android.Manifest
import android.content.Context
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.VibrationEffect.Composition.PRIMITIVE_LOW_TICK
import android.os.VibrationEffect.Composition.PRIMITIVE_TICK
import android.os.VibratorManager
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.annotation.RequiresPermission
import kotlinx.coroutines.delay

/** Every haptic in the app (architecture.md §9). Haptics never carry information that is not also visible. */
object Haptics {
    /** The launch roll, as on iOS: (time ms, intensity) of 7 soft taps that swell and fade. */
    private val roll = listOf(0 to 0.35f, 40 to 0.6f, 80 to 0.85f, 120 to 1f, 170 to 0.75f, 230 to 0.45f, 300 to 0.2f)

    /** From the roll's first tap to its last. */
    const val ROLL_LENGTH_MS = 300L

    /** Taps with intensity ≤ 0.6 are low ticks, stronger ones ticks. */
    private val primitives = roll.map { (_, i) -> if (i <= 0.6f) PRIMITIVE_LOW_TICK else PRIMITIVE_TICK }

    /**
     * Plays the launch roll starting now, so its last tap lands [ROLL_LENGTH_MS] later. Without the primitives a single
     * predefined click plays at that moment. Follows the system touch-feedback setting. Cancelling stops a pending click.
     */
    @RequiresPermission(Manifest.permission.VIBRATE)
    suspend fun launchRoll(context: Context) {
        val vibrator = context.getSystemService(VibratorManager::class.java)?.defaultVibrator ?: return
        if (!vibrator.hasVibrator()) return
        if (Build.VERSION.SDK_INT < 33 &&
            Settings.System.getInt(context.contentResolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) == 0
        ) {
            return
        }
        val effect = if (vibrator.areAllPrimitivesSupported(PRIMITIVE_LOW_TICK, PRIMITIVE_TICK)) {
            val durations = vibrator.getPrimitiveDurations(*primitives.toIntArray())
            val delays = rollDelays(roll.map { it.first }, durations)
            VibrationEffect.startComposition().apply {
                roll.forEachIndexed { i, (_, intensity) -> addPrimitive(primitives[i], intensity, delays[i]) }
            }.compose()
        } else {
            delay(ROLL_LENGTH_MS)
            VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            vibrator.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH))
        } else {
            @Suppress("DEPRECATION")
            vibrator.vibrate(effect)
        }
    }

    /**
     * `addPrimitive` delays are relative to the end of the previous primitive: the target gap minus the previous
     * primitive's duration, clamped at 0. The first tap has no delay.
     */
    fun rollDelays(timesMs: List<Int>, durationsMs: IntArray): List<Int> = timesMs.indices.map { i -> if (i == 0) 0 else maxOf(0, timesMs[i] - timesMs[i - 1] - durationsMs[i - 1]) }

    /** Review card drag: the armed grade changed (crossed the grade angle, or dropped back under it). */
    fun detent(view: View, armed: Boolean) {
        val constant = when {
            Build.VERSION.SDK_INT >= 34 ->
                if (armed) HapticFeedbackConstants.GESTURE_THRESHOLD_ACTIVATE else HapticFeedbackConstants.GESTURE_THRESHOLD_DEACTIVATE
            armed -> HapticFeedbackConstants.CONFIRM
            else -> HapticFeedbackConstants.CLOCK_TICK
        }
        view.performHapticFeedback(constant)
    }

    /** A tap on the Home header: a light click. */
    fun headerTap(view: View) {
        view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
    }

    /** The header's leaf falls: a softer click. */
    fun leafFall(view: View) {
        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    }
}
