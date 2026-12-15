package com.slesdrafts.slengine.vision

import com.slesdrafts.slengine.model.DraftMapInfo
import com.slesdrafts.slengine.model.DraftPhase
import com.slesdrafts.slengine.model.DraftSnapshot
import com.slesdrafts.slengine.model.TeamColor

/**
 * Exact Kotlin port of `DraftStateTracker.swift`:
 * - Freezes completely during transient brightness flashes
 * - Keeps finished 6-pick drafts visible until a brand-new draft/map starts!
 * - Multi-frame (>= 2) confirmation before locking picks/bans + continuous self-correction + instant 1-frame Pick 6
 * - Permanently locks First/Last Pick once proven by actual locked picks
 * - Enforces strict uniqueness across all 6 picks and 6 bans!
 */
class DraftStateTracker {
    private enum class SlotStatus { EMPTY, HOVERING, LOCKED }

    private data class SlotState(
        var status: SlotStatus = SlotStatus.EMPTY,
        var brawlerKey: String? = null,
        var confidence: Float = 0f
    )

    private data class Vote(val key: String, val score: Float)

    private var currentMap: DraftMapInfo? = null
    private var mapCandidateKey: String? = null
    private var mapCandidateCount = 0

    private var phase: DraftPhase = DraftPhase.NONE
    private var firstPick: TeamColor = TeamColor.BLUE
    private var firstPickConfirmed = false
    private var firstPickLockedByPick = false
    private var fpContradictions = 0
    private var fpCandidate: TeamColor? = null
    private var fpCandidateCount = 0

    private val slots = Array(6) { SlotState() }
    private val pickVotes = HashMap<String, MutableList<Vote>>()
    private val unlockMissCounts = IntArray(6)

    private val banSlots = Array(6) { SlotState() }
    private val banVotes = HashMap<String, MutableList<Vote>>()

    private var nonDraftStreak = 0
    private var emptyBoardStreak = 0

    val currentMapInfo: DraftMapInfo? get() = currentMap

    val hasPendingMapSwitch: Boolean
        get() {
            val cur = currentMap ?: return false
            val cand = mapCandidateKey ?: return false
            return cand != cur.key && mapCandidateCount > 0
        }

    val confirmedExclusions: Pair<Map<Int, String>, Set<String>>
        get() {
            val picks = HashMap<Int, String>()
            for (i in 0 until 6) {
                val s = slots[i]
                if (s.status == SlotStatus.LOCKED && s.confidence >= 0.78f && s.brawlerKey != null) {
                    picks[i] = s.brawlerKey!!
                }
            }
            val bans = HashSet<String>()
            for (i in 0 until 6) {
                val b = banSlots[i]
                if (b.status == SlotStatus.LOCKED && b.confidence >= 0.82f && b.brawlerKey != null) {
                    bans.add(b.brawlerKey!!)
                }
            }
            return picks to bans
        }

    fun reset() {
        currentMap = null
        mapCandidateKey = null
        mapCandidateCount = 0
        phase = DraftPhase.NONE
        firstPick = TeamColor.BLUE
        firstPickConfirmed = false
        firstPickLockedByPick = false
        fpContradictions = 0
        fpCandidate = null
        fpCandidateCount = 0
        for (i in 0 until 6) {
            slots[i] = SlotState()
            banSlots[i] = SlotState()
            unlockMissCounts[i] = 0
        }
        pickVotes.clear()
        banVotes.clear()
        nonDraftStreak = 0
        emptyBoardStreak = 0
    }

    fun update(
        analysis: FrameAnalysisResult,
        mapResult: MapRecognitionResult?,
        immediate: Boolean = false
    ): DraftSnapshot? {
        if (analysis.isTransientFlash) {
            return buildSnapshotIfMapReady()
        }

        if (!analysis.isDraftScreen) {
            nonDraftStreak++
            if (nonDraftStreak >= 48 && phase != DraftPhase.FINISHED) {
                reset()
            }
            return if (phase == DraftPhase.FINISHED) buildSnapshotIfMapReady() else null
        }

        nonDraftStreak = 0

        // 1) Map confirmation & clean new-map transition
        if (mapResult != null) {
            if (immediate) {
                if (currentMap != null && currentMap!!.key != mapResult.map.key && hasDraftContent()) {
                    resetForNewDraft(mapResult.map)
                } else {
                    currentMap = mapResult.map
                }
            } else {
                val switching = currentMap != null && currentMap!!.key != mapResult.map.key && hasDraftContent()
                if (switching) {
                    val needed = if (hasLockedPicks()) 3 else 2
                    val minConf = if (hasLockedPicks()) 0.75 else 0.70
                    if (mapResult.confidence >= minConf) {
                        if (mapCandidateKey == mapResult.map.key) mapCandidateCount++
                        else {
                            mapCandidateKey = mapResult.map.key
                            mapCandidateCount = 1
                        }
                        if (mapCandidateCount >= needed) {
                            resetForNewDraft(mapResult.map)
                        }
                    } else {
                        mapCandidateKey = null
                        mapCandidateCount = 0
                    }
                } else {
                    val required = if (mapResult.confidence >= 0.64) 1 else 2
                    if (mapCandidateKey == mapResult.map.key) mapCandidateCount++
                    else {
                        mapCandidateKey = mapResult.map.key
                        mapCandidateCount = 1
                    }
                    if (mapCandidateCount >= required) {
                        currentMap = mapResult.map
                        mapCandidateKey = null
                        mapCandidateCount = 0
                    }
                }
            }
        }

        // Check if a completely empty Ban Phase arrived after a finished draft (new draft on SAME map!)
        val frameHasAnyLockedPick = analysis.picks.any { it.isLocked }
        val frameAllPicksEmpty = analysis.picks.all { it.isEmpty }
        if (phase == DraftPhase.FINISHED) {
            if (analysis.isBanPhase && frameAllPicksEmpty) {
                emptyBoardStreak++
                if (emptyBoardStreak >= 4) {
                    resetForNewDraft(currentMap)
                } else {
                    return buildSnapshotIfMapReady()
                }
            } else {
                emptyBoardStreak = 0
                return buildSnapshotIfMapReady()
            }
        } else {
            emptyBoardStreak = 0
        }

        // 2) Update bans
        updateBans(analysis, immediate)

        // 3) Update picks
        if (analysis.isBanPhase && !hasLockedPicks()) {
            phase = DraftPhase.BAN
        } else {
            phase = DraftPhase.PICK
            updatePicks(analysis, immediate)
        }

        enforceUniqueness()

        // 4) Infer / lock First Pick
        val blueCount = (0 until 3).count { slots[it].status == SlotStatus.LOCKED && slots[it].brawlerKey != null }
        val redCount = (3 until 6).count { slots[it].status == SlotStatus.LOCKED && slots[it].brawlerKey != null }
        val totalLocked = blueCount + redCount

        if (!firstPickLockedByPick) {
            if (blueCount == 1 && redCount == 0) {
                firstPick = TeamColor.BLUE
                firstPickConfirmed = true
                firstPickLockedByPick = true
            } else if (redCount == 1 && blueCount == 0) {
                firstPick = TeamColor.RED
                firstPickConfirmed = true
                firstPickLockedByPick = true
            } else if (totalLocked == 3) {
                if (redCount == 2 && blueCount == 1) {
                    firstPick = TeamColor.BLUE
                    firstPickConfirmed = true
                    firstPickLockedByPick = true
                } else if (blueCount == 2 && redCount == 1) {
                    firstPick = TeamColor.RED
                    firstPickConfirmed = true
                    firstPickLockedByPick = true
                }
            }
        }

        // Android addition: a First Pick confirmed from one reading (e.g. a misread ban-phase digit) used to
        // stick for the whole draft. Three consecutive frames that agree on the other team now correct it.
        val det = analysis.detectedFirstPick
        if (!firstPickLockedByPick && firstPickConfirmed && det != null && det != firstPick) {
            fpContradictions++
            if (fpContradictions >= 3) {
                firstPick = det
                fpContradictions = 0
            }
        } else if (det != null) {
            fpContradictions = 0
        }

        if (!firstPickLockedByPick && analysis.detectedFirstPick != null) {
            if (immediate) {
                firstPick = analysis.detectedFirstPick
                firstPickConfirmed = true
            } else if (!firstPickConfirmed) {
                if (fpCandidate == analysis.detectedFirstPick) fpCandidateCount++
                else {
                    fpCandidate = analysis.detectedFirstPick
                    fpCandidateCount = 1
                }
                if (fpCandidateCount >= 2) {
                    firstPick = analysis.detectedFirstPick
                    firstPickConfirmed = true
                }
            }
        }

        if (totalLocked >= 6) {
            phase = DraftPhase.FINISHED
        }

        return buildSnapshotIfMapReady()
    }

    private fun updatePicks(analysis: FrameAnalysisResult, immediate: Boolean) {
        if (analysis.picks.size != 6) return
        val lockedBefore = slots.count { it.status == SlotStatus.LOCKED && it.brawlerKey != null }

        for (i in 0 until 6) {
            val r = analysis.picks[i]
            val id = "p$i"
            if (r.isLocked && r.matchedKey != null) {
                unlockMissCounts[i] = 0
                val key = r.matchedKey
                if (immediate || (lockedBefore == 5 && r.matchScore >= 0.72f)) {
                    slots[i] = SlotState(SlotStatus.LOCKED, key, r.matchScore)
                    pickVotes.remove(id)
                    continue
                }
                if (slots[i].status == SlotStatus.LOCKED) {
                    if (slots[i].brawlerKey == key) {
                        if (r.matchScore > slots[i].confidence) slots[i].confidence = r.matchScore
                        pickVotes.remove(id)
                    } else {
                        // Continuous self-correction if a better brawler consistently beats the old lock
                        val history = pickVotes.getOrPut(id) { mutableListOf() }
                        history.add(Vote(key, r.matchScore))
                        if (history.size > 4) history.removeAt(0)
                        val same = history.filter { it.key == key }
                        val maxScore = same.maxOfOrNull { it.score } ?: 0f
                        if (same.size >= 2 && maxScore > slots[i].confidence + 0.04f) {
                            slots[i] = SlotState(SlotStatus.LOCKED, key, maxScore)
                            pickVotes.remove(id)
                        }
                    }
                    continue
                }

                val history = pickVotes.getOrPut(id) { mutableListOf() }
                history.add(Vote(key, r.matchScore))
                if (history.size > 4) history.removeAt(0)
                val same = history.filter { it.key == key }
                val sumScore = same.sumOf { it.score.toDouble() }
                if (same.size >= 2 && sumScore >= 1.32) {
                    val best = same.maxOfOrNull { it.score } ?: r.matchScore
                    slots[i] = SlotState(SlotStatus.LOCKED, key, best)
                    pickVotes.remove(id)
                } else {
                    slots[i] = SlotState(SlotStatus.HOVERING, key, r.matchScore)
                }
            } else if (!r.isEmpty && r.matchedKey != null) {
                if (slots[i].status != SlotStatus.LOCKED) {
                    slots[i] = SlotState(SlotStatus.HOVERING, r.matchedKey, r.matchScore)
                }
            } else if (r.isEmpty) {
                if (slots[i].status == SlotStatus.HOVERING) {
                    slots[i] = SlotState()
                }
            }
        }
    }

    private fun updateBans(analysis: FrameAnalysisResult, immediate: Boolean) {
        if (analysis.bans.size != 6) return
        for (i in 0 until 6) {
            val r = analysis.bans[i]
            val id = "b$i"
            if (r.isEmpty || r.matchedKey == null) continue
            // In live mode, require red 🚫 symbol before locking any ban
            if (!immediate && !r.hasSymbol) continue
            val key = r.matchedKey

            if (immediate) {
                banSlots[i] = SlotState(SlotStatus.LOCKED, key, r.matchScore)
                continue
            }
            if (banSlots[i].status == SlotStatus.LOCKED) {
                if (banSlots[i].brawlerKey == key) {
                    if (r.matchScore > banSlots[i].confidence) banSlots[i].confidence = r.matchScore
                    banVotes.remove(id)
                } else {
                    val history = banVotes.getOrPut(id) { mutableListOf() }
                    history.add(Vote(key, r.matchScore))
                    if (history.size > 4) history.removeAt(0)
                    val same = history.filter { it.key == key }
                    val best = same.maxOfOrNull { it.score } ?: 0f
                    if (same.size >= 2 && best > banSlots[i].confidence + 0.04f) {
                        banSlots[i] = SlotState(SlotStatus.LOCKED, key, best)
                        banVotes.remove(id)
                    }
                }
                continue
            }

            val history = banVotes.getOrPut(id) { mutableListOf() }
            history.add(Vote(key, r.matchScore))
            if (history.size > 4) history.removeAt(0)
            val same = history.filter { it.key == key }
            val sumScore = same.sumOf { it.score.toDouble() }
            if (same.size >= 2 && sumScore >= 1.36) {
                val best = same.maxOfOrNull { it.score } ?: r.matchScore
                banSlots[i] = SlotState(SlotStatus.LOCKED, key, best)
                banVotes.remove(id)
            }
        }
    }

    private fun enforceUniqueness() {
        val bestPickSlot = HashMap<String, Int>()
        for (i in 0 until 6) {
            val s = slots[i]
            if (s.status != SlotStatus.LOCKED || s.brawlerKey == null) continue
            val k = s.brawlerKey!!
            val prev = bestPickSlot[k]
            if (prev != null) {
                if (s.confidence > slots[prev].confidence) {
                    slots[prev].brawlerKey = null
                    bestPickSlot[k] = i
                } else {
                    slots[i].brawlerKey = null
                }
            } else {
                bestPickSlot[k] = i
            }
        }
        val used = HashSet<String>(bestPickSlot.keys)
        for (i in 0 until 6) {
            val bk = banSlots[i].brawlerKey ?: continue
            val pIdx = bestPickSlot[bk]
            if (pIdx != null) {
                if (slots[pIdx].confidence >= banSlots[i].confidence) {
                    banSlots[i].brawlerKey = null
                } else {
                    slots[pIdx].brawlerKey = null
                    used.add(bk)
                }
            } else {
                used.add(bk)
            }
        }
        for (i in 0 until 6) {
            if (slots[i].status == SlotStatus.HOVERING && slots[i].brawlerKey in used) {
                slots[i] = SlotState()
            }
        }
    }

    private fun buildSnapshotIfMapReady(): DraftSnapshot? {
        val map = currentMap ?: return null
        val bluePicks = (0 until 3).mapNotNull { if (slots[it].status == SlotStatus.LOCKED) slots[it].brawlerKey else null }
        val redPicks = (3 until 6).mapNotNull { if (slots[it].status == SlotStatus.LOCKED) slots[it].brawlerKey else null }
        val hoverBlue = (0 until 3).firstOrNull { slots[it].status == SlotStatus.HOVERING && slots[it].brawlerKey != null }?.let { slots[it].brawlerKey }
        val hoverRed = (3 until 6).firstOrNull { slots[it].status == SlotStatus.HOVERING && slots[it].brawlerKey != null }?.let { slots[it].brawlerKey }
        val blueBans = (0 until 3).mapNotNull { if (banSlots[it].status == SlotStatus.LOCKED) banSlots[it].brawlerKey else null }
        val redBans = (3 until 6).mapNotNull { if (banSlots[it].status == SlotStatus.LOCKED) banSlots[it].brawlerKey else null }
        val uniqueBans = (blueBans + redBans).distinct()

        return DraftSnapshot(
            mapKey = map.key,
            mapName = map.name,
            modeKey = map.modeKey,
            phase = phase,
            firstPick = firstPick,
            bluePicks = bluePicks,
            redPicks = redPicks,
            bans = uniqueBans,
            blueBans = blueBans,
            redBans = redBans,
            hoveringBlue = hoverBlue,
            hoveringRed = hoverRed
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
        fpContradictions = 0
        fpCandidate = null
        fpCandidateCount = 0
        for (i in 0 until 6) {
            slots[i] = SlotState()
            banSlots[i] = SlotState()
            unlockMissCounts[i] = 0
        }
        pickVotes.clear()
        banVotes.clear()
        emptyBoardStreak = 0
        nonDraftStreak = 0
        phase = DraftPhase.BAN
    }
}
