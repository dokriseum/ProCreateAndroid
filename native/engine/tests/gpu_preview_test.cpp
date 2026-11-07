// Strichvorschau der Pinselbibliothek (Spec 03 §1) mit echtem GLES-Kontext.

#include <gtest/gtest.h>

#include <algorithm>
#include <map>
#include <memory>
#include <vector>

#include "atelier/brush_preview.h"
#include "render/gles/gles_device.h"

using atelier::BrushImage;
using atelier::BrushParams;
using atelier::SurfaceSize;

namespace {

constexpr SurfaceSize kSize{240, 60};

struct Ink {
    int pixels = 0;
    int left = 1 << 30;
    int right = -1;
    int top = 1 << 30;
    int bottom = -1;
};

Ink inkOf(const std::vector<uint8_t>& rgba) {
    Ink ink;
    for (int y = 0; y < kSize.height; ++y) {
        for (int x = 0; x < kSize.width; ++x) {
            if (rgba[(static_cast<size_t>(y) * kSize.width + static_cast<size_t>(x)) * 4 + 3] < 8) continue;
            ++ink.pixels;
            ink.left = std::min(ink.left, x);
            ink.right = std::max(ink.right, x);
            ink.top = std::min(ink.top, y);
            ink.bottom = std::max(ink.bottom, y);
        }
    }
    return ink;
}

BrushParams pen() {
    BrushParams brush;
    brush.maxDiameter = 16.0f;
    brush.color = {1.0f, 1.0f, 1.0f, 1.0f};
    return brush;
}

}  // namespace

TEST(GpuBrushPreview, SKurveAufTransparentemGrundInnerhalbDerFlaeche) {
    auto device = atelier::gles::GlesDevice::createOffscreen();
    ASSERT_TRUE(device);
    const std::vector<uint8_t> rgba = atelier::renderBrushPreview(*device, pen(), {}, kSize);
    ASSERT_EQ(rgba.size(), static_cast<size_t>(kSize.width) * kSize.height * 4);
    EXPECT_EQ(rgba[3], 0) << "Ecke bleibt durchsichtig: kein Hintergrund";
    const Ink ink = inkOf(rgba);
    EXPECT_GT(ink.pixels, 500);
    EXPECT_GE(ink.left, 10);
    EXPECT_LE(ink.right, kSize.width - 10);
    EXPECT_GE(ink.top, 1);
    EXPECT_LE(ink.bottom, kSize.height - 2);
    EXPECT_GT(ink.right - ink.left, kSize.width / 2) << "Strich läuft über die Breite";
}

TEST(GpuBrushPreview, GleicherPinselGleichesBildUndRadierenMaltTrotzdem) {
    auto device = atelier::gles::GlesDevice::createOffscreen();
    ASSERT_TRUE(device);
    BrushParams brush = pen();
    brush.scatter = 1.0f;
    brush.jitterLateral = 0.4f;
    const std::vector<uint8_t> a = atelier::renderBrushPreview(*device, brush, {}, kSize);
    const std::vector<uint8_t> b = atelier::renderBrushPreview(*device, brush, {}, kSize);
    EXPECT_EQ(a, b);
    brush.tool = atelier::BrushTool::Erase;
    EXPECT_EQ(atelier::renderBrushPreview(*device, brush, {}, kSize), a) << "Vorschau zeigt immer den Malstrich";
}

TEST(GpuBrushPreview, FormbildWirdVerwendet) {
    auto device = atelier::gles::GlesDevice::createOffscreen();
    ASSERT_TRUE(device);
    // Schmaler senkrechter Balken als Form: deutlich weniger Fläche als der runde Pinsel.
    BrushImage bar{32, 32, std::vector<uint8_t>(32 * 32, 0)};
    for (int y = 2; y < 30; ++y) {
        for (int x = 14; x < 18; ++x) bar.gray[static_cast<size_t>(y) * 32 + static_cast<size_t>(x)] = 255;
    }
    BrushParams brush = pen();
    brush.spacing = 1.0f;  // einzelne Abdrücke
    brush.shape = 7;
    const std::map<int32_t, BrushImage> images{{7, bar}};
    const Ink shaped = inkOf(atelier::renderBrushPreview(*device, brush, images, kSize));
    brush.shape = 0;
    const Ink round = inkOf(atelier::renderBrushPreview(*device, brush, images, kSize));
    EXPECT_GT(shaped.pixels, 20);
    EXPECT_LT(shaped.pixels * 2, round.pixels);
}

TEST(GpuBrushPreview, LeereFlaecheErgibtNichts) {
    auto device = atelier::gles::GlesDevice::createOffscreen();
    ASSERT_TRUE(device);
    EXPECT_TRUE(atelier::renderBrushPreview(*device, pen(), {}, SurfaceSize{0, 10}).empty());
}
