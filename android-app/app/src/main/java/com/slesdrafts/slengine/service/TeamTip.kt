package com.slesdrafts.slengine.service

import com.slesdrafts.slengine.engine.AdviceSource
import com.slesdrafts.slengine.engine.AdviceTiming
import com.slesdrafts.slengine.engine.DraftAdvice
import com.slesdrafts.slengine.engine.classifyDraftAdvice
import com.slesdrafts.slengine.engine.leadsToTeam
import com.slesdrafts.slengine.engine.teamAnswer
import com.slesdrafts.slengine.model.*

/** One action, or one duo. Never show an opponent recommendation as a team pick. */
internal data class TeamTip(val keys: List<String>, val label: String, val preview: Boolean) {
    val names get() = keys.joinToString(" + ") { BrawlerCatalog.displayName(it) }
}

/** Cache only the latest immutable state: grid and HUD often ask for the same decision in one frame. */
private data class AdviceMemo(val state: OverlayHudState, val advice: DraftAdvice)
@Volatile private var memo: AdviceMemo? = null

internal fun strictAdvice(s: OverlayHudState): DraftAdvice {
    memo?.let { if (it.state === s) return it.advice }
    return classifyDraftAdvice(s).also { memo = AdviceMemo(s, it) }
}

private fun strictTeamTip(s: OverlayHudState): TeamTip? {
    val advice = strictAdvice(s)
    // Older styles have room for one card only. Actionable current advice takes precedence;
    // Frost can show both current and next without discarding the ranking.
    val group = advice.current ?: advice.next ?: return null
    val own = group.own
    val mates = group.teammates
    val unknown = group.unknown
    if (group.timing == AdviceTiming.CURRENT && group.source == AdviceSource.SERVER &&
        own != null && mates.isEmpty() && unknown.isEmpty()) return null // ordinary personal ranking/build
    val role = when {
        unknown.isNotEmpty() -> "UNKNOWN"
        own != null && mates.isNotEmpty() -> "YOU + MATE"
        own != null -> "YOU"
        mates.size > 1 -> "TEAM"
        else -> "SUGGEST"
    }
    val origin = when (group.source) {
        AdviceSource.SERVER -> ""
        AdviceSource.LOCAL -> " · LOCAL"
        AdviceSource.RETAINED_SERVER_PAIR -> " · RETAINED"
    }
    val next = if (group.timing == AdviceTiming.NEXT) "NEXT · " else ""
    return TeamTip(group.slots.map { it.key }, next + role + origin, group.provisional)
}

internal fun teamTip(s: OverlayHudState): TeamTip? {
    // Part of the Frost look; the others keep what their users know.
    if (s.settings.overlayStyle != OverlayStyle.FROST) return null
    if (s.strictLiveAdvice) return strictTeamTip(s)
    val now = s.snapshot ?: return null
    if (!s.isLiveActive || s.readingMap || s.notice?.blocking == true ||
        now.phase != DraftPhase.PICK || !now.fitsOrder) return null
    val signature = now.changeSignature
    val candidate = s.teamForecast?.takeIf { it.before == signature && now.leadsToTeam(it.after) }
    val prepared = candidate?.let { it.result.teamAnswer(it.after) }
    val forecast = candidate?.takeIf { prepared != null }
    val board = forecast?.after ?: now
    val evaluation = prepared ?: s.evaluation.teamAnswer(now)
    if (forecast == null) {
        val quick = s.quickTeam?.takeIf { it.before == signature && it.keys.isNotEmpty() }
        if (quick != null) {
            if (now.leadsToTeam(quick.board)) return TeamTip(quick.keys, "NEXT · LOCAL", true)
            if (evaluation == null && quick.board.changeSignature == signature && now.currentTurnTeam == TeamColor.BLUE)
                return TeamTip(quick.keys, "TEAM · LOCAL", true)
        }
    }
    val best = evaluation?.picks?.firstOrNull() ?: return null
    val pair = best.partnerKey?.takeIf { board.isDoublePickTurn && it.isNotBlank() }
    val mine = board.myBlueSlot != null && board.isMyOwnPickTurn
    // Keep the normal personal card and its build when only the owner is choosing.
    if (mine && pair == null && forecast == null) return null
    val label = when {
        board.myBlueSlot == null -> "TEAM"
        mine && pair != null -> "YOU + MATE"
        mine -> "YOU"
        pair != null -> "TEAM"
        else -> "SUGGEST"
    }
    return TeamTip(listOfNotNull(best.key, pair).map(BrawlerCatalog::canonicalKey).distinct(),
        if (forecast == null) label else "NEXT · $label", forecast != null)
}
