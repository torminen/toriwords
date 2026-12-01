package com.toriwords.designsystem

import org.junit.Assert.assertEquals
import org.junit.Test

class HapticsTest {
    private val times = listOf(0, 40, 80, 120, 170, 230, 300)

    @Test fun delaysAreTheGapMinusThePreviousPrimitive() {
        assertEquals(listOf(0, 28, 28, 28, 38, 48, 58), Haptics.rollDelays(times, IntArray(7) { 12 }))
    }

    @Test fun delaysClampAtZero() {
        assertEquals(listOf(0, 0, 0, 0, 0, 10, 20), Haptics.rollDelays(times, IntArray(7) { 50 }))
    }
}
