package com.slesdrafts.slengine.model

import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * Port of iOS `BoostCatalog` (50c9453, website Build 838): boosted ranked brawlers of the current season
 * from `https://slesdrafts.com/boost.json` count as power 11 for everybody.
 * Format: `{"season_start":"2026-12-17","bis":"" (UTC ISO, empty = open),"brawler":["EDGAR",…]}`.
 * If `bis` is set and already past, the list counts as empty. Errors / 404 / non-JSON: keep the old list.
 */
object BoostCatalog {
    const val URL = "https://slesdrafts.com/boost.json"

    private data class Boost(val bis: String?, val keys: Set<String>)

    @Volatile
    private var current: Boost? = null

    /** Parses a boost.json body; returns false (and keeps the old list) if it is not valid. */
    fun load(json: String): Boolean {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return false
        val arr = root.optJSONArray("brawler") ?: return false
        val keys = (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
            .map { BrawlerCatalog.canonicalKey(it) }.toSet()
        current = Boost(root.optString("bis", "").trim().ifEmpty { null }, keys)
        return true
    }

    /** Canonical keys of the boosted brawlers that are valid right now. */
    val boostedKeys: Set<String>
        get() {
            val b = current ?: return emptySet()
            val end = b.bis?.let { parseDate(it) }
            if (end != null && !end.isAfter(Instant.now())) return emptySet()
            return b.keys
        }

    private fun parseDate(text: String): Instant? =
        runCatching { Instant.parse(text) }.getOrNull()
            ?: runCatching { LocalDate.parse(text).atStartOfDay().toInstant(ZoneOffset.UTC) }.getOrNull()
}
