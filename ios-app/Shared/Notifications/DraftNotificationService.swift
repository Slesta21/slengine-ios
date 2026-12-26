import Foundation
import UserNotifications

/// Sends local iOS notification banners directly over Brawl Stars during ReplayKit live capture.
/// 100% App-Extension safe (no UIApplication usage, no App Groups needed).
final class DraftNotificationService {
    static let shared = DraftNotificationService()
    private static let liveNotificationID = "com.slesdrafts.slengine.live-banner"

    private init() {}

    /// Requests alert/banner + sound notification permission (called in the main app on launch).
    func requestAuthorization() async -> Bool {
        do {
            return try await UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound])
        } catch {
            return false
        }
    }

    func authorizationStatus() async -> UNAuthorizationStatus {
        let settings = await UNUserNotificationCenter.current().notificationSettings()
        return settings.authorizationStatus
    }

    /// Posts an immediate banner notification over Brawl Stars with `#1 PICK` (or `#1 BAN`),
    /// win chance, and top reasons.
    func postRecommendationBanner(evaluation: SlengineEvaluation, draft: DraftSnapshot, playSound: Bool) {
        if evaluation.isBanPhase && evaluation.banRecommendations.isEmpty {
            UNUserNotificationCenter.current().removePendingNotificationRequests(withIdentifiers: [Self.liveNotificationID])
            UNUserNotificationCenter.current().removeDeliveredNotifications(withIdentifiers: [Self.liveNotificationID])
            return
        }
        let content = UNMutableNotificationContent()
        content.sound = playSound ? .default : nil
        content.interruptionLevel = .active

        let modeLabel = GameMode(rawValue: evaluation.modeKey)?.displayName ?? evaluation.modeKey
        let bluePct = evaluation.blueWinPercent

        if evaluation.isBanPhase, let topBan = evaluation.banRecommendations.first {
            let fpText = draft.firstPick == .blue ? "First Pick" : "Last Pick"
            content.title = "#1 BAN: \(topBan.displayName)"
            content.subtitle = "\(evaluation.mapName) (\(modeLabel)) · \(fpText)"
            let otherBans = evaluation.banRecommendations.dropFirst().prefix(2).map(\.displayName).joined(separator: ", ")
            var bodyParts = [topBan.reason]
            if !otherBans.isEmpty {
                bodyParts.append("Weitere Bans: \(otherBans)")
            }
            content.body = bodyParts.joined(separator: " · ")
        } else if draft.phase == .finished {
            content.title = "Draft fertig · Blau \(bluePct)% Siegchance"
            content.subtitle = "\(evaluation.mapName) (\(modeLabel))"
            let blueNames = draft.bluePicks.map { BrawlerCatalog.displayName(for: $0) }.joined(separator: ", ")
            let redNames = draft.redPicks.map { BrawlerCatalog.displayName(for: $0) }.joined(separator: ", ")
            content.body = "Blau: \(blueNames) vs Rot: \(redNames)"
        } else if let top = evaluation.topPick {
            let turnPrefix = (evaluation.activeTeam == .red) ? "GEGNER-ZUG · #1: " : "#1 PICK: "
            content.title = "\(turnPrefix)\(top.displayName) · \(top.winPercentInt)%"
            content.subtitle = "\(evaluation.mapName) · Blau \(bluePct)% vs Rot \(100 - bluePct)%"

            let reasonLine = top.reasons.prefix(3).map(\.text).joined(separator: " · ")
            let altsLine = evaluation.alternatives.prefix(3).map { "\($0.displayName) \($0.winPercentInt)%" }.joined(separator: ", ")

            var bodyParts: [String] = []
            if !reasonLine.isEmpty { bodyParts.append(reasonLine) }
            if !altsLine.isEmpty { bodyParts.append("Alt: \(altsLine)") }
            content.body = bodyParts.isEmpty ? "Pick \(draft.totalPicks + 1)/6 erkannt" : bodyParts.joined(separator: "\n")
        } else {
            content.title = "Draft erkannt · \(evaluation.mapName)"
            content.subtitle = "\(modeLabel) · Blau \(bluePct)%"
            content.body = "Warte auf nächsten Zug …"
        }

        let trigger = UNTimeIntervalNotificationTrigger(timeInterval: 0.1, repeats: false)
        let request = UNNotificationRequest(
            identifier: Self.liveNotificationID,
            content: content,
            trigger: trigger
        )

        let center = UNUserNotificationCenter.current()
        center.removeDeliveredNotifications(withIdentifiers: [Self.liveNotificationID])
        center.add(request) { _ in }
    }

    func postStatusBanner(title: String, body: String) {
        let content = UNMutableNotificationContent()
        content.title = title
        content.body = body
        let request = UNNotificationRequest(
            identifier: "com.slesdrafts.slengine.status",
            content: content,
            trigger: UNTimeIntervalNotificationTrigger(timeInterval: 0.1, repeats: false)
        )
        UNUserNotificationCenter.current().add(request) { _ in }
    }
}
