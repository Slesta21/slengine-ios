package com.slesdrafts.slengine.engine

import com.slesdrafts.slengine.model.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test

class DraftAdviceTest {
    private val settings = SlengineSettings(overlayStyle = OverlayStyle.FROST)
    private val single = DraftSnapshot("BELLESROCK", "Belle's Rock", "KNOCKOUT", DraftPhase.PICK,
        TeamColor.BLUE, listOf("MANDY", "MAX"), listOf("NAJIA", "BERRY"), listOf("MORTIS"), myBlueSlot = 2)
    private val duo = single.copy(bluePicks = listOf("MANDY"), myBlueSlot = 1)
    private fun key(d: DraftSnapshot, s: SlengineSettings = settings) =
        EvaluationKey.of(d, s, null, s.favoriteBrawlerKeys.map(BrawlerCatalog::canonicalKey).toSet())
    private fun rec(key: String, partner: String? = null, value: Double = .56) =
        PickRecommendation(key, BrawlerCatalog.displayName(key), value, rawScore = value + .01,
            partnerKey = partner, reasons = listOf("Source reason"), chanceAfter = value + .005,
            nextPicks = listOf("SANDY" to true))
    private fun answer(d: DraftSnapshot, vararg picks: PickRecommendation, s: SlengineSettings = settings) =
        SlengineEvaluation(d.mapKey, .52, .8, d.currentTurnTeam, picks.toList(), emptyList(), requestKey = key(d, s))
    private fun state(d: DraftSnapshot, e: SlengineEvaluation? = null, s: SlengineSettings = settings) =
        OverlayHudState(isLiveActive = true, snapshot = d, evaluation = e, settings = s)
    private fun quick(now: DraftSnapshot, board: DraftSnapshot, vararg keys: String,
                      source: AdviceSource = AdviceSource.LOCAL) =
        QuickTeam(now.changeSignature, board, keys.toList(), source, key(board))

    @Test fun ownSingleKeepsEveryExactServerRankAndNoImaginaryNextMate() {
        val e = answer(single, rec("CHUCK"), rec("LOU", value = .54), rec("COLT", value = .51))
        val a = classifyDraftAdvice(state(single, e))
        assertEquals(AdviceTurn.OWN, a.turn)
        assertEquals(AdviceSlot("CHUCK", AdviceRole.OWN, 2), a.current?.own)
        assertEquals(AdviceSource.SERVER, a.current?.source)
        assertEquals(AdviceTiming.CURRENT, a.current?.timing)
        assertFalse(a.current!!.provisional)
        assertTrue(a.current.teammates.isEmpty())
        assertNull(a.next) // even the response's imagined nextPicks may not create advice
        assertSame(e, a.currentRanked)
        assertEquals(listOf(1, 2, 3), a.rankedEntries.map { it.rank })
        e.picks.zip(a.rankedEntries).forEach { (expected, entry) -> assertSame(expected, entry.recommendation) }
    }

    @Test fun ownPairNeverAssumesLeftPlayerIsOwnerAndSingleChuckDoesNotInventPartner() {
        for (owner in listOf(1, 2)) {
            val d = duo.copy(myBlueSlot = owner)
            val first = rec("CHUCK", "LOU")
            val e = answer(d, first, rec("RICO", "COLT"))
            val a = classifyDraftAdvice(state(d, e))
            assertEquals(AdviceTurn.BOTH, a.turn)
            assertEquals(AdviceSlot("CHUCK", AdviceRole.OWN, owner), a.current?.own)
            assertEquals(listOf(AdviceSlot("LOU", AdviceRole.TEAMMATE, if (owner == 1) 2 else 1)), a.current?.teammates)
            assertSame(first, a.current!!.rankedChoice)
            val partial = classifyDraftAdvice(state(d, answer(d, rec("CHUCK"))).copy(
                quickTeam = quick(d, d, "RICO", "LOU")))
            assertEquals(AdviceSlot("CHUCK", AdviceRole.OWN, owner), partial.current?.own)
            assertTrue(partial.current!!.teammates.isEmpty())
            assertEquals(1, partial.rankedEntries.size)
            assertNull(partial.next)
        }
    }

    @Test fun bothTeammatesAndUnknownSlotAreNotLabelledAsPersonalPicks() {
        val mates = duo.copy(myBlueSlot = 0)
        val a = classifyDraftAdvice(state(mates, answer(mates, rec("CHUCK", "LOU"))))
        assertEquals(AdviceTurn.TEAMMATE, a.turn)
        assertNull(a.current?.own)
        assertEquals(listOf(AdviceSlot("CHUCK", AdviceRole.TEAMMATE), AdviceSlot("LOU", AdviceRole.TEAMMATE)), a.current?.teammates)
        for (owner in listOf(null, -1, 3)) {
            val d = duo.copy(myBlueSlot = owner)
            val b = classifyDraftAdvice(state(d, answer(d, rec("CHUCK", "LOU"))))
            assertEquals(AdviceTurn.UNKNOWN, b.turn)
            assertNull(b.current?.own)
            assertTrue(b.current!!.teammates.isEmpty())
            assertEquals(listOf("CHUCK", "LOU"), b.current.unknown.map { it.key })
        }
    }

    @Test fun reversedDoubleLockUsesOpenPhysicalSlotForBothFirstPickOrders() {
        for (d in listOf(single.copy(remainingBlueSlot = 1, myBlueSlot = 1),
            single.copy(firstPick = TeamColor.RED, bluePicks = listOf("MAX"), redPicks = listOf("BERRY"),
                remainingBlueSlot = 0, myBlueSlot = 0))) {
            val open = d.remainingBlueSlot!!
            val owner = classifyDraftAdvice(state(d, answer(d, rec("CHUCK"))))
            assertEquals(AdviceSlot("CHUCK", AdviceRole.OWN, open), owner.current?.own)
            val lockedPlayer = d.copy(myBlueSlot = open + 1)
            val teammate = classifyDraftAdvice(state(lockedPlayer, answer(lockedPlayer, rec("CHUCK"))))
            assertEquals(AdviceTurn.TEAMMATE, teammate.turn)
            assertEquals(listOf(AdviceSlot("CHUCK", AdviceRole.TEAMMATE, open)), teammate.current?.teammates)
            val impossible = d.copy(remainingBlueSlot = 2)
            assertEquals(AdviceTurn.UNKNOWN, classifyDraftAdvice(state(impossible, answer(impossible, rec("CHUCK")))).turn)
        }
    }

    @Test fun nextForecastDoesNotOverwriteCurrentRankingOrAdvice() {
        val now = duo.copy(hoveringBlue = "CHUCK")
        val after = now.copy(hoveringBlue = null, bluePicks = listOf("MANDY", "CHUCK"))
        val current = answer(now, rec("CHUCK", "LOU"), rec("RICO", "COLT"))
        val next = answer(after, rec("LOU"), rec("COLT"))
        val a = classifyDraftAdvice(state(now, current).copy(teamForecast = TeamForecast(now.changeSignature, after, next)))
        assertSame(current, a.currentRanked)
        assertEquals("CHUCK", a.current?.own?.key)
        assertEquals(AdviceTiming.NEXT, a.next?.timing)
        assertTrue(a.next!!.provisional)
        assertEquals(listOf(AdviceSlot("LOU", AdviceRole.TEAMMATE, 2)), a.next.teammates)
        assertSame(next.picks.first(), a.next.rankedChoice)
        // A different currently observed hover invalidates a forecast even if the confirmed board matches.
        val changed = now.copy(hoveringBlue = "COLT")
        assertNull(classifyDraftAdvice(state(changed, current).copy(teamForecast = TeamForecast(now.changeSignature, after, next))).next)
        val wrongRequest = next.copy(requestKey = key(after, settings.copy(rankBlue = 3)))
        assertNull(classifyDraftAdvice(state(now, current).copy(teamForecast = TeamForecast(now.changeSignature, after, wrongRequest))).next)
    }

    @Test fun opponentRankingsRemainOpponentOnlyWhileObservedLocalNextIsSeparate() {
        val now = duo.copy(redPicks = listOf("NAJIA"), myBlueSlot = 0, hoveringRed = "BERRY")
        val after = now.copy(redPicks = listOf("NAJIA", "BERRY"), hoveringRed = null)
        val rank = answer(now, rec("BERRY"), rec("CHUCK"))
        val a = classifyDraftAdvice(state(now, rank).copy(quickTeam = quick(now, after, "CHUCK", "LOU")))
        assertEquals(AdviceTurn.OPPONENT, a.turn)
        assertNull(a.current)
        assertSame(rank, a.currentRanked)
        assertEquals(AdviceSource.LOCAL, a.next?.source)
        assertEquals(AdviceTiming.NEXT, a.next?.timing)
        assertNull(a.next?.rankedChoice)
        assertEquals(listOf("CHUCK", "LOU"), a.next?.teammates?.map { it.key })
    }

    @Test fun localWhileServerDelayedAndTaggedServerSupersedesIt() {
        val d = duo.copy(myBlueSlot = 0)
        val s = state(d).copy(isEvaluating = true, quickTeam = quick(d, d, "CHUCK", "LOU"))
        val pending = classifyDraftAdvice(s)
        assertNull(pending.currentRanked)
        assertEquals(AdviceSource.LOCAL, pending.current?.source)
        assertTrue(pending.current!!.provisional)
        assertNull(pending.current.rankedChoice)
        assertEquals(listOf("CHUCK", "LOU"), pending.current.teammates.map { it.key })
        val e = answer(d, rec("RICO", "COLT"), rec("CHUCK", "LOU"))
        val resolved = classifyDraftAdvice(s.copy(evaluation = e))
        assertSame(e, resolved.currentRanked)
        assertEquals(AdviceSource.SERVER, resolved.current?.source)
        assertEquals(listOf("RICO", "COLT"), resolved.current?.teammates?.map { it.key })
    }

    @Test fun currentAlternativesRejectTakenBannedDuplicateAndMalformedButKeepOriginalRankNumbers() {
        val chosen = rec("MANDY", "LOU")
        val banned = rec("RICO", "MORTIS")
        val duplicate = rec("LOU", "LOU")
        val invalid = rec("CHUCK", "COLT", value = Double.NaN)
        val valid = rec("CHUCK", "RICO", .59)
        val alternative = rec("COLT", "LOU", .55)
        val e = answer(duo, chosen, banned, duplicate, invalid, valid, alternative)
        val a = classifyDraftAdvice(state(duo, e))
        assertEquals(listOf(5, 6), a.rankedEntries.map { it.rank })
        assertSame(valid, a.rankedEntries[0].recommendation)
        assertSame(alternative, a.rankedEntries[1].recommendation)
        assertEquals(listOf(valid, alternative), a.currentRanked?.picks)
        assertSame(valid, a.current?.rankedChoice)
    }

    @Test fun staleOrUnverifiedBoardPoolAndLocalCandidatesAreNeverShown() {
        val old = answer(duo, rec("CHUCK", "LOU"))
        for (bad in listOf(old.copy(requestKey = null), old.copy(mapKey = "OTHER"),
            old.copy(activeTeam = TeamColor.RED), old.copy(requestKey = key(duo.copy(bluePicks = listOf("RICO")))))) {
            val a = classifyDraftAdvice(state(duo, bad))
            assertNull(a.current)
            assertNull(a.currentRanked)
        }
        val mismatch = state(duo, old, settings.copy(rankBlue = 3))
        assertNull(classifyDraftAdvice(mismatch).current)
        assertNull(classifyDraftAdvice(mismatch).currentRanked)
        val invalidLocal = listOf(quick(duo, duo, "CHUCK", "CHUCK"), quick(duo, duo, "RICO", "MORTIS"),
            quick(duo, duo, "MANDY", "COLT"), quick(duo, duo, "CHUCK", "LOU").copy(requestKey = null),
            quick(duo, duo, "CHUCK", "LOU").copy(before = "stale"))
        for (q in invalidLocal) assertNull(classifyDraftAdvice(state(duo).copy(quickTeam = q)).current)
        assertEquals(AdviceTurn.UNKNOWN, classifyDraftAdvice(state(duo, old).copy(readingMap = true)).turn)
    }

    @Test fun retainedServerPartnerIsProvisionalAndOnlyCurrentTeammate() {
        val mate = single.copy(myBlueSlot = 0)
        val q = quick(mate, mate, "CHUCK", source = AdviceSource.RETAINED_SERVER_PAIR)
        val a = classifyDraftAdvice(state(mate).copy(quickTeam = q))
        assertEquals(AdviceSource.RETAINED_SERVER_PAIR, a.current?.source)
        assertEquals(AdviceTiming.CURRENT, a.current?.timing)
        assertTrue(a.current!!.provisional)
        assertNull(a.current.rankedChoice)
        assertEquals(listOf(AdviceSlot("CHUCK", AdviceRole.TEAMMATE, 2)), a.current.teammates)
        val own = single
        assertNull(classifyDraftAdvice(state(own).copy(quickTeam = quick(own, own, "CHUCK", source = AdviceSource.RETAINED_SERVER_PAIR))).current)
    }

    @Test fun singleLocalCandidateInMixedDuoDoesNotPretendOwnership() {
        val a = classifyDraftAdvice(state(duo).copy(quickTeam = quick(duo, duo, "CHUCK")))
        assertEquals(AdviceTurn.BOTH, a.turn)
        assertEquals(listOf(AdviceSlot("CHUCK", AdviceRole.UNKNOWN)), a.current?.unknown)
        assertNull(a.current?.own)
        assertTrue(a.current!!.teammates.isEmpty())
    }
    @Test fun actualLiveFlowPublishesTaggedLocalNextThenCurrentAndAdoptsServerRequest() = runBlocking {
        val before = duo.copy(redPicks = listOf("NAJIA"), myBlueSlot = 0, hoveringRed = "BERRY")
        val after = before.copy(redPicks = listOf("NAJIA", "BERRY"), hoveringRed = null)
        val current = MutableStateFlow(state(before))
        val gate = CompletableDeferred<SlengineEvaluation>()
        var calls = 0
        val flow = LiveTeamFlow(current, this, { false }, { _, _ -> listOf("CHUCK", "LOU") },
            { _, _, _, _ -> calls++; gate.await() })
        flow.prepare(after, true)
        yield()
        val forecast = classifyDraftAdvice(current.value)
        assertEquals(AdviceSource.LOCAL, forecast.next?.source)
        assertNull(forecast.current)
        val locked = flow.confirm(after)
        current.value = current.value.copy(snapshot = after, evaluation = locked.ready, quickTeam = locked.quick, teamForecast = null)
        val local = classifyDraftAdvice(current.value)
        assertEquals(AdviceSource.LOCAL, local.current?.source)
        assertNull(local.next)
        gate.complete(answer(after, rec("RICO", "COLT"), rec("CHUCK", "LOU")))
        val evaluation = locked.resolve { error("Confirmed pick must adopt the same running request") }
        current.value = current.value.copy(evaluation = evaluation, quickTeam = null)
        val received = classifyDraftAdvice(current.value)
        assertEquals(AdviceSource.SERVER, received.current?.source)
        assertSame(evaluation, received.currentRanked)
        assertEquals(1, calls)
    }

    @Test fun actualLiveFlowLabelsCarriedExactPartnerInsteadOfLocalStats() = runBlocking {
        val previous = duo
        val after = previous.copy(bluePicks = listOf("MANDY", "CHUCK"))
        val current = MutableStateFlow(state(previous, answer(previous, rec("CHUCK", "LOU"))))
        val flow = LiveTeamFlow(current, this, { false }, { _, _ -> emptyList() },
            { _, _, _, _ -> error("No server call needed") })
        val promotion = flow.confirm(after)
        assertEquals(AdviceSource.RETAINED_SERVER_PAIR, promotion.quick?.source)
        val advice = classifyDraftAdvice(current.value.copy(snapshot = after, evaluation = null, quickTeam = promotion.quick))
        assertEquals(listOf(AdviceSlot("LOU", AdviceRole.TEAMMATE, 2)), advice.current?.teammates)
        assertEquals(AdviceSource.RETAINED_SERVER_PAIR, advice.current?.source)
        assertTrue(advice.current!!.provisional)
        assertNull(advice.current.rankedChoice)
    }

}
