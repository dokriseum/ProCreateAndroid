#pragma once

#include <atomic>
#include <chrono>
#include <condition_variable>
#include <cstdint>
#include <deque>
#include <optional>
#include <string>
#include <unordered_map>
#include <vector>
#include <cstdint>
#include <functional>
#include <memory>
#include <mutex>
#include <thread>

#include "atelier/brush.h"
#include "atelier/frame_budget.h"
#include "atelier/input.h"
#include "atelier/latency.h"
#include "atelier/recording.h"
#include "atelier/layer_stack.h"
#include "atelier/renderer.h"
#include "atelier/rhi/rhi.h"
#include "atelier/spsc_ring_buffer.h"
#include "atelier/types.h"
#include "atelier/vsync.h"

namespace atelier {

class Renderer;

/// Zeichenfläche, auf die der Kern rendert. Android: ANativeWindow; Tests: Attrappe.
class RenderSurface {
public:
    virtual ~RenderSurface() = default;
    virtual int32_t width() const = 0;
    virtual int32_t height() const = 0;
};

enum class EngineState {
    Idle,   ///< keine Oberfläche, nichts zu rendern
    Ready,  ///< Oberfläche angebunden
};

/// Erzeugt das GPU-Gerät für eine Oberfläche. Wird auf dem Render-Thread aufgerufen; nullptr = fehlgeschlagen.
using DeviceFactory = std::function<std::unique_ptr<rhi::Device>(RenderSurface&)>;

/// Lebenszyklus des Native-Kerns: eine Instanz pro geöffneter Leinwand.
///
/// Mit DeviceFactory läuft ein eigener Render-Thread (Architektur §3), der das Gerät besitzt
/// und Frames zeichnet. Ohne Factory wird nur der Oberflächenzustand verwaltet (Host-Tests).
/// Alle öffentlichen Methoden sind thread-sicher; pushInput darf nur von einem Thread aus aufgerufen werden.
class Engine {
public:
    /// deepColor: 16-Bit-Leinwand (Renderer::Renderer).
    explicit Engine(DeviceFactory deviceFactory = nullptr, SurfaceSize canvasSize = kDefaultCanvasSize,
                    bool deepColor = false);
    ~Engine();

    Engine(const Engine&) = delete;
    Engine& operator=(const Engine&) = delete;

    /// Bindet eine Oberfläche an; eine bereits angebundene wird vorher freigegeben.
    void attachSurface(std::unique_ptr<RenderSurface> surface);

    /// Gibt die Oberfläche frei. Blockiert, bis der Render-Thread das Gerät zerstört hat,
    /// damit die Oberfläche danach gefahrlos vom System entfernt werden kann.
    void detachSurface();

    /// Neue Größe der angebundenen Oberfläche; löst einen Frame aus.
    /// false, wenn keine angebunden ist oder die Größe ungültig ist.
    bool resize(int32_t width, int32_t height);

    /// Fordert einen neuen Frame an (wirkungslos ohne Oberfläche).
    void requestRender();

    EngineState state() const;
    SurfaceSize surfaceSize() const;

    /// Zählt jede Anbindung; der Render-Thread erkennt daran einen Oberflächenwechsel.
    uint64_t surfaceGeneration() const;

    /// Anzahl gezeichneter Frames (Diagnose und Tests).
    uint64_t framesRendered() const;

    /// Übergibt Eingabe-Samples an den Render-Thread, ohne auf ihn zu warten (lock-freier Ringpuffer).
    /// Nur von genau einem Thread aufrufen (Main-Thread). Gibt die Anzahl angenommener Samples zurück;
    /// ist die Warteschlange voll, wird der Rest verworfen und in inputStats().dropped gezählt.
    size_t pushInput(const InputSample* samples, size_t count);

    InputStats inputStats() const;

    /// Takt der Anzeige (Spec 13 §1.3): damit beginnt höchstens ein Frame je Bild der Anzeige, und keiner, solange die
    /// GPU noch an zweien arbeitet. Das erste Bild nach einer Pause wartet nicht. Im Front-Buffer-Betrieb gibt es keine
    /// Warteschlange, dort zählt nur die Latenz: ohne Takt. Vor dem ersten attachSurface aufrufen.
    using VsyncFactory = std::function<std::unique_ptr<VsyncSource>(VsyncSource::Tick)>;
    void setVsync(const VsyncFactory& factory);
    /// Bildrate der Vorschau begrenzen (Wärme, Energiesparen); 0 = ohne Grenze. Eingabe wird weiter vollständig und
    /// sofort verarbeitet.
    void setPreviewRate(int32_t framesPerSecond);

    /// Zeichnet alles bisher Eingegebene fertig; danach liegen alle abgesetzten Striche als Ereignis bereit
    /// (takeStrokeEvents). Kehrt sofort zurück, wenn nichts wartet oder es kein Gerät gibt; false nach der Zeitgrenze.
    bool finishStrokes(int timeoutMillis = 3000);

    /// Messung für das Performance-Gate (Spec 10 §2), seit dem letzten Abruf.
    struct StrokeStats {
        int64_t frames = 0;
        double slowestFrameMs = 0.0;  ///< Render-Thread oder GPU, je nachdem was länger dauerte
        double settleMs = 0.0;        ///< längste Zeit vom Absetzen bis zum fertig übernommenen Strich
        bool pending = false;         ///< es wartet noch Eingabe oder Stricharbeit
    };
    StrokeStats takeStrokeStats();

    /// Übergibt den Ebenenstapel des Dokuments an den Render-Thread (asynchron, der jeweils jüngste gilt).
    /// Wird vor danach eintreffender Eingabe angewendet: ein Strich nach dem Ebenenwechsel landet auf der neuen.
    void setLayers(LayerStack stack) { submit(DocumentCommand::sync(std::move(stack))); }

    /// Übergibt eine Dokument-Änderung an den Render-Thread; Befehle werden in Aufrufreihenfolge ausgeführt,
    /// vor danach eintreffender Eingabe.
    void submit(DocumentCommand command);

    /// Ansicht aus den Gesten (Zoom, Drehung, Lage); nullptr = Leinwand einpassen. Der jüngste Aufruf gilt.
    void setView(const ViewTransform* view);

    /// Pinsel für folgende Striche (Größe, Deckkraft, Farbe aus Seitenleiste und Farbpanel); der jüngste gilt.
    void setBrush(const BrushParams& brush);

    /// Zeichenhilfe (Spec 08 §1) für folgende Striche: Assistiertes Zeichnen und Symmetrie; die jüngste gilt.
    void setGuide(GuideParams guide);

    /// 3D-Malen (Spec 08 §8): Modell der 3D-Ansicht; nullptr entfernt es. Baut den Strahltest-Baum auf dem
    /// aufrufenden Thread.
    void setModel(std::shared_ptr<const Model3D> model);
    /// Ansicht und Licht der 3D-Ansicht; die jüngste gilt.
    void setScene(const Scene3D& scene);
    /// Strahltest an einem Bildschirmpunkt der aktuellen Oberfläche mit der zuletzt gesetzten Szene (ohne Warten).
    std::optional<Model3D::Hit> pick3D(float x, float y, bool anyPart) const;

    /// Sichtbarkeit der Auswahlmaske 0..1 (Spec 02 §4); gilt ab dem nächsten Frame.
    void setSelectionVisibility(float visibility);
    /// Farbe der Arbeitsfläche um die Leinwand als 0xAARRGGBB, immer deckend (Spec 13 §8.1).
    void setWorkspaceColor(uint32_t argb);
    void setSpeedDistance(float pxPerSecond);

    /// Form- oder Körnungsbild für Pinsel (Renderer::defineBrushImage); wird vor dem nächsten Pinsel übernommen.
    void defineBrushImage(int32_t id, BrushImage image);
    /// Papier der Leinwand (Renderer::setPaper); gilt für Striche, die danach beginnen.
    void setPaper(const Paper& paper);

    /// Beginnt eine Strich-Aufzeichnung (Spec 10 §4) mit dem aktuellen Pinsel, der Ansicht und den Pinselbildern.
    /// Eine laufende Aufzeichnung beginnt von vorn. Blockiert, bis alles vorher Übergebene angewendet ist; was danach
    /// übergeben wird, gehört zur Aufzeichnung (Aufrufe vom selben Thread wie pushInput).
    void startRecording();
    /// Beendet die Aufzeichnung, sobald alles bisher Übergebene angewendet ist, und liefert sie als JSON; leer, wenn
    /// keine lief. Blockiert bis dahin (kurz: der Render-Thread arbeitet nur Wartendes ab).
    std::string stopRecording();

    /// Vorschaubild einer Ebene (RGBA8 premultiplied, Zeile 0 oben). Liefert false, wenn es keins gibt oder seine
    /// Version nicht neuer als knownVersion ist; sonst werden die Ausgabeparameter gefüllt.
    bool thumbnail(int64_t layerId, uint64_t knownVersion, std::vector<uint8_t>& rgba, int32_t& width,
                   int32_t& height, uint64_t& version) const;

    /// Ergebnis der Pipette: Farbe nicht premultiplied (0..1); inside = false außerhalb der Leinwand.
    struct ColorSample {
        rhi::Color color{0.0f, 0.0f, 0.0f, 0.0f};
        bool inside = false;
        uint64_t serial = 0;  ///< Nummer der Anfrage, zu der es gehört
    };
    /// Fragt die Farbe an Oberflächenpunkt (x, y) an (Spec 05 §2): fertiges Bild oder nur aktive Ebene, Mittelwert
    /// über size × size Leinwandpixel. Asynchron: das Ergebnis entsteht nach dem nächsten Frame; ältere, noch
    /// unbeantwortete Anfragen werden ersetzt. Liefert die Nummer der Anfrage.
    uint64_t requestColorSample(float x, float y, bool activeLayerOnly, int32_t size);
    /// Holt das jüngste noch nicht abgeholte Ergebnis; false, wenn keins da ist.
    bool takeColorSample(ColorSample& out);

    /// Speichern (Spec 09 §1): geänderte Tiles seit dem letzten Aufruf und alle Tiles der Ebenen in fullLayers, sobald
    /// alles vorher Übergebene angewendet ist (Renderer::exportTiles). Blockiert; nicht auf dem Main-Thread aufrufen.
    /// nullopt, wenn der Render-Thread nicht rechtzeitig antwortet oder die Engine endet – dann bleibt alles vorgemerkt.
    struct Export {
        std::vector<TileData> tiles;
        /// Vorschaubild des fertigen Bilds (RGBA8 premultiplied), lange Kante höchstens thumbnailSide; leer ohne
        /// Gerät (App im Hintergrund) oder wenn keins verlangt war.
        std::vector<uint8_t> thumbnail;
        int32_t thumbnailWidth = 0;
        int32_t thumbnailHeight = 0;
    };
    std::optional<Export> exportTiles(std::vector<int64_t> fullLayers, int32_t thumbnailSide = 0,
                                      int timeoutMillis = 15000);

    /// Das fertige Bild in voller Größe (Teilen, Spec 09 §3): RGBA8 premultiplied, Zeile 0 oben, sobald alles vorher
    /// Übergebene angewendet ist. Ändert nichts am Speicherstand. Blockiert; nicht auf dem Main-Thread aufrufen.
    /// nullopt ohne Antwort; leere Pixel ohne Gerät (App im Hintergrund).
    struct Image {
        std::vector<uint8_t> rgba;
        int32_t width = 0;
        int32_t height = 0;
        bool half = false;  ///< rgba ist RGBA16F (nur readImageNative)
    };
    std::optional<Image> readImage(int timeoutMillis = 15000);
    /// Wie readImage, aber im Speicherformat der Ebenen (Renderer::readCanvasNative): half = true heißt RGBA16F,
    /// 8 Byte je Pixel (16-Bit-Export).
    std::optional<Image> readImageNative(int timeoutMillis = 15000);
    /// Wie readImage bzw. readImageNative, aber ohne das sichtbare Papier (Renderer::CanvasView::Plain).
    std::optional<Image> readImagePlain(bool native, int timeoutMillis = 15000);
    /// Liegen die Ebenen in 16 Bit? Gewünscht beim Erzeugen; nach dem ersten Gerät das tatsächliche Ergebnis.
    bool deepColor() const { return deepColor_.load(std::memory_order_relaxed); }
    /// Druckvorschau (ColorProof); 0 = aus.
    void setColorProof(int32_t model);
    /// Werteansicht und Glättung bei starkem Zoom (Spec 13 §2.2), nur Anzeige.
    void setViewAids(const ViewAids& aids);
    /// Auswahl (Spec 06 §1) wie readImage, aber als Maske mit 1 Byte je Pixel; leere rgba = keine Auswahl.
    std::optional<Image> readSelection(int timeoutMillis = 15000);
    /// Kopieren (Spec 02 §6): Pixel einer Ebene wie readImage; leere rgba ohne Gerät oder ohne diese Ebene.
    std::optional<Image> readLayer(int64_t layerId, int timeoutMillis = 15000);
    /// Wie readLayer, aber durch Filterebenen (Renderer::readFiltered).
    std::optional<Image> readFiltered(int64_t layerId, int timeoutMillis = 15000);
    /// Bild der 3D-Ansicht mit scene (RGBA8 premultiplied, Zeile 0 oben); blockiert wie readImage. Leere rgba ohne
    /// Gerät oder Modell.
    std::optional<Image> readView3D(const Scene3D& scene, int32_t width, int32_t height, int timeoutMillis = 15000);
    /// Zeitraffer (Spec 08 §7): fertiges Bild nach dem nächsten Frame aufnehmen, lange Kante höchstens maxSide
    /// (RGBA8 premultiplied, Zeile 0 oben). Asynchron und ohne Warten: Ergebnisse liegen in einer kleinen Schlange,
    /// bei Überlauf fällt das älteste weg. Mehrere Anforderungen vor dem nächsten Frame ergeben ein Bild.
    void requestFrameCapture(int32_t maxSide);
    /// Ältestes aufgenommenes Bild; false, wenn keins wartet.
    bool takeFrameCapture(Image& out);
    /// Abmessungen des ältesten wartenden Bilds, ohne es zu entnehmen; false ohne.
    bool peekFrameCapture(int32_t& width, int32_t& height) const;
    static constexpr size_t kMaxFrameCaptures = 6;

    /// Referenzfenster (Spec 08 §5): verkleinerte Gesamtansicht nach dem nächsten Frame; ersetzt ein noch nicht
    /// abgeholtes Bild (es zählt nur das neueste). Getrennt vom Zeitraffer, damit sich beide nichts wegnehmen.
    void requestPreview(int32_t maxSide);
    bool takePreview(Image& out);
    bool peekPreview(int32_t& width, int32_t& height) const;

    /// Rahmen des Inhalts der laufenden Transformation (Spec 06 §2), sobald alles vorher Übergebene angewendet ist;
    /// leer ohne Inhalt, nullopt ohne Antwort.
    std::optional<rhi::Rect> readTransformBounds(int timeoutMillis = 15000);

    /// Übernommener Strich: Pixel-Eintrag für Rückgängig und betroffene Ebene.
    struct StrokeEvent {
        uint64_t record = 0;
        int64_t layerId = 0;
    };
    /// Holt bis zu maxCount übernommene Striche (älteste zuerst, Reihenfolge wie auf dem Render-Thread);
    /// der Rest bleibt für den nächsten Aufruf.
    std::vector<StrokeEvent> takeStrokeEvents(size_t maxCount = SIZE_MAX);

    /// QuickShape (Spec 08 §2): jüngste übernommene oder bearbeitete Form, seit dem letzten Abholen. false ohne.
    bool takeShapeEvent(Renderer::ShapeEvent& out);

    /// Speicher der Undo-Snapshots in Bytes, Stand nach dem letzten Frame bzw. Befehl.
    /// GpuLost: Treiber-Reset oder Kontext verloren; OutOfMemory: die GPU fasst die Leinwand nicht. In beiden Fällen
    /// zeichnet und exportiert diese Engine nichts mehr – weitergearbeitet wird mit einer neuen aus dem gespeicherten Stand.
    enum class SessionLoss : int32_t { None = 0, GpuLost = 1, OutOfMemory = 2 };
    SessionLoss sessionLoss() const { return static_cast<SessionLoss>(loss_.load(std::memory_order_acquire)); }
    /// Siehe Renderer::setMemoryBudget.
    void setMemoryBudget(size_t gpuBytes, size_t storeBytes, std::string directory);
    /// Siehe Renderer::trimMemory; wirkt auf dem Render-Thread, wartet nicht.
    void trimMemory(Renderer::Pressure pressure);

    size_t historyBytes() const { return historyBytes_.load(std::memory_order_relaxed); }
    /// Eine übernommene Füllung rechnet oder wächst noch (Spec 13 §4.1).
    bool fillCommitting() const { return fillCommitting_.load(std::memory_order_relaxed); }

    /// Anzahl der Ebenen nach dem letzten angewendeten Abgleich (Diagnose und Tests).
    size_t appliedLayerCount() const { return appliedLayers_.load(std::memory_order_relaxed); }

    /// Latenz vom jüngsten gezeichneten Eingabe-Sample bis Übergabe bzw. Anzeige (Latenz-Overlay, M0-QA-01).
    LatencyStats latencyStats() const { return latency_.stats(); }

    /// Für das lokale Protokoll: Name der GPU und die Bilder seit dem letzten Abruf (Dauer auf dem Render-Thread).
    struct Diagnostics {
        std::string gpu;
        int64_t frames = 0;
        int64_t slowFrames = 0;  ///< länger als kSlowFrameNanos
        double slowestMs = 0.0;
    };
    static constexpr int64_t kSlowFrameNanos = 50'000'000;
    Diagnostics takeDiagnostics();

    /// true, solange das aktuelle Gerät im Front-Buffer-Betrieb zeichnet (Diagnose).
    bool frontBufferActive() const { return frontBufferActive_.load(std::memory_order_relaxed); }

    /// Backend des aktuellen Geräts; None ohne Gerät (Diagnose).
    rhi::Backend backend() const { return static_cast<rhi::Backend>(backend_.load(std::memory_order_relaxed)); }

    /// Plätze der Eingabe-Warteschlange: rund 16 s Stifteingabe bei 500 Hz.
    static constexpr size_t kInputCapacity = 8192;

    /// Höchstzahl direkt nachgezeichneter Frames, solange der Puffer nicht die gemeldete Größe hat.
    static constexpr int kMaxMismatchedFrames = 3;

private:
    void renderLoop();
    /// Erwartet gesperrten Mutex; wartet, bis der Render-Thread sein Gerät freigegeben hat.
    /// Bis endSurfaceChangeLocked erzeugt der Render-Thread kein neues Gerät.
    void beginSurfaceChangeLocked(std::unique_lock<std::mutex>& lock);
    void endSurfaceChangeLocked();
    /// Render-Thread: leert die Eingabe-Warteschlange in den Renderer. Gibt den Zeitstempel des jüngsten
    /// gemessenen (nicht vorhergesagten) Samples zurück, 0 ohne solche.
    int64_t drainInput(Renderer& renderer, SurfaceSize surface);

    DeviceFactory deviceFactory_;
    SurfaceSize canvasSize_;

    mutable std::mutex mutex_;
    std::condition_variable wake_;
    std::unique_ptr<RenderSurface> surface_;
    SurfaceSize size_;
    uint64_t generation_ = 0;
    uint64_t frames_ = 0;
    bool renderRequested_ = false;
    bool surfaceChanging_ = false;
    bool deviceReleased_ = false;
    bool quit_ = false;
    bool inputPending_ = false;
    std::deque<DocumentCommand> commands_;
    BrushParams brush_;
    bool brushPending_ = false;
    GuideParams guide_;
    bool guidePending_ = false;
    std::shared_ptr<const Model3D> model_;  ///< unter mutex_
    bool modelPending_ = false;
    Scene3D scene_;
    bool scenePending_ = false;
    std::optional<std::pair<Scene3D, SurfaceSize>> view3DRequest_;  ///< readView3D statt readImage
    float selectionVisibility_ = 1.0f;
    float speedDistance_ = 0.0f;
    bool speedDistancePending_ = false;
    bool selectionVisibilityPending_ = false;
    std::optional<uint32_t> workspaceColor_;  ///< noch nicht an den Renderer übergeben
    std::vector<std::pair<int32_t, BrushImage>> brushImages_;  ///< noch nicht an den Renderer übergeben
    std::optional<Paper> paper_;                               ///< ebenso
    std::optional<ViewTransform> view_;
    bool viewPending_ = false;
    struct SampleRequest {
        float x = 0.0f;
        float y = 0.0f;
        bool activeLayerOnly = false;
        int32_t size = 1;
        uint64_t serial = 0;
    };
    std::optional<SampleRequest> sampleRequest_;  ///< unter mutex_
    uint64_t sampleSerial_ = 0;
    mutable std::mutex sampleMutex_;
    std::optional<ColorSample> sampleResult_;  ///< unter sampleMutex_
    int32_t captureSide_ = 0;                  ///< unter mutex_: angeforderte Zeitraffer-Aufnahme (0 = keine)
    std::deque<Image> captures_;               ///< unter sampleMutex_
    int32_t previewSide_ = 0;                  ///< unter mutex_
    std::optional<Image> preview_;             ///< unter sampleMutex_
    StrokeRecorder recorder_;  ///< nur auf dem Render-Thread
    bool recordStart_ = false;
    bool recordStop_ = false;
    bool recordDone_ = false;
    std::optional<std::vector<int64_t>> exportRequest_;
    int32_t exportThumbnailSide_ = 0;
    bool exportDone_ = false;
    Export exportResult_;
    bool imageRequest_ = false;
    bool imageSelection_ = false;  ///< readSelection statt readImage
    bool imageTransform_ = false;  ///< readTransformBounds statt readImage
    int64_t imageLayer_ = 0;       ///< readLayer statt readImage (0 = keine)
    bool imageFiltered_ = false;   ///< mit imageLayer_: readFiltered
    bool imageNative_ = false;     ///< readImageNative statt readImage
    bool imagePlain_ = false;      ///< readImagePlain statt readImage
    int32_t colorProof_ = 0;
    bool colorProofPending_ = false;
    std::optional<ViewAids> viewAids_;
    bool imageDone_ = false;
    Image imageResult_;
    std::string recordResult_;

    struct Thumbnail {
        uint64_t version = 0;
        int32_t width = 0;
        int32_t height = 0;
        std::vector<uint8_t> rgba;
    };
    mutable std::mutex thumbnailMutex_;
    std::unordered_map<int64_t, Thumbnail> thumbnails_;
    uint64_t thumbnailVersion_ = 0;

    // Auf dem Heap: 8192 Samples sind zu groß für Engine-Instanzen auf dem Stack (Tests).
    std::unique_ptr<SpscRingBuffer<InputSample, kInputCapacity>> input_ =
        std::make_unique<SpscRingBuffer<InputSample, kInputCapacity>>();
    std::atomic<uint64_t> inputReceived_{0};
    std::atomic<uint64_t> inputDropped_{0};

    LatencyTracker latency_;
    std::mutex diagnosticsMutex_;
    Diagnostics diagnostics_;
    StrokeStats strokeStats_;  ///< unter diagnosticsMutex_
    std::atomic<bool> frontBufferActive_{false};
    std::atomic<int32_t> backend_{0};
    std::atomic<bool> deepColor_{false};
    std::atomic<size_t> appliedLayers_{1};
    std::atomic<size_t> historyBytes_{0};
    std::atomic<bool> fillCommitting_{false};
    mutable std::mutex eventMutex_;
    std::vector<StrokeEvent> strokeEvents_;
    std::optional<Renderer::ShapeEvent> shapeEvent_;  ///< unter eventMutex_

    /// Warum die Sitzung des Kerns endete (SessionLoss), 0 = läuft.
    std::atomic<int32_t> loss_{0};
    struct MemoryBudget {
        size_t gpuBytes = 0;
        size_t storeBytes = 0;
        std::string directory;
    };
    std::optional<MemoryBudget> memoryBudget_;         ///< noch nicht übernommen (unter mutex_)
    std::optional<Renderer::Pressure> pressure_;       ///< ebenso
    bool exportOk_ = false;

    using Clock = std::chrono::steady_clock;
    /// Bis dahin beginnt kein Frame (Takt der Anzeige, begrenzte Bildrate). Erwartet gesperrten Mutex.
    Clock::time_point heldUntilLocked() const;
    /// Nächsten Frame erst beim nächsten Bild der Anzeige beginnen. Erwartet gesperrten Mutex.
    void waitForVsyncLocked();
    bool strokesOpen_ = false;    ///< Eingabe oder Stricharbeit wartet womöglich noch
    bool finishRequest_ = false;  ///< finishStrokes
    bool finishDone_ = false;
    bool vsyncWaiting_ = false;
    Clock::time_point vsyncDeadline_{};  ///< kommt bis dahin kein Tick (Bildschirm aus), geht es ohne weiter
    int64_t vsyncNanos_ = 0;
    int64_t previewNanos_ = 0;
    Clock::time_point nextFrameAt_{};
    uint64_t knownStroke_ = 0;  ///< jüngster abgeholter Strich (unter eventMutex_)
    int64_t upNanos_ = 0;       ///< nur Render-Thread: ältestes Absetzen, dessen Strich noch nicht fertig ist

    std::thread renderThread_;
    /// Zuletzt: wird zuerst zerstört, danach kommt kein Tick mehr.
    std::unique_ptr<VsyncSource> vsync_;
};

}  // namespace atelier
