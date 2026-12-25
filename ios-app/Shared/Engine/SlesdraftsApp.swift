import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking // Linux, for the tests
#endif

/// App identification for slesdrafts.com (Website Build 819–821): every request carries `x-sd-app: ios/<version>`
/// so Naimy can pause apps or block single app versions server-side (D1 `sd_schalter`). A paused app gets
/// HTTP 503 `{"fehler":"Apps pausiert / apps paused"}`; we then show a short notice and do not ask again for 5 minutes.
enum SlesdraftsApp {
    /// "ios/1.0.0+42": marketing version + CI build number (blockable by version substring on the server).
    static let identifier: String = {
        let info = Bundle.main.infoDictionary
        let short = (info?["CFBundleShortVersionString"] as? String) ?? "0"
        let build = (info?["CFBundleVersion"] as? String) ?? "0"
        return "ios/\(short)+\(build)"
    }()

    static let headerName = "x-sd-app"
    static let pauseRetryInterval: TimeInterval = 300

    static func pausedText(english: Bool) -> String {
        english ? L("Slengine paused · retrying in 5 min.") : "Slengine pausiert · neuer Versuch in 5 Min."
    }

    /// Adds the app header to requests for slesdrafts.com (no other hosts).
    static func tag(_ request: inout URLRequest) {
        guard let host = request.url?.host?.lowercased(), host == "slesdrafts.com" || host.hasSuffix(".slesdrafts.com") else { return }
        request.setValue(identifier, forHTTPHeaderField: headerName)
    }

    static func request(_ url: URL) -> URLRequest {
        var request = URLRequest(url: url)
        tag(&request)
        return request
    }

    private static let lock = NSLock()
    private static var pausedUntil: Date?

    /// True while the server said "apps paused" less than 5 minutes ago.
    static var isPaused: Bool {
        lock.lock()
        defer { lock.unlock() }
        guard let until = pausedUntil else { return false }
        if Date() >= until {
            pausedUntil = nil
            return false
        }
        return true
    }

    /// Recognizes the pause answer (503 + "paus…" in the body) and remembers it for 5 minutes.
    @discardableResult
    static func checkPaused(response: URLResponse?, data: Data?) -> Bool {
        guard let http = response as? HTTPURLResponse, http.statusCode == 503 else { return false }
        let body = data.flatMap { String(data: $0, encoding: .utf8) }?.lowercased() ?? ""
        guard body.contains("paus") else { return false }
        lock.lock()
        pausedUntil = Date().addingTimeInterval(pauseRetryInterval)
        lock.unlock()
        return true
    }
}
