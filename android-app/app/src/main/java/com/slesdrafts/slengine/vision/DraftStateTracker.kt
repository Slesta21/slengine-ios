package com.slesdrafts.slengine.vision

import com.slesdrafts.slengine.model.DraftMapInfo
import com.slesdrafts.slengine.model.DraftPhase
import com.slesdrafts.slengine.model.DraftSlotState
import com.slesdrafts.slengine.model.DraftSnapshot
import com.slesdrafts.slengine.model.SlotStatus
import com.slesdrafts.slengine.model.TeamColor

/**
 * Port of `Shared/Vision/DraftStateTracker.swift` (`lvAuswerten` / `lvGlaetten` in `live-ui.js`):
 * confirms readings over several frames, ignores flashes and drives the draft phases.
 * `immediate = true` is the single-shot mode for screenshots.
 */
class DraftStateTracker {
    private class Vote(val key: String, val score: Float)

    private var currentMap: DraftMapInfo? = null
    private var mapCandidateKey: String? = null
    private var mapCandidateCount = 0

    private var phase = DraftPhase.NONE
    private var firstPick = TeamColor.BLUE
    private var firstPickConfirmed = false
    /** Once proven by locked picks, noisy digit reads never flip First Pick again. */
    private var firstPickLockedByPick = false
    private var fpCandidate: TeamColor? = null
    private var fpCandidateCount = 0

    private val slots = Array(6) { DraftSlotState.EMPTY }
    private val pickVotes = HashMap<String, MutableList<Vote>>()
    private val unlockMissCounts = IntArray(6)

    private val banSlots = Array(6) { DraftSlotState.EMPTY }
    private val banVotes = HashMap<String, MutableList<Vote>>()

    private var nonDraftStreak = 0
    private var banPhaseStreak = 0
    private var emptyBoardStreak = 0

    fun reset() {
        currentMap = null
        mapCandidateKey = null
        mapCandidateCount = 0
        phase = DraftPhase.NONE
        firstPick = TeamColor.BLUE
        firstPickConfirmed = false
        firstPickLockedByPick = false
        fpCandidate = null
        fpCandidateCount = 0
        slots.fill(DraftSlotState.EMPTY)
        pickVotes.clear()
        unlockMissCounts.fill(0)
        banSlots.fill(DraftSlotState.EMPTY)
        banVotes.clear()
        nonDraftStreak = 0
        banPhaseStreak = 0
        emptyBoardStreak = 0
    }

    /**
     * Processes one analyzed frame plus an optional map match.
     * @return a snapshot whenever a draft with a recognized map is active.
     */
    fun update(
        analysis: FrameAnalysisResult,
        mapResult: MapRecognitionResult?,
        immediate: Boolean = false,
        blueOverrides: List<String?> = emptyList(),
        redOverrides: List<String?> = emptyList(),
        banOverrides: List<String?> = emptyList(),
    ): DraftSnapshot? {
        if (analysis.isTransientFlash) return buildSnapshotIfMapReady()

        if (!analysis.isDraftScreen) {
            nonDraftStreak++
            // Keep a finished draft while the match plays; reset an incomplete one after ≥ 48 frames.
            if (nonDraftStreak >= 48 && phase != DraftPhase.FINISHED) {
                reset()
            } else if (nonDraftStreak >= 32 && phase != DraftPhase.NONE && phase != DraftPhase.FINISHED) {
                if (slots.all { it.status == SlotStatus.EMPTY } && banSlots.all { it.status == SlotStatus.EMPTY }) {
                    phase = DraftPhase.NONE
                }
            }
            return null
        }
        nonDraftStreak = 0

        // 1) Map: instant lock for clear hits, 2–3 frames when switching an active draft.
        if (mapResult != null) {
            val cur = currentMap
            if (immediate) {
                if (cur != null && cur.key != mapResult.map.key && hasDraftContent()) resetForNewDraft(mapResult.map)
                else currentMap = mapResult.map
            } else {
                val switching = cur != null && cur.key != mapResult.map.key && hasDraftContent()
                if (switching) {
                    val neededFrames = if (hasLockedPicks()) 3 else 2
                    val minConf = if (hasLockedPicks()) 0.75 else 0.70
                    if (mapResult.confidence >= minConf) {
                        if (mapCandidateKey == mapResult.map.key) mapCandidateCount++
                        else { mapCandidateKey = mapResult.map.key; mapCandidateCount = 1 }
                        if (mapCandidateCount >= neededFrames) resetForNewDraft(mapResult.map)
                    } else {
                        mapCandidateKey = null
                        mapCandidateCount = 0
                    }
                } else {
                    val required = if (mapResult.confidence >= 0.64) 1 else 2
                    if (mapCandidateKey == mapResult.map.key) mapCandidateCount++
                    else { mapCandidateKey = mapResult.map.key; mapCandidateCount = 1 }
                    if (mapCandidateCount >= required) {
                        currentMap = mapResult.map
                        mapCandidateKey = null
                        mapCandidateCount = 0
                    }
                }
            }
        }

        // 2) First Pick (never flips once proven by actual picks).
        val detectedFP = analysis.detectedFirstPick
        if (detectedFP != null && !firstPickLockedByPick) {
            if (immediate) {
                firstPick = detectedFP
                firstPickConfirmed = true
            } else {
                if (fpCandidate == detectedFP) fpCandidateCount++ else { fpCandidate = detectedFP; fpCandidateCount = 1 }
                val needed = if (firstPickConfirmed) 5 else 3
                if (fpCandidateCount >= needed) {
                    firstPick = detectedFP
                    firstPickConfirmed = true
                }
            }
        }

        // 3) Ban phase vs pick phase.
        if (analysis.isBanPhase) {
            banPhaseStreak++
            if ((phase == DraftPhase.PICK || phase == DraftPhase.FINISHED) && hasLockedPicks()) {
                // Flicker guard: need ≥ 18 consecutive ban-phase frames before wiping locked picks.
                if (immediate || banPhaseStreak >= 18) {
                    resetForNewDraft(currentMap)
                    phase = DraftPhase.BAN
                    updateBans(analysis.bans, immediate)
                }
            } else {
                phase = DraftPhase.BAN
                updateBans(analysis.bans, immediate)
            }
        } else if (analysis.isPickPhase) {
            banPhaseStreak = 0
            // Finished draft is frozen (prep/loadout frames drop the checkmarks).
            if (phase == DraftPhase.FINISHED && !immediate) {
                applyManualOverrides(blueOverrides, redOverrides, banOverrides)
                enforceUniqueness()
                return buildSnapshotIfMapReady()
            }
            if (!immediate && hasLockedPicks() && analysis.picks.size == 6 && analysis.picks.all { it.isEmpty }) {
                emptyBoardStreak++
                if (emptyBoardStreak >= 20) {
                    resetForNewDraft(currentMap)
                    phase = DraftPhase.PICK
                }
            } else {
                emptyBoardStreak = 0
            }
            updateBans(analysis.bans, immediate)
            updatePicks(analysis.picks, immediate)
            applyManualOverrides(blueOverrides, redOverrides, banOverrides)

            val blueLocked = (0 until 3).count { slots[it].status == SlotStatus.LOCKED && slots[it].brawlerKey != null }
            val redLocked = (3 until 6).count { slots[it].status == SlotStatus.LOCKED && slots[it].brawlerKey != null }
            val lockedCount = blueLocked + redLocked

            // First-pick proof from the 1-2-2-1 snake order.
            if (!firstPickLockedByPick) {
                val proven: TeamColor? = when {
                    blueLocked == 1 && redLocked == 0 -> TeamColor.BLUE
                    redLocked == 1 && blueLocked == 0 -> TeamColor.RED
                    blueLocked == 2 && redLocked == 1 -> TeamColor.RED
                    redLocked == 2 && blueLocked == 1 -> TeamColor.BLUE
                    blueLocked == 3 && redLocked == 2 -> TeamColor.BLUE
                    redLocked == 3 && blueLocked == 2 -> TeamColor.RED
                    else -> null
                }
                if (proven != null) {
                    firstPick = proven
                    firstPickConfirmed = true
                    firstPickLockedByPick = true
                }
            }
            phase = if (lockedCount >= 6) DraftPhase.FINISHED else DraftPhase.PICK
        }

        if (phase == DraftPhase.BAN) applyManualOverrides(blueOverrides, redOverrides, banOverrides)
        enforceUniqueness()
        return buildSnapshotIfMapReady()
    }

    private fun lockedKeys(range: IntRange, arr: Array<DraftSlotState>): List<String> =
        range.mapNotNull { if (arr[it].status == SlotStatus.LOCKED) arr[it].brawlerKey else null }

    private fun hoverKey(range: IntRange): String? =
        range.firstOrNull { slots[it].status == SlotStatus.HOVERING && slots[it].brawlerKey != null }?.let { slots[it].brawlerKey }

    private fun buildSnapshotIfMapReady(): DraftSnapshot? {
        val map = currentMap ?: return null
        val p = currentPreviewSlots
        return DraftSnapshot(
            mapKey = map.key,
            mapName = map.name,
            modeKey = map.modeKey,
            phase = phase,
            firstPick = firstPick,
            bluePicks = p.bluePicks,
            redPicks = p.redPicks,
            bans = p.bans,
            blueBans = p.blueBans,
            redBans = p.redBans,
            hoveringBlue = p.hoveringBlue,
            hoveringRed = p.hoveringRed,
        )
    }

    val currentMapInfo: DraftMapInfo? get() = currentMap

    /** True while a different map was just read and still needs confirmation frames. */
    val hasPendingMapSwitch: Boolean
        get() {
            val cur = currentMap ?: return false
            val cand = mapCandidateKey ?: return false
            return cand != cur.key && mapCandidateCount > 0
        }

    /** Rock-solid locks only (≥ 0.78 picks, ≥ 0.82 bans) for constraint propagation into the analyzer. */
    val confirmedExclusions: Pair<Map<Int, String>, Set<String>>
        get() {
            val picks = HashMap<Int, String>()
            for (i in 0 until 6) {
                val s = slots[i]
                val k = s.brawlerKey
                if (s.status == SlotStatus.LOCKED && s.confidence >= 0.78f && k != null) picks[i] = k
            }
            val bans = HashSet<String>()
            for (b in banSlots) {
                val k = b.brawlerKey
                if (b.status == SlotStatus.LOCKED && b.confidence >= 0.82f && k != null) bans.add(k)
            }
            return picks to bans
        }

    data class PreviewSlots(
        val phase: DraftPhase,
        val firstPick: TeamColor,
        val bluePicks: List<String>,
        val redPicks: List<String>,
        val bans: List<String>,
        val blueBans: List<String>,
        val redBans: List<String>,
        val hoveringBlue: String?,
        val hoveringRed: String?,
    )

    /** Picks, bans & hovers recognized so far, even while the map is not locked yet. */
    val currentPreviewSlots: PreviewSlots
        get() {
            val blueBans = lockedKeys(0 until 3, banSlots)
            val redBans = lockedKeys(3 until 6, banSlots)
            val unique = ArrayList<String>()
            for (k in blueBans + redBans) if (k !in unique) unique.add(k)
            return PreviewSlots(
                phase, firstPick,
                lockedKeys(0 until 3, slots), lockedKeys(3 until 6, slots),
                unique, blueBans, redBans,
                hoverKey(0 until 3), hoverKey(3 until 6),
            )
        }

    private fun hasDraftContent(): Boolean = hasLockedPicks() || banSlots.any { it.brawlerKey != null }

    private fun hasLockedPicks(): Boolean = slots.any { it.status == SlotStatus.LOCKED && it.brawlerKey != null }

    private fun resetForNewDraft(newMap: DraftMapInfo?) {
        currentMap = newMap
        mapCandidateKey = null
        mapCandidateCount = 0
        firstPickConfirmed = false
        firstPickLockedByPick = false
        fpCandidate = null
        fpCandidateCount = 0
        slots.fill(DraftSlotState.EMPTY)
        pickVotes.clear()
        unlockMissCounts.fill(0)
        banSlots.fill(DraftSlotState.EMPTY)
        banVotes.clear()
        banPhaseStreak = 0
        emptyBoardStreak = 0
        nonDraftStreak = 0
        phase = DraftPhase.BAN
    }

    /** Manual fixes from the app always win over vision. */
    private fun applyManualOverrides(blue: List<String?>, red: List<String?>, bans: List<String?>) {
        for (i in 0 until minOf(3, blue.size)) {
            val k = blue[i]
            if (!k.isNullOrEmpty()) { slots[i] = DraftSlotState(SlotStatus.LOCKED, k, 1f); pickVotes.remove("p$i") }
        }
        for (i in 0 until minOf(3, red.size)) {
            val k = red[i]
            if (!k.isNullOrEmpty()) { slots[3 + i] = DraftSlotState(SlotStatus.LOCKED, k, 1f); pickVotes.remove("p${3 + i}") }
        }
        for (i in 0 until minOf(6, bans.size)) {
            val k = bans[i]
            if (!k.isNullOrEmpty()) { banSlots[i] = DraftSlotState(SlotStatus.LOCKED, k, 1f); banVotes.remove("b$i") }
        }
    }

    private fun pushVote(map: HashMap<String, MutableList<Vote>>, id: String, key: String, score: Float): List<Vote> {
        val hist = map.getOrPut(id) { ArrayList() }
        hist.add(Vote(key, score))
        while (hist.size > 4) hist.removeAt(0)
        return hist
    }

    private fun updatePicks(readings: List<SlotReading>, immediate: Boolean) {
        if (readings.size != 6) return
        val alreadyLocked = slots.count { it.status == SlotStatus.LOCKED && it.brawlerKey != null }
        val visibleChecks = readings.count { it.isLocked }

        for (i in 0 until 6) {
            val r = readings[i]
            val prev = slots[i]
            val id = "p$i"

            val prevKey = prev.brawlerKey
            if (prev.status == SlotStatus.LOCKED && prevKey != null) {
                if (!immediate && !r.isLocked) {
                    // Never unlock once finished or when all checkmarks vanish at once (prep screen).
                    val globalDrop = alreadyLocked >= 2 && visibleChecks == 0
                    if (phase != DraftPhase.FINISHED && alreadyLocked < 6 && !globalDrop) {
                        unlockMissCounts[i]++
                        if (unlockMissCounts[i] >= 3) {
                            unlockMissCounts[i] = 0
                            pickVotes.remove(id)
                            val hk = r.matchedKey
                            slots[i] = if (!r.isEmpty && hk != null && r.matchScore >= 0.60f) {
                                DraftSlotState(SlotStatus.HOVERING, hk, r.matchScore)
                            } else {
                                DraftSlotState.EMPTY
                            }
                        }
                    }
                    continue
                }
                unlockMissCounts[i] = 0

                val freshKey = r.matchedKey
                if (freshKey != null) {
                    if (freshKey == prevKey) {
                        if (r.matchScore > prev.confidence) slots[i] = DraftSlotState(SlotStatus.LOCKED, prevKey, r.matchScore)
                        pickVotes.remove(id)
                    } else if (prev.confidence < 0.999f) {
                        if (immediate) {
                            if (r.matchScore >= prev.confidence + 0.05f) slots[i] = DraftSlotState(SlotStatus.LOCKED, freshKey, r.matchScore)
                        } else {
                            val hist = pushVote(pickVotes, id, freshKey, r.matchScore)
                            val matching = hist.filter { it.key == freshKey }
                            val bestFresh = matching.maxOfOrNull { it.score } ?: r.matchScore
                            val needed = if (bestFresh >= 0.80f) 2 else 3
                            if (matching.size >= needed && (bestFresh >= 0.72f || bestFresh >= prev.confidence + 0.06f)) {
                                slots[i] = DraftSlotState(SlotStatus.LOCKED, freshKey, bestFresh)
                                pickVotes.remove(id)
                            }
                        }
                    }
                }
                continue
            }

            unlockMissCounts[i] = 0

            if (r.isEmpty) {
                if (immediate || prev.status == SlotStatus.HOVERING) slots[i] = DraftSlotState.EMPTY
                pickVotes.remove(id)
                continue
            }

            val newStatus = if (r.isLocked) SlotStatus.LOCKED else SlotStatus.HOVERING
            val key = r.matchedKey ?: (if (newStatus == SlotStatus.LOCKED && prev.confidence >= 0.68f) prev.brawlerKey else null)

            if (immediate) {
                slots[i] = DraftSlotState(newStatus, key, r.matchScore)
                continue
            }
            val resolvedKey = key ?: continue

            if (newStatus == SlotStatus.HOVERING) {
                pickVotes.remove(id)
                if (r.matchScore >= 0.60f) slots[i] = DraftSlotState(SlotStatus.HOVERING, resolvedKey, r.matchScore)
                continue
            }

            // Pick 6 fast-lock: the game leaves the draft screen in < 1 s.
            if (alreadyLocked == 5 && r.matchScore >= 0.72f) {
                slots[i] = DraftSlotState(SlotStatus.LOCKED, resolvedKey, r.matchScore)
                pickVotes.remove(id)
                continue
            }

            val history = pushVote(pickVotes, id, resolvedKey, r.matchScore)
            val matching = history.filter { it.key == resolvedKey }
            val scoreSum = matching.fold(0f) { acc, v -> acc + v.score }
            if (matching.size >= 2 && scoreSum >= 0.88f) {
                val best = matching.maxOfOrNull { it.score } ?: r.matchScore
                slots[i] = DraftSlotState(SlotStatus.LOCKED, resolvedKey, best)
                pickVotes.remove(id)
            }
        }
    }

    private fun updateBans(readings: List<BanReading>, immediate: Boolean) {
        if (readings.size != 6) return
        for (i in 0 until 6) {
            val r = readings[i]
            val prev = banSlots[i]
            val key = r.matchedKey
            if (!r.isLocked || key == null) continue
            val id = "b$i"

            val prevKey = prev.brawlerKey
            if (prev.status == SlotStatus.LOCKED && prevKey != null) {
                if (prevKey == key) {
                    if (r.matchScore > prev.confidence) banSlots[i] = DraftSlotState(SlotStatus.LOCKED, key, r.matchScore)
                    banVotes.remove(id)
                    continue
                }
                if (prev.confidence >= 0.999f) continue
                if (immediate) {
                    if (r.matchScore >= prev.confidence + 0.06f) banSlots[i] = DraftSlotState(SlotStatus.LOCKED, key, r.matchScore)
                    continue
                }
                val hist = pushVote(banVotes, id, key, r.matchScore)
                val matching = hist.filter { it.key == key }
                val bestFresh = matching.maxOfOrNull { it.score } ?: r.matchScore
                if (matching.size >= 3 && bestFresh >= 0.78f) {
                    banSlots[i] = DraftSlotState(SlotStatus.LOCKED, key, bestFresh)
                    banVotes.remove(id)
                }
                continue
            }

            if (immediate) {
                banSlots[i] = DraftSlotState(SlotStatus.LOCKED, key, r.matchScore)
                banVotes.remove(id)
                continue
            }

            val history = pushVote(banVotes, id, key, r.matchScore)
            val matching = history.filter { it.key == key }
            val scoreSum = matching.fold(0f) { acc, v -> acc + v.score }
            if (matching.size >= 2 && scoreSum >= 1.36f) {
                val best = matching.maxOfOrNull { it.score } ?: r.matchScore
                banSlots[i] = DraftSlotState(SlotStatus.LOCKED, key, best)
                banVotes.remove(id)
            }
        }
    }

    private fun enforceUniqueness() {
        val bestPickSlotForKey = HashMap<String, Int>()
        for (i in 0 until 6) {
            val s = slots[i]
            val k = s.brawlerKey
            if (s.status != SlotStatus.LOCKED || k == null) continue
            val prevIdx = bestPickSlotForKey[k]
            if (prevIdx != null) {
                if (s.confidence > slots[prevIdx].confidence) {
                    slots[prevIdx] = slots[prevIdx].copy(brawlerKey = null)
                    bestPickSlotForKey[k] = i
                } else {
                    slots[i] = slots[i].copy(brawlerKey = null)
                }
            } else {
                bestPickSlotForKey[k] = i
            }
        }

        val usedKeys = HashSet(bestPickSlotForKey.keys)
        for (i in 0 until 6) {
            val bk = banSlots[i].brawlerKey ?: continue
            val pickIdx = bestPickSlotForKey[bk]
            if (pickIdx != null) {
                if (slots[pickIdx].confidence >= banSlots[i].confidence) {
                    banSlots[i] = banSlots[i].copy(brawlerKey = null)
                } else {
                    slots[pickIdx] = slots[pickIdx].copy(brawlerKey = null)
                }
            } else {
                usedKeys.add(bk)
            }
        }
        // Clear hovering slots that duplicate a locked pick or ban.
        for (i in 0 until 6) {
            val hk = slots[i].brawlerKey
            if (slots[i].status == SlotStatus.HOVERING && hk != null && hk in usedKeys) slots[i] = DraftSlotState.EMPTY
        }
    }
}
