package com.slesdrafts.slengine.ui

import android.graphics.Bitmap
import android.graphics.RectF
import com.slesdrafts.slengine.engine.SlengineSessionStore
import com.slesdrafts.slengine.model.*
import com.slesdrafts.slengine.vision.ArgbFrameBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Nothing of a moment ago may stay on the screen when the draft has moved on. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class)
class NothingOldTest {
    private fun draft(blue: List<String>, red: List<String> = emptyList(), bans: List<String> = emptyList()) =
        DraftSnapshot("BELLESROCK", "Belle's Rock", "KNOCKOUT", DraftPhase.PICK, TeamColor.BLUE, blue, red, bans)
    private fun rec(key: String, partner: String? = null) = PickRecommendation(key, key, .5, partnerKey = partner)
    private fun grade(key: String, team: TeamColor, n: Int) = PickHistoryEntry(key, team, n, PickGrade.OK, 1, 1.0, null, .0, .5)

    @Test fun takenBrawlersAreNoSuggestion() {
        val e = SlengineEvaluation("BELLESROCK", .5, .9, TeamColor.BLUE, listOf(rec("MAX", "COLT"), rec("COLT", "BO"), rec("BO"), rec("EDGAR")), listOf(BanRecommendation("EDGAR", "", ""), BanRecommendation("PIPER", "", "")))
        assertEquals(listOf("BO", "EDGAR"), e.without(draft(listOf("COLT"))).picks.map { it.key })
        assertEquals(listOf("PIPER"), e.without(draft(emptyList(), bans = listOf("EDGAR"))).bans.map { it.key })
        assertSame(e, e.without(draft(listOf("NITA"))))
    }

    @Test fun theRatingOfAMisreadPickGoes() {
        val old = listOf(grade("COLT", TeamColor.BLUE, 1), grade("NITA", TeamColor.RED, 2))
        fun keys(h: List<PickHistoryEntry>) = h.map { it.brawlerKey }
        assertEquals(listOf("MAX", "NITA"), keys(SlengineSessionStore.withGrade(old, grade("MAX", TeamColor.BLUE, 1), draft(listOf("MAX"), listOf("NITA")))))
        assertEquals(listOf("COLT", "NITA", "BO"), keys(SlengineSessionStore.withGrade(old, grade("BO", TeamColor.RED, 3), draft(listOf("COLT"), listOf("NITA", "BO")))))
        // A red pick that is not read for a moment keeps its rating while a blue one is added.
        assertEquals(listOf("COLT", "NITA", "BO"), keys(SlengineSessionStore.withGrade(old, grade("BO", TeamColor.BLUE, 4), draft(listOf("COLT", "BO")))))
    }

    @Test fun anEmptyLiveDraftKeepsNoAnswerOfTheOneBefore() {
        @Suppress("UNCHECKED_CAST")
        val store = SlengineSessionStore::class.java.getDeclaredField("_state").apply { isAccessible = true }
            .get(SlengineSessionStore) as kotlinx.coroutines.flow.MutableStateFlow<OverlayHudState>
        val before = store.value
        fun old(d: DraftSnapshot, live: Boolean) = OverlayHudState(snapshot = d, isLiveActive = live, isEvaluating = true, evaluationError = "No connection",
            evaluation = SlengineEvaluation("BELLESROCK", .5, .9, TeamColor.BLUE, listOf(rec("MAX")), emptyList()))
        try {
            for (start in listOf({ store.value = old(draft(emptyList()), false); SlengineSessionStore.setLiveActive(true, "") },
                { store.value = old(draft(listOf("COLT")), false); SlengineSessionStore.setLiveActive(true, "") },
                { store.value = old(draft(listOf("COLT")), true); SlengineSessionStore.resetDraft() })) {
                start()
                val s = store.value
                assertEquals(listOf(null, null, null, false), listOf(s.snapshot, s.evaluation, s.evaluationError, s.isEvaluating))
            }
        } finally {
            store.value = before
        }
    }

    @Test fun cuttingAtTheEdgeOfThePicture() {
        val b = ArgbFrameBuffer()
        b.loadFromBitmap(Bitmap.createBitmap(960, 540, Bitmap.Config.ARGB_8888), 960)
        for (x in listOf(-.2f, 0f, .5f, .99f, .995f, 1f, 1.3f)) for (y in listOf(-.2f, 0f, .99f, .995f, 1.2f)) for (s in listOf(0f, .001f, .2f, 2f)) b.cropBitmap(RectF(x, y, x + s, y + s))
    }
}
