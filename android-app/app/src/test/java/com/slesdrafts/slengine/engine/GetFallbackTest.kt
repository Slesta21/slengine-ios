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
        assertEquals("RICO", e.picks[0].key)
        assertEquals(0.5681, e.blueWinChance, 1e-9)
        assertEquals(79, e.picks[0].winPercent)
    }

    @Test
    fun duoTurnUsesTheLineForThePartnerAndReadsMatchups() {
        val body = """{"ok":true,"chance":0.4951,"sicher":{"q":0.9,"n":9},
            "vorschlaege":[{"k":"LOU","sieg":0.6,"jetzt":0.6,"linie":[{"s":"b","k":"VINCE"},{"s":"a","k":"EDGAR"}]},
            {"k":"VINCE","sieg":0.59,"jetzt":0.58,"linie":[{"s":"b","k":"LOU"}]}],
            "matchups":{"tau":1.3,"wir":["RICO"],"sie":["SURGE"],"mx":[[0.1]],
            "schlecht":[[["ZIGGY",-0.14],["SPROUT",-0.11]]]}}"""
        val draft = DraftSnapshot("HARD_ROCK_MINE", "Hard Rock Mine", "GEMGRAB", DraftPhase.PICK,
            TeamColor.BLUE, listOf("SURGE"), emptyList(), listOf("BULL"))
        val e = SlengineApiClient.parseGetResponse(JSONObject(body), draft, TeamColor.RED, SlengineSettings())
        assertEquals("LOU", e.picks[0].key)
        assertEquals("VINCE", e.picks[0].partnerKey)
        assertEquals(0.9, e.confidence, 1e-9)
        assertEquals("ZIGGY", e.dangerWarning?.counterKey)
        assertEquals(1, e.matchups?.redAdvantageCount)
    }

    @Test
    fun requestCarriesRankStyleAndFullAnswer() {
        val draft = DraftSnapshot("HARD_ROCK_MINE", "Hard Rock Mine", "GEMGRAB", DraftPhase.PICK,
            TeamColor.BLUE, listOf("SURGE"), emptyList(), listOf("BULL"))
        val url = SlengineApiClient.getUrl(draft, "b", SlengineSettings(rankBlue = 5, rankRed = 4))
        for (part in listOf("map=HARD_ROCK_MINE", "erst=a", "a=SURGE", "bans=BULL", "seite=b", "ra=5", "rb=4",
                "modell=ranked", "stil=zahlen", "fak=111111", "n=40", "voll=1")) {
            assert(url.contains(part)) { "$part fehlt in $url" }
        }
    }
}
