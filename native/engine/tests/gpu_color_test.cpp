// Pipette (Spec 05 §2) mit echtem GLES-Kontext.

#include <gtest/gtest.h>

#include "gpu_fixture.h"

using atelier::BrushParams;
using atelier::testing::GpuRenderer;

namespace {

BrushParams red() {
    BrushParams brush;
    brush.maxDiameter = 40.0f;
    brush.setMinDiameterRatio(1.0f);
    brush.hardness = 1.0f;
    brush.color = {0.9f, 0.1f, 0.2f, 1.0f};
    return brush;
}

}  // namespace

TEST(GpuColorSample, FertigesBildUndAktiveEbene) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    g.renderer.setBrush(red());
    g.stroke(100, 100, 400, 100);  // über die Tile-Grenze

    const auto onStroke = g.renderer.sampleColor(*g.device, 300.0f, 100.0f, false, 5);
    ASSERT_TRUE(onStroke);
    EXPECT_NEAR(onStroke->r, 0.9f, 0.01f);
    EXPECT_NEAR(onStroke->g, 0.1f, 0.01f);
    EXPECT_NEAR(onStroke->a, 1.0f, 0.01f);

    // Neben dem Strich: im fertigen Bild der weiße Hintergrund, auf der Ebene nichts.
    const auto background = g.renderer.sampleColor(*g.device, 300.0f, 300.0f, false, 1);
    ASSERT_TRUE(background);
    EXPECT_NEAR(background->r, 1.0f, 0.01f);
    EXPECT_NEAR(background->a, 1.0f, 0.01f);
    const auto layer = g.renderer.sampleColor(*g.device, 300.0f, 300.0f, true, 1);
    ASSERT_TRUE(layer);
    EXPECT_FLOAT_EQ(layer->a, 0.0f);

    // Über die Tile-Grenze gemittelt (x 254..257): liest aus beiden Tiles, ohne Lücke.
    const auto seam = g.renderer.sampleColor(*g.device, 256.0f, 100.0f, true, 4);
    ASSERT_TRUE(seam);
    EXPECT_NEAR(seam->a, 1.0f, 0.01f);
    EXPECT_NEAR(seam->r, 0.9f, 0.01f);

    EXPECT_FALSE(g.renderer.sampleColor(*g.device, -1.0f, 10.0f, false, 1));
    EXPECT_FALSE(g.renderer.sampleColor(*g.device, 10.0f, 512.0f, false, 1));
}
