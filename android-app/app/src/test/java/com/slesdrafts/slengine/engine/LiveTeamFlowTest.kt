package com.slesdrafts.slengine.engine

import com.slesdrafts.slengine.model.*
import com.slesdrafts.slengine.service.*
import com.slesdrafts.slengine.vision.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test

class LiveTeamFlowTest {
    private val now = DraftSnapshot("GEMFORT", "Gem Fort", "GEMGRAB", DraftPhase.PICK,
        TeamColor.RED, emptyList(), emptyList(), listOf("RICO"), myBlueSlot = 2)
    private val after = now.copy(redPicks = listOf("COLT"))
    private val local = listOf("MAX", "PIPER")
    private val ok = SlengineEvaluation(now.mapKey, .52, .8, TeamColor.BLUE,
        listOf(PickRecommendation("BROCK", "Brock", .56, partnerKey = "PIPER")), emptyList())
    private val state = MutableStateFlow(OverlayHudState(settings = SlengineSettings(overlayStyle = OverlayStyle.FROST), isLiveActive = true, snapshot = now))
    private fun flow(scope: CoroutineScope, answer: suspend (DraftSnapshot) -> SlengineEvaluation) =
        LiveTeamFlow(state, scope, { false }, { _, _ -> local }, { d, _, _, _ -> answer(d) })

    @Test fun lockAdoptsRunningRequestAndPublishesLocalWithoutAnotherFrame() = runBlocking {
        val gate = CompletableDeferred<SlengineEvaluation>()
        var calls = 0
        val engine = flow(this) { calls++; gate.await() }
        engine.prepare(after, false)
        yield()
        assertEquals(local, teamTip(state.value)?.keys)
        engine.prepare(after, true)
        val move = engine.confirm(after)
        state.value = state.value.copy(snapshot = after, evaluation = move.ready, quickTeam = move.quick, teamForecast = null)
        assertEquals(local.toSet(), gridTips(state.value).keys)
        gate.complete(ok)
        val result = move.resolve { error("duplicate confirmed request") }
        assertNull(state.value.teamForecast)
        state.value = state.value.copy(evaluation = result)
        assertEquals(setOf("BROCK", "PIPER"), gridTips(state.value).keys)
        assertEquals(1, calls)
    }

    @Test fun failedHoverGetsOneLockRetryAndThenFallsBackToConfirmedLoad() = runBlocking {
        var calls = 0
        val engine = flow(this) {
            if (++calls == 1) throw java.io.IOException()
            ok.copy(picks = emptyList())
        }
        for (sure in listOf(false, false, true, true, true)) {
            engine.prepare(after, sure)
            yield()
            assertEquals(local, teamTip(state.value)?.keys)
        }
        assertEquals(2, calls)
        val move = engine.confirm(after)
        assertNull(move.ready)
        assertEquals(local, move.quick?.keys)
        assertSame(ok, move.resolve { ok })
    }

    @Test fun slowForecastCannotReplaceNewHoverOrCrossSettings() = runBlocking {
        val gate = CompletableDeferred<SlengineEvaluation>()
        val engine = flow(this) { if (it == after) gate.await() else ok }
        engine.prepare(after, false)
        yield()
        val other = after.copy(redPicks = listOf("SHELLY"))
        engine.prepare(other, false)
        yield()
        gate.complete(ok)
        yield()
        assertEquals(other, state.value.teamForecast?.after)
        engine.prepare(null, false)
        assertNull(teamTip(state.value))
        engine.prepare(after, true)
        assertEquals(after, state.value.teamForecast?.after)
        state.value = state.value.copy(settings = state.value.settings.copy(rankBlue = 3))
        val move = engine.confirm(after)
        assertNull(move.ready)
        assertNull(move.request)
    }

    @Test fun badReplyNeverDisplacesALegalLocalDuo() = runBlocking {
        val engine = flow(this) { error("no forecast") }
        val move = engine.confirm(after)
        state.value = state.value.copy(snapshot = after, quickTeam = move.quick)
        for (bad in listOf(ok.copy(mapKey = "OTHER"), ok.copy(activeTeam = TeamColor.RED),
            ok.copy(picks = emptyList()), ok.copy(picks = listOf(ok.picks.first().copy(key = "COLT"))),
            ok.copy(picks = listOf(ok.picks.first().copy(partnerKey = "RICO"))))) {
            state.value = state.value.copy(evaluation = bad)
            engine.prepare(null, false)
            assertEquals(local, teamTip(state.value)?.keys)
        }
        state.value = state.value.copy(evaluation = ok)
        engine.prepare(null, false)
        assertNull(state.value.quickTeam)
        assertEquals("BROCK", teamTip(state.value)?.keys?.first())
    }

    @Test fun exactPartnerSurvivesMissingLocalMapOnlyForAnAlly() = runBlocking {
        val engine = LiveTeamFlow(state, this, { false }, { _, _ -> emptyList() }, { _, _, _, _ -> ok })
        state.value = state.value.copy(snapshot = after, evaluation = ok)
        val solo = after.copy(bluePicks = listOf("PIPER"))
        assertEquals(listOf("BROCK"), engine.confirm(solo).quick?.keys)
        assertNull(engine.confirm(solo.copy(bluePicks = listOf("MAX"))).quick)
        assertNull(engine.confirm(solo.copy(bans = listOf("BROCK"))).quick)
        state.value = state.value.copy(snapshot = after.copy(myBlueSlot = 1))
        assertNull(engine.confirm(solo.copy(myBlueSlot = 1)).quick)
    }

    @Test fun reverseLocksFromTrackerToTeamGrid() = runBlocking {
        val tracker = DraftStateTracker()
        val map = MapRecognitionResult(DraftMapInfo(now.mapKey, now.mapName, now.modeKey), .9, "")
        val empty = SlotReading(true, false, 1.0, .0, null, 0f)
        fun locked(key: String) = SlotReading(false, true, .1, .2, key, .95f)
        fun frame(add: Boolean) = tracker.update(FrameAnalysisResult.EMPTY.copy(isDraftScreen = true,
            isPickPhase = true, isBanPhase = false, picks = listOf(locked("SHELLY"), empty, empty,
                if (add) locked("COLT") else empty, locked("SPIKE"), empty)), map)!!
        repeat(3) { frame(false) }
        val first = frame(true)
        assertEquals(2, first.totalPicks)
        val coming = requireNotNull(tracker.coming)
        assertTrue(coming.sure)
        assertTrue(first.leadsToTeam(coming.draft))
        state.value = state.value.copy(snapshot = first)
        val engine = flow(this) { ok }
        engine.prepare(coming.draft, true)
        assertEquals(local.toSet(), gridTips(state.value).keys)
        yield()
        val locked = frame(true)
        assertEquals(coming.draft.changeSignature, locked.changeSignature)
        val move = engine.confirm(locked)
        assertSame(ok, move.ready)
        state.value = state.value.copy(snapshot = locked, teamForecast = null, quickTeam = move.quick, evaluation = move.ready)
        assertEquals(setOf("BROCK", "PIPER"), gridTips(state.value).keys)
    }
}
