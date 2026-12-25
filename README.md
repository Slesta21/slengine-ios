# Slengine iOS / iPadOS

Native SwiftUI companion app & floating Picture-in-Picture (PiP) overlay for [Slesdrafts Slengine](https://slesdrafts.com).

## Latest IPA Download (SideStore / iloader)
- **GitHub Release:** [Slengine.ipa (`ios-latest`)](https://github.com/Slesta21/slengine-ios/releases/tag/ios-latest)
- Requirements: iOS / iPadOS 17+, 2 targets (`Slengine` + `SlengineBroadcast`), no App Groups.

## Android (APK)
- **GitHub Release:** [Slengine.apk (`android-latest`)](https://github.com/Slesta21/slengine-ios/releases/tag/android-latest)
- Android 8+. APK herunterladen, „Unbekannte Apps installieren“ erlauben, installieren. Kein Play Store: Installation und Nutzung auf eigene Gefahr.
- Warnt Android vor der Installation: Das ist bei Apps außerhalb des Play Stores normal. Nur von dieser Seite laden.
- Ist die Erlaubnis für das Fenster grau: App-Info → drei Punkte oben rechts → eingeschränkte Einstellungen zulassen.
- Verschwindet das Fenster im Spiel: App-Info → Akku → „Nicht eingeschränkt“.
- In der App auf **Schwebendes Fenster** tippen und „Über anderen Apps einblenden“ erlauben.
- Code in `android-app/`, Build über `.github/workflows/build-android-apk.yml` (nur `main` aktualisiert das Release).
- `android-app/app/slengine-hobby.jks` ist ein Hobby-Signierschlüssel nur für die Direktinstallation (nicht für den Play Store).

## License
The code is public so you can read it and send pull requests. It is not open source: no redistribution without permission. See [LICENSE](LICENSE).
