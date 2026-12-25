import Foundation

/// App language. German and English are written in the code; the other nine come from `sprachen.json`
/// (English text → translation, `#` = number, `$` = name), the same format as on the website.
enum SlesLang {
    struct Language { let code: String; let name: String }

    static let all: [Language] = [
        Language(code: "de", name: "Deutsch"),
        Language(code: "en", name: "English"),
        Language(code: "es", name: "Español"),
        Language(code: "pt", name: "Português"),
        Language(code: "pl", name: "Polski"),
        Language(code: "fr", name: "Français"),
        Language(code: "it", name: "Italiano"),
        Language(code: "uk", name: "Українська"),
        Language(code: "ja", name: "日本語"),
        Language(code: "tr", name: "Türkçe"),
        Language(code: "ar", name: "العربية")
    ]

    private struct Pattern { let regex: NSRegularExpression; let tokens: [Character]; let target: String }

    private static let lock = NSLock()
    private static var code = "de"
    private static var table: [String: String] = [:]
    private static var patterns: [Pattern] = []
    private static var cache: [String: String] = [:]
    private static let file: [String: [String: String]] = {
        guard let url = Bundle.main.url(forResource: "sprachen", withExtension: "json"), let data = try? Data(contentsOf: url) else { return [:] }
        return (try? JSONDecoder().decode([String: [String: String]].self, from: data)) ?? [:]
    }()

    static var current: String {
        get { lock.lock(); defer { lock.unlock() }; return code }
        set {
            lock.lock(); defer { lock.unlock() }
            guard newValue != code else { return }
            code = newValue
            cache = [:]
            table = newValue == "de" || newValue == "en" ? [:] : (file[newValue] ?? [:])
            // Longer keys first: the most specific pattern wins.
            patterns = table.filter { $0.key.contains("#") || $0.key.contains("$") }
                .sorted { ($0.key.count, $0.key) > ($1.key.count, $1.key) }
                .compactMap { rawKey, rawTarget in
                    let key = protect(rawKey), target = protect(rawTarget)
                    let source = "^" + NSRegularExpression.escapedPattern(for: key)
                        .replacingOccurrences(of: "\\$", with: "(.+?)")
                        .replacingOccurrences(of: "\\#", with: "#")
                        .replacingOccurrences(of: "#", with: "([+\\-−]?\\d[\\d.,]*)")
                        .replacingOccurrences(of: String(hash), with: "#") + "$"
                    guard let regex = try? NSRegularExpression(pattern: source) else { return nil }
                    return Pattern(regex: regex, tokens: key.filter { $0 == "#" || $0 == "$" }.map { $0 }, target: target)
                }
        }
    }

    private static let hash: Character = "\u{E000}"

    /// "#1" is written text (best pick), only a "#" without a digit behind it stands for a number.
    private static func protect(_ s: String) -> String {
        s.replacingOccurrences(of: "#(?=[0-9])", with: String(hash), options: .regularExpression)
    }

    static func translate(_ text: String) -> String {
        lock.lock(); defer { lock.unlock() }
        if table.isEmpty { return text }
        if let hit = cache[text] { return hit }
        let core = text.trimmingCharacters(in: .whitespaces)
        var out = text
        if !core.isEmpty, let hit = find(core), let range = text.range(of: core) { out = text.replacingCharacters(in: range, with: hit) }
        if cache.count > 800 { cache = [:] }
        cache[text] = out
        return out
    }

    private static func find(_ core: String) -> String? {
        if core.contains("\n") { // two-line title: the break stays after the first sentence
            guard let hit = find(core.replacingOccurrences(of: "\n", with: " ")) else { return nil }
            guard let r = hit.range(of: "[.。] ?", options: .regularExpression) else { return hit }
            return String(hit[..<r.upperBound]).trimmingCharacters(in: .whitespaces) + "\n" + String(hit[r.upperBound...])
        }
        if let hit = table[core] { return hit }
        let whole = NSRange(core.startIndex..., in: core)
        for p in patterns {
            guard let m = p.regex.firstMatch(in: core, range: whole) else { continue }
            var numbers: [String] = [], names: [String] = []
            for (i, token) in p.tokens.enumerated() {
                guard let r = Range(m.range(at: i + 1), in: core) else { continue }
                if token == "#" { numbers.append(String(core[r])) } else { names.append(String(core[r])) }
            }
            var out = ""
            for ch in p.target {
                if ch == "#", !numbers.isEmpty { out += numbers.removeFirst() }
                else if ch == "$", !names.isEmpty { out += names.removeFirst() }
                else { out.append(ch == hash ? "#" : ch) }
            }
            return out
        }
        return nil
    }
}

/// English text in the chosen app language. Untranslated texts stay English.
func L(_ english: String) -> String { SlesLang.translate(english) }
