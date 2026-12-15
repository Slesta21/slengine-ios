package com.slesdrafts.slengine.vision

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AnalyzerHelpersTest {
    @Test
    fun roundingMatchesSwift() {
        assertEquals(3, DraftFrameAnalyzer.rnd(2.5))
        assertEquals(-3, DraftFrameAnalyzer.rnd(-2.5)) // Swift rounds half away from zero
        assertEquals(2, DraftFrameAnalyzer.rnd(2.49))
        assertEquals(0, DraftFrameAnalyzer.rnd(-0.4))
    }

    @Test
    fun modeColorsNeedTwoVotes() {
        val orange = doubleArrayOf(254.0, 129.0, 21.0) // Knockout accent
        val purple = doubleArrayOf(154.0, 61.0, 243.0) // Gem Grab accent
        assertEquals("KNOCKOUT", DraftFrameAnalyzer.detectModeFromColors(listOf(orange, orange, purple)))
        assertNull(DraftFrameAnalyzer.detectModeFromColors(listOf(orange, purple)))
        assertNull(DraftFrameAnalyzer.detectModeFromColors(listOf(doubleArrayOf(128.0, 128.0, 128.0), doubleArrayOf(128.0, 128.0, 128.0))))
    }

    @Test
    fun featureVectorIsZeroMeanUnitLength() {
        val f = RgbaFrame()
        f.copyFromArgb(IntArray(64 * 64) { i -> 0xFF000000.toInt() or ((i * 7919) and 0xFFFFFF) }, 64, 64)
        val v = DraftFrameAnalyzer.extractFeatureVector(f, 0.0, 0.0, 64.0, 64.0)
        assertEquals(300, v.size)
        assertEquals(0f, v.sum(), 1e-3f)
        assertEquals(1f, v.fold(0f) { a, x -> a + x * x }, 1e-3f)
    }

    @Test
    fun screenshotScalingLimitsWidthOnly() {
        assertEquals(1200 to 900, FrameExtractor.screenshotTargetSize(2400, 1800))
        assertEquals(1000 to 698, FrameExtractor.screenshotTargetSize(1000, 698))
        assertEquals(960 to 671, FrameExtractor.liveTargetSize(2000, 1397)) // 670.56 rounds up
        assertEquals(670 to 1452, FrameExtractor.liveTargetSize(1080, 2340)) // short side kept at 670
        assertEquals(1600 to 576, FrameExtractor.liveTargetSize(3200, 1152)) // capped at 1600
        assertEquals(960 to 720, FrameExtractor.liveTargetSize(2048, 1536))
    }

    @Test
    fun boxDownscaleAveragesBlocks() {
        val f = RgbaFrame()
        // 4×2 source: left half black, right half white → 2×1 target black/white.
        val argb = intArrayOf(
            0xFF000000.toInt(), 0xFF000000.toInt(), -1, -1,
            0xFF000000.toInt(), 0xFF000000.toInt(), -1, -1,
        )
        FrameExtractor.fromArgb(argb, 4, 2, f, maxWidth = 2)
        assertEquals(2, f.width)
        assertEquals(1, f.height)
        assertEquals(0, f.pixels[0].toInt() and 0xFF)
        assertEquals(255, f.pixels[4].toInt() and 0xFF)
    }

    @Test
    fun cropCopiesTheRightRegion() {
        val src = RgbaFrame()
        src.copyFromArgb(IntArray(100 * 50) { i -> if (i % 100 >= 50) -1 else 0xFF000000.toInt() }, 100, 50)
        val dst = RgbaFrame()
        FrameExtractor.crop(src, 0.5, 0.0, 0.5, 1.0, dst)
        assertEquals(50, dst.width)
        assertEquals(50, dst.height)
        assertEquals(255, dst.pixels[0].toInt() and 0xFF)
    }
}
