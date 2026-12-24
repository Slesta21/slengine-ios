import Foundation

/// Draws the looks of the window as SVG, so that they can be looked at without a Mac. Text is measured with the real font.
final class SVGCanvas: HudCanvas {
    private(set) var out = ""
    private(set) var texts: [CGRect] = []
    private var open = [0]
    private var id = 0
    /// Files of the pictures by name ("p:COLT", "f:COLT").
    let pictures: [String: String]
    let tints: [String: UInt32]
    static let heavyFont = FontWidths("Inter-900"), boldFont = FontWidths("Inter-700")

    init(pictures: [String: String] = [:], tints: [String: UInt32] = [:]) {
        self.pictures = pictures
        self.tints = tints
    }

    private func color(_ c: UInt32) -> String { String(format: "#%06X\" %%-opacity=\"%.3f", c & 0xFFFFFF, Double(c >> 24) / 255) }
    private func put(_ s: String) { out += s + "\n" }
    private func shape(_ p: HudPath, _ attrs: String) -> String {
        switch p {
        case let .round(r, q): return "<rect x=\"\(r.minX)\" y=\"\(r.minY)\" width=\"\(max(0, r.width))\" height=\"\(max(0, r.height))\" rx=\"\(q)\" \(attrs)/>"
        case let .poly(pts, closed): return "<\(closed ? "polygon" : "polyline") points=\"\(pts.map { "\($0.x),\($0.y)" }.joined(separator: " "))\" \(attrs)/>"
        case let .curve(a, b, c, d): return "<path d=\"M\(a.x) \(a.y)C\(b.x) \(b.y) \(c.x) \(c.y) \(d.x) \(d.y)\" \(attrs)/>"
        case let .svg(d, at, k): return "<path d=\"\(d)\" transform=\"translate(\(at.x) \(at.y)) scale(\(k))\" vector-effect=\"non-scaling-stroke\" \(attrs)/>"
        }
    }

    func save() { open.append(0) }
    func restore() { put(String(repeating: "</g>", count: open.removeLast())) }
    func rotate(_ degrees: CGFloat, around p: CGPoint) { put("<g transform=\"rotate(\(degrees) \(p.x) \(p.y))\">"); open[open.count - 1] += 1 }
    func clip(_ path: HudPath) {
        id += 1
        put("<clipPath id=\"c\(id)\">\(shape(path, ""))</clipPath><g clip-path=\"url(#c\(id))\">")
        open[open.count - 1] += 1
    }
    func fill(_ path: HudPath, _ c: UInt32) { put(shape(path, "fill=\"" + color(c).replacingOccurrences(of: "%", with: "fill") + "\"")) }
    func stroke(_ path: HudPath, _ c: UInt32, _ width: CGFloat, dash: [CGFloat], round: Bool) {
        put(shape(path, "fill=\"none\" stroke=\"" + color(c).replacingOccurrences(of: "%", with: "stroke") + "\" stroke-width=\"\(width)\""
            + (dash.isEmpty ? "" : " stroke-dasharray=\"\(dash.map { "\($0)" }.joined(separator: " "))\"") + (round ? " stroke-linecap=\"round\" stroke-linejoin=\"round\"" : "")))
    }
    private func file(_ i: HudImage) -> String? {
        switch i { case .portrait(let k): return pictures["p:" + k]; case .figure(let k): return pictures["f:" + k] }
    }
    func has(_ image: HudImage) -> Bool { file(image) != nil }
    func draw(_ image: HudImage, in r: CGRect, alpha: CGFloat) {
        guard let f = file(image) else { return }
        put("<image href=\"\(f)\" x=\"\(r.minX)\" y=\"\(r.minY)\" width=\"\(r.width)\" height=\"\(r.height)\" preserveAspectRatio=\"none\" opacity=\"\(alpha)\"/>")
    }
    func tint(_ key: String) -> UInt32 { tints[key] ?? 0xFF2C2C32 }

    private func spacing(_ size: CGFloat) -> CGFloat { size * (size >= 20 ? -0.045 : -0.015) }
    func width(_ s: String, _ size: CGFloat, heavy: Bool) -> CGFloat {
        (heavy ? Self.heavyFont : Self.boldFont).width(s) * size + spacing(size) * CGFloat(s.count)
    }
    func text(_ s: String, _ x: CGFloat, _ baseline: CGFloat, _ size: CGFloat, heavy: Bool, _ c: UInt32) {
        texts.append(CGRect(x: x, y: baseline - size, width: width(s, size, heavy: heavy), height: size))
        let t = s.replacingOccurrences(of: "&", with: "&amp;").replacingOccurrences(of: "<", with: "&lt;")
        put("<text x=\"\(x)\" y=\"\(baseline)\" font-size=\"\(size)\" font-weight=\"\(heavy ? 900 : 700)\" letter-spacing=\"\(spacing(size))\" fill=\"" + color(c).replacingOccurrences(of: "%", with: "fill") + "\">\(t)</text>")
    }

    func document(_ s: CGSize) -> String {
        "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 \(s.width) \(s.height)\" width=\"\(s.width)\" height=\"\(s.height)\" font-family=\"Inter\">\n\(out)</svg>"
    }
}

/// Widths of the letters of a TrueType font (tables cmap 4, hhea, hmtx).
final class FontWidths {
    private var data = [UInt8]()
    private var tables: [String: Int] = [:]
    private var em = 1.0, metrics = 1, map = 0

    init(_ name: String) {
        guard let d = FileManager.default.contents(atPath: (ProcessInfo.processInfo.environment["SLES_RESOURCES"] ?? "Resources") + "/Fonts/\(name).ttf") else { return }
        data = [UInt8](d)
        for i in 0..<u16(4) {
            let at = 12 + i * 16
            tables[String(decoding: data[at..<at + 4], as: UTF8.self)] = u32(at + 8)
        }
        em = Double(u16(tables["head"]! + 18))
        metrics = u16(tables["hhea"]! + 34)
        let cmap = tables["cmap"]!
        for i in 0..<u16(cmap + 2) {
            let sub = cmap + u32(cmap + 4 + i * 8 + 4)
            if u16(sub) == 4 { map = sub }
        }
    }

    private func u16(_ i: Int) -> Int { Int(data[i]) << 8 | Int(data[i + 1]) }
    private func u32(_ i: Int) -> Int { u16(i) << 16 | u16(i + 2) }

    private func glyph(_ c: Int) -> Int {
        let n = u16(map + 6) / 2
        for i in 0..<n where c <= u16(map + 14 + i * 2) {
            let start = u16(map + 16 + n * 2 + i * 2)
            guard c >= start else { return 0 }
            let delta = u16(map + 16 + n * 4 + i * 2), at = map + 16 + n * 6 + i * 2, range = u16(at)
            if range == 0 { return (c + delta) & 0xFFFF }
            let g = u16(at + range + (c - start) * 2)
            return g == 0 ? 0 : (g + delta) & 0xFFFF
        }
        return 0
    }

    func width(_ s: String) -> CGFloat {
        guard map > 0 else { return CGFloat(s.count) * 0.6 }
        return CGFloat(s.unicodeScalars.reduce(0.0) { $0 + Double(u16(tables["hmtx"]! + min(glyph(Int($1.value)), metrics - 1) * 4)) } / em)
    }
}
