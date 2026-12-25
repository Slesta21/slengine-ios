package com.slesdrafts.slengine.relay

/** 1:1 from `RelayQualityProfile` in `WiFiStreamRelayServer.swift` (640 px q 0.44 ≤ 30 FPS / 960 px q 0.58 ≤ 20 FPS). */
enum class RelayQualityProfile(val raw: String, val title: String, val titleEn: String, val maxLongSide: Int, val jpegQuality: Int, val intervalMs: Long) {
    SMOOTH30("smooth30", "Flüssig", "Smooth", 640, 44, 33L),
    SHARP_HD("sharpHD", "Scharf", "Sharp", 960, 58, 50L);

    companion object {
        fun from(raw: String?): RelayQualityProfile = entries.firstOrNull { it.raw == raw } ?: SMOOTH30
    }
}
