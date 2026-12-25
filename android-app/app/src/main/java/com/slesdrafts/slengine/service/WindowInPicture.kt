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

        /**
         * How alike the two patterns are (correlation of the brightness). Counting dark and light places apart left most
         * places over the dark red and blue teams undecided. On a real draft: 0.97 with the window, at most 0.16 without.
         */
        fun vote(window: IntArray, picture: IntArray): Boolean? {
            var n = 0; var light = 0
            var sa = 0.0; var sb = 0.0; var saa = 0.0; var sbb = 0.0; var sab = 0.0
            for (i in window.indices) {
                if (window[i] ushr 24 < 230) continue
                val a = luma(window[i]).toDouble()
                val b = luma(picture[i]).toDouble()
                if (a > 150) light++
                n++; sa += a; sb += b; saa += a * a; sbb += b * b; sab += a * b
            }
            if (n < 230 || light < 30) return null
            val va = saa / n - sa / n * (sa / n)
            val vb = sbb / n - sb / n * (sb / n)
            // An even area (loading screen) says nothing.
            if (va < 20 || vb < 20) return null
            val alike = (sab / n - sa / n * (sb / n)) / kotlin.math.sqrt(va * vb)
            return if (alike >= 0.6) true else if (alike <= 0.35) false else null
        }

        private fun luma(c: Int) = ((c shr 16 and 255) * 299 + (c shr 8 and 255) * 587 + (c and 255) * 114) / 1000
    }
}
