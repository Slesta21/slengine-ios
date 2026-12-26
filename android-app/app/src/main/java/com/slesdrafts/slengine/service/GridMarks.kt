package com.slesdrafts.slengine.service

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Region
import android.graphics.RegionIterator
import android.graphics.Typeface
import android.view.Gravity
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
import kotlin.math.roundToInt

/**
 * Marks around the suggested brawlers in the game's own grid. The shape says what is meant, not only the colour:
 * check and score or a 1 = best pick, rank = alternative, cross = ban.
 */
enum class GridMark { BEST, OTHER, BAN }

// In full-screen recordings the recognizer sees this layer, too. Preserve contrast there.
enum class GridShade(val color: Int) {
    OFF(0), LIGHT(0x32000000), DARK(0xC0000000.toInt());

    // The team divider runs about 69 pixels to the left per 1000 pixels down.
    fun divider(grid: NormRect, w: Int, depth: Float) = ((grid.x + .006) * w - .069 * depth).toFloat()

    fun bounds(grid: NormRect, w: Int, h: Int): NormRect {
        if (this == OFF) return grid
        val x = (divider(grid, w, (grid.height * h).toFloat()) / w.toDouble()).coerceIn(0.0, grid.x)
        return grid.copy(x = x, width = 1 - x)
    }
}

/** [strength]: 0..1, how good the suggestion is next to the best one; a better one gets a stronger mark. [rank]: 1 = first. */
data class GridTip(val mark: GridMark, val strength: Float = 1f, val rank: Int = 1, val score: String = "")

/** Never as strong as the one before it: with close scores the order has to stay visible too. */
private fun capped(strength: Double, rank: Int, step: Float) = strength.toFloat().coerceIn(0f, 1f - (rank - 1) * step)

/** What to mark now. Only the player's own team: nobody should take a tip for the enemy as their own. */
fun gridTips(s: OverlayHudState): Map<String, GridTip> {
    val snap = s.snapshot ?: return emptyMap()
    val e = s.evaluation?.takeIf { it.mapKey == snap.mapKey }?.without(snap) ?: return emptyMap()
    val out = LinkedHashMap<String, GridTip>()
    if (snap.phase == DraftPhase.BAN) {
        val top = e.bans.firstOrNull()?.score ?: 0.0
        e.bans.take(3).forEachIndexed { i, b ->
            out[BrawlerCatalog.canonicalKey(b.key)] = GridTip(GridMark.BAN, capped(if (top > 0) b.score / top else 1.0, i + 1, .4f), i + 1)
        }
    } else if (snap.phase == DraftPhase.PICK && snap.currentTurnTeam == TeamColor.BLUE && e.activeTeam == TeamColor.BLUE) {
        val best = e.picks.firstOrNull() ?: return out
        val score = formatPoints(pointsOf(e.picks, best, e.blueWinChance), s.settings.english, compact = true)
        val first = GridTip(GridMark.BEST, score = score)
        listOfNotNull(best.key, best.partnerKey).forEach { out[BrawlerCatalog.canonicalKey(it)] = first }
        // The points shown in the window: what the alternative costs.
        e.picks.drop(1).take(3).forEachIndexed { i, p ->
            val tip = GridTip(GridMark.OTHER, capped(1 - (best.winChance - p.winChance) / WEAK, i + 2, .28f), i + 2)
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
    private class Place(val cell: NormRect, val scroll: Int, val scrollX: Int, var missed: Int)
    private val places = HashMap<String, Place>()
    val isEmpty get() = places.isEmpty()

    /** [scroll]: of the picture in which [cells] were found. While it [moves], a brawler may be missed once. */
    fun found(cells: Map<String, NormRect>, tips: Set<String>, scroll: Int, moves: Boolean, scrollX: Int = 0) {
        places.keys.retainAll(tips)
        places.entries.removeAll { (k, p) -> k !in cells && (!moves || ++p.missed > 1) }
        for ((k, r) in cells) places[k] = Place(r, scroll, scrollX, 0)
    }

    /** The places now. Marks outside of [area] or under our window are left out until they come back. */
    fun at(scroll: Int, lead: Double, height: Int, area: NormRect, covered: List<NormRect>,
           scrollX: Int = 0, leadX: Double = 0.0, width: Int = 1): Map<String, NormRect> = buildMap {
        for ((key, p) in places) {
            val x = p.cell.x + (scrollX - p.scrollX + leadX) / width
            val y = p.cell.y + (scroll - p.scroll + lead) / height
            if (x < area.x || x + p.cell.width * .5 > area.x + area.width ||
                y < area.y || y + p.cell.height * .5 > area.y + area.height) continue
            if (covered.any { it.x < x + p.cell.width && x < it.x + it.width && it.y < y + p.cell.height && y < it.y + it.height }) continue
            put(key, p.cell.copy(x = x, y = y))
        }
    }

    fun clear() = places.clear()
}

/** Stationary drawing surfaces. Moving a mark never has to move an Android window. */
class GridMarks(private val context: Context, private val wm: WindowManager, private val alpha: Float) {
    private val views = mutableListOf<MarkView>()
    private var surface: NormRect? = null
    private var windows = emptyList<NormRect>()

    fun show(marks: Map<String, NormRect>, tips: Map<String, GridTip>, base: WindowManager.LayoutParams,
             screenW: Int, screenH: Int, area: NormRect, covered: List<NormRect>, shade: GridShade, button: NormRect?, style: MarkStyle,
             hook: String? = null, pip: NormRect? = null): Boolean {
        val grid = shade.bounds(area, screenW, screenH)
        // Keep the same non-touchable surface even when the target leaves the grid.
        val region = if (pip == null) grid else {
            val left = minOf(grid.x, pip.x + pip.width)
            val cy = pip.y + pip.height * PipGuide.CORD_Y
            val top = minOf(grid.y, cy - .01)
            grid.copy(x = left, width = grid.width + grid.x - left, y = top, height = maxOf(grid.y + grid.height, cy + .01) - top)
        }
        if (surface != region || windows != covered || views.isEmpty()) {
            clear()
            surface = region
            windows = covered
            // On Android 12+ even transparent pixels in overlapping windows count towards the touch opacity limit.
            val bounds = Region(region.pixels(screenW, screenH))
            for (r in covered) bounds.op(r.pixels(screenW, screenH), Region.Op.DIFFERENCE)
            val pieces = RegionIterator(bounds)
            val piece = Rect()
            while (pieces.next(piece)) {
                val lp = WindowManager.LayoutParams().apply {
                    copyFrom(base)
                    flags = base.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                    gravity = Gravity.TOP or Gravity.LEFT
                    alpha = this@GridMarks.alpha
                    x = piece.left; y = piece.top; width = piece.width(); height = piece.height()
                }
                val v = MarkView(context, screenW, screenH, area, lp.x, lp.y)
                if (runCatching { wm.addView(v, lp) }.isSuccess) views.add(v)
            }
        }
        views.forEach { it.update(marks, tips, shade, button, style, hook, pip) }
        return views.isNotEmpty()
    }

    private fun NormRect.pixels(w: Int, h: Int) = Rect((x * w).roundToInt(), (y * h).roundToInt(),
        ((x + width) * w).roundToInt(), ((y + height) * h).roundToInt())

    fun hide() = views.forEach { it.update(emptyMap(), emptyMap(), GridShade.OFF) }

    fun clear() {
        views.forEach { runCatching { wm.removeViewImmediate(it) } }
        views.clear()
        surface = null
    }

    @SuppressLint("ViewConstructor")
    class MarkView(context: Context, private val screenW: Int, private val screenH: Int, private val area: NormRect,
                   private val leftPx: Int = 0, private val topPx: Int = 0) : View(context) {
        private var marks = emptyMap<String, NormRect>()
        private var tips = emptyMap<String, GridTip>()
        private var shade = GridShade.OFF
        private var button: NormRect? = null
        private var style = MarkStyle.BANNER
        private var hook: String? = null
        private var pip: NormRect? = null
        private val cord = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
        }
        private val ranks by lazy { MarkPainter(context) }
        private val cell = RectF()
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = resources.getFont(com.slesdrafts.slengine.R.font.inter_800)
            textAlign = Paint.Align.CENTER
            textSkewX = -.16f
            isFakeBoldText = true
        }
        private val path = Path()

        init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

        fun update(next: Map<String, NormRect>, suggestions: Map<String, GridTip>, shade: GridShade, button: NormRect? = null,
                   style: MarkStyle = this.style, hook: String? = null, pip: NormRect? = null) {
            if (marks == next && tips == suggestions && this.shade == shade && this.button == button && this.style == style &&
                this.hook == hook && this.pip == pip) return
            marks = next
            tips = suggestions
            this.shade = shade
            this.button = button
            this.style = style
            this.hook = hook
            this.pip = pip
            invalidate()
        }

        override fun onDraw(c: Canvas) {
            if (marks.isEmpty()) return
            c.save()
            c.translate(-leftPx.toFloat(), -topPx.toFloat())
            if (shade != GridShade.OFF) {
                c.save()
                val top = (area.y * screenH).toFloat()
                val bottom = ((area.y + area.height) * screenH).toFloat()
                path.rewind()
                path.moveTo(shade.divider(area, screenW, 0f), top)
                path.lineTo(screenW.toFloat(), top)
                path.lineTo(screenW.toFloat(), bottom)
                path.lineTo(shade.divider(area, screenW, bottom - top), bottom)
                path.close()
                c.clipPath(path)
                excludeButton(c)
                for (r in marks.values) {
                    c.clipOutRect((r.x * screenW).toFloat(), (r.y * screenH).toFloat(),
                        ((r.x + r.width) * screenW).toFloat(), ((r.y + r.height) * screenH).toFloat())
                }
                c.drawColor(shade.color)
                c.restore()
            }
            val target = hook?.let { marks[it] }
            val origin = pip
            if (target != null && origin != null) {
                c.save()
                excludeButton(c)
                drawCord(c, origin, target)
                c.restore()
            }
            // Extending the cord surface must not extend the marks into the header.
            c.clipRect(0f, (area.y * screenH).toFloat(), screenW.toFloat(), ((area.y + area.height) * screenH).toFloat())
            // The best one last: where two marks touch, it lies on top.
            for ((key, r) in marks.entries.sortedByDescending { tips[it.key]?.rank ?: 0 }) {
                val tip = tips[key] ?: continue
                if (style == MarkStyle.RANK) {
                    cell.set((r.x * screenW).toFloat(), (r.y * screenH).toFloat(),
                        ((r.x + r.width) * screenW).toFloat(), ((r.y + r.height) * screenH).toFloat())
                    ranks.draw(c, tip, cell)
                    continue
                }
                val scale = (r.width * screenW / 80).toFloat()
                c.save()
                c.translate((r.x * screenW).toFloat(), (r.y * screenH).toFloat())
                c.scale(scale, scale)
                drawMark(c, tip, (r.height * screenH / scale).toFloat())
                c.restore()
            }
            if (target != null && origin != null) {
                excludeButton(c)
                drawHook(c, target, if (tips[hook]?.mark == GridMark.BAN) ORANGE else LIME)
            }
            c.restore()
        }

        private fun excludeButton(c: Canvas) {
            val r = button ?: return
            path.rewind()
            path.addOval((r.x * screenW).toFloat(), (r.y * screenH).toFloat(),
                ((r.x + r.width) * screenW).toFloat(), ((r.y + r.height) * screenH).toFloat(), Path.Direction.CW)
            c.clipOutPath(path)
        }

        private fun lane(y: Float, u: Float) = maxOf(y - 3 * u, (area.y * screenH).toFloat() + 2 * u)

        private fun drawCord(c: Canvas, origin: NormRect, target: NormRect) {
            val start = ((origin.x + origin.width) * screenW).toFloat()
            val edge = (area.x * screenW).toFloat()
            if (start >= edge) return
            val u = (target.width * screenW / 80).toFloat()
            val x = (target.x * screenW).toFloat()
            val lane = lane((target.y * screenH).toFloat(), u)
            val cy = ((origin.y + origin.height * PipGuide.CORD_Y) * screenH).toFloat()
            // Turn at the divider, not over the team's ban icons.
            val divider = button?.let { ((it.x + it.width) * screenW).toFloat() + 4 * u } ?: (edge + 6 * u)
            val turn = minOf(divider, x - 13 * u)
            val radius = minOf(9 * u, (turn - start) / 2, kotlin.math.abs(lane - cy) / 2).coerceAtLeast(0f)
            val dy = if (cy < lane) radius else -radius
            path.rewind()
            path.moveTo(start, cy)
            path.lineTo(turn - radius, cy)
            path.quadTo(turn, cy, turn, cy + dy)
            path.lineTo(turn, lane - dy)
            val end = x - 13 * u
            path.quadTo(turn, lane, minOf(turn + radius, end), lane)
            path.lineTo(end, lane)
            cord.style = Paint.Style.STROKE
            cord.color = INK
            cord.strokeWidth = 4 * u
            c.drawPath(path, cord)
            cord.color = PipGuide.GOLD
            cord.strokeWidth = 2 * u
            c.drawPath(path, cord)
        }

        private fun drawHook(c: Canvas, target: NormRect, color: Int) {
            val u = (target.width * screenW / 80).toFloat()
            val x = (target.x * screenW).toFloat()
            val y = (target.y * screenH).toFloat()
            c.save()
            c.translate(x, y)
            c.scale(u, u)
            val eye = (lane(y, u) - y) / u
            cord.style = Paint.Style.FILL
            cord.color = INK
            c.drawCircle(0f, 0f, 6f, cord)
            cord.color = color
            c.drawCircle(0f, 0f, 4.5f, cord)
            path.rewind()
            path.moveTo(-13f, eye)
            path.cubicTo(-7f, eye, -7f, 7f, 0f, 7f)
            path.cubicTo(8f, 7f, 10f, -3f, 4f, -6f)
            cord.style = Paint.Style.STROKE
            cord.color = INK
            cord.strokeWidth = 7f
            c.drawPath(path, cord)
            c.drawCircle(-13f, eye, 2f, cord)
            cord.color = PipGuide.GOLD
            cord.strokeWidth = 4f
            c.drawPath(path, cord)
            cord.strokeWidth = 2.5f
            c.drawCircle(-13f, eye, 2.5f, cord)
            c.restore()
        }

        private fun drawMark(c: Canvas, tip: GridTip, h: Float) {
            val best = tip.mark == GridMark.BEST
            val alt = tip.mark == GridMark.OTHER
            val color = if (best) LIME else if (alt) TURQUOISE else ORANGE
            val line = if (alt) 1.4f + tip.strength else if (best) 7f else 5.5f + tip.strength
            val inset = if (alt) 1f else 1f - line / 2
            if (alt && shade == GridShade.DARK) {
                p.style = Paint.Style.FILL
                p.color = 0x70000000
                c.drawRect(0f, 0f, 80f, h, p)
            }
            p.style = Paint.Style.STROKE
            p.strokeJoin = Paint.Join.ROUND
            p.strokeCap = Paint.Cap.BUTT
            for (pass in 0..1) {
                p.color = if (pass == 0) INK else color
                p.strokeWidth = if (pass == 0) line + 2.5f else line
                c.drawRoundRect(inset, inset, 80 - inset, h - inset, 5f, 5f, p)
            }
            p.style = Paint.Style.FILL
            if (alt) {
                p.color = INK
                c.drawRoundRect(-6f, h - 14f, 15f, h + 6f, 2f, 2f, p)
                p.color = color
                c.drawRoundRect(-4.5f, h - 12.5f, 13.5f, h + 4.5f, 1f, 1f, p)
                p.color = INK
                p.textSize = 16f
                c.drawText(tip.rank.toString(), 3.5f, h + 2f, p)
                return
            }
            val top = h - if (best) 16f else 13f
            val bottom = h + if (best) 6f else 5f
            val mid = (top + bottom) / 2
            path.rewind()
            path.moveTo(-2f, top); path.lineTo(86f, top); path.lineTo(82f, bottom); path.lineTo(-6f, bottom); path.close()
            c.drawPath(path, p)
            p.style = Paint.Style.STROKE
            p.color = INK
            p.strokeWidth = 1.5f
            c.drawPath(path, p)
            p.strokeWidth = if (best) 3.5f else 3f
            p.strokeCap = Paint.Cap.SQUARE
            if (best) {
                path.rewind()
                path.moveTo(13f, mid); path.lineTo(17f, mid + 4); path.lineTo(25f, mid - 4)
                c.drawPath(path, p)
            } else {
                c.drawLine(21f, mid - 3, 27f, mid + 3, p)
                c.drawLine(21f, mid + 3, 27f, mid - 3, p)
            }
            p.style = Paint.Style.FILL
            p.textSize = if (best) 16.5f else 13f
            val text = if (best) tip.score else "BAN"
            val labelWidth = p.measureText(text)
            if (labelWidth > 47f) p.textSize *= 47f / labelWidth
            c.drawText(text, if (best) 50f else 47f, mid + p.textSize * .36f, p)
        }

        private companion object {
            const val INK = 0xFF09090D.toInt()
            const val LIME = 0xFFC2FF19.toInt()
            const val TURQUOISE = 0xFF00DAC4.toInt()
            const val ORANGE = 0xFFF45119.toInt()
        }
    }
}

/** Draws [MarkStyle.RANK]. Every size in shares of the cell, so it looks the same on every screen. */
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

    fun draw(c: Canvas, tip: GridTip, r: RectF) {
        u = r.width() / CELL
        val t = tip.strength
        when (tip.mark) {
            GridMark.BEST -> { frame(c, r, 14f, 14f, LIME); corner(c, r, 56f, "1", LIME) }
            GridMark.OTHER -> { frame(c, r, 3 + 3 * t, 4 + 3 * t, PAPER); corner(c, r, 34 + 8 * t, "${tip.rank}", PAPER) }
            GridMark.BAN -> {
                frame(c, r, 8 + 5 * t, 8 + 6 * t, ORANGE)
                val s = (38 + 14 * t) * u
                val x = r.right + 12 * u - s
                val y = r.bottom + 12 * u - s
                shape(c, ORANGE, x, y + s / 4, x + s / 4, y, x + s, y, x + s, y + s, x, y + s)
                cross(c, x + s / 2, y + s / 2, s * .24f, s * .17f)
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

    private companion object {
        /** Width of a cell in the units above. */
        const val CELL = 152f
        const val INK = 0xFF0C0C0E.toInt()
        const val PAPER = 0xFFFFFFFF.toInt()
        const val LIME = 0xFFC6FF1A.toInt()
        const val ORANGE = 0xFFFF5A1F.toInt()
    }
}
