import Foundation
import Network

enum LiveBridgeConfig {
    static let port: UInt16 = 47821
    static let relayPort: UInt16 = 47822
    static let videoStreamPort: UInt16 = 47823
    static let endpointURL = URL(string: "http://127.0.0.1:47821/live")!
    static let frameEndpointURL = URL(string: "http://127.0.0.1:47821/frame")!
    static let pingEndpointURL = URL(string: "http://127.0.0.1:47821/ping")!
}

/// Compact control payload returned by `LiveBridgeServer` to `SlengineBroadcast` on every
/// `/live` and `/ping` response, syncing Relay state, Engine Settings (Pro/Mix, Style, DE/EN),
/// and Comfort Brawler keys without App Groups.
struct LiveBridgeControlReply: Codable, Equatable {
    let relay: Bool
    let relayHD: Bool
    let style: String
    let model: String
    let english: Bool
    let onlyPower11: Bool
    let lockedMapKey: String?
    let comfortKeys: [String]
    let p11Keys: [String]
    var onlyFavorites: Bool? = nil
    var favoriteKeys: [String]? = nil
    var plannedPick: String? = nil
    var soundOnlyOnMyTurn: Bool? = nil
    var playerName: String? = nil
    var manualMyBlueSlot: Int? = nil
    var lockedBluePicks: [String]? = nil
    var lockedRedPicks: [String]? = nil
    var lockedBans: [String]? = nil
    var lang: String? = nil
    var needs: BuildNeeds? = nil
}

/// Extension-safe loopback client used by `SlengineBroadcast` to push live updates
/// directly to the floating PiP HUD in the main `Slengine` app, and sync settings back.
final class LiveBridgeClient {
    static let shared = LiveBridgeClient()

    private let session: URLSession
    private let stateLock = NSLock()
    private var _relayActive: Bool = false
    private var _relayHD: Bool = false
    private var _lockedMapKey: String?
    private var _syncedSettings: SlengineSettings = SlengineSettings()
    private var _comfortKeys: Set<String> = []
    private var _p11Keys: Set<String> = []
    private var _favoriteKeys: Set<String> = []
    private var _playerName: String?
    private var _manualMyBlueSlot: Int?
    private var _lockedBluePicks: [String?] = [nil, nil, nil]
    private var _lockedRedPicks: [String?] = [nil, nil, nil]
    private var _lockedBans: [String?] = [nil, nil, nil, nil, nil, nil]

    /// Updated automatically from the main app's HTTP response (`LiveBridgeControlReply`).
    var isRelayRequested: Bool {
        stateLock.lock()
        let v = _relayActive
        stateLock.unlock()
        return v
    }

    var isRelayHD: Bool {
        stateLock.lock()
        let v = _relayHD
        stateLock.unlock()
        return v
    }

    var syncedLockedMapKey: String? {
        stateLock.lock()
        let k = _lockedMapKey
        stateLock.unlock()
        return k
    }

    var syncedSettings: SlengineSettings {
        stateLock.lock()
        let s = _syncedSettings
        stateLock.unlock()
        return s
    }

    var syncedComfortKeys: Set<String> {
        stateLock.lock()
        let c = _comfortKeys
        stateLock.unlock()
        return c
    }

    var syncedP11Keys: Set<String> {
        stateLock.lock()
        let p = _p11Keys
        stateLock.unlock()
        return p
    }

    var syncedFavoriteKeys: Set<String> {
        stateLock.lock()
        let f = _favoriteKeys
        stateLock.unlock()
        return f
    }

    var syncedPlayerName: String? {
        stateLock.lock()
        let n = _playerName
        stateLock.unlock()
        return n
    }

    var syncedManualMyBlueSlot: Int? {
        stateLock.lock()
        let s = _manualMyBlueSlot
        stateLock.unlock()
        return s
    }

    var syncedBlueOverrides: [String?] {
        stateLock.lock()
        let v = _lockedBluePicks
        stateLock.unlock()
        return v
    }

    var syncedRedOverrides: [String?] {
        stateLock.lock()
        let v = _lockedRedPicks
        stateLock.unlock()
        return v
    }

    var syncedBanOverrides: [String?] {
        stateLock.lock()
        let v = _lockedBans
        stateLock.unlock()
        return v
    }

    private init() {
        let cfg = URLSessionConfiguration.ephemeral
        cfg.timeoutIntervalForRequest = 1.0
        cfg.timeoutIntervalForResource = 1.4
        cfg.waitsForConnectivity = false
        self.session = URLSession(configuration: cfg)
    }

    func send(_ payload: LiveBridgePayload) {
        guard let body = try? JSONEncoder().encode(payload) else { return }
        sendEncodedPayload(body, retriesRemaining: 1)
    }

    private func sendEncodedPayload(_ body: Data, retriesRemaining: Int) {
        var req = URLRequest(url: LiveBridgeConfig.endpointURL)
        req.httpMethod = "POST"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.httpBody = body

        let task = session.dataTask(with: req) { [weak self] data, _, error in
            guard let self else { return }
            if error != nil && retriesRemaining > 0 {
                DispatchQueue.global(qos: .userInitiated).asyncAfter(deadline: .now() + 0.35) { [weak self] in
                    self?.sendEncodedPayload(body, retriesRemaining: retriesRemaining - 1)
                }
                return
            }
            self.applyControlReply(from: data)
        }
        task.resume()
    }

    func sendRelayFrame(_ jpegData: Data, completion: @escaping () -> Void) {
        var req = URLRequest(url: LiveBridgeConfig.frameEndpointURL)
        req.httpMethod = "POST"
        req.setValue("image/jpeg", forHTTPHeaderField: "Content-Type")
        req.httpBody = jpegData

        let task = session.dataTask(with: req) { [weak self] data, _, error in
            if error != nil {
                self?.setRelayFlag(false)
            } else {
                self?.applyControlReply(from: data)
            }
            completion()
        }
        task.resume()
    }

    func pingRelayStatus() {
        var req = URLRequest(url: LiveBridgeConfig.pingEndpointURL)
        req.httpMethod = "GET"
        let task = session.dataTask(with: req) { [weak self] data, _, error in
            if error != nil {
                self?.setRelayFlag(false)
            } else {
                self?.applyControlReply(from: data)
            }
        }
        task.resume()
    }

    private func applyControlReply(from data: Data?) {
        guard let data, !data.isEmpty else { return }
        if let reply = try? JSONDecoder().decode(LiveBridgeControlReply.self, from: data) {
            stateLock.lock()
            _relayActive = reply.relay
            _relayHD = reply.relayHD
            _lockedMapKey = reply.lockedMapKey
            var next = _syncedSettings
            if let st = SlengineStyle(rawValue: reply.style) { next.style = st }
            if let md = SlengineModelKind(rawValue: reply.model) { next.model = md }
            next.english = reply.english
            next.lang = reply.lang
            SlesLang.current = next.language
            next.onlyPower11 = reply.onlyPower11
            next.onlyFavorites = reply.onlyFavorites ?? false
            next.needs = reply.needs ?? BuildNeeds()
            next.plannedPick = reply.plannedPick.flatMap { BrawlerCatalog.info(for: $0)?.key }
            next.soundOnlyOnMyTurn = reply.soundOnlyOnMyTurn ?? false
            _syncedSettings = next
            _comfortKeys = Set(reply.comfortKeys.map { BrawlerCatalog.canonicalKey($0) })
            _p11Keys = Set(reply.p11Keys.map { BrawlerCatalog.canonicalKey($0) })
            _favoriteKeys = Set((reply.favoriteKeys ?? []).map { BrawlerCatalog.canonicalKey($0) })
            let trimmedName = reply.playerName?.trimmingCharacters(in: .whitespacesAndNewlines)
            _playerName = (trimmedName?.isEmpty == false) ? trimmedName : nil
            _manualMyBlueSlot = reply.manualMyBlueSlot
            _lockedBluePicks = Self.normalizeOverrides(reply.lockedBluePicks, count: 3)
            _lockedRedPicks = Self.normalizeOverrides(reply.lockedRedPicks, count: 3)
            _lockedBans = Self.normalizeOverrides(reply.lockedBans, count: 6)
            stateLock.unlock()
            if !reply.relay {
                RelayVideoSender.shared.disconnect()
            }
            return
        }
        if let text = String(data: data, encoding: .utf8) {
            setRelayFlag(text.contains("RELAY"))
        }
    }

    private static func normalizeOverrides(_ raw: [String]?, count: Int) -> [String?] {
        guard let raw, !raw.isEmpty else { return Array(repeating: nil, count: count) }
        var out: [String?] = Array(repeating: nil, count: count)
        for i in 0..<min(count, raw.count) {
            let trimmed = raw[i].trimmingCharacters(in: .whitespacesAndNewlines)
            if !trimmed.isEmpty {
                out[i] = BrawlerCatalog.canonicalKey(trimmed)
            }
        }
        return out
    }

    private func setRelayFlag(_ enabled: Bool) {
        stateLock.lock()
        _relayActive = enabled
        stateLock.unlock()
        if !enabled {
            RelayVideoSender.shared.disconnect()
        }
    }
}

/// Ultra-low-latency persistent loopback TCP sender (`127.0.0.1:47823`) for streaming
/// 20–25 FPS JPEG frames from `SlengineBroadcast` to `Slengine` with zero per-frame HTTP overhead.
/// Packet format: `[4-byte big-endian UInt32 length][raw JPEG bytes]`.
final class RelayVideoSender {
    static let shared = RelayVideoSender()

    private let queue = DispatchQueue(label: "com.slesdrafts.slengine.relayvideosender", qos: .userInteractive)
    private let lock = NSLock()
    private var connection: NWConnection?
    private var isReady: Bool = false
    private var _isBusy: Bool = false
    private var lastConnectAttempt: TimeInterval = 0

    var isBusy: Bool {
        lock.lock()
        let v = _isBusy
        lock.unlock()
        return v
    }

    private init() {}

    func ensureConnected() {
        queue.async { [weak self] in
            self?.connectIfNeededOnQueue()
        }
    }

    func send(_ jpegData: Data) {
        lock.lock()
        if _isBusy {
            lock.unlock()
            return
        }
        _isBusy = true
        lock.unlock()

        queue.async { [weak self] in
            guard let self else { return }
            self.connectIfNeededOnQueue()
            guard let conn = self.connection, self.isReady else {
                self.setBusy(false)
                return
            }

            var lengthBE = UInt32(jpegData.count).bigEndian
            let headerData = Data(bytes: &lengthBE, count: 4)

            // Zero-copy TCP framing via NWConnection.batch (avoids copying entire JPEG 30×/sec in Broadcast RAM!)
            conn.batch {
                conn.send(content: headerData, completion: .idempotent)
                conn.send(content: jpegData, completion: .contentProcessed { [weak self] error in
                    if error != nil {
                        self?.teardownOnQueue()
                    }
                    self?.setBusy(false)
                })
            }
        }
    }

    func disconnect() {
        queue.async { [weak self] in
            self?.teardownOnQueue()
            self?.setBusy(false)
        }
    }

    private func connectIfNeededOnQueue() {
        if connection != nil { return }
        let now = Date().timeIntervalSince1970
        if now - lastConnectAttempt < 0.8 { return }
        lastConnectAttempt = now

        guard let nwPort = NWEndpoint.Port(rawValue: LiveBridgeConfig.videoStreamPort) else { return }
        let tcpOpts = NWProtocolTCP.Options()
        tcpOpts.noDelay = true
        let params = NWParameters(tls: nil, tcp: tcpOpts)
        let conn = NWConnection(host: .ipv4(.loopback), port: nwPort, using: params)
        conn.stateUpdateHandler = { [weak self] state in
            guard let self else { return }
            switch state {
            case .ready:
                self.isReady = true
            case .failed, .cancelled:
                self.teardownOnQueue()
            default:
                break
            }
        }
        self.connection = conn
        conn.start(queue: queue)
    }

    private func teardownOnQueue() {
        isReady = false
        connection?.cancel()
        connection = nil
    }

    private func setBusy(_ val: Bool) {
        lock.lock()
        _isBusy = val
        lock.unlock()
    }
}
