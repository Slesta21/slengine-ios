import Foundation

struct LiveAlternativeItem: Codable, Hashable {
    let key: String
    let name: String
    let winPercent: Int
    let reason: String
    let counterGain: Int
    var partnerKey: String? = nil
    var partnerName: String? = nil
    /// Win-chance points gained vs. the current state (e.g. "+2,1"), shown instead of `winPercent`.
    var deltaText: String? = nil
    /// What the other team most likely picks after it.
    var reply: String? = nil
}

/// One pick against another; positive points are good for Blue.
struct LiveDuel: Codable, Hashable {
    let own: String
    let enemy: String
    let points: Double
}

/// Chance of Blue on this map after one pick.
struct LiveCourseStep: Codable, Hashable {
    let team: String
    let key: String
    let chance: Double
}

struct LiveLineStep: Codable, Hashable {
    let side: String   // "a" (Blue) or "b" (Red)
    let key: String
}

/// Lightweight JSON payload sent from `SlengineBroadcast` to the main `Slengine` app over
/// `http://127.0.0.1:47821/live` so the floating Picture-in-Picture HUD updates in real time
/// without requiring App Groups (free Apple ID & SideStore compatible).
struct LiveBridgePayload: Codable, Equatable {
    let timestamp: TimeInterval
    let isBroadcastActive: Bool
    let isDraftScreen: Bool
    let mapRecognized: Bool
    let isEvaluating: Bool
    let statusText: String

    let mapKey: String?
    let mapName: String?
    let modeKey: String?
    let phase: String          // "none", "ban", "pick", "finished"
    let firstPick: String      // "blau", "rot"

    let bluePicks: [String]
    let redPicks: [String]
    let bans: [String]
    let blueBans: [String]
    let redBans: [String]
    let hoveringBlue: String?
    let hoveringRed: String?
    let hoverBlueGrade: PickGrade?
    let hoverBlueDeltaText: String?
    let hoverRedGrade: PickGrade?
    let hoverRedDeltaText: String?
    let onlyP11Active: Bool
    let topPickIsP11: Bool
    let diagnosticText: String?

    let blueWinChance: Double
    let activeTeam: String?    // "blau", "rot"

    let topPickKey: String?
    let topPickName: String?
    let topPickWinPercent: Int?
    let topPickIsBan: Bool
    let topPickReasons: [String]
    let expectedLine: [LiveLineStep]
    let alternatives: [LiveAlternativeItem]

    // Slesdrafts Slengine rich analytics (chess grades, Bo3, double pick, counter gain, danger warnings)
    let pickGrades: [String: PickGrade]
    let pickRanks: [String: Int]
    let pickDeltas: [String: Double]
    let pickBetterKeys: [String: String]
    let blueAccuracy: Int?
    let redAccuracy: Int?

    let topPartnerKey: String?
    let topPartnerName: String?
    let topCounterGain: Int
    let topInstantDeltaText: String?
    let edgeText: String
    let bo3SummaryText: String
    let eloSummaryText: String?

    let dangerCounterKey: String?
    let dangerCounterName: String?
    let dangerCostText: String?

    var english: Bool? = nil
    var p11LostWinPoints: Double? = nil
    var p11SkippedBestName: String? = nil
    var eloStakes: [Int]? = nil
    var myBlueSlot: Int? = nil
    var onlyFavoritesActive: Bool? = nil
    var mustHaveActive: Bool? = nil
    var isMyTurnNow: Bool? = nil
    /// How much each pick was weaker than the best one (0…1).
    var pickLosses: [String: Double]? = nil
    /// What the other team most likely picks after the first suggestion.
    var topReply: String? = nil
    /// The strongest counter that the other team can still take.
    var openCounterKey: String? = nil
    var duels: [LiveDuel]? = nil
    var course: [LiveCourseStep]? = nil
    /// The player's own filter applies to this pick (which one: `onlyP11Active`, `onlyFavoritesActive`, `mustHaveActive`).
    var ownFilter: Bool? = nil
    /// Nobody from the own filter fits, so the suggestions are the best of all.
    var filterMissed: Bool? = nil

    var pool: PickPool? {
        ownFilter == true ? PickPool(keys: [], power11: onlyP11Active, favorites: onlyFavoritesActive == true, equipped: mustHaveActive == true) : nil
    }

    /// The number at a rated pick: a clearly weaker one shows what the better pick was worth, never a plus.
    var shownDeltas: [String: Double] {
        pickDeltas.reduce(into: [:]) { $0[$1.key] = SlengineAnalytics.shownDelta($1.value, loss: pickLosses?[$1.key] ?? 0) }
    }

    /// All brawler keys referenced anywhere in this payload (for instant portrait prefetching).
    var allReferencedBrawlerKeys: [String] {
        var keys: [String] = []
        keys.append(contentsOf: bluePicks)
        keys.append(contentsOf: redPicks)
        keys.append(contentsOf: bans)
        keys.append(contentsOf: blueBans)
        keys.append(contentsOf: redBans)
        if let hb = hoveringBlue { keys.append(hb) }
        if let hr = hoveringRed { keys.append(hr) }
        if let top = topPickKey { keys.append(top) }
        if let partner = topPartnerKey { keys.append(partner) }
        if let danger = dangerCounterKey { keys.append(danger) }
        if let counter = openCounterKey { keys.append(counter) }
        if let reply = topReply { keys.append(reply) }
        keys.append(contentsOf: pickBetterKeys.values)
        keys.append(contentsOf: expectedLine.map(\.key))
        keys.append(contentsOf: alternatives.map(\.key))
        keys.append(contentsOf: alternatives.compactMap(\.partnerKey))
        return Array(Set(keys))
    }

    static func statusOnly(
        isActive: Bool,
        isDraft: Bool = false,
        modeKey: String? = nil,
        text: String
    ) -> LiveBridgePayload {
        LiveBridgePayload(
            timestamp: Date().timeIntervalSince1970,
            isBroadcastActive: isActive,
            isDraftScreen: isDraft,
            mapRecognized: false,
            isEvaluating: false,
            statusText: text,
            mapKey: nil,
            mapName: nil,
            modeKey: modeKey,
            phase: "none",
            firstPick: "blau",
            bluePicks: [],
            redPicks: [],
            bans: [],
            blueBans: [],
            redBans: [],
            hoveringBlue: nil,
            hoveringRed: nil,
            hoverBlueGrade: nil,
            hoverBlueDeltaText: nil,
            hoverRedGrade: nil,
            hoverRedDeltaText: nil,
            onlyP11Active: false,
            topPickIsP11: false,
            diagnosticText: nil,
            blueWinChance: 0.5,
            activeTeam: nil,
            topPickKey: nil,
            topPickName: nil,
            topPickWinPercent: nil,
            topPickIsBan: false,
            topPickReasons: [],
            expectedLine: [],
            alternatives: [],
            pickGrades: [:],
            pickRanks: [:],
            pickDeltas: [:],
            pickBetterKeys: [:],
            blueAccuracy: nil,
            redAccuracy: nil,
            topPartnerKey: nil,
            topPartnerName: nil,
            topCounterGain: 0,
            topInstantDeltaText: nil,
            edgeText: "offen",
            bo3SummaryText: "Satz 50% · 2:1 25%",
            eloSummaryText: nil,
            dangerCounterKey: nil,
            dangerCounterName: nil,
            dangerCostText: nil
        )
    }

    /// Instant intermediate update sent the millisecond a map, ban, or pick change is recognized
    /// (before the Slengine HTTP evaluation returns ~200 ms later).
    /// Immediately filters out any newly banned or picked brawlers in 0 ms so a banned brawler is NEVER suggested!
    /// `pausedText`: the server paused apps (`SlesdraftsApp`), show that instead of "calculating".
    private func backup(for draft: DraftSnapshot, planned: String?, pool: PickPool?, taken: Set<String>) -> String? {
        guard phase == "pick", draft.phase == .pick, firstPick == draft.firstPick.rawValue,
              draft.isBlueTurn, draft.myBlueSlot == nil || draft.isMyOwnPickTurn,
              draft.totalPicks == bluePicks.count + redPicks.count + 1,
              draft.bluePicks.starts(with: bluePicks), draft.redPicks.starts(with: redPicks),
              draft.pickOrder.prefix(draft.totalPicks).filter({ $0 == .blue }).count == draft.bluePicks.count else { return nil }
        func available(_ key: String) -> Bool {
            !taken.contains(key) && BrawlerCatalog.info(for: key) != nil && (pool?.keys.contains(key) ?? true)
        }
        if activeTeam == TeamColor.red.rawValue {
            guard draft.redPicks.count == redPicks.count + 1, let taken = draft.redPicks.last,
                  taken == planned || taken == hoveringBlue else { return nil }
            let reply = taken == topPickKey ? topReply : alternatives.first { $0.key == taken }?.reply
            return reply.flatMap { available($0) ? $0 : nil }
        }
        guard activeTeam == TeamColor.blue.rawValue, draft.bluePicks.count == bluePicks.count + 1,
              let locked = draft.bluePicks.last, locked == topPickKey || locked == planned || locked == hoveringBlue else { return nil }
        let partner = locked == topPickKey ? topPartnerKey : alternatives.first { $0.key == locked }?.partnerKey
        return ([partner, topPickKey].compactMap { $0 } + alternatives.map(\.key)).first(where: available)
    }

    static func pendingEvaluation(from draft: DraftSnapshot, previous: LiveBridgePayload? = nil, pausedText: String? = nil,
                                  planned: String? = nil, pool: PickPool? = nil) -> LiveBridgePayload {
        let sameMap = previous?.mapKey == draft.mapKey
        let usedKeys = draft.protectedBans(opener: nil, planned: draft.phase == .ban ? planned : nil)

        var nextTopKey: String? = nil
        var nextTopName: String? = nil
        var nextTopPct: Int? = nil
        var nextTopReasons: [String] = []
        var nextLine: [LiveLineStep] = []
        var nextAlts: [LiveAlternativeItem] = []
        var nextReply: String? = nil
        var keepsTop = false

        // Only carry suggestions over while it is still the SAME turn (same team, solo vs. duo unchanged).
        // A new turn (e.g. pick 1 -> duo picks 2+3) shows "calculating" instead of the previous team's
        // solo picks, so duo turns always get duo suggestions (website Build 606: "Beste Paare werden gerechnet").
        let sameTurn: Bool = {
            guard let prev = previous else { return false }
            if draft.phase == .ban {
                return prev.firstPick == draft.firstPick.rawValue && Set(prev.bans) == Set(draft.bans)
            }
            return prev.activeTeam == draft.currentTurnTeam?.rawValue
                && (prev.topPartnerKey != nil) == draft.isDoublePickTurn
        }()

        if sameMap, pausedText == nil, let key = previous?.backup(for: draft, planned: planned, pool: pool, taken: usedKeys) {
            nextTopKey = key
            nextTopName = BrawlerCatalog.displayName(for: key)
            nextTopReasons = [previous?.english == true ? L("Plan B") : "Plan B"]
        } else if sameMap, sameTurn, let prev = previous {
            let filteredAlts = prev.alternatives.filter { alt in
                if usedKeys.contains(BrawlerCatalog.canonicalKey(alt.key)) { return false }
                if let pk = alt.partnerKey, usedKeys.contains(BrawlerCatalog.canonicalKey(pk)) { return false }
                return true
            }
            let prevTopValid: Bool = {
                guard let pk = prev.topPickKey else { return false }
                if usedKeys.contains(BrawlerCatalog.canonicalKey(pk)) { return false }
                if let part = prev.topPartnerKey, usedKeys.contains(BrawlerCatalog.canonicalKey(part)) { return false }
                return true
            }()
            if prevTopValid && prev.topPickIsBan == (draft.phase == .ban) {
                nextTopKey = prev.topPickKey
                nextTopName = prev.topPickName
                nextTopPct = prev.topPickWinPercent
                nextTopReasons = prev.topPickReasons
                nextLine = prev.expectedLine
                nextAlts = filteredAlts
                nextReply = prev.topReply
                keepsTop = true
            } else if prev.topPickIsBan == (draft.phase == .ban), let promoted = filteredAlts.first {
                // Immediately promote #2 if #1 just got banned or picked!
                nextTopKey = promoted.key
                nextTopName = promoted.name
                nextTopPct = prev.topPickIsBan ? nil : promoted.winPercent
                nextTopReasons = promoted.reason.isEmpty ? [] : [promoted.reason]
                nextLine = []
                nextAlts = Array(filteredAlts.dropFirst())
                nextReply = promoted.reply
            }
        }

        return LiveBridgePayload(
            timestamp: Date().timeIntervalSince1970,
            isBroadcastActive: true,
            isDraftScreen: true,
            mapRecognized: true,
            isEvaluating: pausedText == nil,
            statusText: pausedText ?? "Map erkannt: \(draft.mapName) · Slengine rechnet …",
            mapKey: draft.mapKey,
            mapName: draft.mapName,
            modeKey: draft.modeKey,
            phase: draft.phase.rawValue,
            firstPick: draft.firstPick.rawValue,
            bluePicks: draft.bluePicks,
            redPicks: draft.redPicks,
            bans: draft.bans,
            blueBans: draft.blueBans.isEmpty ? Array(draft.bans.prefix(3)) : draft.blueBans,
            redBans: draft.redBans.isEmpty ? (draft.bans.count > 3 ? Array(draft.bans.dropFirst(3).prefix(3)) : []) : draft.redBans,
            hoveringBlue: draft.hoveringBlue,
            hoveringRed: draft.hoveringRed,
            hoverBlueGrade: nil,
            hoverBlueDeltaText: nil,
            hoverRedGrade: nil,
            hoverRedDeltaText: nil,
            onlyP11Active: previous?.onlyP11Active ?? false,
            topPickIsP11: keepsTop && previous?.topPickIsP11 == true,
            diagnosticText: previous?.diagnosticText,
            blueWinChance: sameMap ? (previous?.blueWinChance ?? 0.5) : 0.5,
            activeTeam: draft.currentTurnTeam?.rawValue,
            topPickKey: nextTopKey,
            topPickName: nextTopName,
            topPickWinPercent: nextTopPct,
            topPickIsBan: draft.phase == .ban,
            topPickReasons: nextTopReasons,
            expectedLine: nextLine,
            alternatives: nextAlts,
            pickGrades: sameMap ? (previous?.pickGrades ?? [:]) : [:],
            pickRanks: sameMap ? (previous?.pickRanks ?? [:]) : [:],
            pickDeltas: sameMap ? (previous?.pickDeltas ?? [:]) : [:],
            pickBetterKeys: sameMap ? (previous?.pickBetterKeys ?? [:]) : [:],
            blueAccuracy: sameMap ? previous?.blueAccuracy : nil,
            redAccuracy: sameMap ? previous?.redAccuracy : nil,
            topPartnerKey: keepsTop ? previous?.topPartnerKey : nil,
            topPartnerName: keepsTop ? previous?.topPartnerName : nil,
            topCounterGain: keepsTop ? (previous?.topCounterGain ?? 0) : 0,
            topInstantDeltaText: keepsTop ? previous?.topInstantDeltaText : nil,
            edgeText: sameMap ? (previous?.edgeText ?? "offen") : "offen",
            bo3SummaryText: sameMap ? (previous?.bo3SummaryText ?? "Satz 50%") : "Satz 50%",
            eloSummaryText: previous?.eloSummaryText,
            dangerCounterKey: sameMap ? previous?.dangerCounterKey : nil,
            dangerCounterName: sameMap ? previous?.dangerCounterName : nil,
            dangerCostText: sameMap ? previous?.dangerCostText : nil,
            english: previous?.english,
            myBlueSlot: draft.myBlueSlot ?? (sameMap ? previous?.myBlueSlot : nil),
            onlyFavoritesActive: previous?.onlyFavoritesActive,
            mustHaveActive: previous?.mustHaveActive,
            isMyTurnNow: draft.myBlueSlot != nil ? draft.isMyOwnPickTurn : nil,
            pickLosses: sameMap ? previous?.pickLosses : nil,
            topReply: nextReply.flatMap { usedKeys.contains(BrawlerCatalog.canonicalKey($0)) ? nil : $0 },
            openCounterKey: keepsTop ? previous?.openCounterKey.flatMap { usedKeys.contains(BrawlerCatalog.canonicalKey($0)) ? nil : $0 } : nil,
            duels: sameMap ? previous?.duels : nil,
            course: sameMap ? previous?.course : nil,
            ownFilter: keepsTop ? previous?.ownFilter : nil,
            filterMissed: keepsTop ? previous?.filterMissed : nil
        )
    }

    static func from(
        draft: DraftSnapshot,
        evaluation: SlengineEvaluation,
        history: [PickHistoryEntry] = [],
        mapRecognized: Bool = true,
        isBroadcastActive: Bool = true,
        english: Bool = false,
        eloSummaryText: String? = nil,
        eloStakes: [Int]? = nil,
        onlyP11Active: Bool = false,
        onlyFavoritesActive: Bool = false,
        mustHaveActive: Bool = false,
        p11Keys: Set<String> = [],
        diagnosticText: String? = nil
    ) -> LiveBridgePayload {
        let modeName = GameMode(rawValue: evaluation.modeKey)?.displayName ?? evaluation.modeKey
        let status: String
        if evaluation.isBanPhase {
            status = "\(evaluation.mapName) (\(modeName)) · Ban-Phase"
        } else if draft.phase == .finished {
            status = "\(evaluation.mapName) · Draft fertig"
        } else {
            status = "\(evaluation.mapName) · Pick \(draft.totalPicks + 1)/6"
        }

        // Build grade maps keyed by canonical brawler key
        var grades: [String: PickGrade] = [:]
        var ranks: [String: Int] = [:]
        var deltas: [String: Double] = [:]
        var losses: [String: Double] = [:]
        var betters: [String: String] = [:]
        for entry in history {
            let k = BrawlerCatalog.canonicalKey(entry.brawlerKey)
            grades[k] = entry.grade
            if entry.rank > 0 { ranks[k] = entry.rank }
            deltas[k] = entry.deltaFromBefore
            losses[k] = entry.loss
            if let b = entry.notableBetterKey {
                betters[k] = b
            }
        }
        let course = history.map { LiveCourseStep(team: $0.team.rawValue, key: $0.brawlerKey, chance: $0.blueChanceAfter) }
        let duels = (evaluation.matchups?.cells ?? []).map { LiveDuel(own: $0.ownKey, enemy: $0.enemyKey, points: $0.edgePoints) }
        let blueAcc = SlengineAnalytics.teamAccuracy(history: history, team: .blue)
        let redAcc = SlengineAnalytics.teamAccuracy(history: history, team: .red)

        let bo3 = evaluation.bo3
        let bo3Prefix = english ? L("Set") : "Satz"
        let bo3Summary = "\(bo3Prefix) \(bo3.blueSetPercent)% · \(bo3.mostLikelyLabel) \(bo3.mostLikelyPercent)%"

        let activeChance: Double
        if let top = evaluation.topPick {
            activeChance = top.shownChance
        } else {
            activeChance = evaluation.blueWinChance
        }
        let edge = SlengineAnalytics.edgeLabel(winChance: activeChance, english: english).text

        // Strictly guard against ever recommending an already-banned or already-picked brawler!
        let usedKeys = Set((draft.bluePicks + draft.redPicks + draft.bans).map { BrawlerCatalog.canonicalKey($0) })
        let validBans = evaluation.banRecommendations.filter { !usedKeys.contains(BrawlerCatalog.canonicalKey($0.key)) }
        let validPicks = evaluation.isBanPhase ? [] : evaluation.recommendations.filter { !usedKeys.contains(BrawlerCatalog.canonicalKey($0.key)) }

        if evaluation.isBanPhase, let topBan = validBans.first {
            let alts = validBans.dropFirst().prefix(4).map { ban in
                LiveAlternativeItem(
                    key: ban.key,
                    name: ban.displayName,
                    winPercent: max(1, Int((ban.score * 100.0).rounded())),
                    reason: ban.reason,
                    counterGain: 0
                )
            }
            return LiveBridgePayload(
                timestamp: Date().timeIntervalSince1970,
                isBroadcastActive: isBroadcastActive,
                isDraftScreen: true,
                mapRecognized: mapRecognized,
                isEvaluating: false,
                statusText: status,
                mapKey: evaluation.mapKey,
                mapName: evaluation.mapName,
                modeKey: evaluation.modeKey,
                phase: draft.phase.rawValue,
                firstPick: draft.firstPick.rawValue,
                bluePicks: draft.bluePicks,
                redPicks: draft.redPicks,
                bans: draft.bans,
                blueBans: draft.blueBans.isEmpty ? Array(draft.bans.prefix(3)) : draft.blueBans,
                redBans: draft.redBans.isEmpty ? (draft.bans.count > 3 ? Array(draft.bans.dropFirst(3).prefix(3)) : []) : draft.redBans,
                hoveringBlue: draft.hoveringBlue,
                hoveringRed: draft.hoveringRed,
                hoverBlueGrade: nil,
                hoverBlueDeltaText: nil,
                hoverRedGrade: nil,
                hoverRedDeltaText: nil,
                onlyP11Active: onlyP11Active,
                topPickIsP11: false,
                diagnosticText: diagnosticText,
                blueWinChance: evaluation.blueWinChance,
                activeTeam: evaluation.activeTeam?.rawValue,
                topPickKey: topBan.key,
                topPickName: topBan.displayName,
                topPickWinPercent: nil,
                topPickIsBan: true,
                topPickReasons: [topBan.reason],
                expectedLine: [],
                alternatives: alts,
                pickGrades: grades,
                pickRanks: ranks,
                pickDeltas: deltas,
                pickBetterKeys: betters,
                blueAccuracy: blueAcc,
                redAccuracy: redAcc,
                topPartnerKey: nil,
                topPartnerName: nil,
                topCounterGain: 0,
                topInstantDeltaText: nil,
                edgeText: edge,
                bo3SummaryText: bo3Summary,
                eloSummaryText: eloSummaryText,
                dangerCounterKey: nil,
                dangerCounterName: nil,
                dangerCostText: nil,
                english: english,
                p11LostWinPoints: evaluation.p11LostWinPoints,
                p11SkippedBestName: evaluation.p11SkippedBestName,
                eloStakes: eloStakes,
                myBlueSlot: draft.myBlueSlot,
                onlyFavoritesActive: onlyFavoritesActive,
                mustHaveActive: mustHaveActive,
                isMyTurnNow: false,
                pickLosses: losses,
                duels: duels,
                course: course
            )
        }

        let top = validPicks.first
        let line = (top?.expectedLine ?? []).prefix(4).map { LiveLineStep(side: $0.side, key: $0.key) }
        let alts = Array(validPicks.dropFirst().prefix(4)).map { rec -> LiveAlternativeItem in
            let altPartnerKey = evaluation.isDoublePick ? rec.partnerKey : nil
            let altPartnerName = altPartnerKey.map { BrawlerCatalog.displayName(for: $0) }
            return LiveAlternativeItem(
                key: rec.key,
                name: rec.displayName,
                winPercent: rec.winPercentInt,
                reason: rec.reasons.first?.text ?? "",
                counterGain: rec.counterRankGain,
                partnerKey: altPartnerKey,
                partnerName: altPartnerName,
                deltaText: SlengineAnalytics.formatPoints(min(0, rec.winChance - (top?.winChance ?? rec.winChance)), english: english),
                reply: rec.reply(to: evaluation.activeTeam)
            )
        }

        let partnerKey = evaluation.isDoublePick ? top?.partnerKey : nil
        let partnerName = partnerKey.map { BrawlerCatalog.displayName(for: $0) }

        var instantDeltaText: String? = nil
        if let top {
            let teamBefore = (evaluation.activeTeam == .red) ? (1.0 - evaluation.blueWinChance) : evaluation.blueWinChance
            let delta = top.shownChance - teamBefore
            if abs(delta) >= 0.005 {
                instantDeltaText = SlengineAnalytics.formatPoints(delta, english: english)
            }
        }

        // Last-pick danger warning (or open matchup counter threat)
        var dangerKey: String? = nil
        var dangerName: String? = nil
        var dangerCost: String? = nil
        if let danger = top?.lastPickDanger {
            dangerKey = danger.counterKey
            dangerName = danger.counterName
            dangerCost = SlengineAnalytics.formatPoints(-danger.cost, english: english)
        } else if let threat = evaluation.matchups?.topThreatToUs, draft.totalPicks < 6 {
            dangerKey = threat.counterKey
            dangerName = BrawlerCatalog.displayName(for: threat.counterKey)
            dangerCost = SlengineAnalytics.formatPoints(-(threat.points / 100.0), english: english)
        }

        // The other team has to pick again, otherwise nobody can counter.
        let later = draft.pickOrder.dropFirst(draft.totalPicks + (evaluation.isDoublePick ? 2 : 1))
        let canCounter = later.contains { $0 != evaluation.activeTeam }

        // Compute instant 0 ms hover pre-grade (`lvVorNote` from live-ui.js line 380)
        let hoverBluePre = Self.computeHoverPreGrade(
            hoveredKey: draft.hoveringBlue,
            team: .blue,
            evaluation: evaluation,
            english: english
        )
        let hoverRedPre = Self.computeHoverPreGrade(
            hoveredKey: draft.hoveringRed,
            team: .red,
            evaluation: evaluation,
            english: english
        )
        let topIsP11 = top.map { p11Keys.contains(BrawlerCatalog.canonicalKey($0.key)) } ?? false

        return LiveBridgePayload(
            timestamp: Date().timeIntervalSince1970,
            isBroadcastActive: isBroadcastActive,
            isDraftScreen: true,
            mapRecognized: mapRecognized,
            isEvaluating: false,
            statusText: status,
            mapKey: evaluation.mapKey,
            mapName: evaluation.mapName,
            modeKey: evaluation.modeKey,
            phase: draft.phase.rawValue,
            firstPick: draft.firstPick.rawValue,
            bluePicks: draft.bluePicks,
            redPicks: draft.redPicks,
            bans: draft.bans,
            blueBans: draft.blueBans.isEmpty ? Array(draft.bans.prefix(3)) : draft.blueBans,
            redBans: draft.redBans.isEmpty ? (draft.bans.count > 3 ? Array(draft.bans.dropFirst(3).prefix(3)) : []) : draft.redBans,
            hoveringBlue: draft.hoveringBlue,
            hoveringRed: draft.hoveringRed,
            hoverBlueGrade: hoverBluePre?.grade,
            hoverBlueDeltaText: hoverBluePre?.deltaText,
            hoverRedGrade: hoverRedPre?.grade,
            hoverRedDeltaText: hoverRedPre?.deltaText,
            onlyP11Active: onlyP11Active,
            topPickIsP11: topIsP11,
            diagnosticText: diagnosticText,
            blueWinChance: evaluation.blueWinChance,
            activeTeam: evaluation.activeTeam?.rawValue,
            topPickKey: top?.key,
            topPickName: top?.displayName,
            topPickWinPercent: top?.winPercentInt,
            topPickIsBan: false,
            topPickReasons: (top?.reasons ?? []).prefix(3).map(\.text),
            expectedLine: line,
            alternatives: alts,
            pickGrades: grades,
            pickRanks: ranks,
            pickDeltas: deltas,
            pickBetterKeys: betters,
            blueAccuracy: blueAcc,
            redAccuracy: redAcc,
            topPartnerKey: partnerKey,
            topPartnerName: partnerName,
            topCounterGain: top?.counterRankGain ?? 0,
            topInstantDeltaText: instantDeltaText,
            edgeText: edge,
            bo3SummaryText: bo3Summary,
            eloSummaryText: eloSummaryText,
            dangerCounterKey: dangerKey,
            dangerCounterName: dangerName,
            dangerCostText: dangerCost,
            english: english,
            p11LostWinPoints: evaluation.p11LostWinPoints,
            p11SkippedBestName: evaluation.p11SkippedBestName,
            eloStakes: eloStakes,
            myBlueSlot: draft.myBlueSlot,
            onlyFavoritesActive: onlyFavoritesActive,
            mustHaveActive: mustHaveActive,
            isMyTurnNow: draft.myBlueSlot != nil ? draft.isMyOwnPickTurn : nil,
            pickLosses: losses,
            topReply: top?.reply(to: evaluation.activeTeam),
            openCounterKey: canCounter ? dangerKey : nil,
            duels: duels,
            course: course,
            ownFilter: evaluation.pool != nil,
            filterMissed: evaluation.poolMissed
        )
    }

    /// Reconstructs a live `SlengineEvaluation` inside the main app so the board, win-chance bar,
    /// Hero Pick card, Alternatives, and Draft Archive stay 100% in sync during Live Broadcasts.
    func toEvaluation() -> SlengineEvaluation? {
        guard let mk = mapKey, !mk.isEmpty, let mn = mapName, !mn.isEmpty else { return nil }
        let team: TeamColor? = activeTeam.flatMap { $0 == "rot" ? .red : ($0 == "blau" ? .blue : nil) }
        let isBan = (phase == "ban") || topPickIsBan
        let totalPicks = bluePicks.count + redPicks.count
        let isDouble = !isBan && (totalPicks == 1 || totalPicks == 3)

        var recs: [PickRecommendation] = []
        var banRecs: [BanRecommendation] = []

        if isBan {
            if let k = topPickKey, let n = topPickName {
                banRecs.append(BanRecommendation(key: k, displayName: n, score: 1.0, reason: topPickReasons.first ?? ""))
            }
            for alt in alternatives {
                banRecs.append(BanRecommendation(key: alt.key, displayName: alt.name, score: Double(alt.winPercent) / 100.0, reason: alt.reason))
            }
        } else {
            if let k = topPickKey, let n = topPickName {
                let pct = Double(topPickWinPercent ?? Int((blueWinChance * 100.0).rounded())) / 100.0
                let reasons = topPickReasons.map { PickReason(type: "map", value: 0.01, text: $0) }
                let line = expectedLine.map { LineStep(side: $0.side, key: $0.key) }
                let danger: LastPickDanger? = {
                    guard let dk = dangerCounterKey, let dn = dangerCounterName else { return nil }
                    return LastPickDanger(counterKey: dk, counterName: dn, cost: 0.04)
                }()
                recs.append(
                    PickRecommendation(
                        key: k,
                        displayName: n,
                        winChance: pct,
                        instantChance: pct,
                        expectedLine: line,
                        gamesCount: 0,
                        reasons: reasons,
                        partnerKey: topPartnerKey,
                        counterRankGain: topCounterGain,
                        lastPickDanger: danger
                    )
                )
            }
            for alt in alternatives {
                let pct = Double(alt.winPercent) / 100.0
                let reasons = alt.reason.isEmpty ? [] : [PickReason(type: "map", value: 0.01, text: alt.reason)]
                recs.append(
                    PickRecommendation(
                        key: alt.key,
                        displayName: alt.name,
                        winChance: pct,
                        instantChance: pct,
                        expectedLine: alt.reply.map { [LineStep(side: team == .red ? "a" : "b", key: $0)] } ?? [],
                        gamesCount: 0,
                        reasons: reasons,
                        partnerKey: alt.partnerKey,
                        counterRankGain: alt.counterGain,
                        lastPickDanger: nil
                    )
                )
            }
        }

        return SlengineEvaluation(
            mapKey: mk,
            mapName: mn,
            modeKey: modeKey ?? "GEMGRAB",
            blueWinChance: blueWinChance,
            activeTeam: team,
            isBanPhase: isBan,
            isDoublePick: isDouble,
            dataConfidence: 0.85,
            recommendations: recs,
            banRecommendations: banRecs,
            topAdvantage: nil,
            matchups: duels.flatMap { d in
                d.isEmpty ? nil : MatchupSummary(tau: 0, cells: d.map { MatchupCell(ownKey: $0.own, enemyKey: $0.enemy, edgePoints: $0.points) }, topThreatToUs: nil)
            },
            latencyMs: 0,
            p11LostWinPoints: p11LostWinPoints,
            p11SkippedBestName: p11SkippedBestName,
            pool: pool,
            poolMissed: filterMissed == true
        )
    }

    /// Exact 0 ms port of `lvVorNote(seite, k)` from `live-ui.js` line 380:
    /// grades a hovered brawler BEFORE the player locks it in.
    static func computeHoverPreGrade(
        hoveredKey: String?,
        team: TeamColor,
        evaluation: SlengineEvaluation,
        english: Bool
    ) -> HoverPreGrade? {
        guard let rawKey = hoveredKey,
              !evaluation.isBanPhase,
              evaluation.activeTeam == team,
              let best = evaluation.recommendations.first else {
            return nil
        }
        let canon = BrawlerCatalog.canonicalKey(rawKey)
        let teamBefore = (team == .red) ? (1.0 - evaluation.blueWinChance) : evaluation.blueWinChance
        let secondWert = evaluation.recommendations.count > 1 ? evaluation.recommendations[1].winChance : best.winChance
        let gap = max(0.0, best.winChance - secondWert)

        if let idx = evaluation.recommendations.firstIndex(where: { BrawlerCatalog.canonicalKey($0.key) == canon }) {
            let rec = evaluation.recommendations[idx]
            let loss = max(0.0, best.winChance - rec.winChance)
            let grade = PickGrade.classify(loss: loss, rank: idx + 1, gap: gap)
            let delta = SlengineAnalytics.shownDelta(rec.shownChance - teamBefore, loss: loss)
            return HoverPreGrade(
                brawlerKey: canon,
                grade: grade,
                deltaText: SlengineAnalytics.formatPoints(delta, english: english),
                isPositive: delta >= 0
            )
        } else if evaluation.recommendations.count >= 12, let worst = evaluation.recommendations.last {
            // Hovered brawler is outside the top 12 recommendations -> warn as inaccurate/mistake
            let estLoss = max(0.06, best.winChance - worst.winChance + 0.02)
            let grade = PickGrade.classify(loss: estLoss, rank: 25, gap: gap)
            return HoverPreGrade(
                brawlerKey: canon,
                grade: grade,
                deltaText: SlengineAnalytics.formatPoints(-estLoss, english: english),
                isPositive: false
            )
        }
        return nil
    }
}

// MARK: - Finished-Draft Hold (keep the last real draft until a genuinely new draft appears)

/// Decides whether an incoming live payload may replace the draft that is currently shown.
/// After a match the board must never fall back to an empty draft: it is only replaced once the
/// screen shows a draft with brawlers the held draft does not contain (a new draft, or progress).
enum LiveDraftHold {
    private static func contentKeys(_ p: LiveBridgePayload) -> Set<String> {
        Set((p.bluePicks + p.redPicks + p.bans + p.blueBans + p.redBans).map { BrawlerCatalog.canonicalKey($0) })
    }

    /// All 6 picks are in (draft finished, match about to start or running).
    static func isComplete(_ p: LiveBridgePayload) -> Bool {
        p.phase == "finished" || p.bluePicks.count + p.redPicks.count >= 6
    }

    /// Same draft as `held` (late evaluation, grades, Elo of the finished draft), not a new one.
    static func isSameDraft(_ held: LiveBridgePayload, _ incoming: LiveBridgePayload) -> Bool {
        let incomingKeys = contentKeys(incoming)
        return !incomingKeys.isEmpty
            && incomingKeys.isSubset(of: contentKeys(held))
            && incoming.bluePicks.count + incoming.redPicks.count == held.bluePicks.count + held.redPicks.count
            && (incoming.mapKey == nil || incoming.mapKey == held.mapKey)
    }

    /// The last pick was taken back: same map and bans, five of the six picks. Only the tracker itself reopens a
    /// finished draft, and only while the game still lets choose.
    static func isReopened(_ held: LiveBridgePayload, _ incoming: LiveBridgePayload) -> Bool {
        func keys(_ l: [String]) -> Set<String> { Set(l.map { BrawlerCatalog.canonicalKey($0) }) }
        return isComplete(held) && incoming.isDraftScreen && incoming.phase == "pick" && incoming.mapKey == held.mapKey
            && incoming.bluePicks.count + incoming.redPicks.count == 5 && !incoming.bans.isEmpty && keys(incoming.bans) == keys(held.bans)
            && keys(incoming.bluePicks).isSubset(of: keys(held.bluePicks)) && keys(incoming.redPicks).isSubset(of: keys(held.redPicks))
    }

    /// `true` = ignore `incoming` and keep showing `held`.
    static func shouldKeepHeld(_ held: LiveBridgePayload, over incoming: LiveBridgePayload) -> Bool {
        let heldPicks = held.bluePicks.count + held.redPicks.count
        guard heldPicks > 0 else { return false }
        // Lobby, loading screen, match, results: keep the draft.
        guard incoming.isDraftScreen else { return true }
        // Without a recognised map header it is no real draft screen yet (a single match frame that looks like
        // the draft board produced random brawlers and wiped the Elo prediction during the match): keep the draft.
        guard incoming.mapRecognized, let incomingMap = incoming.mapKey, !incomingMap.isEmpty else { return true }
        let incomingKeys = contentKeys(incoming)
        if isComplete(held) {
            // Late evaluation / grades of the finished draft itself.
            if isSameDraft(held, incoming) || isReopened(held, incoming) { return false }
            // Like the website (live-ui.js Build 336, `lvSperren` / `lvAuswerten`): a finished draft is only
            // replaced by a new ban phase, never by match frames that look like a pick board. Fallback for a
            // missed ban phase: another map with brawlers the finished draft doesn't contain.
            if incoming.phase == "ban" { return false }
            if let heldMap = held.mapKey, !heldMap.isEmpty, heldMap != incomingMap,
               !incomingKeys.isEmpty, !incomingKeys.isSubset(of: contentKeys(held)) {
                return false
            }
            return true
        }
        // Draft board with another map = new draft, even before the first ban.
        if let heldMap = held.mapKey, !heldMap.isEmpty, heldMap != incomingMap { return false }
        // Same map, empty board (new draft not readable yet, or misread end screen): keep the draft.
        if incomingKeys.isEmpty { return true }
        // Any brawler the held draft doesn't contain = draft progress or a brand-new draft on the same map.
        if !incomingKeys.isSubset(of: contentKeys(held)) { return false }
        // Same draft, but fewer picks recognised (fading screen, flicker): keep the fuller draft.
        let incomingPicks = incoming.bluePicks.count + incoming.redPicks.count
        return incomingPicks < heldPicks
    }
}
