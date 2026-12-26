package com.slesdrafts.slengine.engine

import com.slesdrafts.slengine.model.BrawlerCatalog
import com.slesdrafts.slengine.model.ConnectedAccount
import com.slesdrafts.slengine.model.DraftSnapshot
import com.slesdrafts.slengine.model.PickRecommendation
import com.slesdrafts.slengine.model.SlengineEvaluation
import com.slesdrafts.slengine.model.tx

/**
 * "Missing: Gadget Buffie" at the player's own suggestions. Only a note: the win chance comes from real matches and stays.
 * Letters of the server (`fe`): G/S/H = Buffie, h/g/s = Hypercharge, Gadget, Star Power, r = fewer than two Gears.
 */
object MissingBuild {
    fun parts(letters: String): List<String> = buildList {
        if ("GSH".all { it in letters }) add("Buffies")
        else {
            if ('G' in letters) add(tx("Gadget-Buffie", "Gadget Buffie"))
            if ('S' in letters) add(tx("Star-Power-Buffie", "Star Power Buffie"))
            if ('H' in letters) add(tx("Hypercharge-Buffie", "Hypercharge Buffie"))
        }
        if ('h' in letters) add(tx("Hypercharge", "Hypercharge"))
        if ('s' in letters) add(tx("Star Power", "Star Power"))
        if ('g' in letters) add(tx("Gadget", "Gadget"))
        if ('r' in letters) add("Gears")
    }

    /** null = nothing is missing, or the brawler is not on power 11 (then it is only there because of the season's boost). */
    fun text(account: ConnectedAccount?, key: String): String? {
        val k = BrawlerCatalog.canonicalKey(key)
        if (account == null || (account.brawlerPowers[k] ?: 0) < 11) return null
        val missing = parts(account.brawlerMissing[k].orEmpty()).ifEmpty { return null }
        return tx("Fehlt", "Missing") + ": " + missing.joinToString(", ")
    }

    private fun mark(p: PickRecommendation, account: ConnectedAccount): PickRecommendation {
        val note = text(account, p.key)
        val partner = p.partnerKey?.let { text(account, it) }?.let { "$it (${p.partnerName})" }
        val notes = listOfNotNull(if (p.partnerKey != null && note != null) "$note (${p.displayName})" else note, partner)
        return if (notes.isEmpty()) p else p.copy(reasons = notes + p.reasons)
    }

    /** Teammates and the other team have their own builds, so only the player's own turn gets the note. */
    fun mark(eval: SlengineEvaluation, draft: DraftSnapshot, account: ConnectedAccount?): SlengineEvaluation =
        if (account == null || account.brawlerMissing.isEmpty() || !PickPool.appliesTo(draft, eval.activeTeam)) eval
        else eval.copy(picks = eval.picks.map { mark(it, account) })
}
