package com.slesdrafts.slengine.ui

import android.graphics.RectF
import com.slesdrafts.slengine.model.MarkStyle
import com.slesdrafts.slengine.service.GridMark
import com.slesdrafts.slengine.service.GridTip
import com.slesdrafts.slengine.service.MarkAt
import com.slesdrafts.slengine.service.MarkMotion
import com.slesdrafts.slengine.service.MarkScene
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What is drawn between two pictures of the recording. */
@RunWith(RobolectricTestRunner::class)
class MarkMotionTest {
    private fun scene(y: Float, speed: Float = 0f, dark: Boolean = true, vararg keys: String = arrayOf("GALE")) = MarkScene(
        keys.mapIndexed { i, k -> MarkAt(k, GridTip(GridMark.BEST), RectF(100f + 200 * i, y, 250f + 200 * i, y + 100)) }, MarkStyle.RANK, if (dark) RectF(0f, 0f, 900f, 900f) else null, speed)
    private fun MarkMotion.y(now: Long) = marks(now).first().at.cell.top

    @Test fun fadesInAndOut() {
        val m = MarkMotion()
        m.set(scene(300f), 1_000)
        assertEquals(0f, m.darkness(1_000), .01f)
        assertTrue(m.moves(1_000))
        assertEquals(.5f, m.marks(1_065).first().alpha, .02f)
        assertEquals(1f, m.darkness(1_130), 0f)
        assertTrue("nothing to do on a still screen", !m.moves(1_200))
        m.set(MarkScene(emptyList(), MarkStyle.RANK, null), 1_200)
        assertEquals(.5f, m.marks(1_265).first().alpha, .02f)
        assertTrue(m.marks(1_340).isEmpty())
        assertEquals(null, m.darkArea(1_340))
        assertTrue(!m.moves(1_340))
    }

    /** Uneven pictures of an even movement: never a step back, never a jump. */
    @Test fun glidesWithTheGrid() {
        val m = MarkMotion()
        val pace = -1.2f
        m.set(scene(5_000f), 0)
        var last = m.y(200)
        val pictures = generateSequence(200L) { it + if (it % 3 == 0L) 9 else 22 }.takeWhile { it < 900 }.toList()
        for (t in 200L..900L step 8) {
            pictures.filter { it > t - 8 && it <= t }.forEach { p -> m.set(scene(5_000f + pace * (p - 200) + if (p % 2 == 0L) 3f else -3f, pace), p) }
            val y = m.y(t)
            assertTrue("step ${y - last} at $t", y - last in -8 * 1.2f - 4f..0.5f)
            assertEquals("at $t", 5_000f + pace * (t - 200), y, 12f)
            last = y
        }
    }

    @Test fun staysWhereItWasFoundWhenTheGridStops() {
        val m = MarkMotion()
        m.set(scene(500f, -1f), 0)
        m.set(scene(470f, 0f), 30)
        assertEquals(470f, m.y(400), .1f)
        // Another place far away: no flight across the grid.
        m.set(scene(100f), 500)
        assertEquals(100f, m.y(500), .1f)
    }

    @Test fun reducedAnimations() {
        val m = MarkMotion(still = true)
        m.set(scene(300f, -1f), 0)
        assertEquals(300f, m.y(10), 0f)
        assertEquals(1f, m.marks(0).first().alpha, 0f)
        assertTrue(!m.moves(0))
    }
}
