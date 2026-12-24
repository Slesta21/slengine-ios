import CoreGraphics
import Foundation

/// Game rectangle detected inside the video/screenshot frame (in frame pixel coordinates).
struct GameRect {
    let x: Double
    let y: Double
    let w: Double
    let h: Double
    let isWidePhone: Bool
    let isExactRedBlock: Bool

    func normalized(frameWidth: Int, frameHeight: Int) -> CGRect {
        let fw = max(1.0, Double(frameWidth))
        let fh = max(1.0, Double(frameHeight))
        return CGRect(x: x / fw, y: y / fh, width: w / fw, height: h / fh)
    }
}

/// Anchor refinement computed from the 3 red opponent boxes (`anker` in `live-kern.js`).
struct DraftAnchor {
    let ax: Double
    let bx: Double
    let ay: Double
    let by: Double
}

struct SlotReading {
    let isEmpty: Bool
    let isLocked: Bool
    let teamColorRatio: Double
    let greenRatio: Double
    let matchedKey: String?
    let matchScore: Float
    let centerVector: [Float]
}

struct BanReading {
    let isEmpty: Bool
    let isLocked: Bool
    let redBadgeRatio: Double
    let matchedKey: String?
    let matchScore: Float
    let centerVector: [Float]
}

struct FrameAnalysisResult {
    let gameRect: GameRect?
    let isDraftScreen: Bool
    let isBanPhase: Bool
    let isPickPhase: Bool
    let picks: [SlotReading]               // 0..2 = Blue (own team), 3..5 = Red (opponent)
    let bans: [BanReading]                 // 0..2 = Blue bans, 3..5 = Red bans
    let detectedFirstPick: TeamColor?      // From banZiffer, pickZiffer, or 1st locked pick
    let detectedTurnTeam: TeamColor?       // Who is currently picking
    let modeColorHint: String?             // From lvModusFarbe on the map header box
    let mapHeaderNormalizedRect: CGRect?   // Top-left 0...1 rect in the full frame for Vision OCR
    var blueNameNormalizedRects: [CGRect] = [] // 3 Blue-row player-name strips for automatic own-slot OCR!
    var mapTextVectors: [[Float]] = []     // 480-dim `schrift()` map-title vectors for instant `bs-live-muster` m/m2 match
    var mapNameMatch: ReferenceMatch?      // Map name read letter by letter (`MapNameMatcher`), nil = uncertain
    var diagnosticSummary: String = ""
    var isTransientFlash: Bool = false   // True during ~1s bright whiteout/transition flashes -> freeze state cleanly!
}

/// Exact Swift port of `quelle/ld/live-kern.js` (Build 658) + `lvModusFarbe` (Build 651).
/// Reference coordinate grid: 2000 × 1397 (iPad 4:3/aspect 0.6985), with automatic iPhone wide-landscape detection.
final class DraftFrameAnalyzer {
    // Reference coordinate constants from live-kern.js
    private static let refW: Double = 2000.0
    private static let refH: Double = 1397.0
    private static let refAspect: Double = 1397.0 / 2000.0
    private static let gridSize: Int = 10

    private static let zeile: [Double] = [130, 344, 557]
    private static let blueBanX: [Double] = [625, 613, 600]
    private static let rotBoxes: [(Double, Double)] = [(71, 246), (276, 464), (492, 667)]
    private static let rotY: (Double, Double) = (849, 1021)
    private static let redBanCenters: [Double] = [156, 370, 583]

    private static let proben: [(Double, Double, String)] = [
        (583, 729, "b"), (600, 300, "b"), (560, 520, "b"),
        (312, 1198, "r"), (104, 1354, "r"), (625, 1302, "r"),
        (400, 1330, "r"), (312, 21, "s"), (150, 21, "s")
    ]

    private static let kanten: [(Double, Double, String)] = [
        (300, 740, "b"), (300, 830, "r"), (600, 740, "b"), (600, 830, "r"),
        (640, 1200, "r"), (760, 1200, "!r"), (640, 600, "b"), (760, 600, "!b"),
        (600, 160, "b"), (600, 95, "!b"), (40, 1200, "r"), (1100, 1100, "!r")
    ]

    /// PiP-proof mode color probe points positioned strictly LEFT of any top-right floating PiP window (`x <= 1235`).
    private static let mapColorPoints: [(Double, Double)] = [
        (820, 40), (885, 108), (925, 30), (1180, 118), (1190, 42), (1235, 65)
    ]

    private static let minRedPanel = 0.45
    private static let minBluePanel = 0.12

    /// Mode color points around the map name (website Build 867), also left of it in case an overlay covers the right.
    private static let mapNameColorPoints: [(Double, Double)] = [
        (1310, 90), (1250, 120), (1180, 118), (1300, 110), (1290, 70), (1220, 122), (918, 66),
        (1000, 67), (1090, 67), (1165, 66), (915, 116), (1000, 118), (1090, 118)
    ]

    /// Exact empty `?` placeholder vector (`PLATZ` from `live-kern.js` line 11) so blue brawlers
    /// (Stu, Squeak, 8-Bit, Lou, Berry) are never falsely skipped as empty slots!
    /// Parsed once from rows of string literals to guarantee instant Swift 5 type-checking.
    private static let platzVector: [Float] = [
        "-0.029,-0.031,0.034,0.022,0.022,0.108,0.022,0.022,0.108,0.022,0.022,0.108,0.022,0.022,0.108,0.017,0.017,0.101,-0.061,-0.065,-0.012,-0.073,-0.077,-0.029,-0.073,-0.077,-0.029,-0.073,-0.077,-0.029",
        "0.018,0.018,0.103,0.022,0.022,0.108,-0.008,-0.009,0.065,-0.003,-0.004,0.072,0.015,0.014,0.098,0.022,0.022,0.108,-0.013,-0.015,0.057,-0.073,-0.077,-0.029,-0.073,-0.077,-0.029,-0.073,-0.077,-0.029",
        "0.022,0.022,0.108,-0.007,-0.008,0.067,-0.073,-0.077,-0.028,-0.073,-0.077,-0.029,-0.046,-0.049,0.011,0.022,0.022,0.108,0.017,0.017,0.101,-0.072,-0.077,-0.028,-0.073,-0.077,-0.029,-0.073,-0.077,-0.029",
        "0.022,0.022,0.108,-0.046,-0.05,0.01,-0.056,-0.06,-0.004,-0.053,-0.057,0,-0.073,-0.077,-0.029,0.001,0,0.078,0.022,0.022,0.108,-0.054,-0.057,-0.001,-0.073,-0.077,-0.029,-0.073,-0.077,-0.029",
        "0.022,0.022,0.108,0.017,0.017,0.101,0.013,0.012,0.095,-0.01,-0.011,0.062,-0.073,-0.077,-0.029,0.002,0.002,0.08,0.022,0.022,0.108,-0.045,-0.048,0.012,-0.073,-0.077,-0.029,-0.073,-0.077,-0.029",
        "0.022,0.022,0.108,0.022,0.022,0.108,-0.036,-0.038,0.025,-0.064,-0.068,-0.017,-0.034,-0.037,0.027,0.022,0.022,0.108,0.022,0.022,0.108,-0.049,-0.052,0.006,-0.073,-0.077,-0.029,-0.073,-0.077,-0.029",
        "0.022,0.022,0.108,0.022,0.022,0.108,-0.017,-0.018,0.053,-0.013,-0.014,0.058,0.022,0.022,0.108,0.022,0.022,0.108,0.022,0.022,0.108,-0.063,-0.066,-0.014,-0.073,-0.077,-0.029,-0.073,-0.077,-0.029",
        "0.022,0.022,0.108,0.022,0.022,0.108,-0.048,-0.052,0.007,-0.035,-0.037,0.026,0.022,0.022,0.108,0.022,0.022,0.108,0.006,0.005,0.085,-0.073,-0.077,-0.029,-0.073,-0.077,-0.029,-0.073,-0.077,-0.029",
        "0.004,0.004,0.083,0.022,0.022,0.108,0.022,0.022,0.108,0.019,0.019,0.104,0.022,0.022,0.108,0.022,0.022,0.108,-0.034,-0.036,0.028,-0.063,-0.066,-0.014,-0.073,-0.077,-0.029,-0.073,-0.077,-0.029",
        "-0.048,-0.052,0.007,0.022,0.022,0.109,0.022,0.022,0.108,0.022,0.022,0.108,0.022,0.022,0.108,0.002,0.001,0.079,-0.041,-0.044,0.016,-0.013,-0.015,0.058,-0.073,-0.077,-0.029,-0.073,-0.077,-0.029"
    ].joined(separator: ",").split(separator: ",").compactMap { Float($0) }

    private let matcher: ReferenceMatcher
    private var cachedNormalizedRect: CGRect?
    private var cachedFrameWidth: Int = 0
    private var cachedFrameHeight: Int = 0
    private var cachedIsWidePhone: Bool = false
    private var cachedProbeCount: Int = 0
    private var consecutiveProbeFailures: Int = 0
    /// Exponential moving average of normal draft screen luma (`~75–110`) to detect sudden relative
    /// brightness surges (+26 luma) the instant the screen starts brightening — long before pure whiteout!
    private var baselineDraftLuma: Double?
    private var flashCooldownFrames: Int = 0
    /// Caps consecutive flash-hold frames (~2.4s max) so a sustained brighter screen
    /// (match started, lobby, brighter display, or Discord light mode) NEVER freezes vision!
    private var consecutiveFlashFrames: Int = 0

    // Per-slot vector match cache (`lvFindenC` from live-ui.js line 2334), versioned by `matcher.catalogVersion`
    // and ONLY storing confirmed non-nil hits so newly downloaded vectors / sharper frames immediately re-match!
    private var slotMatchCache: [String: (version: Int, vector: [Float], key: String, score: Float)] = [:]

    private var banMissCache: [Int: (version: Int, excluded: Set<String>, vector: [Float])] = [:]
    private var lastMapName: (mask: MapNameMatcher.Mask, mode: String?, match: ReferenceMatch?)?

    init(matcher: ReferenceMatcher = .shared) {
        self.matcher = matcher
    }

    func resetCache() {
        cachedNormalizedRect = nil
        cachedFrameWidth = 0
        cachedFrameHeight = 0
        cachedProbeCount = 0
        consecutiveProbeFailures = 0
        baselineDraftLuma = nil
        flashCooldownFrames = 0
        consecutiveFlashFrames = 0
        slotMatchCache.removeAll()
        banMissCache.removeAll()
        lastMapName = nil
    }

    /// Runs the full `suchRect` + `lesen` + `lvRefFinden` + `lvModusFarbe` pipeline on an RGBA8 frame.
    /// Optional `lockedPicksBySlot` & `lockedBanKeys` propagate known draft constraints into `ReferenceMatcher`
    /// so duplicate-brawler collisions never mask Picks 2–6!
    func analyze(
        frame: RGBAFrameBuffer,
        forceRescanRect: Bool = false,
        lockedPicksBySlot: [Int: String] = [:],
        lockedBanKeys: Set<String> = []
    ) -> FrameAnalysisResult {
        let w = frame.width
        let h = frame.height
        guard w >= 120, h >= 80, frame.pixels.count >= w * h * 4 else {
            return Self.emptyResult
        }

        // Detect transient bright screen flashes / whiteouts / sudden brightness surges BEFORE touching caches or matching!
        // When a draft rect is already locked, sample strictly inside the game rect so Light-Mode Discord sidebars never false-trigger.
        let sameResolution = (cachedFrameWidth == w && cachedFrameHeight == h)
        let activeCropRect = sameResolution ? cachedNormalizedRect : nil
        let lumaStats = measureFrameBrightness(frame: frame, normalizedRect: activeCropRect)
        let isAbsoluteBright: Bool
        if activeCropRect != nil {
            isAbsoluteBright = lumaStats.meanLuma > 175.0 || lumaStats.brightWhiteRatio > 0.32
        } else {
            isAbsoluteBright = lumaStats.meanLuma > 210.0 || lumaStats.brightWhiteRatio > 0.58
        }
        let isRelativeSurge = (activeCropRect != nil)
            && (baselineDraftLuma != nil)
            && (lumaStats.meanLuma > 120.0)
            && (lumaStats.meanLuma > baselineDraftLuma! + 38.0)
        if isAbsoluteBright || isRelativeSurge {
            consecutiveFlashFrames += 1
            // A real transient flash lasts <= 2.2s (~14 frames). Beyond that, it's a new screen (match/lobby/brightness slider):
            // release the hold immediately so vision NEVER gets stuck in Flash-Hold!
            if consecutiveFlashFrames <= 14 {
                flashCooldownFrames = 2
                return FrameAnalysisResult(
                    gameRect: nil,
                    isDraftScreen: false,
                    isBanPhase: false,
                    isPickPhase: false,
                    picks: [],
                    bans: [],
                    detectedFirstPick: nil,
                    detectedTurnTeam: nil,
                    modeColorHint: nil,
                    mapHeaderNormalizedRect: nil,
                    diagnosticSummary: "\(w)×\(h) · Flash-Hold (L:\(Int(lumaStats.meanLuma)))",
                    isTransientFlash: true
                )
            } else {
                baselineDraftLuma = nil
                flashCooldownFrames = 0
                consecutiveFlashFrames = 0
            }
        } else {
            consecutiveFlashFrames = 0
        }
        // Hold 1–2 trailing recovery frames while brightness settles back near baseline so fading glare never poisons votes!
        if flashCooldownFrames > 0 {
            flashCooldownFrames -= 1
            if activeCropRect != nil, let base = baselineDraftLuma, lumaStats.meanLuma > base + 14.0 {
                return FrameAnalysisResult(
                    gameRect: nil,
                    isDraftScreen: false,
                    isBanPhase: false,
                    isPickPhase: false,
                    picks: [],
                    bans: [],
                    detectedFirstPick: nil,
                    detectedTurnTeam: nil,
                    modeColorHint: nil,
                    mapHeaderNormalizedRect: nil,
                    diagnosticSummary: "\(w)×\(h) · Flash-Settle (L:\(Int(lumaStats.meanLuma)))",
                    isTransientFlash: true
                )
            }
        }

        // Reuse cached game rect ONLY if it still passes strong probe matching AND isn't a stale sub-rect
        // when a full-screen iPad draft (`vollTab`) is directly visible!
        var gameRect: GameRect?
        var isColorCorrected = false
        if !forceRescanRect && sameResolution, let norm = cachedNormalizedRect {
            // Night Shift / dim / pale screens: restore the game's real colors first, all thresholds rely on them
            isColorCorrected = correctColors(
                frame: frame,
                rect: GameRect(
                    x: Double(norm.origin.x) * Double(w),
                    y: Double(norm.origin.y) * Double(h),
                    w: Double(norm.size.width) * Double(w),
                    h: Double(norm.size.height) * Double(h),
                    isWidePhone: cachedIsWidePhone,
                    isExactRedBlock: false
                )
            )
            // If cached rect is a sub-rect (e.g. from transition/Discord), always test ultra-fast (< 0.01 ms) full-screen `vollTab` first!
            if norm.size.width < 0.96, let fullTab = vollTab(frame: frame) {
                gameRect = fullTab
                cachedNormalizedRect = fullTab.normalized(frameWidth: w, frameHeight: h)
                cachedFrameWidth = w
                cachedFrameHeight = h
                cachedIsWidePhone = fullTab.isWidePhone
                cachedProbeCount = countProbesAndEdges(frame: frame, rect: fullTab)
                consecutiveProbeFailures = 0
            } else {
                let candidate = GameRect(
                    x: Double(norm.origin.x) * Double(w),
                    y: Double(norm.origin.y) * Double(h),
                    w: Double(norm.size.width) * Double(w),
                    h: Double(norm.size.height) * Double(h),
                    isWidePhone: cachedIsWidePhone,
                    isExactRedBlock: false
                )
                let currentProbes = countProbesAndEdges(frame: frame, rect: candidate)
                if currentProbes >= max(8, cachedProbeCount - 3) {
                    consecutiveProbeFailures = 0
                    gameRect = candidate
                } else {
                    consecutiveProbeFailures += 1
                    if consecutiveProbeFailures < 12 {
                        gameRect = candidate
                    }
                }
            }
        }

        if gameRect == nil {
            gameRect = findGameRect(frame: frame)
            if let found = gameRect {
                if !isColorCorrected { isColorCorrected = correctColors(frame: frame, rect: found) }
                cachedNormalizedRect = found.normalized(frameWidth: w, frameHeight: h)
                cachedFrameWidth = w
                cachedFrameHeight = h
                cachedIsWidePhone = found.isWidePhone
                cachedProbeCount = countProbesAndEdges(frame: frame, rect: found)
                consecutiveProbeFailures = 0
            } else {
                cachedNormalizedRect = nil
                cachedFrameWidth = 0
                cachedFrameHeight = 0
                cachedProbeCount = 0
                baselineDraftLuma = nil
            }
        }

        guard let R = gameRect else {
            return Self.emptyResult
        }

        let result = readDraft(
            frame: frame,
            rect: R,
            lockedPicksBySlot: lockedPicksBySlot,
            lockedBanKeys: lockedBanKeys
        )
        // Update running normal-draft luma EMA strictly inside the locked game rect on clean confirmed draft frames!
        if result.isDraftScreen {
            let gameLuma = (activeCropRect != nil)
                ? lumaStats.meanLuma
                : measureFrameBrightness(frame: frame, normalizedRect: cachedNormalizedRect).meanLuma
            if gameLuma < 155.0 {
                if let base = baselineDraftLuma {
                    baselineDraftLuma = base * 0.90 + gameLuma * 0.10
                } else {
                    baselineDraftLuma = gameLuma
                }
            }
        }
        return result
    }

    /// Share of pixels in the ban field that are not plain team color (`f.icon` in live-kern.js)
    private func banIconRatio(
        frame: RGBAFrameBuffer, slot: Int, box: (Double, Double, Double, Double),
        X: (Double) -> Double, Y: (Double) -> Double
    ) -> Double {
        let w = frame.width, h = frame.height
        let top = slot < 3 ? box.1 + 6 : 1028
        let y0 = max(0, Int(Y(top).rounded())), y1 = min(h, Int(Y(box.3 - 6).rounded()))
        let x0 = max(0, Int(X(box.0 + 6).rounded())), x1 = min(w, Int(X(box.2 - 6).rounded()))
        var total = 0, other = 0
        for y in stride(from: y0, to: y1, by: 2) {
            for x in stride(from: x0, to: x1, by: 2) {
                let j = (y * w + x) * 4
                let r = Int(frame.pixels[j]), g = Int(frame.pixels[j + 1]), b = Int(frame.pixels[j + 2])
                total += 1
                let isTeam = slot < 3
                    ? DraftFrameLocator.isBlueRatio(r, g, b) && b > 150
                    : DraftFrameLocator.isRedRatio(r, g, b) && r > 120 && r < 190
                if !isTeam { other += 1 }
            }
        }
        return total > 0 ? Double(other) / Double(total) : 0
    }

    /// The header rarely changes: an unchanged text mask reuses the previous answer (no comparison needed).
    private func readMapName(
        frame: RGBAFrameBuffer, X: (Double) -> Double, Y: (Double) -> Double, modeHint: String?
    ) -> ReferenceMatch? {
        guard let mask = MapNameMatcher.mask(frame: frame, x0: X(908), x1: X(1330), y0: Y(66), y1: Y(114)) else {
            return nil
        }
        if let last = lastMapName, last.mode == modeHint, last.mask.width == mask.width {
            var difference: Float = 0
            for i in 0..<mask.data.count { difference += abs(mask.data[i] - last.mask.data[i]) }
            if difference < Float(mask.data.count) * 0.02 { return last.match }
        }
        let match = MapNameMatcher.shared.match(mask: mask, modeHint: modeHint).map {
            // 0.6 = `DraftStateTracker` wants a second identical read and never switches a running draft
            ReferenceMatch(key: $0.key, score: $0.isClear ? $0.score : 0.6, secondScore: $0.secondScore)
        }
        lastMapName = (mask, modeHint, match)
        return match
    }

    private func correctColors(frame: RGBAFrameBuffer, rect: GameRect) -> Bool {
        guard let transform = DraftFrameLocator.colorTransform(frame: frame, rect: rect) else { return false }
        DraftFrameLocator.apply(transform, to: frame)
        return true
    }

    /// Ultra-fast (< 0.04 ms) 12×8 grid brightness & white-glare meter (scoped to `normalizedRect` when locked).
    private func measureFrameBrightness(frame: RGBAFrameBuffer, normalizedRect: CGRect?) -> (meanLuma: Double, brightWhiteRatio: Double) {
        let w = frame.width
        let h = frame.height
        let px = frame.pixels
        let rx0: Int
        let ry0: Int
        let rw: Int
        let rh: Int
        if let nr = normalizedRect {
            rx0 = max(0, min(w - 1, Int((Double(nr.origin.x) * Double(w)).rounded())))
            ry0 = max(0, min(h - 1, Int((Double(nr.origin.y) * Double(h)).rounded())))
            rw = max(1, min(w - rx0, Int((Double(nr.size.width) * Double(w)).rounded())))
            rh = max(1, min(h - ry0, Int((Double(nr.size.height) * Double(h)).rounded())))
        } else {
            rx0 = 0
            ry0 = 0
            rw = w
            rh = h
        }
        let cols = 12
        let rows = 8
        var lumaSum = 0.0
        var brightCount = 0
        var total = 0
        for r in 0..<rows {
            let y = min(h - 1, ry0 + (r * rh + rh / 2) / rows)
            let rowBase = y * w
            for c in 0..<cols {
                let x = min(w - 1, rx0 + (c * rw + rw / 2) / cols)
                let i = (rowBase + x) * 4
                let rv = Int(px[i])
                let gv = Int(px[i + 1])
                let bv = Int(px[i + 2])
                lumaSum += Double(rv) * 0.299 + Double(gv) * 0.587 + Double(bv) * 0.114
                if min(rv, min(gv, bv)) > 195 {
                    brightCount += 1
                }
                total += 1
            }
        }
        guard total > 0 else { return (0, 0) }
        return (lumaSum / Double(total), Double(brightCount) / Double(total))
    }

    private static let emptyResult = FrameAnalysisResult(
        gameRect: nil,
        isDraftScreen: false,
        isBanPhase: false,
        isPickPhase: false,
        picks: [],
        bans: [],
        detectedFirstPick: nil,
        detectedTurnTeam: nil,
        modeColorHint: nil,
        mapHeaderNormalizedRect: nil
    )

    // MARK: - ROI Coordinate Helpers (`rect` in live-kern.js)

    private static func pickRect(_ index: Int) -> (Double, Double, Double, Double) {
        if index < 3 {
            let t = zeile[index]
            return (16, t + 26, 224, t + 193)
        }
        let q = rotBoxes[index - 3]
        return (q.0 + 6, rotY.0 + 4, q.1 - 6, rotY.1 - 22)
    }

    private static func banRect(_ index: Int) -> (Double, Double, Double, Double) {
        if index < 3 {
            let t = zeile[index]
            let bx = blueBanX[index]
            return (bx, t + 42, bx + 120, t + 135)
        }
        let c = redBanCenters[index - 3]
        return (c - 55, 995, c + 55, 1100)
    }

    // MARK: - Pixel Classifiers (`live-kern.js`)

    @inline(__always)
    private static func bgRot(_ px: [UInt8], _ idx: Int) -> Bool {
        let r = Int(px[idx])
        let g = Int(px[idx + 1])
        let b = Int(px[idx + 2])
        // Tolerates H.264/VP8 chroma quantization on Discord streams while rejecting UI grays/oranges
        return r > 118 && r < 205 && g < 52 && b < 48 && r > g + 72 && r > b + 72
    }

    /// True if pixels in column `x` from row `from` for `span` rows are ≥ 75 % bg red.
    /// Samples outside the frame don't count; fewer than 3 visible samples = true.
    private static func mostlyBackground(_ px: [UInt8], w: Int, h: Int, x: Int, from: Int, span: Int) -> Bool {
        guard x >= 0 && x < w else { return true }
        var seen = 0, bg = 0
        var y = from
        while y < from + span {
            if y >= 0 && y < h {
                seen += 1
                if bgRot(px, (y * w + x) * 4) { bg += 1 }
            }
            y += 1
        }
        return seen < 3 || Double(bg) >= Double(seen) * 0.75
    }

    @inline(__always)
    private static func teamBlau(_ r: Double, _ g: Double, _ b: Double) -> Bool {
        b > 152 && b > r + 70 && b > g + 50
    }

    @inline(__always)
    private static func teamRot(_ r: Double, _ g: Double, _ b: Double) -> Bool {
        r > 100 && r > g + 55 && r > b + 55 && g < 110
    }

    @inline(__always)
    private static func obenRot(_ px: [UInt8], w: Int, x: Int, y: Int) -> Bool {
        let i = (y * w + x) * 4
        return px[i] > 72 && px[i] < 190 && px[i + 1] < 52 && px[i + 2] < 52
    }

    @inline(__always)
    private static func klasse(_ px: [UInt8], w: Int, x: Int, y: Int) -> String {
        let i = (y * w + x) * 4
        let r = Int(px[i])
        let g = Int(px[i + 1])
        let b = Int(px[i + 2])
        if b > r + 75 && b > 145 { return "b" }
        if r > b + 45 && r > 110 && g < 108 { return "r" }
        if max(r, max(g, b)) < 62 { return "s" }
        return ""
    }

    @inline(__always)
    private static func probeMatches(_ px: [UInt8], w: Int, x: Int, y: Int, expected: String) -> Bool {
        if expected.hasPrefix("!") {
            let target = String(expected.dropFirst())
            return klasse(px, w: w, x: x, y: y) != target
        }
        let kl = klasse(px, w: w, x: x, y: y)
        return kl == expected || (expected == "s" && obenRot(px, w: w, x: x, y: y))
    }

    // MARK: - Auto Game Rect Search (`suchRect` in live-kern.js)

    private func findGameRect(frame: RGBAFrameBuffer) -> GameRect? {
        // 0) Device-independent search (any screen shape, any colors) – website Build 867
        if let free = DraftFrameLocator.findGameRect(frame: frame) {
            return free
        }
        // 1) Fast full-frame iPad check (4:3 / 1397:2000)
        if let rv = vollTab(frame: frame) {
            return rv
        }
        // 2) Wide iPhone landscape check (16:9, 19.5:9, 2.2:1)
        if let rb = suchRectBreit(frame: frame) {
            if let refined = kantenFein(frame: frame, rect: rb) {
                return GameRect(x: refined.x, y: refined.y, w: refined.w, h: refined.h, isWidePhone: true, isExactRedBlock: false)
            }
            return rb
        }
        // 3) General grid search for letterboxed / windowed iPad or 4:3 layouts
        return suchRectTab(frame: frame)
    }

    /// PiP-occlusion-tolerant full-screen iPad check:
    /// ReplayKit captures the floating PiP window on top of Brawl Stars, which can cover 1–3 probe pixels.
    /// Accepting >= 5/9 probes (with at least 2 blue + 2 red probes matching) keeps recognition rock-solid
    /// regardless of which corner the user drags the floating PiP window into!
    private func vollTab(frame: RGBAFrameBuffer) -> GameRect? {
        let w = Double(frame.width)
        let h = Double(frame.height)
        let ar = Self.refAspect
        let ratio = h / w

        guard abs(ratio - ar) < 0.10 * ar else { return nil }
        // The game scales by width; on flat screens the lower part is cut off, never squeezed.
        let rh = w * ar
        let px = frame.pixels
        var matchedTotal = 0
        var matchedBlue = 0
        var matchedRed = 0
        var visible = 0, visibleBlue = 0, visibleRed = 0

        for p in Self.proben {
            let x = Int((p.0 / Self.refW * w).rounded())
            let y = Int((p.1 / Self.refH * rh).rounded())
            guard x >= 0 && y >= 0 && x < frame.width && y < frame.height else { continue }
            visible += 1
            if p.2 == "b" { visibleBlue += 1 } else if p.2 == "r" { visibleRed += 1 }
            if Self.probeMatches(px, w: frame.width, x: x, y: y, expected: p.2) {
                matchedTotal += 1
                if p.2 == "b" { matchedBlue += 1 }
                else if p.2 == "r" { matchedRed += 1 }
            }
        }

        // A window over the lower blue rows leaves one blue probe: then every visible red and black one must fit.
        let windowOverBlue = matchedBlue >= 1 && visibleRed >= 3
            && matchedTotal - matchedBlue == visible - visibleBlue
        if (matchedTotal >= 5 && matchedBlue >= 2 && matchedRed >= 2) || windowOverBlue {
            return GameRect(x: 0, y: 0, w: w, h: rh, isWidePhone: false, isExactRedBlock: false)
        }
        return nil
    }

    /// Detects wide iPhone/Android Brawl Stars drafts BOTH full-screen AND embedded inside
    /// a friend's Discord/Twitch/YouTube stream (portrait OR landscape, with or without chat sidebar!).
    private func suchRectBreit(frame: RGBAFrameBuffer) -> GameRect? {
        let w = frame.width
        let h = frame.height
        let px = frame.pixels

        var bestY = -1
        var bestL = 0
        var bestR = 0
        var bestBoxes: [(Int, Int)] = []
        var bestScore = -1
        var bestF = Double.greatestFiniteMagnitude

        // Full-frame scan so embedded Discord streams in top-half (Portrait) or right of sidebar (Landscape) are found!
        let yStart = Int((Double(h) * 0.10).rounded())
        let yEnd = Int((Double(h) * 0.94).rounded())
        let xLimit = Int((Double(w) * 0.94).rounded())
        let minBoxW = max(10.0, Double(w) * 0.020)
        let maxBoxW = Double(w) * 0.16

        var y = yStart
        while y < yEnd {
            var runs: [(Int, Int)] = []
            var drin = false
            var st = 0
            var bgGes = false

            for x in 0..<xLimit {
                let idx = (y * w + x) * 4
                let bg = Self.bgRot(px, idx)
                if bg {
                    bgGes = true
                    if drin {
                        drin = false
                        runs.append((st, x))
                    }
                } else if bgGes && !drin {
                    drin = true
                    st = x
                }
            }

            let ok = runs.filter { q in
                let bw = Double(q.1 - q.0)
                return bw > minBoxW && bw < maxBoxW
            }

            if ok.count >= 3 {
                for k in 0...(ok.count - 3) {
                    let a = ok[k]
                    let b2 = ok[k + 1]
                    let c = ok[k + 2]
                    let wa = Double(a.1 - a.0)
                    let wb = Double(b2.1 - b2.0)
                    let wc = Double(c.1 - c.0)
                    let m = (wa + wb + wc) / 3.0
                    let g1 = Double(b2.0 - a.1)
                    let g2 = Double(c.0 - b2.1)
                    if g1 < 2 || g2 < 2 || g1 > m * 0.55 || g2 > m * 0.55 { continue }
                    let f = abs(wa - m) + abs(wb - m) + abs(wc - m) + abs(g1 - g2)
                    if f > Double(w) * 0.032 { continue }

                    // Quick probe check to reject false positives in Discord UI while accepting true embedded drafts!
                    let sk = Double(c.1 - a.0) / (667.0 - 71.0)
                    if sk <= 0 { continue }
                    let candW = Self.refW * sk
                    let candH = Self.refH * sk
                    let candX = Double(a.0) - 71.0 * sk
                    let candY = Double(y) - 935.0 * sk
                    if candX < -Double(w) * 0.15 || candY < -Double(h) * 0.15 || candW < 120 || candH < 85 { continue }

                    let pScore = probeCount(frame: frame, rx: max(0, candX), ry: max(0, candY), rw: min(candW, Double(w)))
                    if pScore >= 4 && (pScore > bestScore || (pScore == bestScore && f < bestF)) {
                        bestScore = pScore
                        bestF = f
                        bestY = y
                        bestL = a.0
                        bestR = c.1
                        bestBoxes = [a, b2, c]
                    }
                    break
                }
            }
            y += 2
        }

        guard bestY >= 0, bestF <= Double(w) * 0.032 else { return nil }
        let sk = Double(bestR - bestL) / (667.0 - 71.0)
        guard sk > 0 else { return nil }

        var unten: [Int] = []
        for q in bestBoxes {
            let gx = q.0 + max(2, Int((10.0 * sk).rounded()))
            guard gx >= 0 && gx < w else { continue }
            for yy in bestY..<(h - 1) {
                let i2 = (yy * w + gx) * 4
                let i3 = ((yy + 1) * w + gx) * 4
                if Self.bgRot(px, i2) && Self.bgRot(px, i3) {
                    // A red portrait (Clancy, Grom's hood) has short bg-red runs inside the box.
                    // A real bottom edge has red background for the next 30 grid units.
                    let span = max(3, Int((30.0 * sk).rounded()))
                    let below = Self.mostlyBackground(px, w: w, h: h, x: gx, from: yy + 2, span: span)
                    if below {
                        unten.append(yy)
                        break
                    }
                }
            }
        }
        guard !unten.isEmpty else { return nil }
        unten.sort()
        let u = Double(unten[(unten.count - 1) / 2])

        return GameRect(
            x: Double(bestL) - 71.0 * sk,
            y: u - 1021.0 * sk,
            w: Self.refW * sk,
            h: Self.refH * sk,
            isWidePhone: true,
            isExactRedBlock: false
        )
    }

    /// Fast 2-stage coarse-to-fine grid search for 4:3/iPad Brawl Stars drafts embedded anywhere
    /// inside Discord (fullscreen, chat sidebar open, split-view, or portrait top-half!).
    private func suchRectTab(frame: RGBAFrameBuffer) -> GameRect? {
        let w = Double(frame.width)
        let h = Double(frame.height)
        let ar = Self.refAspect

        var best: GameRect?
        var bs = 0
        var bk = -1
        var ersteW: Double = 0
        var gl: [(Double, Double, Double)] = []

        // Stage 1: Coarse scan across all sizes (from full width down to 22% width, e.g. Discord video tile)
        var rw = w
        let minRW = max(140.0, w * 0.22)
        while rw >= minRW {
            let rh = rw * ar
            if rh <= h {
                if ersteW > 0 && rw < ersteW * 0.72 { break }
                let stepY = max(2.0, rh * 0.024)
                let stepX = max(2.0, rw * 0.024)
                var ry = 0.0
                while ry + rh <= h {
                    var rx = 0.0
                    while rx + rw <= w {
                        let s = probeCount(frame: frame, rx: rx, ry: ry, rw: rw, minTarget: max(5, bs))
                        if s >= Self.proben.count - 1 {
                            if s == Self.proben.count && ersteW == 0 { ersteW = rw }
                            let kk = edgeCount(frame: frame, rx: rx, ry: ry, rw: rw)
                            if s > bs || (s == bs && kk > bk) {
                                bk = kk
                                bs = s
                                best = GameRect(x: rx, y: ry, w: rw, h: rh, isWidePhone: false, isExactRedBlock: false)
                                gl.removeAll(keepingCapacity: true)
                            }
                            if s == bs && kk == bk {
                                gl.append((rx, ry, rw))
                            }
                        } else if s > bs {
                            bs = s
                            best = GameRect(x: rx, y: ry, w: rw, h: rh, isWidePhone: false, isExactRedBlock: false)
                        }
                        rx += stepX
                    }
                    ry += stepY
                }
            }
            rw -= max(3.0, rw * 0.04)
        }

        guard var winner = best, bs >= Self.proben.count - 2 else { return nil }

        // Stage 2: Fine local refinement around the coarse winner (pixel-accurate lock on Discord streams!)
        let fineSpanX = max(4.0, winner.w * 0.03)
        let fineSpanY = max(4.0, winner.h * 0.03)
        let fineStepX = max(1.0, winner.w * 0.008)
        let fineStepY = max(1.0, winner.h * 0.008)
        var bestFine = winner
        var bestFineScore = bs * 20 + edgeCount(frame: frame, rx: winner.x, ry: winner.y, rw: winner.w)
        var fy = max(0.0, winner.y - fineSpanY)
        while fy <= min(h - winner.h, winner.y + fineSpanY) {
            var fx = max(0.0, winner.x - fineSpanX)
            while fx <= min(w - winner.w, winner.x + fineSpanX) {
                let s = probeCount(frame: frame, rx: fx, ry: fy, rw: winner.w, minTarget: bs - 1)
                if s >= bs {
                    let kk = edgeCount(frame: frame, rx: fx, ry: fy, rw: winner.w)
                    let combined = s * 20 + kk
                    if combined > bestFineScore {
                        bestFineScore = combined
                        bs = s
                        bestFine = GameRect(x: fx, y: fy, w: winner.w, h: winner.h, isWidePhone: false, isExactRedBlock: false)
                    }
                }
                fx += fineStepX
            }
            fy += fineStepY
        }
        winner = bestFine

        if bs < Self.proben.count && edgeCount(frame: frame, rx: winner.x, ry: winner.y, rw: winner.w) < 6 {
            return nil
        }
        return rotBlockGenau(frame: frame, rect: winner)
            ?? kantenFein(frame: frame, rect: winner)
            ?? winner
    }

    private func probeCount(frame: RGBAFrameBuffer, rx: Double, ry: Double, rw: Double, minTarget: Int = 0) -> Int {
        let rh = rw * Self.refAspect
        let w = frame.width
        let h = frame.height
        let px = frame.pixels
        var s = 0
        for (i, p) in Self.proben.enumerated() {
            let x = Int((rx + p.0 / Self.refW * rw).rounded())
            let y = Int((ry + p.1 / Self.refH * rh).rounded())
            if x < 0 || y < 0 || x >= w || y >= h { return -1 }
            if Self.probeMatches(px, w: w, x: x, y: y, expected: p.2) {
                s += 1
            } else if s + Self.proben.count - i - 1 < minTarget {
                return s
            }
        }
        return s
    }

    private func edgeCount(frame: RGBAFrameBuffer, rx: Double, ry: Double, rw: Double) -> Int {
        let rh = rw * Self.refAspect
        let w = frame.width
        let h = frame.height
        let px = frame.pixels
        var n = 0
        for q in Self.kanten {
            let x = Int((rx + q.0 / Self.refW * rw).rounded())
            let y = Int((ry + q.1 / Self.refH * rh).rounded())
            if x < 0 || y < 0 || x >= w || y >= h { continue }
            if Self.probeMatches(px, w: w, x: x, y: y, expected: q.2) {
                n += 1
            }
        }
        return n
    }

    private func countProbesAndEdges(frame: RGBAFrameBuffer, rect: GameRect) -> Int {
        let w = frame.width
        let h = frame.height
        let px = frame.pixels
        var n = 0
        for p in Self.proben + Self.kanten {
            let x = Int((rect.x + p.0 / Self.refW * rect.w).rounded())
            let y = Int((rect.y + p.1 / Self.refH * rect.h).rounded())
            if x < 0 || y < 0 || x >= w || y >= h { continue }
            if Self.probeMatches(px, w: w, x: x, y: y, expected: p.2) {
                n += 1
            }
        }
        return n
    }

    /// Exact port of `rotBlockGenau` (Build 652).
    private func rotBlockGenau(frame: RGBAFrameBuffer, rect R: GameRect) -> GameRect? {
        let w = frame.width
        let h = frame.height
        let px = frame.pixels
        let sc = R.w / Self.refW
        func X(_ g: Double) -> Double { R.x + g * sc }
        func Y(_ g: Double) -> Double { R.y + g * sc }
        func isRed(_ gx: Double, _ gy: Double) -> Bool {
            let x = Int(gx.rounded()), y = Int(gy.rounded())
            guard x >= 0, y >= 0, x < w, y < h else { return false }
            return Self.klasse(px, w: w, x: x, y: y) == "r"
        }

        let cx = X(600)
        var yr: Int?
        let yMin = Int(Y(700).rounded())
        let yMax = Int(Y(880).rounded())
        if yMin <= yMax {
            for y in yMin...yMax {
                if isRed(cx, Double(y)) && isRed(cx, Double(y + 1)) && isRed(cx, Double(y + 2)) {
                    yr = y
                    break
                }
            }
        }
        guard let yTop = yr else { return nil }

        var aus = 0
        var yE = yTop
        let yLimit = min(h - 1, Int(Y(1550).rounded()))
        let maxGap = max(4, Int((240.0 * sc).rounded()))
        if yTop <= yLimit {
            for y in yTop...yLimit {
                if isRed(cx, Double(y)) {
                    yE = y
                    aus = 0
                } else {
                    aus += 1
                    if aus > maxGap { break }
                }
            }
        }

        let s = Double(yE - yTop + 1) / (1397.0 - 780.0)
        guard s > 0, abs(s / sc - 1.0) <= 0.15 else { return nil }

        let ry = Double(yTop) + (1200.0 - 780.0) * s
        var xl: Int?
        let xStart = max(0, Int(X(-160).rounded()))
        let xEnd = Int(X(160).rounded())
        if xStart <= xEnd {
            for x in xStart...xEnd {
                if isRed(Double(x), ry) && isRed(Double(x + 1), ry) && isRed(Double(x + 2), ry) {
                    xl = x
                    break
                }
            }
        }
        guard let xLeft = xl else { return nil }
        return GameRect(
            x: Double(xLeft),
            y: Double(yTop) - 780.0 * s,
            w: Self.refW * s,
            h: Self.refH * s,
            isWidePhone: false,
            isExactRedBlock: true
        )
    }

    /// Exact port of `kantenFein` (Build 528).
    private func kantenFein(frame: RGBAFrameBuffer, rect R: GameRect) -> GameRect? {
        let w = frame.width
        let h = frame.height
        let px = frame.pixels
        let ar = Self.refAspect

        func lum(_ x: Int, _ y: Int) -> Double {
            let i = (y * w + x) * 4
            return Double(px[i]) * 0.3 + Double(px[i + 1]) * 0.59 + Double(px[i + 2]) * 0.11
        }

        func isUniform(fixed: Int, from: Double, to: Double, isColumn: Bool) -> Bool {
            var n = 0.0, s = 0.0, q = 0.0
            let step = max(1, Int(((to - from) / 60.0).rounded(.down)))
            var t = Int(from.rounded())
            let end = Int(to.rounded())
            while t < end {
                let x = isColumn ? fixed : t
                let y = isColumn ? t : fixed
                if x >= 0 && y >= 0 && x < w && y < h {
                    let l = lum(x, y)
                    s += l
                    q += l * l
                    n += 1
                }
                t += step
            }
            if n == 0 { return true }
            let m = s / n
            return sqrt(max(0, q / n - m * m)) < 9.0
        }

        func findEdge(start: Double, end: Double, step: Int, isColumn: Bool, check: (Int) -> Bool) -> Double? {
            var rand = 0, k = 0
            var t = Int(start.rounded())
            let endI = Int(end.rounded())
            let limit = isColumn ? w : h
            while step > 0 ? (t <= endI) : (t >= endI) {
                if t >= 0 && t < limit {
                    if check(t) {
                        rand += 1
                        k = 0
                    } else if rand >= 3 {
                        k += 1
                        if k >= 3 {
                            return Double(t - 2 * step)
                        }
                    } else {
                        rand = 0
                    }
                }
                t += step
            }
            return nil
        }

        let bx = R.w * 0.06
        let L = findEdge(start: R.x - bx, end: R.x + bx, step: 1, isColumn: true) { x in
            isUniform(fixed: x, from: R.y + R.h * 0.12, to: R.y + R.h * 0.88, isColumn: true)
        }
        let Rr = findEdge(start: R.x + R.w + bx, end: R.x + R.w - bx, step: -1, isColumn: true) { x in
            isUniform(fixed: x, from: R.y + R.h * 0.12, to: R.y + R.h * 0.88, isColumn: true)
        }
        guard let left = L, let right = Rr else { return nil }
        let nw = right - left + 1.0
        guard abs(nw - R.w) <= R.w * 0.07 else { return nil }

        let nh = nw * ar
        var ny = R.y + R.h / 2.0 - nh / 2.0
        let by = nh * 0.06

        let O = findEdge(start: ny - by, end: ny + by, step: 1, isColumn: false) { y in
            isUniform(fixed: y, from: left + nw * 0.12, to: left + nw * 0.88, isColumn: false)
        }
        let U = findEdge(start: ny + nh + by, end: ny + nh - by, step: -1, isColumn: false) { y in
            isUniform(fixed: y, from: left + nw * 0.12, to: left + nw * 0.88, isColumn: false)
        }
        if let o = O, let u = U, abs((u - o + 1.0) - nh) < nh * 0.03 {
            ny = o
        } else if let o = O, abs(o - ny) < by {
            ny = o
        } else if let u = U, abs(u + 1.0 - nh - ny) < by {
            ny = u + 1.0 - nh
        }

        let neu = GameRect(x: left, y: ny, w: nw, h: nh, isWidePhone: R.isWidePhone, isExactRedBlock: false)
        return probeCount(frame: frame, rx: neu.x, ry: neu.y, rw: neu.w) == Self.proben.count ? neu : nil
    }

    // MARK: - Core Draft Reader (`lesen` in live-kern.js)

    private func readDraft(
        frame: RGBAFrameBuffer,
        rect R: GameRect,
        lockedPicksBySlot: [Int: String] = [:],
        lockedBanKeys: Set<String> = []
    ) -> FrameAnalysisResult {
        let w = frame.width
        let h = frame.height
        let px = frame.pixels
        let sx = R.w / Self.refW
        let sy = R.h / Self.refH

        func X0(_ gx: Double) -> Double { R.x + gx * sx }
        func Y0(_ gy: Double) -> Double { R.y + gy * sy }

        func mittel(_ gx: Double, _ gy: Double) -> (Double, Double, Double) {
            var r = 0.0, g = 0.0, b = 0.0, n = 0.0
            var dy = -6.0
            while dy <= 6.0 {
                var dx = -6.0
                while dx <= 6.0 {
                    let xx = Int(X0(gx + dx).rounded())
                    let yy = Int(Y0(gy + dy).rounded())
                    if xx >= 0 && yy >= 0 && xx < w && yy < h {
                        let j = (yy * w + xx) * 4
                        r += Double(px[j])
                        g += Double(px[j + 1])
                        b += Double(px[j + 2])
                        n += 1
                    }
                    dx += 3.0
                }
                dy += 3.0
            }
            return n > 0 ? (r / n, g / n, b / n) : (0, 0, 0)
        }

        // Check draft screen presence (red block bottom-left + blue rows above; extra probes resist PiP occlusion!)
        let redPoints: [(Double, Double)] = [
            (312, 1198), (104, 1354), (625, 1302), (400, 1330), (180, 1160), (540, 1210)
        ]
        var rotN = redPoints.filter { q in
            let c = mittel(q.0, q.1)
            return Self.teamRot(c.0, c.1, c.2)
        }.count

        if rotN < 2 {
            let phoneRedPoints: [(Double, Double)] = [(262, 1000), (470, 1000), (40, 900), (262, 950)]
            let phoneRotN = phoneRedPoints.filter { q in
                let c = mittel(q.0, q.1)
                return Self.teamRot(c.0, c.1, c.2)
            }.count
            rotN = max(rotN, phoneRotN)
        }

        let bluePoints: [(Double, Double)] = [
            (583, 729), (470, 430), (470, 640), (600, 300),
            (560, 520), (560, 730), (520, 180), (520, 395), (520, 605)
        ]
        let blauN = bluePoints.filter { q in
            let c = mittel(q.0, q.1)
            return Self.teamBlau(c.0, c.1, c.2)
        }.count

        let mapColors = Self.mapColorPoints.map { mittel($0.0, $0.1) }
        let modeHint = Self.detectModeFromColors(Self.mapNameColorPoints.map { mittel($0.0, $0.1) }, minVotes: 5)
            ?? Self.detectModeFromColors(mapColors)

        let coverage = DraftFrameLocator.panelCoverage(frame: frame, x: X0, y: Y0)
        guard rotN >= 2 && blauN >= 2 && coverage.red >= Self.minRedPanel && coverage.blue >= Self.minBluePanel else {
            return FrameAnalysisResult(
                gameRect: R,
                isDraftScreen: false,
                isBanPhase: false,
                isPickPhase: false,
                picks: [],
                bans: [],
                detectedFirstPick: nil,
                detectedTurnTeam: nil,
                modeColorHint: modeHint,
                mapHeaderNormalizedRect: nil,
                diagnosticSummary: "\(w)×\(h) · R:\(rotN) B:\(blauN)"
            )
        }

        // Sub-pixel anchor refinement (`anker` in live-kern.js)
        let ank = findAnchor(frame: frame, X: X0, Y: Y0)
        func X(_ gx: Double) -> Double {
            if let a = ank { return X0(a.ax * gx + a.bx) }
            return X0(gx)
        }
        func Y(_ gy: Double) -> Double {
            if let a = ank { return Y0(a.ay * gy + a.by) }
            return Y0(gy)
        }

        // Tight PiP-proof map header pill (`X(905)..X(1265), Y(10)..Y(125)`):
        // Captures Mode + Map title cleanly while staying 100% LEFT of a top-right floating PiP window (`x >= 1295`)!
        let rawMapX0 = max(0.0, X(905) / Double(w))
        let rawMapY0 = max(0.0, Y(10) / Double(h))
        let rawMapX1 = min(1.0, X(1265) / Double(w))
        let rawMapY1 = min(1.0, Y(125) / Double(h))
        let mapCrop = CGRect(
            x: rawMapX0,
            y: rawMapY0,
            width: max(0.01, rawMapX1 - rawMapX0),
            height: max(0.01, rawMapY1 - rawMapY0)
        )

        // 3 Blue-row player-name strips (`X(225)..X(615), Y(zeile[i]+136)..Y(zeile[i]+208)`) for matching connected account name!
        let blueNameRects: [CGRect] = Self.zeile.map { rowY in
            let nx0 = max(0.0, X(225) / Double(w))
            let ny0 = max(0.0, Y(rowY + 136) / Double(h))
            let nx1 = min(1.0, X(615) / Double(w))
            let ny1 = min(1.0, Y(rowY + 208) / Double(h))
            return CGRect(
                x: nx0,
                y: ny0,
                width: max(0.01, nx1 - nx0),
                height: max(0.01, ny1 - ny0)
            )
        }

        // Exact 480-dim `schrift()` map-title text descriptors (clipped at `X(1260)` to dodge top-right PiP!)
        var mapTextVectors: [[Float]] = []
        mapTextVectors.reserveCapacity(5)
        for (dx, dy) in [(0.0, 0.0), (-6.0, 0.0), (6.0, 0.0), (0.0, -4.0), (0.0, 4.0)] {
            mapTextVectors.append(
                extractMapTextVector(
                    frame: frame,
                    x0: X(925.0 + dx),
                    y0: Y(68.0 + dy),
                    x1: X(1260.0 + dx),
                    y1: Y(112.0 + dy)
                )
            )
        }

        let mapNameMatch = readMapName(frame: frame, X: X, Y: Y, modeHint: modeHint)

        let curCatalogVer = matcher.catalogVersion

        // Read all 6 pick slots
        var pickReadings: [SlotReading] = []
        pickReadings.reserveCapacity(6)
        for i in 0..<6 {
            let r0 = Self.pickRect(i)
            let isBlue = i < 3
            let centerVec = extractFeatureVector(frame: frame, x0: X(r0.0), y0: Y(r0.1), x1: X(r0.2), y1: Y(r0.3))

            // Team color ratio to check whether slot is empty placeholder
            var t = 0
            var tf = 0
            let yStart = max(0, Int(Y(r0.1).rounded()))
            let yEnd = min(h, Int(Y(r0.3).rounded()))
            let xStart = max(0, Int(X(r0.0).rounded()))
            let xEnd = min(w, Int(X(r0.2).rounded()))
            var yy = yStart
            while yy < yEnd {
                var xx = xStart
                while xx < xEnd {
                    let j = (yy * w + xx) * 4
                    let r = Int(px[j]), g = Int(px[j + 1]), b = Int(px[j + 2])
                    t += 1
                    if isBlue {
                        if b > r + 58 && b > g + 24 && r < 135 { tf += 1 }
                    } else {
                        // Also captures slightly glowing / bright empty red slots so they never leak into Nita ghost matches!
                        if (r > g + 42 && r > b + 42 && g < 85)
                            || (r < 78 && DraftFrameLocator.isRedRatio(r, g, b)) { tf += 1 }
                    }
                    xx += 4
                }
                yy += 4
            }
            let anteil = t > 0 ? Double(tf) / Double(t) : 0

            // Tight Green Checkmark ROI (Build 429: stays strictly inside the checkmark box so green Brawler-grid
            // tiles/gadgets at `X >= 760` NEVER falsely lock a hovered brawler like Colt/Brock!):
            // Verified on real iPad frames: real checkmarks = `0.152..0.307`, unlocked/hovering = `0.000..0.005`!
            let hk: Double
            if isBlue {
                hk = greenRatio(frame: frame, x0: X(692), y0: Y(Self.zeile[i] + 130), x1: X(756), y1: Y(Self.zeile[i] + 202))
            } else {
                let q = Self.rotBoxes[i - 3]
                hk = greenRatio(frame: frame, x0: X(q.1 - 56), y0: Y(970), x1: X(q.1 + 12), y1: Y(1026))
            }

            // Lock & empty detection:
            // Blue brawlers (Stu, Squeak, 8-Bit, Lou, Berry) can reach ~0.65 blue pixels, so check `PLATZ` `?` template,
            // portrait texture variance, AND non-team-color channel variance (empty red slots score 0.833 cosine against Nita
            // but have max(stdG, stdB) ~0.005 vs >= 0.032 for every real brawler including Nita!).
            let hasPortraitChannels = ReferenceMatcher.hasRealPortraitChannels(centerVec, isBlue: isBlue)
            let slotDetail = slotColorStdDev(frame: frame, x0: X(r0.0), y0: Y(r0.1), x1: X(r0.2), y1: Y(r0.3))
            let hasRealPortrait = hasPortraitChannels && slotDetail >= 21.0
            let fest = hk > 0.062 && anteil < 0.80 && hasRealPortrait
            let platzSim = ReferenceMatcher.dotProduct(centerVec, Self.platzVector)
            let leer = !fest && (anteil > 0.62 || (anteil > 0.45 && platzSim > 0.62) || !hasRealPortrait)

            var matchedKey: String?
            var matchScore: Float = 0
            if !leer && hasRealPortrait {
                // Exclude confirmed bans & confirmed picks from OTHER slots so duplicate collisions never mask true picks!
                var excludedForSlot = lockedBanKeys
                for (slotIdx, lockedKey) in lockedPicksBySlot where slotIdx != i {
                    excludedForSlot.insert(lockedKey)
                }

                let cacheKey = "p\(i)"
                if let cached = slotMatchCache[cacheKey],
                   cached.version == curCatalogVer,
                   cached.score >= 0.78,
                   !excludedForSlot.contains(cached.key),
                   ReferenceMatcher.dotProduct(cached.vector, centerVec) > 0.985 {
                    matchedKey = cached.key
                    matchScore = cached.score
                } else {
                    // Stage 1: Fast 9-shift grid (`f.mehr()` from live-kern.js)
                    var shifts: [[Float]] = [centerVec]
                    shifts.reserveCapacity(9)
                    let dx = (r0.2 - r0.0) * 0.04
                    for a in [-1.0, 0.0, 1.0] {
                        for b in [-1.0, 0.0, 1.0] where (a != 0 || b != 0) {
                            shifts.append(
                                extractFeatureVector(
                                    frame: frame,
                                    x0: X(r0.0 + a * dx),
                                    y0: Y(r0.1 + b * 6.0),
                                    x1: X(r0.2 + a * dx),
                                    y1: Y(r0.3 + b * 6.0)
                                )
                            )
                        }
                    }
                    if let m = matcher.matchPick(featureVectors: shifts, isBlue: isBlue, excludedKeys: excludedForSlot) {
                        matchedKey = m.key
                        matchScore = m.score
                    }
                    // Stage 2: If nil OR borderline (< 0.66), also test wider 16 outer shifts (`±8%` X, `±12` Y)
                    // and keep whichever alignment produces the higher cosine match!
                    if matchedKey == nil || matchScore < 0.66 {
                        var wideShifts: [[Float]] = []
                        wideShifts.reserveCapacity(16)
                        for a in [-2.0, -1.0, 0.0, 1.0, 2.0] {
                            for b in [-2.0, -1.0, 0.0, 1.0, 2.0] where (abs(a) == 2.0 || abs(b) == 2.0) {
                                wideShifts.append(
                                    extractFeatureVector(
                                        frame: frame,
                                        x0: X(r0.0 + a * dx),
                                        y0: Y(r0.1 + b * 6.0),
                                        x1: X(r0.2 + a * dx),
                                        y1: Y(r0.3 + b * 6.0)
                                    )
                                )
                            }
                        }
                        if let m2 = matcher.matchPick(featureVectors: wideShifts, isBlue: isBlue, excludedKeys: excludedForSlot),
                           m2.score > matchScore {
                            matchedKey = m2.key
                            matchScore = m2.score
                        }
                    }
                    // A big locked pick portrait is far more reliable than a small ban icon: if the ban list wrongly
                    // holds this brawler (17.12.2026: Amber's ban read as BROCK via `b2` 0.96, so the real Brock pick
                    // was never recognized), retry WITHOUT ban exclusions and accept only a clearly strong hit.
                    // `DraftStateTracker.enforceUniqueness` then drops the weaker, wrong ban.
                    if fest, matchedKey == nil || matchScore < 0.66, !lockedBanKeys.isEmpty {
                        var pickOnlyExcluded = Set<String>()
                        for (slotIdx, lockedKey) in lockedPicksBySlot where slotIdx != i {
                            pickOnlyExcluded.insert(lockedKey)
                        }
                        if let m3 = matcher.matchPick(featureVectors: shifts, isBlue: isBlue, excludedKeys: pickOnlyExcluded),
                           lockedBanKeys.contains(m3.key),
                           m3.score >= 0.85,
                           m3.score - m3.secondScore >= 0.12 {
                            matchedKey = m3.key
                            matchScore = m3.score
                        }
                    }
                    // ONLY cache non-nil confirmed hits so transient animations / freshly loaded catalogs never stick at nil!
                    if let mk = matchedKey {
                        slotMatchCache[cacheKey] = (curCatalogVer, centerVec, mk, matchScore)
                    } else {
                        slotMatchCache.removeValue(forKey: cacheKey)
                    }
                }
            }

            pickReadings.append(
                SlotReading(
                    isEmpty: leer,
                    isLocked: fest,
                    teamColorRatio: anteil,
                    greenRatio: hk,
                    matchedKey: matchedKey,
                    matchScore: matchScore,
                    centerVector: centerVec
                )
            )
        }

        // Header color check (`kopf`, Build 529 + Build 658)
        // CRITICAL GUARD: During Ban Phase, NO slot ever has a green checkmark AND NO enemy (red) slot has a portrait.
        // Guarding `isBanPhase` with `!hasLockedPick && !hasRedPickOrHover` guarantees PiP in the top-left corner
        // or yellow pick-phase banners can NEVER wipe out picks!
        let kopf = readHeader(frame: frame, X: X, Y: Y)
        let pickKopf = kopf.gelb < 0.03 && kopf.schrift > 0.02
        let banKopf = kopf.gelb >= 0.03
        let allPicksEmpty = pickReadings.allSatisfy { $0.isEmpty }
        let hasLockedPick = pickReadings.contains { $0.isLocked }
        let hasRedPickOrHover = pickReadings.suffix(3).contains { !$0.isEmpty }
        let isBanPhase = !hasLockedPick && !hasRedPickOrHover && ((allPicksEmpty && !pickKopf) || banKopf)

        // Read all 6 ban slots
        var banReadings: [BanReading] = []
        banReadings.reserveCapacity(6)
        for i in 0..<6 {
            let r0 = Self.banRect(i)
            let bw = r0.2 - r0.0
            let bh = r0.3 - r0.1
            let ix = (r0.0, r0.1, r0.0 + bw * 0.72, r0.1 + bh * 0.8)
            let syRatio = redBanRatio(
                frame: frame,
                x0: X(r0.0 + bw * 0.5),
                y0: Y(r0.1 + bh * 0.4),
                x1: X(r0.2 + 12),
                y1: Y(r0.3 + 12)
            )
            // Pixel-exact red 🚫 badge ratio (official live-kern.js uses 0.15; real iPad bans measure 0.26–0.39, empty = 0.00).
            var hasSym = syRatio > 0.105
            // Bans are final in the pick phase: the icon itself is enough when the small badge is washed out (streams)
            if !hasSym && !isBanPhase && banIconRatio(frame: frame, slot: i, box: r0, X: X, Y: Y) > 0.34 {
                hasSym = true
            }

            let banDetail = slotColorStdDev(frame: frame, x0: X(r0.0 + 6), y0: Y(r0.1 + 6), x1: X(r0.2 - 6), y1: Y(r0.3 - 6))
            var isEmpty = !hasSym
            // In Pick Phase, only read bans with a confirmed 🚫 badge (`live-kern.js` line 366: `f.leer = !f.sym`)
            // so empty red ban slots never turn into ghost Nita bans!
            if !hasSym && isBanPhase {
                // Check whether a non-background ban icon with real portrait detail is present during Ban Phase
                var t = 0, c = 0
                let ys = max(0, Int(Y(r0.1 + 6).rounded()))
                let ye = min(h, Int(Y(r0.3 - 6).rounded()))
                let xs = max(0, Int(X(r0.0 + 6).rounded()))
                let xe = min(w, Int(X(r0.2 - 6).rounded()))
                var yy = ys
                while yy < ye {
                    var xx = xs
                    while xx < xe {
                        let j = (yy * w + xx) * 4
                        t += 1
                        let isBlueBg = Int(px[j + 2]) > 170 && Int(px[j + 2]) > Int(px[j]) + 80 && Int(px[j + 1]) < 140
                        let isRedBg = Self.bgRot(px, j)
                        if !(i < 3 ? isBlueBg : isRedBg) { c += 1 }
                        xx += 3
                    }
                    yy += 3
                }
                let iconRatio = t > 0 ? Double(c) / Double(t) : 0
                let hasIcon = iconRatio > 0.34 && banDetail >= 23.0
                isEmpty = !hasIcon
            }

            let centerVec = extractFeatureVector(frame: frame, x0: X(ix.0), y0: Y(ix.1), x1: X(ix.2), y1: Y(ix.3))
            let hasBanPortrait = ReferenceMatcher.hasRealPortraitChannels(centerVec, isBlue: i < 3) && banDetail >= 20.0
            if !hasBanPortrait {
                isEmpty = true
            }
            var matchedKey: String?
            var matchScore: Float = 0
            if !isEmpty {
                let cacheKey = "b\(i)"
                let excludedPicks = Set(lockedPicksBySlot.values)
                if let cached = slotMatchCache[cacheKey],
                   cached.version == curCatalogVer,
                   cached.score >= 0.78,
                   !excludedPicks.contains(cached.key),
                   ReferenceMatcher.dotProduct(cached.vector, centerVec) > 0.985 {
                    matchedKey = cached.key
                    matchScore = cached.score
                } else if let miss = banMissCache[i],
                          miss.version == curCatalogVer,
                          miss.excluded == excludedPicks,
                          ReferenceMatcher.dotProduct(miss.vector, centerVec) > 0.985 {
                    // Same icon as before and still undecided: no need to compare 156 positions again in every frame
                } else {
                    // Fine alignment (shift ±12, size ±6 %) against all ban patterns – website Build 867 `banFinden`.
                    // Red side: the pick portrait covers the top of the icon, so only the free lower part counts.
                    let hit = matcher.matchBanAligned(lowerPartOnly: i >= 3, excludedKeys: excludedPicks) { dx, dy, scale in
                        self.extractFeatureVector(
                            frame: frame,
                            x0: X(ix.0 + dx),
                            y0: Y(ix.1 + dy),
                            x1: X(ix.0 + dx + (ix.2 - ix.0) * scale),
                            y1: Y(ix.1 + dy + (ix.3 - ix.1) * scale)
                        )
                    }
                    if let hit {
                        matchedKey = hit.key
                        matchScore = hit.score
                        slotMatchCache[cacheKey] = (curCatalogVer, centerVec, hit.key, hit.score)
                        banMissCache.removeValue(forKey: i)
                    } else {
                        slotMatchCache.removeValue(forKey: cacheKey)
                        banMissCache[i] = (curCatalogVer, excludedPicks, centerVec)
                    }
                }
            }

            // Exact `live-kern.js:383` (`b.fest = b.sym`): ONLY lock a ban once the red 🚫 emblem is present,
            // so teammates hovering brawlers during Ban Phase NEVER prematurely lock the wrong ban!
            let effectiveLocked = hasBanPortrait && hasSym
            banReadings.append(
                BanReading(
                    isEmpty: isEmpty,
                    isLocked: effectiveLocked,
                    redBadgeRatio: syRatio,
                    matchedKey: matchedKey,
                    matchScore: matchScore,
                    centerVector: centerVec
                )
            )
        }

        if isBanPhase {
            // Build 639: detect First Pick in ban phase via blue row digits (1/2 in row 0, 5/6 in row 2)
            let zb1 = readBanZiffer(frame: frame, X: X, Y: Y, y0: Self.zeile[0])
            let zb3 = readBanZiffer(frame: frame, X: X, Y: Y, y0: Self.zeile[2])
            let f1: TeamColor? = zb1.flatMap { $0 <= 0.2 ? .blue : ($0 >= 0.35 && $0 <= 0.7 ? .red : nil) }
            let f3: TeamColor? = zb3.flatMap { $0 >= 0.7 ? .red : ($0 <= 0.55 ? .blue : nil) }
            let erstB: TeamColor?
            if let a = f1, let b = f3 {
                erstB = (a == b) ? a : nil
            } else {
                erstB = f3 ?? f1
            }

            let banMatchedCount = banReadings.filter { $0.matchedKey != nil }.count
            let isStreamSubRect = R.w < Double(w) * 0.90 || R.h < Double(h) * 0.85
            let layoutTag = isStreamSubRect
                ? (R.isWidePhone ? "Stream (Phone)" : "Stream (iPad)")
                : (R.isWidePhone ? "iPhone" : "iPad")
            return FrameAnalysisResult(
                gameRect: R,
                isDraftScreen: true,
                isBanPhase: true,
                isPickPhase: false,
                picks: [],
                bans: banReadings,
                detectedFirstPick: erstB,
                detectedTurnTeam: nil,
                modeColorHint: modeHint,
                mapHeaderNormalizedRect: mapCrop,
                blueNameNormalizedRects: blueNameRects,
                mapTextVectors: mapTextVectors,
                mapNameMatch: mapNameMatch,
                diagnosticSummary: "\(layoutTag) \(w)×\(h) · Ban-Phase · Bans:\(banMatchedCount)/6 · R:\(rotN) B:\(blauN)"
            )
        }

        // Pick phase: detect First Pick via digit 5 vs 6 in 3rd blue row (`ziffer` in live-kern.js)
        // Only read digit when Blue Row 3 is NOT locked (otherwise the green checkmark covers the digit box!)
        let blueRow3Locked = pickReadings.count >= 3 && pickReadings[2].isLocked
        var digit = blueRow3Locked ? nil : readPickDigit5Or6(frame: frame, X: X, Y: Y)
        // Row 3 may be empty (solo queue shows only the own row): the active first row shows a dark 1 or 2 on white
        if digit == nil, !(pickReadings.first?.isLocked ?? false),
           let row1 = readBanZiffer(frame: frame, X: X, Y: Y, y0: Self.zeile[0]) {
            if row1 <= 0.2 { digit = 5 } else if row1 >= 0.35 && row1 <= 0.7 { digit = 6 }
        }
        let festA = pickReadings.prefix(3).filter { $0.isLocked }.count
        let festB = pickReadings.suffix(3).filter { $0.isLocked }.count
        let nF = festA + festB

        let fp: TeamColor?
        if nF == 1 {
            // Pick #1 is 100% mathematical proof of First Pick (always beats digit OCR!)
            fp = (festA == 1) ? .blue : .red
        } else if nF == 3 && abs(festA - festB) == 1 {
            // 2-vs-1 after 3 picks (`FP, LP, LP`) is also 100% mathematical proof of First Pick!
            fp = (festA > festB) ? .red : .blue
        } else if let d = digit {
            fp = (d == 5) ? .blue : .red
        } else if nF == 5 && abs(festA - festB) == 1 {
            fp = (festA > festB) ? .blue : .red
        } else {
            fp = nil
        }

        var zug: TeamColor?
        if let fp = fp, nF < 6 {
            let lp = fp.opposite
            let order: [TeamColor] = [fp, lp, lp, fp, fp, lp]
            zug = order[nF]
        }

        let matchedPicks = pickReadings.filter { $0.matchedKey != nil }.count
        let matchedBans = banReadings.filter { $0.matchedKey != nil }.count
        let isStreamSubRect = R.w < Double(w) * 0.90 || R.h < Double(h) * 0.85
        let layoutTag = isStreamSubRect
            ? (R.isWidePhone ? "Stream (Phone)" : "Stream (iPad)")
            : (R.isWidePhone ? "iPhone" : "iPad")
        return FrameAnalysisResult(
            gameRect: R,
            isDraftScreen: true,
            isBanPhase: false,
            isPickPhase: true,
            picks: pickReadings,
            bans: banReadings,
            detectedFirstPick: fp,
            detectedTurnTeam: zug,
            modeColorHint: modeHint,
            mapHeaderNormalizedRect: mapCrop,
            blueNameNormalizedRects: blueNameRects,
            mapTextVectors: mapTextVectors,
            mapNameMatch: mapNameMatch,
            diagnosticSummary: "\(layoutTag) \(w)×\(h) · Pick-Phase · P:\(matchedPicks)/6 B:\(matchedBans)/6 · Ank:\(ank != nil ? "OK" : "–")"
        )
    }

    // MARK: - Anchor, Feature Vector & Helpers

    private func findAnchor(frame: RGBAFrameBuffer, X: (Double) -> Double, Y: (Double) -> Double) -> DraftAnchor? {
        let w = frame.width
        let h = frame.height
        let px = frame.pixels

        func pixelIndex(_ gx: Double, _ gy: Double) -> Int? {
            let x = Int(X(gx).rounded())
            let y = Int(Y(gy).rounded())
            guard x >= 0, y >= 0, x < w, y < h else { return nil }
            return (y * w + x) * 4
        }

        var kanten: [(Double, Double)] = []
        var drin = false
        var start = 0.0
        var lauf = 0

        var x = 20.0
        while x < 740.0 {
            if let i = pixelIndex(x, 935.0) {
                let bg = Self.bgRot(px, i)
                if !bg {
                    if !drin { drin = true; start = x }
                    lauf = 0
                } else if drin {
                    lauf += 1
                    if lauf >= 3 {
                        drin = false
                        let e = x - 6.0
                        if e - start > 110.0 && e - start < 260.0 {
                            kanten.append((start, e))
                        }
                    }
                }
            }
            x += 2.0
        }

        guard kanten.count >= 3 else { return nil }
        kanten = Array(kanten.prefix(3))

        var sx = 0.0, sy = 0.0, sxx = 0.0, sxy = 0.0, n = 0.0
        for j in 0..<3 {
            let pairs = [(Self.rotBoxes[j].0, kanten[j].0), (Self.rotBoxes[j].1, kanten[j].1)]
            for (t, m) in pairs {
                sx += t; sy += m; sxx += t * t; sxy += t * m; n += 1
            }
        }
        let denom = n * sxx - sx * sx
        guard denom != 0 else { return nil }
        let ax = (n * sxy - sx * sy) / denom
        let bx = (sy - ax * sx) / n
        guard ax > 0.85 && ax < 1.15 else { return nil }

        // Edge counts only if the 30 grid units below are ≥ 75 % red background
        // (red portraits contain short bg-red runs). Fewer than 3 visible samples = ok.
        func mostlyBackgroundBelow(_ gx: Double, _ gy: Double) -> Bool {
            var seen = 0, bg = 0
            var d = 1.0
            while d <= 30.0 {
                if let i = pixelIndex(gx, gy + d) {
                    seen += 1
                    if Self.bgRot(px, i) { bg += 1 }
                }
                d += 1.0
            }
            return seen < 3 || Double(bg) >= Double(seen) * 0.75
        }

        var unten: [Double] = []
        for k in kanten {
            let gx = k.0 + 10.0
            var lauf2 = 0
            for y in 950..<1090 {
                guard let i2 = pixelIndex(gx, Double(y)) else { break }
                if Self.bgRot(px, i2) {
                    lauf2 += 1
                    if lauf2 >= 3 && mostlyBackgroundBelow(gx, Double(y)) {
                        unten.append(Double(y - 2))
                        break
                    }
                } else {
                    lauf2 = 0
                }
            }
        }

        unten.sort()
        let u = unten.isEmpty ? nil : unten[(unten.count - 1) / 2]
        let ay = u != nil ? ax : 1.0
        let by = u != nil ? (u! - ax * 1023.0) : 0.0
        return DraftAnchor(ax: ax, bx: bx, ay: ay, by: by)
    }

    /// Exact port of `feld(px, w, h, x0, y0, x1, y1)` in `live-kern.js`:
    /// 10×10 RGB grid (300 floats), zero-mean, L2-normalized.
    private func extractFeatureVector(
        frame: RGBAFrameBuffer,
        x0 rawX0: Double,
        y0 rawY0: Double,
        x1 rawX1: Double,
        y1 rawY1: Double
    ) -> [Float] {
        let G = Self.gridSize
        let w = frame.width
        let h = frame.height
        let px = frame.pixels

        let x0 = max(0, Int(rawX0.rounded()))
        let y0 = max(0, Int(rawY0.rounded()))
        let x1 = min(w, Int(rawX1.rounded()))
        let y1 = min(h, Int(rawY1.rounded()))

        var v = [Float](repeating: 0, count: G * G * 3)
        guard x1 > x0, y1 > y0, px.count >= w * h * 4 else { return v }

        var n = [Float](repeating: 0, count: G * G)
        let st = max(1, (x1 - x0) / 60)
        let invW = Double(G) / Double(x1 - x0)
        let invH = Double(G) / Double(y1 - y0)

        // Zero-bounds-check unsafe pointer hot loop (~2.5× faster across 200+ shift crops per frame!)
        px.withUnsafeBufferPointer { pxBuf in
            guard let pxPtr = pxBuf.baseAddress else { return }
            v.withUnsafeMutableBufferPointer { vBuf in
                guard let vPtr = vBuf.baseAddress else { return }
                n.withUnsafeMutableBufferPointer { nBuf in
                    guard let nPtr = nBuf.baseAddress else { return }
                    var y = y0
                    while y < y1 {
                        let cy = min(G - 1, Int(Double(y - y0) * invH))
                        let rowBase = y * w
                        let cyBase = cy * G
                        var x = x0
                        while x < x1 {
                            let cx = min(G - 1, Int(Double(x - x0) * invW))
                            let c = cyBase + cx
                            let c3 = c * 3
                            let i = (rowBase + x) * 4
                            vPtr[c3] += Float(pxPtr[i])
                            vPtr[c3 + 1] += Float(pxPtr[i + 1])
                            vPtr[c3 + 2] += Float(pxPtr[i + 2])
                            nPtr[c] += 1
                            x += st
                        }
                        y += st
                    }

                    for k in 0..<(G * G) {
                        let q = nPtr[k] > 0 ? nPtr[k] : 1
                        let invQ = 1.0 / q
                        let k3 = k * 3
                        vPtr[k3] *= invQ
                        vPtr[k3 + 1] *= invQ
                        vPtr[k3 + 2] *= invQ
                    }

                    var m: Float = 0
                    let count = G * G * 3
                    for k in 0..<count { m += vPtr[k] }
                    m /= Float(count)

                    var s: Float = 0
                    for k in 0..<count {
                        let d = vPtr[k] - m
                        vPtr[k] = d
                        s += d * d
                    }
                    let norm = sqrt(s)
                    if norm > 0 {
                        let inv = 1.0 / norm
                        for k in 0..<count { vPtr[k] *= inv }
                    }
                }
            }
        }
        return v
    }

    /// Exact port of `schrift(px, w, h, x0, y0, x1, y1)` from `live-kern.js` line 147:
    /// 80×6 (= 480 floats) contrast-invariant text-density descriptor matching `bs-live-muster` `m` / `m2` vectors.
    private func extractMapTextVector(
        frame: RGBAFrameBuffer,
        x0 rawX0: Double,
        y0 rawY0: Double,
        x1 rawX1: Double,
        y1 rawY1: Double
    ) -> [Float] {
        let sgx = 80
        let sgy = 6
        let dim = sgx * sgy
        let w = frame.width
        let h = frame.height
        let px = frame.pixels

        let x0 = max(0, Int(rawX0.rounded()))
        let y0 = max(0, Int(rawY0.rounded()))
        let x1 = min(w, Int(rawX1.rounded()))
        let y1 = min(h, Int(rawY1.rounded()))
        guard x1 > x0 + 4, y1 > y0 + 2 else { return [Float](repeating: 0, count: dim) }

        let st = max(1, (x1 - x0) / 160)
        var rVals: [Int] = []
        var gVals: [Int] = []
        var bVals: [Int] = []
        let estCount = ((y1 - y0) / st + 1) * ((x1 - x0) / st + 1)
        rVals.reserveCapacity(estCount)
        gVals.reserveCapacity(estCount)
        bVals.reserveCapacity(estCount)

        var y = y0
        while y < y1 {
            let rowBase = y * w
            var x = x0
            while x < x1 {
                let i = (rowBase + x) * 4
                rVals.append(Int(px[i]))
                gVals.append(Int(px[i + 1]))
                bVals.append(Int(px[i + 2]))
                x += st
            }
            y += st
        }
        guard !rVals.isEmpty else { return [Float](repeating: 0, count: dim) }

        let sr = rVals.sorted()
        let sg = gVals.sorted()
        let sb = bVals.sorted()
        let mid = rVals.count / 2
        let mr = sr[mid]
        let mg = sg[mid]
        let mb = sb[mid]

        var dists = [Float](repeating: 0, count: rVals.count)
        for k in 0..<rVals.count {
            let e0 = Float(rVals[k] - mr)
            let e1 = Float(gVals[k] - mg)
            let e2 = Float(bVals[k] - mb)
            dists[k] = e0 * e0 + e1 * e1 + e2 * e2
        }
        let sortedD = dists.sorted()
        let p90 = sortedD[min(sortedD.count - 1, Int(Double(sortedD.count) * 0.9))]
        let thr = max(Float(300.0), p90 * 0.7)

        var m = [Float](repeating: 0, count: dim)
        var n = [Float](repeating: 0, count: dim)
        let invW = Double(sgx) / Double(x1 - x0)
        let invH = Double(sgy) / Double(y1 - y0)
        var idx = 0
        y = y0
        while y < y1 {
            let cy = min(sgy - 1, Int(Double(y - y0) * invH))
            var x = x0
            while x < x1 {
                let cx = min(sgx - 1, Int(Double(x - x0) * invW))
                let c = cy * sgx + cx
                n[c] += 1
                if dists[idx] > thr { m[c] += 1 }
                idx += 1
                x += st
            }
            y += st
        }

        var mean: Float = 0
        for i in 0..<dim {
            if n[i] > 0 { m[i] /= n[i] }
            mean += m[i]
        }
        mean /= Float(dim)

        var normSq: Float = 0
        for i in 0..<dim {
            let d = m[i] - mean
            m[i] = d
            normSq += d * d
        }
        let norm = sqrt(normSq)
        if norm > 0 {
            let inv = 1.0 / norm
            for i in 0..<dim { m[i] *= inv }
        }
        return m
    }

    private func greenRatio(frame: RGBAFrameBuffer, x0: Double, y0: Double, x1: Double, y1: Double) -> Double {
        let w = frame.width, h = frame.height, px = frame.pixels
        let xs = max(0, Int(x0.rounded())), xe = min(w, Int(x1.rounded()))
        let ys = max(0, Int(y0.rounded())), ye = min(h, Int(y1.rounded()))
        guard xe > xs, ye > ys, px.count >= w * h * 4 else { return 0 }
        var t = 0, c = 0
        px.withUnsafeBufferPointer { buf in
            guard let ptr = buf.baseAddress else { return }
            var y = ys
            while y < ye {
                let rowBase = y * w
                var x = xs
                while x < xe {
                    let i = (rowBase + x) * 4
                    let r = Int(ptr[i]), g = Int(ptr[i + 1]), b = Int(ptr[i + 2])
                    t += 1
                    // Tolerates ReplayKit YUV 4:2:0 anti-aliasing & mild additive brightness lift on `#6cda46` checkmark green
                    if g > 110 && g - r > 32 && g - b > 40 && r < 205 { c += 1 }
                    x += 1
                }
                y += 1
            }
        }
        return t > 0 ? Double(c) / Double(t) : 0
    }

    /// Measures average RGB standard deviation inside a slot ROI to distinguish rich brawler portraits
    /// from flat/gradient empty blue/red boxes or loading shimmers (eliminates random ghost picks).
    private func slotColorStdDev(frame: RGBAFrameBuffer, x0: Double, y0: Double, x1: Double, y1: Double) -> Double {
        let w = frame.width, h = frame.height, px = frame.pixels
        let xs = max(0, Int(x0.rounded())), xe = min(w, Int(x1.rounded()))
        let ys = max(0, Int(y0.rounded())), ye = min(h, Int(y1.rounded()))
        guard xe > xs + 4, ye > ys + 4, px.count >= w * h * 4 else { return 0 }
        let stepX = max(2, (xe - xs) / 14)
        let stepY = max(2, (ye - ys) / 14)
        var n = 0.0
        var sr = 0.0, sg = 0.0, sb = 0.0
        var sr2 = 0.0, sg2 = 0.0, sb2 = 0.0
        px.withUnsafeBufferPointer { buf in
            guard let ptr = buf.baseAddress else { return }
            var y = ys
            while y < ye {
                let rowBase = y * w
                var x = xs
                while x < xe {
                    let i = (rowBase + x) * 4
                    let r = Double(ptr[i]), g = Double(ptr[i + 1]), b = Double(ptr[i + 2])
                    sr += r; sg += g; sb += b
                    sr2 += r * r; sg2 += g * g; sb2 += b * b
                    n += 1
                    x += stepX
                }
                y += stepY
            }
        }
        guard n > 4 else { return 0 }
        let vr = max(0.0, sr2 / n - (sr / n) * (sr / n))
        let vg = max(0.0, sg2 / n - (sg / n) * (sg / n))
        let vb = max(0.0, sb2 / n - (sb / n) * (sb / n))
        return (sqrt(vr) + sqrt(vg) + sqrt(vb)) / 3.0
    }

    private func redBanRatio(frame: RGBAFrameBuffer, x0: Double, y0: Double, x1: Double, y1: Double) -> Double {
        let w = frame.width, h = frame.height, px = frame.pixels
        let xs = max(0, Int(x0.rounded())), xe = min(w, Int(x1.rounded()))
        let ys = max(0, Int(y0.rounded())), ye = min(h, Int(y1.rounded()))
        guard xe > xs, ye > ys, px.count >= w * h * 4 else { return 0 }
        var t = 0, c = 0
        px.withUnsafeBufferPointer { buf in
            guard let ptr = buf.baseAddress else { return }
            var y = ys
            while y < ye {
                let rowBase = y * w
                var x = xs
                while x < xe {
                    let i = (rowBase + x) * 4
                    let r = Int(ptr[i]), g = Int(ptr[i + 1]), b = Int(ptr[i + 2])
                    t += 1
                    if r > 185 && g < 92 && b < 102 && (r - g) > 95 { c += 1 }
                    x += 1
                }
                y += 1
            }
        }
        return t > 0 ? Double(c) / Double(t) : 0
    }

    private func readHeader(frame: RGBAFrameBuffer, X: (Double) -> Double, Y: (Double) -> Double) -> (gelb: Double, schrift: Double) {
        let w = frame.width, h = frame.height, px = frame.pixels
        let ys = max(0, Int(Y(32).rounded())), ye = min(h, Int(Y(100).rounded()))
        let xs = max(0, Int(X(12).rounded())), xe = min(w, Int(X(560).rounded()))
        var t = 0, ge = 0, sc = 0
        var yellowAt = Set<Int>()
        var y = ys
        while y < ye {
            var x = xs
            while x < xe {
                let j = (y * w + x) * 4
                let r0 = Int(px[j]), g0 = Int(px[j + 1]), b0 = Int(px[j + 2])
                t += 1
                if r0 > 200 && g0 > 150 && b0 < 90 && r0 - b0 > 130 {
                    ge += 1
                    yellowAt.insert((x - xs) * 11 / max(1, xe - xs))
                } else if min(r0, min(g0, b0)) > 215 || (r0 > 200 && g0 < 90 && b0 < 90) {
                    sc += 1
                }
                x += 2
            }
            y += 2
        }
        guard t > 0 else { return (0, 0) }
        // "BAN A BRAWLER" is long; a yellow emoji in the name of a player is not.
        return (yellowAt.count >= 4 ? Double(ge) / Double(t) : 0, Double(sc) / Double(t))
    }

    /// Exact port of `banZiffer` (Build 639) for First Pick detection during Ban Phase.
    private func readBanZiffer(frame: RGBAFrameBuffer, X: (Double) -> Double, Y: (Double) -> Double, y0: Double) -> Double? {
        let w = frame.width, h = frame.height, px = frame.pixels
        func isWhite(_ gx: Int, _ gy: Int) -> Bool {
            let x = Int(X(Double(gx)).rounded()), y = Int(Y(Double(gy)).rounded())
            guard x >= 0, y >= 0, x < w, y < h else { return false }
            let j = (y * w + x) * 4
            return min(px[j], min(px[j + 1], px[j + 2])) > 200
        }
        func isDark(_ gx: Int, _ gy: Int) -> Bool {
            let x = Int(X(Double(gx)).rounded()), y = Int(Y(Double(gy)).rounded())
            guard x >= 0, y >= 0, x < w, y < h else { return false }
            let j = (y * w + x) * 4
            return max(px[j], max(px[j + 1], px[j + 2])) < 100
        }

        let ya = Int(y0 + 135), yb = Int(y0 + 210)
        var cols: [Int] = []
        for gx in 600..<770 {
            var white = 0, dark = 0
            for gy in ya..<yb {
                if isWhite(gx, gy) { white += 1 } else if isDark(gx, gy) { dark += 1 }
            }
            // Columns through the digit itself count too, otherwise the box splits into two narrow halves (Build 868)
            let n = Double(white) / Double(yb - ya), d = Double(dark) / Double(yb - ya)
            if n > 0.35 || (n > 0.14 && n + d > 0.65) { cols.append(gx) }
        }
        guard !cols.isEmpty else { return nil }

        var runs: [(Int, Int)] = []
        var a = cols[0], pv = a
        for c in cols.dropFirst() {
            if c != pv + 1 { runs.append((a, pv)); a = c }
            pv = c
        }
        runs.append((a, pv))
        guard let bx = runs.max(by: { ($0.1 - $0.0) < ($1.1 - $1.0) }), bx.1 - bx.0 >= 35 else { return nil }

        let cx = Double(bx.0 + bx.1) / 2.0
        let cy = Double(ya + yb) / 2.0

        var darkSet = Set<Int>()
        let stride = 1000
        for gy in (ya - 10)..<(yb + 10) {
            for gx in bx.0...bx.1 where isDark(gx, gy) {
                darkSet.insert(gy * stride + gx)
            }
        }

        var seen = Set<Int>()
        var bestComp: [(Int, Int)]?
        var bestDist = Double.greatestFiniteMagnitude

        for key in darkSet where !seen.contains(key) {
            var comp: [(Int, Int)] = []
            var stack = [key]
            seen.insert(key)
            while let q = stack.popLast() {
                let qy = q / stride, qx = q % stride
                comp.append((qx, qy))
                for (dx, dy) in [(1, 0), (-1, 0), (0, 1), (0, -1)] {
                    let nk = (qy + dy) * stride + (qx + dx)
                    if darkSet.contains(nk) && !seen.contains(nk) {
                        seen.insert(nk)
                        stack.append(nk)
                    }
                }
            }
            guard comp.count >= 25 else { continue }
            var x0c = Int.max, x1c = -1, sx = 0.0, sy = 0.0
            for c in comp {
                x0c = min(x0c, c.0); x1c = max(x1c, c.0)
                sx += Double(c.0); sy += Double(c.1)
            }
            if x0c <= bx.0 || x1c >= bx.1 { continue }
            let dd = pow(sx / Double(comp.count) - cx, 2) + pow(sy / Double(comp.count) - cy, 2)
            if dd < bestDist {
                bestDist = dd
                bestComp = comp
            }
        }

        guard let comp = bestComp else { return nil }
        var compSet = Set<Int>()
        var zx0 = Int.max, zx1 = -1, zy0 = Int.max, zy1 = -1
        for c in comp {
            compSet.insert(c.1 * stride + c.0)
            zx0 = min(zx0, c.0); zx1 = max(zx1, c.0)
            zy0 = min(zy0, c.1); zy1 = max(zy1, c.1)
        }
        let zw = zx1 - zx0 + 1, zh = zy1 - zy0 + 1
        guard zh >= 15, zw >= 6 else { return nil }

        var t = 0, cnt = 0
        let gyStart = zy0 + Int(Double(zh) * 0.55)
        let gyEnd = zy0 + Int(Double(zh) * 0.8)
        let gxEnd = zx0 + Int(Double(zw) * 0.3)
        if gyStart <= gyEnd && zx0 <= gxEnd {
            for gy in gyStart...gyEnd {
                for gx in zx0...gxEnd {
                    t += 1
                    if compSet.contains(gy * stride + gx) { cnt += 1 }
                }
            }
        }
        return t > 0 ? Double(cnt) / Double(t) : nil
    }

    /// Exact port of `ziffer` in `live-kern.js` (line 392): detects digit 5 (Blue FP) vs 6 (Red FP) in Pick Phase.
    private func readPickDigit5Or6(frame: RGBAFrameBuffer, X: (Double) -> Double, Y: (Double) -> Double) -> Int? {
        let w = frame.width, h = frame.height, px = frame.pixels
        let x0 = max(0, Int(X(655).rounded())), x1 = min(w, Int(X(715).rounded()))
        let y0 = max(0, Int(Y(700).rounded())), y1 = min(h, Int(Y(760).rounded()))
        guard x1 > x0, y1 > y0 else { return nil }

        var ptsCount = 0
        var minx = Int.max, maxx = -1, miny = Int.max, maxy = -1
        for y in y0..<y1 {
            for x in x0..<x1 {
                let j = (y * w + x) * 4
                if min(px[j], min(px[j + 1], px[j + 2])) > 175 {
                    ptsCount += 1
                    minx = min(minx, x); maxx = max(maxx, x)
                    miny = min(miny, y); maxy = max(maxy, y)
                }
            }
        }

        let totalBoxPixels = max(1, (x1 - x0) * (y1 - y0))
        let whiteRatio = Double(ptsCount) / Double(totalBoxPixels)

        // When Blue Row 3 becomes the ACTIVE picking row (Pick 5 or Pick 6), its badge inverts to a WHITE box
        // with a BLACK digit (`whiteRatio > 0.45`). Never misread a black '5' on white as a white '6' on dark —
        // delegate to `readBanZiffer` (dark-on-white detector)!
        if whiteRatio > 0.45 {
            if let zb3 = readBanZiffer(frame: frame, X: X, Y: Y, y0: Self.zeile[2]) {
                if zb3 >= 0.70 { return 6 }
                if zb3 <= 0.55 { return 5 }
            }
            return nil
        }

        let bw = maxx - minx + 1
        let bh = maxy - miny + 1
        guard ptsCount >= 40, whiteRatio >= 0.05, bw >= 6, bh >= 10, Double(bh) <= Double(y1 - y0) * 0.92 else {
            return nil
        }

        var t = 0, c = 0
        var yy = Double(miny) + Double(bh) * 0.55
        let yyEnd = Double(miny) + Double(bh) * 0.72
        let xxEnd = Double(minx) + Double(bw) * 0.35
        while yy < yyEnd {
            var xx = Double(minx)
            while xx < xxEnd {
                let ix = Int(xx.rounded()), iy = Int(yy.rounded())
                if ix >= 0 && iy >= 0 && ix < w && iy < h {
                    let j2 = (iy * w + ix) * 4
                    t += 1
                    if min(px[j2], min(px[j2 + 1], px[j2 + 2])) > 175 { c += 1 }
                }
                xx += 1
            }
            yy += 1
        }
        guard t > 0 else { return nil }
        let q = Double(c) / Double(t)
        if q > 0.6 { return 6 }
        if q < 0.3 { return 5 }
        return nil
    }

    /// Exact port of `lvModusFarbe` (Build 651) from `live-ui.js`:
    /// Majority vote (>= 2 probe points) over HSL hue of the map header box.
    static func detectModeFromColors(_ colors: [(Double, Double, Double)], minVotes: Int = 2) -> String? {
        var counts: [String: Int] = [:]
        var bestMode: String?
        for c in colors {
            if let mode = singleModeColor(r: c.0, g: c.1, b: c.2) {
                let next = (counts[mode] ?? 0) + 1
                counts[mode] = next
                if bestMode == nil || next > (counts[bestMode!] ?? 0) {
                    bestMode = mode
                }
            }
        }
        if let best = bestMode, (counts[best] ?? 0) >= minVotes {
            return best
        }
        return nil
    }

    private static func singleModeColor(r r0: Double, g g0: Double, b b0: Double) -> String? {
        let r = r0 / 255.0, g = g0 / 255.0, b = b0 / 255.0
        let mx = max(r, max(g, b))
        let mn = min(r, min(g, b))
        let d = mx - mn
        let l = (mx + mn) / 2.0
        if d < 0.25 || l < 0.2 || l > 0.85 { return nil }

        var h: Double
        if mx == r {
            h = ((g - b) / d).truncatingRemainder(dividingBy: 6.0)
            if h < 0 { h += 6.0 }
        } else if mx == g {
            h = (b - r) / d + 2.0
        } else {
            h = (r - g) / d + 4.0
        }
        h *= 60.0

        // Darker pure red is the enemy panel (158, 12, 0), not the Hot Zone header
        if h >= 335 || h < 10 { return r0 < 190 && b0 < 40 ? nil : "HOTZONE" }
        if h >= 15 && h < 45 { return "KNOCKOUT" }
        if h >= 255 && h < 287 { return "GEMGRAB" }
        if h >= 288 && h < 330 { return "HEIST" }
        if h >= 178 && h < 206 { return "BOUNTY" }
        if h >= 210 && h < 246 { return "BRAWLBALL" }
        return nil
    }
}
