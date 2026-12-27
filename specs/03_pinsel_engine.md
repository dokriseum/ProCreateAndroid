# 03 – Pinsel-Engine & Pinselstudio

Herzstück der App. Ein Pinsel ist eine **Parametermenge + zwei Texturen (Shape, Grain)**. Malen, Wischen und Radieren nutzen dieselbe Engine mit unterschiedlichem Compositing.

## 1. Pinselbibliothek (UI)

- Popover mit zwei Spalten: links **Pinselsets** (Kategorien), rechts **Pinsel** des Sets mit Strich-Vorschau
- Zuletzt verwendet-Set oben (automatisch, **max. 8** Einträge; Wischen links: Finden, Anheften/Lösen, Entfernen)
- Standard-Sets (eigene Pinsel, ~150 bei 1.0): Skizzieren, Tinte, Zeichnen, Malen, Künstlerisch, Kalligrafie, Airbrush, Textur, Abstrakt, Kohle, Elemente, Sprühfarbe, Materialien, Retro, Leuchten, Industrie, Organisch, Wasser
- Aktionen: Pinsel antippen = wählen; erneut antippen = Pinselstudio; Wischen links = Teilen/Duplizieren/Zurücksetzen/Löschen; Drag zum Umsortieren / zwischen Sets verschieben
- Mehrfachauswahl (Wischen rechts auf mehreren) → **Kombinieren** (Dual Brush, max. 2)
- `+` oben: neuer Pinsel; Set-Liste: nach unten ziehen → `+` neues Set
- Importieren: eigenes Format `.atbrush` / `.atbrushset`; optional Interop-Import `.brush` / `.brushset` (Spec 09)

> **Stand M2-BR-10:** Hierarchie Bibliothek → Set → Pinsel (R02 §2.1). Die Startpinsel liegen in der Bibliothek „Atelier"; jedes Set gehört zu genau einer Bibliothek (`library` im Set, fehlt in alten Dateien = Hauptbibliothek), die Datei bleibt Version 2. Kopfzeile: Name der geöffneten Bibliothek, `Suchen`, `Importieren`. Der Name öffnet die Bibliotheksliste (Anzahl Sets, öffnen, „+ Neue Bibliothek" mit einem leeren Set, lange drücken: Umbenennen, Duplizieren mit allen Sets, Pinseln und Marken, Löschen mit Rückfrage; die letzte Bibliothek und eine mit allen Pinseln bleiben). Neue Sets und Importe landen in der geöffneten Bibliothek. Pinsel lange drücken: zusätzlich „Kopieren nach …" (Original bleibt, Name, Größe, Deckkraft und Marken kommen mit); Verschieben und Kopieren bieten die Sets aller Bibliotheken an. Set lange drücken: „Symbol" (Emoji oder kurzes Zeichen), ohne Symbol gilt das erste Emoji im Namen. **Suche:** eine der Listen über den Anfang nach unten ziehen oder `Suchen`; Treffer ohne Rücksicht auf Groß-/Kleinschreibung und Akzente, gruppiert nach geöffneter Bibliothek, anderen Bibliotheken und passenden Sets. Tippen wählt den Pinsel, Halten: In diese Bibliothek kopieren, Zum Set, Teilen; ein Set-Treffer öffnet das Set samt Bibliothek. Größen- und Deckkraft-Marken je Pinsel und Werkzeug gibt es seit M1-BR-06 (bis 4 + 4, einrasten, `+`/`−` in der Slider-Blase). Offen: zweite Startbibliothek mit eigenen Pinseln, Bibliotheken als Ordner (SAF) samt Abgleich, Teilen und Import ganzer Bibliotheken, Ziehen auf Set-Titel bzw. zwischen Bibliotheken, Zusammen-Pinchen zur Bibliotheksliste.

> **Stand M2-BR-09:** 150 Startpinsel in den 18 Sets dieser Liste (die ersten sechs heißen weiter Skizze, Tusche, Malen, Airbrush, Struktur, Kohle und Kreide; dazu Zeichnen, Künstlerisch, Kalligrafie, Abstrakt, Elemente, Sprühfarbe, Materialien, Retro, Leuchten, Industrie, Organisch, Wasser), mit 18 Formen und 12 Körnungen, alle errechnet. Viele nutzen Farbdynamik, Nassmischung und Dynamik aus M2-BR-08. Bibliotheken merken sich den Stand der Startpinsel (`starterLevel`); neuere Startpinsel kommen beim Laden ans Ende ihres Sets bzw. als neues Set, gelöschte bleiben gelöscht. Teilen (Pinsel und Set, lange drücken) und Importieren (Kopfzeile) siehe Spec 09 §4. Die Startpinsel-Namen bleiben deutsch.

> **Stand M1-BR-06:** Bibliothek als Popover unter der oberen Leiste: Tippen auf das aktive Werkzeug öffnet sie, links Sets („Zuletzt verwendet" obenauf, höchstens 8, angeheftete bleiben), rechts Pinsel mit Strichvorschau (S-Kurve mit an- und abschwellendem Druck, im Hintergrund mit eigenem GPU-Kontext gerechnet). Pinsel antippen wählt ihn für das aktive Werkzeug; jedes Werkzeug hat seinen eigenen Pinsel, Größe, Deckkraft und Marken gelten je Pinsel und Werkzeug. Halten auf Wischen/Radieren übernimmt den Malpinsel. Wischen links: Duplizieren (Kopie mit Nummer direkt darunter) und Löschen (mit Rückfrage); in „Zuletzt verwendet" Finden, Anheften/Lösen, Entfernen. Lange drücken: Umbenennen (Namensregeln), Duplizieren, Verschieben nach …, Löschen; Sets anlegen (oben, „+ Neues Set" statt Herunterziehen), umbenennen, löschen (samt Pinseln). Es bleibt immer ein Pinsel. 30 Startpinsel in sechs Sets (Skizze, Tusche, Malen, Airbrush, Struktur, Kohle und Kreide); ihre acht Formen und fünf Körnungen werden aus Rauschen und Geometrie errechnet. Die Bibliothek liegt als JSON im App-Speicher (`atelier-brush-library`, Version 1, Standardwerte weggelassen); eine unlesbare Datei bleibt als `.unlesbar` liegen. Startpinsel-Namen sind vorerst deutsch, auch in der englischen Oberfläche. Suche, Ziehen zum Umsortieren, Teilen und Import (`.atbrush`), zweite Bibliothek, Bibliotheken als Ordner (SAF), Set-Symbole, Zurücksetzen und Kombinieren folgen.

## 2. Strich-Pipeline (Laufzeit)

```
Stylus-Events (inkl. historische, vorhergesagte)
   → Eingabe-Normalisierung (Druckkurve, Neigung, Azimut, Zeitstempel)
   → Glättung (StreamLine → Stabilisierung → Bewegungsfilter)
   → Pfad-Interpolation (Catmull-Rom / Centripetal)
   → Resampling in Dab-Positionen gemäß Abstand
   → Pro Dab: Dynamik auswerten (Größe, Deckkraft, Fluss, Rotation, Farbe, Jitter)
   → Dab rendern in Strich-Puffer (GPU, Instanced Quads)
   → Strich-Puffer mit Ebene compositen (Rendering-Modus, Füllmethode)
   → Beim Absetzen: Commit in Tiles + Undo-Snapshot der betroffenen Tiles
```

- **Strich-Puffer** ist eine separate Float16-Textur in Leinwandgröße (bzw. nur Bounding-Tiles), damit „Glaze"-Modi die Deckkraft pro Strich begrenzen können.
- Vorhergesagte Segmente werden in einem Overlay gerendert und beim nächsten Event verworfen.
- **Determinismus:** Jitter nutzt seed-basierten PRNG (seed pro Strich gespeichert) → Zeitraffer und Wiederholung reproduzierbar.

## 3. Pinselstudio – Parameter (vollständig)

Pinselstudio = Vollbild-Editor mit drei Spalten: **Attribut-Kategorien** | **Einstellungen** | **Zeichenfläche (Testpad)** mit Größe/Deckkraft/Farbe.
Alle Slider 0–100 % sofern nicht anders angegeben. Graph-Parameter = editierbare Kurve.

> **Stand M2-BR-07:** Das Studio öffnet beim zweiten Tippen auf den gewählten Pinsel, über „Im Pinselstudio bearbeiten" (lange drücken) und nach „+ Neuer Pinsel" unter den Pinseln eines Sets (Standardwerte, Name mit Nummer bei Doppelung). Vollbild über der Leinwand: links alle Kategorien §3.1–3.13, in der Mitte ihre Einstellungen, rechts das Testpad (eigene Engine mit 1400 × 1000 px; Größe, Deckkraft und acht Vorschaufarben – die aktuelle und sieben feste – gelten nur dort; „Leeren" beginnt neu). Änderungen wirken sofort im Testpad; „Fertig" übernimmt sie in die Bibliothek, „Abbrechen" und Zurück verwerfen sie, „Änderungen verwerfen" kehrt zum Stand beim Öffnen zurück. Ein Tipp auf den Zahlenwert eines koppelbaren Parameters (Größe, Fluss, Rundheit, Körnungstiefe, Abstand-Jitter, Jitter lateral/linear, Streuung) öffnet die Erweiterten Pinseleinstellungen (§3.0): Druck mit Kurveneditor (4×4-Raster, Punkte ziehen, Tippen fügt bis 6 Punkte ein, Doppeltippen entfernt), Neigung mit Schwelle, Drehung um die Stiftachse; gekoppelte Werte tragen ✎. „Stift-Eigenschaften" fasst alle Kopplungen zusammen. Abstand-Slider nicht linear (Regler 100 % = 400 % des Durchmessers), Körnungsgröße logarithmisch 1/8–8. Nassmischung, Farbdynamik, Dynamik (M2-BR-08) und Materialien (3D) stehen als Kategorien da und sagen, dass sie noch fehlen; ebenso nennt jede Kategorie ihre noch fehlenden Einstellungen. Leeren per 3-Finger-Schrubben und Vorschau-Größe der Zeichenfläche folgen.

### 3.0 Modulationssystem (Grundlage aller Parameter)
Im Referenzprodukt öffnet ein Tipp auf den Zahlenwert eines Sliders „Erweiterte Pinseleinstellungen": Ziffernblock, optional **Druckkurve** (4×4-Graph, bis 4 Zusatzpunkte), **Neigung** (Schalter, Schwelle 0–90°, Standard 9°) und **Barrel Roll** („Relativ zum Strich"). Viele Parameter lassen sich so einzeln an Stifteingaben koppeln.
Umsetzung: Jeder numerische Pinselparameter ist ein `ModulatedParam { base: Float, pressure: Curve?, tilt: TiltMod?, barrelRoll: RollMod? }`. Das UI zeigt die Kopplungen nur für Parameter, die sie im Referenzprodukt anbieten (Liste im Pinsel-Schema `brush.schema.json`). Die Engine wertet alle Modulatoren pro Dab aus.

> **Stand M1-BR-07:** `Modulation` = Druck-Anteil mit Kurve (Diagonale oder 2–6 Punkte, stückweise linear), Neigung (−1..1 ab einer Schwelle, Standard 9°, linear bis flach) und Drehung um die Stiftachse (−1..1); der Faktor 1 − p·(1 − Kurve(Druck)) · (1 − t·q) · (1 − r·(1 − cos)/2) multipliziert den Basiswert, negative Anteile verstärken bis zum Doppelten. Gekoppelt sind pro Dab: Größe (Standard 85 % Druck, ersetzt `minDiameterRatio`), Fluss, Rundheit, Körnungstiefe, Abstand-Jitter, Jitter lateral/linear und Streuung (`PenDynamics`). Neigung (AXIS_TILT) und Drehung laufen durch Eingabe, Glättung und Kurve; Android meldet keine Drehung, sie bleibt 0 (Feld `barrelRoll` im Sample). Härte wirkt pro Strich und ist nicht koppelbar. Startpinsel: Bleistifte und Zeichenkohle werden geneigt breiter und heller, Airbrushes geben Farbe mit dem Druck (weicher Einsatz), Aquarell mit dem Druck. Pinseldatei Version 2; Version 1 wird beim Laden umgeschrieben, ältere Aufzeichnungen mit `minDiameterRatio` spielen unverändert ab. Druckkurven glatt statt linear, Geschwindigkeit (§3.9) und die Bedienung (Erweiterte Pinseleinstellungen) folgen.

### 3.1 Strichpfad (Stroke Path)
| Parameter | Bereich | Beschreibung |
|---|---|---|
| Abstand (Spacing) | 0–100 % (von Dab-Größe, nicht linear, max ≈ 400 %) | Abstand zwischen Dabs |
| Abstand-Jitter (Spacing Jitter) | 0–100 % | Zufällige Variation des Abstands pro Dab |
| Jitter lateral | 0–100 % | Zufallsversetzung senkrecht zum Pfad |
| Jitter linear | 0–100 % | Zufallsversetzung entlang des Pfads |
| Abfall (Fall off) | 0–100 % | Deckkraft-Abnahme über Strichlänge |

> **Stand M2-BR-07:** Abfall blendet die Deckkraft linear über die Strichlänge aus: nach (1 + 64 · (1 − Abfall)) Pinseldurchmessern ist der Strich unsichtbar, bei 100 % also nach einem Durchmesser; 0 % = aus. Läuft durch Engine, JNI und Aufzeichnung.

### 3.2 Stabilisierung
| Parameter | Beschreibung |
|---|---|
| StreamLine: Menge, Druck | Gleitender Nachzieh-Filter (Strich „hängt" am Stift); Druck-Glättung separat |
| Stabilisierung: Menge, Geschwindigkeitsabhängig an/aus | Gewichteter Mittelwert über Zeitfenster, stärker bei schnellen Strichen |
| Bewegungsfilterung: Menge, Ausdruck | Entfernt Zittern (Low-pass), „Ausdruck" erhält Absicht |

### 3.3 Verjüngung (Taper)
- **Druck-Verjüngung:** Anfang/Ende-Slider (Doppel-Slider), „Größe verknüpfen" an/aus, Größe, Deckkraft, Druck, Spitze, Spitzenanimation an/aus
- **Berührungs-Verjüngung** (Finger): gleiche Parameter separat
- „Klassische Verjüngung" an/aus (anderes Längenmodell)

> **Stand M1-BR-04:** Glättung in der Reihenfolge aus §2: StreamLine als Tiefpass auf Lage (Zeitkonstante bis 120 ms) und getrennt auf Druck, Stabilisierung als Mittel über ein Zeitfenster bis 250 ms, Bewegungsfilterung als Tiefpass bis 60 ms, von dem „Ausdruck" einen Teil zurückgibt (umso weniger, je stärker gefiltert wird). Danach zentripetale Catmull-Rom-Kurve in 2-px-Stücken; das jeweils letzte Kurvenstück steht erst mit dem nächsten Sample fest und erscheint bis dahin als Vorschau. Beim Absetzen holt der Strich bis zum Endpunkt auf. Verjüngung für Stift und Finger getrennt: Anfang, Ende (Länge 1 = 8 Pinseldurchmesser), Größe, Deckkraft, Spitze; Übergang als Viertelsinus. Die End-Verjüngung hält ihre Länge an Pfad bis zum Absetzen zurück (als Vorschau sichtbar, unverjüngt); kürzere Striche verjüngen sich über die ganze Länge, ein Tipp ohne Bewegung ergibt einen vollen Punkt. „Größe verknüpfen" ist reine Bedienung (M2-BR-07). Druck-Verjüngung, klassische Verjüngung und Spitzenanimation folgen. Vorschau-Dabs werden einzeln über das Bild gelegt; überlappend wirken sie dort etwas dichter als im Strich.

### 3.4 Form (Shape)
| Parameter | Beschreibung |
|---|---|
| Formquelle | Bild (Graustufen, weiß = Farbe); Quellen: Formbibliothek, Datei, Foto, Einfügen; „Umkehren" |
| Eingabestil | **Nur Berührung** (Rotation folgt Strich) / **Azimut** (folgt Stiftazimut) / **Azimut + Drehung um Stiftachse** (nur Stifte, die Barrel Roll melden, siehe §3.10) |
| Streuung (Scatter) | Zufallsrotation pro Dab 0–360° |
| Rotation (Berührung) | −100 % (folgt Strich invertiert) … 0 % (fest) … +100 % (folgt Strich) |
| Anzahl | 1–16 Dabs pro Position |
| Anzahl-Jitter | Zufällige Anzahl |
| Randomisiert | Zufällige Startrotation pro Strich |
| X spiegeln / Y spiegeln | Dab horizontal/vertikal spiegeln |
| Rundheit (Graph) | Rundheit in Abhängigkeit von Neigung; + Druck-Rundheit, Neigungs-Rundheit |
| Rundheit-Jitter vertikal / horizontal | Zufällige Stauchung pro Dab je Achse |
| Formfilterung | Keine / Klassisch / Verbessert (Mip-Filter-Qualität) |

> **Stand M1-BR-02:** Formbild (Graustufen, weiß = Farbe, Umkehren), Eingabestil Berührung und Azimut (Drehung um die Stiftachse folgt), Rotation −100…+100 %, Streuung, Anzahl 1–16 mit Anzahl-Jitter, zufällige Startdrehung, Spiegeln X/Y und eine feste Rundheit sind umgesetzt. Der Rundheits-Graph mit Druck/Neigung folgt mit dem Modulationssystem (M1-BR-07); Formfilterung nutzt vorerst immer Mipmaps. Vor der ersten Bewegung ist die Strichrichtung unbekannt: der erste Dab eines Strichs liegt ungedreht.

### 3.5 Körnung (Grain)
| Parameter | Beschreibung |
|---|---|
| Modus | **Bewegend** (Grain rollt mit dem Strich mit, pro Dab versetzt) / **Texturiert** (fixiert auf Leinwand, „Papier") |
| Quelle | Graustufenbild, kachelbar; Grain-Editor: Import Foto/Datei/Bibliothek/Einfügen; **Automatisch wiederholen** mit Grain-Skalierung, Drehen, Randüberlappung, Maskenhärte, Spiegel-Überlappung, Pyramiden-Blending (nahtlose Kachel erzeugen) |
| Bewegung (nur Bewegend) | 0 % = gleiche Stelle, 100 % = folgt Strich |
| Skalieren, Zoom | Größe des Grains / „Größe mit Pinsel skalieren" (Zoom: Ausschnitt fix vs. mit Größe) |
| Drehung | −100…+100 % (folgt Strich) |
| Tiefe, Tiefe Minimum, Tiefe-Jitter | Kontrast der Grain-Modulation |
| Versatz-Jitter | Zufälliger Grain-Startpunkt pro Strich |
| Füllmethode | Füllmethode zwischen Shape und Grain (Multiplizieren, Subtrahieren, Linear nachbelichten …) |
| Helligkeit, Kontrast | Grain-Vorverarbeitung |
| Körnungsfilterung | Keine / Klassisch / Verbessert |
| 3D-Grain-Verhalten | „Grain folgt Kamera" an/aus (3D-Malen, Spec 08) |

> **Stand M1-BR-02:** Bewegend und Texturiert, Bewegung, Skalieren, Drehung (Bewegend), Tiefe mit Minimum und Jitter sowie Versatz-Jitter sind umgesetzt; die Körnung wirkt als mix(1, Körnung, Tiefe) auf die Deckung (entspricht „Multiplizieren"). Zoom („mit Pinselgröße skalieren"), die übrigen Füllmethoden, Helligkeit/Kontrast, Filterstufen, der Grain-Editor und das 3D-Verhalten folgen. Strichpfad (§3.1): Abstand-Jitter, Jitter lateral und linear sind umgesetzt, Abfall folgt. Der Zufall ist seed-basiert (§2): pro Strich ein Seed, gleicher Seed ergibt bitgleiche Pixel.

### 3.6 Rendering
| Parameter | Beschreibung |
|---|---|
| Rendering-Modus | **Leichte Lasur** (Light Glaze), **Gleichmäßige Lasur**, **Intensive Lasur**, **Schwere Lasur**, **Gleichmäßige Mischung**, **Intensive Mischung** – siehe §4 |
| Fluss | Deckkraft pro Dab |
| Nasse Kanten | Dunklerer Rand des Strichs (Aquarell) |
| Verbrannte Kanten + Modus | Rand-Effekt mit Füllmethode (Multiplizieren, Linear nachbelichten …) |
| Füllmethode | Füllmethode des Strichs auf die Ebene (alle aus Spec 04) |
| Luminanz-Mischung | Helligkeitsbasiertes Mischen (für helle Farben auf dunkel) |
| Alpha-Schwelle | Pixel unter Schwelle werden verworfen (harte Kanten) |
| Klassische Normal-Kombination | Kompatibilitätsmodus für das Kombinieren im Modus Normal (ältere Pinsel) |

Im Referenz-Handbuch heißt der Block Fluss … Alpha-Schwelle „Blending" und ist ein Unterabschnitt von Rendering.

### 3.7 Nassmischung (Wet Mix)
| Parameter | Beschreibung |
|---|---|
| Verdünnung (Dilution) | Wassergehalt; senkt Pigmentdichte |
| Ladung (Charge) | Wie viel Farbe der Pinsel aufnimmt, bevor er „leer" läuft |
| Angriff (Attack) | Wie stark Farbe beim Aufsetzen abgegeben wird |
| Zug (Pull) | Wie stark vorhandene Leinwandfarbe mitgezogen wird |
| Abstufung (Grade) | Textur-/Pigment-Granulation |
| Unschärfe, Unschärfe-Jitter | Weichzeichnung beim Mischen |
| Nässe-Jitter | Zufällige Nässe pro Strich |

Implementierung: Pinsel hat einen „Reservoir"-Farbzustand, der pro Dab mit dem darunterliegenden Pixel-Mittelwert (Sampling im Dab-Bereich, GPU-Reduktion auf 4×4) gemischt wird.

> **Stand M2-BR-08:** Statt eines Reservoirs mischt jeder Dab auf der GPU mit der Quelle = Ebeneninhalt unter dem vorigen Dab (wie beim Wischen, §5): Farbton = mix(Pinselfarbe, Farbton der Quelle, m) mit m = 1 − (1 − Zug) · L, Deckung = mix(1, Deckung der Quelle, 1 − L), L = verbleibende Ladung (1 ohne Ladung). Über leeren Stellen behält die nasse Farbe so ihre volle Deckung; erst wenn die Farbe ausgeht, zieht der Pinsel auch Transparenz mit wie beim Wischen. Die Dabs sammeln im Strich-Puffer, die Ebene bleibt bis zum Absetzen unverändert: so zieht der Pinsel vorhandene Farbe mit, ohne von seiner eigenen frischen Farbe überdeckt zu werden; Rückgängig, Vorschau und Absetzen laufen wie bei den Lasuren. Verdünnung: Dabs bis zu 90 % durchsichtiger. Ladung: die Farbe geht über (2 + 60 · Ladung) Durchmesser aus, 0 = geht nie aus. Angriff (Standard 100 %): Deckung · Angriff, koppelbar an Druck, Neigung und Drehung. Abstufung: Deckung über smoothstep(0,4·a; 1 − 0,4·a), klumpiger. Unschärfe: die mitgenommene Farbe wird über fünf Abtastpunkte im Abstand bis zu einem halben Radius gemittelt, Unschärfe-Jitter pro Dab. Nässe-Jitter: Verdünnung und Zug sinken pro Strich zufällig. Mit Zug, Ladung oder Unschärfe nimmt der Pinsel Farbe mit; Verdünnung, Angriff und Abstufung wirken immer. Alle Zufallswerte ziehen nur, wenn der Parameter aktiv ist: bestehende Pinsel bleiben bitgleich.

### 3.8 Farbdynamik
- **Stempelfarben-Jitter:** Farbton, Sättigung, Helligkeit, Dunkelheit, Sekundärfarbe (0–100 %)
- **Strichfarben-Jitter:** gleiche Werte, aber einmal pro Strich
- **Farbdruck:** Farbton, Sättigung, Helligkeit, Sekundärfarbe abhängig von Druck
- **Farbneigung:** Farbton, Sättigung, Helligkeit, Sekundärfarbe abhängig von Neigung
- **Farbe bei Stiftdrehung (Barrel Roll):** Farbton, Sättigung, Helligkeit (nur wenn Stift Drehung meldet)
- Sekundärfarbe = zuletzt gewählte zweite Farbe aus Farbpanel

> **Stand M2-BR-08:** Jeder Dab trägt bei aktiver Farbdynamik seine eigene Farbe (`DabInstance`, fünf vec4); Schwere Lasur sättigt sie wie die Pinselfarbe. Stempel- und Strich-Jitter: Farbton um bis zu ± einen halben Kreis, Sättigung sinkt, Helligkeit Richtung Weiß, Dunkelheit Richtung Schwarz; Sekundärfarbe pro Stempel als Wahrscheinlichkeit, pro Strich als Mischung. Druck, Neigung und Drehung wirken mit q = 1 − Druck bzw. Neigung (0 senkrecht … 1 flach) bzw. (1 − cos Drehung)/2: Farbton verschiebt sich (−100…+100 %), Sättigung und Helligkeit sinken, Sekundärfarbe mischt sich ein. Sekundärfarbe ist die zweite Farbe des Farbpanels. Nur beim Malen.

### 3.9 Dynamik
- **Geschwindigkeit:** Größe (−/+), Deckkraft (−/+), Abstand (−/+)
- **Jitter:** Größe, Deckkraft (pro Dab)

> **Stand M2-BR-08:** Geschwindigkeit aus den ungefilterten Stiftpunkten (Leinwandpixel pro Sekunde, Zeitkonstante 50 ms, 2500 px/s = schnell), läuft durch Glättung und Kurve. Größe und Deckkraft −100…+100 %: positiv = schnell bis zu diesem Anteil kleiner bzw. durchsichtiger, negativ = langsam. Abstand: schnell bis zum Vierfachen (negativ: langsam). Jitter von Größe und Deckkraft verkleinern pro Dab zufällig um bis zu diesen Anteil.

### 3.10 Stift-Eigenschaften (im Referenzprodukt „Apple Pencil")
- **Druckgraph:** Größe, Deckkraft, Fluss, Ausblutung (Bleed); Druckglättung liegt unter Stabilisierung (§3.2)
- **Neigung:** Neigungsgraph (Winkel-Schwelle 0–90°), Deckkraft, Abstufung, Ausblutung, Größe, „Größenkompression" an/aus
- **Drehung um Stiftachse (Barrel Roll):** Größe, Deckkraft, Ausblutung
- **Cursor-Umriss:** Keiner / Kontrast / Aktive Farbe
- **Hover:** „Geschätzter Druck" (Vorschau mit angenommenem Druck), Hover-Füllung: Keine / Form / Alles
- Für Geräte ohne Neigung/Hover/Drehung: Parameter ausgegraut mit Hinweis

> **Stand M2-BR-08:** Deckkraft und Angriff (Nassmischung) sind wie Größe, Fluss und Co. an Druck (Kurve), Neigung (Schwelle) und Drehung koppelbar (`PenDynamics`, jetzt zehn Kopplungen; „Stift-Eigenschaften" im Studio). Ausblutung, Abstufung und Größenkompression bei Neigung, Cursor-Umriss und Hover folgen.

**Android-Hinweis Barrel Roll:** Android hat keine Standard-Achse für die Drehung um die Stiftachse; die meisten S-Pen-/USI-Stifte melden sie nicht. Umsetzen über eine Abstraktion `StylusCapabilities.barrelRoll`, die nur bei erkannten Geräten/SDKs aktiv ist. Ohne Unterstützung verhalten sich alle Barrel-Roll-Parameter wie 0.

### 3.11 Eigenschaften
- Pinseleigenschaften: Stempelvorschau an/aus, Vorschau-Größe, **An Bildschirm ausrichten**, Wisch-Zug (Smudge Pull, 0–100 % wenn als Wischwerkzeug)
- Pinselverhalten: **Max. Größe**, **Min. Größe**, **Max. Deckkraft**, **Min. Deckkraft** (Bereich, den die Slider der Seitenleiste abbilden)

> **Stand M2-BR-07:** Pinselverhalten als Anteile der vollen Skala; die Seitenleiste bildet ihren Slider linear auf den Ausschnitt ab (vertauschte Grenzen gelten als Bereich dazwischen), danach die übliche quadratische Größenkurve. Dazu die Startwerte von Größe und Deckkraft. Stempelvorschau, An Bildschirm ausrichten und Wisch-Zug folgen.

> **Stand M4-BR-01:** Dazu kommt der Schalter Lasso-Füllung: der Strich füllt die umfahrene Fläche, statt Dabs zu setzen (Spec 13 §3.1).
>
> **Stand M4-BR-02:** Ebenso der Schalter „Papier der Leinwand annehmen" (Standard an, Spec 13 §3.2).

### 3.12 Materialien (3D)
- Metallisch (Menge, Skalierung, Grain-Quelle), Rauheit (Menge, Skalierung, Grain-Quelle)

### 3.12a Vorschau
- Darstellung des Pinsels in der Bibliothek: Stempelvorschau verwenden, Größe, Druck-Minimum, Druck-Skalierung, Nassmischung, Neigungswinkel

### 3.13 Über diesen Pinsel
- Name, Autor, Signatur (eigene Unterschrift zeichnen), Foto, Erstellt-Datum
- „Neuer Zurücksetzpunkt" / „Pinsel zurücksetzen"

> **Stand M2-BR-07:** Name (Namensregeln aus §1), Autor, Erstelldatum (Startpinsel ohne). Genau ein Zurücksetzpunkt pro Pinsel (R02): er hält den ganzen Stand fest, ein neuer ersetzt den alten; Zurücksetzen stellt nach Rückfrage alles außer Name und Zurücksetzpunkt wieder her. Startpinsel lassen sich zusätzlich auf ihre ursprünglichen Einstellungen zurücksetzen, Kopien nicht. Die Bibliotheksdatei bleibt Version 2 (neue Felder mit Standardwerten). Signatur und Foto folgen.

### 3.14 Dual Brush (Kombination)
- Zwei Pinsel; Primär- und Sekundärpinsel, Kombinationsmodus = Füllmethode (Multiplizieren, Subtrahieren, Überlagern …)
- Jeder Teilpinsel einzeln editierbar

> **Stand M2-BR-08:** Lange drücken auf einen Einzelpinsel: „Kombinieren mit …" listet die übrigen Einzelpinsel desselben Sets; der neue Pinsel heißt wie der erste und liegt direkt unter ihm, beide Teile bleiben. Im Studio wählt eine Leiste oben Teil 1 oder 2 (Pinsel-Einstellungen gelten für diesen Teil; Stabilisierung, Eigenschaften, Vorschau und „Über diesen Pinsel" für den ganzen Pinsel) und die Kombination (Füllmethode des zweiten Teils auf dem ersten, Standard Normal). „Trennen" (lange drücken) macht den zweiten Teil zu einem eigenen Pinsel direkt darunter. Engine: zweiter StrokeBuilder entlang derselben Punkte mit Größe, Deckkraft, Farben und Werkzeug des ersten; beide Teile sammeln in eigenen Puffern, ihre Kombination per drawComposite tile-weise im Strich-Puffer (Füllmethoden-Shader begrenzen Eingänge über Alpha 1). Dual Brushes malen immer mit Strich-Puffer, ohne Nassmischung. Die Vorschau in der Bibliothek zeigt vorerst nur den ersten Teil; Mehrfachauswahl per Wischen und Dual Brushes als Teil eines Dual Brush sind nicht vorgesehen bzw. folgen.

## 4. Rendering-Modi (Implementierungsdefinition)

| Modus | Strich-Puffer-Akkumulation | Composite auf Ebene |
|---|---|---|
| Leichte Lasur | Dabs: `max(alpha)` Akkumulation, Deckkraftlimit = Fluss | Source-over mit Strich-Deckkraft |
| Gleichmäßige Lasur | Dabs addieren gleichmäßig, Limit = Deckkraft | Source-over |
| Intensive Lasur | Additiver Aufbau, höherer Kontrast | Source-over |
| Schwere Lasur | Wie intensiv, Farbe gesättigter, Grain härter | Source-over |
| Gleichmäßige Mischung | Kein Strich-Puffer; Dabs direkt auf Ebene (wie Airbrush, Aufbau innerhalb Strich) | direkt |
| Intensive Mischung | Direkt, mit Kontrastverstärkung | direkt |

Die exakten Formeln werden in M1 mit Referenz-Golden-Images festgelegt (Akzeptanz: subjektiver Vergleich durch Künstler:innen-Panel).

> **Stand M1-BR-03 (vorläufige Formeln, d = Dab-Deckung, a = Puffer):** Leichte Lasur a = max(a, d). Gleichmäßige Lasur a = a + d·(1 − a). Intensive Lasur a = a + d, beim Lesen auf 1 begrenzt. Schwere Lasur wie Intensiv mit gehärteter Dab-Deckung smoothstep(d) und um ein Drittel gesättigter Farbe. Lasuren legen den Puffer mit der Strich-Deckkraft auf die Ebene. Gleichmäßige Mischung malt jeden Dab „über" direkt in die Ebene, Deckung d · Strich-Deckkraft; Intensive Mischung ebenso mit smoothstep(d). Der Strich-Puffer ist RGBA16F, wo das Gerät darin zeichnen kann, sonst RGBA8. Ein direkt malender Strich sichert jedes Tile vor dem ersten Dab; Verwerfen stellt es wieder her. Standard bleibt vorerst Gleichmäßige Lasur. Nasse und verbrannte Kanten, Füllmethode des Strichs, Luminanz-Mischung und Alpha-Schwelle (§3.6) folgen.

## 5. Wischen (Smudge)
- Nutzt Shape/Grain des gewählten Pinsels
- Pro Dab: Pixel unter vorherigem Dab werden in Richtung des aktuellen Dabs verschoben (Texture-Copy mit Mischfaktor = Wischstärke × Druck)
- Implementierung via Ping-Pong-Texturen auf GPU

## 6. Radieren
- Gleicher Pinsel, Composite = Destination-out (Alpha-Subtraktion)
- Bei Alpha-Lock: Radierer malt mit Hintergrund-Transparenz nicht → stattdessen keine Wirkung (Hinweis-Banner)

> **Stand M1-BR-05:** Werkzeug pro Strich (Malen, Wischen, Radieren), alle mit Form, Körnung, Strichpfad, Glättung und Verjüngung des Pinsels; die Farbe zählt nur beim Malen. **Radieren** folgt dem Rendering-Modus: Lasuren sammeln den Strich im Strich-Puffer wie beim Malen und nehmen der Ebene beim Absetzen a · Strich-Deckkraft weg (während des Strichs schon im Bild sichtbar); Mischungen radieren jeden Dab direkt. Leere Tiles bleiben leer, ein Strich nur über leere Fläche ergibt keinen Rückgängig-Schritt. Die Stift-Rückseite radiert mit dem aktuellen Pinsel, ohne das Werkzeug zu wechseln. **Wischen** malt immer direkt: für jeden Dab wird der Bereich um den vorigen Dab in eine Wisch-Textur kopiert (über Tile-Grenzen hinweg, wächst bei großen Pinseln) und am aktuellen Dab mit k = Deckung · Fluss · Wischstärke · Druck eingemischt: Ziel · (1 − k) + Quelle · k, in zwei Durchgängen ohne Lesen des Ziels. Der erste Dab eines Strichs nimmt nur auf. Für Radieren und Wischen gibt es keine Vorhersage-Dabs (eine Vorschau in Pinselfarbe wäre falsch). Die Alpha-Sperre (Hinweis-Banner) folgt mit M2-LY-04, der Wisch-Zug aus den Eigenschaften (§3.11) und die Nassmischung (§3.7) mit dem Pinselstudio.

## 7. Pinselcursor
- Umriss der aktuellen Pinselform in aktueller Größe, beim Hovern und während des Malens (abschaltbar)
- Mindestgröße der Anzeige: 4 dp (dann Fadenkreuz)

## 8. Akzeptanzkriterien
- [ ] Alle Parameter aus §3 im Pinselstudio editierbar, Live-Vorschau im Testpad < 16 ms Reaktion
- [ ] Pinsel-Export/Import verlustfrei (Roundtrip-Test)
- [ ] Strich mit 2000 Dabs bei 500 px Größe ohne Frame-Drop auf Referenzgerät (Spec 10)
- [ ] Gleicher Strich mit gleichem Seed ergibt bitidentisches Ergebnis (GPU-spezifische Toleranz ±1/255)
- [ ] Undo eines Strichs < 50 ms

## Ergänzungen aus dem Handbuch (siehe referenz/R02)
- [ ] Hierarchie **Bibliothek → Set → Pinsel**, zwei eigene Bibliotheken; Bibliotheken als Ordner (SAF-sichtbar)
- [x] **Pinselsuche** (nach unten ziehen), Ergebnisse gruppiert
- [ ] Auf Set-Titel fallen lassen = kopieren, in Pinselbereich = verschieben; mehrere sammeln mit Zähler
- [x] Set-Symbol wählbar, sonst erstes Emoji im Namen
- [ ] Umbenennen nur in der Bibliothek; Namensregeln (keine Sonderzeichen, kein Punkt am Anfang)
- [ ] Werkzeugwechsel mit gleichem Pinsel: Wischen/Radieren-Symbol halten
- [ ] Pinselstudio: Zeichenflächen-Einstellungen (leeren, alle Einstellungen zurücksetzen, Vorschaugröße, 8 Vorschaufarben); Leeren per 3-Finger-Schrubben
- [ ] Shape-/Grain-Editor: 2-Finger-Tipp invertiert; Quellbibliothek > 100 eigene Texturen, durchsuchbar
- [ ] Dual Brush: beide aus demselben Set; Kombinationsmodus mit Live-Liste; **Trennen**
- [ ] Genau **ein** Zurücksetzpunkt pro Pinsel
- [ ] Import `.brushlibrary` (Interop, rechtlich prüfen) und `.abr`
