package com.slesdrafts.slengine.vision

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReferenceMatcherTest {
    @Test
    fun bundledReferencesLoad() {
        val m = TestAssets.matcher
        assertTrue(m.isLoaded)
        assertTrue("count ${m.referenceCount}", m.referenceCount > 1500)
    }

    @Test
    fun brokenJsonIsRejected() {
        val m = ReferenceMatcher()
        assertFalse(m.loadRef("{"))
        assertFalse(m.loadRef("{\"v\":1,\"p\":[],\"pb\":[]}"))
        assertFalse(m.loadStandard("{\"p\":[{\"k\":\"SHELLY\",\"v\":[1,2]}]}"))
        assertFalse(m.isLoaded)
    }

    @Test
    fun standardVectorsAreNormalizedAndMatchThemselves() {
        val v = FloatArray(300) { i -> ((i * 37) % 101 - 50).toFloat() }
        val json = "{\"standard\":{\"p\":[{\"k\":\"Mr. P\",\"v\":[${v.joinToString(",") { it.toInt().toString() }}]}]}}"
        val m = ReferenceMatcher()
        assertTrue(m.loadStandard(json))
        // Normalize the probe like `feld()` output.
        val n = kotlin.math.sqrt(v.fold(0f) { a, x -> a + x * x })
        val probe = FloatArray(300) { v[it] / n }
        val hit = ReferenceMatcher.Companion.bestAcrossShifts(listOf(probe), ReferenceMatrixAccess.standardPicks(m))!!
        assertEquals("MRP", hit.key)
        assertEquals(1f, hit.score, 1e-4f)
    }

    @Test
    fun emptyTeamSlotsAreNotPortraits() {
        // A flat colored box: every cell identical → zero variance in all channels.
        val flat = FloatArray(300) { if (it % 3 == 0) 0.1f else -0.05f }
        assertFalse(ReferenceMatcher.hasRealPortraitChannels(flat, isBlue = false))
        assertFalse(ReferenceMatcher.hasRealPortraitChannels(flat, isBlue = true))
        assertNull(TestAssets.matcher.matchPick(listOf(flat), isBlue = false))
    }

    @Test
    fun dotProductRejectsMismatchedVectors() {
        assertEquals(-2f, ReferenceMatcher.dotProduct(FloatArray(3), FloatArray(4)))
        assertEquals(-2f, ReferenceMatcher.dotProduct(FloatArray(0), FloatArray(0)))
    }
}

/** Test-only access to the internal matrices. */
internal object ReferenceMatrixAccess {
    fun standardPicks(m: ReferenceMatcher): ReferenceMatrix =
        ReferenceMatcher::class.java.getDeclaredField("standardPickMatrix").also { it.isAccessible = true }.get(m) as ReferenceMatrix
}
