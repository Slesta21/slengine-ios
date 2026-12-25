package com.slesdrafts.slengine.service

import com.slesdrafts.slengine.service.CaptureWatch.Problem
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer

class CaptureWatchTest {
    @Test
    fun saysWhatIsWrong() {
        val w = CaptureWatch()
        assertEquals(Problem.NONE, w.problem(99_000)) // Live is off
        w.start(1_000)
        assertEquals(Problem.NONE, w.problem(5_000))
        assertEquals(Problem.NO_PICTURE, w.problem(10_000))
        w.picture(10_100, black = false, draft = false)
        assertEquals(Problem.NONE, w.problem(10_200))
        for (t in 11_000L..18_000L step 1_000) w.picture(t, black = true, draft = false)
        assertEquals(Problem.BLACK, w.problem(18_100))
        w.picture(18_200, black = false, draft = true)
        assertEquals(Problem.NONE, w.problem(18_300))
        repeat(5) { w.failed(18_400, "copy") }
        assertEquals(Problem.UNREADABLE, w.problem(18_500))
        w.picture(18_600, black = false, draft = true)
        assertEquals(Problem.NONE, w.problem(18_700))
    }

    @Test
    fun blackIsOnlyBlackBesideOurWindow() {
        val w = 200; val h = 100
        val px = IntArray(w * h) { 0xFF000000.toInt() }
        for (y in 10 until 40) for (x in 20 until 80) px[y * w + x] = 0xFFFFFFFF.toInt()
        assertFalse(CaptureWatch.isBlack(px, w, h, emptyList()))
        assertTrue(CaptureWatch.isBlack(px, w, h, listOf(floatArrayOf(.1f, .1f, .4f, .4f))))
    }

    /** Padding at the end of each row, but not after the last one: the buffer is shorter than rows × stride. */
    @Test
    fun rowsWithoutTheLastPaddingAreRead() {
        val w = 3; val h = 2; val stride = 16
        val b = ByteBuffer.allocate(stride + w * 4)
        for (y in 0 until h) for (x in 0 until w) { val i = y * stride + x * 4; b.put(i, (10 + x).toByte()); b.put(i + 1, (20 + y).toByte()); b.put(i + 2, 30); b.put(i + 3, -1) }
        val out = IntArray(w * h)
        CaptureWatch.copyRows(b, stride, 4, w, h, out)
        assertArrayEquals(IntArray(w * h) { (0xFF shl 24) or ((10 + it % w) shl 16) or ((20 + it / w) shl 8) or 30 }, out)
    }
}
