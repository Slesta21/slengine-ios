package com.slesdrafts.slengine.model

import com.slesdrafts.slengine.BuildConfig

/**
 * The same code makes two apps (build with SLES_EDITION=frost): Slengine and "Slengine Frost" by Articuno227, with its own
 * name, icon, colours and release. Everything that differs asks here.
 */
object Edition {
    const val FROST = BuildConfig.FROST
    const val NAME = if (FROST) "Slengine Frost" else "Slengine"
    /** Release on GitHub, file in it, and how the server sees the app: so one of the two can be stopped alone. */
    const val RELEASE = if (FROST) "frost-latest" else "android-latest"
    const val FILE = if (FROST) "Slengine-Frost.apk" else "Slengine.apk"
    const val SERVER = if (FROST) "android-frost" else "android"
    val firstLook = if (FROST) OverlayStyle.FROST else OverlayStyle.KLASSISCH

    /** Puts the name of this app into a text about the app itself (not about the Slengine that rates). */
    fun named(text: String) = if (FROST) text.replace("Slengine", NAME) else text
}
