package com.slesdrafts.slengine.capture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptureSizeTest {
    @Test
    fun screenBelowLimitKeepsItsSize() {
        assertEquals(CaptureSize(1920, 1080), CaptureSize.fit(1920, 1080))
        assertEquals(CaptureSize(2000, 1200), CaptureSize.fit(2000, 1200))
    }

    @Test
    fun largeTabletIsScaledToTheReferenceGrid() {
        val s = CaptureSize.fit(2732, 2048) // iPad-Pro-sized landscape screen
        assertEquals(2000, s.width)
        assertEquals(1498, s.height) // 2048 * 2000/2732 = 1499.3 -> even
    }

    @Test
    fun longPortraitSideIsLimitedToo() {
        val s = CaptureSize.fit(1080, 2400)
        assertEquals(2000, s.height)
        assertEquals(900, s.width)
    }

    @Test
    fun sidesAreAlwaysEvenAndAspectIsKept() {
        for ((w, h) in listOf(2560 to 1600, 3200 to 1440, 1599 to 899, 2001 to 1001)) {
            val s = CaptureSize.fit(w, h)
            assertEquals(0, s.width % 2)
            assertEquals(0, s.height % 2)
            assertTrue(maxOf(s.width, s.height) <= CaptureSize.MAX_LONG_SIDE)
            val ratio = w.toDouble() / h
            val got = s.width.toDouble() / s.height
            assertEquals(ratio, got, 0.01)
        }
    }
}
