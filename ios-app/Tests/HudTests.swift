import Foundation

/// Every look in every state of a draft. Checks that nothing leaves the window; with SLES_HUD=<folder> it also writes the pictures as SVG.
func runHudTests() {
    let env = ProcessInfo.processInfo.environment
    FigureCatalog.testData = FileManager.default.contents(atPath: (env["SLES_RESOURCES"] ?? "Resources") + "/figuren.json")
    let folder = env["SLES_HUD"]
    var pictures: [String: String] = [:], tints: [String: UInt32] = [:]
    if let folder {
        for kind in ["p", "f"] {
            for f in (try? FileManager.default.contentsOfDirectory(atPath: folder + "/" + kind)) ?? [] { pictures[kind + ":" + f.replacingOccurrences(of: ".png", with: "")] = kind + "/" + f }
        }
        let colors = (try? String(contentsOfFile: folder + "/tints.txt", encoding: .utf8)) ?? ""
        for l in colors.split(separator: "\n") { let a = l.split(separator: " "); tints[String(a[0])] = UInt32(a[1], radix: 16) }
    }
    test("figures") {
        expect(FigureCatalog.of("COLT") != nil, true)
        expect(FigureCatalog.of("NOBODY") == nil, true)
    }
    for en in [false, true] {
        for (scene, m, fresh) in HudScenes.all(english: en) {
            for style in OverlayStyle.allCases where style != .classic {
                for variant in 0..<4 {
                    var look = OverlayLook()
                    look.style = style
                    look.figures = variant == 1 || variant == 2
                    look.mix = variant == 2
                    look.colors = variant == 2 || variant == 3
                    look.names = variant != 3
                    for card in style == .cards ? [0, 1, 2] : [0] {
                        look.card = card
                        let size = HudStyles.size(look, m, fresh: fresh)
                        let canvas = SVGCanvas(pictures: pictures, tints: tints)
                        HudStyles(canvas, look, m, fresh: fresh).draw()
                        let name = "\(style.rawValue)\(style == .cards ? "\(card)" : "")-\(scene)-\(variant)-\(en ? "en" : "de")"
                        test("window \(name)") {
                            for t in canvas.texts where t.minX < -0.5 || t.maxX > size.width + 0.5 { expect("\(t)", "inside \(size)") }
                        }
                        if let folder { try? canvas.document(size).write(toFile: "\(folder)/\(name).svg", atomically: true, encoding: .utf8) }
                    }
                }
            }
        }
    }
    for en in [false, true] {
        let canvas = SVGCanvas()
        HudStyles.drawSlim(canvas, HudModel.from(HudScenes.payload("done", english: en), english: en, expectedElo: 12))
        test("strip") { for (a, b) in zip(canvas.texts, canvas.texts.dropFirst()) { expect(a.intersects(b), false, "\(a) \(b)") } }
        if let folder { try? canvas.document(HudStyles.slimSize).write(toFile: "\(folder)/slim-\(en ? "en" : "de").svg", atomically: true, encoding: .utf8) }
    }
    test("model") {
        let bans = HudScenes.payload("ban", english: false), pick = HudScenes.payload("pick", english: false)
        expect(HudModel.from(bans, english: false, expectedElo: nil).mode, .ban)
        let m = HudModel.from(pick, english: false, expectedElo: nil)
        expect(m.mode, .pick)
        expect(m.top.gain, "+4,2")
        expect(m.moves.count, 3)
        expect(m.moves[2].color, HudColor.red, "from 3 points behind it is red")
        expect(HudModel.from(HudScenes.payload("wait", english: false), english: false, expectedElo: nil).mode, .wait)
        let done = HudModel.from(HudScenes.payload("done", english: false), english: false, expectedElo: 12)
        expect(done.mode, .done)
        expect(done.expected, "Erwartet +12")
        expect(done.outcomes.reduce(0, +) >= 98, true)
        var old = SlengineSettings()
        old.overlay.style = .cards
        let data = try! JSONEncoder().encode(old)
        expect(try! JSONDecoder().decode(SlengineSettings.self, from: data).overlay.style, .cards)
        expect(try! JSONDecoder().decode(SlengineSettings.self, from: Data("{\"language\":\"en\"}".utf8)).overlay, OverlayLook())
    }
}
