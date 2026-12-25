package com.slesdrafts.slengine.engine

import com.slesdrafts.slengine.model.DraftPhase
import com.slesdrafts.slengine.model.DraftSnapshot
import com.slesdrafts.slengine.model.TeamColor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LobbyEloTest {
    private fun draft(first: TeamColor, blue: List<String>, red: List<String>) = DraftSnapshot(
        mapKey = "PINBALLDREAMS", mapName = "Pinball Dreams", modeKey = "BRAWLBALL", phase = DraftPhase.PICK,
        firstPick = first, bluePicks = blue, redPicks = red, bans = listOf("GALE"),
    )

    /** Names as read by `netlify/functions/bs-draft.js`; the old `since`/`map` were ignored by the server. */
    @Test
    fun asksWithTheParametersOfTheServer() {
        val d = draft(TeamColor.BLUE, listOf("SURGE", "SAM"), listOf("BO"))
        assertEquals("${LobbyElo.ENDPOINT}?tag=ABC&ab=5&ma=PINBALLDREAMS&elo=immer&profile=1&br=SURGE%2CSAM&geg=BO", LobbyElo.url("ABC", d, 5, true))
        assertFalse(LobbyElo.url("ABC", d, 5, false).contains("br="))
    }

    @Test
    fun readsLobbyAndSetScore() {
        fun p(elo: String, we: Boolean, me: Boolean = false) = """{"tag":"X","name":"x","b":"BO","wir":$we,"ich":$me,"elo":$elo}"""
        val json = """{"stand":"1:0","fertig":false,"elo":9500,"spieler":[${p("9000", true)},${p("9600", true, true)},${p("null", true)},${p("9300", false)},${p("9300", false)},${p("9300", false)}]}"""
        val a = LobbyElo.parse(json, 100)
        assertEquals(listOf(105, 96, -96, -105), a.stakes)
        assertEquals("1:0", a.setScore)
        assertFalse(a.setFinished)
        val none = LobbyElo.parse("""{"stand":"0:0","fertig":false,"spieler":[]}""", 9000)
        assertNull(none.stakes)
        assertNull(none.setScore)
    }

    /** Values from the formula of the website (Build 753 / 798), incl. the floors at Masters and Mythic. */
    @Test
    fun stakesFollowTheWebsiteFormula() {
        assertEquals(listOf(105, 96, -50, -50), LobbyElo.stakes(listOf(8300), listOf(8300), 8300))
        assertEquals(listOf(107, 98, -97, -106), LobbyElo.stakes(listOf(7000), listOf(7000), 7000))
        assertEquals(-10, LobbyElo.stakes(listOf(6010), listOf(6010), 6010)[3])
    }

    @Test
    fun everyPickGetsItsOwnStateBeforeAndAfter() {
        val d = draft(TeamColor.RED, listOf("A", "B", "C"), listOf("D", "E", "F"))
        fun around(k: String, t: TeamColor) = d.stateAround(k, t)!!.let { (b, a) -> listOf(b.bluePicks, b.redPicks, a.bluePicks, a.redPicks).map { it.joinToString("") } }
        assertEquals(listOf("", "", "", "D"), around("D", TeamColor.RED))
        assertEquals(listOf("A", "D", "AB", "D"), around("B", TeamColor.BLUE))
        assertEquals(listOf("AB", "DEF", "ABC", "DEF"), around("C", TeamColor.BLUE))
        assertTrue(d.stateAround("C", TeamColor.BLUE)!!.second.phase == DraftPhase.FINISHED)
        // A pick is missing: the order does not fit, so nothing is guessed.
        assertNull(draft(TeamColor.RED, listOf("A", "B"), emptyList()).stateAround("A", TeamColor.BLUE))
        assertNull(d.stateAround("Z", TeamColor.BLUE))
    }
}
