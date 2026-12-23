# CONTRIBUTING.md – Arbeitsregeln für Mitwirkende

## 1. Grundsätze

- **Spezifikation ist die Quelle der Wahrheit.** Wenn Code und Spec widersprechen, gilt die Spec – oder die Spec wird im selben Commit bewusst angepasst (mit Begründung).
- **Eine Aufgabe = ein Aufgabenpaket** aus `android/12_roadmap.md` (IDs wie `M1-BR-03`). Nicht mehrere Pakete mischen.
- **Keine fremden Assets.** Keine Icons, Pinsel-Texturen, Schriften, Sounds, Screenshots oder Texte aus Procreate übernehmen. Alles selbst erzeugen oder aus Quellen mit kompatibler Lizenz (MIT, Apache-2.0, CC0, OFL). Lizenz jeder Ressource in `THIRD_PARTY.md` eintragen.
- **Nicht den Namen „Procreate" im Produkt verwenden** (App-Name, Package-ID, Store-Text, UI). In internen Specs ist er als Referenz erlaubt.
- **Bedienlogik nachbauen ja, Pixel-Kopie des UI nein.** Layout-Prinzipien (Seitenleiste links, Werkzeuge oben rechts) sind erlaubt; Icons und visuelle Gestaltung sind eigenständig.

## 2. Tech-Stack (verbindlich, siehe `android/11_architektur.md`)

- Kotlin 2.x, Jetpack Compose (UI), Coroutines/Flow
- C++20 Native-Kern über JNI für Pinsel-Engine & Compositing
- Rendering: **Vulkan 1.1** primär, **OpenGL ES 3.2** Fallback
- Min SDK 29 (Android 10), Target SDK = aktuellste stabile Version
- Build: Gradle (Kotlin DSL), CMake für Native
- Tests: JUnit5, Compose UI Test, GoogleTest (Native), Macrobenchmark

## 3. Definition of Done (pro Aufgabenpaket)

1. Alle Akzeptanzkriterien des Pakets erfüllt (stehen in der jeweiligen Spec unter „Akzeptanzkriterien").
2. Unit-Tests für Logik, Golden-Image-Tests für Rendering-Änderungen.
3. Keine Regression in den Performance-Budgets (`specs/10_performance_qualitaet.md`).
4. Undo/Redo funktioniert für jede neue zustandsverändernde Aktion.
5. Neue UI-Texte in `strings.xml` (DE + EN), keine Hardcodes.
6. Spec-Status in der Tabelle unten aktualisiert.

## 4. Konventionen

- Package-Root: `app.atelier` (Platzhalter).
- Module-Namen: siehe Architektur.
- Jede Benutzeraktion, die das Dokument ändert, ist ein `Command` (siehe Architektur §6) – nie direkt den Zustand mutieren.
- Pixel intern als **premultiplied RGBA, gamma-kodiert im Leinwandprofil** (RGBA8, bzw. RGBA16F bei 16-Bit-Leinwand); Mischen standardmäßig im Gamma-Raum, „Lineares Mischen" optional (Spec 04 §5). Profilkonvertierung nur an den Rändern (Import, Export, Anzeige).
- Koordinaten: Dokumentkoordinaten in Pixeln (Float), Ursprung oben links.

## 5. Status der Spezifikationen

| Spec | Status |
|---|---|
| 01 Galerie | Entwurf v0.3 (vollständig gegen Handbuch geprüft) |
| 02 Oberfläche & Gesten | Entwurf v0.3 (vollständig gegen Handbuch geprüft) |
| 03 Pinsel-Engine | Entwurf v0.3 (vollständig gegen Handbuch geprüft) |
| 04 Ebenen | Entwurf v0.3 (vollständig gegen Handbuch geprüft) |
| 05 Farbe | Entwurf v0.3 (vollständig gegen Handbuch geprüft) |
| 06 Auswahl & Transformation | Entwurf v0.3 (vollständig gegen Handbuch geprüft) |
| 07 Anpassungen | Entwurf v0.3 (vollständig gegen Handbuch geprüft) |
| 08 Hilfswerkzeuge | Entwurf v0.3 (vollständig gegen Handbuch geprüft) |
| 09 Dateiformate | Entwurf v0.3 (vollständig gegen Handbuch geprüft) |
| 10 Performance | Entwurf v0.1 (nicht Teil des Handbuchs) |
| 11 Architektur | Entwurf v0.1 |
| 12 Roadmap | Entwurf v0.1 |
| 13 Ausbau (M4) | Entwurf v0.1 |

## 6. Offene Fragen markieren

Unklarheiten nicht raten, sondern in der betroffenen Spec unter `## Offene Fragen` mit `- [ ] (Name, Datum) Frage` eintragen und mit der konservativsten Annahme weiterarbeiten.
