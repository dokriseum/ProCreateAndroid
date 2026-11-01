#pragma once

#include <condition_variable>
#include <cstdint>
#include <functional>
#include <memory>
#include <mutex>
#include <thread>

#include "atelier/rhi/rhi.h"
#include "atelier/types.h"

namespace atelier {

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
/// Alle öffentlichen Methoden sind thread-sicher.
class Engine {
public:
    explicit Engine(DeviceFactory deviceFactory = nullptr);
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

    /// Höchstzahl direkt nachgezeichneter Frames, solange der Puffer nicht die gemeldete Größe hat.
    static constexpr int kMaxMismatchedFrames = 3;

private:
    void renderLoop();
    /// Erwartet gesperrten Mutex; wartet, bis der Render-Thread sein Gerät freigegeben hat.
    /// Bis endSurfaceChangeLocked erzeugt der Render-Thread kein neues Gerät.
    void beginSurfaceChangeLocked(std::unique_lock<std::mutex>& lock);
    void endSurfaceChangeLocked();

    DeviceFactory deviceFactory_;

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

    std::thread renderThread_;
};

}  // namespace atelier
