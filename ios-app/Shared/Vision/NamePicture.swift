import Foundation

/// A map name as a picture of the whole word, for scripts we have no game font for (Arabic, Korean, Chinese): cut to its
/// ink and compared as one image. Nothing depends on where a "line" starts: dots and low strokes belong to the word.
/// Same as Android's `NamePicture.kt`.
final class NamePicture {
    private static let H = 20
    private static let pad = 2
    private static let ink: Float = 0.4

    private let w: Int
    private let h: Int
    private let d: [Float]
    private let sw: Int
    /// The size everything is compared in, with a border to shift the reference on. Only needed for the name on screen.
    private lazy var small: [Float] = {
        let H = Self.H, pad = Self.pad
        let soft = Self.blur(scaled(sw, H), sw, H)
        let pw = sw + 2 * pad
        var padded = [Float](repeating: 0, count: pw * (H + 2 * pad))
        for y in 0..<H { for x in 0..<sw { padded[(y + pad) * pw + x + pad] = soft[y * sw + x] } }
        return padded
    }()

    private init(_ w: Int, _ h: Int, _ d: [Float]) {
        self.w = w
        self.h = h
        self.d = d
        sw = max(1, Int((Double(w * Self.H) / Double(h)).rounded()))
    }

    /// 0…1, 1 = the same word. Sizes may differ by a pixel or so in each direction.
    func similarity(_ ref: NamePicture) -> Double {
        let ratio = (Double(ref.w) / Double(ref.h)) / (Double(w) / Double(h))
        guard ratio >= 0.8, ratio <= 1.25 else { return 0 }
        var best = fit(ref, sw, Self.H)
        // Other names stay far below this; only a likely one is worth the exact look.
        if best > 0.45 {
            for dh in -1...1 { for dw in -1...2 where dh != 0 || dw != 0 { best = max(best, fit(ref, sw + dw, Self.H + dh)) } }
        }
        return max(0, best * (1 - 0.5 * abs(log(ratio))))
    }

    private func fit(_ ref: NamePicture, _ tw: Int, _ th: Int) -> Double {
        guard tw >= 4 else { return 0 }
        var t = Self.blur(ref.scaled(tw, th), tw, th)
        let n = Double(t.count)
        let mean = t.reduce(0, +) / Float(t.count)
        var tt = 0.0
        for i in 0..<t.count { t[i] -= mean; tt += Double(t[i] * t[i]) }
        guard tt > 1e-6 else { return 0 }
        let pw = sw + 2 * Self.pad, ph = Self.H + 2 * Self.pad
        var best = 0.0
        small.withUnsafeBufferPointer { a in
            t.withUnsafeBufferPointer { b in
                for oy in 0...(ph - th) {
                    for ox in 0...(pw - tw) {
                        var s: Float = 0, q: Float = 0, c: Float = 0
                        for y in 0..<th {
                            let i = (y + oy) * pw + ox, j = y * tw
                            for x in 0..<tw { let v = a[i + x]; s += v; q += v * v; c += v * b[j + x] }
                        }
                        let v = Double(q) - Double(s) * Double(s) / n
                        if v > 1e-6 { best = max(best, Double(c) / (v * tt).squareRoot()) }
                    }
                }
            }
        }
        return best
    }

    private func scaled(_ tw: Int, _ th: Int) -> [Float] {
        let across = Self.weights(w, tw), down = Self.weights(h, th)
        var mid = [Float](repeating: 0, count: tw * h)
        for (x, (from, f)) in across.enumerated() {
            for y in 0..<h {
                var s: Float = 0
                for i in 0..<f.count { s += d[y * w + from + i] * f[i] }
                mid[y * tw + x] = s
            }
        }
        var out = [Float](repeating: 0, count: tw * th)
        for (y, (from, f)) in down.enumerated() {
            for i in 0..<f.count { for x in 0..<tw { out[y * tw + x] += mid[(from + i) * tw + x] * f[i] } }
        }
        return out
    }

    /// Smaller: mean of the covered pixels. Larger: between the two nearest.
    private static func weights(_ from: Int, _ to: Int) -> [(Int, [Float])] {
        let k = Double(from) / Double(to)
        let reach = max(1, k)
        return (0..<to).map { i in
            let c = (Double(i) + 0.5) * k
            let a = max(0, Int(c - reach)), b = min(from - 1, Int(c + reach))
            var f = (a...b).map { p -> Float in
                let x = Double(p)
                if k <= 1 { return Float(max(0.0, 1 - abs(x + 0.5 - c))) }
                let right: Double = min(x + 1, c + k / 2), left: Double = max(x, c - k / 2)
                return Float(max(0.0, right - left))
            }
            let sum = f.reduce(0, +)
            if sum > 0 { for j in 0..<f.count { f[j] /= sum } }
            return (a, f)
        }
    }

    private static func blur(_ m: [Float], _ w: Int, _ h: Int) -> [Float] {
        var out = [Float](repeating: 0, count: m.count)
        for y in 0..<h {
            for x in 0..<w {
                var s: Float = 0
                for yy in max(0, y - 1)...min(h - 1, y + 1) { for xx in max(0, x - 1)...min(w - 1, x + 1) { s += m[yy * w + xx] } }
                out[y * w + x] = s / 9
            }
        }
        return out
    }

    /// Cuts the first piece of text (with all its dots) out of a soft mask.
    static func cut(from m: [Float], width w: Int, height h: Int) -> NamePicture? {
        guard w > 0, h > 0, m.count == w * h else { return nil }
        var a = -1, e = -1
        for x in 0..<w {
            var c: Float = 0
            for y in 0..<h { c = max(c, m[y * w + x]) }
            if c <= ink { continue }
            if a >= 0, Double(x - e) > Double(h) * 0.62 {
                if e - a > h { break }
                a = x
            }
            if a < 0 { a = x }
            e = x
        }
        guard a >= 0 else { return nil }
        let rows = (0..<h).filter { y in (a...e).contains { m[y * w + $0] > ink } }
        guard let y0 = rows.first, let y1 = rows.last else { return nil }
        let ch = y1 - y0 + 1, cw = e - a + 1
        guard ch >= 6, cw >= ch else { return nil }
        var d = [Float]()
        d.reserveCapacity(cw * ch)
        for y in y0...y1 { d.append(contentsOf: m[(y * w + a)...(y * w + e)]) }
        return NamePicture(cw, ch, d)
    }

    /// "width:" and one hex digit per pixel, row by row (`map-bilder.json`).
    static func parse(_ text: String) -> NamePicture? {
        let parts = text.split(separator: ":")
        guard parts.count == 2, let w = Int(parts[0]) else { return nil }
        let px = parts[1].utf8
        guard w >= 4, px.count >= w * 4, px.count % w == 0 else { return nil }
        return NamePicture(w, px.count / w, px.map { Float($0 < 58 ? $0 - 48 : ($0 | 32) - 87) / 15 })
    }
}
