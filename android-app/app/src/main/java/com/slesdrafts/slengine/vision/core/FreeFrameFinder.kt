package com.slesdrafts.slengine.vision.core

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Port of `suchRectFrei` / `freiPruef` (`live-kern.js`, website Build 867) and `lvFreiSuchen` (`live-ui.js`).
 *
 * Finds the draft grid without fixed colors and without a fixed aspect ratio: it looks for the border "blue rows
 * above the red block" by color ratios only, then for the three red pick boxes below it in the red the image
 * really has. Scale and position come from the six vertical box edges, so night mode, dimmed or pale screens
 * and any device shape work alike.
 *
 * Android deviation: pixels under our own HUD (`hidden`) are treated as neutral, they never vote.
 */
internal object FreeFrameFinder {
    /** Grid x of the six vertical edges of the red pick boxes. */
    private val FELDER = doubleArrayOf(71.0, 246.0, 276.0, 464.0, 492.0, 667.0)

    /** Cross-check points: 1 = blue rows, 2 = red block. */
    private val PRUEF = arrayOf(
        intArrayOf(583, 729, 1), intArrayOf(470, 430, 1), intArrayOf(470, 640, 1), intArrayOf(600, 300, 1),
        intArrayOf(560, 520, 1), intArrayOf(520, 180, 1), intArrayOf(520, 395, 1), intArrayOf(540, 605, 1),
        intArrayOf(262, 1000, 2), intArrayOf(478, 1000, 2), intArrayOf(40, 900, 2), intArrayOf(262, 900, 2),
        intArrayOf(312, 1110, 2), intArrayOf(650, 1070, 2),
    )

    fun istBlau(r: Int, g: Int, b: Int) = b > 42 && b > 1.55 * g && b > 1.8 * r
    fun istRot(r: Int, g: Int, b: Int) = r > 32 && r > 2.1 * g && r > 2.1 * b

    /** Grid position in the coordinates of the searched image: `x0 + gridX * a`, `y0 + gridY * a`. */
    class Fund(val x: Double, val y: Double, val a: Double, val guete: Double, val teil: Boolean)

    private class Bild(val px: IntArray, val w: Int, val h: Int) {
        fun r(i: Int) = (px[i] shr 16) and 0xFF
        fun g(i: Int) = (px[i] shr 8) and 0xFF
        fun b(i: Int) = px[i] and 0xFF
        fun blau(i: Int) = istBlau(r(i), g(i), b(i))
        fun hellblau(i: Int) = b(i) > 60 && b(i) > 1.2 * g(i) && b(i) > 1.5 * r(i)
        fun rot(i: Int) = istRot(r(i), g(i), b(i))
    }

    /** Coarse search in the whole frame (≤ 900 px wide), then a sharp one in the left draft block. */
    fun find(frame: RgbaFrame, hidden: (Int, Int) -> Boolean): GameRect? {
        val w = frame.width.toDouble()
        val h = frame.height.toDouble()
        var r1 = crop(frame, 0.0, 0.0, w, h, 900.0, 1e6, false, hidden) ?: return null
        val x0 = max(0.0, r1.x - 60 * r1.a)
        val y0 = max(0.0, r1.y - 20 * r1.a)
        val b = min(w - x0, 900 * r1.a)
        val hh = min(h - y0, 1240 * r1.a)
        if (b > 200) {
            val r2 = crop(frame, x0, y0, b, hh, 760.0, 8e5, !r1.teil, hidden)
            if (r2 != null && abs(r2.a / r1.a - 1) < 0.04) r1 = r2
        }
        val gh = 1397 * r1.a
        return GameRect(r1.x, r1.y, 2000 * r1.a, gh, (h - r1.y) / gh < 0.93, false)
    }

    private fun crop(
        f: RgbaFrame, x: Double, y: Double, b: Double, h: Double,
        maxB: Double, maxPx: Double, ohneRest: Boolean, hidden: (Int, Int) -> Boolean,
    ): Fund? {
        // Slightly larger crops stay unscaled: shrinking by a few percent only blurs the edges unevenly.
        val k = min(1.0, min(maxB / b, sqrt(maxPx / (b * h)))).let { if (it > 0.8) 1.0 else it }
        val cw = max(8, (b * k).toInt())
        val ch = max(8, (h * k).toInt())
        val out = IntArray(cw * ch)
        val px = f.pixels
        val fx = b / cw
        val fy = h / ch
        for (oy in 0 until ch) {
            val ya = (y + oy * fy).toInt().coerceIn(0, f.height - 1)
            val yb = max(ya + 1, min(f.height, (y + (oy + 1) * fy).toInt()))
            for (ox in 0 until cw) {
                val xa = (x + ox * fx).toInt().coerceIn(0, f.width - 1)
                val xb = max(xa + 1, min(f.width, (x + (ox + 1) * fx).toInt()))
                if (hidden(xa, ya)) continue
                var r = 0; var g = 0; var bl = 0; var n = 0
                for (yy in ya until yb) {
                    var i = (yy * f.width + xa) * 4
                    for (xx in xa until xb) {
                        r += px[i].toInt() and 0xFF
                        g += px[i + 1].toInt() and 0xFF
                        bl += px[i + 2].toInt() and 0xFF
                        n++
                        i += 4
                    }
                }
                out[oy * cw + ox] = ((r / n) shl 16) or ((g / n) shl 8) or (bl / n)
            }
        }
        val im = Bild(out, cw, ch)
        // Android addition: the highlighted (active) third row is light blue and turns too grey for `istBlau` in
        // night mode. Only when the strict search finds nothing, the border may also start at light blue.
        val e = search(im, ohneRest, im::blau) ?: search(im, ohneRest, im::hellblau) ?: return null
        return Fund(x + e.x * fx, y + e.y * fy, e.a * fx, e.guete, e.teil)
    }

    private fun search(im: Bild, ohneRest: Boolean, blau: (Int) -> Boolean): Fund? {
        val w = im.w
        val h = im.h
        val stimmen = IntArray(h)
        val spX = ArrayList<Int>()
        val spY = ArrayList<Int>()
        for (x in 0 until w) {
            var bl = 0; var ende = -99; var rt = 0
            for (y in 0 until h) {
                val i = y * w + x
                if (blau(i)) {
                    bl++; rt = 0
                    if (bl >= 4) ende = y
                } else {
                    bl = 0
                    if (ende >= 0 && y - ende <= max(5.0, w * 0.03) + rt && im.rot(i)) {
                        if (++rt == 4) {
                            stimmen[y - 3]++
                            spX.add(x); spY.add(y - 3)
                            ende = -99; rt = 0
                        }
                    } else {
                        rt = 0
                    }
                }
            }
        }
        val kand = ArrayList<IntArray>()
        for (y in 1 until h - 1) {
            val s = stimmen[y - 1] + stimmen[y] + stimmen[y + 1]
            if (s >= max(14.0, w * 0.03)) kand.add(intArrayOf(s, y))
        }
        kand.sortByDescending { it[0] }
        val wahl = ArrayList<Int>()
        for (k in kand) if (wahl.size < 6 && wahl.none { abs(it - k[1]) < 4 }) wahl.add(k[1])
        val sp = IntArray(spX.size * 2) { if (it % 2 == 0) spX[it / 2] else spY[it / 2] }
        fun best(nurRechts: Int, gleichesRot: Boolean) =
            wahl.mapNotNull { pruef(im, sp, it, nurRechts, gleichesRot) }.maxByOrNull { it.guete }
        // `gleichesRot` (iOS 5cb40cf): in the ban phase the red-tinted brawler grid continues the border to the
        // right; then only border points in exactly the red of the block count.
        return best(0, false) ?: best(0, true) ?: if (ohneRest) null else best(3, false) ?: best(3, true)
    }

    private fun median(l: List<Double>): Double? = if (l.isEmpty()) null else l.sorted()[(l.size - 1) / 2]

    private class Gerade(val a: Double, val rest: Double, val m: DoubleArray)

    private fun gerade(m: DoubleArray): Gerade? {
        var sx = 0.0; var sy = 0.0; var sxx = 0.0; var sxy = 0.0
        for (i in 0 until 6) { sx += FELDER[i]; sy += m[i]; sxx += FELDER[i] * FELDER[i]; sxy += FELDER[i] * m[i] }
        val a = (6 * sxy - sx * sy) / (6 * sxx - sx * sx)
        if (!(a > 0)) return null
        val b = (sy - a * sx) / 6
        var r = 0.0
        for (i in 0 until 6) r += abs(m[i] - a * FELDER[i] - b)
        return Gerade(a, r / 6 / a, m)
    }

    /** Border points at [y0] whose red matches the leftmost ones (the block starts on the left; points are sorted by x). */
    private fun nurGleichesRot(im: Bild, alle: IntArray, y0: Int): IntArray? {
        val near = (alle.indices step 2).filter { abs(alle[it + 1] - y0) <= 2 && alle[it + 1] + 3 < im.h }
        if (near.size < 10) return null
        fun px(i: Int) = (alle[i + 1] + 3) * im.w + alle[i]
        val head = near.take(max(10, near.size / 4))
        val r0 = median(head.map { im.r(px(it)).toDouble() })!!
        val g0 = median(head.map { im.g(px(it)).toDouble() })!!
        val b0 = median(head.map { im.b(px(it)).toDouble() })!!
        val t = max(6.0, r0 * 0.1)
        val ok = near.filter { val j = px(it); abs(im.r(j) - r0) < t && abs(im.g(j) - g0) < t && abs(im.b(j) - b0) < t }
        return IntArray(ok.size * 2) { alle[ok[it / 2] + it % 2] }
    }

    /** [nurRechts] > 0: a portrait hides the border left of "VS", only the right third is visible. */
    private fun pruef(im: Bild, alle: IntArray, y0: Int, nurRechts: Int, gleichesRot: Boolean): Fund? {
        val w = im.w
        val h = im.h
        val sp = (if (gleichesRot) nurGleichesRot(im, alle, y0) else alle) ?: return null
        val xs = ArrayList<Int>()
        for (i in sp.indices step 2) if (abs(sp[i + 1] - y0) <= 2) xs.add(sp[i])
        if (xs.size < 10) return null
        // Connected range (the gap of "VS" is allowed).
        var bestN = -1; var xl = 0.0; var xr = 0.0
        var st = xs[0]; var v = xs[0]; var n = 1
        for (i in 1..xs.size) {
            if (i == xs.size || xs[i] - v > max(8.0, max((v - st) * 0.6, w * 0.06))) {
                if (n > bestN) { bestN = n; xl = st.toDouble(); xr = v.toDouble() }
                if (i < xs.size) { st = xs[i]; n = 0 }
            }
            if (i < xs.size) { v = xs[i]; n++ }
        }
        var br = xr - xl
        if (br < 24) return null
        val fr = ArrayList<Double>(); val fg = ArrayList<Double>(); val fb = ArrayList<Double>()
        for (i in sp.indices step 2) {
            if (abs(sp[i + 1] - y0) <= 2 && sp[i] >= xl && sp[i] <= xr && sp[i + 1] + 3 < h) {
                val j = (sp[i + 1] + 3) * w + sp[i]
                fr.add(im.r(j).toDouble()); fg.add(im.g(j).toDouble()); fb.add(im.b(j).toDouble())
            }
        }
        val rr = median(fr) ?: return null
        val gg = median(fg) ?: return null
        val bb = median(fb) ?: return null
        if (rr < 30) return null
        val tol = max(9.0, rr * 0.2)
        fun bg(x: Int, y: Int): Boolean {
            val i = y * w + x
            return abs(im.r(i) - rr) < tol && abs(im.g(i) - gg) < tol && abs(im.b(i) - bb) < tol
        }
        // A portrait often sits above the red block on the left, so the width is measured on the red itself.
        val ls = ArrayList<Double>(); val rs = ArrayList<Double>()
        for (d in intArrayOf(3, 5, 7, 9)) {
            val y = y0 + d
            if (y >= h) continue
            var l = xl; var r = xr; var aus = 0
            var x = xl.toInt()
            while (x >= 0 && aus < 4) { if (bg(x, y)) { l = x.toDouble(); aus = 0 } else aus++; x-- }
            aus = 0
            x = xr.toInt()
            while (x < w && aus < 4) { if (bg(x, y)) { r = x.toDouble(); aus = 0 } else aus++; x++ }
            ls.add(l); rs.add(r)
        }
        if (ls.isNotEmpty()) { xl = median(ls)!!; xr = median(rs)!!; br = xr - xl }
        if (nurRechts > 0) { br *= nurRechts; xl = xr - br }

        // xr − xl is 560…900 grid units: the red block ends at ~716, a notch margin may be added on the left.
        val sMin = br / 960
        val sMax = br / 520
        val fits = ArrayList<Gerade>()
        val yB = min(h - 1, DraftFrameAnalyzer.rnd(y0 + 250 * sMax))
        val sx0 = max(0, DraftFrameAnalyzer.rnd(xl - br * 0.15))
        val sx1 = min(w - 1, DraftFrameAnalyzer.rnd(xr + br * 0.06))
        for (y in DraftFrameAnalyzer.rnd(y0 + 55 * sMin)..yB) {
            val la = ArrayList<IntArray>()
            var drin = false; var s0 = 0; var lz = -99; var war = 0
            for (x in sx0..sx1) {
                if (bg(x, y)) {
                    war++
                    if (drin && x - lz > max(1.0, 9 * sMin)) { drin = false; la.add(intArrayOf(s0, lz + 1)) }
                } else {
                    if (!drin && war >= 2) { drin = true; s0 = x }
                    if (drin) lz = x
                    if (!drin) war = 0
                }
            }
            val ok = la.filter { val b = it[1] - it[0]; b > 140 * sMin && b < 215 * sMax }
            for (k in 0..ok.size - 3) {
                val m = doubleArrayOf(
                    ok[k][0].toDouble(), ok[k][1].toDouble(), ok[k + 1][0].toDouble(),
                    ok[k + 1][1].toDouble(), ok[k + 2][0].toDouble(), ok[k + 2][1].toDouble(),
                )
                val f = gerade(m)
                if (f != null && f.a >= sMin && f.a <= sMax && f.rest < 7) fits.add(f)
            }
        }
        if (fits.size < 3) return null
        fits.sortBy { it.rest }
        val gut = fits.take(max(3, ceil(fits.size * 0.5).toInt()))
        val am = median(gut.map { it.a })!!
        val nah = gut.filter { abs(it.a / am - 1) < 0.02 }
        if (nah.size < 3) return null
        val a = nah.sumOf { it.a } / nah.size
        val bx = median(nah.map { f -> (0 until 6).sumOf { f.m[it] - a * FELDER[it] } / 6 })!!

        // Vertical: top and bottom edge of each box at its left inner margin, plus the blue/red border.
        var ys = ArrayList<Double>()
        val ym = DraftFrameAnalyzer.rnd(y0 + 150 * a)
        for (gx in intArrayOf(71, 276, 492)) for (d in intArrayOf(10, 16)) {
            val x = DraftFrameAnalyzer.rnd(bx + (gx + d) * a)
            if (x < 0 || x >= w) continue
            var y = ym
            while (y < h - 1 && y < ym + 170 * a) {
                if (bg(x, y) && bg(x, y + 1)) { ys.add(y - 1022 * a); break }
                y++
            }
            y = min(ym, h - 1)
            while (y > 0 && y > ym - 170 * a) {
                if (bg(x, y) && bg(x, y - 1)) { ys.add(y + 1 - 850 * a); break }
                y--
            }
        }
        val yGrenze = y0 - 779 * a
        ys = ArrayList(ys.filter { abs(it - yGrenze) < 40 * a })
        val by = if (ys.size >= 3) median(ys)!! else yGrenze

        // Cross-check; covered points (finger, overlay) are allowed.
        var ok = 0; var ges = 0
        for (q in PRUEF) {
            val x = DraftFrameAnalyzer.rnd(bx + q[0] * a)
            val y = DraftFrameAnalyzer.rnd(by + q[1] * a)
            if (x < 0 || y < 0 || x >= w || y >= h) continue
            // Hidden pixels are pure black in the copy: not counted at all.
            if (im.px[y * w + x] == 0) continue
            ges++
            if (if (q[2] == 1) im.blau(y * w + x) else im.rot(y * w + x)) ok++
        }
        if (ges < 7 || ok < ges * 0.64) return null
        return Fund(bx, by, a, ok.toDouble() / ges + nah.size / 1000.0, nurRechts > 0)
    }
}

/**
 * Port of `farbNorm` / `farbAnwenden` (website Build 867). Red and blue of the draft panels, black and white are
 * always the same in the game. If the image differs (night mode, dimmed screen, pale colors), the 3×3 conversion
 * is solved from them and applied, so all color thresholds and reference vectors fit again.
 */
internal class ColorNormalizer private constructor(private val m: Array<DoubleArray>, private val s: DoubleArray) {
    fun apply(px: ByteArray, count: Int) {
        val o = DoubleArray(3)
        var i = 0
        while (i < count) {
            val r = (px[i].toInt() and 0xFF) - s[0]
            val g = (px[i + 1].toInt() and 0xFF) - s[1]
            val b = (px[i + 2].toInt() and 0xFF) - s[2]
            for (c in 0 until 3) o[c] = m[c][0] * r + m[c][1] * g + m[c][2] * b
            for (c in 0 until 3) px[i + c] = (o[c] + 0.5).toInt().coerceIn(0, 255).toByte()
            i += 4
        }
    }

    companion object {
        private val SOLL = arrayOf(
            doubleArrayOf(158.0, 12.0, 0.0), doubleArrayOf(20.0, 83.0, 253.0), doubleArrayOf(255.0, 255.0, 255.0),
        )

        fun measure(f: RgbaFrame, r: GameRect, hidden: (Int, Int) -> Boolean): ColorNormalizer? {
            val k = r.w / 2000
            val rot = ArrayList<IntArray>(); val blau = ArrayList<IntArray>(); val alle = ArrayList<IntArray>()
            fun at(gx: Int, gy: Int): IntArray? {
                val x = DraftFrameAnalyzer.rnd(r.x + gx * k)
                val y = DraftFrameAnalyzer.rnd(r.y + gy * k)
                if (x < 0 || y < 0 || x >= f.width || y >= f.height || hidden(x, y)) return null
                val i = (y * f.width + x) * 4
                return intArrayOf(f.pixels[i].toInt() and 0xFF, f.pixels[i + 1].toInt() and 0xFF, f.pixels[i + 2].toInt() and 0xFF)
            }
            fun istRot(c: IntArray) = FreeFrameFinder.istRot(c[0], c[1], c[2])
            for (y in 1040 until 1120 step 8) for (x in 20 until 660 step 16) at(x, y)?.let { if (istRot(it)) rot.add(it) }
            for (y in 800 until 845 step 8) for (x in 20 until 300 step 12) at(x, y)?.let { if (istRot(it)) rot.add(it) }
            for (z in intArrayOf(130, 344, 557)) for (y in z + 14 until z + 190 step 11) for (x in 280 until 620 step 12) {
                at(x, y)?.let { if (FreeFrameFinder.istBlau(it[0], it[1], it[2])) blau.add(it) }
            }
            for (y in 40 until 1000 step 6) for (x in 6 until 720 step 6) at(x, y)?.let { alle.add(it) }
            if (rot.size < 40 || blau.size < 40 || alle.size < 2000) return null
            blau.sortByDescending { it[2] }
            alle.sortBy { it[0] * 0.3 + it[1] * 0.59 + it[2] * 0.11 }
            fun mitte(l: List<IntArray>) = DoubleArray(3) { c -> l.map { it[c] }.sorted()[(l.size - 1) / 2].toDouble() }
            val black = mitte(alle.subList(0, ceil(alle.size * 0.02).toInt()))
            val ist = arrayOf(
                mitte(rot), mitte(blau.subList(0, ceil(blau.size * 0.6).toInt())),
                mitte(alle.subList(floor(alle.size * 0.994).toInt(), alle.size)),
            )
            var ab = max(black[0], max(black[1], black[2]))
            for (j in 0 until 3) for (c in 0 until 3) ab = max(ab, abs(ist[j][c] - SOLL[j][c]))
            if (ab < 26) return null
            // Solve M · (color − black) = target.
            val a = Array(3) { j -> DoubleArray(3) { c -> ist[j][c] - black[c] } }
            fun co(p: Int, q: Int, u: Int, v: Int) = a[p][u] * a[q][v] - a[p][v] * a[q][u]
            val d = a[0][0] * co(1, 2, 1, 2) - a[0][1] * co(1, 2, 0, 2) + a[0][2] * co(1, 2, 0, 1)
            if (abs(d) < 20000) return null
            val inv = arrayOf(
                doubleArrayOf(co(1, 2, 1, 2), -co(0, 2, 1, 2), co(0, 1, 1, 2)),
                doubleArrayOf(-co(1, 2, 0, 2), co(0, 2, 0, 2), -co(0, 1, 0, 2)),
                doubleArrayOf(co(1, 2, 0, 1), -co(0, 2, 0, 1), co(0, 1, 0, 1)),
            )
            val m = Array(3) { c -> DoubleArray(3) { i -> (0 until 3).sumOf { inv[i][it] * SOLL[it][c] } / d } }
            if (m.any { z -> z.any { !it.isFinite() || abs(it) > 7 } }) return null
            return ColorNormalizer(m, black)
        }
    }
}
