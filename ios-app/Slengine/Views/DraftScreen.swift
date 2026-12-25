import PhotosUI
import SwiftUI

// The draft screen, built like the Slengine on slesdrafts.com and the Android app.

// MARK: - Start

struct StartHero: View {
    @EnvironmentObject private var viewModel: SlengineViewModel
    @Environment(\.slesEnglish) private var en
    let onManual: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            BigTitle(text: en ? L("Your draft.\nRead live.") : "Dein Draft.\nLive gelesen.", size: 44)
            Lead(text: en
                 ? L("Slengine reads along and shows you the best pick on top of the game.")
                 : "Die Slengine liest mit und zeigt dir über dem Spiel den besten Pick.")
            LiveButton {
                HStack(spacing: 16) {
                    GlyphIcon(glyph: .play, size: 24, color: .black)
                    Text(en ? L("Start live") : "Live starten").font(.sles(20, .bold)).tracking(-0.3).foregroundStyle(Color.black)
                    Spacer(minLength: 0)
                }
                .padding(.horizontal, 24)
                .frame(height: 66)
                .background(RoundedRectangle(cornerRadius: 18, style: .continuous).fill(SlesdraftsTheme.textPrimary))
            }
            .accessibilityLabel(en ? L("Start live") : "Live starten")
            HStack(spacing: 10) {
                PhotosPicker(selection: $viewModel.screenshotItem, matching: .images) {
                    ActionLabel(text: "Screenshot", glyph: .camera)
                }
                .buttonStyle(.plain)
                Button(action: onManual) { ActionLabel(text: en ? L("Manual") : "Von Hand", glyph: .hand) }
                    .buttonStyle(.plain)
            }
            StatusLines()
        }
        .padding(.horizontal, 4)
        .padding(.top, 14)
        .padding(.bottom, 8)
    }
}

private struct BigTitle: View {
    let text: String
    let size: CGFloat

    var body: some View {
        Text(text).font(.sles(size, .bold)).tracking(-size / 22).lineSpacing(-2).foregroundStyle(SlesdraftsTheme.textPrimary).minimumScaleFactor(0.7).fixedSize(horizontal: false, vertical: true)
    }
}

private struct Lead: View {
    let text: String

    var body: some View {
        Text(text).font(.sles(16)).foregroundStyle(SlesdraftsTheme.textSecondary).lineSpacing(3).fixedSize(horizontal: false, vertical: true).padding(.bottom, 6)
    }
}

/// Live is running, no draft on the screen yet.
struct LiveWaiting: View {
    @Environment(\.slesEnglish) private var en
    @Environment(\.openURL) private var openURL

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            SlesLogo(size: 52)
            BigTitle(text: en ? L("Live is on.\nOpen the game.") : "Live läuft.\nAb ins Spiel.", size: 40)
            Lead(text: en
                 ? L("As soon as the draft starts, the floating window shows the best pick.")
                 : "Sobald der Draft beginnt, zeigt das schwebende Fenster den besten Pick.")
            Button { if let url = URL(string: "brawlstars://") { openURL(url) } } label: {
                ActionLabel(text: en ? L("Open Brawl Stars") : "Brawl Stars öffnen", glyph: .play, primary: true, height: 58)
            }
            .buttonStyle(.plain)
            LiveButton { ActionLabel(text: en ? L("Stop live") : "Live stoppen", glyph: .stop) }
            StatusLines()
        }
        .padding(.horizontal, 4)
        .padding(.top, 14)
        .padding(.bottom, 8)
    }
}

/// A real position to try out; tapping opens it with the Slengine's numbers.
struct ExampleStage: View {
    @EnvironmentObject private var viewModel: SlengineViewModel
    @Environment(\.slesEnglish) private var en
    let onOpen: () -> Void

    private static let blue = ["MANDY", "MAX"], red = ["NAJIA", "BERRY"]

    static func open(_ viewModel: SlengineViewModel) {
        viewModel.resetDraft(bans: false)
        if let map = MapCatalog.shared.map(forKey: "BELLESROCK") { viewModel.selectedMap = map }
        viewModel.firstPick = .blue
        viewModel.phase = .pick
        viewModel.blueSlots = blue + [nil]
        viewModel.redSlots = red + [nil]
        viewModel.triggerEvaluation()
    }

    var body: some View {
        let snap = DraftSnapshot(mapKey: "BELLESROCK", mapName: "Belle's Rock", modeKey: "KNOCKOUT", phase: .pick, firstPick: .blue, bluePicks: Self.blue, redPicks: Self.red, bans: [])
        Button {
            Self.open(viewModel)
            onOpen()
        } label: {
            DraftStage(
                snap: snap, blue: StageSide(picks: Self.blue + [nil], bans: []), red: StageSide(picks: Self.red + [nil], bans: []),
                chance: nil, badge: en ? L("Try example") : "Beispiel testen"
            )
        }
        .buttonStyle(.plain)
    }
}

/// Apple only starts a screen broadcast from its own button, so that one lies invisibly on top of ours.
struct LiveButton<Label: View>: View {
    @EnvironmentObject private var viewModel: SlengineViewModel
    @ViewBuilder let label: () -> Label

    var body: some View {
        label().overlay(ReplayKitBroadcastButtonOverlay(preferredExtension: viewModel.broadcastExtensionBundleID))
    }
}

struct StatusLines: View {
    @EnvironmentObject private var viewModel: SlengineViewModel
    @Environment(\.slesEnglish) private var en

    var body: some View {
        if let status = viewModel.screenshotStatus, !status.isEmpty {
            HStack(spacing: 8) {
                if viewModel.isAnalyzingScreenshot { ProgressView().controlSize(.small).tint(SlesdraftsTheme.textPrimary) }
                line(status)
                Spacer(minLength: 0)
                if viewModel.visionDebugImage != nil {
                    Button(en ? L("Show") : "Ansehen") { viewModel.showingVisionDebug = true }
                        .font(.sles(13, .bold))
                        .foregroundStyle(SlesdraftsTheme.textPrimary)
                        .buttonStyle(.plain)
                }
            }
        }
        if viewModel.isSlengineBroadcastActive, let live = viewModel.liveBridgeStatus, !live.isEmpty { line(live) }
        if let err = viewModel.errorMessage {
            HStack(spacing: 8) {
                GlyphIcon(glyph: .warn, size: 14, color: SlesdraftsTheme.yellow)
                line(err)
                Spacer(minLength: 0)
                Button(en ? L("Retry") : "Nochmal") { viewModel.triggerEvaluation() }
                    .font(.sles(13, .bold))
                    .foregroundStyle(SlesdraftsTheme.textPrimary)
                    .buttonStyle(.plain)
            }
        }
    }

    private func line(_ s: String) -> some View {
        Text(s).font(.sles(13)).foregroundStyle(SlesdraftsTheme.textSecondary).fixedSize(horizontal: false, vertical: true)
    }
}

// MARK: - Draft card

/// Title of the draft and what can be done with it as a whole.
struct DraftTools: View {
    @EnvironmentObject private var viewModel: SlengineViewModel
    @Environment(\.slesEnglish) private var en
    @Environment(\.slesNarrow) private var narrow
    let onNew: () -> Void
    let onClose: () -> Void

    var body: some View {
        let live = viewModel.isSlengineBroadcastActive
        HStack(spacing: 7) {
            if !narrow {
                Text(live ? "Live" : (en ? L("Manual") : "Von Hand")).font(.sles(21, .bold)).tracking(-0.4).foregroundStyle(SlesdraftsTheme.textPrimary).lineLimit(1)
            }
            Spacer(minLength: 0)
            if live || viewModel.isMapLockedManually {
                Button { viewModel.toggleManualMapLock() } label: { SquareLabel(glyph: .lock, white: viewModel.isMapLockedManually) }
                    .buttonStyle(.plain)
                    .accessibilityLabel(en ? L("Lock map") : "Map festhalten")
            }
            PhotosPicker(selection: $viewModel.screenshotItem, matching: .images) { SquareLabel(glyph: .camera) }
                .buttonStyle(.plain)
                .accessibilityLabel("Screenshot")
            if !live {
                Button { viewModel.undoLastAction() } label: { SquareLabel(glyph: .undo).opacity(viewModel.canUndo ? 1 : 0.4) }
                    .buttonStyle(.plain)
                    .disabled(!viewModel.canUndo)
                    .accessibilityLabel(en ? L("Undo") : "Rückgängig")
            }
            Button(action: onNew) { SquareLabel(glyph: .plus) }
                .buttonStyle(.plain)
                .accessibilityLabel(en ? L("New draft") : "Neuer Draft")
            if !live {
                LiveButton { SquareLabel(glyph: .play, white: true) }
                    .accessibilityLabel(en ? L("Start live") : "Live starten")
                Button(action: onClose) { SquareLabel(glyph: .close) }
                    .buttonStyle(.plain)
                    .accessibilityLabel(en ? L("Close") : "Schließen")
            }
        }
        .padding(.leading, 4)
    }
}

struct DraftCard: View {
    @EnvironmentObject private var viewModel: SlengineViewModel
    @ObservedObject var accountService: AccountEloService
    @Environment(\.slesEnglish) private var en
    let onNew: () -> Void
    let onClose: () -> Void

    var body: some View {
        let snap = viewModel.currentSnapshot
        let finished = snap.phase == .finished
        let eval = viewModel.evaluation
        VStack(spacing: 12) {
            DraftTools(onNew: onNew, onClose: onClose)
            StatusLines()
            DraftStage(
                snap: snap,
                blue: StageSide(picks: viewModel.blueSlots, bans: Array(viewModel.banSlots.prefix(3)), hover: viewModel.hoveringBlueKey, hoverGrade: viewModel.hoverBlueGrade, hoverText: viewModel.hoverBlueDeltaText),
                red: StageSide(picks: viewModel.redSlots, bans: Array(viewModel.banSlots.dropFirst(3)), hover: viewModel.hoveringRedKey, hoverGrade: viewModel.hoverRedGrade, hoverText: viewModel.hoverRedDeltaText),
                chance: finished ? eval?.bo3.blueSetPercent : eval?.blueWinPercent,
                history: viewModel.orderedHistory,
                players: accountService.lobbyPlayers,
                actions: StageActions(
                    map: { viewModel.showingMapPicker = true },
                    firstPick: { if $0 != snap.firstPick { viewModel.setFirstPick($0) } },
                    slot: { viewModel.activeSlotTarget = $0 }
                ),
                menu: { team, i in AnyView(SlotMenu(blue: team == .blue, index: i, archiveStore: viewModel.archiveStore)) }
            )
            if finished {
                if let eval { SetResult(bo3: eval.bo3, accountService: accountService).slesCard(cornerRadius: 20, padding: 16) }
                finishButtons(snap)
            } else {
                TurnLine(snap: snap, eval: eval, history: viewModel.orderedHistory)
            }
        }
    }

    private func finishButtons(_ snap: DraftSnapshot) -> some View {
        let blue = viewModel.evaluation?.bo3.blueSetPercent ?? 50
        func names(_ keys: [String]) -> String { keys.map { BrawlerCatalog.displayName(for: $0) }.joined(separator: ", ") }
        let text = "\(snap.mapName)\n\(names(snap.bluePicks)) (\(blue) %)\nvs\n\(names(snap.redPicks)) (\(100 - blue) %)\nslesdrafts.com"
        return HStack(spacing: 10) {
            ShareLink(item: text) { ActionLabel(text: en ? L("Share") : "Teilen", glyph: .share, primary: true) }
                .buttonStyle(.plain)
            Button(action: onNew) { ActionLabel(text: en ? L("New draft") : "Neuer Draft") }
                .buttonStyle(.plain)
        }
    }
}

/// "Pick 5/6 · your turn", the win curve so far, and the switch between bans and picks.
struct TurnLine: View {
    @EnvironmentObject private var viewModel: SlengineViewModel
    let snap: DraftSnapshot
    let eval: SlengineEvaluation?
    let history: [PickHistoryEntry]
    @Environment(\.slesEnglish) private var en

    var body: some View {
        let turn = snap.currentTurnTeam
        let ban = snap.phase == .ban
        let live = viewModel.isSlengineBroadcastActive
        HStack(spacing: 12) {
            VStack(alignment: .leading, spacing: 2) {
                Text(ban ? "Ban \(min(6, snap.bans.count + 1))/6" : "Pick \(min(6, snap.totalPicks + 1))/6")
                    .font(.sles(17, .bold))
                    .foregroundStyle(ban ? SlesdraftsTheme.textPrimary : (turn == .red ? SlesdraftsTheme.red : SlesdraftsTheme.blue))
                Text(viewModel.isEvaluating ? (en ? L("Calculating …") : "Rechnet …")
                     : (ban ? (en ? L("Enter bans") : "Bans eintragen") : (turn == .red ? (en ? L("Enemy turn") : "Gegner dran") : (en ? L("Your turn") : "Ihr seid dran"))))
                    .font(.sles(13))
                    .foregroundStyle(SlesdraftsTheme.textSecondary)
            }
            .lineLimit(1)
            Spacer(minLength: 0)
            if ban && !live {
                step(en ? L("Go to picks") : "Weiter zu den Picks", .pick)
            } else if snap.totalPicks == 0 && !live {
                step(en ? L("Enter bans") : "Bans eintragen", .ban)
            } else if snap.totalPicks > 0 {
                WinCurve(history: history, forecast: forecast).frame(width: 150)
            }
        }
        .padding(.horizontal, 4)
        .frame(minHeight: 44)
    }

    private func step(_ text: String, _ phase: DraftPhase) -> some View {
        Button { viewModel.setPhase(phase) } label: { ActionLabel(text: text, height: 44).fixedSize() }.buttonStyle(.plain)
    }

    private var forecast: Double? {
        guard let eval, !eval.isBanPhase, let best = eval.topPick?.shownChance else { return nil }
        return eval.activeTeam == .red ? 1 - best : best
    }
}

/// Blue win chance after every pick; dots in grade colours, dashed line to the best next pick.
struct WinCurve: View {
    let history: [PickHistoryEntry]
    let forecast: Double?

    var body: some View {
        HStack(spacing: 5) {
            Canvas { ctx, size in draw(ctx, size) }
                .frame(height: 34)
                .accessibilityHidden(true)
            if let forecast {
                Text("\(Int((forecast * 100).rounded()))").font(.sles(12, .bold)).foregroundStyle(SlesdraftsTheme.textSecondary)
            }
        }
    }

    private func draw(_ ctx: GraphicsContext, _ size: CGSize) {
        let vals = [0.5] + history.map(\.blueChanceAfter)
        var all = vals
        if let forecast { all.append(forecast) }
        let span = max(0.12, all.map { abs($0 - 0.5) }.max() ?? 0) * 1.1
        let inset: CGFloat = 5
        func point(_ i: Int, _ v: Double) -> CGPoint {
            CGPoint(x: inset + (size.width - 2 * inset) * CGFloat(i) / 6, y: size.height / 2 * CGFloat(1 - (v - 0.5) / span))
        }
        var base = Path()
        base.move(to: point(0, 0.5))
        base.addLine(to: point(6, 0.5))
        ctx.stroke(base, with: .color(SlesdraftsTheme.hairlineStrong), lineWidth: 1)

        var line = Path()
        for (i, v) in vals.enumerated() {
            if i == 0 { line.move(to: point(i, v)) } else { line.addLine(to: point(i, v)) }
        }
        ctx.stroke(line, with: .color(SlesdraftsTheme.textPrimary), style: StrokeStyle(lineWidth: 1.6, lineJoin: .round))

        if let forecast, vals.count <= 6, let last = vals.last {
            var next = Path()
            next.move(to: point(vals.count - 1, last))
            next.addLine(to: point(vals.count, forecast))
            ctx.stroke(next, with: .color(SlesdraftsTheme.textSecondary), style: StrokeStyle(lineWidth: 1.6, dash: [3, 3]))
        }
        for (i, h) in history.enumerated() {
            let p = point(i + 1, h.blueChanceAfter)
            ctx.fill(Path(ellipseIn: CGRect(x: p.x - 5, y: p.y - 5, width: 10, height: 10)), with: .color(SlesdraftsTheme.surface))
            ctx.fill(Path(ellipseIn: CGRect(x: p.x - 3.6, y: p.y - 3.6, width: 7.2, height: 7.2)), with: .color(Color(hex: h.grade.colorHex)))
        }
    }
}

// MARK: - Set result

struct SetResult: View {
    @EnvironmentObject private var viewModel: SlengineViewModel
    let bo3: Bo3SetDistribution
    @ObservedObject var accountService: AccountEloService
    @Environment(\.slesEnglish) private var en

    private var verdict: String {
        let blue = bo3.blueSetPercent
        if blue >= 60 { return en ? L("Clearly ahead") : "Klar vorn" }
        if blue >= 54 { return en ? L("Slightly ahead") : "Leicht vorn" }
        if blue > 46 { return en ? L("Even") : "Ausgeglichen" }
        if blue > 40 { return en ? L("Slightly behind") : "Leicht hinten" }
        return en ? L("Clearly behind") : "Klar hinten"
    }

    var body: some View {
        let top = bo3.mostLikelyIndex
        VStack(spacing: 12) {
            (Text("\(verdict) · \(en ? L("most likely") : "am ehesten") ").foregroundStyle(SlesdraftsTheme.textSecondary)
                + Text(bo3.mostLikelyLabel).font(.sles(14, .bold)).foregroundStyle(top < 2 ? SlesdraftsTheme.blue : SlesdraftsTheme.red))
                .font(.sles(14))
            bars(top: top)
            if let elo = accountService.lobbyEloEstimate {
                let x = elo.expectedElo(for: bo3)
                HStack {
                    Text(en ? L("Expected Elo") : "Erwartetes Elo").font(.sles(14)).foregroundStyle(SlesdraftsTheme.textSecondary)
                    Spacer()
                    Text(RankedEloEstimate.formatDelta(x)).font(.sles(14, .bold)).foregroundStyle(SlesdraftsTheme.sign(Double(x)))
                }
            }
            if accountService.activeAccount != nil { matchLine }
        }
    }

    private func bars(top: Int) -> some View {
        let values = bo3.values
        let peak = max(0.01, values.max() ?? 1)
        let colors = [SlesdraftsTheme.blue, Color(hex: 0x3A5F96), Color(hex: 0x96404E), SlesdraftsTheme.red]
        let stakes = accountService.lobbyEloEstimate?.values
        return HStack(alignment: .bottom, spacing: 10) {
            ForEach(0..<4, id: \.self) { i in
                VStack(spacing: 6) {
                    Text("\(Int((values[i] * 100).rounded())) %").font(.sles(13, .bold)).foregroundStyle(SlesdraftsTheme.textPrimary)
                    UnevenRoundedRectangle(topLeadingRadius: 8, topTrailingRadius: 8)
                        .fill(colors[i])
                        .frame(height: max(4, 90 * CGFloat(values[i] / peak)))
                    Text(Bo3SetDistribution.labels[i])
                        .font(.sles(13, .bold))
                        .foregroundStyle(i == top ? SlesdraftsTheme.textPrimary : SlesdraftsTheme.textMuted)
                    if let stakes {
                        Text(RankedEloEstimate.formatDelta(stakes[i])).font(.sles(12, .bold)).foregroundStyle(SlesdraftsTheme.sign(Double(stakes[i])))
                    }
                }
                .frame(maxWidth: .infinity)
            }
        }
    }

    private var matchLine: some View {
        HStack(spacing: 8) {
            Text(accountService.matchStatusText ?? (en ? L("Result after the game") : "Ergebnis nach dem Spiel"))
                .font(.sles(13))
                .foregroundStyle(SlesdraftsTheme.textMuted)
                .lineLimit(2)
            Spacer(minLength: 4)
            if accountService.isPollingMatch {
                ProgressView().controlSize(.small).tint(SlesdraftsTheme.textPrimary)
            }
            Button(en ? L("Check") : "Abrufen") {
                accountService.checkMatchNow(draft: viewModel.currentSnapshot) { viewModel.refreshPiPOverlayMetadata() }
            }
            .font(.sles(13, .bold))
            .foregroundStyle(SlesdraftsTheme.textPrimary)
            .buttonStyle(.plain)
        }
    }
}

/// Long press on a slot.
struct SlotMenu: View {
    @EnvironmentObject private var viewModel: SlengineViewModel
    let blue: Bool
    let index: Int
    @ObservedObject var archiveStore: DraftArchiveStore

    var body: some View {
        let en = viewModel.settings.english
        let slots = blue ? viewModel.blueSlots : viewModel.redSlots
        if blue {
            Button(viewModel.myBlueSlot == index ? (en ? L("Not my pick") : "Nicht mein Pick") : (en ? L("This is my pick") : "Das ist mein Pick")) { viewModel.toggleManualMyBlueSlot(index) }
        }
        if let key = slots[index] {
            Button(archiveStore.isComfort(key) ? (en ? L("Remove from comfort") : "Kein Komfort-Brawler") : (en ? L("Comfort brawlers") : "Komfort-Brawler")) { viewModel.toggleComfortBrawler(key) }
            Button(en ? L("Clear") : "Leeren", role: .destructive) { viewModel.assignBrawler(nil, to: blue ? .bluePick(index) : .redPick(index)) }
        }
    }
}

// MARK: - Suggestions

struct SuggestionsCard: View {
    @EnvironmentObject private var viewModel: SlengineViewModel
    @ObservedObject var accountService: AccountEloService
    let eval: SlengineEvaluation
    @Environment(\.slesEnglish) private var en

    private var before: Double { eval.activeTeam == .red ? 1 - eval.blueWinChance : eval.blueWinChance }

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            if eval.isBanPhase {
                banTips
            } else if let best = eval.topPick {
                filters
                if eval.poolMissed, let pool = eval.pool {
                    Text(pool.favorites
                         ? (en ? L("No favorite fits here. These are the best of all.") : "Kein Favorit passt hier. Das sind die besten von allen.")
                         : (en ? L("No Power 11 fits here. These are the best of all.") : "Kein Power 11 passt hier. Das sind die besten von allen."))
                        .font(.sles(13))
                        .foregroundStyle(SlesdraftsTheme.yellow)
                        .padding(.horizontal, 4)
                }
                BestMove(pick: best, before: before, eval: eval, counter: counter(best)) { apply(best) }
                let rest = Array(eval.recommendations.dropFirst().prefix(5))
                if !rest.isEmpty {
                    VStack(alignment: .leading, spacing: 0) {
                        HStack(spacing: 8) {
                            Text(en ? L("More picks") : "Weitere Picks").font(.sles(15, .bold)).foregroundStyle(SlesdraftsTheme.textPrimary)
                            Spacer(minLength: 0)
                            Text(en ? L("Gap to the best pick") : "Abstand zum besten Pick").font(.sles(12)).foregroundStyle(SlesdraftsTheme.textSecondary)
                        }
                        .lineLimit(1)
                        .padding(.bottom, 4)
                        ForEach(Array(rest.enumerated()), id: \.element.id) { i, p in
                            if i > 0 { Hairline() }
                            PickRow(number: i + 2, pick: p, before: before, eval: eval) { apply(p) }
                        }
                    }
                    .slesCard(cornerRadius: 20, padding: 14)
                }
                if let m = eval.matchups, !m.cells.isEmpty { MatchupList(matchups: m).slesCard(cornerRadius: 20, padding: 14) }
            } else {
                Text(en ? L("No suggestions here.") : "Keine Vorschläge für diese Lage.").font(.sles(14)).foregroundStyle(SlesdraftsTheme.textSecondary)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .opacity(viewModel.isEvaluating ? 0.75 : 1)
        .animation(.easeOut(duration: 0.15), value: viewModel.isEvaluating)
    }

    /// The strongest counter, only while the other team can still take it.
    private func counter(_ best: PickRecommendation) -> OpenCounter? {
        let snap = viewModel.currentSnapshot
        let later = snap.pickOrder.dropFirst(snap.totalPicks + (snap.isDoublePickTurn ? 2 : 1))
        guard later.contains(where: { $0 != eval.activeTeam }) else { return nil }
        if let d = best.lastPickDanger { return OpenCounter(key: d.counterKey, own: best.key, cost: d.cost) }
        return eval.matchups?.topThreatToUs.map { OpenCounter(key: $0.counterKey, own: $0.ownKey, cost: $0.points / 100) }
    }

    /// In a live draft the screen decides what is picked, not a tap here.
    private func apply(_ p: PickRecommendation) {
        if viewModel.isSlengineBroadcastActive { return }
        if eval.isDoublePick, let partner = p.partnerKey {
            viewModel.applyRecommendedPair(p.key, partnerKey: partner)
        } else {
            viewModel.applyRecommendedPick(p.key)
        }
    }

    @ViewBuilder private var filters: some View {
        let hasAccount = !viewModel.ownedP11Keys.isEmpty
        let hasFavorites = !viewModel.favoriteBrawlerKeys.isEmpty
        if hasAccount || hasFavorites {
            HStack(spacing: 6) {
                if hasAccount { SlesPill(text: "Power 11", selected: viewModel.settings.onlyPower11) { viewModel.toggleOnlyPower11() } }
                if hasFavorites { SlesPill(text: en ? L("Favorites") : "Favoriten", selected: viewModel.settings.onlyFavorites) { viewModel.toggleOnlyFavorites() } }
            }
        }
    }

    private var banTips: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(en ? L("Good bans") : "Gute Bans").font(.sles(14, .bold)).foregroundStyle(SlesdraftsTheme.textSecondary).padding(.horizontal, 4)
            if eval.banRecommendations.isEmpty {
                Text(en ? L("No ban tips for this map yet.") : "Für diese Map gibt es noch keine Ban-Tipps.").font(.sles(14)).foregroundStyle(SlesdraftsTheme.textSecondary).padding(.horizontal, 4)
            }
            LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 8), count: 3), spacing: 8) {
                ForEach(eval.banRecommendations.prefix(6)) { b in
                    let shape = RoundedRectangle(cornerRadius: 16, style: .continuous)
                    Button { if !viewModel.isSlengineBroadcastActive { viewModel.applyRecommendedPick(b.key) } } label: {
                        VStack(spacing: 3) {
                            BrawlerFigure(key: b.key, scale: 0.12, maxHeight: 94).frame(height: 100).clipped()
                            Text(b.displayName).font(.sles(13.5, .bold)).foregroundStyle(SlesdraftsTheme.textPrimary).lineLimit(1).minimumScaleFactor(0.8)
                            Text(b.reason).font(.sles(11.5)).foregroundStyle(SlesdraftsTheme.textSecondary).lineLimit(2, reservesSpace: true).multilineTextAlignment(.center)
                        }
                        .padding(.horizontal, 6)
                        .padding(.bottom, 10)
                        .background(SlesdraftsTheme.surface)
                        .clipShape(shape)
                        .overlay(shape.strokeBorder(SlesdraftsTheme.hairline, lineWidth: 1))
                    }
                    .buttonStyle(.plain)
                }
            }
        }
    }
}

private struct PickPortraits: View {
    let pick: PickRecommendation
    let pair: Bool
    let size: CGFloat
    let corner: CGFloat

    var body: some View {
        HStack(spacing: -size / 5) {
            BrawlerPortraitView(brawlerKey: pick.key, size: size, cornerRadius: corner, borderColor: SlesdraftsTheme.hairline)
            if pair, let partner = pick.partnerKey {
                BrawlerPortraitView(brawlerKey: partner, size: size, cornerRadius: corner, borderColor: SlesdraftsTheme.surface, borderWidth: 2)
            }
        }
    }
}

private struct NextStep: View {
    let pick: PickRecommendation
    let size: CGFloat

    var body: some View {
        if let step = pick.nextSteps.first {
            HStack(spacing: 5) {
                Circle().fill(step.side == "a" ? SlesdraftsTheme.blue : SlesdraftsTheme.red).frame(width: 5, height: 5)
                BrawlerPortraitView(brawlerKey: step.key, size: size, cornerRadius: size / 2, borderColor: SlesdraftsTheme.hairline)
            }
        }
    }
}

private func pickTitle(_ p: PickRecommendation, pair: Bool) -> String {
    guard pair, let partner = p.partnerKey else { return p.displayName }
    return "\(p.displayName) + \(BrawlerCatalog.displayName(for: partner))"
}

struct OpenCounter {
    let key: String
    let own: String
    let cost: Double
}

struct BestMove: View {
    let pick: PickRecommendation
    let before: Double
    let eval: SlengineEvaluation
    let counter: OpenCounter?
    let onTap: () -> Void
    @Environment(\.slesEnglish) private var en

    var body: some View {
        let pair = eval.isDoublePick && pick.partnerKey != nil
        let gain = pick.shownChance - before
        let shape = RoundedRectangle(cornerRadius: 20, style: .continuous)
        Button(action: onTap) {
            VStack(spacing: 0) {
                HStack(spacing: 0) {
                    HStack(spacing: 0) {
                        BrawlerFigure(key: pick.key, scale: pair ? 0.145 : 0.17, maxHeight: 122)
                        if pair, let partner = pick.partnerKey { BrawlerFigure(key: partner, scale: 0.145, maxHeight: 122) }
                    }
                    .frame(width: pair ? 154 : 126, height: 134)
                    .clipped()
                    VStack(alignment: .leading, spacing: 5) {
                        let title = Caps(text: eval.activeTeam == .red ? (en ? L("Enemy") : "Gegner") : (eval.poolMissed ? nil : eval.pool?.title(english: en)) ?? (en ? L("Best move") : "Bester Zug"), color: SlesdraftsTheme.textSecondary)
                        ViewThatFits(in: .horizontal) {
                            HStack(spacing: 6) {
                                GlyphIcon(glyph: .crown, size: 13, color: SlesdraftsTheme.yellow)
                                title
                            }
                            title
                        }
                        Text(pickTitle(pick, pair: pair))
                            .font(.sles(pair ? 17 : 22, .bold))
                            .tracking(-0.6)
                            .foregroundStyle(SlesdraftsTheme.textPrimary)
                            .lineLimit(3)
                            .minimumScaleFactor(0.75)
                            .multilineTextAlignment(.leading)
                        if let r = pick.reasons.first {
                            Text(r.text).font(.sles(13)).foregroundStyle(SlesdraftsTheme.textSecondary).lineLimit(2).multilineTextAlignment(.leading)
                        }
                    }
                    .padding(.trailing, 8)
                    Spacer(minLength: 0)
                    VStack(alignment: .trailing, spacing: 3) {
                        Text(SlengineAnalytics.formatPoints(gain, english: en))
                            .font(.sles(32, .bold))
                            .tracking(-1.4)
                            .foregroundStyle(SlesdraftsTheme.sign(gain))
                        Text("\(en ? L("to") : "auf") \(pick.winPercentInt) %").font(.sles(13)).foregroundStyle(SlesdraftsTheme.textSecondary)
                    }
                    .lineLimit(1)
                    .fixedSize()
                }
                .padding(.trailing, 16)
                .frame(height: 134)
                footer
                if let lost = eval.p11LostWinPoints, let skipped = eval.p11SkippedBestName {
                    Hairline()
                    Text("\(en ? L("Without filter:") : "Ohne Filter:") \(skipped) \(SlengineAnalytics.formatPoints(lost / 100, english: en))")
                        .font(.sles(13))
                        .foregroundStyle(SlesdraftsTheme.textSecondary)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(.horizontal, 16)
                        .padding(.vertical, 10)
                }
            }
            .background(SlesdraftsTheme.surfaceElevated)
            .clipShape(shape)
            .overlay(shape.strokeBorder(Color(hex: 0x343437), lineWidth: 1))
            .contentShape(shape)
        }
        .buttonStyle(.plain)
    }

    /// What the other team most likely takes next, and the strongest counter that is still free.
    @ViewBuilder private var footer: some View {
        let red = eval.activeTeam == .red
        let other = red ? SlesdraftsTheme.blue : SlesdraftsTheme.red
        let own = red ? SlesdraftsTheme.red : SlesdraftsTheme.blue
        let reply = pick.reply(to: eval.activeTeam)
        if reply != nil || counter != nil {
            Hairline()
            ViewThatFits(in: .horizontal) {
                HStack(spacing: 18) {
                    if let reply { replyPart(reply, red, other) }
                    if let counter { counterPart(counter, other, own) }
                    Spacer(minLength: 0)
                }
                VStack(alignment: .leading, spacing: 8) {
                    if let reply { replyPart(reply, red, other) }
                    if let counter { counterPart(counter, other, own) }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 10)
        }
    }

    private func replyPart(_ key: String, _ red: Bool, _ other: Color) -> some View {
        HStack(spacing: 7) {
            quiet(red ? (en ? L("You next") : "Ihr danach") : (en ? L("Enemy next") : "Gegner danach"))
            face(key, other)
            Text(BrawlerCatalog.displayName(for: key)).font(.sles(13, .bold)).foregroundStyle(SlesdraftsTheme.textPrimary)
        }
        .lineLimit(1)
        .fixedSize()
        .frame(height: 28)
    }

    private func counterPart(_ d: OpenCounter, _ other: Color, _ own: Color) -> some View {
        HStack(spacing: 7) {
            face(d.key, other)
            quiet(en ? L("counters") : "kontert")
            face(d.own, own)
            Text(SlengineAnalytics.formatPoints(-abs(d.cost), english: en)).font(.sles(13, .bold)).foregroundStyle(SlesdraftsTheme.red)
        }
        .lineLimit(1)
        .fixedSize()
        .frame(height: 28)
    }

    private func quiet(_ s: String) -> some View { Text(s).font(.sles(13)).foregroundStyle(SlesdraftsTheme.textSecondary) }

    private func face(_ key: String, _ color: Color) -> some View {
        BrawlerPortraitView(brawlerKey: key, size: 28, cornerRadius: 14, borderColor: color, borderWidth: 1.5)
    }
}

struct PickRow: View {
    let number: Int
    let pick: PickRecommendation
    let before: Double
    let eval: SlengineEvaluation
    let onTap: () -> Void
    @Environment(\.slesEnglish) private var en

    var body: some View {
        let pair = eval.isDoublePick && pick.partnerKey != nil
        let gain = min(0, pick.winChance - (eval.recommendations.first?.winChance ?? pick.winChance)) // gap to the best pick
        Button(action: onTap) {
            HStack(spacing: 10) {
                Text("\(number)").font(.sles(12)).foregroundStyle(SlesdraftsTheme.textMuted).frame(width: 12, alignment: .leading)
                PickPortraits(pick: pick, pair: pair, size: 40, corner: 12)
                VStack(alignment: .leading, spacing: 2) {
                    Text(pickTitle(pick, pair: pair)).font(.sles(15, .bold)).foregroundStyle(SlesdraftsTheme.textPrimary).lineLimit(pair ? 2 : 1).minimumScaleFactor(0.85)
                    if let r = pick.reasons.first { Text(r.text).font(.sles(12)).foregroundStyle(SlesdraftsTheme.textMuted).lineLimit(1) }
                }
                Spacer(minLength: 0)
                NextStep(pick: pick, size: 24)
                Text(SlengineAnalytics.formatPoints(gain, english: en)).font(.sles(16, .bold)).foregroundStyle(gain <= -0.03 ? SlesdraftsTheme.red : SlesdraftsTheme.textPrimary).fixedSize()
            }
            .padding(.vertical, 10)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }
}

// MARK: - Matchups and report

struct MatchupList: View {
    let matchups: MatchupSummary
    @Environment(\.slesEnglish) private var en

    private var owners: [String] {
        matchups.cells.reduce(into: []) { if !$0.contains($1.ownKey) { $0.append($1.ownKey) } }
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 8) {
                Text("Matchups").font(.sles(14, .bold)).foregroundStyle(SlesdraftsTheme.textPrimary)
                Text(en ? L("Points per duel") : "Punkte je Duell").font(.sles(12.5)).foregroundStyle(SlesdraftsTheme.textMuted)
            }
            ForEach(owners, id: \.self) { own in row(own, matchups.cells.filter { $0.ownKey == own }) }
        }
    }

    private func row(_ own: String, _ cells: [MatchupCell]) -> some View {
        let sum = cells.reduce(0) { $0 + $1.edgePoints } / 100
        let shape = RoundedRectangle(cornerRadius: 10, style: .continuous)
        return HStack(spacing: 6) {
            BrawlerPortraitView(brawlerKey: own, size: 32, cornerRadius: 10, borderColor: SlesdraftsTheme.hairline)
            ForEach(cells) { c in
                HStack(spacing: 3) {
                    BrawlerPortraitView(brawlerKey: c.enemyKey, size: 22, cornerRadius: 7, borderColor: SlesdraftsTheme.hairline)
                    value(c.edgePoints / 100, 12)
                }
                .padding(3)
                .frame(maxWidth: .infinity)
                .overlay(shape.strokeBorder(SlesdraftsTheme.hairline, lineWidth: 1))
            }
            ForEach(0..<max(0, 3 - cells.count), id: \.self) { _ in Color.clear.frame(maxWidth: .infinity, maxHeight: 1) }
            value(sum, 13).frame(width: 42, alignment: .trailing)
        }
    }

    private func value(_ v: Double, _ size: CGFloat) -> some View {
        Text(SlengineAnalytics.formatPoints(v, english: en))
            .font(.sles(size, .bold))
            .foregroundStyle(SlesdraftsTheme.sign(v))
            .lineLimit(1)
            .minimumScaleFactor(0.8)
    }
}

struct ReportCard: View {
    let history: [PickHistoryEntry]
    @Environment(\.slesEnglish) private var en

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            HStack(spacing: 14) {
                Text(en ? L("Draft report") : "Draft-Zeugnis").font(.sles(16, .bold)).foregroundStyle(SlesdraftsTheme.textPrimary)
                Spacer()
                accuracy(.blue, SlesdraftsTheme.blue)
                accuracy(.red, SlesdraftsTheme.red)
            }
            .padding(.bottom, 10)
            ForEach(Array(history.enumerated()), id: \.element.id) { i, h in
                Hairline()
                row(i + 1, h)
            }
        }
        .slesCard(cornerRadius: 22, padding: 14)
    }

    @ViewBuilder private func accuracy(_ team: TeamColor, _ color: Color) -> some View {
        if let a = SlengineAnalytics.teamAccuracy(history: history, team: team) {
            Text("\(a) %").font(.sles(18, .heavy)).foregroundStyle(color)
        }
    }

    private func row(_ n: Int, _ h: PickHistoryEntry) -> some View {
        let better = h.notableBetterKey.map { (en ? L(" · better: ") : " · besser: ") + BrawlerCatalog.displayName(for: $0) } ?? ""
        return HStack(spacing: 10) {
            Text("\(n)").font(.sles(12)).foregroundStyle(SlesdraftsTheme.textMuted).frame(width: 12, alignment: .leading)
            BrawlerPortraitView(brawlerKey: h.brawlerKey, size: 38, cornerRadius: 12, borderColor: h.team == .blue ? SlesdraftsTheme.blue : SlesdraftsTheme.red)
            VStack(alignment: .leading, spacing: 2) {
                Text(BrawlerCatalog.displayName(for: h.brawlerKey)).font(.sles(15, .bold)).foregroundStyle(SlesdraftsTheme.textPrimary).lineLimit(1)
                Text(h.grade.label(english: en) + better).font(.sles(12.5)).foregroundStyle(SlesdraftsTheme.textMuted).lineLimit(1)
            }
            Spacer(minLength: 0)
            PickGradeVectorIcon(grade: h.grade, size: 20)
            Text(SlengineAnalytics.formatPoints(h.shownDelta, english: en))
                .font(.sles(15, .bold))
                .foregroundStyle(SlesdraftsTheme.sign(h.shownDelta))
                .fixedSize()
        }
        .padding(.vertical, 9)
    }
}

// MARK: - By hand: search and all brawlers

struct BrawlerBoard: View {
    @EnvironmentObject private var viewModel: SlengineViewModel
    @ObservedObject var archiveStore: DraftArchiveStore
    @Environment(\.slesEnglish) private var en
    @State private var query = ""
    @State private var role: BrawlerRole?
    @State private var byBest = false

    var body: some View {
        let snap = viewModel.currentSnapshot
        let ban = snap.phase == .ban
        let picks = ban ? [] : (viewModel.evaluation?.recommendations ?? [])
        let rank = Dictionary(picks.enumerated().map { ($1.key, $0) }, uniquingKeysWith: { a, _ in a })
        let used = Set(viewModel.usedBrawlerKeys.map { BrawlerCatalog.canonicalKey($0) })
        VStack(spacing: 10) {
            HStack(spacing: 8) {
                HStack(spacing: 10) {
                    GlyphIcon(glyph: .search, size: 18, color: SlesdraftsTheme.textMuted)
                    TextField("", text: $query, prompt: Text(ban ? "Ban \(min(6, snap.bans.count + 1))" : "Pick \(snap.totalPicks + 1)").foregroundStyle(SlesdraftsTheme.textMuted)
                        + Text(en ? L(" · Search brawler") : " · Brawler suchen").foregroundStyle(SlesdraftsTheme.textMuted))
                        .font(.sles(15))
                        .foregroundStyle(SlesdraftsTheme.textPrimary)
                        .autocorrectionDisabled()
                        .textInputAutocapitalization(.never)
                }
                .padding(.horizontal, 14)
                .frame(height: 46)
                .background(RoundedRectangle(cornerRadius: 13, style: .continuous).fill(SlesdraftsTheme.surfaceElevated))
                .overlay(RoundedRectangle(cornerRadius: 13, style: .continuous).strokeBorder(SlesdraftsTheme.hairline, lineWidth: 1))
                if !rank.isEmpty {
                    SlesSegmented(options: ["A–Z", en ? L("Best") : "Beste"], selected: byBest ? 1 : 0, height: 46) { byBest = $0 == 1 }.frame(width: 126)
                }
            }
            RoleFilter(role: $role)
            LazyVGrid(columns: [GridItem(.adaptive(minimum: 62, maximum: 92), spacing: 8)], spacing: 10) {
                ForEach(list(rank)) { b in
                    cell(b, used: used.contains(b.key), percent: byBest ? rank[b.key].map { picks[$0].winPercentInt } : nil)
                }
            }
        }
    }

    private func list(_ rank: [String: Int]) -> [BrawlerInfo] {
        let q = query.trimmingCharacters(in: .whitespaces)
        let hits = BrawlerCatalog.sortedAlphabetically.filter {
            (role == nil || $0.role == role) && (q.isEmpty || $0.displayName.localizedCaseInsensitiveContains(q) || $0.key.localizedCaseInsensitiveContains(q))
        }
        guard byBest, !rank.isEmpty else { return hits }
        return hits.enumerated().sorted { (rank[$0.element.key] ?? 999, $0.offset) < (rank[$1.element.key] ?? 999, $1.offset) }.map(\.element)
    }

    private func cell(_ b: BrawlerInfo, used: Bool, percent: Int?) -> some View {
        Button {
            viewModel.applyRecommendedPick(b.key)
            query = ""
        } label: {
            VStack(spacing: 4) {
                BrawlerTile(key: b.key, corner: 14)
                    .overlay(alignment: .topTrailing) {
                        if archiveStore.isComfort(b.key) { GlyphIcon(glyph: .heart, size: 13, color: Color(hex: 0xF9A8D4)).padding(4) }
                    }
                Text(percent.map { "\($0) %" } ?? b.displayName)
                    .font(.sles(11, .bold))
                    .foregroundStyle(SlesdraftsTheme.textSecondary)
                    .lineLimit(1)
                    .minimumScaleFactor(0.8)
            }
            .opacity(used ? 0.3 : 1)
        }
        .buttonStyle(.plain)
        .disabled(used)
        .accessibilityLabel(b.displayName)
    }
}

struct RoleFilter: View {
    @Binding var role: BrawlerRole?
    @Environment(\.slesEnglish) private var en

    var body: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 6) {
                SlesPill(text: en ? L("All") : "Alle", selected: role == nil) { role = nil }
                ForEach(BrawlerRole.allCases, id: \.self) { r in
                    SlesPill(text: r.name(english: en), selected: role == r, image: OfficialAssetLoader.shared.roleIcon(for: r)) { role = role == r ? nil : r }
                }
            }
        }
    }
}
