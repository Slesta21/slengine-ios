package com.slesdrafts.slengine.engine

import com.slesdrafts.slengine.model.*
import com.slesdrafts.slengine.service.*
import org.junit.Assert.*
import org.junit.Test

class TeamLookaheadTest {
    private val now = DraftSnapshot("GEMFORT", "Gem Fort", "GEMGRAB", DraftPhase.PICK,
        TeamColor.RED, emptyList(), emptyList(), listOf("RICO"), myBlueSlot = 2)
    private fun after(enemy: String) = now.copy(redPicks = listOf(enemy))
    private val answer = SlengineEvaluation(now.mapKey, .52, .8, TeamColor.BLUE,
        listOf(PickRecommendation("PIPER", "Piper", .56, partnerKey = "MAX")), emptyList())
    private fun key(board: DraftSnapshot) = EvaluationKey.of(board, SlengineSettings(overlayStyle = OverlayStyle.FROST), null, emptySet())
    private fun forecast(enemy: String) = TeamForecast(now.changeSignature, after(enemy), answer)
    private val state = OverlayHudState(isLiveActive = true, snapshot = now, teamForecast = forecast("COLT"),
        settings = SlengineSettings(overlayStyle = OverlayStyle.FROST))

    @Test fun firstHoverHasNoFrameDelayButKeepsTheBudget() {
        val ask = EarlyAsk()
        repeat(EarlyAsk.MAX_TRIED) { assertTrue(ask.worth("turn", "p$it", false, urgent = true)) }
        assertFalse(ask.worth("turn", "extra", false, urgent = true))
        assertTrue(ask.worth("turn", "extra", true, urgent = true))
    }

    @Test fun verifiesTheWholeTransition() {
        val next = after("COLT")
        assertTrue(now.leadsToTeam(next))
        assertTrue(next.leadsToTeam(next.copy(bluePicks = listOf("PIPER"))))
        assertFalse(now.leadsToTeam(after("RICO")))
        assertFalse(now.leadsToTeam(next.copy(myBlueSlot = 1)))
        assertFalse(now.leadsToTeam(next.copy(mapKey = "OTHER")))
        assertFalse(now.leadsToTeam(next.copy(firstPick = TeamColor.BLUE)))
        assertFalse(now.leadsToTeam(next.copy(phase = DraftPhase.FINISHED)))
        assertFalse(now.leadsToTeam(next.copy(bluePicks = listOf("MAX"))))
    }

    @Test fun slowOldAnswerNeverOverwritesTheTarget() {
        val cache = TeamLookahead()
        val a = key(after("COLT"))
        val b = key(after("BROCK"))
        val from = now.changeSignature
        cache.aim(from, a)
        cache.aim(from, b)
        assertFalse(cache.complete(a, forecast("COLT")))
        assertNull(cache.confirmed(from, b))
        assertTrue(cache.complete(b, forecast("BROCK")))
        assertSame(answer, cache.confirmed(from, b))
        assertNull(cache.confirmed(from, b.copy(language = "xx")))
        assertNull(cache.confirmed("other", b))
        assertNotNull(cache.aim(from, a))
        cache.aim(from, null)
        assertFalse(cache.complete(a, forecast("COLT")))
        cache.reset()
        assertNull(cache.confirmed(from, a))
    }

    @Test fun previewIsDistinctAndDoesNotNeedTheEnemyEvaluation() {
        val duo = setOf("PIPER", "MAX")
        assertEquals(duo, gridTips(state).keys)
        assertTrue(gridTips(state).values.all { it.mark == GridMark.NEXT })
        val confirmed = state.copy(snapshot = after("COLT"), teamForecast = null, evaluation = answer)
        assertEquals(duo, gridTips(confirmed).keys)
        assertTrue(gridTips(confirmed).values.all { it.mark == GridMark.TEAM })
        assertNull(teamTip(state.copy(snapshot = now.copy(mapKey = "OTHER"))))
        assertTrue(gridTips(state.copy(teamForecast = null)).isEmpty())
        assertTrue(gridTips(state.copy(readingMap = true)).isEmpty())
        assertNull(teamTip(state.copy(teamForecast = forecast("PIPER"))))
    }

    @Test fun partnerChoiceBecomesOneSuggestion() {
        val duo = after("COLT")
        val solo = duo.copy(bluePicks = listOf("PIPER"))
        val next = answer.copy(picks = listOf(PickRecommendation("MAX", "Max", .57)))
        val preview = state.copy(snapshot = duo, teamForecast = TeamForecast(duo.changeSignature, solo, next))
        assertEquals(listOf("MAX"), teamTip(preview)?.keys)
        val confirmed = state.copy(snapshot = solo, teamForecast = null, evaluation = next)
        assertEquals("SUGGEST", teamTip(confirmed)?.label)
        assertNull(teamTip(confirmed.copy(snapshot = solo.copy(myBlueSlot = 1))))
    }
}
