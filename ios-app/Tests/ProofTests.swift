import Foundation

private let rock = MapRecognitionResult(map: DraftMapInfo(key: "BELLESROCK", name: "Belle's Rock", modeKey: "KNOCKOUT", gamesCount: 0), confidence: 0.9, recognizedText: "")

/// The same cases as Android `PickProofTest`.
private final class Live {
    let tracker = DraftStateTracker()
    let keys = ["COLT", "MAX", "EDGAR", "VINCE", "BO", "NITA"]
    var made: [Int: String] = [:]
    var last: DraftSnapshot?

    @discardableResult
    func look(_ n: Int = 3, cover: Int? = nil) -> Live {
        for _ in 0..<n {
            let picks = (0..<6).map { i -> SlotReading in
                if i == cover { return SlotReading(isEmpty: false, isLocked: false, teamColorRatio: 0, greenRatio: 0, matchedKey: nil, matchScore: 0, centerVector: []) }
                guard let k = made[i] else { return SlotReading(isEmpty: true, isLocked: false, teamColorRatio: 1, greenRatio: 0, matchedKey: nil, matchScore: 0, centerVector: []) }
                return SlotReading(isEmpty: false, isLocked: true, teamColorRatio: 0.1, greenRatio: 0.2, matchedKey: k, matchScore: 0.9, centerVector: [])
            }
            last = tracker.update(analysis: FrameAnalysisResult(
                gameRect: nil, isDraftScreen: true, isBanPhase: false, isPickPhase: true, picks: picks, bans: [], detectedFirstPick: nil,
                detectedTurnTeam: nil, modeColorHint: nil, mapHeaderNormalizedRect: nil, hasBanHeader: false), mapResult: rock)
        }
        return self
    }

    @discardableResult
    func pick(_ places: Int...) -> Live {
        for p in places { made[p] = keys[p] }
        return look()
    }
}

func runProofTests() {
    test("pick order: every pick seen") {
        let o = Live().look().pick(4).pick(2).pick(0).pick(5).pick(3).pick(1).last?.order
        expect(o?.first, .red)
        expect(o?.picks, ["BO", "EDGAR", "COLT", "NITA", "VINCE", "MAX"])
        expect(o?.exact, true)
    }
    test("pick order: a double pick in one picture is not exact") {
        let o = Live().look().pick(0).pick(3, 4).pick(1).pick(2).pick(5).last?.order
        expect(o?.first, .blue)
        expect(o?.exact, false)
        expect(o?.picks.last, "NITA")
    }
    test("pick order: nothing before the end, came too late, covered, swapped") {
        expect(Live().look().pick(0).pick(3).last?.order == nil, true, "before the end")
        expect(Live().pick(0, 3).pick(4).pick(1).pick(2).pick(5).last?.order == nil, true, "came too late")
        let h = Live().look().pick(0)
        h.made[3] = h.keys[3]; h.made[4] = h.keys[4]; h.look(cover: 3)
        h.made[1] = h.keys[1]; h.look(cover: 3)
        expect(h.pick(2).pick(5).last?.order == nil, true, "covered")
        let g = Live().look().pick(0).pick(3).pick(4)
        g.made[3] = g.keys[4]; g.made[4] = g.keys[3]; g.look(8)
        expect(g.pick(1).pick(2).pick(5).last?.order == nil, true, "swapped")
    }
    test("pick order: the second draft starts from nothing") {
        let g = Live().look().pick(0).pick(3).pick(4).pick(1).pick(2)
        g.tracker.reset()
        g.made = [:]
        expect(g.pick(0, 1, 2, 3, 4, 5).last?.order == nil, true)
    }
    test("shared draft: only what the settings promise") {
        guard var d = Live().look().pick(3).pick(0).pick(1).pick(4).pick(5).pick(2).last else { return expect(true, false, "no draft") }
        d.bans = ["A", "B"]; d.blueBans = ["A"]; d.redBans = ["B"]
        let b = SharedDraft.body(id: "x", draft: d, startMs: 5, rank: 19, version: "1.2", won: true, score: "2:1") ?? [:]
        expect(b["wir"] as? String, "b")
        expect(b["picks"] as? [String], ["VINCE", "COLT", "MAX", "BO", "NITA", "EDGAR"])
        expect(b["bansA"] as? [String], ["B"])
        expect(Set(b.keys), ["id", "t0", "mo", "ma", "wir", "picks", "seiten", "bans", "bansA", "bansB", "fpq", "bw", "gen", "profil", "build", "rang", "sieg", "stand", "geprueft"])
        expect(SharedDraft.body(id: "x", draft: d, startMs: 5, rank: nil, version: "1")?["sieg"] == nil, true)
        let w = SharedDraft.webEntry(id: "x", draft: d, startMs: 5, rank: nil, version: "1", tag: "#2pp0ylq") ?? [:]
        expect(w["tag"] as? String, "2PP0YLQ")
        expect(w["fertig"] as? Bool, true)
        expect(SharedDraft.webOutgoing(w).keys.contains("tag"), false)
        expect(SharedDraft.webAddress(code: "ab", tag: "2PP0YLQ"), "https://slesdrafts.com/#app=ab&t=2PP0YLQ")
        d.order = nil
        expect(SharedDraft.webEntry(id: "x", draft: d, startMs: 5, rank: nil, version: "1", tag: "") == nil, true)
        expect(SharedDraft.body(id: "x", draft: d, startMs: 5, rank: nil, version: "1") == nil, true)
        expect(SharedDraft.won(["fertig": true, "geprueft": true, "sieg": false]), false)
        expect(SharedDraft.won(["fertig": true, "geprueft": false, "sieg": true]), nil)
    }
}
