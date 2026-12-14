package com.slesdrafts.slengine.live

/**
 * What the overlay and the main screen show while there is no draft payload yet
 * (Android counterpart of `LiveBridgePayload.statusOnly` in `LiveBridgeModels.swift`).
 */
data class LiveStatus(
    val isActive: Boolean,
    val isDraftScreen: Boolean = false,
    val text: String,
    val frameWidth: Int = 0,
    val frameHeight: Int = 0,
    val framesAnalyzed: Long = 0,
    val mapName: String? = null,
    val isEvaluating: Boolean = false,
) {
    /** Hero title, same rules as the status card in `FloatingPiPController.swift`. */
    val heroTitle: String
        get() = when {
            !isActive -> "Live aus"
            isEvaluating && mapName != null -> "$mapName · Rechne …"
            isDraftScreen -> "Draft erkannt · Lese Map …"
            else -> "Warte auf Brawl Stars …"
        }

    val isReceivingFrames: Boolean get() = isActive && framesAnalyzed > 0

    companion object {
        val IDLE = LiveStatus(isActive = false, text = "Tippe auf „Live starten“.")

        fun started() = LiveStatus(isActive = true, text = "Live aktiv · Wechsle zu Brawl Stars")

        fun stopped() = LiveStatus(isActive = false, text = "Live-Erkennung beendet")

        /** Below this mean luma a frame counts as black (e.g. a secure window blocks capture). */
        const val BLACK_FRAME_LUMA = 3.0

        /**
         * Draft on screen, map not locked yet (map OCR follows in phase 3): shows what is recognized so far,
         * e.g. "Pick-Phase · Blau: Mandy, Max, Barley · Rot: Najia, Berry".
         */
        fun draft(
            width: Int,
            height: Int,
            frames: Long,
            isBanPhase: Boolean,
            blue: List<String>,
            red: List<String>,
            bans: List<String>,
            mapName: String? = null,
        ): LiveStatus {
            val parts = ArrayList<String>()
            parts += if (isBanPhase) "Ban-Phase" else "Pick-Phase"
            if (isBanPhase) {
                if (bans.isNotEmpty()) parts += "Bans: " + bans.joinToString(", ")
            } else {
                parts += "Blau: " + (if (blue.isEmpty()) "–" else blue.joinToString(", "))
                parts += "Rot: " + (if (red.isEmpty()) "–" else red.joinToString(", "))
            }
            return LiveStatus(
                isActive = true,
                isDraftScreen = true,
                text = parts.joinToString(" · "),
                frameWidth = width,
                frameHeight = height,
                framesAnalyzed = frames,
                mapName = mapName,
            )
        }

        /** Status while frames arrive but no draft is recognized yet. */
        fun waiting(width: Int, height: Int, frames: Long, meanLuma: Double): LiveStatus {
            val text = if (meanLuma < BLACK_FRAME_LUMA) {
                "Live aktiv (${width}×${height}) · Bild ist schwarz – Aufnahme wird evtl. blockiert"
            } else {
                "Live aktiv (${width}×${height}) · Warte auf Brawl Stars …"
            }
            return LiveStatus(
                isActive = true,
                text = text,
                frameWidth = width,
                frameHeight = height,
                framesAnalyzed = frames,
            )
        }
    }
}
