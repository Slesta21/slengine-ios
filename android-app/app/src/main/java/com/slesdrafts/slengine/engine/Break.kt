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

    fun rests(nowMs: Long, opened: Boolean, serverPaused: Boolean) = serverPaused || nowMs < END_MS && !opened

    fun init(c: Context) {
        prefs = c.getSharedPreferences("slengine_break", Context.MODE_PRIVATE).also { opened = it.getBoolean("opened", false) }
        look()
    }

    fun look() { on.value = rests(System.currentTimeMillis(), opened, SlesdraftsApp.isPaused) }

    /** The answer of the server to this app. */
    fun answered(open: Boolean) {
        if (prefs == null) return
        if (opened != open) {
            opened = open
            prefs?.edit()?.putBoolean("opened", open)?.apply()
        }
        look()
    }
}
