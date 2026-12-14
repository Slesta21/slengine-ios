package com.slesdrafts.slengine.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveStatusTest {
    @Test
    fun heroTitlesMatchTheIosPip() {
        assertEquals("Warte auf Brawl Stars …", LiveStatus.started().heroTitle)
        assertEquals("Draft erkannt · Lese Map …", LiveStatus(isActive = true, isDraftScreen = true, text = "").heroTitle)
        assertEquals(
            "Hard Rock Mine · Rechne …",
            LiveStatus(isActive = true, isDraftScreen = true, isEvaluating = true, mapName = "Hard Rock Mine", text = "").heroTitle
        )
        assertEquals("Live aus", LiveStatus.stopped().heroTitle)
    }

    @Test
    fun waitingStatusReportsFrameSize() {
        val s = LiveStatus.waiting(2000, 1398, 12, meanLuma = 90.0)
        assertEquals("Live aktiv (2000×1398) · Warte auf Brawl Stars …", s.text)
        assertTrue(s.isReceivingFrames)
    }

    @Test
    fun blackFramesAreFlagged() {
        val s = LiveStatus.waiting(1920, 1080, 3, meanLuma = 0.5)
        assertTrue(s.text.contains("schwarz"))
    }

    @Test
    fun startedHasNoFramesYet() {
        assertFalse(LiveStatus.started().isReceivingFrames)
    }
}

class LiveStatusDraftTest {
    @Test
    fun draftStatusListsRecognizedPicks() {
        val s = LiveStatus.draft(960, 671, 4, false, listOf("Mandy", "Max"), emptyList(), emptyList())
        assertEquals("Pick-Phase · Blau: Mandy, Max · Rot: –", s.text)
        assertEquals("Draft erkannt · Lese Map …", s.heroTitle)
        val b = LiveStatus.draft(960, 671, 4, true, emptyList(), emptyList(), listOf("Brock"))
        assertEquals("Ban-Phase · Bans: Brock", b.text)
    }
}
