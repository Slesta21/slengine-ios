package com.slesdrafts.slengine.service

import org.junit.Assert.assertEquals
import org.junit.Test

class HeatRiskTest {
    @Test fun warnsOnWeakDevices() {
        fun gb(v: Double) = (v * 1e9).toLong()
        assertEquals("little memory", true, HeatRisk.isWeak(false, gb(3.7), 0, 2_800_000))
        assertEquals("Redmi Note 9 Pro", true, HeatRisk.isWeak(false, gb(5.7), 0, 2_323_200))
        assertEquals("marked by Android itself", true, HeatRisk.isWeak(true, gb(8.0), 0, 0))
        assertEquals("strong phone", false, HeatRisk.isWeak(false, gb(7.6), 0, 2_840_000))
        assertEquals("marked as strong", false, HeatRisk.isWeak(false, gb(7.6), 33, 2_300_000))
        assertEquals("speed unknown", false, HeatRisk.isWeak(false, gb(7.6), 0, 0))
    }
}
