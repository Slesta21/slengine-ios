#if targetEnvironment(simulator)
import CoreImage
import CoreMedia
import ReplayKit
import SwiftUI
import UIKit

/// Pictures of the real screens from real server answers, for checking the look without a device.
/// Only in simulator builds: `SLES_DEMO` = folder with the answers, `SLES_SHOTS` = folder for the PNG files.
@MainActor
enum DemoShots {
    static var isActive: Bool { ProcessInfo.processInfo.environment["SLES_DEMO"] != nil }

    private static let env = ProcessInfo.processInfo.environment
    private static let blue = ["MANDY", "MAX", "VINCE"]
    private static let red = ["NAJIA", "BERRY", "BROCK"]
    private static let bans = ["MORTIS", "CROW", "EDGAR", "GRAY", "PIPER"]

    private static func entry(_ k: String, _ t: TeamColor, _ rank: Int, _ g: PickGrade, _ delta: Double, _ better: String?, _ loss: Double, _ after: Double) -> PickHistoryEntry {
        PickHistoryEntry(brawlerKey: k, team: t, rank: rank, loss: loss, gap: 0, deltaFromBefore: delta / 100, blueChanceAfter: after, bestAlternativeKey: better, grade: g)
    }

    private static let history = [
        entry("MANDY", .blue, 1, .brill, 2.1, nil, 0, 0.521),
        entry("NAJIA", .red, 14, .fehl, -9.6, "THUNDERFROGS", 0.096, 0.571),
        entry("BERRY", .red, 6, .ok, 1.9, nil, 0.02, 0.552),
        entry("MAX", .blue, 9, .komf, 0.9, "EDGAR", 0.05, 0.561),
        entry("VINCE", .blue, 1, .best, 6.1, nil, 0.001, 0.62),
        entry("BROCK", .red, 8, .ung, -4.4, "LOU", 0.06, 0.664)
    ]

    private static func model(_ a: Int, _ b: Int, bans n: Int = 5, file: String?, english: Bool = false) -> SlengineViewModel {
        let vm = SlengineViewModel()
        vm.settings = SlengineSettings()
        vm.settings.english = english
        vm.accountService.setDemo(account: nil, estimate: nil)
        if let map = MapCatalog.shared.map(forKey: "BELLESROCK") { vm.selectedMap = map }
        vm.phase = a + b == 0 && n > 0 ? .ban : .pick
        vm.blueSlots = (0..<3).map { $0 < a ? blue[$0] : nil }
        vm.redSlots = (0..<3).map { $0 < b ? red[$0] : nil }
        vm.banSlots = (0..<6).map { $0 < n ? bans[$0] : nil }
        vm.myBlueSlot = 2
        let order = vm.currentSnapshot.pickOrder
        var left: [TeamColor: Int] = [.blue: a, .red: b]
        vm.pickHistory = zip(history, order).compactMap { h, _ in
            guard let n = left[h.team], n > 0 else { return nil }
            left[h.team] = n - 1
            return h
        }
        if let file, let dir = env["SLES_DEMO"],
           let data = FileManager.default.contents(atPath: "\(dir)/\(file).json"),
           let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any] {
            vm.evaluation = SlengineAPIClient.shared.parse(json: json, draft: vm.currentSnapshot, settings: vm.settings)
        }
        return vm
    }

    private static let account = ConnectedAccount(
        tag: "TEST", name: "Testspieler", trophies: 61234, rankedElo: 9400, rankedRank: nil,
        brawlerPowers: ["MANDY": 11, "MAX": 11], updatedAt: 1_766_480_000
    )

    static func run() async {
        for k in blue + red + bans + ["THUNDERFROGS", "LOU"] { BrawlerPortraitCache.shared.prefetch(keys: [k]) }
        BrawlerPortraitCache.shared.prefetchFigures(keys: blue + red + HudScenes.keys)
        BrawlerPortraitCache.shared.prefetchAllBrawlers()
        BrawlerPortraitCache.shared.prefetchAllMaps()
        await SlengineAPIClient.shared.loadBanPlansIfNeeded()
        try? await Task.sleep(nanoseconds: 9_000_000_000)

        let phone = CGSize(width: 393, height: 2300)
        let pad = CGSize(width: 1180, height: 1700)
        await screen("start", model(0, 0, bans: 0, file: nil), phone)
        await screen("ban", model(0, 0, bans: 3, file: "ban"), phone)
        await screen("duo", model(1, 2, file: "duo"), phone)

        let live = model(2, 2, file: "pick")
        live.isSlengineBroadcastActive = true
        live.liveBridgeStatus = "Liest den Draft"
        live.accountService.setDemo(account: account, estimate: nil)
        await screen("live", live, phone)
        await screen("pick-schmal", model(2, 2, file: "pick"), CGSize(width: 320, height: 2300))
        await screen("gegner-en", model(3, 2, file: "p6", english: true), phone)
        for code in ["es", "pl", "ja", "ar"] {
            let vm = model(3, 2, file: "p6", english: true)
            vm.settings.setLanguage(code)
            await screen("sprache-\(code)", vm, phone)
        }
        SlesLang.current = "de"

        let end = model(3, 3, file: "ende")
        let elo = RankedEloEstimate(e20: 48, e21: 31, e12: -22, e02: -41, ourAvgElo: 9400, enemyAvgElo: 9300, isFromLobby: true, setScore: nil, actualDelta: nil)
        end.accountService.setDemo(account: account, estimate: elo)
        await screen("fertig", end, phone)
        live.pipController.isCompactMode = true
        await screen("live-kompakt", live, phone)
        await screen("ipad-pick", model(2, 2, file: "pick"), pad)
        await screen("ipad-fertig", end, pad)
        await screen("ipad-start", model(0, 0, bans: 0, file: nil), pad)

        let sheet = CGSize(width: 393, height: 1100)
        let vm = model(2, 2, file: "pick")
        if let e = end.evaluation {
            vm.archiveStore.recordCompletedDraft(snapshot: end.currentSnapshot, evaluation: e, history: history, eloSummary: elo.compactSummary)
        }
        let page = CGSize(width: 393, height: 1500)
        await screen("seite-verlauf", vm, page, tab: .history)
        vm.archiveStore.clearHistory()
        await screen("seite-verlauf-leer", model(0, 0, bans: 0, file: nil, english: true), page, tab: .history)
        await screen("seite-ich", vm, page, tab: .me)
        await screen("seite-ich-an", end, page, tab: .me)
        await screen("seite-einstellungen", vm, page, tab: .settings)
        await page2("seite-einstellungen-auf", SettingsPage(accountService: vm.accountService, wifiRelay: vm.wifiRelay, unfolded: true) { _ in }, vm, CGSize(width: 393, height: 2400))
        for (i, style) in [OverlayStyle.classic, .cards, .island].enumerated() {
            let o = model(0, 0, bans: 0, file: nil, english: i == 2)
            o.settings.overlay.style = style
            await page2("seite-overlay-\(i)", OverlayPage(pipController: o.pipController, screenshotWatcher: o.screenshotWatcher, part: i), o, page)
        }
        let waiting = model(0, 0, bans: 0, file: nil)
        waiting.isSlengineBroadcastActive = true
        await screen("live-warten", waiting, page)
        await shot("hinweis", OwnRiskNotice {}, CGSize(width: 393, height: 852))
        await shot("hinweis-en", OwnRiskNotice {}.environment(\.slesEnglish, true), CGSize(width: 320, height: 640))
        await shot("blatt-map", MapPickerSheet(maps: vm.availableMaps, selectedMapKey: "BELLESROCK") { _ in }, sheet)
        await shot("blatt-brawler", BrawlerPickerSheet(target: .bluePick(1), currentKey: nil, usedKeys: ["MANDY"], archiveStore: vm.archiveStore, brawlerPowers: [:], onToggleComfort: { _ in }) { _ in }, sheet)
        await windows()
        await recognition()
        FileManager.default.createFile(atPath: "\(env["SLES_SHOTS"] ?? "/tmp")/fertig.txt", contents: Data("ok".utf8))
    }

    /// Every look of the floating window, once drawn alone and once through the real window with its message.
    private static func windows() async {
        let folder = env["SLES_SHOTS"] ?? "/tmp"
        BrawlerPortraitCache.shared.prefetch(keys: HudScenes.keys)
        BrawlerPortraitCache.shared.prefetchFigures(keys: HudScenes.keys)
        try? await Task.sleep(nanoseconds: 6_000_000_000)
        for english in [false, true] {
            try? HudPicture.strip(english: english).pngData()?.write(to: URL(fileURLWithPath: "\(folder)/streifen-\(english ? "en" : "de").png"))
        }
        for style in OverlayStyle.allCases {
            for (scene, kind) in [("ban", 0), ("pick", 0), ("duo", 1), ("rated", 0), ("pick", 2), ("done", 0)] {
                var look = OverlayLook()
                look.style = style
                look.figures = kind > 0
                look.mix = kind == 2
                look.colors = kind == 2
                try? HudPicture.image(look, scene: scene, english: kind == 1).pngData()?.write(to: URL(fileURLWithPath: "\(folder)/fenster-\(style.rawValue)-\(scene)-\(kind).png"))
            }
        }
    }

    /// Small cutouts as they are; `PixelBufferExtractor` only takes whole screens.
    private static func rgba(_ cg: CGImage) -> [UInt8]? {
        var px = [UInt8](repeating: 0, count: cg.width * cg.height * 4)
        let drawn = px.withUnsafeMutableBytes { raw -> Bool in
            guard let c = CGContext(data: raw.baseAddress, width: cg.width, height: cg.height, bitsPerComponent: 8, bytesPerRow: cg.width * 4,
                                    space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue) else { return false }
            c.draw(cg, in: CGRect(x: 0, y: 0, width: cg.width, height: cg.height))
            return true
        }
        return drawn ? px : nil
    }

    /// The same real screenshots Android and the website are tested with (`screens/soll.json`).
    /// A wrong name is an error, an unread slot only counts as missing ("?" = not checked).
    private static func recognition() async {
        guard let dir = env["SLES_SCREENS"],
              let data = FileManager.default.contents(atPath: "\(dir)/soll.json"),
              let all = try? JSONSerialization.jsonObject(with: data) as? [String: [String: Any]] else { return }
        var out: [String] = []
        for (file, want) in all.sorted(by: { $0.key < $1.key }) {
            guard let cg = UIImage(contentsOfFile: "\(dir)/\(file)")?.cgImage else { out.append("FEHLT \(file)"); continue }
            let extractor = PixelBufferExtractor()
            guard let ex = extractor.extractRGBA(from: cg) else { out.append("FALSCH \(file) kein Bild"); continue }
            let r = DraftFrameAnalyzer(matcher: .shared).analyze(frame: ex.buffer, forceRescanRect: true)
            var map = r.namedMapResult?.map.key
            if map == nil, let rect = r.mapHeaderNormalizedRect, let crop = extractor.cropMapHeader(from: ex.fullImage, normalizedTopLeftRect: rect) {
                map = MapOCRRecognizer().recognizeMap(in: crop, modeColorHint: r.modeColorHint)?.map.key
            }
            var wrong: [String] = []
            var missing: [String] = []
            func check(_ name: String, _ got: String?, _ target: Any?) {
                let t = target as? String
                if t == "?" || got == t { return }
                if got == nil { missing.append(name) } else { wrong.append("\(name)=\(got ?? "") statt \(t ?? "leer")") }
            }
            if !r.isDraftScreen { wrong.append("kein Draft erkannt") }
            check("Phase", r.isDraftScreen ? (r.isBanPhase ? "ban" : (r.isPickPhase ? "pick" : nil)) : nil, want["phase"])
            check("Modus", r.modeColorHint, want["mode"])
            if want["map"] is String { check("Map", map, want["map"]) }
            if want["first"] is String { check("First", r.detectedFirstPick.map { $0 == .blue ? "blue" : "red" }, want["first"]) }
            let picks = want["picks"] as? [Any] ?? []
            let bans = want["bans"] as? [Any] ?? []
            for i in 0..<6 {
                check("Pick\(i + 1)", i < r.picks.count && r.picks[i].isLocked ? r.picks[i].matchedKey : nil, i < picks.count ? picks[i] : nil)
                check("Ban\(i + 1)", i < r.bans.count ? r.bans[i].matchedKey : nil, i < bans.count ? bans[i] : nil)
            }
            out.append("\(wrong.isEmpty ? (missing.isEmpty ? "OK" : "LÜCKE") : "FALSCH") \(file) falsch=\(wrong) offen=\(missing) \(r.diagnosticSummary)")
        }
        // Map names cut out of real drafts in Russian, Ukrainian, Arabic, Korean and Chinese (Android checks all of them).
        let names = ((try? FileManager.default.contentsOfDirectory(atPath: dir)) ?? []).filter { $0.hasPrefix("name-") && $0.contains("-draft") }.sorted()
        if names.count < 10 { out.append("FALSCH nur \(names.count) Map-Namen") }
        for file in names {
            guard let cg = UIImage(contentsOfFile: "\(dir)/\(file)")?.cgImage, let px = rgba(cg) else { out.append("FALSCH \(file) kein Bild"); continue }
            let want = String(file.split(separator: "-")[2])
            let hit = MapNameMatcher.mask(pixels: px, width: cg.width, height: cg.height, x0: 0, x1: Double(cg.width), y0: 0, y1: Double(cg.height))
                .flatMap { MapNameMatcher.shared.match(mask: $0, modeHint: MapCatalog.shared.map(forKey: want)?.modeKey) }
            out.append("\(hit?.key == want && hit?.isClear == true ? "OK" : "FALSCH") \(file) \(hit?.key ?? "nichts") \(hit?.score ?? 0)")
        }
        // The draft slides in: a place found in the middle of that must not stay. (iPhone: "Waiting for Brawl Stars" all draft long)
        for file in ["phone-wide-pick-brawlball-centerstage.jpg", "phone-pick-gemgrab-empty.jpg"] {
            guard let cg = UIImage(contentsOfFile: "\(dir)/\(file)")?.cgImage,
                  let still = PixelBufferExtractor().extractRGBA(from: cg)?.buffer else { out.append("FEHLT \(file)"); continue }
            for shift in [-240, -90, -40, -15, 15, 40] {
                let analyzer = DraftFrameAnalyzer(matcher: .shared)
                for _ in 0..<3 { _ = analyzer.analyze(frame: slid(still, by: shift)) }
                let seen = (0..<3).contains { _ in analyzer.analyze(frame: slid(still, by: 0)).isDraftScreen }
                out.append("\(seen ? "OK" : "FALSCH") \(file) nach \(shift) px")
            }
        }
        // Live pictures of a phone held sideways: tall, turned either way, with a right, wrong or missing note.
        for file in ["phone-wide-pick-brawlball-centerstage.jpg", "phone-pick-gemgrab-empty.jpg"] {
            guard let cg = UIImage(contentsOfFile: "\(dir)/\(file)")?.cgImage else { out.append("FEHLT \(file)"); continue }
            for (way, right) in [(CGImagePropertyOrientation.right, CGImagePropertyOrientation.left), (.left, .right)] {
                for note in [way.rawValue, right.rawValue, nil] {
                    guard let sample = liveSample(cg, turned: way, note: note) else { out.append("FALSCH \(file) keine Probe"); continue }
                    let extractor = PixelBufferExtractor()
                    let analyzer = DraftFrameAnalyzer(matcher: .shared)
                    var seen = 0
                    for n in 1...4 where seen == 0 {
                        guard let ex = extractor.extractRGBA(from: sample, maxWidth: 960) else { continue }
                        let isDraft = analyzer.analyze(frame: ex.buffer).isDraftScreen
                        extractor.report(isDraft: isDraft)
                        if isDraft { seen = n }
                    }
                    // ReplayKit's own note must be right at once
                    let limit = note == way.rawValue ? 1 : 4
                    out.append("\(seen > 0 && seen <= limit ? "OK" : "FALSCH") \(file) quer gedreht=\(way.rawValue) Angabe=\(note.map { "\($0)" } ?? "-") Bild \(seen)")
                }
            }
        }
        try? out.joined(separator: "\n").write(toFile: "\(env["SLES_SHOTS"] ?? "/tmp")/erkennung.txt", atomically: true, encoding: .utf8)
    }

    private static func liveSample(_ cg: CGImage, turned way: CGImagePropertyOrientation, note: UInt32?) -> CMSampleBuffer? {
        var image = CIImage(cgImage: cg).oriented(way)
        image = image.transformed(by: CGAffineTransform(translationX: -image.extent.minX, y: -image.extent.minY))
        var pixels: CVPixelBuffer?
        CVPixelBufferCreate(nil, Int(image.extent.width), Int(image.extent.height), kCVPixelFormatType_32BGRA,
                            [kCVPixelBufferIOSurfacePropertiesKey: [:]] as CFDictionary, &pixels)
        guard let pixels else { return nil }
        CIContext().render(image, to: pixels, bounds: image.extent, colorSpace: CGColorSpace(name: CGColorSpace.sRGB))
        var format: CMVideoFormatDescription?
        CMVideoFormatDescriptionCreateForImageBuffer(allocator: nil, imageBuffer: pixels, formatDescriptionOut: &format)
        guard let format else { return nil }
        var timing = CMSampleTimingInfo(duration: .invalid, presentationTimeStamp: .zero, decodeTimeStamp: .invalid)
        var sample: CMSampleBuffer?
        CMSampleBufferCreateReadyWithImageBuffer(allocator: nil, imageBuffer: pixels, formatDescription: format, sampleTiming: &timing, sampleBufferOut: &sample)
        if let sample, let note {
            CMSetAttachment(sample, key: RPVideoSampleOrientationKey as CFString, value: NSNumber(value: note), attachmentMode: kCMAttachmentMode_ShouldPropagate)
        }
        return sample
    }

    private static func slid(_ source: RGBAFrameBuffer, by dx: Int) -> RGBAFrameBuffer {
        let out = RGBAFrameBuffer()
        out.copy(from: source)
        guard dx != 0 else { return out }
        let w = source.width
        for y in 0..<source.height {
            for x in 0..<w {
                let i = (y * w + x) * 4
                let from = x - dx
                for c in 0..<3 { out.pixels[i + c] = from >= 0 && from < w ? source.pixels[(y * w + from) * 4 + c] : [70, 20, 20][c] }
            }
        }
        return out
    }

    private static func screen(_ name: String, _ vm: SlengineViewModel, _ size: CGSize, tab: AppTab = .draft) async {
        let payload = vm.evaluation.map {
            LiveBridgePayload.from(draft: vm.currentSnapshot, evaluation: $0, history: vm.pickHistory, english: vm.settings.english, eloStakes: vm.accountService.lobbyEloEstimate?.values)
        } ?? LiveBridgePayload.pendingEvaluation(from: vm.currentSnapshot)
        _ = vm.pipController.update(payload: payload)
        await shot(name, ContentView(tab: tab).environmentObject(vm).environment(\.horizontalSizeClass, size.width > 700 ? .regular : .compact), size)
    }

    private static func page2<V: View>(_ name: String, _ view: V, _ vm: SlengineViewModel, _ size: CGSize) async {
        let framed = ScrollView { view.padding(12) }.background(SlesdraftsTheme.background).environmentObject(vm).environment(\.slesEnglish, vm.settings.english)
        await shot(name, framed, size)
    }

    private static func shot<V: View>(_ name: String, _ view: V, _ size: CGSize) async {
        guard let scene = UIApplication.shared.connectedScenes.compactMap({ $0 as? UIWindowScene }).first else { return }
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(origin: .zero, size: size)
        window.overrideUserInterfaceStyle = .dark
        window.rootViewController = UIHostingController(rootView: view.preferredColorScheme(.dark))
        window.isHidden = false
        window.frame = CGRect(origin: .zero, size: size)
        try? await Task.sleep(nanoseconds: 1_600_000_000)
        let format = UIGraphicsImageRendererFormat()
        format.scale = 2
        let image = UIGraphicsImageRenderer(size: size, format: format).image { _ in
            window.drawHierarchy(in: CGRect(origin: .zero, size: size), afterScreenUpdates: true)
        }
        try? image.pngData()?.write(to: URL(fileURLWithPath: "\(env["SLES_SHOTS"] ?? "/tmp")/\(name).png"))
        window.isHidden = true
    }
}
#endif
