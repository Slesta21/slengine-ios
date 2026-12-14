import AVFoundation
import Foundation

/// Plays an in-memory 1-second silent PCM WAV at volume 0.0 with `.mixWithOthers`
/// while the PC Wi-Fi Stream Relay is active, ensuring iPadOS/iOS never suspends
/// the local `:47822` HTTP stream server when the user switches into Brawl Stars.
@MainActor
final class BackgroundKeepAlive {
    static let shared = BackgroundKeepAlive()

    private var player: AVAudioPlayer?
    private var activeReasons = Set<String>()
    private var interruptionObserver: NSObjectProtocol?
    private(set) var isRunning: Bool = false

    private init() {
        // Automatically resume silent keep-alive if a Discord voice call or game transition briefly interrupts audio!
        interruptionObserver = NotificationCenter.default.addObserver(
            forName: AVAudioSession.interruptionNotification,
            object: nil,
            queue: .main
        ) { [weak self] note in
            let typeRaw = note.userInfo?[AVAudioSessionInterruptionTypeKey] as? UInt
            let type = typeRaw.flatMap { AVAudioSession.InterruptionType(rawValue: $0) }
            Task { @MainActor in
                guard let self, self.isRunning, !self.activeReasons.isEmpty else { return }
                if type == .ended {
                    let session = AVAudioSession.sharedInstance()
                    try? session.setCategory(.playback, mode: .moviePlayback, options: [.mixWithOthers])
                    try? session.setActive(true)
                    if self.player?.isPlaying != true {
                        self.player?.play()
                    }
                }
            }
        }
    }

    func start(reason: String = "default") {
        activeReasons.insert(reason)
        if isRunning {
            if player?.isPlaying != true {
                player?.play()
            }
            return
        }
        do {
            let session = AVAudioSession.sharedInstance()
            try session.setCategory(.playback, mode: .moviePlayback, options: [.mixWithOthers])
            try session.setActive(true)

            let wavData = Self.makeSilentWAV(durationSeconds: 1, sampleRate: 8_000)
            let audioPlayer = try AVAudioPlayer(data: wavData, fileTypeHint: AVFileType.wav.rawValue)
            audioPlayer.numberOfLoops = -1
            audioPlayer.volume = 0.0
            audioPlayer.prepareToPlay()
            audioPlayer.play()

            self.player = audioPlayer
            self.isRunning = true
        } catch {
            self.isRunning = false
        }
    }

    func stop(reason: String = "default") {
        activeReasons.remove(reason)
        guard activeReasons.isEmpty else { return }
        player?.stop()
        player = nil
        isRunning = false
    }

    /// Generates a tiny (~16 KB) valid 16-bit mono PCM WAV filled with zeros.
    private static func makeSilentWAV(durationSeconds: Int, sampleRate: Int) -> Data {
        let numChannels: UInt16 = 1
        let bitsPerSample: UInt16 = 16
        let numSamples = durationSeconds * sampleRate
        let dataSize = UInt32(numSamples * Int(numChannels) * Int(bitsPerSample / 8))
        let byteRate = UInt32(sampleRate * Int(numChannels) * Int(bitsPerSample / 8))
        let blockAlign = UInt16(numChannels * (bitsPerSample / 8))
        let chunkSize = UInt32(36) + dataSize

        var data = Data(capacity: Int(44 + dataSize))
        func appendLE<T: FixedWidthInteger>(_ value: T) {
            var v = value.littleEndian
            withUnsafeBytes(of: &v) { data.append(contentsOf: $0) }
        }

        data.append(contentsOf: "RIFF".utf8)
        appendLE(chunkSize)
        data.append(contentsOf: "WAVE".utf8)
        data.append(contentsOf: "fmt ".utf8)
        appendLE(UInt32(16))
        appendLE(UInt16(1)) // PCM
        appendLE(numChannels)
        appendLE(UInt32(sampleRate))
        appendLE(byteRate)
        appendLE(blockAlign)
        appendLE(bitsPerSample)
        data.append(contentsOf: "data".utf8)
        appendLE(dataSize)
        data.append(Data(count: Int(dataSize)))
        return data
    }
}
