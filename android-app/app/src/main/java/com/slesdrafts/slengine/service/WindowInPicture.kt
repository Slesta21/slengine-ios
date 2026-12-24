package com.slesdrafts.slengine.service

/**
 * Is our own window in the recorded picture? If the user lets Android record only the game, it is not, but Android
 * does not say which of the two was chosen. So the window is drawn once more and compared with the picture.
 */
class WindowInPicture {
    /** null: not known yet. The choice holds as long as the recording runs. */
    @Volatile var answer: Boolean? = null
        private set
    private var yes = 0
    private var no = 0

    /** [window]: our window drawn by itself (ARGB), [picture]: the same area of the recording, same size. */
    fun compare(window: IntArray, picture: IntArray) {
        if (answer != null) return
        when (vote(window, picture)) {
            true -> { yes++; no = 0 }
            false -> { no++; yes = 0 }
            null -> return
        }
        if (yes >= VOTES) answer = true
        if (no >= VOTES + 2) answer = false
    }

    companion object {
        private const val VOTES = 3

        /** Light texts and dark surfaces are judged apart: a dark screen alone looks like our dark surfaces. */
        fun vote(window: IntArray, picture: IntArray): Boolean? {
            var dark = 0; var darkSame = 0; var light = 0; var lightSame = 0
            for (i in window.indices) {
                if (window[i] ushr 24 < 230) continue
                val a = luma(window[i])
                val b = luma(picture[i])
                if (a < 60) { dark++; if (b < 110) darkSame++ } else if (a > 150) { light++; if (b > 95) lightSame++ }
            }
            if (dark < 200 || light < 30) return null
            val d = darkSame.toDouble() / dark
            val l = lightSame.toDouble() / light
            return when {
                d >= 0.85 && l >= 0.6 -> true
                d <= 0.6 || l <= 0.15 -> false
                else -> null
            }
        }

        private fun luma(c: Int) = ((c shr 16 and 255) * 299 + (c shr 8 and 255) * 587 + (c and 255) * 114) / 1000
    }
}
