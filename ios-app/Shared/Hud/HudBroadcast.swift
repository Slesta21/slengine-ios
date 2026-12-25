import Foundation
#if canImport(CoreGraphics)
import CoreGraphics
#endif

/// Broadcast: a band with one slant everywhere, like the graphics of a tournament stream.
extension HudStyles {
    func broadcast(_ s: CGSize) {
        let b = Slanted(p, bottom: s.height)
        p.rect(CGRect(origin: .zero, size: s), HudColor.black)
        if raw.mode == .done { endScreen(b, s) } else if let h = fresh { interlude(b, s, h) } else { band(b, s) }
    }

    private func band(_ b: Slanted, _ s: CGSize) {
        let m = raw
        let y0: CGFloat = 30, h: CGFloat = 98
        // Tabs: whose turn it is and what comes next.
        var x: CGFloat = -40
        func tab(_ label: String, _ ground: UInt32, _ color: UInt32, face: String? = nil, grade: PickGrade? = nil, first: Bool = false) {
            let text = p.c.width(label, 13.5, heavy: true)
            let w = text + 24 + (face == nil ? 0 : 46) + (grade == nil ? 0 : 16) + (first ? 40 : 0)
            // A tab that does not fit completely is left out.
            guard first || x + w < s.width - 4 else { return }
            b.plate(x, w, 0, 28, ground)
            var at = b.at(x, 14) + 10 + (first ? 40 : 0)
            if let g = grade { p.grade(g, at + 6, 14, 12); at += 16 }
            p.text(label, at, 14, 13.5, color)
            if let f = face { b.head(f, x + w - 44, 44, 0, 28, focus: 0.42) }
            x += w + 2
        }
        let strong = m.enemy || m.mode == .ban
        tab(m.mode == .wait ? "Slengine" : m.title, strong ? HudColor.red : HudColor.white, HudColor.ink, first: true)
        if m.mode == .ban { tab(m.sub + " Bans", HudColor.bg, HudColor.white) }
        if let look = m.hover, let g = m.hoverGrade { tab(g.label(english: m.english) + " " + look.gain, HudColor.bg, HudColor.of(g), face: look.key, grade: g) } else if m.mode == .pick {
            if let r = m.top.reply { tab(m.enemy ? m.tx("Blau danach", "Blue next") : m.tx("Rot danach", "Red next"), HudColor.bg, HudColor.white, face: r) }
            if let k = m.counter { tab(m.tx("Konter", "Counter"), HudColor.bg, HudColor.red, face: k) }
        }
        b.plate(x, 600, 0, 28, HudColor.bg)

        if m.mode == .wait {
            b.plate(-40, 700, y0, h, HudColor.bg)
            p.glyph(HudGlyph.scan, 44, y0 + h / 2, 38, m.calculating ? HudColor.green : HudColor.muted)
            let two = !m.sub.isEmpty
            p.text(m.title, 82, y0 + h / 2 - (two ? 12 : 0), 21, m.calculating ? HudColor.green : HudColor.white, room: s.width - 96)
            if two { p.text(m.sub, 82, y0 + h / 2 + 13, 13, HudColor.muted, room: s.width - 96, heavy: false) }
            return
        }
        // Chance now, its way there and where the suggestion leads.
        b.plate(-40, 148, y0, h, HudColor.bg)
        if m.mode == .ban {
            let q: CGFloat = 28
            for (t, team) in [(m.blueBans, HudColor.blue), (m.redBans, HudColor.red)].enumerated() {
                for i in 0..<3 {
                    let y = y0 + 18 + CGFloat(t) * (q + 6)
                    let r = CGRect(x: b.at(7, y + q / 2) + CGFloat(i) * (q + 4), y: y, width: q, height: q)
                    if i < team.0.count { p.icon(team.0[i], r, ring: team.1) } else {
                        p.box(r, q * 0.24, HudColor.el)
                        p.c.stroke(.round(r, q * 0.24), HudColor.alpha(team.1, 0.43), 1.2, dash: [], round: false)
                    }
                }
            }
        } else {
            let cy = y0 + 25
            let now = Int(p.roll("blue", Double(m.blue)).rounded())
            p.text("\(now)", b.at(8, cy), cy, 38, HudColor.blue)
            p.text("\(100 - now)", b.at(100, cy), cy, 23, HudColor.red, .right)
            if let v = m.top.chance {
                // Bar: now solid, the way to the new chance pale.
                let y = y0 + 58, w: CGFloat = 92
                let v = CGFloat(p.roll("chance", Double(v)))
                b.plate(8, w, y, 9, HudColor.el)
                b.plate(8, w * max(CGFloat(now), v) / 100, y, 9, HudColor.mix(HudColor.el, v >= CGFloat(now) ? HudColor.blue : HudColor.red, 0.5))
                b.plate(8, w * min(CGFloat(now), v) / 100, y, 9, HudColor.blue)
                p.text(m.tx("Siegchance", "Win chance"), b.at(8, y0 + 84), y0 + 84, 11.5, HudColor.muted, room: 52, low: 0.6, heavy: false)
                p.text("\(Int(v.rounded()))%", b.at(101, y0 + 84), y0 + 84, 14, m.enemy ? HudColor.red : HudColor.blue, .right)
            } else { p.text(m.tx("Siegchance", "Win chance"), b.at(8, y0 + 84), y0 + 84, 11.5, HudColor.muted, room: 90, heavy: false) }
        }

        let top = m.top
        x = 110
        let pw: CGFloat = top.partner != nil ? 76 : 116
        let foot: CGFloat = look.names ? 25 : 0
        for (i, k) in top.keys.enumerated() {
            let key = BrawlerCatalog.canonicalKey(k)
            if look.figures, p.c.has(.figure(key)), let f = FigureCatalog.of(key) {
                b.plate(x, pw, y0, h, look.mix || look.colors ? p.c.tint(key) : HudColor.el)
                p.c.save()
                p.c.clip(b.shape(x, pw, y0, h))
                let z = min(pw * 1.3 / f.width, h * 1.75 / f.height)
                p.c.draw(.figure(key), in: CGRect(x: b.at(x + pw / 2, y0 + 45) - f.width * z / 2, y: y0 + 3, width: f.width * z, height: f.height * z), alpha: 1)
                p.c.restore()
            } else { b.head(k, x, pw, y0, h, focus: 0.34) }
            if look.names {
                b.plate(x, pw, y0 + h - foot, foot, HudColor.white)
                let ny = y0 + h - foot / 2
                p.text(top.names[i], b.at(x + pw / 2, ny), ny, 15, HudColor.ink, .center, room: pw - 14, low: 0.6)
            }
            x += pw + 2
        }
        let altX: CGFloat = m.moves.count > 1 ? 358 : 600
        let vw = min(altX - 2, s.width) - x
        b.plate(x, altX - 2 - x, y0, h, HudColor.bg)
        let vx = b.at(x + vw / 2, y0 + 40)
        if m.mode == .ban { p.lines(m.tx("Bester Ban", "Best ban"), vx, y0 + 40, 23, room: vw - 16, HudColor.red, limit: 2, align: .center) } else {
            p.text(top.gain, vx, y0 + 40, 46, top.color, .center, room: vw - 12, low: 0.5)
        }
        if vw < 110 { p.lines(top.reason, b.at(x + vw / 2, y0 + 78), y0 + 78, 11.5, room: vw - 14, HudColor.white, limit: 2, align: .center) } else if !top.reason.isEmpty {
            p.text(top.reason, b.at(x + vw / 2, y0 + 80), y0 + 80, 12.5, HudColor.white, .center, room: vw - 12, low: 0.8, heavy: false)
        }
        for (i, a) in m.moves.dropFirst().prefix(2).enumerated() {
            let y = y0 + CGFloat(i) * 50
            b.plate(altX, 300, y, 48, HudColor.el)
            var ax = altX
            let aw: CGFloat = a.partner != nil ? 27 : 44
            for k in a.keys { b.head(k, ax, aw, y, 48, focus: 0.4); ax += aw + 2 }
            let left = b.at(ax, y + 24) + 7
            let room = s.width - 6 - left
            if m.mode == .ban { p.text(look.names ? a.name : "\(i + 2)", left, y + 24, 14, HudColor.white, room: room, low: 0.6) } else if a.partner != nil || !look.names {
                p.text(a.gain, left, y + 24, 18, a.color, room: room)
            } else {
                p.text(a.name, left, y + 14, 12, HudColor.white, room: room, low: 0.6)
                p.text(a.gain, left, y + 33, 17, a.color, room: room)
            }
        }
    }

    /// Right after a pick: brawler, rating and the better pick across the whole band; it is wiped in from the left.
    private func interlude(_ b: Slanted, _ s: CGSize, _ h: HudFresh) {
        let m = raw
        p.c.save()
        if enter < 1 { p.c.clip(b.shape(-60, (s.width + 90) * enter, 0, s.height)) }
        let color = h.team == .blue ? HudColor.blue : HudColor.red
        let key = BrawlerCatalog.canonicalKey(h.key)
        if p.c.has(.figure(key)), let f = FigureCatalog.of(key) {
            b.plate(-40, 158, 0, s.height, color)
            p.c.save()
            p.c.clip(b.shape(-40, 158, 0, s.height))
            let z = min(142 / f.width, 210 / f.height)
            p.c.draw(.figure(key), in: CGRect(x: 72 - f.width * z / 2, y: 5, width: f.width * z, height: f.height * z), alpha: 1)
            p.c.restore()
        } else {
            b.plate(-40, 158, 0, s.height, color)
            b.head(h.key, -40, 154, 0, s.height, focus: 0.3)
        }
        let end: CGFloat = h.betterKey == nil ? 700 : 352
        let gx: CGFloat = 120
        b.plate(gx, end - gx - 2, 0, 128, HudColor.bg)
        let label = h.grade.label(english: m.english)
        let lw = min(150, p.c.width(label, 19, heavy: true) + 40)
        b.plate(gx, lw, 0, 36, HudColor.white)
        p.grade(h.grade, b.at(gx + 10, 18) + 6, 18, 13, HudColor.ink)
        p.text(label, b.at(gx + 10, 18) + 18, 18, 19, HudColor.ink, room: lw - 32)
        if look.names { p.text(BrawlerCatalog.displayName(for: h.key), b.at(gx + lw + 10, 18), 18, 16, HudColor.white, room: min(end, 440) - gx - lw - 14, low: 0.6) }
        p.text(SlengineAnalytics.formatPoints(h.delta, english: m.english), b.at(gx + 12, 80), 80, 62, HudColor.of(h.grade), room: min(end, 440) - gx - 20, low: 0.5)
        if let better = h.betterKey {
            b.head(better, end, 200, 0, 100, focus: 0.25, seen: s.width - b.at(end, 100))
            b.plate(end, 200, 100, 28, HudColor.white)
            let t = m.tx("Besser: ", "Better: ").trimmingCharacters(in: .whitespaces)
            p.text(look.names ? t + " " + BrawlerCatalog.displayName(for: better) : t.replacingOccurrences(of: ":", with: ""), b.at(end + 8, 114), 114, 13.5, HudColor.ink, room: s.width - end - 20, low: 0.7)
        }
        p.c.restore()
    }

    private func endScreen(_ b: Slanted, _ s: CGSize) {
        let m = raw
        let blue = Int(p.roll("blue", Double(m.blue)).rounded())
        b.plate(-60, 700, 0, 72, HudColor.bg)
        let a = p.text("\(blue)", 14, 36, 62, HudColor.blue)
        let foe = "\(100 - blue)"
        let fw = p.text(foe, s.width - 14, 36, 62, HudColor.red, .right)
        let x0 = 14 + a + 18
        let room = s.width - 14 - fw - 18 - x0
        p.text(m.title, x0, 26, 24, HudColor.white, room: room)
        p.text([m.tx("Chance auf den Satz", "Chance to win the set"), m.expected].compactMap { $0 }.joined(separator: " · "), x0, 52, 12.5, HudColor.muted, room: room, heavy: false)
        // How the set can end, the width is the chance.
        var x: CGFloat = 0
        let y: CGFloat = 74, h: CGFloat = 32
        for (i, o) in m.outcomes.enumerated() {
            let w = s.width * CGFloat(o) / CGFloat(max(1, m.outcomes.reduce(0, +)))
            b.plate(i == 0 ? -60 : x - 20, i == 3 ? 400 : w - 2 + (i == 0 ? 40 : 0), y, h, HudPen.outcomeColors[i])
            let cx = b.at(x - 20 + w / 2, y + h / 2)
            let label = Bo3SetDistribution.labels[i]
            p.text(w > 74 ? "\(label)  \(o)%" : label, cx + (i == 0 ? 4 : 0), y + h / 2, 14, HudColor.ink, .center, room: w - 8, low: 0.6)
            x += w
        }
        // All six, in the order they were picked.
        let list: [(String, Bool, Int?)] = m.course.count == 6
            ? m.course.map { ($0.key, $0.team == TeamColor.blue.rawValue, Int(($0.chance * 100).rounded())) }
            : m.bluePicks.map { ($0, true, nil) } + m.redPicks.map { ($0, false, nil) }
        let w = s.width / CGFloat(max(1, list.count))
        for (i, e) in list.enumerated() {
            let left = CGFloat(i) * w - 10
            let first = i == 0, last = i == list.count - 1
            b.head(e.0, first ? left - 30 : left, last ? w + 60 : first ? w + 28 : w - 2, 108, 68, focus: 0.34, seen: last ? w - 10 : nil)
            b.plate(first ? left - 30 : left, last ? w + 60 : first ? w + 28 : w - 2, 176, 24, e.1 ? HudColor.blue : HudColor.red)
            let t = e.2.map { "\($0)%" } ?? BrawlerCatalog.displayName(for: e.0)
            p.text(t, b.at(left + w / 2, 188), 188, 13.5, HudColor.ink, .center, room: w - 10, low: 0.6)
        }
    }

    /// Everything with the same slant.
    fileprivate struct Slanted {
        let p: HudPen
        let bottom: CGFloat
        static let slant = CGFloat(tan(12 * Double.pi / 180))

        init(_ p: HudPen, bottom: CGFloat) { self.p = p; self.bottom = bottom }

        func at(_ x: CGFloat, _ y: CGFloat) -> CGFloat { x + (bottom - y) * Self.slant }
        func shape(_ x: CGFloat, _ w: CGFloat, _ y: CGFloat, _ h: CGFloat) -> HudPath {
            .poly([CGPoint(x: at(x, y), y: y), CGPoint(x: at(x + w, y), y: y), CGPoint(x: at(x + w, y + h), y: y + h), CGPoint(x: at(x, y + h), y: y + h)], closed: true)
        }
        func plate(_ x: CGFloat, _ w: CGFloat, _ y: CGFloat, _ h: CGFloat, _ color: UInt32) {
            if w > 0 { p.c.fill(shape(x, w, y, h), color) }
        }
        /// `seen` = width of the picture inside the plate: plates at the right edge run out of the window.
        func head(_ key: String, _ x: CGFloat, _ w: CGFloat, _ y: CGFloat, _ h: CGFloat, focus: CGFloat, seen: CGFloat? = nil) {
            p.c.save()
            p.c.clip(shape(x, w, y, h))
            p.picture(key, CGRect(at(x, y + h), y, at(x + (seen ?? w), y), y + h), focus: focus, bare: true)
            p.c.restore()
        }
    }
}
