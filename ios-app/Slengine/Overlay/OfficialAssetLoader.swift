import SwiftUI
import UIKit

/// Loads the official Slesdrafts & Brawl Stars PNG assets bundled from `site/`
/// (`logo-mark.png`, `slengine-mark.png`, `mode-*.png`, `bronze..pro.png`, `rolle-*.png`)
/// so both the SwiftUI main app and the CoreGraphics PiP HUD use the exact original website graphics.
final class OfficialAssetLoader {
    static let shared = OfficialAssetLoader()

    private let cache = NSCache<NSString, UIImage>()

    private init() {
        cache.countLimit = 48
    }

    func image(named baseName: String) -> UIImage? {
        let cacheKey = baseName as NSString
        if let cached = cache.object(forKey: cacheKey) {
            return cached
        }
        // Check root bundle first (XcodeGen group resources), then OfficialAssets subdirectory fallback
        let url = Bundle.main.url(forResource: baseName, withExtension: "png")
            ?? Bundle.main.url(forResource: baseName, withExtension: "png", subdirectory: "OfficialAssets")
        guard let url, let img = UIImage(contentsOfFile: url.path) else {
            return nil
        }
        cache.setObject(img, forKey: cacheKey)
        return img
    }

    var logoMark: UIImage? {
        image(named: "logo-mark") ?? image(named: "slengine-mark")
    }

    func modeIcon(for modeKey: String?) -> UIImage? {
        guard let raw = modeKey?.uppercased(), !raw.isEmpty else { return nil }
        let normalized: String
        switch raw {
        case "GEMGRAB", "GEM GRAB", "GG": normalized = "GEMGRAB"
        case "BRAWLBALL", "BRAWL BALL", "BB": normalized = "BRAWLBALL"
        case "BOUNTY", "BO": normalized = "BOUNTY"
        case "HEIST", "HS": normalized = "HEIST"
        case "HOTZONE", "HOT ZONE", "HZ": normalized = "HOTZONE"
        case "KNOCKOUT", "KO": normalized = "KNOCKOUT"
        default: normalized = raw
        }
        return image(named: "mode-\(normalized)")
    }

    func rankIcon(for index: Int) -> UIImage? {
        switch index {
        case 1: return image(named: "bronze")
        case 2: return image(named: "silver")
        case 3: return image(named: "gold")
        case 4: return image(named: "diamond")
        case 5: return image(named: "mythic")
        case 6: return image(named: "legendary")
        case 7: return image(named: "pro")
        default: return nil
        }
    }

    func roleIcon(for role: BrawlerRole) -> UIImage? {
        switch role {
        case .tank: return image(named: "rolle-tank")
        case .assassin: return image(named: "rolle-assassin")
        case .sniper: return image(named: "rolle-marksman")
        case .thrower: return image(named: "rolle-thrower")
        case .support: return image(named: "rolle-support")
        case .control: return image(named: "rolle-controller")
        case .antiTank: return image(named: "rolle-damage")
        }
    }
}

struct OfficialLogoMarkView: View {
    var size: CGFloat = 30

    var body: some View {
        if let uiImg = OfficialAssetLoader.shared.logoMark {
            Image(uiImage: uiImg)
                .resizable()
                .interpolation(.high)
                .scaledToFit()
                .frame(width: size, height: size)
                .clipShape(RoundedRectangle(cornerRadius: size * 0.26, style: .continuous))
        } else {
            ZStack {
                RoundedRectangle(cornerRadius: size * 0.26, style: .continuous)
                    .fill(SlesdraftsTheme.surface)
                    .frame(width: size, height: size)
                    .overlay(
                        RoundedRectangle(cornerRadius: size * 0.26, style: .continuous)
                            .stroke(SlesdraftsTheme.green.opacity(0.6), lineWidth: 1.5)
                    )
                Text("S")
                    .font(.system(size: size * 0.54, weight: .heavy))
                    .foregroundStyle(SlesdraftsTheme.textPrimary)
            }
        }
    }
}

struct OfficialModeIconView: View {
    let modeKey: String?
    var size: CGFloat = 16

    var body: some View {
        if let uiImg = OfficialAssetLoader.shared.modeIcon(for: modeKey) {
            Image(uiImage: uiImg)
                .resizable()
                .interpolation(.high)
                .scaledToFit()
                .frame(width: size, height: size)
        }
    }
}
