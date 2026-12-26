package com.slesdrafts.slengine.engine

import com.slesdrafts.slengine.model.BrawlerCatalog
import com.slesdrafts.slengine.model.DraftPhase
import com.slesdrafts.slengine.model.DraftSnapshot
import com.slesdrafts.slengine.model.SlengineSettings
import com.slesdrafts.slengine.model.TeamColor

/**
 * The brawlers a player wants to see for their own pick: "Only Power 11", "Only favorites" or both together.
 * Both together means favourites on power 11, never quietly one of the two.
 */
data class PickPool(val keys: Set<String>, val power11: Boolean, val favorites: Boolean) {
    companion object {
        /** null = no filter. A filter without its list (no account, no favourites) does nothing. */
        fun of(settings: SlengineSettings, p11Keys: Set<String>, favoriteKeys: Set<String>): PickPool? {
            val p11 = settings.onlyPower11 && p11Keys.isNotEmpty()
            val fav = settings.onlyFavorites && favoriteKeys.isNotEmpty()
            if (!p11 && !fav) return null
            val a = p11Keys.map(BrawlerCatalog::canonicalKey).toSet()
            val b = favoriteKeys.map(BrawlerCatalog::canonicalKey).toSet()
            return PickPool(if (p11 && fav) a intersect b else if (fav) b else a, p11, fav)
        }

        /** Teammates and the other team always see everything; without a known slot every blue pick counts as yours. */
        fun appliesTo(draft: DraftSnapshot, turn: TeamColor?) = turn == TeamColor.BLUE &&
            (draft.myBlueSlot == null || draft.isMyOwnPickTurn || (draft.phase == DraftPhase.BAN && draft.myPickNumber == 1))
    }

    /**
     * The server sends its best 40; a rarely good favourite is not among them. These are asked for by name.
     * A big pool always has somebody in the best 40, so its URL stays short.
     */
    val askFor: List<String> get() = if (keys.size in 1..40) keys.sorted() else emptyList()
}
