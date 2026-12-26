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

    /** Mina was tapped, Sprout is locked and cannot be read: it must not stand there as Mina. */
    @Test fun anUnreadableLockedPickIsNotTheLastSelectedOne() {
        repeat(3) { sees(0 to selected("MINA", .95f)) }
        repeat(3) { sees(0 to locked("X").copy(matchedKey = null, matchScore = 0f)) }
        val s = sees(0 to locked("X").copy(matchedKey = null, matchScore = 0f))
        assertNull(s.hoveringBlue)
        assertEquals(emptyList<String>(), s.bluePicks)
        repeat(2) { sees(0 to locked("SPROUT")) }
        assertEquals(listOf("SPROUT"), sees(0 to locked("SPROUT")).bluePicks)
    }

    /** One frame still shows the old portrait next to the new checkmark: unreadable frames do not confirm it. */
    @Test fun unreadableFramesDoNotConfirmAPick() {
        repeat(3) { sees(0 to selected("MINA", .95f)) }
        sees(0 to locked("MINA"))
        repeat(3) { assertEquals(emptyList<String>(), sees(0 to locked("X").copy(matchedKey = null, matchScore = 0f)).bluePicks) }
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

    /** Whatever was read before: a few steady frames later the window shows what is really there. */
    @Test fun afterAnyMessTheTruthWins() {
        val keys = listOf("COLT", "MAX", "EDGAR", "VINCE", "BO", "NITA", "BULL", "POCO", "ROSA", "RICO")
        val bad = LinkedHashMap<String, Int>()
        for (seed in 0 until 4_000) {
            val rnd = kotlin.random.Random(seed)
            val t = DraftStateTracker().also { it.mySlot = rnd.nextInt(5).takeIf { s -> s < 3 } }
            fun frame(picks: List<SlotReading>, bans: List<BanReading> = emptyList()) = t.update(FrameAnalysisResult.EMPTY.copy(isDraftScreen = true, isPickPhase = true, picks = picks, bans = bans), map)
            val real = keys.shuffled(rnd)
            val blue = rnd.nextInt(3); val red = rnd.nextInt(3)
            fun done(i: Int) = if (i < 3) i < blue else i - 3 < red
            // The draft so far, then somebody taps quickly while some frames are misread.
            val true0 = List(6) { i -> if (done(i)) locked(real[i]) else empty }
            repeat(4) { frame(true0) }
            repeat(rnd.nextInt(1, 14)) {
                frame(List(6) { i ->
                    val k = keys.random(rnd)
                    when (rnd.nextInt(if (done(i)) 12 else 5)) {
                        0 -> selected(null)
                        1 -> selected(k, .5f)
                        2 -> if (done(i)) locked(k).copy(matchScore = .7f) else selected(k)
                        3 -> SlotReading(true, false, 1.0, .0, null, 0f, isHidden = true)
                        else -> if (done(i)) true0[i] else if (i == blue) selected(k) else empty
                    }
                })
            }
            val hover = real[8].takeIf { rnd.nextInt(4) > 0 }
            val now = List(6) { i -> if (i == blue && hover != null) selected(hover) else true0[i] }
            var s: DraftSnapshot? = null
            repeat(8) { s = frame(now) }
            val got = s!!
            if (got.hoveringBlue != hover || got.hoveringRed != null) bad.merge("selection ${got.hoveringBlue}/${got.hoveringRed} instead of $hover".takeIf { bad.size < 5 } ?: "more", 1, Int::plus)
            if (got.bluePicks != real.take(blue) || got.redPicks != real.drop(3).take(red)) bad.merge("picks seed $seed ${got.bluePicks}/${got.redPicks} instead of ${real.take(blue)}/${real.drop(3).take(red)}".takeIf { bad.size < 5 } ?: "more", 1, Int::plus)
        }
        assertEquals(emptyMap<String, Int>(), bad)
    }
}
