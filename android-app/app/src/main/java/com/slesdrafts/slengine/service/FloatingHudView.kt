package com.slesdrafts.slengine.service

import androidx.core.graphics.drawable.toBitmap
import coil.imageLoader
import coil.request.ImageRequest
import com.slesdrafts.slengine.model.tx
import com.slesdrafts.slengine.ui.Glyph
import com.slesdrafts.slengine.model.L
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import com.slesdrafts.slengine.model.BrawlerCatalog
import com.slesdrafts.slengine.model.DraftPhase
import com.slesdrafts.slengine.model.MapCatalog
import com.slesdrafts.slengine.model.OverlayHudState
import com.slesdrafts.slengine.model.OverlayStyle
import com.slesdrafts.slengine.model.PickGrade
import com.slesdrafts.slengine.model.PickHistoryEntry
import com.slesdrafts.slengine.model.TeamColor
import com.slesdrafts.slengine.vision.core.NormRect
import java.util.Collections
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Interactive, freely draggable, real-portrait Slesdrafts Slengine Floating Overlay HUD for Android!
 * Supports 3 modes: Standard 2-column Slesdrafts HUD, Compact strip, and 54dp Bubble.
 */
@SuppressLint("ViewConstructor")
class FloatingHudView(
    context: Context,
    private val onDragBy: (dx: Int, dy: Int) -> Unit,
    private val onSizeChangedNeeded: (widthPx: Int, heightPx: Int) -> Unit,
    private val onToggleP11: () -> Unit,
    private val onToggleFav: () -> Unit,
    private val onToggleCompact: () -> Unit,
    private val onStopRequested: () -> Unit,
    /** Collapsed into / expanded from the right screen edge (iPad picture-in-picture "stash"). */
    private val onMinimizedChanged: (minimized: Boolean) -> Unit = {},
    /** A drag ended; [totalDx] is the horizontal finger travel of the whole gesture. */
    private val onDragEnded: (totalDx: Float) -> Unit = {},
    /** "Move" on the notice about a covered pick, ban or map name. */
    private val onMoveAside: () -> Unit = {},
    private val onNextStyle: () -> Unit = {},
    /** Another look was chosen: it has a place and size of its own. */
    private val onStyleChanged: () -> Unit = {},
    private val onToggleTapThrough: () -> Unit = {},
    /** Taps go through from now on or no longer, or the lock has another place. */
    private val onTouchModeChanged: () -> Unit = {},
) : View(context) {

    // ── Selectable looks ([HudStyles]); the classic card is drawn in this class ──

    internal class Actions(val p11: () -> Unit, val favorites: () -> Unit, val nextStyle: () -> Unit, val moveAside: () -> Unit, val tapThrough: () -> Unit)
    internal val actions = Actions(onToggleP11, onToggleFav, onNextStyle, onMoveAside, onToggleTapThrough)
    internal val prefs = context.getSharedPreferences("slengine_hud", Context.MODE_PRIVATE)
    internal val styles by lazy { HudStyles(this) }
    internal val pip = PipGuide(this)
    private val styled get() = !isMinimized && state.settings.overlayStyle != OverlayStyle.KLASSISCH
    internal fun bitmap(id: String): Bitmap? = bitmapCache.get(id)

    /** Taps go into the game. Not while there is something to tap: the notice about a covered place, the menu, the edge tab. */
    val locked: Boolean get() = state.settings.tapThrough && !isMinimized && state.notice == null && !(styled && styles.menuOpen)
    private var wasLocked = false
    private val touchMode = Runnable { onTouchModeChanged() }

    /** Where the lock lies, in px from the upper left corner of the whole area. */
    var lockSpot = android.graphics.Rect()
        private set

    private fun placeLock(cx: Float, cy: Float) {
        val half = (13f * density).toInt()
        val spot = android.graphics.Rect(cx.toInt() - half, cy.toInt() - half, cx.toInt() + half, cy.toInt() + half)
        if (locked == wasLocked && (!locked || spot == lockSpot)) return
        wasLocked = locked
        lockSpot = spot
        removeCallbacks(touchMode)
        post(touchMode)
    }

    internal fun drawLock(canvas: Canvas, w: Float, h: Float) {
        fillPaint.color = Color.parseColor("#2A2A2E")
        canvas.drawCircle(w / 2, h / 2, w / 2, fillPaint)
        drawGlyph(canvas, Glyph.Lock, w / 2, h / 2, w * .56f, cWhite)
    }

    /** The windows showing the other parts of the picture. */
    internal var others: List<HudPart>? = null
    /** The look covers the screen and stays where it is. */
    val wholeScreen: Boolean get() = styled && styles.wholeScreen

    /** Pixels per layout unit of a look: as large as chosen, but never wider or higher than the screen allows. */
    private fun unit(scale: Float = uiScale): Float {
        if (styles.wholeScreen) return density * scale
        val (w, h) = styles.size()
        val s = screenPx()
        return min(density * scale, min(s.x * 0.94f / w, s.y * 0.86f / h))
    }

    /** What is visible of the whole area, one window each, in px from its upper left corner. */
    fun parts(): List<android.graphics.Rect> {
        val (w, h) = desiredSizePx()
        if (!styled) return listOf(android.graphics.Rect(0, 0, w, h))
        val k = unit()
        return styles.parts(w / k, h / k).map {
            android.graphics.Rect((it.left * k).toInt(), (it.top * k).toInt(), min(w, Math.ceil((it.right * k).toDouble()).toInt()), min(h, Math.ceil((it.bottom * k).toDouble()).toInt()))
        }
    }

    internal fun screenRects(x: Int, y: Int, w: Int, h: Int): List<NormRect> {
        val sw = w.coerceAtLeast(1).toDouble()
        val sh = h.coerceAtLeast(1).toDouble()
        return parts().map { r ->
            NormRect((x + r.left) / sw, (y + r.top) / sh, r.width() / sw, r.height() / sh)
        }
    }

    private var laidOut: Any? = null

    /** Tells the service when the windows have to change. */
    internal fun relayout() {
        if (isMinimized) return
        val now = desiredSizePx() to parts()
        if (now == laidOut) return
        laidOut = now
        onSizeChangedNeeded(now.first.first, now.first.second)
    }

    internal fun drawPart(canvas: Canvas, index: Int) {
        if (!styled) return
        val part = parts().getOrNull(index) ?: return
        val (w, h) = desiredSizePx()
        val k = unit()
        canvas.save()
        canvas.translate(-part.left.toFloat(), -part.top.toFloat())
        glass(canvas) {
            motion.play(canvas, w, h, k) {
                it.scale(k, k)
                styles.draw(it, w / k, h / k)
            }
        }
        canvas.restore()
        // In the largest of the windows; the look "In game" has no size of its own.
        if (finger != null && !wholeScreen && index == parts().indices.maxBy { i -> parts()[i].let { it.width() * it.height() } }) drawSize(canvas, part.width().toFloat(), part.height().toFloat())
        if (index == 0) (styles.menuAt ?: ((w / k - 15f) to 15f)).let { placeLock(it.first * k, it.second * k) }
    }

    internal fun touchPart(event: MotionEvent, index: Int): Boolean {
        val part = parts().getOrNull(index) ?: return false
        val main = parts()[0]
        val e = MotionEvent.obtain(event)
        e.offsetLocation((part.left - main.left).toFloat(), (part.top - main.top).toFloat())
        return try { onTouchEvent(e) } finally { e.recycle() }
    }

    /** The preview in the app draws this view itself, on a screen of a fixed size. */
    internal var previewScreen: android.graphics.Point? = null
    internal var onRedraw: (() -> Unit)? = null
    internal fun previewScale(v: Float) = applyScale(v)

    override fun invalidate() {
        super.invalidate()
        started?.dirty = true
        onRedraw?.invoke()
        others?.forEach { it.invalidate() }
    }

    internal val motion: HudMotion = HudMotion(this, { super.invalidate(); onRedraw?.invoke(); others?.forEach { it.invalidate() } }, Runnable { invalidate() }, { !state.settings.reduceMotion })
    /** Null while the constructor of View runs, which may already ask for a new picture. */
    private val started: HudMotion? = motion

    fun setAreas(a: com.slesdrafts.slengine.vision.core.DraftAreas?) {
        val old = styles.areas
        if (a == null && old == null) return
        if (a != null && old != null && a.picks.indices.all { i -> val p = a.picks[i][0]; val q = old.picks[i][0]; abs(p.x - q.x) < .004 && abs(p.y - q.y) < .004 && abs(p.width - q.width) < .004 }) return
        styles.areas = a
        if (!wholeScreen) return
        relayout()
        invalidate()
    }

    internal fun pressClose() = if (closeArmed) onStopRequested() else armClose()
    internal fun endMessage() { removeCallbacks(dropFreshGrade); dropFreshGrade.run() }

    /** Fades the message about a pick in and out; returns the current opacity (0…255). */
    internal fun keepFading(): Int {
        if (state.settings.reduceMotion || !ValueAnimator.areAnimatorsEnabled()) return 255
        val t = android.os.SystemClock.uptimeMillis() - freshSince
        val alpha = minOf(.8f + t / 600f, (FRESH_MS - t) / 140f).coerceIn(0f, 1f)
        removeCallbacks(redraw)
        if (alpha < 1f) postOnAnimation(redraw) else postDelayed(redraw, (FRESH_MS - 140L - t).coerceAtLeast(16L))
        return (alpha * 255).toInt()
    }
    private val redraw = Runnable { invalidate() }

    internal fun hovered(): Pair<String, Pair<PickGrade, Double>>? {
        val snap = state.snapshot ?: return null
        val rating = choiceRating() ?: return null
        val key = (if (state.evaluation?.activeTeam == TeamColor.RED) snap.hoveringRed else snap.hoveringBlue) ?: return null
        return key to rating
    }

    internal fun verdict(set: Int): String = when {
        set >= 60 -> tx("Klar vorn", "Clearly ahead")
        set >= 54 -> tx("Leicht vorn", "Slightly ahead")
        set > 46 -> tx("Ausgeglichen", "Even")
        set > 40 -> tx("Leicht hinten", "Slightly behind")
        else -> tx("Klar hinten", "Clearly behind")
    }

    /** "Erwartet +12", null without a known Elo. */
    internal fun expectedElo(): String? {
        val v = state.eloEstimate?.expectedElo(state.evaluation?.blueWinChance ?: return null) ?: return null
        return tx("Erwartet ", "Expected ").trim() + " " + (if (v > 0) "+$v" else if (v < 0) "\u2212${-v}" else "\u00B10")
    }

    /** The chip on the suggestion while the player's own filter is on. */
    internal fun poolTag(p: com.slesdrafts.slengine.engine.PickPool) = listOfNotNull("P11".takeIf { p.power11 }, "Fav".takeIf { p.favorites }).joinToString(" + ")

    internal fun poolMissedText(eval: com.slesdrafts.slengine.model.SlengineEvaluation) =
        if (eval.pool?.favorites == true) tx("Kein Favorit passt", "No favorite fits") else tx("Kein Power 11 passt", "No Power 11 fits")

    /** Title, second line and "is calculating" while there is no suggestion. */
    internal fun waiting(): Triple<String, String, Boolean> {
        val eng = state.settings.english
        val snap = state.snapshot
        val eval = state.evaluation
        val mapName = snap?.let { MapCatalog.displayName(it.mapKey, it.mapName) }?.takeIf { it.isNotEmpty() }
        val calculating = snap != null && mapName != null && state.evaluationError == null
        val paused = com.slesdrafts.slengine.engine.SlesdraftsApp.isPaused
        val title = when {
            paused -> if (eng) L("Slengine paused") else "Slengine pausiert"
            state.evaluationError != null && mapName != null -> mapName
            calculating -> if (eng) L("$mapName · Calculating …") else "$mapName · Rechne …"
            state.captureProblem == CaptureWatch.Problem.BLACK -> tx("Android zeigt nur Schwarz", "Android shows only black")
            state.captureProblem != CaptureWatch.Problem.NONE -> tx("Kein Bild vom Spiel", "No picture of the game")
            snap == null && state.readingMap && state.mapUnreadable -> tx("Map nicht lesbar", "Can't read the map")
            snap != null || state.readingMap -> if (eng) L("Draft detected · Reading map …") else "Draft erkannt · Lese Map …"
            else -> if (eng) L("Waiting for Brawl Stars …") else "Warte auf Brawl Stars …"
        }
        val sub = if (paused) (if (eng) L("Retrying in 5 min.") else "Neuer Versuch in 5 Min.") else when {
            state.evaluationError != null -> state.evaluationError.orEmpty()
            snap != null && calculating -> state.statusText
            state.captureProblem == CaptureWatch.Problem.BLACK -> tx("Live neu starten und den ganzen Bildschirm freigeben", "Restart Live and share the whole screen")
            state.captureProblem != CaptureWatch.Problem.NONE -> tx("Andere Aufnahme beenden, dann Live neu starten", "Stop other recordings, then restart Live")
            snap == null && state.readingMap && state.mapUnreadable -> tx("Brawl Stars auf Englisch stellen", "Set Brawl Stars to English")
            else -> tx("Kommt von selbst, sobald ein Draft beginnt", "Starts by itself as soon as a draft begins")
        }
        return Triple(title, sub, calculating)
    }

    private val sizeListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { p, key ->
        val st = state.settings.overlayStyle
        if (key == st.scaleKey) applyScale(p.getFloat(key, st.defaultScale))
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        prefs.registerOnSharedPreferenceChangeListener(sizeListener)
    }

    override fun onDetachedFromWindow() {
        prefs.unregisterOnSharedPreferenceChangeListener(sizeListener)
        super.onDetachedFromWindow()
    }

    /** Limited by memory, not by number: the game runs next to it. A full draft with figures needs about half. */
    private val bitmapCache = Pictures.cache

    /** Memory is short: keep the pictures used last. */
    fun dropUnusedPictures() = bitmapCache.trimToSize(12 * 1024)
    private val inFlight = Pictures.inFlight

    internal var state: OverlayHudState = OverlayHudState()
    var isMinimized: Boolean = false
        private set

    private val density = resources.displayMetrics.density
    /** Layout unit: dp times the user's card scale (the collapsed tab keeps its size). */
    private fun dp(v: Float): Float = v * density * (if (isMinimized) 1f else uiScale)
    private val resizeGripRect = RectF()

    // Hit-test rects for interactive buttons directly inside the floating overlay!
    private val btnP11Rect = RectF()
    private val btnFavRect = RectF()
    private val btnCompactRect = RectF()
    private val btnMinRect = RectF()
    private val btnCloseRect = RectF()
    private val btnLockRect = RectF()
    private val btnMoveRect = RectF()
    /** Closing ends Live (the screen recording has to be allowed again), so it takes a second tap. */
    internal var closeArmed = false
        private set
    private val disarmClose = Runnable { closeArmed = false; invalidate() }

    // Drag gesture tracking
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var downRawX = 0f
    private var downRawY = 0f
    private var lastRawX = 0f
    private var lastRawY = 0f
    private var isDragging = false

    // ── User-adjustable size (pinch the card, or drag the grip in its bottom-right corner) ──
    /** 1.0 = the original card; default a bit smaller (users found the card too big on phones). */
    private var uiScale = prefs.getFloat(OverlayStyle.KLASSISCH.scaleKey, OverlayStyle.KLASSISCH.defaultScale).coerceIn(MIN_SCALE, MAX_SCALE)
    private var isResizing = false
    private var isPinching = false
    private val scaleDetector = android.view.ScaleGestureDetector(context, object : android.view.ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScaleBegin(detector: android.view.ScaleGestureDetector): Boolean {
            if (isMinimized) return false
            isPinching = true
            startSizing()
            return true
        }
        override fun onScale(detector: android.view.ScaleGestureDetector): Boolean {
            sizeBy(detector.scaleFactor)
            return true
        }
        override fun onScaleEnd(detector: android.view.ScaleGestureDetector) {
            endSizing()
        }
    })

    /** Where the fingers are; the size itself holds on at 100 %. Null while nobody resizes. */
    private var finger: Float? = null

    private fun startSizing() { finger = state.settings.overlayStyle.fingerOf(uiScale); invalidate() }

    private fun sizeBy(factor: Float) {
        val look = state.settings.overlayStyle
        val f = ((finger ?: look.fingerOf(uiScale)) * factor).coerceIn(MIN_SCALE, MAX_SCALE)
        finger = f
        val before = look.percentOf(uiScale)
        applyScale(look.sizeOf(f))
        if (before != 100 && look.percentOf(uiScale) == 100) performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
    }

    private fun endSizing() { finger = null; persistScale(); invalidate() }

    /** The size in the middle of the window while it changes; white at exactly 100 %. */
    private fun drawSize(canvas: Canvas, w: Float, h: Float) {
        if (finger == null) return
        val p = state.settings.overlayStyle.percentOf(uiScale)
        val d = density
        val r = RectF(w / 2 - 38f * d, h / 2 - 18f * d, w / 2 + 38f * d, h / 2 + 18f * d)
        fillPaint.color = if (p == 100) cWhite else Color.BLACK
        canvas.drawRoundRect(r, 18f * d, 18f * d, fillPaint)
        strokePaint.color = cHairline
        strokePaint.strokeWidth = d
        canvas.drawRoundRect(r, 18f * d, 18f * d, strokePaint)
        textPaint.textAlign = Paint.Align.CENTER
        textPaint.textSize = 16f * d
        textPaint.color = if (p == 100) Color.BLACK else cWhite
        canvas.drawText("$p %", w / 2, h / 2 + 5.8f * d, textPaint)
        textPaint.textAlign = Paint.Align.LEFT
    }

    private fun applyScale(newScale: Float) {
        val sc = newScale.coerceIn(MIN_SCALE, MAX_SCALE)
        if (abs(sc - uiScale) < 0.001f) return
        uiScale = sc
        val (w, h) = desiredSizePx()
        onSizeChangedNeeded(w, h)
        invalidate()
    }

    val scale: Float get() = uiScale

    fun setScale(newScale: Float) {
        applyScale(newScale)
        persistScale()
    }

    /** One step of the menu: 5 % on, always through 100. */
    internal fun step(by: Int) {
        val look = state.settings.overlayStyle
        val p = look.percentOf(uiScale)
        val next = if (by > 0) (p / 5 + 1) * 5 else ((p + 4) / 5 - 1) * 5
        setScale(look.defaultScale * next / 100f)
    }

    /** The colour behind the brawler in the flat icon. */
    internal fun iconColor(key: String): Int = iconColors[key] ?: bitmapCache.get("b:$key")?.takeIf { it.config != Bitmap.Config.HARDWARE && it.width > 8 }?.let { b ->
        // The most frequent colour along the top and the sides. Outlines, white, grey and skin count less.
        val steps = List(20) { it / 20f + .025f }
        val groups = LinkedHashMap<Int, Float>()
        for ((x, y) in steps.map { it to .04f } + steps.map { .04f to it } + steps.map { .96f to it }) {
            val p = b.getPixel((x * b.width).toInt(), (y * b.height).toInt())
            if (Color.alpha(p) <= 200) continue
            val hi = maxOf(Color.red(p), Color.green(p), Color.blue(p))
            val spread = hi - minOf(Color.red(p), Color.green(p), Color.blue(p))
            val weight = if (hi < 50 || spread < 26) .3f else if (spread < hi * .35f) .55f else 1f
            val near = groups.keys.firstOrNull { abs(Color.red(it) - Color.red(p)) + abs(Color.green(it) - Color.green(p)) + abs(Color.blue(it) - Color.blue(p)) < 60 }
            groups[near ?: p] = (groups[near ?: p] ?: 0f) + weight
        }
        groups.maxByOrNull { it.value }?.key?.let { c ->
            // Black would vanish on the black panel.
            (if (maxOf(Color.red(c), Color.green(c), Color.blue(c)) < 44) Color.rgb(44, 44, 50) else c).also { iconColors[key] = it }
        }
    } ?: Color.parseColor("#FF1F1F22")
    private val iconColors = HashMap<String, Int>()

    /** The flat icon, on request in a frame of its own colour. One picture, so that every transition stays the same. */
    internal fun portrait(key: String): Bitmap? {
        val b = bitmapCache.get("b:$key") ?: return null
        if (!state.settings.overlayColors) return b
        bitmapCache.get("c:$key")?.let { return it }
        val n = 192f
        val out = Bitmap.createBitmap(n.toInt(), n.toInt(), Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawColor(iconColor(key))
        val r = RectF(n * .14f, n * .14f, n * .86f, n * .86f)
        c.clipPath(Path().apply { addRoundRect(r, n * .13f, n * .13f, Path.Direction.CW) })
        c.drawBitmap(b, null, r, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        bitmapCache.put("c:$key", out)
        return out
    }

    private fun persistScale() {
        prefs.edit().putFloat(state.settings.overlayStyle.scaleKey, uiScale).apply()
    }

    private fun screenWidthPx(): Int = screenPx().x

    /** Real screen size (the service's `resources.displayMetrics` can be stale, see LiveOverlayService). */
    private fun screenPx(): android.graphics.Point {
        previewScreen?.let { return it }
        val own = resources.displayMetrics
        return try {
            val wm = context.getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager
            val dm = android.util.DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(dm)
            if (dm.widthPixels > 0) android.graphics.Point(dm.widthPixels, dm.heightPixels) else android.graphics.Point(own.widthPixels, own.heightPixels)
        } catch (_: Exception) {
            android.graphics.Point(own.widthPixels, own.heightPixels)
        }
    }

    // Slesdrafts theme colors (1:1 match with slesdrafts.com & iOS)
    private val cBg = Color.parseColor("#EE0A0A0C")
    private val cSurface = Color.parseColor("#FF0C0C0C")
    private val cHairline = Color.parseColor("#2AFFFFFF")
    private val cBlue = Color.parseColor("#FF5B9DFF")
    private val cRed = Color.parseColor("#FFFF6B81")
    private val cGreen = Color.parseColor("#FF3ECF8E")
    private val cYellow = Color.parseColor("#FFFFC94D")
    private val cWhite = Color.parseColor("#FFFAFAFA")
    private val cMuted = Color.parseColor("#99FFFFFF")

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    // iOS d92625d (Klar): Inter (OFL) with tabular figures; falls back to the system bold font.
    private val interBold: Typeface = runCatching { androidx.core.content.res.ResourcesCompat.getFont(context, com.slesdrafts.slengine.R.font.inter_700) }
        .getOrNull() ?: Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = cWhite
        typeface = interBold
        fontFeatureSettings = "tnum"
    }
    private val imgPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val clipPath = Path()
    private val tmpRect = RectF()

    /** The pick rated just now: a short message on the row of its team (short window: in the header). */
    internal var freshGrade: PickHistoryEntry? = null
        private set
    private var freshSince = 0L
    private val dropFreshGrade = Runnable { freshGrade = null; if (styled) relayout(); invalidate() }

    fun updateState(newState: OverlayHudState) {
        val known = state.pickHistory.map { it.team to it.brawlerKey }.toSet()
        val new = newState.pickHistory.filter { (it.team to it.brawlerKey) !in known }
        val snap = newState.snapshot
        val showGrade = newState.settings.pickMessage && snap != null && snap.phase != DraftPhase.BAN &&
            state.snapshot?.mapKey == snap.mapKey && newState.pickHistory.size >= snap.totalPicks
        if (freshGrade != null && (!showGrade || freshGrade !in newState.pickHistory)) {
            freshGrade = null
            removeCallbacks(dropFreshGrade)
            removeCallbacks(redraw)
        }
        if (showGrade && new.size == 1) {
            freshGrade = new.first()
            freshSince = android.os.SystemClock.uptimeMillis()
            removeCallbacks(dropFreshGrade)
            postDelayed(dropFreshGrade, FRESH_MS)
        }
        val compactChanged = (state.settings.compactOverlay != newState.settings.compactOverlay)
        val styleChanged = state.settings.overlayStyle != newState.settings.overlayStyle
        // The windows themselves carry how much shines through.
        if (state.settings.tapFade != newState.settings.tapFade) { removeCallbacks(touchMode); post(touchMode) }
        state = newState
        pip.update(newState)
        motion.ownPick = ownPick()
        if (styleChanged) {
            val st = newState.settings.overlayStyle
            uiScale = prefs.getFloat(st.scaleKey, st.defaultScale).coerceIn(MIN_SCALE, MAX_SCALE)
            laidOut = null
            if (!isMinimized) onStyleChanged()
        }
        contentDescription = spokenSummary()
        prefetchNeededImages(newState)
        if (compactChanged && !isMinimized) {
            val (w, h) = desiredSizePx()
            onSizeChangedNeeded(w, h)
        }
        if (styled) relayout()
        invalidate()
    }

    fun desiredSizePx(scale: Float = uiScale): Pair<Int, Int> {
        fun dp(v: Float) = v * density * scale
        if (isMinimized) {
            // Slim tab flush with the right screen edge, like a stashed iPad PiP window.
            return (STASH_W_DP * density).toInt() to (STASH_H_DP * density).toInt()
        }
        if (state.settings.overlayStyle != OverlayStyle.KLASSISCH) {
            if (styles.wholeScreen) return screenPx().let { it.x to it.y }
            val k = unit(scale)
            val (w, h) = styles.size()
            return (w * k).toInt() to (h * k).toInt()
        }
        val maxW = (screenWidthPx() * 0.94f).toInt()
        return if (state.settings.compactOverlay) {
            min(maxW, dp(400f).toInt()) to dp(114f).toInt()
        } else {
            min(maxW, dp(448f).toInt()) to dp(264f).toInt()
        }
    }

    /** Collapse to (or expand from) the edge tab. */
    fun setMinimized(minimized: Boolean) {
        if (isMinimized == minimized) return
        isMinimized = minimized
        laidOut = null
        // Position first (remembers where the card was), then the new size.
        onMinimizedChanged(minimized)
        val (w, h) = desiredSizePx()
        onSizeChangedNeeded(w, h)
        invalidate()
    }

    private fun toggleMinimize() {
        setMinimized(!isMinimized)
    }

    private fun prefetchNeededImages(s: OverlayHudState) {
        val snap = s.snapshot
        val eval = s.evaluation
        val keys = LinkedHashSet<String>()
        if (snap != null) {
            keys.addAll(snap.bluePicks)
            keys.addAll(snap.redPicks)
            // The figure is needed a moment later, when the rating of the pick arrives.
            if (s.settings.pickMessage) for (k in snap.bluePicks + snap.redPicks) if (s.pickHistory.none { it.brawlerKey == BrawlerCatalog.canonicalKey(k) }) prefetchFigure(k)
            keys.addAll(snap.bans)
            snap.hoveringBlue?.let { keys.add(it) }
            snap.hoveringRed?.let { keys.add(it) }
            prefetchUrl("map:${snap.mapKey}", MapCatalog.imageUrl(snap.mapKey))
        }
        if (eval != null) {
            if (s.settings.overlayFigures) {
                // The cards show all three suggestions as figures, the other looks the first one.
                val n = if (s.settings.overlayStyle == OverlayStyle.KARTEN) 3 else 1
                (eval.picks.take(n).flatMap { listOfNotNull(it.key, it.partnerKey?.takeIf(String::isNotEmpty)) } + eval.bans.take(n).map { it.key } + listOfNotNull(snap?.hoveringBlue, snap?.hoveringRed)).distinct().forEach(::prefetchFigure)
            }
            eval.picks.firstOrNull()?.lastPickDanger?.let { keys.add(it.counterKey) }
            eval.dangerWarning?.let { keys.add(it.counterKey); it.ownKey?.let(keys::add) }
            for (p in eval.picks.take(5)) {
                keys.add(p.key)
                keys.addAll(p.replies)
                p.partnerKey?.let { keys.add(it) }
            }
            for (b in eval.bans.take(4)) keys.add(b.key)
        }
        for (h in s.pickHistory) {
            keys.add(h.brawlerKey)
            h.betterKey?.let { keys.add(it) }
        }
        for (k in keys) {
            val canon = BrawlerCatalog.canonicalKey(k)
            prefetchUrl("b:$canon", BrawlerCatalog.portraitUrl(canon))
        }
    }

    /** Small portraits for the sketched brawler list of the previews. */
    internal fun prefetchSmall(keys: List<String>) = keys.forEach { prefetchUrl("s:$it", BrawlerCatalog.portraitUrl(it), 96) }

    private fun prefetchFigure(key: String) {
        val canon = BrawlerCatalog.canonicalKey(key)
        prefetchUrl("f:$canon", com.slesdrafts.slengine.model.FigureCatalog.of(canon)?.url, 400)
    }

    private fun prefetchUrl(cacheId: String, url: String?, size: Int = 256) {
        if (url.isNullOrEmpty() || bitmapCache.get(cacheId) != null) return
        // Several windows (previews) may wait for the same picture: it is loaded once and all of them are told.
        val waiting = inFlight[cacheId]
        if (waiting != null) { waiting.add(this); return }
        inFlight[cacheId] = Collections.newSetFromMap(java.util.WeakHashMap<FloatingHudView, Boolean>()).also { it.add(this) }
        // Same loader as the app: pictures stay on the phone and show up at once in the next draft.
        context.imageLoader.enqueue(
            ImageRequest.Builder(context.applicationContext ?: context).data(url).allowHardware(false).size(size).memoryCachePolicy(coil.request.CachePolicy.DISABLED).target(
                onSuccess = {
                    bitmapCache.put(cacheId, it.toBitmap())
                    inFlight.remove(cacheId)?.forEach { v -> v.invalidate() }
                },
                onError = { inFlight.remove(cacheId) }
            ).build()
        )
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downRawX = event.rawX
                downRawY = event.rawY
                lastRawX = event.rawX
                lastRawY = event.rawY
                isDragging = false
                isPinching = false
                isResizing = !isMinimized && !styled && resizeGripRect.contains(event.x, event.y)
                if (isResizing) startSizing()
                return true
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                isDragging = false
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.rawX - lastRawX
                val dy = event.rawY - lastRawY
                if (isPinching || event.pointerCount > 1) {
                    lastRawX = event.rawX
                    lastRawY = event.rawY
                    return true
                }
                if (isResizing) {
                    // Grip: right/down = bigger, left/up = smaller, relative to the current card width.
                    val cw = max(1f, width.toFloat())
                    sizeBy((cw + (dx + dy) / 2f) / cw)
                    lastRawX = event.rawX
                    lastRawY = event.rawY
                    return true
                }
                if (!isDragging && (abs(event.rawX - downRawX) > touchSlop || abs(event.rawY - downRawY) > touchSlop)) {
                    isDragging = true
                }
                if (isDragging && !wholeScreen) {
                    // The edge tab only slides up and down its edge.
                    onDragBy(if (isMinimized) 0 else dx.toInt(), dy.toInt())
                    lastRawX = event.rawX
                    lastRawY = event.rawY
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                if (isResizing || isPinching) endSizing()
                isResizing = false
                isPinching = false
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (isResizing || isPinching) {
                    endSizing()
                    isResizing = false
                    isPinching = false
                    return true
                }
                if (!isDragging || wholeScreen) {
                    handleTap(event.x, event.y)
                } else {
                    onDragEnded(event.rawX - downRawX)
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun handleTap(x: Float, y: Float) {
        if (isMinimized) {
            toggleMinimize()
            return
        }
        if (styled) {
            val main = parts()[0]
            val k = unit()
            performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
            styles.tap((x + main.left) / k, (y + main.top) / k)
            return
        }
        // The buttons look small but react to the whole header height and half the gap beside them.
        fun hit(r: RectF): Boolean = !r.isEmpty && x >= r.left - dp(2f) && x <= r.right + dp(if (r === btnCloseRect) 8f else 2f) &&
            y >= r.top - dp(8f) && y <= r.bottom + dp(4f)
        val close = hit(btnCloseRect)
        val action: (() -> Unit)? = when {
            close && closeArmed -> onStopRequested
            close -> { -> armClose() }
            hit(btnMinRect) -> { -> toggleMinimize() }
            hit(btnCompactRect) -> onToggleCompact
            hit(btnLockRect) -> onToggleTapThrough
            hit(btnP11Rect) -> onToggleP11
            hit(btnFavRect) -> onToggleFav
            btnMoveRect.contains(x, y) -> onMoveAside
            else -> null
        }
        if (action == null) return
        performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
        action()
    }

    private fun armClose() {
        closeArmed = true
        removeCallbacks(disarmClose)
        postDelayed(disarmClose, 2500L)
        invalidate()
    }

    // ── Notice: something hides a place of the draft ──

    internal fun noticeTitle(n: HudNotice): String = when (n.kind) {
        HudNotice.Kind.PICK -> if (n.count == 1) tx("Du verdeckst gerade einen Pick", "You're covering a pick")
            else tx("Du verdeckst gerade ${n.count} Picks", "You're covering ${n.count} picks")
        HudNotice.Kind.BAN -> if (n.count == 1) tx("Du verdeckst gerade einen Ban", "You're covering a ban")
            else tx("Du verdeckst gerade ${n.count} Bans", "You're covering ${n.count} bans")
        HudNotice.Kind.MAP -> tx("Du verdeckst gerade die Map", "You're covering the map name")
        HudNotice.Kind.UNREADABLE -> tx("Ein Pick ist nicht lesbar", "A pick can't be read")
    }

    internal fun noticeHint(n: HudNotice): String = when {
        !n.canMove -> tx("Liegt etwas darüber?", "Is something on top of it?")
        n.blocking -> tx("Die Vorschläge stimmen so nicht", "Suggestions are off like this")
        else -> tx("Tippen: Fenster rückt zur Seite", "Tap to move the window aside")
    }

    /** For TalkBack: the notice, else the best move. */
    private fun spokenSummary(): String {
        state.notice?.let { return noticeTitle(it) }
        val top = state.evaluation?.picks?.firstOrNull()?.displayName ?: return "Slengine"
        return "Slengine · $top"
    }

    /** White pill button; returns its left edge. */
    private fun drawMoveButton(canvas: Canvas, right: Float, cy: Float, height: Float): Float {
        val label = tx("Verschieben", "Move")
        textPaint.textSize = dp(11f)
        val r = RectF(right - textPaint.measureText(label) - dp(20f), cy - height / 2f, right, cy + height / 2f)
        fillPaint.color = cWhite
        canvas.drawRoundRect(r, dp(8f), dp(8f), fillPaint)
        textPaint.textAlign = Paint.Align.CENTER
        textPaint.color = cInk
        say(canvas, label, r.centerX(), r.centerY() + dp(4f), textPaint)
        return r.left
    }

    /** One line across the card: the suggestions below stay visible. */
    private fun drawNoticeStrip(canvas: Canvas, r: RectF, n: HudNotice) {
        card(canvas, r, dp(10f), cElevated, Color.parseColor("#80FFC94D"))
        drawGlyph(canvas, Glyph.EyeOff, r.left + dp(17f), r.centerY(), dp(16f), cYellow)
        var right = r.right - dp(10f)
        if (n.canMove) {
            right = drawMoveButton(canvas, r.right - dp(4f), r.centerY(), r.height() - dp(8f)) - dp(8f)
            btnMoveRect.set(r)
        }
        val x = r.left + dp(32f)
        val title = noticeTitle(n) + if (n.canMove) "" else " · " + noticeHint(n)
        textPaint.color = cWhite
        fitTextSize(title, right - x, dp(12.5f), dp(10f))
        textPaint.textAlign = Paint.Align.LEFT
        say(canvas, ellipsize(title, right - x), x, r.centerY() + textPaint.textSize * 0.36f, textPaint)
    }

    /** A pick is certainly missing: say so in place of a suggestion that would be wrong. */
    private fun drawNoticeCard(canvas: Canvas, r: RectF, n: HudNotice) {
        card(canvas, r, u(16f), cElevated, Color.parseColor("#80FFC94D"))
        btnMoveRect.set(r)
        val cx = r.centerX()
        val top = r.centerY() - dp(56f)
        drawGlyph(canvas, Glyph.EyeOff, cx, top + dp(12f), dp(26f), cYellow)
        val room = r.width() - dp(20f)
        textPaint.color = cWhite
        fitTextSize(noticeTitle(n), room, dp(14.5f), dp(10f))
        textPaint.textAlign = Paint.Align.CENTER
        say(canvas, ellipsize(noticeTitle(n), room), cx, top + dp(46f), textPaint)
        textPaint.color = cLightMuted
        fitTextSize(noticeHint(n), room, dp(11f), dp(8.5f))
        say(canvas, ellipsize(noticeHint(n), room), cx, top + dp(63f), textPaint)
        textPaint.textSize = dp(11f)
        val bw = textPaint.measureText(tx("Verschieben", "Move")) + dp(20f)
        drawMoveButton(canvas, cx + bw / 2f, top + dp(94f), dp(30f))
    }

    private var glassOf = 0
    private val glassPaint = Paint()

    /** Makes only what is dark translucent, whatever the look draws: texts and pictures stay solid. */
    private fun glass(canvas: Canvas, draw: () -> Unit) {
        val g = state.settings.glass
        if (g <= 0) return draw()
        if (g != glassOf) {
            glassOf = g
            glassPaint.colorFilter = android.graphics.ColorMatrixColorFilter(floatArrayOf(
                1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f,
                1.2f, 2.4f, .8f, 1f - g / 100f, -45f,
            ))
        }
        val n = canvas.saveLayer(null, glassPaint)
        draw()
        canvas.restoreToCount(n)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        if (isMinimized) {
            motion.fadeIn(canvas) { drawMinimizedBubble(canvas, w, h) }
            return
        }

        if (styled) {
            drawPart(canvas, 0)
            return
        }
        glass(canvas) { motion.play(canvas, width, height, dp(1f)) { drawClassic(it, w, h) } }
        drawSize(canvas, w, h)
    }

    private fun drawClassic(canvas: Canvas, w: Float, h: Float) {
        // Main glass card container
        val r = dp(14f)
        tmpRect.set(dp(1f), dp(1f), w - dp(1f), h - dp(1f))
        fillPaint.color = cBg
        canvas.drawRoundRect(tmpRect, r, r, fillPaint)
        strokePaint.color = cHairline
        strokePaint.strokeWidth = dp(1f)
        canvas.drawRoundRect(tmpRect, r, r, strokePaint)

        btnMoveRect.setEmpty()
        if (state.settings.compactOverlay) {
            drawCompactHud(canvas, w, h)
        } else {
            drawStandardHud(canvas, w, h)
        }
        drawResizeGrip(canvas, w, h)
        motion.landing(canvas, dp(1f))
    }

    /** Short arc hugging the bottom-right corner, outside of the cards; the touch zone is larger than the mark. */
    private fun drawResizeGrip(canvas: Canvas, w: Float, h: Float) {
        val zone = max(dp(26f), density * 26f)
        resizeGripRect.set(w - zone, h - zone, w, h)
        val inset = dp(4f)
        val d = dp(20f)
        strokePaint.color = cLightMuted
        strokePaint.strokeWidth = dp(2.2f)
        strokePaint.strokeCap = Paint.Cap.ROUND
        canvas.drawArc(w - inset - d, h - inset - d, w - inset, h - inset, 5f, 80f, false, strokePaint)
        strokePaint.strokeCap = Paint.Cap.BUTT
    }

    private val glyphPaths = HashMap<Glyph, Path>()

    /** Same icons as in the app (24x24 grid), centred on [cx]/[cy]. */
    private fun drawGlyph(canvas: Canvas, glyph: Glyph, cx: Float, cy: Float, size: Float, color: Int) {
        val path = glyphPaths.getOrPut(glyph) { androidx.core.graphics.PathParser.createPathFromPathData(glyph.d) }
        val paint = if (glyph.filled) fillPaint else strokePaint
        paint.color = color
        strokePaint.strokeCap = Paint.Cap.ROUND
        strokePaint.strokeJoin = Paint.Join.ROUND
        strokePaint.strokeWidth = 2.2f
        canvas.save()
        canvas.translate(cx - size / 2f, cy - size / 2f)
        canvas.scale(size / 24f, size / 24f)
        canvas.drawPath(path, paint)
        canvas.restore()
        strokePaint.strokeCap = Paint.Cap.BUTT
        strokePaint.strokeJoin = Paint.Join.MITER
    }

    /**
     * Collapsed state: a slim tab flush with the right screen edge (rounded only on its left side) with a
     * vector chevron pointing back into the screen and a dot in the current win-chance color.
     */
    private fun drawMinimizedBubble(canvas: Canvas, w: Float, h: Float) {
        val r = dp(10f)
        // Extend past the right side so only the left corners look rounded.
        tmpRect.set(dp(0.5f), dp(0.5f), w + r, h - dp(0.5f))
        fillPaint.color = cBg
        canvas.drawRoundRect(tmpRect, r, r, fillPaint)
        strokePaint.color = cHairline
        strokePaint.strokeWidth = dp(1f)
        canvas.drawRoundRect(tmpRect, r, r, strokePaint)

        val cx = w / 2f
        val cy = h / 2f - dp(7f)
        val s = dp(4.5f)
        strokePaint.color = cWhite
        strokePaint.strokeWidth = dp(1.8f)
        strokePaint.strokeCap = Paint.Cap.ROUND
        canvas.drawLine(cx + s * 0.5f, cy - s, cx - s * 0.5f, cy, strokePaint)
        canvas.drawLine(cx - s * 0.5f, cy, cx + s * 0.5f, cy + s, strokePaint)
        strokePaint.strokeCap = Paint.Cap.BUTT

        val bluePct = state.evaluation?.bluePercent
        fillPaint.color = when {
            state.notice != null -> cYellow
            bluePct == null -> cMuted
            bluePct >= 55 -> cGreen
            bluePct <= 45 -> cRed
            else -> cBlue
        }
        canvas.drawCircle(cx, h / 2f + dp(12f), dp(3f), fillPaint)
    }

    private fun drawHeaderBar(canvas: Canvas, w: Float): Float {
        val pad = dp(8f)
        val barH = dp(34f)
        val snap = state.snapshot
        val eval = state.evaluation

        // Action buttons on far right: [P11] [★] [≡] [—] [✕]
        val btnH = dp(26f)
        val btnY = pad
        var rx = w - pad

        fun placeBtn(widthDp: Float, rect: RectF, icon: Glyph?, label: String, active: Boolean) {
            val bw = dp(widthDp)
            rx -= bw
            rect.set(rx, btnY, rx + bw, btnY + btnH)
            fillPaint.color = if (active) cWhite else cSurface
            canvas.drawRoundRect(rect, dp(8f), dp(8f), fillPaint)
            strokePaint.color = if (active) Color.TRANSPARENT else cHairline
            strokePaint.strokeWidth = dp(0.8f)
            canvas.drawRoundRect(rect, dp(8f), dp(8f), strokePaint)
            if (icon != null) drawGlyph(canvas, icon, rect.centerX(), rect.centerY(), dp(14f), if (active) Color.BLACK else cWhite)
            textPaint.textAlign = Paint.Align.CENTER
            textPaint.textSize = dp(9.5f)
            textPaint.color = if (active) Color.BLACK else cWhite
            if (icon == null) say(canvas, label, rect.centerX(), rect.centerY() + dp(3.5f), textPaint)
            rx -= dp(4f)
        }

        val locked = locked
        if (locked) {
            // Only the lock works now, so nothing else looks like a button.
            rx -= dp(32f)
            listOf(btnCloseRect, btnMinRect, btnCompactRect, btnLockRect).forEach { it.setEmpty() }
            placeLock(w - pad - dp(13f), btnY + btnH / 2)
        } else {
            placeBtn(28f, btnCloseRect, Glyph.Close, "", closeArmed)
            placeBtn(28f, btnMinRect, Glyph.Minus, "", false)
            placeBtn(28f, btnCompactRect, if (state.settings.compactOverlay) Glyph.Grow else Glyph.Shrink, "", false)
            placeBtn(28f, btnLockRect, Glyph.Lock, "", false)
            placeLock(0f, 0f)
        }
        if (!locked && state.settings.favoriteBrawlerKeys.isNotEmpty()) {
            placeBtn(28f, btnFavRect, Glyph.Star, "", state.settings.onlyFavorites)
        } else {
            btnFavRect.setEmpty()
        }
        if (!locked && state.account?.ownedP11Keys?.isNotEmpty() == true) {
            placeBtn(32f, btnP11Rect, null, "P11", state.settings.onlyPower11)
        } else {
            btnP11Rect.setEmpty()
        }

        // Map thumbnail + Map name on left
        var lx = pad
        val notice = state.notice
        if (notice != null && state.settings.compactOverlay && !closeArmed) {
            // The short window has no room for a line of its own.
            drawGlyph(canvas, Glyph.EyeOff, lx + dp(11f), pad + dp(13f), dp(18f), cYellow)
            lx += dp(28f)
            val room = rx - lx - dp(6f)
            textPaint.color = cWhite
            fitTextSize(noticeTitle(notice), room, dp(13f), dp(10f))
            textPaint.textAlign = Paint.Align.LEFT
            say(canvas, ellipsize(noticeTitle(notice), room), lx, pad + dp(12f), textPaint)
            textPaint.color = cLightMuted
            val hint = if (notice.canMove) tx("Tippen: Fenster rückt zur Seite", "Tap to move the window aside") else noticeHint(notice)
            fitTextSize(hint, room, dp(10.5f), dp(9f))
            say(canvas, ellipsize(hint, room), lx, pad + dp(24f), textPaint)
            if (notice.canMove) btnMoveRect.set(0f, 0f, rx, pad + dp(30f))
        } else if (snap != null) {
            val mapRect = RectF(lx, pad, lx + dp(22f), pad + dp(26f))
            drawRoundedBitmap(canvas, bitmapCache.get("map:${snap.mapKey}"), mapRect, dp(5f), cSurface, "M")
            lx += dp(27f)

            textPaint.textAlign = Paint.Align.LEFT
            textPaint.color = cWhite
            textPaint.textSize = dp(13f)
            val shownMap = MapCatalog.displayName(snap.mapKey, snap.mapName)
            say(canvas, ellipsize(shownMap, rx - lx - dp(6f)), lx, pad + dp(12f), textPaint)

            // iOS subline: "Mode · Pick n/6 · Blau FP"
            val eng = state.settings.english
            textPaint.color = cLightMuted
            textPaint.textSize = dp(10.5f)
            val fresh = freshGrade?.takeIf { state.settings.compactOverlay }
            if (fresh != null && !closeArmed) {
                val ic = dp(10f)
                drawGradeIcon(canvas, fresh.grade, RectF(lx, pad + dp(15.5f), lx + ic, pad + dp(25.5f)))
                lx += ic + dp(4f)
                textPaint.color = cWhite
            }
            val sub = if (closeArmed) tx("Nochmal tippen beendet Live", "Tap again to stop Live") else if (fresh != null) {
                (if (state.settings.overlayNames) BrawlerCatalog.displayName(fresh.brawlerKey) + " · " else "") + fresh.grade.label(eng) + " " + formatPoints(fresh.shownPoints / 100.0) +
                    (fresh.betterKey?.takeIf { state.settings.overlayNames }?.let { (if (eng) L(" · better: ") else " · besser: ") + BrawlerCatalog.displayName(it) } ?: "")
            } else buildString {
                append((MapCatalog.mapForKey(snap.mapKey)?.modeDisplayName ?: snap.modeKey))
                // The ban phase has its own line below.
                if (snap.phase != DraftPhase.BAN) append(" · ")
                append(when (snap.phase) {
                    DraftPhase.BAN -> ""
                    DraftPhase.FINISHED -> if (eng) L("Draft done") else "Draft fertig"
                    else -> L("Pick ${minOf(6, snap.totalPicks + 1)}/6")
                })
                if (com.slesdrafts.slengine.engine.SlesdraftsApp.isPaused) append(" · PAUSE")
                append(" · ")
                append(if (snap.firstPick == TeamColor.BLUE) (if (eng) L("Blue FP") else "Blau FP") else (if (eng) L("Red FP") else "Rot FP"))
            }
            say(canvas, ellipsize(sub, rx - lx - dp(6f)), lx, pad + dp(24f), textPaint)
        } else {
            textPaint.textAlign = Paint.Align.LEFT
            textPaint.color = cWhite
            textPaint.textSize = dp(13f)
            say(canvas, ellipsize(if (closeArmed) tx("Nochmal tippen beendet Live", "Tap again to stop Live") else "Slengine Live", rx - lx - dp(6f)), lx, pad + dp(17f), textPaint)
        }

        // Winrate progress bar across bottom of header
        val barTop = pad + dp(35f)
        if (snap?.phase == DraftPhase.BAN) {
            // No picks, no chance yet: how far the bans are.
            textPaint.textAlign = Paint.Align.LEFT
            textPaint.textSize = dp(12f)
            textPaint.color = cRed
            val label = tx("Ban-Phase", "Ban Phase")
            canvas.drawText(label, pad, barTop + dp(5f), textPaint)
            val from = pad + textPaint.measureText(label) + dp(8f)
            textPaint.textAlign = Paint.Align.RIGHT
            textPaint.color = cWhite
            val done = snap.bans.size.coerceAtMost(6)
            canvas.drawText("$done/6", w - pad, barTop + dp(5f), textPaint)
            val step = (w - pad - dp(26f) - from + dp(3f)) / 6f
            for (i in 0 until 6) {
                fillPaint.color = if (i < done) cRed else Color.parseColor("#FF2A2A2E")
                canvas.drawRoundRect(RectF(from + i * step, barTop, from + (i + 1) * step - dp(3f), barTop + dp(4.5f)), dp(2.25f), dp(2.25f), fillPaint)
            }
            return barTop + dp(12f)
        }
        val bluePct = motion.roll("blue", eval?.bluePercent ?: 50)
        val redPct = 100 - bluePct
        val barLeft = pad + dp(33f)
        val barRight = w - pad - dp(33f)
        val barW = (barRight - barLeft).coerceAtLeast(dp(40f))

        textPaint.textAlign = Paint.Align.LEFT
        textPaint.textSize = dp(12f)
        textPaint.color = cBlue
        canvas.drawText("$bluePct%", pad, barTop + dp(5f), textPaint)

        textPaint.textAlign = Paint.Align.RIGHT
        textPaint.color = cRed
        canvas.drawText("$redPct%", w - pad, barTop + dp(5f), textPaint)

        val splitX = barLeft + barW * (bluePct / 100f)
        fillPaint.color = cBlue
        canvas.drawRoundRect(RectF(barLeft, barTop, splitX - dp(1f), barTop + dp(4.5f)), dp(2.5f), dp(2.5f), fillPaint)
        fillPaint.color = cRed
        canvas.drawRoundRect(RectF(splitX + dp(1f), barTop, barRight, barTop + dp(4.5f)), dp(2.5f), dp(2.5f), fillPaint)

        return barTop + dp(12f)
    }

    private fun drawStandardHud(canvas: Canvas, w: Float, h: Float) {
        var topY = drawHeaderBar(canvas, w)
        val pad = dp(8f)
        val notice = state.notice
        if (notice != null && !notice.blocking) {
            val strip = RectF(pad, topY, w - pad, topY + dp(32f))
            drawNoticeStrip(canvas, strip, notice)
            topY = strip.bottom + dp(6f)
        }
        val bodyH = h - topY - pad
        val leftW = (w - pad * 3f) * 0.44f
        val rightX = pad + leftW + pad
        val rightW = w - rightX - pad

        val snap = state.snapshot
        val eval = state.evaluation
        val historyByKey = state.pickHistory.associateBy { BrawlerCatalog.canonicalKey(it.brawlerKey) }

        // ── LEFT HALF: Blue Team Row (top) + Red Team Row (bottom) ──
        val rowGap = dp(6f)
        val rowH = (bodyH - rowGap) / 2f
        val isBanPhase = snap?.phase == DraftPhase.BAN

        drawTeamRow(
            canvas = canvas,
            rect = RectF(pad, topY, pad + leftW, topY + rowH),
            accent = cBlue,
            isFirstPick = snap?.firstPick == TeamColor.BLUE,
            isActiveTurn = snap?.currentTurnTeam == TeamColor.BLUE,
            isBanPhase = isBanPhase,
            picks = snap?.bluePicks ?: emptyList(),
            hovering = snap?.hoveringBlue,
            bans = snap?.blueBans ?: emptyList(),
            mySlotIdx = snap?.myBlueSlot,
            historyByKey = historyByKey
        )

        drawTeamRow(
            canvas = canvas,
            rect = RectF(pad, topY + rowH + rowGap, pad + leftW, topY + bodyH),
            accent = cRed,
            isFirstPick = snap?.firstPick == TeamColor.RED,
            isActiveTurn = snap?.currentTurnTeam == TeamColor.RED,
            isBanPhase = isBanPhase,
            picks = snap?.redPicks ?: emptyList(),
            hovering = snap?.hoveringRed,
            bans = snap?.redBans ?: emptyList(),
            mySlotIdx = null,
            historyByKey = historyByKey
        )

        freshGrade?.let {
            val top = if (it.team == TeamColor.BLUE) topY else topY + rowH + rowGap
            drawPickMessage(canvas, RectF(pad, top, pad + leftW, top + rowH), it)
        }

        // One surface: thin lines instead of boxes.
        hairline(canvas, pad, pad + leftW, topY + rowH + rowGap / 2f)
        strokePaint.color = cHairline
        strokePaint.strokeWidth = dp(0.8f)
        canvas.drawLine(rightX - pad / 2f, topY, rightX - pad / 2f, topY + bodyH, strokePaint)

        // ── RIGHT HALF: the best pick large, #2–#4 below ──
        val rightRect = RectF(rightX, topY, rightX + rightW, topY + bodyH)
        if (snap?.phase == DraftPhase.FINISHED) {
            drawFinishedSummaryPanel(canvas, rightRect, eval)
            return
        }
        if (notice?.blocking == true) drawNoticeCard(canvas, rightRect, notice) else drawRecommendationColumn(canvas, rightRect, snap, eval)
    }

    /** iOS units (800 × 456 PiP canvas) → this view; the Android card is ~448 dp wide. */
    private fun u(v: Float): Float = dp(v * 0.56f)

    private val cInk = Color.parseColor("#FF0A0A0A")
    private val cLightMuted = Color.parseColor("#FFA1A1AA")
    private val cSubtle = Color.parseColor("#FF71717A")
    private val cElevated = Color.parseColor("#FF181818")

    /** iOS `SlengineAnalytics.formatPoints`: "+2,3" / "−1,0" / "±0,0" (points = chance × 100). */
    internal fun formatPoints(value: Double): String =
        com.slesdrafts.slengine.model.formatPoints(value, state.settings.english, compact = true)

    private fun card(canvas: Canvas, r: RectF, radius: Float, fill: Int, stroke: Int) {
        fillPaint.color = fill
        canvas.drawRoundRect(r, radius, radius, fillPaint)
        if (Color.alpha(stroke) > 0) {
            strokePaint.color = stroke
            strokePaint.strokeWidth = dp(0.8f)
            canvas.drawRoundRect(r, radius, radius, strokePaint)
        }
    }

    private fun drawRecommendationColumn(
        canvas: Canvas,
        area: RectF,
        snap: com.slesdrafts.slengine.model.DraftSnapshot?,
        eval: com.slesdrafts.slengine.model.SlengineEvaluation?
    ) {
        val eng = state.settings.english
        val isBanPhase = snap?.phase == DraftPhase.BAN
        val hero = RectF(area.left, area.top, area.right, area.top + u(if (area.height() < u(310f)) 160f else 190f))

        // Same rule as iOS `pendingEvaluation`: keep old suggestions only for the same turn.
        val sameTurn = eval != null && snap != null && eval.mapKey == snap.mapKey &&
            (isBanPhase || eval.activeTeam == snap.currentTurnTeam)
        val bans = if (isBanPhase && sameTurn) eval!!.bans else emptyList()
        val picks = if (!isBanPhase && sameTurn) eval!!.picks else emptyList()

        if (bans.isEmpty() && picks.isEmpty()) {
            val (title, sub, calculating) = waiting()
            var tx = hero.left + u(16f)
            if (calculating) {
                drawCheck(canvas, RectF(tx, hero.top + u(39f), tx + u(20f), hero.top + u(59f)), cGreen)
                tx += u(28f)
            }
            textPaint.textAlign = Paint.Align.LEFT
            textPaint.color = if (calculating) cGreen else cWhite
            textPaint.textSize = u(21f)
            say(canvas, ellipsize(title, hero.right - tx - u(16f)), tx, hero.top + u(57f), textPaint)
            textPaint.color = if (state.evaluationError != null) cRed else cLightMuted
            fitTextSize(sub, hero.width() - u(32f), u(18f), u(15f))
            say(canvas, ellipsize(sub, hero.width() - u(32f)), hero.left + u(16f), hero.top + u(92f), textPaint)
            return
        }

        val activeTeam = eval!!.activeTeam
        val teamBefore = if (activeTeam == TeamColor.RED) 1.0 - eval.blueWinChance else eval.blueWinChance
        val top = picks.firstOrNull()
        val hasPartner = top != null && snap!!.isDoublePickTurn && !top.partnerKey.isNullOrEmpty()

        val (eyebrow, eyeColor) = when {
            isBanPhase -> tx("Bester Ban", "Best ban") to cRed
            activeTeam == TeamColor.RED -> tx("Gegner am Zug", "Enemy turn") to cRed
            snap!!.myBlueSlot != null && !snap.isMyOwnPickTurn -> tx("Mate am Zug", "Teammate's turn") to cBlue
            eval.poolMissed -> poolMissedText(eval) to cYellow
            else -> tx("Du bist dran", "Your turn") + (eval.pool?.let { " · " + poolTag(it) } ?: "") to cGreen
        }
        drawAlternatives(canvas, area, hero, snap, isBanPhase, bans, picks, teamBefore, activeTeam)
        drawMoving()

        val topKey = if (isBanPhase) bans.first().key else top!!.key
        val topName = if (isBanPhase) bans.first().displayName else top!!.displayName
        val id = topKey
        motion.owner = id.hashCode()
        // A suggestion from the list: its row moves up and grows into the big card.
        val g = motion.glide("$id card", floatArrayOf(hero.left, hero.top, hero.right, hero.bottom))
        val panel = if (motion.onTheWay("$id card")) RectF(g[0], g[1], g[2], g[3]) else null
        // What the row did not have comes up together with it.
        val below = if (panel != null) panel.top - hero.top else 0f
        if (panel != null) {
            card(canvas, panel, 0f, cBg, Color.TRANSPARENT)
            canvas.save()
            // A little more at the top: the head of the figure reaches over the edge.
            canvas.clipRect(panel.left, panel.top - u(6f), panel.right, panel.bottom)
            canvas.translate(0f, panel.top - hero.top)
        }
        val replies = if (isBanPhase) emptyList() else top!!.replies
        // A counter that is still free: against this very pick (last pick), else against a pick already made.
        val counter = if (isBanPhase) null else eval.openCounter(top!!, snap!!)
        val hasFooter = replies.isNotEmpty() || counter != null
        val footerTop = if (hasFooter) hero.bottom - u(46f) else hero.bottom

        var textX: Float
        if (state.settings.overlayFigures) {
            // Figures stand on the lower edge like on the draft stage.
            val figureW = u(if (hasPartner) 88f else 122f)
            val stage = RectF(hero.left + u(4f), hero.top - u(5f), hero.left + u(4f) + figureW, footerTop)
            drawFigure(canvas, topKey, topName, stage)
            textX = stage.right + u(8f)
            if (hasPartner) {
                stage.offset(figureW - u(12f), 0f)
                drawFigure(canvas, top!!.partnerKey!!, top.partnerName ?: "?", stage)
                textX = stage.right + u(6f)
            }
        } else {
            val size = u(if (hasPartner) 72f else if (hero.height() > u(180f)) 112f else 88f)
            val iconTop = if (hasFooter) hero.top + (footerTop - hero.top - size) / 2f else hero.top + u(18f)
            val icon = RectF(hero.left + u(8f), iconTop, hero.left + u(8f) + size, iconTop + size)
            movePortrait(canvas, "$id picture", topKey, topName, icon, u(18f), below)
            textX = icon.right + u(14f)
            if (hasPartner) {
                val second = RectF(icon.right + u(6f), icon.top, icon.right + u(6f) + size, icon.bottom)
                movePortrait(canvas, "$id second", top!!.partnerKey!!, top.partnerName ?: "?", second, u(18f), below)
                textX = second.right + u(12f)
            }
        }
        val right = hero.right - u(14f)

        // Number first: names and texts get the room it leaves.
        var numberLeft = right
        if (!isBanPhase) {
            val gain = formatPoints(top!!.shownChance - teamBefore)
            textPaint.textAlign = Paint.Align.RIGHT
            textPaint.color = if (gain.startsWith("\u2212")) cRed else if (gain.startsWith("+")) cGreen else cWhite
            textPaint.textSize = u(52f)
            moveText(canvas, "$id number", gain, right, hero.top + u(50f), below)
            numberLeft = right - textPaint.measureText(gain) - u(10f)
        }

        textPaint.textAlign = Paint.Align.LEFT
        textPaint.color = eyeColor
        fitTextSize(eyebrow, numberLeft - textX, u(17f), u(12f))
        say(canvas, ellipsize(eyebrow, numberLeft - textX), textX, hero.top + u(27f), textPaint)

        textPaint.color = cWhite
        val room = right - textX
        val named = state.settings.overlayNames
        var y: Float
        if (!named) y = hero.top + u(80f)
        else if (hasPartner) {
            val names = listOf(topName, "+ ${top!!.partnerName}")
            fitTextSize(names.maxByOrNull { textPaint.measureText(it) }!!, room, u(23f), u(15f))
            moveText(canvas, "$id name", ellipsize(names[0], room), textX, hero.top + u(78f), below)
            moveText(canvas, "$id name2", ellipsize(names[1], room), textX, hero.top + u(102f), below)
            y = hero.top + u(122f)
        } else {
            fitTextSize(topName, room, u(36f), u(19f))
            moveText(canvas, "$id name", ellipsize(topName, room), textX, hero.top + u(86f), below)
            y = hero.top + u(108f)
        }

        // Up to two reasons, one per line.
        val reasons = if (isBanPhase) bans.first().reason.split(" · ") else top!!.reasons
        textPaint.color = cLightMuted
        for (line in reasons.filter { it.isNotEmpty() }.take(2)) {
            if (y > footerTop - u(6f)) break
            fitTextSize(line, room, u(if (named) 17f else 20f), u(14f))
            say(canvas, ellipsize(line, room), textX, y, textPaint)
            y += u(if (named) 20f else 25f)
        }
        if (hasFooter) drawHeroFooter(canvas, RectF(hero.left, footerTop, hero.right, hero.bottom), replies, activeTeam, counter)
        if (panel != null) canvas.restore()
        motion.owner = 0
        drawMoving()
    }

    /** Texts and portraits of the suggestions, drawn after the surfaces they lie on: one that moves up passes above the list. */
    private val moving = ArrayList<() -> Unit>()

    private fun drawMoving() {
        moving.forEach { it() }
        moving.clear()
    }

    /** [below]: how much further down it starts if it was not there before. */
    private fun moveText(canvas: Canvas, id: String, text: String, x: Float, y: Float, below: Float = 0f) {
        val g = motion.glide(id, floatArrayOf(x, y, textPaint.textSize), floatArrayOf(x, y + below, textPaint.textSize))
        val p = Paint(textPaint).apply { textSize = g[2] }
        moving.add { motion.part = id; say(canvas, text, g[0], g[1], p); motion.part = null }
    }

    private fun movePortrait(canvas: Canvas, id: String, key: String, name: String, r: RectF, radius: Float, below: Float = 0f) {
        val g = motion.glide(id, floatArrayOf(r.left, r.top, r.right, r.bottom, radius), floatArrayOf(r.left, r.top + below, r.right, r.bottom + below, radius))
        moving.add { motion.part = id; drawRoundedBitmap(canvas, portrait(key), RectF(g[0], g[1], g[2], g[3]), g[4], cSurface, name.take(2)); motion.part = null }
    }

    /** #2 – #4 in one list. */
    private fun drawAlternatives(
        canvas: Canvas, area: RectF, hero: RectF, snap: com.slesdrafts.slengine.model.DraftSnapshot?, isBanPhase: Boolean,
        bans: List<com.slesdrafts.slengine.model.BanRecommendation>, picks: List<com.slesdrafts.slengine.model.PickRecommendation>, teamBefore: Double, activeTeam: TeamColor?,
    ) {
        val list = RectF(area.left, hero.bottom + u(8f), area.right, area.bottom)
        class Alt(val key: String, val name: String, val partnerKey: String?, val partnerName: String?, val value: String, val valueColor: Int, val reason: String, val replies: List<String>)
        val altCount = if (list.height() < u(150f)) 2 else 3
        val alts: List<Alt> = if (isBanPhase) {
            bans.drop(1).take(altCount).map { Alt(it.key, it.displayName, null, null, "", cRed, it.reason.takeIf { r -> r != bans.first().reason } ?: "", emptyList()) }
        } else {
            picks.drop(1).take(altCount).map {
                val v = com.slesdrafts.slengine.model.pointsOf(it, teamBefore)
                val g = formatPoints(v)
                val col = if (v <= -0.03) cRed else cWhite
                Alt(it.key, it.displayName, if (snap!!.isDoublePickTurn) it.partnerKey else null, it.partnerName, g, col, it.reasons.firstOrNull() ?: "", it.replies)
            }
        }
        if (alts.isEmpty() || list.height() < u(80f)) return
        hairline(canvas, list.left + u(8f), list.right - u(8f), list.top)
        val rowH = list.height() / alts.size
        // One brawler, one identity: alone or with a partner it is the same suggestion that stays or moves.
        val taken = hashSetOf(if (isBanPhase) bans.first().key else picks.first().key)
        for ((i, alt) in alts.withIndex()) {
            val row = RectF(list.left, list.top + i * rowH, list.right, list.top + (i + 1) * rowH)
            if (i > 0) hairline(canvas, row.left + u(14f), row.right - u(14f), row.top)
            val id = if (taken.add(alt.key)) alt.key else "${alt.key}+${alt.partnerKey}"
            motion.glide("$id card", floatArrayOf(row.left, row.top, row.right, row.bottom))
            textPaint.textAlign = Paint.Align.CENTER
            textPaint.color = cSubtle
            textPaint.textSize = u(15f)
            say(canvas, "${i + 2}", row.left + u(18f), row.centerY() + u(5.5f), textPaint)

            var end = row.right - u(14f)
            if (alt.value.isNotEmpty()) {
                textPaint.textAlign = Paint.Align.RIGHT
                textPaint.color = alt.valueColor
                textPaint.textSize = u(21f)
                moveText(canvas, "$id number", alt.value, end, row.centerY() + u(7.5f))
                end -= max(u(52f), textPaint.measureText(alt.value)) + u(10f)
            }
            // What the other team answers.
            for (k in alt.replies.take(if (alt.partnerKey != null) 1 else 2).reversed()) {
                val d = u(26f)
                drawRound(canvas, k, end - d / 2f, row.centerY(), d / 2f, otherColor(activeTeam))
                end -= d + u(4f)
            }

            val s = min(u(42f), rowH - u(12f))
            val p1 = RectF(row.left + u(33f), row.centerY() - s / 2f, row.left + u(33f) + s, row.centerY() + s / 2f)
            movePortrait(canvas, "$id picture", alt.key, alt.name, p1, u(11f))
            var nameX = p1.right + u(10f)
            if (alt.partnerKey != null) {
                val p2 = RectF(p1.right - u(6f), p1.top, p1.right - u(6f) + s, p1.bottom)
                if (!motion.onTheWay("$id card")) moving.add {
                    fillPaint.color = cBg
                    canvas.drawRoundRect(RectF(p2.left - u(2.5f), p2.top - u(2.5f), p2.right + u(2.5f), p2.bottom + u(2.5f)), u(13f), u(13f), fillPaint)
                }
                movePortrait(canvas, "$id second", alt.partnerKey, alt.partnerName ?: "?", p2, u(11f))
                nameX = p2.right + u(10f)
            }
            val nameW = end - u(4f) - nameX
            textPaint.textAlign = Paint.Align.LEFT
            // A pair is written on two lines, a single pick with its reason below.
            val second = if (alt.partnerKey != null) "+ ${alt.partnerName}" else alt.reason
            if (!state.settings.overlayNames) {
                if (alt.reason.isEmpty()) continue
                textPaint.color = cLightMuted
                fitTextSize(alt.reason, nameW, u(16.5f), u(13f))
                say(canvas, fitReason(alt.reason, nameW), nameX, row.centerY() + u(6f), textPaint)
                continue
            }
            val twoLines = second.isNotEmpty() && rowH > u(46f)
            textPaint.color = cWhite
            fitTextSize(alt.name, nameW, u(if (alt.partnerKey != null) 17f else 19f), u(14f))
            moveText(canvas, "$id name", ellipsize(alt.name, nameW), nameX, if (twoLines) row.centerY() - u(2f) else row.centerY() + u(6.5f))
            if (twoLines) {
                if (alt.partnerKey == null) textPaint.color = cLightMuted
                fitTextSize(second, nameW, u(if (alt.partnerKey != null) 17f else 15.5f), u(13f))
                say(canvas, fitReason(second, nameW), nameX, row.centerY() + u(17f), textPaint)
            }
        }
    }

    private fun otherColor(team: TeamColor?) = if (team == TeamColor.RED) cBlue else cRed

    private fun hairline(canvas: Canvas, x0: Float, x1: Float, y: Float) {
        strokePaint.color = cHairline
        strokePaint.strokeWidth = dp(0.8f)
        canvas.drawLine(x0, y, x1, y, strokePaint)
    }

    /** Small round portrait with a ring. */
    private fun drawRound(canvas: Canvas, key: String, cx: Float, cy: Float, radius: Float, ring: Int) {
        val k = BrawlerCatalog.canonicalKey(key)
        drawRoundedBitmap(canvas, portrait(k), RectF(cx - radius, cy - radius, cx + radius, cy + radius), radius, cSurface, k.take(2))
        strokePaint.color = ring
        strokePaint.strokeWidth = dp(1.1f)
        canvas.drawCircle(cx, cy, radius, strokePaint)
    }

    /** Full-body figure at the bottom of [r], all brawlers in the same scale; the portrait until it is loaded. */
    private fun drawFigure(canvas: Canvas, key: String, name: String, r: RectF) {
        val k = BrawlerCatalog.canonicalKey(key)
        val bmp = bitmapCache.get("f:$k")
        val f = com.slesdrafts.slengine.model.FigureCatalog.of(k)
        if (bmp == null || f == null) {
            val s = min(r.width() - u(16f), r.height() - u(20f))
            val box = RectF(r.centerX() - s / 2f, r.centerY() - s / 2f, r.centerX() + s / 2f, r.centerY() + s / 2f)
            drawRoundedBitmap(canvas, portrait(k), box, u(16f), cSurface, name.take(2))
            return
        }
        motion.figure(Triple(bmp, f, if (state.settings.overlayMix || state.settings.overlayColors) iconColor(k) else null), r.centerX(), r.bottom, dp(1f)) { (b, f, color), a ->
            if (color != null && state.settings.overlayMix) return@figure drawMix(canvas, b, f, color, RectF(r.left, r.top, r.right, r.bottom - u(8f)), a, fillPaint, imgPaint)
            if (color != null) {
                fillPaint.color = color
                fillPaint.alpha = (a * 255).toInt()
                canvas.drawRoundRect(RectF(r.left + u(2f), r.top + u(2f), r.right - u(2f), r.bottom - u(4f)), u(14f), u(14f), fillPaint)
                fillPaint.alpha = 255
            }
            val scale = minOf(r.height() / 610f, r.height() / f.height, r.width() * 1.12f / f.width)
            val w = f.width * scale
            val h = f.height * scale
            imgPaint.alpha = (a * 255).toInt()
            canvas.drawBitmap(b, null, RectF(r.centerX() - w / 2f, r.bottom - h, r.centerX() + w / 2f, r.bottom), imgPaint)
            imgPaint.alpha = 255
        }
    }

    /** Only the picture of the best pick, for choosing between flat, mix and 3D. */
    internal fun drawSample(canvas: Canvas, r: RectF) {
        val best = state.evaluation?.picks?.firstOrNull() ?: return
        if (state.settings.overlayFigures) return drawFigure(canvas, best.key, best.displayName, RectF(r.left, r.top + r.height() * .04f, r.right, r.bottom - if (state.settings.overlayMix) r.height() * .06f else 0f))
        val s = min(r.width(), r.height()) * .72f
        drawRoundedBitmap(canvas, portrait(BrawlerCatalog.canonicalKey(best.key)), RectF(r.centerX() - s / 2, r.centerY() - s / 2, r.centerX() + s / 2, r.centerY() + s / 2), s * .2f, cSurface, best.displayName.take(2))
    }

    /** Below the pick: what the other team most likely takes next, and the strongest counter that is still free. */
    private fun drawHeroFooter(canvas: Canvas, r: RectF, replies: List<String>, activeTeam: TeamColor?, counter: com.slesdrafts.slengine.model.DangerWarning?) {
        val cy = r.centerY()
        val base = cy + u(5.5f)
        val d = u(29f)
        val gap = u(7f)
        val size = u(15f)
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.textSize = size

        val next = if (activeTeam == TeamColor.RED) tx("Ihr danach", "You next") else tx("Gegner danach", "Enemy next")
        val word = tx("kontert", "counters")
        val cost = counter?.let { formatPoints(-abs(it.costPoints) / 100.0) } ?: ""
        val left = r.left + u(8f)
        val right = r.right - u(14f)
        val nextW = if (replies.isEmpty()) 0f else textPaint.measureText(next) + gap + replies.size * (d + u(4f))
        fun counterW(withWord: Boolean) = if (counter == null) 0f else d + gap + (if (withWord) textPaint.measureText(word) else u(9f)) + gap +
            (if (counter.ownKey != null) d + gap else 0f) + textPaint.measureText(cost)
        val both = replies.isNotEmpty() && counter != null
        // Measured before anything is drawn: a portrait that is still loading writes its initials and changes the text size.
        val withWord = nextW + counterW(true) + (if (both) u(20f) else 0f) <= right - left
        val counterLeft = right - counterW(withWord)
        val wordW = textPaint.measureText(word)

        if (replies.isNotEmpty()) {
            textPaint.color = cLightMuted
            say(canvas, next, left, base, textPaint)
            var x = left + textPaint.measureText(next) + gap
            for (k in replies) {
                drawRound(canvas, k, x + d / 2f, cy, d / 2f, otherColor(activeTeam))
                x += d + u(4f)
            }
            // Alone in the line: with the names.
            if (counter == null && state.settings.overlayNames) {
                textPaint.textAlign = Paint.Align.LEFT
                textPaint.color = cWhite
                textPaint.textSize = size
                say(canvas, ellipsize(replies.joinToString(" + ") { BrawlerCatalog.displayName(it) }, right - x - u(3f)), x + u(3f), base, textPaint)
            }
        }
        if (counter != null) {
            var x = if (both) counterLeft else left
            if (both) {
                strokePaint.color = cHairline
                strokePaint.strokeWidth = dp(0.8f)
                canvas.drawLine(x - u(10f), cy - u(11f), x - u(10f), cy + u(11f), strokePaint)
            }
            drawRound(canvas, counter.counterKey, x + d / 2f, cy, d / 2f, otherColor(activeTeam))
            x += d + gap
            textPaint.textAlign = Paint.Align.LEFT
            textPaint.textSize = size
            textPaint.color = cLightMuted
            if (withWord) {
                say(canvas, word, x, base, textPaint)
                x += wordW + gap
            } else {
                strokePaint.color = cLightMuted
                strokePaint.strokeWidth = dp(1.3f)
                strokePaint.strokeCap = Paint.Cap.ROUND
                canvas.drawLine(x + u(2f), cy - u(4.5f), x + u(6.5f), cy, strokePaint)
                canvas.drawLine(x + u(6.5f), cy, x + u(2f), cy + u(4.5f), strokePaint)
                strokePaint.strokeCap = Paint.Cap.BUTT
                x += u(9f) + gap
            }
            counter.ownKey?.let {
                drawRound(canvas, it, x + d / 2f, cy, d / 2f, if (activeTeam == TeamColor.RED) cRed else cBlue)
                x += d + gap
            }
            textPaint.textAlign = Paint.Align.LEFT
            textPaint.textSize = size
            textPaint.color = cRed
            say(canvas, cost, x, base, textPaint)
        }
    }

    /** Whole reasons only ("gegen Najia" instead of "gegen Najia · typis…"); cut only if even the first is too long. */
    private fun fitReason(text: String, maxW: Float): String {
        val parts = text.split(" · ")
        for (n in parts.size downTo 1) parts.take(n).joinToString(" · ").let { if (textPaint.measureText(it) <= maxW) return it }
        return ellipsize(parts[0], maxW)
    }

    /** iOS `drawFittedNumber`: shrink until it fits instead of cutting "+29,4" off. */
    private fun fitTextSize(text: String, maxW: Float, maxSize: Float, minSize: Float) {
        var size = maxSize
        textPaint.textSize = size
        while (size > minSize && textPaint.measureText(text) > maxW) {
            size -= dp(0.5f)
            textPaint.textSize = size
        }
    }

    /** iOS `activeChoiceRating` + `computeHoverPreGrade` (`lvVorNote`): grade and points of the brawler that is only selected so far. */
    private fun choiceRating(): Pair<com.slesdrafts.slengine.model.PickGrade, Double>? {
        val snap = state.snapshot ?: return null
        val eval = state.evaluation ?: return null
        if (snap.phase != DraftPhase.PICK || eval.mapKey != snap.mapKey || eval.activeTeam != snap.currentTurnTeam) return null
        val picks = eval.picks
        val teamBefore = if (eval.activeTeam == TeamColor.RED) 1.0 - eval.blueWinChance else eval.blueWinChance
        val isRed = eval.activeTeam == TeamColor.RED
        val hovered = (if (isRed) snap.hoveringRed else snap.hoveringBlue) ?: return null
        val best = picks.firstOrNull() ?: return null
        val canon = BrawlerCatalog.canonicalKey(hovered)
        val second = picks.getOrNull(1)?.winChance ?: best.winChance
        val lead = (best.winChance - second).coerceAtLeast(0.0)
        val idx = picks.indexOfFirst { BrawlerCatalog.canonicalKey(it.key) == canon || (it.partnerKey != null && BrawlerCatalog.canonicalKey(it.partnerKey) == canon) }
        val grade: com.slesdrafts.slengine.model.PickGrade
        val delta: Double
        if (idx >= 0) {
            val rec = picks[idx]
            val loss = (best.winChance - rec.winChance).coerceAtLeast(0.0)
            grade = com.slesdrafts.slengine.model.PickGrade.classify(loss, lead, idx + 1, !isRed && canon in state.comfortKeys)
            delta = com.slesdrafts.slengine.model.pointsOf(rec, teamBefore)
        } else if (picks.size >= 12) {
            val estLoss = max(0.06, best.winChance - picks.last().winChance + 0.02)
            grade = com.slesdrafts.slengine.model.PickGrade.classify(estLoss, lead, 25, !isRed && canon in state.comfortKeys)
            delta = com.slesdrafts.slengine.model.pointsOf(best, teamBefore) - estLoss // not in the list: estimated, in the same unit
        } else return null
        return grade to delta
    }

    /** Klar glyphs (iOS `drawGlyph`): no emoji fonts. */
    private fun drawCheck(canvas: Canvas, r: RectF, color: Int) {
        strokePaint.color = color
        strokePaint.strokeWidth = r.width() * 0.14f
        strokePaint.strokeCap = Paint.Cap.ROUND
        val p = Path().apply {
            moveTo(r.left + r.width() * 0.18f, r.top + r.height() * 0.52f)
            lineTo(r.left + r.width() * 0.42f, r.top + r.height() * 0.76f)
            lineTo(r.left + r.width() * 0.84f, r.top + r.height() * 0.28f)
        }
        canvas.drawPath(p, strokePaint)
        strokePaint.strokeCap = Paint.Cap.BUTT
    }

    /** iOS d92625d `drawFinishedDraftEndscreen`: set chance, verdict, Elo per result, "Erwartet ±X"; card as tall as its content. */
    private fun drawFinishedSummaryPanel(
        canvas: Canvas,
        rect: RectF,
        eval: com.slesdrafts.slengine.model.SlengineEvaluation?
    ) {
        val eng = state.settings.english
        val setBlue = eval?.bo3BlueSetPercent ?: 50
        val setRed = 100 - setBlue
        val probs = eval?.bo3Probs ?: listOf(25, 25, 25, 25)
        val labels = listOf("2:0", "2:1", "1:2", "0:2")
        val elo = state.eloEstimate
        val stakes = elo?.stakes?.takeIf { it.size == 4 }
        val expElo = if (elo != null && eval != null) elo.expectedElo(eval.blueWinChance) else null

        val padX = u(14f)
        val box = RectF(rect)
        val innerW = box.width() - padX * 2f
        val top = box.top + u(14f)

        textPaint.textSize = u(16f)
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.color = cBlue
        say(canvas, if (eng) L("BLUE") else "BLAU", box.left + padX, top + u(11f), textPaint)
        textPaint.textAlign = Paint.Align.RIGHT
        textPaint.color = cRed
        say(canvas, if (eng) L("RED") else "ROT", box.right - padX, top + u(11f), textPaint)

        textPaint.textSize = u(32f)
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.color = cBlue
        say(canvas, "$setBlue%", box.left + padX, top + u(46f), textPaint)
        textPaint.textAlign = Paint.Align.RIGHT
        textPaint.color = cRed
        say(canvas, "$setRed%", box.right - padX, top + u(46f), textPaint)
        textPaint.textAlign = Paint.Align.CENTER
        textPaint.color = cMuted
        fitTextSize(if (eng) L("SET CHANCE") else "SATZ-CHANCE", innerW - u(150f), u(15f), u(11f))
        say(canvas, if (eng) L("SET CHANCE") else "SATZ-CHANCE", box.centerX(), top + u(40f), textPaint)

        val barY = top + u(58f)
        val splitW = max(u(10f), innerW * setBlue / 100f)
        fillPaint.color = cBlue
        canvas.drawRoundRect(RectF(box.left + padX, barY, box.left + padX + splitW - u(1.5f), barY + u(6f)), u(3f), u(3f), fillPaint)
        fillPaint.color = cRed
        canvas.drawRoundRect(RectF(box.left + padX + splitW + u(1.5f), barY, box.right - padX, barY + u(6f)), u(3f), u(3f), fillPaint)

        val best = probs.indices.maxByOrNull { probs[it] } ?: 0
        val prefix = when {
            setBlue >= 60 -> if (eng) L("Clearly ahead · most likely ") else "Klar vorn · am ehesten "
            setBlue >= 54 -> if (eng) L("Slightly ahead · most likely ") else "Leicht vorn · am ehesten "
            setBlue > 46 -> if (eng) L("Even · most likely ") else "Ausgeglichen · am ehesten "
            setBlue > 40 -> if (eng) L("Slightly behind · most likely ") else "Leicht hinten · am ehesten "
            else -> if (eng) L("Clearly behind · most likely ") else "Klar hinten · am ehesten "
        }
        textPaint.color = Color.argb(235, 250, 250, 250)
        fitTextSize(prefix + labels[best].replace(":", " : "), innerW, u(17f), u(12f))
        say(canvas, prefix + labels[best].replace(":", " : "), box.centerX(), barY + u(27f), textPaint)

        var y = barY + u(45f)
        fun signed(v: Int) = if (v > 0) "+$v" else if (v < 0) "\u2212${-v}" else "\u00B10"
        // Four outcomes as bars like the website, Elo per outcome below.
        val bottom = box.bottom - u(14f) - (if (expElo != null) u(26f) else 0f)
        val labelY = bottom - (if (stakes != null) u(18f) else 0f)
        val barBottom = labelY - u(18f)
        val barMax = barBottom - y - u(16f)
        if (barMax > u(14f)) {
            val gapX = u(10f)
            val bw = (innerW - gapX * 3f) / 4f
            val cols = intArrayOf(cBlue, Color.parseColor("#FF3A5F96"), Color.parseColor("#FF96404E"), cRed)
            for (i in 0..3) {
                val x = box.left + padX + i * (bw + gapX)
                val h = max(u(4f), barMax * probs[i] / max(1, probs.max()))
                fillPaint.color = cols[i]
                canvas.drawRoundRect(RectF(x, barBottom - max(u(4f), h * motion.rise("outcomes", i)), x + bw, barBottom), u(6f), u(6f), fillPaint)
                textPaint.color = cWhite
                textPaint.textSize = u(16f)
                say(canvas, "${probs[i]} %", x + bw / 2f, barBottom - h - u(5f), textPaint)
                textPaint.color = if (i == best) cWhite else cLightMuted
                say(canvas, labels[i], x + bw / 2f, labelY - u(2f), textPaint)
                if (stakes != null) {
                    textPaint.color = if (stakes[i] >= 0) cGreen else cRed
                    say(canvas, signed(stakes[i]), x + bw / 2f, bottom - u(2f), textPaint)
                }
            }
        }
        y = bottom + u(4f)
        if (expElo != null) {
            textPaint.color = if (expElo >= 0) cGreen else cRed
            textPaint.textSize = u(17f)
            say(canvas, (if (eng) L("Expected ") else "Erwartet ") + signed(expElo), box.centerX(), y + u(17f), textPaint)
        }
    }

    private fun drawTeamRow(
        canvas: Canvas,
        rect: RectF,
        accent: Int,
        isFirstPick: Boolean,
        isActiveTurn: Boolean,
        isBanPhase: Boolean,
        picks: List<String>,
        hovering: String?,
        bans: List<String>,
        mySlotIdx: Int?,
        historyByKey: Map<String, PickHistoryEntry>
    ) {
        val eng = state.settings.english
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.color = accent
        textPaint.textSize = dp(11f)
        val labelY = rect.top + dp(13f)
        val teamLabel = if (accent == cBlue) (if (eng) L("BLUE") else "BLAU") else (if (eng) L("RED") else "ROT")
        // Longer words in other languages get smaller instead of touching the bans.
        fitTextSize(teamLabel, dp(62f), dp(11f), dp(8f))
        say(canvas, teamLabel, rect.left, labelY, textPaint)
        val labelW = textPaint.measureText(teamLabel)
        if (isFirstPick) {
            textPaint.color = cMuted
            textPaint.textSize = dp(9f)
            say(canvas, "FP", rect.left + labelW + dp(5f), labelY, textPaint)
        }

        val contentLeft = rect.left
        val headH = dp(21f)
        if (isBanPhase) {
            // Big bans during Ban Phase!
            val banSize = min(dp(56f), min(rect.height() - headH - dp(4f), rect.width() / 3f - dp(6f)))
            val by = rect.top + headH + dp(2f)
            for (i in 0 until 3) {
                val bx = contentLeft + i * (banSize + dp(6f))
                val r = RectF(bx, by, bx + banSize, by + banSize)
                if (i < bans.size) {
                    val k = BrawlerCatalog.canonicalKey(bans[i])
                    drawRoundedBitmap(canvas, portrait(k), r, dp(10f), cBg, k.take(2))
                    drawBanBadge(canvas, r.right - banSize * 0.2f, r.bottom - banSize * 0.2f, banSize * 0.2f)
                } else {
                    fillPaint.color = cBg
                    canvas.drawRoundRect(r, dp(10f), dp(10f), fillPaint)
                    strokePaint.color = cHairline
                    strokePaint.strokeWidth = dp(1f)
                    canvas.drawRoundRect(r, dp(10f), dp(10f), strokePaint)
                }
            }
            return
        }

        // Three picks, the small bans above them on the right
        val gap = dp(6f)
        val pickSize = min(dp(58f), min(rect.height() - headH - dp(11f), (rect.width() - gap * 2f) / 3f))
        val py = rect.top + headH + dp(1f)

        for (i in 0 until 3) {
            val px = contentLeft + i * (pickSize + gap)
            val sRect = RectF(px, py, px + pickSize, py + pickSize)
            val isMy = mySlotIdx == i

            if (i < picks.size) {
                val k = BrawlerCatalog.canonicalKey(picks[i])
                drawRoundedBitmap(canvas, portrait(k), sRect, dp(10f), cBg, k.take(2), own = isMy)
                if (isMy) {
                    drawTinyBadge(canvas, sRect.left + dp(2f), sRect.top + dp(2f), if (eng) L("YOU") else "DU", cWhite, Color.BLACK)
                }
                // Chess-grade pill straddling bottom edge!
                val entry = historyByKey[k]
                if (entry != null) {
                    drawGradePill(canvas, sRect, entry.grade, entry.shownPoints / 100.0)
                    // A weak pick: the brawler that would have been best, in the corner.
                    entry.betterKey?.let { better ->
                        val br = pickSize * 0.21f
                        val cx = sRect.right - br * 0.85f
                        val cyB = sRect.top + br * 0.55f
                        fillPaint.color = cBg
                        canvas.drawCircle(cx, cyB, br + dp(2f), fillPaint)
                        drawRound(canvas, better, cx, cyB, br, cGreen)
                    }
                }
            } else if (i == picks.size && !hovering.isNullOrEmpty()) {
                val k = BrawlerCatalog.canonicalKey(hovering)
                drawRoundedBitmap(canvas, portrait(k), sRect, dp(10f), cBg, k.take(2))
                // Only selected so far: dashed frame, already with its rating.
                strokePaint.color = cWhite
                strokePaint.strokeWidth = dp(1.5f)
                strokePaint.pathEffect = android.graphics.DashPathEffect(floatArrayOf(dp(5f), dp(3f)), 0f)
                canvas.drawRoundRect(sRect, dp(10f), dp(10f), strokePaint)
                strokePaint.pathEffect = null
                if (isMy) drawTinyBadge(canvas, sRect.left + dp(2f), sRect.top + dp(2f), if (eng) L("YOU") else "DU", cWhite, Color.BLACK)
                if (isActiveTurn) choiceRating()?.let { (grade, delta) -> drawGradePill(canvas, sRect, grade, delta) }
            } else {
                fillPaint.color = cBg
                canvas.drawRoundRect(sRect, dp(10f), dp(10f), fillPaint)
                val open = isActiveTurn && i < picks.size + (if (state.snapshot?.isDoublePickTurn == true) 2 else 1)
                strokePaint.color = if (open) cWhite else cHairline
                strokePaint.strokeWidth = dp(if (open) 1.5f else 0.8f)
                canvas.drawRoundRect(sRect, dp(10f), dp(10f), strokePaint)
                if (isMy) {
                    drawTinyBadge(canvas, sRect.left + dp(2f), sRect.top + dp(2f), if (eng) L("YOU") else "DU", cWhite, Color.BLACK)
                }
                textPaint.textAlign = Paint.Align.CENTER
                textPaint.color = if (open) cWhite else cSubtle
                textPaint.textSize = dp(if (open) 18f else 13f)
                say(canvas, pickNumber(accent == cBlue, i), sRect.centerX(), sRect.centerY() + textPaint.textSize * 0.36f + (if (isMy) dp(4f) else 0f), textPaint)
            }
        }

        val miniS = dp(19f)
        val banX = rect.right - miniS * 3f - dp(6f)
        for (i in 0 until 3) {
            val br = RectF(banX + i * (miniS + dp(3f)), rect.top, banX + i * (miniS + dp(3f)) + miniS, rect.top + miniS)
            if (i < bans.size) {
                val k = BrawlerCatalog.canonicalKey(bans[i])
                drawRoundedBitmap(canvas, portrait(k), br, dp(5f), cBg, k.take(2))
                // Ban badge in the corner like the game (the old stroke across the face hid the brawler).
                drawBanBadge(canvas, br.right - miniS * 0.22f, br.bottom - miniS * 0.22f, miniS * 0.24f)
            } else {
                fillPaint.color = cBg
                canvas.drawRoundRect(br, dp(5f), dp(5f), fillPaint)
                strokePaint.color = cHairline
                strokePaint.strokeWidth = dp(0.8f)
                canvas.drawRoundRect(br, dp(5f), dp(5f), strokePaint)
            }
        }
    }

    /** "Just picked": figure, name, rating and, after a weak pick, what would have been better. Fades in and out. */
    private fun drawPickMessage(canvas: Canvas, r: RectF, h: PickHistoryEntry) {
        val layer = canvas.saveLayerAlpha(r.left - dp(1f), r.top - dp(1f), r.right + dp(1f), r.bottom + dp(1f), keepFading())
        val eng = state.settings.english
        card(canvas, r, 0f, cBg, Color.TRANSPARENT)
        val name = BrawlerCatalog.displayName(h.brawlerKey)
        val stage = RectF(r.left, r.top + dp(3f), r.left + dp(70f), r.bottom - dp(1f))
        drawFigure(canvas, h.brawlerKey, name, stage)
        val x = stage.right + dp(6f)
        val room = r.right - dp(10f) - x
        val better = h.betterKey
        var y = r.centerY() - dp(if (better != null) 17f else 4f)
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.color = cWhite
        if (state.settings.overlayNames) {
            fitTextSize(name, room, dp(18f), dp(12f))
            say(canvas, ellipsize(name, room), x, y, textPaint)
            y += dp(18f)
        } else y += dp(8f)
        val ic = dp(12f)
        drawGradeIcon(canvas, h.grade, RectF(x, y - dp(10.5f), x + ic, y + dp(1.5f)))
        val text = h.grade.label(eng) + "  " + formatPoints(h.shownPoints / 100.0)
        textPaint.color = h.grade.colorHex.toInt()
        fitTextSize(text, room - ic - dp(5f), dp(12.5f), dp(9f))
        say(canvas, text, x + ic + dp(5f), y, textPaint)
        if (better != null) {
            y += dp(23f)
            val label = tx("Besser: ", "Better: ").trim()
            textPaint.color = cLightMuted
            textPaint.textSize = dp(11.5f)
            val rad = dp(10f)
            // The green ring says "better" on its own when a long name needs the room.
            val worded = !state.settings.overlayNames || textPaint.measureText(label + BrawlerCatalog.displayName(better)) + rad * 2f + dp(12f) <= room
            if (worded) say(canvas, label, x, y, textPaint)
            val cx = x + (if (worded) textPaint.measureText(label) + dp(5f) else 0f) + rad
            drawRound(canvas, better, cx, y - dp(4f), rad, cGreen)
            if (state.settings.overlayNames) {
            textPaint.textAlign = Paint.Align.LEFT
            textPaint.color = cWhite
            val left = cx + rad + dp(5f)
            val betterName = BrawlerCatalog.displayName(better)
            fitTextSize(betterName, r.right - dp(8f) - left, dp(11.5f), dp(8.5f))
            say(canvas, ellipsize(betterName, r.right - dp(8f) - left), left, y, textPaint)
            }
        }
        canvas.restoreToCount(layer)
    }

    /** Grade and points on the lower edge of a pick. */
    private fun drawGradePill(canvas: Canvas, slot: RectF, grade: com.slesdrafts.slengine.model.PickGrade, delta: Double) {
        val pillW = slot.width() - dp(2f)
        val r = RectF(slot.centerX() - pillW / 2f, slot.bottom - dp(8f), slot.centerX() + pillW / 2f, slot.bottom + dp(9f))
        fillPaint.color = Color.parseColor("#FF232326")
        canvas.drawRoundRect(r, r.height() / 2f, r.height() / 2f, fillPaint)
        val text = formatPoints(delta)
        val ic = dp(10f)
        textPaint.textAlign = Paint.Align.LEFT
        fitTextSize(text, pillW - ic - dp(9f), dp(11f), dp(8f))
        val x0 = r.centerX() - (ic + dp(2.5f) + textPaint.measureText(text)) / 2f
        drawGradeIcon(canvas, grade, RectF(x0, r.centerY() - ic / 2f, x0 + ic, r.centerY() + ic / 2f))
        textPaint.color = cWhite
        say(canvas, text, x0 + ic + dp(2.5f), r.centerY() + textPaint.textSize * 0.36f, textPaint)
    }

    /** Position in the pick order (1–6) of an open slot. */
    private fun pickNumber(blue: Boolean, slot: Int): String {
        val order = state.snapshot?.pickOrder ?: return ""
        val team = if (blue) TeamColor.BLUE else TeamColor.RED
        return order.indices.filter { order[it] == team }.getOrNull(slot)?.let { "${it + 1}" } ?: ""
    }

    /** Same grade icon as the website and the app (12x12 grid). */
    private fun drawGradeIcon(canvas: Canvas, grade: com.slesdrafts.slengine.model.PickGrade, r: RectF) {
        val p = gradePaths.getOrPut(grade) { androidx.core.graphics.PathParser.createPathFromPathData(grade.icon) }
        val paint = if (grade.stroked) strokePaint else fillPaint
        paint.color = grade.colorHex.toInt()
        if (grade.stroked) {
            strokePaint.strokeWidth = 2f
            strokePaint.strokeCap = Paint.Cap.ROUND
        }
        canvas.save()
        canvas.translate(r.left, r.top)
        canvas.scale(r.width() / 12f, r.height() / 12f)
        canvas.drawPath(p, paint)
        canvas.restore()
        strokePaint.strokeCap = Paint.Cap.BUTT
    }

    private val gradePaths = HashMap<com.slesdrafts.slengine.model.PickGrade, Path>()

    /** Red "no" sign (circle + slash) with a dark ring, drawn as vectors. */
    private fun drawBanBadge(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        fillPaint.color = cBg
        canvas.drawCircle(cx, cy, r + dp(1.2f), fillPaint)
        strokePaint.color = cRed
        strokePaint.strokeWidth = max(dp(1.4f), r * 0.32f)
        canvas.drawCircle(cx, cy, r * 0.78f, strokePaint)
        val d = r * 0.55f
        canvas.drawLine(cx - d, cy - d, cx + d, cy + d, strokePaint)
    }

    private fun drawCompactHud(canvas: Canvas, w: Float, h: Float) {
        val topY = drawHeaderBar(canvas, w)
        val pad = dp(8f)
        val eval = state.evaluation
        val cy = topY + dp(4f)
        val pSize = dp(44f)

        val snap = state.snapshot
        val ban = snap?.phase == DraftPhase.BAN
        // Never show a suggestion of the previous turn or map.
        val current = eval != null && snap != null && eval.mapKey == snap.mapKey && (ban || eval.activeTeam == snap.currentTurnTeam)
        val bans = if (current && ban) eval!!.bans else emptyList()
        val picks = if (current && !ban) eval!!.picks else emptyList()
        if (bans.isEmpty() && picks.isEmpty()) {
            val done = snap?.phase == DraftPhase.FINISHED && eval?.bo3BlueSetPercent != null
            textPaint.textAlign = Paint.Align.CENTER
            textPaint.color = if (done) cWhite else cLightMuted
            textPaint.textSize = dp(if (done) 14f else 11f)
            val text = if (done) tx("Satz-Chance", "Set chance") + " ${eval!!.bo3BlueSetPercent}%" else waiting().first
            say(canvas, ellipsize(text, w - pad * 2f), w / 2f, topY + (h - topY) / 2f, textPaint)
            return
        }
        val best = picks.firstOrNull()
        val topKey = best?.key ?: bans.first().key
        val topName = best?.displayName ?: bans.first().displayName
        val p1 = RectF(pad, cy, pad + pSize, cy + pSize)
        drawRoundedBitmap(canvas, portrait(topKey), p1, dp(9f), cSurface, topName.take(2))
        var lx = p1.right + dp(8f)
        if (!best?.partnerKey.isNullOrEmpty()) {
            val p2 = RectF(p1.right + dp(3f), cy, p1.right + dp(3f) + pSize, cy + pSize)
            drawRoundedBitmap(canvas, portrait(best!!.partnerKey!!), p2, dp(9f), cSurface, (best.partnerName ?: "?").take(2))
            lx = p2.right + dp(8f)
        }
        // Alternatives on the right side
        var rx = w - pad
        for ((key, name) in (if (best != null) picks.drop(1).take(3).map { it.key to it.displayName } else bans.drop(1).take(3).map { it.key to it.displayName }).reversed()) {
            val s = dp(34f)
            rx -= s
            drawRoundedBitmap(canvas, portrait(key), RectF(rx, cy + dp(5f), rx + s, cy + dp(5f) + s), dp(8f), cSurface, name.take(2))
            rx -= dp(5f)
        }
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.color = cWhite
        textPaint.textSize = dp(14f)
        val title = if (!best?.partnerName.isNullOrEmpty()) "$topName + ${best!!.partnerName}" else topName
        // Without the name, the number moves to the middle.
        val base = cy + dp(if (state.settings.overlayNames) 37f else 27f)
        if (state.settings.overlayNames) say(canvas, ellipsize(title, rx - lx - dp(4f)), lx, cy + dp(19f), textPaint)
        textPaint.textSize = dp(13f)
        if (best != null) {
            val before = if (eval!!.activeTeam == TeamColor.RED) 1.0 - eval.blueWinChance else eval.blueWinChance
            val g = formatPoints(best.shownChance - before)
            textPaint.color = if (g.startsWith("\u2212")) cRed else cGreen
            say(canvas, g, lx, base, textPaint)
            val gw = textPaint.measureText(g)
            textPaint.color = cLightMuted
            textPaint.textSize = dp(10.5f)
            var nx = lx + gw + dp(8f)
            for (k in best.replies) if (nx + dp(20f) < rx) {
                drawRound(canvas, k, nx + dp(9f), base - dp(5f), dp(9f), otherColor(eval.activeTeam))
                nx += dp(21f)
            }
            textPaint.textAlign = Paint.Align.LEFT
            textPaint.color = cLightMuted
            textPaint.textSize = dp(10.5f)
            if (best.replies.isEmpty() && eval.activeTeam == TeamColor.RED) say(canvas, ellipsize(tx("Gegner", "Enemy"), rx - lx - gw - dp(10f)), lx + gw + dp(6f), base, textPaint)
        } else {
            textPaint.color = cRed
            say(canvas, tx("Bester Ban", "Best ban"), lx, base, textPaint)
        }
    }

    /** Is this rating about the pick of the player? */
    internal fun isOwnPick(h: PickHistoryEntry) = h.team == TeamColor.BLUE && ownPick() == BrawlerCatalog.canonicalKey(h.brawlerKey)
    private fun ownPick(): String? = state.snapshot?.let { d -> d.myBlueSlot?.let(d.bluePicks::getOrNull) }?.let(BrawlerCatalog::canonicalKey)

    private fun drawRoundedBitmap(
        canvas: Canvas,
        bmp: Bitmap?,
        rect: RectF,
        radius: Float,
        fallbackBg: Int,
        initials: String,
        own: Boolean = false
    ) {
        if (bmp != null && !bmp.isRecycled) {
            canvas.save()
            clipPath.reset()
            clipPath.addRoundRect(rect, radius, radius, Path.Direction.CW)
            canvas.clipPath(clipPath)
            motion.portrait(canvas, bmp, HudMotion.Place(RectF(rect), radius, own = own), dp(1f))
            canvas.restore()
        } else {
            fillPaint.color = fallbackBg
            canvas.drawRoundRect(rect, radius, radius, fillPaint)
            textPaint.textAlign = Paint.Align.CENTER
            textPaint.color = cMuted
            textPaint.textSize = rect.height() * 0.34f
            say(canvas, initials.uppercase(), rect.centerX(), rect.centerY() + textPaint.textSize * 0.35f, textPaint)
        }
    }

    private fun say(canvas: Canvas, text: String, x: Float, y: Float, paint: Paint) = motion.text(canvas, text, x, y, paint, dp(1f))

    private fun drawTinyBadge(canvas: Canvas, x: Float, y: Float, text: String, bg: Int, fg: Int) {
        val r = RectF(x, y, x + dp(22f), y + dp(14f))
        fillPaint.color = bg
        canvas.drawRoundRect(r, dp(6f), dp(6f), fillPaint)
        textPaint.textAlign = Paint.Align.CENTER
        textPaint.color = fg
        fitTextSize(text, dp(19f), dp(9.5f), dp(6.5f))
        say(canvas, text, r.centerX(), r.centerY() + textPaint.textSize * 0.36f, textPaint)
    }

    private fun ellipsize(text: String, maxWidth: Float): String {
        if (maxWidth <= 0f) return ""
        if (textPaint.measureText(text) <= maxWidth) return text
        var end = text.length
        while (end > 1 && textPaint.measureText(text.substring(0, end) + "…") > maxWidth) {
            end--
        }
        return text.substring(0, end) + "…"
    }

    companion object {
        /** How long the message about a new pick stays. */
        private const val FRESH_MS = 3_200L
        const val STASH_W_DP = 22f
        const val STASH_H_DP = 64f
        const val MIN_SCALE = OverlayStyle.MIN_SCALE
        const val MAX_SCALE = OverlayStyle.MAX_SCALE
    }
}

/** Pictures of the window and its previews (main thread), kept once for all of them. */
internal object Pictures {
    val cache = object : LruCache<String, Bitmap>(24 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = max(1, value.allocationByteCount / 1024)
    }
    val inFlight = HashMap<String, MutableSet<FloatingHudView>>()
}
