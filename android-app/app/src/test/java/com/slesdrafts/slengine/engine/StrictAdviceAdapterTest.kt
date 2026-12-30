package com.slesdrafts.slengine.engine

import com.slesdrafts.slengine.model.*
import com.slesdrafts.slengine.service.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test

class StrictAdviceAdapterTest {
    private val settings = SlengineSettings(overlayStyle = OverlayStyle.FROST)
    private val own = DraftSnapshot("BELLESROCK", "", "KNOCKOUT", DraftPhase.PICK, TeamColor.BLUE,
        listOf("MANDY", "MAX"), listOf("NAJIA", "BERRY"), listOf("MORTIS"), myBlueSlot = 2)
    private fun state(d: DraftSnapshot = own) = OverlayHudState(isLiveActive = true, snapshot = d,
        settings = settings, strictLiveAdvice = true)
    private fun pick(k: String, p: String? = null) = PickRecommendation(k, k, .56, partnerKey = p)
    private fun server(s: OverlayHudState, d: DraftSnapshot = s.snapshot!!, vararg choices: PickRecommendation) =
        SlengineEvaluation(d.mapKey, .52, .8, d.currentTurnTeam, choices.toList(), emptyList(),
            requestKey = adviceRequestKey(s, d))

    @Test fun realLiveStateCannotRecoverAnUntaggedOrStalePickViaGridOrPip() {
        val s = state()
        val valid = server(s, choices = arrayOf(pick("CHUCK"), pick("LOU")))
        for (bad in listOf(valid.copy(requestKey = null), valid.copy(requestKey = adviceRequestKey(s,
            own.copy(bluePicks = listOf("MANDY", "RICO")))), valid.copy(activeTeam = TeamColor.RED))) {
            val broken = s.copy(evaluation = bad)
            assertNull(teamTip(broken))
            assertTrue(gridTips(broken).isEmpty())
        }
        val unverifiedLocal = s.copy(quickTeam = QuickTeam(own.changeSignature, own, listOf("CHUCK")))
        assertNull(teamTip(unverifiedLocal))
        assertTrue(gridTips(unverifiedLocal).isEmpty())
    }

    @Test fun normalOwnPickStillMarksAllRankedAlternativesAndPipUsesCurrentFirst() {
        val s = state()
        val ready = s.copy(evaluation = server(s, choices = arrayOf(pick("CHUCK"), pick("RICO"), pick("LOU"))))
        assertNull(teamTip(ready)) // existing personal ranking and build
        assertEquals(listOf("CHUCK", "RICO", "LOU"), gridTips(ready).keys.toList())
        assertEquals(GridMark.BEST, gridTips(ready).getValue("CHUCK").mark)
        assertEquals(GridMark.OTHER, gridTips(ready).getValue("RICO").mark)
    }

    @Test fun unknownOwnerIsNotTurnedIntoAnImperativePersonalPipSuggestion() {
        val s = state(own.copy(myBlueSlot = null))
        val ready = s.copy(evaluation = server(s, choices = arrayOf(pick("CHUCK"))))
        assertEquals("UNKNOWN", teamTip(ready)?.label)
        assertEquals(GridMark.TEAM, gridTips(ready).getValue("CHUCK").mark)
    }

    @Test fun currentActionTakesPrecedenceOverNextPreviewAndRetainedSourceIsDistinct() {
        val duo = own.copy(bluePicks = listOf("MANDY"), myBlueSlot = 1, hoveringBlue = "CHUCK")
        val s = state(duo)
        val next = duo.copy(bluePicks = listOf("MANDY", "CHUCK"), hoveringBlue = null)
        val ready = s.copy(evaluation = server(s, choices = arrayOf(pick("CHUCK", "LOU"))),
            teamForecast = TeamForecast(duo.changeSignature, next, server(s, next, pick("RICO"))))
        assertEquals("YOU + MATE", teamTip(ready)?.label)
        assertEquals(setOf("CHUCK", "LOU"), gridTips(ready).keys)

        val confirmed = state(next)
        val retained = confirmed.copy(quickTeam = QuickTeam(next.changeSignature, next, listOf("LOU"),
            AdviceSource.RETAINED_SERVER_PAIR, adviceRequestKey(confirmed, next)))
        assertEquals("SUGGEST · RETAINED", teamTip(retained)?.label)
        assertEquals("RETAINED", gridTips(retained).getValue("LOU").score)
        assertEquals(GridMark.NEXT, gridTips(retained).getValue("LOU").mark)
    }

    @Test fun observedLocalNextNeverMarksOpponentRankingAsOwnPick() {
        val before = own.copy(bluePicks = listOf("MANDY"), redPicks = listOf("NAJIA"), myBlueSlot = 0,
            hoveringRed = "BERRY")
        val s = state(before)
        val after = before.copy(redPicks = listOf("NAJIA", "BERRY"), hoveringRed = null)
        val ready = s.copy(evaluation = server(s, choices = arrayOf(pick("BERRY"), pick("RICO"))),
            quickTeam = QuickTeam(before.changeSignature, after, listOf("CHUCK", "LOU"),
                AdviceSource.LOCAL, adviceRequestKey(s, after)))
        assertEquals("NEXT · TEAM · LOCAL", teamTip(ready)?.label)
        assertEquals(setOf("CHUCK", "LOU"), gridTips(ready).keys)
        assertEquals("LOCAL", gridTips(ready).getValue("CHUCK").score)
        assertEquals(GridMark.NEXT, gridTips(ready).getValue("CHUCK").mark)
    }

    @Test fun verifiedBanStillWorksButWrongRequestNeverMarksIt() {
        val board = own.copy(phase = DraftPhase.BAN, bluePicks = emptyList(), redPicks = emptyList())
        val s = state(board)
        val e = SlengineEvaluation(board.mapKey, .5, .8, board.currentTurnTeam, emptyList(),
            listOf(BanRecommendation("CHUCK", "Chuck", "Source reason", .4)), requestKey = adviceRequestKey(s, board))
        val good = s.copy(evaluation = e)
        assertEquals(GridMark.BAN, gridTips(good).getValue("CHUCK").mark)
        val stale = good.copy(evaluation = e.copy(requestKey = adviceRequestKey(s, own)))
        assertTrue(gridTips(stale).isEmpty())
    }

    @Test fun explicitlyLegacySyntheticFixtureStillUsesOriginalAdapter() {
        val d = own.copy(myBlueSlot = 0)
        val fixture = state(d).copy(strictLiveAdvice = false, evaluation = SlengineEvaluation(
            d.mapKey, .52, .8, TeamColor.BLUE, listOf(pick("CHUCK")), emptyList()))
        assertEquals("SUGGEST", teamTip(fixture)?.label)
        assertEquals(setOf("CHUCK"), gridTips(fixture).keys)
    }
    @Test fun staleServerResultDoesNotSuppressVerifiedLocalFallbackInRealLiveFlow() = runBlocking {
        val duo = own.copy(bluePicks = listOf("MANDY"), myBlueSlot = 0)
        val before = duo.copy(redPicks = listOf("NAJIA"), hoveringRed = "BERRY")
        val s = state(before)
        val current = MutableStateFlow(s)
        val untagged = server(s, duo, pick("RICO", "COLT")).copy(requestKey = null)
        val flow = LiveTeamFlow(current, this, { false }, { _, _ -> listOf("CHUCK", "LOU") },
            { _, _, _, _ -> untagged })
        flow.prepare(duo, true)
        yield()
        assertNull(current.value.teamForecast)
        assertEquals(setOf("CHUCK", "LOU"), gridTips(current.value).keys)
        val promotion = flow.confirm(duo)
        assertNull(promotion.ready)
        current.value = current.value.copy(snapshot = duo, evaluation = untagged, quickTeam = promotion.quick, teamForecast = null)
        flow.prepare(null, false)
        assertEquals(setOf("CHUCK", "LOU"), gridTips(current.value).keys)
    }

}
