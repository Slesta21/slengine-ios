import Foundation
#if canImport(CoreGraphics)
import CoreGraphics
#endif

/// What the looks of the floating window need to draw. The app draws with CoreGraphics, the tests write SVG.
enum HudPath {
    case round(CGRect, CGFloat)
    case poly([CGPoint], closed: Bool)
    case curve(CGPoint, CGPoint, CGPoint, CGPoint)
    /// SVG path data, drawn at a point in a scale.
    case svg(String, CGPoint, CGFloat)
}

enum HudImage: Hashable {
    case portrait(String)
    case figure(String)
}

protocol HudCanvas: AnyObject {
    func save()
    func restore()
    func rotate(_ degrees: CGFloat, around p: CGPoint)
    func clip(_ path: HudPath)
    func fill(_ path: HudPath, _ color: UInt32)
    func stroke(_ path: HudPath, _ color: UInt32, _ width: CGFloat, dash: [CGFloat], round: Bool)
    func has(_ image: HudImage) -> Bool
    func draw(_ image: HudImage, in r: CGRect, alpha: CGFloat)
    /// The strongest colour of the flat icon.
    func tint(_ key: String) -> UInt32
    func width(_ s: String, _ size: CGFloat, heavy: Bool) -> CGFloat
    /// Left end of the text on its baseline.
    func text(_ s: String, _ x: CGFloat, _ baseline: CGFloat, _ size: CGFloat, heavy: Bool, _ color: UInt32)
}

/// Full-body figures with their size in the game (same table as the website).
enum FigureCatalog {
    struct Figure { let url: URL; let width: CGFloat; let height: CGFloat }
    private struct File: Decodable { let m: [String: [Double]]; let u: [String: String] }

    private static let file: File? = {
        guard let url = Bundle.main.url(forResource: "figuren", withExtension: "json"), let data = try? Data(contentsOf: url) else { return nil }
        return try? JSONDecoder().decode(File.self, from: data)
    }()
    /// The tests have no app bundle.
    static var testData: Data?
    private static let testFile: File? = testData.flatMap { try? JSONDecoder().decode(File.self, from: $0) }

    static func of(_ rawKey: String) -> Figure? {
        guard let id = BrawlerCatalog.info(for: rawKey)?.brawlifyId, let table = file ?? testFile else { return nil }
        let size = table.m["\(id)"] ?? [700, 560]
        let own = table.u["\(id)"].map { "https://slesdrafts.com/assets/" + $0 }
        guard size.count == 2, let url = URL(string: own ?? "https://cdn.brawlify.com/brawlers/model/\(id).png") else { return nil }
        return Figure(url: url, width: CGFloat(size[1]), height: CGFloat(size[0]))
    }
}
