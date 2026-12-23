import Photos
import ReplayKit
import SwiftUI
import UIKit

/// Wraps Apple's `RPSystemBroadcastPickerView` so a full-width custom Slesdrafts button
/// triggers the native ReplayKit broadcast sheet in a single tap.
/// `preferredExtension` is dynamically built from `Bundle.main.bundleIdentifier` + `.SlengineBroadcast`
/// so SideStore / AltStore bundle ID re-signing works automatically.
struct ReplayKitBroadcastButtonOverlay: UIViewRepresentable {
    let preferredExtension: String

    func makeUIView(context: Context) -> BroadcastPickerContainerView {
        let container = BroadcastPickerContainerView()
        container.configure(preferredExtension: preferredExtension)
        return container
    }

    func updateUIView(_ uiView: BroadcastPickerContainerView, context: Context) {
        uiView.configure(preferredExtension: preferredExtension)
    }
}

final class BroadcastPickerContainerView: UIView {
    private let picker = RPSystemBroadcastPickerView(frame: .zero)

    override init(frame: CGRect) {
        super.init(frame: frame)
        backgroundColor = .clear
        picker.showsMicrophoneButton = false
        picker.backgroundColor = .clear
        picker.alpha = 0.02
        picker.translatesAutoresizingMaskIntoConstraints = false
        addSubview(picker)

        NSLayoutConstraint.activate([
            picker.leadingAnchor.constraint(equalTo: leadingAnchor),
            picker.trailingAnchor.constraint(equalTo: trailingAnchor),
            picker.topAnchor.constraint(equalTo: topAnchor),
            picker.bottomAnchor.constraint(equalTo: bottomAnchor)
        ])
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    func configure(preferredExtension: String) {
        picker.preferredExtension = preferredExtension
        for subview in picker.subviews {
            if let button = subview as? UIButton {
                button.setImage(nil, for: .normal)
                button.setTitle(nil, for: .normal)
                button.backgroundColor = .clear
                button.frame = bounds
                button.autoresizingMask = [.flexibleWidth, .flexibleHeight]
            }
        }
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        for subview in picker.subviews {
            if let button = subview as? UIButton {
                button.frame = bounds
            }
        }
    }
}

/// Floating window plus the two ways to stream on Discord at the same time.
/// The preview has to stay on screen: iOS only allows picture in picture from a visible layer.
struct BroadcastControlCard: View {
    @EnvironmentObject private var viewModel: SlengineViewModel
    @ObservedObject var pipController: FloatingPiPController
    @ObservedObject var screenshotWatcher: BackgroundScreenshotWatcher
    @ObservedObject var wifiRelay: WiFiStreamRelayServer
    @Environment(\.slesEnglish) private var en

    @State private var copied = ""
    @State private var revealRelayIP = false

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack(spacing: 8) {
                Text(en ? L("Floating window") : "Schwebefenster").font(.sles(16, .bold)).foregroundStyle(SlesdraftsTheme.textPrimary).lineLimit(1).minimumScaleFactor(0.7)
                Spacer(minLength: 8)
                SlesSegmented(options: [en ? L("Full") : "Voll", en ? L("Compact") : "Kompakt"], selected: pipController.isCompactMode ? 1 : 0, height: 36) {
                    pipController.isCompactMode = $0 == 1
                }
                .frame(width: 168)
            }
            PiPDisplayLayerHostView(displayLayer: pipController.displayLayer)
                .aspectRatio(pipController.isCompactMode ? (800.0 / 310.0) : (800.0 / 540.0), contentMode: .fit)
                .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).strokeBorder(SlesdraftsTheme.hairline, lineWidth: 1))
                .frame(maxHeight: pipController.isCompactMode ? 200 : 330)
                .frame(maxWidth: .infinity)
                .animation(.easeOut(duration: 0.2), value: pipController.isCompactMode)
            Button { pipController.togglePiP() } label: {
                ActionLabel(
                    text: pipController.isPiPActive ? (en ? L("Close window") : "Fenster schließen") : (en ? L("Open over the game") : "Über dem Spiel öffnen"),
                    glyph: pipController.isPiPActive ? .close : .window
                )
            }
            .buttonStyle(.plain)

            Hairline()
            Caps(text: en ? L("Streaming on Discord") : "Mit Discord streamen")
            discordRow
            Hairline()
            relayRow

            if viewModel.notificationStatus == .denied {
                Hairline()
                settingsLine(en ? L("Notifications are off.") : "Mitteilungen sind aus.")
            }
        }
        .slesCard(cornerRadius: 22, padding: 14)
    }

    private func toggle(_ title: String, _ text: String, _ binding: Binding<Bool>) -> some View {
        Toggle(isOn: binding) {
            VStack(alignment: .leading, spacing: 2) {
                Text(title).font(.sles(15, .bold)).foregroundStyle(SlesdraftsTheme.textPrimary)
                Text(text).font(.sles(12.5)).foregroundStyle(SlesdraftsTheme.textMuted).fixedSize(horizontal: false, vertical: true)
            }
        }
        .toggleStyle(SlesToggleStyle())
    }

    private func settingsLine(_ text: String) -> some View {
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

    // Discord owns the screen broadcast, Slengine reads screenshots.
    @ViewBuilder private var discordRow: some View {
        toggle(
            en ? L("Discord mode") : "Discord-Modus",
            en ? L("Discord streams, Slengine reads your screenshots: one per pick.") : "Discord streamt, die Slengine liest deine Screenshots: einer pro Zug.",
            Binding(get: { viewModel.isDiscordModeEnabled }, set: { viewModel.setDiscordMode($0) })
        )
        if viewModel.isDiscordModeEnabled && (screenshotWatcher.authStatus == .denied || screenshotWatcher.authStatus == .restricted) {
            settingsLine(en ? L("Photo access is missing.") : "Der Foto-Zugriff fehlt.")
        }
    }

    // Slengine keeps the broadcast and sends the picture to a browser on the PC.
    @ViewBuilder private var relayRow: some View {
        toggle(
            en ? L("Mirror to PC") : "Auf den PC spiegeln",
            en ? L("Stays live and shows your screen in the PC browser, for Discord or OBS.") : "Bleibt live und zeigt dein Bild im PC-Browser, für Discord oder OBS.",
            Binding(get: { viewModel.isWiFiRelayEnabled }, set: { viewModel.setWiFiRelay($0) })
        )
        if viewModel.isWiFiRelayEnabled {
            HStack(spacing: 8) {
                VStack(alignment: .leading, spacing: 3) {
                    Text(displayedRelayAddress).font(.sles(13, .bold)).foregroundStyle(SlesdraftsTheme.textPrimary).lineLimit(1).minimumScaleFactor(0.7)
                    Text(relayStatusLine)
                        .font(.sles(12))
                        .foregroundStyle(wifiRelay.isReceivingFrames ? SlesdraftsTheme.green : SlesdraftsTheme.textMuted)
                        .fixedSize(horizontal: false, vertical: true)
                }
                Spacer(minLength: 0)
                if wifiRelay.streamURLString != nil {
                    small(revealRelayIP ? (en ? L("Hide") : "Verbergen") : (en ? L("Show") : "Zeigen")) { revealRelayIP.toggle() }
                }
            }
            HStack(spacing: 8) {
                if let url = wifiRelay.streamURLString { copyButton(en ? L("Copy link") : "Link kopieren", url) }
                if let url = wifiRelay.obsURLString { copyButton("OBS-Link", url) }
            }
            SlesSegmented(
                options: RelayQualityProfile.allCases.map { $0.title(english: en) },
                selected: RelayQualityProfile.allCases.firstIndex(of: wifiRelay.qualityProfile) ?? 0,
                height: 38
            ) { wifiRelay.qualityProfile = RelayQualityProfile.allCases[$0] }
            if let err = wifiRelay.lastErrorMessage, !err.isEmpty {
                HStack(spacing: 8) {
                    GlyphIcon(glyph: .warn, size: 14, color: SlesdraftsTheme.yellow)
                    Text(err).font(.sles(12.5)).foregroundStyle(SlesdraftsTheme.textSecondary).lineLimit(2)
                    Spacer(minLength: 0)
                    small(en ? L("Restart") : "Neu starten") { wifiRelay.restart() }
                }
            }
        }
    }

    private func small(_ text: String, _ action: @escaping () -> Void) -> some View {
        Button(text, action: action).font(.sles(13, .bold)).foregroundStyle(SlesdraftsTheme.textPrimary).buttonStyle(.plain)
    }

    private func copyButton(_ title: String, _ url: String) -> some View {
        Button {
            UIPasteboard.general.string = url
            copied = url
            DispatchQueue.main.asyncAfter(deadline: .now() + 1.8) { if copied == url { copied = "" } }
        } label: {
            ActionLabel(text: copied == url ? (en ? L("Copied") : "Kopiert") : title, glyph: copied == url ? .check : nil, height: 40)
        }
        .buttonStyle(.plain)
    }

    private var displayedRelayAddress: String {
        guard let raw = wifiRelay.streamURLString else { return en ? L("Connect to Wi-Fi") : "Mit WLAN verbinden" }
        return revealRelayIP ? raw : "http://•••.•••.•••.•••:\(LiveBridgeConfig.relayPort)"
    }

    private var relayStatusLine: String {
        if !wifiRelay.isRunning { return en ? L("Starting …") : "Startet …" }
        let fps = wifiRelay.currentFPS > 0 ? " · \(wifiRelay.currentFPS) FPS" : ""
        if wifiRelay.viewerCount > 0 && wifiRelay.isReceivingFrames {
            return en ? L("Sending to \(wifiRelay.viewerCount) PC\(fps)") : "Sendet an \(wifiRelay.viewerCount) PC\(fps)"
        }
        if wifiRelay.isReceivingFrames { return (en ? L("Ready, open the link on the PC") : "Bereit, Link am PC öffnen") + fps }
        if wifiRelay.viewerCount > 0 { return en ? L("PC connected · now start live") : "PC verbunden · jetzt „Live starten“" }
        return en ? L("Ready · same Wi-Fi needed") : "Bereit · gleiches WLAN nötig"
    }
}
