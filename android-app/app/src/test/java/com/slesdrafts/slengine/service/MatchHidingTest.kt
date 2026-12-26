package com.slesdrafts.slengine.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MatchHidingTest {
    private val m = MatchHiding()
    private fun run(draft: Boolean, complete: Boolean, from: Int, until: Int, on: Boolean = true) {
        for (t in from * 1000L until until * 1000L step 200L) m.picture(draft, complete, t, on)
    }

    @Test fun hidesInTheMatchAndComesBackWithTheNextDraft() {
        run(draft = false, complete = false, from = 0, until = 60)
        assertFalse("before the first draft it waits visibly", m.hidden)
        run(draft = true, complete = false, from = 60, until = 70)
        run(draft = true, complete = true, from = 70, until = 90)
        assertFalse("still on the draft screen", m.hidden)
        run(draft = false, complete = true, from = 90, until = 95)
        assertFalse(m.hidden)
        run(draft = false, complete = true, from = 95, until = 98)
        assertTrue(m.hidden)
        assertTrue("the next draft", !m.picture(true, false, 98_000, true) && m.picture(true, false, 98_200, true))
        assertFalse(m.hidden)
    }

    /** As in a recorded draft: some pictures of "Final preparation" pass for a draft. */
    @Test fun finalPreparationDoesNotBringItBack() {
        run(draft = true, complete = false, from = 0, until = 5)
        var changes = 0
        for (i in 0 until 100) if (m.picture(draft = i % 7 > 3, complete = true, nowMs = 5_000L + i * 200L, on = true)) changes++
        assertTrue(m.hidden)
        assertTrue("$changes", changes == 1)
    }

    @Test fun oneOddPictureInAFight() {
        run(draft = true, complete = false, from = 0, until = 5)
        run(draft = false, complete = false, from = 5, until = 15)
        assertTrue(m.hidden)
        for (i in 0 until 20) m.picture(draft = i % 2 == 0, complete = false, nowMs = 15_000L + i * 200L, on = true)
        assertTrue(m.hidden)
    }

    @Test fun byHandAndSwitchedOff() {
        run(draft = true, complete = false, from = 0, until = 5)
        run(draft = false, complete = true, from = 5, until = 15)
        assertTrue(m.show())
        run(draft = false, complete = true, from = 15, until = 90)
        assertFalse("asked back: stays", m.hidden)
        run(draft = true, complete = false, from = 90, until = 95)
        run(draft = false, complete = true, from = 95, until = 105)
        assertTrue(m.hidden)
        assertTrue("switched off while hidden", m.picture(false, true, 105_000, false))
        assertFalse(m.hidden)
    }

    @Test fun aFightThatLooksLikeADraftNamesNoMap() {
        run(draft = true, complete = false, from = 0, until = 5)
        run(draft = false, complete = false, from = 5, until = 15)
        for (i in 0 until 50) m.picture(true, false, 15_000L + i * 200L, true, named = false)
        assertTrue(m.hidden)
        repeat(2) { m.picture(true, false, 26_000L + it * 200L, true, named = true) }
        assertFalse(m.hidden)
    }

    @Test fun anUnreadableMapNameDoesNotHideTheWholeNextDraft() {
        run(draft = true, complete = false, from = 0, until = 5)
        run(draft = false, complete = false, from = 5, until = 15)
        assertTrue(m.hidden)
        for (i in 0..16) m.picture(true, false, 15_000L + i * 1_000L, true, named = false)
        assertFalse(m.hidden)
    }
}
