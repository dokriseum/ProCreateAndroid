# 10 – Performance & Qualität

## 1. Referenzgeräte

| Klasse | Gerät (Beispiel) | Ziel |
|---|---|---|
| High-End | Samsung Galaxy Tab S10 Ultra / S9 | Alle Budgets einhalten |
| Mittelklasse | Galaxy Tab S9 FE, Xiaomi Pad 6 | Budgets mit max. 4K-Leinwand |
| Einstieg | Lenovo Tab M10 Plus (Finger), Galaxy Tab A9+ | Nutzbar, reduzierte Ebenenzahl |

## 2. Budgets

| Metrik | Ziel High-End | Grenze Mittelklasse |
|---|---|---|
| Stift-zu-Pixel-Latenz (ohne Prediction, gemessen mit Highspeed-Kamera) | ≤ 25 ms | ≤ 40 ms |
| Wahrgenommene Latenz (mit Prediction) | ≤ 12 ms | ≤ 25 ms |
| Frame-Rate beim Malen | Display-Hz (120) | 60 |
| Frame-Rate Pan/Zoom/Rotate | 120 | 60 |
| Kaltstart bis Galerie | ≤ 800 ms | ≤ 1500 ms |
| Leinwand öffnen (4K, 20 Ebenen) | ≤ 600 ms | ≤ 1200 ms |
| Undo/Redo | ≤ 50 ms | ≤ 100 ms |
| Langsamstes Bild je Startpinsel (100, 500, 1000 px) | ≤ 33 ms | ≤ 100 ms |
| Absetzen bis fertiger Strich, je Startpinsel | ≤ 250 ms | ≤ 1000 ms |
| Max. Leinwand | 16384 × 16384 (wenige Ebenen) | 8192 × 8192 |
| Undo-Tiefe | 250 Schritte (konfigurierbar, RAM/Disk-Spill) | 100 |
| Speichern (Autosave) UI-Blockade | 0 ms (asynchron) | 0 ms |
| App-Größe (APK/AAB Download) | ≤ 60 MB | – |

**Messung in der App (Latenz-Overlay, nur Debug-Builds):** Pro Frame die Zeit vom Zeitstempel des jüngsten gezeichneten MotionEvents bis zur Übergabe (`eglSwapBuffers`) und – wo das Gerät `EGL_ANDROID_get_frame_timestamps` unterstützt – bis zur tatsächlichen Anzeige; jeweils letzter Wert, Mittel und Maximum über rund eine Sekunde, eingefärbt nach den Budgets oben. Die Latenz des Digitizers vor dem Event-Zeitstempel ist nicht enthalten: die Werte sind eine Untergrenze der Kameramessung und ersetzen sie nicht.

> **Stand M2-QA-02:** Performance-Gate mit Macrobenchmark (Modul `benchmark/`) gegen den Build-Typ `benchmark` der App (wie release, Debug-Schlüssel, profilierbar). Gemessen: Kaltstart bis Galerie und Leinwand öffnen (Zeit bis zur ersten Anzeige; die Leinwand ist eine eigene Messleinwand 3840 × 2160 mit 20 bemalten Ebenen, die die App im Build-Typ benchmark selbst anlegt), Malen und Verschieben/Zoomen (mittlere Dauer je Engine-Frame über die Spur `atelier.frame`, inklusive Übergabe an die Anzeige; der Kern zeichnet auf eigener Oberfläche, Frame-Metriken der Compose-Oberfläche sagen darüber nichts), Rückgängig (Spur `atelier.undo` um den Aufruf auf dem Main-Thread; das Nachzeichnen danach gehört zur Frame-Messung). Ziel (High-End) und Grenze (Mittelklasse) stehen in `benchmark/budgets.json`; `./gradlew :benchmark:perfGate` bricht über der Grenze ab. Die CI hat kein Gerät und prüft dort die APK-Größe (`:app:apkSizeGate`: Release-APK mit allen ABIs ≤ 60 MB, die Download-Größe aus dem App-Bundle ist kleiner). Nicht gemessen: Stift-zu-Pixel-Latenz (Latenz-Overlay bzw. Kamera), maximale Leinwand, Undo-Tiefe. Werte vom Emulator sind nicht maßgeblich (dort nur Bericht).

> **Stand M4-RD-02:** Das Gate malt zusätzlich mit jedem Startpinsel bei 100, 500 und 1000 px und schreibt langsamstes Bild und Zeit nach dem Absetzen als Tabelle nach `benchmark/build/reports/perf/startpinsel.md`. Die beiden Grenzen oben sind vorläufig, bis Werte von Referenzgeräten vorliegen.

## 3. Techniken (verbindlich)
- **Front-Buffer-Rendering** für den aktuellen Strich (Umsetzung: nativ über `EGL_KHR_mutable_render_buffer` bzw. `VK_KHR_shared_presentable_image`, siehe Architektur §4.2)
- **Motion Prediction**: `androidx.input:input-motionprediction`
- `View.requestUnbufferedDispatch()` für Stylus-Events
- Tile-basiertes Ebenenmodell (256²), Dirty-Rect-Rendering, Komposit-Cache „unter aktiver Ebene" und „über aktiver Ebene"
- Undo-Tiles komprimiert (LZ4) und bei Speicherdruck auf Disk ausgelagert (`onTrimMemory`)
  > **Stand M4-RD-01:** Bei `onTrimMemory` verlassen ruhende Ebenen die GPU, bei hoher Stufe auch den Arbeitsspeicher. Undo-Tiles sind komprimiert, liegen aber noch nicht auf dem Gerätespeicher.
- Arbeitslimit je Bild aus gemessener GPU-Zeit, Takt nach der Frame-Timeline, übersetzte Pipelines zwischen Starts (Spec 13 §1.3)
- Kein GC-Druck im Malpfad: Objekt-Pools, keine Allokationen pro Event in Kotlin; Hot Path in C++
- Hintergrund-Threads: Encoding (Zeitraffer), Speichern, Vorschau-Generierung – mit niedriger Priorität

## 4. Teststrategie

| Ebene | Werkzeug | Umfang |
|---|---|---|
| Unit (Kotlin) | JUnit5, MockK | Commands, Undo-Stack, Datenmodell, Parser |
| Unit (Native) | GoogleTest | Blend-Formeln, Dab-Generierung, Flood-Fill, QuickShape |
| Golden Images | eigenes Tool, Vergleich mit Toleranz | Pinsel, Füllmethoden, Filter, Export |
| UI | Compose UI Test, Espresso | Panels, Gesten (synthetische MotionEvents inkl. Stylus) |
| Stroke-Replay | Aufgezeichnete Stift-Sessions (JSON) | Deterministische Wiedergabe → Golden Image |
| Performance | Macrobenchmark, Perfetto-Traces | Latenz, Jank, Startzeit; CI-Gate |
| Robustheit | Monkey-Tests, Absturz während Speichern (Prozess-Kill) | Datenintegrität |

> **Stand M1-QA-01:** Stroke-Recorder in der Engine (`EngineFacade.startRecording`/`stopRecording`): zeichnet Pinsel, Pinselbilder, Ansicht und alle Eingabe-Samples in Anwendungsreihenfolge als JSON auf (Format `atelier-stroke-recording`, Version 1; Samples als Listen, Bilder als Base64). Die Wiedergabe ist deterministisch (Seed pro Strich, Zeitstempel für die Glättung) und vergleicht das fertig zusammengesetzte Bild mit einem Referenz-PNG, Toleranz pro Aufzeichnung (Standard ±2/255 je Kanal); Abweichungen ergeben ein Ist- und ein Differenzbild. Werkzeug: `tools/golden.sh` (prüfen, `update`, `generate`); die Referenzen stammen vom Emulator, andere GPUs können eigene Toleranzen brauchen. Ebenen-Befehle sind in Version 1 nicht enthalten (Aufzeichnungen gelten für die Startebene). Füllmethoden haben ihren eigenen Golden-Test gegen die CPU-Referenz (Spec 04 §8). Seit M1-BR-05 enthält der Pinsel das Werkzeug (`tool`; fehlt es, wird gemalt), ältere Aufzeichnungen bleiben gültig. Seit M1-BR-07 stehen Kopplungen unter `dynamics` (nur abweichende), `minDiameterRatio` wird beim Lesen umgerechnet; ein Sample trägt als elftes Element die Drehung um die Stiftachse, wenn sie gemeldet wurde.

## 5. Barrierefreiheit & Lokalisierung
- TalkBack-Labels für alle Bedienelemente, Mindest-Touch-Ziel 48 dp
- Kontrastmodus, skalierbare UI (Systemschriftgröße)
- Sprachen 1.0: Deutsch, Englisch; danach ES, FR, JA, KO, ZH, PT-BR

> **Stand M2-QA-02:** Ein Prüftest (`TalkBackAuditTest`, `GalleryTalkBackTest`) geht Leinwand, alle Panels der oberen Leiste samt der Tabs von Aktionen und Farbe sowie die Galerie durch: jedes antippbare Element braucht eine Beschriftung (Text, Inhaltsbeschreibung oder Zustand) und ein Berührungsziel von mindestens 48 dp; am Rand abgeschnittene Listeneinträge zählen erst ganz sichtbar. Schalter, deren Text daneben steht, tragen ihn als Inhaltsbeschreibung (`Modifier.spokenAs`). Alle Oberflächentexte gibt es auf Deutsch und Englisch (Lint prüft fehlende Übersetzungen); die Namen der Startpinsel und -Sets folgen der Systemsprache, solange sie nicht umbenannt sind. Offen: Kontrastmodus, Prüfung mit großer Systemschrift, Menüs und Dialoge im Prüftest.

## 6. Datenschutz
- Keine Telemetrie ohne Opt-in; Crash-Reports opt-in
- Lokales Protokoll ohne Bilder, Titel und Dateinamen; es verlässt das Gerät nur über „Teilen" (Spec 13 §1.2)
- Keine Netzwerkberechtigung im Kern (außer optionaler Pinsel-/Hilfe-Download später)
- Kamera nur bei Nutzung (Foto, Palette aus Kamera, Referenz Gesicht)
