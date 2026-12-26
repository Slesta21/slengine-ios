package com.slesdrafts.slengine.vision

import com.slesdrafts.slengine.model.DraftMapInfo
import com.slesdrafts.slengine.model.MapCatalog
import com.slesdrafts.slengine.vision.core.SoftText

/**
 * Port of `lvMapWeich` (website Build 867): compares the map name on screen with every map of the mode, written in
 * the game font. Russian and Ukrainian names are compared too: the text reader knows no Cyrillic letters. Arabic, Korean and Chinese (traditional) ones are compared as pictures. The mode comes from the color of the header box; without it all maps are compared.
 * [render] draws a name in the game font (Android canvas in the app, AWT in the tests).
 */
class MapNameMatcher(private val render: (String) -> SoftText?) {
    /** [sure] = clear enough to use without OCR. */
    class Hit(val map: DraftMapInfo, val score: Double, val gap: Double, val sure: Boolean)

    private val refs = HashMap<String, SoftText?>()

    fun match(name: SoftText?, modeKey: String?, maps: List<DraftMapInfo> = MapCatalog.maps): Hit? {
        if (name == null || maps.isEmpty()) return null
        val latin = latin(name, modeKey, maps)
        if (latin?.sure == true) return latin
        val cyrillic = cyrillic(name, modeKey, maps)
        if (cyrillic?.sure == true) return cyrillic
        pictured(name, modeKey, maps)?.let { return it }
        // To this comparison "Потайні поля" looks 83 % like "Pinball Dreams". A name that looks even more like a Cyrillic one is no close call.
        return latin?.takeIf { cyrillic == null || cyrillic.score < it.score }
    }

    /** The best Cyrillic name. Right ones reach 0.91 and more with 0.11 to the next map; wrong and foreign ones at most 0.86. */
    private fun cyrillic(name: SoftText, modeKey: String?, maps: List<DraftMapInfo>): Hit? {
        val names = MapCatalog.cyrillicNames
        val scores = maps.filter { modeKey == null || it.modeKey == modeKey }.mapNotNull { m ->
            names[m.key]?.mapNotNull { t -> refs.getOrPut(t) { render(t) }?.let { r -> (r.otherCuts + r).maxOf(name::similarity) } }?.maxOrNull()?.let { m to it }
        }.sortedByDescending { it.second }
        val (map, s) = scores.firstOrNull() ?: return null
        val gap = s - (scores.getOrNull(1)?.second ?: 0.0)
        return Hit(map, s, gap, s > 0.885 && gap > 0.06 || s > 0.87 && gap > 0.1)
    }

    /** The Arabic, Korean or Chinese name that surely stands there. Right ones reach 0.84 and more, 0.19 ahead; maps that are not in the list at most 0.77. */
    private fun pictured(name: SoftText, modeKey: String?, maps: List<DraftMapInfo>): Hit? {
        val names = MapCatalog.namePictures
        if (names.isEmpty()) return null
        val seen = name.picture ?: return null
        val scores = maps.filter { modeKey == null || it.modeKey == modeKey }
            .mapNotNull { m -> names[m.key]?.maxOfOrNull(seen::similarity)?.let { m to it } }.sortedByDescending { it.second }
        val (map, s) = scores.firstOrNull() ?: return null
        val gap = s - (scores.getOrNull(1)?.second ?: 0.0)
        return if (s > 0.79 && gap > 0.2 || s > 0.88 && gap > 0.12) Hit(map, s, gap, true) else null
    }

    /** Wrong names came up to 0.90 in English alone, right ones are above 0.93: then the other languages are not needed. */
    private fun latin(name: SoftText, modeKey: String?, maps: List<DraftMapInfo>): Hit? =
        latin(name, modeKey, maps, false)?.takeIf { it.sure && it.score > 0.93 } ?: latin(name, modeKey, maps, true)

    private fun latin(name: SoftText, modeKey: String?, maps: List<DraftMapInfo>, everyLanguage: Boolean): Hit? {
        val ofMode = if (modeKey != null) maps.filter { it.modeKey == modeKey } else emptyList()
        var best: DraftMapInfo? = null
        var s1 = -1.0
        var s2 = 0.0
        val scores = ArrayList<Pair<DraftMapInfo, Double>>()
        for (m in ofMode.ifEmpty { maps }) {
            // Also the names of the other languages: "Arco duplo" looks more like "Undermine" than like any other English name.
            val s = (listOf(MapCatalog.displayName(m.key, m.name)) + if (everyLanguage) MapCatalog.localNames[m.key].orEmpty() else emptyList())
                .mapNotNull { t -> refs.getOrPut(t) { render(t) }?.let(name::similarity) }.maxOrNull() ?: continue
            scores.add(m to s)
            if (s > s1) { s2 = maxOf(s1, 0.0); s1 = s; best = m } else if (s > s2) s2 = s
        }
        scores.sortByDescending { it.second }
        // "Safe Zone" and "Safe(r) Zone" look alike in small letters, but one of them is hardly ever played.
        var b = best ?: return null
        val twins = scores.filter { it.second > s1 - 0.12 }
        val played = twins.maxOf { it.first.gamesCount }
        val common = twins.filter { it.first.gamesCount * 20 >= played }
        if (common.size < twins.size && common.first().second > s1 - 0.03) {
            b = common.first().first
            s1 = common.first().second
            s2 = maxOf(common.getOrNull(1)?.second ?: 0.0, scores.filter { it !in twins }.maxOfOrNull { it.second } ?: 0.0)
        }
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
