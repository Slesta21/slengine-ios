package com.slesdrafts.slengine.vision

import com.slesdrafts.slengine.model.DraftMapInfo

/** Recognized map (OCR or header vector) with its confidence (`MapOCRRecognizer.swift`). */
data class MapRecognitionResult(
    val map: DraftMapInfo,
    val confidence: Double,
    val recognizedText: String,
)
