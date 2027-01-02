# 07 – Anpassungen (Filter)

Menü über Zauberstab-Symbol, aufgeteilt in **Farbanpassungen** (HSB, Farbbalance, Kurven, Verlaufsumsetzung) und **Filter** (alle übrigen). Jede Anpassung kann im Modus **Ebene** (ganze Ebene / Auswahl) oder **Stift** (mit dem Pinsel lokal auftragen) angewendet werden – Auswahl beim Öffnen per Toggle oben. **Ausnahme:** Verflüssigen und Klonen haben nur den Ebenen-Modus. Der Stift-Modus setzt im Referenzprodukt einen Stift voraus; bei uns ist er auch mit dem Finger nutzbar, wenn „Malen mit Finger" aktiv ist.

## 1. Bedienmuster (für alle Anpassungen gleich)
- Horizontales Wischen irgendwo auf der Leinwand = Hauptwert ändern (Prozentanzeige oben)
- Tippen auf Leinwand → Mini-Menü: `Anwenden` · `Vorschau` (Vorher/Nachher halten) · `Zurücksetzen` · `Rückgängig` · `Abbrechen`
- Erneutes Tippen auf anderes Werkzeug = Anwenden
- Vorschau läuft live auf GPU; Anwenden schreibt in Ebenen-Tiles + Undo-Eintrag
- Im **Stift-Modus** wird der Filter in einen Masken-Puffer gemalt; Ergebnis = mix(original, gefiltert, maske)

## 2. Liste

| Anpassung | Parameter | Implementierungshinweis |
|---|---|---|
| Farbton, Sättigung, Helligkeit | H (−180…+180°), S (−100…+100 %), B (−100…+100 %) | HSB-Shader |
| Farbbalance | Für Tiefen/Mitten/Lichter: Cyan↔Rot, Magenta↔Grün, Gelb↔Blau | Luminanz-gewichtete Offsets |
| Kurven | Gamma-Kurve, Rot, Grün, Blau (jeweils editierbar, Histogramm im Hintergrund) | 1D-LUT 1024 Einträge |
| Verlaufsumsetzung (Gradient Map) | Verlaufsbibliothek (eigene Presets), Verlauf editierbar (Farbstopps) | 1D-LUT nach Luminanz |
| Gaußscher Weichzeichner | Radius 0–100 % (≈ 0–200 px skaliert mit Leinwand) | Separierbarer Kernel, ab Radius > 32 Downsample-Pyramide |
| Bewegungsunschärfe | Stärke + Richtung durch Wischrichtung | Gerichteter Kernel |
| Perspektivische Unschärfe | Positionell (Zentrum per Punkt) / Richtungsabhängig | Radialer Zoom-Blur |
| Rauschen | Menge, Skala, Oktaven, Turbulenz; Typ: Wolken / Wogen / Kämme; „Überlagerung" | Gradient Noise (Simplex/fBm) |
| Schärfen | Stärke | Unsharp Mask |
| Bloom | Übergang, Größe, Brennen | Threshold + Blur + Screen |
| Glitch | Artefakt, Wellen, Signal, Diverge; Menge, Blockgröße, Zoom | Seeded Block-Offsets, RGB-Split |
| Halbton | Vollfarbe / Bildschirmdruck / Zeitung; Größe | Rasterpunkt-Shader (Winkel CMYK 15/75/0/45°) |
| Chromatische Aberration | Perspektivisch / Verschieben; Transparenz, Abfall | Kanal-Offset radial |
| Verflüssigen | siehe Spec 06 §3 | – |
| Klonen | Quelle per Kreis-Marker setzen, mit Pinsel malen | Offset-Sampling, Quelle folgt Pinsel |
| Tontrennung | Stufen je Kanal (32 … 2) | Farbanpassung, Spec 13 §6.2 |
| Schwarz-Weiß | Stärke; Helligkeit der Rot-, Gelb-, Grün-, Cyan-, Blau- und Magentatöne (−100…+200 %) | Farbanpassung; Vorgabe = Luminanz |
| Farbtemperatur | Kalt ↔ Warm, Grün ↔ Magenta | Farbanpassung; Kanalverstärkung bei gleicher Helligkeit |
| Dynamik | Dynamik, Sättigung | Farbanpassung; blasse Farben stärker als satte, Hauttöne geschont |
| Kontur | Breite; außen, mittig, innen; Farbe | Filter; exakter Abstand zur Kante des Inhalts |
| Linien freistellen | Papier entfernen, Kontrast; eigene Farben oder eine Farbe | Filter; Helligkeit → Deckung |
| Verpixeln | Größe | Filter; Mittelwert je Zelle |

> **Stand M2-FX-01:** Zauberstab öffnet das Menü (Modus Ebene/Stift oben, darunter Farbanpassungen und Filter). Der Native-Kern hält in einer Sitzung das Original der aktiven Ebene bzw. Maske; jede Änderung rechnet auf der CPU vom Original neu (`atelier/adjust.h`), nur im Rahmen des Inhalts plus der Reichweite von Weichzeichnern; Ergebnis = mix(Original, Gefiltert, Gewicht), Gewicht = Auswahl (mit weicher Kante) × Stiftmaske. Werte: HSB (Farbton ±180°, Sättigung und Helligkeit ±100 %), Farbbalance (je Bereich drei Achsen, luminanzgewichtet), Kurven (monoton kubisch durch bis 11 Knoten, 256er-LUT je Kanal), Verlaufsumsetzung (8 Verläufe, Stärke), Gauß (drei Kastenpässe je Richtung, 100 % = 7,8 % der langen Kante), Bewegung (bis 48 Proben entlang der Richtung, 100 % = 10 % der langen Kante), Schärfen (Unscharf maskieren, Radius 2), Rauschen (Gradient Noise mit Oktaven; Wolken/Wogen/Kämme; ersetzt oder überlagert die Farbe, Transparenz bleibt). Waagerechtes Wischen ändert den Hauptwert (bei der Bewegungsunschärfe Länge und Richtung), die Prozentanzeige steht im blauen Feld. Stift-Modus: der Finger bzw. Stift trägt die Wirkung mit Größe und Deckkraft aus der Seitenleiste auf (runde, weiche Dabs). Vorschau = Halten zeigt das Bild vorher. Anwenden schreibt die Tiles und einen Rückgängig-Schritt; Abbrechen stellt das Original her. Offen: GPU-Vorschau (30 fps bei 4K), Mini-Menü per Tippen, eigene Verläufe und Farbpunkte, Histogramm bei Kurven, Wischen und Radieren auf dem aufgemalten Filter, die Anpassungen aus M2-FX-02.

> **Stand M2-FX-02:** Neu im Menü (Filter): Perspektivische Unschärfe (positionell: 24 Proben auf dem Weg zum Punkt, bis 25 % des Abstands; richtungsabhängig: einseitig entlang der Richtung bis 15 % der Diagonale; der Punkt ist eine ziehbare Markierung, ohne Wahl die Leinwandmitte), Bloom (Helles über dem Übergang gaußsch weichgezeichnet und per Negativ multiplizieren darübergelegt; Größe bis 5 % der langen Kante, Brennen verstärkt bis Faktor 3), Störung (Artefakt: zufällige Blöcke versetzt mit Kanalversatz; Welle: Zeilen sinusförmig; Signal: Zeilenstreifen; Divergieren: Rot und Blau auseinander; Blockgröße, Zoom, neues Muster), Halbton (Rasterpunkte nach Dunkelheit der Zellmitte, 1 px geglättet: Vollfarbe in der Zellfarbe unter 45°, Zeitung schwarz unter 45°, Bildschirmdruck Cyan/Magenta/Gelb unter 15°/75°/0°; Größe bis 3 % der langen Kante, 0 % = unverändert), Chromatische Aberration (perspektivisch: Rot und Blau vom Punkt weg bzw. hin, mit Abfall; verschieben: entlang einer Richtung; Transparenz). Unter „Werkzeuge": Klonen (immer gemalt: ein Kreis markiert die Quelle, beim ersten Strich wird der Versatz Quelle − Ziel festgehalten und bleibt für alle Striche; eine neue Quelle nach dem Malen wendet das Geklonte als Schritt an) und Verflüssigen (Spec 06 §3). Fokuspunkt, Störung, Aberration und Klonen rechnen über die ganze Leinwand, die anderen im Rahmen des Inhalts plus Reichweite. Offen: GPU-Vorschau, Klonquelle aus einer anderen Ebene, Wischen auf dem Punkt für die Richtung.

> **Stand M4-FX-01:** Sieben weitere Anpassungen, alle als Ebene und aufgemalt. **Tontrennung** teilt jeden Kanal in gleich breite Stufen. **Schwarz-Weiß** mischt den Grauwert aus sechs Farbbereichen; ohne Änderung entspricht er der Luminanz. **Farbtemperatur** verstärkt die Kanäle gegenläufig und stellt danach die alte Helligkeit her. **Dynamik** hebt nur so weit an, dass kein Kanal anschlägt. **Kontur** misst den Abstand zur Kante des Inhalts (ab 10 % Deckung, geglättete Kantenpixel zählen anteilig): außen liegt sie hinter dem Inhalt, innen darauf, mittig je zur Hälfte; 100 % = 2 % der langen Kante, der Leinwandrand zählt nicht als Kante. **Linien freistellen** macht alles über der Papiergrenze durchsichtig und rechnet das Papierweiß aus den Linienrändern heraus, oder färbt alle Linien einheitlich. **Verpixeln** mittelt Farbe und Deckung je Zelle, Raster ab der linken oberen Ecke; 100 % = 5 % der langen Kante. Die Farbe für Kontur und Linien ist beim Öffnen die Malfarbe und folgt dem Farbwähler, der neben dem Feld offen bleiben kann; daneben stehen Schwarz und Weiß. Auf 16-Bit-Leinwänden rechnen jetzt **alle** Anpassungen samt Verflüssigen, Abbrechen und Rückgängig in voller Tiefe. Golden-Bilder je Filter für 8 und 16 Bit (`anpassung_*.png`). Offen: Ausgleich ungleichmäßig beleuchteter Scans.

## 3. Akzeptanzkriterien
- [ ] Alle Anpassungen im Ebenen-Modus, alle außer Verflüssigen und Klonen auch im Stift-Modus
- [ ] Vorschau ≥ 30 fps bei 4K (Gaußscher Weichzeichner Radius max eingeschlossen)
- [ ] Anwenden auf Auswahl respektiert weiche Kante
- [ ] Golden-Image-Tests pro Anpassung mit festen Parametern

## Ergänzungen aus dem Handbuch (siehe referenz/R03 §4)
- [ ] Blauer Balken „Zum Anpassen ziehen" mit Prozent; Ebene/Stift über Dreieck neben dem Prozentwert
- [ ] Stift-Modus: Glitzer-Symbol; Wischen und Radieren wirken auf den aufgemalten Filter
- [ ] Kurven: bis 11 Knoten, Kanal Gamma/R/G/B
- [ ] Verlaufsumsetzung: 8 eigene Presets, Wischen über Leinwand blättert, Standards wiederherstellen, 2–12 Farbpunkte
- [ ] Farbbalance: Standardbereich Mitteltöne
- [ ] Rauschen: Einzeln/Mehrfach, Additiv
- [ ] Bloom: Übergang, Größe, Brennen
- [ ] Glitch: Artefakt / Welle / Signal / Divergieren mit allen Slidern (R03 §4.3)
- [ ] Chromatische Aberration: Fokuspunkt auch außerhalb der Leinwand; Übergang, Abfall; Verschieben mit Unschärfe, Transparenz
- [ ] Klonen: Quelle halten = fixieren; Seitenleiste = Größe/Stärke
- [ ] Gauß, Bewegung, Perspektive, Verflüssigen, Klonen nicht im 3D-Modus
