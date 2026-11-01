// Rückgängig/Wiederholen mit echtem GLES-Kontext: wiederhergestellte Pixel müssen bitgleich sein.
// Läuft nur auf Gerät oder Emulator (tools/run-native-tests-on-device.sh).

#include <gtest/gtest.h>

#include <algorithm>
#include <vector>

#include "gpu_fixture.h"

using atelier::BrushParams;
using atelier::DocumentCommand;
using atelier::InputPhase;
using atelier::InputSample;
using atelier::Renderer;
using atelier::SurfaceSize;

using atelier::testing::anyInk;
using atelier::testing::GpuRenderer;
using atelier::testing::kGpuSurface;

TEST(GpuUndo, AusschnittSchreibenUndLesenIstBitgleich) {
    auto device = atelier::gles::GlesDevice::createOffscreen();
    ASSERT_TRUE(device) << "Kein GLES-Kontext verfügbar";
    auto texture = device->createTexture({64, 64, atelier::rhi::TextureFormat::RGBA8, atelier::rhi::TextureFilter::Linear,
                                          /* renderTarget = */ true},
                                         nullptr);
    std::vector<uint8_t> pattern(16 * 8 * 4);
    for (size_t i = 0; i < pattern.size(); ++i) pattern[i] = static_cast<uint8_t>(i * 7);
    const atelier::rhi::Rect region{10, 20, 16, 8};
    device->writeRegion(*texture, region, pattern.data());
    std::vector<uint8_t> read(pattern.size());
    ASSERT_TRUE(device->readRegion(*texture, region, read.data()));
    EXPECT_EQ(read, pattern);
}

TEST(GpuUndo, StrichRueckgaengigUndWiederholtBitgleich) {
    GpuRenderer g;
    ASSERT_TRUE(g.device) << "Kein GLES-Kontext verfügbar";
    g.stroke(40, 40, 200, 60);
    ASSERT_EQ(g.strokes.size(), 1u);
    const std::vector<uint8_t> painted = g.tile(0);
    ASSERT_TRUE(anyInk(painted));

    g.submit(DocumentCommand::swap(g.strokes[0]));
    EXPECT_TRUE(g.tile(0).empty());  // Tile wieder leer

    g.submit(DocumentCommand::swap(g.strokes[0]));
    EXPECT_EQ(g.tile(0), painted);  // bitgleich zurück
}

TEST(GpuUndo, ZweiterStrichAufDemselbenTileStelltDenErstenStandWiederHer) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    g.stroke(40, 40, 200, 60);
    const std::vector<uint8_t> first = g.tile(0);
    g.stroke(40, 120, 200, 140);
    const std::vector<uint8_t> second = g.tile(0);
    ASSERT_NE(first, second);

    g.submit(DocumentCommand::swap(g.strokes[1]));
    EXPECT_EQ(g.tile(0), first);
    g.submit(DocumentCommand::swap(g.strokes[1]));
    EXPECT_EQ(g.tile(0), second);
}

TEST(GpuUndo, LeerenRueckgaengigIstBitgleich) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    g.stroke(40, 40, 400, 300);  // mehrere Tiles
    const std::vector<uint8_t> before = g.tile(0);
    const uint64_t record = Renderer::kFirstDocumentRecord;
    g.submit(DocumentCommand::clear(1, record));
    EXPECT_TRUE(g.tile(0).empty());
    g.submit(DocumentCommand::swap(record));
    EXPECT_EQ(g.tile(0), before);
}

TEST(GpuUndo, NachDemZuruecklesenBleibtRueckgaengigBitgleich) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    g.stroke(40, 40, 200, 60);
    const std::vector<uint8_t> first = g.tile(0);
    g.stroke(40, 120, 200, 140);
    const std::vector<uint8_t> second = g.tile(0);
    ASSERT_TRUE(g.renderer.hasGpuSnapshots());
    EXPECT_EQ(g.renderer.spillSnapshots(*g.device, SIZE_MAX), 0u);  // GPU-Kopie → Arbeitsspeicher (LZ4)

    g.submit(DocumentCommand::swap(g.strokes[1]));
    EXPECT_EQ(g.tile(0), first);
    EXPECT_EQ(g.renderer.spillSnapshots(*g.device, SIZE_MAX), 0u);  // auch die beim Tauschen entstandene Kopie
    g.submit(DocumentCommand::swap(g.strokes[1]));
    EXPECT_EQ(g.tile(0), second);
}

TEST(GpuUndo, GeraetewechselLiestDieGpuKopienVorherZurueck) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    g.stroke(40, 40, 200, 60);
    const std::vector<uint8_t> first = g.tile(0);
    g.stroke(40, 120, 200, 140);
    ASSERT_TRUE(g.renderer.hasGpuSnapshots());

    g.renderer.release(g.device.get());  // z. B. App im Hintergrund
    EXPECT_FALSE(g.renderer.hasGpuSnapshots());
    g.renderer.init(*g.device);
    g.renderer.renderFrame(*g.device, kGpuSurface);
    g.submit(DocumentCommand::swap(g.strokes[1]));
    EXPECT_EQ(g.tile(0), first);
}

TEST(GpuBrush, StrichDeckkraftBegrenztDasErgebnisAuchBeiUeberlappendenDabs) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    BrushParams brush;
    brush.opacity = 0.5f;
    g.renderer.setBrush(brush);
    g.stroke(40, 40, 200, 60);  // dicht gesetzte Dabs überlappen stark
    const std::vector<uint8_t> tile = g.tile(0);
    uint8_t maxAlpha = 0;
    for (size_t i = 3; i < tile.size(); i += 4) maxAlpha = std::max(maxAlpha, tile[i]);
    EXPECT_NEAR(maxAlpha, 128, 1);
}
