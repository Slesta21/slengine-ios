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

struct BroadcastControlCard: View {
    @EnvironmentObject private var viewModel: SlengineViewModel
    @ObservedObject var pipController: FloatingPiPController
    @ObservedObject var screenshotWatcher: BackgroundScreenshotWatcher
    @ObservedObject var wifiRelay: WiFiStreamRelayServer

    @State private var copiedRelayURL: Bool = false
    @State private var copiedOBSURL: Bool = false
    @State private var revealRelayIP: Bool = false

    private var english: Bool { viewModel.settings.english }

    private var isLiveAnyMode: Bool {
        viewModel.isSlengineBroadcastActive || viewModel.isDiscordModeEnabled
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack(spacing: 8) {
                Circle()
                    .fill(isLiveAnyMode ? SlesdraftsTheme.green : SlesdraftsTheme.textMuted)
                    .frame(width: 8, height: 8)

                Text(statusHeaderText)
                    .font(.system(size: 11, weight: .bold))
                    .tracking(0.9)
                    .foregroundStyle(isLiveAnyMode ? SlesdraftsTheme.green : SlesdraftsTheme.textSecondary)

                Spacer()

                Text("\(viewModel.referenceCount) \(english ? "refs" : "Muster")")
                    .font(.system(size: 11, weight: .semibold))
                    .monospacedDigit()
                    .foregroundStyle(SlesdraftsTheme.textMuted)
            }

            // 1-Tap Broadcast Trigger Button + Floating PiP Window Button
            HStack(spacing: 10) {
                ZStack {
                    HStack(spacing: 8) {
                        Image(systemName: viewModel.isSlengineBroadcastActive ? "record.circle.fill" : "dot.radiowaves.left.and.right")
                            .font(.system(size: 16, weight: .bold))
                        Text(viewModel.isSlengineBroadcastActive
                             ? (english ? "Stop Live" : "Live stoppen")
                             : (english ? "Start Live" : "Live starten"))
                            .font(.system(size: 15, weight: .bold))
                            .lineLimit(1)
                    }
                    .foregroundStyle(viewModel.isSlengineBroadcastActive ? SlesdraftsTheme.textPrimary : Color.black)
                    .frame(maxWidth: .infinity)
                    .frame(height: 50)
                    .background(viewModel.isSlengineBroadcastActive ? SlesdraftsTheme.surfaceElevated : SlesdraftsTheme.textPrimary)
                    .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                    .overlay(
                        RoundedRectangle(cornerRadius: 12, style: .continuous)
                            .stroke(viewModel.isSlengineBroadcastActive ? SlesdraftsTheme.green.opacity(0.6) : Color.clear, lineWidth: 1)
                    )

                    ReplayKitBroadcastButtonOverlay(preferredExtension: viewModel.broadcastExtensionBundleID)
                        .frame(maxWidth: .infinity)
                        .frame(height: 50)
                        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                }

                Button {
                    pipController.togglePiP()
                } label: {
                    HStack(spacing: 7) {
                        Image(systemName: pipController.isPiPActive ? "pip.exit" : "pip.enter")
                            .font(.system(size: 15, weight: .bold))
                        Text(pipController.isPiPActive
                             ? (english ? "Close PiP" : "Schließen")
                             : (english ? "Floating" : "Schwebend"))
                            .font(.system(size: 15, weight: .bold))
                            .lineLimit(1)
                    }
                    .foregroundStyle(pipController.isPiPActive ? Color.black : SlesdraftsTheme.textPrimary)
                    .frame(maxWidth: .infinity)
                    .frame(height: 50)
                    .background(pipController.isPiPActive ? SlesdraftsTheme.green : SlesdraftsTheme.surfaceElevated)
                    .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                    .overlay(
                        RoundedRectangle(cornerRadius: 12, style: .continuous)
                            .stroke(pipController.isPiPActive ? Color.clear : SlesdraftsTheme.hairlineStrong, lineWidth: 1)
                    )
                }
                .buttonStyle(.plain)
            }

            // Standard vs Compact PiP Layout Toggle
            HStack(spacing: 8) {
                Text(english ? "OVERLAY SIZE" : "OVERLAY-GRÖSSE")
                    .font(.system(size: 10, weight: .bold))
                    .tracking(0.8)
                    .foregroundStyle(SlesdraftsTheme.textMuted)
                Spacer()
                HStack(spacing: 2) {
                    pipSizePill(title: english ? "Full" : "Voll", selected: !pipController.isCompactMode) {
                        pipController.isCompactMode = false
                    }
                    pipSizePill(title: english ? "Compact" : "Kompakt", selected: pipController.isCompactMode) {
                        pipController.isCompactMode = true
                    }
                }
                .padding(2)
                .background(SlesdraftsTheme.surfaceElevated)
                .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))
                .overlay(RoundedRectangle(cornerRadius: 8, style: .continuous).stroke(SlesdraftsTheme.hairline, lineWidth: 1))
            }

            // Live Mini-HUD Preview (800×540 Full or 800×310 Compact + required on-screen host for AVPictureInPictureController)
            PiPDisplayLayerHostView(displayLayer: pipController.displayLayer)
                .aspectRatio(pipController.isCompactMode ? (800.0 / 310.0) : (800.0 / 540.0), contentMode: .fit)
                .frame(maxWidth: .infinity)
                .frame(maxHeight: pipController.isCompactMode ? 155 : 245)
                .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                .overlay(
                    RoundedRectangle(cornerRadius: 12, style: .continuous)
                        .stroke(SlesdraftsTheme.hairline, lineWidth: 1)
                )
                .animation(.easeOut(duration: 0.2), value: pipController.isCompactMode)

            if let liveStatus = viewModel.liveBridgeStatus, !liveStatus.isEmpty {
                VStack(alignment: .leading, spacing: 4) {
                    HStack(spacing: 6) {
                        Image(systemName: "waveform.path.ecg")
                            .font(.system(size: 12, weight: .semibold))
                            .foregroundStyle(SlesdraftsTheme.green)
                        Text(liveStatus)
                            .font(.system(size: 12, weight: .medium))
                            .foregroundStyle(SlesdraftsTheme.textSecondary)
                            .lineLimit(1)
                    }
                    if let diag = viewModel.liveDiagnosticText, !diag.isEmpty {
                        Text(diag)
                            .font(.system(size: 10.5, weight: .medium, design: .monospaced))
                            .foregroundStyle(SlesdraftsTheme.textMuted)
                            .lineLimit(1)
                    }
                }
            } else {
                Text(english
                     ? "1. Tap \"Start Live\" · 2. Tap \"Floating\" — works over your own Brawl Stars AND while watching a friend's Discord stream (landscape & portrait)."
                     : "1. „Live starten“ → Übertragung starten · 2. „Schwebend“ tippen — erkennt dein eigenes Brawl Stars UND fremde Discord-Streams (Quer- & Hochformat).")
                    .font(.system(size: 12))
                    .foregroundStyle(SlesdraftsTheme.textSecondary)
                    .fixedSize(horizontal: false, vertical: true)
            }

            Divider()
                .background(SlesdraftsTheme.hairline)

            // ── DISCORD STREAM COMPATIBILITY MODES ──
            VStack(alignment: .leading, spacing: 10) {
                Text(english ? "DISCORD STREAM COMPATIBILITY" : "GLEICHZEITIG MIT DISCORD STREAMEN")
                    .font(.system(size: 10, weight: .bold))
                    .tracking(0.9)
                    .foregroundStyle(SlesdraftsTheme.textMuted)

                // Mode 1: iPad Discord Mode (No PC needed — Discord owns ReplayKit, Slengine watches screenshots in background)
                VStack(alignment: .leading, spacing: 6) {
                    Toggle(isOn: Binding(
                        get: { viewModel.isDiscordModeEnabled },
                        set: { viewModel.setDiscordMode($0) }
                    )) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(english ? "iPad Discord Mode (Auto-Screenshot)" : "iPad Discord-Modus (Auto-Screenshot)")
                                .font(.system(size: 13, weight: .bold))
                                .foregroundStyle(SlesdraftsTheme.textPrimary)
                            Text(english
                                 ? "Stream via Discord on iPad + keep PiP open. Take 1 quick screenshot per pick."
                                 : "Discord streamt normal auf dem iPad + PiP bleibt offen. Pro Zug 1 Screenshot.")
                                .font(.system(size: 11))
                                .foregroundStyle(SlesdraftsTheme.textSecondary)
                        }
                    }
                    .tint(SlesdraftsTheme.green)

                    if viewModel.isDiscordModeEnabled {
                        if screenshotWatcher.authStatus == .denied || screenshotWatcher.authStatus == .restricted {
                            HStack(spacing: 8) {
                                Text(english
                                     ? "Allow Photos access in Settings for automatic screenshot detection."
                                     : "Bitte Foto-Zugriff in den iPad-Einstellungen erlauben.")
                                    .font(.system(size: 11))
                                    .foregroundStyle(SlesdraftsTheme.yellow)
                                Spacer()
                                Button(english ? "Settings" : "Öffnen") {
                                    if let url = URL(string: UIApplication.openSettingsURLString) {
                                        UIApplication.shared.open(url)
                                    }
                                }
                                .font(.system(size: 11, weight: .bold))
                                .foregroundStyle(Color.black)
                                .padding(.horizontal, 9)
                                .padding(.vertical, 5)
                                .background(SlesdraftsTheme.textPrimary)
                                .clipShape(RoundedRectangle(cornerRadius: 7, style: .continuous))
                            }
                        } else {
                            HStack(spacing: 6) {
                                Circle()
                                    .fill(SlesdraftsTheme.green)
                                    .frame(width: 6, height: 6)
                                Text(english
                                     ? "Active · Tip: Use AssistiveTouch 1-Tap or Apple Pencil corner swipe for instant screenshots."
                                     : "Aktiv · Tipp: AssistiveTouch 1-Tap oder Apple Pencil aus der Ecke für 1-Sek-Screenshots.")
                                    .font(.system(size: 11))
                                    .foregroundStyle(SlesdraftsTheme.green)
                            }
                        }
                    }
                }
                .padding(10)
                .background(SlesdraftsTheme.surfaceElevated)
                .clipShape(RoundedRectangle(cornerRadius: 11, style: .continuous))
                .overlay(
                    RoundedRectangle(cornerRadius: 11, style: .continuous)
                        .stroke(viewModel.isDiscordModeEnabled ? SlesdraftsTheme.green.opacity(0.45) : SlesdraftsTheme.hairline, lineWidth: 1)
                )

                // Mode 2: PC Wi-Fi Stream Relay (100% live without screenshots — stream iPad to PC Browser -> Discord on PC)
                VStack(alignment: .leading, spacing: 6) {
                    Toggle(isOn: Binding(
                        get: { viewModel.isWiFiRelayEnabled },
                        set: { viewModel.setWiFiRelay($0) }
                    )) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(english ? "PC Wi-Fi Stream Relay (100% Live)" : "PC WLAN-Stream-Relay (100% Live)")
                                .font(.system(size: 13, weight: .bold))
                                .foregroundStyle(SlesdraftsTheme.textPrimary)
                            Text(english
                                 ? "Slengine stays 100% live on iPad and sends your screen to a PC browser tab for Discord."
                                 : "Slengine bleibt 100% live & sendet dein iPad-Bild an den PC-Browser für Discord.")
                                .font(.system(size: 11))
                                .foregroundStyle(SlesdraftsTheme.textSecondary)
                        }
                    }
                    .tint(SlesdraftsTheme.blue)

                    if viewModel.isWiFiRelayEnabled {
                        VStack(alignment: .leading, spacing: 8) {
                            HStack(spacing: 6) {
                                Circle()
                                    .fill(wifiRelay.isRunning ? SlesdraftsTheme.green : SlesdraftsTheme.yellow)
                                    .frame(width: 7, height: 7)
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(displayedRelayAddress)
                                        .font(.system(size: 12, weight: .heavy, design: .monospaced))
                                        .foregroundStyle(SlesdraftsTheme.blue)
                                        .lineLimit(1)

                                    Text(relayStatusLine)
                                        .font(.system(size: 10.5, weight: .medium))
                                        .foregroundStyle(wifiRelay.isReceivingFrames ? SlesdraftsTheme.green : SlesdraftsTheme.textMuted)
                                }

                                Spacer(minLength: 4)

                                if wifiRelay.streamURLString != nil {
                                    Button {
                                        revealRelayIP.toggle()
                                    } label: {
                                        Image(systemName: revealRelayIP ? "eye.slash" : "eye")
                                            .font(.system(size: 12, weight: .semibold))
                                            .foregroundStyle(SlesdraftsTheme.textSecondary)
                                            .frame(width: 28, height: 28)
                                            .background(SlesdraftsTheme.surface)
                                            .clipShape(RoundedRectangle(cornerRadius: 7, style: .continuous))
                                    }
                                    .buttonStyle(.plain)
                                }

                                if let directURL = wifiRelay.streamURLString {
                                    Button {
                                        UIPasteboard.general.string = directURL
                                        copiedRelayURL = true
                                        DispatchQueue.main.asyncAfter(deadline: .now() + 1.8) {
                                            copiedRelayURL = false
                                        }
                                    } label: {
                                        Text(copiedRelayURL ? (english ? "Copied" : "Kopiert") : (english ? "Copy Link" : "Link kopieren"))
                                            .font(.system(size: 11.5, weight: .bold))
                                            .foregroundStyle(Color.black)
                                            .padding(.horizontal, 10)
                                            .padding(.vertical, 6)
                                            .background(SlesdraftsTheme.textPrimary)
                                            .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))
                                    }
                                    .buttonStyle(.plain)
                                }
                            }

                            // Quality profile (`30 FPS Flüssig` vs `HD Scharf`) + 1-Tap `/obs` link (zero UI/URL bar!)
                            HStack(spacing: 6) {
                                ForEach(RelayQualityProfile.allCases) { prof in
                                    let isSel = wifiRelay.qualityProfile == prof
                                    Button {
                                        wifiRelay.qualityProfile = prof
                                    } label: {
                                        Text(prof.title(english: english))
                                            .font(.system(size: 10.5, weight: .bold))
                                            .foregroundStyle(isSel ? Color.black : SlesdraftsTheme.textSecondary)
                                            .padding(.horizontal, 8)
                                            .padding(.vertical, 4)
                                            .background(isSel ? SlesdraftsTheme.textPrimary : SlesdraftsTheme.surface)
                                            .clipShape(RoundedRectangle(cornerRadius: 6, style: .continuous))
                                    }
                                    .buttonStyle(.plain)
                                }

                                Spacer(minLength: 4)

                                if let obsURL = wifiRelay.obsURLString {
                                    Button {
                                        UIPasteboard.general.string = obsURL
                                        copiedOBSURL = true
                                        DispatchQueue.main.asyncAfter(deadline: .now() + 1.8) {
                                            copiedOBSURL = false
                                        }
                                    } label: {
                                        HStack(spacing: 4) {
                                            Text(copiedOBSURL ? "OBS" : "OBS-Link")
                                            if copiedOBSURL {
                                                KlarGlyphIcon(glyph: .check, size: 9, color: SlesdraftsTheme.green)
                                            }
                                        }
                                            .font(.system(size: 10.5, weight: .bold))
                                            .foregroundStyle(SlesdraftsTheme.textPrimary)
                                            .padding(.horizontal, 8)
                                            .padding(.vertical, 4)
                                            .background(SlesdraftsTheme.surface)
                                            .clipShape(RoundedRectangle(cornerRadius: 6, style: .continuous))
                                            .overlay(
                                                RoundedRectangle(cornerRadius: 6, style: .continuous)
                                                    .stroke(SlesdraftsTheme.hairline, lineWidth: 1)
                                            )
                                    }
                                    .buttonStyle(.plain)
                                }
                            }

                            if let err = wifiRelay.lastErrorMessage, !err.isEmpty {
                                HStack(spacing: 8) {
                                    Text(err)
                                        .font(.system(size: 10.5, weight: .medium))
                                        .foregroundStyle(SlesdraftsTheme.yellow)
                                        .lineLimit(2)
                                    Spacer()
                                    Button(english ? "Restart" : "Neu starten") {
                                        wifiRelay.restart()
                                    }
                                    .font(.system(size: 10.5, weight: .bold))
                                    .foregroundStyle(Color.black)
                                    .padding(.horizontal, 8)
                                    .padding(.vertical, 4)
                                    .background(SlesdraftsTheme.yellow)
                                    .clipShape(RoundedRectangle(cornerRadius: 6, style: .continuous))
                                    .buttonStyle(.plain)
                                }
                            }
                        }
                        .padding(.top, 2)
                    }
                }
                .padding(10)
                .background(SlesdraftsTheme.surfaceElevated)
                .clipShape(RoundedRectangle(cornerRadius: 11, style: .continuous))
                .overlay(
                    RoundedRectangle(cornerRadius: 11, style: .continuous)
                        .stroke(viewModel.isWiFiRelayEnabled ? SlesdraftsTheme.blue.opacity(0.45) : SlesdraftsTheme.hairline, lineWidth: 1)
                )
            }

            if viewModel.notificationStatus == .denied {
                HStack(spacing: 10) {
                    Image(systemName: "bell.slash.fill")
                        .font(.system(size: 14))
                        .foregroundStyle(SlesdraftsTheme.yellow)

                    Text(english
                         ? "Notifications disabled – enable in Settings for optional banners."
                         : "Mitteilungen deaktiviert – optional für zusätzliche Banner in den Einstellungen aktivieren.")
                        .font(.system(size: 12))
                        .foregroundStyle(SlesdraftsTheme.textPrimary)

                    Spacer(minLength: 4)

                    Button(english ? "Open" : "Öffnen") {
                        if let url = URL(string: UIApplication.openSettingsURLString) {
                            UIApplication.shared.open(url)
                        }
                    }
                    .font(.system(size: 12, weight: .bold))
                    .foregroundStyle(Color.black)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 6)
                    .background(SlesdraftsTheme.textPrimary)
                    .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))
                }
                .padding(10)
                .background(SlesdraftsTheme.surfaceElevated)
                .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                .overlay(
                    RoundedRectangle(cornerRadius: 10, style: .continuous)
                        .stroke(SlesdraftsTheme.yellow.opacity(0.35), lineWidth: 1)
                )
            }
        }
        .slesCard()
    }

    private var displayedRelayAddress: String {
        guard let raw = wifiRelay.streamURLString else {
            return english ? "Connect iPad to Wi-Fi …" : "iPad mit WLAN verbinden …"
        }
        if revealRelayIP { return raw }
        return "http://•••.•••.•••.•••:\(LiveBridgeConfig.relayPort)"
    }

    private var relayStatusLine: String {
        if !wifiRelay.isRunning {
            return english ? "Starting server on port \(LiveBridgeConfig.relayPort) …" : "Starte Server auf Port \(LiveBridgeConfig.relayPort) …"
        }
        if wifiRelay.viewerCount > 0 && wifiRelay.isReceivingFrames {
            let fpsTxt = wifiRelay.currentFPS > 0 ? " · \(wifiRelay.currentFPS) FPS" : ""
            return english ? "Live streaming to \(wifiRelay.viewerCount) PC\(fpsTxt)" : "Überträgt live an \(wifiRelay.viewerCount) PC\(fpsTxt)"
        }
        if wifiRelay.isReceivingFrames {
            let fpsTxt = wifiRelay.currentFPS > 0 ? " (\(wifiRelay.currentFPS) FPS)" : ""
            return english ? "Stream ready\(fpsTxt) · Open copied link on PC" : "Stream bereit\(fpsTxt) · Link im PC-Browser öffnen"
        }
        if wifiRelay.viewerCount > 0 {
            return english ? "PC connected · Tap \"Start Live\" on iPad" : "PC verbunden · Jetzt „Live starten“ tippen"
        }
        return english ? "Server ready (Port \(LiveBridgeConfig.relayPort)) · Same Wi-Fi required" : "Server bereit (Port \(LiveBridgeConfig.relayPort)) · Selbes WLAN nötig"
    }

    private func pipSizePill(title: String, selected: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title)
                .font(.system(size: 11, weight: .bold))
                .foregroundStyle(selected ? Color.black : SlesdraftsTheme.textSecondary)
                .padding(.horizontal, 10)
                .padding(.vertical, 4)
                .background(selected ? SlesdraftsTheme.textPrimary : Color.clear)
                .clipShape(RoundedRectangle(cornerRadius: 6, style: .continuous))
        }
        .buttonStyle(.plain)
    }

    private var statusHeaderText: String {
        if viewModel.isSlengineBroadcastActive {
            return english ? "LIVE RECOGNITION ACTIVE" : "LIVE-ERKENNUNG AKTIV"
        }
        if viewModel.isDiscordModeEnabled {
            return english ? "IPAD DISCORD MODE ACTIVE" : "IPAD DISCORD-MODUS AKTIV"
        }
        return english ? "LIVE RECOGNITION & FLOATING WINDOW" : "LIVE-ERKENNUNG & SCHWEBENDES FENSTER"
    }
}
