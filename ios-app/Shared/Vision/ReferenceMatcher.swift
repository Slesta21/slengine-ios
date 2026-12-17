import Accelerate
import Foundation

/// Contiguous row-major float matrix (`rows × dim`) for hardware-accelerated Apple Accelerate
/// `vDSP_mmul` batch dot-product matching (~20× faster and ~50% less RAM than `[ReferenceVector]`).
private struct ReferenceMatrix {
    static let empty = ReferenceMatrix(keys: [], data: [], dim: 300)
    let keys: [String]
    let data: [Float] // contiguous rows * dim floats
    let dim: Int
    var count: Int { keys.count }
    var isEmpty: Bool { keys.isEmpty }
}

struct ReferenceMatch {
    let key: String
    let score: Float
    let secondScore: Float
}

private struct SleRefJSON: Decodable {
    let v: Int
    let p: [SleRefEntry]
    let pb: [SleRefEntry]
}

private struct SleRefEntry: Decodable {
    let k: String
    let v: String
}

private struct LiveStandardResponse: Decodable {
    let standard: LiveStandardBody?
}

private struct LiveStandardBody: Decodable {
    let t: Double?
    let p: [LiveStandardEntry]?
    let b: [LiveStandardEntry]?
    let m: [LiveStandardEntry]?
}

private struct LiveStandardEntry: Decodable {
    let k: String
    let v: [Double]
}

private struct LiveCommunityResponse: Decodable {
    let muster: [LiveCommunityEntry]?
}

private struct LiveCommunityEntry: Decodable {
    let art: String
    let k: String
    let v: [Double]
}

/// Loads `sle-ref.json` from the app/extension bundle, updates it from `https://slesdrafts.com/sle-ref.json`,
/// and also loads curated ban/pick vectors from `/.netlify/functions/bs-live-muster?standard=1` into the
/// local Caches directory (no App Groups needed).
final class ReferenceMatcher {
    static let shared = ReferenceMatcher()

    private static let remoteURL = URL(string: "https://slesdrafts.com/sle-ref.json?v=4")!
    private static let standardURL = URL(string: "https://slesdrafts.com/.netlify/functions/bs-live-muster?standard=1")!
    private static let communityURL = URL(string: "https://slesdrafts.com/.netlify/functions/bs-live-muster")!
    private static let cacheFileName = "sle-ref.json"
    private static let standardCacheFileName = "live-standard.json"
    private static let communityCacheFileName = "live-community.json"
    private static let lastRefreshKey = "slengine_sle_ref_last_refresh"
    private static let refreshIntervalSeconds: TimeInterval = 6 * 3600

    private let lock = NSLock()
    private var redMatrix: ReferenceMatrix = .empty           // `p` in sle-ref.json (300-dim)
    private var blueMatrix: ReferenceMatrix = .empty          // `pb` in sle-ref.json (300-dim)
    private var standardPickMatrix: ReferenceMatrix = .empty  // `standard.p` from bs-live-muster?standard=1
    private var standardBanMatrix: ReferenceMatrix = .empty   // `standard.b` from bs-live-muster?standard=1
    private var standardMapMatrix: ReferenceMatrix = .empty   // `standard.m` (480-dim map text shape)
    private var communityPickMatrix: ReferenceMatrix = .empty // `p2` from bs-live-muster
    /// Unfiltered community sets; `communityPickMatrix`/`communityBanMatrix` are these minus mislabeled vectors.
    private var rawCommunityPickMatrix: ReferenceMatrix = .empty
    private var rawCommunityBanMatrix: ReferenceMatrix = .empty
    private var standardSetTimestamp: Double = 0             // `t` of the loaded standard set (ms since 1970)
    private var communityBanMatrix: ReferenceMatrix = .empty  // `b2` from bs-live-muster
    private var communityMapMatrix: ReferenceMatrix = .empty  // `m2` (480-dim map text shape)
    private var version: Int = 0
    private var _catalogVersion: Int = 0
    private var isRefreshing = false

    private init() {
        loadBestAvailable()
    }

    var catalogVersion: Int {
        lock.lock()
        defer { lock.unlock() }
        return _catalogVersion
    }

    var isLoaded: Bool {
        lock.lock()
        defer { lock.unlock() }
        return !redMatrix.isEmpty && !blueMatrix.isEmpty
    }

    var referenceCount: Int {
        lock.lock()
        defer { lock.unlock() }
        return redMatrix.count + blueMatrix.count
            + standardPickMatrix.count + standardBanMatrix.count + standardMapMatrix.count
            + communityPickMatrix.count + communityBanMatrix.count + communityMapMatrix.count
    }

    private func cacheFileURL(name: String) -> URL? {
        FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask).first?
            .appendingPathComponent(name)
    }

    /// Loads cached `sle-ref.json` & `live-standard.json` if valid, otherwise falls back to bundled `sle-ref.json`.
    func loadBestAvailable() {
        var loadedRef = false
        if let cacheURL = cacheFileURL(name: Self.cacheFileName),
           FileManager.default.fileExists(atPath: cacheURL.path),
           let data = try? Data(contentsOf: cacheURL) {
            loadedRef = decodeAndStoreRef(data: data)
        }
        if !loadedRef,
           let bundleURL = Bundle.main.url(forResource: "sle-ref", withExtension: "json"),
           let data = try? Data(contentsOf: bundleURL) {
            _ = decodeAndStoreRef(data: data)
        }

        // Bundled patterns first; a cached online set only replaces them if it is at least as new (`t`).
        if let bundleStdURL = Bundle.main.url(forResource: "live-standard", withExtension: "json"),
           let data = try? Data(contentsOf: bundleStdURL) {
            _ = decodeAndStoreStandard(data: data)
        }
        if let stdURL = cacheFileURL(name: Self.standardCacheFileName),
           FileManager.default.fileExists(atPath: stdURL.path),
           let data = try? Data(contentsOf: stdURL) {
            _ = decodeAndStoreStandard(data: data)
        }

        if let commURL = cacheFileURL(name: Self.communityCacheFileName),
           FileManager.default.fileExists(atPath: commURL.path),
           let data = try? Data(contentsOf: commURL) {
            _ = decodeAndStoreCommunity(data: data)
        }
    }

    private func tryBeginRefresh() -> Bool {
        lock.lock()
        defer { lock.unlock() }
        if isRefreshing { return false }
        isRefreshing = true
        return true
    }

    private func finishRefresh() {
        lock.lock()
        isRefreshing = false
        lock.unlock()
    }

    var hasAuxiliaryMatrices: Bool {
        lock.lock()
        defer { lock.unlock() }
        return !standardBanMatrix.isEmpty && !communityBanMatrix.isEmpty
    }

    /// Refreshes `sle-ref.json` and curated ban/pick vectors (`bs-live-muster?standard=1`) in the background.
    func refreshFromRemoteIfNeeded(force: Bool = false) async {
        let now = Date().timeIntervalSince1970
        let last = UserDefaults.standard.double(forKey: Self.lastRefreshKey)
        if !force && (now - last) < Self.refreshIntervalSeconds && isLoaded && hasAuxiliaryMatrices {
            return
        }

        guard tryBeginRefresh() else { return }
        defer { finishRefresh() }

        var updatedAny = false

        // 1) Refresh sle-ref.json
        do {
            var request = URLRequest(url: Self.remoteURL)
            request.timeoutInterval = 12
            request.cachePolicy = .reloadIgnoringLocalCacheData
            SlesdraftsApp.tag(&request)
            let (data, response) = try await URLSession.shared.data(for: request)
            if let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode),
               decodeAndStoreRef(data: data) {
                if let cacheURL = cacheFileURL(name: Self.cacheFileName) {
                    try? data.write(to: cacheURL, options: .atomic)
                }
                updatedAny = true
            }
        } catch {
            // Keep bundled/cached reference vectors
        }

        // 2) Refresh curated ban/pick vectors (`bs-live-muster?standard=1`)
        do {
            var request = URLRequest(url: Self.standardURL)
            request.timeoutInterval = 12
            request.cachePolicy = .reloadIgnoringLocalCacheData
            SlesdraftsApp.tag(&request)
            let (data, response) = try await URLSession.shared.data(for: request)
            if let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode),
               decodeAndStoreStandard(data: data) {
                if let stdURL = cacheFileURL(name: Self.standardCacheFileName) {
                    try? data.write(to: stdURL, options: .atomic)
                }
                updatedAny = true
            }
        } catch {
            // Non-fatal
        }

        // 3) Refresh community-learned ban/pick vectors (`bs-live-muster`, `b2` + `p2` — crucial for Ban accuracy!)
        do {
            var request = URLRequest(url: Self.communityURL)
            request.timeoutInterval = 15
            request.cachePolicy = .reloadIgnoringLocalCacheData
            SlesdraftsApp.tag(&request)
            let (data, response) = try await URLSession.shared.data(for: request)
            if let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode),
               decodeAndStoreCommunity(data: data) {
                if let commURL = cacheFileURL(name: Self.communityCacheFileName) {
                    try? data.write(to: commURL, options: .atomic)
                }
                updatedAny = true
            }
        } catch {
            // Non-fatal
        }

        if updatedAny {
            UserDefaults.standard.set(Date().timeIntervalSince1970, forKey: Self.lastRefreshKey)
        }
    }

    private func decodeAndStoreRef(data: Data) -> Bool {
        guard let parsed = try? JSONDecoder().decode(SleRefJSON.self, from: data),
              !parsed.p.isEmpty,
              !parsed.pb.isEmpty else {
            return false
        }

        let decodedRed = Self.decodeBase64Matrix(parsed.p)
        let decodedBlue = Self.decodeBase64Matrix(parsed.pb)
        guard !decodedRed.isEmpty, !decodedBlue.isEmpty else { return false }

        lock.lock()
        self.version = parsed.v
        self.redMatrix = decodedRed
        self.blueMatrix = decodedBlue
        self._catalogVersion += 1
        lock.unlock()
        refreshCommunityFilter()
        return true
    }

    private func decodeAndStoreStandard(data: Data) -> Bool {
        // Supports BOTH wrapped `{ standard: { p, b, m } }` (`bs-live-muster?standard=1`)
        // AND top-level `{ p, b, m }` (`site/assets/live-standard.json` bundled in app)!
        let body: LiveStandardBody
        if let wrapped = try? JSONDecoder().decode(LiveStandardResponse.self, from: data),
           let inner = wrapped.standard {
            body = inner
        } else if let flat = try? JSONDecoder().decode(LiveStandardBody.self, from: data) {
            body = flat
        } else {
            return false
        }
        // Never replace a newer set with an older one: `bs-live-muster?standard=1` served an older set
        // (fewer ban vectors) than the bundled file, which turned Shelly and Bull bans into Nori.
        let incomingT = body.t ?? 0
        lock.lock()
        let currentT = standardSetTimestamp
        lock.unlock()
        if incomingT < currentT { return false }
        let picks = Self.decodeStandardMatrix(body.p ?? [], dim: 300, normalizeBrawlerKey: true)
        let bans = Self.decodeStandardMatrix(body.b ?? [], dim: 300, normalizeBrawlerKey: true)
        let maps = Self.decodeStandardMatrix(body.m ?? [], dim: 480, normalizeBrawlerKey: false)
        guard !picks.isEmpty || !bans.isEmpty || !maps.isEmpty else { return false }

        lock.lock()
        if !picks.isEmpty { self.standardPickMatrix = picks }
        if !bans.isEmpty { self.standardBanMatrix = bans }
        if !maps.isEmpty { self.standardMapMatrix = maps }
        self.standardSetTimestamp = incomingT
        self._catalogVersion += 1
        lock.unlock()
        refreshCommunityFilter()
        return true
    }

    private func decodeAndStoreCommunity(data: Data) -> Bool {
        guard let parsed = try? JSONDecoder().decode(LiveCommunityResponse.self, from: data),
              let entries = parsed.muster, !entries.isEmpty else {
            return false
        }
        var rawPicks: [LiveStandardEntry] = []
        var rawBans: [LiveStandardEntry] = []
        var rawMaps: [LiveStandardEntry] = []
        for entry in entries {
            if entry.art == "b2" {
                rawBans.append(LiveStandardEntry(k: entry.k, v: entry.v))
            } else if entry.art == "p2" {
                rawPicks.append(LiveStandardEntry(k: entry.k, v: entry.v))
            } else if entry.art == "m2" {
                rawMaps.append(LiveStandardEntry(k: entry.k, v: entry.v))
            }
        }
        // Cap to newest vectors (contiguous float arrays, ultra-fast vDSP_mmul inside 50 MB RAM!)
        let bans = Self.decodeStandardMatrix(Array(rawBans.prefix(1200)), dim: 300, normalizeBrawlerKey: true)
        let picks = Self.decodeStandardMatrix(Array(rawPicks.prefix(1200)), dim: 300, normalizeBrawlerKey: true)
        let maps = Self.decodeStandardMatrix(Array(rawMaps.prefix(600)), dim: 480, normalizeBrawlerKey: false)
        guard !bans.isEmpty || !picks.isEmpty || !maps.isEmpty else { return false }

        lock.lock()
        if !bans.isEmpty { self.rawCommunityBanMatrix = bans; self.communityBanMatrix = bans }
        if !picks.isEmpty { self.rawCommunityPickMatrix = picks; self.communityPickMatrix = picks }
        if !maps.isEmpty { self.communityMapMatrix = maps }
        self._catalogVersion += 1
        lock.unlock()
        refreshCommunityFilter()
        return true
    }

    /// Community vectors are user-labeled and some are plainly wrong (Brock labeled GUS, Gray → EDGAR,
    /// Amber's ban icon → BROCK …). Drop every `p2`/`b2` vector that is near-identical (≥ 0.90) to a curated
    /// standard / sle-ref vector of a DIFFERENT brawler while clearly less similar (≥ 0.08) to any curated vector
    /// of its own label. Brawlers the curated sets do not know yet (new ones like Thunder Frogs) are kept.
    /// Checked offline against the community set of 15.12.2026: drops 31 of 761 `p2` and 5 of 3651 `b2`.
    private func refreshCommunityFilter() {
        lock.lock()
        let rawPicks = rawCommunityPickMatrix
        let rawBans = rawCommunityBanMatrix
        let pickRefs = [standardPickMatrix, redMatrix, blueMatrix]
        let banRefs = [standardBanMatrix]
        lock.unlock()
        let picks = Self.pruneContradicting(rawPicks, against: pickRefs)
        let bans = Self.pruneContradicting(rawBans, against: banRefs)
        lock.lock()
        if !rawPicks.isEmpty { communityPickMatrix = picks }
        if !rawBans.isEmpty { communityBanMatrix = bans }
        _catalogVersion += 1
        lock.unlock()
    }

    private static func pruneContradicting(
        _ comm: ReferenceMatrix,
        against refSets: [ReferenceMatrix],
        threshold: Float = 0.90,
        margin: Float = 0.08
    ) -> ReferenceMatrix {
        let dim = comm.dim
        let refs = refSets.filter { !$0.isEmpty && $0.dim == dim && $0.data.count == $0.count * dim }
        guard !comm.isEmpty, !refs.isEmpty, comm.data.count == comm.count * dim else { return comm }
        var sameBest = [Float](repeating: -2, count: comm.count)
        var otherBest = [Float](repeating: -2, count: comm.count)
        var knownKeys = Set<String>()
        let chunk = 128
        for ref in refs {
            knownKeys.formUnion(ref.keys)
            var start = 0
            while start < comm.count {
                let n = min(chunk, comm.count - start)
                // commT (dim × n) = transpose of comm rows [start, start + n)
                var commT = [Float](repeating: 0, count: dim * n)
                comm.data.withUnsafeBufferPointer { src in
                    guard let base = src.baseAddress else { return }
                    vDSP_mtrans(base + start * dim, 1, &commT, 1, vDSP_Length(dim), vDSP_Length(n))
                }
                // out (ref.count × n) = ref (ref.count × dim) · commT (dim × n)
                var out = [Float](repeating: 0, count: ref.count * n)
                ref.data.withUnsafeBufferPointer { a in
                    commT.withUnsafeBufferPointer { b in
                        guard let pa = a.baseAddress, let pb = b.baseAddress else { return }
                        vDSP_mmul(pa, 1, pb, 1, &out, 1, vDSP_Length(ref.count), vDSP_Length(n), vDSP_Length(dim))
                    }
                }
                for r in 0..<ref.count {
                    let refKey = ref.keys[r]
                    let rowBase = r * n
                    for c in 0..<n {
                        let score = out[rowBase + c]
                        let idx = start + c
                        if refKey == comm.keys[idx] {
                            if score > sameBest[idx] { sameBest[idx] = score }
                        } else if score > otherBest[idx] {
                            otherBest[idx] = score
                        }
                    }
                }
                start += n
            }
        }
        var keys: [String] = []
        var data: [Float] = []
        keys.reserveCapacity(comm.count)
        data.reserveCapacity(comm.data.count)
        for i in 0..<comm.count {
            if knownKeys.contains(comm.keys[i]) && otherBest[i] >= threshold && otherBest[i] - sameBest[i] >= margin {
                continue
            }
            keys.append(comm.keys[i])
            data.append(contentsOf: comm.data[(i * dim)..<((i + 1) * dim)])
        }
        return ReferenceMatrix(keys: keys, data: data, dim: dim)
    }

    private static func decodeBase64Matrix(_ entries: [SleRefEntry]) -> ReferenceMatrix {
        var keys: [String] = []
        var data: [Float] = []
        keys.reserveCapacity(entries.count)
        data.reserveCapacity(entries.count * 300)
        for entry in entries {
            guard let raw = Data(base64Encoded: entry.v), raw.count == 300 else { continue }
            keys.append(BrawlerCatalog.canonicalKey(entry.k))
            raw.withUnsafeBytes { bytes in
                let ptr = bytes.bindMemory(to: UInt8.self)
                for i in 0..<300 {
                    data.append(Float(Int8(bitPattern: ptr[i])) / 127.0)
                }
            }
        }
        return ReferenceMatrix(keys: keys, data: data, dim: 300)
    }

    private static func decodeStandardMatrix(
        _ entries: [LiveStandardEntry],
        dim: Int,
        normalizeBrawlerKey: Bool
    ) -> ReferenceMatrix {
        var keys: [String] = []
        var data: [Float] = []
        keys.reserveCapacity(entries.count)
        data.reserveCapacity(entries.count * dim)
        var scratch = [Float](repeating: 0, count: dim)
        for entry in entries {
            guard entry.v.count == dim else { continue }
            var normSq: Float = 0
            for i in 0..<dim {
                let val = Float(entry.v[i]) / 1000.0
                scratch[i] = val
                normSq += val * val
            }
            let norm = sqrt(normSq)
            if norm > 0.01 {
                let inv = 1.0 / norm
                let key = normalizeBrawlerKey
                    ? BrawlerCatalog.canonicalKey(entry.k)
                    : BrawlerCatalog.normalizeKey(entry.k)
                keys.append(key)
                for i in 0..<dim {
                    data.append(scratch[i] * inv)
                }
            }
        }
        return ReferenceMatrix(keys: keys, data: data, dim: dim)
    }

    /// Fast SIMD dot product (`LDK.aehnlich`).
    static func dotProduct(_ a: [Float], _ b: [Float]) -> Float {
        guard a.count == b.count, !a.isEmpty else { return -2 }
        var result: Float = 0
        vDSP_dotpr(a, 1, b, 1, &result, vDSP_Length(a.count))
        return result
    }

    /// Mathematically verifies that a 300-dim 10×10 RGB feature vector contains genuine non-monochrome
    /// brawler portrait detail rather than an empty red/blue team-colored slot or gradient.
    /// Verified across all `sle-ref.json` entries:
    /// - Empty red `?` / gradient boxes score `0.833` cosine vs Nita, yet have `max(stdG, stdB) ≈ 0.005`!
    /// - Every real brawler in `sle-ref.p` (incl. Nita at `0.032+`) has `max(stdG, stdB) >= 0.032`!
    /// - Every real brawler in `sle-ref.pb` has `max(stdR, stdG) >= 0.036`!
    static func hasRealPortraitChannels(_ vec: [Float], isBlue: Bool) -> Bool {
        guard vec.count == 300 else { return false }
        var sr: Float = 0, sg: Float = 0, sb: Float = 0
        var sr2: Float = 0, sg2: Float = 0, sb2: Float = 0
        for k in 0..<100 {
            let r = vec[k * 3]
            let g = vec[k * 3 + 1]
            let b = vec[k * 3 + 2]
            sr += r; sg += g; sb += b
            sr2 += r * r; sg2 += g * g; sb2 += b * b
        }
        let inv: Float = 0.01
        let stdR = sqrt(max(0, sr2 * inv - (sr * inv) * (sr * inv)))
        let stdG = sqrt(max(0, sg2 * inv - (sg * inv) * (sg * inv)))
        let stdB = sqrt(max(0, sb2 * inv - (sb * inv) * (sb * inv)))
        if isBlue {
            return max(stdR, stdG) >= 0.022
        } else {
            // Also require `stdR >= 0.022` so yellow-bordered empty red slots (`stdR ~0.019`) never match ghost Nita!
            return stdR >= 0.022 && max(stdG, stdB) >= 0.020
        }
    }

    /// Hardware-accelerated Level-3 BLAS `vDSP_mmul` matrix×matrix batch matcher across ALL shifts in ONE call:
    /// packs `S` shifts into a single `dim × S` matrix and multiplies `(M × dim) · (dim × S) -> (M × S)` (~4× faster
    /// on Apple Silicon), skips `excludedKeys` once per row, and computes the exact global top-2 distinct keys across all shifts!
    private static func bestAcrossShifts(
        featureVectors: [[Float]],
        matrix: ReferenceMatrix,
        excludedKeys: Set<String> = []
    ) -> (key: String, score: Float, secondScore: Float)? {
        let rows = matrix.count
        let dim = matrix.dim
        guard rows > 0, dim > 0, !featureVectors.isEmpty else { return nil }

        // Pack valid shifts column-major (`dim` rows × `shiftCount` cols, row-major in memory = `b[d * S + s]`)
        var validIndices: [Int] = []
        validIndices.reserveCapacity(featureVectors.count)
        for idx in 0..<featureVectors.count where featureVectors[idx].count == dim {
            validIndices.append(idx)
        }
        let shiftCount = validIndices.count
        guard shiftCount > 0 else { return nil }

        var packedShifts = [Float](repeating: 0, count: dim * shiftCount)
        packedShifts.withUnsafeMutableBufferPointer { dstBuf in
            guard let dst = dstBuf.baseAddress else { return }
            for (s, vecIdx) in validIndices.enumerated() {
                featureVectors[vecIdx].withUnsafeBufferPointer { srcBuf in
                    guard let src = srcBuf.baseAddress else { return }
                    for d in 0..<dim {
                        dst[d * shiftCount + s] = src[d]
                    }
                }
            }
        }

        var scores = [Float](repeating: 0, count: rows * shiftCount)
        matrix.data.withUnsafeBufferPointer { matBuf in
            guard let matPtr = matBuf.baseAddress else { return }
            packedShifts.withUnsafeBufferPointer { shiftBuf in
                guard let shiftPtr = shiftBuf.baseAddress else { return }
                scores.withUnsafeMutableBufferPointer { scoreBuf in
                    guard let scorePtr = scoreBuf.baseAddress else { return }
                    vDSP_mmul(
                        matPtr, 1,
                        shiftPtr, 1,
                        scorePtr, 1,
                        vDSP_Length(rows),
                        vDSP_Length(shiftCount),
                        vDSP_Length(dim)
                    )
                }
            }
        }

        // Exact global top-2 distinct keys across all rows & all shifts (checks `excludedKeys` once per row!)
        var bestByKey: [String: Float] = [:]
        bestByKey.reserveCapacity(min(rows, 140))
        let hasExclusions = !excludedKeys.isEmpty

        scores.withUnsafeBufferPointer { scoreBuf in
            guard let scorePtr = scoreBuf.baseAddress else { return }
            for i in 0..<rows {
                let k = matrix.keys[i]
                if hasExclusions && excludedKeys.contains(k) {
                    continue
                }
                let rowBase = i * shiftCount
                var rowMax = scorePtr[rowBase]
                if shiftCount > 1 {
                    for s in 1..<shiftCount {
                        let v = scorePtr[rowBase + s]
                        if v > rowMax { rowMax = v }
                    }
                }
                if let prev = bestByKey[k] {
                    if rowMax > prev { bestByKey[k] = rowMax }
                } else {
                    bestByKey[k] = rowMax
                }
            }
        }

        var b1Key: String?
        var b1Score: Float = -2
        var b2Score: Float = -2
        for (k, s) in bestByKey {
            if s > b1Score {
                b2Score = b1Score
                b1Score = s
                b1Key = k
            } else if s > b2Score {
                b2Score = s
            }
        }

        guard let topKey = b1Key else { return nil }
        return (topKey, b1Score, max(0, b2Score))
    }

    /// Exact port of `lvFinden` + `lvRefFinden(f, blau)` from `live-ui.js` (including `p2` community picks).
    /// Returns REAL raw cosine similarity scores (never artificially inflated) + supports `excludedKeys`
    /// constraint propagation and cross-source consensus between `standard`/`p2` and `sle-ref.json`.
    func matchPick(
        featureVectors: [[Float]],
        isBlue: Bool,
        excludedKeys: Set<String> = []
    ) -> ReferenceMatch? {
        if let first = featureVectors.first, !Self.hasRealPortraitChannels(first, isBlue: isBlue) {
            return nil
        }
        lock.lock()
        let stdPicks = standardPickMatrix
        let commPicks = communityPickMatrix
        let refs = isBlue ? blueMatrix : redMatrix
        let altRefs = isBlue ? redMatrix : blueMatrix
        lock.unlock()

        // 1) Curated standard vectors (exact `live-ui.js:2347` precision thresholds + ambiguity gap guard!)
        let stdHit = Self.bestAcrossShifts(featureVectors: featureVectors, matrix: stdPicks, excludedKeys: excludedKeys)
        if let std = stdHit {
            let stdGap = std.score - std.secondScore
            if (std.score > 0.85 && stdGap > 0.035) || (std.score > 0.78 && stdGap > 0.16) {
                return ReferenceMatch(key: std.key, score: std.score, secondScore: std.secondScore)
            }
        }

        let commHit = Self.bestAcrossShifts(featureVectors: featureVectors, matrix: commPicks, excludedKeys: excludedKeys)

        // 2) Side-specific `sle-ref.json` (`lvRefFinden` exact thresholds + dominant-gap rule for Spike!)
        let refHit = Self.bestAcrossShifts(featureVectors: featureVectors, matrix: refs, excludedKeys: excludedKeys)
        if let top = refHit {
            let gap = top.score - top.secondScore
            let minScore: Float = isBlue ? 0.50 : 0.52
            let minGap: Float = isBlue ? 0.12 : 0.080
            if (top.score >= 0.68 && gap >= 0.065)
                || (top.score >= minScore && gap >= minGap)
                || (top.score >= 0.43 && gap >= 0.20) {
                return ReferenceMatch(key: top.key, score: top.score, secondScore: top.secondScore)
            }
            // Cross-source consensus: if standard/community AND sle-ref independently agree on the SAME brawler!
            if top.score >= 0.46 && gap >= 0.055 {
                if let std = stdHit, std.key == top.key, std.score >= 0.72 {
                    return ReferenceMatch(key: top.key, score: max(std.score, top.score), secondScore: top.secondScore)
                }
                if let comm = commHit, comm.key == top.key, comm.score >= 0.74 {
                    return ReferenceMatch(key: top.key, score: max(comm.score, top.score), secondScore: top.secondScore)
                }
            }
        }

        // 3) Community-learned `p2` vectors only AFTER sle-ref.json and only when they agree with it (or sle-ref has
        //    no real candidate): several `p2` entries are mislabeled (real Brock → GUS 0.97, Gray → EDGAR 0.96,
        //    Cord → BULL 0.88 on iPad screenshots of 15.12.2026), while sle-ref.json named all of them correctly.
        //    Brawlers that sle-ref.json does not know at all (e.g. Thunder Frogs, 16.12.2026: p2 0.99 vs. ref
        //    CHUCK 0.57) cannot be vetoed by it, otherwise new brawlers are never recognized.
        if let comm = commHit {
            let commGap = comm.score - comm.secondScore
            let refKnowsComm = refs.keys.contains(comm.key)
            let agreesWithRef = !refKnowsComm || (refHit.map { $0.key == comm.key || $0.score < 0.46 } ?? true)
            if agreesWithRef && ((comm.score > 0.88 && commGap > 0.035) || (comm.score > 0.80 && commGap > 0.18)) {
                return ReferenceMatch(key: comm.key, score: comm.score, secondScore: comm.secondScore)
            }
        }

        // 4) Strict high-confidence cross-side fallback only
        if let alt = Self.bestAcrossShifts(featureVectors: featureVectors, matrix: altRefs, excludedKeys: excludedKeys),
           alt.score >= 0.74 && (alt.score - alt.secondScore) >= 0.14 {
            return ReferenceMatch(key: alt.key, score: alt.score * 0.94, secondScore: alt.secondScore)
        }

        return nil
    }

    /// Ultra-fast (< 1 ms) 480-dim `schrift()` map-header matching against `bs-live-muster` `standard.m` & `m2`.
    /// Works even when the map screen is dimmed (coin toss / transitions) or Vision OCR misses stylized fonts!
    func matchMap(featureVectors: [[Float]], modeColorHint: String?) -> ReferenceMatch? {
        lock.lock()
        let stdMaps = standardMapMatrix
        let commMaps = communityMapMatrix
        lock.unlock()

        func accept(_ res: (key: String, score: Float, secondScore: Float)?, minScore: Float, minGap: Float) -> ReferenceMatch? {
            guard let r = res else { return nil }
            let gap = r.score - r.secondScore
            var effectiveScore = r.score
            if let modeHint = modeColorHint,
               let mapInfo = MapCatalog.shared.map(forKey: r.key),
               mapInfo.modeKey == modeHint {
                effectiveScore += 0.04
            }
            guard effectiveScore >= minScore && gap >= minGap else { return nil }
            return ReferenceMatch(key: r.key, score: min(0.95, effectiveScore), secondScore: r.secondScore)
        }

        if let m1 = accept(Self.bestAcrossShifts(featureVectors: featureVectors, matrix: stdMaps), minScore: 0.84, minGap: 0.08) {
            return m1
        }
        if let m2 = accept(Self.bestAcrossShifts(featureVectors: featureVectors, matrix: commMaps), minScore: 0.86, minGap: 0.10) {
            return m2
        }
        return nil
    }

    /// Matches a ban icon against:
    /// 1) Curated standard ban vectors (`bs-live-muster?standard=1` -> `b`)
    /// 2) Community-learned ban vectors (`bs-live-muster` -> `b2`, exact `LV_GEM.b` from live-ui.js!)
    /// 3) Fallback against `sle-ref.json` (`p` + `pb`) + cross-source consensus!
    func matchBan(
        featureVectors: [[Float]],
        fullCropVectors: [[Float]] = [],
        isBlueSide: Bool = false,
        excludedKeys: Set<String> = []
    ) -> ReferenceMatch? {
        if let first = featureVectors.first, !Self.hasRealPortraitChannels(first, isBlue: isBlueSide) {
            return nil
        }
        lock.lock()
        let stdBans = standardBanMatrix
        let commBans = communityBanMatrix
        let primaryRefs = isBlueSide ? blueMatrix : redMatrix
        let secondaryRefs = isBlueSide ? redMatrix : blueMatrix
        lock.unlock()

        // 1) Curated standard bans (`live-standard.json`, exact `live-ui.js:2347` precision + ambiguity gap guard!)
        let stdHit = Self.bestAcrossShifts(featureVectors: featureVectors, matrix: stdBans, excludedKeys: excludedKeys)
        if let std = stdHit {
            let stdGap = std.score - std.secondScore
            if (std.score > 0.86 && stdGap > 0.035) || (std.score > 0.78 && stdGap > 0.14) {
                return ReferenceMatch(key: std.key, score: std.score, secondScore: std.secondScore)
            }
        }

        // 2) Community-learned `b2` ban vectors (strict `live-ui.js:2347` thresholds + ambiguity gap guard!)
        //    Several `b2` entries are mislabeled (Amber's ban icon → BROCK 0.96 on 17.12.2026 while the standard
        //    vectors said AMBER 0.89): never take a `b2` hit that contradicts a clear standard candidate.
        let commHit = Self.bestAcrossShifts(featureVectors: featureVectors, matrix: commBans, excludedKeys: excludedKeys)
        if let comm = commHit {
            let commGap = comm.score - comm.secondScore
            let contradictsStd = stdHit.map { $0.key != comm.key && $0.score >= 0.84 } ?? false
            if !contradictsStd && ((comm.score > 0.88 && commGap > 0.035) || (comm.score > 0.82 && commGap > 0.16)) {
                return ReferenceMatch(key: comm.key, score: comm.score, secondScore: comm.secondScore)
            }
        }

        // 3) Strict sle-ref.json ban fallback (ONLY unmistakable high-confidence hits or cross-source agreement —
        //    never accept weak 0.54 pick-portrait guesses that produce fake random bans!)
        let refVectors = fullCropVectors.isEmpty ? featureVectors : (fullCropVectors + featureVectors)
        let refA = Self.bestAcrossShifts(featureVectors: refVectors, matrix: primaryRefs, excludedKeys: excludedKeys)
        let refB = Self.bestAcrossShifts(featureVectors: refVectors, matrix: secondaryRefs, excludedKeys: excludedKeys)
        let bestRef: (key: String, score: Float, secondScore: Float)?
        switch (refA, refB) {
        case let (a?, b?):
            bestRef = (a.score >= b.score) ? a : b
        case let (a?, nil):
            bestRef = a
        case let (nil, b?):
            bestRef = b
        case (nil, nil):
            bestRef = nil
        }

        if let top = bestRef {
            let gap = top.score - top.secondScore
            if top.score >= 0.72 && gap >= 0.14 {
                return ReferenceMatch(key: top.key, score: top.score, secondScore: top.secondScore)
            }
            // Cross-source consensus between curated/community ban vectors and sle-ref.json!
            if top.score >= 0.56 && gap >= 0.06 {
                if let std = stdHit, std.key == top.key, std.score >= 0.72 {
                    return ReferenceMatch(key: top.key, score: max(std.score, top.score), secondScore: top.secondScore)
                }
                if let comm = commHit, comm.key == top.key, comm.score >= 0.74 {
                    return ReferenceMatch(key: top.key, score: max(comm.score, top.score), secondScore: top.secondScore)
                }
            }
        }
        return nil
    }
}
