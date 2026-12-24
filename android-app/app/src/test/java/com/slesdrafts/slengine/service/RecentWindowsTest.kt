package com.slesdrafts.slengine.service

import com.slesdrafts.slengine.vision.core.NormRect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RecentWindowsTest {
    private fun at(x: Double) = listOf(NormRect(x, 0.5, 0.4, 0.4))

    @Test fun oldPlacesCountForAMoment() {
        val w = RecentWindows()
        w.left(at(0.0), 1000)
        assertEquals(at(0.5) + at(0.0), w.with(at(0.5), 1900))
        assertEquals(at(0.5), w.with(at(0.5), 2300))
    }

    @Test fun aLongDragStaysSmall() {
        val w = RecentWindows()
        for (i in 0..500) w.left(at(i * 0.004), 1000L + i)
        val all = w.with(at(0.5), 1600)
        assertTrue("${all.size}", all.size <= 17)
        assertTrue(all.any { it.x > 1.95 })
    }

    @Test fun noWindowLeavesNothing() {
        val w = RecentWindows()
        w.left(emptyList(), 1000)
        assertEquals(emptyList<NormRect>(), w.with(emptyList(), 1001))
    }

    /** Dragged slowly in small steps: every place on the way is remembered in full, also the last one. */
    @Test
    fun smallStepsLeaveNoGap() {
        val r = RecentWindows()
        for (i in 0..5) r.left(listOf(NormRect(0.10 + i * 0.005, 0.50 - i * 0.005, 0.4, 0.3)), 1_000L + i * 16)
        val old = r.with(emptyList(), 1_200L)
        for (i in 0..5) assertTrue("step $i", old.any { it.x <= 0.10 + i * 0.005 + 1e-9 && it.y <= 0.50 - i * 0.005 + 1e-9 &&
            it.x + it.width >= 0.50 + i * 0.005 - 1e-9 && it.y + it.height >= 0.80 - i * 0.005 - 1e-9 })
    }
}
