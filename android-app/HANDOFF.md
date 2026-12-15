# Slengine Android – Übergabe & Plan

**Ziel:** Eine native Android-App, die **genau wie die iOS-App** funktioniert: Bildschirm mitschneiden,
Draft automatisch erkennen, Slengine-Vorschläge berechnen und in einem schwebenden Fenster über
Brawl Stars anzeigen. **Ohne Website/WebView** – die jetzige WebView-Hülle wird ersetzt.

Startsatz für eine neue Sitzung:

> Lies `android-app/HANDOFF.md` in Slesta21/slengine-ios. Setze die nächste offene Phase um, baue die APK per GitHub Actions und prüfe die Tests.

---

## 1. Harte Regeln

1. **Alles kostenlos.** Kein Play Store, kein Billing. Gebaut wird nur per GitHub Actions in diesem
   **öffentlichen** Repo (`.github/workflows/build-android-apk.yml`). Private Repos können auf diesem
   Account nicht bauen (Billing gesperrt).
2. **Kein Android-SDK im Claude-Container** (Download von dl.google.com ist gesperrt). Kompilieren und
   Tests laufen nur in GitHub Actions. Nach jedem Push Build abwarten, Log lesen, reparieren.
3. **Kein Testgerät vorhanden.** Erkennung wird mit Screenshots getestet (siehe Abschnitt 5).
4. **iOS-App nicht verändern.** Nur `android-app/**` und `.github/workflows/build-android-apk.yml`.
5. **Release:** Nur Builds auf `main` aktualisieren `android-latest`. Arbeiten auf dem Arbeitszweig,
   erst bei grünem Build auf `main` mergen.
6. **Signatur:** Fester Hobby-Schlüssel `app/slengine-hobby.jks` bleibt, damit Updates über die alte
   Version installieren.
7. **Stil „Klar“** (wie iOS, siehe `ios-app/CLAUDE-HANDOFF.md`): flache Flächen, **keine Farbverläufe**,
   eigene Vektor-Icons statt Unicode-Zeichen (✓★☆⚠♥●), Farben aus `SlesdraftsTheme.swift`.

---

## 2. Architektur (Swift → Kotlin, 1:1 übertragen)

Quelle ist immer die iOS-Datei. Logik, Schwellenwerte und Koordinaten **exakt** übernehmen.

| Android (Kotlin, `com.slesdrafts.slengine`) | iOS-Vorlage | Inhalt |
|---|---|---|
| `capture/ScreenCaptureService` | `SlengineBroadcast/SampleHandler.swift` | MediaProjection + ImageReader, ~3,5 FPS Analyse auf eigenem Thread, Vordergrund-Dienst `mediaProjection` |
| `vision/FrameExtractor` | `Shared/Vision/PixelBufferExtractor.swift` | Bitmap/RGBA-Puffer, Ausschnitte, Helligkeit |
| `vision/DraftFrameAnalyzer` | `Shared/Vision/DraftFrameAnalyzer.swift` | Layout (2000×1397 Raster, iPad/Handy), Slots, Ban-Badge, Picks, Hover |
| `vision/ReferenceMatcher` | `Shared/Vision/ReferenceMatcher.swift` | 10×10-RGB-Vektoren, Kosinus-Match, Shift-Gitter, `sle-ref.json`, `live-standard.json`, `bs-live-muster` |
| `vision/MapOcr` | `Shared/Vision/MapOCRRecognizer.swift` | Map-Name per **ML Kit Text Recognition** (kostenlos, on-device) + Fuzzy-Match gegen `MapCatalog` |
| `vision/DraftStateTracker` | `Shared/Vision/DraftStateTracker.swift` | Bestätigung über Frames, Flash-Schutz, Phasen |
| `engine/SlengineApiClient` | `Shared/Engine/SlengineAPIClient.swift` | `POST https://slesdrafts.com/.netlify/functions/bs-slengine` (gebündelte Calls), `ban-plaene.json`, Duo-Paare `buildDuoPairs`, P11/Favoriten |
| `model/*` | `Shared/Models/*.swift` | `DraftModels`, `BrawlerCatalog`, `MapCatalog`, `SlengineAnalytics` (Noten, `formatPoints`) |
| `live/LivePayload` + `LiveDraftHold` | `Shared/IPC/LiveBridgeModels.swift` | Payload, `pendingEvaluation` (nur gleicher Zug!), Halte-Regel nach dem Match |
| `overlay/OverlayService` + `OverlayRenderer` | `Slengine/Overlay/FloatingPiPController.swift` | Natives Overlay (Canvas), Modi Voll/Kompakt |
| `account/AccountEloService` | `Slengine/Services/AccountEloService.swift` | `bs-player`, `bs-draft`, Lobby-Spieler, `RankedRank` |
| `MainActivity` (nativ) | `Slengine/Views/*` | Steuerung: Live starten, Map/Brawler manuell, Einstellungen |

Unter Android **entfällt** das ganze Loopback-IPC (127.0.0.1:47821/47823) der iOS-App: Aufnahme,
Erkennung und Overlay laufen in **einem** App-Prozess. Kein 50-MB-Limit, aber Speicher trotzdem
wiederverwenden (ein Bitmap-Puffer, kein Allokieren pro Frame).

Ressourcen: `ios-app/Resources/sle-ref.json`, `live-standard.json` und `Resources/OfficialAssets/*.png`
nach `android-app/app/src/main/assets/` kopieren (gleiche Dateien, nicht neu erzeugen).

---

## 3. Verhalten, das gleich sein muss (Stand iOS Dezember 2026)

- **Pick-Reihenfolge:** Pick 1 einzeln, **Pick 2+3 Duo**, **Pick 4+5 Duo**, Pick 6 einzeln
  (`isDoublePickTurn`). Während der Berechnung eines neuen Zugs **nicht** die Vorschläge des vorigen
  Zugs zeigen, sondern „Rechne …“ (Website Build 606).
- **Nach dem Match:** Letzten Draft halten. Leere oder kleinere Bretter (Lobby, Match, Ergebnis)
  ersetzen ihn nie; erst neue Brawler / neuer Draft (`LiveDraftHold.shouldKeepHeld`).
- **Vorschläge:** immer **+X** (Siegchance-Punkte gegenüber jetzt, `formatPoints`), nie „54 %“.
- **Unter jedem Pick:** Spielername (Battlelog-Lobby) + Rang-Icon + Rang, z. B. „Masters II“
  (Tabelle `RankedRank`, identisch zur Website `RSCHW`).
- **Endbildschirm:** Satz-Chance, Verdikt, Elo je Ergebnis als **eine Textzeile**, kein Balkendiagramm.
- Schach-Noten mit eigenen Vektor-Icons (`drawGradeIcon` / `PickGradeVectorIcon`).

---

## 4. Phasen (jeweils: bauen → Build grün → Tests grün → auf main)

1. **Grundgerüst nativ:** WebView raus. `MainActivity` mit „Live starten“, MediaProjection-Dialog,
   `ScreenCaptureService` liefert Frames, Overlay zeigt Status („Warte auf Brawl Stars …“).
2. **Erkennung:** `ReferenceMatcher` + `DraftFrameAnalyzer` + `FrameExtractor` + `DraftStateTracker`
   portieren. JVM-Unit-Tests gegen Screenshots (Abschnitt 5).
3. **Map-OCR:** ML Kit + `MapOcr` + `MapCatalog`. Tests gegen Screenshots.
4. **Slengine-Server:** `SlengineApiClient`, Modelle, Analytics, Duo-Paare, Noten.
5. **Natives Overlay:** `FloatingPiPController` als Canvas-Renderer (Voll 800×456 / Kompakt 800×280
   skaliert), Brett, #1-Pick-Karte, Alternativen, Endbildschirm.
6. **Account & Elo:** `AccountEloService`, Spielernamen + Rang unter den Picks.
7. **Emulator-Test in Actions:** `reactivecircus/android-emulator-runner`: APK installieren,
   Overlay-Recht per `adb shell appops set com.slesdrafts.slengine SYSTEM_ALERT_WINDOW allow`,
   App starten, Screenshots als Artifact. Absturz = Build rot.

---

## 5. Testen ohne Gerät

- Ordner `android-app/app/src/test/resources/screens/` mit echten Draft-Screenshots
  (iPad/Handy, Ban-Phase, Pick-Phase, fertiger Draft) und je einer `*.expected.json`
  (Map, Bans, Picks pro Team).
- JVM-Unit-Tests (`gradle :app:testReleaseUnitTest`) laden die Bilder, laufen durch
  `DraftFrameAnalyzer` und vergleichen mit `expected.json`. Teil des Build-Ablaufs.
- **Screenshots kommen vom Nutzer** (iPad-Screenshots eines Drafts). Ohne Screenshots zuerst die
  übrigen Phasen bauen und den Nutzer danach fragen.

---

## 6. Aktueller Stand

- **Phase 1 erledigt (Dezember 2026):** WebView-Hülle entfernt. Native `MainActivity` („Live starten“,
  Overlay-Recht, MediaProjection-Dialog), `capture/ScreenCaptureService` (Vordergrund-Dienst
  `mediaProjection`, `ImageReader` RGBA auf Thread `slengine-vision`, `FramePacer` ≈ 3,5 FPS,
  ein wiederverwendeter `vision/RgbaFrame`, Aufnahme max. 2000 px lange Seite, Drehung → `resize`),
  `overlay/OverlayController` + `OverlayRenderer` (Canvas, Klar-Stil, ziehen / tippen = Voll↔Kompakt /
  X = Live beenden), Status über `live/LiveStatusBus` (ein Prozess, kein IPC).
- Das Overlay läuft **im** `ScreenCaptureService` (kein eigener `OverlayService` mehr; spart einen
  zweiten Vordergrund-Dienst). Phase 5 ersetzt nur den Inhalt von `OverlayRenderer`.
- **Phase 2 erledigt (Dezember 2026):** `vision/ReferenceMatcher`, `DraftFrameAnalyzer`, `FrameExtractor`,
  `DraftStateTracker`, `MapRecognitionResult`, `ReferenceStore` (Assets → Cache → alle 6 h
  `sle-ref.json` / `bs-live-muster` wie iOS) sowie `model/BrawlerCatalog`, `MapCatalog`, `DraftModels` und
  `util/MiniJson` (reines Kotlin, damit dieselbe Logik in JVM-Tests läuft). Logik, Schwellen und Koordinaten
  1:1 aus Swift; `rnd()` bildet Swifts `.rounded()` (halb weg von 0) nach.
- Live: Aufnahme ≤ 2000 px, Analyse auf **960 px** lange Kante (Flächenmittel), ~3,5 FPS im Draft, ~1,2 FPS
  nach 20 Nicht-Draft-Frames. Status zeigt bis zur Map-OCR „Draft erkannt · Lese Map …“ + erkannte Picks/Bans.
- Testbild `screens/ipad-pick-knockout-flaringphoenix.jpg` (iPad, Pick 6, Knockout): Picks Mandy/Max/Barley
  vs. Najia/Berry, Bans Brock/Mr. P/Amber vs. Colette/Brock/Gus, First Pick Blau, Zug Rot – alles erkannt bei
  1000 px und 960 px. **Bekannte Lücke (identisch zu iOS):** roter Ban 2 (Brock) bleibt leer, weil das
  Shift-Gitter den Abstand unter die Schwelle drückt (Mitte allein: 0,854). In `tolerateUnrecognized`.
- Map-Erkennung fehlt noch: `live-standard.json` enthält keine `m`-Vektoren, also liefert der Tracker erst mit
  Phase 3 (OCR) einen `DraftSnapshot`. `forceRescanRect` (iOS: nach 4 Frames ohne Map) kommt mit Phase 3.
- Weitere Screenshots einfach als `screens/<name>.jpg|png` + `<name>.expected.json` ablegen
  (Felder: `image`, `layout`, `phase`, `mode`, `map`, `firstPick`, `turn`, `bluePicks`, `redPicks`,
  `blueBans`, `redBans`, `tolerateUnrecognized`). Erwünscht: echter Handy-Screenshot (20:9), fertiger Draft.
- **Bildschirmgrößen (Dezember 2026, bewusste Abweichung von iOS):** Android-Geräte haben viele Seitenverhältnisse.
  `vollTab` nimmt die Rasterhöhe immer als `w · 1397/2000` (das Spiel schneidet auf flacheren Bildschirmen unten ab,
  z. B. 2000×1335), lässt −15 %…+20 % Seitenverhältnis zu, prüft zusätzlich vertikal zentriert und überspringt
  Proben außerhalb des Bildes. Bei Bildern flacher als die Referenz läuft zuerst die Rote-Box-Suche (`suchRectBreit`),
  die den echten Maßstab misst (Handys 20:9 / 16:9, 16:10-Tablets). Live-Frames behalten eine kurze Seite von
  ≥ 670 px (lange Seite ≤ 1600), sonst war das Draft auf 20:9 nur ~430 px hoch und die Porträts trafen nicht.
  `ScreenSizeVariantsTest` setzt beide Testbilder auf 20:9, 19,5:9, 16:9, 16:10 und 4:3 um und prüft Picks/Bans.
  Bekannte Lücke: 4:3 mit vertikal zentriertem Raster liest die leere Ban-Phase als Pick-Phase (Anker-Verschiebung).
- Testbild `screens/ipad-ban-empty-gemgrab-hardrockmine.jpg` (2000×1335, Ban-Phase am Anfang, Gem Grab):
  Ban-Phase, Modus und leere Slots werden erkannt.
- **PC-Spiegelung (WLAN), wie iOS „PC WLAN-Stream-Relay“:** `relay/MirrorRelayServer` (reines `java.net`,
  Port 47822, `/stream` MJPEG, `/obs`, `/Slengine-Live.bat`, `/Slengine-Live.html`, `/status`, `/health`,
  `/frame.jpg`, `/manifest.webmanifest`; Seiten aus `WiFiStreamRelayServer.swift` in `relay/RelayPages`),
  `relay/MirrorRelay` (Schalter + Qualität in SharedPreferences, JPEG-Encoder), Karte in `MainActivity`:
  IP verdeckt als `http://•••.•••.•••.•••:47822`, Auge zum Aufdecken, „Link kopieren“, „OBS-Link“,
  „30 FPS Flüssig“ / „HD Scharf“, „Neu starten“ bei Fehlern. Die Aufnahme läuft jetzt auf Thread
  `slengine-capture`, die Analyse auf `slengine-vision`, damit die Spiegelung nicht auf die Analyse wartet.
  Unterschied zu iOS: kein Loopback-Ingest-Socket (Aufnahme und Server sind ein Prozess) und keine
  `.local`-Adresse (Android veröffentlicht keinen mDNS-Hostnamen).
- **Overlay oben links + einklappbar (wie iPad-Bild-in-Bild):** startet bei jedem Live-Start oben links. Pfeil neben dem X
  oder Wischen über den linken Rand klappt es zu einer schmalen Lasche am Rand ein (Pfeil + Status-Punkt, am Rand
  hoch/runter ziehbar); Tippen auf die Lasche klappt es wieder auf.
- **Nächste offene Phase: 3 (Map-OCR mit ML Kit).**
