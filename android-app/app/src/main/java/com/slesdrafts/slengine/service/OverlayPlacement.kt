package com.slesdrafts.slengine.service

import com.slesdrafts.slengine.vision.DraftStateTracker
import com.slesdrafts.slengine.vision.core.DraftAreas
import com.slesdrafts.slengine.vision.core.NormRect
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** What the floating window tells the player about a place that cannot be read. */
data class HudNotice(val kind: Kind, val count: Int = 1, /** The draft is known to be incomplete: suggestions would be wrong. */ val blocking: Boolean = false) {
    enum class Kind { PICK, BAN, MAP, UNREADABLE }

    val canMove: Boolean get() = kind != Kind.UNREADABLE
}

/** Where the floating window lies relative to the draft (all rects 0…1 of the screen). Pure Kotlin, unit tested. */
object OverlayPlacement {
    /** Same bar as the recognition: a place more than a quarter covered is not read. */
    private const val COVERED = 0.25

    private fun overlap(a: NormRect, b: NormRect): Double {
        val x = min(a.x + a.width, b.x + b.width) - max(a.x, b.x)
        val y = min(a.y + a.height, b.y + b.height) - max(a.y, b.y)
        return if (x <= 0 || y <= 0) 0.0 else x * y
    }

    private fun covers(windows: List<NormRect>, area: NormRect) = windows.sumOf { overlap(it, area) } > COVERED * area.width * area.height

    /** The most important covered place that still has to be read, or null. */
    fun notice(window: NormRect, areas: DraftAreas, open: DraftStateTracker.Open) = notice(listOf(window), areas, open)

    fun notice(window: List<NormRect>, areas: DraftAreas, open: DraftStateTracker.Open): HudNotice? {
        if (open.map && covers(window, areas.map)) return HudNotice(HudNotice.Kind.MAP)
        val picks = open.picks.count { i -> areas.picks[i].any { covers(window, it) } }
        if (picks > 0) return HudNotice(HudNotice.Kind.PICK, picks)
        val bans = open.bans.count { covers(window, areas.bans[it]) }
        return if (bans > 0) HudNotice(HudNotice.Kind.BAN, bans) else null
    }

    private fun union(r: List<NormRect>): NormRect {
        val x = r.minOf { it.x }
        val y = r.minOf { it.y }
        return NormRect(x, y, r.maxOf { it.x + it.width } - x, r.maxOf { it.y + it.height } - y)
    }

    /**
     * Nearest place for a window of [w]×[h] that touches no pick, ban or the map name; null if there is none.
     * [marginX]/[marginY] keep it off the screen edges.
     */
    fun free(x: Double, y: Double, w: Double, h: Double, areas: DraftAreas, marginX: Double, marginY: Double): Pair<Double, Double>? {
        val maxX = 1 - w - marginX
        val maxY = 1 - h - marginY
        if (maxX < marginX || maxY < marginY) return null
        val keep = areas.picks.map(::union) + areas.bans + areas.map
        var best: Pair<Double, Double>? = null
        var bestD = Double.MAX_VALUE
        val steps = 60
        for (i in 0..steps) for (j in 0..steps) {
            val cx = marginX + (maxX - marginX) * i / steps
            val cy = marginY + (maxY - marginY) * j / steps
            val d = hypot(cx - x, cy - y)
            if (d >= bestD) continue
            val r = NormRect(cx, cy, w, h)
            if (keep.any { overlap(r, it) > 0 }) continue
            bestD = d
            best = cx to cy
        }
        return best
    }
}
