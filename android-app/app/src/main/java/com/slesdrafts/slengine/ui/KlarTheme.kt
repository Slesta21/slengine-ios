package com.slesdrafts.slengine.ui

/**
 * "Klar" colors, 1:1 from `ios-app/Slengine/Theme/SlesdraftsTheme.swift`.
 * Flat surfaces only: no gradients anywhere.
 */
object KlarTheme {
    const val BACKGROUND: Int = 0xFF000000.toInt()
    const val SURFACE: Int = 0xFF0C0C0C.toInt()
    const val SURFACE_ELEVATED: Int = 0xFF161616.toInt()
    /** white @ 10 % */
    const val HAIRLINE: Int = 0x1AFFFFFF
    /** white @ 18 % */
    const val HAIRLINE_STRONG: Int = 0x2EFFFFFF

    const val TEXT_PRIMARY: Int = 0xFFFAFAFA.toInt()
    const val TEXT_SECONDARY: Int = 0xFFA1A1AA.toInt()
    const val TEXT_MUTED: Int = 0xFF71717A.toInt()

    const val GREEN: Int = 0xFF3ECF8E.toInt()
    const val BLUE: Int = 0xFF5B9DFF.toInt()
    const val RED: Int = 0xFFFF6B81.toInt()
    const val YELLOW: Int = 0xFFFFC94D.toInt()
}
