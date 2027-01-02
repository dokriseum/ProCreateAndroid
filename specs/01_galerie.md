# 01 – Galerie

Startbildschirm der App. Zeigt alle Leinwände als Raster aus Vorschaubildern.

> **Stand M1-IO-02:** Die Galerie ist der Startbildschirm. Raster mit adaptiver Spaltenzahl (Zielbreite 220 dp), Vorschaubild im Seitenverhältnis auf Schachbrett, darunter Titel („Unbenanntes Kunstwerk", solange leer) und Pixelmaße; Reihenfolge nach Änderungsdatum. `+` öffnet die Vorlagen aus §2 (ohne Gesichtsmalerei) und „Eigene Größe" mit Breite, Höhe, Einheit (px, mm, cm, in) und DPI; Umrechnung live, jede Seite 1–4096 px. Tippen auf das Vorschaubild öffnet die Leinwand, Tippen auf den Titel benennt um, Wischen nach links zeigt `Duplizieren` und `Löschen` (mit Bestätigung, ohne Papierkorb). Das Duplikat heißt „<Name> Kopie" und ist eine unabhängige Kopie des Arbeitsverzeichnisses. `Galerie` in der Leinwand speichert und kehrt zurück. Das Vorschaubild (512 px lange Kante, WebP) entsteht beim Speichern aus dem fertigen Bild. Seit M1-IO-03: `Importieren` (Datei) und `Foto` (Fotoauswahl) in der Kopfzeile sowie Teilen-Ziel für Bilder legen je eine neue Leinwand in Bildgröße an (Spec 09 §2). Noch offen: Teilen, Auswahlmodus, manuelle Sortierung, Stacks, Import weiterer Formate und per Drag & Drop, Vorschau-Vollbild, Drehen, Farbprofil, Zeitraffer-Einstellungen, eigene Vorlagen, Ebenen-Limit.

> **Stand M3-RD-03:** Eigene Leinwand wählt das Farbprofil (sRGB, Generisches CMYK gestrichen, CMYK ungestrichen; Display P3 und Adobe RGB offen) und die Farbtiefe 8 oder 16 Bit. 16 Bit hält Ebenen, Caches und Puffer als RGBA16F, wenn die GPU in Halbfloat rendern kann (sonst 8 Bit mit Hinweis unter Aktionen › Leinwand); Speichern, Laden, Rückgängig über den Arbeitsspeicher und das Sichern bei Geräteverlust behalten die volle Tiefe. Anpassungen rechnen seit M4-FX-01 ebenfalls in voller Tiefe. Die übrigen Rechenwege auf der CPU (Füllen, Transformieren, Auswahl, Leinwandgröße) arbeiten weiter in 8 Bit und runden die betroffenen Bereiche dabei. Das Ebenen-Limit (§6) rechnet für 16-Bit-Leinwände mit 8 Byte je Pixel.

> **Stand M2-IO-05:** Die Anordnung liegt in `galerie.json` (Reihenfolge der obersten Ebene, Stacks mit eigener Reihenfolge, Sortierung). Neue und importierte Leinwände erscheinen vorne. Kopfzeile: `Auswählen` · `Sortieren` (manuell, Name, Datum geändert, Datum erstellt) · `Importieren` · `Foto` · `+`. Langes Drücken hebt eine Kachel an. Loslassen über einer anderen Kachel verschiebt sie (setzt die Sortierung auf manuell). Antippen weiterer Kacheln während des Ziehens nimmt sie mit. Halten über einer Kachel, bis sie zweimal blau blinkt (0,7 s), legt alles in einen Stack bzw. erzeugt einen neuen („Stack"). Stacks zeigen bis zu drei versetzte Vorschaubilder, öffnen sich per Tippen und benennen sich über den Titel um. Ziehen auf „‹ Galerie" nimmt Leinwände heraus, leere Stacks verschwinden. Auswahlmodus mit Darüberwischen: Stapeln bzw. Herausnehmen, Teilen, Duplizieren, Löschen (eine Rückfrage für alle). Teilen aus Galerie und Wisch-Menü in allen Formaten aus Spec 09, ohne die Leinwand zu öffnen (Offscreen-Engine), mehrere Dateien in einem Teilen-Vorgang. Teilen-Ziel nimmt ein oder mehrere Bilder, PDFs und PSDs an. Mehrere Dateien landen ohne Öffnen in der Galerie. Gleiches gilt für Drag & Drop aus anderen Apps (Split-Screen), bei genau einer Datei öffnet sie sich. Noch offen: Drag-&-Drop-Export aus der Galerie, Teilen-Ziel für Pinsel und eigenes Format, Vorschau-Vollbild, Drehen, automatisches Scrollen beim Ziehen.

## 1. Layout

- **Kopfzeile (rechts):** `Auswählen` · `Importieren` · `Foto` · `+` (Neue Leinwand)
- **Kopfzeile (links):** App-Name / Logo → öffnet Einstellungen & Info
- **Raster:** Vorschaubilder im Seitenverhältnis der Leinwand, darunter Titel + Pixelmaße
- Sortierung: manuell per Drag & Drop (Standard), zusätzlich Name / Datum geändert / Datum erstellt
- Querformat und Hochformat; Spaltenzahl abhängig von Breite (≥ 2, Zielbreite Kachel ~220 dp)

## 2. Neue Leinwand (`+`)

Popover mit Liste von Vorlagen:

| Vorlage (Standard) | Maße | DPI |
|---|---|---|
| Bildschirmgröße | Gerätepixel | 132 |
| Quadrat | 2048 × 2048 | 132 |
| 4K | 4096 × 1714 | 132 |
| A4 | 210 × 297 mm | 300 |
| 4×6 Foto | 6 × 4 in | 300 |
| US-Papier | 8,5 × 11 in | 300 |
| Gesichtsmalerei (Phase 3) | Vorlage für AR-Gesichtsmalerei | 132 |

> **Stand M3-TL-09:** Vorlage „Gesichtsmalerei" mit 2048 × 2048 px bei 132 DPI (quadratisch wie die Gesichtstextur), nutzbar mit dem Modus Gesicht im Referenz-Begleiter (Spec 08 §5, R01 §10).

**Eigene Leinwand** (Ordner-Symbol mit `+`):
- **Abmessungen:** Breite, Höhe, Einheit (px, mm, cm, in), DPI; zeigt „Max. Ebenen: N" live an (berechnet aus RAM-Budget, siehe §6)
- **Farbprofil:** RGB (sRGB IEC61966-2.1, Display P3, Adobe RGB), CMYK (Generic CMYK, Coated FOGRA39 …) – CMYK wird intern als RGB mit Soft-Proof + CMYK-Export realisiert
- **Zeitraffer-Einstellungen:** 1080p / 2K / 4K, Qualität (Niedrig/Gut/Studio/Verlustfrei)
- **Leinwandeigenschaften:** Hintergrundfarbe, Hintergrund ausgeblendet (Transparenz)
- Speichern als Vorlage mit Namen; Vorlagen per Wischen links löschen/bearbeiten

## 3. Interaktionen

| Geste | Aktion |
|---|---|
| Tippen auf Vorschau | Leinwand öffnen (Zoom-Animation aus Kachel) |
| Tippen auf Titel | Umbenennen |
| Wischen nach links auf Kachel | `Teilen` · `Duplizieren` · `Löschen` |
| Lange drücken + ziehen | Umsortieren; auf andere Kachel ziehen + halten → Stack erstellen |
| Zwei-Finger-Pinch-Out auf Kachel | Vorschau-Vollbild; Wischen = nächste/vorherige |
| Zwei-Finger-Drehen auf Kachel | Leinwand um 90° drehen |

**Auswahlmodus:** Mehrere Kacheln markieren → `Stapeln` · `Vorschau` · `Teilen` · `Duplizieren` · `Löschen`.

## 4. Stacks

- Ordner mit gestapelter Vorschau (bis 3 Bilder versetzt)
- Name editierbar, eigene Sortierung
- Kachel aus Stack herausziehen → Stack-Titel antippen-halten → zurück in Galerie
- Keine verschachtelten Stacks

## 5. Import

- **Importieren:** Android Storage Access Framework (SAF) – Formate siehe Spec 09
- **Foto:** System-Photo-Picker; Bild wird als neue Leinwand in Originalgröße angelegt
- **Drag & Drop** aus anderen Apps (Split-Screen) in die Galerie
- **Teilen-Ziel:** App erscheint im Android-Share-Sheet für Bilder, PSD, eigenes Format, Pinsel

## 6. Ebenen-Limit-Berechnung

```
maxLayers = floor( (ramBudget - baseOverhead) / (w * h * bytesPerPixel * tileOverheadFactor) )
ramBudget       = min(0.45 * totalDeviceRam, ActivityManager.largeMemoryClass * 0.8)
bytesPerPixel   = 4 (RGBA8 Ebenen) | 8 (RGBA16F bei 16-Bit-Modus)
tileOverhead    = 1.1
```
Anzeige nach Leinwand-Erstellung im Ebenen-Panel („Verfügbare Ebenen").

## 7. Akzeptanzkriterien

- [ ] Galerie mit 500 Leinwänden scrollt mit 60 fps (Vorschauen gecacht, 512 px lange Kante, WebP)
- [ ] Neue Leinwand aus allen Vorlagen erstellbar, eigene Vorlage persistent
- [x] Stacks erstellen/auflösen per Drag & Drop
- [ ] Duplizieren erzeugt unabhängige Kopie inkl. Zeitraffer
- [ ] Löschen mit Bestätigungsdialog; Papierkorb (30 Tage) optional (Einstellungen)
- [ ] Import aller in Spec 09 als „MVP" markierten Formate

## Ergänzungen aus dem Handbuch (siehe referenz/R01 §9)
- [ ] Leinwandgröße 1 × 1 px bis 16384 px pro Seite (gerätespezifisch begrenzt)
- [ ] Vorschau: Pinch auf Kachel, Pfeile per Tippen, Rand-Tippen blättert, Doppeltipp öffnet; **Hover-Vorschau** spielt Zeitraffer / Animation / 3D-Drehteller ab
- [x] Mehrfachauswahl durch leichtes Darüberwischen; beim Ziehen weitere Kacheln antippen = mitnehmen
- [x] In Stack ablegen: halten bis Stack zweimal blau blinkt; Herausnehmen über Zurück-Button „‹ Stack"
- [x] Standardnamen „Unbenanntes Kunstwerk" / „Stack"
- [x] PDF-Import: Seite = Ebene, öffnet im Seitenassistenten (Spec 08 §11), weiße Seiten werden transparent
- [ ] Drag-&-Drop-Export mit einstellbarem Standardformat
- [ ] Zeitraffer-Einstellungen bei Leinwanderstellung: Auflösung, Qualität, HEVC-Schalter (transparenter Zeitraffer nur mit sRGB + HEVC)
- [x] Startbildschirm-Widget mit zuletzt bearbeitetem Werk (Glance)

> **Stand M3-UI-07:** Widget „Zuletzt bearbeitet" (Glance, ab 2 × 2, größenveränderbar): Vorschaubild und Name der zuletzt geänderten Leinwand, ohne Leinwand „Noch kein Kunstwerk". Tippen startet die Galerie mit der Leinwand, die sich gleich öffnet; Zurück führt in die Galerie. Neu gezeichnet wird beim Verlassen der Leinwand (nach dem letzten Speichern) und der Galerie, nur wenn ein Widget existiert. Hover-Vorschau: schwebt ein Stift oder eine Maus 350 ms über einer Kachel, spielt sie ab – Animationen (Animationsassistent) als Bildfolge mit Haltedauer und Takt (höchstens 48 Bilder, 320 px), 3D-Leinwände als Drehteller (36 Bilder, eine Umdrehung), sonst den Zeitraffer (MP4-Stücke nacheinander, ohne Ton); Bilder rechnet eine Engine ohne Bildschirm, ohne die Leinwand zu öffnen; die letzten drei bleiben im Speicher. Nicht beim Auswählen, Ziehen oder offenen Wischmenü. Noch offen in der Zeile „Vorschau": Vollbildvorschau per Pinch, Pfeile, Blättern, Doppeltipp.
