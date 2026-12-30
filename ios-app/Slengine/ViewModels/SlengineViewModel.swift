import PhotosUI
import SwiftUI
import UIKit
import UserNotifications

enum SlotPickerTarget: Identifiable {
    case bluePick(Int)
    case redPick(Int)
    case ban(Int)

    var id: String {
        switch self {
        case .bluePick(let i): return "blue-\(i)"
        case .redPick(let i): return "red-\(i)"
        case .ban(let i): return "ban-\(i)"
        }
    }

    func title(english: Bool) -> String {
        switch self {
        case .bluePick(let i): return "\(english ? L("Blue") : "Blau") · Pick \(i + 1)"
        case .redPick(let i): return "\(english ? L("Red") : "Rot") · Pick \(i + 1)"
        case .ban(let i): return "\(i < 3 ? (english ? L("Blue") : "Blau") : (english ? L("Red") : "Rot")) · Ban \(i % 3 + 1)"
        }
    }
}

private struct DraftUndoSnapshot {
    let phase: DraftPhase
    let firstPick: TeamColor
    let blueSlots: [String?]
    let redSlots: [String?]
    let banSlots: [String?]
    let pickHistory: [PickHistoryEntry]
}

@MainActor
final class SlengineViewModel: ObservableObject {
    // Draft state
    @Published var selectedMap: DraftMapInfo = MapCatalog.defaultMaps.first { $0.key == "HARDROCKMINE" } ?? MapCatalog.defaultMaps[0]
    @Published var phase: DraftPhase = .pick
    @Published var firstPick: TeamColor = .blue
    @Published var blueSlots: [String?] = [nil, nil, nil]
    @Published var redSlots: [String?] = [nil, nil, nil]
    @Published var banSlots: [String?] = [nil, nil, nil, nil, nil, nil]

    // Slengine settings, history & undo
    @Published var settings: SlengineSettings = SlengineViewModel.loadSavedSettings() {
        willSet { SlesLang.current = newValue.language }
    }
    @Published var pickHistory: [PickHistoryEntry] = []
    @Published private(set) var canUndo: Bool = false

    // Slengine API result
    @Published var evaluation: SlengineEvaluation?
    @Published var isEvaluating: Bool = false
    @Published var errorMessage: String?

    // System, permissions, floating PiP overlay & Discord compatibility modes
    @Published var notificationStatus: UNAuthorizationStatus = .notDetermined
    @Published var isScreenCaptured: Bool = UIScreen.main.isCaptured
    @Published var isSlengineBroadcastActive: Bool = false
    @Published var isDiscordModeEnabled: Bool = false
    @Published var isWiFiRelayEnabled: Bool = false
    @Published var availableMaps: [DraftMapInfo] = MapCatalog.shared.maps
    @Published var referenceCount: Int = ReferenceMatcher.shared.referenceCount
    @Published var liveBridgeStatus: String?
    @Published var liveDiagnosticText: String?
    @Published var isMapAutoRecognized: Bool = false
    @Published var isMapLockedManually: Bool = false
    @Published var isNewDraftBannerVisible: Bool = false
    @Published var newDraftMapName: String = ""
    @Published var draftAnimationID: Int = 0
    @Published var hoveringBlueKey: String? = nil
    @Published var hoveringRedKey: String? = nil
    @Published var hoverBlueGrade: PickGrade? = nil
    @Published var hoverBlueDeltaText: String? = nil
    @Published var hoverRedGrade: PickGrade? = nil
    @Published var hoverRedDeltaText: String? = nil
    /// Auto-detected (via Blue-row player-name OCR) or manually tapped Blue slot (`0`, `1`, `2`) for the connected account!
    @Published var myBlueSlot: Int? = nil
    @Published var isMyBlueSlotManual: Bool = false

    private var lastLiveMapKey: String?
    private var lastLivePickCount: Int = 0
    private var polledPickCount = 0   // picks known when the lobby search started
    private var lastLiveSyncedEvalSignature: String = ""
    private var manualBlueOverrides: [String?] = [nil, nil, nil]
    private var manualRedOverrides: [String?] = [nil, nil, nil]
    private var manualBanOverrides: [String?] = [nil, nil, nil, nil, nil, nil]
    private var newDraftBannerWorkItem: DispatchWorkItem?

    let pipController = FloatingPiPController()
    let screenshotWatcher = BackgroundScreenshotWatcher()
    let wifiRelay = WiFiStreamRelayServer()
    let accountService = AccountEloService()
    let draftShare = DraftShare()
    let webDrafts = WebDrafts()
    let archiveStore = DraftArchiveStore()
    private let liveBridgeServer = LiveBridgeServer()

    // Screenshot test & Vision Debug Preview
    @Published var screenshotItem: PhotosPickerItem?
    @Published var screenshotStatus: String?
    @Published var isAnalyzingScreenshot: Bool = false
    @Published var visionDebugImage: UIImage?
    @Published var showingVisionDebug: Bool = false

    // Sheets
    @Published var activeSlotTarget: SlotPickerTarget?
    @Published var showingMapPicker: Bool = false

    private var undoStack: [DraftUndoSnapshot] = []
    private var evalTask: Task<Void, Never>?
    private var captureObserver: NSObjectProtocol?

    private static let settingsDefaultsKey = "slengine.user.settings.v1"

    init() {
        SlesLang.current = settings.language
        captureObserver = NotificationCenter.default.addObserver(
            forName: UIScreen.capturedDidChangeNotification,
            object: nil,
            queue: .main
        ) { [weak self] _ in
            Task { @MainActor in
                let captured = UIScreen.main.isCaptured
                self?.isScreenCaptured = captured
                if !captured {
                    self?.isSlengineBroadcastActive = false
                }
            }
        }
    }

    deinit {
        liveBridgeServer.stop()
        if let obs = captureObserver {
            NotificationCenter.default.removeObserver(obs)
        }
    }

    /// Dynamic ReplayKit Broadcast Upload Extension bundle ID.
    /// Automatically adapts to SideStore / AltStore bundle ID re-signing.
    var broadcastExtensionBundleID: String {
        (Bundle.main.bundleIdentifier ?? "com.slesdrafts.slengine") + ".SlengineBroadcast"
    }

    var currentSnapshot: DraftSnapshot {
        let bluePicks = blueSlots.compactMap { $0 }
        let redPicks = redSlots.compactMap { $0 }
        let bans = banSlots.compactMap { $0 }
        let computedPhase: DraftPhase
        if phase == .ban {
            computedPhase = .ban
        } else if bluePicks.count + redPicks.count >= 6 {
            computedPhase = .finished
        } else {
            computedPhase = .pick
        }

        let blueBans = banSlots.prefix(3).compactMap { $0 }
        let redBans = banSlots.dropFirst(3).compactMap { $0 }
        return DraftSnapshot(
            mapKey: selectedMap.key,
            mapName: selectedMap.name,
            modeKey: selectedMap.modeKey,
            phase: computedPhase,
            firstPick: firstPick,
            bluePicks: bluePicks,
            redPicks: redPicks,
            bans: bans,
            blueBans: blueBans,
            redBans: redBans,
            myBlueSlot: myBlueSlot
        )
    }

    var usedBrawlerKeys: Set<String> {
        var set = Set<String>()
        for k in blueSlots.compactMap({ $0 }) { set.insert(k) }
        for k in redSlots.compactMap({ $0 }) { set.insert(k) }
        for k in banSlots.compactMap({ $0 }) { set.insert(k) }
        return set
    }

    func historyEntry(for brawlerKey: String) -> PickHistoryEntry? {
        let canon = BrawlerCatalog.canonicalKey(brawlerKey)
        return pickHistory.first { BrawlerCatalog.canonicalKey($0.brawlerKey) == canon }
    }

    var blueAccuracy: Int? {
        SlengineAnalytics.teamAccuracy(history: pickHistory, team: .blue)
    }

    var redAccuracy: Int? {
        SlengineAnalytics.teamAccuracy(history: pickHistory, team: .red)
    }

    var ownedP11Keys: Set<String> {
        guard let powers = accountService.activeAccount?.brawlerPowers, !powers.isEmpty else { return [] }
        let own = Set(powers.compactMap { $0.value >= 11 ? BrawlerCatalog.canonicalKey($0.key) : nil })
        // Boosted ranked brawlers count as power 11 for everybody this season (`boost.json`, website Build 838).
        return own.union(BoostCatalog.shared.boostedKeys)
    }

    /// What passes "Only Power 11" and "Must have".
    var readyKeys: Set<String> {
        PickPool.ready(accountService.activeAccount?.gear ?? OwnedGear(), onlyPower11: settings.onlyPower11, needs: settings.needs, boosted: BoostCatalog.shared.boostedKeys)
    }

    /// The settings for the engine: without an account nobody knows what the player owns, so "Must have" rests.
    var engineSettings: SlengineSettings {
        var s = settings
        if accountService.activeAccount?.brawlerPowers.isEmpty ?? true { s.needs = BuildNeeds() }
        return s
    }

    var favoriteBrawlerKeys: Set<String> {
        Set(settings.favoriteBrawlerKeys.map { BrawlerCatalog.canonicalKey($0) })
    }

    func syncConfigToBroadcast() {
        liveBridgeServer.updateSyncedConfig(
            settings: engineSettings,
            comfortKeys: archiveStore.comfortBrawlerKeys,
            p11Keys: readyKeys,
            favoriteKeys: favoriteBrawlerKeys,
            playerName: accountService.activeAccount?.name,
            manualMyBlueSlot: isMyBlueSlotManual ? myBlueSlot : nil,
            relayHD: wifiRelay.qualityProfile == .sharpHD,
            lockedMapKey: isMapLockedManually ? selectedMap.key : nil,
            lockedBluePicks: manualBlueOverrides,
            lockedRedPicks: manualRedOverrides,
            lockedBans: manualBanOverrides
        )
    }

    func ensureLiveBridgeHealthy() {
        liveBridgeServer.ensureRunning()
        refreshPiPOverlayMetadata()
    }

    func refreshPiPOverlayMetadata() {
        let est = accountService.shownEloEstimate
        pipController.activeLobbyPlayers = accountService.lobbyPlayers
        pipController.lastSet = accountService.lastSet
        pipController.refreshEloOverlay(est?.compactSummary, elo: est?.setElo)
        pipController.activeEnglish = settings.english
        pipController.gear = accountService.activeAccount?.gear
        pipController.look = settings.overlay
    }

    private func clearManualOverrides() {
        manualBlueOverrides = [nil, nil, nil]
        manualRedOverrides = [nil, nil, nil]
        manualBanOverrides = [nil, nil, nil, nil, nil, nil]
    }

    func toggleManualMapLock() {
        isMapLockedManually.toggle()
        UIImpactFeedbackGenerator(style: .light).impactOccurred()
        syncConfigToBroadcast()
    }

    func bootstrap() async {
        // Start floating PiP engine & localhost IPC server (127.0.0.1:47821, no App Groups)
        pipController.setupIfNeeded()
        accountService.syncFallbackRank(settings.rankBlue)
        refreshPiPOverlayMetadata()
        wifiRelay.onQualityChange = { [weak self] _ in
            self?.syncConfigToBroadcast()
        }
        syncConfigToBroadcast()
        let relayRef = wifiRelay
        draftShare.allowed = { [weak self] in self?.settings.shareDrafts == true }
        accountService.onResult = { [weak self] in
            self?.draftShare.result($0, won: $1, score: $2)
            self?.webDrafts.result($0, won: $1, score: $2)
        }
        webDrafts.tag = { [weak self] in self?.accountService.activeAccount?.tag }
        webDrafts.send()
        liveBridgeServer.start(
            onPayload: { [weak self] payload in
                Task { @MainActor in
                    self?.handleIncomingLivePayload(payload)
                }
            },
            onRelayFrame: { jpegData in
                relayRef.pushJPEGFrame(jpegData)
            }
        )

        // Request notification permissions cleanly on launch
        let status = await DraftNotificationService.shared.authorizationStatus()
        if status == .notDetermined {
            _ = await DraftNotificationService.shared.requestAuthorization()
        }
        notificationStatus = await DraftNotificationService.shared.authorizationStatus()

        // Load bundled sle-ref.json and refresh remote catalogs + active account ELO in parallel
        ReferenceMatcher.shared.loadBestAvailable()
        referenceCount = ReferenceMatcher.shared.referenceCount

        async let refRefresh: Void = ReferenceMatcher.shared.refreshFromRemoteIfNeeded(force: false)
        async let mapRefresh: Void = SlengineAPIClient.shared.refreshMapCatalog()
        async let mapImgRefresh: Void = MapCatalog.shared.refreshMapImageURLs()
        async let banRefresh: Void = SlengineAPIClient.shared.loadBanPlansIfNeeded()
        async let accRefresh: Void = accountService.refreshActiveAccountIfNeeded()
        async let boostRefresh: Void = BoostCatalog.shared.refresh()
        _ = await (refRefresh, mapRefresh, mapImgRefresh, banRefresh, accRefresh, boostRefresh)
        syncConfigToBroadcast()
        refreshPiPOverlayMetadata()

        availableMaps = MapCatalog.shared.maps
        referenceCount = ReferenceMatcher.shared.referenceCount
        BrawlerPortraitCache.shared.prefetchAllMaps()
        BrawlerPortraitCache.shared.prefetchAllBrawlers()

        // Trigger initial evaluation for default map
        triggerEvaluation()
    }

    private func handleIncomingLivePayload(_ payload: LiveBridgePayload) {
        isSlengineBroadcastActive = payload.isBroadcastActive
        liveBridgeStatus = payload.statusText
        // Keep the main app's localhost IPC socket awake in the background for the entire live broadcast!
        if payload.isBroadcastActive {
            BackgroundKeepAlive.shared.start(reason: "broadcast")
        } else {
            BackgroundKeepAlive.shared.stop(reason: "broadcast")
        }
        // Keep live ELO stakes in sync BEFORE rendering the PiP frame!
        pipController.lastSet = accountService.lastSet
        if let est = accountService.shownEloEstimate {
            pipController.activeEloSummaryText = est.compactSummary
            pipController.activeElo = est.setElo
        }
        pipController.activeEnglish = settings.english
        let accepted = pipController.update(payload: payload)

        // Always show live vision diagnostics even while map is still locking
        if let diag = payload.diagnosticText, !diag.isEmpty {
            liveDiagnosticText = diag
        }

        // Sync main app board when live broadcast detects a real draft.
        // The overlay decides (LiveDraftHold) whether this payload may replace the shown draft,
        // so the app board keeps the last real draft after the match exactly like the overlay.
        guard accepted, payload.isDraftScreen else { return }
        guard let mapKey = payload.mapKey, !mapKey.isEmpty else {
            // Even while map OCR is still locking, reflect already-detected picks, bans & hovers immediately!
            if !payload.bluePicks.isEmpty || !payload.redPicks.isEmpty || !payload.bans.isEmpty {
                var newBlue: [String?] = [nil, nil, nil]
                for (i, k) in payload.bluePicks.prefix(3).enumerated() { newBlue[i] = k }
                blueSlots = newBlue
                var newRed: [String?] = [nil, nil, nil]
                for (i, k) in payload.redPicks.prefix(3).enumerated() { newRed[i] = k }
                redSlots = newRed
                var newBans: [String?] = [nil, nil, nil, nil, nil, nil]
                let bBans = payload.blueBans.isEmpty ? Array(payload.bans.prefix(3)) : payload.blueBans
                let rBans = payload.redBans.isEmpty ? (payload.bans.count > 3 ? Array(payload.bans.dropFirst(3).prefix(3)) : []) : payload.redBans
                for (i, k) in bBans.prefix(3).enumerated() { newBans[i] = k }
                for (i, k) in rBans.prefix(3).enumerated() { newBans[3 + i] = k }
                banSlots = newBans
                hoveringBlueKey = payload.hoveringBlue
                hoveringRedKey = payload.hoveringRed
            }
            return
        }

        if let map = MapCatalog.shared.map(forKey: mapKey) {
            let newPicks = payload.bluePicks.count + payload.redPicks.count
            let isNewMap = (lastLiveMapKey != mapKey)
            let isFreshDraft = (lastLivePickCount > 0 && newPicks == 0)
            if isNewMap || isFreshDraft {
                isMapLockedManually = false
                if !isMyBlueSlotManual {
                    myBlueSlot = nil
                }
                clearManualOverrides()
                pickHistory = []
                lastLiveSyncedEvalSignature = ""
                accountService.stopPolling()
                draftShare.newDraft()
                webDrafts.newDraft()
                polledPickCount = 0
                accountService.markDraftStarted()
                syncConfigToBroadcast()
                triggerNewDraftAnimation(mapName: map.name)
            }
            lastLiveMapKey = mapKey
            lastLivePickCount = newPicks
            selectedMap = map
            isMapAutoRecognized = payload.mapRecognized
        }
        firstPick = (payload.firstPick == "rot") ? .red : .blue
        phase = DraftPhase(rawValue: payload.phase) ?? .pick
        if !isMyBlueSlotManual, payload.myBlueSlot != nil || payload.phase == "finished" {
            myBlueSlot = payload.myBlueSlot
        }

        var newBlue: [String?] = [nil, nil, nil]
        for (i, k) in payload.bluePicks.prefix(3).enumerated() { newBlue[i] = k }
        blueSlots = newBlue

        var newRed: [String?] = [nil, nil, nil]
        for (i, k) in payload.redPicks.prefix(3).enumerated() { newRed[i] = k }
        redSlots = newRed

        var newBans: [String?] = [nil, nil, nil, nil, nil, nil]
        let bBans = payload.blueBans.isEmpty ? Array(payload.bans.prefix(3)) : payload.blueBans
        let rBans = payload.redBans.isEmpty ? (payload.bans.count > 3 ? Array(payload.bans.dropFirst(3).prefix(3)) : []) : payload.redBans
        for (i, k) in bBans.prefix(3).enumerated() { newBans[i] = k }
        for (i, k) in rBans.prefix(3).enumerated() { newBans[3 + i] = k }
        banSlots = newBans
        hoveringBlueKey = payload.hoveringBlue
        hoveringRedKey = payload.hoveringRed
        hoverBlueGrade = payload.hoverBlueGrade
        hoverBlueDeltaText = payload.hoverBlueDeltaText
        hoverRedGrade = payload.hoverRedGrade
        hoverRedDeltaText = payload.hoverRedDeltaText
        if let diag = payload.diagnosticText, !diag.isEmpty {
            liveDiagnosticText = diag
        }

        if let topName = payload.topPickName, !topName.isEmpty,
           (payload.topPickIsBan || payload.activeTeam == "blau") {
            VoiceCalloutService.shared.announceTopPick(
                name: topName,
                winPercent: payload.topPickWinPercent,
                isBan: payload.topPickIsBan,
                enabled: settings.voiceCallouts,
                english: settings.english
            )
        }
        if let dangerName = payload.dangerCounterName, !dangerName.isEmpty {
            VoiceCalloutService.shared.announceDanger(
                counterName: dangerName,
                enabled: settings.voiceCallouts,
                english: settings.english
            )
        }

        // Sync graded history badges from live broadcast BEFORE archiving or post-game polling
        if !payload.pickGrades.isEmpty {
            var synced: [PickHistoryEntry] = []
            for key in payload.bluePicks {
                let canon = BrawlerCatalog.canonicalKey(key)
                if let grade = payload.pickGrades[canon] {
                    synced.append(
                        PickHistoryEntry(
                            brawlerKey: canon,
                            team: .blue,
                            rank: payload.pickRanks[canon] ?? 0,
                            loss: payload.pickLosses?[canon] ?? estimatedLoss(for: grade),
                            gap: 0,
                            deltaFromBefore: payload.pickDeltas[canon] ?? 0,
                            blueChanceAfter: payload.blueWinChance,
                            bestAlternativeKey: payload.pickBetterKeys[canon],
                            grade: grade
                        )
                    )
                }
            }
            for key in payload.redPicks {
                let canon = BrawlerCatalog.canonicalKey(key)
                if let grade = payload.pickGrades[canon] {
                    synced.append(
                        PickHistoryEntry(
                            brawlerKey: canon,
                            team: .red,
                            rank: payload.pickRanks[canon] ?? 0,
                            loss: payload.pickLosses?[canon] ?? estimatedLoss(for: grade),
                            gap: 0,
                            deltaFromBefore: payload.pickDeltas[canon] ?? 0,
                            blueChanceAfter: payload.blueWinChance,
                            bestAlternativeKey: payload.pickBetterKeys[canon],
                            grade: grade
                        )
                    )
                }
            }
            pickHistory = Self.withCurve(synced, now: payload.blueWinChance, draft: currentSnapshot)
        } else if payload.bluePicks.isEmpty && payload.redPicks.isEmpty && payload.phase != "finished" {
            pickHistory = []
        }

        if let order = payload.order {
            var draft = currentSnapshot
            draft.order = order
            draftShare.finished(draft, rank: accountService.activeAccount?.rankedRank)
            webDrafts.finished(draft, rank: accountService.activeAccount?.rankedRank)
        }

        // Sync main app evaluation immediately from live broadcast so the main app board,
        // #1 Pick Hero card, Win-Chance Bar, and Draft Archive never go stale during Live Broadcast!
        if !payload.isEvaluating, let liveEval = payload.toEvaluation() {
            let liveSig = currentSnapshot.changeSignature
            let preserveRich = (self.evaluation?.mapKey == liveEval.mapKey && liveSig == lastLiveSyncedEvalSignature)
            if !preserveRich {
                self.evaluation = liveEval
                self.isEvaluating = false
                self.errorMessage = nil
                lastLiveSyncedEvalSignature = liveSig
                refreshPiPOverlayMetadata()
                // Enrich Matchup Matrix + Advantage Breakdown in the background (uses 5-min LRU cache)
                let snapForEnrich = currentSnapshot
                if snapForEnrich.phase != .ban {
                    let activeSettings = engineSettings
                    let p11Set = readyKeys
                    let favSet = favoriteBrawlerKeys
                    Task { [weak self] in
                        if let full = try? await SlengineAPIClient.shared.evaluate(
                            draft: snapForEnrich,
                            settings: activeSettings,
                            p11Keys: p11Set,
                            favoriteKeys: favSet
                        ) {
                            guard let self, self.currentSnapshot.changeSignature == snapForEnrich.changeSignature else { return }
                            self.evaluation = full
                        }
                    }
                }
            }

            // Persist finished live-broadcast drafts into Draft-Verlauf BEFORE post-match ELO polling
            // so `attachMatchResult(...)` actually finds and updates the saved live game!
            if payload.phase == "finished" {
                archiveStore.recordCompletedDraft(
                    snapshot: currentSnapshot,
                    evaluation: liveEval,
                    history: pickHistory,
                    eloSummary: accountService.eloEstimate?.compactSummary
                )
            }
        }

        // Auto-start post-game ELO polling as soon as >= 4 picks are locked (or draft finished) with a connected account
        // so Battlelog lobby ELO is caught immediately after Game 1 even if 1 late pick was missed!
        let liveTotalPicks = payload.bluePicks.count + payload.redPicks.count
        // The search started with 4 picks looks for 4 brawlers only: start again once the draft is complete.
        if payload.phase == "finished" && liveTotalPicks == 6 && polledPickCount < 6 && accountService.isPollingMatch {
            accountService.stopPolling()
        }
        if (payload.phase == "finished" || liveTotalPicks >= 4) && accountService.activeAccount != nil && !accountService.isPollingMatch {
            polledPickCount = liveTotalPicks
            let finishedMapKey = currentSnapshot.mapKey
            accountService.startPostMatchPolling(draft: currentSnapshot) { [weak self] in
                guard let self else { return }
                self.refreshPiPOverlayMetadata()
                if self.accountService.lastFinishedStand != nil || self.accountService.lastFinishedEloDelta != nil {
                    self.archiveStore.attachMatchResult(
                        mapKey: finishedMapKey,
                        stand: self.accountService.lastFinishedStand,
                        eloDelta: self.accountService.lastFinishedEloDelta
                    )
                }
            }
        }
    }

    private func estimatedLoss(for grade: PickGrade) -> Double {
        switch grade {
        case .brill, .best: return 0.0
        case .gut: return 0.009
        case .komf, .ok: return 0.025
        case .ung: return 0.055
        case .fehl: return 0.105
        case .patz: return 0.18
        }
    }

    func requestNotificationPermission() {
        Task {
            _ = await DraftNotificationService.shared.requestAuthorization()
            notificationStatus = await DraftNotificationService.shared.authorizationStatus()
        }
    }

    func setLanguage(_ code: String) {
        settings.setLanguage(code)
        saveSettings()
        refreshPiPOverlayMetadata()
        syncConfigToBroadcast()
        triggerEvaluation()
    }

    func toggleOnlyPower11() {
        settings.onlyPower11.toggle()
        saveSettings()
        syncConfigToBroadcast()
        UIImpactFeedbackGenerator(style: .light).impactOccurred()
        triggerEvaluation()
    }

    func setNeeds(_ edit: (inout BuildNeeds) -> Void) {
        edit(&settings.needs)
        saveSettings()
        syncConfigToBroadcast()
        UIImpactFeedbackGenerator(style: .light).impactOccurred()
        triggerEvaluation()
    }

    func toggleOnlyFavorites() {
        settings.onlyFavorites.toggle()
        saveSettings()
        syncConfigToBroadcast()
        UIImpactFeedbackGenerator(style: .light).impactOccurred()
        triggerEvaluation()
    }

    func toggleManualMyBlueSlot(_ slot: Int) {
        if isMyBlueSlotManual && myBlueSlot == slot {
            isMyBlueSlotManual = false
            myBlueSlot = nil
        } else {
            isMyBlueSlotManual = true
            myBlueSlot = slot
        }
        syncConfigToBroadcast()
        UIImpactFeedbackGenerator(style: .light).impactOccurred()
        triggerEvaluation()
    }

    func applySettings() {
        saveSettings()
        accountService.syncFallbackRank(settings.rankBlue)
        refreshPiPOverlayMetadata()
        syncConfigToBroadcast()
        triggerEvaluation()
    }

    /// Only the look of the window: nothing has to be calculated again.
    func applyOverlay() {
        saveSettings()
        refreshPiPOverlayMetadata()
    }

    func toggleComfortBrawler(_ key: String) {
        archiveStore.toggleComfort(key)
        syncConfigToBroadcast()
        UIImpactFeedbackGenerator(style: .light).impactOccurred()
    }

    func refreshVisionCatalogs() {
        Task {
            await ReferenceMatcher.shared.refreshFromRemoteIfNeeded(force: true)
            await SlengineAPIClient.shared.refreshMapCatalog()
            await SlengineAPIClient.shared.loadBanPlansIfNeeded()
            availableMaps = MapCatalog.shared.maps
            referenceCount = ReferenceMatcher.shared.referenceCount
        }
    }

    func loadArchivedDraft(_ record: SavedDraftRecord) {
        if let map = MapCatalog.shared.map(forKey: record.mapKey) {
            selectedMap = map
        }
        firstPick = record.firstPick
        phase = .pick
        var newBlue: [String?] = [nil, nil, nil]
        for (i, k) in record.bluePicks.prefix(3).enumerated() { newBlue[i] = k }
        blueSlots = newBlue
        var newRed: [String?] = [nil, nil, nil]
        for (i, k) in record.redPicks.prefix(3).enumerated() { newRed[i] = k }
        redSlots = newRed
        var newBans: [String?] = [nil, nil, nil, nil, nil, nil]
        for (i, k) in record.bans.prefix(6).enumerated() { newBans[i] = k }
        banSlots = newBans
        pickHistory = record.pickHistory
        triggerEvaluation()
    }

    private func saveSettings() {
        if let data = try? JSONEncoder().encode(settings) {
            UserDefaults.standard.set(data, forKey: Self.settingsDefaultsKey)
        }
    }

    private static func loadSavedSettings() -> SlengineSettings {
        if let data = UserDefaults.standard.data(forKey: settingsDefaultsKey),
           let decoded = try? JSONDecoder().decode(SlengineSettings.self, from: data) {
            return decoded
        }
        return SlengineSettings()
    }

    private func pushUndoSnapshot() {
        undoStack.append(
            DraftUndoSnapshot(
                phase: phase,
                firstPick: firstPick,
                blueSlots: blueSlots,
                redSlots: redSlots,
                banSlots: banSlots,
                pickHistory: pickHistory
            )
        )
        if undoStack.count > 20 {
            undoStack.removeFirst()
        }
        canUndo = !undoStack.isEmpty
    }

    func undoLastAction() {
        guard let last = undoStack.popLast() else { return }
        UIImpactFeedbackGenerator(style: .light).impactOccurred()
        phase = last.phase
        firstPick = last.firstPick
        blueSlots = last.blueSlots
        redSlots = last.redSlots
        banSlots = last.banSlots
        pickHistory = last.pickHistory
        canUndo = !undoStack.isEmpty
        triggerEvaluation()
    }

    func selectMap(_ map: DraftMapInfo) {
        selectedMap = map
        isMapAutoRecognized = false
        if isSlengineBroadcastActive {
            isMapLockedManually = true
        }
        showingMapPicker = false
        pickHistory = []
        undoStack = []
        canUndo = false
        syncConfigToBroadcast()
        triggerEvaluation()
    }

    func setFirstPick(_ team: TeamColor) {
        pushUndoSnapshot()
        firstPick = team
        pickHistory = []
        triggerEvaluation()
    }

    func setPhase(_ newPhase: DraftPhase) {
        pushUndoSnapshot()
        phase = newPhase
        triggerEvaluation()
    }

    /// - Parameter bans: start with the bans (by hand) instead of the picks.
    func resetDraft(bans: Bool = false) {
        UIImpactFeedbackGenerator(style: .medium).impactOccurred()
        pushUndoSnapshot()
        isMapLockedManually = false
        clearManualOverrides()
        lastLiveSyncedEvalSignature = ""
        pipController.clearStickyEndscreen()
        blueSlots = [nil, nil, nil]
        redSlots = [nil, nil, nil]
        banSlots = [nil, nil, nil, nil, nil, nil]
        hoveringBlueKey = nil
        hoveringRedKey = nil
        pickHistory = []
        phase = bans ? .ban : .pick
        screenshotStatus = nil
        visionDebugImage = nil
        syncConfigToBroadcast()
        triggerEvaluation()
    }

    func assignBrawler(_ key: String?, to target: SlotPickerTarget) {
        pushUndoSnapshot()

        switch target {
        case .bluePick(let i):
            guard i >= 0 && i < 3 else { return }
            let old = blueSlots[i]
            blueSlots[i] = key
            if isSlengineBroadcastActive {
                manualBlueOverrides[i] = key
            }
            if key != nil && phase == .ban { phase = .pick }
            if old != nil { pickHistory = [] }
        case .redPick(let i):
            guard i >= 0 && i < 3 else { return }
            let old = redSlots[i]
            redSlots[i] = key
            if isSlengineBroadcastActive {
                manualRedOverrides[i] = key
            }
            if key != nil && phase == .ban { phase = .pick }
            if old != nil { pickHistory = [] }
        case .ban(let i):
            guard i >= 0 && i < 6 else { return }
            banSlots[i] = key
            if isSlengineBroadcastActive {
                manualBanOverrides[i] = key
            } else if phase == .ban && !banSlots.contains(nil) {
                phase = .pick
            }
        }
        activeSlotTarget = nil
        if isSlengineBroadcastActive {
            syncConfigToBroadcast()
        }
        triggerEvaluation()
    }

    func applyRecommendedPick(_ key: String) {
        let before = currentSnapshot
        if before.phase == .ban {
            if let emptyIdx = banSlots.firstIndex(where: { $0 == nil }) {
                pushUndoSnapshot()
                banSlots[emptyIdx] = key
                if !banSlots.contains(nil) { phase = .pick }
                triggerEvaluation()
            }
            return
        }
        guard let turn = before.currentTurnTeam else { return }
        UIImpactFeedbackGenerator(style: .light).impactOccurred()
        if turn == .blue {
            if let idx = blueSlots.firstIndex(where: { $0 == nil }) {
                pushUndoSnapshot()
                blueSlots[idx] = key
                triggerEvaluation()
            }
        } else {
            if let idx = redSlots.firstIndex(where: { $0 == nil }) {
                pushUndoSnapshot()
                redSlots[idx] = key
                triggerEvaluation()
            }
        }
    }

    /// 1-tap apply both brawlers on double-pick turns (Picks 2+3 or Picks 4+5).
    func applyRecommendedPair(_ firstKey: String, partnerKey: String) {
        let before = currentSnapshot
        guard before.phase == .pick, let turn = before.currentTurnTeam else {
            applyRecommendedPick(firstKey)
            return
        }
        pushUndoSnapshot()
        if turn == .blue {
            if let idx1 = blueSlots.firstIndex(where: { $0 == nil }) {
                blueSlots[idx1] = firstKey
            }
            if let idx2 = blueSlots.firstIndex(where: { $0 == nil }) {
                blueSlots[idx2] = partnerKey
            }
        } else {
            if let idx1 = redSlots.firstIndex(where: { $0 == nil }) {
                redSlots[idx1] = firstKey
            }
            if let idx2 = redSlots.firstIndex(where: { $0 == nil }) {
                redSlots[idx2] = partnerKey
            }
        }
        triggerEvaluation()
    }

    func triggerEvaluation(attempt: Int = 0) {
        evalTask?.cancel()
        let snapshot = currentSnapshot
        let activeSettings = engineSettings
        isEvaluating = true
        errorMessage = nil

        evalTask = Task { [weak self] in
            await self?.performEvaluation(
                snapshot: snapshot,
                activeSettings: activeSettings,
                attempt: attempt
            )
        }
    }

    private func performEvaluation(
        snapshot: DraftSnapshot,
        activeSettings: SlengineSettings,
        attempt: Int
    ) async {
        let comfortSet = archiveStore.comfortBrawlerKeys
        let p11Set = readyKeys
        let favSet = favoriteBrawlerKeys
        do {
            async let evalFuture = SlengineAPIClient.shared.evaluate(
                draft: snapshot,
                settings: activeSettings,
                p11Keys: p11Set,
                favoriteKeys: favSet
            )
            let result = try await evalFuture
            guard !Task.isCancelled else { return }
            evaluation = result
            isEvaluating = false
            await gradeMissingPicks(in: snapshot, settings: activeSettings, comfortKeys: comfortSet)
            guard !Task.isCancelled else { return }
            if snapshot.phase == .finished {
                archiveStore.recordCompletedDraft(
                    snapshot: snapshot,
                    evaluation: result,
                    history: pickHistory,
                    eloSummary: accountService.eloEstimate?.compactSummary
                )
            }
            if !isSlengineBroadcastActive {
                let est = accountService.shownEloEstimate
                let livePayload = LiveBridgePayload.from(
                    draft: snapshot,
                    evaluation: result,
                    history: pickHistory,
                    mapRecognized: isMapAutoRecognized,
                    isBroadcastActive: isDiscordModeEnabled,
                    english: activeSettings.english,
                    eloSummaryText: est?.compactSummary,
                    eloStakes: est?.values,
                    onlyP11Active: activeSettings.onlyPower11 && !p11Set.isEmpty,
                    onlyFavoritesActive: activeSettings.onlyFavorites && !favSet.isEmpty,
                    mustHaveActive: activeSettings.needs.any,
                    p11Keys: p11Set,
                    diagnosticText: liveDiagnosticText
                )
                pipController.update(payload: livePayload)
            }
            if snapshot.phase == .finished && accountService.activeAccount != nil && !accountService.isPollingMatch {
                accountService.startPostMatchPolling(draft: snapshot) { [weak self] in
                    self?.refreshPiPOverlayMetadata()
                }
            }
        } catch {
            guard !Task.isCancelled else { return }
            isEvaluating = false
            errorMessage = error.localizedDescription
            // Nothing asks again on its own here, so the message would stay until the next tap.
            guard error is URLError, attempt < 20 else { return }
            try? await Task.sleep(nanoseconds: 8_000_000_000)
            guard !Task.isCancelled, currentSnapshot.changeSignature == snapshot.changeSignature else { return }
            triggerEvaluation(attempt: attempt + 1)
        }
    }

    /// Grades every pick that has no grade yet: both of a double pick, screenshots and swapped picks too.
    private func gradeMissingPicks(in draft: DraftSnapshot, settings: SlengineSettings, comfortKeys: Set<String>) async {
        let inDraft = Set((draft.bluePicks + draft.redPicks).map { BrawlerCatalog.canonicalKey($0) })
        pickHistory.removeAll { !inDraft.contains(BrawlerCatalog.canonicalKey($0.brawlerKey)) }
        guard !isSlengineBroadcastActive else { return }
        let open = draft.bluePicks.map { ($0, TeamColor.blue) } + draft.redPicks.map { ($0, TeamColor.red) }
        let entries = await withTaskGroup(of: PickHistoryEntry?.self) { group in
            for (key, team) in open where historyEntry(for: key) == nil {
                guard let around = draft.stateAround(pick: key, team: team) else { continue }
                group.addTask {
                    await SlengineAPIClient.shared.gradePick(
                        pickedKey: key, team: team, beforeDraft: around.before, afterDraft: around.after,
                        settings: settings, comfortKeys: comfortKeys
                    )
                }
            }
            var out: [PickHistoryEntry] = []
            for await e in group { if let e { out.append(e) } }
            return out
        }
        guard !Task.isCancelled else { return }
        pickHistory = Self.inPickOrder(pickHistory + entries, draft: draft)
    }

    /// The history in the order in which the brawlers were picked.
    var orderedHistory: [PickHistoryEntry] { Self.inPickOrder(pickHistory, draft: currentSnapshot) }

    private static func inPickOrder(_ entries: [PickHistoryEntry], draft: DraftSnapshot) -> [PickHistoryEntry] {
        func place(_ e: PickHistoryEntry) -> Int {
            let keys = (e.team == .blue ? draft.bluePicks : draft.redPicks).map { BrawlerCatalog.canonicalKey($0) }
            let numbers = draft.pickOrder.indices.filter { draft.pickOrder[$0] == e.team }
            guard let i = keys.firstIndex(of: BrawlerCatalog.canonicalKey(e.brawlerKey)), i < numbers.count else { return 9 }
            return numbers[i]
        }
        return entries.sorted { place($0) < place($1) }
    }

    /// The live extension sends only the change per pick, so the curve is counted back from the chance now.
    private static func withCurve(_ entries: [PickHistoryEntry], now: Double, draft: DraftSnapshot) -> [PickHistoryEntry] {
        var out = inPickOrder(entries, draft: draft)
        var chance = now
        for i in out.indices.reversed() {
            out[i].blueChanceAfter = min(0.99, max(0.01, chance))
            chance -= out[i].team == .blue ? out[i].deltaFromBefore : -out[i].deltaFromBefore
        }
        return out
    }

    // MARK: - Discord-Stream Compatibility Modes (iPad Auto-Screenshot Watcher & PC Wi-Fi Relay)

    func triggerNewDraftAnimation(mapName: String) {
        UINotificationFeedbackGenerator().notificationOccurred(.success)
        VoiceCalloutService.shared.announceNewDraft(mapName: mapName, enabled: settings.voiceCallouts, english: settings.english)
        accountService.markDraftStarted()
        refreshPiPOverlayMetadata()
        newDraftMapName = mapName
        draftAnimationID += 1
        withAnimation(.spring(response: 0.36, dampingFraction: 0.78)) {
            isNewDraftBannerVisible = true
        }
        newDraftBannerWorkItem?.cancel()
        let work = DispatchWorkItem { [weak self] in
            withAnimation(.easeOut(duration: 0.3)) {
                self?.isNewDraftBannerVisible = false
            }
        }
        newDraftBannerWorkItem = work
        DispatchQueue.main.asyncAfter(deadline: .now() + 2.6, execute: work)
    }

    func setDiscordMode(_ enabled: Bool) {
        isDiscordModeEnabled = enabled
        if enabled {
            pipController.setupIfNeeded()
            liveBridgeStatus = settings.english
                ? L("iPad Discord Mode active · Take 1 screenshot per pick in Brawl Stars")
                : "iPad Discord-Modus aktiv · Mach im Draft 1 Screenshot pro Zug"
            screenshotWatcher.start { [weak self] cgImage in
                self?.handleAutoDetectedScreenshot(cgImage)
            }
        } else {
            screenshotWatcher.stop()
            if !isSlengineBroadcastActive {
                liveBridgeStatus = nil
            }
        }
    }

    func setWiFiRelay(_ enabled: Bool) {
        isWiFiRelayEnabled = enabled
        liveBridgeServer.isRelayEnabled = enabled
        if enabled {
            wifiRelay.start()
        } else {
            wifiRelay.stop()
        }
    }

    private func handleAutoDetectedScreenshot(_ cgImage: CGImage) {
        Task {
            let outcome = await Task.detached(priority: .userInitiated) { () -> (DraftSnapshot?, FrameAnalysisResult, MapRecognitionResult?) in
                let extractor = PixelBufferExtractor()
                guard let extracted = extractor.extractRGBA(from: cgImage, maxWidth: 1200) else {
                    return (nil, FrameAnalysisResult(gameRect: nil, isDraftScreen: false, isBanPhase: false, isPickPhase: false, picks: [], bans: [], detectedFirstPick: nil, detectedTurnTeam: nil, modeColorHint: nil, mapHeaderNormalizedRect: nil), nil)
                }
                let analyzer = DraftFrameAnalyzer(matcher: .shared)
                let analysis = analyzer.analyze(frame: extracted.buffer, forceRescanRect: true)

                var mapRes = analysis.namedMapResult
                if mapRes == nil, let mapRect = analysis.mapHeaderNormalizedRect,
                   let crop = extractor.cropMapHeader(from: extracted.fullImage, normalizedTopLeftRect: mapRect) {
                    let ocr = MapOCRRecognizer()
                    mapRes = ocr.recognizeMap(in: crop, modeColorHint: analysis.modeColorHint)
                }
                if mapRes == nil,
                   !analysis.mapTextVectors.isEmpty,
                   let vecMatch = ReferenceMatcher.shared.matchMap(
                       featureVectors: analysis.mapTextVectors,
                       modeColorHint: analysis.modeColorHint
                   ),
                   let matchedMap = MapCatalog.shared.map(forKey: vecMatch.key) {
                    mapRes = MapRecognitionResult(map: matchedMap, confidence: Double(vecMatch.score), recognizedText: matchedMap.name)
                }

                let tracker = DraftStateTracker()
                let snap = tracker.update(analysis: analysis, mapResult: mapRes, immediate: true)
                return (snap, analysis, mapRes)
            }.value

            let (_, analysis, mapRes) = outcome
            guard analysis.isDraftScreen else {
                liveBridgeStatus = settings.english
                    ? L("Discord Mode: Screenshot was not a Brawl Stars draft")
                    : "Discord-Modus: Screenshot war kein Brawl-Stars-Draft"
                return
            }

            let beforeDraft = currentSnapshot
            if let map = mapRes?.map {
                let changedMap = (map.key != selectedMap.key)
                if changedMap {
                    pickHistory = []
                }
                selectedMap = map
                isMapAutoRecognized = true
                if changedMap || (beforeDraft.totalPicks > 0 && analysis.isBanPhase) {
                    triggerNewDraftAnimation(mapName: map.name)
                }
            }
            if let fp = analysis.detectedFirstPick {
                firstPick = fp
            }

            if analysis.isBanPhase {
                phase = .ban
                blueSlots = [nil, nil, nil]
                redSlots = [nil, nil, nil]
                pickHistory = []
            } else {
                phase = .pick
                blueSlots = (0..<3).map { idx in
                    guard idx < analysis.picks.count else { return nil }
                    let p = analysis.picks[idx]
                    return !p.isEmpty ? p.matchedKey : nil
                }
                redSlots = (3..<6).map { idx in
                    guard idx < analysis.picks.count else { return nil }
                    let p = analysis.picks[idx]
                    return !p.isEmpty ? p.matchedKey : nil
                }
            }

            banSlots = (0..<6).map { idx in
                guard idx < analysis.bans.count else { return nil }
                let b = analysis.bans[idx]
                return (!b.isEmpty && b.isLocked) ? b.matchedKey : nil
            }

            let afterDraft = currentSnapshot
            if afterDraft.totalPicks < beforeDraft.totalPicks {
                pickHistory = []
            }

            liveBridgeStatus = "Discord-Modus · \(selectedMap.name) (\(afterDraft.totalPicks)/6 Picks)"
            pipController.update(payload: .pendingEvaluation(from: afterDraft))
            triggerEvaluation()
        }
    }

    // MARK: - Optional Screenshot Test via PhotosPicker

    func analyzeSelectedScreenshot(_ item: PhotosPickerItem?) {
        guard let item else { return }
        isAnalyzingScreenshot = true
        screenshotStatus = settings.english ? L("Analyzing screenshot …") : "Analysiere Screenshot …"

        Task {
            defer {
                isAnalyzingScreenshot = false
                screenshotItem = nil
            }
            do {
                guard let data = try await item.loadTransferable(type: Data.self),
                      let uiImage = UIImage(data: data),
                      let cgImage = normalizeOrientationCGImage(uiImage) else {
                    screenshotStatus = settings.english ? L("The picture could not be loaded.") : "Bild konnte nicht geladen werden."
                    return
                }

                // Run exact same vision pipeline as Broadcast Extension on a background task
                let outcome = await Task.detached(priority: .userInitiated) { () -> (DraftSnapshot?, FrameAnalysisResult, MapRecognitionResult?) in
                    let extractor = PixelBufferExtractor()
                    guard let extracted = extractor.extractRGBA(from: cgImage, maxWidth: 1200) else {
                        return (nil, FrameAnalysisResult(gameRect: nil, isDraftScreen: false, isBanPhase: false, isPickPhase: false, picks: [], bans: [], detectedFirstPick: nil, detectedTurnTeam: nil, modeColorHint: nil, mapHeaderNormalizedRect: nil), nil)
                    }
                    let analyzer = DraftFrameAnalyzer(matcher: .shared)
                    let analysis = analyzer.analyze(frame: extracted.buffer, forceRescanRect: true)

                    var mapRes = analysis.namedMapResult
                    if mapRes == nil, let mapRect = analysis.mapHeaderNormalizedRect,
                       let crop = extractor.cropMapHeader(from: extracted.fullImage, normalizedTopLeftRect: mapRect) {
                        let ocr = MapOCRRecognizer()
                        mapRes = ocr.recognizeMap(in: crop, modeColorHint: analysis.modeColorHint)
                    }
                    if mapRes == nil,
                       !analysis.mapTextVectors.isEmpty,
                       let vecMatch = ReferenceMatcher.shared.matchMap(
                           featureVectors: analysis.mapTextVectors,
                           modeColorHint: analysis.modeColorHint
                       ),
                       let matchedMap = MapCatalog.shared.map(forKey: vecMatch.key) {
                        mapRes = MapRecognitionResult(map: matchedMap, confidence: Double(vecMatch.score), recognizedText: matchedMap.name)
                    }

                    let tracker = DraftStateTracker()
                    let snap = tracker.update(analysis: analysis, mapResult: mapRes, immediate: true)
                    return (snap, analysis, mapRes)
                }.value

                let (_, analysis, mapRes) = outcome
                visionDebugImage = VisionDebugRenderer.render(source: cgImage, analysis: analysis, mapResult: mapRes)

                guard analysis.isDraftScreen else {
                    screenshotStatus = settings.english ? L("No Brawl Stars draft found in the screenshot.") : "Kein Brawl-Stars-Draft im Screenshot erkannt."
                    return
                }

                pushUndoSnapshot()
                pickHistory = []

                if let map = mapRes?.map {
                    selectedMap = map
                    isMapAutoRecognized = true
                } else {
                    isMapAutoRecognized = false
                }
                if let fp = analysis.detectedFirstPick {
                    firstPick = fp
                }

                if analysis.isBanPhase {
                    phase = .ban
                    blueSlots = [nil, nil, nil]
                    redSlots = [nil, nil, nil]
                } else {
                    phase = .pick
                    blueSlots = (0..<3).map { idx in
                        guard idx < analysis.picks.count else { return nil }
                        let p = analysis.picks[idx]
                        return !p.isEmpty ? p.matchedKey : nil
                    }
                    redSlots = (3..<6).map { idx in
                        guard idx < analysis.picks.count else { return nil }
                        let p = analysis.picks[idx]
                        return !p.isEmpty ? p.matchedKey : nil
                    }
                }

                banSlots = (0..<6).map { idx in
                    guard idx < analysis.bans.count else { return nil }
                    let b = analysis.bans[idx]
                    return (!b.isEmpty && b.isLocked) ? b.matchedKey : nil
                }

                let picksFound = blueSlots.compactMap({ $0 }).count + redSlots.compactMap({ $0 }).count
                let bansFound = banSlots.compactMap({ $0 }).count
                let mapLabel = mapRes?.map.name ?? (settings.english ? L("Map not found, please choose") : "Map nicht erkannt, bitte wählen")
                screenshotStatus = "\(mapLabel) · \(picksFound) Picks · \(bansFound) Bans"

                triggerEvaluation()
            } catch {
                screenshotStatus = "Screenshot-Fehler: \(error.localizedDescription)"
            }
        }
    }

    /// Ensures rotated UIImages from Photos library are rendered upright into a CGImage.
    private func normalizeOrientationCGImage(_ image: UIImage) -> CGImage? {
        if image.imageOrientation == .up, let cg = image.cgImage {
            return cg
        }
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1.0
        let renderer = UIGraphicsImageRenderer(size: image.size, format: format)
        let rendered = renderer.image { _ in
            image.draw(in: CGRect(origin: .zero, size: image.size))
        }
        return rendered.cgImage
    }
}
