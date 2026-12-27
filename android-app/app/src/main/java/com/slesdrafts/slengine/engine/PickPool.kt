package com.slesdrafts.slengine.engine

import com.slesdrafts.slengine.model.BrawlerCatalog
import com.slesdrafts.slengine.model.DraftPhase
import com.slesdrafts.slengine.model.DraftSnapshot
import com.slesdrafts.slengine.model.SlengineSettings
import com.slesdrafts.slengine.model.TeamColor
import com.slesdrafts.slengine.model.tx

/**
 * The brawlers a player wants to see for their own pick: "Only Power 11", "Must have" and "Only favorites".
 * Together means all of them at once, never quietly one of them.
 */
data class PickPool(val keys: Set<String>, val power11: Boolean, val favorites: Boolean, val equipped: Boolean = false) {
    companion object {
        /** null = no filter. A filter without its list (no account = null [readyKeys], no favourites) does nothing. */
        fun of(settings: SlengineSettings, readyKeys: Set<String>?, favoriteKeys: Set<String>): PickPool? {
            val own = readyKeys?.takeIf { settings.onlyPower11 || settings.mustHave }?.map(BrawlerCatalog::canonicalKey)?.toSet()
            val fav = favoriteKeys.takeIf { settings.onlyFavorites && it.isNotEmpty() }?.map(BrawlerCatalog::canonicalKey)?.toSet()
            val keys = if (own != null && fav != null) own intersect fav else own ?: fav ?: return null
            return PickPool(keys, own != null && settings.onlyPower11, fav != null, own != null && settings.mustHave)
        }

        /** Teammates and the other team always see everything; without a known slot every blue pick counts as yours. */
        fun appliesTo(draft: DraftSnapshot, turn: TeamColor?) = turn == TeamColor.BLUE &&
            (draft.myBlueSlot == null || draft.isMyOwnPickTurn || (draft.phase == DraftPhase.BAN && draft.myPickNumber == 1))
    }

    /** Above the suggestion. */
    val title: String get() = when {
        power11 && favorites -> tx("Favorit mit P11", "Favorite with P11")
        favorites -> tx("Dein Favorit", "Your favorite")
        power11 -> tx("Dein Power 11", "Your Power 11")
        else -> tx("Passt zu dir", "Fits you")
    }

    /** Nobody of them is left. */
    val nobody: String get() = when {
        favorites -> tx("Kein Favorit passt", "No favorite fits")
        equipped -> tx("Keiner hat alles", "None has it all")
        else -> tx("Kein Power 11 passt", "No Power 11 fits")
    }

    /**
     * The server sends its best 40; a rarely good favourite is not among them. These are asked for by name.
     * A big pool always has somebody in the best 40, so its URL stays short.
     */
    val askFor: List<String> get() = if (keys.size in 1..40) keys.sorted() else emptyList()
}
