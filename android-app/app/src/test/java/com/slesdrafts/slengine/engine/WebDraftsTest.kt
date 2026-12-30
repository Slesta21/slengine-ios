package com.slesdrafts.slengine.engine

import android.content.Context
import com.slesdrafts.slengine.model.DraftPhase
import com.slesdrafts.slengine.model.DraftSnapshot
import com.slesdrafts.slengine.model.PickOrder
import com.slesdrafts.slengine.model.TeamColor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Which drafts reach the analysis on the website, and when. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class WebDraftsTest {
    private var tag: String? = "#2PP0YLQ"
    private val sent = java.util.concurrent.CopyOnWriteArrayList<JSONObject>()
    private var works = true
    private fun web() = WebDrafts(RuntimeEnvironment.getApplication() as Context, CoroutineScope(Dispatchers.Unconfined)) { tag }
        .also { it.post = { b -> if (works) sent += JSONObject(b.toString()); works } }

    private fun draft(last: String = "BO", map: String = "hardrockmine", order: Boolean = true) = DraftSnapshot(
        mapKey = map, mapName = "Hard Rock Mine", modeKey = "gemGrab", phase = DraftPhase.FINISHED, firstPick = TeamColor.RED,
        bluePicks = listOf("COLT", "MAX", last), redPicks = listOf("VINCE", "NITA", "EDGAR"), bans = listOf("LOU"), blueBans = listOf("LOU"),
        order = if (order) PickOrder(listOf("VINCE", "COLT", "MAX", "NITA", "EDGAR", last), TeamColor.RED, true) else null
    )
    /** Uploads run beside the test. */
    private fun sentAre(n: Int) {
        val end = System.currentTimeMillis() + 5_000
        while (sent.size < n && System.currentTimeMillis() < end) Thread.sleep(10)
        assertEquals(n, sent.size)
    }
    private fun drafts(b: JSONObject) = b.getJSONArray("l").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }

    @Test fun nothingLeavesThePhoneBeforeTheFirstTap() = runBlocking {
        val w = web()
        w.finished(draft(), 19); w.newDraft()
        assertEquals(1, w.count)
        assertTrue(sent.isEmpty())
        val url = w.open()!!
        assertTrue(url, Regex("https://slesdrafts\\.com/#app=[0-9a-f]{32}&t=2PP0YLQ").matches(url))
        val d = drafts(sent.single()).single()
        assertEquals("b", d.getString("wir"))
        assertTrue(d.getBoolean("fertig"))
        assertEquals(1, d.getInt("app"))
        assertFalse(d.has("tag") || d.has("neu"))
        assertEquals("the same address again", url, w.open())
        assertEquals("nothing sent twice", 1, sent.size)
    }

    @Test fun onlyDraftsReadCompletely() {
        val w = web()
        w.finished(draft(order = false), 19)
        assertEquals(0, w.count)
    }

    @Test fun correctedLastPickAndResultStayOneDraft() = runBlocking {
        val w = web()
        w.open()
        w.finished(draft("BO"), 19); w.finished(draft("BO"), 19); w.finished(draft("AMBER"), 19)
        assertEquals(1, w.count)
        assertTrue("still correctable", sent.isEmpty())
        w.newDraft()
        sentAre(1)
        w.finished(draft("AMBER"), 19)
        w.result(draft("AMBER"), true, "2:1")
        sentAre(2)
        assertEquals(2, w.count)
        assertEquals(true, drafts(sent.last()).single().getBoolean("sieg"))
        assertEquals("AMBER", drafts(sent.first()).single().getJSONArray("picks").getString(5))
    }

    @Test fun failsQuietlyAndTriesAgain() = runBlocking {
        val w = web()
        w.finished(draft(), 19); w.newDraft()
        works = false
        assertNull(w.open()); assertFalse(w.on)
        works = true
        assertTrue(w.open() != null); assertTrue(web().on)
    }

    @Test fun offDeletesForEveryAccount() = runBlocking {
        val w = web()
        w.finished(draft(), 19); w.newDraft(); w.open()
        tag = "#8LQ"
        w.finished(draft(map = "snakeprairie"), 19); w.newDraft()
        sentAre(2)
        sent.clear()
        works = false
        assertFalse(w.off()); assertTrue(w.on)
        works = true
        assertTrue(w.off()); assertFalse(w.on)
        assertEquals(setOf("2PP0YLQ", "8LQ"), sent.map { it.getString("tag") }.toSet())
        assertTrue(sent.all { it.getBoolean("weg") })
        w.finished(draft("AMBER"), 19); w.newDraft()
        Thread.sleep(200)
        assertEquals("nothing after that", 2, sent.size)
    }

    @Test fun withoutAnAccountThereIsNoAddress() = runBlocking {
        tag = null
        val w = web()
        w.finished(draft(), 19); w.newDraft()
        assertNull(w.open())
        tag = "#8LQ"
        assertTrue(w.open()!!.endsWith("t=8LQ"))
        assertEquals("8LQ", sent.single().getString("tag"))
    }
}
