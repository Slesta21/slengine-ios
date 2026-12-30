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
    var mostPlayed: [String] = []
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
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        if !mostPlayed.isEmpty {
                            SlesPill(text: english ? L("My top \(mostPlayed.count) by trophies") : "Meine Top \(mostPlayed.count) nach Trophäen", selected: false) {
                                selectedKeys = mostPlayed.sorted()
                            }
                        }
                        if !ownedP11Keys.isEmpty {
                            SlesPill(text: english ? L("All Power 11 (\(ownedP11Keys.count))") : "Alle Power 11 (\(ownedP11Keys.count))", selected: false) {
                                selectedKeys = Array(ownedP11Keys).sorted()
                            }
                        }
                        if !selectedKeys.isEmpty {
                            SlesPill(text: english ? L("Remove all (\(selectedKeys.count))") : "Alle entfernen (\(selectedKeys.count))", selected: false) { selectedKeys = [] }
                        }
                    }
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
                                        .overlay(alignment: .bottomLeading) {
                                            if ownedP11Keys.contains(info.key) {
                                                Text("P11")
                                                    .font(.sles(9.5, .bold))
                                                    .foregroundStyle(SlesdraftsTheme.textPrimary)
                                                    .padding(.horizontal, 4)
                                                    .padding(.vertical, 2)
                                                    .background(RoundedRectangle(cornerRadius: 5, style: .continuous).fill(Color.black.opacity(0.9)))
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
    @State private var refreshFailed = false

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
                    sub: english ? L("With your player tag, Slengine can suggest only what you really play.") : "Mit deinem Spieler-Tag schlägt die Slengine auf Wunsch nur vor, was du wirklich spielst."
                )
                connect(first: true)
            }
            poolCard
            VStack(spacing: 0) {
                brawlerRow(english ? L("Favorites") : "Favoriten", english ? L("For “Only favorites”") : "Für „Nur Favoriten“", viewModel.settings.favoriteBrawlerKeys) { choosing = .favorites }
                Hairline()
                brawlerRow(english ? L("Comfort brawlers") : "Komfort-Brawler", english ? L("Graded more gently") : "Zählen bei der Pick-Note milder", archiveStore.comfortBrawlerKeys.sorted()) { choosing = .comfort }
            }
            .slesCard(cornerRadius: 20, padding: 0)
            if accountService.savedAccounts.count > 1 { saved }
            if accountService.activeAccount != nil {
                VStack(alignment: .leading, spacing: 10) {
                    GroupTitle(text: english ? L("Another account") : "Weiterer Account")
                    connect(first: false)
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
                    ownedP11Keys: viewModel.ownedP11Keys, mostPlayed: accountService.activeAccount?.mostPlayed(12) ?? [], english: english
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
                Text(freshness(acc)).font(.sles(13)).foregroundStyle(refreshFailed ? SlesdraftsTheme.red : SlesdraftsTheme.textMuted)
            }
            Spacer(minLength: 0)
            Button {
                guard !accountService.isConnecting else { return }
                Task {
                    refreshFailed = !(await accountService.refreshActiveAccount())
                    onEloUpdated()
                }
            } label: { SquareLabel(glyph: .reload) }
                .buttonStyle(.plain)
                .accessibilityLabel(english ? L("Refresh") : "Aktualisieren")
        }
        .padding(.horizontal, 4)
    }

    private func freshness(_ acc: ConnectedAccount) -> String {
        if accountService.isConnecting { return english ? L("Loading …") : "Lädt …" }
        if refreshFailed { return english ? L("Could not refresh") : "Aktualisieren hat nicht geklappt" }
        let hours = max(0, Int((Date().timeIntervalSince1970 - acc.updatedAt) / 3600))
        if hours < 1 { return english ? L("Just updated") : "Gerade aktualisiert" }
        if hours < 48 { return english ? L("Updated \(hours) h ago") : "Vor \(hours) Std. aktualisiert" }
        return english ? L("Updated \(hours / 24) days ago") : "Vor \(hours / 24) Tagen aktualisiert"
    }

    /// What Slengine may suggest for the player's own pick, with the brawlers that are left at once below it.
    private var poolCard: some View {
        let p11 = viewModel.readyKeys
        let favs = viewModel.favoriteBrawlerKeys
        let pool = PickPool.of(viewModel.engineSettings, p11Keys: p11, favoriteKeys: favs)
        let cups = accountService.activeAccount?.brawlerTrophies ?? [:]
        let first = (pool?.keys ?? []).sorted { (cups[$0] ?? 0) != (cups[$1] ?? 0) ? (cups[$0] ?? 0) > (cups[$1] ?? 0) : $0 < $1 }.prefix(5)
        return VStack(alignment: .leading, spacing: 14) {
            GroupTitle(text: english ? L("Suggestions for your pick") : "Vorschläge für deinen Pick")
            if let gear = accountService.activeAccount?.gear, !gear.powers.isEmpty {
                SwitchLine(title: english ? L("Only Power 11") : "Nur Power 11", isOn: Binding(get: { viewModel.settings.onlyPower11 }, set: { _ in viewModel.toggleOnlyPower11() }))
                mustHave(gear)
            }
            SwitchLine(title: english ? L("Only favorites") : "Nur Favoriten", isOn: Binding(get: { viewModel.settings.onlyFavorites && !favs.isEmpty }, set: { on in
                if viewModel.settings.onlyFavorites != on { viewModel.toggleOnlyFavorites() }
                // Nothing chosen yet: a switch that does nothing would only confuse.
                if on && favs.isEmpty { choosing = .favorites }
            }))
            Hairline()
            HStack(spacing: 12) {
                Text(poolText(pool))
                    .font(.sles(13))
                    .foregroundStyle(pool?.keys.isEmpty == true ? SlesdraftsTheme.red : SlesdraftsTheme.textSecondary)
                    .fixedSize(horizontal: false, vertical: true)
                Spacer(minLength: 0)
                HStack(spacing: -8) {
                    ForEach(Array(first), id: \.self) { BrawlerPortraitView(brawlerKey: $0, size: 32, cornerRadius: 10, borderColor: SlesdraftsTheme.surface, borderWidth: 2) }
                }
            }
            .frame(minHeight: 32)
        }
        .slesCard(cornerRadius: 20, padding: 14)
    }

    /// Only brawlers on which the player owns all of this are suggested. Each tile is on or off, the Buffies are counted.
    @ViewBuilder private func mustHave(_ gear: OwnedGear) -> some View {
        let needs = viewModel.settings.needs
        if !gear.missing.isEmpty || !gear.buffies.isEmpty {
            VStack(alignment: .leading, spacing: 10) {
                HStack {
                    Text(english ? L("Must have") : "Muss haben").font(.sles(15, .bold)).foregroundStyle(SlesdraftsTheme.textPrimary)
                    Spacer(minLength: 8)
                    if needs.any {
                        Button { viewModel.setNeeds { $0 = BuildNeeds() } } label: {
                            Text(english ? L("Any") : "Egal").font(.sles(14)).foregroundStyle(SlesdraftsTheme.textSecondary).padding(.horizontal, 10).padding(.vertical, 6).contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                    }
                }
                .frame(minHeight: 32)
                if !gear.missing.isEmpty {
                    HStack(spacing: 8) {
                        needTile("gadget", "Gadget", needs.gadget) { viewModel.setNeeds { $0.gadget.toggle() } }
                        needTile("starpower", "Star Power", needs.starPower) { viewModel.setNeeds { $0.starPower.toggle() } }
                        needTile("hypercharge", "Hypercharge", needs.hypercharge) { viewModel.setNeeds { $0.hypercharge.toggle() } }
                    }
                }
                if !gear.buffies.isEmpty {
                    HStack(spacing: 12) {
                        Text(verbatim: "Buffies").font(.sles(14)).foregroundStyle(SlesdraftsTheme.textSecondary)
                        SlesSegmented(options: ["0+", "1+", "2+", english ? L("All 3") : "Alle 3"], selected: needs.buffies, height: 40) { n in viewModel.setNeeds { $0.buffies = n } }
                    }
                }
            }
        }
    }

    private func needTile(_ picture: String, _ label: String, _ on: Bool, _ action: @escaping () -> Void) -> some View {
        let shape = RoundedRectangle(cornerRadius: 12, style: .continuous)
        return Button(action: action) {
            VStack(spacing: 5) {
                AsyncImage(url: URL(string: "https://slesdrafts.com/img/icons/\(picture).png")) { $0.resizable().scaledToFit() } placeholder: { Color.clear }
                    .frame(width: 26, height: 26)
                Text(verbatim: label).font(.sles(12.5, .bold)).foregroundStyle(on ? SlesdraftsTheme.background : SlesdraftsTheme.textPrimary).lineLimit(1).minimumScaleFactor(0.7)
            }
            .padding(.horizontal, 4)
            .padding(.vertical, 10)
            .frame(maxWidth: .infinity)
            .background(shape.fill(on ? SlesdraftsTheme.textPrimary : SlesdraftsTheme.surfaceElevated))
            .contentShape(shape)
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(on ? .isSelected : [])
    }

    private func poolText(_ pool: PickPool?) -> String {
        guard let pool else { return english ? L("All brawlers to choose from. Teammates and enemies always use all of them.") : "Alle Brawler zur Wahl. Bei Mates und Gegnern zählen immer alle." }
        if pool.keys.isEmpty {
            if pool.favorites { return english ? L("None of your favorites fits these filters.") : "Keiner deiner Favoriten passt zu diesen Filtern." }
            return english ? L("None of your brawlers has all of this.") : "Keiner deiner Brawler hat das alles."
        }
        if pool.keys.count == 1 { return english ? L("One brawler to choose from") : "1 Brawler zur Wahl" }
        return english ? L("\(pool.keys.count) brawlers to choose from") : "\(pool.keys.count) Brawler zur Wahl"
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
            if let elo = accountService.shownEloEstimate {
                Caps(text: elo.isFromLobby ? (english ? L("Elo in this lobby") : "Elo in dieser Lobby") : (english ? L("Elo, exact after game 1") : "Elo, genau nach Spiel 1"))
                if elo.rough { Text(english ? L("inaccurate") : "ungenau").font(.sles(13)).foregroundStyle(SlesdraftsTheme.textSecondary) }
                HStack(spacing: 8) {
                    ForEach(elo.ends, id: \.index) { e in
                        let d = e.elo ?? 0
                        VStack(spacing: 3) {
                            Text(e.label).font(.sles(12)).foregroundStyle(SlesdraftsTheme.textMuted)
                            Text(e.eloText ?? "").font(.sles(18, .heavy)).monospacedDigit().foregroundStyle(d >= 0 ? SlesdraftsTheme.green : SlesdraftsTheme.red)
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

    private func connectNow(_ tag: String) {
        guard !accountService.isConnecting else { return }
        Task {
            await accountService.connect(rawTag: tag)
            onEloUpdated()
            if accountService.connectionError == nil {
                tagInput = ""
                refreshFailed = false
            }
        }
    }

    private func connect(first: Bool) -> some View {
        let ready = PlayerTag.isValid(PlayerTag.clean(tagInput)) && !accountService.isConnecting
        return VStack(alignment: .leading, spacing: 14) {
            HStack(spacing: 8) {
                TextField("#2PP8Y9QR", text: $tagInput)
                    .textInputAutocapitalization(.characters)
                    .autocorrectionDisabled(true)
                    .submitLabel(.go)
                    .onSubmit { if ready { connectNow(tagInput) } }
                    .onChange(of: tagInput) { _, _ in accountService.connectionError = nil }
                    .font(.sles(17, .bold))
                    .foregroundStyle(SlesdraftsTheme.textPrimary)
                    .padding(.horizontal, 14)
                    .frame(height: 50)
                    .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(SlesdraftsTheme.surfaceElevated))
                    .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).strokeBorder(SlesdraftsTheme.hairlineStrong, lineWidth: 1))
                // A pasted tag is complete, so it connects at once.
                Button {
                    let tag = PlayerTag.clean(UIPasteboard.general.string ?? "")
                    if PlayerTag.isValid(tag) { connectNow(tag) } else { accountService.connectionError = .emptyClipboard }
                } label: { ActionLabel(text: english ? L("Paste") : "Einfügen").fixedSize() }
                    .buttonStyle(.plain)
            }
            Text(accountService.connectionError?.text(english: english) ?? (english ? L("Your tag is on your Brawl Stars profile, below your name. Copy and paste it, or type it in.") : "Dein Tag steht in Brawl Stars im Profil unter deinem Namen. Kopieren und einfügen oder eintippen."))
                .font(.sles(13))
                .foregroundStyle(accountService.connectionError == nil ? SlesdraftsTheme.textSecondary : SlesdraftsTheme.red)
                .fixedSize(horizontal: false, vertical: true)
            Button { connectNow(tagInput) } label: {
                ActionLabel(text: accountService.isConnecting ? (english ? L("Connecting …") : "Verbinde …") : (english ? L("Connect") : "Verbinden"), primary: true)
            }
            .buttonStyle(.plain)
            .disabled(!ready)
            .opacity(ready || accountService.isConnecting ? 1 : 0.45)
            if first {
                Hairline()
                gain(.check, english ? L("Only Power 11 suggestions if you like") : "Nur Vorschläge mit Power 11, wenn du willst")
                gain(.person, english ? L("Finds your slot in the draft") : "Erkennt deinen Platz im Draft")
                gain(.swords, english ? L("Shows how much Elo is at stake") : "Zeigt, wie viel Elo auf dem Spiel steht")
            }
        }
        .slesCard(cornerRadius: 20, padding: 16)
    }

    private func gain(_ glyph: Glyph, _ text: String) -> some View {
        HStack(spacing: 12) {
            GlyphIcon(glyph: glyph, size: 20, color: SlesdraftsTheme.textSecondary)
            Text(text).font(.sles(14)).foregroundStyle(SlesdraftsTheme.textPrimary).fixedSize(horizontal: false, vertical: true)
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

/// The analysis on slesdrafts.com. Nothing leaves the phone before the first tap on the button.
struct WebAnalysisCard: View {
    @ObservedObject var web: WebDrafts
    let connected: Bool
    let onConnect: () -> Void
    @Environment(\.slesEnglish) private var en
    @Environment(\.openURL) private var openURL
    @State private var busy = false
    @State private var note: String?

    private var failed: String { en ? L("That did not work. Try again in a moment.") : "Hat nicht geklappt. Versuch es gleich nochmal." }

    private var text: String {
        if !connected {
            return en ? L("Connect your profile to see on slesdrafts.com which pick costs you chance.") : "Verbinde dein Profil, dann siehst du auf slesdrafts.com, welcher Pick dich Chance kostet."
        }
        if web.on {
            return en ? L("New drafts Slengine reads live are added by themselves.") : "Neue Drafts, die Slengine live mitliest, kommen von selbst dazu."
        }
        return en ? L("See on slesdrafts.com which pick costs you chance. For this, the drafts Slengine reads live are stored on our server.")
            : "Sieh auf slesdrafts.com, welcher Pick dich Chance kostet. Die Drafts, die Slengine live mitliest, werden dafür auf unserem Server gespeichert."
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(en ? L("Draft analysis") : "Draft-Analyse").font(.sles(20, .heavy)).foregroundStyle(SlesdraftsTheme.textPrimary)
            Text(text).font(.sles(14)).foregroundStyle(SlesdraftsTheme.textSecondary).fixedSize(horizontal: false, vertical: true)
            if connected {
                Button {
                    busy = true
                    Task {
                        let url = await web.open()
                        note = url == nil ? failed : nil
                        busy = false
                        if let url { openURL(url) }
                    }
                } label: { ActionLabel(text: en ? L("See analysis") : "Analyse ansehen", primary: true) }
                    .buttonStyle(.plain)
                    .disabled(busy)
            } else {
                Button(action: onConnect) { ActionLabel(text: en ? L("Connect") : "Verbinden") }.buttonStyle(.plain)
            }
            if web.on || note != nil {
                Button {
                    busy = true
                    Task {
                        note = await web.off() ? (en ? L("Deleted") : "Gelöscht") : failed
                        busy = false
                    }
                } label: {
                    Text(note ?? (en ? L("Turn analysis off and delete drafts") : "Analyse ausschalten und Drafts löschen")).font(.sles(13, .bold)).foregroundStyle(SlesdraftsTheme.textSecondary)
                }
                .buttonStyle(.plain)
                .disabled(!web.on || busy)
            }
        }
        .slesCard(cornerRadius: 20, padding: 14)
    }
}

struct HistoryPage: View {
    @ObservedObject var archiveStore: DraftArchiveStore
    @ObservedObject var accountService: AccountEloService
    let webDrafts: WebDrafts
    let onConnect: () -> Void
    @Environment(\.slesEnglish) private var english
    let onExample: () -> Void
    let onLoadDraft: (SavedDraftRecord) -> Void

    @State private var copiedDraftID: String?
    @State private var asksToClear = false

    init(archiveStore: DraftArchiveStore, accountService: AccountEloService, webDrafts: WebDrafts, onConnect: @escaping () -> Void, onExample: @escaping () -> Void, onOpen: @escaping (SavedDraftRecord) -> Void) {
        self.archiveStore = archiveStore
        self.webDrafts = webDrafts
        self.onConnect = onConnect
        self.accountService = accountService
        self.onExample = onExample
        onLoadDraft = onOpen
    }

    var body: some View {
        LazyVStack(alignment: .leading, spacing: 14) {
            let empty = archiveStore.savedDrafts.isEmpty
            PageTitle(text: english ? L("Recent drafts") : "Letzte Drafts", sub: empty ? (english ? L("Finished drafts are saved here.") : "Fertige Drafts landen hier.") : nil)
            WebAnalysisCard(web: webDrafts, connected: accountService.activeAccount != nil, onConnect: onConnect)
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
