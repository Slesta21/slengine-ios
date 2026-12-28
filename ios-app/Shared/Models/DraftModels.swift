import Foundation

enum TeamColor: String, Codable, Hashable {
    case blue = "blau"
    case red = "rot"

    var opposite: TeamColor {
        self == .blue ? .red : .blue
    }

    var displayNameDE: String {
        self == .blue ? "Blau" : "Rot"
    }

    func displayName(english: Bool) -> String {
        if english { return self == .blue ? "Blue" : "Red" }
        return displayNameDE
    }
}

enum DraftPhase: String, Codable, Hashable {
    case none
    case ban
    case pick
    case finished
}

enum SlotStatus: String, Codable, Hashable {
    case empty
    case hovering
    case locked
}

struct DraftSlotState: Equatable, Hashable, Codable {
    var status: SlotStatus
    var brawlerKey: String?
    var confidence: Float

    static let empty = DraftSlotState(status: .empty, brawlerKey: nil, confidence: 0)
}

/// Complete recognized or manually edited draft state.
struct DraftSnapshot: Equatable, Hashable {
    var mapKey: String
    var mapName: String
    var modeKey: String
    var phase: DraftPhase
    var firstPick: TeamColor
    var bluePicks: [String]
    var redPicks: [String]
    var bans: [String]
    var blueBans: [String] = []
    var redBans: [String] = []
    var hoveringBlue: String? = nil
    var hoveringRed: String? = nil
    /// Detected (or manually selected) Blue team row (`0`, `1`, or `2`) belonging to the connected account!
    var myBlueSlot: Int? = nil
    var blueIntents: Set<String> = []

    func protectedBans(opener: String?, planned: String?) -> Set<String> {
        var excluded = Set((bans + bluePicks + redPicks).map { BrawlerCatalog.canonicalKey($0) })
        excluded.formUnion(blueIntents.map { BrawlerCatalog.canonicalKey($0) })
        if firstPick == .blue, let opener { excluded.insert(BrawlerCatalog.canonicalKey(opener)) }
        if let planned { excluded.insert(BrawlerCatalog.canonicalKey(planned)) }
        return excluded
    }

    /// 1-2-2-1 draft pick order expressed in team colors.
    var pickOrder: [TeamColor] {
        let fp = firstPick
        let lp = firstPick.opposite
        return [fp, lp, lp, fp, fp, lp]
    }

    var totalPicks: Int {
        bluePicks.count + redPicks.count
    }

    var currentTurnTeam: TeamColor? {
        guard totalPicks < 6 else { return nil }
        let candidate = pickOrder[totalPicks]
        if candidate == .blue && bluePicks.count >= 3 && redPicks.count < 3 {
            return .red
        }
        if candidate == .red && redPicks.count >= 3 && bluePicks.count < 3 {
            return .blue
        }
        return candidate
    }

    /// True when the acting team picks twice in a row (picks 2+3 or picks 4+5).
    var isDoublePickTurn: Bool {
        guard totalPicks + 1 < 6 else { return false }
        return pickOrder[totalPicks] == pickOrder[totalPicks + 1]
    }

    /// The draft right before and right after one of its picks, rebuilt from the fixed 1-2-2-1 order.
    /// nil while the number of read picks per team does not fit that order (a pick is not read yet).
    func stateAround(pick key: String, team: TeamColor) -> (before: DraftSnapshot, after: DraftSnapshot)? {
        let order = pickOrder.prefix(totalPicks)
        guard totalPicks <= 6, order.filter({ $0 == .blue }).count == bluePicks.count,
              let index = (team == .blue ? bluePicks : redPicks).firstIndex(of: key) else { return nil }
        let numbers = pickOrder.indices.filter { pickOrder[$0] == team }
        guard index < numbers.count else { return nil }
        func state(picks count: Int) -> DraftSnapshot {
            var draft = self
            let blueCount = pickOrder.prefix(count).filter { $0 == .blue }.count
            draft.phase = count == 6 ? .finished : .pick
            draft.bluePicks = Array(bluePicks.prefix(blueCount))
            draft.redPicks = Array(redPicks.prefix(count - blueCount))
            draft.hoveringBlue = nil
            draft.hoveringRed = nil
            return draft
        }
        return (state(picks: numbers[index]), state(picks: numbers[index] + 1))
    }

    var isBlueTurn: Bool {
        currentTurnTeam == .blue
    }

    /// The exact overall pick number (`1...6`) of the connected player's Blue row (`0`, `1`, or `2`).
    var myPickNumber: Int? {
        guard let slot = myBlueSlot, (0...2).contains(slot) else { return nil }
        let nums = (firstPick == .blue) ? [1, 4, 5] : [2, 3, 6]
        return nums[slot]
    }

    /// True ONLY when the current Blue turn actually includes the connected player's own pick slot!
    /// (On a Blue double-pick turn `2+3` or `4+5`, true if `myBlueSlot` is either of the two active Blue slots!)
    var isMyOwnPickTurn: Bool {
        guard phase == .pick, currentTurnTeam == .blue, let slot = myBlueSlot, (0...2).contains(slot) else {
            return false
        }
        let nextBlueIdx = bluePicks.count
        if isDoublePickTurn {
            return slot == nextBlueIdx || slot == nextBlueIdx + 1
        }
        return slot == nextBlueIdx
    }

    func needsTurnAlert(after previous: DraftSnapshot?, previousPick: String?, pick: String?) -> Bool {
        guard isMyOwnPickTurn else { return false }
        guard let previous, previous.mapKey == mapKey, previous.isMyOwnPickTurn else { return true }
        return pick != nil && pick != previousPick
    }

    var changeSignature: String {
        [
            mapKey,
            phase.rawValue,
            firstPick.rawValue,
            bluePicks.joined(separator: ","),
            redPicks.joined(separator: ","),
            bans.sorted().joined(separator: ","),
            myBlueSlot.map(String.init) ?? "",
            phase == .ban ? blueIntents.sorted().joined(separator: ",") : ""
        ].joined(separator: "|")
    }
}

struct PickReason: Identifiable, Hashable, Codable {
    let type: String      // "map", "syn", "con", "pick", "ban"
    let value: Double
    let text: String

    var id: String { "\(type)|\(text)" }
    var isPositive: Bool { value >= 0 }
}

struct LineStep: Hashable, Codable {
    let side: String      // "a" or "b"
    let key: String
}

struct PickRecommendation: Identifiable, Hashable {
    let key: String
    let displayName: String
    let winChance: Double         // 0.0...1.0 for the acting team (`wert` / `sieg`)
    let instantChance: Double     // 0.0...1.0 immediate win chance (`jetzt`)
    var expectedLine: [LineStep]  // Expected continuation picks (`linie`)
    let gamesCount: Int
    var reasons: [PickReason]
    var partnerKey: String?       // Suggested 2nd pick on double-pick turns (`linie[0]` if same team)
    var counterRankGain: Int      // From `lvKonter`: places gained due to enemy picks (>= 10 highlighted)
    var lastPickDanger: LastPickDanger?
    var chanceAfter: Double? = nil // Chance right after this pick (with partner), the number the website shows

    /// What the apps show; `winChance` (look-ahead) only decides order and grades.
    var shownChance: Double { chanceAfter ?? winChance }

    /// Expected answers after this pick, without the own partner of a double pick.
    var nextSteps: [LineStep] {
        if let p = partnerKey, expectedLine.first?.key == p { return Array(expectedLine.dropFirst()) }
        return expectedLine
    }

    /// What the other team most likely picks right after this (website `gegDanach`).
    func reply(to team: TeamColor?) -> String? {
        guard let step = nextSteps.first, let team else { return nil }
        return (step.side == "a") == (team == .blue) ? nil : step.key
    }

    var id: String {
        if let p = partnerKey { return "\(key)+\(p)" }
        return key
    }

    var winPercentInt: Int {
        Int((shownChance * 100.0).rounded())
    }

    var portraitURL: URL? {
        BrawlerCatalog.portraitURL(for: key)
    }
}

struct BanRecommendation: Identifiable, Hashable {
    let key: String
    let displayName: String
    let score: Double
    let reason: String

    var id: String { key }

    var portraitURL: URL? {
        BrawlerCatalog.portraitURL(for: key)
    }
}

struct SlengineEvaluation: Equatable {
    let mapKey: String
    let mapName: String
    let modeKey: String
    let blueWinChance: Double          // 0.0...1.0 win probability for Blue (your team)
    let activeTeam: TeamColor?         // Whose turn is being evaluated
    let isBanPhase: Bool
    let isDoublePick: Bool
    let dataConfidence: Double         // 0.0...1.0 from `sicher()`
    let recommendations: [PickRecommendation]
    let banRecommendations: [BanRecommendation]
    let topAdvantage: AdvantageBreakdown?
    let matchups: MatchupSummary?
    let latencyMs: Int
    var p11LostWinPoints: Double? = nil
    var p11SkippedBestName: String? = nil
    /// The player's own filter, only while it applies to this pick.
    var pool: PickPool? = nil
    /// Nobody from `pool` fits here, so the suggestions are the best of all.
    var poolMissed: Bool = false

    var topPick: PickRecommendation? {
        recommendations.first
    }

    var alternatives: [PickRecommendation] {
        Array(recommendations.dropFirst().prefix(4))
    }

    var blueWinPercent: Int {
        Int((blueWinChance * 100.0).rounded())
    }

    var bo3: Bo3SetDistribution {
        Bo3SetDistribution.compute(blueGameWinChance: blueWinChance)
    }
}
