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
    private var lastPreview = [String?](repeating: nil, count: 3)
    private var blueIntents = [String?](repeating: nil, count: 3)
    private var unlockMissCounts: [Int] = Array(repeating: 0, count: 6)
    /// Another brawler read on a locked pick, and how often in a row (the locked one never in between).
    private var otherReads: [(key: String, count: Int)?] = Array(repeating: nil, count: 6)

    // 6 ban slots (0..2 = Blue, 3..5 = Red) + score-weighted 4-frame sliding vote history
    private var banSlots: [DraftSlotState] = Array(repeating: .empty, count: 6)
    private var banVotes: [String: [(key: String, score: Float)]] = [:]

    private var nonDraftStreak: Int = 0
    private var banPhaseStreak: Int = 0
    private var emptyBoardStreak: Int = 0

    var isFinished: Bool { phase == .finished }
    /// The own place in the blue team (0..2), once it is known.
    var mySlot: Int?
    /// Frames in a row in which something else was selected that could not be read.
    private var staleSelection: [Int] = Array(repeating: 0, count: 6)
    /// When the selection in a place last changed (a running number).
    private var selectedAt: [Int] = Array(repeating: 0, count: 6)
    private var selections = 0
    private var emptyBanStreak: [Int] = Array(repeating: 0, count: 6)
    /// The last pick, seen once with its checkmark. The draft often closes before a second look is possible.
    private var lastPick: (place: Int, key: String, score: Float)?
    /// Pictures in a row in which the game still lets choose the pick that finished the draft.
    private var reopened: (place: Int, count: Int)?

    /// A new draft began and its map was not read yet; until then `currentMapInfo` is the map of the last one.
    private(set) var isMapOutdated = false
    /// Map of the last reading, sure or not.
    private var weakMapKey: String?
    private var outdatedFrames = 0
    /// How long the draft was off the screen before this ban phase (someone left, lobby, a fight).
    private var awayFrames = 0
    private var banHeaderStreak = 0

    /// With picks on the board: is this ban phase a new draft? The yellow "BAN A BRAWLER" is proof. Without it, it may
    /// be the "Final preparation" after the last pick, which looks the same but for the headline.
    private var isNewDraft: Bool {
        if phase == .finished { return banHeaderStreak >= 3 || (awayFrames >= 30 && banPhaseStreak >= 18) }
        if awayFrames >= 6 { return banHeaderStreak >= 3 || banPhaseStreak >= 18 }
        return banPhaseStreak >= 18 // in a running draft one picture may flicker
    }

    private func select(_ i: Int, _ key: String, _ score: Float) {
        if slots[i].status != .hovering || slots[i].brawlerKey != key {
            selections += 1
            selectedAt[i] = selections
        }
        staleSelection[i] = 0
        slots[i] = DraftSlotState(status: .hovering, brawlerKey: key, confidence: score)
    }

    /// In a double pick two teammates select at once: the own place counts, otherwise the last change.
    private func selected(_ places: Range<Int>) -> String? {
        let open = places.filter { slots[$0].status == .hovering && slots[$0].brawlerKey != nil }
        let place = open.first { $0 == mySlot } ?? open.max { selectedAt[$0] < selectedAt[$1] }
        return place.flatMap { slots[$0].brawlerKey }
    }

    private func clearSlots() {
        clearIntents()
        slots = Array(repeating: .empty, count: 6)
        pickVotes.removeAll()
        unlockMissCounts = Array(repeating: 0, count: 6)
        otherReads = Array(repeating: nil, count: 6)
        staleSelection = Array(repeating: 0, count: 6)
        lastPick = nil
        reopened = nil
        banSlots = Array(repeating: .empty, count: 6)
        banVotes.removeAll()
        emptyBanStreak = Array(repeating: 0, count: 6)
        isMapOutdated = false
        outdatedFrames = 0
        weakMapKey = nil
        awayFrames = 0
        banHeaderStreak = 0
    }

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
        clearSlots()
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

        if !immediate, !analysis.isDraftScreen || analysis.isBanPhase, takeLastPick() {
            phase = .finished
            enforceUniqueness()
            return buildSnapshotIfMapReady()
        }

        guard analysis.isDraftScreen else {
            nonDraftStreak += 1
            // Without a map there was no draft: the red "Exit" of the player search was once read as three bans of
            // the enemy, which then stood in the real draft.
            if nonDraftStreak >= 3 && currentMap == nil {
                reset()
                return nil
            }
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

        awayFrames = max(awayFrames, nonDraftStreak)
        banHeaderStreak = analysis.isBanPhase && analysis.hasBanHeader ? banHeaderStreak + 1 : 0
        nonDraftStreak = 0
        // A close call counts only when it comes twice in a row: one alone kept the map of the last draft for the new one.
        let firmMap = mapResult.flatMap { $0.confidence >= 0.64 || weakMapKey == $0.map.key ? $0.map : nil }
        if let mr = mapResult { weakMapKey = mr.map.key }
        if let firmMap {
            if isMapOutdated { currentMap = firmMap; mapCandidateKey = nil; mapCandidateCount = 0 }
            isMapOutdated = false
        }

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
                    } // A close call in between says nothing against the map that was read clearly.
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
                // Brief bright flashes can drop the checkmarks for a moment, and the "Final preparation" looks like a
                // ban phase: picks only go for a draft that is surely new.
                if immediate || isNewDraft {
                    resetForNewDraft(newMap: firmMap ?? currentMap)
                    isMapOutdated = firmMap == nil
                    phase = .ban
                    updateBans(from: analysis.bans, immediate: immediate)
                }
            } else {
                phase = .ban
                updateBans(from: analysis.bans, immediate: immediate)
            }
            if phase == .ban {
                for i in blueIntents.indices {
                    let slot = analysis.picks.indices.contains(i) ? analysis.picks[i] : nil
                    let key = slot.flatMap { !$0.isEmpty && !$0.isLocked && $0.matchScore >= 0.78 ? $0.matchedKey : nil }
                    if immediate || lastPreview[i] == key { blueIntents[i] = key }
                    lastPreview[i] = key
                }
            }
        } else if analysis.isPickPhase {
            clearIntents()
            banPhaseStreak = 0
            awayFrames = 0
            // CRITICAL: Once all 6 picks are locked (`phase == .finished`), FREEZE the completed draft!
            // Post-draft Prep/Loadout frames remove checkmarks & shift UI — never wipe picks or drop out of `.finished`
            // until a genuine new map or a new Ban Phase (`isNewDraft`) starts a new draft!
            if phase == .finished && !immediate && !isTakenBack(analysis.picks) {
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
        // Not with the map of the last draft, unless the new one cannot be read.
        if isMapOutdated {
            outdatedFrames += 1
            if outdatedFrames <= 4 { return nil }
        }

        let bluePicks = slots.prefix(3).compactMap { slot -> String? in
            slot.status == .locked ? slot.brawlerKey : nil
        }
        let redPicks = slots.suffix(3).compactMap { slot -> String? in
            slot.status == .locked ? slot.brawlerKey : nil
        }
        let hoveringBlue = selected(0..<3)
        let hoveringRed = selected(3..<6)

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
            hoveringRed: hoveringRed,
            blueIntents: phase == .ban ? Set(blueIntents.compactMap { $0 }).subtracting(uniqueBans) : []
        )
    }

    /// The draft as it will most likely be in a moment, to ask for the answer before it is needed. Never shown, never a reason
    /// to change the draft itself. `sure`: the pick is made, only the second look at it is missing.
    var coming: (draft: DraftSnapshot, sure: Bool)? {
        guard phase == .pick, !isMapOutdated, var next = buildSnapshotIfMapReady() else { return nil }
        let made = (0..<6).first { slots[$0].status != .locked && pickVotes["p\($0)"]?.isEmpty == false }
        let place: Int
        let key: String
        if let made, let vote = pickVotes["p\(made)"]?.last {
            (place, key) = (made, vote.key)
        } else if let team = next.currentTurnTeam {
            let places = team == .blue ? 0..<3 : 3..<6
            guard let k = selected(places),
                  let i = places.first(where: { slots[$0].status == .hovering && slots[$0].brawlerKey == k }) else { return nil }
            (place, key) = (i, k)
        } else {
            return nil
        }
        guard !(next.bluePicks + next.redPicks + next.bans).contains(key) else { return nil }
        func picks(_ places: Range<Int>) -> [String] {
            places.compactMap { $0 == place ? key : (slots[$0].status == .locked ? slots[$0].brawlerKey : nil) }
        }
        next.bluePicks = picks(0..<3)
        next.redPicks = picks(3..<6)
        next.hoveringBlue = nil
        next.hoveringRed = nil
        if next.totalPicks == 6 { next.phase = .finished }
        return (next, made != nil)
    }

    private func clearIntents() {
        for i in blueIntents.indices {
            lastPreview[i] = nil
            blueIntents[i] = nil
        }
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
        let hoveringBlue = selected(0..<3)
        let hoveringRed = selected(3..<6)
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
        clearSlots()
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
        // All checkmarks go at once when the draft closes.
        if !immediate, visibleCheckmarksCount == 0, takeLastPick() { return }
        // The game takes the checkmark away again: the brawler was only shown.
        if let l = lastPick, !readings[l.place].isLocked { lastPick = nil }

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
                            otherReads[i] = nil
                            pickVotes.removeValue(forKey: id)
                            slots[i] = .empty
                            if !r.isEmpty, let hoverKey = r.matchedKey, r.matchScore >= 0.60 {
                                select(i, hoverKey, r.matchScore)
                            }
                        }
                    }
                    continue
                }
                unlockMissCounts[i] = 0

                if let freshKey = r.matchedKey {
                    var streak = 0
                    if freshKey != prevKey {
                        if let o = otherReads[i], o.key == freshKey { streak = o.count + 1 } else { streak = 1 }
                    }
                    otherReads[i] = streak == 0 ? nil : (key: freshKey, count: streak)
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
                            // A locked portrait does not change any more: what it shows five times in a row is right, even
                            // if it scores low. A moment read wrongly with a high score used to stay for the whole draft.
                            if streak >= 5 || (matching.count >= needed && (bestFresh >= 0.72 || bestFresh >= prev.confidence + 0.06)) {
                                otherReads[i] = nil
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

            // Another brawler is selected, but which one cannot be read: the last one must not stay with its rating
            // (one bad frame while the portrait slides in is normal), nor be locked in its place.
            if !immediate, prev.status == .hovering, r.matchedKey == nil || (!r.isLocked && r.matchScore < 0.60) {
                staleSelection[i] += 1
                if staleSelection[i] >= 3 {
                    staleSelection[i] = 0
                    slots[i] = .empty
                }
                pickVotes.removeValue(forKey: id)
                continue
            }

            let newStatus: SlotStatus = r.isLocked ? .locked : .hovering
            // A pick that cannot be read stays open. The brawler selected before may be another one (Mina tapped,
            // Sprout locked), and an unreadable frame must never confirm a frame that still showed it.
            let key = r.matchedKey

            if immediate {
                slots[i] = DraftSlotState(status: newStatus, brawlerKey: key, confidence: r.matchScore)
                continue
            }

            guard let resolvedKey = key else { continue }

            if newStatus == .hovering {
                // Reset any stray lock votes while hovering so switching hovered brawlers never locks a stale brawler!
                pickVotes.removeValue(forKey: id)
                if r.matchScore >= 0.60 {
                    select(i, resolvedKey, r.matchScore)
                }
                continue
            }

            // The game leaves the draft < 1 s after the last pick: one look is kept and counts once the draft closes.
            if alreadyLockedCount == 5 && r.matchScore >= 0.72 { lastPick = (i, resolvedKey, r.matchScore) }

            // Every pick needs two looks, the last one too: a brawler that was only shown counted as picked.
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

    /// Locks the last pick that was seen once. False when there is none.
    private func takeLastPick() -> Bool {
        guard let l = lastPick else { return false }
        lastPick = nil
        guard phase == .pick, slots[l.place].status != .locked, slots.filter({ $0.status == .locked && $0.brawlerKey != nil }).count == 5 else { return false }
        slots[l.place] = DraftSlotState(status: .locked, brawlerKey: l.key, confidence: l.score)
        pickVotes.removeValue(forKey: "p\(l.place)")
        return true
    }

    /// The draft counted as finished, but five checkmarks still stand and the sixth place shows a brawler without one.
    private func isTakenBack(_ readings: [SlotReading]) -> Bool {
        let open = readings.indices.filter { !readings[$0].isLocked }
        guard readings.count == 6, open.count == 1, let i = open.first, !readings[i].isEmpty, let key = readings[i].matchedKey,
              readings[i].matchScore >= 0.72, slots[i].confidence < 0.999 else { reopened = nil; return false }
        let count = reopened?.place == i ? reopened!.count + 1 : 1
        reopened = (i, count)
        guard count >= 3 else { return false }
        reopened = nil
        lastPick = nil
        pickVotes.removeValue(forKey: "p\(i)")
        otherReads[i] = nil
        slots[i] = .empty
        phase = .pick
        select(i, key, readings[i].matchScore)
        return true
    }

    private func updateBans(from readings: [BanReading], immediate: Bool) {
        guard readings.count == 6 else { return }
        for i in 0..<6 {
            let r = readings[i]
            let prev = banSlots[i]
            let id = "b\(i)"
            // A ban never goes away again: a place that stays plain in the ban phase was read wrongly.
            let isGone = phase == .ban && !immediate && r.isPlainField && prev.brawlerKey != nil && prev.confidence < 0.999
            emptyBanStreak[i] = isGone ? emptyBanStreak[i] + 1 : 0
            if emptyBanStreak[i] >= 5 {
                banSlots[i] = .empty
                banVotes.removeValue(forKey: id)
                emptyBanStreak[i] = 0
                continue
            }
            guard r.isLocked, let key = r.matchedKey else { continue }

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
