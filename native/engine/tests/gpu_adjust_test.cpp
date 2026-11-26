// Anpassungs-Sitzung (Spec 07) im Renderer mit echtem Gerät: Vorschau vom Original, Stift-Modus, Auswahl, Anwenden.

#include <gtest/gtest.h>

#include <array>
#include <memory>
#include <vector>

#include "gpu_fixture.h"

using atelier::AdjustKind;
using atelier::AdjustParams;
using atelier::BrushParams;
using atelier::DocumentCommand;
using atelier::Renderer;
using atelier::SelectionOp;
using atelier::testing::GpuRenderer;

namespace {

constexpr uint64_t kRecord = Renderer::kFirstDocumentRecord + 300;

void redLine(GpuRenderer& g) {
    BrushParams b;
    b.maxDiameter = 40.0f;
    b.setMinDiameterRatio(1.0f);
    b.hardness = 1.0f;
    b.color = {1, 0, 0, 1};
    g.renderer.setBrush(b);
    g.stroke(40, 100, 460, 100);
}

DocumentCommand begin(bool pen) {
    DocumentCommand c = DocumentCommand::adjustCommand(DocumentCommand::Type::AdjustBegin);
    c.target = 1;
    c.subtract = pen;
    return c;
}

DocumentCommand hue(float degrees) {
    AdjustParams p;
    p.kind = AdjustKind::HueSaturationBrightness;
    p.v[0] = degrees;
    DocumentCommand c = DocumentCommand::adjustCommand(DocumentCommand::Type::AdjustSet);
    c.adjust = std::make_shared<const AdjustParams>(p);
    return c;
}

std::array<int, 4> px(GpuRenderer& g, int x, int y) {
    const size_t tile = static_cast<size_t>(y / 256) * 2 + static_cast<size_t>(x / 256);
    const std::vector<uint8_t> t = g.renderer.readLayerTile(*g.device, 1, tile);
    if (t.empty()) return {0, 0, 0, 0};
    const size_t i = (static_cast<size_t>(y % 256) * 256 + static_cast<size_t>(x % 256)) * 4;
    return {t[i], t[i + 1], t[i + 2], t[i + 3]};
}

}  // namespace

TEST(GpuAdjust, EbenenModusVorschauVomOriginalUndAnwenden) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    redLine(g);
    g.submit(begin(false));
    g.submit(hue(120));
    EXPECT_NEAR(px(g, 100, 100)[1], 255, 2) << "Rot wird Grün";
    g.submit(hue(240));  // vom Original aus, nicht von Grün
    EXPECT_NEAR(px(g, 100, 100)[2], 255, 2) << "Rot wird Blau";
    // Vorher/Nachher.
    DocumentCommand preview = DocumentCommand::adjustCommand(DocumentCommand::Type::AdjustPreview);
    preview.subtract = true;
    g.submit(preview);
    EXPECT_NEAR(px(g, 100, 100)[0], 255, 2);
    preview.subtract = false;
    g.submit(preview);
    DocumentCommand commit = DocumentCommand::adjustCommand(DocumentCommand::Type::AdjustCommit);
    commit.record = kRecord;
    g.submit(commit);
    EXPECT_FALSE(g.renderer.adjustActive());
    EXPECT_NEAR(px(g, 100, 100)[2], 255, 2);
    g.submit(DocumentCommand::swap(kRecord));
    EXPECT_NEAR(px(g, 100, 100)[0], 255, 2) << "Rückgängig";
}

TEST(GpuAdjust, StiftModusWirktNurWoGemaltWirdUndVerwerfenStelltHer) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    redLine(g);
    const std::vector<uint8_t> before = g.renderer.readLayerTile(*g.device, 1, 0);
    g.submit(begin(true));
    g.submit(hue(120));
    EXPECT_NEAR(px(g, 100, 100)[0], 255, 2) << "ohne Malen noch keine Wirkung";
    DocumentCommand paint = DocumentCommand::adjustCommand(DocumentCommand::Type::AdjustPaint);
    paint.points = std::make_shared<const std::vector<float>>(std::vector<float>{100, 60, 100, 140});
    paint.amount = 30;
    paint.threshold = 1;
    g.submit(paint);
    EXPECT_NEAR(px(g, 100, 100)[1], 255, 2) << "gemalt: grün";
    EXPECT_NEAR(px(g, 300, 100)[0], 255, 2) << "daneben: rot";
    g.submit(DocumentCommand::adjustCommand(DocumentCommand::Type::AdjustCancel));
    EXPECT_EQ(g.renderer.readLayerTile(*g.device, 1, 0), before);
}

TEST(GpuAdjust, AuswahlBegrenztUndWeichzeichnerReichtUeberDenInhalt) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    redLine(g);
    DocumentCommand rect = DocumentCommand::select(SelectionOp::Polygon, kRecord + 1);
    rect.points = std::make_shared<const std::vector<float>>(
        std::vector<float>{g.sx(0), g.sy(0), g.sx(200), g.sy(0), g.sx(200), g.sy(512), g.sx(0), g.sy(512)});
    g.submit(rect);
    g.submit(begin(false));
    AdjustParams blur;
    blur.kind = AdjustKind::GaussianBlur;
    blur.v[0] = 20;
    DocumentCommand set = DocumentCommand::adjustCommand(DocumentCommand::Type::AdjustSet);
    set.adjust = std::make_shared<const AdjustParams>(blur);
    g.submit(set);
    EXPECT_GT(px(g, 100, 130)[3], 0) << "in der Auswahl über die Linie hinaus verwischt";
    EXPECT_EQ(px(g, 300, 130)[3], 0) << "außerhalb der Auswahl nicht";
    EXPECT_EQ(px(g, 300, 100)[3], 255);
}

namespace {

DocumentCommand liquify(int mode, float amount) {
    AdjustParams p;
    p.kind = AdjustKind::Liquify;
    p.v[0] = static_cast<float>(mode);
    p.v[1] = 1.0f;
    p.v[3] = amount;
    DocumentCommand c = DocumentCommand::adjustCommand(DocumentCommand::Type::AdjustSet);
    c.adjust = std::make_shared<const AdjustParams>(p);
    return c;
}

DocumentCommand paintAt(std::vector<float> points, float radius) {
    DocumentCommand c = DocumentCommand::adjustCommand(DocumentCommand::Type::AdjustPaint);
    c.points = std::make_shared<const std::vector<float>>(std::move(points));
    c.amount = radius;
    c.threshold = 1;
    return c;
}

}  // namespace

TEST(GpuAdjust, VerfluessigenSchiebtMengeSkaliertUndRekonstruierenStelltHer) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    redLine(g);  // y 80…120
    g.submit(begin(false));
    g.submit(liquify(0, 1.0f));
    g.submit(paintAt({200, 100, 200, 110, 200, 120, 200, 130, 200, 140}, 40));
    EXPECT_GT(px(g, 200, 135)[3], 0) << "Linie nach unten geschoben";
    g.submit(liquify(0, 0.0f));  // Menge 0: wie das Original
    EXPECT_EQ(px(g, 200, 135)[3], 0);
    g.submit(liquify(0, 1.0f));
    EXPECT_GT(px(g, 200, 135)[3], 0);
    g.submit(paintAt({}, 0));  // Strich zu Ende
    g.submit(liquify(7, 1.0f));
    for (int k = 0; k < 60; ++k) g.submit(paintAt({200, 120}, 60));
    EXPECT_EQ(px(g, 200, 135)[3], 0) << "rekonstruiert";
    DocumentCommand commit = DocumentCommand::adjustCommand(DocumentCommand::Type::AdjustCommit);
    commit.record = kRecord;
    g.submit(commit);
    EXPECT_EQ(px(g, 300, 100)[3], 255);
}

TEST(GpuAdjust, VerfluessigenWirbelUndAusdehnen) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    redLine(g);
    g.submit(begin(false));
    g.submit(liquify(4, 1.0f));  // Ausdehnen: Linie wird um den Punkt dicker
    for (int k = 0; k < 20; ++k) g.submit(paintAt({250, 100}, 60));
    EXPECT_GT(px(g, 250, 126)[3], 0);
    EXPECT_EQ(px(g, 450, 126)[3], 0) << "außerhalb des Radius unverändert";
}

TEST(GpuAdjust, KlonenMaltDieVersetzteQuelle) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    redLine(g);
    g.submit(begin(true));
    AdjustParams p;
    p.kind = AdjustKind::Clone;
    p.v[0] = 0;
    p.v[1] = -200;  // Ziel bei y 300 zeigt die Linie bei y 100
    DocumentCommand set = DocumentCommand::adjustCommand(DocumentCommand::Type::AdjustSet);
    set.adjust = std::make_shared<const AdjustParams>(p);
    g.submit(set);
    EXPECT_EQ(px(g, 100, 300)[3], 0) << "ohne Malen nichts";
    g.submit(paintAt({100, 300, 200, 300}, 30));
    EXPECT_NEAR(px(g, 150, 300)[0], 255, 2) << "geklont";
    EXPECT_EQ(px(g, 400, 300)[3], 0);
}
