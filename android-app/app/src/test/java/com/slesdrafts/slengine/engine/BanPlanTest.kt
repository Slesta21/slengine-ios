package com.slesdrafts.slengine.engine

import com.slesdrafts.slengine.model.DraftPhase
import com.slesdrafts.slengine.model.DraftSnapshot
import com.slesdrafts.slengine.model.TeamColor
import org.junit.Assert.assertEquals
import org.junit.Test

class BanPlanTest {
    private val file = """{"p":{"HIDEOUT":{"a":{"plan":[{"k":"LOU","roh":0.02,"pg":0.4},{"k":"GUS","roh":0.01,"pg":0.1}],"einz":[{"k":"LOU","roh":0.02,"pg":0.4},{"k":"MEG","roh":0.01,"pg":0.2}]},"b":{"plan":[{"k":"RICO","roh":0.03,"pg":0.3}]}}}}"""

    private fun draft(first: TeamColor, bans: List<String> = emptyList(), map: String = "HIDEOUT") =
        DraftSnapshot(map, map, "BOUNTY", DraftPhase.BAN, first, emptyList(), emptyList(), bans)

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
