// Lasso-Füllung (Spec 13 §3.1) im Renderer mit echtem Gerät: Vorschau, Grenzen, Radierer, Rückgängig.

#include <gtest/gtest.h>

#include <algorithm>
#include <array>
#include <cmath>
#include <memory>
#include <utility>
#include <vector>

#include "gpu_fixture.h"

using namespace atelier;
using atelier::testing::GpuRenderer;
using atelier::testing::gpuSample;
using atelier::testing::kGpuSurface;

namespace {

using Point = std::pair<float, float>;

BrushParams lasso(rhi::Color color = {1.0f, 0.0f, 0.0f, 1.0f}, LassoMode mode = LassoMode::Area) {
    BrushParams b;
    b.maxDiameter = 40.0f;
    b.color = color;
    b.lasso = mode;
    return b;
}

/// Quadrat in kleinen Schritten, offen: die letzte Seite schließt die Füllung selbst.
std::vector<Point> square(float x0, float y0, float x1, float y1) {
    std::vector<Point> out;
    const auto side = [&out](float ax, float ay, float bx, float by) {
        for (int i = 0; i < 10; ++i) {
            const float t = static_cast<float>(i) / 10.0f;
            out.push_back({ax + (bx - ax) * t, ay + (by - ay) * t});
        }
    };
    side(x0, y0, x1, y0);
    side(x1, y0, x1, y1);
    side(x1, y1, x0, y1);
    out.push_back({x0, y1});
    return out;
}

void send(GpuRenderer& g, InputPhase phase, Point p, bool frame = true) {
    const InputSample s = gpuSample(phase, g.sx(p.first), g.sy(p.second));
    g.renderer.applyInput(&s, 1, kGpuSurface);
    if (frame) g.renderer.renderFrame(*g.device, kGpuSurface);
}

/// Weg ohne Absetzen; frames = nach jedem Punkt zeichnen.
void trace(GpuRenderer& g, const std::vector<Point>& path, bool frames = true) {
    send(g, InputPhase::Down, path.front(), frames);
    for (size_t i = 1; i < path.size(); ++i) send(g, InputPhase::Move, path[i], frames);
}

void draw(GpuRenderer& g, const std::vector<Point>& path, bool frames = true) {
    trace(g, path, frames);
    send(g, InputPhase::Up, path.back());
}

std::array<int, 4> at(const std::vector<uint8_t>& canvas, int x, int y) {
    const size_t i = (static_cast<size_t>(y) * 512 + static_cast<size_t>(x)) * 4;
    return {canvas[i], canvas[i + 1], canvas[i + 2], canvas[i + 3]};
}

std::array<int, 4> layerAt(GpuRenderer& g, int x, int y) { return at(g.renderer.readLayer(*g.device, 1), x, y); }

const std::array<int, 4> kRed{255, 0, 0, 255};
const std::array<int, 4> kWhite{255, 255, 255, 255};
const std::array<int, 4> kEmpty{0, 0, 0, 0};

/// Deckender blauer Untergrund im linken Teil (x < 256).
void ground(GpuRenderer& g) {
    g.renderer.setBrush(lasso({0.0f, 0.0f, 1.0f, 1.0f}));
    draw(g, square(40, 40, 256, 470));
}

}  // namespace

TEST(GpuLasso, FlaecheWaechstMitDemStrichUndIstEinSchritt) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    g.renderer.setBrush(lasso());
    const std::vector<Point> path = square(100, 100, 400, 400);
    trace(g, path);
    // Noch nicht abgesetzt: das Bild zeigt die Fläche, die Ebene ist unberührt.
    std::vector<uint8_t> canvas = g.renderer.readCanvas(*g.device);
    EXPECT_EQ(at(canvas, 250, 250), kRed);
    EXPECT_EQ(at(canvas, 50, 250), kWhite);
    EXPECT_EQ(layerAt(g, 250, 250), kEmpty);
    EXPECT_TRUE(g.strokes.empty());
    send(g, InputPhase::Up, path.back());
    ASSERT_EQ(g.strokes.size(), 1u);
    EXPECT_EQ(layerAt(g, 250, 250), kRed);
    EXPECT_EQ(layerAt(g, 110, 390), kRed);
    EXPECT_EQ(layerAt(g, 90, 250), kEmpty) << "der Pinsel selbst malt nicht";
    EXPECT_EQ(at(g.renderer.readCanvas(*g.device), 250, 250), kRed);
    g.submit(DocumentCommand::swap(g.strokes.back()));
    EXPECT_EQ(layerAt(g, 250, 250), kEmpty);
    g.submit(DocumentCommand::swap(g.strokes.back()));
    EXPECT_EQ(layerAt(g, 250, 250), kRed);
}

TEST(GpuLasso, LinieBisZumAbsetzenDannDieselbeFlaeche) {
    GpuRenderer area, outline;
    ASSERT_TRUE(area.device);
    const std::vector<Point> path = square(100, 100, 400, 400);
    area.renderer.setBrush(lasso());
    draw(area, path);
    BrushParams line = lasso({1.0f, 0.0f, 0.0f, 1.0f}, LassoMode::Outline);
    outline.renderer.setBrush(line);
    trace(outline, path);
    const std::vector<uint8_t> canvas = outline.renderer.readCanvas(*outline.device);
    EXPECT_EQ(at(canvas, 250, 250), kWhite) << "innen noch leer";
    EXPECT_LT(at(canvas, 250, 100)[1], 128) << "Linie auf dem Weg";
    send(outline, InputPhase::Up, path.back());
    EXPECT_EQ(outline.strokes.size(), 1u);
    EXPECT_EQ(outline.renderer.readLayer(*outline.device, 1), area.renderer.readLayer(*area.device, 1));
    EXPECT_EQ(outline.renderer.readCanvas(*outline.device), area.renderer.readCanvas(*area.device));
}

TEST(GpuLasso, InPortionenDasselbeBild) {
    GpuRenderer steps, whole, limited;
    ASSERT_TRUE(steps.device);
    std::vector<Point> path;  // Schleifen mit Kreuzungen
    for (int i = 0; i <= 120; ++i) {
        const float t = static_cast<float>(i) / 120.0f * 6.2831853f;
        path.push_back({256.0f + 180.0f * std::sin(2.0f * t), 256.0f + 200.0f * std::cos(3.0f * t)});
    }
    BrushParams b = lasso();
    b.opacity = 0.6f;
    for (GpuRenderer* g : {&steps, &whole, &limited}) g->renderer.setBrush(b);
    draw(steps, path);
    draw(whole, path, /* frames = */ false);
    trace(limited, path, false);
    send(limited, InputPhase::Up, path.back(), false);
    int frames = 0;
    do {
        limited.renderer.renderFrame(*limited.device, kGpuSurface, 1.0);
        ++frames;
    } while (limited.renderer.workPending() && frames < 5000);
    EXPECT_GT(frames, 50);
    const std::vector<uint8_t> expected = whole.renderer.readCanvas(*whole.device);
    EXPECT_EQ(steps.renderer.readCanvas(*steps.device), expected);
    EXPECT_EQ(limited.renderer.readCanvas(*limited.device), expected);
    // Deckkraft gilt für die Fläche als Ganzes, Überschneidungen werden nicht dunkler.
    const std::vector<uint8_t> layer = whole.renderer.readLayer(*whole.device, 1);
    int most = 0;
    for (size_t i = 3; i < layer.size(); i += 4) most = std::max(most, static_cast<int>(layer[i]));
    EXPECT_NEAR(most, 153, 1);
}

TEST(GpuLasso, AuswahlUndAlphaSperreBegrenzen) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    DocumentCommand select = DocumentCommand::select(SelectionOp::Polygon, Renderer::kFirstDocumentRecord + 1);
    select.points = std::make_shared<const std::vector<float>>(
        std::vector<float>{g.sx(0), g.sy(0), g.sx(200), g.sy(0), g.sx(200), g.sy(512), g.sx(0), g.sy(512)});
    g.submit(select);
    g.renderer.setBrush(lasso());
    trace(g, square(100, 100, 400, 400));
    EXPECT_EQ(at(g.renderer.readCanvas(*g.device), 300, 250), kWhite) << "schon die Vorschau endet an der Auswahl";
    send(g, InputPhase::Up, {100, 400});
    EXPECT_EQ(layerAt(g, 150, 250), kRed);
    EXPECT_EQ(layerAt(g, 300, 250), kEmpty);

    GpuRenderer a;
    ground(a);
    LayerStack stack = LayerStack::initial();
    stack.layers[0].alphaLock = true;
    a.submit(DocumentCommand::sync(stack));
    a.renderer.setBrush(lasso());
    draw(a, square(100, 100, 400, 400));
    EXPECT_EQ(layerAt(a, 150, 250), kRed) << "auf vorhandener Farbe";
    EXPECT_EQ(layerAt(a, 350, 250), kEmpty) << "leere Stellen bleiben leer";
}

TEST(GpuLasso, RadiererNimmtDieFlaecheWeg) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    ground(g);
    const std::vector<uint8_t> before = g.renderer.readLayer(*g.device, 1);
    BrushParams erase = lasso();
    erase.tool = BrushTool::Erase;
    g.renderer.setBrush(erase);
    trace(g, square(80, 100, 400, 400));
    EXPECT_EQ(at(g.renderer.readCanvas(*g.device), 150, 250), kWhite);
    send(g, InputPhase::Up, {80, 400});
    EXPECT_EQ(layerAt(g, 150, 250), kEmpty);
    EXPECT_EQ(layerAt(g, 60, 250)[2], 255) << "daneben bleibt die Farbe";
    ASSERT_EQ(g.strokes.size(), 2u);
    g.submit(DocumentCommand::swap(g.strokes.back()));
    EXPECT_EQ(g.renderer.readLayer(*g.device, 1), before);
}

TEST(GpuLasso, SymmetrieFuelltJedeKopie) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    GuideParams guide;
    guide.type = GuideType::Symmetry;
    guide.assist = true;
    guide.originX = 256;
    guide.originY = 256;
    g.renderer.setGuide(guide);
    g.renderer.setBrush(lasso());
    draw(g, square(60, 100, 300, 300));
    EXPECT_EQ(layerAt(g, 100, 200), kRed);
    EXPECT_EQ(layerAt(g, 411, 200), kRed) << "Spiegelbild";
    EXPECT_EQ(layerAt(g, 256, 200), kRed) << "Überlappung";
    EXPECT_EQ(g.strokes.size(), 1u);
}

TEST(GpuLasso, TippVerwerfenFormUndWischen) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    g.renderer.setBrush(lasso());
    g.tap(200, 200);
    EXPECT_TRUE(g.strokes.empty()) << "ohne Fläche kein Schritt";
    trace(g, square(100, 100, 400, 400));
    send(g, InputPhase::Shape, {100, 400});
    EXPECT_FALSE(g.renderer.shapeActive()) << "kein QuickShape";
    send(g, InputPhase::Cancel, {100, 400});
    EXPECT_TRUE(g.strokes.empty());
    EXPECT_EQ(at(g.renderer.readCanvas(*g.device), 250, 250), kWhite);
    // Danach malt ein gewöhnlicher Pinsel wieder ganz normal.
    BrushParams normal = lasso();
    normal.lasso = LassoMode::Off;
    normal.setMinDiameterRatio(1.0f);
    g.renderer.setBrush(normal);
    g.stroke(100, 100, 400, 100);
    EXPECT_EQ(layerAt(g, 250, 100), kRed);
    EXPECT_EQ(layerAt(g, 250, 250), kEmpty);
    // Wischen kennt keine Fläche.
    BrushParams smudge = lasso();
    smudge.tool = BrushTool::Smudge;
    g.renderer.setBrush(smudge);
    draw(g, square(100, 200, 400, 400));
    EXPECT_EQ(layerAt(g, 250, 300), kEmpty);
}

TEST(GpuLasso, NurBeruehrteTilesWerdenNeuZusammengesetzt) {
    std::unique_ptr<rhi::Device> device = atelier::testing::createGpuTestDevice();
    ASSERT_TRUE(device);
    Renderer renderer(SurfaceSize{2048, 2048});
    renderer.init(*device);
    renderer.renderFrame(*device, kGpuSurface);
    renderer.setBrush(lasso());
    const CanvasLayout layout = renderer.layoutFor(kGpuSurface);
    const auto move = [&](InputPhase phase, float angle) {
        const float x = 1024.0f + 960.0f * std::cos(angle), y = 1024.0f + 960.0f * std::sin(angle);
        const InputSample s = gpuSample(phase, layout.screenRect.x + x * layout.scale, layout.screenRect.y + y * layout.scale);
        renderer.applyInput(&s, 1, kGpuSurface);
        renderer.renderFrame(*device, kGpuSurface);
    };
    move(InputPhase::Down, 0.0f);
    size_t most = 0, before = renderer.finalTilesComposed();
    for (int i = 1; i <= 100; ++i) {
        move(InputPhase::Move, static_cast<float>(i) / 100.0f * 6.2f);
        most = std::max(most, renderer.finalTilesComposed() - before);
        before = renderer.finalTilesComposed();
    }
    // 64 Tiles hat die Leinwand; die Sehne quer durchs Bild streift höchstens gut ein Viertel davon.
    EXPECT_LE(most, 28u);
    EXPECT_GT(renderer.lassoPixelsTouched(), 2000000u);
    move(InputPhase::Up, 6.2f);
    renderer.release(device.get());
}
