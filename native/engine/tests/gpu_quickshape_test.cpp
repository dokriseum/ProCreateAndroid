// QuickShape (Spec 08 §2) im Renderer: Einrasten, Ziehen, perfekte Form und Bearbeiten nach dem Übernehmen.

#include <gtest/gtest.h>

#include <cmath>
#include <vector>

#include "gpu_fixture.h"

using atelier::BrushParams;
using atelier::DocumentCommand;
namespace InputFlags = atelier::InputFlags;
using atelier::InputPhase;
using atelier::InputSample;
using atelier::Renderer;
using atelier::ShapeType;
using atelier::testing::alphaAt;
using atelier::testing::anyInk;
using atelier::testing::gpuSample;
using atelier::testing::GpuRenderer;
using atelier::testing::kGpuSurface;

namespace {

constexpr float kPi = 3.14159265358979f;

BrushParams pen(float diameter) {
    BrushParams brush;
    brush.maxDiameter = diameter;
    brush.setMinDiameterRatio(1.0f);
    brush.spacing = 0.05f;
    brush.hardness = 1.0f;
    brush.color = {0.0f, 0.0f, 0.0f, 1.0f};
    return brush;
}

struct ShapeFixture : GpuRenderer {
    std::vector<Renderer::ShapeEvent> shapes;
    ShapeFixture() {
        renderer.setShapeSink([this](const Renderer::ShapeEvent& e) { shapes.push_back(e); });
        renderer.setBrush(pen(6.0f));
    }
    void send(InputPhase phase, float x, float y, int32_t flags = 0) {
        InputSample s = gpuSample(phase, sx(x), sy(y));
        s.flags = flags;
        renderer.applyInput(&s, 1, kGpuSurface);
        renderer.renderFrame(*device, kGpuSurface);
    }
    /// Strich durch die Punkte, ohne abzusetzen.
    void draw(const std::vector<std::pair<float, float>>& points) {
        send(InputPhase::Down, points.front().first, points.front().second);
        for (size_t i = 1; i < points.size(); ++i) send(InputPhase::Move, points[i].first, points[i].second);
    }
};

/// Leicht gebogene Linie y = 100 + 6·sin(πt) von x = 30 bis 226.
std::vector<std::pair<float, float>> bentLine() {
    std::vector<std::pair<float, float>> pts;
    for (int i = 0; i <= 40; ++i) {
        const float t = static_cast<float>(i) / 40.0f;
        pts.push_back({30.0f + 196.0f * t, 100.0f + 6.0f * std::sin(kPi * t)});
    }
    return pts;
}

}  // namespace

TEST(GpuQuickShape, HaltenMachtAusDemStrichEineGeradeLinie) {
    ShapeFixture g;
    ASSERT_TRUE(g.device);
    g.draw(bentLine());
    g.send(InputPhase::Shape, 226, 100);
    EXPECT_TRUE(g.renderer.shapeActive());
    g.send(InputPhase::Up, 226, 100);
    const std::vector<uint8_t> tile = g.tile(0);
    EXPECT_EQ(alphaAt(tile, 128, 100), 255) << "auf der Geraden";
    EXPECT_EQ(alphaAt(tile, 128, 106), 0) << "der Bogen des Originalstrichs ist weg";
    ASSERT_EQ(g.strokes.size(), 1u) << "ein Rückgängig-Schritt";
    ASSERT_EQ(g.shapes.size(), 1u);
    EXPECT_EQ(g.shapes[0].type, ShapeType::Line);
    EXPECT_EQ(g.shapes[0].record, g.strokes[0]);
    ASSERT_EQ(g.shapes[0].handles.size(), 2u);
    EXPECT_EQ(g.renderer.editableShape(), g.strokes[0]);
}

TEST(GpuQuickShape, ZiehenNachDemEinrastenDrehtUndSkaliert) {
    ShapeFixture g;
    ASSERT_TRUE(g.device);
    g.draw(bentLine());
    g.send(InputPhase::Shape, 226, 100);
    // Das Ende folgt dem Finger, der Anfang (30, 100) bleibt.
    g.send(InputPhase::Move, 130, 200);
    g.send(InputPhase::Up, 130, 200);
    const std::vector<uint8_t> tile = g.tile(0);
    EXPECT_EQ(alphaAt(tile, 80, 150), 255);
    EXPECT_EQ(alphaAt(tile, 180, 100), 0);
    EXPECT_EQ(g.strokes.size(), 1u);
}

TEST(GpuQuickShape, ZweiterFingerMachtAusDerEllipseEinenKreis) {
    ShapeFixture g;
    ASSERT_TRUE(g.device);
    std::vector<std::pair<float, float>> pts;
    for (int i = 0; i <= 72; ++i) {
        const float t = 2.0f * kPi * static_cast<float>(i) / 72.0f;
        pts.push_back({128.0f + 90.0f * std::cos(t), 128.0f + 60.0f * std::sin(t)});
    }
    g.draw(pts);
    g.send(InputPhase::Shape, pts.back().first, pts.back().second);
    ASSERT_TRUE(g.renderer.shapeActive());
    g.send(InputPhase::Shape, pts.back().first, pts.back().second, InputFlags::ShapePerfect);
    g.send(InputPhase::Up, pts.back().first, pts.back().second);
    const std::vector<uint8_t> tile = g.tile(0);
    EXPECT_EQ(alphaAt(tile, 128 + 75, 128), 255) << "Radius (90 + 60) / 2";
    EXPECT_EQ(alphaAt(tile, 128, 128 - 75), 255);
    EXPECT_EQ(alphaAt(tile, 128 + 90, 128), 0) << "nicht mehr die Ellipse";
    ASSERT_EQ(g.shapes.size(), 1u);
    EXPECT_EQ(g.shapes[0].type, ShapeType::Circle);
    EXPECT_TRUE(g.shapes[0].canPerfect) << "zurück zur Ellipse";
}

TEST(GpuQuickShape, BearbeitenErsetztDenStrichImSelbenRueckgaengigSchritt) {
    ShapeFixture g;
    ASSERT_TRUE(g.device);
    g.draw(bentLine());
    g.send(InputPhase::Shape, 226, 100);
    g.send(InputPhase::Up, 226, 100);
    ASSERT_EQ(g.strokes.size(), 1u);
    const uint64_t record = g.strokes[0];

    // Endpunkt nach (226, 200) ziehen.
    g.submit(DocumentCommand::shapeEdit(record, 0, 1, 226.0f, 200.0f, 0.0f));
    g.renderer.renderFrame(*g.device, kGpuSurface);
    std::vector<uint8_t> tile = g.tile(0);
    EXPECT_EQ(alphaAt(tile, 128, 150), 255) << "neue Linie";
    EXPECT_EQ(alphaAt(tile, 200, 100), 0) << "alte Linie entfernt";
    EXPECT_EQ(g.strokes.size(), 1u) << "kein neuer Schritt";
    ASSERT_EQ(g.shapes.size(), 2u);
    EXPECT_NEAR(g.shapes[1].handles[1].y, 200.0f, 0.01f);

    // Skalieren um die Mitte (128, 150): halb so lang.
    g.submit(DocumentCommand::shapeEdit(record, 1, 0, 0.0f, 0.0f, 0.5f));
    g.renderer.renderFrame(*g.device, kGpuSurface);
    tile = g.tile(0);
    EXPECT_EQ(alphaAt(tile, 128, 150), 255);
    EXPECT_EQ(alphaAt(tile, 40, 105), 0);

    // Rückgängig nimmt die bearbeitete Form ganz weg; danach ist sie nicht mehr bearbeitbar.
    g.submit(DocumentCommand::swap(record));
    g.renderer.renderFrame(*g.device, kGpuSurface);
    EXPECT_FALSE(anyInk(g.tile(0)));
    EXPECT_EQ(g.renderer.editableShape(), 0u);
    g.submit(DocumentCommand::shapeEdit(record, 0, 1, 100.0f, 100.0f, 0.0f));
    g.renderer.renderFrame(*g.device, kGpuSurface);
    EXPECT_FALSE(anyInk(g.tile(0)));
}

TEST(GpuQuickShape, OhneErkannteFormLaeuftDerStrichNormalWeiter) {
    ShapeFixture g;
    ASSERT_TRUE(g.device);
    std::vector<std::pair<float, float>> pts;
    for (int i = 0; i < 24; ++i) pts.push_back({20.0f + i * 9.0f, 60.0f + (i % 2) * 70.0f + (i % 3) * 30.0f});
    g.draw(pts);
    g.send(InputPhase::Shape, pts.back().first, pts.back().second);
    EXPECT_FALSE(g.renderer.shapeActive());
    g.send(InputPhase::Up, pts.back().first, pts.back().second);
    EXPECT_EQ(g.strokes.size(), 1u);
    EXPECT_TRUE(g.shapes.empty());
}

// --- Nachträglich: der letzte Strich wird zur Form ----------------------------------

TEST(GpuQuickShape, LetzterStrichWirdNachtraeglichZurFormImSelbenSchritt) {
    ShapeFixture g;
    ASSERT_TRUE(g.device);
    g.draw(bentLine());
    g.send(InputPhase::Up, 226, 100);
    ASSERT_EQ(g.strokes.size(), 1u);
    EXPECT_TRUE(g.shapes.empty());
    EXPECT_EQ(g.renderer.editableShape(), 0u) << "noch ein freier Strich";
    EXPECT_EQ(alphaAt(g.tile(0), 128, 106), 255);

    g.submit(DocumentCommand::shapeEdit(0, 3, 0, 0.0f, 0.0f, 0.0f));
    g.renderer.renderFrame(*g.device, kGpuSurface);
    std::vector<uint8_t> tile = g.tile(0);
    EXPECT_EQ(alphaAt(tile, 128, 100), 255) << "auf der Geraden";
    EXPECT_EQ(alphaAt(tile, 128, 106), 0) << "der freie Strich ist weg";
    EXPECT_EQ(g.strokes.size(), 1u) << "kein neuer Schritt";
    ASSERT_EQ(g.shapes.size(), 1u);
    EXPECT_EQ(g.shapes[0].type, ShapeType::Line);
    EXPECT_EQ(g.shapes[0].record, g.strokes[0]);

    // Danach bearbeitbar wie eine eingerastete Form; erneutes Umwandeln bietet sie nur wieder an.
    g.submit(DocumentCommand::shapeEdit(g.strokes[0], 0, 1, 226.0f, 200.0f, 0.0f));
    g.renderer.renderFrame(*g.device, kGpuSurface);
    EXPECT_EQ(alphaAt(g.tile(0), 128, 150), 255);
    g.submit(DocumentCommand::shapeEdit(0, 3, 0, 0.0f, 0.0f, 0.0f));
    g.renderer.renderFrame(*g.device, kGpuSurface);
    ASSERT_EQ(g.shapes.size(), 3u);
    EXPECT_NEAR(g.shapes[2].handles[1].y, 200.0f, 0.01f);

    // Rückgängig nimmt alles weg, Wiederholen bringt die Form zurück; umwandeln geht dann nicht mehr.
    g.submit(DocumentCommand::swap(g.strokes[0]));
    g.renderer.renderFrame(*g.device, kGpuSurface);
    EXPECT_FALSE(anyInk(g.tile(0)));
    g.submit(DocumentCommand::swap(g.strokes[0]));
    g.renderer.renderFrame(*g.device, kGpuSurface);
    EXPECT_EQ(alphaAt(g.tile(0), 128, 150), 255);
    g.submit(DocumentCommand::shapeEdit(0, 3, 0, 0.0f, 0.0f, 0.0f));
    ASSERT_EQ(g.shapes.size(), 4u);
    EXPECT_EQ(g.shapes[3].type, ShapeType::None);
}

TEST(GpuQuickShape, NachtraeglichDirektNachDemAbsetzenVorDemNaechstenBild) {
    ShapeFixture g;
    ASSERT_TRUE(g.device);
    g.draw(bentLine());
    const InputSample up = gpuSample(InputPhase::Up, g.sx(226), g.sy(100));
    g.renderer.applyInput(&up, 1, kGpuSurface);
    g.submit(DocumentCommand::shapeEdit(0, 3, 0, 0.0f, 0.0f, 0.0f));
    g.renderer.renderFrame(*g.device, kGpuSurface);
    EXPECT_EQ(g.strokes.size(), 1u);
    ASSERT_EQ(g.shapes.size(), 1u);
    EXPECT_EQ(g.shapes[0].type, ShapeType::Line);
    EXPECT_EQ(alphaAt(g.tile(0), 128, 106), 0);
}

TEST(GpuQuickShape, ZweiStricheInEinemBildNurDerLetzteWirdUmgewandelt) {
    ShapeFixture g;
    ASSERT_TRUE(g.device);
    std::vector<InputSample> samples;
    const auto add = [&](float dy) {
        const auto pts = bentLine();
        for (size_t i = 0; i < pts.size(); ++i) {
            samples.push_back(gpuSample(i == 0 ? InputPhase::Down : InputPhase::Move, g.sx(pts[i].first), g.sy(pts[i].second + dy)));
        }
        samples.push_back(gpuSample(InputPhase::Up, g.sx(pts.back().first), g.sy(pts.back().second + dy)));
    };
    add(0.0f);
    add(80.0f);
    g.renderer.applyInput(samples.data(), samples.size(), kGpuSurface);
    g.renderer.renderFrame(*g.device, kGpuSurface);
    ASSERT_EQ(g.strokes.size(), 2u);
    g.submit(DocumentCommand::shapeEdit(0, 3, 0, 0.0f, 0.0f, 0.0f));
    g.renderer.renderFrame(*g.device, kGpuSurface);
    ASSERT_EQ(g.shapes.size(), 1u);
    EXPECT_EQ(g.shapes[0].record, g.strokes[1]);
    const std::vector<uint8_t> tile = g.tile(0);
    EXPECT_EQ(alphaAt(tile, 128, 106), 255) << "erster Strich unverändert";
    EXPECT_EQ(alphaAt(tile, 128, 180), 255);
    EXPECT_EQ(alphaAt(tile, 128, 186), 0) << "zweiter Strich ist gerade";
}

TEST(GpuQuickShape, NachtraeglichOhneStrichOderOhneFormMeldetNichts) {
    ShapeFixture g;
    ASSERT_TRUE(g.device);
    g.submit(DocumentCommand::shapeEdit(0, 3, 0, 0.0f, 0.0f, 0.0f));
    ASSERT_EQ(g.shapes.size(), 1u);
    EXPECT_EQ(g.shapes[0].type, ShapeType::None);

    g.tap(100, 100);
    const std::vector<uint8_t> before = g.tile(0);
    g.submit(DocumentCommand::shapeEdit(0, 3, 0, 0.0f, 0.0f, 0.0f));
    g.renderer.renderFrame(*g.device, kGpuSurface);
    ASSERT_EQ(g.shapes.size(), 2u);
    EXPECT_EQ(g.shapes[1].type, ShapeType::None);
    EXPECT_EQ(g.tile(0), before);
}
