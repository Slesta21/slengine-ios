package com.slesdrafts.slengine.vision

import com.slesdrafts.slengine.model.BrawlerCatalog
import com.slesdrafts.slengine.model.MapCatalog
import com.slesdrafts.slengine.util.MiniJson
import com.slesdrafts.slengine.util.jsonArray
import com.slesdrafts.slengine.util.jsonObject
import java.util.Base64
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Contiguous row-major float matrix (`rows × dim`). */
internal class ReferenceMatrix(val keys: List<String>, val data: FloatArray, val dim: Int) {
    val count: Int get() = keys.size
    val isEmpty: Boolean get() = keys.isEmpty()

    /** This set plus the brawlers only [other] knows. */
    fun withMissingFrom(other: ReferenceMatrix): ReferenceMatrix {
        if (other.dim != dim) return this
        val known = keys.toHashSet()
        val extra = other.keys.indices.filter { other.keys[it] !in known }
        if (extra.isEmpty()) return this
        val all = data.copyOf(data.size + extra.size * dim)
        extra.forEachIndexed { n, i -> other.data.copyInto(all, data.size + n * dim, i * dim, (i + 1) * dim) }
        return ReferenceMatrix(keys + extra.map { other.keys[it] }, all, dim)
    }

    companion object {
        val EMPTY = ReferenceMatrix(emptyList(), FloatArray(0), 300)
    }
}

data class ReferenceMatch(val key: String, val score: Float, val secondScore: Float)

/**
 * Engine of [ReferenceMatcher], port of `Shared/Vision/ReferenceMatcher.swift`: 10×10 RGB portrait vectors, cosine matching
 * across shift grids, sources `sle-ref.json` (`p`/`pb`), `live-standard.json` (`p`/`b`/`m`) and the
 * community vectors of `bs-live-muster` (`p2`/`b2`/`m2`). Thresholds are identical to iOS.
 *
 * Loading is byte-based (assets, cache files, network) and lives outside this class
 * (`ReferenceStore` on Android, plain files in tests).
 */
class ReferenceEngine {
    private val lock = Any()
    private var redMatrix = ReferenceMatrix.EMPTY            // `p` in sle-ref.json
    private var blueMatrix = ReferenceMatrix.EMPTY           // `pb` in sle-ref.json
    private var standardPickMatrix = ReferenceMatrix.EMPTY   // `standard.p`
    private var standardBanMatrix = ReferenceMatrix.EMPTY    // `standard.b`
    private var standardMapMatrix = ReferenceMatrix.EMPTY    // `standard.m` (480-dim)
    private var communityPickMatrix = ReferenceMatrix.EMPTY  // `p2`
    private var communityBanMatrix = ReferenceMatrix.EMPTY   // `b2`
    private var communityMapMatrix = ReferenceMatrix.EMPTY   // `m2` (480-dim)
    private var rawCommunityPickMatrix = ReferenceMatrix.EMPTY // unfiltered `p2`
    private var rawCommunityBanMatrix = ReferenceMatrix.EMPTY  // unfiltered `b2`
    private var version = 0
    private var catalogVersionValue = 0

    val catalogVersion: Int get() = synchronized(lock) { catalogVersionValue }

    val isLoaded: Boolean get() = synchronized(lock) { !redMatrix.isEmpty && !blueMatrix.isEmpty }

    val hasAuxiliaryMatrices: Boolean
        get() = synchronized(lock) { !standardBanMatrix.isEmpty && !communityBanMatrix.isEmpty }

    val referenceCount: Int
        get() = synchronized(lock) {
            redMatrix.count + blueMatrix.count + standardPickMatrix.count + standardBanMatrix.count +
                standardMapMatrix.count + communityPickMatrix.count + communityBanMatrix.count + communityMapMatrix.count
        }

    // ── Decoding ──

    /** `sle-ref.json` (`{v, p:[{k,v:base64}], pb:[…]}`). @return true if stored. */
    fun loadRef(json: String): Boolean {
        val root = runCatching { MiniJson.parse(json).jsonObject() }.getOrNull() ?: return false
        val p = root["p"].jsonArray() ?: return false
        val pb = root["pb"].jsonArray() ?: return false
        if (p.isEmpty() || pb.isEmpty()) return false
        val red = decodeBase64Matrix(p)
        val blue = decodeBase64Matrix(pb)
        if (red.isEmpty || blue.isEmpty) return false
        synchronized(lock) {
            version = (root["v"] as? Double)?.toInt() ?: 0
            redMatrix = red
            blueMatrix = blue
            refreshCommunityFilterLocked()
            catalogVersionValue++
        }
        return true
    }

    /** Wrapped `{standard:{p,b,m}}` (`bs-live-muster?standard=1`) or flat `{p,b,m}` (bundled `live-standard.json`). */
    /** Creation time `t` (ms) of the loaded standard vectors, or null if unknown. */
    @Volatile var standardStamp: Long? = null
        private set

    /**
     * Android deviation: an incoming set whose `t` is older than the loaded one is rejected. On iOS the
     * online `bs-live-muster?standard=1` replaces the bundled `live-standard.json` even when it is older; in
     * December 2026 the online set (t = 1794918307904, 495 bans) was older than the bundled one
     * (t = 1795715659074, 540 bans) and read real Shelly and Bull bans as Nori.
     */
    fun loadStandard(json: String): Boolean {
        val root = runCatching { MiniJson.parse(json).jsonObject() }.getOrNull() ?: return false
        val body = root["standard"].jsonObject() ?: root
        val stamp = (body["t"] as? Number)?.toLong()?.takeIf { it > 1_000_000_000_000L }
        val current = standardStamp
        if (stamp != null && current != null && stamp < current) return false
        val picks = decodeStandardMatrix(entries(body["p"]), 300, normalizeBrawlerKey = true)
        val bans = decodeStandardMatrix(entries(body["b"]), 300, normalizeBrawlerKey = true)
        val maps = decodeStandardMatrix(entries(body["m"]), 480, normalizeBrawlerKey = false)
        if (picks.isEmpty && bans.isEmpty && maps.isEmpty) return false
        synchronized(lock) {
            // New brawlers may be known to one set only.
            if (!picks.isEmpty) standardPickMatrix = picks.withMissingFrom(standardPickMatrix)
            if (!bans.isEmpty) standardBanMatrix = bans.withMissingFrom(standardBanMatrix)
            if (!maps.isEmpty) standardMapMatrix = maps
            refreshCommunityFilterLocked()
            catalogVersionValue++
        }
        if (stamp != null) standardStamp = stamp
        return true
    }

    /** Community vectors `{muster:[{art:"b2"|"p2"|"m2", k, v}]}` from `bs-live-muster`. */
    fun loadCommunity(json: String): Boolean {
        val root = runCatching { MiniJson.parse(json).jsonObject() }.getOrNull() ?: return false
        val list = root["muster"].jsonArray() ?: return false
        if (list.isEmpty()) return false
        val rawPicks = ArrayList<Pair<String, List<Any?>>>()
        val rawBans = ArrayList<Pair<String, List<Any?>>>()
        val rawMaps = ArrayList<Pair<String, List<Any?>>>()
        for (e in list) {
            val o = e.jsonObject() ?: continue
            val k = o["k"] as? String ?: continue
            val v = o["v"].jsonArray() ?: continue
            when (o["art"] as? String) {
                "b2" -> rawBans.add(k to v)
                "p2" -> rawPicks.add(k to v)
                "m2" -> rawMaps.add(k to v)
            }
        }
        // Cap to the newest vectors.
        val bans = decodeStandardMatrix(rawBans.take(1200), 300, normalizeBrawlerKey = true)
        val picks = decodeStandardMatrix(rawPicks.take(1200), 300, normalizeBrawlerKey = true)
        val maps = decodeStandardMatrix(rawMaps.take(600), 480, normalizeBrawlerKey = false)
        if (bans.isEmpty && picks.isEmpty && maps.isEmpty) return false
        synchronized(lock) {
            if (!bans.isEmpty) rawCommunityBanMatrix = bans
            if (!picks.isEmpty) rawCommunityPickMatrix = picks
            if (!maps.isEmpty) communityMapMatrix = maps
            refreshCommunityFilterLocked()
            catalogVersionValue++
        }
        return true
    }

    /** Community vectors left after the mislabel filter (for tests / diagnostics). */
    val filteredCommunityCounts: Pair<Int, Int>
        get() = synchronized(lock) { communityPickMatrix.count to communityBanMatrix.count }

    /**
     * iOS 258c75f `refreshCommunityFilter`: drop mislabeled community vectors. p2 is checked against
     * standard.p + sle-ref (red, blue), b2 against standard.b. A vector goes when its key is known there,
     * its best match to a DIFFERENT key is ≥ 0.90 and beats its best match to its own key by ≥ 0.08.
     * p2 is stricter: a different key from 0.80, and at least 0.45 to its own key. Many p2 vectors show an empty
     * slot, a menu or a sliding portrait (6 of 10 "MINA"); now 10 instead of 77 such pictures get a name.
     * Unknown keys (new brawlers) stay. Call with `lock` held.
     */
    private fun refreshCommunityFilterLocked() {
        communityPickMatrix = filterMislabeled(rawCommunityPickMatrix, listOf(standardPickMatrix, redMatrix, blueMatrix), otherLimit = 0.80f, minSame = 0.45f)
        val bans = filterMislabeled(rawCommunityBanMatrix, listOf(standardBanMatrix))
        // iOS 5cb40cf: red bans compare only the lower 70 %, where a "BROCK" vector showed Amber (0.98 vs 0.61).
        communityBanMatrix = if (bans.dim != 300 || standardBanMatrix.dim != 300) bans
        else filterMislabeled(bans, listOf(standardBanMatrix), ::lowerPart)
    }

    private fun filterMislabeled(
        comm: ReferenceMatrix,
        refs: List<ReferenceMatrix>,
        view: (ReferenceMatrix) -> ReferenceMatrix = { it },
        otherLimit: Float = 0.90f,
        minSame: Float = -2f,
    ): ReferenceMatrix {
        if (comm.isEmpty) return comm
        val dim = comm.dim
        val usable = refs.filter { !it.isEmpty && it.dim == dim }.map(view)
        val seen = view(comm)
        if (usable.isEmpty()) return comm
        val knownKeys = usable.flatMap { it.keys }.toHashSet()
        val keepKeys = ArrayList<String>(comm.count)
        val keepData = FloatArray(comm.data.size)
        var o = 0
        for (i in 0 until comm.count) {
            val key = comm.keys[i]
            var drop = false
            if (key in knownKeys) {
                var same = -2f
                var other = -2f
                for (m in usable) {
                    for (j in 0 until m.count) {
                        var d = 0f
                        val a = i * seen.dim
                        val b = j * m.dim
                        for (x in 0 until m.dim) d += seen.data[a + x] * m.data[b + x]
                        if (m.keys[j] == key) { if (d > same) same = d } else if (d > other) other = d
                    }
                }
                drop = (other >= otherLimit && other - same >= 0.08f) || same < minSame
            }
            if (!drop) {
                keepKeys.add(key)
                System.arraycopy(comm.data, i * dim, keepData, o, dim)
                o += dim
            }
        }
        if (keepKeys.size == comm.count) return comm
        return ReferenceMatrix(keepKeys, keepData.copyOf(o), dim)
    }

    private fun entries(node: Any?): List<Pair<String, List<Any?>>> {
        val arr = node.jsonArray() ?: return emptyList()
        val out = ArrayList<Pair<String, List<Any?>>>(arr.size)
        for (e in arr) {
            val o = e.jsonObject() ?: continue
            val k = o["k"] as? String ?: continue
            val v = o["v"].jsonArray() ?: continue
            out.add(k to v)
        }
        return out
    }

    // ── Matching ──

    /** Exact port of `lvFinden` + `lvRefFinden(f, blau)` from `live-ui.js` (with `p2` community picks). */
    fun matchPick(
        featureVectors: List<FloatArray>,
        isBlue: Boolean,
        excludedKeys: Set<String> = emptySet(),
    ): ReferenceMatch? {
        val first = featureVectors.firstOrNull()
        if (first != null && !hasRealPortraitChannels(first, isBlue)) return null
        val stdPicks: ReferenceMatrix
        val commPicks: ReferenceMatrix
        val refs: ReferenceMatrix
        val altRefs: ReferenceMatrix
        synchronized(lock) {
            stdPicks = standardPickMatrix
            commPicks = communityPickMatrix
            refs = if (isBlue) blueMatrix else redMatrix
            altRefs = if (isBlue) redMatrix else blueMatrix
        }

        // 1) Curated standard vectors.
        val stdHit = bestAcrossShifts(featureVectors, stdPicks, excludedKeys)
        if (stdHit != null) {
            val gap = stdHit.score - stdHit.secondScore
            if ((stdHit.score > 0.85f && gap > 0.035f) || (stdHit.score > 0.78f && gap > 0.16f)) return stdHit
        }

        val commHit = bestAcrossShifts(featureVectors, commPicks, excludedKeys)

        // 2) Side-specific `sle-ref.json`.
        val top = bestAcrossShifts(featureVectors, refs, excludedKeys)
        if (top != null) {
            val gap = top.score - top.secondScore
            val minScore = if (isBlue) 0.50f else 0.52f
            val minGap = if (isBlue) 0.12f else 0.080f
            if ((top.score >= 0.68f && gap >= 0.065f) ||
                (top.score >= minScore && gap >= minGap) ||
                (top.score >= 0.43f && gap >= 0.20f)
            ) return top
            // Cross-source consensus.
            if (top.score >= 0.46f && gap >= 0.055f) {
                if (stdHit != null && stdHit.key == top.key && stdHit.score >= 0.72f) {
                    return ReferenceMatch(top.key, max(stdHit.score, top.score), top.secondScore)
                }
                if (commHit != null && commHit.key == top.key && commHit.score >= 0.74f) {
                    return ReferenceMatch(top.key, max(commHit.score, top.score), top.secondScore)
                }
            }
        }

        // 3) Community `p2` vectors only after sle-ref and only when they agree with it (iOS 753a305):
        //    several p2 entries are mislabeled (real Brock → GUS 0.97, Gray → EDGAR 0.96, Cord → BULL 0.88).
        if (commHit != null) {
            val gap = commHit.score - commHit.secondScore
            // iOS 118d06f: a brawler missing from sle-ref.json entirely (e.g. Thunder Frogs) is not vetoed.
            val refKnowsIt = refs.keys.any { it == commHit.key }
            val agreesWithRef = !refKnowsIt || top == null || top.key == commHit.key || top.score < 0.46f
            if (agreesWithRef && ((commHit.score > 0.88f && gap > 0.035f) || (commHit.score > 0.80f && gap > 0.18f))) return commHit
        }

        // 4) Strict high-confidence cross-side fallback only.
        val alt = bestAcrossShifts(featureVectors, altRefs, excludedKeys)
        if (alt != null && alt.score >= 0.74f && (alt.score - alt.secondScore) >= 0.14f) {
            return ReferenceMatch(alt.key, alt.score * 0.94f, alt.secondScore)
        }
        return null
    }

    /** 480-dim `schrift()` map-header matching against `standard.m` and `m2`. */
    fun matchMap(featureVectors: List<FloatArray>, modeColorHint: String?): ReferenceMatch? {
        val stdMaps: ReferenceMatrix
        val commMaps: ReferenceMatrix
        synchronized(lock) {
            stdMaps = standardMapMatrix
            commMaps = communityMapMatrix
        }
        fun accept(r: ReferenceMatch?, minScore: Float, minGap: Float): ReferenceMatch? {
            if (r == null) return null
            val gap = r.score - r.secondScore
            var effective = r.score
            if (modeColorHint != null && MapCatalog.mapForKey(r.key)?.modeKey == modeColorHint) effective += 0.04f
            if (effective < minScore || gap < minGap) return null
            return ReferenceMatch(r.key, min(0.95f, effective), r.secondScore)
        }
        accept(bestAcrossShifts(featureVectors, stdMaps), 0.84f, 0.08f)?.let { return it }
        accept(bestAcrossShifts(featureVectors, commMaps), 0.86f, 0.10f)?.let { return it }
        return null
    }

    /** Ban icon matching: curated `b`, community `b2`, then strict `sle-ref.json` fallback + consensus. */
    fun matchBan(
        featureVectors: List<FloatArray>,
        fullCropVectors: List<FloatArray> = emptyList(),
        isBlueSide: Boolean = false,
        excludedKeys: Set<String> = emptySet(),
    ): ReferenceMatch? {
        val first = featureVectors.firstOrNull()
        if (first != null && !hasRealPortraitChannels(first, isBlueSide)) return null
        val stdBans: ReferenceMatrix
        val commBans: ReferenceMatrix
        val primaryRefs: ReferenceMatrix
        val secondaryRefs: ReferenceMatrix
        synchronized(lock) {
            stdBans = standardBanMatrix
            commBans = communityBanMatrix
            primaryRefs = if (isBlueSide) blueMatrix else redMatrix
            secondaryRefs = if (isBlueSide) redMatrix else blueMatrix
        }

        val stdHit = bestAcrossShifts(featureVectors, stdBans, excludedKeys)
        if (stdHit != null) {
            val gap = stdHit.score - stdHit.secondScore
            if ((stdHit.score > 0.86f && gap > 0.035f) || (stdHit.score > 0.78f && gap > 0.14f)) return stdHit
        }

        val commHit = bestAcrossShifts(featureVectors, commBans, excludedKeys)
        if (commHit != null) {
            val gap = commHit.score - commHit.secondScore
            // iOS 51eb83a: never take a b2 hit that contradicts a clear standard candidate (Amber → BROCK 0.96).
            val contradictsStd = stdHit != null && stdHit.key != commHit.key && stdHit.score >= 0.84f
            if (!contradictsStd && ((commHit.score > 0.88f && gap > 0.035f) || (commHit.score > 0.82f && gap > 0.16f))) return commHit
        }

        val refVectors = if (fullCropVectors.isEmpty()) featureVectors else fullCropVectors + featureVectors
        val refA = bestAcrossShifts(refVectors, primaryRefs, excludedKeys)
        val refB = bestAcrossShifts(refVectors, secondaryRefs, excludedKeys)
        val top = when {
            refA != null && refB != null -> if (refA.score >= refB.score) refA else refB
            else -> refA ?: refB
        }
        if (top != null) {
            val gap = top.score - top.secondScore
            if (top.score >= 0.72f && gap >= 0.14f) return top
            if (top.score >= 0.56f && gap >= 0.06f) {
                if (stdHit != null && stdHit.key == top.key && stdHit.score >= 0.72f) {
                    return ReferenceMatch(top.key, max(stdHit.score, top.score), top.secondScore)
                }
                if (commHit != null && commHit.key == top.key && commHit.score >= 0.74f) {
                    return ReferenceMatch(top.key, max(commHit.score, top.score), top.secondScore)
                }
            }
        }
        return null
    }

    /** Reference vectors without the top 3 of 10 rows, renormalized (`teilV`), per ban matrix. */
    private val lowerPartCache = java.util.WeakHashMap<ReferenceMatrix, ReferenceMatrix>()

    /**
     * Port of `banFinden` + `lvBanFinden` (website Build 867): the ban icon is aligned finely (shift ±12, size
     * ±6 %) against all ban templates, first coarsely to the 14 most similar brawlers. On the red side the pick
     * portrait reaches into the top of the icon, so only the lower 70 % count there. A name only with a clear gap.
     *
     * [vectorAt] returns the feature vector of the icon crop for (dx, dy, size) in grid units.
     */
    fun matchBanAligned(isBlueSide: Boolean, excludedKeys: Set<String>, vectorAt: (Double, Double, Double) -> FloatArray): ReferenceMatch? {
        val mats = synchronized(lock) {
            listOf(standardBanMatrix, communityBanMatrix).filter { !it.isEmpty && it.dim == 300 }
                .map { m -> if (isBlueSide) m else lowerPartCache.getOrPut(m) { lowerPart(m) } }
        }
        if (mats.isEmpty()) return null
        fun vec(a: Double, b: Double, g: Double) = vectorAt(a, b, g).let { if (isBlueSide) it else lowerPart(it, 0, it.size) }
        val best = HashMap<String, Float>()
        fun score(v: FloatArray, only: Set<String>?) {
            for (m in mats) for (i in 0 until m.count) {
                val k = m.keys[i]
                if (k in excludedKeys || (only != null && k !in only)) continue
                var acc = 0f
                val base = i * m.dim
                for (d in 0 until m.dim) acc += m.data[base + d] * v[d]
                if (acc > (best[k] ?: -2f)) best[k] = acc
            }
        }
        for (a in doubleArrayOf(-8.0, 0.0, 8.0)) for (b in doubleArrayOf(-8.0, 0.0, 8.0)) score(vec(a, b, 1.0), null)
        val top = best.entries.sortedByDescending { it.value }.take(14).map { it.key }.toSet()
        best.keys.retainAll(top)
        for (g in doubleArrayOf(0.94, 1.0, 1.06)) for (a in -12..12 step 4) for (b in -12..12 step 4) {
            score(vec(a.toDouble(), b.toDouble(), g), top)
        }
        val o = best.entries.sortedByDescending { it.value }
        val first = o.firstOrNull() ?: return null
        val s2 = o.getOrNull(1)?.value ?: 0f
        val gap = first.value - s2
        if ((first.value > 0.9f && gap > 0.03f) || (first.value > 0.84f && gap > 0.1f)) {
            return ReferenceMatch(first.key, max(0.93f, first.value), min(s2, 0.6f))
        }
        return null
    }

    companion object {
        private fun lowerPart(m: ReferenceMatrix): ReferenceMatrix {
            val dim = m.dim - 90
            val out = FloatArray(m.count * dim)
            for (i in 0 until m.count) lowerPart(m.data, i * m.dim, m.dim).copyInto(out, i * dim)
            return ReferenceMatrix(m.keys, out, dim)
        }

        private fun lowerPart(v: FloatArray, base: Int, dim: Int): FloatArray {
            val o = v.copyOfRange(base + 90, base + dim)
            val mean = o.average().toFloat()
            var s = 0f
            for (i in o.indices) { o[i] -= mean; s += o[i] * o[i] }
            val n = kotlin.math.sqrt(s).let { if (it > 0f) it else 1f }
            for (i in o.indices) o[i] /= n
            return o
        }


        private fun decodeBase64Matrix(entries: List<Any?>): ReferenceMatrix {
            val keys = ArrayList<String>(entries.size)
            val data = FloatArray(entries.size * 300)
            var o = 0
            val dec = Base64.getDecoder()
            for (e in entries) {
                val obj = e.jsonObject() ?: continue
                val k = obj["k"] as? String ?: continue
                val v = obj["v"] as? String ?: continue
                val raw = runCatching { dec.decode(v) }.getOrNull() ?: continue
                if (raw.size != 300) continue
                keys.add(BrawlerCatalog.canonicalKey(k))
                for (i in 0 until 300) data[o++] = raw[i].toFloat() / 127f // Int8 bit pattern
            }
            return ReferenceMatrix(keys, if (o == data.size) data else data.copyOf(o), 300)
        }

        private fun decodeStandardMatrix(
            entries: List<Pair<String, List<Any?>>>,
            dim: Int,
            normalizeBrawlerKey: Boolean,
        ): ReferenceMatrix {
            val keys = ArrayList<String>(entries.size)
            val data = FloatArray(entries.size * dim)
            var o = 0
            val scratch = FloatArray(dim)
            for ((k, v) in entries) {
                if (v.size != dim) continue
                var normSq = 0f
                var ok = true
                for (i in 0 until dim) {
                    val d = v[i] as? Double
                    if (d == null) { ok = false; break }
                    val f = (d / 1000.0).toFloat()
                    scratch[i] = f
                    normSq += f * f
                }
                if (!ok) continue
                val norm = sqrt(normSq)
                if (norm > 0.01f) {
                    val inv = 1f / norm
                    keys.add(if (normalizeBrawlerKey) BrawlerCatalog.canonicalKey(k) else BrawlerCatalog.normalizeKey(k))
                    for (i in 0 until dim) data[o++] = scratch[i] * inv
                }
            }
            return ReferenceMatrix(keys, if (o == data.size) data else data.copyOf(o), dim)
        }

        /** Dot product (`LDK.aehnlich`); -2 for mismatched or empty vectors. */
        fun dotProduct(a: FloatArray, b: FloatArray): Float {
            if (a.size != b.size || a.isEmpty()) return -2f
            var r = 0f
            for (i in a.indices) r += a[i] * b[i]
            return r
        }

        /**
         * True if a 300-dim 10×10 RGB vector shows real portrait detail rather than an empty
         * team-colored slot (empty red `?` boxes have max(stdG, stdB) ≈ 0.005).
         */
        fun hasRealPortraitChannels(vec: FloatArray, isBlue: Boolean): Boolean {
            if (vec.size != 300) return false
            var sr = 0f; var sg = 0f; var sb = 0f
            var sr2 = 0f; var sg2 = 0f; var sb2 = 0f
            for (k in 0 until 100) {
                val r = vec[k * 3]; val g = vec[k * 3 + 1]; val b = vec[k * 3 + 2]
                sr += r; sg += g; sb += b
                sr2 += r * r; sg2 += g * g; sb2 += b * b
            }
            val inv = 0.01f
            val stdR = sqrt(max(0f, sr2 * inv - (sr * inv) * (sr * inv)))
            val stdG = sqrt(max(0f, sg2 * inv - (sg * inv) * (sg * inv)))
            val stdB = sqrt(max(0f, sb2 * inv - (sb * inv) * (sb * inv)))
            return if (isBlue) {
                max(stdR, stdG) >= 0.022f
            } else {
                stdR >= 0.022f && max(stdG, stdB) >= 0.020f
            }
        }

        /** Global top-2 distinct keys across all rows and all shifts (`vDSP_mmul` on iOS, plain loops here). */
        internal fun bestAcrossShifts(
            featureVectors: List<FloatArray>,
            matrix: ReferenceMatrix,
            excludedKeys: Set<String> = emptySet(),
        ): ReferenceMatch? {
            val rows = matrix.count
            val dim = matrix.dim
            if (rows == 0 || dim == 0 || featureVectors.isEmpty()) return null
            val shifts = featureVectors.filter { it.size == dim }
            if (shifts.isEmpty()) return null

            val bestByKey = HashMap<String, Float>(min(rows, 140) * 2)
            val data = matrix.data
            for (i in 0 until rows) {
                val k = matrix.keys[i]
                if (excludedKeys.isNotEmpty() && k in excludedKeys) continue
                val base = i * dim
                var rowMax = Float.NEGATIVE_INFINITY
                for (s in shifts) {
                    var acc = 0f
                    for (d in 0 until dim) acc += data[base + d] * s[d]
                    if (acc > rowMax) rowMax = acc
                }
                val prev = bestByKey[k]
                if (prev == null || rowMax > prev) bestByKey[k] = rowMax
            }

            var b1Key: String? = null
            var b1 = -2f
            var b2 = -2f
            for ((k, s) in bestByKey) {
                if (s > b1) {
                    b2 = b1; b1 = s; b1Key = k
                } else if (s > b2) {
                    b2 = s
                }
            }
            val top = b1Key ?: return null
            return ReferenceMatch(top, b1, max(0f, b2))
        }
    }
}
