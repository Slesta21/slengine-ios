package com.slesdrafts.slengine.service

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.ColorUtils
import com.slesdrafts.slengine.R
import com.slesdrafts.slengine.model.BrawlerCatalog
import com.slesdrafts.slengine.model.DraftPhase
import com.slesdrafts.slengine.model.FigureCatalog
import com.slesdrafts.slengine.model.OverlayStyle
import com.slesdrafts.slengine.model.PickGrade
import com.slesdrafts.slengine.model.PickHistoryEntry
import com.slesdrafts.slengine.model.TeamColor
import com.slesdrafts.slengine.model.tx
import com.slesdrafts.slengine.ui.Glyph
import com.slesdrafts.slengine.vision.core.DraftAreas
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * One more window of the overlay. A window catches every touch in its rectangle, also where it is transparent; so
 * a shape that is no rectangle consists of several windows, and all of them show their part of the same picture.
 */
@SuppressLint("ViewConstructor")
internal class HudPart(private val hud: FloatingHudView, val index: Int) : View(hud.context) {
    override fun onDraw(canvas: Canvas) = hud.drawPart(canvas, index)

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean = hud.touchPart(event, index)
}

/** The one place that still reacts while taps go through the window: makes it usable again. */
internal class HudLock(private val hud: FloatingHudView) : View(hud.context) {
    override fun onDraw(canvas: Canvas) = hud.drawLock(canvas, width.toFloat(), height.toFloat())

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_UP) {
            performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
            hud.actions.tapThrough()
        }
        return true
    }
}

/** A suggestion as the styles show it. */
internal class HudMove(
    val key: String, val name: String, val partner: String?, val partnerName: String?,
    /** "+4,2" from the view of the team at the pick; "Ban" in the ban phase. */
    val gain: String, val value: Double, val color: Int,
    /** Chance of Blue after it, null in the ban phase. */
    val chance: Int?,
    val replies: List<String>, val reason: String,
) {
    val keys get() = listOfNotNull(key, partner)
    /** As many as [keys]. */
    val names get() = listOfNotNull(name, partner?.let { partnerName?.ifEmpty { null } ?: BrawlerCatalog.displayName(it) })
}

internal class HudModel(
    val mode: Mode, val title: String, val sub: String, val tag: String, val tagColor: Int,
    val enemy: Boolean, val blue: Int, val moves: List<HudMove>, val counter: String?, val calculating: Boolean = false,
    /** What the counter costs, "−5,1". */
    val counterCost: String = "",
) {
    enum class Mode { WAIT, BAN, PICK, DONE }

    val top get() = moves.first()
}

/**
 * The selectable looks of the floating window besides the classic card. Everything is laid out in dp; [FloatingHudView]
 * scales the canvas. What a style shows comes from [HudModel], so all of them know every state of a draft.
 */
internal class HudStyles(private val hud: FloatingHudView) {
    private class Hit(val r: RectF, val act: () -> Unit)
    private class Col(val w: Float, val draw: (RectF) -> Unit)
    private class Item(val r: RectF, val draw: () -> Unit)

    private val bg = Color.parseColor("#FF0A0A0A")
    private val el = Color.parseColor("#FF1F1F22")
    private val white = Color.parseColor("#FFFAFAFA")
    private val ink = Color.parseColor("#FF0A0A0A")
    private val muted = Color.parseColor("#FFB4B4BC")
    private val line = Color.parseColor("#2EFFFFFF")
    private val blue = Color.parseColor("#FF5B9BFF")
    private val red = Color.parseColor("#FFFF6B81")
    private val green = Color.parseColor("#FF3ECF8E")
    private val yellow = Color.parseColor("#FFFFC94D")

    private fun face(id: Int, fallback: Int): Typeface =
        runCatching { ResourcesCompat.getFont(hud.context, id) }.getOrNull() ?: Typeface.create(Typeface.SANS_SERIF, fallback)
    private val heavy = face(R.font.inter_800, Typeface.BOLD)
    private val bold = face(R.font.inter_700, Typeface.BOLD)
    private val arcade by lazy { face(R.font.lilita_one, Typeface.BOLD) }

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val image = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val type = Paint(Paint.ANTI_ALIAS_FLAG).apply { fontFeatureSettings = "tnum" }
    private lateinit var c: Canvas
    private val hits = ArrayList<Hit>()

    var menuOpen = false
        private set
    /** The menu shows minus and plus. */
    private var sizing = false
    private val closeMenu = Runnable { setMenu(false) }
    /** Style "Cards": 0 suggestions, 1 what happens next, 2 duels. */
    private var card = hud.prefs.getInt("hud_card", 0).coerceIn(0, 2)

    /** Places of the draft on the screen, for the style "In game". */
    var areas: DraftAreas? = null

    private val style get() = hud.state.settings.overlayStyle
    /** Brawlers are written next to their pictures. */
    private val named get() = hud.state.settings.overlayNames
    /** The suggestion is a full-body figure. */
    private val figures get() = hud.state.settings.overlayFigures
    private val colors get() = hud.state.settings.overlayColors
    /** The figure leans out of the tile of its flat icon. */
    private val mix get() = figures && hud.state.settings.overlayMix
    private val fresh: PickHistoryEntry? get() = hud.freshGrade

    // ── What to show ──

    private var modelOf: Any? = null
    private var cached: HudModel? = null

    fun model(): HudModel {
        val s = hud.state
        cached?.let { if (modelOf === s) return it }
        return build().also { cached = it; modelOf = s }
    }

    private fun build(): HudModel {
        val s = hud.state
        val snap = s.snapshot
        val eval = s.evaluation?.takeIf { snap != null && it.mapKey == snap.mapKey }
        val blueNow = eval?.bluePercent ?: 50
        if (snap?.phase == DraftPhase.FINISHED && eval != null) {
            val set = eval.bo3BlueSetPercent
            return HudModel(HudModel.Mode.DONE, hud.verdict(set), "", "", white, false, set, emptyList(), null)
        }
        val ban = snap?.phase == DraftPhase.BAN
        val same = eval != null && (ban || eval.activeTeam == snap!!.currentTurnTeam)
        if (!same || (if (ban) eval!!.bans.isEmpty() else eval!!.picks.isEmpty())) {
            val (title, sub, busy) = hud.waiting()
            return HudModel(HudModel.Mode.WAIT, title, sub, "", white, false, blueNow, emptyList(), null, busy)
        }
        if (ban) {
            val moves = eval!!.bans.take(3).map { HudMove(it.key, it.displayName, null, null, tx("Ban", "Ban"), 0.0, red, null, emptyList(), it.reason.substringBefore(" · ")) }
            return HudModel(HudModel.Mode.BAN, tx("Ban-Phase", "Ban Phase"), "${snap!!.bans.size.coerceAtMost(6)}/6", tx("Ban-Phase", "Ban Phase"), red, false, blueNow, moves, null)
        }
        val enemy = eval!!.activeTeam == TeamColor.RED
        val before = if (enemy) 1.0 - eval.blueWinChance else eval.blueWinChance
        val duo = snap!!.isDoublePickTurn
        val moves = eval.picks.take(if (style == OverlayStyle.STRATEGE) 4 else 3).map {
            val v = com.slesdrafts.slengine.model.pointsOf(eval.picks, it, before)
            val alt = it !== eval.picks.first()
            val g = hud.formatPoints(v)
            HudMove(
                it.key, it.displayName, if (duo) it.partnerKey?.takeIf(String::isNotEmpty) else null, if (duo && !it.partnerKey.isNullOrEmpty()) it.partnerName else null,
                g, v * 100, if (alt) (if (v <= -0.03) red else white) else if (enemy) red else if (g.startsWith("+")) green else if (g.startsWith("\u2212")) red else white,
                if (enemy) 100 - it.winPercent else it.winPercent, it.replies, if (eval.poolMissed && !alt) hud.poolMissedText(eval) else it.reasons.firstOrNull() ?: "",
            )
        }
        val mate = !enemy && snap.myBlueSlot != null && !snap.isMyOwnPickTurn
        return HudModel(
            HudModel.Mode.PICK,
            if (enemy) tx("Gegner am Zug", "Enemy turn") else if (mate) tx("Mate am Zug", "Teammate's turn") else eval.pool?.takeIf { !eval.poolMissed }?.let { if (it.power11 && it.favorites) tx("Favorit mit P11", "Favorite with P11") else if (it.favorites) tx("Dein Favorit", "Your favorite") else tx("Dein Power 11", "Your Power 11") } ?: tx("Du bist dran", "Your turn"), "",
            if (enemy) tx("Gegner", "Enemy") else if (mate) "Mate" else eval.pool?.let { if (eval.poolMissed) tx("Alle", "All") else hud.poolTag(it) } ?: tx("Du", "YOU"), if (enemy) red else if (mate) blue else white,
            enemy, blueNow, moves, eval.openCounter(eval.picks.first(), snap)?.counterKey,
            counterCost = eval.openCounter(eval.picks.first(), snap)?.let { hud.formatPoints(-kotlin.math.abs(it.costPoints) / 100.0) } ?: "",
        )
    }

    private val duo get() = model().moves.firstOrNull()?.partner != null

    /** While a brawler is selected in the game: that one with its rating first, then the suggestions. */
    private fun shown(): HudModel {
        val m = model()
        val (key, rating) = hud.hovered() ?: return m
        if (m.mode != HudModel.Mode.PICK) return m
        val it = HudMove(key, BrawlerCatalog.displayName(key), null, null, hud.formatPoints(rating.second), rating.second * 100, rating.first.colorHex.toInt(), null, emptyList(), gradeText(rating.first))
        return HudModel(m.mode, m.title, "", tx("Auswahl", "Selected"), if (m.enemy) red else white, m.enemy, m.blue, listOf(it) + m.moves, null)
    }
    /** Never replace a ready recommendation with the previous pick's grade. */
    private val interlude get() = style == OverlayStyle.UEBERTRAGUNG && fresh != null && model().mode == HudModel.Mode.WAIT
    /** Notices that replace the content; a pick that merely cannot be read only colours the menu dots. */
    private val notice get() = hud.state.notice?.takeIf { it.canMove || it.blocking }

    // ── Size and windows ──

    /** "In game" lies over the whole screen and consists of many small windows. */
    val wholeScreen get() = style == OverlayStyle.SPIEL

    fun size(): Pair<Float, Float> = when (style) {
        OverlayStyle.PIP -> 154f to 88f
        OverlayStyle.SOCKEL -> 556f to blockH()
        OverlayStyle.INSEL -> 352f to blockH()
        OverlayStyle.FUGE -> 178f to 319f
        OverlayStyle.KARTEN -> 300f to 200f
        OverlayStyle.STRATEGE -> 368f to 212f
        else -> 565f to (if (interlude) 288f else if (model().mode == HudModel.Mode.DONE) 304f else 124f)
    }

    private fun blockW(): Float {
        val big = style == OverlayStyle.SOCKEL
        return if (shown().moves.firstOrNull()?.partner != null || model().mode == HudModel.Mode.DONE) (if (big) 142f else 113f) else if (big) 80f else 74f
    }
    private fun blockH() = if (style == OverlayStyle.SOCKEL) (if (figures) 100f else 74f) else if (figures) 116f else 94f
    /** The flat bar beside the block: at the bottom edge in the dock, near the middle in the island. */
    private fun barY() = if (style == OverlayStyle.SOCKEL) blockH() - 43f else if (figures) 42f else 31f
    private fun barH() = if (style == OverlayStyle.SOCKEL) 43f else 44f

    /** [w]×[h] = the whole area in dp (only "In game" needs it). */
    fun parts(w: Float, h: Float): List<RectF> = when (style) {
        OverlayStyle.PIP -> listOf(RectF(0f, 0f, 154f, 88f))
        OverlayStyle.SOCKEL -> blockW().let { listOf(RectF(it, barY(), 556f, blockH()), RectF(0f, 0f, it, blockH())) }
        OverlayStyle.INSEL -> blockW().let { listOf(RectF(it, barY(), 352f, barY() + barH()), RectF(0f, 0f, it, blockH())) }
        OverlayStyle.FUGE -> listOf(RectF(41f, 44f, 178f, 132f), RectF(0f, 0f, 41f, 319f))
        OverlayStyle.KARTEN -> listOf(RectF(0f, 0f, 300f, 200f))
        OverlayStyle.STRATEGE -> listOf(RectF(0f, 0f, 368f, 212f))
        OverlayStyle.SPIEL -> inGame(w, h).map { it.r }
        else -> if (interlude) listOf(RectF(0f, 150f, 565f, 288f), RectF(10f, 0f, 226f, 150f))
            else if (model().mode == HudModel.Mode.DONE) listOf(RectF(0f, 0f, 565f, 304f))
            else listOf(RectF(0f, 28f, 565f, 124f), RectF(0f, 0f, tabsW(), 28f))
    }

    // ── Touch ──

    fun tap(x: Float, y: Float) {
        val hit = hits.lastOrNull { it.r.contains(x, y) }
        when {
            hit != null -> hit.act()
            fresh != null -> hud.endMessage()
            else -> setMenu(!menuOpen)
        }
    }

    fun setMenu(open: Boolean) {
        hud.removeCallbacks(closeMenu)
        if (open) hud.postDelayed(closeMenu, 6_000L)
        sizing = false
        if (menuOpen == open) return
        menuOpen = open
        hud.relayout()
        if (style == OverlayStyle.PIP) hud.pip.onMenuChanged?.invoke()
        hud.invalidate()
    }

    private fun keepMenu(act: () -> Unit): () -> Unit = { hud.removeCallbacks(closeMenu); hud.postDelayed(closeMenu, 6_000L); act() }

    // ── Drawing ──

    fun draw(canvas: Canvas, w: Float, h: Float) {
        c = canvas
        hits.clear()
        menuAt = null
        when (style) {
            OverlayStyle.PIP -> pip()
            OverlayStyle.SOCKEL, OverlayStyle.INSEL -> block()
            OverlayStyle.FUGE -> rail()
            OverlayStyle.KARTEN -> cards()
            OverlayStyle.STRATEGE -> plan()
            OverlayStyle.SPIEL -> inGame(w, h).forEach { it.draw() }
            else -> if (interlude) interlude(fresh!!) else if (model().mode == HudModel.Mode.DONE) endScreen() else band()
        }
        hud.motion.landing(canvas, 1f)
    }

    // Small helpers, all in dp.

    private fun pip() {
        val bounds = RectF(0f, 0f, 154f, 88f)
        if (menuOpen) return menu(bounds)
        notice?.let { return drawNotice(bounds, it) }
        val m = model()
        val guide = hud.pip
        if (m.mode == HudModel.Mode.DONE) {
            box(RectF(0f, 20f, 154f, 68f), 12f, bg)
            text(m.title, 62f, 44f, 17f, white, Paint.Align.CENTER, 114f)
            dots(136f, 44f)
            return
        }
        val label = guide.choice?.label(guide.found) ?: m.title
        val bubble = RectF(2f, 29f, 85f, 59f)
        val tail = shape("M80 37 L92 44 L80 51 Z")
        stroke.strokeJoin = Paint.Join.ROUND
        stroke.strokeWidth = 4f
        stroke.color = ink
        c.drawPath(tail, stroke)
        c.drawRoundRect(bubble, 8f, 8f, stroke)
        fill.color = white
        c.drawPath(tail, fill)
        c.drawRoundRect(bubble, 8f, 8f, fill)
        text(label, bubble.centerX(), 44f, 15f, ink, Paint.Align.CENTER, 76f, .63f, arcade)
        dots(43f, 15f)
        guide.draw(c)
    }

    private fun box(r: RectF, radius: Float, color: Int, border: Int = 0) {
        fill.color = color
        c.drawRoundRect(r, radius, radius, fill)
        if (border != 0) {
            stroke.color = border
            stroke.strokeWidth = 1f
            c.drawRoundRect(RectF(r.left + .5f, r.top + .5f, r.right - .5f, r.bottom - .5f), radius, radius, stroke)
        }
    }

    /** Text centred on [cy]; shrinks to [low] of its size before it is cut. Returns its width. */
    private fun text(s: String, x: Float, cy: Float, size: Float, color: Int, align: Paint.Align = Paint.Align.LEFT, room: Float = 999f, low: Float = .72f, face: Typeface = heavy, counts: Boolean = false): Float {
        type.typeface = face
        type.color = color
        type.textAlign = align
        type.textSize = size
        type.letterSpacing = if (size >= 20f) -.045f else -.015f
        var t = s
        while (type.measureText(t) > room && type.textSize > size * low) type.textSize -= .25f
        if (type.measureText(t) > room) {
            while (t.length > 1 && type.measureText("$t…") > room) t = t.dropLast(1)
            t = t.trimEnd() + "…"
        }
        val w = type.measureText(t)
        if (counts) c.drawText(t, x, cy + type.textSize * .36f, type) else hud.motion.text(c, t, x, cy + type.textSize * .36f, type, 1f)
        return w
    }

    private fun width(s: String, size: Float, face: Typeface = heavy): Float {
        type.typeface = face
        type.textSize = size
        type.letterSpacing = if (size >= 20f) -.045f else -.015f
        return type.measureText(s)
    }

    private fun picture(key: String, clip: Path, r: RectF, focusY: Float = .3f, alpha: Int = 255, radius: Float = 0f, skew: Float = 0f, own: Boolean = false) {
        val k = BrawlerCatalog.canonicalKey(key)
        // Cut to a band the frame would be lost, so there it stays the plain picture.
        val bmp = if (skew == 0f) hud.portrait(k) else hud.bitmap("b:$k")
        c.save()
        c.clipPath(clip)
        if (alpha > 0) c.drawColor(el)
        if (bmp != null) hud.motion.portrait(c, bmp, HudMotion.Place(r, radius, skew, focusY, own = own), 1f, alpha)
        else text(k.take(2), r.centerX(), r.centerY(), min(r.height(), r.width()) * .34f, muted, Paint.Align.CENTER)
        c.restore()
    }

    private fun icon(key: String, r: RectF, radius: Float = r.width() * .24f, ring: Int = 0, alpha: Int = 255, own: Boolean = false) {
        picture(key, Path().apply { addRoundRect(r, radius, radius, Path.Direction.CW) }, r, .3f, alpha, radius, own = own)
        if (ring != 0) {
            stroke.color = ring
            stroke.strokeWidth = 1.6f
            c.drawRoundRect(r, radius, radius, stroke)
        }
    }

    /**
     * The full-body figure on the lower edge of [r], all brawlers in the same scale. With [zoom] above 1 it comes closer
     * and the legs end at the edge. False until its picture is loaded: then the caller shows the portrait.
     */
    /**
     * A full figure standing on the lower edge of [r]. With [out] it fills the whole height, and the ground behind it
     * begins that much lower: the head looks out of it a little. [ground]: draw such a ground even without a colour.
     */
    private fun figure(key: String, r: RectF, zoom: Float = 1f, tile: Boolean = mix || colors, out: Float = 0f, ground: Boolean = false): Boolean {
        val k = BrawlerCatalog.canonicalKey(key)
        val bmp = hud.bitmap("f:$k") ?: return false
        val f = FigureCatalog.of(k) ?: return false
        hud.motion.figure(Triple(bmp, f, if (tile) hud.iconColor(k) else if (ground) el else null), r.centerX(), r.bottom, 1f) { (b, f, color), a ->
            if (color != null && mix) return@figure drawMix(c, b, f, color, r, a, fill, image)
            if (color != null) {
                fill.color = color
                fill.alpha = (a * 255).toInt()
                c.drawRoundRect(RectF(r.left + 1f, r.top + max(1f, out), r.right - 1f, r.bottom - 1f), 9f, 9f, fill)
                fill.alpha = 255
            }
            var s = min(r.height() / max(610f, f.height), r.width() * 1.15f / f.width) * zoom
            if (out > 0f) s = max(s, min(r.height() / f.height, r.width() * 1.3f / f.width))
            val top = r.bottom - min(r.height(), f.height * s)
            image.alpha = (a * 255).toInt()
            c.save()
            c.clipRect(r.centerX() - 200f, r.top - 200f, r.centerX() + 200f, r.bottom)
            c.drawBitmap(b, null, RectF(r.centerX() - f.width * s / 2, top, r.centerX() + f.width * s / 2, top + f.height * s), image)
            c.restore()
            image.alpha = 255
        }
        return true
    }

    /** The bans so far: three places per team, blue first. In one row or, with [rows], one row per team. */
    private fun banned(x: Float, y: Float, s: Float, gap: Float, rows: Boolean, skew: (Float) -> Float = { 0f }) {
        val snap = hud.state.snapshot ?: return
        listOf(snap.blueBans to blue, snap.redBans to red).forEachIndexed { t, (list, color) ->
            for (i in 0..2) {
                val top = if (rows) y + t * (s + gap) else y
                val left = x + i * (s + gap) + (if (rows) 0f else t * (3 * (s + gap) + gap)) + skew(top + s / 2)
                val r = RectF(left, top, left + s, top + s)
                val key = list.getOrNull(i)
                if (key != null) icon(key, r, s * .26f, color)
                else {
                    box(r, s * .26f, el)
                    stroke.color = ColorUtils.setAlphaComponent(color, 110)
                    stroke.strokeWidth = 1.2f
                    c.drawRoundRect(r, s * .26f, s * .26f, stroke)
                }
            }
        }
    }

    private fun square(cx: Float, cy: Float, s: Float) = RectF(cx - s / 2, cy - s / 2, cx + s / 2, cy + s / 2)
    private fun round(key: String, cx: Float, cy: Float, d: Float, ring: Int) = icon(key, square(cx, cy, d), d / 2, ring)

    /** One or two icons next to each other, overlapping a little, centred on [cx]. */
    private fun pair(m: HudMove, cx: Float, cy: Float, s: Float, back: Int = bg) {
        val step = s - 4f
        val x0 = cx - (s + (m.keys.size - 1) * step) / 2
        m.keys.forEachIndexed { i, k ->
            val r = RectF(x0 + i * step, cy - s / 2, x0 + i * step + s, cy + s / 2)
            if (i > 0) box(RectF(r.left - 2, r.top - 2, r.right + 2, r.bottom + 2), s * .3f, back)
            icon(k, r)
        }
    }

    private fun tag(m: HudModel, x: Float, y: Float, room: Float = 90f) {
        if (m.tag.isEmpty()) return
        val w = min(room, width(m.tag, 10f) + 9f)
        box(RectF(x, y, x + w, y + 14f), 5f, m.tagColor)
        text(m.tag, x + w / 2, y + 7f, 10f, ink, Paint.Align.CENTER, w - 4f, .6f)
    }

    private fun rule(x: Float, y0: Float, y1: Float) {
        fill.color = line
        c.drawRect(x - .5f, y0, x + .5f, y1, fill)
    }

    private fun gradeText(h: PickGrade) = h.label(hud.state.settings.english)

    /** Three dots: a tap opens the buttons. Yellow while a pick cannot be read. */
    /** Middle of the menu button in the last picture; the lock takes its place. */
    var menuAt: Pair<Float, Float>? = null
        private set

    private fun dots(cx: Float, cy: Float, vertical: Boolean = false) {
        menuAt = cx to cy
        if (hud.locked) return
        fill.color = if (hud.state.notice != null) yellow else muted
        for (i in -1..1) c.drawCircle(cx + if (vertical) 0f else i * 6f, cy + if (vertical) i * 6f else 0f, 1.7f, fill)
    }

    /** Chances that count up or down to their new value. */
    private fun blueOf(m: HudModel) = hud.motion.roll("blue", m.blue)
    private fun chance(v: Int) = hud.motion.roll("chance", v)

    private fun percent(v: Int, x: Float, cy: Float, size: Float, color: Int, align: Paint.Align = Paint.Align.LEFT) = text("$v%", x, cy, size, color, align, counts = true)

    // Shared contents

    /** Buttons over [r]: only Power 11, favourites, next look, put aside, end Live. */
    private fun menu(r: RectF, radius: Float = 10f) {
        box(r, radius, bg, line)
        hits.add(Hit(RectF(r)) {})
        val s = hud.state
        if (sizing) {
            val w = r.width() / 3
            val less = RectF(r.left, r.top, r.left + w, r.bottom)
            val more = RectF(r.right - w, r.top, r.right, r.bottom)
            button(less, Glyph.Minus, false)
            button(more, Glyph.Plus, false)
            percent(style.percentOf(hud.scale), r.centerX(), r.centerY(), 15f, white, Paint.Align.CENTER)
            hits.add(Hit(RectF(less.right, r.top, more.left, r.bottom)) { setMenu(false) })
            hits.add(Hit(less, keepMenu { hud.step(-1) }))
            hits.add(Hit(more, keepMenu { hud.step(1) }))
            return
        }
        class Button(val glyph: Glyph?, val on: Boolean, val act: () -> Unit)
        val list = ArrayList<Button>()
        if (s.account?.ownedP11Keys?.isNotEmpty() == true) list.add(Button(null, s.settings.onlyPower11, keepMenu(hud.actions.p11)))
        if (s.settings.favoriteBrawlerKeys.isNotEmpty()) list.add(Button(Glyph.Star, s.settings.onlyFavorites, keepMenu(hud.actions.favorites)))
        list.add(Button(Glyph.Grow, false, keepMenu { sizing = true; hud.invalidate() }))
        list.add(Button(Glyph.Swap, false) { setMenu(false); hud.actions.nextStyle() })
        list.add(Button(Glyph.Lock, false) { setMenu(false); hud.actions.tapThrough() })
        list.add(Button(Glyph.Minus, false) { setMenu(false); hud.setMinimized(true) })
        list.add(Button(Glyph.Close, hud.closeArmed, keepMenu { hud.pressClose() }))
        if (hud.closeArmed) {
            val w = min(46f, r.width() * .3f)
            val b = RectF(r.right - w, r.top, r.right, r.bottom)
            val label = tx("Nochmal tippen beendet Live", "Tap again to stop Live")
            if (r.width() < 200f) lines(label, r.left + 9f, r.centerY(), 12f, b.left - r.left - 13f, white) else text(label, r.left + 12f, r.centerY(), 13f, white, room = b.left - r.left - 18f)
            button(b, Glyph.Close, true)
            hits.add(Hit(b, list.last().act))
            return
        }
        val rows = if (r.height() >= 80f && r.width() / list.size < 40f) 2 else 1
        val perRow = (list.size + rows - 1) / rows
        list.forEachIndexed { i, b ->
            val w = r.width() / perRow
            val h = r.height() / rows
            val cell = RectF(r.left + (i % perRow) * w, r.top + (i / perRow) * h, r.left + (i % perRow + 1) * w, r.top + (i / perRow + 1) * h)
            button(cell, b.glyph, b.on)
            hits.add(Hit(cell, b.act))
        }
    }

    private fun button(cell: RectF, glyph: Glyph?, on: Boolean) {
        val s = min(cell.width(), cell.height()) - 8f
        val r = RectF(cell.centerX() - min(cell.width() - 6f, 44f) / 2, cell.centerY() - s / 2, cell.centerX() + min(cell.width() - 6f, 44f) / 2, cell.centerY() + s / 2)
        box(r, 9f, if (on) white else el)
        if (glyph == null) text("P11", r.centerX(), r.centerY(), 12f, if (on) ink else white, Paint.Align.CENTER) else glyph(glyph, r.centerX(), r.centerY(), 18f, if (on) ink else white)
    }

    private val glyphs = HashMap<String, Path>()
    private fun shape(d: String) = glyphs.getOrPut(d) { androidx.core.graphics.PathParser.createPathFromPathData(d) }

    private fun glyph(g: Glyph, cx: Float, cy: Float, size: Float, color: Int) {
        val p = if (g.filled) fill else stroke
        p.color = color
        stroke.strokeWidth = 2.1f
        stroke.strokeCap = Paint.Cap.ROUND
        stroke.strokeJoin = Paint.Join.ROUND
        c.save()
        c.translate(cx - size / 2, cy - size / 2)
        c.scale(size / 24f, size / 24f)
        c.drawPath(shape(g.d), p)
        c.restore()
        stroke.strokeCap = Paint.Cap.BUTT
        stroke.strokeJoin = Paint.Join.MITER
    }

    private fun gradeIcon(g: PickGrade, cx: Float, cy: Float, size: Float, color: Int = g.colorHex.toInt()) {
        val p = if (g.stroked) stroke else fill
        p.color = color
        stroke.strokeWidth = 2f
        stroke.strokeCap = Paint.Cap.ROUND
        c.save()
        c.translate(cx - size / 2, cy - size / 2)
        c.scale(size / 12f, size / 12f)
        c.drawPath(shape(g.icon), p)
        c.restore()
        stroke.strokeCap = Paint.Cap.BUTT
    }

    /** Up to three lines, broken at spaces, centred on [cy]. */
    private fun lines(s: String, x: Float, cy: Float, size: Float, room: Float, color: Int, limit: Int = 3) {
        val out = arrayListOf("")
        for (word in s.split(" ")) {
            val next = (out.last() + " " + word).trim()
            if (width(next, size) <= room || out.last().isEmpty() || out.size == limit) out[out.size - 1] = next else out.add(word)
        }
        val h = size * 1.22f
        out.forEachIndexed { i, l -> text(l, x, cy + (i - (out.size - 1) / 2f) * h, size, color, room = room) }
    }

    private fun drawNotice(r: RectF, n: HudNotice, radius: Float = 10f) {
        box(r, radius, bg, Color.parseColor("#99FFC94D"))
        if (n.canMove) hits.add(Hit(RectF(r)) { hud.actions.moveAside() })
        val label = tx("Verschieben", "Move")
        val button = if (n.canMove) width(label, 12f) + 20f else 0f
        if (r.width() < 200f) {
            lines(hud.noticeTitle(n), r.left + 10f, r.top + (if (n.canMove) 26f else r.height() / 2), 12.5f, r.width() - 18f, white)
            if (n.canMove) RectF(r.left + 8f, r.bottom - 36f, r.right - 8f, r.bottom - 8f).let { box(it, 8f, white); text(label, it.centerX(), it.centerY(), 12f, ink, Paint.Align.CENTER, it.width() - 8f) }
            return
        }
        glyph(Glyph.EyeOff, r.left + 19f, r.centerY(), 20f, yellow)
        val room = r.width() - 36f - button - 14f
        if (width(hud.noticeTitle(n), 11f) > room) {
            lines(hud.noticeTitle(n), r.left + 36f, r.centerY(), 12f, room, white, 2)
        } else {
            text(hud.noticeTitle(n), r.left + 36f, r.centerY() - 8f, 13f, white, room = room)
            text(hud.noticeHint(n), r.left + 36f, r.centerY() + 9f, 10.5f, muted, room = room, face = bold)
        }
        if (n.canMove) RectF(r.right - button - 7f, r.centerY() - 15f, r.right - 7f, r.centerY() + 15f).let { box(it, 8f, white); text(label, it.centerX(), it.centerY(), 12f, ink, Paint.Align.CENTER) }
    }

    /** Rating of the pick just made; [r] has room for two or three lines. */
    private fun message(r: RectF, h: PickHistoryEntry, withIcon: Boolean) {
        var x = r.left + 10f
        if (withIcon) {
            val s = min(r.height() - 10f, 56f)
            icon(h.brawlerKey, RectF(x - 4f, r.centerY() - s / 2, x - 4f + s, r.centerY() + s / 2), ring = if (h.team == TeamColor.BLUE) blue else red, own = hud.isOwnPick(h))
            x += s + 6f
        }
        val name = BrawlerCatalog.displayName(h.brawlerKey)
        val rating = gradeText(h.grade) + " " + hud.formatPoints(h.shownPoints / 100.0)
        val color = h.grade.colorHex.toInt()
        val better = h.betterKey?.let(BrawlerCatalog::displayName)
        val room = r.right - 10f - x
        if (r.width() >= 200f) {
            // One line with the rating, one with the better pick.
            val y = if (better == null) r.centerY() else r.centerY() - 9f
            val nw = if (named) text(name, x, y, 15f, white, room = room * .5f) else -8f
            gradeIcon(h.grade, x + nw + 14f, y, 12f)
            text(rating, x + nw + 23f, y, 13f, color, room = room - nw - 23f)
            if (better != null) better(tx("Besser: ", "Better: ").trim(), h.betterKey, better, x, r.centerY() + 10f, room)
        } else {
            val y = r.centerY() - (if (better == null) 9f else 22f) - if (named) 0f else 10f
            if (named) text(name, x, y, 15f, white, room = room)
            gradeIcon(h.grade, x + 6f, y + 20f, 12f)
            text(rating, x + 16f, y + 20f, 13f, color, room = room - 16f)
            if (better != null) better(tx("Besser: ", "Better: ").trim(), h.betterKey, better, x, y + 43f, room)
        }
    }

    private fun better(label: String, key: String, name: String, x: Float, cy: Float, room: Float) {
        val w = text(label, x, cy, 11.5f, muted, room = room * .5f, face = bold)
        if (!named) { round(key, x + w + 15f, cy, 20f, green); return }
        if (room < 130f) { text(name, x + w + 5f, cy, 12f, white, room = room - w - 5f, low = .6f); return }
        round(key, x + w + 15f, cy, 18f, green)
        text(name, x + w + 28f, cy, 12f, white, room = room - w - 28f)
    }

    /** Names of the suggestion, or the rating of the brawler that is being looked at. */
    private fun names(r: RectF, m: HudModel, size: Float) {
        val top = m.top
        if (!named) {
            val why = if (m.mode == HudModel.Mode.BAN) tx("Bester Ban", "Best ban") else top.reason
            if (why.isNotEmpty()) text(why, r.left, r.centerY(), size, if (top.chance == null && m.mode == HudModel.Mode.PICK) top.color else white, room = r.width(), face = bold)
            return
        }
        if (top.partnerName != null) {
            text(top.name, r.left, r.centerY() - size * .62f, size, white, room = r.width())
            text(top.partnerName, r.left, r.centerY() + size * .66f, size, white, room = r.width())
        } else if (top.reason.isNotEmpty()) {
            text(top.name, r.left, r.centerY() - size * .62f, size * 1.12f, white, room = r.width())
            text(top.reason, r.left, r.centerY() + size * .72f, size * .86f, if (top.chance == null && m.mode == HudModel.Mode.PICK) top.color else muted, room = r.width(), face = bold)
        } else text(top.name, r.left, r.centerY(), size * 1.2f, white, room = r.width())
    }

    private fun recentPick(h: PickHistoryEntry, cx: Float, cy: Float) {
        val team = if (h.team == TeamColor.BLUE) blue else red
        round(h.brawlerKey, cx, cy - 7f, 21f, team)
        gradeIcon(h.grade, cx + 10f, cy + 1f, 10f)
        text(hud.formatPoints(h.shownPoints / 100.0), cx, cy + 13f, 11f, h.grade.colorHex.toInt(), Paint.Align.CENTER, 36f)
    }

    private fun columns(m: HudModel, h: Float): List<Col> {
        val cols = ArrayList<Col>()
        if (m.mode == HudModel.Mode.PICK) fresh?.let { grade ->
            cols.add(Col(46f) { r -> recentPick(grade, r.centerX(), r.centerY()) })
        }
        val foe = if (m.enemy) blue else red
        fun small(key: String, label: String, color: Int, w: Float = 50f) = Col(w) { r ->
            round(key, r.centerX(), r.top + h * .36f, 21f, foe)
            text(label, r.centerX(), r.top + h * .8f, 10f, color, Paint.Align.CENTER, r.width() - 4f, face = bold)
        }
        m.top.replies.firstOrNull()?.let { cols.add(small(it, tx("danach", "next"), muted)) }
        m.counter?.let {
            val word = tx("Konter", "Counter") + " " + m.counterCost
            cols.add(small(it, if (width(word, 8f, bold) <= 52f) word else m.counterCost, red, 56f))
        }
        if (m.mode == HudModel.Mode.BAN && !named) for (a in m.moves.drop(1)) cols.add(Col(44f) { r -> icon(a.key, square(r.centerX(), r.centerY(), 32f)) })
        else for (a in m.moves.drop(1)) cols.add(Col(50f) { r ->
            pair(a, r.centerX(), r.top + h * .36f, 22f)
            text(if (m.mode == HudModel.Mode.BAN) a.name else a.gain, r.centerX(), r.top + h * .8f, if (m.mode == HudModel.Mode.BAN) 9.5f else 12f, if (m.mode == HudModel.Mode.BAN) white else a.color, Paint.Align.CENTER, r.width() - 3f)
        })
        return cols
    }

    /** As many columns as fit, right-aligned; the first ones are the most important. Returns where they begin. */
    private fun drawColumns(cols: List<Col>, r: RectF, room: Float): Float {
        var n = cols.size
        while (n > 0 && cols.take(n).sumOf { it.w.toDouble() } > room) n--
        var x = r.right - cols.take(n).sumOf { it.w.toDouble() }.toFloat()
        val start = x
        for (col in cols.take(n)) {
            rule(x, r.top + 9f, r.bottom - 9f)
            col.draw(RectF(x, r.top, x + col.w, r.bottom))
            x += col.w
        }
        return start
    }

    private fun outcomes(): List<Pair<String, Int>> = listOf("2:0", "2:1", "1:2", "0:2").zip(hud.state.evaluation!!.bo3Probs)
    private fun outcomeColor(i: Int) = intArrayOf(blue, Color.parseColor("#FF9CC3FF"), Color.parseColor("#FFFFB0BC"), red)[i]

    // ── Dock and Island: a block with the brawlers that sticks out of a flat bar ──

    private fun block() {
        val dock = style == OverlayStyle.SOCKEL
        val m = shown()
        val (w, h) = size()
        val b = blockW()
        // The heads of the figures look out of the block.
        val lift = if (figures) OUT else 0f
        val bar = RectF(b, barY(), w, barY() + barH())
        val body = Path().apply {
            addRoundRect(RectF(.5f, lift + .5f, b + .5f, h - .5f), 17f, 17f, Path.Direction.CW)
            op(Path().apply { addRoundRect(RectF(b - 40f, bar.top + .5f, w - .5f, bar.bottom - .5f), 14f, 14f, Path.Direction.CW) }, Path.Op.UNION)
        }
        fill.color = bg
        c.drawPath(body, fill)
        stroke.color = line
        stroke.strokeWidth = 1f
        c.drawPath(body, stroke)

        val msg = fresh?.takeIf { m.mode == HudModel.Mode.WAIT }
        val label = !dock && (named || msg != null)
        val paired = m.moves.firstOrNull()?.partner != null
        val s = when {
            dock -> 60f
            paired || msg != null -> 51f
            label -> 61f
            else -> 66f
        }
        val iy = (if (label) h / 2 - 13f else h / 2) + lift / 2
        fun label(t: String, cx: Float, room: Float) {
            val size = if (paired) 13f else 15f
            if (' ' in t && width(t, size) > room) {
                t.split(" ", limit = 2).forEachIndexed { j, part ->
                    text(part, cx, h - 21f + j * 13f, 12.5f, white, Paint.Align.CENTER, room)
                }
            } else text(t, cx, h - 15f, size, white, Paint.Align.CENTER, room, .65f)
        }
        when {
            msg != null -> {
                icon(msg.brawlerKey, square(b / 2, iy, s), ring = if (msg.team == TeamColor.BLUE) blue else red, own = hud.isOwnPick(msg))
                if (!dock) label(hud.formatPoints(msg.shownPoints / 100.0), b / 2, b - 8f)
            }
            m.mode == HudModel.Mode.DONE -> {
                percent(blueOf(m), b / 2, if (dock) 30f else 34f, if (dock) 40f else 34f, blue, Paint.Align.CENTER)
                text(tx("Satz", "Set"), b / 2, if (dock) 58f else 66f, 12f, muted, Paint.Align.CENTER, b - 10f, face = bold)
            }
            m.mode == HudModel.Mode.WAIT -> glyph(Glyph.Scan, b / 2, h / 2, 30f, if (m.calculating) green else muted)
            else -> {
                val keys = m.top.keys
                val step = s + 5f
                keys.forEachIndexed { i, k ->
                    val cx = b / 2 + (i - (keys.size - 1) / 2f) * step
                    val stands = figures && figure(k, if (label) RectF(cx - s / 2 - 5f, 1f, cx + s / 2 + 5f, h - 30f) else RectF(cx - s / 2 - 7f, 1f, cx + s / 2 + 7f, h - 2f), if (label) 1f else 1.15f, out = OUT)
                    if (!stands) icon(k, square(cx, iy, s))
                    if (label) label(m.top.names[i], cx, if (paired) s + 2f else b - 8f)
                }
                // The long label of the ban phase would cut through the head: it lies over the feet.
                if (figures && m.mode == HudModel.Mode.BAN) tag(m, b / 2 - min(b - 8f, width(m.tag, 10f) + 9f) / 2, if (label) h - 45f else h - 19f, b - 8f)
                else tag(m, if (figures) 5f else b / 2 - (keys.size - 1) / 2f * step - s / 2 - 3f, if (figures) 5f + lift else iy - s / 2 - 1f, b - 8f)
            }
        }

        val inner = RectF(bar.left, bar.top, bar.right - 14f, bar.bottom)
        val cy = bar.centerY()
        when {
            menuOpen -> { menu(bar, 13f); return }
            notice != null -> { drawNotice(bar, notice!!, 13f); return }
            msg != null -> message(inner, msg, false)
            m.mode == HudModel.Mode.WAIT -> waiting(inner, m)
            m.mode == HudModel.Mode.DONE -> {
                val colW = if (dock) 56f else 38f
                val cols = outcomes().mapIndexed { i, (l, p) -> Col(colW) { r ->
                    text(l, r.centerX(), r.top + 13f, 12f, outcomeColor(i), Paint.Align.CENTER)
                    text("$p%", r.centerX(), r.top + 30f, 12f, white, Paint.Align.CENTER, r.width() - 2f)
                } }
                val end = drawColumns(cols, inner, colW * 4)
                val elo = hud.expectedElo()
                val room = end - bar.left - 16f
                text(m.title, bar.left + 10f, if (elo != null) cy - 8f else cy, 15f, white, room = room, low = .6f)
                if (elo != null) text(elo, bar.left + 10f, cy + 10f, 11f, muted, room = room, face = bold)
            }
            m.mode == HudModel.Mode.BAN -> {
                // The bans made so far, then the best one and what else is worth it.
                banned(bar.left + 9f, cy - 19f, 18f, 2f, true)
                val x = bar.left + 80f
                val start = drawColumns(columns(m, bar.height()), inner, inner.right - x - 60f)
                text(if (dock && named) m.top.name else tx("Bester Ban", "Best ban"), x, cy - 8f, 14f, if (dock && named) white else red, room = start - x - 6f)
                text(if (dock && named) listOf(tx("Bester Ban", "Best ban"), m.top.reason).filter { it.isNotEmpty() }.joinToString(" · ") else m.top.reason, x, cy + 9f, 11.5f, muted, room = start - x - 6f, face = bold)
            }
            else -> {
                val gw = if (dock) 72f else 66f
                val top = m.top
                val gain = RectF(bar.left, bar.top, bar.left + gw, bar.bottom)
                val picked = m.mode == HudModel.Mode.PICK
                if (dock || !picked) text(top.gain, gain.centerX() + 2f, cy, if (dock) 33f else 24f, top.color, Paint.Align.CENTER, gw - 10f)
                else {
                    text(top.gain, gain.centerX() + 2f, cy - 7f, 18f, top.color, Paint.Align.CENTER, gw - 8f)
                    text(if (top.chance != null) tx("Sieg", "Win") + " ${chance(top.chance)}%" else top.reason, gain.centerX() + 2f, cy + 13f, 10.5f, if (top.chance != null) white else top.color, Paint.Align.CENTER, gw - 6f, face = bold, counts = top.chance != null)
                }
                val cols = columns(m, bar.height()).toMutableList()
                if (dock && top.chance != null) cols.add(0, Col(56f) { r ->
                    percent(chance(top.chance), r.centerX(), r.top + 16f, 16f, white, Paint.Align.CENTER)
                    text(tx("statt", "from") + " ${m.blue}", r.centerX(), r.top + 32f, 10f, muted, Paint.Align.CENTER, r.width() - 4f, face = bold)
                })
                val start = drawColumns(cols, inner, inner.width() - gw - (if (dock) 96f else 0f))
                if (dock) names(RectF(bar.left + gw + 4f, bar.top, start - 6f, bar.bottom), m, 13f)
            }
        }
        dots(bar.right - 8f, cy, true)
    }

    private fun waiting(r: RectF, m: HudModel) {
        val two = m.sub.isNotEmpty()
        text(m.title, r.left + 10f, if (two) r.centerY() - 8f else r.centerY(), 13.5f, if (m.calculating) green else white, room = r.width() - 16f)
        if (two) text(m.sub, r.left + 10f, r.centerY() + 9f, 10.5f, if (hud.state.evaluationError != null) red else muted, room = r.width() - 16f, face = bold)
    }

    // ── Side rail: fills the gap between the picks and the list of brawlers ──

    private fun rail() {
        val m = shown()
        val msg = fresh?.takeIf { m.mode == HudModel.Mode.WAIT }
        val flag = RectF(41f, 44f, 178f, 132f)
        val widePortrait = !menuOpen && notice == null && m.moves.firstOrNull()?.partner == null
        val body = Path().apply {
            addRoundRect(RectF(.5f, .5f, 41f, 318.5f), 13f, 13f, Path.Direction.CW)
            op(Path().apply { addRoundRect(RectF(20f, 44.5f, 177.5f, 131.5f), 15f, 15f, Path.Direction.CW) }, Path.Op.UNION)
        }
        fill.color = bg
        c.drawPath(body, fill)
        stroke.color = line
        stroke.strokeWidth = 1f
        c.drawPath(body, stroke)
        val cx = 20.5f
        fun ruleAt(y: Float) { fill.color = line; c.drawRect(8f, y - .5f, 33f, y + .5f, fill) }

        when (m.mode) {
            HudModel.Mode.DONE -> {
                text(tx("Satz", "Set"), cx, 26f, 11f, muted, Paint.Align.CENTER, 37f, face = bold)
                outcomes().forEachIndexed { i, (l, p) ->
                    val y = 158f + i * 36f
                    ruleAt(y - 18f)
                    text(l, cx, y - 7f, 13f, outcomeColor(i), Paint.Align.CENTER)
                    text("$p%", cx, y + 8f, 11.5f, white, Paint.Align.CENTER, 37f)
                }
            }
            HudModel.Mode.WAIT -> if (msg == null) glyph(Glyph.Scan, cx, 88f, 24f, if (m.calculating) green else muted)
                else icon(msg.brawlerKey, square(cx, 88f, 37f), ring = if (msg.team == TeamColor.BLUE) blue else red, own = hud.isOwnPick(msg))
            else -> {
                val top = m.top
                if (m.mode == HudModel.Mode.BAN) {
                    text(m.sub, cx, 16f, 15f, white, Paint.Align.CENTER, 37f)
                    text(tx("Bans", "Bans"), cx, 32f, 10f, muted, Paint.Align.CENTER, 38f, face = bold)
                }
                if (top.chance != null) {
                    percent(chance(top.chance), cx, 16f, 15f, white, Paint.Align.CENTER)
                    text(tx("statt", "from") + " ${m.blue}", cx, 32f, 10f, muted, Paint.Align.CENTER, 38f, face = bold)
                }
                // The portrait can use the flag's left edge without widening either window.
                top.keys.forEachIndexed { i, k ->
                    val r = when {
                        widePortrait -> square(33f, if (m.mode == HudModel.Mode.BAN) 88f else 92f, 58f)
                        top.partner != null -> square(cx, 67f + i * 42f, 40f)
                        else -> square(cx, 88f, 37f)
                    }
                    val standing = if (widePortrait && figures) {
                        RectF(r.left, if (m.mode == HudModel.Mode.BAN) 47f else 62f, r.right, 129f)
                    } else r
                    if (!figures || !figure(k, standing, if (top.partner != null) 1.25f else 1f, ground = true)) icon(k, r)
                }
                if (m.mode != HudModel.Mode.BAN && widePortrait) tag(m, 4f, 47f, 58f)
                // Reserve the flag for the live pick; keep the previous grade below it.
                val foe = if (m.enemy) blue else red
                val cells = ArrayList<(Float) -> Unit>()
                if (m.mode == HudModel.Mode.PICK) fresh?.let { grade ->
                    cells.add { y -> recentPick(grade, cx, y + 22f) }
                }
                top.replies.firstOrNull()?.let { k -> cells.add { y -> round(k, cx, y + 17f, 28f, foe); text(tx("danach", "next"), cx, y + 39f, 10f, muted, Paint.Align.CENTER, 38f, face = bold) } }
                m.counter?.let { k -> cells.add { y -> round(k, cx, y + 17f, 28f, foe); text(tx("Konter", "Counter"), cx, y + 39f, 10f, red, Paint.Align.CENTER, 38f, face = bold) } }
                for (a in m.moves.drop(1)) cells.add { y ->
                    val bare = m.mode == HudModel.Mode.BAN && !named
                    pair(a, cx, y + if (bare) 24f else 15f, if (bare) 34f else if (a.partner != null) 21f else 27f)
                    if (!bare) text(if (m.mode == HudModel.Mode.BAN) a.name else a.gain, cx, y + 37f, 12f, if (m.mode == HudModel.Mode.BAN) white else a.color, Paint.Align.CENTER, 38f, .7f)
                }
                val step = min(56f, 168f / max(1, min(3, cells.size)))
                cells.take(3).forEachIndexed { i, cell ->
                    val y = 140f + i * step
                    if (i > 0) ruleAt(y - 3f)
                    cell(y)
                }
            }
        }
        dots(cx, 312f)

        val inner = RectF(flag.left, flag.top, flag.right, flag.bottom)
        when {
            menuOpen -> menu(flag, 14f)
            notice != null -> drawNotice(flag, notice!!, 14f)
            msg != null -> message(inner, msg, false)
            m.mode == HudModel.Mode.WAIT -> {
                lines(m.title, 51f, 74f, 13.5f, 118f, if (m.calculating) green else white)
                if (m.sub.isNotEmpty()) text(m.sub, 51f, 114f, 10.5f, muted, room = 118f, face = bold)
            }
            m.mode == HudModel.Mode.DONE -> {
                val elo = hud.expectedElo()
                percent(blueOf(m), 50f, 70f, 40f, blue)
                text(m.title, 51f, 101f, 15f, white, room = 118f)
                if (elo != null) text(elo, 51f, 119f, 11.5f, muted, room = 118f, face = bold)
            }
            m.mode == HudModel.Mode.BAN -> {
                text(if (named) tx("Bester Ban", "Best ban") else m.title, 69f, 58f, 12f, red, room = 102f)
                lines(if (named) m.top.name else m.top.reason, 69f, 84f, 16f, 102f, white, 2)
                banned(69f, 108f, 15f, 1.5f, false)
            }
            else -> {
                val x = if (widePortrait) 69f else 49f
                val top = m.top
                if (named && top.partner == null) {
                    lines(top.name, x, 69f, 19f, 171f - x, white, 2)
                    text(top.reason, x, 96f, 11.5f, muted, room = 171f - x, face = bold)
                } else names(RectF(x, 46f, 171f, 103f), m, 17f)
                text(top.gain, x, 115f, 18f, top.color, room = 62f)
                if (!widePortrait) tag(m, 114f, 108f, 56f)
            }
        }
    }

    // ── Cards: three views in one small window ──

    /** One place of the pick order. [sure]: picked or suggested now; otherwise only expected. */
    private class Step(val key: String?, val team: TeamColor, val sure: Boolean, val now: Boolean)

    /** The whole draft in its order: what was picked, the suggestion, and what most likely follows. */
    private fun steps(m: HudModel): List<Step> {
        val snap = hud.state.snapshot ?: return emptyList()
        val teams = mapOf(TeamColor.BLUE to ArrayDeque(snap.bluePicks), TeamColor.RED to ArrayDeque(snap.redPicks))
        val pick = m.mode == HudModel.Mode.PICK
        val offer = ArrayDeque(if (pick) m.top.keys else emptyList())
        val used = HashSet((snap.bluePicks + snap.redPicks + snap.bans + offer).map(BrawlerCatalog::canonicalKey))
        val eval = hud.state.evaluation
        val next = (if (pick) eval?.picks?.firstOrNull()?.takeIf { it.key == m.top.key }?.nextPicks.orEmpty() else emptyList())
            .filter { used.add(BrawlerCatalog.canonicalKey(it.first)) }.toMutableList()
        return snap.pickOrder.map { team ->
            teams.getValue(team).removeFirstOrNull()?.let { return@map Step(it, team, true, false) }
            offer.removeFirstOrNull()?.let { return@map Step(it, team, true, true) }
            val i = next.indexOfFirst { it.second == (team == eval?.activeTeam) }
            Step(if (i < 0) null else next.removeAt(i).first, team, false, false)
        }
    }

    private fun drawSteps(m: HudModel, cy: Float) = steps(m).forEachIndexed { i, s ->
        val x = 42f + i * 56.8f
        val r = square(x, cy, 34f)
        if (s.key != null) icon(s.key, r, 7f, if (s.now) white else 0, if (s.sure) 255 else 120)
        else box(r, 7f, el, line)
        val team = if (s.team == TeamColor.BLUE) blue else red
        box(RectF(r.left - 5f, r.top - 4f, r.left + 8f, r.top + 9f), 4f, team)
        text("${i + 1}", r.left + 1.5f, r.top + 2.5f, 9f, ink, Paint.Align.CENTER)
        if (named && s.key != null) text(BrawlerCatalog.displayName(s.key), x, r.bottom + 9f, 10f, if (s.sure) white else muted, Paint.Align.CENTER, 54f, .8f, bold)
    }

    /** Looks ahead: the suggestion with the chance at the end of the draft, the expected order, and what the others cost. */
    private fun plan() {
        val m = shown()
        box(RectF(0f, 0f, 368f, 212f), 14f, bg, line)
        fun across(y: Float) { fill.color = line; c.drawRect(12f, y - .5f, 356f, y + .5f, fill) }
        fun lead(move: HudMove): Float {
            move.keys.forEachIndexed { i, key ->
                val x = 12f + 60f * i
                val r = RectF(x, 26f, x + 56f, 82f)
                if (!figures || !figure(key, r)) icon(key, r, 12f)
            }
            return 78f + 60f * (move.keys.size - 1)
        }
        val snap = hud.state.snapshot
        if (m.mode == HudModel.Mode.WAIT) {
            glyph(Glyph.Scan, 184f, 74f, 34f, if (m.calculating) green else muted)
            text(m.title, 184f, 116f, 16f, if (m.calculating) green else white, Paint.Align.CENTER, 330f)
            text(m.sub, 184f, 138f, 11.5f, if (hud.state.evaluationError != null) red else muted, Paint.Align.CENTER, 330f, face = bold)
        } else {
            val head = if (m.mode == HudModel.Mode.BAN) "${m.title} · ${m.sub}" else if (m.mode == HudModel.Mode.DONE) tx("Draft fertig", "Draft done") else m.title
            text(snap?.let { com.slesdrafts.slengine.model.MapCatalog.displayName(it.mapKey, it.mapName) }.orEmpty(), 12f, 14f, 10.5f, muted, room = 160f, face = bold)
            text(head, 336f, 14f, 10.5f, if (m.enemy || m.mode == HudModel.Mode.BAN) red else white, Paint.Align.RIGHT, 150f, face = bold)
            when (m.mode) {
                HudModel.Mode.DONE -> {
                    text(m.title, 12f, 53f, 21f, white, room = 210f)
                    percent(blueOf(m), 356f, 48f, 38f, if (m.blue >= 50) green else red, Paint.Align.RIGHT)
                    text(tx("Satz gewinnen", "Win the set"), 356f, 74f, 10.5f, muted, Paint.Align.RIGHT, 130f, face = bold)
                    across(86f); drawSteps(m, 113f); across(151f)
                    outcomes().forEachIndexed { i, (score, p) ->
                        val x = 55f + i * 86f
                        text("$p%", x, 173f, 17f, outcomeColor(i), Paint.Align.CENTER)
                        text(score, x, 193f, 11f, muted, Paint.Align.CENTER, face = bold)
                    }
                }
                HudModel.Mode.BAN -> {
                    val t = m.top
                    lead(t)
                    val bestBan = tx("Bester Ban", "Best ban")
                    if (named) text(bestBan, 78f, 34f, 10.5f, red, room = 270f, face = bold)
                    text(if (named) t.name else bestBan, 78f, if (named) 53f else 46f, 23f, white, room = 270f)
                    text(t.reason, 78f, 74f, 11.5f, muted, room = 270f, face = bold)
                    across(91f)
                    m.moves.drop(1).forEachIndexed { i, v ->
                        val y = 113f + i * 33f
                        icon(v.key, square(26f, y, 27f))
                        if (named) text(v.name, 48f, y - 6f, 13f, white, room = 180f)
                        text(v.reason, 48f, if (named) y + 8f else y, if (named) 10.5f else 12f, muted, room = 180f, face = bold)
                    }
                    rule(240f, 99f, 160f)
                    banned(254f, 103f, 24f, 6f, true)
                    across(168f)
                    text(tx("Reihenfolge", "Pick order"), 12f, 190f, 11f, muted, room = 90f, face = bold)
                    snap?.pickOrder?.forEachIndexed { i, team -> box(square(124f + i * 40f, 190f, 24f), 7f, if (team == TeamColor.BLUE) blue else red); text("${i + 1}", 124f + i * 40f, 190f, 12f, ink, Paint.Align.CENTER) }
                }
                else -> {
                    val t = m.top
                    val eval = hud.state.evaluation!!
                    val best = eval.picks.first()
                    val start = lead(t)
                    names(RectF(start, 26f, 264f, 82f), m, if (named && t.partner == null) 17f else 15f)
                    if (t.chance != null) {
                        val w = if (m.enemy) 1 - best.winChance else best.winChance
                        percent(hud.motion.roll("plan", Math.round(w * 100).toInt()), 356f, 45f, 31f, if (w >= .5) green else red, Paint.Align.RIGHT)
                        text(tx("am Draft-Ende", "at draft end"), 356f, 70f, 10.5f, muted, Paint.Align.RIGHT, 86f, face = bold)
                    } else text(t.gain, 356f, 48f, 27f, t.color, Paint.Align.RIGHT)
                    across(91f); drawSteps(m, 118f); across(155f)
                    val others = m.moves.drop(1).take(3)
                    val cell = 344f / others.size.coerceAtLeast(1)
                    others.forEachIndexed { i, v ->
                        val x = 12f + i * cell
                        val gap = ((eval.picks.firstOrNull { it.key == v.key && (v.partner == null || it.partnerKey == v.partner) }?.winChance ?: best.winChance) - best.winChance) * 100
                        val cost = if (v.key == best.key && v.partner == best.partnerKey?.takeIf { duo }) "Top" else if (kotlin.math.abs(gap) < .1) tx("gleich", "even") else hud.formatPoints(gap / 100)
                        val left = if (v.partner == null) 34f else 50f
                        if (v.partner == null) icon(v.key, RectF(x, 169f, x + 28f, 197f), 7f) else pair(v, x + 22f, 183f, 24f)
                        if (named) text(v.names.joinToString(" + "), x + left, 176f, 12f, white, room = cell - left - 8f, low = .75f)
                        val cy = if (named) 192f else 183f
                        val cw = text(cost, x + left, cy, if (named) 12f else 14f, if (gap <= -3) red else if (cost == "Top") green else muted, room = 40f)
                        // Who the other team most likely takes then.
                        v.replies.forEachIndexed { n, k ->
                            val at = x + left + cw + 24f + n * 18f
                            if (at + 8f <= x + cell - 4f) {
                                if (n == 0) glyph(Glyph.Next, at - 14f, cy, 13f, muted)
                                icon(k, square(at, cy, 15f), 4f)
                            }
                        }
                    }
                }
            }
        }
        dots(352f, 14f)
        val msg = fresh?.takeIf { m.mode != HudModel.Mode.DONE }
        val low = RectF(5f, 160f, 363f, 207f)
        when {
            menuOpen -> menu(low, 11f)
            notice != null -> drawNotice(low, notice!!, 11f)
            msg != null -> { box(low, 11f, el, line); message(low, msg, true) }
        }
    }

    private fun cards() {
        val m = model()
        val all = RectF(0f, 0f, 300f, 200f)
        box(all, 16f, bg, line)
        c.save()
        c.clipPath(Path().apply { addRoundRect(RectF(1f, 1f, 299f, 199f), 15f, 15f, Path.Direction.CW) })
        fill.color = Color.BLACK
        c.drawRect(257f, 0f, 300f, 200f, fill)
        for (i in 0..2) {
            val r = RectF(257f, i * 200f / 3, 300f, (i + 1) * 200f / 3)
            if (i == card) { fill.color = white; c.drawRect(r, fill) } else if (i > 0) { fill.color = line; c.drawRect(r.left, r.top, r.right, r.top + 1f, fill) }
            cardIcon(i, r.centerX(), r.centerY() - 7f, if (i == card) ink else muted)
            text(arrayOf(tx("Picks", "Picks"), tx("Folgen", "Replies"), tx("Duelle", "Duels"))[i], r.centerX(), r.centerY() + 14f, 10f, if (i == card) ink else muted, Paint.Align.CENTER, 39f, .6f, bold)
            hits.add(Hit(r) { card = i; hud.prefs.edit().putInt("hud_card", i).apply(); hud.invalidate() })
        }
        rule(257f, 0f, 200f)
        c.clipRect(0f, 0f, 256.5f, 200f)
        // A message gets its own line on top; the cards below it get smaller instead of being covered.
        val msg = fresh?.takeIf { m.mode != HudModel.Mode.DONE }
        val strip = !menuOpen && (notice != null || msg != null)
        if (strip) c.scale(.75f, .75f, 6f, 198f)
        when {
            m.mode == HudModel.Mode.WAIT -> {
                glyph(Glyph.Scan, 128f, 72f, 34f, if (m.calculating) green else muted)
                text(m.title, 128f, 112f, 15f, if (m.calculating) green else white, Paint.Align.CENTER, 236f)
                text(m.sub, 128f, 133f, 11f, if (hud.state.evaluationError != null) red else muted, Paint.Align.CENTER, 236f, face = bold)
            }
            card == 2 -> { dealt.clear(); duels(m) }
            m.mode == HudModel.Mode.DONE -> if (card == 0) result(m) else course(RectF(14f, 40f, 246f, 176f), true)
            card == 1 && m.mode == HudModel.Mode.PICK -> tree(m)
            else -> hand(m)
        }
        c.restore()
        if (!strip && m.mode != HudModel.Mode.WAIT && card != 2) dots(240f, if (card == 0 && m.moves.isNotEmpty()) 62f else 191f)
        val top = RectF(4f, 4f, 253f, 50f)
        when {
            menuOpen -> menu(RectF(4f, 148f, 253f, 196f), 12f)
            notice != null -> drawNotice(top, notice!!, 12f)
            msg != null -> { box(top, 12f, el, line); message(top, msg, true) }
        }
    }

    private fun cardIcon(i: Int, cx: Float, cy: Float, color: Int) {
        val d = arrayOf(
            "M4 4H10.5V20H4ZM14 6.5H16A1.5 1.5 0 0 1 17.5 8V18.5H14M20.5 10V17",
            "M4.5 12C12.5 12 9.500 5 18.5 5M4.500 12C12.5 12 9.500 19 18.5 19M4.500 12H18.5",
            "M4 4H7L18 15M20 4H17L6 15M3.500 14.500L9.500 20.5M20.5 14.500L14.500 20.5M6.500 17.500L4 20M17.500 17.500L20 20",
        )[i]
        stroke.color = color
        stroke.strokeWidth = 1.9f
        stroke.strokeCap = Paint.Cap.ROUND
        stroke.strokeJoin = Paint.Join.ROUND
        c.save()
        c.translate(cx - 12f, cy - 12f)
        c.drawPath(shape(d), stroke)
        c.restore()
        stroke.strokeCap = Paint.Cap.BUTT
        stroke.strokeJoin = Paint.Join.MITER
    }

    /** The cards on the table and the ones that are just leaving, with their rank. */
    private val dealt = LinkedHashMap<String, Triple<HudMove, Int, FloatArray>>()

    /** The better a suggestion, the bigger its card. A card keeps its identity: it moves up, new ones are dealt from below. */
    private fun hand(m: HudModel) {
        val best = max(.1, m.top.value)
        val xs = floatArrayOf(8f, 88f, 194f)
        val taken = HashSet<String>()
        val now = m.moves.mapIndexed { i, v ->
            val q = if (m.mode == HudModel.Mode.BAN) floatArrayOf(1f, .84f, .54f)[i] else sqrt((v.value / best).coerceIn(.0, 1.0)).toFloat().coerceIn(if (i == 1) .72f else .5f, floatArrayOf(1f, .9f, .56f)[i])
            val w = 108f * q
            val h = 180f * q
            // The small second card moves out from under the first one, so its number stays free.
            val x = if (i == 1) max(xs[1], 188f - w) else xs[i]
            val ban = m.mode == HudModel.Mode.BAN
            val size = if (i == 0) (if (ban) 18f else 25f) else if (ban) 13f else if (i == 1) 20f else 14f
            val mid = when {
                i == 0 -> if (v.replies.isNotEmpty()) 30f else w / 2
                i == 1 -> if (ban) w / 2 + 9f else w - 9f - min(width(v.gain, size), w - 10f) / 2
                else -> w / 2
            }
            val room = if (i == 0) (if (v.replies.isNotEmpty()) 54f else w - 12f) else if (ban) w - (if (i == 1) 26f else 6f) else w - 10f
            // Alone or with a partner: the same brawler keeps its card.
            (if (taken.add(v.keys[0])) v.keys[0] else v.keys.joinToString("+")) to Triple(v, i, floatArrayOf(x, 192f - h, w, h, if (i == 1) 4f else 0f, if (i == 0) 1f else 0f, if (i == 0) 36f else h * .2f, size, mid, room))
        }.toMap()
        val gone = if (!hud.motion.moving) emptyMap() else dealt.filterKeys { it !in now }
        dealt.clear()
        for ((k, d) in gone) {
            val (v, i, at) = d
            val out = if (at[1] >= 200f) at else at.copyOf().also { it[1] = 210f }
            val g = hud.motion.glide("card $k", out)
            if (!hud.motion.onTheWay("card $k")) continue
            dealt[k] = Triple(v, i, out)
            card(k, v, i, g, m)
        }
        for ((k, d) in now.entries.toList().reversed()) {
            val (v, i, at) = d
            dealt[k] = d
            card(k, v, i, hud.motion.glide("card $k", at, at.copyOf().also { it[1] += 8f }), m)
        }
        if (m.mode != HudModel.Mode.BAN) tag(m, 12f, 16f)
        val hover = hud.hovered()
        if (m.mode == HudModel.Mode.BAN) banned(193f, 10f, 17f, 2f, true)
        else if (hover != null) {
            val g = hover.second.first
            gradeIcon(g, 243f, 24f, 14f)
            text(hud.formatPoints(hover.second.second), 233f, 24f, 17f, g.colorHex.toInt(), Paint.Align.RIGHT)
            if (named) text(BrawlerCatalog.displayName(hover.first), 249f, 44f, 11f, white, Paint.Align.RIGHT, 56f)
        } else m.top.chance?.let {
            percent(chance(it), 249f, 24f, 25f, if (m.enemy) red else green, Paint.Align.RIGHT)
            text(tx("statt", "from") + " ${m.blue}", 249f, 45f, 11f, muted, Paint.Align.RIGHT, 56f, face = bold)
        }
    }

    /** [g]: x, y, width, height, rotation, 1 = first card (light foot, with name), height of the foot, size, middle and room of the number. */
    private fun card(key: String, v: HudMove, rank: Int, g: FloatArray, m: HudModel) {
        val r = RectF(g[0], g[1], g[0] + g[2], g[1] + g[3])
        val w = r.width()
        val first = g[5]
        val foot = g[6]
        // In the ban phase the foot of the first card is its red label.
        val light = if (m.mode == HudModel.Mode.BAN) m.tagColor else white
        fun part(name: String) { hud.motion.part = "$key $name" }
        c.save()
        c.rotate(g[4], r.centerX(), r.bottom)
        box(RectF(r.left - 2f, r.top - 2f, r.right + 2f, r.bottom + 2f), 13f, bg)
        c.clipPath(Path().apply { addRoundRect(r, 12f, 12f, Path.Direction.CW) })
        c.drawColor(ColorUtils.blendARGB(el, light, first))
        val ph = (r.height() - foot) / v.keys.size
        v.keys.forEachIndexed { j, k ->
            val p = RectF(r.left, r.top + j * ph, r.right, r.top + (j + 1) * ph - if (j < v.keys.size - 1) 1.5f else 0f)
            part("picture $j")
            val stands = figures && hud.bitmap("f:" + BrawlerCatalog.canonicalKey(k)) != null
            if (stands) {
                fill.color = bg
                c.drawRect(p.left, p.top, p.right, p.bottom + 1.5f, fill)
                fill.color = if (mix || colors) hud.iconColor(BrawlerCatalog.canonicalKey(k)) else el
                c.drawRect(p, fill)
                // Out of the rounded card, with the same tilt: the head reaches over its upper edge.
                c.restore()
                c.save()
                c.rotate(g[4], r.centerX(), r.bottom)
                val over = if (j == 0) min(OUT, r.top - 2f) else 0f
                c.save()
                c.clipRect(p.left, p.top - over, p.right, p.bottom)
                figure(k, RectF(p.left + 2f, p.top - over + (if (j == 0) 1f else 5f), p.right - 2f, p.bottom), if (v.keys.size > 1) 1.5f else 1.12f, tile = false, out = if (j == 0 && v.keys.size == 1) OUT else 0f)
                c.restore()
                c.clipPath(Path().apply { addRoundRect(r, 12f, 12f, Path.Direction.CW) })
            } else picture(k, Path().apply { addRect(p, Path.Direction.CW) }, p, .32f)
            if (named && first > .02f) {
                val nw = min(width(v.names[j], 11.5f), w - 14f) + 11f
                box(RectF(p.left - 6f, p.bottom - 17f, p.left + nw, p.bottom + 6f), 6f, ColorUtils.setAlphaComponent(bg, (first * 255).toInt()))
                if (j == v.keys.size - 1) { fill.color = ColorUtils.blendARGB(el, light, first); c.drawRect(p.left, p.bottom, p.right, p.bottom + 7f, fill) }
                else if (!stands) { part("edge $j"); picture(v.keys[j + 1], Path().apply { addRect(RectF(r.left, p.bottom + 1.5f, r.right, p.bottom + 7f), Path.Direction.CW) }, RectF(r.left, p.bottom + 1.5f, r.right, p.bottom + ph), .32f) }
                part("name $j")
                text(v.names[j], p.left + 5f, p.bottom - 8f, 11.5f, ColorUtils.setAlphaComponent(white, (first * 255).toInt()), room = w - 14f)
            }
        }
        val fy = r.bottom - foot / 2
        part("number")
        text(if (rank > 0 && m.mode == HudModel.Mode.BAN) (if (named) v.name else "${rank + 1}") else if (m.mode == HudModel.Mode.BAN) m.tag else v.gain, r.left + g[8], fy, g[7], ColorUtils.blendARGB(white, ink, first), Paint.Align.CENTER, g[9], if (rank > 0 && m.mode == HudModel.Mode.BAN) .6f else .72f)
        val reply = v.replies.firstOrNull()
        if (rank == 0 && reply != null) {
            glyph(Glyph.Next, r.left + 66f, fy, 13f, ColorUtils.setAlphaComponent(ink, (first * 255).toInt()))
            part("reply")
            round(reply, r.right - 19f, fy, 28f, if (m.enemy) blue else red)
        }
        hud.motion.part = null
        c.restore()
    }

    /** Suggestion → reply of the other team → chance; thicker = better. */
    private fun tree(m: HudModel) {
        val n = m.moves.size
        val ys = if (n == 3) floatArrayOf(43f, 109f, 163f) else if (n == 2) floatArrayOf(60f, 135f) else floatArrayOf(100f)
        val y0 = if (n == 3) 109f else 100f
        val own = if (m.enemy) red else blue
        val foe = if (m.enemy) blue else red
        val sizes = if (duo) floatArrayOf(48f, 38f, 32f) else floatArrayOf(58f, 44f, 36f)
        for (i in m.moves.indices.reversed()) {
            val v = m.moves[i]
            val y = ys[i]
            val g = sizes[i]
            val d = floatArrayOf(7f, 4.5f, 2f)[i]
            val end = 60f + g + (v.keys.size - 1) * (g - 6f)
            stroke.strokeWidth = d
            stroke.color = own
            c.drawPath(Path().apply { moveTo(44f, y0); cubicTo(62f, y0, 46f, y, 72f, y) }, stroke)
            val e = floatArrayOf(36f, 28f, 24f)[i]
            val reply = v.replies.firstOrNull()
            stroke.color = if (reply != null) foe else white
            c.drawLine(end - 2f, y, 168f, y, stroke)
            stroke.color = white
            c.drawLine(168f, y, floatArrayOf(190f, 198f, 204f)[i], y, stroke)
            v.keys.forEachIndexed { j, k -> icon(k, RectF(60f + j * (g - 6f), y - g / 2, 60f + j * (g - 6f) + g, y + g / 2), 8f, own) }
            if (reply != null) round(reply, 168f, y, e, foe)
            box(RectF(floatArrayOf(192f, 200f, 206f)[i], y - 16f, 256f, y + 16f), 0f, bg)
            percent((v.chance ?: m.blue).let { if (i == 0) chance(it) else it }, 250f, y, floatArrayOf(27f, 22f, 18f)[i], if (i == 0) (if (m.enemy) red else green) else white, Paint.Align.RIGHT)
        }
        val now = RectF(6f, y0 - 19f, 48f, y0 + 19f)
        box(now, 10f, el, line)
        percent(blueOf(m), now.centerX(), y0, 15f, white, Paint.Align.CENTER)
        text(m.title, 10f, 189f, 11f, m.tagColor, room = 150f)
    }

    /** Every pick against every pick: the arrow points at the one who loses. Open places show the suggestion, pale. */
    private fun duels(m: HudModel) {
        val s = hud.state
        val snap = s.snapshot
        val xs = floatArrayOf(93f, 156f, 219f)
        val ys = floatArrayOf(76f, 122f, 168f)
        val after = m.moves.firstOrNull()?.chance ?: m.blue
        percent(chance(after), 8f, 28f, 23f, if (m.enemy) red else green)
        fill.color = line
        for (y in floatArrayOf(53.5f, 99.5f, 145.5f)) c.drawRect(8f, y, 249f, y + 1f, fill)
        for (x in floatArrayOf(61.5f, 124.5f, 187.5f)) c.drawRect(x, 53f, x + 1f, 192f, fill)
        val own = snap?.bluePicks ?: emptyList()
        val foe = snap?.redPicks ?: emptyList()
        val planned = if (m.mode == HudModel.Mode.PICK) m.top.keys else emptyList()
        fun place(list: List<String>, active: Boolean, i: Int) = list.getOrNull(i)?.let { it to true } ?: (if (active) planned.getOrNull(i - list.size) else null)?.let { it to false }
        fun slot(p: Pair<String, Boolean>?, cx: Float, cy: Float, color: Int) {
            val r = square(cx, cy, 40f)
            if (p != null) icon(p.first, r, 8f, if (p.second) color else 0, if (p.second) 255 else 130) else box(r, 8f, el)
            if (p?.second != true) {
                stroke.pathEffect = DashPathEffect(floatArrayOf(4f, 3f), 0f)
                stroke.color = if (p != null) color else line
                stroke.strokeWidth = 1.6f
                c.drawRoundRect(r, 8f, 8f, stroke)
                stroke.pathEffect = null
            }
        }
        for (i in 0..2) {
            slot(place(own, !m.enemy, i), 34f, ys[i], blue)
            slot(place(foe, m.enemy, i), xs[i], 28f, red)
        }
        val cells = s.evaluation?.matchups?.cells ?: emptyList()
        val most = max(3.0, cells.maxOfOrNull { abs(it.points) } ?: 3.0)
        for (i in own.indices.take(3)) for (j in foe.indices.take(3)) {
            val v = cells.firstOrNull { BrawlerCatalog.canonicalKey(it.blueKey) == BrawlerCatalog.canonicalKey(own[i]) && BrawlerCatalog.canonicalKey(it.redKey) == BrawlerCatalog.canonicalKey(foe[j]) }?.points ?: continue
            val q = sqrt(abs(v) / most).toFloat()
            val x = xs[j]
            val y = ys[i]
            val a = 12f + 7f * q
            val w = 15f + 11f * q
            val even = abs(v) < .05
            fill.color = if (even) el else if (v > 0) blue else red
            if (even) c.drawRoundRect(RectF(x - w, y - a, x + w, y + a), 4f, 4f, fill) else c.drawPath(Path().apply {
                if (v > 0) { moveTo(x - w, y + a); lineTo(x - w, y - a + 8f); lineTo(x, y - a - 1f); lineTo(x + w, y - a + 8f); lineTo(x + w, y + a) }
                else { moveTo(x + w, y - a); lineTo(x - w + 8f, y - a); lineTo(x - w - 1f, y); lineTo(x - w + 8f, y + a); lineTo(x + w, y + a) }
                close()
            }, fill)
            text(hud.formatPoints(abs(v) / 100).drop(1), x + if (v < 0) 3f else 0f, y + if (v > 0) 2.5f else 0f, 11f + 3f * q, if (even) white else ink, Paint.Align.CENTER)
        }
    }

    private fun result(m: HudModel) {
        percent(blueOf(m), 14f, 36f, 42f, blue)
        percent(100 - blueOf(m), 244f, 36f, 42f, red, Paint.Align.RIGHT)
        text(m.title, 14f, 72f, 17f, white, room = 140f)
        hud.expectedElo()?.let { text(it, 244f, 72f, 12f, muted, Paint.Align.RIGHT, 84f, face = bold) }
        val o = outcomes()
        val most = max(1, o.maxOf { it.second })
        o.forEachIndexed { i, (l, p) ->
            val y = 98f + i * 24f
            text(l, 14f, y, 13f, white)
            fill.color = outcomeColor(i)
            c.drawRoundRect(RectF(42f, y - 8f, 42f + max(4f, 150f * p / most * hud.motion.rise("outcomes", i)), y + 8f), 3f, 3f, fill)
            text("$p%", 50f + max(4f, 150f * p / most), y, 13f, white)
        }
    }

    /** Chance after every pick as steps, blue and red = whose pick it was. */
    private fun course(r: RectF, withIcons: Boolean) {
        val list = hud.state.pickHistory.sortedBy { it.pickNumber }
        if (withIcons) text(tx("Chance auf dieser Map", "Chance on this map"), 14f, 20f, 13f, white, room = 230f)
        if (list.isEmpty()) return
        val bottom = r.bottom - if (withIcons) 6f else 0f
        steps(list.map { Math.round(it.blueChanceAfter * 100).toInt() }, list.map { it.team }, r.left, r.width() / list.size, r.top + 22f, bottom - 26f, labels = true)
        if (withIcons) list.forEachIndexed { i, h -> icon(h.brawlerKey, square(r.left + (i + .5f) * r.width() / list.size, bottom + 4f, 24f)) }
    }

    private fun steps(values: List<Int>, teams: List<TeamColor>, x0: Float, dx: Float, top: Float, bottom: Float, dashFrom: Int = 99, labels: Boolean = false, slant: Float = 0f) {
        val all = values + 50
        val span = max(12, all.max() - all.min())
        fun y(v: Int) = bottom - (bottom - top) * (v - all.min()) / span
        var last = 50
        // In the result the course draws itself from the first pick to the last.
        val up = if (labels) hud.motion.rise("course", 2) else 1f
        c.save()
        if (up < 1f) c.clipRect(x0 - 4f, top - 30f, x0 - 4f + (values.size * dx + 8f) * up, bottom + 8f)
        values.forEachIndexed { i, v ->
            stroke.color = if (teams[i] == TeamColor.BLUE) blue else red
            stroke.strokeWidth = if (labels) 4f else 3f
            if (i >= dashFrom) stroke.pathEffect = DashPathEffect(floatArrayOf(3f, 3f), 0f)
            val xa = x0 + i * dx
            c.drawPath(Path().apply { moveTo(xa, y(last)); lineTo(xa + (y(last) - y(v)) * slant, y(v)); lineTo(xa + dx, y(v)) }, stroke)
            stroke.pathEffect = null
            if (labels) text("$v", xa + dx * .55f, y(v) - 13f, 15f, white, Paint.Align.CENTER)
            last = v
        }
        c.restore()
    }

    // ── Broadcast: a band with one slant everywhere ──

    private val slant = tan(Math.toRadians(12.0)).toFloat()
    private var bottom = 0f

    private fun at(x: Float, y: Float) = x + (bottom - y) * slant

    private fun slanted(x: Float, w: Float, y: Float, h: Float) = Path().apply {
        moveTo(at(x, y), y); lineTo(at(x + w, y), y); lineTo(at(x + w, y + h), y + h); lineTo(at(x, y + h), y + h); close()
    }

    private fun plate(x: Float, w: Float, y: Float, h: Float, color: Int) {
        fill.color = color
        c.drawPath(slanted(x, w, y, h), fill)
    }

    /** [seen] = width of the picture inside the plate (plates at the right edge run out of the window). */
    private fun head(key: String, x: Float, w: Float, y: Float, h: Float, focusY: Float = .3f, seen: Float = w) =
        picture(key, slanted(x, w, y, h), RectF(at(x, y + h), y, at(x + seen, y), y + h), focusY, skew = h * slant)

    private class Tab(val label: String, val face: String?, val grade: PickGrade? = null, val color: Int = 0)

    private fun tabs(m: HudModel): List<Tab> {
        val out = ArrayList<Tab>()
        out.add(Tab(if (m.mode == HudModel.Mode.WAIT) "Slengine" else m.title, null))
        if (m.mode == HudModel.Mode.BAN) out.add(Tab(m.sub + " " + tx("Bans", "Bans"), null))
        val hover = hud.hovered()
        val grade = fresh
        if (hover != null) out.add(Tab(gradeText(hover.second.first) + " " + hud.formatPoints(hover.second.second), hover.first, hover.second.first))
        else if (grade != null && m.mode == HudModel.Mode.PICK)
            out.add(Tab(gradeText(grade.grade) + " " + hud.formatPoints(grade.shownPoints / 100.0), grade.brawlerKey, grade.grade))
        else if (m.mode == HudModel.Mode.PICK) {
            m.top.replies.firstOrNull()?.let { out.add(Tab(if (m.enemy) tx("Blau danach", "Blue next") else tx("Rot danach", "Red next"), it)) }
            m.counter?.let { out.add(Tab(tx("Konter", "Counter"), it, color = red)) }
        }
        return out
    }

    private fun tabW(t: Tab) = width(t.label, 13f) + 24f + (if (t.face != null) 48f else 0f) + if (t.grade != null) 16f else 0f
    private fun tabsW() = min(565f, tabs(model()).sumOf { tabW(it) + 2.0 }.toFloat() + 40f + 124f * slant)

    private fun band() {
        val m = model()
        bottom = 124f
        val y0 = 28f
        val h = 96f
        plate(0f, 700f, y0, h, Color.BLACK)
        var x = 0f
        val list = tabs(m)
        list.forEachIndexed { i, t ->
            val w = tabW(t)
            plate(x, w, 0f, 28f, if (i == 0) (if (m.enemy || m.mode == HudModel.Mode.BAN) red else white) else bg)
            var tx0 = at(x, 14f) + 10f
            t.grade?.let { gradeIcon(it, tx0 + 6f, 14f, 12f); tx0 += 16f }
            text(t.label, tx0, 14f, 13f, if (i == 0) ink else if (t.color != 0) t.color else if (t.grade != null) t.grade.colorHex.toInt() else white)
            if (t.face != null) icon(t.face, square(at(x + w - 22f, 14f), 14f, 24f))
            x += w + 2f
        }
        plate(x, 34f, 0f, 28f, bg)
        dots(at(x + 17f, 14f), 14f)

        val right = RectF(at(0f, 76f) + 16f, y0 + 20f, 555f, y0 + h - 20f)
        if (menuOpen) { menu(RectF(max(right.left, 280f), right.top, right.right, right.bottom)); if (m.mode == HudModel.Mode.WAIT) text(m.title, right.left, 76f, 18f, white, room = 240f); return }
        if (notice != null) { drawNotice(right, notice!!); return }
        if (m.mode == HudModel.Mode.WAIT) {
            plate(0f, 700f, y0, h, bg)
            glyph(Glyph.Scan, at(0f, 76f) + 34f, 76f, 34f, if (m.calculating) green else muted)
            text(m.title, at(0f, 76f) + 68f, 66f, 20f, if (m.calculating) green else white, room = 440f)
            text(m.sub, at(0f, 76f) + 68f, 90f, 12.5f, if (hud.state.evaluationError != null) red else muted, room = 440f, face = bold)
            return
        }

        // Chance now, its way there and where the suggestion leads (dashed)
        plate(0f, 118f, y0, h, bg)
        val cy = y0 + 24f
        if (m.mode == HudModel.Mode.BAN) banned(10f, y0 + 14f, 32f, 4f, true) { at(0f, it) }
        else {
        text("${blueOf(m)}", at(9f, cy), cy, 36f, blue, counts = true)
        text("${100 - blueOf(m)}", at(110f, cy) - 4f, cy, 22f, red, Paint.Align.RIGHT, counts = true)
        val history = hud.state.pickHistory.sortedBy { it.pickNumber }
        val next = m.top.chance
        val course = history.map { Math.round(it.blueChanceAfter * 100).toInt() } + listOfNotNull(next)
        if (course.isNotEmpty()) steps(course, history.map { it.team } + (if (m.enemy) TeamColor.RED else TeamColor.BLUE), at(8f, 96f), 84f / course.size, y0 + 50f, y0 + 72f, history.size, slant = slant)
        text(tx("Siegchance", "Win chance"), at(8f, 114f), 114f, 11f, muted, room = if (next != null) 66f else 100f, face = bold)
        if (next != null) text("${chance(next)}%", at(112f, 114f) - 4f, 114f, 13f, if (m.enemy) red else blue, Paint.Align.RIGHT, counts = true)
        }

        // The brawlers with their names
        val top = m.top
        x = 120f
        val pw = if (top.partner != null) 106f else 132f
        top.keys.forEachIndexed { i, k ->
            val foot = if (named) 24f else 0f
            if (figures && hud.bitmap("f:" + BrawlerCatalog.canonicalKey(k)) != null) {
                plate(x, pw, y0, h, if (mix || colors) hud.iconColor(BrawlerCatalog.canonicalKey(k)) else el)
                c.save()
                c.clipPath(slanted(x, pw, y0 - 5f, h + 5f))
                val mid = at(x + pw / 2, y0 + (h - foot) / 2)
                figure(k, RectF(mid - pw / 2, y0 - 4f, mid + pw / 2, y0 + h - foot), if (named) 1.7f else 1.45f, tile = false)
                c.restore()
            } else head(k, x, pw, y0, h, .34f)
            if (named) {
                plate(x, pw, y0 + h - 24f, 24f, white)
                val ny = y0 + h - 12f
                text(top.names[i], at(x + pw / 2, ny), ny, 14f, ink, Paint.Align.CENTER, pw - 14f, .6f)
            }
            x += pw + 2f
        }
        val altX = 441f
        val vw = altX - 2f - x
        plate(x, vw, y0, h, bg)
        val vx = at(x + vw / 2, y0 + 38f)
        if (m.mode == HudModel.Mode.BAN) text(tx("Bester Ban", "Best ban"), vx, y0 + 38f, 28f, red, Paint.Align.CENTER, vw - 14f, .5f)
        else text(top.gain, vx, y0 + 38f, 46f, top.color, Paint.Align.CENTER, vw - 14f, .5f)
        if (top.reason.isNotEmpty()) text(top.reason, at(x + vw / 2, y0 + 78f), y0 + 78f, 12f, white, Paint.Align.CENTER, vw - 14f, .8f, bold)
        m.moves.drop(1).forEachIndexed { i, a ->
            val y = y0 + i * 49f
            plate(altX, 300f, y, 47f, el)
            var ax = altX
            val aw = if (a.partner != null) 27f else 44f
            a.keys.forEach { head(it, ax, aw, y, 47f, .4f); ax += aw + 2f }
            val left = at(ax, y + 23f) + 7f
            val name = a.names.joinToString(" + ")
            if (m.mode == HudModel.Mode.BAN) text(if (named) name else "${i + 2}", left, y + 23.5f, 14f, white, room = 559f - left, low = .6f)
            else if (a.partner != null || !named) text(a.gain, left, y + 23.5f, 17f, a.color, room = 559f - left)
            else {
                val split = ' ' in a.name && width(a.name, 11f) > 561f - left
                if (split) lines(a.name, left, y + 13f, 10.5f, 561f - left, white, 2) else text(a.name, left, y + 14f, 12f, white, room = 561f - left, low = .6f)
                text(a.gain, left, y + if (split) 36f else 32f, if (split) 14f else 16f, a.color, room = 559f - left)
            }
        }
    }

    /** Right after a pick: figure, rating and the better pick across the whole band for a few seconds. */
    private fun interlude(h: PickHistoryEntry) {
        val alpha = hud.keepFading()
        val layer = c.saveLayerAlpha(0f, 0f, 565f, 288f, alpha)
        bottom = 288f
        val y0 = 150f
        val color = if (h.team == TeamColor.BLUE) blue else red
        plate(0f, 700f, y0, 138f, Color.BLACK)
        plate(0f, 160f, y0, 138f, color)
        val name = BrawlerCatalog.displayName(h.brawlerKey)
        val key = BrawlerCatalog.canonicalKey(h.brawlerKey)
        val bmp = hud.bitmap("f:$key")
        val f = FigureCatalog.of(key)
        if (bmp != null && f != null) {
            val k = min(254f / 610f, min(254f / f.height, 212f / f.width))
            val cx = 118f
            c.drawBitmap(bmp, null, RectF(cx - f.width * k / 2, 260f - f.height * k, cx + f.width * k / 2, 260f), image)
        } else head(h.brawlerKey, 0f, 160f, y0, 138f)
        plate(0f, 160f, 260f, 28f, bg)
        val chance = Math.round(h.blueChanceAfter * 100).toInt()
        text("$chance% " + tx("für euch", "for you"), at(80f, 274f), 274f, 14f, blue, Paint.Align.CENTER, 140f)

        val better = h.betterKey
        val end = if (better != null) 402f else 700f
        plate(162f, end - 164f, y0 + 40f, 98f, bg)
        val label = gradeText(h.grade)
        val lw = min(150f, width(label, 21f) + 44f)
        plate(162f, lw, y0, 38f, white)
        gradeIcon(h.grade, at(172f, 169f) + 6f, 169f, 13f, ink)
        text(label, at(172f, 169f) + 17f, 169f, 21f, ink, room = lw - 32f)
        plate(164f + lw, end - 166f - lw, y0, 38f, bg)
        if (named) text(name, at(174f + lw, 169f), 169f, 17f, white, room = min(end, 520f) - 184f - lw, low = .6f)
        text(hud.formatPoints(h.shownPoints / 100.0), at(172f, 238f), 238f, 80f, h.grade.colorHex.toInt(), room = min(end, 480f) - 190f, low = .5f)
        if (better != null) {
            head(better, 402f, 300f, y0, 112f, .2f, 165f)
            plate(402f, 300f, 262f, 26f, white)
            text(tx("Besser: ", "Better: ").trim().let { if (named) it + " " + BrawlerCatalog.displayName(better) else it.trimEnd(':', '\uFF1A', ' ') }, at(411f, 275f), 275f, 13f, ink, room = 142f, low = .7f)
        }
        c.restoreToCount(layer)
    }

    private fun endScreen() {
        val m = model()
        val s = hud.state
        bottom = 304f
        plate(0f, 700f, 0f, 304f, Color.BLACK)
        plate(0f, 700f, 0f, 74f, bg)
        val a = text("${blueOf(m)}", at(12f, 37f), 37f, 66f, blue, counts = true)
        val foe = "${100 - blueOf(m)}"
        text(foe, 556f, 37f, 66f, red, Paint.Align.RIGHT)
        val tx0 = at(12f, 37f) + a + 18f
        val room = 556f - width(foe, 66f) - 20f - tx0
        text(m.title, tx0, 27f, 25f, white, room = room)
        text(listOfNotNull(tx("Chance auf den Satz", "Chance to win the set"), hud.expectedElo()).joinToString(" · "), tx0, 53f, 12.5f, muted, room = room, face = bold)

        val o = outcomes()
        val from = 0f
        val total = 565f - at(0f, 92f)
        var x = from
        val up = hud.motion.rise("outcomes")
        c.save()
        if (up < 1f) c.clipRect(0f, 76f, 565f * up, 108f)
        o.forEachIndexed { i, (l, p) ->
            // Every outcome keeps room for its text; the rest is shared by probability.
            val w = 62f + (total - 4 * 62f) * p / max(1, o.sumOf { it.second })
            plate(x, if (i == 3) 300f else w - 2f, 76f, 32f, outcomeColor(i))
            val left = at(x, 92f) + 9f
            val lw = text(l, left, 92f, 13.5f, ink)
            text("$p%", left + lw + 5f, 92f, 13.5f, ink, room = w - lw - 14f, face = bold)
            x += w
        }
        c.restore()

        val snap = s.snapshot
        val picks = (snap?.bluePicks ?: emptyList()).take(3) + (snap?.redPicks ?: emptyList()).take(3)
        val byKey = s.pickHistory.associateBy { BrawlerCatalog.canonicalKey(it.brawlerKey) }
        val w = 86f
        picks.forEachIndexed { i, k ->
            val px = i * (w + 1.5f) + if (i > 2) 5f else 0f
            val own = i < 3
            val me = own && snap?.myBlueSlot == i
            val pw = if (i == 5) 300f else w
            head(k, px, pw, 110f, 72f, .32f, w)
            plate(px, pw, 182f, 36f, if (me) white else if (own) blue else red)
            val name = (if (me) tx("Du", "You") + " · " else "") + BrawlerCatalog.displayName(k)
            text(name, at(px + w / 2, 191f), 191f, 11f, ink, Paint.Align.CENTER, w - 8f, .6f)
            val h = byKey[BrawlerCatalog.canonicalKey(k)]
            if (h != null) {
                val value = hud.formatPoints(h.shownPoints / 100.0)
                val vw = width(value, 16f) + 16f
                val vx = at(px + w / 2, 207f) - vw / 2
                gradeIcon(h.grade, vx + 6f, 207f, 12f, ink)
                text(value, vx + 16f, 207f, 16f, ink)
            }
        }
        plate(0f, 700f, 220f, 84f, bg)
        val history = s.pickHistory.sortedBy { it.pickNumber }
        text(tx("Chance auf dieser Map", "Chance on this map"), at(12f, 232f), 232f, 11.5f, muted, room = 150f, face = bold)
        if (history.isNotEmpty()) steps(history.map { Math.round(it.blueChanceAfter * 100).toInt() }, history.map { it.team }, 22f, 530f / history.size, 256f, 294f, labels = true)
        dots(549f, 70f)
        val r = RectF(290f, 236f, 555f, 286f)
        if (menuOpen) menu(r)
    }

    // ── In game: small labels at the picks themselves ──

    private fun inGame(w: Float, h: Float): List<Item> {
        val items = ArrayList<Item>()
        val m = model()
        val a = areas
        fun part(r: RectF, draw: (RectF) -> Unit) { items.add(Item(r) { draw(r) }) }
        fun panel(r: RectF) = box(r, 8f, bg, line)

        // Grid of the draft (as in the recognition: 2000 units wide) from the first portrait and the bottom row.
        val p0 = a?.picks?.get(0)?.get(0)
        val k = if (p0 != null) (p0.width * w / 208.0).toFloat() else h / 1048f
        val ox = if (p0 != null) (p0.x * w).toFloat() - 16f * k else 0f
        val oy = if (p0 != null) (p0.y * h).toFloat() - 156f * k else 0f
        fun gx(u: Float) = ox + u * k
        fun gy(u: Float) = oy + u * k
        val keep = if (a == null) emptyList() else (a.picks.flatten() + a.bans + a.map).map { RectF((it.x * w).toFloat(), (it.y * h).toFloat(), ((it.x + it.width) * w).toFloat(), ((it.y + it.height) * h).toFloat()) }
        fun free(r: RectF) = r.left >= 0f && r.top >= 0f && r.right <= w && r.bottom <= h &&
            keep.none { RectF.intersects(it, r) } && items.none { RectF.intersects(it.r, r) }
        fun place(vararg options: RectF): RectF? = options.firstOrNull(::free)

        // The button is always there.
        val bx = min(gx(790f), w - 48f).coerceAtLeast(4f)
        val by = min(gy(930f), h - 44f)
        val button = RectF(bx, by, bx + 40f, by + 40f)
        menuAt = button.centerX() to button.centerY()
        part(button) { r -> box(r, 20f, bg, if (hud.state.notice != null) yellow else line); glyph(if (hud.state.notice != null) Glyph.EyeOff else Glyph.Scan, r.centerX(), r.centerY(), 20f, if (hud.state.notice != null) yellow else white) }
        if (menuOpen) {
            val mw = 240f
            val left = if (button.right + 6f + mw <= w) button.right + 6f else button.left - 6f - mw
            part(RectF(left, by - 2f, left + mw, by + 42f)) { menu(it, 12f) }
        }
        if (a == null || m.mode == HudModel.Mode.WAIT) return items

        val snap = hud.state.snapshot ?: return items
        val byKey = hud.state.pickHistory.associateBy { BrawlerCatalog.canonicalKey(it.brawlerKey) }
        fun rect(i: Int) = keep[i * 2]
        fun note(slot: Int, key: String) {
            val e = byKey[BrawlerCatalog.canonicalKey(key)] ?: return
            val p = rect(slot)
            val tall = RectF(p.left - 31f, p.centerY() - 19f, p.left - 2f, p.centerY() + 19f)
            val flat = 52f
            val r = (if (slot < 3) place(tall, RectF(p.right + 3f, p.bottom - 20f, p.right + 3f + flat, p.bottom))
                else place(RectF(p.centerX() - flat / 2, p.top - 21f, p.centerX() + flat / 2, p.top - 2f))) ?: return
            part(r) {
                box(it, 6f, bg)
                val v = hud.formatPoints(e.shownPoints / 100.0)
                val col = e.grade.colorHex.toInt()
                if (it.height() > it.width()) {
                    gradeIcon(e.grade, it.centerX(), it.top + 12f, 12f)
                    text(v, it.centerX(), it.bottom - 11f, 11.5f, col, Paint.Align.CENTER, it.width() - 3f)
                } else {
                    gradeIcon(e.grade, it.left + 10f, it.centerY(), 10f)
                    text(v, it.left + 18f, it.centerY(), 12f, col, room = it.width() - 21f)
                }
            }
        }

        // Chance between the teams, right where the game writes "VS"
        val vs = RectF(gx(370f) - 36f, gy(785f) - 13f, gx(370f) + 36f, gy(785f) + 13f)
        if (m.mode != HudModel.Mode.BAN && free(vs)) part(vs) { r ->
            box(r, 5f, Color.BLACK)
            val split = r.left + 2f + (r.width() - 4f) * blueOf(m).coerceIn(36, 64) / 100f
            fill.color = blue
            c.drawRect(r.left + 2f, r.top + 2f, split - 1f, r.bottom - 2f, fill)
            fill.color = red
            c.drawRect(split + 1f, r.top + 2f, r.right - 2f, r.bottom - 2f, fill)
            text("${blueOf(m)}", (r.left + 2f + split) / 2, r.centerY(), 14f, ink, Paint.Align.CENTER, counts = true)
            text("${100 - blueOf(m)}", (split + r.right - 2f) / 2, r.centerY(), 14f, ink, Paint.Align.CENTER, counts = true)
        }

        // The suggestion on the open place of the team that picks
        // A figure is taller than its panel: [rise] is the free space above.
        fun chip(r: RectF, key: String, name: String, big: String?, color: Int, rise: Float = 0f) = part(RectF(r.left, r.top - rise, r.right, r.bottom)) {
            val p = RectF(it.left, it.top + rise, it.right, it.bottom)
            panel(p)
            val s = p.height()
            if (!(figures && figure(key, RectF(p.left + 2f, it.top + 1f, p.left + s + 4f, p.bottom - 1f)))) icon(key, RectF(p.left, p.top, p.left + s, p.bottom), 8f)
            val x = p.left + s + 7f
            if (big != null) text(big, x, if (named) p.top + s * .33f else p.centerY(), if (named) 19f else 21f, color, room = p.right - x - 4f)
            if (named && big != null) text(name, x, p.top + s * .76f, 12f, white, room = p.right - x - 4f)
            else if (named) lines(name, x, p.centerY(), 12.5f, p.right - x - 4f, white, 2)
        }
        val chipW = if (named) 118f else 96f
        val hover = hud.hovered()
        if (m.mode == HudModel.Mode.PICK) {
            val top = m.top
            if (!m.enemy) top.keys.forEachIndexed { i, key ->
                val slot = snap.bluePicks.size + i
                if (slot < 3) {
                    val p = rect(slot)
                    val gain = if (i > 0) null else if (hover != null) hud.formatPoints(hover.second.second) else top.gain
                    val shown = if (i == 0 && hover != null) hover.first else key
                    // The place is still empty: the game shows nothing beside it, so the chip gets the whole height.
                    val ch = min(44f, p.height() - 4f)
                    val rise = if (figures) max(0f, (p.height() - ch) / 2) else 0f
                    val r = RectF(p.right + 4f, p.centerY() - ch / 2 + rise, p.right + 4f + chipW, p.centerY() + ch / 2 + rise)
                    // The game writes the name of the player at the lower edge of the place.
                    r.offset(0f, -min(10f, p.height() * .2f))
                    // The partner without a name is only a picture.
                    if (gain == null && !named) r.right = r.left + ch + if (figures) 6f else 0f
                    chip(if (free(r)) r else RectF(r.left, r.top, min(r.right, gx(596f)), r.bottom), shown, BrawlerCatalog.displayName(shown), gain, if (hover != null) hover.second.first.colorHex.toInt() else top.color, rise * 2)
                }
            } else {
                val y = gy(835f)
                top.keys.forEachIndexed { i, key -> chip(RectF(bx, y - i * 45f - 42f + 42f * (top.keys.size - 1), bx + if (i > 0 && !named) 48f else chipW + 4f, y - i * 45f + 42f * (top.keys.size - 1)), key, top.names[i], if (i == 0) top.gain else null, red) }
            }
            // What the other team answers
            top.replies.firstOrNull()?.takeIf { !m.enemy }?.let { key ->
                part(RectF(bx - 4f, by - 62f, bx + 44f, by - 6f)) {
                    panel(it)
                    round(key, it.centerX(), it.top + 20f, 32f, red)
                    text(tx("danach", "next"), it.centerX(), it.bottom - 10f, 10.5f, white, Paint.Align.CENTER, it.width() - 4f)
                }
            }
        }
        snap.bluePicks.take(3).forEachIndexed { i, key -> note(i, key) }
        snap.redPicks.take(3).forEachIndexed { i, key -> note(3 + i, key) }

        // At the right edge: everything that has no place of its own
        val msg = fresh?.takeIf { m.mode != HudModel.Mode.DONE }
        val ey = h * .62f
        when {
            msg != null -> part(RectF(w - 236f, ey - 27f, w - 4f, ey + 27f)) { panel(it); message(it, msg, true) }
            m.mode == HudModel.Mode.DONE -> part(RectF(w - 236f, ey - 27f, w - 4f, ey + 27f)) { r ->
                panel(r)
                val n = percent(blueOf(m), r.left + 10f, r.centerY(), 30f, blue)
                val elo = hud.expectedElo()
                text(m.title, r.left + n + 22f, if (elo != null) r.centerY() - 8f else r.centerY(), 15f, white, room = r.width() - n - 30f)
                if (elo != null) text(elo, r.left + n + 22f, r.centerY() + 11f, 11.5f, muted, room = r.width() - n - 30f, face = bold)
            }
            m.mode == HudModel.Mode.BAN -> {
                val top = ey - 60f
                part(RectF(w - 140f, top - 30f, w - 4f, top - 4f)) {
                    box(it, 8f, red)
                    text(m.sub, it.right - 9f, it.centerY(), 13f, ink, Paint.Align.RIGHT)
                    text(m.title, it.left + 9f, it.centerY(), 13f, ink, room = it.width() - 50f)
                }
                part(RectF(w - 140f, top, w - 4f, top + 54f)) {
                    panel(it)
                    if (!(figures && figure(m.top.key, RectF(it.left + 3f, it.top + 2f, it.left + 51f, it.bottom - 1f)))) icon(m.top.key, square(it.left + 27f, it.centerY(), 44f))
                    val x = it.left + 56f
                    if (named) text(m.top.name, x, it.centerY() - 8f, 13.5f, white, room = it.right - x - 5f)
                    text(tx("Bester Ban", "Best ban"), x, it.centerY() + if (named) 10f else 0f, if (named) 11.5f else 13f, red, room = it.right - x - 5f, face = bold)
                }
                m.moves.drop(1).forEachIndexed { i, v ->
                    val r = if (named) RectF(w - 140f, top + 58f + i * 42f, w - 4f, top + 96f + i * 42f) else RectF(w - 140f + i * 70f, top + 58f, w - 74f + i * 70f, top + 104f)
                    part(r) {
                        panel(it)
                        icon(v.key, if (named) square(it.left + 21f, it.centerY(), 30f) else square(it.centerX(), it.centerY(), 38f))
                        if (named) text(v.name, it.left + 43f, it.centerY(), 12.5f, white, room = it.width() - 48f)
                    }
                }
            }
            else -> m.moves.drop(1).forEachIndexed { i, v ->
                val wide = 84f + 26f * (v.keys.size - 1)
                part(RectF(w - wide - 4f, ey + i * 44f - 60f, w - 4f, ey + i * 44f - 20f)) {
                    panel(it)
                    pair(v, it.left + 21f + 13f * (v.keys.size - 1), it.centerY(), 30f)
                    val x = it.left + 42f + 26f * (v.keys.size - 1)
                    text(v.gain, x, it.centerY(), 14f, v.color, room = it.right - x - 5f)
                }
            }
        }
        return items
    }
}

/**
 * Between flat and 3D: the coloured tile of the flat icon at the bottom of [r], the figure in it from the chest up,
 * its head above the edge.
 */
/** How far a figure looks out of its place. */
private const val OUT = 8f

internal fun drawMix(c: Canvas, b: android.graphics.Bitmap, f: com.slesdrafts.slengine.model.FigureCatalog.Figure, color: Int, r: RectF, alpha: Float, fill: Paint, image: Paint) {
    val s = min(r.width() * .92f, r.height() * .8f)
    val t = RectF(r.centerX() - s / 2, r.bottom - s, r.centerX() + s / 2, r.bottom)
    val q = s * .2f
    val a = (alpha * 255).toInt()
    fill.color = color
    fill.alpha = a
    c.drawRoundRect(t, q, q, fill)
    val top = t.bottom - s * 1.22f
    val k = min(s * 1.95f / f.height, s * 1.6f / f.width)
    c.save()
    // Rounded at the bottom like the tile, open above it.
    c.clipPath(Path().apply { addRoundRect(RectF(t.left, top - s, t.right, t.bottom), q, q, Path.Direction.CW) })
    image.alpha = a
    c.drawBitmap(b, null, RectF(r.centerX() - f.width * k / 2, top, r.centerX() + f.width * k / 2, top + f.height * k), image)
    image.alpha = 255
    c.restore()
    fill.alpha = 255
}
