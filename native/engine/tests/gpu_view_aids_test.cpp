// Ansichtshilfen nur für den Bildschirm (Spec 13 §2.2) mit echtem Gerät.

#include <gtest/gtest.h>

#include <array>
#include <cstdlib>

#include "atelier/value_view.h"
#include "gpu_fixture.h"

using atelier::BrushParams;
using atelier::DocumentCommand;
using atelier::LayerDesc;
using atelier::LayerStack;
using atelier::Renderer;
using atelier::testing::GpuRenderer;
using atelier::testing::kGpuSurface;
namespace rhi = atelier::rhi;

namespace {

void brush(GpuRenderer& g, rhi::Color color) {
    BrushParams b;
    b.maxDiameter = 40.0f;
    b.setMinDiameterRatio(1.0f);
    b.hardness = 1.0f;
    b.color = color;
    g.renderer.setBrush(b);
}

/// Ebene 1 unten, Ebene 2 aktiv; faded = Ebene 1 tritt auf 30 % zurück.
LayerStack two(bool faded) {
    LayerDesc lower;
    lower.id = 1;
    if (faded) {
        lower.viewOpacity = 0.3f;
        lower.faded = true;
    }
    LayerDesc upper;
    upper.id = 2;
    LayerStack s = LayerStack::initial();
    s.layers = {lower, upper};
    s.activeId = 2;
    return s;
}

int green(const std::vector<uint8_t>& canvas, int x, int y) { return canvas[(static_cast<size_t>(y) * 512 + static_cast<size_t>(x)) * 4 + 1]; }

}  // namespace

TEST(GpuViewAids, WerteansichtRechnetWieDieFormel) {
    auto device = atelier::testing::createGpuTestDevice();
    ASSERT_TRUE(device);
    constexpr int kCount = 6;
    // Zuletzt halb deckend (premultiplied): die Deckung bleibt.
    const std::array<uint8_t, kCount * 4> source{255, 0, 0, 255, 0, 255, 0, 255, 0, 0, 255, 255,
                                                 128, 128, 128, 255, 200, 90, 40, 255, 100, 20, 60, 128};
    auto texture = device->createTexture({kCount, 1, rhi::TextureFormat::RGBA8, rhi::TextureFilter::Nearest}, source.data());
    auto target = device->createTexture({kCount, 1, rhi::TextureFormat::RGBA8, rhi::TextureFilter::Nearest, true}, nullptr);
    ASSERT_TRUE(texture && target);
    for (const float contrast : {1.0f, 2.0f, 0.5f}) {
        device->beginFrame({1, 1});
        device->setRenderTarget(target.get());
        device->clear({0, 0, 0, 0});
        device->setValueView(contrast);
        const rhi::Rect all{0, 0, kCount, 1};
        device->drawTexturedQuad(*texture, all, all);
        device->setValueView(0.0f);
        std::vector<uint8_t> out(kCount * 4);
        ASSERT_TRUE(device->readRegion(*target, all, out.data()));
        device->setRenderTarget(nullptr);
        device->endFrame();
        for (size_t i = 0; i < kCount; ++i) {
            const float a = source[i * 4 + 3] / 255.0f;
            const rhi::Color c{source[i * 4] / 255.0f / a, source[i * 4 + 1] / 255.0f / a, source[i * 4 + 2] / 255.0f / a, 1.0f};
            const float expected = atelier::valueOf(c, contrast) * a * 255.0f;
            for (size_t ch = 0; ch < 3; ++ch) EXPECT_NEAR(out[i * 4 + ch], expected, 2.0f) << "Farbe " << i << ", Kontrast " << contrast;
            EXPECT_EQ(out[i * 4 + 3], source[i * 4 + 3]);
        }
    }
    // Gleiche Leuchtdichte, gleiches Grau: reines Grün ist heller als Rot, Rot heller als Blau.
    EXPECT_GT(atelier::valueOf({0, 1, 0, 1}, 1.0f), atelier::valueOf({1, 0, 0, 1}, 1.0f));
    EXPECT_GT(atelier::valueOf({1, 0, 0, 1}, 1.0f), atelier::valueOf({0, 0, 1, 1}, 1.0f));
}

TEST(GpuViewAids, DurchpausenAendertNurDieAnzeige) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    brush(g, {0.9f, 0.1f, 0.2f, 1.0f});
    g.stroke(40, 100, 470, 100);  // Ebene 1
    g.submit(DocumentCommand::sync(two(false)));
    brush(g, {0.1f, 0.2f, 0.9f, 1.0f});
    g.stroke(40, 300, 470, 300);  // Ebene 2
    const auto display = g.renderer.readCanvas(*g.device);
    const auto sampled = g.renderer.sampleColor(*g.device, 256.0f, 100.0f, false, 5);
    const auto thumbnail = [&] {
        int32_t w = 0;
        int32_t h = 0;
        return g.renderer.readThumbnail(*g.device, 128, w, h, Renderer::CanvasView::Preview);
    };
    const auto small = thumbnail();
    ASSERT_TRUE(sampled);

    g.submit(DocumentCommand::sync(two(true)));
    g.renderer.setViewAids({1.5f, true});
    const atelier::ViewTransform close{8.0f, 0.3f, -900.0f, -700.0f, true};
    g.renderer.setView(&close);
    g.renderer.renderFrame(*g.device, kGpuSurface);
    const auto traced = g.renderer.readCanvas(*g.device);
    EXPECT_NEAR(green(traced, 250, 100), 255 * (0.3 * 0.1 + 0.7), 3) << "Ebene 1 tritt zurück";
    EXPECT_EQ(green(traced, 250, 300), green(display, 250, 300)) << "die aktive bleibt voll";

    // Pipette, auch über die Tile-Grenze; danach ist die Anzeige wieder die abgeschwächte.
    const auto again = g.renderer.sampleColor(*g.device, 256.0f, 100.0f, false, 5);
    ASSERT_TRUE(again);
    EXPECT_NEAR(again->r, sampled->r, 1e-3f);
    EXPECT_NEAR(again->g, sampled->g, 1e-3f);
    EXPECT_NEAR(again->b, sampled->b, 1e-3f);
    EXPECT_EQ(g.renderer.readCanvas(*g.device), traced);
    EXPECT_EQ(g.renderer.readCanvas(*g.device, Renderer::CanvasView::Document), display);
    EXPECT_EQ(g.renderer.readCanvas(*g.device, Renderer::CanvasView::Plain), display);
    EXPECT_EQ(thumbnail(), small) << "Vorschaubild und Zeitraffer";
}

TEST(GpuViewAids, ZusammenfuegenBacktDurchpausenNichtEin) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    brush(g, {0.9f, 0.1f, 0.2f, 1.0f});
    g.stroke(40, 100, 470, 100);
    g.submit(DocumentCommand::sync(two(true)));
    g.submit(DocumentCommand::merge({1, 2}, 1, 7));
    const auto tile = g.tile(0);
    ASSERT_FALSE(tile.empty());
    EXPECT_EQ(atelier::testing::alphaAt(tile, 100, 100), 255) << "volle Deckung, nicht 30 %";
}
