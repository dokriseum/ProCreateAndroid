// ColorDrop (Spec 05 §3) im Renderer mit echtem GLES-Kontext.

#include <gtest/gtest.h>

#include "gpu_fixture.h"

using atelier::BrushParams;
using atelier::DocumentCommand;
using atelier::testing::alphaAt;
using atelier::testing::GpuRenderer;

namespace {

constexpr atelier::rhi::Color kRed{0.9f, 0.1f, 0.1f, 1.0f};

/// Senkrechte deckende Linie bei x = 300 über die ganze Höhe: teilt die 512²-Leinwand.
void wall(GpuRenderer& g) {
    BrushParams brush;
    brush.maxDiameter = 12.0f;
    brush.setMinDiameterRatio(1.0f);
    brush.hardness = 1.0f;
    brush.color = {0.0f, 0.0f, 0.0f, 1.0f};
    g.renderer.setBrush(brush);
    g.stroke(300, -20, 300, 540);
}

uint8_t red(const std::vector<uint8_t>& tile, int x, int y) { return tile[(static_cast<size_t>(y) * 256 + x) * 4]; }

}  // namespace

TEST(GpuFill, VorschauUebernehmenUndRueckgaengig) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    wall(g);
    const std::vector<uint8_t> before0 = g.tile(0);
    const std::vector<uint8_t> before1 = g.tile(1);
    const std::vector<uint8_t> before3 = g.tile(3);
    ASSERT_TRUE(g.tile(2).empty());

    g.submit(DocumentCommand::fillPreview(1, g.sx(100), g.sy(100), kRed, 0.1f));
    EXPECT_TRUE(g.renderer.fillPreviewActive());
    const std::vector<uint8_t> left = g.tile(0);
    EXPECT_EQ(alphaAt(left, 100, 100), 255);
    EXPECT_NEAR(red(left, 100, 100), 230, 2);
    // Tile 1 (x 256..511): links der Linie gefüllt, rechts nicht.
    const std::vector<uint8_t> right = g.tile(1);
    EXPECT_NEAR(red(right, 280 - 256, 100), 230, 2);
    EXPECT_EQ(alphaAt(right, 400 - 256, 100), 0);
    EXPECT_EQ(red(right, 300 - 256, 100), 0) << "Linie bleibt schwarz";

    // Neue Vorschau auf der rechten Seite ersetzt die linke.
    g.submit(DocumentCommand::fillPreview(1, g.sx(400), g.sy(100), kRed, 0.1f));
    EXPECT_EQ(g.tile(0), before0) << "linke Fläche wieder wie vorher";
    EXPECT_EQ(alphaAt(g.tile(1), 400 - 256, 100), 255);

    g.submit(DocumentCommand::fillCommit(atelier::Renderer::kFirstDocumentRecord + 7));
    EXPECT_FALSE(g.renderer.fillPreviewActive());
    const std::vector<uint8_t> filled1 = g.tile(1);
    g.submit(DocumentCommand::swap(atelier::Renderer::kFirstDocumentRecord + 7));
    EXPECT_EQ(g.tile(1), before1) << "Rückgängig bitgleich";
    EXPECT_EQ(g.tile(3), before3);
    EXPECT_TRUE(g.tile(2).empty()) << "vorher leeres Tile ist wieder frei";
    g.submit(DocumentCommand::swap(atelier::Renderer::kFirstDocumentRecord + 7));
    EXPECT_EQ(g.tile(1), filled1) << "Wiederholen";
}

TEST(GpuFill, VerwerfenStelltWiederHerUndGesperrtBleibtUnberuehrt) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    wall(g);
    const std::vector<uint8_t> before = g.tile(0);
    g.submit(DocumentCommand::fillPreview(1, g.sx(100), g.sy(100), kRed, 0.1f));
    EXPECT_NE(g.tile(0), before);
    g.submit(DocumentCommand::fillCancel());
    EXPECT_EQ(g.tile(0), before);
    EXPECT_TRUE(g.tile(2).empty());
    EXPECT_FALSE(g.renderer.fillPreviewActive());

    atelier::LayerStack stack = atelier::LayerStack::initial();
    stack.layers[0].locked = true;
    g.submit(DocumentCommand::sync(stack));
    g.submit(DocumentCommand::fillPreview(1, g.sx(100), g.sy(100), kRed, 0.1f));
    EXPECT_FALSE(g.renderer.fillPreviewActive());
    EXPECT_EQ(g.tile(0), before);
}

TEST(GpuFill, LeereEbeneWirdGanzGefuelltNebenDerLeinwandNichts) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    g.submit(DocumentCommand::fillPreview(1, g.sx(-10), g.sy(100), kRed, 0.0f));
    for (size_t t = 0; t < 4; ++t) EXPECT_TRUE(g.tile(t).empty());
    g.submit(DocumentCommand::fillPreview(1, g.sx(10), g.sy(10), kRed, 0.0f));
    for (size_t t = 0; t < 4; ++t) EXPECT_EQ(alphaAt(g.tile(t), 255, 255), 255) << t;
    g.submit(DocumentCommand::fillCommit(0));
}

TEST(GpuFill, UmfaerbenAendertNurDenStrichUndIstRueckgaengig) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    wall(g);
    const std::vector<uint8_t> before0 = g.tile(0);
    const std::vector<uint8_t> before1 = g.tile(1);
    // Auf die Linie: sie wird rot, die leere Fläche daneben bleibt leer.
    g.submit(DocumentCommand::fillPreview(1, g.sx(300), g.sy(100), kRed, 0.2f, true));
    EXPECT_TRUE(g.renderer.fillPreviewActive());
    const std::vector<uint8_t> tile = g.tile(1);
    EXPECT_NEAR(red(tile, 300 - 256, 100), 230, 2);
    EXPECT_EQ(alphaAt(tile, 300 - 256, 100), 255);
    EXPECT_EQ(alphaAt(tile, 400 - 256, 100), 0) << "leere Pixel bleiben leer";
    EXPECT_EQ(alphaAt(tile, 280 - 256, 100), 0);
    EXPECT_EQ(g.tile(0), before0) << "links nichts";
    // Auf leere Fläche: nichts zu tun.
    g.submit(DocumentCommand::fillPreview(1, g.sx(100), g.sy(100), kRed, 0.2f, true));
    EXPECT_EQ(g.tile(1), before1);
    g.submit(DocumentCommand::fillPreview(1, g.sx(300), g.sy(100), kRed, 0.2f, true));
    g.submit(DocumentCommand::fillCommit(atelier::Renderer::kFirstDocumentRecord + 3));
    g.submit(DocumentCommand::swap(atelier::Renderer::kFirstDocumentRecord + 3));
    EXPECT_EQ(g.tile(1), before1) << "Rückgängig bitgleich";
}
