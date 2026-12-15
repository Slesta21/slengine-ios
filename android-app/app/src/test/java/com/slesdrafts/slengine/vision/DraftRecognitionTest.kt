package com.slesdrafts.slengine.vision

import android.graphics.RectF
import com.slesdrafts.slengine.model.MapCatalog
import com.slesdrafts.slengine.model.TeamColor
import com.slesdrafts.slengine.vision.TestAssets.Fit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.BeforeClass
import org.junit.Test

/**
 * Real screenshots through the live path (capture size → analyzer → tracker), natively and re-composed onto
 * the screen shapes Android phones and tablets have (the game scales the draft by height on wide phones and
 * by width on taller tablets).
 */
class DraftRecognitionTest {
    companion object {
        const val PICK = "ipad-pick-knockout-flaringphoenix.jpg"
        const val BAN = "ipad-ban-empty-gemgrab-hardrockmine.jpg"
        val PICKS = listOf("MANDY", "MAX", "BARLEY", "NAJIA", "BERRY", null)
        val BANS = listOf("BROCK", "MRP", "AMBER", "COLETTE", "BROCK", "GUS")

        data class Screen(val w: Int, val h: Int, val fit: Fit)

        val SCREENS = listOf(
            Screen(0, 0, Fit.NATIVE),
            Screen(2400, 1080, Fit.HEIGHT_LEFT),   // 20:9 phone
            Screen(2400, 1080, Fit.HEIGHT_CENTER), // 20:9, grid centred
            Screen(2340, 1080, Fit.HEIGHT_LEFT),   // 19.5:9
            Screen(1920, 1080, Fit.HEIGHT_LEFT),   // 16:9
            Screen(2560, 1600, Fit.HEIGHT_LEFT),   // 16:10 tablet scaled by height
            Screen(2560, 1600, Fit.WIDTH_TOP),     // 16:10 tablet, bottom cut
            Screen(2000, 1500, Fit.WIDTH_TOP),     // 4:3
            Screen(2048, 1536, Fit.WIDTH_CENTER),  // 4:3, grid centred
        )

        @BeforeClass @JvmStatic
        fun refs() = TestAssets.loadReferences()
    }

    @Test
    fun referencesLoad() {
        // The bundled files hold > 1000 portrait vectors; 0 meant nothing could ever be matched.
        assertTrue("references: ${ReferenceMatcher.totalReferenceCount}", ReferenceMatcher.totalReferenceCount > 1000)
    }

    @Test
    fun pickScreenOnAllScreenSizes() {
        val problems = ArrayList<String>()
        for (s in SCREENS) {
            val id = "pick ${s.w}×${s.h} ${s.fit}"
            val r = DraftFrameAnalyzer().analyze(TestAssets.liveFrame(PICK, s.w, s.h, s.fit))
            println("$id → ${r.diagnosticSummary}")
            if (!r.isDraftScreen || !r.isPickPhase) { problems += "$id: ${r.diagnosticSummary}"; continue }
            if (r.modeColorHint != "KNOCKOUT") problems += "$id: mode ${r.modeColorHint}"
            if (r.detectedFirstPick != TeamColor.BLUE) problems += "$id: firstPick ${r.detectedFirstPick}"
            if (r.detectedTurnTeam != TeamColor.RED) problems += "$id: turn ${r.detectedTurnTeam}"
            val picks = r.picks.map { if (it.isLocked) it.matchedKey else null }
            if (picks != PICKS) problems += "$id: picks $picks"
            // Small ban icons: one may stay unrecognized (same on iOS), none may be wrong.
            val bans = r.bans.map { it.matchedKey }
            bans.forEachIndexed { i, k -> if (k != null && k != BANS[i]) problems += "$id: ban[$i] $k != ${BANS[i]}" }
            if (bans.count { it != null } < 5) problems += "$id: bans $bans"
            if (r.blueNameNormalizedRects.size != 3) problems += "$id: name strips ${r.blueNameNormalizedRects.size}"
            if (r.mapTextVectors.isEmpty()) problems += "$id: no map vectors"
        }
        if (problems.isNotEmpty()) fail(problems.joinToString("\n"))
    }

    @Test
    fun emptyBanScreenOnAllScreenSizes() {
        val problems = ArrayList<String>()
        for (s in SCREENS) {
            val id = "ban ${s.w}×${s.h} ${s.fit}"
            val r = DraftFrameAnalyzer().analyze(TestAssets.liveFrame(BAN, s.w, s.h, s.fit))
            println("$id → ${r.diagnosticSummary}")
            if (!r.isDraftScreen || !r.isBanPhase) { problems += "$id: ${r.diagnosticSummary}"; continue }
            if (r.modeColorHint != "GEMGRAB") problems += "$id: mode ${r.modeColorHint}"
            if (r.bans.any { it.matchedKey != null }) problems += "$id: phantom ban ${r.bans.map { it.matchedKey }}"
        }
        if (problems.isNotEmpty()) fail(problems.joinToString("\n"))
    }

    /**
     * Real 20:9 phone screenshot (user report "nothing recognized, not even the map"): the game scales the
     * draft by height and cuts its bottom, so the lower probes are off-screen; the HUD sits over the grid.
     */
    @Test
    fun widePhoneWithCutGridAndHud() {
        val a = DraftFrameAnalyzer()
        a.setOcclusion(RectF(1043f / 2000, 645f / 923, 1985f / 2000, 915f / 923))
        val r = a.analyze(TestAssets.liveFrame("phone-wide-pick-brawlball-centerstage.jpg"))
        println("wide phone → ${r.diagnosticSummary} bans=${r.bans.map { it.matchedKey }}")
        assertTrue(r.diagnosticSummary, r.isDraftScreen && r.isPickPhase)
        assertEquals("BRAWLBALL", r.modeColorHint)
        assertEquals(listOf("VINCE", "LILY", "RICO", "BO", "SURGE", "AMBER"), r.bans.map { it.matchedKey })
        assertTrue("picks ${r.picks.map { it.matchedKey }}", r.picks.all { it.matchedKey == null })
        assertEquals(TeamColor.RED, r.detectedTurnTeam)
        // Map header crop must land on the "BRAWL BALL / Center Stage" pill (OCR reads it from there).
        val m = r.mapHeaderNormalizedRect!!
        assertTrue("map rect $m", m.left in 0.37f..0.45f && m.top < 0.03f && m.right in 0.52f..0.60f && m.bottom in 0.08f..0.14f)
    }

    /**
     * Real 3:2 tablet screenshot (user report "Shelly was banned, not Nori"): the HUD covers the blue team's
     * lower rows. Before, its pixels were read as game and the whole grid was located wrongly.
     */
    @Test
    fun tabletWithHudOverTheBlueTeam() {
        val a = DraftFrameAnalyzer()
        a.setOcclusion(RectF(5f / 2000, 352f / 1335, 675f / 2000, 775f / 1335))
        val r = a.analyze(TestAssets.liveFrame("ipad-pick-brawlball-centerstage-shellyban.jpg"))
        println("tablet + HUD → ${r.diagnosticSummary} bans=${r.bans.map { it.matchedKey }}")
        assertTrue(r.diagnosticSummary, r.isDraftScreen && r.isPickPhase)
        assertEquals("BRAWLBALL", r.modeColorHint)
        assertEquals(listOf("SHELLY", null, null, null, null, null), r.bans.map { it.matchedKey })
        assertTrue("picks ${r.picks.map { it.matchedKey }}", r.picks.all { it.matchedKey == null })
        // Slots under the HUD carry no information: neither empty nor a brawler.
        assertTrue(!r.picks[1].isEmpty && !r.picks[2].isEmpty)
        val m = r.mapHeaderNormalizedRect!!
        assertTrue("map rect $m", m.left in 0.40f..0.50f && m.top < 0.03f && m.right in 0.58f..0.66f)
    }

    /** Real phone screenshot (user report): phone held upright, game as a band in the middle, HUD on top. */
    @Test
    fun portraitPhoneWithLetterboxedGame() {
        val r = DraftFrameAnalyzer().analyze(TestAssets.liveFrame("phone-portrait-ban-bounty-hideout.jpg"))
        println("portrait → ${r.diagnosticSummary}")
        assertTrue(r.diagnosticSummary, r.isDraftScreen && r.isBanPhase)
        assertEquals("BOUNTY", r.modeColorHint)
        assertTrue("no phantom bans ${r.bans.map { it.matchedKey }}", r.bans.all { it.matchedKey == null })
        assertNotNull(r.mapHeaderNormalizedRect)
    }

    @Test
    fun trackerLocksPicksAndBansOnAWidePhone() {
        val frame = TestAssets.liveFrame(PICK, 2400, 1080, Fit.HEIGHT_LEFT)
        val analyzer = DraftFrameAnalyzer()
        val tracker = DraftStateTracker()
        val map = MapCatalog.mapForKey("FLARINGPHOENIX") ?: error("map")
        var snap: com.slesdrafts.slengine.model.DraftSnapshot? = null
        repeat(4) {
            val (picks, bans) = tracker.confirmedExclusions
            snap = tracker.update(analyzer.analyze(frame, picks, bans), MapRecognitionResult(map, 0.9, map.name))
        }
        val s = snap
        assertNotNull(s)
        s!!
        assertEquals(listOf("MANDY", "MAX", "BARLEY"), s.bluePicks)
        assertEquals(listOf("NAJIA", "BERRY"), s.redPicks)
        assertEquals(TeamColor.BLUE, s.firstPick)
        assertTrue("bans ${s.bans}", s.bans.containsAll(listOf("BROCK", "MRP", "AMBER", "COLETTE", "GUS")))
    }

    @Test
    fun captureSizeKeepsTheDraftLargeEnough() {
        assertEquals(960 to 670, LiveCaptureSize.fit(2000, 1397))
        assertEquals(1488 to 670, LiveCaptureSize.fit(2400, 1080))
        assertEquals(670 to 1488, LiveCaptureSize.fit(1080, 2400))
        assertEquals(1600 to 576, LiveCaptureSize.fit(3200, 1152))
        assertEquals(960 to 720, LiveCaptureSize.fit(2048, 1536))
    }
}
