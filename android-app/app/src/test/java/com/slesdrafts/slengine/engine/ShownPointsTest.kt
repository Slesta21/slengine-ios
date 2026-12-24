package com.slesdrafts.slengine.engine

import com.slesdrafts.slengine.model.PickRecommendation
import com.slesdrafts.slengine.model.pointsOf
import com.slesdrafts.slengine.model.shownPoints
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShownPointsTest {
    private fun pick(k: String, win: Double, after: Double) = PickRecommendation(k, k, win, chanceAfter = after)

    /** Real case: the third suggestion jumps furthest right now, but is weaker once the other team answers. */
    @Test fun numbersFollowTheOrder() {
        val picks = listOf(pick("vince", .590, .622), pick("brock", .588, .576), pick("frogs", .587, .650))
        val shown = picks.map { pointsOf(picks, it, .561) }
        assertEquals(.061, shown[0], 1e-9)
        assertEquals(-.002, shown[1], 1e-9)
        assertTrue(shown[1] >= shown[2] && shown[2] < 0)
    }

    @Test fun aWeakPickNeverShowsAPlus() {
        assertEquals(-9.0, shownPoints(6.1, .09), 1e-9)
        assertEquals(6.1, shownPoints(6.1, .01), 1e-9)
    }
}
