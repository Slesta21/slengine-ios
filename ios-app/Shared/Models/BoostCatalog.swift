import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking // Linux, for the tests
#endif

/// Boosted ranked brawlers of the current season (website Build 838: `https://slesdrafts.com/boost.json`).
/// They count as power 11 for everybody, so the P11 filter must accept them.
/// Format: `{"season_start":"2026-12-17","bis":"" (UTC ISO, empty = open),"brawler":["EDGAR",…]}`.
/// If `bis` is set and already past, the list counts as empty. 404 / errors: simply no boost.
final class BoostCatalog {
    static let shared = BoostCatalog()

    private static let url = URL(string: "https://slesdrafts.com/boost.json")!
    private static let cacheKey = "slengine.boost.v1"

    private struct BoostFile: Codable {
        let season_start: String?
        let bis: String?
        let brawler: [String]?
    }

    private let lock = NSLock()
    private var file: BoostFile?

    private init() {
        if let data = UserDefaults.standard.data(forKey: Self.cacheKey),
           let cached = try? JSONDecoder().decode(BoostFile.self, from: data) {
            file = cached
        }
    }

    /// Canonical keys of the boosted brawlers that are valid right now.
    var boostedKeys: Set<String> {
        lock.lock()
        let current = file
        lock.unlock()
        guard let current, let list = current.brawler, !list.isEmpty else { return [] }
        if let bis = current.bis?.trimmingCharacters(in: .whitespaces), !bis.isEmpty,
           let end = Self.parseDate(bis), end <= Date() {
            return []
        }
        return Set(list.map { BrawlerCatalog.canonicalKey($0) })
    }

    func refresh() async {
        guard !SlesdraftsApp.isPaused else { return }
        var request = SlesdraftsApp.request(Self.url)
        request.cachePolicy = .reloadIgnoringLocalCacheData
        request.timeoutInterval = 8
        do {
            let (data, response) = try await URLSession.shared.data(for: request)
            SlesdraftsApp.checkPaused(response: response, data: data)
            guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode),
                  let decoded = try? JSONDecoder().decode(BoostFile.self, from: data) else { return }
            lock.lock()
            file = decoded
            lock.unlock()
            UserDefaults.standard.set(data, forKey: Self.cacheKey)
        } catch {
            // Offline: keep the cached list
        }
    }

    private static func parseDate(_ text: String) -> Date? {
        let iso = ISO8601DateFormatter()
        iso.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        if let d = iso.date(from: text) { return d }
        iso.formatOptions = [.withInternetDateTime]
        if let d = iso.date(from: text) { return d }
        iso.formatOptions = [.withFullDate]
        return iso.date(from: text)
    }
}
