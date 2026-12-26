import Foundation

/// Reads the map name letter by letter against all map names rendered in the game font.
/// Port of the website's `NAMEN.maskeWeich` / `namenVergleich` / `lvMapWeich` (Build 867). The references in
/// `Resources/map-names.json` are pre-rendered, so neither the font nor any text rendering is needed at runtime.
/// Russian and Ukrainian names (`map-names-cyrillic.json`, pre-rendered the same way) and Arabic, Korean and Chinese
/// ones (`map-bilder.json`, compared as pictures, see `NamePicture`) are only loaded once a name is not a Latin one.
/// Unknown (new) or otherwise translated map names simply stay below the thresholds and are left to the OCR.
final class MapNameMatcher {
    static let shared = MapNameMatcher()

    /// Soft text mask, `width × 22`, row-major, 0…1
    struct Mask {
        let width: Int
        let height: Int
        let data: [Float]
        /// The whole soft header, for names that are compared as one picture. `width` 0 = no line of text could be cut out of it.
        var raw: (width: Int, height: Int, data: [Float]) = (0, 0, [])
    }

    struct Hit {
        let key: String
        let score: Float
        let secondScore: Float
        let isClear: Bool   // false = narrow win, needs confirmation by further frames
    }

    private struct Columns {
        let count: Int
        let height: Int
        let values: [Float]  // column-major: count × height
        let norms: [Float]
    }

    private struct Reference {
        let key: String
        let mode: String
        let columns: Columns
    }

    private struct FileContent: Decodable {
        struct Entry: Decodable {
            let k: String
            let mo: String
            let w: Int
            let h: Int
            let d: String
        }
        let maps: [Entry]
    }

    private static let maskHeight = 22
    /// Only set by tests without an app bundle.
    static var testFolder: String?

    private let references: [Reference]
    /// The names in German, Spanish, French, Italian, Turkish, Portuguese and Polish.
    private lazy var latinReferences = Self.load("map-names-latin")
    private lazy var cyrillicReferences = Self.load("map-names-cyrillic")
    private lazy var pictures: [(key: String, picture: NamePicture)] = {
        guard let data = Self.file("map-bilder"),
              let all = try? JSONDecoder().decode([String: [String: String]].self, from: data) else { return [] }
        return all.values.flatMap { names in names.compactMap { k, v in NamePicture.parse(v).map { (k, $0) } } }
    }()

    private static func file(_ name: String) -> Data? {
        if let folder = testFolder { return FileManager.default.contents(atPath: "\(folder)/\(name).json") }
        return Bundle.main.url(forResource: name, withExtension: "json").flatMap { try? Data(contentsOf: $0) }
    }

    private init() { references = Self.load("map-names") }

    private static func load(_ name: String) -> [Reference] {
        var refs: [Reference] = []
        if let data = file(name),
           let file = try? JSONDecoder().decode(FileContent.self, from: data) {
            for e in file.maps {
                guard let raw = Data(base64Encoded: e.d), raw.count == e.w * e.h, e.w > 0 else { continue }
                let mask = Mask(width: e.w, height: e.h, data: raw.map { Float($0) / 255 })
                refs.append(Reference(key: e.k, mode: e.mo, columns: columns(of: mask)))
            }
        }
        return refs
    }

    // MARK: - Mask from the frame

    /// Brightness of the darkest color channel above the always colorful header box.
    static func mask(pixels: [UInt8], width w: Int, height h: Int, x0 rx0: Double, x1 rx1: Double, y0 ry0: Double, y1 ry1: Double) -> Mask? {
        let x0 = max(0, Int(rx0.rounded())), x1 = min(w, Int(rx1.rounded()))
        let y0 = max(0, Int(ry0.rounded())), y1 = min(h, Int(ry1.rounded()))
        let mw = x1 - x0, mh = y1 - y0
        guard mw >= 20, mh >= 5, pixels.count >= w * h * 4 else { return nil }

        var m = [Float](repeating: 0, count: mw * mh)
        pixels.withUnsafeBufferPointer { px in
            for y in 0..<mh {
                for x in 0..<mw {
                    let j = ((y + y0) * w + x + x0) * 4
                    m[y * mw + x] = Float(min(px[j], min(px[j + 1], px[j + 2])))
                }
            }
        }
        let sorted = m.sorted()
        let ground = sorted[Int(Double(sorted.count) * 0.5)]
        let white = sorted[Int(Double(sorted.count) * 0.985)]
        guard white - ground >= 40 else { return nil }
        let low = ground + (white - ground) * 0.25
        let high = ground + (white - ground) * 0.95
        for i in 0..<m.count { m[i] = max(0, min(1, (m[i] - low) / (high - low))) }
        // "开门营业" is all straight strokes: no line can be cut out, but the word is there. Similar to no written name.
        var mask = cropText(m, width: mw, height: mh) ?? Mask(width: 0, height: maskHeight, data: [])
        mask.raw = (mw, mh, m)
        return mask
    }

    /// One text line only, descenders always cut, word gaps shortened to two columns, scaled to 22 rows.
    private static func cropText(_ m: [Float], width W: Int, height Hh: Int) -> Mask? {
        let H = maskHeight
        var col = [Float](repeating: 0, count: W)
        for y in 0..<Hh {
            for x in 0..<W { col[x] = max(col[x], m[y * W + x]) }
        }
        // The text ends at the first large gap (overlays next to it don't count)
        var a = -1, e = -1, empty = 0
        for x in 0..<W {
            if col[x] > 0.45 {
                if a >= 0 && Double(empty) > Double(Hh) * 0.62 {
                    if Double(e - a) > Double(Hh) * 1.4 { break }
                    a = x
                }
                if a < 0 { a = x }
                e = x
                empty = 0
            } else if a >= 0 {
                empty += 1
            }
        }
        guard a >= 0, e - a >= 8 else { return nil }

        var row = [Float](repeating: 0, count: Hh)
        for y in 0..<Hh {
            for x in a...e { row[y] += m[y * W + x] }
        }
        guard let top = row.max(), let mid = row.firstIndex(of: top) else { return nil }
        var ya = mid, yb = mid
        var gap = 0, yy = mid - 1
        while yy >= 0 && Double(gap) < Double(Hh) * 0.09 {
            if row[yy] >= top * 0.13 { ya = yy; gap = 0 } else { gap += 1 }
            yy -= 1
        }
        while yb < Hh - 1 && row[yb + 1] >= top * 0.3 { yb += 1 }
        let ch = yb - ya + 1
        guard ch >= 4 else { return nil }

        let sk = Double(H) / Double(ch)
        let ow = max(8, Int((Double(e - a + 1) * sk).rounded()))
        guard ow < 1200 else { return nil }
        let f = max(1, Int((1 / sk).rounded(.up)))
        func v(_ x: Int, _ y: Int) -> Double {
            Double(m[max(ya, min(yb, y)) * W + max(a, min(e, x))])
        }
        var d = [Float](repeating: 0, count: ow * H)
        var filled = [Bool](repeating: false, count: ow)
        for x in 0..<ow {
            var full = 0.0
            for y in 0..<H {
                var s = 0.0
                for k in 0..<f {
                    for q in 0..<f {
                        let px = Double(a) + (Double(x) + (Double(k) + 0.5) / Double(f)) / sk - 0.5
                        let py = Double(ya) + (Double(y) + (Double(q) + 0.5) / Double(f)) / sk - 0.5
                        let xi = Int(px.rounded(.down)), yi = Int(py.rounded(.down))
                        let fx = px - Double(xi), fy = py - Double(yi)
                        let upper = v(xi, yi) * (1 - fx) + v(xi + 1, yi) * fx
                        let lower = v(xi, yi + 1) * (1 - fx) + v(xi + 1, yi + 1) * fx
                        s += upper * (1 - fy) + lower * fy
                    }
                }
                s /= Double(f * f)
                d[y * ow + x] = Float(s)
                full = max(full, s)
            }
            filled[x] = full > 0.3
        }

        var keep: [Int] = []
        var run = 0
        for x in 0..<ow {
            if filled[x] {
                run = 0
                keep.append(x)
            } else {
                run += 1
                if run <= 2 { keep.append(x) }
            }
        }
        var out = [Float](repeating: 0, count: keep.count * H)
        for (i, x) in keep.enumerated() {
            for y in 0..<H { out[y * keep.count + i] = d[y * ow + x] }
        }
        return Mask(width: keep.count, height: H, data: out)
    }

    // MARK: - Comparison

    /// 3 × 3 blur, then one normalized vector per column
    private static func columns(of m: Mask) -> Columns {
        let W = m.width, H = m.height
        var values = [Float](repeating: 0, count: W * H)
        var norms = [Float](repeating: 0, count: W)
        for x in 0..<W {
            var q: Float = 0
            for y in 0..<H {
                var s: Float = 0, n: Float = 0
                for dy in -1...1 {
                    for dx in -1...1 {
                        let xx = x + dx, yy = y + dy
                        guard xx >= 0, yy >= 0, xx < W, yy < H else { continue }
                        s += m.data[yy * W + xx]
                        n += 1
                    }
                }
                let v = s / n
                values[x * H + y] = v
                q += v * v
            }
            norms[x] = q.squareRoot()
        }
        return Columns(count: W, height: H, values: values, norms: norms)
    }

    /// Column-wise dynamic time warping: letters may be slightly wider or narrower
    private static func warp(_ a: Columns, _ b: Columns) -> Float {
        let n = a.count, m = b.count, H = a.height
        guard n > 0, m > 0, H == b.height else { return -1 }
        let inf: Float = 1e9, edge: Float = 0.35, step: Float = 0.15
        var previous = [Float](repeating: inf, count: m + 1)
        var current = previous
        previous[0] = 0
        var best = inf
        a.values.withUnsafeBufferPointer { av in
            b.values.withUnsafeBufferPointer { bv in
                for i in 1...n {
                    current[0] = Float(i) * edge
                    let na = a.norms[i - 1]
                    for j in 1...m {
                        let nb = b.norms[j - 1]
                        let cost: Float
                        if na < 0.05 && nb < 0.05 {
                            cost = 0
                        } else if na < 0.05 || nb < 0.05 {
                            cost = 1
                        } else {
                            var s: Float = 0
                            let pa = (i - 1) * H, pb = (j - 1) * H
                            for y in 0..<H { s += av[pa + y] * bv[pb + y] }
                            cost = 1 - s / (na * nb)
                        }
                        current[j] = cost + min(previous[j - 1], min(previous[j], current[j - 1]) + step)
                    }
                    best = min(best, current[m] + Float(n - i) * edge)
                    swap(&previous, &current)
                }
            }
        }
        return 1 - best / Float(m)
    }

    /// `modeHint` (color of the header box) limits the search to maps of that mode.
    /// Returns nil unless the best name is clearly ahead: uncertain means open, never guess.
    func match(mask: Mask, modeHint: String?) -> Hit? {
        let cols = Self.columns(of: mask)
        let latin = latin(cols, modeHint)
        if latin?.isClear == true { return latin }
        let cyrillic = cyrillic(cols, modeHint)
        if cyrillic?.isClear == true { return cyrillic }
        if let hit = pictured(mask, modeHint) { return hit }
        // To this comparison "Потайні поля" looks 83 % like "Pinball Dreams". A name that looks even more like a Cyrillic one is no close call.
        guard let latin, latin.score > cyrillic?.score ?? 0 else { return nil }
        return latin
    }

    private static func similarity(_ a: Columns, _ b: Columns) -> Float {
        let q = Float(min(a.count, b.count)) / Float(max(1, a.count, b.count))
        return q < 0.7 ? 0.3 * q : warp(a, b) * (0.7 + 0.3 * q)
    }

    /// Wrong names came up to 0.90 in English alone, right ones are above 0.93: then the other languages are not needed.
    private func latin(_ cols: Columns, _ modeHint: String?) -> Hit? {
        if let hit = latin(cols, modeHint, references), hit.isClear, hit.score > 0.93 { return hit }
        return latin(cols, modeHint, references + latinReferences)
    }

    private func latin(_ cols: Columns, _ modeHint: String?, _ references: [Reference]) -> Hit? {
        guard cols.count > 0, !references.isEmpty else { return nil }
        let sameMode = references.filter { $0.mode == modeHint }
        let pool = sameMode.isEmpty ? references : sameMode
        let games = Dictionary(MapCatalog.shared.maps.map { ($0.key, $0.gamesCount) }, uniquingKeysWith: max)
        var each: [String: Float] = [:]
        for ref in pool { each[ref.key] = max(each[ref.key] ?? 0, Self.similarity(cols, ref.columns)) }
        let scores = each.map { (key: $0.key, score: $0.value, games: games[$0.key] ?? 0) }
        guard let (key, s1, second) = MapNameChoice.pick(scores) else { return nil }
        let gap = s1 - second
        // Without a safe mode color all maps compete: only the strict threshold counts then
        let isClear = s1 > 0.87 && gap > 0.05
        let isNarrow = !sameMode.isEmpty && s1 > 0.83 && gap > 0.028
        guard isClear || isNarrow else { return nil }
        return Hit(key: key, score: s1, secondScore: second, isClear: isClear)
    }

    /// Best two of all maps, each with its best reference.
    private static func best(_ scores: [(String, Float)]) -> (key: String, first: Float, second: Float)? {
        var each: [String: Float] = [:]
        for (k, s) in scores { each[k] = max(each[k] ?? 0, s) }
        let sorted = each.sorted { $0.value > $1.value }
        guard let top = sorted.first else { return nil }
        return (top.key, top.value, sorted.count > 1 ? sorted[1].value : 0)
    }

    /// The best Cyrillic name. Right ones reach 0.91 and more with 0.11 to the next map; wrong and foreign ones at most 0.86.
    private func cyrillic(_ cols: Columns, _ modeHint: String?) -> Hit? {
        guard cols.count > 0 else { return nil }
        let pool = cyrillicReferences.filter { modeHint == nil || $0.mode == modeHint }
        guard let (key, s, second) = Self.best(pool.map { ($0.key, Self.similarity(cols, $0.columns)) }) else { return nil }
        let gap = s - second
        return Hit(key: key, score: s, secondScore: second, isClear: s > 0.885 && gap > 0.06 || s > 0.87 && gap > 0.1)
    }

    /// The Arabic, Korean or Chinese name that surely stands there. Right ones reach 0.84 and more, 0.19 ahead; maps
    /// that are not in the list at most 0.77.
    private func pictured(_ mask: Mask, _ modeHint: String?) -> Hit? {
        guard let seen = NamePicture.cut(from: mask.raw.data, width: mask.raw.width, height: mask.raw.height) else { return nil }
        let pool = pictures.filter { modeHint == nil || MapCatalog.shared.map(forKey: $0.key)?.modeKey == modeHint }
        guard let (key, s, second) = Self.best(pool.map { ($0.key, Float(seen.similarity($0.picture))) }) else { return nil }
        let gap = s - second
        guard s > 0.79 && gap > 0.2 || s > 0.88 && gap > 0.12 else { return nil }
        return Hit(key: key, score: s, secondScore: second, isClear: true)
    }
}
