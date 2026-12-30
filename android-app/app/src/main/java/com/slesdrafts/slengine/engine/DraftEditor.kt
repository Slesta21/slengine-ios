package com.slesdrafts.slengine.engine

import com.slesdrafts.slengine.model.BrawlerCatalog
import com.slesdrafts.slengine.model.DraftPhase
import com.slesdrafts.slengine.model.DraftSnapshot
import com.slesdrafts.slengine.model.TeamColor

/** All manual entry points use the same turn, capacity and uniqueness rules. */
internal object DraftEditor {
    private fun DraftSnapshot.withBans(keys: List<String>) = copy(
        bans = keys, blueBans = keys.take(3), redBans = keys.drop(3),
        phase = if (keys.size == 6 && phase == DraftPhase.BAN) DraftPhase.PICK else phase
    )

    private fun DraftSnapshot.withPicks(team: TeamColor, keys: List<String>): DraftSnapshot {
        val blue = if (team == TeamColor.BLUE) keys else bluePicks
        val red = if (team == TeamColor.RED) keys else redPicks
        return copy(bluePicks = blue, redPicks = red, remainingBlueSlot = null,
            phase = if (blue.size + red.size == 6) DraftPhase.FINISHED else DraftPhase.PICK)
    }

    private fun DraftSnapshot.available(keys: List<String>): Boolean {
        val used = (bluePicks + redPicks + bans).mapTo(mutableSetOf(), BrawlerCatalog::canonicalKey)
        return keys.all { it.isNotBlank() && used.add(BrawlerCatalog.canonicalKey(it)) }
    }

    fun place(draft: DraftSnapshot, key: String, ban: Boolean, partner: String? = null): DraftSnapshot = with(draft) {
        val keys = listOfNotNull(key, partner)
        if (!available(keys)) return draft
        if (ban) return if (phase == DraftPhase.BAN && bans.size < 6 && partner == null) withBans(bans + key) else draft
        val team = currentTurnTeam ?: return draft
        val picks = if (team == TeamColor.BLUE) bluePicks else redPicks
        if (phase != DraftPhase.PICK || picks.size + keys.size > 3 || partner != null && !isDoublePickTurn) return draft
        withPicks(team, picks + keys)
    }

    fun edit(draft: DraftSnapshot, team: TeamColor, index: Int, ban: Boolean, key: String?): DraftSnapshot = with(draft) {
        val keys = (if (ban) bans else if (team == TeamColor.BLUE) bluePicks else redPicks).toMutableList()
        if (index !in 0 until (if (ban) 6 else 3)) return draft
        if (key == null) {
            if (index >= keys.size) return draft
            keys.removeAt(index)
        } else {
            if (!available(listOf(key))) return draft
            if (index < keys.size) keys[index] = key else keys.add(key)
        }
        if (ban) withBans(keys) else withPicks(team, keys)
    }

    fun undo(draft: DraftSnapshot): DraftSnapshot = with(draft) {
        if (totalPicks == 0) return if (bans.isEmpty()) draft else copy(phase = DraftPhase.BAN).withBans(bans.dropLast(1))
        val planned = pickOrder[(totalPicks - 1).coerceAtMost(5)]
        fun picks(team: TeamColor) = if (team == TeamColor.BLUE) bluePicks else redPicks
        val team = if (picks(planned).isEmpty()) planned.opponent else planned
        withPicks(team, picks(team).dropLast(1))
    }
}
