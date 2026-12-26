package com.slesdrafts.slengine.vision.core

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * A map name as a picture of the whole word, for scripts we have no game font for (Arabic, Korean, Chinese): cut to its ink and
 * compared as one image. Unlike [SoftText] nothing depends on where a "line" starts: dots and low strokes belong to the word.
 */
class NamePicture internal constructor(private val w: Int, private val h: Int, private val d: FloatArray) {
    private val small: FloatArray
    private val sw = max(1, (w * H.toDouble() / h).roundToInt())

    init {
        // The size everything is compared in, with a border to shift the reference on.
        val inner = scaled(sw, H)
        val pw = sw + 2 * PAD
        val padded = FloatArray(pw * (H + 2 * PAD))
        val soft = blur(inner, sw, H)
        for (y in 0 until H) for (x in 0 until sw) padded[(y + PAD) * pw + x + PAD] = soft[y * sw + x]
        small = padded
    }

    /** 0…1, 1 = the same word. Sizes may differ by a pixel or so in each direction. */
    fun similarity(ref: NamePicture): Double {
        val ratio = (ref.w.toDouble() / ref.h) / (w.toDouble() / h)
        if (ratio < 0.8 || ratio > 1.25) return 0.0
        var best = fit(ref, sw, H)
        // Other names stay far below this; only a likely one is worth the exact look.
        if (best > 0.45) for (dh in -1..1) for (dw in -1..2) if (dh != 0 || dw != 0) best = max(best, fit(ref, sw + dw, H + dh))
        return max(0.0, best * (1 - 0.5 * abs(ln(ratio))))
    }

    private fun fit(ref: NamePicture, tw: Int, th: Int): Double {
        if (tw < 4) return 0.0
        val t = blur(ref.scaled(tw, th), tw, th)
        val n = t.size
        val mean = t.sum() / n
        var tt = 0.0
        for (i in t.indices) { t[i] -= mean; tt += t[i] * t[i] }
        val pw = sw + 2 * PAD; val ph = H + 2 * PAD
        var best = 0.0
        for (oy in 0..ph - th) for (ox in 0..pw - tw) {
            var s = 0.0; var q = 0.0; var c = 0.0
            for (y in 0 until th) {
                var i = (y + oy) * pw + ox; var j = y * tw
                repeat(tw) { val a = small[i++]; s += a; q += a * a; c += a * t[j++] }
            }
            val v = q - s * s / n
            if (v > 1e-6 && tt > 1e-6) best = max(best, c / sqrt(v * tt))
        }
        return best
    }

    private fun scaled(tw: Int, th: Int): FloatArray {
        val across = weights(w, tw); val down = weights(h, th)
        val mid = FloatArray(tw * h)
        for (y in 0 until h) for (x in 0 until tw) { var s = 0f; val (from, f) = across[x]; for (i in f.indices) s += d[y * w + from + i] * f[i]; mid[y * tw + x] = s }
        val out = FloatArray(tw * th)
        for (y in 0 until th) { val (from, f) = down[y]; for (i in f.indices) for (x in 0 until tw) out[y * tw + x] += mid[(from + i) * tw + x] * f[i] }
        return out
    }

    companion object {
        private const val H = 20
        private const val PAD = 2

        /** Smaller: mean of the covered pixels. Larger: between the two nearest. */
        private fun weights(from: Int, to: Int): Array<Pair<Int, FloatArray>> {
            val k = from.toDouble() / to
            val reach = max(1.0, k)
            return Array(to) { i ->
                val c = (i + 0.5) * k
                val a = max(0, (c - reach).toInt()); val b = min(from - 1, (c + reach).toInt())
                val f = FloatArray(b - a + 1) { j ->
                    val x = a + j
                    if (k > 1) max(0.0, min(x + 1.0, c + k / 2) - max(x.toDouble(), c - k / 2)).toFloat() else max(0.0, 1 - abs(x + 0.5 - c)).toFloat()
                }
                val sum = f.sum()
                if (sum > 0) for (j in f.indices) f[j] /= sum
                a to f
            }
        }

        private fun blur(m: FloatArray, w: Int, h: Int) = FloatArray(m.size) { i ->
            val y = i / w; val x = i % w
            var s = 0f
            for (yy in max(0, y - 1)..min(h - 1, y + 1)) for (xx in max(0, x - 1)..min(w - 1, x + 1)) s += m[yy * w + xx]
            s / 9
        }

        /** Cuts the first piece of text (with all its dots) out of a soft mask. */
        internal fun fromMask(m: FloatArray, w: Int, h: Int): NamePicture? {
            var a = -1; var e = -1
            for (x in 0 until w) {
                var c = 0f
                for (y in 0 until h) c = max(c, m[y * w + x])
                if (c <= INK) continue
                if (a >= 0 && x - e > h * 0.62) { if (e - a > h) break; a = x }
                if (a < 0) a = x
                e = x
            }
            if (a < 0) return null
            val rows = (0 until h).filter { y -> (a..e).any { m[y * w + it] > INK } }
            val y0 = rows.first(); val ch = rows.last() - y0 + 1; val cw = e - a + 1
            if (ch < 6 || cw < ch) return null
            return NamePicture(cw, ch, FloatArray(cw * ch) { m[(it / cw + y0) * w + a + it % cw] })
        }

        private const val INK = 0.4f

        /** "width:" and one hex digit per pixel, row by row (`map-bilder.json`). */
        fun parse(text: String): NamePicture? {
            val w = text.substringBefore(':').toIntOrNull() ?: return null
            val px = text.substringAfter(':')
            if (w < 4 || px.length < w * 4 || px.length % w != 0) return null
            return NamePicture(w, px.length / w, FloatArray(px.length) { Character.digit(px[it], 16) / 15f })
        }
    }
}
