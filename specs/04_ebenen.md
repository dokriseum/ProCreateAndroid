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
| Filterebene | Werte statt Pixel, zeigt alles darunter durch eine Anpassung (Spec 13 §5.2) |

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

> **Stand M2-LY-04:** Gruppen, Masken, Clipping, Alpha-Sperre und Referenz-Ebene sind umgesetzt.
> - **Modell:** flacher Stapel von unten nach oben, eine Gruppe steht direkt über ihrem zusammenhängenden Inhalt (`Layer.parentId`); Masken sind Eigenschaft ihrer Rasterebene (`LayerMask` mit eigener Id für die Pixel); `maskSelected` wählt die Maske zum Malen. Höchstens eine Referenz-Ebene.
> - **Zusammensetzen (GPU):** Der Baum zerfällt oben in Einheiten (Ebene samt Clipping-Kette oder Gruppe samt Inhalt); die Caches unten/oben fassen die Einheiten unter bzw. über der Einheit der aktiven Ebene zusammen. Gruppen mit „Durchreichen" und 100 % Deckkraft legen ihre Kinder direkt auf das Bild darunter, sonst isoliert (eigenes Zwischenziel je Schachtelungstiefe) und als Ganzes mit Füllmethode und Deckkraft (Durchreichen mit weniger Deckkraft: isoliert, Normal). Maskenwert = 1 − a + lum(rgb) des Maskenpixels (unbemalt und weiß zeigen, schwarz verbirgt); Malen auf der Maske nutzt die Graustufe der Farbe. Clipping beschneidet auf die Deckung der nächsten nicht beschnittenen Rasterebene darunter in derselben Gruppe (mit ihrer Maske, ohne ihre Deckkraft); ohne solche Basis (ganz unten, über einer Gruppe) ist es inaktiv; ausgeblendete Basis verbirgt die Kette.
> - **Alpha-Sperre:** Striche, Wischen und direkt malende Mischungen ändern nur die Farbe vorhandener Pixel; Radieren bleibt wirkungslos; ColorDrop und „Ebene füllen" behalten die Deckung.
> - **Zusammenführen** setzt Geschwister (Gruppen samt Inhalt, mit Masken und Clipping) wie angezeigt zusammen; Ergebnis Normal, 100 %, ohne Maske, Clipping und Alpha-Sperre. **Glätten** macht aus der Gruppe eine Rasterebene mit Name, Deckkraft und Füllmethode der Gruppe (Durchreichen → Normal). Gruppen können nicht beschnitten werden, keine Maske tragen und nicht bemalt werden; gesperrte oder ausgeblendete Gruppen sperren ihren Inhalt fürs Malen.
> - **Panel:** eingerückte Zeilen, Pfeil zum Einklappen, Maske als eigene Zeile unter ihrer Ebene, „↳" für Clipping, Hinweise für Sperre, Alpha-Sperre und Referenz; Optionsmenü mit Ebene füllen, Leeren, Alpha-Sperre, Maske, Clipping-Maske, Umkehren, Referenz, Nach unten zusammenführen/kombinieren, Glätten (Gruppen); Maskenmenü mit Umkehren, Anwenden, Füllen, Leeren, Löschen. Ziehen und über einer Ebene 0,5 s halten bildet beim Loslassen eine Gruppe (über einer Gruppe: hinein), unter eine aufgeklappte Gruppe gezogen landet die Ebene als oberstes Kind. Zwei Finger nach rechts schalten die Alpha-Sperre. Mehrfachauswahl kann gruppiert werden.
> - **Noch offen:** Kopieren in die Zwischenablage (Auswählen kam mit M2-SEL-01: Menü „Auswählen" und 2-Finger-Halten), Textebenen mit Spec 08 (die Ebenenoption Zeichenhilfe kam mit M2-TL-02), 2-Finger-Tipp (Deckkraft) im Panel mit den Leinwandgesten, Gruppen-Masken.

## 7. Datenmodell (Kurzfassung, Details Architektur §5)
```kotlin
sealed interface LayerNode { val id: LayerId; var name: String; var visible: Boolean; var opacity: Float; var blendMode: BlendMode; var locked: Boolean }
data class RasterLayer(…, val tiles: TileGrid, var alphaLock: Boolean, var clipping: Boolean, var isReference: Boolean, var mask: MaskLayer?)
data class GroupLayer(…, val children: MutableList<LayerNode>, var collapsed: Boolean)
data class TextLayer(…, val text: RichText, val transform: Matrix)
```

## 8. Akzeptanzkriterien
- [x] Alle 27 Füllmethoden: GPU = CPU-Referenz ± 1/255 (Golden-Tests: `native/engine/tests/gpu_blend_test.cpp`, auf Gerät/Emulator; Schattieren vorläufig wie Abdunkeln, siehe Offene Fragen)
- [x] Merge erzeugt pixelidentisches Ergebnis zur vorherigen Anzeige (± 1/255, `GpuLayers.ZusammenfuehrenErgibtDasAngezeigteBild` mit Gruppe, Maske, Clipping und Multiplizieren)
- [ ] Alle Panel-Gesten aus §1 umgesetzt, jede Aktion undo-fähig
- [ ] 100 Ebenen bei 4K-Leinwand: Compositing ≥ 60 fps beim Pannen (Tile-Cache der Zusammenfassung unter/über aktiver Ebene)

## Offene Fragen
- [ ] (2026-10-31) Exakte Formel für „Schattieren (Shade)" ist nicht dokumentiert. Mit Testbildern aus dem Referenzprodukt ermitteln (eine Ebene mit Graustufen-Verlauf über einem Farbverlauf) und dann festlegen.

## Ergänzungen aus dem Handbuch (siehe referenz/R02 §6)
- [x] **Solo-Sichtbarkeit** (Häkchen halten), Export ignoriert Solo
- [x] **Sammelmenü** über Titel „Ebenen": Alle auswählen/abwählen, Gruppieren, Zusammenführen, Teilen, Duplizieren, Löschen
- [x] **Private Ebenen** (nicht in Galerie-Vorschau, nicht im Zeitraffer), Label „Privat"
- [ ] Anpassungen nicht bei Mehrfachauswahl; Ausschneiden/Kopieren nur primäre Ebene
- [ ] Malen mit ausgewählter Gruppe öffnet Ebenenauswahl
- [x] Ebenen in die Galerie ziehen = neue Leinwand je Ebene; in andere Leinwand = flaches Bild
- [ ] Zusammenführen: Name der unteren Ebene, Alpha-Lock wird ignoriert
- [ ] Ist die Maske primär, zeigt das Farbpanel nur Graustufen; Maske und Eltern transformieren gemeinsam
- [ ] Clipping-Ebene ganz unten = inaktiv, wird wieder aktiv, wenn eine Ebene darunter liegt
- [ ] Ebenennamen-Standard „Ebene N"; Textebene benennt sich nach Inhalt
- [x] Ebenenauswahl per Berührung (Gestensteuerung): beim Bewegen hervorheben, Loslassen wählt, bei Überlappung Liste

> **Stand M2-LY-05:** Private Ebenen, Solo-Sichtbarkeit, Sammelmenü, Ebenenauswahl per Berührung und Ebenen zwischen Leinwänden sind umgesetzt.
> - **Solo:** Häkchen halten schaltet Solo an der Ebene ein, erneut halten (oder Antippen des Banners „Solo-Sichtbarkeit an") aus. Sichtbar bleiben die Solo-Ebene, die Gruppen über ihr und bei einer Gruppe ihr Inhalt; ausgeblendete bleiben ausgeblendet, verborgene Zeilen sind blass. Solo gehört zur Ansicht (`Document.soloLayerId`): kein Rückgängig-Schritt, wird nicht gespeichert, Rückgängig lässt es stehen. Zusammenführen beendet Solo, damit keine Ebene verloren geht. Der Kern bekommt je Ebene „durch Solo ausgeblendet" und setzt Export (`CanvasView.Document`), Galerie-Vorschaubild und Zeitraffer (`CanvasView.Preview`) mit der Sichtbarkeit davor zusammen (einmal anders zusammensetzen, danach wieder wie angezeigt).
> - **Private Ebenen:** Ebenenoption „Privat" und Aktionen › Hinzufügen › „Privates Foto einfügen"; Label „Privat", Kopien bleiben privat, Speicherformat `privateLayer`. Sie fehlen im Galerie-Vorschaubild und im Zeitraffer, Export und Ebenen-Teilen enthalten sie.
> - **Sammelmenü:** Titel „Ebenen ▾" wirkt auf aktive und sekundäre Ebenen: Alle auswählen/abwählen, Gruppieren, Zusammenführen (alles zwischen unterster und oberster), Teilen (PNG je Rasterebene, Gruppen samt Inhalt), Duplizieren (Kopie direkt über jedem Original, ein Schritt), Löschen (gesperrte bleiben, ein Schritt), In andere Leinwand mitnehmen.
> - **Ebenenauswahl per Berührung:** eigene Funktion der Gestensteuerung (□ + Berühren, □ + Stift, Halten, Stifttasten; standardmäßig aus). Getroffen sind sichtbare Rasterebenen mit Deckung unter dem Finger, gelesen aus den Ebenen-Vorschaubildern (128 px, ein Pixel Spielraum); beim Bewegen steht neben dem Finger die Liste mit der obersten hervorgehoben, Loslassen wählt sie, bei mehreren bleibt die Liste zum Antippen.
> - **Ebenen zwischen Leinwänden:** Statt Ziehen über den Leinwandwechsel werden Ebenen „mitgenommen" (Sammelmenü) und bleiben in einer Leiste, bis sie abgelegt oder verworfen werden: in der Galerie je Ebene eine neue Leinwand in Größe und Auflösung der Herkunft, benannt nach der Ebene; in einer anderen Leinwand je Ebene eine neue Ebene als flaches Bild (ohne Füllmethode und Maske, bei anderer Größe eingepasst). Gilt für den laufenden Prozess.
> - **Noch offen:** Anpassungen bei Mehrfachauswahl sperren, Ebenenauswahl beim Malen mit ausgewählter Gruppe, Graustufen-Farbpanel bei primärer Maske, gemeinsames Transformieren von Maske und Eltern.
