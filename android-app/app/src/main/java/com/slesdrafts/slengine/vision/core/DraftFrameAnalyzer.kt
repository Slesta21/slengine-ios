package com.slesdrafts.slengine.vision.core

import com.slesdrafts.slengine.model.TeamColor
import com.slesdrafts.slengine.vision.ReferenceEngine
import com.slesdrafts.slengine.vision.ReferenceMatcher
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/** Normalized top-left rect (0…1) inside the full frame. */
data class NormRect(val x: Double, val y: Double, val width: Double, val height: Double)

/** Game rectangle inside the frame (frame pixel coordinates). */
data class GameRect(
    val x: Double,
    val y: Double,
    val w: Double,
    val h: Double,
    val isWidePhone: Boolean,
    val isExactRedBlock: Boolean,
) {
    fun normalized(frameWidth: Int, frameHeight: Int): NormRect {
        val fw = max(1.0, frameWidth.toDouble())
        val fh = max(1.0, frameHeight.toDouble())
        return NormRect(x / fw, y / fh, w / fw, h / fh)
    }
}

/** Anchor refinement from the 3 red opponent boxes (`anker` in `live-kern.js`). */
data class DraftAnchor(val ax: Double, val bx: Double, val ay: Double, val by: Double)

class SlotReading(
    val isEmpty: Boolean,
    val isLocked: Boolean,
    val teamColorRatio: Double,
    val greenRatio: Double,
    val matchedKey: String?,
    val matchScore: Float,
    val centerVector: FloatArray,
    /** Portrait or checkmark is under our own window: what is missing here is not known, not empty. */
    val isHidden: Boolean = false,
)

/** The places a draft is read from, normalized to the frame. */
class DraftAreas(
    /** Per pick slot (0..2 Blue, 3..5 Red): portrait and checkmark. */
    val picks: List<List<NormRect>>,
    val bans: List<NormRect>,
    val map: NormRect,
)

class BanReading(
    val isEmpty: Boolean,
    val isLocked: Boolean,
    val redBadgeRatio: Double,
    val matchedKey: String?,
    val matchScore: Float,
    val centerVector: FloatArray,
)

class FrameAnalysisResult(
    val gameRect: GameRect?,
    val isDraftScreen: Boolean,
    val isBanPhase: Boolean,
    val isPickPhase: Boolean,
    /** 0..2 = Blue (own team), 3..5 = Red (opponent). */
    val picks: List<SlotReading>,
    /** 0..2 = Blue bans, 3..5 = Red bans. */
    val bans: List<BanReading>,
    val detectedFirstPick: TeamColor?,
    val detectedTurnTeam: TeamColor?,
    val modeColorHint: String?,
    val mapHeaderNormalizedRect: NormRect?,
    val blueNameNormalizedRects: List<NormRect> = emptyList(),
    val mapTextVectors: List<FloatArray> = emptyList(),
    val diagnosticSummary: String = "",
    /** True during ~1 s bright whiteout / transition flashes: freeze state. */
    val isTransientFlash: Boolean = false,
    /** The map name in the header box as a soft text mask (null: unreadable or under the HUD). */
    val mapNameText: SoftText? = null,
    val areas: DraftAreas? = null,
    /** The yellow "BAN A BRAWLER" at the top: surely the ban phase, not the "Final preparation". */
    val hasBanHeader: Boolean = false,
)

/**
 * Port of `Shared/Vision/DraftFrameAnalyzer.swift` (itself a port of `live-kern.js` Build 658 +
 * `lvModusFarbe` Build 651). Reference grid 2000 × 1397 (iPad), with wide-phone and embedded-stream
 * detection. Coordinates, thresholds and order of checks are identical to iOS.
 */
class DraftFrameAnalyzer(private val matcher: ReferenceEngine = ReferenceMatcher.engine) {

    private var cachedNormalizedRect: NormRect? = null
    private var cachedFrameWidth = 0
    private var cachedFrameHeight = 0
    private var cachedIsWidePhone = false
    private var cachedProbeCount = 0
    private var consecutiveProbeFailures = 0
    private var baselineDraftLuma: Double? = null
    private var flashCooldownFrames = 0
    private var consecutiveFlashFrames = 0

    private class CacheEntry(val version: Int, val vector: FloatArray, val key: String, val score: Float)

    /** Per-slot match cache (`lvFindenC`), versioned by `matcher.catalogVersion`, only confirmed hits. */
    private val slotMatchCache = HashMap<String, CacheEntry>()

    /** Ban icons compared without a clear result (`key` = the excluded picks), so the costly search is not repeated. */
    private val banMisses = arrayOfNulls<CacheEntry>(6)

    /**
     * Android-only: part of the frame covered by our own floating HUD (normalized to the frame). The HUD is an
     * overlay window, so MediaProjection captures it on top of the game; probes and slots under it are skipped
     * instead of being read as "not blue / not red" or as a brawler.
     */
    @Volatile var occlusions: List<NormRect> = emptyList()

    var occlusion: NormRect?
        get() = occlusions.firstOrNull()
        set(v) { occlusions = listOfNotNull(v) }

    /** Left, top, right, bottom (inclusive) in px of the frame. */
    private var occ: Array<IntArray> = emptyArray()

    private fun updateOcclusion(w: Int, h: Int) {
        occ = occlusions.filter { it.width > 0.0 && it.height > 0.0 }.map { o ->
            intArrayOf(floor(o.x * w).toInt() - 1, floor(o.y * h).toInt() - 1, ceil((o.x + o.width) * w).toInt() + 1, ceil((o.y + o.height) * h).toInt() + 1)
        }.toTypedArray()
    }

    /**
     * iOS 5b774a3 `panelCoverage`: how much of the enemy panel is one even team red, and how much of the ally rows
     * is team blue (0…1). Skins, result screens and matches can hit single probe points, but never fill these areas.
     * Android deviation: points under the HUD don't count; an area it hides almost completely is not checked (1.0).
     */
    private fun panelCoverage(frame: RgbaFrame, x: (Double) -> Double, y: (Double) -> Double): Pair<Double, Double> {
        val w = frame.width; val h = frame.height; val px = frame.pixels
        var hidden = false
        fun at(gx: Int, gy: Int): IntArray? {
            val xx = rnd(x(gx.toDouble())); val yy = rnd(y(gy.toDouble()))
            if (xx < 0 || yy < 0 || xx >= w || yy >= h) return null
            if (isHidden(xx, yy)) { hidden = true; return null }
            val j = (yy * w + xx) * 4
            return intArrayOf(u(px, j), u(px, j + 1), u(px, j + 2))
        }
        // Enemy panel without boxes, ban icons and "VS"
        val reds = ArrayList<IntArray>()
        for (gy in 800..1130 step 11) for (gx in intArrayOf(20, 34, 48, 254, 261, 268, 472, 478, 484)) at(gx, gy)?.let { reds.add(it) }
        val upper = reds.size
        for (gy in 1110..1380 step 15) for (gx in 40..640 step 40) at(gx, gy)?.let { reds.add(it) }
        fun evenRed(points: List<IntArray>): Double {
            if (points.size < 60) return if (hidden) 1.0 else 0.0
            val team = points.filter { FreeFrameFinder.istRot(it[0], it[1], it[2]) }
            if (team.size * 2 < points.size) return 0.0
            val mid = team.map { it[0] }.sorted()[team.size / 2]
            val tolerance = max(10, mid / 6)
            return team.count { kotlin.math.abs(it[0] - mid) <= tolerance }.toDouble() / points.size
        }
        // A phone picture ends right below the boxes: inside a window its lower part is missing.
        val red = max(evenRed(reds), evenRed(reds.subList(0, upper)))
        hidden = false
        var blue = 0; var total = 0
        for (row in intArrayOf(130, 344, 557)) for (gy in row + 16..row + 190 step 14) for (gx in 260..620 step 20) {
            val c = at(gx, gy) ?: continue
            total++
            if (FreeFrameFinder.istBlau(c[0], c[1], c[2])) blue++
        }
        return red to if (total < 60) (if (hidden) 1.0 else 0.0) else blue.toDouble() / total
    }

    private fun isHidden(x: Int, y: Int): Boolean {
        for (o in occ) if (x in o[0]..o[2] && y in o[1]..o[3]) return true
        return false
    }

    /** Share of the pixel box [x0,x1)×[y0,y1) under the HUD (its windows hardly overlap). */
    private fun hiddenFraction(x0: Double, y0: Double, x1: Double, y1: Double): Double {
        val a = max(0.0, x1 - x0) * max(0.0, y1 - y0)
        if (a <= 0.0) return 0.0
        var sum = 0.0
        for (o in occ) sum += max(0.0, min(x1, o[2] + 1.0) - max(x0, o[0].toDouble())) * max(0.0, min(y1, o[3] + 1.0) - max(y0, o[1].toDouble()))
        return min(1.0, sum / a)
    }

    fun resetCache() {
        cachedNormalizedRect = null
        cachedFrameWidth = 0
        cachedFrameHeight = 0
        cachedProbeCount = 0
        consecutiveProbeFailures = 0
        baselineDraftLuma = null
        flashCooldownFrames = 0
        consecutiveFlashFrames = 0
        slotMatchCache.clear()
        banMisses.fill(null)
        normalizerAge = Int.MAX_VALUE
    }

    /** Runs `suchRect` + `lesen` + `lvRefFinden` + `lvModusFarbe` on an RGBA frame. */
    fun analyze(
        frame: RgbaFrame,
        forceRescanRect: Boolean = false,
        lockedPicksBySlot: Map<Int, String> = emptyMap(),
        lockedBanKeys: Set<String> = emptySet(),
    ): FrameAnalysisResult {
        val w = frame.width
        val h = frame.height
        if (w < 120 || h < 80 || frame.pixels.size < w * h * 4) return EMPTY_RESULT
        updateOcclusion(w, h)

        // Flash / whiteout detection before touching caches or matching.
        val sameResolution = cachedFrameWidth == w && cachedFrameHeight == h
        val activeCropRect = if (sameResolution) cachedNormalizedRect else null
        val luma = measureFrameBrightness(frame, activeCropRect)
        val isAbsoluteBright = if (activeCropRect != null) {
            luma.first > 175.0 || luma.second > 0.32
        } else {
            luma.first > 210.0 || luma.second > 0.58
        }
        val base0 = baselineDraftLuma
        val isRelativeSurge = activeCropRect != null && base0 != null && luma.first > 120.0 && luma.first > base0 + 38.0
        if (isAbsoluteBright || isRelativeSurge) {
            consecutiveFlashFrames++
            if (consecutiveFlashFrames <= 14) {
                flashCooldownFrames = 2
                return flashResult("$w×$h · Flash-Hold (L:${luma.first.toInt()})")
            } else {
                baselineDraftLuma = null
                flashCooldownFrames = 0
                consecutiveFlashFrames = 0
            }
        } else {
            consecutiveFlashFrames = 0
        }
        if (flashCooldownFrames > 0) {
            flashCooldownFrames--
            val base = baselineDraftLuma
            if (activeCropRect != null && base != null && luma.first > base + 14.0) {
                return flashResult("$w×$h · Flash-Settle (L:${luma.first.toInt()})")
            }
        }

        var gameRect: GameRect? = null
        val norm = cachedNormalizedRect
        if (!forceRescanRect && sameResolution && norm != null) {
            val fullTab = if (norm.width < 0.96 && !isFlatFrame(frame)) vollTab(frame) else null
            if (fullTab != null) {
                gameRect = fullTab
                cacheRect(fullTab, w, h, frame)
            } else {
                val candidate = GameRect(norm.x * w, norm.y * h, norm.width * w, norm.height * h, cachedIsWidePhone, false)
                val currentProbes = countProbesAndEdges(frame, candidate)
                if (currentProbes >= max(8, cachedProbeCount - 3) || stillThereUnderHud(frame, candidate, currentProbes)) {
                    consecutiveProbeFailures = 0
                    gameRect = candidate
                } else {
                    consecutiveProbeFailures++
                    if (consecutiveProbeFailures < 12) gameRect = candidate
                }
            }
        }

        if (gameRect != null) gameRect = realign(frame, gameRect)
        val kept = gameRect != null
        if (gameRect == null) {
            realignIn = REALIGN_EVERY
            shifted = null
            gameRect = findGameRect(frame)
            if (gameRect != null) {
                cacheRect(gameRect, w, h, frame)
            } else {
                cachedNormalizedRect = null
                cachedFrameWidth = 0
                cachedFrameHeight = 0
                cachedProbeCount = 0
                baselineDraftLuma = null
            }
        }
        var r = gameRect
        var result = r?.let { readDraft(normalizeColors(frame, it), it, lockedPicksBySlot, lockedBanKeys) } ?: EMPTY_RESULT
        // With our window over the red boxes the search finds nothing or a wrong place.
        if (!result.isDraftScreen) {
            fun read(at: GameRect) = readDraft(normalizeColors(frame, at), at, lockedPicksBySlot, lockedBanKeys)
            // A place kept from a draft that lay half under our window can fit the points but not the boxes of the next one.
            val known = (if (kept) findGameRect(frame) else null)?.let { at -> read(at).takeIf { it.isDraftScreen }?.let { at to it } }
                ?: rememberedRects(frame).firstNotNullOfOrNull { at -> read(at).takeIf { it.isDraftScreen }?.let { at to it } }
                ?: (phoneRects(frame) + tabletRects(frame)).map { it to read(it) }.filter { it.second.isDraftScreen }
                    .maxByOrNull { (_, found) -> found.picks.filter { it.matchedKey != null }.map { it.matchScore }.sum() }
            if (known != null) {
                r = known.first
                result = known.second
                cacheRect(known.first, w, h, frame)
            }
        }
        if (result.isDraftScreen && r != null) {
            remember(r, w, h)
            val gameLuma = if (activeCropRect != null) luma.first else measureFrameBrightness(frame, cachedNormalizedRect).first
            if (gameLuma < 155.0) {
                val b = baselineDraftLuma
                baselineDraftLuma = if (b != null) b * 0.90 + gameLuma * 0.10 else gameLuma
            }
        }
        return result
    }

    private val normalizedFrame = RgbaFrame()

    private var normalizer: ColorNormalizer? = null
    private var normalizerAge = Int.MAX_VALUE
    private var normalizerRectX = Double.NaN

    /**
     * Night mode, dimmed or pale screens: a color-corrected copy; the frame itself when the colors are right.
     * The colors are measured again every 8 frames or when the draft moved.
     */
    private fun normalizeColors(frame: RgbaFrame, r: GameRect): RgbaFrame {
        if (normalizerAge >= 8 || normalizerRectX != r.x) {
            normalizer = ColorNormalizer.measure(frame, r, ::isHidden)
            normalizerAge = 0
            normalizerRectX = r.x
        }
        normalizerAge++
        val n = normalizer ?: return frame
        normalizedFrame.copyFrom(frame)
        n.apply(normalizedFrame.pixels, frame.width * frame.height * 4)
        return normalizedFrame
    }

    private fun cacheRect(r: GameRect, w: Int, h: Int, frame: RgbaFrame) {
        cachedNormalizedRect = r.normalized(w, h)
        cachedFrameWidth = w
        cachedFrameHeight = h
        cachedIsWidePhone = r.isWidePhone
        cachedProbeCount = countProbesAndEdges(frame, r)
        consecutiveProbeFailures = 0
    }

    /** Where drafts were read on this phone. Our own window may hide so much of the next one that no search finds it. */
    private class Place(val w: Int, val h: Int, val rect: NormRect, val wide: Boolean) { var seen = 0 }
    private val places = ArrayList<Place>()

    private fun near(a: NormRect, b: NormRect, limit: Double) =
        kotlin.math.abs(a.x - b.x) < limit && kotlin.math.abs(a.y - b.y) < limit && kotlin.math.abs(a.width - b.width) < limit

    private fun remember(r: GameRect, w: Int, h: Int) {
        val n = r.normalized(w, h)
        val p = places.firstOrNull { it.w == w && it.h == h && near(it.rect, n, 0.002) }
            ?: Place(w, h, n, r.isWidePhone).also { if (places.size >= 8) places.remove(places.minBy { p -> p.seen }); places.add(it) }
        p.seen++
    }

    private fun isRemembered(r: GameRect, w: Int, h: Int) =
        r.normalized(w, h).let { n -> places.any { it.w == w && it.h == h && it.seen >= 3 && near(it.rect, n, 0.002) } }

    /** Where drafts were read before, as far as the part outside our window still fits. */
    private fun rememberedRects(frame: RgbaFrame): List<GameRect> {
        val w = frame.width
        val h = frame.height
        return places.filter { it.w == w && it.h == h && it.seen >= 3 }.sortedByDescending { it.seen }
            .map { GameRect(it.rect.x * w, it.rect.y * h, it.rect.width * w, it.rect.height * h, it.wide, false) }
            .filter { stillThereUnderHud(frame, it, countProbesAndEdges(frame, it)) }
    }

    /**
     * On a phone the draft is always as large as the height of the screen allows; only its distance from the left
     * edge differs (cutout). So the place is known even if our window lay over the red team from the start. If all
     * of the red team is hidden, several distances fit about equally well; the likeliest comes first.
     */
    private fun phoneRects(frame: RgbaFrame): List<GameRect> {
        val h = frame.height.toDouble()
        if (occ.isEmpty() || frame.width / h !in 1.9..2.5) return emptyList()
        val fits = (0..PHONE_LEFT_STEPS).map { GameRect(it * PHONE_LEFT_STEP * h, PHONE_TOP * h, PHONE_WIDTH * h, PHONE_HEIGHT * h, true, false) }
            .filter { stillThereUnderHud(frame, it, countProbesAndEdges(frame, it)) }
        if (fits.isEmpty()) return emptyList()
        // The red boxes repeat, so single points also fit one box further: the even areas between them decide.
        val areas = fits.map { panelCoverage(frame, { x -> it.x + x / REF_W * it.w }, { y -> it.y + y / REF_H * it.h }) }
        val red = areas.maxOf { it.first }
        val possible = fits.indices.filter { areas[it].first >= red - 0.03 }
        val bluest = possible.maxOf { areas[it].second }
        val best = possible.filter { areas[it].second >= bluest - 0.03 }.let { it[it.size / 2] }
        return listOf(fits[best]) + possible.filterIndexed { n, _ -> n % 3 == 0 }.map { fits[it] }
    }

    /** On a tablet the draft fills the width and starts at the top (16:10 cuts its bottom off). */
    private fun tabletRects(frame: RgbaFrame): List<GameRect> {
        val w = frame.width.toDouble()
        if (occ.isEmpty() || w / frame.height !in 1.25..1.75) return emptyList()
        return listOf(GameRect(0.0, 0.0, w, w * REF_H / REF_W, false, false)).filter { stillThereUnderHud(frame, it, countProbesAndEdges(frame, it)) }
    }

    private var realignIn = REALIGN_EVERY
    private var shifted: NormRect? = null

    /**
     * A place found while the game was still sliding in fits just well enough to be kept. So the draft is searched
     * again now and then; two searches in a row with the same other place replace it.
     */
    private fun realign(frame: RgbaFrame, r: GameRect): GameRect {
        if (--realignIn > 0) return r
        realignIn = REALIGN_EVERY
        val w = frame.width
        val h = frame.height
        val found = FreeFrameFinder.find(frame, ::isHidden)
        val n = found?.normalized(w, h)
        val before = shifted
        shifted = null
        if (n == null || near(n, r.normalized(w, h), 0.003) || countProbesAndEdges(frame, found) < countProbesAndEdges(frame, r)) return r
        if (before == null || !near(before, n, 0.002)) {
            shifted = n
            realignIn = 1
            return r
        }
        cacheRect(found, w, h, frame)
        return found
    }

    private fun flashResult(diag: String) = FrameAnalysisResult(
        gameRect = null, isDraftScreen = false, isBanPhase = false, isPickPhase = false,
        picks = emptyList(), bans = emptyList(), detectedFirstPick = null, detectedTurnTeam = null,
        modeColorHint = null, mapHeaderNormalizedRect = null, diagnosticSummary = diag, isTransientFlash = true,
    )

    /** 12×8 grid brightness & white-glare meter (scoped to [nr] when a rect is locked). */
    private fun measureFrameBrightness(frame: RgbaFrame, nr: NormRect?): Pair<Double, Double> {
        val w = frame.width
        val h = frame.height
        val px = frame.pixels
        val rx0: Int; val ry0: Int; val rw: Int; val rh: Int
        if (nr != null) {
            rx0 = max(0, min(w - 1, rnd(nr.x * w)))
            ry0 = max(0, min(h - 1, rnd(nr.y * h)))
            rw = max(1, min(w - rx0, rnd(nr.width * w)))
            rh = max(1, min(h - ry0, rnd(nr.height * h)))
        } else {
            rx0 = 0; ry0 = 0; rw = w; rh = h
        }
        val cols = 12
        val rows = 8
        var lumaSum = 0.0
        var bright = 0
        var total = 0
        for (r in 0 until rows) {
            val y = min(h - 1, ry0 + (r * rh + rh / 2) / rows)
            val rowBase = y * w
            for (c in 0 until cols) {
                val x = min(w - 1, rx0 + (c * rw + rw / 2) / cols)
                val i = (rowBase + x) * 4
                val rv = u(px, i); val gv = u(px, i + 1); val bv = u(px, i + 2)
                lumaSum += rv * 0.299 + gv * 0.587 + bv * 0.114
                if (min(rv, min(gv, bv)) > 195) bright++
                total++
            }
        }
        if (total == 0) return 0.0 to 0.0
        return lumaSum / total to bright.toDouble() / total
    }

    // ── Auto game rect search (`suchRect`) ──

    private fun findGameRect(frame: RgbaFrame): GameRect? {
        // Android deviation: on screens flatter than the reference the grid may be scaled by height (phones,
        // 16:10 tablets) or by width with the bottom cut (2000×1335). The red-box search measures the real
        // scale, so it goes first there; iOS only reaches it after `vollTab` failed.
        // Website Build 867: device- and color-independent search first, the older searches stay as fallback.
        FreeFrameFinder.find(frame, ::isHidden)?.let { return it }
        val flat = isFlatFrame(frame)
        if (!flat) vollTab(frame)?.let { return it }
        suchRectBreit(frame)?.let { rb ->
            val refined = kantenFein(frame, rb)
            return if (refined != null) GameRect(refined.x, refined.y, refined.w, refined.h, true, false) else rb
        }
        if (flat) vollTab(frame)?.let { return it }
        return suchRectTab(frame)
    }

    private fun isFlatFrame(frame: RgbaFrame): Boolean =
        frame.height.toDouble() / frame.width < REF_ASPECT * 0.97

    /**
     * PiP-tolerant full-screen check (≥ 5/9 probes, ≥ 2 blue + 2 red).
     *
     * Android deviation from iOS (`min(h, w * ar)` and a ±10 % aspect gate): Android screens come in many
     * shapes. The draft grid is scaled with the width; on flatter screens (2000×1335, 16:10) the game cuts
     * the bottom, on taller ones (4:3) the extra space sits below or around the grid. So the grid height is
     * always `w * ar`, the gate is −15 %…+20 %, a vertically centred placement is tried as well, and probes
     * that fall outside the frame are skipped.
     */
    private fun vollTab(frame: RgbaFrame): GameRect? {
        val w = frame.width.toDouble()
        val h = frame.height.toDouble()
        val ratio = h / w
        if (ratio < REF_ASPECT * 0.85 || ratio > REF_ASPECT * 1.20) return null
        val rh = w * REF_ASPECT
        val offsets = if (h - rh > 2.0) listOf(0.0, (h - rh) / 2.0) else listOf(0.0)
        var best: GameRect? = null
        var bestTotal = -1
        for (oy in offsets) {
            val c = vollTabProbes(frame, oy, rh)
            val total = c[0]; val blue = c[1]; val red = c[2]; val visible = c[3]; val visibleRed = c[4]; val visibleBlue = c[5]
            // Probes cut off by a flat screen cannot count, so the bar drops with them (iOS: 5 / 2 / 2).
            // A foreign window over the lower blue rows leaves one blue probe: then every visible red and black one must fit.
            val enough = total >= min(5, visible - 1) && blue >= 2 && red >= min(2, max(1, visibleRed))
            val windowOverBlue = blue >= 1 && visibleRed >= 3 && total - blue == visible - visibleBlue
            if ((enough || windowOverBlue) && total > bestTotal) {
                bestTotal = total
                best = GameRect(0.0, oy, w, rh, false, false)
            }
        }
        return best
    }

    /** Returns [matched, blue, red, visible, visibleRed, visibleBlue]. */
    private fun vollTabProbes(frame: RgbaFrame, oy: Double, rh: Double): IntArray {
        val w = frame.width.toDouble()
        val px = frame.pixels
        var total = 0; var blue = 0; var red = 0; var visible = 0; var visibleRed = 0; var visibleBlue = 0
        for (p in PROBEN) {
            val x = rnd(p.x / REF_W * w)
            val y = rnd(oy + p.y / REF_H * rh)
            if (x < 0 || y < 0 || x >= frame.width || y >= frame.height || isHidden(x, y)) continue
            visible++
            if (p.c == "r") visibleRed++ else if (p.c == "b") visibleBlue++
            if (probeMatches(px, frame.width, x, y, p.c)) {
                total++
                if (p.c == "b") blue++ else if (p.c == "r") red++
            }
        }
        return intArrayOf(total, blue, red, visible, visibleRed, visibleBlue)
    }

    /** Wide phone drafts, full-screen or embedded in a stream. */
    private fun suchRectBreit(frame: RgbaFrame): GameRect? {
        val w = frame.width
        val h = frame.height
        val px = frame.pixels

        var bestY = -1
        var bestL = 0
        var bestR = 0
        var bestBoxes: List<IntArray> = emptyList()
        var bestScore = -1
        var bestF = Double.MAX_VALUE

        val yStart = rnd(h * 0.10)
        val yEnd = rnd(h * 0.94)
        val xLimit = rnd(w * 0.94)
        val minBoxW = max(10.0, w * 0.020)
        val maxBoxW = w * 0.16

        var y = yStart
        while (y < yEnd) {
            val runs = ArrayList<IntArray>()
            var drin = false
            var st = 0
            var bgGes = false
            for (x in 0 until xLimit) {
                val idx = (y * w + x) * 4
                if (bgRot(px, idx)) {
                    bgGes = true
                    if (drin) {
                        drin = false
                        runs.add(intArrayOf(st, x))
                    }
                } else if (bgGes && !drin) {
                    drin = true
                    st = x
                }
            }
            val ok = runs.filter { q -> val bw = (q[1] - q[0]).toDouble(); bw > minBoxW && bw < maxBoxW }
            if (ok.size >= 3) {
                for (k in 0..(ok.size - 3)) {
                    val a = ok[k]; val b2 = ok[k + 1]; val c = ok[k + 2]
                    val wa = (a[1] - a[0]).toDouble()
                    val wb = (b2[1] - b2[0]).toDouble()
                    val wc = (c[1] - c[0]).toDouble()
                    val m = (wa + wb + wc) / 3.0
                    val g1 = (b2[0] - a[1]).toDouble()
                    val g2 = (c[0] - b2[1]).toDouble()
                    if (g1 < 2 || g2 < 2 || g1 > m * 0.55 || g2 > m * 0.55) continue
                    val f = abs(wa - m) + abs(wb - m) + abs(wc - m) + abs(g1 - g2)
                    if (f > w * 0.032) continue

                    val sk = (c[1] - a[0]).toDouble() / (667.0 - 71.0)
                    if (sk <= 0) continue
                    val candW = REF_W * sk
                    val candH = REF_H * sk
                    val candX = a[0] - 71.0 * sk
                    val candY = y - 935.0 * sk
                    if (candX < -w * 0.15 || candY < -h * 0.15 || candW < 120 || candH < 85) continue

                    val pScore = probeCount(frame, max(0.0, candX), max(0.0, candY), min(candW, w.toDouble()))
                    if (pScore >= 4 && (pScore > bestScore || (pScore == bestScore && f < bestF))) {
                        bestScore = pScore
                        bestF = f
                        bestY = y
                        bestL = a[0]
                        bestR = c[1]
                        bestBoxes = listOf(a, b2, c)
                    }
                    break
                }
            }
            y += 2
        }

        if (bestY < 0 || bestF > w * 0.032) return null
        val sk = (bestR - bestL).toDouble() / (667.0 - 71.0)
        if (sk <= 0) return null

        // Bottom edge of the red pick boxes. Android fix: a red portrait (red-faced brawler, Grom's hood) holds short
        // runs of background-red pixels, so 2 rows were read as the box bottom and the grid sat ~50 px too high.
        // An edge only counts if the 30 grid units below it are mostly background (≥ 75 %, or to the frame end).
        val window = max(4, rnd(30.0 * sk))
        val unten = ArrayList<Int>()
        for (q in bestBoxes) {
            val gx = q[0] + max(2, rnd(10.0 * sk))
            if (gx < 0 || gx >= w) continue
            for (yy in bestY until h - 1) {
                if (bgRot(px, (yy * w + gx) * 4) && bgRot(px, ((yy + 1) * w + gx) * 4) &&
                    mostlyBackground(window) { k -> val y2 = yy + k; if (y2 >= h) null else bgRot(px, (y2 * w + gx) * 4) }
                ) {
                    unten.add(yy)
                    break
                }
            }
        }
        if (unten.isEmpty()) return null
        unten.sort()
        val u = unten[(unten.size - 1) / 2].toDouble()
        return GameRect(bestL - 71.0 * sk, u - 1021.0 * sk, REF_W * sk, REF_H * sk, true, false)
    }

    /** Coarse-to-fine grid search for 4:3 drafts embedded anywhere (streams, split view). */
    private fun suchRectTab(frame: RgbaFrame): GameRect? {
        val w = frame.width.toDouble()
        val h = frame.height.toDouble()
        val ar = REF_ASPECT

        var best: GameRect? = null
        var bs = 0
        var bk = -1
        var ersteW = 0.0

        var rw = w
        val minRW = max(140.0, w * 0.22)
        while (rw >= minRW) {
            val rh = rw * ar
            if (rh <= h) {
                if (ersteW > 0 && rw < ersteW * 0.72) break
                val stepY = max(2.0, rh * 0.024)
                val stepX = max(2.0, rw * 0.024)
                var ry = 0.0
                while (ry + rh <= h) {
                    var rx = 0.0
                    while (rx + rw <= w) {
                        val s = probeCount(frame, rx, ry, rw, max(5, bs))
                        if (s >= PROBEN.size - 1) {
                            if (s == PROBEN.size && ersteW == 0.0) ersteW = rw
                            val kk = edgeCount(frame, rx, ry, rw)
                            if (s > bs || (s == bs && kk > bk)) {
                                bk = kk
                                bs = s
                                best = GameRect(rx, ry, rw, rh, false, false)
                            }
                        } else if (s > bs) {
                            bs = s
                            best = GameRect(rx, ry, rw, rh, false, false)
                        }
                        rx += stepX
                    }
                    ry += stepY
                }
            }
            rw -= max(3.0, rw * 0.04)
        }

        var winner = best ?: return null
        if (bs < PROBEN.size - 2) return null

        val fineSpanX = max(4.0, winner.w * 0.03)
        val fineSpanY = max(4.0, winner.h * 0.03)
        val fineStepX = max(1.0, winner.w * 0.008)
        val fineStepY = max(1.0, winner.h * 0.008)
        var bestFine = winner
        var bestFineScore = bs * 20 + edgeCount(frame, winner.x, winner.y, winner.w)
        var fy = max(0.0, winner.y - fineSpanY)
        while (fy <= min(h - winner.h, winner.y + fineSpanY)) {
            var fx = max(0.0, winner.x - fineSpanX)
            while (fx <= min(w - winner.w, winner.x + fineSpanX)) {
                val s = probeCount(frame, fx, fy, winner.w, bs - 1)
                if (s >= bs) {
                    val kk = edgeCount(frame, fx, fy, winner.w)
                    val combined = s * 20 + kk
                    if (combined > bestFineScore) {
                        bestFineScore = combined
                        bs = s
                        bestFine = GameRect(fx, fy, winner.w, winner.h, false, false)
                    }
                }
                fx += fineStepX
            }
            fy += fineStepY
        }
        winner = bestFine

        if (bs < PROBEN.size && edgeCount(frame, winner.x, winner.y, winner.w) < 6) return null
        return rotBlockGenau(frame, winner) ?: kantenFein(frame, winner) ?: winner
    }

    private fun probeCount(frame: RgbaFrame, rx: Double, ry: Double, rw: Double, minTarget: Int = 0): Int {
        val rh = rw * REF_ASPECT
        val w = frame.width
        val h = frame.height
        val px = frame.pixels
        var s = 0
        var visible = 0
        for ((i, p) in PROBEN.withIndex()) {
            val x = rnd(rx + p.x / REF_W * rw)
            val y = rnd(ry + p.y / REF_H * rh)
            // Android deviation: phones (and 3:2 tablets) cut the bottom of the grid, and the floating HUD may
            // cover part of it. Probes there cannot count; iOS rejected the whole candidate (-1).
            if (x < 0 || y < 0 || x >= w || y >= h || isHidden(x, y)) continue
            visible++
            if (probeMatches(px, w, x, y, p.c)) {
                s++
            } else if (s + PROBEN.size - i - 1 < minTarget) {
                return s
            }
        }
        return if (visible >= 5) s else -1
    }

    private fun edgeCount(frame: RgbaFrame, rx: Double, ry: Double, rw: Double): Int {
        val rh = rw * REF_ASPECT
        val w = frame.width
        val h = frame.height
        var n = 0
        for (q in KANTEN) {
            val x = rnd(rx + q.x / REF_W * rw)
            val y = rnd(ry + q.y / REF_H * rh)
            if (x < 0 || y < 0 || x >= w || y >= h || isHidden(x, y)) continue
            if (probeMatches(frame.pixels, w, x, y, q.c)) n++
        }
        return n
    }

    private fun countProbesAndEdges(frame: RgbaFrame, rect: GameRect): Int {
        val w = frame.width
        val h = frame.height
        var n = 0
        for (p in PROBEN + KANTEN) {
            val x = rnd(rect.x + p.x / REF_W * rect.w)
            val y = rnd(rect.y + p.y / REF_H * rect.h)
            if (x < 0 || y < 0 || x >= w || y >= h || isHidden(x, y)) continue
            if (probeMatches(frame.pixels, w, x, y, p.c)) n++
        }
        return n
    }

    /** Probes under the HUD say nothing: the known draft stays while most of the visible ones fit. */
    private fun stillThereUnderHud(frame: RgbaFrame, rect: GameRect, matching: Int): Boolean {
        var visible = 0
        var hidden = 0
        for (p in PROBEN + KANTEN) {
            val x = rnd(rect.x + p.x / REF_W * rect.w)
            val y = rnd(rect.y + p.y / REF_H * rect.h)
            if (x < 0 || y < 0 || x >= frame.width || y >= frame.height) continue
            if (isHidden(x, y)) hidden++ else visible++
        }
        return hidden > 0 && matching >= 4 && matching * 10 >= visible * 7
    }

    /** `rotBlockGenau` (Build 652). */
    private fun rotBlockGenau(frame: RgbaFrame, r: GameRect): GameRect? {
        val w = frame.width
        val h = frame.height
        val px = frame.pixels
        val sc = r.w / REF_W
        fun xg(g: Double) = r.x + g * sc
        fun yg(g: Double) = r.y + g * sc
        fun isRed(gx: Double, gy: Double): Boolean {
            val x = rnd(gx); val y = rnd(gy)
            if (x < 0 || y < 0 || x >= w || y >= h) return false
            return klasse(px, w, x, y) == "r"
        }

        val cx = xg(600.0)
        var yr: Int? = null
        val yMin = rnd(yg(700.0))
        val yMax = rnd(yg(880.0))
        if (yMin <= yMax) {
            for (y in yMin..yMax) {
                if (isRed(cx, y.toDouble()) && isRed(cx, y + 1.0) && isRed(cx, y + 2.0)) { yr = y; break }
            }
        }
        val yTop = yr ?: return null

        var aus = 0
        var yE = yTop
        val yLimit = min(h - 1, rnd(yg(1550.0)))
        val maxGap = max(4, rnd(240.0 * sc))
        if (yTop <= yLimit) {
            for (y in yTop..yLimit) {
                if (isRed(cx, y.toDouble())) {
                    yE = y; aus = 0
                } else {
                    aus++
                    if (aus > maxGap) break
                }
            }
        }

        val s = (yE - yTop + 1).toDouble() / (1397.0 - 780.0)
        if (s <= 0 || abs(s / sc - 1.0) > 0.15) return null

        val ry = yTop + (1200.0 - 780.0) * s
        var xl: Int? = null
        val xStart = max(0, rnd(xg(-160.0)))
        val xEnd = rnd(xg(160.0))
        if (xStart <= xEnd) {
            for (x in xStart..xEnd) {
                if (isRed(x.toDouble(), ry) && isRed(x + 1.0, ry) && isRed(x + 2.0, ry)) { xl = x; break }
            }
        }
        val xLeft = xl ?: return null
        return GameRect(xLeft.toDouble(), yTop - 780.0 * s, REF_W * s, REF_H * s, false, true)
    }

    /** `kantenFein` (Build 528). */
    private fun kantenFein(frame: RgbaFrame, r: GameRect): GameRect? {
        val w = frame.width
        val h = frame.height
        val px = frame.pixels
        val ar = REF_ASPECT

        fun lum(x: Int, y: Int): Double {
            val i = (y * w + x) * 4
            return u(px, i) * 0.3 + u(px, i + 1) * 0.59 + u(px, i + 2) * 0.11
        }

        fun isUniform(fixed: Int, from: Double, to: Double, isColumn: Boolean): Boolean {
            var n = 0.0; var s = 0.0; var q = 0.0
            val step = max(1, floor((to - from) / 60.0).toInt())
            var t = rnd(from)
            val end = rnd(to)
            while (t < end) {
                val x = if (isColumn) fixed else t
                val y = if (isColumn) t else fixed
                if (x >= 0 && y >= 0 && x < w && y < h) {
                    val l = lum(x, y)
                    s += l; q += l * l; n += 1
                }
                t += step
            }
            if (n == 0.0) return true
            val m = s / n
            return sqrt(max(0.0, q / n - m * m)) < 9.0
        }

        fun findEdge(start: Double, end: Double, step: Int, isColumn: Boolean, check: (Int) -> Boolean): Double? {
            var rand = 0
            var k = 0
            var t = rnd(start)
            val endI = rnd(end)
            val limit = if (isColumn) w else h
            while (if (step > 0) t <= endI else t >= endI) {
                if (t in 0 until limit) {
                    if (check(t)) {
                        rand++; k = 0
                    } else if (rand >= 3) {
                        k++
                        if (k >= 3) return (t - 2 * step).toDouble()
                    } else {
                        rand = 0
                    }
                }
                t += step
            }
            return null
        }

        val bx = r.w * 0.06
        val left = findEdge(r.x - bx, r.x + bx, 1, true) { x ->
            isUniform(x, r.y + r.h * 0.12, r.y + r.h * 0.88, true)
        } ?: return null
        val right = findEdge(r.x + r.w + bx, r.x + r.w - bx, -1, true) { x ->
            isUniform(x, r.y + r.h * 0.12, r.y + r.h * 0.88, true)
        } ?: return null
        val nw = right - left + 1.0
        if (abs(nw - r.w) > r.w * 0.07) return null

        val nh = nw * ar
        var ny = r.y + r.h / 2.0 - nh / 2.0
        val by = nh * 0.06
        val o = findEdge(ny - by, ny + by, 1, false) { y -> isUniform(y, left + nw * 0.12, left + nw * 0.88, false) }
        val un = findEdge(ny + nh + by, ny + nh - by, -1, false) { y -> isUniform(y, left + nw * 0.12, left + nw * 0.88, false) }
        if (o != null && un != null && abs((un - o + 1.0) - nh) < nh * 0.03) {
            ny = o
        } else if (o != null && abs(o - ny) < by) {
            ny = o
        } else if (un != null && abs(un + 1.0 - nh - ny) < by) {
            ny = un + 1.0 - nh
        }
        val neu = GameRect(left, ny, nw, nh, r.isWidePhone, false)
        return if (probeCount(frame, neu.x, neu.y, neu.w) == PROBEN.size) neu else null
    }

    // ── Core draft reader (`lesen`) ──

    private fun readDraft(
        frame: RgbaFrame,
        r: GameRect,
        lockedPicksBySlot: Map<Int, String>,
        lockedBanKeys: Set<String>,
    ): FrameAnalysisResult {
        val w = frame.width
        val h = frame.height
        val px = frame.pixels
        val sx = r.w / REF_W
        val sy = r.h / REF_H
        fun x0(gx: Double) = r.x + gx * sx
        fun y0(gy: Double) = r.y + gy * sy

        fun mittel(gx: Double, gy: Double): DoubleArray {
            var rr = 0.0; var gg = 0.0; var bb = 0.0; var n = 0.0
            var dy = -6.0
            while (dy <= 6.0) {
                var dx = -6.0
                while (dx <= 6.0) {
                    val xx = rnd(x0(gx + dx))
                    val yy = rnd(y0(gy + dy))
                    if (xx >= 0 && yy >= 0 && xx < w && yy < h && !isHidden(xx, yy)) {
                        val j = (yy * w + xx) * 4
                        rr += u(px, j); gg += u(px, j + 1); bb += u(px, j + 2); n += 1
                    }
                    dx += 3.0
                }
                dy += 3.0
            }
            return if (n > 0) doubleArrayOf(rr / n, gg / n, bb / n) else doubleArrayOf(-1.0, -1.0, -1.0)
        }
        fun seen(q: DoubleArray) = mittel(q[0], q[1])[0] >= 0.0

        // Android deviation: points under the HUD cannot vote, so the bar of 2 drops to what is visible (min 1).
        // Tablet and phone points are judged apart: a phone point that is visible on a tablet never is red.
        fun needed(points: Array<DoubleArray>) = max(1, min(2, points.count(::seen)))
        fun reds(points: Array<DoubleArray>) = points.count { q -> val c = mittel(q[0], q[1]); teamRot(c[0], c[1], c[2]) }
        var rotN = reds(RED_POINTS)
        var redNeeded = needed(RED_POINTS)
        if (rotN < redNeeded) {
            val phone = reds(PHONE_RED_POINTS)
            if (phone >= needed(PHONE_RED_POINTS)) { rotN = phone; redNeeded = phone } else rotN = max(rotN, phone)
        }
        val blauN = BLUE_POINTS.count { q -> val c = mittel(q[0], q[1]); teamBlau(c[0], c[1], c[2]) }
        val blueNeeded = max(1, min(2, BLUE_POINTS.count(::seen)))
        // The whole red block lies under our window: at a place where drafts were read before, the blue rows are enough.
        // So they are where every phone shows the draft, if all that is visible of them is blue.
        val redHidden = rotN == 0 && RED_POINTS.none(::seen) && PHONE_RED_POINTS.none(::seen)
        val allBlue = blauN >= 3 && blauN == BLUE_POINTS.count(::seen)
        if (redHidden && (blauN >= 4 && isRemembered(r, w, h) || allBlue && r.isWidePhone && r.h == PHONE_HEIGHT * h)) redNeeded = 0

        val mapColors = MAP_COLOR_POINTS.map { mittel(it[0], it[1]) }
        val modeHint = detectModeFromColors(mapColors)

        val (redPanel, bluePanel) = panelCoverage(frame, ::x0, ::y0)
        if (rotN < redNeeded || blauN < blueNeeded || redPanel < MIN_RED_PANEL || bluePanel < MIN_BLUE_PANEL) {
            return FrameAnalysisResult(
                gameRect = r, isDraftScreen = false, isBanPhase = false, isPickPhase = false,
                picks = emptyList(), bans = emptyList(), detectedFirstPick = null, detectedTurnTeam = null,
                modeColorHint = modeHint, mapHeaderNormalizedRect = null,
                diagnosticSummary = "$w×$h · R:$rotN B:$blauN · Fläche ${(redPanel * 100).toInt()}/${(bluePanel * 100).toInt()}",
            )
        }

        val ank = findAnchor(frame, ::x0, ::y0)
        fun X(gx: Double): Double = if (ank != null) x0(ank.ax * gx + ank.bx) else x0(gx)
        fun Y(gy: Double): Double = if (ank != null) y0(ank.ay * gy + ank.by) else y0(gy)

        // Map header pill X(905)..X(1265), Y(10)..Y(125), left of a top-right floating window.
        val mx0 = max(0.0, X(905.0) / w)
        val my0 = max(0.0, Y(10.0) / h)
        val mx1 = min(1.0, X(1265.0) / w)
        val my1 = min(1.0, Y(125.0) / h)
        val mapCrop = NormRect(mx0, my0, max(0.01, mx1 - mx0), max(0.01, my1 - my0))

        fun area(q: DoubleArray) = NormRect(X(q[0]) / w, Y(q[1]) / h, (X(q[2]) - X(q[0])) / w, (Y(q[3]) - Y(q[1])) / h)
        val areas = DraftAreas(
            picks = List(6) { listOf(area(pickRect(it)), area(checkRect(it))) },
            bans = List(6) { area(banRect(it)) },
            map = area(doubleArrayOf(908.0, 20.0, 1330.0, 118.0)),
        )

        val blueNameRects = ZEILE.map { rowY ->
            val nx0 = max(0.0, X(225.0) / w)
            val ny0 = max(0.0, Y(rowY + 136) / h)
            val nx1 = min(1.0, X(615.0) / w)
            val ny1 = min(1.0, Y(rowY + 208) / h)
            NormRect(nx0, ny0, max(0.01, nx1 - nx0), max(0.01, ny1 - ny0))
        }

        val mapTextVectors = listOf(0.0 to 0.0, -6.0 to 0.0, 6.0 to 0.0, 0.0 to -4.0, 0.0 to 4.0).map { (dx, dy) ->
            extractMapTextVector(frame, X(925.0 + dx), Y(68.0 + dy), X(1260.0 + dx), Y(112.0 + dy))
        }

        // The HUD may cover the right end of the box: read up to its edge (a cut name only scores lower).
        val nameEnd = occ.filter { it[0] < X(1330.0) && it[2] + 1.0 > X(908.0) && it[1] < Y(114.0) && it[3] + 1.0 > Y(66.0) }
            .minOfOrNull { it[0] - 1.0 } ?: X(1330.0)
        val mapNameText = SoftText.fromFrame(frame, X(908.0), nameEnd, Y(66.0), Y(114.0))

        val curCatalogVer = matcher.catalogVersion

        // 6 pick slots.
        val pickReadings = ArrayList<SlotReading>(6)
        val pickHidden = BooleanArray(6)
        for (i in 0 until 6) {
            val r0 = pickRect(i)
            val isBlue = i < 3
            val centerVec = extractFeatureVector(frame, X(r0[0]), Y(r0[1]), X(r0[2]), Y(r0[3]))
            if (hiddenFraction(X(r0[0]), Y(r0[1]), X(r0[2]), Y(r0[3])) > 0.25) {
                // Under the HUD: no information (neither empty nor a brawler), the tracker keeps what it had.
                pickHidden[i] = true
                pickReadings.add(SlotReading(false, false, 0.0, 0.0, null, 0f, centerVec, isHidden = true))
                continue
            }
            // Only the checkmark is covered: the portrait still shows the brawler, but not whether it is locked.
            val ck = checkRect(i)
            val checkHidden = hiddenFraction(X(ck[0]), Y(ck[1]), X(ck[2]), Y(ck[3])) > 0.25

            var t = 0
            var tf = 0
            val yStart = max(0, rnd(Y(r0[1])))
            val yEnd = min(h, rnd(Y(r0[3])))
            val xStart = max(0, rnd(X(r0[0])))
            val xEnd = min(w, rnd(X(r0[2])))
            var yy = yStart
            while (yy < yEnd) {
                var xx = xStart
                while (xx < xEnd) {
                    val j = (yy * w + xx) * 4
                    val rr = u(px, j); val gg = u(px, j + 1); val bb = u(px, j + 2)
                    t++
                    if (isBlue) {
                        if (bb > rr + 58 && bb > gg + 24 && rr < 135) tf++
                    } else {
                        if (rr > gg + 42 && rr > bb + 42 && gg < 85) tf++
                    }
                    xx += 4
                }
                yy += 4
            }
            val anteil = if (t > 0) tf.toDouble() / t else 0.0

            // Tight green checkmark ROI (real checkmarks 0.152…0.307, unlocked 0.000…0.005).
            val hk = if (checkHidden) 0.0 else greenRatio(frame, X(ck[0]), Y(ck[1]), X(ck[2]), Y(ck[3]))

            val hasPortraitChannels = ReferenceEngine.hasRealPortraitChannels(centerVec, isBlue)
            val slotDetail = slotColorStdDev(frame, X(r0[0]), Y(r0[1]), X(r0[2]), Y(r0[3]))
            val hasRealPortrait = hasPortraitChannels && slotDetail >= 21.0
            val fest = hk > 0.062 && anteil < 0.80 && hasRealPortrait
            val platzSim = ReferenceEngine.dotProduct(centerVec, PLATZ_VECTOR)
            val leer = !fest && (anteil > 0.62 || (anteil > 0.45 && platzSim > 0.62f) || !hasRealPortrait)

            var matchedKey: String? = null
            var matchScore = 0f
            if (!leer && hasRealPortrait) {
                val excludedForSlot = HashSet(lockedBanKeys)
                for ((slotIdx, lockedKey) in lockedPicksBySlot) if (slotIdx != i) excludedForSlot.add(lockedKey)

                val cacheKey = "p$i"
                val cached = slotMatchCache[cacheKey]
                if (cached != null && cached.version == curCatalogVer && cached.score >= 0.78f &&
                    cached.key !in excludedForSlot && ReferenceEngine.dotProduct(cached.vector, centerVec) > 0.985f
                ) {
                    matchedKey = cached.key
                    matchScore = cached.score
                } else {
                    // Stage 1: 9-shift grid (`f.mehr()`).
                    val shifts = ArrayList<FloatArray>(9)
                    shifts.add(centerVec)
                    val dx = (r0[2] - r0[0]) * 0.04
                    for (a in doubleArrayOf(-1.0, 0.0, 1.0)) for (b in doubleArrayOf(-1.0, 0.0, 1.0)) {
                        if (a == 0.0 && b == 0.0) continue
                        shifts.add(extractFeatureVector(frame, X(r0[0] + a * dx), Y(r0[1] + b * 6.0), X(r0[2] + a * dx), Y(r0[3] + b * 6.0)))
                    }
                    matcher.matchPick(shifts, isBlue, excludedForSlot)?.let { matchedKey = it.key; matchScore = it.score }
                    // Stage 2: wider 16 outer shifts if nil or borderline.
                    if (matchedKey == null || matchScore < 0.66f) {
                        val wide = ArrayList<FloatArray>(16)
                        for (a in doubleArrayOf(-2.0, -1.0, 0.0, 1.0, 2.0)) for (b in doubleArrayOf(-2.0, -1.0, 0.0, 1.0, 2.0)) {
                            if (abs(a) != 2.0 && abs(b) != 2.0) continue
                            wide.add(extractFeatureVector(frame, X(r0[0] + a * dx), Y(r0[1] + b * 6.0), X(r0[2] + a * dx), Y(r0[3] + b * 6.0)))
                        }
                        val m2 = matcher.matchPick(wide, isBlue, excludedForSlot)
                        if (m2 != null && m2.score > matchScore) { matchedKey = m2.key; matchScore = m2.score }
                    }
                    // iOS 51eb83a: a big locked pick portrait beats a small ban icon. If the ban list wrongly holds
                    // this brawler (Amber's ban read as BROCK via b2), retry without ban exclusions and accept only a
                    // clearly strong hit; the tracker's uniqueness rule then drops the weaker, wrong ban.
                    if (fest && (matchedKey == null || matchScore < 0.66f) && lockedBanKeys.isNotEmpty()) {
                        val pickOnly = HashSet<String>()
                        for ((slotIdx, lockedKey) in lockedPicksBySlot) if (slotIdx != i) pickOnly.add(lockedKey)
                        val m3 = matcher.matchPick(shifts, isBlue, pickOnly)
                        if (m3 != null && m3.key in lockedBanKeys && m3.score >= 0.85f && m3.score - m3.secondScore >= 0.12f) {
                            matchedKey = m3.key
                            matchScore = m3.score
                        }
                    }
                    val mk = matchedKey
                    if (mk != null) slotMatchCache[cacheKey] = CacheEntry(curCatalogVer, centerVec, mk, matchScore)
                    else slotMatchCache.remove(cacheKey)
                }
            }
            pickReadings.add(SlotReading(leer, fest, anteil, hk, matchedKey, matchScore, centerVec, isHidden = checkHidden))
        }

        // Header color check (`kopf`, Build 529 + 658).
        val kopf = readHeader(frame, ::X, ::Y)
        val pickKopf = kopf.first < 0.03 && kopf.second > 0.02
        val banKopf = kopf.first >= 0.03
        val visiblePicks = pickReadings.filterIndexed { i, _ -> !pickHidden[i] }
        val allPicksEmpty = visiblePicks.all { it.isEmpty }
        val hasLockedPick = pickReadings.any { it.isLocked }
        val hasRedPickOrHover = pickReadings.withIndex().any { (i, p) -> i >= 3 && !pickHidden[i] && !p.isEmpty }
        // A pick we already know is under the window: the visible rest being empty does not mean a new draft.
        val knownPickHidden = (0 until 6).any { pickReadings[it].isHidden && it in lockedPicksBySlot }
        val isBanPhase = !hasLockedPick && !hasRedPickOrHover && ((allPicksEmpty && !pickKopf && !knownPickHidden) || banKopf)

        // 6 ban slots.
        val banReadings = ArrayList<BanReading>(6)
        for (i in 0 until 6) {
            val r0 = banRect(i)
            val bw = r0[2] - r0[0]
            val bh = r0[3] - r0[1]
            // The small icons differ in few pixels: with an edge of our window over one it looked like another brawler.
            if (hiddenFraction(X(r0[0]), Y(r0[1]), X(r0[2]), Y(r0[3])) > 0.05) {
                banReadings.add(BanReading(true, false, 0.0, null, 0f, FloatArray(0)))
                continue
            }
            val ix = doubleArrayOf(r0[0], r0[1], r0[0] + bw * 0.72, r0[1] + bh * 0.8)
            val syRatio = redBanRatio(frame, X(r0[0] + bw * 0.5), Y(r0[1] + bh * 0.4), X(r0[2] + 12), Y(r0[3] + 12))
            val hasSym = syRatio > 0.105

            val banDetail = slotColorStdDev(frame, X(r0[0] + 6), Y(r0[1] + 6), X(r0[2] - 6), Y(r0[3] - 6))
            var isEmpty = !hasSym
            if (!hasSym && isBanPhase) {
                var t = 0; var c = 0
                val ys = max(0, rnd(Y(r0[1] + 6)))
                val ye = min(h, rnd(Y(r0[3] - 6)))
                val xs = max(0, rnd(X(r0[0] + 6)))
                val xe = min(w, rnd(X(r0[2] - 6)))
                var yy = ys
                while (yy < ye) {
                    var xx = xs
                    while (xx < xe) {
                        val j = (yy * w + xx) * 4
                        t++
                        val isBlueBg = u(px, j + 2) > 170 && u(px, j + 2) > u(px, j) + 80 && u(px, j + 1) < 140
                        val isRedBg = bgRot(px, j)
                        if (!(if (i < 3) isBlueBg else isRedBg)) c++
                        xx += 3
                    }
                    yy += 3
                }
                val iconRatio = if (t > 0) c.toDouble() / t else 0.0
                isEmpty = !(iconRatio > 0.34 && banDetail >= 23.0)
            }

            val centerVec = extractFeatureVector(frame, X(ix[0]), Y(ix[1]), X(ix[2]), Y(ix[3]))
            val hasBanPortrait = ReferenceEngine.hasRealPortraitChannels(centerVec, i < 3) && banDetail >= 20.0
            if (!hasBanPortrait) isEmpty = true
            var matchedKey: String? = null
            var matchScore = 0f
            if (!isEmpty) {
                val cacheKey = "b$i"
                val excludedPicks = lockedPicksBySlot.values.toSet()
                val cached = slotMatchCache[cacheKey]
                val miss = banMisses[i]
                if (miss != null && miss.version == curCatalogVer && miss.key == excludedPicks.sorted().joinToString() &&
                    ReferenceEngine.dotProduct(miss.vector, centerVec) > 0.985f
                ) {
                    // Same picture, already compared without a clear result: stays open.
                } else if (cached != null && cached.version == curCatalogVer && cached.score >= 0.78f &&
                    cached.key !in excludedPicks && ReferenceEngine.dotProduct(cached.vector, centerVec) > 0.985f
                ) {
                    matchedKey = cached.key
                    matchScore = cached.score
                } else {
                    val aligned = matcher.matchBanAligned(i < 3, excludedPicks) { dx, dy, g ->
                        extractFeatureVector(
                            frame, X(ix[0] + dx), Y(ix[1] + dy),
                            X(ix[0] + dx + (ix[2] - ix[0]) * g), Y(ix[1] + dy + (ix[3] - ix[1]) * g),
                        )
                    }
                    if (aligned != null) {
                        matchedKey = aligned.key
                        matchScore = aligned.score
                    } else {
                        // Nothing clear: the older per-source rules may still name it.
                        val quick = matcher.matchBan(listOf(centerVec), isBlueSide = i < 3, excludedKeys = excludedPicks)
                        if (quick != null && quick.score >= 0.90f) {
                            matchedKey = quick.key
                            matchScore = quick.score
                        } else {
                            val shifts = ArrayList<FloatArray>(21)
                            shifts.add(centerVec)
                            for (a in doubleArrayOf(-12.0, -6.0, 0.0, 6.0, 12.0)) for (b in doubleArrayOf(-8.0, -2.0, 4.0, 10.0)) {
                                if (a == 0.0 && b == 0.0) continue
                                shifts.add(extractFeatureVector(frame, X(ix[0] + a), Y(ix[1] + b), X(ix[2] + a), Y(ix[3] + b)))
                            }
                            val fullShifts = ArrayList<FloatArray>(12)
                            val fx0 = r0[0] + 4.0; val fy0 = r0[1] + 4.0; val fx1 = r0[2] - 4.0; val fy1 = r0[3] - 4.0
                            for (da in doubleArrayOf(-6.0, 0.0, 6.0)) for (db in doubleArrayOf(-6.0, 0.0, 6.0)) {
                                fullShifts.add(extractFeatureVector(frame, X(fx0 + da), Y(fy0 + db), X(fx1 + da), Y(fy1 + db)))
                            }
                            fullShifts.add(extractFeatureVector(frame, X(r0[0] + 2.0), Y(r0[1] + 2.0), X(r0[0] + bw * 0.80), Y(r0[1] + bh * 0.80)))
                            matcher.matchBan(shifts, fullShifts, i < 3, excludedPicks)?.let { matchedKey = it.key; matchScore = it.score }
                        }
                    }
                    val mk = matchedKey
                    if (mk != null) {
                        slotMatchCache[cacheKey] = CacheEntry(curCatalogVer, centerVec, mk, matchScore)
                        banMisses[i] = null
                    } else {
                        slotMatchCache.remove(cacheKey)
                        banMisses[i] = CacheEntry(curCatalogVer, centerVec, excludedPicks.sorted().joinToString(), 0f)
                    }
                }
            }
            // `live-kern.js:383` (`b.fest = b.sym`): lock a ban only once the red badge is present.
            banReadings.add(BanReading(isEmpty, hasBanPortrait && hasSym, syRatio, matchedKey, matchScore, centerVec))
        }

        val isStreamSubRect = r.w < w * 0.90 || r.h < h * 0.85
        val layoutTag = if (isStreamSubRect) {
            if (r.isWidePhone) "Stream (Phone)" else "Stream (iPad)"
        } else {
            if (r.isWidePhone) "Phone" else "iPad"
        }

        if (isBanPhase) {
            // Build 639: First Pick from blue row digits (1/2 in row 0, 5/6 in row 2).
            val zb1 = readBanZiffer(frame, ::X, ::Y, ZEILE[0])
            val zb3 = readBanZiffer(frame, ::X, ::Y, ZEILE[2])
            val f1 = zb1?.let { if (it <= 0.2) TeamColor.BLUE else if (it >= 0.35 && it <= 0.7) TeamColor.RED else null }
            val f3 = zb3?.let { if (it >= 0.7) TeamColor.RED else if (it <= 0.55) TeamColor.BLUE else null }
            val erstB = if (f1 != null && f3 != null) (if (f1 == f3) f1 else null) else (f3 ?: f1)
            val banMatched = banReadings.count { it.matchedKey != null }
            return FrameAnalysisResult(
                gameRect = r, isDraftScreen = true, isBanPhase = true, isPickPhase = false,
                picks = emptyList(), bans = banReadings, detectedFirstPick = erstB, detectedTurnTeam = null,
                modeColorHint = modeHint, mapHeaderNormalizedRect = mapCrop,
                blueNameNormalizedRects = blueNameRects, mapTextVectors = mapTextVectors, mapNameText = mapNameText, areas = areas, hasBanHeader = banKopf,
                diagnosticSummary = "$layoutTag $w×$h · Ban-Phase · Bans:$banMatched/6 · R:$rotN B:$blauN",
            )
        }

        // Pick phase: First Pick via digit 5 vs 6 in the 3rd blue row (`ziffer`).
        val blueRow3Locked = pickReadings.size >= 3 && (pickReadings[2].isLocked || pickReadings[2].isHidden)
        val digit = if (blueRow3Locked) null else readPickDigit5Or6(frame, ::X, ::Y)
        // Locked = seen now, or known from before and covered by the window. An unknown covered slot makes the
        // count worthless: no First Pick and no turn may be derived from it.
        fun fest(i: Int) = pickReadings[i].isLocked || (pickReadings[i].isHidden && i in lockedPicksBySlot)
        val countKnown = (0 until 6).none { pickReadings[it].isHidden && it !in lockedPicksBySlot }
        val festA = (0 until 3).count(::fest)
        val festB = (3 until 6).count(::fest)
        val nF = festA + festB

        // Android addition: the pick-order badge of the first blue row stays visible in the pick phase
        // ("1" = Blue picks first, "2" = Red). Phones in solo queue often show no badge in row 3 (no 5/6),
        // so this is the fallback before the 5-lock rule.
        val zb1 = if (digit == null && !pickReadings[0].isHidden) readBanZiffer(frame, ::X, ::Y, ZEILE[0]) else null
        val rowOneFp = zb1?.let { if (it <= 0.2) TeamColor.BLUE else if (it >= 0.35 && it <= 0.7) TeamColor.RED else null }
        val fp: TeamColor? = when {
            countKnown && nF == 1 -> if (festA == 1) TeamColor.BLUE else TeamColor.RED
            countKnown && nF == 3 && abs(festA - festB) == 1 -> if (festA > festB) TeamColor.RED else TeamColor.BLUE
            digit != null -> if (digit == 5) TeamColor.BLUE else TeamColor.RED
            rowOneFp != null -> rowOneFp
            countKnown && nF == 5 && abs(festA - festB) == 1 -> if (festA > festB) TeamColor.BLUE else TeamColor.RED
            else -> null
        }
        val zug: TeamColor? = if (fp != null && countKnown && nF < 6) {
            val lp = fp.opponent
            listOf(fp, lp, lp, fp, fp, lp)[nF]
        } else null

        val matchedPicks = pickReadings.count { it.matchedKey != null }
        val matchedBans = banReadings.count { it.matchedKey != null }
        return FrameAnalysisResult(
            gameRect = r, isDraftScreen = true, isBanPhase = false, isPickPhase = true,
            picks = pickReadings, bans = banReadings, detectedFirstPick = fp, detectedTurnTeam = zug,
            modeColorHint = modeHint, mapHeaderNormalizedRect = mapCrop,
            blueNameNormalizedRects = blueNameRects, mapTextVectors = mapTextVectors, mapNameText = mapNameText, areas = areas,
            diagnosticSummary = "$layoutTag $w×$h · Pick-Phase · P:$matchedPicks/6 B:$matchedBans/6 · Ank:${if (ank != null) "OK" else "–"} · FP:${digit ?: zb1?.let { "z%.2f".format(it) } ?: "–"}",
        )
    }

    // ── Anchor, feature vectors & helpers ──

    private fun findAnchor(frame: RgbaFrame, X: (Double) -> Double, Y: (Double) -> Double): DraftAnchor? {
        val w = frame.width
        val h = frame.height
        val px = frame.pixels
        fun pixelIndex(gx: Double, gy: Double): Int? {
            val x = rnd(X(gx)); val y = rnd(Y(gy))
            if (x < 0 || y < 0 || x >= w || y >= h) return null
            return (y * w + x) * 4
        }

        var kanten = ArrayList<DoubleArray>()
        var drin = false
        var start = 0.0
        var lauf = 0
        var x = 20.0
        while (x < 740.0) {
            val i = pixelIndex(x, 935.0)
            if (i != null) {
                if (!bgRot(px, i)) {
                    if (!drin) { drin = true; start = x }
                    lauf = 0
                } else if (drin) {
                    lauf++
                    if (lauf >= 3) {
                        drin = false
                        val e = x - 6.0
                        if (e - start > 110.0 && e - start < 260.0) kanten.add(doubleArrayOf(start, e))
                    }
                }
            }
            x += 2.0
        }
        if (kanten.size < 3) return null
        kanten = ArrayList(kanten.take(3))

        var sxs = 0.0; var sys = 0.0; var sxx = 0.0; var sxy = 0.0; var n = 0.0
        for (j in 0 until 3) {
            val pairs = listOf(ROT_BOXES[j][0] to kanten[j][0], ROT_BOXES[j][1] to kanten[j][1])
            for ((t, m) in pairs) { sxs += t; sys += m; sxx += t * t; sxy += t * m; n += 1 }
        }
        val denom = n * sxx - sxs * sxs
        if (denom == 0.0) return null
        val ax = (n * sxy - sxs * sys) / denom
        val bx = (sys - ax * sxs) / n
        if (!(ax > 0.85 && ax < 1.15)) return null

        val unten = ArrayList<Double>()
        for (k in kanten) {
            val gx = k[0] + 10.0
            var lauf2 = 0
            for (y in 950 until 1090) {
                val i2 = pixelIndex(gx, y.toDouble()) ?: break
                if (bgRot(px, i2)) {
                    lauf2++
                    // Android fix (see suchRectBreit): red rows inside a red portrait are not the box bottom.
                    if (lauf2 >= 3 && mostlyBackground(30) { k -> pixelIndex(gx, (y - 2 + k).toDouble())?.let { bgRot(px, it) } }) {
                        unten.add((y - 2).toDouble()); break
                    }
                } else {
                    lauf2 = 0
                }
            }
        }
        unten.sort()
        val uu = if (unten.isEmpty()) null else unten[(unten.size - 1) / 2]
        val ay = if (uu != null) ax else 1.0
        val by = if (uu != null) uu - ax * 1023.0 else 0.0
        return DraftAnchor(ax, bx, ay, by)
    }

    private fun greenRatio(frame: RgbaFrame, x0: Double, y0: Double, x1: Double, y1: Double): Double {
        val w = frame.width; val h = frame.height; val px = frame.pixels
        val xs = max(0, rnd(x0)); val xe = min(w, rnd(x1))
        val ys = max(0, rnd(y0)); val ye = min(h, rnd(y1))
        if (xe <= xs || ye <= ys) return 0.0
        var t = 0; var c = 0
        for (y in ys until ye) {
            val rowBase = y * w
            for (x in xs until xe) {
                val i = (rowBase + x) * 4
                val r = u(px, i); val g = u(px, i + 1); val b = u(px, i + 2)
                t++
                if (g > 110 && g - r > 32 && g - b > 40 && r < 205) c++
            }
        }
        return if (t > 0) c.toDouble() / t else 0.0
    }

    /** Mean RGB standard deviation in a slot (rich portraits vs flat / gradient boxes). */
    private fun slotColorStdDev(frame: RgbaFrame, x0: Double, y0: Double, x1: Double, y1: Double): Double {
        val w = frame.width; val h = frame.height; val px = frame.pixels
        val xs = max(0, rnd(x0)); val xe = min(w, rnd(x1))
        val ys = max(0, rnd(y0)); val ye = min(h, rnd(y1))
        if (xe <= xs + 4 || ye <= ys + 4) return 0.0
        val stepX = max(2, (xe - xs) / 14)
        val stepY = max(2, (ye - ys) / 14)
        var n = 0.0
        var sr = 0.0; var sg = 0.0; var sb = 0.0
        var sr2 = 0.0; var sg2 = 0.0; var sb2 = 0.0
        var y = ys
        while (y < ye) {
            val rowBase = y * w
            var x = xs
            while (x < xe) {
                val i = (rowBase + x) * 4
                val r = u(px, i).toDouble(); val g = u(px, i + 1).toDouble(); val b = u(px, i + 2).toDouble()
                sr += r; sg += g; sb += b
                sr2 += r * r; sg2 += g * g; sb2 += b * b
                n += 1
                x += stepX
            }
            y += stepY
        }
        if (n <= 4) return 0.0
        val vr = max(0.0, sr2 / n - (sr / n) * (sr / n))
        val vg = max(0.0, sg2 / n - (sg / n) * (sg / n))
        val vb = max(0.0, sb2 / n - (sb / n) * (sb / n))
        return (sqrt(vr) + sqrt(vg) + sqrt(vb)) / 3.0
    }

    private fun redBanRatio(frame: RgbaFrame, x0: Double, y0: Double, x1: Double, y1: Double): Double {
        val w = frame.width; val h = frame.height; val px = frame.pixels
        val xs = max(0, rnd(x0)); val xe = min(w, rnd(x1))
        val ys = max(0, rnd(y0)); val ye = min(h, rnd(y1))
        if (xe <= xs || ye <= ys) return 0.0
        var t = 0; var c = 0
        for (y in ys until ye) {
            val rowBase = y * w
            for (x in xs until xe) {
                val i = (rowBase + x) * 4
                val r = u(px, i); val g = u(px, i + 1); val b = u(px, i + 2)
                t++
                if (r > 185 && g < 92 && b < 102 && (r - g) > 95) c++
            }
        }
        return if (t > 0) c.toDouble() / t else 0.0
    }

    /** @return (yellow ratio, white/red text ratio) of the top-left header. */
    private fun readHeader(frame: RgbaFrame, X: (Double) -> Double, Y: (Double) -> Double): Pair<Double, Double> {
        val w = frame.width; val h = frame.height; val px = frame.pixels
        val ys = max(0, rnd(Y(32.0))); val ye = min(h, rnd(Y(100.0)))
        val xs = max(0, rnd(X(12.0))); val xe = min(w, rnd(X(560.0)))
        var t = 0; var ge = 0; var sc = 0
        val yellowAt = BooleanArray(11)
        var y = ys
        while (y < ye) {
            var x = xs
            while (x < xe) {
                val j = (y * w + x) * 4
                val r0 = u(px, j); val g0 = u(px, j + 1); val b0 = u(px, j + 2)
                t++
                if (r0 > 200 && g0 > 150 && b0 < 90 && r0 - b0 > 130) {
                    ge++
                    yellowAt[((x - xs) * 11 / max(1, xe - xs)).coerceIn(0, 10)] = true
                } else if (min(r0, min(g0, b0)) > 215 || (r0 > 200 && g0 < 90 && b0 < 90)) {
                    sc++
                }
                x += 2
            }
            y += 2
        }
        if (t == 0) return 0.0 to 0.0
        // "BAN A BRAWLER" is long; a yellow emoji in the name of a player is not.
        val yellow = if (yellowAt.count { it } >= 4) ge.toDouble() / t else 0.0
        return yellow to sc.toDouble() / t
    }

    /** `banZiffer` (Build 639): First Pick during the ban phase. */
    private fun readBanZiffer(frame: RgbaFrame, X: (Double) -> Double, Y: (Double) -> Double, y0: Double): Double? {
        val w = frame.width; val h = frame.height; val px = frame.pixels
        fun isWhite(gx: Int, gy: Int): Boolean {
            val x = rnd(X(gx.toDouble())); val y = rnd(Y(gy.toDouble()))
            if (x < 0 || y < 0 || x >= w || y >= h) return false
            val j = (y * w + x) * 4
            return min(u(px, j), min(u(px, j + 1), u(px, j + 2))) > 200
        }
        fun isDark(gx: Int, gy: Int): Boolean {
            val x = rnd(X(gx.toDouble())); val y = rnd(Y(gy.toDouble()))
            if (x < 0 || y < 0 || x >= w || y >= h) return false
            val j = (y * w + x) * 4
            return max(u(px, j), max(u(px, j + 1), u(px, j + 2))) < 100
        }

        val ya = (y0 + 135).toInt()
        val yb = (y0 + 210).toInt()
        val cols = ArrayList<Int>()
        for (gx in 600 until 770) {
            var white = 0
            var dark = 0
            for (gy in ya until yb) if (isWhite(gx, gy)) white++ else if (isDark(gx, gy)) dark++
            // Columns through the digit itself count too, otherwise the box splits into two halves (website Build 868).
            val n = white.toDouble() / (yb - ya)
            val d = dark.toDouble() / (yb - ya)
            if (n > 0.35 || (n > 0.14 && n + d > 0.65)) cols.add(gx)
        }
        if (cols.isEmpty()) return null

        val runs = ArrayList<IntArray>()
        var a = cols[0]
        var pv = a
        for (c in cols.drop(1)) {
            if (c != pv + 1) { runs.add(intArrayOf(a, pv)); a = c }
            pv = c
        }
        runs.add(intArrayOf(a, pv))
        // Swift `max(by:)` returns the last of equal maxima.
        var bx = runs[0]
        for (rr in runs) if ((rr[1] - rr[0]) >= (bx[1] - bx[0])) bx = rr
        if (bx[1] - bx[0] < 35) return null

        val cx = (bx[0] + bx[1]) / 2.0
        val cy = (ya + yb) / 2.0
        val stride = 1000
        val darkSet = HashSet<Int>()
        for (gy in (ya - 10) until (yb + 10)) for (gx in bx[0]..bx[1]) if (isDark(gx, gy)) darkSet.add(gy * stride + gx)

        // Components: iterate in a deterministic order (Swift Set order is unspecified; the nearest
        // component wins either way, ties are practically impossible).
        val seen = HashSet<Int>()
        var bestComp: List<IntArray>? = null
        var bestDist = Double.MAX_VALUE
        for (key in darkSet.sorted()) {
            if (key in seen) continue
            val comp = ArrayList<IntArray>()
            val stack = ArrayDeque<Int>()
            stack.addLast(key)
            seen.add(key)
            while (stack.isNotEmpty()) {
                val q = stack.removeLast()
                val qy = q / stride; val qx = q % stride
                comp.add(intArrayOf(qx, qy))
                for (d in NEIGHBORS) {
                    val nk = (qy + d[1]) * stride + (qx + d[0])
                    if (nk in darkSet && nk !in seen) { seen.add(nk); stack.addLast(nk) }
                }
            }
            if (comp.size < 25) continue
            var x0c = Int.MAX_VALUE; var x1c = -1; var sxs = 0.0; var sys = 0.0
            for (c in comp) { x0c = min(x0c, c[0]); x1c = max(x1c, c[0]); sxs += c[0]; sys += c[1] }
            if (x0c <= bx[0] || x1c >= bx[1]) continue
            val dd = (sxs / comp.size - cx).pow(2) + (sys / comp.size - cy).pow(2)
            if (dd < bestDist) { bestDist = dd; bestComp = comp }
        }

        val comp = bestComp ?: return null
        val compSet = HashSet<Int>()
        var zx0 = Int.MAX_VALUE; var zx1 = -1; var zy0 = Int.MAX_VALUE; var zy1 = -1
        for (c in comp) {
            compSet.add(c[1] * stride + c[0])
            zx0 = min(zx0, c[0]); zx1 = max(zx1, c[0])
            zy0 = min(zy0, c[1]); zy1 = max(zy1, c[1])
        }
        val zw = zx1 - zx0 + 1
        val zh = zy1 - zy0 + 1
        if (zh < 15 || zw < 6) return null

        var t = 0; var cnt = 0
        val gyStart = zy0 + (zh * 0.55).toInt()
        val gyEnd = zy0 + (zh * 0.8).toInt()
        val gxEnd = zx0 + (zw * 0.3).toInt()
        if (gyStart <= gyEnd && zx0 <= gxEnd) {
            for (gy in gyStart..gyEnd) for (gx in zx0..gxEnd) {
                t++
                if ((gy * stride + gx) in compSet) cnt++
            }
        }
        return if (t > 0) cnt.toDouble() / t else null
    }

    /** `ziffer` (`live-kern.js` line 392): digit 5 (Blue first pick) vs 6 (Red first pick). */
    private fun readPickDigit5Or6(frame: RgbaFrame, X: (Double) -> Double, Y: (Double) -> Double): Int? {
        val w = frame.width; val h = frame.height; val px = frame.pixels
        val x0 = max(0, rnd(X(655.0))); val x1 = min(w, rnd(X(715.0)))
        val y0 = max(0, rnd(Y(700.0))); val y1 = min(h, rnd(Y(760.0)))
        if (x1 <= x0 || y1 <= y0) return null

        var pts = 0
        var minx = Int.MAX_VALUE; var maxx = -1; var miny = Int.MAX_VALUE; var maxy = -1
        for (y in y0 until y1) for (x in x0 until x1) {
            val j = (y * w + x) * 4
            if (min(u(px, j), min(u(px, j + 1), u(px, j + 2))) > 175) {
                pts++
                minx = min(minx, x); maxx = max(maxx, x)
                miny = min(miny, y); maxy = max(maxy, y)
            }
        }
        val whiteRatio = pts.toDouble() / max(1, (x1 - x0) * (y1 - y0))

        // Active row badge inverts to a white box with a black digit: use the dark-on-white reader.
        if (whiteRatio > 0.45) {
            val zb3 = readBanZiffer(frame, X, Y, ZEILE[2]) ?: return null
            if (zb3 >= 0.70) return 6
            if (zb3 <= 0.55) return 5
            return null
        }

        val bw = maxx - minx + 1
        val bh = maxy - miny + 1
        if (pts < 40 || whiteRatio < 0.05 || bw < 6 || bh < 10 || bh.toDouble() > (y1 - y0) * 0.92) return null

        var t = 0; var c = 0
        var yy = miny + bh * 0.55
        val yyEnd = miny + bh * 0.72
        val xxEnd = minx + bw * 0.35
        while (yy < yyEnd) {
            var xx = minx.toDouble()
            while (xx < xxEnd) {
                val ix = rnd(xx); val iy = rnd(yy)
                if (ix >= 0 && iy >= 0 && ix < w && iy < h) {
                    val j2 = (iy * w + ix) * 4
                    t++
                    if (min(u(px, j2), min(u(px, j2 + 1), u(px, j2 + 2))) > 175) c++
                }
                xx += 1
            }
            yy += 1
        }
        if (t == 0) return null
        val q = c.toDouble() / t
        if (q > 0.6) return 6
        if (q < 0.3) return 5
        return null
    }

    private class Probe(val x: Double, val y: Double, val c: String)

    companion object {
        private const val REF_W = 2000.0
        private const val REF_H = 1397.0
        private const val REF_ASPECT = 1397.0 / 2000.0
        private const val GRID = 10

        private val ZEILE = doubleArrayOf(130.0, 344.0, 557.0)
        private val BLUE_BAN_X = doubleArrayOf(625.0, 613.0, 600.0)
        private val ROT_BOXES = arrayOf(doubleArrayOf(71.0, 246.0), doubleArrayOf(276.0, 464.0), doubleArrayOf(492.0, 667.0))
        private const val ROT_Y0 = 849.0
        private const val ROT_Y1 = 1021.0
        private val RED_BAN_CENTERS = doubleArrayOf(156.0, 370.0, 583.0)

        private val PROBEN = listOf(
            Probe(583.0, 729.0, "b"), Probe(600.0, 300.0, "b"), Probe(560.0, 520.0, "b"),
            Probe(312.0, 1198.0, "r"), Probe(104.0, 1354.0, "r"), Probe(625.0, 1302.0, "r"),
            Probe(400.0, 1330.0, "r"), Probe(312.0, 21.0, "s"), Probe(150.0, 21.0, "s"),
        )

        private val KANTEN = listOf(
            Probe(300.0, 740.0, "b"), Probe(300.0, 830.0, "r"), Probe(600.0, 740.0, "b"), Probe(600.0, 830.0, "r"),
            Probe(640.0, 1200.0, "r"), Probe(760.0, 1200.0, "!r"), Probe(640.0, 600.0, "b"), Probe(760.0, 600.0, "!b"),
            Probe(600.0, 160.0, "b"), Probe(600.0, 95.0, "!b"), Probe(40.0, 1200.0, "r"), Probe(1100.0, 1100.0, "!r"),
        )

        /** Mode color probes strictly left of a top-right floating window (x ≤ 1235). */
        private val MAP_COLOR_POINTS = arrayOf(
            doubleArrayOf(820.0, 40.0), doubleArrayOf(885.0, 108.0), doubleArrayOf(925.0, 30.0),
            doubleArrayOf(1180.0, 118.0), doubleArrayOf(1190.0, 42.0), doubleArrayOf(1235.0, 65.0),
        )

        private const val MIN_RED_PANEL = 0.45
        private const val MIN_BLUE_PANEL = 0.12

        private val RED_POINTS = arrayOf(
            doubleArrayOf(312.0, 1198.0), doubleArrayOf(104.0, 1354.0), doubleArrayOf(625.0, 1302.0),
            doubleArrayOf(400.0, 1330.0), doubleArrayOf(180.0, 1160.0), doubleArrayOf(540.0, 1210.0),
        )
        private val PHONE_RED_POINTS = arrayOf(
            doubleArrayOf(262.0, 1000.0), doubleArrayOf(470.0, 1000.0), doubleArrayOf(40.0, 900.0), doubleArrayOf(262.0, 950.0),
        )
        private val BLUE_POINTS = arrayOf(
            doubleArrayOf(583.0, 729.0), doubleArrayOf(470.0, 430.0), doubleArrayOf(470.0, 640.0), doubleArrayOf(600.0, 300.0),
            doubleArrayOf(560.0, 520.0), doubleArrayOf(560.0, 730.0), doubleArrayOf(520.0, 180.0), doubleArrayOf(520.0, 395.0),
            doubleArrayOf(520.0, 605.0),
        )
        private val NEIGHBORS = arrayOf(intArrayOf(1, 0), intArrayOf(-1, 0), intArrayOf(0, 1), intArrayOf(0, -1))

        /** Empty `?` placeholder vector (`PLATZ`, `live-kern.js` line 11). */
        private val PLATZ_VECTOR: FloatArray = listOf(
            "-0.029,-0.031,0.034,0.022,0.022,0.108,0.022,0.022,0.108,0.022,0.022,0.108,0.022,0.022,0.108,0.017,0.017,0.101,-0.061,-0.065,-0.012,-0.073,-0.077,-0.029,-0.073,-0.077,-0.029,-0.073,-0.077,-0.029",
            "0.018,0.018,0.103,0.022,0.022,0.108,-0.008,-0.009,0.065,-0.003,-0.004,0.072,0.015,0.014,0.098,0.022,0.022,0.108,-0.013,-0.015,0.057,-0.073,-0.077,-0.029,-0.073,-0.077,-0.029,-0.073,-0.077,-0.029",
            "0.022,0.022,0.108,-0.007,-0.008,0.067,-0.073,-0.077,-0.028,-0.073,-0.077,-0.029,-0.046,-0.049,0.011,0.022,0.022,0.108,0.017,0.017,0.101,-0.072,-0.077,-0.028,-0.073,-0.077,-0.029,-0.073,-0.077,-0.029",
            "0.022,0.022,0.108,-0.046,-0.05,0.01,-0.056,-0.06,-0.004,-0.053,-0.057,0,-0.073,-0.077,-0.029,0.001,0,0.078,0.022,0.022,0.108,-0.054,-0.057,-0.001,-0.073,-0.077,-0.029,-0.073,-0.077,-0.029",
            "0.022,0.022,0.108,0.017,0.017,0.101,0.013,0.012,0.095,-0.01,-0.011,0.062,-0.073,-0.077,-0.029,0.002,0.002,0.08,0.022,0.022,0.108,-0.045,-0.048,0.012,-0.073,-0.077,-0.029,-0.073,-0.077,-0.029",
            "0.022,0.022,0.108,0.022,0.022,0.108,-0.036,-0.038,0.025,-0.064,-0.068,-0.017,-0.034,-0.037,0.027,0.022,0.022,0.108,0.022,0.022,0.108,-0.049,-0.052,0.006,-0.073,-0.077,-0.029,-0.073,-0.077,-0.029",
            "0.022,0.022,0.108,0.022,0.022,0.108,-0.017,-0.018,0.053,-0.013,-0.014,0.058,0.022,0.022,0.108,0.022,0.022,0.108,0.022,0.022,0.108,-0.063,-0.066,-0.014,-0.073,-0.077,-0.029,-0.073,-0.077,-0.029",
            "0.022,0.022,0.108,0.022,0.022,0.108,-0.048,-0.052,0.007,-0.035,-0.037,0.026,0.022,0.022,0.108,0.022,0.022,0.108,0.006,0.005,0.085,-0.073,-0.077,-0.029,-0.073,-0.077,-0.029,-0.073,-0.077,-0.029",
            "0.004,0.004,0.083,0.022,0.022,0.108,0.022,0.022,0.108,0.019,0.019,0.104,0.022,0.022,0.108,0.022,0.022,0.108,-0.034,-0.036,0.028,-0.063,-0.066,-0.014,-0.073,-0.077,-0.029,-0.073,-0.077,-0.029",
            "-0.048,-0.052,0.007,0.022,0.022,0.109,0.022,0.022,0.108,0.022,0.022,0.108,0.022,0.022,0.108,0.002,0.001,0.079,-0.041,-0.044,0.016,-0.013,-0.015,0.058,-0.073,-0.077,-0.029,-0.073,-0.077,-0.029",
        ).joinToString(",").split(",").map { it.toFloat() }.toFloatArray()
        private const val REALIGN_EVERY = 10
        /** [phoneRect], in heights of the screen; measured on the phone pictures of the tests. */
        private const val PHONE_TOP = -0.0015
        private const val PHONE_WIDTH = 1.7765
        private const val PHONE_HEIGHT = 1.241
        private const val PHONE_LEFT_STEP = 0.004
        private const val PHONE_LEFT_STEPS = 35

        private val EMPTY_RESULT = FrameAnalysisResult(
            gameRect = null, isDraftScreen = false, isBanPhase = false, isPickPhase = false,
            picks = emptyList(), bans = emptyList(), detectedFirstPick = null, detectedTurnTeam = null,
            modeColorHint = null, mapHeaderNormalizedRect = null,
        )

        /** Swift `Double.rounded()` (half away from zero), then truncate to Int. */
        internal fun rnd(d: Double): Int = if (d >= 0) floor(d + 0.5).toInt() else -floor(-d + 0.5).toInt()

        @Suppress("NOTHING_TO_INLINE")
        private inline fun u(px: ByteArray, i: Int): Int = px[i].toInt() and 0xFF

        private fun pickRect(index: Int): DoubleArray {
            if (index < 3) {
                val t = ZEILE[index]
                return doubleArrayOf(16.0, t + 26, 224.0, t + 193)
            }
            val q = ROT_BOXES[index - 3]
            return doubleArrayOf(q[0] + 6, ROT_Y0 + 4, q[1] - 6, ROT_Y1 - 22)
        }

        /** Green checkmark of a locked pick. */
        private fun checkRect(index: Int): DoubleArray {
            if (index < 3) return doubleArrayOf(692.0, ZEILE[index] + 130, 756.0, ZEILE[index] + 202)
            val q = ROT_BOXES[index - 3]
            return doubleArrayOf(q[1] - 56, 970.0, q[1] + 12, 1026.0)
        }

        private fun banRect(index: Int): DoubleArray {
            if (index < 3) {
                val t = ZEILE[index]
                val bx = BLUE_BAN_X[index]
                return doubleArrayOf(bx, t + 42, bx + 120, t + 135)
            }
            val c = RED_BAN_CENTERS[index - 3]
            return doubleArrayOf(c - 55, 995.0, c + 55, 1100.0)
        }

        /** ≥ 75 % of the `n` samples below an edge are background; samples off the frame (null) are not counted. */
        private inline fun mostlyBackground(n: Int, isBg: (Int) -> Boolean?): Boolean {
            var seen = 0; var bg = 0
            for (k in 0 until n) {
                val b = isBg(k) ?: break
                seen++
                if (b) bg++
            }
            return seen < 3 || bg >= seen * 0.75
        }

        private fun bgRot(px: ByteArray, idx: Int): Boolean {
            val r = u(px, idx); val g = u(px, idx + 1); val b = u(px, idx + 2)
            return r > 118 && r < 205 && g < 52 && b < 48 && r > g + 72 && r > b + 72
        }

        private fun teamBlau(r: Double, g: Double, b: Double) = b > 152 && b > r + 70 && b > g + 50
        private fun teamRot(r: Double, g: Double, b: Double) = r > 100 && r > g + 55 && r > b + 55 && g < 110

        private fun obenRot(px: ByteArray, w: Int, x: Int, y: Int): Boolean {
            val i = (y * w + x) * 4
            return u(px, i) in 73..189 && u(px, i + 1) < 52 && u(px, i + 2) < 52
        }

        private fun klasse(px: ByteArray, w: Int, x: Int, y: Int): String {
            val i = (y * w + x) * 4
            val r = u(px, i); val g = u(px, i + 1); val b = u(px, i + 2)
            if (b > r + 75 && b > 145) return "b"
            if (r > b + 45 && r > 110 && g < 108) return "r"
            if (max(r, max(g, b)) < 62) return "s"
            return ""
        }

        private fun probeMatches(px: ByteArray, w: Int, x: Int, y: Int, expected: String): Boolean {
            if (expected.startsWith("!")) return klasse(px, w, x, y) != expected.substring(1)
            val kl = klasse(px, w, x, y)
            return kl == expected || (expected == "s" && obenRot(px, w, x, y))
        }

        /** `feld(px, w, h, x0, y0, x1, y1)`: 10×10 RGB grid (300 floats), zero-mean, L2-normalized. */
        internal fun extractFeatureVector(frame: RgbaFrame, rawX0: Double, rawY0: Double, rawX1: Double, rawY1: Double): FloatArray {
            val g = GRID
            val w = frame.width
            val h = frame.height
            val px = frame.pixels
            val x0 = max(0, rnd(rawX0)); val y0 = max(0, rnd(rawY0))
            val x1 = min(w, rnd(rawX1)); val y1 = min(h, rnd(rawY1))
            val v = FloatArray(g * g * 3)
            if (x1 <= x0 || y1 <= y0) return v
            val n = FloatArray(g * g)
            val st = max(1, (x1 - x0) / 60)
            val invW = g.toDouble() / (x1 - x0)
            val invH = g.toDouble() / (y1 - y0)
            // This faster way is by Articuno227 (github.com/Articuno227/slengine-frost), used with permission.
            // Column membership is identical on every row of this crop. Compute the end of each
            // contiguous run once, with the same floating-point cell mapping as before.
            // Accumulate each run locally in the original pixel order: no reduced sampling or
            // changed rounding/normalisation, including on narrow or clipped portraits.
            val colEnd = IntArray(g)
            var edge = x0
            for (cx in 0 until g) {
                while (edge < x1 && min(g - 1, ((edge - x0) * invW).toInt()) <= cx) edge += st
                colEnd[cx] = edge
            }
            var y = y0
            while (y < y1) {
                val cyBase = min(g - 1, ((y - y0) * invH).toInt()) * g
                val rowBase = y * w
                var x = x0
                for (cx in 0 until g) {
                    val end = colEnd[cx]
                    if (x >= end) continue
                    val c = cyBase + cx
                    val c3 = c * 3
                    var r = v[c3]; var green = v[c3 + 1]; var blue = v[c3 + 2]; var count = n[c]
                    var i = (rowBase + x) * 4
                    while (x < end) {
                        r += u(px, i).toFloat()
                        green += u(px, i + 1).toFloat()
                        blue += u(px, i + 2).toFloat()
                        count += 1f
                        x += st
                        i += st * 4
                    }
                    v[c3] = r; v[c3 + 1] = green; v[c3 + 2] = blue; n[c] = count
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

        /** `schrift()` (`live-kern.js` line 147): 80×6 = 480-float text-density descriptor. */
        internal fun extractMapTextVector(frame: RgbaFrame, rawX0: Double, rawY0: Double, rawX1: Double, rawY1: Double): FloatArray {
            val sgx = 80
            val sgy = 6
            val dim = sgx * sgy
            val w = frame.width
            val h = frame.height
            val px = frame.pixels
            val x0 = max(0, rnd(rawX0)); val y0 = max(0, rnd(rawY0))
            val x1 = min(w, rnd(rawX1)); val y1 = min(h, rnd(rawY1))
            if (x1 <= x0 + 4 || y1 <= y0 + 2) return FloatArray(dim)

            val st = max(1, (x1 - x0) / 160)
            // Each RGB sample is an integer in 0..255. Histograms give the exact same upper
            // median as sorting three boxed colour lists, in linear time with fixed storage.
            val histogram = IntArray(3 * 256)
            var samples = 0
            var y = y0
            while (y < y1) {
                val rowBase = y * w
                var x = x0
                while (x < x1) {
                    val i = (rowBase + x) * 4
                    histogram[u(px, i)]++
                    histogram[256 + u(px, i + 1)]++
                    histogram[512 + u(px, i + 2)]++
                    samples++
                    x += st
                }
                y += st
            }
            if (samples == 0) return FloatArray(dim)
            fun median(base: Int): Int {
                var remaining = samples / 2
                for (v in 0..255) {
                    remaining -= histogram[base + v]
                    if (remaining < 0) return v
                }
                return 255 // All nonempty histograms return above.
            }
            val mr = median(0); val mg = median(256); val mb = median(512)
            val dists = FloatArray(samples)
            // The frame is immutable throughout analysis. Re-read the same pixels in the same
            // order; avoid storing/boxing their channels. Keep the original distance and p90.
            var k = 0
            y = y0
            while (y < y1) {
                val rowBase = y * w
                var x = x0
                while (x < x1) {
                    val i = (rowBase + x) * 4
                    val e0 = (u(px, i) - mr).toFloat()
                    val e1 = (u(px, i + 1) - mg).toFloat()
                    val e2 = (u(px, i + 2) - mb).toFloat()
                    dists[k++] = e0 * e0 + e1 * e1 + e2 * e2
                    x += st
                }
                y += st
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

        /** `lvModusFarbe` (Build 651): majority vote (≥ 2 probes) over the HSL hue of the map header. */
        fun detectModeFromColors(colors: List<DoubleArray>): String? {
            val counts = HashMap<String, Int>()
            var bestMode: String? = null
            for (c in colors) {
                val mode = singleModeColor(c[0], c[1], c[2]) ?: continue
                val next = (counts[mode] ?: 0) + 1
                counts[mode] = next
                if (bestMode == null || next > (counts[bestMode] ?: 0)) bestMode = mode
            }
            val best = bestMode ?: return null
            return if ((counts[best] ?: 0) >= 2) best else null
        }

        private fun singleModeColor(r0: Double, g0: Double, b0: Double): String? {
            val r = r0 / 255.0; val g = g0 / 255.0; val b = b0 / 255.0
            val mx = max(r, max(g, b))
            val mn = min(r, min(g, b))
            val d = mx - mn
            val l = (mx + mn) / 2.0
            if (d < 0.25 || l < 0.2 || l > 0.85) return null
            var hue = when (mx) {
                r -> { var t = ((g - b) / d) % 6.0; if (t < 0) t += 6.0; t }
                g -> (b - r) / d + 2.0
                else -> (r - g) / d + 4.0
            }
            hue *= 60.0
            return when {
                hue >= 335 || hue < 10 -> "HOTZONE"
                hue >= 15 && hue < 45 -> "KNOCKOUT"
                hue >= 255 && hue < 287 -> "GEMGRAB"
                hue >= 288 && hue < 330 -> "HEIST"
                hue >= 178 && hue < 206 -> "BOUNTY"
                hue >= 210 && hue < 246 -> "BRAWLBALL"
                else -> null
            }
        }
    }
}
