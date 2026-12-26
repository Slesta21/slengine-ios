package com.slesdrafts.slengine.vision

import android.graphics.Bitmap
import android.os.SystemClock
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.slesdrafts.slengine.model.BrawlerCatalog
import com.slesdrafts.slengine.model.DraftMapInfo
import com.slesdrafts.slengine.model.MapCatalog
import java.text.Normalizer
import java.util.concurrent.TimeUnit

data class MapRecognitionResult(
    val map: DraftMapInfo,
    val confidence: Double,
    val recognizedText: String
)

/**
 * On-device ML Kit OCR recognizer for Brawl Stars map names (white-text isolated + raw fallback)
 * AND automatic Blue-row player-name slot detection (`DU`)!
 */
class MapOcrRecognizer {
    /** Started at the first text and closed when nothing is left to read: its models take much memory beside the game. */
    private var client: TextRecognizer? = null
    private val recognizer get() = client ?: TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS).also { client = it }
    private var usedMs = 0L

    fun close() {
        client?.close()
        client = null
    }

    fun closeIfIdle() {
        if (client != null && SystemClock.elapsedRealtime() - usedMs > IDLE_MS) close()
    }

    fun recognizeMap(headerBitmap: Bitmap, modeColorHint: String?): MapRecognitionResult? {
        val masks = buildList {
            makeWhiteTextMask(headerBitmap, strict = true)?.let { add(it) }
            add(upscaleIfSmall(headerBitmap))
        }
        var best: MapRecognitionResult? = null
        try {
            for (bmp in masks) {
                val lines = runOcrSync(bmp)
                if (lines.isNotEmpty()) {
                    val matched = matchMapFromLines(lines, modeColorHint)
                    if (matched != null && (best == null || matched.confidence > best.confidence)) {
                        best = matched
                        if (matched.confidence >= 0.85) break
                    }
                }
            }
        } finally {
            for (bmp in masks) {
                if (bmp !== headerBitmap && !bmp.isRecycled) bmp.recycle()
            }
        }
        return best
    }

    fun recognizePlayerSlot(nameBitmaps: List<Bitmap>, targetPlayerName: String): Int? {
        if (nameBitmaps.size != 3) return null
        val targetFull = normalizePlayerText(targetPlayerName)
        if (targetFull.length < 2) return null
        val targetTokens = playerNameTokens(targetPlayerName)

        var bestSlot: Int? = null
        var bestScore = 0.0
        var secondScore = 0.0

        for ((idx, rawBmp) in nameBitmaps.withIndex()) {
            var rowScore = 0.0
            val prepared = makeWhiteTextMask(rawBmp, strict = false) ?: upscaleIfSmall(rawBmp)
            try {
                val lines = runOcrSync(prepared)
                val joined = lines.joinToString(" ")
                val allTexts = if (joined.isNotEmpty()) lines + joined else lines
                for (txt in allTexts) {
                    val s = scorePlayerNameMatch(txt, targetFull, targetTokens)
                    if (s > rowScore) rowScore = s
                }
            } finally {
                if (prepared !== rawBmp && !prepared.isRecycled) prepared.recycle()
            }

            if (rowScore > bestScore) {
                secondScore = bestScore
                bestScore = rowScore
                bestSlot = idx
            } else if (rowScore > secondScore) {
                secondScore = rowScore
            }
        }

        return if (bestSlot != null && bestScore >= 0.72 && (bestScore - secondScore) >= 0.14) {
            bestSlot
        } else null
    }

    private fun runOcrSync(bitmap: Bitmap): List<String> {
        usedMs = SystemClock.elapsedRealtime()
        return try {
            val img = InputImage.fromBitmap(bitmap, 0)
            val result = Tasks.await(recognizer.process(img), 1200, TimeUnit.MILLISECONDS)
            val lines = mutableListOf<String>()
            for (block in result.textBlocks) {
                for (line in block.lines) {
                    val t = line.text.trim()
                    if (t.isNotEmpty()) lines.add(t)
                }
            }
            lines
        } catch (_: Exception) {
            emptyList()
        }
    }

    internal fun matchMapFromLines(lines: List<String>, modeHint: String?): MapRecognitionResult? {
        val maps = MapCatalog.maps
        if (maps.isEmpty()) return null

        val candidates = mutableListOf<String>()
        candidates.addAll(lines)
        if (lines.size >= 2) candidates.add(lines.joinToString(" "))

        var bestMap: DraftMapInfo? = null
        var bestScore = 0.0
        var bestText = ""

        for (rawLine in candidates) {
            val norm = BrawlerCatalog.normalizeKey(rawLine)
            if (norm.length < 4) continue
            for (m in maps) {
                val target = m.key
                var sim = 0.0
                if (norm == target || norm.contains(target)) {
                    sim = 0.98
                } else if (target.contains(norm) && norm.length >= 6) {
                    sim = 0.78 + 0.16 * (norm.length.toDouble() / target.length.toDouble())
                } else {
                    val dist = levenshtein(norm, target)
                    sim = 1.0 - dist.toDouble() / maxOf(norm.length, target.length).toDouble()
                    // A name in another language must not become the English map that happens to look most alike.
                    if (sim < MIN_ALIKE) continue
                }
                if (modeHint != null && m.modeKey == modeHint) {
                    sim += 0.07
                }
                if (sim > bestScore) {
                    bestScore = sim
                    bestMap = m
                    bestText = rawLine
                }
            }
        }
        for (rawLine in candidates) {
            val read = foldLetters(rawLine)
            if (read.length < 4) continue
            for (m in maps) {
                if (modeHint != null && m.modeKey != modeHint) continue
                for (name in localTargets[m.key] ?: continue) {
                    // A short name ("Ponte") counts only letter by letter, and only in its own mode.
                    val alike = if (name.length < 6 || read.length < 6) (if (read == name && modeHint != null) 0.98 else 0.0)
                        else if (read.contains(name)) 0.98
                        else 1.0 - levenshtein(read, name).toDouble() / maxOf(read.length, name.length)
                    if (alike < MIN_ALIKE_LOCAL) continue
                    val score = alike + if (modeHint != null) 0.07 else 0.0
                    if (score > bestScore) {
                        bestScore = score
                        bestMap = m
                        bestText = rawLine
                    }
                }
            }
        }
        val winner = bestMap ?: return null
        return if (bestScore >= 0.64) {
            MapRecognitionResult(winner, bestScore.coerceAtMost(1.0), bestText)
        } else null
    }

    private fun upscaleIfSmall(src: Bitmap): Bitmap {
        if (src.height >= 84 || src.height <= 0) return src
        val factor = (84.0 / src.height.toDouble()).coerceIn(1.3, 2.2)
        val nw = maxOf(16, (src.width * factor).toInt())
        val nh = maxOf(16, (src.height * factor).toInt())
        return Bitmap.createScaledBitmap(src, nw, nh, true)
    }

    private fun makeWhiteTextMask(src: Bitmap, strict: Boolean): Bitmap? {
        val scaled = upscaleIfSmall(src)
        val w = scaled.width
        val h = scaled.height
        if (w < 16 || h < 8) {
            if (scaled !== src) scaled.recycle()
            return null
        }
        val pixels = IntArray(w * h)
        scaled.getPixels(pixels, 0, w, 0, 0, w, h)
        if (scaled !== src) scaled.recycle()

        val pad = 16
        val outW = w + pad * 2
        val outH = h + pad * 2
        val out = IntArray(outW * outH) { 0xFFFFFFFF.toInt() }

        val minLuma = if (strict) 198 else 154
        val maxChroma = if (strict) 56 else 76
        var ink = 0

        for (y in 0 until h) {
            val sRow = y * w
            val dRow = (y + pad) * outW + pad
            for (x in 0 until w) {
                val c = pixels[sRow + x]
                val r = (c shr 16) and 0xFF
                val g = (c shr 8) and 0xFF
                val b = c and 0xFF
                val mn = minOf(r, minOf(g, b))
                val mx = maxOf(r, maxOf(g, b))
                if (mn > minLuma && (mx - mn) < maxChroma) {
                    out[dRow + x] = 0xFF000000.toInt()
                    ink++
                }
            }
        }
        val ratio = ink.toDouble() / (w * h).toDouble()
        if (ratio <= 0.008 || ratio >= 0.65) return null
        return Bitmap.createBitmap(out, outW, outH, Bitmap.Config.ARGB_8888)
    }

    /** Capital letters and digits without accents; the recognizer leaves them out now and then. */
    private fun foldLetters(raw: String): String =
        Normalizer.normalize(raw.replace('\u0131', 'i').uppercase(java.util.Locale.ROOT), Normalizer.Form.NFD).filter { it in 'A'..'Z' || it in '0'..'9' }

    private val localTargets by lazy { MapCatalog.localNames.mapValues { (_, names) -> names.map(::foldLetters) } }

    private fun normalizePlayerText(raw: String): String {
        val folded = Normalizer.normalize(raw, Normalizer.Form.NFD)
            .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
        return folded.lowercase().filter { it.isLetterOrDigit() }
    }

    private fun playerNameTokens(raw: String): List<String> {
        val folded = Normalizer.normalize(raw, Normalizer.Form.NFD)
            .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
        return folded.lowercase()
            .split(Regex("[^a-z0-9]+"))
            .filter { it.length >= 3 }
            .distinct()
    }

    private fun scorePlayerNameMatch(ocrText: String, targetFull: String, targetTokens: List<String>): Double {
        val ocrFull = normalizePlayerText(ocrText)
        if (ocrFull.length < 2) return 0.0
        if (ocrFull == targetFull) return 1.0

        if (targetFull.length >= 3 && (ocrFull.contains(targetFull) || targetFull.contains(ocrFull))) {
            val ratio = minOf(ocrFull.length, targetFull.length).toDouble() /
                maxOf(ocrFull.length, targetFull.length).toDouble()
            if (ratio >= 0.45) return 0.86 + 0.12 * ratio
        }

        var best = 0.0
        val mainToken = targetTokens.maxByOrNull { it.length }
        if (mainToken != null && mainToken.length >= 4) {
            if (ocrFull.contains(mainToken)) {
                best = maxOf(best, 0.92)
            } else {
                for (tok in playerNameTokens(ocrText)) {
                    val dist = levenshtein(tok, mainToken)
                    val sim = 1.0 - dist.toDouble() / maxOf(tok.length, mainToken.length).toDouble()
                    if (sim > best) best = sim
                }
            }
        }
        val wholeDist = levenshtein(ocrFull, targetFull)
        val wholeSim = 1.0 - wholeDist.toDouble() / maxOf(ocrFull.length, targetFull.length).toDouble()
        return maxOf(best, wholeSim)
    }

    private fun levenshtein(a: String, b: String): Int {
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var prev = IntArray(b.length + 1) { it }
        var curr = IntArray(b.length + 1)
        for (i in 1..a.length) {
            curr[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                curr[j] = minOf(prev[j] + 1, minOf(curr[j - 1] + 1, prev[j - 1] + cost))
            }
            val tmp = prev; prev = curr; curr = tmp
        }
        return prev[b.length]
    }

    private companion object {
        const val IDLE_MS = 8_000L
        const val MIN_ALIKE = 0.68
        /** Stricter: many of these names differ in one word only ("Mina rocosa", "Miniera minacciosa"). */
        const val MIN_ALIKE_LOCAL = 0.8
    }
}
