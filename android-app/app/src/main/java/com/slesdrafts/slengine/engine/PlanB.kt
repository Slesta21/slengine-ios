package com.slesdrafts.slengine.engine

import com.slesdrafts.slengine.model.BrawlerCatalog
import com.slesdrafts.slengine.model.DraftPhase
import com.slesdrafts.slengine.model.DraftSnapshot
import com.slesdrafts.slengine.model.OverlayHudState
import com.slesdrafts.slengine.model.TeamColor

/** Reuse a reply, never the opponent's ranking or a stale pair's score. */
internal fun OverlayHudState.backupFor(next: DraftSnapshot): String? {
    val before = snapshot ?: return null
    if (before.changeSignature == next.changeSignature) return planB
    val result = evaluation ?: return null
    if (before.phase != DraftPhase.PICK || next.phase != DraftPhase.PICK ||
        next.mapKey != before.mapKey || result.mapKey != next.mapKey || next.firstPick != before.firstPick ||
        !next.fitsOrder || !before.fitsOrder || next.totalPicks != before.totalPicks + 1 ||
        next.currentTurnTeam != TeamColor.BLUE || next.myBlueSlot != null && !next.isMyOwnPickTurn ||
        next.bluePicks.take(before.bluePicks.size) != before.bluePicks ||
        next.redPicks.take(before.redPicks.size) != before.redPicks || result.activeTeam != before.currentTurnTeam) return null

    val pool = PickPool.of(settings, account?.readyKeys(settings.minBuffies).orEmpty(), settings.favoriteBrawlerKeys.toSet())
    val taken = (next.bluePicks + next.redPicks + next.bans).mapTo(hashSetOf(), BrawlerCatalog::canonicalKey)
    fun available(k: String) = k !in taken && BrawlerCatalog.info(k) != null && (pool == null || k in pool.keys)
    val first = result.picks.firstOrNull() ?: return null
    if (result.activeTeam == TeamColor.RED) {
        val stolen = next.redPicks.last()
        if (stolen != settings.protectedBrawler && stolen != before.hoveringBlue) return null
        return result.picks.firstOrNull { it.key == stolen }?.replies?.firstOrNull(::available)
    }
    val locked = next.bluePicks.last()
    if (locked != first.key && locked != settings.protectedBrawler && locked != before.hoveringBlue) return null
    return result.picks.firstOrNull { it.key == locked }?.partnerKey?.takeIf(::available)
        ?: result.picks.firstOrNull { available(it.key) }?.key
}
