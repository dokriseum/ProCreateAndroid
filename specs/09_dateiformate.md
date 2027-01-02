# 09 – Dateiformate

## 1. Eigenes Projektformat `.atelier`

ZIP-Container (STORE für Tiles, DEFLATE für JSON), versioniert.

```
manifest.json            # Formatversion, App-Version, Leinwand-Metadaten, Farbprofil, Ebenenbaum
thumbnail.webp           # 512 px Vorschau
preview.png              # volle Größe, flach (optional, für Schnellansicht/Quick-Look)
layers/<layerId>/tiles/<x>_<y>.lz4   # 256×256 RGBA8 oder RGBA16F, LZ4-komprimiert, leere Tiles fehlen
layers/<layerId>/mask/…              # Maskentiles (8-bit)
text/<layerId>.json                  # Textebenen (Inhalt, Stil, Font-Referenz)
selections/<id>/…                    # gespeicherte Auswahlen
guides.json                          # Zeichenhilfen
animation.json                       # Animationsassistent-Einstellungen (umgesetzt im Manifest, siehe Spec 08 §6)
palette.json                         # in Leinwand eingebettete Farben (letzte Farben)
timelapse/segment_000.mp4 …          # Zeitraffer-Segmente
fonts/                               # eingebettete Schriften (nur wenn Lizenz erlaubt; sonst Name)
history/                             # optional: Undo-Historie (nicht persistiert in v1)
```

- `manifest.json` Schema in `schemas/atelier-manifest.schema.json` (wird in M1 erstellt)
- Speichern: **inkrementell** – nur geänderte Tiles; atomar via temporärem Verzeichnis + Rename
- Autosave: beim Verlassen der Leinwand, bei `onPause`, und alle 30 s bei ungesicherten Änderungen (im Hintergrund-Thread, kein Ruckeln)
- Interne Arbeitskopie entpackt im App-Speicher (`filesDir/canvases/<uuid>/`); ZIP nur beim Export/Teilen

> **Stand M1-IO-01:** Arbeitsverzeichnis `filesDir/canvases/<id>/` mit `manifest.json` (Format `atelier-canvas`, Version 1: Größe, Hintergrund, Ebenen mit Name, Sichtbarkeit, Deckkraft, Füllmethode als Code, Sperre, aktive Ebene, Zähler, Farben der Leinwand mit Verlauf) und `layers/<id>/tiles/<x>_<y>-<revision>.lz4` (16-Byte-Kopf „ATT1", Breite, Höhe, Format RGBA8 premultiplied, dann LZ4; leere Tiles fehlen). Speichern ist inkrementell: der Kern merkt sich pro Ebene die seit dem letzten Speichern geänderten Tiles, neue oder wiederbelebte Ebenen werden ganz übergeben. Atomar ohne Kopie des Verzeichnisses: neue Tiles bekommen die nächste Revision im Namen, das Manifest wird über eine Nachbardatei ersetzt (mit fsync), erst danach werden alte Dateien entfernt – ein Abbruch hinterlässt immer einen vollständigen Stand. Autosave im Hintergrund alle 30 s bei Änderungen, beim Pausieren und beim Beenden (dort wird kurz auf ein laufendes Speichern gewartet); ohne GPU (App im Hintergrund) liest der Kern aus den beim Freigeben gesicherten Seiten. Scheitert das Schreiben, wird beim nächsten Mal alles neu übergeben. Beim Start öffnet die App die zuletzt geänderte Leinwand (Galerie folgt mit M1-IO-02); unlesbare oder neuere Formate bleiben unangetastet liegen. Die Rückgängig-Historie wird nicht gespeichert. `preview.png`, ZIP für Export/Teilen und `schemas/atelier-manifest.schema.json` folgen.

> **Stand M2-LY-04:** Manifest-Version 2. Ebenen tragen zusätzlich `group`, `parent` (Id der Gruppe, 0 = oben), `alphaLock`, `clipping`, `reference`, `collapsed`, `passThrough` und `mask` (`{id, visible, tiles}`, Tiles unter `layers/<Masken-Id>/tiles/`); dazu `maskSelected`. Gruppen haben keine Tiles. Die Reihenfolge bleibt von unten nach oben, der Inhalt einer Gruppe steht direkt unter ihr. Ältere Stände (Version 1) laden unverändert; Version 2 wird von älteren App-Versionen als neueres Format abgelehnt.

> **Stand M2-SEL-01:** Gespeicherte Auswahlen (Spec 06 §1) liegen als `selections/0.sel`, `1.sel` … neben dem Manifest: Deflate-komprimierte Maske in Leinwandgröße, 1 Byte je Pixel. Die aktuelle Auswahl wird nicht gespeichert.

> **Stand M1-IO-02:** Das Manifest trägt zusätzlich `dpi` (Standard 132, fehlt in älteren Ständen). Neben dem Manifest liegt `thumbnail.webp` (512 px lange Kante, flächengemittelt verkleinert), geschrieben bei jedem Speichern mit GPU; ohne GPU bleibt das alte Vorschaubild. Die Galerie startet direkt auf dem Arbeitsverzeichnis: Anlegen schreibt ein Manifest ohne Tiles, Duplizieren kopiert das Verzeichnis nach `<neue-id>.neu/`, schreibt dort das Manifest mit neuer ID und Name und benennt es dann um; übrig gebliebene `*.neu`-Verzeichnisse werden beim Start der Galerie entfernt. Verzeichnisse, deren Name nicht zur ID im Manifest passt, werden nicht aufgelistet.

> **Stand M4-BR-02:** Papier im Manifest als `paper` (`texture`, `scale`, `strength`, `tooth`, `visibility`), nur wenn die Leinwand eins hat. `texture` ist der Name einer Körnung; eigene Bilder liegen in der Bildablage der App, nicht in der Leinwand.

> **Stand M4-IO-01:** Früherer Stand neben dem aktuellen: `previous.json` (Manifest), `previous.webp` (Vorschaubild), nach einer Größenänderung `previous-selections/`. Beide Manifeste nennen ihre Tiles beim Dateinamen und teilen sich unveränderte; aufgeräumt wird nur, was keines nennt. Reihenfolge beim Speichern: Tiles, beide Manifeste als Nachbardatei, dann `previous.json` und `manifest.json` umbenennen, danach Vorschaubild und Aufräumen. Scheitert es vor dem Umbenennen, verschwinden die neuen Dateien wieder. Wiederherstellen tauscht beide Manifeste über `previous.swap.json`; ein unterbrochener Tausch wird beim nächsten Zugriff beendet oder verworfen. Die Revision liegt danach über beiden Ständen, damit kein Tile-Name doppelt vergeben wird. Ein von „Galerie prüfen" ersetztes Manifest bleibt als `manifest.broken.json` liegen. Beim Duplizieren bleibt der frühere Stand beim Original.

## 2. Import

| Format | Phase | Hinweise |
|---|---|---|
| PNG, JPEG, WebP, HEIC/HEIF, BMP, GIF (1. Frame) | MVP | Als neue Leinwand oder Ebene |
| `.atelier` | MVP | Eigenes Format |
| PSD | 1.0 | Ebenen, Gruppen, Füllmethoden, Deckkraft, Masken, Clipping, Textebenen gerastert, Filterebenen eingerechnet (Spec 13 §5.2); Bibliothek: eigener Parser (Referenz: Adobe PSD Spec) |
| TIFF (ein-/mehrseitig, Ebenen nur als Bild) | 1.0 | libtiff |
| PDF (Seiten als Bilder) | 1.0 | `PdfRenderer` (Android) |
| `.procreate` | 1.x (rechtlich prüfen) | ZIP; `Document.archive` = NSKeyedArchiver-Binary-Plist; Ebenen als LZO-komprimierte Chunks → nur Interop-Lesen |
| `.brush`, `.brushset` | 1.x (rechtlich prüfen) | ZIP mit `Brush.archive` (Plist) + Shape/Grain-PNGs → Parameter-Mapping auf eigene Engine (Näherung) |
| `.abr` (Photoshop-Pinsel) | 2.0 | Nur Pinselspitzen (Sampled Tips) |
| `.ase`, `.aco`, `.gpl` | 1.0 | Paletten |
| `.ttf`, `.otf`, `.ttc` | 1.0 | Schriften |
| `.obj`, `.glb/.gltf` | 3D-Phase | |

## 3. Export (Teilen)

| Format | Optionen |
|---|---|
| `.atelier` | – |
| PSD | Ebenen, Gruppen, Füllmethoden erhalten; 8 Bit |
| PDF | Qualität: Gut / Besser / Beste; „Ebenen teilen" → eine Seite pro Ebene |
| JPEG | Qualität 0–100 |
| PNG | Transparenz; 8 / 16 Bit |
| WebP | Verlustbehaftet/verlustfrei |
| TIFF | 8 / 16 Bit, Profil eingebettet; CMYK bei CMYK-Leinwand |
| Ebenen als PNG-Dateien | ZIP oder Mehrfach-Teilen |
| Animiertes GIF / PNG / MP4 / WebM | siehe Spec 08 §6 |
| Zeitraffer MP4 | siehe Spec 08 §7 |

- ICC-Profil wird bei allen Formaten eingebettet, die es unterstützen
- Teilen über Android Sharesheet oder „Speichern unter" (SAF `ACTION_CREATE_DOCUMENT`)

> **Stand M1-IO-03:** Import von PNG, JPEG, WebP, HEIF, BMP und GIF (erstes Bild) über den System-Decoder (EXIF-Drehung berücksichtigt, Bilder mit großem Farbraum auf 8 Bit). Als neue Leinwand aus der Galerie (`Importieren` per SAF, `Foto` per Fotoauswahl, Teilen-Ziel für `image/*`): Originalgröße, lange Kante höchstens 4096 px, Name aus dem Dateinamen, 132 DPI; das Bild liegt in Ebene 1. Als Ebene über Aktionen › Hinzufügen (`Datei einfügen`, `Foto einfügen`): neue Ebene „Eingefügtes Bild" über der aktiven, mittig, nur verkleinert, wenn es nicht passt; ein Rückgängig-Schritt. Export über Aktionen › Teilen: PNG (Transparenz bei ausgeblendetem Hintergrund) oder JPEG (Qualität 0–100, Voreinstellung 90, Weiß unter transparenten Stellen), jeweils das fertige Bild in Leinwandgröße; `Teilen` über das Sharesheet (Datei kurz im Cache, FileProvider), `Speichern unter …` über SAF; Dateiname = Name der Leinwand. Ein PNG lässt sich verlustfrei importieren und wieder exportieren. Noch offen: `.atelier`, PSD, PDF, TIFF, WebP-Export, PNG 16 Bit, ICC-Profile, Ebenen als Dateien, Foto aufnehmen.

> **Stand M2-IO-04:** PSD und TIFF mit eigenen Codecs (`core/io/formats`), PDF über `PdfDocument` bzw. `PdfRenderer`. **Export** (Aktionen › Teilen): PNG, JPEG, WebP (Qualität 0–100, bei 100 verlustfrei), TIFF (8 oder 16 Bit; 16 Bit erweitert die 8-Bit-Werte, Deflate, gerades Alpha, DPI der Leinwand), PSD (8 Bit RGB, jede Ebene in Leinwandgröße mit Alpha, Name auch als Unicode, Deckkraft, Sichtbarkeit, Füllmethode – Schatten wird Abdunkeln –, Clipping, Maske als Kanal −2 samt Aus-Zustand, Gruppen als Abschnitte mit `pass` für Durchreichen; ein sichtbarer Hintergrund wird unterste Ebene „Hintergrundfarbe"; das fertige Bild liegt bei; Textebenen gerastert), PDF (Seitengröße aus Leinwand und DPI, Gut/Besser/Beste = 50/75/100 % Auflösung, Weiß unter Transparenz). „Ebenen teilen": jede Rasterebene als PNG (`Name-1.png` … von unten; Teilen schickt die Dateien zusammen, Speichern unter ein ZIP) oder als PDF mit einer Seite je Ebene. **Import** aus der Galerie (Dateiart nach den ersten Bytes): PSD mit Ebenen, Gruppen, Masken, Füllmethoden, Deckkraft und Clipping (8/16 Bit RGB oder Graustufen; Kanäle roh, PackBits oder ZIP; ohne Ebenen das fertige Bild); TIFF mit allen gleich großen Seiten als Ebenen (Graustufen, RGB, Palette, Alpha; roh, PackBits, LZW, Deflate; Streifen und Kacheln); PDF mit bis zu 50 Seiten als Ebenen bei 144 DPI auf Weiß. Bei mehreren Seiten ist nur die erste sichtbar. Lange Kante höchstens 4096 px (größere werden verkleinert); erlaubt die Leinwandgröße nicht genug Ebenen (Spec 01 §6), wird nur das fertige Bild übernommen. Abgelehnt werden PSB, CMYK/Lab, JPEG im TIFF und getrennte TIFF-Ebenen. PNG 16 Bit und eingebettete ICC-Profile folgen mit 16-Bit-Leinwänden und Farbmanagement; `.atelier` als Austauschdatei folgt.

> **Stand M3-IO-06:** Interop-Import, vor einer Store-Veröffentlichung juristisch zu prüfen (Produktüberblick §3); es wird nichts aus dem Original mitgeliefert. **`.procreate`** aus der Galerie (Importieren, Teilen an die App; erkannt als ZIP mit `Document.archive`): eigene Leser für binäre (`bplist00`) und XML-Property-Listen (ohne DTDs und externe Entitäten) und für NSKeyedArchiver; aus `SilicaDocument` Größe, Kachelgröße, Ebenen (`SilicaLayer` mit Name, Deckkraft, ausgeblendet, Füllmethode – `extendedBlend` vor `blend` –, Clipping, Maske als eigene Ebene) und Gruppen (mit `children`), Hintergrundfarbe (4 × float32) als unterste Ebene „Hintergrundfarbe", wenn sie nicht ausgeblendet ist, und das fertige Bild (`composite`) für den Fall zu vieler Ebenen. Kacheln `<UUID>/<Spalte>~<Zeile>.chunk`: LZO1X (eigener, abgesicherter Entpacker), LZ4-Rahmen oder -Block, unkomprimiert, wenn die Länge passt; Randkacheln kleiner oder voll. Weil Lage der Kachelzeilen, Zeilenrichtung in der Kachel, Drehung der Leinwand und Reihenfolge der Ebenen nicht öffentlich beschrieben sind, setzt der Import alle 64 Kandidaten verkleinert (48 px, Normal-Mischung) zusammen und nimmt den, der `QuickLook/Thumbnail.png` am nächsten kommt; ohne Vorschaubild gilt „Zeile 0 oben, oberste Ebene zuerst". Danach wie PSD: lange Kante höchstens 4096 px, Ebenen-Limit der Leinwandgröße. ZIP-Pfade mit Backslash werden angenommen. **`.brush`/`.brushset`** über „Importieren" in der Pinselbibliothek: `Brush.archive` (`SilicaBrush`) je Pinsel, beim Set ein Ordner je Pinsel und `brushset.plist` (Name, Reihenfolge; nicht aufgeführte Ordner hinten an). Abgebildet werden nur vorhandene Werte, näherungsweise: Abstand, Jitter, StreamLine, Abfall, Fluss, Form (Drehung, Streuung, Anzahl, Zufall, Spiegeln, Rundheit, Azimut, invertiert), Körnung (bewegt/texturiert, Skalierung, Drehung, Tiefe, Versatz), Druck-/Neigungs-/Tempo-Kopplung von Größe, Fluss und Deckkraft, Verjüngung (Stift und Finger gleich), Nassmischung, Start- und Grenzwerte für Größe und Deckkraft. `Shape.png`/`Grain.png` werden eigene Bilder (weiß = Farbe); Verweise auf eingebaute Bilder des Originals bleiben rund bzw. ohne Körnung. **Nicht an echten Dateien geprüft:** die Tests nutzen selbst gebaute Dateien; Füllmethoden-Nummern und Pinsel-Schlüssel folgen öffentlichen Beschreibungen. Offen: Zeitraffer-Video aus der Datei, Textebenen, Referenz-/Animationseinstellungen, Farbprofil, `.swatches`, `.brushlibrary`.

> **Stand M3-RD-03:** Tiles tragen ihr Pixelformat im Kopf (Feld 8: 0 = RGBA8, 1 = RGBA16F; ältere Tiles 0). PNG und TIFF lassen sich mit 8 oder 16 Bit exportieren; eine 16-Bit-Leinwand liefert dabei ihre volle Tiefe, sonst werden 8-Bit-Werte erweitert (16-Bit-PNG mit eigenem Encoder). Eine CMYK-Leinwand schreibt TIFF als CMYK (Photometric 5, InkSet 1, 8 oder 16 Bit) auf weißem Papier ohne Transparenz, separiert mit dem Druckmodell aus Spec 05 §4; ein ICC-Profil wird nicht eingebettet. TIFF-Import liest jetzt auch CMYK (über dasselbe Modell, gestrichen).

> **Stand M3-IO-07:** `.abr` über „Importieren" in der Pinselbibliothek (erkannt an der Version im Kopf; bei 6, 7 und 10 zusätzlich am ersten `8BIM`). Version 1/2: Einträge vom Typ 2 (Spitze) mit Abstand und – ab 2 – Unicode-Namen; berechnete Spitzen (Typ 1) werden übergangen. Version 6/7/10 (Unterversion 1 oder 2): Spitzen aus dem Abschnitt `samp`, Name und Abstand je Spitze aus `desc` über die Schlüssel `Nm  `, `Spcn` und `sampledData` (erster Name und letzter Abstand eines Blocks); andere Abschnitte (`patt` usw.) bleiben unbeachtet. Bilder 8 oder 16 Bit (oberes Byte), roh oder PackBits; 255 deckt voll (wie Weiß in eigenen Formbildern); lange Kante höchstens 2048 px (flächengemittelt verkleinert), höchstens 1000 Spitzen. Jede Spitze wird ein Pinsel mit Standardwerten und dieser Form (eigenes Bild); ohne Namen „Spitze N". Eine Spitze landet im Set „Importiert", mehrere in einem neuen Set mit dem Dateinamen. Nicht übernommen: Pinselvoreinstellungen (Dynamik, Streuung, Struktur, Dual Brush, Farbe), Muster. Nicht an echten Dateien geprüft; die Tests nutzen selbst gebaute Dateien nach öffentlichen Beschreibungen.

> **Stand M4-IO-03:** PSD-Import liest auch CMYK und übernimmt einfache Textebenen als Text, wenn die Schrift da ist. Bilder, Pinsel und Paletten lassen sich mehrfach auswählen, PNG, JPEG, GIF und MP4 in die Gerätegalerie sichern, lange Aufträge abbrechen. Einzelheiten in Spec 13 §1.5.

## 4. Pinsel-, Paletten-, Verlaufsformat
- `.atbrush`: ZIP mit `brush.json` (alle Parameter aus Spec 03, Schema versioniert) + `shape.png`, `grain.png`, `preview.png`, optional `signature.png`
- `.atbrushset`: ZIP mit mehreren `.atbrush` + `set.json`

> **Stand M2-BR-09:** `brush.json` = `{format: "atelier-brush", version: 1, brush: …}` mit dem Pinsel wie in der Bibliothek (Standardwerte weggelassen, ohne Zurücksetzpunkt); Bilder als 8-Bit-Graustufen-PNG: `shape.png`, `grain.png`, beim Dual Brush zusätzlich `dual-shape.png`, `dual-grain.png`; `preview.png` = Strichvorschau, dunkel auf transparent. `set.json` = `{format: "atelier-brush-set", version: 1, name, brushes: [Dateinamen in Reihenfolge]}`, die Pinsel als `NNN-Name.atbrush` im selben ZIP. Beim Import nutzt ein PNG, das dem eingebauten Bild gleichen Namens gleicht, dieses; andere werden eigene Bilder (`pinsel/bilder/form-…png` bzw. `korn-…png`, Name aus der Prüfsumme, gleiche nur einmal); fehlt ein PNG, bleiben nur eingebaute Namen. Gelesen werden auch Graustufen mit Alpha, RGB und RGBA (Helligkeit × Deckung). Neuere Versionen werden abgelehnt, ebenso Einträge über 32 MB und Dateien über 128 MB. Teilen über das Sharesheet (lange drücken auf Pinsel oder Set), Importieren über „Importieren" in der Bibliothek (Dateiauswahl): einzelne Pinsel ins Set „Importiert", Sets als neues Set, immer mit neuen Ids. Signatur (`signature.png`) folgt mit der Signatur in „Über diesen Pinsel".
- `.atpalette`: JSON (Farben im Leinwand-Profil + sRGB-Fallback)
- `.atgradient`: JSON (Farbstopps)

## 5. Akzeptanzkriterien
- [ ] Roundtrip `.atelier` speichern/laden pixelidentisch inkl. aller Metadaten
- [ ] PSD-Export öffnet in Photoshop, Krita, GIMP, Affinity mit korrekten Ebenen und Füllmethoden
- [ ] PSD-Import einer 50-Ebenen-Datei 4K < 5 s
- [ ] Absturz während Speichern verliert nie mehr als die letzten 30 s Arbeit, Datei nie korrupt

## Ergänzungen aus dem Handbuch (siehe referenz/R01 §9.5–9.6, R02 §6.6)
- [ ] GIF-Import (alle Frames → Animationsassistent), MP4-/HEVC-Import als Frames (Limit = max. Ebenen)
- [x] Animierter Export: Max. Auflösung / Web-tauglich, FPS, Schleife; GIF mit Dithering, Palette pro Frame, Transparenz + Alpha-Schwelle (M3-TL-06)
- [ ] Ebenen-PNG-Dateinamen „Name-1", „Name-2", … (unterste Ebene zuerst)
- [ ] Paletten: `.swatches` (Interop, rechtlich prüfen), `.ase`, `.aco`
- [ ] Pinsel: `.brushlibrary` (Interop), `.abr`
- [ ] Formatversion im Manifest; ältere App-Version zeigt verständliche Meldung bei neueren Dateien
