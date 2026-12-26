import Foundation

/// The brawlers a player wants to see for their own pick: "Only Power 11", "Only favorites" or both together.
/// Both together means favourites on power 11, never quietly one of the two.
struct PickPool: Equatable {
    let keys: Set<String>
    let power11: Bool
    let favorites: Bool

    /// nil = no filter. A filter without its list (no account, no favourites) does nothing.
    static func of(_ settings: SlengineSettings, p11Keys: Set<String>, favoriteKeys: Set<String>) -> PickPool? {
        let p11 = settings.onlyPower11 && !p11Keys.isEmpty
        let fav = settings.onlyFavorites && !favoriteKeys.isEmpty
        guard p11 || fav else { return nil }
        let a = Set(p11Keys.map { BrawlerCatalog.canonicalKey($0) })
        let b = Set(favoriteKeys.map { BrawlerCatalog.canonicalKey($0) })
        return PickPool(keys: p11 && fav ? a.intersection(b) : fav ? b : a, power11: p11, favorites: fav)
    }

    /// Power 11 with enough Buffies; brawlers without Buffies in the game always count.
    static func ready(_ p11Keys: Set<String>, buffies: [String: Int]?, min: Int) -> Set<String> {
        p11Keys.filter { (buffies?[$0] ?? 3) >= min }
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
    var tag: String { [power11 ? "P11" : nil, favorites ? "Fav" : nil].compactMap { $0 }.joined(separator: " + ") }

    func title(english: Bool) -> String {
        if power11 && favorites { return english ? L("Favorite with P11") : "Favorit mit P11" }
        if favorites { return english ? L("Your favorite") : "Dein Favorit" }
        return english ? L("Your Power 11") : "Dein Power 11"
    }

    func missedText(english: Bool) -> String {
        if favorites { return english ? L("No favorite fits") : "Kein Favorit passt" }
        return english ? L("No Power 11 fits") : "Kein Power 11 passt"
    }
}
