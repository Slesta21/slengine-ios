package com.slesdrafts.slengine.vision

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Size of the live capture surface. 960 px on the long side (like iOS) is enough on tablets, but on
 * flat phones (20:9) the draft would only be ~430 px high and the small portraits stop matching.
 * So the short side is kept at ≥ [MIN_SHORT_SIDE] px, with the long side capped at [MAX_LONG_SIDE].
 */
object LiveCaptureSize {
    const val BASE_LONG_SIDE = 960
    const val MIN_SHORT_SIDE = 670.0
    const val MAX_LONG_SIDE = 1600

    /** Even dimensions (video encoders and some virtual displays dislike odd sizes). */
    fun fit(width: Int, height: Int): Pair<Int, Int> {
        val longSide = max(width, height).toDouble()
        val shortSide = min(width, height).toDouble()
        val wanted = min(MAX_LONG_SIDE.toDouble(), max(BASE_LONG_SIDE.toDouble(), MIN_SHORT_SIDE * longSide / shortSide))
        val scale = min(1.0, wanted / longSide)
        val w = max(160, ((width * scale).roundToInt() / 2) * 2)
        val h = max(160, ((height * scale).roundToInt() / 2) * 2)
        return w to h
    }
}
