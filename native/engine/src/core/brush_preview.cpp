#include "atelier/brush_preview.h"

#include <algorithm>
#include <cmath>

#include "atelier/layer_stack.h"
#include "atelier/renderer.h"

namespace atelier {

namespace {

constexpr float kPi = 3.14159265358979f;
/// Abstand der Samples in Pixeln und Zeit: wie ein ruhiger Stiftstrich.
constexpr float kSampleSpacing = 3.0f;
constexpr int64_t kSampleNanos = 8'000'000;
/// Rand links und rechts als Anteil der Breite, Ausschlag der Kurve als Anteil der Höhe.
constexpr float kMarginX = 0.1f;
constexpr float kAmplitude = 0.2f;
constexpr float kMinPressure = 0.15f;

}  // namespace

PreviewPoint previewPoint(int i, int count, SurfaceSize size) {
    const float t = count > 1 ? static_cast<float>(i) / static_cast<float>(count - 1) : 0.0f;
    const auto w = static_cast<float>(size.width);
    const auto h = static_cast<float>(size.height);
    return {w * (kMarginX + (1.0f - 2.0f * kMarginX) * t), h * (0.5f - kAmplitude * std::sin(2.0f * kPi * t)),
            kMinPressure + (1.0f - kMinPressure) * std::sin(kPi * t)};
}

std::vector<uint8_t> renderBrushPreview(rhi::Device& device, const BrushParams& brush,
                                        const std::map<int32_t, BrushImage>& images, SurfaceSize size) {
    if (size.isEmpty()) return {};
    Renderer renderer(size);
    renderer.init(device);
    LayerStack stack = LayerStack::initial();
    stack.backgroundVisible = false;
    renderer.syncLayers(stack);
    for (const auto& [id, image] : images) renderer.defineBrushImage(id, image);
    BrushParams paint = brush;
    paint.tool = BrushTool::Paint;
    renderer.setBrush(paint);
    // Bildschirm = Leinwand: Ansicht 1:1 ohne Rand.
    const ViewTransform identity{};
    renderer.setView(&identity);

    const int count =
        std::max(2, static_cast<int>(static_cast<float>(size.width) * (1.0f - 2.0f * kMarginX) / kSampleSpacing));
    std::vector<InputSample> samples;
    samples.reserve(static_cast<size_t>(count) + 1);
    for (int i = 0; i < count; ++i) {
        const PreviewPoint p = previewPoint(i, count, size);
        InputSample s;
        s.timestampNanos = 1'000'000'000 + static_cast<int64_t>(i) * kSampleNanos;
        s.x = p.x;
        s.y = p.y;
        s.pressure = p.pressure;
        s.tool = ToolType::Stylus;
        s.phase = i == 0 ? InputPhase::Down : InputPhase::Move;
        samples.push_back(s);
    }
    InputSample up = samples.back();
    up.phase = InputPhase::Up;
    up.timestampNanos += kSampleNanos;
    samples.push_back(up);
    renderer.applyInput(samples.data(), samples.size(), size);
    renderer.renderFrame(device, size);
    std::vector<uint8_t> rgba = renderer.readCanvas(device);
    renderer.release(nullptr);  // nichts zu sichern: der Renderer lebt nur für dieses Bild
    return rgba;
}

}  // namespace atelier
