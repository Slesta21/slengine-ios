import Foundation

enum SlengineAPIError: LocalizedError {
    case invalidURL
    case httpError(Int)
    case decodingFailed
    case serverError(String)

    var errorDescription: String? {
        switch self {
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
    private static let maxEvalCacheEntries = 32
    private static let evalCacheTTL: TimeInterval = 300

    private init() {
        let config = URLSessionConfiguration.default
        config.timeoutIntervalForRequest = 6
        config.timeoutIntervalForResource = 10
        config.httpMaximumConnectionsPerHost = 4
        config.httpShouldUsePipelining = true
        config.waitsForConnectivity = false
        config.urlCache = nil
        config.requestCachePolicy = .reloadIgnoringLocalCacheData
        self.session = URLSession(configuration: config)
    }

    // MARK: - Skeleton (Map Catalog Refresh)

    func refreshMapCatalog() async {
        do {
            let (data, response) = try await session.data(from: Self.skeletonURL)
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

        if let res = try? await session.data(from: Self.serverBanPlansURL),
           let http = res.1 as? HTTPURLResponse, (200..<300).contains(http.statusCode),
           let p = (try? JSONDecoder().decode(ServerBanPlans.self, from: res.0))?.plan?.p, !p.isEmpty {
            storeBanPlans(p)
            return
        }

        do {
            let (data, response) = try await session.data(from: Self.banPlansURL)
            guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode) else { return }
            let decoded = try JSONDecoder().decode(BanPlansFile.self, from: data)
            storeBanPlans(decoded.p)
        } catch {
            // Non-fatal
        }
    }

    private func banRecommendations(for draft: DraftSnapshot, english: Bool) -> [BanRecommendation] {
        lock.lock()
        let entry = cachedBanPlans[draft.mapKey]
        lock.unlock()
        guard let entry else { return [] }

        let sidePlan = (draft.firstPick == .blue) ? entry.a : entry.b
        guard let sidePlan else { return [] }

        let alreadyBanned = Set(draft.bans)
        var results: [BanRecommendation] = []
        let combined = sidePlan.plan + (sidePlan.einz ?? [])
        var seen = Set<String>()

        for item in combined {
            let key = BrawlerCatalog.canonicalKey(item.k)
            guard !alreadyBanned.contains(key), !seen.contains(key) else { continue }
            seen.insert(key)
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

    // MARK: - Main Draft Evaluation (`POST /.netlify/functions/bs-slengine`)

    func evaluate(
        draft: DraftSnapshot,
        settings: SlengineSettings = SlengineSettings(),
        p11Keys: Set<String> = [],
        favoriteKeys: Set<String> = []
    ) async throws -> SlengineEvaluation {
        let cacheKey = evalCacheKey(draft: draft, settings: settings, p11Keys: p11Keys, favoriteKeys: favoriteKeys)
        if let cached = lookupEvalCache(key: cacheKey) {
            return cached
        }

        let start = Date()

        if draft.phase == .ban {
            await loadBanPlansIfNeeded()
        }

        let activeTeam = draft.currentTurnTeam
        let activeSide: String = (activeTeam == .red) ? "b" : "a"
        let statePayload = buildStateObject(from: draft, settings: settings)

        do {
            // Batched Call 1: pA + sicher + (optional) zuege + (optional) matchups
            var calls: [[Any]] = [
                ["pA", [Any](), 0],
                ["sicher", [draft.bluePicks, draft.redPicks], 0]
            ]
            let zuegeIdx: Int?
            if draft.totalPicks < 6 {
                zuegeIdx = calls.count
                calls.append(["zuege", [activeSide], 0])
            } else {
                zuegeIdx = nil
            }
            let matchupsIdx: Int?
            if !draft.bluePicks.isEmpty && !draft.redPicks.isEmpty {
                matchupsIdx = calls.count
                calls.append(["matchups", ["a"], 0])
            } else {
                matchupsIdx = nil
            }

            let batch1 = try await postFern(state: statePayload, calls: calls)
            let blueWinChance = extractDouble(batch1.first) ?? 0.5
            let confidence = extractConfidence(batch1.count > 1 ? batch1[1] : nil)

            var rawTopItem: [String: Any]?
            var picks: [PickRecommendation] = []
            var p11LostPoints: Double?
            var p11SkippedBest: String?
            if let zIdx = zuegeIdx, batch1.count > zIdx {
                let usedKeys = Set((draft.bluePicks + draft.redPicks + draft.bans).map { BrawlerCatalog.canonicalKey($0) })
                let extracted = extractRecommendations(
                    from: batch1[zIdx],
                    limit: 60,
                    activeSide: activeSide,
                    isDoublePick: draft.isDoublePickTurn,
                    usedKeys: usedKeys
                )
                let fullMetaExtracted = extracted.recs
                var allExtracted = fullMetaExtracted

                // Turn-aware personal pool filtering (`Nur P11` and/or `★ Favoriten`):
                // - When `myBlueSlot` is recognized via connected account name OCR (or set manually),
                //   ONLY filter when it's ACTUALLY YOUR OWN pick turn (teammates & enemies stay full Meta!).
                // - When `myBlueSlot == nil`, apply on Blue turns (backwards-compatible for manual drafting).
                let wantP11 = settings.onlyPower11 && !p11Keys.isEmpty
                let wantFav = settings.onlyFavorites && !favoriteKeys.isEmpty
                let isPersonalTurn = (activeTeam == .blue) && (draft.myBlueSlot == nil || draft.isMyOwnPickTurn)

                if (wantP11 || wantFav) && isPersonalTurn {
                    let allowedPool: Set<String>
                    if wantP11 && wantFav {
                        let inter = p11Keys.intersection(favoriteKeys)
                        allowedPool = inter.isEmpty ? favoriteKeys : inter
                    } else if wantFav {
                        allowedPool = favoriteKeys
                    } else {
                        allowedPool = p11Keys
                    }

                    let overallBest = fullMetaExtracted.first
                    let filteredOnly = fullMetaExtracted.filter { allowedPool.contains(BrawlerCatalog.canonicalKey($0.key)) }
                    if !filteredOnly.isEmpty {
                        if let bestAny = overallBest, let bestFiltered = filteredOnly.first, bestAny.key != bestFiltered.key {
                            let diff = max(0.0, (bestAny.winChance - bestFiltered.winChance) * 100.0)
                            if diff >= 0.3 {
                                p11LostPoints = diff
                                p11SkippedBest = bestAny.displayName
                            }
                        }
                        // Strictly suggest ONLY brawlers from the player's chosen P11 / Favorites pool!
                        allExtracted = filteredOnly
                    }
                }

                // Official `lvPaare` Duo-Pick deduplication & partner pairing for Picks 2+3 and Picks 4+5!
                // When YOUR slot is one half of a Duo Pick, your pick (`k`) stays strictly in your P11/Favorites pool
                // while your teammate's partner (`partnerKey`) can come from the full meta pool!
                if draft.isDoublePickTurn, let turnTeam = activeTeam {
                    let teamPicks = (turnTeam == .blue) ? draft.bluePicks : draft.redPicks
                    let isFPTeam = (turnTeam == draft.firstPick)
                    let partnerPool = (isPersonalTurn && (wantP11 || wantFav) && draft.myBlueSlot != nil)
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
                picks = Array(allExtracted.prefix(24))
                rawTopItem = extracted.rawFirst
            }

            let matchups: MatchupSummary?
            if let mIdx = matchupsIdx, batch1.count > mIdx {
                matchups = extractMatchups(from: batch1[mIdx])
            } else {
                matchups = nil
            }

            // Batched Call 2: exact reasons (`gruende`) for top 4 + `anteile` + `lvKonter` (top 2) + `lastPickGefahr` for #1
            // (cuts server compute ~25% while populating 100% of visible Hero Card & Top-3 Alternatives!)
            var topAdvantage: AdvantageBreakdown?
            let topDetailCount = min(4, picks.count)
            if topDetailCount > 0 {
                var detailCalls: [[Any]] = []
                for idx in 0..<topDetailCount {
                    detailCalls.append(["gruende", [activeSide, picks[idx].key], 0])
                }
                let anteileIdx = detailCalls.count
                detailCalls.append(["anteile", [activeSide, picks[0].key], 0])

                let konterStartIdx = detailCalls.count
                let queryKonter = draft.totalPicks >= 3
                let konterCount = min(2, topDetailCount)
                if queryKonter {
                    for idx in 0..<konterCount {
                        detailCalls.append(["lvKonter", [activeSide, picks[idx].key], 0])
                    }
                }

                let dangerIdx: Int?
                if let rawFirst = rawTopItem, draft.totalPicks < 5 {
                    dangerIdx = detailCalls.count
                    let dangerArgs: [Any] = [rawFirst, activeSide]
                    detailCalls.append(["lastPickGefahr", dangerArgs, 0])
                } else {
                    dangerIdx = nil
                }

                if let batch2 = try? await postFern(state: statePayload, calls: detailCalls) {
                    for idx in 0..<min(topDetailCount, batch2.count) {
                        picks[idx].reasons = extractReasons(from: batch2[idx])
                    }
                    if batch2.count > anteileIdx {
                        topAdvantage = extractAdvantage(from: batch2[anteileIdx])
                    }
                    if queryKonter {
                        for idx in 0..<konterCount {
                            let resIdx = konterStartIdx + idx
                            if batch2.count > resIdx,
                               let gain = extractCounterGain(from: batch2[resIdx]) {
                                picks[idx].counterRankGain = gain
                            }
                        }
                    }
                    if let dIdx = dangerIdx, batch2.count > dIdx {
                        picks[0].lastPickDanger = extractLastPickDanger(from: batch2[dIdx])
                    }
                }
            }

            let banRecs = draft.phase == .ban ? banRecommendations(for: draft, english: settings.english) : []
            let ms = Int((Date().timeIntervalSince(start) * 1000.0).rounded())

            let evaluation = SlengineEvaluation(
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
                latencyMs: ms,
                p11LostWinPoints: p11LostPoints,
                p11SkippedBestName: p11SkippedBest
            )
            storeEvalCache(key: cacheKey, evaluation: evaluation)
            return evaluation
        } catch {
            return try await evaluateViaGETFallback(
                draft: draft,
                activeTeam: activeTeam,
                settings: settings,
                start: start
            )
        }
    }

    private func evalCacheKey(
        draft: DraftSnapshot,
        settings: SlengineSettings,
        p11Keys: Set<String>,
        favoriteKeys: Set<String>
    ) -> String {
        let fak = "\(settings.factors.map ? 1 : 0)\(settings.factors.con ? 1 : 0)\(settings.factors.syn ? 1 : 0)\(settings.factors.pick ? 1 : 0)\(settings.factors.ban ? 1 : 0)\(settings.factors.risk ? 1 : 0)"
        let p11Sig = settings.onlyPower11 ? "\(p11Keys.count)" : "0"
        let favSig = settings.onlyFavorites ? favoriteKeys.sorted().joined(separator: ",") : "0"
        return "\(draft.changeSignature)|\(settings.model.rawValue)|\(settings.style.rawValue)|\(fak)|\(settings.rankBlue):\(settings.rankRed)|\(settings.english ? "en" : "de")|\(p11Sig)|\(favSig)"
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
        let beforeState = buildStateObject(from: beforeDraft, settings: settings)
        let afterState = buildStateObject(from: afterDraft, settings: settings)

        let gradeCalls: [[Any]] = [
            ["pA", [Any](), 0],
            ["zuege", [side], 0],
            ["pA", [Any](), 1]
        ]
        let bodyDict: [String: Any] = [
            "df": "all",
            "sts": [beforeState, afterState],
            "c": gradeCalls
        ]

        guard let bodyData = try? JSONSerialization.data(withJSONObject: bodyDict, options: []) else { return nil }
        var req = URLRequest(url: Self.engineEndpoint)
        req.httpMethod = "POST"
        req.setValue("application/json; charset=utf-8", forHTTPHeaderField: "Content-Type")
        req.httpBody = bodyData

        do {
            let (data, response) = try await session.data(for: req)
            guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode),
                  let json = try JSONSerialization.jsonObject(with: data) as? [String: Any],
                  (json["ok"] as? Bool) == true,
                  let results = json["r"] as? [[String: Any]],
                  results.count >= 3 else {
                return nil
            }

            let pBeforeBlue = extractDouble(results[0]) ?? 0.5
            let pAfterBlue = extractDouble(results[2]) ?? pBeforeBlue
            let pBeforeTeam = (team == .blue) ? pBeforeBlue : (1.0 - pBeforeBlue)
            let pAfterTeam = (team == .blue) ? pAfterBlue : (1.0 - pAfterBlue)

            let canonicalPicked = BrawlerCatalog.canonicalKey(pickedKey)
            let arr = (results[1]["v"] as? [[String: Any]]) ?? []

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

            let loss = max(0.0, bestWert - (pickedWert ?? bestWert))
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

    private func buildStateObject(from draft: DraftSnapshot, settings: SlengineSettings) -> [String: Any] {
        let sDict: [String: Any] = [
            "a": draft.bluePicks,
            "b": draft.redPicks,
            "bans": draft.bans,
            "ma": draft.mapKey,
            "mo": draft.modeKey,
            "erst": draft.firstPick == .blue ? "a" : "b",
            "ra": settings.rankBlue,
            "rb": settings.rankRed,
            "modell": settings.model.rawValue,
            "stil": settings.style.rawValue,
            "fak": settings.factors.asDictionary
        ]
        return [
            "S": sDict,
            "gb": [String](),
            "so": 0,
            "lang": settings.english ? "en" : "de"
        ]
    }

    private func postFern(state: [String: Any], calls: [[Any]]) async throws -> [[String: Any]] {
        let bodyDict: [String: Any] = [
            "df": "all",
            "sts": [state],
            "c": calls
        ]
        let bodyData = try JSONSerialization.data(withJSONObject: bodyDict, options: [])

        var req = URLRequest(url: Self.engineEndpoint)
        req.httpMethod = "POST"
        req.setValue("application/json; charset=utf-8", forHTTPHeaderField: "Content-Type")
        req.httpBody = bodyData

        // 1 automatic retry on transient Wi-Fi / server hiccup so live drafts never drop recommendations
        var lastError: Error = SlengineAPIError.decodingFailed
        for attempt in 0..<2 {
            do {
                let (data, response) = try await session.data(for: req)
                guard let http = response as? HTTPURLResponse else {
                    throw SlengineAPIError.decodingFailed
                }
                guard (200..<300).contains(http.statusCode) else {
                    throw SlengineAPIError.httpError(http.statusCode)
                }

                guard let json = try JSONSerialization.jsonObject(with: data) as? [String: Any],
                      (json["ok"] as? Bool) == true,
                      let results = json["r"] as? [[String: Any]] else {
                    throw SlengineAPIError.decodingFailed
                }
                return results
            } catch {
                lastError = error
                if attempt == 0 && !Task.isCancelled {
                    try? await Task.sleep(nanoseconds: 250_000_000)
                }
            }
        }
        throw lastError
    }

    private func extractDouble(_ entry: [String: Any]?) -> Double? {
        guard let v = entry?["v"] else { return nil }
        if let d = v as? Double { return d }
        if let n = v as? NSNumber { return n.doubleValue }
        return nil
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
            let n = (item["n"] as? Int) ?? (item["nG"] as? Int) ?? 0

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

            out.append(
                PickRecommendation(
                    key: key,
                    displayName: BrawlerCatalog.displayName(for: key),
                    winChance: min(0.99, max(0.01, sieg)),
                    instantChance: min(0.99, max(0.01, jetzt)),
                    expectedLine: lineSteps,
                    gamesCount: n,
                    reasons: [],
                    partnerKey: partner,
                    counterRankGain: 0,
                    lastPickDanger: nil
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

            candidate.partnerKey = validPartner
            seenPairs.insert(pairSig)
            counts[candidate.key, default: 0] += 1
            counts[validPartner, default: 0] += 1
            result.append(candidate)
        }

        return result.isEmpty ? recs : result
    }

    private func extractReasons(from entry: [String: Any]) -> [PickReason] {
        guard let v = entry["v"] as? [String: Any],
              let list = v["l"] as? [[String: Any]] else {
            return []
        }
        return list.compactMap { item in
            guard let txt = item["txt"] as? String else { return nil }
            let t = (item["t"] as? String) ?? "map"
            let val = (item["v"] as? Double) ?? 0
            return PickReason(type: t, value: val, text: txt)
        }
    }

    private func extractAdvantage(from entry: [String: Any]) -> AdvantageBreakdown? {
        guard let v = entry["v"] as? [String: Any] else { return nil }
        let mapP = (v["map"] as? Double) ?? 0
        let pickP = ((v["pick"] as? Double) ?? 0) + ((v["ban"] as? Double) ?? 0)
        let synP = (v["syn"] as? Double) ?? 0
        let conP = (v["con"] as? Double) ?? 0
        let riskP = (v["risk"] as? Double) ?? 0
        return AdvantageBreakdown(
            mapPoints: mapP,
            pickBanPoints: pickP,
            synergyPoints: synP,
            counterPoints: conP,
            riskPoints: riskP
        )
    }

    private func extractCounterGain(from entry: [String: Any]) -> Int? {
        guard let v = entry["v"] as? [String: Any] else { return nil }
        if let gain = v["gain"] as? Int { return gain }
        if let n = v["gain"] as? NSNumber { return n.intValue }
        return nil
    }

    private func extractLastPickDanger(from entry: [String: Any]) -> LastPickDanger? {
        guard let v = entry["v"] as? [String: Any],
              let rawKey = v["k"] as? String,
              let kosten = v["kosten"] as? Double else {
            return nil
        }
        // Only warn if last pick costs at least 3.0 percentage points
        guard kosten <= -0.03 else { return nil }
        let key = BrawlerCatalog.canonicalKey(rawKey)
        return LastPickDanger(
            counterKey: key,
            counterName: BrawlerCatalog.displayName(for: key),
            cost: abs(kosten)
        )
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

    // MARK: - GET Fallback (`GET /.netlify/functions/bs-slengine?map=...`)

    private func evaluateViaGETFallback(
        draft: DraftSnapshot,
        activeTeam: TeamColor?,
        settings: SlengineSettings,
        start: Date
    ) async throws -> SlengineEvaluation {
        var components = URLComponents(url: Self.engineEndpoint, resolvingAgainstBaseURL: false)
        var queryItems: [URLQueryItem] = [
            URLQueryItem(name: "map", value: draft.mapKey),
            URLQueryItem(name: "erst", value: draft.firstPick == .blue ? "a" : "b"),
            URLQueryItem(name: "n", value: "5"),
            URLQueryItem(name: "schmal", value: "1")
        ]
        if !draft.bluePicks.isEmpty {
            queryItems.append(URLQueryItem(name: "a", value: draft.bluePicks.joined(separator: ",")))
        }
        if !draft.redPicks.isEmpty {
            queryItems.append(URLQueryItem(name: "b", value: draft.redPicks.joined(separator: ",")))
        }
        if !draft.bans.isEmpty {
            queryItems.append(URLQueryItem(name: "bans", value: draft.bans.joined(separator: ",")))
        }
        if let team = activeTeam {
            queryItems.append(URLQueryItem(name: "seite", value: team == .blue ? "a" : "b"))
        }
        components?.queryItems = queryItems
        guard let url = components?.url else { throw SlengineAPIError.invalidURL }

        let (data, response) = try await session.data(from: url)
        guard let http = response as? HTTPURLResponse else { throw SlengineAPIError.decodingFailed }
        guard (200..<300).contains(http.statusCode) else { throw SlengineAPIError.httpError(http.statusCode) }

        let decoded = try JSONDecoder().decode(GetEngineResponse.self, from: data)
        guard decoded.ok else {
            throw SlengineAPIError.serverError(decoded.error ?? "unbekannt")
        }

        let recs = (decoded.vorschlaege ?? []).prefix(5).map { item in
            let key = BrawlerCatalog.canonicalKey(item.k)
            return PickRecommendation(
                key: key,
                displayName: BrawlerCatalog.displayName(for: key),
                winChance: item.sieg,
                instantChance: item.jetzt ?? item.sieg,
                expectedLine: [],
                gamesCount: 0,
                reasons: [],
                partnerKey: nil,
                counterRankGain: 0,
                lastPickDanger: nil
            )
        }

        let banRecs = draft.phase == .ban ? banRecommendations(for: draft, english: settings.english) : []
        let ms = Int((Date().timeIntervalSince(start) * 1000.0).rounded())

        return SlengineEvaluation(
            mapKey: draft.mapKey,
            mapName: draft.mapName,
            modeKey: draft.modeKey,
            blueWinChance: decoded.chance ?? 0.5,
            activeTeam: activeTeam,
            isBanPhase: draft.phase == .ban,
            isDoublePick: draft.isDoublePickTurn,
            dataConfidence: 0.7,
            recommendations: recs,
            banRecommendations: banRecs,
            topAdvantage: nil,
            matchups: nil,
            latencyMs: ms
        )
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

private struct GetEngineResponse: Decodable {
    let ok: Bool
    let error: String?
    let chance: Double?
    let vorschlaege: [GetRecommendationItem]?
}

private struct GetRecommendationItem: Decodable {
    let k: String
    let name: String?
    let sieg: Double
    let jetzt: Double?
}
