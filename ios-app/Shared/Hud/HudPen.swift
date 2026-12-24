import Foundation
#if canImport(CoreGraphics)
import CoreGraphics
#endif

extension CGRect {
    init(_ l: CGFloat, _ t: CGFloat, _ r: CGFloat, _ b: CGFloat) { self.init(x: l, y: t, width: r - l, height: b - t) }
    static func square(_ cx: CGFloat, _ cy: CGFloat, _ s: CGFloat) -> CGRect { CGRect(x: cx - s / 2, y: cy - s / 2, width: s, height: s) }
}

enum HudGlyph {
    static let scan = "M4 9V6A2 2 0 0 1 6 4H9M15 4H18A2 2 0 0 1 20 6V9M20 15V18A2 2 0 0 1 18 20H15M9 20H6A2 2 0 0 1 4 18V15M8 12H16"
}

extension PickGrade {
    /// Icon in a 12 x 12 field, `true` = drawn as a line.
    var hudIcon: (String, Bool) {
        switch self {
        case .brill: return ("M6 1.8L10 6L6 10.2L2 6Z", false)
        case .best: return ("M6 1.5L7.3 4.4L10.5 4.7L8.1 6.8L8.9 10.1L6 8.3L3.1 10.1L3.9 6.8L1.5 4.7L4.7 4.4Z", false)
        case .gut: return ("M6 2.2L9.8 6.4L7.4 6.4L7.4 9.8L4.6 9.8L4.6 6.4L2.2 6.4Z", false)
        case .komf: return ("M6 9.8C3.2 8 2 6.7 2 5C2 3.1 4.3 2.2 6 3.8C7.7 2.2 10 3.1 10 5C10 6.7 8.8 8 6 9.8Z", false)
        case .ok: return ("M3 6L9 6", true)
        case .ung: return ("M6 9.8L9.8 5.6L7.4 5.6L7.4 2.2L4.6 2.2L4.6 5.6L2.2 5.6Z", false)
        case .fehl: return ("M3.2 3.2L8.8 8.8M8.8 3.2L3.2 8.8", true)
        case .patz: return ("M6 2.4L6 6.6M6 9.3L6 9.4", true)
        }
    }
}

/// Everything the looks are made of. All sizes in points of the window's own layout.
final class HudPen {
    enum Align { case left, center, right }

    let c: HudCanvas
    let look: OverlayLook
    /// Numbers and bars on the way to their new value, by name.
    let roll: (String, Double) -> Double

    init(_ c: HudCanvas, _ look: OverlayLook, roll: @escaping (String, Double) -> Double = { _, v in v }) {
        self.c = c
        self.look = look
        self.roll = roll
    }

    func box(_ r: CGRect, _ radius: CGFloat, _ color: UInt32, border: UInt32 = 0) {
        c.fill(.round(r, radius), color)
        if border != 0 { c.stroke(.round(r.insetBy(dx: 0.5, dy: 0.5), radius), border, 1, dash: [], round: false) }
    }

    func rect(_ r: CGRect, _ color: UInt32) { c.fill(.round(r, 0), color) }
    func rule(_ x: CGFloat, _ y0: CGFloat, _ y1: CGFloat) { rect(CGRect(x: x - 0.5, y: y0, width: 1, height: y1 - y0), HudColor.line) }
    func ruler(_ y: CGFloat, _ x0: CGFloat, _ x1: CGFloat) { rect(CGRect(x: x0, y: y - 0.5, width: x1 - x0, height: 1), HudColor.line) }

    /// Text centred on `cy`; shrinks to `low` of its size before it is cut. Returns its width.
    @discardableResult
    func text(_ s: String, _ x: CGFloat, _ cy: CGFloat, _ size: CGFloat, _ color: UInt32, _ align: Align = .left, room: CGFloat = 999, low: CGFloat = 0.72, heavy: Bool = true) -> CGFloat {
        var t = s
        var at = size
        var w = c.width(t, at, heavy: heavy)
        if w > room {
            at = max(size * low, at * room / w)
            w = c.width(t, at, heavy: heavy)
            if w > room + 0.5 {
                while t.count > 1, c.width(t + "…", at, heavy: heavy) > room { t.removeLast() }
                t = t.trimmingCharacters(in: .whitespaces) + "…"
                w = c.width(t, at, heavy: heavy)
            }
        }
        let left = align == .left ? x : align == .center ? x - w / 2 : x - w
        c.text(t, left, cy + at * 0.36, at, heavy: heavy, color)
        return w
    }

    /// Lines broken at spaces, centred on `cy`.
    func lines(_ s: String, _ x: CGFloat, _ cy: CGFloat, _ size: CGFloat, room: CGFloat, _ color: UInt32, limit: Int = 3, align: Align = .left) {
        var out = [""]
        for word in s.components(separatedBy: " ") {
            let next = (out[out.count - 1] + " " + word).trimmingCharacters(in: .whitespaces)
            if c.width(next, size, heavy: true) <= room || out[out.count - 1].isEmpty || out.count == limit { out[out.count - 1] = next } else { out.append(word) }
        }
        for (i, l) in out.enumerated() { text(l, x, cy + (CGFloat(i) - CGFloat(out.count - 1) / 2) * size * 1.22, size, color, align, room: room) }
    }

    func percent(_ name: String, _ v: Int, _ x: CGFloat, _ cy: CGFloat, _ size: CGFloat, _ color: UInt32, _ align: Align = .left) {
        text("\(Int(roll(name, Double(v)).rounded()))%", x, cy, size, color, align)
    }

    func glyph(_ d: String, _ cx: CGFloat, _ cy: CGFloat, _ size: CGFloat, _ color: UInt32) {
        c.stroke(.svg(d, CGPoint(x: cx - size / 2, y: cy - size / 2), size / 24), color, 2.1 * size / 24, dash: [], round: true)
    }

    func grade(_ g: PickGrade, _ cx: CGFloat, _ cy: CGFloat, _ size: CGFloat, _ color: UInt32? = nil) {
        let (d, line) = g.hudIcon
        let p = HudPath.svg(d, CGPoint(x: cx - size / 2, y: cy - size / 2), size / 12)
        if line { c.stroke(p, color ?? HudColor.of(g), 2 * size / 12, dash: [], round: true) } else { c.fill(p, color ?? HudColor.of(g)) }
    }

    // Brawlers

    /// The flat icon filling `r`, inside whatever is clipped already.
    func picture(_ key: String, _ r: CGRect, alpha: CGFloat = 1, focus: CGFloat = 0.3, bare: Bool = false) {
        let k = BrawlerCatalog.canonicalKey(key)
        let framed = look.colors && !bare
        rect(r, framed ? c.tint(k) : HudColor.el)
        guard c.has(.portrait(k)) else {
            text(String(k.prefix(2)), r.midX, r.midY, min(r.width, r.height) * 0.34, HudColor.muted, .center)
            return
        }
        // Filling: the longer side counts, the cut lies a little above the middle.
        let s = max(r.width, r.height)
        let whole = CGRect(x: r.midX - s / 2, y: r.minY - (s - r.height) * focus, width: s, height: s)
        if framed {
            let inner = whole.insetBy(dx: s * 0.14, dy: s * 0.14)
            c.save()
            c.clip(.round(inner, s * 0.13))
            c.draw(.portrait(k), in: inner, alpha: alpha)
            c.restore()
        } else {
            c.draw(.portrait(k), in: whole, alpha: alpha)
        }
    }

    func icon(_ key: String, _ r: CGRect, radius: CGFloat? = nil, ring: UInt32 = 0, alpha: CGFloat = 1) {
        let q = radius ?? r.width * 0.24
        c.save()
        c.clip(.round(r, q))
        picture(key, r, alpha: alpha)
        c.restore()
        if ring != 0 { c.stroke(.round(r, q), ring, 1.6, dash: [], round: false) }
    }

    func round(_ key: String, _ cx: CGFloat, _ cy: CGFloat, _ d: CGFloat, _ ring: UInt32) {
        let r = CGRect.square(cx, cy, d)
        c.save()
        c.clip(.round(r, d / 2))
        picture(key, r, bare: true)
        c.restore()
        c.stroke(.round(r, d / 2), ring, 1.6, dash: [], round: false)
    }

    /// Full figure standing on the lower edge of `r`, all in the same scale. False until its picture is loaded.
    func figure(_ key: String, _ r: CGRect, zoom: CGFloat = 1, ground: Bool = false) -> Bool {
        let k = BrawlerCatalog.canonicalKey(key)
        guard look.figures, c.has(.figure(k)), let f = FigureCatalog.of(k) else { return false }
        if look.mix {
            let s = min(r.width * 0.92, r.height * 0.8)
            let t = CGRect(x: r.midX - s / 2, y: r.maxY - s, width: s, height: s)
            box(t, s * 0.2, c.tint(k))
            let top = t.maxY - s * 1.22
            let z = min(s * 1.95 / f.height, s * 1.6 / f.width)
            c.save()
            c.clip(.round(CGRect(t.minX, top - s, t.maxX, t.maxY), s * 0.2))
            c.draw(.figure(k), in: CGRect(x: r.midX - f.width * z / 2, y: top, width: f.width * z, height: f.height * z), alpha: 1)
            c.restore()
            return true
        }
        if look.colors || ground { box(CGRect(r.minX + 1, r.minY + r.height * 0.14, r.maxX - 1, r.maxY), 11, look.colors ? c.tint(k) : HudColor.el) }
        let s = min(r.height / max(610, f.height), r.width * 1.15 / f.width) * zoom
        let top = r.maxY - min(r.height, f.height * s)
        c.save()
        c.clip(.round(CGRect(r.minX - 200, r.minY - 200, r.maxX + 200, r.maxY), 0))
        c.draw(.figure(k), in: CGRect(x: r.midX - f.width * s / 2, y: top, width: f.width * s, height: f.height * s), alpha: 1)
        c.restore()
        return true
    }

    /// One or two icons next to each other, overlapping a little, centred on `cx`.
    func pair(_ keys: [String], _ cx: CGFloat, _ cy: CGFloat, _ s: CGFloat, back: UInt32 = HudColor.bg) {
        let step = s - 4
        let x0 = cx - (s + CGFloat(keys.count - 1) * step) / 2
        for (i, k) in keys.enumerated() {
            let r = CGRect(x: x0 + CGFloat(i) * step, y: cy - s / 2, width: s, height: s)
            if i > 0 { box(r.insetBy(dx: -2, dy: -2), s * 0.3, back) }
            icon(k, r)
        }
    }

    /// The bans so far: three places per team, blue first. In one row, or one row per team.
    func banned(_ m: HudModel, _ x: CGFloat, _ y: CGFloat, _ s: CGFloat, _ gap: CGFloat, rows: Bool) {
        for (t, team) in [(m.blueBans, HudColor.blue), (m.redBans, HudColor.red)].enumerated() {
            for i in 0..<3 {
                let step = CGFloat(i) * (s + gap)
                let r = CGRect(x: x + step + (rows || t == 0 ? 0 : 3 * (s + gap) + gap * 2), y: rows ? y + CGFloat(t) * (s + gap) : y, width: s, height: s)
                if i < team.0.count { icon(team.0[i], r, radius: s * 0.26, ring: team.1) } else {
                    box(r, s * 0.26, HudColor.el)
                    c.stroke(.round(r, s * 0.26), HudColor.alpha(team.1, 0.43), 1.2, dash: [], round: false)
                }
            }
        }
    }

    func tag(_ m: HudModel, _ x: CGFloat, _ y: CGFloat, room: CGFloat = 90) {
        guard !m.tag.isEmpty else { return }
        let w = min(room, c.width(m.tag, 10, heavy: true) + 9)
        box(CGRect(x: x, y: y, width: w, height: 14), 5, m.tagColor)
        text(m.tag, x + w / 2, y + 7, 10, HudColor.ink, .center, room: w - 4, low: 0.6)
    }

    // Shared contents

    /// Name and reason of the suggestion, or the rating of the brawler that is looked at.
    func names(_ m: HudModel, _ r: CGRect, _ size: CGFloat) {
        let top = m.top
        let second = top.chance == nil && m.mode == .pick ? top.color : HudColor.muted
        if !look.names {
            let why = m.mode == .ban ? m.tx("Bester Ban", "Best ban") : top.reason
            if !why.isEmpty { lines(why, r.minX, r.midY, size, room: r.width, second == HudColor.muted ? HudColor.white : second, limit: 2) }
        } else if top.names.count > 1 {
            text(top.names[0], r.minX, r.midY - size * 0.62, size, HudColor.white, room: r.width)
            text(top.names[1], r.minX, r.midY + size * 0.66, size, HudColor.white, room: r.width)
        } else if !top.reason.isEmpty {
            text(top.name, r.minX, r.midY - size * 0.66, size * 1.15, HudColor.white, room: r.width)
            text(top.reason, r.minX, r.midY + size * 0.74, size * 0.88, second, room: r.width, heavy: false)
        } else {
            text(top.name, r.minX, r.midY, size * 1.2, HudColor.white, room: r.width)
        }
    }

    /// Rating of the pick just made.
    func message(_ m: HudModel, _ h: HudFresh, _ r: CGRect, icon withIcon: Bool) {
        var x = r.minX + 10
        if withIcon {
            let s = min(r.height - 10, 56)
            icon(h.key, CGRect(x: x - 4, y: r.midY - s / 2, width: s, height: s), ring: h.team == .blue ? HudColor.blue : HudColor.red)
            x += s + 6
        }
        let name = BrawlerCatalog.displayName(for: h.key)
        let color = HudColor.of(h.grade)
        let rating = h.grade.label(english: m.english) + " " + SlengineAnalytics.formatPoints(h.delta, english: m.english)
        let room = r.maxX - 10 - x
        let label = m.tx("Besser: ", "Better: ").trimmingCharacters(in: .whitespaces)
        if r.width >= 200 {
            // The number large on the right, name and rating next to it.
            let big = r.height > 60
            let dw = text(SlengineAnalytics.formatPoints(h.delta, english: m.english), r.maxX - 12, r.midY, big ? 34 : 25, color, .right)
            let room = room - dw - 14
            let off: CGFloat = big ? 13 : 11
            let y = h.betterKey == nil ? r.midY : r.midY - off
            let nw = look.names ? text(name, x, y, big ? 18 : 15, HudColor.white, room: room * 0.55) : -8
            grade(h.grade, x + nw + 14, y, 12)
            text(h.grade.label(english: m.english), x + nw + 23, y, big ? 14 : 12.5, color, room: room - nw - 23)
            if let b = h.betterKey {
                let y = r.midY + off, d: CGFloat = big ? 23 : 19
                let w = text(label, x, y, big ? 12.5 : 11.5, HudColor.muted, room: room * 0.5, heavy: false)
                round(b, x + w + d / 2 + 6, y, d, HudColor.green)
                if look.names { text(BrawlerCatalog.displayName(for: b), x + w + d + 11, y, big ? 14 : 12, HudColor.white, room: room - w - d - 11, low: 0.6) }
            }
        } else {
            let y = r.midY - (h.betterKey == nil ? 9 : 22) - (look.names ? 0 : 10)
            if look.names { text(name, x, y, 15, HudColor.white, room: room) }
            grade(h.grade, x + 6, y + 20, 12)
            text(rating, x + 16, y + 20, 13, color, room: room - 16)
            if let b = h.betterKey {
                let w = text(label, x, y + 43, 11.5, HudColor.muted, room: room * 0.5, heavy: false)
                if look.names { text(BrawlerCatalog.displayName(for: b), x + w + 5, y + 43, 12, HudColor.white, room: room - w - 5, low: 0.6) } else { round(b, x + w + 15, y + 43, 20, HudColor.green) }
            }
        }
    }

    func waiting(_ m: HudModel, _ r: CGRect) {
        let two = !m.sub.isEmpty
        text(m.title, r.minX, two ? r.midY - 9 : r.midY, 14, m.calculating ? HudColor.green : HudColor.white, room: r.width)
        if two { text(m.sub, r.minX, r.midY + 9, 11, HudColor.muted, room: r.width, heavy: false) }
    }

    static let outcomeColors: [UInt32] = [HudColor.blue, 0xFF9CC3FF, 0xFFFFB0BC, HudColor.red]
}
