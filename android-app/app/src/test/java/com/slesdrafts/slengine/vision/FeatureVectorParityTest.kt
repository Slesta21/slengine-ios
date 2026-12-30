package com.slesdrafts.slengine.vision

import com.slesdrafts.slengine.vision.core.DraftFrameAnalyzer as CoreAnalyzer
import com.slesdrafts.slengine.vision.core.RgbaFrame
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Test

/** Against the exact pre-optimization descriptor, not looser tolerances or a new label. */
class FeatureVectorParityTest {
    @Test fun realAndClippedCropsKeepBothVectorsBitExact() {
        val random = Random(37)
        for (name in listOf(
            "ipad-pick-knockout-flaringphoenix.jpg", "phone-pick4-hotzone-parallelplays-hud.jpg",
            "phone-portrait-ban-bounty-hideout.jpg", "phone-wide-pick-brawlball-centerstage.jpg"
        )) {
            val f = TestAssets.liveFrame(name)
            val frame = RgbaFrame().also { it.copyFromArgb(f.pixels, f.width, f.height) }
            val bounds = mutableListOf(
                doubleArrayOf(-4.5, -3.5, 72.0, 54.0),
                doubleArrayOf(10.0, 10.0, 14.0, 11.0),
                doubleArrayOf(10.1, 10.0, 10.0, 9.9),
                doubleArrayOf(frame.width - 8.5, frame.height - 5.0, frame.width + 5.0, frame.height + 20.0)
            )
            repeat(40) {
                val x = random.nextDouble(-5.0, frame.width + 5.0)
                val y = random.nextDouble(-5.0, frame.height + 5.0)
                bounds += doubleArrayOf(x, y, x + random.nextDouble(-4.0, 240.0), y + random.nextDouble(-4.0, 240.0))
            }
            for ((i, rect) in bounds.withIndex()) {
                val (x0, y0, x1, y1) = rect
                assertArrayEquals("portrait $name crop $i", referencePortrait(frame, x0, y0, x1, y1),
                    CoreAnalyzer.extractFeatureVector(frame, x0, y0, x1, y1), 0f)
                assertArrayEquals("map text $name crop $i", referenceText(frame, x0, y0, x1, y1),
                    CoreAnalyzer.extractMapTextVector(frame, x0, y0, x1, y1), 0f)
            }
        }
    }

    private fun u(pixels: ByteArray, index: Int) = pixels[index].toInt() and 255

    // Test-only oracles: exact previous production sampling and floating-point normalization.
    private fun referencePortrait(frame: RgbaFrame, rawX0: Double, rawY0: Double, rawX1: Double, rawY1: Double): FloatArray {
        val g = 10
        val w = frame.width
        val h = frame.height
        val px = frame.pixels
        val x0 = max(0, CoreAnalyzer.rnd(rawX0)); val y0 = max(0, CoreAnalyzer.rnd(rawY0))
        val x1 = min(w, CoreAnalyzer.rnd(rawX1)); val y1 = min(h, CoreAnalyzer.rnd(rawY1))
        val v = FloatArray(g * g * 3)
        if (x1 <= x0 || y1 <= y0) return v
        val n = FloatArray(g * g)
        val st = max(1, (x1 - x0) / 60)
        val invW = g.toDouble() / (x1 - x0)
        val invH = g.toDouble() / (y1 - y0)
        var y = y0
        while (y < y1) {
            val cy = min(g - 1, ((y - y0) * invH).toInt())
            val rowBase = y * w
            val cyBase = cy * g
            var x = x0
            while (x < x1) {
                val cx = min(g - 1, ((x - x0) * invW).toInt())
                val c = cyBase + cx
                val c3 = c * 3
                val i = (rowBase + x) * 4
                v[c3] += u(px, i).toFloat()
                v[c3 + 1] += u(px, i + 1).toFloat()
                v[c3 + 2] += u(px, i + 2).toFloat()
                n[c] += 1f
                x += st
            }
            y += st
        }
        for (k in 0 until g * g) {
            val inv = 1f / (if (n[k] > 0) n[k] else 1f)
            val k3 = k * 3
            v[k3] *= inv; v[k3 + 1] *= inv; v[k3 + 2] *= inv
        }
        var m = 0f
        for (k in v.indices) m += v[k]
        m /= v.size
        var s = 0f
        for (k in v.indices) { val d = v[k] - m; v[k] = d; s += d * d }
        val norm = sqrt(s)
        if (norm > 0) { val inv = 1f / norm; for (k in v.indices) v[k] *= inv }
        return v
    }

    private fun referenceText(frame: RgbaFrame, rawX0: Double, rawY0: Double, rawX1: Double, rawY1: Double): FloatArray {
        val sgx = 80
        val sgy = 6
        val dim = sgx * sgy
        val w = frame.width
        val h = frame.height
        val px = frame.pixels
        val x0 = max(0, CoreAnalyzer.rnd(rawX0)); val y0 = max(0, CoreAnalyzer.rnd(rawY0))
        val x1 = min(w, CoreAnalyzer.rnd(rawX1)); val y1 = min(h, CoreAnalyzer.rnd(rawY1))
        if (x1 <= x0 + 4 || y1 <= y0 + 2) return FloatArray(dim)

        val st = max(1, (x1 - x0) / 160)
        val rv = ArrayList<Int>(); val gv = ArrayList<Int>(); val bv = ArrayList<Int>()
        var y = y0
        while (y < y1) {
            val rowBase = y * w
            var x = x0
            while (x < x1) {
                val i = (rowBase + x) * 4
                rv.add(u(px, i)); gv.add(u(px, i + 1)); bv.add(u(px, i + 2))
                x += st
            }
            y += st
        }
        if (rv.isEmpty()) return FloatArray(dim)
        val mid = rv.size / 2
        val mr = rv.sorted()[mid]
        val mg = gv.sorted()[mid]
        val mb = bv.sorted()[mid]
        val dists = FloatArray(rv.size)
        for (k in rv.indices) {
            val e0 = (rv[k] - mr).toFloat(); val e1 = (gv[k] - mg).toFloat(); val e2 = (bv[k] - mb).toFloat()
            dists[k] = e0 * e0 + e1 * e1 + e2 * e2
        }
        val sortedD = dists.sortedArray()
        val p90 = sortedD[min(sortedD.size - 1, (sortedD.size * 0.9).toInt())]
        val thr = max(300f, p90 * 0.7f)

        val m = FloatArray(dim)
        val n = FloatArray(dim)
        val invW = sgx.toDouble() / (x1 - x0)
        val invH = sgy.toDouble() / (y1 - y0)
        var idx = 0
        y = y0
        while (y < y1) {
            val cy = min(sgy - 1, ((y - y0) * invH).toInt())
            var x = x0
            while (x < x1) {
                val cx = min(sgx - 1, ((x - x0) * invW).toInt())
                val c = cy * sgx + cx
                n[c] += 1f
                if (dists[idx] > thr) m[c] += 1f
                idx++
                x += st
            }
            y += st
        }
        var mean = 0f
        for (i in 0 until dim) { if (n[i] > 0) m[i] /= n[i]; mean += m[i] }
        mean /= dim
        var normSq = 0f
        for (i in 0 until dim) { val d = m[i] - mean; m[i] = d; normSq += d * d }
        val norm = sqrt(normSq)
        if (norm > 0) { val inv = 1f / norm; for (i in 0 until dim) m[i] *= inv }
        return m
    }
}
