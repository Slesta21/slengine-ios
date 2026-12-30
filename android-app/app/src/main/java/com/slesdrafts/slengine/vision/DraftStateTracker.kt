package com.slesdrafts.slengine.vision

import com.slesdrafts.slengine.model.DraftMapInfo
import com.slesdrafts.slengine.model.DraftPhase
import com.slesdrafts.slengine.model.DraftSnapshot
import com.slesdrafts.slengine.model.TeamColor

/**
 * Line-by-line port of `ios-app/Shared/Vision/DraftStateTracker.swift` (temporal stabilizer and draft state
 * machine from `lvAuswerten` / `lvGlaetten` in `live-ui.js`). Order of checks, frame counts and score
 * thresholds are identical to iOS; the previous Android tracker had been written separately and differed
 * (First Pick, phase switching, unlocking, ban self-correction).
 *
 * Mapping of reading fields: iOS `SlotReading.isLocked` = [SlotReading.isLocked] (green checkmark), iOS
 * `BanReading.isLocked` (red ban badge) = [BanReading.hasSymbol]. iOS manual overrides from the main app
 * have no Android counterpart yet.
 */
class DraftStateTracker {
    private enum class SlotStatus { EMPTY, HOVERING, LOCKED }

    private data class SlotState(
        var status: SlotStatus = SlotStatus.EMPTY,
        var brawlerKey: String? = null,
        var confidence: Float = 0f,
    )

    private data class Vote(val key: String, val score: Float)

    private var currentMap: DraftMapInfo? = null
    /** Map header read in the latest draft frame (iOS payload `mapRecognized`). */
    private var frameMapRecognized = true
    private var mapCandidateKey: String? = null
    private var mapCandidateCount = 0

    private var phase: DraftPhase = DraftPhase.NONE
    private var firstPick: TeamColor = TeamColor.BLUE
    private var firstPickConfirmed = false
    /** Once First Pick is proven by actual locked picks, noisy digit reads never flip it mid-draft. */
    private var firstPickLockedByPick = false
    private var fpCandidate: TeamColor? = null
    private var fpCandidateCount = 0

    // 6 pick slots (0..2 = Blue, 3..5 = Red) + score-weighted 4-frame sliding vote history
    private val slots = Array(6) { SlotState() }
    private val pickVotes = HashMap<String, MutableList<Vote>>()
    private val unlockMissCounts = IntArray(6)
    /** Another brawler read on a locked pick, and how often in a row (the locked one never in between). */
    private val otherReads = arrayOfNulls<Pair<String, Int>>(6)

    // 6 ban slots (0..2 = Blue, 3..5 = Red) + score-weighted 4-frame sliding vote history
    private val banSlots = Array(6) { SlotState() }
    private val emptyBanStreak = IntArray(6)
    private val banVotes = HashMap<String, MutableList<Vote>>()

    private var nonDraftStreak = 0
    private var banPhaseStreak = 0
    private var emptyBoardStreak = 0
    /** Pictures in a row with an open pick although the draft was finished. */
    private var openBoardStreak = 0
    /** Frames in a row a pick was locked in the game but no brawler could be read. */
    private val unreadStreak = IntArray(6)
    /** The last pick, seen once with its checkmark. The draft often closes before a second look is possible. */
    private var lastPick: Triple<Int, String, Float>? = null
    /** Place and pictures in a row in which the game still lets choose the pick that finished the draft. */
    private var reopened: Pair<Int, Int>? = null
    /** The own place in the blue team (0..2), once it is known. */
    @Volatile var mySlot: Int? = null
    /** Frames in a row in which something else was selected that could not be read. */
    private val staleSelection = IntArray(6)
    /** When the selection in a place last changed (a running number). */
    private val selectedAt = IntArray(6)
    private var selections = 0
    private val proof = PickProof()

    private fun select(i: Int, key: String, score: Float) {
        if (slots[i].status != SlotStatus.HOVERING || slots[i].brawlerKey != key) selectedAt[i] = ++selections
        staleSelection[i] = 0
        slots[i] = SlotState(SlotStatus.HOVERING, key, score)
    }

    /** In a double pick two teammates select at once: the own place counts, otherwise the last change. */
    private fun selected(places: IntRange): String? {
        val open = places.filter { slots[it].status == SlotStatus.HOVERING && slots[it].brawlerKey != null }
        return (open.firstOrNull { it == mySlot } ?: open.maxByOrNull { selectedAt[it] })?.let { slots[it].brawlerKey }
    }

    /** What still has to be read in this phase; the window must not cover these places. */
    data class Open(val picks: Set<Int> = emptySet(), val bans: Set<Int> = emptySet(), val map: Boolean = false)

    val open: Open
        get() {
            if (phase == DraftPhase.FINISHED) return Open()
            val p = (0 until 6).filter { slots[it].status != SlotStatus.LOCKED || slots[it].brawlerKey == null }.toSet()
            val b = (0 until 6).filter { banSlots[it].brawlerKey == null }.toSet()
            return Open(if (phase == DraftPhase.BAN) emptySet() else p, b, currentMap == null)
        }

    val isFinished: Boolean get() = phase == DraftPhase.FINISHED

    /** A new draft began and its map was not read yet; until then [currentMapInfo] is the map of the last one. */
    var isMapOutdated = false
        private set
    private var outdatedFrames = 0
    /** Map of the last reading, sure or not. */
    private var weakMapKey: String? = null

    /** A new draft whose map name was not read in the first pictures (the game in a language the app cannot read yet). */
    val nameMissing get() = isMapOutdated && outdatedFrames > 4
    /** How long the draft was off the screen before this ban phase (someone left, lobby, a fight). */
    private var awayFrames = 0
    private var banHeaderStreak = 0
    /** A map name was read since the draft came back to the screen: the player search looks like a ban phase, but names no map. */
    var mapNamed = false
        private set

    /** False while a ban phase may belong to a new draft whose map is not read yet: suggestions are still those of the last one. */
    fun suggestionsFit(banPhase: Boolean) = !banPhase || currentMap != null && mapNamed && !isMapOutdated && !hasPendingMapSwitch

    /**
     * With picks on the board: is this ban phase a new draft? The yellow "BAN A BRAWLER" is proof. Without it, it may be
     * the "Final preparation" after the last pick, which looks the same but for the headline.
     */
    private fun isNewDraft(): Boolean = when {
        phase == DraftPhase.FINISHED -> banHeaderStreak >= 3 || mapNamed && awayFrames >= MATCH_FRAMES && banPhaseStreak >= 18
        awayFrames >= 6 -> banHeaderStreak >= 3 || banPhaseStreak >= 18
        // In a running draft one picture may flicker.
        else -> banPhaseStreak >= 18
    }

    /** A pick is locked in the game, visible, and still not readable for about two seconds. */
    val hasUnreadablePick: Boolean get() = phase == DraftPhase.PICK && unreadStreak.any { it >= 10 }

    val currentMapInfo: DraftMapInfo? get() = currentMap

    /** True when a different map was just detected and needs fast verification frames to switch cleanly. */
    val hasPendingMapSwitch: Boolean
        get() {
            val cur = currentMap ?: return false
            val cand = mapCandidateKey ?: return false
            return cand != cur.key && mapCandidateCount > 0
        }

    /** Rock-solid locks only (`>= 0.78` picks, `>= 0.82` bans) for constraint propagation in the analyzer. */
    val confirmedExclusions: Pair<Map<Int, String>, Set<String>>
        get() {
            val picks = HashMap<Int, String>()
            for (i in 0 until 6) {
                val s = slots[i]
                val k = s.brawlerKey
                if (s.status == SlotStatus.LOCKED && s.confidence >= 0.78f && k != null) picks[i] = k
            }
            val bans = HashSet<String>()
            for (i in 0 until 6) {
                val b = banSlots[i]
                val k = b.brawlerKey
                if (b.status == SlotStatus.LOCKED && b.confidence >= 0.82f && k != null) bans.add(k)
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
        fpCandidate = null
        fpCandidateCount = 0
        isMapOutdated = false
        awayFrames = 0
        banHeaderStreak = 0
        clearSlots()
        nonDraftStreak = 0
        banPhaseStreak = 0
        emptyBoardStreak = 0
        openBoardStreak = 0
    }

    private fun clearSlots() {
        for (i in 0 until 6) {
            slots[i] = SlotState()
            banSlots[i] = SlotState()
            emptyBanStreak[i] = 0
            unlockMissCounts[i] = 0
            unreadStreak[i] = 0
            staleSelection[i] = 0
            otherReads[i] = null
        }
        pickVotes.clear()
        banVotes.clear()
        lastPick = null
        reopened = null
        proof.reset()
    }

    /**
     * Processes one analyzed frame + optional map match. Returns a [DraftSnapshot] whenever a valid draft
     * with a recognized map is active.
     */
    fun update(
        analysis: FrameAnalysisResult,
        mapResult: MapRecognitionResult?,
        immediate: Boolean = false,
    ): DraftSnapshot? {
        // Transient ~1 s bright flash: freeze all state and counters.
        if (analysis.isTransientFlash) return buildSnapshotIfMapReady()

        if (!immediate && (!analysis.isDraftScreen || analysis.isBanPhase) && takeLastPick()) {
            phase = DraftPhase.FINISHED
            enforceUniqueness()
            return buildSnapshotIfMapReady()
        }

        if (!analysis.isDraftScreen) {
            nonDraftStreak++
            openBoardStreak = 0
            if (nonDraftStreak >= 4) { mapNamed = false; banPhaseStreak = 0 }
            // Without a map there was no draft: the red "Exit" of the player search was once read as three bans of
            // the enemy, which then stood in the real draft.
            if (nonDraftStreak >= 3 && currentMap == null) { reset(); return null }
            // Keep a finished draft while the match plays; reset an incomplete one only after ≥ 48 frames.
            if (nonDraftStreak >= 48 && phase != DraftPhase.FINISHED) {
                reset()
            } else if (nonDraftStreak >= 32 && phase != DraftPhase.NONE && phase != DraftPhase.FINISHED) {
                if (slots.all { it.status == SlotStatus.EMPTY } && banSlots.all { it.status == SlotStatus.EMPTY }) {
                    phase = DraftPhase.NONE
                }
            }
            return null
        }

        awayFrames = maxOf(awayFrames, nonDraftStreak)
        banHeaderStreak = if (analysis.isBanPhase && analysis.hasBanHeader) banHeaderStreak + 1 else 0
        nonDraftStreak = 0
        frameMapRecognized = mapResult != null
        // A close call counts only when it comes twice in a row: one alone kept the map of the last draft for the new one.
        val firm = mapResult != null && (mapResult.confidence >= 0.64 || weakMapKey == mapResult.map.key)
        if (mapResult != null) weakMapKey = mapResult.map.key
        if (firm) {
            if (isMapOutdated) { currentMap = mapResult!!.map; mapCandidateKey = null; mapCandidateCount = 0 }
            isMapOutdated = false
            mapNamed = true
        }

        // 1) Map (instant initial lock; 2–3 frame confirmation when switching to a new map)
        if (mapResult != null) {
            val cur = currentMap
            if (immediate) {
                if (cur != null && cur.key != mapResult.map.key && hasDraftContent()) {
                    resetForNewDraft(mapResult.map)
                } else {
                    currentMap = mapResult.map
                }
            } else {
                val isSwitchingActiveDraft = cur != null && cur.key != mapResult.map.key && hasDraftContent()
                if (isSwitchingActiveDraft) {
                    val neededFrames = if (hasLockedPicks()) 3 else 2
                    val minConf = if (hasLockedPicks()) 0.75 else 0.70
                    if (mapResult.confidence >= minConf) {
                        if (mapCandidateKey == mapResult.map.key) {
                            mapCandidateCount++
                        } else {
                            mapCandidateKey = mapResult.map.key
                            mapCandidateCount = 1
                        }
                        if (mapCandidateCount >= neededFrames) resetForNewDraft(mapResult.map)
                    } // A close call in between says nothing against the map that was read clearly.
                } else {
                    val required = if (mapResult.confidence >= 0.64) 1 else 2
                    if (mapCandidateKey == mapResult.map.key) {
                        mapCandidateCount++
                    } else {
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

        // 2) First Pick detection (never flips once proven by locked picks)
        val detectedFP = analysis.detectedFirstPick
        if (detectedFP != null && !firstPickLockedByPick) {
            if (immediate) {
                firstPick = detectedFP
                firstPickConfirmed = true
            } else {
                if (fpCandidate == detectedFP) {
                    fpCandidateCount++
                } else {
                    fpCandidate = detectedFP
                    fpCandidateCount = 1
                }
                // 3 steady frames for the initial lock, 5 to change it before Pick 1.
                val needed = if (firstPickConfirmed) 5 else 3
                if (fpCandidateCount >= needed) {
                    firstPick = detectedFP
                    firstPickConfirmed = true
                }
            }
        }

        // 3) Ban phase vs pick phase
        if (analysis.isBanPhase) {
            banPhaseStreak++
            if ((phase == DraftPhase.PICK || phase == DraftPhase.FINISHED) && hasLockedPicks()) {
                // The ban phase stands almost still, so Android sends about one picture a second there: always asking
                // for 18 of them kept the old result on the screen for most of the bans.
                if (immediate || isNewDraft()) {
                    resetForNewDraft(if (firm) mapResult!!.map else currentMap)
                    isMapOutdated = !firm
                    phase = DraftPhase.BAN
                    updateBans(analysis.bans, immediate)
                }
            } else {
                phase = DraftPhase.BAN
                updateBans(analysis.bans, immediate)
            }
        } else if (analysis.isPickPhase) {
            banPhaseStreak = 0
            // A finished draft is frozen (prep / loadout frames drop the checkmarks), until a match was played and the
            // picks are open again: whoever missed the bans of the next draft would keep the old result for good.
            if (phase == DraftPhase.FINISHED && !immediate && !isTakenBack(analysis.picks)) {
                val open = analysis.picks.size == 6 && analysis.picks.count { it.isEmpty && !it.isHidden } >= 1
                openBoardStreak = if (open) openBoardStreak + 1 else 0
                if (!mapNamed || awayFrames < MATCH_FRAMES || openBoardStreak < 4) {
                    enforceUniqueness()
                    return buildSnapshotIfMapReady()
                }
                resetForNewDraft(currentMap)
                phase = DraftPhase.PICK
            }
            awayFrames = 0
            // 20 sustained empty-board frames before resetting incomplete locked picks.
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
            if (immediate) proof.giveUp() else proof.see(analysis.picks)
            updatePicks(analysis.picks, immediate)

            val blueLocked = (0 until 3).count { slots[it].status == SlotStatus.LOCKED && slots[it].brawlerKey != null }
            val redLocked = (3 until 6).count { slots[it].status == SlotStatus.LOCKED && slots[it].brawlerKey != null }
            val lockedCount = blueLocked + redLocked

            // First Pick proven by locked picks (1-2-2-1 snake order), then locked for the draft.
            // Not while a slot is covered: the missing pick would "prove" the wrong team.
            val unknownSlot = analysis.picks.withIndex().any { (i, r) -> r.isHidden && slots[i].status != SlotStatus.LOCKED }
            if (!firstPickLockedByPick && !unknownSlot) {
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

        // A brawler cannot be both banned and picked, or picked twice.
        enforceUniqueness()

        return buildSnapshotIfMapReady()
    }

    /** The draft as it will most likely be in a moment. [sure]: the pick is made, only the second look at it is missing. */
    class Coming(val draft: DraftSnapshot, val sure: Boolean)

    /** To ask for the answer before it is needed; never shown, never a reason to change the draft itself. */
    val coming: Coming?
        get() {
            if (phase != DraftPhase.PICK) return null
            val now = buildSnapshotIfMapReady() ?: return null
            if (!now.fitsOrder) return null
            val team = now.currentTurnTeam ?: return null
            val places = if (team == TeamColor.BLUE) 0 until 3 else 3 until 6
            val made = places.firstNotNullOfOrNull { i ->
                pickVotes["p$i"]?.lastOrNull()?.takeIf { slots[i].status != SlotStatus.LOCKED }?.let { i to it.key }
            }
            val next = made ?: run {
                val key = selected(places) ?: return null
                places.first { slots[it].status == SlotStatus.HOVERING && slots[it].brawlerKey == key } to key
            }
            if (next.second in now.bluePicks || next.second in now.redPicks || next.second in now.bans) return null
            fun picks(places: IntRange) = places.mapNotNull { if (it == next.first) next.second else slots[it].brawlerKey?.takeIf { _ -> slots[it].status == SlotStatus.LOCKED } }
            val blue = picks(0 until 3)
            val red = picks(3 until 6)
            return Coming(now.copy(bluePicks = blue, redPicks = red, hoveringBlue = null, hoveringRed = null,
                phase = if (blue.size + red.size == 6) DraftPhase.FINISHED else DraftPhase.PICK).withOpenSlot(next.first), made != null)
        }

    // A compact list loses the empty place when the right-hand player locks first.
    // Only infer ownership if the occupied slots match the expected duo exactly.
    private fun DraftSnapshot.withOpenSlot(adding: Int? = null): DraftSnapshot {
        val first = if (firstPick == TeamColor.RED) 0 else 1
        fun filled(i: Int) = adding == i || slots[i].status == SlotStatus.LOCKED && slots[i].brawlerKey != null
        val open = first.takeIf {
            phase == DraftPhase.PICK && fitsOrder && currentTurnTeam == TeamColor.BLUE &&
                bluePicks.size == first + 1 && !isDoublePickTurn && !filled(first) && filled(first + 1) &&
                (0 until first).all(::filled)
        }
        return if (remainingBlueSlot == open) this else copy(remainingBlueSlot = open)
    }

    /** Something was seen once and waits for the second look: the next picture is worth more than usual. */
    val waitsForSecondLook: Set<String> get() = pickVotes.filterValues { it.isNotEmpty() }.keys + banVotes.filterValues { it.isNotEmpty() }.keys

    private fun buildSnapshotIfMapReady(): DraftSnapshot? {
        val map = currentMap ?: return null
        // Never with the map of the last draft: a wrong map means wrong suggestions. See [nameMissing].
        if (isMapOutdated) { outdatedFrames++; return null }
        val bluePicks = (0 until 3).mapNotNull { if (slots[it].status == SlotStatus.LOCKED) slots[it].brawlerKey else null }
        val redPicks = (3 until 6).mapNotNull { if (slots[it].status == SlotStatus.LOCKED) slots[it].brawlerKey else null }
        val hoveringBlue = selected(0 until 3)
        val hoveringRed = selected(3 until 6)
        val blueBans = (0 until 3).mapNotNull { if (banSlots[it].status == SlotStatus.LOCKED) banSlots[it].brawlerKey else null }
        val redBans = (3 until 6).mapNotNull { if (banSlots[it].status == SlotStatus.LOCKED) banSlots[it].brawlerKey else null }
        val uniqueBans = (blueBans + redBans).distinct()

        return DraftSnapshot(
            mapKey = map.key,
            mapName = map.name,
            mapRecognized = frameMapRecognized,
            modeKey = map.modeKey,
            phase = phase,
            firstPick = firstPick,
            bluePicks = bluePicks,
            redPicks = redPicks,
            bans = uniqueBans,
            blueBans = blueBans,
            redBans = redBans,
            hoveringBlue = hoveringBlue,
            hoveringRed = hoveringRed,
            order = if (phase == DraftPhase.FINISHED) proof.order(slots.map { it.brawlerKey.takeIf { _ -> it.status == SlotStatus.LOCKED } })?.takeIf { it.first == firstPick } else null,
        ).withOpenSlot()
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
        clearSlots()
        isMapOutdated = false
        outdatedFrames = 0
        weakMapKey = null
        awayFrames = 0
        banHeaderStreak = 0
        banPhaseStreak = 0
        emptyBoardStreak = 0
        openBoardStreak = 0
        nonDraftStreak = 0
        phase = DraftPhase.BAN
    }

    private companion object {
        /** The draft was away at least this long: a match was played, not only the preparation before it. */
        const val MATCH_FRAMES = 30
    }

    private fun pushVote(map: HashMap<String, MutableList<Vote>>, id: String, key: String, score: Float): List<Vote> {
        val hist = map.getOrPut(id) { mutableListOf() }
        hist.add(Vote(key, score))
        while (hist.size > 4) hist.removeAt(0)
        return hist
    }

    private fun updatePicks(readings: List<SlotReading>, immediate: Boolean) {
        if (readings.size != 6) return
        val alreadyLockedCount = slots.count { it.status == SlotStatus.LOCKED && it.brawlerKey != null }
        val visibleCheckmarksCount = readings.count { it.isLocked }
        // All checkmarks go at once when the draft closes.
        if (!immediate && visibleCheckmarksCount == 0 && readings.none { it.isHidden } && takeLastPick()) return
        // The game takes the checkmark away again: the brawler was only shown.
        lastPick?.let { (i, _, _) -> if (!readings[i].isLocked && !readings[i].isHidden) lastPick = null }

        for (i in 0 until 6) {
            val r = readings[i]
            val prev = slots[i]
            val id = "p$i"

            // Self-correction on locked slots: unlock after ≥ 3 frames without checkmark while still picking
            // (not when all checkmarks vanish at once = prep screen); replace a consistently different brawler.
            val prevKey = prev.brawlerKey
            unreadStreak[i] = if (r.isLocked && r.matchedKey == null && prevKey == null) unreadStreak[i] + 1 else 0
            if (prev.status == SlotStatus.LOCKED && prevKey != null) {
                if (r.isHidden) {
                    // The window lies on a pick we already know: it stays.
                    unlockMissCounts[i] = 0
                    continue
                }
                if (!immediate && !r.isLocked) {
                    val isGlobalCheckmarkDrop = alreadyLockedCount >= 2 && visibleCheckmarksCount == 0
                    if (phase != DraftPhase.FINISHED && alreadyLockedCount < 6 && !isGlobalCheckmarkDrop) {
                        unlockMissCounts[i]++
                        if (unlockMissCounts[i] >= 3) {
                            unlockMissCounts[i] = 0
                            otherReads[i] = null
                            pickVotes.remove(id)
                            val hoverKey = r.matchedKey
                            slots[i] = SlotState()
                            if (!r.isEmpty && hoverKey != null && r.matchScore >= 0.60f) select(i, hoverKey, r.matchScore)
                        }
                    }
                    continue
                }
                unlockMissCounts[i] = 0

                val freshKey = r.matchedKey
                if (freshKey != null) {
                    val streak = if (freshKey == prevKey) 0 else (otherReads[i]?.takeIf { it.first == freshKey }?.second ?: 0) + 1
                    otherReads[i] = if (streak == 0) null else freshKey to streak
                    if (freshKey == prevKey) {
                        if (r.matchScore > prev.confidence) slots[i] = SlotState(SlotStatus.LOCKED, prevKey, r.matchScore)
                        pickVotes.remove(id)
                    } else if (prev.confidence < 0.999f) {
                        if (immediate) {
                            if (r.matchScore >= prev.confidence + 0.05f) {
                                slots[i] = SlotState(SlotStatus.LOCKED, freshKey, r.matchScore)
                            }
                        } else {
                            val hist = pushVote(pickVotes, id, freshKey, r.matchScore)
                            val matching = hist.filter { it.key == freshKey }
                            val bestFresh = matching.maxOfOrNull { it.score } ?: r.matchScore
                            val needed = if (bestFresh >= 0.80f) 2 else 3
                            // A locked portrait does not change any more: what it shows five times in a row is right, even if
                            // it scores low. A moment read wrongly with a high score used to stay for the whole draft.
                            if (streak >= 5 || matching.size >= needed && (bestFresh >= 0.72f || bestFresh >= prev.confidence + 0.06f)) {
                                slots[i] = SlotState(SlotStatus.LOCKED, freshKey, bestFresh)
                                proof.giveUp()
                                otherReads[i] = null
                                pickVotes.remove(id)
                            }
                        }
                    }
                }
                continue
            }

            unlockMissCounts[i] = 0

            if (r.isEmpty) {
                if (immediate || prev.status == SlotStatus.HOVERING) slots[i] = SlotState()
                pickVotes.remove(id)
                continue
            }

            // Another brawler is selected, but which one cannot be read: the last one must not stay with its rating
            // (one bad frame while the portrait slides in is normal), nor be locked in its place.
            if (!immediate && prev.status == SlotStatus.HOVERING && (r.matchedKey == null || (!r.isLocked && r.matchScore < 0.60f))) {
                if (++staleSelection[i] >= 3) {
                    staleSelection[i] = 0
                    slots[i] = SlotState()
                }
                pickVotes.remove(id)
                continue
            }

            val newStatus = if (r.isLocked) SlotStatus.LOCKED else SlotStatus.HOVERING
            // A pick that cannot be read stays open. The brawler selected before may be another one (Mina tapped,
            // Sprout locked), and an unreadable frame must never confirm a frame that still showed it.
            val key = r.matchedKey

            if (immediate) {
                slots[i] = SlotState(newStatus, key, r.matchScore)
                continue
            }

            val resolvedKey = key ?: continue

            if (newStatus == SlotStatus.HOVERING) {
                // Switching hovered brawlers never locks a stale brawler.
                pickVotes.remove(id)
                if (r.matchScore >= 0.60f) select(i, resolvedKey, r.matchScore)
                continue
            }

            // The game leaves the draft < 1 s after the last pick: one look is kept and counts once the draft closes.
            if (alreadyLockedCount == 5 && r.matchScore >= 0.72f) lastPick = Triple(i, resolvedKey, r.matchScore)

            // Every pick needs two looks, the last one too: a brawler that was only shown counted as picked.
            val history = pushVote(pickVotes, id, resolvedKey, r.matchScore)
            val matching = history.filter { it.key == resolvedKey }
            val scoreSum = matching.sumOf { it.score.toDouble() }
            if (matching.size >= 2 && scoreSum >= 0.88) {
                val bestScore = matching.maxOfOrNull { it.score } ?: r.matchScore
                slots[i] = SlotState(SlotStatus.LOCKED, resolvedKey, bestScore)
                pickVotes.remove(id)
            }
        }
    }

    /** Locks the last pick that was seen once. False when there is none. */
    private fun takeLastPick(): Boolean {
        val (i, key, score) = lastPick ?: return false
        lastPick = null
        if (phase != DraftPhase.PICK || slots[i].status == SlotStatus.LOCKED || slots.count { it.status == SlotStatus.LOCKED && it.brawlerKey != null } != 5) return false
        slots[i] = SlotState(SlotStatus.LOCKED, key, score)
        pickVotes.remove("p$i")
        return true
    }

    /** The draft counted as finished, but five checkmarks still stand and the sixth place shows a brawler without one. */
    private fun isTakenBack(readings: List<SlotReading>): Boolean {
        val i = readings.indices.singleOrNull { !readings[it].isLocked }
        val r = i?.let { readings[it] }
        val key = r?.matchedKey
        if (readings.size != 6 || r == null || key == null || r.isEmpty || r.isHidden || r.matchScore < 0.72f || slots[i].confidence >= 0.999f) {
            reopened = null
            return false
        }
        val count = (reopened?.takeIf { it.first == i }?.second ?: 0) + 1
        reopened = i to count
        if (count < 3) return false
        reopened = null
        lastPick = null
        pickVotes.remove("p$i")
        otherReads[i] = null
        slots[i] = SlotState()
        proof.forget(i)
        phase = DraftPhase.PICK
        select(i, key, r.matchScore)
        return true
    }

    private fun updateBans(readings: List<BanReading>, immediate: Boolean) {
        if (readings.size != 6) return
        for (i in 0 until 6) {
            val r = readings[i]
            val prev = banSlots[i]
            val key = r.matchedKey
            val id = "b$i"
            // A ban never goes away again: a place that stays empty in the ban phase was read wrongly.
            val gone = phase == DraftPhase.BAN && r.isEmpty && !r.isHidden && prev.brawlerKey != null && !immediate
            emptyBanStreak[i] = if (gone) emptyBanStreak[i] + 1 else 0
            if (emptyBanStreak[i] >= 5) {
                banSlots[i] = SlotState()
                banVotes.remove(id)
                emptyBanStreak[i] = 0
                continue
            }
            if (!r.hasSymbol || key == null) continue

            // Self-correction on locked bans: replace a wrong ban once 3 frames agree (≥ 0.78).
            val prevKey = prev.brawlerKey
            if (prev.status == SlotStatus.LOCKED && prevKey != null) {
                if (prevKey == key) {
                    if (r.matchScore > prev.confidence) banSlots[i] = SlotState(SlotStatus.LOCKED, key, r.matchScore)
                    banVotes.remove(id)
                    continue
                }
                if (prev.confidence >= 0.999f) continue
                if (immediate) {
                    if (r.matchScore >= prev.confidence + 0.06f) banSlots[i] = SlotState(SlotStatus.LOCKED, key, r.matchScore)
                    continue
                }
                val hist = pushVote(banVotes, id, key, r.matchScore)
                val matching = hist.filter { it.key == key }
                val bestFresh = matching.maxOfOrNull { it.score } ?: r.matchScore
                if (matching.size >= 3 && bestFresh >= 0.78f) {
                    banSlots[i] = SlotState(SlotStatus.LOCKED, key, bestFresh)
                    banVotes.remove(id)
                }
                continue
            }

            if (immediate) {
                banSlots[i] = SlotState(SlotStatus.LOCKED, key, r.matchScore)
                banVotes.remove(id)
                continue
            }

            // ≥ 2 confirmed frames before locking any ban.
            val history = pushVote(banVotes, id, key, r.matchScore)
            val matching = history.filter { it.key == key }
            val scoreSum = matching.sumOf { it.score.toDouble() }
            if (matching.size >= 2 && scoreSum >= 1.36) {
                val bestScore = matching.maxOfOrNull { it.score } ?: r.matchScore
                banSlots[i] = SlotState(SlotStatus.LOCKED, key, bestScore)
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
                    slots[prevIdx].brawlerKey = null
                    bestPickSlotForKey[k] = i
                } else {
                    slots[i].brawlerKey = null
                }
            } else {
                bestPickSlotForKey[k] = i
            }
        }

        val usedKeys = HashSet<String>(bestPickSlotForKey.keys)
        for (i in 0 until 6) {
            val bk = banSlots[i].brawlerKey ?: continue
            val pickIdx = bestPickSlotForKey[bk]
            if (pickIdx != null) {
                if (slots[pickIdx].confidence >= banSlots[i].confidence) {
                    banSlots[i].brawlerKey = null
                } else {
                    slots[pickIdx].brawlerKey = null
                    usedKeys.add(bk)
                }
            } else {
                usedKeys.add(bk)
            }
        }
        // Clear any hovering slot that duplicates a locked pick or ban.
        for (i in 0 until 6) {
            val hk = slots[i].brawlerKey
            if (slots[i].status == SlotStatus.HOVERING && hk != null && hk in usedKeys) slots[i] = SlotState()
        }
    }
}
