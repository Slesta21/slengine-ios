package com.slesdrafts.slengine.vision

import com.slesdrafts.slengine.model.DraftMapInfo
import com.slesdrafts.slengine.model.DraftSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Tapping quickly through the brawlers: the rating must belong to the brawler that is selected now. */
class SelectionTest {
    private val tracker = DraftStateTracker()
    private val map = MapRecognitionResult(DraftMapInfo("BELLESROCK", "Belle's Rock", "KNOCKOUT"), .9, "")
    private val empty = SlotReading(true, false, 1.0, .0, null, 0f)

    private fun sees(vararg slots: Pair<Int, SlotReading>): DraftSnapshot = tracker.update(
        FrameAnalysisResult.EMPTY.copy(isDraftScreen = true, isPickPhase = true, isBanPhase = false, picks = List(6) { i -> slots.firstOrNull { it.first == i }?.second ?: empty }, bans = emptyList()), map)!!

    private fun selected(key: String?, score: Float = .85f) = SlotReading(false, false, .1, .0, key, score)
    private fun locked(key: String) = SlotReading(false, true, .1, .2, key, .9f)

    @Test fun followsQuickChanges() {
        for (k in listOf("COLT", "MAX", "EDGAR", "VINCE", "COLT")) assertEquals(k, sees(0 to selected(k)).hoveringBlue)
    }

    @Test fun oneBadFrameChangesNothing() {
        sees(0 to selected("COLT"))
        assertEquals("COLT", sees(0 to selected(null)).hoveringBlue)
        assertEquals("COLT", sees(0 to selected("COLT")).hoveringBlue)
        assertEquals("COLT", sees(0 to selected("BO", .5f)).hoveringBlue)
    }

    @Test fun anUnreadableBrawlerDoesNotKeepTheRatingOfTheLastOne() {
        sees(0 to selected("COLT"))
        repeat(3) { sees(0 to selected(null)) }
        assertNull(sees(0 to selected(null)).hoveringBlue)
        sees(0 to selected("MAX"))
        repeat(3) { sees(0 to selected("BO", .5f)) }
        assertNull(sees(0 to selected("BO", .5f)).hoveringBlue)
        // And it is not locked as the last one either.
        repeat(3) { assertEquals(emptyList<String>(), sees(0 to locked("X").copy(matchedKey = null)).bluePicks) }
    }

    @Test fun twoTeammatesSelectAtOnce() {
        sees(1 to selected("COLT"), 2 to selected("MAX"))
        assertEquals("EDGAR", sees(1 to selected("COLT"), 2 to selected("EDGAR")).hoveringBlue)
        assertEquals("VINCE", sees(1 to selected("COLT"), 2 to selected("VINCE")).hoveringBlue)
        assertEquals("BO", sees(1 to selected("BO"), 2 to selected("VINCE")).hoveringBlue)
    }

    @Test fun theOwnSlotComesFirst() {
        tracker.mySlot = 2
        sees(1 to selected("COLT"), 2 to selected("MAX"))
        assertEquals("MAX", sees(1 to selected("BO"), 2 to selected("MAX")).hoveringBlue)
        assertEquals("BO", sees(1 to selected("BO")).hoveringBlue)
    }
}
