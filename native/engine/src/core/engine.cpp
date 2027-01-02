#include "atelier/engine.h"

#include <cstring>

#include <algorithm>
#include <chrono>
#include <iterator>
#include <utility>

#include "atelier/renderer.h"

#if defined(__ANDROID__)
#include <android/trace.h>
#endif

namespace {
// Spur je gezeichnetem Frame (Spec 10 §2): das Benchmark-Modul misst daran Frame-Dauer und -Anzahl.
struct FrameTrace {
    FrameTrace() {
#if defined(__ANDROID__)
        ATrace_beginSection("atelier.frame");
#endif
    }
    ~FrameTrace() {
#if defined(__ANDROID__)
        ATrace_endSection();
#endif
    }
    FrameTrace(const FrameTrace&) = delete;
    FrameTrace& operator=(const FrameTrace&) = delete;
};
}  // namespace

namespace atelier {

Engine::Engine(DeviceFactory deviceFactory, SurfaceSize canvasSize, bool deepColor)
    : deviceFactory_(std::move(deviceFactory)), canvasSize_(canvasSize) {
    deepColor_.store(deepColor, std::memory_order_relaxed);
    if (deviceFactory_) {
        renderThread_ = std::thread(&Engine::renderLoop, this);
    }
}

Engine::~Engine() {
    {
        std::lock_guard lock(mutex_);
        quit_ = true;
    }
    wake_.notify_all();
    if (renderThread_.joinable()) {
        renderThread_.join();
    }
    surface_.reset();
}

void Engine::attachSurface(std::unique_ptr<RenderSurface> surface) {
    std::unique_ptr<RenderSurface> old;
    std::unique_lock lock(mutex_);
    if (surface_) {
        beginSurfaceChangeLocked(lock);
        old = std::move(surface_);
    }
    surface_ = std::move(surface);
    if (surface_) {
        size_ = {surface_->width(), surface_->height()};
        ++generation_;
        renderRequested_ = true;
    } else {
        size_ = {};
    }
    endSurfaceChangeLocked();
    lock.unlock();
    // Freigabe außerhalb der Sperre: ANativeWindow_release kann blockieren.
    old.reset();
    wake_.notify_all();
}

void Engine::detachSurface() {
    std::unique_ptr<RenderSurface> old;
    {
        std::unique_lock lock(mutex_);
        if (!surface_) {
            return;
        }
        beginSurfaceChangeLocked(lock);
        old = std::move(surface_);
        size_ = {};
        endSurfaceChangeLocked();
    }
    wake_.notify_all();
    // Freigabe außerhalb der Sperre: ANativeWindow_release kann blockieren.
    old.reset();
}

void Engine::beginSurfaceChangeLocked(std::unique_lock<std::mutex>& lock) {
    surfaceChanging_ = true;
    if (!renderThread_.joinable()) {
        return;
    }
    deviceReleased_ = false;
    wake_.notify_all();
    wake_.wait(lock, [this] { return deviceReleased_; });
}

void Engine::endSurfaceChangeLocked() {
    surfaceChanging_ = false;
}

bool Engine::resize(int32_t width, int32_t height) {
    {
        std::lock_guard lock(mutex_);
        if (!surface_ || width <= 0 || height <= 0) {
            return false;
        }
        size_ = {width, height};
        renderRequested_ = true;
    }
    wake_.notify_all();
    return true;
}

void Engine::requestRender() {
    {
        std::lock_guard lock(mutex_);
        if (!surface_) {
            return;
        }
        renderRequested_ = true;
    }
    wake_.notify_all();
}

EngineState Engine::state() const {
    std::lock_guard lock(mutex_);
    return surface_ ? EngineState::Ready : EngineState::Idle;
}

SurfaceSize Engine::surfaceSize() const {
    std::lock_guard lock(mutex_);
    return size_;
}

uint64_t Engine::surfaceGeneration() const {
    std::lock_guard lock(mutex_);
    return generation_;
}

uint64_t Engine::framesRendered() const {
    std::lock_guard lock(mutex_);
    return frames_;
}

size_t Engine::pushInput(const InputSample* samples, size_t count) {
    const size_t accepted = input_->push(samples, count);
    if (accepted < count) {
        inputDropped_.fetch_add(count - accepted, std::memory_order_relaxed);
    }
    if (accepted > 0) {
        const bool draws = std::any_of(samples, samples + accepted, [](const InputSample& s) {
            return s.phase != InputPhase::Hover && s.phase != InputPhase::HoverExit;
        });
        {
            // Kurz sperren, sonst kann das Wecken zwischen Prüfung und Einschlafen des Render-Threads verloren gehen.
            std::lock_guard lock(mutex_);
            inputPending_ = true;
            strokesOpen_ = strokesOpen_ || draws;
        }
        wake_.notify_all();
    }
    return accepted;
}

void Engine::setVsync(const VsyncFactory& factory) {
    vsync_ = factory([this](int64_t intervalNanos) {
        {
            std::lock_guard lock(mutex_);
            vsyncWaiting_ = false;
            if (intervalNanos > 0) vsyncNanos_ = intervalNanos;
        }
        wake_.notify_all();
    });
}

void Engine::setPreviewRate(int32_t framesPerSecond) {
    std::lock_guard lock(mutex_);
    previewNanos_ = framesPerSecond > 0 ? 1'000'000'000 / framesPerSecond : 0;
    if (previewNanos_ == 0) nextFrameAt_ = {};
    wake_.notify_all();
}

Engine::Clock::time_point Engine::heldUntilLocked() const {
    return vsyncWaiting_ ? std::max(nextFrameAt_, vsyncDeadline_) : nextFrameAt_;
}

void Engine::waitForVsyncLocked() {
    vsyncWaiting_ = true;
    vsyncDeadline_ = Clock::now() + std::chrono::milliseconds(100);
    vsync_->request();
}

bool Engine::finishStrokes(int timeoutMillis) {
    std::unique_lock lock(mutex_);
    if (!renderThread_.joinable() || !strokesOpen_ || !surface_) return true;
    finishRequest_ = true;
    finishDone_ = false;
    wake_.notify_all();
    if (!wake_.wait_for(lock, std::chrono::milliseconds(timeoutMillis), [this] { return finishDone_ || quit_; })) {
        finishRequest_ = false;
        return false;
    }
    return finishDone_;
}

Engine::StrokeStats Engine::takeStrokeStats() {
    bool pending = false;
    {
        std::lock_guard lock(mutex_);
        pending = strokesOpen_;
    }
    std::lock_guard lock(diagnosticsMutex_);
    StrokeStats result = std::exchange(strokeStats_, StrokeStats{});
    result.pending = pending;
    return result;
}

void Engine::submit(DocumentCommand command) {
    if (command.type == DocumentCommand::Type::RetainHistory) {
        std::lock_guard lock(eventMutex_);
        command.knownStroke = knownStroke_;
    }
    {
        std::lock_guard lock(mutex_);
        // Vorschauen beim Ziehen (ColorDrop-Schwellwert, Anpassungs-Regler, Transformieren): nur die jüngste zählt.
        const bool preview = command.type == DocumentCommand::Type::FillPreview ||
                             command.type == DocumentCommand::Type::AdjustSet ||
                             command.type == DocumentCommand::Type::TransformUpdate;
        if (preview && !commands_.empty() && commands_.back().type == command.type) {
            commands_.back() = std::move(command);
        } else {
            commands_.push_back(std::move(command));
        }
    }
    wake_.notify_all();
}

void Engine::setMemoryBudget(size_t gpuBytes, size_t storeBytes, std::string directory) {
    {
        std::lock_guard lock(mutex_);
        memoryBudget_ = MemoryBudget{gpuBytes, storeBytes, std::move(directory)};
    }
    wake_.notify_all();
}

void Engine::trimMemory(Renderer::Pressure pressure) {
    {
        std::lock_guard lock(mutex_);
        if (!pressure_ || pressure == Renderer::Pressure::Critical) pressure_ = pressure;
    }
    wake_.notify_all();
}

void Engine::setView(const ViewTransform* view) {
    {
        std::lock_guard lock(mutex_);
        if (view != nullptr) {
            view_ = *view;
        } else {
            view_.reset();
        }
        viewPending_ = true;
    }
    wake_.notify_all();
}

void Engine::setBrush(const BrushParams& brush) {
    {
        std::lock_guard lock(mutex_);
        brush_ = brush;
        brushPending_ = true;
    }
    wake_.notify_all();
}

void Engine::setGuide(GuideParams guide) {
    {
        std::lock_guard lock(mutex_);
        guide_ = std::move(guide);
        guidePending_ = true;
    }
    wake_.notify_all();
}

void Engine::setModel(std::shared_ptr<const Model3D> model) {
    {
        std::lock_guard lock(mutex_);
        model_ = std::move(model);
        modelPending_ = true;
    }
    wake_.notify_all();
}

void Engine::setScene(const Scene3D& scene) {
    {
        std::lock_guard lock(mutex_);
        scene_ = scene;
        scenePending_ = true;
    }
    wake_.notify_all();
}

std::optional<Model3D::Hit> Engine::pick3D(float x, float y, bool anyPart) const {
    std::shared_ptr<const Model3D> model;
    Scene3D scene;
    SurfaceSize surface;
    {
        std::lock_guard lock(mutex_);
        model = model_;
        scene = scene_;
        surface = size_;
    }
    if (!model) return std::nullopt;
    if (anyPart) scene.selectedPart = -1;
    return Renderer::pick3D(*model, scene, surface, x, y);
}

std::optional<Engine::Image> Engine::readView3D(const Scene3D& scene, int32_t width, int32_t height,
                                                int timeoutMillis) {
    if (width <= 0 || height <= 0) return std::nullopt;
    {
        std::lock_guard lock(mutex_);
        view3DRequest_ = std::make_pair(scene, SurfaceSize{width, height});
    }
    auto result = readImage(timeoutMillis);
    std::lock_guard lock(mutex_);
    view3DRequest_.reset();
    return result;
}

void Engine::setSpeedDistance(float pxPerSecond) {
    {
        std::lock_guard lock(mutex_);
        speedDistance_ = pxPerSecond;
        speedDistancePending_ = true;
    }
    wake_.notify_all();
}

void Engine::setViewAids(const ViewAids& aids) {
    {
        std::lock_guard lock(mutex_);
        viewAids_ = aids;
        renderRequested_ = true;
    }
    wake_.notify_all();
}

void Engine::setColorProof(int32_t model) {
    {
        std::lock_guard lock(mutex_);
        colorProof_ = model;
        colorProofPending_ = true;
        renderRequested_ = true;
    }
    wake_.notify_all();
}

std::optional<Engine::Image> Engine::readImageNative(int timeoutMillis) {
    {
        std::lock_guard lock(mutex_);
        imageNative_ = true;
    }
    auto result = readImage(timeoutMillis);
    std::lock_guard lock(mutex_);
    imageNative_ = false;
    return result;
}

std::optional<Engine::Image> Engine::readImagePlain(bool native, int timeoutMillis) {
    {
        std::lock_guard lock(mutex_);
        imagePlain_ = true;
        imageNative_ = native;
    }
    auto result = readImage(timeoutMillis);
    std::lock_guard lock(mutex_);
    imagePlain_ = false;
    imageNative_ = false;
    return result;
}

void Engine::setSelectionVisibility(float visibility) {
    {
        std::lock_guard lock(mutex_);
        selectionVisibility_ = visibility;
        selectionVisibilityPending_ = true;
    }
    wake_.notify_all();
}

void Engine::setWorkspaceColor(uint32_t argb) {
    {
        std::lock_guard lock(mutex_);
        workspaceColor_ = argb;
    }
    wake_.notify_all();
}

void Engine::defineBrushImage(int32_t id, BrushImage image) {
    {
        std::lock_guard lock(mutex_);
        brushImages_.emplace_back(id, std::move(image));
    }
    wake_.notify_all();
}

void Engine::setPaper(const Paper& paper) {
    {
        std::lock_guard lock(mutex_);
        paper_ = paper;
    }
    wake_.notify_all();
}

void Engine::startRecording() {
    std::unique_lock lock(mutex_);
    if (!renderThread_.joinable()) return;
    recordStart_ = true;
    wake_.notify_all();
    // Warten, bis alles vorher Übergebene angewendet ist und die Aufzeichnung läuft: was danach kommt, wird
    // aufgezeichnet.
    wake_.wait(lock, [this] { return !recordStart_ || quit_; });
}

std::string Engine::stopRecording() {
    std::unique_lock lock(mutex_);
    if (!renderThread_.joinable()) return {};
    recordStop_ = true;
    recordDone_ = false;
    wake_.notify_all();
    wake_.wait(lock, [this] { return recordDone_ || quit_; });
    recordDone_ = false;
    return std::move(recordResult_);
}

Engine::Diagnostics Engine::takeDiagnostics() {
    std::lock_guard lock(diagnosticsMutex_);
    Diagnostics result = diagnostics_;
    diagnostics_ = Diagnostics{};
    diagnostics_.gpu = result.gpu;
    return result;
}

std::optional<Engine::Export> Engine::exportTiles(std::vector<int64_t> fullLayers, int32_t thumbnailSide,
                                                  int timeoutMillis) {
    std::unique_lock lock(mutex_);
    if (!renderThread_.joinable()) return std::nullopt;
    exportRequest_ = std::move(fullLayers);
    exportThumbnailSide_ = thumbnailSide;
    exportDone_ = false;
    wake_.notify_all();
    if (!wake_.wait_for(lock, std::chrono::milliseconds(timeoutMillis), [this] { return exportDone_ || quit_; }) ||
        !exportDone_) {
        exportRequest_.reset();
        return std::nullopt;
    }
    exportDone_ = false;
    if (!exportOk_) return std::nullopt;
    return std::move(exportResult_);
}

std::optional<rhi::Rect> Engine::readTransformBounds(int timeoutMillis) {
    {
        std::lock_guard lock(mutex_);
        imageTransform_ = true;
    }
    const auto result = readImage(timeoutMillis);
    {
        std::lock_guard lock(mutex_);
        imageTransform_ = false;
    }
    if (!result || result->rgba.size() != 4 * sizeof(float)) return std::nullopt;
    float v[4];
    std::memcpy(v, result->rgba.data(), sizeof(v));
    return rhi::Rect{v[0], v[1], v[2], v[3]};
}

std::optional<Engine::Image> Engine::readSelection(int timeoutMillis) {
    {
        std::lock_guard lock(mutex_);
        imageSelection_ = true;
    }
    auto result = readImage(timeoutMillis);
    std::lock_guard lock(mutex_);
    imageSelection_ = false;
    return result;
}

std::optional<Engine::Image> Engine::readLayer(int64_t layerId, int timeoutMillis) {
    if (layerId == 0) return std::nullopt;
    {
        std::lock_guard lock(mutex_);
        imageLayer_ = layerId;
    }
    auto result = readImage(timeoutMillis);
    std::lock_guard lock(mutex_);
    imageLayer_ = 0;
    return result;
}

std::optional<Engine::Image> Engine::readFiltered(int64_t layerId, int timeoutMillis) {
    {
        std::lock_guard lock(mutex_);
        imageFiltered_ = true;
    }
    auto result = readLayer(layerId, timeoutMillis);
    std::lock_guard lock(mutex_);
    imageFiltered_ = false;
    return result;
}

std::optional<Engine::Image> Engine::readImage(int timeoutMillis) {
    std::unique_lock lock(mutex_);
    if (!renderThread_.joinable()) return std::nullopt;
    imageRequest_ = true;
    imageDone_ = false;
    wake_.notify_all();
    if (!wake_.wait_for(lock, std::chrono::milliseconds(timeoutMillis), [this] { return imageDone_ || quit_; }) ||
        !imageDone_) {
        imageRequest_ = false;
        return std::nullopt;
    }
    imageDone_ = false;
    return std::move(imageResult_);
}

std::vector<Engine::StrokeEvent> Engine::takeStrokeEvents(size_t maxCount) {
    std::lock_guard lock(eventMutex_);
    const size_t count = std::min(maxCount, strokeEvents_.size());
    std::vector<StrokeEvent> events(strokeEvents_.begin(), strokeEvents_.begin() + static_cast<std::ptrdiff_t>(count));
    strokeEvents_.erase(strokeEvents_.begin(), strokeEvents_.begin() + static_cast<std::ptrdiff_t>(count));
    if (!events.empty()) knownStroke_ = events.back().record;
    return events;
}

bool Engine::takeShapeEvent(Renderer::ShapeEvent& out) {
    std::lock_guard lock(eventMutex_);
    if (!shapeEvent_) return false;
    out = std::move(*shapeEvent_);
    shapeEvent_.reset();
    return true;
}

bool Engine::thumbnail(int64_t layerId, uint64_t knownVersion, std::vector<uint8_t>& rgba, int32_t& width,
                       int32_t& height, uint64_t& version) const {
    std::lock_guard lock(thumbnailMutex_);
    const auto it = thumbnails_.find(layerId);
    if (it == thumbnails_.end() || it->second.version <= knownVersion) return false;
    rgba = it->second.rgba;
    width = it->second.width;
    height = it->second.height;
    version = it->second.version;
    return true;
}

InputStats Engine::inputStats() const {
    return {inputReceived_.load(std::memory_order_relaxed), inputDropped_.load(std::memory_order_relaxed)};
}

namespace {

/// CLOCK_MONOTONIC in ns: dieselbe Zeitbasis wie MotionEvent und EGL-Frame-Zeitstempel.
int64_t monotonicNanos() {
    return std::chrono::duration_cast<std::chrono::nanoseconds>(std::chrono::steady_clock::now().time_since_epoch())
        .count();
}

}  // namespace

int64_t Engine::drainInput(Renderer& renderer, SurfaceSize surface) {
    InputSample batch[256];
    size_t n = 0;
    int64_t newest = 0;
    while ((n = input_->pop(batch, std::size(batch))) > 0) {
        renderer.applyInput(batch, n, surface);
        recorder_.samples(batch, n, surface);
        inputReceived_.fetch_add(n, std::memory_order_relaxed);
        for (size_t i = 0; i < n; ++i) {
            if (batch[i].phase == InputPhase::Up && upNanos_ == 0) upNanos_ = monotonicNanos();
            if ((batch[i].flags & InputFlags::Predicted) == 0) {
                newest = std::max(newest, batch[i].timestampNanos);
            }
        }
    }
    return newest;
}

namespace {

/// Abstand der Prüfungen, ob Undo-Kopien zurückgelesen werden können, und Tiles je Schritt (kurze Pausen).
constexpr std::chrono::milliseconds kSpillPoll{100};
constexpr size_t kSpillTilesPerStep = 4;
/// So oft wird ein ausgefallenes Gerät ohne Verlust ersetzt.
constexpr int kMaxDeviceRestarts = 3;
/// Eines zeichnet die GPU, eines wartet: mehr hieße nur mehr Verzögerung.
constexpr int kMaxFramesInFlight = 2;

}  // namespace

void Engine::renderLoop() {
    std::unique_ptr<rhi::Device> device;
    Renderer renderer(canvasSize_, deepColor_.load(std::memory_order_relaxed));
    renderer.setThumbnailSink([this](int64_t id, const uint8_t* rgba, int32_t width, int32_t height) {
        std::lock_guard lock(thumbnailMutex_);
        Thumbnail& t = thumbnails_[id];
        t.version = ++thumbnailVersion_;
        t.width = width;
        t.height = height;
        t.rgba.assign(rgba, rgba + static_cast<size_t>(width) * static_cast<size_t>(height) * 4);
    });
    renderer.setStrokeSink([this](uint64_t record, int64_t layerId) {
        std::lock_guard lock(eventMutex_);
        strokeEvents_.push_back({record, layerId});
    });
    renderer.setShapeSink([this](const Renderer::ShapeEvent& event) {
        std::lock_guard lock(eventMutex_);
        shapeEvent_ = event;
    });
    uint64_t deviceGeneration = 0;
    int mismatchedFrames = 0;
    int64_t frameInputNanos = 0;  // jüngstes Sample, das der nächste Frame zeigt

    // Arbeitslimit je Bild: Arbeit der übergebenen Frames, bis ihre GPU-Zeit vorliegt.
    FrameBudget budget;
    std::deque<std::pair<uint64_t, double>> submitted;
    uint64_t deviceFrames = 0;
    bool gpuTimed = false;

    // GPU-Arbeit: ein Fehler beendet die Sitzung (sessionLoss), statt mit halbem Inhalt weiterzumachen.
    bool failed = false;
    int deviceRestarts = 0;
    const auto guarded = [&](auto&& work) {
        try {
            work();
        } catch (const GpuFailure&) {
            failed = true;
        }
    };
    const auto broken = [&] { return failed || renderer.contentLost() || (device && device->lost()); };
    const auto ended = [&] { return loss_.load(std::memory_order_relaxed) != 0; };

    auto dropDevice = [&] {
        // Sichert die Ebenen in die Ablage, solange das Gerät noch lebt (beim Beenden braucht sie niemand mehr). Ohne
        // Gerät gibt es nichts freizugeben; release würde sonst Striche verwerfen, die vor dem ersten Gerät eingingen
        // und noch auf ihr Zeichnen warten.
        if (device) guarded([&] { renderer.release(quit_ || broken() ? nullptr : device.get()); });
        if (!quit_ && !ended() && broken()) {
            // Lag alles schon in der Ablage, genügt ein neues Gerät; sonst (oder wenn es immer wieder ausfällt) ist Schluss.
            const bool intact = !failed && !renderer.contentLost() && ++deviceRestarts <= kMaxDeviceRestarts;
            if (!intact) {
                loss_.store(static_cast<int32_t>(failed ? SessionLoss::OutOfMemory : SessionLoss::GpuLost),
                            std::memory_order_release);
            }
        }
        device.reset();
        submitted.clear();
        deviceFrames = 0;
        gpuTimed = false;
        deviceGeneration = 0;
        latency_.dropPending();
        frontBufferActive_.store(false, std::memory_order_relaxed);
        backend_.store(0, std::memory_order_relaxed);
    };

    std::unique_lock lock(mutex_);
    while (true) {
        // Ausgefallenes Gerät: nichts davon zurücklesen oder speichern, die App öffnet den letzten Stand neu.
        if (device && broken()) dropDevice();
        if (ended()) deviceGeneration = generation_;
        const auto ready = [&] {
            if (quit_) return true;
            // Während eines Oberflächenwechsels nur die Freigabe bestätigen, nichts erzeugen.
            if (surfaceChanging_) return !deviceReleased_;
            return memoryBudget_ || pressure_ || !commands_.empty() || inputPending_ || brushPending_ || guidePending_ || viewPending_ ||
                   modelPending_ || scenePending_ || !brushImages_.empty() || paper_ || workspaceColor_.has_value() ||
                   recordStart_ || recordStop_ || exportRequest_.has_value() || imageRequest_ || finishRequest_ ||
                   (surface_ && ((renderRequested_ && Clock::now() >= heldUntilLocked()) || generation_ != deviceGeneration));
        };
        const bool spills = device && renderer.hasGpuSnapshots();
        // Nicht während eines Oberflächenwechsels: der meldet sich selbst, bis dahin schläft die Schleife.
        const bool held = surface_ && renderRequested_ && !surfaceChanging_;
        // Kommt der Bildwunsch erst während des Wartens, muss die Schleife neu bemessen, wie lange er warten soll.
        const auto requested = [&] { return ready() || (!held && surface_ && !surfaceChanging_ && renderRequested_); };
        if (spills || held) {
            // Undo-Kopien zurücklesen, sobald der Stift ruht – nie während eines Strichs.
            auto until = Clock::now() + kSpillPoll;
            if (held) until = std::min(until, heldUntilLocked());
            // Der Tick (oder eine andere Bildrate) kann die Wartezeit verkürzen: dann neu bemessen.
            const auto wake = [&] { return requested() || (held && heldUntilLocked() < until); };
            if (!wake_.wait_until(lock, until, wake)) {
                if (spills && !held && renderer.idleForSpill()) {
                    lock.unlock();
                    guarded([&] { renderer.spillSnapshots(*device, kSpillTilesPerStep); });
                    historyBytes_.store(renderer.historyBytes(), std::memory_order_relaxed);
                    lock.lock();
                }
                continue;
            }
        } else {
            wake_.wait(lock, requested);
        }

        if (quit_ || surfaceChanging_) {
            // Das Gerät hält Referenzen auf die Oberfläche; es muss vor ihr verschwinden.
            dropDevice();
            deviceReleased_ = true;
            wake_.notify_all();
            if (quit_) {
                return;
            }
            continue;
        }

        if (memoryBudget_) {
            renderer.setMemoryBudget(memoryBudget_->gpuBytes, memoryBudget_->storeBytes, memoryBudget_->directory);
            memoryBudget_.reset();
            continue;
        }
        if (pressure_) {
            const Renderer::Pressure pressure = *pressure_;
            pressure_.reset();
            lock.unlock();
            guarded([&] { renderer.trimMemory(device.get(), pressure); });
            lock.lock();
            continue;
        }

        // Aufzeichnung beginnen und beenden erst, wenn alles vorher Übergebene angewendet ist (sonst läuft die
        // Schleife noch einmal): so gehört es zum Startzustand bzw. noch in die Aufzeichnung.
        // Mit Oberfläche muss auch das Gerät dazu stehen: sonst warten Striche noch auf ihr Zeichnen und ein Export
        // käme ohne sie (die Geräteerzeugung kann dauern, z. B. Vulkan-Swapchain).
        const bool settled = !inputPending_ && commands_.empty() && !brushPending_ && !viewPending_ &&
                             brushImages_.empty() && !paper_ && !(surface_ && generation_ != deviceGeneration);
        if (recordStart_ && settled) {
            recordStart_ = false;
            recorder_.start(renderer);
            wake_.notify_all();
        }
        if (finishRequest_ && settled) {
            lock.unlock();
            if (device) guarded([&] { renderer.finishWork(*device); });
            lock.lock();
            finishRequest_ = false;
            finishDone_ = true;
            if (!inputPending_ && !renderer.workPending()) strokesOpen_ = false;
            if (surface_) renderRequested_ = true;  // zeigen, was eben fertig wurde
            wake_.notify_all();
            continue;
        }
        if (exportRequest_ && settled) {
            // Speichern: ohne Gerät aus den gesicherten Seiten (Renderer::exportTiles).
            const std::vector<int64_t> full = std::move(*exportRequest_);
            const int32_t side = exportThumbnailSide_;
            exportRequest_.reset();
            lock.unlock();
            Export result;
            bool ok = false;
            guarded([&] {
                if (ended()) return;
                result.tiles = renderer.exportTiles(device.get(), full, &ok);
                if (side > 0 && device && ok) {
                    result.thumbnail = renderer.readThumbnail(*device, side, result.thumbnailWidth, result.thumbnailHeight,
                                                              Renderer::CanvasView::Preview);
                }
            });
            ok = ok && !broken();
            lock.lock();
            exportOk_ = ok;
            exportResult_ = std::move(result);
            exportDone_ = true;
            wake_.notify_all();
            continue;
        }
        if (imageRequest_ && settled) {
            imageRequest_ = false;
            const bool selection = imageSelection_;
            const bool transform = imageTransform_;
            const int64_t layer = imageLayer_;
            const bool filtered = imageFiltered_;
            const bool native = imageNative_;
            const auto canvasView = imagePlain_ ? Renderer::CanvasView::Plain : Renderer::CanvasView::Document;
            const auto view3D = view3DRequest_;
            lock.unlock();
            Image result;
            guarded([&] {
                if (device) renderer.finishWork(*device);  // das Bild soll jeden abgesetzten Strich enthalten
                if (view3D) {
                    if (device) result.rgba = renderer.readView3D(*device, view3D->first, view3D->second.width,
                                                                  view3D->second.height);
                    if (!result.rgba.empty()) {
                        result.width = view3D->second.width;
                        result.height = view3D->second.height;
                    }
                } else if (transform) {
                    const rhi::Rect b = renderer.transformBounds();
                    const float v[4] = {b.x, b.y, b.width, b.height};
                    result.rgba.resize(sizeof(v));
                    std::memcpy(result.rgba.data(), v, sizeof(v));
                } else if (selection) {
                    result.rgba = renderer.selectionMask();
                    result.width = renderer.canvasSize().width;
                    result.height = renderer.canvasSize().height;
                } else if (layer != 0) {
                    if (device) result.rgba = filtered ? renderer.readFiltered(*device, layer) : renderer.readLayer(*device, layer);
                    if (!result.rgba.empty()) {
                        result.width = renderer.canvasSize().width;
                        result.height = renderer.canvasSize().height;
                    }
                } else if (device) {
                    result.half = native && renderer.deepColor();
                    result.rgba = native ? renderer.readCanvasNative(*device, canvasView)
                                         : renderer.readCanvas(*device, canvasView);
                    result.width = renderer.canvasSize().width;
                    result.height = renderer.canvasSize().height;
                }
            });
            if (broken()) result = {};
            lock.lock();
            imageResult_ = std::move(result);
            imageDone_ = true;
            wake_.notify_all();
            continue;
        }
        if (recordStop_ && settled) {
            recordStop_ = false;
            recordResult_ = recorder_.active() ? recorder_.stop().toJson().dump() : std::string();
            recordDone_ = true;
            wake_.notify_all();
            continue;
        }

        if (viewPending_) {
            // Vor der Eingabe: Samples nach einer Geste beziehen sich auf die neue Ansicht.
            renderer.setView(view_ ? &*view_ : nullptr);
            recorder_.view(view_);
            viewPending_ = false;
            if (surface_) renderRequested_ = true;
        }

        if (!brushImages_.empty()) {
            // Vor dem Pinsel, der sie benutzt; wartende Striche malen noch mit den alten Bildern.
            if (device) guarded([&] { renderer.finishWork(*device); });
            for (auto& [id, image] : brushImages_) {
                recorder_.image(id, image);
                renderer.defineBrushImage(id, std::move(image));
            }
            brushImages_.clear();
            if (surface_) renderRequested_ = true;  // das Papier kann eins davon zeigen
        }

        if (paper_) {
            // Wartende Striche gehören noch auf das alte Papier.
            if (device) guarded([&] { renderer.finishWork(*device); });
            recorder_.paper(*paper_);
            renderer.setPaper(*paper_);
            paper_.reset();
            if (surface_) renderRequested_ = true;
        }

        if (speedDistancePending_) {
            renderer.setSpeedDistance(speedDistance_);
            speedDistancePending_ = false;
        }

        if (colorProofPending_) {
            renderer.setColorProof(colorProof_);
            colorProofPending_ = false;
        }
        if (viewAids_) {
            renderer.setViewAids(*viewAids_);
            viewAids_.reset();
        }
        if (selectionVisibilityPending_) {
            renderer.setSelectionVisibility(selectionVisibility_);
            selectionVisibilityPending_ = false;
        }

        if (workspaceColor_) {
            const auto channel = [argb = *workspaceColor_](int shift) {
                return static_cast<float>((argb >> shift) & 0xFFu) / 255.0f;
            };
            renderer.setWorkspaceColor({channel(16), channel(8), channel(0), 1.0f});
            workspaceColor_.reset();
            if (surface_) renderRequested_ = true;
        }

        if (guidePending_) {
            renderer.setGuide(guide_);
            recorder_.guide(guide_);
            guidePending_ = false;
        }

        if (modelPending_ || scenePending_) {
            // Vor der Eingabe: Samples nach dem Wechsel in die 3D-Ansicht malen schon über den Strahltest.
            if (modelPending_) renderer.setModel(model_);
            if (scenePending_) renderer.setScene(scene_);
            modelPending_ = false;
            scenePending_ = false;
            if (surface_) renderRequested_ = true;
        }

        if (brushPending_) {
            // Vor der Eingabe: ein Strich nach dem Ändern malt schon mit dem neuen Pinsel.
            renderer.setBrush(brush_);
            recorder_.brush(brush_);
            brushPending_ = false;
            if (surface_) renderRequested_ = true;
        }

        if (!commands_.empty()) {
            // Vor der Eingabe: Samples nach einem Ebenenwechsel gehören schon zur neuen Ebene.
            std::deque<DocumentCommand> commands = std::move(commands_);
            commands_.clear();
            lock.unlock();
            guarded([&] {
                for (auto& command : commands) renderer.submit(std::move(command), device.get());
            });
            fillCommitting_.store(renderer.fillCommitting(), std::memory_order_relaxed);
            appliedLayers_.store(renderer.layerCount(), std::memory_order_relaxed);
            historyBytes_.store(renderer.historyBytes(), std::memory_order_relaxed);
            lock.lock();
            if (surface_) {
                renderRequested_ = true;
            }
            continue;
        }

        if (inputPending_) {
            // Eingabe auch ohne Oberfläche abholen, damit die Warteschlange nicht volläuft.
            inputPending_ = false;
            const SurfaceSize surface = size_;
            lock.unlock();
            frameInputNanos = std::max(frameInputNanos, drainInput(renderer, surface));
            lock.lock();
            if (surface_) {
                renderRequested_ = true;
            }
            continue;  // Zustand kann sich ohne Sperre geändert haben: Bedingungen neu prüfen
        }

        // Nur mit Oberfläche: wurde sie gelöst, bevor ein Gerät dazu entstand, bleibt die Generation verschieden, und
        // ein Export oder Bildwunsch weckt die Schleife ohne Oberfläche.
        if (surface_ && generation_ != deviceGeneration) {
            dropDevice();
            if (ended()) continue;
            // Die Sperre bleibt gehalten: detachSurface kann die Oberfläche so nicht mitten in der Erzeugung entfernen.
            device = deviceFactory_(*surface_);
            deviceGeneration = generation_;
            if (device) {
                backend_.store(static_cast<int32_t>(device->backend()), std::memory_order_relaxed);
                {
                    std::lock_guard diagnosticsLock(diagnosticsMutex_);
                    diagnostics_.gpu = device->gpuName();
                }
                guarded([&] { renderer.init(*device); });
                deepColor_.store(renderer.deepColor(), std::memory_order_relaxed);
            }
        }

        // Andere Arbeit kann die Schleife vor der Zeit wecken: das Bild wartet trotzdem.
        if (device && Clock::now() < heldUntilLocked()) {
            renderRequested_ = true;
            continue;
        }
        const bool paced = vsync_ && device && !device->frameContentsPreserved();
        if (paced && device->framesInFlight() >= kMaxFramesInFlight) {
            // Die GPU hängt zurück: ein weiteres Bild käme nur in die Warteschlange und wäre bei der Anzeige alt.
            waitForVsyncLocked();
            renderRequested_ = true;
            continue;
        }

        const SurfaceSize size = size_;
        renderRequested_ = false;

        if (device) {
            // Etwas früher freigeben, damit der Takt der Anzeige nicht knapp verpasst wird.
            nextFrameAt_ = previewNanos_ > 0 ? Clock::now() + std::chrono::nanoseconds(previewNanos_ - 2'000'000)
                                             : Clock::time_point{};
            if (paced) waitForVsyncLocked();
            const FrameTrace frameTrace;
            const std::optional<SampleRequest> sample = std::exchange(sampleRequest_, std::nullopt);
            const int32_t capture = std::exchange(captureSide_, 0);
            const int32_t previewSide = std::exchange(previewSide_, 0);
            // Ohne Sperre zeichnen; ein Oberflächenwechsel wartet über deviceReleased_ auf das Frame-Ende.
            lock.unlock();
            SurfaceSize drawn;
            const int64_t frameStart = monotonicNanos();
            // Die Pipette will das fertige Bild sehen.
            const double limit = sample ? Renderer::kUnlimitedWork : budget.limit();
            guarded([&] { drawn = renderer.renderFrame(*device, size, limit); });
            if (broken()) {
                lock.lock();
                continue;
            }
            const int64_t frameNanos = monotonicNanos() - frameStart;
            int64_t slowestNanos = frameNanos;
            if (!drawn.isEmpty()) {
                submitted.emplace_back(++deviceFrames, renderer.lastWork());
                if (submitted.size() > 16) submitted.pop_front();
                uint64_t number = 0;
                int64_t gpuNanos = 0;
                while (device->takeFrameTime(number, gpuNanos)) {
                    gpuTimed = true;
                    slowestNanos = std::max(slowestNanos, gpuNanos);
                    while (!submitted.empty() && submitted.front().first < number) submitted.pop_front();
                    if (submitted.empty() || submitted.front().first != number) continue;
                    budget.add(submitted.front().second, gpuNanos);
                    submitted.pop_front();
                }
                // Ohne Zeitmessung der GPU: bei Überlast blockiert die Übergabe, also zählt die Dauer hier.
                if (!gpuTimed && deviceFrames > 8) budget.add(renderer.lastWork(), frameNanos);
            }
            const bool more = renderer.workPending();
            fillCommitting_.store(renderer.fillCommitting(), std::memory_order_relaxed);
            if (sample) {
                // Pipette nach dem Frame: das fertige Bild ist dann zusammengesetzt.
                const rhi::Transform2D toCanvas = renderer.layoutFor(size).inverse();
                const float cx = toCanvas.mapX(sample->x, sample->y);
                const float cy = toCanvas.mapY(sample->x, sample->y);
                std::optional<rhi::Color> c;
                guarded([&] { c = renderer.sampleColor(*device, cx, cy, sample->activeLayerOnly, sample->size); });
                ColorSample result;
                result.serial = sample->serial;
                result.inside = c.has_value();
                if (c && c->a > 0.0f) result.color = {c->r / c->a, c->g / c->a, c->b / c->a, c->a};
                std::lock_guard sampleLock(sampleMutex_);
                sampleResult_ = result;
            }
            if (capture > 0 && more) {
                // Erst aufnehmen, wenn der Strich ganz im Bild ist.
                lock.lock();
                captureSide_ = std::max(captureSide_, capture);
                lock.unlock();
            } else if (capture > 0) {
                // Zeitraffer: aus dem Dokument, nicht vom Bildschirm – keine Oberfläche erscheint im Video.
                Image image;
                guarded([&] {
                    image.rgba = renderer.readThumbnail(*device, capture, image.width, image.height, Renderer::CanvasView::Preview);
                });
                if (!image.rgba.empty() && !broken()) {
                    std::lock_guard captureLock(sampleMutex_);
                    if (captures_.size() >= kMaxFrameCaptures) captures_.pop_front();
                    captures_.push_back(std::move(image));
                }
            }
            if (previewSide > 0) {
                Image image;
                guarded([&] { image.rgba = renderer.readThumbnail(*device, previewSide, image.width, image.height); });
                if (!image.rgba.empty() && !broken()) {
                    std::lock_guard previewLock(sampleMutex_);
                    preview_ = std::move(image);
                }
            }
            historyBytes_.store(renderer.historyBytes(), std::memory_order_relaxed);
            if (!drawn.isEmpty()) {
                std::lock_guard diagnosticsLock(diagnosticsMutex_);
                ++diagnostics_.frames;
                if (frameNanos > kSlowFrameNanos) ++diagnostics_.slowFrames;
                diagnostics_.slowestMs = std::max(diagnostics_.slowestMs, static_cast<double>(frameNanos) / 1e6);
                ++strokeStats_.frames;
                strokeStats_.slowestFrameMs = std::max(strokeStats_.slowestFrameMs, static_cast<double>(slowestNanos) / 1e6);
                if (!more && upNanos_ != 0) {
                    strokeStats_.settleMs = std::max(strokeStats_.settleMs, static_cast<double>(monotonicNanos() - upNanos_) / 1e6);
                    upNanos_ = 0;
                }
            }
            if (!drawn.isEmpty()) {
                latency_.frameSubmitted(device->lastFrameId(), frameInputNanos, monotonicNanos());
                frameInputNanos = 0;
                frontBufferActive_.store(device->frameContentsPreserved(), std::memory_order_relaxed);
            }
            latency_.pollPresent(*device);
            lock.lock();
            if (!drawn.isEmpty()) {
                ++frames_;
            }
            // Der Puffer übernimmt eine neue Größe erst nach dem Präsentieren: dann sofort nachzeichnen.
            if (!drawn.isEmpty() && drawn != size && mismatchedFrames < kMaxMismatchedFrames) {
                ++mismatchedFrames;
                renderRequested_ = true;
            } else {
                mismatchedFrames = 0;
            }
            // Offene Vorschaubilder in den folgenden Frames nachholen; ein Frame ohne Änderung zeichnet nichts neu.
            if (!drawn.isEmpty() && renderer.thumbnailsPending()) renderRequested_ = true;
            // Stricharbeit über dem Limit: weiter im nächsten Bild.
            if (!drawn.isEmpty() && more) renderRequested_ = true;
            if (!drawn.isEmpty() && !more && !inputPending_) strokesOpen_ = false;
        }
    }
}

uint64_t Engine::requestColorSample(float x, float y, bool activeLayerOnly, int32_t size) {
    std::lock_guard lock(mutex_);
    sampleRequest_ = SampleRequest{x, y, activeLayerOnly, size, ++sampleSerial_};
    if (surface_) renderRequested_ = true;
    wake_.notify_all();
    return sampleSerial_;
}

void Engine::requestFrameCapture(int32_t maxSide) {
    if (maxSide <= 0) return;
    std::lock_guard lock(mutex_);
    captureSide_ = maxSide;
    if (surface_) renderRequested_ = true;
    wake_.notify_all();
}

bool Engine::takeFrameCapture(Image& out) {
    std::lock_guard lock(sampleMutex_);
    if (captures_.empty()) return false;
    out = std::move(captures_.front());
    captures_.pop_front();
    return true;
}

bool Engine::peekFrameCapture(int32_t& width, int32_t& height) const {
    std::lock_guard lock(sampleMutex_);
    if (captures_.empty()) return false;
    width = captures_.front().width;
    height = captures_.front().height;
    return true;
}

void Engine::requestPreview(int32_t maxSide) {
    if (maxSide <= 0) return;
    std::lock_guard lock(mutex_);
    previewSide_ = maxSide;
    if (surface_) renderRequested_ = true;
    wake_.notify_all();
}

bool Engine::takePreview(Image& out) {
    std::lock_guard lock(sampleMutex_);
    if (!preview_) return false;
    out = std::move(*preview_);
    preview_.reset();
    return true;
}

bool Engine::peekPreview(int32_t& width, int32_t& height) const {
    std::lock_guard lock(sampleMutex_);
    if (!preview_) return false;
    width = preview_->width;
    height = preview_->height;
    return true;
}

bool Engine::takeColorSample(ColorSample& out) {
    std::lock_guard lock(sampleMutex_);
    if (!sampleResult_) return false;
    out = *sampleResult_;
    sampleResult_.reset();
    return true;
}

}  // namespace atelier
