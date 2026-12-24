import SwiftUI
import UIKit

// MARK: - Shared parts of the pages

struct PageTitle: View {
    let text: String
    var sub: String? = nil

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(text).font(.sles(32, .bold)).tracking(-1.2).foregroundStyle(SlesdraftsTheme.textPrimary).lineLimit(2).minimumScaleFactor(0.7)
            if let sub {
                Text(sub).font(.sles(15)).foregroundStyle(SlesdraftsTheme.textSecondary).lineSpacing(3).fixedSize(horizontal: false, vertical: true)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.horizontal, 4)
    }
}

struct GroupTitle: View {
    let text: String

    var body: some View { Text(text).font(.sles(15, .bold)).foregroundStyle(SlesdraftsTheme.textPrimary).multilineTextAlignment(.leading) }
}

struct StatTile: View {
    let label: String
    let value: String

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: 13, style: .continuous)
        VStack(alignment: .leading, spacing: 4) {
            Text(label).font(.sles(12.5)).foregroundStyle(SlesdraftsTheme.textSecondary)
            Text(value).font(.sles(20, .bold)).tracking(-0.5).monospacedDigit().foregroundStyle(SlesdraftsTheme.textPrimary)
        }
        .lineLimit(1)
        .minimumScaleFactor(0.7)
        .padding(12)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(shape.fill(SlesdraftsTheme.surface))
        .overlay(shape.strokeBorder(SlesdraftsTheme.hairline, lineWidth: 1))
    }
}

/// An option that is on or off, with one line on what it does.
struct SwitchLine: View {
    let title: String
    var text: String? = nil
    @Binding var isOn: Bool

    var body: some View {
        Toggle(isOn: $isOn) {
            VStack(alignment: .leading, spacing: 4) {
                Text(title).font(.sles(15, .bold)).foregroundStyle(SlesdraftsTheme.textPrimary)
                if let text { Text(text).font(.sles(13)).foregroundStyle(SlesdraftsTheme.textSecondary).fixedSize(horizontal: false, vertical: true) }
            }
            .multilineTextAlignment(.leading)
        }
        .toggleStyle(SlesToggleStyle())
    }
}

struct LinkRow: View {
    let glyph: Glyph
    let title: String
    let sub: String

    var body: some View {
        HStack(spacing: 12) {
            GlyphIcon(glyph: glyph, size: 20)
            VStack(alignment: .leading, spacing: 2) {
                GroupTitle(text: title)
                Text(sub).font(.sles(13)).foregroundStyle(SlesdraftsTheme.textSecondary).multilineTextAlignment(.leading)
            }
            Spacer(minLength: 0)
            GlyphIcon(glyph: .right, size: 16, color: SlesdraftsTheme.textSecondary)
        }
        .padding(14)
        .contentShape(Rectangle())
    }
}

/// A card that opens on a tap.
struct FoldCard<Content: View>: View {
    let glyph: Glyph
    let title: String
    let sub: String
    @State var open = false
    @ViewBuilder let content: () -> Content

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            Button { withAnimation(.easeOut(duration: 0.2)) { open.toggle() } } label: {
                HStack(spacing: 12) {
                    GlyphIcon(glyph: glyph, size: 20)
                    VStack(alignment: .leading, spacing: 2) {
                        GroupTitle(text: title)
                        Text(sub).font(.sles(13)).foregroundStyle(SlesdraftsTheme.textSecondary).multilineTextAlignment(.leading)
                    }
                    Spacer(minLength: 0)
                    GlyphIcon(glyph: .down, size: 18, color: SlesdraftsTheme.textSecondary).rotationEffect(.degrees(open ? 180 : 0))
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            if open { content() }
        }
        .slesCard(cornerRadius: 20, padding: 14)
    }
}

// MARK: - Settings

struct SettingsPage: View {
    @EnvironmentObject private var viewModel: SlengineViewModel
    @ObservedObject var accountService: AccountEloService
    @ObservedObject var wifiRelay: WiFiStreamRelayServer
    @Environment(\.slesEnglish) private var en
    var unfolded = false
    let open: (AppTab) -> Void

    @State private var choosesLanguage = false

    init(accountService: AccountEloService, wifiRelay: WiFiStreamRelayServer, unfolded: Bool = false, open: @escaping (AppTab) -> Void) {
        self.accountService = accountService
        self.wifiRelay = wifiRelay
        self.unfolded = unfolded
        self.open = open
    }

    /// Every change counts at once.
    private func setting<T>(_ path: WritableKeyPath<SlengineSettings, T>) -> Binding<T> {
        Binding(get: { viewModel.settings[keyPath: path] }, set: { viewModel.settings[keyPath: path] = $0; viewModel.applySettings() })
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            PageTitle(text: en ? L("Settings") : "Einstellungen")
            VStack(spacing: 0) {
                Button { open(.me) } label: {
                    LinkRow(glyph: .person, title: en ? L("Profile and favorites") : "Profil und Favoriten", sub: accountService.activeAccount?.name ?? (en ? L("Not connected yet") : "Noch nicht verbunden"))
                }
                Hairline()
                Button { open(.overlay) } label: { LinkRow(glyph: .layers, title: "Overlay", sub: viewModel.settings.overlay.style.name(english: en)) }
                Hairline()
                Button { choosesLanguage = true } label: {
                    LinkRow(glyph: .globe, title: en ? L("Language") : "Sprache", sub: SlesLang.all.first { $0.code == viewModel.settings.language }?.name ?? "English")
                }
            }
            .buttonStyle(.plain)
            .slesCard(cornerRadius: 20, padding: 0)

            FoldCard(glyph: .sliders, title: en ? L("Fine-tune") : "Genauer einstellen", sub: en ? L("Game data, what counts, ranks") : "Spieldaten, was zählt, Ränge", open: unfolded) { fineTune }
            RelayCard(wifiRelay: wifiRelay)
            FoldCard(glyph: .help, title: en ? L("Not working?") : "Klappt nicht?", sub: en ? L("Window is missing or disappears") : "Fenster fehlt oder verschwindet", open: unfolded) { help }
            VStack(spacing: 0) {
                Link(destination: URL(string: "https://slesdrafts.com")!) {
                    LinkRow(glyph: .link, title: "slesdrafts.com", sub: en ? L("Meta, plans and your ranked stats") : "Meta, Pläne und deine Ranked-Auswertung")
                }
                Hairline()
                HStack(spacing: 12) {
                    Text("Version \(Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "")").font(.sles(13)).foregroundStyle(SlesdraftsTheme.textSecondary)
                    Spacer(minLength: 0)
                }
                .padding(14)
            }
            .slesCard(cornerRadius: 20, padding: 0)
            VStack(alignment: .leading, spacing: 8) {
                Text(en
                     ? L("Unofficial fan content, not endorsed or approved by Supercell. You use this app at your own risk. Screen images are read on your phone only and never uploaded.")
                     : "Inoffizielles Fan-Projekt, nicht von Supercell unterstützt oder freigegeben. Du nutzt die App auf eigene Gefahr. Bildschirmbilder werden nur auf deinem Handy gelesen und nicht hochgeladen.")
                    .font(.sles(12.5))
                    .foregroundStyle(SlesdraftsTheme.textSecondary)
                    .lineSpacing(3)
                    .padding(.bottom, 8)
                GroupTitle(text: en ? L("Terms of use") : "Nutzungsbedingungen")
                TermsOfUse()
            }
            .padding(.horizontal, 4)
        }
        .sheet(isPresented: $choosesLanguage) { LanguageSheet(current: viewModel.settings.language, english: en) { viewModel.setLanguage($0) } }
    }

    private var fineTune: some View {
        VStack(alignment: .leading, spacing: 14) {
            Text(en ? L("Game data") : "Spieldaten").font(.sles(13, .bold)).foregroundStyle(SlesdraftsTheme.textPrimary)
            SlesSegmented(
                options: SlengineModelKind.allCases.map { $0.title(english: en) },
                selected: SlengineModelKind.allCases.firstIndex(of: viewModel.settings.model) ?? 0,
                height: 44
            ) { setting(\.model).wrappedValue = SlengineModelKind.allCases[$0] }
            SwitchLine(title: en ? L("Map strength") : "Map-Stärke", isOn: setting(\.factors.map))
            SwitchLine(title: en ? L("Counters") : "Konter", isOn: setting(\.factors.con))
            SwitchLine(title: en ? L("Synergies") : "Synergien", isOn: setting(\.factors.syn))
            SwitchLine(title: en ? L("Pick order") : "Pick-Reihenfolge", isOn: setting(\.factors.pick))
            SwitchLine(title: "Bans", isOn: setting(\.factors.ban))
            SwitchLine(title: en ? L("Last-pick risk") : "Last-Pick-Risiko", isOn: setting(\.factors.risk))
            Hairline()
            rank(en ? L("Our rank") : "Unser Rang", SlesdraftsTheme.blue, setting(\.rankBlue))
            rank(en ? L("Enemy rank") : "Rang der Gegner", SlesdraftsTheme.red, setting(\.rankRed))
            Hairline()
            SwitchLine(title: en ? L("Read tips aloud when live") : "Tipps live vorlesen", isOn: setting(\.voiceCallouts))
        }
    }

    /// 0 = any, 1..7 = Bronze, Silver, Gold, Diamond, Mythic, Legendary, Pro.
    private func rank(_ label: String, _ color: Color, _ value: Binding<Int>) -> some View {
        let names = en
            ? ["Any", "Bronze", "Silver", "Gold", "Diamond", "Mythic", "Legendary", "Pro"].map { L($0) }
            : ["Egal", "Bronze", "Silber", "Gold", "Diamant", "Mythisch", "Legendär", "Pro"]
        return VStack(alignment: .leading, spacing: 6) {
            Text(label).font(.sles(13, .bold)).foregroundStyle(color)
            HStack(spacing: 5) {
                ForEach(0..<8, id: \.self) { i in
                    let on = i == value.wrappedValue
                    let shape = RoundedRectangle(cornerRadius: 10, style: .continuous)
                    Button { value.wrappedValue = i } label: {
                        ZStack {
                            if i > 0, let icon = OfficialAssetLoader.shared.rankIcon(for: i) {
                                Image(uiImage: icon).resizable().interpolation(.high).scaledToFit().frame(width: 25, height: 25)
                            } else {
                                Text(names[i].count > 4 ? "–" : names[i]).font(.sles(10.5, .bold)).foregroundStyle(SlesdraftsTheme.textPrimary).lineLimit(1)
                            }
                        }
                        .frame(maxWidth: .infinity)
                        .frame(height: 38)
                        .background(shape.fill(on ? Color(hex: 0x2A2A2A) : SlesdraftsTheme.surfaceElevated))
                        .overlay(shape.strokeBorder(on ? SlesdraftsTheme.textPrimary : SlesdraftsTheme.hairline, lineWidth: 1))
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(names[i])
                    .accessibilityAddTraits(on ? .isSelected : [])
                }
            }
        }
    }

    private var help: some View {
        VStack(alignment: .leading, spacing: 12) {
            helpItem(
                en ? L("Window does not open") : "Fenster geht nicht auf",
                en ? L("Start live, then swipe home from the Slengine app. In the iOS settings, picture in picture has to be allowed: General, Picture in Picture.")
                    : "Live starten und dann aus der Slengine-App zum Homescreen wischen. In den iOS-Einstellungen muss Bild-in-Bild erlaubt sein: Allgemein, Bild-in-Bild."
            )
            helpItem(
                en ? L("Window is in the way") : "Fenster stört",
                en ? L("Drag it into another corner, pinch it smaller, or swipe it to the edge to put it aside.")
                    : "In eine andere Ecke ziehen, mit zwei Fingern kleiner machen oder an den Rand wischen zum Weglegen."
            )
            helpItem(
                en ? L("Draft is not detected") : "Draft wird nicht erkannt",
                en ? L("The window must not cover the picks for long. If it still does not work, reload the brawler pictures.")
                    : "Das Fenster darf die Picks nicht dauerhaft verdecken. Klappt es trotzdem nicht, die Brawler-Bilder neu laden."
            )
            Button { viewModel.refreshVisionCatalogs() } label: { ActionLabel(text: en ? L("Reload pictures") : "Bilder neu laden", glyph: .reload) }.buttonStyle(.plain)
        }
    }

    private func helpItem(_ title: String, _ text: String) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(title).font(.sles(14, .bold)).foregroundStyle(SlesdraftsTheme.textPrimary)
            Text(text).font(.sles(13)).foregroundStyle(SlesdraftsTheme.textSecondary).lineSpacing(2).fixedSize(horizontal: false, vertical: true)
        }
    }
}

struct LanguageSheet: View {
    let current: String
    let english: Bool
    let onSelect: (String) -> Void
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        SlesSheet(title: english ? L("Language") : "Sprache", done: english ? L("Done") : "Fertig") {
            ScrollView {
                VStack(spacing: 0) {
                    ForEach(SlesLang.all, id: \.code) { l in
                        let on = l.code == current
                        Button {
                            onSelect(l.code)
                            dismiss()
                        } label: {
                            HStack {
                                Text(l.name).font(.sles(16, on ? .bold : .medium)).foregroundStyle(SlesdraftsTheme.textPrimary)
                                Spacer(minLength: 0)
                                if on { GlyphIcon(glyph: .check, size: 18) }
                            }
                            .frame(height: 50)
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        Hairline()
                    }
                }
                .padding(.horizontal, 16)
            }
        }
    }
}

// MARK: - Once before the first use

struct TermsOfUse: View {
    @Environment(\.slesEnglish) private var en

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            ForEach(texts, id: \.self) {
                Text($0).font(.sles(13)).foregroundStyle(SlesdraftsTheme.textSecondary).lineSpacing(2).fixedSize(horizontal: false, vertical: true)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private var texts: [String] {
        en ? [
            L("Slengine is free. Suggestions can be wrong, and the app can stop working at any time."),
            L("You are responsible for following the rules of the game."),
            L("Statutory liability applies for intent, gross negligence, injury to life, body or health, and wherever the law requires it. Otherwise liability is excluded as far as the law allows."),
            L("If you are under 18, ask your parents first.")
        ] : [
            "Slengine ist kostenlos. Vorschläge können falsch sein, und die App kann jederzeit ausfallen.",
            "Du bist selbst dafür verantwortlich, dich an die Regeln des Spiels zu halten.",
            "Bei Vorsatz, grober Fahrlässigkeit, Verletzungen von Leben, Körper oder Gesundheit und wo das Gesetz es verlangt, gilt die gesetzliche Haftung. Im Übrigen ist die Haftung ausgeschlossen, soweit das Gesetz es erlaubt.",
            "Wenn du unter 18 bist, frag vorher deine Eltern."
        ]
    }
}

struct OwnRiskNotice: View {
    /// Raise it when the text changes: then everybody reads it again.
    static let version = 2
    static let key = "slengine.accepted.terms"

    @Environment(\.slesEnglish) private var en
    @State private var read = false
    @State private var terms = false
    let onAccept: () -> Void

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: 24, style: .continuous)
        ZStack {
            Color.black.opacity(0.75).ignoresSafeArea()
            VStack(alignment: .leading, spacing: 14) {
                Text(en ? L("Before you start") : "Bevor du startest").font(.sles(21, .heavy)).tracking(-0.3).foregroundStyle(SlesdraftsTheme.textPrimary)
                if terms {
                    TermsOfUse()
                } else {
                    Text(en ? L("Slengine is an unofficial fan project. Supercell has not allowed or approved this app.") : "Slengine ist ein inoffizielles Fan-Projekt. Supercell hat die App nicht erlaubt oder freigegeben.")
                        .font(.sles(15, .semibold))
                        .foregroundStyle(SlesdraftsTheme.textPrimary)
                    Text(en ? L("Using it may break the rules of the game and have consequences for your account.") : "Es ist nicht ausgeschlossen, dass die Nutzung gegen Spielregeln verstößt und Folgen für deinen Account hat.")
                        .font(.sles(15))
                        .foregroundStyle(SlesdraftsTheme.textSecondary)
                }
                Button { terms.toggle() } label: {
                    Text(terms ? (en ? L("Back") : "Zurück") : (en ? L("Terms of use") : "Nutzungsbedingungen")).font(.sles(14, .bold)).underline().foregroundStyle(SlesdraftsTheme.textPrimary).frame(minHeight: 44)
                }
                Button { read.toggle() } label: {
                    HStack(spacing: 12) {
                        let box = RoundedRectangle(cornerRadius: 7, style: .continuous)
                        ZStack { if read { GlyphIcon(glyph: .check, size: 16, color: .black) } }
                            .frame(width: 24, height: 24)
                            .background(box.fill(read ? SlesdraftsTheme.textPrimary : Color.clear))
                            .overlay(box.strokeBorder(read ? SlesdraftsTheme.textPrimary : SlesdraftsTheme.textMuted, lineWidth: 1.5))
                        Text(en ? L("I have read this and use Slengine at my own risk.") : "Ich habe das gelesen und nutze Slengine auf eigene Gefahr.")
                            .font(.sles(14, .semibold))
                            .foregroundStyle(SlesdraftsTheme.textPrimary)
                            .multilineTextAlignment(.leading)
                        Spacer(minLength: 0)
                    }
                    .contentShape(Rectangle())
                }
                .accessibilityAddTraits(read ? .isSelected : [])
                Button(action: onAccept) { ActionLabel(text: en ? L("Continue") : "Weiter", primary: true) }
                    .disabled(!read)
                    .opacity(read ? 1 : 0.35)
            }
            .buttonStyle(.plain)
            .fixedSize(horizontal: false, vertical: true)
            .padding(20)
            .background(shape.fill(SlesdraftsTheme.surface))
            .overlay(shape.strokeBorder(SlesdraftsTheme.hairlineStrong, lineWidth: 1))
            .frame(maxWidth: 440)
            .padding(16)
        }
        .accessibilityAddTraits(.isModal)
    }
}
