// Transformieren (Spec 06 §2) im Renderer mit echtem Gerät: Verschieben, Drehen, Auswahl, Verwerfen, Rückgängig.

#include <gtest/gtest.h>

#include <array>
#include <cmath>
#include <functional>
#include <memory>
#include <vector>

#include "gpu_fixture.h"

using atelier::BrushParams;
using atelier::DocumentCommand;
using atelier::Renderer;
using atelier::SelectionOp;
using atelier::TransformMesh;
using atelier::testing::GpuRenderer;
namespace rhi = atelier::rhi;

namespace {

constexpr uint64_t kRecord = Renderer::kFirstDocumentRecord + 200;

void brush(GpuRenderer& g, float diameter = 20.0f) {
    BrushParams b;
    b.maxDiameter = diameter;
    b.setMinDiameterRatio(1.0f);
    b.hardness = 1.0f;
    b.color = {0, 0, 0, 1};
    g.renderer.setBrush(b);
}

/// Netz über source mit cols × rows Feldern, Zielpunkte durch f.
TransformMesh mesh(rhi::Rect source, const std::function<std::array<float, 2>(float, float)>& f, int interpolation = 1,
                   int cols = 4, int rows = 4) {
    TransformMesh m;
    m.source = source;
    m.cols = cols;
    m.rows = rows;
    m.interpolation = interpolation;
    for (int j = 0; j <= rows; ++j) {
        for (int i = 0; i <= cols; ++i) {
            const auto p = f(source.x + source.width * static_cast<float>(i) / static_cast<float>(cols),
                             source.y + source.height * static_cast<float>(j) / static_cast<float>(rows));
            m.points.push_back(p[0]);
            m.points.push_back(p[1]);
        }
    }
    return m;
}

int alpha(GpuRenderer& g, int x, int y) {
    const size_t tile = static_cast<size_t>(y / 256) * 2 + static_cast<size_t>(x / 256);
    const std::vector<uint8_t> t = g.renderer.readLayerTile(*g.device, 1, tile);
    if (t.empty()) return 0;
    return t[(static_cast<size_t>(y % 256) * 256 + static_cast<size_t>(x % 256)) * 4 + 3];
}

}  // namespace

TEST(GpuTransform, VerschiebenUndUebernehmenUndRueckgaengig) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    brush(g);
    g.stroke(50, 100, 150, 100);  // waagerechte Linie
    g.submit(DocumentCommand::transformBegin({1}));
    const rhi::Rect b = g.renderer.transformBounds();
    EXPECT_NEAR(b.x, 40, 3);
    EXPECT_NEAR(b.width, 120, 4);
    EXPECT_NEAR(b.y, 90, 3);
    // Um (200, 250) verschieben, nächster Nachbar: exakt.
    g.submit(DocumentCommand::transformUpdate(
        mesh(b, [](float x, float y) { return std::array<float, 2>{x + 200, y + 250}; }, 0)));
    EXPECT_EQ(alpha(g, 100, 100), 0) << "alter Platz leer";
    EXPECT_EQ(alpha(g, 300, 350), 255) << "neuer Platz";
    g.submit(DocumentCommand::transformCommit(kRecord));
    EXPECT_FALSE(g.renderer.transformActive());
    g.submit(DocumentCommand::swap(kRecord));
    EXPECT_EQ(alpha(g, 100, 100), 255) << "Rückgängig";
    EXPECT_EQ(alpha(g, 300, 350), 0);
    g.submit(DocumentCommand::swap(kRecord));
    EXPECT_EQ(alpha(g, 300, 350), 255) << "Wiederholen";
}

TEST(GpuTransform, VorschauRechnetImmerVomOriginalUndVerwerfenStelltHer) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    brush(g);
    g.stroke(50, 100, 150, 100);
    const std::vector<uint8_t> before = g.renderer.readLayerTile(*g.device, 1, 0);
    g.submit(DocumentCommand::transformBegin({1}));
    const rhi::Rect b = g.renderer.transformBounds();
    // Viele kleine Schritte hin und zurück: zurück am Start ist das Bild bitgleich (keine wachsende Unschärfe).
    for (int k = 1; k <= 5; ++k) {
        const float d = 3.3f * static_cast<float>(k);
        g.submit(DocumentCommand::transformUpdate(mesh(b, [d](float x, float y) { return std::array<float, 2>{x + d, y + d}; })));
    }
    g.submit(DocumentCommand::transformUpdate(mesh(b, [](float x, float y) { return std::array<float, 2>{x, y}; }, 0)));
    EXPECT_EQ(g.renderer.readLayerTile(*g.device, 1, 0), before);
    // Verwerfen nach einer Verschiebung stellt das Original her.
    g.submit(DocumentCommand::transformUpdate(mesh(b, [](float x, float y) { return std::array<float, 2>{x + 300, y}; })));
    g.submit(DocumentCommand::transformCancel());
    EXPECT_EQ(g.renderer.readLayerTile(*g.device, 1, 0), before);
    EXPECT_TRUE(g.renderer.readLayerTile(*g.device, 1, 1).empty());
}

TEST(GpuTransform, DrehenUmNeunzigGrad) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    brush(g);
    g.stroke(100, 200, 300, 200);  // waagerecht durch die Mitte (200, 200)
    g.submit(DocumentCommand::transformBegin({1}));
    const rhi::Rect b = g.renderer.transformBounds();
    g.submit(DocumentCommand::transformUpdate(mesh(b, [](float x, float y) {
        return std::array<float, 2>{200 - (y - 200), 200 + (x - 200)};
    })));
    EXPECT_EQ(alpha(g, 200, 120), 255) << "jetzt senkrecht";
    EXPECT_EQ(alpha(g, 200, 280), 255);
    EXPECT_EQ(alpha(g, 120, 200), 0);
}

TEST(GpuTransform, NurDieAuswahlUndSieWandertMit) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    brush(g);
    g.stroke(50, 100, 450, 100);
    // Linke Hälfte auswählen.
    DocumentCommand rect = DocumentCommand::select(SelectionOp::Polygon, kRecord);
    rect.points = std::make_shared<const std::vector<float>>(
        std::vector<float>{g.sx(0), g.sy(0), g.sx(256), g.sy(0), g.sx(256), g.sy(512), g.sx(0), g.sy(512)});
    g.submit(rect);
    g.submit(DocumentCommand::transformBegin({1}));
    const rhi::Rect b = g.renderer.transformBounds();
    EXPECT_LT(b.x + b.width, 262.0f) << "Rahmen nur um den ausgewählten Teil";
    g.submit(DocumentCommand::transformUpdate(
        mesh(b, [](float x, float y) { return std::array<float, 2>{x, y + 200}; }, 0)));
    EXPECT_EQ(alpha(g, 100, 100), 0) << "ausgewählter Teil verschoben";
    EXPECT_EQ(alpha(g, 100, 300), 255);
    EXPECT_EQ(alpha(g, 400, 100), 255) << "Rest bleibt";
    const auto& sel = g.renderer.selectionMask();
    ASSERT_FALSE(sel.empty());
    EXPECT_EQ(sel[300 * 512 + 100], 255) << "Auswahl wandert mit";
    g.submit(DocumentCommand::transformCommit(kRecord + 1));
    g.submit(DocumentCommand::swap(kRecord + 1));
    EXPECT_EQ(alpha(g, 100, 100), 255);
    EXPECT_EQ(g.renderer.selectionMask()[100 * 512 + 100], 255) << "Auswahl auch zurück";
}

TEST(GpuTransform, PerspektiveUndBikubischBleibenImRahmen) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    brush(g, 40.0f);
    g.stroke(100, 150, 300, 150);
    g.submit(DocumentCommand::transformBegin({1}));
    const rhi::Rect b = g.renderer.transformBounds();
    // Trapez: oben schmaler (Zielpunkte bilinear, wie ein feines Netz einer Perspektive).
    g.submit(DocumentCommand::transformUpdate(mesh(
        b,
        [b](float x, float y) {
            const float u = (x - b.x) / b.width, v = (y - b.y) / b.height;
            const float left = 150 - 50 * v, right = 250 + 50 * v;
            return std::array<float, 2>{left + (right - left) * u, 300 + 100 * v};
        },
        2, 16, 16)));
    EXPECT_GT(alpha(g, 200, 350), 200);
    EXPECT_EQ(alpha(g, 200, 150), 0);
    EXPECT_EQ(alpha(g, 60, 350), 0) << "nichts außerhalb des Trapezes";
}
