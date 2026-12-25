import Foundation
#if canImport(CoreGraphics)
import CoreGraphics
#endif

/// Cards: the better a suggestion, the bigger its card. Which of the three views is shown is chosen in the app.
extension HudStyles {
    func cards(_ s: CGSize) {
        let m = raw
        if m.mode == .wait {
            p.glyph(HudGlyph.scan, 130, 74, 38, m.calculating ? HudColor.green : HudColor.muted)
            p.text(m.title, 130, 118, 16, m.calculating ? HudColor.green : HudColor.white, .center, room: 236)
            if !m.sub.isEmpty { p.lines(m.sub, 130, 146, 12, room: 236, HudColor.muted, limit: 2, align: .center) }
            return
        }
        switch (look.card, m.mode) {
        case (2, _): duels(m)
        case (0, .done): result(m)
        case (_, .done): course(m, CGRect(14, 40, 246, 176))
        case (1, .pick): tree(m)
        default: hand(m)
        }
        if let h = fresh {
            // Slides in from below, over the feet of the cards.
            let r = CGRect(5, 144, 255, 195).offsetBy(dx: 0, dy: (1 - enter) * 60)
            p.box(r.insetBy(dx: -5, dy: -5), 16, HudColor.bg)
            p.box(r, 12, HudColor.el, border: HudColor.line)
            p.message(m, h, r, icon: true)
        }
    }

    private func hand(_ m: HudModel) {
        let ban = m.mode == .ban
        // The more a suggestion loses, the smaller its card.
        func value(_ v: HudMove) -> Double { Double(v.gain.dropFirst().replacingOccurrences(of: ",", with: ".")) ?? 0 }
        let xs: [CGFloat] = [8, 88, 196], most: [CGFloat] = [1, 0.9, 0.56], least: [CGFloat] = [1, 0.72, 0.5]
        for i in m.moves.indices.prefix(3).reversed() {
            let v = m.moves[i]
            let q = i == 0 ? 1 : ban ? [1, 0.84, 0.54][i] : min(most[i], max(least[i], most[i] - CGFloat(value(v)) * 0.035))
            let w = 108 * q, h = 180 * q
            let x = i == 1 ? max(xs[1], 190 - w) : xs[i]
            card(CGRect(x: x, y: 192 - h, width: w, height: h), v, i, m)
        }
        if ban { p.banned(m, 193, 9, 18, 2.5, rows: true); return }
        p.tag(m, 12, 16)
        if let hover = m.hover, let g = m.hoverGrade {
            p.grade(g, 246, 24, 14)
            p.text(hover.gain, 236, 24, 17, hover.color, .right)
            if look.names { p.text(hover.name, 252, 44, 11.5, HudColor.white, .right, room: 60) }
        } else if let v = m.top.chance {
            p.percent("chance", v, 252, 24, 26, m.enemy ? HudColor.red : HudColor.green, .right)
            p.text(m.tx("statt", "from") + " \(m.blue)", 252, 45, 11.5, HudColor.muted, .right, room: 60, heavy: false)
        }
    }

    private func card(_ r: CGRect, _ v: HudMove, _ rank: Int, _ m: HudModel) {
        let ban = m.mode == .ban
        let first = rank == 0
        let foot: CGFloat = first ? 36 : r.height * 0.2
        let ground = first ? (ban ? m.tagColor : HudColor.white) : HudColor.el
        let c = p.c
        c.save()
        if rank == 1 { c.rotate(4, around: CGPoint(x: r.midX, y: r.maxY)) }
        p.box(r.insetBy(dx: -2, dy: -2), 13, HudColor.bg)
        c.save()
        c.clip(.round(r, 12))
        p.rect(r, ground)
        let ph = (r.height - foot) / CGFloat(v.keys.count)
        for (j, k) in v.keys.enumerated() {
            let last = j == v.keys.count - 1
            let f = CGRect(r.minX, r.minY + CGFloat(j) * ph, r.maxX, r.minY + CGFloat(j + 1) * ph - (last ? 0 : 1.5))
            let key = BrawlerCatalog.canonicalKey(k)
            c.save()
            c.clip(.round(f, 0))
            if look.figures, c.has(.figure(key)), let size = FigureCatalog.of(key) {
                p.rect(f, look.mix || look.colors ? c.tint(key) : HudColor.el)
                // As large as the card allows, the feet may be cut in a card for two.
                let z = v.keys.count > 1 ? f.width * 1.1 / size.width : min((f.height - 8) / size.height, f.width * 1.25 / size.width)
                let top = v.keys.count > 1 ? f.minY + 5 : f.maxY - size.height * z
                c.draw(.figure(key), in: CGRect(x: f.midX - size.width * z / 2, y: top, width: size.width * z, height: size.height * z), alpha: 1)
            } else {
                p.picture(k, f, focus: 0.32)
            }
            c.restore()
            if look.names, first {
                let nw = min(c.width(v.names[j], 12, heavy: true), r.width - 14) + 12
                c.save()
                c.clip(.round(f, 0))
                p.box(CGRect(f.minX - 8, f.maxY - 18, f.minX + nw, f.maxY + 8), 7, HudColor.bg)
                c.restore()
                p.text(v.names[j], f.minX + 5, f.maxY - 8.5, 12, HudColor.white, room: r.width - 14)
            }
        }
        c.restore()
        let fy = r.maxY - foot / 2
        let ink = first ? HudColor.ink : HudColor.white
        if ban {
            let t = first ? m.tag : look.names ? v.name : "\(rank + 1)"
            p.text(t, rank == 1 ? r.midX + 9 : r.midX, fy, first ? 18 : 13, ink, .center, room: r.width - (rank == 1 ? 26 : 8), low: first ? 0.72 : 0.6)
        } else if first, let reply = v.reply {
            p.text(v.gain, r.minX + 31, fy, 25, ink, .center, room: 56)
            p.glyph("M4 12H19M13 6L19 12L13 18", r.minX + 67, fy, 13, ink)
            p.round(reply, r.maxX - 19, fy, 28, m.enemy ? HudColor.blue : HudColor.red)
        } else {
            let size: CGFloat = first ? 25 : rank == 1 ? 20 : 14
            let w = min(c.width(v.gain, size, heavy: true), r.width - 10)
            p.text(v.gain, rank == 1 ? r.maxX - 8 - w / 2 : r.midX, fy, size, ink, .center, room: r.width - 10)
        }
        c.restore()
    }

    /// Suggestion, reply of the other team, chance; thicker = better.
    private func tree(_ m: HudModel) {
        let n = min(3, m.moves.count)
        let ys: [CGFloat] = n == 3 ? [40, 104, 158] : n == 2 ? [60, 135] : [96]
        let y0 = ys[n == 3 ? 1 : 0] + (n == 2 ? 37 : 0)
        let own = m.enemy ? HudColor.red : HudColor.blue, foe = m.enemy ? HudColor.blue : HudColor.red
        let duo = m.top.partner != nil
        let sizes: [CGFloat] = duo ? [48, 38, 32] : [58, 46, 38]
        func line(_ a: CGPoint, _ b: CGPoint, _ color: UInt32, _ w: CGFloat) { p.c.stroke(.poly([a, b], closed: false), color, w, dash: [], round: false) }
        for i in (0..<n).reversed() {
            let v = m.moves[i], y = ys[i], g = sizes[i], d: CGFloat = [7, 4.5, 2][i]
            let end = 60 + g + CGFloat(v.keys.count - 1) * (g - 6)
            p.c.stroke(.curve(CGPoint(x: 44, y: y0), CGPoint(x: 62, y: y0), CGPoint(x: 46, y: y), CGPoint(x: 72, y: y)), own, d, dash: [], round: false)
            line(CGPoint(x: end - 2, y: y), CGPoint(x: 160, y: y), v.reply == nil ? HudColor.white : foe, d)
            line(CGPoint(x: 160, y: y), CGPoint(x: [188, 197, 205][i], y: y), HudColor.white, d)
            for (j, k) in v.keys.enumerated() { p.icon(k, CGRect(x: 60 + CGFloat(j) * (g - 6), y: y - g / 2, width: g, height: g), radius: 9, ring: own) }
            if let r = v.reply { p.round(r, 160, y, [36, 30, 26][i], foe) }
            let chance = v.chance ?? m.blue
            p.text("\(i == 0 ? Int(p.roll("chance", Double(chance)).rounded()) : chance)%", 254, y, [25, 21, 18][i], i == 0 ? (m.enemy ? HudColor.red : HudColor.green) : HudColor.white, .right)
        }
        let now = CGRect(6, y0 - 19, 48, y0 + 19)
        p.box(now, 10, HudColor.el, border: HudColor.line)
        p.percent("blue", m.blue, now.midX, y0, 15, HudColor.white, .center)
        p.text(m.title, 10, 188, 12, m.tagColor, room: 150)
    }

    /// Every pick against every pick: the arrow points at the one who loses. Open places show the suggestion, pale.
    private func duels(_ m: HudModel) {
        let xs: [CGFloat] = [96, 160, 224], ys: [CGFloat] = [76, 122, 168]
        p.percent("chance", m.moves.first?.chance ?? m.blue, 8, 28, 24, m.enemy ? HudColor.red : m.mode == .done ? HudColor.blue : HudColor.green)
        for y: CGFloat in [53.5, 99.5, 145.5] { p.ruler(y, 8, 254) }
        for x: CGFloat in [64, 128, 192] { p.rule(x, 53, 192) }
        let planned = m.mode == .pick ? m.top.keys : []
        func slot(_ list: [String], _ active: Bool, _ i: Int, _ cx: CGFloat, _ cy: CGFloat, _ color: UInt32) {
            let r = CGRect.square(cx, cy, 40)
            if i < list.count { p.icon(list[i], r, radius: 9, ring: color); return }
            let next = i - list.count
            if active, next < planned.count { p.icon(planned[next], r, radius: 9, alpha: 0.5) } else { p.box(r, 9, HudColor.el) }
            p.c.stroke(.round(r, 9), active && next < planned.count ? color : HudColor.line, 1.6, dash: [4, 3], round: false)
        }
        for i in 0..<3 {
            slot(m.bluePicks, !m.enemy, i, 36, ys[i], HudColor.blue)
            slot(m.redPicks, m.enemy, i, xs[i], 28, HudColor.red)
        }
        let most = max(3, m.duels.map { abs($0.points) }.max() ?? 3)
        func same(_ a: String, _ b: String) -> Bool { BrawlerCatalog.canonicalKey(a) == BrawlerCatalog.canonicalKey(b) }
        for (i, own) in m.bluePicks.prefix(3).enumerated() {
            for (j, foe) in m.redPicks.prefix(3).enumerated() {
                guard let v = m.duels.first(where: { same($0.own, own) && same($0.enemy, foe) })?.points else { continue }
                let q = CGFloat((abs(v) / most).squareRoot())
                let x = xs[j], y = ys[i], a = 12 + 7 * q, w = 15 + 11 * q
                let even = abs(v) < 0.05
                func pt(_ dx: CGFloat, _ dy: CGFloat) -> CGPoint { CGPoint(x: x + dx, y: y + dy) }
                if even { p.box(CGRect(x - w, y - a, x + w, y + a), 4, HudColor.el) } else if v > 0 {
                    p.c.fill(.poly([pt(-w, a), pt(-w, -a + 8), pt(0, -a - 1), pt(w, -a + 8), pt(w, a)], closed: true), HudColor.blue)
                } else {
                    p.c.fill(.poly([pt(w, -a), pt(-w + 8, -a), pt(-w - 1, 0), pt(-w + 8, a), pt(w, a)], closed: true), HudColor.red)
                }
                p.text(String(SlengineAnalytics.formatPoints(abs(v) / 100, english: m.english).dropFirst()), x + (v < 0 ? 3 : 0), y + (v > 0 ? 2.5 : 0), 11 + 3 * q, even ? HudColor.white : HudColor.ink, .center)
            }
        }
    }

    private func result(_ m: HudModel) {
        let v = p.roll("blue", Double(m.blue))
        p.text("\(Int(v.rounded()))%", 14, 36, 42, HudColor.blue)
        p.text("\(100 - Int(v.rounded()))%", 247, 36, 42, HudColor.red, .right)
        p.text(m.title, 14, 73, 17, HudColor.white, room: 140)
        if let e = m.expected { p.text(e, 247, 73, 12, HudColor.muted, .right, room: 88, heavy: false) }
        let most = max(1, m.outcomes.max() ?? 1)
        for (i, o) in m.outcomes.enumerated() {
            let y = 100 + CGFloat(i) * 24
            let w = max(4, 156 * CGFloat(p.roll("outcome\(i)", Double(o))) / CGFloat(most))
            p.text(Bo3SetDistribution.labels[i], 14, y, 13, HudColor.white)
            p.box(CGRect(x: 42, y: y - 8, width: w, height: 16), 3, HudPen.outcomeColors[i])
            p.text("\(o)%", 50 + w, y, 13, HudColor.white)
        }
    }

    private func course(_ m: HudModel, _ r: CGRect) {
        p.text(m.tx("Chance auf dieser Map", "Chance on this map"), 14, 20, 13, HudColor.white, room: 232)
        guard !m.course.isEmpty else { return }
        let bottom = r.maxY - 6
        steps(m, CGRect(r.minX, r.minY + 22, r.maxX, bottom - 26))
        for (i, h) in m.course.enumerated() { p.icon(h.key, .square(r.minX + (CGFloat(i) + 0.5) * r.width / CGFloat(m.course.count), bottom + 4, 26)) }
    }

    /// Chance of Blue after every pick as steps in the colour of the team that picked.
    func steps(_ m: HudModel, _ r: CGRect) {
        let values = m.course.map { Int(($0.chance * 100).rounded()) }
        let low = min(50, values.min() ?? 50), span = max(12, max(50, values.max() ?? 50) - low)
        let dx = r.width / CGFloat(max(1, values.count))
        func y(_ v: Int) -> CGFloat { r.maxY - r.height * CGFloat(v - low) / CGFloat(span) }
        p.c.stroke(.poly([CGPoint(x: r.minX, y: y(50)), CGPoint(x: r.maxX, y: y(50))], closed: false), HudColor.line, 1, dash: [3, 3], round: false)
        var last = 50
        for (i, v) in values.enumerated() {
            let x = r.minX + CGFloat(i) * dx
            let color = m.course[i].team == TeamColor.blue.rawValue ? HudColor.blue : HudColor.red
            p.c.stroke(.poly([CGPoint(x: x, y: y(last)), CGPoint(x: x, y: y(v)), CGPoint(x: x + dx, y: y(v))], closed: false), color, 3, dash: [], round: true)
            p.text("\(v)", x + dx / 2, y(v) + (v < last ? 11 : -11), 12, HudColor.white, .center)
            last = v
        }
    }
}
