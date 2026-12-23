import SwiftUI

struct MapPickerSheet: View {
    let maps: [DraftMapInfo]
    let selectedMapKey: String
    let onSelect: (DraftMapInfo) -> Void

    @Environment(\.dismiss) private var dismiss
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
        NavigationStack {
            List {
                ForEach(groupedByMode, id: \.modeName) { group in
                    Section {
                        ForEach(group.items) { map in
                            Button {
                                onSelect(map)
                            } label: {
                                HStack(spacing: 12) {
                                    MapThumbnailView(
                                        mapKey: map.key,
                                        modeHex: group.modeHex,
                                        width: 30,
                                        height: 40
                                    )
                                    Text(map.name)
                                        .font(.sles(15, map.key == selectedMapKey ? .bold : .medium))
                                        .foregroundStyle(SlesdraftsTheme.textPrimary)
                                    Spacer()
                                    if map.key == selectedMapKey {
                                        Image(systemName: "checkmark")
                                            .font(.sles(13, .bold))
                                            .foregroundStyle(SlesdraftsTheme.green)
                                    }
                                }
                            }
                            .listRowBackground(SlesdraftsTheme.surface)
                        }
                    } header: {
                        HStack(spacing: 6) {
                            OfficialModeIconView(modeKey: group.modeKey, size: 15)
                            Text(group.modeName)
                                .font(.sles(12, .bold))
                                .foregroundStyle(SlesdraftsTheme.textSecondary)
                        }
                    }
                }
            }
            .scrollContentBackground(.hidden)
            .background(SlesdraftsTheme.background.ignoresSafeArea())
            .navigationTitle(en ? "Choose map" : "Map wählen")
            .navigationBarTitleDisplayMode(.inline)
            .searchable(text: $searchText, placement: .navigationBarDrawer(displayMode: .always), prompt: en ? "Search map or mode" : "Map oder Modus suchen")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(en ? "Close" : "Schließen") {
                        dismiss()
                    }
                    .foregroundStyle(SlesdraftsTheme.textSecondary)
                }
            }
        }
        .preferredColorScheme(.dark)
    }
}
