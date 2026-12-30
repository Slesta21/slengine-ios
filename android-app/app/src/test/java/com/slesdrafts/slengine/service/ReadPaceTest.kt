package com.slesdrafts.slengine.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadPaceTest {
    @Test fun firstCheckGetsOneFastPictureEvenOnAStillScreen() {
        val p = ReadPace()
        p.known("vote", 1000L)
        p.pendingLock(true)
        assertEquals(65L, p.pictureMs(0, false, false, true, 1050L))
        assertEquals(45L, p.wakeDelay(65L, 20L, false))
        assertEquals(16L, p.wakeDelay(65L, 90L, false))
        assertEquals(190L, p.pictureMs(0, false, true, true, 1050L))
        p.pictureTaken()
        p.pendingLock(true)
        assertEquals(190L, p.pictureMs(0, false, false, true, 1100L))
        assertEquals(400L, p.wakeDelay(190L, 10L, false))
        p.pendingLock(false)
        p.pendingLock(true)
        assertTrue(p.confirming)
        p.hot = true
        assertEquals(380L, p.pictureMs(0, false, false, true, 1100L))
        p.draftGone()
        p.hot = false
        assertFalse(p.confirming)
    }

    @Test fun fastOnlyWhileSomethingChanges() {
        val p = ReadPace()
        p.known("one pick", 1_000)
        assertEquals(190L, p.pictureMs(0, false, false, true, 2_000))
        assertEquals(320L, p.pictureMs(0, false, false, true, 5_100))
        p.known("two picks", 5_200)
        assertEquals(190L, p.pictureMs(0, false, false, true, 5_300))
        assertEquals("no map yet", 190L, p.pictureMs(0, false, false, false, 60_000))
        assertEquals("draft over", 600L, p.pictureMs(0, true, false, true, 60_000))
        assertEquals("maybe the next draft", 190L, p.pictureMs(0, true, true, true, 60_000))
        assertEquals(850L, p.pictureMs(20, true, false, true, 60_000))
        assertEquals("long match", 1_500L, p.pictureMs(80, true, false, true, 60_000))
        p.hot = true
        assertEquals(380L, p.pictureMs(0, false, false, true, 5_300))
    }

    @Test fun textReaderSlowsDownWhenTheMapStaysUnreadable() {
        val p = ReadPace()
        var ms = 0L
        var reads = 0
        while (ms < 60_000) { reads++; p.mapTried(false); if (reads == 5) assertFalse(p.mapUnreadable); ms += p.mapTextMs(true) }
        assertTrue(p.mapUnreadable)
        assertTrue("$reads readings in a minute, it was 67", reads in 10..22)
        p.draftGone()
        assertFalse(p.mapUnreadable)
        assertEquals(900L, p.mapTextMs(true))
        assertEquals(15_000L, p.mapTextMs(false))
    }
}
