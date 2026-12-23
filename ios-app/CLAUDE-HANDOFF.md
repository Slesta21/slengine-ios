# Slengine iOS / iPadOS App – Claude Handoff & Style Guide

Diese Datei dokumentiert die finale Architektur, das **Slesdrafts „Klar“ Design-System**, alle nativen Features und die harten iOS/Sideloading-Regeln für `ios-app/`.

---

## 1. Harte Regeln (NIEMALS brechen!)

1. **Keine Website-Dateien ändern:** Nur Dateien in `ios-app/` und `.github/workflows/build-ios-ipa.yml` bearbeiten.
2. **Genau 2 Targets (`Slengine` + `SlengineBroadcast`), KEINE App Groups:**
   - Kostenlose Apple-IDs (`iloader` / SideStore) erlauben max. 3 App-IDs und keine App Groups.
   - Live-IPC läuft über lokalen Loopback:
     - `http://127.0.0.1:47821` (`/live`, `/ping`) für Draft-Payloads & automatischen Settings-/Comfort-Sync (`LiveBridgeControlReply`)
     - `127.0.0.1:47823` (dauerhafter binärer `TCP_NODELAY` Socket) für 25–30 FPS PC-WLAN-Relay-Frames (`RelayVideoSender` → `WiFiStreamRelayServer`).
3. **Extension-API-Grenze (`APPLICATION_EXTENSION_API_ONLY: YES`):**
   - Nichts in `ios-app/Shared/` oder `ios-app/SlengineBroadcast/` darf `UIApplication`, `UIScreen`, `SwiftUI`, `PhotosUI`, `AVPictureInPictureController` oder `BrawlerPortraitCache` importieren/aufrufen.
4. **50-MB-RAM-Limit in `SlengineBroadcast`:**
   - Wiederverwendeter sRGB-`CIContext` (`highQualityDownsample: false`), wiederverwendeter RGBA8-Puffer + `reusableJPEGData`, alles in `autoreleasepool`.
   - Schwere Analyse (`DraftFrameAnalyzer` + `MapOCRRecognizer`) läuft asynchron auf `visionQueue`, sodass ReplayKits Video-Thread nie für > 6 ms blockiert.
5. **SideStore / `iloader` Re-Signing:**
   - `RPSystemBroadcastPickerView.preferredExtension` bleibt dynamisch `(Bundle.main.bundleIdentifier ?? "com.slesdrafts.slengine") + ".SlengineBroadcast"`.

---

## 2. 1:1 Mapping Website (`slesdrafts.com`) → iOS-App

| Website-Quelle | iOS-Datei(en) | Funktion |
|---|---|---|
| `quelle/ld/live-kern.js` & `live-ui.js` (`lvFindenC`, `lvRefFinden`, `lvModusFarbe`) | `Shared/Vision/DraftFrameAnalyzer.swift`, `ReferenceMatcher.swift`, `MapOCRRecognizer.swift`, `DraftStateTracker.swift`, `PixelBufferExtractor.swift` | ~3,5 FPS Live-Erkennung auf eigener `visionQueue`, Slot-Match-Cache (`>0.985`), Sofort-Lock im 1. Frame, 3-stufiges Map-OCR (Fast → Accurate → Kontrast-Boost), Hover-Pick-Vorschau (`waehlt`), getrennte `blueBans`/`redBans` |
| `netlify/functions/bs-slengine.js` | `Shared/Engine/SlengineAPIClient.swift` | Gebündelte `POST`-Calls (`pA`, `sicher`, `zuege`, `matchups`, `gruende`, `anteile`, `lvKonter`, `lastPickGefahr`) + `gradePick()` (inkl. `komf` Komfort-Mains) + `ban-plaene.json` + `GET`-Fallback |
| `quelle/ld/live-ui.js` (`bs-player`, `bs-draft`, `lvEloErg` Build 753 & 798) | `Slengine/Services/AccountEloService.swift`, `SlengineDetailViews.swift` | Brawl-Stars-Account verbinden (`#TAG`), mehrere Accounts speichern, `P11`-Power-Chips, automatische Battlelog-Lobby-Abfrage nach dem Spiel & exakte `2:0 / 2:1 / 1:2 / 0:2` Elo-Schätzung |
| `quelle/ld/live-ui.js` (`lvKlasse`, `NOTE_P`, `LV_ERG_W`, `lvBerg`, `lvZeugnis`, `Verlauf`) | `Shared/Models/SlengineAnalytics.swift`, `Slengine/Services/DraftArchiveStore.swift`, `Slengine/Views/SlengineDetailViews.swift` | 8 Schach-Pick-Noten (eigene Vektor-Icons, inkl. rosa Herz `komf` für Mains), kalibrierte `lvBerg` Bo3-Kurve, Team-Genauigkeit, Matchup-Matrix, Vorteil-Aufschlüsselung, Draft-Zeugnis, Draft-Verlauf (30 Drafts) |
| Offizielle Assets aus `site/` (`logo-mark.png`, `img/modes/`, `img/rank/`, `img/icons/rolle-*.png`) | `Resources/OfficialAssets/`, `Slengine/Overlay/OfficialAssetLoader.swift`, `BrawlerPortraitCache.swift` | 23 eingebettete Original-PNGs + RAM/Disk-Cache für alle 29 Brawlify-Maps & alle Brawler-Porträts |
| Discord-Kompatibilität (iOS ReplayKit-Limit) | `Slengine/Overlay/BackgroundScreenshotWatcher.swift`, `WiFiStreamRelayServer.swift`, `LiveBridgeServer.swift` | **iPad Discord-Modus** (`PHPhotoLibraryChangeObserver` Auto-Screenshot-Erkennung) + **PC WLAN-Relay** (25–30 FPS binärer TCP-Ingest `:47823` → dauerhafter MJPEG-Stream `:47822`, `.local` Bonjour-URL ohne IP, Vollbild-Overlay, `/obs` Zero-UI Route, `manifest.webmanifest`) |

---

## 3. Floating-PiP-Overlay (`FloatingPiPController.swift`)

Zwei Modi per 1-Tap umschaltbar (`Voll` `800×540` und `Kompakt` `800×310`):
- **Voll (`800×540`):** Offizielles `logo-mark.png` · `NEUER DRAFT`-Animation (2,6 s) · `.lvkopf.lvk2`-Map-Karte mit Map-Thumbnail, offiziellem Modus-Icon, Win-Balken & **`lvBerg` Bo3-Satzkurve** · `.lvpbrett`/`.banph`-Live-Brett mit Gold/Silber-Ringen, Schach-Vektor-Icons, Live-Hover-Vorschau (`•••`) & klaren Bans · `.lvwarn`-Konterwarnung · reine weiße `.lvb1`-Hero-Karte (Einzel- oder Doppel-Pick-Paar, `+N Plätze`, `DANACH`, `%`, Delta) · 4-spaltige `.lvbs`-Alternativen · ELO-Zeile nach dem Spiel.
- **Kompakt (`800×310`):** Schlanker Streifen (Header mit Map + Win-Balken · weiße `#1 PICK`-Hero-Karte · Top-4-Kompaktzeile), der fast nichts von Brawl Stars verdeckt.

---

## 4. Build & Deployment (ohne Mac)

- **XcodeGen:** `ios-app/project.yml` bindet alle `.swift`-Dateien unter `Shared/`, `Slengine/`, `SlengineBroadcast/` und alle PNGs in `Resources/OfficialAssets/` automatisch ein.
- **GitHub Actions:** `.github/workflows/build-ios-ipa.yml` (`macos-15`) → Artifact `Slengine-iOS-IPA.zip` → per **`iloader`** über USB-C aufs iPad laden.

---

## 5. Oberfläche (seit 23.12.)

- Vorbild ist die Slengine auf der Website, Android sieht gleich aus. Bausteine: `Views/SlesParts.swift` (Schrift `.sles`, eigene Icons `GlyphIcon`, Knöpfe, Schalter, `SlesSheet` liegt in `SlengineDetailViews.swift`), Hauptbildschirm: `Views/DraftScreen.swift` und `ContentView.swift`.
- Keine SF Symbols, keine grünen Schalter, keine Verläufe. Farbe nur für Daten. Texte immer deutsch und englisch (`\.slesEnglish`).
- Prozentzahl je Vorschlag kommt vom Server (`nach`, `nachP`), fehlt sie, gilt der alte Wert.
- Die PiP-Vorschau in `BroadcastControlCard` muss sichtbar bleiben, sonst startet Bild-in-Bild nicht.

## 6. Prüfen ohne Gerät

- `.github/workflows/ios-screenshots.yml` baut für den Simulator und startet die App mit `SLES_DEMO`: `Slengine/DemoShots.swift` zeichnet alle Bildschirme aus echten Serverantworten (`android-app/app/src/test/resources/ui`). Bilder liegen als Artefakt `ios-pictures` am Lauf.
- Derselbe Lauf prüft die Bilderkennung mit den gemeinsamen Screenshots aus `android-app/app/src/test/resources/screens`, Soll-Werte in `soll.json`. Falscher Name = Fehler, ungelesen = nur gezählt. Neue Bilder immer dort eintragen, damit alle drei Erkennungen (Website, Android, iOS) dasselbe prüfen.
