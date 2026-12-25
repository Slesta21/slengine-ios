package com.slesdrafts.slengine.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class PhoneFamilyTest {
    @Test fun findsThePhone() {
        for ((name, want) in listOf(
            "samsung" to PhoneFamily.Samsung, "Xiaomi" to PhoneFamily.Xiaomi, "Redmi" to PhoneFamily.Xiaomi, "OnePlus" to PhoneFamily.Oppo,
            "realme" to PhoneFamily.Oppo, "OPPO" to PhoneFamily.Oppo, "vivo" to PhoneFamily.Vivo, "HUAWEI" to PhoneFamily.Huawei,
            "HONOR" to PhoneFamily.Huawei, "Google" to PhoneFamily.Other, "motorola" to PhoneFamily.Other, "" to PhoneFamily.Other
        )) assertEquals(name, want, PhoneFamily.of(name))
        assertEquals(PhoneFamily.Xiaomi, PhoneFamily.of("unknown", "POCO"))
        assertEquals(PhoneFamily.Other, PhoneFamily.of(null))
    }
}
