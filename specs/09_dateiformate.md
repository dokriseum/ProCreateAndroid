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
animation.json                       # Animationsassistent-Einstellungen
palette.json                         # in Leinwand eingebettete Farben (letzte Farben)
timelapse/segment_000.mp4 …          # Zeitraffer-Segmente
fonts/                               # eingebettete Schriften (nur wenn Lizenz erlaubt; sonst Name)
history/                             # optional: Undo-Historie (nicht persistiert in v1)
```

- `manifest.json` Schema in `schemas/atelier-manifest.schema.json` (wird in M1 erstellt)
- Speichern: **inkrementell** – nur geänderte Tiles; atomar via temporärem Verzeichnis + Rename
- Autosave: beim Verlassen der Leinwand, bei `onPause`, und alle 30 s bei ungesicherten Änderungen (im Hintergrund-Thread, kein Ruckeln)
- Interne Arbeitskopie entpackt im App-Speicher (`filesDir/canvases/<uuid>/`); ZIP nur beim Export/Teilen

## 2. Import

| Format | Phase | Hinweise |
|---|---|---|
| PNG, JPEG, WebP, HEIC/HEIF, BMP, GIF (1. Frame) | MVP | Als neue Leinwand oder Ebene |
| `.atelier` | MVP | Eigenes Format |
| PSD | 1.0 | Ebenen, Gruppen, Füllmethoden, Deckkraft, Masken, Clipping, Textebenen gerastert; Bibliothek: eigener Parser (Referenz: Adobe PSD Spec) |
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

## 4. Pinsel-, Paletten-, Verlaufsformat
- `.atbrush`: ZIP mit `brush.json` (alle Parameter aus Spec 03, Schema versioniert) + `shape.png`, `grain.png`, `preview.png`, optional `signature.png`
- `.atbrushset`: ZIP mit mehreren `.atbrush` + `set.json`
- `.atpalette`: JSON (Farben im Leinwand-Profil + sRGB-Fallback)
- `.atgradient`: JSON (Farbstopps)

## 5. Akzeptanzkriterien
- [ ] Roundtrip `.atelier` speichern/laden pixelidentisch inkl. aller Metadaten
- [ ] PSD-Export öffnet in Photoshop, Krita, GIMP, Affinity mit korrekten Ebenen und Füllmethoden
- [ ] PSD-Import einer 50-Ebenen-Datei 4K < 5 s
- [ ] Absturz während Speichern verliert nie mehr als die letzten 30 s Arbeit, Datei nie korrupt

## Ergänzungen aus dem Handbuch (siehe referenz/R01 §9.5–9.6, R02 §6.6)
- [ ] GIF-Import (alle Frames → Animationsassistent), MP4-/HEVC-Import als Frames (Limit = max. Ebenen)
- [ ] Animierter Export: Max. Auflösung / Web-tauglich, FPS, Schleife; GIF mit Dithering, Palette pro Frame, Transparenz + Alpha-Schwelle
- [ ] Ebenen-PNG-Dateinamen „Name-1", „Name-2", … (unterste Ebene zuerst)
- [ ] Paletten: `.swatches` (Interop, rechtlich prüfen), `.ase`, `.aco`
- [ ] Pinsel: `.brushlibrary` (Interop), `.abr`
- [ ] Formatversion im Manifest; ältere App-Version zeigt verständliche Meldung bei neueren Dateien
