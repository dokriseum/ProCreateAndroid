# 08 – Hilfswerkzeuge

## 1. Zeichenhilfe (Drawing Guide)

Aktionen > Leinwand > Zeichenhilfe (an/aus) + „Zeichenhilfe bearbeiten" (Editor im Vollbild).
Gemeinsame Optionen: Farbe der Hilfslinien (Farbtonbalken), Deckkraft, Dicke, **Assistiertes Zeichnen** (Striche rasten an Hilfe ein).

| Typ | Optionen |
|---|---|
| **2D-Raster** | Rastergröße (px/mm/in), Deckkraft, Dicke, verschiebbarer/rotierbarer Ursprung (blauer/grüner Knoten) |
| **Isometrisch** | Rastergröße, Ursprung, Drehung |
| **Perspektive** | 1-, 2-, 3-Punkt; Fluchtpunkte per Tippen setzen, ziehen, löschen (Tippen → Löschen); Horizontlinie |
| **Symmetrie** | Vertikal, Horizontal, Quadrant, Radial (8 Segmente); „Rotationssymmetrie" an/aus; Achse verschiebbar/drehbar |

- **Assistiertes Zeichnen** pro Ebene aktivierbar (Ebenen-Option „Zeichenhilfe") → Ebenen-Untertitel „Unterstützt"
- Perspektive-Assist: Strichrichtung wird auf Linie zum nächstgelegenen Fluchtpunkt bzw. horizontal/vertikal projiziert (Richtung aus erstem 10-px-Segment bestimmt)
- Symmetrie: Strich wird in Echtzeit gespiegelt/rotiert (Dab-Instanzen vervielfältigen, nicht nachträglich)

## 2. QuickShape
- Nach Strich am Ende halten (Standard 0,4 s, einstellbar) → Strich wird zur erkannten Form:
  **Linie, Bogen, Polylinie, Ellipse, Dreieck, Viereck**
- Nach dem Einrasten weiter halten + ziehen = Form skalieren/drehen (2. Finger = 15°-Schritte)
- Zweiten Finger auflegen während Halten → einrasten: Linie 15°-Schritte, Ellipse → Kreis, Rechteck → Quadrat, Polygon → gleichseitig
- Nach Erstellung Banner „Form bearbeiten": Knotenpunkte verschieben; Ellipse ↔ Kreis umschalten; Polygon-/Rechteck-Optionen
- Gilt auch für Wischen und Radieren
- Erkennung: Douglas-Peucker-Vereinfachung → Klassifikation über Fehlerschwellen (Linie, Kreis-Fit nach Kåsa, Ellipsen-Fit nach Fitzgibbon, Polygon mit Ecken-Detektion)
- Ersetzter Strich wird mit originaler Druckverteilung neu gerendert

## 3. StreamLine / Stabilisierung
Siehe Spec 03 §3.2 (pro Pinsel) und Spec 02 §4.2 (global).

## 4. Text
- Aktionen > Hinzufügen > Text hinzufügen → Textebene mit Platzhalter, Bildschirmtastatur
- Textfeld: Ziehen am Rahmen ändert Umbruchbreite; Text verschieben mit Transformieren
- Schnellleiste: Schriftart, Größe, Ausrichtung, Fett/Kursiv
- **Text bearbeiten (Aa)** Panel:
  - Schriftartliste (System + eigene, Import `.ttf/.otf/.ttc` per SAF oder Drag & Drop)
  - Stil (Schnitt), Größe (pt), Kerning, Tracking, Zeilenabstand, Grundlinie
  - Ausrichtung (links/zentriert/rechts/Blocksatz), Großbuchstaben, Unterstrichen, Kontur
  - Vertikaler Text (CJK)
  - Deckkraft
- Textebene bleibt editierbar bis „Rasterisieren"; Transformation (inkl. Verzerren/Warp) erfordert Rasterisierung (Dialog)
- Rendering: HarfBuzz + FreeType (Native) für Konsistenz, Shaping inkl. RTL

## 5. Referenz-Fenster
Aktionen > Leinwand > Referenz → schwebendes, skalierbares Fenster:
- **Leinwand:** verkleinerte Live-Ansicht des gesamten Dokuments
- **Bild:** importiertes Referenzbild (Pinch/Drehen innerhalb Fenster, Pipette aus Referenz möglich)
- **Gesicht:** Front-Kamera-Feed (optional, lokal, keine Aufnahme)
- Fenster: an Rand andocken, Größe ändern, minimieren

## 6. Animationsassistent (Animation Assist)
Aktionen > Leinwand > Animationsassistent → Zeitleiste unten.

- Jede Ebene/Gruppe der obersten Ebene = **1 Frame**; Zeitleiste zeigt Miniaturen
- Buttons: `Abspielen/Pause` · `Einstellungen` · `Frame hinzufügen`
- **Einstellungen:** Wiedergabemodus (Schleife / Ping-Pong / Einmal), Frames pro Sekunde (1–60), Zwiebelhaut-Frames (Keine–12), Zwiebelhaut-Deckkraft (0–100 %), Primärframe mischen (Standard aus), Zwiebelhaut-Farben (Standard: vorherige rot, folgende grün; wählbar)
- Frame-Optionen (Frame antippen): **Haltedauer** (Keine–120 Frames, gehaltene Frames grau), Duplizieren, Löschen, **Hintergrund** (nur Frame ganz links, max. einer, bleibt unten), **Vordergrund** (nur Frame ganz rechts, max. einer, bleibt oben); neue Frames können nicht an Vorder-/Hintergrund vorbei
- Frames per Drag in Zeitleiste umsortieren
- Export: Animiertes GIF, animiertes PNG, MP4, WebM (statt HEVC: beides anbieten, HEVC wenn Hardware-Encoder vorhanden), Frame-pro-Datei PNG
- Exportdialog: FPS, Größe (Webready/Max), Transparenter Hintergrund (GIF/APNG/WebM)

## 7. Zeitraffer (Time-lapse)
- Jede Änderung (Commit eines Commands) erzeugt optional einen Video-Frame
- Aufnahme in Leinwand-Auflösung skaliert auf gewählte Videoauflösung (1080p/2K/4K), Bildwiederholrate 30 fps
- Encoding im Hintergrund mit `MediaCodec` (H.264, HEVC wenn verfügbar), segmentweise Speicherung (je 300 Frames ein Segment)
- **Zeitraffer-Wiedergabe:** Vollbild, Scrubben mit Finger, Pinch
- **Export:** Volle Länge oder 30 Sekunden (intelligente Kürzung durch gleichmäßige Auslassung), optional mit Wasserzeichen/Signatur aus Künstlerprofil
- UI-Elemente erscheinen nie im Zeitraffer (wird aus Dokument gerendert, nicht vom Bildschirm)
- Undo-Schritte erscheinen im Zeitraffer als Rücknahme (wie Original)

## 8. 3D-Malen (Phase 3)
- Import `.obj` (mit UV), `.usdz` (über Konvertierung, optional), `.glb/.gltf` (Android-freundlich, empfohlen)
- Ansicht: Orbit/Pan/Zoom mit Gesten; Malen projiziert auf UV-Texturen (Raycast auf Mesh → UV → Dab in Textur-Raum)
- Ebenen pro Material/Texturset; Material-Kanäle: Farbe (Albedo), Metallisch, Rauheit (siehe Spec 03 §3.12)
- Lichtstudio: Umgebungslicht, bis 4 Lichtquellen (Farbe, Helligkeit, Position), Umgebungs-HDRI
- „Masken auf Netz anwenden" (Mesh-Selection) für sauberes Malen pro Netz
- Export: `.obj` + Texturen, `.glb`, Animation als Video (Drehteller)
- Renderer: Filament (Google, Apache-2.0) oder eigener PBR-Renderer im Vulkan-Kern

## 9. Externe Bildschirme / Präsentation
- Bei angeschlossenem Display (Samsung DeX, USB-C): Projekt-Leinwand zeigt nur das Kunstwerk ohne UI (Android `Presentation` API)

## 10. Akzeptanzkriterien
- [ ] Alle Zeichenhilfen + Assistiertes Zeichnen
- [ ] QuickShape-Erkennungsrate ≥ 95 % auf Testkorpus (200 handgezeichnete Formen)
- [ ] Animationsexport GIF/MP4 korrekt inkl. Haltedauer
- [ ] Zeitraffer-Aufnahme kostet < 2 ms pro Commit auf dem UI-Thread (Rest asynchron)
- [ ] Textebenen mit RTL- und CJK-Text korrekt

## 11. Seitenassistent (Page Assist) – neu aus Handbuch

Siehe referenz/R04 §5.
- Aktionen > Leinwand > Seitenassistent oder QuickMenu; jede Ebene/Gruppe = eine Seite; Zeitleiste wie Animationsassistent
- Einzelner PDF-Import aus der Galerie öffnet automatisch im Seitenassistenten
- Neue Seite rechts neben aktueller; Seitenoptionen Duplizieren, Löschen, **Hintergrund** (nur ganz links, max. eine)
- QuickMenu: Seitenassistent, Nächste Seite (legt am Ende neue an), Vorherige Seite
- Export als mehrseitiges PDF

**Akzeptanzkriterien:** [ ] 100-seitiges PDF importieren und flüssig blättern · [ ] Hintergrundseite liegt unter allen Seiten · [ ] Export-PDF mit korrekter Seitenreihenfolge

## Ergänzungen aus dem Handbuch (siehe referenz/R04)
- [ ] Zeichenhilfe-Editor zoomt auf das ganze Bild; Abbrechen/Fertig; erste Hilfe einer Leinwand = 2D-Raster, danach zuletzt genutzte
- [ ] Perspektive: Fluchtpunkte per Tippen (max. 3), Horizontlinie ziehbar
- [ ] Symmetrie: Standard Vertikal; Assistiertes Zeichnen bei Symmetrie standardmäßig an
- [ ] Zeichenassistent wirkt auch abseits der Linien; Ebenen-Label „Unterstützt"
- [ ] Text: **Texteingabe-Begleiter** (Doppeltipp); Vektortext darf über den Rand ragen; ohne Rasterisieren erlaubt: verschieben, gleichmäßig transformieren, Deckkraft, Maske, Clipping, Gruppieren; Großbuchstaben umkehrbar; Kontur; vertikal
- [ ] Mitgelieferte Schriften nur OFL/Apache (Ziel ~26, inkl. Arabisch, Devanagari, CJK, Thai)
- [ ] Animation: Zwiebelhaut beim ersten Öffnen an; Stopp durch Tippen auf Leinwand/Zeitleiste
- [ ] Zeitraffer: Standard an, 1080p „Gut"; Auflösung nur vor Projektbeginn änderbar; Pausieren mit Dialog **Löschen / Nicht löschen**; Wiedergabe 30 fps mit Laufzeitanzeige; private Ebenen fehlen im Export
- [ ] Referenz-Begleiter: Fenster-UI per Tippen ausblenden; Pipette im Leinwand-Modus
- [ ] 3D: Textursätze, Netzauswahl (Tippen; Modify + Tippen = alle), Material-Ebenen (Farbe, Rauheit, Metallisch), Basisebene, Durch Netz malen, 2D-Textur zeigen, 3D-Transformieren (Automatisch, Erweitert mit Steuerring, Projektion beidseitig/Tiefe), Lichtstudio (bis 4 Lichter, Umgebung mit Belichtung 0–500 %, eigene CC0-HDRIs), Drehteller-Export (Drehen/Schwingen, Dauer, Zoomdistanz, Easing; MP4 720p/1080p/4K/Quadrat), Textur-Export (AO, Farbe, Metallisch, Normal, Rauheit)
- [ ] 3D-Import: OBJ (auch Ordner mit Texturen), glTF/GLB; USDZ optional
