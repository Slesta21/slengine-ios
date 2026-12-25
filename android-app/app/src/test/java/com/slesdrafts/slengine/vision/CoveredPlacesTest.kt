package com.slesdrafts.slengine.vision

import com.slesdrafts.slengine.model.DraftSnapshot
import com.slesdrafts.slengine.model.MapCatalog
import com.slesdrafts.slengine.model.TeamColor
import com.slesdrafts.slengine.service.HudNotice
import com.slesdrafts.slengine.service.OverlayPlacement
import com.slesdrafts.slengine.vision.core.DraftAreas
import com.slesdrafts.slengine.vision.core.NormRect
import com.slesdrafts.slengine.vision.core.RgbaFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import com.slesdrafts.slengine.vision.core.DraftFrameAnalyzer as CoreAnalyzer

/** Our window lies on a pick, a ban or the map name (real screenshots, window painted in like the capture shows it). */
class CoveredPlacesTest {
    companion object {
        @BeforeClass @JvmStatic fun load() = TestAssets.loadReferences()
        const val TABLET = "ipad-pick-knockout-flaringphoenix.jpg"
        const val PHONE = "phone-pick-gemgrab-gemfort-hover.jpg"
        val PICKS = listOf("MANDY", "MAX", null, "BARLEY", "NAJIA", null)
    }

    private val core = CoreAnalyzer()
    private val tracker = DraftStateTracker()
    private val map = MapCatalog.mapForKey("FLARINGPHOENIX")!!.let { MapRecognitionResult(it, 0.9, it.name) }
    private var areas: DraftAreas? = null

    /** One live frame with the window at [hud]. */
    private fun frame(file: String, hud: NormRect?, bar: Double = 0.0): DraftSnapshot? {
        val f = TestAssets.liveFrame(file)
        if (bar > 0) f.pixels.fill(0xFF000000.toInt(), (f.height * (1 - bar)).toInt() * f.width, f.height * f.width)
        if (hud != null) for (y in 0 until f.height) for (x in 0 until f.width) {
            val nx = x.toDouble() / f.width; val ny = y.toDouble() / f.height
            if (nx >= hud.x && nx < hud.x + hud.width && ny >= hud.y && ny < hud.y + hud.height)
                f.pixels[y * f.width + x] = if ((x / 40) % 3 == 0) 0xFFFAFAFA.toInt() else 0xFF0A0A0C.toInt()
        }
        core.occlusion = hud
        val (p, b) = tracker.confirmedExclusions
        val r = core.analyze(RgbaFrame().also { it.copyFromArgb(f.pixels, f.width, f.height) }, lockedPicksBySlot = p, lockedBanKeys = b)
        areas = r.areas
        return tracker.update(FrameAnalysisResult.EMPTY.copy(
            isDraftScreen = r.isDraftScreen, isBanPhase = r.isBanPhase, isPickPhase = r.isPickPhase,
            picks = r.picks.map { SlotReading(it.isEmpty, it.isLocked, it.teamColorRatio, it.greenRatio, it.matchedKey, it.matchScore, it.isHidden) },
            bans = r.bans.map { BanReading(it.isEmpty, it.isLocked, it.matchedKey, it.matchScore) },
            detectedFirstPick = r.detectedFirstPick, detectedTurnTeam = r.detectedTurnTeam, areas = r.areas,
        ), map)
    }

    private fun over(slot: Int): NormRect = areas!!.picks[slot][0].let { NormRect(it.x - 0.01, it.y - 0.01, it.width + 0.02, it.height + 0.02) }

    private fun picks(s: DraftSnapshot?) = s!!.bluePicks to s.redPicks

    @Test
    fun knownPicksStayUnderTheWindow() {
        var s: DraftSnapshot? = null
        repeat(4) { s = frame(TABLET, null) }
        val before = picks(s)
        assertTrue("$before", before.first.size >= 2 && before.second.size >= 2)
        for (slot in 0..5) {
            val hud = over(slot)
            repeat(25) { s = frame(TABLET, hud) }
            assertEquals("window on slot $slot", before, picks(s))
            // Nothing is missing there any more, so the window says nothing.
            if (slot !in tracker.open.picks) assertNull(OverlayPlacement.notice(hud, areas!!, tracker.open))
        }
    }

    /** Android 10 with its button bar at the bottom: the full window over nearly the whole red field (emulator run). */
    @Test
    fun windowOverTheRedFieldWithButtonBar() {
        var s: DraftSnapshot? = null
        repeat(5) { s = frame(TABLET, null, 0.069) }
        val before = picks(s)
        val hud = NormRect(46 / 2000.0, 704 / 1396.0, 849 / 2000.0, 500 / 1396.0)
        repeat(30) {
            s = frame(TABLET, hud, 0.069)
            assertNotNull("frame $it", areas)
        }
        assertEquals(before, picks(s))
    }

    @Test
    fun onlyTheCheckmarkCovered() {
        var s: DraftSnapshot? = null
        repeat(4) { s = frame(TABLET, null) }
        val before = picks(s)
        val check = areas!!.picks[0][1]
        repeat(25) { s = frame(TABLET, check) }
        assertEquals(before, picks(s))
    }

    @Test
    fun missingPickIsReportedAndReadAfterMoving() {
        frame(TABLET, null)
        val slot0 = over(0)
        tracker.reset(); core.resetCache()
        var s: DraftSnapshot? = null
        repeat(8) { s = frame(TABLET, slot0) }
        assertFalse("first blue pick is covered: ${s!!.bluePicks}", "MANDY" in s!!.bluePicks)
        assertEquals(HudNotice.Kind.PICK, OverlayPlacement.notice(slot0, areas!!, tracker.open)?.kind)
        val spot = OverlayPlacement.free(slot0.x, slot0.y, 0.4, 0.3, areas!!, 0.01, 0.01)!!
        val moved = NormRect(spot.first, spot.second, 0.4, 0.3)
        assertNull(OverlayPlacement.notice(moved, areas!!, DraftStateTracker.Open((0..5).toSet(), (0..5).toSet(), true)))
        repeat(6) { s = frame(TABLET, moved) }
        assertTrue("${s!!.bluePicks}", "MANDY" in s!!.bluePicks)
        assertTrue(s!!.fitsOrder)
        assertEquals(TeamColor.BLUE, s!!.firstPick)
    }

    @Test
    fun mapNameAndBans() {
        frame(TABLET, null)
        val a = areas!!
        assertEquals(HudNotice.Kind.MAP, OverlayPlacement.notice(a.map, a, DraftStateTracker.Open(map = true))?.kind)
        assertNull(OverlayPlacement.notice(a.map, a, DraftStateTracker.Open(map = false)))
        assertEquals(HudNotice(HudNotice.Kind.BAN, 1), OverlayPlacement.notice(a.bans[4], a, DraftStateTracker.Open(bans = setOf(4))))
    }

    /** The full window at its default size finds room on a tablet and on a 20:9 phone. */
    @Test
    fun thereIsRoomOnPhoneAndTablet() {
        for ((file, wDp, hDp) in listOf(Triple(TABLET, 1100.0, 770.0), Triple(PHONE, 890.0, 400.0))) {
            frame(file, null)
            val w = 448 * 0.82 / wDp
            val h = 264 * 0.82 / hDp
            for (x in listOf(0.0, 0.2, 1 - w)) for (y in listOf(0.0, 1 - h)) {
                val spot = OverlayPlacement.free(x, y, w, h, areas!!, 12 / wDp, 12 / hDp)
                assertNotNull("$file from $x/$y", spot)
                val all = DraftStateTracker.Open((0..5).toSet(), (0..5).toSet(), true)
                assertNull(OverlayPlacement.notice(NormRect(spot!!.first, spot.second, w, h), areas!!, all))
            }
        }
    }
}
