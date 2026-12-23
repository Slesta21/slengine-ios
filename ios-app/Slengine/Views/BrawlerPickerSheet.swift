import SwiftUI

struct BrawlerPickerSheet: View {
    let target: SlotPickerTarget
    let currentKey: String?
    let usedKeys: Set<String>
    @ObservedObject var archiveStore: DraftArchiveStore
    var brawlerPowers: [String: Int] = [:]
    var onToggleComfort: ((String) -> Void)? = nil
    let onSelect: (String?) -> Void

    @Environment(\.dismiss) private var dismiss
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

    private let columns = [
        GridItem(.adaptive(minimum: 78, maximum: 98), spacing: 10)
    ]

    var body: some View {
        NavigationStack {
            VStack(spacing: 12) {
                // Role filter pills with official bundled Slesdrafts role icons + "Mains" Comfort filter
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        rolePill(title: en ? "All" : "Alle", role: nil, isMainsPill: false)
                        if !comfortKeys.isEmpty || onToggleComfort != nil {
                            rolePill(title: en ? "Comfort" : "Komfort", role: nil, isMainsPill: true)
                        }
                        ForEach(BrawlerRole.allCases, id: \.self) { role in
                            rolePill(title: role.name(english: en), role: role, isMainsPill: false)
                        }
                    }
                    .padding(.horizontal, 16)
                }

                ScrollView {
                    LazyVGrid(columns: columns, spacing: 12) {
                        ForEach(filteredBrawlers) { info in
                            let isAlreadyUsed = usedKeys.contains(info.key) && info.key != currentKey
                            let isCurrent = info.key == currentKey
                            let isMain = comfortKeys.contains(info.key)
                            let power = brawlerPowers[info.key]

                            VStack(spacing: 5) {
                                ZStack(alignment: .topTrailing) {
                                    Button {
                                        onSelect(info.key)
                                    } label: {
                                        ZStack(alignment: .bottomLeading) {
                                            BrawlerPortraitView(
                                                brawlerKey: info.key,
                                                size: 62,
                                                cornerRadius: 14,
                                                borderColor: isCurrent ? SlesdraftsTheme.green : (isMain ? Color(hex: 0xF9A8D4).opacity(0.75) : SlesdraftsTheme.hairlineStrong)
                                            )
                                            .opacity(isAlreadyUsed ? 0.32 : 1.0)

                                            if let pw = power, pw > 0 {
                                                Text("P\(pw)")
                                                    .font(.sles(9, .black))
                                                    .monospacedDigit()
                                                    .foregroundStyle(pw >= 11 ? Color.black : SlesdraftsTheme.textPrimary)
                                                    .padding(.horizontal, 4)
                                                    .padding(.vertical, 1.5)
                                                    .background(pw >= 11 ? SlesdraftsTheme.green : Color.black.opacity(0.78))
                                                    .clipShape(RoundedRectangle(cornerRadius: 4, style: .continuous))
                                                    .offset(x: 3, y: -3)
                                            }
                                        }
                                    }
                                    .buttonStyle(.plain)
                                    .disabled(isAlreadyUsed)

                                    if let toggle = onToggleComfort {
                                        Button {
                                            toggle(info.key)
                                        } label: {
                                            Image(systemName: isMain ? "heart.fill" : "heart")
                                                .font(.sles(11, .bold))
                                                .foregroundStyle(isMain ? Color(hex: 0xF9A8D4) : SlesdraftsTheme.textMuted)
                                                .padding(4)
                                                .background(Color.black.opacity(0.78))
                                                .clipShape(Circle())
                                        }
                                        .buttonStyle(.plain)
                                        .offset(x: 4, y: -4)
                                    }
                                }

                                Text(info.displayName)
                                    .font(.sles(11.5, isCurrent ? .bold : .medium))
                                    .foregroundStyle(isAlreadyUsed ? SlesdraftsTheme.textMuted : SlesdraftsTheme.textPrimary)
                                    .lineLimit(1)
                            }
                        }
                    }
                    .padding(.horizontal, 16)
                    .padding(.bottom, 24)
                }
            }
            .padding(.top, 8)
            .background(SlesdraftsTheme.background.ignoresSafeArea())
            .navigationTitle(target.title(english: en))
            .navigationBarTitleDisplayMode(.inline)
            .searchable(text: $searchText, placement: .navigationBarDrawer(displayMode: .always), prompt: en ? "Search brawler" : "Brawler suchen")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(en ? "Cancel" : "Abbrechen") {
                        dismiss()
                    }
                    .foregroundStyle(SlesdraftsTheme.textSecondary)
                }
                if currentKey != nil {
                    ToolbarItem(placement: .destructiveAction) {
                        Button(en ? "Clear" : "Leeren") {
                            onSelect(nil)
                        }
                        .foregroundStyle(SlesdraftsTheme.red)
                    }
                }
            }
        }
        .preferredColorScheme(.dark)
    }

    private func rolePill(title: String, role: BrawlerRole?, isMainsPill: Bool) -> some View {
        let isSelected = isMainsPill ? onlyMains : (!onlyMains && selectedRole == role)
        return Button {
            if isMainsPill {
                onlyMains = true
                selectedRole = nil
            } else {
                onlyMains = false
                selectedRole = role
            }
        } label: {
            HStack(spacing: 5) {
                if isMainsPill {
                    Image(systemName: "heart.fill")
                        .font(.sles(11, .bold))
                        .foregroundStyle(isSelected ? Color.black : Color(hex: 0xF9A8D4))
                } else if let role, let icon = OfficialAssetLoader.shared.roleIcon(for: role) {
                    Image(uiImage: icon)
                        .resizable()
                        .interpolation(.high)
                        .scaledToFit()
                        .frame(width: 14, height: 14)
                }
                Text(title)
                    .font(.sles(12.5, .semibold))
                    .foregroundStyle(isSelected ? Color.black : SlesdraftsTheme.textSecondary)
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 7)
            .background(isSelected ? SlesdraftsTheme.textPrimary : SlesdraftsTheme.surfaceElevated)
            .clipShape(Capsule())
            .overlay(
                Capsule()
                    .stroke(isSelected ? Color.clear : SlesdraftsTheme.hairline, lineWidth: 1)
            )
        }
        .buttonStyle(.plain)
    }
}
