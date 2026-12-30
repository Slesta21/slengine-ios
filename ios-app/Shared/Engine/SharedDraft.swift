import Foundation

/// What is sent of a finished draft when the player has switched on "Help improve Slengine". Never a name, a player
/// tag or a picture. The names are those of the website (`lvDraftEnde`): a = team with the first pick.
enum SharedDraft {
    static func body(id: String, draft d: DraftSnapshot, startMs: Int64, rank: Int?, version: String, won: Bool? = nil, score: String? = nil) -> [String: Any]? {
        guard let order = d.order else { return nil }
        let blueFirst = order.first == .blue
        var b: [String: Any] = [
            "id": id, "t0": startMs, "mo": d.modeKey, "ma": d.mapKey, "wir": blueFirst ? "a" : "b",
            "picks": order.picks, "seiten": ["a", "b", "b", "a", "a", "b"], "bans": d.bans,
            "bansA": blueFirst ? d.blueBans : d.redBans, "bansB": blueFirst ? d.redBans : d.blueBans,
            "fpq": "zug", "bw": "gggggg", "gen": order.exact ? 2 : 1, "profil": "ios", "build": version
        ]
        if let rank, (1...22).contains(rank) { b["rang"] = rank }
        if let won {
            b["sieg"] = won
            b["geprueft"] = true
            if let score { b["stand"] = score }
        }
        return b
    }

    /// The record of the website (`sd_drafts_v1`) for the draft analysis; `tag` and `neu` stay on the phone.
    static func webEntry(id: String, draft d: DraftSnapshot, startMs: Int64, rank: Int?, version: String, tag: String) -> [String: Any]? {
        guard d.totalPicks == 6, var b = body(id: id, draft: d, startMs: startMs, rank: rank, version: version) else { return nil }
        b["man"] = d.mapName
        b["fertig"] = true
        b["app"] = 1
        b["tag"] = cleanTag(tag)
        b["neu"] = true
        return b
    }

    static func webOutgoing(_ b: [String: Any]) -> [String: Any] { b.filter { $0.key != "tag" && $0.key != "neu" } }

    static func webAddress(code: String, tag: String) -> String { "https://slesdrafts.com/#app=\(code)&t=\(tag)" }

    static func cleanTag(_ tag: String) -> String { tag.uppercased().filter { $0.isASCII && ($0.isLetter || $0.isNumber) } }

    /// Who won the finished set, only if map and all six brawlers of the draft are those of the battle log.
    static func won(_ answer: [String: Any]) -> Bool? {
        guard answer["fertig"] as? Bool == true, answer["geprueft"] as? Bool == true else { return nil }
        return answer["sieg"] as? Bool
    }
}
