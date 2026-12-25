import Foundation

/// States of one draft for the previews in the app and the tests of the window.
enum HudScenes {
    static let keys = ["COLT", "PIPER", "BYRON", "SPIKE", "BELLE", "GENE", "ANGELO", "MANDY", "LARRYLAWRIE", "MAX", "NAJIA", "BERRY", "GUS", "PEARL", "TICK", "BROCK"]

    static func payload(_ scene: String, english en: Bool) -> LiveBridgePayload {
        var d = try! JSONSerialization.jsonObject(with: JSONEncoder().encode(LiveBridgePayload.statusOnly(isActive: true, text: ""))) as! [String: Any]
        func alt(_ k: String, _ win: Int, _ delta: String, _ reason: String, _ reply: String? = nil, partner: String? = nil) -> [String: Any] {
            var a: [String: Any] = ["key": k, "name": BrawlerCatalog.displayName(for: k), "winPercent": win, "reason": reason, "counterGain": 0, "deltaText": delta]
            if let reply { a["reply"] = reply }
            if let partner { a["partnerKey"] = partner; a["partnerName"] = BrawlerCatalog.displayName(for: partner) }
            return a
        }
        func num(_ s: String) -> String { en ? s.replacingOccurrences(of: ",", with: ".") : s }
        d["isBroadcastActive"] = true
        d["english"] = en
        guard scene != "wait" else { return decode(d) }
        d["isDraftScreen"] = true
        d["mapRecognized"] = true
        d["mapKey"] = "BELLESROCK"
        d["mapName"] = "Belle's Rock"
        d["modeKey"] = "KNOCKOUT"
        d["blueWinChance"] = 0.52
        if scene == "calc" { d["phase"] = "pick"; d["isEvaluating"] = true; return decode(d) }
        d["blueBans"] = ["COLT", "PIPER", "BYRON"]
        d["redBans"] = scene == "ban" ? ["SPIKE"] : ["SPIKE", "BELLE", "GENE"]
        d["bans"] = (d["blueBans"] as! [String]) + (d["redBans"] as! [String])
        if scene == "ban" {
            d["phase"] = "ban"
            d["topPickIsBan"] = true
            d["topPickKey"] = "ANGELO"
            d["topPickName"] = "Angelo"
            d["topPickReasons"] = [en ? "Very strong on this map" : "Sehr stark auf der Map"]
            d["alternatives"] = [alt("MANDY", 0, "", en ? "Strong" : "Stark"), alt("LARRYLAWRIE", 0, "", en ? "Strong" : "Stark")]
            return decode(d)
        }
        let blue = ["MANDY", "MAX"], red = ["NAJIA", "BERRY"]
        d["phase"] = "pick"
        d["bluePicks"] = blue
        d["redPicks"] = red
        d["duels"] = [["own": "MANDY", "enemy": "NAJIA", "points": 3.4], ["own": "MANDY", "enemy": "BERRY", "points": -1.6], ["own": "MAX", "enemy": "NAJIA", "points": 0.7], ["own": "MAX", "enemy": "BERRY", "points": 0.0]]
        var course: [[String: Any]] = [["team": "blau", "key": "MANDY", "chance": 0.53], ["team": "rot", "key": "NAJIA", "chance": 0.49], ["team": "rot", "key": "BERRY", "chance": 0.47], ["team": "blau", "key": "MAX", "chance": 0.52]]
        d["course"] = course
        d["activeTeam"] = scene == "enemy" ? "rot" : "blau"
        d["isMyTurnNow"] = true
        d["topPickKey"] = "GUS"
        d["topPickName"] = "Gus"
        d["topPickWinPercent"] = 56
        d["topInstantDeltaText"] = num("+4,2")
        d["topPickReasons"] = [en ? "Good against Berry" : "Gut gegen Berry"]
        d["topReply"] = "PEARL"
        d["openCounterKey"] = "TICK"
        d["alternatives"] = [alt("BROCK", 54, num("−1,4"), "Map", "TICK"), alt("LARRYLAWRIE", 52, num("−3,6"), "Map", "GENE")]
        switch scene {
        case "duo":
            d["topPartnerKey"] = "LARRYLAWRIE"
            d["topPartnerName"] = "Larry & Lawrie"
            d["alternatives"] = [alt("BROCK", 54, num("−1,4"), "Map", "TICK", partner: "GUS"), alt("PEARL", 52, num("−3,6"), "Map", "GENE", partner: "TICK")]
        case "enemy":
            d["topInstantDeltaText"] = num("+2,8")
            d["topPickWinPercent"] = 51
        case "hover":
            d["hoveringBlue"] = "BROCK"
            d["hoverBlueGrade"] = "gut"
            d["hoverBlueDeltaText"] = num("+2,8")
        case "done":
            d["phase"] = "finished"
            for k in ["topPickKey", "topPickName", "topPickWinPercent", "topInstantDeltaText", "topReply", "openCounterKey"] { d[k] = nil }
            d["topPickReasons"] = [String]()
            d["alternatives"] = [[String: Any]]()
            d["bluePicks"] = blue + ["GUS"]
            d["redPicks"] = red + ["PEARL"]
            course += [["team": "blau", "key": "GUS", "chance": 0.56], ["team": "rot", "key": "PEARL", "chance": 0.55]]
            d["course"] = course
            d["blueWinChance"] = 0.55
            d["duels"] = (d["duels"] as! [[String: Any]]) + [["own": "GUS", "enemy": "NAJIA", "points": 1.2], ["own": "GUS", "enemy": "BERRY", "points": 4.1], ["own": "GUS", "enemy": "PEARL", "points": -0.8], ["own": "MANDY", "enemy": "PEARL", "points": 2.2], ["own": "MAX", "enemy": "PEARL", "points": -3.1]]
        default: break
        }
        return decode(d)
    }

    private static func decode(_ d: [String: Any]) -> LiveBridgePayload {
        try! JSONDecoder().decode(LiveBridgePayload.self, from: JSONSerialization.data(withJSONObject: d))
    }

    static func all(english: Bool) -> [(String, HudModel, HudFresh?)] {
        var out: [(String, HudModel, HudFresh?)] = ["wait", "calc", "ban", "pick", "duo", "enemy", "hover", "done"].map {
            ($0, HudModel.from(payload($0, english: english), english: english, expectedElo: $0 == "done" ? 12 : nil), nil)
        }
        let m = HudModel.from(payload("pick", english: english), english: english, expectedElo: nil)
        out.append(("rated", m, HudFresh(key: "BERRY", team: .red, grade: .ung, delta: -0.048, betterKey: "LARRYLAWRIE")))
        out.append(("great", m, HudFresh(key: "MAX", team: .blue, grade: .brill, delta: 0.051, betterKey: nil)))
        return out
    }
}
