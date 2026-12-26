package com.slesdrafts.slengine.engine

import com.slesdrafts.slengine.model.ConnectedAccount
import com.slesdrafts.slengine.model.DraftPhase
import com.slesdrafts.slengine.model.DraftSnapshot
import com.slesdrafts.slengine.model.PickRecommendation
import com.slesdrafts.slengine.model.SlengineEvaluation
import com.slesdrafts.slengine.model.SlesLang
import com.slesdrafts.slengine.model.TeamColor
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class MissingBuildTest {
    @Before fun english() = SlesLang.set("en")
    @After fun german() = SlesLang.set("de")

    private val account = ConnectedAccount(
        "2PP", "x", 0, null, null, mapOf("LOU" to 11, "SURGE" to 11, "BO" to 9, "HANK" to 11), emptySet(),
        brawlerMissing = mapOf("LOU" to "G", "SURGE" to "GSHhg23000340g23000403s23000339r", "BO" to "h")
    )

    @Test fun names() {
        assertEquals("Missing: Gadget Buffie", MissingBuild.text(account, "LOU"))
        assertEquals("Missing: Buffies, Hypercharge, Star Power, Gadget, Gears", MissingBuild.text(account, "SURGE"))
        assertNull(MissingBuild.text(account, "HANK"))
        assertNull("not on power 11", MissingBuild.text(account, "BO"))
        assertNull(MissingBuild.text(null, "LOU"))
    }

    private fun eval(team: TeamColor, vararg p: PickRecommendation) = SlengineEvaluation("SAFEZONE", 0.5, 1.0, team, p.toList(), emptyList())

    @Test fun onlyMyOwnTurn() {
        val lou = PickRecommendation("LOU", "Lou", 0.5, reasons = listOf("on this map"))
        val mine = DraftSnapshot("SAFEZONE", "Safe Zone", "heist", DraftPhase.PICK, TeamColor.BLUE, emptyList(), emptyList(), emptyList(), myBlueSlot = 0)
        val marked = MissingBuild.mark(eval(TeamColor.BLUE, lou), mine, account).picks[0]
        assertEquals(listOf("Missing: Gadget Buffie", "on this map"), marked.reasons)
        assertEquals(0.5, marked.winChance, 0.0)
        assertEquals(lou, MissingBuild.mark(eval(TeamColor.BLUE, lou), mine.copy(myBlueSlot = 2), account).picks[0])
        assertEquals(lou, MissingBuild.mark(eval(TeamColor.RED, lou), mine, account).picks[0])
        val pair = PickRecommendation("HANK", "Hank", 0.5, partnerKey = "LOU", partnerName = "Lou")
        assertEquals(listOf("Missing: Gadget Buffie (Lou)"), MissingBuild.mark(eval(TeamColor.BLUE, pair), mine, account).picks[0].reasons)
    }
}
