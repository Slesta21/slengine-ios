package com.slesdrafts.slengine.model

enum class TeamColor(val apiValue: String) {
    BLUE("blau"),
    RED("rot");

    val opponent: TeamColor get() = if (this == BLUE) RED else BLUE
}

enum class DraftPhase(val rawValue: String) {
    NONE("none"),
    BAN("ban"),
    PICK("pick"),
    FINISHED("fertig");

    companion object {
        fun fromRaw(raw: String): DraftPhase = entries.firstOrNull { it.rawValue == raw } ?: PICK
    }
}

/** All six picks in the order they were made, [exact] = also within the double picks. Only if it was seen (`PickProof`). */
data class PickOrder(val picks: List<String>, val first: TeamColor, val exact: Boolean)

data class DraftSnapshot(
    val mapKey: String,
    val mapName: String,
    val modeKey: String,
    val phase: DraftPhase,
    val firstPick: TeamColor,
    val bluePicks: List<String>,
    val redPicks: List<String>,
    val bans: List<String>,
    val blueBans: List<String> = emptyList(),
    val redBans: List<String> = emptyList(),
    val hoveringBlue: String? = null,
    val hoveringRed: String? = null,
    val myBlueSlot: Int? = null,
    /** Map header read in this frame (iOS `mapRecognized`); a held draft is never released without it. */
    val mapRecognized: Boolean = true,
    /** Only on a finished draft read live. */
    val order: PickOrder? = null,
    /** Only set by Live when the second player of a blue duo locked first. */
    val remainingBlueSlot: Int? = null
) {
    val totalPicks: Int get() = bluePicks.size + redPicks.size

    val pickOrder: List<TeamColor>
        get() = listOf(
            firstPick,
            firstPick.opponent,
            firstPick.opponent,
            firstPick,
            firstPick,
            firstPick.opponent
        )

    /** iOS `DraftModels.swift`: snake order, corrected when one team already has all 3 picks. */
    val currentTurnTeam: TeamColor?
        get() {
            if (phase == DraftPhase.FINISHED || totalPicks >= 6) return null
            val candidate = pickOrder[totalPicks]
            if (candidate == TeamColor.BLUE && bluePicks.size >= 3 && redPicks.size < 3) return TeamColor.RED
            if (candidate == TeamColor.RED && redPicks.size >= 3 && bluePicks.size < 3) return TeamColor.BLUE
            return candidate
        }

    /** iOS: `pickOrder[n] == pickOrder[n + 1]`. */
    val isDoublePickTurn: Boolean
        get() = totalPicks + 1 < 6 && pickOrder[totalPicks] == pickOrder[totalPicks + 1]

    /** The picks per team fit the fixed 1-2-2-1 order. If not, a pick was not read. */
    val fitsOrder: Boolean
        get() = totalPicks <= 6 && pickOrder.take(totalPicks).count { it == TeamColor.BLUE } == bluePicks.size

    /**
     * iOS d48a607: the draft right before and right after one of its picks, rebuilt from the fixed 1-2-2-1 order.
     * null while the number of read picks per team does not fit that order (a pick is not read yet).
     */
    fun stateAround(pick: String, team: TeamColor): Pair<DraftSnapshot, DraftSnapshot>? {
        if (!fitsOrder) return null
        val index = (if (team == TeamColor.BLUE) bluePicks else redPicks).indexOf(pick)
        val number = pickOrder.indices.filter { pickOrder[it] == team }.getOrNull(index) ?: return null
        fun state(count: Int): DraftSnapshot {
            val blue = pickOrder.take(count).count { it == TeamColor.BLUE }
            return copy(
                phase = if (count == 6) DraftPhase.FINISHED else DraftPhase.PICK,
                bluePicks = bluePicks.take(blue), redPicks = redPicks.take(count - blue),
                hoveringBlue = null, hoveringRed = null, remainingBlueSlot = null,
            )
        }
        return state(number) to state(number + 1)
    }

    val myPickNumber: Int?
        get() {
            val slot = myBlueSlot ?: return null
            if (slot !in 0..2) return null
            val nums = if (firstPick == TeamColor.BLUE) intArrayOf(1, 4, 5) else intArrayOf(2, 3, 6)
            return nums[slot]
        }

    val isMyOwnPickTurn: Boolean
        get() {
            if (phase != DraftPhase.PICK || currentTurnTeam != TeamColor.BLUE) return false
            val slot = myBlueSlot ?: return false
            if (slot !in 0..2) return false
            if (remainingBlueSlot != null && !isDoublePickTurn) return slot == remainingBlueSlot
            val nextBlueIdx = bluePicks.size
            return if (isDoublePickTurn) {
                slot == nextBlueIdx || slot == nextBlueIdx + 1
            } else {
                slot == nextBlueIdx
            }
        }

    val changeSignature: String
        get() = listOf(
            mapKey,
            phase.rawValue,
            firstPick.apiValue,
            bluePicks.joinToString(","),
            redPicks.joinToString(","),
            bans.sorted().joinToString(","),
            // Once all picks are made it only says whose build is shown: nothing to ask the server again for.
            myBlueSlot?.takeIf { phase != DraftPhase.FINISHED }?.toString() ?: ""
        ).joinToString("|") + (remainingBlueSlot?.let { "|open=$it" } ?: "")
}

/** The website's 8 grades (`lvKlasse`, `NOTE_P`, `LV_NFARBE`). [icon] is an SVG path on a 12x12 grid, [stroked] = line icon. */
enum class PickGrade(
    val labelDe: String,
    val labelEn: String,
    val colorHex: Long,
    val icon: String,
    val stroked: Boolean = false
) {
    BRILL("Brillant", "Brilliant", 0xFF22D3EE, "M6 1.8L10 6L6 10.2L2 6Z"),
    BEST("Bester Zug", "Best move", 0xFF3ECF8E, "M6 1.5L7.3 4.4L10.5 4.7L8.1 6.8L8.9 10.1L6 8.3L3.1 10.1L3.9 6.8L1.5 4.7L4.7 4.4Z"),
    GUT("Stark", "Strong", 0xFF9BE7C4, "M6 2.2L9.8 6.4L7.4 6.4L7.4 9.8L4.6 9.8L4.6 6.4L2.2 6.4Z"),
    KOMF("Komfort", "Comfort", 0xFFF9A8D4, "M6 9.8C3.2 8 2 6.7 2 5C2 3.1 4.3 2.2 6 3.8C7.7 2.2 10 3.1 10 5C10 6.7 8.8 8 6 9.8Z"),
    OK("Solide", "Solid", 0xFFE8E8F0, "M3 6L9 6", true),
    UNG("Ungenau", "Inaccurate", 0xFFFFC94D, "M6 9.8L9.8 5.6L7.4 5.6L7.4 2.2L4.6 2.2L4.6 5.6L2.2 5.6Z"),
    FEHL("Fehler", "Mistake", 0xFFFB923C, "M3.2 3.2L8.8 8.8M8.8 3.2L3.2 8.8", true),
    PATZ("Patzer", "Blunder", 0xFFFF4D6A, "M6 2.4L6 6.6M6 9.3L6 9.4", true);

    fun label(english: Boolean) = if (english) L(labelEn) else labelDe

    companion object {
        /** Exact `lvKlasse` (live-ui.js Build 612). [loss] and [gap] are win chances (0.01 = 1 point). */
        fun classify(loss: Double, gap: Double, rank: Int, isComfort: Boolean = false): PickGrade = when {
            loss < 0.003 -> if (rank == 1 && gap >= 0.02) BRILL else BEST
            loss < 0.015 -> GUT
            loss < 0.08 && isComfort -> KOMF
            loss < 0.04 -> OK
            loss < 0.08 -> UNG
            loss < 0.15 -> FEHL
            else -> PATZ
        }
    }
}

data class PickHistoryEntry(
    val brawlerKey: String,
    val team: TeamColor,
    val pickNumber: Int,
    val grade: PickGrade,
    val rank: Int,
    val deltaPoints: Double,
    val betterKey: String?,
    val loss: Double = 0.0,
    val blueChanceAfter: Double = 0.5
) {
    /** What stands next to the grade: how much this pick changed the chance (website `lvPktW`, Build 914). [betterKey] names the better one. */
    val shownPoints: Double get() = deltaPoints
}

/** One meaning everywhere: how much this pick changes the chance. The order also looks ahead, so a lower rank can show more. */
fun pointsOf(pick: PickRecommendation, before: Double): Double = pick.shownChance - before

/** How the marks in the grid of the game look: every suggestion with its rank, or one that stands out with what it gains. */
enum class MarkStyle(val id: String) {
    RANK("rank"), BANNER("banner");
    companion object { fun of(id: String) = entries.firstOrNull { it.id == id } ?: BANNER }
}

/** `lvGenau`: 0..100 per team, null without a rated pick. */
fun teamAccuracy(history: List<PickHistoryEntry>, team: TeamColor): Int? {
    val own = history.filter { it.team == team }
    if (own.isEmpty()) return null
    return Math.round(own.sumOf { (1.0 - it.loss / 0.1).coerceAtLeast(0.0) } / own.size * 100.0).toInt()
}

/** `lvPkt`: "+4,2", "\u22122,1", "\u00b10,0". [value] is a win chance difference (0.042). */
fun formatPoints(value: Double, english: Boolean, compact: Boolean = false): String {
    val r = Math.round(value * 1000.0) / 10.0
    val sign = if (r > 0) "+" else if (r < 0) "\u2212" else "\u00b1"
    if (compact && kotlin.math.abs(r) >= 10) return sign + Math.round(kotlin.math.abs(r))
    val s = String.format(java.util.Locale.US, "%.1f", kotlin.math.abs(r))
    return sign + if (english) s else s.replace('.', ',')
}

data class PickRecommendation(
    val key: String,
    val displayName: String,
    val winChance: Double,
    val rawScore: Double = 0.0,
    val reasons: List<String> = emptyList(),
    val partnerKey: String? = null,
    val partnerName: String? = null,
    val counterGain: Int = 0,
    val instantDelta: Double? = null,
    val isComfort: Boolean = false,
    /** The team's chance right after this pick (with partner): the number the website shows. null = old server. */
    val chanceAfter: Double? = null,
    /** Expected next picks, `true` = own team. */
    val nextPicks: List<Pair<String, Boolean>> = emptyList(),
    val counterPlaces: Int = 0,
    val lastPickDanger: DangerWarning? = null
) {
    val shownChance: Double get() = chanceAfter ?: winChance
    /** Website `gegDanach`: what the other team most likely picks right after this. */
    val replies: List<String> get() = nextPicks.takeWhile { !it.second }.map { it.first }.take(2)
    val winPercent: Int get() = Math.round(shownChance * 100.0).toInt().coerceIn(0, 100)
}

data class BanRecommendation(
    val key: String,
    val displayName: String,
    val reason: String,
    val score: Double = 0.0
)

data class MatchupSummary(
    val blueAdvantageCount: Int,
    val redAdvantageCount: Int,
    val evenCount: Int,
    val details: List<String> = emptyList(),
    val cells: List<MatchupCell> = emptyList()
)

/** Points of win chance in this duel, positive = good for blue. */
data class MatchupCell(val blueKey: String, val redKey: String, val points: Double)

data class DangerWarning(
    val counterKey: String,
    val counterName: String,
    val costPoints: Double,
    val ownKey: String? = null
)

data class SlengineEvaluation(
    val mapKey: String,
    val blueWinChance: Double,
    val confidence: Double,
    val activeTeam: TeamColor?,
    val picks: List<PickRecommendation>,
    val bans: List<BanRecommendation>,
    val matchups: MatchupSummary? = null,
    val dangerWarning: DangerWarning? = null,
    /** What the player's own filter costs: how much better the best brawler outside of it is, and its name. */
    val p11LostWinPoints: Double? = null,
    val p11SkippedBestName: String? = null,
    /** The filter these picks were made with, null on other turns. */
    val pool: com.slesdrafts.slengine.engine.PickPool? = null,
    /** Nobody from the pool is left: [picks] are the best of all, and the screen says so. */
    val poolMissed: Boolean = false,
    /** Exact originating board, pool and evaluation settings, supplied at the API boundary. */
    val requestKey: com.slesdrafts.slengine.engine.EvaluationKey? = null
) {
    /**
     * The strongest counter the other team can still take after [p]: against this very pick (last pick), else
     * against a pick already made. null when the other team has no pick left.
     */
    fun openCounter(p: PickRecommendation, snap: DraftSnapshot): DangerWarning? {
        val later = snap.pickOrder.drop(snap.totalPicks + if (snap.isDoublePickTurn) 2 else 1)
        if (later.none { it != activeTeam }) return null
        return p.lastPickDanger?.copy(ownKey = p.key) ?: dangerWarning
    }

    /** Without what has been picked or banned since: until the next answer (or without a connection) nobody is told to take it. */
    fun without(snap: DraftSnapshot): SlengineEvaluation {
        val taken = (snap.bluePicks + snap.redPicks + snap.bans).map { BrawlerCatalog.canonicalKey(it) }.toSet()
        fun gone(key: String?) = !key.isNullOrEmpty() && BrawlerCatalog.canonicalKey(key) in taken
        if (picks.none { gone(it.key) || gone(it.partnerKey) } && bans.none { gone(it.key) }) return this
        return copy(picks = picks.filterNot { gone(it.key) || gone(it.partnerKey) }, bans = bans.filterNot { gone(it.key) })
    }

    val bluePercent: Int get() = Math.round(blueWinChance * 100.0).toInt().coerceIn(1, 99)
    val redPercent: Int get() = 100 - bluePercent

    /** Best-of-3 set probabilities in percent: [2:0, 2:1, 1:2, 0:2] (website `lvErg`, same as iOS). */
    val bo3Probs: List<Int> get() = Bo3.distribution(blueWinChance).map { Math.round(it * 100.0).toInt() }

    val bo3BlueSetPercent: Int
        get() = Bo3.distribution(blueWinChance).let { Math.round((it[0] + it[1]) * 100.0).toInt().coerceIn(1, 99) }
}

object Bo3 {
    val LABELS = listOf("2:0", "2:1", "1:2", "0:2")
    private val W = arrayOf(
        doubleArrayOf(0.2274, 0.7735, 0.1343), doubleArrayOf(-0.2188, 0.3709, -0.1066),
        doubleArrayOf(-0.2190, -0.3271, -0.0481), doubleArrayOf(0.2103, -0.8173, 0.0204)
    )

    fun distribution(blueChance: Double): DoubleArray {
        val q = blueChance.coerceIn(0.0001, 0.9999)
        val z = kotlin.math.ln(q / (1.0 - q))
        val e = DoubleArray(4) { kotlin.math.exp(W[it][0] + W[it][1] * z + W[it][2] * kotlin.math.abs(z)) }
        val sum = e.sum()
        return DoubleArray(4) { e[it] / sum }
    }

    /** The same once games of the set are played ([score] from our side, "1:0"): what cannot happen any more has 0. */
    fun distribution(blueChance: Double, score: String?): DoubleArray {
        val p = distribution(blueChance)
        // In half of the sets that go to a third game Blue won the first one.
        val w = when (score) {
            "1:0" -> doubleArrayOf(1.0, .5, .5, 0.0)
            "0:1" -> doubleArrayOf(0.0, .5, .5, 1.0)
            "1:1" -> doubleArrayOf(0.0, 1.0, 1.0, 0.0)
            in LABELS -> DoubleArray(4) { if (LABELS[it] == score) 1.0 else 0.0 }
            else -> return p
        }
        val sum = (0..3).sumOf { p[it] * w[it] }
        return DoubleArray(4) { p[it] * w[it] / sum }
    }
}

/** On/off per factor in server order: map, counter, synergy, pick order, bans, last pick risk. */
const val ALL_FACTORS = "111111"

/** Look of the floating window; [SPIEL] = small labels at the picks themselves. */
enum class OverlayStyle(
    val id: String, val labelDe: String, val labelEn: String,
    /** The player whose look this is, for "by …" under its name; null = made by Slesdrafts. Players' looks come last. */
    val by: String? = null,
) {
    KLASSISCH("klassisch", "Klassisch", "Classic"),
    UEBERTRAGUNG("uebertragung", "Übertragung", "Broadcast"),
    KARTEN("karten", "Karten", "Cards"),
    INSEL("insel", "Insel", "Island"),
    SOCKEL("sockel", "Sockel", "Dock"),
    FUGE("fuge", "Seitenleiste", "Side rail"),
    SPIEL("spiel", "Im Spiel", "In game"),
    STRATEGE("stratege", "Stratege", "Strategist"),
    PIP("pip", "Pip", "Pip"),
    FROST("frost", "Frost", "Frost", by = "Articuno227");

    val next get() = entries[(ordinal + 1) % entries.size]

    /** The size as shown to the user: 100 is how this look is meant to be. */
    fun percentOf(scale: Float) = Math.round(scale / defaultScale * 100)

    /**
     * Any size can be chosen, but 100 % holds on for a moment. [fingerOf] is where the finger is for a size, [sizeOf]
     * the size for the finger: around 100 % nothing changes, beside it every size can still be reached.
     */
    fun sizeOf(finger: Float): Float {
        val p = finger / defaultScale - 1f
        val end = (if (p > 0) MAX_SCALE else MIN_SCALE) / defaultScale - 1f
        val beyond = kotlin.math.abs(p) - HOLD
        if (beyond <= 0f) return defaultScale
        val share = (beyond / (kotlin.math.abs(end) - HOLD)).coerceAtMost(1f)
        return (defaultScale * Math.round((1f + end * share) * 100) / 100f).coerceIn(MIN_SCALE, MAX_SCALE)
    }

    fun fingerOf(size: Float): Float {
        val p = size / defaultScale - 1f
        if (kotlin.math.abs(p) < .005f) return defaultScale
        val end = kotlin.math.abs((if (p > 0) MAX_SCALE else MIN_SCALE) / defaultScale - 1f)
        val way = HOLD + kotlin.math.abs(p) / end * (end - HOLD)
        return (defaultScale * (1f + if (p > 0) way else -way)).coerceIn(MIN_SCALE, MAX_SCALE)
    }

    /** Where the size is stored (`slengine_hud`): every look has its own. */
    val scaleKey get() = if (this == KLASSISCH) "hud_scale" else "hud_scale_$id"
    val defaultScale get() = if (this == KLASSISCH) 0.82f else 1f

    companion object {
        const val MIN_SCALE = 0.55f
        const val MAX_SCALE = 1.35f
        private const val HOLD = .045f
        fun of(id: String?) = entries.firstOrNull { it.id == id } ?: Edition.firstLook
    }
}

data class SlengineSettings(
    val factors: String = ALL_FACTORS,
    val model: String = "kombi",
    val rankBlue: Int = 0, // 0 = Any, 1..7 = Bronze..Pro
    val rankRed: Int = 0,
    /** Everything except German uses the English texts; [lang] then says into which language they are translated. */
    val english: Boolean = false,
    val lang: String = "",
    val onlyPower11: Boolean = false,
    /** "Must have" for the own suggestions (`BuildAdvice.fits`): how many of the three Buffies a brawler needs, 0 = does not matter. */
    val minBuffies: Int = 0,
    val needGadget: Boolean = false,
    val needStarPower: Boolean = false,
    val needHypercharge: Boolean = false,
    val onlyFavorites: Boolean = false,
    val favoriteBrawlerKeys: List<String> = emptyList(),
    val compactOverlay: Boolean = false,
    /** Floating window: full-body figures instead of the flat icons at the suggestion. */
    val overlayFigures: Boolean = false,
    /** Together with [overlayFigures]: the figure leans out of the coloured tile of the flat icon. */
    val overlayMix: Boolean = false,
    /** Floating window: every brawler in the colour of its own icon, as a frame or behind the figure. */
    val overlayColors: Boolean = false,
    /** Look "Cards": every suggestion as a trading card with a frame in the colour of its brawler. */
    val overlayTrading: Boolean = false,
    /** Trading cards: the gain as a number; off = only the stones of the level (`CardLevel`). */
    val overlayScore: Boolean = true,
    /** Floating window: names of the brawlers next to their pictures. */
    val overlayNames: Boolean = true,
    /** Floating window and suggestions in the app: which Gadget and Star Power to take, grey = not owned (`BuildAdvice`). */
    val showBuild: Boolean = true,
    /** Floating window: short message with the rating after every pick. */
    val pickMessage: Boolean = true,
    /** Floating window: taps go through it into the game, only its small lock can be touched. */
    val tapThrough: Boolean = false,
    /** Floating window: gone while the match plays, back with the next draft. */
    val hideInMatch: Boolean = true,
    /** How much of the game shines through the window while taps go through it, in per cent. */
    val tapFade: Int = MIN_FADE,
    /** How much of the game shines through the dark areas of the window, in per cent. Texts and pictures stay. */
    val glass: Int = 0,
    /** Android 14+: Live may record a single app; then our window is not in the picture and hides nothing. */
    val seeThrough: Boolean = false,
    /** Marks around the suggested brawlers in the grid of the game (`service/GridMarks`). */
    val markGrid: Boolean = false,
    val markStyle: MarkStyle = MarkStyle.BANNER,
    /** The grid gets darker around the marked brawlers. */
    val markDim: Boolean = false,
    /** A notice over Brawl Stars when Live is off (`service/LiveReminderService`). */
    val liveReminder: Boolean = false,
    /** For slow phones: the floating window and its pictures in the app change at once, without transitions. */
    val reduceMotion: Boolean = false,
    /** New versions install themselves while the phone is not used (`update/AppUpdater`). */
    val autoUpdate: Boolean = true,
    /** Finished drafts help to improve Slengine (`engine/DraftShare`). Off until the player wants it. */
    val shareDrafts: Boolean = false,
    val overlayStyle: OverlayStyle = Edition.firstLook
) {
    val mustHave: Boolean get() = needGadget || needStarPower || needHypercharge || minBuffies > 0

    val language: String get() = if (!english) "de" else if (lang != "de" && SlesLang.all.any { it.first == lang }) lang else "en"

    companion object {
        /** Android 12+ lets a tap through a window only if at least this much shines through. */
        const val MIN_FADE = 20
        const val MAX_FADE = 70
        const val MAX_GLASS = 40
    }

    /** Everything on the overlay page as on the first day; the chosen look stays. */
    fun withDefaultOverlay() = SlengineSettings().let { d ->
        copy(overlayFigures = d.overlayFigures, overlayMix = d.overlayMix, overlayColors = d.overlayColors, overlayTrading = d.overlayTrading, overlayScore = d.overlayScore, overlayNames = d.overlayNames, showBuild = d.showBuild, pickMessage = d.pickMessage, tapThrough = d.tapThrough,
            hideInMatch = d.hideInMatch, tapFade = d.tapFade, glass = d.glass, seeThrough = d.seeThrough, markGrid = d.markGrid, markStyle = d.markStyle, markDim = d.markDim, reduceMotion = d.reduceMotion)
    }

    fun withLanguage(code: String) = copy(english = code != "de", lang = code)
}

data class ConnectedAccount(
    val tag: String,
    val name: String,
    val trophies: Int,
    val rankedElo: Int?,
    val rankedRank: Int?,
    val brawlerPowers: Map<String, Int>,
    val brawlerHypercharges: Set<String>,
    val brawlerTrophies: Map<String, Int> = emptyMap(),
    /** Own Buffies (0–3) of the brawlers that can have them, empty = the server does not say. */
    val brawlerBuffies: Map<String, Int> = emptyMap(),
    /** What a power 11 brawler lacks, letters as in `BuildAdvice`; empty = nothing, or the server does not say. */
    val brawlerMissing: Map<String, String> = emptyMap(),
    /** When the profile was last loaded, 0 = unknown. */
    val loadedAtMs: Long = 0L
) {
    /** The brawlers with the most trophies, the quick way to a list of favourites. */
    fun mostPlayed(n: Int): Set<String> = brawlerTrophies.entries.filter { it.value > 0 }
        .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key }).take(n).map { it.key }.toSet()

    /** Own power ≥ 11 ∪ the season's boosted brawlers (iOS 50c9453), only when the account powers are known. */
    val ownedP11Keys: Set<String>
        get() {
            if (brawlerPowers.isEmpty()) return emptySet()
            return brawlerPowers.filterValues { it >= 11 }.keys
                .map { BrawlerCatalog.canonicalKey(it) }
                .toSet() + BoostCatalog.boostedKeys
        }

    /** The brawlers that pass "Only Power 11" and "Must have"; null = the account says nothing about its brawlers. */
    fun readyKeys(s: SlengineSettings): Set<String>? {
        if (brawlerPowers.isEmpty()) return null
        val from = if (s.onlyPower11) ownedP11Keys else brawlerPowers.keys.map(BrawlerCatalog::canonicalKey) + BoostCatalog.boostedKeys
        return from.filter { com.slesdrafts.slengine.engine.BuildAdvice.fits(this, it, s) }.toSet()
    }
}

data class EloEstimate(
    val stakes: List<Int>, // [2:0, 2:1, 1:2, 0:2]
    val isExactLobby: Boolean,
    val sourceLabel: String,
    /** Games won and lost so far in this set, "1:0"; null before the first one. */
    val setScore: String? = null,
    /** Below Masters the game counts alone and in a team differently, so the numbers are only close; the same without the lobby. */
    val inexact: Boolean = false,
    /** What the finished set really brought, as soon as the profile shows it. */
    val real: Int? = null,
)

/** The last finished set; [exact] = read from the profile, else worked out. [after] = Elo afterwards. */
data class LastSet(val score: String, val elo: Int, val exact: Boolean, val after: Int?, val atMs: Long) {
    val won get() = Bo3.LABELS.indexOf(score) < 2
    val eloText get() = SetEnd.shown(elo)
}

/** A way the set can still end; [elo] = what it brings, null while the lobby is unknown. */
data class SetEnd(val index: Int, val percent: Int, val elo: Int?) {
    val label get() = Bo3.LABELS[index]
    val eloText get() = elo?.let(::shown)

    companion object {
        fun shown(elo: Int) = if (elo > 0) "+$elo" else if (elo < 0) "\u2212${-elo}" else "\u00B10"

        fun of(blueWinChance: Double, elo: EloEstimate?): List<SetEnd> =
            Bo3.distribution(blueWinChance, elo?.setScore).withIndex().filter { it.value > 0 }
                .map { (i, p) -> SetEnd(i, Math.round(p * 100).toInt(), elo?.real ?: elo?.stakes?.takeIf { it.size == 4 }?.get(i)) }

        /** Chance to win the set now. A set that is over keeps the chance of its draft. */
        fun bluePercent(blueWinChance: Double, elo: EloEstimate?): Int =
            Bo3.distribution(blueWinChance, elo?.setScore?.takeIf { it !in Bo3.LABELS })
                .let { Math.round((it[0] + it[1]) * 100.0).toInt().coerceIn(1, 99) }
    }
}

data class OverlayHudState(
    val isLiveActive: Boolean = false,
    val statusText: String = "Bereit für Live-Erkennung",
    val diagnosticText: String = "",
    /** Live is on, but the recording gives nothing to read. */
    val captureProblem: com.slesdrafts.slengine.service.CaptureWatch.Problem = com.slesdrafts.slengine.service.CaptureWatch.Problem.NONE,
    /** Live sees a draft whose map is not read yet. */
    val readingMap: Boolean = false,
    /** The map name was read several times without a result; most likely the game is not in English. */
    val mapUnreadable: Boolean = false,
    val snapshot: DraftSnapshot? = null,
    val evaluation: SlengineEvaluation? = null,
    val pickHistory: List<PickHistoryEntry> = emptyList(),
    val eloEstimate: EloEstimate? = null,
    val lastSet: LastSet? = null,
    val settings: SlengineSettings = SlengineSettings(),
    val account: ConnectedAccount? = null,
    val quickTeam: com.slesdrafts.slengine.engine.QuickTeam? = null,
    val teamForecast: com.slesdrafts.slengine.engine.TeamForecast? = null,
    val isEvaluating: Boolean = false,
    val newDraftBannerMap: String? = null,
    /** Why the last evaluation failed (shown in the HUD instead of a silent "Warte auf Draft …"). */
    val evaluationError: String? = null,
    val comfortKeys: Set<String> = emptySet(),
    /** Something hides a place of the draft (mostly our own window). */
    val notice: com.slesdrafts.slengine.service.HudNotice? = null,
    /** Newer release found. */
    val update: com.slesdrafts.slengine.update.AppUpdate? = null,
    val savedDrafts: List<com.slesdrafts.slengine.engine.SavedDraft> = emptyList(),
    /** Real store states require provenance. Untagged legacy synthetic fixtures may retain their old rendering. */
    val strictLiveAdvice: Boolean = false
) {
    /** How the set can still end. */
    val setEnds: List<SetEnd> get() = SetEnd.of(evaluation?.blueWinChance ?: .5, eloEstimate)
    /** The set of this draft is over: won or lost; null while it can still be played. */
    val setWon: Boolean? get() = eloEstimate?.setScore?.let(Bo3.LABELS::indexOf)?.takeIf { it >= 0 }?.let { it < 2 }
    val setBluePercent: Int? get() = evaluation?.let { SetEnd.bluePercent(it.blueWinChance, eloEstimate) }
}
