import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking // Linux, for the tests
#endif

enum GameMode: String, Codable, CaseIterable, Hashable {
    case gemGrab = "GEMGRAB"
    case brawlBall = "BRAWLBALL"
    case hotZone = "HOTZONE"
    case heist = "HEIST"
    case bounty = "BOUNTY"
    case knockout = "KNOCKOUT"
    case wipeout = "WIPEOUT"
    case brawlHockey = "BRAWLHOCKEY"

    var displayName: String {
        switch self {
        case .gemGrab: return "Gem Grab"
        case .brawlBall: return "Brawl Ball"
        case .hotZone: return "Hot Zone"
        case .heist: return "Heist"
        case .bounty: return "Bounty"
        case .knockout: return "Knockout"
        case .wipeout: return "Wipeout"
        case .brawlHockey: return "Brawl Hockey"
        }
    }

    var accentHex: UInt32 {
        switch self {
        case .gemGrab: return 0x9A3DF3
        case .brawlBall: return 0x5B9DFF
        case .hotZone: return 0xE33B50
        case .heist: return 0xC855D4
        case .bounty: return 0x25C2E3
        case .knockout: return 0xFE8115
        case .wipeout: return 0x3ECF8E
        case .brawlHockey: return 0x5B9DFF
        }
    }
}

struct DraftMapInfo: Identifiable, Hashable, Codable {
    let key: String
    let name: String
    let modeKey: String
    let gamesCount: Int

    var id: String { key }

    var mode: GameMode? {
        GameMode(rawValue: modeKey)
    }

    var modeDisplayName: String {
        mode?.displayName ?? modeKey
    }

    var imageURL: URL? {
        MapCatalog.imageURL(forKey: key)
    }
}

final class MapCatalog {
    static let shared = MapCatalog()

    /// Official Brawlify map thumbnails ported from `site/assets/m-basis.*.js` (`MAP_IMAGES`)
    /// plus current Ranked rotation maps, backed by live `api.brawlapi.com/v1/maps` sync!
    private static let mapImageIDs: [String: Int] = [
        "PINHOLEPUNT": 15000026,
        "SNEAKYFIELDS": 15000050,
        "BEACHBALL": 15000259,
        "HARDROCKMINE": 15000007,
        "DOUBLESWOOSH": 15000115,
        "DEATHCAPTRAP": 15000009,
        "GEMFORT": 15000010,
        "DUELINGBEETLES": 15000306,
        "OPENBUSINESS": 15000292,
        "RINGOFFIRE": 15000300,
        "PARALLELPLAYS": 15000293,
        "HOTPOTATO": 15000053,
        "BRIDGETOOFAR": 15000072,
        "SAFEZONE": 15000019,
        "SAFERZONE": 15000019,
        "SHOOTINGSTAR": 15000005,
        "LAYERCAKE": 15000082,
        "HIDEOUT": 15000022,
        "BELLESROCK": 15000368,
        "OUTINTHEOPEN": 15000548,
        "GOLDARMGULCH": 15000367,
        "FLARINGPHOENIX": 15000440,
        "NEWHORIZONS": 15000703,
        "PINBALLDREAMS": 15000118,
        "CENTERSTAGE": 15000132,
        "TRIPLEDRIBBLE": 15000025,
        "SNAKEPRAIRIE": 15000004,
        "DRYSEASON": 15000083,
        "UNDERMINE": 15000011,
        "PITSTOP": 15000137,
        "KABOOMCANYON": 15000018,
        "CRYSTALARCADE": 15000008,
        "CANALGRANDE": 15000054,
        "BACKYARDBOWL": 15000024,
        "PENALTYKICK": 15000201
    ]

    private static let dynamicURLsDefaultsKey = "slengine.maps.cdn.urls.v1"
    private static let dynamicURLsTimeKey = "slengine.maps.cdn.time.v1"
    private static let brawlAPIMapsURL = URL(string: "https://api.brawlapi.com/v1/maps")!

    private let lock = NSLock()
    private var mapsStorage: [DraftMapInfo] = MapCatalog.defaultMaps
    private var dynamicImageURLs: [String: String] = [:]

    private init() {
        if let saved = UserDefaults.standard.dictionary(forKey: Self.dynamicURLsDefaultsKey) as? [String: String] {
            dynamicImageURLs = saved
        }
    }

    static func imageURL(forKey rawKey: String) -> URL? {
        let key = BrawlerCatalog.normalizeKey(rawKey)
        guard !key.isEmpty else { return nil }
        if let dynamic = shared.dynamicImageURL(forNormalizedKey: key), let url = URL(string: dynamic) {
            return url
        }
        if let id = mapImageIDs[key] {
            return URL(string: "https://cdn.brawlify.com/maps/regular/\(id).png")
        }
        return nil
    }

    private func dynamicImageURL(forNormalizedKey key: String) -> String? {
        lock.lock()
        defer { lock.unlock() }
        return dynamicImageURLs[key]
    }

    private func storeDynamicImageURLs(_ map: [String: String]) {
        lock.lock()
        for (k, v) in map {
            dynamicImageURLs[k] = v
        }
        let snapshot = dynamicImageURLs
        lock.unlock()
        UserDefaults.standard.set(snapshot, forKey: Self.dynamicURLsDefaultsKey)
        UserDefaults.standard.set(Date().timeIntervalSince1970, forKey: Self.dynamicURLsTimeKey)
    }

    /// Exact port of `_sdMapCdnBild` from `m-basis.js`: syncs every Brawl Stars map thumbnail URL
    /// from `https://api.brawlapi.com/v1/maps` (cached 3 days) so even brand-new Ranked maps show real map images!
    func refreshMapImageURLs() async {
        let last = UserDefaults.standard.double(forKey: Self.dynamicURLsTimeKey)
        if Date().timeIntervalSince1970 - last < 3 * 86400 && !dynamicImageURLsEmpty() {
            return
        }
        do {
            var req = URLRequest(url: Self.brawlAPIMapsURL)
            req.timeoutInterval = 10
            let (data, response) = try await URLSession.shared.data(for: req)
            guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode),
                  let json = try JSONSerialization.jsonObject(with: data) as? [String: Any],
                  let list = json["list"] as? [[String: Any]] else {
                return
            }
            var parsed: [String: String] = [:]
            for item in list {
                guard let name = item["name"] as? String,
                      let img = item["imageUrl"] as? String,
                      !img.isEmpty else { continue }
                let norm = BrawlerCatalog.normalizeKey(name)
                if !norm.isEmpty {
                    parsed[norm] = img
                }
            }
            if !parsed.isEmpty {
                storeDynamicImageURLs(parsed)
            }
        } catch {
            // Keep bundled IDs + cached URLs
        }
    }

    private func dynamicImageURLsEmpty() -> Bool {
        lock.lock()
        defer { lock.unlock() }
        return dynamicImageURLs.isEmpty
    }

    var maps: [DraftMapInfo] {
        lock.lock()
        defer { lock.unlock() }
        return mapsStorage
    }

    func update(with remoteMaps: [DraftMapInfo]) {
        guard !remoteMaps.isEmpty else { return }
        let cleaned = remoteMaps.map { item -> DraftMapInfo in
            let pretty = MapCatalog.prettifyName(key: item.key, rawName: item.name)
            return DraftMapInfo(key: item.key, name: pretty, modeKey: item.modeKey, gamesCount: item.gamesCount)
        }
        lock.lock()
        mapsStorage = cleaned.sorted { $0.name.localizedCaseInsensitiveCompare($1.name) == .orderedAscending }
        lock.unlock()
    }

    func map(forKey key: String) -> DraftMapInfo? {
        let normalized = BrawlerCatalog.normalizeKey(key)
        return maps.first { $0.key == normalized || BrawlerCatalog.normalizeKey($0.name) == normalized }
    }

    func maps(forMode modeKey: String) -> [DraftMapInfo] {
        maps.filter { $0.modeKey == modeKey }
    }

    static func prettifyName(key: String, rawName: String) -> String {
        let overrides: [String: String] = [
            "HARDROCKMINE": "Hard Rock Mine",
            "BRIDGETOOFAR": "Bridge Too Far",
            "RINGOFFIRE": "Ring of Fire",
            "BELLESROCK": "Belle's Rock",
            "SAFERZONE": "Safe(r) Zone"
        ]
        if let override = overrides[key], rawName == key || rawName.isEmpty {
            return override
        }
        return rawName.isEmpty ? key : rawName
    }

    static let defaultMaps: [DraftMapInfo] = [
        DraftMapInfo(key: "BELLESROCK", name: "Belle's Rock", modeKey: "KNOCKOUT", gamesCount: 20000),
        DraftMapInfo(key: "BRIDGETOOFAR", name: "Bridge Too Far", modeKey: "HEIST", gamesCount: 20000),
        DraftMapInfo(key: "CENTERSTAGE", name: "Center Stage", modeKey: "BRAWLBALL", gamesCount: 20000),
        DraftMapInfo(key: "DOUBLESWOOSH", name: "Double Swoosh", modeKey: "GEMGRAB", gamesCount: 20000),
        DraftMapInfo(key: "DRYSEASON", name: "Dry Season", modeKey: "BOUNTY", gamesCount: 20000),
        DraftMapInfo(key: "DUELINGBEETLES", name: "Dueling Beetles", modeKey: "HOTZONE", gamesCount: 20000),
        DraftMapInfo(key: "FLARINGPHOENIX", name: "Flaring Phoenix", modeKey: "KNOCKOUT", gamesCount: 20000),
        DraftMapInfo(key: "FLOWINGSPRINGS", name: "Flowing Springs", modeKey: "KNOCKOUT", gamesCount: 20000),
        DraftMapInfo(key: "GEMFORT", name: "Gem Fort", modeKey: "GEMGRAB", gamesCount: 20000),
        DraftMapInfo(key: "GOLDARMGULCH", name: "Goldarm Gulch", modeKey: "KNOCKOUT", gamesCount: 20000),
        DraftMapInfo(key: "HARDROCKMINE", name: "Hard Rock Mine", modeKey: "GEMGRAB", gamesCount: 20000),
        DraftMapInfo(key: "HIDEOUT", name: "Hideout", modeKey: "BOUNTY", gamesCount: 20000),
        DraftMapInfo(key: "HOTPOTATO", name: "Hot Potato", modeKey: "HEIST", gamesCount: 20000),
        DraftMapInfo(key: "INTHELIMINAL", name: "In the Liminal", modeKey: "HOTZONE", gamesCount: 34),
        DraftMapInfo(key: "KABOOMCANYON", name: "Kaboom Canyon", modeKey: "HEIST", gamesCount: 20000),
        DraftMapInfo(key: "LAYERCAKE", name: "Layer Cake", modeKey: "BOUNTY", gamesCount: 20000),
        DraftMapInfo(key: "NEWHORIZONS", name: "New Horizons", modeKey: "KNOCKOUT", gamesCount: 20000),
        DraftMapInfo(key: "OPENBUSINESS", name: "Open Business", modeKey: "HOTZONE", gamesCount: 20000),
        DraftMapInfo(key: "OUTINTHEOPEN", name: "Out in the Open", modeKey: "KNOCKOUT", gamesCount: 20000),
        DraftMapInfo(key: "PARALLELPLAYS", name: "Parallel Plays", modeKey: "HOTZONE", gamesCount: 20000),
        DraftMapInfo(key: "PINBALLDREAMS", name: "Pinball Dreams", modeKey: "BRAWLBALL", gamesCount: 20000),
        DraftMapInfo(key: "PITSTOP", name: "Pit Stop", modeKey: "HEIST", gamesCount: 155),
        DraftMapInfo(key: "QUICKTRAVEL", name: "Quick Travel", modeKey: "HOTZONE", gamesCount: 21),
        DraftMapInfo(key: "RINGOFFIRE", name: "Ring of Fire", modeKey: "HOTZONE", gamesCount: 20000),
        DraftMapInfo(key: "RUSTICARCADE", name: "Rustic Arcade", modeKey: "GEMGRAB", gamesCount: 182),
        DraftMapInfo(key: "SAFERZONE", name: "Safe(r) Zone", modeKey: "HEIST", gamesCount: 154),
        DraftMapInfo(key: "SAFEZONE", name: "Safe Zone", modeKey: "HEIST", gamesCount: 20000),
        DraftMapInfo(key: "SHOOTINGSTAR", name: "Shooting Star", modeKey: "BOUNTY", gamesCount: 20000),
        DraftMapInfo(key: "SNEAKYFIELDS", name: "Sneaky Fields", modeKey: "BRAWLBALL", gamesCount: 20000),
        DraftMapInfo(key: "SPIRALINGOUT", name: "Spiraling Out", modeKey: "BRAWLBALL", gamesCount: 128),
        DraftMapInfo(key: "TRIPLEDRIBBLE", name: "Triple Dribble", modeKey: "BRAWLBALL", gamesCount: 20000),
        DraftMapInfo(key: "UNDERMINE", name: "Undermine", modeKey: "GEMGRAB", gamesCount: 20000)
    ]
}
