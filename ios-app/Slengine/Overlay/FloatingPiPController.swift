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
    private var gradeToastBetter: String?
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
        if slim { return CGSize(width: HudStyles.slimSize.width * 3, height: HudStyles.slimSize.height * 3) }
        if look.style != .classic {
            let s = HudStyles.size(look, hudModel, fresh: hudFresh)
            // Wide windows are shown about as wide as half the screen, the others larger.
            let k: CGFloat = s.width > 400 ? 2 : 3
            return CGSize(width: s.width * k, height: s.height * k)
        }
        return isCompactMode ? CGSize(width: 800, height: 280) : CGSize(width: 800, height: 456)
    }
    private var isSetupDone = false

    // MARK: Looks besides "Classic"

    /// How the window looks and behaves, from the settings.
    var look = OverlayLook() {
        didSet {
            guard look != oldValue else { return }
            motion.off = look.reduceMotion
            if look.style != oldValue.style || look.card != oldValue.card { motion.forget() }
            prefetchFigures(currentPayload)
            prefetchParts()
            renderAndEnqueueFrame()
        }
    }
    /// What the player owns, for the build next to the name.
    var gear: OwnedGear? {
        didSet { if gear != oldValue { prefetchParts(); renderAndEnqueueFrame() } }
    }
    private let motion = HudMotion(clock: CACurrentMediaTime)
    private let fade = HudFade()
    private var motionTimer: Timer?
    private var lastPicture: CGImage?
    private var lastDrawn: (model: HudModel, fresh: HudFresh?, look: OverlayLook)?
    private var completeSince: CFTimeInterval?

    private var hudModel: HudModel {
        HudModel.from(currentPayload, english: currentPayload.english ?? activeEnglish, elo: activeElo, gear: gear)
    }

    /// "Classic" draws from the payload and takes only the build and the plan from here.
    private func classicModel(_ payload: LiveBridgePayload) -> HudModel {
        HudModel.from(payload, english: payload.english ?? activeEnglish, elo: activeElo, gear: gear).dressed(build: look.build)
    }

    private func prefetchParts() {
        guard look.build else { return }
        let parts = hudModel.partURLs
        if !parts.isEmpty { BrawlerPortraitCache.shared.prefetchParts(parts) { [weak self] in self?.renderAndEnqueueFrame() } }
    }

    /// The pick that was just rated, for a moment.
    private var hudFresh: HudFresh? {
        guard look.pickMessage, gradeToastStart > 0, CACurrentMediaTime() - gradeToastStart < Self.messageTime, let key = gradeToastKey, let grade = gradeToastGrade else { return nil }
        let blue = currentPayload.bluePicks.contains { BrawlerCatalog.canonicalKey($0) == BrawlerCatalog.canonicalKey(key) }
        let better = gradeToastBetter.flatMap { BrawlerCatalog.canonicalKey($0) == BrawlerCatalog.canonicalKey(key) ? nil : $0 }
        return HudFresh(key: key, team: blue ? .blue : .red, grade: grade, delta: gradeToastDelta ?? 0, betterKey: better)
    }
    private static let messageTime: CFTimeInterval = 2.6

    /// While the match plays only a strip is left; the next draft brings the whole window back.
    private var slim: Bool {
        guard look.slimInMatch, currentPayload.isBroadcastActive, !isHeldAfterBroadcast, let since = completeSince else { return false }
        // The build and the plan stay for the final preparation (17 s in a recorded draft, the fight begins 28 s after the last pick).
        let model = hudModel.dressed(build: look.build)
        return CACurrentMediaTime() - since > (model.plan != nil || !model.ownKit.isEmpty ? 20 : 8)
    }

    private func prefetchFigures(_ payload: LiveBridgePayload) {
        guard look.style != .classic, look.figures || look.style == .broadcast else { return }
        let keys = payload.allReferencedBrawlerKeys
        if !keys.isEmpty { BrawlerPortraitCache.shared.prefetchFigures(keys: keys) { [weak self] in self?.renderAndEnqueueFrame() } }
    }

    /// Draws at full speed while something moves, then stops.
    private func keepMoving() {
        guard motionTimer == nil, motion.until > CACurrentMediaTime() else { return }
        motionTimer = Timer.scheduledTimer(withTimeInterval: 1.0 / 60, repeats: true) { [weak self] timer in
            Task { @MainActor in
                guard let self else { timer.invalidate(); return }
                let done = self.motion.until <= CACurrentMediaTime()
                if done {
                    self.motionTimer?.invalidate()
                    self.motionTimer = nil
                }
                self.renderAndEnqueueFrame()
            }
        }
    }

    private func drawLook(_ ctx: CGContext, _ size: CGSize) {
        let model = hudModel, fresh = hudFresh
        if let last = lastDrawn, last.model != model || last.fresh != fresh || last.look != look {
            // Cards that glide need no fading over, it would show them twice.
            if look.reduceMotion || last.model != model && last.look == look && HudStyles.deals(look, model) && HudStyles.deals(look, last.model) { fade.stop() } else {
                fade.change(from: lastPicture)
                motion.wake(HudFade.time)
            }
        }
        lastDrawn = (model, fresh, look)
        motion.ownPick = currentPayload.myBlueSlot.flatMap { currentPayload.bluePicks.indices.contains($0) ? currentPayload.bluePicks[$0] : nil }.flatMap { $0.isEmpty ? nil : BrawlerCatalog.canonicalKey($0) }
        if fresh != nil, !look.reduceMotion { motion.wake(max(0, gradeToastStart + 0.3 - CACurrentMediaTime())) }
        let s = HudStyles.size(look, model, fresh: fresh)
        let age = (CACurrentMediaTime() - gradeToastStart) / 0.3
        let enter = look.reduceMotion || fresh == nil ? 1 : CGFloat(1 - pow(1 - min(1, max(0, age)), 3))
        ctx.saveGState()
        ctx.scaleBy(x: size.width / s.width, y: size.height / s.height)
        HudStyles(HudContext(ctx), look, model, fresh: fresh, enter: enter, motion: motion).draw()
        ctx.restoreGState()
        fade.overlay(ctx, size)
        lastPicture = ctx.makeImage()
        keepMoving()
    }

    private static let stills = FloatingPiPController()

    /// "Classic" as a still picture for the previews in the app.
    static func classicImage(_ payload: LiveBridgePayload, compact: Bool, build: Bool = true, fresh: HudFresh? = nil) -> UIImage {
        stills.look.build = build
        let size = CGSize(width: 800, height: compact ? 280 : 456)
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        format.opaque = true
        return UIGraphicsImageRenderer(size: size, format: format).image { _ in
            let r = CGRect(origin: .zero, size: size)
            if compact { stills.drawCompactSlesdraftsOverlay(in: r, payload: payload) } else { stills.drawSlesdraftsOverlay(in: r, payload: payload) }
            if let fresh { stills.drawStillMessage(fresh, in: r, english: payload.english ?? false) }
        }
    }

    private func drawStillMessage(_ fresh: HudFresh, in rect: CGRect, english: Bool) {
        currentPayload = .statusOnly(isActive: true, text: "")
        activeEnglish = english
        gradeToastKey = fresh.key
        gradeToastGrade = fresh.grade
        gradeToastDelta = fresh.delta
        gradeToastStart = CACurrentMediaTime() - 1 // fully shown
        drawGradeToastOverlayIfActive(in: rect)
    }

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

    /// Latest `eloSummaryText`, Elo of the running set and language supplied by the main app.
    var activeEloSummaryText: String?
    var activeElo: SetElo?
    var activeEnglish: Bool = false
    /// Lobby players (name + Elo) from the Battlelog, shown under the matching picks.
    var activeLobbyPlayers: [LobbyPlayerElo] = []


    /// Set by a manual reset so the very next payload always replaces the held draft.
    private var holdReleased = false
    /// The broadcast has ended, the finished draft is still shown (status "BEREIT" instead of "LIVE").
    private var isHeldAfterBroadcast = false
    /// First / latest time a payload would have replaced a complete held draft (debounce, see `update`).
    private var newDraftSeenSince: CFTimeInterval?
    private var lastNewDraftSeenAt: CFTimeInterval = 0

    func clearStickyEndscreen() {
        holdReleased = true
    }

    /// Returns `false` when the payload was ignored to keep the last real draft on screen.
    @discardableResult
    func update(payload: LiveBridgePayload) -> Bool {
        // KEEP THE LAST REAL DRAFT VISIBLE UNTIL A GENUINELY NEW DRAFT IS RECOGNISED
        // (lobby, match, result screens, empty or partially read boards never wipe it).
        // Broadcast stopped or paused: the finished draft with its Elo prediction stays as well.
        if !holdReleased && !payload.isBroadcastActive && !payload.isDraftScreen && LiveDraftHold.isComplete(currentPayload) {
            isHeldAfterBroadcast = true
            renderAndEnqueueFrame()
            return false
        }
        isHeldAfterBroadcast = false
        if !holdReleased && payload.isBroadcastActive {
            if LiveDraftHold.shouldKeepHeld(currentPayload, over: payload) {
                newDraftSeenSince = nil
                return false
            }
            // A complete draft (Elo prediction on screen during the match) is only replaced once the new ban phase
            // has been reported for >= 3 s without a long gap (website: 4 frames in a row): single match frames
            // never wipe it. The extension re-sends the draft board at least every 2.2 s.
            if LiveDraftHold.isComplete(currentPayload) && !LiveDraftHold.isSameDraft(currentPayload, payload) && !LiveDraftHold.isReopened(currentPayload, payload) {
                let now = CACurrentMediaTime()
                if let since = newDraftSeenSince, now - lastNewDraftSeenAt <= 3.0 {
                    lastNewDraftSeenAt = now
                    if now - since < 3.0 { return false }
                } else {
                    newDraftSeenSince = now
                    lastNewDraftSeenAt = now
                    return false
                }
            }
        }
        holdReleased = false
        newDraftSeenSince = nil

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
                gradeToastDelta = payload.shownDeltas[freshKey]
                gradeToastBetter = payload.pickBetterKeys[freshKey]
                triggerGradeToastAnimation()
            }
            knownGradedKeys = currentGradeKeys
        }

        currentPayload = payload
        completeSince = LiveDraftHold.isComplete(payload) ? (completeSince ?? CACurrentMediaTime()) : nil
        prefetchFigures(payload)
        prefetchParts()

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
        return true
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

    func refreshEloOverlay(_ summary: String?, elo: SetElo? = nil) {
        activeEloSummaryText = summary
        activeElo = elo
        renderAndEnqueueFrame()
    }

    /// Runs a smooth 20 FPS CoreGraphics entrance animation for 2.6 seconds (exact `LV.neuT < 2600` duration)
    /// inside the floating PiP video window whenever a new draft is recognized.
    func triggerNewDraftAnimation() {
        guard look.style == .classic, !look.reduceMotion else { return }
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
        guard look.style == .classic, !look.reduceMotion else { return }
        pickChangeAnimStart = CACurrentMediaTime()
        startOverlayAnimationLoop()
    }

    /// 2.2 s chess-style grade toast overlay (`!! BRILLANT +4,2P`, `? FEHLER -6,1P`, etc.) when a pick locks in.
    private func triggerGradeToastAnimation() {
        gradeToastStart = CACurrentMediaTime()
        startOverlayAnimationLoop()
        guard look.style != .classic || look.reduceMotion else { return }
        // Once more when the message is over.
        DispatchQueue.main.asyncAfter(deadline: .now() + Self.messageTime + 0.03) { [weak self] in self?.renderAndEnqueueFrame() }
    }

    private func startOverlayAnimationLoop() {
        guard animationTimer == nil, look.style == .classic, !look.reduceMotion else { return }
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
        let whole = CGRect(x: 0, y: 0, width: width, height: height)
        if width == Int(HudStyles.slimSize.width * 3) {
            ctx.scaleBy(x: 3, y: 3)
            HudStyles.drawSlim(HudContext(ctx), hudModel)
        } else if look.style != .classic {
            drawLook(ctx, whole.size)
        } else {
            if isCompactMode { drawCompactSlesdraftsOverlay(in: whole, payload: payload) } else { drawSlesdraftsOverlay(in: whole, payload: payload) }
            if look.pickMessage { drawGradeToastOverlayIfActive(in: whole) }
        }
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
        let model = classicModel(payload)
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
        let statusPillW: CGFloat = isNewDraftAnim ? 110 : 70
        let statusPillRect = CGRect(x: headerCard.maxX - statusPillW - 10, y: headerCard.midY - 15, width: statusPillW, height: 30)
        let statusColor: UIColor
        let statusLabel: String
        let isServerPaused = payload.statusText == SlesdraftsApp.pausedText(english: eng)
        if isServerPaused {
            statusColor = cYellow
            statusLabel = "PAUSE"
        } else if isNewDraftAnim {
            statusColor = cGreen
            statusLabel = eng ? L("NEW DRAFT") : "NEUER DRAFT"
        } else if payload.isEvaluating {
            statusColor = cYellow
            statusLabel = eng ? L("CALC…") : "RECHNET"
        } else if payload.isDraftScreen && !isHeldAfterBroadcast {
            statusColor = cGreen
            statusLabel = "LIVE"
        } else if payload.isBroadcastActive && !isHeldAfterBroadcast {
            statusColor = cYellow
            statusLabel = eng ? L("WAITING") : "WARTET"
        } else {
            statusColor = cSubtle
            statusLabel = eng ? L("READY") : "BEREIT"
        }
        // Klar: no pill, just a small status dot + a quiet grey label (colour only on the dot).
        let dotAlpha: CGFloat = payload.isDraftScreen ? (0.45 + 0.55 * slowPulse) : 1.0
        statusColor.withAlphaComponent(dotAlpha).setFill()
        UIBezierPath(ovalIn: CGRect(x: statusPillRect.minX + 4, y: statusPillRect.midY - 3.5, width: 7, height: 7)).fill()
        (statusLabel as NSString).draw(
            in: CGRect(x: statusPillRect.minX + 16, y: statusPillRect.midY - 8, width: statusPillW - 16, height: 16),
            withAttributes: [
                .font: OverlayFont.ui(11.5, .bold),
                .foregroundColor: cLightMuted
            ]
        )
        _ = pulseAlpha

        // Big, clean Blue vs Red Win-Chance Bar in header center-right
        let clampedBlue = min(0.99, max(0.01, payload.blueWinChance))
        let bluePct = Int((clampedBlue * 100.0).rounded())
        let redPct = 100 - bluePct
        let winAreaRight = statusPillRect.minX - 14
        let winAreaW: CGFloat = 300
        let winAreaLeft = winAreaRight - winAreaW

        ("\(bluePct)%" as NSString).draw(
            in: CGRect(x: winAreaLeft, y: headerCard.midY - 15, width: 60, height: 30),
            withAttributes: [
                .font: OverlayFont.digits(23, .black),
                .foregroundColor: cBlue
            ]
        )
        ("\(redPct)%" as NSString).draw(
            in: CGRect(x: winAreaRight - 60, y: headerCard.midY - 15, width: 60, height: 30),
            withAttributes: [
                .font: OverlayFont.digits(23, .black),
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
        if let mn = displayMapName(payload) {
            mapTitleText = mn
        } else if payload.isDraftScreen {
            mapTitleText = eng ? L("Reading map …") : "Map wird gelesen …"
        } else {
            mapTitleText = "Slengine Live"
        }
        (mapTitleText as NSString).draw(
            in: CGRect(x: textX, y: headerCard.minY + 9, width: textW, height: 26),
            withAttributes: [
                .font: OverlayFont.ui(21, .black),
                .foregroundColor: payload.mapName != nil ? cWhite : cLightMuted
            ]
        )

        var subX = textX
        if let modeImg = OfficialAssetLoader.shared.modeIcon(for: payload.modeKey) {
            modeImg.draw(in: CGRect(x: subX, y: headerCard.minY + 38, width: 16, height: 16))
            subX += 20
        }
        let fpShort = (payload.firstPick == "blau") ? (eng ? L("Blue FP") : "Blau FP") : (eng ? L("Red FP") : "Rot FP")
        let phaseShort: String
        switch payload.phase {
        case "ban": phaseShort = eng ? L("Ban Phase") : "Ban-Phase"
        case "finished": phaseShort = eng ? L("Draft done") : "Draft fertig"
        case "pick": phaseShort = "Pick \(min(6, payload.bluePicks.count + payload.redPicks.count + 1))/6"
        default: phaseShort = eng ? L("Ready") : "Bereit"
        }
        let modeName = mode?.displayName.uppercased() ?? "RANKED"
        let subLine = payload.isDraftScreen ? "\(modeName) · \(phaseShort) · \(fpShort)" : modeName
        (subLine as NSString).draw(
            in: CGRect(x: subX, y: headerCard.minY + 38, width: max(80, winAreaLeft - subX - 8), height: 17),
            withAttributes: [
                .font: OverlayFont.ui(12.5, .bold),
                .foregroundColor: cLightMuted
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
            deltas: payload.shownDeltas,
            betterKeys: payload.pickBetterKeys,
            mySlotIndex: payload.myBlueSlot,
            lobby: activeLobbyPlayers.filter { $0.isOurs },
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
            deltas: payload.shownDeltas,
            betterKeys: payload.pickBetterKeys,
            lobby: activeLobbyPlayers.filter { !$0.isOurs },
            eng: eng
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
                eyebrowText = eng ? L("#1 BEST BAN") : "#1 BESTER BAN"
                eyebrowColor = cYellow
            } else if payload.isEvaluating && payload.topPickWinPercent == nil && !isEnemyTurn {
                eyebrowText = eng ? L("Plan B") : "Plan B"
                eyebrowColor = cYellow
            } else if isEnemyTurn {
                eyebrowText = hasPartner
                    ? (eng ? L("ENEMY DOUBLE PICK") : "GEGNER DOPPEL-PICK")
                    : (eng ? L("ENEMY TURN") : "GEGNER AM ZUG")
                eyebrowColor = cRed
            } else {
                let filterSuffix = payload.pool.map { " · \($0.tag)" } ?? ""

                if payload.myBlueSlot != nil && payload.isMyTurnNow == false {
                    eyebrowText = hasPartner
                        ? (eng ? L("MATE DOUBLE PICK") : "MATE DOPPEL-PICK")
                        : (eng ? L("MATE TURN · #1 PICK") : "MATE AM ZUG · #1 PICK")
                    eyebrowColor = cBlue
                } else if payload.filterMissed == true, let pool = payload.pool {
                    eyebrowText = pool.missedText(english: eng).uppercased()
                    eyebrowColor = cYellow
                } else {
                    eyebrowText = hasPartner
                        ? (eng ? L("YOUR DOUBLE PICK\(filterSuffix)") : "DEIN DOPPEL-PICK\(filterSuffix)")
                        : (eng ? L("YOUR TURN · #1 PICK\(filterSuffix)") : "DU BIST DRAN · #1 PICK\(filterSuffix)")
                    eyebrowColor = cGreen
                }
            }

            drawGlyph(.dot, in: CGRect(x: rightX + 3, y: eyebrowY + 4.5, width: 7, height: 7), color: eyebrowColor)
            (eyebrowText as NSString).draw(
                in: CGRect(x: rightX + 15, y: eyebrowY, width: rightW - 17, height: 17),
                withAttributes: [
                    .font: OverlayFont.ui(12.5, .black),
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
                    withAttributes: [.font: OverlayFont.ui(16, .black), .foregroundColor: cSubtle, .paragraphStyle: centerStyle]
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
                    in: CGRect(x: heroTextX, y: heroCard.minY + 15, width: heroCard.maxX - heroTextX - 118, height: 28),
                    withAttributes: [.font: OverlayFont.ui(18, .black), .foregroundColor: cInk]
                )
                for (key, r) in [(payload.topPickKey ?? topName, p1Rect), (partnerKey, p2Rect)] { drawParts(model.kit(key), centeredAt: r.midX, y: r.maxY + 17, size: 25) }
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
                drawCalled(topName, model.kit(payload.topPickKey ?? topName), in: CGRect(x: heroTextX, y: heroCard.minY + 14, width: heroCard.maxX - heroTextX - 118, height: 32), size: 26, icon: 30, color: cInk)
            }

            if !payload.topPickIsBan, payload.topPickWinPercent != nil {
                let gain = shortPoints(payload.topInstantDeltaText ?? SlengineAnalytics.formatPoints(0, english: eng))
                let pctColor = gain.hasPrefix("−") ? cRedDark : cGreenDark
                drawFittedNumber(gain, in: CGRect(x: heroCard.maxX - 112, y: heroCard.minY + 10, width: 100, height: 42),
                                 maxSize: 36, minSize: 22, color: pctColor, align: rightAlign)
            } else if payload.topPickIsBan {
                ("BAN" as NSString).draw(
                    in: CGRect(x: heroCard.maxX - 88, y: heroCard.minY + 16, width: 76, height: 36),
                    withAttributes: [
                        .font: OverlayFont.ui(28, .black),
                        .foregroundColor: cRedDark,
                        .paragraphStyle: rightAlign
                    ]
                )
            }

            // Clean, legible reason line directly under name (no tiny micro-chips!)
            let mainReason = (look.build ? model.moves.first?.note : nil) ?? payload.topPickReasons.prefix(2).joined(separator: " · ")
            if !mainReason.isEmpty {
                (mainReason as NSString).draw(
                    in: CGRect(x: heroTextX, y: heroCard.minY + 52, width: heroCard.maxX - heroTextX - 12, height: 34),
                    withAttributes: [
                        .font: OverlayFont.ui(13, .bold),
                        .foregroundColor: cDarkMuted
                    ]
                )
            }

            // Clean Bottom Info Bar inside White Hero Card: Counter Danger OR Live ELO Prediction (`2:0 / 2:1 / 1:2 / 0:2`)!
            let footerStrip = CGRect(x: heroCard.minX + 10, y: heroCard.maxY - 38, width: heroCard.width - 20, height: 28)
            if let dangerName = payload.dangerCounterName {
                drawRoundedCard(footerStrip, radius: 8, fill: UIColor(red: 1.0, green: 0.78, blue: 0.25, alpha: 0.22), stroke: UIColor(red: 0.85, green: 0.58, blue: 0.0, alpha: 0.55))
                let warnInk = UIColor(red: 0.55, green: 0.34, blue: 0.0, alpha: 1.0)
                let warnTxt = eng
                    ? L("Counter risk: \(dangerName) \(payload.dangerCostText ?? "")")
                    : "Konter: \(dangerName) \(payload.dangerCostText ?? "")"
                drawGlyph(.warning, in: CGRect(x: footerStrip.minX + 10, y: footerStrip.midY - 7, width: 14, height: 14), color: warnInk)
                (warnTxt as NSString).draw(
                    in: CGRect(x: footerStrip.minX + 30, y: footerStrip.minY + 5.5, width: footerStrip.width - 40, height: 17),
                    withAttributes: [.font: OverlayFont.ui(12.5, .heavy), .foregroundColor: UIColor(red: 0.55, green: 0.34, blue: 0.0, alpha: 1.0)]
                )
            } else if let choice = activeChoiceRating(payload: payload, eng: eng) {
                // Rating of the brawler the acting team is hovering, right inside the suggestion (replaces the Elo line).
                drawRoundedCard(footerStrip, radius: 8, fill: choice.color.withAlphaComponent(0.16), stroke: choice.color.withAlphaComponent(0.55))
                (choice.text as NSString).draw(
                    in: CGRect(x: footerStrip.minX + 10, y: footerStrip.minY + 5.5, width: footerStrip.width - 20, height: 17),
                    withAttributes: [
                        .font: OverlayFont.digits(12.5, .heavy),
                        .foregroundColor: cInk,
                        .paragraphStyle: centerStyle
                    ]
                )
            }
        } else if payload.phase == "finished" {
            // No extra "Draft-Zeugnis" label (the header dot already says LIVE): the card starts at the top.
            let fullEndCard = CGRect(x: rightX, y: bodyTop, width: rightW, height: bodyH)
            drawFinishedDraftEndscreen(
                in: fullEndCard,
                payload: payload,
                bluePct: bluePct,
                redPct: redPct,
                eng: eng,
                model: model
            )
            return
        } else {
            drawGlyph(.dot, in: CGRect(x: rightX + 3, y: eyebrowY + 4.5, width: 7, height: 7), color: cSubtle)
            ((eng ? L("SLENGINE PICKS") : "SLENGINE VORSCHLÄGE") as NSString).draw(
                in: CGRect(x: rightX + 15, y: eyebrowY, width: rightW - 17, height: 17),
                withAttributes: [.font: OverlayFont.ui(12.5, .black), .foregroundColor: cSubtle]
            )
            drawRoundedCard(heroCard, radius: 16, fill: cSurface, stroke: cHairlineStrong)
            let title: String
            let titleHasCheck = payload.isEvaluating && payload.mapName != nil
            if payload.statusText == SlesdraftsApp.pausedText(english: eng) {
                title = eng ? L("Slengine paused") : "Slengine pausiert"
            } else if payload.isEvaluating, let mn = payload.mapName {
                title = eng ? L("\(mn) · Calculating …") : "\(mn) · Rechne …"
            } else if payload.isDraftScreen, payload.statusText == SlesdraftsApp.noAnswerText(english: eng), let mn = payload.mapName {
                title = mn
            } else if payload.isDraftScreen {
                title = eng ? L("Draft detected · Reading map …") : "Draft erkannt · Lese Map …"
            } else {
                title = eng ? L("Waiting for Brawl Stars …") : "Warte auf Brawl Stars …"
            }
            let titleInset: CGFloat = titleHasCheck ? 28 : 0
            if titleHasCheck {
                drawGlyph(.check, in: CGRect(x: heroCard.minX + 16, y: heroCard.minY + 39, width: 20, height: 20), color: cGreen)
            }
            (title as NSString).draw(
                in: CGRect(x: heroCard.minX + 16 + titleInset, y: heroCard.minY + 34, width: heroCard.width - 32 - titleInset, height: 30),
                withAttributes: [.font: OverlayFont.ui(21, .black), .foregroundColor: payload.isEvaluating ? cGreen : cWhite]
            )
            let pausedNow = payload.statusText == SlesdraftsApp.pausedText(english: eng)
            let subText = pausedNow
                ? (eng ? L("Paused on the server · next try in 5 min") : "Vom Server pausiert · neuer Versuch in 5 Min.")
                : payload.isBroadcastActive && !payload.isDraftScreen
                ? (eng ? L("Live is on. Open the game.") : "Live läuft. Öffne das Spiel.")
                : (eng && payload.isDraftScreen && payload.statusText != SlesdraftsApp.noAnswerText(english: eng) ? "" : payload.statusText)
            (subText as NSString).draw(
                in: CGRect(x: heroCard.minX + 16, y: heroCard.minY + 72, width: heroCard.width - 32, height: 42),
                withAttributes: [.font: OverlayFont.ui(14, .medium), .foregroundColor: cLightMuted]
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
                        .font: OverlayFont.digits(12.5, .black),
                        .foregroundColor: cLightMuted,
                        .paragraphStyle: centerStyle
                    ]
                )

                let gain = shortPoints(gainText(for: item, payload: payload))
                let pctColor: UIColor = gapColor(gain, green: cGreen, red: cRed, plain: cWhite)
                let valText = payload.topPickIsBan ? "+\(item.winPercent)" : gain
                drawFittedNumber(valText, in: CGRect(x: rowRect.maxX - 78, y: rowRect.midY - 13, width: 66, height: 26),
                                 maxSize: 22, minSize: 14, color: payload.topPickIsBan ? cYellow : pctColor, align: rightAlign)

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
                        withAttributes: [.font: OverlayFont.ui(12, .black), .foregroundColor: cLightMuted, .paragraphStyle: centerStyle]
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
                drawCalled(displayTitle, item.partnerKey == nil ? model.kit(item.key) : [], in: CGRect(x: nameX, y: hasReason ? rowRect.minY + 10 : rowRect.midY - 11, width: nameW, height: 22), size: titleFontSize, icon: 21, color: cWhite)

                if hasReason {
                    (item.reason as NSString).draw(
                        in: CGRect(x: nameX, y: rowRect.minY + 34, width: nameW, height: 16),
                        withAttributes: [.font: OverlayFont.ui(12, .semibold), .foregroundColor: cLightMuted]
                    )
                }
            }
        } else {
            let footerCard = CGRect(x: rightX, y: altTop, width: rightW, height: max(40, altAreaH))
            drawRoundedCard(footerCard, radius: 13, fill: cSurface, stroke: cHairline)
            ("slesdrafts.com · Slengine Live" as NSString).draw(
                in: CGRect(x: footerCard.minX + 16, y: footerCard.midY - 10, width: footerCard.width - 32, height: 20),
                withAttributes: [.font: OverlayFont.ui(14, .semibold), .foregroundColor: cSubtle, .paragraphStyle: centerStyle]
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
        lobby: [LobbyPlayerElo] = [],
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
            drawRoundedCard(row.insetBy(dx: 4, dy: 4), radius: 13, fill: .clear, stroke: UIColor(white: 1.0, alpha: 0.22))
        }

        // ── 1) Klar: no coloured edge stripe. Team = small "BLAU"/"ROT" label (colour only on the text) + FP tag ──
        let railW: CGFloat = 30
        let isBlueTeam = teamLabel == "BLUE"
        let teamText = isBlueTeam ? (eng ? L("BLUE") : "BLAU") : (eng ? L("RED") : "ROT")
        (teamText as NSString).draw(
            in: CGRect(x: row.minX + 2, y: row.midY - 7, width: railW + 2, height: 14),
            withAttributes: [.font: Self.fitting(teamText, 9.5, width: railW), .foregroundColor: accent, .paragraphStyle: centerStyle]
        )
        if isFirstPick {
            ("FP" as NSString).draw(
                in: CGRect(x: row.minX + 2, y: row.midY + 9, width: railW + 2, height: 14),
                withAttributes: [.font: OverlayFont.ui(10, .black), .foregroundColor: cWhite, .paragraphStyle: centerStyle]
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
                        withAttributes: [.font: OverlayFont.ui(13, .bold), .foregroundColor: cWhite, .paragraphStyle: centerStyle]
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
                            .font: OverlayFont.ui(12, .semibold),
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
        let picksY = row.minY + floor((row.height - pickSize - 30) / 2.0)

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
                    ((eng ? L("YOU") : "DU") as NSString).draw(
                        in: CGRect(x: duPill.minX, y: duPill.minY + 2, width: duPill.width, height: 12),
                        withAttributes: [.font: Self.fitting(eng ? L("YOU") : "DU", 9.5, width: duPill.width - 6), .foregroundColor: cInk, .paragraphStyle: centerStyle]
                    )
                }

                // Crisp, readable Chess Grade Pill straddling bottom edge (`[Grade Icon] [±0.0 / +4.2 / -8.4]`)
                let grade = grades[canon]
                let deltaVal = deltas[canon]
                if grade != nil || deltaVal != nil {
                    let deltaStr = shortPoints(SlengineAnalytics.formatPoints(deltaVal ?? 0, english: eng))
                    let deltaColor: UIColor = grade.map { uiColor(hex: $0.colorHex) } ?? cWhite
                    let txtAttrs: [NSAttributedString.Key: Any] = [
                        .font: OverlayFont.digits(12, .black),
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

                // Player name (from the Battlelog lobby) + rank icon & rank under it; brawler name as fallback
                // One line only: small rank icon + player name (brawler name as fallback), shrunk to fit.
                let player = lobby.first { BrawlerCatalog.canonicalKey($0.brawlerKey) == canon }
                drawNameLine(
                    player?.name ?? BrawlerCatalog.displayName(for: rawKey),
                    rank: RankedRank(elo: player?.eloBefore),
                    in: nameRect,
                    color: cWhite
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

                let pillText = hoverDeltaText.map { shortPoints($0) } ?? "PICK…"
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
                    withAttributes: [.font: OverlayFont.digits(11, .black), .foregroundColor: hoverColor, .paragraphStyle: centerStyle]
                )
                (BrawlerCatalog.displayName(for: hoverKey) as NSString).draw(
                    in: nameRect,
                    withAttributes: [
                        .font: OverlayFont.ui(12.5, .bold),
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
                    ((eng ? L("YOU") : "DU") as NSString).draw(
                        in: CGRect(x: duPill.minX, y: duPill.minY + 2, width: duPill.width, height: 12),
                        withAttributes: [.font: Self.fitting(eng ? L("YOU") : "DU", 9.5, width: duPill.width - 6), .foregroundColor: cInk, .paragraphStyle: centerStyle]
                    )
                }
                let symbol = isNext ? "•••" : "?"
                (symbol as NSString).draw(
                    in: CGRect(x: slotRect.minX, y: slotRect.midY - 14, width: slotRect.width, height: 28),
                    withAttributes: [
                        .font: OverlayFont.ui(isNext ? 22 : 26, .bold),
                        .foregroundColor: isNext ? accent.withAlphaComponent(0.55 + 0.45 * breath) : UIColor(white: 1.0, alpha: 0.20),
                        .paragraphStyle: centerStyle
                    ]
                )
                let slotLabel = isMySlot ? (eng ? L("YOU · P\(i + 1)") : "DU · P\(i + 1)") : "Pick \(i + 1)"
                (slotLabel as NSString).draw(
                    in: nameRect,
                    withAttributes: [
                        .font: OverlayFont.ui(12, isMySlot ? .black : .semibold),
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
    /// `2:0`, `2:1`, `1:2`, `0:2`, the Elo of every end still possible, and Team Accuracy comparison).
    private func drawFinishedDraftEndscreen(
        in card: CGRect,
        payload: LiveBridgePayload,
        bluePct: Int,
        redPct: Int,
        eng: Bool,
        model: HudModel
    ) {
        let cSurface = UIColor(red: 0.047, green: 0.047, blue: 0.047, alpha: 1.0)
        let cElevated = UIColor(red: 0.095, green: 0.095, blue: 0.10, alpha: 1.0)
        let cHairline = UIColor(white: 1.0, alpha: 0.14)
        let cWhite = UIColor(red: 0.98, green: 0.98, blue: 0.98, alpha: 1.0)
        let cMuted = UIColor(red: 0.56, green: 0.56, blue: 0.62, alpha: 1.0)
        let cBlue = UIColor(red: 0.357, green: 0.616, blue: 1.0, alpha: 1.0)
        let cRed = UIColor(red: 1.0, green: 0.420, blue: 0.506, alpha: 1.0)
        let cGreen = UIColor(red: 0.243, green: 0.812, blue: 0.557, alpha: 1.0)

        let centerStyle = NSMutableParagraphStyle()
        centerStyle.alignment = .center
        let rightStyle = NSMutableParagraphStyle()
        rightStyle.alignment = .right

        let clampedBlue = min(0.99, max(0.01, payload.blueWinChance))
        let elo = activeElo ?? payload.eloStakes.map { SetElo(stakes: $0) }
        let ends = SetEnd.of(clampedBlue, elo)
        let setBlue = SetEnd.bluePercent(clampedBlue, elo)
        let setRed = 100 - setBlue
        let padX: CGFloat = 14
        let innerW = card.width - padX * 2
        _ = (bluePct, redPct, cElevated)

        // Card only as tall as its content (no empty block between set chance and Elo).
        var contentH: CGFloat = 14 + 89 + 14
        let eloH: CGFloat = model.eloKnown ? 42 : 0
        contentH += eloH
        let box = CGRect(x: card.minX, y: card.minY, width: card.width, height: min(card.height, contentH))
        drawRoundedCard(box, radius: 18, fill: cSurface, stroke: cHairline)

        // Top row: set chance (the only percentage of the end card; the header bar keeps the game chance)
        let statsTop = box.minY + 14
        ((eng ? L("BLUE") : "BLAU") as NSString).draw(
            in: CGRect(x: box.minX + padX, y: statsTop, width: 70, height: 14),
            withAttributes: [.font: OverlayFont.ui(11, .black), .foregroundColor: cBlue]
        )
        ((eng ? L("RED") : "ROT") as NSString).draw(
            in: CGRect(x: box.maxX - padX - 70, y: statsTop, width: 70, height: 14),
            withAttributes: [.font: OverlayFont.ui(11, .black), .foregroundColor: cRed, .paragraphStyle: rightStyle]
        )
        ("\(setBlue)%" as NSString).draw(
            in: CGRect(x: box.minX + padX, y: statsTop + 14, width: 100, height: 38),
            withAttributes: [.font: OverlayFont.digits(32, .black), .foregroundColor: cBlue]
        )
        ((eng ? L("SET CHANCE") : "SATZ-CHANCE") as NSString).draw(
            in: CGRect(x: box.minX + padX + 86, y: statsTop + 28, width: innerW - 172, height: 16),
            withAttributes: [.font: OverlayFont.ui(11, .bold), .foregroundColor: cMuted, .paragraphStyle: centerStyle]
        )
        ("\(setRed)%" as NSString).draw(
            in: CGRect(x: box.maxX - padX - 100, y: statsTop + 14, width: 100, height: 38),
            withAttributes: [.font: OverlayFont.digits(32, .black), .foregroundColor: cRed, .paragraphStyle: rightStyle]
        )

        let barY = statsTop + 58
        let splitW = max(10, innerW * CGFloat(setBlue) / 100)
        cBlue.setFill()
        UIBezierPath(roundedRect: CGRect(x: box.minX + padX, y: barY, width: splitW - 1.5, height: 6), cornerRadius: 3).fill()
        cRed.setFill()
        UIBezierPath(roundedRect: CGRect(x: box.minX + padX + splitW + 1.5, y: barY, width: max(8, innerW - splitW - 1.5), height: 6), cornerRadius: 3).fill()

        let verdictPrefix: String
        if setBlue >= 60 { verdictPrefix = eng ? L("Clearly ahead · most likely ") : "Klar vorn · am ehesten " }
        else if setBlue >= 54 { verdictPrefix = eng ? L("Slightly ahead · most likely ") : "Leicht vorn · am ehesten " }
        else if setBlue > 46 { verdictPrefix = eng ? L("Even · most likely ") : "Ausgeglichen · am ehesten " }
        else if setBlue > 40 { verdictPrefix = eng ? L("Slightly behind · most likely ") : "Leicht hinten · am ehesten " }
        else { verdictPrefix = eng ? L("Clearly behind · most likely ") : "Klar hinten · am ehesten " }
        let spacedLikely = (ends.max { $0.percent < $1.percent }?.label ?? "").replacingOccurrences(of: ":", with: " : ")
        ("\(verdictPrefix)\(spacedLikely)" as NSString).draw(
            in: CGRect(x: box.minX + padX, y: barY + 13, width: innerW, height: 18),
            withAttributes: [.font: OverlayFont.ui(13, .bold), .foregroundColor: cWhite.withAlphaComponent(0.92), .paragraphStyle: centerStyle]
        )

        let y = barY + 13 + 18 + 14
        // Below the verdict what every end still possible brings
        if eloH > 0, let ctx = UIGraphicsGetCurrentContext() {
            UIColor(white: 1.0, alpha: 0.10).setFill()
            UIRectFill(CGRect(x: box.minX + padX, y: y - 7, width: innerW, height: 1))
            HudPen(HudContext(ctx), OverlayLook()).ends(model, CGRect(x: box.minX + padX, y: y - 4, width: innerW, height: eloH), 18)
        }
        drawPreparation(in: CGRect(x: card.minX, y: box.maxY + 8, width: card.width, height: card.maxY - box.maxY - 8), model: model, fill: cSurface, stroke: cHairline)
    }

    // MARK: The build and the plan in "Classic"

    /// Below the result: the own build and whom to target, avoid and protect.
    private func drawPreparation(in room: CGRect, model: HudModel, fill: UIColor, stroke: UIColor) {
        let rows = model.plan?.rows ?? [], built = !model.ownKit.isEmpty
        let count = rows.count + (built ? 1 : 0)
        guard count > 0, let ctx = UIGraphicsGetCurrentContext() else { return }
        let h = min(48, (room.height - 8) / CGFloat(count))
        let box = CGRect(x: room.minX, y: room.minY, width: room.width, height: h * CGFloat(count) + 8)
        drawRoundedCard(box, radius: 18, fill: fill, stroke: stroke)
        let pen = HudPen(HudContext(ctx), OverlayLook())
        let left = box.minX + 14, right = box.maxX - 14, s = h - 8
        var y = box.minY + 4 + h / 2
        if built, let own = model.own {
            let kit = pen.width(of: model.ownKit, s)
            pen.icon(own, CGRect(x: left, y: y - s / 2, width: s, height: s))
            pen.text(BrawlerCatalog.displayName(for: own), left + s + 10, y, 18, HudColor.white, room: right - kit - 10 - left - s - 10)
            pen.parts(model.ownKit, right - kit, y, s)
            y += h
        }
        for (i, row) in rows.enumerated() {
            if i > 0 || built { pen.ruler(y - h / 2, left, right) }
            pen.planLine(model, row, CGRect(x: left, y: y - h / 2, width: right - left, height: h), wordW: 86, s, 17)
            y += h
        }
    }

    private func drawParts(_ kit: [BuildPart], centeredAt cx: CGFloat, y: CGFloat, size: CGFloat) {
        guard !kit.isEmpty, let ctx = UIGraphicsGetCurrentContext() else { return }
        let pen = HudPen(HudContext(ctx), OverlayLook())
        pen.parts(kit, cx - pen.width(of: kit, size) / 2, y, size)
    }

    /// The name and beside it the build; a long name gets smaller, then it is cut.
    private func drawCalled(_ name: String, _ kit: [BuildPart], in r: CGRect, size: CGFloat, icon: CGFloat, color: UIColor, right: Bool = false) {
        let font = OverlayFont.ui(size, .black)
        let style = NSMutableParagraphStyle()
        style.lineBreakMode = .byTruncatingTail
        style.alignment = right ? .right : .left
        guard !kit.isEmpty, let ctx = UIGraphicsGetCurrentContext() else {
            (name as NSString).draw(in: r, withAttributes: [.font: font, .foregroundColor: color, .paragraphStyle: style])
            return
        }
        let pen = HudPen(HudContext(ctx), OverlayLook())
        let room = r.width - pen.width(of: kit, icon) - 8
        let full = (name as NSString).size(withAttributes: [.font: font]).width
        let used = full > room ? OverlayFont.ui(max(size * 0.7, size * room / full), .black) : font
        let w = min(room, ceil((name as NSString).size(withAttributes: [.font: used]).width) + 1)
        let left = right ? r.maxX - w - 8 - pen.width(of: kit, icon) : r.minX
        (name as NSString).draw(in: CGRect(x: left, y: r.minY + (font.lineHeight - used.lineHeight) / 2, width: w, height: used.lineHeight + 1), withAttributes: [.font: used, .foregroundColor: color, .paragraphStyle: style])
        pen.parts(kit, left + w + 8, r.minY + font.lineHeight / 2, icon)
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
            .font: OverlayFont.digits(15, .black),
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

        let model = classicModel(payload)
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
        if let mn = displayMapName(payload) {
            mapTitle = mn
        } else if payload.isDraftScreen {
            mapTitle = eng ? L("Reading map …") : "Map wird gelesen …"
        } else {
            mapTitle = eng ? L("Slengine ready") : "Slengine bereit"
        }
        (mapTitle as NSString).draw(
            in: CGRect(x: hx, y: headerCard.minY + 11, width: max(120, headerCard.minX + 324 - hx), height: 22),
            withAttributes: [.font: OverlayFont.ui(16.5, .black), .foregroundColor: cWhite]
        )

        // Compact Win Bar in header center-right
        let clampedBlue = min(0.99, max(0.01, payload.blueWinChance))
        let bluePct = Int((clampedBlue * 100.0).rounded())
        let redPct = 100 - bluePct
        let barAreaX = headerCard.minX + 326
        ("\(bluePct)%" as NSString).draw(
            in: CGRect(x: barAreaX, y: headerCard.minY + 10, width: 46, height: 22),
            withAttributes: [.font: OverlayFont.digits(16, .black), .foregroundColor: cBlue]
        )
        let track = CGRect(x: barAreaX + 48, y: headerCard.minY + 17, width: 170, height: 8)
        let bw = max(8, track.width * CGFloat(clampedBlue))
        cBlue.setFill()
        UIBezierPath(roundedRect: CGRect(x: track.minX, y: track.minY, width: bw - 1.5, height: 8), cornerRadius: 4).fill()
        cRed.setFill()
        UIBezierPath(roundedRect: CGRect(x: track.minX + bw + 1.5, y: track.minY, width: max(6, track.width - bw - 1.5), height: 8), cornerRadius: 4).fill()
        ("\(redPct)%" as NSString).draw(
            in: CGRect(x: track.maxX + 4, y: headerCard.minY + 10, width: 46, height: 22),
            withAttributes: [.font: OverlayFont.digits(16, .black), .foregroundColor: cRed, .paragraphStyle: rightAlign]
        )

        // Status pill far right
        let stCol: UIColor = isNewDraftAnim ? cGreen : (payload.isDraftScreen ? cGreen : cYellow)
        let stTxt: String
        if isNewDraftAnim {
            stTxt = eng ? L("NEW DRAFT") : "NEUER DRAFT"
        } else if payload.isEvaluating {
            stTxt = eng ? L("CALC…") : "RECHNET…"
        } else if payload.isDraftScreen {
            stTxt = "LIVE"
        } else {
            stTxt = eng ? L("WAITING") : "WARTET"
        }
        let stPill = CGRect(x: headerCard.maxX - 118, y: headerCard.minY + 8, width: 110, height: 26)
        stCol.setFill()
        UIBezierPath(ovalIn: CGRect(x: stPill.minX + 14, y: stPill.midY - 3.5, width: 7, height: 7)).fill()
        (stTxt as NSString).draw(
            in: CGRect(x: stPill.minX + 26, y: stPill.minY + 5, width: stPill.width - 30, height: 16),
            withAttributes: [.font: OverlayFont.ui(11, .bold), .foregroundColor: cLightMuted]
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
                ("+" as NSString).draw(in: CGRect(x: p1.maxX, y: heroCard.minY + 52, width: 16, height: 22), withAttributes: [.font: OverlayFont.ui(17, .black), .foregroundColor: cSubtle, .paragraphStyle: centerStyle])
                drawBrawlerPortrait(key: pKey, in: p2, cornerRadius: 15, borderColor: UIColor(white: 0, alpha: 0.14), fallbackBg: UIColor(white: 0.9, alpha: 1), fallbackText: cInk)
                textX = p2.maxX + 16
                ("\(topName) + \(pName)" as NSString).draw(in: CGRect(x: textX, y: heroCard.minY + 18, width: heroCard.maxX - textX - 165, height: 36), withAttributes: [.font: OverlayFont.ui(27, .black), .foregroundColor: cInk])
                for (key, r) in [(payload.topPickKey ?? topName, p1), (pKey, p2)] { drawParts(model.kit(key), centeredAt: r.midX, y: r.maxY + 15, size: 26) }
            } else {
                let pr = CGRect(x: heroCard.minX + 16, y: heroCard.minY + 17, width: 96, height: 96)
                drawBrawlerPortrait(key: payload.topPickKey ?? topName, in: pr, cornerRadius: 18, borderColor: UIColor(white: 0, alpha: 0.14), fallbackBg: UIColor(white: 0.9, alpha: 1), fallbackText: cInk)
                textX = pr.maxX + 16
                drawCalled(topName, model.kit(payload.topPickKey ?? topName), in: CGRect(x: textX, y: heroCard.minY + 16, width: heroCard.maxX - textX - 165, height: 42), size: 34, icon: 38, color: cInk)
            }

            // Clean Reason line + Live ELO summary
            let reasonLine = (look.build ? model.moves.first?.note : nil) ?? payload.topPickReasons.prefix(2).joined(separator: " · ")
            if !reasonLine.isEmpty {
                (reasonLine as NSString).draw(
                    in: CGRect(x: textX, y: heroCard.minY + 62, width: heroCard.maxX - textX - 165, height: 22),
                    withAttributes: [.font: OverlayFont.ui(14, .bold), .foregroundColor: cDarkMuted]
                )
            }
            if let choice = activeChoiceRating(payload: payload, eng: eng) {
                (choice.text as NSString).draw(
                    in: CGRect(x: textX, y: heroCard.minY + 92, width: heroCard.maxX - textX - 165, height: 20),
                    withAttributes: [.font: OverlayFont.digits(13, .heavy), .foregroundColor: choice.ink]
                )
            }

            if !payload.topPickIsBan, payload.topPickWinPercent != nil {
                let gain = shortPoints(payload.topInstantDeltaText ?? SlengineAnalytics.formatPoints(0, english: eng))
                let pc = gain.hasPrefix("−") ? cRedDark : cGreenDark
                drawFittedNumber(gain, in: CGRect(x: heroCard.maxX - 166, y: heroCard.minY + 22, width: 150, height: 56),
                                 maxSize: 48, minSize: 28, color: pc, align: rightAlign)
            } else if payload.topPickIsBan {
                ("BAN" as NSString).draw(in: CGRect(x: heroCard.maxX - 150, y: heroCard.minY + 40, width: 134, height: 46), withAttributes: [.font: OverlayFont.ui(36, .black), .foregroundColor: cRedDark, .paragraphStyle: rightAlign])
            }
        } else {
            drawRoundedCard(heroCard, radius: 16, fill: cSurface, stroke: cHairline)
            let msg: String
            if payload.phase == "finished" {
                if payload.blueWinChance >= 0.5 {
                    msg = eng ? L("Draft done · Blue Edge (\(bluePct)%)") : "Draft fertig · Vorteil Blau (\(bluePct)%)"
                } else {
                    msg = eng ? L("Draft done · Red Edge (\(redPct)%)") : "Draft fertig · Vorteil Rot (\(redPct)%)"
                }
            } else {
                msg = payload.statusText
            }
            (msg as NSString).draw(in: CGRect(x: heroCard.minX + 20, y: heroCard.midY - 14, width: heroCard.width - 40, height: 28), withAttributes: [.font: OverlayFont.ui(22, .bold), .foregroundColor: cWhite])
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
                let gain = shortPoints(gainText(for: item, payload: payload))
                let col = gapColor(gain, green: cGreen, red: cRed, plain: cWhite)
                let val = payload.topPickIsBan ? "+\(item.winPercent)" : gain
                if !payload.topPickIsBan, let pKey = item.partnerKey, let pName = item.partnerName {
                    drawBrawlerPortrait(key: item.key, in: CGRect(x: box.minX + 8, y: box.minY + 10, width: 34, height: 34), cornerRadius: 8, borderColor: cHairline, fallbackBg: cElevated, fallbackText: cLightMuted)
                    ("+" as NSString).draw(in: CGRect(x: box.minX + 42, y: box.minY + 19, width: 10, height: 14), withAttributes: [.font: OverlayFont.ui(11, .black), .foregroundColor: cLightMuted, .paragraphStyle: centerStyle])
                    drawBrawlerPortrait(key: pKey, in: CGRect(x: box.minX + 52, y: box.minY + 10, width: 34, height: 34), cornerRadius: 8, borderColor: cHairline, fallbackBg: cElevated, fallbackText: cLightMuted)
                    drawFittedNumber(val, in: CGRect(x: box.minX + 90, y: box.minY + 14, width: box.width - 100, height: 24),
                                     maxSize: 20, minSize: 12, color: col, align: rightAlign)
                    ("\(item.name) + \(pName)" as NSString).draw(in: CGRect(x: box.minX + 8, y: box.minY + 49, width: box.width - 16, height: 18), withAttributes: [.font: OverlayFont.ui(12.5, .bold), .foregroundColor: cWhite])
                } else {
                    drawBrawlerPortrait(key: item.key, in: CGRect(x: box.minX + 10, y: box.midY - 24, width: 48, height: 48), cornerRadius: 11, borderColor: cHairline, fallbackBg: cElevated, fallbackText: cLightMuted)
                    drawFittedNumber(val, in: CGRect(x: box.minX + 64, y: box.minY + 12, width: box.width - 76, height: 26),
                                     maxSize: 22, minSize: 13, color: payload.topPickIsBan ? cYellow : col, align: rightAlign)
                    drawCalled(item.name, model.kit(item.key), in: CGRect(x: box.minX + 64, y: box.minY + 41, width: box.width - 76, height: 20), size: 15, icon: 20, color: cWhite, right: true)
                }
            }
        } else if model.plan != nil || !model.ownKit.isEmpty, let ctx = UIGraphicsGetCurrentContext() {
            // The own build and whom to target, avoid and protect.
            drawRoundedCard(botRect, radius: 13, fill: cSurface, stroke: cHairline)
            let pen = HudPen(HudContext(ctx), OverlayLook()), rows = model.plan?.rows ?? []
            var x = botRect.minX + 14
            if let own = model.own, !model.ownKit.isEmpty {
                pen.icon(own, CGRect(x: x, y: botRect.midY - 23, width: 46, height: 46))
                pen.parts(model.ownKit, x + 56, botRect.midY, 40)
                x += 56 + pen.width(of: model.ownKit, 40) + 14
            }
            let w = (botRect.maxX - 8 - x) / CGFloat(max(1, rows.count))
            for (i, row) in rows.enumerated() {
                let left = x + CGFloat(i) * w
                if left > botRect.minX + 20 { pen.rule(left, botRect.minY + 12, botRect.maxY - 12) }
                pen.icon(row.key, CGRect(x: left + 12, y: botRect.midY - 21, width: 42, height: 42))
                var at = left + 62
                if let o = row.other { pen.round(o, at + 13, botRect.midY, 28, HudPen.ring(row)); at += 34 }
                pen.text(model.word(row.kind), at, botRect.midY, 16, HudPen.color(row), room: left + w - at - 6, low: 0.65)
            }
        } else {
            drawRoundedCard(botRect, radius: 13, fill: cSurface, stroke: cHairline)
            let footer = (payload.eloSummaryText ?? activeEloSummaryText).map { "ELO · \($0)" } ?? "slesdrafts.com · Slengine Kompakt"
            (footer as NSString).draw(in: CGRect(x: botRect.minX + 18, y: botRect.midY - 11, width: botRect.width - 36, height: 22), withAttributes: [.font: OverlayFont.digits(15, .bold), .foregroundColor: cGreen, .paragraphStyle: centerStyle])
        }
    }

    /// Draws a "+12,4" value right/center aligned, shrinking the font until it fits instead of cutting it off.
    private func drawFittedNumber(
        _ text: String,
        in rect: CGRect,
        maxSize: CGFloat,
        minSize: CGFloat,
        color: UIColor,
        align: NSParagraphStyle
    ) {
        let str = text as NSString
        var size = maxSize
        var font = OverlayFont.digits(size, .black)
        while size > minSize && str.size(withAttributes: [.font: font]).width > rect.width {
            size -= 1
            font = OverlayFont.digits(size, .black)
        }
        let lineH = ceil(font.lineHeight)
        str.draw(
            in: CGRect(x: rect.minX, y: rect.midY - lineH / 2, width: rect.width, height: lineH),
            withAttributes: [.font: font, .foregroundColor: color, .paragraphStyle: align]
        )
    }

    /// "Deine Wahl: Edgar −0,3 · Fehler" for the brawler the acting team is hovering right now (nil without hover).
    private func activeChoiceRating(payload: LiveBridgePayload, eng: Bool) -> (text: String, color: UIColor, ink: UIColor)? {
        guard !payload.topPickIsBan, payload.phase == "pick" else { return nil }
        let isRed = payload.activeTeam == "rot"
        guard let key = isRed ? payload.hoveringRed : payload.hoveringBlue,
              let delta = isRed ? payload.hoverRedDeltaText : payload.hoverBlueDeltaText else { return nil }
        let name = BrawlerCatalog.displayName(for: key)
        var text = (eng ? L("Your choice: ") : "Deine Wahl: ") + "\(name) \(delta)"
        let ink = delta.hasPrefix("−")
            ? UIColor(red: 0.816, green: 0.227, blue: 0.341, alpha: 1.0)   // #d03a57
            : UIColor(red: 0.082, green: 0.576, blue: 0.361, alpha: 1.0)   // #15935c
        var color = ink
        if let grade = isRed ? payload.hoverRedGrade : payload.hoverBlueGrade {
            text += " · " + Self.shortGradeName(grade, english: eng)
            color = UIColor(
                red: CGFloat((grade.colorHex >> 16) & 0xFF) / 255.0,
                green: CGFloat((grade.colorHex >> 8) & 0xFF) / 255.0,
                blue: CGFloat(grade.colorHex & 0xFF) / 255.0,
                alpha: 1.0
            )
        }
        return (text, color, ink)
    }

    private static func shortGradeName(_ grade: PickGrade, english: Bool) -> String {
        switch grade {
        case .brill: return english ? L("Brilliant") : "Brillant"
        case .best: return english ? L("Best") : "Bester Zug"
        case .gut: return english ? L("Good") : "Gut"
        case .komf: return english ? L("Comfort") : "Komfort"
        case .ok: return "OK"
        case .ung: return english ? L("Inaccurate") : "Ungenau"
        case .fehl: return english ? L("Mistake") : "Fehler"
        case .patz: return english ? L("Blunder") : "Patzer"
        }
    }

    /// Win-chance points a suggestion adds vs. the current state ("+2,1"), never a raw "54%".
    private func gainText(for item: LiveAlternativeItem, payload: LiveBridgePayload) -> String {
        if let d = item.deltaText { return d }
        let before = payload.activeTeam == "rot" ? (1.0 - payload.blueWinChance) : payload.blueWinChance
        return SlengineAnalytics.formatPoints(Double(item.winPercent) / 100.0 - before, english: payload.english ?? false)
    }

    /// Points of a suggestion: red only when it is clearly behind the best one (3 points, as on the website).
    private func gapColor(_ gain: String, green: UIColor, red: UIColor, plain: UIColor) -> UIColor {
        if gain.hasPrefix("+") { return green }
        guard gain.hasPrefix("−"), let v = Double(gain.dropFirst().replacingOccurrences(of: ",", with: ".")) else { return plain }
        return v >= 3 ? red : plain
    }

    /// "+14,2" → "+14" once the value has two digits, so it never gets cut off ("+9,4" stays).
    private func shortPoints(_ text: String) -> String {
        guard let sep = text.firstIndex(where: { $0 == "," || $0 == "." }) else { return text }
        let intDigits = text[..<sep].filter { $0.isNumber }.count
        return intDigits >= 2 ? String(text[..<sep]) : text
    }

    /// Display name for the header ("Kaboom Canyon"), never the raw key ("KABOOMCANYON").
    private func displayMapName(_ payload: LiveBridgePayload) -> String? {
        let raw = (payload.mapName ?? "").trimmingCharacters(in: .whitespaces)
        let looksLikeKey = raw.isEmpty || (raw == raw.uppercased() && !raw.contains(" "))
        if looksLikeKey {
            for key in [payload.mapKey, raw].compactMap({ $0 }) where !key.isEmpty {
                if let info = MapCatalog.shared.map(forKey: key) {
                    return MapCatalog.prettifyName(key: info.key, rawName: info.name)
                }
            }
        }
        return raw.isEmpty ? nil : raw
    }

    /// Single line under a portrait: optional small rank icon + name, font shrinks before it truncates.
    private func drawNameLine(_ name: String, rank: RankedRank?, in rect: CGRect, color: UIColor) {
        let icon = rank.flatMap { OfficialAssetLoader.shared.image(named: $0.assetName) }
        let iconSize: CGFloat = icon == nil ? 0 : 14
        let gap: CGFloat = icon == nil ? 0 : 3
        let maxTextW = rect.width - iconSize - gap
        var size: CGFloat = 13
        var attrs: [NSAttributedString.Key: Any] = [.font: OverlayFont.ui(size, .bold), .foregroundColor: color]
        while size > 10 && (name as NSString).size(withAttributes: attrs).width > maxTextW {
            size -= 0.5
            attrs[.font] = OverlayFont.ui(size, .bold)
        }
        let style = NSMutableParagraphStyle()
        style.lineBreakMode = .byTruncatingTail
        attrs[.paragraphStyle] = style
        let textW = min(maxTextW, ceil((name as NSString).size(withAttributes: attrs).width))
        let startX = rect.midX - (iconSize + gap + textW) / 2
        icon?.draw(in: CGRect(x: startX, y: rect.midY - iconSize / 2, width: iconSize, height: iconSize))
        (name as NSString).draw(
            in: CGRect(x: startX + iconSize + gap, y: rect.midY - 8, width: textW + 1, height: 17),
            withAttributes: attrs
        )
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
    /// Website `NOTE_P` grade symbols: the shape itself in the grade colour (no coloured disc behind it).
    private func drawGradeIcon(_ grade: PickGrade, in rect: CGRect) {
        let inset = rect.insetBy(dx: rect.width * 0.02, dy: rect.height * 0.02)
        let ink = uiColor(hex: grade.colorHex)
        let cutout = UIColor(red: 0.024, green: 0.024, blue: 0.024, alpha: 1.0)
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
            let inner = UIBezierPath()
            inner.move(to: pt(6, 3.8))
            inner.addLine(to: pt(7.9, 6))
            inner.addLine(to: pt(6, 8.2))
            inner.addLine(to: pt(4.1, 6))
            inner.close()
            cutout.withAlphaComponent(0.35).setFill()
            inner.fill()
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
            p.lineWidth = max(2.0, inset.width * 0.17)
            p.lineCapStyle = .round
            p.stroke()
        case .patz:
            let tri = UIBezierPath()
            tri.move(to: pt(6, 1.4))
            tri.addLine(to: pt(11, 10.25))
            tri.addLine(to: pt(1, 10.25))
            tri.close()
            tri.fill()
            cutout.setFill()
            let bar = CGRect(x: inset.midX - inset.width * 0.055, y: inset.minY + inset.height * 0.39, width: inset.width * 0.11, height: inset.height * 0.24)
            UIBezierPath(roundedRect: bar, cornerRadius: inset.width * 0.05).fill()
            let dot = CGRect(x: inset.midX - inset.width * 0.055, y: inset.minY + inset.height * 0.69, width: inset.width * 0.11, height: inset.height * 0.11)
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
                .font: OverlayFont.ui(16, .black),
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
                    .font: OverlayFont.ui(fontSize, .heavy),
                    .foregroundColor: fallbackText,
                    .paragraphStyle: center
                ]
            )
        }

        borderColor.setStroke()
        clipPath.lineWidth = 1.5
        clipPath.stroke()
    }

    /// Longer words in other languages get smaller instead of being cut off.
    private static func fitting(_ text: String, _ size: CGFloat, width: CGFloat) -> UIFont {
        let font = OverlayFont.ui(size, .black)
        let w = (text as NSString).size(withAttributes: [.font: font]).width
        return w > width ? OverlayFont.ui(size * width / w, .black) : font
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
