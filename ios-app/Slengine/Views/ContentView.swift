import PhotosUI
import SwiftUI

struct ContentView: View {
    @EnvironmentObject private var viewModel: SlengineViewModel
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass

    private var english: Bool { viewModel.settings.english }

    var body: some View {
        ZStack {
            SlesdraftsTheme.background.ignoresSafeArea()

            VStack(spacing: 0) {
                topBar

                // Official Slesdrafts "NEUER DRAFT" animated banner (`.pz.z-n`, 2.6 s)
                if viewModel.isNewDraftBannerVisible {
                    HStack(spacing: 8) {
                        OfficialModeIconView(modeKey: viewModel.selectedMap.modeKey, size: 18)
                        Text(english
                             ? "NEW DRAFT DETECTED · \(viewModel.newDraftMapName)"
                             : "NEUER DRAFT ERKANNT · \(viewModel.newDraftMapName)")
                            .font(.system(size: 12, weight: .black))
                            .tracking(0.6)
                            .foregroundStyle(SlesdraftsTheme.green)
                        Spacer()
                        Text("LIVE")
                            .font(.system(size: 10, weight: .black))
                            .foregroundStyle(Color.black)
                            .padding(.horizontal, 7)
                            .padding(.vertical, 3)
                            .background(SlesdraftsTheme.green)
                            .clipShape(Capsule())
                    }
                    .padding(.horizontal, 14)
                    .padding(.vertical, 9)
                    .background(SlesdraftsTheme.green.opacity(0.14))
                    .overlay(alignment: .bottom) {
                        Rectangle()
                            .fill(SlesdraftsTheme.green.opacity(0.45))
                            .frame(height: 1)
                    }
                    .transition(.move(edge: .top).combined(with: .opacity))
                }

                ScrollView {
                    Group {
                        if horizontalSizeClass == .regular {
                            // iPad 2-Half Split Layout:
                            // LEFT HALF = Blue Top / Red Bottom (Big Picks + Small Bans beside) + Live Controls
                            // RIGHT HALF = Full Slengine Suggestions Rail (#1 Pick + Top-4 + Analytics)
                            HStack(alignment: .top, spacing: 16) {
                                VStack(spacing: 14) {
                                    DraftBoardView()
                                    BroadcastControlCard(
                                        pipController: viewModel.pipController,
                                        screenshotWatcher: viewModel.screenshotWatcher,
                                        wifiRelay: viewModel.wifiRelay
                                    )
                                    if !viewModel.pickHistory.isEmpty {
                                        WinHistoryCurveView(history: viewModel.pickHistory, english: english)
                                    }
                                }
                                .frame(maxWidth: .infinity)

                                VStack(spacing: 14) {
                                    engineResultsSection
                                }
                                .frame(maxWidth: .infinity)
                            }
                        } else {
                            // iPhone single-column layout
                            VStack(spacing: 14) {
                                BroadcastControlCard(
                                    pipController: viewModel.pipController,
                                    screenshotWatcher: viewModel.screenshotWatcher,
                                    wifiRelay: viewModel.wifiRelay
                                )
                                engineResultsSection
                                DraftBoardView()
                                if !viewModel.pickHistory.isEmpty {
                                    WinHistoryCurveView(history: viewModel.pickHistory, english: english)
                                }
                            }
                        }
                    }
                    .padding(.horizontal, 16)
                    .padding(.top, 12)
                    .padding(.bottom, 28)
                }
            }
        }
        .onChange(of: viewModel.screenshotItem) { _, newValue in
            viewModel.analyzeSelectedScreenshot(newValue)
        }
        .sheet(isPresented: $viewModel.showingMapPicker) {
            MapPickerSheet(
                maps: viewModel.availableMaps,
                selectedMapKey: viewModel.selectedMap.key
            ) { map in
                viewModel.selectMap(map)
            }
        }
        .sheet(item: $viewModel.activeSlotTarget) { target in
            BrawlerPickerSheet(
                target: target,
                currentKey: currentKey(for: target),
                usedKeys: viewModel.usedBrawlerKeys,
                archiveStore: viewModel.archiveStore,
                brawlerPowers: viewModel.accountService.activeAccount?.brawlerPowers ?? [:],
                onToggleComfort: { key in
                    viewModel.toggleComfortBrawler(key)
                }
            ) { selectedKey in
                viewModel.assignBrawler(selectedKey, to: target)
            }
        }
        .sheet(isPresented: $viewModel.showingSettings) {
            EngineSettingsSheet(
                settings: $viewModel.settings,
                referenceCount: viewModel.referenceCount,
                ownedP11Keys: viewModel.ownedP11Keys,
                onRefreshCatalogs: {
                    viewModel.refreshVisionCatalogs()
                }
            ) {
                viewModel.applySettings()
            }
        }
        .sheet(isPresented: $viewModel.showingAccountSheet) {
            AccountConnectSheet(
                accountService: viewModel.accountService,
                currentDraft: viewModel.currentSnapshot,
                english: english
            ) {
                viewModel.syncConfigToBroadcast()
                viewModel.refreshPiPOverlayMetadata()
            }
        }
        .sheet(isPresented: $viewModel.showingHistorySheet) {
            DraftHistorySheet(
                archiveStore: viewModel.archiveStore,
                accountService: viewModel.accountService,
                english: english
            ) { record in
                viewModel.loadArchivedDraft(record)
            }
        }
        .sheet(isPresented: $viewModel.showingVisionDebug) {
            if let debugImg = viewModel.visionDebugImage {
                VisionDebugSheet(image: debugImg, english: english)
            }
        }
    }

    private var topBar: some View {
        HStack(spacing: 10) {
            OfficialLogoMarkView(size: 30)

            HStack(spacing: 0) {
                Text("Sles")
                    .font(.system(size: 19, weight: .bold))
                    .foregroundStyle(SlesdraftsTheme.textPrimary)
                Text("drafts")
                    .font(.system(size: 19, weight: .bold))
                    .foregroundStyle(SlesdraftsTheme.textSecondary)
            }

            Text("SLENGINE")
                .font(.system(size: 10, weight: .heavy))
                .tracking(1.0)
                .foregroundStyle(SlesdraftsTheme.green)
                .padding(.horizontal, 8)
                .padding(.vertical, 4)
                .background(SlesdraftsTheme.surface)
                .clipShape(Capsule())
                .overlay(
                    Capsule()
                        .stroke(SlesdraftsTheme.green.opacity(0.35), lineWidth: 1)
                )

            Spacer()

            // Connected Account / ELO button
            AccountTopBarButton(
                accountService: viewModel.accountService,
                english: english
            ) {
                viewModel.showingAccountSheet = true
            }

            // Draft History (`Verlauf`) button
            Button {
                viewModel.showingHistorySheet = true
            } label: {
                Image(systemName: "clock.arrow.circlepath")
                    .font(.system(size: 13.5, weight: .semibold))
                    .foregroundStyle(SlesdraftsTheme.textSecondary)
                    .frame(width: 34, height: 34)
                    .background(SlesdraftsTheme.surface)
                    .clipShape(Circle())
                    .overlay(
                        Circle()
                            .stroke(SlesdraftsTheme.hairline, lineWidth: 1)
                    )
            }
            .buttonStyle(.plain)
            .accessibilityLabel(english ? "Draft history" : "Draft-Verlauf")

            // DE / EN quick language pill
            Button {
                viewModel.toggleLanguage()
            } label: {
                Text(english ? "EN" : "DE")
                    .font(.system(size: 11.5, weight: .black))
                    .foregroundStyle(SlesdraftsTheme.textPrimary)
                    .frame(width: 34, height: 34)
                    .background(SlesdraftsTheme.surface)
                    .clipShape(Circle())
                    .overlay(
                        Circle()
                            .stroke(SlesdraftsTheme.hairline, lineWidth: 1)
                    )
            }
            .buttonStyle(.plain)
            .accessibilityLabel(english ? "Switch language" : "Sprache wechseln")

            // Slengine Settings (Style / Pro Model / Factors / Ranks)
            Button {
                viewModel.showingSettings = true
            } label: {
                Image(systemName: "slider.horizontal.3")
                    .font(.system(size: 14, weight: .semibold))
                    .foregroundStyle(
                        (viewModel.settings.style != .zahlen || viewModel.settings.model == .pro)
                        ? SlesdraftsTheme.green
                        : SlesdraftsTheme.textSecondary
                    )
                    .frame(width: 34, height: 34)
                    .background(SlesdraftsTheme.surface)
                    .clipShape(Circle())
                    .overlay(
                        Circle()
                            .stroke(SlesdraftsTheme.hairline, lineWidth: 1)
                    )
            }
            .buttonStyle(.plain)
            .accessibilityLabel(english ? "Engine settings" : "Slengine-Einstellungen")

            Button {
                viewModel.triggerEvaluation()
            } label: {
                Image(systemName: "arrow.clockwise")
                    .font(.system(size: 14, weight: .semibold))
                    .foregroundStyle(SlesdraftsTheme.textSecondary)
                    .frame(width: 34, height: 34)
                    .background(SlesdraftsTheme.surface)
                    .clipShape(Circle())
                    .overlay(
                        Circle()
                            .stroke(SlesdraftsTheme.hairline, lineWidth: 1)
                    )
            }
            .buttonStyle(.plain)
            .accessibilityLabel(english ? "Recalculate" : "Neu berechnen")
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 10)
        .background(SlesdraftsTheme.background)
        .overlay(alignment: .bottom) {
            Rectangle()
                .fill(SlesdraftsTheme.hairline)
                .frame(height: 1)
        }
    }

    @ViewBuilder
    private var engineResultsSection: some View {
        EngineResultsPanel(
            viewModel: viewModel,
            accountService: viewModel.accountService,
            archiveStore: viewModel.archiveStore,
            english: english
        )
    }

    private func currentKey(for target: SlotPickerTarget) -> String? {
        switch target {
        case .bluePick(let i):
            return i < viewModel.blueSlots.count ? viewModel.blueSlots[i] : nil
        case .redPick(let i):
            return i < viewModel.redSlots.count ? viewModel.redSlots[i] : nil
        case .ban(let i):
            return i < viewModel.banSlots.count ? viewModel.banSlots[i] : nil
        }
    }
}

private struct AccountTopBarButton: View {
    @ObservedObject var accountService: AccountEloService
    let english: Bool
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(spacing: 5) {
                if let acc = accountService.activeAccount {
                    if let rankImg = OfficialAssetLoader.shared.rankIcon(for: acc.rankIconIndex) {
                        Image(uiImage: rankImg)
                            .resizable()
                            .interpolation(.high)
                            .scaledToFit()
                            .frame(width: 16, height: 16)
                    }
                    Text(acc.rankedElo.map { "\(acc.name) · \($0)" } ?? acc.name)
                        .font(.system(size: 11.5, weight: .bold))
                        .monospacedDigit()
                        .foregroundStyle(SlesdraftsTheme.textPrimary)
                        .lineLimit(1)
                } else {
                    Image(systemName: "person.badge.plus")
                        .font(.system(size: 12, weight: .bold))
                        .foregroundStyle(SlesdraftsTheme.textPrimary)
                    Text(english ? "Account" : "Account")
                        .font(.system(size: 11.5, weight: .bold))
                        .foregroundStyle(SlesdraftsTheme.textPrimary)
                }
            }
            .padding(.horizontal, 10)
            .frame(height: 34)
            .background(SlesdraftsTheme.surface)
            .clipShape(Capsule())
            .overlay(
                Capsule()
                    .stroke(accountService.activeAccount != nil ? SlesdraftsTheme.green.opacity(0.45) : SlesdraftsTheme.hairline, lineWidth: 1)
            )
        }
        .buttonStyle(.plain)
    }
}

private struct EngineResultsPanel: View {
    @ObservedObject var viewModel: SlengineViewModel
    @ObservedObject var accountService: AccountEloService
    @ObservedObject var archiveStore: DraftArchiveStore
    let english: Bool

    var body: some View {
        let powers = accountService.activeAccount?.brawlerPowers ?? [:]
        let hcs = accountService.activeAccount?.hyperchargeSet ?? []
        let mains = archiveStore.comfortBrawlerKeys

        WinChanceBarView(
            blueChance: viewModel.evaluation?.blueWinChance ?? 0.5,
            isLoading: viewModel.isEvaluating,
            latencyMs: viewModel.evaluation?.latencyMs,
            dataConfidence: viewModel.evaluation?.dataConfidence ?? 0.75,
            eloEstimate: accountService.lobbyEloEstimate,
            english: english
        )

        if let err = viewModel.errorMessage {
            HStack(spacing: 10) {
                Image(systemName: "exclamationmark.triangle.fill")
                    .foregroundStyle(SlesdraftsTheme.yellow)
                Text(err)
                    .font(.system(size: 12.5, weight: .medium))
                    .foregroundStyle(SlesdraftsTheme.textPrimary)
                    .lineLimit(2)
                Spacer(minLength: 4)
                Button(english ? "Retry" : "Nochmal") {
                    viewModel.triggerEvaluation()
                }
                .font(.system(size: 11.5, weight: .bold))
                .foregroundStyle(Color.black)
                .padding(.horizontal, 10)
                .padding(.vertical, 5)
                .background(SlesdraftsTheme.textPrimary)
                .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))
                Button {
                    viewModel.errorMessage = nil
                } label: {
                    Image(systemName: "xmark")
                        .font(.system(size: 11, weight: .bold))
                        .foregroundStyle(SlesdraftsTheme.textSecondary)
                        .padding(5)
                }
                .buttonStyle(.plain)
            }
            .slesCard(padding: 10)
        }

        if let eval = viewModel.evaluation {
            if viewModel.currentSnapshot.phase == .finished {
                DraftReportCardView(
                    evaluation: eval,
                    history: viewModel.pickHistory,
                    eloEstimate: accountService.lobbyEloEstimate,
                    matchStatusText: accountService.matchStatusText,
                    isPollingMatch: accountService.isPollingMatch,
                    hasAccount: accountService.activeAccount != nil,
                    english: english,
                    onNewDraft: {
                        viewModel.resetDraft()
                    },
                    onCheckMatchNow: {
                        accountService.checkMatchNow(draft: viewModel.currentSnapshot) {
                            viewModel.refreshPiPOverlayMetadata()
                        }
                    },
                    onConnectAccount: {
                        viewModel.showingAccountSheet = true
                    }
                )
            } else {
                HeroPickCardView(
                    evaluation: eval,
                    english: english,
                    comfortKeys: mains,
                    brawlerPowers: powers,
                    hyperchargeKeys: hcs,
                    onlyPower11: viewModel.settings.onlyPower11,
                    onlyFavorites: viewModel.settings.onlyFavorites,
                    favoriteCount: viewModel.favoriteBrawlerKeys.count,
                    myPickNumber: viewModel.currentSnapshot.myPickNumber,
                    onToggleOnlyP11: {
                        viewModel.toggleOnlyPower11()
                    },
                    onToggleOnlyFavorites: {
                        viewModel.toggleOnlyFavorites()
                    },
                    onApply: { key in
                        viewModel.applyRecommendedPick(key)
                    },
                    onApplyPair: { firstKey, partnerKey in
                        viewModel.applyRecommendedPair(firstKey, partnerKey: partnerKey)
                    }
                )
                AlternativesListView(
                    alternatives: eval.alternatives,
                    isDoublePick: eval.isDoublePick,
                    english: english,
                    teamChanceBefore: eval.activeTeam == .red ? (1.0 - eval.blueWinChance) : eval.blueWinChance,
                    comfortKeys: mains,
                    brawlerPowers: powers,
                    hyperchargeKeys: hcs,
                    onApply: { key in
                        viewModel.applyRecommendedPick(key)
                    },
                    onApplyPair: { firstKey, partnerKey in
                        viewModel.applyRecommendedPair(firstKey, partnerKey: partnerKey)
                    }
                )
            }

            if let matchups = eval.matchups, !matchups.cells.isEmpty {
                MatchupMatrixView(matchups: matchups, english: english)
            }

            if let breakdown = eval.topAdvantage {
                AdvantageBreakdownView(breakdown: breakdown, english: english)
            }
        } else if viewModel.errorMessage == nil {
            VStack(spacing: 10) {
                ProgressView()
                    .tint(SlesdraftsTheme.textPrimary)
                Text(english ? "Slengine calculating …" : "Slengine rechnet …")
                    .font(.system(size: 13, weight: .medium))
                    .foregroundStyle(SlesdraftsTheme.textSecondary)
            }
            .frame(maxWidth: .infinity)
            .padding(.vertical, 36)
            .slesCard()
        }
    }
}
