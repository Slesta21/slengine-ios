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
        return HudModel.from(p, english: english, expectedElo: nil)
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
    test("buffies") {
        let own: Set<String> = ["EDGAR", "NITA", "BO", "HANK"], buffies = ["EDGAR": 3, "NITA": 1, "BO": 0]
        expect(PickPool.ready(own, buffies: buffies, min: 0), own)
        expect(PickPool.ready(own, buffies: buffies, min: 1), ["EDGAR", "NITA", "HANK"])
        expect(PickPool.ready(own, buffies: buffies, min: 3), ["EDGAR", "HANK"])
        expect(PickPool.ready(own, buffies: nil, min: 3), own)
        var s = SlengineSettings()
        s.minBuffies = 2
        expect((try? JSONDecoder().decode(SlengineSettings.self, from: JSONEncoder().encode(s)))?.minBuffies, 2)
        expect((try? JSONDecoder().decode(SlengineSettings.self, from: Data("{}".utf8)))?.minBuffies, 0)
    }
    test("tags") {
        for s in ["2pp8y9qr", " #2PP8Y9QR ", "#2PP 8Y9QR", "Tag: #2PP8Y9QR (me)"] { expect(PlayerTag.clean(s), "2PP8Y9QR", s) }
        expect(PlayerTag.clean("#2ppo8"), "2PP08")
        expect(PlayerTag.isValid(PlayerTag.clean("hello world")), false)
        expect(PlayerTag.isValid(""), false)
    }
}
