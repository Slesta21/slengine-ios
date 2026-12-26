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

    /** Small names from a video of the map list, 27 pixels high and a little blurred: never read as another map. Hideout and Layer Cake come out first but just under the limit at this size; from a real draft and a sharp picture they are read. */
    @Test fun ukrainianNamesFromAVideo() {
        val wrong = ArrayList<String>(); var read = 0; var all = 0
        for (f in TestAssets.screensDir.listFiles()!!.filter { it.name.startsWith("name-uk-") && !it.name.contains("none") }) {
            val key = f.name.removePrefix("name-uk-").removeSuffix(".png").substringBefore("-")
            val mode = MapCatalog.defaultMaps.first { it.key == key }.modeKey
            for (m in listOf(mode, null)) {
                val hit = matcher.match(name(f.name.removePrefix("name-uk-").removeSuffix(".png")), m, MapCatalog.defaultMaps)
                all++
                if (hit != null && hit.map.key != key) wrong.add("$key ($m) -> ${hit.map.key} ${hit.score}") else if (hit?.sure == true) read++
            }
        }
        assertEquals(emptyList<String>(), wrong)
        assertTrue("read $read of $all", read >= all - 4)
    }

    @Test fun otherMapsOfTheGameAreNoOtherMap() {
        val wrong = ArrayList<String>()
        for ((file, mode) in listOf("deepend" to "KNOCKOUT", "newperspective" to "KNOCKOUT", "fourlevels" to "KNOCKOUT", "openzone" to "HOTZONE", "superbeach" to "BRAWLBALL", "openspace" to "GEMGRAB", "guard" to "HEIST", "noexcuses" to "BOUNTY"))
            for (m in listOf(mode, null)) matcher.match(name("none-$file"), m, MapCatalog.defaultMaps)?.takeIf { it.sure }?.let { wrong.add("$file ($m) -> ${it.map.key} ${it.score} ${it.sure}") }
        assertEquals(emptyList<String>(), wrong)
    }

    /** "Поганкова пастка" and "Кришталева аркада" are not in the list; no other map may stand there instead. */
    @Test fun anUnknownNameIsNoOtherMap() {
        for (file in listOf("none1", "none2")) for (m in listOf("GEMGRAB", null))
            assertNull("$file ($m)", matcher.match(name(file), m, MapCatalog.defaultMaps))
    }

    /** The whole map list and two drafts of the game in Russian; maps that are not in the list ("none") must not become another one. */
    @Test fun russianNamesFromTheGame() {
        val wrong = ArrayList<String>(); val files = TestAssets.screensDir.listFiles()!!.filter { it.name.startsWith("name-ru-") }
        assertTrue("${files.size} pictures", files.size >= 70)
        for (f in files) {
            val key = f.name.removePrefix("name-ru-").removeSuffix(".png").substringBefore("-")
            val (argb, w, h) = TestAssets.decode(f)
            val text = SoftText.fromFrame(RgbaFrame().also { it.copyFromArgb(argb, w, h) }, 0.0, w.toDouble(), 0.0, h.toDouble())
            for (m in listOf(MapCatalog.defaultMaps.find { it.key == key }?.modeKey, null).distinct()) {
                val hit = matcher.match(text, m, MapCatalog.defaultMaps)?.takeIf { it.sure }
                if (hit?.map?.key != key.takeIf { it != "none" }) wrong.add("${f.name} ($m) -> ${hit?.map?.key} ${hit?.score}")
            }
        }
        assertEquals(emptyList<String>(), wrong)
    }

    /** The iPhone app gets the same names already drawn. After a change: IOS_NAMES=1 gradle testDebugUnitTest --tests '*CyrillicMapTest*' */
    @Test fun theIPhoneHasTheSameNames() {
        val ios = File("../../ios-app/Resources")
        if (System.getenv("IOS_NAMES") != null) {
            val maps = MapCatalog.defaultMaps.flatMap { m -> MapCatalog.cyrillicNames[m.key].orEmpty().distinct().flatMap { t -> TestAssets.renderGameFont(t)!!.let { it.otherCuts + it } }.map { m to it } }
            File(ios, "map-names-cyrillic.json").writeText(maps.joinToString(",\n", "{\"v\":1,\"maps\":[", "]}") { (m, t) ->
                "{\"k\":\"${m.key}\",\"mo\":\"${m.modeKey}\",\"w\":${t.w},\"h\":${SoftText.H},\"d\":\"${java.util.Base64.getEncoder().encodeToString(t.bytes())}\"}" })
            val latin = MapCatalog.defaultMaps.flatMap { m -> MapCatalog.localNames[m.key].orEmpty().distinct().map { m to TestAssets.renderGameFont(it)!! } }
            File(ios, "map-names-latin.json").writeText(latin.joinToString(",\n", "{\"v\":1,\"maps\":[", "]}") { (m, t) ->
                "{\"k\":\"${m.key}\",\"mo\":\"${m.modeKey}\",\"w\":${t.w},\"h\":${SoftText.H},\"d\":\"${java.util.Base64.getEncoder().encodeToString(t.bytes())}\"}" })
            File("src/main/assets/map-bilder.json").copyTo(File(ios, "map-bilder.json"), overwrite = true)
        }
        // An Android release goes out without the iPhone app's changes.
        org.junit.Assume.assumeTrue(File(ios, "map-names-cyrillic.json").exists())
        val names = File(ios, "map-names-cyrillic.json").readText()
        for (key in MapCatalog.cyrillicNames.keys) assertTrue(key, "\"k\":\"$key\"" in names)
        assertEquals(File("src/main/assets/map-bilder.json").readText(), File(ios, "map-bilder.json").readText())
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

    /** Portuguese draft on "Arco duplo": it was taken for a close call "Undermine", and the map of the last draft stayed. */
    @Test fun latinNamesFromOtherLanguages() {
        val (argb, w, h) = TestAssets.decode(File(TestAssets.screensDir, "name-pt-DOUBLESWOOSH-draft.png"))
        val seen = SoftText.fromFrame(RgbaFrame().also { it.copyFromArgb(argb, w, h) }, 0.0, w.toDouble(), 0.0, h.toDouble())
        for (m in listOf("GEMGRAB", null)) matcher.match(seen, m, MapCatalog.defaultMaps).let { assertTrue("$m ${it?.map?.key} ${it?.score}", it?.map?.key == "DOUBLESWOOSH" && it.sure) }
        val wrong = ArrayList<String>(); val unread = ArrayList<String>()
        for (map in MapCatalog.defaultMaps) for (text in MapCatalog.localNames[map.key].orEmpty() + map.name) for (size in listOf(0f, 18f)) for (m in listOf(map.modeKey, null)) {
            val hit = matcher.match(TestAssets.renderGameFont(text, size), m, MapCatalog.defaultMaps)
            if (hit != null && hit.map.key != map.key && map.key != "SAFERZONE") wrong.add("$text $size $m -> ${hit.map.key} ${hit.score}")
            if (hit?.sure != true && m != null && map.key != "SAFERZONE") unread.add("$text $size ${hit?.score} ${hit?.gap}")
        }
        assertEquals(emptyList<String>(), wrong)
        // "Spadająca gwiazda" small: first, but close to its neighbor; the text reader decides.
        assertTrue("$unread", unread.size <= 1)
    }
}
