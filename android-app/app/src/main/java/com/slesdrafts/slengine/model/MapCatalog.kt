package com.slesdrafts.slengine.model

/** Port of `Shared/Models/MapCatalog.swift` (map list + lookup; image-URL sync follows with the overlay). */
enum class GameMode(val raw: String, val displayName: String, val accent: Int) {
    GEMGRAB("GEMGRAB", "Gem Grab", 0xFF9A3DF3.toInt()),
    BRAWLBALL("BRAWLBALL", "Brawl Ball", 0xFF5B9DFF.toInt()),
    HOTZONE("HOTZONE", "Hot Zone", 0xFFE33B50.toInt()),
    HEIST("HEIST", "Heist", 0xFFC855D4.toInt()),
    BOUNTY("BOUNTY", "Bounty", 0xFF25C2E3.toInt()),
    KNOCKOUT("KNOCKOUT", "Knockout", 0xFFFE8115.toInt()),
    WIPEOUT("WIPEOUT", "Wipeout", 0xFF3ECF8E.toInt()),
    BRAWLHOCKEY("BRAWLHOCKEY", "Brawl Hockey", 0xFF5B9DFF.toInt());

    companion object {
        fun fromRaw(raw: String): GameMode? = entries.firstOrNull { it.raw == raw }
    }
}

data class DraftMapInfo(
    val key: String,
    val name: String,
    val modeKey: String,
    val gamesCount: Int,
) {
    val mode: GameMode? get() = GameMode.fromRaw(modeKey)
    val modeDisplayName: String get() = mode?.displayName ?: modeKey
    val imageUrl: String? get() = MapCatalog.imageUrl(key)
}

object MapCatalog {
    /** Official Brawlify map thumbnails (`MAP_IMAGES` in `m-basis.js`). */
    private val mapImageIds: Map<String, Int> = mapOf(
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
        "PENALTYKICK" to 15000201,
    )

    @Volatile
    private var mapsStorage: List<DraftMapInfo> = defaultMaps()

    val maps: List<DraftMapInfo> get() = mapsStorage

    fun imageUrl(rawKey: String): String? {
        val key = BrawlerCatalog.normalizeKey(rawKey)
        if (key.isEmpty()) return null
        return mapImageIds[key]?.let { "https://cdn.brawlify.com/maps/regular/$it.png" }
    }

    fun update(remoteMaps: List<DraftMapInfo>) {
        if (remoteMaps.isEmpty()) return
        mapsStorage = remoteMaps
            .map { it.copy(name = prettifyName(it.key, it.name)) }
            .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
    }

    fun map(forKey: String): DraftMapInfo? {
        val normalized = BrawlerCatalog.normalizeKey(forKey)
        return maps.firstOrNull { it.key == normalized || BrawlerCatalog.normalizeKey(it.name) == normalized }
    }

    fun maps(forMode: String): List<DraftMapInfo> = maps.filter { it.modeKey == forMode }

    fun prettifyName(key: String, rawName: String): String {
        val overrides = mapOf(
            "HARDROCKMINE" to "Hard Rock Mine",
            "BRIDGETOOFAR" to "Bridge Too Far",
            "RINGOFFIRE" to "Ring of Fire",
            "BELLESROCK" to "Belle's Rock",
            "SAFERZONE" to "Safe(r) Zone",
        )
        val o = overrides[key]
        if (o != null && (rawName == key || rawName.isEmpty())) return o
        return rawName.ifEmpty { key }
    }

    fun defaultMaps(): List<DraftMapInfo> = listOf(
        DraftMapInfo("BELLESROCK", "Belle's Rock", "KNOCKOUT", 1000),
        DraftMapInfo("BRIDGETOOFAR", "Bridge Too Far", "HEIST", 1000),
        DraftMapInfo("CENTERSTAGE", "Center Stage", "BRAWLBALL", 1000),
        DraftMapInfo("DOUBLESWOOSH", "Double Swoosh", "GEMGRAB", 1000),
        DraftMapInfo("DRYSEASON", "Dry Season", "BOUNTY", 1000),
        DraftMapInfo("DUELINGBEETLES", "Dueling Beetles", "HOTZONE", 1000),
        DraftMapInfo("FLARINGPHOENIX", "Flaring Phoenix", "KNOCKOUT", 1000),
        DraftMapInfo("FLOWINGSPRINGS", "Flowing Springs", "KNOCKOUT", 1000),
        DraftMapInfo("GEMFORT", "Gem Fort", "GEMGRAB", 1000),
        DraftMapInfo("GOLDARMGULCH", "Goldarm Gulch", "KNOCKOUT", 1000),
        DraftMapInfo("HARDROCKMINE", "Hard Rock Mine", "GEMGRAB", 1000),
        DraftMapInfo("HIDEOUT", "Hideout", "BOUNTY", 1000),
        DraftMapInfo("HOTPOTATO", "Hot Potato", "HEIST", 1000),
        DraftMapInfo("INTHELIMINAL", "In the Liminal", "HOTZONE", 1000),
        DraftMapInfo("KABOOMCANYON", "Kaboom Canyon", "HEIST", 1000),
        DraftMapInfo("LAYERCAKE", "Layer Cake", "BOUNTY", 1000),
        DraftMapInfo("NEWHORIZONS", "New Horizons", "KNOCKOUT", 1000),
        DraftMapInfo("OPENBUSINESS", "Open Business", "HOTZONE", 1000),
        DraftMapInfo("OUTINTHEOPEN", "Out in the Open", "KNOCKOUT", 1000),
        DraftMapInfo("PARALLELPLAYS", "Parallel Plays", "HOTZONE", 1000),
        DraftMapInfo("PINBALLDREAMS", "Pinball Dreams", "BRAWLBALL", 1000),
        DraftMapInfo("PITSTOP", "Pit Stop", "HEIST", 1000),
        DraftMapInfo("QUICKTRAVEL", "Quick Travel", "HOTZONE", 1000),
        DraftMapInfo("RINGOFFIRE", "Ring of Fire", "HOTZONE", 1000),
        DraftMapInfo("RUSTICARCADE", "Rustic Arcade", "GEMGRAB", 1000),
        DraftMapInfo("SAFERZONE", "Safe(r) Zone", "HEIST", 1000),
        DraftMapInfo("SAFEZONE", "Safe Zone", "HEIST", 1000),
        DraftMapInfo("SHOOTINGSTAR", "Shooting Star", "BOUNTY", 1000),
        DraftMapInfo("SNEAKYFIELDS", "Sneaky Fields", "BRAWLBALL", 1000),
        DraftMapInfo("SPIRALINGOUT", "Spiraling Out", "BRAWLBALL", 1000),
        DraftMapInfo("TRIPLEDRIBBLE", "Triple Dribble", "BRAWLBALL", 1000),
        DraftMapInfo("UNDERMINE", "Undermine", "GEMGRAB", 1000),
    )
}
