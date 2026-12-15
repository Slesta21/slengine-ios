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

- **Vollständig native Android-App** (WebView-Hülle vollständig ersetzt):
  - `service/LiveOverlayService.kt`: Android 14/15 `mediaProjection` Foreground-Service + `ImageReader` (~5 FPS im Draft, ~1 FPS im Menü) + automatischer Portrait/Landscape-Wechsel.
  - `vision/`: `ReferenceMatcher` (`sle-ref.json`, `live-standard.json`, `bs-live-muster`), `DraftFrameAnalyzer` (Tablet + breites Android-Handy + Discord-Streams, Flash-Hold, Slant-Bans, Checkmark-ROI), `MapOcrRecognizer` (ML Kit on-device Map-OCR + eigene `DU`-Slot-Erkennung), `DraftStateTracker` (2-Frame-Lock, Draft nach Match halten, unveränderlicher First/Last Pick).
  - `engine/`: `SlengineApiClient` (`bs-slengine`, `ban-plaene.json`, `buildDuoPairs`, Schach-Bewertung `gradePick`, P11/Favoriten-Filter), `AccountEloService` (`bs-player`, `bs-draft`, 2:0/2:1/1:2/0:2 ELO), `SlengineSessionStore`.
  - `service/FloatingHudView.kt`: Direkt verschiebbares, interaktives Canvas-Overlay (Standard 2-Spalten, Kompakt, Bubble-Modus) mit echten Portraits, Duo-Picks, Schach-Noten & Bo3-ELO.
  - `ui/`: Native Jetpack Compose Oberfläche inkl. Screenshot-Tester, Map-/Brawler-/Favoriten-Picker & Account-Verbindung.
- Signiert mit dem festen `app/slengine-hobby.jks` Schlüssel → Updates installieren direkt über die alte APK (`android-latest` → `Slengine.apk`).
- Offen für später: Phase 7 (JVM-Screenshot-Unit-Tests & Emulator-Smoke-Test in Actions).
