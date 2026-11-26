# 06 – Auswahl & Transformation

## 1. Auswahl

Aktivieren über S-Band-Symbol. Werkzeugleiste unten:

| Modus | Verhalten |
|---|---|
| **Automatisch** | Tippen auf Bereich = Flood-Select; horizontal ziehen ändert Schwellwert (wie ColorDrop) |
| **Freihand** | Ziehen = Freihand-Lasso; Tippen = Polygonpunkte; Tippen auf Startpunkt schließt |
| **Rechteck** | Rechteck aufziehen |
| **Ellipse** | Ellipse aufziehen; mit zweitem Finger halten = Kreis |

Optionen-Leiste (unter Modus):
`Hinzufügen` · `Entfernen` · `Umkehren` · `Kopieren & Einfügen` · `Weiche Kante` (Feather, Slider 0–100 %) · `Speichern & Laden` (gespeicherte Auswahlen) · `Farbfüllung` (Auswahl beim Erstellen mit aktueller Farbe füllen) · `Löschen`

- Auswahl wird als **8-bit-Maske** gespeichert (Tile-basiert wie Ebenen)
- Darstellung: nicht ausgewählte Fläche mit animiertem diagonalen Streifenmuster abgedunkelt (Sichtbarkeit in Einstellungen 0–100 %)
- Malen bei aktiver Auswahl → nur innerhalb (Maske multipliziert in Strich-Composite)
- „Auswahl-Maske sichtbar" → beim Malen ausblenden
- Auswahl aus Ebene: 2-Finger-Halten auf Ebene im Panel (Spec 04)

> **Stand M2-SEL-01:** Die Maske (1 Byte je Leinwandpixel) hält der Native-Kern auf der CPU und als Textur; Formen kommen als Polygon in Oberflächenkoordinaten (Freihand, Rechteck, Ellipse mit 96 Ecken) und werden mit 4 Teilzeilen je Pixel geglättet. Automatisch nutzt die Flächensuche von ColorDrop in der aktiven bzw. Referenz-Ebene (Rand halb ausgewählt); waagerecht ziehen ändert den Schwellwert, jede Stufe ersetzt die Vorschau derselben Geste. Hinzufügen = Maximum, Entfernen = mit (1 − Form) abschwächen; Umkehren ohne Auswahl wählt alles. Weiche Kante: Regler 0–100 % = Radius bis 5 % der langen Kante, drei Box-Durchgänge, beim Ziehen immer vom Stand davor. Malen: der Strich-Puffer wird beim Zusammensetzen und Übernehmen mit der Auswahl abgeschwächt (auch Radieren und Malen auf Masken); direkt malende Mischungen und Wischen werden pro Tile nachträglich außerhalb auf den Stand davor zurückgemischt. ColorDrop, Ebene füllen, Umkehren und Leeren mischen auf der CPU nach dem Auswahlwert. Kopieren & Einfügen legt „Aus Auswahl" über der aktiven Ebene an. Farbfüllung füllt nach jeder neuen Form die aktive Ebene bzw. Maske. Gespeicherte Auswahlen liegen komprimiert unter `selections/<n>.sel` der Leinwand. Jede Änderung ist ein Rückgängig-Schritt (der Kern sichert den Stand davor). Anzeige: nicht Ausgewähltes mit statischen diagonalen Streifen abgedunkelt, auch beim Malen. Offen: animierte Streifen, Sichtbarkeit 0–100 % in den Einstellungen, Ausblenden beim Malen, Transformieren der Auswahl (M2-SEL-02), Anpassungen in der Auswahl (FX).

## 2. Transformation

Aktivieren über Pfeil-Symbol. Transformiert die aktive Ebene, ausgewählte Ebenen oder die Auswahl. Begrenzungsrahmen mit 8 Griffen (blau), Rotationsgriff (grün) oben.

### 2.1 Modi
| Modus | Verhalten |
|---|---|
| **Freiform** | Seitenverhältnis frei, Griffe skalieren unabhängig |
| **Gleichmäßig** | Seitenverhältnis gesperrt |
| **Verzerren** | Jede Ecke einzeln (Perspektive, Projektion via Homographie) |
| **Verkrümmen (Warp)** | Netz über dem Inhalt (Ecken, Seiten, Innenflächen ziehbar; Ecke zur Mitte = umklappen); Knoten antippen → Tiefe **Vorne/Mitte/Hinten**; **Erweitertes Netz** = Knoten an jedem Schnittpunkt einzeln |

### 2.2 Werkzeugleiste unten
`Einrasten` (Schalter; blaue Hilfslinien = anderer Inhalt, gelbe = Leinwand; **Abstand** 1–50 px; **Geschwindigkeit** Keine…Max; **Magnetik** = Achse in 15°-Schritten, 2. Finger fixiert) · `Horizontal spiegeln` · `Vertikal spiegeln` · `45° drehen` · `An Bildschirm anpassen` · `Interpolation: Nächster Nachbar / Bilinear (Standard) / Bikubisch` · `Zurücksetzen`

### 2.3 Gesten während Transformation
- 1 Finger in Rahmen ziehen = verschieben
- 2-Finger-Pinch = skalieren, Drehen = rotieren
- Tippen außerhalb des Rahmens = Bewegung in Richtung des Tippens um 1 px („Nudge")
- In Freiform: Pinch = temporär gleichmäßig skalieren (aus der Mitte)
- Pinch **innerhalb** des Rahmens skaliert den Inhalt, **außerhalb** zoomt die Leinwand; Transformieren-Symbol halten vertauscht das
- Eckknoten halten in Freiform = temporär Verzerren; Seitenknoten in Verzerren = Scheren
- **Gelber Knoten** (unten) dreht nur den Rahmen und passt ihn neu an; **grüner Knoten** (oben) dreht den Inhalt
- **Zahleneingabe:** blauen Knoten antippen → Breite/Höhe in px, grünen Knoten → Winkel
- Ein verschiebbarer Drehpunkt ist im Referenzprodukt nicht dokumentiert → nicht im Umfang 1.0

### 2.4 Qualität
- Live-Vorschau GPU (Bilinear), finale Anwendung mit gewählter Interpolation auf Originaldaten (keine kumulative Unschärfe innerhalb einer Transformations-Sitzung)

> **Stand M2-SEL-02:** Die Oberfläche beschreibt jede Transformation als Netz (16 × 16 Felder über dem Rahmen des Inhalts, Zielpunkte in Leinwandpixeln): Freiform/Gleichmäßig/Verzerren über die Homographie der vier Ecken, Verkrümmen über eine bikubische Bézier-Fläche aus 4 × 4 Kontrollpunkten (anfangs gleichmäßig im Rahmen). Der Native-Kern merkt sich beim Beginn die Originale der betroffenen Ebenen (aktive Ebene samt Maske, bei Gruppen alle sichtbaren, nicht gesperrten Rasterebenen darin) und die Auswahl; jede Vorschau rastert das Netz dreiecksweise auf der CPU neu vom Original (bilinear), außerhalb der Auswahl bleibt der Rest stehen, die Auswahl wandert mit. Beim Übernehmen wird mit der gewählten Interpolation (nächster Nachbar, bilinear, bikubisch/Catmull-Rom) einmal auf dem Original gerechnet; ein Schritt „Transformieren" sichert Pixel und Auswahl davor. Der Rahmen umfasst den Inhalt (in der Auswahl) plus 2 px. Gesten: Griffe (Ecken, Seiten, grüner Drehgriff 56 px über der oberen Seite; beim Verkrümmen die 16 Kontrollpunkte), ein Finger im oder neben dem Rahmen verschiebt, Antippen daneben schiebt 1 Leinwandpixel in die überwiegende Richtung, zwei Finger skalieren und drehen um ihren Mittelpunkt. Einrasten: Mitte und Ränder des Rahmens an Leinwandmitte und -rändern (gelbe Hilfslinien). Magnetik: Drehen in 15°-Schritten, Verschieben auf Richtungen in 15°-Schritten. Übernommen wird beim erneuten Tippen auf das Transformieren-Symbol, beim Wechsel zu einem Werkzeug, zur Auswahl, bei Rückgängig und beim Verlassen. Offen: erweitertes Netz und Tiefe der Knoten, Zahleneingabe, Einrasten an anderem Inhalt (blaue Linien) und Geschwindigkeit, gelber Knoten, Eckknoten halten = Verzerren, Pinch außerhalb zoomt die Leinwand, mehrere ausgewählte Ebenen.

## 3. Verflüssigen (Liquify) – unter Anpassungen, hier wegen Verwandtschaft spezifiziert

Modi: **Schieben** (Standard), **Wirbel links**, **Wirbel rechts**, **Zusammenziehen**, **Ausdehnen**, **Kristalle**, **Kante**, **Rekonstruieren**. Zusätzlich Button **Anpassen** (erscheint nach Änderungen, Slider „Menge" nimmt die Gesamtwirkung zurück).

Slider: **Größe**, **Druck**, **Verzerrung**, **Schwung (Momentum)**. Buttons: `Anpassen`, `Zurücksetzen`. Finger wirkt immer mit vollem Druckwert.

Implementierung: Verschiebungsfeld (Vektor-Textur RG16F in halber Auflösung), Rendering per Shader-Lookup, Anwenden beim Verlassen.

> **Stand M2-FX-02:** Verflüssigen steht im Anpassungsmenü unter „Werkzeuge" und wirkt immer auf die ganze Ebene (bzw. Auswahl). Der Native-Kern hält ein Verschiebungsfeld in halber Leinwandauflösung auf der CPU (zwei Gleitkommawerte je Zelle, Ausgabe(p) = Original(p + Feld(p) · Menge), bilinear); jeder Strich ändert das Feld mit weichen, runden Dabs im Abstand eines Viertels des Radius und rechnet nur dort neu. Schieben verschiebt um die Bewegung, Wirbel drehen die abgetastete Stelle um den Dab, Zusammenziehen/Ausdehnen skalieren sie, Kristalle setzen zufällige Versätze je Zelle, Kante zieht quer zur Strichrichtung zusammen, Rekonstruieren führt das Feld zum Original zurück. Größe (bis 25 % der langen Kante), Druck und Verzerrung (zufällige Schwankung der Wirkung) als Regler; „Anpassen" ist der Regler Menge, der die Gesamtwirkung ohne Neuberechnung des Felds zurücknimmt. Zurücksetzen verwirft das Feld. Anwenden wie bei den Anpassungen (ein Schritt). Offen: Schwung (Momentum), Rendering per Shader-Lookup, Pinselkreis als Anzeige.

## 4. Zuschneiden & Größe ändern (Aktionen > Leinwand)
- Rahmen ziehen oder Werte eingeben (px/mm/cm/in, DPI)
- „Leinwand neu berechnen" an/aus (an = Inhalt skalieren, aus = nur Leinwand zuschneiden/erweitern)
- Raster-Overlay, Drehung des Zuschnitts, Einrasten, Max-Ebenen-Anzeige live

> **Stand M2-SEL-03:** Über Aktionen › Leinwand. Während des Zuschneidens zeigt die Ansicht die ganze Leinwand zwischen oberer Leiste und Bedienfeld; außerhalb des Rahmens abgedunkelt, Drittel-Raster wahlweise. Rahmen: Ecken und Seiten ziehen (Kanten rasten an den Leinwandrändern ein, 12 Bildschirmpixel), im Rahmen verschieben; über die Leinwand hinaus erweitert sie (neue Fläche transparent). Zahleneingabe für Breite und Höhe in px, mm, cm oder in mit DPI (1–2400, wird ins Manifest übernommen); jede Seite 1–4096 px. „Leinwand neu berechnen": der Rahmen ist die ganze Leinwand, ihr Inhalt wird auf die eingegebene Größe skaliert. Drehung des Zuschnitts −45° bis 45° um seine Mitte. Anzeige der verfügbaren Ebenen bei der neuen Größe nach Spec 01 §6 (Grundbedarf 160 MB). Anwenden: nach einem laufenden Speichern werden alle Tiles aller Rasterebenen und Masken geholt, im Kern bilinear in das neue Raster umgerechnet (Abbildung neuer → alter Leinwandpunkt), als vollständiger neuer Stand geschrieben (alte Tiles, Vorschaubild und gespeicherte Auswahlen entfallen) und die Leinwand neu geöffnet; die aktuelle Auswahl entfällt, die Rückgängig-Liste beginnt neu (im Bedienfeld so angekündigt). Offen: Rückgängig über das Zuschneiden, Einrasten an Inhalt, Max-Ebenen-Hinweis im Ebenen-Panel.

## 5. Akzeptanzkriterien
- [ ] Alle Auswahl- und Transformationsmodi inkl. Gesten
- [ ] Gespeicherte Auswahlen persistent im Dokument
- [ ] Warp-Gitter: 60 fps Vorschau bei 4K-Ebene
- [ ] Transformation mehrerer Ebenen gleichzeitig
- [ ] Nudge 1 px exakt in Dokumentkoordinaten, unabhängig vom Zoom

## Ergänzungen aus dem Handbuch (siehe referenz/R03 §2–3)
- [ ] Auswahl-Symbol **halten** = letzte Auswahl neu laden (Banner)
- [ ] Freihand ist Standardmodus; Absetzen beendet Freihand nicht
- [ ] Automatisch: ausgewählte Bereiche farbinvertiert anzeigen
- [ ] Kopieren & Einfügen erzeugt Ebene „Aus Auswahl"; gespeicherte Auswahlen heißen „Auswahl #"
- [ ] Farbfüllung: Farbwechsel vor dem Verlassen färbt gefüllte Auswahlen um
- [ ] Transformation: Pixel-Maßanzeige beim Ziehen; Nudge-Schrittweite abhängig vom Zoom; Transformschritte = ein Undo (wenn „Vereinfachtes Rückgängig" an)
- [ ] An Bildschirm anpassen: mit Magnetik füllen (beschneiden), ohne einpassen
