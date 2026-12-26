package com.slesdrafts.slengine.engine

import com.slesdrafts.slengine.model.DraftPhase
import com.slesdrafts.slengine.model.DraftSnapshot
import com.slesdrafts.slengine.model.OverlayHudState
import com.slesdrafts.slengine.model.OverlayStyle
import com.slesdrafts.slengine.model.SlengineSettings
import com.slesdrafts.slengine.model.TeamColor
import com.slesdrafts.slengine.service.PipChoice
import com.slesdrafts.slengine.service.gridTips
import com.slesdrafts.slengine.service.pipChoice
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class BanPlanTest {
    private val file = """{"p":{"HIDEOUT":{"a":{"plan":[{"k":"LOU","roh":0.02,"pg":0.4},{"k":"GUS","roh":0.01,"pg":0.1}],"einz":[{"k":"LOU","roh":0.02,"pg":0.4},{"k":"MEG","roh":0.01,"pg":0.2}]},"b":{"plan":[{"k":"RICO","roh":0.03,"pg":0.3}]}}}}"""

    private fun draft(first: TeamColor, bans: List<String> = emptyList(), map: String = "HIDEOUT") =
        DraftSnapshot(map, map, "BOUNTY", DraftPhase.BAN, first, emptyList(), emptyList(), bans)

    private val plan = """{"p":{"HIDEOUT":{
        "a":{"plan":[{"k":"Piper"},{"k":"GUS"},{"k":"MEG"}],
             "einz":[{"k":"PIPER"},{"k":"RICO"},{"k":"LOU"},{"k":"BO"}]},
        "b":{"plan":[{"k":"PIPER"},{"k":"COLT"}]}}}}"""
    private val ranking = """{"vorschlaege":[{"k":"PIPER","sieg":0.61},{"k":"GUS","sieg":0.58}]}"""

    private fun evaluate(d: DraftSnapshot, favorites: Set<String> = emptySet(), response: String = ranking) =
        SlengineApiClient.parseGetResponse(JSONObject(response), d, d.currentTurnTeam,
            SlengineSettings(onlyFavorites = favorites.isNotEmpty()), favoriteKeys = favorites)

    @Test fun counterBansRespectOurOpenerAndBothPreselections() {
        val d = draft(TeamColor.BLUE, listOf("BO")).copy(blueIntents = setOf("MEG", "RICO"))
        SlengineApiClient.bansFrom(listOf(plan), d)
        val s = SlengineSettings(protectedBrawler = "GUS")
        val base = SlengineApiClient.parseGetResponse(JSONObject(ranking), d, d.currentTurnTeam, s)
        assertEquals(listOf("LOU"), base.bans.map { it.key })
        val m = JSONObject("""{"wir":["GUS"],"tau":1,"schlecht":[[["PIPER",-0.15],["MEG",-0.14],["BO",-0.13],["JANET",-0.11]]]}""")
        val result = SlengineApiClient.withCounter(d, s, base, m)
        assertEquals(listOf("JANET", "LOU"), result.bans.map { it.key })
        assertEquals(base.picks, result.picks)
        assertEquals(base, SlengineApiClient.withCounter(d, s, base, null))
        assertEquals(base, SlengineApiClient.withCounter(d, s.copy(protectedBrawler = "MAX"), base, m))
        val duplicate = JSONObject("""{"wir":["GUS"],"schlecht":[[["LOU",-0.1]]]}""")
        assertEquals("LOU", SlengineApiClient.withCounter(d, s, base, duplicate).bans.single().key)
    }

    @Test fun shootingStarOnlyProtectsPiperWhenSheBecomesTheBestPick() {
        val d = draft(TeamColor.BLUE, map = "SHOOTINGSTAR")
        val bans = """{"p":{"SHOOTINGSTAR":{"a":{"plan":[{"k":"PIPER"},{"k":"MANDY"},{"k":"NAJIA"}]}}}}"""
        SlengineApiClient.bansFrom(listOf(bans), d)
        val initial = evaluate(d, response = """{"vorschlaege":[{"k":"VINCE"},{"k":"MANDY"},{"k":"ANGELO"},{"k":"PIPER"}]}""")
        assertEquals("PIPER", initial.bans.first().key)
        val next = evaluate(d.copy(bans = listOf("VINCE", "ANGELO", "MANDY")),
            response = """{"vorschlaege":[{"k":"PIPER"},{"k":"MELODIE"},{"k":"NAJIA"}]}""")
        assertEquals("PIPER", next.picks.first().key)
        assertEquals("NAJIA", next.bans.single().key)
    }

    @Test fun preserveOurOpenerButAllowBanningTheirs() {
        val first = draft(TeamColor.BLUE)
        SlengineApiClient.bansFrom(listOf(plan), first)
        val e = evaluate(first)
        assertEquals("PIPER", e.picks.first().key)
        assertEquals(listOf("GUS", "MEG", "RICO", "LOU", "BO"), e.bans.map { it.key })
        val hud = OverlayHudState(snapshot = first, evaluation = e, settings = SlengineSettings(overlayStyle = OverlayStyle.PIP, markGrid = true))
        assertEquals(listOf("GUS", "MEG", "RICO"), gridTips(hud).keys.toList())
        assertEquals(PipChoice("GUS", true), pipChoice(hud))

        val last = first.copy(firstPick = TeamColor.RED)
        val other = evaluate(last)
        assertEquals(listOf("PIPER", "COLT"), other.bans.map { it.key })
        assertEquals(PipChoice("PIPER", true), pipChoice(hud.copy(snapshot = last, evaluation = other)))
    }

    @Test fun reserveTheNextAvailableOpenerAndKeepThePlanWithoutARanking() {
        val first = draft(TeamColor.BLUE)
        SlengineApiClient.bansFrom(listOf(plan), first)
        assertEquals(listOf("MEG", "RICO", "LOU", "BO"), evaluate(first.copy(bans = listOf("PIPER"))).bans.map { it.key })
        assertEquals("PIPER", evaluate(first, response = "{}").bans.first().key)
        SlengineApiClient.bansFrom(listOf("""{"p":{"HIDEOUT":{"a":{"plan":[{"k":"PIPER"}]}}}}"""), first)
        assertEquals(emptyList<String>(), evaluate(first).bans.map { it.key })
    }

    @Test fun reserveTheSamePickAsOnTheOpeningTurnWithoutFilteringTeammates() {
        val first = draft(TeamColor.BLUE)
        SlengineApiClient.bansFrom(listOf(plan), first)
        for (slot in listOf(null, 0, 1, 2)) {
            val d = first.copy(myBlueSlot = slot)
            val fav = setOf("GUS")
            val opener = evaluate(d.copy(phase = DraftPhase.PICK), fav).picks.first().key
            assertEquals(if (slot == null || slot == 0) "GUS" else "PIPER", opener)
            assertFalse(evaluate(d, fav).bans.any { it.key == opener })
        }
    }

    @Test fun readsBothForms() {
        for (body in listOf(file, """{"plan":$file}""")) {
            assertEquals(listOf("LOU", "GUS", "MEG"), SlengineApiClient.bansFrom(listOf(body), draft(TeamColor.BLUE)).map { it.key })
            assertEquals(listOf("RICO"), SlengineApiClient.bansFrom(listOf(body), draft(TeamColor.RED)).map { it.key })
        }
    }

    @Test fun leavesOutWhatIsBanned() =
        assertEquals(listOf("GUS", "MEG"), SlengineApiClient.bansFrom(listOf(file), draft(TeamColor.BLUE, listOf("LOU"))).map { it.key })

    @Test fun emptyAnswersGiveNothing() {
        assertEquals(0, SlengineApiClient.bansFrom(listOf("""{"plan":null}"""), draft(TeamColor.BLUE)).size)
        assertEquals(0, SlengineApiClient.bansFrom(listOf(file), draft(TeamColor.BLUE, map = "OTHER")).size)
    }

    @Test fun theNewerOneCounts() {
        fun plan(day: String, key: String) = """{"erstellt":"2026-12-$day","p":{"HIDEOUT":{"a":{"plan":[{"k":"$key","roh":0.02,"pg":0.4}]}}}}"""
        for ((server, build, want) in listOf(Triple("14", "09", "LOU"), Triple("14", "20", "MEG")))
            assertEquals(want, SlengineApiClient.bansFrom(listOf("""{"plan":${plan(server, "LOU")}}""", plan(build, "MEG")), draft(TeamColor.BLUE)).single().key)
    }
}
