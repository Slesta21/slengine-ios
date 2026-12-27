import CoreGraphics
import CoreMedia
import Foundation
import QuartzCore
import ReplayKit

/// ReplayKit Broadcast Upload Extension for live Brawl Stars draft recognition (no screenshots needed).
/// Tuned for BOTH instant 4 FPS draft recognition AND smooth 25–30 FPS PC Wi-Fi stream relay
/// inside Apple's strict 50 MB Broadcast Extension RAM limit:
/// - ReplayKit video callback thread NEVER blocks on Vision OCR or dot-product matching
/// - Vision analysis + Map OCR run asynchronously on a dedicated `visionQueue` (with `lvFindenC` slot cache)
/// - PC Wi-Fi Stream Relay pushes 640 px JPEGs over ONE persistent `TCP_NODELAY` loopback socket (`:47823`)
final class SampleHandler: RPBroadcastSampleHandler {
    private let stateLock = NSLock()
    private let visionQueue = DispatchQueue(label: "com.slesdrafts.slengine.vision", qos: .userInitiated)

    private let extractor = PixelBufferExtractor()
    private let visionBuffer = RGBAFrameBuffer() // Reused across visionQueue runs -> 0 MB/s heap churn!
    private let analyzer = DraftFrameAnalyzer(matcher: .shared)
    private let ocrRecognizer = MapOCRRecognizer()
    private let tracker = DraftStateTracker()

    private let activeVisionInterval: CFTimeInterval = 0.17   // ~6 FPS ultra-responsive recognition during active draft
    private let idleVisionInterval: CFTimeInterval = 0.85     // ~1.2 FPS low-CPU scan while playing a match / menus
    private let mapOCRRefreshWhenKnown: CFTimeInterval = 6.0  // Don't re-run OCR mid-draft!
    private let mapOCRRefreshWhenUnknown: CFTimeInterval = 0.55 // 2x/sec Vision OCR (safe for 50 MB RAM!) + instant vector every frame
    private let statusPushInterval: CFTimeInterval = 2.0
    private let liveResyncInterval: CFTimeInterval = 2.2      // Re-deliver active HUD payload periodically so dropped IPC never freezes PiP!
    private let relayFrameInterval: CFTimeInterval = 0.032    // Up to 30 FPS smooth stream
    private let relayPingInterval: CFTimeInterval = 1.2

    private var lastVisionTimestamp: CFTimeInterval = 0
    /// Only used where pictures are read, one at a time.
    private var earlyAsk = EarlyAsk()
    private var lastMapOCRTimestamp: CFTimeInterval = 0
    private var isMapCurrentlyKnown: Bool = false
    private var lastPlayerOCRTimestamp: CFTimeInterval = 0
    private var detectedMyBlueSlot: Int? = nil
    private var detectedSlotForMapKey: String? = nil
    private var lastStatusPushTimestamp: CFTimeInterval = 0
    private var lastLiveResyncTimestamp: CFTimeInterval = 0
    private var lastRelayFrameTimestamp: CFTimeInterval = 0
    private var lastRelayPingTimestamp: CFTimeInterval = 0
    private var isVisionBusy: Bool = false
    private var nonDraftFrameStreak: Int = 0
    private var unresolvedMapStreak: Int = 0
    /// True after a completed 6-pick draft leaves into the match (~8.5s out of draft):
    /// internal vision tracker resets silently so the next draft on ANY new map locks on Frame 1,
    /// while the PiP keeps showing the previous match's Endscreen + ELO until the new draft begins!
    private var holdingMatchEndscreen: Bool = false

    private var lastEvaluatedSignature: String = ""
    private var lastHoverSignature: String = ""
    private var lastDiagnosticText: String = ""
    // Tight PiP-proof iPad Brawl Stars map header pill (`X(905)..X(1265), Y(10)..Y(125)`) — stays 100% LEFT of top-right PiP!
    private var lastKnownMapHeaderRect: CGRect = CGRect(x: 0.452, y: 0.007, width: 0.180, height: 0.085)
    private var lastEvaluation: SlengineEvaluation?
    private var previousEvaluatedDraft: DraftSnapshot?
    private var pickHistory: [PickHistoryEntry] = []
    private var gradesInFlight: Set<String> = []   // team + brawler, see `gradeMissingPicks`
    private var gradeBasis: [String: String] = [:]
    private var lastSentPayload: LiveBridgePayload?
    private var activeEvalTask: Task<Void, Never>?
    /// Failed requests in a row; every one waits a little longer.
    private var failedEvaluations = 0
    private var bootstrapTask: Task<Void, Never>?

    override func broadcastStarted(withSetupInfo setupInfo: [String: NSObject]?) {
        stateLock.lock()
        lastVisionTimestamp = 0
        lastMapOCRTimestamp = 0
        isMapCurrentlyKnown = false
        lastPlayerOCRTimestamp = 0
        detectedMyBlueSlot = nil
        detectedSlotForMapKey = nil
        lastStatusPushTimestamp = 0
        lastLiveResyncTimestamp = 0
        lastRelayFrameTimestamp = 0
        lastRelayPingTimestamp = 0
        lastEvaluatedSignature = ""
        lastHoverSignature = ""
        lastDiagnosticText = ""
        lastEvaluation = nil
        previousEvaluatedDraft = nil
        pickHistory = []
        lastSentPayload = nil
        isVisionBusy = false
        nonDraftFrameStreak = 0
        unresolvedMapStreak = 0
        holdingMatchEndscreen = false
        stateLock.unlock()

        visionQueue.async { [weak self] in
            self?.analyzer.resetCache()
            self?.tracker.reset()
        }

        extractor.resetTurn()

        // Ensure bundled sle-ref.json is immediately ready
        ReferenceMatcher.shared.loadBestAvailable()

        // Refresh reference vectors, curated ban vectors, map catalog, and ban plans in background
        bootstrapTask?.cancel()
        bootstrapTask = Task {
            await ReferenceMatcher.shared.refreshFromRemoteIfNeeded(force: false)
            await SlengineAPIClient.shared.refreshMapCatalog()
            await SlengineAPIClient.shared.loadBanPlansIfNeeded()
        }

        LiveBridgeClient.shared.send(
            .statusOnly(isActive: true, isDraft: false, text: "Live aktiv · Wechsle zu Brawl Stars")
        )
        LiveBridgeClient.shared.pingRelayStatus()

        DraftNotificationService.shared.postStatusBanner(
            title: "Slengine Live aktiv",
            body: "Wechsle zu Brawl Stars – #1 Pick & Siegchance erscheinen im schwebenden Fenster & als Banner."
        )
    }

    override func broadcastPaused() {
        LiveBridgeClient.shared.send(
            .statusOnly(isActive: false, isDraft: false, text: "Live-Erkennung pausiert")
        )
    }

    override func broadcastResumed() {
        stateLock.lock()
        lastVisionTimestamp = 0
        stateLock.unlock()
        visionQueue.async { [weak self] in
            self?.analyzer.resetCache()
        }
    }

    override func broadcastFinished() {
        bootstrapTask?.cancel()
        bootstrapTask = nil
        activeEvalTask?.cancel()
        activeEvalTask = nil

        stateLock.lock()
        lastEvaluatedSignature = ""
        lastHoverSignature = ""
        lastDiagnosticText = ""
        lastEvaluation = nil
        previousEvaluatedDraft = nil
        pickHistory = []
        lastSentPayload = nil
        isVisionBusy = false
        nonDraftFrameStreak = 0
        unresolvedMapStreak = 0
        holdingMatchEndscreen = false
        detectedMyBlueSlot = nil
        detectedSlotForMapKey = nil
        lastPlayerOCRTimestamp = 0
        stateLock.unlock()

        visionQueue.async { [weak self] in
            self?.analyzer.resetCache()
            self?.tracker.reset()
        }

        RelayVideoSender.shared.disconnect()

        LiveBridgeClient.shared.send(
            .statusOnly(isActive: false, isDraft: false, text: "Live-Erkennung beendet")
        )
    }

    override func processSampleBuffer(_ sampleBuffer: CMSampleBuffer, with sampleBufferType: RPSampleBufferType) {
        guard sampleBufferType == .video else { return }

        let now = CACurrentMediaTime()

        // 1) PC Wi-Fi Stream Relay (30 FPS Smooth 640px OR 20 FPS Sharp HD 960px -> persistent loopback TCP)
        if LiveBridgeClient.shared.isRelayRequested {
            let hdMode = LiveBridgeClient.shared.isRelayHD
            let targetInterval = hdMode ? 0.048 : relayFrameInterval
            var shouldSendRelay = false
            var shouldPing = false
            stateLock.lock()
            if !RelayVideoSender.shared.isBusy && (now - lastRelayFrameTimestamp) >= targetInterval {
                lastRelayFrameTimestamp = now
                shouldSendRelay = true
            }
            if (now - lastRelayPingTimestamp) >= 3.0 {
                lastRelayPingTimestamp = now
                shouldPing = true
            }
            stateLock.unlock()

            if shouldPing {
                LiveBridgeClient.shared.pingRelayStatus()
            }

            if shouldSendRelay {
                var jpegData: Data?
                autoreleasepool {
                    jpegData = extractor.encodeRelayJPEG(
                        from: sampleBuffer,
                        maxWidth: hdMode ? 960 : 640,
                        quality: hdMode ? 0.58 : 0.44
                    )
                }
                if let jpeg = jpegData {
                    RelayVideoSender.shared.send(jpeg)
                }
            }
        } else {
            var shouldPing = false
            stateLock.lock()
            if (now - lastRelayPingTimestamp) >= relayPingInterval {
                lastRelayPingTimestamp = now
                shouldPing = true
            }
            stateLock.unlock()
            if shouldPing {
                LiveBridgeClient.shared.pingRelayStatus()
            }
        }

        // 2) Adaptive Draft Vision Capture:
        //    - Active draft & brief flashes (<20 non-draft frames): ~6 FPS (0.17 s) so recovery after flashes is instant!
        //    - In-match / menus (>=20 non-draft frames): ~1.2 FPS (0.85 s) to save ~65% CPU & battery
        var shouldRunVision = false
        stateLock.lock()
        let currentVisionInterval = (nonDraftFrameStreak >= 20) ? idleVisionInterval : activeVisionInterval
        if !isVisionBusy && (now - lastVisionTimestamp) >= currentVisionInterval {
            isVisionBusy = true
            lastVisionTimestamp = now
            shouldRunVision = true
        }
        stateLock.unlock()

        guard shouldRunVision else { return }

        var hasValidFrame = false
        var mapHeaderCrop: CGImage?

        autoreleasepool {
            // 960 px longest edge gives small ban icons crisp pixels while staying ~2.5 MB RAM
            guard let extracted = extractor.extractRGBA(from: sampleBuffer, maxWidth: 960),
                  extracted.buffer.width > 64,
                  extracted.buffer.height > 64 else {
                return
            }
            // Zero-allocation memcpy into reusable `visionBuffer` (exclusively owned while `isVisionBusy == true`)
            visionBuffer.copy(from: extracted.buffer)
            hasValidFrame = true

            // Dynamic map header crop ONLY when Map OCR is actually due (~70–90% fewer GPU crops when map is locked!)
            stateLock.lock()
            let dynamicHeaderRect = lastKnownMapHeaderRect
            let shouldCropHeader = !isMapCurrentlyKnown || (now - lastMapOCRTimestamp) >= 0.45
            stateLock.unlock()
            if shouldCropHeader {
                mapHeaderCrop = extractor.cropMapHeader(from: extracted.orientedImage, normalizedTopLeftRect: dynamicHeaderRect)
            }
        }

        guard hasValidFrame else {
            stateLock.lock()
            isVisionBusy = false
            stateLock.unlock()
            return
        }

        let capturedNow = now
        visionQueue.async { [weak self] in
            guard let self else { return }
            defer {
                self.stateLock.lock()
                self.isVisionBusy = false
                self.stateLock.unlock()
            }
            self.processVisionSnapshot(
                frameBuf: self.visionBuffer,
                mapHeaderCrop: mapHeaderCrop,
                now: capturedNow
            )
        }
    }

    private func processVisionSnapshot(
        frameBuf: RGBAFrameBuffer,
        mapHeaderCrop: CGImage?,
        now: CFTimeInterval
    ) {
        var snapshotToEvaluate: DraftSnapshot?
        var statusUpdateToSend: LiveBridgePayload?

        autoreleasepool {
            let bw = frameBuf.width
            let bh = frameBuf.height

            let excl = tracker.confirmedExclusions
            // Self-healing auto-rescan: if draft is seen yet map hasn't locked for >= 4 frames (~0.7s),
            // force a clean rect rescan so a stale/shifted transition rect NEVER blocks recognition!
            let shouldForceRescan = (tracker.currentMapInfo == nil && unresolvedMapStreak >= 4)
            if shouldForceRescan {
                unresolvedMapStreak = 0
            }
            let analysis = analyzer.analyze(
                frame: frameBuf,
                forceRescanRect: shouldForceRescan,
                lockedPicksBySlot: excl.picksBySlot,
                lockedBanKeys: excl.bans
            )
            if !analysis.isTransientFlash { extractor.report(isDraft: analysis.isDraftScreen) }
            var shouldResetCachesForLeave = false
            var keepFinishedEndscreen = false
            var wasInActiveDraft = false
            var currentNonDraftStreak = 0
            stateLock.lock()
            let prevMapRect = lastKnownMapHeaderRect
            lastDiagnosticText = analysis.diagnosticSummary
            keepFinishedEndscreen = (lastSentPayload?.phase == "finished") || holdingMatchEndscreen
            wasInActiveDraft = (lastSentPayload?.isDraftScreen == true)
            if analysis.isTransientFlash {
                // Brief bright screen flash / whiteout: hold exact state without incrementing leave streak!
                currentNonDraftStreak = nonDraftFrameStreak
            } else if analysis.isDraftScreen {
                nonDraftFrameStreak = 0
                currentNonDraftStreak = 0
            } else {
                nonDraftFrameStreak = min(100, nonDraftFrameStreak + 1)
                currentNonDraftStreak = nonDraftFrameStreak
                // 1) Completed draft entered the match (~8.5s out of draft = 25 frames):
                //    Silently reset internal vision & eval state so Draft #2 on ANY new map locks on Frame 1,
                //    while `holdingMatchEndscreen = true` keeps Draft #1's Endscreen visible on PiP during the match!
                if nonDraftFrameStreak == 25 && lastSentPayload?.phase == "finished" {
                    shouldResetCachesForLeave = true
                    holdingMatchEndscreen = true
                    keepFinishedEndscreen = true
                    lastEvaluatedSignature = ""
                    lastHoverSignature = ""
                    previousEvaluatedDraft = nil
                    pickHistory = []
                    lastEvaluation = nil
                    lastSentPayload = nil
                    lastMapOCRTimestamp = 0
                    isMapCurrentlyKnown = false
                    lastPlayerOCRTimestamp = 0
                    detectedMyBlueSlot = nil
                    detectedSlotForMapKey = nil
                    unresolvedMapStreak = 0
                } else if nonDraftFrameStreak == 48 && !keepFinishedEndscreen {
                    // 2) Sustained leave (~8+s) of an incomplete draft: flush stale vision & eval state
                    shouldResetCachesForLeave = true
                    lastEvaluatedSignature = ""
                    lastHoverSignature = ""
                    previousEvaluatedDraft = nil
                    pickHistory = []
                    lastEvaluation = nil
                    lastSentPayload = nil
                    lastMapOCRTimestamp = 0
                    isMapCurrentlyKnown = false
                    lastPlayerOCRTimestamp = 0
                    detectedMyBlueSlot = nil
                    detectedSlotForMapKey = nil
                    unresolvedMapStreak = 0
                }
            }
            if let exactRect = analysis.mapHeaderNormalizedRect, exactRect.width > 0.04, exactRect.height > 0.015 {
                lastKnownMapHeaderRect = exactRect
            }
            stateLock.unlock()
            if shouldResetCachesForLeave {
                activeEvalTask?.cancel()
                activeEvalTask = nil
                analyzer.resetCache()
                tracker.reset()
            }
            if analysis.isTransientFlash {
                // Hold the current live HUD untouched across the brightness flash!
                return
            }
            guard analysis.isDraftScreen else {
                if var last = tracker.update(analysis: analysis, mapResult: nil, immediate: false) {
                    // The draft closed right after the last pick.
                    stateLock.lock()
                    last.myBlueSlot = LiveBridgeClient.shared.syncedManualMyBlueSlot ?? detectedMyBlueSlot
                    lastEvaluatedSignature = last.changeSignature
                    lastLiveResyncTimestamp = now
                    stateLock.unlock()
                    snapshotToEvaluate = last
                    return
                }
                // Debounce non-draft status by >= 28 frames (~4.8s) while a draft is active so 1–3s flashes NEVER chop off the HUD!
                let statusDebounce = wasInActiveDraft ? 28 : 6
                if !keepFinishedEndscreen && currentNonDraftStreak >= statusDebounce && now - lastStatusPushTimestamp >= statusPushInterval {
                    lastStatusPushTimestamp = now
                    statusUpdateToSend = .statusOnly(
                        isActive: true,
                        isDraft: false,
                        text: "Live läuft (\(bw)×\(bh)) · Öffne das Spiel"
                    )
                }
                return
            }

            // Smart Map Recognition (Frame-1 instant lock for iPad, iPhone, AND embedded Discord streams!):
            // 0) Map name compared with all names in the game font (`MapNameMatcher`)
            // 1) Full-resolution White-Text Isolated Apple Vision OCR (`mapHeaderCrop`)
            // 2) Exact anchored sub-rect OCR from `frameBuf` (handles shifted Discord stream windows on Frame 1!)
            // 3) Instant <1 ms 480-dim `schrift()` vector matching against `bs-live-muster` `standard.m` + `m2`!
            var mapResult: MapRecognitionResult?
            if let lockedKey = LiveBridgeClient.shared.syncedLockedMapKey,
               let lockedMap = MapCatalog.shared.map(forKey: lockedKey) {
                mapResult = MapRecognitionResult(map: lockedMap, confidence: 1.0, recognizedText: lockedMap.name)
            } else {
                let ocrInterval: CFTimeInterval
                if tracker.currentMapInfo == nil || tracker.hasPendingMapSwitch {
                    // Instant fast verification (~0.55s) when map is unknown OR a new map candidate was just spotted!
                    ocrInterval = mapOCRRefreshWhenUnknown
                } else if analysis.isBanPhase {
                    // Fast 1.4s check during Ban Phase so dodged back-to-back drafts switch maps immediately!
                    ocrInterval = 1.4
                } else {
                    ocrInterval = mapOCRRefreshWhenKnown
                }
                let needsMapOCR = (tracker.currentMapInfo == nil) || (now - lastMapOCRTimestamp >= ocrInterval)
                stateLock.lock()
                isMapCurrentlyKnown = (tracker.currentMapInfo != nil) && !tracker.hasPendingMapSwitch
                stateLock.unlock()
                // Tier 0: map name read letter by letter in every frame (no OCR, no full-resolution crop needed)
                mapResult = analysis.namedMapResult
                if mapResult != nil { lastMapOCRTimestamp = now }
                if mapResult == nil && needsMapOCR {
                    lastMapOCRTimestamp = now
                    // Check if the newly detected gameRect's map header moved significantly (e.g. Discord stream window / portrait)
                    let rectShifted: Bool = {
                        guard let exact = analysis.mapHeaderNormalizedRect else { return false }
                        return abs(exact.origin.x - prevMapRect.origin.x) > 0.05
                            || abs(exact.origin.y - prevMapRect.origin.y) > 0.05
                            || abs(exact.width - prevMapRect.width) > 0.08
                    }()

                    // Tier 1 / Tier 2 (single Vision OCR call per frame to stay safely under iOS's 50 MB extension RAM limit!)
                    if !rectShifted, let headerCrop = mapHeaderCrop {
                        mapResult = ocrRecognizer.recognizeMap(in: headerCrop, modeColorHint: analysis.modeColorHint)
                    } else if let exactRect = analysis.mapHeaderNormalizedRect,
                              let exactCrop = frameBuf.cropCGImage(normalizedTopLeftRect: exactRect) {
                        mapResult = ocrRecognizer.recognizeMap(in: exactCrop, modeColorHint: analysis.modeColorHint)
                    }
                }
                // Tier 3: Instant <1 ms, 0 MB RAM 480-dim `schrift()` vector match on EVERY frame while map is unknown!
                if mapResult == nil && tracker.currentMapInfo == nil,
                   !analysis.mapTextVectors.isEmpty,
                   let vecMatch = ReferenceMatcher.shared.matchMap(
                       featureVectors: analysis.mapTextVectors,
                       modeColorHint: analysis.modeColorHint
                   ),
                   let matchedMap = MapCatalog.shared.map(forKey: vecMatch.key) {
                    mapResult = MapRecognitionResult(
                        map: matchedMap,
                        confidence: Double(vecMatch.score),
                        recognizedText: matchedMap.name
                    )
                }
            }

            stateLock.lock()
            tracker.mySlot = LiveBridgeClient.shared.syncedManualMyBlueSlot ?? detectedMyBlueSlot
            stateLock.unlock()
            if var snapshot = tracker.update(
                analysis: analysis,
                mapResult: mapResult,
                immediate: false,
                blueOverrides: LiveBridgeClient.shared.syncedBlueOverrides,
                redOverrides: LiveBridgeClient.shared.syncedRedOverrides,
                banOverrides: LiveBridgeClient.shared.syncedBanOverrides
            ) {
                unresolvedMapStreak = 0

                // Detect which Blue row (0/1/2) belongs to the connected Brawl Stars account via fast Vision OCR!
                // Resets automatically when a new map starts; runs at most once per 1.4s until locked for the draft.
                if let manualSlot = LiveBridgeClient.shared.syncedManualMyBlueSlot {
                    snapshot.myBlueSlot = manualSlot
                } else if let targetName = LiveBridgeClient.shared.syncedPlayerName, !targetName.isEmpty {
                    stateLock.lock()
                    if detectedSlotForMapKey != snapshot.mapKey {
                        detectedSlotForMapKey = snapshot.mapKey
                        detectedMyBlueSlot = nil
                        lastPlayerOCRTimestamp = 0
                    }
                    let knownSlot = detectedMyBlueSlot
                    let canRunOCR = (knownSlot == nil) && ((now - lastPlayerOCRTimestamp) >= 1.4)
                    if canRunOCR { lastPlayerOCRTimestamp = now }
                    stateLock.unlock()

                    if let known = knownSlot {
                        snapshot.myBlueSlot = known
                    } else if canRunOCR, analysis.blueNameNormalizedRects.count == 3 {
                        let nameImages = analysis.blueNameNormalizedRects.compactMap {
                            frameBuf.cropCGImage(normalizedTopLeftRect: $0)
                        }
                        if nameImages.count == 3,
                           let matchedSlot = ocrRecognizer.recognizePlayerSlot(in: nameImages, targetPlayerName: targetName) {
                            stateLock.lock()
                            detectedMyBlueSlot = matchedSlot
                            stateLock.unlock()
                            snapshot.myBlueSlot = matchedSlot
                        }
                    }
                }

                let sig = evaluationSignature(snapshot, settings: LiveBridgeClient.shared.syncedSettings)
                if var next = tracker.coming, earlyAsk.worth(now: snapshot.changeSignature, coming: next.draft.changeSignature, sure: next.sure) {
                    next.draft.myBlueSlot = snapshot.myBlueSlot
                    let bridge = LiveBridgeClient.shared
                    SlengineAPIClient.shared.prepare(
                        draft: next.draft, settings: bridge.syncedSettings,
                        p11Keys: bridge.syncedP11Keys, favoriteKeys: bridge.syncedFavoriteKeys
                    )
                }
                let hoverSig = "\(snapshot.hoveringBlue ?? "")|\(snapshot.hoveringRed ?? "")"
                stateLock.lock()
                holdingMatchEndscreen = false
                if sig != lastEvaluatedSignature {
                    lastEvaluatedSignature = sig
                    lastHoverSignature = hoverSig
                    lastLiveResyncTimestamp = now
                    snapshotToEvaluate = snapshot
                } else if hoverSig != lastHoverSignature, let prev = lastSentPayload {
                    lastHoverSignature = hoverSig
                    lastLiveResyncTimestamp = now
                    let syncedEng = LiveBridgeClient.shared.syncedSettings.english
                    let hoverBluePre = lastEvaluation.flatMap {
                        LiveBridgePayload.computeHoverPreGrade(hoveredKey: snapshot.hoveringBlue, team: .blue, evaluation: $0, english: syncedEng)
                    }
                    let hoverRedPre = lastEvaluation.flatMap {
                        LiveBridgePayload.computeHoverPreGrade(hoveredKey: snapshot.hoveringRed, team: .red, evaluation: $0, english: syncedEng)
                    }
                    // Instant hover preview + pre-lock grade update on PiP without re-querying HTTP API
                    statusUpdateToSend = LiveBridgePayload(
                        timestamp: Date().timeIntervalSince1970,
                        isBroadcastActive: prev.isBroadcastActive,
                        isDraftScreen: prev.isDraftScreen,
                        mapRecognized: prev.mapRecognized,
                        isEvaluating: prev.isEvaluating,
                        statusText: prev.statusText,
                        mapKey: prev.mapKey,
                        mapName: prev.mapName,
                        modeKey: prev.modeKey,
                        phase: prev.phase,
                        firstPick: prev.firstPick,
                        bluePicks: prev.bluePicks,
                        redPicks: prev.redPicks,
                        bans: prev.bans,
                        blueBans: prev.blueBans,
                        redBans: prev.redBans,
                        hoveringBlue: snapshot.hoveringBlue,
                        hoveringRed: snapshot.hoveringRed,
                        hoverBlueGrade: hoverBluePre?.grade,
                        hoverBlueDeltaText: hoverBluePre?.deltaText,
                        hoverRedGrade: hoverRedPre?.grade,
                        hoverRedDeltaText: hoverRedPre?.deltaText,
                        onlyP11Active: prev.onlyP11Active,
                        topPickIsP11: prev.topPickIsP11,
                        diagnosticText: analysis.diagnosticSummary,
                        blueWinChance: prev.blueWinChance,
                        activeTeam: prev.activeTeam,
                        topPickKey: prev.topPickKey,
                        topPickName: prev.topPickName,
                        topPickWinPercent: prev.topPickWinPercent,
                        topPickIsBan: prev.topPickIsBan,
                        topPickReasons: prev.topPickReasons,
                        expectedLine: prev.expectedLine,
                        alternatives: prev.alternatives,
                        pickGrades: prev.pickGrades,
                        pickRanks: prev.pickRanks,
                        pickDeltas: prev.pickDeltas,
                        pickBetterKeys: prev.pickBetterKeys,
                        blueAccuracy: prev.blueAccuracy,
                        redAccuracy: prev.redAccuracy,
                        topPartnerKey: prev.topPartnerKey,
                        topPartnerName: prev.topPartnerName,
                        topCounterGain: prev.topCounterGain,
                        topInstantDeltaText: prev.topInstantDeltaText,
                        edgeText: prev.edgeText,
                        bo3SummaryText: prev.bo3SummaryText,
                        eloSummaryText: prev.eloSummaryText,
                        dangerCounterKey: prev.dangerCounterKey,
                        dangerCounterName: prev.dangerCounterName,
                        dangerCostText: prev.dangerCostText,
                        english: syncedEng,
                        p11LostWinPoints: prev.p11LostWinPoints,
                        p11SkippedBestName: prev.p11SkippedBestName,
                        eloStakes: prev.eloStakes,
                        myBlueSlot: snapshot.myBlueSlot ?? prev.myBlueSlot,
                        onlyFavoritesActive: prev.onlyFavoritesActive,
                        mustHaveActive: prev.mustHaveActive,
                        isMyTurnNow: snapshot.myBlueSlot != nil ? snapshot.isMyOwnPickTurn : prev.isMyTurnNow,
                        pickLosses: prev.pickLosses
                    )
                } else if let prev = lastSentPayload, (now - lastLiveResyncTimestamp) >= liveResyncInterval {
                    // Periodic resync heartbeat: guarantees the main app & PiP HUD recover automatically if any localhost packet dropped!
                    lastLiveResyncTimestamp = now
                    statusUpdateToSend = prev
                }
                stateLock.unlock()
            } else {
                unresolvedMapStreak += 1
                // Never overwrite a held finished-draft Endscreen with an unresolved "Lese Mapname …" status ping!
                if !keepFinishedEndscreen && now - lastStatusPushTimestamp >= 0.75 {
                    lastStatusPushTimestamp = now
                    let preview = tracker.currentPreviewSlots
                    let modeLabel = analysis.modeColorHint.flatMap { GameMode(rawValue: $0)?.displayName }
                    let detail = modeLabel.map { "Draft erkannt (\($0)) · Lese Mapname …" } ?? "Draft erkannt · Lese Mapname …"
                    let syncedEng = LiveBridgeClient.shared.syncedSettings.english
                    // Send recognized picks/bans/hovers immediately even while Map OCR is still locking!
                    statusUpdateToSend = LiveBridgePayload(
                        timestamp: Date().timeIntervalSince1970,
                        isBroadcastActive: true,
                        isDraftScreen: true,
                        mapRecognized: false,
                        isEvaluating: false,
                        statusText: detail,
                        mapKey: nil,
                        mapName: nil,
                        modeKey: analysis.modeColorHint,
                        phase: preview.phase.rawValue,
                        firstPick: preview.firstPick.rawValue,
                        bluePicks: preview.bluePicks,
                        redPicks: preview.redPicks,
                        bans: preview.bans,
                        blueBans: preview.blueBans,
                        redBans: preview.redBans,
                        hoveringBlue: preview.hoveringBlue,
                        hoveringRed: preview.hoveringRed,
                        hoverBlueGrade: nil,
                        hoverBlueDeltaText: nil,
                        hoverRedGrade: nil,
                        hoverRedDeltaText: nil,
                        onlyP11Active: false,
                        topPickIsP11: false,
                        diagnosticText: analysis.diagnosticSummary,
                        blueWinChance: 0.5,
                        activeTeam: nil,
                        topPickKey: nil,
                        topPickName: nil,
                        topPickWinPercent: nil,
                        topPickIsBan: preview.phase == .ban,
                        topPickReasons: [],
                        expectedLine: [],
                        alternatives: [],
                        pickGrades: [:],
                        pickRanks: [:],
                        pickDeltas: [:],
                        pickBetterKeys: [:],
                        blueAccuracy: nil,
                        redAccuracy: nil,
                        topPartnerKey: nil,
                        topPartnerName: nil,
                        topCounterGain: 0,
                        topInstantDeltaText: nil,
                        edgeText: syncedEng ? "even" : "offen",
                        bo3SummaryText: syncedEng ? "Set 50%" : "Satz 50%",
                        eloSummaryText: nil,
                        dangerCounterKey: nil,
                        dangerCounterName: nil,
                        dangerCostText: nil,
                        english: syncedEng
                    )
                }
            }
        }

        if let statusPayload = statusUpdateToSend {
            LiveBridgeClient.shared.send(statusPayload)
        }

        if let snapshot = snapshotToEvaluate {
            stateLock.lock()
            let prev = lastSentPayload
            stateLock.unlock()
            let bridge = LiveBridgeClient.shared
            let settings = bridge.syncedSettings
            let pool = PickPool.of(settings, p11Keys: bridge.syncedP11Keys, favoriteKeys: bridge.syncedFavoriteKeys)
            let pending = LiveBridgePayload.pendingEvaluation(from: snapshot, previous: prev, planned: settings.plannedPick, pool: pool)
            stateLock.lock()
            lastSentPayload = pending
            stateLock.unlock()
            bridge.send(pending)
            triggerSlengineEvaluation(for: snapshot)
        }
    }

    private func evaluationSignature(_ snapshot: DraftSnapshot, settings: SlengineSettings) -> String {
        snapshot.changeSignature + (snapshot.phase == .ban ? "|" + (settings.plannedPick ?? "") : "")
    }

    private func triggerSlengineEvaluation(for snapshot: DraftSnapshot) {
        activeEvalTask?.cancel()

        stateLock.lock()
        let prevDraft = previousEvaluatedDraft
        let prevEval = lastEvaluation
        if let prev = prevDraft,
           prev.mapKey != snapshot.mapKey || snapshot.totalPicks == 0 {
            // Only a really new draft clears the ratings. A pick that is unreadable for one frame must not:
            // that used to delete all ratings, and only the picks locked afterwards got one again.
            pickHistory = []
        }
        let newlyLockedPicks = detectAllNewPicks(from: prevDraft, to: snapshot)
        let diagSnapshot = lastDiagnosticText
        stateLock.unlock()

        let syncedSettings = LiveBridgeClient.shared.syncedSettings
        let comfortKeys = LiveBridgeClient.shared.syncedComfortKeys
        let p11Keys = LiveBridgeClient.shared.syncedP11Keys
        let favoriteKeys = LiveBridgeClient.shared.syncedFavoriteKeys
        let p11FilterActive = syncedSettings.onlyPower11 && !p11Keys.isEmpty
        let favFilterActive = syncedSettings.onlyFavorites && !favoriteKeys.isEmpty

        activeEvalTask = Task { [weak self] in
            do {
                let evaluation = try await SlengineAPIClient.shared.evaluate(
                    draft: snapshot,
                    settings: syncedSettings,
                    p11Keys: p11Keys,
                    favoriteKeys: favoriteKeys
                )
                guard !Task.isCancelled else { return }

                guard let self else { return }

                // 1) Rate a single new pick in 0 ms from `prevEval` for an instant icon. Two picks locked at once share one
                // win chance, so they are rated separately in step 3.
                var localEntries: [PickHistoryEntry] = []
                if newlyLockedPicks.count == 1, let np = newlyLockedPicks.first,
                   prevDraft?.totalPicks == snapshot.totalPicks - 1,
                   let entry = Self.gradeLocally(
                       pickedKey: np.key,
                       team: np.team,
                       prevEval: prevEval,
                       afterBlueWinChance: evaluation.blueWinChance,
                       comfortKeys: comfortKeys
                   ) {
                    localEntries.append(entry)
                }
                let updatedHistory = self.mergeHistory(localEntries, for: snapshot)

                // 2) Send #1 PICK + Win% + local Chess Grades IMMEDIATELY (never blocked by extra grade HTTP calls!)
                let payload = LiveBridgePayload.from(
                    draft: snapshot,
                    evaluation: evaluation,
                    history: updatedHistory,
                    mapRecognized: true,
                    isBroadcastActive: true,
                    english: syncedSettings.english,
                    onlyP11Active: p11FilterActive,
                    onlyFavoritesActive: favFilterActive,
                    mustHaveActive: syncedSettings.needs.any,
                    p11Keys: p11Keys,
                    diagnosticText: diagSnapshot
                )
                self.commitEvaluationState(snapshot: snapshot, evaluation: evaluation, payload: payload)
                LiveBridgeClient.shared.send(payload)
                let playSound = !syncedSettings.soundOnlyOnMyTurn || snapshot.needsTurnAlert(
                    after: prevDraft, previousPick: prevEval?.topPick?.key, pick: evaluation.topPick?.key
                )
                DraftNotificationService.shared.postRecommendationBanner(evaluation: evaluation, draft: snapshot, playSound: playSound)

                // 3) Every pick of both teams that still has no rating gets one in the background (double picks, off-meta picks,
                // broadcast started mid-draft, earlier request failed)
                self.gradeMissingPicks(
                    in: snapshot,
                    settings: syncedSettings,
                    comfortKeys: comfortKeys,
                    onlyP11: p11FilterActive,
                    onlyFavorites: favFilterActive,
                    p11Keys: p11Keys
                )
            } catch SlengineAPIError.paused {
                // Server paused apps: show it once; no retry loop (the next draft change asks again, at most every 5 min).
                guard let self else { return }
                self.stateLock.lock()
                let prev = self.lastSentPayload
                self.stateLock.unlock()
                LiveBridgeClient.shared.send(
                    .pendingEvaluation(from: snapshot, previous: prev, pausedText: SlesdraftsApp.pausedText(english: syncedSettings.english))
                )
            } catch {
                // Say it instead of "Calculating" for ever, and wait before asking again: retrying at once with every
                // frame kept a struggling server busy.
                guard let self, !Task.isCancelled else { return }
                self.stateLock.lock()
                self.failedEvaluations += 1
                let wait = min(6, 1.5 * Double(self.failedEvaluations))
                let prev = self.lastSentPayload
                self.stateLock.unlock()
                LiveBridgeClient.shared.send(
                    .pendingEvaluation(from: snapshot, previous: prev, pausedText: SlesdraftsApp.noAnswerText(english: syncedSettings.english))
                )
                try? await Task.sleep(nanoseconds: UInt64(wait * 1_000_000_000))
                guard !Task.isCancelled else { return }
                self.clearSignatureIfMatching(self.evaluationSignature(snapshot, settings: syncedSettings))
            }
        }
    }

    /// Detects ALL newly locked picks between `previous` and `current` (supports single picks,
    /// fast double picks, AND Pick #1 right after Ban Phase / mid-draft join).
    private func detectAllNewPicks(from previous: DraftSnapshot?, to current: DraftSnapshot) -> [(key: String, team: TeamColor)] {
        guard current.phase != .ban else { return [] }
        let prevSameMap = (previous?.mapKey == current.mapKey) ? previous : nil
        let prevBlue = Set((prevSameMap?.bluePicks ?? []).map { BrawlerCatalog.canonicalKey($0) })
        let prevRed = Set((prevSameMap?.redPicks ?? []).map { BrawlerCatalog.canonicalKey($0) })

        var added: [(key: String, team: TeamColor)] = []
        for k in current.bluePicks {
            let canon = BrawlerCatalog.canonicalKey(k)
            if !prevBlue.contains(canon) {
                added.append((canon, .blue))
            }
        }
        for k in current.redPicks {
            let canon = BrawlerCatalog.canonicalKey(k)
            if !prevRed.contains(canon) {
                added.append((canon, .red))
            }
        }
        return added
    }

    /// Computes exact Chess Grade (`brill`, `best`, `gut`, `komf`, `ok`, `ung`, `fehl`, `patz`) in 0 ms
    /// using the already-computed `prevEval.recommendations` right before the pick locked in!
    private static func gradeLocally(
        pickedKey: String,
        team: TeamColor,
        prevEval: SlengineEvaluation?,
        afterBlueWinChance: Double,
        comfortKeys: Set<String>
    ) -> PickHistoryEntry? {
        guard let prev = prevEval,
              !prev.isBanPhase,
              prev.activeTeam == team,
              let best = prev.recommendations.first else {
            return nil
        }
        let canon = BrawlerCatalog.canonicalKey(pickedKey)
        guard let idx = prev.recommendations.firstIndex(where: { BrawlerCatalog.canonicalKey($0.key) == canon }) else {
            return nil
        }
        let pickedRec = prev.recommendations[idx]
        let bestWert = best.winChance
        let secondWert = prev.recommendations.count > 1 ? prev.recommendations[1].winChance : bestWert
        let loss = max(0.0, bestWert - pickedRec.winChance)
        let gap = max(0.0, bestWert - secondWert)
        let rank = idx + 1
        let isComfort = (team == .blue) && comfortKeys.contains(canon)
        let grade = PickGrade.classify(loss: loss, rank: rank, gap: gap, isComfort: isComfort)

        let pBeforeTeam = (team == .blue) ? prev.blueWinChance : (1.0 - prev.blueWinChance)
        let pAfterTeam = (team == .blue) ? afterBlueWinChance : (1.0 - afterBlueWinChance)

        return PickHistoryEntry(
            brawlerKey: canon,
            team: team,
            rank: rank,
            loss: loss,
            gap: gap,
            deltaFromBefore: pAfterTeam - pBeforeTeam,
            blueChanceAfter: afterBlueWinChance,
            bestAlternativeKey: best.key,
            grade: grade
        )
    }

    private static func historyID(_ key: String, _ team: TeamColor) -> String {
        "\(team == .blue ? "a" : "b")\(BrawlerCatalog.canonicalKey(key))"
    }

    private static func pickIDs(of draft: DraftSnapshot) -> [(id: String, key: String, team: TeamColor)] {
        let blue = draft.bluePicks.map { (id: historyID($0, .blue), key: $0, team: TeamColor.blue) }
        let red = draft.redPicks.map { (id: historyID($0, .red), key: $0, team: TeamColor.red) }
        return blue + red
    }

    /// Adds ratings to the shared history and returns those that belong to `draft`.
    private func mergeHistory(_ entries: [PickHistoryEntry], for draft: DraftSnapshot) -> [PickHistoryEntry] {
        stateLock.lock()
        defer { stateLock.unlock() }
        for entry in entries {
            let id = Self.historyID(entry.brawlerKey, entry.team)
            if !pickHistory.contains(where: { Self.historyID($0.brawlerKey, $0.team) == id }) { pickHistory.append(entry) }
        }
        let ids = Set(Self.pickIDs(of: draft).map(\.id))
        return pickHistory.filter { ids.contains(Self.historyID($0.brawlerKey, $0.team)) }
    }

    /// What a rating is calculated from. Live, a ban or the First Pick is sometimes read a moment later than the
    /// picks; the rating is then calculated once more instead of keeping the first number.
    private static func basis(of before: DraftSnapshot) -> String {
        "\(before.mapKey)|\(before.firstPick.rawValue)|\(before.bluePicks)|\(before.redPicks)|\(before.bans.sorted())"
    }

    private func gradeMissingPicks(
        in snapshot: DraftSnapshot,
        settings: SlengineSettings,
        comfortKeys: Set<String>,
        onlyP11: Bool,
        onlyFavorites: Bool,
        p11Keys: Set<String>
    ) {
        stateLock.lock()
        let known = Set(pickHistory.map { Self.historyID($0.brawlerKey, $0.team) })
        gradeBasis = gradeBasis.filter { known.contains($0.key) || gradesInFlight.contains($0.key) }
        let missing = Self.pickIDs(of: snapshot).filter { pick in
            guard !gradesInFlight.contains(pick.id),
                  let before = snapshot.stateAround(pick: pick.key, team: pick.team)?.before else { return false }
            let basis = Self.basis(of: before)
            let old = gradeBasis.updateValue(basis, forKey: pick.id)
            return !known.contains(pick.id) || (old != nil && old != basis)
        }
        gradesInFlight.formUnion(missing.map(\.id))
        stateLock.unlock()
        guard !missing.isEmpty else { return }

        Task { [weak self] in
            var open = missing
            for attempt in 0..<3 where !open.isEmpty {
                if attempt > 0 { try? await Task.sleep(nanoseconds: 4_000_000_000) }
                guard let self, self.isStillCurrent(mapKey: snapshot.mapKey) else { break }
                var failed: [(id: String, key: String, team: TeamColor)] = []
                for pick in open {
                    guard let state = snapshot.stateAround(pick: pick.key, team: pick.team),
                          let entry = await SlengineAPIClient.shared.gradePick(
                              pickedKey: pick.key,
                              team: pick.team,
                              beforeDraft: state.before,
                              afterDraft: state.after,
                              settings: settings,
                              comfortKeys: comfortKeys
                          ) else {
                        failed.append(pick)
                        continue
                    }
                    self.mergeRemoteGradesAndPush(
                        entries: [entry],
                        mapKey: snapshot.mapKey,
                        english: settings.english,
                        onlyP11: onlyP11,
                        onlyFavorites: onlyFavorites,
                        mustHave: settings.needs.any,
                        p11Keys: p11Keys
                    )
                }
                open = failed
            }
            self?.finishGrading(missing.map(\.id))
        }
    }

    private func isStillCurrent(mapKey: String) -> Bool {
        stateLock.lock()
        defer { stateLock.unlock() }
        return previousEvaluatedDraft?.mapKey == mapKey
    }

    private func finishGrading(_ ids: [String]) {
        stateLock.lock()
        gradesInFlight.subtract(ids)
        stateLock.unlock()
    }

    private func mergeRemoteGradesAndPush(
        entries: [PickHistoryEntry],
        mapKey: String,
        english: Bool,
        onlyP11: Bool,
        onlyFavorites: Bool,
        mustHave: Bool,
        p11Keys: Set<String>
    ) {
        stateLock.lock()
        guard let curSnap = previousEvaluatedDraft,
              curSnap.mapKey == mapKey,
              let curEval = lastEvaluation else {
            stateLock.unlock()
            return
        }
        let ids = Set(Self.pickIDs(of: curSnap).map(\.id))
        for entry in entries where ids.contains(Self.historyID(entry.brawlerKey, entry.team)) {
            pickHistory.removeAll { Self.historyID($0.brawlerKey, $0.team) == Self.historyID(entry.brawlerKey, entry.team) }
            pickHistory.append(entry)
        }
        let mergedHistory = pickHistory.filter { ids.contains(Self.historyID($0.brawlerKey, $0.team)) }
        let diag = lastDiagnosticText
        let updatedPayload = LiveBridgePayload.from(
            draft: curSnap,
            evaluation: curEval,
            history: mergedHistory,
            mapRecognized: true,
            isBroadcastActive: true,
            english: english,
            onlyP11Active: onlyP11,
            onlyFavoritesActive: onlyFavorites,
            mustHaveActive: mustHave,
            p11Keys: p11Keys,
            diagnosticText: diag
        )
        lastSentPayload = updatedPayload
        stateLock.unlock()
        LiveBridgeClient.shared.send(updatedPayload)
    }

    private func commitEvaluationState(snapshot: DraftSnapshot, evaluation: SlengineEvaluation, payload: LiveBridgePayload) {
        stateLock.lock()
        previousEvaluatedDraft = snapshot
        failedEvaluations = 0
        lastEvaluation = evaluation
        lastSentPayload = payload
        stateLock.unlock()
    }

    private func clearSignatureIfMatching(_ signature: String) {
        stateLock.lock()
        if lastEvaluatedSignature == signature {
            lastEvaluatedSignature = ""
        }
        stateLock.unlock()
    }
}
