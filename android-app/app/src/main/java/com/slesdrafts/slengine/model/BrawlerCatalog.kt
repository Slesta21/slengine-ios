package com.slesdrafts.slengine.model

/** Port of `Shared/Models/BrawlerCatalog.swift`. */
enum class BrawlerRole(val raw: String, val displayNameDE: String) {
    TANK("Tank", "Tank"),
    SNIPER("Sniper", "Sniper"),
    THROWER("Thrower", "Werfer"),
    SUPPORT("Support", "Support"),
    CONTROL("Control", "Kontrolle"),
    ANTI_TANK("AntiTank", "Anti-Tank"),
    ASSASSIN("SpA", "Assassine"),
}

data class BrawlerInfo(
    val key: String,
    val displayName: String,
    val role: BrawlerRole,
    val brawlifyId: Int?,
) {
    val portraitUrl: String?
        get() = brawlifyId?.let { "https://cdn.brawlify.com/brawlers/borderless/$it.png" }
}

object BrawlerCatalog {
    /** Canonical key aliases matching `bs-slengine.js` (`GLEICH`) and `live-ui.js` (`LV_KANON`). */
    private val aliases: Map<String, String> = mapOf(
        "DYNA" to "DYNAMIKE",
        "PRIMO" to "ELPRIMO",
        "CORD" to "CORDELIUS",
        "LARRY" to "LARRYLAWRIE",
        "LAWRIE" to "LARRYLAWRIE",
        "MRP" to "MRP",
        "MR.P" to "MRP",
        "BIT" to "8BIT",
        "8-BIT" to "8BIT",
        "R-T" to "RT",
        "JAE-YONG" to "JAEYONG",
    )

    /** Normalize a string the same way `nk()` does in `bs-slengine.js`: upper-case A–Z and 0–9 only. */
    fun normalizeKey(raw: String): String {
        val upper = raw.uppercase()
        val sb = StringBuilder(upper.length)
        for (c in upper) {
            if (c in 'A'..'Z' || c in '0'..'9') sb.append(c)
        }
        return sb.toString()
    }

    /** Canonical Slengine brawler key matching `kn()` in `bs-slengine.js`. */
    fun canonicalKey(raw: String): String {
        val k = normalizeKey(raw)
        return aliases[k] ?: k
    }

    val all: List<BrawlerInfo> = listOf(
        BrawlerInfo("BARLEY", "Barley", BrawlerRole.THROWER, 16000006),
        BrawlerInfo("DYNAMIKE", "Dynamike", BrawlerRole.THROWER, 16000009),
        BrawlerInfo("LARRYLAWRIE", "Larry & Lawrie", BrawlerRole.THROWER, 16000077),
        BrawlerInfo("TICK", "Tick", BrawlerRole.THROWER, 16000022),
        BrawlerInfo("SPROUT", "Sprout", BrawlerRole.THROWER, 16000037),
        BrawlerInfo("GROM", "Grom", BrawlerRole.THROWER, 16000048),
        BrawlerInfo("ZIGGY", "Ziggy", BrawlerRole.THROWER, 16000098),
        BrawlerInfo("SIRIUS", "Sirius", BrawlerRole.THROWER, 16000102),
        BrawlerInfo("JUJU", "Juju", BrawlerRole.THROWER, 16000087),
        BrawlerInfo("WILLOW", "Willow", BrawlerRole.THROWER, 16000067),
        BrawlerInfo("BERRY", "Berry", BrawlerRole.THROWER, 16000082),
        BrawlerInfo("TRUNK", "Trunk", BrawlerRole.TANK, 16000096),
        BrawlerInfo("DRACO", "Draco", BrawlerRole.TANK, 16000080),
        BrawlerInfo("FRANK", "Frank", BrawlerRole.TANK, 16000020),
        BrawlerInfo("FANG", "Fang", BrawlerRole.TANK, 16000054),
        BrawlerInfo("BUSTER", "Buster", BrawlerRole.TANK, 16000062),
        BrawlerInfo("ELPRIMO", "El Primo", BrawlerRole.TANK, 16000010),
        BrawlerInfo("HANK", "Hank", BrawlerRole.TANK, 16000069),
        BrawlerInfo("JACKY", "Jacky", BrawlerRole.TANK, 16000034),
        BrawlerInfo("ROSA", "Rosa", BrawlerRole.TANK, 16000024),
        BrawlerInfo("ASH", "Ash", BrawlerRole.TANK, 16000051),
        BrawlerInfo("BULL", "Bull", BrawlerRole.ASSASSIN, 16000002),
        BrawlerInfo("BIBI", "Bibi", BrawlerRole.ASSASSIN, 16000026),
        BrawlerInfo("OLLIE", "Ollie", BrawlerRole.ASSASSIN, 16000090),
        BrawlerInfo("KENJI", "Kenji", BrawlerRole.ASSASSIN, 16000085),
        BrawlerInfo("MORTIS", "Mortis", BrawlerRole.ASSASSIN, 16000011),
        BrawlerInfo("SHADE", "Shade", BrawlerRole.ASSASSIN, 16000086),
        BrawlerInfo("MINA", "Mina", BrawlerRole.ASSASSIN, 16000097),
        BrawlerInfo("BUZZ", "Buzz", BrawlerRole.ASSASSIN, 16000049),
        BrawlerInfo("ALLI", "Alli", BrawlerRole.ASSASSIN, 16000095),
        BrawlerInfo("CARL", "Carl", BrawlerRole.ASSASSIN, 16000025),
        BrawlerInfo("EDGAR", "Edgar", BrawlerRole.ASSASSIN, 16000043),
        BrawlerInfo("KAZE", "Kaze", BrawlerRole.ASSASSIN, 16000094),
        BrawlerInfo("LILY", "Lily", BrawlerRole.ASSASSIN, 16000081),
        BrawlerInfo("MICO", "Mico", BrawlerRole.ASSASSIN, 16000075),
        BrawlerInfo("SAM", "Sam", BrawlerRole.ASSASSIN, 16000060),
        BrawlerInfo("CHUCK", "Chuck", BrawlerRole.ASSASSIN, 16000073),
        BrawlerInfo("GIGI", "Gigi", BrawlerRole.ASSASSIN, 16000100),
        BrawlerInfo("MELODIE", "Melodie", BrawlerRole.ASSASSIN, 16000078),
        BrawlerInfo("DARRYL", "Darryl", BrawlerRole.ASSASSIN, 16000018),
        BrawlerInfo("STARRNOVA", "Starr Nova", BrawlerRole.ASSASSIN, 16000105),
        BrawlerInfo("CHESTER", "Chester", BrawlerRole.ANTI_TANK, 16000063),
        BrawlerInfo("NITA", "Nita", BrawlerRole.ANTI_TANK, 16000008),
        BrawlerInfo("MOE", "Moe", BrawlerRole.ANTI_TANK, 16000084),
        BrawlerInfo("RICO", "Rico", BrawlerRole.ANTI_TANK, 16000004),
        BrawlerInfo("TARA", "Tara", BrawlerRole.ANTI_TANK, 16000017),
        BrawlerInfo("EMZ", "Emz", BrawlerRole.ANTI_TANK, 16000030),
        BrawlerInfo("LOU", "Lou", BrawlerRole.ANTI_TANK, 16000041),
        BrawlerInfo("FINX", "Finx", BrawlerRole.ANTI_TANK, 16000092),
        BrawlerInfo("RUFFS", "Ruffs", BrawlerRole.ANTI_TANK, 16000044),
        BrawlerInfo("SANDY", "Sandy", BrawlerRole.ANTI_TANK, 16000028),
        BrawlerInfo("OTIS", "Otis", BrawlerRole.ANTI_TANK, 16000059),
        BrawlerInfo("LUMI", "Lumi", BrawlerRole.ANTI_TANK, 16000091),
        BrawlerInfo("SHELLY", "Shelly", BrawlerRole.ANTI_TANK, 16000000),
        BrawlerInfo("SURGE", "Surge", BrawlerRole.ANTI_TANK, 16000038),
        BrawlerInfo("CHARLIE", "Charlie", BrawlerRole.ANTI_TANK, 16000074),
        BrawlerInfo("GALE", "Gale", BrawlerRole.ANTI_TANK, 16000035),
        BrawlerInfo("SPIKE", "Spike", BrawlerRole.ANTI_TANK, 16000005),
        BrawlerInfo("CORDELIUS", "Cordelius", BrawlerRole.ANTI_TANK, 16000070),
        BrawlerInfo("MAISIE", "Maisie", BrawlerRole.ANTI_TANK, 16000068),
        BrawlerInfo("COLT", "Colt", BrawlerRole.ANTI_TANK, 16000001),
        BrawlerInfo("GRIFF", "Griff", BrawlerRole.ANTI_TANK, 16000050),
        BrawlerInfo("CROW", "Crow", BrawlerRole.ANTI_TANK, 16000012),
        BrawlerInfo("8BIT", "8-Bit", BrawlerRole.ANTI_TANK, 16000027),
        BrawlerInfo("CLANCY", "Clancy", BrawlerRole.ANTI_TANK, 16000083),
        BrawlerInfo("COLETTE", "Colette", BrawlerRole.ANTI_TANK, 16000039),
        BrawlerInfo("MEG", "Meg", BrawlerRole.ANTI_TANK, 16000052),
        BrawlerInfo("NORI", "Nori", BrawlerRole.ANTI_TANK, 16000107),
        BrawlerInfo("WENDY", "Wendy", BrawlerRole.ANTI_TANK, 16000108),
        BrawlerInfo("KIT", "Kit", BrawlerRole.SUPPORT, 16000076),
        BrawlerInfo("MAX", "Max", BrawlerRole.SUPPORT, 16000032),
        BrawlerInfo("GRAY", "Gray", BrawlerRole.SUPPORT, 16000064),
        BrawlerInfo("POCO", "Poco", BrawlerRole.SUPPORT, 16000013),
        BrawlerInfo("JAEYONG", "Jae-Yong", BrawlerRole.SUPPORT, 16000093),
        BrawlerInfo("DOUG", "Doug", BrawlerRole.SUPPORT, 16000071),
        BrawlerInfo("GLOWY", "Glowy", BrawlerRole.SUPPORT, 16000101),
        BrawlerInfo("MANDY", "Mandy", BrawlerRole.SNIPER, 16000065),
        BrawlerInfo("RT", "R-T", BrawlerRole.SNIPER, 16000066),
        BrawlerInfo("GUS", "Gus", BrawlerRole.SNIPER, 16000061),
        BrawlerInfo("PIPER", "Piper", BrawlerRole.SNIPER, 16000015),
        BrawlerInfo("BROCK", "Brock", BrawlerRole.SNIPER, 16000003),
        BrawlerInfo("BYRON", "Byron", BrawlerRole.SNIPER, 16000042),
        BrawlerInfo("ANGELO", "Angelo", BrawlerRole.SNIPER, 16000079),
        BrawlerInfo("PIERCE", "Pierce", BrawlerRole.SNIPER, 16000099),
        BrawlerInfo("NANI", "Nani", BrawlerRole.SNIPER, 16000036),
        BrawlerInfo("BELLE", "Belle", BrawlerRole.SNIPER, 16000046),
        BrawlerInfo("BEA", "Bea", BrawlerRole.SNIPER, 16000029),
        BrawlerInfo("BOLT", "Bolt", BrawlerRole.SNIPER, 16000106),
        BrawlerInfo("AMBER", "Amber", BrawlerRole.CONTROL, 16000040),
        BrawlerInfo("MEEPLE", "Meeple", BrawlerRole.CONTROL, 16000089),
        BrawlerInfo("LEON", "Leon", BrawlerRole.CONTROL, 16000023),
        BrawlerInfo("PAM", "Pam", BrawlerRole.CONTROL, 16000016),
        BrawlerInfo("BO", "Bo", BrawlerRole.CONTROL, 16000014),
        BrawlerInfo("PEARL", "Pearl", BrawlerRole.CONTROL, 16000072),
        BrawlerInfo("GENE", "Gene", BrawlerRole.CONTROL, 16000021),
        BrawlerInfo("STU", "Stu", BrawlerRole.CONTROL, 16000045),
        BrawlerInfo("JANET", "Janet", BrawlerRole.CONTROL, 16000057),
        BrawlerInfo("PENNY", "Penny", BrawlerRole.CONTROL, 16000019),
        BrawlerInfo("JESSIE", "Jessie", BrawlerRole.CONTROL, 16000007),
        BrawlerInfo("SQUEAK", "Squeak", BrawlerRole.CONTROL, 16000047),
        BrawlerInfo("EVE", "Eve", BrawlerRole.CONTROL, 16000056),
        BrawlerInfo("LOLA", "Lola", BrawlerRole.CONTROL, 16000053),
        BrawlerInfo("NAJIA", "Najia", BrawlerRole.CONTROL, 16000103),
        BrawlerInfo("DAMIAN", "Damian", BrawlerRole.CONTROL, 16000104),
        BrawlerInfo("BONNIE", "Bonnie", BrawlerRole.CONTROL, 16000058),
        BrawlerInfo("MRP", "Mr. P", BrawlerRole.CONTROL, 16000031),
        BrawlerInfo("COSMO", "Cosmo", BrawlerRole.CONTROL, 16000109),
        BrawlerInfo("VINCE", "Vince", BrawlerRole.CONTROL, 16000110),
        BrawlerInfo("THUNDERFROGS", "Thunder Frogs", BrawlerRole.CONTROL, 16000111),
        BrawlerInfo("REY", "Rey", BrawlerRole.CONTROL, 16000112),
        BrawlerInfo("RUBY", "Ruby", BrawlerRole.CONTROL, 16000113),
    )

    private val byKey: Map<String, BrawlerInfo> = all.associateBy { it.key }

    fun info(rawKey: String): BrawlerInfo? = byKey[canonicalKey(rawKey)]

    fun displayName(rawKey: String): String {
        val key = canonicalKey(rawKey)
        byKey[key]?.let { return it.displayName }
        if (key.isEmpty()) return "?"
        return key.substring(0, 1).uppercase() + key.substring(1).lowercase()
    }

    /** Portraits hosted on slesdrafts.com for the newest brawlers (`live-ui.js` line 1495). */
    private val customPortraitSlugs = mapOf(
        "COSMO" to "cosmo",
        "VINCE" to "vince",
        "THUNDERFROGS" to "thunderfrogs",
    )

    fun portraitUrl(rawKey: String): String? {
        val key = canonicalKey(rawKey)
        customPortraitSlugs[key]?.let { return "https://slesdrafts.com/img/brawler/$it.png" }
        return byKey[key]?.portraitUrl
    }

    val sortedAlphabetically: List<BrawlerInfo>
        get() = all.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.displayName })
}
