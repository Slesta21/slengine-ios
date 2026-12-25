package com.slesdrafts.slengine.engine

import android.content.SharedPreferences
import com.slesdrafts.slengine.model.BrawlerCatalog
import com.slesdrafts.slengine.model.DraftPhase
import com.slesdrafts.slengine.model.DraftSnapshot
import com.slesdrafts.slengine.model.PickGrade
import com.slesdrafts.slengine.model.PickHistoryEntry
import com.slesdrafts.slengine.model.TeamColor
import org.json.JSONArray
import org.json.JSONObject

data class SavedDraft(
    val timeMs: Long,
    val mapKey: String,
    val mapName: String,
    val modeKey: String,
    val firstPick: TeamColor,
    val blue: List<String>,
    val red: List<String>,
    val bans: List<String>,
    val blueBans: List<String>,
    val redBans: List<String>,
    val bluePercent: Int,
    val history: List<PickHistoryEntry>
) {
    val signature: String get() = signature(mapKey, blue, red)

    fun toSnapshot() = DraftSnapshot(
        mapKey = mapKey, mapName = mapName, modeKey = modeKey, phase = DraftPhase.FINISHED, firstPick = firstPick,
        bluePicks = blue, redPicks = red, bans = bans, blueBans = blueBans, redBans = redBans
    )

    fun toJson(): JSONObject = JSONObject()
        .put("t", timeMs).put("map", mapKey).put("name", mapName).put("mode", modeKey).put("fp", firstPick.apiValue)
        .put("a", JSONArray(blue)).put("b", JSONArray(red)).put("bans", JSONArray(bans))
        .put("ba", JSONArray(blueBans)).put("bb", JSONArray(redBans)).put("p", bluePercent)
        .put("h", JSONArray(history.map { h ->
            JSONObject().put("k", h.brawlerKey).put("s", h.team.apiValue).put("n", h.pickNumber).put("g", h.grade.name)
                .put("r", h.rank).put("d", h.deltaPoints).put("l", h.loss).put("c", h.blueChanceAfter).put("x", h.betterKey ?: "")
        }))

    companion object {
        fun signature(map: String, blue: List<String>, red: List<String>) =
            map + "|" + blue.sorted().joinToString(",") + "|" + red.sorted().joinToString(",")

        private fun JSONArray?.strings(): List<String> = if (this == null) emptyList() else (0 until length()).map { optString(it) }
        private fun team(s: String) = if (s == TeamColor.RED.apiValue) TeamColor.RED else TeamColor.BLUE

        fun fromJson(o: JSONObject): SavedDraft {
            val h = o.optJSONArray("h")
            return SavedDraft(
                timeMs = o.optLong("t"), mapKey = o.optString("map"), mapName = o.optString("name"), modeKey = o.optString("mode"),
                firstPick = team(o.optString("fp")), blue = o.optJSONArray("a").strings(), red = o.optJSONArray("b").strings(),
                bans = o.optJSONArray("bans").strings(), blueBans = o.optJSONArray("ba").strings(), redBans = o.optJSONArray("bb").strings(),
                bluePercent = o.optInt("p", 50),
                history = if (h == null) emptyList() else (0 until h.length()).mapNotNull { i ->
                    val e = h.optJSONObject(i) ?: return@mapNotNull null
                    val grade = PickGrade.entries.firstOrNull { it.name == e.optString("g") } ?: return@mapNotNull null
                    PickHistoryEntry(
                        e.optString("k"), team(e.optString("s")), e.optInt("n"), grade, e.optInt("r"), e.optDouble("d", 0.0),
                        e.optString("x").ifEmpty { null }, e.optDouble("l", 0.0), e.optDouble("c", 0.5)
                    )
                }
            )
        }
    }
}

/** Last 30 finished drafts and the player's comfort brawlers (iOS `DraftArchiveStore`), stored on the device only. */
class DraftArchive(private val prefs: SharedPreferences) {
    var drafts: List<SavedDraft> = load()
        private set
    var comfortKeys: Set<String> = prefs.getStringSet("comfort", emptySet())?.toSet() ?: emptySet()
        private set
    private var reopened: String? = null

    fun record(d: DraftSnapshot, bluePercent: Int, history: List<PickHistoryEntry>) {
        val sig = SavedDraft.signature(d.mapKey, d.bluePicks, d.redPicks)
        if (sig == reopened || drafts.firstOrNull()?.signature == sig) return
        val entry = SavedDraft(
            System.currentTimeMillis(), d.mapKey, d.mapName, d.modeKey, d.firstPick, d.bluePicks, d.redPicks,
            d.bans, d.blueBans, d.redBans, bluePercent, history
        )
        save((listOf(entry) + drafts).take(MAX))
    }

    /** A draft opened from the list is not saved a second time. */
    fun markKnown(d: DraftSnapshot) {
        reopened = SavedDraft.signature(d.mapKey, d.bluePicks, d.redPicks)
    }

    fun delete(timeMs: Long) = save(drafts.filterNot { it.timeMs == timeMs })

    fun toggleComfort(rawKey: String) {
        val k = BrawlerCatalog.canonicalKey(rawKey)
        comfortKeys = if (k in comfortKeys) comfortKeys - k else comfortKeys + k
        prefs.edit().putStringSet("comfort", comfortKeys).apply()
    }

    private fun save(list: List<SavedDraft>) {
        drafts = list
        prefs.edit().putString("drafts", JSONArray(list.map { it.toJson() }).toString()).apply()
    }

    private fun load(): List<SavedDraft> = try {
        val a = JSONArray(prefs.getString("drafts", "[]"))
        (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(SavedDraft::fromJson) }
    } catch (_: Exception) {
        emptyList()
    }

    companion object {
        const val MAX = 30
    }
}
