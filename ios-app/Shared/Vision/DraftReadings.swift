import Foundation
#if canImport(CoreGraphics)
import CoreGraphics
#endif

/// Game rectangle detected inside the video/screenshot frame (in frame pixel coordinates).
struct GameRect {
    let x: Double
    let y: Double
    let w: Double
    let h: Double
    let isWidePhone: Bool
    let isExactRedBlock: Bool

    func normalized(frameWidth: Int, frameHeight: Int) -> CGRect {
        let fw = max(1.0, Double(frameWidth))
        let fh = max(1.0, Double(frameHeight))
        return CGRect(x: x / fw, y: y / fh, width: w / fw, height: h / fh)
    }
}

struct ReferenceMatch {
    let key: String
    let score: Float
    let secondScore: Float
}

struct MapRecognitionResult {
    let map: DraftMapInfo
    let confidence: Double
    let recognizedText: String
}

struct SlotReading {
    let isEmpty: Bool
    let isLocked: Bool
    let teamColorRatio: Double
    let greenRatio: Double
    let matchedKey: String?
    let matchScore: Float
    let centerVector: [Float]
}

struct BanReading {
    let isEmpty: Bool
    let isLocked: Bool
    let redBadgeRatio: Double
    let matchedKey: String?
    let matchScore: Float
    let centerVector: [Float]
    /// Only the plain color of the team is here: surely no ban (and not a place under our own window).
    var isPlainField: Bool = false
}

struct FrameAnalysisResult {
    let gameRect: GameRect?
    let isDraftScreen: Bool
    let isBanPhase: Bool
    let isPickPhase: Bool
    let picks: [SlotReading]               // 0..2 = Blue (own team), 3..5 = Red (opponent)
    let bans: [BanReading]                 // 0..2 = Blue bans, 3..5 = Red bans
    let detectedFirstPick: TeamColor?      // From banZiffer, pickZiffer, or 1st locked pick
    let detectedTurnTeam: TeamColor?       // Who is currently picking
    let modeColorHint: String?             // From lvModusFarbe on the map header box
    let mapHeaderNormalizedRect: CGRect?   // Top-left 0...1 rect in the full frame for Vision OCR
    var blueNameNormalizedRects: [CGRect] = [] // 3 Blue-row player-name strips for automatic own-slot OCR!
    var mapTextVectors: [[Float]] = []     // 480-dim `schrift()` map-title vectors for instant `bs-live-muster` m/m2 match
    var mapNameMatch: ReferenceMatch?      // Map name read letter by letter (`MapNameMatcher`), nil = uncertain
    var diagnosticSummary: String = ""
    var isTransientFlash: Bool = false   // True during ~1s bright whiteout/transition flashes -> freeze state cleanly!
    /// The yellow "BAN A BRAWLER" at the top: surely the ban phase, not the "Final preparation".
    var hasBanHeader: Bool = false
}
