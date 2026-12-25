package com.slesdrafts.slengine.service

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.view.View
import android.view.WindowManager
import androidx.core.content.res.ResourcesCompat
import com.slesdrafts.slengine.R
import com.slesdrafts.slengine.model.BrawlerCatalog
import com.slesdrafts.slengine.model.DraftPhase
import com.slesdrafts.slengine.model.MarkStyle
import com.slesdrafts.slengine.model.OverlayHudState
import com.slesdrafts.slengine.model.TeamColor
import com.slesdrafts.slengine.model.formatPoints
import com.slesdrafts.slengine.model.pointsOf
import com.slesdrafts.slengine.vision.core.NormRect

/**
 * Marks around the suggested brawlers in the game's own grid. The shape says what is meant, not only the colour:
 * thick frame with a 1 or a banner = best pick, thin frame with its rank = other picks, cross = ban.
 */
enum class GridMark { BEST, OTHER, BAN }

/** [strength]: 0..1, how good the suggestion is next to the best one. [rank]: from 1. [points]: what the best pick gains, as shown in the window. */
data class GridTip(val mark: GridMark, val strength: Float = 1f, val rank: Int = 1, val points: String = "")

/** What to mark now. Only the player's own team: nobody should take a tip for the enemy as their own. */
fun gridTips(s: OverlayHudState): Map<String, GridTip> {
    val snap = s.snapshot ?: return emptyMap()
    val e = s.evaluation?.takeIf { it.mapKey == snap.mapKey }?.without(snap) ?: return emptyMap()
    val out = LinkedHashMap<String, GridTip>()
    if (snap.phase == DraftPhase.BAN) {
        val top = e.bans.firstOrNull()?.score ?: 0.0
        e.bans.take(3).forEachIndexed { i, b ->
            out[BrawlerCatalog.canonicalKey(b.key)] = GridTip(GridMark.BAN, if (top > 0) (b.score / top).toFloat().coerceIn(0f, 1f) else 1f - i * .3f, i + 1)
        }
    } else if (snap.phase == DraftPhase.PICK && snap.currentTurnTeam == TeamColor.BLUE && e.activeTeam == TeamColor.BLUE) {
        val best = e.picks.firstOrNull() ?: return out
        val points = formatPoints(pointsOf(e.picks, best, e.blueWinChance), s.settings.english)
        listOfNotNull(best.key, best.partnerKey).forEach { out[BrawlerCatalog.canonicalKey(it)] = GridTip(GridMark.BEST, points = points) }
        // The points shown in the window: what the alternative costs.
        e.picks.drop(1).take(3).forEachIndexed { i, p ->
            val tip = GridTip(GridMark.OTHER, (1 - (best.winChance - p.winChance) / WEAK).toFloat().coerceIn(0f, 1f), i + 2)
            listOfNotNull(p.key, p.partnerKey).forEach { out.putIfAbsent(BrawlerCatalog.canonicalKey(it), tip) }
        }
    }
    return out
}

/**
 * Do the suggestions held for [snap] belong to the draft in the picture? What is read reaches the suggestions a moment
 * later: until then they are those of the last draft (or of the bans, when the picks begin) and must not be marked.
 */
fun tipsBelong(snap: com.slesdrafts.slengine.model.DraftSnapshot?, mapKey: String?, banPhase: Boolean, pickPhase: Boolean): Boolean =
    snap != null && snap.mapKey == mapKey && (if (banPhase) snap.phase == DraftPhase.BAN else !pickPhase || snap.phase != DraftPhase.BAN)

/** An alternative that costs this much gets the faintest mark. */
private const val WEAK = 0.05

/**
 * Where the marks are while the grid scrolls. A brawler is found in one picture; from then on the mark moves by what
 * [com.slesdrafts.slengine.vision.GridScroll] measures, until the next look corrects it. All in pixels of the recording.
 */
class FollowedMarks {
    private class Place(val cell: NormRect, val scroll: Int, var missed: Int)
    private val places = HashMap<String, Place>()
    val isEmpty get() = places.isEmpty()

    /** [scroll]: of the picture in which [cells] were found. While it [moves], a brawler may be missed once. */
    fun found(cells: Map<String, NormRect>, tips: Set<String>, scroll: Int, moves: Boolean) {
        places.keys.retainAll(tips)
        places.entries.removeAll { (k, p) -> k !in cells && (!moves || ++p.missed > 1) }
        for ((k, r) in cells) places[k] = Place(r, scroll, 0)
    }

    /** The places now. Marks outside of [area] or under our window are left out until they come back. */
    fun at(scroll: Int, lead: Double, height: Int, area: NormRect, covered: List<NormRect>): Map<String, NormRect> =
        places.mapValues { (_, p) -> p.cell.copy(y = p.cell.y + (scroll - p.scroll + lead) / height) }.filterValues { r ->
            r.y >= area.y && r.y + r.height * .5 <= 1 && covered.none { it.x < r.x + r.width && r.x < it.x + it.width && it.y < r.y + r.height && r.y < it.y + it.height }
        }

    fun clear() = places.clear()
}

/** Everything that is drawn over the grid, in pixels of the screen. [grid]: what is darkened around the marks, null = nothing. */
data class MarkScene(val marks: List<Pair<GridTip, RectF>>, val style: MarkStyle, val grid: RectF?)

/**
 * The marks and the darkened rest in one layer over the grid. Android 12+ adds up the windows of an app that lie over each
 * other and then keeps touches from the game, so they cannot be windows of their own. The layer leaves out our floating
 * window and is made of several pieces for that. Touches always go to the game. Main thread only.
 */
class GridMarks(private val context: Context, private val wm: WindowManager, private val alpha: Float) {
    private class Piece(val view: SceneView, val lp: WindowManager.LayoutParams)
    private val pieces = ArrayList<Piece>()

    /** [area]: the grid, [covered]: our floating window. False if Android did not let the layer in. */
    fun show(scene: MarkScene, area: Rect, covered: List<Rect>, base: WindowManager.LayoutParams): Boolean {
        val free = freeParts(area, covered)
        while (pieces.size > free.size) pieces.removeAt(pieces.size - 1).let { p -> runCatching { wm.removeView(p.view) } }
        free.forEachIndexed { i, r ->
            val old = pieces.getOrNull(i)
            if (old == null) {
                val lp = WindowManager.LayoutParams().also { it.copyFrom(base) }
                // Android 12+ lets touches through a window of another app only if it is translucent enough.
                lp.flags = base.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                lp.alpha = alpha
                // Android would let the window glide to every new place.
                if (Build.VERSION.SDK_INT >= 34) lp.setCanPlayMoveAnimation(false)
                else runCatching { WindowManager.LayoutParams::class.java.getField("privateFlags").let { it.setInt(lp, it.getInt(lp) or 0x40) } }
                lp.x = r.left; lp.y = r.top; lp.width = r.width(); lp.height = r.height()
                val v = SceneView(context).also { it.left0 = r.left; it.top0 = r.top; it.scene = scene }
                if (runCatching { wm.addView(v, lp) }.isFailure) return false
                pieces += Piece(v, lp)
                return@forEachIndexed
            }
            old.view.left0 = r.left; old.view.top0 = r.top
            old.view.scene = scene
            val lp = old.lp
            if (lp.x == r.left && lp.y == r.top && lp.width == r.width() && lp.height == r.height()) return@forEachIndexed
            lp.x = r.left; lp.y = r.top; lp.width = r.width(); lp.height = r.height()
            old.view.invalidate()
            runCatching { wm.updateViewLayout(old.view, lp) }
        }
        return pieces.isNotEmpty()
    }

    fun clear() {
        pieces.forEach { p -> p.view.scene = null; runCatching { wm.removeView(p.view) } }
        pieces.clear()
    }

    @SuppressLint("ViewConstructor")
    private class SceneView(context: Context) : View(context) {
        var left0 = 0
        var top0 = 0
        var scene: MarkScene? = null
            set(v) { if (field != v) { field = v; invalidate() } }
        private val painter = MarkPainter(context)

        init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

        override fun onDraw(c: Canvas) {
            val s = scene ?: return
            c.translate(-left0.toFloat(), -top0.toFloat())
            painter.draw(c, s)
        }
    }

    companion object {
        /** How much of the light the layer takes from the rest of the grid, before its own transparency. */
        const val DIM = 0.85f

        /** What is left of [area] without [covered], as rectangles that do not touch each other's places. */
        fun freeParts(area: Rect, covered: List<Rect>): List<Rect> {
            var parts = listOf(area)
            for (c in covered) parts = parts.flatMap { r ->
                if (c.left >= r.right || c.right <= r.left || c.top >= r.bottom || c.bottom <= r.top) return@flatMap listOf(r)
                val t = maxOf(r.top, c.top)
                val b = minOf(r.bottom, c.bottom)
                listOf(Rect(r.left, r.top, r.right, t), Rect(r.left, b, r.right, r.bottom), Rect(r.left, t, minOf(c.left, r.right), b), Rect(maxOf(c.right, r.left), t, r.right, b))
            }.filter { it.width() >= 8 && it.height() >= 8 }
            return parts
        }
    }
}

/** Draws a [MarkScene]. Every size in shares of the cell, so it looks the same on every screen. */
class MarkPainter(context: Context) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = runCatching { ResourcesCompat.getFont(context, R.font.inter_800) }.getOrNull() ?: Typeface.DEFAULT_BOLD
        textSkewX = -.2f
        textAlign = Paint.Align.CENTER
        color = INK
    }
    private var u = 1f

    fun draw(c: Canvas, s: MarkScene) {
        s.grid?.let { g ->
            path.reset(); path.fillType = Path.FillType.EVEN_ODD
            path.addRect(g, Path.Direction.CW)
            for ((_, r) in s.marks) { val e = 2 * r.width() / CELL; path.addRoundRect(r.left - e, r.top - e, r.right + e, r.bottom + e, 4 * e, 4 * e, Path.Direction.CW) }
            p.style = Paint.Style.FILL; p.color = SHADE and 0xFFFFFF or ((GridMarks.DIM * 255).toInt() shl 24)
            c.drawPath(path, p)
        }
        // The best one last: where two marks touch, it lies on top.
        for ((tip, r) in s.marks.sortedByDescending { it.first.rank }) mark(c, tip, r, s.style)
    }

    private fun mark(c: Canvas, tip: GridTip, r: RectF, style: MarkStyle) {
        u = r.width() / CELL
        val t = tip.strength
        when (tip.mark) {
            GridMark.BEST -> if (style == MarkStyle.RANK) { frame(c, r, 14f, 14f, LIME); corner(c, r, 56f, "1", LIME) } else {
                frame(c, r, 15f, 15f, LIME)
                val (x, y) = banner(c, r, 34f, LIME)
                tick(c, x - 46 * u, y, 12 * u)
                label(c, tip.points, x + 16 * u, y, 31f, 84f)
            }
            GridMark.OTHER -> if (style == MarkStyle.RANK) { frame(c, r, 3 + 3 * t, 4 + 3 * t, PAPER); corner(c, r, 34 + 8 * t, "${tip.rank}", PAPER) }
                else { frame(c, r, 2f, 3f, TURQUOISE); corner(c, r, 34f, "${tip.rank}", TURQUOISE) }
            GridMark.BAN -> {
                frame(c, r, 8 + 5 * t, 8 + 6 * t, ORANGE)
                if (style == MarkStyle.RANK) {
                    val s = (38 + 14 * t) * u
                    val x = r.right + 12 * u - s
                    val y = r.bottom + 12 * u - s
                    shape(c, ORANGE, x, y + s / 4, x + s / 4, y, x + s, y, x + s, y + s, x, y + s)
                    cross(c, x + s / 2, y + s / 2, s * .24f, s * .17f)
                } else {
                    val (x, y) = banner(c, r, 26 + 8 * t, ORANGE)
                    cross(c, x - 40 * u, y, 9 * u, 7 * u)
                    label(c, "BAN", x + 16 * u, y, 22 + 6 * t, 84f)
                }
            }
        }
    }

    /** [out]: how far it goes over the edge of the cell, [line]: how thick it is. */
    private fun frame(c: Canvas, r: RectF, out: Float, line: Float, color: Int) {
        fun ring(o: Float, l: Float, col: Int) {
            val m = (o - l / 2) * u
            p.style = Paint.Style.STROKE; p.strokeWidth = l * u; p.color = col
            c.drawRoundRect(r.left - m, r.top - m, r.right + m, r.bottom + m, (8 + o / 2) * u, (8 + o / 2) * u, p)
        }
        ring(out + 3, line + 6, INK); ring(out, line, color)
    }

    private fun shape(c: Canvas, color: Int, vararg xy: Float) {
        path.reset(); path.fillType = Path.FillType.WINDING
        for (i in xy.indices step 2) if (i == 0) path.moveTo(xy[0], xy[1]) else path.lineTo(xy[i], xy[i + 1])
        path.close()
        p.style = Paint.Style.STROKE; p.strokeJoin = Paint.Join.ROUND; p.strokeWidth = 6 * u; p.color = INK; c.drawPath(path, p)
        p.style = Paint.Style.FILL; p.color = color; c.drawPath(path, p)
    }

    /** A plate over the bottom edge; returns its middle. */
    private fun banner(c: Canvas, r: RectF, height: Float, color: Int): Pair<Float, Float> {
        val h = height * u
        val y = r.bottom + 12 * u - h
        val x0 = r.left - 10 * u
        val x1 = r.right + 10 * u
        shape(c, color, x0 + 7 * u, y, x1, y, x1 - 7 * u, y + h, x0, y + h)
        return (x0 + x1) / 2 to y + h / 2
    }

    /** The rank at the bottom left. */
    private fun corner(c: Canvas, r: RectF, size: Float, s: String, color: Int) {
        val a = size * u
        val x = r.left - 12 * u
        val y = r.bottom + 12 * u
        shape(c, color, x, y - a, x + a * .8f, y - a, x + a, y - a * .8f, x + a, y, x, y)
        label(c, s, x + a / 2 - u, y - a / 2, size * .8f, size)
    }

    private fun label(c: Canvas, s: String, x: Float, y: Float, size: Float, room: Float) {
        text.textSize = size * u
        val w = text.measureText(s)
        if (w > room * u) text.textSize *= room * u / w
        c.drawText(s, x, y - (text.ascent() + text.descent()) / 2, text)
    }

    private fun line(width: Float) { p.style = Paint.Style.STROKE; p.strokeCap = Paint.Cap.BUTT; p.strokeJoin = Paint.Join.MITER; p.strokeWidth = width; p.color = INK }

    private fun cross(c: Canvas, x: Float, y: Float, q: Float, width: Float) {
        line(width)
        c.drawLine(x - q, y - q, x + q, y + q, p); c.drawLine(x - q, y + q, x + q, y - q, p)
    }

    private fun tick(c: Canvas, x: Float, y: Float, q: Float) {
        line(q * .62f)
        path.reset(); path.moveTo(x - q, y); path.lineTo(x - q * .25f, y + q * .7f); path.lineTo(x + q, y - q * .75f)
        c.drawPath(path, p)
    }

    private companion object {
        /** Width of a cell in the units above. */
        const val CELL = 152f
        const val INK = 0xFF0C0C0E.toInt()
        const val SHADE = 0xFF08080C.toInt()
        const val PAPER = 0xFFFFFFFF.toInt()
        const val LIME = 0xFFC6FF1A.toInt()
        const val TURQUOISE = 0xFF00F0D7.toInt()
        const val ORANGE = 0xFFFF5A1F.toInt()
    }
}
