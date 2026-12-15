package com.slesdrafts.slengine.service

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
import com.slesdrafts.slengine.model.PickHistoryEntry
import com.slesdrafts.slengine.model.TeamColor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.Collections
import java.util.Locale
import java.util.concurrent.TimeUnit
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
) : View(context) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()

    private val bitmapCache = object : LruCache<String, Bitmap>(120) {}
    private val inFlight = Collections.synchronizedSet(HashSet<String>())

    private var state: OverlayHudState = OverlayHudState()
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

    // Drag gesture tracking
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var downRawX = 0f
    private var downRawY = 0f
    private var lastRawX = 0f
    private var lastRawY = 0f
    private var isDragging = false

    // ── User-adjustable size (pinch the card, or drag the grip in its bottom-right corner) ──
    private val prefs = context.getSharedPreferences("slengine_hud", Context.MODE_PRIVATE)
    /** 1.0 = the original card; default a bit smaller (users found the card too big on phones). */
    private var uiScale = prefs.getFloat(KEY_SCALE, DEFAULT_SCALE).coerceIn(MIN_SCALE, MAX_SCALE)
    private var isResizing = false
    private var isPinching = false
    private val scaleDetector = android.view.ScaleGestureDetector(context, object : android.view.ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScaleBegin(detector: android.view.ScaleGestureDetector): Boolean {
            if (isMinimized) return false
            isPinching = true
            return true
        }
        override fun onScale(detector: android.view.ScaleGestureDetector): Boolean {
            applyScale(uiScale * detector.scaleFactor)
            return true
        }
        override fun onScaleEnd(detector: android.view.ScaleGestureDetector) {
            persistScale()
        }
    })

    private fun applyScale(newScale: Float) {
        val sc = newScale.coerceIn(MIN_SCALE, MAX_SCALE)
        if (abs(sc - uiScale) < 0.005f) return
        uiScale = sc
        val (w, h) = desiredSizePx()
        onSizeChangedNeeded(w, h)
        invalidate()
    }

    private fun persistScale() {
        prefs.edit().putFloat(KEY_SCALE, uiScale).apply()
    }

    /** Real screen width (the service's `resources.displayMetrics` can be stale, see LiveOverlayService). */
    private fun screenWidthPx(): Int {
        return try {
            val wm = context.getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager
            val dm = android.util.DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(dm)
            if (dm.widthPixels > 0) dm.widthPixels else resources.displayMetrics.widthPixels
        } catch (_: Exception) {
            resources.displayMetrics.widthPixels
        }
    }

    // Slesdrafts theme colors (1:1 match with slesdrafts.com & iOS)
    private val cBg = Color.parseColor("#EE0A0A0C")
    private val cSurface = Color.parseColor("#FF151518")
    private val cHairline = Color.parseColor("#2AFFFFFF")
    private val cBlue = Color.parseColor("#FF5B9DFF")
    private val cRed = Color.parseColor("#FFFF6B81")
    private val cGreen = Color.parseColor("#FF3ECF8E")
    private val cYellow = Color.parseColor("#FFF2C94C")
    private val cWhite = Color.parseColor("#FFFAFAFA")
    private val cMuted = Color.parseColor("#99FFFFFF")
    private val cDarkPill = Color.parseColor("#E60B0B0D")

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = cWhite
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    }
    private val imgPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val clipPath = Path()
    private val tmpRect = RectF()

    fun updateState(newState: OverlayHudState) {
        val compactChanged = (state.settings.compactOverlay != newState.settings.compactOverlay)
        state = newState
        prefetchNeededImages(newState)
        if (compactChanged && !isMinimized) {
            val (w, h) = desiredSizePx()
            onSizeChangedNeeded(w, h)
        }
        invalidate()
    }

    fun desiredSizePx(): Pair<Int, Int> {
        if (isMinimized) {
            // Slim tab flush with the right screen edge, like a stashed iPad PiP window.
            return dp(STASH_W_DP).toInt() to dp(STASH_H_DP).toInt()
        }
        val maxW = (screenWidthPx() * 0.94f).toInt()
        return if (state.settings.compactOverlay) {
            min(maxW, dp(400f).toInt()) to dp(116f).toInt()
        } else {
            min(maxW, dp(448f).toInt()) to dp(248f).toInt()
        }
    }

    /** Collapse to (or expand from) the edge tab. */
    fun setMinimized(minimized: Boolean) {
        if (isMinimized == minimized) return
        isMinimized = minimized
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
            keys.addAll(snap.bans)
            snap.hoveringBlue?.let { keys.add(it) }
            snap.hoveringRed?.let { keys.add(it) }
            prefetchUrl("map:${snap.mapKey}", MapCatalog.imageUrl(snap.mapKey))
        }
        if (eval != null) {
            for (p in eval.picks.take(5)) {
                keys.add(p.key)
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

    private fun prefetchUrl(cacheId: String, url: String?) {
        if (url.isNullOrEmpty() || bitmapCache.get(cacheId) != null || !inFlight.add(cacheId)) return
        scope.launch {
            try {
                val req = Request.Builder().url(url).build()
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val bytes = resp.body?.bytes()
                        if (bytes != null) {
                            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                            if (bmp != null) {
                                bitmapCache.put(cacheId, bmp)
                                mainHandler.post { invalidate() }
                            }
                        }
                    }
                }
            } catch (_: Exception) {
            } finally {
                inFlight.remove(cacheId)
            }
        }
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
                isResizing = !isMinimized && resizeGripRect.contains(event.x, event.y)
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
                    applyScale(uiScale * (cw + (dx + dy) / 2f) / cw)
                    lastRawX = event.rawX
                    lastRawY = event.rawY
                    return true
                }
                if (!isDragging && (abs(event.rawX - downRawX) > touchSlop || abs(event.rawY - downRawY) > touchSlop)) {
                    isDragging = true
                }
                if (isDragging) {
                    // The edge tab only slides up and down its edge.
                    onDragBy(if (isMinimized) 0 else dx.toInt(), dy.toInt())
                    lastRawX = event.rawX
                    lastRawY = event.rawY
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                if (isResizing || isPinching) persistScale()
                isResizing = false
                isPinching = false
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (isResizing || isPinching) {
                    persistScale()
                    isResizing = false
                    isPinching = false
                    return true
                }
                if (!isDragging) {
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
        when {
            btnCloseRect.contains(x, y) -> onStopRequested()
            btnMinRect.contains(x, y) -> toggleMinimize()
            btnCompactRect.contains(x, y) -> onToggleCompact()
            btnP11Rect.contains(x, y) -> onToggleP11()
            btnFavRect.contains(x, y) -> onToggleFav()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        if (isMinimized) {
            drawMinimizedBubble(canvas, w, h)
            return
        }

        // Main glass card container
        val r = dp(14f)
        tmpRect.set(dp(1f), dp(1f), w - dp(1f), h - dp(1f))
        fillPaint.color = cBg
        canvas.drawRoundRect(tmpRect, r, r, fillPaint)
        strokePaint.color = cHairline
        strokePaint.strokeWidth = dp(1f)
        canvas.drawRoundRect(tmpRect, r, r, strokePaint)

        if (state.settings.compactOverlay) {
            drawCompactHud(canvas, w, h)
        } else {
            drawStandardHud(canvas, w, h)
        }
        drawResizeGrip(canvas, w, h)
    }

    /** Three short diagonal strokes in the bottom-right corner; the touch zone is larger than the mark. */
    private fun drawResizeGrip(canvas: Canvas, w: Float, h: Float) {
        val zone = max(dp(26f), density * 26f)
        resizeGripRect.set(w - zone, h - zone, w, h)
        strokePaint.color = cMuted
        strokePaint.strokeWidth = density * 1.4f
        strokePaint.strokeCap = Paint.Cap.ROUND
        val inset = density * 5f
        for (i in 1..3) {
            val o = density * 3.5f * i
            canvas.drawLine(w - inset - o, h - inset, w - inset, h - inset - o, strokePaint)
        }
        strokePaint.strokeCap = Paint.Cap.BUTT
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
        val btnH = dp(20f)
        val btnY = pad + dp(2f)
        var rx = w - pad

        fun placeBtn(widthDp: Float, rect: RectF, label: String, active: Boolean, activeColor: Int) {
            val bw = dp(widthDp)
            rx -= bw
            rect.set(rx, btnY, rx + bw, btnY + btnH)
            fillPaint.color = if (active) activeColor else cSurface
            canvas.drawRoundRect(rect, dp(6f), dp(6f), fillPaint)
            strokePaint.color = if (active) Color.TRANSPARENT else cHairline
            strokePaint.strokeWidth = dp(0.8f)
            canvas.drawRoundRect(rect, dp(6f), dp(6f), strokePaint)
            textPaint.textAlign = Paint.Align.CENTER
            textPaint.textSize = dp(9.5f)
            textPaint.color = if (active) Color.BLACK else cWhite
            canvas.drawText(label, rect.centerX(), rect.centerY() + dp(3.5f), textPaint)
            rx -= dp(4f)
        }

        placeBtn(22f, btnCloseRect, "✕", false, cRed)
        placeBtn(22f, btnMinRect, "—", false, cBlue)
        placeBtn(24f, btnCompactRect, if (state.settings.compactOverlay) "⤢" else "⤡", false, cBlue)
        if (state.settings.favoriteBrawlerKeys.isNotEmpty()) {
            placeBtn(28f, btnFavRect, "★", state.settings.onlyFavorites, cYellow)
        } else {
            btnFavRect.setEmpty()
        }
        if (state.account?.ownedP11Keys?.isNotEmpty() == true) {
            placeBtn(30f, btnP11Rect, "P11", state.settings.onlyPower11, cGreen)
        } else {
            btnP11Rect.setEmpty()
        }

        // Map thumbnail + Map name on left
        var lx = pad
        if (snap != null) {
            val mapRect = RectF(lx, pad, lx + dp(22f), pad + dp(26f))
            drawRoundedBitmap(canvas, bitmapCache.get("map:${snap.mapKey}"), mapRect, dp(5f), cSurface, "M")
            lx += dp(27f)

            textPaint.textAlign = Paint.Align.LEFT
            textPaint.color = cWhite
            textPaint.textSize = dp(12f)
            val title = if (state.newDraftBannerMap != null) "★ ${snap.mapName}" else snap.mapName
            canvas.drawText(ellipsize(title, rx - lx - dp(6f)), lx, pad + dp(12f), textPaint)

            textPaint.color = cMuted
            textPaint.textSize = dp(9f)
            val sub = buildString {
                append(MapCatalog.mapForKey(snap.mapKey)?.modeDisplayName ?: snap.modeKey)
                append(" · ")
                append(when (snap.phase) {
                    DraftPhase.BAN -> "Ban"
                    DraftPhase.FINISHED -> "Fertig"
                    else -> "${snap.totalPicks}/6"
                })
            }
            canvas.drawText(sub, lx, pad + dp(23f), textPaint)
        } else {
            textPaint.textAlign = Paint.Align.LEFT
            textPaint.color = cWhite
            textPaint.textSize = dp(11.5f)
            canvas.drawText("Slengine Live", lx, pad + dp(15f), textPaint)
        }

        // Winrate progress bar across bottom of header
        val barTop = pad + dp(30f)
        val bluePct = eval?.bluePercent ?: 50
        val redPct = 100 - bluePct
        val barLeft = pad + dp(30f)
        val barRight = w - pad - dp(30f)
        val barW = (barRight - barLeft).coerceAtLeast(dp(40f))

        textPaint.textAlign = Paint.Align.LEFT
        textPaint.textSize = dp(10.5f)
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

        return barTop + dp(10f)
    }

    private fun drawStandardHud(canvas: Canvas, w: Float, h: Float) {
        val topY = drawHeaderBar(canvas, w)
        val pad = dp(8f)
        val bodyH = h - topY - pad
        val leftW = (w - pad * 3f) * 0.51f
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

        // ── RIGHT HALF: Hero Recommendation (or Duo Pick!) + Top 3 Alternatives + Bo3 ELO ──
        val rightRect = RectF(rightX, topY, rightX + rightW, topY + bodyH)
        fillPaint.color = cSurface
        canvas.drawRoundRect(rightRect, dp(10f), dp(10f), fillPaint)
        strokePaint.color = cHairline
        strokePaint.strokeWidth = dp(0.8f)
        canvas.drawRoundRect(rightRect, dp(10f), dp(10f), strokePaint)

        val innerPad = dp(8f)
        var cy = rightRect.top + innerPad

        if (snap?.phase == DraftPhase.FINISHED) {
            drawFinishedSummaryPanel(canvas, rightRect, eval)
            return
        }

        if (isBanPhase && eval != null && eval.bans.isNotEmpty()) {
            textPaint.textAlign = Paint.Align.LEFT
            textPaint.color = cRed
            textPaint.textSize = dp(9.5f)
            canvas.drawText("● TOP BANS", rightRect.left + innerPad, cy + dp(8f), textPaint)
            cy += dp(14f)
            for (ban in eval.bans.take(4)) {
                val pRect = RectF(rightRect.left + innerPad, cy, rightRect.left + innerPad + dp(28f), cy + dp(28f))
                drawRoundedBitmap(canvas, bitmapCache.get("b:${ban.key}"), pRect, dp(6f), cBg, ban.displayName.take(2))
                textPaint.color = cWhite
                textPaint.textSize = dp(11f)
                canvas.drawText(ban.displayName, pRect.right + dp(6f), cy + dp(12f), textPaint)
                textPaint.color = cMuted
                textPaint.textSize = dp(8.5f)
                canvas.drawText(ellipsize(ban.reason, rightRect.right - pRect.right - dp(12f)), pRect.right + dp(6f), cy + dp(23f), textPaint)
                cy += dp(33f)
            }
            return
        }

        val isStaleTurn = state.isEvaluating && eval != null && snap != null && eval.activeTeam != snap.currentTurnTeam
        if (eval == null || isStaleTurn || eval.picks.isEmpty()) {
            textPaint.textAlign = Paint.Align.CENTER
            textPaint.color = cMuted
            textPaint.textSize = dp(11f)
            val msg = when {
                state.isEvaluating -> "Rechne …"
                state.evaluationError != null && snap != null -> state.evaluationError!!
                else -> "Warte auf Draft …"
            }
            canvas.drawText(msg, rightRect.centerX(), rightRect.centerY(), textPaint)
            return
        }
        val topPick = eval.picks.first()

        val isRedTurn = eval.activeTeam == TeamColor.RED
        val hasDuo = !topPick.partnerKey.isNullOrEmpty()
        val eyebrow = when {
            isRedTurn -> if (hasDuo) "● GEGNER DUO-PICK" else "● GEGNER AM ZUG"
            snap?.myBlueSlot != null && snap.isMyOwnPickTurn -> if (hasDuo) "● DEIN DUO-PICK" else "● DU BIST DRAN"
            snap?.myBlueSlot != null -> "● MATE AM ZUG"
            else -> if (hasDuo) "● DOPPEL-PICK #1" else "● #1 EMPFEHLUNG"
        }
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.color = if (isRedTurn) cRed else cGreen
        textPaint.textSize = dp(9f)
        canvas.drawText(eyebrow, rightRect.left + innerPad, cy + dp(8f), textPaint)
        cy += dp(13f)

        // Hero portrait(s)
        val pSize = if (hasDuo) dp(42f) else dp(48f)
        val p1Rect = RectF(rightRect.left + innerPad, cy, rightRect.left + innerPad + pSize, cy + pSize)
        drawRoundedBitmap(canvas, bitmapCache.get("b:${topPick.key}"), p1Rect, dp(10f), cBg, topPick.displayName.take(2))
        var textStartX = p1Rect.right + dp(7f)

        if (hasDuo && topPick.partnerKey != null) {
            val p2Rect = RectF(p1Rect.right + dp(4f), cy, p1Rect.right + dp(4f) + pSize, cy + pSize)
            drawRoundedBitmap(canvas, bitmapCache.get("b:${topPick.partnerKey}"), p2Rect, dp(10f), cBg, (topPick.partnerName ?: "?").take(2))
            textStartX = p2Rect.right + dp(7f)
        }

        val heroName = if (hasDuo && topPick.partnerName != null) "${topPick.displayName} + ${topPick.partnerName}" else topPick.displayName
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.color = cWhite
        textPaint.textSize = if (hasDuo) dp(11.5f) else dp(13.5f)
        canvas.drawText(ellipsize(heroName, rightRect.right - textStartX - dp(6f)), textStartX, cy + dp(15f), textPaint)

        textPaint.color = if (isRedTurn) cRed else cGreen
        textPaint.textSize = dp(12.5f)
        canvas.drawText("${topPick.winPercent}%", textStartX, cy + dp(31f), textPaint)

        val reason = topPick.reasons.firstOrNull()
        if (!reason.isNullOrEmpty()) {
            textPaint.color = cMuted
            textPaint.textSize = dp(8.5f)
            canvas.drawText(ellipsize(reason, rightRect.right - textStartX - dp(6f)), textStartX, cy + dp(43f), textPaint)
        }

        cy += pSize + dp(8f)

        // Divider + Top 3 Alternatives
        fillPaint.color = cHairline
        canvas.drawRect(rightRect.left + innerPad, cy, rightRect.right - innerPad, cy + dp(0.8f), fillPaint)
        cy += dp(6f)

        val alts = eval.picks.drop(1).take(3)
        val altRowH = dp(28f)
        for ((idx, alt) in alts.withIndex()) {
            if (cy + altRowH > rightRect.bottom - dp(4f)) break
            val iconS = dp(24f)
            val a1 = RectF(rightRect.left + innerPad, cy, rightRect.left + innerPad + iconS, cy + iconS)
            drawRoundedBitmap(canvas, bitmapCache.get("b:${alt.key}"), a1, dp(6f), cBg, alt.displayName.take(2))
            var ax = a1.right + dp(5f)
            if (!alt.partnerKey.isNullOrEmpty()) {
                val a2 = RectF(a1.right + dp(3f), cy, a1.right + dp(3f) + iconS, cy + iconS)
                drawRoundedBitmap(canvas, bitmapCache.get("b:${alt.partnerKey}"), a2, dp(6f), cBg, (alt.partnerName ?: "?").take(2))
                ax = a2.right + dp(5f)
            }
            val label = if (!alt.partnerName.isNullOrEmpty()) "${alt.displayName} + ${alt.partnerName}" else alt.displayName
            textPaint.textAlign = Paint.Align.LEFT
            textPaint.color = cWhite
            textPaint.textSize = dp(10.5f)
            canvas.drawText("#${idx + 2} ${ellipsize(label, rightRect.right - ax - dp(38f))}", ax, cy + dp(15f), textPaint)

            textPaint.textAlign = Paint.Align.RIGHT
            textPaint.color = cMuted
            textPaint.textSize = dp(10.5f)
            canvas.drawText("${alt.winPercent}%", rightRect.right - innerPad, cy + dp(15f), textPaint)
            cy += altRowH
        }
    }

    private fun drawFinishedSummaryPanel(
        canvas: Canvas,
        rect: RectF,
        eval: com.slesdrafts.slengine.model.SlengineEvaluation?
    ) {
        val pad = dp(8f)
        var cy = rect.top + pad
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.color = cGreen
        textPaint.textSize = dp(9.5f)
        canvas.drawText("● DRAFT FERTIG · BO3 SET", rect.left + pad, cy + dp(9f), textPaint)
        cy += dp(18f)

        val setPct = eval?.bo3BlueSetPercent ?: 50
        textPaint.color = if (setPct >= 50) cBlue else cRed
        textPaint.textSize = dp(18f)
        canvas.drawText("Set-Chance: $setPct%", rect.left + pad, cy + dp(12f), textPaint)
        cy += dp(22f)

        val probs = eval?.bo3Probs ?: listOf(25, 25, 25, 25)
        val labels = arrayOf("2:0", "2:1", "1:2", "0:2")
        val stakes = state.eloEstimate?.stakes
        val colW = (rect.width() - pad * 2f) / 4f
        for (i in 0..3) {
            val cx = rect.left + pad + colW * i + colW / 2f
            textPaint.textAlign = Paint.Align.CENTER
            textPaint.color = cWhite
            textPaint.textSize = dp(11f)
            canvas.drawText("${probs[i]}%", cx, cy + dp(12f), textPaint)
            textPaint.color = cMuted
            textPaint.textSize = dp(9f)
            canvas.drawText(labels[i], cx, cy + dp(24f), textPaint)
            if (stakes != null && stakes.size == 4) {
                val st = stakes[i]
                textPaint.color = if (st >= 0) cGreen else cRed
                textPaint.textSize = dp(9.5f)
                canvas.drawText(if (st >= 0) "+$st" else "$st", cx, cy + dp(36f), textPaint)
            }
        }
        cy += dp(48f)

        val elo = state.eloEstimate
        if (elo != null && eval != null) {
            val exp = elo.expectedElo(eval.blueWinChance)
            textPaint.textAlign = Paint.Align.LEFT
            textPaint.color = if (exp >= 0) cGreen else cRed
            textPaint.textSize = dp(11f)
            val sign = if (exp >= 0) "+" else ""
            canvas.drawText("Expected ELO: $sign$exp (${elo.sourceLabel})", rect.left + pad, cy + dp(10f), textPaint)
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
        fillPaint.color = cSurface
        canvas.drawRoundRect(rect, dp(10f), dp(10f), fillPaint)
        strokePaint.color = if (isActiveTurn) accent else cHairline
        strokePaint.strokeWidth = if (isActiveTurn) dp(1.4f) else dp(0.8f)
        canvas.drawRoundRect(rect, dp(10f), dp(10f), strokePaint)

        // Left colored team rail + FP badge
        fillPaint.color = accent
        canvas.drawRoundRect(RectF(rect.left + dp(4f), rect.top + dp(8f), rect.left + dp(7f), rect.bottom - dp(8f)), dp(2f), dp(2f), fillPaint)

        if (isFirstPick) {
            val fpR = RectF(rect.left + dp(9f), rect.centerY() - dp(8f), rect.left + dp(25f), rect.centerY() + dp(8f))
            fillPaint.color = cWhite
            canvas.drawRoundRect(fpR, dp(4f), dp(4f), fillPaint)
            textPaint.textAlign = Paint.Align.CENTER
            textPaint.color = Color.BLACK
            textPaint.textSize = dp(8f)
            canvas.drawText("FP", fpR.centerX(), fpR.centerY() + dp(3f), textPaint)
        }

        val contentLeft = rect.left + dp(28f)
        if (isBanPhase) {
            // Big bans during Ban Phase!
            val banSize = min(dp(52f), (rect.width() - dp(44f)) / 3f - dp(4f))
            val by = rect.centerY() - banSize / 2f
            for (i in 0 until 3) {
                val bx = contentLeft + i * (banSize + dp(6f))
                val r = RectF(bx, by, bx + banSize, by + banSize)
                if (i < bans.size) {
                    val k = BrawlerCatalog.canonicalKey(bans[i])
                    drawRoundedBitmap(canvas, bitmapCache.get("b:$k"), r, dp(10f), cBg, k.take(2))
                    drawBanBadge(canvas, r.right - banSize * 0.2f, r.bottom - banSize * 0.2f, banSize * 0.2f)
                } else {
                    fillPaint.color = cBg
                    canvas.drawRoundRect(r, dp(10f), dp(10f), fillPaint)
                    strokePaint.color = Color.parseColor("#55FF6B81")
                    strokePaint.strokeWidth = dp(1f)
                    canvas.drawRoundRect(r, dp(10f), dp(10f), strokePaint)
                }
            }
            return
        }

        // 3 Pick Portraits + small Ban column on right
        val banColW = dp(30f)
        val picksAvailW = rect.right - contentLeft - banColW - dp(8f)
        val gap = dp(5f)
        val pickSize = min(dp(50f), min(rect.height() - dp(22f), (picksAvailW - gap * 2f) / 3f))
        val py = rect.top + (rect.height() - pickSize - dp(12f)) / 2f

        for (i in 0 until 3) {
            val px = contentLeft + i * (pickSize + gap)
            val sRect = RectF(px, py, px + pickSize, py + pickSize)
            val isMy = mySlotIdx == i

            if (i < picks.size) {
                val k = BrawlerCatalog.canonicalKey(picks[i])
                drawRoundedBitmap(canvas, bitmapCache.get("b:$k"), sRect, dp(10f), cBg, k.take(2))
                if (isMy) {
                    strokePaint.color = cGreen
                    strokePaint.strokeWidth = dp(1.8f)
                    canvas.drawRoundRect(sRect, dp(10f), dp(10f), strokePaint)
                    drawTinyBadge(canvas, sRect.left + dp(2f), sRect.top + dp(2f), "DU", cGreen, Color.BLACK)
                }
                // Chess-grade pill straddling bottom edge!
                val entry = historyByKey[k]
                if (entry != null) {
                    val pillW = pickSize - dp(4f)
                    val pillH = dp(14f)
                    val pillR = RectF(sRect.centerX() - pillW / 2f, sRect.bottom - dp(8f), sRect.centerX() + pillW / 2f, sRect.bottom + dp(6f))
                    fillPaint.color = cDarkPill
                    canvas.drawRoundRect(pillR, dp(7f), dp(7f), fillPaint)
                    strokePaint.color = entry.grade.colorHex.toInt()
                    strokePaint.strokeWidth = dp(1f)
                    canvas.drawRoundRect(pillR, dp(7f), dp(7f), strokePaint)
                    val deltaStr = String.format(Locale.US, "%+.1f", entry.deltaPoints)
                    textPaint.textAlign = Paint.Align.CENTER
                    textPaint.color = entry.grade.colorHex.toInt()
                    textPaint.textSize = dp(8f)
                    canvas.drawText("${entry.grade.symbol} $deltaStr", pillR.centerX(), pillR.centerY() + dp(3f), textPaint)
                }
            } else if (i == picks.size && !hovering.isNullOrEmpty()) {
                val k = BrawlerCatalog.canonicalKey(hovering)
                drawRoundedBitmap(canvas, bitmapCache.get("b:$k"), sRect, dp(10f), cBg, k.take(2))
                strokePaint.color = cYellow
                strokePaint.strokeWidth = dp(1.5f)
                canvas.drawRoundRect(sRect, dp(10f), dp(10f), strokePaint)
            } else {
                fillPaint.color = cBg
                canvas.drawRoundRect(sRect, dp(10f), dp(10f), fillPaint)
                strokePaint.color = if (isMy) cGreen else cHairline
                strokePaint.strokeWidth = dp(1f)
                canvas.drawRoundRect(sRect, dp(10f), dp(10f), strokePaint)
                if (isMy) {
                    drawTinyBadge(canvas, sRect.left + dp(2f), sRect.top + dp(2f), "DU", cGreen, Color.BLACK)
                }
                textPaint.textAlign = Paint.Align.CENTER
                textPaint.color = cMuted
                textPaint.textSize = dp(12f)
                canvas.drawText(if (isActiveTurn && i == picks.size) "•••" else "?", sRect.centerX(), sRect.centerY() + dp(4f), textPaint)
            }
        }

        // Small vertical ban stack on right side of row
        val banX = rect.right - banColW - dp(4f)
        val miniS = min(dp(27f), (rect.height() - dp(10f)) / 3f)
        val banStartY = rect.centerY() - (miniS * 3f + dp(4f)) / 2f
        for (i in 0 until 3) {
            val br = RectF(banX, banStartY + i * (miniS + dp(2f)), banX + miniS, banStartY + i * (miniS + dp(2f)) + miniS)
            if (i < bans.size) {
                val k = BrawlerCatalog.canonicalKey(bans[i])
                drawRoundedBitmap(canvas, bitmapCache.get("b:$k"), br, dp(5f), cBg, k.take(2))
                // Ban badge in the corner like the game (the old stroke across the face hid the brawler).
                drawBanBadge(canvas, br.right - miniS * 0.22f, br.bottom - miniS * 0.22f, miniS * 0.24f)
            } else {
                fillPaint.color = cBg
                canvas.drawRoundRect(br, dp(4f), dp(4f), fillPaint)
            }
        }
    }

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

        if (eval == null || eval.picks.isEmpty()) {
            textPaint.textAlign = Paint.Align.CENTER
            textPaint.color = cMuted
            textPaint.textSize = dp(11f)
            canvas.drawText(state.statusText, w / 2f, topY + (h - topY) / 2f, textPaint)
            return
        }
        val topPick = eval.picks.first()

        val p1 = RectF(pad, cy, pad + pSize, cy + pSize)
        drawRoundedBitmap(canvas, bitmapCache.get("b:${topPick.key}"), p1, dp(9f), cSurface, topPick.displayName.take(2))
        var lx = p1.right + dp(6f)
        if (!topPick.partnerKey.isNullOrEmpty()) {
            val p2 = RectF(p1.right + dp(3f), cy, p1.right + dp(3f) + pSize, cy + pSize)
            drawRoundedBitmap(canvas, bitmapCache.get("b:${topPick.partnerKey}"), p2, dp(9f), cSurface, (topPick.partnerName ?: "?").take(2))
            lx = p2.right + dp(6f)
        }

        val title = if (!topPick.partnerName.isNullOrEmpty()) "${topPick.displayName} + ${topPick.partnerName}" else topPick.displayName
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.color = cWhite
        textPaint.textSize = dp(13f)
        canvas.drawText(ellipsize(title, w * 0.45f), lx, cy + dp(18f), textPaint)
        textPaint.color = if (eval.activeTeam == TeamColor.RED) cRed else cGreen
        textPaint.textSize = dp(12f)
        canvas.drawText("#1 · ${topPick.winPercent}%", lx, cy + dp(35f), textPaint)

        // Top 2 alternatives on right side
        var rx = w - pad
        for (alt in eval.picks.drop(1).take(2).reversed()) {
            val s = dp(34f)
            rx -= s
            val ar = RectF(rx, cy + dp(4f), rx + s, cy + dp(4f) + s)
            drawRoundedBitmap(canvas, bitmapCache.get("b:${alt.key}"), ar, dp(8f), cSurface, alt.displayName.take(2))
            rx -= dp(6f)
        }
    }

    private fun drawRoundedBitmap(
        canvas: Canvas,
        bmp: Bitmap?,
        rect: RectF,
        radius: Float,
        fallbackBg: Int,
        initials: String
    ) {
        if (bmp != null && !bmp.isRecycled) {
            canvas.save()
            clipPath.reset()
            clipPath.addRoundRect(rect, radius, radius, Path.Direction.CW)
            canvas.clipPath(clipPath)
            canvas.drawBitmap(bmp, null, rect, imgPaint)
            canvas.restore()
        } else {
            fillPaint.color = fallbackBg
            canvas.drawRoundRect(rect, radius, radius, fillPaint)
            textPaint.textAlign = Paint.Align.CENTER
            textPaint.color = cMuted
            textPaint.textSize = rect.height() * 0.34f
            canvas.drawText(initials.uppercase(), rect.centerX(), rect.centerY() + textPaint.textSize * 0.35f, textPaint)
        }
    }

    private fun drawTinyBadge(canvas: Canvas, x: Float, y: Float, text: String, bg: Int, fg: Int) {
        val r = RectF(x, y, x + dp(20f), y + dp(12f))
        fillPaint.color = bg
        canvas.drawRoundRect(r, dp(6f), dp(6f), fillPaint)
        textPaint.textAlign = Paint.Align.CENTER
        textPaint.color = fg
        textPaint.textSize = dp(7.5f)
        canvas.drawText(text, r.centerX(), r.centerY() + dp(2.8f), textPaint)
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
        const val STASH_W_DP = 22f
        const val STASH_H_DP = 64f
        private const val KEY_SCALE = "hud_scale"
        private const val DEFAULT_SCALE = 0.82f
        private const val MIN_SCALE = 0.55f
        private const val MAX_SCALE = 1.35f
    }
}
