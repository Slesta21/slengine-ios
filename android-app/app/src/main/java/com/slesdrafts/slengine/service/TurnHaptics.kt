package com.slesdrafts.slengine.service

import com.slesdrafts.slengine.model.OverlayHudState

internal class TurnHaptics {
    private var map: String? = null
    private var pick: String? = null
    private var lastPulse = 0L

    fun update(s: OverlayHudState, visible: Boolean, now: Long): Int {
        val draft = s.snapshot
        if (!s.isLiveActive || draft == null || !draft.isMyOwnPickTurn || !draft.fitsOrder) {
            map = null
            pick = null
            return 0
        }
        val start = map != draft.mapKey
        map = draft.mapKey
        val previous = pick
        if (start) pick = null
        // A missing answer or a provisional reply isn't a new engine decision.
        s.evaluation?.takeIf { it.mapKey == map && it.activeTeam == draft.currentTurnTeam }
            ?.without(draft)?.picks?.firstOrNull()?.let { pick = it.key }
        if (!visible || !s.settings.turnHaptics || s.settings.reduceMotion || s.notice?.blocking == true) return 0
        val pulses = when {
            start -> 1
            previous != null && pick != previous && now - lastPulse >= 900L -> 2
            else -> return 0
        }
        lastPulse = now
        return pulses
    }
}
