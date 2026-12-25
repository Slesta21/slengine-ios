import Foundation

/// Why a profile could not be loaded, in the language of the app.
enum ConnectProblem: Equatable {
    case badTag, notFound, tooMany, maintenance, failed, emptyClipboard

    func text(english: Bool) -> String {
        switch self {
        case .badTag, .notFound: return english ? L("This player does not exist. Is the tag right?") : "Diesen Spieler gibt es nicht. Stimmt der Tag?"
        case .tooMany: return english ? L("Too many requests right now. Try again in a moment.") : "Gerade zu viele Anfragen. Versuch es gleich nochmal."
        case .maintenance: return english ? L("Brawl Stars is under maintenance.") : "Brawl Stars ist gerade in Wartung."
        case .failed: return english ? L("The profile could not be loaded.") : "Profil konnte nicht geladen werden."
        case .emptyClipboard: return english ? L("There is no tag in the clipboard.") : "In der Zwischenablage ist kein Tag."
        }
    }
}

struct ConnectedAccount: Codable, Identifiable, Equatable {
    let tag: String          // Uppercase without '#', e.g. "2PP8Y9QR"
    var name: String
    var trophies: Int
    var rankedElo: Int?
    var rankedRank: Int?
    var brawlerPowers: [String: Int]
    var brawlerHypercharges: [String]? = nil
    var updatedAt: TimeInterval
    var brawlerTrophies: [String: Int]? = nil
    /// Own Buffies (0–3) of the brawlers that can have them, nil or empty = the server does not say.
    var brawlerBuffies: [String: Int]? = nil

    /// The most played brawlers by trophies, a good start for the favourites.
    func mostPlayed(_ count: Int) -> [String] {
        (brawlerTrophies ?? [:]).filter { $0.value > 0 }.sorted { $0.value != $1.value ? $0.value > $1.value : $0.key < $1.key }.prefix(count).map(\.key)
    }

    var id: String { tag }
    var displayTag: String { "#\(tag)" }
    var hyperchargeSet: Set<String> { Set(brawlerHypercharges ?? []) }

    /// Maps Brawl Stars ranked tier / ELO to official rank icon index (1..7: Bronze..Pro).
    var rankIconIndex: Int {
        if let elo = rankedElo {
            if elo >= 11250 { return 7 } // Pro
            if elo >= 8250 { return 6 }  // Masters / Legendary+
            if elo >= 6000 { return 5 }  // Mythic / Legendary
            if elo >= 4500 { return 4 }  // Diamond
            if elo >= 3000 { return 3 }  // Gold
            if elo >= 1500 { return 2 }  // Silver
            return 1                     // Bronze
        }
        return 0
    }
}

/// Brawl Stars Ranked rank from Elo, 1:1 with the website (`RSCHW` / `RSTUF` / `rangVon` in index.html):
/// Bronze I … Masters III (3 sub-levels each) and Pro.
struct RankedRank: Equatable {
    /// Elo where each of the 22 steps starts (Bronze I … Masters III, Pro).
    static let thresholds = [0, 250, 500, 750, 1000, 1250, 1500, 2000, 2500, 3000, 3500, 4000,
                             4500, 5000, 5500, 6000, 6750, 7500, 8250, 9250, 10250, 11250]
    private static let tierKeys = ["bronze", "silver", "gold", "diamond", "mythic", "legendary", "masters", "pro"]
    private static let tierDE = ["Bronze", "Silber", "Gold", "Diamant", "Mythisch", "Legendär", "Masters", "Pro"]
    private static let tierEN = ["Bronze", "Silver", "Gold", "Diamond", "Mythic", "Legendary", "Masters", "Pro"]
    private static let subLabels = ["I", "II", "III"]

    /// 0 = Bronze … 6 = Masters, 7 = Pro
    let tier: Int
    /// 0...2 for I/II/III, `nil` for Pro
    let sub: Int?

    init?(elo: Int?) {
        guard let elo, elo >= 0 else { return nil }
        var i = 0
        for (k, t) in Self.thresholds.enumerated() where elo >= t { i = k }
        tier = min(7, i / 3)
        sub = tier == 7 ? nil : i % 3
    }

    /// Name of the bundled PNG in `Resources/OfficialAssets` (e.g. `masters`).
    var assetName: String { Self.tierKeys[tier] }

    func name(english: Bool) -> String {
        let base = english ? L(Self.tierEN[tier]) : Self.tierDE[tier]
        guard let sub else { return base }
        return "\(base) \(Self.subLabels[sub])"
    }
}

struct LobbyPlayerElo: Codable, Identifiable, Equatable {
    let tag: String
    let name: String
    let brawlerKey: String
    let isOurs: Bool
    let isMe: Bool
    var eloBefore: Int?
    var eloAfter: Int?

    var id: String { "\(tag)|\(brawlerKey)" }
}

/// Exact port of Claude's `lvEloErg()` / `lvEloX()` / `lvEloVerl()` from `quelle/ld/live-ui.js`
/// (Build 753 Masters formula + Build 798 <8250 formula calibrated on 1,351 real Ranked sets).
struct RankedEloEstimate: Codable, Equatable {
    let e20: Int          // 2:0 win (positive)
    let e21: Int          // 2:1 win (positive)
    let e12: Int          // 1:2 loss (negative)
    let e02: Int          // 0:2 loss (negative)
    let ourAvgElo: Int
    let enemyAvgElo: Int
    let isFromLobby: Bool
    let setScore: String? // e.g. "1:0", "1:1", "2:1"
    let actualDelta: Int?

    var values: [Int] { [e20, e21, e12, e02] }

    func expectedElo(for bo3: Bo3SetDistribution) -> Int {
        let vals = bo3.values
        var ev: Double = 0
        ev += vals[0] * Double(e20)
        ev += vals[1] * Double(e21)
        ev += vals[2] * Double(e12)
        ev += vals[3] * Double(e02)
        return Int(ev.rounded())
    }

    static func formatDelta(_ value: Int) -> String {
        if value > 0 { return "+\(value)" }
        if value < 0 { return "−\(abs(value))" }
        return "±0"
    }

    var compactSummary: String {
        "2:0 \(Self.formatDelta(e20)) · 2:1 \(Self.formatDelta(e21)) · 1:2 \(Self.formatDelta(e12)) · 0:2 \(Self.formatDelta(e02))"
    }

    /// Exact port of `lvEloX(dVerlMinusGew, f, minB)` (Build 753).
    private static func eloX(_ dVerlMinusGew: Double, factor f: Double, minBase: Int) -> Int {
        let raw = Int((200.0 / (1.0 + pow(10.0, -dVerlMinusGew / 2000.0))).rounded())
        let b = max(raw, minBase)
        if f < 1.0 && b >= 120 {
            return Int((Double(b) * 0.951).rounded())
        }
        return Int(floor(Double(b) * f + 1e-9))
    }

    /// Exact port of `lvEloVerl(d, f, ich)` (Build 753).
    private static func eloLoss(_ d: Double, factor f: Double, myElo: Int) -> Int {
        let minB = myElo >= 9250 ? 90 : (myElo >= 8250 ? 80 : 0)
        var x = eloX(d, factor: f, minBase: minB)
        if myElo > 8250 && myElo - x < 8250 {
            x = myElo - 8250
        }
        return max(0, x)
    }

    /// Computes exact 2:0, 2:1, 1:2, 0:2 ELO estimates from lobby averages & player's own ELO.
    static func compute(
        ourElos: [Int],
        enemyElos: [Int],
        myElo: Int?,
        isFromLobby: Bool,
        setScore: String? = nil,
        actualDelta: Int? = nil
    ) -> RankedEloEstimate? {
        guard !ourElos.isEmpty, !enemyElos.isEmpty else { return nil }
        let wir = Double(ourElos.reduce(0, +)) / Double(ourElos.count)
        let sie = Double(enemyElos.reduce(0, +)) / Double(enemyElos.count)
        let d = sie - wir
        let ichE = Double(myElo ?? Int(wir.rounded()))
        let ichInt = Int(ichE.rounded())

        if ichE < 8250.0 {
            // Build 798: calibrated on 1,351 sets below Masters
            let x: [Double] = [1.0, d / 1000.0, (ichE - wir) / 1000.0, ichE / 1000.0 - 7.0]
            let winC: [Double]
            let lossC: [Double]
            if ichE >= 6000.0 {
                winC = [102.251, 50.219, -16.683, 0.383]
                lossC = [-100.855, 42.934, -10.651, -11.935]
            } else {
                winC = [107.158, 51.382, -38.502, 1.997]
                lossC = [-117.645, 45.793, -21.971, -20.573]
            }
            let gw = max(0.0, zip(winC, x).reduce(0.0) { $0 + $1.0 * $1.1 })
            let gv = max(0.0, -zip(lossC, x).reduce(0.0) { $0 + $1.0 * $1.1 })
            func verl(_ f: Double) -> Int {
                var val = Int((gv * f).rounded())
                if ichInt > 6000 && ichInt - val < 6000 {
                    val = ichInt - 6000
                }
                return max(0, val)
            }
            return RankedEloEstimate(
                e20: Int((gw * 1.05).rounded()),
                e21: Int((gw * 0.96).rounded()),
                e12: -verl(0.96),
                e02: -verl(1.05),
                ourAvgElo: Int(wir.rounded()),
                enemyAvgElo: Int(sie.rounded()),
                isFromLobby: isFromLobby,
                setScore: setScore,
                actualDelta: actualDelta
            )
        }

        // Build 753: Masters+ formula (~96% exact ±1)
        return RankedEloEstimate(
            e20: eloX(d, factor: 1.05, minBase: 50),
            e21: eloX(d, factor: 0.96, minBase: 50),
            e12: -eloLoss(-d, factor: 0.96, myElo: ichInt),
            e02: -eloLoss(-d, factor: 1.05, myElo: ichInt),
            ourAvgElo: Int(wir.rounded()),
            enemyAvgElo: Int(sie.rounded()),
            isFromLobby: isFromLobby,
            setScore: setScore,
            actualDelta: actualDelta
        )
    }
}

private struct StoredSetLobby: Codable {
    let savedAt: TimeInterval
    let ourElos: [Int]
    let enemyElos: [Int]
    let myElo: Int?
    let setScore: String?
    let finished: Bool
}

@MainActor
final class AccountEloService: ObservableObject {
    @Published private(set) var activeAccount: ConnectedAccount?
    @Published private(set) var savedAccounts: [ConnectedAccount] = []
    @Published private(set) var isConnecting: Bool = false
    @Published var connectionError: ConnectProblem?

    @Published private(set) var lobbyPlayers: [LobbyPlayerElo] = []
    @Published private(set) var eloEstimate: RankedEloEstimate?

    /// Elo prediction only once the real lobby players (and their Elo) are known, never the
    /// own-Elo-only guess before that.
    var lobbyEloEstimate: RankedEloEstimate? {
        guard let est = eloEstimate, est.isFromLobby else { return nil }
        return est
    }
    @Published private(set) var isPollingMatch: Bool = false
    @Published private(set) var matchStatusText: String?
    @Published private(set) var sessionStartElo: Int?
    @Published private(set) var sessionWins: Int = 0
    @Published private(set) var sessionLosses: Int = 0
    @Published private(set) var lastFinishedStand: String?
    @Published private(set) var lastFinishedEloDelta: Int?

    var sessionEloDelta: Int? {
        guard let start = sessionStartElo, let current = activeAccount?.rankedElo else { return nil }
        return current - start
    }

    func resetSessionStats() {
        sessionStartElo = activeAccount?.rankedElo
        sessionWins = 0
        sessionLosses = 0
        lastFinishedStand = nil
        lastFinishedEloDelta = nil
    }

    private let session: URLSession
    private var pollTask: Task<Void, Never>?
    private var draftStartedAtMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)
    /// Rank-tier midpoint ELO fallback (used immediately before Game 1 if Supercell's API omits `rankedElo`).
    private var fallbackRankElo: Int = 9000

    private static let playerEndpoint = "https://slesdrafts.com/.netlify/functions/bs-player"
    private static let draftEndpoint = "https://slesdrafts.com/.netlify/functions/bs-draft"
    private static let accountsKey = "slengine.connected.accounts.v1"
    private static let activeTagKey = "slengine.active.account.tag.v1"
    private static let setLobbyKey = "slengine.elo.setlobby.v1"

    init() {
        let cfg = URLSessionConfiguration.default
        cfg.timeoutIntervalForRequest = 12
        cfg.timeoutIntervalForResource = 18
        self.session = URLSession(configuration: cfg)
        loadPersistedState()
    }

    /// Maps `SlengineSettings.rankBlue` (0 = Any, 1..7 = Bronze..Pro) to its exact Brawl Stars Ranked ELO midpoint
    /// so instant pre-game ELO stakes (`2:0 / 2:1 / 1:2 / 0:2`) match the player's actual tier immediately!
    func syncFallbackRank(_ rankLevel: Int) {
        let mapped: Int
        switch rankLevel {
        case 7...: mapped = 11500  // Pro
        case 6: mapped = 9250      // Masters / Legendary+
        case 5: mapped = 7200      // Mythic
        case 4: mapped = 5200      // Diamond
        case 3: mapped = 3600      // Gold
        case 2: mapped = 2100      // Silver
        case 1: mapped = 900       // Bronze
        default: mapped = 9000     // 0 = Egal / Default Masters midpoint
        }
        fallbackRankElo = mapped
        recomputeEstimateFromStoredOrAccount()
    }

    /// Silently refreshes the connected account's live `rankedElo` on app launch.
    func refreshActiveAccountIfNeeded() async {
        await refreshActiveAccount()
    }

    /// New Power 11 brawlers and the new Elo. If it fails, the saved profile simply stays.
    @discardableResult
    func refreshActiveAccount() async -> Bool {
        guard let tag = activeAccount?.tag, !tag.isEmpty else { return false }
        await connect(rawTag: tag)
        let ok = connectionError == nil
        connectionError = nil
        return ok
    }

    func markDraftStarted() {
        draftStartedAtMs = Int64(Date().timeIntervalSince1970 * 1000)
        // New draft = new lobby: players and Elo of the previous set must not show up here
        clearLobby()
        recomputeEstimateFromStoredOrAccount()
    }

    private func clearLobby() {
        lobbyPlayers = []
        eloEstimate = nil
        lastFinishedStand = nil
        lastFinishedEloDelta = nil
        UserDefaults.standard.removeObject(forKey: Self.setLobbyKey)
    }

    func connect(rawTag: String) async {
        let cleaned = PlayerTag.clean(rawTag)
        guard PlayerTag.isValid(cleaned) else {
            connectionError = .badTag
            return
        }

        isConnecting = true
        connectionError = nil
        defer { isConnecting = false }

        guard let url = URL(string: "\(Self.playerEndpoint)?tag=\(cleaned)") else {
            connectionError = .badTag
            return
        }

        do {
            var req = URLRequest(url: url)
            req.cachePolicy = .reloadIgnoringLocalCacheData
            SlesdraftsApp.tag(&req)
            var fetched: (Data, URLResponse)?
            var lastErr: Error?
            for attempt in 0..<2 {
                do {
                    fetched = try await session.data(for: req)
                    break
                } catch {
                    lastErr = error
                    if attempt == 0 && !Task.isCancelled {
                        try? await Task.sleep(nanoseconds: 300_000_000)
                    }
                }
            }
            guard let (data, response) = fetched else {
                throw lastErr ?? URLError(.networkConnectionLost)
            }
            // Errors come with their own status (404, 429, 503) and say why in the body, so the body is read first.
            guard let http = response as? HTTPURLResponse,
                  let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
                connectionError = .failed
                return
            }

            if let err = json["error"] as? String {
                switch err {
                case "not-found", "bad-tag": connectionError = .notFound
                case "rate-limit": connectionError = .tooMany
                case "maintenance": connectionError = .maintenance
                default: connectionError = .failed
                }
                return
            }

            guard (200..<300).contains(http.statusCode) else {
                connectionError = .failed
                return
            }

            let name = (json["name"] as? String) ?? "#\(cleaned)"
            let trophies = (json["trophies"] as? Int) ?? 0
            let ranked = json["ranked"] as? [String: Any]
            let rankedElo = (ranked?["elo"] as? Int) ?? (ranked?["elo"] as? NSNumber)?.intValue
            let rankedRank = (ranked?["rank"] as? Int) ?? (ranked?["rank"] as? NSNumber)?.intValue

            var powers: [String: Int] = [:]
            var hcKeys: [String] = []
            var cups: [String: Int] = [:]
            var buffies: [String: Int] = [:]
            if let brawlers = json["brawlers"] as? [[String: Any]] {
                for b in brawlers {
                    if let bName = b["name"] as? String {
                        let key = BrawlerCatalog.canonicalKey(bName)
                        let pw = (b["power"] as? Int) ?? 0
                        powers[key] = pw
                        cups[key] = (b["trophies"] as? Int) ?? 0
                        if let own = b["buf"] as? Int { buffies[key] = own }
                        let hasHC = ((b["hyperCharges"] as? [[String: Any]])?.isEmpty == false)
                            || ((b["hypercharges"] as? [[String: Any]])?.isEmpty == false)
                            || ((b["hypercharge"] as? Bool) == true)
                            || ((b["hc"] as? Bool) == true)
                            || ((b["hyper"] as? Int) ?? 0) > 0
                        if hasHC {
                            hcKeys.append(key)
                        }
                    }
                }
            }

            let account = ConnectedAccount(
                tag: cleaned,
                name: name,
                trophies: trophies,
                rankedElo: rankedElo,
                rankedRank: rankedRank,
                brawlerPowers: powers,
                brawlerHypercharges: hcKeys.isEmpty ? nil : hcKeys,
                updatedAt: Date().timeIntervalSince1970,
                brawlerTrophies: cups,
                brawlerBuffies: buffies
            )

            if let previous = activeAccount, previous.tag != account.tag { clearLobby() }
            activeAccount = account
            if sessionStartElo == nil, let elo = account.rankedElo {
                sessionStartElo = elo
            }
            savedAccounts.removeAll { $0.tag == cleaned }
            savedAccounts.insert(account, at: 0)
            if savedAccounts.count > 8 {
                savedAccounts = Array(savedAccounts.prefix(8))
            }
            persistAccounts()
            recomputeEstimateFromStoredOrAccount()
        } catch {
            connectionError = .failed
        }
    }

    func switchAccount(to account: ConnectedAccount) {
        activeAccount = account
        persistAccounts()
        Task {
            await connect(rawTag: account.tag)
        }
    }

    func disconnectActiveAccount() {
        pollTask?.cancel()
        pollTask = nil
        isPollingMatch = false
        activeAccount = nil
        lobbyPlayers = []
        eloEstimate = nil
        matchStatusText = nil
        UserDefaults.standard.removeObject(forKey: Self.activeTagKey)
    }

    /// Starts automatic post-game polling via `/.netlify/functions/bs-draft` (just like `lvDrErgebnisPlanen`),
    /// so right after Game 1 of a Ranked Bo3 set you immediately see the exact 2:0 / 2:1 / 1:2 / 0:2 Lobby ELO stakes.
    func startPostMatchPolling(draft: DraftSnapshot, onUpdate: @escaping () -> Void) {
        guard let account = activeAccount else { return }
        pollTask?.cancel()
        isPollingMatch = true
        matchStatusText = "Suche Lobby-Elo im Battlelog …"

        // Clamp lookback window (12 min before draft start, never older than 20 min) so stale earlier sets never hijack current ELO!
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let lookbackMs = max(0, max(draftStartedAtMs - 12 * 60 * 1000, nowMs - 20 * 60 * 1000))
        let delaysSeconds: [UInt64] = [10, 15, 20, 20, 25, 25, 30, 30, 35, 35, 35, 35, 35, 35, 45, 45, 60, 60, 60, 60, 60, 60]
        pollTask = Task { [weak self] in
            defer {
                // A cancelled search must not mark its successor as stopped
                if !Task.isCancelled {
                    Task { @MainActor in
                        self?.isPollingMatch = false
                    }
                }
            }
            for delay in delaysSeconds {
                try? await Task.sleep(nanoseconds: delay * 1_000_000_000)
                guard !Task.isCancelled else { return }
                let finished = await self?.fetchMatchLobbyOnce(account: account, draft: draft, sinceMs: lookbackMs) ?? false
                onUpdate()
                if finished { return }
            }
        }
    }

    /// 1-Tap manual check right after a game ends.
    func checkMatchNow(draft: DraftSnapshot, onUpdate: @escaping () -> Void) {
        guard let account = activeAccount else { return }
        isPollingMatch = true
        matchStatusText = "Prüfe Battlelog & Lobby-Elo …"
        let startMs = max(0, Int64(Date().timeIntervalSince1970 * 1000) - 25 * 60 * 1000)

        Task { [weak self] in
            defer { self?.isPollingMatch = false }
            _ = await self?.fetchMatchLobbyOnce(account: account, draft: draft, sinceMs: startMs)
            onUpdate()
        }
    }

    func stopPolling() {
        pollTask?.cancel()
        pollTask = nil
        isPollingMatch = false
    }

    private func fetchMatchLobbyOnce(
        account: ConnectedAccount,
        draft: DraftSnapshot,
        sinceMs: Int64
    ) async -> Bool {
        // Attempt 1: strict match (map + blue picks + red picks); Attempt 2: map-only fallback in case 1 pick differed
        let strictOK = await queryDraftEndpoint(account: account, draft: draft, sinceMs: sinceMs, includePicks: true)
        if strictOK.foundLobby || strictOK.finished {
            return strictOK.finished
        }
        let relaxed = await queryDraftEndpoint(account: account, draft: draft, sinceMs: sinceMs, includePicks: false)
        return relaxed.finished
    }

    private func queryDraftEndpoint(
        account: ConnectedAccount,
        draft: DraftSnapshot,
        sinceMs: Int64,
        includePicks: Bool
    ) async -> (foundLobby: Bool, finished: Bool) {
        var comps = URLComponents(string: Self.draftEndpoint)
        var items: [URLQueryItem] = [
            URLQueryItem(name: "tag", value: account.tag),
            URLQueryItem(name: "ab", value: "\(sinceMs)"),
            URLQueryItem(name: "ma", value: draft.mapKey),
            URLQueryItem(name: "elo", value: "immer"),
            URLQueryItem(name: "profile", value: "1")
        ]
        if includePicks {
            if !draft.bluePicks.isEmpty {
                items.append(URLQueryItem(name: "br", value: draft.bluePicks.joined(separator: ",")))
            }
            if !draft.redPicks.isEmpty {
                items.append(URLQueryItem(name: "geg", value: draft.redPicks.joined(separator: ",")))
            }
        }
        comps?.queryItems = items
        guard let url = comps?.url else { return (false, false) }

        do {
            var req = URLRequest(url: url)
            req.cachePolicy = .reloadIgnoringLocalCacheData
            SlesdraftsApp.tag(&req)
            var fetched: (Data, URLResponse)?
            var lastErr: Error?
            for attempt in 0..<2 {
                do {
                    fetched = try await session.data(for: req)
                    break
                } catch {
                    lastErr = error
                    if attempt == 0 && !Task.isCancelled {
                        try? await Task.sleep(nanoseconds: 300_000_000)
                    }
                }
            }
            guard let (data, response) = fetched else {
                throw lastErr ?? URLError(.networkConnectionLost)
            }
            guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode),
                  let json = try JSONSerialization.jsonObject(with: data) as? [String: Any] else {
                return (false, false)
            }

            let stand = json["stand"] as? String
            let finished = (json["fertig"] as? Bool) ?? false
            let newMyElo = (json["elo"] as? Int) ?? (json["elo"] as? NSNumber)?.intValue

            var parsedPlayers: [LobbyPlayerElo] = []
            var ourElos: [Int] = []
            var enemyElos: [Int] = []
            var myLobbyElo: Int? = newMyElo ?? account.rankedElo

            if let arr = json["spieler"] as? [[String: Any]] {
                for p in arr {
                    let pTag = (p["tag"] as? String) ?? ""
                    let pName = (p["name"] as? String) ?? pTag
                    let bKey = BrawlerCatalog.canonicalKey((p["b"] as? String) ?? "")
                    let isOurs = (p["wir"] as? Bool) ?? false
                    let isMe = (p["ich"] as? Bool) ?? false
                    let eloVal = (p["elo"] as? Int) ?? (p["elo"] as? NSNumber)?.intValue

                    parsedPlayers.append(
                        LobbyPlayerElo(
                            tag: pTag,
                            name: pName,
                            brawlerKey: bKey,
                            isOurs: isOurs,
                            isMe: isMe,
                            eloBefore: eloVal,
                            eloAfter: finished ? eloVal : nil
                        )
                    )
                    if let e = eloVal, e > 0 {
                        if isOurs { ourElos.append(e) } else { enemyElos.append(e) }
                        if isMe { myLobbyElo = e }
                    }
                }
            }

            if !parsedPlayers.isEmpty {
                lobbyPlayers = parsedPlayers
            }

            if let freshElo = newMyElo, freshElo > 0 {
                if activeAccount?.rankedElo == nil {
                    activeAccount?.rankedElo = freshElo
                    if sessionStartElo == nil { sessionStartElo = freshElo }
                    persistAccounts()
                }
            }

            var actualDelta: Int? = nil
            if finished, let after = newMyElo, let before = account.rankedElo, after != before {
                actualDelta = after - before
                activeAccount?.rankedElo = after
                persistAccounts()
            }
            if finished {
                lastFinishedStand = stand
                lastFinishedEloDelta = actualDelta
                if let s = stand {
                    if s.hasPrefix("2:") {
                        sessionWins += 1
                    } else if s.hasSuffix(":2") {
                        sessionLosses += 1
                    }
                }
            }

            if ourElos.count >= 1 && enemyElos.count >= 1 {
                let est = RankedEloEstimate.compute(
                    ourElos: ourElos,
                    enemyElos: enemyElos,
                    myElo: myLobbyElo,
                    isFromLobby: true,
                    setScore: stand,
                    actualDelta: actualDelta
                )
                if est != nil { eloEstimate = est }
                saveSetLobby(
                    StoredSetLobby(
                        savedAt: Date().timeIntervalSince1970,
                        ourElos: ourElos,
                        enemyElos: enemyElos,
                        myElo: myLobbyElo,
                        setScore: stand,
                        finished: finished
                    )
                )
                if let stand {
                    matchStatusText = finished
                        ? "Satz beendet (\(stand))" + (actualDelta.map { " · \(RankedEloEstimate.formatDelta($0)) Elo" } ?? "")
                        : "Lobby-Elo live · Stand \(stand)"
                } else {
                    matchStatusText = "Lobby-Elo (Ø \(est?.ourAvgElo ?? 0) vs \(est?.enemyAvgElo ?? 0))"
                }
                return (true, finished)
            } else if let stand, stand != "0:0" {
                matchStatusText = "Stand \(stand) erkannt · lade Lobby-Elos …"
                recomputeEstimateFromStoredOrAccount()
                return (false, finished)
            }

            return (false, false)
        } catch {
            return (false, false)
        }
    }

    private func recomputeEstimateFromStoredOrAccount() {
        // Known lobby Elo stays until the next draft. Falling back to the own-Elo guess here (set finished, account
        // refreshed, rank setting changed) made the prediction disappear from the overlay.
        if lobbyEloEstimate != nil { return }

        // 1) Active Bo3 set lobby (< 45 min & unfinished)
        if let data = UserDefaults.standard.data(forKey: Self.setLobbyKey),
           let stored = try? JSONDecoder().decode(StoredSetLobby.self, from: data),
           !stored.finished,
           Date().timeIntervalSince1970 - stored.savedAt < 45 * 60 {
            eloEstimate = RankedEloEstimate.compute(
                ourElos: stored.ourElos,
                enemyElos: stored.enemyElos,
                myElo: stored.myElo ?? activeAccount?.rankedElo ?? fallbackRankElo,
                isFromLobby: true,
                setScore: stored.setScore
            )
            return
        }

        // 2) Instant pre-game estimate from connected player's live Ranked ELO (or selected Rank tier midpoint
        //    if Brawl Stars API omits `rankedElo`) so 2:0 / 2:1 / 1:2 / 0:2 stakes show IMMEDIATELY during draft!
        if activeAccount != nil {
            let baseElo = (activeAccount?.rankedElo ?? 0) > 0 ? activeAccount!.rankedElo! : fallbackRankElo
            eloEstimate = RankedEloEstimate.compute(
                ourElos: [baseElo],
                enemyElos: [baseElo],
                myElo: baseElo,
                isFromLobby: false
            )
        } else {
            eloEstimate = nil
        }
    }

    private func saveSetLobby(_ lobby: StoredSetLobby) {
        if let data = try? JSONEncoder().encode(lobby) {
            UserDefaults.standard.set(data, forKey: Self.setLobbyKey)
        }
    }

    private func persistAccounts() {
        if let data = try? JSONEncoder().encode(savedAccounts) {
            UserDefaults.standard.set(data, forKey: Self.accountsKey)
        }
        if let tag = activeAccount?.tag {
            UserDefaults.standard.set(tag, forKey: Self.activeTagKey)
        }
    }

    private func loadPersistedState() {
        if let data = UserDefaults.standard.data(forKey: Self.accountsKey),
           let decoded = try? JSONDecoder().decode([ConnectedAccount].self, from: data) {
            savedAccounts = decoded
        }
        if let tag = UserDefaults.standard.string(forKey: Self.activeTagKey),
           let found = savedAccounts.first(where: { $0.tag == tag }) {
            activeAccount = found
        }
        recomputeEstimateFromStoredOrAccount()
    }
}

#if targetEnvironment(simulator)
extension AccountEloService {
    /// Only for the pictures in `DemoShots`.
    func setDemo(account: ConnectedAccount?, estimate: RankedEloEstimate?) {
        activeAccount = account
        eloEstimate = estimate
    }
}
#endif
