package com.slesdrafts.slengine.capture

/**
 * Decides which captured frames get analyzed. Frames in between are dropped right away,
 * so the vision thread never queues up work (same idea as `lastVisionTimestamp` in
 * `SampleHandler.swift`).
 */
class FramePacer(intervalMs: Long) {
    /** Set from the vision thread, read on the capture thread. */
    @Volatile var intervalMs: Long = intervalMs
    private var lastRunMs: Long = Long.MIN_VALUE

    /** @return true if a frame arriving at [nowMs] should be analyzed. */
    fun shouldRun(nowMs: Long): Boolean {
        if (lastRunMs != Long.MIN_VALUE && nowMs - lastRunMs < intervalMs) return false
        lastRunMs = nowMs
        return true
    }

    fun reset() {
        lastRunMs = Long.MIN_VALUE
    }

    companion object {
        /** ~3.5 FPS analysis while live. */
        const val LIVE_INTERVAL_MS = 285L
    }
}
