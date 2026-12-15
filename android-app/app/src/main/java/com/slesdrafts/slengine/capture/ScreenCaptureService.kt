package com.slesdrafts.slengine.capture

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.WindowManager
import com.slesdrafts.slengine.MainActivity
import com.slesdrafts.slengine.R
import com.slesdrafts.slengine.live.LiveStatus
import com.slesdrafts.slengine.live.LiveStatusBus
import com.slesdrafts.slengine.model.BrawlerCatalog
import com.slesdrafts.slengine.overlay.OverlayController
import com.slesdrafts.slengine.relay.MirrorRelay
import com.slesdrafts.slengine.vision.DraftFrameAnalyzer
import com.slesdrafts.slengine.vision.DraftStateTracker
import com.slesdrafts.slengine.vision.FrameExtractor
import com.slesdrafts.slengine.vision.ReferenceMatcher
import com.slesdrafts.slengine.vision.ReferenceStore
import com.slesdrafts.slengine.vision.RgbaFrame
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Screen recording for live draft recognition (Android counterpart of
 * `SlengineBroadcast/SampleHandler.swift`).
 *
 * MediaProjection mirrors the screen into an [ImageReader]. Frames arrive on the `slengine-capture`
 * thread; [FramePacer] lets ~3.5 frames per second through during a draft (~1.2 per second in menus /
 * matches, like iOS), which are scaled into one reused [RgbaFrame] and run through [DraftFrameAnalyzer]
 * + [DraftStateTracker] on the `slengine-vision` thread. While the PC Wi-Fi mirror is on, the capture
 * thread also encodes 640/960 px JPEGs for [MirrorRelay] (up to 30 / 20 FPS), so a slow analysis never
 * stalls the mirror. The floating overlay lives in this same service.
 */
class ScreenCaptureService : Service() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var visionThread: HandlerThread
    private lateinit var visionHandler: Handler
    private lateinit var captureThread: HandlerThread
    private lateinit var captureHandler: Handler

    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var captureSize: CaptureSize? = null
    private var overlay: OverlayController? = null

    // Capture thread writes [frame] only while [analysisBusy] is false; the vision thread reads it while true.
    private val frame = RgbaFrame()
    private val analysisBusy = AtomicBoolean(false)
    private val pacer = FramePacer(FramePacer.LIVE_INTERVAL_MS)
    // Capture thread only.
    private val relayFrame = RgbaFrame()
    private var lastRelayMs = 0L
    // Vision thread only.
    private val analyzer = DraftFrameAnalyzer(ReferenceMatcher.shared)
    private val tracker = DraftStateTracker()
    private var framesAnalyzed = 0L
    private var lastStatusPushMs = 0L
    private var nonDraftStreak = 0
    private var wasInDraft = false
    private var lastDraftText = ""

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            // The user ended the recording from the system UI (or the token was revoked).
            mainHandler.post { stopLive() }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        visionThread = HandlerThread("slengine-vision", Process.THREAD_PRIORITY_DISPLAY).also { it.start() }
        visionHandler = Handler(visionThread.looper)
        captureThread = HandlerThread("slengine-capture", Process.THREAD_PRIORITY_DISPLAY).also { it.start() }
        captureHandler = Handler(captureThread.looper)
        overlay = OverlayController(this) { stopLive() }
        // Bundled / cached reference vectors first (vision thread), then a network refresh on its own thread.
        val store = ReferenceStore(this)
        visionHandler.post { if (!ReferenceMatcher.shared.isLoaded) store.loadBestAvailable() }
        Thread({ store.refreshFromRemoteIfNeeded() }, "slengine-refs").apply { isDaemon = true }.start()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopLive()
            return START_NOT_STICKY
        }
        if (projection != null) {
            // Already live: just bring the floating window back.
            overlay?.show()
            return START_NOT_STICKY
        }

        // Android 14+: the foreground service must be running before getMediaProjection().
        startAsForeground()

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0
        val data: Intent? = if (Build.VERSION.SDK_INT >= 33) {
            intent?.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(EXTRA_RESULT_DATA)
        }
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val mp = if (data != null) runCatching { mpm.getMediaProjection(resultCode, data) }.getOrNull() else null
        if (mp == null) {
            LiveStatusBus.publish(LiveStatus(isActive = false, text = "Bildschirmaufnahme nicht erlaubt"))
            stopLive()
            return START_NOT_STICKY
        }

        projection = mp
        mp.registerCallback(projectionCallback, mainHandler)
        isRunning = true
        try {
            startCapture(mp)
        } catch (e: RuntimeException) {
            Log.e(TAG, "startCapture failed", e)
            LiveStatusBus.publish(LiveStatus(isActive = false, text = "Aufnahme konnte nicht starten"))
            stopLive()
            return START_NOT_STICKY
        }
        overlay?.show()
        LiveStatusBus.publish(LiveStatus.started())
        // A projection token is single-use: never let the system restart us without one.
        return START_NOT_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        overlay?.onConfigurationChanged()
        // Rotation: mirror at the new orientation so the analyzer always sees an upright frame.
        if (projection != null) captureHandler.post { resizeCaptureIfNeeded() }
    }

    override fun onDestroy() {
        stopLive()
        captureThread.quitSafely()
        visionThread.quitSafely()
        super.onDestroy()
    }

    // ── Capture ──

    private fun currentCaptureSize(): CaptureSize {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val (w, h) = if (Build.VERSION.SDK_INT >= 30) {
            val b = wm.maximumWindowMetrics.bounds
            b.width() to b.height()
        } else {
            val dm = android.util.DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(dm)
            dm.widthPixels to dm.heightPixels
        }
        return CaptureSize.fit(w, h)
    }

    private fun startCapture(mp: MediaProjection) {
        val size = currentCaptureSize()
        val reader = newReader(size)
        imageReader = reader
        captureSize = size
        virtualDisplay = mp.createVirtualDisplay(
            "slengine-capture",
            size.width, size.height, resources.displayMetrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface, null, captureHandler
        )
        MirrorRelay.server.isIngestActive = true
    }

    private fun newReader(size: CaptureSize): ImageReader =
        ImageReader.newInstance(size.width, size.height, PixelFormat.RGBA_8888, 2).also { reader ->
            reader.setOnImageAvailableListener({ onImageAvailable(it) }, captureHandler)
        }

    /** Capture thread. */
    private fun resizeCaptureIfNeeded() {
        val vd = virtualDisplay ?: return
        val size = currentCaptureSize()
        if (size == captureSize) return
        val old = imageReader
        val reader = newReader(size)
        vd.resize(size.width, size.height, resources.displayMetrics.densityDpi)
        vd.surface = reader.surface
        imageReader = reader
        captureSize = size
        old?.setOnImageAvailableListener(null, null)
        old?.close()
        pacer.reset()
    }

    /** Capture thread: feeds the PC mirror and, when paced and idle, the analyzer. */
    private fun onImageAvailable(reader: ImageReader) {
        val image = try {
            reader.acquireLatestImage()
        } catch (e: IllegalStateException) {
            null
        } ?: return
        var analyze = false
        try {
            val now = SystemClock.uptimeMillis()
            val plane = image.planes[0]
            if (MirrorRelay.wantsFrames) {
                val q = MirrorRelay.quality
                if (now - lastRelayMs >= q.intervalMs) {
                    lastRelayMs = now
                    FrameExtractor.fromPlane(plane.buffer, image.width, image.height, plane.rowStride, plane.pixelStride, relayFrame, q.maxLongSide)
                    try {
                        MirrorRelay.encodeAndPush(relayFrame)
                    } catch (e: RuntimeException) {
                        Log.w(TAG, "relay encode failed", e)
                    }
                }
            }
            if (!analysisBusy.get() && pacer.shouldRun(now)) {
                // ~960 px (short side ≥ 670 px), like `extractRGBA(from: sampleBuffer, maxWidth: 960)` on iOS.
                FrameExtractor.fromPlane(plane.buffer, image.width, image.height, plane.rowStride, plane.pixelStride, frame)
                analyze = true
            }
        } finally {
            image.close()
        }
        if (analyze) {
            analysisBusy.set(true)
            visionHandler.post {
                try {
                    analyzeFrame()
                } finally {
                    analysisBusy.set(false)
                }
            }
        }
    }

    /**
     * Vision thread: analyzer + tracker (`processVisionSnapshot` in `SampleHandler.swift`).
     * The map is read by OCR in phase 3; until then the status shows the recognized picks and bans.
     */
    private fun analyzeFrame() {
        framesAnalyzed++
        val now = SystemClock.uptimeMillis()
        val (lockedPicks, lockedBans) = tracker.confirmedExclusions
        val analysis = analyzer.analyze(frame, lockedPicksBySlot = lockedPicks, lockedBanKeys = lockedBans)

        if (analysis.isTransientFlash) return // hold everything through bright flashes
        if (analysis.isDraftScreen) {
            nonDraftStreak = 0
        } else {
            nonDraftStreak = minOf(100, nonDraftStreak + 1)
        }
        // ~3.5 FPS while a draft may be on screen, ~1.2 FPS after 20 non-draft frames (menus, match).
        pacer.intervalMs = if (nonDraftStreak >= 20) IDLE_INTERVAL_MS else FramePacer.LIVE_INTERVAL_MS

        tracker.update(analysis, mapResult = null)

        if (analysis.isDraftScreen) {
            wasInDraft = true
            val p = tracker.currentPreviewSlots
            val status = LiveStatus.draft(
                frame.width, frame.height, framesAnalyzed,
                isBanPhase = analysis.isBanPhase,
                blue = p.bluePicks.map(BrawlerCatalog::displayName),
                red = p.redPicks.map(BrawlerCatalog::displayName),
                bans = p.bans.map(BrawlerCatalog::displayName),
            )
            if (status.text != lastDraftText || now - lastStatusPushMs >= STATUS_PUSH_INTERVAL_MS) {
                lastDraftText = status.text
                lastStatusPushMs = now
                LiveStatusBus.publish(status)
            }
            return
        }

        // Debounce leaving the draft (≥ 28 frames ≈ 5 s) so short flashes never drop the board.
        val debounce = if (wasInDraft) 28 else 6
        if (framesAnalyzed > 1 && nonDraftStreak < debounce) return
        if (framesAnalyzed > 1 && now - lastStatusPushMs < STATUS_PUSH_INTERVAL_MS) return
        if (nonDraftStreak >= debounce) wasInDraft = false
        lastStatusPushMs = now
        lastDraftText = ""
        LiveStatusBus.publish(LiveStatus.waiting(frame.width, frame.height, framesAnalyzed, frame.meanLuma()))
    }

    // ── Stop ──

    private fun stopLive() {
        val wasLive = projection != null
        isRunning = false
        overlay?.hide()
        val vd = virtualDisplay
        val reader = imageReader
        virtualDisplay = null
        imageReader = null
        captureSize = null
        MirrorRelay.server.isIngestActive = false
        // Release on the capture thread so no frame callback runs against a closed reader.
        if (captureThread.isAlive) {
            captureHandler.post {
                reader?.setOnImageAvailableListener(null, null)
                vd?.release()
                reader?.close()
                pacer.reset()
                MirrorRelay.releaseEncoder()
            }
        } else {
            vd?.release()
            reader?.close()
        }
        if (visionThread.isAlive) {
            visionHandler.post {
                framesAnalyzed = 0
                nonDraftStreak = 0
                wasInDraft = false
                lastDraftText = ""
                pacer.intervalMs = FramePacer.LIVE_INTERVAL_MS
                analyzer.resetCache()
                tracker.reset()
            }
        }
        projection?.let {
            it.unregisterCallback(projectionCallback)
            it.stop()
        }
        projection = null
        if (wasLive) LiveStatusBus.publish(LiveStatus.stopped())
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    // ── Foreground notification ──

    private fun startAsForeground() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Live-Erkennung", NotificationManager.IMPORTANCE_LOW)
        )
        val stopIntent = PendingIntent.getService(
            this, 1, Intent(this, ScreenCaptureService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val openIntent = PendingIntent.getActivity(
            this, 2, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_slengine)
            .setContentTitle("Slengine Live aktiv")
            .setContentText("Wechsle zu Brawl Stars – Vorschläge erscheinen im schwebenden Fenster.")
            .setContentIntent(openIntent)
            .addAction(Notification.Action.Builder(null, "Beenden", stopIntent).build())
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        private const val TAG = "SlengineCapture"
        private const val CHANNEL_ID = "slengine_live"
        private const val NOTIFICATION_ID = 47
        private const val STATUS_PUSH_INTERVAL_MS = 2000L
        private const val IDLE_INTERVAL_MS = 850L

        const val ACTION_STOP = "com.slesdrafts.slengine.STOP_LIVE"
        const val EXTRA_RESULT_CODE = "resultCode"
        const val EXTRA_RESULT_DATA = "resultData"

        @Volatile
        var isRunning: Boolean = false
            private set

        fun start(context: Context, resultCode: Int, data: Intent) {
            val intent = Intent(context, ScreenCaptureService::class.java)
                .putExtra(EXTRA_RESULT_CODE, resultCode)
                .putExtra(EXTRA_RESULT_DATA, data)
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            context.startService(Intent(context, ScreenCaptureService::class.java).setAction(ACTION_STOP))
        }
    }
}
