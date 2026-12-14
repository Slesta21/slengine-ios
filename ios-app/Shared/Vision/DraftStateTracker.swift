import Foundation

/// Temporal stabilizer and draft state machine ported from `lvAuswerten` / `lvGlaetten` in `live-ui.js`.
/// Filters single-frame glitches in live ReplayKit streams while supporting immediate single-shot mode for screenshots.
final class DraftStateTracker {
    private var currentMap: DraftMapInfo?
    private var mapCandidateKey: String?
    private var mapCandidateCount: Int = 0

    private var phase: DraftPhase = .none
    private var firstPick: TeamColor = .blue
    private var firstPickConfirmed = false
    /// Once First Pick is mathematically proven by actual locked picks (Pick 1, or 2-vs-1 at Pick 3),
    /// NEVER let noisy digit OCR flip First Pick mid-draft!
    private var firstPickLockedByPick = false
    private var fpCandidate: TeamColor?
    private var fpCandidateCount: Int = 0

    // 6 pick slots (0..2 = Blue, 3..5 = Red) + score-weighted 4-frame sliding vote history
    private var slots: [DraftSlotState] = Array(repeating: .empty, count: 6)
    private var pickVotes: [String: [(key: String, score: Float)]] = [:]
    private var unlockMissCounts: [Int] = Array(repeating: 0, count: 6)

    // 6 ban slots (0..2 = Blue, 3..5 = Red) + score-weighted 4-frame sliding vote history
    private var banSlots: [DraftSlotState] = Array(repeating: .empty, count: 6)
    private var banVotes: [String: [(key: String, score: Float)]] = [:]

    private var nonDraftStreak: Int = 0
    private var banPhaseStreak: Int = 0
    private var emptyBoardStreak: Int = 0

    func reset() {
        currentMap = nil
        mapCandidateKey = nil
        mapCandidateCount = 0
        phase = .none
        firstPick = .blue
        firstPickConfirmed = false
        firstPickLockedByPick = false
        fpCandidate = nil
        fpCandidateCount = 0
        slots = Array(repeating: .empty, count: 6)
        pickVotes.removeAll()
        unlockMissCounts = Array(repeating: 0, count: 6)
        banSlots = Array(repeating: .empty, count: 6)
        banVotes.removeAll()
        nonDraftStreak = 0
        banPhaseStreak = 0
        emptyBoardStreak = 0
    }

    /// Processes one analyzed frame + optional Vision OCR map match.
    /// Returns a `DraftSnapshot` whenever a valid draft with a recognized map is active.
    func update(
        analysis: FrameAnalysisResult,
        mapResult: MapRecognitionResult?,
        immediate: Bool = false,
        blueOverrides: [String?] = [],
        redOverrides: [String?] = [],
        banOverrides: [String?] = []
    ) -> DraftSnapshot? {
        // Transient ~1s bright screen flash: freeze ALL tracker state & counters completely (never wipe or vote on glare!)
        if analysis.isTransientFlash {
            return buildSnapshotIfMapReady()
        }

        guard analysis.isDraftScreen else {
            nonDraftStreak += 1
            // Keep a completed 6-pick draft (`phase == .finished`) intact while the match is playing.
            // Require >= 48 consecutive non-draft frames (~8+s) before resetting an incomplete draft so
            // 1–4s bright flashes, animations, or overlay transitions NEVER chop off or restart a draft!
            if nonDraftStreak >= 48 && phase != .finished {
                reset()
            } else if nonDraftStreak >= 32 && phase != .none && phase != .finished {
                if slots.allSatisfy({ $0.status == .empty }) && banSlots.allSatisfy({ $0.status == .empty }) {
                    phase = .none
                }
            }
            return nil
        }

        nonDraftStreak = 0

        // 1) Update map (instant 1-frame initial lock; fast 2–3 frame confirmation when switching to a new map!)
        if let mr = mapResult {
            if immediate {
                if let existing = currentMap, existing.key != mr.map.key, hasDraftContent() {
                    resetForNewDraft(newMap: mr.map)
                } else {
                    currentMap = mr.map
                }
            } else {
                let isSwitchingActiveDraft = (currentMap != nil && currentMap!.key != mr.map.key && hasDraftContent())
                if isSwitchingActiveDraft {
                    // Protect against 1-frame glare misreads while switching cleanly in ~1.1–1.6s on genuine new maps!
                    let neededFrames = hasLockedPicks() ? 3 : 2
                    let minConf = hasLockedPicks() ? 0.75 : 0.70
                    if mr.confidence >= minConf {
                        if mapCandidateKey == mr.map.key {
                            mapCandidateCount += 1
                        } else {
                            mapCandidateKey = mr.map.key
                            mapCandidateCount = 1
                        }
                        if mapCandidateCount >= neededFrames {
                            resetForNewDraft(newMap: mr.map)
                        }
                    } else {
                        mapCandidateKey = nil
                        mapCandidateCount = 0
                    }
                } else {
                    // Fast 1-frame initial map lock for clear OCR / vector hits (`>= 0.64`)
                    let required = mr.confidence >= 0.64 ? 1 : 2
                    if mapCandidateKey == mr.map.key {
                        mapCandidateCount += 1
                    } else {
                        mapCandidateKey = mr.map.key
                        mapCandidateCount = 1
                    }
                    if mapCandidateCount >= required {
                        currentMap = mr.map
                        mapCandidateKey = nil
                        mapCandidateCount = 0
                    }
                }
            }
        }

        // 2) Update First Pick detection (NEVER flips once locked by actual picks!)
        if let detectedFP = analysis.detectedFirstPick, !firstPickLockedByPick {
            if immediate {
                firstPick = detectedFP
                firstPickConfirmed = true
            } else {
                if fpCandidate == detectedFP {
                    fpCandidateCount += 1
                } else {
                    fpCandidate = detectedFP
                    fpCandidateCount = 1
                }
                // Require 3 steady frames for initial FP lock, or 5 steady frames to change before Pick 1
                let needed = firstPickConfirmed ? 5 : 3
                if fpCandidateCount >= needed {
                    firstPick = detectedFP
                    firstPickConfirmed = true
                }
            }
        }

        // 3) Phase handling: Ban phase vs Pick phase
        if analysis.isBanPhase {
            banPhaseStreak += 1
            if (phase == .pick || phase == .finished) && hasLockedPicks() {
                // CRITICAL GUARD: When picks are already locked, brief bright flashes can momentarily drop
                // checkmark green & make `isBanPhase` flicker true. NEVER flip `phase = .ban` or wipe picks
                // until >= 18 consecutive Ban-Phase frames (~3.0s) confirm a genuinely new draft!
                if immediate || banPhaseStreak >= 18 {
                    let keepMap = currentMap
                    resetForNewDraft(newMap: keepMap)
                    phase = .ban
                    updateBans(from: analysis.bans, immediate: immediate)
                }
            } else {
                phase = .ban
                updateBans(from: analysis.bans, immediate: immediate)
            }
        } else if analysis.isPickPhase {
            banPhaseStreak = 0
            // CRITICAL: Once all 6 picks are locked (`phase == .finished`), FREEZE the completed draft!
            // Post-draft Prep/Loadout frames remove checkmarks & shift UI — never wipe picks or drop out of `.finished`
            // until a genuine new map or sustained Ban Phase (`banPhaseStreak >= 18`) starts a new draft!
            if phase == .finished && !immediate {
                applyManualOverrides(blueOverrides: blueOverrides, redOverrides: redOverrides, banOverrides: banOverrides)
                enforceUniqueness()
                return buildSnapshotIfMapReady()
            }
            // Require 20 sustained empty-board frames (~3.4s) before resetting incomplete locked picks (immune to 1–2s screen flashes!)
            if !immediate && hasLockedPicks() && analysis.picks.count == 6 && analysis.picks.allSatisfy({ $0.isEmpty }) {
                emptyBoardStreak += 1
                if emptyBoardStreak >= 20 {
                    let keepMap = currentMap
                    resetForNewDraft(newMap: keepMap)
                    phase = .pick
                }
            } else {
                emptyBoardStreak = 0
            }
            updateBans(from: analysis.bans, immediate: immediate)
            updatePicks(from: analysis.picks, immediate: immediate)
            applyManualOverrides(blueOverrides: blueOverrides, redOverrides: redOverrides, banOverrides: banOverrides)

            let blueLocked = slots.prefix(3).filter { $0.status == .locked && $0.brawlerKey != nil }.count
            let redLocked = slots.suffix(3).filter { $0.status == .locked && $0.brawlerKey != nil }.count
            let lockedCount = blueLocked + redLocked

            // Mathematical First-Pick Proof from actual locked picks (`1-2-2-1` snake order):
            // Once proven by locked picks, permanently lock `firstPickLockedByPick = true` so it NEVER flips mid-draft!
            if !firstPickLockedByPick {
                if blueLocked == 1 && redLocked == 0 {
                    firstPick = .blue
                    firstPickConfirmed = true
                    firstPickLockedByPick = true
                } else if redLocked == 1 && blueLocked == 0 {
                    firstPick = .red
                    firstPickConfirmed = true
                    firstPickLockedByPick = true
                } else if blueLocked == 2 && redLocked == 1 {
                    firstPick = .red
                    firstPickConfirmed = true
                    firstPickLockedByPick = true
                } else if redLocked == 2 && blueLocked == 1 {
                    firstPick = .blue
                    firstPickConfirmed = true
                    firstPickLockedByPick = true
                } else if blueLocked == 3 && redLocked == 2 {
                    firstPick = .blue
                    firstPickConfirmed = true
                    firstPickLockedByPick = true
                } else if redLocked == 3 && blueLocked == 2 {
                    firstPick = .red
                    firstPickConfirmed = true
                    firstPickLockedByPick = true
                }
            }
            phase = lockedCount >= 6 ? .finished : .pick
        }

        if phase == .ban {
            applyManualOverrides(blueOverrides: blueOverrides, redOverrides: redOverrides, banOverrides: banOverrides)
        }

        // Deduplicate: a brawler cannot be both banned and picked, or picked twice
        enforceUniqueness()

        return buildSnapshotIfMapReady()
    }

    private func buildSnapshotIfMapReady() -> DraftSnapshot? {
        guard let map = currentMap else { return nil }

        let bluePicks = slots.prefix(3).compactMap { slot -> String? in
            slot.status == .locked ? slot.brawlerKey : nil
        }
        let redPicks = slots.suffix(3).compactMap { slot -> String? in
            slot.status == .locked ? slot.brawlerKey : nil
        }
        let hoveringBlue = slots.prefix(3).first(where: { $0.status == .hovering && $0.brawlerKey != nil })?.brawlerKey
        let hoveringRed = slots.suffix(3).first(where: { $0.status == .hovering && $0.brawlerKey != nil })?.brawlerKey

        let blueBans = banSlots.prefix(3).compactMap { slot -> String? in
            slot.status == .locked ? slot.brawlerKey : nil
        }
        let redBans = banSlots.suffix(3).compactMap { slot -> String? in
            slot.status == .locked ? slot.brawlerKey : nil
        }
        var uniqueBans: [String] = []
        for k in (blueBans + redBans) where !uniqueBans.contains(k) {
            uniqueBans.append(k)
        }

        return DraftSnapshot(
            mapKey: map.key,
            mapName: map.name,
            modeKey: map.modeKey,
            phase: phase,
            firstPick: firstPick,
            bluePicks: bluePicks,
            redPicks: redPicks,
            bans: uniqueBans,
            blueBans: blueBans,
            redBans: redBans,
            hoveringBlue: hoveringBlue,
            hoveringRed: hoveringRed
        )
    }

    var currentMapInfo: DraftMapInfo? { currentMap }

    /// True when a different map was just detected and needs fast verification frames (~0.55s) to switch cleanly.
    var hasPendingMapSwitch: Bool {
        guard let cur = currentMap, let cand = mapCandidateKey else { return false }
        return cand != cur.key && mapCandidateCount > 0
    }

    /// High-confidence confirmed picks (by slot index) & bans for constraint propagation in `DraftFrameAnalyzer`.
    /// Only exports rock-solid locks (`>= 0.78` picks, `>= 0.82` bans) so borderline guesses never exclude true brawlers!
    var confirmedExclusions: (picksBySlot: [Int: String], bans: Set<String>) {
        var picksMap: [Int: String] = [:]
        for i in 0..<6 {
            let s = slots[i]
            if s.status == .locked, s.confidence >= 0.78, let k = s.brawlerKey {
                picksMap[i] = k
            }
        }
        var banSet = Set<String>()
        for i in 0..<6 {
            let b = banSlots[i]
            if b.status == .locked, b.confidence >= 0.82, let k = b.brawlerKey {
                banSet.insert(k)
            }
        }
        return (picksMap, banSet)
    }

    /// Live preview of currently recognized picks, bans & hovers even while Map OCR is still locking on Frame 1.
    var currentPreviewSlots: (
        phase: DraftPhase,
        firstPick: TeamColor,
        bluePicks: [String],
        redPicks: [String],
        bans: [String],
        blueBans: [String],
        redBans: [String],
        hoveringBlue: String?,
        hoveringRed: String?
    ) {
        let bluePicks = slots.prefix(3).compactMap { $0.status == .locked ? $0.brawlerKey : nil }
        let redPicks = slots.suffix(3).compactMap { $0.status == .locked ? $0.brawlerKey : nil }
        let hoveringBlue = slots.prefix(3).first(where: { $0.status == .hovering && $0.brawlerKey != nil })?.brawlerKey
        let hoveringRed = slots.suffix(3).first(where: { $0.status == .hovering && $0.brawlerKey != nil })?.brawlerKey
        let blueBans = banSlots.prefix(3).compactMap { $0.status == .locked ? $0.brawlerKey : nil }
        let redBans = banSlots.suffix(3).compactMap { $0.status == .locked ? $0.brawlerKey : nil }
        var uniqueBans: [String] = []
        for k in (blueBans + redBans) where !uniqueBans.contains(k) { uniqueBans.append(k) }
        return (phase, firstPick, bluePicks, redPicks, uniqueBans, blueBans, redBans, hoveringBlue, hoveringRed)
    }

    private func hasDraftContent() -> Bool {
        hasLockedPicks() || banSlots.contains { $0.brawlerKey != nil }
    }

    private func hasLockedPicks() -> Bool {
        slots.contains { $0.status == .locked && $0.brawlerKey != nil }
    }

    private func resetForNewDraft(newMap: DraftMapInfo?) {
        currentMap = newMap
        mapCandidateKey = nil
        mapCandidateCount = 0
        firstPickConfirmed = false
        firstPickLockedByPick = false
        fpCandidate = nil
        fpCandidateCount = 0
        slots = Array(repeating: .empty, count: 6)
        pickVotes.removeAll()
        unlockMissCounts = Array(repeating: 0, count: 6)
        banSlots = Array(repeating: .empty, count: 6)
        banVotes.removeAll()
        banPhaseStreak = 0
        emptyBoardStreak = 0
        nonDraftStreak = 0
        phase = .ban
    }

    /// Applies user-edited slots synced from the main app so vision never overwrites manual fixes mid-draft.
    private func applyManualOverrides(blueOverrides: [String?], redOverrides: [String?], banOverrides: [String?]) {
        for i in 0..<min(3, blueOverrides.count) {
            if let key = blueOverrides[i], !key.isEmpty {
                slots[i] = DraftSlotState(status: .locked, brawlerKey: key, confidence: 1.0)
                pickVotes.removeValue(forKey: "p\(i)")
            }
        }
        for i in 0..<min(3, redOverrides.count) {
            if let key = redOverrides[i], !key.isEmpty {
                slots[3 + i] = DraftSlotState(status: .locked, brawlerKey: key, confidence: 1.0)
                pickVotes.removeValue(forKey: "p\(3 + i)")
            }
        }
        for i in 0..<min(6, banOverrides.count) {
            if let key = banOverrides[i], !key.isEmpty {
                banSlots[i] = DraftSlotState(status: .locked, brawlerKey: key, confidence: 1.0)
                banVotes.removeValue(forKey: "b\(i)")
            }
        }
    }

    private func updatePicks(from readings: [SlotReading], immediate: Bool) {
        guard readings.count == 6 else { return }
        let alreadyLockedCount = slots.filter { $0.status == .locked && $0.brawlerKey != nil }.count
        let visibleCheckmarksCount = readings.filter { $0.isLocked }.count

        for i in 0..<6 {
            let r = readings[i]
            let prev = slots[i]
            let id = "p\(i)"

            // Continuous self-correction on locked slots:
            // 1) If checkmark disappears for >= 3 consecutive frames while STILL actively picking (NOT during end-of-draft
            //    Prep/Loadout transition where all checkmarks vanish at once!), unlock back to hovering/empty!
            // 2) If a different brawler is consistently recognized on the locked portrait (2 frames >= 0.80 or 3 frames), replace it!
            if prev.status == .locked, let prevKey = prev.brawlerKey {
                if !immediate && !r.isLocked {
                    // Never unlock picks once the draft is finished or when ALL checkmarks disappear simultaneously (Prep/Loadout screen!)
                    let isGlobalCheckmarkDrop = (alreadyLockedCount >= 2 && visibleCheckmarksCount == 0)
                    if phase != .finished && alreadyLockedCount < 6 && !isGlobalCheckmarkDrop {
                        unlockMissCounts[i] += 1
                        if unlockMissCounts[i] >= 3 {
                            unlockMissCounts[i] = 0
                            pickVotes.removeValue(forKey: id)
                            if !r.isEmpty, let hoverKey = r.matchedKey, r.matchScore >= 0.60 {
                                slots[i] = DraftSlotState(status: .hovering, brawlerKey: hoverKey, confidence: r.matchScore)
                            } else {
                                slots[i] = .empty
                            }
                        }
                    }
                    continue
                }
                unlockMissCounts[i] = 0

                if let freshKey = r.matchedKey {
                    if freshKey == prevKey {
                        if r.matchScore > prev.confidence {
                            slots[i] = DraftSlotState(status: .locked, brawlerKey: prevKey, confidence: r.matchScore)
                        }
                        pickVotes.removeValue(forKey: id)
                    } else if prev.confidence < 0.999 {
                        // Never overwrite manual user overrides (confidence == 1.0), but always allow real vision self-correction!
                        if immediate {
                            if r.matchScore >= prev.confidence + 0.05 {
                                slots[i] = DraftSlotState(status: .locked, brawlerKey: freshKey, confidence: r.matchScore)
                            }
                        } else {
                            var hist = pickVotes[id] ?? []
                            hist.append((freshKey, r.matchScore))
                            if hist.count > 4 { hist.removeFirst(hist.count - 4) }
                            pickVotes[id] = hist
                            let matching = hist.filter { $0.key == freshKey }
                            let bestFresh = matching.map(\.score).max() ?? r.matchScore
                            let needed = bestFresh >= 0.80 ? 2 : 3
                            if matching.count >= needed && (bestFresh >= 0.72 || bestFresh >= prev.confidence + 0.06) {
                                slots[i] = DraftSlotState(status: .locked, brawlerKey: freshKey, confidence: bestFresh)
                                pickVotes.removeValue(forKey: id)
                            }
                        }
                    }
                }
                continue
            }

            unlockMissCounts[i] = 0

            if r.isEmpty {
                if immediate || prev.status == .hovering {
                    slots[i] = .empty
                }
                pickVotes.removeValue(forKey: id)
                continue
            }

            let newStatus: SlotStatus = r.isLocked ? .locked : .hovering
            // If newly locked without fresh match, carry over previous hovered key only if confident
            let key = r.matchedKey ?? (newStatus == .locked && prev.confidence >= 0.68 ? prev.brawlerKey : nil)

            if immediate {
                slots[i] = DraftSlotState(status: newStatus, brawlerKey: key, confidence: r.matchScore)
                continue
            }

            guard let resolvedKey = key else { continue }

            if newStatus == .hovering {
                // Reset any stray lock votes while hovering so switching hovered brawlers never locks a stale brawler!
                pickVotes.removeValue(forKey: id)
                if r.matchScore >= 0.60 {
                    slots[i] = DraftSlotState(status: .hovering, brawlerKey: resolvedKey, confidence: r.matchScore)
                }
                continue
            }

            // Final 6th pick fast-lock: Brawl Stars transitions from Pick 6 to the Prep/Loadout screen in <1s!
            // If 5 picks are already locked and Pick 6 has a clear checkmark + confident portrait (>= 0.72), lock immediately!
            if alreadyLockedCount == 5 && r.matchScore >= 0.72 {
                slots[i] = DraftSlotState(status: .locked, brawlerKey: resolvedKey, confidence: r.matchScore)
                pickVotes.removeValue(forKey: id)
                continue
            }

            // Always require >= 2 confirmed locked frames for Picks 1–5 in live mode (no 1-frame hover-bleed lock!)
            var history = pickVotes[id] ?? []
            history.append((resolvedKey, r.matchScore))
            if history.count > 4 { history.removeFirst(history.count - 4) }
            pickVotes[id] = history
            let matching = history.filter { $0.key == resolvedKey }
            let scoreSum = matching.reduce(Float(0)) { $0 + $1.score }
            if matching.count >= 2 && scoreSum >= 0.88 {
                let bestScore = matching.map(\.score).max() ?? r.matchScore
                slots[i] = DraftSlotState(status: .locked, brawlerKey: resolvedKey, confidence: bestScore)
                pickVotes.removeValue(forKey: id)
            }
        }
    }

    private func updateBans(from readings: [BanReading], immediate: Bool) {
        guard readings.count == 6 else { return }
        for i in 0..<6 {
            let r = readings[i]
            let prev = banSlots[i]
            guard r.isLocked, let key = r.matchedKey else { continue }
            let id = "b\(i)"

            // Continuous self-correction on already-locked bans:
            // Never overwrite manual user overrides (1.0), but replace any wrong ban once 3 confirmed frames agree (>= 0.78)!
            if prev.status == .locked, let prevKey = prev.brawlerKey {
                if prevKey == key {
                    if r.matchScore > prev.confidence {
                        banSlots[i] = DraftSlotState(status: .locked, brawlerKey: key, confidence: r.matchScore)
                    }
                    banVotes.removeValue(forKey: id)
                    continue
                }
                if prev.confidence >= 0.999 {
                    continue
                }
                if immediate {
                    if r.matchScore >= prev.confidence + 0.06 {
                        banSlots[i] = DraftSlotState(status: .locked, brawlerKey: key, confidence: r.matchScore)
                    }
                    continue
                }
                var hist = banVotes[id] ?? []
                hist.append((key, r.matchScore))
                if hist.count > 4 { hist.removeFirst(hist.count - 4) }
                banVotes[id] = hist
                let matching = hist.filter { $0.key == key }
                let bestFresh = matching.map(\.score).max() ?? r.matchScore
                if matching.count >= 3 && bestFresh >= 0.78 {
                    banSlots[i] = DraftSlotState(status: .locked, brawlerKey: key, confidence: bestFresh)
                    banVotes.removeValue(forKey: id)
                }
                continue
            }

            if immediate {
                banSlots[i] = DraftSlotState(status: .locked, brawlerKey: key, confidence: r.matchScore)
                banVotes.removeValue(forKey: id)
                continue
            }

            // Always require >= 2 confirmed frames in live mode before locking any ban (eliminates 1-frame ban glitches!)
            var history = banVotes[id] ?? []
            history.append((key, r.matchScore))
            if history.count > 4 { history.removeFirst(history.count - 4) }
            banVotes[id] = history
            let matching = history.filter { $0.key == key }
            let scoreSum = matching.reduce(Float(0)) { $0 + $1.score }
            if matching.count >= 2 && scoreSum >= 1.36 {
                let bestScore = matching.map(\.score).max() ?? r.matchScore
                banSlots[i] = DraftSlotState(status: .locked, brawlerKey: key, confidence: bestScore)
                banVotes.removeValue(forKey: id)
            }
        }
    }

    private func enforceUniqueness() {
        var bestPickSlotForKey: [String: Int] = [:]
        for i in 0..<6 {
            let s = slots[i]
            guard s.status == .locked, let k = s.brawlerKey else { continue }
            if let prevIdx = bestPickSlotForKey[k] {
                if s.confidence > slots[prevIdx].confidence {
                    slots[prevIdx].brawlerKey = nil
                    bestPickSlotForKey[k] = i
                } else {
                    slots[i].brawlerKey = nil
                }
            } else {
                bestPickSlotForKey[k] = i
            }
        }

        var usedKeys = Set<String>(bestPickSlotForKey.keys)
        for i in 0..<6 {
            guard let bk = banSlots[i].brawlerKey else { continue }
            if let pickIdx = bestPickSlotForKey[bk] {
                if slots[pickIdx].confidence >= banSlots[i].confidence {
                    banSlots[i].brawlerKey = nil
                } else {
                    slots[pickIdx].brawlerKey = nil
                    usedKeys.remove(bk)
                    usedKeys.insert(bk)
                }
            } else {
                usedKeys.insert(bk)
            }
        }
        // Clear any hovering slot that duplicates an already-locked pick or ban
        for i in 0..<6 {
            if slots[i].status == .hovering, let hk = slots[i].brawlerKey, usedKeys.contains(hk) {
                slots[i] = .empty
            }
        }
    }
}
