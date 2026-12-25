import Darwin
import Foundation
import Network

/// High-FPS Local Wi-Fi MJPEG Stream Relay (`http://<iPad-WiFi-IP>:47822`).
///
/// Architecture for butter-smooth 20–25 FPS streaming with zero per-frame TCP handshakes:
/// - **Ingest (`127.0.0.1:47823`)**: Persistent binary TCP socket receiving `[4-byte length][JPEG]` frames
///   directly from `SlengineBroadcast` (`TCP_NODELAY`, < 0.3 ms latency).
/// - **Egress (`0.0.0.0:47822`)**: Persistent `multipart/x-mixed-replace` MJPEG stream (`GET /stream`,
///   `TCP_NODELAY`) + `/status` JSON so the PC browser attaches `<img src="/stream">` the millisecond
///   frames are live (never showing broken-image icons, auto-reconnecting on broadcast restart).
enum RelayQualityProfile: String, Codable, CaseIterable, Identifiable {
    case smooth30 = "smooth30"  // 640 px, q=0.44, up to 30 FPS
    case sharpHD = "sharpHD"    // 960 px, q=0.58, up to 20 FPS

    var id: String { rawValue }

    func title(english: Bool) -> String {
        switch self {
        case .smooth30: return english ? L("30 FPS Smooth") : "30 FPS Flüssig"
        case .sharpHD: return english ? L("HD Sharp") : "HD Scharf"
        }
    }
}

@MainActor
final class WiFiStreamRelayServer: ObservableObject {
    @Published private(set) var isRunning: Bool = false
    @Published private(set) var streamURLString: String?
    @Published private(set) var bonjourURLString: String?
    @Published private(set) var viewerCount: Int = 0
    @Published private(set) var isReceivingFrames: Bool = false
    @Published private(set) var currentFPS: Int = 0
    @Published private(set) var lastErrorMessage: String?
    @Published var qualityProfile: RelayQualityProfile = RelayQualityProfile(
        rawValue: UserDefaults.standard.string(forKey: "slengine.relay.quality.v1") ?? ""
    ) ?? .smooth30 {
        didSet {
            UserDefaults.standard.set(qualityProfile.rawValue, forKey: "slengine.relay.quality.v1")
            onQualityChange?(qualityProfile)
        }
    }

    var onQualityChange: ((RelayQualityProfile) -> Void)?

    var obsURLString: String? {
        streamURLString.map { "\($0)/obs" }
    }

    private nonisolated let core = WiFiRelayCore()
    private var frameResetWorkItem: DispatchWorkItem?

    func start() {
        guard !isRunning else { return }
        lastErrorMessage = nil
        let ip = WiFiAddressHelper.localWiFiIPv4()
        streamURLString = ip.map { "http://\($0):\(LiveBridgeConfig.relayPort)" }
        bonjourURLString = WiFiAddressHelper.localBonjourURL()
        BackgroundKeepAlive.shared.start(reason: "relay")
        core.start(
            onViewerCountChange: { [weak self] count in
                Task { @MainActor in
                    self?.viewerCount = count
                }
            },
            onRunningChange: { [weak self] running, errMsg in
                Task { @MainActor in
                    self?.isRunning = running
                    self?.lastErrorMessage = errMsg
                    if running {
                        let freshIP = WiFiAddressHelper.localWiFiIPv4()
                        self?.streamURLString = freshIP.map { "http://\($0):\(LiveBridgeConfig.relayPort)" }
                        self?.bonjourURLString = WiFiAddressHelper.localBonjourURL()
                    } else {
                        self?.isReceivingFrames = false
                        self?.currentFPS = 0
                    }
                }
            },
            onFPSUpdate: { [weak self] fps in
                Task { @MainActor in
                    guard let self else { return }
                    self.currentFPS = fps
                    self.isReceivingFrames = fps > 0
                    self.frameResetWorkItem?.cancel()
                    let work = DispatchWorkItem { [weak self] in
                        self?.isReceivingFrames = false
                        self?.currentFPS = 0
                    }
                    self.frameResetWorkItem = work
                    DispatchQueue.main.asyncAfter(deadline: .now() + 2.5, execute: work)
                }
            }
        )
    }

    func restart() {
        stop()
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.15) { [weak self] in
            self?.start()
        }
    }

    func stop() {
        frameResetWorkItem?.cancel()
        frameResetWorkItem = nil
        core.stop()
        BackgroundKeepAlive.shared.stop(reason: "relay")
        isRunning = false
        isReceivingFrames = false
        currentFPS = 0
        viewerCount = 0
        lastErrorMessage = nil
    }

    /// Fallback entry point if any frame arrives via HTTP `/frame`.
    nonisolated func pushJPEGFrame(_ jpegData: Data) {
        core.pushJPEGFrame(jpegData)
    }
}

private final class WiFiRelayCore: @unchecked Sendable {
    private let queue = DispatchQueue(label: "com.slesdrafts.slengine.wifirelay", qos: .userInteractive)
    private var httpListener: NWListener?
    private var ingestListener: NWListener?
    private var ingestConnections: [ObjectIdentifier: NWConnection] = [:]
    private var streamClients: [ObjectIdentifier: RelayStreamClient] = [:]

    private var latestJPEG: Data?
    private var lastFrameDate: Date = .distantPast
    private var fpsCounter: Int = 0
    private var fpsWindowStart: Date = Date()
    private var reportedFPS: Int = 0
    private var staticKeepAliveTimer: DispatchSourceTimer?

    private var onViewerCountChange: ((Int) -> Void)?
    private var onRunningChange: ((Bool, String?) -> Void)?
    private var onFPSUpdate: ((Int) -> Void)?

    private final class RelayStreamClient {
        let connection: NWConnection
        var isSending: Bool = false
        var sendStartedAt: Date = .distantPast
        var pendingFrame: Data?
        init(connection: NWConnection) {
            self.connection = connection
        }
    }

    func start(
        onViewerCountChange: @escaping (Int) -> Void,
        onRunningChange: @escaping (Bool, String?) -> Void,
        onFPSUpdate: @escaping (Int) -> Void
    ) {
        queue.async { [weak self] in
            guard let self else { return }
            self.stopOnQueue()
            self.onViewerCountChange = onViewerCountChange
            self.onRunningChange = onRunningChange
            self.onFPSUpdate = onFPSUpdate
            self.fpsCounter = 0
            self.fpsWindowStart = Date()

            self.startIngestListenerOnQueue()
            self.startHTTPListenerOnQueue()
            self.startStaticKeepAliveOnQueue()
        }
    }

    /// ReplayKit only delivers new buffers when screen pixels change. When Brawl Stars sits static
    /// for >1.5s, re-emit the last frame to connected MJPEG clients so Chrome/Edge/OBS never time out!
    private func startStaticKeepAliveOnQueue() {
        staticKeepAliveTimer?.cancel()
        let timer = DispatchSource.makeTimerSource(queue: queue)
        timer.schedule(deadline: .now() + 2.0, repeating: 1.5)
        timer.setEventHandler { [weak self] in
            guard let self else { return }
            let now = Date()
            // Evict any zombie PC browser tabs stuck in-flight for > 8s (e.g. closed Wi-Fi tab without TCP FIN)
            var deadIds: [ObjectIdentifier] = []
            for (id, client) in self.streamClients {
                if client.isSending && now.timeIntervalSince(client.sendStartedAt) > 8.0 {
                    deadIds.append(id)
                }
            }
            for id in deadIds {
                self.removeClient(id: id)
            }
            guard let jpeg = self.latestJPEG,
                  !self.streamClients.isEmpty,
                  !self.ingestConnections.isEmpty,
                  now.timeIntervalSince(self.lastFrameDate) >= 1.4 else {
                return
            }
            for (id, client) in self.streamClients {
                self.enqueueFrame(jpeg, for: client, id: id)
            }
        }
        timer.resume()
        staticKeepAliveTimer = timer
    }

    func stop() {
        queue.async { [weak self] in
            self?.stopOnQueue()
        }
    }

    func pushJPEGFrame(_ jpegData: Data) {
        queue.async { [weak self] in
            self?.broadcastFrameOnQueue(jpegData)
        }
    }

    // MARK: - Loopback Binary Ingest (`127.0.0.1:47823`)

    private func startIngestListenerOnQueue() {
        guard let port = NWEndpoint.Port(rawValue: LiveBridgeConfig.videoStreamPort) else { return }
        let tcpOpts = NWProtocolTCP.Options()
        tcpOpts.noDelay = true
        let params = NWParameters(tls: nil, tcp: tcpOpts)
        params.allowLocalEndpointReuse = true
        params.requiredLocalEndpoint = NWEndpoint.hostPort(host: .ipv4(.loopback), port: port)

        do {
            let listener = try NWListener(using: params)
            listener.newConnectionHandler = { [weak self] conn in
                self?.handleIngestConnection(conn)
            }
            listener.stateUpdateHandler = { [weak self] state in
                guard let self else { return }
                switch state {
                case .failed, .waiting:
                    // Self-heal loopback ingest socket if iPadOS reclaims port 47823 while backgrounded!
                    guard self.ingestListener === listener else { return }
                    listener.cancel()
                    self.ingestListener = nil
                    self.queue.asyncAfter(deadline: .now() + 1.2) { [weak self] in
                        guard let self, self.httpListener != nil, self.ingestListener == nil else { return }
                        self.startIngestListenerOnQueue()
                    }
                default:
                    break
                }
            }
            listener.start(queue: queue)
            self.ingestListener = listener
        } catch {
            // Non-fatal
        }
    }

    private func handleIngestConnection(_ connection: NWConnection) {
        let id = ObjectIdentifier(connection)
        ingestConnections[id] = connection
        connection.stateUpdateHandler = { [weak self] state in
            if case .failed = state {
                self?.ingestConnections.removeValue(forKey: id)?.cancel()
            } else if case .cancelled = state {
                self?.ingestConnections.removeValue(forKey: id)
            }
        }
        connection.start(queue: queue)
        readIngestLengthPrefix(from: connection, id: id)
    }

    private func readIngestLengthPrefix(from connection: NWConnection, id: ObjectIdentifier) {
        connection.receive(minimumIncompleteLength: 4, maximumLength: 4) { [weak self] data, _, isComplete, error in
            guard let self else { return }
            if error != nil || isComplete || data == nil || data!.count < 4 {
                self.ingestConnections.removeValue(forKey: id)?.cancel()
                return
            }
            let bytes = [UInt8](data!)
            let frameLength = Int(
                (UInt32(bytes[0]) << 24) |
                (UInt32(bytes[1]) << 16) |
                (UInt32(bytes[2]) << 8) |
                UInt32(bytes[3])
            )
            guard frameLength > 100 && frameLength < 1_200_000 else {
                self.ingestConnections.removeValue(forKey: id)?.cancel()
                return
            }
            self.readIngestFrameBody(from: connection, id: id, expectedLength: frameLength, accumulated: Data(capacity: frameLength))
        }
    }

    private func readIngestFrameBody(
        from connection: NWConnection,
        id: ObjectIdentifier,
        expectedLength: Int,
        accumulated: Data
    ) {
        let remaining = expectedLength - accumulated.count
        guard remaining > 0 else {
            broadcastFrameOnQueue(accumulated)
            readIngestLengthPrefix(from: connection, id: id)
            return
        }
        connection.receive(minimumIncompleteLength: 1, maximumLength: remaining) { [weak self] data, _, isComplete, error in
            guard let self else { return }
            if error != nil || (isComplete && (data == nil || data!.isEmpty)) {
                self.ingestConnections.removeValue(forKey: id)?.cancel()
                return
            }
            var buf = accumulated
            if let data { buf.append(data) }
            if buf.count >= expectedLength {
                self.broadcastFrameOnQueue(buf.prefix(expectedLength))
                self.readIngestLengthPrefix(from: connection, id: id)
            } else {
                self.readIngestFrameBody(from: connection, id: id, expectedLength: expectedLength, accumulated: buf)
            }
        }
    }

    // MARK: - LAN HTTP + Persistent MJPEG Egress (`0.0.0.0:47822`)

    private func startHTTPListenerOnQueue() {
        guard let port = NWEndpoint.Port(rawValue: LiveBridgeConfig.relayPort) else {
            onRunningChange?(false, "Ungültiger Port")
            return
        }
        let tcpOpts = NWProtocolTCP.Options()
        tcpOpts.noDelay = true
        let params = NWParameters(tls: nil, tcp: tcpOpts)
        params.allowLocalEndpointReuse = true

        do {
            // IMPORTANT: Do NOT set `listener.service` here! On iOS 17+, Bonjour registration
            // on the primary HTTP listener can fail with PolicyDenied (-65570) and prevent
            // LAN connections on `:47822` completely. Binding raw TCP on `0.0.0.0:47822`
            // guarantees instant, rock-solid LAN connectivity from Windows/Mac browsers & OBS.
            let listener = try NWListener(using: params, on: port)
            listener.newConnectionHandler = { [weak self] connection in
                self?.handleHTTPConnection(connection)
            }
            listener.stateUpdateHandler = { [weak self] state in
                switch state {
                case .ready:
                    self?.onRunningChange?(true, nil)
                case .waiting(let err):
                    self?.onRunningChange?(false, "Wartet auf Lokales Netzwerk (\(err.localizedDescription))")
                case .failed(let err):
                    self?.onRunningChange?(false, "Server-Fehler: \(err.localizedDescription)")
                case .cancelled:
                    self?.onRunningChange?(false, nil)
                default:
                    break
                }
            }
            listener.start(queue: queue)
            self.httpListener = listener
        } catch {
            onRunningChange?(false, "Port \(LiveBridgeConfig.relayPort) belegt: \(error.localizedDescription)")
        }
    }

    private func broadcastFrameOnQueue(_ jpegData: Data) {
        latestJPEG = jpegData
        let now = Date()
        lastFrameDate = now
        fpsCounter += 1
        let elapsed = now.timeIntervalSince(fpsWindowStart)
        if elapsed >= 1.0 {
            let fps = max(1, Int((Double(fpsCounter) / elapsed).rounded()))
            reportedFPS = fps
            fpsCounter = 0
            fpsWindowStart = now
            onFPSUpdate?(fps)
        } else if reportedFPS == 0 {
            reportedFPS = 12
            onFPSUpdate?(12)
        }

        for (id, client) in streamClients {
            enqueueFrame(jpegData, for: client, id: id)
        }
    }

    private func stopOnQueue() {
        staticKeepAliveTimer?.cancel()
        staticKeepAliveTimer = nil
        httpListener?.cancel()
        httpListener = nil
        ingestListener?.cancel()
        ingestListener = nil
        for (_, conn) in ingestConnections { conn.cancel() }
        ingestConnections.removeAll()
        for (_, client) in streamClients { client.connection.cancel() }
        streamClients.removeAll()
        latestJPEG = nil
        lastFrameDate = .distantPast
        reportedFPS = 0
        onViewerCountChange?(0)
        onRunningChange?(false, nil)
    }

    private func handleHTTPConnection(_ connection: NWConnection) {
        connection.start(queue: queue)
        connection.receive(minimumIncompleteLength: 1, maximumLength: 8192) { [weak self] data, _, _, error in
            guard let self, error == nil, let data, let req = String(data: data, encoding: .utf8) else {
                connection.cancel()
                return
            }

            let requestLines = req.components(separatedBy: "\r\n")
            let firstLine = requestLines.first ?? ""
            let parts = firstLine.split(separator: " ")
            let path = parts.count >= 2 ? String(parts[1]) : "/"
            let requestHost = self.extractRequestHost(from: requestLines)

            if path.hasPrefix("/stream") {
                self.upgradeToMJPEGStream(connection)
            } else if path.hasPrefix("/obs") {
                self.serveZeroUIOBSHTML(on: connection)
            } else if path.hasPrefix("/Slengine-Live.bat") || path.hasPrefix("/launcher.bat") {
                self.serveWindowsAppLauncherBat(host: requestHost, on: connection)
            } else if path.hasPrefix("/Slengine-Live.html") || path.hasPrefix("/player.html") {
                self.serveStandaloneZeroIPHTML(host: requestHost, on: connection)
            } else if path.hasPrefix("/health") {
                let resp = Data("HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nAccess-Control-Allow-Origin: *\r\nContent-Length: 2\r\nCache-Control: no-store\r\nConnection: close\r\n\r\nok".utf8)
                connection.send(content: resp, completion: .contentProcessed { _ in connection.cancel() })
            } else if path.hasPrefix("/status") {
                self.serveStatusJSON(on: connection)
            } else if path.hasPrefix("/manifest.webmanifest") {
                self.serveWebManifest(on: connection)
            } else if path.hasPrefix("/frame.jpg") {
                self.serveSingleJPEG(on: connection)
            } else {
                self.serveViewerHTML(on: connection)
            }
        }
    }

    private func extractRequestHost(from lines: [String]) -> String {
        for line in lines.dropFirst() {
            if line.lowercased().hasPrefix("host:") {
                let raw = line.dropFirst(5).trimmingCharacters(in: .whitespacesAndNewlines)
                let allowed = CharacterSet(charactersIn: "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789.-:")
                let sanitized = String(raw.unicodeScalars.filter { allowed.contains($0) })
                if !sanitized.isEmpty {
                    return sanitized
                }
            }
        }
        let fallbackIP = WiFiAddressHelper.localWiFiIPv4() ?? "127.0.0.1"
        return "\(fallbackIP):\(LiveBridgeConfig.relayPort)"
    }

    private func serveStatusJSON(on connection: NWConnection) {
        // Stay live while ReplayKit ingest socket is connected even on motionless draft screens!
        let hasActiveIngest = !ingestConnections.isEmpty
        let isLive = latestJPEG != nil && (hasActiveIngest || Date().timeIntervalSince(lastFrameDate) < 30.0)
        let shownFPS = isLive ? max(1, reportedFPS) : 0
        let json = "{\"live\":\(isLive ? "true" : "false"),\"fps\":\(shownFPS)}"
        let body = Data(json.utf8)
        let header = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nAccess-Control-Allow-Origin: *\r\nContent-Length: \(body.count)\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n"
        var resp = Data(header.utf8)
        resp.append(body)
        connection.send(content: resp, completion: .contentProcessed { _ in
            connection.cancel()
        })
    }

    private func serveSingleJPEG(on connection: NWConnection) {
        guard let jpeg = latestJPEG, !jpeg.isEmpty else {
            let emptyResp = Data("HTTP/1.1 204 No Content\r\nAccess-Control-Allow-Origin: *\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n".utf8)
            connection.send(content: emptyResp, completion: .contentProcessed { _ in
                connection.cancel()
            })
            return
        }
        let header = "HTTP/1.1 200 OK\r\nContent-Type: image/jpeg\r\nAccess-Control-Allow-Origin: *\r\nContent-Length: \(jpeg.count)\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n"
        var resp = Data(header.utf8)
        resp.append(jpeg)
        connection.send(content: resp, completion: .contentProcessed { _ in
            connection.cancel()
        })
    }

    /// Downloads a 1-click Windows `.bat` launcher that opens Chrome / Edge / Brave in native
    /// `--app=` mode: zero address bar, zero "Nicht sicher", zero IP address, resizable window for Discord!
    private func serveWindowsAppLauncherBat(host: String, on connection: NWConnection) {
        let lines: [String] = [
            "@echo off",
            "set \"URL=http://\(host)/obs\"",
            "if exist \"%ProgramFiles%\\Google\\Chrome\\Application\\chrome.exe\" (",
            "  start \"\" \"%ProgramFiles%\\Google\\Chrome\\Application\\chrome.exe\" --app=\"%URL%\" --window-size=1280,860",
            "  exit /b 0",
            ")",
            "if exist \"%ProgramFiles(x86)%\\Google\\Chrome\\Application\\chrome.exe\" (",
            "  start \"\" \"%ProgramFiles(x86)%\\Google\\Chrome\\Application\\chrome.exe\" --app=\"%URL%\" --window-size=1280,860",
            "  exit /b 0",
            ")",
            "if exist \"%LocalAppData%\\Google\\Chrome\\Application\\chrome.exe\" (",
            "  start \"\" \"%LocalAppData%\\Google\\Chrome\\Application\\chrome.exe\" --app=\"%URL%\" --window-size=1280,860",
            "  exit /b 0",
            ")",
            "if exist \"%ProgramFiles(x86)%\\Microsoft\\Edge\\Application\\msedge.exe\" (",
            "  start \"\" \"%ProgramFiles(x86)%\\Microsoft\\Edge\\Application\\msedge.exe\" --app=\"%URL%\" --window-size=1280,860",
            "  exit /b 0",
            ")",
            "if exist \"%ProgramFiles%\\Microsoft\\Edge\\Application\\msedge.exe\" (",
            "  start \"\" \"%ProgramFiles%\\Microsoft\\Edge\\Application\\msedge.exe\" --app=\"%URL%\" --window-size=1280,860",
            "  exit /b 0",
            ")",
            "if exist \"%LocalAppData%\\BraveSoftware\\Brave-Browser\\Application\\brave.exe\" (",
            "  start \"\" \"%LocalAppData%\\BraveSoftware\\Brave-Browser\\Application\\brave.exe\" --app=\"%URL%\" --window-size=1280,860",
            "  exit /b 0",
            ")",
            "start \"\" \"%URL%\"",
            ""
        ]
        let body = Data(lines.joined(separator: "\r\n").utf8)
        let header = "HTTP/1.1 200 OK\r\nContent-Type: application/octet-stream\r\nContent-Disposition: attachment; filename=\"Slengine-Live.bat\"\r\nContent-Length: \(body.count)\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n"
        var resp = Data(header.utf8)
        resp.append(body)
        connection.send(content: resp, completion: .contentProcessed { _ in
            connection.cancel()
        })
    }

    /// Downloads a standalone local HTML player so even in a normal Chrome tab the address bar shows
    /// only `Slengine-Live.html` — never the iPad's IP address.
    private func serveStandaloneZeroIPHTML(host: String, on connection: NWConnection) {
        let baseURL = "http://\(host)"
        let html = """
        <!doctype html>
        <html lang="de">
        <head>
          <meta charset="utf-8" />
          <meta name="viewport" content="width=device-width,initial-scale=1" />
          <title>Slengine Live</title>
          <style>
            * { box-sizing: border-box; margin: 0; padding: 0; }
            html, body { width: 100%; height: 100%; background: #000; color: #fafafa; font-family: -apple-system, BlinkMacSystemFont, Inter, sans-serif; overflow: hidden; }
            #wrap { position: relative; width: 100vw; height: 100vh; display: flex; align-items: center; justify-content: center; background: #000; cursor: pointer; }
            :fullscreen #wrap { cursor: none; }
            #feed { width: 100%; height: 100%; object-fit: contain; display: none; background: #000; }
            #feed.live { display: block; }
            #wait { position: absolute; inset: 0; display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 10px; background: #000; text-align: center; padding: 24px; }
            #wait.hidden { display: none; }
            .badge { background: #0c0c0c; color: #3ecf8e; border: 1px solid rgba(62,207,142,0.45); border-radius: 999px; padding: 6px 14px; font-size: 12px; font-weight: 800; letter-spacing: 0.06em; }
            .title { font-size: 19px; font-weight: 800; color: #fafafa; }
            .sub { font-size: 13px; color: #a1a1aa; max-width: 420px; line-height: 1.5; }
          </style>
        </head>
        <body>
          <div id="wrap" ondblclick="toggleFS()">
            <img id="feed" alt="Slengine Live" />
            <div id="wait">
              <div class="badge">SLENGINE · LIVE</div>
              <div class="title">Warte auf iPad-Stream …</div>
              <div class="sub">Doppelklick oder F für Vollbild · Keine IP in der Adressleiste.</div>
            </div>
          </div>
          <script>
            const BASE = '\(baseURL)';
            const img = document.getElementById('feed');
            const wait = document.getElementById('wait');
            let attached = false;
            function toggleFS() {
              if (!document.fullscreenElement) document.documentElement.requestFullscreen?.();
              else document.exitFullscreen?.();
            }
            window.addEventListener('keydown', (e) => { if (e.key === 'f' || e.key === 'F') toggleFS(); });
            img.onload = () => { img.classList.add('live'); wait.classList.add('hidden'); };
            img.onerror = () => {
              attached = false;
              img.classList.remove('live');
              wait.classList.remove('hidden');
              img.removeAttribute('src');
            };
            async function poll() {
              try {
                const r = await fetch(BASE + '/status?t=' + Date.now(), { cache: 'no-store' });
                const j = await r.json();
                if (j.live) {
                  if (!attached) { attached = true; img.src = BASE + '/stream?t=' + Date.now(); }
                } else if (attached) {
                  attached = false; img.classList.remove('live'); wait.classList.remove('hidden'); img.removeAttribute('src');
                }
              } catch (e) {
                if (!attached) { attached = true; img.src = BASE + '/stream?t=' + Date.now(); }
              }
            }
            poll();
            setInterval(poll, 1000);
          </script>
        </body>
        </html>
        """
        let body = Data(html.utf8)
        let header = "HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Disposition: attachment; filename=\"Slengine-Live.html\"\r\nContent-Length: \(body.count)\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n"
        var resp = Data(header.utf8)
        resp.append(body)
        connection.send(content: resp, completion: .contentProcessed { _ in
            connection.cancel()
        })
    }

    private func serveZeroUIOBSHTML(on connection: NWConnection) {
        let html = """
        <!doctype html>
        <html lang="de">
        <head>
          <meta charset="utf-8" />
          <title>Slengine Live</title>
          <style>
            * { box-sizing: border-box; margin: 0; padding: 0; }
            html, body { width: 100%; height: 100%; background: #000; color: #fafafa; font-family: -apple-system, BlinkMacSystemFont, Inter, sans-serif; overflow: hidden; }
            #wrap { position: relative; width: 100vw; height: 100vh; display: flex; align-items: center; justify-content: center; background: #000; }
            #f { width: 100vw; height: 100vh; object-fit: contain; display: none; }
            #f.live { display: block; }
            #wait { position: absolute; inset: 0; display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 10px; text-align: center; padding: 20px; }
            #wait.hidden { display: none; }
            .badge { background: #0c0c0c; color: #3ecf8e; border: 1px solid rgba(62,207,142,0.45); border-radius: 999px; padding: 5px 12px; font-size: 11px; font-weight: 800; letter-spacing: 0.06em; }
            .sub { font-size: 13px; color: #71717a; }
          </style>
        </head>
        <body>
          <div id="wrap" ondblclick="toggleFS()">
            <img id="f" alt="Slengine Live" />
            <div id="wait">
              <div class="badge">SLENGINE · LIVE</div>
              <div class="sub">Warte auf iPad-Bildschirmübertragung …</div>
            </div>
          </div>
          <script>
            const f = document.getElementById('f');
            const wait = document.getElementById('wait');
            let attached = false;
            function toggleFS() {
              if (!document.fullscreenElement) document.documentElement.requestFullscreen?.();
              else document.exitFullscreen?.();
            }
            window.addEventListener('keydown', (e) => { if (e.key === 'f' || e.key === 'F') toggleFS(); });
            f.onload = () => { f.classList.add('live'); wait.classList.add('hidden'); };
            f.onerror = () => { attached = false; f.classList.remove('live'); wait.classList.remove('hidden'); f.removeAttribute('src'); };
            async function poll() {
              try {
                const r = await fetch('/status?t=' + Date.now(), { cache: 'no-store' });
                const j = await r.json();
                if (j.live) {
                  if (!attached) { attached = true; f.src = '/stream?t=' + Date.now(); }
                } else if (attached) {
                  attached = false; f.classList.remove('live'); wait.classList.remove('hidden'); f.removeAttribute('src');
                }
              } catch (e) {}
            }
            poll();
            setInterval(poll, 1000);
          </script>
        </body>
        </html>
        """
        let body = Data(html.utf8)
        let header = "HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: \(body.count)\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n"
        var resp = Data(header.utf8)
        resp.append(body)
        connection.send(content: resp, completion: .contentProcessed { _ in
            connection.cancel()
        })
    }

    private func serveWebManifest(on connection: NWConnection) {
        let json = """
        {"name":"Slengine Live Stream","short_name":"Slengine","start_url":"/","display":"standalone","background_color":"#000000","theme_color":"#000000"}
        """
        let body = Data(json.utf8)
        let header = "HTTP/1.1 200 OK\r\nContent-Type: application/manifest+json\r\nContent-Length: \(body.count)\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n"
        var resp = Data(header.utf8)
        resp.append(body)
        connection.send(content: resp, completion: .contentProcessed { _ in
            connection.cancel()
        })
    }

    private func serveViewerHTML(on connection: NWConnection) {
        let html = """
        <!doctype html>
        <html lang="de">
        <head>
          <meta charset="utf-8" />
          <meta name="viewport" content="width=device-width,initial-scale=1" />
          <link rel="manifest" href="/manifest.webmanifest" />
          <title>Slengine · Brawl Stars Live</title>
          <style>
            * { box-sizing: border-box; margin: 0; padding: 0; }
            html, body { width: 100%; height: 100%; background: #000; color: #fafafa; font-family: -apple-system, BlinkMacSystemFont, Inter, sans-serif; overflow: hidden; }
            #wrap { position: relative; width: 100vw; height: 100vh; display: flex; align-items: center; justify-content: center; background: #000; cursor: pointer; }
            :fullscreen #wrap { cursor: none; }
            #feed { width: 100%; height: 100%; object-fit: contain; display: none; background: #000; }
            #feed.fill { object-fit: cover; }
            #feed.live { display: block; }
            #wait { position: absolute; inset: 0; display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 12px; background: #000; text-align: center; padding: 24px; }
            #wait.hidden { display: none; }
            .badge { background: #0c0c0c; color: #3ecf8e; border: 1px solid rgba(62,207,142,0.45); border-radius: 999px; padding: 6px 14px; font-size: 12px; font-weight: 800; letter-spacing: 0.06em; }
            .title { font-size: 20px; font-weight: 800; color: #fafafa; }
            .sub { font-size: 14px; color: #a1a1aa; max-width: 480px; line-height: 1.5; }
            .tip { font-size: 12px; color: #71717a; max-width: 500px; margin-top: 4px; line-height: 1.45; }
            #bar { position: fixed; top: 12px; right: 12px; display: flex; gap: 8px; opacity: 0.16; transition: opacity 0.2s; z-index: 10; }
            #bar:hover { opacity: 1; }
            button, .btn { background: #fafafa; color: #000; border: 0; border-radius: 8px; padding: 8px 14px; font-weight: 700; font-size: 13px; cursor: pointer; text-decoration: none; display: inline-flex; align-items: center; justify-content: center; }
            .pill { background: #0c0c0c; color: #3ecf8e; border: 1px solid rgba(62,207,142,0.45); border-radius: 8px; padding: 8px 12px; font-size: 12px; font-weight: 700; font-variant-numeric: tabular-nums; }
            #actionRow { position: fixed; bottom: 20px; left: 50%; transform: translateX(-50%); display: flex; flex-wrap: wrap; justify-content: center; gap: 10px; z-index: 20; width: max-content; max-width: 94vw; transition: opacity 0.25s; }
            #actionRow.subtle { opacity: 0.12; }
            #actionRow.subtle:hover { opacity: 1; }
            #actionRow.hidden { display: none; }
            .actPrimary { background: #fafafa; color: #000; border-radius: 999px; padding: 11px 18px; font-weight: 800; font-size: 13px; box-shadow: 0 8px 28px rgba(0,0,0,0.65); }
            .actGreen { background: #3ecf8e; color: #000; border-radius: 999px; padding: 11px 18px; font-weight: 800; font-size: 13px; box-shadow: 0 8px 28px rgba(0,0,0,0.65); }
            .actGhost { background: #141414; color: #fafafa; border: 1px solid rgba(255,255,255,0.16); border-radius: 999px; padding: 11px 16px; font-weight: 700; font-size: 13px; box-shadow: 0 8px 28px rgba(0,0,0,0.65); }
          </style>
        </head>
        <body>
          <div id="wrap" ondblclick="toggleFS()">
            <img id="feed" alt="Slengine Live Stream" />
            <div id="wait">
              <div class="badge">SLENGINE · LIVE RELAY</div>
              <div class="title">Warte auf iPad-Bildschirmübertragung …</div>
              <div class="sub">Tippe in Slengine auf deinem iPad auf <b>„Live starten“</b> und wechsle zu Brawl Stars.</div>
              <div class="tip">Keine IP in Chrome sichtbar? Klicke unten auf <b>„App-Fenster ohne Leiste (.bat)“</b> (öffnet ein sauberes Fenster ohne Adressleiste für Discord) oder auf <b>„Vollbild“</b> (F11).</div>
            </div>
          </div>
          <div id="actionRow">
            <button class="actPrimary" onclick="toggleFS()">Vollbild (Adressleiste weg)</button>
            <a class="btn actGreen" href="/Slengine-Live.bat" download="Slengine-Live.bat">App-Fenster ohne Leiste (.bat)</a>
            <a class="btn actGhost" href="/Slengine-Live.html" download="Slengine-Live.html">IP-freier Tab (.html)</a>
          </div>
          <div id="bar">
            <span class="pill" id="fps">WARTET</span>
            <button onclick="toggleFit()" id="fitBtn">Strecken</button>
            <button onclick="openClean()">Popup</button>
            <button onclick="toggleFS()">Vollbild</button>
          </div>
          <script>
            const img = document.getElementById('feed');
            const wait = document.getElementById('wait');
            const fpsEl = document.getElementById('fps');
            const actionRow = document.getElementById('actionRow');
            let attached = false;

            function syncActionRow() {
              if (document.fullscreenElement || window.innerHeight >= screen.height - 20) {
                actionRow.classList.add('hidden');
              } else {
                actionRow.classList.remove('hidden');
              }
            }
            document.addEventListener('fullscreenchange', syncActionRow);
            window.addEventListener('resize', syncActionRow);
            window.addEventListener('keydown', (e) => { if (e.key === 'f' || e.key === 'F') toggleFS(); });
            syncActionRow();

            function toggleFS() {
              if (!document.fullscreenElement) {
                document.documentElement.requestFullscreen?.();
              } else {
                document.exitFullscreen?.();
              }
            }
            function toggleFit() {
              img.classList.toggle('fill');
              document.getElementById('fitBtn').textContent = img.classList.contains('fill') ? 'Original' : 'Strecken';
            }
            function openClean() {
              const origin = window.location.origin;
              const w = window.open('', 'SlengineLive', 'popup=yes,width=1280,height=860,menubar=no,toolbar=no,location=no,status=no');
              if (!w) {
                window.open('/obs', 'SlengineLive', 'popup=yes,width=1280,height=860');
                return;
              }
              w.document.open();
              w.document.write(
                '<!doctype html><html><head><meta charset="utf-8"><title>Slengine Live</title>' +
                '<style>html,body{margin:0;width:100%;height:100%;background:#000;overflow:hidden}img{width:100vw;height:100vh;object-fit:contain;display:block}</style>' +
                '</head><body><img id="f" src="' + origin + '/stream?t=' + Date.now() + '"/>' +
                '<script>const f=document.getElementById("f");f.onerror=()=>setTimeout(()=>{f.src="' + origin + '/stream?t="+Date.now()},800);<\\/script></body></html>'
              );
              w.document.close();
            }

            img.onload = () => {
              img.classList.add('live');
              wait.classList.add('hidden');
              actionRow.classList.add('subtle');
            };
            img.onerror = () => {
              attached = false;
              img.classList.remove('live');
              wait.classList.remove('hidden');
              actionRow.classList.remove('subtle');
              img.removeAttribute('src');
            };

            async function checkStatus() {
              try {
                const r = await fetch('/status?t=' + Date.now(), { cache: 'no-store' });
                const j = await r.json();
                if (j.live) {
                  fpsEl.textContent = 'LIVE · ' + (j.fps || 20) + ' FPS';
                  if (!attached) {
                    attached = true;
                    img.src = '/stream?t=' + Date.now();
                  }
                } else {
                  fpsEl.textContent = 'WARTET';
                  if (attached) {
                    attached = false;
                    img.classList.remove('live');
                    wait.classList.remove('hidden');
                    actionRow.classList.remove('subtle');
                    img.removeAttribute('src');
                  }
                }
              } catch (e) {}
            }
            checkStatus();
            setInterval(checkStatus, 1000);
          </script>
        </body>
        </html>
        """
        let body = Data(html.utf8)
        let header = "HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: \(body.count)\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n"
        var payload = Data(header.utf8)
        payload.append(body)
        connection.send(content: payload, completion: .contentProcessed { _ in
            connection.cancel()
        })
    }

    private func upgradeToMJPEGStream(_ connection: NWConnection) {
        let id = ObjectIdentifier(connection)
        let client = RelayStreamClient(connection: connection)
        streamClients[id] = client
        onViewerCountChange?(streamClients.count)

        connection.stateUpdateHandler = { [weak self] state in
            if case .failed = state {
                self?.removeClient(id: id)
            } else if case .cancelled = state {
                self?.removeClient(id: id)
            }
        }

        let header = "HTTP/1.1 200 OK\r\nContent-Type: multipart/x-mixed-replace; boundary=slengineframe\r\nAccess-Control-Allow-Origin: *\r\nCache-Control: no-cache, no-store, must-revalidate\r\nPragma: no-cache\r\nConnection: keep-alive\r\n\r\n"
        client.isSending = true
        connection.send(content: Data(header.utf8), completion: .contentProcessed { [weak self] error in
            guard let self else { return }
            if error != nil {
                self.removeClient(id: id)
                return
            }
            client.isSending = false
            if let jpeg = self.latestJPEG {
                self.enqueueFrame(jpeg, for: client, id: id)
            }
        })
    }

    private func enqueueFrame(_ jpegData: Data, for client: RelayStreamClient, id: ObjectIdentifier) {
        if client.isSending {
            // Keep only the newest frame (latest-frame-wins, zero queue lag!)
            client.pendingFrame = jpegData
            return
        }
        sendNow(jpegData, to: client, id: id)
    }

    private static let crlfData = Data("\r\n".utf8)

    private func sendNow(_ jpegData: Data, to client: RelayStreamClient, id: ObjectIdentifier) {
        client.isSending = true
        client.sendStartedAt = Date()
        let partHeader = Data("--slengineframe\r\nContent-Type: image/jpeg\r\nContent-Length: \(jpegData.count)\r\n\r\n".utf8)

        // Zero-copy MJPEG part delivery via NWConnection.batch
        client.connection.batch {
            client.connection.send(content: partHeader, completion: .idempotent)
            client.connection.send(content: jpegData, completion: .idempotent)
            client.connection.send(content: Self.crlfData, completion: .contentProcessed { [weak self] error in
                guard let self else { return }
                if error != nil {
                    self.removeClient(id: id)
                    return
                }
                client.isSending = false
                if let next = client.pendingFrame {
                    client.pendingFrame = nil
                    self.sendNow(next, to: client, id: id)
                }
            })
        }
    }

    private func removeClient(id: ObjectIdentifier) {
        if let removed = streamClients.removeValue(forKey: id) {
            removed.connection.cancel()
            onViewerCountChange?(streamClients.count)
        }
    }
}

enum WiFiAddressHelper {
    /// Returns the device's Bonjour `.local` hostname URL (e.g. `http://iPad.local:47822`)
    /// so no numeric IP address appears in the PC browser URL bar.
    static func localBonjourURL() -> String? {
        let host = ProcessInfo.processInfo.hostName.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !host.isEmpty else { return nil }
        let normalized = host.hasSuffix(".local") ? host : "\(host).local"
        return "http://\(normalized):\(LiveBridgeConfig.relayPort)"
    }

    /// Returns the device's active local Wi-Fi IPv4 address (`en0`), e.g. `"192.168.178.42"`.
    static func localWiFiIPv4() -> String? {
        var address: String?
        var ifaddr: UnsafeMutablePointer<ifaddrs>?
        guard getifaddrs(&ifaddr) == 0, let firstAddr = ifaddr else { return nil }
        defer { freeifaddrs(ifaddr) }

        var ptr: UnsafeMutablePointer<ifaddrs>? = firstAddr
        while let current = ptr {
            let flags = Int32(current.pointee.ifa_flags)
            let isUp = (flags & IFF_UP) != 0
            let isRunning = (flags & IFF_RUNNING) != 0
            let isLoopback = (flags & IFF_LOOPBACK) != 0

            if isUp && isRunning && !isLoopback,
               let addr = current.pointee.ifa_addr,
               addr.pointee.sa_family == UInt8(AF_INET) {
                let name = String(cString: current.pointee.ifa_name)
                var hostname = [CChar](repeating: 0, count: Int(NI_MAXHOST))
                let res = getnameinfo(
                    addr,
                    socklen_t(addr.pointee.sa_len),
                    &hostname,
                    socklen_t(hostname.count),
                    nil,
                    0,
                    NI_NUMERICHOST
                )
                if res == 0 {
                    let ip = String(cString: hostname)
                    if name == "en0" {
                        return ip
                    }
                    if address == nil && (name.hasPrefix("en") || name.hasPrefix("bridge")) {
                        address = ip
                    }
                }
            }
            ptr = current.pointee.ifa_next
        }
        return address
    }
}
