package com.slesdrafts.slengine.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class BreakTest {
    private val end = ZonedDateTime.of(2027, 1, 5, 0, 0, 0, 0, ZoneId.of("Europe/Berlin")).toInstant().toEpochMilli()

    @Test fun endsOnTheFifthOfJanuary() = assertEquals(end, Break.END_MS)

    @Test fun restsWithoutAnAnswerUntilTheDay() {
        assertTrue(Break.rests(end - 1, opened = false, serverPaused = false))
        assertFalse(Break.rests(end, opened = false, serverPaused = false))
    }

    @Test fun theServerOpensEarlierAndCanStillPauseLater() {
        assertFalse(Break.rests(end - 1, opened = true, serverPaused = false))
        assertTrue(Break.rests(end - 1, opened = true, serverPaused = true))
        assertTrue(Break.rests(end + 1, opened = true, serverPaused = true))
    }
}
