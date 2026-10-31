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

## 3. Verflüssigen (Liquify) – unter Anpassungen, hier wegen Verwandtschaft spezifiziert

Modi: **Schieben** (Standard), **Wirbel links**, **Wirbel rechts**, **Zusammenziehen**, **Ausdehnen**, **Kristalle**, **Kante**, **Rekonstruieren**. Zusätzlich Button **Anpassen** (erscheint nach Änderungen, Slider „Menge" nimmt die Gesamtwirkung zurück).

Slider: **Größe**, **Druck**, **Verzerrung**, **Schwung (Momentum)**. Buttons: `Anpassen`, `Zurücksetzen`. Finger wirkt immer mit vollem Druckwert.

Implementierung: Verschiebungsfeld (Vektor-Textur RG16F in halber Auflösung), Rendering per Shader-Lookup, Anwenden beim Verlassen.

## 4. Zuschneiden & Größe ändern (Aktionen > Leinwand)
- Rahmen ziehen oder Werte eingeben (px/mm/cm/in, DPI)
- „Leinwand neu berechnen" an/aus (an = Inhalt skalieren, aus = nur Leinwand zuschneiden/erweitern)
- Raster-Overlay, Drehung des Zuschnitts, Einrasten, Max-Ebenen-Anzeige live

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
