import SwiftUI

// The draft as a stage, like on the website and in the Android app: both teams as figures on the map.

/// A brawler standing on the lower edge of its place; the portrait until the figure is there.
struct BrawlerFigure: View {
    let key: String
    let scale: CGFloat
    let maxHeight: CGFloat
    var portrait: CGFloat = 64
    @ObservedObject private var cache = BrawlerPortraitCache.shared

    var body: some View {
        Color.clear
            .overlay(alignment: .bottom) {
                if let f = FigureCatalog.of(key), let image = cache.cachedFigure(for: key) {
                    let fit = min(scale, maxHeight / f.height)
                    Image(uiImage: image)
                        .resizable()
                        .interpolation(.high)
                        .frame(width: f.width * fit, height: f.height * fit)
                        .fixedSize()
                } else {
                    BrawlerPortraitView(brawlerKey: key, size: portrait, cornerRadius: 16).padding(.bottom, 8)
                }
            }
            .onAppear { load(key) }
            .onChange(of: key) { _, k in load(k) }
            .accessibilityElement()
            .accessibilityLabel(BrawlerCatalog.displayName(for: key))
    }

    private func load(_ k: String) {
        if cache.cachedFigure(for: k) == nil { BrawlerPortraitCache.shared.prefetchFigures(keys: [k]) }
    }
}

/// What a tap on the stage does. Without actions the stage is a picture.
struct StageActions {
    var map: () -> Void
    var firstPick: (TeamColor) -> Void
    var slot: (SlotPickerTarget) -> Void
}

/// One team as the stage shows it, whatever it was read from.
struct StageSide {
    var picks: [String?]
    var bans: [String?]
    var hover: String? = nil
    var hoverGrade: PickGrade? = nil
    var hoverText: String? = nil
}

struct DraftStage: View {
    let snap: DraftSnapshot
    let blue: StageSide
    let red: StageSide
    /// Win chance of the blue team: on this map, or for the set once the draft is done.
    let chance: Int?
    var history: [PickHistoryEntry] = []
    var players: [LobbyPlayerElo] = []
    var badge: String? = nil
    var actions: StageActions? = nil
    /// Menu of a slot (long press).
    var menu: ((TeamColor, Int) -> AnyView)? = nil

    @Environment(\.slesEnglish) private var en
    @Environment(\.slesNarrow) private var narrow
    @ObservedObject private var cache = BrawlerPortraitCache.shared

    private var example: Bool { badge != nil }

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: 20, style: .continuous)
        VStack(spacing: 0) {
            header
            team(.red, red)
            team(.blue, blue)
            GeometryReader { geo in
                HStack(spacing: 0) {
                    Rectangle().fill(SlesdraftsTheme.blue).frame(width: geo.size.width * CGFloat(min(99, max(1, chance ?? 50))) / 100)
                    Rectangle().fill(SlesdraftsTheme.red)
                }
            }
            .frame(height: 4)
            .padding(.top, 14)
            .animation(.easeOut(duration: 0.4), value: chance)
        }
        .background {
            if let map = cache.cachedMapImage(for: snap.mapKey) {
                Color.clear.overlay { Image(uiImage: map).resizable().scaledToFill().opacity(0.2) }.clipped()
            }
        }
        .background(SlesdraftsTheme.surface)
        .clipShape(shape)
        .overlay(shape.strokeBorder(SlesdraftsTheme.hairline, lineWidth: 1))
        .onAppear { BrawlerPortraitCache.shared.prefetchMap(key: snap.mapKey) }
        .onChange(of: snap.mapKey) { _, k in BrawlerPortraitCache.shared.prefetchMap(key: k) }
    }

    // MARK: Head

    private var header: some View {
        HStack(spacing: 8) {
            if let actions {
                Button(action: actions.map) { mapTitle(arrow: true) }
                    .buttonStyle(.plain)
                    .accessibilityLabel(en ? L("Choose map") : "Map wählen")
            } else {
                mapTitle(arrow: false)
            }
            if let badge {
                Text(badge)
                    .font(.sles(12, .bold))
                    .foregroundStyle(SlesdraftsTheme.textSecondary)
                    .lineLimit(1)
                    .padding(.horizontal, 11)
                    .padding(.vertical, 6)
                    .background(Capsule().fill(Color.black.opacity(0.55)))
                    .overlay(Capsule().strokeBorder(SlesdraftsTheme.hairlineStrong, lineWidth: 1))
                    .fixedSize()
            }
            if let actions {
                SlesSegmented(options: ["First", "Last"], selected: snap.firstPick == .blue ? 0 : 1) { actions.firstPick($0 == 0 ? .blue : .red) }
                    .background(RoundedRectangle(cornerRadius: 13, style: .continuous).fill(Color.black.opacity(0.45)))
                    .frame(width: 118)
            }
        }
        .padding(.horizontal, 12)
        .padding(.top, 12)
        .padding(.bottom, 4)
    }

    private func mapTitle(arrow: Bool) -> some View {
        let map = MapCatalog.shared.map(forKey: snap.mapKey)
        return HStack(spacing: 10) {
            MapThumbnailView(mapKey: snap.mapKey, modeHex: map?.mode?.accentHex ?? 0x3ECF8E, width: 34, height: 44)
            VStack(alignment: .leading, spacing: 2) {
                Text(snap.mapName).font(.sles(17, .bold)).tracking(-0.3).foregroundStyle(SlesdraftsTheme.textPrimary).lineLimit(2).multilineTextAlignment(.leading).minimumScaleFactor(0.8)
                Text(map?.modeDisplayName ?? "").font(.sles(13)).foregroundStyle(SlesdraftsTheme.textSecondary).lineLimit(1)
            }
            if arrow { GlyphIcon(glyph: .down, size: 16, color: SlesdraftsTheme.textSecondary) }
            Spacer(minLength: 0)
        }
        .contentShape(Rectangle())
    }

    // MARK: Team

    private func team(_ t: TeamColor, _ side: StageSide) -> some View {
        let graded = !history.isEmpty
        return HStack(spacing: 0) {
            VStack(alignment: .leading, spacing: 0) {
                Text(t == .blue ? (en ? L("You") : "Ihr") : (en ? L("Enemy") : "Gegner"))
                    .font(.sles(14, .bold))
                    .foregroundStyle(t == .blue ? SlesdraftsTheme.blue : SlesdraftsTheme.red)
                    .lineLimit(1)
                if !example { percent(t) }
                Spacer(minLength: 0)
                if !example { bans(t, side) }
            }
            .padding(.top, 8)
            .frame(width: example ? 66 : (narrow ? 88 : 104), alignment: .leading)
            ForEach(0..<3, id: \.self) { i in slot(t, side, i, graded) }
        }
        .padding(.horizontal, 12)
        .frame(height: graded ? 186 : 160)
    }

    private func percent(_ t: TeamColor) -> some View {
        HStack(alignment: .firstTextBaseline, spacing: 1) {
            Text(chance.map { "\(t == .blue ? $0 : 100 - $0)" } ?? "–")
                .font(.sles(narrow ? 34 : 42, .bold))
                .tracking(-1.8)
                .foregroundStyle(SlesdraftsTheme.textPrimary)
                .contentTransition(.numericText())
            if chance != nil { Text("%").font(.sles(20, .bold)).foregroundStyle(SlesdraftsTheme.textSecondary) }
        }
        .fixedSize()
        .animation(.easeOut(duration: 0.3), value: chance)
    }

    private func bans(_ t: TeamColor, _ side: StageSide) -> some View {
        let s: CGFloat = narrow ? 25 : 30
        return HStack(spacing: 5) {
            ForEach(0..<3, id: \.self) { i in
                let key = i < side.bans.count ? side.bans[i] : nil
                Button { actions?.slot(.ban(i + (t == .blue ? 0 : 3))) } label: {
                    if let key {
                        BannedPortrait(key: key, size: s)
                    } else {
                        GlyphIcon(glyph: .ban, size: s * 0.45, color: SlesdraftsTheme.textMuted)
                            .frame(width: s, height: s)
                            .background(RoundedRectangle(cornerRadius: 9, style: .continuous).fill(Color.black.opacity(0.4)))
                            .overlay(DashedBox(corner: 9))
                    }
                }
                .buttonStyle(.plain)
                .allowsHitTesting(actions != nil)
                .accessibilityLabel("Ban \(i + 1)" + (key.map { " " + BrawlerCatalog.displayName(for: $0) } ?? ""))
            }
        }
        .padding(.bottom, 2)
    }

    @ViewBuilder private func slot(_ t: TeamColor, _ side: StageSide, _ i: Int, _ graded: Bool) -> some View {
        let key = i < side.picks.count ? side.picks[i] : nil
        let free = side.picks.prefix(i).filter { $0 == nil }.count
        let hover = key == nil && free == 0 ? side.hover : nil
        let entry = key.flatMap { k in history.first { $0.team == t && BrawlerCatalog.canonicalKey($0.brawlerKey) == BrawlerCatalog.canonicalKey(k) } }
        let accent = t == .blue ? SlesdraftsTheme.blue : SlesdraftsTheme.red
        let face = VStack(spacing: 0) {
            ZStack(alignment: .bottom) {
                if let shown = key ?? hover {
                    BrawlerFigure(key: shown, scale: narrow ? 0.135 : 0.165, maxHeight: graded ? 128 : 122).opacity(key == nil ? 0.5 : 1)
                } else {
                    empty(t, i, free)
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .overlay(alignment: .bottomTrailing) {
                // A weak pick: the brawler that would have been best.
                if let better = entry?.notableBetterKey {
                    BrawlerPortraitView(brawlerKey: better, size: 26, cornerRadius: 13, borderColor: SlesdraftsTheme.green, borderWidth: 1.5)
                        .padding(2)
                        .accessibilityLabel((en ? L("Better: ") : "Besser: ") + BrawlerCatalog.displayName(for: better))
                }
            }
            .overlay(alignment: .topLeading) {
                if t == .blue && snap.myBlueSlot == i {
                    Text(en ? L("YOU") : "DU")
                        .font(.sles(10, .heavy))
                        .foregroundStyle(Color.black)
                        .padding(.horizontal, 6)
                        .padding(.vertical, 2)
                        .background(RoundedRectangle(cornerRadius: 6, style: .continuous).fill(SlesdraftsTheme.textPrimary))
                        .padding(.leading, 5)
                        .padding(.top, 6)
                }
            }
            nameLine(key ?? hover).frame(height: 24)
            Rectangle().fill(accent.opacity(key != nil ? 1 : 0.4)).frame(height: 2)
            if graded {
                ZStack(alignment: .bottom) {
                    if let entry {
                        grade(entry.grade, SlengineAnalytics.formatPoints(entry.shownDelta, english: en))
                    } else if hover != nil, let g = side.hoverGrade {
                        grade(g, side.hoverText ?? "")
                    }
                }
                .frame(maxWidth: .infinity)
                .frame(height: 26, alignment: .bottom)
            }
        }
        .contentShape(Rectangle())
        if let actions {
            let button = Button { actions.slot(t == .blue ? .bluePick(i) : .redPick(i)) } label: { face }.buttonStyle(.plain)
            if let menu { button.contextMenu { menu(t, i) } } else { button }
        } else {
            face
        }
    }

    private func grade(_ g: PickGrade, _ text: String) -> some View {
        HStack(spacing: 5) {
            PickGradeVectorIcon(grade: g, size: 16)
            Text(text).font(.sles(12.5, .bold)).foregroundStyle(SlesdraftsTheme.textPrimary).lineLimit(1)
        }
    }

    /// Name of the brawler; once the lobby is known, the player's name and rank instead.
    @ViewBuilder private func nameLine(_ key: String?) -> some View {
        if let key {
            if let player = players.first(where: { BrawlerCatalog.canonicalKey($0.brawlerKey) == BrawlerCatalog.canonicalKey(key) }) {
                HStack(spacing: 3) {
                    if let rank = RankedRank(elo: player.eloBefore), let img = OfficialAssetLoader.shared.image(named: rank.assetName) {
                        Image(uiImage: img).resizable().scaledToFit().frame(width: 14, height: 14)
                    }
                    Text(player.name).font(.sles(12, .bold)).foregroundStyle(SlesdraftsTheme.textPrimary).lineLimit(1)
                }
            } else {
                Text(BrawlerCatalog.displayName(for: key)).font(.sles(narrow ? 11.5 : 13, .bold)).foregroundStyle(SlesdraftsTheme.textPrimary).lineLimit(1).minimumScaleFactor(0.8)
            }
        } else {
            Color.clear
        }
    }

    private func empty(_ t: TeamColor, _ i: Int, _ emptyBefore: Int) -> some View {
        let numbers = snap.pickOrder.indices.filter { snap.pickOrder[$0] == t }
        let turn = !example && snap.phase == .pick && snap.currentTurnTeam == t
        let active = emptyBefore < (turn ? (snap.isDoublePickTurn ? 2 : 1) : 0)
        let shape = RoundedRectangle(cornerRadius: 14, style: .continuous)
        return VStack(spacing: 0) {
            Text("\((i < numbers.count ? numbers[i] : i) + 1)")
                .font(.sles(active ? 32 : 22, .bold))
                .foregroundStyle(active ? SlesdraftsTheme.textPrimary : SlesdraftsTheme.textMuted)
            if active { Text(en ? L("now") : "jetzt").font(.sles(12, .bold)).foregroundStyle(SlesdraftsTheme.textPrimary).lineLimit(1) }
        }
        .frame(maxWidth: .infinity)
        .frame(height: 86)
        .background(shape.fill(Color.black.opacity(active ? 0.6 : 0.35)))
        .overlay {
            if active { shape.strokeBorder(SlesdraftsTheme.textPrimary, lineWidth: 2) } else { DashedBox(color: Color(hex: 0x55555A), corner: 14) }
        }
        .padding(.horizontal, 5)
        .padding(.bottom, 10)
    }
}
