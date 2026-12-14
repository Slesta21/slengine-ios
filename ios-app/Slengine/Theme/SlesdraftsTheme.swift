import SwiftUI

enum SlesdraftsTheme {
    static let background = Color(hex: 0x000000)
    static let surface = Color(hex: 0x0C0C0C)
    static let surfaceElevated = Color(hex: 0x161616)
    static let hairline = Color.white.opacity(0.10)
    static let hairlineStrong = Color.white.opacity(0.18)

    static let textPrimary = Color(hex: 0xFAFAFA)
    static let textSecondary = Color(hex: 0xA1A1AA)
    static let textMuted = Color(hex: 0x71717A)

    static let green = Color(hex: 0x3ECF8E)
    static let blue = Color(hex: 0x5B9DFF)
    static let red = Color(hex: 0xFF6B81)
    static let yellow = Color(hex: 0xFFC94D)
}

extension Color {
    init(hex: UInt32, alpha: Double = 1.0) {
        let r = Double((hex >> 16) & 0xFF) / 255.0
        let g = Double((hex >> 8) & 0xFF) / 255.0
        let b = Double(hex & 0xFF) / 255.0
        self.init(.sRGB, red: r, green: g, blue: b, opacity: alpha)
    }
}

struct SlesCardModifier: ViewModifier {
    var cornerRadius: CGFloat = 16
    var padding: CGFloat = 14

    func body(content: Content) -> some View {
        content
            .padding(padding)
            .background(SlesdraftsTheme.surface)
            .clipShape(RoundedRectangle(cornerRadius: cornerRadius, style: .continuous))
            .overlay(
                RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
                    .stroke(SlesdraftsTheme.hairline, lineWidth: 1)
            )
    }
}

extension View {
    func slesCard(cornerRadius: CGFloat = 16, padding: CGFloat = 14) -> some View {
        modifier(SlesCardModifier(cornerRadius: cornerRadius, padding: padding))
    }
}
