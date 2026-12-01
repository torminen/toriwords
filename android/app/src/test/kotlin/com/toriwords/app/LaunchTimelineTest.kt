package com.toriwords.app

import com.toriwords.designsystem.LogoDrawing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class LaunchTimelineTest {
    private val full = LaunchTimeline(reduced = false)
    private val reduced = LaunchTimeline(reduced = true)

    @Test fun partsGrowInOrder() {
        assertEquals(LogoDrawing(0f, 0f, 0f, 0f), full.drawing(0))
        full.drawing(300).let {
            assertEquals(0f, it.stem)
            assertEquals(0f, it.bar)
        }
        full.drawing(500).let {
            assertEquals(1f, it.w)
            assertEquals(0f, it.leaf)
        }
        full.drawing(850).let { assertEquals(0f, it.bar) }
        full.drawing(1000).let {
            assertEquals(1f, it.stem)
            assertEquals(0f, it.leaf)
        }
        full.drawing(1400).let { assertEquals(1f, it.bar) }
        assertEquals(LogoDrawing.Finished, full.drawing(1700))
    }

    @Test fun holdAndRoll() {
        assertEquals(2100, full.drawnAt)
        assertEquals(1265, full.rollStart) // last tap at 1565 ms, 70 % into the leaf
        assertEquals(650, reduced.drawnAt)
        assertEquals(0, reduced.rollStart) // 250 − 300 clamped: the roll starts at once
    }

    @Test fun reducedFadesInTheFinishedMark() {
        assertEquals(LogoDrawing.Finished, reduced.drawing(0))
        assertEquals(0f, reduced.markAlpha(0))
        assertEquals(1f, reduced.markAlpha(250))
        assertEquals(1f, full.markAlpha(0))
    }

    @Test fun bandOnlyAfterTheHoldAndNotReduced() {
        assertNull(full.band(2099))
        assertEquals(-0.8f, full.band(2100)!!, 1e-6f)
        assertEquals(0.8f, full.band(2100 + 1100)!!, 1e-6f)
        assertEquals(0.8f, full.band(2100 + 1500)!!, 1e-6f) // pause
        assertEquals(-0.8f, full.band(2100 + 1600)!!, 1e-6f) // next pass
        assertNotNull(full.band(10_000))
        assertNull(reduced.band(10_000))
    }

    @Test fun leaveFadesAndLifts() {
        assertEquals(300, full.leaveLength)
        assertEquals(1f to 0f, full.leave(0))
        full.leave(300).let {
            assertEquals(0f, it.first, 1e-6f)
            assertEquals(8f, it.second, 1e-6f)
        }
        assertEquals(200, reduced.leaveLength)
        assertEquals(0f, reduced.leave(200).second)
    }
}
