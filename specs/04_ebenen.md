# 04 – Ebenen

## 1. Ebenen-Panel

- Popover unter Ebenen-Symbol; Liste von oben (vorderste) nach unten; **Hintergrundfarbe** ist immer unterste Zeile
- Zeile: Vorschau-Miniatur · Name · Füllmethoden-Kürzel (N, M, S …) · Sichtbarkeits-Checkbox
- `+` erzeugt neue Ebene über der aktiven
- Aktive Ebene blau hinterlegt; sekundär ausgewählte Ebenen hellblau (Wischen rechts)

### Gesten im Panel
| Geste | Aktion |
|---|---|
| Tippen | Ebene aktivieren |
| Tippen auf aktive Ebene | Ebenen-Optionsmenü (§3) |
| Wischen rechts | Mehrfachauswahl |
| Wischen links | Sperren · Duplizieren · Löschen |
| Lange drücken + ziehen | Umsortieren, auf andere Ebene → Gruppe erstellen |
| Pinch (2 Finger) über mehrere Ebenen | Zusammenführen (Merge) |
| 2-Finger-Tipp auf Ebene | Deckkraft-Modus: horizontal über Leinwand wischen ändert Deckkraft |
| 2-Finger-Halten auf Ebene | Ebeneninhalt auswählen (Alpha als Auswahl) |
| 2-Finger-Wischen rechts | Alpha-Lock umschalten |
| Tippen auf Kürzel (N) | Füllmethode + Deckkraft-Slider |

## 2. Ebenentypen
| Typ | Beschreibung |
|---|---|
| Rasterebene | Standard, RGBA |
| Gruppe | Container; einklappbar; Gruppe hat Sichtbarkeit; Füllmethode „Durchreichen" bzw. eigene (nach Flatten) |
| Textebene | Vektortext bis Rasterisierung (Spec 08) |
| Referenz-Ebene | Markierung für ColorDrop-Füllungen auf anderen Ebenen |
| Hintergrundfarbe | Volltonfarbe oder versteckt (Transparenz) |
| Maskenebene | An Ebene gebunden (§4) |
| Clipping-Ebene | Wird auf darunterliegende Ebene beschnitten |

## 3. Ebenen-Optionsmenü
Umbenennen · Auswählen · Kopieren · Ebene füllen · Leeren · **Alpha-Sperre** · **Maske** · **Clipping-Maske** · **Zeichenhilfe** (Ebene folgt Zeichenhilfe) · Umkehren · **Referenz** · Nach unten zusammenführen · Nach unten kombinieren (in Gruppe) · Rasterisieren (bei Text) · Text bearbeiten · (Gruppe: Ausdünnen / Flatten)

## 4. Masken
- **Ebenenmaske:** Graustufen-Ebene über Zielebene, weiß = sichtbar, schwarz = verborgen; Malen auf Maske verwendet Graustufen der aktuellen Farbe
- Masken-Optionen: Umkehren, Anwenden (in Ebene backen), Löschen, Sichtbarkeit
- **Clipping-Maske:** beliebige Ebene über einer anderen ist auf deren Alpha beschnitten; Ketten möglich
- **Alpha-Lock:** nur Pixel mit Alpha > 0 bemalbar; vorhandenes Alpha bleibt erhalten

## 5. Füllmethoden (vollständig)

Gruppiert wie im Referenzprodukt:

| Gruppe | Modi |
|---|---|
| Normal | Normal |
| Abdunkeln | Multiplizieren, Abdunkeln, Schattieren (Shade), Farbig nachbelichten, Linear nachbelichten, Dunklere Farbe |
| Aufhellen | Aufhellen, Negativ multiplizieren (Screen), Farbig abwedeln, Linear abwedeln (Hinzufügen), Hellere Farbe |
| Kontrast | Ineinanderkopieren (Overlay), Weiches Licht, Hartes Licht, Strahlendes Licht, Lineares Licht, Lichtpunkt (Pin Light), Harte Mischung |
| Differenz | Differenz, Ausschluss, Subtrahieren, Dividieren |
| Farbe | Farbton, Sättigung, Farbe, Luminanz |

= 27 Modi inkl. Normal (laut offiziellem Handbuch, Stand 2026-10).

**Schattieren (Shade):** Wurde im Referenzprodukt mit Version 5.4 eingeführt. Alte Dateien mit „Abdunkeln" wurden auf Shade umgestellt, und „Abdunkeln" verhält sich seitdem wie in anderen Programmen. Die Formel ist nicht dokumentiert. Bis Golden-Vergleiche vorliegen, wie die frühere Procreate-Variante von Abdunkeln umsetzen; siehe Offene Fragen. Formeln nach W3C *Compositing and Blending Level 1* bzw. ISO 32000 (PDF); Dividieren/Subtrahieren/Hellere/Dunklere Farbe/Harte Mischung/Strahlendes/Lineares Licht nach Adobe-Standarddefinition. Compositing in **linearem Licht wahlweise oder sRGB-gamma** – Default: **gamma-kodiert (sRGB-Raum)**, da Nutzer:innen dieses Verhalten aus Procreate/Photoshop erwarten. Option in Leinwandinformationen: „Lineares Mischen".

Alle Füllmethoden als GPU-Shader (GLSL/SPIR-V) + identische CPU-Referenzimplementierung (für Tests und Export).

## 6. Weitere Funktionen
- **Ebenendeckkraft** 0–100 %
- **Sperren** (keine Bearbeitung, kein Verschieben)
- **Duplizieren**, **Löschen**, **Zusammenführen**, **Gruppieren**, **Flatten (Gruppe)**
- **Ebene leeren** (3-Finger-Scrub)
- **Ebene umkehren** (Farbinvertierung)
- **Ebenen exportieren** einzeln (Spec 09)
- **Ebenen-Limit**: Hinweis „Maximale Ebenenzahl erreicht" mit Optionen (Leinwand verkleinern, zusammenführen)

## 7. Datenmodell (Kurzfassung, Details Architektur §5)
```kotlin
sealed interface LayerNode { val id: LayerId; var name: String; var visible: Boolean; var opacity: Float; var blendMode: BlendMode; var locked: Boolean }
data class RasterLayer(…, val tiles: TileGrid, var alphaLock: Boolean, var clipping: Boolean, var isReference: Boolean, var mask: MaskLayer?)
data class GroupLayer(…, val children: MutableList<LayerNode>, var collapsed: Boolean)
data class TextLayer(…, val text: RichText, val transform: Matrix)
```

## 8. Akzeptanzkriterien
- [x] Alle 27 Füllmethoden: GPU = CPU-Referenz ± 1/255 (Golden-Tests: `native/engine/tests/gpu_blend_test.cpp`, auf Gerät/Emulator; Schattieren vorläufig wie Abdunkeln, siehe Offene Fragen)
- [ ] Merge erzeugt pixelidentisches Ergebnis zur vorherigen Anzeige
- [ ] Alle Panel-Gesten aus §1 umgesetzt, jede Aktion undo-fähig
- [ ] 100 Ebenen bei 4K-Leinwand: Compositing ≥ 60 fps beim Pannen (Tile-Cache der Zusammenfassung unter/über aktiver Ebene)

## Offene Fragen
- [ ] (2026-10-31) Exakte Formel für „Schattieren (Shade)" ist nicht dokumentiert. Mit Testbildern aus dem Referenzprodukt ermitteln (eine Ebene mit Graustufen-Verlauf über einem Farbverlauf) und dann festlegen.

## Ergänzungen aus dem Handbuch (siehe referenz/R02 §6)
- [ ] **Solo-Sichtbarkeit** (Häkchen halten), Export ignoriert Solo
- [ ] **Sammelmenü** über Titel „Ebenen": Alle auswählen/abwählen, Gruppieren, Zusammenführen, Teilen, Duplizieren, Löschen
- [ ] **Private Ebenen** (nicht in Galerie-Vorschau, nicht im Zeitraffer), Label „Privat"
- [ ] Anpassungen nicht bei Mehrfachauswahl; Ausschneiden/Kopieren nur primäre Ebene
- [ ] Malen mit ausgewählter Gruppe öffnet Ebenenauswahl
- [ ] Ebenen in die Galerie ziehen = neue Leinwand je Ebene; in andere Leinwand = flaches Bild
- [ ] Zusammenführen: Name der unteren Ebene, Alpha-Lock wird ignoriert
- [ ] Ist die Maske primär, zeigt das Farbpanel nur Graustufen; Maske und Eltern transformieren gemeinsam
- [ ] Clipping-Ebene ganz unten = inaktiv, wird wieder aktiv, wenn eine Ebene darunter liegt
- [ ] Ebenennamen-Standard „Ebene N"; Textebene benennt sich nach Inhalt
