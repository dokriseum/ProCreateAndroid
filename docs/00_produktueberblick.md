# 00 – Produktüberblick

## 1. Referenzprodukt

**Procreate** (Savage Interactive, iPadOS) ist eine Raster-Zeichen- und Mal-App, optimiert für Touch + Apple Pencil. Kernmerkmale:

- Extrem geringe Eingabelatenz, „Papiergefühl"
- Mächtige, aber minimalistische UI – Leinwand steht im Vordergrund
- Eigene Pinsel-Engine („Valkyrie") mit ~200 Standardpinseln und vollem Pinselstudio
- Ebenen mit 25+ Füllmethoden, Masken, Clipping
- Gestenbasierte Bedienung (2-Finger-Tipp = Undo usw.)
- Zeitraffer-Aufnahme jeder Zeichnung
- Animation Assist, Text, 3D-Painting, Zeichenhilfen (Perspektive, Symmetrie)
- Einmalkauf, keine Cloud-Pflicht, alles lokal

## 2. Produktvision „Atelier"

> Die beste Raster-Zeichen-App für Android-Tablets mit Stylus (S Pen, USI-Stifte, Wacom EMR) – funktional gleichwertig zu Procreate, technisch auf Android optimiert.

### Zielgruppe
1. Illustrator:innen / Concept Artists (Profi)
2. Hobby-Zeichner:innen, Studierende
3. Comic/Manga-Zeichner:innen
4. Lettering/Kalligrafie

### Zielgeräte
- **Primär:** Android-Tablets mit aktivem Stift (Samsung Galaxy Tab S-Serie, Lenovo Tab P/Yoga, Xiaomi Pad mit Pen, OnePlus Pad)
- **Sekundär:** Smartphones mit Stift (Galaxy S Ultra / Note), Chromebooks mit Stift
- **Tertiär:** Finger-only Tablets (eingeschränkt, aber nutzbar)

## 3. Rechtliche Leitplanken (verbindlich)

| Erlaubt | Nicht erlaubt |
|---|---|
| Funktionen und Workflows nachbauen | Name/Logo „Procreate" oder verwechselbare Namen |
| Allgemeine UI-Prinzipien (Werkzeugleiste oben, Slider links) | Originale Icons, Grafiken, Pinsel-Texturen, Sounds |
| Standard-Füllmethoden (sind Industriestandard) | Code oder Binärteile aus Procreate |
| Import von `.procreate`-Dateien zur Interoperabilität (Format ist ZIP + Plist) – vor Release juristisch prüfen | Bezeichnungen, die Zugehörigkeit suggerieren („Procreate for Android") |
| Import von `.brush`/`.brushset` (Interoperabilität) – juristisch prüfen | Mitausliefern von Procreate-Standardpinseln |

**Hinweis:** Vor Store-Veröffentlichung Markenrecht und Interop-Import durch Fachanwalt prüfen lassen.

## 4. Produktprinzipien

1. **Leinwand zuerst** – UI nur so viel wie nötig, ausblendbar (Vollbild).
2. **Latenz ist Feature Nr. 1** – Stift-zu-Pixel < 20 ms Ziel (siehe Spec 10).
3. **Alles rückgängig machbar** – mindestens 250 Undo-Schritte.
4. **Offline & lokal** – kein Konto, keine Cloud-Pflicht.
5. **Gesten statt Menüs** für häufige Aktionen.
6. **Nichtdestruktiv wo möglich**, ohne die Einfachheit zu opfern.

## 5. Glossar

| Begriff | Bedeutung |
|---|---|
| Leinwand / Canvas | Das Dokument, bestehend aus Ebenen, fester Pixelgröße und DPI |
| Stack | Ordner in der Galerie, der mehrere Leinwände gruppiert |
| Dab / Stempel | Ein einzelner Abdruck der Pinselform; ein Strich = Folge von Dabs |
| Shape (Form) | Graustufenbild, das die Silhouette eines Dabs definiert |
| Grain (Körnung) | Graustufen-Textur, die innerhalb des Strichs moduliert wird |
| Streamline | Glättung der Stifteingabe |
| QuickShape | Automatisches Erkennen/Begradigen von Formen nach Halten am Strichende |
| ColorDrop | Füllen durch Ziehen der Farbe auf die Leinwand |
| Alpha-Lock | Ebene so sperren, dass nur bereits bemalte Pixel verändert werden |
| Clipping Mask | Ebene ist auf die darunterliegende Ebene beschnitten |
| Tile | 256×256-Pixel-Kachel, interne Speichereinheit einer Ebene |
| Command | Atomare, rückgängig machbare Dokumentänderung |
