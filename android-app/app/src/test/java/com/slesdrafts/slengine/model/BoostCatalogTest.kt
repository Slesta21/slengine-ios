package com.slesdrafts.slengine.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BoostCatalogTest {
    private fun account(powers: Map<String, Int>) = ConnectedAccount("#TAG", "Me", 0, null, null, powers, emptySet())

    @Test
    fun boostCountsAsP11OnlyWithKnownPowers() {
        assertTrue(BoostCatalog.load("""{"season_start":"2026-12-17","bis":"","brawler":["EDGAR","SHELLY"]}"""))
        assertEquals(setOf("EDGAR", "SHELLY", "BULL"), account(mapOf("BULL" to 11, "COLT" to 9)).ownedP11Keys)
        assertEquals(emptySet<String>(), account(emptyMap()).ownedP11Keys)
    }

    @Test
    fun expiredBoostIsEmptyAndHtmlKeepsTheOldList() {
        assertTrue(BoostCatalog.load("""{"bis":"2000-01-01T00:00:00Z","brawler":["EDGAR"]}"""))
        assertEquals(emptySet<String>(), BoostCatalog.boostedKeys)
        assertTrue(BoostCatalog.load("""{"bis":"","brawler":["EDGAR"]}"""))
        assertFalse(BoostCatalog.load("<!DOCTYPE html><html></html>"))
        assertEquals(setOf("EDGAR"), BoostCatalog.boostedKeys)
    }
}
