package com.slesdrafts.slengine.capture

import kotlin.math.max
import kotlin.math.roundToInt

/** Size of the virtual display the screen is mirrored into. */
data class CaptureSize(val width: Int, val height: Int) {
    companion object {
        /**
         * The analyzer works on a 2000×1397 reference grid, so more than ~2000 px on the long side
         * only costs memory. Keeps the aspect ratio; both sides are even (encoder-friendly).
         */
        const val MAX_LONG_SIDE = 2000

        fun fit(screenWidth: Int, screenHeight: Int, maxLongSide: Int = MAX_LONG_SIDE): CaptureSize {
            require(screenWidth > 0 && screenHeight > 0) { "screen size must be positive" }
            val longSide = max(screenWidth, screenHeight)
            val scale = if (longSide > maxLongSide) maxLongSide.toDouble() / longSide else 1.0
            fun even(v: Double): Int = max(2, (v.roundToInt() / 2) * 2)
            return CaptureSize(even(screenWidth * scale), even(screenHeight * scale))
        }
    }
}
