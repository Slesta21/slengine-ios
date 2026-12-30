package com.slesdrafts.slengine.engine

import com.slesdrafts.slengine.model.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** Main dispatcher only. A confirmed pick adopts the exact prepared request, including its filters. */
internal class LiveTeamFlow(
    private val state: MutableStateFlow<OverlayHudState>,
    private val scope: CoroutineScope,
    private val paused: () -> Boolean,
    /** A table on the phone could answer here; ours comes from the Slengine only. */
    private val local: (DraftSnapshot, SlengineSettings) -> List<String> = { _, _ -> emptyList() },
    private val evaluate: suspend (DraftSnapshot, SlengineSettings, Set<String>?, Set<String>) -> SlengineEvaluation =
        SlengineApiClient::evaluate
) {
    private var early = EarlyAsk()
    private val ahead = TeamLookahead()
    private val pending = mutableMapOf<EvaluationKey, Deferred<SlengineEvaluation?>>()

    data class Promotion(
        val ready: SlengineEvaluation? = null,
        val quick: QuickTeam? = null,
        val request: Deferred<SlengineEvaluation?>? = null
    ) {
        suspend fun resolve(load: suspend () -> SlengineEvaluation): SlengineEvaluation {
            ready?.let { return it }
            // The promoted request was launched by the preview scope, not by evalJob.
            // Release it if the confirmed board is superseded during the wait.
            val result = try { request?.await() } finally { request?.cancel() }
            return result ?: load()
        }
    }

    fun reset() {
        early = EarlyAsk()
        ahead.reset()
        pending.values.forEach { it.cancel() }
        pending.clear()
    }

    private fun quickFor(s: OverlayHudState, now: DraftSnapshot, board: DraftSnapshot): QuickTeam? {
        if (board.currentTurnTeam != TeamColor.BLUE || board.phase != DraftPhase.PICK || !board.fitsOrder) return null
        val before = now.changeSignature
        val requests = AdviceRequestKeys(s)
        val request = requests.forBoard(board)
        s.quickTeam?.takeIf { it.before == before && it.board.changeSignature == board.changeSignature &&
            it.requestKey == request }?.let { return it }
        // A server duo is specific to this draft. If one of that exact pair has just
        // locked, retain the other for the ally even on a map without ranked data.
        val partner = s.snapshot?.let { previous ->
            if (!previous.isDoublePickTurn || previous.currentTurnTeam != TeamColor.BLUE ||
                board.isMyOwnPickTurn || board.myBlueSlot == null || !previous.leadsToTeam(board)) return@let null
            val previousRequest = requests.forBoard(previous)
            // Untagged legacy fixtures still exercise the old adapter; they cannot become
            // verified retained advice in the stricter classifier.
            if (s.strictLiveAdvice && s.evaluation?.requestKey != previousRequest ||
                s.evaluation?.requestKey?.let { it != previousRequest } == true) return@let null
            val best = s.evaluation.teamAnswer(previous)?.picks?.firstOrNull() ?: return@let null
            val duo = listOfNotNull(best.key, best.partnerKey).map(BrawlerCatalog::canonicalKey).distinct()
            if (duo.size != 2 || duo.any { it.isBlank() }) return@let null
            val taken = board.bluePicks.map(BrawlerCatalog::canonicalKey)
            duo.singleOrNull { it !in taken }
        }
        val picks = partner?.let { listOf(it) } ?: local(board, s.settings)
        val source = if (partner == null) AdviceSource.LOCAL else AdviceSource.RETAINED_SERVER_PAIR
        val verified = if (partner == null || s.evaluation?.requestKey != null) request else null
        return if (picks.isEmpty()) null else QuickTeam(before, board, picks, source, verified)
    }

    /** Called before publishing the new snapshot. No intermediate empty state on a confirmed lock. */
    fun confirm(now: DraftSnapshot): Promotion {
        val s = state.value
        val before = s.snapshot?.changeSignature
        val promoted = if (s.isLiveActive && !paused() && now.currentTurnTeam == TeamColor.BLUE &&
            now.phase == DraftPhase.PICK && now.fitsOrder) {
            val key = EvaluationKey.of(now, s.settings, s.account?.readyKeys(s.settings),
                s.settings.favoriteBrawlerKeys.map(BrawlerCatalog::canonicalKey).toSet())
            val hit = ahead.confirmed(before, key)?.takeIf { !s.strictLiveAdvice || it.requestKey == key }
            Promotion(hit, if (hit == null) quickFor(s, now, now) else null, pending.remove(key))
        } else Promotion()
        reset()
        return promoted
    }

    fun prepare(draft: DraftSnapshot?, sure: Boolean) {
        val s = state.value
        val now = s.snapshot ?: return
        val before = now.changeSignature
        if (!s.isLiveActive || paused()) {
            reset()
            if (s.teamForecast != null || s.quickTeam != null)
                state.update { it.copy(teamForecast = null, quickTeam = null) }
            return
        }
        fun current(): QuickTeam? {
            val verified = s.evaluation?.takeIf { !s.strictLiveAdvice || it.requestKey == adviceRequestKey(s, now) }
            return if (verified.teamAnswer(now) == null) quickFor(s, now, now) else null
        }
        if (draft == null || draft.mapKey != now.mapKey) {
            ahead.aim(before, null)
            val quick = current()
            if (s.teamForecast != null || quick != s.quickTeam)
                state.update { it.copy(teamForecast = null, quickTeam = quick) }
            return
        }
        val team = now.leadsToTeam(draft)
        val ready = s.account?.readyKeys(s.settings)
        val fav = s.settings.favoriteBrawlerKeys.map(BrawlerCatalog::canonicalKey).toSet()
        val key = if (team) EvaluationKey.of(draft, s.settings, ready, fav) else null
        val hit = ahead.aim(before, key)?.takeIf { !s.strictLiveAdvice || it.result.requestKey == key }
        val quick = when {
            hit != null -> null
            team -> quickFor(s, now, draft) ?: current()
            else -> current()
        }
        if (hit !== s.teamForecast || quick != s.quickTeam)
            state.update { it.copy(teamForecast = hit, quickTeam = quick) }
        if (hit != null || !early.worth(before, draft.changeSignature, sure, urgent = team)) return
        if (key == null) {
            scope.launch { SlengineApiClient.prepare(draft, s.settings, ready, fav) }
            return
        }
        val generation = early
        // Register before starting: even a synchronous cache hit must be able to remove itself.
        val request = scope.async(start = CoroutineStart.LAZY) {
            val answer = try {
                evaluate(draft, s.settings, ready, fav).takeIf { !s.strictLiveAdvice || it.requestKey == key }.teamAnswer(draft)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (generation === early) {
                pending.remove(key)
                if (answer == null) {
                    if (!sure) early.missed(before, draft.changeSignature)
                } else if (state.value.isLiveActive && !paused() && state.value.snapshot?.changeSignature == before) {
                    val forecast = TeamForecast(before, draft, answer)
                    if (ahead.complete(key, forecast))
                        state.update { it.copy(teamForecast = forecast, quickTeam = null) }
                }
            }
            answer
        }
        pending[key] = request
        request.start()
    }
}
