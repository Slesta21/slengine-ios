package com.slesdrafts.slengine.model

/** Port of `Shared/Models/DraftModels.swift` (recognition-side types; evaluation types follow in phase 4). */
enum class TeamColor(val raw: String) {
    BLUE("blau"),
    RED("rot");

    val opposite: TeamColor get() = if (this == BLUE) RED else BLUE
    val displayNameDE: String get() = if (this == BLUE) "Blau" else "Rot"
    fun displayName(english: Boolean): String =
        if (english) (if (this == BLUE) "Blue" else "Red") else displayNameDE
}

enum class DraftPhase(val raw: String) { NONE("none"), BAN("ban"), PICK("pick"), FINISHED("finished") }

enum class SlotStatus { EMPTY, HOVERING, LOCKED }

data class DraftSlotState(
    val status: SlotStatus,
    val brawlerKey: String?,
    val confidence: Float,
) {
    companion object {
        val EMPTY = DraftSlotState(SlotStatus.EMPTY, null, 0f)
    }
}

/** Complete recognized or manually edited draft state. */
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
    /** Blue row (0, 1 or 2) of the connected account. */
    val myBlueSlot: Int? = null,
) {
    /** 1-2-2-1 draft pick order expressed in team colors. */
    val pickOrder: List<TeamColor>
        get() {
            val fp = firstPick
            val lp = fp.opposite
            return listOf(fp, lp, lp, fp, fp, lp)
        }

    val totalPicks: Int get() = bluePicks.size + redPicks.size

    val currentTurnTeam: TeamColor?
        get() {
            if (totalPicks >= 6) return null
            val candidate = pickOrder[totalPicks]
            if (candidate == TeamColor.BLUE && bluePicks.size >= 3 && redPicks.size < 3) return TeamColor.RED
            if (candidate == TeamColor.RED && redPicks.size >= 3 && bluePicks.size < 3) return TeamColor.BLUE
            return candidate
        }

    /** True when the acting team picks twice in a row (picks 2+3 or picks 4+5). */
    val isDoublePickTurn: Boolean
        get() {
            if (totalPicks + 1 >= 6) return false
            return pickOrder[totalPicks] == pickOrder[totalPicks + 1]
        }

    val isBlueTurn: Boolean get() = currentTurnTeam == TeamColor.BLUE

    /** Overall pick number (1…6) of the connected player's Blue row. */
    val myPickNumber: Int?
        get() {
            val slot = myBlueSlot ?: return null
            if (slot !in 0..2) return null
            val nums = if (firstPick == TeamColor.BLUE) intArrayOf(1, 4, 5) else intArrayOf(2, 3, 6)
            return nums[slot]
        }

    /** True only when the current Blue turn includes the connected player's own pick slot. */
    val isMyOwnPickTurn: Boolean
        get() {
            val slot = myBlueSlot
            if (phase != DraftPhase.PICK || currentTurnTeam != TeamColor.BLUE || slot == null || slot !in 0..2) return false
            val nextBlueIdx = bluePicks.size
            if (isDoublePickTurn) return slot == nextBlueIdx || slot == nextBlueIdx + 1
            return slot == nextBlueIdx
        }

    val changeSignature: String
        get() = listOf(
            mapKey,
            phase.raw,
            firstPick.raw,
            bluePicks.joinToString(","),
            redPicks.joinToString(","),
            bans.sorted().joinToString(","),
            myBlueSlot?.toString() ?: "",
        ).joinToString("|")
}
