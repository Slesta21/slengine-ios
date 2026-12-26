package com.slesdrafts.slengine.vision

import com.slesdrafts.slengine.vision.core.NormRect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Real grids, scrolled by hand: only the grid moves, the rest of the screen and our window stand still. */
class GridScrollTest {
    private val area = NormRect(0.44, 0.13, 0.56, 0.87)

    /** The mark of an old place and our window lie over the grid like on the phone. */
    private fun luma(f: ArgbFrameBuffer, by: Int, mark: Int) = GridScroll.Luma { x, y ->
        val top = (area.y * f.height).toInt()
        val n = f.height - top
        val p = if (y - top in mark..mark + 60 && x in 600..700 && (x < 604 || x > 696 || y - top < mark + 4 || y - top > mark + 56)) -1
            else if (y > f.height * .7 && x > f.width * .7) 0x202020
            else f.pixels[(top + Math.floorMod(y - top - by, n)) * f.width + x]
        ((p shr 16 and 255) * 2 + (p shr 8 and 255) * 5 + (p and 255)) shr 3
    }

    @Test fun measuresEveryStep() {
        for (name in listOf("tablet-ban-class-brawlball-pinballdreams", "phone-wide-pick-brawlball-centerstage", "phone-portrait-ban-bounty-hideout")) for (known in listOf(true, false)) {
            val f = TestAssets.liveFrame("$name.jpg")
            val s = GridScroll()
            val window = if (known) listOf(NormRect(.7, .7, .3, .3)) else emptyList()
            var at = 0
            s.next(f.width, f.height, area, window, luma(f, 0, 100))
            for (step in listOf(0, 3, 12, 40, 90, 150, -7, -60, -140, 1, 0)) {
                // The mark lags one step behind.
                val old = at
                at += step
                assertEquals("$name $step", step, s.next(f.width, f.height, area, window, luma(f, at, 100 + old % 90)))
            }
            assertEquals(at, s.total)
            assertEquals(0, s.epoch)
        }
    }

    /** Darkened to a third and brightened again as the service does it, the marks left out. */
    @Test fun measuresInTheDark() {
        for (name in listOf("tablet-ban-class-brawlball-pinballdreams", "phone-wide-pick-brawlball-centerstage")) {
            val f = TestAssets.liveFrame("$name.jpg")
            val s = GridScroll()
            var at = 0
            fun dark(by: Int) = luma(f, by, 100).let { l -> GridScroll.Luma { x, y -> minOf(255, Math.round(l.at(x, y) * .32f + 5.4f) * 800 shr 8) } }
            val mark = listOf(NormRect(.6, .3, .12, .16), NormRect(.8, .6, .12, .16))
            s.next(f.width, f.height, area, mark, dark(0))
            for (step in listOf(0, 3, 12, 40, 90, 150, -7, -60, -140, 1, 0)) {
                at += step
                assertEquals("$name $step", step, s.next(f.width, f.height, area, mark, dark(at)))
            }
            // The light goes on: nothing is measured, nothing is lost.
            s.pause()
            assertEquals(0, s.next(f.width, f.height, area, emptyList(), luma(f, at, 100)))
            assertTrue(s.settled)
            assertEquals(12, s.next(f.width, f.height, area, emptyList(), luma(f, at + 12, 100)))
            assertEquals(0, s.epoch)
        }
    }

    /** A slow device shows the new light late. Taken for certain after a fixed time, light and dark took turns for ever. */
    @Test fun waitsForTheLight() {
        for (name in listOf("tablet-ban-class-brawlball-pinballdreams", "phone-wide-pick-brawlball-centerstage", "phone-portrait-ban-bounty-hideout")) {
            val f = TestAssets.liveFrame("$name.jpg")
            val s = GridScroll()
            fun shown(l: GridScroll.Luma, dark: Boolean, gain: Boolean) = GridScroll.Luma { x, y ->
                val v = l.at(x, y).let { if (dark) Math.round(it * .32f + 5.4f) else it }
                if (gain) minOf(255, v * 800 shr 8) else v
            }
            s.next(f.width, f.height, area, emptyList(), luma(f, 0, 100))
            // Dark asked for, the pictures are still bright, then it comes while the grid moved on.
            s.pause()
            repeat(3) { assertEquals(name, 0, s.next(f.width, f.height, area, emptyList(), shown(luma(f, 0, 100), false, true))); assertTrue(name, !s.settled) }
            assertEquals(name, 12, s.next(f.width, f.height, area, emptyList(), shown(luma(f, 12, 100), true, true)))
            assertTrue(name, s.settled)
            // And back.
            s.pause()
            repeat(3) { assertEquals(name, 0, s.next(f.width, f.height, area, emptyList(), shown(luma(f, 12, 100), true, false))); assertTrue(name, !s.settled) }
            assertEquals(name, 0, s.next(f.width, f.height, area, emptyList(), luma(f, 12, 100)))
            assertTrue(name, s.settled)
            assertEquals(name, 0, s.epoch)
        }
    }

    @Test fun noticesAnotherScreen() {
        val a = TestAssets.liveFrame("tablet-ban-class-brawlball-pinballdreams.jpg")
        val b = TestAssets.liveFrame("tablet-map-open-brawlball-pinballdreams.jpg")
        val s = GridScroll()
        s.next(a.width, a.height, area, emptyList(), luma(a, 0, 100))
        s.next(b.width, b.height, area, emptyList(), luma(b, 0, 100))
        assertNotEquals(0, s.epoch)
        assertTrue(s.total == 0)
    }
}
