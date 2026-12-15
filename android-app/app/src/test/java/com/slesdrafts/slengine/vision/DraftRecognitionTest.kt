package com.slesdrafts.slengine.vision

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
