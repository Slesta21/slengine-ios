package com.slesdrafts.slengine.vision

import com.slesdrafts.slengine.vision.core.DraftAreas
import com.slesdrafts.slengine.vision.core.NormRect
import java.util.Base64
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt
import org.json.JSONObject

/**
 * Finds given brawlers in the game's selection grid by the face part of their portraits (`grid-ref.json`).
 * Darkened cells (level too low, not owned) are left out: the player cannot pick them.
 * A place only counts if the wanted brawler fits it clearly better than every other one: no mark beats a wrong one.
 */
class GridFinder(json: String, knownUnit: Double = 0.0) {
    class Found(val key: String, val cell: NormRect, val score: Float)

    private class Portrait(val full: FloatArray, correction: Float) {
        val contrast = normalize(full) / correction
        private var verified: FloatArray? = null

        fun matches(sample: FloatArray, score: Float, others: List<Ref>, cropped: Boolean): Boolean {
            if (verified?.contentEquals(sample) == true) return true
            for (ref in others) {
                val other = ref.portrait(cropped)
                if (other !== this && dot(other.full, sample) > score - MARGIN) return false
            }
            // Only reuse the competitor check for an identical face. Contrast is checked on every frame.
            val buffer = verified ?: FloatArray(sample.size).also { verified = it }
            sample.copyInto(buffer)
            return true
        }
    }
    private class Ref(val key: String, val plain: Portrait, val cropped: Portrait, val rough: FloatArray,
                      val dx: Double, val dy: Double, val scale: Double) {
        fun portrait(ribbon: Boolean) = if (ribbon) cropped else plain
    }
    private class Spot(val x: Double, val y: Double, val size: Double, val score: Float, val underMark: Boolean = false)

    private val refs: List<Ref>
    /** Portrait width of the last hit, in units of the draft grid. */
    var unit = if (knownUnit in SIZES.min() * .96..SIZES.max() * 1.04) knownUnit else 0.0
        private set
    /** False while [unit] comes from an earlier draft and was not seen again yet. */
    private var proven = false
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
        // In portrait the draft can be embedded between two black bars.
        val bottom = (p0.y + (1397 - 156) * k / h).coerceIn(y, 1.0)
        return NormRect(x, y, 1 - x, bottom - y)
    }

    /** The round blue button straddles the divider, but is absent on some layouts. */
    fun dividerButton(f: ArgbFrameBuffer, areas: DraftAreas): NormRect? {
        val grid = grid(areas, f.width, f.height) ?: return null
        val k = areas.picks.first().first().width * f.width / 208.0
        val cx = grid.x * f.width + 3 * k
        val cy = grid.y * f.height + 32 * k
        val radius = 32 * k
        if (radius < 4) return null
        var left = f.width; var right = -1
        var top = f.height; var bottom = -1
        var count = 0
        for (y in max(0, (cy - radius).roundToInt())..minOf(f.height - 1, (cy + radius).roundToInt())) {
            for (x in max(0, (cx - radius).roundToInt())..minOf(f.width - 1, (cx + radius).roundToInt())) {
                val p = f.pixels[y * f.width + x]
                if ((p and 255) < 160 || (p shr 8 and 255) < 125 || (p shr 16 and 255) > 130) continue
                left = minOf(left, x); right = max(right, x)
                top = minOf(top, y); bottom = max(bottom, y)
                count++
            }
        }
        if (count < radius * radius * .48 || right - left < radius * 1.3 || bottom - top < radius * 1.3) return null
        val r = 33 * k
        return NormRect(((left + right + 1) * .5 - r) / f.width, ((top + bottom + 1) * .5 - r) / f.height,
            2 * r / f.width, 2 * r / f.height)
    }

    private var previous = IntArray(0)
    private var previousArea: NormRect? = null
    private var previousCovered = emptyList<NormRect>()
    private var previousResult: List<Found>? = null
    private var emptyScans = 0
    private var edgeScans = 0
    private var sums = emptyArray<IntArray>()
    private var coarse = FloatArray(0)
    private val face = FloatArray(W * H * 3)
    private val upper = FloatArray(W * ABOVE_LABEL * 3)
    private val columns = IntArray(W + 1)

    /**
     * [by] and [dx]: vertical and horizontal scroll since the last call, in capture pixels.
     * [marks]: where our own marks lie in this picture; they cover the lower part of a face.
     */
    fun find(f: ArgbFrameBuffer, areas: DraftAreas, keys: Collection<String>, covered: List<NormRect>, by: Int = 0, dx: Int = 0,
             marks: Map<String, NormRect> = emptyMap()): List<Found> {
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
            if (previousArea != null) { unit = 0.0; proven = false }
            turn = 0
            at.clear()
            previousWidth = f.width
            previousHeight = f.height
            previousArea = p0
        }
        val requested = keys.toSet()
        val sameQuery = sameLayout && requested == asked && covered == previousCovered
        val moving = by != 0 || dx != 0
        val changed = !sameQuery || moving
        val identical = !changed && (previousResult != null || emptyScans > 0) && area.unchanged()
        if (identical) {
            previousResult?.let { return it }
        } else emptyScans = 0
        previousResult = null
        val wanted = refs.filter { it.key in requested }
        if (wanted.isEmpty()) return emptyList()
        val searchUnit = unit
        val knownSize = searchUnit > 0
        val sizes = if (unit > 0) listOf(unit) else listOf(SIZES[turn % SIZES.size], SIZES[(turn + 1) % SIZES.size]).also { turn += 2 }
        val best = HashMap<String, Pair<Ref, Spot>>()
        fun cellOf(ref: Ref, s: Spot) = NormRect((left + s.x - ref.dx * s.size) / f.width, (top + s.y - ref.dy * s.size) / f.height, s.size / ref.scale * CELL_W / f.width, s.size / ref.scale * CELL_H / f.height)
        /** Found here before and marked here since: the free upper part of the face is enough. */
        fun underMark(ref: Ref, s: Spot, v: FloatArray): Boolean {
            val mark = marks[ref.key] ?: return false
            val cell = cellOf(ref, s)
            if (abs(cell.x - mark.x) > mark.width * .08 || abs(cell.y - mark.y) > mark.height * .08) return false
            val score = dotTop(ref.plain.full, v)
            return score >= STILL_THERE && refs.none { it !== ref && dotTop(it.plain.full, v) > score }
        }
        if (knownSize) for (ref in wanted) {
            val old = at[ref] ?: continue
            val x = old.x + dx
            val y = old.y + by
            val v = area.sample(x, y, old.size) ?: continue
            val score = dot(ref.portrait(v === upper).full, v)
            val spot = Spot(x, y, old.size, score)
            if (score >= SURE && ref.portrait(v === upper).matches(v, score, refs, v === upper)) best[ref.key] = ref to spot
            else if (underMark(ref, spot, v)) best[ref.key] = ref to Spot(x, y, old.size, score, true)
        }
        val rest = wanted.filter { it.key !in best }
        val search = changed || !knownSize || skipped || rest.any { it in at }
        // Previously absent portraits can enter from the leading edge. Only trust that when all
        // tracked faces moved together; rescan fully on stopping, losing a face or every fourth step.
        val edgeOnly = sameQuery && moving && best.isNotEmpty() && best.size == at.size &&
            rest.isNotEmpty() && edgeScans < 3 && covered.none {
                (it.x + it.width) * f.width > left && (it.y + it.height) * f.height > top
            }
        edgeScans = if (edgeOnly) edgeScans + 1 else 0
        asked = requested
        previousCovered = covered.toList()
        if (rest.isNotEmpty() && search) {
            for (s in sizes) for ((ref, spot) in area.search(rest, s * k, if (edgeOnly) dx else 0, if (edgeOnly) by else 0)) {
                val fine = area.refine(ref, spot)
                if (fine.score > (best[ref.key]?.second?.score ?: 0f)) best[ref.key] = ref to fine
            }
        }
        skipped = !search || moving
        at.clear()
        val out = best.values.mapNotNull { (ref, s) ->
            if (s.score < SURE && !s.underMark) return@mapNotNull null
            val v = area.sample(s.x, s.y, s.size) ?: return@mapNotNull null
            val ribbon = v === upper
            val portrait = ref.portrait(ribbon)
            if (area.contrast < portrait.contrast * DARK ||
                !s.underMark && !portrait.matches(v, s.score, refs, ribbon)) return@mapNotNull null
            val cell = cellOf(ref, s)
            if (covered.any { it.x < cell.x + cell.width && cell.x < it.x + it.width && it.y < cell.y + cell.height && cell.y < it.y + it.height }) return@mapNotNull null
            at[ref] = s
            Found(ref.key, cell, s.score)
        }
        // Lost for a while (another device format, a new layout): look at all sizes again.
        if (out.isNotEmpty()) {
            unit = at.maxBy { it.value.score }.let { (r, s) -> s.size / r.scale } / k
            missed = 0
            proven = true
        } else if (++missed > (if (proven) 12 else 1)) {
            unit = 0.0
            missed = 0
            proven = false
        }
        // Empty grids need all the size pairs before a negative result can be reused.
        if (out.isEmpty() && !knownSize) {
            if (!identical) area.remember()
            if (++emptyScans * 2 >= SIZES.size) previousResult = out
        } else {
            emptyScans = 0
            // A stored size can be close enough for some faces. Retry the others at the refined size.
            val stableSize = knownSize && abs(unit - searchUnit) < searchUnit * .01
            if (!moving && (out.size == requested.size || (stableSize && search && out.isNotEmpty()))) {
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

        private var sumLeft = 0
        private var sumTop = 0
        private var sumRight = 0
        private var sumBottom = 0

        private fun prepare(x0: Int, y0: Int, x1: Int, y1: Int) {
            if (x0 >= sumLeft && y0 >= sumTop && x1 <= sumRight && y1 <= sumBottom) return
            sumLeft = x0; sumTop = y0; sumRight = x1; sumBottom = y1
            val length = (w + 1) * (h + 1)
            if (sums.isEmpty() || sums[0].size != length) sums = Array(3) { IntArray(length) }
            val start = y0 * (w + 1)
            for (s in sums) s.fill(0, start + x0, start + x1 + 1)
            for (y in y0 until y1) {
                var r = 0; var g = 0; var b = 0
                val up = y * (w + 1)
                val at = up + w + 1
                sums[0][at + x0] = 0; sums[1][at + x0] = 0; sums[2][at + x0] = 0
                for (x in x0 until x1) {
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
        fun search(wanted: List<Ref>, size: Double, dx: Int, dy: Int): List<Pair<Ref, Spot>> {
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
            // Leave room for a face just inside the header or divider and for refinement.
            val pad = (size * FACE_W / GAP).roundToInt() + STEP
            val x0 = if (dx < 0) max(0, nx + dx / GAP - pad) / STEP * STEP else 0
            val y0 = if (dy < 0) max(0, ny + dy / GAP - pad) / STEP * STEP else 0
            val x1 = if (dx > 0) minOf(nx, dx / GAP + pad) else nx
            val y1 = if (dy > 0) minOf(ny, dy / GAP + pad) else ny
            if (dx == 0 && dy == 0) prepare(0, 0, w, h)
            else prepare(max(0, x0 * GAP - 8), max(0, y0 * GAP - 8),
                minOf(w, (x1 + ox.last()) * GAP + bw + 8), minOf(h, (y1 + oy.last()) * GAP + bh + 8))
            for (y in y0 until y1 + oy[RH - 1]) for (x in x0 until x1 + ox.last()) for (c in 0..2)
                g[(y * gw + x) * 3 + c] = box(c, x * GAP, y * GAP, x * GAP + bw, y * GAP + bh)
            val at = IntArray(RW * RH) { (oy[it / RW] * gw + ox[it % RW]) * 3 }
            val v = FloatArray(at.size * 3)
            val first = arrayOfNulls<Spot>(wanted.size)
            val second = arrayOfNulls<Spot>(wanted.size)
            for (y in y0 until y1 step STEP) for (x in x0 until x1 step STEP) {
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
            for (i in 0..W) columns[i] = (x0 + i * sw).roundToInt()
            var b = y0.roundToInt()
            val prepared = columns[0] >= sumLeft && b >= sumTop &&
                columns[W] < sumRight && (y0 + size * FACE_H).roundToInt() < sumBottom
            for (j in 0 until v.size / (W * 3)) {
                val next = (y0 + (j + 1) * sh).roundToInt()
                val b1 = max(b + 1, next)
                for (i in 0 until W) {
                    val a = columns[i]
                    val a1 = max(a + 1, columns[i + 1])
                    val index = (j * W + i) * 3
                    if (prepared) {
                        for (c in 0..2) v[index + c] = box(c, a, b, a1, b1)
                    } else {
                        // For tracked faces alone, read their pixels instead of summing the whole grid.
                        var red = 0; var green = 0; var blue = 0
                        for (row in b until b1) {
                            val offset = (top + row) * f.width + left
                            for (col in a until a1) {
                                val p = f.pixels[offset + col]
                                red += p shr 16 and 255; green += p shr 8 and 255; blue += p and 255
                            }
                        }
                        val n = (a1 - a) * (b1 - b)
                        v[index] = red.toFloat() / n
                        v[index + 1] = green.toFloat() / n
                        v[index + 2] = blue.toFloat() / n
                    }
                }
                b = next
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
        /** Rows of a face that none of our marks covers. */
        const val TOP_ROWS = 8
        /** Under its own mark a brawler was already found for certain: only another one there takes the mark away. */
        const val STILL_THERE = 0.45f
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

        /** [dot] of the upper [TOP_ROWS] only, both brought to length 1 again. */
        fun dotTop(a: FloatArray, b: FloatArray): Float {
            val n = W * TOP_ROWS
            var ab = 0f; var aa = 0f; var bb = 0f
            for (c in 0..2) {
                var ma = 0f; var mb = 0f
                var i = c
                while (i < n * 3) { ma += a[i]; mb += b[i]; i += 3 }
                ma /= n; mb /= n
                i = c
                while (i < n * 3) { val p = a[i] - ma; val q = b[i] - mb; ab += p * q; aa += p * p; bb += q * q; i += 3 }
            }
            return if (aa <= 0f || bb <= 0f) 0f else ab / sqrt(aa * bb)
        }

        fun dot(a: FloatArray, b: FloatArray): Float {
            // Both portrait sizes and the rough vector have a multiple of four components.
            var s0 = 0f; var s1 = 0f; var s2 = 0f; var s3 = 0f
            var i = 0
            while (i < a.size) {
                s0 += a[i] * b[i]
                s1 += a[i + 1] * b[i + 1]
                s2 += a[i + 2] * b[i + 2]
                s3 += a[i + 3] * b[i + 3]
                i += 4
            }
            return (s0 + s1) + (s2 + s3)
        }
    }
}
