import SwiftUI
import UIKit

// Building blocks shared by all screens; same look as slesdrafts.com and the Android app.

extension Font {
    /// Inter like the website; falls back to the system font if the files are missing.
    static func sles(_ size: CGFloat, _ weight: Font.Weight = .medium) -> Font {
        let w: UIFont.Weight
        if weight == .black || weight == .heavy {
            w = .heavy
        } else if weight == .bold || weight == .semibold {
            w = .bold
        } else {
            w = .medium
        }
        return Font(OverlayFont.ui(size, w) as CTFont)
    }
}

private struct SlesEnglishKey: EnvironmentKey {
    static let defaultValue = false
}

private struct SlesNarrowKey: EnvironmentKey {
    static let defaultValue = false
}

extension EnvironmentValues {
    /// Very narrow phones (under 360 pt)
    var slesNarrow: Bool {
        get { self[SlesNarrowKey.self] }
        set { self[SlesNarrowKey.self] = newValue }
    }

    var slesEnglish: Bool {
        get { self[SlesEnglishKey.self] }
        set { self[SlesEnglishKey.self] = newValue }
    }
}

extension SlesdraftsTheme {
    static func sign(_ v: Double) -> Color {
        v > 0.0005 ? green : (v < -0.0005 ? red : textSecondary)
    }
}

// MARK: - Icons (SVG paths, no emoji and no system symbols)

/// Reads absolute SVG path data: M L H V C A Z.
enum SVGPath {
    private static var cache: [String: Path] = [:]

    @MainActor static func path(_ d: String) -> Path {
        if let p = cache[d] { return p }
        let p = parse(d)
        cache[d] = p
        return p
    }

    private static func parse(_ d: String) -> Path {
        var path = Path()
        var command: Character = "M"
        var numbers: [CGFloat] = []
        var current = CGPoint.zero
        var token = ""

        func flushToken() {
            if let v = Double(token) { numbers.append(CGFloat(v)) }
            token = ""
        }
        func run() {
            var n = numbers[...]
            func take(_ count: Int) -> [CGFloat]? {
                guard n.count >= count else { return nil }
                let part = Array(n.prefix(count))
                n = n.dropFirst(count)
                return part
            }
            switch command {
            case "M":
                if let a = take(2) { current = CGPoint(x: a[0], y: a[1]); path.move(to: current) }
                while let a = take(2) { current = CGPoint(x: a[0], y: a[1]); path.addLine(to: current) }
            case "L":
                while let a = take(2) { current = CGPoint(x: a[0], y: a[1]); path.addLine(to: current) }
            case "H":
                while let a = take(1) { current.x = a[0]; path.addLine(to: current) }
            case "V":
                while let a = take(1) { current.y = a[0]; path.addLine(to: current) }
            case "C":
                while let a = take(6) {
                    current = CGPoint(x: a[4], y: a[5])
                    path.addCurve(to: current, control1: CGPoint(x: a[0], y: a[1]), control2: CGPoint(x: a[2], y: a[3]))
                }
            case "A":
                while let a = take(7) {
                    let end = CGPoint(x: a[5], y: a[6])
                    addArc(&path, from: current, to: end, radius: a[0], large: a[3] != 0, sweep: a[4] != 0)
                    current = end
                }
            case "Z":
                path.closeSubpath()
            default:
                break
            }
            numbers = []
        }

        var started = false
        for ch in d {
            if ch.isLetter {
                flushToken()
                if started { run() }
                started = true
                command = ch
            } else if ch == " " || ch == "," {
                flushToken()
            } else if ch == "-" && !token.isEmpty {
                flushToken()
                token = "-"
            } else {
                token.append(ch)
            }
        }
        flushToken()
        run()
        return path
    }

    /// Circular arcs only (rx == ry), all our icons need no more.
    private static func addArc(_ path: inout Path, from p0: CGPoint, to p1: CGPoint, radius: CGFloat, large: Bool, sweep: Bool) {
        let dx = p1.x - p0.x
        let dy = p1.y - p0.y
        let dist = sqrt(dx * dx + dy * dy)
        guard dist > 0 else { return }
        let r = max(radius, dist / 2)
        let h = sqrt(max(0, r * r - dist * dist / 4))
        let side: CGFloat = (large == sweep) ? -1 : 1
        let center = CGPoint(
            x: (p0.x + p1.x) / 2 - side * h * dy / dist,
            y: (p0.y + p1.y) / 2 + side * h * dx / dist
        )
        let start = atan2(p0.y - center.y, p0.x - center.x)
        let end = atan2(p1.y - center.y, p1.x - center.x)
        path.addArc(center: center, radius: r, startAngle: .radians(Double(start)), endAngle: .radians(Double(end)), clockwise: !sweep)
    }
}

enum Glyph: String {
    case camera = "M4 8.5A2 2 0 0 1 6 6.5H8L9.5 4.5H14.5L16 6.5H18A2 2 0 0 1 20 8.5V17A2 2 0 0 1 18 19H6A2 2 0 0 1 4 17ZM12 9.4A3.1 3.1 0 1 0 12 15.6A3.1 3.1 0 1 0 12 9.4Z"
    case play = "M8 5.5L18 12L8 18.5Z"
    case stop = "M7 7H17V17H7Z"
    case reload = "M19 12A7 7 0 1 1 16.6 6.7M17 3.6V7.2H13.4"
    case undo = "M8.5 5L4.5 9L8.5 13M4.5 9H14A5 5 0 0 1 14 19H9"
    case history = "M12 7.5V12L15 14M4.5 12A7.5 7.5 0 1 0 7 6.4M4.5 4.5V8H8"
    case person = "M12 4.5A3.7 3.7 0 1 0 12 11.9A3.7 3.7 0 1 0 12 4.5ZM5 20C5.4 16.6 8.2 14.8 12 14.8C15.8 14.8 18.6 16.6 19 20"
    case sliders = "M4 8H12M18 8H20M4 16H6M12 16H20M15 5.7A2.3 2.3 0 1 0 15 10.3A2.3 2.3 0 1 0 15 5.7ZM9 13.7A2.3 2.3 0 1 0 9 18.3A2.3 2.3 0 1 0 9 13.7Z"
    case hand = "M8 13V6.5A1.4 1.4 0 0 1 10.8 6.5V11M10.8 11V5A1.4 1.4 0 0 1 13.6 5V11M13.6 11V6.5A1.4 1.4 0 0 1 16.4 6.5V12M16.4 12V9.5A1.3 1.3 0 0 1 19 9.5V14.5C19 18 16.6 20.5 13 20.5C10 20.5 8.6 19 7.3 17L4.8 13.2C4 11.9 5.8 10.8 6.8 12L8 13.4"
    case search = "M10.8 4.5A6.3 6.3 0 1 0 10.8 17.1A6.3 6.3 0 1 0 10.8 4.5ZM15.4 15.4L20 20"
    case right = "M9.5 6L15.5 12L9.5 18"
    case close = "M6 6L18 18M18 6L6 18"
    case share = "M12 15V4M8 7.5L12 3.8L16 7.5M5 13V18A2 2 0 0 0 7 20H17A2 2 0 0 0 19 18V13"
    case crown = "M4 8L8 11.5L12 5.5L16 11.5L20 8L18.3 18H5.7Z"
    case warn = "M12 4.5L21 19.5H3Z"
    case heart = "M12 19.5C6.5 15.8 4 13.2 4 9.8C4 6 8.6 4.2 12 7.5C15.4 4.2 20 6 20 9.8C20 13.2 17.5 15.8 12 19.5Z"
    case check = "M5 12.5L10 17.5L19 7"
    case window = "M4 6H20V18H4ZM12 12H18V16H12Z"
    case lock = "M6.5 11H17.5V19H6.5ZM9 11V8A3 3 0 0 1 15 8V11"
    case layers = "M12 4L20.5 8.5L12 13L3.5 8.5ZM4 12.5L12 16.8L20 12.5M4 16.3L12 20.6L20 16.3"
    case down = "M6 9.5L12 15.5L18 9.5"
    case trash = "M5 7H19M9.5 7V4.5H14.5V7M7 7L7.8 19.5H16.2L17 7"
    case swords = "M9.2 14.8L20 4H16.6L7 13.6M14.8 14.8L4 4H7.4L17 13.6M5 12.6L11.4 19M7.2 16.8L4 20M19 12.6L12.6 19M16.8 16.8L20 20"
    case plus = "M12 5V19M5 12H19"
    case globe = "M12 4A8 8 0 1 0 12 20A8 8 0 1 0 12 4ZM4 12H20M12 4C8.6 8.4 8.6 15.6 12 20M12 4C15.4 8.4 15.4 15.6 12 20"
    case help = "M12 4A8 8 0 1 0 12 20A8 8 0 1 0 12 4ZM9.6 9.8A2.4 2.4 0 1 1 13.2 11.9C12.3 12.4 12 12.8 12 13.6M12 16.4V16.5"
    case link = "M9.5 14.5L14.5 9.5M11 7L13 5A4 4 0 0 1 19 11L17 13M13 17L11 19A4 4 0 0 1 5 13L7 11"
    case ban = "M12 4A8 8 0 1 0 12 20A8 8 0 1 0 12 4ZM6.4 6.4L17.6 17.6"
    case viewCards = "M4 4H10.5V20H4ZM14 6.5H16A1.5 1.5 0 0 1 17.5 8V18.5H14M20.5 10V17"
    case viewTree = "M4.5 12C12.5 12 9.5 5 18.5 5M4.5 12C12.5 12 9.5 19 18.5 19M4.5 12H18.5"
    case viewDuels = "M4 4H7L18 15M20 4H17L6 15M3.5 14.5L9.5 20.5M20.5 14.5L14.5 20.5M6.5 17.5L4 20M17.5 17.5L20 20"

    var filled: Bool {
        switch self {
        case .play, .stop, .crown, .warn, .heart: return true
        default: return false
        }
    }
}

struct GlyphIcon: View {
    let glyph: Glyph
    var size: CGFloat = 20
    var color: Color = SlesdraftsTheme.textPrimary

    var body: some View {
        let path = SVGPath.path(glyph.rawValue)
        Canvas { ctx, box in
            ctx.scaleBy(x: box.width / 24, y: box.width / 24)
            if glyph.filled {
                ctx.fill(path, with: .color(color))
            } else {
                ctx.stroke(path, with: .color(color), style: StrokeStyle(lineWidth: 2, lineCap: .round, lineJoin: .round))
            }
        }
        .frame(width: size, height: size)
        .accessibilityHidden(true)
    }
}

/// Grade in a small square; the solid colour only for the best grades (website `NOTE_P`).
struct PickGradeVectorIcon: View {
    let grade: PickGrade
    var size: CGFloat = 18

    private var data: (d: String, stroked: Bool) {
        switch grade {
        case .brill: return ("M6 1.8L10 6L6 10.2L2 6Z", false)
        case .best: return ("M6 1.5L7.3 4.4L10.5 4.7L8.1 6.8L8.9 10.1L6 8.3L3.1 10.1L3.9 6.8L1.5 4.7L4.7 4.4Z", false)
        case .gut: return ("M6 2.2L9.8 6.4L7.4 6.4L7.4 9.8L4.6 9.8L4.6 6.4L2.2 6.4Z", false)
        case .komf: return ("M6 9.8C3.2 8 2 6.7 2 5C2 3.1 4.3 2.2 6 3.8C7.7 2.2 10 3.1 10 5C10 6.7 8.8 8 6 9.8Z", false)
        case .ok: return ("M3 6L9 6", true)
        case .ung: return ("M6 9.8L9.8 5.6L7.4 5.6L7.4 2.2L4.6 2.2L4.6 5.6L2.2 5.6Z", false)
        case .fehl: return ("M3.2 3.2L8.8 8.8M8.8 3.2L3.2 8.8", true)
        case .patz: return ("M6 2.4L6 6.6M6 9.3L6 9.4", true)
        }
    }

    var body: some View {
        let color = Color(hex: grade.colorHex)
        let solid = grade == .brill || grade == .best
        let ink = solid ? Color.black : color
        let item = data
        let path = SVGPath.path(item.d)
        Canvas { ctx, box in
            let s = box.width * 0.78 / 12
            ctx.translateBy(x: box.width * 0.11, y: box.width * 0.11)
            ctx.scaleBy(x: s, y: s)
            if item.stroked {
                ctx.stroke(path, with: .color(ink), style: StrokeStyle(lineWidth: 2, lineCap: .round))
            } else {
                ctx.fill(path, with: .color(ink))
            }
        }
        .frame(width: size, height: size)
        .background(solid ? color : color.opacity(0.18))
        .clipShape(RoundedRectangle(cornerRadius: size * 0.3, style: .continuous))
        .accessibilityLabel(grade.label())
    }
}

// MARK: - Surfaces, text, buttons

/// Website logo: white S on black with the coloured ring.
struct SlesLogo: View {
    var size: CGFloat = 32

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: size * 0.28, style: .continuous)
        let ring = AngularGradient(
            colors: [0x3ECF8E, 0x5B9DFF, 0xA78BFA, 0xFB923C, 0xFF6B81, 0x3ECF8E].map { Color(hex: $0) },
            center: .center
        )
        Text("S")
            .font(.sles(size * 0.53, .heavy))
            .foregroundStyle(Color.white)
            .frame(width: size, height: size)
            .background(shape.fill(Color.black))
            .overlay(shape.strokeBorder(ring, lineWidth: 1.6))
            .accessibilityHidden(true)
    }
}

extension Int {
    /// 9400 → "9.400" / "9,400", by the language of the app and not of the device.
    func grouped(_ english: Bool) -> String { formatted(.number.locale(Locale(identifier: english ? "en_US" : "de_DE"))) }
}

struct Hairline: View {
    var body: some View {
        Rectangle().fill(SlesdraftsTheme.hairline).frame(height: 1)
    }
}

struct Caps: View {
    let text: String
    var color: Color = SlesdraftsTheme.textMuted

    var body: some View {
        Text(text.uppercased())
            .font(.sles(11, .bold))
            .tracking(1.4)
            .foregroundStyle(color)
            .lineLimit(1)
            .minimumScaleFactor(0.75)
    }
}

/// The look of a big button, also used as label for pickers and share links.
struct ActionLabel: View {
    let text: String
    var glyph: Glyph? = nil
    var primary = false
    var height: CGFloat = 48

    var body: some View {
        let ink = primary ? Color.black : SlesdraftsTheme.textPrimary
        let shape = RoundedRectangle(cornerRadius: 14, style: .continuous)
        HStack(spacing: 9) {
            if let glyph { GlyphIcon(glyph: glyph, size: 18, color: ink) }
            Text(text).font(.sles(14.5, .bold)).foregroundStyle(ink).lineLimit(1).minimumScaleFactor(0.8)
        }
        .padding(.horizontal, 12)
        .frame(maxWidth: .infinity)
        .frame(height: height)
        .background(shape.fill(primary ? SlesdraftsTheme.textPrimary : SlesdraftsTheme.surfaceElevated))
        .overlay(shape.strokeBorder(primary ? Color.clear : SlesdraftsTheme.hairlineStrong, lineWidth: 1))
        .contentShape(shape)
    }
}

struct SquareLabel: View {
    let glyph: Glyph
    var white = false
    var tint: Color? = nil
    var size: CGFloat = 40
    var round = false

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: round ? size / 2 : 12, style: .continuous)
        GlyphIcon(glyph: glyph, size: size * 0.46, color: tint ?? (white ? Color.black : SlesdraftsTheme.textPrimary))
            .frame(width: size, height: size)
            .background(shape.fill(white ? SlesdraftsTheme.textPrimary : SlesdraftsTheme.surfaceElevated))
            .overlay(shape.strokeBorder(white ? Color.clear : SlesdraftsTheme.hairline, lineWidth: 1))
            .contentShape(shape)
    }
}

struct SlesSegmented: View {
    let options: [String]
    let selected: Int
    var height: CGFloat = 40
    let onSelect: (Int) -> Void

    var body: some View {
        HStack(spacing: 2) {
            ForEach(options.indices, id: \.self) { i in
                Button { onSelect(i) } label: {
                    Text(options[i])
                        .font(.sles(13, .bold))
                        .foregroundStyle(i == selected ? SlesdraftsTheme.textPrimary : SlesdraftsTheme.textMuted)
                        .lineLimit(1)
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                        .background(RoundedRectangle(cornerRadius: 9, style: .continuous).fill(i == selected ? Color(hex: 0x2A2A2A) : Color.clear))
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
            }
        }
        .padding(4)
        .frame(height: height)
        .overlay(RoundedRectangle(cornerRadius: 13, style: .continuous).strokeBorder(SlesdraftsTheme.hairlineStrong, lineWidth: 1))
    }
}

struct SlesPill: View {
    let text: String
    let selected: Bool
    var image: UIImage? = nil
    let action: () -> Void

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: 11, style: .continuous)
        Button(action: action) {
            HStack(spacing: 6) {
                if let image {
                    Image(uiImage: image).resizable().interpolation(.high).scaledToFit().frame(width: 16, height: 16)
                }
                Text(text).font(.sles(12.5, .bold)).foregroundStyle(selected ? Color.black : SlesdraftsTheme.textPrimary).lineLimit(1)
            }
            .padding(.horizontal, 11)
            .frame(minHeight: 38)
            .background(shape.fill(selected ? SlesdraftsTheme.textPrimary : SlesdraftsTheme.surfaceElevated))
            .overlay(shape.strokeBorder(selected ? Color.clear : SlesdraftsTheme.hairline, lineWidth: 1))
        }
        .buttonStyle(.plain)
    }
}

/// White/black switch like on the website (never coloured).
struct SlesToggleStyle: ToggleStyle {
    func makeBody(configuration: Configuration) -> some View {
        Button { configuration.isOn.toggle() } label: {
            HStack(spacing: 12) {
                configuration.label.frame(maxWidth: .infinity, alignment: .leading)
                Capsule()
                    .fill(configuration.isOn ? SlesdraftsTheme.textPrimary : Color(hex: 0x2A2A2A))
                    .frame(width: 44, height: 26)
                    .overlay(alignment: configuration.isOn ? .trailing : .leading) {
                        Circle().fill(configuration.isOn ? Color.black : SlesdraftsTheme.textSecondary).frame(width: 20, height: 20).padding(3)
                    }
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(configuration.isOn ? .isSelected : [])
    }
}

/// Square portrait as wide as its place.
struct BrawlerTile: View {
    let key: String
    var corner: CGFloat = 18
    var border: Color = SlesdraftsTheme.hairline
    var borderWidth: CGFloat = 1

    var body: some View {
        Color.clear
            .aspectRatio(1, contentMode: .fit)
            .overlay {
                GeometryReader { geo in
                    BrawlerPortraitView(brawlerKey: key, size: geo.size.width, cornerRadius: corner, borderColor: border, borderWidth: borderWidth)
                }
            }
    }
}

struct BannedPortrait: View {
    let key: String
    var size: CGFloat = 30

    var body: some View {
        BrawlerPortraitView(brawlerKey: key, size: size, cornerRadius: size * 0.3, borderColor: SlesdraftsTheme.hairline)
            .overlay(Color.black.opacity(0.35).clipShape(RoundedRectangle(cornerRadius: size * 0.3, style: .continuous)))
            .overlay {
                Path { p in
                    p.move(to: CGPoint(x: size * 0.12, y: size * 0.88))
                    p.addLine(to: CGPoint(x: size * 0.88, y: size * 0.12))
                }
                .stroke(SlesdraftsTheme.red, style: StrokeStyle(lineWidth: 2, lineCap: .round))
            }
    }
}

struct DashedBox: View {
    var color: Color = SlesdraftsTheme.hairlineStrong
    var corner: CGFloat = 18

    var body: some View {
        RoundedRectangle(cornerRadius: corner, style: .continuous)
            .strokeBorder(color, style: StrokeStyle(lineWidth: 1, dash: [4, 3]))
            .contentShape(Rectangle())
    }
}
