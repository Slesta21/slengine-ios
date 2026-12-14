import SwiftUI

/// 1:1 SwiftUI replica of Slesdrafts Slengine "Klar" `#1 PICK` white hero card (`.lvb1`),
/// complete with Last-Pick/Counter Danger warnings (`.lvwarn`), Double-Pick pair layout,
/// Counter-Rank-Gain (`+N Plätze`), signed delta, `edgeLabel`, and `DANACH` continuation.
struct HeroPickCardView: View {
    let evaluation: SlengineEvaluation
    var english: Bool = false
    var comfortKeys: Set<String> = []
    var brawlerPowers: [String: Int] = [:]
    var hyperchargeKeys: Set<String> = []
    var onlyPower11: Bool = false
    var onlyFavorites: Bool = false
    var favoriteCount: Int = 0
    var myPickNumber: Int? = nil
    var onToggleOnlyP11: (() -> Void)? = nil
    var onToggleOnlyFavorites: (() -> Void)? = nil
    let onApply: (String) -> Void
    var onApplyPair: ((String, String) -> Void)? = nil

    private let klarInk = Color(hex: 0x0A0A0A)
    private let klarMuted = Color(hex: 0x52525B)
    private let klarSubtle = Color(hex: 0x71717A)
    private let klarGreen = Color(hex: 0x15935C)
    private let klarRed = Color(hex: 0xD03A57)

    var body: some View {
        if evaluation.isBanPhase, let topBan = evaluation.banRecommendations.first {
            banHeroCard(topBan: topBan)
        } else if let top = evaluation.topPick {
            pickHeroCard(top: top)
        } else {
            EmptyView()
        }
    }

    private func pickHeroCard(top: PickRecommendation) -> some View {
        let isRedTurn = evaluation.activeTeam == .red
        let partnerKey = evaluation.isDoublePick ? top.partnerKey : nil
        let partnerName = partnerKey.map { BrawlerCatalog.displayName(for: $0) }
        let edge = SlengineAnalytics.edgeLabel(winChance: top.winChance, english: english)

        let teamBefore = isRedTurn ? (1.0 - evaluation.blueWinChance) : evaluation.blueWinChance
        let deltaVal = top.winChance - teamBefore
        let showDelta = abs(deltaVal) >= 0.005

        return VStack(alignment: .leading, spacing: 8) {
            // Eyebrow label above the white hero card (exact Klar `.egx-lvb > em`)
            HStack(spacing: 6) {
                Circle()
                    .fill(isRedTurn ? SlesdraftsTheme.red : SlesdraftsTheme.green)
                    .frame(width: 7, height: 7)
                Text(eyebrowTitle(isRedTurn: isRedTurn, isPair: partnerKey != nil))
                    .font(.system(size: 11, weight: .black))
                    .tracking(0.8)
                    .foregroundStyle(isRedTurn ? SlesdraftsTheme.red : SlesdraftsTheme.green)
                Spacer()
                if !isRedTurn {
                    HStack(spacing: 5) {
                        if let myPick = myPickNumber {
                            Text(english ? "YOU #\(myPick)" : "DU #\(myPick)")
                                .font(.system(size: 9.5, weight: .black))
                                .monospacedDigit()
                                .foregroundStyle(Color.black)
                                .padding(.horizontal, 6)
                                .padding(.vertical, 3)
                                .background(SlesdraftsTheme.blue)
                                .clipShape(Capsule())
                        }
                        if (onlyPower11 || onlyFavorites), let lost = evaluation.p11LostWinPoints, let skipped = evaluation.p11SkippedBestName {
                            Text(String(format: "-%.1fP vs. %@", lost, skipped))
                                .font(.system(size: 10, weight: .bold))
                                .monospacedDigit()
                                .foregroundStyle(SlesdraftsTheme.yellow)
                                .lineLimit(1)
                        }
                        if !brawlerPowers.isEmpty, let toggleP11 = onToggleOnlyP11 {
                            Button(action: toggleP11) {
                                HStack(spacing: 3) {
                                    if onlyPower11 {
                                        KlarGlyphIcon(glyph: .check, size: 8.5, color: .black)
                                    }
                                    Text("P11")
                                }
                                    .font(.system(size: 9.5, weight: .black))
                                    .tracking(0.4)
                                    .foregroundStyle(onlyPower11 ? Color.black : SlesdraftsTheme.textSecondary)
                                    .padding(.horizontal, 7)
                                    .padding(.vertical, 3)
                                    .background(onlyPower11 ? SlesdraftsTheme.green : SlesdraftsTheme.surfaceElevated)
                                    .clipShape(Capsule())
                                    .overlay(
                                        Capsule()
                                            .stroke(onlyPower11 ? Color.clear : SlesdraftsTheme.hairline, lineWidth: 1)
                                    )
                            }
                            .buttonStyle(.plain)
                        }
                        if favoriteCount > 0, let toggleFav = onToggleOnlyFavorites {
                            Button(action: toggleFav) {
                                HStack(spacing: 3) {
                                    KlarGlyphIcon(
                                        glyph: onlyFavorites ? .star : .starOutline,
                                        size: 9,
                                        color: onlyFavorites ? .black : SlesdraftsTheme.textSecondary
                                    )
                                    Text("FAV")
                                }
                                    .font(.system(size: 9.5, weight: .black))
                                    .tracking(0.4)
                                    .foregroundStyle(onlyFavorites ? Color.black : SlesdraftsTheme.textSecondary)
                                    .padding(.horizontal, 7)
                                    .padding(.vertical, 3)
                                    .background(onlyFavorites ? SlesdraftsTheme.yellow : SlesdraftsTheme.surfaceElevated)
                                    .clipShape(Capsule())
                                    .overlay(
                                        Capsule()
                                            .stroke(onlyFavorites ? Color.clear : SlesdraftsTheme.hairline, lineWidth: 1)
                                    )
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
            }
            .padding(.horizontal, 2)

            // Last-Pick Danger / Open Counter Warning banner (`.lvwarn`)
            if let danger = top.lastPickDanger {
                warningBanner(
                    key: danger.counterKey,
                    title: english
                        ? "Last-pick risk: \(danger.counterName) open (\(SlengineAnalytics.formatPoints(-danger.cost, english: true)))"
                        : "Last-Pick-Gefahr: \(danger.counterName) noch offen (\(SlengineAnalytics.formatPoints(-danger.cost, english: false)))"
                )
            } else if let threat = evaluation.matchups?.topThreatToUs {
                let cName = BrawlerCatalog.displayName(for: threat.counterKey)
                let ownName = BrawlerCatalog.displayName(for: threat.ownKey)
                let ptsText = SlengineAnalytics.formatPoints(-(threat.points / 100.0), english: english)
                warningBanner(
                    key: threat.counterKey,
                    title: english
                        ? "Watch out for \(cName) into \(ownName) (\(ptsText))"
                        : "Achtung: \(cName) kontert \(ownName) (\(ptsText))"
                )
            }

            // Signature white `#fafafa` Slesdrafts Klar Hero Card (`.lvb1`)
            VStack(alignment: .leading, spacing: 12) {
                HStack(spacing: 12) {
                    if let pKey = partnerKey {
                        HStack(spacing: 4) {
                            BrawlerPortraitView(
                                brawlerKey: top.key,
                                size: 60,
                                cornerRadius: 14,
                                borderColor: Color.black.opacity(0.12),
                                fallbackBackground: Color.black.opacity(0.08)
                            )
                            Text("+")
                                .font(.system(size: 14, weight: .black))
                                .foregroundStyle(klarSubtle)
                            BrawlerPortraitView(
                                brawlerKey: pKey,
                                size: 60,
                                cornerRadius: 14,
                                borderColor: Color.black.opacity(0.12),
                                fallbackBackground: Color.black.opacity(0.08)
                            )
                        }
                    } else {
                        BrawlerPortraitView(
                            brawlerKey: top.key,
                            size: 76,
                            cornerRadius: 16,
                            borderColor: Color.black.opacity(0.12),
                            fallbackBackground: Color.black.opacity(0.08)
                        )
                    }

                    VStack(alignment: .leading, spacing: 4) {
                        if let pName = partnerName {
                            Text("\(top.displayName) + \(pName)")
                                .font(.system(size: 21, weight: .black))
                                .foregroundStyle(klarInk)
                                .lineLimit(2)
                        } else {
                            Text(top.displayName)
                                .font(.system(size: 26, weight: .black))
                                .foregroundStyle(klarInk)
                                .lineLimit(1)
                        }

                        if let info = BrawlerCatalog.info(for: top.key) {
                            HStack(spacing: 5) {
                                if let roleImg = OfficialAssetLoader.shared.roleIcon(for: info.role) {
                                    Image(uiImage: roleImg)
                                        .resizable()
                                        .interpolation(.high)
                                        .scaledToFit()
                                        .frame(width: 14, height: 14)
                                }
                                Text(top.gamesCount > 0
                                     ? "\(info.role.displayNameDE) · \(top.gamesCount) \(english ? "games" : "Spiele")"
                                     : info.role.displayNameDE)
                                    .font(.system(size: 11.5, weight: .semibold))
                                    .monospacedDigit()
                                    .foregroundStyle(klarSubtle)

                                if let pw = brawlerPowers[top.key], pw > 0 {
                                    Text("P\(pw)")
                                        .font(.system(size: 10, weight: .black))
                                        .monospacedDigit()
                                        .foregroundStyle(pw >= 11 ? Color.white : klarMuted)
                                        .padding(.horizontal, 5)
                                        .padding(.vertical, 1.5)
                                        .background(pw >= 11 ? klarGreen : Color.black.opacity(0.08))
                                        .clipShape(RoundedRectangle(cornerRadius: 5, style: .continuous))
                                }

                                if hyperchargeKeys.contains(top.key) {
                                    Text("HC")
                                        .font(.system(size: 10, weight: .black))
                                        .foregroundStyle(Color.white)
                                        .padding(.horizontal, 5)
                                        .padding(.vertical, 1.5)
                                        .background(Color(hex: 0x9333EA))
                                        .clipShape(RoundedRectangle(cornerRadius: 5, style: .continuous))
                                }

                                if comfortKeys.contains(top.key) {
                                    HStack(spacing: 2) {
                                        Image(systemName: "heart.fill")
                                            .font(.system(size: 9, weight: .bold))
                                        Text("Main")
                                            .font(.system(size: 10, weight: .bold))
                                    }
                                    .foregroundStyle(Color(hex: 0xBE185D))
                                    .padding(.horizontal, 5)
                                    .padding(.vertical, 1.5)
                                    .background(Color(hex: 0xF9A8D4).opacity(0.32))
                                    .clipShape(RoundedRectangle(cornerRadius: 5, style: .continuous))
                                }
                            }
                        }
                    }

                    Spacer(minLength: 4)

                    VStack(alignment: .trailing, spacing: 1) {
                        Text("\(top.winPercentInt)%")
                            .font(.system(size: 36, weight: .black))
                            .monospacedDigit()
                            .foregroundStyle(top.winChance >= 0.5 ? klarGreen : klarRed)

                        HStack(spacing: 4) {
                            if showDelta {
                                Text(SlengineAnalytics.formatPoints(deltaVal, english: english))
                                    .font(.system(size: 11, weight: .bold))
                                    .monospacedDigit()
                                    .foregroundStyle(deltaVal >= 0 ? klarGreen : klarRed)
                            }
                            Text(edge.text)
                                .font(.system(size: 11, weight: .bold))
                                .foregroundStyle(klarSubtle)
                        }
                    }
                }

                // Reason chips + Counter-Rank-Gain chip (`.lvst`)
                if !top.reasons.isEmpty || top.counterRankGain >= 10 {
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 6) {
                            if top.counterRankGain >= 10 {
                                Text("+\(top.counterRankGain) \(english ? "spots" : "Plätze")")
                                    .font(.system(size: 12, weight: .bold))
                                    .monospacedDigit()
                                    .foregroundStyle(klarGreen)
                                    .padding(.horizontal, 9)
                                    .padding(.vertical, 5)
                                    .background(klarGreen.opacity(0.12))
                                    .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))
                                    .overlay(
                                        RoundedRectangle(cornerRadius: 8, style: .continuous)
                                            .stroke(klarGreen.opacity(0.35), lineWidth: 1)
                                    )
                            }

                            ForEach(top.reasons.prefix(3)) { reason in
                                HStack(spacing: 4) {
                                    Image(systemName: reason.isPositive ? "arrow.up.right" : "arrow.down.right")
                                        .font(.system(size: 10, weight: .bold))
                                        .foregroundStyle(reason.isPositive ? klarGreen : klarRed)
                                    Text(reason.text)
                                        .font(.system(size: 12, weight: .semibold))
                                        .foregroundStyle(klarMuted)
                                }
                                .padding(.horizontal, 9)
                                .padding(.vertical, 5)
                                .overlay(
                                    RoundedRectangle(cornerRadius: 8, style: .continuous)
                                        .stroke(Color.black.opacity(0.14), lineWidth: 1)
                                )
                            }
                        }
                    }
                }

                // Expected next picks (`DANACH`) + 1-Tap Apply (Single or Double-Pick Pair)
                HStack(spacing: 8) {
                    if !top.expectedLine.isEmpty {
                        Text(english ? "NEXT" : "DANACH")
                            .font(.system(size: 10, weight: .black))
                            .tracking(0.8)
                            .foregroundStyle(klarSubtle)

                        ForEach(Array(top.expectedLine.prefix(4).enumerated()), id: \.offset) { _, step in
                            HStack(spacing: 3) {
                                Circle()
                                    .fill(step.side == "a" ? SlesdraftsTheme.blue : SlesdraftsTheme.red)
                                    .frame(width: 5, height: 5)
                                BrawlerPortraitView(
                                    brawlerKey: step.key,
                                    size: 24,
                                    cornerRadius: 6,
                                    borderColor: Color.black.opacity(0.14),
                                    fallbackBackground: Color.black.opacity(0.08)
                                )
                            }
                        }
                    }

                    Spacer()

                    if let pKey = partnerKey, let pairAction = onApplyPair {
                        Button {
                            pairAction(top.key, pKey)
                        } label: {
                            Text(english ? "Apply Pair" : "Paar nehmen")
                                .font(.system(size: 12, weight: .bold))
                                .foregroundStyle(SlesdraftsTheme.textPrimary)
                                .padding(.horizontal, 12)
                                .padding(.vertical, 7)
                                .background(klarInk)
                                .clipShape(RoundedRectangle(cornerRadius: 9, style: .continuous))
                        }
                        .buttonStyle(.plain)
                    } else {
                        Button {
                            onApply(top.key)
                        } label: {
                            Text(english ? "Apply" : "Übernehmen")
                                .font(.system(size: 12, weight: .bold))
                                .foregroundStyle(SlesdraftsTheme.textPrimary)
                                .padding(.horizontal, 12)
                                .padding(.vertical, 7)
                                .background(klarInk)
                                .clipShape(RoundedRectangle(cornerRadius: 9, style: .continuous))
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
            .padding(16)
            .background(SlesdraftsTheme.textPrimary)
            .clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
        }
    }

    private func eyebrowTitle(isRedTurn: Bool, isPair: Bool) -> String {
        if english {
            if isRedTurn { return isPair ? "OPPONENT DOUBLE PICK · EXPECTED PAIR" : "OPPONENT TURN · LIKELY PICK" }
            return isPair ? "DOUBLE PICK · #1 BEST PAIR" : "YOUR TURN · #1 BEST MOVE"
        } else {
            if isRedTurn { return isPair ? "GEGNER DOPPEL-PICK · ERWARTETES PAAR" : "GEGNER AM ZUG · WAHRSCHEINLICHSTER PICK" }
            return isPair ? "DOPPEL-PICK · #1 BESTES PAAR" : "DU BIST DRAN · #1 BESTER ZUG"
        }
    }

    private func warningBanner(key: String, title: String) -> some View {
        HStack(spacing: 8) {
            BrawlerPortraitView(
                brawlerKey: key,
                size: 22,
                cornerRadius: 6,
                borderColor: SlesdraftsTheme.yellow.opacity(0.65)
            )
            Text(title)
                .font(.system(size: 12, weight: .semibold))
                .foregroundStyle(SlesdraftsTheme.yellow)
                .lineLimit(1)
            Spacer(minLength: 0)
        }
        .padding(.horizontal, 11)
        .padding(.vertical, 7)
        .background(SlesdraftsTheme.yellow.opacity(0.11))
        .clipShape(RoundedRectangle(cornerRadius: 11, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 11, style: .continuous)
                .stroke(SlesdraftsTheme.yellow.opacity(0.4), lineWidth: 1)
        )
    }

    private func banHeroCard(topBan: BanRecommendation) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 6) {
                Circle()
                    .fill(SlesdraftsTheme.yellow)
                    .frame(width: 7, height: 7)
                Text(english ? "BAN PHASE · #1 BEST BAN" : "BAN-PHASE · #1 BESTER BAN")
                    .font(.system(size: 11, weight: .black))
                    .tracking(0.8)
                    .foregroundStyle(SlesdraftsTheme.yellow)
                Spacer()
            }
            .padding(.horizontal, 2)

            VStack(alignment: .leading, spacing: 12) {
                HStack(spacing: 14) {
                    BrawlerPortraitView(
                        brawlerKey: topBan.key,
                        size: 72,
                        cornerRadius: 16,
                        borderColor: Color.black.opacity(0.14),
                        fallbackBackground: Color.black.opacity(0.08)
                    )

                    VStack(alignment: .leading, spacing: 4) {
                        Text(english ? "Ban \(topBan.displayName)" : "\(topBan.displayName) bannen")
                            .font(.system(size: 22, weight: .black))
                            .foregroundStyle(klarInk)
                            .lineLimit(1)
                        Text(topBan.reason)
                            .font(.system(size: 12.5, weight: .semibold))
                            .foregroundStyle(klarMuted)
                    }

                    Spacer()

                    Button {
                        onApply(topBan.key)
                    } label: {
                        Text(english ? "Ban" : "Bannen")
                            .font(.system(size: 12, weight: .bold))
                            .foregroundStyle(SlesdraftsTheme.textPrimary)
                            .padding(.horizontal, 12)
                            .padding(.vertical, 7)
                            .background(klarInk)
                            .clipShape(RoundedRectangle(cornerRadius: 9, style: .continuous))
                    }
                    .buttonStyle(.plain)
                }

                if evaluation.banRecommendations.count > 1 {
                    HStack(spacing: 8) {
                        ForEach(evaluation.banRecommendations.dropFirst().prefix(2)) { altBan in
                            Button {
                                onApply(altBan.key)
                            } label: {
                                HStack(spacing: 8) {
                                    BrawlerPortraitView(
                                        brawlerKey: altBan.key,
                                        size: 32,
                                        cornerRadius: 8,
                                        borderColor: Color.black.opacity(0.12),
                                        fallbackBackground: Color.black.opacity(0.06)
                                    )
                                    VStack(alignment: .leading, spacing: 1) {
                                        Text(altBan.displayName)
                                            .font(.system(size: 13, weight: .bold))
                                            .foregroundStyle(klarInk)
                                            .lineLimit(1)
                                        Text(altBan.reason)
                                            .font(.system(size: 10.5))
                                            .foregroundStyle(klarSubtle)
                                            .lineLimit(1)
                                    }
                                    Spacer(minLength: 0)
                                }
                                .padding(8)
                                .overlay(
                                    RoundedRectangle(cornerRadius: 10, style: .continuous)
                                        .stroke(Color.black.opacity(0.12), lineWidth: 1)
                                )
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
            }
            .padding(16)
            .background(SlesdraftsTheme.textPrimary)
            .clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))

            // Official `lvFruehBlock` (live-ui.js line 4224): Early top opening picks preview during Ban Phase!
            if !evaluation.recommendations.isEmpty {
                VStack(alignment: .leading, spacing: 8) {
                    Text(english ? "PRELIMINARY FIRST PICKS" : "ERSTE PICKS – VORLÄUFIG")
                        .font(.system(size: 10, weight: .bold))
                        .tracking(0.9)
                        .foregroundStyle(SlesdraftsTheme.textMuted)
                    HStack(spacing: 8) {
                        ForEach(evaluation.recommendations.prefix(4)) { rec in
                            HStack(spacing: 6) {
                                BrawlerPortraitView(brawlerKey: rec.key, size: 28, cornerRadius: 7)
                                VStack(alignment: .leading, spacing: 1) {
                                    Text(rec.displayName)
                                        .font(.system(size: 11.5, weight: .bold))
                                        .foregroundStyle(SlesdraftsTheme.textPrimary)
                                        .lineLimit(1)
                                    Text("\(rec.winPercentInt)%")
                                        .font(.system(size: 10, weight: .bold))
                                        .monospacedDigit()
                                        .foregroundStyle(SlesdraftsTheme.green)
                                }
                                Spacer(minLength: 0)
                            }
                            .padding(7)
                            .frame(maxWidth: .infinity)
                            .background(SlesdraftsTheme.surfaceElevated)
                            .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                            .overlay(
                                RoundedRectangle(cornerRadius: 10, style: .continuous)
                                    .stroke(SlesdraftsTheme.hairline, lineWidth: 1)
                            )
                        }
                    }
                }
                .slesCard(cornerRadius: 14, padding: 12)
            }
        }
    }
}
