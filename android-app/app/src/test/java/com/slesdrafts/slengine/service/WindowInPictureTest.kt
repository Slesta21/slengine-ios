package com.slesdrafts.slengine.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WindowInPictureTest {
    private val black = 0xFF0D0D0D.toInt()
    private val white = 0xFFFFFFFF.toInt()
    private val window = IntArray(4000) { if (it % 12 == 0) white else black }
    private fun game() = IntArray(4000) { i -> 0xFF000000.toInt() or ((i * 7919) and 0xFFFFFF) or 0x404040 }

    @Test fun knowsItsOwnWindow() {
        val w = WindowInPicture()
        repeat(3) { w.compare(window, window) }
        assertEquals(true, w.answer)
    }

    @Test fun seesTheGameBehindTheWindow() {
        val w = WindowInPicture()
        repeat(5) { w.compare(window, game()) }
        assertEquals(false, w.answer)
    }

    @Test fun oneOddPictureDecidesNothing() {
        val w = WindowInPicture()
        repeat(4) { w.compare(window, game()) }
        w.compare(window, window)
        w.compare(window, game())
        assertNull(w.answer)
    }

    /** With "Tap through" the game shines through our window a little. */
    @Test fun knowsTheTranslucentWindow() {
        val g = game()
        val mixed = IntArray(4000) { i ->
            fun c(s: Int) = ((window[i] shr s and 255) * 8 + (g[i] shr s and 255) * 2) / 10 shl s
            0xFF000000.toInt() or c(16) or c(8) or c(0)
        }
        assertEquals(true, WindowInPicture.vote(window, mixed))
    }

    /** Dark red and blue teams with light names on them: neither dark nor light places alone decide. */
    @Test fun darkTeamsBehindTheWindow() {
        val teams = IntArray(4000) { i -> if (i / 7 % 5 == 0) white else if (i < 2000) 0xFFA00A00.toInt() else 0xFF1450DC.toInt() }
        assertEquals(false, WindowInPicture.vote(window, teams))
    }

    @Test fun anEvenScreenSaysNothing() {
        assertNull(WindowInPicture.vote(window, IntArray(4000) { black }))
    }
}
