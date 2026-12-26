package com.slesdrafts.slengine.vision

import com.slesdrafts.slengine.vision.core.NormRect
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * How far the grid was scrolled since the last picture, from a few columns of brightness. Far cheaper than finding the
 * brawlers again, so it runs on every picture and the marks can follow the grid. One thread only.
 */
class GridScroll {
    /** 0..255 of a pixel. */
    fun interface Luma { fun at(x: Int, y: Int): Int }

    /** Sum of all steps, in pixels; positive = the grid moved down. */
    var total = 0
        private set
    /** Changes whenever the grid was lost: places from before are worth nothing then. */
    var epoch = 0
        private set
    private var last = ShortArray(0)
    private var now = ShortArray(0)
    private var lastRough = ShortArray(0)
    private var rough = ShortArray(0)
    private var rows = 0
    private var had = false

    /** False while the light of the last [pause] has not reached the pictures yet. */
    var settled = true
        private set

    fun reset() { had = false; settled = true; epoch++ }

    /** The light over the grid changes, the grid is still the same: waits for the picture that looks like the last one again. */
    fun pause() { if (had) settled = false }

    /** The light never came as expected: starts over with the next picture, the grid counts as the same. */
    fun stopWaiting() { if (!settled) { settled = true; had = false } }

    /** [area]: the grid, [covered]: our own windows, which do not scroll. All as shares of the picture. */
    fun next(w: Int, h: Int, area: NormRect, covered: List<NormRect>, luma: Luma): Int {
        val x0 = (area.x * w).roundToInt()
        val y0 = (area.y * h).roundToInt()
        val n = ((area.y + area.height).coerceAtMost(1.0) * h).toInt() - y0
        val step = ((area.x + area.width).coerceAtMost(1.0) * w - x0) / COLS
        if (n < 80 || step < 1) { reset(); return 0 }
        if (n != rows) { rows = n; last = ShortArray(n * COLS); now = ShortArray(n * COLS); lastRough = ShortArray(n / R * COLS); rough = ShortArray(n / R * COLS); had = false }
        for (c in 0 until COLS) {
            val x = (x0 + (c + .5) * step).toInt()
            for (y in 0 until n) now[y * COLS + c] = luma.at(x, y + y0).toShort()
            for (r in covered) if (x >= r.x * w - 2 && x <= (r.x + r.width) * w + 2) {
                for (y in ((r.y * h).toInt() - 2 - y0).coerceAtLeast(0)..(((r.y + r.height) * h).toInt() + 2 - y0).coerceAtMost(n - 1)) now[y * COLS + c] = -1
            }
            for (y in 0 until n / R) {
                var s = 0
                for (i in 0 until R) { val v = now[(y * R + i) * COLS + c]; if (v < 0) { s = -1; break }; s += v }
                rough[y * COLS + c] = if (s < 0) -1 else (s / R).toShort()
            }
        }
        var by = 0
        if (had) {
            // The dark layer is not quite black: brought back, the picture is a little lighter all over.
            val off = if (settled) 0 else shift(last, now)
            val still = cost(last, now, n, 0, 1, off)
            if (still > STILL) {
                val m = n / R
                var best = 0
                var low = Float.MAX_VALUE
                for (d in -(m * 2 / 5)..(m * 2 / 5)) cost(lastRough, rough, m, d, 1, off).let { if (it < low) { low = it; best = d } }
                var fine = Float.MAX_VALUE
                for (d in best * R - R..best * R + R) cost(last, now, n, d, 2, off).let { if (it < fine) { fine = it; by = d } }
                if (fine > still * CLEARLY) { by = 0; fine = still }
                if (fine > LOST) {
                    // Still the old light: a slow device needs longer. The picture from before stays the one to compare with.
                    if (!settled) return 0
                    by = 0; epoch++
                }
            }
            settled = true
        }
        total += by
        had = true
        last = now.also { now = last }
        lastRough = rough.also { rough = lastRough }
        return by
    }

    /** Mean difference if [b] is [a] moved down by [d]. Cut off, so that the marks and other things that stand still weigh little. */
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
        const val COLS = 40
        const val R = 4
        const val STILL = 1.2f
        const val CLEARLY = .8f
        const val LOST = 15f
    }
}
