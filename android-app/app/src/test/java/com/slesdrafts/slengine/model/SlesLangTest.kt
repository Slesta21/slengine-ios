package com.slesdrafts.slengine.model

import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

class SlesLangTest {
    private val json = File("src/main/assets/sprachen.json").readText()

    @Before fun load() = SlesLang.load(json)
    @After fun reset() = SlesLang.set("de")

    @Test fun exactNumbersNamesAndSpaces() {
        SlesLang.set("es")
        assertEquals("Mejor", L("Best"))
        assertEquals("Ventaja azul", L("Draft done · Blue Edge (54%)").substringAfter("· ").substringBefore(" ("))
        assertEquals("Hard Rock Mine · Calculando …", L("Hard Rock Mine · Calculating …"))
        assertEquals("Riesgo de counter: ", L("Counter risk: "))
        assertEquals("TU TURNO · PICK #1 · P11", L("YOUR TURN · #1 PICK · P11"))
        assertEquals("Reintento en 5 min.", L("Retrying in 5 min."))
        assertEquals(1, L("Your draft.\nRead live.").count { it == '\n' })
        assertTrue(L("Your draft.\nRead live.") != "Your draft.\nRead live.")
        assertEquals("not translated", L("not translated"))
    }

    @Test fun numberCanMoveInFrontOfText() {
        SlesLang.set("ja")
        assertEquals("5分後に再試行。", L("Retrying in 5 min."))
    }

    /** The server answers in German or English only, the app translates its reasons. */
    @Test fun reasonsFromTheServer() {
        SlesLang.set("ru")
        assertEquals("против Max · типичный ответ", L("vs Max · typical answer"))
        assertEquals("с El Primo", L("with El Primo"))
        assertEquals("часто берут", L("picked a lot"))
        SlesLang.set("it")
        assertEquals("contro Berry", L("vs Berry"))
        assertEquals("+2.1 pt · Il nemico banna 40%", L("+2.1 pts · Enemy bans 40%"))
    }

    @Test fun germanAndEnglishStayAsWritten() {
        SlesLang.set("en"); assertEquals("Best", L("Best"))
        SlesLang.set("es"); SlesLang.set("en"); assertEquals("Best", L("Best"))
    }

    @Test fun everyLanguageHasTheSameTextsAndPlaceholders() {
        val o = JSONObject(json)
        val codes = SlesLang.all.map { it.first } - setOf("de", "en")
        assertEquals(codes.toSet(), o.keys().asSequence().toSet())
        val keys = o.getJSONObject("es").keys().asSequence().toSet()
        for (c in codes) {
            val t = o.getJSONObject(c)
            assertEquals(c, keys, t.keys().asSequence().toSet())
            for (k in keys) for (p in listOf('#', '$')) assertEquals("$c: $k", k.count { it == p }, t.getString(k).count { it == p })
        }
    }

    @Test fun settingsKeepOldEnglishSwitch() {
        assertEquals("de", SlengineSettings().language)
        assertEquals("en", SlengineSettings(english = true).language)
        assertEquals("pl", SlengineSettings().withLanguage("pl").language)
        assertTrue(SlengineSettings().withLanguage("pl").english)
        assertEquals("de", SlengineSettings().withLanguage("pl").withLanguage("de").language)
    }
}
