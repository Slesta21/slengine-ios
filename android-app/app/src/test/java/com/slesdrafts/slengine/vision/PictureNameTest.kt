package com.slesdrafts.slengine.vision

import com.slesdrafts.slengine.model.MapCatalog
import com.slesdrafts.slengine.vision.core.RgbaFrame
import com.slesdrafts.slengine.vision.core.SoftText
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Arabic, Korean and Chinese map names cut out of real pictures of the game: a video of the Arabic list, scaled-down Korean lists and one draft each. */
class PictureNameTest {
    private val matcher = MapNameMatcher(TestAssets::renderGameFont)

    @Before fun load() {
        MapCatalog.loadShownNames(File("src/main/assets/map-namen.json").readText())
        MapCatalog.setNamePictures { File("src/main/assets/map-bilder.json").readText() }
    }

    private fun name(file: File): SoftText? {
        val (argb, w, h) = TestAssets.decode(file)
        return SoftText.fromFrame(RgbaFrame().also { it.copyFromArgb(argb, w, h) }, 0.0, w.toDouble(), 0.0, h.toDouble())
    }

    private fun files(lang: String) = TestAssets.screensDir.listFiles()!!.filter { it.name.startsWith("name-$lang-") }.sorted()

    @Test fun namesAreReadAndOthersAreNot() {
        val wrong = ArrayList<String>()
        for (lang in listOf("ar", "ko", "zh", "hans")) for (f in files(lang)) {
            val key = f.name.removePrefix("name-$lang-").removeSuffix(".png").substringBefore("-")
            val map = MapCatalog.defaultMaps.firstOrNull { it.key == key }
            for (mode in listOfNotNull(map?.modeKey, "ANY")) {
                val hit = matcher.match(name(f), mode.takeIf { it != "ANY" }, MapCatalog.defaultMaps)
                println("${f.name} $mode ${hit?.map?.key} ${hit?.score} ${hit?.gap} ${hit?.sure}")
                if (map == null && hit?.sure == true || map != null && (hit?.map?.key != key || !hit.sure)) wrong.add("${f.name} ($mode) -> ${hit?.map?.key} ${hit?.score} ${hit?.gap} ${hit?.sure}")
            }
        }
        assertEquals(emptyList<String>(), wrong)
        assertTrue(files("ar").size >= 37 && files("ko").size >= 27 && files("zh").size >= 38 && files("hans").size >= 70)
    }

    /** Latin and Cyrillic names never look like one of the pictures. */
    @Test fun otherScriptsAreNoPicture() {
        val wrong = ArrayList<String>()
        for (f in files("uk")) name(f)?.picture?.let { p ->
            for ((key, refs) in MapCatalog.namePictures) refs.maxOf(p::similarity).let { if (it > 0.65) wrong.add("${f.name} $key $it") }
        }
        assertEquals(emptyList<String>(), wrong)
    }
}
