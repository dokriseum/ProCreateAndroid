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
        {
            // Kurz sperren, sonst kann das Wecken zwischen Prüfung und Einschlafen des Render-Threads verloren gehen.
            std::lock_guard lock(mutex_);
            inputPending_ = true;
        }
        wake_.notify_all();
    }
    return accepted;
}

void Engine::submit(DocumentCommand command) {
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

void Engine::setSelectionVisibility(float visibility) {
    {
        std::lock_guard lock(mutex_);
        selectionVisibility_ = visibility;
        selectionVisibilityPending_ = true;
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

int64_t Engine::drainInput(Renderer& renderer, SurfaceSize surface) {
    InputSample batch[256];
    size_t n = 0;
    int64_t newest = 0;
    while ((n = input_->pop(batch, std::size(batch))) > 0) {
        renderer.applyInput(batch, n, surface);
        recorder_.samples(batch, n, surface);
        inputReceived_.fetch_add(n, std::memory_order_relaxed);
        for (size_t i = 0; i < n; ++i) {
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

/// CLOCK_MONOTONIC in ns: dieselbe Zeitbasis wie MotionEvent und EGL-Frame-Zeitstempel.
int64_t monotonicNanos() {
    return std::chrono::duration_cast<std::chrono::nanoseconds>(std::chrono::steady_clock::now().time_since_epoch())
        .count();
}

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
                   modelPending_ || scenePending_ || !brushImages_.empty() ||
                   recordStart_ || recordStop_ || exportRequest_.has_value() || imageRequest_ ||
                   (surface_ && (renderRequested_ || generation_ != deviceGeneration));
        };
        if (device && renderer.hasGpuSnapshots()) {
            // Undo-Kopien zurücklesen, sobald der Stift ruht – nie während eines Strichs.
            if (!wake_.wait_for(lock, kSpillPoll, ready)) {
                if (renderer.idleForSpill()) {
                    lock.unlock();
                    guarded([&] { renderer.spillSnapshots(*device, kSpillTilesPerStep); });
                    historyBytes_.store(renderer.historyBytes(), std::memory_order_relaxed);
                    lock.lock();
                }
                continue;
            }
        } else {
            wake_.wait(lock, ready);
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
                             brushImages_.empty() && !(surface_ && generation_ != deviceGeneration);
        if (recordStart_ && settled) {
            recordStart_ = false;
            recorder_.start(renderer);
            wake_.notify_all();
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
            const bool native = imageNative_;
            const auto view3D = view3DRequest_;
            lock.unlock();
            Image result;
            guarded([&] {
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
                    if (device) result.rgba = renderer.readLayer(*device, layer);
                    if (!result.rgba.empty()) {
                        result.width = renderer.canvasSize().width;
                        result.height = renderer.canvasSize().height;
                    }
                } else if (device) {
                    result.half = native && renderer.deepColor();
                    result.rgba = native ? renderer.readCanvasNative(*device, Renderer::CanvasView::Document)
                                         : renderer.readCanvas(*device, Renderer::CanvasView::Document);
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
            // Vor dem Pinsel, der sie benutzt.
            for (auto& [id, image] : brushImages_) {
                recorder_.image(id, image);
                renderer.defineBrushImage(id, std::move(image));
            }
            brushImages_.clear();
        }

        if (speedDistancePending_) {
            renderer.setSpeedDistance(speedDistance_);
            speedDistancePending_ = false;
        }

        if (colorProofPending_) {
            renderer.setColorProof(colorProof_);
            colorProofPending_ = false;
        }
        if (selectionVisibilityPending_) {
            renderer.setSelectionVisibility(selectionVisibility_);
            selectionVisibilityPending_ = false;
        }

        if (guidePending_) {
            renderer.setGuide(guide_);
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

        const SurfaceSize size = size_;
        renderRequested_ = false;

        if (device) {
            const FrameTrace frameTrace;
            const std::optional<SampleRequest> sample = std::exchange(sampleRequest_, std::nullopt);
            const int32_t capture = std::exchange(captureSide_, 0);
            const int32_t previewSide = std::exchange(previewSide_, 0);
            // Ohne Sperre zeichnen; ein Oberflächenwechsel wartet über deviceReleased_ auf das Frame-Ende.
            lock.unlock();
            SurfaceSize drawn;
            const int64_t frameStart = monotonicNanos();
            guarded([&] { drawn = renderer.renderFrame(*device, size); });
            if (broken()) {
                lock.lock();
                continue;
            }
            const int64_t frameNanos = monotonicNanos() - frameStart;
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
            if (capture > 0) {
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
