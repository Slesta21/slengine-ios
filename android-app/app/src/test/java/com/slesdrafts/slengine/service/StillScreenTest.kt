package com.slesdrafts.slengine.service

import com.slesdrafts.slengine.service.StillScreen.Step.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StillScreenTest {
    @Test fun nothingWhileTheGameMoves() {
        val s = StillScreen()
        repeat(100) { assertEquals(NOTHING, s.next(16)) }
    }

    @Test fun asksThenReconnectsAndGetsRarer() {
        val s = StillScreen()
        assertEquals(listOf(REDRAW, REDRAW, RECONNECT), List(3) { s.next(700L * (it + 1)) })
        val later = List(850) { s.next(9_000) }.count { it == RECONNECT } // about ten minutes
        assertTrue("$later", later in 5..30)
        assertEquals(NOTHING, s.next(20))
        assertEquals(REDRAW, s.next(800))
    }
}
