package com.slesdrafts.slengine.vision.core

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Port of `maskeWeich` / `textAus` / `namenVergleich` (`live-kern.js`, website Build 867): one line of white game
 * text as a soft mask (0…1 per pixel, [H] rows). Small and blurred text keeps its letter shapes that way.
 */
class SoftText private constructor(val w: Int, private val d: FloatArray) {
    /** Column vectors after a 3×3 blur, with their norms. */
    private val cols: Array<FloatArray>
    private val norms: FloatArray

    init {
        val blur = FloatArray(d.size)
        for (y in 0 until H) for (x in 0 until w) {
            var s = 0f; var n = 0
            for (yy in y - 1..y + 1) for (xx in x - 1..x + 1) {
                if (yy in 0 until H && xx in 0 until w) { s += d[yy * w + xx]; n++ }
            }
            blur[y * w + x] = s / n
        }
        cols = Array(w) { x -> FloatArray(H) { y -> blur[y * w + x] } }
        norms = FloatArray(w) { x -> var q = 0f; for (v in cols[x]) q += v * v; sqrt(q) }
    }

    /** Of a reference: the same text cut lower or higher, where a single capital or accent decides which line counts as the top. */
    var otherCuts: List<SoftText> = emptyList()
        private set

    /** The mask as bytes, for the iPhone app. */
    internal fun bytes() = ByteArray(d.size) { (d[it] * 255).roundToInt().coerceIn(0, 255).toByte() }

    private var makePicture: () -> NamePicture? = { null }

    /** The whole word as one picture (only of text on the screen), for names without a font. */
    val picture: NamePicture? by lazy { makePicture() }

    /** 0…1: columns may stretch a little (DTW); the total width counts too. */
    fun similarity(ref: SoftText): Double {
        val q = min(w, ref.w).toDouble() / max(w, ref.w)
        return if (q < 0.7) 0.3 * q else dtw(ref) * (0.7 + 0.3 * q)
    }

    private fun cost(i: Int, ref: SoftText, j: Int): Float {
        val a = norms[i]; val b = ref.norms[j]
        if (a < 0.05f && b < 0.05f) return 0f
        if (a < 0.05f || b < 0.05f) return 1f
        var s = 0f
        val u = cols[i]; val v = ref.cols[j]
        for (y in 0 until H) s += u[y] * v[y]
        return 1 - s / (a * b)
    }

    private fun dtw(ref: SoftText): Double {
        val n = w
        val m = ref.w
        var prev = FloatArray(m + 1) { INF }
        var cur = FloatArray(m + 1)
        prev[0] = 0f
        var best = INF
        for (i in 1..n) {
            cur[0] = i * EDGE
            for (j in 1..m) {
                cur[j] = cost(i - 1, ref, j - 1) + min(prev[j - 1], min(prev[j] + STEP, cur[j - 1] + STEP))
            }
            best = min(best, cur[m] + (n - i) * EDGE)
            val t = prev; prev = cur; cur = t
        }
        return 1.0 - best / m
    }

    companion object {
        const val H = 22
        private const val INF = 1e9f
        private const val EDGE = 0.35f
        private const val STEP = 0.15f

        /** White text on a colored box: brightness of the darkest color channel between background and white. */
        internal fun fromFrame(f: RgbaFrame, fx0: Double, fx1: Double, fy0: Double, fy1: Double): SoftText? {
            val x0 = max(0, DraftFrameAnalyzer.rnd(fx0)); val x1 = min(f.width, DraftFrameAnalyzer.rnd(fx1))
            val y0 = max(0, DraftFrameAnalyzer.rnd(fy0)); val y1 = min(f.height, DraftFrameAnalyzer.rnd(fy1))
            val w = x1 - x0; val h = y1 - y0
            if (w < 20 || h < 5) return null
            val m = FloatArray(w * h)
            for (y in 0 until h) for (x in 0 until w) {
                val j = ((y + y0) * f.width + x + x0) * 4
                m[y * w + x] = min(
                    f.pixels[j].toInt() and 0xFF, min(f.pixels[j + 1].toInt() and 0xFF, f.pixels[j + 2].toInt() and 0xFF),
                ).toFloat()
            }
            val l = m.sortedArray()
            val base = l[floor(l.size * 0.5).toInt()]
            val white = l[floor(l.size * 0.985).toInt()]
            if (white - base < 40) return null
            val u = base + (white - base) * 0.25f
            val o = base + (white - base) * 0.95f
            for (j in m.indices) m[j] = ((m[j] - u) / (o - u)).coerceIn(0f, 1f)
            fromAlpha(m, w, h)?.let { t -> t.makePicture = { NamePicture.fromMask(m, w, h) }; return t }
            // "开门营业" is all straight strokes: no line can be cut out, but the word is there. Similar to no written name.
            return NamePicture.fromMask(m, w, h)?.let { p -> SoftText(0, FloatArray(0)).also { it.makePicture = { p } } }
        }

        /** A name written by ourselves, with its [otherCuts]. */
        fun reference(m: FloatArray, w: Int, h: Int): SoftText? = fromAlpha(m, w, h)?.also { r ->
            r.otherCuts = listOf(0.06f, 0.2f).mapNotNull { fromAlpha(m, w, h, it) }.filter { it.w != r.w }.distinctBy { it.w }
        }

        /** Cuts the one text line out of an alpha image, scales it to [H] rows and shortens gaps to 2 columns. */
        fun fromAlpha(m: FloatArray, w: Int, h: Int, top: Float = 0.13f): SoftText? {
            var a = -1; var e = -1; var gap = 0
            for (x in 0 until w) {
                var c = 0f
                for (y in 0 until h) c = max(c, m[y * w + x])
                if (c > 0.45f) {
                    if (a >= 0 && gap > h * 0.62) {
                        if (e - a > h * 1.4) break
                        a = x
                    }
                    if (a < 0) a = x
                    e = x
                    gap = 0
                } else if (a >= 0) {
                    gap++
                }
            }
            if (a < 0 || e - a < 8) return null
            val row = FloatArray(h) { y -> var s = 0f; for (x in a..e) s += m[y * w + x]; s }
            val mx = row.max()
            val mid = row.indexOfFirst { it == mx }
            // One line only: rests of the box border or the line above do not count, descenders are always cut.
            var ya = mid; var yb = mid
            var free = 0
            var yy = mid - 1
            while (yy >= 0 && free < h * 0.09) { if (row[yy] >= mx * top) { ya = yy; free = 0 } else free++; yy-- }
            while (yb < h - 1 && row[yb + 1] >= mx * 0.3f) yb++
            val ch = yb - ya + 1
            if (ch < 4) return null
            val sk = H.toDouble() / ch
            val ow = max(8, DraftFrameAnalyzer.rnd((e - a + 1) * sk))
            fun v(x: Int, y: Int) = m[y.coerceIn(ya, yb) * w + x.coerceIn(a, e)]
            val f = max(1, ceil(1 / sk).toInt())
            val d = FloatArray(ow * H)
            val keep = ArrayList<Int>()
            var empty = 0
            for (x in 0 until ow) {
                var full = 0f
                for (y in 0 until H) {
                    var s = 0.0
                    for (k in 0 until f) for (q in 0 until f) {
                        val px = a + (x + (k + 0.5) / f) / sk - 0.5
                        val py = ya + (y + (q + 0.5) / f) / sk - 0.5
                        val xi = floor(px).toInt(); val yi = floor(py).toInt()
                        val tx = px - xi; val ty = py - yi
                        s += (v(xi, yi) * (1 - tx) + v(xi + 1, yi) * tx) * (1 - ty) +
                            (v(xi, yi + 1) * (1 - tx) + v(xi + 1, yi + 1) * tx) * ty
                    }
                    val r = (s / (f * f)).toFloat()
                    d[y * ow + x] = r
                    full = max(full, r)
                }
                if (full > 0.3f) { empty = 0; keep.add(x) } else if (++empty <= 2) keep.add(x)
            }
            val o = FloatArray(keep.size * H)
            keep.forEachIndexed { i, x -> for (y in 0 until H) o[y * keep.size + i] = d[y * ow + x] }
            return SoftText(keep.size, o)
        }
    }
}
