package com.slesdrafts.slengine.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PipRestTest {
    /** Pip swung about 25 times a second for as long as the best brawler was out of sight: whole drafts long. */
    @Test fun pipStopsLookingAround() {
        assertTrue(PipGuide.looksAround(0))
        assertFalse(PipGuide.looksAround(5_000))
        assertEquals("comes to rest where the swing began", 0L, PipGuide.SEARCH_MS % 2_400)
    }

    @Test fun noFlightOnAHotPhone() = assertFalse(HudDeparture.allowed(reduceMotion = false, hot = true))
}
