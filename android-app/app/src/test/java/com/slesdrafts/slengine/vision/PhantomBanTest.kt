package com.slesdrafts.slengine.vision

import com.slesdrafts.slengine.model.DraftMapInfo
import com.slesdrafts.slengine.model.DraftSnapshot
import org.junit.Assert.assertEquals
import org.junit.Test

/** The red "Exit" of the player search was read as three times Nita, and those bans stood in the real draft. */
class PhantomBanTest {
    private val tracker = DraftStateTracker()
    private val map = MapRecognitionResult(DraftMapInfo("HIDEOUT", "Hideout", "BOUNTY"), .9, "")
    private val empty = BanReading(true, false, null, 0f)

    private fun bans(at: MapRecognitionResult?, vararg b: Pair<Int, BanReading>): DraftSnapshot? = tracker.update(
        FrameAnalysisResult.EMPTY.copy(isDraftScreen = true, isBanPhase = true, isPickPhase = false, picks = emptyList(),
            bans = List(6) { i -> b.firstOrNull { it.first == i }?.second ?: empty }), at)

    private fun ban(key: String) = BanReading(false, true, key, .77f)
    private val nita = arrayOf(3 to ban("NITA"), 4 to ban("NITA"), 5 to ban("NITA"))

    @Test fun whatWasReadBeforeTheDraftIsForgotten() {
        repeat(8) { bans(null, *nita) }
        repeat(3) { tracker.update(FrameAnalysisResult.EMPTY, null) }
        assertEquals(emptyList<String>(), bans(map)!!.bans)
    }

    @Test fun aPlaceThatStaysEmptyHasNoBan() {
        repeat(4) { bans(map, *nita) }
        repeat(5) { bans(map, 0 to ban("BROCK")) }
        assertEquals(listOf("BROCK"), bans(map, 0 to ban("BROCK"))!!.bans)
    }

    @Test fun aShortGapOrOurWindowKeepsTheBan() {
        repeat(3) { bans(map, 3 to ban("MORTIS")) }
        repeat(4) { bans(map) }
        assertEquals(listOf("MORTIS"), bans(map, 3 to ban("MORTIS"))!!.redBans)
        repeat(20) { bans(map, 3 to empty.copy(isHidden = true)) }
        assertEquals(listOf("MORTIS"), bans(map, 3 to empty.copy(isHidden = true))!!.redBans)
    }

    private fun finished() {
        val keys = listOf("COLT", "BROCK", "GALE", "MAX", "LOU", "GUS")
        repeat(8) { tracker.update(FrameAnalysisResult.EMPTY.copy(isDraftScreen = true, isBanPhase = false, isPickPhase = true,
            picks = keys.map { SlotReading(false, true, 1.0, 1.0, it, .95f) }, bans = List(6) { empty }), map) }
        assertEquals(true, tracker.isFinished)
        repeat(60) { tracker.update(FrameAnalysisResult.EMPTY, null) }
    }

    @Test fun thePlayerSearchAfterAMatchIsNoNewDraft() {
        finished()
        repeat(40) { bans(null, *nita) }
        assertEquals(true, tracker.isFinished)
    }

    @Test fun aNewDraftAfterAMatchIsSeenByItsMap() {
        finished()
        repeat(20) { bans(map) }
        assertEquals(false, tracker.isFinished)
    }
}
