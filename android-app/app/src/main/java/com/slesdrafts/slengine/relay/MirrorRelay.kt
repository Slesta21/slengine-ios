package com.slesdrafts.slengine.relay

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import java.io.ByteArrayOutputStream

/**
 * App-wide owner of the PC Wi-Fi mirror (iOS: `WiFiStreamRelayServer` + the toggle in
 * `BroadcastControlCard`). The server runs while the switch is on; frames only flow while live
 * recognition records the screen.
 */
object MirrorRelay {
    private const val PREFS = "slengine.relay"
    private const val KEY_ENABLED = "enabled.v1"
    private const val KEY_QUALITY = "slengine.relay.quality.v1"

    private val main = Handler(Looper.getMainLooper())
    private val listeners = LinkedHashSet<(MirrorRelayServer.State) -> Unit>()
    val server = MirrorRelayServer().apply {
        onStateChange = { s -> main.post { listeners.toList().forEach { it(s) } } }
    }

    @Volatile var isEnabled = false
        private set

    @Volatile var quality: RelayQualityProfile = RelayQualityProfile.SMOOTH30
        private set

    /** True when the capture service should encode frames. */
    val wantsFrames: Boolean get() = isEnabled && server.state.isRunning

    fun restore(context: Context) {
        val p = prefs(context)
        quality = RelayQualityProfile.from(p.getString(KEY_QUALITY, null))
        if (p.getBoolean(KEY_ENABLED, false) && !isEnabled) setEnabled(context, true)
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        isEnabled = enabled
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
        // Sockets are blocking calls: never on the main thread.
        Thread({ if (enabled) server.start() else server.stop() }, "slengine-relay-toggle").start()
    }

    fun restart() {
        Thread({ server.restart() }, "slengine-relay-toggle").start()
    }

    fun setQuality(context: Context, q: RelayQualityProfile) {
        quality = q
        prefs(context).edit().putString(KEY_QUALITY, q.raw).apply()
    }

    fun observe(l: (MirrorRelayServer.State) -> Unit) {
        listeners += l
        l(server.state)
    }

    fun remove(l: (MirrorRelayServer.State) -> Unit) {
        listeners -= l
    }

    // ── Encoding (relay thread) ──

    private val jpegOut = ByteArrayOutputStream(64 * 1024)

    /**
     * Scales the captured frame ([width]×[height] inside a possibly row-padded [bitmap]) to the profile's
     * long side (640 / 960 px), encodes it as JPEG and hands it to the server. Relay thread only.
     */
    fun encodeAndPush(bitmap: Bitmap, width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        val q = quality
        val scale = minOf(1.0, q.maxLongSide.toDouble() / maxOf(width, height))
        val tw = maxOf(1, (width * scale).toInt())
        val th = maxOf(1, (height * scale).toInt())
        val src = if (bitmap.width != width || bitmap.height != height) Bitmap.createBitmap(bitmap, 0, 0, width, height) else bitmap
        val scaled = if (tw != width || th != height) Bitmap.createScaledBitmap(src, tw, th, true) else src
        try {
            jpegOut.reset()
            if (scaled.compress(Bitmap.CompressFormat.JPEG, q.jpegQuality, jpegOut)) {
                server.pushJpeg(jpegOut.toByteArray())
            }
        } finally {
            if (scaled !== bitmap && scaled !== src) scaled.recycle()
            if (src !== bitmap) src.recycle()
        }
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
