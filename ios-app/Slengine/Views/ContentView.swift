import PhotosUI
import SwiftUI

/// "Me" has no place in the bar: the button at the top right opens it.
enum AppTab: CaseIterable {
    case draft, overlay, history, settings, me

    static let bar: [AppTab] = [.draft, .overlay, .history, .settings]

    var glyph: Glyph {
        switch self {
        case .draft: return .swords
        case .overlay: return .layers
        case .history: return .history
        case .settings: return .sliders
        case .me: return .person
        }
    }

    func name(english en: Bool) -> String {
        switch self {
        case .draft: return en ? L("Draft") : "Draften"
        case .overlay: return "Overlay"
        case .history: return en ? L("History") : "Verlauf"
        case .settings: return en ? L("Settings") : "Einstellungen"
        case .me: return en ? L("Me") : "Ich"
        }
    }
}

struct ContentView: View {
    @EnvironmentObject private var viewModel: SlengineViewModel
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass

    @State private var tab: AppTab
    /// Drafting by hand: starts with the bans and shows all brawlers.
    @State private var byHand = false
    @State private var width: CGFloat = 0
    @State private var typing = false

    init(tab: AppTab = .draft) { _tab = State(initialValue: tab) }

    private var english: Bool { viewModel.settings.english }

    private var showsStart: Bool {
        let snap = viewModel.currentSnapshot
        return !byHand && snap.totalPicks == 0 && snap.bans.isEmpty
    }

    var body: some View {
        ZStack {
            SlesdraftsTheme.background.ignoresSafeArea()
            VStack(spacing: 0) {
                TopBar(accountService: viewModel.accountService) { tab = .me }
                Hairline()
                if viewModel.isNewDraftBannerVisible { newDraftBanner }
                ZStack {
                    // Always there, also under the other pages: iOS opens the floating window only from a picture that is on the screen.
                    ScrollView {
                        content
                            .id(viewModel.settings.language) // all texts are rebuilt after a language change
                            .padding(.horizontal, 12)
                            .padding(.top, 14)
                            .padding(.bottom, 24)
                    }
                    .scrollDismissesKeyboard(.interactively)
                    .accessibilityHidden(tab != .draft)
                    if tab != .draft {
                        ScrollView {
                            page
                                .id(viewModel.settings.language)
                                .frame(maxWidth: 640)
                                .padding(.horizontal, 12)
                                .padding(.top, 18)
                                .padding(.bottom, 28)
                                .frame(maxWidth: .infinity)
                        }
                        .id(tab)
                        .scrollDismissesKeyboard(.interactively)
                        .background(SlesdraftsTheme.background)
                    }
                }
                if !typing { BottomBar(tab: $tab, english: english) }
            }
        }
        .background(GeometryReader { geo in
            Color.clear.onAppear { width = geo.size.width }.onChange(of: geo.size.width) { _, w in width = w }
        })
        .environment(\.slesEnglish, english)
        .environment(\.slesNarrow, width > 0 && width < 360)
        .tint(SlesdraftsTheme.textPrimary)
        .onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardWillShowNotification)) { _ in typing = true }
        .onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardWillHideNotification)) { _ in typing = false }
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
        .sheet(isPresented: $viewModel.showingVisionDebug) {
            if let debugImg = viewModel.visionDebugImage {
                VisionDebugSheet(image: debugImg, english: english)
            }
        }
    }

    @ViewBuilder private var page: some View {
        switch tab {
        case .draft: EmptyView()
        case .overlay: OverlayPage(pipController: viewModel.pipController, screenshotWatcher: viewModel.screenshotWatcher)
        case .history:
            HistoryPage(archiveStore: viewModel.archiveStore, accountService: viewModel.accountService, webDrafts: viewModel.webDrafts, onConnect: { tab = .me }) {
                ExampleStage.open(viewModel)
                byHand = true
                tab = .draft
            } onOpen: { record in
                viewModel.loadArchivedDraft(record)
                tab = .draft
            }
        case .settings: SettingsPage(accountService: viewModel.accountService, wifiRelay: viewModel.wifiRelay) { tab = $0 }
        case .me: MePage(accountService: viewModel.accountService, archiveStore: viewModel.archiveStore)
        }
    }

    @ViewBuilder private var content: some View {
        if horizontalSizeClass == .regular {
            HStack(alignment: .top, spacing: 14) {
                VStack(spacing: 12) {
                    draftPart
                    if !showsStart { overlayRow }
                }
                .frame(maxWidth: .infinity)
                VStack(spacing: 12) {
                    if showsStart {
                        overlayRow
                        example
                    } else {
                        enginePart
                    }
                }
                .frame(maxWidth: .infinity)
            }
        } else {
            VStack(spacing: 12) {
                draftPart
                if showsStart {
                    overlayRow
                    example
                } else {
                    enginePart
                    overlayRow
                }
            }
        }
    }

    @ViewBuilder private var draftPart: some View {
        if showsStart {
            if viewModel.isSlengineBroadcastActive {
                LiveWaiting()
            } else {
                StartHero {
                    byHand = true
                    viewModel.resetDraft(bans: true)
                }
            }
        } else {
            DraftCard(accountService: viewModel.accountService) {
                viewModel.resetDraft(bans: !viewModel.isSlengineBroadcastActive)
                byHand = !viewModel.isSlengineBroadcastActive
            } onClose: {
                viewModel.resetDraft()
                byHand = false
            }
        }
    }

    @ViewBuilder private var example: some View {
        if !viewModel.isSlengineBroadcastActive { ExampleStage { byHand = true } }
    }

    @ViewBuilder private var enginePart: some View {
        let finished = viewModel.currentSnapshot.phase == .finished
        if let eval = viewModel.evaluation {
            if finished {
                if !viewModel.pickHistory.isEmpty { ReportCard(history: viewModel.orderedHistory) }
                if let m = eval.matchups, !m.cells.isEmpty {
                    MatchupList(matchups: m).slesCard(cornerRadius: 20, padding: 14)
                }
            } else {
                SuggestionsCard(accountService: viewModel.accountService, eval: eval)
            }
        } else if viewModel.isEvaluating {
            ProgressView()
                .tint(SlesdraftsTheme.textPrimary)
                .frame(maxWidth: .infinity)
                .frame(height: 120)
        }
        if !finished && !viewModel.isSlengineBroadcastActive {
            BrawlerBoard(archiveStore: viewModel.archiveStore).padding(.top, 4)
        }
    }

    private var overlayRow: some View {
        OverlayRow(pipController: viewModel.pipController) { tab = .overlay }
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

// MARK: - Bars

private struct TopBar: View {
    @EnvironmentObject private var viewModel: SlengineViewModel
    @ObservedObject var accountService: AccountEloService
    @Environment(\.slesEnglish) private var en
    let openMe: () -> Void

    var body: some View {
        HStack(spacing: 9) {
            SlesLogo(size: 32)
            (Text("Sles").foregroundStyle(SlesdraftsTheme.textPrimary) + Text("drafts").foregroundStyle(SlesdraftsTheme.textSecondary))
                .font(.sles(19, .bold))
                .tracking(-0.5)
                .lineLimit(1)
                .minimumScaleFactor(0.7)
            Spacer(minLength: 0)
            if viewModel.isSlengineBroadcastActive {
                LiveButton {
                    HStack(spacing: 8) {
                        Circle().fill(SlesdraftsTheme.green).frame(width: 7, height: 7)
                        Text("Live").font(.sles(13.5, .bold)).foregroundStyle(SlesdraftsTheme.textPrimary)
                        GlyphIcon(glyph: .stop, size: 15, color: SlesdraftsTheme.textSecondary)
                    }
                    .padding(.horizontal, 14)
                    .frame(height: 40)
                    .background(Capsule().fill(SlesdraftsTheme.surfaceElevated))
                    .overlay(Capsule().strokeBorder(SlesdraftsTheme.hairlineStrong, lineWidth: 1))
                }
                .fixedSize()
                .accessibilityLabel(en ? L("Stop live") : "Live stoppen")
            }
            Button(action: openMe) { account }.buttonStyle(.plain)
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 9)
    }

    @ViewBuilder private var account: some View {
        if let acc = accountService.activeAccount {
            HStack(spacing: 6) {
                if let img = OfficialAssetLoader.shared.rankIcon(for: acc.rankIconIndex) {
                    Image(uiImage: img).resizable().interpolation(.high).scaledToFit().frame(width: 25, height: 25)
                } else {
                    GlyphIcon(glyph: .person, size: 18)
                }
                Text(acc.name).font(.sles(13.5, .bold)).foregroundStyle(SlesdraftsTheme.textPrimary).lineLimit(1)
            }
            .padding(.leading, 8)
            .padding(.trailing, 13)
            .frame(height: 40)
            .frame(maxWidth: 170)
            .background(Capsule().fill(SlesdraftsTheme.surfaceElevated))
            .overlay(Capsule().strokeBorder(SlesdraftsTheme.hairline, lineWidth: 1))
            .fixedSize(horizontal: true, vertical: false)
        } else {
            Text(en ? L("Connect") : "Verbinden")
                .font(.sles(13.5, .bold))
                .foregroundStyle(SlesdraftsTheme.textPrimary)
                .lineLimit(1)
                .padding(.horizontal, 14)
                .frame(height: 40)
                .overlay(Capsule().strokeBorder(SlesdraftsTheme.hairlineStrong, lineWidth: 1))
                .contentShape(Capsule())
                .fixedSize()
        }
    }
}

/// Same bar as on the mobile website.
private struct BottomBar: View {
    @Binding var tab: AppTab
    let english: Bool

    var body: some View {
        VStack(spacing: 0) {
            Hairline()
            HStack(spacing: 0) {
                ForEach(AppTab.bar, id: \.self) { x in
                    let on = x == tab || (tab == .me && x == .settings)
                    let ink = on ? SlesdraftsTheme.textPrimary : SlesdraftsTheme.textSecondary
                    Button { tab = x } label: {
                        VStack(spacing: 4) {
                            GlyphIcon(glyph: x.glyph, size: 20, color: ink)
                                .frame(width: 50, height: 30)
                                .background(Capsule().fill(on ? Color(hex: 0x2A2A2A) : Color.clear))
                            Text(x.name(english: english)).font(.sles(11.5, on ? .bold : .medium)).foregroundStyle(ink).lineLimit(1).minimumScaleFactor(0.8)
                        }
                        .padding(.top, 7)
                        .padding(.bottom, 6)
                        .frame(maxWidth: .infinity)
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityAddTraits(on ? .isSelected : [])
                }
            }
            .padding(.horizontal, 6)
            .frame(maxWidth: 640)
        }
        .frame(maxWidth: .infinity)
        .background(SlesdraftsTheme.surface.ignoresSafeArea(edges: .bottom))
    }
}
