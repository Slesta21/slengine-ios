package com.slesdrafts.slengine.vision

import com.slesdrafts.slengine.model.DraftMapInfo
import com.slesdrafts.slengine.model.MapCatalog
import com.slesdrafts.slengine.vision.core.SoftText

/**
 * Port of `lvMapWeich` (website Build 867): compares the map name on screen with every map of the mode, written in
 * the game font. The mode comes from the color of the header box; without it all maps are compared.
 * [render] draws a name in the game font (Android canvas in the app, AWT in the tests).
 */
class MapNameMatcher(private val render: (String) -> SoftText?) {
    /** [sure] = clear enough to use without OCR. */
    class Hit(val map: DraftMapInfo, val score: Double, val gap: Double, val sure: Boolean)

    private val refs = HashMap<String, SoftText?>()

    fun match(name: SoftText?, modeKey: String?, maps: List<DraftMapInfo> = MapCatalog.maps): Hit? {
        if (name == null || maps.isEmpty()) return null
        val ofMode = if (modeKey != null) maps.filter { it.modeKey == modeKey } else emptyList()
        var best: DraftMapInfo? = null
        var s1 = -1.0
        var s2 = 0.0
        for (m in ofMode.ifEmpty { maps }) {
            val text = MapCatalog.displayName(m.key, m.name)
            val ref = refs.getOrPut(text) { render(text) } ?: continue
            val s = name.similarity(ref)
            if (s > s1) { s2 = maxOf(s1, 0.0); s1 = s; best = m } else if (s > s2) s2 = s
        }
        val b = best ?: return null
        val gap = s1 - s2
        return when {
            s1 > 0.87 && gap > 0.05 -> Hit(b, s1, gap, true)
            // Android addition: slightly blurred small captures, but far ahead of every other map of the mode.
            s1 > 0.84 && gap > 0.10 -> Hit(b, s1, gap, true)
            s1 > 0.83 && gap > 0.028 -> Hit(b, s1, gap, false)
            else -> null
        }
    }
}
