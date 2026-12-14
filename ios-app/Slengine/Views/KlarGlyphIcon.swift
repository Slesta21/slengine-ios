import SwiftUI

// MARK: - Slesdrafts "Klar" Vector Glyphs (no emoji or Unicode text symbols)

/// Small flat vector icons drawn with `Path`, so every glyph looks identical on all iOS versions & fonts.
/// Coordinates use a 12×12 grid like the website's `NOTE_P` SVG icons.
enum KlarGlyph {
    case check
    case star
    case starOutline
    case warning
    case heart
}

struct KlarGlyphIcon: View {
    let glyph: KlarGlyph
    var size: CGFloat = 10
    var color: Color = .primary

    var body: some View {
        Canvas { ctx, canvasSize in
            let s = min(canvasSize.width, canvasSize.height)
            func pt(_ x: CGFloat, _ y: CGFloat) -> CGPoint {
                CGPoint(x: (x / 12.0) * s, y: (y / 12.0) * s)
            }
            let stroke = StrokeStyle(lineWidth: max(1.2, s * 0.15), lineCap: .round, lineJoin: .round)

            switch glyph {
            case .check:
                var p = Path()
                p.move(to: pt(2.4, 6.4))
                p.addLine(to: pt(5.0, 9.0))
                p.addLine(to: pt(9.8, 3.2))
                ctx.stroke(p, with: .color(color), style: stroke)

            case .star, .starOutline:
                var p = Path()
                let pts: [(CGFloat, CGFloat)] = [
                    (6, 1.2), (7.4, 4.3), (10.8, 4.6), (8.2, 6.9), (9.0, 10.4),
                    (6, 8.6), (3.0, 10.4), (3.8, 6.9), (1.2, 4.6), (4.6, 4.3)
                ]
                p.move(to: pt(pts[0].0, pts[0].1))
                for item in pts.dropFirst() { p.addLine(to: pt(item.0, item.1)) }
                p.closeSubpath()
                if glyph == .star {
                    ctx.fill(p, with: .color(color))
                } else {
                    ctx.stroke(p, with: .color(color), style: StrokeStyle(lineWidth: max(1.0, s * 0.11), lineJoin: .round))
                }

            case .warning:
                var tri = Path()
                tri.move(to: pt(6, 1.4))
                tri.addLine(to: pt(11.0, 10.4))
                tri.addLine(to: pt(1.0, 10.4))
                tri.closeSubpath()
                ctx.stroke(tri, with: .color(color), style: StrokeStyle(lineWidth: max(1.0, s * 0.12), lineJoin: .round))
                ctx.fill(Path(roundedRect: CGRect(x: s * 0.455, y: s * 0.38, width: s * 0.09, height: s * 0.28), cornerRadius: s * 0.045), with: .color(color))
                ctx.fill(Path(ellipseIn: CGRect(x: s * 0.45, y: s * 0.72, width: s * 0.10, height: s * 0.10)), with: .color(color))

            case .heart:
                var p = Path()
                p.move(to: pt(6, 10.2))
                p.addCurve(to: pt(1.4, 4.8), control1: pt(2.8, 8.2), control2: pt(1.4, 6.6))
                p.addCurve(to: pt(6.0, 3.4), control1: pt(1.4, 2.4), control2: pt(4.4, 1.6))
                p.addCurve(to: pt(10.6, 4.8), control1: pt(7.6, 1.6), control2: pt(10.6, 2.4))
                p.addCurve(to: pt(6.0, 10.2), control1: pt(10.6, 6.6), control2: pt(9.2, 8.2))
                p.closeSubpath()
                ctx.fill(p, with: .color(color))
            }
        }
        .frame(width: size, height: size)
        .accessibilityHidden(true)
    }
}
