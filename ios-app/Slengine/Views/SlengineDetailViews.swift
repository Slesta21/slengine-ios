import SwiftUI
import UIKit

// MARK: - 7) Engine Settings Sheet (Profiles, Model, Factors, Ranks, DE/EN)

struct EngineSettingsSheet: View {
    @Binding var settings: SlengineSettings
    var referenceCount: Int = 0
    var ownedP11Keys: Set<String> = []
    var onRefreshCatalogs: (() -> Void)? = nil
    let onApply: () -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var showingFavoritesPicker: Bool = false

    private let rankNamesDE = ["Egal", "Bronze", "Silber", "Gold", "Diamant", "Mythisch", "Legendär", "Pro"]
    private let rankNamesEN = ["Any", "Bronze", "Silver", "Gold", "Diamond", "Mythic", "Legendary", "Pro"]

    var body: some View {
        NavigationStack {
            ZStack {
                SlesdraftsTheme.background.ignoresSafeArea()

                ScrollView {
                    VStack(alignment: .leading, spacing: 16) {
                        // Language Toggle
                        sectionCard(title: settings.english ? "LANGUAGE" : "SPRACHE") {
                            HStack(spacing: 8) {
                                optionPill(title: "Deutsch", selected: !settings.english) {
                                    settings.english = false
                                }
                                optionPill(title: "English", selected: settings.english) {
                                    settings.english = true
                                }
                            }
                        }

                        // Model Toggle (Mix vs Pro) + Only Power 11 filter
                        sectionCard(title: settings.english ? "ENGINE MODEL & FILTER" : "SLENGINE-MODELL & FILTER") {
                            VStack(spacing: 10) {
                                HStack(spacing: 8) {
                                    ForEach(SlengineModelKind.allCases) { kind in
                                        optionPill(
                                            title: kind.title(english: settings.english),
                                            selected: settings.model == kind
                                        ) {
                                            settings.model = kind
                                        }
                                    }
                                }
                                factorToggle(
                                    settings.english ? "Only Power 11 (connected account)" : "Nur Power 11 (verbundener Account)",
                                    isOn: $settings.onlyPower11
                                )
                                factorToggle(
                                    settings.english ? "Only Favorite Brawlers (on your pick)" : "Nur Favoriten-Brawler (bei deinem Pick)",
                                    isOn: $settings.onlyFavorites
                                )
                                Button {
                                    showingFavoritesPicker = true
                                } label: {
                                    HStack(spacing: 8) {
                                        Image(systemName: "star.fill")
                                            .font(.sles(13, .bold))
                                            .foregroundStyle(SlesdraftsTheme.yellow)
                                        Text(
                                            settings.english
                                                ? "Choose Favorite Brawlers (\(settings.favoriteBrawlerKeys.count))"
                                                : "Favoriten-Brawler wählen (\(settings.favoriteBrawlerKeys.count))"
                                        )
                                        .font(.sles(13, .bold))
                                        .foregroundStyle(SlesdraftsTheme.textPrimary)
                                        Spacer()
                                        Image(systemName: "chevron.right")
                                            .font(.sles(11, .semibold))
                                            .foregroundStyle(SlesdraftsTheme.textMuted)
                                    }
                                    .padding(.horizontal, 12)
                                    .padding(.vertical, 10)
                                    .background(SlesdraftsTheme.surface)
                                    .clipShape(RoundedRectangle(cornerRadius: 11, style: .continuous))
                                    .overlay(
                                        RoundedRectangle(cornerRadius: 11, style: .continuous)
                                            .stroke(SlesdraftsTheme.hairline, lineWidth: 1)
                                    )
                                }
                                .buttonStyle(.plain)
                                factorToggle(
                                    settings.english ? "Voice Callouts (Live pick audio)" : "Sprach-Ansage (Live-Tipps vorlesen)",
                                    isOn: $settings.voiceCallouts
                                )
                            }
                        }

                        // 6 Slengine Profiles (`S.stil`)
                        sectionCard(title: settings.english ? "PLAYSTYLE PROFILE" : "SLENGINE-STIL") {
                            LazyVGrid(columns: [GridItem(.flexible()), GridItem(.flexible()), GridItem(.flexible())], spacing: 8) {
                                ForEach(SlengineStyle.allCases) { style in
                                    optionPill(
                                        title: style.title(english: settings.english),
                                        selected: settings.style == style
                                    ) {
                                        settings.style = style
                                    }
                                }
                            }
                        }

                        // 6 Model Factors (`S.fak`)
                        sectionCard(title: settings.english ? "ACTIVE FACTORS" : "AKTIVE FAKTOREN") {
                            VStack(spacing: 8) {
                                factorToggle(settings.english ? "Map strength" : "Map-Stärke", isOn: $settings.factors.map)
                                factorToggle(settings.english ? "Counters" : "Konter", isOn: $settings.factors.con)
                                factorToggle(settings.english ? "Synergies" : "Synergien", isOn: $settings.factors.syn)
                                factorToggle(settings.english ? "Pick order" : "Pick-Reihenfolge", isOn: $settings.factors.pick)
                                factorToggle(settings.english ? "Bans" : "Bans", isOn: $settings.factors.ban)
                                factorToggle(settings.english ? "Last-Pick risk" : "Last-Pick-Risiko", isOn: $settings.factors.risk)
                            }
                        }

                        // Team Ranks (`ra` / `rb`)
                        sectionCard(title: settings.english ? "TEAM RANKS (OPTIONAL)" : "TEAM-RÄNGE (OPTIONAL)") {
                            VStack(spacing: 10) {
                                rankPickerRow(
                                    label: settings.english ? "Blue Rank" : "Rang Blau",
                                    accent: SlesdraftsTheme.blue,
                                    selection: $settings.rankBlue
                                )
                                rankPickerRow(
                                    label: settings.english ? "Red Rank" : "Rang Rot",
                                    accent: SlesdraftsTheme.red,
                                    selection: $settings.rankRed
                                )
                            }
                        }

                        if let onRefresh = onRefreshCatalogs {
                            sectionCard(title: settings.english ? "VISION PATTERNS" : "BILDERKENNUNGS-MUSTER") {
                                HStack {
                                    Text(settings.english
                                         ? "\(referenceCount) patterns loaded (sle-ref + bans)"
                                         : "\(referenceCount) Muster geladen (sle-ref + Bans)")
                                        .font(.sles(12.5, .medium))
                                        .foregroundStyle(SlesdraftsTheme.textSecondary)
                                    Spacer()
                                    Button(action: onRefresh) {
                                        Text(settings.english ? "Refresh" : "Neu laden")
                                            .font(.sles(12, .bold))
                                            .foregroundStyle(Color.black)
                                            .padding(.horizontal, 11)
                                            .padding(.vertical, 6)
                                            .background(SlesdraftsTheme.textPrimary)
                                            .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))
                                    }
                                    .buttonStyle(.plain)
                                }
                            }
                        }
                    }
                    .padding(16)
                }
            }
            .navigationTitle(settings.english ? "Slengine Settings" : "Slengine-Einstellungen")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button(settings.english ? "Apply" : "Fertig") {
                        onApply()
                        dismiss()
                    }
                    .fontWeight(.bold)
                }
            }
            .sheet(isPresented: $showingFavoritesPicker) {
                FavoriteBrawlersSheet(
                    selectedKeys: $settings.favoriteBrawlerKeys,
                    ownedP11Keys: ownedP11Keys,
                    english: settings.english
                )
            }
        }
        .preferredColorScheme(.dark)
    }

    private func sectionCard<Content: View>(title: String, @ViewBuilder content: () -> Content) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(title)
                .font(.sles(10.5, .bold))
                .tracking(0.9)
                .foregroundStyle(SlesdraftsTheme.textMuted)
            content()
        }
        .slesCard(cornerRadius: 14, padding: 14)
    }

    private func optionPill(title: String, selected: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title)
                .font(.sles(12.5, .bold))
                .foregroundStyle(selected ? Color.black : SlesdraftsTheme.textPrimary)
                .frame(maxWidth: .infinity)
                .frame(height: 36)
                .background(selected ? SlesdraftsTheme.textPrimary : SlesdraftsTheme.surfaceElevated)
                .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                .overlay(
                    RoundedRectangle(cornerRadius: 10, style: .continuous)
                        .stroke(selected ? Color.clear : SlesdraftsTheme.hairline, lineWidth: 1)
                )
        }
        .buttonStyle(.plain)
    }

    private func factorToggle(_ title: String, isOn: Binding<Bool>) -> some View {
        Toggle(isOn: isOn) {
            Text(title)
                .font(.sles(13.5, .semibold))
                .foregroundStyle(SlesdraftsTheme.textPrimary)
        }
        .tint(SlesdraftsTheme.green)
    }

    private func rankPickerRow(label: String, accent: Color, selection: Binding<Int>) -> some View {
        let names = settings.english ? rankNamesEN : rankNamesDE
        return HStack(spacing: 8) {
            Text(label)
                .font(.sles(13.5, .bold))
                .foregroundStyle(accent)
            Spacer()
            if let rankImg = OfficialAssetLoader.shared.rankIcon(for: selection.wrappedValue) {
                Image(uiImage: rankImg)
                    .resizable()
                    .interpolation(.high)
                    .scaledToFit()
                    .frame(width: 22, height: 22)
            }
            Picker(label, selection: selection) {
                ForEach(0..<names.count, id: \.self) { idx in
                    Text(names[idx]).tag(idx)
                }
            }
            .pickerStyle(.menu)
            .tint(SlesdraftsTheme.textPrimary)
        }
    }
}

/// Multi-select Favorite Brawlers picker sheet used when "Nur Favoriten-Brawler" is enabled on your own pick turn!
struct FavoriteBrawlersSheet: View {
    @Binding var selectedKeys: [String]
    var ownedP11Keys: Set<String> = []
    var english: Bool = false

    @Environment(\.dismiss) private var dismiss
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

    private let columns = [
        GridItem(.flexible(), spacing: 10),
        GridItem(.flexible(), spacing: 10),
        GridItem(.flexible(), spacing: 10)
    ]

    var body: some View {
        NavigationStack {
            ZStack {
                SlesdraftsTheme.background.ignoresSafeArea()

                VStack(spacing: 10) {
                    // Quick action bar (Select all P11 / Clear)
                    HStack(spacing: 8) {
                        if !ownedP11Keys.isEmpty {
                            Button {
                                selectedKeys = Array(ownedP11Keys).sorted()
                                UIImpactFeedbackGenerator(style: .light).impactOccurred()
                            } label: {
                                Label(
                                    english ? "Use all P11 (\(ownedP11Keys.count))" : "Alle P11 nehmen (\(ownedP11Keys.count))",
                                    systemImage: "bolt.fill"
                                )
                                .font(.sles(12, .bold))
                                .foregroundStyle(Color.black)
                                .padding(.horizontal, 11)
                                .padding(.vertical, 7)
                                .background(SlesdraftsTheme.green)
                                .clipShape(Capsule())
                            }
                            .buttonStyle(.plain)
                        }

                        if !selectedKeys.isEmpty {
                            Button {
                                selectedKeys = []
                                UIImpactFeedbackGenerator(style: .light).impactOccurred()
                            } label: {
                                Text(english ? "Clear all" : "Alle entfernen")
                                    .font(.sles(12, .bold))
                                    .foregroundStyle(SlesdraftsTheme.red)
                                    .padding(.horizontal, 11)
                                    .padding(.vertical, 7)
                                    .background(SlesdraftsTheme.red.opacity(0.14))
                                    .clipShape(Capsule())
                            }
                            .buttonStyle(.plain)
                        }
                        Spacer()
                    }
                    .padding(.horizontal, 16)
                    .padding(.top, 4)

                    ScrollView {
                        LazyVGrid(columns: columns, spacing: 10) {
                            ForEach(filteredBrawlers) { info in
                                let isSelected = selectedSet.contains(info.key)
                                let isP11 = ownedP11Keys.contains(info.key)
                                Button {
                                    toggle(info.key)
                                } label: {
                                    VStack(spacing: 6) {
                                        ZStack(alignment: .topTrailing) {
                                            BrawlerPortraitView(
                                                brawlerKey: info.key,
                                                size: 66,
                                                cornerRadius: 14,
                                                borderColor: isSelected ? SlesdraftsTheme.yellow : SlesdraftsTheme.hairline
                                            )
                                            if isSelected {
                                                Image(systemName: "star.fill")
                                                    .font(.sles(12, .black))
                                                    .foregroundStyle(Color.black)
                                                    .padding(4)
                                                    .background(SlesdraftsTheme.yellow)
                                                    .clipShape(Circle())
                                                    .offset(x: 4, y: -4)
                                            }
                                        }
                                        HStack(spacing: 3) {
                                            Text(info.displayName)
                                                .font(.sles(12, .bold))
                                                .foregroundStyle(isSelected ? SlesdraftsTheme.yellow : SlesdraftsTheme.textPrimary)
                                                .lineLimit(1)
                                            if isP11 {
                                                Text("P11")
                                                    .font(.sles(8.5, .black))
                                                    .foregroundStyle(Color.black)
                                                    .padding(.horizontal, 3.5)
                                                    .padding(.vertical, 1)
                                                    .background(SlesdraftsTheme.green)
                                                    .clipShape(RoundedRectangle(cornerRadius: 3))
                                            }
                                        }
                                    }
                                    .frame(maxWidth: .infinity)
                                    .padding(.vertical, 9)
                                    .padding(.horizontal, 6)
                                    .background(isSelected ? SlesdraftsTheme.yellow.opacity(0.12) : SlesdraftsTheme.surfaceElevated)
                                    .clipShape(RoundedRectangle(cornerRadius: 13, style: .continuous))
                                    .overlay(
                                        RoundedRectangle(cornerRadius: 13, style: .continuous)
                                            .stroke(isSelected ? SlesdraftsTheme.yellow.opacity(0.65) : SlesdraftsTheme.hairline, lineWidth: 1)
                                    )
                                }
                                .buttonStyle(.plain)
                            }
                        }
                        .padding(.horizontal, 16)
                        .padding(.bottom, 20)
                    }
                }
            }
            .searchable(text: $query, prompt: english ? "Search brawler…" : "Brawler suchen…")
            .navigationTitle(english ? "Favorite Brawlers (\(selectedKeys.count))" : "Favoriten (\(selectedKeys.count))")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button(english ? "Done" : "Fertig") {
                        dismiss()
                    }
                    .fontWeight(.bold)
                }
            }
        }
        .preferredColorScheme(.dark)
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

// MARK: - 8) Brawl Stars Account Connection & Ranked ELO Sheet (`bs-player` + `bs-draft`)

struct AccountConnectSheet: View {
    @ObservedObject var accountService: AccountEloService
    let currentDraft: DraftSnapshot
    var english: Bool = false
    let onEloUpdated: () -> Void

    @Environment(\.dismiss) private var dismiss
    @State private var tagInput: String = ""

    var body: some View {
        NavigationStack {
            ZStack {
                SlesdraftsTheme.background.ignoresSafeArea()

                ScrollView {
                    VStack(alignment: .leading, spacing: 16) {
                        // Active Account Summary
                        if let acc = accountService.activeAccount {
                            VStack(alignment: .leading, spacing: 12) {
                                HStack(spacing: 12) {
                                    if let rankImg = OfficialAssetLoader.shared.rankIcon(for: acc.rankIconIndex) {
                                        Image(uiImage: rankImg)
                                            .resizable()
                                            .interpolation(.high)
                                            .scaledToFit()
                                            .frame(width: 42, height: 42)
                                    }
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(acc.name)
                                            .font(.sles(19, .black))
                                            .foregroundStyle(SlesdraftsTheme.textPrimary)
                                        Text("\(acc.displayTag) · \(acc.trophies) Trophäen")
                                            .font(.sles(12, .semibold))
                                            .monospacedDigit()
                                            .foregroundStyle(SlesdraftsTheme.textSecondary)
                                    }
                                    Spacer()
                                    if let elo = acc.rankedElo {
                                        VStack(alignment: .trailing, spacing: 1) {
                                            Text("\(elo)")
                                                .font(.sles(22, .black))
                                                .monospacedDigit()
                                                .foregroundStyle(SlesdraftsTheme.green)
                                            Text("ELO")
                                                .font(.sles(10, .bold))
                                                .foregroundStyle(SlesdraftsTheme.textMuted)
                                        }
                                    }
                                }

                                if let elo = accountService.lobbyEloEstimate {
                                    VStack(alignment: .leading, spacing: 6) {
                                        Text(elo.isFromLobby
                                             ? (english ? "CURRENT LOBBY ELO STAKES" : "AKTUELLE LOBBY-ELO-SCHÄTZUNG")
                                             : (english ? "ESTIMATED ELO (EXACT AFTER GAME 1)" : "ELO-SCHÄTZUNG (GENAU NACH SPIEL 1)"))
                                            .font(.sles(10, .bold))
                                            .tracking(0.8)
                                            .foregroundStyle(elo.isFromLobby ? SlesdraftsTheme.green : SlesdraftsTheme.textMuted)

                                        HStack(spacing: 8) {
                                            ForEach(0..<4, id: \.self) { i in
                                                let d = elo.values[i]
                                                VStack(spacing: 2) {
                                                    Text(Bo3SetDistribution.labels[i])
                                                        .font(.sles(11, .bold))
                                                        .foregroundStyle(SlesdraftsTheme.textSecondary)
                                                    Text(RankedEloEstimate.formatDelta(d))
                                                        .font(.sles(16, .black))
                                                        .monospacedDigit()
                                                        .foregroundStyle(d >= 0 ? SlesdraftsTheme.green : SlesdraftsTheme.red)
                                                }
                                                .frame(maxWidth: .infinity)
                                                .padding(.vertical, 8)
                                                .background(SlesdraftsTheme.surfaceElevated)
                                                .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                                            }
                                        }
                                    }
                                }

                                if let status = accountService.matchStatusText {
                                    Text(status)
                                        .font(.sles(12, .medium))
                                        .foregroundStyle(SlesdraftsTheme.textSecondary)
                                }

                                HStack(spacing: 8) {
                                    Button {
                                        accountService.checkMatchNow(draft: currentDraft, onUpdate: onEloUpdated)
                                    } label: {
                                        HStack(spacing: 6) {
                                            if accountService.isPollingMatch {
                                                ProgressView().scaleEffect(0.75).tint(Color.black)
                                            } else {
                                                Image(systemName: "arrow.clockwise")
                                                    .font(.sles(12, .bold))
                                            }
                                            Text(english ? "Check After Game" : "Nach Spiel Elo prüfen")
                                                .font(.sles(13, .bold))
                                        }
                                        .foregroundStyle(Color.black)
                                        .frame(maxWidth: .infinity)
                                        .frame(height: 40)
                                        .background(SlesdraftsTheme.textPrimary)
                                        .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                                    }
                                    .buttonStyle(.plain)

                                    Button {
                                        accountService.disconnectActiveAccount()
                                        onEloUpdated()
                                    } label: {
                                        Text(english ? "Disconnect" : "Trennen")
                                            .font(.sles(13, .bold))
                                            .foregroundStyle(SlesdraftsTheme.red)
                                            .frame(height: 40)
                                            .padding(.horizontal, 14)
                                            .background(SlesdraftsTheme.surfaceElevated)
                                            .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                                            .overlay(
                                                RoundedRectangle(cornerRadius: 10, style: .continuous)
                                                    .stroke(SlesdraftsTheme.hairline, lineWidth: 1)
                                            )
                                    }
                                    .buttonStyle(.plain)
                                }
                            }
                            .slesCard(cornerRadius: 16, padding: 14)
                        }

                        // Connect New Account Input
                        VStack(alignment: .leading, spacing: 10) {
                            Text(english ? "CONNECT BRAWL STARS TAG" : "BRAWL-STARS-TAG VERBINDEN")
                                .font(.sles(10.5, .bold))
                                .tracking(0.9)
                                .foregroundStyle(SlesdraftsTheme.textMuted)

                            HStack(spacing: 8) {
                                TextField("#2PP8Y9QR", text: $tagInput)
                                    .textInputAutocapitalization(.characters)
                                    .autocorrectionDisabled(true)
                                    .font(.system(size: 15, weight: .bold, design: .monospaced))
                                    .foregroundStyle(SlesdraftsTheme.textPrimary)
                                    .padding(.horizontal, 12)
                                    .frame(height: 42)
                                    .background(SlesdraftsTheme.surfaceElevated)
                                    .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                                    .overlay(
                                        RoundedRectangle(cornerRadius: 10, style: .continuous)
                                            .stroke(SlesdraftsTheme.hairlineStrong, lineWidth: 1)
                                    )

                                Button {
                                    let tag = tagInput
                                    Task {
                                        await accountService.connect(rawTag: tag)
                                        onEloUpdated()
                                        if accountService.connectionError == nil {
                                            tagInput = ""
                                        }
                                    }
                                } label: {
                                    Group {
                                        if accountService.isConnecting {
                                            ProgressView().tint(Color.black)
                                        } else {
                                            Text(english ? "Connect" : "Verbinden")
                                                .font(.sles(13.5, .bold))
                                        }
                                    }
                                    .foregroundStyle(Color.black)
                                    .frame(width: 104, height: 42)
                                    .background(SlesdraftsTheme.textPrimary)
                                    .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                                }
                                .buttonStyle(.plain)
                                .disabled(accountService.isConnecting)
                            }

                            if let err = accountService.connectionError {
                                Text(err)
                                    .font(.sles(12, .semibold))
                                    .foregroundStyle(SlesdraftsTheme.red)
                            }

                            Text(english
                                 ? "Uses the official Slesdrafts Ranked formula (calibrated on 1,351+ sets) to estimate exact 2:0, 2:1, 1:2, and 0:2 ELO after Game 1."
                                 : "Nutzt die offizielle Slesdrafts-Ranked-Formel (geeicht auf 1.351+ Sätze) für die genaue 2:0 / 2:1 / 1:2 / 0:2 Elo-Schätzung nach Spiel 1.")
                                .font(.sles(11.5))
                                .foregroundStyle(SlesdraftsTheme.textMuted)
                        }
                        .slesCard(cornerRadius: 16, padding: 14)

                        // Saved Accounts 1-Tap Switcher
                        if accountService.savedAccounts.count > 1 {
                            VStack(alignment: .leading, spacing: 8) {
                                Text(english ? "SAVED ACCOUNTS" : "GESPEICHERTE ACCOUNTS")
                                    .font(.sles(10.5, .bold))
                                    .tracking(0.9)
                                    .foregroundStyle(SlesdraftsTheme.textMuted)

                                ForEach(accountService.savedAccounts) { saved in
                                    Button {
                                        accountService.switchAccount(to: saved)
                                        onEloUpdated()
                                    } label: {
                                        HStack {
                                            Text(saved.name)
                                                .font(.sles(14, .bold))
                                                .foregroundStyle(SlesdraftsTheme.textPrimary)
                                            Text(saved.displayTag)
                                                .font(.system(size: 12, design: .monospaced))
                                                .foregroundStyle(SlesdraftsTheme.textMuted)
                                            Spacer()
                                            if let elo = saved.rankedElo {
                                                Text("\(elo) Elo")
                                                    .font(.sles(12, .bold))
                                                    .monospacedDigit()
                                                    .foregroundStyle(SlesdraftsTheme.green)
                                            }
                                            if saved.tag == accountService.activeAccount?.tag {
                                                Image(systemName: "checkmark.circle.fill")
                                                    .foregroundStyle(SlesdraftsTheme.green)
                                            }
                                        }
                                        .padding(11)
                                        .background(SlesdraftsTheme.surfaceElevated)
                                        .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                                    }
                                    .buttonStyle(.plain)
                                }
                            }
                            .slesCard(cornerRadius: 16, padding: 14)
                        }
                    }
                    .padding(16)
                }
            }
            .navigationTitle(english ? "Brawl Stars Account" : "Account & Elo-Schätzung")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button(english ? "Done" : "Fertig") {
                        dismiss()
                    }
                    .fontWeight(.bold)
                }
            }
        }
        .preferredColorScheme(.dark)
    }
}

// MARK: - 9) Completed Draft History Archive Sheet (`Verlauf`, last 30 drafts)

struct DraftHistorySheet: View {
    @ObservedObject var archiveStore: DraftArchiveStore
    @ObservedObject var accountService: AccountEloService
    var english: Bool = false
    let onLoadDraft: (SavedDraftRecord) -> Void

    @Environment(\.dismiss) private var dismiss
    @State private var copiedDraftID: String?

    private static let dateFormatter: DateFormatter = {
        let df = DateFormatter()
        df.dateStyle = .short
        df.timeStyle = .short
        return df
    }()

    var body: some View {
        NavigationStack {
            ZStack {
                SlesdraftsTheme.background.ignoresSafeArea()

                if archiveStore.savedDrafts.isEmpty {
                    VStack(spacing: 10) {
                        Image(systemName: "clock.arrow.circlepath")
                            .font(.sles(32, .semibold))
                            .foregroundStyle(SlesdraftsTheme.textMuted)
                        Text(english ? "No completed drafts yet" : "Noch keine fertigen Drafts")
                            .font(.sles(16, .bold))
                            .foregroundStyle(SlesdraftsTheme.textPrimary)
                        Text(english
                             ? "Finished 6-pick drafts are saved automatically so you can review or reload them anytime."
                             : "Fertige 6-Pick-Drafts werden automatisch gespeichert, damit du sie jederzeit prüfen oder laden kannst.")
                            .font(.sles(13))
                            .foregroundStyle(SlesdraftsTheme.textSecondary)
                            .multilineTextAlignment(.center)
                            .padding(.horizontal, 28)
                    }
                } else {
                    ScrollView {
                        VStack(spacing: 12) {
                            // Official Personal Bilanz Summary (`lvBilanz`) + Ranked Session ELO
                            bilanzSummaryCard
                            if let acc = accountService.activeAccount, let currentElo = acc.rankedElo {
                                sessionEloCard(accountName: acc.name, currentElo: currentElo)
                            }

                            ForEach(archiveStore.savedDrafts) { record in
                                VStack(alignment: .leading, spacing: 10) {
                                    HStack(spacing: 10) {
                                        MapThumbnailView(
                                            mapKey: record.mapKey,
                                            modeHex: GameMode(rawValue: record.modeKey)?.accentHex ?? 0x3ECF8E,
                                            width: 30,
                                            height: 40
                                        )
                                        VStack(alignment: .leading, spacing: 2) {
                                            HStack(spacing: 5) {
                                                OfficialModeIconView(modeKey: record.modeKey, size: 13)
                                                Text(record.mapName)
                                                    .font(.sles(14.5, .bold))
                                                    .foregroundStyle(SlesdraftsTheme.textPrimary)
                                            }
                                            Text(Self.dateFormatter.string(from: Date(timeIntervalSince1970: record.timestamp)))
                                                .font(.sles(11))
                                                .foregroundStyle(SlesdraftsTheme.textMuted)
                                        }
                                        Spacer()
                                        Text("\(record.blueWinPercent)%")
                                            .font(.sles(18, .black))
                                            .monospacedDigit()
                                            .foregroundStyle(record.blueWinPercent >= 50 ? SlesdraftsTheme.blue : SlesdraftsTheme.red)

                                        Button {
                                            archiveStore.deleteDraft(id: record.id)
                                        } label: {
                                            Image(systemName: "trash")
                                                .font(.sles(12, .semibold))
                                                .foregroundStyle(SlesdraftsTheme.textMuted)
                                                .padding(6)
                                        }
                                        .buttonStyle(.plain)
                                    }

                                    HStack(spacing: 8) {
                                        HStack(spacing: 4) {
                                            ForEach(record.bluePicks.prefix(3), id: \.self) { k in
                                                BrawlerPortraitView(brawlerKey: k, size: 32, cornerRadius: 8, borderColor: SlesdraftsTheme.blue.opacity(0.65))
                                            }
                                        }
                                        Text("vs")
                                            .font(.sles(11, .bold))
                                            .foregroundStyle(SlesdraftsTheme.textMuted)
                                        HStack(spacing: 4) {
                                            ForEach(record.redPicks.prefix(3), id: \.self) { k in
                                                BrawlerPortraitView(brawlerKey: k, size: 32, cornerRadius: 8, borderColor: SlesdraftsTheme.red.opacity(0.65))
                                            }
                                        }
                                        Spacer()
                                        Button {
                                            copyDiscordSummary(for: record)
                                        } label: {
                                            Image(systemName: copiedDraftID == record.id ? "checkmark" : "doc.on.doc")
                                                .font(.sles(11.5, .bold))
                                                .foregroundStyle(copiedDraftID == record.id ? SlesdraftsTheme.green : SlesdraftsTheme.textSecondary)
                                                .frame(width: 30, height: 28)
                                                .background(SlesdraftsTheme.surfaceElevated)
                                                .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))
                                        }
                                        .buttonStyle(.plain)

                                        Button {
                                            onLoadDraft(record)
                                        } label: {
                                            Text(english ? "Load" : "Laden")
                                                .font(.sles(12, .bold))
                                                .foregroundStyle(Color.black)
                                                .padding(.horizontal, 11)
                                                .padding(.vertical, 6)
                                                .background(SlesdraftsTheme.textPrimary)
                                                .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))
                                        }
                                        .buttonStyle(.plain)
                                    }

                                    if record.blueAccuracy != nil || record.redAccuracy != nil || record.matchStand != nil || record.matchEloDelta != nil {
                                        HStack(spacing: 8) {
                                            if let stand = record.matchStand {
                                                let won = stand.hasPrefix("2:")
                                                Text(stand)
                                                    .font(.sles(11, .black))
                                                    .monospacedDigit()
                                                    .foregroundStyle(Color.black)
                                                    .padding(.horizontal, 6)
                                                    .padding(.vertical, 2)
                                                    .background(won ? SlesdraftsTheme.green : SlesdraftsTheme.red)
                                                    .clipShape(RoundedRectangle(cornerRadius: 5, style: .continuous))
                                            }
                                            if let dElo = record.matchEloDelta {
                                                Text("\(dElo >= 0 ? "+" : "")\(dElo) ELO")
                                                    .font(.sles(11, .black))
                                                    .monospacedDigit()
                                                    .foregroundStyle(dElo >= 0 ? SlesdraftsTheme.green : SlesdraftsTheme.red)
                                            }
                                            if let bAcc = record.blueAccuracy {
                                                Text("\(english ? "Blue" : "Blau"): \(bAcc)%")
                                                    .font(.sles(11, .semibold))
                                                    .foregroundStyle(SlesdraftsTheme.blue)
                                            }
                                            if let rAcc = record.redAccuracy {
                                                Text("\(english ? "Red" : "Rot"): \(rAcc)%")
                                                    .font(.sles(11, .semibold))
                                                    .foregroundStyle(SlesdraftsTheme.red)
                                            }
                                            Spacer()
                                        }
                                    }
                                }
                                .slesCard(cornerRadius: 14, padding: 12)
                            }
                        }
                        .padding(16)
                    }
                }
            }
            .navigationTitle(english ? "Draft History" : "Draft-Verlauf")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                if !archiveStore.savedDrafts.isEmpty {
                    ToolbarItem(placement: .cancellationAction) {
                        Button(english ? "Clear" : "Leeren") {
                            archiveStore.clearHistory()
                        }
                        .foregroundStyle(SlesdraftsTheme.red)
                    }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(english ? "Done" : "Fertig") {
                        dismiss()
                    }
                    .fontWeight(.bold)
                }
            }
        }
        .preferredColorScheme(.dark)
    }

    private var bilanzSummaryCard: some View {
        let total = archiveStore.savedDrafts.count
        let wonDrafts = archiveStore.savedDrafts.filter { $0.blueWinPercent >= 50 }.count
        let winRate = total > 0 ? Int((Double(wonDrafts) / Double(total) * 100.0).rounded()) : 0
        let accs = archiveStore.savedDrafts.compactMap(\.blueAccuracy)
        let avgAcc = accs.isEmpty ? nil : Int((Double(accs.reduce(0, +)) / Double(accs.count)).rounded())

        return HStack(spacing: 10) {
            statTile(title: english ? "DRAFTS" : "DRAFTS", value: "\(total)", color: SlesdraftsTheme.textPrimary)
            statTile(title: english ? "DRAFT EDGE" : "VORTEIL", value: "\(winRate)%", color: winRate >= 50 ? SlesdraftsTheme.green : SlesdraftsTheme.red)
            statTile(title: english ? "AVG ACC" : "Ø GENAU", value: avgAcc.map { "\($0)%" } ?? "–", color: SlesdraftsTheme.blue)
        }
        .slesCard(cornerRadius: 14, padding: 12)
    }

    private func sessionEloCard(accountName: String, currentElo: Int) -> some View {
        let delta = accountService.sessionEloDelta ?? 0
        let deltaStr = "\(delta >= 0 ? "+" : "")\(delta)"
        let wl = "\(accountService.sessionWins)W-\(accountService.sessionLosses)L"

        return HStack(spacing: 10) {
            VStack(alignment: .leading, spacing: 2) {
                Text(english ? "RANKED SESSION · \(accountName.uppercased())" : "RANKED-SESSION · \(accountName.uppercased())")
                    .font(.sles(9.5, .bold))
                    .tracking(0.8)
                    .foregroundStyle(SlesdraftsTheme.textMuted)
                    .lineLimit(1)
                HStack(spacing: 8) {
                    Text("\(currentElo) ELO")
                        .font(.sles(16, .black))
                        .monospacedDigit()
                        .foregroundStyle(SlesdraftsTheme.textPrimary)
                    Text(deltaStr)
                        .font(.sles(13, .black))
                        .monospacedDigit()
                        .foregroundStyle(delta > 0 ? SlesdraftsTheme.green : (delta < 0 ? SlesdraftsTheme.red : SlesdraftsTheme.textSecondary))
                    if accountService.sessionWins + accountService.sessionLosses > 0 {
                        Text(wl)
                            .font(.sles(12, .bold))
                            .monospacedDigit()
                            .foregroundStyle(SlesdraftsTheme.blue)
                    }
                }
            }
            Spacer()
            Button(english ? "Reset" : "Reset") {
                accountService.resetSessionStats()
            }
            .font(.sles(11, .bold))
            .foregroundStyle(SlesdraftsTheme.textSecondary)
            .padding(.horizontal, 9)
            .padding(.vertical, 5)
            .background(SlesdraftsTheme.surfaceElevated)
            .clipShape(RoundedRectangle(cornerRadius: 7, style: .continuous))
            .buttonStyle(.plain)
        }
        .slesCard(cornerRadius: 14, padding: 12)
    }

    private func copyDiscordSummary(for record: SavedDraftRecord) {
        let blueNames = record.bluePicks.map { BrawlerCatalog.displayName(for: $0) }.joined(separator: ", ")
        let redNames = record.redPicks.map { BrawlerCatalog.displayName(for: $0) }.joined(separator: ", ")
        let banNames = record.bans.map { BrawlerCatalog.displayName(for: $0) }.joined(separator: ", ")
        var lines: [String] = [
            "**Slesdrafts Slengine · \(record.mapName)**",
            "Blau (\(record.blueWinPercent)%): \(blueNames)",
            "Rot (\(100 - record.blueWinPercent)%): \(redNames)"
        ]
        if !banNames.isEmpty { lines.append("Bans: \(banNames)") }
        if let stand = record.matchStand {
            let eloTxt = record.matchEloDelta.map { " (\($0 >= 0 ? "+" : "")\($0) ELO)" } ?? ""
            lines.append("Ergebnis: \(stand)\(eloTxt)")
        }
        if let bAcc = record.blueAccuracy, let rAcc = record.redAccuracy {
            lines.append("Genauigkeit: Blau \(bAcc)% · Rot \(rAcc)%")
        }
        UIPasteboard.general.string = lines.joined(separator: "\n")
        copiedDraftID = record.id
        DispatchQueue.main.asyncAfter(deadline: .now() + 1.8) {
            if copiedDraftID == record.id {
                copiedDraftID = nil
            }
        }
    }

    private func statTile(title: String, value: String, color: Color) -> some View {
        VStack(spacing: 2) {
            Text(title)
                .font(.sles(9.5, .bold))
                .tracking(0.8)
                .foregroundStyle(SlesdraftsTheme.textMuted)
            Text(value)
                .font(.sles(20, .black))
                .monospacedDigit()
                .foregroundStyle(color)
        }
        .frame(maxWidth: .infinity)
    }
}

// MARK: - 10) Visual Vision Frame-Diagnose Sheet

struct VisionDebugSheet: View {
    let image: UIImage
    var english: Bool = false
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            ZStack {
                Color.black.ignoresSafeArea()
                ScrollView([.horizontal, .vertical]) {
                    Image(uiImage: image)
                        .resizable()
                        .scaledToFit()
                        .padding(12)
                }
            }
            .navigationTitle(english ? "Vision Diagnose" : "Erkennungs-Diagnose")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button(english ? "Done" : "Fertig") {
                        dismiss()
                    }
                    .fontWeight(.bold)
                }
            }
        }
        .preferredColorScheme(.dark)
    }
}
