// Radieren und Wischen (Spec 03 §5–6) mit echtem GLES-Kontext.

#include <gtest/gtest.h>

#include <memory>
#include <vector>

#include "gpu_fixture.h"

using atelier::BrushParams;
using atelier::BrushTool;
using atelier::InputPhase;
using atelier::InputSample;
using atelier::RenderMode;
using atelier::ToolType;
using atelier::testing::alphaAt;
using atelier::testing::gpuSample;
using atelier::testing::GpuRenderer;
using atelier::testing::kGpuSurface;

namespace {

BrushParams solid(atelier::rhi::Color color, float diameter) {
    BrushParams brush;
    brush.maxDiameter = diameter;
    brush.setMinDiameterRatio(1.0f);
    brush.spacing = 0.05f;
    brush.hardness = 1.0f;
    brush.color = color;
    return brush;
}

BrushParams tool(BrushTool tool, float diameter, float opacity, RenderMode mode = RenderMode::UniformGlaze) {
    BrushParams brush = solid({0.0f, 1.0f, 0.0f, 0.3f}, diameter);  // Farbe und ihr Alpha zählen nicht
    brush.tool = tool;
    brush.opacity = opacity;
    brush.renderMode = mode;
    return brush;
}

/// Deckender Streifen y 60..140 von x 20 bis 236 im ersten Tile.
void paintBand(GpuRenderer& g, atelier::rhi::Color color) {
    g.renderer.setBrush(solid(color, 80.0f));
    g.stroke(60, 100, 196, 100);
}

const uint8_t* pixel(const std::vector<uint8_t>& rgba, int x, int y, int width = 256) {
    return &rgba[(static_cast<size_t>(y) * static_cast<size_t>(width) + static_cast<size_t>(x)) * 4];
}

void move(GpuRenderer& g, InputPhase phase, float x, float y, ToolType type = ToolType::Stylus) {
    InputSample s = gpuSample(phase, g.sx(x), g.sy(y));
    s.tool = type;
    g.renderer.applyInput(&s, 1, kGpuSurface);
    g.renderer.renderFrame(*g.device, kGpuSurface);
}

}  // namespace

TEST(GpuErase, LasurRadiertBeimAbsetzenUndZeigtEsSchonWaehrendDesStrichs) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    paintBand(g, {0.0f, 0.0f, 0.0f, 1.0f});
    const std::vector<uint8_t> painted = g.tile(0);
    ASSERT_EQ(alphaAt(painted, 128, 100), 255);

    g.renderer.setBrush(tool(BrushTool::Erase, 20.0f, 1.0f));
    move(g, InputPhase::Down, 80, 100);
    move(g, InputPhase::Move, 130, 100);
    move(g, InputPhase::Move, 180, 100);  // die Kurve hängt ein Sample nach
    // Noch nicht abgesetzt: die Ebene ist unverändert, das Bild zeigt aber schon den weißen Hintergrund.
    EXPECT_EQ(g.tile(0), painted);
    const std::vector<uint8_t> canvas = g.renderer.readCanvas(*g.device);
    EXPECT_GT(pixel(canvas, 128, 100, 512)[0], 250);
    EXPECT_LT(pixel(canvas, 128, 70, 512)[0], 5) << "neben dem Radierer bleibt der Strich";

    move(g, InputPhase::Up, 180, 100);
    const std::vector<uint8_t> erased = g.tile(0);
    EXPECT_EQ(alphaAt(erased, 128, 100), 0);
    EXPECT_EQ(alphaAt(erased, 128, 75), 255);
    ASSERT_EQ(g.strokes.size(), 2u);

    g.submit(atelier::DocumentCommand::swap(g.strokes.back()));
    EXPECT_EQ(g.tile(0), painted) << "Rückgängig stellt bitgleich her";
}

TEST(GpuErase, DeckkraftBestimmtWievielEntferntWird) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    paintBand(g, {0.8f, 0.2f, 0.1f, 1.0f});
    g.renderer.setBrush(tool(BrushTool::Erase, 20.0f, 0.5f));
    g.stroke(80, 100, 180, 100);
    const std::vector<uint8_t> glaze = g.tile(0);
    EXPECT_NEAR(alphaAt(glaze, 128, 100), 128, 2) << "Lasur: Strich-Deckkraft begrenzt, Dabs bauen nicht auf";
    // Farbe bleibt, nur die Deckung sinkt (premultiplied: Rot halbiert sich mit).
    EXPECT_NEAR(pixel(glaze, 128, 100)[0], 102, 3);

    g.renderer.setBrush(tool(BrushTool::Erase, 20.0f, 0.5f, RenderMode::UniformBlending));
    g.stroke(80, 75, 180, 75);
    EXPECT_LT(alphaAt(g.tile(0), 128, 75), 10) << "Mischung: Dabs radieren nacheinander weiter";
}

TEST(GpuErase, LeereEbeneBleibtLeerUndOhneSchritt) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    g.renderer.setBrush(tool(BrushTool::Erase, 30.0f, 1.0f));
    g.stroke(40, 40, 400, 400);
    EXPECT_TRUE(g.tile(0).empty());
    EXPECT_TRUE(g.tile(3).empty());
    EXPECT_TRUE(g.strokes.empty());
}

TEST(GpuErase, StiftRueckseiteRadiertMitDemAktuellenPinsel) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    paintBand(g, {0.0f, 0.0f, 0.0f, 1.0f});
    g.renderer.setBrush(solid({1.0f, 0.0f, 0.0f, 1.0f}, 20.0f));  // Malpinsel
    move(g, InputPhase::Down, 80, 100, ToolType::Eraser);
    move(g, InputPhase::Move, 180, 100, ToolType::Eraser);
    move(g, InputPhase::Up, 180, 100, ToolType::Eraser);
    EXPECT_EQ(alphaAt(g.tile(0), 128, 100), 0);
    // Der nächste Stiftstrich malt wieder.
    g.stroke(80, 180, 180, 180);
    EXPECT_EQ(alphaAt(g.tile(0), 128, 180), 255);
    EXPECT_GT(pixel(g.tile(0), 128, 180)[0], 250);
}

TEST(GpuSmudge, ZiehtFarbeInStrichrichtungMit) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    g.renderer.setBrush(solid({0.9f, 0.1f, 0.1f, 1.0f}, 80.0f));
    g.stroke(60, 100, 100, 100);  // Rot bis x ≈ 140
    const std::vector<uint8_t> before = g.tile(0);
    ASSERT_EQ(alphaAt(before, 190, 100), 0);

    g.renderer.setBrush(tool(BrushTool::Smudge, 40.0f, 1.0f));
    g.stroke(120, 100, 230, 100);
    ASSERT_EQ(g.strokes.size(), 2u);
    const std::vector<uint8_t> after = g.tile(0);
    const uint8_t* dragged = pixel(after, 190, 100);
    EXPECT_GT(dragged[3], 40) << "Rot wurde nach rechts gezogen";
    EXPECT_GT(dragged[0], dragged[1] * 3) << "und bleibt rot";
    EXPECT_EQ(alphaAt(after, 190, 40), 0) << "außerhalb des Wischstrichs unverändert";
    EXPECT_EQ(alphaAt(after, 80, 100), 255) << "vor dem Strichanfang unverändert";

    g.submit(atelier::DocumentCommand::swap(g.strokes.back()));
    EXPECT_EQ(g.tile(0), before);
}

TEST(GpuSmudge, OhneStaerkeBleibtDieEbeneBitgleich) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    paintBand(g, {0.2f, 0.4f, 0.8f, 1.0f});
    const std::vector<uint8_t> before = g.tile(0);
    g.renderer.setBrush(tool(BrushTool::Smudge, 30.0f, 0.0f));
    g.stroke(40, 80, 200, 120);
    EXPECT_EQ(g.tile(0), before);
}

TEST(GpuSmudge, VerwerfenStelltWiederHer) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    paintBand(g, {0.2f, 0.6f, 0.2f, 1.0f});
    const std::vector<uint8_t> before = g.tile(0);
    g.renderer.setBrush(tool(BrushTool::Smudge, 40.0f, 1.0f));
    move(g, InputPhase::Down, 60, 60);
    move(g, InputPhase::Move, 130, 100);
    move(g, InputPhase::Move, 200, 150);
    EXPECT_NE(g.tile(0), before) << "Wischen wirkt direkt auf die Ebene";
    move(g, InputPhase::Cancel, 200, 150);
    EXPECT_EQ(g.tile(0), before);
    EXPECT_EQ(g.strokes.size(), 1u);
}

TEST(GpuSmudge, GrosserPinselUeberTileGrenzenNimmtAlleNachbarnMit) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    // Senkrechter blauer Balken genau auf der Tile-Grenze x = 256.
    g.renderer.setBrush(solid({0.1f, 0.2f, 0.9f, 1.0f}, 40.0f));
    g.stroke(256, 40, 256, 470);
    g.renderer.setBrush(tool(BrushTool::Smudge, 300.0f, 0.5f));
    EXPECT_EQ(g.renderer.smudgeTextureSize(), 0) << "Wisch-Textur entsteht erst bei Bedarf";
    g.stroke(200, 256, 420, 256);
    EXPECT_GE(g.renderer.smudgeTextureSize(), 302);
    // Rechts neben dem Balken (Tile 3) zieht sich jetzt eine blaue Spur, aus Tile 2 und 3 mitgenommen.
    const std::vector<uint8_t> right = g.renderer.readLayerTile(*g.device, 1, 3);
    ASSERT_FALSE(right.empty());
    int strongest = 0;
    for (int x = 300 - 256; x < 256; ++x) {
        const uint8_t* p = pixel(right, x, 10);
        if (p[3] > strongest && p[2] > p[0]) strongest = p[3];
    }
    EXPECT_GT(strongest, 30);
}

TEST(GpuWetMix, ZugMischtVorhandeneFarbeIn) {
    GpuRenderer g;
    if (!g.device) GTEST_SKIP() << "Kein GPU-Gerät";
    paintBand(g, {0.9f, 0.1f, 0.1f, 1.0f});
    BrushParams wet = solid({0.1f, 0.1f, 0.9f, 1.0f}, 40.0f);
    wet.wetMix.pull = 0.5f;
    g.renderer.setBrush(wet);
    g.stroke(40, 100, 220, 100);
    const std::vector<uint8_t> after = g.tile(0);
    const uint8_t* p = pixel(after, 160, 100);
    EXPECT_GT(p[0], 70) << "Rot wird mitgenommen: " << int(p[0]) << "," << int(p[1]) << "," << int(p[2]) << "," << int(p[3]);
    EXPECT_GT(p[2], 70) << "Blau kommt dazu";
    EXPECT_EQ(p[3], 255);
    EXPECT_EQ(g.strokes.size(), 2u) << "eigener Rückgängig-Schritt";

    // Auf leerer Ebene behält die nasse Farbe ihre Deckung und ihren Ton.
    GpuRenderer h;
    h.renderer.setBrush(wet);
    h.stroke(40, 100, 220, 100);
    const std::vector<uint8_t> empty = h.tile(0);
    const uint8_t* q = pixel(empty, 160, 100);
    EXPECT_EQ(q[3], 255);
    EXPECT_LT(q[0], 40);
    EXPECT_GT(q[2], 200);
}

TEST(GpuColorDynamics, DabsMalenInIhrerEigenenFarbe) {
    GpuRenderer g;
    if (!g.device) GTEST_SKIP() << "Kein GPU-Gerät";
    for (RenderMode mode : {RenderMode::UniformGlaze, RenderMode::UniformBlending}) {
        BrushParams brush = solid({1.0f, 0.0f, 0.0f, 1.0f}, 40.0f);
        brush.renderMode = mode;
        brush.secondaryColor = {0.0f, 0.8f, 0.0f, 1.0f};
        brush.colorDynamics.stamp.secondary = 1.0f;
        g.renderer.setBrush(brush);
        g.stroke(40, 100, 220, 100);
        const std::vector<uint8_t> t = g.tile(0);
        ASSERT_FALSE(t.empty());
        const uint8_t* p = pixel(t, 128, 100);
        EXPECT_LT(p[0], 10) << "Modus " << static_cast<int>(mode) << ": " << int(p[0]) << "," << int(p[1]) << "," << int(p[2]) << "," << int(p[3]);
        EXPECT_GT(p[1], 190);
    }
}

TEST(GpuDualBrush, ZweiterTeilLiegtPerFuellmethodeAufDemErsten) {
    GpuRenderer g;
    if (!g.device) GTEST_SKIP() << "Kein GPU-Gerät";
    BrushParams brush = solid({0.9f, 0.2f, 0.1f, 1.0f}, 40.0f);
    auto part = std::make_shared<BrushParams>(solid({0.0f, 0.0f, 1.0f, 1.0f}, 10.0f));  // Farbe und Größe zählen nicht
    part->renderMode = RenderMode::UniformBlending;  // Teil malt trotzdem in seinen Puffer
    brush.secondary = part;
    brush.combineMode = atelier::BlendMode::Difference;
    g.renderer.setBrush(brush);
    g.stroke(40, 100, 220, 100);
    const std::vector<uint8_t> t = g.tile(0);
    ASSERT_FALSE(t.empty());
    const uint8_t* p = pixel(t, 128, 100);
    EXPECT_EQ(p[3], 255);
    EXPECT_LT(p[0], 10) << "gleiche Farbe per Differenz: schwarz, " << int(p[0]) << "," << int(p[1]) << "," << int(p[2]);
    EXPECT_EQ(g.strokes.size(), 1u) << "ein Rückgängig-Schritt";

    brush.combineMode = atelier::BlendMode::Normal;
    g.renderer.setBrush(brush);
    g.stroke(40, 180, 220, 180);
    const std::vector<uint8_t> u = g.tile(0);
    const uint8_t* q = pixel(u, 128, 180);
    EXPECT_GT(q[0], 210);
    EXPECT_EQ(q[3], 255);
}

TEST(GpuErase, GestenFlagMachtDenStrichZumRadierenUndWischen) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    paintBand(g, {0.0f, 0.0f, 0.0f, 1.0f});
    g.renderer.setBrush(solid({1.0f, 0.0f, 0.0f, 1.0f}, 20.0f));  // Malpinsel
    // Gestensteuerung (Spec 02 §3.1): nur das Down-Sample trägt das Flag, es gilt für den ganzen Strich.
    InputSample down = gpuSample(InputPhase::Down, g.sx(80), g.sy(100));
    down.tool = ToolType::Finger;
    down.flags = atelier::InputFlags::ToolErase;
    g.renderer.applyInput(&down, 1, kGpuSurface);
    move(g, InputPhase::Move, 180, 100, ToolType::Finger);
    move(g, InputPhase::Up, 180, 100, ToolType::Finger);
    EXPECT_EQ(alphaAt(g.tile(0), 128, 100), 0) << "radiert statt rot gemalt";
    // Wischen: verschiebt nur vorhandene Farbe, fügt kein Rot hinzu.
    InputSample smudge = gpuSample(InputPhase::Down, g.sx(40), g.sy(80));
    smudge.tool = ToolType::Finger;
    smudge.flags = atelier::InputFlags::ToolSmudge;
    g.renderer.applyInput(&smudge, 1, kGpuSurface);
    move(g, InputPhase::Move, 60, 80, ToolType::Finger);
    move(g, InputPhase::Up, 60, 80, ToolType::Finger);
    EXPECT_LT(pixel(g.tile(0), 50, 80)[0], 5) << "keine Pinselfarbe";
    // Ohne Flag malt der nächste Strich wieder.
    g.stroke(80, 180, 180, 180);
    EXPECT_GT(pixel(g.tile(0), 128, 180)[0], 250);
}
