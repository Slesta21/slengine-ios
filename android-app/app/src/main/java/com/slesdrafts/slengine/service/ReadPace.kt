package com.slesdrafts.slengine.service

/**
 * How often the picture and the map name are read. Reading costs battery and makes the phone warm beside the game, so it is
 * only fast while something can change. Pure Kotlin, unit tested.
 */
class ReadPace {
    /** Android reports that the phone is getting hot. */
    @Volatile var hot = false
    private var state: Any? = null
    private var changedMs = 0L
    private var mapTries = 0

    // One accelerated follow-up per pending lock. A stuck, low-confidence slot
    // cannot run the recognizer continuously at the confirmation rate.
    private var waiting = false
    @Volatile private var fastLook = false
    fun pendingLock(pending: Boolean) {
        fastLook = pending && !waiting && !hot
        waiting = pending
    }
    val confirming: Boolean get() = fastLook && !hot
    fun pictureTaken() { fastLook = false }

    fun wakeDelay(interval: Long, elapsed: Long, swiping: Boolean): Long = when {
        confirming -> (interval - elapsed).coerceAtLeast(16L)
        swiping -> interval
        else -> maxOf(400L, interval)
    }

    /** For every draft picture: what is known now. Any change makes the reading fast again. */
    fun known(what: Any?, nowMs: Long) {
        if (what != state) { state = what; changedMs = nowMs }
    }

    /** Pause between two pictures. [banScreen]: may be the next draft, which is recognized by several pictures in a row. */
    fun pictureMs(nonDraft: Int, finished: Boolean, banScreen: Boolean, mapKnown: Boolean, nowMs: Long): Long {
        val ms = when {
            nonDraft >= 80 -> 1_500L
            nonDraft >= 20 -> 850L
            nonDraft > 0 || !mapKnown -> FAST_MS
            finished && !banScreen -> 600L
            confirming && !finished && !banScreen -> CONFIRM_MS
            nowMs - changedMs >= QUIET_MS && !finished -> 320L
            else -> FAST_MS
        }
        return if (hot) ms * 2 else ms
    }

    /** Pause between two readings of the map name; [searching]: not known, or a new draft. The text reader is the most expensive step of all. */
    fun mapTextMs(searching: Boolean): Long {
        val ms = when {
            !searching -> 15_000L
            mapTries < UNREADABLE -> 900L
            mapTries < 2 * UNREADABLE -> 2_500L
            else -> 6_000L
        }
        return if (hot && searching) ms * 2 else ms
    }

    fun mapTried(found: Boolean) { mapTries = if (found) 0 else mapTries + 1 }
    fun draftGone() { mapTries = 0; pendingLock(false) }

    /** Read often enough without a result: most likely the game is not in English. */
    val mapUnreadable: Boolean get() = mapTries >= UNREADABLE

    companion object {
        const val CONFIRM_MS = 65L
        const val FAST_MS = 190L
        const val QUIET_MS = 4_000L
        const val UNREADABLE = 6
    }
}
