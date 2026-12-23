package com.slesdrafts.slengine.model

/** Ranked rank from Elo, same steps as the website and iOS: Bronze I … Masters III, Pro. */
data class RankedRank(val tier: Int, val sub: Int?) {
    val asset: String get() = ASSETS[tier]

    fun name(english: Boolean): String {
        val base = if (english) L(EN[tier]) else DE[tier]
        return if (sub == null) base else "$base ${"I".repeat(sub + 1)}"
    }

    companion object {
        private val STEPS = intArrayOf(
            0, 250, 500, 750, 1000, 1250, 1500, 2000, 2500, 3000, 3500, 4000,
            4500, 5000, 5500, 6000, 6750, 7500, 8250, 9250, 10250, 11250
        )
        private val ASSETS = listOf("bronze", "silver", "gold", "diamond", "mythic", "legendary", "masters", "pro")
        private val DE = listOf("Bronze", "Silber", "Gold", "Diamant", "Mythisch", "Legendär", "Masters", "Pro")
        private val EN = listOf("Bronze", "Silver", "Gold", "Diamond", "Mythic", "Legendary", "Masters", "Pro")

        fun of(elo: Int?): RankedRank? {
            if (elo == null || elo < 0) return null
            val i = STEPS.indexOfLast { elo >= it }
            val tier = minOf(7, i / 3)
            return RankedRank(tier, if (tier == 7) null else i % 3)
        }
    }
}
