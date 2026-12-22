#pragma once

// Gemeinsame Hilfen der GPU-Tests: Renderer mit echtem Gerät ohne Fenster (Backend siehe gpu_device.h).

#include <memory>
#include <vector>

#include "atelier/renderer.h"
#include "gpu_device.h"

namespace atelier::testing {

inline constexpr SurfaceSize kGpuSurface{1000, 600};

inline InputSample gpuSample(InputPhase phase, float x, float y) {
    InputSample s;
    s.phase = phase;
    s.x = x;
    s.y = y;
    s.pressure = 1.0f;
    s.tool = ToolType::Stylus;
    return s;
}

inline bool anyInk(const std::vector<uint8_t>& rgba) {
    for (size_t i = 3; i < rgba.size(); i += 4) {
        if (rgba[i] != 0) return true;
    }
    return false;
}

/// Renderer mit 512²-Leinwand (2×2 Tiles) auf einem Offscreen-Gerät.
struct GpuRenderer {
    std::unique_ptr<rhi::Device> device = createGpuTestDevice();
    Renderer renderer;
    std::vector<uint64_t> strokes;

    /// deep: 16-Bit-Leinwand (RGBA16F-Ebenen, sofern das Gerät es kann).
    explicit GpuRenderer(bool deep = false) : renderer(SurfaceSize{512, 512}, deep) {
        if (!device) return;
        renderer.setStrokeSink([this](uint64_t record, int64_t) { strokes.push_back(record); });
        renderer.init(*device);
        renderer.renderFrame(*device, kGpuSurface);
    }
    ~GpuRenderer() {
        if (device) renderer.release(device.get());
    }

    float sx(float x) const {
        const auto layout = renderer.layoutFor(kGpuSurface);
        return layout.screenRect.x + x * layout.scale;
    }
    float sy(float y) const {
        const auto layout = renderer.layoutFor(kGpuSurface);
        return layout.screenRect.y + y * layout.scale;
    }

    /// Gerader Strich in Leinwandkoordinaten, abgesetzt und gezeichnet.
    void stroke(float x0, float y0, float x1, float y1) {
        const InputSample samples[] = {gpuSample(InputPhase::Down, sx(x0), sy(y0)),
                                       gpuSample(InputPhase::Move, sx(x1), sy(y1)),
                                       gpuSample(InputPhase::Up, sx(x1), sy(y1))};
        renderer.applyInput(samples, 3, kGpuSurface);
        renderer.renderFrame(*device, kGpuSurface);
    }
    /// Ein Tipp: genau eine Position.
    void tap(float x, float y) {
        const InputSample samples[] = {gpuSample(InputPhase::Down, sx(x), sy(y)), gpuSample(InputPhase::Up, sx(x), sy(y))};
        renderer.applyInput(samples, 2, kGpuSurface);
        renderer.renderFrame(*device, kGpuSurface);
    }
    void submit(DocumentCommand c) { renderer.submit(std::move(c), device.get()); }
    /// RGBA8 eines Tiles der Startebene (Id 1), 256² Pixel.
    std::vector<uint8_t> tile(size_t index) { return renderer.readLayerTile(*device, 1, index); }
};

/// Alpha eines Pixels in einem 256²-Tile.
inline uint8_t alphaAt(const std::vector<uint8_t>& tile, int x, int y) {
    return tile[(static_cast<size_t>(y) * 256 + static_cast<size_t>(x)) * 4 + 3];
}

}  // namespace atelier::testing
