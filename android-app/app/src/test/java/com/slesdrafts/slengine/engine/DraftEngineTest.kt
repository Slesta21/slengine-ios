package com.slesdrafts.slengine.engine

import com.slesdrafts.slengine.model.DraftPhase
import com.slesdrafts.slengine.model.DraftSnapshot
import com.slesdrafts.slengine.model.OverlayStyle
import com.slesdrafts.slengine.model.SlengineSettings
import com.slesdrafts.slengine.model.TeamColor
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class DraftEngineTest {
    private val empty = DraftSnapshot("M", "Map", "Mode", DraftPhase.PICK, TeamColor.BLUE, emptyList(), emptyList(), emptyList())

    @Test fun oneTurnCannotBePlayedTwiceOrOverfilled() {
        val first = DraftEditor.place(empty, "PIPER", false)
        assertSame(first, DraftEditor.place(first, "Piper", false))
        assertSame(first, DraftEditor.place(first, "GRAY", false, "GRAY"))
        assertSame(empty, DraftEditor.place(empty, "GRAY", false, "COLT"))
        val pair = DraftEditor.place(first, "GRAY", false, "COLT")
        assertEquals(listOf("GRAY", "COLT"), pair.redPicks)
        assertSame(pair, DraftEditor.edit(pair, TeamColor.RED, 0, false, "PIPER"))
        assertEquals(first, DraftEditor.undo(DraftEditor.undo(pair)))
    }

    @Test fun editsKeepBanListsAndPhaseTogether() {
        var d = empty.copy(phase = DraftPhase.BAN)
        for (key in listOf("COLT", "MANDY", "LOU", "ASH", "MAX")) d = DraftEditor.place(d, key, true)
        val full = DraftEditor.edit(d, TeamColor.RED, 5, true, "GRAY")
        assertEquals(DraftPhase.PICK, full.phase)
        assertEquals(full.bans, full.blueBans + full.redBans)
        assertSame(full, DraftEditor.place(full, "ASH", false))
        assertEquals(d, DraftEditor.undo(full))
    }

    @Test fun onlyInputChangesInvalidateTheAnswer() {
        val settings = SlengineSettings(onlyFavorites = true)
        fun key(s: SlengineSettings = settings, draft: DraftSnapshot = empty, favorites: Set<String> = setOf("PIPER")) =
            EvaluationKey.of(draft, s, emptySet(), favorites)
        assertEquals(key(), key(settings.copy(glass = 25, overlayStyle = OverlayStyle.INSEL, markGrid = true)))
        assertEquals(key(), key(draft = empty.copy(hoveringBlue = "GRAY")))
        assertNotEquals(key(), key(favorites = setOf("COLT")))
        assertNotEquals(key(), key(settings.withLanguage("it")))
        assertNotEquals(key(), key(draft = empty.copy(phase = DraftPhase.BAN)))
        val enemy = empty.copy(firstPick = TeamColor.RED)
        assertEquals(key(draft = enemy), key(draft = enemy, favorites = setOf("COLT")))
    }

    @Test fun aGradeAndALiveRequestShareOneSuccessfulResponse() = runBlocking {
        var now = 0L
        val cache = DraftResponses { now }
        var loads = 0
        val ready = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val first = async { cache.get("board") { loads++; ready.complete(Unit); release.await(); "first" } }
        ready.await()
        val second = async { cache.get("board") { loads++; "second" } }
        assertEquals("another", cache.get("other") { "another" })
        release.complete(Unit)
        assertEquals(first.await(), second.await())
        assertEquals(1, loads)
        now += 300_000_000_000L
        assertTrue(runCatching { cache.get("board") { error("offline") } }.isFailure)
        assertEquals("online", cache.get("board") { "online" })
    }
}
