// 16-Bit-Leinwand und Druckvorschau (Spec 01 §2, 05 §4) mit echtem Gerät.

#include <gtest/gtest.h>

#include <cstring>

#include "atelier/color_proof.h"
#include "atelier/half.h"
#include "atelier/tile_codec.h"
#include "gpu_fixture.h"

using atelier::BrushParams;
using atelier::ColorProof;
using atelier::DocumentCommand;
using atelier::TileData;
using atelier::TileFormat;
using atelier::floatToHalf;
using atelier::halfToFloat;
using atelier::testing::GpuRenderer;
namespace rhi = atelier::rhi;

namespace {

/// Ein Tile 256² RGBA16F mit einer Farbe, die zwischen zwei 8-Bit-Stufen liegt.
std::vector<uint8_t> fineTile() {
    std::vector<uint16_t> px(256u * 256u * 4u);
    for (size_t i = 0; i < px.size(); i += 4) {
        px[i] = floatToHalf(0.5f + 1.0f / 1024.0f);      // 128,26 / 255
        px[i + 1] = floatToHalf(0.25f + 1.0f / 2048.0f);
        px[i + 2] = floatToHalf(0.125f);
        px[i + 3] = floatToHalf(1.0f);
    }
    std::vector<uint8_t> bytes(px.size() * 2);
    std::memcpy(bytes.data(), px.data(), bytes.size());
    return bytes;
}

uint16_t channelAt(const std::vector<uint8_t>& half, size_t pixel, size_t channel) {
    uint16_t v = 0;
    std::memcpy(&v, half.data() + (pixel * 4 + channel) * 2, 2);
    return v;
}

}  // namespace

TEST(GpuDeepColor, TilesBleibenBeimSpeichernUndLadenIn16Bit) {
    GpuRenderer g(true);
    ASSERT_TRUE(g.device);
    if (!g.renderer.deepColor()) GTEST_SKIP() << "Gerät ohne Halbfloat-Zeichenziele";
    const std::vector<uint8_t> tile = fineTile();
    g.submit(DocumentCommand::importTiles({TileData{1, 0, atelier::encodeTile(tile.data(), 256, 256, TileFormat::Rgba16F)}}));
    const std::vector<TileData> saved = g.renderer.exportTiles(g.device.get(), {1});
    ASSERT_EQ(saved.size(), 1u);
    EXPECT_EQ(saved[0].data[8], 1) << "als RGBA16F gespeichert";
    std::vector<uint8_t> back;
    ASSERT_TRUE(atelier::decodeTileHalf(saved[0].data, 256, 256, back));
    EXPECT_EQ(back, tile) << "bitgleich, ohne Rundung auf 8 Bit";

    // Das fertige Bild in voller Tiefe (16-Bit-Export).
    const std::vector<uint8_t> canvas = g.renderer.readCanvasNative(*g.device, atelier::Renderer::CanvasView::Document);
    ASSERT_EQ(canvas.size(), 512u * 512u * 8u);
    EXPECT_NEAR(halfToFloat(channelAt(canvas, 10 * 512 + 10, 0)), 0.5f + 1.0f / 1024.0f, 1e-3f);
    EXPECT_NE(channelAt(canvas, 10 * 512 + 10, 0), floatToHalf(128.0f / 255.0f));
}

TEST(GpuDeepColor, RueckgaengigUeberDenArbeitsspeicherVerliertNichts) {
    GpuRenderer g(true);
    ASSERT_TRUE(g.device);
    if (!g.renderer.deepColor()) GTEST_SKIP() << "Gerät ohne Halbfloat-Zeichenziele";
    const std::vector<uint8_t> tile = fineTile();
    g.submit(DocumentCommand::importTiles({TileData{1, 0, atelier::encodeTile(tile.data(), 256, 256, TileFormat::Rgba16F)}}));
    BrushParams brush;
    brush.maxDiameter = 30.0f;
    brush.color = {0.9f, 0.1f, 0.1f, 1.0f};
    g.renderer.setBrush(brush);
    g.stroke(20, 20, 200, 200);
    ASSERT_EQ(g.strokes.size(), 1u);
    EXPECT_EQ(g.renderer.spillSnapshots(*g.device, SIZE_MAX), 0u);  // GPU-Kopie → Arbeitsspeicher
    g.submit(DocumentCommand::swap(g.strokes[0]));                     // rückgängig
    std::vector<uint8_t> back;
    const std::vector<TileData> saved = g.renderer.exportTiles(g.device.get(), {1});
    ASSERT_FALSE(saved.empty());
    ASSERT_TRUE(atelier::decodeTileHalf(saved[0].data, 256, 256, back));
    EXPECT_EQ(back, tile);
}

TEST(GpuDeepColor, AchtBitLeinwandBleibtAchtBit) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    EXPECT_FALSE(g.renderer.deepColor());
    g.renderer.setBrush(BrushParams{});
    g.stroke(20, 20, 200, 20);
    const std::vector<TileData> saved = g.renderer.exportTiles(g.device.get(), {});
    ASSERT_FALSE(saved.empty());
    EXPECT_EQ(saved[0].data[8], 0);
}

// Die Anzeige rechnet dasselbe Druckmodell wie color_proof.h (und der CMYK-Export).
TEST(GpuDeepColor, DruckvorschauImShaderWieDasModell) {
    auto device = atelier::testing::createGpuTestDevice();
    ASSERT_TRUE(device);
    const float colors[][3] = {{1, 1, 1}, {0, 0, 1}, {1, 0, 0}, {0, 1, 0}, {0.5f, 0.5f, 0.5f}, {0.9f, 0.6f, 0.2f},
                               {0, 0, 0}, {0.2f, 0.8f, 0.9f}};
    constexpr int kCount = 8;
    std::vector<uint8_t> source(kCount * 4);
    for (int i = 0; i < kCount; ++i) {
        for (int c = 0; c < 3; ++c) source[i * 4 + c] = static_cast<uint8_t>(std::lround(colors[i][c] * 255.0f));
        source[i * 4 + 3] = 255;
    }
    auto texture = device->createTexture({kCount, 1, rhi::TextureFormat::RGBA8, rhi::TextureFilter::Nearest}, source.data());
    auto target = device->createTexture({kCount, 1, rhi::TextureFormat::RGBA8, rhi::TextureFilter::Nearest, true}, nullptr);
    ASSERT_TRUE(texture && target);
    for (ColorProof proof : {ColorProof::Coated, ColorProof::Uncoated}) {
        device->beginFrame({1, 1});
        device->setRenderTarget(target.get());
        device->clear({0, 0, 0, 0});
        device->setColorProof(static_cast<int32_t>(proof));
        const rhi::Rect all{0, 0, kCount, 1};
        device->drawTexturedQuad(*texture, all, all);
        device->setColorProof(0);
        std::vector<uint8_t> out(kCount * 4);
        ASSERT_TRUE(device->readRegion(*target, all, out.data()));
        device->setRenderTarget(nullptr);
        device->endFrame();
        for (int i = 0; i < kCount; ++i) {
            const auto expected = atelier::proofColor(proof, source[i * 4] / 255.0f, source[i * 4 + 1] / 255.0f,
                                                      source[i * 4 + 2] / 255.0f);
            for (int c = 0; c < 3; ++c) {
                EXPECT_NEAR(out[i * 4 + c], expected[c] * 255.0f, 2.0f)
                    << "Modell " << static_cast<int>(proof) << ", Farbe " << i << ", Kanal " << c;
            }
            EXPECT_EQ(out[i * 4 + 3], 255);
        }
    }
}

TEST(GpuDeepColor, DruckmodellBekannteWerte) {
    // Dieselben Werte prüft core/io CmykModelTest: Separation und Druck bleiben in beiden Kopien gleich.
    const auto& coated = atelier::proofModel(ColorProof::Coated);
    const auto white = atelier::separate(coated, 1, 1, 1);
    EXPECT_EQ(white, (std::array<float, 4>{0, 0, 0, 0}));
    // Tiefschwarz: K voll, C, M, Y bis zum Gesamtauftrag von 300 %.
    const auto black = atelier::separate(coated, 0, 0, 0);
    for (int i = 0; i < 3; ++i) EXPECT_NEAR(black[i], 2.0f / 3.0f, 1e-5f);
    EXPECT_EQ(black[3], 1.0f);
    // Grau druckt mit (fast nur) Schwarz tonwertrichtig.
    const auto grey = atelier::separate(coated, 0.5f, 0.5f, 0.5f);
    EXPECT_NEAR(grey[0], 0.0095f, 1e-3f);
    EXPECT_EQ(grey[1], 0.0f);
    EXPECT_NEAR(grey[3], 0.6370f, 1e-3f);
    const auto greyProof = atelier::proofColor(ColorProof::Coated, 0.5f, 0.5f, 0.5f);
    EXPECT_NEAR(greyProof[0], 0.5000f, 1e-3f);
    EXPECT_NEAR(greyProof[1], 0.4956f, 1e-3f);
    EXPECT_NEAR(greyProof[2], 0.4981f, 1e-3f);
    // Farben im Druckumfang bleiben nah, Blau schrumpft auf den Vollton aus Cyan und Magenta.
    const auto orange = atelier::separate(coated, 0.9f, 0.6f, 0.2f);
    EXPECT_NEAR(orange[1], 0.3947f, 1e-3f);
    EXPECT_NEAR(orange[2], 0.8280f, 1e-3f);
    EXPECT_NEAR(orange[3], 0.1377f, 1e-3f);
    const auto orangeProof = atelier::proofColor(ColorProof::Coated, 0.9f, 0.6f, 0.2f);
    EXPECT_NEAR(orangeProof[0], 0.8598f, 1e-3f);
    EXPECT_NEAR(orangeProof[1], 0.5911f, 1e-3f);
    EXPECT_NEAR(orangeProof[2], 0.1835f, 1e-3f);
    const auto blue = atelier::proofColor(ColorProof::Coated, 0, 0, 1);
    EXPECT_NEAR(blue[0], 0.180f, 1e-3f);
    EXPECT_NEAR(blue[2], 0.573f, 1e-3f);
    const auto paper = atelier::print(coated, 0, 0, 0, 0);
    EXPECT_NEAR(paper[0], 1.0f, 1e-5f);
}
