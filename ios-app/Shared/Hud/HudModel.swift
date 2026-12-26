import Foundation

/// A pick that has just been rated.
struct HudFresh: Equatable {
    let key: String
    let team: TeamColor
    let grade: PickGrade
    let delta: Double
    let betterKey: String?
}

/// A suggestion as the looks show it.
struct HudMove: Equatable {
    var key: String
    var name: String
    var partner: String?
    var partnerName: String?
    /// "+4,2" from the view of the team at the pick; "Ban" in the ban phase.
    var gain: String
    var color: UInt32
    /// Chance of Blue after it, nil in the ban phase and for a brawler that is only looked at.
    var chance: Int?
    var reply: String?
    var reason: String

    var keys: [String] { [key] + (partner.map { [$0] } ?? []) }
    var names: [String] { [name] + (partner.map { [partnerName ?? BrawlerCatalog.displayName(for: $0)] } ?? []) }
}

/// What the looks show, made from the payload, so that all of them know every state of a draft.
struct HudModel: Equatable {
    enum Mode { case wait, ban, pick, done }

    var mode: Mode
    var title: String
    var sub = ""
    var tag = ""
    var tagColor = HudColor.white
    var enemy = false
    var blue = 50
    var moves: [HudMove] = []
    var counter: String?
    var calculating = false
    var hover: HudMove?
    var hoverGrade: PickGrade?
    var expected: String?
    var outcomes: [Int] = []
    var blueBans: [String] = []
    var redBans: [String] = []
    var bluePicks: [String] = []
    var redPicks: [String] = []
    var duels: [LiveDuel] = []
    var course: [LiveCourseStep] = []
    var english = false

    var top: HudMove { moves[0] }

    func tx(_ de: String, _ en: String) -> String { english ? L(en) : de }

    static func verdict(_ set: Int, english: Bool) -> String {
        if set >= 60 { return english ? L("Clearly ahead") : "Klar vorn" }
        if set >= 54 { return english ? L("Slightly ahead") : "Leicht vorn" }
        if set > 46 { return english ? L("Even") : "Ausgeglichen" }
        if set > 40 { return english ? L("Slightly behind") : "Leicht hinten" }
        return english ? L("Clearly behind") : "Klar hinten"
    }

    static func from(_ p: LiveBridgePayload, english: Bool, expectedElo: Int?) -> HudModel {
        func tx(_ de: String, _ en: String) -> String { english ? L(en) : de }
        let blue = min(99, max(1, Int((p.blueWinChance * 100).rounded())))
        var m = HudModel(mode: .wait, title: "", blue: blue, english: english)
        m.blueBans = p.blueBans
        m.redBans = p.redBans
        m.bluePicks = p.bluePicks
        m.redPicks = p.redPicks
        m.duels = p.duels ?? []
        m.course = p.course ?? []

        if LiveDraftHold.isComplete(p), !p.isEvaluating {
            let set = Bo3SetDistribution.compute(blueGameWinChance: p.blueWinChance)
            m.mode = .done
            m.blue = min(99, max(1, set.blueSetPercent))
            m.title = verdict(set.blueSetPercent, english: english)
            m.outcomes = set.values.map { Int(($0 * 100).rounded()) }
            if let v = p.expectedElo ?? expectedElo {
                m.expected = tx("Erwartet", "Expected") + " " + (v > 0 ? "+\(v)" : v < 0 ? "−\(-v)" : "±0")
            }
            return m
        }
        let ban = p.phase == "ban"
        guard p.isDraftScreen, let key = p.topPickKey, p.topPickIsBan == ban, !LiveDraftHold.isComplete(p) else {
            let map = p.mapName.map { n in MapCatalog.shared.map(forKey: p.mapKey ?? n).map { MapCatalog.prettifyName(key: $0.key, rawName: $0.name) } ?? n } ?? ""
            if !p.isDraftScreen {
                m.title = tx("Warte auf Brawl Stars …", "Waiting for Brawl Stars …")
                if !p.isBroadcastActive { m.sub = tx("Erst Live starten, dann ins Spiel.", "Start live first, then open the game.") }
            } else if map.isEmpty {
                m.title = tx("Draft erkannt · Lese Map …", "Draft detected · Reading map …")
            } else if p.isEvaluating {
                m.title = english ? L("\(map) · Calculating …") : "\(map) · Rechne …"
                m.calculating = true
            } else {
                m.title = map
                m.sub = p.statusText
            }
            return m
        }
        let name = p.topPickName ?? BrawlerCatalog.displayName(for: key)
        let reason = (p.filterMissed == true ? p.pool?.missedText(english: english) : nil) ?? p.topPickReasons.first ?? ""
        if ban {
            m.mode = .ban
            m.title = tx("Ban-Phase", "Ban Phase")
            m.sub = "\(min(6, p.bans.count))/6"
            m.tag = m.title
            m.tagColor = HudColor.red
            func short(_ s: String) -> String { s.components(separatedBy: " · ").first ?? s }
            m.moves = [HudMove(key: key, name: name, gain: "Ban", color: HudColor.red, reason: short(reason))]
                + p.alternatives.prefix(2).map { HudMove(key: $0.key, name: $0.name, gain: "Ban", color: HudColor.red, reason: short($0.reason)) }
            return m
        }
        let enemy = p.activeTeam == TeamColor.red.rawValue
        let before = enemy ? 1 - p.blueWinChance : p.blueWinChance
        let mate = !enemy && p.myBlueSlot != nil && p.isMyTurnNow == false
        func ofBlue(_ v: Int) -> Int { enemy ? 100 - v : v }
        func points(_ v: Int) -> String { SlengineAnalytics.formatPoints(Double(v) / 100 - before, english: english) }
        m.mode = .pick
        m.enemy = enemy
        if p.isEvaluating && p.topPickWinPercent == nil && !enemy {
            m.title = tx("Plan B", "Plan B")
            m.tag = m.title
            m.moves = [HudMove(key: key, name: name, gain: "…", color: HudColor.white, reason: reason)]
            return m
        }
        m.title = enemy ? tx("Gegner am Zug", "Enemy turn") : mate ? tx("Mate am Zug", "Teammate's turn") : p.filterMissed != true ? p.pool?.title(english: english) ?? tx("Du bist dran", "Your turn") : tx("Du bist dran", "Your turn")
        m.tag = enemy ? tx("Gegner", "Enemy") : mate ? "Mate" : p.filterMissed == true ? tx("Alle", "All") : p.pool?.tag ?? tx("Du", "YOU")
        m.tagColor = enemy ? HudColor.red : mate ? HudColor.blue : HudColor.white
        m.counter = p.openCounterKey
        let win = p.topPickWinPercent ?? Int((before * 100).rounded())
        let gain = p.topInstantDeltaText ?? points(win)
        m.moves = [HudMove(
            key: key, name: name, partner: p.topPartnerKey, partnerName: p.topPartnerName, gain: gain,
            color: enemy ? HudColor.red : gain.hasPrefix("+") ? HudColor.green : gain.hasPrefix("−") ? HudColor.red : HudColor.white,
            chance: ofBlue(win), reply: p.topReply, reason: reason
        )]
        m.moves += p.alternatives.prefix(2).map { a in
            let g = a.deltaText ?? points(a.winPercent)
            let v = Double(g.dropFirst().replacingOccurrences(of: ",", with: ".")) ?? 0
            return HudMove(
                key: a.key, name: a.name, partner: a.partnerKey, partnerName: a.partnerName, gain: g,
                color: g.hasPrefix("−") && v >= 3 ? HudColor.red : HudColor.white, chance: ofBlue(a.winPercent), reply: a.reply, reason: a.reason
            )
        }
        if let looked = enemy ? p.hoveringRed : p.hoveringBlue, let grade = enemy ? p.hoverRedGrade : p.hoverBlueGrade {
            m.hoverGrade = grade
            m.hover = HudMove(
                key: looked, name: BrawlerCatalog.displayName(for: looked), gain: (enemy ? p.hoverRedDeltaText : p.hoverBlueDeltaText) ?? "",
                color: HudColor.of(grade), reason: grade.label(english: english)
            )
        }
        return m
    }

    /// While a brawler is selected in the game: that one with its rating first, then the suggestions.
    var shown: HudModel {
        guard let hover else { return self }
        var m = self
        m.moves.insert(hover, at: 0)
        m.tag = tx("Auswahl", "Selected")
        m.tagColor = enemy ? HudColor.red : HudColor.white
        m.counter = nil
        return m
    }
}

/// 0xAARRGGBB
enum HudColor {
    static let bg: UInt32 = 0xFF0A0A0A
    static let el: UInt32 = 0xFF1F1F22
    static let black: UInt32 = 0xFF000000
    static let white: UInt32 = 0xFFFAFAFA
    static let ink: UInt32 = 0xFF0A0A0A
    static let muted: UInt32 = 0xFFB4B4BC
    static let line: UInt32 = 0x2EFFFFFF
    static let blue: UInt32 = 0xFF5B9BFF
    static let red: UInt32 = 0xFFFF6B81
    static let green: UInt32 = 0xFF3ECF8E
    static let yellow: UInt32 = 0xFFFFC94D

    static func of(_ g: PickGrade) -> UInt32 { 0xFF000000 | (g.colorHex & 0xFFFFFF) }
    static func alpha(_ c: UInt32, _ a: Double) -> UInt32 { (c & 0xFFFFFF) | (UInt32(min(255, max(0, a * 255))) << 24) }
    static func mix(_ a: UInt32, _ b: UInt32, _ q: Double) -> UInt32 {
        var out: UInt32 = 0xFF000000
        for shift in [16, 8, 0] as [UInt32] {
            let x = Double((a >> shift) & 0xFF), y = Double((b >> shift) & 0xFF)
            out |= UInt32((x + (y - x) * min(1, max(0, q))).rounded()) << shift
        }
        return out
    }
}
