import CoreGraphics
import Foundation

/// Device-independent game-rect search and color correction, ported from the website's `live-kern.js`
/// (Build 867: `suchRectFrei`, `freiPruef`, `farbNorm`, `farbAnwenden`).
///
/// No fixed colors and no fixed aspect ratio: finds the "blue rows above red block" border by color ratios only,
/// then the three enemy boxes in the actual red of this image. Their six vertical edges give scale and position.
enum DraftFrameLocator {
    typealias Pixels = UnsafeBufferPointer<UInt8>

    /// Left/right edges of the three red pick boxes in the 2000 × 1397 reference grid.
    private static let boxEdges: [Double] = [71, 246, 276, 464, 492, 667]

    @inline(__always)
    static func isBlueRatio(_ r: Int, _ g: Int, _ b: Int) -> Bool {
        // b > 42, b > 1.55 g, b > 1.8 r
        b > 42 && b * 100 > 155 * g && b * 10 > 18 * r
    }

    @inline(__always)
    static func isRedRatio(_ r: Int, _ g: Int, _ b: Int) -> Bool {
        // r > 32, r > 2.1 g, r > 2.1 b
        r > 32 && r * 10 > 21 * g && r * 10 > 21 * b
    }

    private static func median(_ values: [Double]) -> Double? {
        guard !values.isEmpty else { return nil }
        return values.sorted()[(values.count - 1) / 2]
    }

    // MARK: - Game rect

    private struct Candidate {
        let rect: GameRect
        let quality: Double
    }

    private struct BorderPoint {
        let x: Int
        let y: Int
    }

    static func findGameRect(frame: RGBAFrameBuffer) -> GameRect? {
        let w = frame.width, h = frame.height
        guard w >= 120, h >= 80, frame.pixels.count >= w * h * 4 else { return nil }
        return frame.pixels.withUnsafeBufferPointer { px in
            find(px: px, w: w, h: h)
        }
    }

    private static func find(px: Pixels, w: Int, h: Int) -> GameRect? {
        var votes = [Int](repeating: 0, count: h)
        var border: [BorderPoint] = []
        let maxGap = max(5.0, Double(w) * 0.03)

        for x in 0..<w {
            var blueRun = 0, lastBlue = -99, redRun = 0
            for y in 0..<h {
                let i = (y * w + x) * 4
                let r = Int(px[i]), g = Int(px[i + 1]), b = Int(px[i + 2])
                if isBlueRatio(r, g, b) {
                    blueRun += 1
                    redRun = 0
                    if blueRun >= 4 { lastBlue = y }
                } else {
                    blueRun = 0
                    if lastBlue >= 0, Double(y - lastBlue) <= maxGap + Double(redRun), isRedRatio(r, g, b) {
                        redRun += 1
                        if redRun == 4 {
                            votes[y - 3] += 1
                            border.append(BorderPoint(x: x, y: y - 3))
                            lastBlue = -99
                            redRun = 0
                        }
                    } else {
                        redRun = 0
                    }
                }
            }
        }

        // Several border candidates, widest first
        var candidates: [(votes: Int, y: Int)] = []
        let minVotes = max(14.0, Double(w) * 0.03)
        for y in 1..<(h - 1) {
            let s = votes[y - 1] + votes[y] + votes[y + 1]
            if Double(s) >= minVotes { candidates.append((s, y)) }
        }
        candidates.sort { $0.votes != $1.votes ? $0.votes > $1.votes : $0.y < $1.y }
        var chosen: [Int] = []
        for c in candidates where chosen.count < 6 {
            if !chosen.contains(where: { abs($0 - c.y) < 4 }) { chosen.append(c.y) }
        }

        func best(rightThirdOnly: Bool, sameRedOnly: Bool) -> GameRect? {
            var top: Candidate?
            for y in chosen {
                if let c = check(px: px, w: w, h: h, border: border, y0: y,
                                 rightThirdOnly: rightThirdOnly, sameRedOnly: sameRedOnly),
                   c.quality > (top?.quality ?? -1) {
                    top = c
                }
            }
            return top?.rect
        }
        // Portraits can hide the border left of "VS": then only its right third is visible (fallback only).
        // Ban phase: the red-tinted brawler grid continues the border to the right, so the width is wrong; then only
        // border points in exactly the red of the block count (not in the website version, found on iPad screenshots).
        return best(rightThirdOnly: false, sameRedOnly: false)
            ?? best(rightThirdOnly: false, sameRedOnly: true)
            ?? best(rightThirdOnly: true, sameRedOnly: false)
            ?? best(rightThirdOnly: true, sameRedOnly: true)
    }

    private struct LineFit {
        let scale: Double
        let residual: Double
        let edges: [Double]
    }

    private static func fitLine(_ m: [Double]) -> LineFit? {
        var sx = 0.0, sy = 0.0, sxx = 0.0, sxy = 0.0
        for i in 0..<6 {
            sx += boxEdges[i]
            sy += m[i]
            sxx += boxEdges[i] * boxEdges[i]
            sxy += boxEdges[i] * m[i]
        }
        let a = (6 * sxy - sx * sy) / (6 * sxx - sx * sx)
        guard a > 0 else { return nil }
        let b = (sy - a * sx) / 6
        var rest = 0.0
        for i in 0..<6 { rest += abs(m[i] - a * boxEdges[i] - b) }
        return LineFit(scale: a, residual: rest / 6 / a, edges: m)
    }

    private static func check(
        px: Pixels, w: Int, h: Int, border: [BorderPoint], y0: Int, rightThirdOnly: Bool, sameRedOnly: Bool
    ) -> Candidate? {
        var near = border.filter { abs($0.y - y0) <= 2 && $0.y + 3 < h }
        guard near.count >= 10 else { return nil }
        if sameRedOnly {
            // The block starts on the left: take the red of the leftmost points as reference
            func color(_ p: BorderPoint) -> (Double, Double, Double) {
                let j = ((p.y + 3) * w + p.x) * 4
                return (Double(px[j]), Double(px[j + 1]), Double(px[j + 2]))
            }
            let head = near.prefix(max(10, near.count / 4)).map(color)
            guard let r0 = median(head.map(\.0)), let g0 = median(head.map(\.1)), let b0 = median(head.map(\.2)) else {
                return nil
            }
            let t0 = max(6.0, r0 * 0.1)
            near = near.filter { p in
                let c = color(p)
                return abs(c.0 - r0) < t0 && abs(c.1 - g0) < t0 && abs(c.2 - b0) < t0
            }
            guard near.count >= 10 else { return nil }
        }

        // Largest connected x-range (the "VS" gap is allowed)
        var groups: [(from: Int, to: Int, count: Int)] = []
        var st = near[0].x, v = near[0].x, n = 1
        for p in near.dropFirst() {
            if Double(p.x - v) > max(8.0, max(Double(v - st) * 0.6, Double(w) * 0.06)) {
                groups.append((st, v, n))
                st = p.x
                n = 0
            }
            v = p.x
            n += 1
        }
        groups.append((st, v, n))
        guard let g0 = groups.max(by: { $0.count < $1.count }) else { return nil }
        var xl = Double(g0.from), xr = Double(g0.to)
        guard xr - xl >= 24 else { return nil }

        // Actual background red of this image
        var fr: [Double] = [], fg: [Double] = [], fb: [Double] = []
        for p in near where p.x >= g0.from && p.x <= g0.to && p.y + 3 < h {
            let j = ((p.y + 3) * w + p.x) * 4
            fr.append(Double(px[j]))
            fg.append(Double(px[j + 1]))
            fb.append(Double(px[j + 2]))
        }
        guard let R = median(fr), let G = median(fg), let B = median(fb), R >= 30 else { return nil }
        let tol = max(9.0, R * 0.2)
        func isBg(_ x: Int, _ y: Int) -> Bool {
            let i = (y * w + x) * 4
            return abs(Double(px[i]) - R) < tol
                && abs(Double(px[i + 1]) - G) < tol
                && abs(Double(px[i + 2]) - B) < tol
        }

        // A portrait often covers the border on the left: measure the width on the red color itself
        var lefts: [Double] = [], rights: [Double] = []
        for d in [3, 5, 7, 9] {
            let y = y0 + d
            guard y < h else { continue }
            var l = Int(xl), r = Int(xr), out = 0
            var x = Int(xl)
            while x >= 0 && out < 4 {
                if isBg(x, y) { l = x; out = 0 } else { out += 1 }
                x -= 1
            }
            out = 0
            x = Int(xr)
            while x < w && out < 4 {
                if isBg(x, y) { r = x; out = 0 } else { out += 1 }
                x += 1
            }
            lefts.append(Double(l))
            rights.append(Double(r))
        }
        if let l = median(lefts), let r = median(rights) {
            xl = l
            xr = r
        }
        var width = xr - xl
        if rightThirdOnly {
            width *= 3
            xl = xr - width
        }
        guard width >= 24 else { return nil }

        // The red block is 560…900 units wide (notch margin on the left possible)
        let sMin = width / 960, sMax = width / 520
        let yStart = Int((Double(y0) + 55 * sMin).rounded())
        let yEnd = min(h - 1, Int((Double(y0) + 250 * sMax).rounded()))
        let x0 = max(0, Int((xl - width * 0.15).rounded()))
        let x1 = min(w - 1, Int((xr + width * 0.06).rounded()))
        guard yStart <= yEnd, x0 <= x1 else { return nil }

        var fits: [LineFit] = []
        let maxHole = max(1.0, 9 * sMin)
        for y in yStart...yEnd {
            var runs: [(Double, Double)] = []
            var inside = false, start = 0, lastFg = -99, bgSeen = 0
            for x in x0...x1 {
                if isBg(x, y) {
                    bgSeen += 1
                    if inside && Double(x - lastFg) > maxHole {
                        inside = false
                        runs.append((Double(start), Double(lastFg + 1)))
                    }
                } else {
                    if !inside && bgSeen >= 2 {
                        inside = true
                        start = x
                    }
                    if inside { lastFg = x } else { bgSeen = 0 }
                }
            }
            runs = runs.filter { ($0.1 - $0.0) > 140 * sMin && ($0.1 - $0.0) < 215 * sMax }
            guard runs.count >= 3 else { continue }
            for k in 0...(runs.count - 3) {
                let m = [runs[k].0, runs[k].1, runs[k + 1].0, runs[k + 1].1, runs[k + 2].0, runs[k + 2].1]
                if let f = fitLine(m), f.scale >= sMin, f.scale <= sMax, f.residual < 7 { fits.append(f) }
            }
        }
        guard fits.count >= 3 else { return nil }

        // Median scale of the cleanest rows
        fits.sort { $0.residual < $1.residual }
        let good = fits.prefix(max(3, Int((Double(fits.count) * 0.5).rounded(.up))))
        guard let medianScale = median(good.map(\.scale)) else { return nil }
        let close = good.filter { abs($0.scale / medianScale - 1) < 0.02 }
        guard close.count >= 3 else { return nil }
        let a = close.map(\.scale).reduce(0, +) / Double(close.count)
        let offsets = close.map { f in
            zip(f.edges, boxEdges).map { $0 - a * $1 }.reduce(0, +) / 6
        }
        guard let bx = median(offsets) else { return nil }

        // Vertical: top and bottom edge of each box near its left inner side + the blue/red border
        var ys: [Double] = []
        let ym = Int((Double(y0) + 150 * a).rounded())
        for gx in [71.0, 276.0, 492.0] {
            for d in [10.0, 16.0] {
                let x = Int((bx + (gx + d) * a).rounded())
                guard x >= 0, x < w else { continue }
                var y = ym
                while y < h - 1 && Double(y) < Double(ym) + 170 * a {
                    if isBg(x, y) && isBg(x, y + 1) {
                        ys.append(Double(y) - 1022 * a)
                        break
                    }
                    y += 1
                }
                y = min(ym, h - 1)
                while y > 0 && Double(y) > Double(ym) - 170 * a {
                    if isBg(x, y) && isBg(x, y - 1) {
                        ys.append(Double(y + 1) - 850 * a)
                        break
                    }
                    y -= 1
                }
            }
        }
        let expected = Double(y0) - 779 * a
        ys = ys.filter { abs($0 - expected) < 40 * a }
        let by = ys.count >= 3 ? (median(ys) ?? expected) : expected

        // Cross-check: blue rows, red block; covered points (finger, overlay) are allowed
        let probes: [(Double, Double, Bool)] = [
            (583, 729, true), (470, 430, true), (470, 640, true), (600, 300, true),
            (560, 520, true), (520, 180, true), (520, 395, true), (540, 605, true),
            (262, 1000, false), (478, 1000, false), (40, 900, false), (262, 900, false),
            (312, 1110, false), (650, 1070, false)
        ]
        var ok = 0, total = 0
        for p in probes {
            let x = Int((bx + p.0 * a).rounded()), y = Int((by + p.1 * a).rounded())
            guard x >= 0, y >= 0, x < w, y < h else { continue }
            total += 1
            let i = (y * w + x) * 4
            let r = Int(px[i]), g = Int(px[i + 1]), b = Int(px[i + 2])
            if p.2 ? isBlueRatio(r, g, b) : isRedRatio(r, g, b) { ok += 1 }
        }
        guard total >= 10, Double(ok) >= Double(total) * 0.64 else { return nil }

        // Phones show only ~1147 of the 1397 reference units in height
        let isPhone = (Double(h) - by) / (1397 * a) < 0.93
        return Candidate(
            rect: GameRect(x: bx, y: by, w: 2000 * a, h: 1397 * a, isWidePhone: isPhone, isExactRedBlock: true),
            quality: Double(ok) / Double(total) + Double(close.count) / 1000
        )
    }

    /// How much of the enemy panel is one even team red, and how much of the ally rows is team blue (0…1 each).
    /// Skins, result screens and match scenes can hit single probe points, but never fill these areas.
    static func panelCoverage(frame: RGBAFrameBuffer, x X: (Double) -> Double, y Y: (Double) -> Double) -> (red: Double, blue: Double) {
        let w = frame.width, h = frame.height
        guard frame.pixels.count >= w * h * 4 else { return (0, 0) }
        return frame.pixels.withUnsafeBufferPointer { px in
            func at(_ gx: Double, _ gy: Double) -> (Int, Int, Int)? {
                let x = Int(X(gx).rounded()), y = Int(Y(gy).rounded())
                guard x >= 0, y >= 0, x < w, y < h else { return nil }
                let i = (y * w + x) * 4
                return (Int(px[i]), Int(px[i + 1]), Int(px[i + 2]))
            }
            // Enemy panel without boxes, ban icons and "VS"
            var reds: [(Int, Int, Int)] = []
            for gy in stride(from: 800.0, through: 1130, by: 11) {
                for gx in [20.0, 34, 48, 254, 261, 268, 472, 478, 484] { if let c = at(gx, gy) { reds.append(c) } }
            }
            let upperCount = reds.count
            for gy in stride(from: 1110.0, through: 1380, by: 15) {
                for gx in stride(from: 40.0, through: 640, by: 40) { if let c = at(gx, gy) { reds.append(c) } }
            }
            func evenRed(_ points: ArraySlice<(Int, Int, Int)>) -> Double {
                let team = points.filter { isRedRatio($0.0, $0.1, $0.2) }
                guard points.count >= 60, team.count * 2 >= points.count else { return 0 }
                let mid = team.map { $0.0 }.sorted()[team.count / 2]
                let tolerance = max(10, mid / 6)
                return Double(team.filter { abs($0.0 - mid) <= tolerance }.count) / Double(points.count)
            }
            // A phone picture ends right below the boxes: inside a window its lower part is missing
            let red = max(evenRed(reds[...]), evenRed(reds[..<upperCount]))
            var blue = 0, total = 0
            for row in [130.0, 344, 557] {
                for gy in stride(from: row + 16, through: row + 190, by: 14) {
                    for gx in stride(from: 260.0, through: 620, by: 20) {
                        guard let c = at(gx, gy) else { continue }
                        total += 1
                        if isBlueRatio(c.0, c.1, c.2) { blue += 1 }
                    }
                }
            }
            return (red, total > 0 ? Double(blue) / Double(total) : 0)
        }
    }

    // MARK: - Color correction

    /// `output = m · (color − black)`
    struct ColorTransform {
        let m: [Double]     // 3 × 3, row-major
        let black: [Double]
    }

    /// Team red, team blue, black and white are always the same in the game. If the image deviates (Night Shift,
    /// dim screen, pale stream), returns the transform that restores the original colors, otherwise nil.
    static func colorTransform(frame: RGBAFrameBuffer, rect: GameRect) -> ColorTransform? {
        let w = frame.width, h = frame.height
        guard rect.w > 0, frame.pixels.count >= w * h * 4 else { return nil }
        let s = rect.w / 2000

        return frame.pixels.withUnsafeBufferPointer { px -> ColorTransform? in
            func at(_ gx: Double, _ gy: Double) -> (Int, Int, Int)? {
                let x = Int((rect.x + gx * s).rounded()), y = Int((rect.y + gy * s).rounded())
                guard x >= 0, y >= 0, x < w, y < h else { return nil }
                let i = (y * w + x) * 4
                return (Int(px[i]), Int(px[i + 1]), Int(px[i + 2]))
            }
            func middle(_ l: ArraySlice<(Int, Int, Int)>) -> [Double] {
                let mid = (l.count - 1) / 2
                return [
                    Double(l.map { $0.0 }.sorted()[mid]),
                    Double(l.map { $0.1 }.sorted()[mid]),
                    Double(l.map { $0.2 }.sorted()[mid])
                ]
            }

            var reds: [(Int, Int, Int)] = [], blues: [(Int, Int, Int)] = [], all: [(Int, Int, Int)] = []
            for y in stride(from: 1040.0, to: 1120, by: 8) {
                for x in stride(from: 20.0, to: 660, by: 16) {
                    if let c = at(x, y), isRedRatio(c.0, c.1, c.2) { reds.append(c) }
                }
            }
            for y in stride(from: 800.0, to: 845, by: 8) {
                for x in stride(from: 20.0, to: 300, by: 12) {
                    if let c = at(x, y), isRedRatio(c.0, c.1, c.2) { reds.append(c) }
                }
            }
            for z in [130.0, 344, 557] {
                for y in stride(from: z + 14, to: z + 190, by: 11) {
                    for x in stride(from: 280.0, to: 620, by: 12) {
                        if let c = at(x, y), isBlueRatio(c.0, c.1, c.2) { blues.append(c) }
                    }
                }
            }
            all.reserveCapacity(5000)
            for y in stride(from: 40.0, to: 1000, by: 12) {
                for x in stride(from: 6.0, to: 720, by: 12) {
                    if let c = at(x, y) { all.append(c) }
                }
            }
            guard reds.count >= 40, blues.count >= 40, all.count >= 500 else { return nil }

            blues.sort { $0.2 > $1.2 }
            all.sort { ($0.0 * 30 + $0.1 * 59 + $0.2 * 11) < ($1.0 * 30 + $1.1 * 59 + $1.2 * 11) }
            let R = middle(reds[...])
            let B = middle(blues.prefix(Int((Double(blues.count) * 0.6).rounded(.up))))
            let S = middle(all.prefix(max(1, Int((Double(all.count) * 0.02).rounded(.up)))))
            let W = middle(all.suffix(max(1, Int((Double(all.count) * 0.006).rounded(.up)))))

            let target: [[Double]] = [[158, 12, 0], [20, 83, 253], [255, 255, 255]]
            let actual = [R, B, W]
            var deviation = S.max() ?? 0
            for j in 0..<3 {
                for k in 0..<3 { deviation = max(deviation, abs(actual[j][k] - target[j][k])) }
            }
            guard deviation >= 26 else { return nil }

            // Solve M · (color − black) = target
            let a = actual.map { q in [q[0] - S[0], q[1] - S[1], q[2] - S[2]] }
            let c00 = a[1][1] * a[2][2] - a[1][2] * a[2][1]
            let c01 = a[1][0] * a[2][2] - a[1][2] * a[2][0]
            let c02 = a[1][0] * a[2][1] - a[1][1] * a[2][0]
            let det = a[0][0] * c00 - a[0][1] * c01 + a[0][2] * c02
            guard abs(det) >= 20000 else { return nil }
            let inv: [[Double]] = [
                [c00, a[0][2] * a[2][1] - a[0][1] * a[2][2], a[0][1] * a[1][2] - a[0][2] * a[1][1]],
                [-c01, a[0][0] * a[2][2] - a[0][2] * a[2][0], a[0][2] * a[1][0] - a[0][0] * a[1][2]],
                [c02, a[0][1] * a[2][0] - a[0][0] * a[2][1], a[0][0] * a[1][1] - a[0][1] * a[1][0]]
            ]
            var m = [Double](repeating: 0, count: 9)
            for c in 0..<3 {
                for i in 0..<3 {
                    let sum = inv[i][0] * target[0][c] + inv[i][1] * target[1][c] + inv[i][2] * target[2][c]
                    let value = sum / det
                    guard value.isFinite, abs(value) <= 7 else { return nil }
                    m[c * 3 + i] = value
                }
            }
            return ColorTransform(m: m, black: S)
        }
    }

    /// Applies the correction in place (no extra frame buffer: the broadcast extension has only 50 MB).
    static func apply(_ t: ColorTransform, to frame: RGBAFrameBuffer) {
        let m = t.m.map { Float($0) }
        let s0 = Float(t.black[0]), s1 = Float(t.black[1]), s2 = Float(t.black[2])
        let (m0, m1, m2, m3, m4, m5, m6, m7, m8) = (m[0], m[1], m[2], m[3], m[4], m[5], m[6], m[7], m[8])
        let count = frame.pixels.count - 3
        frame.pixels.withUnsafeMutableBufferPointer { px in
            var i = 0
            while i < count {
                let r = Float(px[i]) - s0, g = Float(px[i + 1]) - s1, b = Float(px[i + 2]) - s2
                px[i] = UInt8(max(0, min(255, m0 * r + m1 * g + m2 * b)))
                px[i + 1] = UInt8(max(0, min(255, m3 * r + m4 * g + m5 * b)))
                px[i + 2] = UInt8(max(0, min(255, m6 * r + m7 * g + m8 * b)))
                i += 4
            }
        }
    }
}
