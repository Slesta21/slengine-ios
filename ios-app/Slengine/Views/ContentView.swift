import PhotosUI
import SwiftUI

struct ContentView: View {
    @EnvironmentObject private var viewModel: SlengineViewModel
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass

    /// Drafting by hand: starts with the bans and shows all brawlers.
    @State private var byHand = false
    @State private var width: CGFloat = 0

    private var english: Bool { viewModel.settings.english }

    private var showsStart: Bool {
        let snap = viewModel.currentSnapshot
        return !byHand && !viewModel.isSlengineBroadcastActive && snap.totalPicks == 0 && snap.bans.isEmpty
    }

    var body: some View {
        ZStack {
            SlesdraftsTheme.background.ignoresSafeArea()
            VStack(spacing: 0) {
                topBar
                if viewModel.isNewDraftBannerVisible { newDraftBanner }
                ScrollView {
                    content
                        .id(viewModel.settings.language) // all texts are rebuilt after a language change
                        .padding(.horizontal, 12)
                        .padding(.top, 4)
                        .padding(.bottom, 28)
                }
                .scrollDismissesKeyboard(.interactively)
            }
        }
        .background(GeometryReader { geo in
            Color.clear.onAppear { width = geo.size.width }.onChange(of: geo.size.width) { _, w in width = w }
        })
        .environment(\.slesEnglish, english)
        .environment(\.slesNarrow, width > 0 && width < 360)
        .tint(SlesdraftsTheme.textPrimary)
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

    @ViewBuilder private var content: some View {
        if horizontalSizeClass == .regular {
            HStack(alignment: .top, spacing: 14) {
                VStack(spacing: 14) {
                    draftPart
                    if !showsStart { liveCard }
                    accountRow
                }
                .frame(maxWidth: .infinity)
                VStack(spacing: 14) {
                    if showsStart { liveCard } else { enginePart }
                }
                .frame(maxWidth: .infinity)
            }
        } else {
            VStack(spacing: 14) {
                draftPart
                if !showsStart { enginePart }
                liveCard
                accountRow
            }
        }
    }

    @ViewBuilder private var draftPart: some View {
        if showsStart {
            StartCard {
                byHand = true
                viewModel.resetDraft(bans: true)
            }
        } else {
            DraftCard(accountService: viewModel.accountService) {
                viewModel.resetDraft(bans: byHand)
            }
        }
    }

    @ViewBuilder private var enginePart: some View {
        let finished = viewModel.currentSnapshot.phase == .finished
        if let eval = viewModel.evaluation {
            if finished {
                if !viewModel.pickHistory.isEmpty { ReportCard(history: viewModel.orderedHistory) }
                if let m = eval.matchups, !m.cells.isEmpty {
                    MatchupList(matchups: m).slesCard(cornerRadius: 22, padding: 14)
                }
            } else {
                SuggestionsCard(accountService: viewModel.accountService, eval: eval)
            }
        } else if viewModel.isEvaluating {
            ProgressView()
                .tint(SlesdraftsTheme.textPrimary)
                .frame(maxWidth: .infinity)
                .frame(height: 120)
                .slesCard(cornerRadius: 22, padding: 14)
        }
        if !finished && !viewModel.isSlengineBroadcastActive {
            BrawlerBoard(archiveStore: viewModel.archiveStore).slesCard(cornerRadius: 22, padding: 14)
        }
    }

    private var liveCard: some View {
        BroadcastControlCard(
            pipController: viewModel.pipController,
            screenshotWatcher: viewModel.screenshotWatcher,
            wifiRelay: viewModel.wifiRelay
        )
    }

    private var accountRow: some View {
        AccountRow(accountService: viewModel.accountService) { viewModel.showingAccountSheet = true }
    }

    private var newDraftBanner: some View {
        HStack(spacing: 8) {
            OfficialModeIconView(modeKey: viewModel.selectedMap.modeKey, size: 18)
            Text(english ? L("New draft") : "Neuer Draft").font(.sles(14, .bold)).foregroundStyle(SlesdraftsTheme.textPrimary)
            Text(viewModel.newDraftMapName).font(.sles(14)).foregroundStyle(SlesdraftsTheme.textSecondary).lineLimit(1)
            Spacer(minLength: 0)
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 10)
        .background(SlesdraftsTheme.surfaceElevated)
        .transition(.move(edge: .top).combined(with: .opacity))
    }

    private var topBar: some View {
        HStack(spacing: 8) {
            Button {
                byHand = false
                if !viewModel.isSlengineBroadcastActive && viewModel.currentSnapshot.phase == .ban && viewModel.currentSnapshot.bans.isEmpty {
                    viewModel.setPhase(.pick)
                }
            } label: {
                HStack(spacing: 8) {
                    SlesLogo(size: 32)
                    (Text("Sles").foregroundStyle(SlesdraftsTheme.textPrimary) + Text("drafts").foregroundStyle(SlesdraftsTheme.textSecondary))
                        .font(.sles(19, .bold))
                        .tracking(-0.5)
                        .lineLimit(1)
                        .minimumScaleFactor(0.7)
                }
            }
            .buttonStyle(.plain)
            .accessibilityLabel("Slesdrafts")
            Spacer(minLength: 0)
            // On very narrow phones the language is in the settings only.
            if width == 0 || width >= 360 {
                Menu {
                    ForEach(SlesLang.all, id: \.code) { l in
                        Button { viewModel.setLanguage(l.code) } label: {
                            if l.code == viewModel.settings.language { Label(l.name, systemImage: "checkmark") } else { Text(l.name) }
                        }
                    }
                } label: {
                    Text(viewModel.settings.language.uppercased())
                        .font(.sles(13, .bold))
                        .foregroundStyle(SlesdraftsTheme.textPrimary)
                        .frame(width: 40, height: 40)
                        .overlay(Circle().strokeBorder(SlesdraftsTheme.hairlineStrong, lineWidth: 1))
                        .contentShape(Circle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel(english ? L("Switch language") : "Sprache wechseln")
            }
            Button { viewModel.showingHistorySheet = true } label: { SquareLabel(glyph: .history, round: true) }
                .buttonStyle(.plain)
                .accessibilityLabel(english ? L("Recent drafts") : "Letzte Drafts")
            Button { viewModel.showingAccountSheet = true } label: { SquareLabel(glyph: .person, white: true, round: true) }
                .buttonStyle(.plain)
                .accessibilityLabel("Account")
            Button { viewModel.showingSettings = true } label: { SquareLabel(glyph: .sliders, round: true) }
                .buttonStyle(.plain)
                .accessibilityLabel(english ? L("Settings") : "Einstellungen")
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 10)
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
