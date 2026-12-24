package com.slesdrafts.slengine.vision

import com.slesdrafts.slengine.model.DraftPhase
import com.slesdrafts.slengine.service.MatchHiding
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Plays a recorded draft through the live path, picture by picture, and prints every change. Only with pictures in the
 * folder DRAFT_REPLAY (five per second, at the live capture size); recordings show player names and stay out of the project.
 */
class VideoReplayTest {
    @Test
    fun replay() {
        val dir = System.getenv("DRAFT_REPLAY")?.let(::File)
        assumeTrue(dir?.isDirectory == true)
        TestAssets.loadReferences()
        val analyzer = DraftFrameAnalyzer()
        val tracker = DraftStateTracker()
        val names = MapNameMatcher(TestAssets::renderGameFont)
        val hiding = MatchHiding()
        var last = ""
        var lastMapMs = -9_999L
        val out = StringBuilder()
        dir!!.listFiles()!!.filter { it.name.endsWith(".jpg") }.sortedBy { it.name }.forEachIndexed { n, file ->
            val ms = n * 200L
            val (argb, w, h) = TestAssets.decode(file)
            val frame = ArgbFrameBuffer().also { it.pixels = argb; it.width = w; it.height = h }
            val (picks, bans) = tracker.confirmedExclusions
            val a = analyzer.analyze(frame, picks, bans)
            if (a.isTransientFlash) return@forEachIndexed
            hiding.picture(a.isDraftScreen && tracker.currentMapInfo != null, tracker.isFinished, ms, true)
            var map: MapRecognitionResult? = null
            if (a.isDraftScreen && (tracker.currentMapInfo == null || ms - lastMapMs > 1400L)) {
                lastMapMs = ms
                names.match(a.mapNameText, a.modeColorHint)?.let { map = MapRecognitionResult(it.map, if (it.sure) it.score else .60, it.map.name) }
            }
            val s = tracker.update(a, map)
            val now = "draft=${a.isDraftScreen} hidden=${hiding.hidden} " + (s?.let {
                "${it.mapKey} ${it.phase} fp=${it.firstPick} turn=${it.currentTurnTeam} bans=${it.blueBans}/${it.redBans} picks=${it.bluePicks}/${it.redPicks} hover=${it.hoveringBlue}/${it.hoveringRed}"
            } ?: "finished=${tracker.isFinished} phase=${DraftPhase.NONE}")
            if (now != last) out.append("%6.1f s  %s\n".format(ms / 1000.0, now))
            last = now
        }
        File(dir, "replay.txt").writeText(out.toString())
    }
}
