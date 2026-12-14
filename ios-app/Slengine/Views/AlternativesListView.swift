import SwiftUI

/// 1:1 SwiftUI replica of Slesdrafts `.lvbs` / `.lvbk` Top-4 Alternatives grid with portraits,
/// win bars, and Counter-Rank-Gain (`+N Pl.`) highlights.
struct AlternativesListView: View {
    let alternatives: [PickRecommendation]
    var isDoublePick: Bool = false
    var english: Bool = false
    /// Win chance of the acting team before this pick; suggestions show "+X" points relative to it.
    var teamChanceBefore: Double? = nil
    var comfortKeys: Set<String> = []
    var brawlerPowers: [String: Int] = [:]
    var hyperchargeKeys: Set<String> = []
    let onApply: (String) -> Void
    var onApplyPair: ((String, String) -> Void)? = nil

    private let columns = [
        GridItem(.flexible(), spacing: 8),
        GridItem(.flexible(), spacing: 8)
    ]

    var body: some View {
        if alternatives.isEmpty {
            EmptyView()
        } else {
            VStack(alignment: .leading, spacing: 10) {
                Text(
                    isDoublePick
                        ? (english ? "TOP-4 DUO ALTERNATIVES" : "TOP-4 DOPPEL-PICK ALTERNATIVEN")
                        : (english ? "TOP-4 ALTERNATIVES" : "TOP-4 ALTERNATIVEN")
                )
                    .font(.system(size: 10.5, weight: .bold))
                    .tracking(1.0)
                    .foregroundStyle(SlesdraftsTheme.textMuted)

                LazyVGrid(columns: columns, spacing: 8) {
                    ForEach(Array(alternatives.enumerated()), id: \.element.id) { index, rec in
                        let pct = rec.winPercentInt
                        let gain = teamChanceBefore.map { rec.winChance - $0 }
                        let accent: Color = gain.map { $0 >= 0.005 ? SlesdraftsTheme.green : ($0 <= -0.005 ? SlesdraftsTheme.red : SlesdraftsTheme.textPrimary) }
                            ?? (pct >= 52 ? SlesdraftsTheme.green : (pct < 47 ? SlesdraftsTheme.red : SlesdraftsTheme.textPrimary))
                        let barRatio = min(1.0, max(0.08, (Double(pct) - 35.0) / 30.0))
                        let partnerKey = isDoublePick ? rec.partnerKey : nil

                        Button {
                            if let pKey = partnerKey, let applyPair = onApplyPair {
                                applyPair(rec.key, pKey)
                            } else {
                                onApply(rec.key)
                            }
                        } label: {
                            VStack(alignment: .leading, spacing: 8) {
                                HStack(spacing: 6) {
                                    Text("\(index + 2)")
                                        .font(.system(size: 11, weight: .black))
                                        .monospacedDigit()
                                        .foregroundStyle(SlesdraftsTheme.textSecondary)
                                        .frame(width: 20, height: 20)
                                        .background(SlesdraftsTheme.surface)
                                        .clipShape(RoundedRectangle(cornerRadius: 6, style: .continuous))

                                    if let pKey = partnerKey {
                                        HStack(spacing: 3) {
                                            BrawlerPortraitView(brawlerKey: rec.key, size: 32, cornerRadius: 8)
                                            Text("+")
                                                .font(.system(size: 10, weight: .black))
                                                .foregroundStyle(SlesdraftsTheme.textMuted)
                                            BrawlerPortraitView(brawlerKey: pKey, size: 32, cornerRadius: 8)
                                        }
                                    } else {
                                        BrawlerPortraitView(brawlerKey: rec.key, size: 40, cornerRadius: 10)
                                    }

                                    Spacer(minLength: 2)

                                    Text(gain.map { SlengineAnalytics.formatPoints($0, english: english) } ?? "\(pct)%")
                                        .font(.system(size: 18, weight: .black))
                                        .monospacedDigit()
                                        .foregroundStyle(accent)
                                }

                                HStack(spacing: 4) {
                                    Text(
                                        partnerKey.map { "\(rec.displayName) + \(BrawlerCatalog.displayName(for: $0))" }
                                            ?? rec.displayName
                                    )
                                        .font(.system(size: partnerKey != nil ? 12.5 : 14, weight: .bold))
                                        .foregroundStyle(SlesdraftsTheme.textPrimary)
                                        .lineLimit(1)

                                    Spacer(minLength: 0)

                                    if let pw = brawlerPowers[rec.key], pw >= 11 {
                                        Text("P11")
                                            .font(.system(size: 9.5, weight: .black))
                                            .monospacedDigit()
                                            .foregroundStyle(Color.black)
                                            .padding(.horizontal, 4.5)
                                            .padding(.vertical, 1.5)
                                            .background(SlesdraftsTheme.green)
                                            .clipShape(RoundedRectangle(cornerRadius: 4, style: .continuous))
                                    }

                                    if hyperchargeKeys.contains(rec.key) {
                                        Text("HC")
                                            .font(.system(size: 9.5, weight: .black))
                                            .foregroundStyle(Color.white)
                                            .padding(.horizontal, 4.5)
                                            .padding(.vertical, 1.5)
                                            .background(Color(hex: 0x9333EA))
                                            .clipShape(RoundedRectangle(cornerRadius: 4, style: .continuous))
                                    }

                                    if comfortKeys.contains(rec.key) {
                                        Image(systemName: "heart.fill")
                                            .font(.system(size: 10, weight: .bold))
                                            .foregroundStyle(Color(hex: 0xF9A8D4))
                                    }

                                    if rec.counterRankGain >= 10 {
                                        Text("+\(rec.counterRankGain)")
                                            .font(.system(size: 10, weight: .black))
                                            .monospacedDigit()
                                            .foregroundStyle(SlesdraftsTheme.green)
                                            .padding(.horizontal, 5)
                                            .padding(.vertical, 2)
                                            .background(SlesdraftsTheme.green.opacity(0.14))
                                            .clipShape(Capsule())
                                    }
                                }

                                GeometryReader { geo in
                                    ZStack(alignment: .leading) {
                                        Capsule()
                                            .fill(SlesdraftsTheme.surface)
                                        Capsule()
                                            .fill(accent)
                                            .frame(width: geo.size.width * barRatio)
                                    }
                                }
                                .frame(height: 4)

                                if let topReason = rec.reasons.first {
                                    Text(topReason.text)
                                        .font(.system(size: 11))
                                        .foregroundStyle(SlesdraftsTheme.textSecondary)
                                        .lineLimit(1)
                                }
                            }
                            .padding(11)
                            .background(SlesdraftsTheme.surfaceElevated)
                            .clipShape(RoundedRectangle(cornerRadius: 13, style: .continuous))
                            .overlay(
                                RoundedRectangle(cornerRadius: 13, style: .continuous)
                                    .stroke(SlesdraftsTheme.hairline, lineWidth: 1)
                            )
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
            .slesCard()
        }
    }
}
