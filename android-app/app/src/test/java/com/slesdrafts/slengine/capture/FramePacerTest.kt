package com.slesdrafts.slengine.capture

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FramePacerTest {
    @Test
    fun firstFrameAlwaysRuns() {
        assertTrue(FramePacer(285).shouldRun(0))
    }

    @Test
    fun framesInsideIntervalAreDropped() {
        val p = FramePacer(285)
        assertTrue(p.shouldRun(1000))
        assertFalse(p.shouldRun(1100))
        assertFalse(p.shouldRun(1284))
        assertTrue(p.shouldRun(1285))
        assertFalse(p.shouldRun(1300))
    }

    @Test
    fun liveRateIsAboutThreeAndAHalfFps() {
        val p = FramePacer(FramePacer.LIVE_INTERVAL_MS)
        // 60 FPS input for 10 seconds.
        var ran = 0
        var t = 0L
        while (t < 10_000) {
            if (p.shouldRun(t)) ran++
            t += 16
        }
        assertTrue("ran $ran", ran in 32..36)
    }

    @Test
    fun resetLetsTheNextFrameThrough() {
        val p = FramePacer(285)
        assertTrue(p.shouldRun(5000))
        p.reset()
        assertTrue(p.shouldRun(5001))
    }
}
