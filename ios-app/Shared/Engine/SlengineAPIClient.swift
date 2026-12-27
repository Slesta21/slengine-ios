import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking // Linux, for the tests
#endif

enum SlengineAPIError: LocalizedError {
    case invalidURL
    case httpError(Int)
    case decodingFailed
    case serverError(String)
    case paused

    var errorDescription: String? {
        switch self {
        case .paused:
            return SlesdraftsApp.pausedText(english: false)
        case .invalidURL:
            return "Ungültige Slengine-URL."
        case .httpError(let code):
            return "Server-Antwort HTTP \(code)."
        case .decodingFailed:
            return "Antwort der Slengine konnte nicht gelesen werden."
        case .serverError(let msg):
            return "Slengine-Fehler: \(msg)"
        }
    }
}

/// Client for the official Slesdrafts Slengine backend (`/.netlify/functions/bs-slengine`)
/// and pre-computed robust ban plans (`/assets/ban-plaene.json`).
/// Fetches: `pA`, `zuege`, `sicher`, `matchups`, `gruende`, `anteile`, `lastPickGefahr`, `lvKonter`.
final class SlengineAPIClient {
    static let shared = SlengineAPIClient()

    private static let engineEndpoint = URL(string: "https://slesdrafts.com/.netlify/functions/bs-slengine")!
    private static let skeletonURL = URL(string: "https://slesdrafts.com/.netlify/functions/bs-slengine?skelett=1")!
    private static let banPlansURL = URL(string: "https://slesdrafts.com/assets/ban-plaene.json")!
    /// Fresher weekly ban plans from the server (same source as the website); static file is the fallback.
    private static let serverBanPlansURL = URL(string: "https://slesdrafts.com/.netlify/functions/bs-live-muster?banplan=1")!
    private struct ServerBanPlans: Decodable { let plan: BanPlansFile? }

    private let session: URLSession
    private let lock = NSLock()
    private var cachedBanPlans: [String: BanPlanMapEntry] = [:]
    private var banPlansLoadedAt: Date?
    private var evalCache: [String: (evaluation: SlengineEvaluation, storedAt: TimeInterval)] = [:]
    private var evalCacheOrder: [String] = []
    /// Answers that were asked for early and are still on their way, by the same key as the cache.
    private var onTheWay: [String: Task<SlengineEvaluation, Error>] = [:]
    private static let maxEvalCacheEntries = 32
    private static let evalCacheTTL: TimeInterval = 300

    private init() {
        let config = URLSessionConfiguration.default
        // A server that just woke up needs a few seconds. Hanging up early made it start over each time (users saw
        // "Calculating" until their pick timer was over), so give it time to answer once.
        config.timeoutIntervalForRequest = 10
        config.timeoutIntervalForResource = 12
        config.httpMaximumConnectionsPerHost = 4
        config.httpShouldUsePipelining = true
        #if !os(Linux)
        config.waitsForConnectivity = false
        #endif
        config.urlCache = nil
        config.requestCachePolicy = .reloadIgnoringLocalCacheData
        self.session = URLSession(configuration: config)
    }

    // MARK: - Skeleton (Map Catalog Refresh)

    func refreshMapCatalog() async {
        do {
            guard !SlesdraftsApp.isPaused else { return }
            let (data, response) = try await session.data(for: SlesdraftsApp.request(Self.skeletonURL))
            SlesdraftsApp.checkPaused(response: response, data: data)
            guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode) else { return }
            let decoded = try JSONDecoder().decode(SkeletonResponse.self, from: data)
            guard decoded.ok == true, let rawMaps = decoded.ranked?.maps else { return }
            let mapped = rawMaps.map { m in
                DraftMapInfo(
                    key: m.k,
                    name: MapCatalog.prettifyName(key: m.k, rawName: m.name ?? m.k),
                    modeKey: m.mo ?? "",
                    gamesCount: m.n ?? 0
                )
            }
            MapCatalog.shared.update(with: mapped)
        } catch {
            // Keep default or previously fetched maps
        }
    }

    // MARK: - Ban Plans

    private func isBanPlansFresh() -> Bool {
        lock.lock()
        defer { lock.unlock() }
        return banPlansLoadedAt.map { Date().timeIntervalSince($0) < 3600 } ?? false
    }

    private func storeBanPlans(_ plans: [String: BanPlanMapEntry]) {
        lock.lock()
        cachedBanPlans = plans
        banPlansLoadedAt = Date()
        lock.unlock()
    }

    func loadBanPlansIfNeeded() async {
        if isBanPlansFresh() { return }

        // As on the website: the plan on the server and the one of the last build, the newer one counts.
        async let onServer = fetchBanPlans(URLRequest(url: Self.serverBanPlansURL))
        async let inBuild = fetchBanPlans(SlesdraftsApp.request(Self.banPlansURL))
        let files = await [onServer, inBuild].compactMap { $0 }.filter { !$0.p.isEmpty }
        if let newest = files.max(by: { ($0.erstellt ?? "") < ($1.erstellt ?? "") }) { storeBanPlans(newest.p) }
    }

    /// The server wraps the file in "plan".
    private func fetchBanPlans(_ request: URLRequest) async -> BanPlansFile? {
        guard let (data, response) = try? await session.data(for: request),
              let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode) else { return nil }
        return (try? JSONDecoder().decode(ServerBanPlans.self, from: data))?.plan ?? (try? JSONDecoder().decode(BanPlansFile.self, from: data))
    }

    private func banRecommendations(for draft: DraftSnapshot, english: Bool, excluded: Set<String>) -> [BanRecommendation] {
        lock.lock()
        let entry = cachedBanPlans[draft.mapKey]
        lock.unlock()
        guard let entry else { return [] }

        let sidePlan = (draft.firstPick == .blue) ? entry.a : entry.b
        guard let sidePlan else { return [] }

        var results: [BanRecommendation] = []
        let combined = sidePlan.plan + (sidePlan.einz ?? [])
        var seen = excluded

        for item in combined {
            let key = BrawlerCatalog.canonicalKey(item.k)
            guard !key.isEmpty, seen.insert(key).inserted else { continue }
            let ppVal = item.roh * 100.0
            let ratePct = Int((item.pg * 100.0).rounded())
            let reason = english
                ? String(format: "+%.1f pts · Enemy bans %d%%", ppVal, ratePct)
                : String(format: "+%.1f Pkt · Gegner bannt %d%%", ppVal, ratePct)
            results.append(
                BanRecommendation(
                    key: key,
                    displayName: BrawlerCatalog.displayName(for: key),
                    score: item.roh,
                    reason: reason
                )
            )
            if results.count >= 5 { break }
        }
        return results
    }

    private func counterMatchups(for draft: DraftSnapshot, settings: SlengineSettings) async -> [String: Any]? {
        guard draft.phase == .ban, draft.totalPicks == 0, draft.bans.count < 6,
              let planned = settings.plannedPick, !draft.bans.contains(planned) else { return nil }
        var trial = draft
        trial.bluePicks = [planned]
        let response = try? await fetchEngine(draft: trial, settings: settings, side: "a", limit: 1, full: true, optional: true)
        return response?["matchups"] as? [String: Any]
    }

    private func counterBan(_ matchups: [String: Any]?, planned: String?, excluded: Set<String>, english: Bool) -> BanRecommendation? {
        guard let planned, let matchups, let own = matchups["wir"] as? [String], own == [planned],
              let rows = matchups["schlecht"] as? [[[Any]]], let row = rows.first else { return nil }
        let scale = Self.number(matchups["tau"]) ?? 1
        for entry in row {
            guard entry.count >= 2, let raw = entry[0] as? String, let counter = BrawlerCatalog.info(for: raw),
                  !excluded.contains(counter.key), let value = Self.number(entry[1]), value < 0, scale > 0 else { continue }
            let name = BrawlerCatalog.displayName(for: planned)
            let reason = english ? L("\(counter.displayName) counters \(name)") : "\(counter.displayName) kontert \(name)"
            return BanRecommendation(key: counter.key, displayName: counter.displayName, score: -value * scale / 4, reason: reason)
        }
        return nil
    }

    // MARK: - Main Draft Evaluation (`GET /.netlify/functions/bs-slengine`)

    func evaluate(
        draft: DraftSnapshot,
        settings: SlengineSettings = SlengineSettings(),
        p11Keys: Set<String> = [],
        favoriteKeys: Set<String> = []
    ) async throws -> SlengineEvaluation {
        let pool = PickPool.applies(to: draft) ? PickPool.of(settings, p11Keys: p11Keys, favoriteKeys: favoriteKeys) : nil
        let cacheKey = evalCacheKey(draft: draft, settings: settings, pool: pool)
        if let cached = lookupEvalCache(key: cacheKey) {
            return cached
        }
        if let task = early(cacheKey) { return try await task.value }
        return try await ask(draft: draft, settings: settings, p11Keys: p11Keys, favoriteKeys: favoriteKeys, pool: pool, cacheKey: cacheKey)
    }

    /// Asks for what `evaluate` will want for this draft in a moment. Only for the pick phase.
    func prepare(draft: DraftSnapshot, settings: SlengineSettings, p11Keys: Set<String>, favoriteKeys: Set<String>) {
        guard draft.phase != .ban, !SlesdraftsApp.isPaused else { return }
        let pool = PickPool.applies(to: draft) ? PickPool.of(settings, p11Keys: p11Keys, favoriteKeys: favoriteKeys) : nil
        let cacheKey = evalCacheKey(draft: draft, settings: settings, pool: pool)
        guard lookupEvalCache(key: cacheKey) == nil else { return }
        lock.lock()
        defer { lock.unlock() }
        guard onTheWay[cacheKey] == nil else { return }
        onTheWay[cacheKey] = Task { [self] in
            defer { arrived(cacheKey) }
            return try await ask(draft: draft, settings: settings, p11Keys: p11Keys, favoriteKeys: favoriteKeys, pool: pool, cacheKey: cacheKey)
        }
    }

    private func early(_ key: String) -> Task<SlengineEvaluation, Error>? {
        lock.lock()
        defer { lock.unlock() }
        return onTheWay[key]
    }

    private func arrived(_ key: String) {
        lock.lock()
        defer { lock.unlock() }
        onTheWay[key] = nil
    }

    private func ask(
        draft: DraftSnapshot, settings: SlengineSettings, p11Keys: Set<String>, favoriteKeys: Set<String>,
        pool: PickPool?, cacheKey: String
    ) async throws -> SlengineEvaluation {
        let start = Date()
        async let matchup = counterMatchups(for: draft, settings: settings)

        if draft.phase == .ban {
            await loadBanPlansIfNeeded()
        }

        let activeTeam = draft.currentTurnTeam
        let activeSide: String = (activeTeam == .red) ? "b" : "a"
        // POST is reserved for slesdrafts.com (origin check since Build 745), so the apps use the open GET API.
        let json = try await fetchEngine(draft: draft, settings: settings, side: activeSide, limit: 40, full: true, alsoRate: pool?.askFor ?? [])
        let evaluation = await parse(
            json: json, draft: draft, settings: settings, p11Keys: p11Keys, favoriteKeys: favoriteKeys,
            counterMatchups: matchup,
            latencyMs: Int((Date().timeIntervalSince(start) * 1000.0).rounded())
        )
        // Without the ban plans (no connection for a moment) the answer is not kept: the next look asks again.
        if draft.phase != .ban || !evaluation.banRecommendations.isEmpty { storeEvalCache(key: cacheKey, evaluation: evaluation) }
        return evaluation
    }

    /// Turns one server answer into an evaluation, without any network access.
    func parse(
        json: [String: Any],
        draft: DraftSnapshot,
        settings: SlengineSettings = SlengineSettings(),
        p11Keys: Set<String> = [],
        favoriteKeys: Set<String> = [],
        counterMatchups: [String: Any]? = nil,
        latencyMs: Int = 0
    ) -> SlengineEvaluation {
        let activeTeam = draft.currentTurnTeam
        let activeSide: String = (activeTeam == .red) ? "b" : "a"
        let blueWinChance = Self.number(json["chance"]) ?? 0.5
        let confidence = extractConfidence(json["sicher"].map { ["v": $0] })
        let zuegeEntry: [String: Any]? = draft.totalPicks < 6 ? ["v": json["vorschlaege"] ?? [Any]()] : nil
        let matchupsEntry: [String: Any]? = (!draft.bluePicks.isEmpty && !draft.redPicks.isEmpty)
            ? json["matchups"].map { ["v": $0] }
            : nil
        do {

            var picks: [PickRecommendation] = []
            var p11LostPoints: Double?
            var p11SkippedBest: String?
            let pool = PickPool.applies(to: draft) ? PickPool.of(settings, p11Keys: p11Keys, favoriteKeys: favoriteKeys) : nil
            var poolMissed = false
            if let zEntry = zuegeEntry {
                let usedKeys = Set((draft.bluePicks + draft.redPicks + draft.bans).map { BrawlerCatalog.canonicalKey($0) })
                let extracted = extractRecommendations(
                    from: zEntry,
                    limit: 100,
                    activeSide: activeSide,
                    isDoublePick: draft.isDoublePickTurn,
                    usedKeys: usedKeys
                )
                let fullMetaExtracted = extracted.recs
                var allExtracted = fullMetaExtracted

                if let pool {
                    let own = fullMetaExtracted.filter { pool.keys.contains(BrawlerCatalog.canonicalKey($0.key)) }
                    if let first = own.first {
                        allExtracted = own
                        if let best = fullMetaExtracted.first, best.key != first.key {
                            let diff = max(0.0, (best.shownChance - first.shownChance) * 100.0)
                            if diff >= 0.3 {
                                p11LostPoints = diff
                                p11SkippedBest = best.displayName
                            }
                        }
                    } else {
                        // Nothing in the window would leave the player alone while the timer runs: best of all, clearly marked.
                        poolMissed = !fullMetaExtracted.isEmpty
                    }
                }

                // Official `lvPaare` Duo-Pick deduplication & partner pairing for Picks 2+3 and Picks 4+5!
                // When YOUR slot is one half of a Duo Pick, your pick (`k`) stays strictly in your P11/Favorites pool
                // while your teammate's partner (`partnerKey`) can come from the full meta pool!
                if draft.isDoublePickTurn, let turnTeam = activeTeam {
                    let teamPicks = (turnTeam == .blue) ? draft.bluePicks : draft.redPicks
                    let isFPTeam = (turnTeam == draft.firstPick)
                    let partnerPool = (pool != nil && draft.myBlueSlot != nil)
                        ? fullMetaExtracted
                        : allExtracted
                    allExtracted = Self.buildDuoPairs(
                        from: allExtracted,
                        partnerCandidates: partnerPool,
                        teamPicks: teamPicks,
                        isFirstPickTeam: isFPTeam,
                        usedKeys: usedKeys
                    )
                }
                if draft.phase == .pick, activeTeam == .blue {
                    allExtracted = Self.rankLivePicks(
                        allExtracted, pool: fullMetaExtracted, used: usedKeys,
                        draft: draft, factors: settings.factors
                    )
                }
                picks = Array(allExtracted.prefix(24))
            }

            let matchups: MatchupSummary?
            if let mEntry = matchupsEntry {
                matchups = extractMatchups(from: mEntry)
            } else {
                matchups = nil
            }

            let topAdvantage: AdvantageBreakdown? = nil

            var banRecs: [BanRecommendation] = []
            if draft.phase == .ban {
                var excluded = draft.protectedBans(opener: picks.first?.key, planned: settings.plannedPick)
                if let counter = counterBan(counterMatchups, planned: settings.plannedPick, excluded: excluded, english: settings.english) {
                    banRecs.append(counter)
                    excluded.insert(counter.key)
                }
                banRecs += banRecommendations(for: draft, english: settings.english, excluded: excluded).prefix(5 - banRecs.count)
            }

            return SlengineEvaluation(
                mapKey: draft.mapKey,
                mapName: draft.mapName,
                modeKey: draft.modeKey,
                blueWinChance: blueWinChance,
                activeTeam: activeTeam,
                isBanPhase: draft.phase == .ban,
                isDoublePick: draft.isDoublePickTurn,
                dataConfidence: confidence,
                recommendations: picks,
                banRecommendations: banRecs,
                topAdvantage: topAdvantage,
                matchups: matchups,
                latencyMs: latencyMs,
                p11LostWinPoints: p11LostPoints,
                p11SkippedBestName: p11SkippedBest,
                pool: pool,
                poolMissed: poolMissed
            )
        }
    }

    private func evalCacheKey(
        draft: DraftSnapshot,
        settings: SlengineSettings,
        pool: PickPool?
    ) -> String {
        let fak = "\(settings.factors.map ? 1 : 0)\(settings.factors.con ? 1 : 0)\(settings.factors.syn ? 1 : 0)\(settings.factors.pick ? 1 : 0)\(settings.factors.ban ? 1 : 0)\(settings.factors.risk ? 1 : 0)"
        // The list itself is part of the key: with its size alone, a newly upgraded brawler kept the old answer.
        let poolSig = pool.map { "\($0.tag):\($0.keys.sorted().joined(separator: ","))" } ?? "-"
        let planned = draft.phase == .ban ? settings.plannedPick ?? "" : ""
        return "\(draft.changeSignature)|\(draft.myBlueSlot ?? -1)|\(settings.model.rawValue)|\(settings.style.rawValue)|\(fak)|\(settings.rankBlue):\(settings.rankRed)|\(settings.language)|\(poolSig)|\(planned)"
    }

    private func lookupEvalCache(key: String) -> SlengineEvaluation? {
        let now = Date().timeIntervalSince1970
        lock.lock()
        defer { lock.unlock() }
        guard let entry = evalCache[key] else { return nil }
        if now - entry.storedAt > Self.evalCacheTTL {
            evalCache.removeValue(forKey: key)
            evalCacheOrder.removeAll { $0 == key }
            return nil
        }
        return entry.evaluation
    }

    private func storeEvalCache(key: String, evaluation: SlengineEvaluation) {
        let now = Date().timeIntervalSince1970
        lock.lock()
        defer { lock.unlock() }
        evalCache[key] = (evaluation, now)
        evalCacheOrder.removeAll { $0 == key }
        evalCacheOrder.append(key)
        while evalCacheOrder.count > Self.maxEvalCacheEntries {
            let oldest = evalCacheOrder.removeFirst()
            evalCache.removeValue(forKey: oldest)
        }
    }

    /// Evaluates a single pick that just happened against the pre-pick state to compute its exact
    /// Chess grade (`PickHistoryEntry`: `brill`, `best`, `gut`, `ok`, `ung`, `fehl`, `patz`).
    func gradePick(
        pickedKey: String,
        team: TeamColor,
        beforeDraft: DraftSnapshot,
        afterDraft: DraftSnapshot,
        settings: SlengineSettings = SlengineSettings(),
        comfortKeys: Set<String> = []
    ) async -> PickHistoryEntry? {
        let side = (team == .blue) ? "a" : "b"
        do {
            async let beforeJSON = fetchEngine(draft: beforeDraft, settings: settings, side: side, limit: 40, full: false)
            async let afterJSON = fetchEngine(draft: afterDraft, settings: settings, side: side, limit: 1, full: false)
            let before = try await beforeJSON
            let after = try await afterJSON

            let pBeforeBlue = Self.number(before["chance"]) ?? 0.5
            let pAfterBlue = Self.number(after["chance"]) ?? pBeforeBlue
            let pBeforeTeam = (team == .blue) ? pBeforeBlue : (1.0 - pBeforeBlue)
            let pAfterTeam = (team == .blue) ? pAfterBlue : (1.0 - pAfterBlue)

            let canonicalPicked = BrawlerCatalog.canonicalKey(pickedKey)
            let arr = (before["vorschlaege"] as? [[String: Any]]) ?? []

            var bestKey: String?
            var bestWert = 0.5
            var secondWert = 0.5
            var pickedWert: Double?
            var pickedRank = 0

            for (idx, item) in arr.enumerated() {
                guard let kRaw = item["k"] as? String else { continue }
                let k = BrawlerCatalog.canonicalKey(kRaw)
                let w = (item["wert"] as? Double) ?? (item["sieg"] as? Double) ?? 0.5
                if idx == 0 {
                    bestKey = k
                    bestWert = w
                } else if idx == 1 {
                    secondWert = w
                }
                if k == canonicalPicked {
                    pickedWert = w
                    pickedRank = idx + 1
                }
            }

            // Not among the suggestions = at least as far behind as the last one (it used to count as "best")
            let lastWert = arr.last.flatMap { Self.number($0["wert"]) ?? Self.number($0["sieg"]) } ?? bestWert
            let loss = max(0.0, bestWert - (pickedWert ?? lastWert))
            let gap = max(0.0, bestWert - secondWert)
            let isComfort = (team == .blue) && comfortKeys.contains(canonicalPicked)
            let grade = PickGrade.classify(loss: loss, rank: pickedRank, gap: gap, isComfort: isComfort)

            return PickHistoryEntry(
                brawlerKey: canonicalPicked,
                team: team,
                rank: pickedRank,
                loss: loss,
                gap: gap,
                deltaFromBefore: pAfterTeam - pBeforeTeam,
                blueChanceAfter: pAfterBlue,
                bestAlternativeKey: bestKey,
                grade: grade
            )
        } catch {
            return nil
        }
    }

    /// `GET /.netlify/functions/bs-slengine` (Build 816): open to the apps, unlike POST, which only accepts
    /// requests from slesdrafts.com. Limit 3000 requests per IP and day, answers are cached for 10 minutes.
    private func fetchEngine(
        draft: DraftSnapshot,
        settings: SlengineSettings,
        side: String,
        limit: Int,
        full: Bool,
        alsoRate: [String] = [],
        optional: Bool = false
    ) async throws -> [String: Any] {
        guard var components = URLComponents(url: Self.engineEndpoint, resolvingAgainstBaseURL: false) else {
            throw SlengineAPIError.invalidURL
        }
        let f = settings.factors
        let fak = [f.map, f.con, f.syn, f.pick, f.ban, f.risk].map { $0 ? "1" : "0" }.joined()
        var items: [URLQueryItem] = [
            URLQueryItem(name: "map", value: draft.mapKey),
            URLQueryItem(name: "erst", value: draft.firstPick == .blue ? "a" : "b"),
            URLQueryItem(name: "seite", value: side),
            URLQueryItem(name: "n", value: String(max(1, min(40, limit)))),
            URLQueryItem(name: "modell", value: settings.model.rawValue),
            URLQueryItem(name: "stil", value: settings.style.rawValue),
            URLQueryItem(name: "fak", value: fak),
            URLQueryItem(name: "lang", value: settings.english ? "en" : "de")
        ]
        if settings.rankBlue > 0 { items.append(URLQueryItem(name: "ra", value: String(settings.rankBlue))) }
        if settings.rankRed > 0 { items.append(URLQueryItem(name: "rb", value: String(settings.rankRed))) }
        if full { items.append(URLQueryItem(name: "voll", value: "1")) }
        if !alsoRate.isEmpty { items.append(URLQueryItem(name: "auch", value: alsoRate.joined(separator: ","))) }
        if !draft.bluePicks.isEmpty { items.append(URLQueryItem(name: "a", value: draft.bluePicks.joined(separator: ","))) }
        if !draft.redPicks.isEmpty { items.append(URLQueryItem(name: "b", value: draft.redPicks.joined(separator: ","))) }
        if !draft.bans.isEmpty { items.append(URLQueryItem(name: "bans", value: draft.bans.joined(separator: ","))) }
        components.queryItems = items
        guard let url = components.url else { throw SlengineAPIError.invalidURL }

        // 1 automatic retry on a transient Wi-Fi / server hiccup so live drafts never drop recommendations
        if SlesdraftsApp.isPaused { throw SlengineAPIError.paused }
        var lastError: Error = SlengineAPIError.decodingFailed
        var request = SlesdraftsApp.request(url)
        if optional { request.timeoutInterval = 1.2 }
        for attempt in 0..<(optional ? 1 : 2) {
            do {
                try Task.checkCancellation()
                let (data, response) = try await session.data(for: request)
                if SlesdraftsApp.checkPaused(response: response, data: data) { throw SlengineAPIError.paused }
                guard let http = response as? HTTPURLResponse else { throw SlengineAPIError.decodingFailed }
                guard (200..<300).contains(http.statusCode) else { throw SlengineAPIError.httpError(http.statusCode) }
                guard let json = try JSONSerialization.jsonObject(with: data) as? [String: Any] else {
                    throw SlengineAPIError.decodingFailed
                }
                guard (json["ok"] as? Bool) == true else {
                    throw SlengineAPIError.serverError((json["fehler"] as? String) ?? (json["error"] as? String) ?? "unbekannt")
                }
                return json
            } catch SlengineAPIError.paused {
                throw SlengineAPIError.paused
            } catch SlengineAPIError.httpError(let code) where code == 429 || code == 403 {
                throw SlengineAPIError.httpError(code)
            } catch {
                lastError = error
                // Ten seconds without an answer are long enough: say so and ask again later.
                if (error as? URLError)?.code == .timedOut { break }
                if !optional && attempt == 0 { try await Task.sleep(nanoseconds: 300_000_000) }
            }
        }
        throw lastError
    }

    private static func number(_ value: Any?) -> Double? {
        if let d = value as? Double { return d }
        return (value as? NSNumber)?.doubleValue
    }

    private static func rankLivePicks(
        _ picks: [PickRecommendation], pool: [PickRecommendation], used: Set<String>,
        draft: DraftSnapshot, factors: SlengineFactors
    ) -> [PickRecommendation] {
        let checkRisk = factors.risk && draft.firstPick == .blue && draft.redPicks.count < 3
        let longRange = draft.modeKey == "BOUNTY" || draft.modeKey == "KNOCKOUT"
        let standard = ["GEMGRAB", "BRAWLBALL", "HOTZONE"].contains(draft.modeKey)
        let allies = Set(draft.bluePicks.compactMap { BrawlerCatalog.info(for: $0)?.role })
        let facingBrock = draft.redPicks.contains { BrawlerCatalog.canonicalKey($0) == "BROCK" }

        // Season 57 tie-breakers. Only reward coverage the team is still missing.
        func improvesDraft(_ pick: PickRecommendation) -> Bool {
            let keys = [pick.key, pick.partnerKey].compactMap { $0 }
            if longRange {
                if factors.con && facingBrock && keys.contains("MINA") { return true }
                return factors.syn && allies.contains(.sniper) && !allies.contains(.antiTank)
                    && (keys.contains("RT") || keys.contains("GALE"))
            }
            guard standard else { return false }
            let roles = keys.compactMap { BrawlerCatalog.info(for: $0)?.role }
            if allies.contains(.antiTank) && roles.contains(.antiTank) { return false }
            if factors.map && draft.modeKey == "HOTZONE" && keys.contains("GRIFF") { return true }
            let required: Set<BrawlerRole> = [.control, .antiTank]
            let missing = required.subtracting(allies)
            return factors.syn && !missing.isEmpty && missing.isSubset(of: roles)
        }

        // Score the completed pair. A partner can take the counter off the board.
        func penalty(_ pick: PickRecommendation) -> Double {
            guard checkRisk else { return 0 }
            func open(_ key: String) -> Bool {
                !key.isEmpty && !used.contains(key) && key != pick.key && key != pick.partnerKey
            }
            // The API can omit gefahr even with Edgar available against Vince.
            var cost = (pick.key == "VINCE" || pick.partnerKey == "VINCE") && open("EDGAR") ? 0.05 : 0
            if longRange && (pick.key == "BROCK" || pick.partnerKey == "BROCK") && open("MINA") {
                cost = max(cost, 0.015)
            }
            for candidate in pool where candidate.key == pick.key || candidate.key == pick.partnerKey {
                if let danger = candidate.lastPickDanger, open(danger.counterKey) {
                    cost = max(cost, danger.cost)
                }
            }
            return cost
        }

        // Keep server probabilities intact. Never offset an exposed counter with a bonus.
        var scored = picks.map { pick -> (pick: PickRecommendation, adjustment: Double) in
            let risk = penalty(pick)
            return (pick, risk > 0 ? -risk : (improvesDraft(pick) ? 0.015 : 0))
        }
        if scored.contains(where: { $0.adjustment != 0 }) {
            scored.sort { $0.pick.winChance + $0.adjustment > $1.pick.winChance + $1.adjustment }
        }
        var ranked = scored.map(\.pick)
        // Map game count is a popularity proxy. Reserve one alternative within three points.
        let counts = pool.map(\.gamesCount).filter { $0 > 0 }.sorted()
        guard counts.count >= 4, let best = ranked.first else { return ranked }
        let cutoff = counts[counts.count / 2] / 2
        if let index = ranked.dropFirst().firstIndex(where: {
            $0.gamesCount > 0 && $0.gamesCount <= cutoff && $0.winChance >= best.winChance - 0.03 && penalty($0) == 0
        }), index > 2 {
            let alternative = ranked.remove(at: index)
            ranked.insert(alternative, at: 2)
        }
        return ranked
    }

    private func extractConfidence(_ entry: [String: Any]?) -> Double {
        guard let v = entry?["v"] as? [String: Any] else { return 0.7 }
        if let q = v["q"] as? Double { return min(1.0, max(0.0, q)) }
        if let n = v["q"] as? NSNumber { return min(1.0, max(0.0, n.doubleValue)) }
        return 0.7
    }

    private func extractRecommendations(
        from entry: [String: Any],
        limit: Int,
        activeSide: String,
        isDoublePick: Bool,
        usedKeys: Set<String> = []
    ) -> (recs: [PickRecommendation], rawFirst: [String: Any]?) {
        guard let arr = entry["v"] as? [[String: Any]] else { return ([], nil) }
        var out: [PickRecommendation] = []
        out.reserveCapacity(min(limit, arr.count))

        for item in arr.prefix(limit) {
            guard let rawKey = item["k"] as? String else { continue }
            let key = BrawlerCatalog.canonicalKey(rawKey)
            guard !usedKeys.contains(key) else { continue }
            let sieg = (item["sieg"] as? Double) ?? (item["wert"] as? Double) ?? 0.5
            let jetzt = (item["jetzt"] as? Double) ?? sieg
            let n = (item["n"] as? Int) ?? (item["nG"] as? Int) ?? (item["daten"] as? Int) ?? 0

            var lineSteps: [LineStep] = []
            if let linie = item["linie"] as? [[String: Any]] {
                for step in linie.prefix(4) {
                    if let s = step["s"] as? String, let k = step["k"] as? String {
                        lineSteps.append(LineStep(side: s, key: BrawlerCatalog.canonicalKey(k)))
                    }
                }
            }

            // Double-pick partner (`x.mit` in live-ui.js: linie[0] if same side, never duplicating self or used/banned!)
            var partner: String?
            if isDoublePick, let firstStep = lineSteps.first, firstStep.side == activeSide,
               firstStep.key != key, !usedKeys.contains(firstStep.key) {
                partner = firstStep.key
            }

            // Fields since website build 885; older answers fall back to `sieg`.
            let after = Self.number(item[partner != nil ? "nachP" : "nach"])
            let reasons: [PickReason] = ((item["gr"] as? [[String: Any]]) ?? []).compactMap { g in
                guard let text = g["x"] as? String, (Self.number(g["p"]) ?? 0) == 1 else { return nil }
                return PickReason(type: (g["t"] as? String) ?? "map", value: 0.01, text: text)
            }
            var danger: LastPickDanger?
            if let g = item["gefahr"] as? [String: Any], let k = g["k"] as? String, let cost = Self.number(g["p"]) {
                let counter = BrawlerCatalog.canonicalKey(k)
                danger = LastPickDanger(counterKey: counter, counterName: BrawlerCatalog.displayName(for: counter), cost: cost)
            }

            out.append(
                PickRecommendation(
                    key: key,
                    displayName: BrawlerCatalog.displayName(for: key),
                    winChance: min(0.99, max(0.01, sieg)),
                    instantChance: min(0.99, max(0.01, jetzt)),
                    expectedLine: lineSteps,
                    gamesCount: n,
                    reasons: reasons,
                    partnerKey: partner,
                    counterRankGain: Int(Self.number(item["kt"]) ?? 0),
                    lastPickDanger: danger,
                    chanceAfter: after.map { min(0.99, max(0.01, $0)) }
                )
            )
        }
        return (out, arr.first)
    }

    /// Exact port of `lvPaare` (`live-ui.js` line 574) for Double-Pick turns (Picks 2+3 and Picks 4+5):
    /// - Guarantees every top suggestion carries a complementary partner (`A + B`)
    /// - Deduplicates symmetric pairs (`A + B` == `B + A`)
    /// - Caps each brawler to at most 2 appearances across the top duo cards
    /// - Prevents double-thrower pairs (`sdZweiWerfer`, Build 700–701) by swapping in the best compatible partner
    private static func buildDuoPairs(
        from recs: [PickRecommendation],
        partnerCandidates: [PickRecommendation],
        teamPicks: [String],
        isFirstPickTeam: Bool,
        usedKeys: Set<String>
    ) -> [PickRecommendation] {
        guard !recs.isEmpty, partnerCandidates.count >= 2 else { return recs }

        let teamHasThrower = isFirstPickTeam && teamPicks.contains {
            BrawlerCatalog.info(for: $0)?.role == .thrower
        }

        func isThrower(_ k: String) -> Bool {
            BrawlerCatalog.info(for: k)?.role == .thrower
        }

        func isBadPair(_ a: String, _ b: String) -> Bool {
            if a == b || usedKeys.contains(b) { return true }
            if isThrower(a) && isThrower(b) { return true }
            if teamHasThrower && (isThrower(a) || isThrower(b)) { return true }
            return false
        }

        let partnerAllowedKeys = Set(partnerCandidates.map(\.key))
        var result: [PickRecommendation] = []
        var seenPairs = Set<String>()
        var counts: [String: Int] = [:]

        for rec in recs {
            if result.count >= 8 { break }
            var candidate = rec
            var partner = candidate.partnerKey

            // Ensure every duo-turn card has a valid, non-double-thrower partner from `partnerCandidates`
            if partner == nil || !partnerAllowedKeys.contains(partner!) || isBadPair(candidate.key, partner!) {
                partner = partnerCandidates.first(where: { !isBadPair(candidate.key, $0.key) })?.key
            }

            guard let validPartner = partner else { continue }
            let pairSig = [candidate.key, validPartner].sorted().joined(separator: "+")
            if seenPairs.contains(pairSig) { continue }
            if (counts[candidate.key] ?? 0) >= 2 || (counts[validPartner] ?? 0) >= 2 { continue }
            if result.isEmpty && teamHasThrower && isThrower(candidate.key) { continue }

            // The server counted its own partner; with another one its number and line no longer fit.
            if validPartner != rec.partnerKey {
                candidate.chanceAfter = nil
                candidate.expectedLine = []
            }
            candidate.partnerKey = validPartner
            seenPairs.insert(pairSig)
            counts[candidate.key, default: 0] += 1
            counts[validPartner, default: 0] += 1
            result.append(candidate)
        }

        return result.isEmpty ? recs : result
    }

    private func extractMatchups(from entry: [String: Any]) -> MatchupSummary? {
        guard let v = entry["v"] as? [String: Any],
              let wir = v["wir"] as? [String],
              let sie = v["sie"] as? [String],
              let mx = v["mx"] as? [[Any]] else {
            return nil
        }
        let tau = (v["tau"] as? Double) ?? 1.0
        var cells: [MatchupCell] = []
        for (i, ownRaw) in wir.enumerated() where i < mx.count {
            let row = mx[i]
            let ownKey = BrawlerCatalog.canonicalKey(ownRaw)
            for (j, enemyRaw) in sie.enumerated() where j < row.count {
                if let val = (row[j] as? Double) ?? (row[j] as? NSNumber)?.doubleValue {
                    let pts = val * tau * 25.0
                    cells.append(MatchupCell(ownKey: ownKey, enemyKey: BrawlerCatalog.canonicalKey(enemyRaw), edgePoints: pts))
                }
            }
        }

        // Find strongest open counter against our own picks (`schlecht` array in matchups)
        var worstThreat: MatchupThreat?
        if let schlecht = v["schlecht"] as? [[[Any]]] {
            for (i, list) in schlecht.enumerated() where i < wir.count {
                let ownKey = BrawlerCatalog.canonicalKey(wir[i])
                if let first = list.first, first.count >= 2,
                   let threatRaw = first[0] as? String,
                   let logit = (first[1] as? Double) ?? (first[1] as? NSNumber)?.doubleValue {
                    let pts = abs(logit) * tau * 25.0
                    if pts >= 2.2, (worstThreat == nil || pts > worstThreat!.points) {
                        worstThreat = MatchupThreat(
                            ownKey: ownKey,
                            counterKey: BrawlerCatalog.canonicalKey(threatRaw),
                            points: pts
                        )
                    }
                }
            }
        }
        return MatchupSummary(tau: tau, cells: cells, topThreatToUs: worstThreat)
    }
}

// MARK: - Codable Wire Models

private struct SkeletonResponse: Decodable {
    let ok: Bool?
    let ranked: SkeletonModel?
}

private struct SkeletonModel: Decodable {
    let maps: [SkeletonMap]?
}

private struct SkeletonMap: Decodable {
    let k: String
    let name: String?
    let n: Int?
    let mo: String?
}

private struct BanPlansFile: Decodable {
    let erstellt: String?
    let p: [String: BanPlanMapEntry]
}

private struct BanPlanMapEntry: Decodable {
    let a: BanPlanSide?
    let b: BanPlanSide?
}

private struct BanPlanSide: Decodable {
    let plan: [BanPlanItem]
    let einz: [BanPlanItem]?
}

private struct BanPlanItem: Decodable {
    let k: String
    let roh: Double
    let pg: Double
}
