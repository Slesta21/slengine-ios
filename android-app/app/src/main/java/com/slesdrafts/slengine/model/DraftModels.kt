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
    val mapRecognized: Boolean = true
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

    /**
     * iOS d48a607: the draft right before and right after one of its picks, rebuilt from the fixed 1-2-2-1 order.
     * null while the number of read picks per team does not fit that order (a pick is not read yet).
     */
    fun stateAround(pick: String, team: TeamColor): Pair<DraftSnapshot, DraftSnapshot>? {
        if (totalPicks > 6 || pickOrder.take(totalPicks).count { it == TeamColor.BLUE } != bluePicks.size) return null
        val index = (if (team == TeamColor.BLUE) bluePicks else redPicks).indexOf(pick)
        val number = pickOrder.indices.filter { pickOrder[it] == team }.getOrNull(index) ?: return null
        fun state(count: Int): DraftSnapshot {
            val blue = pickOrder.take(count).count { it == TeamColor.BLUE }
            return copy(
                phase = if (count == 6) DraftPhase.FINISHED else DraftPhase.PICK,
                bluePicks = bluePicks.take(blue), redPicks = redPicks.take(count - blue),
                hoveringBlue = null, hoveringRed = null,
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
            myBlueSlot?.toString() ?: ""
        ).joinToString("|")
}

enum class PickGrade(
    val symbol: String,
    val labelDe: String,
    val labelEn: String,
    val colorHex: Long
) {
    BRILLIANT("!!", "Brillant", "Brilliant", 0xFF38D4D4),
    GREAT("!", "Stark", "Great", 0xFF5B9DFF),
    BEST("★", "Bester Zug", "Best", 0xFF3ECF8E),
    GOOD("✓", "Gut", "Good", 0xFF8CD97A),
    INACCURACY("?!", "Ungenau", "Inaccuracy", 0xFFF2C94C),
    MISTAKE("?", "Fehler", "Mistake", 0xFFF09238),
    BLUNDER("??", "Patzer", "Blunder", 0xFFFF6B81);

    companion object {
        /**
         * Exact chess-style classification matching `live-ui.js` / `SlengineAnalytics.swift`:
         * `loss = (bestWin - pickedWin) * 100` (in percentage points, >= 0)
         * `leadOverSecond = (pickedWin - secondBestWin) * 100`
         */
        fun classify(lossPoints: Double, leadOverSecond: Double, rank: Int): PickGrade {
            if (rank == 1 && leadOverSecond >= 4.0) return BRILLIANT
            if (rank == 1 && leadOverSecond >= 2.0) return GREAT
            if (rank == 1 || lossPoints <= 0.6) return BEST
            if (lossPoints <= 2.2) return GOOD
            if (lossPoints <= 5.0) return INACCURACY
            if (lossPoints <= 9.0) return MISTAKE
            return BLUNDER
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
    val betterKey: String?
)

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
    val isComfort: Boolean = false
) {
    val winPercent: Int get() = (winChance * 100.0).toInt().coerceIn(0, 100)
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
    val details: List<String> = emptyList()
)

data class DangerWarning(
    val counterKey: String,
    val counterName: String,
    val costPoints: Double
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
    val p11LostWinPoints: Double? = null,
    val p11SkippedBestName: String? = null
) {
    val bluePercent: Int get() = (blueWinChance * 100.0).toInt().coerceIn(1, 99)
    val redPercent: Int get() = 100 - bluePercent

    /** Exact Best-of-3 set probabilities: [2:0, 2:1, 1:2, 0:2] */
    val bo3Probs: List<Int>
        get() {
            val p = blueWinChance.coerceIn(0.02, 0.98)
            val q = 1.0 - p
            val p20 = (p * p * 100.0).toInt()
            val p21 = (2.0 * p * p * q * 100.0).toInt()
            val p12 = (2.0 * p * q * q * 100.0).toInt()
            val p02 = (100 - p20 - p21 - p12).coerceAtLeast(0)
            return listOf(p20, p21, p12, p02)
        }

    val bo3BlueSetPercent: Int
        get() {
            val p = blueWinChance.coerceIn(0.02, 0.98)
            val setWin = p * p * (3.0 - 2.0 * p)
            return (setWin * 100.0).toInt().coerceIn(1, 99)
        }
}

/** iOS `SlengineStyle` (website styles); old Android values are mapped on load. */
enum class SlengineStyle(val apiValue: String, val labelDe: String, val labelEn: String) {
    ZAHLEN("zahlen", "Zahlen", "Numbers"),
    SICHER("sicher", "Sicher", "Safe"),
    KONTER("konter", "Konter", "Counter"),
    TEAM("team", "Team", "Team"),
    META("meta", "Meta", "Meta"),
    AUTO("auto", "Auto", "Auto");

    companion object {
        fun fromApi(raw: String?): SlengineStyle = when (raw) {
            "aggressiv" -> KONTER
            else -> entries.firstOrNull { it.apiValue == raw } ?: ZAHLEN
        }
    }
}

data class SlengineSettings(
    val style: SlengineStyle = SlengineStyle.ZAHLEN,
    val model: String = "kombi",
    val rankBlue: Int = 0, // 0 = Any, 1..7 = Bronze..Pro
    val rankRed: Int = 0,
    val english: Boolean = false,
    val onlyPower11: Boolean = false,
    val onlyFavorites: Boolean = false,
    val favoriteBrawlerKeys: List<String> = emptyList(),
    val compactOverlay: Boolean = false
)

data class ConnectedAccount(
    val tag: String,
    val name: String,
    val trophies: Int,
    val rankedElo: Int?,
    val rankedRank: Int?,
    val brawlerPowers: Map<String, Int>,
    val brawlerHypercharges: Set<String>
) {
    /** Own power ≥ 11 ∪ the season's boosted brawlers (iOS 50c9453), only when the account powers are known. */
    val ownedP11Keys: Set<String>
        get() {
            if (brawlerPowers.isEmpty()) return emptySet()
            return brawlerPowers.filterValues { it >= 11 }.keys
                .map { BrawlerCatalog.canonicalKey(it) }
                .toSet() + BoostCatalog.boostedKeys
        }
}

data class EloEstimate(
    val stakes: List<Int>, // [2:0, 2:1, 1:2, 0:2]
    val isExactLobby: Boolean,
    val sourceLabel: String
) {
    fun expectedElo(blueWinChance: Double): Int {
        if (stakes.size != 4) return 0
        val p = blueWinChance.coerceIn(0.02, 0.98)
        val q = 1.0 - p
        val probs = doubleArrayOf(p * p, 2.0 * p * p * q, 2.0 * p * q * q, q * q)
        var sum = 0.0
        for (i in 0..3) sum += probs[i] * stakes[i]
        return Math.round(sum).toInt()
    }
}

data class OverlayHudState(
    val isLiveActive: Boolean = false,
    val statusText: String = "Bereit für Live-Erkennung",
    val diagnosticText: String = "",
    val snapshot: DraftSnapshot? = null,
    val evaluation: SlengineEvaluation? = null,
    val pickHistory: List<PickHistoryEntry> = emptyList(),
    val eloEstimate: EloEstimate? = null,
    val settings: SlengineSettings = SlengineSettings(),
    val account: ConnectedAccount? = null,
    val isEvaluating: Boolean = false,
    val newDraftBannerMap: String? = null,
    /** Why the last evaluation failed (shown in the HUD instead of a silent "Warte auf Draft …"). */
    val evaluationError: String? = null
)
