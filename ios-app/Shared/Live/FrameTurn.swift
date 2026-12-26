import Foundation

/// Which way a live picture has to be turned to stand upright.
///
/// A phone held sideways still delivers tall pictures, plus a note how they are turned. ReplayKit writes that note the
/// other way round than photos do: read like a photo, every picture of a phone held sideways was upside down and no draft
/// was ever found. The note alone is not trusted: without a draft the other ways are tried too, and the way that showed
/// one is kept. Values as in `CGImagePropertyOrientation` (1 upright, 3 upside down, 6 and 8 sideways).
final class FrameTurn {
    private struct Kind: Hashable {
        let isTall: Bool
        let note: UInt32
    }

    private let lock = NSLock()
    private var known: [Kind: UInt32] = [:]
    private var kind = Kind(isTall: false, note: 0)
    private var misses = 0

    static func ways(isTall: Bool, note: UInt32) -> [UInt32] {
        switch (isTall, note) {
        case (true, 8), (true, 7): return [6, 8]
        case (true, 6), (true, 5): return [8, 6]
        case (true, 3), (true, 4): return [3, 1]
        case (true, _): return [1, 6, 1, 8]
        case (false, 3), (false, 4): return [3, 1]
        default: return [1, 3]
        }
    }

    /// The turn for the next picture.
    func turn(isTall: Bool, note: UInt32) -> UInt32 {
        lock.lock()
        defer { lock.unlock() }
        let now = Kind(isTall: isTall, note: note)
        if now != kind {
            kind = now
            misses = 0
        }
        let ways = Self.ways(isTall: isTall, note: note)
        guard let good = known[now] else { return ways[misses % ways.count] }
        // A match or a menu is no reason to doubt it: only now and then another way
        guard misses >= 12, misses % 4 == 3 else { return good }
        let others = ways.filter { $0 != good }
        return others.isEmpty ? good : others[(misses / 4) % others.count]
    }

    func report(isDraft: Bool, turn: UInt32) {
        lock.lock()
        defer { lock.unlock() }
        if isDraft {
            known[kind] = turn
            misses = 0
        } else {
            misses += 1
        }
    }

    func reset() {
        lock.lock()
        defer { lock.unlock() }
        known = [:]
        misses = 0
    }
}
