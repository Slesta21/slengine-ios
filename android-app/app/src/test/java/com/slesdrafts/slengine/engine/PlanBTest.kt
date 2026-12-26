package com.slesdrafts.slengine.engine

import com.slesdrafts.slengine.model.*
import com.slesdrafts.slengine.service.gridTips
import com.slesdrafts.slengine.service.pipChoice
import org.junit.Assert.*
import org.junit.Test

class PlanBTest {
    private val draft = DraftSnapshot("GEMFORT", "", "", DraftPhase.PICK, TeamColor.RED,
        emptyList(), emptyList(), emptyList(), myBlueSlot = 1)
    private val pick = PickRecommendation("PIPER", "Piper", .58, nextPicks = listOf("MAX" to false))
    private val state = OverlayHudState(isLiveActive = true, snapshot = draft,
        settings = SlengineSettings(protectedBrawler = "PIPER", overlayStyle = OverlayStyle.PIP),
        evaluation = SlengineEvaluation(draft.mapKey, .45, .9, TeamColor.RED, listOf(pick), emptyList()))

    @Test fun onlyAConfirmedStealUsesTheForecastReply() {
        val after = draft.copy(redPicks = listOf("PIPER"))
        assertNull(state.backupFor(draft.copy(hoveringRed = "PIPER")))
        assertNull(state.backupFor(after.copy(mapKey = "OTHER")))
        assertNull(state.backupFor(after.copy(bans = listOf("MAX"))))
        assertNull(state.backupFor(after.copy(myBlueSlot = 2)))
        assertNull(state.copy(settings = state.settings.copy(onlyFavorites = true, favoriteBrawlerKeys = listOf("BO"))).backupFor(after))
        val pending = state.copy(snapshot = after, evaluation = null, planB = state.backupFor(after))
        assertEquals("MAX", pending.backupFor(after))
        assertEquals("MAX", gridTips(pending).keys.single())
        assertTrue(pipChoice(pending)!!.backup)
        assertTrue(gridTips(pending.copy(evaluation = state.evaluation)).isEmpty())
    }

    @Test fun partnerTakenDuringDoublePick() {
        val before = draft.copy(redPicks = listOf("BO"))
        val blue = state.copy(snapshot = before, evaluation = state.evaluation!!.copy(activeTeam = TeamColor.BLUE,
            picks = listOf(pick.copy(partnerKey = "MAX"), PickRecommendation("COLT", "Colt", .52))))
        val after = before.copy(bluePicks = listOf("PIPER"))
        assertEquals("MAX", blue.backupFor(after))
        assertEquals("COLT", blue.backupFor(after.copy(bans = listOf("MAX"))))
    }
}
