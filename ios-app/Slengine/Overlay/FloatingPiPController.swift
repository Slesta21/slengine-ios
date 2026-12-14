import AVFoundation
import AVKit
import CoreMedia
import CoreVideo
import SwiftUI
import UIKit

/// Renders a 1:1 Slesdrafts Slengine ("Klar") HUD — complete with:
/// - Real Brawl Stars Map Thumbnail card (`.lvkopf.lvk2`) + Mode + explicit check-icon `Map erkannt` badge
/// - Integrated Blue-vs-Red Win Chance bar (`.lvsb`)
/// - Compact Live Draft Board (`.lvpbrett`) with real Brawler portraits & Ban icons
/// - Signature pure-white `#1 PICK` hero card (`.lvb1`) with portrait, reasons & `DANACH` icons
/// - 4-column Top-4 Alternatives row (`.lvbs`) with portraits & win-chance bars
@MainActor
final class FloatingPiPController: NSObject, ObservableObject {
    @Published private(set) var isPiPActive: Bool = false
    @Published private(set) var isPiPPossible: Bool = false
    @Published var isCompactMode: Bool = UserDefaults.standard.bool(forKey: "slengine.pip.compact.v1") {
        didSet {
            UserDefaults.standard.set(isCompactMode, forKey: "slengine.pip.compact.v1")
            renderAndEnqueueFrame()
        }
    }
    @Published var isAutoPiPEnabled: Bool = true {
        didSet {
            pipController?.canStartPictureInPictureAutomaticallyFromInline = isAutoPiPEnabled
        }
    }

    let displayLayer = AVSampleBufferDisplayLayer()

    private var pipController: AVPictureInPictureController?
    private var heartbeatTimer: Timer?
    private var animationTimer: Timer?
    private var newDraftAnimStart: CFTimeInterval = 0
    private var pickChangeAnimStart: CFTimeInterval = 0
    private var gradeToastStart: CFTimeInterval = 0
    private var gradeToastKey: String?
    private var gradeToastGrade: PickGrade?
    private var gradeToastDelta: Double?
    private var knownGradedKeys: Set<String> = []
    private var lastAnimatedMapKey: String?
    private var lastAnimatedPickCount: Int = 0
    private var lastTopPickKey: String?
    private var currentPayload: LiveBridgePayload = .statusOnly(
        isActive: false,
        text: "Starte Live-Erkennung & wechsle zu Brawl Stars"
    )
    private var frameIndex: Int64 = 0
    /// Reusable IOSurface-backed pixel buffer pool (eliminates ~15–30 MB/s CVPixelBuffer allocation churn during PiP animations!)
    private var pixelBufferPool: CVPixelBufferPool?
    private var pixelBufferPoolSize: CGSize = .zero
    private let sharedColorSpace: CGColorSpace = CGColorSpace(name: CGColorSpace.sRGB) ?? CGColorSpaceCreateDeviceRGB()
    /// Dynamic HD overlay canvas: Compact-by-default 800×456 Standard or ultra-slim 800×280 Mini.
    var currentRenderSize: CGSize {
        isCompactMode ? CGSize(width: 800, height: 280) : CGSize(width: 800, height: 456)
    }
    private var isSetupDone = false

    override init() {
        super.init()
        displayLayer.videoGravity = .resizeAspect
        displayLayer.backgroundColor = UIColor.black.cgColor
    }

    func setupIfNeeded() {
        guard !isSetupDone else { return }
        isSetupDone = true

        configureAudioSession()

        guard AVPictureInPictureController.isPictureInPictureSupported() else {
            isPiPPossible = false
            return
        }

        let source = AVPictureInPictureController.ContentSource(
            sampleBufferDisplayLayer: displayLayer,
            playbackDelegate: self
        )
        let controller = AVPictureInPictureController(contentSource: source)
        controller.delegate = self
        controller.requiresLinearPlayback = true
        controller.canStartPictureInPictureAutomaticallyFromInline = isAutoPiPEnabled
        self.pipController = controller
        self.isPiPPossible = controller.isPictureInPicturePossible

        renderAndEnqueueFrame()
        startHeartbeat()
    }

    /// Latest `eloSummaryText`, 4-outcome stakes `[e20, e21, e12, e02]`, expected ELO, and language supplied by the main app.
    var activeEloSummaryText: String?
    var activeEloStakes: [Int]?
    var activeExpectedElo: Int?
    var activeEnglish: Bool = false

    /// Keeps a completed 6-pick Draft Endscreen visible during the entire match until a brand-new draft starts or user resets!
    private var stickyFinishedTimestamp: CFTimeInterval = 0
    /// Timestamp of the last live draft frame so brief (~1–2s) screen brightness flashes never flicker the HUD!
    private var lastLiveDraftTimestamp: CFTimeInterval = 0

    func clearStickyEndscreen() {
        stickyFinishedTimestamp = 0
        lastLiveDraftTimestamp = 0
    }

    func update(payload: LiveBridgePayload) {
        let now = CACurrentMediaTime()
        let isHoldingFinished = (currentPayload.phase == "finished" || (currentPayload.bluePicks.count + currentPayload.redPicks.count) >= 6) && stickyFinishedTimestamp > 0

        // KEEP FINISHED DRAFT VISIBLE UNTIL A BRAND-NEW DRAFT STARTS!
        // 1) Never let a waiting / in-match status ping (`isDraftScreen == false`) wipe a finished draft.
        if !payload.isDraftScreen && isHoldingFinished {
            return
        }
        // 2) Never let an unresolved "Lese Mapname …" preview wipe a finished draft.
        if !payload.mapRecognized && isHoldingFinished {
            return
        }
        // 3) Never let a fading Prep/Loadout screen on the SAME map with fewer picks wipe a finished draft!
        //    Only release the finished draft when a NEW map starts OR a genuine new Ban Phase starts!
        let incomingPicks = payload.bluePicks.count + payload.redPicks.count
        if payload.isDraftScreen && isHoldingFinished {
            let sameMap = (payload.mapKey == currentPayload.mapKey)
            if sameMap && payload.phase != "ban" && incomingPicks < 6 {
                return
            }
        }
        // Hold active draft HUD steady across brief (< 5.5 s) screen flashes / brightness spikes!
        if !payload.isDraftScreen && payload.isBroadcastActive && currentPayload.isDraftScreen && lastLiveDraftTimestamp > 0 {
            if now - lastLiveDraftTimestamp < 5.5 {
                return
            }
        }
        if payload.isDraftScreen {
            lastLiveDraftTimestamp = now
            if payload.phase == "finished" || incomingPicks >= 6 {
                stickyFinishedTimestamp = now
            } else if payload.phase == "ban" || payload.mapKey != currentPayload.mapKey {
                stickyFinishedTimestamp = 0
            }
        }

        let prevMap = lastAnimatedMapKey
        let prevPicks = lastAnimatedPickCount
        let newPicks = payload.bluePicks.count + payload.redPicks.count

        // Trigger official Slesdrafts "NEUER DRAFT" entrance animation (~2.6 s) on new map or fresh draft reset
        if payload.isDraftScreen, let mk = payload.mapKey, !mk.isEmpty {
            let isNewMap = (prevMap != mk)
            let isFreshReset = (prevPicks > 0 && newPicks == 0)
            if isNewMap || isFreshReset {
                lastAnimatedMapKey = mk
                triggerNewDraftAnimation()
            }
            lastAnimatedPickCount = newPicks
        } else if !payload.isDraftScreen {
            lastAnimatedPickCount = 0
        }

        // Trigger smooth pick-change micro-animation when #1 pick updates mid-draft
        if let newTop = payload.topPickKey, newTop != lastTopPickKey {
            lastTopPickKey = newTop
            triggerPickMicroAnimation()
        }

        // Trigger crisp 2.2 s chess-grade toast whenever a new pick receives its grade!
        let currentGradeKeys = Set(payload.pickGrades.keys)
        if currentGradeKeys.isEmpty {
            knownGradedKeys.removeAll()
        } else {
            let newlyGraded = currentGradeKeys.subtracting(knownGradedKeys)
            if let freshKey = newlyGraded.first, let freshGrade = payload.pickGrades[freshKey] {
                gradeToastKey = freshKey
                gradeToastGrade = freshGrade
                gradeToastDelta = payload.pickDeltas[freshKey]
                triggerGradeToastAnimation()
            }
            knownGradedKeys = currentGradeKeys
        }

        currentPayload = payload

        // Prefetch all brawler portraits AND map thumbnail so every icon renders immediately
        let keys = payload.allReferencedBrawlerKeys
        if !keys.isEmpty {
            BrawlerPortraitCache.shared.prefetch(keys: keys) { [weak self] in
                self?.renderAndEnqueueFrame()
            }
        }
        if let mapKey = payload.mapKey, !mapKey.isEmpty {
            BrawlerPortraitCache.shared.prefetchMap(key: mapKey) { [weak self] in
                self?.renderAndEnqueueFrame()
            }
        }
        if shouldKeepAnimatingLive {
            startOverlayAnimationLoop()
        }
        renderAndEnqueueFrame()
    }

    /// True while a live draft is actively picking/banning or hovering so subtle blinking/breathing animations run smoothly.
    private var shouldKeepAnimatingLive: Bool {
        currentPayload.isDraftScreen && (
            currentPayload.phase == "pick"
            || currentPayload.phase == "ban"
            || currentPayload.hoveringBlue != nil
            || currentPayload.hoveringRed != nil
        )
    }

    /// Smooth `0.0...1.0` sine wave for live blinking hover & active-turn breathing animations.
    private func livePulse(speed: Double = 4.5) -> CGFloat {
        CGFloat(0.5 + 0.5 * sin(CACurrentMediaTime() * speed))
    }

    func refreshEloOverlay(_ summary: String?, stakes: [Int]? = nil, expectedElo: Int? = nil) {
        activeEloSummaryText = summary
        if let stakes, stakes.count == 4 {
            activeEloStakes = stakes
        } else if summary == nil {
            activeEloStakes = nil
        }
        activeExpectedElo = expectedElo
        renderAndEnqueueFrame()
    }

    /// Runs a smooth 20 FPS CoreGraphics entrance animation for 2.6 seconds (exact `LV.neuT < 2600` duration)
    /// inside the floating PiP video window whenever a new draft is recognized.
    func triggerNewDraftAnimation() {
        newDraftAnimStart = CACurrentMediaTime()
        animationTimer?.invalidate()
        animationTimer = Timer.scheduledTimer(withTimeInterval: 0.05, repeats: true) { [weak self] timer in
            Task { @MainActor in
                guard let self else {
                    timer.invalidate()
                    return
                }
                let elapsed = CACurrentMediaTime() - self.newDraftAnimStart
                self.renderAndEnqueueFrame()
                if elapsed >= 2.65 {
                    timer.invalidate()
                    self.animationTimer = nil
                }
            }
        }
    }

    /// Crisp 0.55 s micro-animation pulse when the #1 recommendation changes.
    private func triggerPickMicroAnimation() {
        pickChangeAnimStart = CACurrentMediaTime()
        startOverlayAnimationLoop()
    }

    /// 2.2 s chess-style grade toast overlay (`!! BRILLANT +4,2P`, `? FEHLER -6,1P`, etc.) when a pick locks in.
    private func triggerGradeToastAnimation() {
        gradeToastStart = CACurrentMediaTime()
        startOverlayAnimationLoop()
    }

    private func startOverlayAnimationLoop() {
        guard animationTimer == nil else { return }
        // Smooth ~8 FPS breathing/blink cadence (cuts CVPixelBuffer allocation churn by 50% so PiP never stalls!)
        animationTimer = Timer.scheduledTimer(withTimeInterval: 0.125, repeats: true) { [weak self] timer in
            Task { @MainActor in
                guard let self else {
                    timer.invalidate()
                    return
                }
                let now = CACurrentMediaTime()
                let newDraftActive = self.newDraftAnimStart > 0 && (now - self.newDraftAnimStart) < 2.65
                let pickPulseActive = self.pickChangeAnimStart > 0 && (now - self.pickChangeAnimStart) < 0.60
                let toastActive = self.gradeToastStart > 0 && (now - self.gradeToastStart) < 2.25
                let liveAnimActive = self.shouldKeepAnimatingLive
                self.renderAndEnqueueFrame()
                if !newDraftActive && !pickPulseActive && !toastActive && !liveAnimActive {
                    timer.invalidate()
                    self.animationTimer = nil
                }
            }
        }
    }

    func togglePiP() {
        setupIfNeeded()
        configureAudioSession()
        renderAndEnqueueFrame()

        guard let pip = pipController else { return }
        if pip.isPictureInPictureActive {
            pip.stopPictureInPicture()
        } else {
            pip.startPictureInPicture()
        }
    }

    private func configureAudioSession() {
        do {
            let session = AVAudioSession.sharedInstance()
            try session.setCategory(.playback, mode: .moviePlayback, options: [.mixWithOthers])
            try session.setActive(true)
        } catch {
            // Non-fatal
        }
    }

    private func startHeartbeat() {
        heartbeatTimer?.invalidate()
        heartbeatTimer = Timer.scheduledTimer(withTimeInterval: 1.5, repeats: true) { [weak self] _ in
            Task { @MainActor in
                guard let self else { return }
                if let possible = self.pipController?.isPictureInPicturePossible {
                    self.isPiPPossible = possible
                }
                // Only push idle heartbeat frames when PiP is actually active or animating (saves CPU/battery in menus!)
                if self.isPiPActive || self.shouldKeepAnimatingLive || self.currentPayload.isBroadcastActive {
                    self.renderAndEnqueueFrame()
                }
            }
        }
    }

    // MARK: - HUD Frame Rendering -> CVPixelBuffer -> CMSampleBuffer

    private func renderAndEnqueueFrame() {
        let renderer = displayLayer.sampleBufferRenderer
        if renderer.status == .failed {
            renderer.flush()
        }
        guard renderer.isReadyForMoreMediaData else { return }
        guard let pixelBuffer = renderHUDPixelBuffer(payload: currentPayload) else { return }
        guard let sampleBuffer = makeSampleBuffer(from: pixelBuffer) else { return }
        renderer.enqueue(sampleBuffer)
    }

    private func ensurePixelBufferPool(width: Int, height: Int) -> CVPixelBufferPool? {
        let targetSize = CGSize(width: width, height: height)
        if let existing = pixelBufferPool, pixelBufferPoolSize == targetSize {
            return existing
        }
        let poolAttrs: [String: Any] = [
            kCVPixelBufferPoolMinimumBufferCountKey as String: 3
        ]
        let pbAttrs: [String: Any] = [
            kCVPixelBufferPixelFormatTypeKey as String: Int(kCVPixelFormatType_32BGRA),
            kCVPixelBufferWidthKey as String: width,
            kCVPixelBufferHeightKey as String: height,
            kCVPixelBufferCGImageCompatibilityKey as String: true,
            kCVPixelBufferCGBitmapContextCompatibilityKey as String: true,
            kCVPixelBufferIOSurfacePropertiesKey as String: [String: Any]()
        ]
        var createdPool: CVPixelBufferPool?
        let status = CVPixelBufferPoolCreate(
            kCFAllocatorDefault,
            poolAttrs as CFDictionary,
            pbAttrs as CFDictionary,
            &createdPool
        )
        guard status == kCVReturnSuccess, let pool = createdPool else { return nil }
        pixelBufferPool = pool
        pixelBufferPoolSize = targetSize
        return pool
    }

    private func renderHUDPixelBuffer(payload: LiveBridgePayload) -> CVPixelBuffer? {
        let size = currentRenderSize
        let width = Int(size.width)
        let height = Int(size.height)

        var pixelBufferOut: CVPixelBuffer?
        if let pool = ensurePixelBufferPool(width: width, height: height) {
            let status = CVPixelBufferPoolCreatePixelBuffer(kCFAllocatorDefault, pool, &pixelBufferOut)
            if status != kCVReturnSuccess {
                pixelBufferOut = nil
            }
        }
        if pixelBufferOut == nil {
            let attrs: [String: Any] = [
                kCVPixelBufferCGImageCompatibilityKey as String: true,
                kCVPixelBufferCGBitmapContextCompatibilityKey as String: true,
                kCVPixelBufferIOSurfacePropertiesKey as String: [String: Any]()
            ]
            let status = CVPixelBufferCreate(
                kCFAllocatorDefault,
                width,
                height,
                kCVPixelFormatType_32BGRA,
                attrs as CFDictionary,
                &pixelBufferOut
            )
            guard status == kCVReturnSuccess else { return nil }
        }
        guard let pixelBuffer = pixelBufferOut else { return nil }

        CVPixelBufferLockBaseAddress(pixelBuffer, [])
        defer { CVPixelBufferUnlockBaseAddress(pixelBuffer, []) }

        guard let baseAddress = CVPixelBufferGetBaseAddress(pixelBuffer) else { return nil }
        let bytesPerRow = CVPixelBufferGetBytesPerRow(pixelBuffer)
        let bitmapInfo = CGBitmapInfo.byteOrder32Little.rawValue | CGImageAlphaInfo.premultipliedFirst.rawValue

        guard let ctx = CGContext(
            data: baseAddress,
            width: width,
            height: height,
            bitsPerComponent: 8,
            bytesPerRow: bytesPerRow,
            space: sharedColorSpace,
            bitmapInfo: bitmapInfo
        ) else { return nil }

        ctx.translateBy(x: 0, y: CGFloat(height))
        ctx.scaleBy(x: 1, y: -1)

        UIGraphicsPushContext(ctx)
        if isCompactMode {
            drawCompactSlesdraftsOverlay(in: CGRect(x: 0, y: 0, width: width, height: height), payload: payload)
        } else {
            drawSlesdraftsOverlay(in: CGRect(x: 0, y: 0, width: width, height: height), payload: payload)
        }
        drawGradeToastOverlayIfActive(in: CGRect(x: 0, y: 0, width: width, height: height))
        UIGraphicsPopContext()

        return pixelBuffer
    }

    // MARK: - 1:1 Slesdrafts Slengine ("Klar") Canvas Renderer

    private func drawSlesdraftsOverlay(in rect: CGRect, payload: LiveBridgePayload) {
        let cBlack = UIColor.black
        let cSurface = UIColor(red: 0.047, green: 0.047, blue: 0.047, alpha: 1.0)    // #0c0c0c
        let cElevated = UIColor(red: 0.095, green: 0.095, blue: 0.10, alpha: 1.0)    // #181818
        let cHairline = UIColor(white: 1.0, alpha: 0.12)
        let cHairlineStrong = UIColor(white: 1.0, alpha: 0.20)
        let cWhite = UIColor(red: 0.98, green: 0.98, blue: 0.98, alpha: 1.0)         // #fafafa
        let cInk = UIColor(red: 0.04, green: 0.04, blue: 0.04, alpha: 1.0)           // #0a0a0a
        let cDarkMuted = UIColor(red: 0.32, green: 0.32, blue: 0.36, alpha: 1.0)     // #52525b
        let cLightMuted = UIColor(red: 0.63, green: 0.63, blue: 0.67, alpha: 1.0)    // #a1a1aa
        let cSubtle = UIColor(red: 0.44, green: 0.44, blue: 0.48, alpha: 1.0)        // #71717a
        let cGreen = UIColor(red: 0.243, green: 0.812, blue: 0.557, alpha: 1.0)      // #3ecf8e
        let cGreenDark = UIColor(red: 0.082, green: 0.576, blue: 0.361, alpha: 1.0)  // #15935c
        let cBlue = UIColor(red: 0.357, green: 0.616, blue: 1.0, alpha: 1.0)         // #5b9dff
        let cRed = UIColor(red: 1.0, green: 0.420, blue: 0.506, alpha: 1.0)          // #ff6b81
        let cRedDark = UIColor(red: 0.816, green: 0.227, blue: 0.341, alpha: 1.0)    // #d03a57
        let cYellow = UIColor(red: 1.0, green: 0.788, blue: 0.302, alpha: 1.0)       // #ffc94d

        cBlack.setFill()
        UIRectFill(rect)

        let pad: CGFloat = 10
        let innerW = rect.width - pad * 2
        let rightAlign = NSMutableParagraphStyle()
        rightAlign.alignment = .right
        let centerStyle = NSMutableParagraphStyle()
        centerStyle.alignment = .center
        let slowPulse = livePulse(speed: 3.4)
        let eng = payload.english ?? activeEnglish

        let animElapsed = CACurrentMediaTime() - newDraftAnimStart
        let isNewDraftAnim = newDraftAnimStart > 0 && animElapsed >= 0 && animElapsed < 2.6
        let slideProgress = isNewDraftAnim ? min(1.0, animElapsed / 0.42) : 1.0
        let easedSlide = 1.0 - pow(1.0 - slideProgress, 3.0)
        let entryOffsetY = CGFloat((1.0 - easedSlide) * 10.0)
        let pulseAlpha = isNewDraftAnim ? CGFloat(0.55 + 0.45 * sin(animElapsed * 7.5)) : 0.0

        // ── 1) SINGLE COMPACT HEADER CARD (y: 10..74, h: 64): Map Thumb + Map Name + Big Win Bar + LIVE ──
        let headerCard = CGRect(x: pad, y: 10 + entryOffsetY * 0.4, width: innerW, height: 64)
        let headerStroke = isNewDraftAnim ? cGreen.withAlphaComponent(0.45 + 0.45 * pulseAlpha) : cHairline
        drawRoundedCard(headerCard, radius: 15, fill: cSurface, stroke: headerStroke)

        let mode = payload.modeKey.flatMap { GameMode(rawValue: $0) }
        let modeColor = mode.map { uiColor(hex: $0.accentHex) } ?? cSubtle

        // Crisp Map Thumbnail on far left (`44 × 52`)
        let thumbRect = CGRect(x: headerCard.minX + 8, y: headerCard.minY + 6, width: 44, height: 52)
        drawMapThumbnail(mapKey: payload.mapKey, modeColor: modeColor, in: thumbRect)

        // Rightmost Status Pill (`LIVE` / `RECHNET` / `NEUER DRAFT`)
        let statusPillW: CGFloat = isNewDraftAnim ? 132 : 96
        let statusPillRect = CGRect(x: headerCard.maxX - statusPillW - 10, y: headerCard.midY - 15, width: statusPillW, height: 30)
        let statusColor: UIColor
        let statusLabel: String
        if isNewDraftAnim {
            statusColor = cGreen
            statusLabel = eng ? "NEW DRAFT" : "NEUER DRAFT"
        } else if payload.isEvaluating {
            statusColor = cYellow
            statusLabel = eng ? "CALC…" : "RECHNET"
        } else if payload.isDraftScreen {
            statusColor = cGreen
            statusLabel = "LIVE"
        } else if payload.isBroadcastActive {
            statusColor = cYellow
            statusLabel = eng ? "WAITING" : "WARTET"
        } else {
            statusColor = cSubtle
            statusLabel = eng ? "READY" : "BEREIT"
        }
        let pillFill = isNewDraftAnim ? cGreen.withAlphaComponent(0.20 + 0.14 * pulseAlpha) : cElevated
        drawRoundedCard(statusPillRect, radius: 15, fill: pillFill, stroke: statusColor.withAlphaComponent(isNewDraftAnim ? 0.9 : 0.55))
        let dotAlpha: CGFloat = payload.isDraftScreen ? (0.45 + 0.55 * slowPulse) : 1.0
        statusColor.withAlphaComponent(dotAlpha).setFill()
        UIBezierPath(ovalIn: CGRect(x: statusPillRect.minX + 10, y: statusPillRect.midY - 4, width: 8, height: 8)).fill()
        (statusLabel as NSString).draw(
            in: CGRect(x: statusPillRect.minX + 22, y: statusPillRect.minY + 6.5, width: statusPillW - 26, height: 17),
            withAttributes: [
                .font: UIFont.systemFont(ofSize: 12, weight: .black),
                .foregroundColor: statusColor
            ]
        )

        // Big, clean Blue vs Red Win-Chance Bar in header center-right
        let clampedBlue = min(0.99, max(0.01, payload.blueWinChance))
        let bluePct = Int((clampedBlue * 100.0).rounded())
        let redPct = 100 - bluePct
        let winAreaRight = statusPillRect.minX - 14
        let winAreaW: CGFloat = 276
        let winAreaLeft = winAreaRight - winAreaW

        ("\(bluePct)%" as NSString).draw(
            in: CGRect(x: winAreaLeft, y: headerCard.midY - 15, width: 60, height: 30),
            withAttributes: [
                .font: UIFont.monospacedDigitSystemFont(ofSize: 23, weight: .black),
                .foregroundColor: cBlue
            ]
        )
        ("\(redPct)%" as NSString).draw(
            in: CGRect(x: winAreaRight - 60, y: headerCard.midY - 15, width: 60, height: 30),
            withAttributes: [
                .font: UIFont.monospacedDigitSystemFont(ofSize: 23, weight: .black),
                .foregroundColor: cRed,
                .paragraphStyle: rightAlign
            ]
        )
        let trackRect = CGRect(x: winAreaLeft + 62, y: headerCard.midY - 5, width: winAreaW - 124, height: 10)
        let blueW = max(10, trackRect.width * CGFloat(clampedBlue))
        cBlue.setFill()
        UIBezierPath(roundedRect: CGRect(x: trackRect.minX, y: trackRect.minY, width: blueW - 1.5, height: trackRect.height), cornerRadius: 5).fill()
        cRed.setFill()
        UIBezierPath(roundedRect: CGRect(x: trackRect.minX + blueW + 1.5, y: trackRect.minY, width: max(8, trackRect.width - blueW - 1.5), height: trackRect.height), cornerRadius: 5).fill()

        // Map Title + Clean Mode/Phase/FP Subtitle (left-center)
        let textX = thumbRect.maxX + 10
        let textW = max(120, winAreaLeft - textX - 10)
        let mapTitleText: String
        if let mn = payload.mapName, !mn.isEmpty {
            mapTitleText = mn
        } else if payload.isDraftScreen {
            mapTitleText = eng ? "Reading map …" : "Map wird gelesen …"
        } else {
            mapTitleText = "Slengine Live"
        }
        (mapTitleText as NSString).draw(
            in: CGRect(x: textX, y: headerCard.minY + 9, width: textW, height: 26),
            withAttributes: [
                .font: UIFont.systemFont(ofSize: 21, weight: .black),
                .foregroundColor: payload.mapName != nil ? cWhite : cLightMuted
            ]
        )

        var subX = textX
        if let modeImg = OfficialAssetLoader.shared.modeIcon(for: payload.modeKey) {
            modeImg.draw(in: CGRect(x: subX, y: headerCard.minY + 38, width: 16, height: 16))
            subX += 20
        }
        let fpShort = (payload.firstPick == "blau") ? (eng ? "Blue FP" : "Blau FP") : (eng ? "Red FP" : "Rot FP")
        let phaseShort: String
        switch payload.phase {
        case "ban": phaseShort = eng ? "Ban Phase" : "Ban-Phase"
        case "finished": phaseShort = eng ? "Draft done" : "Draft fertig"
        case "pick": phaseShort = "Pick \(min(6, payload.bluePicks.count + payload.redPicks.count + 1))/6"
        default: phaseShort = eng ? "Ready" : "Bereit"
        }
        let modeName = mode?.displayName.uppercased() ?? "RANKED"
        let subLine = payload.isDraftScreen ? "\(modeName) · \(phaseShort) · \(fpShort)" : modeName
        (subLine as NSString).draw(
            in: CGRect(x: subX, y: headerCard.minY + 38, width: max(80, winAreaLeft - subX - 8), height: 17),
            withAttributes: [
                .font: UIFont.systemFont(ofSize: 12.5, weight: .bold),
                .foregroundColor: modeColor
            ]
        )

        // ── 2) COMPACT 2-HALF SPLIT BODY (y: 82..446, h: 364): LEFT = BIG PICKS + BANS, RIGHT = #1 PICK + TOP 3 ──
        let bodyTop: CGFloat = 82 + entryOffsetY * 0.45
        let bodyH: CGFloat = rect.height - bodyTop - 10
        let colGap: CGFloat = 10
        let leftW: CGFloat = floor((innerW - colGap) * 0.525)
        let rightX: CGFloat = pad + leftW + colGap
        let rightW: CGFloat = innerW - leftW - colGap

        let blueFP = payload.firstPick == "blau"
        let blueBans = payload.blueBans.isEmpty ? Array(payload.bans.prefix(3)) : payload.blueBans
        let redBans = payload.redBans.isEmpty ? (payload.bans.count > 3 ? Array(payload.bans.dropFirst(3).prefix(3)) : []) : payload.redBans

        // Unified dark Draft Board card (`#0c0c0c`, Blue Top / Red Bottom, zero wasted space!)
        let unifiedBoardRect = CGRect(x: pad, y: bodyTop, width: leftW, height: bodyH)
        drawRoundedCard(unifiedBoardRect, radius: 16, fill: cSurface, stroke: cHairline)

        let rowH: CGFloat = floor(bodyH / 2.0)

        let blueRowRect = CGRect(x: unifiedBoardRect.minX, y: unifiedBoardRect.minY, width: unifiedBoardRect.width, height: rowH)
        drawLargeTeamHalfCard(
            in: blueRowRect,
            teamLabel: "BLUE",
            isFirstPick: blueFP,
            accuracy: payload.blueAccuracy,
            accent: cBlue,
            isActiveTurn: payload.phase == "pick" && payload.activeTeam == "blau",
            isBanPhase: payload.phase == "ban",
            picks: payload.bluePicks,
            hoveringKey: payload.hoveringBlue,
            hoverGrade: payload.hoverBlueGrade,
            hoverDeltaText: payload.hoverBlueDeltaText,
            bans: blueBans,
            grades: payload.pickGrades,
            ranks: payload.pickRanks,
            deltas: payload.pickDeltas,
            betterKeys: payload.pickBetterKeys,
            mySlotIndex: payload.myBlueSlot,
            eng: eng
        )

        UIColor(white: 1.0, alpha: 0.10).setFill()
        UIRectFill(CGRect(x: unifiedBoardRect.minX + 14, y: unifiedBoardRect.minY + rowH - 0.5, width: unifiedBoardRect.width - 28, height: 1))

        let redRowRect = CGRect(x: unifiedBoardRect.minX, y: unifiedBoardRect.minY + rowH, width: unifiedBoardRect.width, height: bodyH - rowH)
        drawLargeTeamHalfCard(
            in: redRowRect,
            teamLabel: "RED",
            isFirstPick: !blueFP,
            accuracy: payload.redAccuracy,
            accent: cRed,
            isActiveTurn: payload.phase == "pick" && payload.activeTeam == "rot",
            isBanPhase: payload.phase == "ban",
            picks: payload.redPicks,
            hoveringKey: payload.hoveringRed,
            hoverGrade: payload.hoverRedGrade,
            hoverDeltaText: payload.hoverRedDeltaText,
            bans: redBans,
            grades: payload.pickGrades,
            ranks: payload.pickRanks,
            deltas: payload.pickDeltas,
            betterKeys: payload.pickBetterKeys
        )

        // ── 3) RIGHT HALF: CLEAN `#1 PICK` HERO CARD + TOP-3 LARGE ALTERNATIVES ──
        let eyebrowY = bodyTop
        let heroTop = bodyTop + 20
        let heroH: CGFloat = 148
        let heroCard = CGRect(x: rightX, y: heroTop, width: rightW, height: heroH)

        if let topName = payload.topPickName, !topName.isEmpty {
            let isEnemyTurn = !payload.topPickIsBan && payload.activeTeam == "rot"
            let hasPartner = !payload.topPickIsBan && payload.topPartnerKey != nil && payload.topPartnerName != nil
            let eyebrowText: String
            let eyebrowColor: UIColor
            if payload.topPickIsBan {
                eyebrowText = eng ? "#1 BEST BAN" : "#1 BESTER BAN"
                eyebrowColor = cYellow
            } else if isEnemyTurn {
                eyebrowText = hasPartner
                    ? (eng ? "ENEMY DOUBLE PICK" : "GEGNER DOPPEL-PICK")
                    : (eng ? "ENEMY TURN" : "GEGNER AM ZUG")
                eyebrowColor = cRed
            } else {
                var filterTags: [String] = []
                let isMyPersonalTurn = (payload.isMyTurnNow == true) || (payload.myBlueSlot == nil)
                if isMyPersonalTurn {
                    if payload.onlyP11Active { filterTags.append("P11") }
                    if payload.onlyFavoritesActive == true { filterTags.append("FAV") }
                }
                let filterSuffix = filterTags.isEmpty ? "" : " · \(filterTags.joined(separator: "+"))"

                if payload.myBlueSlot != nil && payload.isMyTurnNow == false {
                    eyebrowText = hasPartner
                        ? (eng ? "MATE DOUBLE PICK" : "MATE DOPPEL-PICK")
                        : (eng ? "MATE TURN · #1 PICK" : "MATE AM ZUG · #1 PICK")
                    eyebrowColor = cBlue
                } else {
                    eyebrowText = hasPartner
                        ? (eng ? "YOUR DOUBLE PICK\(filterSuffix)" : "DEIN DOPPEL-PICK\(filterSuffix)")
                        : (eng ? "YOUR TURN · #1 PICK\(filterSuffix)" : "DU BIST DRAN · #1 PICK\(filterSuffix)")
                    eyebrowColor = cGreen
                }
            }

            drawGlyph(.dot, in: CGRect(x: rightX + 3, y: eyebrowY + 4.5, width: 7, height: 7), color: eyebrowColor)
            (eyebrowText as NSString).draw(
                in: CGRect(x: rightX + 15, y: eyebrowY, width: rightW - 17, height: 17),
                withAttributes: [
                    .font: UIFont.systemFont(ofSize: 12.5, weight: .black),
                    .foregroundColor: eyebrowColor
                ]
            )

            let pickFlash = max(0, 1.0 - (CACurrentMediaTime() - pickChangeAnimStart) / 0.55)
            let heroStroke = pickFlash > 0.05 ? cGreen.withAlphaComponent(CGFloat(pickFlash)) : UIColor.clear
            drawRoundedCard(heroCard, radius: 16, fill: cWhite, stroke: heroStroke)

            // Hero Portrait(s) + Huge Name + Huge Win %
            let heroTextX: CGFloat
            if hasPartner, let partnerKey = payload.topPartnerKey, let partnerName = payload.topPartnerName {
                let p1Rect = CGRect(x: heroCard.minX + 12, y: heroCard.minY + 14, width: 58, height: 58)
                let p2Rect = CGRect(x: p1Rect.maxX + 14, y: heroCard.minY + 14, width: 58, height: 58)
                drawBrawlerPortrait(
                    key: payload.topPickKey ?? topName,
                    in: p1Rect,
                    cornerRadius: 13,
                    borderColor: UIColor(white: 0.0, alpha: 0.14),
                    fallbackBg: UIColor(white: 0.90, alpha: 1.0),
                    fallbackText: cInk
                )
                ("+" as NSString).draw(
                    in: CGRect(x: p1Rect.maxX, y: heroCard.minY + 31, width: 14, height: 22),
                    withAttributes: [.font: UIFont.systemFont(ofSize: 16, weight: .black), .foregroundColor: cSubtle, .paragraphStyle: centerStyle]
                )
                drawBrawlerPortrait(
                    key: partnerKey,
                    in: p2Rect,
                    cornerRadius: 13,
                    borderColor: UIColor(white: 0.0, alpha: 0.14),
                    fallbackBg: UIColor(white: 0.90, alpha: 1.0),
                    fallbackText: cInk
                )
                heroTextX = p2Rect.maxX + 10
                ("\(topName) + \(partnerName)" as NSString).draw(
                    in: CGRect(x: heroTextX, y: heroCard.minY + 15, width: heroCard.maxX - heroTextX - 82, height: 28),
                    withAttributes: [.font: UIFont.systemFont(ofSize: 18, weight: .black), .foregroundColor: cInk]
                )
            } else {
                let portraitRect = CGRect(x: heroCard.minX + 12, y: heroCard.minY + 12, width: 78, height: 78)
                drawBrawlerPortrait(
                    key: payload.topPickKey ?? topName,
                    in: portraitRect,
                    cornerRadius: 16,
                    borderColor: UIColor(white: 0.0, alpha: 0.14),
                    fallbackBg: UIColor(white: 0.90, alpha: 1.0),
                    fallbackText: cInk
                )
                heroTextX = portraitRect.maxX + 12
                (topName as NSString).draw(
                    in: CGRect(x: heroTextX, y: heroCard.minY + 14, width: heroCard.maxX - heroTextX - 92, height: 32),
                    withAttributes: [.font: UIFont.systemFont(ofSize: 26, weight: .black), .foregroundColor: cInk]
                )
            }

            if let pct = payload.topPickWinPercent {
                let pctColor = pct >= 50 ? cGreenDark : cRedDark
                ("\(pct)%" as NSString).draw(
                    in: CGRect(x: heroCard.maxX - 94, y: heroCard.minY + 10, width: 82, height: 42),
                    withAttributes: [
                        .font: UIFont.monospacedDigitSystemFont(ofSize: 36, weight: .black),
                        .foregroundColor: pctColor,
                        .paragraphStyle: rightAlign
                    ]
                )
            } else if payload.topPickIsBan {
                ("BAN" as NSString).draw(
                    in: CGRect(x: heroCard.maxX - 88, y: heroCard.minY + 16, width: 76, height: 36),
                    withAttributes: [
                        .font: UIFont.systemFont(ofSize: 28, weight: .black),
                        .foregroundColor: cRedDark,
                        .paragraphStyle: rightAlign
                    ]
                )
            }

            // Clean, legible reason line directly under name (no tiny micro-chips!)
            let mainReason = payload.topPickReasons.prefix(2).joined(separator: " · ")
            if !mainReason.isEmpty {
                (mainReason as NSString).draw(
                    in: CGRect(x: heroTextX, y: heroCard.minY + 52, width: heroCard.maxX - heroTextX - 12, height: 34),
                    withAttributes: [
                        .font: UIFont.systemFont(ofSize: 13, weight: .bold),
                        .foregroundColor: cDarkMuted
                    ]
                )
            }

            // Clean Bottom Info Bar inside White Hero Card: Counter Danger OR Live ELO Prediction (`2:0 / 2:1 / 1:2 / 0:2`)!
            let footerStrip = CGRect(x: heroCard.minX + 10, y: heroCard.maxY - 38, width: heroCard.width - 20, height: 28)
            let liveStakes = payload.eloStakes ?? activeEloStakes
            if let dangerName = payload.dangerCounterName {
                drawRoundedCard(footerStrip, radius: 8, fill: UIColor(red: 1.0, green: 0.78, blue: 0.25, alpha: 0.22), stroke: UIColor(red: 0.85, green: 0.58, blue: 0.0, alpha: 0.55))
                let warnInk = UIColor(red: 0.55, green: 0.34, blue: 0.0, alpha: 1.0)
                let warnTxt = eng
                    ? "Counter risk: \(dangerName) \(payload.dangerCostText ?? "")"
                    : "Konter: \(dangerName) \(payload.dangerCostText ?? "")"
                drawGlyph(.warning, in: CGRect(x: footerStrip.minX + 10, y: footerStrip.midY - 7, width: 14, height: 14), color: warnInk)
                (warnTxt as NSString).draw(
                    in: CGRect(x: footerStrip.minX + 30, y: footerStrip.minY + 5.5, width: footerStrip.width - 40, height: 17),
                    withAttributes: [.font: UIFont.systemFont(ofSize: 12.5, weight: .heavy), .foregroundColor: UIColor(red: 0.55, green: 0.34, blue: 0.0, alpha: 1.0)]
                )
            } else if let stakes = liveStakes, stakes.count == 4 {
                drawRoundedCard(footerStrip, radius: 8, fill: UIColor(white: 0.0, alpha: 0.06), stroke: UIColor(white: 0.0, alpha: 0.10))
                let eloLine = "ELO  2:0 \(RankedEloEstimate.formatDelta(stakes[0])) · 2:1 \(RankedEloEstimate.formatDelta(stakes[1])) · 1:2 \(RankedEloEstimate.formatDelta(stakes[2])) · 0:2 \(RankedEloEstimate.formatDelta(stakes[3]))"
                (eloLine as NSString).draw(
                    in: CGRect(x: footerStrip.minX + 8, y: footerStrip.minY + 6, width: footerStrip.width - 16, height: 16),
                    withAttributes: [
                        .font: UIFont.monospacedDigitSystemFont(ofSize: 11.5, weight: .heavy),
                        .foregroundColor: cInk,
                        .paragraphStyle: centerStyle
                    ]
                )
            } else {
                drawRoundedCard(footerStrip, radius: 8, fill: UIColor(white: 0.0, alpha: 0.05), stroke: .clear)
                let fallbackLine = payload.topPickIsBan
                    ? (eng ? "Top Ban · Slesdrafts" : "Top-Ban · Slesdrafts")
                    : "\(payload.bo3SummaryText) · \(payload.edgeText)"
                (fallbackLine as NSString).draw(
                    in: CGRect(x: footerStrip.minX + 10, y: footerStrip.minY + 6, width: footerStrip.width - 20, height: 16),
                    withAttributes: [.font: UIFont.monospacedDigitSystemFont(ofSize: 12, weight: .bold), .foregroundColor: cDarkMuted, .paragraphStyle: centerStyle]
                )
            }
        } else if payload.phase == "finished" {
            drawGlyph(.dot, in: CGRect(x: rightX + 3, y: eyebrowY + 4.5, width: 7, height: 7), color: cGreen)
            ((eng ? "DRAFT REPORT · SET & ELO" : "DRAFT-ZEUGNIS · SATZ & ELO") as NSString).draw(
                in: CGRect(x: rightX + 15, y: eyebrowY, width: rightW - 17, height: 17),
                withAttributes: [.font: UIFont.systemFont(ofSize: 12.5, weight: .black), .foregroundColor: cGreen]
            )
            let fullEndCard = CGRect(x: rightX, y: heroTop, width: rightW, height: (bodyTop + bodyH) - heroTop)
            drawFinishedDraftEndscreen(
                in: fullEndCard,
                payload: payload,
                bluePct: bluePct,
                redPct: redPct,
                eng: eng
            )
            return
        } else {
            drawGlyph(.dot, in: CGRect(x: rightX + 3, y: eyebrowY + 4.5, width: 7, height: 7), color: cSubtle)
            ((eng ? "SLENGINE PICKS" : "SLENGINE VORSCHLÄGE") as NSString).draw(
                in: CGRect(x: rightX + 15, y: eyebrowY, width: rightW - 17, height: 17),
                withAttributes: [.font: UIFont.systemFont(ofSize: 12.5, weight: .black), .foregroundColor: cSubtle]
            )
            drawRoundedCard(heroCard, radius: 16, fill: cSurface, stroke: cHairlineStrong)
            let title: String
            let titleHasCheck = payload.isEvaluating && payload.mapName != nil
            if payload.isEvaluating, let mn = payload.mapName {
                title = eng ? "\(mn) · Calculating …" : "\(mn) · Rechne …"
            } else if payload.isDraftScreen {
                title = eng ? "Draft detected · Reading map …" : "Draft erkannt · Lese Map …"
            } else {
                title = eng ? "Waiting for Brawl Stars …" : "Warte auf Brawl Stars …"
            }
            let titleInset: CGFloat = titleHasCheck ? 28 : 0
            if titleHasCheck {
                drawGlyph(.check, in: CGRect(x: heroCard.minX + 16, y: heroCard.minY + 39, width: 20, height: 20), color: cGreen)
            }
            (title as NSString).draw(
                in: CGRect(x: heroCard.minX + 16 + titleInset, y: heroCard.minY + 34, width: heroCard.width - 32 - titleInset, height: 30),
                withAttributes: [.font: UIFont.systemFont(ofSize: 21, weight: .black), .foregroundColor: payload.isEvaluating ? cGreen : cWhite]
            )
            (payload.statusText as NSString).draw(
                in: CGRect(x: heroCard.minX + 16, y: heroCard.minY + 72, width: heroCard.width - 32, height: 42),
                withAttributes: [.font: UIFont.systemFont(ofSize: 14, weight: .medium), .foregroundColor: cLightMuted]
            )
        }

        // ── 4) TOP-3 BIG, CLEAN ALTERNATIVES (#2, #3, #4 — spacious & effortlessly readable in PiP!) ──
        let altTop = heroCard.maxY + 8
        let altAreaH = (bodyTop + bodyH) - altTop
        if !payload.alternatives.isEmpty && altAreaH >= 100 {
            let count = min(3, payload.alternatives.count)
            let rowGap: CGFloat = 7
            let rowH = floor((altAreaH - rowGap * CGFloat(count - 1)) / CGFloat(count))

            for i in 0..<count {
                let item = payload.alternatives[i]
                let rowRect = CGRect(x: rightX, y: altTop + CGFloat(i) * (rowH + rowGap), width: rightW, height: rowH)
                drawRoundedCard(rowRect, radius: 13, fill: cSurface, stroke: cHairline)

                let rankRect = CGRect(x: rowRect.minX + 9, y: rowRect.midY - 13, width: 26, height: 26)
                drawRoundedCard(rankRect, radius: 7, fill: cElevated, stroke: .clear)
                ("#\(i + 2)" as NSString).draw(
                    in: CGRect(x: rankRect.minX, y: rankRect.minY + 5, width: rankRect.width, height: 16),
                    withAttributes: [
                        .font: UIFont.monospacedDigitSystemFont(ofSize: 12.5, weight: .black),
                        .foregroundColor: cLightMuted,
                        .paragraphStyle: centerStyle
                    ]
                )

                let pctColor: UIColor = item.winPercent >= 52 ? cGreen : (item.winPercent < 47 ? cRed : cWhite)
                let valText = payload.topPickIsBan ? "+\(item.winPercent)" : "\(item.winPercent)%"
                (valText as NSString).draw(
                    in: CGRect(x: rowRect.maxX - 78, y: rowRect.midY - 13, width: 66, height: 26),
                    withAttributes: [
                        .font: UIFont.monospacedDigitSystemFont(ofSize: 22, weight: .black),
                        .foregroundColor: payload.topPickIsBan ? cYellow : pctColor,
                        .paragraphStyle: rightAlign
                    ]
                )

                let nameX: CGFloat
                let displayTitle: String
                let titleFontSize: CGFloat
                if !payload.topPickIsBan, let pKey = item.partnerKey, let pName = item.partnerName {
                    let pairIcon = min(38, rowH - 16)
                    let p1Rect = CGRect(x: rankRect.maxX + 8, y: rowRect.midY - pairIcon / 2, width: pairIcon, height: pairIcon)
                    let p2Rect = CGRect(x: p1Rect.maxX + 12, y: rowRect.midY - pairIcon / 2, width: pairIcon, height: pairIcon)
                    drawBrawlerPortrait(
                        key: item.key,
                        in: p1Rect,
                        cornerRadius: 9,
                        borderColor: cHairlineStrong,
                        fallbackBg: cElevated,
                        fallbackText: cLightMuted
                    )
                    ("+" as NSString).draw(
                        in: CGRect(x: p1Rect.maxX, y: rowRect.midY - 8, width: 12, height: 16),
                        withAttributes: [.font: UIFont.systemFont(ofSize: 12, weight: .black), .foregroundColor: cLightMuted, .paragraphStyle: centerStyle]
                    )
                    drawBrawlerPortrait(
                        key: pKey,
                        in: p2Rect,
                        cornerRadius: 9,
                        borderColor: cHairlineStrong,
                        fallbackBg: cElevated,
                        fallbackText: cLightMuted
                    )
                    nameX = p2Rect.maxX + 9
                    displayTitle = "\(item.name) + \(pName)"
                    titleFontSize = 14.5
                } else {
                    let iconSize = min(44, rowH - 12)
                    let iconRect = CGRect(x: rankRect.maxX + 9, y: rowRect.midY - iconSize / 2, width: iconSize, height: iconSize)
                    drawBrawlerPortrait(
                        key: item.key,
                        in: iconRect,
                        cornerRadius: 10,
                        borderColor: cHairlineStrong,
                        fallbackBg: cElevated,
                        fallbackText: cLightMuted
                    )
                    nameX = iconRect.maxX + 10
                    displayTitle = item.name
                    titleFontSize = 17
                }

                let nameW = (rowRect.maxX - 80) - nameX
                let hasReason = !item.reason.isEmpty
                (displayTitle as NSString).draw(
                    in: CGRect(x: nameX, y: hasReason ? rowRect.minY + 10 : rowRect.midY - 11, width: nameW, height: 22),
                    withAttributes: [.font: UIFont.systemFont(ofSize: titleFontSize, weight: .black), .foregroundColor: cWhite]
                )

                if hasReason {
                    (item.reason as NSString).draw(
                        in: CGRect(x: nameX, y: rowRect.minY + 34, width: nameW, height: 16),
                        withAttributes: [.font: UIFont.systemFont(ofSize: 12, weight: .semibold), .foregroundColor: cLightMuted]
                    )
                }
            }
        } else {
            let footerCard = CGRect(x: rightX, y: altTop, width: rightW, height: max(40, altAreaH))
            drawRoundedCard(footerCard, radius: 13, fill: cSurface, stroke: cHairline)
            ("slesdrafts.com · Slengine Live" as NSString).draw(
                in: CGRect(x: footerCard.minX + 16, y: footerCard.midY - 10, width: footerCard.width - 32, height: 20),
                withAttributes: [.font: UIFont.systemFont(ofSize: 14, weight: .semibold), .foregroundColor: cSubtle, .paragraphStyle: centerStyle]
            )
        }
    }

    /// 1:1 Slesdrafts website Draft Board team row inside the Left Half:
    /// Far left vertical rotated `• BLUE / LP` or white `FP` rail -> 3 HUGE rounded portraits (`90×90 px`)
    /// with signature bottom-center floating `[Grade] [±0.0] [Better Pick]` pill -> 3 crisp diagonal-slashed Bans on the right!
    private func drawLargeTeamHalfCard(
        in row: CGRect,
        teamLabel: String,
        isFirstPick: Bool,
        accuracy: Int?,
        accent: UIColor,
        isActiveTurn: Bool,
        isBanPhase: Bool,
        picks: [String],
        hoveringKey: String?,
        hoverGrade: PickGrade?,
        hoverDeltaText: String?,
        bans: [String],
        grades: [String: PickGrade],
        ranks: [String: Int],
        deltas: [String: Double],
        betterKeys: [String: String],
        mySlotIndex: Int? = nil,
        eng: Bool = false
    ) {
        let cElevated = UIColor(red: 0.095, green: 0.095, blue: 0.10, alpha: 1.0)
        let cHairline = UIColor(white: 1.0, alpha: 0.14)
        let cWhite = UIColor(red: 0.98, green: 0.98, blue: 0.98, alpha: 1.0)
        let cInk = UIColor(red: 0.04, green: 0.04, blue: 0.04, alpha: 1.0)
        let cRed = UIColor(red: 1.0, green: 0.420, blue: 0.506, alpha: 1.0)
        let cGold = uiColor(hex: 0xE8C35A)
        let cSilver = uiColor(hex: 0xC9CED6)

        let centerStyle = NSMutableParagraphStyle()
        centerStyle.alignment = .center

        // Subtle active-turn tint glow behind the active team's half
        if isActiveTurn {
            drawRoundedCard(row.insetBy(dx: 4, dy: 4), radius: 13, fill: accent.withAlphaComponent(0.05), stroke: accent.withAlphaComponent(0.32))
        }

        // ── 1) CLEAN COLORED TEAM ACCENT BAR + CRISP FP PILL (zero tiny rotated 9pt text!) ──
        let railW: CGFloat = 30
        let barRect = CGRect(x: row.minX + 6, y: row.minY + 14, width: 4.5, height: row.height - 28)
        accent.setFill()
        UIBezierPath(roundedRect: barRect, cornerRadius: 2.25).fill()

        if isFirstPick {
            let fpRect = CGRect(x: row.minX + 13, y: row.midY - 9, width: 22, height: 18)
            drawRoundedCard(fpRect, radius: 6, fill: cWhite, stroke: .clear)
            ("FP" as NSString).draw(
                in: CGRect(x: fpRect.minX, y: fpRect.minY + 2, width: fpRect.width, height: 14),
                withAttributes: [.font: UIFont.systemFont(ofSize: 10, weight: .black), .foregroundColor: cInk, .paragraphStyle: centerStyle]
            )
        }

        // ── 2) BAN PHASE: HUGE BANS (`108×108`) WITH BOLD CORAL SLASH & CRISP 13 px NAMES ──
        let blink = livePulse(speed: 5.8)
        let breath = livePulse(speed: 3.2)

        if isBanPhase {
            let bansStartX = row.minX + railW + 12
            let bansAvailW = row.width - railW - 22
            let banGap: CGFloat = 12
            let bigBanSize = min(108, floor((bansAvailW - banGap * 2) / 3.0))
            let bansY = row.minY + floor((row.height - bigBanSize - 24) / 2.0)

            for i in 0..<3 {
                let slotRect = CGRect(
                    x: bansStartX + CGFloat(i) * (bigBanSize + banGap),
                    y: bansY,
                    width: bigBanSize,
                    height: bigBanSize
                )
                let nameRect = CGRect(x: slotRect.minX - 2, y: slotRect.maxY + 8, width: slotRect.width + 4, height: 18)

                if i < bans.count {
                    let rawKey = bans[i]
                    if let ctx = UIGraphicsGetCurrentContext() {
                        ctx.saveGState()
                        ctx.setAlpha(0.88)
                        drawBrawlerPortrait(
                            key: rawKey,
                            in: slotRect,
                            cornerRadius: 17,
                            borderColor: cRed.withAlphaComponent(0.85),
                            fallbackBg: cElevated,
                            fallbackText: cRed
                        )
                        ctx.restoreGState()
                    }
                    let slash = UIBezierPath()
                    slash.move(to: CGPoint(x: slotRect.minX + 8, y: slotRect.maxY - 8))
                    slash.addLine(to: CGPoint(x: slotRect.maxX - 8, y: slotRect.minY + 8))
                    cRed.setStroke()
                    slash.lineWidth = 4.4
                    slash.lineCapStyle = .round
                    slash.stroke()

                    (BrawlerCatalog.displayName(for: rawKey) as NSString).draw(
                        in: nameRect,
                        withAttributes: [.font: UIFont.systemFont(ofSize: 13, weight: .bold), .foregroundColor: cWhite, .paragraphStyle: centerStyle]
                    )
                } else {
                    let isNextBan = (i == bans.count)
                    drawRoundedCard(
                        slotRect,
                        radius: 17,
                        fill: isNextBan ? cRed.withAlphaComponent(0.06 + 0.06 * breath) : cElevated.withAlphaComponent(0.55),
                        stroke: isNextBan ? cRed.withAlphaComponent(0.32 + 0.50 * breath) : cRed.withAlphaComponent(0.24)
                    )
                    let slash = UIBezierPath()
                    slash.move(to: CGPoint(x: slotRect.minX + 28, y: slotRect.maxY - 28))
                    slash.addLine(to: CGPoint(x: slotRect.maxX - 28, y: slotRect.minY + 28))
                    cRed.withAlphaComponent(isNextBan ? (0.30 + 0.30 * breath) : 0.24).setStroke()
                    slash.lineWidth = 3.2
                    slash.lineCapStyle = .round
                    slash.stroke()

                    ("Ban \(i + 1)" as NSString).draw(
                        in: nameRect,
                        withAttributes: [
                            .font: UIFont.systemFont(ofSize: 12, weight: .semibold),
                            .foregroundColor: UIColor(white: 1.0, alpha: isNextBan ? 0.62 : 0.34),
                            .paragraphStyle: centerStyle
                        ]
                    )
                }
            }
            return
        }

        // ── 2) CENTER: 3 HUGE CRISP PORTRAITS (`98 × 98 px`) + CLEAN GRADE PILL (no tiny clutter!) ──
        let banColW: CGFloat = 48
        let picksStartX = row.minX + railW + 10
        let picksAvailW = row.width - railW - banColW - 18
        let pickGap: CGFloat = 8
        let pickSize = min(98, floor((picksAvailW - pickGap * 2) / 3.0))
        let picksY = row.minY + floor((row.height - pickSize - 28) / 2.0)

        for i in 0..<3 {
            let slotRect = CGRect(
                x: picksStartX + CGFloat(i) * (pickSize + pickGap),
                y: picksY,
                width: pickSize,
                height: pickSize
            )
            let nameRect = CGRect(x: slotRect.minX - 2, y: slotRect.maxY + 13, width: slotRect.width + 4, height: 18)

            if i < picks.count {
                let rawKey = picks[i]
                let canon = BrawlerCatalog.canonicalKey(rawKey)
                let rank = ranks[canon] ?? 0
                let isMySlot = (mySlotIndex == i)
                let borderCol: UIColor = isMySlot
                    ? UIColor(red: 0.243, green: 0.812, blue: 0.557, alpha: 1.0)
                    : ((rank == 1) ? cGold : (rank == 2 ? cSilver : UIColor(white: 1.0, alpha: 0.16)))

                drawBrawlerPortrait(
                    key: rawKey,
                    in: slotRect,
                    cornerRadius: 16,
                    borderColor: borderCol,
                    fallbackBg: cElevated,
                    fallbackText: accent
                )

                if isMySlot {
                    let duPill = CGRect(x: slotRect.minX + 5, y: slotRect.minY + 5, width: eng ? 34 : 28, height: 16)
                    drawRoundedCard(duPill, radius: 8, fill: UIColor(red: 0.243, green: 0.812, blue: 0.557, alpha: 1.0), stroke: .clear)
                    ((eng ? "YOU" : "DU") as NSString).draw(
                        in: CGRect(x: duPill.minX, y: duPill.minY + 2, width: duPill.width, height: 12),
                        withAttributes: [.font: UIFont.systemFont(ofSize: 9.5, weight: .black), .foregroundColor: cInk, .paragraphStyle: centerStyle]
                    )
                }

                // Crisp, readable Chess Grade Pill straddling bottom edge (`[Grade Icon] [±0.0 / +4.2 / -8.4]`)
                let grade = grades[canon]
                let deltaVal = deltas[canon]
                if grade != nil || deltaVal != nil {
                    let deltaStr: String = {
                        guard let d = deltaVal else { return "±0.0" }
                        let pts = d * 100.0
                        if abs(pts) < 0.05 { return "±0.0" }
                        return String(format: "%+.1f", pts)
                    }()
                    let deltaColor: UIColor = {
                        guard let g = grade else { return cWhite }
                        switch g {
                        case .brill, .best, .gut, .komf, .ok: return cWhite
                        case .ung, .fehl, .patz: return uiColor(hex: g.colorHex)
                        }
                    }()
                    let txtAttrs: [NSAttributedString.Key: Any] = [
                        .font: UIFont.monospacedDigitSystemFont(ofSize: 12, weight: .black),
                        .foregroundColor: deltaColor
                    ]
                    let txtW = (deltaStr as NSString).size(withAttributes: txtAttrs).width
                    let pillH: CGFloat = 23
                    let pillW = min(slotRect.width + 4, 12 + (grade != nil ? 19 : 0) + txtW + 4)
                    let pillRect = CGRect(x: slotRect.midX - pillW / 2, y: slotRect.maxY - 12, width: pillW, height: pillH)
                    drawRoundedCard(pillRect, radius: 11.5, fill: UIColor(red: 0.05, green: 0.05, blue: 0.06, alpha: 0.96), stroke: UIColor(white: 1.0, alpha: 0.18))

                    var cx = pillRect.minX + 6
                    if let g = grade {
                        drawGradeIcon(g, in: CGRect(x: cx, y: pillRect.midY - 8.5, width: 17, height: 17))
                        cx += 20
                    }
                    (deltaStr as NSString).draw(
                        in: CGRect(x: cx, y: pillRect.minY + 4, width: txtW + 2, height: 15),
                        withAttributes: txtAttrs
                    )
                }

                (BrawlerCatalog.displayName(for: rawKey) as NSString).draw(
                    in: nameRect,
                    withAttributes: [
                        .font: UIFont.systemFont(ofSize: 13, weight: .bold),
                        .foregroundColor: cWhite,
                        .paragraphStyle: centerStyle
                    ]
                )
            } else if i == picks.count, let hoverKey = hoveringKey {
                // LIVE BLINKING / BREATHING ANIMATION while player is hovering/picking a brawler (not locked yet!)
                let hoverColor = hoverGrade.map { uiColor(hex: $0.colorHex) } ?? UIColor(red: 1.0, green: 0.788, blue: 0.302, alpha: 1.0)
                let haloRect = slotRect.insetBy(dx: -3.0, dy: -3.0)
                let haloPath = UIBezierPath(roundedRect: haloRect, cornerRadius: 19)
                hoverColor.withAlphaComponent(0.16 + 0.56 * blink).setStroke()
                haloPath.lineWidth = 2.6 + 1.0 * blink
                haloPath.stroke()

                if let ctx = UIGraphicsGetCurrentContext() {
                    ctx.saveGState()
                    ctx.setAlpha(0.76 + 0.20 * blink)
                    drawBrawlerPortrait(
                        key: hoverKey,
                        in: slotRect,
                        cornerRadius: 16,
                        borderColor: hoverColor.withAlphaComponent(0.55 + 0.45 * blink),
                        fallbackBg: cElevated,
                        fallbackText: hoverColor
                    )
                    ctx.restoreGState()
                }

                let pillText = hoverDeltaText ?? "PICK…"
                let pillW: CGFloat = hoverGrade != nil ? 78 : 64
                let pillRect = CGRect(x: slotRect.midX - pillW / 2, y: slotRect.maxY - 12, width: pillW, height: 23)
                drawRoundedCard(
                    pillRect,
                    radius: 11.5,
                    fill: UIColor(red: 0.05, green: 0.05, blue: 0.06, alpha: 0.96),
                    stroke: hoverColor.withAlphaComponent(0.45 + 0.55 * blink)
                )
                var hx = pillRect.minX + 6
                if let hg = hoverGrade {
                    drawGradeIcon(hg, in: CGRect(x: hx, y: pillRect.midY - 8.5, width: 17, height: 17))
                    hx += 19
                } else {
                    hoverColor.withAlphaComponent(0.30 + 0.70 * blink).setFill()
                    UIBezierPath(ovalIn: CGRect(x: hx, y: pillRect.midY - 3, width: 6, height: 6)).fill()
                    hx += 9
                }
                (pillText as NSString).draw(
                    in: CGRect(x: hx, y: pillRect.minY + 4, width: pillRect.maxX - hx - 5, height: 15),
                    withAttributes: [.font: UIFont.monospacedDigitSystemFont(ofSize: 11, weight: .black), .foregroundColor: hoverColor, .paragraphStyle: centerStyle]
                )
                (BrawlerCatalog.displayName(for: hoverKey) as NSString).draw(
                    in: nameRect,
                    withAttributes: [
                        .font: UIFont.systemFont(ofSize: 12.5, weight: .bold),
                        .foregroundColor: hoverColor.withAlphaComponent(0.75 + 0.25 * blink),
                        .paragraphStyle: centerStyle
                    ]
                )
            } else {
                let isNext = isActiveTurn && i == picks.count
                let isMySlot = (mySlotIndex == i)
                if isNext {
                    let pulseHalo = UIBezierPath(roundedRect: slotRect.insetBy(dx: -2, dy: -2), cornerRadius: 18)
                    accent.withAlphaComponent(0.12 + 0.34 * breath).setStroke()
                    pulseHalo.lineWidth = 2.2
                    pulseHalo.stroke()
                }
                let emptyStroke = isMySlot
                    ? UIColor(red: 0.243, green: 0.812, blue: 0.557, alpha: 0.78)
                    : (isNext ? accent.withAlphaComponent(0.40 + 0.52 * breath) : cHairline)
                drawRoundedCard(
                    slotRect,
                    radius: 16,
                    fill: isNext ? accent.withAlphaComponent(0.08 + 0.08 * breath) : cElevated.withAlphaComponent(0.58),
                    stroke: emptyStroke
                )
                if isMySlot {
                    let duPill = CGRect(x: slotRect.minX + 5, y: slotRect.minY + 5, width: eng ? 34 : 28, height: 16)
                    drawRoundedCard(duPill, radius: 8, fill: UIColor(red: 0.243, green: 0.812, blue: 0.557, alpha: 1.0), stroke: .clear)
                    ((eng ? "YOU" : "DU") as NSString).draw(
                        in: CGRect(x: duPill.minX, y: duPill.minY + 2, width: duPill.width, height: 12),
                        withAttributes: [.font: UIFont.systemFont(ofSize: 9.5, weight: .black), .foregroundColor: cInk, .paragraphStyle: centerStyle]
                    )
                }
                let symbol = isNext ? "•••" : "?"
                (symbol as NSString).draw(
                    in: CGRect(x: slotRect.minX, y: slotRect.midY - 14, width: slotRect.width, height: 28),
                    withAttributes: [
                        .font: UIFont.systemFont(ofSize: isNext ? 22 : 26, weight: .bold),
                        .foregroundColor: isNext ? accent.withAlphaComponent(0.55 + 0.45 * breath) : UIColor(white: 1.0, alpha: 0.20),
                        .paragraphStyle: centerStyle
                    ]
                )
                let slotLabel = isMySlot ? (eng ? "YOU · P\(i + 1)" : "DU · P\(i + 1)") : "Pick \(i + 1)"
                (slotLabel as NSString).draw(
                    in: nameRect,
                    withAttributes: [
                        .font: UIFont.systemFont(ofSize: 12, weight: isMySlot ? .black : .semibold),
                        .foregroundColor: isMySlot
                            ? UIColor(red: 0.243, green: 0.812, blue: 0.557, alpha: 1.0)
                            : (isNext ? accent.withAlphaComponent(0.85) : UIColor(white: 1.0, alpha: 0.32)),
                        .paragraphStyle: centerStyle
                    ]
                )
            }
        }

        // ── 3) FAR-RIGHT: 3 CRISP BAN PORTRAITS (`40 × 40 px`) WITH DIAGONAL CORAL-RED SLASH ──
        let banSize: CGFloat = 40
        let banGap: CGFloat = 6
        let totalBansH = banSize * 3 + banGap * 2
        let bansTopY = row.minY + floor((row.height - totalBansH) / 2.0)
        let banX = row.maxX - banSize - 8

        for i in 0..<3 {
            let banRect = CGRect(
                x: banX,
                y: max(row.minY + 12, bansTopY) + CGFloat(i) * (banSize + banGap),
                width: banSize,
                height: banSize
            )
            if i < bans.count {
                if let ctx = UIGraphicsGetCurrentContext() {
                    ctx.saveGState()
                    ctx.setAlpha(0.82)
                    drawBrawlerPortrait(
                        key: bans[i],
                        in: banRect,
                        cornerRadius: 8,
                        borderColor: isBanPhase ? cRed.withAlphaComponent(0.85) : UIColor(white: 1.0, alpha: 0.14),
                        fallbackBg: cElevated,
                        fallbackText: cRed
                    )
                    ctx.restoreGState()
                }
                // Official slesdrafts.com diagonal coral-red slash across the ban icon!
                let slash = UIBezierPath()
                slash.move(to: CGPoint(x: banRect.minX + 2, y: banRect.maxY - 2))
                slash.addLine(to: CGPoint(x: banRect.maxX - 2, y: banRect.minY + 2))
                cRed.setStroke()
                slash.lineWidth = 2.4
                slash.lineCapStyle = .round
                slash.stroke()
            } else {
                drawRoundedCard(
                    banRect,
                    radius: 8,
                    fill: cElevated.withAlphaComponent(0.42),
                    stroke: isBanPhase ? cRed.withAlphaComponent(0.40) : UIColor(white: 1.0, alpha: 0.08)
                )
                let slash = UIBezierPath()
                slash.move(to: CGPoint(x: banRect.minX + 7, y: banRect.maxY - 7))
                slash.addLine(to: CGPoint(x: banRect.maxX - 7, y: banRect.minY + 7))
                UIColor(white: 1.0, alpha: 0.16).setStroke()
                slash.lineWidth = 1.5
                slash.lineCapStyle = .round
                slash.stroke()
            }
        }
    }

    /// 1:1 Official Slesdrafts Endscreen inside the right half of the Floating PiP HUD (`phase == "finished"`):
    /// Matches the official bottom Set Chance card (Blue% / SET CHANCE / Red%, centered verdict, 4 tall rounded bars
    /// `2:0`, `2:1`, `1:2`, `0:2`, ELO stakes below each bar, Expected Elo, and Team Accuracy comparison).
    private func drawFinishedDraftEndscreen(
        in card: CGRect,
        payload: LiveBridgePayload,
        bluePct: Int,
        redPct: Int,
        eng: Bool
    ) {
        let cSurface = UIColor(red: 0.047, green: 0.047, blue: 0.047, alpha: 1.0)
        let cElevated = UIColor(red: 0.095, green: 0.095, blue: 0.10, alpha: 1.0)
        let cHairline = UIColor(white: 1.0, alpha: 0.14)
        let cWhite = UIColor(red: 0.98, green: 0.98, blue: 0.98, alpha: 1.0)
        let cMuted = UIColor(red: 0.56, green: 0.56, blue: 0.62, alpha: 1.0)
        let cBlue = UIColor(red: 0.357, green: 0.616, blue: 1.0, alpha: 1.0)
        let cBlueMuted = uiColor(hex: 0x3E5F8F)
        let cRed = UIColor(red: 1.0, green: 0.420, blue: 0.506, alpha: 1.0)
        let cRedMuted = uiColor(hex: 0x8F3E4B)
        let cGreen = UIColor(red: 0.243, green: 0.812, blue: 0.557, alpha: 1.0)

        let centerStyle = NSMutableParagraphStyle()
        centerStyle.alignment = .center
        let rightStyle = NSMutableParagraphStyle()
        rightStyle.alignment = .right

        drawRoundedCard(card, radius: 18, fill: cSurface, stroke: cHairline)

        let clampedBlue = min(0.99, max(0.01, payload.blueWinChance))
        let bo3 = Bo3SetDistribution.compute(blueGameWinChance: clampedBlue)
        let setBlue = bo3.blueSetPercent
        let setRed = 100 - setBlue
        let padX: CGFloat = 14
        let innerW = card.width - padX * 2

        // Top row: Big Set Chance % + centered "SATZ-CHANCE" (no redundant duplicate map header!)
        let statsTop = card.minY + 14
        ((eng ? "BLUE" : "BLAU") as NSString).draw(
            in: CGRect(x: card.minX + padX, y: statsTop, width: 70, height: 14),
            withAttributes: [.font: UIFont.systemFont(ofSize: 11, weight: .black), .foregroundColor: cBlue]
        )
        ((eng ? "RED" : "ROT") as NSString).draw(
            in: CGRect(x: card.maxX - padX - 70, y: statsTop, width: 70, height: 14),
            withAttributes: [.font: UIFont.systemFont(ofSize: 11, weight: .black), .foregroundColor: cRed, .paragraphStyle: rightStyle]
        )

        ("\(setBlue)%" as NSString).draw(
            in: CGRect(x: card.minX + padX, y: statsTop + 14, width: 100, height: 38),
            withAttributes: [.font: UIFont.monospacedDigitSystemFont(ofSize: 34, weight: .black), .foregroundColor: cBlue]
        )
        ((eng ? "SET CHANCE" : "SATZ-CHANCE") as NSString).draw(
            in: CGRect(x: card.minX + padX + 86, y: statsTop + 28, width: innerW - 172, height: 16),
            withAttributes: [.font: UIFont.systemFont(ofSize: 11.5, weight: .bold), .foregroundColor: cMuted, .paragraphStyle: centerStyle]
        )
        ("\(setRed)%" as NSString).draw(
            in: CGRect(x: card.maxX - padX - 100, y: statsTop + 14, width: 100, height: 38),
            withAttributes: [.font: UIFont.monospacedDigitSystemFont(ofSize: 34, weight: .black), .foregroundColor: cRed, .paragraphStyle: rightStyle]
        )

        // Full-width Blue/Red split bar
        let barY = statsTop + 58
        let splitW = max(10, innerW * CGFloat(bo3.blueSetWinChance))
        cBlue.setFill()
        UIBezierPath(roundedRect: CGRect(x: card.minX + padX, y: barY, width: splitW - 1.5, height: 7), cornerRadius: 3.5).fill()
        cRed.setFill()
        UIBezierPath(roundedRect: CGRect(x: card.minX + padX + splitW + 1.5, y: barY, width: max(8, innerW - splitW - 1.5), height: 7), cornerRadius: 3.5).fill()

        // Centered Verdict ("Knapp vorn · wahrsch. 2 : 0")
        let verdictPrefix: String
        if setBlue >= 62 { verdictPrefix = eng ? "Clear lead · likely " : "Klar vorn · wahrsch. " }
        else if setBlue >= 53 { verdictPrefix = eng ? "Narrow lead · likely " : "Knapp vorn · wahrsch. " }
        else if setBlue >= 47 { verdictPrefix = eng ? "Even set · likely " : "Offen · wahrsch. " }
        else if setBlue >= 38 { verdictPrefix = eng ? "Narrowly behind · likely " : "Knapp hinten · wahrsch. " }
        else { verdictPrefix = eng ? "Clearly behind · likely " : "Klar hinten · wahrsch. " }

        let spacedLikely = bo3.mostLikelyLabel.replacingOccurrences(of: ":", with: " : ")
        let verdictFull = "\(verdictPrefix)\(spacedLikely)"
        (verdictFull as NSString).draw(
            in: CGRect(x: card.minX + padX, y: barY + 13, width: innerW, height: 18),
            withAttributes: [.font: UIFont.systemFont(ofSize: 13.5, weight: .bold), .foregroundColor: cWhite.withAlphaComponent(0.92), .paragraphStyle: centerStyle]
        )

        // 4 Tall Official Rounded Vertical Bo3 Bars (`2:0`, `2:1`, `1:2`, `0:2`) + BOLD ELO stakes below
        let stakes = payload.eloStakes ?? activeEloStakes
        let vals = bo3.values
        let topIdx = bo3.mostLikelyIndex
        let mx = max(0.32, vals.max() ?? 0.5)
        let chartBaseY = card.maxY - 102
        let maxBarH: CGFloat = 86
        let barGap: CGFloat = 10
        let barW = floor((innerW - barGap * 3) / 4.0)

        for i in 0..<4 {
            let x = card.minX + padX + CGFloat(i) * (barW + barGap)
            let pct = Int((vals[i] * 100.0).rounded())
            let isTop = (i == topIdx)
            let barH = max(24.0, CGFloat(vals[i] / mx) * maxBarH)
            let by = chartBaseY - barH
            let barCol: UIColor
            if i < 2 {
                barCol = (i == 0 || isTop) ? cBlue : cBlueMuted
            } else {
                barCol = (i == 3 || isTop) ? cRed : cRedMuted
            }

            ("\(pct)%" as NSString).draw(
                in: CGRect(x: x - 2, y: by - 20, width: barW + 4, height: 18),
                withAttributes: [
                    .font: UIFont.monospacedDigitSystemFont(ofSize: isTop ? 14 : 12.5, weight: isTop ? .black : .bold),
                    .foregroundColor: isTop ? cWhite : cMuted,
                    .paragraphStyle: centerStyle
                ]
            )

            barCol.setFill()
            UIBezierPath(roundedRect: CGRect(x: x, y: by, width: barW, height: barH), cornerRadius: 9).fill()

            (Bo3SetDistribution.labels[i] as NSString).draw(
                in: CGRect(x: x - 2, y: chartBaseY + 6, width: barW + 4, height: 17),
                withAttributes: [
                    .font: UIFont.monospacedDigitSystemFont(ofSize: 13.5, weight: isTop ? .black : .semibold),
                    .foregroundColor: isTop ? cWhite : cMuted,
                    .paragraphStyle: centerStyle
                ]
            )

            if let stakes, stakes.count == 4 {
                let st = stakes[i]
                let stTxt = st > 0 ? "+\(st)" : (st < 0 ? "−\(abs(st))" : "±0")
                (stTxt as NSString).draw(
                    in: CGRect(x: x - 2, y: chartBaseY + 25, width: barW + 4, height: 18),
                    withAttributes: [
                        .font: UIFont.monospacedDigitSystemFont(ofSize: 14, weight: .black),
                        .foregroundColor: st >= 0 ? cGreen : cRed,
                        .paragraphStyle: centerStyle
                    ]
                )
            }
        }

        // Bottom strip: Expected Elo + Team Accuracies (`Blau 92% · Rot 81%`)
        let footerY = card.maxY - 52
        let footerBox = CGRect(x: card.minX + padX, y: footerY, width: innerW, height: 40)
        drawRoundedCard(footerBox, radius: 11, fill: cElevated, stroke: cHairline)

        let expElo = payload.expectedElo ?? activeExpectedElo
        let expText: String
        if let exp = expElo {
            let signStr = exp > 0 ? "+\(exp)" : (exp < 0 ? "−\(abs(exp))" : "±0")
            expText = eng ? "Expected Elo \(signStr)" : "Erwartetes Elo \(signStr)"
        } else {
            expText = eng ? "Game \(bluePct)% vs \(redPct)% · Draft done" : "Spiel \(bluePct)% vs \(redPct)% · Draft fertig"
        }

        var parts: [String] = [expText]
        if let ba = payload.blueAccuracy {
            parts.append(eng ? "Blue \(ba)%" : "Blau \(ba)%")
        }
        if let ra = payload.redAccuracy {
            parts.append(eng ? "Red \(ra)%" : "Rot \(ra)%")
        }
        (parts.joined(separator: "  ·  ") as NSString).draw(
            in: CGRect(x: footerBox.minX + 10, y: footerBox.minY + 11, width: footerBox.width - 20, height: 18),
            withAttributes: [
                .font: UIFont.monospacedDigitSystemFont(ofSize: 13.5, weight: .black),
                .foregroundColor: (expElo ?? 0) >= 0 ? cGreen : cRed,
                .paragraphStyle: centerStyle
            ]
        )
    }

    /// Official 1:1 CoreGraphics replica of Slesdrafts 4-bar Bo3 Set Distribution (`2:0`, `2:1`, `1:2`, `0:2`)
    /// with optional live Ranked ELO stakes (`+95 / +87 / -104 / -114`) underneath each bar!
    private func drawMiniBo3Berg(blueChance: Double, in rect: CGRect, eloStakes: [Int]? = nil) {
        let bo3 = Bo3SetDistribution.compute(blueGameWinChance: blueChance)
        let vals = bo3.values
        let topIdx = bo3.mostLikelyIndex
        let mx = max(0.32, vals.max() ?? 0.5)
        let cBlue = UIColor(red: 0.357, green: 0.616, blue: 1.0, alpha: 1.0)
        let cBlueMuted = uiColor(hex: 0x3E5F8F)
        let cRed = UIColor(red: 1.0, green: 0.420, blue: 0.506, alpha: 1.0)
        let cRedMuted = uiColor(hex: 0x8F3E4B)
        let cGreen = UIColor(red: 0.243, green: 0.812, blue: 0.557, alpha: 1.0)
        let cWhite = UIColor(red: 0.98, green: 0.98, blue: 0.98, alpha: 1.0)
        let cMuted = UIColor(red: 0.50, green: 0.50, blue: 0.55, alpha: 1.0)

        let centerStyle = NSMutableParagraphStyle()
        centerStyle.alignment = .center

        let hasStakes = (eloStakes?.count == 4)
        let baseY = rect.maxY - (hasStakes ? 22 : 13)
        let maxBarH: CGFloat = hasStakes ? 24 : 30
        let gap: CGFloat = 5
        let barW = floor((rect.width - gap * 3) / 4.0)

        for i in 0..<4 {
            let x = rect.minX + CGFloat(i) * (barW + gap)
            let pct = Int((vals[i] * 100.0).rounded())
            let isTop = (i == topIdx)
            let barH = max(6.0, CGFloat(vals[i] / mx) * maxBarH)
            let barY = baseY - barH
            let barCol: UIColor = (i < 2)
                ? ((i == 0 || isTop) ? cBlue : cBlueMuted)
                : ((i == 3 || isTop) ? cRed : cRedMuted)

            barCol.setFill()
            UIBezierPath(roundedRect: CGRect(x: x, y: barY, width: barW, height: barH), cornerRadius: 4).fill()

            ("\(pct)%" as NSString).draw(
                in: CGRect(x: x - 2, y: barY - 11, width: barW + 4, height: 10),
                withAttributes: [
                    .font: UIFont.monospacedDigitSystemFont(ofSize: 8.5, weight: isTop ? .black : .bold),
                    .foregroundColor: isTop ? cWhite : cMuted,
                    .paragraphStyle: centerStyle
                ]
            )

            let lbl = Bo3SetDistribution.labels[i]
            (lbl as NSString).draw(
                in: CGRect(x: x - 2, y: baseY + 1, width: barW + 4, height: 11),
                withAttributes: [
                    .font: UIFont.monospacedDigitSystemFont(ofSize: 9.0, weight: isTop ? .black : .bold),
                    .foregroundColor: isTop ? cWhite : cMuted,
                    .paragraphStyle: centerStyle
                ]
            )

            if let stakes = eloStakes, stakes.count == 4 {
                let st = stakes[i]
                let stTxt = st > 0 ? "+\(st)" : (st < 0 ? "-\(abs(st))" : "±0")
                (stTxt as NSString).draw(
                    in: CGRect(x: x - 3, y: baseY + 11.5, width: barW + 6, height: 10),
                    withAttributes: [
                        .font: UIFont.monospacedDigitSystemFont(ofSize: 8.0, weight: .bold),
                        .foregroundColor: i < 2 ? cGreen : cRed,
                        .paragraphStyle: centerStyle
                    ]
                )
            }
        }
    }

    private func drawMapThumbnail(mapKey: String?, modeColor: UIColor, in rect: CGRect) {
        let clipPath = UIBezierPath(roundedRect: rect, cornerRadius: 9)
        UIColor(red: 0.095, green: 0.095, blue: 0.10, alpha: 1.0).setFill()
        clipPath.fill()

        if let key = mapKey, let img = BrawlerPortraitCache.shared.cachedMapImage(for: key) {
            if let ctx = UIGraphicsGetCurrentContext() {
                ctx.saveGState()
                clipPath.addClip()
                let imgSize = img.size
                if imgSize.width > 0 && imgSize.height > 0 {
                    let scale = max(rect.width / imgSize.width, rect.height / imgSize.height)
                    let drawW = imgSize.width * scale
                    let drawH = imgSize.height * scale
                    let drawRect = CGRect(
                        x: rect.midX - drawW / 2,
                        y: rect.midY - drawH / 2,
                        width: drawW,
                        height: drawH
                    )
                    img.draw(in: drawRect)
                } else {
                    img.draw(in: rect)
                }
                ctx.restoreGState()
            }
        } else {
            // Crisp mode-colored geometric map placeholder
            let inner = rect.insetBy(dx: 12, dy: 16)
            modeColor.withAlphaComponent(0.35).setFill()
            UIBezierPath(roundedRect: inner, cornerRadius: 4).fill()
            modeColor.setStroke()
            let innerPath = UIBezierPath(roundedRect: inner, cornerRadius: 4)
            innerPath.lineWidth = 1.5
            innerPath.stroke()
        }

        modeColor.withAlphaComponent(0.85).setStroke()
        clipPath.lineWidth = 2.0
        clipPath.stroke()
    }

    /// Floating 2.2 s chess-grade feedback toast pill (`!! BRILLANT +4,2P`) across top-center of PiP.
    private func drawGradeToastOverlayIfActive(in rect: CGRect) {
        let elapsed = CACurrentMediaTime() - gradeToastStart
        guard gradeToastStart > 0, elapsed >= 0, elapsed < 2.2,
              let key = gradeToastKey, let grade = gradeToastGrade,
              let ctx = UIGraphicsGetCurrentContext() else {
            return
        }

        let fadeIn = min(1.0, elapsed / 0.16)
        let fadeOut = elapsed > 1.75 ? max(0.0, 1.0 - (elapsed - 1.75) / 0.45) : 1.0
        let alpha = CGFloat(min(fadeIn, fadeOut))
        let slideY = CGFloat((1.0 - fadeIn) * -12.0)

        let eng = currentPayload.english ?? activeEnglish
        let accent = uiColor(hex: grade.colorHex)
        let name = BrawlerCatalog.displayName(for: key)
        let gradeLabel = grade.shortLabel(english: eng).uppercased()
        let deltaStr = gradeToastDelta.map { " · \(SlengineAnalytics.formatPoints($0, english: eng))" } ?? ""
        let headline = "\(name) · \(gradeLabel)\(deltaStr)"

        let attrs: [NSAttributedString.Key: Any] = [
            .font: UIFont.monospacedDigitSystemFont(ofSize: 15, weight: .black),
            .foregroundColor: UIColor.white
        ]
        let textW = (headline as NSString).size(withAttributes: attrs).width
        let pillW = min(rect.width - 40, max(230, textW + 96))
        let pillH: CGFloat = 44
        let pillRect = CGRect(x: (rect.width - pillW) / 2, y: 12 + slideY, width: pillW, height: pillH)

        ctx.saveGState()
        ctx.setAlpha(alpha)
        drawRoundedCard(pillRect, radius: 22, fill: UIColor(red: 0.04, green: 0.04, blue: 0.05, alpha: 0.96), stroke: accent)

        let portraitRect = CGRect(x: pillRect.minX + 7, y: pillRect.minY + 6, width: 32, height: 32)
        drawBrawlerPortrait(
            key: key,
            in: portraitRect,
            cornerRadius: 16,
            borderColor: accent,
            fallbackBg: UIColor(white: 0.14, alpha: 1),
            fallbackText: accent
        )

        let badgeRect = CGRect(x: portraitRect.maxX + 8, y: pillRect.minY + 11, width: 22, height: 22)
        drawGradeIcon(grade, in: badgeRect)

        (headline as NSString).draw(
            in: CGRect(x: badgeRect.maxX + 8, y: pillRect.minY + 12, width: pillRect.maxX - badgeRect.maxX - 20, height: 22),
            withAttributes: attrs
        )
        ctx.restoreGState()
    }

    /// Ultra-slim 800 × 310 Compact Slesdrafts "Klar" PiP HUD so almost zero of Brawl Stars is covered.
    private func drawCompactSlesdraftsOverlay(in rect: CGRect, payload: LiveBridgePayload) {
        let cBlack = UIColor.black
        let cSurface = UIColor(red: 0.047, green: 0.047, blue: 0.047, alpha: 1.0)
        let cElevated = UIColor(red: 0.095, green: 0.095, blue: 0.10, alpha: 1.0)
        let cHairline = UIColor(white: 1.0, alpha: 0.12)
        let cWhite = UIColor(red: 0.98, green: 0.98, blue: 0.98, alpha: 1.0)
        let cInk = UIColor(red: 0.04, green: 0.04, blue: 0.04, alpha: 1.0)
        let cDarkMuted = UIColor(red: 0.32, green: 0.32, blue: 0.36, alpha: 1.0)
        let cLightMuted = UIColor(red: 0.63, green: 0.63, blue: 0.67, alpha: 1.0)
        let cSubtle = UIColor(red: 0.44, green: 0.44, blue: 0.48, alpha: 1.0)
        let cGreen = UIColor(red: 0.243, green: 0.812, blue: 0.557, alpha: 1.0)
        let cGreenDark = UIColor(red: 0.082, green: 0.576, blue: 0.361, alpha: 1.0)
        let cBlue = UIColor(red: 0.357, green: 0.616, blue: 1.0, alpha: 1.0)
        let cRed = UIColor(red: 1.0, green: 0.420, blue: 0.506, alpha: 1.0)
        let cRedDark = UIColor(red: 0.816, green: 0.227, blue: 0.341, alpha: 1.0)
        let cYellow = UIColor(red: 1.0, green: 0.788, blue: 0.302, alpha: 1.0)

        cBlack.setFill()
        UIRectFill(rect)

        let pad: CGFloat = 14
        let innerW = rect.width - pad * 2
        let rightAlign = NSMutableParagraphStyle()
        rightAlign.alignment = .right
        let centerStyle = NSMutableParagraphStyle()
        centerStyle.alignment = .center

        let animElapsed = CACurrentMediaTime() - newDraftAnimStart
        let isNewDraftAnim = newDraftAnimStart > 0 && animElapsed >= 0 && animElapsed < 2.6

        // 1) Compact Header Row (y: 10..52): Logo + Map Thumb + Mode Icon + Map + Blue/Red Win Bar + LIVE
        let headerCard = CGRect(x: pad, y: 10, width: innerW, height: 44)
        drawRoundedCard(headerCard, radius: 12, fill: cSurface, stroke: isNewDraftAnim ? cGreen : cHairline)
        drawLogoMark(in: CGRect(x: headerCard.minX + 8, y: headerCard.minY + 8, width: 28, height: 28))

        let compMode = payload.modeKey.flatMap { GameMode(rawValue: $0) }
        let compModeCol = compMode.map { uiColor(hex: $0.accentHex) } ?? cSubtle
        var hx = headerCard.minX + 42
        if payload.mapKey != nil {
            drawMapThumbnail(mapKey: payload.mapKey, modeColor: compModeCol, in: CGRect(x: hx, y: headerCard.minY + 5, width: 28, height: 34))
            hx += 34
        }
        if let modeImg = OfficialAssetLoader.shared.modeIcon(for: payload.modeKey) {
            modeImg.draw(in: CGRect(x: hx, y: headerCard.minY + 12, width: 20, height: 20))
            hx += 24
        }
        let eng = payload.english ?? activeEnglish
        let mapTitle: String
        if let mn = payload.mapName, !mn.isEmpty {
            mapTitle = mn
        } else if payload.isDraftScreen {
            mapTitle = eng ? "Reading map …" : "Map wird gelesen …"
        } else {
            mapTitle = eng ? "Slengine ready" : "Slengine bereit"
        }
        (mapTitle as NSString).draw(
            in: CGRect(x: hx, y: headerCard.minY + 11, width: max(120, headerCard.minX + 324 - hx), height: 22),
            withAttributes: [.font: UIFont.systemFont(ofSize: 16.5, weight: .black), .foregroundColor: cWhite]
        )

        // Compact Win Bar in header center-right
        let clampedBlue = min(0.99, max(0.01, payload.blueWinChance))
        let bluePct = Int((clampedBlue * 100.0).rounded())
        let redPct = 100 - bluePct
        let barAreaX = headerCard.minX + 326
        ("\(bluePct)%" as NSString).draw(
            in: CGRect(x: barAreaX, y: headerCard.minY + 10, width: 46, height: 22),
            withAttributes: [.font: UIFont.monospacedDigitSystemFont(ofSize: 16, weight: .black), .foregroundColor: cBlue]
        )
        let track = CGRect(x: barAreaX + 48, y: headerCard.minY + 17, width: 170, height: 8)
        let bw = max(8, track.width * CGFloat(clampedBlue))
        cBlue.setFill()
        UIBezierPath(roundedRect: CGRect(x: track.minX, y: track.minY, width: bw - 1.5, height: 8), cornerRadius: 4).fill()
        cRed.setFill()
        UIBezierPath(roundedRect: CGRect(x: track.minX + bw + 1.5, y: track.minY, width: max(6, track.width - bw - 1.5), height: 8), cornerRadius: 4).fill()
        ("\(redPct)%" as NSString).draw(
            in: CGRect(x: track.maxX + 4, y: headerCard.minY + 10, width: 46, height: 22),
            withAttributes: [.font: UIFont.monospacedDigitSystemFont(ofSize: 16, weight: .black), .foregroundColor: cRed, .paragraphStyle: rightAlign]
        )

        // Status pill far right
        let stCol: UIColor = isNewDraftAnim ? cGreen : (payload.isDraftScreen ? cGreen : cYellow)
        let stTxt: String
        if isNewDraftAnim {
            stTxt = eng ? "NEW DRAFT" : "NEUER DRAFT"
        } else if payload.isEvaluating {
            stTxt = eng ? "CALC…" : "RECHNET…"
        } else if payload.isDraftScreen {
            stTxt = "LIVE"
        } else {
            stTxt = eng ? "WAITING" : "WARTET"
        }
        let stPill = CGRect(x: headerCard.maxX - 118, y: headerCard.minY + 8, width: 110, height: 26)
        drawRoundedCard(stPill, radius: 13, fill: stCol.withAlphaComponent(0.16), stroke: stCol.withAlphaComponent(0.55))
        (stTxt as NSString).draw(
            in: CGRect(x: stPill.minX + 4, y: stPill.minY + 5, width: stPill.width - 8, height: 16),
            withAttributes: [.font: UIFont.systemFont(ofSize: 11, weight: .black), .foregroundColor: stCol, .paragraphStyle: centerStyle]
        )

        // 2) Pure-White Signature `#1 PICK` Hero Card (y: 58..188, h: 130)
        let heroCard = CGRect(x: pad, y: 58, width: innerW, height: 130)
        if let topName = payload.topPickName, !topName.isEmpty {
            let pickFlash = max(0, 1.0 - (CACurrentMediaTime() - pickChangeAnimStart) / 0.55)
            let heroStroke = pickFlash > 0.05 ? cGreen.withAlphaComponent(CGFloat(pickFlash)) : UIColor.clear
            drawRoundedCard(heroCard, radius: 16, fill: cWhite, stroke: heroStroke)

            let hasPartner = !payload.topPickIsBan && payload.topPartnerKey != nil && payload.topPartnerName != nil
            let textX: CGFloat
            if hasPartner, let pKey = payload.topPartnerKey, let pName = payload.topPartnerName {
                let p1 = CGRect(x: heroCard.minX + 14, y: heroCard.minY + 29, width: 72, height: 72)
                let p2 = CGRect(x: p1.maxX + 16, y: heroCard.minY + 29, width: 72, height: 72)
                drawBrawlerPortrait(key: payload.topPickKey ?? topName, in: p1, cornerRadius: 15, borderColor: UIColor(white: 0, alpha: 0.14), fallbackBg: UIColor(white: 0.9, alpha: 1), fallbackText: cInk)
                ("+" as NSString).draw(in: CGRect(x: p1.maxX, y: heroCard.minY + 52, width: 16, height: 22), withAttributes: [.font: UIFont.systemFont(ofSize: 17, weight: .black), .foregroundColor: cSubtle, .paragraphStyle: centerStyle])
                drawBrawlerPortrait(key: pKey, in: p2, cornerRadius: 15, borderColor: UIColor(white: 0, alpha: 0.14), fallbackBg: UIColor(white: 0.9, alpha: 1), fallbackText: cInk)
                textX = p2.maxX + 16
                ("\(topName) + \(pName)" as NSString).draw(in: CGRect(x: textX, y: heroCard.minY + 18, width: heroCard.maxX - textX - 165, height: 36), withAttributes: [.font: UIFont.systemFont(ofSize: 27, weight: .black), .foregroundColor: cInk])
            } else {
                let pr = CGRect(x: heroCard.minX + 16, y: heroCard.minY + 17, width: 96, height: 96)
                drawBrawlerPortrait(key: payload.topPickKey ?? topName, in: pr, cornerRadius: 18, borderColor: UIColor(white: 0, alpha: 0.14), fallbackBg: UIColor(white: 0.9, alpha: 1), fallbackText: cInk)
                textX = pr.maxX + 16
                (topName as NSString).draw(in: CGRect(x: textX, y: heroCard.minY + 16, width: heroCard.maxX - textX - 165, height: 42), withAttributes: [.font: UIFont.systemFont(ofSize: 34, weight: .black), .foregroundColor: cInk])
            }

            // Clean Reason line + Live ELO summary
            let reasonLine = payload.topPickReasons.prefix(2).joined(separator: " · ")
            if !reasonLine.isEmpty {
                (reasonLine as NSString).draw(
                    in: CGRect(x: textX, y: heroCard.minY + 62, width: heroCard.maxX - textX - 165, height: 22),
                    withAttributes: [.font: UIFont.systemFont(ofSize: 14, weight: .bold), .foregroundColor: cDarkMuted]
                )
            }
            if let eloStr = payload.eloSummaryText ?? activeEloSummaryText {
                ("ELO · \(eloStr)" as NSString).draw(
                    in: CGRect(x: textX, y: heroCard.minY + 92, width: heroCard.maxX - textX - 165, height: 20),
                    withAttributes: [.font: UIFont.monospacedDigitSystemFont(ofSize: 13, weight: .heavy), .foregroundColor: cGreenDark]
                )
            }

            if let pct = payload.topPickWinPercent {
                let pc = pct >= 50 ? cGreenDark : cRedDark
                ("\(pct)%" as NSString).draw(in: CGRect(x: heroCard.maxX - 166, y: heroCard.minY + 22, width: 150, height: 56), withAttributes: [.font: UIFont.monospacedDigitSystemFont(ofSize: 48, weight: .black), .foregroundColor: pc, .paragraphStyle: rightAlign])
                let sub = payload.topInstantDeltaText.map { "\($0) · \(payload.edgeText)" } ?? payload.edgeText
                (sub as NSString).draw(in: CGRect(x: heroCard.maxX - 176, y: heroCard.minY + 84, width: 160, height: 18), withAttributes: [.font: UIFont.monospacedDigitSystemFont(ofSize: 13.5, weight: .bold), .foregroundColor: pc, .paragraphStyle: rightAlign])
            } else if payload.topPickIsBan {
                ("BAN" as NSString).draw(in: CGRect(x: heroCard.maxX - 150, y: heroCard.minY + 40, width: 134, height: 46), withAttributes: [.font: UIFont.systemFont(ofSize: 36, weight: .black), .foregroundColor: cRedDark, .paragraphStyle: rightAlign])
            }
        } else {
            drawRoundedCard(heroCard, radius: 16, fill: cSurface, stroke: cHairline)
            let msg: String
            if payload.phase == "finished" {
                if payload.blueWinChance >= 0.5 {
                    msg = eng ? "Draft done · Blue Edge (\(bluePct)%)" : "Draft fertig · Vorteil Blau (\(bluePct)%)"
                } else {
                    msg = eng ? "Draft done · Red Edge (\(redPct)%)" : "Draft fertig · Vorteil Rot (\(redPct)%)"
                }
            } else {
                msg = payload.statusText
            }
            (msg as NSString).draw(in: CGRect(x: heroCard.minX + 20, y: heroCard.midY - 14, width: heroCard.width - 40, height: 28), withAttributes: [.font: UIFont.systemFont(ofSize: 22, weight: .bold), .foregroundColor: cWhite])
        }

        // 3) Compact Bottom Row (y: 196..270, h: 74): Top-3 Spacious Alternatives OR ELO Strip
        let botRect = CGRect(x: pad, y: 196, width: innerW, height: 74)
        if !payload.alternatives.isEmpty {
            let count = min(3, payload.alternatives.count)
            let gap: CGFloat = 10
            let cw = (innerW - gap * CGFloat(count - 1)) / CGFloat(count)
            for i in 0..<count {
                let item = payload.alternatives[i]
                let box = CGRect(x: pad + CGFloat(i) * (cw + gap), y: botRect.minY, width: cw, height: botRect.height)
                drawRoundedCard(box, radius: 13, fill: cSurface, stroke: cHairline)
                let col = item.winPercent >= 52 ? cGreen : (item.winPercent < 47 ? cRed : cWhite)
                let val = payload.topPickIsBan ? "+\(item.winPercent)" : "\(item.winPercent)%"
                if !payload.topPickIsBan, let pKey = item.partnerKey, let pName = item.partnerName {
                    drawBrawlerPortrait(key: item.key, in: CGRect(x: box.minX + 8, y: box.minY + 10, width: 34, height: 34), cornerRadius: 8, borderColor: cHairline, fallbackBg: cElevated, fallbackText: cLightMuted)
                    ("+" as NSString).draw(in: CGRect(x: box.minX + 42, y: box.minY + 19, width: 10, height: 14), withAttributes: [.font: UIFont.systemFont(ofSize: 11, weight: .black), .foregroundColor: cLightMuted, .paragraphStyle: centerStyle])
                    drawBrawlerPortrait(key: pKey, in: CGRect(x: box.minX + 52, y: box.minY + 10, width: 34, height: 34), cornerRadius: 8, borderColor: cHairline, fallbackBg: cElevated, fallbackText: cLightMuted)
                    (val as NSString).draw(in: CGRect(x: box.minX + 90, y: box.minY + 14, width: box.width - 100, height: 24), withAttributes: [.font: UIFont.monospacedDigitSystemFont(ofSize: 20, weight: .black), .foregroundColor: col, .paragraphStyle: rightAlign])
                    ("\(item.name) + \(pName)" as NSString).draw(in: CGRect(x: box.minX + 8, y: box.minY + 49, width: box.width - 16, height: 18), withAttributes: [.font: UIFont.systemFont(ofSize: 12.5, weight: .bold), .foregroundColor: cWhite])
                } else {
                    drawBrawlerPortrait(key: item.key, in: CGRect(x: box.minX + 10, y: box.midY - 24, width: 48, height: 48), cornerRadius: 11, borderColor: cHairline, fallbackBg: cElevated, fallbackText: cLightMuted)
                    (val as NSString).draw(in: CGRect(x: box.minX + 64, y: box.minY + 12, width: box.width - 76, height: 26), withAttributes: [.font: UIFont.monospacedDigitSystemFont(ofSize: 22, weight: .black), .foregroundColor: payload.topPickIsBan ? cYellow : col, .paragraphStyle: rightAlign])
                    (item.name as NSString).draw(in: CGRect(x: box.minX + 64, y: box.minY + 41, width: box.width - 76, height: 20), withAttributes: [.font: UIFont.systemFont(ofSize: 15, weight: .bold), .foregroundColor: cWhite, .paragraphStyle: rightAlign])
                }
            }
        } else {
            drawRoundedCard(botRect, radius: 13, fill: cSurface, stroke: cHairline)
            let footer = (payload.eloSummaryText ?? activeEloSummaryText).map { "ELO · \($0)" } ?? "slesdrafts.com · Slengine Kompakt"
            (footer as NSString).draw(in: CGRect(x: botRect.minX + 18, y: botRect.midY - 11, width: botRect.width - 36, height: 22), withAttributes: [.font: UIFont.monospacedDigitSystemFont(ofSize: 15, weight: .bold), .foregroundColor: cGreen, .paragraphStyle: centerStyle])
        }
    }

    private enum OverlayGlyph { case dot, check, warning }

    /// Flat Klar vector glyphs (dot, check & warning instead of Unicode text glyphs, so the HUD never depends on font emoji rendering).
    private func drawGlyph(_ glyph: OverlayGlyph, in rect: CGRect, color: UIColor) {
        let s = min(rect.width, rect.height)
        func pt(_ x: CGFloat, _ y: CGFloat) -> CGPoint {
            CGPoint(x: rect.minX + (x / 12.0) * s, y: rect.minY + (y / 12.0) * s)
        }
        color.setFill()
        color.setStroke()
        switch glyph {
        case .dot:
            UIBezierPath(ovalIn: CGRect(x: rect.minX, y: rect.minY, width: s, height: s)).fill()
        case .check:
            let p = UIBezierPath()
            p.move(to: pt(2.4, 6.4))
            p.addLine(to: pt(5.0, 9.0))
            p.addLine(to: pt(9.8, 3.2))
            p.lineWidth = max(1.5, s * 0.15)
            p.lineCapStyle = .round
            p.lineJoinStyle = .round
            p.stroke()
        case .warning:
            let tri = UIBezierPath()
            tri.move(to: pt(6, 1.4))
            tri.addLine(to: pt(11.0, 10.4))
            tri.addLine(to: pt(1.0, 10.4))
            tri.close()
            tri.lineWidth = max(1.2, s * 0.12)
            tri.lineJoinStyle = .round
            tri.stroke()
            UIBezierPath(roundedRect: CGRect(x: rect.minX + s * 0.455, y: rect.minY + s * 0.38, width: s * 0.09, height: s * 0.28), cornerRadius: s * 0.045).fill()
            UIBezierPath(ovalIn: CGRect(x: rect.minX + s * 0.45, y: rect.minY + s * 0.72, width: s * 0.10, height: s * 0.10)).fill()
        }
    }

    /// CoreGraphics vector replica of Slesdrafts `NOTE_P` chess pick grade icons (zero emojis).
    private func drawGradeIcon(_ grade: PickGrade, in rect: CGRect) {
        let circle = UIBezierPath(ovalIn: rect)
        uiColor(hex: grade.colorHex).setFill()
        circle.fill()
        UIColor(white: 0.0, alpha: 0.75).setStroke()
        circle.lineWidth = 1.2
        circle.stroke()

        let inset = rect.insetBy(dx: rect.width * 0.16, dy: rect.height * 0.16)
        let ink = UIColor(red: 0.04, green: 0.04, blue: 0.04, alpha: 1.0)
        func pt(_ x: CGFloat, _ y: CGFloat) -> CGPoint {
            CGPoint(x: inset.minX + (x / 12.0) * inset.width, y: inset.minY + (y / 12.0) * inset.height)
        }

        ink.setFill()
        ink.setStroke()

        switch grade {
        case .brill:
            let p = UIBezierPath()
            p.move(to: pt(6, 1.8))
            p.addLine(to: pt(10, 6))
            p.addLine(to: pt(6, 10.2))
            p.addLine(to: pt(2, 6))
            p.close()
            p.fill()
        case .best:
            let p = UIBezierPath()
            let pts: [(CGFloat, CGFloat)] = [
                (6, 1.5), (7.3, 4.4), (10.5, 4.7), (8.1, 6.8), (8.9, 10.1),
                (6, 8.3), (3.1, 10.1), (3.9, 6.8), (1.5, 4.7), (4.7, 4.4)
            ]
            p.move(to: pt(pts[0].0, pts[0].1))
            for item in pts.dropFirst() { p.addLine(to: pt(item.0, item.1)) }
            p.close()
            p.fill()
        case .gut:
            let p = UIBezierPath()
            p.move(to: pt(6, 2.2))
            p.addLine(to: pt(9.8, 6.4))
            p.addLine(to: pt(7.4, 6.4))
            p.addLine(to: pt(7.4, 9.8))
            p.addLine(to: pt(4.6, 9.8))
            p.addLine(to: pt(4.6, 6.4))
            p.addLine(to: pt(2.2, 6.4))
            p.close()
            p.fill()
        case .komf:
            let p = UIBezierPath()
            p.move(to: pt(6, 9.8))
            p.addCurve(to: pt(2.0, 5.0), controlPoint1: pt(3.2, 8.0), controlPoint2: pt(2.0, 6.7))
            p.addCurve(to: pt(6.0, 3.8), controlPoint1: pt(2.0, 3.1), controlPoint2: pt(4.3, 2.2))
            p.addCurve(to: pt(10.0, 5.0), controlPoint1: pt(7.7, 2.2), controlPoint2: pt(10.0, 3.1))
            p.addCurve(to: pt(6.0, 9.8), controlPoint1: pt(10.0, 6.7), controlPoint2: pt(8.8, 8.0))
            p.close()
            p.fill()
        case .ok:
            let bar = CGRect(x: inset.minX + inset.width * 0.2, y: inset.midY - inset.height * 0.09, width: inset.width * 0.6, height: inset.height * 0.18)
            UIBezierPath(roundedRect: bar, cornerRadius: 1.5).fill()
        case .ung:
            let p = UIBezierPath()
            p.move(to: pt(6, 9.8))
            p.addLine(to: pt(9.8, 5.6))
            p.addLine(to: pt(7.4, 5.6))
            p.addLine(to: pt(7.4, 2.2))
            p.addLine(to: pt(4.6, 2.2))
            p.addLine(to: pt(4.6, 5.6))
            p.addLine(to: pt(2.2, 5.6))
            p.close()
            p.fill()
        case .fehl:
            let p = UIBezierPath()
            p.move(to: pt(3.2, 3.2))
            p.addLine(to: pt(8.8, 8.8))
            p.move(to: pt(8.8, 3.2))
            p.addLine(to: pt(3.2, 8.8))
            p.lineWidth = 2.0
            p.lineCapStyle = .round
            p.stroke()
        case .patz:
            let bar = CGRect(x: inset.midX - inset.width * 0.09, y: inset.minY + inset.height * 0.16, width: inset.width * 0.18, height: inset.height * 0.42)
            UIBezierPath(roundedRect: bar, cornerRadius: 1.5).fill()
            let dot = CGRect(x: inset.midX - inset.width * 0.10, y: inset.minY + inset.height * 0.68, width: inset.width * 0.20, height: inset.height * 0.20)
            UIBezierPath(ovalIn: dot).fill()
        }
    }

    private func drawLogoMark(in rect: CGRect) {
        if let officialLogo = OfficialAssetLoader.shared.logoMark,
           let ctx = UIGraphicsGetCurrentContext() {
            let clipPath = UIBezierPath(roundedRect: rect, cornerRadius: 8)
            ctx.saveGState()
            clipPath.addClip()
            officialLogo.draw(in: rect)
            ctx.restoreGState()
            return
        }

        let path = UIBezierPath(roundedRect: rect, cornerRadius: 8)
        UIColor(red: 0.047, green: 0.047, blue: 0.047, alpha: 1.0).setFill()
        path.fill()

        UIColor(red: 0.243, green: 0.812, blue: 0.557, alpha: 0.85).setStroke()
        path.lineWidth = 1.6
        path.stroke()

        let center = NSMutableParagraphStyle()
        center.alignment = .center
        ("S" as NSString).draw(
            in: CGRect(x: rect.minX, y: rect.minY + 4, width: rect.width, height: 20),
            withAttributes: [
                .font: UIFont.systemFont(ofSize: 16, weight: .black),
                .foregroundColor: UIColor.white,
                .paragraphStyle: center
            ]
        )
    }

    private func drawBrawlerPortrait(
        key: String,
        in rect: CGRect,
        cornerRadius: CGFloat,
        borderColor: UIColor,
        fallbackBg: UIColor,
        fallbackText: UIColor
    ) {
        let clipPath = UIBezierPath(roundedRect: rect, cornerRadius: cornerRadius)
        fallbackBg.setFill()
        clipPath.fill()

        if let img = BrawlerPortraitCache.shared.cachedImage(for: key) {
            if let ctx = UIGraphicsGetCurrentContext() {
                ctx.saveGState()
                clipPath.addClip()
                let imgSize = img.size
                if imgSize.width > 0 && imgSize.height > 0 {
                    let scale = max(rect.width / imgSize.width, rect.height / imgSize.height)
                    let drawW = imgSize.width * scale
                    let drawH = imgSize.height * scale
                    let drawRect = CGRect(
                        x: rect.midX - drawW / 2,
                        y: rect.midY - drawH / 2,
                        width: drawW,
                        height: drawH
                    )
                    img.draw(in: drawRect)
                } else {
                    img.draw(in: rect)
                }
                ctx.restoreGState()
            }
        } else {
            let name = BrawlerCatalog.displayName(for: key)
            let initials = String(name.prefix(2)).uppercased()
            let center = NSMutableParagraphStyle()
            center.alignment = .center
            let fontSize = max(11, rect.width * 0.34)
            (initials as NSString).draw(
                in: CGRect(x: rect.minX, y: rect.midY - fontSize * 0.6, width: rect.width, height: fontSize * 1.3),
                withAttributes: [
                    .font: UIFont.systemFont(ofSize: fontSize, weight: .heavy),
                    .foregroundColor: fallbackText,
                    .paragraphStyle: center
                ]
            )
        }

        borderColor.setStroke()
        clipPath.lineWidth = 1.5
        clipPath.stroke()
    }

    private func drawRoundedCard(_ rect: CGRect, radius: CGFloat, fill: UIColor, stroke: UIColor) {
        let path = UIBezierPath(roundedRect: rect, cornerRadius: radius)
        fill.setFill()
        path.fill()
        if stroke != .clear {
            stroke.setStroke()
            path.lineWidth = 1.2
            path.stroke()
        }
    }

    private func uiColor(hex: UInt32) -> UIColor {
        let r = CGFloat((hex >> 16) & 0xFF) / 255.0
        let g = CGFloat((hex >> 8) & 0xFF) / 255.0
        let b = CGFloat(hex & 0xFF) / 255.0
        return UIColor(red: r, green: g, blue: b, alpha: 1.0)
    }

    private func makeSampleBuffer(from pixelBuffer: CVPixelBuffer) -> CMSampleBuffer? {
        var formatDesc: CMVideoFormatDescription?
        let fmtStatus = CMVideoFormatDescriptionCreateForImageBuffer(
            allocator: kCFAllocatorDefault,
            imageBuffer: pixelBuffer,
            formatDescriptionOut: &formatDesc
        )
        guard fmtStatus == noErr, let format = formatDesc else { return nil }

        frameIndex += 1
        var timing = CMSampleTimingInfo(
            duration: CMTime(value: 1, timescale: 1),
            presentationTimeStamp: CMTime(value: frameIndex, timescale: 1),
            decodeTimeStamp: .invalid
        )

        var sampleBufferOut: CMSampleBuffer?
        let sbStatus = CMSampleBufferCreateReadyWithImageBuffer(
            allocator: kCFAllocatorDefault,
            imageBuffer: pixelBuffer,
            formatDescription: format,
            sampleTiming: &timing,
            sampleBufferOut: &sampleBufferOut
        )
        guard sbStatus == noErr, let sampleBuffer = sampleBufferOut else { return nil }

        if let attachments = CMSampleBufferGetSampleAttachmentsArray(sampleBuffer, createIfNecessary: true) {
            let dict = unsafeBitCast(CFArrayGetValueAtIndex(attachments, 0), to: CFMutableDictionary.self)
            CFDictionarySetValue(
                dict,
                Unmanaged.passUnretained(kCMSampleAttachmentKey_DisplayImmediately).toOpaque(),
                Unmanaged.passUnretained(kCFBooleanTrue).toOpaque()
            )
        }
        return sampleBuffer
    }
}

extension FloatingPiPController: AVPictureInPictureControllerDelegate {
    nonisolated func pictureInPictureControllerWillStartPictureInPicture(_ pictureInPictureController: AVPictureInPictureController) {
        Task { @MainActor in
            self.isPiPActive = true
        }
    }

    nonisolated func pictureInPictureControllerDidStopPictureInPicture(_ pictureInPictureController: AVPictureInPictureController) {
        Task { @MainActor in
            self.isPiPActive = false
        }
    }

    nonisolated func pictureInPictureController(
        _ pictureInPictureController: AVPictureInPictureController,
        failedToStartPictureInPictureWithError error: Error
    ) {
        Task { @MainActor in
            self.isPiPActive = false
        }
    }
}

extension FloatingPiPController: AVPictureInPictureSampleBufferPlaybackDelegate {
    nonisolated func pictureInPictureController(
        _ pictureInPictureController: AVPictureInPictureController,
        setPlaying playing: Bool
    ) {}

    nonisolated func pictureInPictureControllerTimeRangeForPlayback(
        _ pictureInPictureController: AVPictureInPictureController
    ) -> CMTimeRange {
        CMTimeRange(start: .negativeInfinity, duration: .positiveInfinity)
    }

    nonisolated func pictureInPictureControllerIsPlaybackPaused(
        _ pictureInPictureController: AVPictureInPictureController
    ) -> Bool {
        false
    }

    nonisolated func pictureInPictureController(
        _ pictureInPictureController: AVPictureInPictureController,
        didTransitionToRenderSize newRenderSize: CMVideoDimensions
    ) {
        Task { @MainActor in
            self.renderAndEnqueueFrame()
        }
    }

    nonisolated func pictureInPictureController(
        _ pictureInPictureController: AVPictureInPictureController,
        skipByInterval skipInterval: CMTime,
        completion completionHandler: @escaping () -> Void
    ) {
        completionHandler()
    }
}

/// Hosts `FloatingPiPController.displayLayer` in the active SwiftUI view hierarchy.
struct PiPDisplayLayerHostView: UIViewRepresentable {
    let displayLayer: AVSampleBufferDisplayLayer

    func makeUIView(context: Context) -> PiPLayerContainerView {
        PiPLayerContainerView(displayLayer: displayLayer)
    }

    func updateUIView(_ uiView: PiPLayerContainerView, context: Context) {
        uiView.setNeedsLayout()
    }
}

final class PiPLayerContainerView: UIView {
    private let displayLayer: AVSampleBufferDisplayLayer

    init(displayLayer: AVSampleBufferDisplayLayer) {
        self.displayLayer = displayLayer
        super.init(frame: .zero)
        backgroundColor = .black
        clipsToBounds = true
        layer.addSublayer(displayLayer)
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        displayLayer.frame = bounds
        CATransaction.commit()
    }
}
