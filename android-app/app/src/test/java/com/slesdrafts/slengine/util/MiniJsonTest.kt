package com.slesdrafts.slengine.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MiniJsonTest {
    @Test
    fun parsesNestedStructures() {
        val o = MiniJson.parse("""{"a":[1,-2.5,3e2],"b":{"c":"x\"yä"},"d":null,"e":true}""").jsonObject()!!
        assertEquals(listOf(1.0, -2.5, 300.0), o["a"])
        assertEquals("x\"yä", o["b"].jsonObject()!!["c"])
        assertNull(o["d"])
        assertEquals(true, o["e"])
    }

    @Test(expected = MiniJson.ParseException::class)
    fun rejectsTrailingGarbage() {
        MiniJson.parse("[1] x")
    }
}
