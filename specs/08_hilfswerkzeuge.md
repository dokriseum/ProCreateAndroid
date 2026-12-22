# 08 – Hilfswerkzeuge

## 1. Zeichenhilfe (Drawing Guide)

Aktionen > Leinwand > Zeichenhilfe (an/aus) + „Zeichenhilfe bearbeiten" (Editor im Vollbild).
Gemeinsame Optionen: Farbe der Hilfslinien (Farbtonbalken), Deckkraft, Dicke, **Assistiertes Zeichnen** (Striche rasten an Hilfe ein).

| Typ | Optionen |
|---|---|
| **2D-Raster** | Rastergröße (px/mm/in), Deckkraft, Dicke, verschiebbarer/rotierbarer Ursprung (blauer/grüner Knoten) |
| **Isometrisch** | Rastergröße, Ursprung, Drehung |
| **Perspektive** | 1-, 2-, 3-Punkt; Fluchtpunkte per Tippen setzen, ziehen, löschen (Tippen → Löschen); Horizontlinie |
| **Symmetrie** | Vertikal, Horizontal, Quadrant, Radial (8 Segmente); „Rotationssymmetrie" an/aus; Achse verschiebbar/drehbar |

- **Assistiertes Zeichnen** pro Ebene aktivierbar (Ebenen-Option „Zeichenhilfe") → Ebenen-Untertitel „Unterstützt"
- Perspektive-Assist: Strichrichtung wird auf Linie zum nächstgelegenen Fluchtpunkt bzw. horizontal/vertikal projiziert (Richtung aus erstem 10-px-Segment bestimmt)
- Symmetrie: Strich wird in Echtzeit gespiegelt/rotiert (Dab-Instanzen vervielfältigen, nicht nachträglich)

> **Stand M2-TL-02:** Aktionen › Leinwand: Schalter „Zeichenhilfe" und „Zeichenhilfe bearbeiten". Die Hilfe gehört zur Leinwand (Manifest-Feld `guide`, nicht im Rückgängig-Verlauf); erstes Mal 2D-Raster. Der Editor passt die Ansicht ein und zeigt unten ein flaches Panel: Typ, Farbe (Farbton), Deckkraft, Dicke, Rastergröße (10–1000 px), bei Symmetrie die vier Varianten und Rotationssymmetrie, dazu „Assistiertes Zeichnen"; Abbrechen stellt die vorige Hilfe wieder her. Knoten: blau = Ursprung verschieben, grün = drehen, antippen = zurücksetzen; Perspektive: Tippen setzt Fluchtpunkte (höchstens 3), Ziehen verschiebt, Antippen löscht; der Horizont läuft durch die ersten beiden Punkte (bei einem waagerecht). Linien: Raster mit Abstand = Rastergröße, Isometrisch als Dreiecksgitter (30°, 90°, 150°), Perspektive 36 Strahlen je Fluchtpunkt, Symmetrie die Achsen; beschnitten auf die Leinwand, unter Leisten und Panels. **Assistiertes Zeichnen** hängt an der Ebene (`assisted`, Untertitel „Unterstützt", Ebenenoption „Zeichenhilfe", als Rückgängig-Schritt); Einschalten über die Ebene schaltet die letzte Hilfe wieder an, Wahl von Symmetrie im Editor schaltet die Assistenz der aktiven Ebene ein. Im Kern: Raster/Isometrisch/Perspektive halten den Strichanfang fest, wählen nach 10 Bildschirm-px die nächstliegende Richtung (Raster 2, Isometrisch 3, Perspektive je Fluchtpunkt plus Waagerechte/Senkrechte bei 1–2 Punkten) und projizieren jeden weiteren Punkt auf diese Gerade (auch die Vorhersage); Symmetrie hängt an jede Gruppe neuer Dabs ihre Kopien (Spiegelung mit gespiegelter Dab-Form bzw. Drehung um den Ursprung; Vertikal/Horizontal 2, Quadrant 4, Radial 8 Segmente), im selben Strich und Rückgängig-Schritt, auch mit QuickShape. Offen: Horizontlinie ziehen, Symmetrie beim Wischen (die Kopien würden die Farbaufnahme stören), Rastergröße in mm/in, Auslöser in der Gestensteuerung.

## 2. QuickShape
- Nach Strich am Ende halten (Standard 0,4 s, einstellbar) → Strich wird zur erkannten Form:
  **Linie, Bogen, Polylinie, Ellipse, Dreieck, Viereck**
- Nach dem Einrasten weiter halten + ziehen = Form skalieren/drehen (2. Finger = 15°-Schritte)
- Zweiten Finger auflegen während Halten → einrasten: Linie 15°-Schritte, Ellipse → Kreis, Rechteck → Quadrat, Polygon → gleichseitig
- Nach Erstellung Banner „Form bearbeiten": Knotenpunkte verschieben; Ellipse ↔ Kreis umschalten; Polygon-/Rechteck-Optionen
- Gilt auch für Wischen und Radieren
- Erkennung: Douglas-Peucker-Vereinfachung → Klassifikation über Fehlerschwellen (Linie, Kreis-Fit nach Kåsa, Ellipsen-Fit nach Fitzgibbon, Polygon mit Ecken-Detektion)
- Ersetzter Strich wird mit originaler Druckverteilung neu gerendert

> **Stand M2-TL-01:** Auslöser ist „Zeichnen und halten": der malende Zeiger (Stift oder Finger) hat sich mindestens zwei Touch-Slop bewegt und liegt danach 0,4 s innerhalb von 0,4 Touch-Slop ruhig; der Kern bekommt dann ein Eingabe-Sample `Shape` in derselben Warteschlange wie der Strich. Erkennung im Native-Kern (`quickshape.cpp`) aus den geglätteten Strichpunkten: geschlossen, wenn das Ende nahe am Anfang liegt oder der Strich über den Anfang hinausläuft (Überschuss wird abgeschnitten); offen: Linie (Abweichung von der Sehne < 7 %), Bogen (Kåsa-Kreis, Fehler < 4,5 % des Radius, stetige Drehung 20–340°, keine Ecke über 65°), sonst Polylinie (Douglas-Peucker, höchstens 8 Strecken); geschlossen: Dreieck/Viereck (Ecken nach Douglas-Peucker, Scheinecken entfernt), Ellipse (Fitzgibbon nach Halíř/Flusser, Ersatz über Momente), sonst geschlossene Polylinie; Kritzeleien bleiben Strich. Der Strich wird mit demselben Seed und dem Druck-, Neigungs- und Tempoverlauf des Originals (gleicher Längenanteil) neu aufgebaut. Ziehen nach dem Einrasten dreht und skaliert um den Anfang (offene Formen, das Ende folgt dem Finger) bzw. die Mitte. Zweiter Finger: Linie in 15°-Schritten (absolut), Ellipse → Kreis, Dreieck → gleichseitig, Viereck → Quadrat, offene Polylinie → Strecken in 15°-Schritten; Drehungen rasten dann in 15°-Schritten. Banner „Form bearbeiten" (oben): Griffe an Ecken, Bogenpunkten bzw. den vier Achsenenden; Griff ziehen, in der Form ziehen = gleichmäßig skalieren, Knopf je Typ (15°-Schritte, Kreis, Ellipse zurück, Gleichseitig, Quadrat), Fertig oder daneben tippen beendet; Weitermalen, Rückgängig und andere Werkzeug-Modi verwerfen das Angebot. Bearbeiten setzt die Tiles des Strichs auf den Stand davor und zeichnet neu – der Rückgängig-Schritt bleibt derselbe. Testkorpus: 204 synthetisch verwackelte Formen (34 je Typ, Schwanken quer zum Pfad, Zittern, Lücke oder Überschuss am Schluss) werden vollständig erkannt; ein Korpus echter Handzeichnungen steht noch aus. Offen: Haltezeit einstellbar und andere Auslöser (Gestensteuerung, Spec 02), QuickShape auf den letzten Strich, Polygon-Optionen.

## 3. StreamLine / Stabilisierung
Siehe Spec 03 §3.2 (pro Pinsel) und Spec 02 §4.2 (global).

## 4. Text
- Aktionen > Hinzufügen > Text hinzufügen → Textebene mit Platzhalter, Bildschirmtastatur
- Textfeld: Ziehen am Rahmen ändert Umbruchbreite; Text verschieben mit Transformieren
- Schnellleiste: Schriftart, Größe, Ausrichtung, Fett/Kursiv
- **Text bearbeiten (Aa)** Panel:
  - Schriftartliste (System + eigene, Import `.ttf/.otf/.ttc` per SAF oder Drag & Drop)
  - Stil (Schnitt), Größe (pt), Kerning, Tracking, Zeilenabstand, Grundlinie
  - Ausrichtung (links/zentriert/rechts/Blocksatz), Großbuchstaben, Unterstrichen, Kontur
  - Vertikaler Text (CJK)
  - Deckkraft
- Textebene bleibt editierbar bis „Rasterisieren"; Transformation (inkl. Verzerren/Warp) erfordert Rasterisierung (Dialog)
- Rendering: HarfBuzz + FreeType (Native) für Konsistenz, Shaping inkl. RTL

> **Stand M2-TL-03:** Textebenen sind Rasterebenen mit Inhalt (`Layer.text`: Text, Schrift, Größe in pt, Farbe, Ausrichtung, Fett/Kursiv/Unterstrichen/Kontur/Großbuchstaben, Laufweite in em, Zeilenabstand als Faktor, Grundlinie, Rahmen x/y und Umbruchbreite). Die Pixel entstehen aus dem Inhalt: nach jeder Änderung (auch Rückgängig, Wiederholen, Laden, DPI) wird im Hintergrund neu gesetzt und per PlaceImage in die Ebene geschrieben; im Kern gilt die Ebene als gesperrt, Striche malen also nicht hinein (eine Maske der Textebene bleibt bemalbar). **Abweichung:** gesetzt wird mit dem Android-Textstapel (StaticLayout; Minikin mit HarfBuzz-Shaping, Bidi für RTL, Ersatzschriften für CJK), nicht mit eigenem HarfBuzz/FreeType im Kern – auf Android dieselbe Grundlage ohne zusätzliche Bibliotheken. Text hinzufügen legt über der aktiven Ebene einen Rahmen mit „Text" in der aktuellen Farbe an (Leinwandmitte) und öffnet den Editor oben: Eingabe (ganz markiert, Tippen ersetzt), Schrift (Systemfamilien und importierte Schriften, jede in ihrer eigenen Schrift; „Schrift importieren" für TTF/OTF/TTC, am Inhalt erkannt, App-weit im Schriftordner), Größe 4–600 pt (logarithmisch), Ausrichtung links/Mitte/rechts/Blocksatz, F/K/U/Kontur/AA, Laufweite, Zeilenabstand, „Farbe übernehmen". Auf der Leinwand: gestrichelter Rahmen, Ziehen verschiebt, blauer Seitengriff = Umbruchbreite, daneben tippen = Fertig; Abbrechen verwirft, alle Änderungen einer Sitzung sind ein Rückgängig-Schritt. Ebenen-Panel: „A" auf der Miniatur, der Name folgt der ersten Textzeile (bis umbenannt), Optionen „Text bearbeiten" und „Rasterisieren" statt Füllen/Leeren/Alpha-Sperre/Umkehren; Transformieren und Anpassungen rastern betroffene Textebenen zuerst (eigener Schritt), Zusammenführen ergibt eine Rasterebene. Offen: vertikaler Text, Kerning zwischen zwei Zeichen, Schnitte (Thin, Black …), Grundlinien-Regler, gleichmäßiges Transformieren als Vektor, Doppeltipp-Begleiter, Systemschriften über SystemFonts.

## 5. Referenz-Fenster
Aktionen > Leinwand > Referenz → schwebendes, skalierbares Fenster:
- **Leinwand:** verkleinerte Live-Ansicht des gesamten Dokuments
- **Bild:** importiertes Referenzbild (Pinch/Drehen innerhalb Fenster, Pipette aus Referenz möglich)
- **Gesicht:** Front-Kamera-Feed (optional, lokal, keine Aufnahme)
- Fenster: an Rand andocken, Größe ändern, minimieren

> **Stand M3-TL-09:** Modus Gesicht: mit ARCore (optional) liegt die Leinwand live auf dem erkannten Gesicht; Foto mit 3-s-Timer (Teilen als PNG), Kamera aus, Vollbild, Hilfslinien auf der Leinwand. Ohne ARCore bleibt es beim gespiegelten Kamerabild, weiterhin ohne Aufnahme. Kameraberechtigung erst beim Wechsel in den Modus. Video (1080p) noch offen (R01 §10).

> **Stand M2-TL-05:** Aktionen › Leinwand › Schalter „Referenz". Das Fenster schwebt über der Leinwand: Titelleiste ziehen verschiebt (im Bildschirm gehalten, nahe am linken oder rechten Rand dockt es mit 8 dp Abstand an), Ecke unten rechts ändert die Größe (mindestens 200 × 150 dp), „–" klappt auf die Titelleiste ein, „×" schließt. **Leinwand:** verkleinerte Gesamtansicht (lange Kante 640 px) aus dem Kern – eigene Anforderung nach dem nächsten Frame, getrennt von der Zeitraffer-Aufnahme, neu nach jeder Änderung der Historie. **Bild:** Referenzbild über die Fotoauswahl, verkleinert auf 2048 px als `reference.png` bei der Leinwand gespeichert und beim nächsten Öffnen wieder da; Pinch, Drehen und Verschieben im Fenster, „Ersetzen" wählt ein anderes. **Gesicht:** Frontkamera (Camera2, ohne zusätzliche Bibliothek) als gespiegelte Vorschau, nichts wird aufgenommen; die Kameraberechtigung wird erst hier angefragt (Kamera optional im Manifest). **Pipette:** langes Drücken in Leinwand oder Bild übernimmt die Farbe darunter als Primärfarbe (Bildpunkt auch bei Zoom und Drehung richtig). Offen: Ausrichtung der Kameravorschau auf echten Geräten prüfen (der Emulator hat nur eine Rückkamera), Fensterlage und Modus über das Schließen hinaus merken, Tippen blendet Fenster-UI aus.

## 6. Animationsassistent (Animation Assist)
Aktionen > Leinwand > Animationsassistent → Zeitleiste unten.

- Jede Ebene/Gruppe der obersten Ebene = **1 Frame**; Zeitleiste zeigt Miniaturen
- Buttons: `Abspielen/Pause` · `Einstellungen` · `Frame hinzufügen`
- **Einstellungen:** Wiedergabemodus (Schleife / Ping-Pong / Einmal), Frames pro Sekunde (1–60), Zwiebelhaut-Frames (Keine–12), Zwiebelhaut-Deckkraft (0–100 %), Primärframe mischen (Standard aus), Zwiebelhaut-Farben (Standard: vorherige rot, folgende grün; wählbar)
- Frame-Optionen (Frame antippen): **Haltedauer** (Keine–120 Frames, gehaltene Frames grau), Duplizieren, Löschen, **Hintergrund** (nur Frame ganz links, max. einer, bleibt unten), **Vordergrund** (nur Frame ganz rechts, max. einer, bleibt oben); neue Frames können nicht an Vorder-/Hintergrund vorbei
- Frames per Drag in Zeitleiste umsortieren
- Export: Animiertes GIF, animiertes PNG, MP4, WebM (statt HEVC: beides anbieten, HEVC wenn Hardware-Encoder vorhanden), Frame-pro-Datei PNG
- Exportdialog: FPS, Größe (Webready/Max), Transparenter Hintergrund (GIF/APNG/WebM)

> **Stand M3-TL-06:** Der Animationsassistent gehört zur Ansicht (Ein/Aus und Einstellungen gespeichert mit der Leinwand im Manifest – `animationAssist`, `animation`, nur wenn abweichend vom Standard –, statt einer eigenen `animation.json`; kein Rückgängig-Schritt) und schließt den Seitenassistenten aus. Inhalt mit eigenen Schritten: „Frame hinzufügen", „Frame verschieben", „Hintergrund-Frame", „Vordergrund-Frame", „Haltedauer" (Änderungen am selben Frame nacheinander ein Schritt), „Frame duplizieren"; Haltedauer steht an der Ebene (`hold`), der Vordergrund-Frame im Manifest (`foregroundFrame`). Gezeigt wird nur der aktuelle Frame mit Hinter- und Vordergrund; die Zwiebelhaut-Frames davor und danach gibt die App als reine Anzeige an den Kern (eigene Kennzeichen neben der Sichtbarkeit): eingefärbt in der Zwiebelhaut-Farbe, Deckkraft × (n−d+1)/n je Abstand d, beim Lesen für Export, Vorschaubild und Zeitraffer immer zurückgesetzt. „Primärframe mischen" zeigt den aktuellen Frame mit halber Deckkraft. Standard beim ersten Öffnen: 2 Zwiebelhaut-Frames, 50 %, 12 fps, Schleife. Zeitleiste: aktueller Frame blau unterstrichen, gehaltene Frames mit grauer Verlängerung „+n", Hintergrund/Vordergrund beschriftet; erneutes Tippen öffnet die Frame-Optionen (Haltedauer als Schieberegler), langes Drücken und Ziehen ordnet um (Hinter- und Vordergrund bleiben außen, neue Frames entstehen links vom Vordergrund, eine Kopie des Vordergrunds kommt links davor). Wiedergabe: die Bildfolge mit Haltedauer (Ping-Pong ohne doppelte Enden) im eingestellten Takt, ohne Zwiebelhaut; Tippen auf Leinwand oder Zeitleiste hält an, die Berührung malt nicht. Export über Aktionen › Teilen › Animation, jedes Bild aus dem Kern (Frame mit Hinter- und Vordergrund): **GIF** mit Palette je Frame (exakt bei ≤ 256 Farben, sonst Median-Cut), Floyd-Steinberg-Dithering abschaltbar, Transparenz über Alpha-Schwelle, ein Bild je Frame mit der Haltedauer als Verzögerung (auf der Zeitachse in 1/100 s gerundet, mindestens 2/100 s, weil Abspielprogramme kürzere Werte anheben); **APNG** mit Verzögerung als Bruch; **MP4** (H.264), **WebM** (VP9, sonst VP8) und **HEVC** (nur angeboten, wenn ein Hardware-Encoder da ist – im Emulator nicht) mit fester Bildrate, gehaltene Frames werden wiederholt; **PNG je Frame** als ZIP. „Einmal" exportiert ohne Schleife. Größe: Max. Auflösung (Bilder bis 8192 px, Video bis zur Grenze des Encoders) oder Web-tauglich (lange Kante 1080 px). **Abweichung:** transparenter Hintergrund bei GIF, APNG und PNG je Frame, nicht bei WebM (der Android-Encoder nimmt keinen Alphakanal). Geprüft auf dem Gerät: GIF 10/30/10 cs bei 10 fps mit zwei Frames Haltedauer, MP4 mit 5 Bildern für 1 + 3 + 1, APNG, ZIP. Offen: Ziehen über den sichtbaren Bereich der Zeitleiste hinaus, Haltedauer per Ziehen am grauen Ende, Import von GIF/Video als Frames.

## 7. Zeitraffer (Time-lapse)
- Jede Änderung (Commit eines Commands) erzeugt optional einen Video-Frame
- Aufnahme in Leinwand-Auflösung skaliert auf gewählte Videoauflösung (1080p/2K/4K), Bildwiederholrate 30 fps
- Encoding im Hintergrund mit `MediaCodec` (H.264, HEVC wenn verfügbar), segmentweise Speicherung (je 300 Frames ein Segment)
- **Zeitraffer-Wiedergabe:** Vollbild, Scrubben mit Finger, Pinch
- **Export:** Volle Länge oder 30 Sekunden (intelligente Kürzung durch gleichmäßige Auslassung), optional mit Wasserzeichen/Signatur aus Künstlerprofil
- UI-Elemente erscheinen nie im Zeitraffer (wird aus Dokument gerendert, nicht vom Bildschirm)
- Undo-Schritte erscheinen im Zeitraffer als Rücknahme (wie Original)

> **Stand M2-TL-04:** Jede Änderung der Historie (übernommener Strich, Dokumentschritt, Rückgängig/Wiederholen) ruft auf dem Main-Thread nur `requestFrameCapture` auf (setzt eine Anforderung, kein Warten – deutlich unter 2 ms). Der Render-Thread liest nach dem nächsten Frame das fertige Bild aus dem Dokument (flächengemittelt verkleinert, nie die Oberfläche) in eine kleine Schlange (6 Bilder, älteste fallen weg); mehrere Anforderungen vor einem Frame ergeben ein Bild. Ein eigener Thread „Zeitraffer" holt die Bilder ab, passt sie mittig in die Videogröße ein (Leinwand in 1920×1080, 2560×1440 bzw. 3840×2160, Kanten auf Vielfache von 16) und kodiert mit MediaCodec H.264 (YUV-Eingabe, Bild n = n/30 s, ohne B-Frames, rund 4 Bit je Bildpunkt und Sekunde). Je 300 Bilder ein MP4-Stück unter `timelapse/` der Leinwand samt `meta.json` (Stücke, Bildzahlen, Größe, Auflösung, an/aus); beim Verlassen der App wird das laufende Stück abgeschlossen, nie fertig gewordene Dateien werden beim nächsten Öffnen entfernt. Aktionen › Video: Bildzahl und Dauer, „Zeitraffer-Wiedergabe" (Stücke zusammengefügt, Vollbild mit Abspielen/Pause und Scrubben über eine Leiste), „Exportieren – volle Länge" (Stücke ohne Neukodieren aneinandergehängt) und „– 30 Sekunden" (900 gleichmäßig verteilte Bilder inklusive erstem und letztem, neu kodiert) jeweils ins Teilen-Menü, Schalter „Zeitraffer aufnehmen", Auflösung (nur vor dem ersten Bild, damit die Stücke zusammenpassen). Offen: HEVC, Wasserzeichen/Signatur aus dem Künstlerprofil, Pinch in der Wiedergabe, Auflösung bei der Leinwand-Erstellung wählen.

## 8. 3D-Malen (Phase 3)
- Import `.obj` (mit UV), `.usdz` (über Konvertierung, optional), `.glb/.gltf` (Android-freundlich, empfohlen)
- Ansicht: Orbit/Pan/Zoom mit Gesten; Malen projiziert auf UV-Texturen (Raycast auf Mesh → UV → Dab in Textur-Raum)
- Ebenen pro Material/Texturset; Material-Kanäle: Farbe (Albedo), Metallisch, Rauheit (siehe Spec 03 §3.12)
- Lichtstudio: Umgebungslicht, bis 4 Lichtquellen (Farbe, Helligkeit, Position), Umgebungs-HDRI
- „Masken auf Netz anwenden" (Mesh-Selection) für sauberes Malen pro Netz
- Export: `.obj` + Texturen, `.glb`, Animation als Video (Drehteller)
- Renderer: Filament (Google, Apache-2.0) oder eigener PBR-Renderer im Vulkan-Kern

> **Stand M3-TL-07:** Import aus der Galerie (Importieren oder Teilen an die App): GLB, glTF (Buffer und Bilder als data-URI oder relativ), OBJ mit MTL (Kd, map_Kd, Pm, Pr bzw. Ns → Rauheit) und ZIP mit Modell samt Texturen; Knoten-Transformationen (TRS/Matrix) werden angewendet, Dreiecke aus Listen, Strips und Fächern. Eine 3D-Leinwand ist eine quadratische Leinwand (2048 px, bei vielen Materialien bis 4096 px) im UV-Raum: jedes Material bekommt eine Zelle im Raster (1 % Rand), seine Textur bzw. Grundfarbe wird dort hineingebacken (eine Ebene), die UVs werden in die Zelle umgerechnet; das Netz liegt als `model.bin` bei der Leinwand, Szene (Lichter, Umgebung, Belichtung, Kamera, Mit dem Finger malen) im Manifest (`scene3D`). Renderer im Native-Kern (eigener, kein Filament): beleuchteter Mesh-Shader für GLES und Vulkan mit Tiefenpuffer, Albedo aus den fertigen Tiles (nur neu, wenn sich die Leinwand geändert hat), Metallisch/Rauheit je Material, bis zu 4 gerichtete Lichter, Umgebung als Himmel/Horizont/Boden-Verlauf (Studio, Tageslicht, Abendrot, Nacht, Neutral), optional als Hintergrund, Belichtung 0–500 %. **Malen:** jeder Eingabepunkt wird im Kern per Strahltest (BVH, Möller–Trumbore) auf das Netz abgebildet, die UV-Koordinate ergibt den Leinwandpunkt; daneben oder bei einem Sprung über eine Naht (> 8 % der langen Kante) endet der Strich und setzt neu an. Gesten: Stift malt; ein Finger dreht (eine Höhe = 180°), zwei verschieben und zoomen (Zusammenziehen schnell = einpassen), Tippen wählt einen Teil (blinkt dreimal, Malen nur dort; erneut oder daneben = ganzes Modell); mit „Mit dem Finger malen" malt ein Finger und zwei drehen. Aktionen › 3D (nur bei 3D-Leinwänden): Lichtstudio, 3D-Ansicht (aus = flache Textur), Mit dem Finger malen, Ansicht zurücksetzen. Lichtstudio: Lichter wählen, hinzufügen, duplizieren, löschen; Farbton, Sättigung, Intensität 0–400 %, Richtung und Höhe als Regler oder durch Ziehen auf der Kugel; Umgebung, Umgebung zeigen, Belichtung; Zurücksetzen. Pipette und Füllen treffen über den Strahltest den Punkt auf der Textur; Auswahl, Transformieren, Anpassungen, Zuschneiden, Text und Zeichenhilfe schalten für die Dauer auf die flache Textur. Teilen › 3D: GLB (Textur eingebettet), OBJ als ZIP (OBJ, MTL, PNG), Bild der Ansicht (PNG), Rundumansicht als GIF oder MP4 (96 Bilder, 24 fps, bis 720 px), Textur (PNG). **Abweichungen:** prozedurale Umgebungen statt HDRIs; kein USDZ; Ordner mit Texturen nur als ZIP (die Dateiauswahl liefert keine Ordner); wiederholte UVs werden je Dreieck in eine Kachel geschoben, fehlende UVs je Dreieck abgewickelt. Offen: Material-Kanäle Metallisch/Rauheit malen und Material-Ebenen je Textursatz, Durch Netz malen, 3D-Transformieren eingefügter Bilder, Drehteller-Einstellungen (Schwingen, Dauer, Easing, 1080p/4K), Textur-Export einzelner Kanäle (AO, Normal …).

## 9. Externe Bildschirme / Präsentation
- Bei angeschlossenem Display (Samsung DeX, USB-C): Projekt-Leinwand zeigt nur das Kunstwerk ohne UI (Android `Presentation` API)

> **Stand M3-UI-05:** Solange die Leinwand offen ist, zeigt das erste Präsentations-Display, das nicht das eigene ist (USB-C/HDMI, Miracast, DeX-Monitor), das fertige Bild in voller Display-Auflösung (lange Kante, höchstens Leinwandgröße), eingepasst auf Schwarz, ohne Oberfläche, Zoom oder Drehung; der Bildschirm bleibt dabei an. Anschließen und Trennen werden verfolgt, in der Galerie und im Hintergrund ist nichts zu sehen. Das Bild kommt aus derselben Gesamtansicht wie das Referenzfenster (bei beiden gilt die größere Seite) und wird nach jedem Rückgängig-Schritt und jeder Dokumentänderung (Sichtbarkeit, Deckkraft …) neu angefordert, nicht während eines Strichs: das Zurücklesen der ganzen Leinwand auf dem Render-Thread verzögerte im Emulator die Eingabe sonst von im Mittel 33 auf 127 ms. Ein- und ausschalten über Aktionen › Einstellungen › Projekt-Leinwand (Standard an) oder die QuickMenu-Aktion gleichen Namens (Gruppe Ansicht). Geprüft mit einem virtuellen Präsentations-Display im Gerätetest und einem Overlay-Display im Emulator; an echter Hardware (DeX, USB-C-Monitor) noch nicht.

## 10. Akzeptanzkriterien
- [x] Alle Zeichenhilfen + Assistiertes Zeichnen (offen: Horizont ziehen, Symmetrie beim Wischen)
- [ ] QuickShape-Erkennungsrate ≥ 95 % auf Testkorpus (200 handgezeichnete Formen) – synthetischer Korpus (204 Formen) erfüllt, echte Handzeichnungen offen
- [x] Animationsexport GIF/MP4 korrekt inkl. Haltedauer (Gerätetest: GIF-Verzögerungen und MP4-Bildzahl bei gehaltenem Frame)
- [x] Zeitraffer-Aufnahme kostet < 2 ms pro Commit auf dem UI-Thread (Rest asynchron): nur eine Anforderung ohne Warten; Lesen, Kopieren und Kodieren laufen auf Render- bzw. Zeitraffer-Thread
- [x] Textebenen mit RTL- und CJK-Text korrekt (Gerätetest: Arabisch rechts-nach-links, Kanji/Kana gesetzt)

## 11. Seitenassistent (Page Assist) – neu aus Handbuch

Siehe referenz/R04 §5.
- Aktionen > Leinwand > Seitenassistent oder QuickMenu; jede Ebene/Gruppe = eine Seite; Zeitleiste wie Animationsassistent
- Einzelner PDF-Import aus der Galerie öffnet automatisch im Seitenassistenten
- Neue Seite rechts neben aktueller; Seitenoptionen Duplizieren, Löschen, **Hintergrund** (nur ganz links, max. eine)
- QuickMenu: Seitenassistent, Nächste Seite (legt am Ende neue an), Vorherige Seite
- Export als mehrseitiges PDF

**Akzeptanzkriterien:** [x] 100-seitiges PDF importieren und flüssig blättern · [x] Hintergrundseite liegt unter allen Seiten · [x] Export-PDF mit korrekter Seitenreihenfolge

> **Stand M2-TL-08:** Seiten sind die Ebenen und Gruppen der obersten Stufe (unten = links); die aktuelle Seite ist die, in der die aktive Ebene liegt. Der Seitenassistent gehört zur Ansicht (gespeichert mit der Leinwand, kein Rückgängig-Schritt), Hintergrundseite und Reihenfolge sind Inhalt mit eigenen Schritten („Neue Seite", „Seite verschieben", „Hintergrundseite"). Ausgeblendete Seiten gehen als unsichtbar an den Kern, daher zeigen auch Teilen (PNG, JPEG …) und das Galerie-Vorschaubild die aktuelle Seite samt Hintergrund. Zeitleiste unten: Vorschaubild je Seite, aktuelle blau unterstrichen, Tippen wählt, Wischen blättert, „+" legt rechts daneben eine an; erneutes Tippen öffnet Duplizieren, Löschen, Hintergrund (nur ganz links, höchstens eine) sowie Nach links/rechts – die Hintergrundseite bleibt ganz links. Eine neue Ebene im Ebenen-Panel entsteht über der aktiven, in der obersten Stufe also als neue Seite; Ziehen in der obersten Stufe ordnet Seiten um. PDF-Import aus der Galerie: alle Seiten, Start auf Seite 1, bis 200 Seiten; reicht der Speicher nicht für alle in voller Auflösung (144 dpi), werden sie gleichmäßig kleiner (mindestens 512 px lange Kante). Teilen › Ebenen › PDF schreibt je Seite das fertige Bild mit Hintergrundseite darunter, die Hintergrundseite selbst wird keine eigene Seite; geprüft mit 100 Seiten (gut 10 s im Emulator) und erneutem Import. Ziehen von Seiten direkt in der Zeitleiste fehlt noch (dort: Nach links/rechts).

## Ergänzungen aus dem Handbuch (siehe referenz/R04)
- [ ] Zeichenhilfe-Editor zoomt auf das ganze Bild; Abbrechen/Fertig; erste Hilfe einer Leinwand = 2D-Raster, danach zuletzt genutzte
- [ ] Perspektive: Fluchtpunkte per Tippen (max. 3), Horizontlinie ziehbar
- [ ] Symmetrie: Standard Vertikal; Assistiertes Zeichnen bei Symmetrie standardmäßig an
- [ ] Zeichenassistent wirkt auch abseits der Linien; Ebenen-Label „Unterstützt"
- [ ] Text: **Texteingabe-Begleiter** (Doppeltipp); Vektortext darf über den Rand ragen; ohne Rasterisieren erlaubt: verschieben, gleichmäßig transformieren, Deckkraft, Maske, Clipping, Gruppieren; Großbuchstaben umkehrbar; Kontur; vertikal
- [ ] Mitgelieferte Schriften nur OFL/Apache (Ziel ~26, inkl. Arabisch, Devanagari, CJK, Thai)
- [x] Animation: Zwiebelhaut beim ersten Öffnen an; Stopp durch Tippen auf Leinwand/Zeitleiste
- [ ] Zeitraffer: Standard an, 1080p „Gut"; Auflösung nur vor Projektbeginn änderbar; Pausieren mit Dialog **Löschen / Nicht löschen**; Wiedergabe 30 fps mit Laufzeitanzeige; private Ebenen fehlen im Export
- [ ] Referenz-Begleiter: Fenster-UI per Tippen ausblenden; Pipette im Leinwand-Modus
- [ ] 3D: Textursätze, Netzauswahl (Tippen; Modify + Tippen = alle), Material-Ebenen (Farbe, Rauheit, Metallisch), Basisebene, Durch Netz malen, 2D-Textur zeigen, 3D-Transformieren (Automatisch, Erweitert mit Steuerring, Projektion beidseitig/Tiefe), Lichtstudio (bis 4 Lichter, Umgebung mit Belichtung 0–500 %, eigene CC0-HDRIs), Drehteller-Export (Drehen/Schwingen, Dauer, Zoomdistanz, Easing; MP4 720p/1080p/4K/Quadrat), Textur-Export (AO, Farbe, Metallisch, Normal, Rauheit)
- [ ] 3D-Import: OBJ (auch Ordner mit Texturen), glTF/GLB; USDZ optional
