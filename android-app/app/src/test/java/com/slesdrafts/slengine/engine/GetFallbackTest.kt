package com.slesdrafts.slengine.engine

import com.slesdrafts.slengine.model.DraftPhase
import com.slesdrafts.slengine.model.DraftSnapshot
import com.slesdrafts.slengine.model.SlengineSettings
import com.slesdrafts.slengine.model.TeamColor
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

/** The app gets its suggestions from the GET path (the server refuses app POSTs), as iOS does. */
class GetFallbackTest {
    @Test
    fun parsesSuggestionsFromTheGetAnswer() {
        val body = """{"ok":true,"map":"Hard Rock Mine","seite":"b","chance":0.5681,"pick":"Rico",
            "vorschlaege":[{"k":"RICO","name":"Rico","sieg":0.79,"jetzt":0.7594},
            {"k":"LOU","name":"Lou","sieg":0.79,"jetzt":0.7204}]}"""
        val draft = DraftSnapshot("HARD_ROCK_MINE", "Hard Rock Mine", "GEMGRAB", DraftPhase.PICK,
            TeamColor.BLUE, listOf("SURGE"), emptyList(), listOf("BULL"))
        val e = SlengineApiClient.parseGetResponse(JSONObject(body), draft, TeamColor.RED, SlengineSettings())
        assertEquals(listOf("RICO", "LOU"), e.picks.map { it.key })
        assertEquals(0.5681, e.blueWinChance, 1e-9)
        assertEquals(79, e.picks[0].winPercent)
    }
}
