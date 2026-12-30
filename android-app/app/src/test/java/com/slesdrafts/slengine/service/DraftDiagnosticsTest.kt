package com.slesdrafts.slengine.service

import com.slesdrafts.slengine.engine.QuickTeam
import com.slesdrafts.slengine.model.DraftPhase
import com.slesdrafts.slengine.model.DraftSnapshot
import com.slesdrafts.slengine.model.OverlayHudState
import com.slesdrafts.slengine.model.PickRecommendation
import com.slesdrafts.slengine.model.SlengineEvaluation
import com.slesdrafts.slengine.model.TeamColor
import org.junit.Assert.*
import org.junit.Test

class DraftDiagnosticsTest {
    private val before = DraftSnapshot("PRIVATE_MAP", "PRIVATE_NAME", "PRIVATE_MODE", DraftPhase.PICK,
        TeamColor.RED, emptyList(), emptyList(), emptyList())
    private val board = before.copy(redPicks = listOf("COLT"))
    private val next = board.copy(bluePicks = listOf("RICO"))
    private fun state(snap: DraftSnapshot? = board) = OverlayHudState(isLiveActive = true, snapshot = snap)
    private fun evaluation(map: String = board.mapKey, team: TeamColor = TeamColor.BLUE, pick: String = "MAX") =
        SlengineEvaluation(map, .5, .9, team, listOf(PickRecommendation(pick, "PRIVATE_VALUE", .6)), emptyList())

    @Test fun samplesBoundedAnalyzerWindowAndInvalidTimesAreIgnored() {
        val d = DraftDiagnostics(capacity = 3, sampleEvery = 2)
        val run = d.start(100)
        for (i in 0L..9L) d.analysis(run, 120 + i * 50, 124 + i * 50, 134 + i * 51, true, false)
        d.analysis(run, 1000, 1002, 1005, true, true)
        d.analysis(run, 1100, 1103, 1107, false, false)
        d.analysis(run, 1120, 1119, 1121, true, false)
        d.analysis(run - 1, 1200, 1201, 1202, true, false)
        val report = d.report()
        assertTrue(report, report.contains("analyzed=12, draft=10, transient=1"))
        assertTrue(report, report.contains("n=3 (total=5), p50=16ms, p95=n/a (<20 samples), max=18ms"))
        assertTrue(report, report.contains("n=3 (total=5), p50=20ms, p95=n/a (<20 samples), max=22ms"))
    }

    @Test fun reportsNearestRankP95OnlyWhenEnoughSamples() {
        val d = DraftDiagnostics(capacity = 20, sampleEvery = 1)
        val r = d.start(0)
        for (i in 1L..20L) d.analysis(r, i * 30, i * 30 + 1, i * 30 + 1 + i, true, false)
        assertTrue(d.report(), d.report().contains("n=20 (total=20), p50=10ms, p95=19ms"))
    }

    @Test fun nextForecastAndWrongMapCannotSatisfyCurrentPickLatency() {
        val d = DraftDiagnostics()
        val r = d.start(100)
        d.accepted(r, before, board, 105, 110, 112)
        val pending = state().copy(evaluation = evaluation(map = "PRIVATE_STALE"),
            quickTeam = QuickTeam(board.changeSignature, next, listOf("RICO")))
        d.observe(r, pending, 120)
        assertTrue(d.report(), d.report().contains("source=NONE next=NEXT_LOCAL"))
        assertTrue(d.report(), d.report().contains("still waiting=1"))
        assertTrue(d.report(), d.report().contains("Snapshot-handler entry → first observed current answer: n=0"))
        val local = state().copy(quickTeam = QuickTeam(board.changeSignature, board, listOf("MAX")))
        d.observe(r, local, 140)
        d.observe(r, state().copy(evaluation = evaluation()), 150)
        val report = d.report()
        assertTrue(report, report.contains("first current answer local=1, evaluated=0"))
        assertTrue(report, report.contains("Snapshot-handler entry → first observed current answer: n=1 (total=1), p50=30ms"))
        assertTrue(report, report.contains("Accepted single-pick frame arrival → first observed current answer: n=1 (total=1), p50=35ms"))
        assertTrue(report, report.contains("context=SLOT_UNKNOWN"))
        assertTrue(report, report.contains("source=CURRENT_LOCAL"))
        assertTrue(report, report.contains("no render/display latency measured"))
        for (secret in listOf("PRIVATE_MAP", "PRIVATE_NAME", "PRIVATE_MODE", "PRIVATE_STALE", "PRIVATE_VALUE", "RICO", "COLT", "MAX")) {
            assertFalse("Journal contains user/game value $secret", report.contains(secret))
        }
    }

    @Test fun acceptedBoardHandlerCanAlreadyHaveCurrentEvaluation() {
        val d = DraftDiagnostics()
        val r = d.start(0)
        // A synchronous update may reach the collector first.
        val immediate = state().copy(evaluation = evaluation())
        d.observe(r, immediate, 11)
        d.accepted(r, before, board, 5, 10, 12)
        d.observe(r, immediate, 12)
        assertTrue(d.report(), d.report().contains("evaluated=1"))
        assertTrue(d.report(), d.report().contains("p50=2ms"))
    }

    @Test fun doesNotCountSlotChangesWrongTurnMissingMapOrSupersededBoards() {
        val d = DraftDiagnostics()
        val r = d.start(100)
        d.accepted(r, null, before, 105, 110, 111)
        d.accepted(r, before, before.copy(myBlueSlot = 2), 115, 120, 121)
        assertTrue(d.report(), d.report().contains("Single accepted pick leading to blue: 0"))
        d.accepted(r, before, board, 125, 130, 132)
        d.observe(r, state().copy(readingMap = true, evaluation = evaluation()), 140)
        assertTrue(d.report(), d.report().contains("context=MAP_UNKNOWN"))
        d.observe(r, state().copy(evaluation = evaluation(team = TeamColor.RED)), 145)
        assertTrue(d.report(), d.report().contains("no-usable-current-evaluation"))
        // Board changes before an answer without being processed as a confirmation.
        d.observe(r, state(next), 150)
        assertTrue(d.report(), d.report().contains("superseded=1"))
        d.stop(r, 160)
        val ended = d.report()
        d.observe(r, state().copy(evaluation = evaluation()), 170)
        assertEquals(ended, d.report())
    }

    @Test fun currentAndNextCanCoexistAndCaptureProblemsExcludeStaleState() {
        val d = DraftDiagnostics()
        val r = d.start(100)
        d.accepted(r, before, board, 105, 110, 112)
        val both = state().copy(evaluation = evaluation(),
            quickTeam = QuickTeam(board.changeSignature, next, listOf("RICO")))
        d.observe(r, both.copy(captureProblem = CaptureWatch.Problem.NO_PICTURE), 120)
        assertTrue(d.report(), d.report().contains("context=CAPTURE_NO_PICTURE source=NONE next=NONE"))
        assertTrue(d.report(), d.report().contains("still waiting=1"))
        d.observe(r, both, 140)
        assertTrue(d.report(), d.report().contains("source=CURRENT_EVALUATION next=NEXT_LOCAL"))
        assertTrue(d.report(), d.report().contains("first current answer local=0, evaluated=1"))
    }

    @Test fun duplicateCrossTeamOrBannedPickDoesNotStartLatencyClock() {
        val d = DraftDiagnostics()
        val r = d.start(100)
        val previous = before.copy(firstPick = TeamColor.BLUE, bluePicks = listOf("COLT"))
        val invalid = previous.copy(redPicks = listOf("COLT", "RICO"))
        val oneRed = previous.copy(redPicks = listOf("RICO"))
        d.accepted(r, oneRed, invalid, 105, 110, 112)
        val banned = before.copy(bans = listOf("COLT"))
        d.accepted(r, banned, banned.copy(redPicks = listOf("COLT")), 115, 120, 122)
        assertTrue(d.report(), d.report().contains("Single accepted pick leading to blue: 0"))
    }

    @Test fun strictTimingCountsOnlyVerifiedActionableAdvice() {
        val d = DraftDiagnostics()
        val r = d.start(100)
        val pre = before.copy(myBlueSlot = 2)
        val accepted = board.copy(myBlueSlot = 2)
        d.accepted(r, pre, accepted, 105, 110, 112)
        val untagged = state(accepted).copy(strictLiveAdvice = true, evaluation = evaluation())
        d.observe(r, untagged, 120)
        assertTrue(d.report(), d.report().contains("still waiting=1"))
        val exact = com.slesdrafts.slengine.engine.adviceRequestKey(untagged, accepted)
        d.observe(r, untagged.copy(evaluation = evaluation().copy(requestKey = exact)), 130)
        assertTrue(d.report(), d.report().contains("first current answer local=0, evaluated=1"))
        assertTrue(d.report(), d.report().contains("p50=20ms"))
        val unknown = state(board).copy(strictLiveAdvice = true)
        d.observe(r, unknown.copy(evaluation = evaluation().copy(requestKey = com.slesdrafts.slengine.engine.adviceRequestKey(unknown, board))), 140)
        assertTrue(d.report(), d.report().contains("context=SLOT_UNKNOWN source=NONE"))
    }

    @Test fun resetInvalidatesOldRunAndEventsNeverGrowPastCapacity() {
        val d = DraftDiagnostics(capacity = 4)
        val old = d.start(100)
        d.accepted(old, before, board, 105, 110, 112)
        val r = d.start(200)
        d.stop(old, 205)
        d.accepted(old, before, board, 205, 210, 211)
        d.analysis(old, 220, 221, 222, true, false)
        for (i in 0..15) d.observe(r, state().copy(readingMap = i % 2 == 0), 230L + i)
        assertTrue(d.report(), d.report().contains("analyzed=0"))
        assertTrue(d.report(), d.report().contains("Single accepted pick leading to blue: 0"))
        assertTrue(d.report(), d.report().contains("Session: active"))
        assertEquals(4, d.report().lines().count { it.startsWith("+") })
    }
}
