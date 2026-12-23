# 11 – Android-Architektur (Konzept v0.1)

## 1. Überblick

```
┌──────────────────────────────── Android App (Kotlin) ────────────────────────────────┐
│  :app            Navigation, DI (Hilt), Theme                                        │
│  :feature:gallery  :feature:canvas  :feature:brushstudio  :feature:color  :feature:… │
│  :core:ui (Compose-Komponenten, Panels, Slider, Popover)                             │
│  :core:document  (Dokumentmodell, Commands, Undo, Persistenz-Orchestrierung)         │
│  :core:input     (Stylus/Gesten-Erkennung, Palm Rejection, Prediction)               │
│  :core:io        (Formate: atelier, PSD, Bilder, Paletten, Pinsel)                   │
│  :core:media     (Zeitraffer, Animationsexport – MediaCodec)                         │
│  :core:brushes   (Pinselbibliothek, Startpinsel, Pinselbilder, Bibliotheksdatei)     │
├──────────────────────────────── JNI-Grenze (schmal, batch-orientiert) ───────────────┤
│  :native:engine (C++20)                                                              │
│     brush/      Dab-Generator, Dynamik, Glättung, Wet-Mix                            │
│     render/     RHI-Abstraktion → Vulkan-Backend | GLES-Backend                      │
│     composite/  Tiles, Füllmethoden, Ebenenbaum-Compositing, Cache                   │
│     filters/    Anpassungen, Liquify, Transform/Warp                                 │
│     algo/       Flood-Fill, QuickShape, Farbquantisierung                            │
│     text/       HarfBuzz + FreeType                                                  │
│     codec/      LZ4, PNG (libspng), JPEG (libjpeg-turbo), PSD                       │
└──────────────────────────────────────────────────────────────────────────────────────┘
```

**Warum nativer Kern?** Latenz und Determinismus: Dab-Rendering, Compositing und Tile-Management dürfen keinen GC und keine JNI-Calls pro Dab erzeugen. Kotlin steuert, C++ rechnet.

## 2. Schichten & Verantwortlichkeiten

| Schicht | Verantwortlich für | Darf nicht |
|---|---|---|
| UI (Compose) | Panels, Menüs, Zustand anzeigen | Pixel anfassen |
| ViewModels | UI-State (StateFlow), Intents → Commands | direkt Native aufrufen außer über `EngineFacade` |
| Document (Kotlin) | Ebenenbaum-Metadaten, Commands, Undo-Stack, Speichern | Pixel rechnen |
| EngineFacade (Kotlin) | Typisierte JNI-Hülle, Thread-Konfinierung | Geschäftslogik |
| Native Engine | Pixel, GPU, Algorithmen | UI-Zustand kennen |

## 3. Threads

| Thread | Aufgabe |
|---|---|
| Main | Compose, Event-Dispatch (MotionEvent → Ringbuffer, < 0,2 ms) |
| Render (nativ, Echtzeit-Priorität `THREAD_PRIORITY_URGENT_DISPLAY`) | Strich-Verarbeitung, GPU-Submission, Present (Front-Buffer) |
| Document (Coroutine, Single-Thread-Dispatcher) | Commands anwenden, Undo-Verwaltung |
| IO (Dispatchers.IO) | Speichern/Laden, Import/Export |
| Encoder | Zeitraffer (MediaCodec-Surface-Input) |

Kommunikation Main → Render: lock-freier SPSC-Ringbuffer mit Eingabe-Samples (timestamp, x, y, pressure, tilt, azimuth, pointerId, toolType, phase, flags; 48-Byte-Layout in `atelier/input.h`, gespiegelt in `InputSampleLayout`). Pro MotionEvent ein JNI-Aufruf mit Direct-ByteBuffer, keine Allokation pro Event.

## 4. Rendering

### 4.1 RHI (Render Hardware Interface)
Dünne Abstraktion mit zwei Backends:
- **Vulkan 1.1** (Standard ab Android 10 auf fast allen Tablets), SPIR-V-Shader aus GLSL (glslang zur Build-Zeit)
- **GLES 3.2** Fallback (gleiche GLSL-Quellen mit Präprozessor)
- Auswahl beim Start per Feature-Check + Blockliste problematischer Treiber
- Stand M1-RD-02:
  - Die Shader liegen einmal in `native/engine/shaders/` (ein Programm je Datei, beide Stufen über `VERTEX`/`FRAGMENT`). `common.glsl` gleicht die Unterschiede per Präprozessor aus: GLES nutzt lose Uniforms, Vulkan Push-Konstanten (höchstens 128 Byte) und Deskriptorsatz 0. Für GLES bettet CMake den Text ein (GLSL ES 3.00 genügt), für Vulkan übersetzt `glslc` aus dem NDK zur Build-Zeit nach SPIR-V.
  - Vulkan-Gerät: Befehle laufen in einen Command Buffer, übergeben wird beim Frame-Ende oder vor dem Zurücklesen (bis zu drei Übergaben gleichzeitig). Texturen liegen dauerhaft im Layout `GENERAL`; zwischen Render-Passes und Kopien steht eine globale Barriere. Das bildet die Reihenfolge-Garantie von GLES nach, auf die der Renderer baut. Pipelines je Programm, Mischart und Zielformat werden beim Anlegen des Geräts erzeugt.
  - Auswahl (`render/device_factory`): Systemeigenschaft `debug.atelier.renderer` (`auto`, `vulkan`, `gles`), dann Vulkan-Prüfung (1.1, Grafik-Queue, RGBA8 als gemischtes Zeichenziel, 128 Byte Push-Konstanten) und Blockliste (`rhi::defaultBlocklist`, Hersteller + Gerätename + höchste betroffene Treiberversion; noch leer bis zu den Gerätetests auf Mali/Adreno/Xclipse). Ein Vulkan-Wunsch übergeht die Blockliste, nicht die Prüfung. Scheitert das Anlegen trotzdem, nimmt der Prozess ab dann GLES. Das Latenz-Overlay zeigt das aktive Backend.
  - Parität: Die GPU-Tests laufen je Backend (`ATELIER_GPU_BACKEND`), samt Golden-Images und CPU-Referenz der Füllmethoden. `gpu_backend_test` vergleicht beide Backends direkt pixelweise (Toleranz 2/255, bei Verkleinerungsstufen 6/255).

### 4.2 Oberflächen
- `SurfaceView` für die Leinwand (nicht `TextureView` – geringere Latenz)
- Front-Buffer für den aktiven Strich, nativ im Render-Thread (seit M0-RD-02):
  - **GLES:** `EGL_KHR_mutable_render_buffer` (Single-Buffer-Modus). Der Renderer zeichnet dann nur geänderte Bereiche (neue Dabs, alte/neue Vorhersage, Cursor) per Scissor neu; ohne Erweiterung bleibt es bei Doppelpufferung mit vollständigen Frames.
  - **Vulkan:** `VK_KHR_shared_presentable_image` sofern verfügbar (Modus „Demand Refresh“, sonst „Continuous Refresh“), sonst Mailbox-Präsentation, notfalls FIFO. Der Inhalt gilt erst nach der ersten Präsentation des geteilten Bildes als erhalten. Anzeigezeitpunkte über `VK_GOOGLE_display_timing`.
  - **Warum nicht `androidx.graphics` `GLFrontBufferedRenderer`:** Die Bibliothek bringt einen eigenen GL-Thread mit eigenem EGL-Kontext und ruft die App zurück. Das widerspricht dem Grundsatz, dass der native Render-Thread das GPU-Gerät besitzt (§3), und hätte für Vulkan ohnehin nicht gegolten.
- Compose-UI liegt als Overlay darüber (normales View-Hierarchie-Fenster)

### 4.3 Frame-Ablauf
> **Seit M4-RD-02:** Der Renderer trägt je Bild nur so viele Dabs auf, wie `FrameBudget` erlaubt; der Rest bleibt in der Warteschlange und folgt in den nächsten Bildern. Ebenen-Befehle, Speichern und Bildlesen zeichnen erst alles Wartende fertig. Ab Android 13 beginnt ein Bild mit dem Takt der Frame-Timeline (Spec 13 §1.3).

1. Eingabe-Samples aus Ringbuffer holen, Prediction anhängen
2. Dabs für neuen Pfadabschnitt erzeugen → Instanced Draw in Strich-Puffer
3. Front-Buffer: nur Dirty-Rect aktualisieren
4. Komposit pro Tile mit Füllmethoden (seit M1-LY-02): `final = below ⊕ (active_layer ⊕ stroke) ⊕ above` → Display mit View-Transform
   - **below** = Hintergrundfarbe ⊕ Ebenen unter der aktiven.
   - **above** = Ebenen über der aktiven, nur solange alle „Normal" sind (nur „über" ist assoziativ). Sonst werden sie einzeln mit ihrer Füllmethode über das aktuelle Bild gelegt.
   - Die aktive Ebene und der Strich werden erst vereint, dann gemeinsam mit Deckkraft und Füllmethode aufgetragen.
   - Während eines Strichs wird `final` für die Tiles unter neuen Dabs jedes Frame neu berechnet.
   - GLES kann den Framebuffer nicht als Hintergrund lesen. Deshalb wird jedes Komposit in zwei 256²-Zwischenzielen (Ping-Pong) gerechnet und dann in den Cache kopiert; kein Aufruf liest aus seinem Ziel.
5. Caches werden tile-genau invalidiert: Inhalt oder Eigenschaften einer Ebene betreffen nur deren Tiles in below bzw. above und in final; der Hintergrund betrifft alle Tiles von below.

### 4.4 Texturformate
- Ebenen-Tiles: `RGBA8_UNORM` (Standard) oder `RGBA16F` (16-Bit-Leinwand), premultiplied
- Strich-Puffer: `RGBA16F` (seit M1-BR-03; Geräte ohne Gleitkomma-Zeichenziel fallen auf `RGBA8` zurück)
- Masken/Auswahl: `R8_UNORM`
- Tile-Atlas auf GPU (Sparse über Seitentabellen), LRU-Auslagerung in CPU-RAM (LZ4) bei Bedarf
- Stand M1-RD-01:
  - Atlasseiten 2048² mit je 64 Tiles (2048 ist die von GLES 3 garantierte Texturgröße).
  - Ebenen und Komposit-Caches liegen in getrennten Atlanten, weil GL nicht aus der Textur lesen darf, in die es zeichnet.
  - Die Caches sind selbst Tile-Ebenen und werden tile-genau neu aufgebaut.
  - Beim Skalieren klemmt der Shader die Abtastung auf den Atlasplatz, damit Nachbarplätze nicht einbluten.
  - Vor einem Gerätewechsel wandern die Ebenen in die Ablage (siehe M4-RD-01); die Caches werden danach neu aufgebaut.
- Stand M4-RD-01:
  - Ein Ebenen-Tile hat einen Atlasplatz, eine komprimierte Kopie in der Ablage (`TileStore`) oder beides. Das Format der Kopie ist das der Tile-Dateien; Geladenes geht deshalb unverändert in die Ablage und kommt erst beim Gebrauch auf die GPU.
  - Über dem GPU-Budget verlassen am längsten unbenutzte Tiles den Atlas, die aktive Ebene bleibt. Die Ablage hat ihr eigenes Budget im Arbeitsspeicher, der Rest liegt in einer namenlosen Datei im Cache-Ordner.
  - Lehnt die GPU eine Atlasseite ab, wird ausgelagert und noch einmal versucht. Scheitert das, wirft der Renderer `GpuFailure`.
  - Fällt das Gerät aus (`rhi::Device::lost`) und lagen nicht alle Ebenen in der Ablage, endet die Sitzung (`Engine::sessionLoss`): kein Zeichnen, kein Export. Die App öffnet dann den gespeicherten Stand mit einer neuen Engine. Nach zwei Ausfällen von Vulkan im selben Prozess übernimmt GLES.
- Noch offen:
  - Undo-Tiles auf dem Gerätespeicher; sie liegen komprimiert im Arbeitsspeicher, begrenzt auf 256 MB.
  - Strich-Puffer in Leinwandgröße statt nur der berührten Tiles; für sehr große Leinwände nötig.
  - Mipmaps für starkes Herauszoomen (mit Pan/Zoom, M1-IN-02).
  - Instanziertes Zeichnen der Tiles bei sehr vielen Tiles pro Frame.

## 5. Dokumentmodell

```kotlin
class Document(
    val id: DocumentId,
    val size: IntSize,
    val dpi: Float,
    val colorProfile: ColorProfile,
    val bitDepth: BitDepth,
    val root: GroupLayer,          // Ebenenbaum
    val background: Background,
    val guides: GuideSettings,
    val animation: AnimationSettings?,
    val savedSelections: List<SavedSelection>,
    val stats: CanvasStats,
)
```
- Pixel-Daten liegen ausschließlich im Native-Kern, referenziert über `LayerId` → `TileGrid` (nativ)
- Kotlin hält nur Metadaten; Vorschaubilder über Native-Callback als `HardwareBuffer`
- Stand M1-LY-01:
  - `Document` ist unveränderlich: Rasterebenen von unten nach oben, aktive Ebene, Hintergrund (Farbe, sichtbar), fortlaufende LayerIds, die nie wiederverwendet werden.
  - Nach jeder Änderung übergibt `EngineFacade.setDocument` den ganzen Stapel. Der Native-Kern gleicht über die LayerIds ab: neue Ebenen entstehen leer, entfernte geben ihre Tiles frei.
  - Ändern sich Reihenfolge oder aktive Ebene, werden die Caches neu aufgebaut; geänderte Eigenschaften einer Ebene betreffen nur deren Tiles.
  - Die übrigen Felder oben folgen mit ihren Paketen.
- Stand M1-LY-03:
  - Änderungen gehen als geordnete Befehle an den Render-Thread: Stapel übernehmen, Pixel kopieren (Duplizieren), zusammenführen, leeren.
  - Pixel-Befehle beziehen sich auf den Stapel zum Zeitpunkt ihres Aufrufs. Duplizieren heißt: erst den Stapel mit der neuen Ebene, dann kopieren. Zusammenführen heißt: erst zusammensetzen, dann den Stapel ohne die oberen Ebenen.
  - Braucht ein Befehl die GPU und es gibt gerade kein Gerät, warten er und alle folgenden bis zum nächsten Frame.
  - Den Ablauf bündelt `CanvasController` (App).
  - Zusammenführen backt Deckkraft und Füllmethoden isoliert ein (Ergebnis „Normal", 100 %) und schließt ausgeblendete Ebenen ein, damit kein Inhalt verloren geht.
  - Vorschaubilder (128 px) rechnet der Render-Thread nach Änderungen (höchstens zwei pro Frame) und liest sie zurück; die App holt sie viermal pro Sekunde ab.

## 6. Commands & Undo

```kotlin
sealed interface Command {
    val label: Int // @StringRes für Undo-Banner
    suspend fun apply(ctx: DocContext)
    suspend fun revert(ctx: DocContext)
}
// Beispiele: StrokeCommand, AddLayer, DeleteLayer, MoveLayer, SetBlendMode, Transform, ApplyFilter, Fill, ClearLayer, MergeDown …
```
- Pixeländernde Commands speichern **Tile-Snapshots vorher** (Copy-on-Write: nur berührte Tiles, nativ, LZ4)
- Undo-Stack mit Speicherbudget; älteste Einträge werden auf Disk ausgelagert, über Limit verworfen
- Gruppierung: Mehrschritt-Operationen (Transformationssitzung) = ein Undo-Eintrag
- Jeder Commit triggert: Autosave-Dirty-Flag, Zeitraffer-Frame, Vorschau-Invalidierung

**Stand M1-UI-01 (umgesetzt):**
- Statt Command-Objekten mit apply/revert hält `History` (`:core:document`) unveränderliche Dokumentzustände: `DocumentStep(before, after, record?)` für Ebenen-Änderungen, `StrokeStep(record, layerId)` für Striche. Deckkraft-Änderungen werden zu einem Schritt zusammengefasst. Kapazität 250 Schritte.
- Pixel liegen nativ in **Swap-Records** (`undo.h`): je berührtem Tile der Inhalt *vor* der Änderung. Rückgängig und Wiederholen sind dieselbe Operation (gespeicherten mit aktuellem Inhalt tauschen), es gibt pro Änderung nur eine Kopie. Striche werden nativ ab 1 nummeriert und per Ereignis an Kotlin gemeldet, Dokument-Befehle (Leeren, Zusammenführen) nummeriert Kotlin ab 2⁴⁰.
- Gelöschte Ebenen wandern in einen Friedhof und behalten ihre Pixel, bis `RetainHistory` meldet, dass die Historie sie nicht mehr erreicht; erst dann werden Ebenen, Tiles und Records freigegeben.
- **Zwei Stufen:** beim Übernehmen wird das alte Tile nur per Zeichenaufruf in einen Undo-Atlas kopiert (kein Warten auf die GPU). Ruht der Stift ≥ 300 ms, liest der Render-Thread je 100 ms bis zu 4 Kopien zurück und legt sie LZ4-komprimiert ab. Vor dem Freigeben des Geräts (App-Wechsel) wird alles zurückgelesen.
- Speicherbudget 256 MB (GPU-Kopien zählen unkomprimiert): darüber verwirft die App die ältesten Schritte. Auslagern auf Disk folgt später, der 2-Finger-Tipp mit M1-IN-02.

## 7. Eingabe (`:core:input`)

```
MotionEvent → InputClassifier (Stylus | Finger | Eraser | Palm)
            → GestureRecognizer (Undo-Tipp, Pinch/Rotate, Scrub, Hold) für Finger
            → StrokeInput (Stylus/Finger-Malen) → Ringbuffer → Native
```
- Palm Rejection: Ignoriere Touch mit `TOOL_TYPE_FINGER` während Stylus in Hover/Kontakt, plus `getTouchMajor()`-Schwelle und `FLAG_CANCELED`
- Gestenerkennung zeitbasiert (Tipp < 250 ms, Bewegung < 10 dp)
- Konfiguration aus Gesten-Einstellungen (DataStore)

**Stand M1-IN-02 (umgesetzt):** `CanvasTouchRouter` (`:core:input`) verteilt MotionEvents auf `MotionEventSampler` (Malen) und `GestureRecognizer` (reine Logik ohne Android, JVM-getestet). Die Ansicht (`CanvasViewport`, Zoom/Drehung/Lage) hält Kotlin und übergibt sie als `ViewTransform` an den Kern; eingepasst rechnet der Kern selbst. Der Renderer zeichnet die Leinwand in Leinwandpixeln mit einer affinen Abbildung je Quad (`Device::setQuadTransform`), dieselbe Abbildung invertiert ordnet die Eingabe zu.

## 8. Persistenz
- App-Daten: Room (Galerie-Index, Stacks, Sortierung, Vorlagen), DataStore (Einstellungen)
- Leinwände: Verzeichnis pro Leinwand im internen Speicher (Spec 09), Pinsel/Paletten als Dateien
- Backup: Android Auto Backup ausgeschlossen für Leinwände (Größe); stattdessen Export/Import „Gesamtsicherung" (ZIP)

## 9. Abhängigkeiten (Lizenz-geprüft)

| Bibliothek | Zweck | Lizenz |
|---|---|---|
| Jetpack Compose, Hilt, Room, DataStore | UI/DI/DB | Apache-2.0 |
| androidx.graphics:graphics-core | Front-Buffer | Apache-2.0 |
| androidx.input:input-motionprediction | Prediction | Apache-2.0 |
| HarfBuzz | Text-Shaping | MIT |
| FreeType | Font-Rendering | FTL (BSD-artig) |
| LZ4 | Kompression | BSD-2 |
| libspng / libjpeg-turbo / libwebp | Bildcodecs | BSD / BSD-artig |
| glslang / SPIRV-Cross | Shader-Toolchain (Build) | BSD-3 / Apache-2.0 |
| Filament (optional, 3D) | PBR-Renderer | Apache-2.0 |
| GoogleTest | Tests | BSD-3 |

## 10. Projektstruktur (Ziel)

```
/app
/core/{ui,document,input,io,media}
/feature/{gallery,canvas,brushstudio,color,layers,adjustments,selection,transform,text,animation,settings}
/native/engine/{src,include,shaders,tests}
/assets/{brushes,grains,shapes,gradients,palettes}   # nur eigene/CC0-Assets
/schemas
/tools/{golden.sh,run-native-tests-on-device.sh}       # Golden-Vergleich; Aufzeichnung über EngineFacade (seit M1-QA-01)
/docs /specs /android
```

## 11. Risiken & Gegenmaßnahmen

| Risiko | Gegenmaßnahme |
|---|---|
| Treiberfehler Vulkan auf einzelnen GPUs | GLES-Fallback, Blockliste, frühe Tests auf Mali/Adreno/Xclipse |
| Hohe Latenz auf Geräten ohne Front-Buffer-Support | Prediction aggressiver, Messung pro Gerät |
| RAM-Grenzen bei großen Leinwänden | Tile-Auslagerung, dynamisches Ebenen-Limit |
| Pinsel-Feeling weicht ab | Früher Künstler:innen-Beta-Test, Golden-Referenzen, iteratives Tuning |
| Rechtliche Risiken (Interop-Import, Look & Feel) | Juristische Prüfung vor 1.0, eigenständiges Design |
| Stift-Unterschiede (EMR vs. USI vs. AES) | Kalibrierungsassistent: Druckkurve + Neigungstest beim ersten Start |
