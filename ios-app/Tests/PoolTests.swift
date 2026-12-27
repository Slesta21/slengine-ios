import Foundation

/// "Only Power 11" and "Only favorites": the same cases as the Android test PickPoolTest.
func runPoolTests() {
    let order = ["NORI", "LOU", "SHELLY", "COLT", "BO", "NITA"]
    let answer: [String: Any] = ["ok": true, "chance": 0.5, "vorschlaege": order.enumerated().map { i, k in
        ["k": k, "sieg": 0.60 - Double(i) * 0.02, "jetzt": 0.60 - Double(i) * 0.02] as [String: Any]
    }]
    func draft(slot: Int? = nil, first: TeamColor = .blue) -> DraftSnapshot {
        var d = DraftSnapshot(mapKey: "BELLESROCK", mapName: "Belle's Rock", modeKey: "KNOCKOUT", phase: .pick, firstPick: first, bluePicks: [], redPicks: [], bans: [])
        d.myBlueSlot = slot
        return d
    }
    func settings(p11: Bool = false, fav: Bool = false) -> SlengineSettings {
        var s = SlengineSettings()
        s.onlyPower11 = p11
        s.onlyFavorites = fav
        return s
    }
    func eval(_ d: DraftSnapshot, _ s: SlengineSettings, _ p11: Set<String> = [], _ fav: Set<String> = []) -> SlengineEvaluation {
        SlengineAPIClient.shared.parse(json: answer, draft: d, settings: s, p11Keys: p11, favoriteKeys: fav)
    }
    func hud(_ e: SlengineEvaluation, _ d: DraftSnapshot, english: Bool = false) -> HudModel {
        let p = LiveBridgePayload.from(draft: d, evaluation: e, english: english, onlyP11Active: e.pool?.power11 == true, onlyFavoritesActive: e.pool?.favorites == true)
        return HudModel.from(p, english: english, elo: nil)
    }
    test("during bans protect our opener, the planned pick and team intent") {
        var d = draft(slot: 0)
        d.phase = .ban
        d.blueIntents = ["LOU"]
        d.bans = ["NITA"]
        let matchup: [String: Any] = [
            "wir": ["MAX"], "tau": 1.0,
            "schlecht": [[["PIPER", -0.17], ["LOU", -0.16], ["NITA", -0.14], ["JANET", -0.11]]]
        ]
        var s = settings(fav: true)
        s.plannedPick = "MAX"
        let ranking: [String: Any] = ["vorschlaege": [["k": "COLT", "sieg": 0.7], ["k": "PIPER", "sieg": 0.6]]]
        func result() -> SlengineEvaluation {
            SlengineAPIClient.shared.parse(json: ranking, draft: d, settings: s, favoriteKeys: ["PIPER"], counterMatchups: matchup)
        }
        let first = result()
        expect(first.topPick?.key, "PIPER")
        expect(first.banRecommendations.first?.key, "JANET")
        let previous = LiveBridgePayload.from(draft: d, evaluation: first)
        expect(previous.topPickKey, "JANET")
        d.blueIntents.insert("JANET")
        expect(LiveBridgePayload.pendingEvaluation(from: d, previous: previous).topPickKey, nil)
        expect(LiveBridgePayload.from(draft: d, evaluation: result()).topPickKey, nil)
        d.firstPick = .red
        expect(result().banRecommendations.first?.key, "PIPER")
        expect((try? JSONDecoder().decode(SlengineSettings.self, from: JSONEncoder().encode(s)))?.plannedPick, "MAX")
        expect((try? JSONDecoder().decode(SlengineSettings.self, from: Data("{}".utf8)))?.plannedPick, nil)
    }
    test("plan B follows a confirmed steal, not an enemy suggestion or hover") {
        var d = draft(slot: 1, first: .red)
        let ranking: [String: Any] = ["vorschlaege": [["k": "PIPER", "sieg": 0.6, "linie": [["s": "a", "k": "MAX"]]]]]
        let e = SlengineAPIClient.shared.parse(json: ranking, draft: d)
        let prev = LiveBridgePayload.from(draft: d, evaluation: e)
        d.hoveringRed = "PIPER"
        expect(LiveBridgePayload.pendingEvaluation(from: d, previous: prev, planned: "PIPER").topPickKey, "PIPER")
        d.redPicks = ["PIPER"]
        let pending = LiveBridgePayload.pendingEvaluation(from: d, previous: prev, planned: "PIPER")
        expect(pending.topPickKey, "MAX")
        expect(pending.topPickWinPercent, nil)
        expect(HudModel.from(pending, english: true, elo: nil).title, "Plan B")
        expect(LiveBridgePayload.pendingEvaluation(from: d, previous: prev).topPickKey, nil)
        let pool = PickPool(keys: ["BO"], power11: true, favorites: false)
        expect(LiveBridgePayload.pendingEvaluation(from: d, previous: prev, planned: "PIPER", pool: pool).topPickKey, nil)
        d.bans = ["MAX"]
        expect(LiveBridgePayload.pendingEvaluation(from: d, previous: prev, planned: "PIPER").topPickKey, nil)
    }
    test("plan B after a teammate takes the first half of a pair") {
        var d = draft(slot: 1, first: .red)
        d.redPicks = ["BO"]
        let duo = eval(d, settings())
        let prev = LiveBridgePayload.from(draft: d, evaluation: duo)
        expect(prev.topPickKey, "NORI")
        expect(prev.topPartnerKey, "LOU")
        d.bluePicks = ["NORI"]
        let backup = LiveBridgePayload.pendingEvaluation(from: d, previous: prev)
        expect(backup.topPickKey, "LOU")
        expect(backup.topPartnerKey, nil)
        expect(backup.topInstantDeltaText, nil)
        expect(backup.topPickWinPercent, nil)
        d.mapKey = "OTHER"
        expect(LiveBridgePayload.pendingEvaluation(from: d, previous: prev).topPickKey, nil)
    }
    test("turn sounds require a known own turn or a changed suggestion") {
        var d = draft(slot: 0)
        expect(d.needsTurnAlert(after: nil, previousPick: nil, pick: "MAX"), true)
        expect(d.needsTurnAlert(after: d, previousPick: "MAX", pick: "MAX"), false)
        expect(d.needsTurnAlert(after: d, previousPick: "MAX", pick: "BO"), true)
        d.myBlueSlot = nil
        expect(d.needsTurnAlert(after: nil, previousPick: nil, pick: "MAX"), false)
        d.myBlueSlot = 0
        d.phase = .ban
        expect(d.needsTurnAlert(after: nil, previousPick: nil, pick: "MAX"), false)
    }
    test("last pick exposure and a competitive low-volume alternative") {
        var d = draft()
        d.bluePicks = ["MANDY", "MAX"]
        d.redPicks = ["NAJIA", "BERRY"]
        let rows: [[String: Any]] = [
            ["k": "VINCE", "sieg": 0.60, "daten": 900],
            ["k": "BO", "sieg": 0.59, "daten": 800, "gefahr": ["k": "KIT", "p": 0.07]],
            ["k": "COLT", "sieg": 0.58, "daten": 700],
            ["k": "LOU", "sieg": 0.575, "daten": 600],
            ["k": "NITA", "sieg": 0.57, "daten": 500],
            ["k": "GUS", "sieg": 0.565, "daten": 100]
        ]
        func picks() -> [PickRecommendation] {
            SlengineAPIClient.shared.parse(json: ["vorschlaege": rows], draft: d).recommendations
        }
        expect(Array(picks().prefix(3).map(\.key)), ["COLT", "LOU", "GUS"])
        expect(picks().first?.winChance, 0.58)
        d.bans = ["EDGAR"]
        expect(picks().first?.key, "VINCE")
        expect(picks()[2].key, "LOU")
        d.bans = []
        d.firstPick = .red
        d.redPicks.append("GRAY")
        expect(picks().first?.key, "VINCE")
    }
    test("season 57 close picks depend on composition, opponents and mode") {
        var d = draft()
        d.bluePicks = ["LOU", "MAX"]
        d.redPicks = ["BO", "NITA"]
        d.modeKey = "GEMGRAB"
        func top(_ first: String, _ second: String, _ chance: Double = 0.59) -> String? {
            let rows: [[String: Any]] = [["k": first, "sieg": 0.60], ["k": second, "sieg": chance]]
            return SlengineAPIClient.shared.parse(json: ["vorschlaege": rows], draft: d).topPick?.key
        }
        expect(top("GALE", "AMBER"), "AMBER")
        expect(top("GALE", "AMBER", 0.55), "GALE")
        d.modeKey = "HOTZONE"
        expect(top("JANET", "GRIFF"), "JANET")
        d.bluePicks = ["MORTIS", "MAX"]
        expect(top("JANET", "GRIFF"), "GRIFF")
        d.modeKey = "KNOCKOUT"
        expect(top("JANET", "GRIFF"), "JANET")
        expect(top("BROCK", "JANET"), "JANET")
        d.bans = ["MINA"]
        expect(top("BROCK", "JANET"), "BROCK")
        d.bans = []
        d.redPicks = ["BROCK", "NITA"]
        expect(top("JANET", "MINA"), "MINA")
        d.bluePicks = ["MANDY", "MAX"]
        expect(top("JANET", "GALE"), "GALE")
        d.modeKey = "HEIST"
        expect(top("JANET", "MINA"), "JANET")
    }
    test("one filter") {
        let e = eval(draft(), settings(fav: true), [], ["COLT", "BO"])
        expect(e.recommendations.map(\.key), ["COLT", "BO"])
        expect(e.p11SkippedBestName, "Nori")
        expect(e.poolMissed, false)
        expect(hud(e, draft()).tag, "Fav")
        expect(hud(e, draft()).title, "Dein Favorit")
    }
    test("both filters") {
        let e = eval(draft(), settings(p11: true, fav: true), ["LOU", "COLT"], ["COLT", "BO"])
        expect(e.recommendations.map(\.key), ["COLT"])
        expect(hud(e, draft()).tag, "P11 + Fav")
    }
    test("nobody fits") {
        for e in [eval(draft(), settings(p11: true, fav: true), ["LOU"], ["BO"]), eval(draft(), settings(fav: true), [], ["MORTIS"])] {
            expect(e.poolMissed, true)
            expect(e.topPick?.key, "NORI")
            expect(e.p11SkippedBestName, nil)
            expect(hud(e, draft()).tag, "Alle")
            expect(hud(e, draft()).top.reason, "Kein Favorit passt")
        }
    }
    test("filter without a list") {
        let e = eval(draft(), settings(p11: true, fav: true))
        expect(e.pool, nil)
        expect(e.recommendations.count, 6)
        expect(hud(e, draft()).tag, "Du")
    }
    test("others see everything") {
        let s = settings(fav: true)
        expect(eval(draft(first: .red), s, [], ["BO"]).pool, nil)
        expect(eval(draft(slot: 2), s, [], ["BO"]).topPick?.key, "NORI")
        expect(eval(draft(slot: 0), s, [], ["BO"]).topPick?.key, "BO")
    }
    test("asked by name") {
        expect(PickPool.of(settings(fav: true), p11Keys: [], favoriteKeys: ["COLT", "BO"])?.askFor, ["BO", "COLT"])
        expect(PickPool(keys: Set((1...41).map { "B\($0)" }), power11: true, favorites: false).askFor, [])
    }
    test("must have") {
        var s = settings()
        s.needs = BuildNeeds(starPower: true)
        let e = eval(draft(), s, ["COLT", "BO"])
        expect(e.recommendations.map(\.key), ["COLT", "BO"])
        func hud2(_ d: DraftSnapshot, _ e: SlengineEvaluation) -> HudModel { HudModel.from(LiveBridgePayload.from(draft: d, evaluation: e, english: false, mustHaveActive: true), english: false, elo: nil) }
        expect(hud2(draft(), e).tag, "Build")
        expect(hud2(draft(), e).title, "Passt zu dir")
        let none = eval(draft(), s, ["MORTIS"])
        expect(none.poolMissed, true)
        expect(none.topPick?.key, "NORI")
        expect(none.pool?.missedText(english: false), "Keiner hat alles")
        s.onlyPower11 = true
        s.onlyFavorites = true
        expect(eval(draft(), s, ["COLT", "BO"], ["BO"]).recommendations.map(\.key), ["BO"])
        s.needs.buffies = 2
        expect((try? JSONDecoder().decode(SlengineSettings.self, from: JSONEncoder().encode(s)))?.needs, s.needs)
        expect((try? JSONDecoder().decode(SlengineSettings.self, from: Data("{\"minBuffies\":2}".utf8)))?.needs, BuildNeeds())
    }
    test("tags") {
        for s in ["2pp8y9qr", " #2PP8Y9QR ", "#2PP 8Y9QR", "Tag: #2PP8Y9QR (me)"] { expect(PlayerTag.clean(s), "2PP8Y9QR", s) }
        expect(PlayerTag.clean("#2ppo8"), "2PP08")
        expect(PlayerTag.isValid(PlayerTag.clean("hello world")), false)
        expect(PlayerTag.isValid(""), false)
    }
}
