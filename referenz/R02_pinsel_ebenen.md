# R02 – Referenz: Pinsel, Malwerkzeuge, Pinselstudio, Ebenen

> Detaillierte Beschreibung des Referenzprodukts (Procreate 5.4) in eigenen Worten, nach dem offiziellen Handbuch (abgerufen 2026-10-31). Umsetzung siehe `specs/03_pinsel_engine.md` und `specs/04_ebenen.md`.

---

## 1. Malen, Wischen, Radieren

- Tippen auf Werkzeug = wählen; erneut tippen = Pinselbibliothek. Jeder Pinsel ist mit allen drei Werkzeugen nutzbar. Eingabe per Finger oder Stift.
- **Malen:** reagiert auf Druck, Neigung, Azimut, (Barrel Roll), teils Geschwindigkeit.
- **Wischen:** Deckkraft-Slider = **Wischstärke**. Hoch = wie nasse Farbe, mischt schnell, kann Schlieren und Transparenz mitziehen; niedrig = weiche Verläufe.
- **Radieren:** Deckkraft-Slider = wie viel entfernt wird (niedrig = nur aufhellen/ausdünnen).
- **Werkzeug wechseln mit gleichem Pinsel:** nicht aktives Wischen/Radieren-Symbol **halten** → wechselt und übernimmt aktuellen Pinsel + Einstellungen.
- **Größen-/Deckkraft-Gedächtnis:** pro Pinsel **bis zu 4 Größen- und 4 Deckkraft-Marken**; Slider-Vorschau öffnen → `+` setzt Marke (Strich auf dem Slider); Marke antippen oder nahe heranziehen = einrasten; Marke antippen → `−` entfernt. Pro Werkzeug (Malen/Wischen/Radieren) getrennt gespeichert.

## 2. Pinselbibliotheken

### 2.1 Hierarchie
**Bibliothek → Set → Pinsel.** Bibliotheken sind Ordner im Dateisystem; Änderungen im Dateimanager werden zurück synchronisiert.

| Bibliothek | Sets (je 18) |
|---|---|
| Hauptbibliothek (neu) | Bleistifte, Stifte, Tuschen, Marker, Pastelle, Öl, Farben, Gouache, Aquarell, Kohle, Basis, Lettering, Comics, Design, Grunge, Street Art, Digital, Kreativ |
| Klassische Bibliothek | Skizzieren, Zeichnen, Tusche, Malen, Künstlerisch, Kalligrafie, Airbrush, Texturen, Abstrakt, Kohle, Elemente, Sprühfarben, Materialien, Vintage, Leuchten, Industrie, Organisch, Wasser |

→ Für uns: zwei eigene Bibliotheken mit eigenen Pinseln und eigenen Namen, gleiche Struktur.

### 2.2 Bedienung
- Links Sets, rechts Pinsel (Name + Strichvorschau); aktives Set mit blauem Symbol.
- Bibliothek wechseln: in Pinselansicht zusammen-pinchen oder Titel → „Zurück zu Bibliotheken".
- Die gewählte Bibliothek ist auch Quelle für den Stift-Modus der Anpassungen.
- **Zuletzt verwendet:** oberstes Set, **max. 8** Pinsel automatisch; Wischen links → **Finden** (springt zum Herkunftsset), **Anheften** (Pin-Symbol, bleibt oben), **Lösen**, **Entfernen** (nur aus „Zuletzt").
- **Menü oben rechts:** Neuer Pinsel (öffnet Pinselstudio), Neues Set (Name eingeben), Import aus Dateien, Neue Bibliothek, Bibliothek importieren.
- **Import:** `.brush` (einzeln → Set „Importiert"), `.brushset`, `.brushlibrary`, `.abr` (Photoshop). Auch per Datei-Öffnen-mit und Drag & Drop (mehrere einsammeln).
- **Umbenennen:** Pinsel halten → Umbenennen (nicht mehr im Pinselstudio); Set doppelt tippen/halten → Umbenennen; Bibliothek über Halten-Menü. Unzulässig: bestimmte Sonderzeichen, Punkt am Anfang.
- **Duplizieren:** Pinsel (Wischen links oder Halten), Set (Kopie darunter), Bibliothek. Duplikate bekommen eine Nummer angehängt.
- **Teilen:** Pinsel → `.brush`, Set → `.brushset`, Bibliothek → Halten-Menü oder in Dateimanager ziehen; Drag & Drop in andere Apps (mehrere sammeln).
- **Umsortieren/Verschieben:** halten + ziehen; mit zweitem Finger weitere sammeln (Zähler). **Auf Set-Titel fallen lassen = kopieren**, in den Pinselbereich eines Sets = verschieben. Zwischen Bibliotheken: halten, pinchen/zurück, Ziel wählen. Verschieben bewegt die echte Datei.
- **Löschen:** Pinsel (Wischen, bestätigen), Set, Bibliothek (endgültig).
- **Zurücksetzen** nur im Pinselstudio (Über diesen Pinsel).
- **Set-Symbol:** Halten → Symbol anpassen; ohne Symbol wird das erste Emoji im Set-Namen als Symbol verwendet.
- **Suche:** In der Bibliothek nach unten ziehen → Suche; Ergebnisse gruppiert: aktuelle Bibliothek, andere Bibliotheken, passende Sets. Tippen = aktivieren; halten = in aktuelle Bibliothek kopieren / zum Set / teilen.
- Speicherort lokal oder Cloud.

## 3. Pinselstudio (Oberfläche)

- Drei Bereiche: **Attribute** (links), **Einstellungen** (Mitte), **Zeichenfläche** (rechts).
- **Jeder Slider hat einen Zahlenwert;** antippen → **Erweiterte Pinseleinstellungen:**
  - Ziffernblock (immer)
  - **Druck:** 4×4-Graph, Standard aus; an = blaue Diagonale aus 2 Punkten, **bis zu 4 Zusatzpunkte**
  - **Neigung:** Schalter (Standard aus), Winkel Standard **9°**, 0–90° per blauem Punkt
  - **Barrel Roll:** „Relativ zum Strich" (Standard an); aus = Startdrehung frei wählbar (Vorschau per Hover); manche Werte mit zweitem Barrel-Roll-Schalter
  - → Das heißt: **Druck/Neigung/Drehung lassen sich an viele einzelne Parameter koppeln**, nicht nur an die festen Stift-Parameter. Unsere Engine braucht deshalb ein generisches **Modulationssystem** (Parameter = Basiswert + optionale Kurven für Druck, Neigung, Drehung). Siehe Spec 03 §3.0.
- **Zeichenfläche:** live testen; leeren per 3-Finger-Schrubben oder Button.
- **Zeichenflächen-Einstellungen** (Symbol oben links): Zeichenfläche leeren · **Alle Pinseleinstellungen zurücksetzen** (nur aktueller Pinsel) · Vorschaugröße · Vorschaufarbe (8 Farbkreise).
- **Fertig** speichert, **Abbrechen** verwirft.

## 4. Pinselstudio – Parameter mit Bedeutung

### 4.1 Strichpfad
| Parameter | Bedeutung |
|---|---|
| Abstand | niedrig = Dabs verschmelzen zu einem Strich; hoch = einzelne Formen sichtbar |
| Abstand-Jitter | zufällige Abstände (an Druck koppelbar) |
| Jitter lateral | Versatz quer zur Strichrichtung |
| Jitter linear | Versatz entlang der Richtung, auch über Anfang/Ende hinaus |
| Abfall | Strich blendet über die Länge aus; hoch = verschwindet schneller |

### 4.2 Stabilisierung
| Parameter | Bedeutung |
|---|---|
| StreamLine Menge | glättet gleichmäßig; niedrig = natürlicher |
| StreamLine Druck | hoch = Druck baut sich weicher/langsamer auf |
| Stabilisierung Menge | mittelt den Pfad, stärker bei hoher Geschwindigkeit |
| Bewegungsfilterung Menge | entfernt Zitter-Spitzen, geschwindigkeitsunabhängig |
| Bewegungsfilterung Ausdruck | bringt Variation zurück, schwächer bei hoher Filterung |

### 4.3 Verjüngung
| Parameter | Bedeutung |
|---|---|
| Druck-Verjüngung (Doppelslider) | Länge der künstlichen Verjüngung an Anfang/Ende |
| Spitzengrößen verknüpfen | Anfang und Ende gemeinsam ändern |
| Größe | wie stark der Strich zur Spitze schmaler wird |
| Deckkraft | Transparenz an den Enden |
| Druck | druckabhängige Verjüngung, am Ende schneller dünn |
| Spitze | niedrig = feine Spitze, hoch = dicke Spitze |
| Spitzenanimation | Vorschau der Verjüngung ein/aus |
| Berührungs-Verjüngung | gleiche Werte für Finger (ohne Druck) |
| Klassische Verjüngung | altes Verjüngungsmodell |

### 4.4 Form
| Parameter | Bedeutung |
|---|---|
| Formquelle | Import Foto/Datei/Einfügen/Quellbibliothek (durchsuchbar); **2-Finger-Tipp im Editor = Graustufen invertieren** |
| Eingabestil | Nur Berührung (nutzt Rotation) / Azimut (Kalligrafie-Effekt) / Azimut + Barrel Roll (fällt auf Azimut zurück) |
| Rotation (Berührung) | Mitte = fest, rechts = folgt Strich, links = gegenläufig |
| Streuung | zufällige Drehung pro Dab |
| Anzahl | bis 16 Dabs pro Punkt |
| Anzahl-Jitter | zufällig 1 bis Anzahl |
| Randomisiert | zufällige Startdrehung je Strich |
| X / Y spiegeln | Form spiegeln |
| Rundheitsgraph | grüner Knoten = Grunddrehung, blaue Knoten = Stauchung |
| Druck-Rundheit | mehr Druck = stärker gestaucht |
| Neigungs-Rundheit | Stauchung nach Neigung |
| Rundheit-Jitter vertikal/horizontal | zufällige Stauchung je Achse; beide per Zahlenfeld an Druck koppelbar |
| Formfilterung | Keine (scharf, evtl. gezackt) / Klassisch / Verbessert |

### 4.5 Körnung
| Parameter | Bedeutung |
|---|---|
| Bewegend | Körnung wird mitgezogen → schlierig, pinselartig |
| Texturiert | Körnung fix hinter dem Strich → wie Schablone |
| Bewegung | niedrig = verschmiert, hoch = rollt wie Stempel |
| Skalierung | Größe der Körnung in der Form |
| Zoom | ganz rechts = feste Größe („Zugeschnitten"), ganz links = skaliert mit Pinselgröße („Größe folgen", nur Bewegend) |
| Drehung | −100 % gegenläufig, 0 % fix, „Strich folgen" (nur Bewegend) |
| Tiefe | Stärke der Textur |
| Tiefe Minimum | untere Kontrastgrenze (nur Bewegend, braucht Tiefe-Jitter) |
| Tiefe-Jitter | zufälliger Wechsel Textur ↔ Grundfarbe (nur Bewegend) |
| Versatz-Jitter | zufälliger Texturstart je Strich; für Muster ausschalten (nur Bewegend) |
| Füllmethode | wie Körnung mit Pinselfarbe gemischt wird |
| Helligkeit / Kontrast | Vorverarbeitung der Körnung |
| Körnungsfilterung | Keine / Klassisch / Verbessert |
| 3D: Körnung folgt Kamera | aus = Muster fix auf Modell (Ziegel); an = verschiebt sich mit Blickwinkel (Stoff) |

**Körnungs-Editor:** Import Foto/Datei/Quellbibliothek (> 100 Texturen, durchsuchbar)/Einfügen; **Automatisch wiederholen:** Skalierung, Drehen, Randüberlappung, Maskenhärte (Weichzeichnung der Kachelränder), Spiegel-Überlappung (Spiegeln an Rändern gegen Nähte), Pyramiden-Blending (für natürliche Texturen); 2-Finger-Tipp = invertieren; Abbrechen/Fertig.

### 4.6 Rendering
| Modus | Charakter |
|---|---|
| Leichte Lasur | **Standard**, leichteste, wie verdünnte Farbe |
| Gleichmäßige Lasur | ähnlich Photoshop |
| Intensive Lasur | etwas kräftiger |
| Schwere Lasur | kräftig, behält Deckkraft beim Mischen |
| Gleichmäßige Mischung | Photoshop-artig mit starker Nassmischung |
| Intensive Mischung | schwerste, für nasse, mischende Pinsel |

**Blending:** Fluss · Nasse Kanten (Ränder weich, „ausblutend") · Verbrannte Kanten (dunkler Rand bei Überlappung) · Verbrannte-Kanten-Modus · Füllmethode (ganzer Strich) · Luminanz-Mischung (Helligkeit statt Farbe mischen) · **Alpha-Schwelle** (Pixel werden voll deckend oder voll transparent; hoch = Pixel-Art) · Klassische Normal-Kombination (Dual Brush „Normal" wie vor 5.4).

### 4.7 Nassmischung
Verdünnung (mehr Wasser = transparenter) · Ladung (Farbmenge am Strichanfang, nimmt ab) · Angriff (wie stark Farbe haftet; **koppelbar an Azimut, Neigung, Barrel Roll**) · Zug (wie stark vorhandene Farbe mitgezogen wird) · Abstufung (Klumpigkeit/Kontrast der Textur) · Unschärfe (verwischt vorhandene Farbe) · Unschärfe-Jitter · Nässe-Jitter.

### 4.8 Farbdynamik
- **Stempel-Farbjitter** (pro Dab): Farbton (am besten mit höherem Abstand und hoher Sättigung), Sättigung, Helligkeit (Richtung heller), Dunkelheit (Richtung dunkler), Sekundärfarbe (zufälliger Wechsel primär/sekundär).
- **Strich-Farbjitter** (pro Strich): gleiche Werte; hoch = volles Spektrum bzw. bis Weiß/Schwarz; Sekundärfarbe = zufällige Mischung.
- **Farbdruck:** Farbton, Sättigung (weiß → voll), Helligkeit (weiß → schwarz), Sekundärfarbe.
- **Farbneigung:** Farbton, Sättigung, Helligkeit, Sekundärfarbe.
- **Farbe bei Drehung:** Farbton, Sättigung, Helligkeit, Sekundärfarbe.

### 4.9 Dynamik
Geschwindigkeit: Größe (negativ = langsam dünner, positiv = schnell dünner), Deckkraft (analog), Abstand (schneller = größer). Jitter: Größe, Deckkraft.

### 4.10 Stift
- **Druckgraph:** x = Druck, y = Wirkung; bis 4 Knoten, Knoten antippen = löschen, Zurücksetzen.
- Druck → Größe, Deckkraft, Fluss, Ausblutung.
- **Neigungsgraph** (Winkel, ab dem Neigung greift); Neigung → Deckkraft, Abstufung (weiche Schattierung wie Bleistift), Ausblutung, Größe, Größenkompression (Textur dehnt sich nicht).
- **Barrel Roll** → Größe, Deckkraft, Ausblutung, „Relativ zum Strich".
- **Cursor-Umriss:** Keiner / Kontrast / Aktive Farbe.
- **Hover:** Geschätzter Druck (Deaktiviert … Max), Hover-Füllung Keine / Form / Alles (Farbe + Textur).

### 4.11 Eigenschaften
Stempelvorschau verwenden · **An Bildschirm ausrichten** (an = Formausrichtung folgt Gerätedrehung; aus = fix zur Leinwand) · Vorschaugröße · Wisch-Zug · Max./Min. Größe · Max./Min. Deckkraft (Grenzen der Seitenleisten-Slider).

### 4.12 Materialien
Metallisch: Menge (0 = nicht metallisch, 100 = metallisch), Quelle (Import, Automatisch wiederholen, invertieren, > 100 Texturen), Skalierung. Rauheit: Menge (0 = glänzend, 100 = matt), Quelle, Skalierung.

### 4.13 Vorschau
Live-Demostrich · Stempelvorschau · Größe · Druck-Minimum (Maximum = gleichmäßiger Druck) · Druck-Skalierung · Nassmischung an/aus · Neigungswinkel (für Azimut/Barrel-Roll-Effekte).

### 4.14 Über diesen Pinsel
Titel (nur Anzeige, Umbenennen in Bibliothek) · Autorenbild · „Erstellt von" · Erstelldatum (automatisch) · Signatur (zeichnen, löschen) · **Neuer Zurücksetzpunkt** (genau **einer** pro Pinsel) · **Pinsel zurücksetzen** (auf Zurücksetzpunkt oder Originalzustand).

## 5. Dual Brush
- Beide Pinsel **im selben Set**; nur Einzelpinsel (kein Dual Brush als Teil).
- Ersten antippen = **Primär** (hellblau), zweiten wischen = **Sekundär** (dunkelblau), oben rechts **Kombinieren**. Neuer Pinsel heißt wie der Primärpinsel.
- Im Pinselstudio oben links Vorschau beider Teile; Teil antippen = auswählen (blauer Strich), Einstellungen gelten nur für diesen Teil.
- **Kombinationsmodus** (wie Ebenen-Füllmethode, Standard Normal): Vorschau antippen → Panel aufklappen → Liste; Zeichenfläche aktualisiert live.
- **Trennen:** Panel aufklappen, Sekundär antippen → **Trennen** → zwei Einzelpinsel.

## 6. Ebenen

### 6.1 Panel
- Öffnen über Ebenen-Symbol; `+` oben rechts (neue Ebene **direkt über der aktiven**).
- Zeile: Miniatur · Name (Standard „Ebene 1, 2, …") · Füllmethoden-Buchstabe · Sichtbarkeits-Häkchen.
- Aktive (primäre) Ebene blau. Aktive Ebene erneut antippen = Ebenenoptionen.
- **Solo-Sichtbarkeit:** Häkchen **halten** → nur diese Ebene sichtbar (Banner „Solo-Sichtbarkeit an"); erneut halten = aus. Vorher versteckte Ebenen bleiben versteckt. Beim Export zählt der Zustand **vor** Solo.
- **Hintergrundfarbe:** Standard weiß; antippen = Farbe wählen; Häkchen aus = transparent.
- **„Ebenen"-Titel antippen = Sammelaktionen:** Alle auswählen / abwählen · Gruppieren · Zusammenführen (von oben nach unten) · Teilen · Duplizieren (Kopie direkt über jedem Original) · Löschen.

### 6.2 Primär/Sekundär & Organisation
- Genau **eine primäre** Ebene (malen wirkt nur hier); beliebig viele **sekundäre** (Wischen rechts).
- Auswahl und Transformation wirken auf alle ausgewählten Ebenen; **Anpassungen nicht bei Mehrfachauswahl**; Ausschneiden/Kopieren nur auf der primären.
- Bei sekundären Ebenen erscheinen „Löschen" und „Gruppe" oben rechts im Panel.
- **Ebenenauswahl per Berührung** (Gestensteuerung): Ebenen unter Finger/Stift werden beim Bewegen hervorgehoben, Loslassen wählt; bei Überlappung Popup-Liste.
- **Gruppen:** aus Mehrfachauswahl (Titel-Chevron → Gruppe) oder **Nach unten kombinieren**; Pfeil rechts = auf-/zuklappen; Gruppe als primär/sekundär wählbar → Transformieren/Auswahl wirkt auf alle; Malen/Anpassungen nicht → beim Malen mit gewählter Gruppe erscheint die Ebenenauswahl. **Gruppierung aufheben** über Gruppennamen; verschachtelte Gruppen rutschen eine Ebene hoch. Eine Ebene direkt über einer Gruppe wird bei „Nach unten kombinieren" Teil der Gruppe.
- **Umsortieren:** halten + ziehen; sekundäre Ebenen wandern mit.
- **Ebenen zwischen Leinwänden:** Ebene(n) halten, mit anderem Finger Galerie antippen → in der Galerie fallen lassen = **je Ebene eine neue Leinwand** gleicher Größe; oder andere Leinwand antippen, Ebenenpanel öffnen, fallen lassen (wird **flaches Bild**, verliert Füllmethode/Maske).
- **Sperren** (Schloss-Symbol), **Duplizieren** (inkl. Masken, Füllmethoden), **Löschen** (nur per Undo rückgängig; nach Verlassen/Hintergrund der App endgültig) – alle per Wischen links.

### 6.3 Ebenenoptionen
| Option | Verhalten |
|---|---|
| Umbenennen | Tastatur, Enter oder Leinwand tippen schließt |
| Auswählen | Ebeneninhalt als Auswahl, Deckkraft → Auswahlstärke (Shortcut: 2-Finger-Halten) |
| Kopieren | in Zwischenablage |
| Ebene füllen | ganze Ebene mit aktueller Farbe; mit Alpha-Lock nur vorhandene Pixel |
| Leeren | Inhalt weg, Name/Füllmethode/Deckkraft bleiben |
| Alpha-Lock | nur vorhandene Pixel bemalbar; Miniatur mit Schachbrett; Shortcut 2-Finger-Wischen nach rechts |
| Maske | Ebenenmaske (siehe 6.5) |
| Clipping-Maske | nicht auf unterster Ebene |
| Zeichenassistent | Striche rasten an Hilfe ein / Symmetrie spiegelt |
| Umkehren | Komplementärfarben; erneut = zurück |
| Referenz | Quelle für ColorDrop auf anderen Ebenen; Label „Referenz" |
| Nach unten zusammenführen | Füllmethode wird eingebacken, **Alpha-Lock ignoriert**, Name der **unteren** Ebene; Pinch über mehrere = alles dazwischen |
| Nach unten kombinieren | Gruppe aus Ebene + darunterliegender |
| (Text) Rasterisieren, Text bearbeiten | siehe R05 |
| (Privat) | Label „Privat" |

### 6.4 Füllmethoden-Panel
- Buchstabe antippen → Panel mit **Modusname** und **Deckkraft-Slider**.
- Name antippen → scrollbare Liste, **Live-Vorschau beim Scrollen**; außerhalb tippen schließt.
- Deckkraft gilt für die ganze Ebene, **ignoriert Auswahl**.
- 2-Finger-Tipp auf Ebene → schmaler blauer Balken oben, auf Leinwand wischen = Deckkraft.

| Modus | Kurzbeschreibung |
|---|---|
| Normal | deckt ab |
| Multiplizieren | dunkler, satter – Schatten |
| Abdunkeln | dunklerer Kanal gewinnt |
| Schattieren | Nachfolger des alten Procreate-„Abdunkeln" |
| Farbig nachbelichten | mehr Kontrast, dunkler als Multiplizieren |
| Linear nachbelichten | dunkler als Multiplizieren, weniger gesättigt als Farbig nachbelichten |
| Dunklere Farbe | wie Abdunkeln, aber Vergleich der Gesamtfarbe |
| Aufhellen | hellerer Kanal gewinnt |
| Negativ multiplizieren | aufhellen – Lichter |
| Farbig abwedeln | heller als Screen, gesättigte Mitten |
| Hinzufügen | addiert Helligkeit, stärker als Screen |
| Hellere Farbe | wie Aufhellen, Gesamtfarbe |
| Ineinanderkopieren | Multiplizieren + Screen in den Mitten |
| Weiches Licht | sanfteres Overlay |
| Hartes Licht | Multiplizieren/Screen nach Helligkeit der Blend-Ebene |
| Strahlendes Licht | extremes Overlay (unter 50 % grau dunkler, darüber heller) |
| Lineares Licht | abwedeln/nachbelichten stark |
| Lichtpunkt | dunkelt und hellt gleichzeitig, Mitten fallen weg |
| Harte Mischung | Posterisierung auf Weiß, Schwarz und 6 Primärfarben |
| Differenz | Weiß invertiert, Schwarz neutral |
| Ausschluss | wie Differenz, Grautöne unverändert |
| Subtrahieren | subtrahiert Helligkeit |
| Dividieren | Gegenteil von Subtrahieren |
| Farbton | Farbton der Blend-Ebene |
| Sättigung | Sättigung der Blend-Ebene |
| Farbe | Farbton + Sättigung (Kolorieren von Graustufen) |
| Luminanz | Helligkeit der Blend-Ebene |

### 6.5 Masken
- **Alpha-Lock:** siehe oben; zum Erweitern der Form kurz ausschalten.
- **Ebenenmaske:** über der Ebene angehängt; schwarz/radieren = verbergen, weiß = zeigen, grau = teilweise. **Ist die Maske primär, ignoriert das Farbpanel den Farbton** (nur Graustufen). Maske oder Eltern primär → der andere Teil ist automatisch sekundär → transformieren gemeinsam (abwählen = getrennt). Maske sperrbar, transformierbar, kopierbar, löschbar; kein eigenes Duplizieren (Duplizieren der Ebene kopiert Maske mit).
- **Clipping-Maske:** auf die Ebene direkt darunter beschnitten; Ein-/Ausschalten per Option; Transformieren der Basis verschiebt den sichtbaren Ausschnitt; Anpassungen auf Clipping-Ebene möglich; eigenständige Ebene. Wird sie ganz nach unten verschoben, ist sie inaktiv; legt man eine Ebene darunter, wird sie wieder aktiv.

### 6.6 Ebenen teilen
- Ebene von Leinwand per Drag & Drop als Bild exportieren (mehrere sammeln).
- Aktionen > Teilen > Ebenen: nur sichtbare (Solo zählt nicht).
  - **PDF:** Gut/Besser/Beste; unterste Ebene = Seite 1.
  - **PNG-Dateien:** „Name-1", „Name-2", … ; unterste Ebene zuerst.
  - **Animiertes GIF:** unterste zuerst; Max. Auflösung / Web-tauglich; Schleife; FPS-Slider; **Dithering**, **Farbpalette pro Frame**, **Transparenter Hintergrund** (dann **Alpha-Schwelle**-Slider).
  - **Animiertes PNG:** wie GIF ohne Dithering/Palette; Transparenz optional.
  - **Animiertes MP4:** keine Transparenz; kleiner.
  - **Animiertes HEVC:** mit Transparenz.
