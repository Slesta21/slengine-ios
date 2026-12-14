import Foundation

struct SavedDraftRecord: Codable, Identifiable, Equatable {
    let id: String
    let timestamp: TimeInterval
    let mapKey: String
    let mapName: String
    let modeKey: String
    let firstPick: TeamColor
    let bluePicks: [String]
    let redPicks: [String]
    let bans: [String]
    let blueWinPercent: Int
    let blueAccuracy: Int?
    let redAccuracy: Int?
    let pickHistory: [PickHistoryEntry]
    let eloSummary: String?
    var matchStand: String? = nil
    var matchEloDelta: Int? = nil
}

/// Persists completed Drafts (`Verlauf`, up to 30 entries) and personal Comfort / Main Brawlers
/// (`komf` pink heart grade) locally in `UserDefaults` (zero App Groups, 100% SideStore safe).
@MainActor
final class DraftArchiveStore: ObservableObject {
    @Published private(set) var savedDrafts: [SavedDraftRecord] = []
    @Published private(set) var comfortBrawlerKeys: Set<String> = []

    private static let draftsKey = "slengine.saved.drafts.v1"
    private static let comfortKey = "slengine.comfort.brawlers.v1"
    private var lastRecordedSignature: String = ""

    init() {
        load()
    }

    func isComfort(_ rawKey: String) -> Bool {
        comfortBrawlerKeys.contains(BrawlerCatalog.canonicalKey(rawKey))
    }

    func toggleComfort(_ rawKey: String) {
        let key = BrawlerCatalog.canonicalKey(rawKey)
        if comfortBrawlerKeys.contains(key) {
            comfortBrawlerKeys.remove(key)
        } else {
            comfortBrawlerKeys.insert(key)
        }
        persistComfort()
    }

    func recordCompletedDraft(
        snapshot: DraftSnapshot,
        evaluation: SlengineEvaluation,
        history: [PickHistoryEntry],
        eloSummary: String?
    ) {
        guard snapshot.totalPicks >= 6 else { return }
        let sig = snapshot.changeSignature
        guard sig != lastRecordedSignature else { return }
        lastRecordedSignature = sig

        let record = SavedDraftRecord(
            id: "\(Int(Date().timeIntervalSince1970))-\(snapshot.mapKey)",
            timestamp: Date().timeIntervalSince1970,
            mapKey: snapshot.mapKey,
            mapName: snapshot.mapName,
            modeKey: snapshot.modeKey,
            firstPick: snapshot.firstPick,
            bluePicks: snapshot.bluePicks,
            redPicks: snapshot.redPicks,
            bans: snapshot.bans,
            blueWinPercent: evaluation.blueWinPercent,
            blueAccuracy: SlengineAnalytics.teamAccuracy(history: history, team: .blue),
            redAccuracy: SlengineAnalytics.teamAccuracy(history: history, team: .red),
            pickHistory: history,
            eloSummary: eloSummary
        )

        savedDrafts.insert(record, at: 0)
        if savedDrafts.count > 30 {
            savedDrafts = Array(savedDrafts.prefix(30))
        }
        persistDrafts()
    }

    func attachMatchResult(mapKey: String, stand: String?, eloDelta: Int?) {
        guard stand != nil || eloDelta != nil else { return }
        guard let idx = savedDrafts.firstIndex(where: { $0.mapKey == mapKey && $0.matchStand == nil }) else { return }
        savedDrafts[idx].matchStand = stand
        savedDrafts[idx].matchEloDelta = eloDelta
        persistDrafts()
    }

    func deleteDraft(id: String) {
        savedDrafts.removeAll { $0.id == id }
        persistDrafts()
    }

    func clearHistory() {
        savedDrafts = []
        lastRecordedSignature = ""
        persistDrafts()
    }

    private func persistDrafts() {
        if let data = try? JSONEncoder().encode(savedDrafts) {
            UserDefaults.standard.set(data, forKey: Self.draftsKey)
        }
    }

    private func persistComfort() {
        if let data = try? JSONEncoder().encode(Array(comfortBrawlerKeys)) {
            UserDefaults.standard.set(data, forKey: Self.comfortKey)
        }
    }

    private func load() {
        if let data = UserDefaults.standard.data(forKey: Self.draftsKey),
           let decoded = try? JSONDecoder().decode([SavedDraftRecord].self, from: data) {
            savedDrafts = decoded
        }
        if let data = UserDefaults.standard.data(forKey: Self.comfortKey),
           let decoded = try? JSONDecoder().decode([String].self, from: data) {
            comfortBrawlerKeys = Set(decoded)
        }
    }
}
