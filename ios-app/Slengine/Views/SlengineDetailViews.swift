import SwiftUI
import UIKit

/// Frame of every sheet: title on the left, white "Done" on the right.
struct SlesSheet<Content: View>: View {
    let title: String
    var done: String
    var onDone: (() -> Void)? = nil
    @ViewBuilder let content: () -> Content
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: 12) {
                Text(title).font(.sles(24, .heavy)).tracking(-0.7).foregroundStyle(SlesdraftsTheme.textPrimary).lineLimit(1).minimumScaleFactor(0.7)
                Spacer(minLength: 0)
                Button {
                    onDone?()
                    dismiss()
                } label: {
                    Text(done)
                        .font(.sles(14, .bold))
                        .foregroundStyle(Color.black)
                        .padding(.horizontal, 16)
                        .frame(height: 40)
                        .background(Capsule().fill(SlesdraftsTheme.textPrimary))
                }
                .buttonStyle(.plain)
            }
            .padding(.horizontal, 16)
            .padding(.top, 18)
            .padding(.bottom, 12)
            content()
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
        .background(SlesdraftsTheme.background.ignoresSafeArea())
        .preferredColorScheme(.dark)
    }
}

// MARK: - Favourites

struct FavoriteBrawlersSheet: View {
    let title: String
    @Binding var selectedKeys: [String]
    var ownedP11Keys: Set<String> = []
    var english: Bool = false

    @State private var query: String = ""

    private var selectedSet: Set<String> {
        Set(selectedKeys.map { BrawlerCatalog.canonicalKey($0) })
    }

    private var filteredBrawlers: [BrawlerInfo] {
        let allSorted = BrawlerCatalog.all.sorted { a, b in
            let aSel = selectedSet.contains(a.key)
            let bSel = selectedSet.contains(b.key)
            if aSel != bSel { return aSel }
            return a.displayName < b.displayName
        }
        let q = query.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        guard !q.isEmpty else { return allSorted }
        return allSorted.filter {
            $0.displayName.lowercased().contains(q) || $0.key.lowercased().contains(q)
        }
    }

    var body: some View {
        SlesSheet(title: title, done: english ? L("Done") : "Fertig") {
            VStack(spacing: 10) {
                SlesSearchField(text: $query, prompt: english ? L("Search brawler") : "Brawler suchen")
                HStack(spacing: 8) {
                    if !ownedP11Keys.isEmpty {
                        SlesPill(text: english ? L("All Power 11 (\(ownedP11Keys.count))") : "Alle Power 11 (\(ownedP11Keys.count))", selected: false) {
                            selectedKeys = Array(ownedP11Keys).sorted()
                        }
                    }
                    if !selectedKeys.isEmpty {
                        SlesPill(text: english ? L("Remove all (\(selectedKeys.count))") : "Alle entfernen (\(selectedKeys.count))", selected: false) { selectedKeys = [] }
                    }
                    Spacer(minLength: 0)
                }

                ScrollView {
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: 74), spacing: 8)], spacing: 12) {
                        ForEach(filteredBrawlers) { info in
                            let on = selectedSet.contains(info.key)
                            Button { toggle(info.key) } label: {
                                VStack(spacing: 5) {
                                    BrawlerTile(key: info.key, corner: 14, border: on ? SlesdraftsTheme.textPrimary : SlesdraftsTheme.hairline, borderWidth: on ? 2 : 1)
                                        .overlay(alignment: .topTrailing) {
                                            if on {
                                                GlyphIcon(glyph: .check, size: 12, color: .black)
                                                    .frame(width: 20, height: 20)
                                                    .background(Circle().fill(SlesdraftsTheme.textPrimary))
                                                    .padding(5)
                                            }
                                        }
                                    Text(info.displayName)
                                        .font(.sles(11.5, .semibold))
                                        .foregroundStyle(on ? SlesdraftsTheme.textPrimary : SlesdraftsTheme.textSecondary)
                                        .lineLimit(1)
                                        .minimumScaleFactor(0.7)
                                }
                            }
                            .buttonStyle(.plain)
                            .accessibilityLabel(info.displayName)
                            .accessibilityAddTraits(on ? .isSelected : [])
                        }
                    }
                    .padding(.bottom, 20)
                }
            }
            .padding(.horizontal, 12)
        }
    }

    private func toggle(_ key: String) {
        let canon = BrawlerCatalog.canonicalKey(key)
        var current = selectedSet
        if current.contains(canon) {
            current.remove(canon)
        } else {
            current.insert(canon)
        }
        selectedKeys = Array(current).sorted()
        UIImpactFeedbackGenerator(style: .light).impactOccurred()
    }
}

// MARK: - Me

struct MePage: View {
    @EnvironmentObject private var viewModel: SlengineViewModel
    @ObservedObject var accountService: AccountEloService
    @ObservedObject var archiveStore: DraftArchiveStore
    @Environment(\.slesEnglish) private var english

    @State private var tagInput: String = ""
    @State private var choosing: Choice?

    private enum Choice: Int, Identifiable {
        case favorites, comfort
        var id: Int { rawValue }
    }

    private var currentDraft: DraftSnapshot { viewModel.currentSnapshot }

    private func onEloUpdated() {
        viewModel.syncConfigToBroadcast()
        viewModel.refreshPiPOverlayMetadata()
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            if let acc = accountService.activeAccount {
                title(acc)
                HStack(spacing: 8) {
                    StatTile(label: "Elo", value: acc.rankedElo?.grouped(english) ?? "–")
                    StatTile(label: "Power 11", value: "\(viewModel.ownedP11Keys.count)")
                    StatTile(label: english ? L("Trophies") : "Trophäen", value: acc.trophies.grouped(english))
                }
                active(acc)
            } else {
                PageTitle(
                    text: english ? L("Your profile") : "Dein Profil",
                    sub: english ? L("With your tag, Slengine knows your Power 11, your draft slot and your Elo.") : "Mit deinem Tag kennt die Slengine deine Power 11, deinen Platz im Draft und dein Elo."
                )
                connect
            }
            VStack(spacing: 0) {
                brawlerRow(english ? L("Favorites") : "Favoriten", english ? L("Suggest only these if you like") : "Nur sie vorschlagen, wenn du willst", viewModel.settings.favoriteBrawlerKeys) { choosing = .favorites }
                Hairline()
                brawlerRow(english ? L("Comfort brawlers") : "Komfort-Brawler", english ? L("Graded more gently") : "Zählen bei der Pick-Note milder", archiveStore.comfortBrawlerKeys.sorted()) { choosing = .comfort }
            }
            .slesCard(cornerRadius: 20, padding: 0)
            VStack(spacing: 14) {
                if accountService.activeAccount != nil {
                    SwitchLine(title: english ? L("Only Power 11") : "Nur Power 11", isOn: Binding(get: { viewModel.settings.onlyPower11 }, set: { _ in viewModel.toggleOnlyPower11() }))
                }
                SwitchLine(title: english ? L("Only favorites on my pick") : "Nur Favoriten bei meinem Pick", isOn: Binding(get: { viewModel.settings.onlyFavorites }, set: { _ in viewModel.toggleOnlyFavorites() }))
            }
            .slesCard(cornerRadius: 20, padding: 14)
            if accountService.savedAccounts.count > 1 { saved }
            if accountService.activeAccount != nil {
                VStack(alignment: .leading, spacing: 10) {
                    GroupTitle(text: english ? L("Another account") : "Weiterer Account")
                    connect
                }
                Button {
                    accountService.disconnectActiveAccount()
                    onEloUpdated()
                } label: { ActionLabel(text: english ? L("Disconnect profile") : "Profil trennen") }
                    .buttonStyle(.plain)
            }
        }
        .sheet(item: $choosing) { which in
            if which == .favorites {
                FavoriteBrawlersSheet(
                    title: english ? L("Favorites") : "Favoriten",
                    selectedKeys: Binding(get: { viewModel.settings.favoriteBrawlerKeys }, set: { viewModel.settings.favoriteBrawlerKeys = $0; viewModel.applySettings() }),
                    ownedP11Keys: viewModel.ownedP11Keys, english: english
                )
            } else {
                FavoriteBrawlersSheet(
                    title: english ? L("Comfort brawlers") : "Komfort-Brawler",
                    selectedKeys: Binding(get: { archiveStore.comfortBrawlerKeys.sorted() }, set: { new in
                        for k in archiveStore.comfortBrawlerKeys.symmetricDifference(new) { viewModel.toggleComfortBrawler(k) }
                    }),
                    english: english
                )
            }
        }
    }

    private func title(_ acc: ConnectedAccount) -> some View {
        HStack(spacing: 16) {
            if let icon = OfficialAssetLoader.shared.rankIcon(for: acc.rankIconIndex) {
                Image(uiImage: icon).resizable().interpolation(.high).scaledToFit().frame(width: 72, height: 72)
            }
            VStack(alignment: .leading, spacing: 3) {
                Text(acc.name).font(.sles(30, .bold)).tracking(-1).foregroundStyle(SlesdraftsTheme.textPrimary).lineLimit(2).minimumScaleFactor(0.7)
                Text([RankedRank(elo: acc.rankedElo)?.name(english: english), acc.displayTag].compactMap { $0 }.joined(separator: " · "))
                    .font(.sles(15))
                    .foregroundStyle(SlesdraftsTheme.textSecondary)
            }
        }
        .padding(.horizontal, 4)
    }

    private func brawlerRow(_ title: String, _ sub: String, _ keys: [String], _ action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 12) {
                VStack(alignment: .leading, spacing: 2) {
                    GroupTitle(text: title)
                    Text(sub).font(.sles(13)).foregroundStyle(SlesdraftsTheme.textSecondary).multilineTextAlignment(.leading)
                }
                Spacer(minLength: 0)
                HStack(spacing: -8) {
                    ForEach(keys.prefix(3), id: \.self) { BrawlerPortraitView(brawlerKey: $0, size: 32, cornerRadius: 10, borderColor: SlesdraftsTheme.surface, borderWidth: 2) }
                }
                if keys.count > 3 { Text("+\(keys.count - 3)").font(.sles(13)).foregroundStyle(SlesdraftsTheme.textSecondary) }
                GlyphIcon(glyph: .right, size: 16, color: SlesdraftsTheme.textSecondary)
            }
            .padding(14)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    /// Elo of the running lobby and the result of the last game.
    @ViewBuilder private func active(_ acc: ConnectedAccount) -> some View {
        VStack(alignment: .leading, spacing: 14) {
            if let elo = accountService.lobbyEloEstimate {
                Caps(text: elo.isFromLobby ? (english ? L("Elo in this lobby") : "Elo in dieser Lobby") : (english ? L("Elo, exact after game 1") : "Elo, genau nach Spiel 1"))
                HStack(spacing: 8) {
                    ForEach(0..<4, id: \.self) { i in
                        let d = elo.values[i]
                        VStack(spacing: 3) {
                            Text(Bo3SetDistribution.labels[i]).font(.sles(12)).foregroundStyle(SlesdraftsTheme.textMuted)
                            Text(RankedEloEstimate.formatDelta(d)).font(.sles(18, .heavy)).monospacedDigit().foregroundStyle(d >= 0 ? SlesdraftsTheme.green : SlesdraftsTheme.red)
                        }
                        .frame(maxWidth: .infinity)
                    }
                }
            }
            if let status = accountService.matchStatusText {
                Text(status).font(.sles(13)).foregroundStyle(SlesdraftsTheme.textSecondary)
            }
            Button {
                accountService.checkMatchNow(draft: currentDraft, onUpdate: onEloUpdated)
            } label: {
                ActionLabel(
                    text: accountService.isPollingMatch ? (english ? L("Checking …") : "Prüfe …") : (english ? L("Check result") : "Ergebnis prüfen"),
                    glyph: .reload
                )
            }
            .buttonStyle(.plain)
        }
        .slesCard(cornerRadius: 20, padding: 14)
    }

    private var connect: some View {
        VStack(alignment: .leading, spacing: 10) {
            TextField("#2PP8Y9QR", text: $tagInput)
                .textInputAutocapitalization(.characters)
                .autocorrectionDisabled(true)
                .font(.sles(17, .bold))
                .foregroundStyle(SlesdraftsTheme.textPrimary)
                .padding(.horizontal, 14)
                .frame(height: 50)
                .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(SlesdraftsTheme.surfaceElevated))
                .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).strokeBorder(SlesdraftsTheme.hairlineStrong, lineWidth: 1))
            Button {
                let tag = tagInput
                Task {
                    await accountService.connect(rawTag: tag)
                    onEloUpdated()
                    if accountService.connectionError == nil { tagInput = "" }
                }
            } label: {
                ActionLabel(text: accountService.isConnecting ? (english ? L("Connecting …") : "Verbinde …") : (english ? L("Connect") : "Verbinden"), primary: true)
            }
            .buttonStyle(.plain)
            .disabled(accountService.isConnecting)
            if let err = accountService.connectionError {
                HStack(spacing: 8) {
                    GlyphIcon(glyph: .warn, size: 14, color: SlesdraftsTheme.yellow)
                    Text(err).font(.sles(13)).foregroundStyle(SlesdraftsTheme.textSecondary)
                }
            }
            Text(english ? L("Your tag is on your Brawl Stars profile, below your name.") : "Dein Tag steht in Brawl Stars im Profil unter deinem Namen.")
                .font(.sles(13))
                .foregroundStyle(SlesdraftsTheme.textSecondary)
                .fixedSize(horizontal: false, vertical: true)
                .padding(.horizontal, 4)
        }
    }

    private var saved: some View {
        VStack(alignment: .leading, spacing: 0) {
            Caps(text: english ? L("Saved accounts") : "Gespeicherte Accounts").padding(.bottom, 6)
            ForEach(accountService.savedAccounts) { acc in
                Button {
                    accountService.switchAccount(to: acc)
                    onEloUpdated()
                } label: {
                    HStack(spacing: 8) {
                        Text(acc.name).font(.sles(15, .bold)).foregroundStyle(SlesdraftsTheme.textPrimary).lineLimit(1)
                        Text(acc.displayTag).font(.sles(12.5)).foregroundStyle(SlesdraftsTheme.textMuted).lineLimit(1)
                        Spacer(minLength: 0)
                        if let elo = acc.rankedElo { Text(elo.grouped(english)).font(.sles(13, .bold)).monospacedDigit().foregroundStyle(SlesdraftsTheme.textSecondary) }
                        if acc.tag == accountService.activeAccount?.tag { GlyphIcon(glyph: .check, size: 16) }
                    }
                    .frame(minHeight: 46)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
            }
        }
        .slesCard(cornerRadius: 20, padding: 14)
    }
}

// MARK: - Recent drafts

struct HistoryPage: View {
    @ObservedObject var archiveStore: DraftArchiveStore
    @ObservedObject var accountService: AccountEloService
    @Environment(\.slesEnglish) private var english
    let onExample: () -> Void
    let onLoadDraft: (SavedDraftRecord) -> Void

    @State private var copiedDraftID: String?
    @State private var asksToClear = false

    init(archiveStore: DraftArchiveStore, accountService: AccountEloService, onExample: @escaping () -> Void, onOpen: @escaping (SavedDraftRecord) -> Void) {
        self.archiveStore = archiveStore
        self.accountService = accountService
        self.onExample = onExample
        onLoadDraft = onOpen
    }

    var body: some View {
        LazyVStack(alignment: .leading, spacing: 14) {
            let empty = archiveStore.savedDrafts.isEmpty
            PageTitle(text: english ? L("Recent drafts") : "Letzte Drafts", sub: empty ? (english ? L("Finished drafts are saved here.") : "Fertige Drafts landen hier.") : nil)
            if empty {
                Button(action: onExample) { ActionLabel(text: english ? L("Try example") : "Beispiel testen", glyph: .play) }.buttonStyle(.plain)
            } else {
                summary
                if let acc = accountService.activeAccount, let elo = acc.rankedElo { session(acc.name, elo) }
                ForEach(archiveStore.savedDrafts) { card($0) }
                Button { asksToClear = true } label: { ActionLabel(text: english ? L("Delete all") : "Alle löschen") }
                    .buttonStyle(.plain)
            }
        }
        .confirmationDialog(english ? L("Delete all saved drafts?") : "Alle gespeicherten Drafts löschen?", isPresented: $asksToClear, titleVisibility: .visible) {
            Button(english ? L("Delete all") : "Alle löschen", role: .destructive) { archiveStore.clearHistory() }
        }
    }

    private var summary: some View {
        let drafts = archiveStore.savedDrafts
        let ahead = drafts.filter { $0.blueWinPercent > 50 }.count
        let acc = drafts.compactMap(\.blueAccuracy)
        return HStack(spacing: 8) {
            StatTile(label: "Drafts", value: "\(drafts.count)")
            StatTile(label: english ? L("Accuracy") : "Genauigkeit", value: acc.isEmpty ? "–" : "\(Int((Double(acc.reduce(0, +)) / Double(acc.count)).rounded())) %")
            StatTile(label: english ? L("Ahead") : "Vorn", value: "\(ahead)/\(drafts.count)")
        }
    }

    private func session(_ name: String, _ elo: Int) -> some View {
        let delta = accountService.sessionEloDelta ?? 0
        let games = accountService.sessionWins + accountService.sessionLosses
        return HStack(spacing: 10) {
            VStack(alignment: .leading, spacing: 3) {
                HStack(spacing: 8) {
                    Text("\(elo.grouped(english)) Elo").font(.sles(17, .heavy)).monospacedDigit().foregroundStyle(SlesdraftsTheme.textPrimary)
                    if delta != 0 {
                        Text(RankedEloEstimate.formatDelta(delta)).font(.sles(15, .bold)).monospacedDigit().foregroundStyle(delta > 0 ? SlesdraftsTheme.green : SlesdraftsTheme.red)
                    }
                }
                Text(games > 0
                     ? (english ? L("\(name) · today \(accountService.sessionWins) won, \(accountService.sessionLosses) lost") : "\(name) · heute \(accountService.sessionWins) gewonnen, \(accountService.sessionLosses) verloren")
                     : name)
                    .font(.sles(12.5))
                    .foregroundStyle(SlesdraftsTheme.textMuted)
                    .lineLimit(1)
                    .minimumScaleFactor(0.8)
            }
            Spacer(minLength: 0)
            Button { accountService.resetSessionStats() } label: { SquareLabel(glyph: .reload) }
                .buttonStyle(.plain)
                .accessibilityLabel(english ? L("Reset session") : "Runde zurücksetzen")
        }
        .slesCard(cornerRadius: 20, padding: 14)
    }

    private func card(_ record: SavedDraftRecord) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack(spacing: 10) {
                MapThumbnailView(mapKey: record.mapKey, modeHex: GameMode(rawValue: record.modeKey)?.accentHex ?? 0x3ECF8E, width: 34, height: 46)
                VStack(alignment: .leading, spacing: 3) {
                    HStack(spacing: 6) {
                        OfficialModeIconView(modeKey: record.modeKey, size: 14)
                        Text(record.mapName).font(.sles(15.5, .bold)).foregroundStyle(SlesdraftsTheme.textPrimary).lineLimit(1)
                    }
                    Text(Date(timeIntervalSince1970: record.timestamp).formatted(.dateTime.day().month(.abbreviated).hour().minute().locale(Locale(identifier: english ? "en" : "de"))))
                        .font(.sles(12.5))
                        .foregroundStyle(SlesdraftsTheme.textMuted)
                }
                Spacer(minLength: 0)
                Text("\(record.blueWinPercent) %")
                    .font(.sles(22, .heavy))
                    .tracking(-0.6)
                    .monospacedDigit()
                    .foregroundStyle(record.blueWinPercent >= 50 ? SlesdraftsTheme.blue : SlesdraftsTheme.red)
            }
            HStack(spacing: 5) {
                ForEach(record.bluePicks.prefix(3), id: \.self) { BrawlerTile(key: $0, corner: 10, border: SlesdraftsTheme.blue.opacity(0.7)) }
                Color.clear.frame(width: 6, height: 1)
                ForEach(record.redPicks.prefix(3), id: \.self) { BrawlerTile(key: $0, corner: 10, border: SlesdraftsTheme.red.opacity(0.7)) }
            }
            .frame(maxWidth: 380)
            if let line = resultLine(record) {
                Text(line).font(.sles(13)).foregroundStyle(SlesdraftsTheme.textSecondary)
            }
            HStack(spacing: 8) {
                Button { onLoadDraft(record) } label: { ActionLabel(text: english ? L("Open") : "Öffnen", height: 42) }.buttonStyle(.plain)
                Button { copyDiscordSummary(for: record) } label: {
                    ActionLabel(text: copiedDraftID == record.id ? (english ? L("Copied") : "Kopiert") : (english ? L("Copy") : "Kopieren"), glyph: copiedDraftID == record.id ? .check : nil, height: 42)
                }
                .buttonStyle(.plain)
                Button { archiveStore.deleteDraft(id: record.id) } label: { SquareLabel(glyph: .trash, tint: SlesdraftsTheme.textSecondary, size: 42) }
                    .buttonStyle(.plain)
                    .accessibilityLabel(english ? L("Delete draft") : "Draft löschen")
            }
        }
        .slesCard(cornerRadius: 20, padding: 14)
    }

    private func resultLine(_ r: SavedDraftRecord) -> String? {
        var parts: [String] = []
        if let stand = r.matchStand { parts.append((english ? L("Result ") : "Ergebnis ") + stand) }
        if let elo = r.matchEloDelta { parts.append("\(RankedEloEstimate.formatDelta(elo)) Elo") }
        if let a = r.blueAccuracy { parts.append((english ? L("Blue ") : "Blau ") + "\(a) %") }
        if let a = r.redAccuracy { parts.append((english ? L("Red ") : "Rot ") + "\(a) %") }
        return parts.isEmpty ? nil : parts.joined(separator: " · ")
    }

    private func copyDiscordSummary(for record: SavedDraftRecord) {
        let blueNames = record.bluePicks.map { BrawlerCatalog.displayName(for: $0) }.joined(separator: ", ")
        let redNames = record.redPicks.map { BrawlerCatalog.displayName(for: $0) }.joined(separator: ", ")
        let banNames = record.bans.map { BrawlerCatalog.displayName(for: $0) }.joined(separator: ", ")
        var lines: [String] = [
            "**Slesdrafts Slengine · \(record.mapName)**",
            "\(english ? L("Blue") : "Blau") (\(record.blueWinPercent)%): \(blueNames)",
            "\(english ? L("Red") : "Rot") (\(100 - record.blueWinPercent)%): \(redNames)"
        ]
        if !banNames.isEmpty { lines.append("Bans: \(banNames)") }
        if let stand = record.matchStand {
            let eloTxt = record.matchEloDelta.map { " (\($0 >= 0 ? "+" : "")\($0) ELO)" } ?? ""
            lines.append("\(english ? L("Result") : "Ergebnis"): \(stand)\(eloTxt)")
        }
        if let bAcc = record.blueAccuracy, let rAcc = record.redAccuracy {
            lines.append(english ? L("Accuracy: Blue \(bAcc)% · Red \(rAcc)%") : "Genauigkeit: Blau \(bAcc)% · Rot \(rAcc)%")
        }
        UIPasteboard.general.string = lines.joined(separator: "\n")
        copiedDraftID = record.id
        DispatchQueue.main.asyncAfter(deadline: .now() + 1.8) {
            if copiedDraftID == record.id {
                copiedDraftID = nil
            }
        }
    }
}

// MARK: - Recognition check

struct VisionDebugSheet: View {
    let image: UIImage
    var english: Bool = false

    var body: some View {
        SlesSheet(title: english ? L("What was read") : "Was gelesen wurde", done: english ? L("Done") : "Fertig") {
            ScrollView([.horizontal, .vertical]) {
                Image(uiImage: image).resizable().scaledToFit().padding(12)
            }
        }
    }
}
