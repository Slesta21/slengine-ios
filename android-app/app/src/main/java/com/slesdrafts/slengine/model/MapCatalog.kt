package com.slesdrafts.slengine.model

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import com.slesdrafts.slengine.vision.core.NamePicture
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
     * Names in the game set to German, Spanish, French, Italian, Turkish, Portuguese and Polish: from screenshots of the game
     * and the official patch notes. No guesses: the game translates freely ("Undermine" is "Erzgrube").
     */
    val localNames: Map<String, List<String>> = mapOf(
        "HARDROCKMINE" to listOf("Mysteriöse Mine", "Mina rocosa", "Mine hard-rock", "Miniera Rocciadura", "Taş Madeni", "Mina rochosa", "Hardrockowa kopalnia"),
        "DEATHCAPTRAP" to listOf("Giftpilzfalle", "Hiedra venenosa", "Piège vénéneux", "Antro velenoso", "Mantar Tuzağı"),
        "UNDERMINE" to listOf("Erzgrube", "Cueva subterránea", "Tunnel de mine", "Miniera minacciosa", "Alt Maden", "Ilumina", "Podkop"),
        "CRYSTALARCADE" to listOf("Kristall-Arcade", "Arcade de cristal", "Arcade cristalline", "Sala giochi di cristallo", "Kristal Macerası"),
        "GEMFORT" to listOf("Juwelenfort", "Fuerte de gemas", "Fort de gemmes", "Fortino delle gemme", "Elmas Kale", "Forte de gemas", "Fort klejnotów"),
        "DOUBLESWOOSH" to listOf("Doppelhaken", "Brrrum brrrum", "Bruissements", "Arco doppio", "Çifte Tantana", "Arco duplo", "Podwójny szum"),
        "DUELINGBEETLES" to listOf("Duellkäfer", "Duelo de Escarabajos", "Duel de scarabées", "Distesa degli scarafaggi", "Savaşan Böcekler", "Besouros brigões", "Pojedynki z chrząszczami"),
        "OPENBUSINESS" to listOf("Tag der offenen Tür", "Negocios locales", "C'est ouvert !", "Campo aperto", "Açık Dükkan", "Aberto", "Godziny otwarcia"),
        "PARALLELPLAYS" to listOf("Parallele Plays", "Estrategias Paralelas", "Stratégies parallèles", "Giocate parallele", "Yan Yana Oyun", "Jogadas paralelas", "Równoległa gra"),
        "RINGOFFIRE" to listOf("Feuerring", "Pista Ardiente", "Cercle de feu", "Ring di fuoco", "Ateşten Halka", "Anel de fogo", "Ognisty krąg"),
        "INTHELIMINAL" to listOf("In der Zwischenzone", "Al límite", "Dans l'espace liminaire", "Spazio liminale", "Eşikte", "No liminar", "Na pograniczu"),
        "QUICKTRAVEL" to listOf("Schnellreise", "Viaje rápido", "Voyage instantané", "Scorrimento veloce", "Hızlı Yolculuk", "Viagem rápida", "Szybka podróż"),
        "SAFEZONE" to listOf("Sichere Zone", "Refugio", "Zone sécurisée", "Santuario", "Güvenli Bölge", "Zona segura", "Bezpieczna strefa"),
        "SAFERZONE" to listOf("Sichere(re) Zone", "Refugio (casi) seguro", "Zone très sécurisée", "Santuario dei santuari", "Güvenli Alan", "Zona de proteção", "Bezpieczniejsza strefa"),
        "HOTPOTATO" to listOf("Heißes Eisen", "Patata Caliente", "C'est chaud patate", "Battigia ustionante", "Sıcak Patates", "Batata quente", "Gorący ziemniak"),
        "BRIDGETOOFAR" to listOf("Brückenschlagen", "Aguas Turbulentas", "Pont au loin", "Ponte", "Uzaktaki Köprü", "Ponte inalcançável", "O jeden most za daleko"),
        "KABOOMCANYON" to listOf("Kabumm-Canyon", "Cañón Explosivo", "Canyon boum-boum", "Canyon Bum Bum", "Bomba Kanyonu", "Ravina kabum", "Wybuchowy kanion"),
        "PITSTOP" to listOf("Boxenstopp", "Neumáticos Maniáticos", "Arrêt au stand", "Serwis"),
        "RUSTICARCADE" to listOf("Urige Arcade", "Salón recreativo rústico", "Arcade rustique", "Sala giochi rustica", "Kırsal Macera", "Fliperama rústico", "Rustykalna arkada"),
        "SNEAKYFIELDS" to listOf("Gewiefte Wiesen", "Campos furtivos", "Champs sournois", "Campetto incolto", "Sinsi Tarla", "Campos ardilosos", "Zdradliwe pola"),
        "CENTERSTAGE" to listOf("Im Mittelpunkt", "Palco Central", "Milieu de scène", "Stamford Brawl", "Orta Saha", "Centro do palco", "Scena główna"),
        "PINBALLDREAMS" to listOf("Flipperträume", "Pinball", "Flipper", "Brawlacanã", "Tilt Alanı", "Pintando o pinball", "Pinballowe marzenia"),
        "TRIPLEDRIBBLE" to listOf("Tripeldribbel", "Triple drible", "Brawl Trafford", "Top Sürme", "Drible triplo", "Potrójny drybling"),
        "SPIRALINGOUT" to listOf("Spaßspirale", "Efecto envolvente", "Spirale infernale", "Spirale della vittoria", "Kontrolden Çıkış", "Espiralada", "Po spirali"),
        "SHOOTINGSTAR" to listOf("Shootingstar", "Tiroteo Estelar", "Étoile filante", "Piana delle stelle", "Kayan Yıldız", "Campo de tiro", "Spadająca gwiazda"),
        "HIDEOUT" to listOf("Unterschlupf", "Escondite", "Cachette secrète", "Nascondiglio", "Sığınak", "Tocaia", "Kryjówka"),
        "LAYERCAKE" to listOf("Sahnetorte", "Tarta en Capas", "Mille-feuilles", "Arena stratificata", "Katmanlı Kek", "Bolo em camadas", "Przekładaniec"),
        "DRYSEASON" to listOf("Trockenzeit", "Sequía Sanguinaria", "Saison sèche", "Steppa arida", "Kurak Sezon", "Estação seca", "Susza"),
        "BELLESROCK" to listOf("Belles Fels", "Roca de Belle", "Rocher de la belle", "Rupe di Belle", "Belle'in Kayaları", "Rocha da Belle", "Skała Belle"),
        "OUTINTHEOPEN" to listOf("Auf weiter Flur", "A la Intemperie", "À découvert", "Alla luce del sole", "Açıkta", "Descampado", "Na otwartym polu"),
        "GOLDARMGULCH" to listOf("Goldarm-Schlucht", "Barranco del brazo de oro", "Ravin du bras d'or", "Burrone di Bracciodoro", "Altın Kol Geçidi", "Garganta do braço dourado", "Wąwóz złotorękiego"),
        "FLARINGPHOENIX" to listOf("Brennender Phönix", "Fénix en llamas", "Phénix flamboyant", "Fenice sfolgorante", "Alevli Anka Kuşu", "Fênix flamejante", "Płonący feniks"),
        "NEWHORIZONS" to listOf("Neue Horizonte", "Nuevos Horizontes", "Nouveaux horizons", "Nuovi orizzonti", "Yeni Ufuklar", "Novos horizontes", "Nowe horyzonty"),
        "FLOWINGSPRINGS" to listOf("Sprudelnde Quellen", "Manantial caudaloso", "Sources abondantes", "Sorgente di confine", "Su Pınarı", "Fontes fartas", "Pływające źródła")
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
        val assets = context.applicationContext.assets
        setNamePictures { assets.open("map-bilder.json").use { it.readBytes().toString(Charsets.UTF_8) } }
        runCatching { loadShownNames(context.assets.open("map-namen.json").use { it.readBytes().toString(Charsets.UTF_8) }) }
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

    /** Map names as the game writes them, per app language (`map-namen.json`). Only names seen in the game; the others stay English. */
    @Volatile
    private var shownNames: JSONObject? = null

    /** Russian and Ukrainian names per map, to recognize them on the screen. */
    @Volatile
    var cyrillicNames: Map<String, List<String>> = emptyMap()
        private set

    /** Arabic, Korean and Chinese (traditional) names per map as pictures (`map-bilder.json`), read when first needed. */
    @Volatile
    private var pictures: Lazy<Map<String, List<NamePicture>>> = lazyOf(emptyMap())
    val namePictures: Map<String, List<NamePicture>> get() = pictures.value

    fun setNamePictures(json: () -> String) {
        pictures = lazy {
            val out = HashMap<String, MutableList<NamePicture>>()
            runCatching {
                val all = JSONObject(json())
                for (lang in all.keys()) all.getJSONObject(lang).let { names ->
                    for (key in names.keys()) NamePicture.parse(names.getString(key))?.let { out.getOrPut(key) { mutableListOf() }.add(it) }
                }
            }
            out
        }
    }

    fun loadShownNames(json: String) {
        val all = JSONObject(json)
        shownNames = all
        val out = HashMap<String, MutableList<String>>()
        for (lang in listOf("ru", "uk")) all.optJSONObject(lang)?.let { names ->
            for (key in names.keys()) out.getOrPut(key) { mutableListOf() }.add(names.getString(key))
        }
        cyrillicNames = out
    }

    /** For the player's eyes only, in the app language. Matching and the server keep the English name. */
    fun shownName(mapKey: String, rawName: String): String =
        shownNames?.optJSONObject(SlesLang.current)?.optString(BrawlerCatalog.normalizeKey(mapKey))?.takeIf { it.isNotEmpty() } ?: displayName(mapKey, rawName)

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
