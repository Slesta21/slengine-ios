import SwiftUI

struct WinChanceBarView: View {
    let blueChance: Double
    let isLoading: Bool
    let latencyMs: Int?
    var dataConfidence: Double = 0.75
    var eloEstimate: RankedEloEstimate? = nil
    var english: Bool = false

    private var clampedBlue: Double {
        min(0.99, max(0.01, blueChance))
    }

    private var bluePercent: Int {
        Int((clampedBlue * 100.0).rounded())
    }

    private var redPercent: Int {
        100 - bluePercent
    }

    private var bo3: Bo3SetDistribution {
        Bo3SetDistribution.compute(blueGameWinChance: clampedBlue)
    }

    private var edgeInfo: (text: String, tone: Int) {
        SlengineAnalytics.edgeLabel(winChance: clampedBlue, english: english)
    }

    private var confidenceLabel: String {
        if dataConfidence >= 0.72 {
            return english ? "Data: High" : "Daten: Hoch"
        } else if dataConfidence >= 0.45 {
            return english ? "Data: Medium" : "Daten: Mittel"
        } else {
            return english ? "Data: Low" : "Daten: Wenig"
        }
    }

    var body: some View {
        VStack(spacing: 10) {
            HStack(alignment: .firstTextBaseline) {
                HStack(alignment: .firstTextBaseline, spacing: 4) {
                    Text("\(bluePercent)%")
                        .font(.system(size: 28, weight: .heavy))
                        .monospacedDigit()
                        .foregroundStyle(SlesdraftsTheme.blue)
                    Text(english ? "BLUE" : "BLAU")
                        .font(.system(size: 11, weight: .bold))
                        .tracking(0.8)
                        .foregroundStyle(SlesdraftsTheme.textSecondary)
                }

                Spacer()

                VStack(spacing: 2) {
                    if isLoading {
                        ProgressView()
                            .tint(SlesdraftsTheme.textPrimary)
                            .scaleEffect(0.75)
                    } else {
                        Text(edgeInfo.text.uppercased())
                            .font(.system(size: 10, weight: .black))
                            .tracking(0.8)
                            .foregroundStyle(edgeInfo.tone > 0 ? SlesdraftsTheme.blue : (edgeInfo.tone < 0 ? SlesdraftsTheme.red : SlesdraftsTheme.textSecondary))
                    }

                    if let ms = latencyMs {
                        Text("\(confidenceLabel) · \(ms) ms")
                            .font(.system(size: 9.5, weight: .semibold))
                            .monospacedDigit()
                            .foregroundStyle(SlesdraftsTheme.textMuted)
                    }
                }

                Spacer()

                HStack(alignment: .firstTextBaseline, spacing: 4) {
                    Text(english ? "RED" : "ROT")
                        .font(.system(size: 11, weight: .bold))
                        .tracking(0.8)
                        .foregroundStyle(SlesdraftsTheme.textSecondary)
                    Text("\(redPercent)%")
                        .font(.system(size: 28, weight: .heavy))
                        .monospacedDigit()
                        .foregroundStyle(SlesdraftsTheme.red)
                }
            }

            GeometryReader { geo in
                let totalW = geo.size.width
                let blueW = max(8, totalW * clampedBlue)
                HStack(spacing: 2) {
                    RoundedRectangle(cornerRadius: 4, style: .continuous)
                        .fill(SlesdraftsTheme.blue)
                        .frame(width: max(0, blueW - 1))
                    RoundedRectangle(cornerRadius: 4, style: .continuous)
                        .fill(SlesdraftsTheme.red)
                }
                .animation(.easeOut(duration: 0.25), value: clampedBlue)
            }
            .frame(height: 8)

            Divider()
                .background(SlesdraftsTheme.hairline)

            // Exact calibrated Bo3 Set Distribution Curve (`lvBerg` Build 535) + Ranked ELO deltas
            Bo3CurveView(bo3: bo3, eloEstimate: eloEstimate, english: english)
        }
        .slesCard(cornerRadius: 16, padding: 14)
    }
}
