package com.slesdrafts.slengine.model

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

enum class GameMode(
    val key: String,
    val displayName: String,
    val accentHex: Long
) {
    GEM_GRAB("GEMGRAB", "Gem Grab", 0xFF9A3DF3),
    BRAWL_BALL("BRAWLBALL", "Brawl Ball", 0xFF5B9DFF),
    HOT_ZONE("HOTZONE", "Hot Zone", 0xFFE33B50),
    HEIST("HEIST", "Heist", 0xFFC855D4),
    BOUNTY("BOUNTY", "Bounty", 0xFF25C2E3),
    KNOCKOUT("KNOCKOUT", "Knockout", 0xFFFE8115),
    WIPEOUT("WIPEOUT", "Wipeout", 0xFF3ECF8E),
    BRAWL_HOCKEY("BRAWLHOCKEY", "Brawl Hockey", 0xFF5B9DFF);

    companion object {
        fun fromKey(key: String?): GameMode? = entries.firstOrNull { it.key == key }
    }
}

data class DraftMapInfo(
    val key: String,
    val name: String,
    val modeKey: String,
    val gamesCount: Int = 1000
) {
    val mode: GameMode? get() = GameMode.fromKey(modeKey)
    val modeDisplayName: String get() = mode?.displayName ?: modeKey
    val accentHex: Long get() = mode?.accentHex ?: 0xFF5B9DFF
    val imageUrl: String? get() = MapCatalog.imageUrl(key)
}

object MapCatalog {
    private val mapImageIds = mapOf(
        "PINHOLEPUNT" to 15000026,
        "SNEAKYFIELDS" to 15000050,
        "BEACHBALL" to 15000259,
        "HARDROCKMINE" to 15000007,
        "DOUBLESWOOSH" to 15000115,
        "DEATHCAPTRAP" to 15000009,
        "GEMFORT" to 15000010,
        "DUELINGBEETLES" to 15000306,
        "OPENBUSINESS" to 15000292,
        "RINGOFFIRE" to 15000300,
        "PARALLELPLAYS" to 15000293,
        "HOTPOTATO" to 15000053,
        "BRIDGETOOFAR" to 15000072,
        "SAFEZONE" to 15000019,
        "SAFERZONE" to 15000019,
        "SHOOTINGSTAR" to 15000005,
        "LAYERCAKE" to 15000082,
        "HIDEOUT" to 15000022,
        "BELLESROCK" to 15000368,
        "OUTINTHEOPEN" to 15000548,
        "GOLDARMGULCH" to 15000367,
        "FLARINGPHOENIX" to 15000440,
        "NEWHORIZONS" to 15000703,
        "PINBALLDREAMS" to 15000118,
        "CENTERSTAGE" to 15000132,
        "TRIPLEDRIBBLE" to 15000025,
        "SNAKEPRAIRIE" to 15000004,
        "DRYSEASON" to 15000083,
        "UNDERMINE" to 15000011,
        "PITSTOP" to 15000137,
        "KABOOMCANYON" to 15000018,
        "CRYSTALARCADE" to 15000008,
        "CANALGRANDE" to 15000054,
        "BACKYARDBOWL" to 15000024,
        "PENALTYKICK" to 15000201
    )

    /**
     * Names in the game set to German, Spanish, French, Italian and Turkish, read off screenshots of the game. Only such
     * names belong here: the game translates freely ("Undermine" is "Erzgrube"), a guessed name would find the wrong map.
     */
    val localNames: Map<String, List<String>> = mapOf(
        "HARDROCKMINE" to listOf("Mysteriöse Mine", "Mina rocosa", "Mine hard-rock", "Miniera Rocciadura", "Taş Madeni"),
        "DEATHCAPTRAP" to listOf("Giftpilzfalle", "Hiedra venenosa", "Piège vénéneux", "Antro velenoso", "Mantar Tuzağı"),
        "UNDERMINE" to listOf("Erzgrube", "Cueva subterránea", "Tunnel de mine", "Miniera minacciosa", "Alt Maden"),
        "CRYSTALARCADE" to listOf("Kristall-Arcade", "Arcade de cristal", "Arcade cristalline", "Sala giochi di cristallo", "Kristal Macerası"),
        "GEMFORT" to listOf("Juwelenfort", "Fuerte de gemas", "Fort de gemmes", "Fortino delle gemme", "Elmas Kale"),
        "DOUBLESWOOSH" to listOf("Doppelhaken", "Brrrum brrrum", "Bruissements", "Arco doppio", "Çifte Tantana")
    )

    // Last value: games seen, only to tell the played maps from the ones that hardly ever come up.
    val defaultMaps: List<DraftMapInfo> = listOf(
        DraftMapInfo("BELLESROCK", "Belle's Rock", "KNOCKOUT", 20_000),
        DraftMapInfo("BRIDGETOOFAR", "Bridge Too Far", "HEIST", 20_000),
        DraftMapInfo("CENTERSTAGE", "Center Stage", "BRAWLBALL", 20_000),
        DraftMapInfo("DOUBLESWOOSH", "Double Swoosh", "GEMGRAB", 20_000),
        DraftMapInfo("DRYSEASON", "Dry Season", "BOUNTY", 20_000),
        DraftMapInfo("DUELINGBEETLES", "Dueling Beetles", "HOTZONE", 20_000),
        DraftMapInfo("FLARINGPHOENIX", "Flaring Phoenix", "KNOCKOUT", 20_000),
        DraftMapInfo("FLOWINGSPRINGS", "Flowing Springs", "KNOCKOUT", 20_000),
        DraftMapInfo("GEMFORT", "Gem Fort", "GEMGRAB", 20_000),
        DraftMapInfo("GOLDARMGULCH", "Goldarm Gulch", "KNOCKOUT", 20_000),
        DraftMapInfo("HARDROCKMINE", "Hard Rock Mine", "GEMGRAB", 20_000),
        DraftMapInfo("HIDEOUT", "Hideout", "BOUNTY", 20_000),
        DraftMapInfo("HOTPOTATO", "Hot Potato", "HEIST", 20_000),
        DraftMapInfo("INTHELIMINAL", "In the Liminal", "HOTZONE", 34),
        DraftMapInfo("KABOOMCANYON", "Kaboom Canyon", "HEIST", 20_000),
        DraftMapInfo("LAYERCAKE", "Layer Cake", "BOUNTY", 20_000),
        DraftMapInfo("NEWHORIZONS", "New Horizons", "KNOCKOUT", 20_000),
        DraftMapInfo("OPENBUSINESS", "Open Business", "HOTZONE", 20_000),
        DraftMapInfo("OUTINTHEOPEN", "Out in the Open", "KNOCKOUT", 20_000),
        DraftMapInfo("PARALLELPLAYS", "Parallel Plays", "HOTZONE", 20_000),
        DraftMapInfo("PINBALLDREAMS", "Pinball Dreams", "BRAWLBALL", 20_000),
        DraftMapInfo("PITSTOP", "Pit Stop", "HEIST", 155),
        DraftMapInfo("QUICKTRAVEL", "Quick Travel", "HOTZONE", 21),
        DraftMapInfo("RINGOFFIRE", "Ring of Fire", "HOTZONE", 20_000),
        DraftMapInfo("RUSTICARCADE", "Rustic Arcade", "GEMGRAB", 182),
        DraftMapInfo("SAFERZONE", "Safe(r) Zone", "HEIST", 154),
        DraftMapInfo("SAFEZONE", "Safe Zone", "HEIST", 20_000),
        DraftMapInfo("SHOOTINGSTAR", "Shooting Star", "BOUNTY", 20_000),
        DraftMapInfo("SNEAKYFIELDS", "Sneaky Fields", "BRAWLBALL", 20_000),
        DraftMapInfo("SPIRALINGOUT", "Spiraling Out", "BRAWLBALL", 128),
        DraftMapInfo("TRIPLEDRIBBLE", "Triple Dribble", "BRAWLBALL", 20_000),
        DraftMapInfo("UNDERMINE", "Undermine", "GEMGRAB", 20_000)
    )

    @Volatile
    private var mapsStorage: List<DraftMapInfo> = defaultMaps
    private val dynamicImageUrls = ConcurrentHashMap<String, String>()

    val maps: List<DraftMapInfo> get() = mapsStorage

    fun init(context: Context) {
        val prefs = context.getSharedPreferences("slengine_maps", Context.MODE_PRIVATE)
        val raw = prefs.getString("cdn_urls", null) ?: return
        try {
            val obj = JSONObject(raw)
            val it = obj.keys()
            while (it.hasNext()) {
                val k = it.next()
                val v = obj.optString(k)
                if (v.isNotEmpty()) dynamicImageUrls[k] = v
            }
        } catch (_: Exception) {
        }
    }

    fun imageUrl(rawKey: String): String? {
        val key = BrawlerCatalog.normalizeKey(rawKey)
        if (key.isEmpty()) return null
        dynamicImageUrls[key]?.let { return it }
        mapImageIds[key]?.let { return "https://cdn.brawlify.com/maps/regular/$it.png" }
        return null
    }

    fun update(remoteMaps: List<DraftMapInfo>) {
        if (remoteMaps.isEmpty()) return
        mapsStorage = remoteMaps.map {
            it.copy(name = prettifyName(it.key, it.name))
        }.sortedBy { it.name.lowercase() }
    }

    fun mapForKey(rawKey: String): DraftMapInfo? {
        val norm = BrawlerCatalog.normalizeKey(rawKey)
        return mapsStorage.firstOrNull {
            it.key == norm || BrawlerCatalog.normalizeKey(it.name) == norm
        }
    }

    /** iOS d92625d `displayMapName`: never show a raw key ("KABOOMCANYON") as the map name. */
    fun displayName(mapKey: String, rawName: String): String {
        val raw = rawName.trim()
        val looksLikeKey = raw.isEmpty() || (raw == raw.uppercase() && !raw.contains(' '))
        if (!looksLikeKey) return raw
        for (k in listOf(mapKey, raw)) {
            val norm = BrawlerCatalog.normalizeKey(k)
            if (norm.isEmpty()) continue
            (mapsStorage + defaultMaps).firstOrNull { it.key == norm && it.name != it.key }
                ?.let { return prettifyName(it.key, it.name) }
            prettifyName(norm, norm).takeIf { it != norm }?.let { return it }
        }
        return raw
    }

    fun prettifyName(key: String, rawName: String): String {
        val overrides = mapOf(
            "HARDROCKMINE" to "Hard Rock Mine",
            "BRIDGETOOFAR" to "Bridge Too Far",
            "RINGOFFIRE" to "Ring of Fire",
            "BELLESROCK" to "Belle's Rock",
            "SAFERZONE" to "Safe(r) Zone"
        )
        if (overrides.containsKey(key) && (rawName == key || rawName.isEmpty())) {
            return overrides.getValue(key)
        }
        return rawName.ifEmpty { key }
    }

    suspend fun refreshMapImageUrls(context: Context) = withContext(Dispatchers.IO) {
        val prefs = context.getSharedPreferences("slengine_maps", Context.MODE_PRIVATE)
        val last = prefs.getLong("cdn_time", 0L)
        val now = System.currentTimeMillis()
        if (now - last < 3L * 86_400_000L && dynamicImageUrls.isNotEmpty()) return@withContext

        try {
            val client = OkHttpClient.Builder()
        .addInterceptor(com.slesdrafts.slengine.engine.SlesdraftsApp.interceptor)
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(10, TimeUnit.SECONDS)
                .build()
            val req = Request.Builder().url("https://api.brawlapi.com/v1/maps").build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext
                val body = resp.body?.string() ?: return@withContext
                val root = JSONObject(body)
                val list = root.optJSONArray("list") ?: return@withContext
                val saved = JSONObject()
                for (i in 0 until list.length()) {
                    val item = list.optJSONObject(i) ?: continue
                    val name = item.optString("name")
                    val img = item.optString("imageUrl")
                    val norm = BrawlerCatalog.normalizeKey(name)
                    if (norm.isNotEmpty() && img.isNotEmpty()) {
                        dynamicImageUrls[norm] = img
                        saved.put(norm, img)
                    }
                }
                if (saved.length() > 0) {
                    prefs.edit()
                        .putString("cdn_urls", saved.toString())
                        .putLong("cdn_time", now)
                        .apply()
                }
            }
        } catch (_: Exception) {
        }
    }
}
