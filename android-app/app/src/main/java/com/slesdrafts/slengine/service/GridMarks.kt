package com.slesdrafts.slengine.service

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.Region
import android.graphics.RegionIterator
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import com.slesdrafts.slengine.model.BrawlerCatalog
import com.slesdrafts.slengine.model.DraftPhase
import com.slesdrafts.slengine.model.OverlayHudState
import com.slesdrafts.slengine.model.TeamColor
import com.slesdrafts.slengine.model.formatPoints
import com.slesdrafts.slengine.model.pointsOf
import com.slesdrafts.slengine.vision.core.NormRect
import kotlin.math.roundToInt

/**
 * Marks around the suggested brawlers in the game's own grid. The shape says what is meant, not only the colour:
 * check and score = best pick, rank = alternative, cross and BAN = ban.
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
             screenW: Int, screenH: Int, area: NormRect, covered: List<NormRect>, shade: GridShade, button: NormRect?) {
        val region = shade.bounds(area, screenW, screenH)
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
        views.forEach { it.update(marks, tips, shade, button) }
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
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = resources.getFont(com.slesdrafts.slengine.R.font.inter_800)
            textAlign = Paint.Align.CENTER
            textSkewX = -.16f
            isFakeBoldText = true
        }
        private val path = Path()

        init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

        fun update(next: Map<String, NormRect>, suggestions: Map<String, GridTip>, shade: GridShade, button: NormRect? = null) {
            if (marks == next && tips == suggestions && this.shade == shade && this.button == button) return
            marks = next
            tips = suggestions
            this.shade = shade
            this.button = button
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
                button?.let { r ->
                    path.rewind()
                    path.addOval((r.x * screenW).toFloat(), (r.y * screenH).toFloat(),
                        ((r.x + r.width) * screenW).toFloat(), ((r.y + r.height) * screenH).toFloat(), Path.Direction.CW)
                    c.clipOutPath(path)
                }
                for (r in marks.values) {
                    c.clipOutRect((r.x * screenW).toFloat(), (r.y * screenH).toFloat(),
                        ((r.x + r.width) * screenW).toFloat(), ((r.y + r.height) * screenH).toFloat())
                }
                c.drawColor(shade.color)
                c.restore()
            }
            for ((key, r) in marks) {
                val tip = tips[key] ?: continue
                val scale = (r.width * screenW / 80).toFloat()
                c.save()
                c.translate((r.x * screenW).toFloat(), (r.y * screenH).toFloat())
                c.scale(scale, scale)
                drawMark(c, tip, (r.height * screenH / scale).toFloat())
                c.restore()
            }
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
