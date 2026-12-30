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

// --- Lückenschluss, Symmetrie, Rechnen im Hintergrund (Spec 13 §4.1) ---

namespace {

constexpr uint64_t kRecord = atelier::Renderer::kFirstDocumentRecord + 11;

/// Alle Tiles der Ebene 1; liest den Endstand.
std::vector<std::vector<uint8_t>> tiles(GpuRenderer& g) {
    std::vector<std::vector<uint8_t>> out;
    for (size_t t = 0; t < 4; ++t) out.push_back(g.tile(t));
    return out;
}

/// Wie wall, aber mit einer 8 px hohen Lücke in der Mitte (Linienenden rund, deshalb knapp 8).
void wallWithGap(GpuRenderer& g) {
    BrushParams brush;
    brush.maxDiameter = 12.0f;
    brush.setMinDiameterRatio(1.0f);
    brush.hardness = 1.0f;
    brush.color = {0.0f, 0.0f, 0.0f, 1.0f};
    g.renderer.setBrush(brush);
    g.stroke(300, -20, 300, 200);
    g.stroke(300, 220, 300, 540);
}

}  // namespace

TEST(GpuFill, LueckenschlussHaeltDieFuellungAuf) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    wallWithGap(g);
    g.submit(DocumentCommand::fillPreview(1, g.sx(100), g.sy(100), kRed, 0.1f));
    EXPECT_EQ(alphaAt(g.tile(1), 400 - 256, 100), 255) << "ohne läuft sie aus";
    g.submit(DocumentCommand::fillPreview(1, g.sx(100), g.sy(100), kRed, 0.1f, false, {atelier::FillBoundary::Layer, 10, false}));
    EXPECT_EQ(alphaAt(g.tile(1), 400 - 256, 100), 0);
    EXPECT_EQ(alphaAt(g.tile(1), 280 - 256, 210), 255);
    EXPECT_EQ(alphaAt(g.tile(1), 320 - 256, 210), 0);
}

TEST(GpuFill, SymmetrieFuelltAuchGespiegelt) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    wall(g);
    BrushParams brush;
    brush.maxDiameter = 12.0f;
    brush.setMinDiameterRatio(1.0f);
    brush.color = {0.0f, 0.0f, 0.0f, 1.0f};
    g.renderer.setBrush(brush);
    g.stroke(200, -20, 200, 540);  // drei Flächen: links, Mitte, rechts
    atelier::GuideParams guide;
    guide.type = atelier::GuideType::Symmetry;
    guide.originX = 250;
    guide.originY = 256;
    const auto right = [&](bool mirror) {
        g.submit(DocumentCommand::fillPreview(1, g.sx(100), g.sy(100), kRed, 0.1f, false, {atelier::FillBoundary::Layer, 0, mirror}));
        EXPECT_EQ(alphaAt(g.tile(0), 100, 100), 255);
        EXPECT_EQ(alphaAt(g.tile(0), 250, 100), 0) << "die Mitte bleibt leer";
        return alphaAt(g.tile(1), 400 - 256, 100);
    };
    g.renderer.setGuide(guide);
    EXPECT_EQ(right(true), 0) << "ohne Assistiertes Zeichnen keine Symmetrie";
    guide.assist = true;
    g.renderer.setGuide(guide);
    EXPECT_EQ(right(false), 0);
    EXPECT_EQ(right(true), 255);
}

TEST(GpuFill, BreitetSichSichtbarAusUndKommtAlleinAnsEnde) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    wall(g);
    GpuRenderer h;
    ASSERT_TRUE(h.device);
    wall(h);
    h.submit(DocumentCommand::fillPreview(1, h.sx(100), h.sy(100), kRed, 0.1f));
    const auto want = tiles(h);

    g.submit(DocumentCommand::fillPreview(1, g.sx(100), g.sy(100), kRed, 0.1f));
    g.submit(DocumentCommand::fillCommit(kRecord));
    EXPECT_TRUE(g.renderer.fillCommitting());
    EXPECT_TRUE(g.renderer.workPending());
    int frames = 0;
    for (; frames < 2000 && g.renderer.workPending(); ++frames) g.renderer.renderFrame(*g.device, atelier::testing::kGpuSurface);
    EXPECT_FALSE(g.renderer.workPending());
    EXPECT_FALSE(g.renderer.fillPreviewActive()) << "übernommen und fertig";
    EXPECT_GT(frames, 1) << "nicht alles in einem Bild";
    EXPECT_EQ(tiles(g), want) << "Endstand unabhängig von der Ausbreitung";
}

TEST(GpuFill, RueckgaengigUndStrichWartenAufDieRechnung) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    wall(g);
    const auto before = tiles(g);
    g.submit(DocumentCommand::fillPreview(1, g.sx(100), g.sy(100), kRed, 0.1f));
    g.submit(DocumentCommand::fillCommit(kRecord));
    g.submit(DocumentCommand::swap(kRecord));  // sofort, die Fläche rechnet noch
    EXPECT_EQ(tiles(g), before);
    g.submit(DocumentCommand::swap(kRecord));
    EXPECT_EQ(alphaAt(g.tile(0), 100, 100), 255) << "Wiederholen bringt die Füllung";
    g.submit(DocumentCommand::swap(kRecord));

    g.submit(DocumentCommand::fillPreview(1, g.sx(100), g.sy(100), kRed, 0.1f));
    g.submit(DocumentCommand::fillCommit(kRecord + 1));
    g.stroke(50, 100, 150, 100);
    EXPECT_EQ(red(g.tile(0), 100, 100), 0) << "der Strich liegt über der Füllung";
    EXPECT_NEAR(red(g.tile(0), 100, 150), 230, 2);
}

TEST(GpuFill, AbbrechenNachDemLoslassen) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    wall(g);
    const auto before = tiles(g);
    // Während sie rechnet oder wächst …
    g.submit(DocumentCommand::fillPreview(1, g.sx(100), g.sy(100), kRed, 0.1f));
    g.submit(DocumentCommand::fillCommit(kRecord));
    g.renderer.renderFrame(*g.device, atelier::testing::kGpuSurface);
    g.submit(DocumentCommand::fillCancel(kRecord));
    EXPECT_FALSE(g.renderer.fillPreviewActive());
    EXPECT_EQ(tiles(g), before);
    // … und wenn sie gerade fertig geworden ist.
    g.submit(DocumentCommand::fillPreview(1, g.sx(100), g.sy(100), kRed, 0.1f));
    g.submit(DocumentCommand::fillCommit(kRecord + 1));
    EXPECT_NE(tiles(g), before);
    g.submit(DocumentCommand::fillCancel(kRecord + 1));
    EXPECT_EQ(tiles(g), before);
}

TEST(GpuFill, SchwellwertZiehenZeigtDieJuengsteVorschau) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    wall(g);
    for (int i = 0; i < 20; ++i) {
        g.submit(DocumentCommand::fillPreview(1, g.sx(100), g.sy(100), kRed, 0.01f * static_cast<float>(i)));
        if (i % 3 == 0) g.renderer.renderFrame(*g.device, atelier::testing::kGpuSurface);
    }
    g.submit(DocumentCommand::fillPreview(1, g.sx(400), g.sy(100), kRed, 0.1f));
    EXPECT_TRUE(g.tile(0).empty()) << "links wieder leer";
    EXPECT_EQ(alphaAt(g.tile(1), 400 - 256, 100), 255);
    g.submit(DocumentCommand::fillCancel());
}
