// Speichern und Laden der Ebenen-Tiles (Spec 09 §1) mit echtem GLES-Kontext.

#include <gtest/gtest.h>

#include <algorithm>

#include "gpu_fixture.h"

using atelier::BrushParams;
using atelier::DocumentCommand;
using atelier::TileData;
using atelier::testing::GpuRenderer;

namespace {

BrushParams pen() {
    BrushParams brush;
    brush.maxDiameter = 20.0f;
    brush.color = {0.2f, 0.4f, 0.8f, 1.0f};
    return brush;
}

std::vector<int32_t> tilesOf(const std::vector<TileData>& data) {
    std::vector<int32_t> tiles;
    for (const auto& t : data) tiles.push_back(t.tile);
    std::sort(tiles.begin(), tiles.end());
    return tiles;
}

}  // namespace

TEST(GpuSave, NurGeaenderteTilesUndBitgleichesLaden) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    g.renderer.setBrush(pen());
    g.stroke(40, 40, 200, 60);    // Tile 0
    g.stroke(300, 300, 400, 400);  // Tile 3
    const std::vector<TileData> first = g.renderer.exportTiles(g.device.get(), {});
    EXPECT_EQ(tilesOf(first), (std::vector<int32_t>{0, 3}));
    EXPECT_EQ(g.renderer.unsavedTileCount(), 0u);
    EXPECT_TRUE(g.renderer.exportTiles(g.device.get(), {}).empty()) << "nichts geändert";

    g.stroke(300, 80, 400, 80);  // Tile 1
    EXPECT_EQ(tilesOf(g.renderer.exportTiles(g.device.get(), {})), (std::vector<int32_t>{1}));
    EXPECT_EQ(tilesOf(g.renderer.exportTiles(g.device.get(), {1})), (std::vector<int32_t>{0, 1, 3})) << "ganze Ebene";

    // Laden in einen frischen Renderer ergibt dieselben Pixel und nichts Ungespeichertes.
    const std::vector<TileData> all = g.renderer.exportTiles(g.device.get(), {1});
    std::vector<std::vector<uint8_t>> expected;
    for (size_t t = 0; t < 4; ++t) expected.push_back(g.tile(t));
    // Jedes Offscreen-Gerät hat einen eigenen Kontext: g danach nicht mehr lesen.
    GpuRenderer h;
    ASSERT_TRUE(h.device);
    h.submit(DocumentCommand::importTiles(all));
    for (size_t t = 0; t < 4; ++t) EXPECT_EQ(h.tile(t), expected[t]) << t;
    EXPECT_EQ(h.renderer.unsavedTileCount(), 0u);
}

TEST(GpuSave, LeerenUndRueckgaengigMeldenDieTiles) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    g.renderer.setBrush(pen());
    g.stroke(40, 40, 200, 60);
    g.renderer.exportTiles(g.device.get(), {});
    g.submit(DocumentCommand::clear(1, atelier::Renderer::kFirstDocumentRecord + 1));
    const std::vector<TileData> cleared = g.renderer.exportTiles(g.device.get(), {});
    ASSERT_EQ(cleared.size(), 1u);
    EXPECT_TRUE(cleared[0].data.empty()) << "leer = Datei entfernen";
    g.submit(DocumentCommand::swap(atelier::Renderer::kFirstDocumentRecord + 1));
    const std::vector<TileData> restored = g.renderer.exportTiles(g.device.get(), {});
    ASSERT_EQ(restored.size(), 1u);
    EXPECT_FALSE(restored[0].data.empty());
}

TEST(GpuSave, OhneGeraetAusDenGesichertenSeiten) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    g.renderer.setBrush(pen());
    g.stroke(40, 40, 200, 60);
    const std::vector<uint8_t> pixels = g.tile(0);
    g.renderer.release(g.device.get());  // App im Hintergrund: Seiten liegen auf der CPU
    const std::vector<TileData> data = g.renderer.exportTiles(nullptr, {});
    ASSERT_EQ(data.size(), 1u);
    std::vector<uint8_t> back;
    ASSERT_TRUE(atelier::decodeTile(data[0].data, 256, 256, back));
    EXPECT_EQ(back, pixels);
    g.renderer.init(*g.device);
}

TEST(GpuSave, VorschaubildMitteltUndBehaeltDasSeitenverhaeltnis) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    g.renderer.setBrush(pen());
    g.stroke(0, 256, 512, 256);
    int32_t w = 0, h = 0;
    const std::vector<uint8_t> thumb = g.renderer.readThumbnail(*g.device, 64, w, h);
    ASSERT_EQ(w, 64);
    ASSERT_EQ(h, 64);
    ASSERT_EQ(thumb.size(), 64u * 64u * 4u);
    // Oben weißer Hintergrund, in der Mitte die blaue Linie (gemittelt), deckend.
    const uint8_t* top = &thumb[(5 * 64 + 32) * 4];
    EXPECT_EQ(top[0], 255);
    EXPECT_EQ(top[3], 255);
    const uint8_t* mid = &thumb[(32 * 64 + 32) * 4];
    EXPECT_LT(mid[0], 200);
    EXPECT_GT(mid[2], mid[0]);
    EXPECT_EQ(g.renderer.readThumbnail(*g.device, 2048, w, h).size(), 512u * 512u * 4u) << "nicht vergrößern";
}
