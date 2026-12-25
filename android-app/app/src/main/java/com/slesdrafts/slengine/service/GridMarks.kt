package com.slesdrafts.slengine.service

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import android.view.WindowManager
import com.slesdrafts.slengine.model.BrawlerCatalog
import com.slesdrafts.slengine.model.DraftPhase
import com.slesdrafts.slengine.model.OverlayHudState
import com.slesdrafts.slengine.model.TeamColor
import com.slesdrafts.slengine.vision.core.NormRect
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Marks around the suggested brawlers in the game's own grid. The shape says what is meant, not only the colour:
 * full frame = best pick, corners = other picks, frame with a cross = ban. No colour of a rarity.
 */
enum class GridMark { BEST, OTHER, BAN }

/** What to mark now. Only the player's own team: nobody should take a tip for the enemy as their own. */
fun gridTips(s: OverlayHudState): Map<String, GridMark> {
    val snap = s.snapshot ?: return emptyMap()
    val e = s.evaluation?.takeIf { it.mapKey == snap.mapKey }?.without(snap) ?: return emptyMap()
    val out = LinkedHashMap<String, GridMark>()
    if (snap.phase == DraftPhase.BAN) e.bans.take(3).forEach { out[BrawlerCatalog.canonicalKey(it.key)] = GridMark.BAN }
    else if (snap.phase == DraftPhase.PICK && snap.currentTurnTeam == TeamColor.BLUE && e.activeTeam == TeamColor.BLUE) {
        e.picks.firstOrNull()?.let { p -> listOfNotNull(p.key, p.partnerKey).forEach { out[BrawlerCatalog.canonicalKey(it)] = GridMark.BEST } }
        e.picks.drop(1).take(3).forEach { p -> listOfNotNull(p.key, p.partnerKey).forEach { out.putIfAbsent(BrawlerCatalog.canonicalKey(it), GridMark.OTHER) } }
    }
    return out
}

/** A mark shows once its place is the same in two pictures, and goes at once when the grid moves. */
class SteadyMarks {
    private var last = emptyMap<String, NormRect>()

    fun next(found: Map<String, NormRect>): Map<String, NormRect> {
        val out = found.filter { (k, r) -> last[k]?.let { near(it, r) } == true }
        last = found
        return out
    }

    fun clear() { last = emptyMap() }

    private fun near(a: NormRect, b: NormRect) = abs(a.x - b.x) < b.width * 0.06 && abs(a.y - b.y) < b.height * 0.08
}

/** One small window per mark. Touches always go to the game. Main thread only. */
class GridMarks(private val context: Context, private val wm: WindowManager, private val alpha: Float) {
    private class Shown(val view: MarkView, val lp: WindowManager.LayoutParams)
    private val shown = HashMap<String, Shown>()

    fun show(marks: Map<String, Pair<GridMark, NormRect>>, base: WindowManager.LayoutParams, screenW: Int, screenH: Int) {
        (shown.keys - marks.keys).toList().forEach { k -> shown.remove(k)?.let { runCatching { wm.removeView(it.view) } } }
        for ((k, m) in marks) {
            val (kind, r) = m
            val pad = (r.width * screenW * PAD).roundToInt()
            val x = (r.x * screenW).roundToInt() - pad
            val y = (r.y * screenH).roundToInt() - pad
            val w = (r.width * screenW).roundToInt() + pad * 2
            val h = (r.height * screenH).roundToInt() + pad * 2
            val old = shown[k]
            if (old == null) {
                val lp = WindowManager.LayoutParams().also { it.copyFrom(base) }
                // Android 12+ lets touches through a window of another app only if it is translucent enough.
                lp.flags = base.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                lp.alpha = alpha
                lp.x = x; lp.y = y; lp.width = w; lp.height = h
                val v = MarkView(context, kind)
                if (runCatching { wm.addView(v, lp) }.isSuccess) shown[k] = Shown(v, lp)
                continue
            }
            old.view.kind = kind
            val lp = old.lp
            if (abs(lp.x - x) <= 2 && abs(lp.y - y) <= 2 && abs(lp.width - w) <= 3) continue
            lp.x = x; lp.y = y; lp.width = w; lp.height = h
            runCatching { wm.updateViewLayout(old.view, lp) }
        }
    }

    fun clear() {
        shown.values.forEach { runCatching { wm.removeView(it.view) } }
        shown.clear()
    }

    private companion object { const val PAD = 0.07f }

    @SuppressLint("ViewConstructor")
    class MarkView(context: Context, kind: GridMark) : View(context) {
        var kind = kind
            set(v) { if (field != v) { field = v; invalidate() } }
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val path = Path()

        init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

        override fun onDraw(c: Canvas) = drawMark(c, kind, width.toFloat(), height.toFloat())

        fun drawMark(c: Canvas, kind: GridMark, w: Float, h: Float) {
            // Everything in shares of the cell, so it looks the same on every screen.
            val cell = w / (1f + 2 * PAD)
            val u = cell / 183f
            val m = cell * PAD
            fun frame(out: Float, line: Float, color: Int) {
                val i = m - (out - line / 2) * u
                p.style = Paint.Style.STROKE; p.strokeWidth = line * u; p.color = color; p.strokeCap = Paint.Cap.BUTT; p.strokeJoin = Paint.Join.MITER
                c.drawRoundRect(RectF(i, i, w - i, h - i), 10 * u, 10 * u, p)
            }
            fun corners(out: Float, line: Float, len: Float, color: Int) {
                val i = m - (out - line / 2) * u
                val l = len * u
                p.style = Paint.Style.STROKE; p.strokeWidth = line * u; p.color = color; p.strokeCap = Paint.Cap.SQUARE; p.strokeJoin = Paint.Join.MITER
                path.reset()
                for ((x, sx) in listOf(i to 1f, w - i to -1f)) for ((y, sy) in listOf(i to 1f, h - i to -1f)) {
                    path.moveTo(x + sx * l, y); path.lineTo(x, y); path.lineTo(x, y + sy * l)
                }
                c.drawPath(path, p)
            }
            when (kind) {
                GridMark.BEST -> { frame(10f, 16f, INK); frame(8f, 10f, WHITE) }
                GridMark.OTHER -> { corners(9f, 13f, 38f, INK); corners(7f, 8f, 38f, TURQUOISE) }
                GridMark.BAN -> {
                    frame(9f, 13f, INK); frame(7f, 8f, ORANGE)
                    // At the bottom right: the face to the left of it has to stay readable for the next picture.
                    val x = w - m - 24 * u
                    val y = h - m - 22 * u
                    p.style = Paint.Style.FILL; p.color = INK; c.drawCircle(x, y, 23 * u, p)
                    p.color = ORANGE; c.drawCircle(x, y, 19 * u, p)
                    p.style = Paint.Style.STROKE; p.color = INK; p.strokeWidth = 5.5f * u; p.strokeCap = Paint.Cap.ROUND
                    val q = 8 * u
                    c.drawLine(x - q, y - q, x + q, y + q, p); c.drawLine(x - q, y + q, x + q, y - q, p)
                }
            }
        }

        private companion object {
            const val INK = 0xFF0C0C0E.toInt()
            const val WHITE = 0xFFFFFFFF.toInt()
            const val TURQUOISE = 0xFF00F0D7.toInt()
            const val ORANGE = 0xFFFF7A00.toInt()
        }
    }
}
