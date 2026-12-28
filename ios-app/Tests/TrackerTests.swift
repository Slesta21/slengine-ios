import Foundation

private func map(_ key: String, _ name: String, _ mode: String) -> MapRecognitionResult {
    MapRecognitionResult(map: DraftMapInfo(key: key, name: name, modeKey: mode, gamesCount: 0), confidence: 0.9, recognizedText: "")
}

private let hideout = map("HIDEOUT", "Hideout", "BOUNTY")
private let safeZone = map("SAFEZONE", "Safe Zone", "HEIST")
private let noPick = SlotReading(isEmpty: true, isLocked: false, teamColorRatio: 1, greenRatio: 0, matchedKey: nil, matchScore: 0, centerVector: [])

private func locked(_ key: String?, _ score: Float = 0.9) -> SlotReading {
    SlotReading(isEmpty: false, isLocked: true, teamColorRatio: 0.1, greenRatio: 0.2, matchedKey: key, matchScore: score, centerVector: [])
}

private func selected(_ key: String?, _ score: Float = 0.85) -> SlotReading {
    SlotReading(isEmpty: false, isLocked: false, teamColorRatio: 0.1, greenRatio: 0, matchedKey: key, matchScore: score, centerVector: [])
}

private func noBan(covered: Bool = false) -> BanReading {
    BanReading(isEmpty: true, isLocked: false, redBadgeRatio: 0, matchedKey: nil, matchScore: 0, centerVector: [], isPlainField: !covered)
}

private func ban(_ key: String) -> BanReading {
    BanReading(isEmpty: false, isLocked: true, redBadgeRatio: 0.3, matchedKey: key, matchScore: 0.77, centerVector: [])
}

private func frame(draft: Bool = true, banPhase: Bool = false, picks: [SlotReading] = [], bans: [BanReading] = [], header: Bool = false) -> FrameAnalysisResult {
    FrameAnalysisResult(
        gameRect: nil, isDraftScreen: draft, isBanPhase: draft && banPhase, isPickPhase: draft && !banPhase,
        picks: picks, bans: bans, detectedFirstPick: nil, detectedTurnTeam: nil, modeColorHint: nil,
        mapHeaderNormalizedRect: nil, hasBanHeader: header
    )
}

private final class Game {
    let tracker = DraftStateTracker()
    let keys = ["EMZ", "MOE", "ALLI", "STU", "SPIKE", "JANET"]

    @discardableResult
    func picks(_ n: Int, _ at: MapRecognitionResult?) -> DraftSnapshot? {
        tracker.update(analysis: frame(picks: (0..<6).map { $0 < n ? locked(keys[$0], 0.95) : noPick }), mapResult: at)
    }

    @discardableResult
    func bans(_ at: MapRecognitionResult?, _ which: [Int: BanReading] = [:], header: Bool = true) -> DraftSnapshot? {
        tracker.update(analysis: frame(banPhase: true, bans: (0..<6).map { which[$0] ?? noBan() }, header: header), mapResult: at)
    }

    @discardableResult
    func sees(_ which: [Int: SlotReading]) -> DraftSnapshot? {
        tracker.update(analysis: frame(picks: (0..<6).map { which[$0] ?? noPick }), mapResult: hideout)
    }

    func away(_ n: Int) { for _ in 0..<n { _ = tracker.update(analysis: frame(draft: false), mapResult: nil) } }

    func finish() {
        for _ in 0..<5 { picks(6, hideout) }
        expect(tracker.isFinished, true, "draft is complete")
    }
}

func runTrackerTests() {
    test("pre-picks during bans need two readings and never fill a slot") {
        let g = Game()
        g.bans(hideout)
        let f = frame(banPhase: true, picks: [selected("MAX"), selected("BO"), selected("LOU", 0.4), selected("NITA")], header: true)
        expect(g.tracker.update(analysis: f, mapResult: hideout)?.blueIntents, [])
        let both = g.tracker.update(analysis: f, mapResult: hideout)
        expect(both?.blueIntents, ["MAX", "BO"])
        expect(both?.totalPicks, 0)
        expect(both?.bans, [])
        expect(g.bans(hideout)?.blueIntents, ["MAX", "BO"])
        expect(g.bans(hideout)?.blueIntents, [])
        expect(g.sees([:])?.blueIntents, [])
    }
    test("Safe Zone is told from the rare Safe(r) Zone") {
        let soft = MapNameChoice.pick([("SAFERZONE", 0.843, 154), ("SAFEZONE", 0.842, 22429), ("KABOOMCANYON", 0.4, 21908)])
        expect(soft?.key, "SAFEZONE")
        expect((soft?.second ?? 1) < 0.5, true)
        expect(MapNameChoice.pick([("SAFERZONE", 1.0, 154), ("SAFEZONE", 0.854, 22429)])?.key, "SAFERZONE")
        let close = MapNameChoice.pick([("A", 0.90, 20000), ("B", 0.89, 20000)])
        expect(close?.key, "A")
        expect(close?.second, 0.89)
    }

    test("the next draft is known before the second look, and nothing on the screen changes by it") {
        let g = Game()
        g.sees([:])
        g.sees([:])
        expect(g.tracker.coming == nil, true)
        g.sees([0: selected("COLT")])
        expect(g.tracker.coming?.draft.bluePicks, ["COLT"])
        expect(g.tracker.coming?.sure, false)
        expect(g.sees([0: locked("MAX")])?.bluePicks, [])
        let next = g.tracker.coming
        expect(next?.sure, true)
        let then = g.sees([0: locked("MAX")])
        expect(then?.bluePicks, ["MAX"])
        expect(next?.draft.changeSignature, then?.changeSignature)
        expect(next?.draft.currentTurnTeam, then?.currentTurnTeam)
        expect(g.tracker.coming == nil, true)
    }

    test("asks ahead only when it is worth it") {
        var ask = EarlyAsk()
        expect(ask.worth(now: "0", coming: "colt", sure: false), false, "tapped through")
        expect(ask.worth(now: "0", coming: "colt", sure: false), true, "stays")
        expect(ask.worth(now: "0", coming: "colt", sure: false), false, "asked already")
        expect(ask.worth(now: "0", coming: "max", sure: true), true, "made")
        for k in ["a", "b", "c"] {
            _ = ask.worth(now: "0", coming: k, sure: false)
            expect(ask.worth(now: "0", coming: k, sure: false), true, k)
        }
        _ = ask.worth(now: "0", coming: "d", sure: false)
        expect(ask.worth(now: "0", coming: "d", sure: false), false, "enough tried out")
        expect(ask.worth(now: "0", coming: "d", sure: true), true, "a pick that is made always counts")
    }

    test("an unsure reading does not keep the map of the last draft") {
        let g = Game()
        let weak = MapRecognitionResult(map: DraftMapInfo(key: "UNDERMINE", name: "Undermine", modeKey: "GEMGRAB", gamesCount: 1), confidence: 0.6, recognizedText: "")
        g.finish()
        g.away(10)
        for _ in 0..<2 { g.bans(nil) }
        expect(g.bans(weak)?.mapKey, nil)
        expect(g.bans(nil)?.mapKey, nil, "not with the old map")
        expect(g.bans(safeZone)?.mapKey, "SAFEZONE")
        for _ in 0..<5 { g.picks(2, safeZone) }
        for _ in 0..<3 { g.picks(2, hideout); g.picks(2, weak) }
        expect(g.picks(2, hideout)?.mapKey, "HIDEOUT", "unsure ones do not hold up the change")
    }

    test("next draft: three pictures of the bans are enough") {
        let g = Game()
        g.finish()
        g.away(10)
        for _ in 0..<2 { expect(g.bans(nil)?.phase, .finished) }
        expect(g.bans(nil)?.mapKey, nil, "not with the old map")
        let s = g.bans(safeZone)
        expect(s?.mapKey, "SAFEZONE")
        expect(s?.phase, .ban)
        expect(s?.totalPicks, 0)
    }
    test("next draft: an unreadable map does not hold the old result for ever") {
        let g = Game()
        g.finish()
        for _ in 0..<7 { g.bans(nil) }
        expect(g.bans(nil)?.phase, .ban)
    }
    test("someone left in the middle") {
        let g = Game()
        for _ in 0..<5 { g.picks(3, hideout) }
        g.away(8)
        for _ in 0..<3 { g.bans(safeZone) }
        expect(g.bans(safeZone)?.totalPicks, 0)
    }
    test("an unreadable locked pick is not the brawler selected before") {
        let g = Game()
        for _ in 0..<3 { g.sees([0: selected("MINA", 0.95)]) }
        for _ in 0..<3 { g.sees([0: locked(nil, 0)]) }
        expect(g.sees([0: locked(nil, 0)])?.hoveringBlue, nil)
        for _ in 0..<2 { g.sees([0: locked("SPROUT")]) }
        expect(g.sees([0: locked("SPROUT")])?.bluePicks, ["SPROUT"])
    }
    test("unreadable frames do not confirm a pick") {
        let g = Game()
        for _ in 0..<3 { g.sees([0: selected("MINA", 0.95)]) }
        g.sees([0: locked("MINA")])
        for _ in 0..<3 { expect(g.sees([0: locked(nil, 0)])?.bluePicks, []) }
    }
    test("a wrong lock heals even with a low score") {
        for k in ["GROM", "SPIKE"] {
            let g = Game()
            for _ in 0..<4 { g.sees([0: locked("FRANK", 0.93)]) }
            expect(g.sees([0: locked("FRANK", 0.93)])?.bluePicks, ["FRANK"])
            for _ in 0..<4 { g.sees([0: locked(k, 0.55)]) }
            expect(g.sees([0: locked(k, 0.55)])?.bluePicks, [k])
        }
    }
    test("a right lock survives single wrong readings") {
        let g = Game()
        for _ in 0..<3 { g.sees([0: locked("GROM")]) }
        for _ in 0..<6 {
            for _ in 0..<2 { g.sees([0: locked("FRANK", 0.6)]) }
            expect(g.sees([0: locked("GROM")])?.bluePicks, ["GROM"])
        }
    }
    test("the final preparation keeps the result") {
        let g = Game()
        g.finish()
        g.away(8)
        for _ in 0..<80 { expect(g.bans(nil, header: false)?.totalPicks, 6) }
    }
    test("a language with another headline still gets its next draft") {
        let g = Game()
        g.finish()
        for _ in 0..<15 { g.bans(nil, header: false) }
        g.away(60)
        for _ in 0..<18 { g.bans(safeZone, header: false) }
        expect(g.bans(safeZone, header: false)?.totalPicks, 0)
    }
    // The last pick: five are locked, SPIKE (place 4) is open.
    func five(_ last: SlotReading?) -> [Int: SlotReading] {
        var d: [Int: SlotReading] = [:]
        for (i, k) in ["EMZ", "MOE", "ALLI", "STU", "JANET"].enumerated() { d[i < 4 ? i : 5] = locked(k, 0.95) }
        d[4] = last
        return d
    }
    func fivePicked() -> Game {
        let g = Game()
        for _ in 0..<4 { g.sees(five(nil)) }
        return g
    }
    test("last pick: only shown, with one wrong checkmark, is not picked") {
        let g = fivePicked()
        for _ in 0..<3 { g.sees(five(selected("SPIKE", 0.9))) }
        expect(g.sees(five(locked("SPIKE")))?.totalPicks, 5)
        let s = g.sees(five(selected("SPIKE", 0.9)))
        expect(s?.totalPicks, 5)
        expect(s?.hoveringRed, "SPIKE")
        for _ in 0..<2 { g.sees(five(selected("GUS", 0.9))) }
        g.away(1)
        expect(g.tracker.isFinished, false, "nothing was picked when the screen went away")
    }
    test("last pick: a second look makes it sure") {
        let g = fivePicked()
        g.sees(five(locked("SPIKE")))
        expect(g.sees(five(locked("SPIKE")))?.phase, .finished)
    }
    test("last pick: the draft closes right after one look") {
        let g = fivePicked()
        g.sees(five(locked("SPIKE")))
        let s = g.tracker.update(analysis: frame(draft: false), mapResult: nil)
        expect(s?.phase, .finished)
        expect(s?.redPicks.contains("SPIKE"), true)
        let h = fivePicked()
        h.sees(five(locked("SPIKE")))
        expect(h.bans(nil, header: false)?.phase, .finished, "final preparation")
        let i = fivePicked()
        i.sees(five(locked("SPIKE")))
        expect(i.tracker.update(analysis: frame(picks: ["EMZ", "MOE", "ALLI", "STU", "SPIKE", "JANET"].map { selected($0) }), mapResult: hideout)?.phase, .finished, "all checkmarks gone")
    }
    test("last pick: taken back when the game still lets choose") {
        let g = fivePicked()
        for _ in 0..<3 { g.sees(five(locked("SPIKE"))) }
        expect(g.tracker.isFinished, true)
        for _ in 0..<2 { expect(g.sees(five(selected("GUS", 0.9)))?.totalPicks, 6, "one or two pictures say nothing") }
        let s = g.sees(five(selected("GUS", 0.9)))
        expect(s?.totalPicks, 5)
        expect(s?.hoveringRed, "GUS")
        g.sees(five(locked("GUS")))
        expect(g.sees(five(locked("GUS")))?.redPicks, ["STU", "GUS", "JANET"])
    }
    test("last pick: the window shows that it was taken back, and nothing else reopens a finished draft") {
        func shown(_ blue: [String], _ red: [String], _ bans: [String]) -> LiveBridgePayload {
            LiveBridgePayload.pendingEvaluation(from: DraftSnapshot(
                mapKey: "HIDEOUT", mapName: "Hideout", modeKey: "BOUNTY", phase: blue.count + red.count == 6 ? .finished : .pick, firstPick: .blue,
                bluePicks: blue, redPicks: red, bans: bans, blueBans: [], redBans: [], hoveringBlue: nil, hoveringRed: nil), previous: nil)
        }
        let held = shown(["EMZ", "MOE", "ALLI"], ["STU", "SPIKE", "JANET"], ["FANG", "MEG"])
        expect(LiveDraftHold.shouldKeepHeld(held, over: shown(["EMZ", "MOE", "ALLI"], ["STU", "JANET"], ["FANG", "MEG"])), false)
        expect(LiveDraftHold.shouldKeepHeld(held, over: shown(["EMZ", "MOE", "ALLI"], ["STU", "JANET"], ["FANG"])), true, "other bans")
        expect(LiveDraftHold.shouldKeepHeld(held, over: shown(["EMZ", "MOE"], ["STU", "JANET"], ["FANG", "MEG"])), true, "two are missing")
    }
    test("a flicker in a running draft changes nothing") {
        let g = Game()
        for _ in 0..<5 { g.picks(3, hideout) }
        for _ in 0..<10 { g.bans(nil) }
        expect(g.picks(3, hideout)?.totalPicks, 3)
    }

    let nita = [3: ban("NITA"), 4: ban("NITA"), 5: ban("NITA")]
    test("phantom bans: what was read before the draft is forgotten") {
        let g = Game()
        for _ in 0..<8 { g.bans(nil, nita) }
        g.away(3)
        expect(g.bans(hideout)?.bans, [])
    }
    test("phantom bans: a place that stays empty has no ban") {
        let g = Game()
        for _ in 0..<4 { g.bans(hideout, nita) }
        for _ in 0..<5 { g.bans(hideout, [0: ban("BROCK")]) }
        expect(g.bans(hideout, [0: ban("BROCK")])?.bans, ["BROCK"])
    }
    test("phantom bans: a short gap or our window keeps the ban") {
        let g = Game()
        for _ in 0..<3 { g.bans(hideout, [3: ban("MORTIS")]) }
        for _ in 0..<4 { g.bans(hideout) }
        expect(g.bans(hideout, [3: ban("MORTIS")])?.redBans, ["MORTIS"])
        for _ in 0..<20 { g.bans(hideout, [3: noBan(covered: true)]) }
        expect(g.bans(hideout, [3: noBan(covered: true)])?.redBans, ["MORTIS"])
    }

    test("selection: follows quick changes") {
        let g = Game()
        for k in ["COLT", "MAX", "EDGAR", "VINCE", "COLT"] { expect(g.sees([0: selected(k)])?.hoveringBlue, k) }
    }
    test("selection: one bad frame changes nothing") {
        let g = Game()
        g.sees([0: selected("COLT")])
        expect(g.sees([0: selected(nil)])?.hoveringBlue, "COLT")
        expect(g.sees([0: selected("COLT")])?.hoveringBlue, "COLT")
        expect(g.sees([0: selected("BO", 0.5)])?.hoveringBlue, "COLT")
    }
    test("selection: an unreadable brawler does not keep the rating of the last one") {
        let g = Game()
        g.sees([0: selected("COLT")])
        for _ in 0..<3 { g.sees([0: selected(nil)]) }
        expect(g.sees([0: selected(nil)])?.hoveringBlue, nil)
        g.sees([0: selected("MAX")])
        for _ in 0..<3 { g.sees([0: selected("BO", 0.5)]) }
        expect(g.sees([0: selected("BO", 0.5)])?.hoveringBlue, nil)
        for _ in 0..<3 { expect(g.sees([0: locked(nil)])?.bluePicks, [], "not locked as the last one") }
    }
    test("selection: two teammates select at once") {
        let g = Game()
        g.sees([1: selected("COLT"), 2: selected("MAX")])
        expect(g.sees([1: selected("COLT"), 2: selected("EDGAR")])?.hoveringBlue, "EDGAR")
        expect(g.sees([1: selected("COLT"), 2: selected("VINCE")])?.hoveringBlue, "VINCE")
        expect(g.sees([1: selected("BO"), 2: selected("VINCE")])?.hoveringBlue, "BO")
    }
    test("selection: the own place comes first") {
        let g = Game()
        g.tracker.mySlot = 2
        g.sees([1: selected("COLT"), 2: selected("MAX")])
        expect(g.sees([1: selected("BO"), 2: selected("MAX")])?.hoveringBlue, "MAX")
        expect(g.sees([1: selected("BO")])?.hoveringBlue, "BO")
    }
    test("after any mess the truth wins") {
        let keys = ["COLT", "MAX", "EDGAR", "VINCE", "BO", "NITA", "BULL", "POCO", "ROSA", "RICO"]
        var rnd = Dice(seed: 7)
        for _ in 0..<4_000 {
            let g = Game()
            let slot = rnd.next(5)
            g.tracker.mySlot = slot < 3 ? slot : nil
            let real = rnd.shuffled(keys)
            let blue = rnd.next(3), red = rnd.next(3)
            func done(_ i: Int) -> Bool { i < 3 ? i < blue : i - 3 < red }
            let start = (0..<6).map { done($0) ? locked(real[$0]) : noPick }
            func show(_ p: [SlotReading]) -> DraftSnapshot? { g.tracker.update(analysis: frame(picks: p), mapResult: hideout) }
            for _ in 0..<4 { _ = show(start) }
            for _ in 0..<(1 + rnd.next(13)) {
                _ = show((0..<6).map { i in
                    let k = keys[rnd.next(keys.count)]
                    switch rnd.next(done(i) ? 12 : 5) {
                    case 0: return selected(nil)
                    case 1: return selected(k, 0.5)
                    case 2: return done(i) ? locked(k, 0.7) : selected(k)
                    default: return done(i) ? start[i] : (i == blue ? selected(k) : noPick)
                    }
                })
            }
            let hover = rnd.next(4) > 0 ? real[8] : nil
            let now = (0..<6).map { i in hover != nil && i == blue ? selected(hover) : start[i] }
            var s: DraftSnapshot?
            for _ in 0..<8 { s = show(now) }
            expect(s?.hoveringBlue, hover)
            expect(s?.hoveringRed, nil)
            expect(s?.bluePicks, Array(real.prefix(blue)))
            expect(s?.redPicks, Array(real[3..<(3 + red)]))
            if failures > 12 { return }
        }
    }
}

/// Repeatable random numbers.
struct Dice {
    private var state: UInt64
    init(seed: UInt64) { state = seed &* 0x9E37_79B9_7F4A_7C15 | 1 }
    mutating func next(_ below: Int) -> Int {
        state ^= state << 13; state ^= state >> 7; state ^= state << 17
        return Int(state % UInt64(below))
    }
    mutating func shuffled<T>(_ list: [T]) -> [T] {
        var l = list
        for i in stride(from: l.count - 1, to: 0, by: -1) { l.swapAt(i, next(i + 1)) }
        return l
    }
}
