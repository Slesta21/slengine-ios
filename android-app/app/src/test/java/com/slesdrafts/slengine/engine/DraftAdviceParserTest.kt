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

/** Uses the actual GET response parser, including its duo pairing and request provenance. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class DraftAdviceParserTest {
    private val settings = SlengineSettings(english = true)
    private val duo = DraftSnapshot("BELLESROCK", "", "KNOCKOUT", DraftPhase.PICK,
        TeamColor.BLUE, listOf("MANDY"), listOf("NAJIA", "BERRY"), emptyList(), myBlueSlot = 2)
    private fun parse(d: DraftSnapshot, keys: List<String>): SlengineEvaluation {
        val result = JSONObject().put("chance", 0.53).put("vorschlaege", JSONArray(keys.mapIndexed { i, k ->
            JSONObject().put("k", k).put("sieg", 0.61 - i * .02).put("wert", 0.62 - i * .02)
                .put("gr", JSONArray().put(JSONObject().put("p", 1).put("x", "Strong on this map")))
        }))
        return SlengineApiClient.parseGetResponse(result, d, d.currentTurnTeam, settings)
    }

    @Test fun actualSingleChoiceDuringOwnDuoIsNotInventedIntoTeammatePick() {
        val result = parse(duo, listOf("CHUCK"))
        assertEquals(EvaluationKey.of(duo, settings, null, emptySet()), result.requestKey)
        assertEquals("CHUCK", result.picks.single().key)
        assertNull(result.picks.single().partnerKey)
        val a = classifyDraftAdvice(OverlayHudState(isLiveActive = true, snapshot = duo, evaluation = result, settings = settings))
        assertEquals(AdviceSlot("CHUCK", AdviceRole.OWN, 2), a.current?.own)
        assertTrue(a.current!!.teammates.isEmpty())
        assertSame(result, a.currentRanked)
        assertSame(result.picks.single(), a.rankedEntries.single().recommendation)
        assertFalse(a.current.provisional)
    }

    @Test fun actualRankedResponseRetainsAlternativesAndReason() {
        val d = duo.copy(bluePicks = listOf("MANDY", "MAX"))
        val result = parse(d, listOf("CHUCK", "RICO", "LOU"))
        val a = classifyDraftAdvice(OverlayHudState(isLiveActive = true, snapshot = d, evaluation = result, settings = settings))
        assertSame(result, a.currentRanked)
        assertEquals(listOf("CHUCK", "RICO", "LOU"), a.rankedEntries.map { it.recommendation.key })
        assertEquals(result.picks.map { it.rawScore }, a.rankedEntries.map { it.recommendation.rawScore })
        assertEquals(result.picks.first().reasons, a.current?.rankedChoice?.reasons)
    }
}
