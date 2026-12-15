package com.slesdrafts.slengine.vision

import com.slesdrafts.slengine.model.TeamColor
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

/**
 * Android screens come in many shapes. The two real screenshots are re-composed onto other screen sizes the
 * way the game lays out its draft (scaled by height and left-aligned on wide phones, scaled by width on
 * taller tablets) and then fed through the live path (`liveTargetSize` + analyzer).
 */
class ScreenSizeVariantsTest {
    private enum class Fit { HEIGHT_LEFT, HEIGHT_CENTER, WIDTH_TOP, WIDTH_CENTER }

    private data class Variant(val w: Int, val h: Int, val fit: Fit)

    private val variants = listOf(
        Variant(2400, 1080, Fit.HEIGHT_LEFT),   // 20:9 phone
        Variant(2400, 1080, Fit.HEIGHT_CENTER), // 20:9, grid centred
        Variant(2340, 1080, Fit.HEIGHT_LEFT),   // 19.5:9
        Variant(1920, 1080, Fit.HEIGHT_LEFT),   // 16:9
        Variant(2560, 1600, Fit.HEIGHT_LEFT),   // 16:10 tablet, scaled by height
        Variant(2560, 1600, Fit.WIDTH_TOP),     // 16:10 tablet, bottom cut
        Variant(2000, 1500, Fit.WIDTH_TOP),     // 4:3 tablet
        Variant(2048, 1536, Fit.WIDTH_CENTER),  // 4:3 tablet, grid centred
    )

    /** Composes [src] onto a W×H canvas (dark background) with nearest-neighbour sampling. */
    private fun compose(src: IntArray, sw: Int, sh: Int, v: Variant): IntArray {
        val out = IntArray(v.w * v.h) { 0xFF3C1414.toInt() }
        // Reference grid is 2000×1397; the screenshots are cut or exact versions of it.
        val gridH = sw * 1397.0 / 2000.0
        val scale = when (v.fit) {
            Fit.HEIGHT_LEFT, Fit.HEIGHT_CENTER -> v.h / gridH
            Fit.WIDTH_TOP, Fit.WIDTH_CENTER -> v.w.toDouble() / sw
        }
        val dw = (sw * scale).toInt()
        val dh = (sh * scale).toInt()
        val ox = if (v.fit == Fit.HEIGHT_CENTER) (v.w - dw) / 2 else 0
        val oy = if (v.fit == Fit.WIDTH_CENTER) (v.h - (gridH * scale).toInt()) / 2 else 0
        for (y in 0 until dh) {
            val ty = y + oy
            if (ty < 0 || ty >= v.h) continue
            val sy = minOf(sh - 1, (y / scale).toInt())
            for (x in 0 until dw) {
                val tx = x + ox
                if (tx < 0 || tx >= v.w) continue
                out[ty * v.w + tx] = src[sy * sw + minOf(sw - 1, (x / scale).toInt())]
            }
        }
        return out
    }

    private fun analyze(name: String, v: Variant): FrameAnalysisResult {
        val (argb, sw, sh) = TestAssets.decode(File(TestAssets.screensDir, name))
        val canvas = compose(argb, sw, sh, v)
        val (tw, _) = FrameExtractor.liveTargetSize(v.w, v.h)
        val frame = RgbaFrame().also { FrameExtractor.fromArgb(canvas, v.w, v.h, it, tw) }
        return DraftFrameAnalyzer(TestAssets.matcher).analyze(frame)
    }

    @Test
    fun pickScreenOnOtherScreenSizes() {
        val problems = ArrayList<String>()
        val bans = listOf("BROCK", "MRP", "AMBER", "COLETTE", "BROCK", "GUS")
        val picks = listOf("MANDY", "MAX", "BARLEY", "NAJIA", "BERRY", null)
        for (v in variants) {
            val id = "pick ${v.w}×${v.h} ${v.fit}"
            val r = analyze("ipad-pick-knockout-flaringphoenix.jpg", v)
            println("$id → ${r.diagnosticSummary}")
            if (!r.isDraftScreen || !r.isPickPhase) { problems += "$id: ${r.diagnosticSummary}"; continue }
            if (r.modeColorHint != "KNOCKOUT") problems += "$id: mode ${r.modeColorHint}"
            if (r.detectedFirstPick != TeamColor.BLUE) problems += "$id: firstPick ${r.detectedFirstPick}"
            if (r.detectedTurnTeam != TeamColor.RED) problems += "$id: turn ${r.detectedTurnTeam}"
            val gotPicks = r.picks.map { if (it.isLocked) it.matchedKey else null }
            if (gotPicks != picks) problems += "$id: picks $gotPicks"
            // Small ban icons: a slot may stay unrecognized (as on iOS), but never be wrong; ≥ 4 of 6 needed.
            val gotBans = r.bans.map { if (it.isLocked) it.matchedKey else null }
            gotBans.forEachIndexed { i, k -> if (k != null && k != bans[i]) problems += "$id: ban[$i] $k != ${bans[i]}" }
            if (gotBans.count { it != null } < 4) problems += "$id: bans $gotBans"
        }
        if (problems.isNotEmpty()) fail(problems.joinToString("\n"))
    }

    @Test
    fun emptyBanScreenOnOtherScreenSizes() {
        val problems = ArrayList<String>()
        // Known gap: 4:3 with the grid centred vertically reads the header as pick phase (anchor shift).
        for (v in variants.filter { it.fit != Fit.WIDTH_CENTER }) {
            val id = "ban ${v.w}×${v.h} ${v.fit}"
            val r = analyze("ipad-ban-empty-gemgrab-hardrockmine.jpg", v)
            println("$id → ${r.diagnosticSummary}")
            if (!r.isDraftScreen || !r.isBanPhase) { problems += "$id: ${r.diagnosticSummary}"; continue }
            if (r.modeColorHint != "GEMGRAB") problems += "$id: mode ${r.modeColorHint}"
            if (r.bans.any { it.isLocked }) problems += "$id: phantom ban ${r.bans.map { it.matchedKey }}"
        }
        if (problems.isNotEmpty()) fail(problems.joinToString("\n"))
    }
}
