// Auslagern von Ebenen-Tiles (Spec 13 §1.1): mit und ohne Budget muss dasselbe Bild entstehen.

#include <gtest/gtest.h>

#include "gpu_fixture.h"

using atelier::BlendMode;
using atelier::BrushParams;
using atelier::DocumentCommand;
using atelier::LayerStack;
using atelier::Renderer;
using atelier::TileData;
using atelier::testing::GpuRenderer;

namespace {

constexpr int kLayers = 6;
constexpr size_t kTileBytes = 256 * 256 * 4;

LayerStack stackWith(int64_t active) {
    LayerStack stack = LayerStack::initial();
    const auto first = stack.layers.front();
    stack.layers.clear();
    for (int i = 1; i <= kLayers; ++i) {
        auto layer = first;
        layer.id = i;
        layer.opacity = i % 2 == 0 ? 0.6f : 1.0f;
        layer.blendMode = i % 3 == 0 ? BlendMode::Multiply : BlendMode::Normal;
        stack.layers.push_back(layer);
    }
    stack.activeId = active;
    return stack;
}

struct Result {
    std::vector<std::vector<uint8_t>> layers;
    std::vector<uint8_t> canvas;
    std::vector<TileData> saved;
    size_t resident = 0;
    size_t onDisk = 0;
};

/// Malt auf allen Ebenen, kopiert, vereint, radiert, nimmt zurück und wechselt zwischendurch das Gerät.
Result run(bool budget, bool deep) {
    GpuRenderer g(deep);
    if (!g.device) return {};
    if (budget) g.renderer.setMemoryBudget(kTileBytes * (deep ? 2 : 1), 4096, ::testing::TempDir());
    for (int i = 1; i <= kLayers; ++i) {
        g.submit(DocumentCommand::sync(stackWith(i)));
        BrushParams brush;
        brush.maxDiameter = 40.0f;
        brush.color = {0.15f * static_cast<float>(i), 0.9f - 0.12f * static_cast<float>(i), 0.4f, 1.0f};
        g.renderer.setBrush(brush);
        const auto d = static_cast<float>(i * 30);
        g.stroke(20 + d, 20, 490 - d, 490);
        g.stroke(20, 60 + d, 490, 60 + d);
    }
    const uint64_t record = Renderer::kFirstDocumentRecord;
    g.submit(DocumentCommand::sync(stackWith(2)));
    g.submit(DocumentCommand::clear(3, record + 1));
    g.submit(DocumentCommand::swap(record + 1));
    g.submit(DocumentCommand::swap(g.strokes.at(1)));  // zweiter Strich der ersten Ebene, längst ausgelagert
    g.submit(DocumentCommand::copy(4, 5));
    BrushParams eraser;
    eraser.maxDiameter = 60.0f;
    eraser.tool = atelier::BrushTool::Erase;
    g.renderer.setBrush(eraser);
    g.stroke(100, 400, 400, 100);
    g.renderer.release(g.device.get());
    g.renderer.init(*g.device);
    g.submit(DocumentCommand::sync(stackWith(6)));
    g.submit(DocumentCommand::swap(g.strokes.back()));
    g.renderer.renderFrame(*g.device, atelier::testing::kGpuSurface);
    if (budget) g.renderer.trimMemory(g.device.get(), Renderer::Pressure::Critical);

    Result r;
    r.resident = g.renderer.residentTiles();
    r.onDisk = g.renderer.tileStore().diskBytes();
    r.canvas = g.renderer.readCanvas(*g.device);
    for (int i = 1; i <= kLayers; ++i) r.layers.push_back(g.renderer.readLayer(*g.device, i));
    r.saved = g.renderer.exportTiles(g.device.get(), {1, 2, 3, 4, 5, 6});
    return r;
}

}  // namespace

class GpuMemory : public ::testing::TestWithParam<bool> {};

TEST_P(GpuMemory, AusgelagertEntstehtDasselbeBild) {
    const Result plain = run(false, GetParam());
    const Result tight = run(true, GetParam());
    ASSERT_FALSE(plain.canvas.empty());
    EXPECT_EQ(plain.onDisk, 0u);
    EXPECT_GT(tight.onDisk, 0u) << "sonst prüft der Test nichts";
    EXPECT_LT(tight.resident, plain.resident);
    EXPECT_EQ(tight.canvas, plain.canvas);
    for (size_t i = 0; i < plain.layers.size(); ++i) EXPECT_EQ(tight.layers[i], plain.layers[i]) << "Ebene " << i + 1;
    ASSERT_EQ(tight.saved.size(), plain.saved.size());
    for (size_t i = 0; i < plain.saved.size(); ++i) EXPECT_EQ(tight.saved[i].data, plain.saved[i].data) << i;
}

INSTANTIATE_TEST_SUITE_P(Farbtiefe, GpuMemory, ::testing::Values(false, true),
                         [](const auto& info) { return info.param ? "Halbfloat" : "Acht"; });

TEST(GpuMemoryImport, GeladenesBelegtDieGpuErstBeimGebrauch) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    BrushParams brush;
    brush.maxDiameter = 40.0f;
    g.renderer.setBrush(brush);
    g.stroke(20, 20, 490, 490);
    const std::vector<TileData> saved = g.renderer.exportTiles(g.device.get(), {1});
    const std::vector<uint8_t> canvas = g.renderer.readCanvas(*g.device);

    GpuRenderer h;
    ASSERT_TRUE(h.device);
    h.submit(DocumentCommand::importTiles(saved));
    EXPECT_EQ(h.renderer.residentTiles(), 0u);
    const std::vector<TileData> again = h.renderer.exportTiles(h.device.get(), {1});
    ASSERT_EQ(again.size(), saved.size());
    for (size_t i = 0; i < saved.size(); ++i) EXPECT_EQ(again[i].data, saved[i].data);
    EXPECT_EQ(h.renderer.residentTiles(), 0u) << "Speichern liest nichts von der GPU";
    EXPECT_EQ(h.renderer.readCanvas(*h.device), canvas);
}
