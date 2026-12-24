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
}
