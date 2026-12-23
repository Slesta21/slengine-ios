package com.slesdrafts.slengine.engine

import com.slesdrafts.slengine.model.BrawlerCatalog
import com.slesdrafts.slengine.model.FigureCatalog
import com.slesdrafts.slengine.model.SlesLang
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class UpdatesTest {
    @Test fun onlyNewerReleasesAreOffered() {
        assertEquals("1.1.90", Updates.newer("""{"code":90,"name":"1.1.90"}""", 89))
        assertNull(Updates.newer("""{"code":90,"name":"1.1.90"}""", 90))
        assertNull(Updates.newer("""{"code":90,"name":"1.1.90"}""", 91))
        assertNull(Updates.newer("Not Found", 1))
    }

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
