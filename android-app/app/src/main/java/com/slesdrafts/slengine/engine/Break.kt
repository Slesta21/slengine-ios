package com.slesdrafts.slengine.engine

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The whole app, above all the overlay, rests until [END_MS]. The server switch (`sd_schalter`) decides: a normal answer
 * opens the app earlier, "paused" closes it again. After [END_MS] only the server can still pause it.
 */
object Break {
    /** 5 January 2027, 00:00 in Germany. */
    const val END_MS = 1_799_103_600_000L

    private val on = MutableStateFlow(false)
    val active: StateFlow<Boolean> get() = on
    private var prefs: SharedPreferences? = null
    @Volatile private var opened = false
    private var yes = 0
    private var lastYesMs = 0L
    /** A server that just woke up lets single requests through before it has read its switch: one "yes" is not enough. */
    const val YES_NEEDED = 3
    const val YES_APART_MS = 2_000L

    fun rests(nowMs: Long, opened: Boolean, serverPaused: Boolean) = serverPaused || nowMs < END_MS && !opened

    fun init(c: Context) {
        prefs = c.getSharedPreferences("slengine_break", Context.MODE_PRIVATE).also { opened = it.getBoolean("opened", false) }
        yes = 0
        look()
    }

    fun look() { on.value = rests(System.currentTimeMillis(), opened, SlesdraftsApp.isPaused) }

    /** The answer of the server to this app. */
    @Synchronized fun answered(open: Boolean, nowMs: Long = System.currentTimeMillis()) {
        if (prefs == null) return
        if (!open) yes = 0
        else if (!opened && (yes == 0 || nowMs - lastYesMs >= YES_APART_MS)) {
            yes++
            lastYesMs = nowMs
        }
        val now = open && (opened || yes >= YES_NEEDED)
        if (opened != now) {
            opened = now
            prefs?.edit()?.putBoolean("opened", now)?.apply()
        }
        look()
    }
}
