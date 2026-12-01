package com.toriwords.designsystem

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class SwayModelTest {
    private val frame = 1.0 / 60

    /** Largest |angle| of each part over [seconds] of frames. */
    private fun SwayModel.peaks(seconds: Double): Triple<Double, Double, Double> {
        var crown = 0.0
        var leaf = 0.0
        var grass = 0.0
        repeat((seconds / frame).toInt()) {
            step(frame)
            crown = maxOf(crown, abs(this.crown))
            leaf = maxOf(leaf, abs(this.leaf))
            grass = maxOf(grass, abs(this.grass))
        }
        return Triple(crown, leaf, grass)
    }

    @Test fun oneKickPeaksBelowTheNominalPeakAsOnIos() {
        val (crown, leaf, grass) = SwayModel().apply { kick() }.peaks(1.0)
        assertTrue("crown $crown", crown > SwayModel.PEAK * 0.5 && crown < SwayModel.PEAK)
        assertTrue("grass $grass", grass > SwayModel.GRASS_PEAK * 0.5 && grass < SwayModel.GRASS_PEAK)
        assertTrue("leaf lags and overshoots the crown: $leaf", leaf > crown)
    }

    @Test fun rapidKicksStayWithinLimits() {
        val m = SwayModel()
        var crown = 0.0
        var leaf = 0.0
        var grass = 0.0
        repeat(40) {
            m.kick()
            repeat(3) {
                m.step(frame)
                crown = maxOf(crown, abs(m.crown))
                leaf = maxOf(leaf, abs(m.leaf))
                grass = maxOf(grass, abs(m.grass))
            }
        }
        assertTrue(crown <= SwayModel.CROWN_LIMIT && leaf <= SwayModel.LEAF_LIMIT && grass <= SwayModel.GRASS_LIMIT)
        assertEquals(SwayModel.CROWN_LIMIT, crown, 1e-9)
    }

    @Test fun kicksAddToTheCurrentSpeed() {
        val once = SwayModel().apply { kick() }
        val twice = SwayModel().apply {
            kick()
            kick()
        }
        assertEquals(once.crownSpeed * 2, twice.crownSpeed, 1e-9)
    }

    @Test fun settlesAtRest() {
        val m = SwayModel()
        assertTrue(m.isSettled)
        m.kick()
        assertTrue(!m.isSettled)
        repeat((6 / frame).toInt()) { m.step(frame) }
        assertTrue(m.isSettled)
    }

    @Test fun stepIsIndependentOfFrameSplit() {
        val a = SwayModel().apply {
            kick()
            step(0.05)
        }
        val b = SwayModel().apply {
            kick()
            repeat(12) { step(0.05 / 12) }
        }
        assertEquals(a.crown, b.crown, 1e-9)
    }
}
