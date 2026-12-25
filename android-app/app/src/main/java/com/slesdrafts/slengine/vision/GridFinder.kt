package com.slesdrafts.slengine.vision

import com.slesdrafts.slengine.vision.core.DraftAreas
import com.slesdrafts.slengine.vision.core.NormRect
import java.util.Base64
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt
import org.json.JSONObject

/**
 * Finds given brawlers in the game's selection grid by the face part of their portraits (`grid-ref.json`).
 * Darkened cells (level too low, not owned) are left out: the player cannot pick them.
 * A place only counts if the wanted brawler fits it clearly better than every other one: no mark beats a wrong one.
 */
class GridFinder(json: String) {
    class Found(val key: String, val cell: NormRect, val score: Float)

    private class Portrait(val full: FloatArray, correction: Float) {
        val contrast = normalize(full) / correction
    }
    private class Ref(val key: String, val plain: Portrait, val cropped: Portrait, val rough: FloatArray,
                      val dx: Double, val dy: Double, val scale: Double) {
        fun portrait(ribbon: Boolean) = if (ribbon) cropped else plain
    }
    private class Spot(val x: Double, val y: Double, val size: Double, val score: Float)

    private val refs: List<Ref>
    /** Portrait width of the last hit, in units of the draft grid. */
    private var unit = 0.0
    private var turn = 0

    init {
        val o = JSONObject(json)
        require(o.getInt("w") == W && o.getInt("h") == H)
        val list = o.getJSONArray("p")
        refs = (0 until list.length()).map { i ->
            val r = list.getJSONObject(i)
            val raw = Base64.getDecoder().decode(r.getString("v"))
            val full = FloatArray(W * H * 3) { (raw[it].toInt() and 0xFF).toFloat() }
            val correction = r.getDouble("c").toFloat()
            val rough = FloatArray(RW * RH * 3)
            for (y in 0 until ABOVE_LABEL) for (x in 0 until W) for (c in 0..2)
                rough[((y / 3) * RW + x / 3) * 3 + c] += full[(y * W + x) * 3 + c]
            normalize(rough)
            val cropped = Portrait(full.copyOf(W * ABOVE_LABEL * 3), correction)
            Ref(r.getString("k"), Portrait(full, correction), cropped, rough, r.getDouble("x"), r.getDouble("y"), r.getDouble("s"))
        }
    }

    /** The part of the picture in which the grid scrolls, below the name of the mode. */
    fun grid(areas: DraftAreas, w: Int, h: Int): NormRect? {
        val p0 = areas.picks.firstOrNull()?.firstOrNull() ?: return null
        val k = p0.width * w / 208.0
        val x = (p0.x + (LEFT - 16) * k / w).coerceIn(0.0, 1.0)
        val y = (p0.y + (HEAD - 156) * k / h).coerceIn(0.0, 1.0)
        return NormRect(x, y, 1 - x, 1 - y)
    }

    private var previous = IntArray(0)
    private var previousArea: NormRect? = null
    private var previousCovered = emptyList<NormRect>()
    private var previousResult: List<Found>? = null
    private var emptyScans = 0
    private var sums = emptyArray<IntArray>()
    private var coarse = FloatArray(0)
    private val face = FloatArray(W * H * 3)
    private val upper = FloatArray(W * ABOVE_LABEL * 3)

    /** [by] and [dx]: vertical and horizontal scroll since the last call, in capture pixels. */
    fun find(f: ArgbFrameBuffer, areas: DraftAreas, keys: Collection<String>, covered: List<NormRect>, by: Int = 0, dx: Int = 0): List<Found> {
        val p0 = areas.picks.firstOrNull()?.firstOrNull() ?: return emptyList()
        if (keys.isEmpty() || f.width < 64 || f.height < 64) return emptyList()
        // The draft grid: 2000 units wide, the first portrait at 16/156 and 208 wide.
        val k = p0.width * f.width / 208.0
        val left = (p0.x * f.width + (LEFT - 16) * k).roundToInt().coerceIn(0, f.width - 1)
        val top = (p0.y * f.height + (TOP - 156) * k).roundToInt().coerceIn(0, f.height - 1)
        val area = Area(f, left, top)
        if (area.w < 60 || area.h < 40) return emptyList()
        val sameLayout = p0 == previousArea && previousWidth == f.width && previousHeight == f.height
        if (!sameLayout) {
            unit = 0.0
            turn = 0
            at.clear()
            previousWidth = f.width
            previousHeight = f.height
            previousArea = p0
        }
        val requested = keys.toSet()
        val changed = !sameLayout || requested != asked || covered != previousCovered || by != 0 || dx != 0
        val identical = !changed && (previousResult != null || emptyScans > 0) && area.unchanged()
        if (identical) {
            previousResult?.let { return it }
        } else emptyScans = 0
        previousResult = null
        val wanted = refs.filter { it.key in requested }
        if (wanted.isEmpty()) return emptyList()
        val knownSize = unit > 0
        area.prepare()

        val sizes = if (unit > 0) listOf(unit) else listOf(SIZES[turn % SIZES.size], SIZES[(turn + 1) % SIZES.size]).also { turn += 2 }
        val best = HashMap<String, Pair<Ref, Spot>>()
        if (knownSize) for (ref in wanted) {
            val old = at[ref] ?: continue
            val x = old.x + dx
            val y = old.y + by
            val v = area.sample(x, y, old.size) ?: continue
            val score = dot(ref.portrait(v === upper).full, v)
            if (score >= SURE) best[ref.key] = ref to Spot(x, y, old.size, score)
        }
        val rest = wanted.filter { it.key !in best }
        val search = changed || !knownSize || skipped || rest.any { it in at }
        asked = requested
        previousCovered = covered.toList()
        if (rest.isNotEmpty() && search) for (s in sizes) for ((ref, spot) in area.search(rest, s * k)) {
            val fine = area.refine(ref, spot)
            if (fine.score > (best[ref.key]?.second?.score ?: 0f)) best[ref.key] = ref to fine
        }
        skipped = !search
        at.clear()
        val out = best.values.mapNotNull { (ref, s) ->
            if (s.score < SURE) return@mapNotNull null
            val v = area.sample(s.x, s.y, s.size) ?: return@mapNotNull null
            val ribbon = v === upper
            if (area.contrast < ref.portrait(ribbon).contrast * DARK) return@mapNotNull null
            if (refs.any { it.key != ref.key && dot(it.portrait(ribbon).full, v) > s.score - MARGIN }) return@mapNotNull null
            val cell = NormRect((left + s.x - ref.dx * s.size) / f.width, (top + s.y - ref.dy * s.size) / f.height, s.size / ref.scale * CELL_W / f.width, s.size / ref.scale * CELL_H / f.height)
            if (covered.any { it.x < cell.x + cell.width && cell.x < it.x + it.width && it.y < cell.y + cell.height && cell.y < it.y + it.height }) return@mapNotNull null
            at[ref] = s
            Found(ref.key, cell, s.score)
        }
        // Lost for a while (another device format, a new layout): look at all sizes again.
        if (out.isNotEmpty()) { unit = best.values.maxBy { it.second.score }.let { (r, s) -> s.size / r.scale } / k; missed = 0 } else if (++missed > 12) { unit = 0.0; missed = 0 }
        // Empty grids need all the size pairs before a negative result can be reused.
        if (out.isEmpty() && !knownSize) {
            if (!identical) area.remember()
            if (++emptyScans * 2 >= SIZES.size) previousResult = out
        } else {
            emptyScans = 0
            if (out.size == requested.size || (knownSize && search && out.isNotEmpty())) {
                area.remember()
                previousResult = out
            }
        }
        return out
    }

    private var previousWidth = 0
    private var previousHeight = 0
    private var missed = 0
    private var skipped = true
    private var asked = emptySet<String>()
    private val at = HashMap<Ref, Spot>()

    /** The right part of the picture with running sums, so that the average of any box costs the same. */
    private inner class Area(private val f: ArgbFrameBuffer, private val left: Int, private val top: Int) {
        val w = f.width - left
        val h = f.height - top
        /** Of the last [sample]. */
        var contrast = 0f
            private set
        fun unchanged(): Boolean {
            for (y in 0 until h) {
                val src = (top + y) * f.width + left
                val dst = y * w
                for (x in 0 until w) if (previous[dst + x] != f.pixels[src + x]) return false
            }
            return true
        }

        fun remember() {
            if (previous.size != w * h) previous = IntArray(w * h)
            for (y in 0 until h) System.arraycopy(f.pixels, (top + y) * f.width + left, previous, y * w, w)
        }

        fun prepare() {
            val length = (w + 1) * (h + 1)
            if (sums.isEmpty() || sums[0].size != length) sums = Array(3) { IntArray(length) }
            else for (s in sums) s.fill(0, 0, w + 1)
            for (y in 0 until h) {
                var r = 0; var g = 0; var b = 0
                val up = y * (w + 1)
                val at = up + w + 1
                sums[0][at] = 0; sums[1][at] = 0; sums[2][at] = 0
                for (x in 0 until w) {
                    val p = f.pixels[(top + y) * f.width + left + x]
                    r += (p shr 16) and 0xFF; g += (p shr 8) and 0xFF; b += p and 0xFF
                    sums[0][at + x + 1] = sums[0][up + x + 1] + r
                    sums[1][at + x + 1] = sums[1][up + x + 1] + g
                    sums[2][at + x + 1] = sums[2][up + x + 1] + b
                }
            }
        }

        private fun box(c: Int, x0: Int, y0: Int, x1: Int, y1: Int): Float {
            val s = sums[c]
            val n = w + 1
            return (s[y1 * n + x1] - s[y0 * n + x1] - s[y1 * n + x0] + s[y0 * n + x0]).toFloat() / ((x1 - x0) * (y1 - y0))
        }

        // Sample the coloured ends of the band or the left edge of the rank badge, away from the text.
        private fun ribbon(x: Double, y: Double, size: Double): Boolean {
            val row = (y + size * .875).roundToInt()
            val start = (x + size * .08).roundToInt()
            val end = (x + size * 1.30).roundToInt()
            if (row !in 0 until h || start < 0 || end >= w) return false
            val offset = (top + row) * f.width + left
            fun turquoise(pixel: Int) = (pixel shr 16 and 255) < 65 && (pixel shr 8 and 255) > 150 && (pixel and 255) > 130
            val badge = x.roundToInt().coerceAtLeast(0)
            if (turquoise(f.pixels[offset + badge])) {
                val right = (x + .20 * size).roundToInt()
                val low = offset + (size * .10).roundToInt() * f.width
                if (low + right < f.width * (top + h) && turquoise(f.pixels[offset + right]) &&
                    turquoise(f.pixels[low + badge]) && turquoise(f.pixels[low + right])) return true
            }
            fun band(pixel: Int): Int {
                val r = pixel shr 16 and 255
                val g = pixel shr 8 and 255
                val b = pixel and 255
                return when {
                    b > 90 -> 0
                    r >= 194 && g in 50..132 -> 1
                    g >= 192 && r >= 138 -> 2
                    else -> 0
                }
            }
            val color = band(f.pixels[offset + start])
            return color != 0 && color == band(f.pixels[offset + end])
        }

        /** The two best places of every brawler, on every fourth pixel and with rough pictures. */
        fun search(wanted: List<Ref>, size: Double): List<Pair<Ref, Spot>> {
            val bw = max(2, (size * FACE_W / RW).roundToInt())
            val bh = max(2, (size * FACE_H / (H / 3)).roundToInt())
            val gw = (w - bw) / GAP
            val gh = (h - bh) / GAP
            val ox = IntArray(RW) { (it * size * FACE_W / RW / GAP).roundToInt() }
            val oy = IntArray(H / 3) { (it * size * FACE_H / (H / 3) / GAP).roundToInt() }
            val nx = gw - ox.last()
            val ny = gh - oy.last()
            if (nx <= 0 || ny <= 0) return emptyList()
            if (coarse.size < gw * gh * 3) coarse = FloatArray(gw * gh * 3)
            val g = coarse
            for (y in 0 until gh) for (x in 0 until gw) for (c in 0..2) g[(y * gw + x) * 3 + c] = box(c, x * GAP, y * GAP, x * GAP + bw, y * GAP + bh)
            val at = IntArray(RW * RH) { (oy[it / RW] * gw + ox[it % RW]) * 3 }
            val v = FloatArray(at.size * 3)
            val first = arrayOfNulls<Spot>(wanted.size)
            val second = arrayOfNulls<Spot>(wanted.size)
            for (y in 0 until ny step STEP) for (x in 0 until nx step STEP) {
                val base = (y * gw + x) * 3
                val px = x * GAP - size * FACE_X
                val py = y * GAP - size * FACE_Y
                val count = at.size
                // Rough references already have zero mean. Only the length of the centred patch is needed.
                var sr = 0f; var sg = 0f; var sb = 0f; var sumSq = 0f
                for (i in 0 until count) {
                    val j = base + at[i]
                    val r = g[j]; val green = g[j + 1]; val b = g[j + 2]
                    v[i * 3] = r; v[i * 3 + 1] = green; v[i * 3 + 2] = b
                    sr += r; sg += green; sb += b
                    sumSq += r * r + green * green + b * b
                }
                val variance = sumSq - (sr * sr + sg * sg + sb * sb) / count
                if (variance < count * 30f) continue
                val invLength = 1f / sqrt(variance)
                for (i in wanted.indices) {
                    val s = dot(wanted[i].rough, v) * invLength
                    val a = first[i]
                    if (s < ROUGH || (second[i] != null && s <= second[i]!!.score)) continue
                    val spot = Spot(px, py, size, s)
                    val near = a != null && abs(a.x - px) + abs(a.y - py) < size * 0.3
                    if (a == null || s > a.score) { if (!near) second[i] = a; first[i] = spot } else if (!near) second[i] = spot
                }
            }
            return wanted.indices.flatMap { i -> listOfNotNull(first[i], second[i]).map { wanted[i] to it } }
        }

        fun refine(ref: Ref, s: Spot): Spot {
            var best = Spot(s.x, s.y, s.size, 0f)
            fun look(x: Double, y: Double, size: Double) {
                val v = sample(x, y, size) ?: return
                val d = dot(ref.portrait(v === upper).full, v)
                if (d > best.score) best = Spot(x, y, size, d)
            }
            for (scale in listOf(0.96, 1.0, 1.04)) for (dy in -3..3 step 3) for (dx in -3..3 step 3) look(s.x + dx, s.y + dy, s.size * scale)
            repeat(2) {
                val c = best
                for (scale in listOf(0.98, 1.0, 1.02)) for (dy in -1..1) for (dx in -1..1) look(c.x + dx, c.y + dy, c.size * scale)
            }
            return best
        }

        /** The face part of a portrait of this [size] at x/y, as a comparable picture. */
        fun sample(x: Double, y: Double, size: Double): FloatArray? {
            val x0 = x + size * FACE_X
            val y0 = y + size * FACE_Y
            val sw = size * FACE_W / W
            val sh = size * FACE_H / H
            if (x0 < 0 || y0 < 0 || x0 + size * FACE_W > w - 1 || y0 + size * FACE_H > h - 1) return null
            val v = if (ribbon(x, y, size)) upper else face
            for (j in 0 until v.size / (W * 3)) for (i in 0 until W) {
                val a = (x0 + i * sw).roundToInt()
                val b = (y0 + j * sh).roundToInt()
                val a1 = max(a + 1, (x0 + (i + 1) * sw).roundToInt()).coerceAtMost(w)
                val b1 = max(b + 1, (y0 + (j + 1) * sh).roundToInt()).coerceAtMost(h)
                for (c in 0..2) v[(j * W + i) * 3 + c] = box(c, min(a, a1 - 1), min(b, b1 - 1), a1, b1)
            }
            contrast = normalize(v)
            return if (contrast > 0f) v else null
        }
    }

    private companion object {
        const val W = 24
        const val H = 22
        const val ABOVE_LABEL = 12
        const val RW = 8
        const val RH = ABOVE_LABEL / 3
        // The part of a portrait that is free of the level, "MAX" and the gadgets.
        const val FACE_X = 0.06
        const val FACE_Y = 0.30
        const val FACE_W = 0.64
        const val FACE_H = 0.62
        const val CELL_W = 1.386
        const val CELL_H = 0.947
        const val LEFT = 760
        const val TOP = 90
        const val HEAD = 125
        /** Raster of the averages, and how many of its steps lie between two places of the first look; [Area.refine] finds the exact one. */
        const val GAP = 2
        const val STEP = 2
        val SIZES = listOf(132.0, 124.0, 116.0, 140.0, 108.0, 148.0)
        const val ROUGH = 0.5f
        const val SURE = 0.8f
        const val MARGIN = 0.08f
        // Ban phase about 0.77, darkened about 0.37.
        const val DARK = 0.55f

        /** Takes the mean of every colour away and scales to length 1; returns the length before, 0 for an even area. */
        fun normalize(v: FloatArray): Float {
            val n = v.size / 3
            var sum = 0f
            for (c in 0..2) {
                var m = 0f
                var i = c
                while (i < v.size) { m += v[i]; i += 3 }
                m /= n
                i = c
                while (i < v.size) { v[i] -= m; sum += v[i] * v[i]; i += 3 }
            }
            if (sum < n * 30f) return 0f
            val f = 1f / sqrt(sum)
            for (i in v.indices) v[i] *= f
            return 1f / f
        }

        fun dot(a: FloatArray, b: FloatArray): Float {
            var s = 0f
            for (i in a.indices) s += a[i] * b[i]
            return s
        }
    }
}
