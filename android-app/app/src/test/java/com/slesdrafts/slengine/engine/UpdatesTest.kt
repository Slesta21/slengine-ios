package com.slesdrafts.slengine.engine

import com.slesdrafts.slengine.model.BrawlerCatalog
import com.slesdrafts.slengine.model.FigureCatalog
import com.slesdrafts.slengine.model.SlesLang
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class UpdatesTest {
    @Test fun firstStartUsesThePhoneLanguage() {
        assertEquals("de", SlesLang.deviceLanguage("de"))
        assertEquals("ja", SlesLang.deviceLanguage("ja"))
        assertEquals("en", SlesLang.deviceLanguage("nl"))
    }

    @Test fun everyBrawlerHasAFigure() {
        FigureCatalog.load(File("src/main/assets/figuren.json").readText())
        val missing = BrawlerCatalog.all.filter { FigureCatalog.of(it.key) == null }.map { it.key }
        assertTrue("$missing", missing.isEmpty())
        assertTrue(FigureCatalog.of("VINCE")!!.url.startsWith("https://"))
    }
}
