import Foundation

// MARK: - Chess-Style Pick Grading (exact port of `lvKlasse`, `NOTE_TXT`, `LV_NFARBE`, `lvGenau` from live-ui.js)

enum PickGrade: String, Codable, Hashable, CaseIterable {
    case brill   // !! Diamond (#22d3ee)
    case best    // Star (#3ecf8e)
    case gut     // !  Up Arrow (#9be7c4)
    case komf    // Heart (#f9a8d4)
    case ok      // Bar (#e8e8f0)
    case ung     // ?! Down Arrow (#ffc94d)
    case fehl    // ?  Cross (#fb923c)
    case patz    // ?? Warning Triangle (#ff4d6a)

    var colorHex: UInt32 {
        switch self {
        case .brill: return 0x22D3EE
        case .best: return 0x3ECF8E
        case .gut: return 0x9BE7C4
        case .komf: return 0xF9A8D4
        case .ok: return 0xE8E8F0
        case .ung: return 0xFFC94D
        case .fehl: return 0xFB923C
        case .patz: return 0xFF4D6A
        }
    }

    func label(english: Bool = false) -> String {
        switch self {
        case .brill: return english ? L("Brilliant") : "Brillant"
        case .best: return english ? L("Best move") : "Bester Zug"
        case .gut: return english ? L("Strong") : "Stark"
        case .komf: return english ? L("Comfort pick") : "Komfort-Pick"
        case .ok: return english ? L("Solid") : "Solide"
        case .ung: return english ? L("Inaccurate") : "Ungenau"
        case .fehl: return english ? L("Mistake") : "Fehler"
        case .patz: return english ? L("Blunder") : "Patzer"
        }
    }

    func shortLabel(english: Bool = false) -> String {
        switch self {
        case .brill: return english ? L("Brilliant") : "Brillant"
        case .best: return english ? L("Best") : "Bester"
        case .gut: return english ? L("Strong") : "Stark"
        case .komf: return english ? L("Comfort") : "Komfort"
        case .ok: return english ? L("Solid") : "Solide"
        case .ung: return english ? L("Inaccurate") : "Ungenau"
        case .fehl: return english ? L("Mistake") : "Fehler"
        case .patz: return english ? L("Blunder") : "Patzer"
        }
    }

    /// Exact port of `lvKlasse(v)` from `live-ui.js` (Build 612).
    static func classify(loss: Double, rank: Int, gap: Double, isComfort: Bool = false) -> PickGrade {
        if loss < 0.003 {
            return (rank == 1 && gap >= 0.02) ? .brill : .best
        }
        if loss < 0.015 { return .gut }
        if loss < 0.08 && isComfort { return .komf }
        if loss < 0.04 { return .ok }
        if loss < 0.08 { return .ung }
        if loss < 0.15 { return .fehl }
        return .patz
    }
}

/// Recorded evaluation of a single picked brawler in the draft history (`S.verlauf` in live-ui.js).
struct PickHistoryEntry: Identifiable, Codable, Hashable {
    let brawlerKey: String
    let team: TeamColor
    let rank: Int                 // 1 = best, 2 = 2nd best, etc. (0 if unknown)
    let loss: Double              // verlust: best.wert - picked.wert (>= 0)
    let gap: Double               // z[0].wert - z[1].wert
    let deltaFromBefore: Double   // team win chance after - before (signed, e.g. +0.042)
    var blueChanceAfter: Double   // pA after this pick (for win-chance curve)
    let bestAlternativeKey: String?
    let grade: PickGrade

    var id: String { "\(team.rawValue)|\(brawlerKey)" }

    var shownDelta: Double { SlengineAnalytics.shownDelta(deltaFromBefore, loss: loss) }

    /// Shows better alternative icon when `loss >= 0.03` (Build 630/640).
    var notableBetterKey: String? {
        guard loss >= 0.03, let alt = bestAlternativeKey, alt != brawlerKey else { return nil }
        return alt
    }
}

// MARK: - Calibrated Bo3 Set Distribution (exact port of `LV_ERG_W` / `lvErg` from live-ui.js Build 535)

struct Bo3SetDistribution: Equatable {
    let p20: Double   // Blue wins 2:0
    let p21: Double   // Blue wins 2:1
    let p12: Double   // Blue loses 1:2
    let p02: Double   // Blue loses 0:2

    var blueSetWinChance: Double { p20 + p21 }
    var values: [Double] { [p20, p21, p12, p02] }
    static let labels = ["2:0", "2:1", "1:2", "0:2"]

    var mostLikelyIndex: Int {
        var best = 0
        let arr = values
        for i in 1..<arr.count where arr[i] > arr[best] { best = i }
        return best
    }

    var mostLikelyLabel: String { Self.labels[mostLikelyIndex] }
    var mostLikelyPercent: Int { Int((values[mostLikelyIndex] * 100.0).rounded()) }
    var blueSetPercent: Int { Int((blueSetWinChance * 100.0).rounded()) }

    /// Exact coefficients calibrated on 18,567 real Brawl Stars Bo3 sets (`LV_ERG_W` in live-ui.js).
    private static let weights: [(Double, Double, Double)] = [
        (0.2274, 0.7735, 0.1343),
        (-0.2188, 0.3709, -0.1066),
        (-0.2190, -0.3271, -0.0481),
        (0.2103, -0.8173, 0.0204)
    ]

    static func compute(blueGameWinChance pb: Double) -> Bo3SetDistribution {
        let q = min(0.9999, max(0.0001, pb))
        let z = log(q / (1.0 - q))
        let scores = weights.map { w in w.0 + w.1 * z + w.2 * abs(z) }
        let mx = scores.max() ?? 0
        let exps = scores.map { exp($0 - mx) }
        let sum = exps.reduce(0, +)
        let probs = exps.map { $0 / max(1e-9, sum) }
        return Bo3SetDistribution(p20: probs[0], p21: probs[1], p12: probs[2], p02: probs[3])
    }

    /// The same once games of the set are played (`score` from our side, "1:0"): what cannot happen any more has 0.
    static func compute(blueGameWinChance pb: Double, score: String?) -> Bo3SetDistribution {
        let all = compute(blueGameWinChance: pb)
        // In half of the sets that go to a third game Blue won the first one.
        let w: [Double]
        switch score {
        case "1:0": w = [1, 0.5, 0.5, 0]
        case "0:1": w = [0, 0.5, 0.5, 1]
        case "1:1": w = [0, 1, 1, 0]
        case let s? where labels.contains(s): w = labels.map { $0 == s ? 1 : 0 }
        default: return all
        }
        let p = zip(all.values, w).map { $0 * $1 }
        let sum = p.reduce(0, +)
        return Bo3SetDistribution(p20: p[0] / sum, p21: p[1] / sum, p12: p[2] / sum, p02: p[3] / sum)
    }
}

/// What the running set brings: Elo for 2:0, 2:1, 1:2 and 0:2 and the games played so far.
struct SetElo: Equatable {
    var stakes: [Int]
    var score: String?
    /// Below Masters the game counts alone and in a team differently, so the numbers are only close.
    var inexact = false
}

/// A way the set can still end; `elo` = what it brings, nil while the lobby is unknown and below Masters.
struct SetEnd: Equatable {
    let index: Int
    let percent: Int
    let elo: Int?

    var label: String { Bo3SetDistribution.labels[index] }
    var eloText: String? { elo.map { $0 > 0 ? "+\($0)" : $0 < 0 ? "−\(-$0)" : "±0" } }

    static func of(_ blueWinChance: Double, _ elo: SetElo?) -> [SetEnd] {
        let known = elo.flatMap { $0.stakes.count == 4 && !$0.inexact ? $0.stakes : nil }
        return Bo3SetDistribution.compute(blueGameWinChance: blueWinChance, score: elo?.score).values.enumerated()
            .filter { $0.element > 0 }
            .map { SetEnd(index: $0.offset, percent: Int(($0.element * 100).rounded()), elo: known?[$0.offset]) }
    }

    /// Chance to win the set now. A set that is over keeps the chance of its draft.
    static func bluePercent(_ blueWinChance: Double, _ elo: SetElo?) -> Int {
        let running = elo?.score.flatMap { Bo3SetDistribution.labels.contains($0) ? nil : $0 }
        return min(99, max(1, Bo3SetDistribution.compute(blueGameWinChance: blueWinChance, score: running).blueSetPercent))
    }
}

// MARK: - Formatting, Confidence & Accuracy Helpers

enum SlengineAnalytics {
    /// Exact port of `lvPkt` from `live-ui.js` (e.g. "+4,2" or "−2,1").
    /// One rule for every number at a pick (website `lvPktW`): from 3 points behind the best pick, the gap is shown.
    static func shownDelta(_ delta: Double, loss: Double) -> Double { loss >= 0.03 ? -loss : delta }

    static func formatPoints(_ value: Double, english: Bool = false) -> String {
        let rounded = (value * 1000.0).rounded() / 10.0
        let sign = rounded > 0.05 ? "+" : (rounded < -0.05 ? "−" : "±")
        let formatted = String(format: "%.1f", abs(rounded))
        let localized = english ? formatted : formatted.replacingOccurrences(of: ".", with: ",")
        return "\(sign)\(localized)"
    }

    /// Exact port of `lvSicher(p)` from `live-ui.js`.
    static func edgeLabel(winChance: Double, english: Bool = false) -> (text: String, tone: Int) {
        let v = winChance * 100.0
        if v >= 60 { return (english ? L("clear edge") : "klar vorne", 2) }
        if v >= 54 { return (english ? L("slight edge") : "leicht vorne", 1) }
        if v > 46 { return (english ? L("open") : "offen", 0) }
        if v > 40 { return (english ? L("slight deficit") : "leicht hinten", -1) }
        return (english ? L("clear deficit") : "klar hinten", -2)
    }

    /// Exact port of `lvGenau(seite)` from `live-ui.js` (0...100 accuracy score per team).
    static func teamAccuracy(history: [PickHistoryEntry], team: TeamColor) -> Int? {
        let filtered = history.filter { $0.team == team }
        guard !filtered.isEmpty else { return nil }
        let sum = filtered.reduce(0.0) { acc, entry in
            acc + max(0.0, 1.0 - entry.loss / 0.1)
        }
        return Int((sum / Double(filtered.count) * 100.0).rounded())
    }
}

// MARK: - Slengine Style, Model & Factor Settings (`S.stil`, `S.modell`, `S.fak`, `S.ra/rb`)

enum SlengineStyle: String, Codable, CaseIterable, Identifiable {
    case zahlen
    case sicher
    case konter
    case team
    case meta
    case auto

    var id: String { rawValue }

    func title(english: Bool = false) -> String {
        switch self {
        case .zahlen: return english ? L("Win") : "Gewinnen"
        case .sicher: return english ? L("Safe") : "Sicher"
        case .konter: return "Counter"
        case .team: return "Teamplay"
        case .meta: return english ? L("Meta") : "Meta"
        case .auto: return english ? L("Auto") : "Auto"
        }
    }
}

enum SlengineModelKind: String, Codable, CaseIterable, Identifiable {
    case ranked   // Mix (Ranked + Pro)
    case pro      // Pro Scrims

    var id: String { rawValue }

    func title(english: Bool = false) -> String {
        switch self {
        case .ranked: return "Ranked + Pro"
        case .pro: return "Pro"
        }
    }
}

struct SlengineFactors: Codable, Equatable {
    var map: Bool = true
    var con: Bool = true
    var syn: Bool = true
    var pick: Bool = true
    var ban: Bool = true
    var risk: Bool = true

    var asDictionary: [String: Int] {
        [
            "map": map ? 1 : 0,
            "con": con ? 1 : 0,
            "syn": syn ? 1 : 0,
            "pick": pick ? 1 : 0,
            "ban": ban ? 1 : 0,
            "risk": risk ? 1 : 0
        ]
    }
}

/// Looks of the floating window (same names as in the Android app).
enum OverlayStyle: String, Codable, CaseIterable {
    case classic = "klassisch", broadcast = "uebertragung", cards = "karten", island = "insel", dock = "sockel", rail = "fuge"

    func name(english: Bool) -> String {
        switch self {
        case .classic: return english ? L("Classic") : "Klassisch"
        case .broadcast: return english ? L("Broadcast") : "Übertragung"
        case .cards: return english ? L("Cards") : "Karten"
        case .island: return english ? L("Island") : "Insel"
        case .dock: return english ? L("Dock") : "Sockel"
        case .rail: return english ? L("Side rail") : "Seitenleiste"
        }
    }

    /// In two words, for whom a look is made.
    func purpose(english: Bool) -> String {
        switch self {
        case .classic: return english ? L("Shows everything") : "Zeigt alles"
        case .broadcast: return english ? L("For streams") : "Für Streams"
        case .cards: return english ? L("With matchups") : "Mit Duellen"
        case .island: return english ? L("Small and brief") : "Klein und knapp"
        case .dock: return english ? L("Very flat") : "Ganz flach"
        case .rail: return english ? L("Narrow") : "Schmal"
        }
    }
}

/// How the floating window looks and behaves.
struct OverlayLook: Codable, Equatable {
    var style: OverlayStyle = .classic
    /// Full-body figures instead of the flat icons at the suggestion.
    var figures = false
    /// Together with `figures`: the figure leans out of the coloured tile of the flat icon.
    var mix = false
    /// Every brawler in the colour of its own icon.
    var colors = false
    var names = true
    /// Gadget and Star Power next to the name.
    var build = true
    /// Short message with the rating after every pick.
    var pickMessage = true
    /// A thin strip while the match plays, the whole window with the next draft.
    var slimInMatch = true
    var reduceMotion = false
    /// Cards: 0 suggestions, 1 what happens next, 2 duels.
    var card = 0

    init() {}

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        func flag(_ k: CodingKeys, _ fallback: Bool) -> Bool { (try? c.decodeIfPresent(Bool.self, forKey: k)) ?? fallback }
        style = (try? c.decodeIfPresent(OverlayStyle.self, forKey: .style)) ?? .classic
        figures = flag(.figures, false)
        mix = flag(.mix, false)
        colors = flag(.colors, false)
        names = flag(.names, true)
        build = flag(.build, true)
        pickMessage = flag(.pickMessage, true)
        slimInMatch = flag(.slimInMatch, true)
        reduceMotion = flag(.reduceMotion, false)
        card = min(2, max(0, (try? c.decodeIfPresent(Int.self, forKey: .card)) ?? 0))
    }
}

struct SlengineSettings: Codable, Equatable {
    var style: SlengineStyle = .zahlen
    var model: SlengineModelKind = .ranked
    var factors: SlengineFactors = SlengineFactors()
    var rankBlue: Int = 0   // 0 = egal, 1..7 = Bronze..Pro
    var rankRed: Int = 0
    /// Everything except German uses the English texts; `lang` then says into which language they are translated.
    var english: Bool = false
    var lang: String? = nil
    var onlyPower11: Bool = false
    /// "Must have", also without "Only Power 11".
    var needs = BuildNeeds()
    var onlyFavorites: Bool = false
    var favoriteBrawlerKeys: [String] = []
    var plannedPick: String?
    var soundOnlyOnMyTurn = false
    var voiceCallouts: Bool = false
    var overlay = OverlayLook()

    private enum CodingKeys: String, CodingKey {
        case style, model, factors, rankBlue, rankRed, english, lang, onlyPower11, needs, onlyFavorites, favoriteBrawlerKeys, plannedPick, soundOnlyOnMyTurn, voiceCallouts, overlay
    }

    init() {}

    var language: String {
        guard english else { return "de" }
        guard let lang, lang != "de", SlesLang.all.contains(where: { $0.code == lang }) else { return "en" }
        return lang
    }

    mutating func setLanguage(_ code: String) {
        lang = code
        english = code != "de"
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        style = .zahlen // No longer a setting; an older choice must not stick.
        model = (try? c.decodeIfPresent(SlengineModelKind.self, forKey: .model)) ?? .ranked
        factors = (try? c.decodeIfPresent(SlengineFactors.self, forKey: .factors)) ?? SlengineFactors()
        rankBlue = (try? c.decodeIfPresent(Int.self, forKey: .rankBlue)) ?? 0
        rankRed = (try? c.decodeIfPresent(Int.self, forKey: .rankRed)) ?? 0
        english = (try? c.decodeIfPresent(Bool.self, forKey: .english)) ?? false
        lang = try? c.decodeIfPresent(String.self, forKey: .lang)
        onlyPower11 = (try? c.decodeIfPresent(Bool.self, forKey: .onlyPower11)) ?? false
        needs = (try? c.decodeIfPresent(BuildNeeds.self, forKey: .needs)) ?? BuildNeeds()
        onlyFavorites = (try? c.decodeIfPresent(Bool.self, forKey: .onlyFavorites)) ?? false
        favoriteBrawlerKeys = (try? c.decodeIfPresent([String].self, forKey: .favoriteBrawlerKeys)) ?? []
        if let key = try? c.decode(String.self, forKey: .plannedPick) { plannedPick = BrawlerCatalog.info(for: key)?.key }
        soundOnlyOnMyTurn = (try? c.decode(Bool.self, forKey: .soundOnlyOnMyTurn)) ?? false
        voiceCallouts = (try? c.decodeIfPresent(Bool.self, forKey: .voiceCallouts)) ?? false
        overlay = (try? c.decodeIfPresent(OverlayLook.self, forKey: .overlay)) ?? OverlayLook()
    }
}

/// Instant pre-lock hover evaluation (`lvVorNote` from live-ui.js line 380).
struct HoverPreGrade: Codable, Hashable, Equatable {
    let brawlerKey: String
    let grade: PickGrade
    let deltaText: String
    let isPositive: Bool
}

// MARK: - Advantage Breakdown, Matchups & Danger Warnings

struct AdvantageBreakdown: Equatable, Hashable {
    let mapPoints: Double     // pp
    let pickBanPoints: Double // pp
    let synergyPoints: Double // pp
    let counterPoints: Double // pp
    let riskPoints: Double    // pp
}

struct LastPickDanger: Equatable, Hashable, Codable {
    let counterKey: String
    let counterName: String
    let cost: Double          // positive probability drop (e.g. 0.048 = -4.8 pp)

    var costPointsText: String {
        SlengineAnalytics.formatPoints(-cost)
    }
}

struct MatchupCell: Identifiable, Equatable, Hashable {
    let ownKey: String
    let enemyKey: String
    let edgePoints: Double    // positive favors Blue/own

    var id: String { "\(ownKey)>\(enemyKey)" }
}

struct MatchupThreat: Equatable, Hashable {
    let ownKey: String
    let counterKey: String
    let points: Double
}

struct MatchupSummary: Equatable, Hashable {
    let tau: Double
    let cells: [MatchupCell]
    let topThreatToUs: MatchupThreat?
}
