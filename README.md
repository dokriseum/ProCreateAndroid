# Projekt „Atelier" – Procreate-artige Zeichen-App für Android

> **Arbeitstitel:** `Atelier` (Platzhalter, jederzeit änderbar).
> **Ziel:** Eine Android-App, die den Funktionsumfang und die Bedienlogik von Procreate (iPadOS, Savage Interactive) möglichst vollständig nachbildet – als eigenständiges Produkt mit eigener Marke, eigenem Code und eigenen Assets.

Dieses Repository enthält die Spezifikationen (Markdown) und den Quellcode. Die Specs sind so geschrieben, dass sie Schritt für Schritt umgesetzt werden können.

## Bauen

**Voraussetzungen**
- JDK 17 oder 21 zum Ausführen von Gradle (z. B. das in Android Studio enthaltene JBR). Neuere JDKs werden von Gradle 8.14 nicht unterstützt.
- Android SDK mit Plattform 36, NDK `28.2.13676358` und CMake `3.22.1` (Pfad in `local.properties` als `sdk.dir` oder über `ANDROID_HOME`).

**Befehle**
```bash
./gradlew build                      # alle Module bauen, Lint und Unit-Tests
./gradlew :app:installDebug          # auf Gerät/Emulator installieren
```

Host-Tests des Native-Kerns (ohne Android):
```bash
cmake -S native/engine -B native/engine/build-host -DATELIER_BUILD_TESTS=ON
cmake --build native/engine/build-host
ctest --test-dir native/engine/build-host --output-on-failure
```

Tests auf Gerät oder Emulator (über adb; die C++-Tests brauchen keinen Host-Compiler):
```bash
./gradlew :native:engine:connectedDebugAndroidTest   # Instrumentierte Tests der JNI-Brücke
tools/run-native-tests-on-device.sh                 # C++-Kern- und GPU-Tests, mit dem NDK gebaut und per adb ausgeführt
tools/golden.sh [update|generate]                   # Golden-Images: Aufzeichnungen abspielen und mit Referenzbildern vergleichen
```
Golden-Images (Spec 10 §4): Aufzeichnungen (`*.json`, Format `atelier-stroke-recording`) und Referenzbilder (`*.png`) liegen in `native/engine/tests/golden/`. Eigene Sitzungen zeichnet `EngineFacade.startRecording()`/`stopRecording()` auf; als JSON dort ablegen und mit `tools/golden.sh update` das Referenzbild erzeugen (vor dem Einchecken ansehen). Abweichungen landen als `<name>.actual.png` und `<name>.diff.png` in `native/engine/build-golden/`.
Performance-Gate (Spec 10 §2, §4): Das Modul `benchmark/` misst mit Macrobenchmark den Build-Typ `benchmark` der App (wie release, profilierbar): Kaltstart bis Galerie, Leinwand öffnen (eigene Messleinwand 4K mit 20 Ebenen), Malen, Verschieben/Zoomen (Dauer je Engine-Frame, Spur `atelier.frame`) und Rückgängig (Spur `atelier.undo`). Dazu malt es mit jedem Startpinsel bei 100, 500 und 1000 px; die Tabelle liegt danach in `benchmark/build/reports/perf/startpinsel.md`. Ziel und Grenze stehen in `benchmark/budgets.json`.
```bash
./gradlew :benchmark:perfGate                                  # echtes Gerät: bricht über der Grenze (Mittelklasse) ab
./gradlew :benchmark:perfGate -Patelier.perf.emulator=true     # Emulator: misst und meldet nur, Werte nicht maßgeblich
./gradlew :app:apkSizeGate                                     # Release-APK höchstens 60 MB (läuft auch in der CI)
```
Für einen Emulator eignet sich ein Tablet-Profil mit x86_64-Image (API 36) und Hardwarebeschleunigung (unter Windows WHPX).

**Projektaufbau:** Module nach `android/11_architektur.md` §10. Gemeinsame Build-Konfiguration liegt als Convention-Plugins in `build-logic/` (`atelier.android.application`, `…library`, `…compose`, `…hilt`, `…feature`, `…benchmark`, `atelier.jvm.library`), Versionen in `gradle/libs.versions.toml`. CI: `.forgejo/workflows/ci.yml` (in den Repo-Einstellungen auf Codeberg „Actions" aktivieren).

## Dokumentstruktur

| Datei | Inhalt |
|---|---|
| [CONTRIBUTING.md](CONTRIBUTING.md) | Arbeitsregeln für Mitwirkende (zuerst lesen!) |
| [docs/00_produktueberblick.md](docs/00_produktueberblick.md) | Produktvision, Zielgruppe, rechtliche Leitplanken, Glossar |
| [specs/01_galerie.md](specs/01_galerie.md) | Galerie, Stacks, Import/Export, Leinwand-Erstellung |
| [specs/02_oberflaeche_gesten.md](specs/02_oberflaeche_gesten.md) | Leinwand-UI, Seitenleiste, Gesten, QuickMenu, Einstellungen |
| [specs/03_pinsel_engine.md](specs/03_pinsel_engine.md) | Pinsel-Engine, Pinselstudio (alle Parameter), Wischen, Radieren |
| [specs/04_ebenen.md](specs/04_ebenen.md) | Ebenen, Gruppen, Masken, Füllmethoden |
| [specs/05_farbe.md](specs/05_farbe.md) | Farbwähler (Disc, Classic, Harmony, Value, Palettes), ColorDrop |
| [specs/06_auswahl_transformation.md](specs/06_auswahl_transformation.md) | Auswahlwerkzeuge, Transformieren, Verzerren, Warp, Liquify |
| [specs/07_anpassungen.md](specs/07_anpassungen.md) | Filter und Anpassungen (HSB, Kurven, Unschärfe, Rauschen …) |
| [specs/08_hilfswerkzeuge.md](specs/08_hilfswerkzeuge.md) | Zeichenhilfen, QuickShape, StreamLine, Text, Referenz, Animation, Zeitraffer, 3D |
| [specs/09_dateiformate.md](specs/09_dateiformate.md) | Eigenes Projektformat, Import/Export-Formate |
| [specs/10_performance_qualitaet.md](specs/10_performance_qualitaet.md) | Latenz-, Speicher- und Qualitätsanforderungen, Tests |
| [specs/13_ausbau.md](specs/13_ausbau.md) | Anforderungen für den Ausbau nach M3 (M4) |
| [android/11_architektur.md](android/11_architektur.md) | Technisches Konzept: Module, Rendering (Vulkan/GLES), Datenmodell |
| [android/12_roadmap.md](android/12_roadmap.md) | Meilensteine MVP → 1.0 → Feature-Parität, Aufgabenpakete |
| [referenz/R01_oberflaeche_galerie_aktionen.md](referenz/R01_oberflaeche_galerie_aktionen.md) | Detailreferenz Original: Oberfläche, Gesten, Stift, Tastatur, QuickMenu, Aktionen, Galerie, Zeitraffer |
| [referenz/R02_pinsel_ebenen.md](referenz/R02_pinsel_ebenen.md) | Detailreferenz Original: Malwerkzeuge, Bibliotheken, Pinselstudio (jeder Parameter), Dual Brush, Ebenen |
| [referenz/R03_farbe_auswahl_transform_anpassungen.md](referenz/R03_farbe_auswahl_transform_anpassungen.md) | Detailreferenz Original: Farbe, Auswahl, Transformieren, alle Anpassungen |
| [referenz/R04_hilfen_text_animation_seiten_3d.md](referenz/R04_hilfen_text_animation_seiten_3d.md) | Detailreferenz Original: Zeichenhilfen, QuickShape, Text, Animation, Seitenassistent, 3D |
| [docs/pruefbericht_2026-10-31.md](docs/pruefbericht_2026-10-31.md) | Abgleich Specs ↔ Handbuch |

**`specs/` vs. `referenz/`:** `referenz/` beschreibt detailliert, wie das **Original** sich verhält (Quelle: offizielles Handbuch). `specs/` legt fest, was **wir bauen**. Bei Widersprüchen gilt die Spec; jede Spec hat einen Abschnitt „Ergänzungen aus dem Handbuch" mit den übernommenen Details.

## Lesereihenfolge

1. `CONTRIBUTING.md`
2. `docs/00_produktueberblick.md`
3. `android/11_architektur.md`
4. `android/12_roadmap.md` → aktuellen Meilenstein wählen
5. Die für das Aufgabenpaket referenzierten `specs/*.md`
6. Für Verhaltensdetails den passenden Abschnitt in `referenz/R0x_*.md`
