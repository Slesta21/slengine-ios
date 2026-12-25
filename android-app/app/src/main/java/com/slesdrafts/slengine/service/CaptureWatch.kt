package com.slesdrafts.slengine.service

/**
 * Follows the recording from the picture to the draft, so that a device on which something does not work says what it is
 * instead of just staying silent. No pictures and no names are kept, only counts.
 */
class CaptureWatch {
    enum class Problem { NONE, NO_PICTURE, BLACK, UNREADABLE }

    private var startMs = 0L
    private var lastPictureMs = 0L
    private var blackSinceMs = 0L
    private var failures = 0
    var pictures = 0; private set
    var drafts = 0; private set
    var lastError = ""; private set

    @Synchronized fun start(nowMs: Long) {
        startMs = nowMs; lastPictureMs = nowMs; blackSinceMs = 0L; failures = 0; pictures = 0; drafts = 0; lastError = ""
    }

    /** A picture was read. [black]: nothing on it but black, our own window aside. */
    @Synchronized fun picture(nowMs: Long, black: Boolean, draft: Boolean) {
        pictures++
        if (draft) drafts++
        lastPictureMs = nowMs
        failures = 0
        if (!black) blackSinceMs = 0L else if (blackSinceMs == 0L) blackSinceMs = nowMs
    }

    /** Android sent a picture that could not be used. */
    @Synchronized fun failed(nowMs: Long, why: String) {
        lastPictureMs = nowMs
        failures++
        lastError = why
    }

    @Synchronized fun problem(nowMs: Long): Problem = when {
        startMs == 0L -> Problem.NONE
        failures >= 5 -> Problem.UNREADABLE
        nowMs - lastPictureMs > SILENT_MS -> Problem.NO_PICTURE
        // A game that is starting is black for a moment too.
        blackSinceMs != 0L && nowMs - blackSinceMs > BLACK_MS -> Problem.BLACK
        else -> Problem.NONE
    }

    companion object {
        const val SILENT_MS = 8_000L
        const val BLACK_MS = 6_000L

        /** True if a grid of points outside [skip] (left, top, right, bottom in 0…1) shows nothing but black. */
        fun isBlack(argb: IntArray, w: Int, h: Int, skip: List<FloatArray>): Boolean {
            if (w < 40 || h < 40 || argb.size < w * h) return false
            var seen = 0
            for (gy in 1..24) for (gx in 1..24) {
                val fx = gx / 25f
                val fy = gy / 25f
                if (skip.any { fx > it[0] - .01f && fx < it[2] + .01f && fy > it[1] - .01f && fy < it[3] + .01f }) continue
                val c = argb[(fy * h).toInt() * w + (fx * w).toInt()]
                if (((c shr 16) and 255) > 14 || ((c shr 8) and 255) > 14 || (c and 255) > 14) return false
                seen++
            }
            return seen > 60
        }

        /**
         * Copies the rows of a recorded picture. Some devices leave out the padding after the last row; reading the buffer
         * in one piece then fails for every single picture.
         */
        fun copyRows(from: java.nio.ByteBuffer, rowStride: Int, pixelStride: Int, w: Int, h: Int, to: IntArray) {
            val b = from.duplicate().order(java.nio.ByteOrder.LITTLE_ENDIAN)
            val base = from.position()
            for (y in 0 until h) for (x in 0 until w) {
                val at = base + y * rowStride + x * pixelStride
                if (at + 4 > b.limit()) return
                val v = b.getInt(at) // R G B A in memory
                to[y * w + x] = (v and 0xFF00FF00.toInt()) or ((v and 255) shl 16) or ((v shr 16) and 255)
            }
        }
    }
}
