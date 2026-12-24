package com.slesdrafts.slengine.service

import com.slesdrafts.slengine.vision.core.NormRect
import kotlin.math.abs

/**
 * The places our window had a moment ago. On a slow phone the recording lags behind: its picture still shows the
 * window at the old place, over a checkmark for example, and a locked pick then looked like one that was taken back.
 */
class RecentWindows {
    private class Place(val rects: List<NormRect>, var until: Long)
    private val past = ArrayDeque<Place>()

    /** The window left [rects] at [now]. Small steps of a drag count as one place. */
    @Synchronized fun left(rects: List<NormRect>, now: Long) {
        val at = rects.firstOrNull() ?: return
        val last = past.lastOrNull()
        if (last != null && near(last.rects[0], at)) { last.until = now; return }
        past.addLast(Place(rects, now))
        while (past.size > MAX) past.removeFirst()
    }

    /** All places that may still be in a picture that arrives at [now], the present one first. */
    @Synchronized fun with(present: List<NormRect>, now: Long): List<NormRect> {
        past.removeAll { now - it.until > KEEP_MS }
        return present + past.flatMap { it.rects }
    }

    private fun near(a: NormRect, b: NormRect) =
        abs(a.x - b.x) < STEP && abs(a.y - b.y) < STEP && abs(a.width - b.width) < STEP && abs(a.height - b.height) < STEP

    private companion object {
        const val KEEP_MS = 1_200L
        const val STEP = 0.03
        const val MAX = 16
    }
}
