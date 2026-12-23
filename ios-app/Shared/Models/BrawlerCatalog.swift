import Foundation

enum BrawlerRole: String, Codable, CaseIterable, Hashable {
    case tank = "Tank"
    case sniper = "Sniper"
    case thrower = "Thrower"
    case support = "Support"
    case control = "Control"
    case antiTank = "AntiTank"
    case assassin = "SpA"

    func name(english: Bool) -> String {
        guard english else { return displayNameDE }
        switch self {
        case .thrower: return "Thrower"
        case .control: return "Control"
        case .assassin: return "Assassin"
        case .antiTank: return "Anti-tank"
        default: return displayNameDE
        }
    }

    var displayNameDE: String {
        switch self {
        case .tank: return "Tank"
        case .sniper: return "Sniper"
        case .thrower: return "Werfer"
        case .support: return "Support"
        case .control: return "Kontrolle"
        case .antiTank: return "Anti-Tank"
        case .assassin: return "Assassine"
        }
    }
}

struct BrawlerInfo: Identifiable, Hashable, Codable {
    let key: String
    let displayName: String
    let role: BrawlerRole
    let brawlifyId: Int?

    var id: String { key }

    var portraitURL: URL? {
        guard let brawlifyId else { return nil }
        return URL(string: "https://cdn.brawlify.com/brawlers/borderless/\(brawlifyId).png")
    }
}

enum BrawlerCatalog {
    /// Canonical key aliases matching `bs-slengine.js` (`GLEICH`) and `live-ui.js` (`LV_KANON`).
    private static let aliases: [String: String] = [
        "DYNA": "DYNAMIKE",
        "PRIMO": "ELPRIMO",
        "CORD": "CORDELIUS",
        "LARRY": "LARRYLAWRIE",
        "LAWRIE": "LARRYLAWRIE",
        "MRP": "MRP",
        "MR.P": "MRP",
        "BIT": "8BIT",
        "8-BIT": "8BIT",
        "R-T": "RT",
        "JAE-YONG": "JAEYONG"
    ]

    /// Normalize a string the same way `nk()` does in `bs-slengine.js`.
    static func normalizeKey(_ raw: String) -> String {
        let upper = raw.uppercased()
        var out = ""
        out.reserveCapacity(upper.count)
        for scalar in upper.unicodeScalars {
            if (scalar.value >= 65 && scalar.value <= 90) || (scalar.value >= 48 && scalar.value <= 57) {
                out.unicodeScalars.append(scalar)
            }
        }
        return out
    }

    /// Canonical Slengine brawler key matching `kn()` in `bs-slengine.js`.
    static func canonicalKey(_ raw: String) -> String {
        let k = normalizeKey(raw)
        if let mapped = aliases[k] {
            return mapped
        }
        return k
    }

    static let all: [BrawlerInfo] = [
        // Throwers
        BrawlerInfo(key: "BARLEY", displayName: "Barley", role: .thrower, brawlifyId: 16000006),
        BrawlerInfo(key: "DYNAMIKE", displayName: "Dynamike", role: .thrower, brawlifyId: 16000009),
        BrawlerInfo(key: "LARRYLAWRIE", displayName: "Larry & Lawrie", role: .thrower, brawlifyId: 16000077),
        BrawlerInfo(key: "TICK", displayName: "Tick", role: .thrower, brawlifyId: 16000022),
        BrawlerInfo(key: "SPROUT", displayName: "Sprout", role: .thrower, brawlifyId: 16000037),
        BrawlerInfo(key: "GROM", displayName: "Grom", role: .thrower, brawlifyId: 16000048),
        BrawlerInfo(key: "ZIGGY", displayName: "Ziggy", role: .thrower, brawlifyId: 16000098),
        BrawlerInfo(key: "SIRIUS", displayName: "Sirius", role: .thrower, brawlifyId: 16000102),
        BrawlerInfo(key: "JUJU", displayName: "Juju", role: .thrower, brawlifyId: 16000087),
        BrawlerInfo(key: "WILLOW", displayName: "Willow", role: .thrower, brawlifyId: 16000067),
        BrawlerInfo(key: "BERRY", displayName: "Berry", role: .thrower, brawlifyId: 16000082),

        // Tanks
        BrawlerInfo(key: "TRUNK", displayName: "Trunk", role: .tank, brawlifyId: 16000096),
        BrawlerInfo(key: "DRACO", displayName: "Draco", role: .tank, brawlifyId: 16000080),
        BrawlerInfo(key: "FRANK", displayName: "Frank", role: .tank, brawlifyId: 16000020),
        BrawlerInfo(key: "FANG", displayName: "Fang", role: .tank, brawlifyId: 16000054),
        BrawlerInfo(key: "BUSTER", displayName: "Buster", role: .tank, brawlifyId: 16000062),
        BrawlerInfo(key: "ELPRIMO", displayName: "El Primo", role: .tank, brawlifyId: 16000010),
        BrawlerInfo(key: "HANK", displayName: "Hank", role: .tank, brawlifyId: 16000069),
        BrawlerInfo(key: "JACKY", displayName: "Jacky", role: .tank, brawlifyId: 16000034),
        BrawlerInfo(key: "ROSA", displayName: "Rosa", role: .tank, brawlifyId: 16000024),
        BrawlerInfo(key: "ASH", displayName: "Ash", role: .tank, brawlifyId: 16000051),

        // Assassins / SpA
        BrawlerInfo(key: "BULL", displayName: "Bull", role: .assassin, brawlifyId: 16000002),
        BrawlerInfo(key: "BIBI", displayName: "Bibi", role: .assassin, brawlifyId: 16000026),
        BrawlerInfo(key: "OLLIE", displayName: "Ollie", role: .assassin, brawlifyId: 16000090),
        BrawlerInfo(key: "KENJI", displayName: "Kenji", role: .assassin, brawlifyId: 16000085),
        BrawlerInfo(key: "MORTIS", displayName: "Mortis", role: .assassin, brawlifyId: 16000011),
        BrawlerInfo(key: "SHADE", displayName: "Shade", role: .assassin, brawlifyId: 16000086),
        BrawlerInfo(key: "MINA", displayName: "Mina", role: .assassin, brawlifyId: 16000097),
        BrawlerInfo(key: "BUZZ", displayName: "Buzz", role: .assassin, brawlifyId: 16000049),
        BrawlerInfo(key: "ALLI", displayName: "Alli", role: .assassin, brawlifyId: 16000095),
        BrawlerInfo(key: "CARL", displayName: "Carl", role: .assassin, brawlifyId: 16000025),
        BrawlerInfo(key: "EDGAR", displayName: "Edgar", role: .assassin, brawlifyId: 16000043),
        BrawlerInfo(key: "KAZE", displayName: "Kaze", role: .assassin, brawlifyId: 16000094),
        BrawlerInfo(key: "LILY", displayName: "Lily", role: .assassin, brawlifyId: 16000081),
        BrawlerInfo(key: "MICO", displayName: "Mico", role: .assassin, brawlifyId: 16000075),
        BrawlerInfo(key: "SAM", displayName: "Sam", role: .assassin, brawlifyId: 16000060),
        BrawlerInfo(key: "CHUCK", displayName: "Chuck", role: .assassin, brawlifyId: 16000073),
        BrawlerInfo(key: "GIGI", displayName: "Gigi", role: .assassin, brawlifyId: 16000100),
        BrawlerInfo(key: "MELODIE", displayName: "Melodie", role: .assassin, brawlifyId: 16000078),
        BrawlerInfo(key: "DARRYL", displayName: "Darryl", role: .assassin, brawlifyId: 16000018),
        BrawlerInfo(key: "STARRNOVA", displayName: "Starr Nova", role: .assassin, brawlifyId: 16000105),

        // Anti-Tank
        BrawlerInfo(key: "CHESTER", displayName: "Chester", role: .antiTank, brawlifyId: 16000063),
        BrawlerInfo(key: "NITA", displayName: "Nita", role: .antiTank, brawlifyId: 16000008),
        BrawlerInfo(key: "MOE", displayName: "Moe", role: .antiTank, brawlifyId: 16000084),
        BrawlerInfo(key: "RICO", displayName: "Rico", role: .antiTank, brawlifyId: 16000004),
        BrawlerInfo(key: "TARA", displayName: "Tara", role: .antiTank, brawlifyId: 16000017),
        BrawlerInfo(key: "EMZ", displayName: "Emz", role: .antiTank, brawlifyId: 16000030),
        BrawlerInfo(key: "LOU", displayName: "Lou", role: .antiTank, brawlifyId: 16000041),
        BrawlerInfo(key: "FINX", displayName: "Finx", role: .antiTank, brawlifyId: 16000092),
        BrawlerInfo(key: "RUFFS", displayName: "Ruffs", role: .antiTank, brawlifyId: 16000044),
        BrawlerInfo(key: "SANDY", displayName: "Sandy", role: .antiTank, brawlifyId: 16000028),
        BrawlerInfo(key: "OTIS", displayName: "Otis", role: .antiTank, brawlifyId: 16000059),
        BrawlerInfo(key: "LUMI", displayName: "Lumi", role: .antiTank, brawlifyId: 16000091),
        BrawlerInfo(key: "SHELLY", displayName: "Shelly", role: .antiTank, brawlifyId: 16000000),
        BrawlerInfo(key: "SURGE", displayName: "Surge", role: .antiTank, brawlifyId: 16000038),
        BrawlerInfo(key: "CHARLIE", displayName: "Charlie", role: .antiTank, brawlifyId: 16000074),
        BrawlerInfo(key: "GALE", displayName: "Gale", role: .antiTank, brawlifyId: 16000035),
        BrawlerInfo(key: "SPIKE", displayName: "Spike", role: .antiTank, brawlifyId: 16000005),
        BrawlerInfo(key: "CORDELIUS", displayName: "Cordelius", role: .antiTank, brawlifyId: 16000070),
        BrawlerInfo(key: "MAISIE", displayName: "Maisie", role: .antiTank, brawlifyId: 16000068),
        BrawlerInfo(key: "COLT", displayName: "Colt", role: .antiTank, brawlifyId: 16000001),
        BrawlerInfo(key: "GRIFF", displayName: "Griff", role: .antiTank, brawlifyId: 16000050),
        BrawlerInfo(key: "CROW", displayName: "Crow", role: .antiTank, brawlifyId: 16000012),
        BrawlerInfo(key: "8BIT", displayName: "8-Bit", role: .antiTank, brawlifyId: 16000027),
        BrawlerInfo(key: "CLANCY", displayName: "Clancy", role: .antiTank, brawlifyId: 16000083),
        BrawlerInfo(key: "COLETTE", displayName: "Colette", role: .antiTank, brawlifyId: 16000039),
        BrawlerInfo(key: "MEG", displayName: "Meg", role: .antiTank, brawlifyId: 16000052),
        BrawlerInfo(key: "NORI", displayName: "Nori", role: .antiTank, brawlifyId: 16000107),
        BrawlerInfo(key: "WENDY", displayName: "Wendy", role: .antiTank, brawlifyId: 16000108),

        // Support
        BrawlerInfo(key: "KIT", displayName: "Kit", role: .support, brawlifyId: 16000076),
        BrawlerInfo(key: "MAX", displayName: "Max", role: .support, brawlifyId: 16000032),
        BrawlerInfo(key: "GRAY", displayName: "Gray", role: .support, brawlifyId: 16000064),
        BrawlerInfo(key: "POCO", displayName: "Poco", role: .support, brawlifyId: 16000013),
        BrawlerInfo(key: "JAEYONG", displayName: "Jae-Yong", role: .support, brawlifyId: 16000093),
        BrawlerInfo(key: "DOUG", displayName: "Doug", role: .support, brawlifyId: 16000071),
        BrawlerInfo(key: "GLOWY", displayName: "Glowy", role: .support, brawlifyId: 16000101),

        // Snipers
        BrawlerInfo(key: "MANDY", displayName: "Mandy", role: .sniper, brawlifyId: 16000065),
        BrawlerInfo(key: "RT", displayName: "R-T", role: .sniper, brawlifyId: 16000066),
        BrawlerInfo(key: "GUS", displayName: "Gus", role: .sniper, brawlifyId: 16000061),
        BrawlerInfo(key: "PIPER", displayName: "Piper", role: .sniper, brawlifyId: 16000015),
        BrawlerInfo(key: "BROCK", displayName: "Brock", role: .sniper, brawlifyId: 16000003),
        BrawlerInfo(key: "BYRON", displayName: "Byron", role: .sniper, brawlifyId: 16000042),
        BrawlerInfo(key: "ANGELO", displayName: "Angelo", role: .sniper, brawlifyId: 16000079),
        BrawlerInfo(key: "PIERCE", displayName: "Pierce", role: .sniper, brawlifyId: 16000099),
        BrawlerInfo(key: "NANI", displayName: "Nani", role: .sniper, brawlifyId: 16000036),
        BrawlerInfo(key: "BELLE", displayName: "Belle", role: .sniper, brawlifyId: 16000046),
        BrawlerInfo(key: "BEA", displayName: "Bea", role: .sniper, brawlifyId: 16000029),
        BrawlerInfo(key: "BOLT", displayName: "Bolt", role: .sniper, brawlifyId: 16000106),

        // Control & newer brawlers
        BrawlerInfo(key: "AMBER", displayName: "Amber", role: .control, brawlifyId: 16000040),
        BrawlerInfo(key: "MEEPLE", displayName: "Meeple", role: .control, brawlifyId: 16000089),
        BrawlerInfo(key: "LEON", displayName: "Leon", role: .control, brawlifyId: 16000023),
        BrawlerInfo(key: "PAM", displayName: "Pam", role: .control, brawlifyId: 16000016),
        BrawlerInfo(key: "BO", displayName: "Bo", role: .control, brawlifyId: 16000014),
        BrawlerInfo(key: "PEARL", displayName: "Pearl", role: .control, brawlifyId: 16000072),
        BrawlerInfo(key: "GENE", displayName: "Gene", role: .control, brawlifyId: 16000021),
        BrawlerInfo(key: "STU", displayName: "Stu", role: .control, brawlifyId: 16000045),
        BrawlerInfo(key: "JANET", displayName: "Janet", role: .control, brawlifyId: 16000057),
        BrawlerInfo(key: "PENNY", displayName: "Penny", role: .control, brawlifyId: 16000019),
        BrawlerInfo(key: "JESSIE", displayName: "Jessie", role: .control, brawlifyId: 16000007),
        BrawlerInfo(key: "SQUEAK", displayName: "Squeak", role: .control, brawlifyId: 16000047),
        BrawlerInfo(key: "EVE", displayName: "Eve", role: .control, brawlifyId: 16000056),
        BrawlerInfo(key: "LOLA", displayName: "Lola", role: .control, brawlifyId: 16000053),
        BrawlerInfo(key: "NAJIA", displayName: "Najia", role: .control, brawlifyId: 16000103),
        BrawlerInfo(key: "DAMIAN", displayName: "Damian", role: .control, brawlifyId: 16000104),
        BrawlerInfo(key: "BONNIE", displayName: "Bonnie", role: .control, brawlifyId: 16000058),
        BrawlerInfo(key: "MRP", displayName: "Mr. P", role: .control, brawlifyId: 16000031),
        BrawlerInfo(key: "COSMO", displayName: "Cosmo", role: .control, brawlifyId: 16000109),
        BrawlerInfo(key: "VINCE", displayName: "Vince", role: .control, brawlifyId: 16000110),
        BrawlerInfo(key: "THUNDERFROGS", displayName: "Thunder Frogs", role: .control, brawlifyId: 16000111),
        BrawlerInfo(key: "REY", displayName: "Rey", role: .control, brawlifyId: 16000112),
        BrawlerInfo(key: "RUBY", displayName: "Ruby", role: .control, brawlifyId: 16000113)
    ]

    private static let byKey: [String: BrawlerInfo] = {
        var dict: [String: BrawlerInfo] = [:]
        for item in all {
            dict[item.key] = item
        }
        return dict
    }()

    static func info(for rawKey: String) -> BrawlerInfo? {
        let key = canonicalKey(rawKey)
        return byKey[key]
    }

    static func displayName(for rawKey: String) -> String {
        let key = canonicalKey(rawKey)
        if let info = byKey[key] {
            return info.displayName
        }
        guard !key.isEmpty else { return "?" }
        return key.prefix(1).uppercased() + key.dropFirst().lowercased()
    }

    /// Custom portraits hosted directly on `slesdrafts.com` for newest brawlers before Brawlify serves them (`live-ui.js` line 1495).
    private static let customPortraitSlugs: [String: String] = [
        "COSMO": "cosmo",
        "VINCE": "vince",
        "THUNDERFROGS": "thunderfrogs"
    ]

    static func portraitURL(for rawKey: String) -> URL? {
        let key = canonicalKey(rawKey)
        if let slug = customPortraitSlugs[key] {
            return URL(string: "https://slesdrafts.com/img/brawler/\(slug).png")
        }
        return byKey[key]?.portraitURL
    }

    static var sortedAlphabetically: [BrawlerInfo] {
        all.sorted { $0.displayName.localizedCaseInsensitiveCompare($1.displayName) == .orderedAscending }
    }
}
