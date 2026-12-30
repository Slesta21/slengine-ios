package com.slesdrafts.slengine.service

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.ColorUtils
import com.slesdrafts.slengine.R
import com.slesdrafts.slengine.engine.AdviceGroup
import com.slesdrafts.slengine.engine.AdviceRole
import com.slesdrafts.slengine.engine.AdviceSource
import com.slesdrafts.slengine.engine.AdviceTiming
import com.slesdrafts.slengine.engine.AdviceTurn
import com.slesdrafts.slengine.engine.DraftAdvice
import com.slesdrafts.slengine.model.BrawlerCatalog
import com.slesdrafts.slengine.model.DraftPhase
import com.slesdrafts.slengine.model.DraftPlan
import com.slesdrafts.slengine.model.FigureCatalog
import com.slesdrafts.slengine.model.OverlayStyle
import com.slesdrafts.slengine.model.PickGrade
import com.slesdrafts.slengine.model.PickHistoryEntry
import com.slesdrafts.slengine.model.SetEnd
import com.slesdrafts.slengine.model.TeamColor
import com.slesdrafts.slengine.model.tx
import com.slesdrafts.slengine.ui.Glyph
import com.slesdrafts.slengine.vision.core.DraftAreas
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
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

/* The Frost look is by Articuno227 (github.com/Articuno227/slengine-frost), used with permission. */
private const val FROST_WIDTH = 326f
private const val FROST_HEIGHT = 200f

// The HUD's normal text fitter safely ellipsizes long source strings; never paraphrase them.
private fun String.singleFrostLine() = replace('\n', ' ').replace('\r', ' ').replace('\t', ' ').trim()

/** Independent display roles. A known current answer wins over a next forecast for that role. */
internal data class FrostAdviceColumn(val role: AdviceRole, val names: String, val timing: AdviceTiming, val source: AdviceSource) {
    val provisional: Boolean get() = timing == AdviceTiming.NEXT || source != AdviceSource.SERVER
}
internal data class FrostAdviceColumns(val own: FrostAdviceColumn?, val teammates: FrostAdviceColumn?, val unknown: FrostAdviceColumn?)

internal fun frostAdviceColumns(advice: DraftAdvice): FrostAdviceColumns {
    fun forRole(role: AdviceRole): FrostAdviceColumn? {
        fun from(group: AdviceGroup?): FrostAdviceColumn? {
            if (group == null) return null
            val names = group.slots.filter { it.role == role }.map { BrawlerCatalog.displayName(it.key) }
            if (names.isEmpty()) return null
            return FrostAdviceColumn(role, names.joinToString(" + "), group.timing, group.source)
        }
        return from(advice.current) ?: from(advice.next)
    }
    return FrostAdviceColumns(forRole(AdviceRole.OWN), forRole(AdviceRole.TEAMMATE), forRole(AdviceRole.UNKNOWN))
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
    /** The number stands on the trading cards; otherwise only what they are made of tells how good a pick is. */
    private val scored get() = hud.state.settings.overlayScore
    private val trading get() = hud.state.settings.overlayTrading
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
        // A Frost ranking is always the exact, provenance-checked CURRENT server response.
        // The ordinary ban/end renderer remains unchanged.
        val checked = if (style == OverlayStyle.FROST && snap?.phase == DraftPhase.PICK) frostAdviceData() else null
        val eval = if (checked != null) checked.currentRanked else s.evaluation?.takeIf { snap != null && it.mapKey == snap.mapKey }
        val blueNow = eval?.bluePercent ?: 50
        if (snap?.phase == DraftPhase.FINISHED && eval != null) {
            val set = SetEnd.bluePercent(eval.blueWinChance, s.eloEstimate)
            return HudModel(HudModel.Mode.DONE, hud.setTitle(set), "", "", white, false, set, emptyList(), null)
        }
        val ban = snap?.phase == DraftPhase.BAN
        val same = eval != null && (ban || eval.activeTeam == snap!!.currentTurnTeam)
        if (!same || (if (ban) eval!!.bans.isEmpty() else eval!!.picks.isEmpty())) {
            val (title, sub, busy) = hud.waiting()
            return HudModel(HudModel.Mode.WAIT, title, sub, "", white, false, blueNow, emptyList(), null, busy)
        }
        if (ban) {
            val moves = eval!!.bans.take(3).map { HudMove(it.key, it.displayName, null, null, tx("Ban", "Ban"), 0.0, red, null, emptyList(), if (style == OverlayStyle.FROST) it.reason.split(" · ").map { it.singleFrostLine() }.filter { it.isNotBlank() }.distinct().take(2).joinToString(" · ") else it.reason.substringBefore(" · ")) }
            return HudModel(HudModel.Mode.BAN, tx("Ban-Phase", "Ban Phase"), "${snap!!.bans.size.coerceAtMost(6)}/6", tx("Ban-Phase", "Ban Phase"), red, false, blueNow, moves, null)
        }
        val enemy = eval!!.activeTeam == TeamColor.RED
        val before = if (enemy) 1.0 - eval.blueWinChance else eval.blueWinChance
        val duo = snap!!.isDoublePickTurn
        val moves = eval.picks.take(if (style == OverlayStyle.STRATEGE) 4 else 3).map {
            val v = com.slesdrafts.slengine.model.pointsOf(it, before)
            val alt = it !== eval.picks.first()
            val g = hud.formatPoints(v)
            HudMove(
                it.key, it.displayName, if (duo) it.partnerKey?.takeIf(String::isNotEmpty) else null, if (duo && !it.partnerKey.isNullOrEmpty()) it.partnerName else null,
                g, v * 100, if (alt) (if (v <= -0.03) red else white) else if (enemy) red else if (g.startsWith("+")) green else if (g.startsWith("\u2212")) red else white,
                if (enemy) 100 - it.winPercent else it.winPercent, it.replies,
                // Frost explains only #1 of the CURRENT server ranking, never a local forecast.
                if (style == OverlayStyle.FROST) {
                    if (alt) "" else it.reasons.asSequence().map { reason -> reason.singleFrostLine() }.filter { reason -> reason.isNotBlank() }.distinct().take(2).joinToString(" · ")
                } else if (eval.poolMissed && !alt) hud.poolMissedText(eval) else hud.reason(it, !duo || it.partnerKey.isNullOrEmpty()),
            )
        }
        val mate = if (checked != null) checked.turn == AdviceTurn.TEAMMATE else !enemy && snap.myBlueSlot != null && !snap.isMyOwnPickTurn
        val uncertain = checked?.turn == AdviceTurn.UNKNOWN
        return HudModel(
            HudModel.Mode.PICK,
            if (enemy) tx("Gegner am Zug", "Enemy turn") else if (uncertain) tx("Dein Platz ist unbekannt", "Your slot is unknown") else if (mate) tx("Mate am Zug", "Teammate's turn") else eval.pool?.takeIf { !eval.poolMissed }?.title ?: tx("Du bist dran", "Your turn"), "",
            if (enemy) tx("Gegner", "Enemy") else if (uncertain) tx("Team", "Team") else if (mate) "Mate" else eval.pool?.let { if (eval.poolMissed) tx("Alle", "All") else hud.poolTag(it) } ?: tx("Du", "YOU"), if (enemy) red else if (mate || uncertain) blue else white,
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
        OverlayStyle.FROST -> FROST_WIDTH to FROST_HEIGHT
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
        OverlayStyle.FROST -> listOf(RectF(0f, 0f, FROST_WIDTH, FROST_HEIGHT))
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
            OverlayStyle.FROST -> frost()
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

    // Frost keeps the advice in its own reserved area; it never paints over the ranked choices.
    // All bounds are fixed so an asynchronous response cannot resize or relocate the window.
    private val frostBounds = RectF(0f, 0f, FROST_WIDTH, FROST_HEIGHT)
    private val frostAdvice = RectF(8f, 28f, FROST_WIDTH - 8f, 82f)
    private val frostPanel = RectF(8f, 88f, FROST_WIDTH - 8f, FROST_HEIGHT - 8f)
    private val frostInk = 0xff07111d.toInt()
    private val frostSurface = 0xff102637.toInt()
    private val frostLine = 0xff29465a.toInt()
    private val frostAccent = 0xff81e5f7.toInt()
    private val frostRows = Array(3) { i ->
        // Reserve the reason line below #1 even when no reason is available.
        val cy = 118f + 23f * i + if (i == 0) 0f else 14f
        Pair(RectF(29f, cy - 10f, 49f, cy + 10f), RectF(51f, cy - 10f, 71f, cy + 10f))
    }
    private var frostCachedState: com.slesdrafts.slengine.model.OverlayHudState? = null
    private var frostCachedAdvice: DraftAdvice? = null
    private var frostCachedColumns: FrostAdviceColumns? = null
    private fun frostAdviceData(): DraftAdvice {
        val current = hud.state
        if (frostCachedState !== current) {
            frostCachedState = current
            frostCachedAdvice = strictAdvice(current)
            frostCachedColumns = frostAdviceColumns(frostCachedAdvice!!)
        }
        return frostCachedAdvice!!
    }
    private fun frostColumns(): FrostAdviceColumns { frostAdviceData(); return frostCachedColumns!! }

    private fun adviceStage(column: FrostAdviceColumn): String {
        val whenText = if (column.timing == AdviceTiming.NEXT) "NEXT" else "NOW"
        return when (column.source) {
            AdviceSource.SERVER -> whenText
            AdviceSource.LOCAL -> "$whenText · LOCAL"
            AdviceSource.RETAINED_SERVER_PAIR -> "$whenText · PAIR"
        }
    }

    private fun adviceColumn(column: FrostAdviceColumn?, label: String, x: Float, room: Float) {
        val accent = when { column == null -> muted; column.provisional -> 0xff51dfed.toInt(); else -> 0xffb5f649.toInt() }
        text(label, x, 40f, 10.5f, muted, room = room, face = bold)
        if (column == null) text("—", x, 65f, 18f, muted, room = room)
        else {
            text(adviceStage(column), x, 53f, 10f, accent, room = room, face = bold)
            text(column.names, x, 68f, 14.5f, white, room = room, low = .75f, face = bold)
        }
    }

    private fun frost() {
        if (menuOpen) return menu(frostBounds)
        notice?.let { return drawNotice(frostBounds, it) }
        val state = hud.state
        val m = model()
        val advice = frostAdviceData()
        val reliable = !state.readingMap && state.captureProblem == CaptureWatch.Problem.NONE && state.snapshot?.fitsOrder != false
        val waiting = if (!reliable) hud.waiting() else null
        box(frostBounds, 12f, frostInk, frostLine)
        text("FROST", 12f, 14f, 13f, frostAccent)
        val header = waiting?.first ?: m.title
        text(header, FROST_WIDTH - 42f, 14f, 12.5f, if (reliable) m.tagColor else muted,
            Paint.Align.RIGHT, FROST_WIDTH - 108f, .8f, bold)
        dots(FROST_WIDTH - 22f, 14f)
        box(frostAdvice, 9f, frostSurface)
        if (reliable && state.snapshot?.phase == DraftPhase.PICK) {
            val columns = frostColumns()
            if (columns.own == null && columns.teammates == null && columns.unknown != null) {
                // A missing/ambiguous player slot must never be labelled YOU or TEAMMATE.
                adviceColumn(columns.unknown, tx("Dein Platz ist unbekannt", "Your slot is unknown"), 17f, FROST_WIDTH - 34f)
            } else {
                rule(FROST_WIDTH / 2f, frostAdvice.top + 5f, frostAdvice.bottom - 5f)
                val room = FROST_WIDTH / 2f - 25f
                adviceColumn(columns.own, tx("Dein Pick", "Your pick"), 17f, room)
                adviceColumn(columns.teammates, tx("Mate-Pick", "Teammate pick"), FROST_WIDTH / 2f + 9f, room)
            }
        } else {
            val label = if (!reliable) waiting?.first ?: m.title else m.title
            text(label, 17f, 48f, 15f, white, room = FROST_WIDTH - 34f)
            val detail = waiting?.second ?: m.sub
            if (detail.isNotBlank()) text(detail, 17f, 68f, 11f, muted, room = FROST_WIDTH - 34f, face = bold)
        }

        box(frostPanel, 9f, frostSurface)
        if (!reliable || m.mode == HudModel.Mode.WAIT) {
            text(tx("Warte auf die Auswertung", "Waiting for evaluation"), 17f, 129f, 14f, muted,
                room = FROST_WIDTH - 34f)
            return
        }
        if (m.mode == HudModel.Mode.DONE) {
            val blue = blueOf(m)
            text(tx("Siegchance", "Win chance"), 17f, 102f, 11f, muted, face = bold)
            text("$blue%", 17f, 125f, 22f, frostAccent, counts = true)
            if (eloKnown()) eloGrid(RectF(100f, 95f, FROST_WIDTH - 14f, 152f), 12f)
            if (hud.ownBuild() != null) build(RectF(17f, 151f, FROST_WIDTH - 16f, 176f), 20f)
            return
        }

        val ranking = when {
            m.mode == HudModel.Mode.BAN -> tx("Ban-Vorschläge", "Ban suggestions")
            m.enemy -> tx("Gegner-Vorschläge", "Enemy suggestions")
            advice.turn == AdviceTurn.OWN || advice.turn == AdviceTurn.BOTH -> tx("Deine Vorschläge", "Your ranked suggestions")
            else -> tx("Rangliste", "Ranked suggestions")
        }
        text(ranking, 17f, 98f, 10.5f, muted, room = FROST_WIDTH - 34f, face = bold)
        // This line belongs to the first item of the labelled current ranking, not the advice panel.
        // No explanation is drawn for local tips or forecasts; no reason is inferred from odds.
        m.moves.firstOrNull()?.reason?.takeIf { it.isNotBlank() }?.let { reason ->
            val rank = if (m.mode == HudModel.Mode.PICK) advice.rankedEntries.firstOrNull()?.rank ?: 1 else 1
            text(tx("Warum", "Why") + " #$rank: " + reason, 29f, 136f, 11.5f, muted,
                room = FROST_WIDTH - 45f, low = .9f, face = bold)
        }
        // Show the renderer's normal three ranked moves even while team advice is present.
        // Names for a pair are explicit, without adding enemy-counter warnings or fabricated odds.
        for (i in 0 until min(3, m.moves.size)) {
            val move = m.moves[i]
            val (first, second) = frostRows[i]
            val cy = first.centerY()
            val rank = if (m.mode == HudModel.Mode.PICK) advice.rankedEntries.getOrNull(i)?.rank ?: i + 1 else i + 1
            text("#$rank", 17f, cy, 11f, if (i == 0) frostAccent else muted,
                Paint.Align.CENTER, room = 20f, face = bold)
            frostPortrait(move.key, first)
            move.partner?.let { frostPortrait(it, second) }
            val x = if (move.partner == null) 54f else 76f
            val name = if (move.partner != null) move.name + " + " + (move.partnerName ?: BrawlerCatalog.displayName(move.partner)) else move.name
            if (i == 0 && m.mode == HudModel.Mode.PICK && (advice.turn == AdviceTurn.OWN || advice.turn == AdviceTurn.BOTH))
                nameKit(if (named) name else "", move.key, x, cy, 13f, white, FROST_WIDTH - x - 58f, 13f, low = .75f)
            else if (named) text(name, x, cy, 13f, white, room = FROST_WIDTH - x - 58f, low = .75f)
            val gain = if (m.mode == HudModel.Mode.BAN) "" else move.gain
            if (gain.isNotBlank()) text(gain, FROST_WIDTH - 16f, cy, 12f, move.color, Paint.Align.RIGHT, 46f, face = bold)
        }
    }

    private fun frostPortrait(key: String, r: RectF) {
        val ring = if (colors) hud.iconColor(BrawlerCatalog.canonicalKey(key)) else 0
        if (figures) {
            c.save()
            c.clipRect(r)
            val drawn = figure(key, r, tile = mix || colors)
            c.restore()
            if (drawn) return
        }
        icon(key, r, 5f, ring)
    }

    // Small helpers, all in dp.

    private fun pip() {
        val bounds = RectF(0f, 0f, 154f, 88f)
        if (menuOpen) return menu(bounds)
        notice?.let { return drawNotice(bounds, it) }
        val m = model()
        val guide = hud.pip
        if (m.mode == HudModel.Mode.DONE) {
            if (eloKnown()) {
                box(RectF(0f, 8f, 154f, 80f), 12f, bg)
                text(m.title, 62f, 22f, 14f, white, Paint.Align.CENTER, 114f)
                eloGrid(RectF(4f, 32f, 120f, 78f), 12.5f)
                dots(136f, 44f)
                return
            }
            val built = hud.ownBuild() != null || anyBuild
            box(RectF(0f, if (built) 8f else 20f, 154f, if (built) 80f else 68f), 12f, bg)
            if (anyBuild) { stack(RectF(28f, 10f, 116f, 78f)); dots(136f, 44f); return }
            text(m.title, 62f, if (built) 26f else 44f, 17f, white, Paint.Align.CENTER, 114f)
            if (built) build(RectF(8f, 42f, 116f, 74f), 29f, words = false)
            dots(136f, 44f)
            return
        }
        val label = guide.choice?.label(guide.found) ?: m.title
        val built = guide.choice?.takeIf { !it.ban && kitWidth(it.key, 20f) > 0f }
        val bubble = if (built != null) RectF(2f, 23f, 85f, 67f) else RectF(2f, 29f, 85f, 59f)
        val tail = shape("M80 37 L92 44 L80 51 Z")
        stroke.strokeJoin = Paint.Join.ROUND
        stroke.strokeWidth = 4f
        stroke.color = ink
        c.drawPath(tail, stroke)
        c.drawRoundRect(bubble, 8f, 8f, stroke)
        fill.color = white
        c.drawPath(tail, fill)
        c.drawRoundRect(bubble, 8f, 8f, fill)
        text(label, bubble.centerX(), if (built != null) 34.5f else 44f, 15f, ink, Paint.Align.CENTER, 76f, .63f, arcade)
        built?.let { kit(it.key, bubble.centerX(), 54f, 20f, true) }
        dots(43f, if (built != null) 12f else 15f)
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

    private fun picture(key: String, clip: Path, r: RectF, focusY: Float = .3f, alpha: Int = 255, radius: Float = 0f, skew: Float = 0f, own: Boolean = false, bare: Boolean = false) {
        val k = BrawlerCatalog.canonicalKey(key)
        // Cut to a band the frame would be lost, so there it stays the plain picture.
        val bmp = if (skew == 0f && !bare) hud.portrait(k) else hud.bitmap("b:$k")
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

    /** Gadget and Star Power of [key], each [s] large, from [x] or centred on it. Returns their width. */
    private fun kit(key: String, x: Float, cy: Float, s: Float, centred: Boolean = false): Float {
        val w = kitWidth(key, s)
        if (w > 0f) hud.drawBuild(c, hud.duo(key), if (centred) x - w / 2 else x, cy, s, 2f, 1f)
        return w
    }

    private fun kitWidth(key: String, s: Float) = hud.duo(key).size.let { if (it == 0) 0f else it * (s + 2f) - 2f }

    /** A name with its build right behind it; the name gives way first. An empty [name] leaves the build in its place. */
    private fun nameKit(name: String, key: String, x: Float, cy: Float, size: Float, color: Int, room: Float, s: Float, centred: Boolean = false, low: Float = .6f) {
        val kw = kitWidth(key, s)
        if (kw == 0f) { if (name.isNotEmpty()) text(name, x, cy, size, color, if (centred) Paint.Align.CENTER else Paint.Align.LEFT, room, low); return }
        if (name.isEmpty()) { kit(key, x, cy, s, centred); return }
        val gap = s * .28f
        val free = room - kw - gap
        val w = width(name, size)
        val nw = min(w * (free / w).coerceIn(low, 1f), free)
        val left = if (centred) x - (nw + gap + kw) / 2 else x
        text(name, left, cy, size, color, room = free, low = low)
        kit(key, left + nw + gap, cy, s)
    }

    private fun duelColor(p: DraftPlan.Pair) = if (p.good) green else if (p.bad) red else white

    /**
     * Ours, an arrow, theirs: who goes on whom. The arrow grows out of ours and brings theirs along.
     * [down]: one below the other. [n] = its place in the row. Takes [duelW] × [s].
     */
    private fun duel(p: DraftPlan.Pair, x: Float, y: Float, s: Float, n: Int, down: Boolean = false) {
        val gap = s * GAP
        val t = hud.motion.rise("duel ${p.blue} ${p.red}", n)
        val color = duelColor(p)
        icon(p.blue, RectF(x, y, x + s, y + s), s * .26f, if (p.own) white else blue)
        val from = (if (down) y else x) + s + gap * .2f
        val tip = from + gap * .62f * t
        val mid = (if (down) x else y) + s / 2
        val head = s * .15f
        stroke.color = color
        stroke.strokeWidth = max(1.6f, s * .085f)
        stroke.strokeCap = Paint.Cap.ROUND
        stroke.strokeJoin = Paint.Join.ROUND
        c.drawPath(Path().apply {
            if (down) { moveTo(mid, from); lineTo(mid, tip); moveTo(mid - head, tip - head); lineTo(mid, tip); lineTo(mid + head, tip - head) }
            else { moveTo(from, mid); lineTo(tip, mid); moveTo(tip - head, mid - head); lineTo(tip, mid); lineTo(tip - head, mid + head) }
        }, stroke)
        stroke.strokeCap = Paint.Cap.BUTT
        stroke.strokeJoin = Paint.Join.MITER
        if (t <= 0f) return
        val at = s + gap - gap * .5f * (1f - t)
        icon(p.red, if (down) RectF(x, y + at, x + s, y + at + s) else RectF(x + at, y, x + at + s, y + s), s * .26f, red, (255 * t).toInt())
    }

    private fun duelW(s: Float) = s * (2 + GAP)

    /** Whom the player keeps away from: struck through. */
    private fun avoided(key: String, r: RectF) {
        icon(key, r, r.width() * .26f, 0, 150)
        stroke.color = red
        stroke.strokeWidth = max(1.8f, r.width() * .09f)
        stroke.strokeCap = Paint.Cap.ROUND
        c.drawLine(r.left + r.width() * .1f, r.bottom - r.height() * .1f, r.right - r.width() * .1f, r.top + r.height() * .1f, stroke)
        stroke.strokeCap = Paint.Cap.BUTT
        c.drawRoundRect(r, r.width() * .26f, r.width() * .26f, stroke)
    }

    /** All three duels in one line and whom to avoid, as large as the line allows, at most [most]. */
    private fun duelRow(plan: DraftPlan, r: RectF, most: Float) {
        val n = plan.pairs.size
        val word = plan.avoid?.let { width(tx("Meiden", "Avoid"), 10.5f, bold) + 5f } ?: 0f
        fun fit(avoid: Boolean, word: Float) = min(min(most, r.height()), (r.width() - 12f * (n - 1 + if (avoid) 1 else 0) - word) / (n * (2 + GAP) + if (avoid) 1f else 0f))
        var avoid = plan.avoid != null
        var w = word
        if (avoid && fit(true, w) < most * .9f) w = 0f
        if (avoid && fit(true, w) < min(16f, most)) avoid = false
        if (!avoid) w = 0f
        val s = fit(avoid, w)
        val parts = n + if (avoid) 1 else 0
        val gap = min(30f, (r.width() - n * duelW(s) - (if (avoid) s + w else 0f)) / max(1, parts - 1))
        var x = r.left
        val y = r.centerY() - s / 2
        plan.pairs.forEachIndexed { i, p ->
            if (i > 0) rule(x - gap / 2, y + 2f, y + s - 2f)
            duel(p, x, y, s, i)
            x += duelW(s) + gap
        }
        if (avoid) {
            rule(x - gap / 2, y + 2f, y + s - 2f)
            if (w > 0f) text(tx("Meiden", "Avoid"), x, r.centerY(), 10.5f, muted, face = bold)
            avoided(plan.avoid!!, RectF(x + w, y, x + w + s, y + s))
        }
    }

    /** One duel per row with names and points. */
    private fun duelList(plan: DraftPlan, r: RectF) {
        val h = min(27f, r.height() / plan.pairs.size)
        val s = h - 4f
        plan.pairs.forEachIndexed { i, p ->
            val y = r.top + i * h
            val cy = y + h / 2
            duel(p, r.left, y + 2f, s, i)
            val value = text(hud.formatPoints(p.points / 100), r.right, cy, 13f, duelColor(p), Paint.Align.RIGHT)
            if (named) text(BrawlerCatalog.displayName(p.blue) + " \u203A " + BrawlerCatalog.displayName(p.red), r.left + duelW(s) + 9f, cy, 12.5f, if (p.own) white else muted, room = r.width() - duelW(s) - value - 16f, low = .75f, face = if (p.own) heavy else bold)
        }
    }

    /** One row per teammate: brawler, name and build; the own one stands out if it is known. */
    private fun teamRow(b: FloatingHudView.TeamBuild, r: RectF, s: Float, size: Float) = hud.faded(c, r, b.dim) {
        val cy = r.centerY()
        icon(b.key, RectF(r.left, cy - s / 2, r.left + s, cy + s / 2), 6f)
        val i = s
        val left = r.right - b.parts.size * (i + 5f) + 5f
        hud.drawBuild(c, b.parts, left, cy, i, 5f, 1f)
        var x = r.left + s + 6f
        val you = tx("DU", "YOU")
        val tag = if (b.own) width(you, 10f) + 10f else 0f
        if (named) x += text(BrawlerCatalog.displayName(b.key), x, cy, size, white, room = left - x - 6f - if (b.own) tag + 6f else 0f, low = .7f) + 6f
        if (b.own) {
            box(RectF(x, cy - 7.5f, x + tag, cy + 7.5f), 7.5f, white)
            text(you, x + tag / 2, cy, 10f, ink, Paint.Align.CENTER)
        }
    }

    /** All three builds side by side, only pictures; [most] = largest icon. */
    private fun trio(r: RectF, most: Float = 26f) {
        val team = hud.teamBuilds().ifEmpty { return }
        val places = hud.shares(team, r.left, r.right)
        team.forEachIndexed { i, b ->
            val at = RectF(places[i].first, r.top, places[i].second, r.bottom)
            val s = min(min(most, r.height()), (at.width() - 10f) / 3.1f)
            if (i > 0) rule(at.left - 3f, r.centerY() - s * .5f, r.centerY() + s * .5f)
            hud.faded(c, at, b.dim) {
                icon(b.key, square(at.left + 2f + s * .55f, r.centerY(), s * 1.1f), s * .25f)
                hud.drawBuild(c, b.parts, at.left + 5f + s * 1.1f, r.centerY(), s, 0f, 1f)
            }
        }
    }

    /** The same one below the other, for narrow windows. */
    private fun stack(r: RectF) {
        val team = hud.teamBuilds()
        val h = r.height() / max(1, team.size)
        val s = min(h - 2f, r.width() / 3.4f)
        team.forEachIndexed { i, b ->
            val cy = r.top + (i + .5f) * h
            hud.faded(c, RectF(r.left, cy - h / 2, r.right, cy + h / 2), b.dim) {
                icon(b.key, square(r.left + s / 2, cy, s), s * .25f)
                hud.drawBuild(c, b.parts, r.left + s * 1.3f, cy, s, 1f, 1f)
            }
        }
    }

    /** Several builds are there and none of them is surely the own one. */
    private val anyBuild get() = hud.ownBuild() == null && hud.teamBuilds().isNotEmpty()

    /** "Your build" with its icons from the right edge, after a pick that was not the first suggestion. */
    private fun build(r: RectF, s: Float, words: Boolean = true) {
        val (key, parts) = hud.ownBuild() ?: return
        val w = parts.size * (s + 5f) - 5f
        val left = if (words) r.right - w else r.centerX() - w / 2
        hud.drawBuild(c, parts, left, r.centerY(), s, 5f, 1f)
        if (!words) return
        val face = min(r.height(), s + 4f)
        icon(key, RectF(r.left, r.centerY() - face / 2, r.left + face, r.centerY() + face / 2))
        text(tx("Dein Build", "Your build"), r.left + face + 8f, r.centerY(), 14f, white, room = left - r.left - face - 16f, low = .6f)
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
        val build = if (hud.isOwnPick(h)) hud.ownBuild()?.second else null
        val wide = r.width() >= 200f
        val s = min(r.height() - 14f, 26f)
        val taken = if (build != null && wide) build.size * (s + 4f) + 4f else 0f
        if (build != null) {
            if (wide) hud.drawBuild(c, build, r.right - 6f - taken, r.centerY(), s, 4f, 1f)
            else hud.drawBuild(c, build, x, r.bottom - 15f, 21f, 5f, 1f)
        }
        val room = r.right - 10f - x - taken
        if (wide) {
            // One line with the rating, one with the better pick.
            val y = if (better == null) r.centerY() else r.centerY() - 9f
            val nw = if (named) text(name, x, y, 15f, white, room = room * .5f) else -8f
            gradeIcon(h.grade, x + nw + 14f, y, 12f)
            // Beside the icons the points say enough; the word only goes there when it fits.
            text(if (build != null && width(rating, 13f) > room - nw - 23f) hud.formatPoints(h.shownPoints / 100.0) else rating, x + nw + 23f, y, 13f, color, room = room - nw - 23f)
            if (better != null) better(tx("Besser: ", "Better: ").trim(), h.betterKey, better, x, r.centerY() + 10f, room)
        } else {
            val y = r.centerY() - (if (better == null && build == null) 9f else 22f) - if (named) 0f else 10f
            if (named) text(name, x, y, 15f, white, room = room)
            gradeIcon(h.grade, x + 6f, y + 20f, 12f)
            text(rating, x + 16f, y + 20f, 13f, color, room = room - 16f)
            if (better != null && build == null) better(tx("Besser: ", "Better: ").trim(), h.betterKey, better, x, y + 43f, room)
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
        val s = size * 1.3f
        if (kitWidth(top.keys[0], s) > 0f || top.partner != null && kitWidth(top.keys[1], s) > 0f) {
            val up = r.centerY() - size * .66f
            val down = r.centerY() + size * .72f
            nameKit(if (named) top.name else "", top.keys[0], r.left, if (top.partner == null && top.reason.isEmpty()) r.centerY() else up, if (top.partner == null) size * 1.12f else size, white, r.width(), s)
            if (top.partner != null) nameKit(if (named) top.partnerName.orEmpty() else "", top.keys[1], r.left, down, size, white, r.width(), s)
            else if (top.reason.isNotEmpty()) text(top.reason, r.left, down, size * .86f, if (top.chance == null && m.mode == HudModel.Mode.PICK) top.color else muted, room = r.width(), face = bold)
            return
        }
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

    private fun ends(): List<SetEnd> = hud.state.setEnds
    /** Below Masters and without the lobby the numbers are only close, and that stands beside them. */
    private fun inexact() = hud.state.eloEstimate?.inexact == true
    private fun eloKnown() = ends().any { it.elo != null }
    private val over get() = hud.state.setWon != null

    /** What stands at "2:0": the Elo as soon as it is known, else the chance. What the set brought counts up once. */
    private fun worth(e: SetEnd): String {
        val elo = e.elo ?: return "${e.percent}%"
        if (!over) return e.eloText!!
        return SetEnd.shown(hud.motion.glide("brought", floatArrayOf(elo.toFloat()), floatArrayOf(0f))[0].roundToInt())
    }
    private fun worthColor(e: SetEnd) = e.elo?.let { if (it > 0) green else if (it < 0) red else white } ?: white
    private fun inexactWord() = tx("ungenau", "inaccurate")
    /** "2:1", and at the end the Elo afterwards. */
    private fun endLabel(e: SetEnd) = e.label + (hud.state.lastSet?.after?.takeIf { over && hud.state.eloEstimate?.real != null }?.let { " · $it" } ?: "")

    /** The Elo of every end still possible as columns of a bar; the first says if they are not exact. */
    private fun eloCols(w: Float): List<Col> = listOfNotNull(if (!inexact()) null else Col(min(w, INEXACT)) { r ->
        text("Elo", r.centerX(), r.top + 13f, 11.5f, muted, Paint.Align.CENTER, face = bold)
        text(inexactWord(), r.centerX(), r.top + 29f, 11f, muted, Paint.Align.CENTER, r.width() - 5f, .7f, bold)
    }) + ends().map { e -> Col(if (over) 96f else w) { r ->
        text(endLabel(e), r.centerX(), r.top + 13f, 11.5f, muted, Paint.Align.CENTER, r.width() - 4f, face = bold)
        text(worth(e), r.centerX(), r.top + 29f, if (over) 17f else 14f, worthColor(e), Paint.Align.CENTER, r.width() - 4f, counts = over)
    } }

    /** The same in a field of its own. */
    private fun eloGrid(r: RectF, size: Float) {
        val rough = inexact()
        val y = r.centerY() - if (rough) size * .52f else 0f
        val list = ends()
        val step = r.width() / list.size
        val big = if (over) size * 1.5f else size
        list.forEachIndexed { i, e ->
            val x = r.left + (i + .5f) * step
            text(endLabel(e), x, y - big * .58f, size * .85f, muted, Paint.Align.CENTER, step - 3f, face = bold)
            text(worth(e), x, y + size * .58f, big, worthColor(e), Paint.Align.CENTER, step - 3f, counts = over)
        }
        if (rough) text("Elo " + inexactWord(), r.centerX(), y + size * 1.62f, size * .78f, muted, Paint.Align.CENTER, r.width() - 6f, face = bold)
    }

    /** Below the title while nothing runs: the last set with its Elo, else what to do. */
    private fun below(m: HudModel, x: Float, cy: Float, size: Float, room: Float, align: Paint.Align = Paint.Align.LEFT) {
        val last = hud.resting()
        if (last == null) { text(m.sub, x, cy, size, if (hud.state.evaluationError != null) red else muted, align, room, face = bold); return }
        val label = tx("Letzter Satz", "Last set") + " ${last.score}"
        val value = hud.lastElo(last)
        val k = min(1f, room / (width(label, size, bold) + 6f + width(value, size + 1.5f)))
        val lw = width(label, size * k, bold)
        val left = if (align == Paint.Align.CENTER) x - (lw + 6f * k + width(value, (size + 1.5f) * k)) / 2 else x
        text(label, left, cy, size * k, muted, face = bold)
        text(value, left + lw + 6f * k, cy, (size + 1.5f) * k, if (last.elo > 0) green else if (last.elo < 0) red else white)
    }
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
        // The island has its name below the picture, the build in a line of its own under it.
        val built = !dock && msg == null && m.mode == HudModel.Mode.PICK && m.moves.firstOrNull()?.keys.orEmpty().any { kitWidth(it, 17f) > 0f }
        val label = !dock && (named || msg != null || built)
        val rows = built && named
        val paired = m.moves.firstOrNull()?.partner != null
        val s = when {
            dock -> 60f
            rows -> if (paired) 46f else 51f
            paired || msg != null -> 51f
            label -> 61f
            else -> 66f
        }
        val iy = (if (rows) h / 2 - 18f else if (label) h / 2 - 13f else h / 2) + lift / 2
        fun label(t: String, cx: Float, room: Float) {
            val size = if (paired) 13f else 15f
            if (rows) text(t, cx, h - 32f, size, white, Paint.Align.CENTER, room, .55f)
            else if (' ' in t && width(t, size) > room) {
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
            m.mode == HudModel.Mode.DONE && hud.plan() != null -> {
                // Three columns: ours above, theirs below; in the dock also whom to avoid.
                val plan = hud.plan()!!
                val duels = plan.pairs.size
                val n = duels + if (dock && plan.avoid != null) 1 else 0
                val d = if (dock) 23.5f else 29f
                val step = (b - 16f - d) / max(1, n - 1)
                val top = (h - duelW(d)) / 2 + if (figures) OUT / 2 else 0f
                plan.pairs.forEachIndexed { i, p -> duel(p, 8f + i * step, top, d, i, down = true) }
                if (n > duels) {
                    rule(8f + 3 * step - (step - d) / 2, top + 4f, top + duelW(d) - 4f)
                    avoided(plan.avoid!!, RectF(8f + 3 * step, top + 8f, 8f + 3 * step + d, top + 8f + d))
                    text(tx("Meiden", "Avoid"), 8f + 3 * step + d / 2, top + d + 19f, 9f, muted, Paint.Align.CENTER, step - 2f, .7f, bold)
                }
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
                    val stands = figures && figure(k, if (label) RectF(cx - s / 2 - 5f, 1f, cx + s / 2 + 5f, h - if (rows) 41f else 30f) else RectF(cx - s / 2 - 7f, 1f, cx + s / 2 + 7f, h - 2f), if (label) 1f else 1.15f, out = OUT)
                    if (!stands) icon(k, square(cx, iy, s))
                    if (label && named) label(m.top.names[i], cx, if (paired) s + 2f else b - 8f)
                    if (built) kit(k, cx, if (rows) h - 14f else h - 16f, if (rows) 18f else 21f, true)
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
            m.mode == HudModel.Mode.DONE && (eloKnown() || hud.plan() != null) -> {
                // The duels stand in the block, so the chance moves in here. Until the first game is over the builds
                // count, then what the set brings.
                var left = inner.left
                if (hud.plan() != null) {
                    percent(blueOf(m), left + 27f, inner.top + 15f, 16f, blue, Paint.Align.CENTER)
                    text(tx("Satz", "Set"), left + 27f, inner.top + 32f, 10f, muted, Paint.Align.CENTER, 48f, face = bold)
                    left += 54f
                    rule(left, inner.top + 9f, inner.bottom - 9f)
                }
                val rest = RectF(left + 6f, inner.top + 4f, inner.right - 4f, inner.bottom - 4f)
                if (eloKnown()) {
                    val n = ends().size + if (inexact()) 1 else 0
                    val end = drawColumns(eloCols(if (dock) 50f else min(52f, (inner.right - left - 6f) / n)), inner, inner.right - left - 2f)
                    if (end - left > 60f) text(m.title, left + 10f, cy, 15f, white, room = end - left - 16f, low = .6f)
                } else if (anyBuild) trio(rest)
                else if (hud.ownBuild() != null) build(rest, 29f, words = dock)
                else text(m.title, left + 10f, cy, 15f, white, room = inner.right - left - 16f, low = .6f)
            }
            m.mode == HudModel.Mode.DONE && anyBuild -> trio(RectF(inner.left + 4f, inner.top + 4f, inner.right - 4f, inner.bottom - 4f))
            m.mode == HudModel.Mode.DONE && hud.ownBuild() != null -> build(RectF(inner.left + 10f, inner.top + 4f, inner.right - 6f, inner.bottom - 4f), 29f)
            m.mode == HudModel.Mode.DONE -> {
                val colW = if (dock) 56f else 38f
                val cols = ends().map { e -> Col(colW) { r ->
                    text(e.label, r.centerX(), r.top + 13f, 12f, outcomeColor(e.index), Paint.Align.CENTER)
                    text("${e.percent}%", r.centerX(), r.top + 30f, 12f, white, Paint.Align.CENTER, r.width() - 2f)
                } }
                val end = drawColumns(cols, inner, colW * 4)
                text(m.title, bar.left + 10f, cy, 15f, white, room = end - bar.left - 16f, low = .6f)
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
        if (two) below(m, r.left + 10f, r.centerY() + 9f, 10.5f, r.width() - 16f)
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
                val plan = hud.plan()
                if (plan != null) plan.pairs.forEachIndexed { i, p ->
                    val y = 138f + i * 56f
                    if (i > 0) ruleAt(y - 3.5f)
                    duel(p, cx - 9.5f, y, 19f, i, down = true)
                }
                // What the set brought stands beside it.
                else if (!over) ends().forEachIndexed { i, e ->
                    val y = 158f + i * 36f
                    ruleAt(y - 18f)
                    text(e.label, cx, y - 7f, 13f, outcomeColor(e.index), Paint.Align.CENTER)
                    text("${e.percent}%", cx, y + 8f, 11.5f, white, Paint.Align.CENTER, 37f)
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
                if (m.sub.isNotEmpty()) below(m, 51f, 114f, 10.5f, 118f)
            }
            m.mode == HudModel.Mode.DONE -> {
                if (eloKnown()) {
                    percent(blueOf(m), 50f, 65f, 30f, blue)
                    eloGrid(RectF(47f, 82f, 175f, 130f), 13.5f)
                    return
                }
                if (anyBuild) { percent(blueOf(m), 48f, 88f, 18f, blue); stack(RectF(94f, 49f, 176f, 127f)); return }
                percent(blueOf(m), 50f, 70f, 40f, blue)
                if (hud.ownBuild() != null) { build(RectF(51f, 95f, 169f, 125f), 29f, words = false); return }
                text(m.title, 51f, 101f, 15f, white, room = 118f)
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
                    val kw = kitWidth(top.keys[0], 20f)
                    if (kw == 0f) lines(top.name, x, 69f, 19f, 171f - x, white, 2)
                    else if (width(top.name, 19f) * .8f <= 171f - x - kw - 6f || ' ' !in top.name) nameKit(top.name, top.keys[0], x, 69f, 19f, white, 171f - x, 20f)
                    else { lines(top.name, x, 69f, 16f, 171f - x - kw - 6f, white, 2); kit(top.keys[0], 171f - kw, 69f, 20f) }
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
            below(m, 184f, 138f, 11.5f, 330f, Paint.Align.CENTER)
        } else {
            val head = if (m.mode == HudModel.Mode.BAN) "${m.title} · ${m.sub}" else if (m.mode == HudModel.Mode.DONE) (if (inexact()) "Elo " + inexactWord() else tx("Draft fertig", "Draft done")) else m.title
            text(snap?.let { com.slesdrafts.slengine.model.MapCatalog.shownName(it.mapKey, it.mapName) }.orEmpty(), 12f, 14f, 10.5f, muted, room = 160f, face = bold)
            text(head, 336f, 14f, 10.5f, if (m.enemy || m.mode == HudModel.Mode.BAN) red else white, Paint.Align.RIGHT, 150f, face = bold)
            when (m.mode) {
                HudModel.Mode.DONE -> {
                    val team = hud.teamBuilds()
                    val hints = hud.plan()
                    if (team.isNotEmpty() && hints != null) {
                        text(m.title, 12f, 39f, 18f, white, room = 210f)
                        duelRow(hints, RectF(12f, 55f, 226f, 80f), 21f)
                    } else if (team.isEmpty() && hud.ownBuild() != null) {
                        text(m.title, 12f, 39f, 18f, white, room = 210f)
                        build(RectF(12f, 53f, 212f, 81f), 27f)
                    } else text(m.title, 12f, 53f, 21f, white, room = 210f)
                    percent(blueOf(m), 356f, 48f, 38f, if (m.blue >= 50) green else red, Paint.Align.RIGHT)
                    text(tx("Satz gewinnen", "Win the set"), 356f, 74f, 10.5f, muted, Paint.Align.RIGHT, 130f, face = bold)
                    across(86f)
                    if (team.isNotEmpty()) trio(RectF(10f, 92f, 358f, 146f), 40f)
                    else hud.plan()?.let { plan ->
                        val w = 344f / 3
                        plan.pairs.forEachIndexed { i, p ->
                            val x = 12f + i * w
                            if (i > 0) rule(x - 6f, 94f, 143f)
                            duel(p, x, 93f, 30f, i)
                            text(hud.formatPoints(p.points / 100), x + duelW(30f) + 5f, 108f, 11.5f, duelColor(p), room = w - duelW(30f) - 13f)
                            if (named) text(BrawlerCatalog.displayName(p.red), x, 135f, 11.5f, if (p.own) white else muted, room = w - 14f, face = bold)
                        }
                    } ?: drawSteps(m, 113f)
                    across(151f)
                    val list = ends()
                    list.forEachIndexed { i, e ->
                        val x = 12f + (i + .5f) * 344f / list.size
                        text(worth(e), x, 173f, if (over) 24f else 17f, if (e.elo != null) worthColor(e) else outcomeColor(e.index), Paint.Align.CENTER)
                        text(if (over) endLabel(e) else if (e.elo != null) "${e.label} \u00B7 ${e.percent}%" else e.label, x, 193f, 11f, muted, Paint.Align.CENTER, face = bold)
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
                below(m, 128f, 133f, 11f, 236f, Paint.Align.CENTER)
            }
            card == 2 && !over -> { dealt.clear(); duels(m) }
            m.mode == HudModel.Mode.DONE -> if (card == 0 || over) result(m) else course(RectF(14f, 40f, 246f, 176f), true)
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
        if (trading) hud.followTilt = true
        val best = max(.1, m.top.value)
        // The cards lie side by side: every face stays free. Two brawlers share a wide one, the others then wait in a column.
        val xs = floatArrayOf(8f, 121f, 200f)
        val pair = m.mode != HudModel.Mode.BAN && m.top.partner != null
        val taken = HashSet<String>()
        val now = m.moves.mapIndexed { i, v ->
            val q = if (m.mode == HudModel.Mode.BAN) floatArrayOf(1f, .7f, .46f)[i] else sqrt((v.value / best).coerceIn(.0, 1.0)).toFloat().coerceIn(floatArrayOf(1f, .58f, .42f)[i], floatArrayOf(1f, .7f, .46f)[i])
            val w = 108f * q
            val h = 180f * q
            val x = xs[i]
            val ban = m.mode == HudModel.Mode.BAN
            val size = if (i == 0) (if (ban) 18f else 25f) else if (ban) 13f else if (i == 1) 19f else 14f
            val mid = when {
                i == 0 -> if (v.replies.isNotEmpty()) 30f else w / 2
                else -> w / 2
            }
            val room = if (i == 0) (if (v.replies.isNotEmpty()) 54f else w - 12f) else w - 6f
            var at = floatArrayOf(x, 192f - h, w, h, 0f, if (i == 0) 1f else 0f, if (i == 0) 36f else h * .2f, size, mid, room)
            if (pair || trading) {
                // The trading cards are fanned out, the best one in front.
                if (trading) return@mapIndexed (if (taken.add(v.keys[0])) v.keys[0] else v.keys.joinToString("+")) to Triple(v, i, when {
                    i == 0 -> floatArrayOf(8f, 8f, if (pair) 176f else 122f, 184f, 0f, 1f)
                    pair -> { val p = v.partner != null; val tw = if (p) 66f else 40f; val th = if (p) 61f else 62f; if (i == 1) floatArrayOf(181f, 190f - th, tw, th, 3.5f, 0f) else floatArrayOf(180f, 127f - th, tw - 2f, th - 2f, 7f, 0f) }
                    v.partner != null -> if (i == 1) floatArrayOf(116f, 119f, 76f, 70.4f, 4f, 0f) else floatArrayOf(181f, 130f, 62f, 57.4f, 9f, 0f)
                    else -> if (i == 1) floatArrayOf(116f, 73f, 74f, 114.2f, 4f, 0f) else floatArrayOf(180f, 94f, 62f, 95.7f, 9f, 0f)
                }.copyOf(10))
                val r = if (i == 0) RectF(8f, 8f, if (pair) 174f else 122f, 192f) else if (pair) RectF(182f, if (i == 1) 72f else 135f, 249f, if (i == 1) 129f else 192f) else RectF(if (i == 1) 132f else 192f, 104f, if (i == 1) 188f else 248f, 192f)
                val answered = i == 0 && v.replies.isNotEmpty()
                at = floatArrayOf(r.left, r.top, r.width(), r.height(), 0f, if (i == 0) 1f else 0f, if (i == 0) 38f else 20f, if (i == 0) 27f else 14f, r.width() / 2 - if (answered) 28f else 0f, r.width() - if (answered) 62f else 8f)
            }
            // Alone or with a partner: the same brawler keeps its card.
            (if (taken.add(v.keys[0])) v.keys[0] else v.keys.joinToString("+")) to Triple(v, i, at)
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
        if (m.mode != HudModel.Mode.BAN) tag(m, if (trading) 14f else 12f, if (trading) 14f else 16f)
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
        if (trading) {
            c.save()
            c.rotate(g[4], r.centerX(), r.bottom)
            trade(r, v, rank, m) { hud.motion.part = "$key $it" }
            c.restore()
            hud.motion.part = null
            return
        }
        val first = g[5]
        val foot = g[6]
        // In the ban phase the foot of the first card is its red label.
        val light = if (m.mode == HudModel.Mode.BAN) m.tagColor else white
        fun part(name: String) { hud.motion.part = "$key $name" }
        if (v.keys.size > 1) {
            two(r, g, v, rank, m, ::part)
            hud.motion.part = null
            return
        }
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
            // The tab at the lower edge: the name (first card), and right behind it the build (first two cards).
            val ks = if (v.keys.size > 1) 15f else 18f
            // Of two cards on top of each other the first one hides the build: only when there is one picture.
            val kw = if (rank == 0 || rank == 1 && v.keys.size == 1) kitWidth(k, ks) else 0f
            val inset = if (rank == 1) 5f + 6f * (1f - first) else 5f
            val called = named && first > .02f
            if (called || kw > 0f) {
                val tab = if (kw > 0f) 21f else 17f
                val free = w - 14f - if (kw > 0f) kw + 5f else 0f
                val nw = if (called) min(width(v.names[j], 11.5f), free) * (if (kw > 0f) first else 1f) else 0f
                val shade = if (kw > 0f) bg else ColorUtils.setAlphaComponent(bg, (first * 255).toInt())
                box(RectF(p.left - 6f, p.bottom - tab, p.left + inset + nw + (if (kw > 0f) kw + (if (called) 5f else 0f) + 5f else 6f), p.bottom + 6f), 6f, shade)
                if (j == v.keys.size - 1) { fill.color = ColorUtils.blendARGB(el, light, first); c.drawRect(p.left, p.bottom, p.right, p.bottom + 7f, fill) }
                else if (!stands) { part("edge $j"); picture(v.keys[j + 1], Path().apply { addRect(RectF(r.left, p.bottom + 1.5f, r.right, p.bottom + 7f), Path.Direction.CW) }, RectF(r.left, p.bottom + 1.5f, r.right, p.bottom + ph), .32f) }
                part("name $j")
                if (called) text(v.names[j], p.left + 5f, p.bottom - tab / 2 + .5f, 11.5f, ColorUtils.setAlphaComponent(white, (first * 255).toInt()), room = free, low = .6f)
                part("build $j")
                if (kw > 0f) kit(k, p.left + inset + nw + if (called) 5f else 0f, p.bottom - tab / 2 + .5f, ks)
            }
        }
        val fy = r.bottom - foot / 2
        part("number")
        text(if (rank > 0 && m.mode == HudModel.Mode.BAN) (if (named) v.name else "${rank + 1}") else if (m.mode == HudModel.Mode.BAN) m.tag else v.gain, r.left + g[8], fy, g[7], ColorUtils.blendARGB(white, ink, first), Paint.Align.CENTER, g[9], if (rank > 0 && m.mode == HudModel.Mode.BAN) .6f else .72f)
        val reply = v.replies.firstOrNull()
        if (rank == 0 && reply != null) {
            glyph(Glyph.Next, r.right - 42f, fy, 13f, ColorUtils.setAlphaComponent(ink, (first * 255).toInt()))
            part("reply")
            round(reply, r.right - 19f, fy, 28f, if (m.enemy) blue else red)
        }
        hud.motion.part = null
        c.restore()
    }

    /** The full figure on the lower edge of [f], never cut at the head. False without its picture and where it would be too small. */
    private fun stands(key: String, f: RectF, ground: Int?): Boolean {
        val k = BrawlerCatalog.canonicalKey(key)
        if (!figures || f.width() < 40f) return false
        val bmp = hud.bitmap("f:$k") ?: return false
        val size = FigureCatalog.of(k) ?: return false
        if (ground != null) { fill.color = ground; c.drawRect(f, fill) }
        val s = min((f.height() - 8f) / size.height, f.width() * 1.25f / size.width)
        hud.motion.figure(bmp, f.centerX(), f.bottom, 1f) { b, a ->
            image.alpha = (a * 255).toInt()
            c.drawBitmap(b, null, RectF(f.centerX() - size.width * s / 2, f.bottom - size.height * s, f.centerX() + size.width * s / 2, f.bottom), image)
            image.alpha = 255
        }
        return true
    }

    private fun plus(x: Float, y: Float) {
        box(RectF(x - 10f, y - 10f, x + 10f, y + 10f), 10f, bg)
        text("+", x, y - .5f, 16f, white, Paint.Align.CENTER)
    }

    private fun rounded(r: RectF, radius: Float) = Path().apply { addRoundRect(r, radius, radius, Path.Direction.CW) }

    /** A card for two: side by side, each one whole with its name and its build. */
    private fun two(r: RectF, g: FloatArray, v: HudMove, rank: Int, m: HudModel, part: (String) -> Unit) {
        val first = g[5]
        val foot = g[6]
        val big = rank == 0
        val pw = r.width() / 2
        val builds = big && v.keys.any { kitWidth(it, 25f) > 0f }
        val shelf = if (big && (builds || v.reason.isNotEmpty())) 30f else 0f
        val line = if (big && named) 19f else 0f
        c.save()
        box(RectF(r.left - 2f, r.top - 2f, r.right + 2f, r.bottom + 2f), 13f, bg)
        c.clipPath(rounded(r, 12f))
        c.drawColor(ColorUtils.blendARGB(el, white, first))
        fill.color = bg
        c.drawRect(r.left, r.top, r.right, r.bottom - foot, fill)
        v.keys.forEachIndexed { j, k ->
            val f = RectF(r.left + j * pw, r.top, r.left + (j + 1) * pw - if (j == 0) 1.5f else 0f, r.bottom - foot - shelf - line)
            part("picture $j")
            c.save()
            c.clipRect(f)
            if (!stands(k, f, if (mix || colors) hud.iconColor(BrawlerCatalog.canonicalKey(k)) else el)) picture(k, Path().apply { addRect(f, Path.Direction.CW) }, f, .32f)
            c.restore()
            if (line > 0f) { part("name $j"); text(v.names[j], f.centerX(), f.bottom + line / 2 + 1f, 13f, white, Paint.Align.CENTER, f.width() - 8f, .6f) }
            if (builds) { part("build $j"); kit(k, f.centerX() - kitWidth(k, 25f) / 2, r.bottom - foot - shelf / 2, 25f) }
        }
        if (shelf > 0f && !builds) { part("reason"); text(v.reason, r.centerX(), r.bottom - foot - shelf / 2, 12f, muted, Paint.Align.CENTER, r.width() - 12f, .75f, bold) }
        if (big) plus(r.centerX() - .75f, r.top + 46f)
        val fy = r.bottom - foot / 2
        val on = ColorUtils.blendARGB(white, ink, first)
        part("number")
        text(v.gain, r.left + g[8], fy, g[7], on, Paint.Align.CENTER, g[9])
        val reply = v.replies.firstOrNull()
        if (big && reply != null) {
            glyph(Glyph.Next, r.right - 41f, fy, 13f, on)
            part("reply")
            round(reply, r.right - 19f, fy, 28f, if (m.enemy) blue else red)
        }
        c.restore()
    }

    private val lens by lazy { android.graphics.Camera().apply { setLocation(0f, 0f, -520f / 72f) } }
    private val bend = android.graphics.Matrix()
    private val laid = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val screen = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.SCREEN)

    private fun lay(b: android.graphics.Bitmap, f: RectF, alpha: Float, light: Boolean = false) {
        if (alpha <= .01f) return
        laid.alpha = (alpha.coerceAtMost(1f) * 255).toInt()
        laid.xfermode = if (light && CARD_TEST != 3) screen else null
        c.drawBitmap(b, null, f, laid)
    }

    /**
     * A trading card: black glass, behind it the class of the brawler, before it the figure. How good the pick is shows
     * in the material ([CardLevel]): engraved smoked glass, splinters of foil, a gemstone, gold in splinters.
     * It turns with the phone; the light on class, figure and edge wanders with it.
     */
    private fun trade(r: RectF, v: HudMove, rank: Int, m: HudModel, part: (String) -> Unit) {
        val big = rank == 0
        val two = v.keys.size > 1
        val kind = if (big) (if (two) CardArt.Kind.BIG_DUO else CardArt.Kind.BIG) else if (two) CardArt.Kind.SMALL_DUO else CardArt.Kind.SMALL
        val w = kind.w
        val h = kind.h
        val swing = hud.motion.swing("card " + v.keys.joinToString())
        val sway = hud.motion.sway(rank)
        val x = (hud.tilt.x + swing + sway[0]).coerceIn(-1f, 1f)
        val y = (hud.tilt.y + swing * .35f + sway[1]).coerceIn(-1f, 1f)
        c.save()
        if (sway[2] != 0f) {
            c.rotate(sway[2], r.centerX(), r.centerY())
            c.scale(1f, 1f + sway[3] * .006f, r.centerX(), r.bottom)
        }
        c.translate(r.left, r.top)
        c.scale(r.width() / w, r.height() / h)
        val layer = CARD_TEST == 4 && android.os.Build.VERSION.SDK_INT >= 29 && c.isHardwareAccelerated
        if ((x != 0f || y != 0f) && CARD_TEST != 1) {
            lens.save()
            lens.rotateY(x * 20f)
            lens.rotateX(y * 15f)
            lens.getMatrix(bend)
            lens.restore()
            bend.preTranslate(-w / 2, -h / 2)
            bend.postTranslate(w / 2, h / 2)
            c.concat(bend)
        }
        if (layer) flat(rank, w, h, r.width() / w * hud.pixels) { glass(r, v, rank, m, part, x, y) } else glass(r, v, rank, m, part, x, y)
        c.restore()
    }

    private val sheets = arrayOfNulls<Any>(8)

    /** First the whole card lies flat in a picture of its own, only that one leans: no cut and no light is bent on the way. */
    @androidx.annotation.RequiresApi(29)
    private fun flat(n: Int, w: Float, h: Float, pixels: Float, draw: () -> Unit) {
        val s = pixels * 1.15f
        val e = 8f
        val wide = kotlin.math.ceil((w + 2 * e) * s).toInt()
        val high = kotlin.math.ceil((h + 2 * e) * s).toInt()
        val node = (sheets[n] ?: android.graphics.RenderNode("card $n").also { sheets[n] = it }) as android.graphics.RenderNode
        node.setPosition(0, 0, wide, high)
        node.setUseCompositingLayer(true, laid.also { it.alpha = 255; it.xfermode = null })
        val outer = c
        val sheet = node.beginRecording(wide, high)
        try {
            sheet.scale(s, s)
            sheet.translate(e, e)
            c = sheet
            draw()
        } finally {
            c = outer
            node.endRecording()
        }
        c.save()
        c.translate(-e, -e)
        c.scale(1 / s, 1 / s)
        c.drawRenderNode(node)
        c.restore()
    }

    /** The card itself, from 0,0 to its size. */
    private fun glass(r: RectF, v: HudMove, rank: Int, m: HudModel, part: (String) -> Unit, x: Float, y: Float) {
        val big = rank == 0
        val two = v.keys.size > 1
        val kind = if (big) (if (two) CardArt.Kind.BIG_DUO else CardArt.Kind.BIG) else if (two) CardArt.Kind.SMALL_DUO else CardArt.Kind.SMALL
        val w = kind.w
        val h = kind.h
        val ban = m.mode == HudModel.Mode.BAN
        val level = if (ban) CardLevel.SOLID else CardLevel.of(v.value)
        val bare = !ban && !scored
        val hz = kind.horizon(bare)
        // The thickness of the glass: its back lies a little deeper.
        val thick = if (big) 6f else 3.2f
        val bx = -x * thick * .5f
        val by = .9f * kind.e - y * thick * .42f
        box(RectF(-2f, -2f, w + 2f, h + 2f), kind.radius + 2f, bg)
        for (k in 3 downTo 1) box(RectF(bx * k / 3, by * k / 3, bx * k / 3 + w, by * k / 3 + h), kind.radius, 0xFF0D0D10.toInt())
        // Its edge catches the colour of the brawler.
        stroke.color = CardArt.lch(hud.iconColor(BrawlerCatalog.canonicalKey(v.keys.last()))).let { (_, a, b) -> if (a < .09f) 0x90CFCFD6.toInt() else CardArt.color(.72f, a, b) }
        stroke.strokeWidth = .5f
        c.drawRoundRect(RectF(bx + .22f, by + .22f, bx + w - .22f, by + h - .22f), kind.radius, kind.radius, stroke)

        c.save()
        c.clipPath(rounded(RectF(0f, 0f, w, h), kind.radius))
        c.drawColor(0xFF060608.toInt())
        if (level == CardLevel.WEAK) {
            fill.shader = LinearGradient(0f, 0f, w * .35f, h, intArrayOf(0xFF34363C.toInt(), 0xFF25272C.toInt(), 0xFF191A1E.toInt()), null, Shader.TileMode.CLAMP)
            fill.color = white
            c.drawRect(0f, 0f, w, h, fill)
            fill.shader = null
            fill.color = 0x570C0C0F
            c.drawRect(0f, hz, w, h, fill)
        }
        val tints = v.keys.map { hud.iconColor(BrawlerCatalog.canonicalKey(it)) }
        val ready = { hud.invalidate() }
        val symbols = v.keys.mapIndexed { i, k -> BrawlerCatalog.info(k)?.let { CardArt.symbol(hud.context, level, it.role, tints[i], !big, ready) } }
        val splinters = if (level == CardLevel.TOP) tints.map { CardArt.splinters(hud.context, it, !big, ready) } else emptyList()
        val turn = ((x * .62f + y * .38f + 1f) / 2f).coerceIn(0f, 1f)
        // Two neighbouring pictures of the light, one over the other.
        fun lit(f: List<android.graphics.Bitmap>?, at: RectF, strong: Float, light: Boolean) {
            if (f == null) return
            if (level == CardLevel.WEAK) {
                val lamp = (.5f - x * .35f - y * .35f).coerceIn(0f, 1f)
                lay(f[0], at, .16f + .5f * lamp)
                lay(f[1], at, .16f + .5f * (1f - lamp))
                return
            }
            val s = turn * (f.size - 1.001f)
            val n = s.toInt()
            lay(f[n], at, strong, light)
            lay(f[n + 1], at, strong * (s - n), light)
        }
        fun halves(draw: (Int) -> Unit) = v.keys.indices.forEach { i ->
            c.save()
            if (two) c.clipRect(if (i == 0) 0f else w / 2, 0f, if (i == 0) w / 2 else w, h)
            draw(i)
            c.restore()
        }
        val grow = hz / kind.horizon
        fun classes(strong: Float, light: Boolean) = halves { i ->
            val (cx, cy, size) = kind.symbols[i]
            val half = CardArt.FOIL / 300f * size * (1f + (grow - 1f) * .5f)
            val mx = cx - x * 4.5f * kind.e
            val my = cy * grow - y * 3.4f * kind.e
            lit(symbols[i], RectF(mx - half, my - half, mx + half, my + half), strong, light)
        }
        // Over the whole card, so large that nothing shows beside it when the card turns.
        fun splinter(strong: Float, light: Boolean) = halves { i ->
            val half = max(w / v.keys.size, hz) / 2f + 5f
            val mx = w * (i + .5f) / v.keys.size - x * 4.5f * kind.e
            val my = hz / 2 - y * 3.4f * kind.e
            lit(splinters[i], RectF(mx - half, my - half, mx + half, my + half), strong, light)
        }
        fun middle(from: Float, to: Float, color: Int) {
            fill.shader = LinearGradient(w * .34f, 0f, w * .66f, 0f, intArrayOf(0x00060608, color, 0x00060608), null, Shader.TileMode.CLAMP)
            fill.color = white
            c.drawRect(w * .34f, from, w * .66f, to, fill)
            fill.shader = null
        }
        c.save()
        c.clipRect(0f, 0f, w, hz)
        if (level == CardLevel.TOP) splinter(1f, false)
        classes(1f, false)
        // Between the two classes it is dark.
        if (two && level != CardLevel.WEAK) middle(0f, hz, if (level == CardLevel.TOP) 0xC8060608.toInt() else 0xE6060608.toInt())
        c.restore()
        // What stands above the horizon lies once more on the glass in front of it.
        if (level != CardLevel.WEAK) {
            val more = min(1f, kotlin.math.hypot(x, y))
            c.save()
            c.clipRect(0f, hz, w, h)
            c.translate(0f, 2 * hz)
            c.scale(1f, -1f)
            when (level) {
                CardLevel.TOP -> splinter(.24f + .10f * more, true)
                CardLevel.STRONG -> classes(.42f + .08f * more, true)
                else -> classes(.10f + .12f * more, true)
            }
            c.restore()
            if (two && level == CardLevel.TOP) middle(hz, h, 0xE6060608.toInt())
            if (level == CardLevel.STRONG) {
                fill.shader = LinearGradient(0f, hz, 0f, h, intArrayOf(0x20060608, 0xA0060608.toInt(), 0xD8060608.toInt()), null, Shader.TileMode.CLAMP)
                fill.color = white
                c.drawRect(0f, hz, w, h, fill)
                fill.shader = null
            }
        }
        // The figure, and how it lies on the glass below.
        val px = r.width() / w * hud.pixels
        val pictures = v.keys.mapIndexedNotNull { i, k -> BrawlerCatalog.canonicalKey(k).let { id -> hud.bitmap("f:$id")?.let { Triple(id, it, tints[i]) } } }
        val fig = if (pictures.size == v.keys.size) CardArt.figure(hud.context, kind, pictures, (px * 4).roundToInt().coerceIn(4, 14) / 4f, level, bare, ready) else null
        part("figure")
        if (fig != null) hud.motion.figure(fig, w / 2, hz, 1f) { f, a ->
            val e = CardArt.EDGE
            val at = RectF(-e + x * 3.5f * kind.e, -e + y * .9f * kind.e, w + e + x * 3.5f * kind.e, hz + y * .9f * kind.e)
            if (level != CardLevel.WEAK) lay(f.under, RectF(at.left, hz, at.right, hz + f.under.height * at.width() / f.under.width), a)
            c.save()
            c.clipRect(0f, 0f, w, hz)
            lay(f.body, at, a)
            val lamp = if (level == CardLevel.WEAK) .4f else 1f
            lay(f.left, at, a * lamp * (.62f - x * .55f).coerceIn(.1f, 1f), true)
            lay(f.right, at, a * lamp * (.62f + x * .55f).coerceIn(.1f, 1f), true)
            c.restore()
        } else v.keys.forEachIndexed { i, k ->
            // Without the figure its portrait, as large as the field allows.
            val d = min(hz * .62f, w / v.keys.size * .8f)
            part("picture $i")
            icon(k, square(w * (i + .5f) / v.keys.size, hz * .54f, d), d * .16f)
        }
        // Horizon with its spot of light.
        val spot = (.5f + x * .38f).coerceIn(.06f, .94f)
        fill.shader = LinearGradient(0f, 0f, w, 0f, intArrayOf(0x08FFFFFF, 0x1AFFFFFF, 0x90FFFFFF.toInt(), 0x1AFFFFFF, 0x08FFFFFF), floatArrayOf(0f, max(.01f, spot - .32f), spot, min(.99f, spot + .32f), 1f), Shader.TileMode.CLAMP)
        fill.color = white
        c.drawRect(0f, hz - .2f, w, hz + .25f, fill)
        fill.shader = null
        val g = (.5f + (x * .6f + y * .4f) * .75f).coerceIn(0f, 1f)
        val whole = RectF(0f, 0f, w, h)
        if (level == CardLevel.TOP) {
            // The wide edge of thick glass: what lies behind it is bent and larger.
            val b = if (big) 4.8f else 2.7f
            c.save()
            ring.rewind()
            ring.fillType = Path.FillType.EVEN_ODD
            ring.addRect(-1f, -1f, w + 1f, h + 1f, Path.Direction.CW)
            ring.addRoundRect(RectF(b, b, w - b, h - b), kind.radius - b * .7f, kind.radius - b * .7f, Path.Direction.CW)
            if (CARD_TEST != 2) c.clipPath(ring)
            c.drawColor(0x80050508.toInt())
            c.scale(1.085f, 1.085f, w / 2, h / 2)
            splinter(.8f, true)
            c.restore()
            CardArt.rim(hud.context, kind, "c")?.let { lay(it, whole, 1f - g * .7f, true) }
            CardArt.rim(hud.context, kind, "d")?.let { lay(it, whole, .3f + g * .7f, true) }
        }
        if (big) face(v, rank, m, w, two, bare, part) else {
            if (!two) BrawlerCatalog.info(v.keys[0])?.let { symbol(it.role, 15f, 10f, 9.5f) }
            part("number")
            // The left foot of these cards lies under the one before.
            val mid = w / 2 + if (two) 0f else 3.5f
            val low = h - if (two) 11.5f else 14.5f
            if (!bare) text(if (!ban) v.gain else if (named) v.name else "${rank + 1}", mid, low, if (two) 17f else 19f, white, Paint.Align.CENTER, w - if (two) 10f else 16f, .45f)
        }
        // The ground edge between two lamps.
        val shine = if (level == CardLevel.WEAK) .5f else 1f
        CardArt.rim(hud.context, kind, "a")?.let { lay(it, whole, shine * (1f - g * .75f)) }
        CardArt.rim(hud.context, kind, "b")?.let { lay(it, whole, shine * (.28f + g * .72f)) }
        c.restore()
    }

    private val ring = Path()

    private fun symbol(role: com.slesdrafts.slengine.model.BrawlerRole, cx: Float, cy: Float, size: Float) {
        val (color, d) = RoleShapes.of(role)
        fill.color = color
        c.save()
        c.translate(cx - size / 2, cy - size / 2)
        c.scale(size / 24f, size / 24f)
        c.drawPath(shape(d), fill)
        c.restore()
    }

    /** What is written on the glass of the first card. */
    private fun face(v: HudMove, rank: Int, m: HudModel, w: Float, two: Boolean, bare: Boolean, part: (String) -> Unit) {
        val ban = m.mode == HudModel.Mode.BAN
        val soft = 0xDBFFFFFF.toInt()
        val pale = 0x85FFFFFF.toInt()
        // Without the number: name, builds and reason move together under the lower horizon.
        val y0 = if (!bare) 115.4f else if (two) 126.5f else 135.5f
        val y1 = if (!bare) 138f else 144f
        val y2 = if (!bare) 161.2f else if (two) 161f else 154.5f
        v.keys.forEachIndexed { i, k ->
            val left = i == 0
            BrawlerCatalog.info(k)?.let { info -> symbol(info.role, if (left) 16.2f else w - 16.2f, y0, 12.6f) }
            val parts = if (ban) emptyList() else hud.duo(k)
            part("name $i")
            if (named) text(v.names[i], if (left) 25.4f else w - 25.4f, y0 + .2f, 11.5f, white, if (left) Paint.Align.LEFT else Paint.Align.RIGHT, if (two) (if (left) 58f else 78f) else w - if (bare && parts.isNotEmpty()) 53f else 36f, .6f, bold)
            part("build $i")
            parts.forEachIndexed { j, p ->
                val s = if (two) 15.5f else 16.5f
                val cx = if (!two) w - 17.6f else if (left) 17.6f + j * 17f else w - 17.6f - (parts.size - 1 - j) * 17f
                hud.motion.part?.let { hud.motion.part = "$it $j" }
                hud.drawBuild(c, listOf(p), cx - s / 2, if (two) y1 else (if (bare) y0 + .5f else 131.5f) + j * 17.5f, s, 0f, 1f)
                part("build $i")
            }
        }
        part("number")
        val word = if (ban) m.tag else v.gain
        val on = if (ban) m.tagColor else white
        if (!bare) if (two) text(word, w / 2, 136.5f, 35f, on, Paint.Align.CENTER, if (ban) 92f else 78f, .6f) else text(word, 9f, 137f, if (ban) 24f else 34f, on, Paint.Align.LEFT, if (ban) w - 18f else 80f, .5f)
        part("reason")
        if (v.reason.isNotEmpty()) if (two) text(v.reason, w / 2, y2, 8.6f, soft, Paint.Align.CENTER, w - 20f, .75f, bold) else text(v.reason, 10f, y2, 8.6f, soft, Paint.Align.LEFT, w - if (bare) 38f else 20f, .75f, bold)
        val reply = if (ban) null else v.replies.firstOrNull()
        if (reply != null) {
            glyph(Glyph.Next, 14.5f, 173f, 9f, pale)
            part("reply")
            round(reply, 28f, 173f, 12.5f, if (m.enemy) blue else red)
        }
        part("place")
        text("${rank + 1}/${m.moves.size}", w - 10f, 173f, 8f, pale, Paint.Align.RIGHT, 30f, .8f, bold)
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
        val pairs = hud.plan()?.pairs
        for (i in own.indices.take(3)) for (j in foe.indices.take(3)) {
            val v = cells.firstOrNull { BrawlerCatalog.canonicalKey(it.blueKey) == BrawlerCatalog.canonicalKey(own[i]) && BrawlerCatalog.canonicalKey(it.redKey) == BrawlerCatalog.canonicalKey(foe[j]) }?.points ?: continue
            val q = sqrt(abs(v) / most).toFloat()
            val x = xs[j]
            val y = ys[i]
            val a = 12f + 7f * q
            val w = 15f + 11f * q
            val even = abs(v) < .05
            // Who goes on whom stands out, the other duels step back.
            val mine = pairs == null || pairs.any { it.blue == BrawlerCatalog.canonicalKey(own[i]) && it.red == BrawlerCatalog.canonicalKey(foe[j]) }
            fill.color = if (even) el else if (v > 0) blue else red
            if (!mine && !even) fill.alpha = 82
            if (even) c.drawRoundRect(RectF(x - w, y - a, x + w, y + a), 4f, 4f, fill) else c.drawPath(Path().apply {
                if (v > 0) { moveTo(x - w, y + a); lineTo(x - w, y - a + 8f); lineTo(x, y - a - 1f); lineTo(x + w, y - a + 8f); lineTo(x + w, y + a) }
                else { moveTo(x + w, y - a); lineTo(x - w + 8f, y - a); lineTo(x - w - 1f, y); lineTo(x - w + 8f, y + a); lineTo(x + w, y + a) }
                close()
            }, fill)
            text(hud.formatPoints(abs(v) / 100).drop(1), x + if (v < 0) 3f else 0f, y + if (v > 0) 2.5f else 0f, 11f + 3f * q, if (even || !mine) white else ink, Paint.Align.CENTER)
        }
    }

    private fun result(m: HudModel) {
        // With a plan everything above it moves together.
        val team = hud.teamBuilds()
        val tight = hud.plan() != null || team.isNotEmpty()
        percent(blueOf(m), 14f, if (tight) 25f else 36f, if (tight) 34f else 42f, blue)
        percent(100 - blueOf(m), 244f, if (tight) 25f else 36f, if (tight) 34f else 42f, red, Paint.Align.RIGHT)
        text(m.title, 14f, if (tight) 53f else 72f, if (tight) 14.5f else 17f, white, room = 140f)
        if (inexact()) text("Elo " + inexactWord(), 244f, if (tight) 53f else 72f, 12f, muted, Paint.Align.RIGHT, 88f, face = bold)
        val o = ends()
        val plan = hud.plan()
        if (over) {
            val e = o.first()
            text(endLabel(e), 130f, 104f, 15f, muted, Paint.Align.CENTER, 230f, face = bold)
            text(worth(e), 130f, 142f, 44f, worthColor(e), Paint.Align.CENTER, 230f, counts = true)
            text("Elo", 130f, 178f, 13f, muted, Paint.Align.CENTER, face = bold)
            return
        }
        if (tight) {
            fill.color = line
            c.drawRect(14f, 65f, 246f, 66f, fill)
            val size = if (o.size < 4) 12.5f else if (eloKnown()) 10.5f else 11f
            o.forEachIndexed { i, e ->
                val x = 14f + i * if (o.size < 4) 80f else 60f
                val w = text(e.label, x, 78f, size, outcomeColor(e.index))
                text(worth(e), x + w + 3f, 78f, size, worthColor(e), face = if (e.elo != null) heavy else bold)
            }
            if (team.isNotEmpty()) {
                val places = hud.shares(team, 88f, if (plan == null) 192f else 164f)
                team.forEachIndexed { i, b -> val at = RectF(14f, places[i].first, 246f, places[i].second); hud.coming(c, at, i, 12f) { teamRow(b, at, at.height() - 2f, if (at.height() > 30f) 15f else 13f) } }
                plan?.let { fill.color = line; c.drawRect(14f, 165f, 246f, 166f, fill); duelRow(it, RectF(14f, 169f, 228f, 194f), 21f) }
                return
            }
            duelList(plan!!, RectF(14f, 86f, 246f, 164f))
            if (plan.avoid != null && hud.ownBuild() == null) { text(tx("Meiden", "Avoid"), 14f, 180f, 12f, muted, face = bold); avoided(plan.avoid, RectF(18f + width(tx("Meiden", "Avoid"), 12f, bold), 169f, 40f + width(tx("Meiden", "Avoid"), 12f, bold), 191f)) }
            if (hud.ownBuild() != null) build(RectF(14f, 165f, 224f, 193f), 24f)
            return
        }
        val most = max(1, o.maxOf { it.percent })
        val long = if (o.any { it.elo != null }) 118f else 150f
        val built = hud.ownBuild() != null
        if (built) build(RectF(14f, 164f, 226f, 194f), 28f)
        o.forEachIndexed { i, e ->
            val y = if (built) 94f + i * 19f else 98f + i * 24f
            text(e.label, 14f, y, 13f, white)
            fill.color = outcomeColor(e.index)
            c.drawRoundRect(RectF(42f, y - 8f, 42f + max(4f, long * e.percent / most * hud.motion.rise("outcomes", i)), y + 8f), 3f, 3f, fill)
            text("${e.percent}%", 50f + max(4f, long * e.percent / most), y, 13f, white)
            e.eloText?.let { text(it, 246f, y, 14f, worthColor(e), Paint.Align.RIGHT, 44f) }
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
            below(m, at(0f, 76f) + 68f, 90f, 12.5f, 440f)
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
            val foot = if (named || kitWidth(k, 21f) > 0f) 26f else 0f
            if (figures && hud.bitmap("f:" + BrawlerCatalog.canonicalKey(k)) != null) {
                plate(x, pw, y0, h, if (mix || colors) hud.iconColor(BrawlerCatalog.canonicalKey(k)) else el)
                c.save()
                c.clipPath(slanted(x, pw, y0 - 5f, h + 5f))
                val mid = at(x + pw / 2, y0 + (h - foot) / 2)
                figure(k, RectF(mid - pw / 2, y0 - 4f, mid + pw / 2, y0 + h - foot), if (foot > 0f) 1.7f else 1.45f, tile = false)
                c.restore()
            } else head(k, x, pw, y0, h, .34f)
            if (foot > 0f) {
                plate(x, pw, y0 + h - foot, foot, white)
                val ny = y0 + h - foot / 2
                nameKit(if (named) top.names[i] else "", k, at(x + pw / 2, ny), ny, 14f, ink, pw - 14f, 21f, true)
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
        val build = if (hud.isOwnPick(h)) hud.ownBuild()?.second else null
        val ny = if (build != null) 220f else 238f
        text(hud.formatPoints(h.shownPoints / 100.0), at(172f, ny), ny, if (build != null) 50f else 80f, h.grade.colorHex.toInt(), room = min(end, 480f) - 190f, low = .5f)
        if (build != null) hud.drawBuild(c, build, at(174f, 265f), 265f, 32f, 7f, 1f)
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
        text(listOfNotNull(tx("Chance auf den Satz", "Chance to win the set"), if (inexact()) "Elo " + inexactWord() else null).joinToString(" · "), tx0, 53f, 12.5f, muted, room = room, face = bold)

        val o = ends()
        val from = 0f
        val total = 565f - at(0f, 92f)
        var x = from
        val up = hud.motion.rise("outcomes")
        c.save()
        if (up < 1f) c.clipRect(0f, 76f, 565f * up, 108f)
        o.forEachIndexed { i, e ->
            // Every outcome keeps room for its text; the rest is shared by probability.
            val w = 62f + (total - o.size * 62f) * e.percent / max(1, o.sumOf { it.percent })
            plate(x, if (i == o.size - 1) 700f else w - 2f, 76f, 32f, outcomeColor(e.index))
            val left = at(x, 92f) + 9f
            val size = if (over) 18f else 13.5f
            val lw = text(endLabel(e), left, 92f, size, ink)
            text(worth(e), left + lw + if (over) 14f else 5f, 92f, size, ink, room = w - lw - 14f, face = if (over) heavy else bold)
            x += w
        }
        c.restore()

        val snap = s.snapshot
        val picks = (snap?.bluePicks ?: emptyList()).take(3) + (snap?.redPicks ?: emptyList()).take(3)
        val byKey = s.pickHistory.associateBy { BrawlerCatalog.canonicalKey(it.brawlerKey) }
        val w = 86f
        // Every place says at its head whom it goes on; at the other team who comes.
        val pairs = hud.plan()?.pairs.orEmpty()
        picks.forEachIndexed { i, k ->
            val px = i * (w + 1.5f) + if (i > 2) 5f else 0f
            val own = i < 3
            val me = own && snap?.myBlueSlot == i
            val pw = if (i == 5) 300f else w
            head(k, px, pw, 110f, 72f, .32f, w)
            plate(px, pw, 182f, 36f, if (me) white else if (own) blue else red)
            val name = (if (me) tx("Du", "You") + " · " else "") + BrawlerCatalog.displayName(k)
            text(name, at(px + w / 2, 191f), 191f, 11f, ink, Paint.Align.CENTER, w - 8f, .6f)
            val key = BrawlerCatalog.canonicalKey(k)
            pairs.firstOrNull { (if (own) it.blue else it.red) == key }?.let { p ->
                val t = hud.motion.rise("duel ${p.blue} ${p.red}", i % 3)
                val left = at(px + w / 2, 122f) - 23f
                box(RectF(left, 110f, left + 46f, 134f), 7f, bg)
                stroke.color = duelColor(p)
                stroke.strokeWidth = 2f
                val dir = if (own) 1f else -1f
                val start = left + if (own) 5f else 18f
                val tip = start + dir * 13f * t
                c.drawLine(start, 122f, tip, 122f, stroke)
                c.drawPath(Path().apply { moveTo(tip - dir * 4f, 118f); lineTo(tip, 122f); lineTo(tip - dir * 4f, 126f) }, stroke)
                icon(if (own) p.red else p.blue, RectF(left + 23f, 112f, left + 43f, 132f), 6f, if (own) red else blue)
            }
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
        if (history.isNotEmpty()) steps(history.map { Math.round(it.blueChanceAfter * 100).toInt() }, history.map { it.team }, 22f, 530f / history.size, if (hud.ownBuild() != null || anyBuild) 274f else 256f, 295f, labels = true)
        if (anyBuild) trio(RectF(152f, 219f, 550f, 250f), 27f) else if (hud.ownBuild() != null) build(RectF(345f, 222f, 548f, 246f), 23f)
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
        val ey = h * .62f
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
            val built = kitWidth(key, 17f) > 0f
            if (big != null) text(big, x, if (named || built) p.top + s * .33f else p.centerY(), if (named || built) 19f else 21f, color, room = p.right - x - 4f)
            // The partner has no number: a full line for the name, the build below it.
            if (built && named && big == null) { text(name, x, p.top + s * .3f, 13f, white, room = p.right - x - 5f, low = .75f); kit(key, x, p.top + s * .7f, 17f) }
            else if (built) nameKit(if (named) name else "", key, x, if (big != null) p.top + s * .74f else p.centerY(), 12f, white, p.right - x - 5f, 17f)
            else if (named && big != null) text(name, x, p.top + s * .76f, 12f, white, room = p.right - x - 4f)
            else if (named) lines(name, x, p.centerY(), 12.5f, p.right - x - 4f, white, 2)
        }
        val chipW = if (named) (if (m.mode == HudModel.Mode.PICK && m.top.keys.any { kitWidth(it, 17f) > 0f }) 144f else 118f) else 96f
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
                    if (gain == null && !named) r.right = r.left + ch + (if (figures) 6f else 0f) + kitWidth(shown, 17f).let { if (it > 0f) it + 14f else 0f }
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
        when {
            msg != null -> part(RectF(w - 236f, ey - 27f, w - 4f, ey + 27f)) { panel(it); message(it, msg, true) }
            m.mode == HudModel.Mode.DONE -> {
            hud.plan()?.let { plan -> part(RectF(w - 236f, ey - 77f, w - 4f, ey - 31f)) { r ->
                panel(r)
                duelRow(plan, RectF(r.left + 9f, r.top + 8f, r.right - 9f, r.bottom - 8f), 25f)
            } }
            if (anyBuild) part(RectF(w - 112f, ey + 31f, w - 4f, min(h - 2f, ey + 121f))) { r -> panel(r); stack(RectF(r.left + 8f, r.top + 4f, r.right - 6f, r.bottom - 4f)) }
            else if (hud.ownBuild() != null) part(RectF(w - 236f, ey + 31f, w - 4f, ey + 73f)) { r -> panel(r); build(RectF(r.left + 7f, r.top + 4f, r.right - 8f, r.bottom - 4f), 29f) }
            part(RectF(w - 236f, ey - 27f, w - 4f, ey + 27f)) { r ->
                panel(r)
                val n = percent(blueOf(m), r.left + 10f, r.centerY(), 30f, blue)
                if (eloKnown()) eloGrid(RectF(r.left + n + 16f, r.top, r.right - 6f, r.bottom), 13.5f)
                else text(m.title, r.left + n + 22f, r.centerY(), 15f, white, room = r.width() - n - 30f)
            }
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
/** Most width of the column "Elo inaccurate". */
private const val INEXACT = 52f
/** Room for the arrow between two brawlers, in widths of a brawler. */
private const val GAP = .72f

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

private val CARD_TEST by lazy { runCatching { Runtime.getRuntime().exec(arrayOf("getprop", "debug.sles.card")).inputStream.bufferedReader().readText().trim().toInt() }.getOrDefault(4) }
