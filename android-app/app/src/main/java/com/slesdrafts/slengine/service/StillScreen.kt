package com.slesdrafts.slengine.service

/** What to do when no picture has come for a while: first redraw our window, then connect the recording again, ever more rarely. */
class StillScreen {
    enum class Step { NOTHING, REDRAW, RECONNECT }
    private var asked = 0
    private var reconnectAt = 3

    /** To be called every [EVERY_MS]; [silentMs]: time since the last picture. */
    fun next(silentMs: Long): Step {
        if (silentMs < EVERY_MS) { asked = 0; reconnectAt = 3; return Step.NOTHING }
        if (++asked < reconnectAt) return Step.REDRAW
        reconnectAt = asked + minOf(asked * 2, 40)
        return Step.RECONNECT
    }

    companion object { const val EVERY_MS = 700L }
}
