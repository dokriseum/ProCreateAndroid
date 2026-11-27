// Zeichenhilfen (Spec 08 §1) im Renderer: Symmetrie malt gespiegelt, Raster richtet den Strich aus.

#include <gtest/gtest.h>

#include <vector>

#include "gpu_fixture.h"

using atelier::BrushParams;
using atelier::GuideParams;
using atelier::GuideType;
using atelier::InputPhase;
using atelier::InputSample;
using atelier::SymmetryMode;
using atelier::testing::alphaAt;
using atelier::testing::gpuSample;
using atelier::testing::GpuRenderer;
using atelier::testing::kGpuSurface;

namespace {

BrushParams pen(float diameter) {
    BrushParams brush;
    brush.maxDiameter = diameter;
    brush.setMinDiameterRatio(1.0f);
    brush.spacing = 0.05f;
    brush.hardness = 1.0f;
    brush.color = {0.0f, 0.0f, 0.0f, 1.0f};
    return brush;
}

void send(GpuRenderer& g, InputPhase phase, float x, float y) {
    InputSample s = gpuSample(phase, g.sx(x), g.sy(y));
    g.renderer.applyInput(&s, 1, kGpuSurface);
    g.renderer.renderFrame(*g.device, kGpuSurface);
}

}  // namespace

TEST(GpuGuides, VertikaleSymmetrieMaltDenStrichGespiegelt) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    g.renderer.setBrush(pen(8.0f));
    GuideParams guide;
    guide.type = GuideType::Symmetry;
    guide.assist = true;
    guide.originX = 128;
    guide.originY = 128;
    g.renderer.setGuide(guide);
    send(g, InputPhase::Down, 150, 60);
    send(g, InputPhase::Move, 200, 60);
    send(g, InputPhase::Up, 200, 60);
    const std::vector<uint8_t> tile = g.tile(0);
    EXPECT_EQ(alphaAt(tile, 175, 60), 255);
    EXPECT_EQ(alphaAt(tile, 128 - 47, 60), 255) << "Spiegelbild links der Achse";
    EXPECT_EQ(alphaAt(tile, 128, 60), 0);
    EXPECT_EQ(g.strokes.size(), 1u) << "ein Strich, ein Schritt";
}

TEST(GpuGuides, QuadrantMaltVierfach) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    g.renderer.setBrush(pen(8.0f));
    GuideParams guide;
    guide.type = GuideType::Symmetry;
    guide.symmetry = SymmetryMode::Quadrant;
    guide.assist = true;
    guide.originX = 128;
    guide.originY = 128;
    g.renderer.setGuide(guide);
    send(g, InputPhase::Down, 160, 90);
    send(g, InputPhase::Move, 180, 90);
    send(g, InputPhase::Up, 180, 90);
    const std::vector<uint8_t> tile = g.tile(0);
    EXPECT_EQ(alphaAt(tile, 170, 90), 255);
    EXPECT_EQ(alphaAt(tile, 86, 90), 255);
    EXPECT_EQ(alphaAt(tile, 170, 166), 255);
    EXPECT_EQ(alphaAt(tile, 86, 166), 255);
}

TEST(GpuGuides, OhneAssistenzBleibtDerStrichEinfach) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    g.renderer.setBrush(pen(8.0f));
    GuideParams guide;
    guide.type = GuideType::Symmetry;
    guide.originX = 128;
    g.renderer.setGuide(guide);  // assist = false: nur Linien
    send(g, InputPhase::Down, 150, 60);
    send(g, InputPhase::Move, 200, 60);
    send(g, InputPhase::Up, 200, 60);
    EXPECT_EQ(alphaAt(g.tile(0), 81, 60), 0);
}

TEST(GpuGuides, RasterRichtetDenStrichWaagerechtAus) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    g.renderer.setBrush(pen(6.0f));
    GuideParams guide;
    guide.type = GuideType::Grid;
    guide.assist = true;
    g.renderer.setGuide(guide);
    send(g, InputPhase::Down, 40, 100);
    send(g, InputPhase::Move, 80, 106);
    send(g, InputPhase::Move, 140, 112);
    send(g, InputPhase::Move, 200, 118);
    send(g, InputPhase::Up, 200, 118);
    const std::vector<uint8_t> tile = g.tile(0);
    EXPECT_EQ(alphaAt(tile, 190, 100), 255) << "auf der Waagerechten durch den Anfang";
    EXPECT_EQ(alphaAt(tile, 190, 117), 0) << "nicht dort, wo der Finger war";
}
