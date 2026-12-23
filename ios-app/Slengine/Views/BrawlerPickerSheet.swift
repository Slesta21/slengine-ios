import SwiftUI

struct BrawlerPickerSheet: View {
    let target: SlotPickerTarget
    let currentKey: String?
    let usedKeys: Set<String>
    @ObservedObject var archiveStore: DraftArchiveStore
    var brawlerPowers: [String: Int] = [:]
    var onToggleComfort: ((String) -> Void)? = nil
    let onSelect: (String?) -> Void

    @Environment(\.slesEnglish) private var en
    @State private var searchText: String = ""
    @State private var selectedRole: BrawlerRole?
    @State private var onlyMains: Bool = false

    private var comfortKeys: Set<String> { archiveStore.comfortBrawlerKeys }

    private var filteredBrawlers: [BrawlerInfo] {
        BrawlerCatalog.sortedAlphabetically.filter { info in
            if onlyMains && !comfortKeys.contains(info.key) {
                return false
            }
            if let role = selectedRole, info.role != role {
                return false
            }
            if !searchText.isEmpty {
                return info.displayName.localizedCaseInsensitiveContains(searchText) ||
                    info.key.localizedCaseInsensitiveContains(searchText)
            }
            return true
        }
    }

    var body: some View {
        SlesSheet(title: target.title(english: en), done: en ? L("Close") : "Schließen") {
            VStack(spacing: 10) {
                SlesSearchField(text: $searchText, prompt: en ? L("Search brawler") : "Brawler suchen").padding(.horizontal, 12)
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 6) {
                        if currentKey != nil { SlesPill(text: en ? L("Clear slot") : "Platz leeren", selected: false) { onSelect(nil) } }
                        SlesPill(text: en ? L("All") : "Alle", selected: selectedRole == nil && !onlyMains) {
                            selectedRole = nil
                            onlyMains = false
                        }
                        if !comfortKeys.isEmpty || onToggleComfort != nil {
                            SlesPill(text: en ? L("Comfort") : "Komfort", selected: onlyMains) {
                                onlyMains = true
                                selectedRole = nil
                            }
                        }
                        ForEach(BrawlerRole.allCases, id: \.self) { r in
                            SlesPill(text: r.name(english: en), selected: selectedRole == r, image: OfficialAssetLoader.shared.roleIcon(for: r)) {
                                onlyMains = false
                                selectedRole = r
                            }
                        }
                    }
                    .padding(.horizontal, 12)
                }
                ScrollView {
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: 74), spacing: 8)], spacing: 12) {
                        ForEach(filteredBrawlers) { cell($0) }
                    }
                    .padding(.horizontal, 12)
                    .padding(.bottom, 24)
                }
            }
        }
    }

    private func cell(_ info: BrawlerInfo) -> some View {
        let used = usedKeys.contains(info.key) && info.key != currentKey
        let current = info.key == currentKey
        let comfort = comfortKeys.contains(info.key)
        return VStack(spacing: 5) {
            Button { onSelect(info.key) } label: {
                BrawlerTile(key: info.key, corner: 14, border: current ? SlesdraftsTheme.textPrimary : SlesdraftsTheme.hairline, borderWidth: current ? 2 : 1)
                    .overlay(alignment: .bottomLeading) {
                        if let power = brawlerPowers[info.key], power > 0 {
                            Text("\(power)")
                                .font(.sles(10.5, .bold))
                                .foregroundStyle(SlesdraftsTheme.textPrimary)
                                .padding(.horizontal, 5)
                                .frame(height: 17)
                                .background(RoundedRectangle(cornerRadius: 6, style: .continuous).fill(Color.black.opacity(0.78)))
                                .padding(4)
                        }
                    }
                    .opacity(used ? 0.3 : 1)
            }
            .buttonStyle(.plain)
            .disabled(used)
            .overlay(alignment: .topTrailing) {
                if let onToggleComfort {
                    Button { onToggleComfort(info.key) } label: {
                        GlyphIcon(glyph: .heart, size: 13, color: comfort ? Color(hex: 0xF9A8D4) : Color.white.opacity(0.35))
                            .frame(width: 24, height: 24)
                            .background(Circle().fill(Color.black.opacity(0.6)))
                            .padding(3)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(en ? L("Comfort pick \(info.displayName)") : "Komfort-Pick \(info.displayName)")
                }
            }
            Text(info.displayName)
                .font(.sles(11.5, .semibold))
                .foregroundStyle(used ? SlesdraftsTheme.textMuted : SlesdraftsTheme.textSecondary)
                .lineLimit(1)
                .minimumScaleFactor(0.7)
        }
    }
}
