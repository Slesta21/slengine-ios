package com.slesdrafts.slengine.vision

import com.slesdrafts.slengine.model.MapCatalog
import com.slesdrafts.slengine.vision.core.RgbaFrame
import com.slesdrafts.slengine.vision.core.SoftText
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Map names cut out of real pictures of the game in Ukrainian. */
class CyrillicMapTest {
    private val matcher = MapNameMatcher(TestAssets::renderGameFont)

    @Before fun load() = MapCatalog.loadShownNames(File("src/main/assets/map-namen.json").readText())

    private fun name(file: String): SoftText {
        val (argb, w, h) = TestAssets.decode(File(TestAssets.screensDir, "name-uk-$file.png"))
        return SoftText.fromFrame(RgbaFrame().also { it.copyFromArgb(argb, w, h) }, 0.0, w.toDouble(), 0.0, h.toDouble())!!
    }

    @Test fun ukrainianNamesAreRead() {
        for ((file, mode) in listOf("HARDROCKMINE" to "GEMGRAB", "UNDERMINE" to "GEMGRAB", "GEMFORT" to "GEMGRAB", "DOUBLESWOOSH" to "GEMGRAB", "SNEAKYFIELDS" to "BRAWLBALL"))
            for (m in listOf(mode, null)) {
                val hit = matcher.match(name(file), m, MapCatalog.defaultMaps)
                assertEquals("$file ($m)", file, hit?.map?.key)
                assertTrue("$file ($m) ${hit!!.score} ${hit.gap}", hit.sure)
            }
    }

    /** "Поганкова пастка" and "Кришталева аркада" are not in the list; no other map may stand there instead. */
    @Test fun anUnknownNameIsNoOtherMap() {
        for (file in listOf("none1", "none2")) for (m in listOf("GEMGRAB", null))
            assertNull("$file ($m)", matcher.match(name(file), m, MapCatalog.defaultMaps))
    }

    /** Every Russian name leads to its own map, also written small. */
    @Test fun russianNamesDoNotMixUp() {
        val wrong = ArrayList<String>()
        for (map in MapCatalog.defaultMaps) for (text in MapCatalog.cyrillicNames[map.key].orEmpty()) for (size in listOf(16f, 18f, 20f, 23f, 26f)) {
            val hit = matcher.match(TestAssets.renderGameFont(text, size), map.modeKey, MapCatalog.defaultMaps)
            if (hit?.map?.key != map.key) wrong.add("$text $size -> ${hit?.map?.name} ${hit?.score} ${hit?.gap}")
        }
        assertEquals(emptyList<String>(), wrong)
    }
}
