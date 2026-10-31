#pragma once

#include <cstdint>
#include <memory>
#include <mutex>

namespace atelier {

/// Zeichenfläche, auf die der Kern rendert. Android: ANativeWindow; Tests: Attrappe.
class RenderSurface {
public:
    virtual ~RenderSurface() = default;
    virtual int32_t width() const = 0;
    virtual int32_t height() const = 0;
};

struct SurfaceSize {
    int32_t width = 0;
    int32_t height = 0;

    bool operator==(const SurfaceSize&) const = default;
};

enum class EngineState {
    Idle,   ///< keine Oberfläche, nichts zu rendern
    Ready,  ///< Oberfläche angebunden
};

/// Lebenszyklus des Native-Kerns: eine Instanz pro geöffneter Leinwand.
/// Thread-sicher; die Kotlin-Seite ruft nur vom Erzeuger-Thread auf, der Render-Thread (M0-RD-01) liest parallel.
class Engine {
public:
    Engine() = default;
    ~Engine();

    Engine(const Engine&) = delete;
    Engine& operator=(const Engine&) = delete;

    /// Bindet eine Oberfläche an; eine bereits angebundene wird vorher freigegeben.
    void attachSurface(std::unique_ptr<RenderSurface> surface);

    /// Gibt die Oberfläche frei. Ohne angebundene Oberfläche wirkungslos.
    void detachSurface();

    /// Neue Größe der angebundenen Oberfläche. false, wenn keine angebunden ist oder die Größe ungültig ist.
    bool resize(int32_t width, int32_t height);

    EngineState state() const;
    SurfaceSize surfaceSize() const;

    /// Zählt jede Anbindung; der Render-Thread erkennt daran einen Oberflächenwechsel.
    uint64_t surfaceGeneration() const;

private:
    mutable std::mutex mutex_;
    std::unique_ptr<RenderSurface> surface_;
    SurfaceSize size_;
    uint64_t generation_ = 0;
};

}  // namespace atelier
