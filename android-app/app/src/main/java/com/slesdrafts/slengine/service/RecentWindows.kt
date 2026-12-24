package com.slesdrafts.slengine.service

import com.slesdrafts.slengine.vision.core.NormRect
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * The places our window had a moment ago. On a slow phone the recording lags behind: its picture still shows the
 * window at the old place, over a checkmark for example, and a locked pick then looked like one that was taken back.
 */
class RecentWindows {
    /** [start]: where the place began, [rects]: everything the window covered since then. */
    private class Place(val start: List<NormRect>, var rects: List<NormRect>, var until: Long)
    private val past = ArrayDeque<Place>()

    /** The window left [rects] at [now]. Small steps of a drag count as one place. */
    @Synchronized fun left(rects: List<NormRect>, now: Long) {
        val at = rects.firstOrNull() ?: return
        val last = past.lastOrNull()
        if (last != null && last.start.size == rects.size && near(last.start[0], at)) {
            // Up to STEP is as wide as a checkmark: remember all of it, not only the first step.
            last.rects = last.rects.zip(rects, ::union)
            last.until = now
            return
        }
        past.addLast(Place(rects, rects, now))
        while (past.size > MAX) past.removeFirst()
    }

    /** All places that may still be in a picture that arrives at [now], the present one first. */
    @Synchronized fun with(present: List<NormRect>, now: Long): List<NormRect> {
        past.removeAll { now - it.until > KEEP_MS }
        return present + past.flatMap { it.rects }
    }

    private fun union(a: NormRect, b: NormRect): NormRect {
        val x = min(a.x, b.x)
        val y = min(a.y, b.y)
        return NormRect(x, y, max(a.x + a.width, b.x + b.width) - x, max(a.y + a.height, b.y + b.height) - y)
    }

    private fun near(a: NormRect, b: NormRect) =
        abs(a.x - b.x) < STEP && abs(a.y - b.y) < STEP && abs(a.width - b.width) < STEP && abs(a.height - b.height) < STEP

    private companion object {
        const val KEEP_MS = 1_200L
        const val STEP = 0.03
        const val MAX = 16
    }
}
