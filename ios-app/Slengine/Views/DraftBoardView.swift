import PhotosUI
import SwiftUI

struct DraftBoardView: View {
    @EnvironmentObject private var viewModel: SlengineViewModel
    @State private var hoverPulse: Bool = false

    private var english: Bool { viewModel.settings.english }

    private var bluePickNumbers: [Int] {
        viewModel.firstPick == .blue ? [1, 4, 5] : [2, 3, 6]
    }

    private var redPickNumbers: [Int] {
        viewModel.firstPick == .red ? [1, 4, 5] : [2, 3, 6]
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            // Map & Mode Selector (`.lvkopf.lvk2` with real Map Thumbnail & check-icon `Erkannt` pill) + Actions
            HStack(spacing: 8) {
                Button {
                    viewModel.showingMapPicker = true
                } label: {
                    HStack(spacing: 10) {
                        MapThumbnailView(
                            mapKey: viewModel.selectedMap.key,
                            modeHex: viewModel.selectedMap.mode?.accentHex ?? 0x3ECF8E,
                            width: 34,
                            height: 44
                        )

                        VStack(alignment: .leading, spacing: 3) {
                            HStack(spacing: 5) {
                                OfficialModeIconView(modeKey: viewModel.selectedMap.modeKey, size: 14)
                                Text(viewModel.selectedMap.modeDisplayName.uppercased())
                                    .font(.system(size: 10, weight: .black))
                                    .tracking(0.8)
                                    .foregroundStyle(Color(hex: viewModel.selectedMap.mode?.accentHex ?? 0x3ECF8E))

                                if viewModel.isMapAutoRecognized {
                                    HStack(spacing: 3) {
                                        KlarGlyphIcon(glyph: .check, size: 8.5, color: SlesdraftsTheme.green)
                                        Text(english ? "Detected" : "Erkannt")
                                    }
                                        .font(.system(size: 9.5, weight: .bold))
                                        .foregroundStyle(SlesdraftsTheme.green)
                                        .padding(.horizontal, 6)
                                        .padding(.vertical, 2)
                                        .background(SlesdraftsTheme.green.opacity(0.14))
                                        .clipShape(Capsule())
                                }
                            }

                            Text(viewModel.selectedMap.name)
                                .font(.system(size: 15.5, weight: .bold))
                                .foregroundStyle(SlesdraftsTheme.textPrimary)
                                .lineLimit(1)
                        }

                        Spacer(minLength: 4)

                        if viewModel.isMapLockedManually {
                            Image(systemName: "lock.fill")
                                .font(.system(size: 11, weight: .bold))
                                .foregroundStyle(SlesdraftsTheme.yellow)
                        }

                        Image(systemName: "chevron.up.chevron.down")
                            .font(.system(size: 11, weight: .semibold))
                            .foregroundStyle(SlesdraftsTheme.textMuted)
                    }
                    .padding(.horizontal, 10)
                    .padding(.vertical, 6)
                    .background(SlesdraftsTheme.surfaceElevated)
                    .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                    .overlay(
                        RoundedRectangle(cornerRadius: 12, style: .continuous)
                            .stroke(viewModel.isMapLockedManually ? SlesdraftsTheme.yellow.opacity(0.6) : (viewModel.isMapAutoRecognized ? SlesdraftsTheme.green.opacity(0.45) : SlesdraftsTheme.hairline), lineWidth: 1)
                    )
                }
                .buttonStyle(.plain)

                if viewModel.isSlengineBroadcastActive || viewModel.isMapLockedManually {
                    Button {
                        viewModel.toggleManualMapLock()
                    } label: {
                        Image(systemName: viewModel.isMapLockedManually ? "lock.fill" : "lock.open")
                            .font(.system(size: 13.5, weight: .semibold))
                            .foregroundStyle(viewModel.isMapLockedManually ? Color.black : SlesdraftsTheme.textSecondary)
                            .frame(width: 38, height: 44)
                            .background(viewModel.isMapLockedManually ? SlesdraftsTheme.yellow : SlesdraftsTheme.surfaceElevated)
                            .clipShape(RoundedRectangle(cornerRadius: 11, style: .continuous))
                            .overlay(
                                RoundedRectangle(cornerRadius: 11, style: .continuous)
                                    .stroke(viewModel.isMapLockedManually ? Color.clear : SlesdraftsTheme.hairline, lineWidth: 1)
                            )
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(english ? "Lock map against OCR" : "Map gegen Live-OCR sperren")
                }

                PhotosPicker(selection: $viewModel.screenshotItem, matching: .images) {
                    Image(systemName: "photo.on.rectangle")
                        .font(.system(size: 15, weight: .semibold))
                        .foregroundStyle(SlesdraftsTheme.textPrimary)
                        .frame(width: 40, height: 44)
                        .background(SlesdraftsTheme.surfaceElevated)
                        .clipShape(RoundedRectangle(cornerRadius: 11, style: .continuous))
                        .overlay(
                            RoundedRectangle(cornerRadius: 11, style: .continuous)
                                .stroke(SlesdraftsTheme.hairline, lineWidth: 1)
                        )
                }
                .accessibilityLabel(english ? "Test Screenshot" : "Screenshot testen")

                Button {
                    viewModel.undoLastAction()
                } label: {
                    Image(systemName: "arrow.uturn.backward")
                        .font(.system(size: 14, weight: .semibold))
                        .foregroundStyle(viewModel.canUndo ? SlesdraftsTheme.textPrimary : SlesdraftsTheme.textMuted.opacity(0.45))
                        .frame(width: 40, height: 44)
                        .background(SlesdraftsTheme.surfaceElevated)
                        .clipShape(RoundedRectangle(cornerRadius: 11, style: .continuous))
                        .overlay(
                            RoundedRectangle(cornerRadius: 11, style: .continuous)
                                .stroke(SlesdraftsTheme.hairline, lineWidth: 1)
                        )
                }
                .buttonStyle(.plain)
                .disabled(!viewModel.canUndo)
                .accessibilityLabel(english ? "Undo" : "Rückgängig")

                Button {
                    viewModel.resetDraft()
                } label: {
                    Image(systemName: "arrow.counterclockwise")
                        .font(.system(size: 14, weight: .semibold))
                        .foregroundStyle(SlesdraftsTheme.textSecondary)
                        .frame(width: 40, height: 44)
                        .background(SlesdraftsTheme.surfaceElevated)
                        .clipShape(RoundedRectangle(cornerRadius: 11, style: .continuous))
                        .overlay(
                            RoundedRectangle(cornerRadius: 11, style: .continuous)
                                .stroke(SlesdraftsTheme.hairline, lineWidth: 1)
                        )
                }
                .buttonStyle(.plain)
                .accessibilityLabel(english ? "New Draft" : "Neuer Draft")
            }

            if let status = viewModel.screenshotStatus {
                HStack(spacing: 6) {
                    if viewModel.isAnalyzingScreenshot {
                        ProgressView()
                            .scaleEffect(0.7)
                            .tint(SlesdraftsTheme.textPrimary)
                    } else {
                        Image(systemName: "camera.viewfinder")
                            .font(.system(size: 12))
                            .foregroundStyle(SlesdraftsTheme.green)
                    }
                    Text(status)
                        .font(.system(size: 12, weight: .medium))
                        .foregroundStyle(SlesdraftsTheme.textSecondary)
                        .lineLimit(2)

                    Spacer(minLength: 4)

                    if viewModel.visionDebugImage != nil {
                        Button {
                            viewModel.showingVisionDebug = true
                        } label: {
                            Text(english ? "Debug" : "Diagnose")
                                .font(.system(size: 11, weight: .bold))
                                .foregroundStyle(Color.black)
                                .padding(.horizontal, 9)
                                .padding(.vertical, 4)
                                .background(SlesdraftsTheme.yellow)
                                .clipShape(RoundedRectangle(cornerRadius: 7, style: .continuous))
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(.horizontal, 10)
                .padding(.vertical, 7)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(SlesdraftsTheme.surfaceElevated)
                .clipShape(RoundedRectangle(cornerRadius: 9, style: .continuous))
            }

            // First Pick & Phase Toggles
            HStack(spacing: 8) {
                segmentedControl(
                    leftTitle: english ? "Blue FP" : "Blau FP",
                    rightTitle: english ? "Red FP" : "Rot FP",
                    isLeftSelected: viewModel.firstPick == .blue,
                    onSelectLeft: { viewModel.setFirstPick(.blue) },
                    onSelectRight: { viewModel.setFirstPick(.red) }
                )

                segmentedControl(
                    leftTitle: english ? "Ban Phase" : "Ban-Phase",
                    rightTitle: english ? "Pick Phase" : "Pick-Phase",
                    isLeftSelected: viewModel.phase == .ban,
                    onSelectLeft: { viewModel.setPhase(.ban) },
                    onSelectRight: { viewModel.setPhase(.pick) }
                )
            }

            // 1-2-2-1 Snake-Draft Pick Order Timeline
            snakeDraftTimeline

            // Official Slesdrafts Top Win-Chance & Phase Status Strip (`46%   • Draft done   54%`)
            draftHeaderStrip

            // Unified 1:1 Slesdrafts Website Draft Board Card (Blue Top + hairline + Red Bottom)
            // In Ban Phase, the 6 Ban slots expand to full 76×76 pt Pick size!
            VStack(spacing: 0) {
                teamRow(
                    label: english ? "BLUE" : "BLAU",
                    isFirstPick: viewModel.firstPick == .blue,
                    accuracy: viewModel.blueAccuracy,
                    accent: SlesdraftsTheme.blue,
                    slots: viewModel.blueSlots,
                    banIndices: [0, 1, 2],
                    hoveringKey: viewModel.hoveringBlueKey,
                    hoverGrade: viewModel.hoverBlueGrade,
                    hoverDelta: viewModel.hoverBlueDeltaText,
                    pickNumbers: bluePickNumbers,
                    isActiveTurn: viewModel.phase != .ban && viewModel.currentSnapshot.currentTurnTeam == .blue,
                    onTapSlot: { idx in viewModel.activeSlotTarget = .bluePick(idx) }
                )

                Rectangle()
                    .fill(Color.white.opacity(0.08))
                    .frame(height: 1)
                    .padding(.horizontal, 14)

                teamRow(
                    label: english ? "RED" : "ROT",
                    isFirstPick: viewModel.firstPick == .red,
                    accuracy: viewModel.redAccuracy,
                    accent: SlesdraftsTheme.red,
                    slots: viewModel.redSlots,
                    banIndices: [3, 4, 5],
                    hoveringKey: viewModel.hoveringRedKey,
                    hoverGrade: viewModel.hoverRedGrade,
                    hoverDelta: viewModel.hoverRedDeltaText,
                    pickNumbers: redPickNumbers,
                    isActiveTurn: viewModel.phase != .ban && viewModel.currentSnapshot.currentTurnTeam == .red,
                    onTapSlot: { idx in viewModel.activeSlotTarget = .redPick(idx) }
                )
            }
            .background(Color(hex: 0x0A0A0C))
            .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
            .overlay(
                RoundedRectangle(cornerRadius: 16, style: .continuous)
                    .stroke(SlesdraftsTheme.hairline, lineWidth: 1)
            )
        }
        .slesCard()
        .onAppear {
            withAnimation(.easeInOut(duration: 0.75).repeatForever(autoreverses: true)) {
                hoverPulse = true
            }
        }
    }

    private func segmentedControl(
        leftTitle: String,
        rightTitle: String,
        isLeftSelected: Bool,
        onSelectLeft: @escaping () -> Void,
        onSelectRight: @escaping () -> Void
    ) -> some View {
        HStack(spacing: 3) {
            Button(action: onSelectLeft) {
                Text(leftTitle)
                    .font(.system(size: 12, weight: .bold))
                    .foregroundStyle(isLeftSelected ? Color.black : SlesdraftsTheme.textSecondary)
                    .frame(maxWidth: .infinity)
                    .frame(height: 30)
                    .background(isLeftSelected ? SlesdraftsTheme.textPrimary : Color.clear)
                    .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))
            }
            .buttonStyle(.plain)

            Button(action: onSelectRight) {
                Text(rightTitle)
                    .font(.system(size: 12, weight: .bold))
                    .foregroundStyle(!isLeftSelected ? Color.black : SlesdraftsTheme.textSecondary)
                    .frame(maxWidth: .infinity)
                    .frame(height: 30)
                    .background(!isLeftSelected ? SlesdraftsTheme.textPrimary : Color.clear)
                    .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))
            }
            .buttonStyle(.plain)
        }
        .padding(3)
        .background(SlesdraftsTheme.surfaceElevated)
        .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 10, style: .continuous)
                .stroke(SlesdraftsTheme.hairline, lineWidth: 1)
        )
    }

    private var snakeDraftTimeline: some View {
        let snap = viewModel.currentSnapshot
        let order = snap.pickOrder
        let currentIdx = snap.phase == .pick ? snap.totalPicks : -1

        return HStack(spacing: 4) {
            ForEach(0..<6, id: \.self) { idx in
                let team = order[idx]
                let col: Color = team == .blue ? SlesdraftsTheme.blue : SlesdraftsTheme.red
                let isDone = snap.phase != .ban && idx < snap.totalPicks
                let isCurrent = idx == currentIdx || (snap.isDoublePickTurn && idx == currentIdx + 1)

                HStack(spacing: 3) {
                    Text("#\(idx + 1)")
                        .font(.system(size: 10, weight: isCurrent ? .black : .bold))
                        .monospacedDigit()
                        .foregroundStyle(isCurrent ? Color.black : (isDone ? col.opacity(0.65) : col))
                    if isDone {
                        Image(systemName: "checkmark")
                            .font(.system(size: 8, weight: .black))
                            .foregroundStyle(col.opacity(0.75))
                    }
                }
                .frame(maxWidth: .infinity)
                .frame(height: 22)
                .background(isCurrent ? col : (isDone ? col.opacity(0.14) : SlesdraftsTheme.surfaceElevated))
                .clipShape(RoundedRectangle(cornerRadius: 6, style: .continuous))
                .overlay(
                    RoundedRectangle(cornerRadius: 6, style: .continuous)
                        .stroke(isCurrent ? Color.clear : col.opacity(0.32), lineWidth: 1)
                )
            }
        }
    }

    private var draftHeaderStrip: some View {
        let bluePct = viewModel.evaluation?.blueWinPercent ?? 50
        let redPct = 100 - bluePct
        let snap = viewModel.currentSnapshot
        let statusLabel: String = {
            if snap.phase == .ban {
                return english ? "Ban Phase" : "Ban-Phase"
            }
            if snap.phase == .finished {
                return english ? "Draft done" : "Draft fertig"
            }
            return "Pick \(snap.totalPicks + 1)/6"
        }()

        return HStack(alignment: .center) {
            HStack(alignment: .firstTextBaseline, spacing: 1) {
                Text("\(bluePct)")
                    .font(.system(size: 24, weight: .black))
                    .monospacedDigit()
                    .foregroundStyle(SlesdraftsTheme.blue)
                Text("%")
                    .font(.system(size: 12, weight: .bold))
                    .foregroundStyle(SlesdraftsTheme.blue.opacity(0.85))
            }

            Spacer()

            HStack(spacing: 5) {
                Circle()
                    .fill(snap.phase == .finished ? SlesdraftsTheme.green : (snap.phase == .ban ? SlesdraftsTheme.yellow : SlesdraftsTheme.textPrimary))
                    .frame(width: 5.5, height: 5.5)
                Text(statusLabel)
                    .font(.system(size: 12, weight: .bold))
                    .foregroundStyle(SlesdraftsTheme.textPrimary)
            }

            Spacer()

            HStack(alignment: .firstTextBaseline, spacing: 1) {
                Text("\(redPct)")
                    .font(.system(size: 24, weight: .black))
                    .monospacedDigit()
                    .foregroundStyle(SlesdraftsTheme.red)
                Text("%")
                    .font(.system(size: 12, weight: .bold))
                    .foregroundStyle(SlesdraftsTheme.red.opacity(0.85))
            }
        }
        .padding(.horizontal, 4)
    }

    private func teamRow(
        label: String,
        isFirstPick: Bool,
        accuracy: Int?,
        accent: Color,
        slots: [String?],
        banIndices: [Int],
        hoveringKey: String?,
        hoverGrade: PickGrade?,
        hoverDelta: String?,
        pickNumbers: [Int],
        isActiveTurn: Bool,
        onTapSlot: @escaping (Int) -> Void
    ) -> some View {
        HStack(alignment: .center, spacing: 8) {
            // Far-left vertical rotated team rail (`• BLUE` + white `FP` pill / muted `LP`, exact slesdrafts.com!)
            VStack(spacing: 6) {
                Circle()
                    .fill(accent)
                    .frame(width: 5.5, height: 5.5)

                Text(label)
                    .font(.system(size: 10, weight: .black))
                    .tracking(1.1)
                    .foregroundStyle(accent.opacity(0.92))
                    .fixedSize()
                    .rotationEffect(.degrees(-90))
                    .frame(width: 16, height: 42)

                if isFirstPick {
                    Text("FP")
                        .font(.system(size: 9.5, weight: .black))
                        .foregroundStyle(Color.black)
                        .padding(.horizontal, 6)
                        .padding(.vertical, 2)
                        .background(SlesdraftsTheme.textPrimary)
                        .clipShape(Capsule())
                } else {
                    Text("LP")
                        .font(.system(size: 9.5, weight: .bold))
                        .foregroundStyle(SlesdraftsTheme.textMuted)
                }

                if let acc = accuracy {
                    Text("\(acc)%")
                        .font(.system(size: 9, weight: .bold))
                        .monospacedDigit()
                        .foregroundStyle(accent.opacity(0.85))
                }
            }
            .frame(width: 30)

            if viewModel.phase == .ban {
                // BAN PHASE: Show all 3 Bans HUGE (exact same 76×76 pt size as Picks!) with official coral-red slash
                HStack(alignment: .top, spacing: 10) {
                    ForEach(Array(banIndices.enumerated()), id: \.offset) { localIdx, banIdx in
                        let banKey = banIdx < viewModel.banSlots.count ? viewModel.banSlots[banIdx] : nil
                        Button {
                            viewModel.activeSlotTarget = .ban(banIdx)
                        } label: {
                            largeBanSlotView(key: banKey, number: localIdx + 1)
                        }
                        .buttonStyle(.plain)
                        .frame(maxWidth: .infinity)
                        .contextMenu {
                            if banKey != nil {
                                Button(role: .destructive) {
                                    viewModel.assignBrawler(nil, to: .ban(banIdx))
                                } label: {
                                    Label(english ? "Clear Ban" : "Ban entfernen", systemImage: "trash")
                                }
                            }
                        }
                    }
                }
            } else {
                // Center: 3 HUGE Pick Slots (`76 × 76 pt`) with floating bottom-center Grade + Delta + Better-Pick pill
                HStack(alignment: .top, spacing: 8) {
                    ForEach(0..<3, id: \.self) { idx in
                        let slotKey = slots[idx]
                        let isBlueRow = (accent == SlesdraftsTheme.blue)
                        Button {
                            onTapSlot(idx)
                        } label: {
                            let isFirstEmpty = slotKey == nil && slots.prefix(idx).allSatisfy({ $0 != nil })
                            let isMySlot = isBlueRow && (viewModel.myBlueSlot == idx)
                            pickSlotView(
                                key: slotKey,
                                hoveringKey: isFirstEmpty ? hoveringKey : nil,
                                hoverGrade: isFirstEmpty ? hoverGrade : nil,
                                hoverDelta: isFirstEmpty ? hoverDelta : nil,
                                pickNumber: pickNumbers[idx],
                                accent: accent,
                                isNextSlot: isActiveTurn && isFirstEmpty,
                                isMySlot: isMySlot
                            )
                        }
                        .buttonStyle(.plain)
                        .frame(maxWidth: .infinity)
                        .contextMenu {
                            if isBlueRow {
                                Button {
                                    viewModel.toggleManualMyBlueSlot(idx)
                                } label: {
                                    Label(
                                        viewModel.myBlueSlot == idx
                                            ? (english ? "Unmark as My Pick" : "Nicht mehr mein Pick")
                                            : (english ? "Mark as My Pick" : "Das ist mein Pick (DU)"),
                                        systemImage: viewModel.myBlueSlot == idx ? "person.fill.xmark" : "person.fill.checkmark"
                                    )
                                }
                            }
                            if let k = slotKey {
                                Button {
                                    viewModel.toggleComfortBrawler(k)
                                } label: {
                                    Label(
                                        viewModel.archiveStore.isComfort(k)
                                            ? (english ? "Remove Main" : "Main entfernen")
                                            : (english ? "Mark as Main" : "Als Main markieren"),
                                        systemImage: viewModel.archiveStore.isComfort(k) ? "heart.slash" : "heart.fill"
                                    )
                                }
                                Button(role: .destructive) {
                                    viewModel.assignBrawler(nil, to: isBlueRow ? .bluePick(idx) : .redPick(idx))
                                } label: {
                                    Label(english ? "Clear Slot" : "Slot leeren", systemImage: "trash")
                                }
                            }
                        }
                    }
                }

                // Far-right: 3 crisp small Ban icons stacked vertically with official diagonal coral-red slash (`/`)
                VStack(spacing: 6) {
                    ForEach(banIndices, id: \.self) { banIdx in
                        let banKey = banIdx < viewModel.banSlots.count ? viewModel.banSlots[banIdx] : nil
                        Button {
                            viewModel.activeSlotTarget = .ban(banIdx)
                        } label: {
                            banSlotView(key: banKey)
                        }
                        .buttonStyle(.plain)
                        .contextMenu {
                            if banKey != nil {
                                Button(role: .destructive) {
                                    viewModel.assignBrawler(nil, to: .ban(banIdx))
                                } label: {
                                    Label(english ? "Clear Ban" : "Ban entfernen", systemImage: "trash")
                                }
                            }
                        }
                    }
                }
                .frame(width: 34)
            }
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 13)
        .background(isActiveTurn ? accent.opacity(0.05) : Color.clear)
    }

    private func pickSlotView(
        key: String?,
        hoveringKey: String?,
        hoverGrade: PickGrade?,
        hoverDelta: String?,
        pickNumber: Int,
        accent: Color,
        isNextSlot: Bool,
        isMySlot: Bool = false
    ) -> some View {
        VStack(spacing: 4) {
            if let key {
                let entry = viewModel.historyEntry(for: key)
                let lobbyPlayer = viewModel.accountService.lobbyPlayers.first {
                    BrawlerCatalog.canonicalKey($0.brawlerKey) == BrawlerCatalog.canonicalKey(key)
                }
                let borderCol: Color = {
                    if isMySlot { return SlesdraftsTheme.green }
                    if let rank = entry?.rank {
                        if rank == 1 { return Color(hex: 0xE8C35A) } // Gold #1
                        if rank == 2 { return Color(hex: 0xC9CED6) } // Silver #2
                    }
                    return Color.white.opacity(0.16)
                }()

                ZStack(alignment: .bottom) {
                    BrawlerPortraitView(
                        brawlerKey: key,
                        size: 76,
                        cornerRadius: 16,
                        borderColor: borderCol
                    )
                    .overlay(alignment: .topLeading) {
                        if isMySlot {
                            Text(english ? "YOU" : "DU")
                                .font(.system(size: 8.5, weight: .black))
                                .foregroundStyle(Color.black)
                                .padding(.horizontal, 5)
                                .padding(.vertical, 2)
                                .background(SlesdraftsTheme.green)
                                .clipShape(Capsule())
                                .padding(4)
                        }
                    }

                    // Signature Slesdrafts floating bottom-center dark pill:
                    // `[Grade Icon] [±0.0 / +4.2 / -11.3] [Optional green-ringed better-pick mini-portrait]`
                    if let entry {
                        let pts = entry.deltaFromBefore * 100.0
                        let deltaStr = abs(pts) < 0.05 ? "±0.0" : String(format: "%+.1f", pts)
                        let deltaCol: Color = {
                            switch entry.grade {
                            case .brill, .best, .gut, .komf, .ok: return SlesdraftsTheme.textPrimary
                            case .ung, .fehl, .patz: return Color(hex: entry.grade.colorHex)
                            }
                        }()
                        HStack(spacing: 4) {
                            PickGradeVectorIcon(grade: entry.grade, size: 15)
                            Text(deltaStr)
                                .font(.system(size: 10.5, weight: .black))
                                .monospacedDigit()
                                .foregroundStyle(deltaCol)
                            if let better = entry.notableBetterKey {
                                BrawlerPortraitView(
                                    brawlerKey: better,
                                    size: 16,
                                    cornerRadius: 5,
                                    borderColor: SlesdraftsTheme.green
                                )
                            }
                        }
                        .padding(.horizontal, 6)
                        .padding(.vertical, 3)
                        .background(Color(hex: 0x0B0B0D).opacity(0.96))
                        .clipShape(Capsule())
                        .overlay(Capsule().stroke(Color.white.opacity(0.16), lineWidth: 1))
                        .offset(y: 9)
                    }
                }
                .padding(.bottom, 7)

                Text(lobbyPlayer?.name ?? BrawlerCatalog.displayName(for: key))
                    .font(.system(size: 11.5, weight: .bold))
                    .foregroundStyle(SlesdraftsTheme.textPrimary)
                    .lineLimit(1)

                if let rank = RankedRank(elo: lobbyPlayer?.eloBefore) {
                    HStack(spacing: 3) {
                        if let rankImg = OfficialAssetLoader.shared.image(named: rank.assetName) {
                            Image(uiImage: rankImg)
                                .resizable()
                                .scaledToFit()
                                .frame(width: 13, height: 13)
                        }
                        Text(rank.name(english: english))
                            .font(.system(size: 10, weight: .bold))
                            .foregroundStyle(SlesdraftsTheme.textSecondary)
                            .lineLimit(1)
                    }
                }
            } else if let hoverKey = hoveringKey {
                let hoverColor = hoverGrade.map { Color(hex: $0.colorHex) } ?? SlesdraftsTheme.yellow
                ZStack(alignment: .bottom) {
                    BrawlerPortraitView(
                        brawlerKey: hoverKey,
                        size: 76,
                        cornerRadius: 16,
                        borderColor: hoverColor.opacity(hoverPulse ? 1.0 : 0.45)
                    )
                    .opacity(hoverPulse ? 0.96 : 0.76)
                    .overlay(
                        RoundedRectangle(cornerRadius: 18, style: .continuous)
                            .stroke(hoverColor.opacity(hoverPulse ? 0.75 : 0.15), lineWidth: 2.2)
                            .padding(-2)
                    )
                    HStack(spacing: 4) {
                        if let hg = hoverGrade {
                            PickGradeVectorIcon(grade: hg, size: 14)
                        } else {
                            Circle()
                                .fill(hoverColor)
                                .frame(width: 6, height: 6)
                                .opacity(hoverPulse ? 1.0 : 0.25)
                        }
                        Text(hoverDelta ?? "PICK…")
                            .font(.system(size: 10, weight: .black))
                            .monospacedDigit()
                            .foregroundStyle(hoverColor)
                    }
                    .padding(.horizontal, 6)
                    .padding(.vertical, 3)
                    .background(Color(hex: 0x0B0B0D).opacity(0.96))
                    .clipShape(Capsule())
                    .overlay(Capsule().stroke(hoverColor.opacity(hoverPulse ? 0.95 : 0.4), lineWidth: 1))
                    .offset(y: 9)
                }
                .padding(.bottom, 7)

                Text(BrawlerCatalog.displayName(for: hoverKey))
                    .font(.system(size: 11, weight: .semibold))
                    .foregroundStyle(hoverColor)
                    .lineLimit(1)
            } else {
                ZStack {
                    RoundedRectangle(cornerRadius: 16, style: .continuous)
                        .fill(
                            isNextSlot
                                ? accent.opacity(hoverPulse ? 0.16 : 0.06)
                                : SlesdraftsTheme.surfaceElevated.opacity(0.45)
                        )
                    RoundedRectangle(cornerRadius: 16, style: .continuous)
                        .stroke(
                            isMySlot ? SlesdraftsTheme.green : (isNextSlot ? accent.opacity(hoverPulse ? 0.92 : 0.35) : SlesdraftsTheme.hairline),
                            style: StrokeStyle(lineWidth: (isMySlot || isNextSlot) ? 1.8 : 1, dash: (isMySlot || isNextSlot) ? [] : [4, 3])
                        )
                    VStack(spacing: 2) {
                        Image(systemName: isNextSlot ? "ellipsis" : "plus")
                            .font(.system(size: 13, weight: .bold))
                            .foregroundStyle(isNextSlot ? accent.opacity(hoverPulse ? 1.0 : 0.45) : SlesdraftsTheme.textMuted)
                        Text("#\(pickNumber)")
                            .font(.system(size: 10, weight: .bold))
                            .monospacedDigit()
                            .foregroundStyle(isMySlot ? SlesdraftsTheme.green : (isNextSlot ? accent.opacity(0.85) : SlesdraftsTheme.textMuted))
                    }
                }
                .overlay(alignment: .topLeading) {
                    if isMySlot {
                        Text(english ? "YOU" : "DU")
                            .font(.system(size: 8.5, weight: .black))
                            .foregroundStyle(Color.black)
                            .padding(.horizontal, 5)
                            .padding(.vertical, 2)
                            .background(SlesdraftsTheme.green)
                            .clipShape(Capsule())
                            .padding(4)
                    }
                }
                .frame(width: 76, height: 76)
                .padding(.bottom, 7)

                Text(isMySlot ? (english ? "YOU · #\(pickNumber)" : "DU · #\(pickNumber)") : "Pick \(pickNumber)")
                    .font(.system(size: 11, weight: isMySlot ? .bold : .medium))
                    .foregroundStyle(isMySlot ? SlesdraftsTheme.green : SlesdraftsTheme.textMuted)
                    .lineLimit(1)
            }
        }
    }

    private func largeBanSlotView(key: String?, number: Int) -> some View {
        VStack(spacing: 4) {
            if let key {
                ZStack(alignment: .bottom) {
                    ZStack {
                        BrawlerPortraitView(
                            brawlerKey: key,
                            size: 76,
                            cornerRadius: 16,
                            borderColor: SlesdraftsTheme.red.opacity(0.85)
                        )
                        .opacity(0.86)

                        Path { p in
                            p.move(to: CGPoint(x: 6, y: 70))
                            p.addLine(to: CGPoint(x: 70, y: 6))
                        }
                        .stroke(SlesdraftsTheme.red, style: StrokeStyle(lineWidth: 3.6, lineCap: .round))
                        .frame(width: 76, height: 76)
                    }

                    Text("BAN")
                        .font(.system(size: 9.5, weight: .black))
                        .foregroundStyle(SlesdraftsTheme.red)
                        .padding(.horizontal, 8)
                        .padding(.vertical, 2.5)
                        .background(Color(hex: 0x0B0B0D).opacity(0.96))
                        .clipShape(Capsule())
                        .overlay(Capsule().stroke(SlesdraftsTheme.red.opacity(0.75), lineWidth: 1))
                        .offset(y: 9)
                }
                .padding(.bottom, 7)

                Text(BrawlerCatalog.displayName(for: key))
                    .font(.system(size: 11.5, weight: .bold))
                    .foregroundStyle(SlesdraftsTheme.textPrimary)
                    .lineLimit(1)
            } else {
                ZStack {
                    RoundedRectangle(cornerRadius: 16, style: .continuous)
                        .fill(SlesdraftsTheme.surfaceElevated.opacity(0.55))
                    RoundedRectangle(cornerRadius: 16, style: .continuous)
                        .stroke(SlesdraftsTheme.red.opacity(0.40), style: StrokeStyle(lineWidth: 1, dash: [4, 3]))
                    Path { p in
                        p.move(to: CGPoint(x: 20, y: 56))
                        p.addLine(to: CGPoint(x: 56, y: 20))
                    }
                    .stroke(SlesdraftsTheme.red.opacity(0.35), style: StrokeStyle(lineWidth: 2.4, lineCap: .round))
                    .frame(width: 76, height: 76)
                }
                .frame(width: 76, height: 76)
                .padding(.bottom, 7)

                Text("Ban \(number)")
                    .font(.system(size: 11, weight: .medium))
                    .foregroundStyle(SlesdraftsTheme.textMuted)
                    .lineLimit(1)
            }
        }
    }

    private func banSlotView(key: String?) -> some View {
        ZStack {
            if let key {
                BrawlerPortraitView(
                    brawlerKey: key,
                    size: 32,
                    cornerRadius: 8,
                    borderColor: Color.white.opacity(0.14)
                )
                .opacity(0.82)

                // Official slesdrafts.com diagonal coral-red slash across banned brawler
                Path { p in
                    p.move(to: CGPoint(x: 3, y: 29))
                    p.addLine(to: CGPoint(x: 29, y: 3))
                }
                .stroke(SlesdraftsTheme.red, style: StrokeStyle(lineWidth: 2.2, lineCap: .round))
                .frame(width: 32, height: 32)
            } else {
                RoundedRectangle(cornerRadius: 8, style: .continuous)
                    .fill(SlesdraftsTheme.surfaceElevated.opacity(0.45))
                    .frame(width: 32, height: 32)
                    .overlay(
                        RoundedRectangle(cornerRadius: 8, style: .continuous)
                            .stroke(SlesdraftsTheme.hairline, style: StrokeStyle(lineWidth: 1, dash: [2.5, 2.5]))
                    )
                Path { p in
                    p.move(to: CGPoint(x: 9, y: 23))
                    p.addLine(to: CGPoint(x: 23, y: 9))
                }
                .stroke(SlesdraftsTheme.textMuted.opacity(0.35), style: StrokeStyle(lineWidth: 1.4, lineCap: .round))
                .frame(width: 32, height: 32)
            }
        }
    }
}
