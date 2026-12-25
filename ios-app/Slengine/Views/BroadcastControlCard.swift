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

/// On the draft page: the real floating window as a small picture, one tap away from its page.
/// The picture has to stay on the screen: iOS only allows picture in picture from a visible layer.
struct OverlayRow: View {
    @EnvironmentObject private var viewModel: SlengineViewModel
    @ObservedObject var pipController: FloatingPiPController
    @Environment(\.slesEnglish) private var en
    let onOpen: () -> Void

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: 18, style: .continuous)
        let inner = RoundedRectangle(cornerRadius: 10, style: .continuous)
        HStack(spacing: 14) {
            Button(action: onOpen) {
                HStack(spacing: 14) {
                    PiPDisplayLayerHostView(displayLayer: pipController.displayLayer)
                        .frame(width: 132, height: 74)
                        .clipShape(inner)
                        .overlay(inner.strokeBorder(SlesdraftsTheme.hairline, lineWidth: 1))
                    VStack(alignment: .leading, spacing: 2) {
                        Text(en ? L("Overlay in the game") : "Overlay im Spiel").font(.sles(13)).foregroundStyle(SlesdraftsTheme.textSecondary)
                        Text(viewModel.settings.overlay.style.name(english: en)).font(.sles(16, .bold)).foregroundStyle(SlesdraftsTheme.textPrimary)
                    }
                    .lineLimit(1)
                    .minimumScaleFactor(0.8)
                    Spacer(minLength: 0)
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            Button { pipController.togglePiP() } label: { SquareLabel(glyph: pipController.isPiPActive ? .close : .window) }
                .buttonStyle(.plain)
                .accessibilityLabel(pipController.isPiPActive ? (en ? L("Close window") : "Fenster schließen") : (en ? L("Open over the game") : "Über dem Spiel öffnen"))
        }
        .padding(10)
        .overlay(shape.strokeBorder(SlesdraftsTheme.hairline, lineWidth: 1))
    }
}

/// The app reads the screen, a browser on the PC shows it.
struct RelayCard: View {
    @EnvironmentObject private var viewModel: SlengineViewModel
    @ObservedObject var wifiRelay: WiFiStreamRelayServer
    @Environment(\.slesEnglish) private var en

    @State private var copied = ""
    @State private var revealRelayIP = false

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            SwitchLine(
                title: en ? L("Mirror to PC") : "Auf den PC spiegeln",
                text: en ? L("Stays live and shows your screen in the PC browser, for Discord or OBS.") : "Bleibt live und zeigt dein Bild im PC-Browser, für Discord oder OBS.",
                isOn: Binding(get: { viewModel.isWiFiRelayEnabled }, set: { viewModel.setWiFiRelay($0) })
            )
            if viewModel.isWiFiRelayEnabled { details }
        }
        .slesCard(cornerRadius: 20, padding: 14)
    }

    @ViewBuilder private var details: some View {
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
