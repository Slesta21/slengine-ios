import SwiftUI

struct MapPickerSheet: View {
    let maps: [DraftMapInfo]
    let selectedMapKey: String
    let onSelect: (DraftMapInfo) -> Void

    @Environment(\.slesEnglish) private var en
    @State private var searchText: String = ""

    private var groupedByMode: [(modeKey: String, modeName: String, modeHex: UInt32, items: [DraftMapInfo])] {
        let filtered = maps.filter { m in
            searchText.isEmpty ||
                m.name.localizedCaseInsensitiveContains(searchText) ||
                m.modeDisplayName.localizedCaseInsensitiveContains(searchText)
        }
        let dict = Dictionary(grouping: filtered, by: { $0.modeKey })
        let orderedModes = GameMode.allCases.map(\.rawValue)
        let extraModes = dict.keys.filter { !orderedModes.contains($0) }.sorted()
        return (orderedModes + extraModes).compactMap { modeKey in
            guard let items = dict[modeKey], !items.isEmpty else { return nil }
            let gm = GameMode(rawValue: modeKey)
            return (
                modeKey: modeKey,
                modeName: gm?.displayName ?? modeKey,
                modeHex: gm?.accentHex ?? 0x3ECF8E,
                items: items.sorted { $0.name.localizedCaseInsensitiveCompare($1.name) == .orderedAscending }
            )
        }
    }

    var body: some View {
        SlesSheet(title: en ? L("Choose map") : "Map wählen", done: en ? L("Close") : "Schließen") {
            VStack(spacing: 10) {
                SlesSearchField(text: $searchText, prompt: en ? L("Search map or mode") : "Map oder Modus suchen").padding(.horizontal, 12)
                ScrollView {
                    LazyVStack(spacing: 12) {
                        ForEach(groupedByMode, id: \.modeKey) { group in
                            VStack(alignment: .leading, spacing: 10) {
                                HStack(spacing: 7) {
                                    OfficialModeIconView(modeKey: group.modeKey, size: 18)
                                    Text(group.modeName).font(.sles(15, .bold)).foregroundStyle(SlesdraftsTheme.textPrimary)
                                }
                                LazyVGrid(columns: [GridItem(.adaptive(minimum: 150), spacing: 8)], spacing: 8) {
                                    ForEach(group.items) { map in cell(map, hex: group.modeHex) }
                                }
                            }
                            .slesCard(cornerRadius: 22, padding: 14)
                        }
                    }
                    .padding(.horizontal, 12)
                    .padding(.bottom, 24)
                }
            }
        }
    }

    private func cell(_ map: DraftMapInfo, hex: UInt32) -> some View {
        let on = map.key == selectedMapKey
        let shape = RoundedRectangle(cornerRadius: 13, style: .continuous)
        return Button { onSelect(map) } label: {
            HStack(spacing: 10) {
                MapThumbnailView(mapKey: map.key, modeHex: hex, width: 32, height: 44)
                Text(map.name)
                    .font(.sles(13.5, .bold))
                    .foregroundStyle(SlesdraftsTheme.textPrimary)
                    .lineLimit(2)
                    .multilineTextAlignment(.leading)
                Spacer(minLength: 0)
            }
            .padding(7)
            .background(shape.fill(SlesdraftsTheme.surfaceElevated))
            .overlay(shape.strokeBorder(on ? SlesdraftsTheme.textPrimary : SlesdraftsTheme.hairline, lineWidth: on ? 2 : 1))
            .contentShape(shape)
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(on ? .isSelected : [])
    }
}

struct SlesSearchField: View {
    @Binding var text: String
    let prompt: String

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: 14, style: .continuous)
        HStack(spacing: 10) {
            GlyphIcon(glyph: .search, size: 17, color: SlesdraftsTheme.textMuted)
            TextField("", text: $text, prompt: Text(prompt).foregroundStyle(SlesdraftsTheme.textMuted))
                .font(.sles(15))
                .foregroundStyle(SlesdraftsTheme.textPrimary)
                .autocorrectionDisabled()
                .textInputAutocapitalization(.never)
        }
        .padding(.horizontal, 14)
        .frame(height: 46)
        .background(shape.fill(SlesdraftsTheme.surface))
        .overlay(shape.strokeBorder(SlesdraftsTheme.hairlineStrong, lineWidth: 1))
    }
}
