# 02 – Leinwand-Oberfläche & Gesten

## 1. Bildschirmaufbau (Leinwand geöffnet)

```
┌───────────────────────────────────────────────────────────────┐
│ Galerie  🔧Aktionen  ✨Anpassungen  ⬚Auswahl  ➚Transform │ 🖌 ☁ ⌫ ▤ ● │
├──┬────────────────────────────────────────────────────────────┤
│▮ │                                                            │
│▮ │ Größe                                                      │
│▯ │                                                            │
│□ │ Modify-Button                    LEINWAND                  │
│▮ │                                                            │
│▯ │ Deckkraft                                                  │
│↶ │                                                            │
│↷ │                                                            │
└──┴────────────────────────────────────────────────────────────┘
```

### 1.1 Obere Leiste links (Fortgeschrittene Funktionen)
| Element | Funktion | Spec |
|---|---|---|
| Galerie | Speichern & zurück zur Galerie | 01 |
| Aktionen (Schraubenschlüssel) | Hinzufügen, Leinwand, Teilen, Video, Einstellungen, Hilfe | §4 |
| Anpassungen (Zauberstab) | Filter | 07 |
| Auswahl (S-Band) | Auswahlwerkzeuge | 06 |
| Transformieren (Pfeil) | Transformationen | 06 |

### 1.2 Obere Leiste rechts (Malwerkzeuge)
| Element | Funktion | Tipp | Lange drücken / zweites Tippen |
|---|---|---|---|
| Malen (Pinsel) | Malwerkzeug aktiv | Pinselbibliothek | – |
| Wischen (Finger) | Verwischen mit Pinsel | Pinselbibliothek | – |
| Radieren | Radierer mit Pinsel | Pinselbibliothek | – |
| Ebenen | Ebenen-Panel | – | – |
| Farbe (Kreis mit aktueller Farbe) | Farbpanel | – | Lange drücken = vorherige Farbe |

Lange drücken auf Wischen/Radieren → „Mit aktuellem Pinsel" übernehmen.

### 1.3 Seitenleiste (links, wahlweise rechts in Einstellungen)
- **Pinselgröße-Slider** (oben), **Deckkraft-Slider** (unten)
- Dazwischen **Modify-Button** (Quadrat): Halten = temporäre Pipette (konfigurierbar)
- **Undo-** und **Redo-Pfeil**; Halten = schnelles Wiederholen
- Slider: Ziehen ändert Wert, Vorschau-Dab-Bubble neben Slider zeigt Größe/Deckkraft in %
- Pinselgröße-Slider: „Feinjustierung" durch horizontales Wegziehen beim Ziehen (je weiter weg, desto feiner)
- Seitenleiste vertikal verschiebbar (Ziehen am Griff)
- **Pinselgrößen-Favoriten:** Tipp auf Slider-Bubble → `+` speichert Größe als Markierung

> **Stand M1-UI-02:** Obere Leiste und Seitenleiste umgesetzt. Slider: Tippen springt, Ziehen relativ, Feinjustierung ab 48 px seitlichem Abstand bis auf ein Zehntel; Blase mit Vorschau, Prozent und Marken-Knopf (bis 4 Marken je Werkzeug, rasten ein). Größe quadratisch 1–500 px, Deckkraft gilt für den ganzen Strich (überlappende Dabs addieren sich nicht). Ein Tipp auf die Leinwand schließt das Ebenen-Panel. Deaktiviert bis zu ihren Paketen: Galerie, Aktionen, Anpassungen, Auswahl, Transformieren. Farbpanel und Modify-Pipette seit M1-CL-01. Wischen und Radieren sind seit M1-BR-05 wählbar (Größe, Deckkraft und Marken je Werkzeug; Deckkraft = Wischstärke bzw. Radierstärke); das Halten zum Übernehmen des aktuellen Pinsels folgt mit der Pinselbibliothek (M1-BR-06).

### 1.4 Vollbild
- Vier-Finger-Tipp oder Button in Aktionen → alle UI-Elemente ausblenden
- Erneut Vier-Finger-Tipp → einblenden

> **Stand M2-UI-03:** Zusätzlich Aktionen › Leinwand › Vollbild, als Auslöser auch Tippen auf □ und als QuickMenu-Aktion; der Vier-Finger-Tipp lässt sich in der Gestensteuerung abschalten.

> **Stand M4-UI-06:** Automatisches Vollbild umgesetzt (Standard an): Leisten, die die Leinwand verdecken, treten während des Strichs zurück und kommen nach 0,7 s (einstellbar) wieder; Einzelheiten in Spec 13 §8.1.

## 2. Leinwand-Navigation

| Geste | Aktion |
|---|---|
| 2 Finger Pinch | Zoom (stufenlos, 1 %–3200 %) |
| 2 Finger Drag | Verschieben |
| 2 Finger Drehen | Drehen (mit Einrasten bei 0/90/180/270° innerhalb ±5°, abschaltbar) |
| Schnelles Pinch-In (Flick) | Leinwand einpassen („Fit to screen") |
| 2 Finger Halten nach Zoom | Zoomstufe & Winkel einblenden |
| Spiegeln (Aktionen > Leinwand > Ansicht… > Ansicht spiegeln, Taste F) | Nur Anzeige horizontal spiegeln, Dokument unverändert |

Anzeige: Bei Zoom > 400 % **Nearest-Neighbor** (Pixel sichtbar), darunter **Trilinear + Mipmaps**. Glättung auch darüber als Schalter.

> **Stand M4-UI-01:** Ansicht spiegeln, Aufrecht, Drehung sperren, Einpassen per schnellem Zusammenziehen abschalten, Glättung bei starkem Zoom, Werteansicht und Durchpausen sind umgesetzt; Einzelheiten in Spec 13 §2.2.

## 3. Gesten-Kontrollen (konfigurierbar, Standardbelegung)

| Geste | Standardaktion |
|---|---|
| 2-Finger-Tipp | Rückgängig |
| 2-Finger-Tipp-Halten | Mehrfach Rückgängig (beschleunigend) |
| 3-Finger-Tipp | Wiederholen |
| 3-Finger-Tipp-Halten | Mehrfach Wiederholen (beschleunigend) |
| Stift hovern + Pinch (2 Finger) | Pinselgröße ändern (wenn in Gestensteuerung aktiviert, Gerät muss Hover melden) |
| Stift hovern + Finger gleiten | Pinseldeckkraft ändern (wie oben) |
| 3-Finger-Wischen nach unten | Kopieren-&-Einfügen-Menü |
| 3-Finger-Wischen hin und her („Scrub") | Ebene leeren |
| 4-Finger-Tipp | Vollbild |
| Finger halten auf Leinwand | Pipette (Eyedropper) |
| Strich + am Ende halten | QuickShape |
| Wischen + halten (ColorDrop) | Füllen, siehe Spec 05 |
| Tippen + Halten mit □ | QuickMenu (frei belegbar, 6 Slots) |
| Stift Doppeltipp/Seitentaste | Konfigurierbar (Standard: Radierer umschalten) |

> **Stand M1-IN-02:** Umgesetzt sind Zoom (1–3200 %), Verschieben und Drehen mit Einrasten (±5°), Flick zum Einpassen (≤ 350 ms auf ≤ 60 %), Zoom/Winkel-Anzeige, 2-/3-Finger-Tipp und -Halten, 4-Finger-Tipp (Vollbild mit Ausgang oben links) und die Handflächenerkennung (Finger zählen nicht, solange der Stift berührt oder schwebt; Kontaktfläche über 25 mm = Handballen; vom System verworfene Kontakte). Über 400 % werden Pixel ohne Glättung gezeigt; Mipmaps darunter folgen. Ein Finger malt; ein zweiter binnen 300 ms verwirft den Strich und startet die Geste. Belegung, Wischgesten, Halten-Pipette und Ansicht spiegeln folgen mit späteren Paketen.

### 3.1 Gestensteuerung-Einstellungen (Panel)
Kategorien: Wischen · Radieren · Assistiertes Zeichnen · Pipette · QuickShape · QuickMenu · Vollbild · Ebene leeren · Kopieren & Einfügen · Allgemein.
Für jede Kategorie Auslöser wählbar: `Tippen auf □`, `□ + Stift`, `□ + Berühren`, `Berühren und halten (Verzögerung s)`, `Stift Doppeltipp`, `Stift-Seitentaste 1/2`, `Finger-Tipp mit 1/2/3 Fingern`.
Allgemein: „Malen mit Finger" an/aus, „Wischen mit Finger", „Gesten bei Stifteingabe deaktivieren", „Handflächenerkennung" (Aus / Standard / Fein).
Regeln: Jede Belegung einzeln an/aus; eine Funktion darf mehrere Auslöser haben, ein Auslöser aber nur eine Funktion (Konflikt = gelbes Warnsymbol). Halte-Auslöser haben einen Verzögerungs-Slider.

> **Stand M2-UI-03:** Aktionen › Einstellungen › Gestensteuerung öffnet das Panel: links die Kategorien (⚠, wenn eine ihrer eingeschalteten Belegungen auch bei einer anderen Funktion an ist), rechts die Auslöser der Kategorie als Schalter und bei Halte-Auslösern die Verzögerung (0,1–1,5 s). Bei einem Konflikt gilt die Funktion weiter oben in der Liste. Auslöser: Berühren (der Finger wischt bzw. radiert statt zu malen), Tippen auf □, □ + Stift, □ + Berühren, Berühren und halten, Zeichnen und halten (QuickShape), Stift-Seitentaste 1/2 (gedrückt beim Aufsetzen), Vier-Finger-Tipp, Drei-Finger-Reiben (zweimal die Richtung wechseln), drei Finger nach unten wischen. Wischen, Radieren und Assistiertes Zeichnen gelten für den einen Strich über ein Flag des ersten Samples im Kern, ohne das Werkzeug zu wechseln (Assistiert braucht eine eingeschaltete Zeichenhilfe). Standard: □ tippen, □ + Stift/Berühren und Halten = Pipette (0,5 s), Zeichnen und halten = QuickShape (0,4 s), Seitentaste 1 = Radieren, Vier-Finger-Tipp = Vollbild, Reiben = Ebene leeren, drei Finger nach unten = Kopieren & Einfügen; QuickMenu aus. Allgemein: Malen mit Finger, „Fingermalen bei Stifteingabe deaktivieren" (sobald ein Stift die Leinwand berührt hat, malt der Finger nicht mehr – statt „Gesten bei Stifteingabe deaktivieren"), Zwei-/Drei-Finger-Tipp für Rückgängig/Wiederholen, Handflächenerkennung Aus (nur noch Stift-Nähe) / Standard (25 mm) / Fein (15 mm). Alles app-weit in `gesten.json`. Offen: Stift-Doppeltipp (Android meldet ihn nicht allgemein; Hersteller-SDKs folgen), Auslöser „Finger-Tipp mit 1/2/3 Fingern" für andere Funktionen.

### 3.1a Barrierefreiheit: Einzelfinger-Begleiter
Optional einblendbare, verschiebbare Button-Leiste für Nutzer:innen, die keine Mehrfingergesten ausführen können: **Rückgängig, Wiederholen, Zoomen, Verschieben, Einpassen** (entspricht dem „Single Touch Gestures Companion" im Referenzprodukt).

> **Stand M2-UI-06:** Aktionen › Einstellungen › Barrierefreiheit › Einzelfinger-Begleiter blendet eine Leiste unten mittig ein (am Griff links verschiebbar, Position app-weit gemerkt): Rückgängig, Wiederholen, Zoomen (nach oben ziehen vergrößert, stufenlos: 240 px = Faktor e ≈ 2,7), Verschieben, Drehen (um die Bildschirmmitte, rastet beim Loslassen auf 90° ein) und Einpassen. Ist ein Modus an, malt ein Finger nicht, sondern bewegt die Ansicht; erneutes Tippen schaltet ihn aus. Solange ein Panel oder eine untere Leiste (Anpassen, Auswahl, Transformieren, Zuschneiden, Umfärben, Zeichenhilfe bearbeiten …) offen ist, ist die Leiste ausgeblendet. Daneben: Tipp-Assistenz (weitere Finger werden ignoriert, die Berührung endet mit dem ersten Finger), Farbbeschreibung (Banner mit dem Farbnamen nach 0,6 s Stillstand) und Feedback-Töne. Große-Schrift-Popups folgen.

### 3.2 Stifteingabe (Android-spezifisch)
- `MotionEvent.TOOL_TYPE_STYLUS` → Malen; `TOOL_TYPE_FINGER` → Gesten (wenn „Malen mit Finger" aus)
- `TOOL_TYPE_ERASER` (Stift-Rückseite) → Radierer
- Druck (`AXIS_PRESSURE`), Neigung (`AXIS_TILT`), Azimut (`AXIS_ORIENTATION`), Hover (`ACTION_HOVER_*`) auswerten
- Hover-Vorschau: Pinsel-Umriss unter der Stiftspitze (wenn Gerät Hover meldet)
- Historische Samples (`getHistoricalX/Y`) immer verarbeiten
- Motion Prediction (`androidx.input:input-motionprediction`) für Vorhersage-Segment, das beim nächsten Frame ersetzt wird
- Seitentasten: `BUTTON_STYLUS_PRIMARY/SECONDARY`, Samsung S Pen Remote SDK optional

> **Stand M4-IN-01:** Misst der Stift Druck (laut Druckachse des Geräts oder weil er schon welchen gemeldet hat), beginnt der Strich erst mit dem ersten Druck über 0; Stifte ohne Drucksensor malen mit vollem Druck. Nennt ein Gerät eine Druckachse, meldet aber einen ganzen Kontakt lang nur 0, gilt es danach als Stift ohne Sensor. Bricht das System die Berührung ab, bleibt ein Stiftstrich bis zur letzten Lage stehen, ein Fingerstrich wird verworfen; fehlt das Abheben, endet der Strich an der letzten Lage, sobald derselbe Zeiger neu aufsetzt oder schwebt. Beides steht im Protokoll. Druck und Glättung: „Druck für Finger" (Standard aus; bis 100 dp/s voll, ab 1800 dp/s um den Einfluss von 70 % schwächer, Einlauf 60 ms, Auslauf bis 24 dp in Bewegungsrichtung) und „Versatz der Stiftspitze" (±3 mm, je Eingabegerät, gilt für alle Werkzeuge und den Pinselcursor). Gestensteuerung: Rückgängig und Vorheriger Pinsel für beide Seitentasten; sie wirken beim Drücken, auch beim Schweben und wenn der Stift die Taste als Tastendruck meldet. Schwebt der Stift, ändern zwei Finger (binnen 0,3 s aufgesetzt) durch Spreizen die Größe, durch gemeinsames Ziehen die Deckkraft. Endet ein Griff mit drei oder mehr Fingern durch das System, erklärt einmalig ein Hinweis, wo man die Bildschirmfoto-Geste abschaltet; er steht auch unter Gestensteuerung › Allgemein.

## 4. Aktionen-Menü (Schraubenschlüssel)

Tabs:
1. **Hinzufügen:** Datei einfügen, Foto einfügen, Foto aufnehmen, Text hinzufügen, Ausschneiden, Kopieren, Leinwand kopieren, Einfügen
2. **Leinwand:** Zuschneiden & Größe ändern, Animationsassistent, Zeichenhilfe (an/aus + Bearbeiten), Referenz, Leinwand horizontal/vertikal spiegeln, Leinwandinformationen
3. **Teilen:** Bild teilen (Formate Spec 09), Ebenen teilen (PDF, PNG-Dateien, animiertes GIF/PNG/MP4/HEVC)
4. **Video:** Zeitraffer-Wiedergabe, Zeitraffer exportieren (Ganz / 30 s), Zeitraffer-Aufnahme an/aus, Video löschen
5. **Einstellungen** (im Referenzprodukt „Prefs"): Helle Oberfläche, Rechtshändige Oberfläche, Pinselcursor, Dynamisches Pinselskalieren, Projekt-Leinwand (externes Display), Druck- und Glättungseinstellungen, Gestensteuerung, Schnelles Rückgängig-Verzögerung, Auswahlmasken-Sichtbarkeit
6. **Hilfe:** Erweiterte Einstellungen (App-Systemeinstellungen), Neuigkeiten, Handbuch (eigenes!), Support

> **Stand M2-UI-04:** Tab `Einstellungen` mit Helle Oberfläche (gilt auch für die Galerie), Rechtshändige Oberfläche (Seitenleiste rechts, Blasen gespiegelt), Pinselcursor (doppelter Umriss in Pinselgröße unter Stift bzw. Finger, auch beim Schweben), Dynamisches Pinselskalieren (Größe bezieht sich auf den Bildschirm: Durchmesser ÷ Zoom, in 2-%-Schritten nachgeführt), Druck und Glättung, Gestensteuerung, Schnelles Rückgängig-Verzögerung (0,15–1,5 s, Standard 0,65 s; gilt für die Pfeile und das Halten mit zwei bzw. drei Fingern) und Sichtbarkeit der Auswahlmaske (0–100 %, skaliert die Streifen). Die Einstellungen liegen app-weit in `einstellungen.json`. Projekt-Leinwand (externes Display) und der Tab Hilfe folgen.

> **Stand M3-UI-05:** Schalter Projekt-Leinwand im Tab `Einstellungen` (Spec 08 §9). Mehrfenster: Galerie und Leinwand sind ausdrücklich in der Größe veränderbar (geteilter Bildschirm, freie Fenster, DeX), Mindestgröße der Leinwand 480 × 400 dp, der Galerie 360 × 360 dp (das System hält sich beim Öffnen nicht immer daran). Größe, Tastatur, Maus, Navigation und Desktop-Modus ändern die Konfiguration, ohne die Aktivität neu zu starten. Ist die obere Leiste zu schmal, bleiben Malen, Verwischen, Radieren, Ebenen und Farbe rechts immer sichtbar; Galerie, Aktionen, Anpassungen, Auswahl und Transformieren lassen sich seitlich schieben. Drag & Drop aus anderen Apps auf die Leinwand: Bilder werden eine Ebene über der aktiven, Schriften landen in der Schriftliste, Pinseldateien (`.atbrush(set)`, `.brush(set)`, `.abr`) in der Bibliothek; Dateien mit Ebenen (PSD, TIFF, PDF) gehören in die Galerie (Hinweis).

> **Stand M2-UI-06:** Tab `Hilfe` mit Erweiterte Einstellungen (Ansicht pro Leinwand merken, Leinwand innerhalb der Oberfläche einpassen – zwischen oberer Leiste und Seitenleiste, Vereinfachtes Rückgängig, Zeitraffer global aus, Maximale Geschwindigkeitsdistanz 250–10 000 px/s) und Tastaturkürzel (Übersicht nach Gruppen; dieselbe Liste meldet die App dem System für Meta + /). Sprache und Berechtigungen regelt Android in den App-Einstellungen; Neuigkeiten, Handbuch und Support folgen.

> **Stand M1-IO-03:** Der Schraubenschlüssel öffnet ein Panel unter der oberen Leiste mit den Tabs `Hinzufügen` (Datei einfügen, Foto einfügen) und `Teilen` (Bildformat PNG/JPEG, Qualität bei JPEG, `Teilen`, `Speichern unter …`); Tippen auf die Leinwand schließt es wie die anderen Panels. Übrige Tabs und Einträge folgen mit ihren Paketen.

### 4.1 Leinwandinformationen
Abmessungen, Ebenenanzahl/Max., Farbprofil, Video-Einstellungen, Statistik (Anzahl Striche, Zeit gezeichnet, Erstellungsdatum), Autor/Signatur, Dateigröße.

### 4.2 Druck & Glättung
- **Stabilisierung** (global, 0–100 %), **Bewegungsfilterung** (0–100 %) + „Ausdruck" (0–100 %)
- **Druckkurve:** editierbare Kurve (Catmull-Rom), Standard Diagonale, **bis 6 Griffe**, Griff antippen → Löschen/Zurücksetzen, Live-Test-Feld; **Spitzen-Anbindung** an/aus (Standard an); „Alles zurücksetzen"
- **Druck- und Neigungs-Rate** (Hz) Anzeige zur Diagnose

> **Stand M2-UI-04:** Panel aus Aktionen › Einstellungen. Stabilisierung und Bewegungsfilterung wirken zusätzlich zum Pinsel (Anteile a, b → 1 − (1 − a)(1 − b)), der Ausdruck kommt von der stärkeren Filterung. Die Druckkurve (Hermite mit Catmull-Rom-Tangenten, Enden auf x = 0 und 1, bis 6 Griffe) wirkt auf Stift und Stift-Rückseite, nicht auf Finger, und schon in der Eingabe (Aufzeichnungen enthalten den aufbereiteten Druck); Tippen auf freie Fläche setzt einen Griff, Ziehen verschiebt, Tippen auf einen Griff bietet Löschen (nur innere) und Kurve zurücksetzen. Spitzen-Anbindung an: der Aufsetzpunkt zählt mit seinem gemessenen Druck; aus: der Druck baut sich in den ersten 40 ms weich auf. Das Test-Feld malt mit der Kurve, markiert den aktuellen Druck auf der Kurve und zählt Änderungen von Druck und Neigung pro Sekunde. Kalibrierungsassistent (Architektur §11): nach dem ersten Stiftstrich auf der Leinwand, solange weder abgeschlossen noch übersprungen, und über „Kalibrieren …"; leichter und kräftiger Druck (je Median aus mindestens 40 Samples) werden auf 20 % bzw. 90 % gelegt, liegen sie weniger als 10 Punkte auseinander, bleibt die Diagonale; der Neigungsschritt zeigt den gemeldeten Bereich.

## 5. QuickMenu
- Radiales Menü mit 6 Slots um Finger/Stift-Position
- Belegung pro Slot: jede Aktion aus einem Katalog (Neue Ebene, Ebene leeren, Spiegeln, Pipette, Füllen, Auswahl umkehren, Transformieren, Alpha-Lock …)
- Mehrere QuickMenu-Sets speicherbar, Umschalten über Titel in der Mitte
- Gleitbedienung: Halten, zum Slot ziehen, loslassen = ausführen

> **Stand M2-UI-03:** Sechs runde Felder im Uhrzeigersinn ab oben um den Punkt, an dem der Auslöser kam (Tippen auf □: Bildschirmmitte), immer ganz im Bild. Tippen führt aus, langes Drücken (oder Tippen auf ein leeres Feld) belegt aus 24 Aktionen: Neue Ebene, Ebene duplizieren, Nach unten zusammenführen, Ebene leeren, Ebene füllen, Horizontal/Vertikal spiegeln (an der Leinwandmitte, ein Rückgängig-Schritt), Kopieren, Ausschneiden, Einfügen, Alles kopieren, Duplizieren, Alpha-Sperre, Clipping-Maske, Ebene ausblenden, Auswählen, Auswahl umkehren, Auswahl aufheben, Transformieren, Pipette, Rückgängig, Wiederholen, Vollbild, Kopieren-&-Einfügen-Menü. Der Titel in der Mitte wechselt das Set oder legt ein neues an. Per Halten geöffnet folgt die Markierung dem Finger, Loslassen über einem Feld führt es aus, Loslassen in der Mitte lässt das Menü zum Antippen offen; ein Tipp daneben schließt. Standardbelegung nach Handbuch. Umbenennen und Löschen von Sets sowie die übrigen Aktionen folgen mit M2-UI-06.

> **Stand M2-UI-06:** 55 Aktionen, im Belegen-Menü nach Gruppen (Hilfen, Ansicht, Werkzeuge, Pinsel & Farbe, Ebenen, Zwischenablage, Verlauf). Neu u. a. Zeichenhilfe, Assistiertes Zeichnen, QuickShape an/aus, Tatsächliche Größe, Einpassen, Referenz, Dynamisches Pinselskalieren, Einfinger-Verschieben/-Zoomen, Malen, Radieren, Wischen, Verflüssigen, Klonen, Anpassungen, Farbton/Sättigung/Helligkeit, Farbbalance, Kurven, Gaußscher Weichzeichner, Pinselbibliothek, Vorheriger Pinsel, Vorherige Farbe, Farbpanel, Ebene löschen, Ebeneninhalt auswählen, Ebenenauswahl (an der Menümitte), Solo, Ebenen-Panel, Ausschneiden & Einfügen, Text hinzufügen. Titel antippen öffnet die Profilliste (Wechseln, Neu – startet leer, Umbenennen, Löschen, solange mehr als ein Profil da ist), doppelt antippen benennt um (bis 40 Zeichen). Es fehlen noch die Aktionen für Animation, Projekt-Leinwand, nachträgliches QuickShape und Ebenen-Deckkraft; Seitenassistent, Nächste und Vorherige Seite kamen mit M2-TL-08 dazu, Animationsassistent mit M3-TL-06 (jetzt 59 Aktionen).

> **Stand M3-UI-08:** Die fehlenden Aktionen sind da: Letzten Strich in Form umwandeln (Spec 08 §2), Nächster Frame (legt auf dem letzten einen neuen an) und Vorheriger Frame, Zwiebelhaut an/aus (merkt sich die Zahl der Frames; alle drei schalten den Animationsassistenten bei Bedarf ein) und Ebenendeckkraft (Regler oben über der Leinwand, eine Folge von Änderungen ist ein Rückgängig-Schritt; „Fertig" oder Tippen auf die Leinwand schließt). QuickShape hat in der Gestensteuerung neben „Zeichnen und halten" jetzt □ tippen, □ + Berühren, □ + Stift und Stift-Seitentaste 1/2, standardmäßig aus.

## 6. Kopieren & Einfügen Menü (3-Finger nach unten)
Ausschneiden · Kopieren · Alles kopieren · Duplizieren · Ausschneiden & Einfügen · Einfügen. System-Clipboard-Integration (Bild als PNG).

> **Stand M2-UI-03:** Drei Finger nach unten öffnen eine Leiste unter der oberen Leiste mit den sechs Einträgen und ihren Nummern; die Zifferntasten 1–6 wählen. Kopieren liest die aktive Ebene (Alles kopieren: das fertige Bild) aus dem Kern, gewichtet mit der Auswahl, behält sie in Leinwandgröße für Einfügen an derselben Stelle und legt sie auf den Inhalt zugeschnitten als PNG (FileProvider) in die System-Zwischenablage. Einfügen nimmt die eigene Kopie, solange die System-Zwischenablage sie noch hält, sonst ein Bild aus der System-Zwischenablage (eingepasst wie „Datei einfügen"), jeweils als neue Ebene. Ausschneiden leert danach innerhalb der Auswahl; Duplizieren und Ausschneiden & Einfügen kopieren im Kern direkt auf eine neue Ebene. Dieselben Einträge (Ausschneiden, Kopieren, Leinwand kopieren, Einfügen) stehen in Aktionen › Hinzufügen.

## 7. Benachrichtigungs-Banner
Oben mittig, kurz (1,2 s): „Rückgängig: Pinselstrich", „Ebene 3 geleert", „Ebene gesperrt" usw.

## 8. Akzeptanzkriterien
- [ ] Alle Standardgesten funktionieren, auch während UI-Panels geöffnet sind (Panels schließen sich beim Antippen der Leinwand)
- [ ] Handflächen werden zuverlässig ignoriert, wenn Stift erkannt wurde
- [ ] Zoom/Pan/Rotate flüssig 120 fps auf 120-Hz-Displays
- [ ] Gestenbelegung persistent; Konflikte werden im Panel als Warnung angezeigt
- [ ] Rechtshändig/linkshändig spiegelt Seitenleiste

## Ergänzungen aus dem Handbuch (siehe referenz/R01)
- [ ] Slider: Tippen auf eine Stelle springt zum Wert; Seitenleiste herausziehbar und verschiebbar; Seitenleiste ausblendbar
- [ ] **Größen-/Deckkraft-Marken:** bis 4 + 4 pro Pinsel und Werkzeug (R02 §1)
- [x] Vollbild-Indikator oben links zum Zurückkehren; **Automatisches Vollbild** beim Malen
- [ ] QuickMenu: standardmäßig **aus**; Standardbelegung Neue Ebene, Horizontal spiegeln, Kopieren, Nach unten zusammenführen, Ebene leeren, Vertikal spiegeln; **59 Aktionen** (R01 §7); **unbegrenzte Profile**
- [ ] Kopieren-&-Einfügen-Menü mit Nummern 1–6 (Zifferntasten)
- [ ] **Ebenenauswahl per Berührung** mit Popup bei Überlappung
- [x] **Tastaturkürzel** vollständig (R01 §5), Übersicht per Meta-Taste
- [ ] Einstellungen: Pinselskalierung (Leinwand/Bildschirm), Erweiterter Cursor, Schnelles-Rückgängig-Verzögerung 0–1,5 s, Sichtbarkeit Auswahlmaske
- [ ] Erweiterte Einstellungen: Ausrichtung pro Leinwand merken, Leinwand innerhalb der Oberfläche einpassen, **Vereinfachtes Rückgängig** (Standard an), **Maximale Geschwindigkeitsdistanz**, Drag-&-Drop-Formate, Zeitraffer global aus
- [ ] Barrierefreiheit: Einzelfinger-Begleiter (inkl. Drehen), große-Schrift-Popups, Farbbeschreibung, Feedback-Töne, **Tipp-Assistenz** (nur erste Berührung zählt)
- [ ] Stift-Seitentasten mit allen Optionen, die das Referenzprodukt für Doppeltipp/Squeeze anbietet
- [ ] Handschrift in Textfeldern (Android Stylus Handwriting)
