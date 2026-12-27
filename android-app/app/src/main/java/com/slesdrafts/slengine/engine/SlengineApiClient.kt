package com.slesdrafts.slengine.engine

import com.slesdrafts.slengine.model.L
import com.slesdrafts.slengine.model.BanRecommendation
import com.slesdrafts.slengine.model.BrawlerCatalog
import com.slesdrafts.slengine.model.BrawlerRole
import com.slesdrafts.slengine.model.DangerWarning
import com.slesdrafts.slengine.model.DraftMapInfo
import com.slesdrafts.slengine.model.DraftPhase
import com.slesdrafts.slengine.model.DraftSnapshot
import com.slesdrafts.slengine.model.MapCatalog
import com.slesdrafts.slengine.model.MatchupSummary
import com.slesdrafts.slengine.model.MatchupCell
import com.slesdrafts.slengine.model.PickGrade
import com.slesdrafts.slengine.model.PickHistoryEntry
import com.slesdrafts.slengine.model.PickRecommendation
import com.slesdrafts.slengine.model.SlengineEvaluation
import com.slesdrafts.slengine.model.SlengineSettings
import com.slesdrafts.slengine.model.TeamColor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

object SlengineApiClient {
    private const val ENGINE_URL = "https://slesdrafts.com/.netlify/functions/bs-slengine"
    private const val SKELETON_URL = "https://slesdrafts.com/.netlify/functions/bs-slengine?skelett=1"
    /** The plan the server renews by itself, the same one the website and iOS show. */
    private const val SERVER_BAN_PLANS_URL = "https://slesdrafts.com/.netlify/functions/bs-live-muster?banplan=1"
    private const val BAN_PLANS_URL = "https://slesdrafts.com/assets/ban-plaene.json"

    private val client = OkHttpClient.Builder()
        .addInterceptor(com.slesdrafts.slengine.engine.SlesdraftsApp.interceptor)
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

    private val responses = DraftResponses()
    private val banLock = Mutex()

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

    suspend fun loadBanPlansIfNeeded() = banLock.withLock { refreshBanPlans() }

    private suspend fun refreshBanPlans() = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        if (now - banPlansLoadedAtMs < 3_600_000L && cachedBanPlans.isNotEmpty()) return@withContext
        // As on the website: the plan on the server and the one of the last build, the newer one counts.
        val files = listOf(SERVER_BAN_PLANS_URL, BAN_PLANS_URL).mapNotNull { url ->
            try {
                client.newCall(Request.Builder().url(url).build()).execute().use { resp ->
                    if (resp.isSuccessful) JSONObject(resp.body?.string().orEmpty()) else null
                }
            } catch (_: Exception) {
                null
            }
        }
        val plans = parseBanPlans(newerBanPlan(files) ?: return@withContext)
        if (plans.isEmpty()) return@withContext
        cachedBanPlans.putAll(plans)
        banPlansLoadedAtMs = now
    }

    /** The server wraps the file in "plan". */
    private fun newerBanPlan(files: List<JSONObject>): JSONObject? =
        files.map { it.optJSONObject("plan") ?: it }.filter { (it.optJSONObject("p")?.length() ?: 0) > 0 }.maxByOrNull { it.optString("erstellt") }

    private fun parseBanPlans(file: JSONObject): Map<String, BanPlanMap> {
        val maps = file.optJSONObject("p") ?: return emptyMap()
        return maps.keys().asSequence().mapNotNull { key ->
            maps.optJSONObject(key)?.let { key to BanPlanMap(parseBanSide(it.optJSONObject("a")), parseBanSide(it.optJSONObject("b"))) }
        }.toMap()
    }

    internal fun bansFrom(files: List<String>, draft: DraftSnapshot): List<BanRecommendation> {
        cachedBanPlans.clear()
        newerBanPlan(files.map { JSONObject(it) })?.let { cachedBanPlans.putAll(parseBanPlans(it)) }
        return banRecommendations(draft, true)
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

    private fun exclusions(draft: DraftSnapshot, openingPick: String?, target: String?): Set<String> {
        val excluded = draft.bans.mapTo(HashSet(), BrawlerCatalog::canonicalKey)
        draft.blueIntents.mapTo(excluded, BrawlerCatalog::canonicalKey)
        target?.let { excluded.add(BrawlerCatalog.canonicalKey(it)) }
        if (draft.firstPick == TeamColor.BLUE && openingPick != null) excluded.add(openingPick)
        return excluded
    }

    private fun banRecommendations(draft: DraftSnapshot, english: Boolean, openingPick: String? = null, target: String? = null): List<BanRecommendation> {
        val entry = cachedBanPlans[draft.mapKey] ?: return emptyList()
        val sidePlan = (if (draft.firstPick == TeamColor.BLUE) entry.a else entry.b) ?: return emptyList()
        // The map's ban plan is independent of the live ranking. Keep our opener, not the enemy's.
        val excluded = exclusions(draft, openingPick, target).toMutableSet()
        val results = mutableListOf<BanRecommendation>()
        for (item in sidePlan.plan + sidePlan.einz) {
            val k = BrawlerCatalog.canonicalKey(item.key)
            if (!excluded.add(k)) continue
            val pp = item.roh * 100.0
            val ratePct = Math.round(item.pg * 100.0).toInt()
            val reason = if (english) {
                // The server only knows German and English, the app translates the rest.
                L(String.format(Locale.US, "+%.1f pts · Enemy bans %d%%", pp, ratePct))
            } else {
                String.format(Locale.GERMANY, "+%.1f Pkt · Gegner bannt %d%%", pp, ratePct)
            }
            results.add(BanRecommendation(k, BrawlerCatalog.displayName(k), reason, item.roh))
            if (results.size >= 5) break
        }
        return results
    }

    /** Run after publishing the normal plan. The hypothetical pick never enters the live board. */
    suspend fun targetedBans(draft: DraftSnapshot, settings: SlengineSettings, base: SlengineEvaluation): SlengineEvaluation {
        val target = settings.protectedBrawler ?: return base
        if (draft.phase != DraftPhase.BAN || draft.totalPicks != 0 || target in draft.bans || draft.bans.size >= 6) return base
        val simulated = draft.copy(bluePicks = listOf(target))
        return try {
            withContext(Dispatchers.IO) {
                val root = fetchGet(getUrl(simulated, "a", settings))
                withCounter(draft, settings, base, root.optJSONObject("matchups"))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            base
        }
    }

    internal fun withCounter(draft: DraftSnapshot, settings: SlengineSettings, base: SlengineEvaluation, matchups: JSONObject?): SlengineEvaluation {
        val target = settings.protectedBrawler ?: return base
        val excluded = exclusions(draft, base.picks.firstOrNull()?.key, target)
        val counter = extractThreat(matchups, excluded, minimum = 0.0)?.takeIf {
            it.ownKey == target && it.costPoints > 0 && it.counterKey.isNotBlank()
        } ?: return base
        val name = BrawlerCatalog.displayName(target)
        val reason = if (settings.english) L("${counter.counterName} counters $name") else "${counter.counterName} kontert $name"
        val ban = BanRecommendation(counter.counterKey, counter.counterName, reason, counter.costPoints / 100)
        return base.copy(bans = (listOf(ban) + base.bans.filterNot { it.key == ban.key }).take(5))
    }

    suspend fun evaluate(
        draft: DraftSnapshot,
        settings: SlengineSettings = SlengineSettings(),
        readyKeys: Set<String>? = null,
        favoriteKeys: Set<String> = emptySet()
    ): SlengineEvaluation = withContext(Dispatchers.IO) {
        val activeTeam = draft.currentTurnTeam
        // The lists themselves are part of the key: with their size alone, swapping one favourite kept the old answer.
        val pool = PickPool.of(settings, readyKeys, favoriteKeys)?.takeIf { PickPool.appliesTo(draft, activeTeam) }
        if (draft.phase == DraftPhase.BAN) {
            loadBanPlansIfNeeded()
        }

        val root = fetchGet(url(draft, settings, pool))
        parseGetResponse(root, draft, activeTeam, settings, readyKeys, favoriteKeys)
    }

    private fun url(draft: DraftSnapshot, settings: SlengineSettings, pool: PickPool?) =
        getUrl(draft, if (draft.currentTurnTeam == TeamColor.RED) "b" else "a", settings, pool?.askFor.orEmpty())

    /** Loads what [evaluate] will ask for the same draft. A failure is no news: then it asks itself. */
    suspend fun prepare(draft: DraftSnapshot, settings: SlengineSettings, readyKeys: Set<String>?, favoriteKeys: Set<String>) {
        withContext(Dispatchers.IO) {
            val pool = PickPool.of(settings, readyKeys, favoriteKeys)?.takeIf { PickPool.appliesTo(draft, draft.currentTurnTeam) }
            try {
                fetchGet(url(draft, settings, pool))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }

    /**
     * The server refuses app POSTs ("nur slesdrafts.com"), so the apps use the GET API
     * (Build 816): `bs-slengine?map&erst&a&b&bans&seite&ra&rb&modell&stil&fak&n&voll=1`.
     * It answers with chance, vorschlaege (sieg, jetzt, linie), sicher and matchups.
     */
    internal fun getUrl(draft: DraftSnapshot, side: String, settings: SlengineSettings, alsoRate: List<String> = emptyList()): String {
        val url = StringBuilder(ENGINE_URL)
        fun q(name: String, value: String) {
            url.append(if (url.contains('?')) '&' else '?')
                .append(name).append('=').append(java.net.URLEncoder.encode(value, "UTF-8"))
        }
        q("map", draft.mapKey)
        q("erst", if (draft.firstPick == TeamColor.BLUE) "a" else "b")
        if (draft.bluePicks.isNotEmpty()) q("a", draft.bluePicks.joinToString(","))
        if (draft.redPicks.isNotEmpty()) q("b", draft.redPicks.joinToString(","))
        if (draft.bans.isNotEmpty()) q("bans", draft.bans.joinToString(","))
        q("seite", side)
        if (settings.rankBlue > 0) q("ra", settings.rankBlue.toString())
        if (settings.rankRed > 0) q("rb", settings.rankRed.toString())
        q("modell", if (settings.model == "pro") "pro" else "ranked")
        q("stil", "zahlen")
        q("fak", settings.factors)
        q("n", "40")
        q("voll", "1")
        if (alsoRate.isNotEmpty()) q("auch", alsoRate.joinToString(","))
        q("lang", if (settings.english) "en" else "de")
        return url.toString()
    }

    private suspend fun fetchGet(url: String) = JSONObject(responses.get(url) { loadResponse(url) })

    private suspend fun loadResponse(url: String): String {
        var lastError: Exception = IllegalStateException("Slengine request failed")
        for (attempt in 0 until 2) {
            try {
                val req = Request.Builder().url(url).get().build()
                val text = client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
                    resp.body?.string() ?: throw IllegalStateException("Empty body")
                }
                val root = JSONObject(text)
                if (!root.optBoolean("ok", false)) {
                    throw IllegalStateException(root.optString("error", root.optString("fehler", "unbekannt")))
                }
                return text
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = e
                // Ten seconds without an answer are long enough: say so and ask again a little later.
                if (e is java.net.SocketTimeoutException) break
                if (e.message == "HTTP 429" || e.message == "HTTP 403" || SlesdraftsApp.isPaused) break
                if (attempt == 0) delay(250L)
            }
        }
        throw lastError
    }

    internal fun parseGetResponse(
        root: JSONObject,
        draft: DraftSnapshot,
        activeTeam: TeamColor?,
        settings: SlengineSettings,
        readyKeys: Set<String>? = null,
        favoriteKeys: Set<String> = emptySet()
    ): SlengineEvaluation {
        val activeSide = if (activeTeam == TeamColor.RED) "b" else "a"
        val blueWin = root.optDouble("chance", 0.5).let { if (it.isNaN()) 0.5 else it }.coerceIn(0.01, 0.99)
        val confidence = root.optJSONObject("sicher")?.optDouble("q", 0.7)?.coerceIn(0.0, 1.0) ?: 0.7

        val usedKeys = (draft.bluePicks + draft.redPicks + draft.bans)
            .map { BrawlerCatalog.canonicalKey(it) }
            .toSet()

        var picks: List<PickRecommendation> = emptyList()
        var p11LostPoints: Double? = null
        var p11SkippedBest: String? = null
        val pool = PickPool.of(settings, readyKeys, favoriteKeys)?.takeIf { PickPool.appliesTo(draft, activeTeam) }
        var poolMissed = false

        if (draft.totalPicks < 6) {
            val fullMeta = extractRecommendations(
                entry = JSONObject().put("v", root.optJSONArray("vorschlaege") ?: JSONArray()),
                limit = 100,
                activeSide = activeSide,
                isDoublePick = draft.isDoublePickTurn,
                usedKeys = usedKeys
            )
            var working = fullMeta

            if (pool != null) {
                val own = fullMeta.filter { it.key in pool.keys }
                val best = fullMeta.firstOrNull()
                if (own.isEmpty()) {
                    // Nothing in the window would leave the player alone while the timer runs: best of all, clearly marked.
                    poolMissed = fullMeta.isNotEmpty()
                } else {
                    working = own
                    if (best != null && best.key != own.first().key) {
                        val diff = ((best.winChance - own.first().winChance) * 100.0).coerceAtLeast(0.0)
                        if (diff >= 0.3) {
                            p11LostPoints = diff
                            p11SkippedBest = best.displayName
                        }
                    }
                }
            }

            // Official `lvPaare` Duo-Pick pairing at Picks 2+3 and Picks 4+5
            if (draft.isDoublePickTurn && activeTeam != null) {
                val teamPicks = if (activeTeam == TeamColor.BLUE) draft.bluePicks else draft.redPicks
                val isFP = activeTeam == draft.firstPick
                val partnerPool = if (pool != null && draft.myBlueSlot != null) {
                    fullMeta
                } else {
                    working
                }
                working = buildDuoPairs(working, partnerPool, teamPicks, isFP, usedKeys)
            }
            if (draft.phase == DraftPhase.PICK && activeTeam == TeamColor.BLUE) {
                working = rankLivePicks(working, fullMeta, usedKeys, draft, settings.factors)
            }
            picks = working.take(16)
        }

        val mu = root.optJSONObject("matchups")
        val bans = if (draft.phase == DraftPhase.BAN || draft.totalPicks == 0) {
            banRecommendations(draft, settings.english, picks.firstOrNull()?.key, settings.protectedBrawler)
        } else emptyList()

        return SlengineEvaluation(
            mapKey = draft.mapKey,
            blueWinChance = blueWin,
            confidence = confidence,
            activeTeam = activeTeam,
            picks = picks,
            bans = bans,
            matchups = extractMatchups(mu, activeSide),
            dangerWarning = extractThreat(mu, usedKeys),
            p11LostWinPoints = p11LostPoints,
            p11SkippedBestName = p11SkippedBest,
            pool = pool,
            poolMissed = poolMissed
        )
    }

    /** Chess-style pick grade: the picked brawler against the suggestions before the pick. */
    suspend fun gradePick(
        beforeDraft: DraftSnapshot,
        afterDraft: DraftSnapshot,
        pickedKey: String,
        team: TeamColor,
        pickNumber: Int,
        settings: SlengineSettings,
        comfortKeys: Set<String> = emptySet()
    ): PickHistoryEntry? = withContext(Dispatchers.IO) {
        try {
            val side = if (team == TeamColor.RED) "b" else "a"
            val before = fetchGet(getUrl(beforeDraft, side, settings))
            val afterSide = if (afterDraft.currentTurnTeam == TeamColor.RED) "b" else "a"
            val after = fetchGet(getUrl(afterDraft, afterSide, settings))

            val pBeforeBlue = before.optDouble("chance", 0.5)
            val pAfterBlue = after.optDouble("chance", pBeforeBlue)
            val pBeforeTeam = if (team == TeamColor.BLUE) pBeforeBlue else 1.0 - pBeforeBlue
            val pAfterTeam = if (team == TeamColor.BLUE) pAfterBlue else 1.0 - pAfterBlue

            val arr = before.optJSONArray("vorschlaege") ?: JSONArray()
            val canonPicked = BrawlerCatalog.canonicalKey(pickedKey)
            var bestKey: String? = null
            var bestWert = 0.5
            var secondWert = 0.5
            var pickedWert: Double? = null
            var pickedRank = 0

            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val k = BrawlerCatalog.canonicalKey(item.optString("k"))
                val w = item.optDouble("sieg", 0.5)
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
            if (pickedWert == null) pickedWert = arr.optJSONObject(arr.length() - 1)?.optDouble("sieg", bestWert)

            val loss = (bestWert - (pickedWert ?: bestWert)).coerceAtLeast(0.0)
            val gap = (bestWert - secondWert).coerceAtLeast(0.0)
            val grade = PickGrade.classify(loss, gap, pickedRank, team == TeamColor.BLUE && canonPicked in comfortKeys)
            val deltaPoints = (pAfterTeam - pBeforeTeam) * 100.0

            PickHistoryEntry(
                brawlerKey = canonPicked,
                team = team,
                pickNumber = pickNumber,
                grade = grade,
                rank = pickedRank,
                deltaPoints = deltaPoints,
                betterKey = if (bestKey != null && bestKey != canonPicked && loss >= 0.03) bestKey else null,
                loss = loss,
                blueChanceAfter = pAfterBlue
            )
        } catch (e: CancellationException) {
            throw e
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
                    partnerName = BrawlerCatalog.displayName(partner),
                    // The server counted its own partner; for another one add what that brawler brings alone.
                    chanceAfter = if (partner == rec.partnerKey) rec.chanceAfter else null,
                    nextPicks = if (partner == rec.partnerKey) rec.nextPicks else emptyList()
                )
            )
        }
        return if (result.isEmpty()) recs else result
    }

    private fun rankLivePicks(
        picks: List<PickRecommendation>,
        pool: List<PickRecommendation>,
        used: Set<String>,
        draft: DraftSnapshot,
        factors: String
    ): List<PickRecommendation> {
        val checkRisk = factors.getOrNull(5) == '1' && draft.firstPick == TeamColor.BLUE && draft.redPicks.size < 3
        val longRange = draft.modeKey == "BOUNTY" || draft.modeKey == "KNOCKOUT"
        val standard = draft.modeKey in setOf("GEMGRAB", "BRAWLBALL", "HOTZONE")
        val allies = draft.bluePicks.mapNotNull { BrawlerCatalog.info(it)?.role }.toSet()
        val facingBrock = draft.redPicks.any { BrawlerCatalog.canonicalKey(it) == "BROCK" }
        val missing = setOf(BrawlerRole.CONTROL, BrawlerRole.ANTI_TANK) - allies

        // Season 57 tie-breakers. Only reward coverage the team is still missing.
        fun improvesDraft(pick: PickRecommendation): Boolean {
            val keys = listOfNotNull(pick.key, pick.partnerKey)
            if (longRange) {
                if (factors.getOrNull(1) == '1' && facingBrock && "MINA" in keys) return true
                return factors.getOrNull(2) == '1' && BrawlerRole.SNIPER in allies &&
                    BrawlerRole.ANTI_TANK !in allies && ("RT" in keys || "GALE" in keys)
            }
            if (!standard) return false
            val roles = keys.mapNotNull { BrawlerCatalog.info(it)?.role }
            if (BrawlerRole.ANTI_TANK in allies && BrawlerRole.ANTI_TANK in roles) return false
            if (factors.getOrNull(0) == '1' && draft.modeKey == "HOTZONE" && "GRIFF" in keys) return true
            return factors.getOrNull(2) == '1' && missing.isNotEmpty() && roles.containsAll(missing)
        }

        // Score the completed pair. A partner can take the counter off the board.
        fun penalty(pick: PickRecommendation): Double {
            if (!checkRisk) return 0.0
            fun open(key: String) = key.isNotEmpty() && key !in used && key != pick.key && key != pick.partnerKey
            // The API can omit gefahr even with Edgar available against Vince.
            val hasVince = pick.key == "VINCE" || pick.partnerKey == "VINCE"
            var cost = if (hasVince && open("EDGAR")) 0.05 else 0.0
            if (longRange && (pick.key == "BROCK" || pick.partnerKey == "BROCK") && open("MINA")) {
                cost = maxOf(cost, 0.015)
            }
            for (candidate in pool) {
                if (candidate.key != pick.key && candidate.key != pick.partnerKey) continue
                val danger = candidate.lastPickDanger ?: continue
                if (open(danger.counterKey)) cost = maxOf(cost, danger.costPoints / 100)
            }
            return cost
        }

        // Keep server probabilities intact. Never offset an exposed counter with a bonus.
        val adjustments = picks.associateWith { pick ->
            val risk = penalty(pick)
            when {
                risk > 0 -> -risk
                improvesDraft(pick) -> 0.015
                else -> 0.0
            }
        }
        val ranked = picks.toMutableList()
        if (adjustments.values.any { it != 0.0 }) {
            ranked.sortByDescending { it.winChance + adjustments.getValue(it) }
        }
        // Map game count is a popularity proxy. Reserve one alternative within three points.
        val counts = pool.map { it.gamesCount }.filter { it > 0 }.sorted()
        if (counts.size < 4 || ranked.isEmpty()) return ranked
        val cutoff = counts[counts.size / 2] / 2
        val index = ranked.indices.drop(1).firstOrNull {
            val pick = ranked[it]
            pick.gamesCount in 1..cutoff && pick.winChance >= ranked.first().winChance - 0.03 && penalty(pick) == 0.0
        }
        if (index != null && index > 2) ranked.add(2, ranked.removeAt(index))
        return ranked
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
                    instantDelta = (jetzt - sieg) * 100.0,
                    reasons = item.optJSONArray("gr").objects().filter { it.optInt("p") == 1 }.map { L(it.optString("x")) },
                    counterPlaces = item.optInt("kt", 0),
                    gamesCount = item.optInt("n", item.optInt("nG", item.optInt("daten", 0))),
                    lastPickDanger = item.optJSONObject("gefahr")?.let { g ->
                        val k = BrawlerCatalog.canonicalKey(g.optString("k"))
                        DangerWarning(k, BrawlerCatalog.displayName(k), g.optDouble("p", 0.0) * 100.0)
                    },
                    chanceAfter = item.optDouble(if (partner != null) "nachP" else "nach").takeIf { !it.isNaN() },
                    nextPicks = item.optJSONArray("linie").objects().drop(if (partner != null) 1 else 0).take(2)
                        .map { BrawlerCatalog.canonicalKey(it.optString("k")) to (it.optString("s") == activeSide) }
                )
            )
        }
        return out
    }

    private fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

    /** `matchups` of the GET answer: mx[i][j] is the logit of our pick i against their pick j. */
    private fun extractMatchups(m: JSONObject?, side: String): MatchupSummary? {
        m ?: return null
        val tau = m.optDouble("tau", 1.0)
        val wir = m.optJSONArray("wir") ?: return null
        val sie = m.optJSONArray("sie") ?: return null
        val mx = m.optJSONArray("mx") ?: return null
        val sign = if (side == "a") 1.0 else -1.0
        var blueAdv = 0
        var redAdv = 0
        var even = 0
        val cells = mutableListOf<Triple<String, String, Double>>()
        for (i in 0 until wir.length()) {
            val row = mx.optJSONArray(i) ?: continue
            for (j in 0 until sie.length()) {
                val pts = row.optDouble(j, 0.0) * tau * 25.0 * sign
                when {
                    pts > 1.5 -> blueAdv++
                    pts < -1.5 -> redAdv++
                    else -> even++
                }
                val blue = if (side == "a") wir.optString(i) else sie.optString(j)
                val red = if (side == "a") sie.optString(j) else wir.optString(i)
                cells.add(Triple(blue, red, pts))
            }
        }
        if (cells.isEmpty()) return null
        val details = cells.sortedByDescending { kotlin.math.abs(it.third) }.take(4).map { (a, b, pts) ->
            val s = if (pts >= 0) "+" else ""
            "${BrawlerCatalog.displayName(a)} vs ${BrawlerCatalog.displayName(b)} ($s${Math.round(pts)})"
        }
        return MatchupSummary(blueAdv, redAdv, even, details, cells.map { MatchupCell(it.first, it.second, it.third) })
    }

    /** Strongest open counter against our picks (`schlecht`), as iOS `topThreatToUs` (≥ 2.2 points). */
    private fun extractThreat(m: JSONObject?, usedKeys: Set<String>, minimum: Double = 2.2): DangerWarning? {
        m ?: return null
        val tau = m.optDouble("tau", 1.0)
        val schlecht = m.optJSONArray("schlecht") ?: return null
        val own = m.optJSONArray("wir")
        var best: DangerWarning? = null
        for (i in 0 until schlecht.length()) {
            val list = schlecht.optJSONArray(i) ?: continue
            for (j in 0 until list.length()) {
                val e = list.optJSONArray(j) ?: continue
                val key = BrawlerCatalog.canonicalKey(e.optString(0))
                if (key.isEmpty() || key in usedKeys) continue
                val value = e.optDouble(1, 0.0)
                if (minimum == 0.0 && (value >= 0 || BrawlerCatalog.info(key) == null)) continue
                val pts = kotlin.math.abs(value) * tau * 25.0
                if (pts >= minimum && (best == null || pts > best.costPoints)) {
                    best = DangerWarning(key, BrawlerCatalog.displayName(key), pts, own?.optString(i)?.takeIf { it.isNotEmpty() })
                }
                break
            }
        }
        return best
    }
}
