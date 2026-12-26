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
2. **Kein Emulator im Claude-Container** (kein KVM). Kompilieren, Unit- und Bildtests gehen lokal, der
   Emulator läuft nur in GitHub Actions.
3. **Kein Testgerät vorhanden.** Erkennung wird mit Screenshots getestet, die fertige APK im Emulator (Abschnitt 5).
4. **iOS-App nicht verändern.** Nur `android-app/**` und `.github/workflows/build-android-apk.yml`.
5. **Release:** Nur Builds auf `main` aktualisieren `android-latest`, und nur wenn der Emulator-Test grün ist. Arbeiten auf dem Arbeitszweig,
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
- **Fix Dezember 2026 – Picks/Bans wurden nie erkannt:** Der alte Lader in `ReferenceMatcher` erwartete
  `{"b":{…},"r":{…},"x":{…}}`, die Dateien sind aber `{"p":[{k,v:base64}],"pb":[…]}` bzw. `{"p":[{k,v:[…]}],"b":[…]}`.
  Ergebnis: 0 Referenzen, jeder Slot „belegt“, aber ohne Brawler – nur die Map (OCR) kam an.
  Jetzt: `ReferenceMatcher` = Fassade über `ReferenceEngine` (iOS-genaue Portierung inkl. Schwellen, `util/MiniJson`),
  Netz-Aktualisierung alle 6 h mit Cache. `DraftFrameAnalyzer` ist ein Adapter auf `vision/core/DraftFrameAnalyzer`
  (1:1 aus `DraftFrameAnalyzer.swift`), die Typen für Tracker/OCR/Dienst sind unverändert.
- **Bildschirmgrößen (bewusste Abweichung von iOS):** `vision/LiveCaptureSize` hält die kurze Seite der Aufnahme bei
  ≥ 670 px (lange Seite ≤ 1600), sonst ist das Draft auf 20:9 nur ~430 px hoch. `core.DraftFrameAnalyzer.vollTab`
  rechnet die Rasterhöhe immer als `w · 1397/2000` (das Spiel schneidet flachere Bildschirme unten ab), prüft auch
  vertikal zentriert und überspringt Proben außerhalb; flachere Bilder versuchen zuerst die Rote-Box-Suche.
- **Tests (laufen in Actions vor dem Build):** `DraftRecognitionTest` – beide Screenshots nativ und umgesetzt auf
  20:9, 19,5:9, 16:9, 16:10, 4:3 (Picks Mandy/Max/Barley vs. Najia/Berry, ≥ 5/6 Bans, First Pick, Zug, Modus,
  leere Ban-Phase), Tracker sperrt Picks/Bans auf 20:9, Referenzen > 1000. `MirrorRelayServerTest` für die Spiegelung.
- **Overlay:** startet oben rechts. „—“ oder Wischen über den rechten Rand klappt es zu einer schmalen Lasche am
  rechten Rand ein (wie iPad-Bild-in-Bild; Pfeil + Punkt in Gewinnchancen-Farbe, am Rand hoch/runter ziehbar),
  Tippen klappt es an der alten Stelle wieder auf.
- **PC WLAN-Spiegelung (wie iOS „PC WLAN-Stream-Relay“):** `relay/MirrorRelayServer` (Port 47822, `/stream` MJPEG,
  `/obs`, `/Slengine-Live.bat`, `/Slengine-Live.html`, `/status`, …; Seiten aus `WiFiStreamRelayServer.swift`),
  `relay/MirrorRelay` (Schalter/Qualität, JPEG auf eigenem Thread `SlengineRelay`), Karte `ui/RelayCard`:
  IP verdeckt `http://•••.•••.•••.•••:47822`, Auge, „Link kopieren“, „OBS-Link“, „30 FPS Flüssig“ / „HD Scharf“.
  Kein `.local`-Name (Android veröffentlicht keinen mDNS-Hostnamen).
- **Drehen (Dezember 2026):** Ab Android 14 darf eine MediaProjection nur einmal `createVirtualDisplay` aufrufen. Beim
  Drehen wird der virtuelle Bildschirm deshalb nur per `resize` + neuer `ImageReader`-Fläche angepasst (vorher: Absturz,
  Overlay weg). Das Overlay geht danach an die für dieses Format gemerkte Stelle (sonst oben rechts). Testbild `phone-portrait-ban-bounty-hideout.jpg`
  (Handy hochkant, Spiel als Band, HUD darüber) wird als Ban-Phase / Bounty erkannt.
- **Nutzer-Screenshots (Dezember 2026):** (1) 20:9-Handy: das Spiel schneidet den Draft unten ab; `probeCount`
  verwarf deshalb jeden Kandidaten (Probe außerhalb → −1), nichts wurde erkannt, auch die Map-Ausschnitt-Position
  war falsch. Jetzt zählen nur sichtbare Proben (min. 5). (2) 3:2-Tablet: MediaProjection nimmt unser HUD mit auf;
  es lag über dem blauen Team und hat die Suche verfälscht. Der Dienst gibt die HUD-Position als `occlusion` an den
  Analyzer; Proben und Slots darunter werden übersprungen (Slot = „keine Info“, Tracker behält den Stand).
  (3) Die zugeklappte Lasche stand mitten im Bild: `resources.displayMetrics` des Dienstes war kleiner als der
  Bildschirm; Position jetzt aus `getRealMetrics` wie die Aufnahme. Tests: `widePhoneWithCutGridAndHud`,
  `tabletWithHudOverTheBlueTeam`.
- **Gem-Grab-Screenshots (Dezember 2026):** Der Bull-Bann wurde erkannt, das HUD zeichnete ihn aber 20 dp klein mit
  rotem Strich übers Gesicht. Bans jetzt 27 dp mit Bann-Zeichen in der Ecke. First Pick: in der Pick-Phase wird
  jetzt auch die Reihenfolge-Ziffer der ersten blauen Reihe gelesen („1“ = Blau, „2“ = Rot), wenn Zeile 3 keine 5/6
  zeigt. `DraftStateTracker.kt` ist jetzt eine Zeile-für-Zeile-Portierung von `DraftStateTracker.swift` (vorher
  eigenständig geschrieben, u. a. First Pick: iOS braucht 3 stabile Frames zum Setzen und 5 zum Ändern, Phasen-
  wechsel erst nach 18 Ban-Frames, Pick-Entsperren nach 3 Frames ohne Haken, Ban-Selbstkorrektur nach 3 Frames). HUD-Größe: Pinch auf der Karte oder Griff unten rechts, 0,55–1,35, Standard 0,82, gespeichert in
  `slengine_hud/hud_scale`.
- **Nori-Fehler (Dezember 2026):** Shelly- und Bull-Banns wurden auf dem Gerät als Nori angezeigt. Ursache: Der Online-
  Refresh `bs-live-muster?standard=1` (t = 1794918307904, 495 Bans) ist älter als das gebündelte `live-standard.json`
  (t = 1795715659074, 540 Bans) und hat es ersetzt (iOS macht das genauso). Jetzt wird ein Standard-Satz mit älterem
  `t` abgelehnt; geladen wird erst das Asset, dann der Cache. Test `olderOnlineStandardDoesNotReplaceBundledBans`.

- **Bewertung nur über GET (Website-Build 816):** `bs-slengine` lehnt App-POSTs mit 403 ab. Die Website hat den GET-Weg für die Apps ausgebaut, und Android nutzt nur noch ihn: `GET bs-slengine?map&erst&a&b&bans&seite&ra&rb&modell=ranked|pro&stil&fak=111111&n=40&voll=1`. Die Antwort liefert chance, vorschlaege (sieg, jetzt, linie), sicher {q,n} und matchups {tau,wir,sie,mx,schlecht}. Daraus entstehen wie bei iOS P11/Favoriten-Filter, Duo-Paare (Partner aus `linie`), Konfidenz, Matchup-Zusammenfassung und Konter-Warnung (`schlecht`, ≥ 2,2 Punkte). Pick-Noten nutzen zwei GETs (vor und nach dem Pick). Gründe (`gruende`) und `lvKonter` gibt es per GET nicht. Limit: 3000 Anfragen pro IP und Tag, deshalb wird nur bei geänderter changeSignature angefragt. Stile wie iOS: zahlen, sicher, konter, team, meta, auto.
- **Overlay wie iOS (`drawSlesdraftsOverlay`):** Die rechte Hälfte zeigt die Augenbraue (DU BIST DRAN / GEGNER AM ZUG / DOPPEL-PICK / BESTER BAN, P11/FAV) und die weiße #1-Karte mit großem „+X“ (Punkte gegenüber der jetzigen Teamchance, `formatPoints`). Darunter folgen die Konter-Leiste, ELO oder Bo3 · Vorsprung, die Karten #2–#4 und beim Warten „<Map> · Rechne …“. Alte Vorschläge bleiben nur für denselben Zug stehen (`pendingEvaluation`). Maße in iOS-Einheiten × 0,56 (`u()`), weil die Android-Karte ~448 dp statt 800 px breit ist.
- **LiveDraftHold + Benachrichtigung:** Der fertige Draft bleibt stehen, bis ein neuer Brawler oder eine neue Map auftaucht (iOS `shouldKeepHeld`; Android gibt ihn bei neuer Map frei). Der Top-Vorschlag steht in der stillen Service-Benachrichtigung (iOS `postRecommendationBanner`).

- **iOS 753a305 übernommen:** Pick-Matching prüft die Community-Muster (`p2`) erst nach `sle-ref.json` und nur, wenn beide übereinstimmen oder sle-ref < 0,46 liegt. Fehlt der Brawler in sle-ref ganz (Thunder Frogs), gilt p2 (iOS 118d06f). Grund: falsch beschriftete Muster (Brock → GUS, Gray → EDGAR, Cord → BULL). LiveDraftHold gibt ohne in diesem Frame gelesene Map nie frei (`DraftSnapshot.mapRecognized`) und gibt bei anderer Map sofort frei. Im Overlay ersetzt „Deine Wahl: <Hover> <Δ> · <Note>“ die ELO-Zeile. Große Werte werden verkleinert statt abgeschnitten (`fitTextSize`).
- **iOS 33e9be4 + 003f2f4 übernommen:** Halten wie die Website (`lvSperren`): Ein kompletter Draft wird nur durch eine Ban-Phase freigegeben, als Rückfall auch durch eine andere Map mit fremden Brawlern. Derselbe Draft (Teilmenge, gleiche Picks, gleiche Map) läuft sofort durch. Die ELO-Vorhersage kommt nur noch aus der echten Lobby (`AccountEloService.lobbyEloEstimate`, `isExactLobby`). Ein kompletter gehaltener Draft wird erst ersetzt, wenn mindestens 3 s lang neue Draft-Frames kommen, ohne Lücke über 3 s. P11 und Favoriten filtern den eigenen Pick streng, auch wenn nichts übrig bleibt. Das HUD zeigt dann „Kein P11/Favorit passt“ (Android-Zusatz).
- **Klar-Look (iOS d92625d), teilweise übernommen:**
  - Schrift Inter 700 (`res/font/inter_700.ttf`, Lizenz `Inter-OFL.txt`) mit Tabellenziffern.
  - Werte ab zwei Vorkommastellen ohne Nachkommastelle („+14“).
  - Map-Anzeigename statt Schlüssel (`MapCatalog.displayName`).
  - Team-Zeilen ohne Farbstreifen, mit kleinem BLAU/ROT und „FP“ darunter; neutrale Linie für den aktiven Zug.
  - Endkarte nur mit Satz-Chance, Urteil, „Elo 2:0 …“ und „Erwartet ±X“.
  - Noch offen: Noten-Symbole im Website-Stil und Rang-Icon mit Name unter jedem Porträt.
- **iOS 51eb83a übernommen:** Ist ein Pick-Slot fest, aber ohne sicheren Treffer, wird er einmal ohne Ban-Ausschluss erneut gematcht. Das gilt nur, wenn Bans erkannt sind. Der Treffer zählt nur, wenn er in den Bans steht, mit Score ≥ 0,85 und Abstand ≥ 0,12. Die Eindeutigkeitsregel im Tracker entfernt dann den falschen Ban. Ein b2-Ban-Treffer zählt nicht, wenn std einen anderen Brawler mit ≥ 0,84 nennt (Amber → BROCK).
- **iOS 258c75f übernommen:** Falsch beschriftete Community-Muster werden beim Laden aussortiert (`ReferenceEngine.refreshCommunityFilterLocked`). p2 wird gegen standard.p und sle-ref (rot und blau) geprüft, b2 gegen standard.b. Ein Muster fliegt raus, wenn sein Key dort bekannt ist, der beste Treffer auf einen anderen Key ≥ 0,90 liegt und den besten auf den eigenen Key um ≥ 0,08 übertrifft. Unbekannte Keys bleiben. Mit dem Community-Satz vom 17.12. fallen 28 von 761 p2 und 1 von 1200 b2 weg; auf Android sind die b2 auf 1200 gekappt, iOS prüft 3651.
- **Android-Fix Spielfeld-Unterkante (Nutzer-Screenshots 17.12.):** `suchRectBreit` und `findAnchor` suchten die Unterkante der roten Pick-Boxen über 2–3 Zeilen Hintergrund-Rot. Ein rotes Porträt in der Box (Clancy, Grom mit roter Kapuze) enthält solche Läufe, dann lag das Raster ~50 px zu hoch, alle Picks wurden an falschen Stellen gelesen und das zwischengespeicherte Rechteck hielt das für die nächsten Frames. Jetzt zählt eine Kante nur, wenn die 30 Rasterpunkte darunter zu ≥ 75 % Hintergrund sind (`mostlyBackground`). Test: `DraftRecognitionTest.phonePicksWithRedPortraitsInTheRedBoxes` mit drei echten 20:9-Screenshots (Pinball Dreams, Parallel Plays, Belle's Rock). iOS hat denselben Code und wurde informiert.
- **Aus iOS Build 49 (d48a607, 5b774a3) übernommen:**
  - Kein Geister-Draft auf dem Siegbildschirm: `panelCoverage` verlangt ≥ 45 % einheitliche Rotfläche und ≥ 12 % Teamblau. Android-Zusatz: Punkte unter dem HUD zählen nicht; ist ein Bereich fast ganz verdeckt, entfällt die Prüfung.
  - Bewertung für jeden Pick: `SlengineSessionStore.gradeMissingPicks` + `DraftSnapshot.stateAround` (auch Doppelpicks, Start mitten im Draft, 3 Versuche). Vorher nur bei genau einem neuen Pick.
  - Lobby-Elo: Android fragte `bs-draft` mit `since`/`map` und las `players`; beides kennt der Server nicht. Jetzt `engine/LobbyElo` mit `ab`/`ma`/`br`/`geg` und `spieler` sowie der Website-Formel (`lvEloErg`). Suche ab 4 Picks, einmal neu bei 6 Picks, bis der Satz beendet ist; bleibt bis zum nächsten Draft und wird dann gelöscht. **Noch nicht mit einem echten Match getestet.** Android-Abweichung: nach Ablauf der Suche kein erneuter Start für denselben Draft.
  - Tests: `LobbyEloTest`, `DraftRecognitionTest.unevenRedIsNoDraft`.
- **Website Build 867 übernommen (Erkennung unabhängig von Gerät und Farbe):**
  - `core/FreeFrameFinder` (`suchRectFrei`/`freiPruef`): Rahmen nur über Farbverhältnisse und die sechs Kanten der roten Boxen; läuft vor den alten Suchen, die als Reserve bleiben. Android-Zusätze: HUD-Pixel zählen nie; zweiter, lockerer Blau-Durchgang für die hellblaue aktive Zeile im Nachtmodus.
  - `core/ColorNormalizer` (`farbNorm`/`farbAnwenden`): 3×3-Farbkorrektur ab Abweichung 26, alle 8 Bilder neu gemessen.
  - `ReferenceEngine.matchBanAligned` (`banFinden`/`lvBanFinden`): feine Ausrichtung ±12, ±6 %; bei Rot ohne die oberen 30 %. Android-Zusatz: Bleibt das Ergebnis offen, gelten die alten Regeln weiter. Erfolglose Vergleiche werden zwischengespeichert (`banMisses`).
  - `core/SoftText` + `MapNameMatcher` + `GameFontRenderer` (`maskeWeich`/`lvMapWeich`): Mapname in der Spielschrift (Lilita One, OFL). Läuft vor ML Kit; OCR nur, wenn der Name nicht sicher ist. Android-Zusatz: sicher auch ab 0,84 mit Abstand > 0,10.
  - Messung an 17 echten Bildern, vorher → nachher: normal Picks 32/33 → 33/33, Bans 52/56 → 56/56; dunkel Rahmen 0/17 → 16/17; blass Rahmen 6/17 → 16/17 und Picks 0/33 → 33/33; falsch gelesen immer 0. Offen: HUD über den blauen Zeilen und zugleich dunkel/blass.
  - Aus iOS 5cb40cf übernommen: Community-Filter für Bans zusätzlich auf den unteren 70 % (ein b2-Muster "BROCK" zeigt Amber); Reserve-Durchgang der Rahmensuche nur mit Grenzpunkten im Rot des Blocks (Ban-Phase auf Tablets). Im Android-Bildersatz ohne messbaren Unterschied.
  - Website Build 868: `readBanZiffer` zählt auch Spalten durch die Ziffer selbst (> 14 % Weiß, Weiß + Schwarz > 65 %). First Pick 70 → 71 von 81 Varianten, 0 falsch. Nicht übernommen: `pickFein`.
  - Tests: `DraftRecognitionTest.colorsAndDimmingDoNotMatter`, `mapNamesInTheGameFontAreDistinct`.
- **App-Kennung + Server-Pause (iOS 89156ba, Website Build 819–821):** Alle OkHttp-Clients senden an slesdrafts.com `x-sd-app: android/<versionName>+<versionCode>` (`engine/SlesdraftsApp.interceptor`). Die Version wird in `SlengineSessionStore.init` aus dem PackageManager gesetzt, versionCode ist die GitHub-Run-Nummer. Ein 503 mit „paus“ im Body pausiert für 5 Minuten alle slesdrafts.com-Anfragen (`PausedException`, keine Wiederholung). Das HUD zeigt dann „PAUSE“ in der Kopfzeile und „Slengine pausiert · Neuer Versuch in 5 Min.“.
- **Boost-Brawler (iOS 50c9453, Website Build 838):** `model/BoostCatalog` lädt `boost.json` beim Start (no-cache, mit x-sd-app), speichert die Datei in den Prefs `slengine_boost/boost_v1` und behält die alte Liste bei Fehlern, 404 oder Nicht-JSON. Ist `bis` gesetzt und vorbei, ist die Liste leer. `ConnectedAccount.ownedP11Keys` = eigene Power ≥ 11 ∪ Boost, aber nur bei bekannten Account-Powers. Am 17.12. lieferte `boost.json` aus der Build-Umgebung noch die HTML-Seite.
- **Oberfläche wie die Website (23.12.):** `MainScreen.kt` neu, Verlauf, Zeugnis und Matchups wie auf iOS. Bildtests `MainScreenShotTest` liegen in `src/testDebug` (im Release-Lauf fehlt die Test-Activity), Zahlenvergleich `WebsiteParityTest`.
- **Neues Design wie Website 895–897 (23.12.):** untere Leiste (Draften, Verlauf, Ich, Einstellungen), `ui/Stage.kt` = Draft-Bühne mit
  Figuren (`model/FigureCatalog`, Maße und Bildnamen in `assets/figuren.json`, erzeugt aus `figur-mass.json` der Website; neue Brawler dort
  nachtragen), `ui/Pages.kt` = Verlauf, Ich, Einstellungen. Icons nur über `Glyph` (`ui/Parts.kt`), auch im schwebenden Fenster.
- **Texte:** `t("de","en")` in Compose, `tx("de","en")` überall sonst. Jeder neue englische Text muss in beide `sprachen.json` (iOS + Android gleich).
- **Direkt-Download ohne Play Store:** `engine/Updates` vergleicht `android.json` neben der APK im Release mit der eigenen Version und bietet die
  neue APK an. Hinweis „auf eigene Gefahr“ unten in den Einstellungen und in der Release-Notiz.
- **Emulator-Test:** `emulator/test.py` benutzt die fertige (mit R8 verkleinerte) APK auf Android 10, 14 und 15: alle Seiten, Draft von Hand, Live über
  zwei echten Draft-Bildern (`emulator/screen` = kleine Helfer-App), Formatwechsel, Stoppen. Bilder als Artefakt `Emulator-<api>`.
- **Fenster verdeckt etwas (23.12.):** `core/DraftFrameAnalyzer` liefert `areas` (Porträt + Häkchen je Pick, Bans, Mapname) und `isHidden`. Ein schon
  bekannter Pick unter dem Fenster bleibt; bei unbekanntem verdecktem Platz werden weder First Pick noch Zug aus der Pick-Zahl geschlossen.
  `service/OverlayPlacement` (reines Kotlin): Hinweis `HudNotice` nur für noch nicht gelesene Plätze, nächste freie Stelle für „Verschieben“.
  Ohne eigene Position (Prefs `slengine_hud`, je Quer-/Hochformat) weicht das Fenster von selbst aus. X beendet Live erst beim zweiten Tippen. Ist die eigene App offen (nicht im geteilten Bildschirm), ist das Fenster ausgeblendet.
  Tests: `CoveredPlacesTest`, Bilder `hud-verdeckt*`/`hud-unlesbar`, Emulator-Abschnitt „covered pick“. iOS hat das noch nicht.
- **Fenster-Inhalt (24.12.):** Vorschlag mit flachen Icons (Wunsch von Slesta), darunter „Gegner danach“ (`PickRecommendation.replies`) und der stärkste freie
  Konter (`SlengineEvaluation.openCounter`, nur wenn der Gegner noch pickt). Schwacher Pick: Bild des besten Picks in der Ecke. 3D-Figur nur in der
  kurzen Meldung nach einem Pick (`drawPickMessage`). Beides wählbar: Einstellungen → Schwebendes Fenster (`overlayFigures`, `pickMessage`). Wahl vor dem Bestätigen: gestrichelter Rahmen mit Note. iOS hat das noch nicht.
- **Drehen:** altes Bildziel erst nach 1 s schließen; kommt danach kein Bild, wird es neu verbunden (`checkCapture`, Android 10).
- **Gemeinsamer Bildersatz:** `src/test/resources/screens/soll.json` enthält die Soll-Werte je Screenshot, iOS prüft damit in `ios-screenshots.yml`. Neue Bilder dort mit eintragen.

- **Sieben Fenster-Stile (24.12.):** `OverlayStyle` (Klassisch = Standard, Übertragung, Karten, Insel, Sockel, Seitenleiste `FUGE`, Im Spiel). Klassisch zeichnet
  `FloatingHudView` selbst, alle anderen `service/HudStyles.kt`. Durchsichtige Fensterflächen fangen Tipper ab, darum besteht ein Stil aus mehreren Fenstern
  (`parts()`, `HudPart`), die dasselbe Bild versetzt zeigen; `LiveOverlayService.applyWindows()` ist die einzige Stelle, die Fenster setzt. `hudParams` ist nur
  das gedachte Rechteck. Größe und Platz werden je Stil gemerkt (`scaleKey`, `posKey`): zwei Finger, Menü −/+, Regler in den Einstellungen. „Im Spiel“ legt Schilder
  nur auf Stellen, die die Erkennung nicht braucht. Bilder je Stil und Zustand: `HudStylesTest` mit `SLES_SHOTS` (Hintergrund `SLES_BACKDROP`). iOS hat die Stile noch nicht.
- **Fenster über dem roten Feld (Android 10 mit Knopfleiste):** Tablet- und Handy-Messpunkte werden getrennt gezählt, verdeckte Messpunkte verwerfen das gemerkte
  Spielfeld nicht mehr (`stillThereUnderHud`). Wird Live erst gestartet, wenn das Fenster schon fast das ganze rote Feld verdeckt, findet die Suche den Draft weiterhin nicht.
- **Durchtippen (24.12., Nutzerwunsch):** `SlengineSettings.tapThrough`. Alle Fenster bekommen `FLAG_NOT_TOUCHABLE` und werden leicht durchsichtig, weil Android 12+ Tipper
  sonst nicht durchlässt (`maximumObscuringOpacityForTouch`, Fenster einer App zählen zusammen → Teile dürfen sich nicht überlappen). Nur `HudLock` (Schloss an der Stelle
  des Menüknopfs) bleibt bedienbar. Bei Verdeckt-Hinweis, offenem Menü und Randlasche ist das Fenster immer bedienbar (`FloatingHudView.locked`).
- **Offenes Layout wie die neue Website (25.12.):** keine Karten mehr auf den Seiten. `Section` (`ui/Parts.kt`) = Gruppe ohne Kasten, `SectionTitle` = große Überschrift, `bleed` = Bild bis an
  beide Ränder (Draft-Bühne), `barSpace()` = Platz unter der schwebenden Leiste, an jedes Seitenende. `Card` nur noch im Hinweis vor dem ersten Start.
- **An Live erinnern (25.12., Nutzerwunsch, standardmäßig aus):** `service/LiveReminderService` fragt alle 2,5 s die Nutzungsdaten von Android (`GameWatch`), ob Brawl Stars vorne ist, und zeigt dann
  `LiveOffNotice` über dem Spiel, wenn Live aus ist: einmal je Besuch (`ReminderRule`), 10 s lang. Kein Zugriff auf Bildschirm oder Spiel. Braucht „Über anderen Apps einblenden“ und
  „Nutzungsdatenzugriff“, startet nach Neustart und App-Update von selbst (`LiveReminderStart`). „Live starten“ öffnet den Aufnahme-Dialog und danach wieder das Spiel. Im Emulator-Test noch nicht enthalten.
