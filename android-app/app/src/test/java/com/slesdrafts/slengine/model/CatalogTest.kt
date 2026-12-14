package com.slesdrafts.slengine.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogTest {
    @Test
    fun keysAreCanonicalLikeTheServer() {
        assertEquals("MRP", BrawlerCatalog.canonicalKey("Mr. P"))
        assertEquals("8BIT", BrawlerCatalog.canonicalKey("8-Bit"))
        assertEquals("LARRYLAWRIE", BrawlerCatalog.canonicalKey("Larry"))
        assertEquals("JAEYONG", BrawlerCatalog.canonicalKey("Jae-Yong"))
        assertEquals("ELPRIMO", BrawlerCatalog.canonicalKey("primo"))
    }

    @Test
    fun catalogIsCompleteAndUnique() {
        assertEquals(111, BrawlerCatalog.all.size)
        assertEquals(BrawlerCatalog.all.size, BrawlerCatalog.all.map { it.key }.toSet().size)
        assertEquals("Mr. P", BrawlerCatalog.displayName("mrp"))
        assertEquals("Newguy", BrawlerCatalog.displayName("NEWGUY"))
        assertTrue(BrawlerCatalog.portraitUrl("COSMO")!!.startsWith("https://slesdrafts.com/"))
    }

    @Test
    fun mapsResolveByKeyOrName() {
        assertEquals("KNOCKOUT", MapCatalog.map("Flaring Phoenix")!!.modeKey)
        assertEquals("Hard Rock Mine", MapCatalog.map("HARDROCKMINE")!!.name)
        assertNull(MapCatalog.map("Nowhere"))
        assertEquals(GameMode.KNOCKOUT, MapCatalog.map("FLARINGPHOENIX")!!.mode)
    }

    @Test
    fun snakeOrderAndDoublePicks() {
        fun snap(blue: Int, red: Int, fp: TeamColor = TeamColor.BLUE) = DraftSnapshot(
            "X", "X", "KNOCKOUT", DraftPhase.PICK, fp,
            List(blue) { "B$it" }, List(red) { "R$it" }, emptyList(),
        )
        assertEquals(TeamColor.BLUE, snap(0, 0).currentTurnTeam)
        assertFalse(snap(0, 0).isDoublePickTurn)          // pick 1 single
        assertTrue(snap(1, 0).isDoublePickTurn)           // picks 2+3 duo
        assertEquals(TeamColor.RED, snap(1, 0).currentTurnTeam)
        assertTrue(snap(1, 2).isDoublePickTurn)           // picks 4+5 duo
        assertEquals(TeamColor.BLUE, snap(1, 2).currentTurnTeam)
        assertFalse(snap(3, 2).isDoublePickTurn)          // pick 6 single
        assertEquals(TeamColor.RED, snap(3, 2).currentTurnTeam)
        assertNull(snap(3, 3).currentTurnTeam)
        assertEquals(6, snap(3, 2, TeamColor.RED).copy(myBlueSlot = 2).myPickNumber)
    }
}
