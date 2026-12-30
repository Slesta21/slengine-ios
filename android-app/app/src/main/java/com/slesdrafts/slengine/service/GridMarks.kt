package com.slesdrafts.slengine.service

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.os.SystemClock
import kotlin.math.abs
import kotlin.math.exp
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
import com.slesdrafts.slengine.engine.adviceRequestKey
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
enum class GridMark { BEST, OTHER, BAN, NEXT, TEAM }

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
    val strict = s.strictLiveAdvice && s.settings.overlayStyle == com.slesdrafts.slengine.model.OverlayStyle.FROST
    if (strict && (s.notice?.blocking == true || s.readingMap || s.mapUnreadable || s.captureProblem != CaptureWatch.Problem.NONE ||
            !snap.fitsOrder)) return emptyMap()
    teamTip(s)?.let { tip ->
        val mark = if (tip.preview) GridMark.NEXT else GridMark.TEAM
        val source = when {
            (s.strictLiveAdvice && tip.label.endsWith(" · LOCAL")) || tip.label.startsWith("TEAM · LOCAL") -> "LOCAL"
            s.strictLiveAdvice && tip.label.endsWith(" · RETAINED") -> "RETAINED"
            else -> ""
        }
        return tip.keys.associateWith { GridTip(mark, score = source) }
    }
    // A null strict team tip may mean a normal personal pick, not permission to use a stale
    // raw answer. PiP also consumes these marks, so it cannot recover an unverified candidate.
    val e = if (strict) {
        if (snap.phase == DraftPhase.PICK) strictAdvice(s).currentRanked
        else s.evaluation?.takeIf { it.mapKey == snap.mapKey && it.requestKey == adviceRequestKey(s, snap) }?.without(snap)
    } else s.evaluation?.takeIf { it.mapKey == snap.mapKey }?.without(snap)
    if (e == null) return emptyMap()
    val out = LinkedHashMap<String, GridTip>()
    if (snap.phase == DraftPhase.BAN) {
        val top = e.bans.firstOrNull()?.score ?: 0.0
        e.bans.take(3).forEachIndexed { i, b ->
            out[BrawlerCatalog.canonicalKey(b.key)] = GridTip(GridMark.BAN, capped(if (top > 0) b.score / top else 1.0, i + 1, .4f), i + 1)
        }
    } else if (snap.phase == DraftPhase.PICK && snap.currentTurnTeam == TeamColor.BLUE && e.activeTeam == TeamColor.BLUE) {
        val best = e.picks.firstOrNull() ?: return out
        val score = formatPoints(pointsOf(best, e.blueWinChance), s.settings.english, compact = true)
        val first = GridTip(GridMark.BEST, score = score)
        listOfNotNull(best.key, best.partnerKey).forEach { out[BrawlerCatalog.canonicalKey(it)] = first }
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
    /** Remember off-screen candidates, but retire visible ones after two missed scans. */
    fun found(cells: Map<String, NormRect>, asked: Set<String>, scroll: Int, height: Int, area: NormRect,
              covered: List<NormRect>, scrollX: Int = 0, width: Int = 1) {
        val inSight = at(scroll, 0.0, height, area, covered, scrollX, width = width)
        for (k in asked) if (k !in cells && k in inSight) places[k]?.let { if (++it.missed > 1) places.remove(k) }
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

/** Stationary drawing surfaces. Moving a mark never has to move an Android window. */
class GridMarks(private val context: Context, private val wm: WindowManager, private val alpha: Float) {
    private val views = mutableListOf<MarkView>()
    private var surface: NormRect? = null
    private var windows = emptyList<NormRect>()

    fun show(marks: Map<String, NormRect>, tips: Map<String, GridTip>, base: WindowManager.LayoutParams,
             screenW: Int, screenH: Int, area: NormRect, covered: List<NormRect>, shade: GridShade, button: NormRect?, style: MarkStyle,
             hook: String? = null, pip: NormRect? = null, speed: Float = 0f, still: Boolean = false): Boolean {
        val grid = GridShade.LIGHT.bounds(area, screenW, screenH)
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
        val now = SystemClock.uptimeMillis()
        views.forEach { it.update(marks, tips, shade, button, style, hook, pip, speed, still, now) }
        return views.isNotEmpty()
    }

    private fun NormRect.pixels(w: Int, h: Int) = Rect((x * w).roundToInt(), (y * h).roundToInt(),
        ((x + width) * w).roundToInt(), ((y + height) * h).roundToInt())

    fun hide(still: Boolean = true) = views.forEach { it.update(emptyMap(), emptyMap(), GridShade.OFF, still = still) }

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
        private val painter by lazy { MarkPainter(context) }
        private var still = true
        private var speed = 0f
        private var motion = MarkMotion(still)
        private var lastShade = GridShade.OFF
        private fun NormRect.px() = RectF((x * screenW).toFloat(), (y * screenH).toFloat(),
            ((x + width) * screenW).toFloat(), ((y + height) * screenH).toFloat())
        private val path = Path()

        init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

        fun update(next: Map<String, NormRect>, suggestions: Map<String, GridTip>, shade: GridShade, button: NormRect? = null,
                   style: MarkStyle = this.style, hook: String? = null, pip: NormRect? = null, speed: Float = 0f,
                   still: Boolean = true, now: Long = SystemClock.uptimeMillis()) {
            if (this.still != still) {
                this.still = still
                motion = MarkMotion(still)
            } else if (marks == next && tips == suggestions && this.shade == shade && this.button == button && this.style == style &&
                this.hook == hook && this.pip == pip && this.speed == speed) return
            this.speed = speed
            val cells = next.mapNotNull { (k, r) -> suggestions[k]?.let { MarkAt(k, it, r.px()) } }
            if (shade != GridShade.OFF) lastShade = shade
            motion.set(MarkScene(cells, style, if (shade == GridShade.OFF) null else area.px(), speed), now)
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
            val now = SystemClock.uptimeMillis()
            val drawn = motion.marks(now)
            if (motion.moves(now)) postInvalidateOnAnimation()
            if (drawn.isEmpty() && motion.darkArea(now) == null) return
            c.save()
            c.translate(-leftPx.toFloat(), -topPx.toFloat())
            if (motion.darkArea(now) != null) {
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
                for (m in drawn) c.clipOutRect(m.at.cell)
                c.drawColor(android.graphics.Color.argb(((lastShade.color ushr 24) * motion.darkness(now)).roundToInt(), 0, 0, 0))
                c.restore()
            }
            // Only the current target, never an old, fading suggestion. The hook follows the animated cell.
            val target = hook?.takeIf { it in marks }?.let { key -> drawn.firstOrNull { it.at.key == key }?.at?.cell }?.let {
                NormRect(it.left.toDouble() / screenW, it.top.toDouble() / screenH,
                    it.width().toDouble() / screenW, it.height().toDouble() / screenH)
            }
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
            for (m in drawn.sortedByDescending { it.at.tip.rank }) {
                val cell = m.at.cell
                val tip = m.at.tip
                if (m.alpha < 1f) {
                    val out = cell.width() * .16f
                    c.saveLayerAlpha(cell.left - out, cell.top - out, cell.right + out, cell.bottom + out, (m.alpha * 255).toInt())
                    val k = 1.06f - .06f * m.alpha
                    c.scale(k, k, cell.centerX(), cell.centerY())
                }
                painter.draw(c, tip, cell, style)
                if (m.alpha < 1f) c.restore()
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

        private companion object {
            const val INK = 0xFF09090D.toInt()
            const val LIME = 0xFFC2FF19.toInt()
            const val ORANGE = 0xFFF45119.toInt()
        }
    }
}

/** Shared by live marks, Pip and the style previews. */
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

    fun draw(c: Canvas, tip: GridTip, r: RectF, style: MarkStyle) {
        u = r.width() / CELL
        val t = tip.strength
        when (tip.mark) {
            GridMark.NEXT, GridMark.TEAM -> {
                val preview = tip.mark == GridMark.NEXT
                // Cyan around Buzz changes the face match on the portrait Hideout layout.
                // Use the same tested rim as TEAM. The word carries the phase.
                frame(c, r, 15f, 15f, LIME)
                val (x, y) = banner(c, r, 30f, LIME)
                label(c, if (tip.score == "LOCAL") "LOCAL" else if (preview) "NEXT" else "TEAM", x, y, 23f, 112f)
            }
            GridMark.BEST -> if (style == MarkStyle.RANK) { frame(c, r, 14f, 14f, LIME); corner(c, r, 56f, "1", LIME) } else {
                frame(c, r, 15f, 15f, LIME)
                val (x, y) = banner(c, r, 34f, LIME)
                tick(c, x - 46 * u, y, 12 * u)
                label(c, tip.score, x + 16 * u, y, 31f, 84f)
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
        const val PAPER = 0xFFFFFFFF.toInt()
        const val LIME = 0xFFC6FF1A.toInt()
        const val TURQUOISE = 0xFF00F0D7.toInt()
        const val ORANGE = 0xFFFF5A1F.toInt()
    }
}
