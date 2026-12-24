import SwiftUI

/// How the floating window looks and behaves, each choice shown by the real drawing.
struct OverlayPage: View {
    @EnvironmentObject private var viewModel: SlengineViewModel
    @ObservedObject var pipController: FloatingPiPController
    @ObservedObject var screenshotWatcher: BackgroundScreenshotWatcher
    @Environment(\.slesEnglish) private var en

    /// Starts on another part (pictures for checking).
    @State var part = 0
    @State private var moment = 1
    /// The draft goes on by itself until a moment is chosen by hand.
    @State private var held = false
    @State private var showsStrip = false

    private static let scenes = ["ban", "pick", "rated"]

    private var look: OverlayLook { viewModel.settings.overlay }

    private func change(_ edit: (inout OverlayLook) -> Void) {
        edit(&viewModel.settings.overlay)
        viewModel.applyOverlay()
    }

    private func bind<T>(_ path: WritableKeyPath<OverlayLook, T>) -> Binding<T> {
        Binding(get: { look[keyPath: path] }, set: { v in change { $0[keyPath: path] = v } })
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            PageTitle(text: en ? L("Your overlay") : "Dein Overlay", sub: en ? L("This is how it lies over the game.") : "So liegt es über dem Spiel.")
            VStack(spacing: 10) {
                OverlayPicture(look: look, compact: pipController.isCompactMode, scene: Self.scenes[moment], strip: showsStrip, room: 0.92)
                    .frame(height: 210)
                    .clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
                    .overlay(RoundedRectangle(cornerRadius: 18, style: .continuous).strokeBorder(SlesdraftsTheme.hairlineStrong, lineWidth: 1))
                SlesSegmented(options: [en ? L("Ban phase") : "Ban-Phase", en ? L("Your pick") : "Dein Pick", en ? L("Rating") : "Bewertung"], selected: showsStrip ? -1 : moment) {
                    show($0)
                }
            }
            Button { pipController.togglePiP() } label: {
                ActionLabel(
                    text: pipController.isPiPActive ? (en ? L("Close window") : "Fenster schließen") : (en ? L("Open over the game") : "Über dem Spiel öffnen"),
                    glyph: pipController.isPiPActive ? .close : .window
                )
            }
            .buttonStyle(.plain)
            tabs
            switch part {
            case 0: styles
            case 1: display
            default: behavior
            }
        }
        .task {
            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 3_600_000_000)
                if !held && !look.reduceMotion && !Task.isCancelled { moment = (moment + 1) % Self.scenes.count }
            }
        }
    }

    private func show(_ i: Int) {
        moment = i
        held = true
        showsStrip = false
    }

    /// The three parts of the page; quieter than the switch below the picture.
    private var tabs: some View {
        HStack(spacing: 0) {
            ForEach(Array([en ? L("Style") : "Stil", en ? L("Display") : "Anzeige", en ? L("Behavior") : "Verhalten"].enumerated()), id: \.offset) { i, name in
                let on = i == part
                Button {
                    part = i
                    showsStrip = false
                } label: {
                    Text(name)
                        .font(.sles(16, .bold))
                        .foregroundStyle(on ? SlesdraftsTheme.textPrimary : SlesdraftsTheme.textSecondary)
                        .lineLimit(1)
                        .frame(maxWidth: .infinity)
                        .frame(height: 48)
                        .overlay(alignment: .bottom) { if on { Rectangle().fill(SlesdraftsTheme.textPrimary).frame(height: 2) } }
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityAddTraits(on ? .isSelected : [])
            }
        }
        .background(alignment: .bottom) { Hairline() }
    }

    // MARK: Style

    private var styles: some View {
        LazyVGrid(columns: [GridItem(.flexible(), spacing: 10), GridItem(.flexible(), spacing: 10)], spacing: 10) {
            ForEach(OverlayStyle.allCases, id: \.self) { s in
                ChoiceCard(title: s.name(english: en), sub: s.purpose(english: en), selected: s == look.style) {
                    OverlayPicture(look: with { $0.style = s }, compact: pipController.isCompactMode, scene: "pick", room: 0.94).frame(height: 104)
                } action: {
                    change { $0.style = s }
                    showsStrip = false
                }
            }
        }
    }

    private func with(_ edit: (inout OverlayLook) -> Void) -> OverlayLook {
        var l = look
        edit(&l)
        return l
    }

    // MARK: Display

    @ViewBuilder private var display: some View {
        if look.style == .classic {
            group(en ? L("Size") : "Größe") {
                HStack(spacing: 10) {
                    ForEach([false, true], id: \.self) { compact in
                        ChoiceCard(title: compact ? (en ? L("Compact") : "Kompakt") : (en ? L("Full") : "Voll"), selected: pipController.isCompactMode == compact) {
                            OverlayPicture(look: look, compact: compact, scene: "pick", room: 0.94).frame(height: 104)
                        } action: { pipController.isCompactMode = compact }
                    }
                }
            }
        } else {
            if look.style == .cards {
                group(en ? L("View") : "Ansicht") {
                    HStack(spacing: 8) {
                        view(0, .viewCards, en ? L("Suggestions") : "Vorschläge")
                        view(1, .viewTree, en ? L("What's next") : "Wie es weitergeht")
                        view(2, .viewDuels, en ? L("Matchups") : "Duelle")
                    }
                }
            }
            group(en ? L("Suggestions") : "Vorschläge") {
                HStack(spacing: 8) {
                    picture(en ? L("Flat") : "Flach", figures: false, mix: false)
                    picture("Mix", figures: true, mix: true)
                    picture("3D", figures: true, mix: false)
                }
                SwitchLine(
                    title: en ? L("Brawler colors") : "Brawler-Farben",
                    text: en ? L("Every brawler gets a frame in its own color.") : "Jeder Brawler bekommt seine eigene Farbe als Rahmen.",
                    isOn: bind(\.colors)
                )
                .slesCard(cornerRadius: 18, padding: 14)
            }
            group(en ? L("Brawler names") : "Brawler-Namen") {
                HStack(spacing: 10) {
                    ForEach([true, false], id: \.self) { names in
                        ChoiceCard(title: names ? (en ? L("With names") : "Mit Namen") : (en ? L("Without names") : "Ohne Namen"), selected: look.names == names) {
                            OverlayPicture(look: with { $0.names = names }, compact: false, scene: "pick", room: 0.94).frame(height: 104)
                        } action: { change { $0.names = names } }
                    }
                }
            }
        }
    }

    private func group<C: View>(_ title: String, @ViewBuilder _ content: () -> C) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            GroupTitle(text: title).padding(.leading, 4).padding(.top, 4)
            content()
        }
    }

    private func picture(_ title: String, figures: Bool, mix: Bool) -> some View {
        ChoiceCard(title: title, selected: look.figures == figures && (!figures || look.mix == mix)) {
            OverlayPicture(look: with { $0.figures = figures; $0.mix = mix }, compact: false, scene: "pick", room: 0.94).frame(height: 84)
        } action: {
            change {
                $0.figures = figures
                $0.mix = mix
            }
        }
    }

    private func view(_ i: Int, _ glyph: Glyph, _ name: String) -> some View {
        let on = look.card == i
        let shape = RoundedRectangle(cornerRadius: 14, style: .continuous)
        return Button { change { $0.card = i } } label: {
            VStack(spacing: 7) {
                GlyphIcon(glyph: glyph, size: 22, color: on ? SlesdraftsTheme.textPrimary : SlesdraftsTheme.textSecondary)
                Text(name).font(.sles(12.5, .bold)).foregroundStyle(on ? SlesdraftsTheme.textPrimary : SlesdraftsTheme.textSecondary).lineLimit(1).minimumScaleFactor(0.75)
            }
            .padding(.horizontal, 6)
            .frame(maxWidth: .infinity)
            .frame(height: 74)
            .background(shape.fill(SlesdraftsTheme.surface))
            .overlay(shape.strokeBorder(on ? SlesdraftsTheme.textPrimary : SlesdraftsTheme.hairline, lineWidth: on ? 2 : 1))
            .contentShape(shape)
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(on ? .isSelected : [])
    }

    // MARK: Behavior

    private var behavior: some View {
        VStack(alignment: .leading, spacing: 16) {
            if look.style != .classic {
                SwitchLine(
                    title: en ? L("Message after each pick") : "Meldung nach jedem Pick",
                    text: en ? L("Says at once how good the pick was.") : "Sagt sofort, wie gut der Pick war.",
                    isOn: Binding(get: { look.pickMessage }, set: { v in
                        change { $0.pickMessage = v }
                        show(2)
                    })
                )
                Hairline()
                SwitchLine(
                    title: en ? L("Small during the match") : "Im Match klein",
                    text: en ? L("After the draft only a thin strip stays. iOS does not let apps hide the window.") : "Nach dem Draft bleibt nur ein schmaler Streifen. Ganz ausblenden lässt iOS nicht zu.",
                    isOn: Binding(get: { look.slimInMatch }, set: { v in
                        change { $0.slimInMatch = v }
                        held = true
                        showsStrip = v
                    })
                )
                Hairline()
            }
            SwitchLine(
                title: en ? L("Reduced animations") : "Reduzierte Animationen",
                text: en ? L("For slow devices: the window changes at once, without transitions.") : "Für langsame Geräte: Das Fenster wechselt sofort, ohne Übergänge.",
                isOn: bind(\.reduceMotion)
            )
            Hairline()
            // Discord owns the screen broadcast, Slengine reads screenshots.
            SwitchLine(
                title: en ? L("Discord mode") : "Discord-Modus",
                text: en ? L("Discord streams, Slengine reads your screenshots: one per pick.") : "Discord streamt, die Slengine liest deine Screenshots: einer pro Zug.",
                isOn: Binding(get: { viewModel.isDiscordModeEnabled }, set: { viewModel.setDiscordMode($0) })
            )
            if viewModel.isDiscordModeEnabled && (screenshotWatcher.authStatus == .denied || screenshotWatcher.authStatus == .restricted) {
                missing(en ? L("Photo access is missing.") : "Der Foto-Zugriff fehlt.")
            }
            if viewModel.notificationStatus == .denied { missing(en ? L("Notifications are off.") : "Mitteilungen sind aus.") }
        }
        .slesCard(cornerRadius: 20, padding: 16)
    }

    private func missing(_ text: String) -> some View {
        HStack(spacing: 8) {
            GlyphIcon(glyph: .warn, size: 14, color: SlesdraftsTheme.yellow)
            Text(text).font(.sles(13)).foregroundStyle(SlesdraftsTheme.textSecondary)
            Spacer(minLength: 0)
            Button(en ? L("Settings") : "Einstellungen") {
                if let url = URL(string: UIApplication.openSettingsURLString) { UIApplication.shared.open(url) }
            }
            .font(.sles(13, .bold))
            .foregroundStyle(SlesdraftsTheme.textPrimary)
            .buttonStyle(.plain)
        }
    }
}

/// The window as it is drawn in the game, in the middle of a dark field.
struct OverlayPicture: View {
    let look: OverlayLook
    var compact = false
    let scene: String
    var strip = false
    /// Share of the field that the window may fill.
    var room: CGFloat = 0.9
    @Environment(\.slesEnglish) private var en
    @ObservedObject private var cache = BrawlerPortraitCache.shared

    var body: some View {
        let shown = scene == "rated" && !look.pickMessage ? "pick" : scene
        let image = strip ? HudPicture.strip(english: en) : HudPicture.image(look, scene: shown, english: en, compact: compact)
        GeometryReader { geo in
            let fit = min(geo.size.width * room / image.size.width, geo.size.height * room / image.size.height, 1.4)
            Image(uiImage: image)
                .resizable()
                .interpolation(.high)
                .frame(width: image.size.width * fit, height: image.size.height * fit)
                .clipShape(RoundedRectangle(cornerRadius: 12 * min(1, fit), style: .continuous))
                .position(x: geo.size.width / 2, y: geo.size.height / 2)
        }
        .background(SlesdraftsTheme.surfaceElevated)
        .accessibilityHidden(true)
    }
}

/// A picture to choose, with its name and whether it is on.
private struct ChoiceCard<Picture: View>: View {
    let title: String
    var sub: String? = nil
    let selected: Bool
    @ViewBuilder let picture: () -> Picture
    let action: () -> Void

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: 18, style: .continuous)
        Button(action: action) {
            VStack(alignment: .leading, spacing: 10) {
                picture().clipShape(RoundedRectangle(cornerRadius: 11, style: .continuous))
                HStack(spacing: 6) {
                    VStack(alignment: .leading, spacing: 5) {
                        Text(title).font(.sles(14.5, .bold)).foregroundStyle(SlesdraftsTheme.textPrimary)
                        if let sub { Text(sub).font(.sles(12.5)).foregroundStyle(SlesdraftsTheme.textSecondary) }
                    }
                    .lineLimit(1)
                    .minimumScaleFactor(0.8)
                    Spacer(minLength: 0)
                    ZStack { if selected { GlyphIcon(glyph: .check, size: 13, color: .black) } }
                        .frame(width: 20, height: 20)
                        .background(Circle().fill(selected ? SlesdraftsTheme.textPrimary : Color.clear))
                        .overlay(Circle().strokeBorder(selected ? SlesdraftsTheme.textPrimary : SlesdraftsTheme.hairlineStrong, lineWidth: 1.5))
                }
                .padding(.horizontal, 4)
                .padding(.bottom, 4)
            }
            .padding(8)
            .background(shape.fill(SlesdraftsTheme.surface))
            .overlay(shape.strokeBorder(selected ? SlesdraftsTheme.textPrimary : SlesdraftsTheme.hairline, lineWidth: selected ? 2 : 1))
            .contentShape(shape)
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(selected ? .isSelected : [])
    }
}
