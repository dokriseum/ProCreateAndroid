// Papier (Spec 13 §3.2) im Renderer mit echtem Gerät: Abweisung, Grenzen, Anzeige und Export ohne Papier.

#include <gtest/gtest.h>

#include <algorithm>
#include <array>
#include <vector>

#include "gpu_fixture.h"

using namespace atelier;
using atelier::testing::GpuRenderer;
using atelier::testing::gpuSample;
using atelier::testing::kGpuSurface;

namespace {

constexpr int32_t kImage = 7;

/// Senkrechte Streifen, je 8 Pixel: erst Vertiefung, dann Erhebung.
BrushImage stripes() {
    BrushImage image{16, 16, {}};
    for (int y = 0; y < 16; ++y) {
        for (int x = 0; x < 16; ++x) image.gray.push_back(x < 8 ? 0 : 255);
    }
    return image;
}

Paper paper(float strength = 1.0f, float visibility = 0.0f) {
    Paper p;
    p.image = kImage;
    p.strength = strength;
    p.tooth = 1.0f;
    p.visibility = visibility;
    return p;
}

BrushParams brush(RenderMode mode = RenderMode::UniformGlaze) {
    BrushParams b;
    b.maxDiameter = 60.0f;
    b.setMinDiameterRatio(1.0f);
    b.hardness = 1.0f;
    b.color = {1.0f, 0.0f, 0.0f, 1.0f};
    b.renderMode = mode;
    return b;
}

using Pixel = std::array<int, 4>;

Pixel at(const std::vector<uint8_t>& canvas, int x, int y) {
    const size_t i = (static_cast<size_t>(y) * 512 + static_cast<size_t>(x)) * 4;
    return {canvas[i], canvas[i + 1], canvas[i + 2], canvas[i + 3]};
}

// In der Mitte der Leinwand (Strich über die Tile-Grenze bei 256): Streifenmitten.
constexpr int kLow = 20;    // 20 mod 16 = 4
constexpr int kHigh = 28;   // 12
constexpr int kLowRight = 16 * 20 + 4;
constexpr int kHighRight = 16 * 20 + 12;

std::vector<uint8_t> layer(GpuRenderer& g) { return g.renderer.readLayer(*g.device, 1); }
std::vector<uint8_t> canvas(GpuRenderer& g, Renderer::CanvasView view = Renderer::CanvasView::Document) {
    return g.renderer.readCanvas(*g.device, view);
}

void line(GpuRenderer& g) { g.stroke(5, 100, 500, 100); }

}  // namespace

class GpuPaper : public ::testing::Test {
protected:
    void SetUp() override {
        if (!g.device) GTEST_SKIP() << "Kein GPU-Gerät";
        g.renderer.defineBrushImage(kImage, stripes());
        g.renderer.setPaper(paper());
        g.renderer.setBrush(brush());
    }
    GpuRenderer g;
};

TEST_F(GpuPaper, VertiefungenWeisenFarbeAbUndLiegenFestAufDerLeinwand) {
    line(g);
    const auto px = layer(g);
    for (int x : {kLow, kLowRight}) EXPECT_EQ(at(px, x, 100)[3], 0) << x;
    for (int x : {kHigh, kHighRight}) EXPECT_EQ(at(px, x, 100), (Pixel{255, 0, 0, 255})) << x;
    // Ein zweiter Strich trifft dieselben Stellen.
    line(g);
    EXPECT_EQ(at(layer(g), kLow, 100)[3], 0);
}

TEST_F(GpuPaper, VorschauZeigtSchonWasNachDemAbsetzenBleibt) {
    std::vector<InputSample> down{gpuSample(InputPhase::Down, g.sx(5), g.sy(100))};
    for (int x = 50; x <= 500; x += 50) {
        down.push_back(gpuSample(InputPhase::Move, g.sx(static_cast<float>(x)), g.sy(100)));
    }
    g.renderer.applyInput(down.data(), down.size(), kGpuSurface);
    g.renderer.renderFrame(*g.device, kGpuSurface);
    const auto live = canvas(g);
    const InputSample up = gpuSample(InputPhase::Up, g.sx(500), g.sy(100));
    g.renderer.applyInput(&up, 1, kGpuSurface);
    g.renderer.renderFrame(*g.device, kGpuSurface);
    const auto done = canvas(g);
    EXPECT_EQ(at(live, kLow, 100), (Pixel{255, 255, 255, 255}));
    for (int x = 10; x < 380; ++x) {
        for (size_t c = 0; c < 4; ++c) ASSERT_NEAR(at(live, x, 100)[c], at(done, x, 100)[c], 1) << x;
    }
}

TEST_F(GpuPaper, DirekteModiNehmenEsJeDabAn) {
    for (RenderMode mode : {RenderMode::UniformBlending, RenderMode::IntenseBlending}) {
        g.renderer.setBrush(brush(mode));
        line(g);
        const auto px = layer(g);
        EXPECT_EQ(at(px, kLow, 100)[3], 0);
        EXPECT_EQ(at(px, kLowRight, 100)[3], 0);
        EXPECT_EQ(at(px, kHigh, 100)[3], 255);
        EXPECT_EQ(at(px, kHighRight, 100)[3], 255);
    }
}

TEST_F(GpuPaper, StaerkeLaesstEinenTeilDurch) {
    g.renderer.setPaper(paper(0.5f));
    line(g);
    const auto px = layer(g);
    EXPECT_NEAR(at(px, kLow, 100)[3], 128, 2);
    EXPECT_EQ(at(px, kHigh, 100)[3], 255);
}

TEST_F(GpuPaper, PinselKoennenSichAusnehmen) {
    for (RenderMode mode : {RenderMode::UniformGlaze, RenderMode::UniformBlending}) {
        BrushParams b = brush(mode);
        b.paper = false;
        g.renderer.setBrush(b);
        line(g);
        EXPECT_EQ(at(layer(g), kLow, 100)[3], 255);
        g.submit(DocumentCommand::clear(1));
    }
}

TEST_F(GpuPaper, RadierenUndWischenNehmenKeinsAn) {
    BrushParams b = brush();
    b.paper = false;
    g.renderer.setBrush(b);
    line(g);
    b.paper = true;
    b.tool = BrushTool::Erase;
    g.renderer.setBrush(b);
    g.stroke(5, 100, 200, 100);
    const auto px = layer(g);
    EXPECT_EQ(at(px, kLow, 100)[3], 0);
    EXPECT_EQ(at(px, kHigh, 100)[3], 0);

    // Wischen über die Kante: in Vertiefungen und auf Erhebungen dasselbe wie ohne Papier.
    const auto smudged = [&](bool on) {
        GpuRenderer other;
        other.renderer.defineBrushImage(kImage, stripes());
        BrushParams paint = brush();
        paint.paper = false;
        other.renderer.setBrush(paint);
        other.stroke(5, 100, 200, 100);
        if (on) other.renderer.setPaper(paper());
        paint.paper = true;
        paint.tool = BrushTool::Smudge;
        other.renderer.setBrush(paint);
        other.stroke(150, 100, 350, 100);
        return other.renderer.readLayer(*other.device, 1);
    };
    EXPECT_EQ(smudged(true), smudged(false));
}

TEST_F(GpuPaper, WirktMitAuswahlUndAlphaSperre) {
    // Auswahl: nur die linke Hälfte.
    std::vector<uint8_t> mask(512 * 512, 0);
    for (size_t i = 0; i < mask.size(); ++i) mask[i] = i % 512 < 256 ? 255 : 0;
    DocumentCommand select = DocumentCommand::select(SelectionOp::Load, 0);
    select.pixels = std::make_shared<const std::vector<uint8_t>>(mask);
    g.submit(select);
    line(g);
    auto px = layer(g);
    EXPECT_EQ(at(px, kLow, 100)[3], 0);
    EXPECT_EQ(at(px, kHigh, 100)[3], 255);
    EXPECT_EQ(at(px, kHighRight, 100)[3], 0);
    g.submit(DocumentCommand::select(SelectionOp::Clear, 0));

    // Alpha-Sperre: die Deckung bleibt, nur Erhebungen bekommen die neue Farbe.
    BrushParams b = brush();
    b.paper = false;
    g.renderer.setBrush(b);
    line(g);
    LayerStack stack = LayerStack::initial();
    stack.layers[0].alphaLock = true;
    g.submit(DocumentCommand::sync(stack));
    b.paper = true;
    b.color = {0.0f, 0.0f, 1.0f, 1.0f};
    g.renderer.setBrush(b);
    line(g);
    px = layer(g);
    EXPECT_EQ(at(px, kLow, 100), (Pixel{255, 0, 0, 255}));
    EXPECT_EQ(at(px, kHigh, 100), (Pixel{0, 0, 255, 255}));
}

TEST_F(GpuPaper, GiltFuerDieLassoFuellung) {
    BrushParams b = brush();
    b.lasso = LassoMode::Area;
    g.renderer.setBrush(b);
    const std::array<std::array<float, 2>, 4> corners{{{5, 50}, {500, 50}, {500, 200}, {5, 200}}};
    std::vector<InputSample> samples;
    for (size_t i = 0; i < corners.size(); ++i) {
        samples.push_back(gpuSample(i == 0 ? InputPhase::Down : InputPhase::Move, g.sx(corners[i][0]), g.sy(corners[i][1])));
    }
    samples.push_back(gpuSample(InputPhase::Up, g.sx(5), g.sy(200)));
    g.renderer.applyInput(samples.data(), samples.size(), kGpuSurface);
    g.renderer.renderFrame(*g.device, kGpuSurface);
    const auto px = layer(g);
    EXPECT_EQ(at(px, kLowRight, 100)[3], 0);
    EXPECT_EQ(at(px, kHighRight, 100)[3], 255);
}

TEST_F(GpuPaper, WechselLaesstGemaltesUnberuehrtUndGiltFuerNeues) {
    line(g);
    const auto before = layer(g);
    Paper wide = paper();
    wide.scale = 4.0f;  // Streifen je 32 Pixel
    g.renderer.setPaper(wide);
    g.renderer.renderFrame(*g.device, kGpuSurface);
    EXPECT_EQ(layer(g), before);
    g.stroke(5, 300, 500, 300);
    const auto px = layer(g);
    EXPECT_EQ(at(px, 64 + 12, 300)[3], 0);
    EXPECT_EQ(at(px, 64 + 52, 300)[3], 255);
    g.renderer.setPaper({});
    g.stroke(5, 400, 500, 400);
    EXPECT_EQ(at(layer(g), kLow, 400)[3], 255);
}

TEST_F(GpuPaper, SichtbarUnterDemBildUndImExportAbschaltbar) {
    g.renderer.setPaper(paper(1.0f, 1.0f));
    line(g);
    auto px = canvas(g);
    EXPECT_NEAR(at(px, kLow, 300)[0], 166, 2);       // Schatten in der Vertiefung
    EXPECT_EQ(at(px, kHigh, 300)[0], 255);
    EXPECT_EQ(at(px, kHigh, 100), (Pixel{255, 0, 0, 255}));  // Farbe liegt darüber
    px = canvas(g, Renderer::CanvasView::Plain);
    EXPECT_EQ(at(px, kLow, 300), (Pixel{255, 255, 255, 255}));
    EXPECT_EQ(at(px, kLow, 100), (Pixel{255, 255, 255, 255}));  // was abgewiesen wurde, bleibt es
    EXPECT_NEAR(at(canvas(g), kLow, 300)[0], 166, 2);  // danach wieder sichtbar

    // Dunkler Grund: Licht auf den Erhebungen.
    LayerStack stack = LayerStack::initial();
    stack.background = {0.0f, 0.0f, 0.0f, 1.0f};
    g.submit(DocumentCommand::sync(stack));
    px = canvas(g);
    EXPECT_EQ(at(px, kLow, 300)[0], 0);
    EXPECT_NEAR(at(px, kHigh, 300)[0], 64, 2);

    // Ohne Hintergrund ist nichts zu sehen, angenommen wird es trotzdem.
    stack.backgroundVisible = false;
    g.submit(DocumentCommand::sync(stack));
    EXPECT_EQ(at(canvas(g), kLow, 300), (Pixel{0, 0, 0, 0}));
    g.stroke(5, 300, 500, 300);
    EXPECT_EQ(at(layer(g), kLow, 300)[3], 0);
}

TEST_F(GpuPaper, UeberstehtDenGeraeteverlustUndFehlendeBilder) {
    g.renderer.release(g.device.get());
    g.renderer.init(*g.device);
    line(g);
    EXPECT_EQ(at(layer(g), kLow, 100)[3], 0);
    g.renderer.defineBrushImage(kImage, {});
    g.stroke(5, 300, 500, 300);
    EXPECT_EQ(at(layer(g), kLow, 300)[3], 255);
    g.renderer.defineBrushImage(kImage, stripes());
    g.stroke(5, 400, 500, 400);
    EXPECT_EQ(at(layer(g), kLow, 400)[3], 0);
}
