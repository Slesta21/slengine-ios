import PhotosUI
import SwiftUI

// The draft screen, built like the Slengine on slesdrafts.com and the Android app.

// MARK: - Start

struct StartCard: View {
    @EnvironmentObject private var viewModel: SlengineViewModel
    @Environment(\.slesEnglish) private var en
    let onManual: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(en ? L("Your draft.\nRead live.") : "Dein Draft.\nLive gelesen.")
                .font(.sles(40, .heavy))
                .tracking(-1.6)
                .foregroundStyle(SlesdraftsTheme.textPrimary)
            Text(en
                 ? L("Slengine reads along and shows you the best pick on top of the game.")
                 : "Die Slengine liest mit und zeigt dir über dem Spiel den besten Pick.")
                .font(.sles(15))
                .foregroundStyle(SlesdraftsTheme.textSecondary)
                .fixedSize(horizontal: false, vertical: true)
            LiveButton { ActionLabel(text: en ? L("Start live") : "Live starten", glyph: .play, primary: true, height: 58) }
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
        .slesCard(cornerRadius: 22, padding: 18)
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

struct DraftCard: View {
    @EnvironmentObject private var viewModel: SlengineViewModel
    @ObservedObject var accountService: AccountEloService
    @Environment(\.slesEnglish) private var en
    @Environment(\.slesNarrow) private var narrow
    let onNew: () -> Void

    var body: some View {
        let snap = viewModel.currentSnapshot
        let finished = snap.phase == .finished
        VStack(spacing: 14) {
            header(live: viewModel.isSlengineBroadcastActive)
            StatusLines()
            if finished, let eval = viewModel.evaluation {
                SetResult(bo3: eval.bo3, accountService: accountService)
            } else {
                ChanceHeader(snap: snap, eval: viewModel.evaluation, history: viewModel.orderedHistory)
            }
            TeamRow(team: .blue, snap: snap, accountService: accountService)
            Hairline()
            TeamRow(team: .red, snap: snap, accountService: accountService)
            if finished { finishButtons(snap) }
        }
        .slesCard(cornerRadius: 22, padding: 14)
    }

    private func header(live: Bool) -> some View {
        HStack(spacing: narrow ? 4 : 6) {
            Button { viewModel.showingMapPicker = true } label: {
                HStack(spacing: 10) {
                    MapThumbnailView(mapKey: viewModel.selectedMap.key, modeHex: viewModel.selectedMap.mode?.accentHex ?? 0x3ECF8E, width: 34, height: 44)
                    VStack(alignment: .leading, spacing: 3) {
                        Text(viewModel.selectedMap.name)
                            .font(.sles(16, .bold))
                            .tracking(-0.2)
                            .foregroundStyle(SlesdraftsTheme.textPrimary)
                            .lineLimit(1)
                            .minimumScaleFactor(0.65)
                        Caps(text: viewModel.selectedMap.modeDisplayName)
                    }
                    Spacer(minLength: 0)
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(en ? L("Choose map") : "Map wählen")

            if live || viewModel.isMapLockedManually {
                Button { viewModel.toggleManualMapLock() } label: {
                    SquareLabel(glyph: .lock, white: viewModel.isMapLockedManually, size: narrow ? 32 : 36)
                }
                .buttonStyle(.plain)
                .accessibilityLabel(en ? L("Lock map") : "Map festhalten")
            }
            PhotosPicker(selection: $viewModel.screenshotItem, matching: .images) {
                SquareLabel(glyph: .camera, white: !live, size: narrow ? 32 : 36)
            }
            .buttonStyle(.plain)
            .accessibilityLabel("Screenshot")
            if !live && (!narrow || viewModel.canUndo) {
                Button { viewModel.undoLastAction() } label: { SquareLabel(glyph: .undo, size: narrow ? 32 : 36).opacity(viewModel.canUndo ? 1 : 0.4) }
                    .buttonStyle(.plain)
                    .disabled(!viewModel.canUndo)
                    .accessibilityLabel(en ? L("Undo") : "Rückgängig")
            }
            Button(action: onNew) { SquareLabel(glyph: .reload, size: narrow ? 32 : 36) }
                .buttonStyle(.plain)
                .accessibilityLabel(en ? L("New draft") : "Neuer Draft")
            LiveButton { SquareLabel(glyph: live ? .stop : .play, tint: live ? SlesdraftsTheme.red : nil, size: narrow ? 32 : 36) }
                .accessibilityLabel(live ? (en ? L("Stop live") : "Live stoppen") : (en ? L("Start live") : "Live starten"))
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

struct BigPercent: View {
    let value: Int
    let color: Color

    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: 1) {
            Text("\(value)").font(.sles(42, .heavy)).tracking(-2).foregroundStyle(color)
            Text("%").font(.sles(17, .bold)).foregroundStyle(color.opacity(0.6))
        }
        .fixedSize()
    }
}

struct ChanceHeader: View {
    let snap: DraftSnapshot
    let eval: SlengineEvaluation?
    let history: [PickHistoryEntry]
    @Environment(\.slesEnglish) private var en

    var body: some View {
        let blue = eval?.blueWinPercent ?? 50
        let turn = snap.currentTurnTeam
        let ban = snap.phase == .ban
        let color = turn == .red && !ban ? SlesdraftsTheme.red : SlesdraftsTheme.green
        HStack(spacing: 10) {
            BigPercent(value: blue, color: SlesdraftsTheme.blue)
            VStack(spacing: 6) {
                WinCurve(history: history, forecast: forecast)
                ViewThatFits(in: .horizontal) {
                    turnLine(ban: ban, turn: turn, color: color, number: true)
                    turnLine(ban: ban, turn: turn, color: color, number: false)
                }
            }
            .frame(maxWidth: .infinity)
            BigPercent(value: 100 - blue, color: SlesdraftsTheme.red)
        }
    }

    private func turnLine(ban: Bool, turn: TeamColor?, color: Color, number: Bool) -> some View {
        HStack(spacing: 6) {
            Circle().fill(color).frame(width: 7, height: 7)
            Text(ban ? "Bans" : (turn == .red ? (en ? L("Enemy turn") : "Gegner dran") : (en ? L("Your turn") : "Ihr seid dran")))
                .font(.sles(13, .bold))
                .foregroundStyle(color)
            if !ban && number {
                Text("· Pick \(snap.totalPicks + 1)").font(.sles(13)).foregroundStyle(SlesdraftsTheme.textMuted)
            }
        }
        .fixedSize()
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
        let blue = bo3.blueSetPercent
        let top = bo3.mostLikelyIndex
        VStack(spacing: 12) {
            HStack {
                BigPercent(value: blue, color: SlesdraftsTheme.blue)
                Spacer(minLength: 8)
                Caps(text: en ? L("Set chance") : "Satz-Chance")
                Spacer(minLength: 8)
                BigPercent(value: 100 - blue, color: SlesdraftsTheme.red)
            }
            GeometryReader { geo in
                HStack(spacing: 2) {
                    Rectangle().fill(SlesdraftsTheme.blue).frame(width: max(0, (geo.size.width - 2) * CGFloat(blue) / 100))
                    Rectangle().fill(SlesdraftsTheme.red)
                }
            }
            .frame(height: 6)
            .clipShape(Capsule())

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
            Hairline()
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

// MARK: - Team row

struct TeamRow: View {
    @EnvironmentObject private var viewModel: SlengineViewModel
    let team: TeamColor
    let snap: DraftSnapshot
    @ObservedObject var accountService: AccountEloService
    @Environment(\.slesEnglish) private var en

    private var blue: Bool { team == .blue }
    private var slots: [String?] { blue ? viewModel.blueSlots : viewModel.redSlots }

    var body: some View {
        let first = snap.firstPick == team
        HStack(spacing: 8) {
            Button { viewModel.setFirstPick(first ? (blue ? .red : .blue) : team) } label: {
                VStack(spacing: 8) {
                    Text(blue ? (en ? L("BLUE") : "BLAU") : (en ? L("RED") : "ROT"))
                        .font(.sles(11, .bold))
                        .tracking(1.4)
                        .foregroundStyle(blue ? SlesdraftsTheme.blue : SlesdraftsTheme.red)
                        .fixedSize()
                        .rotationEffect(.degrees(-90))
                        .frame(width: 14, height: 42)
                    Text(first ? "FP" : "LP")
                        .font(.sles(10, .heavy))
                        .foregroundStyle(first ? Color.black : SlesdraftsTheme.textMuted)
                        .frame(width: 24, height: 24)
                        .background(Circle().fill(first ? SlesdraftsTheme.textPrimary : Color.clear))
                }
                .frame(width: 26)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(en ? L("Swap first pick") : "First Pick tauschen")

            ForEach(0..<3, id: \.self) { i in
                VStack(spacing: 3) {
                    slot(i).padding(.bottom, 12)
                    playerLine(slots[i])
                }
                .frame(maxWidth: .infinity)
            }
            VStack(spacing: 5) {
                ForEach(0..<3, id: \.self) { i in ban(i + (blue ? 0 : 3)) }
            }
        }
        // The portraits are as high as they are wide, whatever height the column offers.
        .fixedSize(horizontal: false, vertical: true)
    }

    private func ban(_ index: Int) -> some View {
        let key = index < viewModel.banSlots.count ? viewModel.banSlots[index] : nil
        return Button { viewModel.activeSlotTarget = .ban(index) } label: {
            if let key {
                BannedPortrait(key: key, size: 30)
            } else {
                DashedBox(corner: 9).frame(width: 30, height: 30)
            }
        }
        .buttonStyle(.plain)
        .accessibilityLabel("Ban \(index % 3 + 1)" + (key.map { " " + BrawlerCatalog.displayName(for: $0) } ?? ""))
    }

    private func slot(_ i: Int) -> some View {
        let key = slots[i]
        let mine = blue && viewModel.myBlueSlot == i
        let filledBefore = slots.prefix(i).allSatisfy { $0 != nil }
        let hover = key == nil && filledBefore ? (blue ? viewModel.hoveringBlueKey : viewModel.hoveringRedKey) : nil
        return Button { viewModel.activeSlotTarget = blue ? .bluePick(i) : .redPick(i) } label: {
            ZStack(alignment: .topLeading) {
                if let key {
                    BrawlerTile(key: key, border: mine ? SlesdraftsTheme.textPrimary : SlesdraftsTheme.hairline, borderWidth: mine ? 2 : 1)
                        .overlay(alignment: .bottom) {
                            if let h = viewModel.historyEntry(for: key) {
                                gradePill(h.grade, SlengineAnalytics.formatPoints(h.shownDelta, english: en))
                            }
                        }
                } else if let hover {
                    BrawlerTile(key: hover, border: SlesdraftsTheme.textPrimary)
                        .opacity(0.6)
                        .overlay(alignment: .bottom) {
                            if let g = blue ? viewModel.hoverBlueGrade : viewModel.hoverRedGrade {
                                gradePill(g, (blue ? viewModel.hoverBlueDeltaText : viewModel.hoverRedDeltaText) ?? "")
                            }
                        }
                } else {
                    empty(i)
                }
                if mine {
                    Text(en ? L("YOU") : "DU")
                        .font(.sles(9.5, .heavy))
                        .foregroundStyle(Color.black)
                        .padding(.horizontal, 5)
                        .padding(.vertical, 2)
                        .background(RoundedRectangle(cornerRadius: 6, style: .continuous).fill(SlesdraftsTheme.textPrimary))
                        .padding(6)
                }
            }
        }
        .buttonStyle(.plain)
        .contextMenu { menu(i, key) }
    }

    private func empty(_ i: Int) -> some View {
        let numbers = snap.pickOrder.indices.filter { snap.pickOrder[$0] == team }
        let turn = snap.phase == .pick && snap.currentTurnTeam == team
        let open = turn ? (snap.isDoublePickTurn ? 2 : 1) : 0
        let emptyBefore = slots.prefix(i).filter { $0 == nil }.count
        let active = emptyBefore < open
        return Color.clear
            .aspectRatio(1, contentMode: .fit)
            .background(RoundedRectangle(cornerRadius: 18, style: .continuous).fill(active ? SlesdraftsTheme.surfaceElevated : Color.clear))
            .overlay(DashedBox(color: active ? SlesdraftsTheme.textPrimary : SlesdraftsTheme.hairlineStrong))
            .overlay {
                VStack(spacing: 1) {
                    Text("\((i < numbers.count ? numbers[i] : i) + 1)")
                        .font(.sles(17, .bold))
                        .foregroundStyle(active ? SlesdraftsTheme.textPrimary : SlesdraftsTheme.textMuted)
                    if active { Text(en ? L("now") : "jetzt").font(.sles(11)).foregroundStyle(SlesdraftsTheme.textSecondary) }
                }
                // Room for the badge on small slots
                .padding(.top, blue && viewModel.myBlueSlot == i ? 10 : 0)
            }
    }

    private func gradePill(_ grade: PickGrade, _ text: String) -> some View {
        HStack(spacing: 4) {
            PickGradeVectorIcon(grade: grade, size: 16)
            Text(text).font(.sles(12, .bold)).foregroundStyle(SlesdraftsTheme.textPrimary).lineLimit(1)
        }
        .padding(.leading, 4)
        .padding(.trailing, 6)
        .padding(.vertical, 4)
        .background(Capsule().fill(SlesdraftsTheme.surface))
        .overlay(Capsule().strokeBorder(SlesdraftsTheme.hairlineStrong, lineWidth: 1))
        .fixedSize()
        .offset(y: 12)
    }

    /// Player name and rank, only once the lobby is known.
    @ViewBuilder private func playerLine(_ key: String?) -> some View {
        if let key, let player = accountService.lobbyPlayers.first(where: { BrawlerCatalog.canonicalKey($0.brawlerKey) == BrawlerCatalog.canonicalKey(key) }) {
            HStack(spacing: 3) {
                if let rank = RankedRank(elo: player.eloBefore), let img = OfficialAssetLoader.shared.image(named: rank.assetName) {
                    Image(uiImage: img).resizable().scaledToFit().frame(width: 13, height: 13)
                }
                Text(player.name).font(.sles(11)).foregroundStyle(SlesdraftsTheme.textSecondary).lineLimit(1)
            }
        }
    }

    @ViewBuilder private func menu(_ i: Int, _ key: String?) -> some View {
        if blue {
            let mine = viewModel.myBlueSlot == i
            Button(mine ? (en ? L("Not my pick") : "Nicht mein Pick") : (en ? L("This is my pick") : "Das ist mein Pick")) { viewModel.toggleManualMyBlueSlot(i) }
        }
        if let key {
            let comfort = viewModel.archiveStore.isComfort(key)
            Button(comfort ? (en ? L("Remove from comfort") : "Kein Komfort-Brawler") : (en ? L("Comfort brawlers") : "Komfort-Brawler")) { viewModel.toggleComfortBrawler(key) }
            Button(en ? L("Clear") : "Leeren", role: .destructive) { viewModel.assignBrawler(nil, to: blue ? .bluePick(i) : .redPick(i)) }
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
        VStack(alignment: .leading, spacing: 0) {
            if eval.isBanPhase {
                banTips
            } else if let best = eval.topPick {
                if let threat = eval.matchups?.topThreatToUs { danger(threat) }
                filters
                BestMove(pick: best, before: before, eval: eval) { apply(best) }.padding(.bottom, 6)
                let rest = Array(eval.recommendations.dropFirst().prefix(5))
                ForEach(Array(rest.enumerated()), id: \.element.id) { i, p in
                    if i > 0 { Hairline() }
                    PickRow(number: i + 2, pick: p, before: before, eval: eval) { apply(p) }
                }
                if let m = eval.matchups, !m.cells.isEmpty {
                    Hairline().padding(.bottom, 12)
                    MatchupList(matchups: m)
                }
            } else {
                Text(en ? L("No suggestions here.") : "Keine Vorschläge für diese Lage.").font(.sles(14)).foregroundStyle(SlesdraftsTheme.textSecondary)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .slesCard(cornerRadius: 22, padding: 14)
        .opacity(viewModel.isEvaluating ? 0.75 : 1)
        .animation(.easeOut(duration: 0.15), value: viewModel.isEvaluating)
    }

    private func apply(_ p: PickRecommendation) {
        if eval.isDoublePick, let partner = p.partnerKey {
            viewModel.applyRecommendedPair(p.key, partnerKey: partner)
        } else {
            viewModel.applyRecommendedPick(p.key)
        }
    }

    private func danger(_ t: MatchupThreat) -> some View {
        let counter = BrawlerCatalog.displayName(for: t.counterKey)
        let own = BrawlerCatalog.displayName(for: t.ownKey)
        return VStack(spacing: 12) {
            HStack(spacing: 9) {
                GlyphIcon(glyph: .warn, size: 14, color: SlesdraftsTheme.yellow)
                (Text(en ? L("\(counter) counters \(own)") : "\(counter) kontert \(own)").font(.sles(13.5, .bold)).foregroundStyle(SlesdraftsTheme.textPrimary)
                    + Text("  " + SlengineAnalytics.formatPoints(-abs(t.points) / 100, english: en)).font(.sles(13.5)).foregroundStyle(SlesdraftsTheme.textSecondary))
                Spacer(minLength: 0)
                BrawlerPortraitView(brawlerKey: t.counterKey, size: 28, cornerRadius: 9)
            }
            Hairline()
        }
        .padding(.bottom, 12)
    }

    @ViewBuilder private var filters: some View {
        let hasAccount = !(accountService.activeAccount?.brawlerPowers.isEmpty ?? true)
        let hasFavorites = !viewModel.favoriteBrawlerKeys.isEmpty
        if hasAccount || hasFavorites {
            HStack(spacing: 6) {
                if hasAccount { SlesPill(text: "Power 11", selected: viewModel.settings.onlyPower11) { viewModel.toggleOnlyPower11() } }
                if hasFavorites { SlesPill(text: en ? L("Favorites") : "Favoriten", selected: viewModel.settings.onlyFavorites) { viewModel.toggleOnlyFavorites() } }
            }
            .padding(.bottom, 12)
        }
    }

    private var banTips: some View {
        VStack(alignment: .leading, spacing: 12) {
            Caps(text: en ? L("Good bans") : "Gute Bans")
            if eval.banRecommendations.isEmpty {
                Text(en ? L("No ban tips for this map yet.") : "Für diese Map gibt es noch keine Ban-Tipps.").font(.sles(14)).foregroundStyle(SlesdraftsTheme.textSecondary)
            } else {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(alignment: .top, spacing: 12) {
                        ForEach(eval.banRecommendations.prefix(8)) { b in
                            Button { viewModel.applyRecommendedPick(b.key) } label: {
                                VStack(alignment: .leading, spacing: 5) {
                                    BrawlerPortraitView(brawlerKey: b.key, size: 84, cornerRadius: 18, borderColor: SlesdraftsTheme.hairline)
                                    Text(b.displayName).font(.sles(13, .bold)).foregroundStyle(SlesdraftsTheme.textPrimary).lineLimit(1)
                                    Text(b.reason).font(.sles(11)).foregroundStyle(SlesdraftsTheme.textMuted).lineLimit(3).multilineTextAlignment(.leading)
                                }
                                .frame(width: 84, alignment: .leading)
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
            }
            Button { viewModel.setPhase(.pick) } label: { ActionLabel(text: en ? L("Go to picks") : "Weiter zu den Picks") }.buttonStyle(.plain)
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

struct BestMove: View {
    let pick: PickRecommendation
    let before: Double
    let eval: SlengineEvaluation
    let onTap: () -> Void
    @Environment(\.slesEnglish) private var en

    var body: some View {
        let pair = eval.isDoublePick && pick.partnerKey != nil
        let gain = pick.shownChance - before
        let shape = RoundedRectangle(cornerRadius: 18, style: .continuous)
        Button(action: onTap) {
            VStack(alignment: .leading, spacing: 10) {
                HStack(spacing: 12) {
                    PickPortraits(pick: pick, pair: pair, size: pair ? 56 : 64, corner: 16)
                    VStack(alignment: .leading, spacing: 5) {
                        HStack(spacing: 6) {
                            GlyphIcon(glyph: .crown, size: 13, color: SlesdraftsTheme.yellow)
                            Caps(text: eval.activeTeam == .red ? (en ? L("Enemy") : "Gegner") : (en ? L("Best move") : "Bester Zug"), color: SlesdraftsTheme.yellow)
                        }
                        Text(pickTitle(pick, pair: pair))
                            .font(.sles(pair ? 16 : 19, .heavy))
                            .tracking(-0.4)
                            .foregroundStyle(SlesdraftsTheme.textPrimary)
                            .lineLimit(2)
                            .multilineTextAlignment(.leading)
                    }
                    Spacer(minLength: 0)
                    VStack(alignment: .trailing, spacing: 3) {
                        Text(SlengineAnalytics.formatPoints(gain, english: en))
                            .font(.sles(27, .heavy))
                            .tracking(-1)
                            .foregroundStyle(SlesdraftsTheme.sign(gain))
                        Text("\(en ? L("to") : "auf") \(pick.winPercentInt) %").font(.sles(13)).foregroundStyle(SlesdraftsTheme.textMuted)
                    }
                    .fixedSize()
                }
                if !pick.reasons.isEmpty || !pick.nextSteps.isEmpty {
                    HStack(spacing: 8) {
                        Text(pick.reasons.prefix(2).map(\.text).joined(separator: " · "))
                            .font(.sles(13))
                            .foregroundStyle(SlesdraftsTheme.textSecondary)
                            .lineLimit(1)
                        Spacer(minLength: 0)
                        if !pick.nextSteps.isEmpty { Text(en ? L("Then") : "Danach").font(.sles(13)).foregroundStyle(SlesdraftsTheme.textMuted) }
                        NextStep(pick: pick, size: 26)
                    }
                }
                if let d = pick.lastPickDanger {
                    note("\(en ? L("Last-pick risk") : "Last-Pick-Risiko"): \(d.counterName) \(SlengineAnalytics.formatPoints(-d.cost, english: en))", SlesdraftsTheme.yellow)
                }
                if let lost = eval.p11LostWinPoints, let skipped = eval.p11SkippedBestName {
                    note("\(en ? L("Without filter") : "Ohne Filter"): \(skipped) \(SlengineAnalytics.formatPoints(lost / 100, english: en))", SlesdraftsTheme.textMuted)
                }
            }
            .padding(14)
            .background(shape.fill(SlesdraftsTheme.surfaceElevated))
            .overlay(shape.strokeBorder(SlesdraftsTheme.yellow.opacity(0.45), lineWidth: 1))
            .contentShape(shape)
        }
        .buttonStyle(.plain)
    }

    private func note(_ s: String, _ c: Color) -> some View {
        Text(s).font(.sles(13)).foregroundStyle(c)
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

// MARK: - Account

struct AccountRow: View {
    @ObservedObject var accountService: AccountEloService
    @Environment(\.slesEnglish) private var en
    let onTap: () -> Void

    var body: some View {
        Button(action: onTap) {
            HStack(spacing: 10) {
                if let acc = accountService.activeAccount {
                    if let img = OfficialAssetLoader.shared.rankIcon(for: acc.rankIconIndex) {
                        Image(uiImage: img).resizable().interpolation(.high).scaledToFit().frame(width: 30, height: 30)
                    }
                    VStack(alignment: .leading, spacing: 2) {
                        Text(acc.name).font(.sles(15, .bold)).foregroundStyle(SlesdraftsTheme.textPrimary).lineLimit(1)
                        if let elo = acc.rankedElo {
                            Text("\(RankedRank(elo: elo)?.name(english: en) ?? "Ranked") · \(elo.grouped(en))").font(.sles(12.5)).foregroundStyle(SlesdraftsTheme.textMuted)
                        }
                    }
                } else {
                    Text("Account").font(.sles(15, .bold)).foregroundStyle(SlesdraftsTheme.textPrimary)
                    Text(en ? L("not connected") : "nicht verbunden").font(.sles(14)).foregroundStyle(SlesdraftsTheme.textMuted)
                }
                Spacer(minLength: 0)
                GlyphIcon(glyph: .right, size: 16, color: SlesdraftsTheme.textMuted)
            }
            .slesCard(cornerRadius: 22, padding: 14)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }
}
