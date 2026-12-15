package com.slesdrafts.slengine

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.content.res.ColorStateList
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.ScrollView
import android.widget.TextView
import com.slesdrafts.slengine.capture.ScreenCaptureService
import com.slesdrafts.slengine.live.LiveStatus
import com.slesdrafts.slengine.live.LiveStatusBus
import com.slesdrafts.slengine.relay.MirrorRelay
import com.slesdrafts.slengine.relay.MirrorRelayServer
import com.slesdrafts.slengine.relay.NetworkAddresses
import com.slesdrafts.slengine.relay.RelayQualityProfile
import com.slesdrafts.slengine.ui.KlarTheme

/**
 * Native control screen (no WebView): start/stop live recognition and grant the two
 * permissions it needs (overlay + screen recording).
 */
class MainActivity : Activity() {

    private lateinit var statusDot: DotView
    private lateinit var statusTitle: TextView
    private lateinit var statusText: TextView
    private lateinit var liveButton: TextView
    private lateinit var overlayDot: DotView
    private lateinit var overlayState: TextView
    private var resumeStartAfterOverlay = false

    // PC Wi-Fi mirror (iOS `BroadcastControlCard`, "PC WLAN-Stream-Relay").
    private lateinit var relayCard: LinearLayout
    private lateinit var relaySwitch: Switch
    private lateinit var relayDetails: LinearLayout
    private lateinit var relayDot: DotView
    private lateinit var relayAddress: TextView
    private lateinit var relayStatus: TextView
    private lateinit var relayEye: EyeView
    private lateinit var relayCopy: TextView
    private lateinit var relayObs: TextView
    private lateinit var relayError: LinearLayout
    private lateinit var relayErrorText: TextView
    private val qualityPills = LinkedHashMap<RelayQualityProfile, TextView>()
    private var revealRelayIP = false
    private var relayState = MirrorRelayServer.State()

    private val statusListener: (LiveStatus) -> Unit = { render(it) }
    private val relayListener: (MirrorRelayServer.State) -> Unit = { relayState = it; renderRelay() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        MirrorRelay.restore(this)
        setContentView(buildUi())
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIFICATIONS)
        }
    }

    override fun onStart() {
        super.onStart()
        LiveStatusBus.observe(statusListener)
        MirrorRelay.observe(relayListener)
    }

    override fun onStop() {
        LiveStatusBus.remove(statusListener)
        MirrorRelay.remove(relayListener)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        renderPermissions()
        render(LiveStatusBus.latest)
        renderRelay()
        // Back from the overlay settings screen: continue if it was granted.
        if (resumeStartAfterOverlay && Settings.canDrawOverlays(this)) {
            resumeStartAfterOverlay = false
            requestScreenCapture()
        }
    }

    // ── Live start / stop ──

    private fun onLiveButton() {
        if (ScreenCaptureService.isRunning) {
            ScreenCaptureService.stop(this)
        } else {
            startLive()
        }
    }

    private fun startLive() {
        if (!Settings.canDrawOverlays(this)) {
            resumeStartAfterOverlay = true
            openOverlaySettings()
            return
        }
        requestScreenCapture()
    }

    private fun requestScreenCapture() {
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        @Suppress("DEPRECATION")
        startActivityForResult(mpm.createScreenCaptureIntent(), REQ_CAPTURE)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_CAPTURE) return
        if (resultCode == RESULT_OK && data != null) {
            ScreenCaptureService.start(this, resultCode, data)
            // Get out of the way: the player switches to Brawl Stars now.
            moveTaskToBack(true)
        } else {
            LiveStatusBus.publish(LiveStatus(isActive = false, text = "Bildschirmaufnahme abgelehnt"))
        }
    }

    private fun openOverlaySettings() {
        startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
    }

    // ── Rendering ──

    private fun render(status: LiveStatus) {
        val live = ScreenCaptureService.isRunning
        statusDot.color = when {
            !status.isActive -> KlarTheme.TEXT_MUTED
            status.isReceivingFrames -> KlarTheme.GREEN
            else -> KlarTheme.YELLOW
        }
        statusTitle.text = status.heroTitle
        statusText.text = status.text
        if (live) {
            liveButton.text = "Live beenden"
            liveButton.setTextColor(KlarTheme.RED)
            liveButton.background = rounded(KlarTheme.SURFACE_ELEVATED, 14, KlarTheme.HAIRLINE_STRONG)
        } else {
            liveButton.text = "Live starten"
            liveButton.setTextColor(KlarTheme.BACKGROUND)
            liveButton.background = rounded(KlarTheme.GREEN, 14, null)
        }
    }

    private fun renderPermissions() {
        val ok = Settings.canDrawOverlays(this)
        overlayDot.color = if (ok) KlarTheme.GREEN else KlarTheme.YELLOW
        overlayState.text = if (ok) "Erlaubt" else "Erlauben"
        overlayState.setTextColor(if (ok) KlarTheme.TEXT_MUTED else KlarTheme.GREEN)
        overlayState.isClickable = !ok
    }

    // ── PC Wi-Fi mirror ──

    private fun renderRelay() {
        val enabled = MirrorRelay.isEnabled
        if (relaySwitch.isChecked != enabled) relaySwitch.isChecked = enabled
        relayCard.background = rounded(KlarTheme.SURFACE, 16, if (enabled) 0x735B9DFF else KlarTheme.HAIRLINE)
        relayDetails.visibility = if (enabled) View.VISIBLE else View.GONE
        if (!enabled) return
        val s = relayState
        val url = NetworkAddresses.streamUrl()
        relayDot.color = if (s.isRunning) KlarTheme.GREEN else KlarTheme.YELLOW
        relayAddress.text = when {
            url == null -> "Handy mit WLAN verbinden …"
            revealRelayIP -> url
            else -> NetworkAddresses.maskedUrl()
        }
        val port = MirrorRelayServer.RELAY_PORT
        relayStatus.text = when {
            !s.isRunning -> "Starte Server auf Port $port …"
            s.viewerCount > 0 && s.isReceivingFrames ->
                "Überträgt live an ${s.viewerCount} PC" + (if (s.fps > 0) " · ${s.fps} FPS" else "")
            s.isReceivingFrames -> "Stream bereit" + (if (s.fps > 0) " (${s.fps} FPS)" else "") + " · Link im PC-Browser öffnen"
            s.viewerCount > 0 -> "PC verbunden · Jetzt „Live starten“ tippen"
            else -> "Server bereit (Port $port) · Selbes WLAN nötig"
        }
        relayStatus.setTextColor(if (s.isReceivingFrames) KlarTheme.GREEN else KlarTheme.TEXT_MUTED)
        relayEye.visibility = if (url != null) View.VISIBLE else View.GONE
        relayEye.crossed = revealRelayIP
        relayCopy.visibility = if (url != null) View.VISIBLE else View.GONE
        relayObs.visibility = if (url != null) View.VISIBLE else View.GONE
        for ((q, pill) in qualityPills) {
            val sel = q == MirrorRelay.quality
            pill.setTextColor(if (sel) KlarTheme.BACKGROUND else KlarTheme.TEXT_SECONDARY)
            pill.background = rounded(if (sel) KlarTheme.TEXT_PRIMARY else KlarTheme.SURFACE_ELEVATED, 6, null)
        }
        val err = s.errorMessage
        relayError.visibility = if (err.isNullOrEmpty()) View.GONE else View.VISIBLE
        relayErrorText.text = err.orEmpty()
    }

    /** Copies the real link (the screen only ever shows the masked one unless the eye is tapped). */
    private fun copyRelayLink(suffix: String, button: TextView, idleText: String) {
        val url = NetworkAddresses.streamUrl() ?: return
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("Slengine Live", url + suffix))
        button.text = "Kopiert"
        button.postDelayed({ button.text = idleText }, 1800)
    }

    private fun buildRelayCard(): LinearLayout {
        relayCard = card()
        val head = row()
        val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titles.addView(label("PC WLAN-Spiegelung (100% Live)", 14f, KlarTheme.TEXT_PRIMARY, bold = true))
        titles.addView(
            label("Slengine bleibt live & sendet dein Handy-Bild an den PC-Browser – z. B. für Discord oder OBS.", 12f, KlarTheme.TEXT_SECONDARY),
            wrap(top = 2)
        )
        head.addView(titles, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        relaySwitch = Switch(this).apply {
            val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
            thumbTintList = ColorStateList(states, intArrayOf(KlarTheme.TEXT_PRIMARY, KlarTheme.TEXT_SECONDARY))
            trackTintList = ColorStateList(states, intArrayOf(KlarTheme.BLUE, KlarTheme.HAIRLINE_STRONG))
            setOnCheckedChangeListener { _, on ->
                if (on != MirrorRelay.isEnabled) {
                    MirrorRelay.setEnabled(this@MainActivity, on)
                    renderRelay()
                }
            }
        }
        head.addView(relaySwitch, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8) })
        relayCard.addView(head)

        relayDetails = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val addrRow = row()
        relayDot = DotView(this)
        addrRow.addView(relayDot, LinearLayout.LayoutParams(dp(7), dp(7)).apply { marginEnd = dp(8) })
        val addrCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        relayAddress = label("", 12f, KlarTheme.BLUE, bold = true).apply {
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            maxLines = 1
        }
        addrCol.addView(relayAddress)
        relayStatus = label("", 11f, KlarTheme.TEXT_MUTED)
        addrCol.addView(relayStatus, wrap(top = 2))
        addrRow.addView(addrCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        relayEye = EyeView(this).apply {
            background = rounded(KlarTheme.SURFACE_ELEVATED, 7, null)
            contentDescription = "IP anzeigen"
            setOnClickListener { revealRelayIP = !revealRelayIP; renderRelay() }
        }
        addrRow.addView(relayEye, LinearLayout.LayoutParams(dp(30), dp(30)).apply { marginStart = dp(4) })
        relayCopy = smallButton("Link kopieren", primary = true)
        relayCopy.setOnClickListener { copyRelayLink("", relayCopy, "Link kopieren") }
        addrRow.addView(relayCopy, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(6) })
        relayDetails.addView(addrRow, wrap(top = 10))

        val qRow = row()
        for (q in RelayQualityProfile.entries) {
            val pill = label(q.title, 11f, KlarTheme.TEXT_SECONDARY, bold = true).apply {
                setPadding(dp(9), dp(5), dp(9), dp(5))
                setOnClickListener { MirrorRelay.setQuality(this@MainActivity, q); renderRelay() }
            }
            qualityPills[q] = pill
            qRow.addView(pill, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(6) })
        }
        qRow.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        relayObs = smallButton("OBS-Link", primary = false)
        relayObs.setOnClickListener { copyRelayLink("/obs", relayObs, "OBS-Link") }
        qRow.addView(relayObs)
        relayDetails.addView(qRow, wrap(top = 10))

        relayDetails.addView(
            label(
                "Am PC im selben WLAN den Link öffnen. Die IP bleibt hier verdeckt (Auge zum Anzeigen). " +
                    "Auf der PC-Seite öffnet „App-Fenster ohne Leiste (.bat)“ ein Fenster ohne Adressleiste – " +
                    "so ist auch dort keine IP zu sehen.",
                11f, KlarTheme.TEXT_MUTED
            ),
            wrap(top = 10)
        )

        relayError = row()
        relayErrorText = label("", 11f, KlarTheme.YELLOW).apply { maxLines = 2 }
        relayError.addView(relayErrorText, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val restart = label("Neu starten", 11f, KlarTheme.BACKGROUND, bold = true).apply {
            setPadding(dp(9), dp(5), dp(9), dp(5))
            background = rounded(KlarTheme.YELLOW, 6, null)
            setOnClickListener { MirrorRelay.restart() }
        }
        relayError.addView(restart)
        relayDetails.addView(relayError, wrap(top = 8))

        relayCard.addView(relayDetails)
        return relayCard
    }

    private fun smallButton(text: String, primary: Boolean) = label(text, 12f, if (primary) KlarTheme.BACKGROUND else KlarTheme.TEXT_PRIMARY, bold = true).apply {
        gravity = Gravity.CENTER
        setPadding(dp(10), dp(6), dp(10), dp(6))
        background = if (primary) rounded(KlarTheme.TEXT_PRIMARY, 8, null) else rounded(KlarTheme.SURFACE_ELEVATED, 6, KlarTheme.HAIRLINE)
    }

    private fun buildUi(): View {
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(28), dp(20), dp(28))
        }

        column.addView(label("Slengine", 28f, KlarTheme.TEXT_PRIMARY, bold = true))
        column.addView(label("Draft-Erkennung live über Brawl Stars", 14f, KlarTheme.TEXT_SECONDARY).also {
            (it.layoutParams as? ViewGroup.MarginLayoutParams)?.topMargin = dp(2)
        }, wrap(top = 2))

        // Status card
        val statusCard = card()
        val statusHeader = row()
        statusDot = DotView(this)
        statusHeader.addView(statusDot, LinearLayout.LayoutParams(dp(10), dp(10)).apply { marginEnd = dp(10) })
        statusTitle = label("", 17f, KlarTheme.TEXT_PRIMARY, bold = true)
        statusHeader.addView(statusTitle, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        statusCard.addView(statusHeader)
        statusText = label("", 13f, KlarTheme.TEXT_SECONDARY)
        statusCard.addView(statusText, wrap(top = 6))
        column.addView(statusCard, wrap(top = 22))

        liveButton = label("Live starten", 16f, KlarTheme.BACKGROUND, bold = true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(15), dp(16), dp(15))
            setOnClickListener { onLiveButton() }
        }
        column.addView(liveButton, wrap(top = 14))

        column.addView(buildRelayCard(), wrap(top = 22))

        // Permissions card
        val permCard = card()
        permCard.addView(label("BERECHTIGUNGEN", 11f, KlarTheme.TEXT_MUTED, bold = true))
        val overlayRow = row()
        overlayDot = DotView(this)
        overlayRow.addView(overlayDot, LinearLayout.LayoutParams(dp(8), dp(8)).apply { marginEnd = dp(10) })
        overlayRow.addView(
            label("Über anderen Apps einblenden", 14f, KlarTheme.TEXT_PRIMARY),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        overlayState = label("", 14f, KlarTheme.GREEN, bold = true).apply {
            setPadding(dp(8), dp(6), 0, dp(6))
            setOnClickListener { openOverlaySettings() }
        }
        overlayRow.addView(overlayState)
        permCard.addView(overlayRow, wrap(top = 8))
        permCard.addView(
            label(
                "Bildschirmaufnahme wird bei jedem Start von Android abgefragt. " +
                    "Wähle „Gesamter Bildschirm“, damit Brawl Stars erkannt wird.",
                12f, KlarTheme.TEXT_MUTED
            ),
            wrap(top = 8)
        )
        column.addView(permCard, wrap(top = 22))

        return ScrollView(this).apply {
            setBackgroundColor(KlarTheme.BACKGROUND)
            isFillViewport = true
            addView(column)
        }
    }

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(14), dp(14), dp(14), dp(14))
        background = rounded(KlarTheme.SURFACE, 16, KlarTheme.HAIRLINE)
    }

    private fun row(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    private fun label(text: String, sp: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        this.text = text
        textSize = sp
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun wrap(top: Int = 0) = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
    ).apply { topMargin = dp(top) }

    private fun rounded(fill: Int, radiusDp: Int, stroke: Int?) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(radiusDp).toFloat()
        if (stroke != null) setStroke(maxOf(1, dp(1)), stroke)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    /** Small flat status dot (vector circle, no Unicode glyph). */
    class DotView(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        var color: Int = KlarTheme.TEXT_MUTED
            set(value) {
                field = value
                invalidate()
            }

        override fun onDraw(canvas: Canvas) {
            paint.color = color
            canvas.drawCircle(width / 2f, height / 2f, minOf(width, height) / 2f, paint)
        }
    }

    /** Vector eye icon (open / crossed out), no SF-Symbol or Unicode glyph. */
    class EyeView(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            color = KlarTheme.TEXT_SECONDARY
        }
        private val path = Path()
        var crossed = false
            set(value) {
                field = value
                invalidate()
            }

        override fun onDraw(canvas: Canvas) {
            val s = minOf(width, height).toFloat()
            val cx = width / 2f
            val cy = height / 2f
            val w = s * 0.30f
            val h = s * 0.17f
            paint.strokeWidth = s * 0.055f
            path.reset()
            path.moveTo(cx - w, cy)
            path.quadTo(cx, cy - h * 2f, cx + w, cy)
            path.quadTo(cx, cy + h * 2f, cx - w, cy)
            canvas.drawPath(path, paint)
            canvas.drawCircle(cx, cy, s * 0.08f, paint)
            if (crossed) canvas.drawLine(cx - w * 0.85f, cy + w * 0.85f, cx + w * 0.85f, cy - w * 0.85f, paint)
        }
    }

    companion object {
        private const val REQ_CAPTURE = 10
        private const val REQ_NOTIFICATIONS = 11
    }
}
