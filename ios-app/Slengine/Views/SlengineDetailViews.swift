import SwiftUI
import UIKit

// MARK: - 1) Chess-Style Pick Grade Custom Vector Icon (1:1 port of `NOTE_P` in live-ui.js, ZERO emojis)

struct PickGradeVectorIcon: View {
    let grade: PickGrade
    var size: CGFloat = 18

    var body: some View {
        ZStack {
            Circle()
                .fill(Color(hex: grade.colorHex))
                .frame(width: size, height: size)

            Canvas { ctx, canvasSize in
                let w = canvasSize.width
                let h = canvasSize.height
                let s = min(w, h)
                let ink = Color(hex: 0x0A0A0A)
                // Coordinate space maps 0...12 (exact SVG viewBox="0 0 12 12" from `NOTE_P`)
                func pt(_ x: CGFloat, _ y: CGFloat) -> CGPoint {
                    CGPoint(x: (x / 12.0) * s, y: (y / 12.0) * s)
                }

                switch grade {
                case .brill:
                    // Diamond: M6 1.5 L10 6 L6 10.5 L2 6 Z
                    var p = Path()
                    p.move(to: pt(6, 1.8))
                    p.addLine(to: pt(10, 6))
                    p.addLine(to: pt(6, 10.2))
                    p.addLine(to: pt(2, 6))
                    p.closeSubpath()
                    ctx.fill(p, with: .color(ink))

                case .best:
                    // 5-point Star
                    var p = Path()
                    let pts: [(CGFloat, CGFloat)] = [
                        (6, 1.5), (7.3, 4.4), (10.5, 4.7), (8.1, 6.8), (8.9, 10.1),
                        (6, 8.3), (3.1, 10.1), (3.9, 6.8), (1.5, 4.7), (4.7, 4.4)
                    ]
                    p.move(to: pt(pts[0].0, pts[0].1))
                    for item in pts.dropFirst() {
                        p.addLine(to: pt(item.0, item.1))
                    }
                    p.closeSubpath()
                    ctx.fill(p, with: .color(ink))

                case .gut:
                    // Up Arrow: M6 2.3 L9.8 6.4 H7.3 V9.8 H4.7 V6.4 H2.2 Z
                    var p = Path()
                    p.move(to: pt(6, 2.2))
                    p.addLine(to: pt(9.8, 6.4))
                    p.addLine(to: pt(7.4, 6.4))
                    p.addLine(to: pt(7.4, 9.8))
                    p.addLine(to: pt(4.6, 9.8))
                    p.addLine(to: pt(4.6, 6.4))
                    p.addLine(to: pt(2.2, 6.4))
                    p.closeSubpath()
                    ctx.fill(p, with: .color(ink))

                case .komf:
                    // Heart
                    var p = Path()
                    p.move(to: pt(6, 9.8))
                    p.addCurve(to: pt(2.0, 5.0), control1: pt(3.2, 8.0), control2: pt(2.0, 6.7))
                    p.addCurve(to: pt(6.0, 3.8), control1: pt(2.0, 3.1), control2: pt(4.3, 2.2))
                    p.addCurve(to: pt(10.0, 5.0), control1: pt(7.7, 2.2), control2: pt(10.0, 3.1))
                    p.addCurve(to: pt(6.0, 9.8), control1: pt(10.0, 6.7), control2: pt(8.8, 8.0))
                    p.closeSubpath()
                    ctx.fill(p, with: .color(ink))

                case .ok:
                    // Horizontal Bar
                    let rect = CGRect(x: s * 0.22, y: s * 0.42, width: s * 0.56, height: s * 0.16)
                    ctx.fill(Path(roundedRect: rect, cornerRadius: s * 0.08), with: .color(ink))

                case .ung:
                    // Down Arrow
                    var p = Path()
                    p.move(to: pt(6, 9.8))
                    p.addLine(to: pt(9.8, 5.6))
                    p.addLine(to: pt(7.4, 5.6))
                    p.addLine(to: pt(7.4, 2.2))
                    p.addLine(to: pt(4.6, 2.2))
                    p.addLine(to: pt(4.6, 5.6))
                    p.addLine(to: pt(2.2, 5.6))
                    p.closeSubpath()
                    ctx.fill(p, with: .color(ink))

                case .fehl:
                    // Cross (X)
                    var p = Path()
                    p.move(to: pt(3.2, 3.2))
                    p.addLine(to: pt(8.8, 8.8))
                    p.move(to: pt(8.8, 3.2))
                    p.addLine(to: pt(3.2, 8.8))
                    ctx.stroke(p, with: .color(ink), style: StrokeStyle(lineWidth: max(1.6, s * 0.16), lineCap: .round))

                case .patz:
                    // Double Exclamation / Blunder bar + dot
                    let bar = CGRect(x: s * 0.42, y: s * 0.20, width: s * 0.16, height: s * 0.40)
                    ctx.fill(Path(roundedRect: bar, cornerRadius: s * 0.08), with: .color(ink))
                    let dot = CGRect(x: s * 0.41, y: s * 0.69, width: s * 0.18, height: s * 0.18)
                    ctx.fill(Path(ellipseIn: dot), with: .color(ink))
                }
            }
            .frame(width: size * 0.78, height: size * 0.78)
        }
        .overlay(
            Circle()
                .stroke(Color.black.opacity(0.65), lineWidth: 1.2)
        )
    }
}

// MARK: - 2) Calibrated Bo3 Set Distribution Curve (`lvBerg` from live-ui.js Build 535)

struct Bo3CurveView: View {
    let bo3: Bo3SetDistribution
    var eloEstimate: RankedEloEstimate? = nil
    var english: Bool = false

    private var vals: [Double] { bo3.values }
    private var topIdx: Int { bo3.mostLikelyIndex }

    var body: some View {
        let mx = max(0.32, vals.max() ?? 0.5)
        let setBlue = bo3.blueSetPercent
        let verdictPrefix: String = {
            if setBlue >= 62 { return english ? "Clear lead · most likely " : "Klar vorn · wahrsch. " }
            if setBlue >= 53 { return english ? "Narrow lead · most likely " : "Knapp vorn · wahrsch. " }
            if setBlue >= 47 { return english ? "Even set · most likely " : "Ausgeglichen · wahrsch. " }
            if setBlue >= 38 { return english ? "Narrowly behind · most likely " : "Knapp hinten · wahrsch. " }
            return english ? "Clearly behind · most likely " : "Klar hinten · wahrsch. "
        }()
        let spacedMostLikely = bo3.mostLikelyLabel.replacingOccurrences(of: ":", with: " : ")
        let expectedElo: Int? = eloEstimate?.expectedElo(for: bo3)

        VStack(spacing: 10) {
            // Centered verdict line matching official slesdrafts.com Bo3 Set Card
            HStack(spacing: 0) {
                Text(verdictPrefix)
                    .font(.system(size: 11.5, weight: .semibold))
                    .foregroundStyle(SlesdraftsTheme.textSecondary)
                Text(spacedMostLikely)
                    .font(.system(size: 12, weight: .black))
                    .monospacedDigit()
                    .foregroundStyle(topIdx < 2 ? SlesdraftsTheme.blue : SlesdraftsTheme.red)
            }
            .frame(maxWidth: .infinity)

            // 4 Official Slesdrafts Rounded Vertical Bo3 Outcome Bars (`2:0`, `2:1`, `1:2`, `0:2`) + ELO stakes below
            HStack(alignment: .bottom, spacing: 8) {
                ForEach(0..<4, id: \.self) { i in
                    let pct = Int((vals[i] * 100.0).rounded())
                    let isTop = (i == topIdx)
                    let barHeight = max(18.0, CGFloat(vals[i] / mx) * 62.0)
                    let barColor: Color = {
                        if i < 2 {
                            return (i == 0 || isTop) ? SlesdraftsTheme.blue : Color(hex: 0x3E5F8F)
                        } else {
                            return (i == 3 || isTop) ? SlesdraftsTheme.red : Color(hex: 0x8F3E4B)
                        }
                    }()

                    VStack(spacing: 5) {
                        Text("\(pct) %")
                            .font(.system(size: isTop ? 12 : 11, weight: isTop ? .black : .bold))
                            .monospacedDigit()
                            .foregroundStyle(isTop ? SlesdraftsTheme.textPrimary : SlesdraftsTheme.textSecondary)

                        RoundedRectangle(cornerRadius: 8, style: .continuous)
                            .fill(barColor)
                            .frame(height: barHeight)

                        Text(Bo3SetDistribution.labels[i])
                            .font(.system(size: 11.5, weight: isTop ? .black : .semibold))
                            .monospacedDigit()
                            .foregroundStyle(isTop ? SlesdraftsTheme.textPrimary : SlesdraftsTheme.textMuted)
                            .padding(.top, 1)

                        if let elo = eloEstimate {
                            let delta = elo.values[i]
                            Text(RankedEloEstimate.formatDelta(delta))
                                .font(.system(size: 11, weight: .black))
                                .monospacedDigit()
                                .foregroundStyle(delta >= 0 ? SlesdraftsTheme.green : SlesdraftsTheme.red)
                        }
                    }
                    .frame(maxWidth: .infinity)
                }
            }

            if let elo = eloEstimate, let exp = expectedElo {
                HStack(spacing: 4) {
                    Text(english ? "Expected Elo" : "Erwartetes Elo")
                        .font(.system(size: 11.5, weight: .semibold))
                        .foregroundStyle(SlesdraftsTheme.textMuted)
                    Text(RankedEloEstimate.formatDelta(exp))
                        .font(.system(size: 11.5, weight: .black))
                        .monospacedDigit()
                        .foregroundStyle(exp >= 0 ? SlesdraftsTheme.green : SlesdraftsTheme.red)
                    if let stand = elo.setScore {
                        Text("· \(english ? "Score" : "Stand") \(stand)")
                            .font(.system(size: 10.5, weight: .bold))
                            .monospacedDigit()
                            .foregroundStyle(SlesdraftsTheme.textSecondary)
                    }
                }
                .frame(maxWidth: .infinity)
                .padding(.top, 2)
            }
        }
    }
}

// MARK: - 3) Win-Chance Trajectory Curve (`lvKurve` from live-ui.js)

struct WinHistoryCurveView: View {
    let history: [PickHistoryEntry]
    var english: Bool = false

    var body: some View {
        if history.isEmpty {
            EmptyView()
        } else {
            VStack(alignment: .leading, spacing: 8) {
                HStack {
                    Text(english ? "DRAFT TRAJECTORY" : "DRAFT-VERLAUF")
                        .font(.system(size: 10.5, weight: .bold))
                        .tracking(0.9)
                        .foregroundStyle(SlesdraftsTheme.textMuted)
                    Spacer()
                    Text("50%")
                        .font(.system(size: 10, weight: .semibold))
                        .monospacedDigit()
                        .foregroundStyle(SlesdraftsTheme.textMuted)
                }

                GeometryReader { geo in
                    let w = geo.size.width
                    let h = geo.size.height
                    let points: [Double] = [0.5] + history.map(\.blueChanceAfter)
                    let count = max(1, points.count - 1)
                    let stepX = w / CGFloat(count)

                    ZStack {
                        // 50% horizontal midline
                        Path { p in
                            p.move(to: CGPoint(x: 0, y: h * 0.5))
                            p.addLine(to: CGPoint(x: w, y: h * 0.5))
                        }
                        .stroke(SlesdraftsTheme.hairlineStrong, style: StrokeStyle(lineWidth: 1, dash: [4, 3]))

                        // Polyline of Blue win chance
                        Path { p in
                            for (idx, val) in points.enumerated() {
                                let clamped = min(0.95, max(0.05, val))
                                let x = CGFloat(idx) * stepX
                                let y = h * (1.0 - CGFloat(clamped))
                                if idx == 0 { p.move(to: CGPoint(x: x, y: y)) }
                                else { p.addLine(to: CGPoint(x: x, y: y)) }
                            }
                        }
                        .stroke(SlesdraftsTheme.textPrimary, style: StrokeStyle(lineWidth: 2, lineCap: .round, lineJoin: .round))

                        // Grade-colored dots at each pick
                        ForEach(Array(history.enumerated()), id: \.offset) { idx, entry in
                            let clamped = min(0.95, max(0.05, entry.blueChanceAfter))
                            let x = CGFloat(idx + 1) * stepX
                            let y = h * (1.0 - CGFloat(clamped))
                            Circle()
                                .fill(Color(hex: entry.grade.colorHex))
                                .frame(width: 9, height: 9)
                                .overlay(Circle().stroke(Color.black, lineWidth: 1.5))
                                .position(x: x, y: y)
                        }
                    }
                }
                .frame(height: 68)
            }
            .slesCard(cornerRadius: 14, padding: 12)
        }
    }
}

// MARK: - 4) Advantage Breakdown ("Woher kommt der Vorteil?" / `anteile`)

struct AdvantageBreakdownView: View {
    let breakdown: AdvantageBreakdown
    var english: Bool = false

    private var rows: [(label: String, value: Double)] {
        [
            (english ? "Map strength" : "Map-Stärke", breakdown.mapPoints),
            (english ? "Pick & Ban" : "Pick & Ban", breakdown.pickBanPoints),
            (english ? "Synergies" : "Synergien", breakdown.synergyPoints),
            (english ? "Counters" : "Konter", breakdown.counterPoints)
        ]
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(english ? "WHERE THE EDGE COMES FROM" : "WOHER KOMMT DER VORTEIL?")
                .font(.system(size: 10.5, weight: .bold))
                .tracking(0.9)
                .foregroundStyle(SlesdraftsTheme.textMuted)

            let maxAbs = max(4.0, rows.map { abs($0.value) }.max() ?? 4.0)

            VStack(spacing: 8) {
                ForEach(rows, id: \.label) { row in
                    HStack(spacing: 10) {
                        Text(row.label)
                            .font(.system(size: 12, weight: .semibold))
                            .foregroundStyle(SlesdraftsTheme.textSecondary)
                            .frame(width: 92, alignment: .leading)

                        // Centered divergence bar
                        GeometryReader { geo in
                            let half = geo.size.width / 2.0
                            let frac = CGFloat(min(1.0, abs(row.value) / maxAbs))
                            let barW = max(2, half * frac)
                            ZStack(alignment: .leading) {
                                Capsule()
                                    .fill(SlesdraftsTheme.surfaceElevated)
                                    .frame(height: 6)

                                Rectangle()
                                    .fill(SlesdraftsTheme.hairlineStrong)
                                    .frame(width: 1, height: 10)
                                    .offset(x: half - 0.5)

                                RoundedRectangle(cornerRadius: 3, style: .continuous)
                                    .fill(row.value >= 0 ? SlesdraftsTheme.green : SlesdraftsTheme.red)
                                    .frame(width: barW, height: 6)
                                    .offset(x: row.value >= 0 ? half : (half - barW))
                            }
                            .frame(maxHeight: .infinity)
                        }
                        .frame(height: 14)

                        Text(SlengineAnalytics.formatPoints(row.value / 100.0, english: english))
                            .font(.system(size: 12, weight: .bold))
                            .monospacedDigit()
                            .foregroundStyle(row.value >= 0.05 ? SlesdraftsTheme.green : (row.value <= -0.05 ? SlesdraftsTheme.red : SlesdraftsTheme.textMuted))
                            .frame(width: 48, alignment: .trailing)
                    }
                }
            }
        }
        .slesCard(cornerRadius: 14, padding: 14)
    }
}

// MARK: - 5) Live Matchup Matrix (`matchups`)

struct MatchupMatrixView: View {
    let matchups: MatchupSummary
    var english: Bool = false

    private var ownKeys: [String] {
        var seen: [String] = []
        for c in matchups.cells where !seen.contains(c.ownKey) { seen.append(c.ownKey) }
        return seen
    }

    private var enemyKeys: [String] {
        var seen: [String] = []
        for c in matchups.cells where !seen.contains(c.enemyKey) { seen.append(c.enemyKey) }
        return seen
    }

    var body: some View {
        if ownKeys.isEmpty || enemyKeys.isEmpty {
            EmptyView()
        } else {
            VStack(alignment: .leading, spacing: 10) {
                HStack {
                    Text(english ? "MATCHUP MATRIX (BLUE VS RED)" : "MATCHUP-MATRIX (BLAU VS ROT)")
                        .font(.system(size: 10.5, weight: .bold))
                        .tracking(0.9)
                        .foregroundStyle(SlesdraftsTheme.textMuted)
                    Spacer()
                    Text("pp")
                        .font(.system(size: 10, weight: .semibold))
                        .foregroundStyle(SlesdraftsTheme.textMuted)
                }

                VStack(spacing: 6) {
                    // Header row (enemy portraits)
                    HStack(spacing: 6) {
                        Color.clear.frame(width: 34, height: 28)
                        ForEach(enemyKeys, id: \.self) { enemy in
                            BrawlerPortraitView(
                                brawlerKey: enemy,
                                size: 28,
                                cornerRadius: 7,
                                borderColor: SlesdraftsTheme.red.opacity(0.6)
                            )
                            .frame(maxWidth: .infinity)
                        }
                    }

                    // Matrix rows (blue portrait + edge cells)
                    ForEach(ownKeys, id: \.self) { own in
                        HStack(spacing: 6) {
                            BrawlerPortraitView(
                                brawlerKey: own,
                                size: 30,
                                cornerRadius: 7,
                                borderColor: SlesdraftsTheme.blue.opacity(0.6)
                            )
                            .frame(width: 34)

                            ForEach(enemyKeys, id: \.self) { enemy in
                                let pts = matchups.cells.first { $0.ownKey == own && $0.enemyKey == enemy }?.edgePoints ?? 0
                                let cellColor: Color = pts >= 1.0 ? SlesdraftsTheme.green : (pts <= -1.0 ? SlesdraftsTheme.red : SlesdraftsTheme.textSecondary)
                                Text(SlengineAnalytics.formatPoints(pts / 100.0, english: english))
                                    .font(.system(size: 11.5, weight: .bold))
                                    .monospacedDigit()
                                    .foregroundStyle(cellColor)
                                    .frame(maxWidth: .infinity)
                                    .frame(height: 30)
                                    .background(cellColor.opacity(abs(pts) >= 1.0 ? 0.14 : 0.06))
                                    .clipShape(RoundedRectangle(cornerRadius: 7, style: .continuous))
                            }
                        }
                    }
                }
            }
            .slesCard(cornerRadius: 14, padding: 14)
        }
    }
}

// MARK: - 6) Full End-of-Draft Report Card (`lvZeugnis` after 6 Picks)

struct DraftReportCardView: View {
    let evaluation: SlengineEvaluation
    let history: [PickHistoryEntry]
    var eloEstimate: RankedEloEstimate? = nil
    var matchStatusText: String? = nil
    var isPollingMatch: Bool = false
    var hasAccount: Bool = false
    var english: Bool = false
    let onNewDraft: () -> Void
    var onCheckMatchNow: (() -> Void)? = nil
    var onConnectAccount: (() -> Void)? = nil

    private var blueAcc: Int? { SlengineAnalytics.teamAccuracy(history: history, team: .blue) }
    private var redAcc: Int? { SlengineAnalytics.teamAccuracy(history: history, team: .red) }

    private var bestMove: PickHistoryEntry? {
        history.min(by: { $0.loss < $1.loss })
    }

    private var worstMove: PickHistoryEntry? {
        history.filter { $0.loss >= 0.04 }.max(by: { $0.loss < $1.loss })
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            // Winner Header
            HStack(alignment: .top) {
                VStack(alignment: .leading, spacing: 4) {
                    Text(english ? "DRAFT REPORT CARD" : "DRAFT-ZEUGNIS")
                        .font(.system(size: 10.5, weight: .black))
                        .tracking(1.0)
                        .foregroundStyle(SlesdraftsTheme.green)

                    let blueWon = evaluation.blueWinChance >= 0.5
                    let pct = blueWon ? evaluation.blueWinPercent : (100 - evaluation.blueWinPercent)
                    Text(english
                         ? (blueWon ? "Blue edge (\(pct)%)" : "Red edge (\(pct)%)")
                         : (blueWon ? "Vorteil Blau (\(pct)%)" : "Vorteil Rot (\(pct)%)"))
                        .font(.system(size: 22, weight: .black))
                        .foregroundStyle(SlesdraftsTheme.textPrimary)
                }

                Spacer()

                Button(action: onNewDraft) {
                    Text(english ? "Next Draft" : "Nächster Draft")
                        .font(.system(size: 12.5, weight: .bold))
                        .foregroundStyle(Color.black)
                        .padding(.horizontal, 12)
                        .padding(.vertical, 8)
                        .background(SlesdraftsTheme.textPrimary)
                        .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                }
                .buttonStyle(.plain)
            }

            // Post-Game Ranked ELO 2:0 / 2:1 / 1:2 / 0:2 Estimation Box (exact port of Claude's `lvEloErg`)
            VStack(alignment: .leading, spacing: 8) {
                HStack {
                    Text(english ? "RANKED ELO ESTIMATE (AFTER GAME)" : "ELO-SCHÄTZUNG NACH DEM SPIEL")
                        .font(.system(size: 10, weight: .black))
                        .tracking(0.8)
                        .foregroundStyle(SlesdraftsTheme.textMuted)
                    Spacer()
                    if hasAccount, let checkAction = onCheckMatchNow {
                        Button(action: checkAction) {
                            HStack(spacing: 4) {
                                if isPollingMatch {
                                    ProgressView()
                                        .scaleEffect(0.6)
                                        .tint(SlesdraftsTheme.textPrimary)
                                } else {
                                    Image(systemName: "arrow.clockwise")
                                        .font(.system(size: 10, weight: .bold))
                                }
                                Text(english ? "Check Battlelog" : "Elo abrufen")
                                    .font(.system(size: 10.5, weight: .bold))
                            }
                            .foregroundStyle(SlesdraftsTheme.textPrimary)
                            .padding(.horizontal, 8)
                            .padding(.vertical, 4)
                            .background(SlesdraftsTheme.surface)
                            .clipShape(Capsule())
                            .overlay(Capsule().stroke(SlesdraftsTheme.hairlineStrong, lineWidth: 1))
                        }
                        .buttonStyle(.plain)
                    } else if !hasAccount, let connectAction = onConnectAccount {
                        Button(action: connectAction) {
                            Text(english ? "+ Connect Account" : "+ Account verbinden")
                                .font(.system(size: 10.5, weight: .bold))
                                .foregroundStyle(Color.black)
                                .padding(.horizontal, 9)
                                .padding(.vertical, 4)
                                .background(SlesdraftsTheme.textPrimary)
                                .clipShape(Capsule())
                        }
                        .buttonStyle(.plain)
                    }
                }

                if let elo = eloEstimate {
                    HStack(spacing: 6) {
                        ForEach(0..<4, id: \.self) { idx in
                            let delta = elo.values[idx]
                            VStack(spacing: 2) {
                                Text(Bo3SetDistribution.labels[idx])
                                    .font(.system(size: 10.5, weight: .bold))
                                    .foregroundStyle(SlesdraftsTheme.textSecondary)
                                Text(RankedEloEstimate.formatDelta(delta))
                                    .font(.system(size: 14, weight: .black))
                                    .monospacedDigit()
                                    .foregroundStyle(delta >= 0 ? SlesdraftsTheme.green : SlesdraftsTheme.red)
                            }
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 7)
                            .background(SlesdraftsTheme.surface)
                            .clipShape(RoundedRectangle(cornerRadius: 9, style: .continuous))
                            .overlay(
                                RoundedRectangle(cornerRadius: 9, style: .continuous)
                                    .stroke(SlesdraftsTheme.hairline, lineWidth: 1)
                            )
                        }
                    }

                    if let status = matchStatusText {
                        Text(status)
                            .font(.system(size: 11, weight: .semibold))
                            .foregroundStyle(elo.isFromLobby ? SlesdraftsTheme.green : SlesdraftsTheme.textSecondary)
                    }
                } else {
                    Text(english
                         ? "Connect your Brawl Stars tag to see exact 2:0 / 2:1 / 1:2 / 0:2 ELO gain & loss after each game."
                         : "Verbinde deinen Brawl-Stars-Tag für genaue 2:0 / 2:1 / 1:2 / 0:2 Elo-Schätzung nach jedem Spiel.")
                        .font(.system(size: 11.5))
                        .foregroundStyle(SlesdraftsTheme.textSecondary)
                }
            }
            .padding(11)
            .background(SlesdraftsTheme.surfaceElevated)
            .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
            .overlay(
                RoundedRectangle(cornerRadius: 12, style: .continuous)
                    .stroke(SlesdraftsTheme.hairline, lineWidth: 1)
            )

            // Team Accuracy Comparison (exact `lvGenau` 0–100)
            if blueAcc != nil || redAcc != nil {
                HStack(spacing: 10) {
                    accuracyBox(
                        title: english ? "BLUE ACCURACY" : "GENAUIGKEIT BLAU",
                        score: blueAcc,
                        accent: SlesdraftsTheme.blue
                    )
                    accuracyBox(
                        title: english ? "RED ACCURACY" : "GENAUIGKEIT ROT",
                        score: redAcc,
                        accent: SlesdraftsTheme.red
                    )
                }
            }

            // Highlights (Best Move + Biggest Blunder)
            if bestMove != nil || worstMove != nil {
                HStack(spacing: 8) {
                    if let best = bestMove {
                        highlightPill(
                            title: english ? "Best move" : "Bester Zug",
                            entry: best,
                            accent: Color(hex: best.grade.colorHex)
                        )
                    }
                    if let worst = worstMove {
                        highlightPill(
                            title: english ? "Biggest mistake" : "Größter Fehler",
                            entry: worst,
                            accent: Color(hex: worst.grade.colorHex)
                        )
                    }
                }
            }

            // Graded Pick-by-Pick List
            if !history.isEmpty {
                VStack(spacing: 6) {
                    ForEach(Array(history.enumerated()), id: \.element.id) { idx, entry in
                        HStack(spacing: 10) {
                            Text("#\(idx + 1)")
                                .font(.system(size: 11, weight: .bold))
                                .monospacedDigit()
                                .foregroundStyle(entry.team == .blue ? SlesdraftsTheme.blue : SlesdraftsTheme.red)
                                .frame(width: 24, alignment: .leading)

                            BrawlerPortraitView(
                                brawlerKey: entry.brawlerKey,
                                size: 32,
                                cornerRadius: 8,
                                borderColor: entry.rank == 1 ? Color(hex: 0xE8C35A) : (entry.rank == 2 ? Color(hex: 0xC9CED6) : SlesdraftsTheme.hairlineStrong)
                            )

                            VStack(alignment: .leading, spacing: 1) {
                                Text(BrawlerCatalog.displayName(for: entry.brawlerKey))
                                    .font(.system(size: 13, weight: .bold))
                                    .foregroundStyle(SlesdraftsTheme.textPrimary)
                                Text(entry.grade.shortLabel(english: english))
                                    .font(.system(size: 10.5, weight: .semibold))
                                    .foregroundStyle(Color(hex: entry.grade.colorHex))
                            }

                            Spacer()

                            if let better = entry.notableBetterKey {
                                HStack(spacing: 4) {
                                    Text(english ? "better:" : "besser:")
                                        .font(.system(size: 10, weight: .medium))
                                        .foregroundStyle(SlesdraftsTheme.textMuted)
                                    BrawlerPortraitView(brawlerKey: better, size: 22, cornerRadius: 5)
                                }
                            }

                            Text(SlengineAnalytics.formatPoints(entry.deltaFromBefore, english: english))
                                .font(.system(size: 12, weight: .bold))
                                .monospacedDigit()
                                .foregroundStyle(entry.deltaFromBefore >= 0 ? SlesdraftsTheme.green : SlesdraftsTheme.red)
                                .frame(width: 44, alignment: .trailing)

                            PickGradeVectorIcon(grade: entry.grade, size: 20)
                        }
                        .padding(.horizontal, 10)
                        .padding(.vertical, 6)
                        .background(SlesdraftsTheme.surfaceElevated)
                        .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                    }
                }
            }
        }
        .slesCard(cornerRadius: 18, padding: 16)
    }

    private func accuracyBox(title: String, score: Int?, accent: Color) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(title)
                .font(.system(size: 9.5, weight: .bold))
                .tracking(0.6)
                .foregroundStyle(SlesdraftsTheme.textMuted)
            Text(score.map { "\($0)%" } ?? "–")
                .font(.system(size: 24, weight: .black))
                .monospacedDigit()
                .foregroundStyle(accent)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(11)
        .background(SlesdraftsTheme.surfaceElevated)
        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .stroke(SlesdraftsTheme.hairline, lineWidth: 1)
        )
    }

    private func highlightPill(title: String, entry: PickHistoryEntry, accent: Color) -> some View {
        HStack(spacing: 8) {
            BrawlerPortraitView(brawlerKey: entry.brawlerKey, size: 28, cornerRadius: 7)
            VStack(alignment: .leading, spacing: 1) {
                Text(title)
                    .font(.system(size: 9.5, weight: .bold))
                    .foregroundStyle(SlesdraftsTheme.textMuted)
                Text(BrawlerCatalog.displayName(for: entry.brawlerKey))
                    .font(.system(size: 12.5, weight: .bold))
                    .foregroundStyle(accent)
                    .lineLimit(1)
            }
            Spacer(minLength: 0)
            PickGradeVectorIcon(grade: entry.grade, size: 18)
        }
        .padding(8)
        .frame(maxWidth: .infinity)
        .background(SlesdraftsTheme.surfaceElevated)
        .clipShape(RoundedRectangle(cornerRadius: 11, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 11, style: .continuous)
                .stroke(SlesdraftsTheme.hairline, lineWidth: 1)
        )
    }
}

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
                                            .font(.system(size: 13, weight: .bold))
                                            .foregroundStyle(SlesdraftsTheme.yellow)
                                        Text(
                                            settings.english
                                                ? "Choose Favorite Brawlers (\(settings.favoriteBrawlerKeys.count))"
                                                : "Favoriten-Brawler wählen (\(settings.favoriteBrawlerKeys.count))"
                                        )
                                        .font(.system(size: 13, weight: .bold))
                                        .foregroundStyle(SlesdraftsTheme.textPrimary)
                                        Spacer()
                                        Image(systemName: "chevron.right")
                                            .font(.system(size: 11, weight: .semibold))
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
                                        .font(.system(size: 12.5, weight: .medium))
                                        .foregroundStyle(SlesdraftsTheme.textSecondary)
                                    Spacer()
                                    Button(action: onRefresh) {
                                        Text(settings.english ? "Refresh" : "Neu laden")
                                            .font(.system(size: 12, weight: .bold))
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
                .font(.system(size: 10.5, weight: .bold))
                .tracking(0.9)
                .foregroundStyle(SlesdraftsTheme.textMuted)
            content()
        }
        .slesCard(cornerRadius: 14, padding: 14)
    }

    private func optionPill(title: String, selected: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title)
                .font(.system(size: 12.5, weight: .bold))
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
                .font(.system(size: 13.5, weight: .semibold))
                .foregroundStyle(SlesdraftsTheme.textPrimary)
        }
        .tint(SlesdraftsTheme.green)
    }

    private func rankPickerRow(label: String, accent: Color, selection: Binding<Int>) -> some View {
        let names = settings.english ? rankNamesEN : rankNamesDE
        return HStack(spacing: 8) {
            Text(label)
                .font(.system(size: 13.5, weight: .bold))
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
                                .font(.system(size: 12, weight: .bold))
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
                                    .font(.system(size: 12, weight: .bold))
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
                                                    .font(.system(size: 12, weight: .black))
                                                    .foregroundStyle(Color.black)
                                                    .padding(4)
                                                    .background(SlesdraftsTheme.yellow)
                                                    .clipShape(Circle())
                                                    .offset(x: 4, y: -4)
                                            }
                                        }
                                        HStack(spacing: 3) {
                                            Text(info.displayName)
                                                .font(.system(size: 12, weight: .bold))
                                                .foregroundStyle(isSelected ? SlesdraftsTheme.yellow : SlesdraftsTheme.textPrimary)
                                                .lineLimit(1)
                                            if isP11 {
                                                Text("P11")
                                                    .font(.system(size: 8.5, weight: .black))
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
                                            .font(.system(size: 19, weight: .black))
                                            .foregroundStyle(SlesdraftsTheme.textPrimary)
                                        Text("\(acc.displayTag) · \(acc.trophies) Trophäen")
                                            .font(.system(size: 12, weight: .semibold))
                                            .monospacedDigit()
                                            .foregroundStyle(SlesdraftsTheme.textSecondary)
                                    }
                                    Spacer()
                                    if let elo = acc.rankedElo {
                                        VStack(alignment: .trailing, spacing: 1) {
                                            Text("\(elo)")
                                                .font(.system(size: 22, weight: .black))
                                                .monospacedDigit()
                                                .foregroundStyle(SlesdraftsTheme.green)
                                            Text("ELO")
                                                .font(.system(size: 10, weight: .bold))
                                                .foregroundStyle(SlesdraftsTheme.textMuted)
                                        }
                                    }
                                }

                                if let elo = accountService.lobbyEloEstimate {
                                    VStack(alignment: .leading, spacing: 6) {
                                        Text(elo.isFromLobby
                                             ? (english ? "CURRENT LOBBY ELO STAKES" : "AKTUELLE LOBBY-ELO-SCHÄTZUNG")
                                             : (english ? "ESTIMATED ELO (EXACT AFTER GAME 1)" : "ELO-SCHÄTZUNG (GENAU NACH SPIEL 1)"))
                                            .font(.system(size: 10, weight: .bold))
                                            .tracking(0.8)
                                            .foregroundStyle(elo.isFromLobby ? SlesdraftsTheme.green : SlesdraftsTheme.textMuted)

                                        HStack(spacing: 8) {
                                            ForEach(0..<4, id: \.self) { i in
                                                let d = elo.values[i]
                                                VStack(spacing: 2) {
                                                    Text(Bo3SetDistribution.labels[i])
                                                        .font(.system(size: 11, weight: .bold))
                                                        .foregroundStyle(SlesdraftsTheme.textSecondary)
                                                    Text(RankedEloEstimate.formatDelta(d))
                                                        .font(.system(size: 16, weight: .black))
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
                                        .font(.system(size: 12, weight: .medium))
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
                                                    .font(.system(size: 12, weight: .bold))
                                            }
                                            Text(english ? "Check After Game" : "Nach Spiel Elo prüfen")
                                                .font(.system(size: 13, weight: .bold))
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
                                            .font(.system(size: 13, weight: .bold))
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
                                .font(.system(size: 10.5, weight: .bold))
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
                                                .font(.system(size: 13.5, weight: .bold))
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
                                    .font(.system(size: 12, weight: .semibold))
                                    .foregroundStyle(SlesdraftsTheme.red)
                            }

                            Text(english
                                 ? "Uses the official Slesdrafts Ranked formula (calibrated on 1,351+ sets) to estimate exact 2:0, 2:1, 1:2, and 0:2 ELO after Game 1."
                                 : "Nutzt die offizielle Slesdrafts-Ranked-Formel (geeicht auf 1.351+ Sätze) für die genaue 2:0 / 2:1 / 1:2 / 0:2 Elo-Schätzung nach Spiel 1.")
                                .font(.system(size: 11.5))
                                .foregroundStyle(SlesdraftsTheme.textMuted)
                        }
                        .slesCard(cornerRadius: 16, padding: 14)

                        // Saved Accounts 1-Tap Switcher
                        if accountService.savedAccounts.count > 1 {
                            VStack(alignment: .leading, spacing: 8) {
                                Text(english ? "SAVED ACCOUNTS" : "GESPEICHERTE ACCOUNTS")
                                    .font(.system(size: 10.5, weight: .bold))
                                    .tracking(0.9)
                                    .foregroundStyle(SlesdraftsTheme.textMuted)

                                ForEach(accountService.savedAccounts) { saved in
                                    Button {
                                        accountService.switchAccount(to: saved)
                                        onEloUpdated()
                                    } label: {
                                        HStack {
                                            Text(saved.name)
                                                .font(.system(size: 14, weight: .bold))
                                                .foregroundStyle(SlesdraftsTheme.textPrimary)
                                            Text(saved.displayTag)
                                                .font(.system(size: 12, design: .monospaced))
                                                .foregroundStyle(SlesdraftsTheme.textMuted)
                                            Spacer()
                                            if let elo = saved.rankedElo {
                                                Text("\(elo) Elo")
                                                    .font(.system(size: 12, weight: .bold))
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
                            .font(.system(size: 32, weight: .semibold))
                            .foregroundStyle(SlesdraftsTheme.textMuted)
                        Text(english ? "No completed drafts yet" : "Noch keine fertigen Drafts")
                            .font(.system(size: 16, weight: .bold))
                            .foregroundStyle(SlesdraftsTheme.textPrimary)
                        Text(english
                             ? "Finished 6-pick drafts are saved automatically so you can review or reload them anytime."
                             : "Fertige 6-Pick-Drafts werden automatisch gespeichert, damit du sie jederzeit prüfen oder laden kannst.")
                            .font(.system(size: 13))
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
                                                    .font(.system(size: 14.5, weight: .bold))
                                                    .foregroundStyle(SlesdraftsTheme.textPrimary)
                                            }
                                            Text(Self.dateFormatter.string(from: Date(timeIntervalSince1970: record.timestamp)))
                                                .font(.system(size: 11))
                                                .foregroundStyle(SlesdraftsTheme.textMuted)
                                        }
                                        Spacer()
                                        Text("\(record.blueWinPercent)%")
                                            .font(.system(size: 18, weight: .black))
                                            .monospacedDigit()
                                            .foregroundStyle(record.blueWinPercent >= 50 ? SlesdraftsTheme.blue : SlesdraftsTheme.red)

                                        Button {
                                            archiveStore.deleteDraft(id: record.id)
                                        } label: {
                                            Image(systemName: "trash")
                                                .font(.system(size: 12, weight: .semibold))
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
                                            .font(.system(size: 11, weight: .bold))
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
                                                .font(.system(size: 11.5, weight: .bold))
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
                                                .font(.system(size: 12, weight: .bold))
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
                                                    .font(.system(size: 11, weight: .black))
                                                    .monospacedDigit()
                                                    .foregroundStyle(Color.black)
                                                    .padding(.horizontal, 6)
                                                    .padding(.vertical, 2)
                                                    .background(won ? SlesdraftsTheme.green : SlesdraftsTheme.red)
                                                    .clipShape(RoundedRectangle(cornerRadius: 5, style: .continuous))
                                            }
                                            if let dElo = record.matchEloDelta {
                                                Text("\(dElo >= 0 ? "+" : "")\(dElo) ELO")
                                                    .font(.system(size: 11, weight: .black))
                                                    .monospacedDigit()
                                                    .foregroundStyle(dElo >= 0 ? SlesdraftsTheme.green : SlesdraftsTheme.red)
                                            }
                                            if let bAcc = record.blueAccuracy {
                                                Text("\(english ? "Blue" : "Blau"): \(bAcc)%")
                                                    .font(.system(size: 11, weight: .semibold))
                                                    .foregroundStyle(SlesdraftsTheme.blue)
                                            }
                                            if let rAcc = record.redAccuracy {
                                                Text("\(english ? "Red" : "Rot"): \(rAcc)%")
                                                    .font(.system(size: 11, weight: .semibold))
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
                    .font(.system(size: 9.5, weight: .bold))
                    .tracking(0.8)
                    .foregroundStyle(SlesdraftsTheme.textMuted)
                    .lineLimit(1)
                HStack(spacing: 8) {
                    Text("\(currentElo) ELO")
                        .font(.system(size: 16, weight: .black))
                        .monospacedDigit()
                        .foregroundStyle(SlesdraftsTheme.textPrimary)
                    Text(deltaStr)
                        .font(.system(size: 13, weight: .black))
                        .monospacedDigit()
                        .foregroundStyle(delta > 0 ? SlesdraftsTheme.green : (delta < 0 ? SlesdraftsTheme.red : SlesdraftsTheme.textSecondary))
                    if accountService.sessionWins + accountService.sessionLosses > 0 {
                        Text(wl)
                            .font(.system(size: 12, weight: .bold))
                            .monospacedDigit()
                            .foregroundStyle(SlesdraftsTheme.blue)
                    }
                }
            }
            Spacer()
            Button(english ? "Reset" : "Reset") {
                accountService.resetSessionStats()
            }
            .font(.system(size: 11, weight: .bold))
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
                .font(.system(size: 9.5, weight: .bold))
                .tracking(0.8)
                .foregroundStyle(SlesdraftsTheme.textMuted)
            Text(value)
                .font(.system(size: 20, weight: .black))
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
