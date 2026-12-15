package com.slesdrafts.slengine.vision

import android.graphics.Bitmap
import android.graphics.RectF
import com.slesdrafts.slengine.model.TeamColor
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Packed ARGB_8888 top-to-bottom pixel frame for blazing-fast zero-allocation Android vision. */
class ArgbFrameBuffer {
    var pixels: IntArray = IntArray(0)
    var width: Int = 0
    var height: Int = 0

    fun loadFromBitmap(src: Bitmap, maxWidth: Int = 960): Boolean {
        val sw = src.width
        val sh = src.height
        if (sw < 64 || sh < 64) return false
        val scale = min(1.0, maxWidth.toDouble() / max(sw, sh).toDouble())
        val tw = max(1, (sw * scale).roundToInt())
        val th = max(1, (sh * scale).roundToInt())
        val bmp = if (tw != sw || th != sh) Bitmap.createScaledBitmap(src, tw, th, true) else src
        val needed = tw * th
        if (pixels.size != needed) pixels = IntArray(needed)
        bmp.getPixels(pixels, 0, tw, 0, 0, tw, th)
        width = tw
        height = th
        if (bmp !== src && !bmp.isRecycled) bmp.recycle()
        return true
    }

    fun cropBitmap(normRect: RectF): Bitmap? {
        if (width < 16 || height < 16 || pixels.size < width * height) return null
        val x0 = floor(normRect.left * width).toInt().coerceIn(0, width - 2)
        val y0 = floor(normRect.top * height).toInt().coerceIn(0, height - 2)
        val cw = (normRect.width() * width).roundToInt().coerceIn(8, width - x0)
        val ch = (normRect.height() * height).roundToInt().coerceIn(8, height - y0)
        val out = IntArray(cw * ch)
        for (row in 0 until ch) {
            System.arraycopy(pixels, (y0 + row) * width + x0, out, row * cw, cw)
        }
        return Bitmap.createBitmap(out, cw, ch, Bitmap.Config.ARGB_8888)
    }
}

data class SlotReading(
    val isEmpty: Boolean,
    val isLocked: Boolean,
    val teamColorRatio: Double,
    val greenRatio: Double,
    val matchedKey: String?,
    val matchScore: Float
)

data class BanReading(
    val isEmpty: Boolean,
    val hasSymbol: Boolean,
    val matchedKey: String?,
    val matchScore: Float
)

data class FrameAnalysisResult(
    val gameRect: RectF?,
    val isDraftScreen: Boolean,
    val isBanPhase: Boolean,
    val isPickPhase: Boolean,
    val picks: List<SlotReading>,
    val bans: List<BanReading>,
    val detectedFirstPick: TeamColor?,
    val detectedTurnTeam: TeamColor?,
    val modeColorHint: String?,
    val mapHeaderNormalizedRect: RectF?,
    val blueNameNormalizedRects: List<RectF> = emptyList(),
    val mapTextVectors: List<FloatArray> = emptyList(),
    val diagnosticSummary: String = "",
    val isTransientFlash: Boolean = false
) {
    companion object {
        val EMPTY = FrameAnalysisResult(
            gameRect = null,
            isDraftScreen = false,
            isBanPhase = false,
            isPickPhase = false,
            picks = emptyList(),
            bans = emptyList(),
            detectedFirstPick = null,
            detectedTurnTeam = null,
            modeColorHint = null,
            mapHeaderNormalizedRect = null
        )
    }
}

/**
 * Exact Kotlin port of `DraftFrameAnalyzer.swift` (`live-kern.js` + `live-ui.js` vision engine).
 * Supports Android tablets (4:3/3:2/16:10), wide Android phones (16:9..22:9), AND embedded Discord streams!
 */
class DraftFrameAnalyzer {
    companion object {
        private const val REF_W = 2000.0
        private const val REF_H = 1397.0
        private const val REF_ASPECT = REF_H / REF_W
        private const val GRID = 10

        private val ZEILE = doubleArrayOf(130.0, 344.0, 557.0)
        private val BLUE_BAN_X = doubleArrayOf(625.0, 613.0, 600.0)
        private val ROT_BOXES = arrayOf(71.0 to 246.0, 276.0 to 464.0, 492.0 to 667.0)
        private val ROT_Y = 849.0 to 1021.0
        private val RED_BAN_CENTERS = doubleArrayOf(156.0, 370.0, 583.0)

        private data class Probe(val x: Double, val y: Double, val c: String)

        private val PROBEN = arrayOf(
            Probe(583.0, 729.0, "b"), Probe(600.0, 300.0, "b"), Probe(560.0, 520.0, "b"),
            Probe(312.0, 1198.0, "r"), Probe(104.0, 1354.0, "r"), Probe(625.0, 1302.0, "r"),
            Probe(400.0, 1330.0, "r"), Probe(312.0, 21.0, "s"), Probe(150.0, 21.0, "s")
        )

        private val MAP_COLOR_POINTS = arrayOf(
            820.0 to 40.0, 885.0 to 108.0, 925.0 to 30.0,
            1180.0 to 118.0, 1190.0 to 42.0, 1235.0 to 65.0
        )

        private val PLATZ_VECTOR: FloatArray by lazy {
            listOf(
                "-0.029,-0.031,0.034,0.022,0.022,0.108,0.022,0.022,0.108,0.022,0.022,0.108,0.022,0.022,0.108,0.017,0.017,0.101,-0.061,-0.065,-0.012,-0.073,-0.077,-0.029,-0.073,-0.077,-0.029,-0.073,-0.077,-0.029",
                "0.018,0.018,0.103,0.022,0.022,0.108,-0.008,-0.009,0.065,-0.003,-0.004,0.072,0.015,0.014,0.098,0.022,0.022,0.108,-0.013,-0.015,0.057,-0.073,-0.077,-0.029,-0.073,-0.077,-0.029,-0.073,-0.077,-0.029",
                "0.022,0.022,0.108,-0.007,-0.008,0.067,-0.073,-0.077,-0.028,-0.073,-0.077,-0.029,-0.046,-0.049,0.011,0.022,0.022,0.108,0.017,0.017,0.101,-0.072,-0.077,-0.028,-0.073,-0.077,-0.029,-0.073,-0.077,-0.029",
                "0.022,0.022,0.108,-0.046,-0.05,0.01,-0.056,-0.06,-0.004,-0.053,-0.057,0,-0.073,-0.077,-0.029,0.001,0,0.078,0.022,0.022,0.108,-0.054,-0.057,-0.001,-0.073,-0.077,-0.029,-0.073,-0.077,-0.029",
                "0.022,0.022,0.108,0.017,0.017,0.101,0.013,0.012,0.095,-0.01,-0.011,0.062,-0.073,-0.077,-0.029,0.002,0.002,0.08,0.022,0.022,0.108,-0.045,-0.048,0.012,-0.073,-0.077,-0.029,-0.073,-0.077,-0.029",
                "0.022,0.022,0.108,0.022,0.022,0.108,-0.036,-0.038,0.025,-0.064,-0.068,-0.017,-0.034,-0.037,0.027,0.022,0.022,0.108,0.022,0.022,0.108,-0.049,-0.052,0.006,-0.073,-0.077,-0.029,-0.073,-0.077,-0.029",
                "0.022,0.022,0.108,0.022,0.022,0.108,-0.017,-0.018,0.053,-0.013,-0.014,0.058,0.022,0.022,0.108,0.022,0.022,0.108,0.022,0.022,0.108,-0.063,-0.066,-0.014,-0.073,-0.077,-0.029,-0.073,-0.077,-0.029",
                "0.022,0.022,0.108,0.022,0.022,0.108,-0.048,-0.052,0.007,-0.035,-0.037,0.026,0.022,0.022,0.108,0.022,0.022,0.108,0.006,0.005,0.085,-0.073,-0.077,-0.029,-0.073,-0.077,-0.029,-0.073,-0.077,-0.029",
                "0.004,0.004,0.083,0.022,0.022,0.108,0.022,0.022,0.108,0.019,0.019,0.104,0.022,0.022,0.108,0.022,0.022,0.108,-0.034,-0.036,0.028,-0.063,-0.066,-0.014,-0.073,-0.077,-0.029,-0.073,-0.077,-0.029",
                "-0.048,-0.052,0.007,0.022,0.022,0.109,0.022,0.022,0.108,0.022,0.022,0.108,0.022,0.022,0.108,0.002,0.001,0.079,-0.041,-0.044,0.016,-0.013,-0.015,0.058,-0.073,-0.077,-0.029,-0.073,-0.077,-0.029"
            ).joinToString(",").split(",").map { it.toFloat() }.toFloatArray()
        }

        private data class Box4(val x0: Double, val y0: Double, val x1: Double, val y1: Double)

        private fun slotRect(i: Int): Box4 {
            return if (i < 3) {
                Box4(0.0, ZEILE[i], 266.0, ZEILE[i] + 206.0)
            } else {
                val r = ROT_BOXES[i - 3]
                Box4(r.first, ROT_Y.first, r.second, ROT_Y.second)
            }
        }

        private fun banRect(i: Int): Box4 {
            return if (i < 3) {
                val x = BLUE_BAN_X[i]
                Box4(x, ZEILE[i] + 15.0, x + 109.0, ZEILE[i] + 124.0)
            } else {
                val cx = RED_BAN_CENTERS[i - 3]
                Box4(cx - 56.0, 995.0, cx + 56.0, 1106.0)
            }
        }

        private fun bgRot(c: Int): Boolean {
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            return r > 110 && r > g * 2 && r > b * 2 && g < 65 && b < 65
        }

        private fun isProbeColor(c: Int, code: String): Boolean {
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            return when (code) {
                "b" -> b > 170 && b > r + 80 && g < 140
                "r" -> r > 115 && r > g * 2 && r > b * 2 && g < 65 && b < 65
                "s" -> r < 55 && g < 55 && b < 60
                else -> false
            }
        }
    }

    private data class CachedSlot(val ver: Int, val vec: FloatArray, val key: String, val score: Float)

    private var cachedNormRect: RectF? = null
    private var cachedW = 0
    private var cachedH = 0
    private var cachedWidePhone = false
    private var baselineDraftLuma: Double? = null
    private var flashCooldown = 0
    private var consecutiveFlashFrames = 0
    private val slotCache = HashMap<String, CachedSlot>()

    fun resetCache() {
        cachedNormRect = null
        cachedW = 0
        cachedH = 0
        cachedWidePhone = false
        baselineDraftLuma = null
        flashCooldown = 0
        consecutiveFlashFrames = 0
        slotCache.clear()
    }

    fun analyze(
        frame: ArgbFrameBuffer,
        lockedPicksBySlot: Map<Int, String> = emptyMap(),
        lockedBanKeys: Set<String> = emptySet()
    ): FrameAnalysisResult {
        val w = frame.width
        val h = frame.height
        if (w < 120 || h < 80 || frame.pixels.size < w * h) return FrameAnalysisResult.EMPTY

        val sameRes = (cachedW == w && cachedH == h)
        val activeCrop = if (sameRes) cachedNormRect else null
        val (meanLuma, whiteRatio) = measureBrightness(frame, activeCrop)

        val isAbsBright = if (activeCrop != null) {
            meanLuma > 175.0 || whiteRatio > 0.32
        } else {
            meanLuma > 210.0 || whiteRatio > 0.58
        }
        val baseLuma = baselineDraftLuma
        val isRelSurge = activeCrop != null && baseLuma != null && meanLuma > 120.0 && meanLuma > baseLuma + 38.0

        if (isAbsBright || isRelSurge) {
            consecutiveFlashFrames++
            if (consecutiveFlashFrames <= 14) {
                flashCooldown = 2
                return FrameAnalysisResult.EMPTY.copy(
                    diagnosticSummary = "${w}×${h} · Flash-Hold (L:${meanLuma.toInt()})",
                    isTransientFlash = true
                )
            } else {
                baselineDraftLuma = null
                flashCooldown = 0
                consecutiveFlashFrames = 0
            }
        } else {
            consecutiveFlashFrames = 0
        }

        if (flashCooldown > 0) {
            flashCooldown--
            if (baseLuma != null && meanLuma > baseLuma + 14.0) {
                return FrameAnalysisResult.EMPTY.copy(
                    diagnosticSummary = "${w}×${h} · Flash-Recover",
                    isTransientFlash = true
                )
            }
        }

        var rect: RectF? = null
        var isWide = false
        var layoutTag = "Tab"

        // 1) Try exact full-screen Tablet/16:10 layout (`vollTab`)
        val ratio = h.toDouble() / w.toDouble()
        if (abs(ratio - REF_ASPECT) < 0.10 * REF_ASPECT) {
            val rh = min(h.toDouble(), w.toDouble() * REF_ASPECT)
            val hits = countProbes(frame, 0.0, 0.0, w.toDouble(), rh)
            if (hits >= 6) {
                rect = RectF(0f, 0f, w.toFloat(), rh.toFloat())
                isWide = false
                layoutTag = "Tab($hits/9)"
            }
        }

        // 2) Try wide Android Phone full-screen layout (`w / h >= 1.55`, e.g. 16:9..22:9)
        if (rect == null && w.toDouble() / h.toDouble() >= 1.55) {
            // Left panel starts right after safe-area / notch margin, width proportional to height / REF_ASPECT
            val gameW = min(w.toDouble(), h.toDouble() / REF_ASPECT)
            var bestX = 0.0
            var bestHits = 0
            val maxInset = min(w * 0.10, (w - gameW) * 0.55)
            val steps = 8
            for (s in 0..steps) {
                val ox = if (steps > 0) maxInset * s / steps else 0.0
                val hits = countProbes(frame, ox, 0.0, gameW, h.toDouble())
                if (hits > bestHits) {
                    bestHits = hits
                    bestX = ox
                }
            }
            if (bestHits >= 6) {
                rect = RectF(bestX.toFloat(), 0f, (bestX + gameW).toFloat(), h.toFloat())
                isWide = true
                layoutTag = "Phone($bestHits/9)"
            }
        }

        // 3) Fallback: reuse cached normalized rect (for embedded Discord stream!) if probes still hold
        if (rect == null && activeCrop != null) {
            val rx = activeCrop.left * w
            val ry = activeCrop.top * h
            val rw = activeCrop.width() * w
            val rh = activeCrop.height() * h
            val hits = countProbes(frame, rx.toDouble(), ry.toDouble(), rw.toDouble(), rh.toDouble())
            if (hits >= 5) {
                rect = RectF(rx, ry, rx + rw, ry + rh)
                isWide = cachedWidePhone
                layoutTag = "Cached($hits/9)"
            }
        }

        // 4) Sub-rect scan for Discord streams / split-screen (find contiguous blue+red draft column)
        if (rect == null) {
            val sub = findSubDraftRect(frame)
            if (sub != null) {
                rect = sub
                isWide = false
                layoutTag = "Stream"
            }
        }

        if (rect == null) {
            return FrameAnalysisResult.EMPTY.copy(
                diagnosticSummary = "${w}×${h} · Kein Draft-Screen"
            )
        }

        val normRect = RectF(rect.left / w, rect.top / h, rect.right / w, rect.bottom / h)
        cachedNormRect = normRect
        cachedW = w
        cachedH = h
        cachedWidePhone = isWide
        baselineDraftLuma = if (baselineDraftLuma == null) meanLuma else baselineDraftLuma!! * 0.85 + meanLuma * 0.15

        val rx = rect.left.toDouble()
        val ry = rect.top.toDouble()
        val rw = rect.width().toDouble()
        val rh = rect.height().toDouble()

        fun xCoord(u: Double): Double = rx + u / REF_W * rw
        fun yCoord(v: Double): Double = ry + v / REF_H * rh

        // Map header crop (clipped right at X(1260) to dodge any top-right overlay!)
        val mapCrop = RectF(
            (xCoord(770.0) / w).toFloat().coerceIn(0f, 1f),
            (yCoord(0.0) / h).toFloat().coerceIn(0f, 1f),
            (xCoord(1320.0) / w).toFloat().coerceIn(0f, 1f),
            (yCoord(138.0) / h).toFloat().coerceIn(0f, 1f)
        )

        // 3 Blue-row player-name strips for auto-detecting YOUR slot (`DU`)
        val blueNameRects = ZEILE.map { rowY ->
            RectF(
                (xCoord(225.0) / w).toFloat().coerceIn(0f, 1f),
                (yCoord(rowY + 136.0) / h).toFloat().coerceIn(0f, 1f),
                (xCoord(615.0) / w).toFloat().coerceIn(0f, 1f),
                (yCoord(rowY + 208.0) / h).toFloat().coerceIn(0f, 1f)
            )
        }

        val modeHint = detectModeColor(frame, ::xCoord, ::yCoord)
        val mapTextVectors = extractMapTextVectors(frame, ::xCoord, ::yCoord)
        val curVer = ReferenceMatcher.catalogVersion

        // Read all 6 pick slots
        val pickReadings = ArrayList<SlotReading>(6)
        for (i in 0 until 6) {
            val isBlue = i < 3
            val r0 = slotRect(i)
            val anteil = teamBgRatio(frame, xCoord(r0.x0), yCoord(r0.y0), xCoord(r0.x1), yCoord(r0.y1), isBlue)

            val hk = if (isBlue) {
                greenRatio(frame, xCoord(692.0), yCoord(ZEILE[i] + 130.0), xCoord(756.0), yCoord(ZEILE[i] + 206.0))
            } else {
                greenRatio(frame, xCoord(r0.x1 - 52.0), yCoord(r0.y1 - 56.0), xCoord(r0.x1 + 26.0), yCoord(r0.y1 + 24.0))
            }

            val centerVec = extractFeatureVector(frame, xCoord(r0.x0), yCoord(r0.y0), xCoord(r0.x1), yCoord(r0.y1))
            val stdDev = slotColorStdDev(frame, xCoord(r0.x0), yCoord(r0.y0), xCoord(r0.x1), yCoord(r0.y1))
            val hasRealPortrait = ReferenceMatcher.hasRealPortraitChannels(centerVec, isBlue) && stdDev >= 18.0
            val fest = hk > 0.062 && anteil < 0.80 && hasRealPortrait
            val platzSim = ReferenceMatcher.dotProduct(centerVec, PLATZ_VECTOR)
            val leer = !fest && (anteil > 0.62 || (anteil > 0.45 && platzSim > 0.62f) || !hasRealPortrait)

            var matchedKey: String? = null
            var matchScore = 0f

            if (!leer && hasRealPortrait) {
                val excluded = HashSet(lockedBanKeys)
                for ((slotIdx, lk) in lockedPicksBySlot) {
                    if (slotIdx != i) excluded.add(lk)
                }

                val cKey = "p$i"
                val cached = slotCache[cKey]
                if (cached != null &&
                    cached.ver == curVer &&
                    cached.score >= 0.78f &&
                    cached.key !in excluded &&
                    ReferenceMatcher.dotProduct(cached.vec, centerVec) > 0.985f
                ) {
                    matchedKey = cached.key
                    matchScore = cached.score
                } else {
                    val dx = (r0.x1 - r0.x0) * 0.04
                    val shifts = ArrayList<FloatArray>(9)
                    shifts.add(centerVec)
                    for (a in doubleArrayOf(-1.0, 0.0, 1.0)) {
                        for (b in doubleArrayOf(-1.0, 0.0, 1.0)) {
                            if (a == 0.0 && b == 0.0) continue
                            shifts.add(
                                extractFeatureVector(
                                    frame,
                                    xCoord(r0.x0 + a * dx),
                                    yCoord(r0.y0 + b * 6.0),
                                    xCoord(r0.x1 + a * dx),
                                    yCoord(r0.y1 + b * 6.0)
                                )
                            )
                        }
                    }
                    ReferenceMatcher.matchPick(shifts, isBlue, excluded)?.let { m ->
                        matchedKey = m.key
                        matchScore = m.score
                    }
                    if (matchedKey == null || matchScore < 0.66f) {
                        val wideShifts = ArrayList<FloatArray>(16)
                        for (a in doubleArrayOf(-2.0, -1.0, 0.0, 1.0, 2.0)) {
                            for (b in doubleArrayOf(-2.0, -1.0, 0.0, 1.0, 2.0)) {
                                if (abs(a) != 2.0 && abs(b) != 2.0) continue
                                wideShifts.add(
                                    extractFeatureVector(
                                        frame,
                                        xCoord(r0.x0 + a * dx),
                                        yCoord(r0.y0 + b * 6.0),
                                        xCoord(r0.x1 + a * dx),
                                        yCoord(r0.y1 + b * 6.0)
                                    )
                                )
                            }
                        }
                        ReferenceMatcher.matchPick(wideShifts, isBlue, excluded)?.let { m2 ->
                            if (m2.score > matchScore) {
                                matchedKey = m2.key
                                matchScore = m2.score
                            }
                        }
                    }
                    if (matchedKey != null) {
                        slotCache[cKey] = CachedSlot(curVer, centerVec, matchedKey!!, matchScore)
                    } else {
                        slotCache.remove(cKey)
                    }
                }
            }

            pickReadings.add(SlotReading(leer, fest, anteil, hk, matchedKey, matchScore))
        }

        // Phase detection
        val (kopfGelb, kopfSchrift) = readHeader(frame, ::xCoord, ::yCoord)
        val pickKopf = kopfGelb < 0.03 && kopfSchrift > 0.02
        val banKopf = kopfGelb >= 0.03
        val allPicksEmpty = pickReadings.all { it.isEmpty }
        val hasLockedPick = pickReadings.any { it.isLocked }
        val hasRedPickOrHover = pickReadings.subList(3, 6).any { !it.isEmpty }
        val isBanPhase = !hasLockedPick && !hasRedPickOrHover && ((allPicksEmpty && !pickKopf) || banKopf)

        // Read all 6 ban slots
        val banReadings = ArrayList<BanReading>(6)
        val excludedPicks = lockedPicksBySlot.values.toSet()
        for (i in 0 until 6) {
            val isBlueSide = i < 3
            val r0 = banRect(i)
            val bw = r0.x1 - r0.x0
            val bh = r0.y1 - r0.y0
            val ix0 = r0.x0
            val iy0 = r0.y0
            val ix1 = r0.x0 + bw * 0.72
            val iy1 = r0.y0 + bh * 0.80

            val syRatio = redBanRatio(
                frame,
                xCoord(r0.x0 + bw * 0.5),
                yCoord(r0.y0 + bh * 0.4),
                xCoord(r0.x1 + 12.0),
                yCoord(r0.y1 + 12.0)
            )
            val hasSym = syRatio > 0.105
            val banDetail = slotColorStdDev(frame, xCoord(r0.x0 + 6.0), yCoord(r0.y0 + 6.0), xCoord(r0.x1 - 6.0), yCoord(r0.y1 - 6.0))
            var isEmpty = !hasSym

            if (!hasSym && isBanPhase) {
                val iconRatio = nonBgRatio(frame, xCoord(r0.x0 + 6.0), yCoord(r0.y0 + 6.0), xCoord(r0.x1 - 6.0), yCoord(r0.y1 - 6.0), isBlueSide)
                isEmpty = !(iconRatio > 0.34 && banDetail >= 23.0)
            }

            val centerVec = extractFeatureVector(frame, xCoord(ix0), yCoord(iy0), xCoord(ix1), yCoord(iy1))
            val hasBanPortrait = ReferenceMatcher.hasRealPortraitChannels(centerVec, isBlueSide) && banDetail >= 20.0
            if (!hasBanPortrait) isEmpty = true

            var matchedKey: String? = null
            var matchScore = 0f
            if (!isEmpty) {
                val cKey = "b$i"
                val cached = slotCache[cKey]
                if (cached != null &&
                    cached.ver == curVer &&
                    cached.score >= 0.78f &&
                    cached.key !in excludedPicks &&
                    ReferenceMatcher.dotProduct(cached.vec, centerVec) > 0.985f
                ) {
                    matchedKey = cached.key
                    matchScore = cached.score
                } else {
                    val quick = ReferenceMatcher.matchBan(listOf(centerVec), isBlueSide, excludedPicks)
                    if (quick != null && quick.score >= 0.90f) {
                        matchedKey = quick.key
                        matchScore = quick.score
                    } else {
                        val shifts = ArrayList<FloatArray>(21)
                        shifts.add(centerVec)
                        for (a in doubleArrayOf(-12.0, -6.0, 0.0, 6.0, 12.0)) {
                            for (b in doubleArrayOf(-8.0, -2.0, 4.0, 10.0)) {
                                if (a == 0.0 && b == 0.0) continue
                                shifts.add(
                                    extractFeatureVector(
                                        frame,
                                        xCoord(ix0 + a),
                                        yCoord(iy0 + b),
                                        xCoord(ix1 + a),
                                        yCoord(iy1 + b)
                                    )
                                )
                            }
                        }
                        ReferenceMatcher.matchBan(shifts, isBlueSide, excludedPicks)?.let { m ->
                            matchedKey = m.key
                            matchScore = m.score
                        }
                    }
                    if (matchedKey != null) {
                        slotCache[cKey] = CachedSlot(curVer, centerVec, matchedKey!!, matchScore)
                    } else {
                        slotCache.remove(cKey)
                    }
                }
            }
            banReadings.add(BanReading(isEmpty, hasSym, matchedKey, matchScore))
        }

        val matchedPicks = pickReadings.count { it.matchedKey != null }
        val matchedBans = banReadings.count { it.matchedKey != null }

        if (isBanPhase) {
            return FrameAnalysisResult(
                gameRect = normRect,
                isDraftScreen = true,
                isBanPhase = true,
                isPickPhase = false,
                picks = pickReadings,
                bans = banReadings,
                detectedFirstPick = null,
                detectedTurnTeam = null,
                modeColorHint = modeHint,
                mapHeaderNormalizedRect = mapCrop,
                blueNameNormalizedRects = blueNameRects,
                mapTextVectors = mapTextVectors,
                diagnosticSummary = "$layoutTag ${w}×${h} · Ban · B:$matchedBans/6"
            )
        }

        // First/Last Pick digit reading on Blue Row 3 (`5` -> Blue FP, `6` -> Red FP)
        val digitFP = readPickDigit5Or6(frame, ::xCoord, ::yCoord)
        val turnTeam = detectTurnHeaderTeam(frame, ::xCoord, ::yCoord)

        return FrameAnalysisResult(
            gameRect = normRect,
            isDraftScreen = true,
            isBanPhase = false,
            isPickPhase = true,
            picks = pickReadings,
            bans = banReadings,
            detectedFirstPick = digitFP,
            detectedTurnTeam = turnTeam,
            modeColorHint = modeHint,
            mapHeaderNormalizedRect = mapCrop,
            blueNameNormalizedRects = blueNameRects,
            mapTextVectors = mapTextVectors,
            diagnosticSummary = "$layoutTag ${w}×${h} · Pick · P:$matchedPicks/6 B:$matchedBans/6"
        )
    }

    private fun countProbes(frame: ArgbFrameBuffer, rx: Double, ry: Double, rw: Double, rh: Double): Int {
        val w = frame.width
        val h = frame.height
        val px = frame.pixels
        var hits = 0
        for (p in PROBEN) {
            val x = (rx + p.x / REF_W * rw).roundToInt().coerceIn(0, w - 1)
            val y = (ry + p.y / REF_H * rh).roundToInt().coerceIn(0, h - 1)
            if (isProbeColor(px[y * w + x], p.c)) hits++
        }
        return hits
    }

    private fun findSubDraftRect(frame: ArgbFrameBuffer): RectF? {
        val w = frame.width
        val h = frame.height
        val px = frame.pixels
        // Scan columns for strong blue-above-red vertical signature (Discord stream window)
        var bestScore = 0
        var bestRect: RectF? = null
        val stepX = max(8, w / 28)
        val stepY = max(8, h / 22)

        for (scale in doubleArrayOf(0.85, 0.68, 0.52)) {
            val rw = min(w.toDouble(), h * scale / REF_ASPECT)
            val rh = rw * REF_ASPECT
            if (rw < 260 || rh < 180 || rw > w || rh > h) continue
            var ry = 0.0
            while (ry + rh <= h + 2) {
                var rx = 0.0
                while (rx + rw <= w + 2) {
                    val hits = countProbes(frame, rx, ry, rw, rh)
                    if (hits >= 7 && hits > bestScore) {
                        bestScore = hits
                        bestRect = RectF(rx.toFloat(), ry.toFloat(), (rx + rw).toFloat(), (ry + rh).toFloat())
                    }
                    rx += stepX
                }
                ry += stepY
            }
            if (bestRect != null) break
        }
        return bestRect
    }

    private fun measureBrightness(frame: ArgbFrameBuffer, normRect: RectF?): Pair<Double, Double> {
        val w = frame.width
        val h = frame.height
        val px = frame.pixels
        val x0 = if (normRect != null) (normRect.left * w).toInt().coerceIn(0, w - 1) else 0
        val y0 = if (normRect != null) (normRect.top * h).toInt().coerceIn(0, h - 1) else 0
        val x1 = if (normRect != null) (normRect.right * w).toInt().coerceIn(x0 + 1, w) else w
        val y1 = if (normRect != null) (normRect.bottom * h).toInt().coerceIn(y0 + 1, h) else h
        val stepX = max(4, (x1 - x0) / 36)
        val stepY = max(4, (y1 - y0) / 28)
        var sum = 0.0
        var white = 0
        var n = 0
        var y = y0
        while (y < y1) {
            val row = y * w
            var x = x0
            while (x < x1) {
                val c = px[row + x]
                val r = (c shr 16) and 0xFF
                val g = (c shr 8) and 0xFF
                val b = c and 0xFF
                val luma = 0.299 * r + 0.587 * g + 0.114 * b
                sum += luma
                if (r > 225 && g > 225 && b > 225) white++
                n++
                x += stepX
            }
            y += stepY
        }
        if (n == 0) return 0.0 to 0.0
        return (sum / n) to (white.toDouble() / n.toDouble())
    }

    private fun extractFeatureVector(
        frame: ArgbFrameBuffer,
        rawX0: Double,
        rawY0: Double,
        rawX1: Double,
        rawY1: Double
    ): FloatArray {
        val w = frame.width
        val h = frame.height
        val px = frame.pixels
        val x0 = max(0, rawX0.roundToInt())
        val y0 = max(0, rawY0.roundToInt())
        val x1 = min(w, rawX1.roundToInt())
        val y1 = min(h, rawY1.roundToInt())
        val v = FloatArray(GRID * GRID * 3)
        if (x1 <= x0 || y1 <= y0) return v

        val n = FloatArray(GRID * GRID)
        val st = max(1, (x1 - x0) / 60)
        val invW = GRID.toDouble() / (x1 - x0).toDouble()
        val invH = GRID.toDouble() / (y1 - y0).toDouble()

        var y = y0
        while (y < y1) {
            val cy = min(GRID - 1, ((y - y0) * invH).toInt())
            val rowBase = y * w
            val cyBase = cy * GRID
            var x = x0
            while (x < x1) {
                val cx = min(GRID - 1, ((x - x0) * invW).toInt())
                val cIdx = cyBase + cx
                val c3 = cIdx * 3
                val col = px[rowBase + x]
                v[c3] += ((col shr 16) and 0xFF).toFloat()
                v[c3 + 1] += ((col shr 8) and 0xFF).toFloat()
                v[c3 + 2] += (col and 0xFF).toFloat()
                n[cIdx] += 1f
                x += st
            }
            y += st
        }

        for (k in 0 until GRID * GRID) {
            val q = if (n[k] > 0f) n[k] else 1f
            val invQ = 1f / q
            val k3 = k * 3
            v[k3] *= invQ
            v[k3 + 1] *= invQ
            v[k3 + 2] *= invQ
        }

        val count = v.size
        var m = 0f
        for (k in 0 until count) m += v[k]
        m /= count.toFloat()

        var s = 0f
        for (k in 0 until count) {
            val d = v[k] - m
            v[k] = d
            s += d * d
        }
        val norm = sqrt(s)
        if (norm > 0f) {
            val inv = 1f / norm
            for (k in 0 until count) v[k] *= inv
        }
        return v
    }

    private fun teamBgRatio(
        frame: ArgbFrameBuffer,
        rawX0: Double,
        rawY0: Double,
        rawX1: Double,
        rawY1: Double,
        isBlue: Boolean
    ): Double {
        val w = frame.width
        val h = frame.height
        val px = frame.pixels
        val xs = max(0, rawX0.roundToInt())
        val xe = min(w, rawX1.roundToInt())
        val ys = max(0, rawY0.roundToInt())
        val ye = min(h, rawY1.roundToInt())
        if (xe <= xs || ye <= ys) return 1.0
        val step = max(2, (xe - xs) / 20)
        var t = 0
        var c = 0
        var y = ys
        while (y < ye) {
            val row = y * w
            var x = xs
            while (x < xe) {
                val col = px[row + x]
                val r = (col shr 16) and 0xFF
                val g = (col shr 8) and 0xFF
                val b = col and 0xFF
                t++
                val isMatch = if (isBlue) {
                    (b > 170 && b > r + 80 && g < 140) || (r < 45 && g < 65 && b > 95)
                } else {
                    bgRot(col) || (r > 70 && r > g + 35 && r > b + 35 && g < 55)
                }
                if (isMatch) c++
                x += step
            }
            y += step
        }
        return if (t > 0) c.toDouble() / t.toDouble() else 1.0
    }

    private fun nonBgRatio(
        frame: ArgbFrameBuffer,
        rawX0: Double,
        rawY0: Double,
        rawX1: Double,
        rawY1: Double,
        isBlue: Boolean
    ): Double {
        return 1.0 - teamBgRatio(frame, rawX0, rawY0, rawX1, rawY1, isBlue)
    }

    private fun greenRatio(
        frame: ArgbFrameBuffer,
        rawX0: Double,
        rawY0: Double,
        rawX1: Double,
        rawY1: Double
    ): Double {
        val w = frame.width
        val h = frame.height
        val px = frame.pixels
        val xs = max(0, rawX0.roundToInt())
        val xe = min(w, rawX1.roundToInt())
        val ys = max(0, rawY0.roundToInt())
        val ye = min(h, rawY1.roundToInt())
        if (xe <= xs || ye <= ys) return 0.0
        var t = 0
        var c = 0
        var y = ys
        while (y < ye) {
            val row = y * w
            var x = xs
            while (x < xe) {
                val col = px[row + x]
                val r = (col shr 16) and 0xFF
                val g = (col shr 8) and 0xFF
                val b = col and 0xFF
                t++
                if (g > 110 && g - r > 32 && g - b > 40 && r < 205) c++
                x++
            }
            y++
        }
        return if (t > 0) c.toDouble() / t.toDouble() else 0.0
    }

    private fun slotColorStdDev(
        frame: ArgbFrameBuffer,
        rawX0: Double,
        rawY0: Double,
        rawX1: Double,
        rawY1: Double
    ): Double {
        val w = frame.width
        val h = frame.height
        val px = frame.pixels
        val xs = max(0, rawX0.roundToInt())
        val xe = min(w, rawX1.roundToInt())
        val ys = max(0, rawY0.roundToInt())
        val ye = min(h, rawY1.roundToInt())
        if (xe <= xs + 4 || ye <= ys + 4) return 0.0
        val stepX = max(2, (xe - xs) / 14)
        val stepY = max(2, (ye - ys) / 14)
        var n = 0.0
        var sr = 0.0; var sg = 0.0; var sb = 0.0
        var sr2 = 0.0; var sg2 = 0.0; var sb2 = 0.0
        var y = ys
        while (y < ye) {
            val row = y * w
            var x = xs
            while (x < xe) {
                val col = px[row + x]
                val r = ((col shr 16) and 0xFF).toDouble()
                val g = ((col shr 8) and 0xFF).toDouble()
                val b = (col and 0xFF).toDouble()
                sr += r; sg += g; sb += b
                sr2 += r * r; sg2 += g * g; sb2 += b * b
                n += 1.0
                x += stepX
            }
            y += stepY
        }
        if (n <= 4.0) return 0.0
        val vr = max(0.0, sr2 / n - (sr / n) * (sr / n))
        val vg = max(0.0, sg2 / n - (sg / n) * (sg / n))
        val vb = max(0.0, sb2 / n - (sb / n) * (sb / n))
        return sqrt((vr + vg + vb) / 3.0)
    }

    private fun redBanRatio(
        frame: ArgbFrameBuffer,
        rawX0: Double,
        rawY0: Double,
        rawX1: Double,
        rawY1: Double
    ): Double {
        val w = frame.width
        val h = frame.height
        val px = frame.pixels
        val xs = max(0, rawX0.roundToInt())
        val xe = min(w, rawX1.roundToInt())
        val ys = max(0, rawY0.roundToInt())
        val ye = min(h, rawY1.roundToInt())
        if (xe <= xs || ye <= ys) return 0.0
        var t = 0
        var c = 0
        var y = ys
        while (y < ye) {
            val row = y * w
            var x = xs
            while (x < xe) {
                val col = px[row + x]
                val r = (col shr 16) and 0xFF
                val g = (col shr 8) and 0xFF
                val b = col and 0xFF
                t++
                if (r > 185 && g < 92 && b < 102 && (r - g) > 95) c++
                x++
            }
            y++
        }
        return if (t > 0) c.toDouble() / t.toDouble() else 0.0
    }

    private fun readHeader(frame: ArgbFrameBuffer, xCoord: (Double) -> Double, yCoord: (Double) -> Double): Pair<Double, Double> {
        val w = frame.width
        val h = frame.height
        val px = frame.pixels
        val xs = max(0, xCoord(20.0).roundToInt())
        val xe = min(w, xCoord(480.0).roundToInt())
        val ys = max(0, yCoord(20.0).roundToInt())
        val ye = min(h, yCoord(92.0).roundToInt())
        if (xe <= xs || ye <= ys) return 0.0 to 0.0
        var t = 0; var gelb = 0; var schrift = 0
        var y = ys
        while (y < ye) {
            val row = y * w
            var x = xs
            while (x < xe) {
                val col = px[row + x]
                val r = (col shr 16) and 0xFF
                val g = (col shr 8) and 0xFF
                val b = col and 0xFF
                t++
                if (r > 210 && g > 170 && b < 75) gelb++
                if ((r > 180 && g > 180 && b > 180) || (r > 200 && g < 90 && b < 100) || (b > 200 && r < 100)) schrift++
                x += 2
            }
            y += 2
        }
        if (t == 0) return 0.0 to 0.0
        return (gelb.toDouble() / t.toDouble()) to (schrift.toDouble() / t.toDouble())
    }

    private fun detectTurnHeaderTeam(frame: ArgbFrameBuffer, xCoord: (Double) -> Double, yCoord: (Double) -> Double): TeamColor? {
        val w = frame.width
        val h = frame.height
        val px = frame.pixels
        val xs = max(0, xCoord(16.0).roundToInt())
        val xe = min(w, xCoord(260.0).roundToInt())
        val ys = max(0, yCoord(20.0).roundToInt())
        val ye = min(h, yCoord(88.0).roundToInt())
        if (xe <= xs || ye <= ys) return null
        var blueCnt = 0; var redCnt = 0
        var y = ys
        while (y < ye) {
            val row = y * w
            var x = xs
            while (x < xe) {
                val col = px[row + x]
                val r = (col shr 16) and 0xFF
                val g = (col shr 8) and 0xFF
                val b = col and 0xFF
                if (b > 185 && g > 120 && r < 110) blueCnt++
                if (r > 200 && g < 95 && b < 105) redCnt++
                x += 2
            }
            y += 2
        }
        return when {
            blueCnt > 18 && blueCnt > redCnt * 2 -> TeamColor.BLUE
            redCnt > 18 && redCnt > blueCnt * 2 -> TeamColor.RED
            else -> null
        }
    }

    /**
     * Exact port of `readPickDigit5Or6` (including inverted white-box digit detection when Blue Row 3 is active!):
     * Digit `5` on Blue Row 3 => Blue is First Pick (`1,4,5`); Digit `6` => Red is First Pick (`2,3,6`).
     */
    private fun readPickDigit5Or6(frame: ArgbFrameBuffer, xCoord: (Double) -> Double, yCoord: (Double) -> Double): TeamColor? {
        val w = frame.width
        val h = frame.height
        val px = frame.pixels
        val xs = max(0, xCoord(675.0).roundToInt())
        val xe = min(w, xCoord(735.0).roundToInt())
        val ys = max(0, yCoord(ZEILE[2] + 142.0).roundToInt())
        val ye = min(h, yCoord(ZEILE[2] + 196.0).roundToInt())
        if (xe <= xs + 6 || ye <= ys + 6) return null

        var bright = 0
        var dark = 0
        var total = 0
        for (y in ys until ye) {
            val row = y * w
            for (x in xs until xe) {
                val col = px[row + x]
                val luma = (((col shr 16) and 0xFF) + ((col shr 8) and 0xFF) + (col and 0xFF)) / 3
                total++
                if (luma > 185) bright++
                else if (luma < 85) dark++
            }
        }
        if (total == 0) return null
        val invertedWhiteBox = bright.toDouble() / total.toDouble() > 0.55

        // Compute horizontal stroke profile in lower-left vs upper-right quadrants (5 has open lower-left, 6 has closed lower-left!)
        val midX = (xs + xe) / 2
        val midY = (ys + ye) / 2
        var lowLeftInk = 0
        var upRightInk = 0
        var inkTotal = 0
        for (y in ys until ye) {
            val row = y * w
            for (x in xs until xe) {
                val col = px[row + x]
                val luma = (((col shr 16) and 0xFF) + ((col shr 8) and 0xFF) + (col and 0xFF)) / 3
                val isInk = if (invertedWhiteBox) luma < 110 else luma > 190
                if (isInk) {
                    inkTotal++
                    if (y > midY && x < midX) lowLeftInk++
                    if (y < midY && x > midX) upRightInk++
                }
            }
        }
        if (inkTotal < 18) return null
        val llRatio = lowLeftInk.toDouble() / inkTotal.toDouble()
        val urRatio = upRightInk.toDouble() / inkTotal.toDouble()
        // `6` has dense lower-left loop (`llRatio > 0.27`) and sparse upper-right (`urRatio < 0.14`);
        // `5` has top horizontal bar (`urRatio > 0.16`) and open lower-left (`llRatio < 0.22`).
        return when {
            urRatio > 0.17 && llRatio < 0.22 -> TeamColor.BLUE
            llRatio > 0.27 && urRatio < 0.14 -> TeamColor.RED
            else -> null
        }
    }

    private fun detectModeColor(frame: ArgbFrameBuffer, xCoord: (Double) -> Double, yCoord: (Double) -> Double): String? {
        val w = frame.width
        val h = frame.height
        val px = frame.pixels
        val votes = HashMap<String, Int>()
        for ((mx, my) in MAP_COLOR_POINTS) {
            val x = xCoord(mx).roundToInt().coerceIn(0, w - 1)
            val y = yCoord(my).roundToInt().coerceIn(0, h - 1)
            val col = px[y * w + x]
            val r = (col shr 16) and 0xFF
            val g = (col shr 8) and 0xFF
            val b = col and 0xFF
            val mode = when {
                r > 185 && g in 75..155 && b < 75 -> "KNOCKOUT"
                r > 175 && g < 85 && b < 95 -> "HOTZONE"
                b > 175 && g in 95..185 && r < 105 -> "BRAWLBALL"
                r in 115..190 && b > 170 && g < 95 -> "GEMGRAB"
                r > 155 && b > 150 && g in 60..130 -> "HEIST"
                b > 170 && g > 155 && r < 95 -> "BOUNTY"
                else -> null
            }
            if (mode != null) votes[mode] = (votes[mode] ?: 0) + 1
        }
        val top = votes.maxByOrNull { it.value } ?: return null
        return if (top.value >= 2) top.key else null
    }

    private fun extractMapTextVectors(
        frame: ArgbFrameBuffer,
        xCoord: (Double) -> Double,
        yCoord: (Double) -> Double
    ): List<FloatArray> {
        val out = ArrayList<FloatArray>(3)
        for (dy in doubleArrayOf(-4.0, 0.0, 4.0)) {
            out.add(extractText480(frame, xCoord(900.0), yCoord(62.0 + dy), xCoord(1255.0), yCoord(122.0 + dy)))
        }
        return out
    }

    private fun extractText480(
        frame: ArgbFrameBuffer,
        rawX0: Double,
        rawY0: Double,
        rawX1: Double,
        rawY1: Double
    ): FloatArray {
        val cols = 40
        val rows = 12
        val v = FloatArray(cols * rows)
        val w = frame.width
        val h = frame.height
        val px = frame.pixels
        val x0 = max(0, rawX0.roundToInt())
        val y0 = max(0, rawY0.roundToInt())
        val x1 = min(w, rawX1.roundToInt())
        val y1 = min(h, rawY1.roundToInt())
        if (x1 <= x0 || y1 <= y0) return v

        val n = FloatArray(cols * rows)
        val invW = cols.toDouble() / (x1 - x0).toDouble()
        val invH = rows.toDouble() / (y1 - y0).toDouble()
        for (y in y0 until y1) {
            val cy = min(rows - 1, ((y - y0) * invH).toInt())
            val rowBase = y * w
            val cyBase = cy * cols
            for (x in x0 until x1) {
                val cx = min(cols - 1, ((x - x0) * invW).toInt())
                val cIdx = cyBase + cx
                val col = px[rowBase + x]
                val r = (col shr 16) and 0xFF
                val g = (col shr 8) and 0xFF
                val b = col and 0xFF
                val isWhite = min(r, min(g, b)) > 185 && (max(r, max(g, b)) - min(r, min(g, b))) < 65
                if (isWhite) v[cIdx] += 1f
                n[cIdx] += 1f
            }
        }
        var sumSq = 0f
        for (i in v.indices) {
            if (n[i] > 0f) v[i] /= n[i]
            sumSq += v[i] * v[i]
        }
        val norm = sqrt(sumSq)
        if (norm > 1e-5f) {
            val inv = 1f / norm
            for (i in v.indices) v[i] *= inv
        }
        return v
    }
}
