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

// MARK: - Settings

struct EngineSettingsSheet: View {
    @Binding var settings: SlengineSettings
    var referenceCount: Int = 0
    var ownedP11Keys: Set<String> = []
    var onRefreshCatalogs: (() -> Void)? = nil
    let onApply: () -> Void
    @State private var showingFavoritesPicker = false

    private var en: Bool { settings.english }

    var body: some View {
        SlesSheet(title: en ? L("Settings") : "Einstellungen", done: en ? L("Done") : "Fertig", onDone: onApply) {
            ScrollView {
                VStack(spacing: 12) {
                    section(en ? L("Language") : "Sprache") {
                        LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 8), count: 3), spacing: 8) {
                            ForEach(SlesLang.all, id: \.code) { l in
                                choice(l.name, settings.language == l.code) { settings.setLanguage(l.code) }
                            }
                        }
                    }
                    section(en ? L("Model") : "Modell") {
                        SlesSegmented(
                            options: SlengineModelKind.allCases.map { $0.title(english: en) },
                            selected: SlengineModelKind.allCases.firstIndex(of: settings.model) ?? 0,
                            height: 44
                        ) { settings.model = SlengineModelKind.allCases[$0] }
                    }
                    section(en ? L("Style") : "Stil") {
                        LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 8), count: 3), spacing: 8) {
                            ForEach(SlengineStyle.allCases) { style in
                                choice(style.title(english: en), settings.style == style) { settings.style = style }
                            }
                        }
                    }
                    section(en ? L("Suggestions") : "Vorschläge") {
                        toggle(en ? L("Only Power 11") : "Nur Power 11", $settings.onlyPower11)
                        Hairline()
                        toggle(en ? L("Only favorites on my pick") : "Nur Favoriten bei meinem Pick", $settings.onlyFavorites)
                        Hairline()
                        Button { showingFavoritesPicker = true } label: {
                            HStack(spacing: 10) {
                                Text(en ? L("Choose favourites") : "Favoriten wählen").font(.sles(15, .semibold)).foregroundStyle(SlesdraftsTheme.textPrimary)
                                Spacer(minLength: 0)
                                Text("\(settings.favoriteBrawlerKeys.count)").font(.sles(14, .bold)).foregroundStyle(SlesdraftsTheme.textMuted)
                                GlyphIcon(glyph: .right, size: 16, color: SlesdraftsTheme.textMuted)
                            }
                            .frame(minHeight: 30)
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        Hairline()
                        toggle(en ? L("Read tips aloud when live") : "Tipps live vorlesen", $settings.voiceCallouts)
                    }
                    section(en ? L("What counts") : "Was zählt") {
                        toggle(en ? L("Map strength") : "Map-Stärke", $settings.factors.map)
                        toggle(en ? L("Counters") : "Konter", $settings.factors.con)
                        toggle(en ? L("Synergies") : "Synergien", $settings.factors.syn)
                        toggle(en ? L("Pick order") : "Pick-Reihenfolge", $settings.factors.pick)
                        toggle("Bans", $settings.factors.ban)
                        toggle(en ? L("Last-pick risk") : "Last-Pick-Risiko", $settings.factors.risk)
                    }
                    section(en ? L("Team ranks") : "Team-Ränge") {
                        rankRow(en ? L("Blue") : "Blau", SlesdraftsTheme.blue, $settings.rankBlue)
                        Hairline()
                        rankRow(en ? L("Red") : "Rot", SlesdraftsTheme.red, $settings.rankRed)
                    }
                    if let onRefreshCatalogs {
                        section(en ? L("Image recognition") : "Bilderkennung") {
                            HStack {
                                Text(en ? L("\(referenceCount) images loaded") : "\(referenceCount) Bilder geladen")
                                    .font(.sles(15, .semibold))
                                    .foregroundStyle(SlesdraftsTheme.textPrimary)
                                Spacer(minLength: 0)
                                Button(action: onRefreshCatalogs) { SquareLabel(glyph: .reload) }
                                    .buttonStyle(.plain)
                                    .accessibilityLabel(en ? L("Reload") : "Neu laden")
                            }
                        }
                    }
                }
                .padding(.horizontal, 12)
                .padding(.bottom, 24)
            }
        }
        .sheet(isPresented: $showingFavoritesPicker) {
            FavoriteBrawlersSheet(selectedKeys: $settings.favoriteBrawlerKeys, ownedP11Keys: ownedP11Keys, english: en)
        }
    }

    private func section<C: View>(_ title: String, @ViewBuilder _ content: () -> C) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            Caps(text: title)
            content()
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .slesCard(cornerRadius: 22, padding: 14)
    }

    private func toggle(_ title: String, _ isOn: Binding<Bool>) -> some View {
        Toggle(isOn: isOn) {
            Text(title).font(.sles(15, .semibold)).foregroundStyle(SlesdraftsTheme.textPrimary)
        }
        .toggleStyle(SlesToggleStyle())
    }

    private func choice(_ title: String, _ selected: Bool, _ action: @escaping () -> Void) -> some View {
        let shape = RoundedRectangle(cornerRadius: 11, style: .continuous)
        return Button(action: action) {
            Text(title)
                .font(.sles(13, .bold))
                .foregroundStyle(selected ? Color.black : SlesdraftsTheme.textPrimary)
                .lineLimit(1)
                .minimumScaleFactor(0.75)
                .padding(.horizontal, 6)
                .frame(maxWidth: .infinity)
                .frame(height: 42)
                .background(shape.fill(selected ? SlesdraftsTheme.textPrimary : SlesdraftsTheme.surfaceElevated))
                .overlay(shape.strokeBorder(selected ? Color.clear : SlesdraftsTheme.hairline, lineWidth: 1))
        }
        .buttonStyle(.plain)
    }

    private func rankRow(_ label: String, _ color: Color, _ selection: Binding<Int>) -> some View {
        let names = en
            ? ["Any", "Bronze", "Silver", "Gold", "Diamond", "Mythic", "Legendary", "Pro"].map { L($0) }
            : ["Egal", "Bronze", "Silber", "Gold", "Diamant", "Mythisch", "Legendär", "Pro"]
        return HStack(spacing: 8) {
            Text(label).font(.sles(15, .bold)).foregroundStyle(color)
            Spacer(minLength: 0)
            if let icon = OfficialAssetLoader.shared.rankIcon(for: selection.wrappedValue) {
                Image(uiImage: icon).resizable().interpolation(.high).scaledToFit().frame(width: 22, height: 22)
            }
            Picker(label, selection: selection) {
                ForEach(names.indices, id: \.self) { Text(names[$0]).tag($0) }
            }
            .pickerStyle(.menu)
            .tint(SlesdraftsTheme.textPrimary)
        }
    }
}

// MARK: - Favourites

struct FavoriteBrawlersSheet: View {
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
        SlesSheet(title: english ? L("Favorites") : "Favoriten", done: english ? L("Done") : "Fertig") {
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

// MARK: - Account and Elo

struct AccountConnectSheet: View {
    @ObservedObject var accountService: AccountEloService
    let currentDraft: DraftSnapshot
    var english: Bool = false
    let onEloUpdated: () -> Void

    @State private var tagInput: String = ""

    var body: some View {
        SlesSheet(title: "Account", done: english ? L("Done") : "Fertig") {
            ScrollView {
                VStack(spacing: 12) {
                    if let acc = accountService.activeAccount { active(acc) }
                    connect
                    if accountService.savedAccounts.count > 1 { saved }
                }
                .padding(.horizontal, 12)
                .padding(.bottom, 24)
            }
        }
    }

    private func active(_ acc: ConnectedAccount) -> some View {
        VStack(alignment: .leading, spacing: 14) {
            HStack(spacing: 12) {
                if let icon = OfficialAssetLoader.shared.rankIcon(for: acc.rankIconIndex) {
                    Image(uiImage: icon).resizable().interpolation(.high).scaledToFit().frame(width: 46, height: 46)
                }
                VStack(alignment: .leading, spacing: 3) {
                    Text(acc.name).font(.sles(19, .heavy)).foregroundStyle(SlesdraftsTheme.textPrimary).lineLimit(1)
                    Text("\(acc.displayTag) · \(acc.trophies.grouped(english)) \(english ? L("trophies") : "Trophäen")")
                        .font(.sles(12.5))
                        .foregroundStyle(SlesdraftsTheme.textSecondary)
                        .lineLimit(1)
                }
                Spacer(minLength: 0)
                if let elo = acc.rankedElo {
                    VStack(alignment: .trailing, spacing: 1) {
                        Text(elo.grouped(english)).font(.sles(22, .heavy)).monospacedDigit().foregroundStyle(SlesdraftsTheme.textPrimary)
                        Text("Elo").font(.sles(12)).foregroundStyle(SlesdraftsTheme.textMuted)
                    }
                }
            }
            if let elo = accountService.lobbyEloEstimate {
                Hairline()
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
            HStack(spacing: 10) {
                Button {
                    accountService.checkMatchNow(draft: currentDraft, onUpdate: onEloUpdated)
                } label: {
                    ActionLabel(
                        text: accountService.isPollingMatch ? (english ? L("Checking …") : "Prüfe …") : (english ? L("Check result") : "Ergebnis prüfen"),
                        glyph: .reload
                    )
                }
                .buttonStyle(.plain)
                Button {
                    accountService.disconnectActiveAccount()
                    onEloUpdated()
                } label: { ActionLabel(text: english ? L("Disconnect") : "Trennen") }
                    .buttonStyle(.plain)
            }
        }
        .slesCard(cornerRadius: 22, padding: 14)
    }

    private var connect: some View {
        VStack(alignment: .leading, spacing: 12) {
            Caps(text: accountService.activeAccount == nil ? (english ? L("Your player tag") : "Dein Spieler-Tag") : (english ? L("Another account") : "Weiterer Account"))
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
            Text(english ? L("Shows your Elo per result and marks your power 11 brawlers.") : "Zeigt dein Elo je Ergebnis und markiert deine Power-11-Brawler.")
                .font(.sles(12.5))
                .foregroundStyle(SlesdraftsTheme.textMuted)
                .fixedSize(horizontal: false, vertical: true)
        }
        .slesCard(cornerRadius: 22, padding: 14)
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
        .slesCard(cornerRadius: 22, padding: 14)
    }
}

// MARK: - Recent drafts

struct DraftHistorySheet: View {
    @ObservedObject var archiveStore: DraftArchiveStore
    @ObservedObject var accountService: AccountEloService
    var english: Bool = false
    let onLoadDraft: (SavedDraftRecord) -> Void

    @State private var copiedDraftID: String?
    @State private var asksToClear = false

    var body: some View {
        SlesSheet(title: english ? L("Recent drafts") : "Letzte Drafts", done: english ? L("Done") : "Fertig") {
            if archiveStore.savedDrafts.isEmpty {
                VStack(spacing: 10) {
                    GlyphIcon(glyph: .history, size: 34, color: SlesdraftsTheme.textMuted)
                    Text(english ? L("No drafts yet") : "Noch keine Drafts").font(.sles(18, .bold)).foregroundStyle(SlesdraftsTheme.textPrimary)
                    Text(english ? L("Finished drafts are saved here.") : "Fertige Drafts landen hier.").font(.sles(14)).foregroundStyle(SlesdraftsTheme.textSecondary)
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else {
                ScrollView {
                    LazyVStack(spacing: 12) {
                        summary
                        if let acc = accountService.activeAccount, let elo = acc.rankedElo { session(acc.name, elo) }
                        ForEach(archiveStore.savedDrafts) { card($0) }
                        Button { asksToClear = true } label: { ActionLabel(text: english ? L("Delete all") : "Alle löschen") }
                            .buttonStyle(.plain)
                    }
                    .padding(.horizontal, 12)
                    .padding(.bottom, 24)
                }
            }
        }
        .confirmationDialog(english ? L("Delete all saved drafts?") : "Alle gespeicherten Drafts löschen?", isPresented: $asksToClear, titleVisibility: .visible) {
            Button(english ? L("Delete all") : "Alle löschen", role: .destructive) { archiveStore.clearHistory() }
        }
    }

    private var summary: some View {
        let drafts = archiveStore.savedDrafts
        let ahead = drafts.filter { $0.blueWinPercent >= 50 }.count
        let acc = drafts.compactMap(\.blueAccuracy)
        return HStack(spacing: 8) {
            stat("Drafts", "\(drafts.count)")
            stat(english ? L("Ahead") : "Im Vorteil", "\(Int((Double(ahead) / Double(max(1, drafts.count)) * 100).rounded())) %")
            stat(english ? L("Accuracy") : "Genauigkeit", acc.isEmpty ? "–" : "\(Int((Double(acc.reduce(0, +)) / Double(acc.count)).rounded())) %")
        }
        .slesCard(cornerRadius: 22, padding: 14)
    }

    private func stat(_ title: String, _ value: String) -> some View {
        VStack(alignment: .leading, spacing: 3) {
            Text(value).font(.sles(24, .heavy)).tracking(-0.7).monospacedDigit().foregroundStyle(SlesdraftsTheme.textPrimary)
            Text(title).font(.sles(12.5)).foregroundStyle(SlesdraftsTheme.textMuted).lineLimit(1).minimumScaleFactor(0.8)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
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
        .slesCard(cornerRadius: 22, padding: 14)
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
                Button { archiveStore.deleteDraft(id: record.id) } label: { SquareLabel(glyph: .close, size: 42) }
                    .buttonStyle(.plain)
                    .accessibilityLabel(english ? L("Delete draft") : "Draft löschen")
            }
        }
        .slesCard(cornerRadius: 22, padding: 14)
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
