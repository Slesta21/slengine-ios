package com.slesdrafts.slengine.ui

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Point
import android.graphics.RectF
import android.os.SystemClock
import android.widget.FrameLayout
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.slesdrafts.slengine.model.*
import com.slesdrafts.slengine.service.FloatingHudView
import com.slesdrafts.slengine.service.GridMarks
import com.slesdrafts.slengine.service.GridShade
import com.slesdrafts.slengine.service.gridTips
import com.slesdrafts.slengine.vision.core.DraftAreas
import com.slesdrafts.slengine.vision.core.NormRect
import kotlin.math.roundToInt

/** What a preview shows. The moments of a draft follow each other like in the game. */
enum class PreviewScene { Ban, Next, Rated, Tap, Scan, Team }

/**
 * The floating window as it lies over the game, drawn by the very same view, on a sketched draft in landscape.
 * [picture]: only the brawler of the suggestion. [close]: only the window and what is around it, for small pictures. [onCovered]: per cent of the screen under it.
 */
@Composable
fun OverlayPreview(
    settings: SlengineSettings, style: OverlayStyle, scale: Float?, modifier: Modifier = Modifier, turned: Boolean = false,
    scene: PreviewScene = PreviewScene.Next, close: Boolean = false, moving: Boolean = false, picture: Boolean = false,
    onCovered: ((Int) -> Unit)? = null, live: OverlayHudState? = null, isolated: Boolean = false, gridOnly: Boolean = false,
) = AndroidView({ PreviewView(it, turned, close, picture, isolated, gridOnly) }, modifier, update = {
    it.onCovered = onCovered
    it.show(settings.copy(overlayStyle = style), scale, scene, moving, live)
})

/** The window view is a hidden child, so that its own transitions run like over the game. */
@SuppressLint("ViewConstructor")
internal class PreviewView(context: Context, private val turned: Boolean, private val close: Boolean, private val picture: Boolean = false,
    private val isolated: Boolean = false, private val gridOnly: Boolean = false) : FrameLayout(context) {
    private val d = resources.displayMetrics.density
    private val hud = FloatingHudView(context, { _, _ -> }, { _, _ -> }, {}, {}, {}, {}).also {
        it.previewScreen = Point((W * d).toInt(), (H * d).toInt())
        it.onRedraw = { invalidate() }
        it.setAreas(AREAS)
        it.visibility = INVISIBLE
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private var style = OverlayStyle.KLASSISCH
    private var scene: PreviewScene? = null
    private var moving = false
    private var since = 0L
    private var searching = false
    private val demonstrate = Runnable { invalidate() }
    var onCovered: ((Int) -> Unit)? = null

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        setWillNotDraw(false)
        addView(hud, LayoutParams(1, 1))
        if (!picture && !isolated) hud.prefetchSmall(LIST)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) = Unit

    fun show(s: SlengineSettings, scale: Float?, at: PreviewScene, moves: Boolean, live: OverlayHudState? = null) {
        style = s.overlayStyle
        // The message appears when a pick is added, so the moment before it comes first.
        if (at == PreviewScene.Rated && scene != at) hud.updateState(example(s, PreviewScene.Next))
        if (scene != at) since = SystemClock.uptimeMillis()
        scene = at
        moving = moves && !s.reduceMotion && ValueAnimator.areAnimatorsEnabled()
        hud.pip.previewMotion = moving
        removeCallbacks(demonstrate)
        val current = live?.copy(settings = s) ?: example(s, at)
        val changed = hud.state != current
        if (changed) hud.updateState(current)
        hud.previewScale(scale ?: hud.prefs.getFloat(style.scaleKey, style.defaultScale))
        if (changed || style == OverlayStyle.PIP) updateMarks(current)
        invalidate()
        val report = onCovered ?: return
        val area = hud.parts().sumOf { it.width().toDouble() * it.height() } / (W * d * H * d)
        val percent = Math.round(area * 100).toInt().coerceIn(1, 100)
        report(percent)
    }

    /** Where the window lies on the screen, in layout units. */
    private fun place(w: Float, h: Float): Pair<Float, Float> {
        val edge = 12f
        return when {
            style == OverlayStyle.SPIEL -> 0f to 0f
            style == OverlayStyle.PIP -> W * .285f - w to (H - h) / 2
            // Over the picks: that is what this one is about.
            scene == PreviewScene.Scan && w < W * .8f -> 20f to (H - h) / 2
            style == OverlayStyle.INSEL || style == OverlayStyle.KLASSISCH || style == OverlayStyle.STRATEGE || style == OverlayStyle.FROST -> W - w - edge to edge
            style == OverlayStyle.FUGE -> 304f to (H - h) * .9f
            style == OverlayStyle.KARTEN -> W - w - edge to H - h - edge
            style == OverlayStyle.SOCKEL -> W - w - edge to H - h
            else -> W - w to H - h
        }
    }

    /** The part of the screen that is shown: all of it, or a cut-out of the same shape around the window. */
    private fun cut(window: RectF): RectF {
        if (!close) return RectF(0f, 0f, W, H)
        if (style == OverlayStyle.SPIEL) return RectF(0f, 40f, 420f, 40f + 420f * height / width)
        val r = RectF(window).apply { inset(-16f, -16f) }
        val ratio = width / height.toFloat()
        val w = minOf(maxOf(r.width(), r.height() * ratio), W, H * ratio)
        val h = w / ratio
        // Rounding can make the cut-out a hair larger than the screen; an empty range would end the app.
        val l = (r.centerX() - w / 2).coerceIn(0f, maxOf(0f, W - w))
        val t = (r.centerY() - h / 2).coerceIn(0f, maxOf(0f, H - h))
        return RectF(l, t, l + w, t + h)
    }

    /** What [onDraw] shows now, for the test of all sizes. */
    internal fun area(): RectF {
        val (w, h) = hud.desiredSizePx()
        val (x, y) = place(w / d, h / d)
        return cut(RectF(x, y, x + w / d, y + h / d))
    }

    override fun onDraw(canvas: Canvas) {
        if (width == 0 || height == 0) return
        if (gridOnly) {
            canvas.save()
            val scale = width / 222f
            canvas.scale(scale, scale)
            canvas.translate(-298f, -55f)
            game(canvas)
            if (hud.state.settings.markGrid) marks.draw(canvas)
            canvas.restore()
            return
        }
        if (picture) {
            canvas.drawColor(0xFF1F1F22.toInt())
            return hud.drawSample(canvas, RectF(0f, 0f, width.toFloat(), height.toFloat()))
        }
        val (w, h) = hud.desiredSizePx()
        if (isolated) {
            // In-game labels need their team slots as context; all other looks have a single footprint.
            val inGame = style == OverlayStyle.SPIEL
            val area = if (inGame) RectF(0f, 45f, 300f, H) else RectF(0f, 0f, w / d, h / d)
            val k = minOf(width / area.width(), height / area.height()) * .86f
            canvas.save()
            canvas.translate(width / 2f, height / 2f)
            canvas.scale(k, k)
            canvas.translate(-area.centerX(), -area.centerY())
            canvas.clipRect(area)
            if (inGame) game(canvas)
            window(canvas, 0f, 0f, w, h)
            canvas.restore()
            return
        }
        val (x, y) = place(w / d, h / d)
        val parts = hud.parts()
        // The largest window is the one a finger lands on.
        val main = parts.maxBy { it.width() * it.height() }.let { RectF(x + it.left / d, y + it.top / d, x + it.right / d, y + it.bottom / d) }
        val time = if (moving) (SystemClock.uptimeMillis() - since) % LOOP_MS / LOOP_MS.toFloat() else STILL
        if (style == OverlayStyle.PIP && hud.pip.choice != null && hud.state.settings.markGrid) {
            val flying = moving && time < .35f
            if (searching != flying) {
                searching = flying
                updateMarks(hud.state)
            }
            if (moving) {
                removeCallbacks(demonstrate)
                postDelayed(demonstrate, (((if (flying) .35f else 1f) - time) * LOOP_MS).toLong() + 1)
            }
        }
        canvas.save()
        canvas.clipRect(0, 0, width, height)
        if (turned) {
            canvas.translate(width.toFloat(), 0f)
            canvas.rotate(90f)
        }
        val cut = if (turned) RectF(0f, 0f, W, H) else cut(RectF(x, y, x + w / d, y + h / d))
        val k = (if (turned) height else width) / cut.width()
        canvas.scale(k, k)
        canvas.translate(-cut.left, -cut.top)
        game(canvas)
        if (hud.state.settings.markGrid) marks.draw(canvas)
        when (scene) {
            PreviewScene.Tap -> {
                val at = target(main)
                val done = time > TAP_AT
                chosen(canvas, at, done)
                canvas.saveLayerAlpha(null, 255 * (100 - hud.state.settings.tapFade) / 100)
                window(canvas, x, y, w, h)
                canvas.restore()
                if (done) ring(canvas, at)
                finger(canvas, main, time)
            }
            PreviewScene.Scan -> {
                val line = x - 20f + (w / d + 40f) * ((time - .1f) / .6f).coerceIn(0f, 1f)
                canvas.save()
                canvas.clipRect(line, 0f, W, H)
                window(canvas, x, y, w, h)
                canvas.restore()
                canvas.save()
                canvas.clipRect(0f, 0f, line, H)
                canvas.saveLayerAlpha(null, 60)
                window(canvas, x, y, w, h)
                canvas.restore()
                canvas.restore()
                if (time in .1f.. .7f) {
                    fill.color = 0xFFFAFAFA.toInt()
                    canvas.drawRect(line - 1f, y - 12f, line + 1f, y + h / d + 12f, fill)
                }
            }
            else -> if (hud.locked) {
                canvas.saveLayerAlpha(null, 255 * (100 - hud.state.settings.tapFade) / 100)
                window(canvas, x, y, w, h)
                canvas.restore()
            } else window(canvas, x, y, w, h)
        }
        canvas.restore()
        if (moving && (scene == PreviewScene.Tap || scene == PreviewScene.Scan)) postInvalidateOnAnimation()
    }

    /** The real window at [x]/[y] (layout units), [w]x[h] px large. */
    private fun window(canvas: Canvas, x: Float, y: Float, w: Int, h: Int) {
        canvas.save()
        canvas.translate(x, y)
        canvas.scale(1 / d, 1 / d)
        if (style == OverlayStyle.KLASSISCH) {
            hud.layout(0, 0, w, h)
            hud.draw(canvas)
        } else hud.parts().forEachIndexed { i, r ->
            canvas.save()
            canvas.translate(r.left.toFloat(), r.top.toFloat())
            canvas.clipRect(0, 0, r.width(), r.height())
            hud.drawPart(canvas, i)
            canvas.restore()
        }
        if (hud.locked) {
            val r = hud.lockSpot
            canvas.translate(r.left.toFloat(), r.top.toFloat())
            hud.drawLock(canvas, r.width().toFloat(), r.height().toFloat())
        }
        canvas.restore()
    }

    // Tap through: a finger taps on the window, the brawler underneath is chosen.

    /** The brawler of the list under the middle of the window. */
    private fun target(main: RectF): RectF {
        if (style == OverlayStyle.SPIEL) return cell(1, 2)
        val col = ((main.centerX() - 306f) / 80f).toInt().coerceIn(0, 6)
        val row = ((main.centerY() - 60f) / 56f).toInt().coerceIn(0, 5)
        return cell(col, row)
    }

    private fun cell(col: Int, row: Int) = CELLS[row * 7 + col]

    private fun brawlerAt(r: RectF) = grid.getOrNull(((r.top - 60f) / 56f).roundToInt() * 7 + ((r.left - 306f) / 80f).roundToInt()) ?: "COLT"

    private fun chosen(c: Canvas, at: RectF, done: Boolean) {
        portrait(c, brawlerAt(at), at, 255, "s")
        if (done) portrait(c, brawlerAt(at), box(AREAS.picks[2][0]), 255, "s")
    }

    private fun ring(c: Canvas, at: RectF) {
        fill.style = Paint.Style.STROKE
        fill.strokeWidth = 3f
        fill.color = 0xFFFAFAFA.toInt()
        c.drawRoundRect(at, 6f, 6f, fill)
        fill.style = Paint.Style.FILL
    }

    private fun finger(c: Canvas, main: RectF, time: Float) {
        val at = target(main)
        val e = (time / (TAP_AT - .06f)).coerceIn(0f, 1f).let { 1 - (1 - it) * (1 - it) }
        val out = ((time - .8f) / .15f).coerceIn(0f, 1f)
        val x = at.centerX() + 70f * (1 - e)
        val y = at.centerY() + 90f * (1 - e)
        val after = ((time - TAP_AT) / .16f).coerceIn(0f, 1f)
        val press = if (time in TAP_AT - .06f..TAP_AT + .08f) .82f else 1f
        val seen = 1 - out
        if (after > 0f && after < 1f) {
            fill.style = Paint.Style.STROKE
            fill.strokeWidth = 2.5f
            fill.color = ((230 * (1 - after)).toInt() shl 24) or 0xFFFFFF
            c.drawCircle(x, y, 14f + 26f * after, fill)
            fill.style = Paint.Style.FILL
        }
        fill.color = ((90 * seen).toInt() shl 24) or 0xFFFFFF
        c.drawCircle(x, y, 17f * press, fill)
        fill.color = ((235 * seen).toInt() shl 24) or 0xFFFFFF
        c.drawCircle(x, y, 9f * press, fill)
    }

    private fun box(r: NormRect) = RectF((r.x * W).toFloat(), (r.y * H).toFloat(), ((r.x + r.width) * W).toFloat(), ((r.y + r.height) * H).toFloat())

    private val portraitBounds = RectF()

    private fun portrait(c: Canvas, key: String, r: RectF, alpha: Int = 255, size: String = "b") {
        val b = hud.bitmap("$size:$key") ?: return
        val side = minOf(r.width(), r.height())
        fill.color = (alpha shl 24) or 0xFFFFFF
        fill.isFilterBitmap = true
        portraitBounds.set(r.centerX() - side / 2, r.centerY() - side / 2, r.centerX() + side / 2, r.centerY() + side / 2)
        c.drawBitmap(b, null, portraitBounds, fill)
    }

    private val marks by lazy {
        GridMarks.MarkView(context, W.toInt(), H.toInt(), NormRect(300.0 / W, 54.0 / H, 565.0 / W, 345.0 / H)).apply {
            layout(0, 0, W.toInt(), H.toInt())
        }
    }
    private var grid = LIST
    private var highlighted = emptySet<String>()

    // A schematic grid, not a second screen capture. Use the same tips, scores and painter as Live.
    private fun updateMarks(state: OverlayHudState) {
        val s = state.settings
        if (!s.markGrid || picture) {
            grid = LIST
            highlighted = emptySet()
            return
        }
        val tips = gridTips(state)
        highlighted = tips.keys
        val slots = if (gridOnly) listOf(8, 15, 1, 7, 14, 0, 9, 16) else if (style == OverlayStyle.PIP) listOf(15, 10, 29, 23, 36, 17, 9, 28)
            else listOf(15, 8, 29, 23, 36, 17, 9, 28)
        val cells = mutableMapOf<String, NormRect>()
        val keys = LIST.toMutableList()
        val absent = hud.pip.choice?.key?.takeIf { searching && moving && !isolated }
        if (absent != null) keys.replaceAll { if (it == absent) "SANDY" else it }
        tips.keys.forEachIndexed { index, key ->
            if (key == absent) return@forEachIndexed
            val slot = slots[index]
            val old = keys.indexOf(key)
            if (old >= 0) keys[old] = keys[slot]
            keys[slot] = key
            val r = cell(slot % 7, slot / 7)
            cells[key] = NormRect((r.left / W).toDouble(), (r.top / H).toDouble(), (r.width() / W).toDouble(), (r.height() / H).toDouble())
        }
        grid = keys
        hud.prefetchSmall(tips.keys.toList())
        val shade = when {
            !s.markDim -> GridShade.OFF
            s.seeThrough -> GridShade.DARK
            else -> GridShade.LIGHT
        }
        val origin = if (gridOnly || style != OverlayStyle.PIP) null else {
            val (w, h) = hud.desiredSizePx()
            val (x, y) = place(w / d, h / d)
            NormRect(x.toDouble() / W, y.toDouble() / H, w.toDouble() / d / W, h.toDouble() / d / H)
        }
        val hook = if (origin != null) hud.pip.locate(cells, tips) else null
        marks.update(cells, tips, shade, style = s.markStyle, hook = hook, pip = origin)
    }

    /** The pick screen of the game, only hinted at: our own shapes, no picture of the game. */
    private fun game(c: Canvas) {
        fun box(l: Float, t: Float, r: Float, b: Float, color: Long, radius: Float = 0f) {
            fill.color = color.toInt()
            c.drawRoundRect(l, t, r, b, radius, radius, fill)
        }
        box(0f, 0f, W, H, 0xFF24242C)
        box(0f, 0f, 288f, H, 0xFF17181D)
        for (i in 0..2) box(0f, 50f + i * 75f, 288f, 122f + i * 75f, 0xFF24467E)
        box(0f, 276f, 288f, H, 0xFF6E2A36)
        val snap = hud.state.snapshot
        for (i in 0..5) {
            val r = box(AREAS.picks[i][0])
            box(r.left, r.top, r.right, r.bottom, if (i < 3) 0xFF16305C else 0xFF4A1A24, 5f)
            portrait(c, (if (i < 3) snap?.bluePicks?.getOrNull(i) else snap?.redPicks?.getOrNull(i - 3)) ?: continue, r)
        }
        box(312f, 8f, 480f, 40f, 0xFF6B45B8, 6f)
        for (row in 0..5) for (col in 0..6) {
            val r = cell(col, row)
            box(r.left, r.top, r.right, r.bottom, 0xFF383844, 6f)
            // Quieter than the window: this is only the game behind it.
            grid.getOrNull(row * 7 + col)?.let { portrait(c, it, r, if (it in highlighted) 255 else 150, "s") }
        }
    }

    companion object {
        const val W = 865f
        const val H = 399f
        private val CELLS = Array(42) { i ->
            val x = 306f + (i % 7) * 80f
            val y = 60f + (i / 7) * 56f
            RectF(x, y, x + 74f, y + 50f)
        }
        private val BLUE = listOf("MANDY", "MAX")
        private val RED = listOf("NAJIA", "BERRY")

        /** Where the picks, bans and the map name lie on a phone. */
        private val AREAS = DraftAreas(
            listOf(
                listOf(NormRect(0.0488, 0.1369, 0.0856, 0.1489), NormRect(0.3269, 0.2297, 0.0263, 0.0642)),
                listOf(NormRect(0.0488, 0.3278, 0.0856, 0.1489), NormRect(0.3269, 0.4205, 0.0263, 0.0642)),
                listOf(NormRect(0.0488, 0.5177, 0.0856, 0.1489), NormRect(0.3269, 0.6104, 0.0263, 0.0642)),
                listOf(NormRect(0.0739, 0.7584, 0.0671, 0.1302), NormRect(0.1204, 0.8627, 0.0280, 0.0499)),
                listOf(NormRect(0.1583, 0.7584, 0.0724, 0.1302), NormRect(0.2101, 0.8627, 0.0280, 0.0499)),
                listOf(NormRect(0.2471, 0.7584, 0.0671, 0.1302), NormRect(0.2936, 0.8627, 0.0280, 0.0499)),
            ),
            listOf(
                NormRect(0.2994, 0.1512, 0.0494, 0.0829), NormRect(0.2944, 0.3420, 0.0494, 0.0829), NormRect(0.2891, 0.5319, 0.0494, 0.0829),
                NormRect(0.0838, 0.8850, 0.0453, 0.0936), NormRect(0.1718, 0.8850, 0.0453, 0.0936), NormRect(0.2595, 0.8850, 0.0453, 0.0936),
            ),
            NormRect(0.4158, 0.0157, 0.1736, 0.0874)
        )

        /** The list of brawlers behind the window, without those already picked. */
        private val LIST = listOf(
            "SHELLY", "NITA", "COLT", "BULL", "BROCK", "ELPRIMO", "BARLEY", "POCO", "ROSA", "JESSIE", "DYNAMIKE", "TICK", "8BIT", "RICO",
            "DARRYL", "PENNY", "CARL", "JACKY", "GUS", "BO", "EMZ", "STU", "PIPER", "PAM", "FRANK", "BIBI", "BEA", "NANI",
            "EDGAR", "GRIFF", "GROM", "BONNIE", "GALE", "COLETTE", "BELLE", "ASH", "LOLA", "SAM", "MANDY", "MAISIE", "HANK", "PEARL",
        )
        private const val LOOP_MS = 4_200L
        private const val TAP_AT = .42f
        /** Without animations: the moment in which the picture explains itself. */
        private const val STILL = .5f

        internal fun example(s: SlengineSettings, scene: PreviewScene): OverlayHudState {
            if (scene == PreviewScene.Team) {
                // Deliberately synthetic: one enemy pick remains before our two teammate slots.
                // Feed the actual live HUD path, with no server answer or fake odds.
                val before = DraftSnapshot("BELLESROCK", "Belle's Rock", "KNOCKOUT", DraftPhase.PICK,
                    TeamColor.BLUE, listOf("MANDY"), listOf("NAJIA"), emptyList(), myBlueSlot = 0)
                val after = before.copy(redPicks = listOf("NAJIA", "BERRY"))
                val demo = OverlayHudState(isLiveActive = true, strictLiveAdvice = true, snapshot = before, settings = s)
                return demo.copy(quickTeam = com.slesdrafts.slengine.engine.QuickTeam(before.changeSignature, after,
                    listOf("MAX", "COLT"), requestKey = com.slesdrafts.slengine.engine.adviceRequestKey(demo, after)))
            }
            val ban = scene == PreviewScene.Ban
            val blue = if (ban) emptyList() else if (scene == PreviewScene.Next) BLUE.take(1) else BLUE
            val red = if (ban) emptyList() else RED
            val bans = if (ban) listOf("MORTIS", "CROW", "EDGAR") else emptyList()
            val snap = DraftSnapshot("BELLESROCK", "Belle's Rock", "KNOCKOUT", if (ban) DraftPhase.BAN else DraftPhase.PICK, TeamColor.BLUE, blue, red,
                bans, bans.take(2), bans.drop(2), myBlueSlot = blue.size.coerceAtMost(2))
            fun pick(key: String, win: Double, after: Double, why: String, next: String) = PickRecommendation(
                key, BrawlerCatalog.displayName(key), win, win, listOf(why), chanceAfter = after, nextPicks = listOf(next to false))
            val vince = pick("VINCE", .604, .622, tx("stark auf dieser Map", "strong on this map"), "BROCK")
            val colt = pick("COLT", .596, .601, tx("passt zum Team", "fits the team"), "BROCK")
            val byron = pick("BYRON", .583, .588, tx("kontert Najia", "counters Najia"), "VINCE")
            val picks = when {
                ban -> emptyList()
                scene == PreviewScene.Next -> listOf(pick("MAX", .598, .611, tx("passt zum Team", "fits the team"), "BROCK"), colt, byron)
                else -> listOf(vince, colt, byron)
            }
            val best = if (!ban) emptyList() else listOf("BROCK", "VINCE", "NAJIA", "BERRY").map { BanRecommendation(it, BrawlerCatalog.displayName(it), tx("stark auf dieser Map", "strong on this map"), .2) }
            val history = listOf(
                PickHistoryEntry("MANDY", TeamColor.BLUE, 1, PickGrade.BRILL, 1, 2.1, null, .0, .521),
                PickHistoryEntry("NAJIA", TeamColor.RED, 2, PickGrade.OK, 5, 1.4, null, .02, .507),
                PickHistoryEntry("BERRY", TeamColor.RED, 3, PickGrade.UNG, 9, -4.4, "BROCK", .044, .552),
                PickHistoryEntry("MAX", TeamColor.BLUE, 4, PickGrade.BEST, 1, 2.6, null, .0, .561),
            )
            val demo = OverlayHudState(isLiveActive = true, strictLiveAdvice = true, snapshot = snap,
                pickHistory = history.take(blue.size + red.size), settings = s)
            return demo.copy(evaluation = SlengineEvaluation("BELLESROCK", if (ban) .5 else if (scene == PreviewScene.Next) .552 else .561, .9,
                snap.currentTurnTeam ?: TeamColor.BLUE, picks, best,
                requestKey = com.slesdrafts.slengine.engine.adviceRequestKey(demo, snap)))
        }
    }
}
