# R01 – Referenz: Oberfläche, Gesten, Galerie, Aktionen

> **Was ist das?** Eine detaillierte, in eigenen Worten verfasste Beschreibung des Verhaltens des Referenzprodukts (Procreate 5.4) auf Grundlage des offiziellen Handbuchs (help.procreate.com/procreate/handbook, abgerufen 2026-10-31).
> **Wie nutzen?** Die Referenz beschreibt das **Original**. Was wir bauen, legen die `specs/` fest. Weicht eine Spec bewusst ab, steht das dort. Jeder Abschnitt hat einen Hinweis **→ Android**, wenn eine Anpassung nötig ist.
> Keine Texte, Icons oder Bilder aus dem Handbuch übernehmen.

---

## 1. Oberfläche (Handbuch: Interface)

### 1.1 Drei Zonen
| Zone | Lage | Inhalt |
|---|---|---|
| Malwerkzeuge | oben rechts | Malen, Wischen, Radieren, Ebenen, Farbe |
| Bearbeitungswerkzeuge | oben links | Galerie, Aktionen, Anpassungen, Auswahl, Transformieren |
| Seitenleiste | links (umschaltbar nach rechts) | Größe, Modify-Button, Deckkraft, Undo, Redo |

### 1.2 Seitenleiste im Detail
- **Größen-Slider (oben):** nach oben = größer, nach unten = kleiner. **Tippen auf eine Stelle springt direkt zu diesem Wert.**
- **Feinsteuerung:** Slider halten, seitlich vom Slider wegziehen, dann bei gehaltenem Finger hoch/runter → kleinere Schritte (je weiter weg, desto feiner).
- **Modify-Button (Quadrat):**
  - Tippen öffnet die Pipette; über Farbe gleiten und loslassen = Farbe übernehmen.
  - Modify halten + auf Leinwand tippen = Farbe an dieser Stelle aufnehmen.
  - Über Gestensteuerung auf andere Werkzeuge umbelegbar.
- **Deckkraft-Slider (unten):** transparent ↔ deckend, Feinsteuerung identisch.
- **Undo (oberer Pfeil) / Redo (unterer Pfeil):** Tippen = ein Schritt; Banner oben nennt die betroffene Aktion; **Historie bis 250 Aktionen**; Halten = schnelles Wiederholen.
- **Verschiebbar:** Vom Bildschirmrand über den Modify-Button ziehen → Leiste „herausgezogen", dann hoch/runter verschieben und loslassen. Funktioniert links wie rechts.
- **Seitenleiste ausblendbar:** Einstellung „Größe & Deckkraft Seitenleiste" an/aus.

### 1.3 Anpassbare Oberfläche
- **Dunkel (Standard, anthrazit, kontrastarm) / Hell (kontrastreicher)**
- **Rechtshändige Oberfläche:** Seitenleiste rechts
- **Pinselcursor:** Umriss der Pinselform bei Berührung
- **Vollbild:** 4-Finger-Tipp; zurück per erneutem 4-Finger-Tipp **oder Tippen auf den Vollbild-Indikator oben links**. Im Vollbild bleiben Gesten aktiv.
- **Projekt-Leinwand:** Nur die Leinwand im Vollbild auf zweitem Display, ohne UI, ohne Zoom.
  → Android: `Presentation`-API / Samsung DeX / USB-C-Display.

## 2. Gesten (Handbuch: Gestures)

| Geste | Wirkung |
|---|---|
| Berühren | Malen / Wischen / Radieren je nach aktivem Werkzeug |
| Pinch | Zoom (auseinander = hinein) |
| Pinch + Drehen | Leinwand drehen (abschaltbar: „Mit Pinch-Zoom drehen", Standard an) |
| Schnelles Pinch | An Bildschirm anpassen |
| 2-Finger-Tipp | Rückgängig; Halten = schnelles Undo (bis 250) |
| 3-Finger-Tipp | Wiederholen; Halten = schnelles Redo |
| 3-Finger hin und her schrubben | Ebene leeren |
| 3-Finger nach unten wischen | Kopieren-&-Einfügen-Menü |
| 4-Finger-Tipp | Vollbild umschalten |
| Zeichnen + halten | QuickShape; zweiter Finger tippen = perfekte Form |
| Slider vom Rand wegziehen | Feinsteuerung |
| Hover + Pinch | Pinselgröße (wenn aktiviert, Stift mit Hover nötig) |
| Hover + Finger gleiten | Pinseldeckkraft |

**Ebenengesten:** zwei Ebenen zusammen-pinchen = zusammenführen · Tippen = primär · Wischen rechts = sekundär · 2-Finger-Tipp = Deckkraft · 2-Finger-Wischen rechts = Alpha-Lock · 2-Finger-Halten = Inhalt auswählen.

## 3. Barrierefreiheit (Handbuch: Accessibility)

- **Einzelfinger-Begleiter:** kleines schwebendes Fenster mit Undo, Redo, Zoom, Verschieben **und Drehen**, Einpassen. Einschalten in den Einstellungen.
- **Screenreader:** Während VoiceOver aktiv ist, kann nicht gezeichnet werden. → Android: TalkBack-Unterstützung aller Menüs; Leinwand meldet sich als „Zeichenfläche, nicht mit Screenreader bedienbar".
- **Große Schrift (Dynamic Type):** Menüs skalieren mit. Ab sehr großen Stufen (≥ 66 % des Reglers) zeigt langes Drücken auf kleine Buttons ein großes Popup mit Icon + Name. → Android: `fontScale` ≥ 1,5 analog.
- **Farbkarten:** Palette mit großen Feldern + Farbnamen.
- **Farbbeschreibung:** Banner mit Farbnamen, wenn die aktive Farbe per Pipette/Palette wechselt (Einstellung).
- **Feedback-Töne:** Ton bei korrekter/falscher Eingabe (Einstellung).
- **Tipp-Assistenz (Erste Berührung):** Für Tremor – nur die erste Berührung zählt, weitere werden ignoriert.
- **Globale Strichstabilisierung** (Aktionen > Einstellungen > Druck und Glättung):
  - *Stabilisierung* (%): mittelt die Bewegung; schneller = stärker geglättet.
  - *Bewegungsfilterung* (%): schneidet Ausreißer ab statt zur Mittellinie zu ziehen; geschwindigkeitsunabhängig.
  - *Ausdruck* (%): nur bei Bewegungsfilterung; bringt Lebendigkeit zurück; wirkt weniger bei hoher Filterung.
  - **Spitzen-Anbindung** (Standard **an**): an = Strich beginnt exakt an der Stiftspitze; aus = Startpunkt wird aus mehreren Anfangspunkten gemittelt.

## 4. Stift (Handbuch: Apple Pencil)

- Kein Koppeln in der App nötig.
- Standardpinsel reagieren auf Druck und Neigung; Pencil Pro zusätzlich **Drücken (Squeeze)** und **Drehung um die Achse (Barrel Roll)**.
- **Doppeltipp** (Systemoptionen): Werkzeug ↔ Radierer (Standard), Werkzeug ↔ zuletzt verwendet, Farbpalette, Aus. In der App belegbar mit: Zeichenassistent umschalten, Pipette, QuickShape, QuickMenu, Vollbild, Ebene leeren, Kopieren-&-Einfügen-Menü.
- **Druckkurve** der App (siehe §8.2).
- **Handschrift in Textfeldern (Scribble):** in Ebenennamen, Zahlenfeldern des Pinselstudios, Text. → Android: Stylus-Handschrift (`HandwritingInitiator`, Android 14+) in allen Textfeldern aktivieren.
- **Hover:** Pinselcursor über der Leinwand zeigt Größe, Form, Textur, Neigung, Azimut; in Malen/Wischen/Radieren; Hover-Gesten für Größe/Deckkraft.
- **Squeeze-Belegung:** QuickShape, QuickMenu, Ebenenauswahl, Pipette. Sind alle aus, greift das Systemverhalten (Werkzeugpalette → öffnet QuickMenu, Radierer, Zuletzt, Farbpanel, Pinselbibliothek).
- **Barrel Roll** wirkt auf: Strichpfad > Jitter, Form > Eingabestil, Nassmischung > Angriff, Farbdynamik > Farbe bei Drehung, Stift > Drehung.
- **Verflüssigen drehen mit Barrel Roll** (Einstellung „Verflüssigen mit Stift drehen").

→ Android: Doppeltipp/Squeeze gibt es nicht standardisiert. Abbildung auf **Stift-Seitentaste 1/2** (`BUTTON_STYLUS_PRIMARY/SECONDARY`), S-Pen-Air-Actions (Samsung SDK, optional) und Stift-Radierer-Ende (`TOOL_TYPE_ERASER`). Jede Squeeze-/Doppeltipp-Option wird als Belegung für die Seitentasten angeboten.

## 5. Tastaturkürzel (Handbuch: Keyboard Shortcuts)

→ Android: Mapping ⌘ → **Strg**, ⌥ → **Alt**. Systemfensterkürzel (Globe-Taste, Slide Over, Fensteranordnung) entfallen. Kürzel-Übersicht beim Halten von **Meta** bzw. über „Tastenkürzel" im Hilfe-Menü (Android `KeyboardShortcutGroup`, `onProvideKeyboardShortcuts`).

| Kürzel (Android) | Aktion |
|---|---|
| Strg + , | Einstellungen |
| Strg + K | Aktionen-Menü |
| Strg + Z / Strg + Umschalt + Z | Rückgängig / Wiederholen |
| Strg + X / C / V | Ausschneiden / Kopieren / Einfügen (Ebene oder Auswahl) |
| Strg + A | Alles Sichtbare kopieren |
| Strg + J | Ebene/Auswahl auf neue Ebene darüber duplizieren |
| Strg + D | Auswahl aufheben |
| Strg + Rücktaste | Ebene bzw. Auswahl leeren |
| X | Aktuelle ↔ vorherige Farbe |
| B | Malen (erneut: Pinselbibliothek) |
| E | Radieren (erneut: Pinselbibliothek) |
| [ / ] | Pinselgröße −/+ 5 % |
| Strg + [ / ] | −/+ 1 % |
| Umschalt + [ / ] | −/+ 10 % |
| Strg + U | Farbton, Sättigung, Helligkeit |
| Strg + B | Farbbalance |
| S | Auswahl |
| V | Transformieren |
| Pfeiltasten (in Transformieren) | 1 px verschieben |
| L | Ebenen |
| C | Farben |
| Alt (bzw. M) | Modify-Button |
| Leertaste | QuickMenu |
| Strg + 0 | Vollbild in der App |
| Strg + ; | Perspektivhilfe ein/aus |

## 6. Kopieren-&-Einfügen-Menü
- 3 Finger nach unten; sechs Optionen, mit Nummern 1–6 daneben (auch per Zifferntaste wählbar → Android: Tasten 1–6).
- **Ausschneiden** (in System-Zwischenablage) · **Kopieren** (eine Ebene/Auswahl) · **Alles kopieren** (alle sichtbaren Ebenen, flach) · **Duplizieren** (Ebene/Auswahl auf neue Ebene) · **Ausschneiden & Einfügen** (auf neue Ebene verschieben) · **Einfügen** (auch in andere Leinwände/Apps).

## 7. QuickMenu
- Radiales Menü, **6 Buttons**, Auslöser frei wählbar; **standardmäßig nicht aktiviert**.
- Bedienung: Tippen öffnet, bleibt offen bis Auswahl; oder Halten-Ziehen-Loslassen (wird mit Übung zum Flick).
- Schließen: daneben tippen, malen, Option wählen oder erneut Squeeze.
- **Standardbelegung (im Uhrzeigersinn ab oben):** Neue Ebene, Horizontal spiegeln, Kopieren, Nach unten zusammenführen, Ebene leeren, Vertikal spiegeln.
- Button halten → „Aktion festlegen".
- **Aktionskatalog (59):**
  - Hilfen: Sichtbarkeit 2D-Raster/Isometrisch/Perspektive/Symmetrie, Zeichenassistent, QuickShape an/aus, Animationsassistent, Seitenassistent
  - Ansicht: Tatsächliche Größe, An Bildschirm anpassen, Vollbild, Projekt-Leinwand, Referenz, Dynamische Pinselskalierung, Einzelfinger-Verschieben, Einzelfinger-Zoom
  - Werkzeuge: Malen, Radieren, Wischen, Pipette, **Umfärben (Recolor)**, Auswahl, Transformieren, Verflüssigen, Klonen, Anpassungen (eine bestimmte oder das Menü)
  - Pinsel/Farbe: Pinsel wählen, Vorheriger Pinsel, Vorherige Farbe, Farbpanel öffnen
  - Ebenen: Neu, Duplizieren, Löschen, Leeren, Füllen, Nach unten zusammenführen, Ebeneninhalt auswählen, **Ebenenauswahl** (oberste Ebene unter Menümitte), Sichtbarkeit, **Solo-Sichtbarkeit** (halten), Ebenendeckkraft, Alpha-Lock, Ebenenpanel
  - Zwischenablage: Kopieren, Leinwand kopieren, Ausschneiden, Einfügen (auf neue Ebene), Zwischenablage-Menü
  - Verlauf/Text: Rückgängig, Wiederholen, Text hinzufügen
  - Animation: Nächster Frame (fügt am Ende neuen hinzu), Vorheriger Frame, Zwiebelhaut
  - QuickShape-Strich: letzten Strich nachträglich per QuickShape umwandeln
  - Keine Aktion (leerer Slot)
- **Profile:** unbegrenzt; Mitte („QuickMenu 1") antippen → Profilliste; `+` = neues Profil (alle Slots leer); Titel doppeltippen = umbenennen.

## 8. Aktionen-Menü (Schraubenschlüssel)

Tabs: **Hinzufügen · Leinwand · Teilen · Video · Einstellungen · Hilfe** (bei 3D-Dateien zusätzlich **3D**).

### 8.1 Hinzufügen
- **Datei einfügen** (PNG, JPEG, PSD – PSD wird **flach** eingefügt; Ebenen nur über Galerie-Import)
- **Foto einfügen** (aus Fotos)
- **Foto aufnehmen** (Kamera)
- **Private Ebenen:** Bei jeder der drei Einfüge-Optionen sowie bei „Einfügen" → nach links wischen → „privat …". Private Ebenen erscheinen **nicht** im Galerie-Vorschaubild und **nicht** im Zeitraffer-Export, sind sonst normale Ebenen, im Panel als „Privat" markiert. Ebenen-PSDs können nicht privat eingefügt werden.
- **Text hinzufügen** (Vektortextfeld, siehe R05)
- **Ausschneiden · Kopieren · Leinwand kopieren · Einfügen**

### 8.2 Einstellungen (Prefs)
**Darstellung**
- Helle Oberfläche · Rechtshändige Oberfläche
- **Pinselskalierung:** relativ zur Leinwand (Standard) oder relativ zum Bildschirm (Pinsel behält Bildschirmgröße beim Zoomen) = „Dynamische Pinselskalierung"
- Projekt-Leinwand · Pinselcursor
- **Erweiterter Cursor:** Sichtbarkeit (beim Hovern / beim Malen / beides); Umrissstil (Hoher Kontrast = graustufig adaptiv / Aktive Farbe / Pro Pinsel)
- **Pinsel in Cloud speichern** (iCloud) mit Migration „alle / nur neue / abbrechen" → Android: optional später; MVP lokal.
- **Schnelles-Rückgängig-Verzögerung:** 0 – 1,5 s
- **Sichtbarkeit Auswahlmaske:** Slider, live
- **Größe-&-Deckkraft-Seitenleiste** an/aus

**Druck und Glättung**
- Stabilisierung, Bewegungsfilterung, Ausdruck, Spitzen-Anbindung (§3)
- **Druckkurve:** Standard diagonal; ziehen = glatte Kurve; tippen = Punkt (max. **6 Griffe**); Griff antippen → Löschen/Zurücksetzen; links = leichterer Druck reicht; hoch = höheres Maximum
- **Alles zurücksetzen**

**Gestensteuerung** – Kategorien:
| Kategorie | Bedeutung |
|---|---|
| Wischen | Striche mit gewähltem Auslöser wischen immer |
| Radieren | Striche mit gewähltem Auslöser radieren immer |
| Assistiertes Zeichnen | Zeichenassistent der Ebene umschalten bzw. Striche mit Auslöser rasten an Hilfe ein |
| Pipette | erscheint am letzten Strich, Farbe beim Loslassen |
| QuickShape | Standard „Zeichnen und halten"; andere Auslöser wirken auf letzten Strich; Squeeze 1× = Form, 2× = perfekte Form |
| QuickMenu | standardmäßig aus |
| Vollbild | erste vier Auslöser + **Automatisches Vollbild** (UI beim Malen ausblenden, nach Verzögerung wieder zeigen) |
| Ebene leeren | Standard Schrubben, rückgängig machbar |
| Kopieren & Einfügen | Auslöser für das Menü |
| Ebenenauswahl | Ebene unter Finger/Stift auswählen; bei Überlappung Popup mit Auswahl |
| Hover | Größe per Pinch, Deckkraft per Gleiten |
| Allgemein | Berührungsaktionen deaktivieren (Finger nur Gesten), Undo/Redo-Tipps deaktivieren, Mit Pinch-Zoom drehen (Standard an), 3D-Malen mit Finger (Drehen dann mit Modify), Verflüssigen mit Stift drehen |

Regeln: Mehrere Auslöser pro Funktion erlaubt, ein Auslöser nur für eine Funktion (Konflikt = gelbes Warnsymbol). Halte-Auslöser haben Verzögerungsregler. Wird der Stift-Auslöser in drei Mal-Kategorien gesetzt, überschreibt er die Stift-Werkzeugwahl. Eingebautes **Gesten-Glossar** (Tippen, Berühren+Halten, Zeichnen+Halten, Schrubben, 3-Finger-Wischen, 4-Finger-Tipp).

### 8.3 Hilfe
- Hilfe-Center, Team kontaktieren, Community, Einsteiger-Videos
- Pinsel-Upgrade wiederholen / Backup entfernen / Fehlerbericht senden (Migrationswerkzeuge – für uns: **Datenmigration zwischen Formatversionen**, gleiches Muster)
- **3D-Modellpaket herunterladen**
- **Erweiterte Einstellungen** (im Original Systemeinstellungen; → Android: eigener Bildschirm in der App):
  - Berechtigungen (Fotos, Kamera, Bluetooth, Speicher)
  - **Sprache** (19 Sprachen im Original)
  - **Leinwand-Ausrichtung merken** (pro Leinwand)
  - **Leinwand innerhalb der Oberfläche einpassen** (Leinwand liegt zwischen den Leisten statt darunter)
  - **Zeitraffer deaktivieren** (global)
  - **Vereinfachtes Rückgängig** (Standard an): Undo springt über Einzelschritte innerhalb eines Modus (z. B. Transformation) als Block; aus = jeder Schritt einzeln
  - **Maximale Geschwindigkeitsdistanz:** Strecke, ab der Geschwindigkeit als 100 % gilt (für Geschwindigkeitsdynamik)
  - **Drag-&-Drop-Export:** bevorzugtes Dateiformat (für Dateien) / Bildformat (für Fotos)

### 8.4 Widget
- Startbildschirm-Widget zeigt das zuletzt bearbeitete Kunstwerk; Tippen öffnet es direkt. → Android: Glance-App-Widget.

> **Stand M3-UI-07:** Umgesetzt als Glance-Widget „Zuletzt bearbeitet" (Spec 01 Ergänzungen).

## 9. Galerie

### 9.1 Erstellen
- `+` → Vorlagenliste: Bildschirmgröße, Quadrat, 4K, A4, 4×6 Foto, US-Papier (+ FacePaint-Vorlage). Wischen links auf Vorlage = Bearbeiten/Löschen; Bearbeiten zeigt max. Ebenen.
- **Eigene Leinwand:** Name (Standard „Unbenannte Leinwand"), Breite/Höhe/DPI per Ziffernblock, Einheiten mm/cm/in/px.
- **Farbprofil:** RGB (Bildschirm) oder CMYK (Druck); **17 vorinstallierte Profile**; Standards **Display P3** bzw. **Generic CMYK**; eigene Profile importierbar (ICC).
- **Zeitraffer-Einstellungen** pro Leinwand: 1080p … 4K; Qualität Niedrig … Verlustfrei; **HEVC** (Alphakanal möglich, kleiner; nicht überall abspielbar). Transparenter Zeitraffer nur mit sRGB-Profil + HEVC.
- **Leinwandeigenschaften:** Hintergrundfarbe, Hintergrund ausgeblendet.
- **Grenzen:** 1 × 1 px bis 16K pro Seite (geräteabhängig); max. Ebenen abhängig von Größe.

### 9.2 Vorschau
- Pinch auf Kachel = Vollbildvorschau, Pinch zu = schließen; Tippen = Navigationspfeile; Tippen auf linken/rechten Rand = blättern; Wischen = blättern; Doppeltipp = Leinwand öffnen.
- **Hover-Vorschau:** Stift über Kachel spielt den **Zeitraffer**, bei Animationen die **Animation**, bei 3D ein **Drehteller** ab.

> **Stand M3-UI-07:** Hover-Vorschau umgesetzt (auch mit Maus), Einzelheiten in Spec 01 Ergänzungen; die Vollbildvorschau fehlt noch.
- Vorschau aus Auswahlmodus = nur ausgewählte Werke.

### 9.3 Organisieren
- Wischen links: Teilen, Duplizieren, Löschen (**endgültig, nicht rückgängig**).
- Auswählen: blaues Häkchen; leichtes Darüberwischen wählt mehrere; Leiste: Stapeln, Vorschau, Teilen, Duplizieren, Löschen.
- Halten + Ziehen = umsortieren; ausgewählte Elemente bewegen sich gemeinsam; während des Haltens weitere Kacheln antippen = mitnehmen.
- 2-Finger-Drehen auf Kachel = Vorschaubild drehen.
- Titel antippen = umbenennen (Standard „Unbenanntes Kunstwerk").
- **Stacks:** per Auswahl + „Stapeln" oder Kachel auf Kachel ziehen (Ziel wird blau). In bestehenden Stack: länger halten bis der Stack **zweimal blau blinkt**, dann öffnet er sich. Herausnehmen: im Stack Elemente aufnehmen und mit zweitem Finger auf den Zurück-Button „‹ Stack" tippen, oder auf den Button ziehen. Stack-Name Standard „Stack".

### 9.4 Import & Teilen
- **Importieren** (Dateien), **Foto** (Fotos), Drag & Drop aus Dateien/Fotos (mehrere einsammeln durch Antippen).
- **PDF-Import:** jede Seite eine Ebene, Zeitleiste unten (Seitenassistent); Vektoren/Text werden gerastert; weiße Seitenhintergründe werden transparent.
- Teilen einzeln (Wischen) oder mehrfach (Auswahl); Drag & Drop in andere Apps (Zielapp bestimmt Format, sonst Standard aus Erweiterten Einstellungen).

### 9.5 Dateitypen
| Format | Import | Export | Bemerkung |
|---|---|---|---|
| Eigenes Format | ✓ | ✓ | alle Ebenen, Masken, Effekte, Leinwandinfo, Zeitraffer |
| PSD | ✓ | ✓ | Ebenen, Namen, Deckkraft, Sichtbarkeit, Füllmethoden, Gruppen, gesperrte Ebenen; Vektor/Text werden beim Import gerastert |
| JPEG, PNG, TIFF | ✓ | ✓ | Export flach; PNG mit Transparenz |
| GIF | ✓ | ✓ | |
| PDF | ✓ | ✓ | Export Qualität Gut/Besser/Beste |
| MP4, HEVC | ✓ | ✓ | Import → Frames im Animationsassistenten (Limit = max. Ebenen) |
| HEIC | ✓ | – | |
| OBJ, USDZ | ✓ | ✓ | 3D |
| Animiertes PNG | – | ✓ | |

### 9.6 Teilen (Aktionen > Teilen)
- **Bild teilen:** Eigenes Format, PSD, PDF (Gut/Besser/Beste), JPEG (flach, verlustbehaftet), PNG (flach, verlustfrei, Transparenz), TIFF (flach).
- **Ebenen teilen** (nur sichtbare): mehrseitiges PDF (Ebene = Seite), PNG-Ordner, animiertes GIF / PNG / MP4 / HEVC (Ebene = Frame).
- **3D teilen:** Modell, Bild, Texturen.
- Kompatibilität: Neuere Dateiversion öffnet nicht in älteren App-Versionen → bei uns: Formatversion im Manifest, ältere App zeigt verständliche Meldung.

## 10. Leinwand-Tab

- **Zuschneiden & Größe ändern:** Raster-Overlay; **Drehungs-Slider**; Seite ziehen = eine Achse, Ecke = beide; Breite/Höhe-Anzeige live; Banner mit möglicher Ebenenzahl; nicht über Maximalgröße ziehbar; **Seitenverhältnis-Schloss** (Kettensymbol); Zahleneingabe; **DPI** (ändert nur physische Maße); Empfehlung Druck ≥ 300 DPI, Bildschirm 72–144 DPI; **Neu berechnen (Resample)** schaltet Schloss automatisch ein, skaliert Inhalt, bikubisch; **Einrasten** automatisch an Leinwandkanten, Mitten und Kanten des Bildinhalts.
- **Animationsassistent**, **Seitenassistent**, **Zeichenhilfe** (Schalter + Bearbeiten).
- **Referenz-Begleiter:** schwebendes Fenster (oben ziehen = verschieben, Ecke unten = Größe), Pinch/Pan im Fenster, Tippen blendet Fenster-UI aus. Modi **Leinwand** (Live-Gesamtansicht, Pipette möglich), **Bild** (Foto), **Gesicht** (FacePaint). Bei 3D: „Referenz 3D" mit drei Ansichten.
- **FacePaint:** AR-Projektion der Leinwand aufs Gesicht über Frontkamera, Hilfslinien für Augen/Nase/Mund, alle Werkzeuge nutzbar. Optionen: Foto (3-s-Timer), Video (1080p), Kamera aus (Kunst auf Hintergrund), Vollbild. → Android: ARCore Augmented Faces (optional, Phase 3).

> **Stand M3-TL-09:** Modus Gesicht im Referenz-Begleiter. Die App führt ARCore als optionale Abhängigkeit; die Verfügbarkeit wird beim Öffnen geprüft. Mit ARCore: Frontkamera als Hintergrund, jedes erkannte Gesicht als Netz (468 Punkte) mit der Leinwand als Textur (Vorschau 1024 px, aktualisiert nach jeder Änderung), Malen auf der Leinwand mit allen Werkzeugen wie gewohnt. Leiste im Fenster: „Kamera" (aus = Kunst auf der Hintergrundfarbe der Leinwand), „Foto" (3-s-Countdown, dann Teilen als PNG), „Hilfslinien" (Augen, Brauen, Nase, Mund und Gesichtsumriss als Linien auf der Leinwand, aus den Texturkoordinaten des Gesichtsnetzes; einmal gelesen und gemerkt), „Vollbild"/„Fenster". Fehlt „Google Play-Dienste für AR", bietet das Fenster die Installation an; auf Geräten ohne Unterstützung zeigt es die gespiegelte Kamera mit Hinweis. Hinweis auf Google Play-Dienste für AR und die Datenschutzerklärung von Google steht im Fenster. Neue Vorlage „Gesichtsmalerei" (2048 × 2048, 132 DPI). Noch offen: Video (1080p); auf dem Emulator ist nur der Fall ohne ARCore geprüft, der AR-Weg (Ausrichtung des Netzes, Lage der Hilfslinien) muss auf einem ARCore-Gerät geprüft werden.
- **Leinwand horizontal/vertikal spiegeln.**
- **Leinwandinformationen:**
  - Über dieses Kunstwerk: Titel, Profilbild, „Erstellt von", Signatur (zeichnen, löschen) – im Dokument gespeichert
  - Erstell-/Änderungsdatum
  - Abmessungen (px, physisch, DPI)
  - Ebenen: Maximum, verwendet, verfügbar; Anzahl Zeichenassistent-Ebenen, Clipping-Masken, Ebenenmasken, Gruppen
  - Farbprofil (änderbar unter Farben > Profile)
  - Videoeinstellungen: Länge, Qualität, Auflösung, Größe, Codec
  - Statistik: Striche gesamt, getrackte Zeit, Dateigröße

## 11. Video-Tab (Zeitraffer)
- Standardmäßig **an**, **1080p, Qualität „Gut"**; Auflösung/Qualität nur **vor** Projektbeginn änderbar; HEVC standardmäßig aus.
- **Aufnahme pausieren:** Schalter aus → Dialog **Löschen (Purge)** (alle bisherigen Videodaten, endgültig) oder **Nicht löschen** (nur pausieren).
- **Wiedergabe:** Schleife mit 30 fps, Laufzeit oben rechts, Ziehen = scrubben, Pinch/Pan während Wiedergabe, „Fertig".
- **Export:** Volle Länge oder **30 Sekunden** (Algorithmus behält wichtige Frames, meist mehr am Anfang, wo sich viel ändert).
- Private Ebenen fehlen im Export.

## 12. 3D-Tab (nur bei 3D-Dateien)
- **2D-Textur zeigen** (UV-Abwicklung, Basisebene, normal malen)
- **Durch Netz malen** (Striche gehen durch nicht ausgewählte Netze)
- **Beleuchtung bearbeiten** (Lichtstudio)
- **In AR ansehen** (auf erste erkannte Fläche, Umgebungslicht der Kamera, Teilen aus AR) → Android: ARCore / Scene Viewer.
