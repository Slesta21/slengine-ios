package com.slesdrafts.slengine.vision

import android.content.Context
import com.slesdrafts.slengine.model.BrawlerCatalog
import com.slesdrafts.slengine.model.MapCatalog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import kotlin.math.sqrt

data class ReferenceMatch(
    val key: String,
    val score: Float,
    val secondScore: Float
)

/**
 * Exact Kotlin port of `ReferenceMatcher.swift` (`sle-ref.json` + `live-standard.json` + `bs-live-muster`).
 * Packs all 300-dim & 480-dim unit-normalized feature vectors into flat FloatArrays for ultra-fast matching.
 */
object ReferenceMatcher {
    private class ReferenceMatrix(
        val keys: Array<String>,
        val data: FloatArray,
        val dim: Int
    ) {
        val rows: Int get() = keys.size
        companion object {
            val EMPTY = ReferenceMatrix(emptyArray(), FloatArray(0), 0)
        }
    }

    private val lock = Any()
    private var blueMatrix = ReferenceMatrix.EMPTY
    private var redMatrix = ReferenceMatrix.EMPTY
    private var banMatrix = ReferenceMatrix.EMPTY
    private var stdPickMatrix = ReferenceMatrix.EMPTY
    private var stdBanMatrix = ReferenceMatrix.EMPTY
    private var commPickMatrix = ReferenceMatrix.EMPTY
    private var commBanMatrix = ReferenceMatrix.EMPTY
    private var mapTextMatrix = ReferenceMatrix.EMPTY

    @Volatile
    var catalogVersion: Int = 0
        private set

    @Volatile
    var totalReferenceCount: Int = 0
        private set

    private var loadedBundled = false

    fun loadBundledIfNeeded(context: Context) {
        synchronized(lock) {
            if (loadedBundled) return
            loadedBundled = true
        }
        try {
            context.assets.open("sle-ref.json").bufferedReader().use { r ->
                parseSleRef(JSONObject(r.readText()))
            }
        } catch (_: Exception) {
        }
        try {
            context.assets.open("live-standard.json").bufferedReader().use { r ->
                parseLiveStandard(JSONObject(r.readText()))
            }
        } catch (_: Exception) {
        }
    }

    suspend fun refreshCommunityVectors() = withContext(Dispatchers.IO) {
        try {
            val client = OkHttpClient.Builder()
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(12, TimeUnit.SECONDS)
                .build()
            val req = Request.Builder()
                .url("https://slesdrafts.com/.netlify/functions/bs-live-muster")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext
                val body = resp.body?.string() ?: return@withContext
                val root = JSONObject(body)
                val p2 = buildMatrixFromMap(root.optJSONObject("p2"), 300, canonicalize = true)
                val b2 = buildMatrixFromMap(root.optJSONObject("b2"), 300, canonicalize = true)

                val mapKeys = mutableListOf<String>()
                val mapVecs = mutableListOf<FloatArray>()
                collectMapVectors(root.optJSONObject("m"), mapKeys, mapVecs)
                collectMapVectors(root.optJSONObject("m2"), mapKeys, mapVecs)
                val mMat = packVectors(mapKeys, mapVecs, 480)

                synchronized(lock) {
                    if (p2.rows > 0) commPickMatrix = p2
                    if (b2.rows > 0) commBanMatrix = b2
                    if (mMat.rows > 0) mapTextMatrix = mMat
                    catalogVersion++
                    updateCountLocked()
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun parseSleRef(root: JSONObject) {
        val bMat = buildMatrixFromMap(root.optJSONObject("b"), 300, canonicalize = true)
        val rMat = buildMatrixFromMap(root.optJSONObject("r"), 300, canonicalize = true)
        val xMat = buildMatrixFromMap(root.optJSONObject("x"), 300, canonicalize = true)
        synchronized(lock) {
            if (bMat.rows > 0) blueMatrix = bMat
            if (rMat.rows > 0) redMatrix = rMat
            if (xMat.rows > 0) banMatrix = xMat
            catalogVersion++
            updateCountLocked()
        }
    }

    private fun parseLiveStandard(root: JSONObject) {
        val pMat = buildMatrixFromMap(root.optJSONObject("p"), 300, canonicalize = true)
        val bMat = buildMatrixFromMap(root.optJSONObject("b"), 300, canonicalize = true)
        synchronized(lock) {
            if (pMat.rows > 0) stdPickMatrix = pMat
            if (bMat.rows > 0) stdBanMatrix = bMat
            catalogVersion++
            updateCountLocked()
        }
    }

    private fun updateCountLocked() {
        totalReferenceCount = blueMatrix.rows + redMatrix.rows + banMatrix.rows +
            stdPickMatrix.rows + stdBanMatrix.rows + commPickMatrix.rows + commBanMatrix.rows
    }

    private fun collectMapVectors(
        obj: JSONObject?,
        outKeys: MutableList<String>,
        outVecs: MutableList<FloatArray>
    ) {
        if (obj == null) return
        val it = obj.keys()
        while (it.hasNext()) {
            val rawKey = it.next()
            val normKey = BrawlerCatalog.normalizeKey(rawKey)
            val valAny = obj.opt(rawKey) ?: continue
            extractVectorList(valAny, 480) { vec ->
                outKeys.add(normKey)
                outVecs.add(vec)
            }
        }
    }

    private fun buildMatrixFromMap(obj: JSONObject?, dim: Int, canonicalize: Boolean): ReferenceMatrix {
        if (obj == null) return ReferenceMatrix.EMPTY
        val keys = mutableListOf<String>()
        val vecs = mutableListOf<FloatArray>()
        val it = obj.keys()
        while (it.hasNext()) {
            val rawKey = it.next()
            val key = if (canonicalize) BrawlerCatalog.canonicalKey(rawKey) else BrawlerCatalog.normalizeKey(rawKey)
            val valAny = obj.opt(rawKey) ?: continue
            extractVectorList(valAny, dim) { vec ->
                keys.add(key)
                vecs.add(vec)
            }
        }
        return packVectors(keys, vecs, dim)
    }

    private fun extractVectorList(value: Any, dim: Int, onVector: (FloatArray) -> Unit) {
        if (value !is JSONArray || value.length() == 0) return
        val first = value.opt(0)
        if (first is Number) {
            if (value.length() == dim) {
                parseNormalizedVector(value, dim)?.let(onVector)
            }
        } else if (first is JSONArray) {
            for (i in 0 until value.length()) {
                val sub = value.optJSONArray(i) ?: continue
                if (sub.length() == dim) {
                    parseNormalizedVector(sub, dim)?.let(onVector)
                }
            }
        }
    }

    private fun parseNormalizedVector(arr: JSONArray, dim: Int): FloatArray? {
        val v = FloatArray(dim)
        var sumSq = 0.0
        for (i in 0 until dim) {
            val f = arr.optDouble(i, 0.0).toFloat()
            v[i] = f
            sumSq += f * f
        }
        val norm = sqrt(sumSq).toFloat()
        if (norm < 1e-6f) return null
        val inv = 1.0f / norm
        for (i in 0 until dim) v[i] *= inv
        return v
    }

    private fun packVectors(keys: List<String>, vecs: List<FloatArray>, dim: Int): ReferenceMatrix {
        if (keys.isEmpty()) return ReferenceMatrix.EMPTY
        val data = FloatArray(keys.size * dim)
        for (r in keys.indices) {
            System.arraycopy(vecs[r], 0, data, r * dim, dim)
        }
        return ReferenceMatrix(keys.toTypedArray(), data, dim)
    }

    fun dotProduct(a: FloatArray, b: FloatArray): Float {
        val n = minOf(a.size, b.size)
        var sum = 0f
        var i = 0
        while (i < n) {
            sum += a[i] * b[i]
            i++
        }
        return sum
    }

    /**
     * Exact anti-phantom guard from `ReferenceMatcher.swift`:
     * Rejects uniform/monochrome background noise (empty blue/red boxes or glare) so phantom brawlers never fire.
     */
    fun hasRealPortraitChannels(vec: FloatArray, isBlue: Boolean): Boolean {
        if (vec.size != 300) return false
        var minR = Float.MAX_VALUE
        var maxR = -Float.MAX_VALUE
        var minG = Float.MAX_VALUE
        var maxG = -Float.MAX_VALUE
        var minB = Float.MAX_VALUE
        var maxB = -Float.MAX_VALUE
        var rSq = 0f
        var gSq = 0f
        var bSq = 0f

        var i = 0
        while (i < 300) {
            val r = vec[i]
            val g = vec[i + 1]
            val b = vec[i + 2]
            if (r < minR) minR = r; if (r > maxR) maxR = r
            if (g < minG) minG = g; if (g > maxG) maxG = g
            if (b < minB) minB = b; if (b > maxB) maxB = b
            rSq += r * r
            gSq += g * g
            bSq += b * b
            i += 3
        }
        val spanR = maxR - minR
        val spanG = maxG - minG
        val spanB = maxB - minB
        val maxSpan = maxOf(spanR, maxOf(spanG, spanB))
        val nonDomEnergy = if (isBlue) (rSq + gSq) else (gSq + bSq)
        return maxSpan >= 0.095f && nonDomEnergy >= 0.22f
    }

    private fun bestAcrossShifts(
        featureVectors: List<FloatArray>,
        matrix: ReferenceMatrix,
        excludedKeys: Set<String>
    ): ReferenceMatch? {
        val rows = matrix.rows
        val dim = matrix.dim
        if (rows == 0 || dim == 0 || featureVectors.isEmpty()) return null

        val data = matrix.data
        val keys = matrix.keys
        val hasExcl = excludedKeys.isNotEmpty()
        val bestByKey = HashMap<String, Float>(minOf(rows, 140))

        for (r in 0 until rows) {
            val k = keys[r]
            if (hasExcl && k in excludedKeys) continue
            val rowOff = r * dim
            var rowMax = -2f
            for (s in featureVectors.indices) {
                val vec = featureVectors[s]
                if (vec.size != dim) continue
                var dot = 0f
                var j = 0
                while (j < dim) {
                    dot += data[rowOff + j] * vec[j]
                    j++
                }
                if (dot > rowMax) rowMax = dot
            }
            val prev = bestByKey[k]
            if (prev == null || rowMax > prev) {
                bestByKey[k] = rowMax
            }
        }

        var b1Key: String? = null
        var b1Score = -2f
        var b2Score = -2f
        for ((k, sc) in bestByKey) {
            if (sc > b1Score) {
                b2Score = b1Score
                b1Score = sc
                b1Key = k
            } else if (sc > b2Score) {
                b2Score = sc
            }
        }
        val topKey = b1Key ?: return null
        return ReferenceMatch(topKey, b1Score, maxOf(0f, b2Score))
    }

    fun matchPick(
        featureVectors: List<FloatArray>,
        isBlue: Boolean,
        excludedKeys: Set<String> = emptySet()
    ): ReferenceMatch? {
        val first = featureVectors.firstOrNull() ?: return null
        if (!hasRealPortraitChannels(first, isBlue)) return null

        val stdPicks: ReferenceMatrix
        val commPicks: ReferenceMatrix
        val refs: ReferenceMatrix
        val altRefs: ReferenceMatrix
        synchronized(lock) {
            stdPicks = stdPickMatrix
            commPicks = commPickMatrix
            refs = if (isBlue) blueMatrix else redMatrix
            altRefs = if (isBlue) redMatrix else blueMatrix
        }

        val stdHit = bestAcrossShifts(featureVectors, stdPicks, excludedKeys)
        if (stdHit != null) {
            val gap = stdHit.score - stdHit.secondScore
            if ((stdHit.score > 0.85f && gap > 0.035f) || (stdHit.score > 0.78f && gap > 0.16f)) {
                return stdHit
            }
        }

        val commHit = bestAcrossShifts(featureVectors, commPicks, excludedKeys)
        if (commHit != null) {
            val gap = commHit.score - commHit.secondScore
            if ((commHit.score > 0.88f && gap > 0.035f) || (commHit.score > 0.80f && gap > 0.18f)) {
                return commHit
            }
        }

        val refHit = bestAcrossShifts(featureVectors, refs, excludedKeys)
        if (refHit != null) {
            val gap = refHit.score - refHit.secondScore
            val minScore = if (isBlue) 0.50f else 0.52f
            val minGap = if (isBlue) 0.12f else 0.080f
            if ((refHit.score >= 0.68f && gap >= 0.065f) ||
                (refHit.score >= minScore && gap >= minGap) ||
                (refHit.score >= 0.43f && gap >= 0.20f)
            ) {
                return refHit
            }
            if (refHit.score >= 0.46f && gap >= 0.055f) {
                if (stdHit != null && stdHit.key == refHit.key && stdHit.score >= 0.72f) {
                    return ReferenceMatch(refHit.key, maxOf(stdHit.score, refHit.score), refHit.secondScore)
                }
                if (commHit != null && commHit.key == refHit.key && commHit.score >= 0.74f) {
                    return ReferenceMatch(refHit.key, maxOf(commHit.score, refHit.score), refHit.secondScore)
                }
            }
        }

        val alt = bestAcrossShifts(featureVectors, altRefs, excludedKeys)
        if (alt != null && alt.score >= 0.74f && (alt.score - alt.secondScore) >= 0.14f) {
            return alt
        }
        return null
    }

    fun matchBan(
        featureVectors: List<FloatArray>,
        isBlueSide: Boolean,
        excludedKeys: Set<String> = emptySet()
    ): ReferenceMatch? {
        val first = featureVectors.firstOrNull() ?: return null
        if (!hasRealPortraitChannels(first, isBlueSide)) return null

        val stdBans: ReferenceMatrix
        val commBans: ReferenceMatrix
        val bans: ReferenceMatrix
        synchronized(lock) {
            stdBans = stdBanMatrix
            commBans = commBanMatrix
            bans = banMatrix
        }

        val stdHit = bestAcrossShifts(featureVectors, stdBans, excludedKeys)
        if (stdHit != null) {
            val gap = stdHit.score - stdHit.secondScore
            if ((stdHit.score > 0.80f && gap > 0.035f) || (stdHit.score > 0.74f && gap > 0.14f)) {
                return stdHit
            }
        }

        val commHit = bestAcrossShifts(featureVectors, commBans, excludedKeys)
        if (commHit != null) {
            val gap = commHit.score - commHit.secondScore
            if ((commHit.score > 0.84f && gap > 0.035f) || (commHit.score > 0.76f && gap > 0.15f)) {
                return commHit
            }
        }

        val refHit = bestAcrossShifts(featureVectors, bans, excludedKeys)
        if (refHit != null) {
            val gap = refHit.score - refHit.secondScore
            if ((refHit.score >= 0.68f && gap >= 0.055f) || (refHit.score >= 0.54f && gap >= 0.10f)) {
                return refHit
            }
            if (refHit.score >= 0.50f && gap >= 0.045f) {
                if (stdHit != null && stdHit.key == refHit.key && stdHit.score >= 0.70f) {
                    return ReferenceMatch(refHit.key, maxOf(stdHit.score, refHit.score), refHit.secondScore)
                }
            }
        }
        return null
    }

    fun matchMap(featureVectors: List<FloatArray>, modeColorHint: String?): ReferenceMatch? {
        val mat: ReferenceMatrix
        synchronized(lock) { mat = mapTextMatrix }
        if (mat.rows == 0 || featureVectors.isEmpty()) return null

        val allowedKeys = if (!modeColorHint.isNullOrEmpty()) {
            MapCatalog.maps.filter { it.modeKey == modeColorHint }.map { it.key }.toSet()
        } else emptySet()

        val excluded = if (allowedKeys.isNotEmpty()) {
            mat.keys.filter { it !in allowedKeys }.toSet()
        } else emptySet()

        val hit = bestAcrossShifts(featureVectors, mat, excluded) ?: return null
        val gap = hit.score - hit.secondScore
        if (hit.score >= 0.80f || (hit.score >= 0.72f && gap >= 0.08f)) {
            return hit
        }
        return null
    }
}
