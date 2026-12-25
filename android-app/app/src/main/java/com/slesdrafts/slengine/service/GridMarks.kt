package com.slesdrafts.slengine.service

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.Build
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
 * full frame = best pick, corners = other picks, frame with a number = ban. No colour of a rarity.
 */
enum class GridMark { BEST, OTHER, BAN }

/** [strength]: 0..1, how good the suggestion is next to the best one; a better one gets a stronger mark. [rank]: 1 = first. */
data class GridTip(val mark: GridMark, val strength: Float = 1f, val rank: Int = 1)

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
        listOfNotNull(best.key, best.partnerKey).forEach { out[BrawlerCatalog.canonicalKey(it)] = GridTip(GridMark.BEST) }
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

/** One small window per mark. Touches always go to the game. Main thread only. */
class GridMarks(private val context: Context, private val wm: WindowManager, private val alpha: Float) {
    private class Shown(val view: MarkView, val lp: WindowManager.LayoutParams)
    private val shown = HashMap<String, Shown>()

    fun show(marks: Map<String, Pair<GridTip, NormRect>>, base: WindowManager.LayoutParams, screenW: Int, screenH: Int) {
        for ((k, s) in shown) if (k !in marks) s.view.off = true
        for ((k, m) in marks) {
            val (tip, r) = m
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
                // Android would let the window glide to every new place and lag behind the grid.
                if (Build.VERSION.SDK_INT >= 34) lp.setCanPlayMoveAnimation(false)
                else runCatching { WindowManager.LayoutParams::class.java.getField("privateFlags").let { it.setInt(lp, it.getInt(lp) or 0x40) } }
                lp.x = x; lp.y = y; lp.width = w; lp.height = h
                val v = MarkView(context, tip)
                if (runCatching { wm.addView(v, lp) }.isSuccess) shown[k] = Shown(v, lp)
                continue
            }
            old.view.tip = tip
            old.view.off = false
            val lp = old.lp
            if (abs(lp.x - x) <= 2 && abs(lp.y - y) <= 1 && abs(lp.width - w) <= 3) continue
            lp.x = x; lp.y = y; lp.width = w; lp.height = h
            runCatching { wm.updateViewLayout(old.view, lp) }
        }
    }

    /** Empties the windows but keeps them: Android fades removed ones out, which leaves a trail while scrolling. */
    fun hide() = shown.values.forEach { it.view.off = true }

    fun clear() {
        shown.values.forEach { runCatching { wm.removeView(it.view) } }
        shown.clear()
    }

    private companion object { const val PAD = 0.13f }

    @SuppressLint("ViewConstructor")
    class MarkView(context: Context, tip: GridTip) : View(context) {
        var tip = tip
            set(v) { if (field != v) { field = v; invalidate() } }
        var off = false
            set(v) { if (field != v) { field = v; invalidate() } }
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val path = Path()

        init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

        override fun onDraw(c: Canvas) { if (!off) drawMark(c, tip, width.toFloat(), height.toFloat()) }

        fun drawMark(c: Canvas, tip: GridTip, w: Float, h: Float) {
            // Everything in shares of the cell, so it looks the same on every screen.
            val cell = w / (1f + 2 * PAD)
            val u = cell / 183f
            // The colour always stays bright: a faint one turns brown or grey on the portraits. Width and glow show the strength.
            val line = 5f + 9f * tip.strength
            val m = cell * PAD
            p.strokeJoin = Paint.Join.ROUND
            fun stroke(width: Float, color: Int, cap: Paint.Cap, draw: () -> Unit) {
                p.style = Paint.Style.STROKE; p.strokeWidth = width * u; p.color = color; p.strokeCap = cap
                draw()
            }
            val i = m - (8f - line / 2) * u
            fun frame() = c.drawRoundRect(RectF(i, i, w - i, h - i), 10 * u, 10 * u, p)
            fun corners() {
                val l = (24f + 20f * tip.strength) * u
                path.reset()
                for ((x, sx) in listOf(i to 1f, w - i to -1f)) for ((y, sy) in listOf(i to 1f, h - i to -1f)) {
                    path.moveTo(x + sx * l, y); path.lineTo(x, y); path.lineTo(x, y + sy * l)
                }
                c.drawPath(path, p)
            }
            val color = when (tip.mark) { GridMark.BEST -> WHITE; GridMark.OTHER -> TURQUOISE; GridMark.BAN -> ORANGE }
            val cap = if (tip.mark == GridMark.OTHER) Paint.Cap.SQUARE else Paint.Cap.BUTT
            val shape = if (tip.mark == GridMark.OTHER) ::corners else ::frame
            val glow = ((tip.strength - .3f) / .7f).coerceIn(0f, 1f)
            // Outwards only: a tint on the face would hide the brawler from the next picture.
            if (glow > 0f) {
                c.save()
                c.clipOutRect(i, i, w - i, h - i)
                for (k in 3 downTo 1) stroke(line + 6 + 7 * k, ((70 * glow).toInt() shl 24) or (color and 0xFFFFFF), cap) { shape() }
                c.restore()
            }
            stroke(line + 5, INK, cap) { shape() }
            stroke(line, color, cap) { shape() }
            if (tip.mark == GridMark.BEST) return
            // At the bottom right: the face to the left of it has to stay readable for the next picture.
            val r = (18f + 5f * tip.strength) * u
            val x = w - m - r + 1 * u
            val y = h - m - r + 1 * u
            p.style = Paint.Style.FILL; p.color = INK; c.drawCircle(x, y, r + 4 * u, p)
            p.color = color; c.drawCircle(x, y, r, p)
            p.color = INK; p.textSize = r * 1.5f; p.textAlign = Paint.Align.CENTER; p.typeface = android.graphics.Typeface.DEFAULT_BOLD
            c.drawText(tip.rank.toString(), x, y - (p.ascent() + p.descent()) / 2, p)
        }

        private companion object {
            const val INK = 0xFF0C0C0E.toInt()
            const val WHITE = 0xFFFFFFFF.toInt()
            const val TURQUOISE = 0xFF00FFE0.toInt()
            const val ORANGE = 0xFFFF6A00.toInt()
        }
    }
}
