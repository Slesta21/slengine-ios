import Foundation

/// The brawlers a player wants to see for their own pick: "Only Power 11", "Must have" and "Only favorites".
/// Together means all of them at once, never quietly one of them.
struct PickPool: Equatable {
    let keys: Set<String>
    let power11: Bool
    let favorites: Bool
    /// "Must have": Gadget, Star Power, Hypercharge or Buffies.
    var equipped = false

    /// nil = no filter. A filter without its list (no account, no favourites) does nothing. `p11Keys` are the brawlers
    /// from `ready`, so they already have everything that is asked for.
    static func of(_ settings: SlengineSettings, p11Keys: Set<String>, favoriteKeys: Set<String>) -> PickPool? {
        let p11 = settings.onlyPower11 && !p11Keys.isEmpty
        let fav = settings.onlyFavorites && !favoriteKeys.isEmpty
        let must = settings.needs.any
        let own = p11 || must
        guard own || fav else { return nil }
        let a = Set(p11Keys.map { BrawlerCatalog.canonicalKey($0) })
        let b = Set(favoriteKeys.map { BrawlerCatalog.canonicalKey($0) })
        return PickPool(keys: own && fav ? a.intersection(b) : fav ? b : a, power11: p11, favorites: fav, equipped: must)
    }

    /// The brawlers of an account that pass "Only Power 11" and "Must have". Boosted ones count as power 11 for everybody.
    static func ready(_ gear: OwnedGear, onlyPower11: Bool, needs: BuildNeeds, boosted: Set<String>) -> Set<String> {
        guard !gear.powers.isEmpty else { return [] }
        let from = Set(gear.powers.filter { !onlyPower11 || $0.value >= 11 }.map { BrawlerCatalog.canonicalKey($0.key) }).union(boosted)
        return from.filter { BuildAdvice.fits($0, gear, needs, boosted: boosted) }
    }

    /// Teammates and the other team always see everything; without a known slot every blue pick counts as yours.
    static func applies(to draft: DraftSnapshot) -> Bool {
        draft.currentTurnTeam == .blue && (draft.myBlueSlot == nil || draft.isMyOwnPickTurn ||
            (draft.phase == .ban && draft.myPickNumber == 1))
    }

    /// The server sends its best 40; a rarely good favourite is not among them. These are asked for by name.
    /// A big pool always has somebody in the best 40, so its URL stays short.
    var askFor: [String] { (1...40).contains(keys.count) ? keys.sorted() : [] }

    /// The chip on the suggestion while the filter is on.
    var tag: String { [power11 ? "P11" : equipped ? "Build" : nil, favorites ? "Fav" : nil].compactMap { $0 }.joined(separator: " + ") }

    func title(english: Bool) -> String {
        if power11 && favorites { return english ? L("Favorite with P11") : "Favorit mit P11" }
        if favorites { return english ? L("Your favorite") : "Dein Favorit" }
        if !power11 { return english ? L("Fits you") : "Passt zu dir" }
        return english ? L("Your Power 11") : "Dein Power 11"
    }

    func missedText(english: Bool) -> String {
        if favorites { return english ? L("No favorite fits") : "Kein Favorit passt" }
        if equipped { return english ? L("None has it all") : "Keiner hat alles" }
        return english ? L("No Power 11 fits") : "Kein Power 11 passt"
    }
}
