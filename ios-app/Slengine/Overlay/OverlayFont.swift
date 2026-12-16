import CoreText
import UIKit

/// Inter (like slesdrafts.com, style "Klar") for the PiP overlay. The TTFs live in Resources/Fonts and are
/// registered once at runtime; if anything fails, the system font is used so the overlay always renders.
enum OverlayFont {
    private static let registered: Bool = {
        var ok = false
        for file in ["Inter-500", "Inter-700", "Inter-800", "Inter-900"] {
            guard let url = Bundle.main.url(forResource: file, withExtension: "ttf") else { continue }
            var error: Unmanaged<CFError>?
            if CTFontManagerRegisterFontsForURL(url as CFURL, .process, &error) {
                ok = true
            } else if UIFont(name: "Inter-Bold", size: 12) != nil {
                ok = true // already registered
            }
        }
        return ok
    }()

    private static func postScriptName(for weight: UIFont.Weight) -> String {
        let w = weight.rawValue
        if w >= UIFont.Weight.black.rawValue { return "Inter-Black" }
        if w >= UIFont.Weight.heavy.rawValue { return "Inter-ExtraBold" }
        if w >= UIFont.Weight.semibold.rawValue { return "Inter-Bold" }
        return "Inter-Medium"
    }

    /// Text font (replaces `UIFont.systemFont(ofSize:weight:)`).
    static func ui(_ size: CGFloat, _ weight: UIFont.Weight) -> UIFont {
        _ = registered
        return UIFont(name: postScriptName(for: weight), size: size) ?? UIFont.systemFont(ofSize: size, weight: weight)
    }

    /// Numbers with tabular figures (replaces `UIFont.monospacedDigitSystemFont(ofSize:weight:)`).
    static func digits(_ size: CGFloat, _ weight: UIFont.Weight) -> UIFont {
        _ = registered
        guard let base = UIFont(name: postScriptName(for: weight), size: size) else {
            return UIFont.monospacedDigitSystemFont(ofSize: size, weight: weight)
        }
        let descriptor = base.fontDescriptor.addingAttributes([
            .featureSettings: [[
                UIFontDescriptor.FeatureKey.type: kNumberSpacingType,
                UIFontDescriptor.FeatureKey.selector: kMonospacedNumbersSelector
            ]]
        ])
        return UIFont(descriptor: descriptor, size: size)
    }
}
