# R04 – Referenz: Zeichenhilfen, QuickShape, Text, Animation, Seitenassistent, 3D-Malen

> Detaillierte Beschreibung des Referenzprodukts (Procreate 5.4) in eigenen Worten, nach dem offiziellen Handbuch (abgerufen 2026-10-31). Umsetzung siehe `specs/08_hilfswerkzeuge.md`.

---

## 1. Zeichenhilfen

### 1.1 Aktivieren & Editor
- Aktionen > Leinwand > **Zeichenhilfe** (Schalter) oder Ebenenoption **Zeichenassistent**.
- Erstes Mal auf einer Leinwand: **2D-Raster** als Standard; danach die zuletzt genutzte Hilfe mit ihren Einstellungen.
- **Zeichenhilfe bearbeiten:** Ansicht zoomt automatisch auf das ganze Bild; unten Typ-Buttons (2D-Raster, Isometrisch, Perspektive, Symmetrie); oben **Farbtonbalken** für die Linienfarbe; **Abbrechen / Fertig**.
- Gemeinsame Regler: **Deckkraft** (unsichtbar … voll), **Dicke** (unsichtbar … deutlich), **Rastergröße** (2D/Isometrisch; Slider oder Zahl antippen), Schalter **Assistiertes Zeichnen**.

### 1.2 Typen
| Typ | Bedienung |
|---|---|
| 2D-Raster | blauer Knoten = Raster verschieben, grüner Knoten = drehen; Knoten antippen → Zurücksetzen |
| Isometrisch | wie 2D-Raster |
| Perspektive | Tippen setzt Fluchtpunkt (**max. 3**); Anzahl bestimmt 1-/2-/3-Punkt; Knoten ziehen; Knoten antippen → Löschen; **Horizontlinie ziehen** = Position und Winkel ändern |
| Symmetrie | Standard **Vertikal**; Optionen Vertikal / Horizontal / Quadrant (4 Felder) / Radial (8 Segmente); blauer/grüner Knoten; Schalter **Rotationssymmetrie** (statt spiegeln: drehen = Spiegelung an beiden Achsen); **Assistiertes Zeichnen ist bei Symmetrie standardmäßig an** |

### 1.3 Zeichenassistent
- Wie ein „unsichtbares Lineal": Striche richten sich an der Hilfe aus, **auch abseits der Linien**.
- Gilt für die **primäre Ebene**; Ebene zeigt **„Unterstützt"**.
- Über Ebenenoption aktiviert = letzte Hilfe der Leinwand wird reaktiviert; Einstellungen bleiben erhalten.
- Freihand zeichnen: Assistent ausschalten oder auf einer anderen Ebene zeichnen.
- Auslöser in Gestensteuerung > Assistiertes Zeichnen.

## 2. QuickShape
- Strich zeichnen, Finger/Stift liegen lassen → nach kurzer Pause wird die Form erkannt.
- **Erkannte Formen:** Linie, Bogen, Polylinie, Ellipse, Dreieck, Viereck.
- **Zweiter Finger** während des Haltens: Rechteck → Quadrat, Oval → Kreis, Dreieck → gleichseitig (Linie → 15°-Schritte).
- **Nach dem Einrasten weiter halten und ziehen** = Form skalieren und drehen; zweiter Finger dabei = Drehung in **15°-Schritten**.
- Nach Loslassen: Banner **„Form bearbeiten"**; Weitermalen oder Tippen verwirft das Angebot. Im Bearbeitungsmodus: Knoten ziehen, Fläche zwischen Knoten ziehen = gleichmäßig skalieren, formabhängige Buttons im Banner (z. B. „Kreis", „Polygon"); Tippen auf Leinwand beendet.
- Auslöser in Gestensteuerung > QuickShape (andere Auslöser wirken auf den letzten Strich).

## 3. Text

### 3.1 Grundlagen
- Aktionen > Hinzufügen > **Text hinzufügen** → Rahmen mit vorausgewähltem Wort „Text" in aktueller Farbe und Standardschrift. Tippen ersetzt sofort.
- Eingabe per Bildschirmtastatur oder Handschrift; Rahmen wächst mit.
- **Doppeltipp auf Text = Texteingabe-Begleiter** (Ausrichtung, Auswahl, Ausschneiden, Kopieren, Einfügen, Schriftstil). Schriftname antippen bzw. „Aa"/„Stil bearbeiten" auf der Tastaturleiste → **Stil-Panel**. Schriftname per Handschrift ins Feld schreiben = schnelle Suche.
- **Blaue Seitenknoten** = Umbruchbreite (Textgröße bleibt).
- Rahmen ziehen = verschieben; Vektortext darf über den Leinwandrand hinausragen, ohne beschnitten zu werden.
- **Vektortext erlaubt:** verschieben, gleichmäßig transformieren, Deckkraft, Maske, Clipping, Gruppieren. **Alles andere** (Malen, Verzerren, Zusammenführen, Anpassungen, Auswahl …) erfordert **Rasterisieren**.
- Ebene zeigt ein „A" auf der Miniatur; Ebenenname folgt dem Textinhalt (umbenennbar).

### 3.2 Stil-Panel
- **Schrift:** alphabetische Liste, jeder Name in seiner eigenen Schrift; Tippen = Vorschau.
- **Stil:** Schnitte der Schrift (Regular, Italic, Bold, Thin, Black …).
- **Design-Slider:** Größe · Kerning (zwischen zwei Zeichen, Cursor dazwischen) · Laufweite/Tracking (für markierten Text) · Zeilenabstand · Grundlinie · Deckkraft.
- **Attribute:** Ausrichtung (links/zentriert/rechts/Blocksatz) · Unterstrichen · **Kontur** · **Ausrichtung horizontal/vertikal** (kombinierbar) · **Großbuchstaben** (umkehrbar, Original bleibt erhalten).
- **Fertig / Abbrechen.**

### 3.3 Schriften
- Import **TTF, OTF, TTC** (ZIP vorher entpacken). Wege: Stil-Panel > Schrift importieren; Drag & Drop; Ablage im Schriftordner der App; Teilen an die App; mehrere auf einmal.
- Löschen: Datei aus dem Schriftordner entfernen.
- **26 mitgelieferte Open-Source-Schriften** (auch für Arabisch, Hindi, Japanisch, Chinesisch, Thai) + Systemschriften.
- → Android: Systemschriften über `SystemFonts.getAvailableFonts()` (API 29+); mitgelieferte Schriften nur mit OFL/Apache-Lizenz (z. B. Noto-Familie).

## 4. Animationsassistent

### 4.1 Oberfläche
- Aktionen > Leinwand > **Animationsassistent**; Ansicht zoomt auf ganzes Bild.
- **Zeitleiste** = Ebenenpanel quer: unterste Ebene = Frame ganz links. Jede Ebene oder **Gruppe = 1 Frame**. Vorhandene Ebenen werden automatisch zu Frames.
- Aktiver Frame **blau unterstrichen**; Tippen = springen, Ziehen = scrollen, Flick = schnell scrollen.
- Leinwand zeigt aktiven Frame voll deckend; Malen wirkt nur auf ihn. **Zwiebelhaut beim ersten Öffnen an.**
- **Abspielen**; Stopp durch Tippen auf Leinwand, Zeitleiste oder Pause.
- **Frame hinzufügen:** leerer Frame direkt rechts vom aktuellen.

### 4.2 Frame-Optionen (Frame wählen, erneut tippen)
- **Haltedauer:** wie viele Frames die Zeichnung stehen bleibt, **bis 120**, „Keine" = aus; gehaltene Frames grau in der Zeitleiste (Beispiel: 12 Frames = 1 s bei 12 fps).
- **Duplizieren** (daneben), **Löschen** (2-Finger-Tipp macht rückgängig).
- **Vordergrund:** nur der **Frame ganz rechts**, nur einer; liegt über allen Frames; neue Ebenen kommen links davon und können nicht daran vorbei; im Ebenenpanel immer oben.
- **Hintergrund:** nur der **Frame ganz links**, nur einer; liegt unter allen; neue Ebenen rechts davon; im Ebenenpanel immer unten.

### 4.3 Einstellungen
| Einstellung | Werte |
|---|---|
| Wiedergabe | **Einmal** / **Schleife** / **Ping-Pong** |
| Frames pro Sekunde | 1–60 (12 typisch, 24 Kino) |
| Zwiebelhaut-Frames | Keine … 12 |
| Zwiebelhaut-Deckkraft | 0–100 % |
| Primärframe mischen | Standard aus (an = aktueller Frame halbtransparent) |
| Zwiebelhaut-Farben | Standard: folgende Frames **grün**, vorherige **rot**; beide Farben wählbar |

### 4.4 Export
Aktionen > Teilen > Ebenen teilen: GIF (Dithering, Palette pro Frame, transparent + Alpha-Schwelle), APNG (transparent), MP4 (keine Transparenz), HEVC (Transparenz). Alle: Max. Auflösung / Web-tauglich, Schleife, FPS-Slider. Nur sichtbare Ebenen, unterste zuerst.

## 5. Seitenassistent (Page Assist)

- Aktionen > Leinwand > **Seitenassistent** oder QuickMenu. Jede Ebene/Gruppe = **eine Seite**; Ansicht zoomt auf ganzes Bild.
- **PDF-Import:** Import eines **einzelnen** PDFs aus der Galerie öffnet automatisch im Seitenassistenten; mehrere PDFs werden nur in der Galerie abgelegt; ist bereits eine Leinwand offen, öffnet sich nichts automatisch.
- **Zeitleiste** wie bei Animation (unterste Ebene = links), aktive Seite blau unterstrichen, Tippen/Ziehen/Flick.
- **Neue Seite:** rechts neben der aktuellen; neue Ebene im Ebenenpanel = neue Seite.
- **Seitenoptionen** (Seite wählen, erneut tippen): Duplizieren, Löschen, **Hintergrund** (nur Seite ganz links, nur eine; liegt unter allen Seiten; neue Seiten rechts davon; z. B. Papiertextur für Skizzenbuch-Look).
- **Umsortieren** in Zeitleiste (links/rechts) oder Ebenenpanel (hoch/runter); Gruppen = eine Seite („Neue Gruppe").
- QuickMenu: Seitenassistent an/aus, **Nächste Seite** (auf letzter Seite: neue Seite anlegen), **Vorherige Seite**.
- Export: Teilen > Ebenen > **PDF**.

## 6. 3D-Malen

### 6.1 Import & Voraussetzungen
- Formate **USDZ** und **OBJ**; Modell braucht eine **UV-Abwicklung**. Mehrere Modelle importierbar, aber eins pro Leinwand bemalbar.
- **OBJ mit Texturen:** Ordner mit OBJ + Maps (Farbe, Rauheit, Metallisch, Umgebungsverdeckung/AO, Normal) importieren.
- Heruntergeladene Modelle können lückenhafte/überlappende UVs haben.
- **3D-Modellpaket** über Hilfe-Menü.
- → Android: **glTF/GLB** zusätzlich (Standard im Android-Ökosystem); USDZ nur Import, wenn eine lizenzkompatible Bibliothek verfügbar ist.

### 6.2 Oberfläche & Gesten
- Nur das Modell ist bemalbar; Hintergrund = leerer Raum (Umgebung über Lichtstudio).
- Aktionen-Menü: Video-Tab wird zu **3D-Tab**.
- Malen/Wischen/Radieren nur mit Stift, außer „3D-Malen mit Finger" ist an (dann Drehen nur mit gehaltenem Modify).
- **1 Finger ziehen = drehen** (schneller Wisch = Drehschwung) · **2 Finger = verschieben** · Pinch = Zoom · **schnelles Pinch = einpassen** (setzt die Ausrichtung nicht zurück).
- **Drehzentrum:** standardmäßig Modellmitte; jeder Pinch setzt es auf den Mittelpunkt der beiden Finger.
- **Netzauswahl:** Tippen → Netz blinkt blau, wird ausgewählt (wirkt wie Clipping-Maske, Malen nur auf diesem Netz) und die zuletzt aktive Ebene seines Textursatzes wird aktiv. **Modify + Tippen** = alle Netze des Textursatzes.
- Unsichtbare Farbe beim Malen → Bereich antippen, bis er blau blinkt, dann malen.
- **Referenz-Begleiter 3D:** Ansichten 3D (Zoom, Verschieben, Drehen), 2D (flache Textur des Satzes), Bild.

### 6.3 Ebenen
- **Textursatz:** enthält Netze, eine **Basisebene** und eigene Ebenen; mehrere pro Modell möglich; Auswahl von Netz/Ebene/Material aktiviert den Satz.
- **Netz:** Malbereich eines Modellteils (wie Clipping-Maske); alle Netze eines Satzes teilen sich Basisebene und Ebenen.
- **Basisebene:** ursprüngliche Farbe/Metallisch/Rauheit; durch gewähltes Netz maskiert; Füllmethoden möglich. Manche OBJ haben keine.
- **Zusätzliche Ebenen:** zerstörungsfrei, Füllmethoden + Ebenenoptionen wie 2D.
- **Material-Ebenen:** jede Ebene hat **Farbe, Rauheit, Metallisch** (Materialsymbol klappt auf). Rauheit/Metallisch in Graustufen (Rauheit: dunkel = glänzend, hell = matt; Metallisch: dunkel = nicht metallisch, hell = metallisch). Quellen: Import, Pinsel mit Materialdaten, direktes Malen. Pro Material: Auswählen, Kopieren, Füllen, Leeren (setzt Deckkraft auf 100 %), Umkehren.
- Pinsel ohne Materialdaten malen nur Farbe. AO und Normal werden importiert und exportiert, sind aber nicht bearbeitbar.

### 6.4 Transformieren in 3D
- Nur von vorne sichtbarer Inhalt wird erfasst; Rahmen = weißer Umriss mit weichem Schatten („Halo").
- **Automatisch (Standard):** auf ausgewählte Netze beschränkt; innen ziehen = verschieben, Pinch = gleichmäßig skalieren, Pinch-Drehen = drehen.
- **Erweitert:** Steuerring (weißer Kreis, blaue Kugel, zwei blaue Würfel): Ring ziehen = skalieren (über die Mitte hinaus = spiegeln und wieder vergrößern), um den Ring = drehen, **weißer Puck** = auf der Oberfläche verschieben, Puck antippen → **Lösen** (Doppelkegel, freie 3D-Bewegung) / **Anheften** (rastet auf nächste Fläche), **blaue Kugel** = Projektionswinkel, **oberer Würfel** = vertikal skalieren, **rechter Würfel** = horizontal skalieren.
- **Projektion:** **Beidseitig** (zweite Projektion um 180°, über Ober- und Rückseite), **Projektionstiefe** (Slider, Drahtgitter-Box zeigt Reichweite).
- Spiegeln, 45° drehen, Interpolation (in 3D Standard Nächster Nachbar), Zurücksetzen, Undo-Verhalten wie 2D.

### 6.5 Lichtstudio
- Aktionen > 3D > **Beleuchtung & Umgebung bearbeiten**; Modell auf Raster-Bodenebene mit **zwei weißen Lichtern**.
- **Bis 4 Lichter** (als Würfel): halten + ziehen = verschieben (live); antippen → Farbton (360°, wirkt nur mit Sättigung > 0), Sättigung (0 = weiß), Intensität (Dimmer), Löschen, Duplizieren.
- **Umgebung:** Schalter „Umgebung anzeigen" (neutraler schwarzer Raum ↔ unscharfes Umgebungsbild), **Belichtung 0–500 %**, Hintergrund entfernen; **11 Presets** (z. B. Studio, Auditorium, Stadt, Nachtleben, Industrie, Sonnenaufgang, Strand, Berge, Tag …) → bei uns eigene HDRIs mit CC0-Lizenz (z. B. Poly Haven).
- Abbrechen / Licht hinzufügen / Umgebung / Fertig / Referenz.

### 6.6 3D teilen
- **Modell:** eigenes Format, USDZ, OBJ (Ordner mit Modell + Texturen).
- **Bild:** JPEG, PNG (transparent, wenn Umgebung aus), TIFF – aktuelle Ansicht inkl. Licht.
- **Animiert (Drehteller):** GIF / APNG / MP4 / HEVC. Optionen: Bewegung **Drehen** oder **Schwingen**, **Dauer** 0 (schnell) – 5 (langsam), **Zoomdistanz** 0–100 %, **Easing** 0–100 %, transparenter Hintergrund + Alpha-Schwelle; GIF zusätzlich Dithering und Palette pro Frame; MP4/HEVC Auflösung **720p, 1080p, 4K, Quadrat 1080×1080**.
- **Texturen:** je Textursatz PNGs für AO, Farbe, Metallisch, Normal, Rauheit in Originalauflösung.
