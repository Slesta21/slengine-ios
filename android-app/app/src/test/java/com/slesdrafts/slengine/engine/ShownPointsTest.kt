package com.slesdrafts.slengine.engine

import com.slesdrafts.slengine.model.PickGrade
import com.slesdrafts.slengine.model.PickHistoryEntry
import com.slesdrafts.slengine.model.PickRecommendation
import com.slesdrafts.slengine.model.TeamColor
import com.slesdrafts.slengine.model.pointsOf
import org.junit.Assert.assertEquals
import org.junit.Test

/** One meaning for every number at a pick, like the website: how much it changes the chance. */
class ShownPointsTest {
    @Test fun everySuggestionShowsItsOwnChange() {
        val picks = listOf("vince" to .622, "brock" to .576, "frogs" to .650).map { (k, after) -> PickRecommendation(k, k, .59, chanceAfter = after) }
        assertEquals(listOf(61, 15, 89), picks.map { Math.round(pointsOf(it, .561) * 1000).toInt() })
    }

    /** The better pick stands next to it by name, the number itself stays the change. */
    @Test fun aWeakPickKeepsItsOwnNumber() {
        val h = PickHistoryEntry("NAJIA", TeamColor.BLUE, 1, PickGrade.classify(.068, 0.0, 30, false), 30, .4, "VINCE", loss = .068)
        assertEquals(.4, h.shownPoints, 1e-9)
    }
}
