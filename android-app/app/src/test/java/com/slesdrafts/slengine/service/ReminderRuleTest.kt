package com.slesdrafts.slengine.service

import android.app.usage.UsageEvents.Event
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReminderRuleTest {
    @Test fun oncePerVisit() {
        val r = ReminderRule()
        assertFalse(r.shouldShow(false, false, 0))
        assertTrue(r.shouldShow(true, false, 1_000))
        assertFalse(r.shouldShow(true, false, 4_000))
        // Cancelled in the capture dialog and straight back: no second notice.
        assertFalse(r.shouldShow(false, false, 5_000))
        assertFalse(r.shouldShow(true, false, 15_000))
        assertFalse(r.shouldShow(false, false, 20_000))
        assertTrue(r.shouldShow(true, false, 20_000 + ReminderRule.NEW_VISIT_MS))
    }

    @Test fun quietWhileLiveIsOnAndOnceWhenItEnds() {
        val r = ReminderRule()
        assertFalse(r.shouldShow(true, true, 0))
        assertTrue(r.shouldShow(true, false, 3_000))
        assertFalse(r.shouldShow(true, false, 6_000))
    }

    @Test fun onlyTheGameCounts() {
        val w = GameWatch { 0L }
        fun see(app: String, type: Int) = w.see(app, type).let { w.gameInFront }
        assertEquals(false, see("com.other", Event.MOVE_TO_FOREGROUND))
        assertEquals(true, see(GameWatch.GAME, Event.MOVE_TO_FOREGROUND))
        assertEquals(true, see("com.other", Event.MOVE_TO_BACKGROUND))
        assertEquals(false, see(GameWatch.GAME, Event.MOVE_TO_BACKGROUND))
        see(GameWatch.GAME, Event.MOVE_TO_FOREGROUND)
        assertEquals(false, see("com.other", Event.MOVE_TO_FOREGROUND))
    }
}
