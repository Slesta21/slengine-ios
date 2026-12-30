package com.slesdrafts.slengine.engine

import com.slesdrafts.slengine.model.*
import com.slesdrafts.slengine.service.CaptureWatch

/** Do not guess ownership from an array index when the player's slot is not known. */
internal enum class AdviceRole { OWN, TEAMMATE, UNKNOWN }
internal enum class AdviceTiming { CURRENT, NEXT }
internal enum class AdviceTurn { OWN, TEAMMATE, BOTH, OPPONENT, UNKNOWN, NOT_PICK }

/** [blueSlot] is null when two teammates may decide the ordering themselves or the slot is unknown. */
internal data class AdviceSlot(val key: String, val role: AdviceRole, val blueSlot: Int? = null)

internal data class AdviceGroup(
    val source: AdviceSource,
    val timing: AdviceTiming,
    val boardSignature: String,
    val slots: List<AdviceSlot>,
    /** The unmodified server recommendation, including any pair score/reasons. No score is assigned per slot. */
    val rankedChoice: PickRecommendation? = null
) {
    val provisional: Boolean get() = timing == AdviceTiming.NEXT || source != AdviceSource.SERVER
    val own: AdviceSlot? get() = slots.firstOrNull { it.role == AdviceRole.OWN }
    val teammates: List<AdviceSlot> get() = slots.filter { it.role == AdviceRole.TEAMMATE }
    val unknown: List<AdviceSlot> get() = slots.filter { it.role == AdviceRole.UNKNOWN }
}

/** Original list position, even if a candidate before it was removed as unavailable. */
internal data class RankedAdvice(val rank: Int, val recommendation: PickRecommendation)

internal data class DraftAdvice(
    val turn: AdviceTurn,
    /** Exact current server alternatives and scores, in server order; only unavailable/malformed picks removed. */
    val currentRanked: SlengineEvaluation? = null,
    val current: AdviceGroup? = null,
    val next: AdviceGroup? = null,
    val rankedEntries: List<RankedAdvice> = emptyList()
)

/** Compute account/favorites only if a request really applies the owner's filters. Reuse within one state. */
internal class AdviceRequestKeys(private val state: OverlayHudState) {
    private val settings = state.settings
    private val ready by lazy { if (settings.onlyPower11 || settings.mustHave) state.account?.readyKeys(settings) else null }
    private val favorites by lazy { if (settings.onlyFavorites) settings.favoriteBrawlerKeys.map(BrawlerCatalog::canonicalKey).toSet() else emptySet() }
    fun forBoard(board: DraftSnapshot): EvaluationKey {
        val applies = PickPool.appliesTo(board, board.currentTurnTeam)
        return EvaluationKey.of(board, settings, if (applies) ready else null, if (applies) favorites else emptySet())
    }
}

/** Also used to tag intentionally synthetic preview fixtures, never to retroactively trust a received response. */
internal fun adviceRequestKey(state: OverlayHudState, board: DraftSnapshot): EvaluationKey =
    AdviceRequestKeys(state).forBoard(board)

private data class Targets(val turn: AdviceTurn, val own: Int?, val mates: List<Int>)

/** The tracker carries the open physical slot when the right member of a blue pair locks first. */
private fun targets(board: DraftSnapshot): Targets {
    if (board.phase != DraftPhase.PICK || board.totalPicks >= 6) return Targets(AdviceTurn.NOT_PICK, null, emptyList())
    if (!board.fitsOrder) return Targets(AdviceTurn.UNKNOWN, null, emptyList())
    if (board.currentTurnTeam == TeamColor.RED) return Targets(AdviceTurn.OPPONENT, null, emptyList())
    if (board.currentTurnTeam != TeamColor.BLUE) return Targets(AdviceTurn.UNKNOWN, null, emptyList())

    val first = if (board.firstPick == TeamColor.RED) 0 else 1
    val open = board.remainingBlueSlot
    val positions = when {
        open != null -> {
            if (board.isDoublePickTurn || open != first || board.bluePicks.size != first + 1)
                return Targets(AdviceTurn.UNKNOWN, null, emptyList())
            listOf(open)
        }
        board.isDoublePickTurn -> listOf(board.bluePicks.size, board.bluePicks.size + 1)
        else -> listOf(board.bluePicks.size)
    }
    if (positions.any { it !in 0..2 }) return Targets(AdviceTurn.UNKNOWN, null, emptyList())
    val player = board.myBlueSlot?.takeIf { it in 0..2 } ?: return Targets(AdviceTurn.UNKNOWN, null, emptyList())
    val own = player.takeIf { it in positions }
    val mates = positions.filter { it != player }
    return Targets(when {
        own != null && mates.isNotEmpty() -> AdviceTurn.BOTH
        own != null -> AdviceTurn.OWN
        else -> AdviceTurn.TEAMMATE
    }, own, mates)
}

private fun used(board: DraftSnapshot) = (board.bluePicks + board.redPicks + board.bans)
    .map(BrawlerCatalog::canonicalKey).toSet()

/** Preserve every valid original recommendation object without recomputing its score, order or reasons. */
private data class RankedServer(val evaluation: SlengineEvaluation, val entries: List<RankedAdvice>)

private fun currentServer(answer: SlengineEvaluation?, board: DraftSnapshot, request: EvaluationKey): RankedServer? {
    if (answer == null || answer.requestKey != request || answer.mapKey != board.mapKey ||
        answer.activeTeam != board.currentTurnTeam || board.phase != DraftPhase.PICK || !board.fitsOrder)
        return null
    val used = used(board)
    val valid = answer.picks.withIndex().filter { (_, p) ->
        val key = BrawlerCatalog.canonicalKey(p.key)
        val partner = p.partnerKey?.takeIf { it.isNotBlank() }?.let(BrawlerCatalog::canonicalKey)
        key.isNotBlank() && key !in used && p.winChance.isFinite() && p.rawScore.isFinite() && p.shownChance.isFinite() &&
            (partner == null || board.isDoublePickTurn && partner.isNotBlank() && partner != key && partner !in used)
    }
    if (valid.isEmpty()) return null
    return RankedServer(
        if (valid.size == answer.picks.size) answer else answer.copy(picks = valid.map { it.value }),
        valid.map { RankedAdvice(it.index + 1, it.value) })

}

private fun slots(board: DraftSnapshot, keys: List<String>, source: AdviceSource): List<AdviceSlot> {
    val target = targets(board)
    val first = keys.firstOrNull() ?: return emptyList()
    return when (target.turn) {
        AdviceTurn.OWN -> listOf(AdviceSlot(first, AdviceRole.OWN, target.own))
        AdviceTurn.BOTH -> {
            // The server parser treats its primary key as the player's pick (possibly pool-filtered).
            // A local two-key plan is ordered by the local engine, not evidence of slot ownership;
            // with no filters it is a proposed first/partner assignment, not a player-specific score.
            // With a lone local key in a double pick there is no safe assignment.
            if (source == AdviceSource.LOCAL && keys.size < 2) listOf(AdviceSlot(first, AdviceRole.UNKNOWN))
            else listOf(AdviceSlot(first, AdviceRole.OWN, target.own)) +
                keys.drop(1).take(1).map { AdviceSlot(it, AdviceRole.TEAMMATE, target.mates.single()) }
        }
        AdviceTurn.TEAMMATE -> keys.take(target.mates.size).map { AdviceSlot(it, AdviceRole.TEAMMATE,
            target.mates.singleOrNull()) }
        AdviceTurn.UNKNOWN -> keys.map { AdviceSlot(it, AdviceRole.UNKNOWN) }
        else -> emptyList()
    }
}

private fun serverGroup(answer: SlengineEvaluation, board: DraftSnapshot, timing: AdviceTiming): AdviceGroup? {
    if (board.currentTurnTeam != TeamColor.BLUE) return null
    val top = answer.picks.firstOrNull() ?: return null
    val keys = listOfNotNull(top.key, top.partnerKey?.takeIf { board.isDoublePickTurn && it.isNotBlank() })
        .map(BrawlerCatalog::canonicalKey)
    val assigned = slots(board, keys, AdviceSource.SERVER)
    if (assigned.isEmpty()) return null
    return AdviceGroup(AdviceSource.SERVER, timing, board.changeSignature, assigned, top)
}

private fun quickGroup(quick: QuickTeam, board: DraftSnapshot, timing: AdviceTiming,
                       request: EvaluationKey, settings: SlengineSettings): AdviceGroup? {
    if (quick.requestKey != request || quick.source == AdviceSource.SERVER || board.currentTurnTeam != TeamColor.BLUE ||
        board.phase != DraftPhase.PICK || !board.fitsOrder || quick.board.changeSignature != board.changeSignature)
        return null
    if (quick.source == AdviceSource.RETAINED_SERVER_PAIR &&
        (timing != AdviceTiming.CURRENT || board.isDoublePickTurn || targets(board).turn != AdviceTurn.TEAMMATE))
        return null
    // The local table does not implement an owner's loadout/favorite filter.
    if (quick.source == AdviceSource.LOCAL && (settings.onlyPower11 || settings.mustHave || settings.onlyFavorites) &&
        targets(board).turn != AdviceTurn.TEAMMATE) return null
    val keys = quick.keys.map(BrawlerCatalog::canonicalKey)
    val used = used(board)
    if (keys.isEmpty() || keys.size > (if (board.isDoublePickTurn) 2 else 1)) return null
    if (keys.distinct().size != keys.size || keys.any { it.isBlank() || it in used }) return null
    val assigned = slots(board, keys, quick.source)
    if (assigned.isEmpty()) return null
    return AdviceGroup(quick.source, timing, board.changeSignature, assigned)
}

/** The forecast must be a real observed one-pick transition, never the server's imagined next line. */
private fun matchesComing(now: DraftSnapshot, next: DraftSnapshot): Boolean {
    if (!now.leadsToTeam(next)) return false
    val hovering = (if (now.currentTurnTeam == TeamColor.BLUE) now.hoveringBlue else now.hoveringRed)
        ?.let(BrawlerCatalog::canonicalKey)
    if (hovering.isNullOrBlank()) return true // a sure tracker lock can precede the hover label
    val old = used(now)
    val added = (next.bluePicks + next.redPicks).map(BrawlerCatalog::canonicalKey).filterNot { it in old }
    return added.singleOrNull() == hovering
}

/**
 * UI-facing contract. Current server ranking, current advice and observed-next advice are separate.
 * Call once per published state. A local/next result never supplies a current score or overwrites the rankings.
 */
internal fun classifyDraftAdvice(state: OverlayHudState): DraftAdvice {
    val now = state.snapshot ?: return DraftAdvice(AdviceTurn.UNKNOWN)
    val target = targets(now)
    if (state.readingMap || state.mapUnreadable || state.captureProblem != CaptureWatch.Problem.NONE ||
        state.notice?.blocking == true || !now.fitsOrder) return DraftAdvice(AdviceTurn.UNKNOWN)

    val settings = state.settings
    val requests = AdviceRequestKeys(state)
    val currentRequest = requests.forBoard(now)
    val ranked = currentServer(state.evaluation, now, currentRequest)
    if (!state.isLiveActive || target.turn == AdviceTurn.NOT_PICK)
        return DraftAdvice(target.turn, ranked?.evaluation, rankedEntries = ranked?.entries.orEmpty())

    val signature = now.changeSignature
    val quick = state.quickTeam?.takeIf { it.before == signature }
    val current = ranked?.let { serverGroup(it.evaluation, now, AdviceTiming.CURRENT) }
        ?: quick?.takeIf { it.board.changeSignature == signature }?.let {
            quickGroup(it, now, AdviceTiming.CURRENT, currentRequest, settings)
        }
    val next = state.teamForecast?.takeIf { it.before == signature && matchesComing(now, it.after) }?.let {
        currentServer(it.result, it.after, requests.forBoard(it.after))?.let { answer ->
            serverGroup(answer.evaluation, it.after, AdviceTiming.NEXT)
        }
    } ?: quick?.takeIf { matchesComing(now, it.board) }?.let {
        quickGroup(it, it.board, AdviceTiming.NEXT, requests.forBoard(it.board), settings)
    }
    return DraftAdvice(target.turn, ranked?.evaluation, current, next, ranked?.entries.orEmpty())
}
