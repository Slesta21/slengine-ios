package com.slesdrafts.slengine.vision

import com.slesdrafts.slengine.vision.core.NormRect
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * How far the grid was scrolled since the last picture, from a few rows and columns of brightness. Far cheaper than finding the
 * brawlers again, so it runs on every picture and the marks can follow the grid. One thread only.
 */
class GridScroll {
    /** 0..255 of a pixel. */
    fun interface Luma { fun at(x: Int, y: Int): Int }

    /** Sum of all steps, in pixels; positive = the grid moved down. */
    var total = 0
        private set
    var totalX = 0
        private set
    /** Changes whenever the grid was lost: places from before are worth nothing then. */
    var epoch = 0
        private set
    private val vertical = Axis(false)
    private val horizontal = Axis(true)
    private var had = false

    /** False while the light of the last [pause] has not reached the pictures yet. */
    var settled = true
        private set

    fun reset() { had = false; settled = true; epoch++ }

    /** The light over the grid changes, the grid is still the same: waits for the picture that looks like the last one again. */
    fun pause() { if (had) settled = false }

    /** The light never came as expected: starts over with the next picture, the grid counts as the same. */
    fun stopWaiting() { if (!settled) { settled = true; had = false } }

    /** Returns the vertical step. Only one axis of the grid can scroll at a time. */
    fun next(w: Int, h: Int, area: NormRect, covered: List<NormRect>, luma: Luma): Int {
        val x0 = (area.x * w).roundToInt()
        val y0 = (area.y * h).roundToInt()
        val nx = ((area.x + area.width).coerceAtMost(1.0) * w).toInt() - x0
        val ny = ((area.y + area.height).coerceAtMost(1.0) * h).toInt() - y0
        if (nx < 80 || ny < 80) { reset(); return 0 }
        if (had && (nx != horizontal.size || ny != vertical.size)) reset()
        vertical.read(x0, y0, nx, ny, w, h, covered, luma)
        horizontal.read(y0, x0, ny, nx, h, w, covered, luma)
        val first = !had
        had = true
        if (first) return 0
        val dy = vertical.measure()
        val dx = horizontal.measure()
        if (minOf(vertical.error, horizontal.error) > LOST) {
            if (!settled) {
                vertical.swap()
                horizontal.swap()
                return 0
            }
            epoch++
            return 0
        }
        settled = true
        if (dx != 0 && (dy == 0 || horizontal.error < vertical.error) && horizontal.error <= LOST) {
            totalX += dx
            return 0
        }
        if (vertical.error > LOST) return 0
        total += dy
        return dy
    }

    private inner class Axis(private val across: Boolean) {
        var size = 0
        var error = 0f
        private var last = ShortArray(0)
        private var now = ShortArray(0)
        private var lastRough = ShortArray(0)
        private var rough = ShortArray(0)

        fun read(x0: Int, y0: Int, span: Int, n: Int, w: Int, h: Int, covered: List<NormRect>, luma: Luma) {
            if (size != n) {
                size = n
                last = ShortArray(n * COLS); now = ShortArray(n * COLS)
                lastRough = ShortArray(n / R * COLS); rough = ShortArray(n / R * COLS)
            }
            swap()
            for (c in 0 until COLS) {
                val x = x0 + (2 * c + 1) * span / (2 * COLS)
                for (y in 0 until n) now[y * COLS + c] = (if (across) luma.at(y + y0, x) else luma.at(x, y + y0)).toShort()
                for (r in covered) {
                    val start = if (across) r.y else r.x
                    val end = start + if (across) r.height else r.width
                    if (x < start * w - 2 || x > end * w + 2) continue
                    val low = if (across) r.x else r.y
                    val high = low + if (across) r.width else r.height
                    for (y in maxOf(0, (low * h).toInt() - 2 - y0)..minOf(n - 1, (high * h).toInt() + 2 - y0)) now[y * COLS + c] = -1
                }
                for (y in 0 until n / R) {
                    var s = 0
                    for (i in 0 until R) { val v = now[(y * R + i) * COLS + c]; if (v < 0) { s = -1; break }; s += v }
                    rough[y * COLS + c] = if (s < 0) -1 else (s / R).toShort()
                }
            }
        }

        fun swap() {
            last = now.also { now = last }
            lastRough = rough.also { rough = lastRough }
        }

        fun measure(): Int {
            val off = if (settled) 0 else shift(last, now)
            val still = cost(last, now, size, 0, 1, off)
            error = still
            if (still <= STILL || still == Float.MAX_VALUE) return 0
            val m = size / R
            var best = 0
            var low = Float.MAX_VALUE
            for (d in -(m * 2 / 5)..(m * 2 / 5)) {
                val v = cost(lastRough, rough, m, d, 3, off)
                if (v < low) { low = v; best = d }
            }
            var by = 0
            for (d in best * R - R..best * R + R) {
                val v = cost(last, now, size, d, 2, off)
                if (v < error) { error = v; by = d }
            }
            if (error > still * CLEARLY) { error = still; return 0 }
            return by
        }
    }

    /** Mean difference along the sampled axis, capped so that fixed elements weigh little. */
    private fun cost(a: ShortArray, b: ShortArray, n: Int, d: Int, every: Int, off: Int): Float {
        var sum = 0
        var count = 0
        var y = maxOf(0, d)
        val end = minOf(n, n + d)
        while (y < end) {
            var i = y * COLS
            var j = (y - d) * COLS
            for (c in 0 until COLS) {
                val p = b[i++].toInt()
                val q = a[j++].toInt()
                if (p >= 0 && q >= 0) { sum += minOf(abs(p - q - off), 40); count++ }
            }
            y += every
        }
        return if (count * every < n * COLS / 6) Float.MAX_VALUE else sum.toFloat() / count
    }

    private fun shift(a: ShortArray, b: ShortArray): Int {
        var sum = 0L
        var count = 0
        for (i in a.indices) if (a[i] >= 0 && b[i] >= 0) { sum += b[i] - a[i]; count++ }
        return if (count == 0) 0 else (sum.toDouble() / count).roundToInt()
    }

    private companion object {
        const val COLS = 12
        const val R = 4
        const val STILL = 1.2f
        const val CLEARLY = .8f
        const val LOST = 15f
    }
}
