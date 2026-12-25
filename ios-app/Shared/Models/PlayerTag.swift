import Foundation

/// Player tags as they are typed or pasted: "#2PP8Y9QR", "2pp 8y9qr", or somewhere inside a longer text.
enum PlayerTag {
    static func clean(_ raw: String) -> String {
        let s = String(raw.prefix(200)).uppercased().replacingOccurrences(of: "O", with: "0")
        let all = s.filter { $0.isASCII && ($0.isLetter || $0.isNumber) }
        if isValid(all) { return all }
        guard let hash = s.firstIndex(of: "#") else { return all }
        let rest = s[s.index(after: hash)...].drop { $0 == " " }
        let tag = String(rest.prefix { $0.isASCII && ($0.isLetter || $0.isNumber) }.prefix(14))
        return tag.isEmpty ? all : tag
    }

    static func isValid(_ tag: String) -> Bool {
        (3...14).contains(tag.count) && tag.allSatisfy { "0289PYLQGRJCUV".contains($0) }
    }
}
