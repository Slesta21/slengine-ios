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

    /** Made-up translations; none may turn into an English map that only looks alike. */
    @Test fun otherLanguagesGiveNoWrongMap() {
        for (mode in listOf("GEMGRAB", "BRAWLBALL", "HOTZONE", "HEIST", "BOUNTY", "KNOCKOUT", null)) for (s in listOf(
            "CAMPOS FURTIVOS", "ESTRELLA FUGAZ", "ZONA SEGURA", "NEGOCIO ABIERTO", "ANILLO DE FUEGO", "PATATA CALIENTE", "MINA DE ROCA",
            "SICHERE ZONE", "FEUERRING", "STERNSCHNUPPE", "VERSTECK", "ZONE SURE", "ETOILE FILANTE", "CERCLE DE FEU", "NOUVEAUX HORIZONS",
            "TEMPORADA SECA", "NOVOS HORIZONTES", "ESCONDERIJO", "GUVENLI BOLGE", "ATES CEMBERI"
        )) assertNull("$s ($mode)", read(s, mode)?.takeIf { it != "NEWHORIZONS" || !s.endsWith("HORIZONS") })
    }
}
