package com.slesdrafts.slengine.vision.core

import java.nio.ByteBuffer

/**
 * One tightly packed RGBA frame, reused across all analysis runs (Android counterpart of
 * `RGBAFrameBuffer` in `PixelBufferExtractor.swift`): the byte array is only reallocated when
 * the capture size changes, never per frame.
 */
class RgbaFrame {
    /** In-place copy of another frame into this reusable buffer. */
    fun copyFrom(source: RgbaFrame) {
        ensureSize(source.width, source.height)
        System.arraycopy(source.pixels, 0, pixels, 0, pixels.size)
    }

    var width: Int = 0
        private set
    var height: Int = 0
        private set
    /** RGBA, row-major, `width * 4` bytes per row, no padding. */
    var pixels: ByteArray = ByteArray(0)
        private set

    val isEmpty: Boolean get() = width == 0 || height == 0

    /**
     * Copies an `ImageReader` plane (RGBA_8888) into this frame, dropping the row padding.
     * [source] is read through a duplicate, so its position is left untouched.
     */
    fun copyFrom(source: ByteBuffer, width: Int, height: Int, rowStride: Int, pixelStride: Int) {
        require(width > 0 && height > 0) { "frame size must be positive" }
        require(pixelStride >= 4 && rowStride >= width * pixelStride) { "unexpected plane layout" }
        ensureSize(width, height)
        val buf = source.duplicate()
        val rowBytes = width * 4
        if (pixelStride == 4) {
            for (y in 0 until height) {
                buf.position(y * rowStride)
                buf.get(pixels, y * rowBytes, rowBytes)
            }
        } else {
            var o = 0
            for (y in 0 until height) {
                val rowStart = y * rowStride
                for (x in 0 until width) {
                    val p = rowStart + x * pixelStride
                    pixels[o++] = buf.get(p)
                    pixels[o++] = buf.get(p + 1)
                    pixels[o++] = buf.get(p + 2)
                    pixels[o++] = buf.get(p + 3)
                }
            }
        }
    }

    /** Fills the frame from ARGB ints (as `Bitmap.getPixels` returns them); used by tests. */
    fun copyFromArgb(argb: IntArray, width: Int, height: Int) {
        require(argb.size >= width * height) { "not enough pixels" }
        ensureSize(width, height)
        var o = 0
        for (i in 0 until width * height) {
            val c = argb[i]
            pixels[o++] = (c shr 16).toByte()
            pixels[o++] = (c shr 8).toByte()
            pixels[o++] = c.toByte()
            pixels[o++] = (c ushr 24).toByte()
        }
    }

    /**
     * Mean Rec. 601 luma (0–255) over a sample grid of about [samples]×[samples] pixels.
     * Cheap enough to run on every analyzed frame.
     */
    fun meanLuma(samples: Int = 48): Double {
        if (isEmpty) return 0.0
        val stepX = maxOf(1, width / samples)
        val stepY = maxOf(1, height / samples)
        var sum = 0.0
        var n = 0
        var y = stepY / 2
        while (y < height) {
            var x = stepX / 2
            val row = y * width * 4
            while (x < width) {
                val i = row + x * 4
                val r = pixels[i].toInt() and 0xFF
                val g = pixels[i + 1].toInt() and 0xFF
                val b = pixels[i + 2].toInt() and 0xFF
                sum += 0.299 * r + 0.587 * g + 0.114 * b
                n++
                x += stepX
            }
            y += stepY
        }
        return if (n == 0) 0.0 else sum / n
    }

    /** Resizes the backing array only if the pixel count changes (no per-frame allocation). */
    fun ensureSize(w: Int, h: Int) {
        val needed = w * h * 4
        if (pixels.size != needed) pixels = ByteArray(needed)
        width = w
        height = h
    }
}
