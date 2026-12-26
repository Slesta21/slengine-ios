package com.slesdrafts.slengine.service

import com.slesdrafts.slengine.model.*
import org.junit.Assert.assertEquals
import org.junit.Test

class TurnHapticsTest {
    private val draft = DraftSnapshot("GEMFORT", "", "", DraftPhase.PICK, TeamColor.RED,
        emptyList(), listOf("BO"), emptyList(), myBlueSlot = 1)
    private val state = OverlayHudState(isLiveActive = true, snapshot = draft, settings = SlengineSettings(turnHaptics = true))
    private fun pick(key: String) = state.copy(evaluation = SlengineEvaluation(draft.mapKey, .5, .9, TeamColor.BLUE,
        listOf(PickRecommendation(key, key, .5)), emptyList()))

    @Test fun oneTurnAcrossBothPicksAndNoPulseOnMissingFrames() {
        val h = TurnHaptics()
        assertEquals(0, h.update(state.copy(snapshot = draft.copy(myBlueSlot = null)), true, 0))
        assertEquals(1, h.update(state, true, 10))
        assertEquals(0, h.update(pick("MAX"), true, 500))
        assertEquals(0, h.update(state.copy(planB = "LOU"), true, 1200))
        assertEquals(0, h.update(pick("MAX"), true, 1300))
        val changed = pick("PIPER").copy(snapshot = draft.copy(bluePicks = listOf("MAX")))
        assertEquals(2, h.update(changed, true, 1600))
        assertEquals(0, h.update(changed, true, 3000))
    }

    @Test fun optInOnlyAndQuietInBackground() {
        assertEquals(0, TurnHaptics().update(state.copy(settings = SlengineSettings()), true, 1))
        assertEquals(0, TurnHaptics().update(state.copy(settings = state.settings.copy(reduceMotion = true)), true, 1))
        val h = TurnHaptics()
        assertEquals(0, h.update(state, false, 1))
        assertEquals(0, h.update(state, true, 1000))
    }
}
