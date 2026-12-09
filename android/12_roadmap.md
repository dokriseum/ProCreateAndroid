# 12 – Roadmap & Aufgabenpakete

Jedes Paket hat eine ID `M<Meilenstein>-<Bereich>-<Nr>`, Abhängigkeiten und referenziert Spec-Abschnitte. Pro Arbeitsschritt wird genau ein Paket bearbeitet.

Bereiche: `SET` Setup · `IN` Eingabe · `RD` Rendering · `BR` Pinsel · `LY` Ebenen · `UI` Oberfläche · `CL` Farbe · `IO` Dateien · `SEL` Auswahl/Transform · `FX` Anpassungen · `TL` Hilfswerkzeuge · `QA` Qualität

---

## M0 – Fundament (Ziel: „ein Strich auf dem Bildschirm")

| ID | Aufgabe | Abh. | Spec |
|---|---|---|---|
| M0-SET-01 ✅ | Gradle-Multimodul-Projekt laut Architektur §10, Hilt, Compose, CMake-Integration, CI (Build + Tests) | – | 11 §10 |
| M0-SET-02 ✅ | JNI-Brücke `EngineFacade` mit Lebenszyklus (create/destroy, Surface attach/detach) | 01 | 11 §2 |
| M0-RD-01 ✅ | RHI-Grundgerüst + GLES-Backend: Clear, Textur, Quad zeichnen auf `SurfaceView` | 02 | 11 §4 |
| M0-IN-01 ✅ | Stylus-Event-Erfassung inkl. historischer Samples, Ringbuffer zum Render-Thread | 02 | 02 §3.2, 11 §7 |
| M0-BR-01 ✅ | Runder Pinsel: Dab-Resampling mit Abstand, Druck → Größe, Instanced Rendering | RD-01, IN-01 | 03 §2 |
| M0-RD-02 ✅ | Front-Buffer-Rendering + Motion Prediction | BR-01 | 10 §3 |
| M0-QA-01 ✅ | Latenz-Messwerkzeug (In-App-Overlay: Event-Zeit → Present-Zeit) | RD-02 | 10 §2 |

**Exit-Kriterium:** Auf Referenzgerät flüssiger, druckempfindlicher Strich, Latenz-Overlay zeigt Werte innerhalb Mittelklasse-Budget.

## M1 – MVP Malen (Ziel: interne Alpha)

| ID | Aufgabe | Abh. | Spec |
|---|---|---|---|
| M1-RD-01 ✅ | Tile-System (256², sparse), Ebenen-Compositing mit Caches | M0 | 11 §4.3–4.4 |
| M1-RD-02 ✅ | Vulkan-Backend (Parität zu GLES) mit Front-Buffer über geteiltes Bild bzw. Mailbox und Anzeigezeitpunkten; gemeinsame GLSL-Quellen für beide Backends (SPIR-V per glslc zur Build-Zeit); Backend-Auswahl beim Start (Prüfung, Blockliste, Systemeigenschaft `debug.atelier.renderer`, Rückfall auf GLES); GPU-Tests und Golden-Images laufen je Backend. Blockliste noch leer bis zu Gerätetests | RD-01 | 11 §4.1 |
| M1-LY-01 ✅ | Dokumentmodell + Ebenen (Raster, Hintergrund), Sichtbarkeit, Deckkraft | RD-01 | 04, 11 §5 |
| M1-LY-02 ✅ | Füllmethoden alle 27 (GPU + CPU-Referenz + Golden-Tests) | LY-01 | 04 §5 |
| M1-LY-03 ✅ | Ebenen-Panel UI mit Gesten (Wischen, Drag, Merge-Pinch); Gruppen und Alpha-Sperre folgen mit M2-LY-04, die 2-Finger-Gesten mit M1-IN-02 bzw. M2-SEL-01 | LY-01 | 04 §1 |
| M1-UI-01 ✅ | Command-System + Undo/Redo (Tile-Snapshots); 2-Finger-Tipp folgt mit M1-IN-02, Auslagern auf Disk später | LY-01 | 11 §6 |
| M1-UI-02 ✅ | Canvas-Screen: obere Leisten, Seitenleiste (Größe/Deckkraft/Undo/Redo); Funktionen späterer Pakete sichtbar, aber deaktiviert; Links/Rechts-Einstellung und Vollbild folgen mit den Einstellungen bzw. M1-IN-02 | UI-01 | 02 §1 |
| M1-IN-02 ✅ | Gesten: Pinch/Pan/Rotate, 2-/3-Finger-Tipp, Fit-Flick, Palm Rejection; dazu 4-Finger-Vollbild und Pixel ohne Glättung über 400 %; Gesten-Einstellungen, Wischgesten und Mipmaps folgen | M0 | 02 §2–3 |
| M1-BR-02 ✅ | Shape + Grain (Bewegend/Texturiert), Rotation, Streuung, Jitter, Fluss; dazu Anzahl, Spiegeln, Rundheit, Azimut, Körnungstiefe und Seed pro Strich. Bedienung folgt mit Bibliothek (BR-06) und Pinselstudio (M2-BR-07); Rundheits-Graph, Körnungs-Füllmethoden, Helligkeit/Kontrast und Filterstufen folgen | M0-BR-01 | 03 §3.4–3.5 |
| M1-BR-03 ✅ | Rendering-Modi (Lasuren, Mischungen) mit Strich-Puffer (RGBA16F, sonst RGBA8); Mischungen malen direkt mit Undo-Snapshots pro Tile. Formeln vorläufig, Abgleich mit Golden-Images (M1-QA-01) und Künstler:innen-Panel folgt; übrige Blending-Parameter aus §3.6 folgen | BR-02 | 03 §4 |
| M1-BR-04 ✅ | StreamLine / Stabilisierung / Bewegungsfilter, Verjüngung; dazu zentripetale Catmull-Rom-Interpolation. Verjüngungs-Druck, klassische Verjüngung, Spitzenanimation und die globalen Glättungs-Einstellungen (Spec 02 §4.2) folgen | BR-02 | 03 §3.2–3.3 |
| M1-BR-05 ✅ | Radieren + Wischen mit Form, Körnung und Rendering-Modus des Pinsels; Stift-Rückseite radiert. Eigene Pinsel je Werkzeug und „mit aktuellem Pinsel übernehmen" folgen mit BR-06, Alpha-Sperre mit M2-LY-04, Wisch-Zug und Nassmischung mit dem Pinselstudio | BR-03 | 03 §5–6 |
| M1-BR-06 ✅ | Pinselbibliothek UI + 30 eigene Startpinsel in sechs Sets (Form- und Körnungsbilder errechnet, `:core:brushes`); Zuletzt verwendet, Anheften, Duplizieren, Umbenennen, Verschieben, Sets; Pinsel und Slider-Werte je Werkzeug. Suche, Ziehen zum Umsortieren, Teilen/Import, zweite Bibliothek, Bibliotheken als Ordner und Dual Brush folgen | BR-03 | 03 §1 |
| M1-BR-07 ✅ | Modulationssystem: Größe, Fluss, Rundheit, Körnungstiefe und Jitter je Basiswert × Kopplung an Druck (Kurve), Neigung (Schwelle) und Drehung; Neigung und Drehung laufen durch Eingabe, Glättung und Aufzeichnung. Kopplung weiterer Parameter (Härte, Rendering-Werte, Nassmischung) und die Bedienung im Pinselstudio folgen mit M2-BR-07 | BR-02 | 03 §3.0 |
| M1-CL-01 ✅ | Farbpanel: Scheibe, Klassisch, Werte (HSB, RGB, Hex), Primär/Sekundär, letzte 10 Farben; Pipette (Finger halten, Modify tippen oder halten; zweiter Finger: Ebene ↔ Gesamtbild). Harmonie, Paletten, schwebendes Panel, Pinch-Zoom in der Scheibe, Pipetten-Optionen und Verlauf in der Datei folgen | UI-02 | 05 §1–2 |
| M1-CL-02 ✅ | ColorDrop + Schwellwert: Farbe vom Farbknopf ziehen, Halten und seitlich Ziehen ändert den Schwellwert mit Live-Vorschau, Füllung fortsetzen; Flächenfüllung im Kern (Scanline, Toleranz in RGBA, Saum hinter weichen Kanten), Rückgängig über Tile-Snapshots. Referenz-Ebene, Auswahl, Alpha-Lock, Sekundärfarbe und Hover-ColorDrop folgen | LY-01 | 05 §3 |
| M1-IO-01 ✅ | Leinwand-Arbeitsverzeichnis (`manifest.json` + LZ4-Tiles), inkrementelles und atomares Speichern, Autosave (30 s, Pausieren, Beenden), Laden der zuletzt bearbeiteten Leinwand samt Farben. Vorschaubild, ZIP-Export/Teilen, JSON-Schema und weitere Inhalte (Text, Auswahl, Hilfen, Zeitraffer) folgen mit IO-02/IO-03 und ihren Paketen | LY-01 | 09 §1 |
| M1-IO-02 ✅ | Galerie als Startbildschirm: Raster mit Vorschaubild (512 px, WebP), Name und Maßen; Neue Leinwand aus Vorlagen oder eigener Größe (px/mm/cm/in, DPI); Umbenennen per Tippen auf den Titel, Wischen links für Duplizieren/Löschen (mit Rückfrage). Teilen, Auswahlmodus, Sortierung, Stacks, Vorschau-Vollbild, Farbprofil und eigene Vorlagen folgen mit ihren Paketen | IO-01 | 01 |
| M1-IO-03 ✅ | Bild importieren als neue Leinwand (Galerie: Importieren, Foto, Teilen-Ziel) oder als Ebene (Aktionen › Hinzufügen: Datei, Foto); PNG (mit Transparenz) und JPEG (Qualität 0–100) über Sharesheet oder „Speichern unter". Aktionen-Menü mit den Tabs Hinzufügen und Teilen. Übrige Import- und Exportformate, `.atelier`-ZIP, PNG 16 Bit, ICC-Profile, Foto aufnehmen und Transformieren nach dem Einfügen folgen | IO-01 | 09 §2–3 |
| M1-QA-01 ✅ | Golden-Image-Framework + Stroke-Recorder/Replay; fünf Szenen (Pinsel, Rendering-Modi, Form/Körnung, Glättung/Verjüngung, Ansicht), mit BR-05 eine sechste (Radieren/Wischen). Ebenen-Befehle in Aufzeichnungen, Aufnahme-Schalter in der App und Golden-Läufe in der CI (braucht Emulator) folgen | BR-02 | 10 §4 |

**Exit-Kriterium:** Vollständige Illustration von Skizze bis Farbe möglich; Budget Mittelklasse eingehalten; kein Datenverlust in Kill-Tests.

## M2 – Version 1.0 (Ziel: öffentliche Beta → Release)

| ID | Aufgabe | Spec |
|---|---|---|
| M2-BR-07 ✅ | Pinselstudio als Vollbild mit allen Kategorien §3.1–3.13 (Nassmischung, Farbdynamik, Dynamik und Materialien als Platzhalter für BR-08 bzw. 3D), Testpad mit eigener Engine, Erweiterte Pinseleinstellungen mit Druckkurven-Editor, Neigung und Drehung; neu: Abfall (§3.1), Pinselverhalten Min./Max. Größe und Deckkraft (§3.11), Autor, Erstelldatum, genau ein Zurücksetzpunkt und Ursprung der Startpinsel (§3.13), Zeichenfläche mit acht Vorschaufarben und „Änderungen verwerfen“. Öffnen per zweitem Tippen, Lange-drücken-Menü oder „+ Neuer Pinsel". Körnungseditor, Formen aus Datei/Foto, übrige Rendering-Parameter, Signatur und Foto folgen | 03 §3 |
| M2-BR-08 ✅ | Nassmischung (Verdünnung, Ladung, Angriff, Zug, Abstufung, Unschärfe, Jitter) über den Strich-Puffer mit Farbe aus der unveränderten Ebene; Farbdynamik (Stempel, Strich, Druck, Neigung, Drehung, Sekundärfarbe) mit eigener Farbe pro Dab; Dynamik (Geschwindigkeit, Jitter); Deckkraft und Angriff koppelbar an Druck, Neigung und Drehung; Dual Brush (Kombinieren, Teile im Studio, Kombinationsmodus, Trennen). Ausblutung, Abstufung und Größenkompression bei Neigung, Vorschau von Dual Brushes in der Bibliothek und Mehrfachauswahl zum Kombinieren folgen | 03 §3.7–3.10, 3.14 |
| M2-BR-09 ✅ | Pinseldateien `.atbrush`/`.atbrushset` (ZIP mit JSON, Form-/Körnungsbildern als PNG und Vorschau) zum Teilen und Importieren; fremde Bilder werden eigene Bilder im App-Speicher, gleiche eingebaute erkannt. 150 Startpinsel in 18 Sets mit 17 neuen errechneten Bildern; bestehende Bibliotheken bekommen neue Startpinsel ohne gelöschte zurück. Signatur, Interop-Import (`.brush`, `.brushset`, `.abr`) und Öffnen von Pinseldateien aus anderen Apps folgen | 03 §1, 09 §4 |
| M2-LY-04 ✅ | Gruppen (Durchreichen oder isoliert, einklappbar, Glätten, Gruppieren, Nach unten kombinieren, Ziehen und Halten auf eine Ebene), Ebenenmasken (Malen in Graustufen, Umkehren, Anwenden, Ausblenden, Löschen), Clipping-Ketten, Alpha-Sperre (Pinsel, Wischen, ColorDrop, Ebene füllen; zwei Finger nach rechts), Referenz-Ebene für ColorDrop, Ebene füllen und Umkehren; alles zusammengesetzt auf der GPU, Merge pixelgleich zur Anzeige, Speicherformat Version 2. Auswählen, Kopieren, Zeichenhilfe und Textebenen folgen mit Auswahl (M2-SEL) bzw. Hilfswerkzeugen | 04 §2–6 |
| M2-SEL-01 ✅ | Auswahl als 8-Bit-Maske: Automatisch (Fläche, Schwellwert ziehen), Freihand (Lasso und Polygonpunkte), Rechteck, Ellipse (zweiter Finger = Kreis); Hinzufügen/Entfernen, Umkehren, Weiche Kante, Kopieren & Einfügen, Farbfüllung, Löschen, Speichern & Laden je Leinwand; Auswählen aus einer Ebene (Menü, 2-Finger-Halten). Striche, Radieren, Wischen, Mischungen, ColorDrop, Ebene füllen, Umkehren und Leeren wirken nur in der Auswahl; nicht Ausgewähltes gestreift abgedunkelt; jede Änderung rückgängig machbar. Animierte Streifen, Sichtbarkeit in den Einstellungen und Anpassungen in der Auswahl folgen | 06 §1 |
| M2-SEL-02 ✅ | Transformieren der aktiven Ebene (samt Maske; Gruppe = ihr Inhalt) bzw. der Auswahl, die mitwandert: Freiform, Gleichmäßig, Verzerren (Homographie, Scheren an Seiten), Verkrümmen (4 × 4-Bézier-Netz); Rahmen mit Griffen und Drehgriff, Verschieben, 1-px-Nudge, zwei Finger skalieren und drehen; Einrasten an Leinwandmitte und -rändern (Abstand 1–50 px) mit Magnetik (15°), Spiegeln, 45° drehen, An Bildschirm anpassen, Interpolation (nächster Nachbar, bilinear, bikubisch), Zurücksetzen. Immer vom Original aus gerechnet, ein Rückgängig-Schritt. Erweitertes Netz, Tiefe der Knoten, Zahleneingabe, Einrasten an anderem Inhalt, Geschwindigkeit, gelber Knoten, mehrere ausgewählte Ebenen und Leinwand-Zoom während des Transformierens folgen | 06 §2 |
| M2-SEL-03 ✅ | Aktionen › Leinwand › Zuschneiden & Größe ändern: Rahmen ziehen und verschieben (auch über die Leinwand hinaus = erweitern), Breite/Höhe in px/mm/cm/in mit DPI, „Leinwand neu berechnen" (Inhalt skalieren), Drehung ±45°, Drittel-Raster, Einrasten an den Rändern, verfügbare Ebenen bei der neuen Größe (Spec 01 §6). Der Kern rechnet alle Tiles um, die Leinwand wird neu geschrieben und geöffnet. Rückgängig über das Zuschneiden hinweg und Max-Ebenen-Hinweis im Ebenen-Panel folgen | 06 §4 |
| M2-FX-01 ✅ | Anpassungen über den Zauberstab: Farbton/Sättigung/Helligkeit, Farbbalance (Tiefen/Mitten/Lichter), Kurven (Gamma/R/G/B, bis 11 Knoten), Verlaufsumsetzung (8 Verläufe, Stärke), Gaußscher Weichzeichner, Bewegungsunschärfe (Länge und Richtung aus dem Wischen), Schärfen, Rauschen (Wolken/Wogen/Kämme, Größe, Oktaven, Turbulenz, Überlagerung). Modus Ebene (ganze Ebene bzw. Auswahl mit weicher Kante) und Stift (Wirkung aufmalen); waagerecht wischen ändert den Hauptwert, Vorschau halten, Zurücksetzen, Abbrechen, Anwenden (ein Rückgängig-Schritt, anderes Werkzeug wendet an). Rechnung auf der CPU immer vom Original. GPU-Vorschau mit 30 fps bei 4K, Mini-Menü per Tippen, eigene Verläufe/Farbpunkte und Histogramm folgen | 07 |
| M2-FX-02 ✅ | Verflüssigen (Schieben, Wirbel links/rechts, Zusammenziehen, Ausdehnen, Kristalle, Kante, Rekonstruieren; Größe, Druck, Verzerrung, Anpassen) über ein Verschiebungsfeld in halber Auflösung, Klonen (Quelle per Kreis, Versatz ab dem ersten Strich, mit dem Pinsel gemalt), Perspektivische Unschärfe (positionell mit ziehbarem Punkt / richtungsabhängig), Bloom, Störung (Artefakt, Welle, Signal, Divergieren), Halbton (Vollfarbe, Bildschirmdruck, Zeitung), Chromatische Aberration (perspektivisch / verschieben). Schwung beim Verflüssigen und GPU-Vorschau folgen | 06 §3, 07 |
| M2-CL-03 ✅ | Harmonie (Komplementär, Geteilt-komplementär, Analog, Triadisch, Tetradisch; Scheibe Farbton × Sättigung, Helligkeit darunter, Tipp auf Harmoniepunkt übernimmt), Paletten (App-weit, Standardpalette kompakt unter jedem Farbtab, Ansichten Kompakt/Karten mit automatischen Farbnamen, Feld tippen/halten, Menü Standard/Umbenennen/Duplizieren/Teilen/Löschen), neu leer, aus Datei, aus Foto, aus Kamera (k-means, k = 30, Lab), Import/Export `.ase`, `.aco`, `.gpl` und eigenes Format (JSON in ZIP). Kamera-Modi Visuell/Indiziert, SwatchDrop und schwebendes Panel folgen | 05 §1.3–1.5 |
| M2-TL-01 ✅ | QuickShape: Strich nach Bewegung 0,4 s ruhig halten (Stift oder Finger) → Linie, Bogen, Polylinie, Ellipse, Dreieck oder Viereck (Douglas-Peucker, Kreis nach Kåsa, Ellipse nach Fitzgibbon/Halíř-Flusser), neu gezeichnet mit dem Druckverlauf des Originals; weiter ziehen dreht und skaliert, zweiter Finger macht die Form perfekt (Kreis, 15°, gleichseitig, Quadrat) und rastet Drehungen in 15°-Schritten; Banner „Form bearbeiten" mit Griffen, Skalieren in der Form, Kreis ↔ Ellipse – im selben Rückgängig-Schritt. Gilt auch für Wischen und Radieren. Einstellung der Haltezeit und andere Auslöser folgen mit der Gestensteuerung | 08 §2 |
| M2-TL-02 ✅ | Zeichenhilfen: 2D-Raster, Isometrisch, Perspektive (1–3 Fluchtpunkte, Horizont), Symmetrie (Vertikal, Horizontal, Quadrant, Radial, Rotationssymmetrie); Aktionen › Leinwand › Zeichenhilfe an/aus und bearbeiten (Typ, Farbe, Deckkraft, Dicke, Rastergröße, Knoten zum Verschieben und Drehen, Fluchtpunkte setzen/ziehen/löschen); Assistiertes Zeichnen pro Ebene („Unterstützt", Ebenenoption Zeichenhilfe): Raster, Isometrisch und Perspektive richten den Strich nach den ersten 10 px auf eine Gerade aus, Symmetrie vervielfältigt die Dabs in Echtzeit im Kern. Horizont ziehen, Symmetrie beim Wischen und Auslöser in der Gestensteuerung folgen | 08 §1 |
| M2-TL-03 ✅ | Textebenen: Aktionen › Hinzufügen › Text hinzufügen (vorausgewähltes „Text" in der aktuellen Farbe), Editor mit Eingabe, Schrift (Systemfamilien und importierte TTF/OTF/TTC, jede in ihrer Schrift), Größe in pt, Ausrichtung inkl. Blocksatz, Fett, Kursiv, Unterstrichen, Kontur, Großbuchstaben, Laufweite, Zeilenabstand, Farbe; Rahmen verschieben, Seitengriff = Umbruchbreite; Miniatur mit „A", Name folgt dem Text, Ebenenoptionen Text bearbeiten und Rasterisieren; Pixel entstehen aus dem Inhalt (auch nach Rückgängig und Laden), Malen ist gesperrt, Transformieren und Anpassungen rastern zuerst. Satz mit dem Android-Textstapel (HarfBuzz-Shaping, Bidi, CJK-Ersatzschriften) statt eigener HarfBuzz/FreeType-Einbindung. Vertikaler Text, Kerning zwischen zwei Zeichen, Schnitte über Fett/Kursiv hinaus und gleichmäßiges Transformieren als Vektor folgen | 08 §4 |
| M2-TL-04 ✅ | Zeitraffer: jede Änderung (Strich, Dokumentschritt, Rückgängig) fordert ein Bild beim Kern an (aus dem Dokument, ohne Oberfläche), ein eigener Thread kodiert es mit MediaCodec (H.264, 30 Bilder/s, eigene Zeitstempel, ohne B-Frames) in Stücke zu je 300 Bildern; Auflösung 1080p/2K/4K (vor dem ersten Bild wählbar), Aufnahme abschaltbar; Aktionen › Video: Wiedergabe im Vollbild mit Scrubben, Export volle Länge (Stücke ohne Neukodieren aneinandergehängt) oder 30 Sekunden (gleichmäßig gekürzt, neu kodiert) zum Teilen. HEVC und Wasserzeichen/Signatur folgen | 08 §7 |
| M2-TL-05 ✅ | Referenzfenster: Aktionen › Leinwand › Referenz; schwebend, Titelleiste ziehen verschiebt (dockt am Seitenrand an), Ecke = Größe, einklappen; Modi Leinwand (Live-Gesamtansicht aus dem Kern nach jeder Änderung), Bild (Referenzbild wählen, bei der Leinwand gespeichert, Pinch/Drehen/Verschieben) und Gesicht (Frontkamera über Camera2, gespiegelt, nur Vorschau); langes Drücken in Leinwand oder Bild nimmt die Farbe (Pipette). Ausrichtung der Kameravorschau auf echten Geräten prüfen, Fensterlage merken folgen | 08 §5 |
| M2-UI-03 ✅ | Gestensteuerung (Aktionen › Einstellungen): Wischen, Radieren, Assistiertes Zeichnen, Pipette, QuickShape, QuickMenu, Vollbild, Ebene leeren, Kopieren & Einfügen mit Auslösern (Berühren, Tippen auf □, □ + Stift, □ + Berühren, Berühren und halten, Zeichnen und halten, Stift-Seitentaste 1/2, Vier-Finger-Tipp, Drei-Finger-Reiben, drei Finger nach unten), jeder einzeln an/aus, Konflikte mit gelbem Warnsymbol, Verzögerung für Halte-Auslöser; Allgemein: Malen mit Finger, Fingermalen bei Stifteingabe aus, Finger-Rückgängig, Handflächenerkennung Aus/Standard/Fein; app-weit gespeichert. QuickMenu: sechs Felder um Finger bzw. Stift, 24 Aktionen, langes Drücken belegt, Sets über den Titel wechseln/anlegen, Gleiten (halten, zum Feld ziehen, loslassen). Kopieren-&-Einfügen-Menü (drei Finger nach unten, Zifferntasten 1–6) mit System-Zwischenablage (PNG); dieselben Einträge in Aktionen › Hinzufügen; Vollbild auch über Aktionen › Leinwand. Stift-Doppeltipp, Profile umbenennen/löschen und alle 59 Aktionen folgen (M2-UI-06) | 02 §3–6 |
| M2-UI-04 ✅ | Aktionen › Einstellungen: helle Oberfläche (auch Galerie), Seitenleiste rechts, Pinselcursor, dynamisches Pinselskalieren, Verzögerung für schnelles Rückgängig, Sichtbarkeit der Auswahlmaske; Druck und Glättung mit globaler Stabilisierung, Bewegungsfilterung und Ausdruck, Druckkurve (Catmull-Rom, bis 6 Griffe), Spitzen-Anbindung, Test-Feld mit Druck- und Neigungs-Rate; Kalibrierungsassistent nach dem ersten Stiftstrich und aus dem Panel. Projekt-Leinwand und Hilfe-Tab folgen | 02 §4 |
| M2-IO-04 | PSD Import/Export, PDF, TIFF, WebP, Ebenen-Export | 09 |
| M2-IO-05 | Stacks, Galerie-Mehrfachauswahl, Share-Ziel, Drag & Drop | 01 |
| M2-BR-10 | Bibliotheken (Bibliothek → Set → Pinsel), Pinselsuche, Größen-/Deckkraft-Marken | 03 Ergänzungen, R02 §1–2 |
| M2-LY-05 | Private Ebenen, Solo-Sichtbarkeit, Ebenen-Sammelmenü, Ebenenauswahl per Berührung, Ebenen zwischen Leinwänden | 04 Ergänzungen |
| M2-CL-04 | SwatchDrop, Umfärben, Farb-Begleiter, Pipette Ebene ↔ Gesamtbild | 05 Ergänzungen |
| M2-UI-06 | QuickMenu-Profile + 59 Aktionen, Tastaturkürzel, Barrierefreiheit (Einzelfinger-Begleiter, Tipp-Assistenz), Erweiterte Einstellungen | 02 Ergänzungen, R01 |
| M2-TL-08 | Seitenassistent inkl. PDF-Import als Seiten | 08 §11 |
| M2-QA-02 | Performance-CI-Gate, TalkBack, Lokalisierung DE/EN | 10 |

## M3 – Feature-Parität+ (nach 1.0)

| ID | Aufgabe | Spec |
|---|---|---|
| M3-TL-06 | Animationsassistent + Export GIF/APNG/MP4/WebM | 08 §6 |
| M3-TL-07 | 3D-Malen (glTF/OBJ), Lichtstudio | 08 §8 |
| M3-IO-06 | Interop-Import `.procreate`, `.brush(set)` (nach rechtlicher Freigabe) | 09 §2 |
| M3-IO-07 | `.abr`-Import | 09 §2 |
| M3-UI-05 | Externer Bildschirm / DeX, Mehrfenster | 08 §9 |
| M3-RD-03 | 16-Bit-Leinwände, CMYK-Soft-Proof + CMYK-TIFF-Export | 05 §4 |
| M3-TL-09 | Gesichtsmalerei (ARCore Augmented Faces) im Referenz-Begleiter | R01 §10 |
| M3-UI-07 | Startbildschirm-Widget, Hover-Vorschau in der Galerie | 01 Ergänzungen |

## Grobe Aufwandsschätzung (1 erfahrenes Team à 3–4 Entwickler:innen)

| Meilenstein | Dauer |
|---|---|
| M0 | 4–6 Wochen |
| M1 | 3–4 Monate |
| M2 | 5–7 Monate |
| M3 | 4–6 Monate |

