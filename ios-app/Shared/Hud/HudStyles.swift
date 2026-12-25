import Foundation
#if canImport(CoreGraphics)
import CoreGraphics
#endif

/// The looks of the floating window besides "Classic". On the iPhone the window is a full rectangle that the system
/// places and scales, so each look fills it completely; without the parts that need a finger.
final class HudStyles {
    let p: HudPen
    let look: OverlayLook
    let raw: HudModel
    let fresh: HudFresh?
    /// Progress of the entrance of the message, 0...1.
    let enter: CGFloat

    init(_ canvas: HudCanvas, _ look: OverlayLook, _ m: HudModel, fresh: HudFresh? = nil, enter: CGFloat = 1, roll: @escaping (String, Double) -> Double = { _, v in v }) {
        p = HudPen(canvas, look, roll: roll)
        self.look = look
        raw = m
        self.fresh = look.pickMessage && m.mode != .done ? fresh : nil
        self.enter = enter
    }

    static let slimSize = CGSize(width: 250, height: 38)

    /// The strip during the match: only the result, so that the game stays free.
    static func drawSlim(_ canvas: HudCanvas, _ m: HudModel) {
        let p = HudPen(canvas, OverlayLook())
        p.rect(CGRect(origin: .zero, size: slimSize), HudColor.bg)
        let w = p.text("\(m.blue)%", 12, 19, 23, HudColor.blue)
        let e = m.expected.map { p.text($0, slimSize.width - 12, 19, 12, HudColor.muted, .right, room: 90, heavy: false) + 10 } ?? 0
        p.text(m.title, 12 + w + 10, 19, 15, HudColor.white, room: slimSize.width - w - e - 34)
    }

    /// Size of the window in points of the layout.
    static func size(_ look: OverlayLook, _ m: HudModel, fresh: HudFresh? = nil) -> CGSize {
        switch look.style {
        case .classic: return .zero
        case .dock: return CGSize(width: 480, height: look.figures ? 98 : 74)
        case .island: return CGSize(width: 340, height: 100)
        case .rail: return CGSize(width: 140, height: 262)
        case .cards: return CGSize(width: 260, height: 200)
        case .broadcast: return m.mode == .done ? CGSize(width: 480, height: 200) : CGSize(width: 480, height: 128)
        }
    }

    func draw() {
        let s = Self.size(look, raw, fresh: fresh)
        p.rect(CGRect(origin: .zero, size: s), HudColor.bg)
        switch look.style {
        case .classic: break
        case .dock, .island: block(s)
        case .rail: rail(s)
        case .cards: cards(s)
        case .broadcast: broadcast(s)
        }
    }

    private struct Col { let w: CGFloat; let draw: (CGRect) -> Void }

    // MARK: Dock and Island: the brawler on the left, the numbers next to it

    private func block(_ s: CGSize) {
        let m = raw.shown
        let dock = look.style == .dock
        let two = m.moves.first?.partner != nil && fresh == nil
        let b: CGFloat = m.mode == .done ? 112 : two ? (dock ? 138 : 128) : dock ? 82 : 92
        let bar = CGRect(b, 0, s.width - 6, s.height)
        let cy = s.height / 2
        let label = !dock && look.names

        if let h = fresh {
            p.icon(h.key, .square(b / 2, cy, min(62, s.height - 14)), ring: h.team == .blue ? HudColor.blue : HudColor.red)
            p.message(m, h, bar, icon: false)
            return
        }
        switch m.mode {
        case .wait:
            p.glyph(HudGlyph.scan, b / 2, cy, 32, m.calculating ? HudColor.green : HudColor.muted)
            p.waiting(m, CGRect(b - 4, 0, s.width - 14, s.height))
        case .done:
            p.percent("blue", m.blue, b / 2 + 2, cy - 7, 40, HudColor.blue, .center)
            p.text(m.tx("Satz", "Set"), b / 2 + 2, cy + 22, 12, HudColor.muted, .center, heavy: false)
            let w: CGFloat = dock ? 56 : 0
            if dock {
                let start = columns(outcomes(m, w), bar, room: w * 4)
                verdict(m, CGRect(bar.minX + 4, 0, start - 8, s.height))
            } else {
                verdict(m, CGRect(bar.minX + 4, 4, bar.maxX - 6, 48))
                let q = (bar.width - 8) / 4
                for i in 0..<4 {
                    let cx = bar.minX + 4 + q * (CGFloat(i) + 0.5)
                    p.text(Bo3SetDistribution.labels[i], cx, 63, 12, HudPen.outcomeColors[i], .center)
                    p.text("\(m.outcomes[i])%", cx, 80, 13, HudColor.white, .center, room: q - 4)
                }
            }
        case .ban, .pick:
            let keys = m.top.keys
            let size: CGFloat = dock ? 60 : label || two ? 58 : 66
            let step = size + 4
            let iy = label ? 41 : cy
            for (i, k) in keys.enumerated() {
                let cx = b / 2 + 2 + (CGFloat(i) - CGFloat(keys.count - 1) / 2) * step
                let field = CGRect(cx - size / 2 - 5, 4, cx + size / 2 + 5, label ? 76 : s.height - 4)
                if !p.figure(k, field) { p.icon(k, .square(cx, iy, size)) }
                if label { p.text(m.top.names[i], cx, 87, 12, HudColor.white, .center, room: keys.count == 1 ? b - 6 : size + 2) }
            }
            p.tag(m, 5, 4, room: b - 8)
            m.mode == .ban ? bans(m, bar, dock) : pick(m, bar, dock)
        }
    }

    private func verdict(_ m: HudModel, _ r: CGRect) {
        p.text(m.title, r.minX, m.expected == nil ? r.midY : r.midY - 9, 17, HudColor.white, room: r.width, low: 0.6)
        if let e = m.expected { p.text(e, r.minX, r.midY + 11, 12, HudColor.muted, room: r.width, heavy: false) }
    }

    private func bans(_ m: HudModel, _ bar: CGRect, _ dock: Bool) {
        let cy = bar.midY
        let s: CGFloat = 22
        p.banned(m, bar.minX + 6, cy - s - 1.5, s, 3, rows: true)
        let x = bar.minX + 6 + 3 * (s + 3) + 8
        if dock {
            let start = columns(others(m), bar, room: bar.maxX - x - 88)
            let named = look.names
            p.text(named ? m.top.name : m.tx("Bester Ban", "Best ban"), x, cy - 9, 15, named ? HudColor.white : HudColor.red, room: start - x - 6)
            p.text(m.top.reason, x, cy + 10, 11.5, HudColor.muted, room: start - x - 6, heavy: false)
        } else {
            let room = bar.maxX - x - 4
            p.text(m.tx("Bester Ban", "Best ban"), x, 20, 14, HudColor.red, room: room)
            p.text(m.top.reason, x, 37, 11.5, HudColor.muted, room: room, heavy: false)
            for (i, a) in m.moves.dropFirst().enumerated() { p.icon(a.key, .square(x + 18 + CGFloat(i) * 42, 71, 36)) }
        }
    }

    private func pick(_ m: HudModel, _ bar: CGRect, _ dock: Bool) {
        let top = m.top
        let cy = bar.midY
        let gw: CGFloat = dock ? 78 : 82
        let mid = bar.minX + gw / 2
        if dock { p.text(top.gain, mid, cy, 34, top.color, .center, room: gw - 8) } else {
            p.text(top.gain, mid, top.chance == nil ? cy : cy - 9, 34, top.color, .center, room: gw - 6)
            if let v = top.chance {
                p.text(m.tx("Sieg", "Win") + " \(Int(p.roll("chance", Double(v)).rounded()))%", mid, cy + 18, 12, HudColor.white, .center, room: gw - 6, heavy: false)
            }
        }
        var cols = others(m)
        if dock, let v = top.chance {
            cols.insert(Col(w: 58) { [p] r in
                p.percent("chance", v, r.midX, r.midY - 9, 17, HudColor.white, .center)
                p.text(m.tx("statt", "from") + " \(m.blue)", r.midX, r.midY + 11, 11, HudColor.muted, .center, room: r.width - 4, heavy: false)
            }, at: 0)
        }
        let start = columns(cols, bar, room: bar.width - gw - (dock ? 92 : 0))
        if dock { p.names(m, CGRect(bar.minX + gw + 2, 0, start - 6, bar.maxY), 14) }
    }

    /// Reply, counter and the next best, the most important first.
    private func others(_ m: HudModel) -> [Col] {
        var cols: [Col] = []
        let foe = m.enemy ? HudColor.blue : HudColor.red
        let gap: CGFloat = 15
        func small(_ key: String, _ label: String, _ color: UInt32) -> Col {
            Col(w: 52) { [p] r in
                p.round(key, r.midX, r.midY - 10, 28, foe)
                p.text(label, r.midX, r.midY + gap + 2, 11, color, .center, room: r.width - 4, heavy: false)
            }
        }
        if let r = m.top.reply { cols.append(small(r, m.tx("danach", "next"), HudColor.muted)) }
        if let k = m.counter { cols.append(small(k, m.tx("Konter", "Counter"), HudColor.red)) }
        let ban = m.mode == .ban
        for a in m.moves.dropFirst() {
            cols.append(Col(w: ban && !look.names ? 46 : 54) { [p, look] r in
                if ban, !look.names { p.icon(a.key, .square(r.midX, r.midY, 36)); return }
                p.pair(a.keys, r.midX, r.midY - 10, 28)
                p.text(ban ? a.name : a.gain, r.midX, r.midY + gap + 2, ban ? 11 : 13, ban ? HudColor.white : a.color, .center, room: r.width - 4)
            })
        }
        return cols
    }

    private func outcomes(_ m: HudModel, _ w: CGFloat) -> [Col] {
        m.outcomes.enumerated().map { i, v in
            Col(w: w) { [p] r in
                p.text(Bo3SetDistribution.labels[i], r.midX, r.midY - 10, 13, HudPen.outcomeColors[i], .center)
                p.text("\(v)%", r.midX, r.midY + 10, 14, HudColor.white, .center, room: r.width - 4)
            }
        }
    }

    /// As many columns as fit, right-aligned. Returns where they begin.
    @discardableResult
    private func columns(_ cols: [Col], _ r: CGRect, room: CGFloat) -> CGFloat {
        var shown = cols[...]
        while !shown.isEmpty, shown.reduce(0, { $0 + $1.w }) > room { shown.removeLast() }
        let start = r.maxX - shown.reduce(0) { $0 + $1.w }
        var x = start
        for col in shown {
            p.rule(x, r.minY + 13, r.maxY - 13)
            col.draw(CGRect(x, r.minY, x + col.w, r.maxY))
            x += col.w
        }
        return start
    }

    // MARK: Side rail

    private func rail(_ s: CGSize) {
        let m = raw.shown
        let cx = s.width / 2
        let room = s.width - 16
        if let h = fresh {
            p.icon(h.key, .square(cx, 62, 84), ring: h.team == .blue ? HudColor.blue : HudColor.red)
            var y: CGFloat = 126
            if look.names { p.text(BrawlerCatalog.displayName(for: h.key), cx, y, 19, HudColor.white, .center, room: room); y += 24 }
            let label = h.grade.label(english: m.english)
            let w = p.c.width(label, 15, heavy: true)
            p.grade(h.grade, cx - w / 2 - 2, y, 13)
            p.text(label, cx + 8, y, 15, HudColor.of(h.grade), .center, room: room - 20)
            p.text(SlengineAnalytics.formatPoints(h.delta, english: m.english), cx, y + 28, 30, HudColor.of(h.grade), .center, room: room)
            if let b = h.betterKey {
                p.ruler(206, 8, s.width - 8)
                p.round(b, 28, 234, 32, HudColor.green)
                p.text(m.tx("Besser", "Better"), 52, look.names ? 225 : 234, 11.5, HudColor.muted, room: 80, heavy: false)
                if look.names { p.text(BrawlerCatalog.displayName(for: b), 52, 242, 14, HudColor.white, room: 80) }
            }
            return
        }
        switch m.mode {
        case .wait:
            p.glyph(HudGlyph.scan, cx, 90, 40, m.calculating ? HudColor.green : HudColor.muted)
            p.lines(m.title, cx, 148, 15, room: room, m.calculating ? HudColor.green : HudColor.white, align: .center)
            if !m.sub.isEmpty { p.lines(m.sub, cx, 202, 11.5, room: room, HudColor.muted, align: .center) }
        case .done:
            p.percent("blue", m.blue, cx, 42, 48, HudColor.blue, .center)
            p.text(m.title, cx, 78, 17, HudColor.white, .center, room: room)
            if let e = m.expected { p.text(e, cx, 98, 12.5, HudColor.muted, .center, room: room, heavy: false) }
            for (i, v) in m.outcomes.enumerated() {
                let y = 132 + CGFloat(i) * 34
                p.ruler(y - 17, 10, s.width - 10)
                p.text(Bo3SetDistribution.labels[i], 14, y, 16, HudPen.outcomeColors[i])
                p.text("\(v)%", s.width - 14, y, 16, HudColor.white, .right)
            }
        case .ban, .pick:
            let top = m.top
            let keys = top.keys
            let ban = m.mode == .ban
            let size: CGFloat = keys.count > 1 ? 60 : 76
            for (i, k) in keys.enumerated() {
                let x = cx + (CGFloat(i) - CGFloat(keys.count - 1) / 2) * (size + 4)
                if !p.figure(k, CGRect(x - size / 2 - 3, 25, x + size / 2 + 3, 103), ground: true) { p.icon(k, .square(x, keys.count > 1 ? 58 : 60, size)) }
            }
            p.tag(m, 6, 6, room: s.width - 60)
            if let v = top.chance { p.percent("chance", v, s.width - 7, 13, 14, HudColor.white, .right) } else if ban { p.text(m.sub, s.width - 7, 13, 14, HudColor.white, .right) }
            if look.names {
                p.text(top.names.joined(separator: " + "), cx, 116, 17, HudColor.white, .center, room: room, low: 0.6)
                p.text(top.reason, cx, 135, 12, top.chance == nil && !ban ? top.color : HudColor.muted, .center, room: room, heavy: false)
            } else {
                p.lines(ban ? m.tx("Bester Ban", "Best ban") : top.reason, cx, 125, 14, room: room, HudColor.white, limit: 2, align: .center)
            }
            if ban {
                p.banned(m, cx - 33, 150, 20, 3, rows: true)
                p.ruler(202, 8, s.width - 8)
                let list = m.moves.dropFirst()
                for (i, a) in list.enumerated() {
                    let x = cx + (CGFloat(i) - CGFloat(list.count - 1) / 2) * 62
                    p.icon(a.key, .square(x, look.names ? 223 : 232, look.names ? 32 : 44))
                    if look.names { p.text(a.name, x, 249, 11.5, HudColor.white, .center, room: 58) }
                }
                return
            }
            p.text(top.gain, cx, 168, 44, top.color, .center, room: room)
            p.ruler(196, 8, s.width - 8)
            let foe = m.enemy ? HudColor.blue : HudColor.red
            var cells: [(CGFloat) -> Void] = []
            func cell(_ key: String, _ label: String, _ color: UInt32) {
                cells.append { [p] x in p.round(key, x, 220, 32, foe); p.text(label, x, 248, 11, color, .center, room: 42, heavy: false) }
            }
            if let r = top.reply { cell(r, m.tx("danach", "next"), HudColor.muted) }
            if let k = m.counter { cell(k, m.tx("Konter", "Counter"), HudColor.red) }
            for a in m.moves.dropFirst() { cells.append { [p] x in p.pair(a.keys, x, 220, a.partner == nil ? 32 : 25); p.text(a.gain, x, 248, 13, a.color, .center, room: 42) } }
            let n = min(3, cells.count)
            for i in 0..<n { cells[i](8 + room * (CGFloat(i) + 0.5) / CGFloat(n)) }
        }
    }

}
