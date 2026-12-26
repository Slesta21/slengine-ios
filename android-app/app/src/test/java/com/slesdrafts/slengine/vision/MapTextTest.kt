package com.slesdrafts.slengine.vision

import com.slesdrafts.slengine.model.MapCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MapTextTest {
    private fun read(text: String, mode: String?) = MapOcrRecognizer().matchMapFromLines(listOf(text), mode)?.map?.key

    @Test fun englishNamesAlsoWithReadingMistakes() {
        for (m in MapCatalog.maps) if (m.key != "SAFERZONE") assertEquals(m.key, read(m.name.uppercase(), m.modeKey))
        assertEquals("SNEAKYFIELDS", read("SNEAKV FIELOS", "BRAWLBALL"))
        assertEquals("KABOOMCANYON", read("KAB00M CANY0N", "HEIST"))
        assertEquals("HIDEOUT", read("HIDE0UT", "BOUNTY"))
    }

    @Test fun namesOfTheGameInOtherLanguages() {
        for (m in MapCatalog.maps) for (name in MapCatalog.localNames[m.key].orEmpty()) for (mode in if (name.filter { it.isLetter() }.length < 6) listOf(m.modeKey) else listOf(m.modeKey, null)) {
            assertEquals(name, m.key, read(name, mode))
            assertEquals(name, m.key, read(name.uppercase(), mode))
            // One letter misread
            if (name.length > 6) assertEquals(name, m.key, read(name.replaceRange(2, 3, "x"), mode))
        }
        assertEquals("UNDERMINE", MapOcrRecognizer().matchMapFromLines(listOf("JUWELENJAGD", "Erzgrube"), "GEMGRAB")?.map?.key)
        assertEquals("DOUBLESWOOSH", read("Cifte Tantana", "GEMGRAB"))
        assertNull("another mode", read("Erzgrube", "HEIST"))
    }

    /** The window names the map in the app language; reading and the server stay with the English name. */
    @Test fun theMapIsShownInTheAppLanguage() {
        MapCatalog.loadShownNames(java.io.File("src/main/assets/map-namen.json").readText())
        val before = com.slesdrafts.slengine.model.SlesLang.current
        try {
            for ((lang, name) in listOf("it" to "Campetto incolto", "de" to "Gewiefte Wiesen", "uk" to "Потайні поля", "en" to "Sneaky Fields", "zh" to "绿荫球场", "ko" to "스니키 필드", "ar" to "الحقول الخدّاعة")) {
                com.slesdrafts.slengine.model.SlesLang.set(lang)
                assertEquals(name, MapCatalog.shownName("SNEAKYFIELDS", "Sneaky Fields"))
                assertEquals("Sneaky Fields", MapCatalog.displayName("SNEAKYFIELDS", "Sneaky Fields"))
            }
            for (lang in listOf("de", "es", "fr", "it", "tr", "pt", "pl", "ru", "uk", "ar", "ja", "ko", "zh")) {
                com.slesdrafts.slengine.model.SlesLang.set(lang)
                assertEquals("$lang: two maps with one name", 32, MapCatalog.defaultMaps.map { MapCatalog.shownName(it.key, it.name) }.toSet().size)
            }
        } finally { com.slesdrafts.slengine.model.SlesLang.set(before) }
    }

    /** Made-up translations; none may turn into an English map that only looks alike. */
    @Test fun otherLanguagesGiveNoWrongMap() {
        for (mode in listOf("GEMGRAB", "BRAWLBALL", "HOTZONE", "HEIST", "BOUNTY", "KNOCKOUT", null)) for (s in listOf(
            "ESTRELLA FUGAZ", "NEGOCIO ABIERTO", "ANILLO DE FUEGO", "MINA DE ROCA", "STERNSCHNUPPE", "VERSTECK", "ZONE SURE",
            "TEMPORADA SECA", "ESCONDERIJO", "ATES CEMBERI"
        )) assertNull("$s ($mode)", read(s, mode))
    }
}
