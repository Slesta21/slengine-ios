package com.slesdrafts.slengine

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Paint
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
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.slesdrafts.slengine.capture.ScreenCaptureService
import com.slesdrafts.slengine.live.LiveStatus
import com.slesdrafts.slengine.live.LiveStatusBus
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

    private val statusListener: (LiveStatus) -> Unit = { render(it) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
    }

    override fun onStop() {
        LiveStatusBus.remove(statusListener)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        renderPermissions()
        render(LiveStatusBus.latest)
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

    companion object {
        private const val REQ_CAPTURE = 10
        private const val REQ_NOTIFICATIONS = 11
    }
}
