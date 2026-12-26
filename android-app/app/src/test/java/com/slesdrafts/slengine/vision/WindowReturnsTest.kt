package com.slesdrafts.slengine.vision

import com.slesdrafts.slengine.model.DraftMapInfo
import com.slesdrafts.slengine.model.DraftSnapshot
import com.slesdrafts.slengine.service.MatchHiding
import com.slesdrafts.slengine.service.tipsBelong
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The window hides during the match and has to be there again in the next draft, whatever of its ban phase was seen. */
class WindowReturnsTest {
    private val tracker = DraftStateTracker()
    private val hiding = MatchHiding()
    private var now = 0L
    private val map = MapRecognitionResult(DraftMapInfo("OUTINTHEOPEN", "Out in the Open", "HOTZONE"), .9, "")
    private val empty = SlotReading(true, false, 1.0, .0, null, 0f)
    private fun locked(key: String) = SlotReading(false, true, .1, .2, key, .9f)
    private val six = listOf("COLT", "MAX", "EDGAR", "VINCE", "BO", "NITA").map { locked(it) }

    /** In the order of the live service: first the window, then the draft. */
    private fun picture(a: FrameAnalysisResult, m: MapRecognitionResult?): DraftSnapshot? {
        now += 200
        hiding.picture(a.isDraftScreen && tracker.currentMapInfo != null, tracker.isFinished, now, true, tracker.mapNamed)
        return tracker.update(a, m)
    }
    private fun picks(p: List<SlotReading>, m: MapRecognitionResult? = map) =
        picture(FrameAnalysisResult.EMPTY.copy(isDraftScreen = true, isPickPhase = true, isBanPhase = false, picks = p, bans = emptyList()), m)

    private fun draftAndMatch() {
        repeat(8) { picks(six) }
        assertTrue(tracker.isFinished)
        repeat(120) { picture(FrameAnalysisResult.EMPTY, null) }
        assertTrue("hidden for the match", hiding.hidden)
    }

    @Test fun banPhaseMissed() {
        draftAndMatch()
        var s: DraftSnapshot? = null
        repeat(12) { s = picks(List(6) { empty }) }
        assertFalse("window is back", hiding.hidden)
        assertEquals(0, s!!.totalPicks)
    }

    @Test fun firstPickAlreadyMade() {
        draftAndMatch()
        var s: DraftSnapshot? = null
        repeat(12) { s = picks(listOf(locked("ROSA")) + List(5) { empty }) }
        assertFalse("window is back", hiding.hidden)
        assertEquals(listOf("ROSA"), s!!.bluePicks)
    }

    /** In the ban phase of the next draft the marks wait for its map: the suggestions are still those of the last one. */
    @Test fun marksWaitForTheNewMap() {
        fun bans(m: MapRecognitionResult?) = picture(FrameAnalysisResult.EMPTY.copy(isDraftScreen = true, isPickPhase = false, isBanPhase = true, picks = List(6) { empty }, bans = emptyList()), m)
        val next = MapRecognitionResult(DraftMapInfo("HARDROCKMINE", "Hard Rock Mine", "GEMGRAB"), .9, "")
        draftAndMatch()
        assertFalse("before the first picture is read", tracker.suggestionsFit(true))
        bans(null)
        assertFalse("map not read yet", tracker.suggestionsFit(true))
        repeat(30) { bans(next) }
        assertTrue(tracker.suggestionsFit(true))
        assertEquals("HARDROCKMINE", tracker.currentMapInfo!!.key)
        assertTrue("picks are never held back", DraftStateTracker().suggestionsFit(false))
    }

    /** The suggestions follow the picture a moment later: those of another map or phase are not marked. */
    @Test fun oldSuggestionsAreNotMarked() {
        draftAndMatch()
        var pick: DraftSnapshot? = null
        repeat(12) { pick = picks(listOf(locked("ROSA")) + List(5) { empty }) }
        assertTrue(tipsBelong(pick, "OUTINTHEOPEN", false, true))
        assertFalse("other map", tipsBelong(pick, "HARDROCKMINE", false, true))
        assertFalse("bans of the next draft on the same map", tipsBelong(pick, "OUTINTHEOPEN", true, false))
        assertFalse("nothing read yet", tipsBelong(null, null, true, false))
        val ban = pick!!.copy(phase = com.slesdrafts.slengine.model.DraftPhase.BAN)
        assertTrue(tipsBelong(ban, "OUTINTHEOPEN", true, false))
        assertFalse("bans when the picks begin", tipsBelong(ban, "OUTINTHEOPEN", false, true))
    }

    /** "Final preparation" and a fight that looks like a draft do not bring it back. */
    @Test fun nothingElseBringsItBack() {
        repeat(8) { picks(six) }
        repeat(20) { picks(List(6) { empty }) }
        assertTrue("right after the last pick", tracker.isFinished)
        repeat(120) { picture(FrameAnalysisResult.EMPTY, null) }
        repeat(20) { picks(List(6) { empty }, null) }
        assertTrue("no map name", hiding.hidden)
        repeat(20) { picks(six) }
        assertTrue("all picks still there", hiding.hidden)
    }
}
