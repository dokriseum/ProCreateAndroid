// Arbeitslimit je Bild (Spec 13 §1.3): in Portionen gezeichnet kommt dasselbe Bild heraus wie in einem Zug.

#include <gtest/gtest.h>

#include <algorithm>
#include <cstdlib>
#include <functional>
#include <memory>
#include <string>
#include <vector>

#include "gpu_fixture.h"

using namespace atelier;
using atelier::testing::GpuRenderer;
using atelier::testing::gpuSample;
using atelier::testing::kGpuSurface;

namespace {

BrushParams baseBrush(float radius) {
    BrushParams b;
    b.maxDiameter = 2.0f * radius;
    b.color = {0.8f, 0.2f, 0.1f, 1.0f};
    return b;
}

/// Größter Unterschied je Farbkanal.
int difference(const std::vector<uint8_t>& a, const std::vector<uint8_t>& b) {
    if (a.empty() || a.size() != b.size()) return 256;
    int most = 0;
    for (size_t i = 0; i < a.size(); ++i) most = std::max(most, std::abs(a[i] - b[i]));
    return most;
}

/// Untergrund, drei Striche ohne Pause dazwischen und ein Radierstrich; limit = Arbeit je Frame.
struct Drawn {
    std::vector<uint8_t> pixels;
    size_t strokes = 0;
    int frames = 0;
};

Drawn draw(const BrushParams& brush, double limit, const std::function<void(GpuRenderer&)>& setup = {}) {
    GpuRenderer g;
    Drawn out;
    if (!g.device) return out;
    BrushParams ground = baseBrush(60.0f);
    ground.color = {0.1f, 0.3f, 0.9f, 1.0f};
    g.renderer.setBrush(ground);
    g.stroke(80, 256, 430, 256);
    if (setup) setup(g);
    g.renderer.setBrush(brush);
    const auto line = [&](float x0, float y0, float x1, float y1) {
        std::vector<InputSample> samples{gpuSample(InputPhase::Down, g.sx(x0), g.sy(y0))};
        for (int i = 1; i <= 8; ++i) {
            const float t = static_cast<float>(i) / 8.0f;
            samples.push_back(gpuSample(InputPhase::Move, g.sx(x0 + (x1 - x0) * t), g.sy(y0 + (y1 - y0) * t)));
        }
        samples.push_back(gpuSample(InputPhase::Up, g.sx(x1), g.sy(y1)));
        g.renderer.applyInput(samples.data(), samples.size(), kGpuSurface);
    };
    line(60, 120, 450, 380);
    line(450, 120, 60, 400);  // beginnt, während der erste noch wartet
    line(256, 40, 256, 470);
    do {
        g.renderer.renderFrame(*g.device, kGpuSurface, limit);
        ++out.frames;
    } while (g.renderer.workPending() && out.frames < 20000);
    g.renderer.renderFrame(*g.device, kGpuSurface);
    out.pixels = g.renderer.readCanvas(*g.device);
    out.strokes = g.strokes.size();
    return out;
}

void expectSame(const char* name, const BrushParams& brush, const std::function<void(GpuRenderer&)>& setup = {}) {
    SCOPED_TRACE(name);
    const Drawn whole = draw(brush, Renderer::kUnlimitedWork, setup);
    const Drawn parts = draw(brush, 1.0, setup);  // ein Dab je Frame
    const Drawn some = draw(brush, 40000.0, setup);
    // Die Mischungs-Modi malen ohne Strich-Puffer in 8 Bit: der Software-Renderer rundet dort einzelne Pixel um eine
    // Stufe anders, je nachdem, wie viele Dabs ein Zeichenaufruf hat (auch innerhalb eines Bilds).
    const int tolerance = brush.tool == BrushTool::Paint && !brush.wetPaint() && !brush.dual() &&
                                  (brush.renderMode == RenderMode::UniformBlending ||
                                   brush.renderMode == RenderMode::IntenseBlending)
                              ? 1
                              : 0;
    EXPECT_EQ(whole.frames, 1);
    EXPECT_GT(parts.frames, 20);
    EXPECT_LE(some.frames, parts.frames);
    EXPECT_EQ(whole.strokes, 4u);
    EXPECT_EQ(parts.strokes, whole.strokes);
    EXPECT_LE(difference(parts.pixels, whole.pixels), tolerance);
    EXPECT_LE(difference(some.pixels, whole.pixels), tolerance);
}

}  // namespace

TEST(GpuWorkLimit, PortionenErgebenDasselbeBild) {
    if (!atelier::testing::createGpuTestDevice()) GTEST_SKIP() << "keine GPU";
    for (RenderMode mode : {RenderMode::LightGlaze, RenderMode::UniformGlaze, RenderMode::IntenseGlaze,
                            RenderMode::HeavyGlaze, RenderMode::UniformBlending, RenderMode::IntenseBlending}) {
        BrushParams b = baseBrush(30.0f);
        b.opacity = 0.7f;
        b.flow = 0.6f;
        b.renderMode = mode;
        expectSame(("Modus " + std::to_string(static_cast<int>(mode))).c_str(), b);
    }
    BrushParams wet = baseBrush(30.0f);
    wet.wetMix.dilution = 0.6f;
    wet.wetMix.charge = 0.7f;
    wet.wetMix.pull = 0.6f;
    ASSERT_TRUE(wet.wetPaint());
    expectSame("nass", wet);
    BrushParams smudge = baseBrush(30.0f);
    smudge.tool = BrushTool::Smudge;
    expectSame("wischen", smudge);
    BrushParams erase = baseBrush(30.0f);
    erase.tool = BrushTool::Erase;
    erase.opacity = 0.5f;
    expectSame("radieren", erase);
}

TEST(GpuWorkLimit, DualBrushInPortionen) {
    if (!atelier::testing::createGpuTestDevice()) GTEST_SKIP() << "keine GPU";
    BrushParams dual = baseBrush(30.0f);
    auto second = std::make_shared<BrushParams>();
    second->maxDiameter = 24.0f;
    second->spacing = 0.4f;
    dual.secondary = second;
    dual.combineMode = BlendMode::Multiply;
    ASSERT_TRUE(dual.dual());
    expectSame("dual", dual);
}

TEST(GpuWorkLimit, BefehleUndSpeichernSehenDenFertigenStrich) {
    GpuRenderer g;
    if (!g.device) GTEST_SKIP() << "keine GPU";
    g.renderer.setBrush(baseBrush(40.0f));
    const InputSample samples[] = {gpuSample(InputPhase::Down, g.sx(60), g.sy(100)),
                                   gpuSample(InputPhase::Move, g.sx(200), g.sy(100)),
                                   gpuSample(InputPhase::Up, g.sx(200), g.sy(100))};
    g.renderer.applyInput(samples, 3, kGpuSurface);
    g.renderer.renderFrame(*g.device, kGpuSurface, 1.0);
    ASSERT_TRUE(g.renderer.workPending());
    // Ebenenwechsel: der Strich gehört noch auf die alte Ebene.
    LayerStack stack = LayerStack::initial();
    stack.layers.push_back({2, true, 1.0f, BlendMode::Normal, false});
    stack.activeId = 2;
    g.submit(DocumentCommand::sync(stack));
    EXPECT_FALSE(g.renderer.workPending());
    EXPECT_EQ(g.strokes.size(), 1u);
    EXPECT_GT(atelier::testing::alphaAt(g.tile(0), 190, 100), 200);

    g.renderer.applyInput(samples, 3, kGpuSurface);
    g.renderer.renderFrame(*g.device, kGpuSurface, 1.0);
    ASSERT_TRUE(g.renderer.workPending());
    bool ok = false;
    const std::vector<TileData> tiles = g.renderer.exportTiles(g.device.get(), {}, &ok);
    EXPECT_TRUE(ok);
    EXPECT_FALSE(g.renderer.workPending());
    EXPECT_TRUE(std::any_of(tiles.begin(), tiles.end(), [](const TileData& t) { return t.layer == 2 && !t.data.empty(); }));
}

TEST(GpuWorkLimit, AufraeumenVerliertKeinenUngemeldetenStrich) {
    GpuRenderer g;
    if (!g.device) GTEST_SKIP() << "keine GPU";
    g.renderer.setBrush(baseBrush(20.0f));
    g.stroke(60, 60, 200, 60);
    g.stroke(60, 120, 200, 120);
    ASSERT_EQ(g.strokes.size(), 2u);
    DocumentCommand retain = DocumentCommand::retain({1}, {g.strokes[0]});
    retain.knownStroke = g.strokes[0];  // der zweite entstand, bevor die Historie von ihm erfuhr
    g.submit(retain);
    g.submit(DocumentCommand::swap(g.strokes[1]));
    EXPECT_EQ(atelier::testing::alphaAt(g.tile(0), 150, 120), 0);
    EXPECT_GT(atelier::testing::alphaAt(g.tile(0), 150, 60), 200);
}
