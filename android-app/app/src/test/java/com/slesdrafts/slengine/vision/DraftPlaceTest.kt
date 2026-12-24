package com.slesdrafts.slengine.vision

import com.slesdrafts.slengine.vision.core.DraftFrameAnalyzer
import com.slesdrafts.slengine.vision.core.NormRect
import com.slesdrafts.slengine.vision.core.RgbaFrame
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Finding the draft again after leaving the game, and correcting a place found while the picture was still moving. */
class DraftPlaceTest {
    private val names = listOf("phone-wide-pick-brawlball-centerstage.jpg", "phone-pick-gemgrab-gemfort-hover.jpg", "ipad-pick-knockout-flaringphoenix.jpg")
    /** Our window over "VS" and one, two or all of the red boxes (places from the emulator run that lost the draft). */
    private val spots = listOf(NormRect(0.12, 0.40, 0.4245, 0.54), NormRect(0.048, 0.458, 0.4245, 0.542), NormRect(0.247, 0.387, 0.4245, 0.542))

    @Before fun load() = TestAssets.loadReferences()

    private fun frame(name: String) = TestAssets.liveFrame(name)
    private fun rgba(f: ArgbFrameBuffer) = RgbaFrame().also { it.copyFromArgb(f.pixels, f.width, f.height) }

    private fun covered(f: ArgbFrameBuffer, middle: NormRect) = rgba(f).also { r ->
        for (y in (middle.y * r.height).toInt() until ((middle.y + middle.height) * r.height).toInt())
            for (x in (middle.x * r.width).toInt() until ((middle.x + middle.width) * r.width).toInt()) for (c in 0..2) r.pixels[(y * r.width + x) * 4 + c] = 12
    }

    /** A tablet with one plain color. */
    private fun tablet(blue: Boolean) = RgbaFrame().also { it.copyFromArgb(IntArray(1072 * 670) { if (blue) 0xFF1450FF.toInt() else 0xFF960A00.toInt() }, 1072, 670) }

    private fun other(f: ArgbFrameBuffer) = RgbaFrame().also { it.copyFromArgb(IntArray(f.width * f.height) { 0xFF101014.toInt() }, f.width, f.height) }

    @Test fun findsTheDraftAgainUnderTheWindow() {
        for (n in names) for (spot in spots) {
            val f = frame(n)
            val a = DraftFrameAnalyzer()
            repeat(4) { assertTrue(n, a.analyze(rgba(f)).isDraftScreen) }
            a.occlusions = listOf(spot)
            a.resetCache()
            repeat(20) { assertFalse(n, a.analyze(other(f)).isDraftScreen) }
            assertTrue("$n is lost under $spot", a.analyze(covered(f, spot)).isDraftScreen)
        }
    }

    /** The last draft was read with our window over a part of red; the next one is free (the window left for the match). */
    @Test fun readsTheNextDraftAfterOneUnderTheWindow() {
        val f = frame("phone-pick-gemgrab-gemfort-hover.jpg")
        for (spot in listOf(NormRect(0.1035, 0.4778, 0.2845, 0.363), NormRect(0.0155, 0.44, 0.2845, 0.363), NormRect(0.11, 0.55, 0.2845, 0.363))) for (between in listOf(0, 5, 14, 25)) {
            val a = DraftFrameAnalyzer().also { it.occlusions = listOf(spot) }
            repeat(30) { a.analyze(covered(f, spot)) }
            a.occlusions = emptyList()
            repeat(between) { a.analyze(other(f)) }
            repeat(6) { assertTrue("picture $it after $between others, window was at $spot", a.analyze(rgba(f)).isDraftScreen) }
        }
    }

    /** The window lies over the red team from the start, so no draft was ever read without it. */
    @Test fun findsThePhoneDraftUnderTheWindowAtFirstSight() {
        for (n in listOf(names[0], names[1], "phone-pick-gemgrab-hover-bea.jpg")) {
            val f = frame(n)
            val free = DraftFrameAnalyzer().analyze(rgba(f)).picks
            for (y in listOf(0.36, 0.458)) for (x in 0..11) {
                val spot = NormRect(x * 0.03, y, 0.4245, 0.542)
                val a = DraftFrameAnalyzer().also { it.occlusions = listOf(spot) }
                val r = a.analyze(covered(f, spot))
                assertTrue("$n is not found under $spot", r.isDraftScreen)
                for (i in 0..5) if (!r.picks[i].isHidden) assertEquals("$n pick $i under $spot", free[i].matchedKey, r.picks[i].matchedKey)
            }
        }
    }

    /** A 16:10 tablet: the draft fills the width, its bottom is cut off. */
    @Test fun findsTheTabletDraftUnderTheWindowAtFirstSight() {
        val f = frame("tablet-pick-gemgrab-undermine.jpg")
        val free = DraftFrameAnalyzer().analyze(rgba(f))
        assertEquals(listOf("JANET", "BO", "THUNDERFROGS", "THUNDERFROGS", "EDGAR", "CARL"), free.bans.map { it.matchedKey })
        for (y in listOf(0.0, 0.2, 0.36, 0.458)) for (x in listOf(0.0, 0.1, 0.2, 0.3, 0.4, 0.57)) {
            val spot = NormRect(x, y, 0.4245, 0.40)
            val r = DraftFrameAnalyzer().also { it.occlusions = listOf(spot) }.analyze(covered(f, spot))
            assertTrue("not found under $spot", r.isDraftScreen)
            for (i in 0..5) r.bans[i].matchedKey?.let { assertEquals("ban $i under $spot", free.bans[i].matchedKey, it) }
        }
    }

    /** "Name\uD83D\uDE0B PICK TURN": a yellow emoji in the name of a player is not the yellow "BAN A BRAWLER". */
    @Test fun yellowEmojiInANameIsNoBanPhase() {
        val f = frame("tablet-pick-gemgrab-undermine.jpg")
        for (y in 0 until f.height) for (x in 0 until f.width) {
            val dx = x - 0.055 * f.width; val dy = y - 0.054 * f.height
            if (dx * dx + dy * dy < 17 * 17) f.pixels[y * f.width + x] = 0xFFFFC83C.toInt()
        }
        val r = DraftFrameAnalyzer().analyze(rgba(f))
        assertTrue(r.diagnosticSummary, r.isDraftScreen && r.isPickPhase && !r.isBanPhase)
    }

    @Test fun seesNoDraftWhereNoneIs() {
        val f = frame(names[1])
        val blue = RgbaFrame().also { it.copyFromArgb(IntArray(f.width * f.height) { 0xFF1450FF.toInt() }, f.width, f.height) }
        // Only the brawler grid: the picture without its left third.
        val grid = RgbaFrame().also { it.copyFromArgb(IntArray(f.width * f.height) { i -> f.pixels[i - i % f.width + minOf(f.width - 1, i % f.width + f.width / 3)] }, f.width, f.height) }
        for (spot in spots + NormRect(0.0, 0.36, 0.4245, 0.542)) for (other in listOf(blue, grid, other(f), tablet(blue = true), tablet(blue = false))) {
            val a = DraftFrameAnalyzer().also { it.occlusions = listOf(spot) }
            repeat(3) { assertFalse("$spot", a.analyze(other).isDraftScreen) }
        }
    }

    @Test fun correctsAPlaceFoundWhileMoving() {
        val f = frame(names[0])
        val target = DraftFrameAnalyzer().analyze(rgba(f)).areas!!.picks[2][0]
        for (shift in listOf(6, 10)) {
            val a = DraftFrameAnalyzer()
            val moved = IntArray(f.width * f.height) { i -> val x = i % f.width; f.pixels[i - x + minOf(f.width - 1, x + shift)] }
            a.analyze(RgbaFrame().also { it.copyFromArgb(moved, f.width, f.height) })
            var p = target
            repeat(30) { p = a.analyze(rgba(f)).areas?.picks?.get(2)?.get(0) ?: p }
            assertEquals("shift $shift", 0.0, abs(p.x - target.x), 0.003)
        }
    }
}
