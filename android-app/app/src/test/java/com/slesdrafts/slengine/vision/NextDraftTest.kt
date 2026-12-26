package com.slesdrafts.slengine.vision

import com.slesdrafts.slengine.engine.SlengineSessionStore
import com.slesdrafts.slengine.model.DraftMapInfo
import com.slesdrafts.slengine.model.DraftPhase
import com.slesdrafts.slengine.model.DraftSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The result of the last draft stayed on the screen while the bans of the next one were running. */
class NextDraftTest {
    private val tracker = DraftStateTracker()
    private val old = MapRecognitionResult(DraftMapInfo("HIDEOUT", "Hideout", "BOUNTY"), .9, "")
    private val new = MapRecognitionResult(DraftMapInfo("SAFEZONE", "Safe Zone", "HEIST"), .9, "")
    private val keys = listOf("EMZ", "MOE", "ALLI", "STU", "SPIKE", "JANET")
    private val empty = SlotReading(true, false, 1.0, .0, null, 0f)

    private fun picks(n: Int, map: MapRecognitionResult?) = tracker.update(FrameAnalysisResult.EMPTY.copy(isDraftScreen = true, isPickPhase = true,
        picks = List(6) { if (it < n) SlotReading(false, true, .1, .2, keys[it], .95f) else empty }), map)
    private fun bans(map: MapRecognitionResult?, header: Boolean = true) = tracker.update(FrameAnalysisResult.EMPTY.copy(isDraftScreen = true, isBanPhase = true, hasBanHeader = header,
        bans = List(6) { BanReading(true, false, null, 0f) }), map)
    private fun away(n: Int) = repeat(n) { tracker.update(FrameAnalysisResult.EMPTY, null) }

    private fun finished(): DraftSnapshot { repeat(5) { picks(6, old) }; assertTrue(tracker.isFinished); return picks(6, old)!! }

    @Test fun afterACompleteDraftThreePicturesOfTheBansAreEnough() {
        val held = finished()
        away(10)
        repeat(2) { assertEquals(DraftPhase.FINISHED, bans(null)!!.phase) }
        assertEquals("not with the old map", null, bans(null))
        val s = bans(new)!!
        assertEquals("SAFEZONE" to DraftPhase.BAN, s.mapKey to s.phase)
        assertEquals(0, s.totalPicks)
        // Most pictures carry no map name; they must not hold the old result.
        val quiet = bans(null)!!
        assertFalse(quiet.mapRecognized)
        assertFalse(SlengineSessionStore.shouldKeepHeld(held, quiet))
    }

    @Test fun anUnreadableMapDoesNotHoldTheOldResultForEver() {
        finished()
        assertFalse(tracker.nameMissing)
        repeat(8) { bans(null) }
        // Pinball Dreams stood above a draft on Sneaky Fields (game in Ukrainian): the old map must not come back.
        repeat(40) { assertEquals(null, bans(null)) }
        assertTrue("the old result is taken away", tracker.nameMissing)
        val s = bans(new)!!
        assertEquals("SAFEZONE" to DraftPhase.BAN, s.mapKey to s.phase)
        assertFalse(tracker.nameMissing)
    }

    @Test fun someoneLeftInTheMiddle() {
        repeat(5) { picks(3, old) }
        away(8)
        repeat(3) { bans(new) }
        assertEquals(0, bans(new)!!.totalPicks)
    }

    /** "Final preparation" looks like a ban phase but for the headline; it lasts 15 seconds. */
    @Test fun thePreparationKeepsTheResult() {
        finished()
        away(8)
        repeat(80) { assertEquals(6, bans(null, header = false)!!.totalPicks) }
    }

    @Test fun aLanguageWithAnotherHeadlineStillGetsItsNextDraft() {
        finished()
        repeat(15) { bans(null, header = false) }
        away(60)
        repeat(18) { bans(new, header = false) }
        assertEquals(0, bans(new, header = false)!!.totalPicks)
    }

    @Test fun aFlickerInARunningDraftChangesNothing() {
        repeat(5) { picks(3, old) }
        repeat(10) { bans(null) }
        assertEquals(3, picks(3, old)!!.totalPicks)
    }

    @Test fun theSameResultIsNotReplacedByHalfOfIt() {
        val held = finished()
        assertTrue(SlengineSessionStore.shouldKeepHeld(held, held.copy(phase = DraftPhase.PICK, bluePicks = held.bluePicks.take(1), redPicks = emptyList(), mapRecognized = false)))
    }

    /** The bans were missed (late from the lobby, or their headline was not read): the picks must not stay on the old result. */
    @Test fun aDraftThatIsFirstSeenInThePicks() {
        finished()
        away(60)
        repeat(8) { picks(2, old) }
        assertFalse(tracker.isFinished)
        assertEquals(2, picks(2, old)!!.totalPicks)
    }

    @Test fun aFightThatOnceLookedLikeADraftDoesNotHideTheNextOne() {
        finished()
        away(60)
        picks(0, null)
        away(5)
        repeat(8) { picks(1, old) }
        assertFalse(tracker.isFinished)
    }

    @Test fun picksWithoutAMapNameKeepTheResult() {
        finished()
        away(60)
        repeat(40) { picks(0, null) }
        assertTrue(tracker.isFinished)
    }

    @Test fun lostCheckmarksRightAfterTheDraftKeepTheResult() {
        finished()
        away(8)
        repeat(40) { picks(0, old) }
        assertTrue(tracker.isFinished)
    }

    /** Game in Portuguese: one unsure reading of the new name kept the map of the last draft. */
    @Test fun anUnsureReadingDoesNotKeepTheOldMap() {
        val weak = MapRecognitionResult(DraftMapInfo("UNDERMINE", "Undermine", "GEMGRAB"), .6, "")
        finished()
        away(10)
        repeat(2) { bans(null) }
        assertEquals(null, bans(weak))
        repeat(5) { assertEquals(null, bans(null)) }
        assertEquals("SAFEZONE", bans(new)!!.mapKey)
        // Unsure readings in between do not hold up the change to the map that is read clearly.
        repeat(5) { picks(2, new) }
        repeat(3) { picks(2, old); picks(2, weak) }
        assertEquals("HIDEOUT", picks(2, old)!!.mapKey)
    }
}
