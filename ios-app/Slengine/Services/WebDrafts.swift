import Foundation

/// The drafts Slengine has read live, for the draft analysis on slesdrafts.com. They stay on the phone until the player
/// opens the analysis; from then on new ones follow by themselves. The server only knows a checksum of a random code
/// and the player tag, and `off` deletes everything there again. Same as Android `WebDrafts.kt`.
@MainActor
final class WebDrafts: ObservableObject {
    private static let listKey = "slengine.web.drafts.v1"
    private static let codeKey = "slengine.web.code.v1"
    private static let tagsKey = "slengine.web.tags.v1"
    private static let onKey = "slengine.web.on.v1"
    /// The website shows and the server takes at most 200 at once.
    private static let max = 200
    private static let endpoint = "https://slesdrafts.com/.netlify/functions/bs-verlauf"

    @Published private(set) var on = UserDefaults.standard.bool(forKey: WebDrafts.onKey)
    var tag: () -> String? = { nil }
    private var current: String?
    private var busy = false
    private var list: [[String: Any]] = WebDrafts.load()

    /// Called with every payload of a finished draft; a pick that is taken back replaces it.
    func finished(_ draft: DraftSnapshot, rank: Int?) {
        var old = list.first { $0["id"] as? String == current }
        if old != nil, old?["ma"] as? String != draft.mapKey { current = nil; old = nil }
        let id = current ?? UUID().uuidString.lowercased()
        let start = (old?["t0"] as? NSNumber)?.int64Value ?? Int64(Date().timeIntervalSince1970 * 1000)
        let version = Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? ""
        guard let b = SharedDraft.webEntry(id: id, draft: draft, startMs: start, rank: rank, version: version, tag: tag() ?? "") else { return }
        if let old, old["picks"] as? [String] == b["picks"] as? [String] { return }
        current = id
        save(Array(([b] + list.filter { $0["id"] as? String != id }).prefix(Self.max)))
    }

    /// The set of `draft` is over and all six brawlers were found in the battle log.
    func result(_ draft: DraftSnapshot, won: Bool, score: String?) {
        guard let i = list.firstIndex(where: { $0["id"] as? String == current && $0["ma"] as? String == draft.mapKey }) else { return }
        list[i]["sieg"] = won
        list[i]["geprueft"] = true
        list[i]["neu"] = true
        if let score { list[i]["stand"] = score }
        save(list)
        send(all: true)
    }

    /// The last draft can no longer change.
    func newDraft() {
        guard current != nil else { return }
        current = nil
        send()
    }

    func send(all: Bool = false) {
        guard on else { return }
        Task { _ = await upload(all: all) }
    }

    /// Uploads everything and returns the address of the analysis, or nil if that did not work.
    func open() async -> URL? {
        let t = SharedDraft.cleanTag(tag() ?? "")
        guard !t.isEmpty else { return nil }
        // Kept even if the upload fails: what may have arrived can still be deleted with it.
        let code = UserDefaults.standard.string(forKey: Self.codeKey)
            ?? (0..<16).map { _ in String(format: "%02x", UInt8.random(in: 0...255)) }.joined()
        UserDefaults.standard.set(code, forKey: Self.codeKey)
        guard await upload(all: true) else { return nil }
        on = true
        UserDefaults.standard.set(true, forKey: Self.onKey)
        return URL(string: SharedDraft.webAddress(code: code, tag: t))
    }

    /// `all` also takes the draft that could still be corrected; the server replaces it later.
    private func upload(all: Bool = false) async -> Bool {
        guard !busy, let code = UserDefaults.standard.string(forKey: Self.codeKey) else { return false }
        busy = true
        defer { busy = false }
        let mine = SharedDraft.cleanTag(tag() ?? "")
        let waiting = list.filter { $0["neu"] as? Bool == true && (all || $0["id"] as? String != current) }
        let byTag = Dictionary(grouping: waiting) { (b: [String: Any]) -> String in
            let t = b["tag"] as? String ?? ""
            return t.isEmpty ? mine : t
        }
        var ok = true
        for (t, part) in byTag where !t.isEmpty {
            // Known before the first byte leaves, so that deleting later reaches every tag.
            UserDefaults.standard.set(Array(Set(tags + [t])), forKey: Self.tagsKey)
            guard await Self.post(["c": code, "tag": t, "l": part.map(SharedDraft.webOutgoing)]) else { ok = false; continue }
            for b in part {
                guard let i = list.firstIndex(where: { $0["id"] as? String == b["id"] as? String }) else { continue }
                list[i]["tag"] = t
                // Changed while it was on its way (last pick corrected, result known): once more.
                if NSDictionary(dictionary: SharedDraft.webOutgoing(list[i])).isEqual(to: SharedDraft.webOutgoing(b)) { list[i]["neu"] = false }
            }
        }
        save(list)
        return ok
    }

    /// Deletes the drafts on the server; those on the phone stay.
    func off() async -> Bool {
        guard !busy else { return false }
        busy = true
        defer { busy = false }
        if let code = UserDefaults.standard.string(forKey: Self.codeKey) {
            for t in tags { guard await Self.post(["c": code, "tag": t, "weg": true]) else { return false } }
        }
        [Self.codeKey, Self.tagsKey, Self.onKey].forEach { UserDefaults.standard.removeObject(forKey: $0) }
        on = false
        for i in list.indices { list[i]["neu"] = true }
        save(list)
        return true
    }

    private var tags: [String] { UserDefaults.standard.stringArray(forKey: Self.tagsKey) ?? [] }

    private func save(_ l: [[String: Any]]) {
        list = l
        if let data = try? JSONSerialization.data(withJSONObject: l) { UserDefaults.standard.set(data, forKey: Self.listKey) }
    }

    private static func load() -> [[String: Any]] {
        guard let data = UserDefaults.standard.data(forKey: listKey) else { return [] }
        return (try? JSONSerialization.jsonObject(with: data)) as? [[String: Any]] ?? []
    }

    private static func post(_ body: [String: Any]) async -> Bool {
        guard let url = URL(string: endpoint), let data = try? JSONSerialization.data(withJSONObject: body) else { return false }
        var req = URLRequest(url: url, timeoutInterval: 20)
        req.httpMethod = "POST"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.httpBody = data
        SlesdraftsApp.tag(&req)
        guard let (answer, response) = try? await URLSession.shared.data(for: req), (response as? HTTPURLResponse)?.statusCode == 200 else { return false }
        return ((try? JSONSerialization.jsonObject(with: answer)) as? [String: Any])?["ok"] as? Bool == true
    }
}
