# Prüfbericht Spezifikation – 2026-10-31

Die Specs wurden mit dem offiziellen Procreate-Handbuch (help.procreate.com/procreate/handbook) abgeglichen. Geprüft wurden die Seiten zu Pinselstudio, Füllmethoden, Anpassungen und Gesten. Die übrigen Bereiche (Galerie, Farbe, Auswahl, Transformation, Text, Animation, 3D, Dateiformate) sind **noch nicht** gegen das Handbuch geprüft.

## Korrigiert

| Spec | Abweichung | Korrektur |
|---|---|---|
| 03 §3.1 | Nur ein „Jitter"-Wert | Abstand-Jitter, Jitter lateral, Jitter linear ergänzt |
| 03 §3.4 | Eingabestil fehlte, Rundheit-Jitter fehlte | Eingabestil (Berührung / Azimut / Azimut + Drehung), Rundheit-Jitter vertikal/horizontal |
| 03 §3.5 | Parameter von „Automatisch wiederholen" fehlten | Skalierung, Drehen, Randüberlappung, Maskenhärte, Spiegel-Überlappung, Pyramiden-Blending |
| 03 §3.6 | „Klassische Normal-Kombination" fehlte | ergänzt; Hinweis auf Unterabschnitt „Blending" |
| 03 §3.8–3.10 | Barrel Roll, Geschwindigkeit → Abstand, Cursor-Umriss und Hover-Optionen fehlten | ergänzt, mit Android-Hinweis zur fehlenden Standard-Achse |
| 03 §3.12a | Kategorie „Vorschau" fehlte | ergänzt |
| 04 §5 | 26 Füllmethoden, „Schattieren (Shade)" fehlte | 27 Modi; Formel als offene Frage |
| 07 | Stift-Modus für alle angenommen | Verflüssigen und Klonen nur im Ebenen-Modus |
| 02 §3 | Mehrfach-Wiederholen, Hover-Gesten und Einzelfinger-Begleiter fehlten | ergänzt, dazu die Regeln für Gestenkonflikte |
| 12 | Paket M1-LY-02 nannte 26 Modi | auf 27 korrigiert |

## Bestätigt (stimmt mit dem Handbuch überein)
- Rendering-Modi (6), Stabilisierung, Verjüngung, Nassmischung, Materialien, Eigenschaften, „Über diesen Pinsel"
- Die Liste der Anpassungen (4 Farbanpassungen + 11 Filter)
- Standardgesten (Undo bis 250 Schritte, QuickShape, Ebenengesten)

## Noch offen
- Exakte Formeln für Rendering-Modi und „Schattieren" sind nicht öffentlich → mit Vergleichsbildern bestimmen (M1)
- ~~Restliche Specs gegen das Handbuch prüfen~~ → erledigt, siehe Nachtrag unten
- Rechtliche Prüfung: Markenrecht, Interop-Import

---

# Nachtrag – vollständiger Abgleich (alle Handbuchkapitel)

Alle Kapitel des Handbuchs wurden gelesen: Einführung, Oberfläche & Gesten (inkl. Barrierefreiheit, Stift, Tastatur, Kopieren & Einfügen, QuickMenu, Widget), Galerie, Farben, Pinsel, Ebenen, Text, Zeichenhilfen, Animation, Seitenassistent, 3D-Malen, Aktionen, Auswahl, Transformieren, Anpassungen. Jedes Detail steht in eigenen Worten in `referenz/R01`–`R04`.

## Korrigierte Fehler in den Specs

| Spec | Vorher | Jetzt |
|---|---|---|
| 01 | Vorlage „Comic"/„Papier" | US-Papier; Gesichtsmalerei-Vorlage (Phase 3) |
| 02 | Druckkurve bis 8 Punkte | bis 6 Griffe, plus Spitzen-Anbindung |
| 03 | „Zuletzt verwendet" 12 Pinsel | max. 8, mit Finden/Anheften/Entfernen |
| 03 | Druck/Neigung nur in festen Parametern | neues **Modulationssystem** §3.0 (Kopplung an viele Einzelparameter) |
| 05 | feste 30 Felder | 10 pro Zeile (Kompakt) / 3 (Karten), kein Limit im Original |
| 06 | Warp 4×4 bis 8×8 Bezier | Netz mit Knotentiefe Vorne/Mitte/Hinten, Erweitertes Netz |
| 06 | Drehpunkt verschiebbar | im Original nicht vorhanden → gestrichen; dafür gelber Rahmenknoten, Zahleneingabe, Pinch innen/außen |
| 06 | Liquify-Modus „Anpassen" | Anpassen ist ein Button; Modi Wirbel links/rechts |
| 06 | Interpolation ohne Standard | Bilinear (Handbuch widerspricht sich: Nächster Nachbar vs. Bilinear) |
| 08 | QuickShape „Kreis, Rechteck, Polygon" | Linie, Bogen, Polylinie, Ellipse, Dreieck, Viereck; Skalieren/Drehen nach Einrasten |
| 08 | Haltedauer unbegrenzt | bis 120; Vorder-/Hintergrund-Regeln |

## Neu aufgenommene Funktionen (fehlten vorher ganz)
- **Seitenassistent** (Spec 08 §11, Roadmap M2-TL-08)
- **Private Ebenen**, Solo-Sichtbarkeit, Ebenen-Sammelmenü, Ebenenauswahl per Berührung (M2-LY-05)
- **SwatchDrop**, **Umfärben**, Farb-Begleiter (M2-CL-04)
- **Pinselbibliotheken** und Pinselsuche, Größen-/Deckkraft-Marken (M2-BR-10)
- **QuickMenu-Profile** mit 59 Aktionen, **Tastaturkürzel**, Barrierefreiheit, Erweiterte Einstellungen (M2-UI-06)
- Gesichtsmalerei, Widget, Hover-Vorschau (M3)

## Offene Punkte
- Formeln für Rendering-Modi und „Schattieren" sind nicht dokumentiert → mit Vergleichsbildern ermitteln
- Interop-Formate (`.procreate`, `.brush*`, `.swatches`) und Markenrecht juristisch prüfen
- Barrel Roll / Squeeze haben auf Android keine Standard-API → über Seitentasten bzw. Geräte-SDKs abbilden
