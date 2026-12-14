package com.slesdrafts.slengine.live

import android.os.Handler
import android.os.Looper
import java.util.concurrent.CopyOnWriteArrayList

/**
 * In-process status channel from the capture service to the overlay and the main screen.
 * Replaces the loopback IPC of the iOS app: everything runs in one app process here.
 * Listeners are always called on the main thread.
 */
object LiveStatusBus {
    @Volatile
    var latest: LiveStatus = LiveStatus.IDLE
        private set

    private val listeners = CopyOnWriteArrayList<(LiveStatus) -> Unit>()
    private val main by lazy { Handler(Looper.getMainLooper()) }

    fun publish(status: LiveStatus) {
        latest = status
        main.post { listeners.forEach { it(status) } }
    }

    /** Adds [listener] and immediately calls it with the latest status (on the main thread). */
    fun observe(listener: (LiveStatus) -> Unit) {
        listeners.add(listener)
        main.post { if (listeners.contains(listener)) listener(latest) }
    }

    fun remove(listener: (LiveStatus) -> Unit) {
        listeners.remove(listener)
    }
}
