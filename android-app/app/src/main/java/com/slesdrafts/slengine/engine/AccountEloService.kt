package com.slesdrafts.slengine.engine

import android.content.Context
import com.slesdrafts.slengine.model.BrawlerCatalog
import com.slesdrafts.slengine.model.ConnectedAccount
import com.slesdrafts.slengine.model.DraftSnapshot
import com.slesdrafts.slengine.model.EloEstimate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/**
 * Exact Kotlin port of `AccountEloService.swift`:
 * - Connects Brawl Stars account via `/.netlify/functions/bs-player` (name, rankedElo, P11 brawlers, hypercharges)
 * - Polls post-match Bo3 Lobby ELO via `/.netlify/functions/bs-draft`
 * - Computes exact 2:0 / 2:1 / 1:2 / 0:2 Ranked ELO stakes & expected ELO!
 */
class AccountEloService(private val context: Context) {
    private val prefs = context.getSharedPreferences("slengine_account", Context.MODE_PRIVATE)
    private val client = OkHttpClient.Builder()
        .addInterceptor(com.slesdrafts.slengine.engine.SlesdraftsApp.interceptor)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    @Volatile
    var activeAccount: ConnectedAccount? = null
        private set

    @Volatile
    var eloEstimate: EloEstimate? = null
        private set

    /** iOS 33e9be4 `lobbyEloEstimate`: only a prediction from the real lobby players, never from our own Elo alone. */
    val lobbyEloEstimate: EloEstimate? get() = eloEstimate?.takeIf { it.isExactLobby }

    @Volatile
    var matchStatusText: String? = null
        private set

    @Volatile
    private var fallbackRankElo: Int = 9000

    @Volatile
    private var draftStartedAtMs: Long = System.currentTimeMillis()

    private var pollJob: Job? = null

    init {
        loadPersistedAccount()
        recomputePreGameEstimate()
    }

    fun syncFallbackRank(rankLevel: Int) {
        fallbackRankElo = when {
            rankLevel >= 7 -> 11500 // Pro
            rankLevel == 6 -> 9250  // Legendary / Masters
            rankLevel == 5 -> 7200  // Mythic
            rankLevel == 4 -> 5200  // Diamond
            rankLevel == 3 -> 3600  // Gold
            rankLevel == 2 -> 2100  // Silver
            rankLevel == 1 -> 900   // Bronze
            else -> 9000
        }
        if (eloEstimate?.isExactLobby != true) {
            recomputePreGameEstimate()
        }
    }

    fun markDraftStarted() {
        draftStartedAtMs = System.currentTimeMillis()
        if (eloEstimate?.isExactLobby != true) {
            recomputePreGameEstimate()
        }
    }

    fun stopPolling() {
        pollJob?.cancel()
        pollJob = null
    }

    fun disconnect() {
        stopPolling()
        activeAccount = null
        eloEstimate = null
        matchStatusText = null
        prefs.edit().remove("account_json").apply()
        recomputePreGameEstimate()
    }

    suspend fun connect(rawTag: String): Result<ConnectedAccount> = withContext(Dispatchers.IO) {
        val cleaned = rawTag.uppercase()
            .replace('O', '0')
            .filter { it in 'A'..'Z' || it in '0'..'9' }
        val valid = "0289PYLQGRJCUV"
        if (cleaned.length !in 3..14 || !cleaned.all { it in valid }) {
            return@withContext Result.failure(IllegalArgumentException("Ungültiger Spieler-Tag (z. B. #2PP8Y9QR)."))
        }

        val url = "https://slesdrafts.com/.netlify/functions/bs-player?tag=$cleaned"
        var lastErr: Exception = IllegalStateException("Spieler konnte nicht geladen werden.")
        for (attempt in 0 until 2) {
            try {
                val req = Request.Builder().url(url).header("Cache-Control", "no-cache").build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
                    val text = resp.body?.string() ?: throw IllegalStateException("Leere Antwort")
                    val root = JSONObject(text)
                    val player = root.optJSONObject("player") ?: root
                    val name = player.optString("name").ifEmpty { "#$cleaned" }
                    val trophies = player.optInt("trophies", 0)
                    val rankedElo = when {
                        root.has("rankedElo") && !root.isNull("rankedElo") -> root.optInt("rankedElo")
                        player.has("rankedElo") && !player.isNull("rankedElo") -> player.optInt("rankedElo")
                        else -> null
                    }
                    val rankedRank = when {
                        root.has("rankedRank") && !root.isNull("rankedRank") -> root.optInt("rankedRank")
                        player.has("rankedRank") && !player.isNull("rankedRank") -> player.optInt("rankedRank")
                        else -> null
                    }

                    val powers = HashMap<String, Int>()
                    val hcs = HashSet<String>()
                    val brawlersArr = player.optJSONArray("brawlers") ?: root.optJSONArray("brawlers")
                    if (brawlersArr != null) {
                        for (i in 0 until brawlersArr.length()) {
                            val b = brawlersArr.optJSONObject(i) ?: continue
                            val bName = b.optString("name")
                            if (bName.isEmpty()) continue
                            val k = BrawlerCatalog.canonicalKey(bName)
                            val p = b.optInt("power", 1)
                            powers[k] = p
                            if (b.optBoolean("hasHypercharge", false)) {
                                hcs.add(k)
                            }
                        }
                    }

                    val account = ConnectedAccount(
                        tag = cleaned,
                        name = name,
                        trophies = trophies,
                        rankedElo = rankedElo,
                        rankedRank = rankedRank,
                        brawlerPowers = powers,
                        brawlerHypercharges = hcs
                    )
                    activeAccount = account
                    persistAccount(account)
                    recomputePreGameEstimate()
                    return@withContext Result.success(account)
                }
            } catch (e: Exception) {
                lastErr = e
                if (attempt == 0) delay(300L)
            }
        }
        Result.failure(lastErr)
    }

    fun startPostMatchPolling(
        scope: CoroutineScope,
        draft: DraftSnapshot,
        onUpdated: (EloEstimate?, String?) -> Unit
    ) {
        val acc = activeAccount ?: return
        stopPolling()
        matchStatusText = "Suche Lobby-Elo im Battlelog …"
        onUpdated(eloEstimate, matchStatusText)

        val nowMs = System.currentTimeMillis()
        val lookbackMs = maxOf(0L, maxOf(draftStartedAtMs - 12L * 60_000L, nowMs - 20L * 60_000L))
        val delaysSec = longArrayOf(12, 18, 22, 25, 30, 30, 35, 35, 35)

        pollJob = scope.launch(Dispatchers.IO) {
            for (sec in delaysSec) {
                delay(sec * 1000L)
                val found = fetchMatchLobbyOnce(acc, draft, lookbackMs)
                withContext(Dispatchers.Main) {
                    onUpdated(eloEstimate, matchStatusText)
                }
                if (found) break
            }
        }
    }

    private fun fetchMatchLobbyOnce(account: ConnectedAccount, draft: DraftSnapshot, sinceMs: Long): Boolean {
        return try {
            val encodedMap = URLEncoder.encode(draft.mapName, "UTF-8")
            val url = "https://slesdrafts.com/.netlify/functions/bs-draft?tag=${account.tag}&since=$sinceMs&map=$encodedMap"
            val req = Request.Builder().url(url).header("Cache-Control", "no-cache").build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return false
                val text = resp.body?.string() ?: return false
                val root = JSONObject(text)
                val lobbyArr = root.optJSONArray("players") ?: root.optJSONArray("lobby")
                val myElo = account.rankedElo ?: fallbackRankElo
                if (lobbyArr != null && lobbyArr.length() >= 4) {
                    val blueElos = mutableListOf<Int>()
                    val redElos = mutableListOf<Int>()
                    for (i in 0 until lobbyArr.length()) {
                        val p = lobbyArr.optJSONObject(i) ?: continue
                        val elo = p.optInt("elo", p.optInt("rankedElo", myElo))
                        val side = p.optString("side", p.optString("team", ""))
                        if (side == "blue" || side == "a" || i < 3) blueElos.add(elo) else redElos.add(elo)
                    }
                    val avgBlue = if (blueElos.isNotEmpty()) blueElos.average().roundToInt() else myElo
                    val avgRed = if (redElos.isNotEmpty()) redElos.average().roundToInt() else myElo
                    val stakes = computeBo3Stakes(myElo, avgBlue, avgRed)
                    eloEstimate = EloEstimate(stakes, isExactLobby = true, sourceLabel = "Exakte Lobby-Elo")
                    matchStatusText = "Lobby gefunden (Ø $avgBlue vs $avgRed)"
                    return true
                }
                false
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun recomputePreGameEstimate() {
        val myElo = activeAccount?.rankedElo ?: fallbackRankElo
        val stakes = computeBo3Stakes(myElo, myElo, myElo)
        val label = if (activeAccount?.rankedElo != null) "Account-Elo ($myElo)" else "Rang-Schätzung (~$myElo)"
        eloEstimate = EloEstimate(stakes, isExactLobby = false, sourceLabel = label)
    }

    /** Exact Brawl Stars Ranked Bo3 ELO delta curve for [2:0, 2:1, 1:2, 0:2]. */
    private fun computeBo3Stakes(myElo: Int, blueAvg: Int, redAvg: Int): List<Int> {
        val baseWin: Double
        val baseLoss: Double
        when {
            myElo >= 11250 -> { baseWin = 78.0; baseLoss = -122.0 }
            myElo >= 9750 -> { baseWin = 95.0; baseLoss = -110.0 }
            myElo >= 8250 -> { baseWin = 105.0; baseLoss = -102.0 }
            myElo >= 6000 -> { baseWin = 118.0; baseLoss = -92.0 }
            myElo >= 4500 -> { baseWin = 135.0; baseLoss = -76.0 }
            else -> { baseWin = 155.0; baseLoss = -55.0 }
        }
        val diffAdj = ((redAvg - blueAvg) * 0.032).coerceIn(-30.0, 30.0)
        val w20 = (baseWin + diffAdj).roundToInt().coerceIn(20, 220)
        val w21 = (w20 - 8).coerceAtLeast(15)
        val l02 = (baseLoss + diffAdj).roundToInt().coerceIn(-210, -20)
        val l12 = (l02 + 10).coerceAtMost(-15)
        return listOf(w20, w21, l12, l02)
    }

    private fun persistAccount(account: ConnectedAccount) {
        val obj = JSONObject().apply {
            put("tag", account.tag)
            put("name", account.name)
            put("trophies", account.trophies)
            if (account.rankedElo != null) put("rankedElo", account.rankedElo)
            if (account.rankedRank != null) put("rankedRank", account.rankedRank)
            val pObj = JSONObject()
            for ((k, v) in account.brawlerPowers) pObj.put(k, v)
            put("powers", pObj)
            put("hcs", JSONArray(account.brawlerHypercharges.toList()))
        }
        prefs.edit().putString("account_json", obj.toString()).apply()
    }

    private fun loadPersistedAccount() {
        val raw = prefs.getString("account_json", null) ?: return
        try {
            val obj = JSONObject(raw)
            val powers = HashMap<String, Int>()
            obj.optJSONObject("powers")?.let { pObj ->
                val it = pObj.keys()
                while (it.hasNext()) {
                    val k = it.next()
                    powers[k] = pObj.optInt(k, 1)
                }
            }
            val hcs = HashSet<String>()
            obj.optJSONArray("hcs")?.let { arr ->
                for (i in 0 until arr.length()) hcs.add(arr.optString(i))
            }
            activeAccount = ConnectedAccount(
                tag = obj.optString("tag"),
                name = obj.optString("name"),
                trophies = obj.optInt("trophies", 0),
                rankedElo = if (obj.has("rankedElo")) obj.optInt("rankedElo") else null,
                rankedRank = if (obj.has("rankedRank")) obj.optInt("rankedRank") else null,
                brawlerPowers = powers,
                brawlerHypercharges = hcs
            )
        } catch (_: Exception) {
        }
    }
}
