// Auswahl (Spec 06 §1) im Renderer mit echtem Gerät: Formen, Fläche, Umkehren, weiche Kante, Malen nur innerhalb.

#include <gtest/gtest.h>

#include <array>
#include <memory>
#include <vector>

#include "gpu_fixture.h"

using atelier::BrushParams;
using atelier::DocumentCommand;
using atelier::LayerStack;
using atelier::Renderer;
using atelier::SelectionOp;
using atelier::testing::GpuRenderer;
namespace rhi = atelier::rhi;

namespace {

constexpr uint64_t kRecord = Renderer::kFirstDocumentRecord + 100;

void brush(GpuRenderer& g, rhi::Color color, float diameter = 30.0f) {
    BrushParams b;
    b.maxDiameter = diameter;
    b.setMinDiameterRatio(1.0f);
    b.hardness = 1.0f;
    b.color = color;
    g.renderer.setBrush(b);
}

/// Rechteck in Leinwandkoordinaten als Polygon in Oberflächenkoordinaten auswählen.
DocumentCommand rect(GpuRenderer& g, float x0, float y0, float x1, float y1, uint64_t record, bool subtract = false) {
    DocumentCommand c = DocumentCommand::select(SelectionOp::Polygon, record);
    c.subtract = subtract;
    c.points = std::make_shared<const std::vector<float>>(
        std::vector<float>{g.sx(x0), g.sy(y0), g.sx(x1), g.sy(y0), g.sx(x1), g.sy(y1), g.sx(x0), g.sy(y1)});
    return c;
}

uint8_t sel(const GpuRenderer& g, int x, int y) {
    const auto& m = g.renderer.selectionMask();
    return m.empty() ? 0 : m[static_cast<size_t>(y) * 512 + static_cast<size_t>(x)];
}

std::array<int, 4> layerPixel(GpuRenderer& g, int64_t layer, int x, int y) {
    const size_t tile = static_cast<size_t>(y / 256) * 2 + static_cast<size_t>(x / 256);
    const std::vector<uint8_t> t = g.renderer.readLayerTile(*g.device, layer, tile);
    if (t.empty()) return {0, 0, 0, 0};
    const size_t i = (static_cast<size_t>(y % 256) * 256 + static_cast<size_t>(x % 256)) * 4;
    return {t[i], t[i + 1], t[i + 2], t[i + 3]};
}

}  // namespace

TEST(GpuSelection, RechteckBeschraenktDenStrichUndIstRueckgaengigMachbar) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    g.submit(rect(g, 0, 0, 200, 512, kRecord));
    ASSERT_TRUE(g.renderer.hasSelection());
    EXPECT_EQ(sel(g, 100, 100), 255);
    EXPECT_EQ(sel(g, 300, 100), 0);
    brush(g, {0, 0, 0, 1});
    g.stroke(40, 100, 460, 100);
    EXPECT_EQ(layerPixel(g, 1, 100, 100)[3], 255) << "innerhalb gemalt";
    EXPECT_EQ(layerPixel(g, 1, 300, 100)[3], 0) << "außerhalb nicht";
    // Rückgängig: wieder ohne Auswahl, Wiederholen bringt sie zurück.
    g.submit(DocumentCommand::swap(kRecord));
    EXPECT_FALSE(g.renderer.hasSelection());
    g.submit(DocumentCommand::swap(kRecord));
    EXPECT_EQ(sel(g, 100, 100), 255);
}

TEST(GpuSelection, HinzufuegenEntfernenUmkehrenUndAufheben) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    g.submit(rect(g, 0, 0, 100, 100, kRecord));
    g.submit(rect(g, 300, 300, 400, 400, kRecord + 1));
    EXPECT_EQ(sel(g, 50, 50), 255);
    EXPECT_EQ(sel(g, 350, 350), 255);
    g.submit(rect(g, 0, 0, 50, 100, kRecord + 2, /* subtract = */ true));
    EXPECT_EQ(sel(g, 25, 50), 0);
    EXPECT_EQ(sel(g, 75, 50), 255);
    g.submit(DocumentCommand::select(SelectionOp::Invert, kRecord + 3));
    EXPECT_EQ(sel(g, 25, 50), 255);
    EXPECT_EQ(sel(g, 75, 50), 0);
    g.submit(DocumentCommand::select(SelectionOp::Clear, kRecord + 4));
    EXPECT_FALSE(g.renderer.hasSelection());
    // Umkehren ohne Auswahl wählt alles.
    g.submit(DocumentCommand::select(SelectionOp::Invert, kRecord + 5));
    EXPECT_EQ(sel(g, 500, 500), 255);
}

TEST(GpuSelection, GleicherEintragRechnetVomSelbenStandNeu) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    g.submit(rect(g, 0, 0, 100, 100, kRecord));
    // Weiche Kante wie beim Ziehen am Regler: jeder Wert vom Stand vor dem Regler aus.
    DocumentCommand feather = DocumentCommand::select(SelectionOp::Feather, kRecord + 1);
    feather.amount = 40.0f;
    g.submit(feather);
    const uint8_t soft = sel(g, 100, 50);
    EXPECT_GT(soft, 60);
    EXPECT_LT(soft, 200);
    feather.amount = 0.0f;
    g.submit(feather);
    EXPECT_EQ(sel(g, 100, 50), 0) << "zurück auf den Stand davor, nicht doppelt weichgezeichnet";
    EXPECT_EQ(sel(g, 50, 50), 255);
}

TEST(GpuSelection, AutomatischWaehltDieFlaecheUndFuellenBleibtInnerhalb) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    brush(g, {0, 0, 0, 1}, 12.0f);
    g.stroke(300, -20, 300, 540);  // Wand auf Ebene 1
    DocumentCommand flood = DocumentCommand::select(SelectionOp::Flood, kRecord);
    flood.x = g.sx(100);
    flood.y = g.sy(100);
    flood.threshold = 0.1f;
    g.submit(flood);
    EXPECT_EQ(sel(g, 100, 100), 255);
    EXPECT_EQ(sel(g, 400, 100), 0) << "jenseits der Wand";
    LayerStack s = LayerStack::initial();
    s.layers.push_back({2});
    s.activeId = 2;
    g.submit(DocumentCommand::sync(s));
    g.submit(DocumentCommand::fillLayer(2, {1, 0, 0, 1}, 0));
    EXPECT_EQ(layerPixel(g, 2, 100, 100)[3], 255);
    EXPECT_EQ(layerPixel(g, 2, 400, 100)[3], 0);
}

TEST(GpuSelection, LeerenUndKopierenBetreffenNurDieAuswahl) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    brush(g, {0, 0, 0, 1});
    g.stroke(40, 100, 460, 100);
    g.submit(rect(g, 0, 0, 200, 512, kRecord));
    LayerStack s = LayerStack::initial();
    s.layers.push_back({2});
    g.submit(DocumentCommand::sync(s));
    g.submit(DocumentCommand::copySelection(1, 2));
    EXPECT_EQ(layerPixel(g, 2, 100, 100)[3], 255);
    EXPECT_EQ(layerPixel(g, 2, 300, 100)[3], 0);
    g.submit(DocumentCommand::clear(1, kRecord + 1));
    EXPECT_EQ(layerPixel(g, 1, 100, 100)[3], 0) << "innerhalb geleert";
    EXPECT_EQ(layerPixel(g, 1, 300, 100)[3], 255) << "außerhalb bleibt";
    g.submit(DocumentCommand::swap(kRecord + 1));
    EXPECT_EQ(layerPixel(g, 1, 100, 100)[3], 255);
}

TEST(GpuSelection, RadierenUndWischenNurInnerhalb) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    brush(g, {0, 0, 0, 1});
    g.stroke(40, 100, 460, 100);
    g.submit(rect(g, 0, 0, 200, 512, kRecord));
    BrushParams eraser;
    eraser.tool = atelier::BrushTool::Erase;
    eraser.maxDiameter = 60.0f;
    eraser.setMinDiameterRatio(1.0f);
    g.renderer.setBrush(eraser);
    g.stroke(40, 100, 460, 100);
    EXPECT_EQ(layerPixel(g, 1, 100, 100)[3], 0);
    EXPECT_EQ(layerPixel(g, 1, 300, 100)[3], 255);
    // Wischen malt direkt in die Ebene; außerhalb der Auswahl stellt es den Stand davor wieder her.
    brush(g, {0, 0, 0, 1});
    g.stroke(300, 60, 300, 140);  // senkrechte Linie außerhalb
    const std::vector<uint8_t> outside = g.renderer.readLayerTile(*g.device, 1, 1);
    BrushParams smudge;
    smudge.tool = atelier::BrushTool::Smudge;
    smudge.maxDiameter = 60.0f;
    smudge.setMinDiameterRatio(1.0f);
    g.renderer.setBrush(smudge);
    g.stroke(330, 50, 270, 150);
    EXPECT_EQ(g.renderer.readLayerTile(*g.device, 1, 1), outside);
    // Über die Grenze gewischt: außerhalb (x = 230) bleibt das Pixel, innerhalb kommt Farbe hinzu.
    const auto edge = layerPixel(g, 1, 230, 100);
    g.stroke(250, 100, 120, 100);
    EXPECT_EQ(layerPixel(g, 1, 230, 100), edge);
    EXPECT_GT(layerPixel(g, 1, 170, 100)[3], 0) << "Farbe in die geleerte Auswahl gezogen";
}

TEST(GpuSelection, AuswahlAusEbeneUndLaden) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    brush(g, {0, 0, 0, 1});
    g.stroke(40, 100, 460, 100);
    DocumentCommand fromLayer = DocumentCommand::select(SelectionOp::FromLayer, kRecord);
    fromLayer.target = 1;
    g.submit(fromLayer);
    EXPECT_EQ(sel(g, 200, 100), 255);
    EXPECT_EQ(sel(g, 200, 300), 0);
    const std::vector<uint8_t> saved = g.renderer.selectionMask();
    g.submit(DocumentCommand::select(SelectionOp::Clear, kRecord + 1));
    DocumentCommand load = DocumentCommand::select(SelectionOp::Load, kRecord + 2);
    load.pixels = std::make_shared<const std::vector<uint8_t>>(saved);
    g.submit(load);
    EXPECT_EQ(g.renderer.selectionMask(), saved);
}

TEST(GpuSelection, EbeneLesenLiefertDieGanzeLeinwand) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    brush(g, {0, 0, 0, 1});
    g.stroke(40, 300, 460, 300);  // über zwei Tiles der unteren Reihe
    const std::vector<uint8_t> pixels = g.renderer.readLayer(*g.device, 1);
    ASSERT_EQ(pixels.size(), static_cast<size_t>(512) * 512 * 4);
    const auto alpha = [&](int x, int y) { return pixels[(static_cast<size_t>(y) * 512 + static_cast<size_t>(x)) * 4 + 3]; };
    EXPECT_EQ(alpha(100, 300), 255);
    EXPECT_EQ(alpha(400, 300), 255);
    EXPECT_EQ(alpha(100, 100), 0) << "unbelegtes Tile bleibt leer";
    EXPECT_EQ(alpha(100, 300), layerPixel(g, 1, 100, 300)[3]);
    EXPECT_TRUE(g.renderer.readLayer(*g.device, 99).empty()) << "unbekannte Ebene";
}
