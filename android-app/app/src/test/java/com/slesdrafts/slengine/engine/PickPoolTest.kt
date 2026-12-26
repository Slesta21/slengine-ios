package com.slesdrafts.slengine.engine

import android.app.Application
import com.slesdrafts.slengine.model.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** "Only Power 11" and "Only favorites": what is suggested, and what happens when nobody fits. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PickPoolTest {
    private val order = listOf("NORI", "LOU", "SHELLY", "COLT", "BO", "NITA")
    private val answer = JSONObject().put("ok", true).put("chance", 0.5).put("vorschlaege", JSONArray(order.mapIndexed { i, k ->
        JSONObject().put("k", k).put("sieg", 0.60 - i * 0.02).put("jetzt", 0.60 - i * 0.02)
    }))
    private fun draft(blue: List<String> = emptyList(), red: List<String> = emptyList(), slot: Int? = null, first: TeamColor = TeamColor.BLUE) =
        DraftSnapshot("BELLESROCK", "", "KNOCKOUT", DraftPhase.PICK, first, blue, red, emptyList(), myBlueSlot = slot)
    private fun eval(d: DraftSnapshot, s: SlengineSettings, p11: Set<String> = emptySet(), fav: Set<String> = emptySet()) =
        SlengineApiClient.parseGetResponse(answer, d, d.currentTurnTeam, s, p11, fav)

    private val both = SlengineSettings(onlyPower11 = true, onlyFavorites = true)

    @Test fun oneFilter() {
        val e = eval(draft(), SlengineSettings(onlyFavorites = true), fav = setOf("COLT", "BO"))
        assertEquals(listOf("COLT", "BO"), e.picks.map { it.key })
        assertEquals("Nori", e.p11SkippedBestName)
        assertEquals(6.0, e.p11LostWinPoints!!, 1e-6)
        assertFalse(e.poolMissed)
    }

    @Test fun bothMeansFavoritesOnPower11() {
        val e = eval(draft(), both, setOf("LOU", "COLT"), setOf("COLT", "BO"))
        assertEquals(listOf("COLT"), e.picks.map { it.key })
    }

    /** Before: no suggestion at all, or quietly favourites that are not on power 11. */
    @Test fun nobodyFitsShowsTheBestAndSaysSo() {
        for (e in listOf(eval(draft(), both, setOf("LOU"), setOf("BO")), eval(draft(), SlengineSettings(onlyFavorites = true), fav = setOf("MORTIS")))) {
            assertTrue(e.poolMissed)
            assertEquals("NORI", e.picks.first().key)
            assertNull(e.p11SkippedBestName)
        }
    }

    @Test fun filterWithoutListDoesNothing() {
        val e = eval(draft(), both)
        assertNull(e.pool)
        assertEquals(6, e.picks.size)
    }

    @Test fun othersSeeEverything() {
        val s = SlengineSettings(onlyFavorites = true)
        val enemy = eval(draft(first = TeamColor.RED), s, fav = setOf("BO"))
        assertNull(enemy.pool)
        assertEquals("NORI", enemy.picks.first().key)
        val mate = eval(draft(slot = 2), s, fav = setOf("BO"))
        assertNull(mate.pool)
        assertEquals("BO", eval(draft(slot = 0), s, fav = setOf("BO")).picks.first().key)
    }

    /** A favourite outside of the best 40 is asked for by name; a big pool keeps the URL short. */
    @Test fun askedByName() {
        val few = PickPool.of(SlengineSettings(onlyFavorites = true), emptySet(), setOf("COLT", "BO"))!!
        assertTrue("auch=BO%2CCOLT" in SlengineApiClient.getUrl(draft(), "a", SlengineSettings(), few.askFor))
        assertTrue(PickPool((1..41).map { "B$it" }.toSet(), true, false).askFor.isEmpty())
        assertFalse("auch=" in SlengineApiClient.getUrl(draft(), "a", SlengineSettings()))
    }

    @Test fun tags() {
        for (s in listOf("2pp8y9qr", " #2PP8Y9QR ", "#2PP 8Y9QR", "Tag: #2PP8Y9QR (me)")) assertEquals("2PP8Y9QR", AccountEloService.cleanTag(s))
        assertEquals("2PP08", AccountEloService.cleanTag("#2ppo8"))
        assertFalse(AccountEloService.isTag(AccountEloService.cleanTag("hello world")))
        assertFalse(AccountEloService.isTag(""))
    }

    /** Shape of the real answer. Before, the Elo was looked for at a place where the server never puts it. */
    @Test fun profileAnswer() {
        val json = """{"tag":"#2PP","name":"Test","trophies":166,"ranked":{"elo":9400,"rank":18},"brawlers":[{"name":"SHELLY","power":11,"trophies":38,"hyper":1,"buf":2,"fe":"G"},{"name":"EL PRIMO","power":3,"trophies":12,"hyper":0}]}"""
        val a = AccountEloService.parseAccount(JSONObject(json), "2PP", 5L)
        assertEquals(9400, a.rankedElo)
        assertEquals(18, a.rankedRank)
        assertEquals(mapOf("SHELLY" to 11, "ELPRIMO" to 3), a.brawlerPowers)
        assertEquals(setOf("SHELLY"), a.brawlerHypercharges)
        assertEquals(setOf("SHELLY"), a.mostPlayed(1))
        assertEquals(5L, a.loadedAtMs)
        assertEquals(mapOf("SHELLY" to 2), a.brawlerBuffies)
        assertEquals(mapOf("SHELLY" to "G"), a.brawlerMissing)
        assertNull(AccountEloService.parseAccount(JSONObject("""{"name":"x","ranked":null}"""), "2PP").rankedElo)
    }

    @Test fun buffies() {
        val a = ConnectedAccount("2PP", "x", 0, null, null, listOf("EDGAR", "NITA", "BO", "HANK").associateWith { 11 }, emptySet(), brawlerBuffies = mapOf("EDGAR" to 3, "NITA" to 1, "BO" to 0))
        val boosted = a.ownedP11Keys - a.brawlerPowers.keys
        assertEquals(a.ownedP11Keys, a.readyKeys(0))
        assertEquals(setOf("EDGAR", "NITA", "HANK"), a.readyKeys(1) - boosted)
        assertEquals(setOf("EDGAR", "HANK"), a.readyKeys(3) - boosted)
        assertEquals(a.ownedP11Keys, a.copy(brawlerBuffies = emptyMap()).readyKeys(3))
    }

    @Test fun mostPlayed() {
        val a = ConnectedAccount("2PP", "x", 0, null, null, emptyMap(), emptySet(), mapOf("BO" to 900, "NITA" to 0, "COLT" to 1200))
        assertEquals(setOf("COLT", "BO"), a.mostPlayed(12))
        assertEquals(setOf("COLT"), a.mostPlayed(1))
    }
}
