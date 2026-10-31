# R03 – Referenz: Farbe, Auswahl, Transformieren, Anpassungen

> Detaillierte Beschreibung des Referenzprodukts (Procreate 5.4) in eigenen Worten, nach dem offiziellen Handbuch (abgerufen 2026-10-31). Umsetzung siehe `specs/05`, `specs/06`, `specs/07`.

---

## 1. Farbe

### 1.1 Farbpanel
- Fünf Tabs: **Disc** (Standard), **Klassisch**, **Harmonie**, **Werte**, **Paletten**. Zuletzt genutzter Tab wird gemerkt.
- Aktive Farbe = Kreis oben rechts; Tippen öffnet Panel; **Halten = Wechsel aktuelle ↔ vorherige Farbe**; außerhalb tippen schließt.
- Oben rechts im Panel zwei Rechtecke: **Primärfarbe (links), Sekundärfarbe (rechts)**; Sekundärfarbe wird von der Farbdynamik genutzt.
- **Fadenkreuz (Reticle)** ist teilweise zweigeteilt: rechts die Farbe unter dem Fadenkreuz, links die letzte Verlaufsfarbe (zum Vergleich).
- **Verlauf:** letzte **10** Farben, pro Kunstwerk, beginnt leer, älteste fällt heraus. Auf kleinen Bildschirmen umschaltbar Verlauf ↔ Palette (Menü „…" mit „Leeren").
- Die **aktive Palette** steht unten in Disc/Klassisch/Harmonie/Werte.
- **Schwebendes Panel (Farb-Begleiter):** am grauen Griff wegziehen → verkleinerte Version frei auf der Leinwand; X schließt (zurück in die Leiste).

### 1.2 Disc
- Äußerer **Farbtonring**; innere **Sättigungsscheibe** (links → rechts = Sättigung, unten → oben = Helligkeit).
- **Pinch** vergrößert die innere Scheibe für Feinauswahl; beim Schließen zurück auf Standardzoom.
- **Doppeltipp** rastet auf nächsten Preset-Wert: Reinweiß, Reinschwarz, Mittelgrau, halbe Sättigung, volle Sättigung.

### 1.3 Klassisch
- Rechteckiges Feld (Sättigung × Helligkeit) + drei Slider H, S, B.

### 1.4 Harmonie
- Rad = Farbton + Sättigung (außen voll gesättigt), darunter **Helligkeitsslider** Schwarz → Weiß.
- Modus über Titel oben links, Standard **Komplementär**:

| Modus | Fadenkreuze | Anordnung |
|---|---|---|
| Komplementär | 2 | gegenüber |
| Geteilt komplementär | 3 | schmales Dreieck |
| Analog | 3 | benachbart |
| Triadisch | 3 | gleichseitiges Dreieck |
| Tetradisch | 4 | Quadrat |

- Sekundäre Fadenkreuze folgen automatisch; Tippen auf Fadenkreuz = Farbe wählen; einzeln in Palette ziehbar.

### 1.5 Werte
- **HSB:** H 0–360° (eine Nachkommastelle), S 0–100 %, B 0–100 %.
- **RGB:** je 0–255.
- **Hex:** 6 Zeichen; Halten = Kopieren/Einfügen.
- Felder und Slider synchron; Handschrift-Eingabe möglich.

### 1.6 Paletten
- Ansichten: **Kompakt** (Standard, **10 Felder pro Zeile**) / **Karten** (3 pro Zeile, mit automatischem, umbenennbarem Farbnamen wie „Blaugrün").
- Aktive Palette: blauer Kreis mit Häkchen. **Standardpalette** steht unten im Panel.
- **Feld-Aktionen:** leeres Feld antippen = aktuelle Farbe speichern; Halten → **Setzen** (ersetzen), **Aktuelle Farbe setzen**, **Löschen** (Feld wird leer); ziehen = umsortieren; Karten: Name antippen = umbenennen.
- **SwatchDrop:** Feld auf Leinwand ziehen = Füllen (wie ColorDrop, eigener Schwellwert durch Halten + Wischen).
- **Paletten-Aktionen:** `+` (neu, „Unbenannt", wird aktiv) · Menü „…": Als aktiv setzen, Duplizieren (unten angefügt), Teilen, Löschen (endgültig) · Titel halten + ziehen = umsortieren.
- **Neu aus Kamera:** Palettenstreifen in Bildmitte, Auslöser, Modus **Visuell** (nur Bereich im Streifen, sanfter) / **Indiziert** (ganzer Bildausschnitt, kontrastreicher). Name „Farbpalette".
- **Neu aus Datei** (JPG/PNG) / **Neu aus Fotos** → „Palette aus Bild".
- **Import:** `.swatches` per Drag & Drop; `.ase`, `.aco` über „Neu aus Datei" (Name wird übernommen).
- **Export:** als `.swatches` per Drag & Drop (mehrere sammeln) oder Teilen.

### 1.7 Farbprofile
- Wahl bei Leinwanderstellung. **5 RGB-Profile** (Display P3 + 4 sRGB-Varianten) + mehrere **CMYK**-Profile nach gängigen Druckbedingungen; eigene importierbar.
- Ändern jederzeit unter Leinwandinformationen > Farbprofil, **aber nur innerhalb RGB bzw. innerhalb CMYK** (kein Wechsel RGB ↔ CMYK).
- Profilwechsel kann den Zeitraffer deutlich verändern → Empfehlung: nach Fertigstellung ändern.

### 1.8 ColorDrop
- Aktive Farbe auf die Leinwand ziehen, loslassen → Fläche bis zu Kontur/anderer Farbe füllen.
- **Schwellwert:** beim Ziehen halten, nicht loslassen → blauer Balken oben, links = weniger, rechts = mehr. Letzter Wert wird gemerkt. **100 % wird als 97,6 % gespeichert** (verhindert, dass die ganze Ebene überläuft).
- **Füllung fortsetzen:** Banner nach dem Füllen; weitere Taps füllen mit gleicher Farbe; Beenden durch Antippen eines Menüsymbols.
- **ColorDrop mit Hover:** über aktiver Farbe hovern + Doppeltipp → farbiger Punkt folgt dem Stift; Tippen füllt; erneut Doppeltipp beendet. → Android: Seitentaste beim Hovern über dem Farbkreis.
- Mit **Referenz-Ebene** kombinierbar.

### 1.9 Umfärben (Recolor)
- Nur über QuickMenu-Aktion. Fadenkreuz erscheint; über die zu ersetzende Farbe auf aktiver Ebene ziehen; aktive Farbe = Ersatzfarbe (jederzeit änderbar); **Flut-Slider** = wie weit in ähnliche Töne; Leinwand antippen = übernehmen und neuer Durchgang.

### 1.10 Pipette
- Leinwand halten → Lupe (oben neue, unten aktuelle Farbe), ziehen, loslassen.
- **Zweiter Finger tippen** während Pipette aktiv = Umschalten **aktive Ebene ↔ Gesamtbild**. Modus bleibt innerhalb der Sitzung, Rückkehr zur Galerie setzt auf Gesamtbild zurück.
- Funktioniert auch auf Masken, 3D- und Material-Ebenen.
- Alternativen: Modify halten + Leinwand tippen; Modify tippen → schwebende Pipette ziehen (einhändig).
- Optional Banner mit Farbnamen (Barrierefreiheit).

## 2. Auswahl

### 2.1 Grundlagen
- Auswahl-Symbol öffnet Leiste; erneutes Tippen = **Auswahl verwerfen**. **Symbol halten = letzte Auswahl neu laden** (Banner „Maske neu geladen", Auswahlmodus aktiv).
- Modi: **Automatisch**, **Freihand (Standard)**, **Rechteck**, **Ellipse**; während einer Auswahl beliebig wechselbar und kombinierbar.
- Zoom/Pan/Drehen funktionieren weiter.
- 2-Finger-Tipp = Undo, 3-Finger-Tipp = Redo während der Auswahl.
- **Bestätigen:** anderes Werkzeug antippen. Danach wirken Malen, Wischen, Radieren, ColorDrop, Transformieren nur im ausgewählten Bereich; Auswahl-Symbol und Werkzeug bleiben beide hervorgehoben.
- Darstellung: beim Zeichnen **laufende gestrichelte Linie**; nach Bestätigen **halbtransparente, sich bewegende Diagonalstreifen** außerhalb; Stärke über „Sichtbarkeit Auswahlmaske".

### 2.2 Modi
- **Automatisch:** Tippen wählt zusammenhängenden Bereich; weiteres Tippen fügt hinzu; Tippen + Halten + seitlich ziehen = **Auswahl-Schwellwert** (wie ColorDrop). **Ausgewählte Bereiche werden farbinvertiert angezeigt** (blau erscheint gelb).
- **Freihand:** frei zeichnen (Absetzen beendet nicht, weiterzeichnen möglich) und/oder tippen für Polygonpunkte (gestrichelte gerade Linien); schließen durch Tippen auf Startpunkt (grauer Kreis), auf Hinzufügen/Entfernen oder durch anderes Werkzeug.
- **Rechteck / Ellipse:** aufziehen; mehrere Formen per Hinzufügen kombinieren.

### 2.3 Optionen
| Option | Verhalten |
|---|---|
| Hinzufügen | weiteren Bereich hinzufügen; in Freihand zweites Tippen schließt offene Schleifen; in Automatisch ausgegraut (Tippen fügt ohnehin hinzu) |
| Entfernen | Bereich abziehen |
| Umkehren | Auswahl invertieren (erneut = zurück) |
| Kopieren & Einfügen | Inhalt auf neue Ebene **„Aus Auswahl"** |
| Weiche Kante | Slider ab 0 % (hart), Live-Vorschau |
| Speichern & Laden | `+` speichert als „Auswahl #" mit Miniatur; Tippen lädt |
| Farbfüllung | Farbeimer blau = jede neue Auswahl wird sofort mit aktueller Farbe gefüllt (Freihand: Knoten antippen schließt + füllt); **Farbwechsel vor dem Verlassen färbt bereits gefüllte Auswahlen um** |
| Löschen | Auswahl aufheben (2-Finger-Tipp macht rückgängig) |

- **Ebeneninhalt auswählen:** Ebenenoption „Auswählen" oder 2-Finger-Halten auf Ebene; berücksichtigt Teiltransparenz; bestätigt automatisch.

## 3. Transformieren

### 3.1 Grundlagen
- Aktivieren wählt Inhalt der aktuellen Ebene (bzw. Auswahl / ausgewählte Ebenen) und zeigt **gestrichelten Begrenzungsrahmen** exakt um den Inhalt.
- **Blaue Mittelknoten:** eine Achse; **blaue Eckknoten:** beide Achsen; beim Ziehen **Pixel-Maßanzeige**.
- **Gelber Knoten (unten):** dreht nur den **Rahmen** und passt ihn neu an den Inhalt an (Arbeiten unter beliebigem Winkel), mit Winkelanzeige.
- **Grüner Knoten (oben):** dreht den Inhalt um die Mitte, mit Winkelanzeige.
- **Zahleneingabe:** blauen Knoten antippen → Breite/Höhe in px (ganze Zahlen), Kettensymbol = Verhältnis koppeln; grünen Knoten antippen → Winkel (positiv = links, Dezimalstellen erlaubt).
- Standardmodus **Freiform**.

### 3.2 Gesten
| Geste | Wirkung |
|---|---|
| 1 Finger ziehen (innen oder außen) | verschieben |
| Pinch **innerhalb** des Rahmens | gleichmäßig skalieren aus der Mitte |
| Pinch **außerhalb** | Leinwand zoomen/drehen |
| Transformieren-Symbol **halten** | vertauscht innen/außen |
| Tippen außerhalb | **Nudge** in diese Richtung (Freiform, Gleichmäßig, Verzerren); Schritt wird beim Hineinzoomen kleiner |
| Transformieren-Symbol tippen | bestätigen und beenden |

### 3.3 Modi
- **Freiform:** Knoten ziehen, **gegenüberliegender Knoten bleibt Anker**; Pinch = temporär gleichmäßig.
- **Gleichmäßig:** Seitenverhältnis fest; Anker = gegenüberliegender Knoten bzw. Mitte bei Pinch.
- **Verzerren:** Ecke ziehen = Perspektive; **Seitenknoten ziehen = Scheren**; mit Magnetik auf eine Achse beschränkt. Aus Freiform heraus: Eckknoten halten → temporär Verzerren (Banner), Loslassen = zurück.
- **Verkrümmen (Warp):** durchgezogener Rahmen, **Netz** über dem Inhalt; Ecken, Seiten oder Innenflächen ziehen; Ecke Richtung Mitte = **Umklappen** über sich selbst. Knoten antippen → **Vorne / Mitte / Hinten** (welcher Teil beim Überlappen oben liegt); Verschieben ohne Menü = vorne. **Erweitertes Netz:** Knoten an jedem Schnittpunkt einzeln.

### 3.4 Werkzeugleiste
- **Einrasten** (ganz links): Schalter; **blaue Hilfslinien** = an anderem Inhalt, **gelbe** = an Leinwandachsen/-mitten; Basis ist der Begrenzungsrahmen.
  - **Abstand:** 1 px (fast exakt) … 50 px (rastet früh)
  - **Geschwindigkeit:** Keine (gleitet frei) … Max (Hilfslinien außer bei sehr schneller Bewegung)
  - **Magnetik** (unabhängig von Einrasten): Bewegung/Skalierung auf eine Achse; Achse durch Ziehrichtung, rastet in **15°-Schritten**; zweiter Finger auf der Leinwand fixiert die Achse.
- **Horizontal spiegeln / Vertikal spiegeln / 45° drehen** (im Uhrzeigersinn)
- **An Bildschirm anpassen:** mit Magnetik = Leinwand maximal füllen (Überstand wird beim Bestätigen beschnitten); ohne = komplett einpassen (evtl. Ränder); Seitenverhältnis bleibt.
- **Interpolation:** Nächster Nachbar / Bilinear / Bikubisch (Beschriftung zeigt Modus). **Widerspruch im Handbuch:** Grundlagen-Seite nennt „Nächster Nachbar" als Standard, Interpolations-Seite „Bilinear". → Wir nehmen **Bilinear**. Wiederholtes Transformieren macht Kanten unscharf.
- **Zurücksetzen.**
- Undo: Transformschritte werden nach Verlassen zu **einem** Undo zusammengefasst (außer „Vereinfachtes Rückgängig" aus).
- Kein verschiebbarer Drehpunkt im Original dokumentiert.

## 4. Anpassungen

### 4.1 Oberfläche
- Zauberstab; oben **4 Farbanpassungen**, unten **11 Filter**.
- Wirkt auf die **primäre Ebene**; nicht bei Mehrfachauswahl; nicht in 3D (Gauß, Bewegung, Perspektive, Verflüssigen, Klonen).
- Stärke per Wischen über die Leinwand; **blauer Balken oben „Zum Anpassen ziehen"** mit Prozent, Start 0 %.
- **Ebene / Stift:** kleines Dreieck neben dem Prozentwert → Buttons. Stift-Modus: Glitzer-Symbol am Pinsel; Pinsel frei wählbar; **Wischen und Radieren wirken auf den aufgemalten Filterbereich** (ebenfalls mit Glitzer). Wechsel jederzeit (erst Ebene, dann ausbessern). Verflüssigen/Klonen nur Ebene.
- **Leinwand antippen → Aktionen:** Vorschau (an/aus) · Anwenden (bleibt im Werkzeug) · Zurücksetzen · Rückgängig · Abbrechen (alles verwerfen, beenden). Zauberstab erneut = anwenden und beenden.

### 4.2 Farbanpassungen
- **Farbton, Sättigung, Helligkeit:** drei Slider.
- **Farbbalance:** Cyan↔Rot, Magenta↔Grün, Gelb↔Blau; Bereich **Tiefen / Mitteltöne (Standard) / Lichter**.
- **Kurven:** Histogramm im Hintergrund (Kanalüberlagerung farbig); Knoten hoch = heller, runter = dunkler; **bis 11 Knoten**; Knoten antippen → Löschen; Kanal **Gamma (Standard, alle) / Rot / Grün / Blau**.
- **Verlaufsumsetzung:** Bibliothek mit **8 Presets** (eigene Namen bei uns); Tippen = anwenden, **Wischen über Leinwand blättert Presets**; Halten = Löschen/Duplizieren; ziehen = umsortieren; `+` halten → **Standards wiederherstellen**. Editor: mind. 2, **max. 12 Farbpunkte**; links = Tiefen, rechts = Lichter; Punkt tippen = Farbe; leere Stelle = neuer Punkt; Punkt halten = löschen; Titel = Name; Fertig.

### 4.3 Filter
| Filter | Steuerung |
|---|---|
| Gaußscher Weichzeichner | rechts/links wischen |
| Bewegungsunschärfe | Wischrichtung = Unschärferichtung, Länge = Stärke |
| Perspektivische Unschärfe | Scheibe = Zentrum (jederzeit verschiebbar); außerhalb wischen = Stärke; **Positionell** (alle Richtungen) / **Richtungsabhängig** (größere Scheibe mit Pfeil, Pfeil drehen) |
| Rauschen | Stärke per Wischen; Stil **Wolken / Wogen / Kämme**; Slider Skalierung, Oktaven, Turbulenz; **Einzeln** (monochrom) / **Mehrfach** (farbig); **Additiv** an = transparent, aus = deckend |
| Schärfen | rechts/links wischen |
| Bloom | Stärke (niedrig = nur hellste Bereiche leuchten); **Übergang** (0 % = alle Töne, höher = weniger in Tiefen/Mitten); **Größe** (Ausdehnung/Weichheit); **Brennen** (Intensität) |
| Glitch | Stärke per Wischen; Typen: **Artefakt** (Menge, Blockgröße, Zoom), **Welle** (Amplitude, Frequenz, Zoom – wirkt nur wenn Amplitude und Frequenz > 0), **Signal** (Menge, Blockgröße, Zoom), **Divergieren** (Rot-, Grün-, Blauverschiebung mit Richtungen; Zoom) |
| Halbton | Größe per Wischen; **Vollfarbe** (Farben bleiben im Hintergrund), **Siebdruck** (Weiß scheint durch), **Zeitung** (Graustufen) |
| Chromatische Aberration | **Perspektivisch:** Stärke, verschiebbarer Fokuspunkt (auch außerhalb der Leinwand), Übergang (Kantenhärte), Abfall (unberührte Zone um Fokus) · **Verschieben:** Ziehen = Distanz + Richtung, Unschärfe, Transparenz |
| Verflüssigen | siehe 4.4 |
| Klonen | siehe 4.5 |

### 4.4 Verflüssigen
- Wird wie ein Pinsel aufgemalt.
- Modi (Button ganz links, Standard **Schieben**): Schieben · Wirbel links · Wirbel rechts · Zusammenziehen · Ausdehnen · Kristalle · Kante · **Rekonstruieren** (malt Original zurück).
- Slider: **Größe**, **Druck** (Maximalstärke bei vollem Druck; Finger = immer voller Wert), **Verzerrung** (Unregelmäßigkeit), **Schwung** (Effekt läuft nach dem Absetzen weiter).
- **Anpassen** (Button, erscheint nach Änderungen): Slider „Menge" nimmt die gesamte Wirkung stufenlos zurück.
- **Zurücksetzen** (alles verwerfen, bleibt im Werkzeug). Zauberstab = anwenden.
- Barrel Roll steuert Wirbelmenge (optional).

### 4.5 Klonen
- Scheibe = Quelle, auf Bereich ziehen; anderswo malen kopiert den Inhalt unter der Scheibe; Quelle folgt dem Pinsel (versetzt).
- Beliebiger Pinsel; **Größe-Slider** der Seitenleiste = Pinselgröße, **Deckkraft-Slider** = Stärke.
- **Scheibe halten = fixieren** (pulsiert, Banner „Klonen fixiert"); erneut halten = lösen.
