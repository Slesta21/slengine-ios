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
import android.os.SystemClock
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
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt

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
        val points = formatPoints(pointsOf(best, e.blueWinChance), s.settings.english)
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
 * Where the brawlers are while the grid scrolls. A brawler is found in one picture; from then on the place moves by what
 * [com.slesdrafts.slengine.vision.GridScroll] measures, until the next look corrects it. A place that scrolls out of sight
 * or is not suggested now is remembered: the mark is there again at once. All in pixels of the recording.
 */
class FollowedMarks {
    private class Place(val cell: NormRect, val scroll: Int, var missed: Int)
    private val places = HashMap<String, Place>()

    /** [scroll]: of the picture in which [cells] were found. A brawler that was [asked] for and should be [inSight] may be missed once. */
    fun found(cells: Map<String, NormRect>, asked: Set<String>, scroll: Int, height: Int, area: NormRect, covered: List<NormRect>) {
        val inSight = at(scroll, 0.0, height, area, covered)
        for (k in asked) if (k !in cells && k in inSight) places[k]?.let { if (++it.missed > 1) places.remove(k) }
        for ((k, r) in cells) places[k] = Place(r, scroll, 0)
    }

    /** The places now. Those outside of [area] or under our window are left out until they come back. */
    fun at(scroll: Int, lead: Double, height: Int, area: NormRect, covered: List<NormRect>): Map<String, NormRect> =
        places.mapValues { (_, p) -> p.cell.copy(y = p.cell.y + (scroll - p.scroll + lead) / height) }.filterValues { r ->
            r.y >= area.y && r.y + r.height * .5 <= 1 && covered.none { it.x < r.x + r.width && r.x < it.x + it.width && it.y < r.y + r.height && r.y < it.y + it.height }
        }

    fun clear() = places.clear()
}

/** One marked brawler: its cell in pixels of the screen. */
data class MarkAt(val key: String, val tip: GridTip, val cell: RectF)

/**
 * Everything that is drawn over the grid, in pixels of the screen. [grid]: what is darkened around the marks, null = nothing.
 * [speed]: how fast the grid scrolls, in pixels per ms.
 */
data class MarkScene(val marks: List<MarkAt>, val style: MarkStyle, val grid: RectF?, val speed: Float = 0f)

/**
 * What is drawn at a moment between two pictures of the recording: marks glide on with the grid, a correction is spread over a
 * few pictures of the screen, and marks and darkness fade instead of jumping. Pure numbers, unit tested.
 */
class MarkMotion(private val still: Boolean = false) {
    private class Seen(var at: MarkAt, var from: Float, var since: Long, var leaves: Boolean)
    class Drawn(val at: MarkAt, val alpha: Float)
    private val seen = LinkedHashMap<String, Seen>()
    private var setMs = 0L
    private var speed = 0f
    private var error = 0f
    private var grid: RectF? = null
    private var dark = false
    private var darkFrom = 0f
    private var darkMs = 0L

    private fun fade(from: Float, since: Long, up: Boolean, now: Long): Float {
        val step = if (still) 1f else (now - since).coerceAtLeast(0L) / FADE_MS
        return if (up) minOf(1f, from + step) else maxOf(0f, from - step)
    }

    private fun shift(now: Long): Float {
        val dt = (now - setMs).coerceIn(0L, 200L).toFloat()
        return speed * minOf(dt, GLIDE_MS) + error * exp(-dt / SETTLE_MS)
    }

    fun set(scene: MarkScene, now: Long) {
        val old = shift(now)
        // What was drawn until now minus what is measured: the whole grid moves as one.
        val same = scene.marks.firstNotNullOfOrNull { m -> seen[m.key]?.takeIf { it.at.cell.left == m.cell.left || abs(it.at.cell.left - m.cell.left) < m.cell.width() * .1f }?.let { it.at.cell.top + old - m.cell.top } }
        val limit = (scene.marks.firstOrNull()?.cell?.height() ?: 0f) * .5f
        // Farther away it is another place, not the same one a little later.
        val e = if (still || same == null || abs(same) > limit) 0f else same
        for (s in seen.values) if (scene.marks.none { it.key == s.at.key }) {
            s.at = s.at.copy(cell = RectF(s.at.cell).apply { offset(0f, old - e) })
            if (!s.leaves) { s.from = fade(s.from, s.since, true, now); s.since = now; s.leaves = true }
        }
        for (m in scene.marks) {
            val s = seen[m.key]
            if (s == null) seen[m.key] = Seen(m, 0f, now, false)
            else { if (s.leaves) { s.from = fade(s.from, s.since, false, now); s.since = now; s.leaves = false }; s.at = m }
        }
        error = e; speed = if (still) 0f else scene.speed; setMs = now
        if (dark != (scene.grid != null)) { darkFrom = darkness(now); darkMs = now; dark = scene.grid != null }
        if (scene.grid != null) grid = scene.grid
    }

    fun reset() { seen.clear(); grid = null; dark = false; darkFrom = 0f; error = 0f; speed = 0f }

    fun darkness(now: Long) = fade(darkFrom, darkMs, dark, now)
    fun darkArea(now: Long): RectF? = grid?.takeIf { darkness(now) > 0f }

    fun marks(now: Long): List<Drawn> {
        seen.values.removeAll { it.leaves && fade(it.from, it.since, false, now) <= 0f }
        val by = shift(now)
        return seen.values.map { s -> Drawn(s.at.copy(cell = RectF(s.at.cell).apply { offset(0f, by) }), fade(s.from, s.since, !s.leaves, now)) }
    }

    /** Whether the next picture of the screen looks different. */
    fun moves(now: Long): Boolean = !still && ((speed != 0f && now - setMs < GLIDE_MS) || abs(error * exp(-(now - setMs) / SETTLE_MS)) > .5f ||
        darkness(now) != (if (dark) 1f else 0f) || seen.values.any { it.leaves || fade(it.from, it.since, true, now) < 1f })

    companion object {
        /** Shorter than the service waits for the new light. */
        const val FADE_MS = 130f
        /** Without a new picture the grid may have stopped: the mark does not run on for longer than this. */
        const val GLIDE_MS = 34f
        const val SETTLE_MS = 45f
    }
}

/**
 * The marks and the darkened rest in one layer over the grid. Android 12+ adds up the windows of an app that lie over each
 * other and then keeps touches from the game, so they cannot be windows of their own. The layer leaves out our floating
 * window and is made of several pieces for that. Touches always go to the game. Main thread only.
 */
class GridMarks(private val context: Context, private val wm: WindowManager, private val alpha: Float, still: Boolean) {
    private class Piece(val view: SceneView, val lp: WindowManager.LayoutParams)
    private val pieces = ArrayList<Piece>()
    private val motion = MarkMotion(still)
    private val remove = Runnable { clear() }
    val isShown get() = pieces.isNotEmpty()

    /** [area]: the grid, [covered]: our floating window. False if Android did not let the layer in. */
    fun show(scene: MarkScene, area: Rect, covered: List<Rect>, base: WindowManager.LayoutParams): Boolean {
        pieces.firstOrNull()?.view?.removeCallbacks(remove)
        motion.set(scene, SystemClock.uptimeMillis())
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
                val v = SceneView(context, motion).also { it.left0 = r.left; it.top0 = r.top; it.style = scene.style }
                if (runCatching { wm.addView(v, lp) }.isFailure) return false
                pieces += Piece(v, lp)
                return@forEachIndexed
            }
            old.view.left0 = r.left; old.view.top0 = r.top; old.view.style = scene.style
            old.view.invalidate()
            val lp = old.lp
            if (lp.x == r.left && lp.y == r.top && lp.width == r.width() && lp.height == r.height()) return@forEachIndexed
            lp.x = r.left; lp.y = r.top; lp.width = r.width(); lp.height = r.height()
            runCatching { wm.updateViewLayout(old.view, lp) }
        }
        return pieces.isNotEmpty()
    }

    /** Lets everything fade, then takes the layer away. */
    fun fadeOut(style: MarkStyle) {
        val v = pieces.firstOrNull()?.view ?: return
        motion.set(MarkScene(emptyList(), style, null), SystemClock.uptimeMillis())
        pieces.forEach { it.view.invalidate() }
        v.removeCallbacks(remove)
        v.postDelayed(remove, MarkMotion.FADE_MS.toLong() + 40L)
    }

    fun clear() {
        pieces.forEach { p -> p.view.removeCallbacks(remove); runCatching { wm.removeView(p.view) } }
        pieces.clear()
        motion.reset()
    }

    @SuppressLint("ViewConstructor")
    private class SceneView(context: Context, private val motion: MarkMotion) : View(context) {
        var left0 = 0
        var top0 = 0
        var style = MarkStyle.RANK
        private val painter = MarkPainter(context)

        init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

        override fun onDraw(c: Canvas) {
            val now = SystemClock.uptimeMillis()
            c.translate(-left0.toFloat(), -top0.toFloat())
            painter.draw(c, motion.marks(now), motion.darkArea(now), motion.darkness(now), style)
            if (motion.moves(now)) postInvalidateOnAnimation()
        }
    }

    companion object {
        /** How much of the light the layer takes from the rest of the grid, before its own transparency. */
        const val DIM = 0.85f

        /** What is left of [area] without [covered], as rectangles that do not touch each other's places. */
        fun freeParts(area: Rect, covered: List<Rect>, least: Int = 8): List<Rect> {
            var parts = listOf(area)
            for (c in covered) parts = parts.flatMap { r ->
                if (c.left >= r.right || c.right <= r.left || c.top >= r.bottom || c.bottom <= r.top) return@flatMap listOf(r)
                val t = maxOf(r.top, c.top)
                val b = minOf(r.bottom, c.bottom)
                listOf(Rect(r.left, r.top, r.right, t), Rect(r.left, b, r.right, r.bottom), Rect(r.left, t, minOf(c.left, r.right), b), Rect(maxOf(c.right, r.left), t, r.right, b))
            }.filter { it.width() >= least && it.height() >= least }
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

    /** A scene at rest. */
    fun draw(c: Canvas, s: MarkScene) = draw(c, s.marks.map { MarkMotion.Drawn(it, 1f) }, s.grid, 1f, s.style)

    /** [scale]: pixels per unit in which the cells are given, so that small pictures get exact edges too. */
    fun draw(c: Canvas, marks: List<MarkMotion.Drawn>, grid: RectF?, darkness: Float, style: MarkStyle, scale: Float = 1f) {
        if (grid != null) {
            fun whole(r: RectF, out: Float) = Rect(((r.left - out) * scale).roundToInt(), ((r.top - out) * scale).roundToInt(), ((r.right + out) * scale).roundToInt(), ((r.bottom + out) * scale).roundToInt())
            p.style = Paint.Style.FILL; p.color = SHADE and 0xFFFFFF or ((GridMarks.DIM * darkness * 255).toInt() shl 24)
            p.isAntiAlias = false
            // Plain rectangles: far cheaper for the phone than a shape with holes, and the frames cover the corners.
            for (r in GridMarks.freeParts(whole(grid, 0f), marks.map { whole(it.at.cell, 2 * it.at.cell.width() / CELL) }, 1)) c.drawRect(r.left / scale, r.top / scale, r.right / scale, r.bottom / scale, p)
            p.isAntiAlias = true
        }
        // The best one last: where two marks touch, it lies on top.
        for (m in marks.sortedByDescending { it.at.tip.rank }) {
            if (m.alpha >= 1f) { mark(c, m.at.tip, m.at.cell, style); continue }
            val r = m.at.cell
            val o = r.width() * .16f
            c.saveLayerAlpha(r.left - o, r.top - o, r.right + o, r.bottom + o, (m.alpha * 255).toInt())
            // It lands on the brawler.
            val k = 1.06f - .06f * m.alpha
            c.scale(k, k, r.centerX(), r.centerY())
            mark(c, m.at.tip, r, style)
            c.restore()
        }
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
