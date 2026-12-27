import Foundation
import Network

/// Tiny localhost-only HTTP server (`127.0.0.1:47821`) running inside the main `Slengine` app.
/// Receives live draft recognition payloads (`/live`), optional JPEG frames for the PC Wi-Fi
/// Stream Relay (`/frame`), and status pings (`/ping`) from `SlengineBroadcast` with < 1 ms latency
/// and zero App Group entitlements.
final class LiveBridgeServer {
    private let queue = DispatchQueue(label: "com.slesdrafts.slengine.livebridge", qos: .userInitiated)
    private let flagLock = NSLock()
    private var _relayEnabled: Bool = false
    private var _relayHD: Bool = false
    private var _lockedMapKey: String?
    private var _syncedSettings: SlengineSettings = SlengineSettings()
    private var _comfortKeys: [String] = []
    private var _p11Keys: [String] = []
    private var _favoriteKeys: [String] = []
    private var _playerName: String?
    private var _manualMyBlueSlot: Int?
    private var _lockedBluePicks: [String] = ["", "", ""]
    private var _lockedRedPicks: [String] = ["", "", ""]
    private var _lockedBans: [String] = ["", "", "", "", "", ""]

    private var listener: NWListener?
    private var onPayload: ((LiveBridgePayload) -> Void)?
    private var onRelayFrame: ((Data) -> Void)?
    private var isIntentionallyStopped: Bool = false
    private var retryDelaySeconds: TimeInterval = 1.0
    private var restartWorkItem: DispatchWorkItem?

    var isRelayEnabled: Bool {
        get {
            flagLock.lock()
            let v = _relayEnabled
            flagLock.unlock()
            return v
        }
        set {
            flagLock.lock()
            _relayEnabled = newValue
            flagLock.unlock()
        }
    }

    func updateSyncedConfig(
        settings: SlengineSettings,
        comfortKeys: Set<String>,
        p11Keys: Set<String> = [],
        favoriteKeys: Set<String> = [],
        playerName: String? = nil,
        manualMyBlueSlot: Int? = nil,
        relayHD: Bool = false,
        lockedMapKey: String? = nil,
        lockedBluePicks: [String?] = [nil, nil, nil],
        lockedRedPicks: [String?] = [nil, nil, nil],
        lockedBans: [String?] = [nil, nil, nil, nil, nil, nil]
    ) {
        flagLock.lock()
        _syncedSettings = settings
        _comfortKeys = Array(comfortKeys)
        _p11Keys = Array(p11Keys)
        _favoriteKeys = Array(favoriteKeys)
        _playerName = playerName
        _manualMyBlueSlot = manualMyBlueSlot
        _relayHD = relayHD
        _lockedMapKey = lockedMapKey
        _lockedBluePicks = (0..<3).map { i in (i < lockedBluePicks.count ? lockedBluePicks[i] : nil) ?? "" }
        _lockedRedPicks = (0..<3).map { i in (i < lockedRedPicks.count ? lockedRedPicks[i] : nil) ?? "" }
        _lockedBans = (0..<6).map { i in (i < lockedBans.count ? lockedBans[i] : nil) ?? "" }
        flagLock.unlock()
    }

    func start(
        onPayload: @escaping (LiveBridgePayload) -> Void,
        onRelayFrame: @escaping (Data) -> Void
    ) {
        queue.async { [weak self] in
            guard let self else { return }
            self.isIntentionallyStopped = false
            self.retryDelaySeconds = 1.0
            self.onPayload = onPayload
            self.onRelayFrame = onRelayFrame
            self.startListenerOnQueue()
        }
    }

    /// Rebinds `127.0.0.1:47821` automatically when returning from background if iPadOS closed the socket.
    func ensureRunning() {
        queue.async { [weak self] in
            guard let self, !self.isIntentionallyStopped, self.onPayload != nil else { return }
            if self.listener == nil {
                self.retryDelaySeconds = 1.0
                self.startListenerOnQueue()
            }
        }
    }

    func stop() {
        queue.async { [weak self] in
            guard let self else { return }
            self.isIntentionallyStopped = true
            self.restartWorkItem?.cancel()
            self.restartWorkItem = nil
            self.stopListenerOnly()
            self.onPayload = nil
            self.onRelayFrame = nil
        }
    }

    private func startListenerOnQueue() {
        restartWorkItem?.cancel()
        restartWorkItem = nil
        stopListenerOnly()

        guard let nwPort = NWEndpoint.Port(rawValue: LiveBridgeConfig.port) else { return }
        let params = NWParameters.tcp
        params.allowLocalEndpointReuse = true
        params.requiredLocalEndpoint = NWEndpoint.hostPort(host: .ipv4(.loopback), port: nwPort)

        do {
            let listener = try NWListener(using: params)
            listener.newConnectionHandler = { [weak self] connection in
                self?.handle(connection: connection)
            }
            listener.stateUpdateHandler = { [weak self] state in
                guard let self else { return }
                switch state {
                case .ready:
                    self.retryDelaySeconds = 1.0
                case .failed, .waiting:
                    // Recover immediately if iPadOS reclaims the loopback socket while backgrounded!
                    self.stopListenerOnly()
                    self.scheduleAutoRestartOnQueue()
                default:
                    break
                }
            }
            listener.start(queue: queue)
            self.listener = listener
        } catch {
            scheduleAutoRestartOnQueue()
        }
    }

    private func scheduleAutoRestartOnQueue() {
        guard !isIntentionallyStopped, onPayload != nil else { return }
        restartWorkItem?.cancel()
        let delay = retryDelaySeconds
        retryDelaySeconds = min(5.0, retryDelaySeconds * 1.8)
        let work = DispatchWorkItem { [weak self] in
            guard let self, !self.isIntentionallyStopped, self.listener == nil else { return }
            self.startListenerOnQueue()
        }
        restartWorkItem = work
        queue.asyncAfter(deadline: .now() + delay, execute: work)
    }

    private func stopListenerOnly() {
        listener?.stateUpdateHandler = nil
        listener?.cancel()
        listener = nil
    }

    private func handle(connection: NWConnection) {
        connection.start(queue: queue)
        // Guard against half-open stalled local sockets leaking file descriptors if Broadcast Extension restarts!
        queue.asyncAfter(deadline: .now() + 3.0) { [weak connection] in
            guard let conn = connection else { return }
            if case .cancelled = conn.state { return }
            conn.cancel()
        }
        receiveHTTPRequest(on: connection, accumulated: Data())
    }

    private func receiveHTTPRequest(on connection: NWConnection, accumulated: Data) {
        connection.receive(minimumIncompleteLength: 1, maximumLength: 131_072) { [weak self] data, _, isComplete, error in
            guard let self else {
                connection.cancel()
                return
            }
            if error != nil {
                connection.cancel()
                return
            }

            var buffer = accumulated
            if let data, !data.isEmpty {
                buffer.append(data)
            }

            if let parsed = Self.extractCompleteRequest(from: buffer) {
                self.dispatchRequest(path: parsed.path, body: parsed.body)
                self.sendStatusAndClose(connection)
                return
            }

            if isComplete || buffer.count > 650_000 {
                if let parsed = Self.extractBestEffortRequest(from: buffer) {
                    self.dispatchRequest(path: parsed.path, body: parsed.body)
                }
                self.sendStatusAndClose(connection)
                return
            }

            self.receiveHTTPRequest(on: connection, accumulated: buffer)
        }
    }

    private func dispatchRequest(path: String, body: Data) {
        if path.hasPrefix("/frame") {
            guard !body.isEmpty else { return }
            self.onRelayFrame?(body)
            return
        }
        if path.hasPrefix("/ping") {
            return
        }
        guard let payload = try? JSONDecoder().decode(LiveBridgePayload.self, from: body) else { return }
        let callback = self.onPayload
        DispatchQueue.main.async {
            callback?(payload)
        }
    }

    private func sendStatusAndClose(_ connection: NWConnection) {
        flagLock.lock()
        let reply = LiveBridgeControlReply(
            relay: _relayEnabled,
            relayHD: _relayHD,
            style: _syncedSettings.style.rawValue,
            model: _syncedSettings.model.rawValue,
            english: _syncedSettings.english,
            onlyPower11: _syncedSettings.onlyPower11,
            lockedMapKey: _lockedMapKey,
            comfortKeys: _comfortKeys,
            p11Keys: _p11Keys,
            onlyFavorites: _syncedSettings.onlyFavorites,
            favoriteKeys: _favoriteKeys,
            plannedPick: _syncedSettings.plannedPick,
            soundOnlyOnMyTurn: _syncedSettings.soundOnlyOnMyTurn,
            playerName: _playerName,
            manualMyBlueSlot: _manualMyBlueSlot,
            lockedBluePicks: _lockedBluePicks,
            lockedRedPicks: _lockedRedPicks,
            lockedBans: _lockedBans,
            lang: _syncedSettings.lang,
            needs: _syncedSettings.needs
        )
        flagLock.unlock()

        let bodyData = (try? JSONEncoder().encode(reply)) ?? Data("{\"relay\":false,\"relayHD\":false,\"style\":\"zahlen\",\"model\":\"ranked\",\"english\":false,\"onlyPower11\":false,\"comfortKeys\":[],\"p11Keys\":[]}".utf8)
        let header = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: \(bodyData.count)\r\nConnection: close\r\n\r\n"
        var response = Data(header.utf8)
        response.append(bodyData)
        connection.send(content: response, completion: .contentProcessed { _ in
            connection.cancel()
        })
    }

    private static func extractCompleteRequest(from data: Data) -> (path: String, body: Data)? {
        let separator = Data("\r\n\r\n".utf8)
        guard let range = data.range(of: separator) else { return nil }
        let headerData = data.subdata(in: 0..<range.lowerBound)
        let bodyData = data.subdata(in: range.upperBound..<data.endIndex)
        guard let headerString = String(data: headerData, encoding: .utf8) else { return nil }

        let lines = headerString.split(separator: "\r\n", omittingEmptySubsequences: false)
        let requestLine = lines.first.map(String.init) ?? ""
        let parts = requestLine.split(separator: " ")
        let method = parts.count >= 1 ? String(parts[0]) : "POST"
        let path = parts.count >= 2 ? String(parts[1]) : "/live"

        if method == "GET" {
            return (path, Data())
        }

        var expectedLength: Int?
        for line in lines.dropFirst() {
            let lower = line.lowercased()
            if lower.hasPrefix("content-length:") {
                let value = line.dropFirst("content-length:".count).trimmingCharacters(in: .whitespaces)
                expectedLength = Int(value)
                break
            }
        }

        if let expected = expectedLength {
            guard bodyData.count >= expected else { return nil }
            return (path, bodyData.prefix(expected))
        }
        return bodyData.isEmpty ? nil : (path, bodyData)
    }

    private static func extractBestEffortRequest(from data: Data) -> (path: String, body: Data)? {
        let separator = Data("\r\n\r\n".utf8)
        guard let range = data.range(of: separator) else { return nil }
        let headerData = data.subdata(in: 0..<range.lowerBound)
        let body = data.subdata(in: range.upperBound..<data.endIndex)
        let headerString = String(data: headerData, encoding: .utf8) ?? ""
        let firstLine = headerString.split(separator: "\r\n").first.map(String.init) ?? ""
        let parts = firstLine.split(separator: " ")
        let path = parts.count >= 2 ? String(parts[1]) : "/live"
        return (path, body)
    }
}
