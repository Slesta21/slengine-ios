package com.slesdrafts.slengine.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class UpdateTest {
    private val sum = "ab".repeat(32)

    @Test fun onlyNewerReleasesAreOffered() {
        assertEquals("1.1.90", Release.newer("""{"code":90,"name":"1.1.90"}""", 89)?.name)
        assertNull(Release.newer("""{"code":90,"name":"1.1.90"}""", 90))
        assertNull(Release.newer("""{"code":90,"name":"1.1.90"}""", 91))
        assertNull(Release.newer("Not Found", 1))
    }

    @Test fun readsTheFileOfTheRelease() {
        val r = Release.newer("""{"code":90,"name":"1.1.90","sha256":"${sum.uppercase()}","size":17513233,"time":1798135200}""", 89)!!
        assertEquals(sum, r.sha256)
        assertEquals(18, r.megabytes)
        assertEquals(1798135200L, r.time)
        // The file of version 1.1.124 had neither.
        assertNull(Release.newer("""{"code":90,"name":"1.1.90"}""", 89)!!.sha256)
        // A broken sum is not "no sum".
        assertNull(Release.newer("""{"code":90,"name":"1.1.90","sha256":""}""", 89))
        assertNull(Release.newer("""{"code":90,"name":"1.1.90","sha256":null}""", 89))
        assertNull(Release.newer("""{"code":90,"name":"1.1.90","size":-1}""", 89))
        assertNull(Release.newer("""{"code":90,"name":"1.1.90","size":null}""", 89))
    }

    @Test fun onlyTheAnnouncedApkCanReplaceThisApp() {
        val f = File.createTempFile("apk", null).apply { writeText("abc"); deleteOnExit() }
        val r = Release(90, "1.1.90", Release.sha256(f), f.length(), 0)
        assertTrue(r.matchesFile(f))
        assertFalse(r.copy(size = 4).matchesFile(f))
        f.writeText("abd")
        assertFalse(r.matchesFile(f))
        assertTrue(r.matchesPackage("app", "app", 90, 89))
        assertFalse(r.matchesPackage("other", "app", 90, 89))
        assertFalse(r.matchesPackage("app", "app", 91, 89))
        assertFalse(r.matchesPackage("app", "app", 90, 90))
    }

    @Test fun newsOfTheRelease() {
        val r = Release.newer("""{"code":90,"name":"1.1.90","news":{"de":"Neu","en":"New","fr":" ","it":5}}""", 89)!!
        assertEquals("Neu", News.text(r.news, "de"))
        assertEquals("New", News.text(r.news, "fr"))
        assertEquals("New", News.text(r.news, "it"))
        for (none in listOf("""{"code":90,"name":"1.1.90"}""", """{"code":90,"name":"1.1.90","news":{}}""", """{"code":90,"name":"1.1.90","news":"x"}"""))
            assertNull(News.text(Release.newer(none, 89)!!.news, "de"))
    }

    /** Written for every language or for none, and short. */
    @Test fun newsOfThisVersion() {
        val o = org.json.JSONObject(File("src/main/assets/neu.json").readText())
        if (o.length() == 0) return
        for ((lang, _) in com.slesdrafts.slengine.model.SlesLang.all) assertTrue(lang, o.optString(lang).length in 5..News.MAX)
    }

    @Test fun sumOfAFile() {
        val f = File.createTempFile("sum", null).apply { writeText("abc"); deleteOnExit() }
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", Release.sha256(f))
    }

    private val hour = 3_600_000L
    private val released = 1_798_135_200L
    private val now = released * 1000 + 30 * hour
    private fun quiet(at: Long = now, stage: Int = 5, used: Long = 0, live: Boolean = false, front: Boolean = false, on: Boolean = false, time: Long = released) =
        QuietTime.now(at, time, stage, used, live, front, on)

    @Test fun neverWhileThePhoneIsUsed() {
        assertTrue(quiet())
        assertFalse("Live", quiet(live = true))
        assertFalse("app open", quiet(front = true))
        assertFalse("screen on, maybe a match", quiet(on = true))
        assertFalse("used a moment ago", quiet(used = now - 10 * 60_000L))
        assertTrue(quiet(used = now - 31 * 60_000L))
        assertTrue("clock set back", quiet(used = now + hour))
    }

    @Test fun notificationOnlyIfTheUserIsNeeded() {
        assertFalse(QuietTime.needsUser(34, allowed = true, auto = true, tries = 0))
        assertTrue("Android 11 always asks", QuietTime.needsUser(30, allowed = true, auto = true, tries = 0))
        assertTrue("right is missing", QuietTime.needsUser(34, allowed = false, auto = true, tries = 0))
        assertTrue("switched off", QuietTime.needsUser(34, allowed = true, auto = false, tries = 0))
        assertTrue("failed too often", QuietTime.needsUser(34, allowed = true, auto = true, tries = 3))
    }

    @Test fun notAllDevicesAtOnce() {
        assertFalse(quiet(at = released * 1000 + 4 * hour))
        assertTrue(quiet(at = released * 1000 + 5 * hour))
        assertTrue("first devices at once", quiet(at = released * 1000 + 1, stage = 0))
        assertTrue("all after a day", quiet(at = released * 1000 + 24 * hour, stage = 23))
        assertTrue("time not known", quiet(time = 0))
    }
}

/** The two apps from this code (SLES_EDITION=frost) never load each other's update. */
class EditionTest {
    @org.junit.Test fun nameReleaseAndFileBelongTogether() {
        val e = com.slesdrafts.slengine.model.Edition
        org.junit.Assert.assertEquals(com.slesdrafts.slengine.BuildConfig.APPLICATION_ID.endsWith(".frost"), e.FROST)
        org.junit.Assert.assertEquals("https://github.com/Slesta21/slengine-ios/releases/download/" + if (e.FROST) "frost-latest/Slengine-Frost.apk" else "android-latest/Slengine.apk", AppUpdater.APK)
        org.junit.Assert.assertEquals(if (e.FROST) "Slengine Frost ist da" else "Slengine ist da", e.named("Slengine ist da"))
        org.junit.Assert.assertEquals(e.firstLook, com.slesdrafts.slengine.model.SlengineSettings().overlayStyle)
    }
}
