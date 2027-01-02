# 05 – Farbe

## 1. Farbpanel

Popover (oder schwebendes Fenster, wenn aus dem Panel gezogen). Oben: **aktuelle Farbe** (groß) und **sekundäre Farbe**; Tipp auf sekundäre = tauschen. Darunter ein Verlauf der **letzten 10 Farben**.

Unten Tabs:

### 1.1 Disc
- Äußerer Farbtonring, innere Sättigungs-/Helligkeitsscheibe
- Pinch-Zoom in die innere Scheibe für Feinauswahl
- Doppeltipp rastet auf nächsten Hauptwert (z. B. reines Weiß, 50 % Grau, volle Sättigung)

### 1.2 Klassisch (Classic)
- Quadrat Sättigung (x) × Helligkeit (y), darunter Slider H, S, B

### 1.3 Harmonie
- Farbscheibe mit Harmonie-Modi: **Komplementär, Geteilt-komplementär, Analog, Triadisch, Tetradisch**
- Helligkeitsslider unten
- Tipp auf Harmonie-Farbpunkt = als aktuelle Farbe übernehmen

### 1.4 Werte (Value)
- Slider + Zahlenfelder: **HSB**, **RGB** (0–255), **Hex**
- Bei CMYK-Leinwand zusätzlich CMYK-Werte (Anzeige über Soft-Proof)

### 1.5 Paletten
- Liste von Paletten; Standardpalette markiert (erscheint unten in jedem Tab als Kompaktansicht)
- Ansichten: Kompakt / Karten (mit Farbnamen)
- Palette erstellen: leer, **aus Kamera**, **aus Datei**, **aus Foto** (k-means mit k = 30 im Lab-Raum)
- Farbfeld: Tipp = wählen, lange drücken = Ersetzen/Löschen, Leere Zelle tippen = aktuelle Farbe speichern
- Import/Export: `.swatches`-ähnliches eigenes Format (JSON in ZIP), Interop: `.ase` (Adobe Swatch Exchange), `.aco`, GIMP `.gpl`
- Raster: Kompakt 10 Felder pro Zeile, Karten 3 pro Zeile; Standardgröße 30 Felder (das Referenzprodukt nennt kein Limit)

> **Stand M1-CL-01:** Farbknopf oben rechts: Tippen öffnet das Panel, Halten wechselt zur vorigen Farbe. Oben Primär- und Sekundärfarbe (Tipp tauscht), darunter der Verlauf der letzten 10 Farben, mit denen gemalt wurde (neueste links, ohne Doppelte; vorerst nur im Speicher, in die Datei mit M1-IO-01). Ansichten: **Scheibe** (Farbtonring, Innenscheibe Sättigung × Helligkeit über eine elliptische Abbildung, so dass auch die Ecken des Quadrats erreichbar sind; Doppeltipp rastet auf Farbton-Vielfache von 30° bzw. Sättigung/Helligkeit 0, ½, 1), **Klassisch** (Quadrat und Slider H, S, B), **Werte** (Slider mit Zahlenfeld für H, S, B, R, G, B und Hex). Der Farbton bleibt bei Grau erhalten; ein Zug auf Scheibe oder Slider zählt als eine Änderung der vorigen Farbe. Harmonie (§1.3), Paletten (§1.5), das schwebende Panel und Pinch-Zoom in der Scheibe folgen.

> **Stand M2-CL-03:** Das Panel hat die Tabs Scheibe, Klassisch, Harmonie, Werte und Paletten (rollbare Tableiste). **Harmonie:** Modus über ein Menü (Standard Komplementär; Geteilt-komplementär ±150°, Analog ±30°, Triadisch 120°/240°, Tetradisch als Rechteck 60°/180°/240°); die Scheibe zeigt Farbton als Winkel und Sättigung als Abstand bei der aktuellen Helligkeit, die Harmoniepunkte sind mit der Grundfarbe verbunden; Ziehen setzt die Grundfarbe, Tippen auf einen Harmoniepunkt übernimmt ihn, Helligkeit per Slider darunter. **Paletten** gelten für die ganze App (`paletten.json` im App-Speicher, Start: „Grundfarben" mit 30 Feldern). Jede Palette zeigt mindestens 30 Felder in Zeilen zu 10 und immer ein freies; die Standardpalette steht kompakt (drei Zeilen sichtbar) unter Scheibe, Klassisch, Harmonie und Werte. Feld tippen wählt, leeres Feld tippen speichert die aktuelle Farbe, Halten öffnet Ersetzen/Löschen. Tab Paletten: Kompakt oder Karten (3 je Zeile, Name aus der Datei oder automatisch aus Grundton und Zusatz wie „Blau, dunkel"), „+" für neu (leer, aus Datei, aus Foto, aus Kamera), „…" je Palette für Als Standard, Umbenennen, Duplizieren, Teilen (als .atpalette, .ase, .aco, .gpl) und Löschen. Aus Foto/Kamera: Bild auf 400 px verkleinert, k-means mit k = 30 im Lab-Raum (D65) über höchstens 12 000 Pixel, Start nach k-means++ mit festem Seed, nach Häufigkeit sortiert (ca. 0,2 s für 3 Megapixel). Import erkennt das Format am Inhalt: ASE (RGB, CMYK, Lab, Grau; Gruppenname als Palettenname), ACO (Version 1 und 2 mit Namen; RGB, HSB, CMYK, Lab, Grau), GIMP-GPL und das eigene Format (palette.json in ZIP, behält leere Felder). Export schreibt RGB. Offen: Kamera-Modi Visuell/Indiziert (Live-Vorschau), SwatchDrop, Paletten per Ziehen umsortieren, CMYK über Farbprofile.

## 2. Pipette (Eyedropper)
- Auslöser: Finger halten auf Leinwand oder □-Button (konfigurierbar)
- Lupe mit Ring: obere Hälfte neue Farbe, untere Hälfte vorherige
- Sampling: zusammengesetztes Bild (Standard) oder nur aktive Ebene (Option); Mittelwert 1×1 / 3×3 / 5×5 (Option)

> **Stand M1-CL-01:** Auslöser: Finger 500 ms ruhig halten (der begonnene Strich wird verworfen), Modify tippen (nächste Berührung) oder Modify halten (jede Berührung währenddessen). Lupe über dem Finger: oben die Farbe darunter, unten die aktuelle; Loslassen übernimmt, leere Stellen und Punkte neben der Leinwand ändern nichts. Ein zweiter Finger schaltet zwischen Gesamtbild (Standard, mit Hintergrund) und aktiver Ebene; der Modus bleibt für die Sitzung. Der Kern beantwortet Anfragen asynchron nach dem nächsten Frame (`Engine::requestColorSample`/`takeColorSample`), Mittelwert über n × n Leinwandpixel (Standard 1 × 1). Einstellbare Haltezeit, Mittelwert 3 × 3/5 × 5 als Option, Halten mit dem Stift und der Farbnamen-Banner folgen mit den Einstellungen.

## 3. ColorDrop (Füllen)
- Farbkreis oben rechts **auf Leinwand ziehen** und loslassen → Flood-Fill auf aktiver Ebene
- **Ohne Loslassen** horizontal ziehen → **ColorDrop-Schwellwert** (0–100 %) live anpassen, Anzeige oben
- Beim Loslassen auf eine geschlossene Linie füllt die Fläche, sonst die ganze Ebene
- Nach dem Füllen: Banner „Füllung fortsetzen" → weitere Taps füllen mit selben Einstellungen
- **Referenz-Ebene:** Füllgrenzen werden aus der als Referenz markierten Ebene gelesen, Füllung auf aktive Ebene
- Optionen: Antialiasing an Rändern (Kante um 1 px erweitern, um Halos zu vermeiden)
- Ziehen auf Auswahl → Auswahl füllen; Ziehen auf Ebene mit Alpha-Lock → nur opake Pixel umfärben
- Sekundärfarbe ziehbar (kleiner Kreis)

### Algorithmus
- Scanline Flood Fill auf CPU (Multithread nach Tiles) oder GPU Jump-Flood für große Flächen
- Toleranz: Euklidische Distanz in RGBA (gamma) gegen Startpixel, skaliert mit Schwellwert
- Akzeptanz: 4K-Fläche füllen < 150 ms auf Referenzgerät

> **Stand M1-CL-02:** Farbknopf auf die Leinwand ziehen: ein Farbtropfen folgt dem Finger, Loslassen füllt dort die aktive Ebene. Bleibt der Finger 400 ms ruhig, erscheint eine Vorschau und oben der Schwellwert; seitliches Ziehen ändert ihn (600 px für die ganze Spanne), die Vorschau rechnet live nach, Loslassen übernimmt. Der Schwellwert bleibt gemerkt (Start 25 %), 100 % wirkt als 97,6 %. Danach „Füllung fortsetzen" (4 s): angetippt füllt jeder Tipp auf die Leinwand mit derselben Farbe und demselben Schwellwert, bis ein Knopf der Leisten oder „Beenden" getippt wird. Algorithmus: Scanline-Füllung (4er-Nachbarschaft) auf der CPU, Abstand euklidisch in RGBA (premultiplied) zum Startpixel, normiert auf 0..1; ein 1 px breiter Saum außen herum wird hinter das Vorhandene gefüllt, so bleiben an weichen Linien keine hellen Ränder. Eine nicht geschlossene Fläche füllt die ganze Ebene. Der Kern liest die Ebene einmal zurück und rechnet jede Vorschau von diesem Stand aus (Vorschauen beim Ziehen werden zusammengefasst); Übernehmen legt die vorigen Tiles als Rückgängig-Schritt „Füllen" ab, Verwerfen stellt sie wieder her. Gesperrte und ausgeblendete Ebenen werden nicht gefüllt. Referenz-Ebene, Füllen einer Auswahl, Alpha-Lock, der Sekundärfarben-Tropfen und ColorDrop mit Hover folgen mit ihren Paketen.

> **Stand M2-CL-04:** SwatchDrop, Umfärben, Farb-Begleiter und die Pipetten-Umschaltung sind umgesetzt.
> - **SwatchDrop:** Ein Palettenfeld (Standardpalette unter den Farbansichten, Tab Paletten, auch im Farb-Begleiter) überwiegend seitlich herausziehen; senkrechtes Ziehen rollt weiter die Liste, Tippen und Halten bleiben wie bisher. Danach wie ColorDrop: Loslassen füllt, Ruhen zeigt die Vorschau mit eigenem Schwellwert, „Füllung fortsetzen" füllt mit der Farbe des Felds. Die aktuelle Farbe bleibt, die Feldfarbe kommt in den Verlauf. Das Panel wird während des Zugs ausgeblendet und danach geschlossen.
> - **Schwellwerte:** ColorDrop, SwatchDrop und die Flut beim Umfärben werden app-weit in den Einstellungen gemerkt (Start je 25 %).
> - **Stand M4-CL-01:** Füllgrenze wählbar (aktive Ebene, Referenz-Ebene, alles Sichtbare), Lückenschluss 0–32 px, Füllen gespiegelter Stellen und Rechnen im Hintergrund: Spec 13 §4.1.
> - **Umfärben:** QuickMenu-Aktion „Umfärben". Ein Fadenkreuz in der aktuellen Farbe steht in der Mitte; ein Finger irgendwo auf der Leinwand schiebt es relativ. Die Farbe darunter wird in der aktiven Ebene als Vorschau umgefärbt: zusammenhängende Pixel mit Deckung, deren Farbe ohne Deckung höchstens um die Flut abweicht, so gehören weiche Kanten dazu. Gefärbt wird in die aktuelle Farbe, die Deckung jedes Pixels bleibt, leere Pixel bleiben leer; eine Auswahl begrenzt. Die Leiste unten hat den Flut-Slider und „Fertig". Farbe (auch über das Farbpanel) und Flut lassen sich jederzeit ändern, die Vorschau folgt. Antippen übernimmt als Schritt „Umfärben" und beginnt einen neuen Durchgang; „Fertig", ein Werkzeug, ColorDrop, Galerie oder Verlassen der App übernehmen ebenfalls. Rückgängig verwirft eine stehende Vorschau. Im Kern ist das die ColorDrop-Vorschau mit Umfärben-Kennung.
> - **Farb-Begleiter:** Das Farbpanel hat oben einen grauen Griff; um mindestens 64 dp weggezogen wird es zum Begleiter (320 dp breit, alle Tabs) an der Stelle, wo es losgelassen wurde. Er bleibt beim Malen offen, die Titelleiste ziehen verschiebt ihn, „×" schließt.
> - **Pipette:** Der zweite Finger schaltet weiter zwischen Gesamtbild und aktiver Ebene (seit M1-CL-01). Der Modus gilt für die geöffnete Leinwand; Galerie und neues Öffnen beginnen wieder mit dem Gesamtbild, seit M4-LY-01 wahlweise mit der aktiven Ebene (Spec 13 §5.1).
> - **Noch offen:** Lage des Begleiters über das Schließen der Leinwand hinaus merken, Lupe am Fadenkreuz beim Umfärben, Felder per Ziehen umsortieren.

## 4. Farbmanagement
- Leinwandfarbprofil bei Erstellung (Spec 01)
- Anzeige: Konvertierung Leinwand-Profil → Display-Profil (Android `ColorSpace`, Wide-Color-Gamut-Modus `ActivityInfo.COLOR_MODE_WIDE_COLOR_GAMUT` bei P3-Leinwand)
- Farbwerte im UI immer im Leinwandprofil
- „Farbprofil ändern" nachträglich via Aktionen > Leinwand > Leinwandinformationen (mit Konvertierung)

> **Stand M3-RD-03:** Profile beim Erstellen (Eigene Leinwand): sRGB, „Generisches CMYK (gestrichen)" und „CMYK ungestrichen", dazu 8 oder 16 Bit; beides steht im Manifest (`colorProfile`, `bitDepth`, ältere Dateien sRGB/8 Bit). CMYK-Leinwände malen in RGB, die Druckvorschau (Soft-Proof, Aktionen › Leinwand, Standard an, gilt für die Sitzung) rechnet beim Zusammensetzen im Shader jede Farbe über ein eigenes Druckmodell um: Separation im Yule-Nielsen-Raum (Faktor 1,8 gestrichen, 2,4 ungestrichen), Schwarz aus dem Grauanteil, so dass Grau tonwertrichtig bleibt, Rest je Kanal als C, M, Y, Gesamtfarbauftrag höchstens 300 % bzw. 260 %; Druck über eine Neugebauer-Mischung der acht Volltöne mit Schwarz als Filter. Dieselben Formeln stehen in C++ (`color_proof.h`), GLSL (`quad.glsl`) und Kotlin (`CmykModel`, für den Export); Tests prüfen Shader gegen Modell (± 2/255) und bekannte Werte auf beiden Seiten. Aktionen › Leinwand zeigt Profil und Farbtiefe. **Grenzen:** kein ICC-Profil, kein FOGRA39 – das Modell ist eine Näherung für typische Offsetfarben; Display P3 und Adobe RGB, die Anzeige im Display-Farbraum und „Farbprofil ändern" sind offen.

## 5. Akzeptanzkriterien
- [ ] Alle 5 Tabs vollständig, Werte synchron
- [ ] Palette aus Foto erzeugt in < 1 s
- [ ] ColorDrop mit Schwellwert-Live-Vorschau ≥ 30 fps
- [ ] `.ase`-Import/Export Roundtrip

## Ergänzungen aus dem Handbuch (siehe referenz/R03 §1)
- [ ] Primär-/Sekundärfarbe als zwei Rechtecke oben rechts; geteiltes Fadenkreuz (Vergleich mit letzter Farbe)
- [x] **Farb-Begleiter** (schwebendes, verkleinertes Panel)
- [ ] Verlauf 10 Farben pro Kunstwerk, Leeren-Option
- [x] ColorDrop-Schwellwert merken; **100 % wird als 97,6 % gespeichert**
- [x] **SwatchDrop** (Palettenfeld auf Leinwand ziehen, eigener Schwellwert)
- [x] **Umfärben (Recolor)** mit Fadenkreuz und Flut-Slider
- [ ] ColorDrop mit Hover + Stift-Seitentaste
- [x] Pipette: zweiter Finger schaltet aktive Ebene ↔ Gesamtbild; Rücksetzen auf Gesamtbild beim Verlassen der Leinwand
- [ ] Harmonie: Helligkeitsslider unter dem Rad; Standard Komplementär
- [ ] Werte: H mit einer Nachkommastelle; Hex halten = kopieren/einfügen
- [ ] Paletten: Karten mit automatischen Farbnamen; Menü „…" (Aktiv, Duplizieren, Teilen, Löschen); Kamera-Modi **Visuell / Indiziert**
- [ ] Profilwechsel nur innerhalb RGB bzw. CMYK; Warnhinweis zum Zeitraffer
