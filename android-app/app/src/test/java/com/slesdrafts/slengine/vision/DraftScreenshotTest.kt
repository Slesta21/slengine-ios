package com.slesdrafts.slengine.vision

import com.slesdrafts.slengine.model.DraftMapInfo
import com.slesdrafts.slengine.model.DraftPhase
import com.slesdrafts.slengine.model.MapCatalog
import com.slesdrafts.slengine.model.TeamColor
import com.slesdrafts.slengine.util.MiniJson
import com.slesdrafts.slengine.util.jsonArray
import com.slesdrafts.slengine.util.jsonObject
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Runs every `*.expected.json` in `screens` through FrameExtractor → DraftFrameAnalyzer → DraftStateTracker
 * and compares layout, phase, mode color, first pick, turn, picks and bans.
 * A slot listed in `tolerateUnrecognized` may come back empty, but never as a wrong brawler.
 */
class DraftScreenshotTest {

    private class Expected(val file: File, val json: Map<String, Any?>) {
        fun str(k: String) = json[k] as? String
        fun keys(k: String): List<String?> = json[k].jsonArray()?.map { it as? String } ?: emptyList()
        val tolerated: Set<String> = json["tolerateUnrecognized"].jsonArray()?.map { it as String }?.toSet() ?: emptySet()
    }

    private fun allExpected(): List<Expected> {
        val files = TestAssets.screensDir.listFiles { f -> f.name.endsWith(".expected.json") }?.sortedBy { it.name }.orEmpty()
        assertTrue("no screenshots in ${TestAssets.screensDir}", files.isNotEmpty())
        return files.map { Expected(it, MiniJson.parse(it.readText()).jsonObject()!!) }
    }

    private fun team(raw: String?) = when (raw) {
        "blau" -> TeamColor.BLUE
        "rot" -> TeamColor.RED
        else -> null
    }

    /** Screenshot resolution (iOS screenshot path). */
    @Test
    fun analyzerMatchesExpectedScreens() = checkScreens(FrameExtractor.SCREENSHOT_MAX_WIDTH)

    /** Same screens at the live analysis size (longest edge 960 px, like the capture service). */
    @Test
    fun analyzerMatchesExpectedScreensAtLiveSize() = checkScreens(FrameExtractor.LIVE_MAX_LONG_SIDE)

    private fun checkScreens(maxWidth: Int) {
        val problems = ArrayList<String>()
        for (e in allExpected()) {
            val name = e.file.name + " @" + maxWidth
            val r = DraftFrameAnalyzer(TestAssets.matcher).analyze(TestAssets.frame(e.str("image")!!, maxWidth))
            println("$name → ${r.diagnosticSummary}")
            if (!r.isDraftScreen) { problems += "$name: no draft screen (${r.diagnosticSummary})"; continue }
            e.str("layout")?.let { if (!r.diagnosticSummary.startsWith("$it ")) problems += "$name: layout ${r.diagnosticSummary}" }
            when (e.str("phase")) {
                "ban" -> if (!r.isBanPhase) problems += "$name: expected ban phase"
                "pick" -> if (!r.isPickPhase) problems += "$name: expected pick phase"
            }
            e.str("mode")?.let { if (r.modeColorHint != it) problems += "$name: mode ${r.modeColorHint} != $it" }
            team(e.str("firstPick"))?.let { if (r.detectedFirstPick != it) problems += "$name: firstPick ${r.detectedFirstPick} != $it" }
            team(e.str("turn"))?.let { if (r.detectedTurnTeam != it) problems += "$name: turn ${r.detectedTurnTeam} != $it" }

            fun check(label: String, expected: List<String?>, got: List<String?>, lockedOnly: List<Boolean>) {
                for (i in expected.indices) {
                    val id = "$label[$i]"
                    val want = expected[i]
                    val have = got.getOrNull(i)
                    when {
                        want == have -> if (want != null && !lockedOnly[i]) problems += "$name: $id $want not locked"
                        have == null && id in e.tolerated -> println("  $id tolerated: unrecognized (expected $want)")
                        else -> problems += "$name: $id = $have, expected $want"
                    }
                }
            }
            if (r.isPickPhase) {
                check("bluePicks", e.keys("bluePicks"), r.picks.take(3).map { if (it.isLocked) it.matchedKey else null }, r.picks.take(3).map { it.isLocked })
                check("redPicks", e.keys("redPicks"), r.picks.takeLast(3).map { if (it.isLocked) it.matchedKey else null }, r.picks.takeLast(3).map { it.isLocked })
            }
            check("blueBans", e.keys("blueBans"), r.bans.take(3).map { if (it.isLocked) it.matchedKey else null }, r.bans.take(3).map { it.isLocked })
            check("redBans", e.keys("redBans"), r.bans.takeLast(3).map { if (it.isLocked) it.matchedKey else null }, r.bans.takeLast(3).map { it.isLocked })
        }
        if (problems.isNotEmpty()) fail(problems.joinToString("\n"))
    }

    @Test
    fun trackerBuildsSnapshotFromScreenshot() {
        for (e in allExpected()) {
            val frame = TestAssets.frame(e.str("image")!!)
            val map: DraftMapInfo = MapCatalog.map(e.str("map")!!) ?: error("unknown map ${e.str("map")}")
            val snap = DraftStateTracker().update(
                DraftFrameAnalyzer(TestAssets.matcher).analyze(frame),
                MapRecognitionResult(map, 1.0, map.name),
                immediate = true,
            )
            assertNotNull(snap)
            snap!!
            assertEquals(map.key, snap.mapKey)
            assertEquals(e.str("mode"), snap.modeKey)
            if (e.str("phase") == "pick") assertEquals(DraftPhase.PICK, snap.phase)
            team(e.str("firstPick"))?.let { assertEquals(it, snap.firstPick) }
            team(e.str("turn"))?.let { assertEquals(it, snap.currentTurnTeam) }
            assertEquals(e.keys("bluePicks").filterNotNull(), snap.bluePicks)
            assertEquals(e.keys("redPicks").filterNotNull(), snap.redPicks)
            val wantBlueBans = e.keys("blueBans").filterIndexed { i, k -> k != null && "blueBans[$i]" !in e.tolerated }
            val wantRedBans = e.keys("redBans").filterIndexed { i, k -> k != null && "redBans[$i]" !in e.tolerated }
            assertTrue("blue bans ${snap.blueBans}", snap.blueBans.containsAll(wantBlueBans))
            assertTrue("red bans ${snap.redBans}", snap.redBans.containsAll(wantRedBans))
        }
    }

    @Test
    fun liveModeLocksAfterRepeatedFrames() {
        val e = allExpected().first { it.str("phase") == "pick" }
        val frame = TestAssets.frame(e.str("image")!!)
        val analyzer = DraftFrameAnalyzer(TestAssets.matcher)
        val tracker = DraftStateTracker()
        val map = MapCatalog.map(e.str("map")!!)!!
        // First live frame: nothing is locked yet (≥ 2 confirming frames needed).
        val first = tracker.update(analyzer.analyze(frame), MapRecognitionResult(map, 0.9, map.name))
        assertEquals(emptyList<String>(), first!!.bluePicks)
        var snap = first
        repeat(3) {
            val (picks, bans) = tracker.confirmedExclusions
            snap = tracker.update(analyzer.analyze(frame, lockedPicksBySlot = picks, lockedBanKeys = bans), MapRecognitionResult(map, 0.9, map.name))
        }
        assertEquals(e.keys("bluePicks").filterNotNull(), snap!!.bluePicks)
        assertEquals(e.keys("redPicks").filterNotNull(), snap!!.redPicks)
        assertEquals(TeamColor.RED, snap!!.currentTurnTeam)
        assertTrue(!snap!!.isDoublePickTurn) // pick 6 is single
    }

    @Test
    fun nonDraftFramesAreIgnored() {
        val black = RgbaFrame().apply { copyFromArgb(IntArray(1000 * 698) { 0xFF000000.toInt() }, 1000, 698) }
        val r = DraftFrameAnalyzer(TestAssets.matcher).analyze(black)
        assertTrue(!r.isDraftScreen)
        val white = RgbaFrame().apply { copyFromArgb(IntArray(1000 * 698) { -1 }, 1000, 698) }
        val w = DraftFrameAnalyzer(TestAssets.matcher).analyze(white)
        assertTrue("white frame is a flash", w.isTransientFlash)
    }
}
