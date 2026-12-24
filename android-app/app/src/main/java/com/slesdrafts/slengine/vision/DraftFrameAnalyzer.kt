package com.slesdrafts.slengine.vision

import android.graphics.Bitmap
import android.graphics.RectF
import com.slesdrafts.slengine.model.TeamColor
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Packed ARGB_8888 top-to-bottom pixel frame for blazing-fast zero-allocation Android vision. */
class ArgbFrameBuffer {
    var pixels: IntArray = IntArray(0)
    var width: Int = 0
    var height: Int = 0

    /** [contentWidth]: pixels per row that belong to the picture, the rest is padding of the recording. */
    fun loadFromBitmap(src: Bitmap, maxWidth: Int = 960, contentWidth: Int = src.width): Boolean {
        val sw = min(contentWidth, src.width)
        val sh = src.height
        if (sw < 64 || sh < 64) return false
        val scale = min(1.0, maxWidth.toDouble() / max(sw, sh).toDouble())
        val tw = max(1, (sw * scale).roundToInt())
        val th = max(1, (sh * scale).roundToInt())
        val bmp = if (tw != sw || th != sh) (if (sw == src.width) src else Bitmap.createBitmap(src, 0, 0, sw, sh)).let { cut ->
            Bitmap.createScaledBitmap(cut, tw, th, true).also { if (cut !== src) cut.recycle() }
        } else src
        val needed = tw * th
        if (pixels.size != needed) pixels = IntArray(needed)
        bmp.getPixels(pixels, 0, tw, 0, 0, tw, th)
        width = tw
        height = th
        if (bmp !== src && !bmp.isRecycled) bmp.recycle()
        return true
    }

    fun cropBitmap(normRect: RectF): Bitmap? {
        if (width < 16 || height < 16 || pixels.size < width * height) return null
        val x0 = floor(normRect.left * width).toInt().coerceIn(0, width - 2)
        val y0 = floor(normRect.top * height).toInt().coerceIn(0, height - 2)
        if (width - x0 < 8 || height - y0 < 8) return null // nothing to read at the very edge, and an empty range would end the app
        val cw = (normRect.width() * width).roundToInt().coerceIn(8, width - x0)
        val ch = (normRect.height() * height).roundToInt().coerceIn(8, height - y0)
        val out = IntArray(cw * ch)
        for (row in 0 until ch) {
            System.arraycopy(pixels, (y0 + row) * width + x0, out, row * cw, cw)
        }
        return Bitmap.createBitmap(out, cw, ch, Bitmap.Config.ARGB_8888)
    }
}

data class SlotReading(
    val isEmpty: Boolean,
    val isLocked: Boolean,
    val teamColorRatio: Double,
    val greenRatio: Double,
    val matchedKey: String?,
    val matchScore: Float,
    /** Under our own window: no information. */
    val isHidden: Boolean = false
)

data class BanReading(
    val isEmpty: Boolean,
    val hasSymbol: Boolean,
    val matchedKey: String?,
    val matchScore: Float,
    /** Under our own window: no information. */
    val isHidden: Boolean = false
)

data class FrameAnalysisResult(
    val gameRect: RectF?,
    val isDraftScreen: Boolean,
    val isBanPhase: Boolean,
    val isPickPhase: Boolean,
    val picks: List<SlotReading>,
    val bans: List<BanReading>,
    val detectedFirstPick: TeamColor?,
    val detectedTurnTeam: TeamColor?,
    val modeColorHint: String?,
    val mapHeaderNormalizedRect: RectF?,
    val blueNameNormalizedRects: List<RectF> = emptyList(),
    val mapTextVectors: List<FloatArray> = emptyList(),
    val diagnosticSummary: String = "",
    val isTransientFlash: Boolean = false,
    val mapNameText: com.slesdrafts.slengine.vision.core.SoftText? = null,
    val areas: com.slesdrafts.slengine.vision.core.DraftAreas? = null,
    val hasBanHeader: Boolean = false
) {
    companion object {
        val EMPTY = FrameAnalysisResult(
            gameRect = null,
            isDraftScreen = false,
            isBanPhase = false,
            isPickPhase = false,
            picks = emptyList(),
            bans = emptyList(),
            detectedFirstPick = null,
            detectedTurnTeam = null,
            modeColorHint = null,
            mapHeaderNormalizedRect = null
        )
    }
}

/**
 * Draft recognition for the live service. The work is done by the iOS-exact port in
 * [com.slesdrafts.slengine.vision.core.DraftFrameAnalyzer] (coordinates, thresholds and order of checks from
 * `DraftFrameAnalyzer.swift`, plus the Android screen-size handling); this class only converts the frame and
 * the result into the types the service, tracker and OCR use.
 */
class DraftFrameAnalyzer {
    private val core = com.slesdrafts.slengine.vision.core.DraftFrameAnalyzer()
    private val rgba = com.slesdrafts.slengine.vision.core.RgbaFrame()

    fun resetCache() = core.resetCache()

    /**
     * Part of the frame covered by the windows of the floating HUD, normalized 0…1.
     * MediaProjection records the overlay too, so recognition skips that area.
     */
    fun setOcclusion(r: List<com.slesdrafts.slengine.vision.core.NormRect>) {
        core.occlusions = r
    }

    fun analyze(
        frame: ArgbFrameBuffer,
        lockedPicksBySlot: Map<Int, String> = emptyMap(),
        lockedBanKeys: Set<String> = emptySet()
    ): FrameAnalysisResult {
        if (frame.width < 120 || frame.height < 80 || frame.pixels.size < frame.width * frame.height) {
            return FrameAnalysisResult.EMPTY
        }
        rgba.copyFromArgb(frame.pixels, frame.width, frame.height)
        val r = core.analyze(rgba, lockedPicksBySlot = lockedPicksBySlot, lockedBanKeys = lockedBanKeys)
        fun norm(n: com.slesdrafts.slengine.vision.core.NormRect) =
            RectF(n.x.toFloat(), n.y.toFloat(), (n.x + n.width).toFloat(), (n.y + n.height).toFloat())
        return FrameAnalysisResult(
            gameRect = r.gameRect?.let { g -> RectF(g.x.toFloat(), g.y.toFloat(), (g.x + g.w).toFloat(), (g.y + g.h).toFloat()) },
            isDraftScreen = r.isDraftScreen,
            isBanPhase = r.isBanPhase,
            isPickPhase = r.isPickPhase,
            picks = r.picks.map { SlotReading(it.isEmpty, it.isLocked, it.teamColorRatio, it.greenRatio, it.matchedKey, it.matchScore, it.isHidden) },
            bans = r.bans.map { BanReading(it.isEmpty, it.isLocked, it.matchedKey, it.matchScore, it.centerVector.isEmpty()) },
            detectedFirstPick = r.detectedFirstPick,
            detectedTurnTeam = r.detectedTurnTeam,
            modeColorHint = r.modeColorHint,
            mapHeaderNormalizedRect = r.mapHeaderNormalizedRect?.let(::norm),
            blueNameNormalizedRects = r.blueNameNormalizedRects.map(::norm),
            mapTextVectors = r.mapTextVectors,
            diagnosticSummary = r.diagnosticSummary,
            isTransientFlash = r.isTransientFlash,
            mapNameText = r.mapNameText,
            areas = r.areas,
            hasBanHeader = r.hasBanHeader,
        )
    }
}
