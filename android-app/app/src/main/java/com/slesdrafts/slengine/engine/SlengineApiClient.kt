package com.slesdrafts.slengine.engine

import com.slesdrafts.slengine.model.BanRecommendation
import com.slesdrafts.slengine.model.BrawlerCatalog
import com.slesdrafts.slengine.model.BrawlerRole
import com.slesdrafts.slengine.model.DangerWarning
import com.slesdrafts.slengine.model.DraftMapInfo
import com.slesdrafts.slengine.model.DraftPhase
import com.slesdrafts.slengine.model.DraftSnapshot
import com.slesdrafts.slengine.model.MapCatalog
import com.slesdrafts.slengine.model.MatchupSummary
import com.slesdrafts.slengine.model.PickGrade
import com.slesdrafts.slengine.model.PickHistoryEntry
import com.slesdrafts.slengine.model.PickRecommendation
import com.slesdrafts.slengine.model.SlengineEvaluation
import com.slesdrafts.slengine.model.SlengineSettings
import com.slesdrafts.slengine.model.TeamColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

object SlengineApiClient {
    private const val ENGINE_URL = "https://slesdrafts.com/.netlify/functions/bs-slengine"
    private const val SKELETON_URL = "https://slesdrafts.com/.netlify/functions/bs-slengine?skelett=1"
    private const val BAN_PLANS_URL = "https://slesdrafts.com/assets/ban-plaene.json"
    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

    private val client = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .writeTimeout(6, TimeUnit.SECONDS)
        .build()

    private data class BanPlanItem(val key: String, val roh: Double, val pg: Double)
    private data class BanPlanSide(val plan: List<BanPlanItem>, val einz: List<BanPlanItem>)
    private data class BanPlanMap(val a: BanPlanSide?, val b: BanPlanSide?)

    private val cachedBanPlans = ConcurrentHashMap<String, BanPlanMap>()
    @Volatile
    private var banPlansLoadedAtMs: Long = 0L

    private data class CachedEval(val eval: SlengineEvaluation, val storedAtMs: Long)
    private val evalCache = ConcurrentHashMap<String, CachedEval>()

    suspend fun refreshMapCatalog() = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder().url(SKELETON_URL).build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext
                val body = resp.body?.string() ?: return@withContext
                val root = JSONObject(body)
                if (!root.optBoolean("ok", false)) return@withContext
                val mapsArr = root.optJSONObject("ranked")?.optJSONArray("maps") ?: return@withContext
                val list = mutableListOf<DraftMapInfo>()
                for (i in 0 until mapsArr.length()) {
                    val m = mapsArr.optJSONObject(i) ?: continue
                    val k = m.optString("k")
                    if (k.isEmpty()) continue
                    val name = MapCatalog.prettifyName(k, m.optString("name", k))
                    val mo = m.optString("mo", "")
                    val n = m.optInt("n", 0)
                    list.add(DraftMapInfo(k, name, mo, n))
                }
                MapCatalog.update(list)
            }
        } catch (_: Exception) {
        }
    }

    suspend fun loadBanPlansIfNeeded() = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        if (now - banPlansLoadedAtMs < 3_600_000L && cachedBanPlans.isNotEmpty()) return@withContext
        try {
            val req = Request.Builder().url(BAN_PLANS_URL).build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext
                val body = resp.body?.string() ?: return@withContext
                val pObj = JSONObject(body).optJSONObject("p") ?: return@withContext
                val keys = pObj.keys()
                while (keys.hasNext()) {
                    val mapKey = keys.next()
                    val entryObj = pObj.optJSONObject(mapKey) ?: continue
                    cachedBanPlans[mapKey] = BanPlanMap(
                        a = parseBanSide(entryObj.optJSONObject("a")),
                        b = parseBanSide(entryObj.optJSONObject("b"))
                    )
                }
                banPlansLoadedAtMs = now
            }
        } catch (_: Exception) {
        }
    }

    private fun parseBanSide(obj: JSONObject?): BanPlanSide? {
        if (obj == null) return null
        return BanPlanSide(
            plan = parseBanItems(obj.optJSONArray("plan")),
            einz = parseBanItems(obj.optJSONArray("einz"))
        )
    }

    private fun parseBanItems(arr: JSONArray?): List<BanPlanItem> {
        if (arr == null) return emptyList()
        val out = mutableListOf<BanPlanItem>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val k = o.optString("k")
            if (k.isNotEmpty()) {
                out.add(BanPlanItem(k, o.optDouble("roh", 0.0), o.optDouble("pg", 0.0)))
            }
        }
        return out
    }

    private fun banRecommendations(draft: DraftSnapshot, english: Boolean): List<BanRecommendation> {
        val entry = cachedBanPlans[draft.mapKey] ?: return emptyList()
        val sidePlan = (if (draft.firstPick == TeamColor.BLUE) entry.a else entry.b) ?: return emptyList()
        val alreadyBanned = draft.bans.map { BrawlerCatalog.canonicalKey(it) }.toSet()
        val seen = HashSet<String>()
        val results = mutableListOf<BanRecommendation>()
        for (item in sidePlan.plan + sidePlan.einz) {
            val k = BrawlerCatalog.canonicalKey(item.key)
            if (k in alreadyBanned || !seen.add(k)) continue
            val pp = item.roh * 100.0
            val ratePct = Math.round(item.pg * 100.0).toInt()
            val reason = if (english) {
                String.format(Locale.US, "+%.1f pts · Enemy bans %d%%", pp, ratePct)
            } else {
                String.format(Locale.GERMANY, "+%.1f Pkt · Gegner bannt %d%%", pp, ratePct)
            }
            results.add(BanRecommendation(k, BrawlerCatalog.displayName(k), reason, item.roh))
            if (results.size >= 5) break
        }
        return results
    }

    suspend fun evaluate(
        draft: DraftSnapshot,
        settings: SlengineSettings = SlengineSettings(),
        p11Keys: Set<String> = emptySet(),
        favoriteKeys: Set<String> = emptySet()
    ): SlengineEvaluation = withContext(Dispatchers.IO) {
        val cacheKey = buildString {
            append(draft.changeSignature)
            append("|").append(settings.style.apiValue)
            append("|").append(settings.model)
            append("|").append(settings.rankBlue).append(":").append(settings.rankRed)
            append("|").append(settings.english)
            append("|").append(settings.onlyPower11).append(":").append(p11Keys.size)
            append("|").append(settings.onlyFavorites).append(":").append(favoriteKeys.size)
        }
        val now = System.currentTimeMillis()
        evalCache[cacheKey]?.let { hit ->
            if (now - hit.storedAtMs < 300_000L) return@withContext hit.eval
        }

        if (draft.phase == DraftPhase.BAN) {
            loadBanPlansIfNeeded()
        }

        val activeTeam = draft.currentTurnTeam
        // iOS: evaluate() falls back to evaluateViaGETFallback when the POST fails. The server
        // answers app POSTs with 403 ("nur slesdrafts.com"), so after a 403 the POST is skipped
        // for a while instead of costing two round trips per change.
        val postBlocked = now - postForbiddenAtMs < 10 * 60_000L
        val result = try {
            if (postBlocked) throw IllegalStateException("POST gesperrt")
            evaluateViaPost(draft, settings, p11Keys, favoriteKeys, activeTeam)
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            if (e.message == "HTTP 403") postForbiddenAtMs = now
            evaluateViaGetFallback(draft, activeTeam, settings)
        }

        if (evalCache.size > 32) evalCache.clear()
        evalCache[cacheKey] = CachedEval(result, now)
        result
    }

    @Volatile
    private var postForbiddenAtMs: Long = 0L

    /** Port of iOS `evaluateViaGETFallback`: GET bs-slengine?map=…&erst=…&n=5&schmal=1. */
    private fun evaluateViaGetFallback(
        draft: DraftSnapshot,
        activeTeam: TeamColor?,
        settings: SlengineSettings
    ): SlengineEvaluation {
        val url = StringBuilder(ENGINE_URL)
        fun q(name: String, value: String) {
            url.append(if (url.contains('?')) '&' else '?')
                .append(name).append('=').append(java.net.URLEncoder.encode(value, "UTF-8"))
        }
        q("map", draft.mapKey)
        q("erst", if (draft.firstPick == TeamColor.BLUE) "a" else "b")
        q("n", "5")
        q("schmal", "1")
        if (draft.bluePicks.isNotEmpty()) q("a", draft.bluePicks.joinToString(","))
        if (draft.redPicks.isNotEmpty()) q("b", draft.redPicks.joinToString(","))
        if (draft.bans.isNotEmpty()) q("bans", draft.bans.joinToString(","))
        if (activeTeam != null) q("seite", if (activeTeam == TeamColor.BLUE) "a" else "b")

        val req = Request.Builder().url(url.toString()).get().build()
        val root = client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
            JSONObject(resp.body?.string() ?: throw IllegalStateException("Empty body"))
        }
        if (!root.optBoolean("ok", false)) {
            throw IllegalStateException(root.optString("error", root.optString("fehler", "unbekannt")))
        }
        return parseGetResponse(root, draft, activeTeam, settings)
    }

    internal fun parseGetResponse(
        root: JSONObject,
        draft: DraftSnapshot,
        activeTeam: TeamColor?,
        settings: SlengineSettings
    ): SlengineEvaluation {
        val arr = root.optJSONArray("vorschlaege") ?: JSONArray()
        val picks = (0 until minOf(5, arr.length())).mapNotNull { i ->
            val item = arr.optJSONObject(i) ?: return@mapNotNull null
            val raw = item.optString("k")
            if (raw.isEmpty()) return@mapNotNull null
            val key = BrawlerCatalog.canonicalKey(raw)
            val sieg = item.optDouble("sieg", 0.5)
            val jetzt = if (item.has("jetzt")) item.optDouble("jetzt", sieg) else sieg
            PickRecommendation(
                key = key,
                displayName = BrawlerCatalog.displayName(key),
                winChance = sieg,
                rawScore = sieg,
                instantDelta = (jetzt - sieg) * 100.0
            )
        }
        val bans = if (draft.phase == DraftPhase.BAN || draft.totalPicks == 0) {
            banRecommendations(draft, settings.english)
        } else emptyList()
        return SlengineEvaluation(
            mapKey = draft.mapKey,
            blueWinChance = root.optDouble("chance", 0.5).let { if (it.isNaN()) 0.5 else it },
            confidence = 0.7,
            activeTeam = activeTeam,
            picks = picks,
            bans = bans
        )
    }

    private suspend fun evaluateViaPost(
        draft: DraftSnapshot,
        settings: SlengineSettings,
        p11Keys: Set<String>,
        favoriteKeys: Set<String>,
        activeTeam: TeamColor?
    ): SlengineEvaluation {
        val activeSide = if (activeTeam == TeamColor.RED) "b" else "a"
        val stateObj = buildStateObject(draft, settings)

        val calls = JSONArray()
        calls.put(makeCall("pA", JSONArray()))
        calls.put(makeCall("sicher", JSONArray().apply {
            put(JSONArray(draft.bluePicks))
            put(JSONArray(draft.redPicks))
        }))
        val zuegeIdx = if (draft.totalPicks < 6) {
            val idx = calls.length()
            calls.put(makeCall("zuege", JSONArray().put(activeSide)))
            idx
        } else null

        val matchupsIdx = if (draft.bluePicks.isNotEmpty() && draft.redPicks.isNotEmpty()) {
            val idx = calls.length()
            calls.put(makeCall("matchups", JSONArray().put("a")))
            idx
        } else null

        val batch1 = postFern(stateObj, calls)
        val blueWin = extractDouble(batch1.optJSONObject(0))?.coerceIn(0.01, 0.99) ?: 0.5
        val confidence = extractConfidence(batch1.optJSONObject(1))

        val usedKeys = (draft.bluePicks + draft.redPicks + draft.bans)
            .map { BrawlerCatalog.canonicalKey(it) }
            .toSet()

        var picks = mutableListOf<PickRecommendation>()
        var p11LostPoints: Double? = null
        var p11SkippedBest: String? = null

        if (zuegeIdx != null && batch1.length() > zuegeIdx) {
            val fullMeta = extractRecommendations(
                entry = batch1.optJSONObject(zuegeIdx),
                limit = 60,
                activeSide = activeSide,
                isDoublePick = draft.isDoublePickTurn,
                usedKeys = usedKeys
            )
            var working = fullMeta

            // Turn-aware personal P11 / Favorites filter (ONLY on YOUR own pick turn when slot is known!)
            val wantP11 = settings.onlyPower11 && p11Keys.isNotEmpty()
            val wantFav = settings.onlyFavorites && favoriteKeys.isNotEmpty()
            val isPersonalTurn = (activeTeam == TeamColor.BLUE) && (draft.myBlueSlot == null || draft.isMyOwnPickTurn)

            if ((wantP11 || wantFav) && isPersonalTurn) {
                val allowedPool = when {
                    wantP11 && wantFav -> {
                        val inter = p11Keys.intersect(favoriteKeys)
                        if (inter.isEmpty()) favoriteKeys else inter
                    }
                    wantFav -> favoriteKeys
                    else -> p11Keys
                }
                val bestOverall = fullMeta.firstOrNull()
                val filteredOnly = fullMeta.filter { BrawlerCatalog.canonicalKey(it.key) in allowedPool }
                if (filteredOnly.isNotEmpty()) {
                    if (bestOverall != null && bestOverall.key != filteredOnly.first().key) {
                        val diff = ((bestOverall.winChance - filteredOnly.first().winChance) * 100.0).coerceAtLeast(0.0)
                        if (diff >= 0.3) {
                            p11LostPoints = diff
                            p11SkippedBest = bestOverall.displayName
                        }
                    }
                    working = filteredOnly
                }
            }

            // Official `lvPaare` Duo-Pick pairing at Picks 2+3 and Picks 4+5
            if (draft.isDoublePickTurn && activeTeam != null) {
                val teamPicks = if (activeTeam == TeamColor.BLUE) draft.bluePicks else draft.redPicks
                val isFP = activeTeam == draft.firstPick
                val partnerPool = if (isPersonalTurn && (wantP11 || wantFav) && draft.myBlueSlot != null) {
                    fullMeta
                } else {
                    working
                }
                working = buildDuoPairs(working, partnerPool, teamPicks, isFP, usedKeys)
            }

            picks = working.take(16).toMutableList()
        }

        val matchups = if (matchupsIdx != null && batch1.length() > matchupsIdx) {
            extractMatchups(batch1.optJSONObject(matchupsIdx))
        } else null

        // Batch 2: reasons (`gruende`) for top 4 + counter gain (`lvKonter`) + `lastPickGefahr`
        var danger: DangerWarning? = null
        val topDetailCount = minOf(4, picks.size)
        if (topDetailCount > 0) {
            val detailCalls = JSONArray()
            for (i in 0 until topDetailCount) {
                detailCalls.put(makeCall("gruende", JSONArray().put(activeSide).put(picks[i].key)))
            }
            val queryKonter = draft.totalPicks >= 3
            val konterStart = detailCalls.length()
            val konterCount = minOf(2, topDetailCount)
            if (queryKonter) {
                for (i in 0 until konterCount) {
                    detailCalls.put(makeCall("lvKonter", JSONArray().put(activeSide).put(picks[i].key)))
                }
            }
            val dangerIdx = if (draft.totalPicks in 4..5) {
                val idx = detailCalls.length()
                detailCalls.put(makeCall("lastPickGefahr", JSONArray().put(activeSide).put(picks[0].key)))
                idx
            } else null

            try {
                val batch2 = postFern(stateObj, detailCalls)
                for (i in 0 until minOf(topDetailCount, batch2.length())) {
                    val reasons = extractReasons(batch2.optJSONObject(i))
                    picks[i] = picks[i].copy(reasons = reasons)
                }
                if (queryKonter) {
                    for (i in 0 until konterCount) {
                        val gain = extractCounterGain(batch2.optJSONObject(konterStart + i))
                        if (gain != null) {
                            picks[i] = picks[i].copy(counterGain = gain)
                        }
                    }
                }
                if (dangerIdx != null && batch2.length() > dangerIdx) {
                    danger = extractDanger(batch2.optJSONObject(dangerIdx))
                }
            } catch (_: Exception) {
            }
        }

        val bans = if (draft.phase == DraftPhase.BAN || draft.totalPicks == 0) {
            banRecommendations(draft, settings.english)
        } else emptyList()

        val result = SlengineEvaluation(
            mapKey = draft.mapKey,
            blueWinChance = blueWin,
            confidence = confidence,
            activeTeam = activeTeam,
            picks = picks,
            bans = bans,
            matchups = matchups,
            dangerWarning = danger,
            p11LostWinPoints = p11LostPoints,
            p11SkippedBestName = p11SkippedBest
        )
        return result
    }

    /** Exact chess-style pick grader comparing the picked brawler against pre-pick `zuege`. */
    suspend fun gradePick(
        beforeDraft: DraftSnapshot,
        pickedKey: String,
        team: TeamColor,
        pickNumber: Int,
        settings: SlengineSettings
    ): PickHistoryEntry? = withContext(Dispatchers.IO) {
        try {
            val side = if (team == TeamColor.RED) "b" else "a"
            val beforeState = buildStateObject(beforeDraft, settings)
            val afterDraft = if (team == TeamColor.BLUE) {
                beforeDraft.copy(bluePicks = beforeDraft.bluePicks + pickedKey)
            } else {
                beforeDraft.copy(redPicks = beforeDraft.redPicks + pickedKey)
            }
            val afterState = buildStateObject(afterDraft, settings)

            val calls = JSONArray().apply {
                put(makeCall("pA", JSONArray(), 0))
                put(makeCall("zuege", JSONArray().put(side), 0))
                put(makeCall("pA", JSONArray(), 1))
            }
            val bodyObj = JSONObject().apply {
                put("df", "all")
                put("sts", JSONArray().put(beforeState).put(afterState))
                put("c", calls)
            }
            val results = postRawBody(bodyObj)
            if (results.length() < 3) return@withContext null

            val pBeforeBlue = extractDouble(results.optJSONObject(0)) ?: 0.5
            val pAfterBlue = extractDouble(results.optJSONObject(2)) ?: pBeforeBlue
            val pBeforeTeam = if (team == TeamColor.BLUE) pBeforeBlue else 1.0 - pBeforeBlue
            val pAfterTeam = if (team == TeamColor.BLUE) pAfterBlue else 1.0 - pAfterBlue

            val arr = results.optJSONObject(1)?.optJSONArray("v") ?: JSONArray()
            val canonPicked = BrawlerCatalog.canonicalKey(pickedKey)
            var bestKey: String? = null
            var bestWert = 0.5
            var secondWert = 0.5
            var pickedWert: Double? = null
            var pickedRank = 0

            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val k = BrawlerCatalog.canonicalKey(item.optString("k"))
                val w = if (item.has("wert")) item.optDouble("wert", 0.5) else item.optDouble("sieg", 0.5)
                if (i == 0) {
                    bestKey = k
                    bestWert = w
                } else if (i == 1) {
                    secondWert = w
                }
                if (k == canonPicked) {
                    pickedWert = w
                    pickedRank = i + 1
                }
            }

            val lossPoints = ((bestWert - (pickedWert ?: bestWert)) * 100.0).coerceAtLeast(0.0)
            val leadOverSecond = ((bestWert - secondWert) * 100.0).coerceAtLeast(0.0)
            val grade = PickGrade.classify(lossPoints, leadOverSecond, pickedRank)
            val deltaPoints = (pAfterTeam - pBeforeTeam) * 100.0

            PickHistoryEntry(
                brawlerKey = canonPicked,
                team = team,
                pickNumber = pickNumber,
                grade = grade,
                rank = pickedRank,
                deltaPoints = deltaPoints,
                betterKey = if (bestKey != null && bestKey != canonPicked && lossPoints >= 1.8) bestKey else null
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun buildDuoPairs(
        recs: List<PickRecommendation>,
        partnerCandidates: List<PickRecommendation>,
        teamPicks: List<String>,
        isFirstPickTeam: Boolean,
        usedKeys: Set<String>
    ): List<PickRecommendation> {
        if (recs.isEmpty() || partnerCandidates.size < 2) return recs

        fun isThrower(k: String): Boolean = BrawlerCatalog.info(k)?.role == BrawlerRole.THROWER
        val teamHasThrower = isFirstPickTeam && teamPicks.any { isThrower(it) }
        fun isBadPair(a: String, b: String): Boolean {
            if (a == b || b in usedKeys) return true
            if (isThrower(a) && isThrower(b)) return true
            if (teamHasThrower && (isThrower(a) || isThrower(b))) return true
            return false
        }

        val allowedPartners = partnerCandidates.map { it.key }.toSet()
        val result = mutableListOf<PickRecommendation>()
        val seenPairs = HashSet<String>()
        val counts = HashMap<String, Int>()

        for (rec in recs) {
            if (result.size >= 8) break
            var partner = rec.partnerKey
            if (partner == null || partner !in allowedPartners || isBadPair(rec.key, partner)) {
                partner = partnerCandidates.firstOrNull { !isBadPair(rec.key, it.key) }?.key
            }
            if (partner == null) continue
            val sig = listOf(rec.key, partner).sorted().joinToString("+")
            if (!seenPairs.add(sig)) continue
            if ((counts[rec.key] ?: 0) >= 2 || (counts[partner] ?: 0) >= 2) continue
            if (result.isEmpty() && teamHasThrower && isThrower(rec.key)) continue

            counts[rec.key] = (counts[rec.key] ?: 0) + 1
            counts[partner] = (counts[partner] ?: 0) + 1
            result.add(
                rec.copy(
                    partnerKey = partner,
                    partnerName = BrawlerCatalog.displayName(partner)
                )
            )
        }
        return if (result.isEmpty()) recs else result
    }

    private fun buildStateObject(draft: DraftSnapshot, settings: SlengineSettings): JSONObject {
        val fak = JSONObject().apply {
            put("map", true)
            put("synergie", true)
            put("konter", true)
            put("rolle", true)
            put("meta", true)
        }
        val sObj = JSONObject().apply {
            put("a", JSONArray(draft.bluePicks))
            put("b", JSONArray(draft.redPicks))
            put("bans", JSONArray(draft.bans))
            put("ma", draft.mapKey)
            put("mo", draft.modeKey)
            put("erst", if (draft.firstPick == TeamColor.BLUE) "a" else "b")
            put("ra", settings.rankBlue)
            put("rb", settings.rankRed)
            put("modell", settings.model)
            put("stil", settings.style.apiValue)
            put("fak", fak)
        }
        return JSONObject().apply {
            put("S", sObj)
            put("gb", JSONArray())
            put("so", 0)
            put("lang", if (settings.english) "en" else "de")
        }
    }

    private fun makeCall(name: String, args: JSONArray, stateIndex: Int = 0): JSONArray =
        JSONArray().apply {
            put(name)
            put(args)
            put(stateIndex)
        }

    private suspend fun postFern(stateObj: JSONObject, calls: JSONArray): JSONArray {
        val bodyObj = JSONObject().apply {
            put("df", "all")
            put("sts", JSONArray().put(stateObj))
            put("c", calls)
        }
        return postRawBody(bodyObj)
    }

    private suspend fun postRawBody(bodyObj: JSONObject): JSONArray {
        val bodyBytes = bodyObj.toString().toRequestBody(JSON_MEDIA)
        var lastError: Exception = IllegalStateException("Slengine request failed")
        for (attempt in 0 until 2) {
            try {
                val req = Request.Builder()
                    .url(ENGINE_URL)
                    .post(bodyBytes)
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
                    val text = resp.body?.string() ?: throw IllegalStateException("Empty body")
                    val root = JSONObject(text)
                    if (!root.optBoolean("ok", false)) throw IllegalStateException("Slengine !ok")
                    return root.optJSONArray("r") ?: JSONArray()
                }
            } catch (e: Exception) {
                lastError = e
                if (attempt == 0) delay(250L)
            }
        }
        throw lastError
    }

    private fun extractDouble(entry: JSONObject?): Double? {
        if (entry == null || !entry.has("v")) return null
        val v = entry.optDouble("v", Double.NaN)
        return if (v.isNaN()) null else v
    }

    private fun extractConfidence(entry: JSONObject?): Double {
        val v = entry?.optJSONObject("v") ?: return 0.7
        val q = v.optDouble("q", 0.7)
        return q.coerceIn(0.0, 1.0)
    }

    private fun extractRecommendations(
        entry: JSONObject?,
        limit: Int,
        activeSide: String,
        isDoublePick: Boolean,
        usedKeys: Set<String>
    ): List<PickRecommendation> {
        val arr = entry?.optJSONArray("v") ?: return emptyList()
        val out = mutableListOf<PickRecommendation>()
        val maxN = minOf(limit, arr.length())
        for (i in 0 until maxN) {
            val item = arr.optJSONObject(i) ?: continue
            val rawKey = item.optString("k")
            if (rawKey.isEmpty()) continue
            val key = BrawlerCatalog.canonicalKey(rawKey)
            if (key in usedKeys) continue

            val sieg = when {
                item.has("sieg") -> item.optDouble("sieg", 0.5)
                item.has("wert") -> item.optDouble("wert", 0.5)
                else -> 0.5
            }.coerceIn(0.01, 0.99)
            val jetzt = if (item.has("jetzt")) item.optDouble("jetzt", sieg) else sieg

            var partner: String? = null
            if (isDoublePick) {
                val linie = item.optJSONArray("linie")
                if (linie != null && linie.length() > 0) {
                    val step0 = linie.optJSONObject(0)
                    val side0 = step0?.optString("s")
                    val k0 = step0?.optString("k")?.let { BrawlerCatalog.canonicalKey(it) }
                    if (side0 == activeSide && k0 != null && k0 != key && k0 !in usedKeys) {
                        partner = k0
                    }
                }
            }

            out.add(
                PickRecommendation(
                    key = key,
                    displayName = BrawlerCatalog.displayName(key),
                    winChance = sieg,
                    rawScore = item.optDouble("wert", sieg),
                    partnerKey = partner,
                    partnerName = partner?.let { BrawlerCatalog.displayName(it) },
                    instantDelta = (jetzt - sieg) * 100.0
                )
            )
        }
        return out
    }

    private fun extractReasons(entry: JSONObject?): List<String> {
        val list = entry?.optJSONObject("v")?.optJSONArray("l") ?: return emptyList()
        val out = mutableListOf<String>()
        for (i in 0 until minOf(3, list.length())) {
            val txt = list.optJSONObject(i)?.optString("txt") ?: continue
            if (txt.isNotEmpty()) out.add(txt)
        }
        return out
    }

    private fun extractCounterGain(entry: JSONObject?): Int? {
        val v = entry?.optJSONObject("v") ?: return null
        val gain = v.optInt("g", Int.MIN_VALUE)
        return if (gain == Int.MIN_VALUE) null else gain
    }

    private fun extractDanger(entry: JSONObject?): DangerWarning? {
        val v = entry?.optJSONObject("v") ?: return null
        val kRaw = v.optString("k")
        if (kRaw.isEmpty()) return null
        val key = BrawlerCatalog.canonicalKey(kRaw)
        val cost = v.optDouble("d", 0.0) * 100.0
        if (cost < 3.5) return null
        return DangerWarning(key, BrawlerCatalog.displayName(key), cost)
    }

    private fun extractMatchups(entry: JSONObject?): MatchupSummary? {
        val arr = entry?.optJSONArray("v") ?: return null
        var blueAdv = 0
        var redAdv = 0
        var even = 0
        val details = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val diff = item.optDouble("d", 0.0)
            when {
                diff > 0.03 -> blueAdv++
                diff < -0.03 -> redAdv++
                else -> even++
            }
            val a = item.optString("a")
            val b = item.optString("b")
            if (a.isNotEmpty() && b.isNotEmpty() && details.size < 4) {
                val sign = if (diff >= 0) "+" else ""
                details.add("${BrawlerCatalog.displayName(a)} vs ${BrawlerCatalog.displayName(b)} ($sign${Math.round(diff * 100)}%)")
            }
        }
        return MatchupSummary(blueAdv, redAdv, even, details)
    }
}
