import AVFoundation
import Foundation

/// Optional, ultra-short spoken DE/EN callouts under the 15-second Brawl Stars draft timer
/// (e.g. "Pick Amber, 61 Prozent" or "Achtung Konter Fang"). Opt-in via Engine Settings.
@MainActor
final class VoiceCalloutService {
    static let shared = VoiceCalloutService()

    private let synthesizer = AVSpeechSynthesizer()
    private var lastSpokenKey: String = ""
    private var lastSpokenAt: TimeInterval = 0

    private init() {}

    func announceNewDraft(mapName: String, enabled: Bool, english: Bool) {
        guard enabled, !mapName.isEmpty else { return }
        let phrase = english ? L("New draft, \(mapName)") : "Neuer Draft, \(mapName)"
        speak(phrase, dedupeKey: "map|\(mapName)", english: english)
    }

    func announceTopPick(name: String, winPercent: Int?, isBan: Bool, enabled: Bool, english: Bool) {
        guard enabled, !name.isEmpty else { return }
        let phrase: String
        if isBan {
            phrase = english ? L("Ban \(name)") : "Ban \(name)"
        } else if let pct = winPercent {
            phrase = english ? L("Pick \(name), \(pct) percent") : "Pick \(name), \(pct) Prozent"
        } else {
            phrase = "Pick \(name)"
        }
        speak(phrase, dedupeKey: "pick|\(isBan)|\(name)", english: english)
    }

    func announceDanger(counterName: String, enabled: Bool, english: Bool) {
        guard enabled, !counterName.isEmpty else { return }
        let phrase = english ? L("Counter risk \(counterName)") : "Achtung Konter \(counterName)"
        speak(phrase, dedupeKey: "danger|\(counterName)", english: english)
    }

    private static func voice(english: Bool) -> AVSpeechSynthesisVoice? {
        guard english else { return AVSpeechSynthesisVoice(language: "de-DE") }
        let regions = ["es": "es-ES", "pt": "pt-BR", "pl": "pl-PL", "fr": "fr-FR", "it": "it-IT", "uk": "uk-UA", "ja": "ja-JP", "tr": "tr-TR", "ar": "ar-SA"]
        return regions[SlesLang.current].flatMap { AVSpeechSynthesisVoice(language: $0) } ?? AVSpeechSynthesisVoice(language: "en-US")
    }

    private func speak(_ text: String, dedupeKey: String, english: Bool) {
        let now = Date().timeIntervalSince1970
        if dedupeKey == lastSpokenKey && (now - lastSpokenAt) < 4.0 {
            return
        }
        lastSpokenKey = dedupeKey
        lastSpokenAt = now

        if synthesizer.isSpeaking {
            synthesizer.stopSpeaking(at: .immediate)
        }
        let utterance = AVSpeechUtterance(string: text)
        utterance.voice = Self.voice(english: english)
        utterance.rate = 0.54
        utterance.volume = 0.85
        synthesizer.speak(utterance)
    }
}
