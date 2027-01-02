// Anpassungs-Sitzung (Spec 07) im Renderer mit echtem Gerät: Vorschau vom Original, Stift-Modus, Auswahl, Anwenden.

#include <gtest/gtest.h>

#include <array>
#include <cstring>
#include <memory>
#include <set>
#include <utility>
#include <vector>

#include "atelier/half.h"
#include "atelier/tile_codec.h"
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

// --- M4-FX-01 ---

namespace {

DocumentCommand adjust(AdjustKind kind, const std::vector<float>& values) {
    AdjustParams p;
    p.kind = kind;
    std::copy(values.begin(), values.end(), p.v);
    DocumentCommand c = DocumentCommand::adjustCommand(DocumentCommand::Type::AdjustSet);
    c.adjust = std::make_shared<const AdjustParams>(p);
    return c;
}

/// Ebenen-Tile 0 in voller Tiefe (Halbfloat-Bytes).
std::vector<uint8_t> deepTile(GpuRenderer& g) {
    const auto saved = g.renderer.exportTiles(g.device.get(), {1});
    std::vector<uint8_t> out;
    for (const atelier::TileData& t : saved) {
        if (t.tile == 0) EXPECT_TRUE(atelier::decodeTileHalf(t.data, 256, 256, out));
    }
    return out;
}

}  // namespace

TEST(GpuAdjust, NeueFilterWirkenAufDieEbeneUndAufgemalt) {
    const std::vector<std::pair<AdjustKind, std::vector<float>>> filters = {
        {AdjustKind::Posterize, {2}},
        {AdjustKind::BlackWhite, {1, 0.3f, 0.89f, 0.59f, 0.7f, 0.11f, 0.41f}},
        {AdjustKind::Temperature, {-1, 0}},
        {AdjustKind::Vibrance, {-1, 0}},
        {AdjustKind::Outline, {10, 0, 0, 1, 2}},
        {AdjustKind::LineArt, {0.9f, 0}},
        {AdjustKind::Pixelate, {64}},
    };
    for (const bool deep : {false, true}) {
        for (const auto& [kind, values] : filters) {
            SCOPED_TRACE(testing::Message() << "Filter " << static_cast<int>(kind) << (deep ? ", 16 Bit" : ", 8 Bit"));
            GpuRenderer g(deep);
            ASSERT_TRUE(g.device);
            if (deep && !g.renderer.deepColor()) GTEST_SKIP() << "Gerät ohne Halbfloat-Zeichenziele";
            BrushParams b;
            b.maxDiameter = 40.0f;
            b.setMinDiameterRatio(1.0f);
            b.hardness = 1.0f;
            b.color = {0.8f, 0.5f, 0.3f, 1};
            g.renderer.setBrush(b);
            g.stroke(40, 100, 460, 100);
            const auto before = px(g, 100, 84), far = px(g, 400, 84);
            g.submit(begin(false));
            g.submit(adjust(kind, values));
            EXPECT_NE(px(g, 100, 84), before);
            EXPECT_NE(px(g, 400, 84), far);
            g.submit(DocumentCommand::adjustCommand(DocumentCommand::Type::AdjustCancel));
            EXPECT_EQ(px(g, 100, 84), before);
            g.submit(begin(true));
            g.submit(adjust(kind, values));
            EXPECT_EQ(px(g, 100, 84), before) << "ohne Malen nichts";
            g.submit(paintAt({80, 84, 120, 84}, 30));
            EXPECT_NE(px(g, 100, 84), before);
            EXPECT_EQ(px(g, 400, 84), far) << "daneben unverändert";
        }
    }
}

TEST(GpuAdjust, SechzehnBitBleibenBeimAnpassenRueckgaengigUndVerwerfenErhalten) {
    GpuRenderer g(true);
    ASSERT_TRUE(g.device);
    if (!g.renderer.deepColor()) GTEST_SKIP() << "Gerät ohne Halbfloat-Zeichenziele";
    // Verlauf über wenige 8-Bit-Stufen: nach 8-Bit-Rechnung blieben höchstens sechs verschiedene Werte.
    std::vector<uint16_t> pixels(256u * 256u * 4u);
    for (size_t i = 0; i < pixels.size(); ++i) {
        pixels[i] = atelier::floatToHalf(i % 4 == 3 ? 1.0f : 0.5f + static_cast<float>(i / 4 % 256) / 256.0f * 0.02f);
    }
    std::vector<uint8_t> tile(pixels.size() * 2);
    std::memcpy(tile.data(), pixels.data(), tile.size());
    g.submit(DocumentCommand::importTiles(
        {atelier::TileData{1, 0, atelier::encodeTile(tile.data(), 256, 256, atelier::TileFormat::Rgba16F)}}));
    const auto distinct = [](const std::vector<uint8_t>& t) {
        std::set<uint16_t> values;
        for (size_t x = 0; x < 256; ++x) {
            uint16_t v = 0;
            std::memcpy(&v, t.data() + x * 8, 2);
            values.insert(v);
        }
        return values.size();
    };
    g.submit(begin(false));
    g.submit(adjust(AdjustKind::Temperature, {0.3f, 0}));
    EXPECT_GT(distinct(deepTile(g)), 15u) << "Zwischenstufen bleiben";
    g.submit(DocumentCommand::adjustCommand(DocumentCommand::Type::AdjustCancel));
    EXPECT_EQ(deepTile(g), tile) << "Verwerfen stellt bitgleich her";

    g.submit(begin(false));
    g.submit(adjust(AdjustKind::Temperature, {0.3f, 0}));
    DocumentCommand commit = DocumentCommand::adjustCommand(DocumentCommand::Type::AdjustCommit);
    commit.record = kRecord;
    g.submit(commit);
    const auto after = deepTile(g);
    EXPECT_NE(after, tile);
    g.submit(DocumentCommand::swap(kRecord));
    EXPECT_EQ(deepTile(g), tile) << "Rückgängig bitgleich";
    g.submit(DocumentCommand::swap(kRecord));
    EXPECT_EQ(deepTile(g), after) << "Wiederholen bitgleich";
}
