package com.slesdrafts.slengine.service

/**
 * Hides the floating window while the match plays: some seconds after the draft is over nothing of ours is on the screen,
 * until the next one. The screen between draft and match ("Final preparation") looks like a draft in some pictures and not
 * in others; so once all picks are known, only a new draft brings the window back.
 */
class MatchHiding {
    var hidden = false
        private set
    private var seen = false
    private var goneSince = -1L
    private var back = 0
    private var backSince = 0L

    /** For every picture that was read; [draft]: a draft on a known map, [complete]: all picks known, [named]: the map
     * name was read since the draft came back. A fight can look like a draft, but names no map. True when [hidden] changed. */
    fun picture(draft: Boolean, complete: Boolean, nowMs: Long, on: Boolean, named: Boolean = true): Boolean {
        val before = hidden
        if (draft && !complete) {
            seen = true
            goneSince = -1L
            // One odd picture in the middle of a fight must not bring it back.
            if (++back == 1) backSince = nowMs
            // No fight looks like a draft for this long: a name that cannot be read must not hide the whole draft.
            if (back >= 2 && (named || nowMs - backSince >= UNNAMED_MS)) hidden = false
            return hidden != before
        }
        back = 0
        if (!on) hidden = false
        else if (seen && !hidden) {
            if (goneSince < 0L && !draft) goneSince = nowMs
            if (goneSince >= 0L && nowMs - goneSince >= HIDE_MS) hidden = true
        }
        return hidden != before
    }

    /** Asked back by hand: stays until the next draft is over. */
    fun show(): Boolean {
        val before = hidden
        hidden = false
        seen = false
        goneSince = -1L
        return before
    }

    companion object {
        /** Long enough to read the result, and to look at a profile in the middle of a draft. */
        const val HIDE_MS = 6_000L
        const val UNNAMED_MS = 12_000L
    }
}
