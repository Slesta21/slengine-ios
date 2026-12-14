package com.slesdrafts.slengine.vision

import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class RgbaFrameTest {

    /** Builds an ImageReader-like plane: each row padded to [rowStride] bytes. */
    private fun plane(w: Int, h: Int, rowStride: Int, px: (Int, Int) -> Int): ByteBuffer {
        val buf = ByteBuffer.allocateDirect(rowStride * (h - 1) + w * 4)
        for (y in 0 until h) for (x in 0 until w) {
            val c = px(x, y)
            val i = y * rowStride + x * 4
            buf.put(i, (c shr 16).toByte())
            buf.put(i + 1, (c shr 8).toByte())
            buf.put(i + 2, c.toByte())
            buf.put(i + 3, 0xFF.toByte())
        }
        return buf
    }

    @Test
    fun rowPaddingIsDropped() {
        val w = 5
        val h = 3
        val buf = plane(w, h, rowStride = 32) { x, y -> (x * 10 shl 16) or (y * 20 shl 8) or 7 }
        val f = RgbaFrame()
        f.copyFrom(buf, w, h, rowStride = 32, pixelStride = 4)
        assertEquals(w * h * 4, f.pixels.size)
        for (y in 0 until h) for (x in 0 until w) {
            val i = (y * w + x) * 4
            assertEquals(x * 10, f.pixels[i].toInt() and 0xFF)
            assertEquals(y * 20, f.pixels[i + 1].toInt() and 0xFF)
            assertEquals(7, f.pixels[i + 2].toInt() and 0xFF)
            assertEquals(255, f.pixels[i + 3].toInt() and 0xFF)
        }
        assertEquals("source position untouched", 0, buf.position())
    }

    @Test
    fun bufferIsReusedForTheSameSize() {
        val f = RgbaFrame()
        val buf = plane(8, 8, 32) { _, _ -> 0 }
        f.copyFrom(buf, 8, 8, 32, 4)
        val first = f.pixels
        f.copyFrom(buf, 8, 8, 32, 4)
        assertSame(first, f.pixels)
    }

    @Test
    fun meanLumaOfFlatColors() {
        val f = RgbaFrame()
        f.copyFromArgb(IntArray(100 * 60) { 0xFFFFFFFF.toInt() }, 100, 60)
        assertEquals(255.0, f.meanLuma(), 0.01)
        f.copyFromArgb(IntArray(100 * 60) { 0xFF000000.toInt() }, 100, 60)
        assertEquals(0.0, f.meanLuma(), 0.01)
        f.copyFromArgb(IntArray(100 * 60) { 0xFF3ECF8E.toInt() }, 100, 60)
        val expected = 0.299 * 0x3E + 0.587 * 0xCF + 0.114 * 0x8E
        assertEquals(expected, f.meanLuma(), 0.01)
    }

    @Test
    fun emptyFrameHasZeroLuma() {
        val f = RgbaFrame()
        assertTrue(f.isEmpty)
        assertEquals(0.0, f.meanLuma(), 0.0)
    }
}
