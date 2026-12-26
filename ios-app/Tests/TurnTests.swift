import Foundation

/// Pictures needed until a draft is seen that stands upright only with `right`.
private func picturesUntilSeen(_ turn: FrameTurn, isTall: Bool, note: UInt32, right: UInt32) -> Int {
    for n in 1...60 {
        let t = turn.turn(isTall: isTall, note: note)
        turn.report(isDraft: t == right, turn: t)
        if t == right { return n }
    }
    return 99
}

func runTurnTests() {
    test("a phone held sideways is read at once, in both directions") {
        expect(picturesUntilSeen(FrameTurn(), isTall: true, note: 8, right: 6), 1)
        expect(picturesUntilSeen(FrameTurn(), isTall: true, note: 6, right: 8), 1)
    }
    test("a wrong or missing note does not matter") {
        expect(picturesUntilSeen(FrameTurn(), isTall: true, note: 8, right: 8), 2)
        expect(picturesUntilSeen(FrameTurn(), isTall: true, note: 6, right: 6), 2)
        expect(picturesUntilSeen(FrameTurn(), isTall: true, note: 1, right: 6), 2)
        expect(picturesUntilSeen(FrameTurn(), isTall: true, note: 1, right: 8), 4)
        expect(picturesUntilSeen(FrameTurn(), isTall: false, note: 1, right: 3), 2)
    }
    test("upright phones and iPads stay as they were") {
        expect(picturesUntilSeen(FrameTurn(), isTall: true, note: 1, right: 1), 1)
        for note: UInt32 in [1, 6, 8] { expect(picturesUntilSeen(FrameTurn(), isTall: false, note: note, right: 1), 1) }
        expect(picturesUntilSeen(FrameTurn(), isTall: false, note: 3, right: 3), 1)
    }
    test("turning back and forth, and a whole match in between") {
        let turn = FrameTurn()
        expect(picturesUntilSeen(turn, isTall: true, note: 1, right: 1), 1)
        expect(picturesUntilSeen(turn, isTall: true, note: 8, right: 8), 2)
        expect(picturesUntilSeen(turn, isTall: true, note: 1, right: 1), 1)
        expect(picturesUntilSeen(turn, isTall: true, note: 8, right: 8), 1, "remembered")
        for wait in 0..<9 {
            for _ in 0..<(200 + wait) { turn.report(isDraft: false, turn: turn.turn(isTall: true, note: 8)) }
            expect(picturesUntilSeen(turn, isTall: true, note: 8, right: 8) <= 2, true, "after a match")
        }
        for _ in 0..<200 { turn.report(isDraft: false, turn: turn.turn(isTall: true, note: 8)) }
        expect(picturesUntilSeen(turn, isTall: true, note: 8, right: 6) <= 4, true, "held the other way")
    }
}
