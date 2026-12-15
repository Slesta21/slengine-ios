package com.slesdrafts.slengine.vision

import java.nio.ByteBuffer
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Port of `Shared/Vision/PixelBufferExtractor.swift`: turns captured frames and screenshots into the
 * reusable RGBA buffer the analyzer reads. Downscaling averages whole source blocks, so small ban icons
 * keep their colors like the CoreGraphics resample on iOS.
 */
object FrameExtractor {
    /** Live capture: longest edge ≤ 960 px ("crisp ban icons at ~2.5 MB"). */
    const val LIVE_MAX_LONG_SIDE = 960

    /** Short side kept for flat screens (iPad reference: 960×670). */
    const val LIVE_MIN_SHORT_SIDE = 670.0

    /** Upper bound for the long side on flat screens. */
    const val LIVE_MAX_LONG_SIDE_WIDE = 1600

    /** Screenshot import: width ≤ 1200 px (`extractRGBA(from: CGImage, maxWidth: 1200)`). */
    const val SCREENSHOT_MAX_WIDTH = 1200

    /** Target size for live frames (iOS `extractRGBA(from sampleBuffer, maxWidth: 960)`). */
    fun liveTargetSize(width: Int, height: Int, maxLongSide: Int = LIVE_MAX_LONG_SIDE): Pair<Int, Int> {
        // Android deviation: on wide phones (20:9) a 960 px long side leaves the draft only ~430 px high and
        // the small portraits stop matching. Keep the short side at ≥ LIVE_MIN_SHORT_SIDE (long side ≤ 1600).
        val longSide = max(width, height).toDouble()
        val shortSide = min(width, height).toDouble()
        val wanted = if (maxLongSide == LIVE_MAX_LONG_SIDE) {
            min(LIVE_MAX_LONG_SIDE_WIDE.toDouble(), max(maxLongSide.toDouble(), LIVE_MIN_SHORT_SIDE * longSide / shortSide))
        } else maxLongSide.toDouble()
        val scale = min(1.0, wanted / longSide)
        return max(1, (width * scale).roundToInt()) to max(1, (height * scale).roundToInt())
    }

    /** Target size for screenshots: only the width is limited. */
    fun screenshotTargetSize(width: Int, height: Int, maxWidth: Int = SCREENSHOT_MAX_WIDTH): Pair<Int, Int> {
        val tw = min(maxWidth, width)
        val th = max(1, (height.toDouble() * tw / width).roundToInt())
        return tw to th
    }

    /**
     * Copies an `ImageReader` RGBA_8888 plane into [dst], scaled so the longest edge is at most
     * [maxLongSide]. [src] is read through a duplicate (its position is left untouched).
     */
    fun fromPlane(
        src: ByteBuffer,
        width: Int,
        height: Int,
        rowStride: Int,
        pixelStride: Int,
        dst: RgbaFrame,
        maxLongSide: Int = LIVE_MAX_LONG_SIDE,
    ) {
        val (tw, th) = liveTargetSize(width, height, maxLongSide)
        if (tw == width && th == height) {
            dst.copyFrom(src, width, height, rowStride, pixelStride)
            return
        }
        val buf = src.duplicate()
        boxScale(width, height, tw, th, dst) { x, y, c -> buf.get(y * rowStride + x * pixelStride + c).toInt() and 0xFF }
    }

    /** Screenshot path: ARGB ints (as `Bitmap.getPixels` / `BufferedImage.getRGB` return them). */
    fun fromArgb(argb: IntArray, width: Int, height: Int, dst: RgbaFrame, maxWidth: Int = SCREENSHOT_MAX_WIDTH) {
        val (tw, th) = screenshotTargetSize(width, height, maxWidth)
        if (tw == width && th == height) {
            dst.copyFromArgb(argb, width, height)
            return
        }
        boxScale(width, height, tw, th, dst) { x, y, c ->
            val p = argb[y * width + x]
            when (c) {
                0 -> (p shr 16) and 0xFF
                1 -> (p shr 8) and 0xFF
                2 -> p and 0xFF
                else -> (p ushr 24) and 0xFF
            }
        }
    }

    /** Area-average downscale (each target pixel = mean of its source block). */
    private inline fun boxScale(
        sw: Int, sh: Int, tw: Int, th: Int, dst: RgbaFrame,
        sample: (x: Int, y: Int, channel: Int) -> Int,
    ) {
        dst.ensureSize(tw, th)
        val out = dst.pixels
        val xs = IntArray(tw + 1) { (it.toLong() * sw / tw).toInt() }
        val ys = IntArray(th + 1) { (it.toLong() * sh / th).toInt() }
        var o = 0
        for (ty in 0 until th) {
            val y0 = ys[ty]
            val y1 = max(y0 + 1, ys[ty + 1])
            for (tx in 0 until tw) {
                val x0 = xs[tx]
                val x1 = max(x0 + 1, xs[tx + 1])
                var r = 0; var g = 0; var b = 0; var a = 0; var n = 0
                for (y in y0 until y1) for (x in x0 until x1) {
                    r += sample(x, y, 0); g += sample(x, y, 1); b += sample(x, y, 2); a += sample(x, y, 3)
                    n++
                }
                out[o++] = (r / n).toByte()
                out[o++] = (g / n).toByte()
                out[o++] = (b / n).toByte()
                out[o++] = (a / n).toByte()
            }
        }
    }

    /**
     * Crops a top-left normalized rect (0…1) out of [frame] into [dst]
     * (`RGBAFrameBuffer.cropCGImage(normalizedTopLeftRect:)`), e.g. the map header for OCR.
     * @return false if the frame is too small.
     */
    fun crop(frame: RgbaFrame, nx: Double, ny: Double, nw: Double, nh: Double, dst: RgbaFrame): Boolean {
        val w = frame.width
        val h = frame.height
        if (w <= 8 || h <= 8) return false
        val x0 = max(0, min(w - 2, kotlin.math.floor(nx * w).toInt()))
        val y0 = max(0, min(h - 2, kotlin.math.floor(ny * h).toInt()))
        val cw = min(w - x0, max(8, kotlin.math.ceil(nw * w).toInt()))
        val ch = min(h - y0, max(8, kotlin.math.ceil(nh * h).toInt()))
        dst.ensureSize(cw, ch)
        val rowBytes = cw * 4
        for (row in 0 until ch) {
            System.arraycopy(frame.pixels, ((y0 + row) * w + x0) * 4, dst.pixels, row * rowBytes, rowBytes)
        }
        return true
    }
}
