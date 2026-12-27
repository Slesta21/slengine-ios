package com.slesdrafts.slengine.engine

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.slesdrafts.slengine.model.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Numbers and draft steps must be the same as on the website and iOS. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class WebsiteParityTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()

    @Test fun grades() {
        fun g(loss: Double, gap: Double = 0.0, rank: Int = 5, comfort: Boolean = false) = PickGrade.classify(loss, gap, rank, comfort)
        assertEquals(PickGrade.BRILL, g(0.0, 0.02, 1))
        assertEquals(PickGrade.BEST, g(0.0, 0.019, 1))
        assertEquals(PickGrade.GUT, g(0.003))
        assertEquals(PickGrade.OK, g(0.015))
        assertEquals(PickGrade.KOMF, g(0.05, comfort = true))
        assertEquals(PickGrade.UNG, g(0.04))
        assertEquals(PickGrade.FEHL, g(0.08))
        assertEquals(PickGrade.PATZ, g(0.15))
    }

    @Test fun points() {
        assertEquals("+4,2", formatPoints(0.042, false))
        assertEquals("\u22122.1", formatPoints(-0.021, true))
        assertEquals("\u00b10,0", formatPoints(0.0004, false))
    }

    /** Website "Von Hand" shows 44/21/16/20 for a rounded 61 % (screenshot of build 884). */
    @Test fun setChance() {
        val p = Bo3.distribution(0.613).map { Math.round(it * 100).toInt() }
        assertEquals(listOf(44, 21, 16, 20), p)
        assertEquals(1.0, Bo3.distribution(0.3).sum(), 1e-9)
    }

    @Test fun ranks() {
        assertEquals("Bronze I", RankedRank.of(0)!!.name(false))
        assertEquals("Masters II", RankedRank.of(9400)!!.name(false))
        assertEquals("Pro", RankedRank.of(12000)!!.name(false))
        assertNull(RankedRank.of(null))
    }

    /** "+X" is the chance right after the pick, not the look-ahead; pairs count both picks; old servers fall back. */
    @Test fun shownChanceComesFromServer() {
        val json = JSONObject(javaClass.getResource("/ui/duo.json")!!.readText())
        val d = DraftSnapshot("BELLESROCK", "", "KNOCKOUT", DraftPhase.PICK, TeamColor.BLUE, listOf("MANDY"), listOf("NAJIA", "BERRY"), emptyList())
        val e = SlengineApiClient.parseGetResponse(json, d, TeamColor.BLUE, SlengineSettings())
        val first = json.getJSONArray("vorschlaege").getJSONObject(0)
        val pair = e.picks.single { it.key == first.getString("k") }
        assertEquals(first.getDouble("nachP"), pair.shownChance, 1e-9)
        assertTrue(pair.reasons.isNotEmpty())
        assertNotEquals("VINCE", e.picks.first().key)
        val old = JSONObject(json.toString())
        val list = old.getJSONArray("vorschlaege")
        for (i in 0 until list.length()) for (k in listOf("nach", "nachP", "gr", "kt", "gefahr")) list.getJSONObject(i).remove(k)
        val o = SlengineApiClient.parseGetResponse(old, d, TeamColor.BLUE, SlengineSettings())
        assertEquals(o.picks[0].winChance, o.picks[0].shownChance, 0.0)
    }

    @Test fun lastPickExposureAndCompetitiveLowVolumeAlternative() {
        val draft = DraftSnapshot("BELLESROCK", "", "KNOCKOUT", DraftPhase.PICK, TeamColor.BLUE,
            listOf("MANDY", "MAX"), listOf("NAJIA", "BERRY"), emptyList())
        val json = JSONObject("""{"vorschlaege":[
            {"k":"VINCE","sieg":0.60,"daten":900},
            {"k":"BO","sieg":0.59,"daten":800,"gefahr":{"k":"KIT","p":0.07}},
            {"k":"COLT","sieg":0.58,"daten":700},
            {"k":"LOU","sieg":0.575,"daten":600},
            {"k":"NITA","sieg":0.57,"daten":500},
            {"k":"GUS","sieg":0.565,"daten":100}
        ]}""")
        fun picks(d: DraftSnapshot) = SlengineApiClient.parseGetResponse(json, d, TeamColor.BLUE, SlengineSettings()).picks
        assertEquals(listOf("COLT", "LOU", "GUS"), picks(draft).take(3).map { it.key })
        assertEquals(0.58, picks(draft).first().winChance, 1e-9)
        val banned = picks(draft.copy(bans = listOf("EDGAR")))
        assertEquals("VINCE", banned.first().key)
        assertEquals("LOU", banned[2].key)
        val last = draft.copy(firstPick = TeamColor.RED, redPicks = draft.redPicks + "GRAY")
        assertEquals("VINCE", picks(last).first().key)
    }

    @Test fun closePicksDependOnCompositionOpponentsAndMode() {
        var draft = DraftSnapshot("HARDROCKMINE", "", "GEMGRAB", DraftPhase.PICK, TeamColor.BLUE,
            listOf("LOU", "MAX"), listOf("BO", "NITA"), emptyList())
        fun top(first: String, second: String, chance: Double = 0.59): String {
            val json = JSONObject("""{"vorschlaege":[{"k":"$first","sieg":0.60},{"k":"$second","sieg":$chance}]}""")
            return SlengineApiClient.parseGetResponse(json, draft, TeamColor.BLUE, SlengineSettings()).picks.first().key
        }
        assertEquals("AMBER", top("GALE", "AMBER"))
        assertEquals("GALE", top("GALE", "AMBER", 0.55))
        draft = draft.copy(modeKey = "HOTZONE")
        assertEquals("JANET", top("JANET", "GRIFF"))
        draft = draft.copy(bluePicks = listOf("MORTIS", "MAX"))
        assertEquals("GRIFF", top("JANET", "GRIFF"))
        draft = draft.copy(modeKey = "KNOCKOUT")
        assertEquals("JANET", top("JANET", "GRIFF"))
        assertEquals("JANET", top("BROCK", "JANET"))
        draft = draft.copy(bans = listOf("MINA"))
        assertEquals("BROCK", top("BROCK", "JANET"))
        draft = draft.copy(bans = emptyList(), redPicks = listOf("BROCK", "NITA"))
        assertEquals("MINA", top("JANET", "MINA"))
        draft = draft.copy(bluePicks = listOf("MANDY", "MAX"))
        assertEquals("GALE", top("JANET", "GALE"))
        draft = draft.copy(modeKey = "HEIST")
        assertEquals("JANET", top("JANET", "MINA"))
    }

    @Test fun archiveSurvivesRestart() {
        val prefs = ctx.getSharedPreferences("t", Context.MODE_PRIVATE)
        val d = DraftSnapshot("BELLESROCK", "Belle's Rock", "KNOCKOUT", DraftPhase.FINISHED, TeamColor.RED, listOf("MANDY", "MAX", "VINCE"), listOf("NAJIA", "BERRY", "BROCK"), listOf("GRAY"))
        val h = listOf(PickHistoryEntry("NAJIA", TeamColor.RED, 1, PickGrade.FEHL, 9, -9.6, "EDGAR", 0.096, 0.57))
        val a = DraftArchive(prefs)
        a.record(d, 61, h)
        a.record(d, 61, h)
        a.toggleComfort("MANDY")
        val b = DraftArchive(prefs)
        assertEquals(1, b.drafts.size)
        assertEquals(h, b.drafts[0].history)
        assertEquals(d.redPicks, b.drafts[0].toSnapshot().redPicks)
        assertEquals(setOf("MANDY"), b.comfortKeys)
        b.markKnown(d)
        b.delete(b.drafts[0].timeMs)
        b.record(d, 61, h)
        assertTrue(DraftArchive(prefs).drafts.isEmpty())
    }

    @Test fun confirmedPickPhaseReleasesFinishedBoardEvenOnSameMap() {
        val store = SlengineSessionStore
        store.init(ctx)
        store.resetDraft()
        val draft = store.state.value.snapshot!!.copy(phase = DraftPhase.PICK, bluePicks = listOf("MANDY"))
        val finished = draft.copy(phase = DraftPhase.FINISHED,
            bluePicks = listOf("MANDY", "MAX", "VINCE"), redPicks = listOf("NAJIA", "BERRY", "BROCK"))
        store.applyManualDraft(finished)
        store.onLiveSnapshot(draft, "partial")
        assertEquals(finished, store.state.value.snapshot)
        store.onLiveSnapshot(draft, "next draft", resumedAtPicks = true)
        assertEquals(draft, store.state.value.snapshot)
        assertTrue(store.state.value.pickHistory.isEmpty())
    }

    @Test fun byHandFromBansToFinishAndBack() {
        val s = SlengineSessionStore
        s.init(ctx)
        s.resetDraft()
        s.setBanPhase(true)
        listOf("GRAY", "PIPER", "CROW", "MORTIS", "EDGAR", "LOU").forEach { s.placeNext(it, true) }
        assertEquals(DraftPhase.PICK, s.state.value.snapshot!!.phase)
        listOf("MANDY", "NAJIA", "BERRY", "MAX", "VINCE", "BROCK").forEach { s.placeNext(it, false) }
        val d = s.state.value.snapshot!!
        assertEquals(listOf("MANDY", "MAX", "VINCE"), d.bluePicks)
        assertEquals(listOf("NAJIA", "BERRY", "BROCK"), d.redPicks)
        assertEquals(DraftPhase.FINISHED, d.phase)
        repeat(2) { s.undo() }
        assertEquals(listOf("MANDY", "MAX"), s.state.value.snapshot!!.bluePicks)
        assertEquals(listOf("NAJIA", "BERRY"), s.state.value.snapshot!!.redPicks)
        repeat(5) { s.undo() }
        assertEquals(5, s.state.value.snapshot!!.bans.size)
        assertEquals(DraftPhase.BAN, s.state.value.snapshot!!.phase)
    }
}
