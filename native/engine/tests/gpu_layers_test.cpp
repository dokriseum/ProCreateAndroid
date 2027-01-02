// Gruppen, Masken, Clipping, Alpha-Sperre und Referenz-Ebene (Spec 04 §2–6) im Renderer mit echtem Gerät.

#include <gtest/gtest.h>

#include <algorithm>
#include <array>
#include <cstdlib>

#include "gpu_fixture.h"

using atelier::BlendMode;
using atelier::BrushParams;
using atelier::DocumentCommand;
using atelier::LayerDesc;
using atelier::LayerKind;
using atelier::LayerStack;
using atelier::Renderer;
using atelier::testing::alphaAt;
using atelier::testing::GpuRenderer;
namespace rhi = atelier::rhi;

namespace {

constexpr rhi::Color kRed{0.9f, 0.1f, 0.1f, 1.0f};
constexpr rhi::Color kBlue{0.1f, 0.1f, 0.9f, 1.0f};
constexpr rhi::Color kBlack{0.0f, 0.0f, 0.0f, 1.0f};

LayerDesc raster(int64_t id, int64_t parent = 0) {
    LayerDesc d;
    d.id = id;
    d.parent = parent;
    return d;
}

LayerDesc group(int64_t id, bool passThrough = true) {
    LayerDesc d;
    d.id = id;
    d.kind = LayerKind::Group;
    d.passThrough = passThrough;
    return d;
}

LayerDesc mask(int64_t id, int64_t owner) {
    LayerDesc d;
    d.id = id;
    d.kind = LayerKind::Mask;
    d.parent = owner;
    return d;
}

LayerStack stackOf(std::vector<LayerDesc> layers, int64_t active) {
    LayerStack s = LayerStack::initial();
    s.layers = std::move(layers);
    s.activeId = active;
    return s;
}

void brush(GpuRenderer& g, rhi::Color color, float diameter = 20.0f) {
    BrushParams b;
    b.maxDiameter = diameter;
    b.setMinDiameterRatio(1.0f);
    b.hardness = 1.0f;
    b.color = color;
    g.renderer.setBrush(b);
}

/// Pixel (RGBA8 premultiplied) des fertigen Bilds.
std::array<int, 4> pixel(GpuRenderer& g, int x, int y) {
    const std::vector<uint8_t> canvas = g.renderer.readCanvas(*g.device);
    const size_t i = (static_cast<size_t>(y) * 512 + static_cast<size_t>(x)) * 4;
    return {canvas[i], canvas[i + 1], canvas[i + 2], canvas[i + 3]};
}

std::array<int, 4> layerPixel(GpuRenderer& g, int64_t layer, int x, int y) {
    const size_t tile = static_cast<size_t>(y / 256) * 2 + static_cast<size_t>(x / 256);
    const std::vector<uint8_t> t = g.renderer.readLayerTile(*g.device, layer, tile);
    if (t.empty()) return {0, 0, 0, 0};
    const size_t i = (static_cast<size_t>(y % 256) * 256 + static_cast<size_t>(x % 256)) * 4;
    return {t[i], t[i + 1], t[i + 2], t[i + 3]};
}

}  // namespace

TEST(GpuLayers, MaskeVerbirgtSchwarzUndLaesstSichAnwenden) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    brush(g, kRed);
    g.stroke(40, 100, 460, 100);  // rote Linie auf Ebene 1
    // Maske anlegen und darauf schwarz malen: senkrecht bei x = 200.
    g.submit(DocumentCommand::sync(stackOf({raster(1), mask(2, 1)}, 2)));
    brush(g, kBlack, 40.0f);
    g.stroke(200, 40, 200, 160);
    EXPECT_EQ(layerPixel(g, 1, 200, 100)[3], 255) << "die Ebene selbst bleibt unverändert";
    EXPECT_EQ(pixel(g, 200, 100), (std::array<int, 4>{255, 255, 255, 255})) << "verborgen: weißer Hintergrund";
    EXPECT_NEAR(pixel(g, 100, 100)[0], 230, 2) << "weiß bzw. leer in der Maske zeigt";

    // Maske ausblenden: wieder sichtbar.
    LayerStack hidden = stackOf({raster(1), mask(2, 1)}, 1);
    hidden.layers[1].visible = false;
    g.submit(DocumentCommand::sync(hidden));
    EXPECT_NEAR(pixel(g, 200, 100)[0], 230, 2);

    // Anwenden backt die Maske in die Ebene (auch ausgeblendet), Rückgängig über den Eintrag.
    g.submit(DocumentCommand::applyMask(1, Renderer::kFirstDocumentRecord + 1));
    EXPECT_EQ(layerPixel(g, 1, 200, 100)[3], 0);
    EXPECT_EQ(layerPixel(g, 1, 100, 100)[3], 255);
    g.submit(DocumentCommand::swap(Renderer::kFirstDocumentRecord + 1));
    EXPECT_EQ(layerPixel(g, 1, 200, 100)[3], 255);
}

TEST(GpuLayers, MaskeUmkehrenVerbirgtAlles) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    brush(g, kRed);
    g.stroke(40, 100, 460, 100);
    g.submit(DocumentCommand::sync(stackOf({raster(1), mask(2, 1)}, 1)));
    g.submit(DocumentCommand::invert(2, 0));
    EXPECT_EQ(pixel(g, 100, 100), (std::array<int, 4>{255, 255, 255, 255}));
    EXPECT_EQ(pixel(g, 400, 400), (std::array<int, 4>{255, 255, 255, 255}));
    g.submit(DocumentCommand::invert(2, 0));
    EXPECT_NEAR(pixel(g, 100, 100)[0], 230, 2) << "zweimal umgekehrt zeigt wieder";
}

TEST(GpuLayers, EinfuegenInDieMaskeMischtNachHelligkeitUndDeckung) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    g.submit(DocumentCommand::fillLayer(1, kBlack, 0));
    g.submit(DocumentCommand::sync(stackOf({raster(1), mask(2, 1)}, 2)));
    brush(g, kBlack, 40.0f);
    g.stroke(40, 400, 200, 400);  // verborgener Streifen, der stehen bleiben muss

    // Oben links: weiß, schwarz, reines Rot (Helligkeit 30 %) und Schwarz mit halber Deckung, je 50 Pixel breit.
    std::vector<uint8_t> image(512 * 512 * 4, 0);
    const uint8_t colors[4][4] = {{255, 255, 255, 255}, {0, 0, 0, 255}, {255, 0, 0, 255}, {0, 0, 0, 128}};
    for (size_t y = 0; y < 100; ++y) {
        for (size_t x = 0; x < 200; ++x) std::copy_n(colors[x / 50], 4, &image[(y * 512 + x) * 4]);
    }
    const auto before = g.renderer.readCanvas(*g.device);
    g.submit(DocumentCommand::pasteMask(2, image, Renderer::kFirstDocumentRecord + 1));
    // Schwarze Ebene auf Weiß: die Anzeige ist 255 · (1 − Maskenwert).
    EXPECT_NEAR(pixel(g, 25, 50)[0], 0, 1) << "weiß zeigt";
    EXPECT_NEAR(pixel(g, 75, 50)[0], 255, 1) << "schwarz verbirgt";
    EXPECT_NEAR(pixel(g, 125, 50)[0], 178, 2) << "Rot zählt nach Helligkeit";
    EXPECT_NEAR(pixel(g, 175, 50)[0], 128, 2) << "halbe Deckung verbirgt halb";
    EXPECT_NEAR(pixel(g, 300, 50)[0], 0, 1) << "neben dem Bild unverändert";
    EXPECT_NEAR(pixel(g, 100, 400)[0], 255, 1) << "Gemaltes bleibt";
    EXPECT_EQ(layerPixel(g, 1, 75, 50)[3], 255) << "die Ebene selbst bleibt";

    // Durchsichtiges über einer verborgenen Stelle: halb Weiß darauf zeigt sie halb.
    std::vector<uint8_t> half(512 * 512 * 4, 0);
    for (size_t y = 0; y < 100; ++y) {
        for (size_t x = 50; x < 100; ++x) std::fill_n(&half[(y * 512 + x) * 4], 4, static_cast<uint8_t>(128));
    }
    g.submit(DocumentCommand::pasteMask(2, half, Renderer::kFirstDocumentRecord + 2));
    EXPECT_NEAR(pixel(g, 75, 50)[0], 127, 2);

    g.submit(DocumentCommand::swap(Renderer::kFirstDocumentRecord + 2));
    g.submit(DocumentCommand::swap(Renderer::kFirstDocumentRecord + 1));
    EXPECT_EQ(g.renderer.readCanvas(*g.device), before) << "Rückgängig";
    g.submit(DocumentCommand::swap(Renderer::kFirstDocumentRecord + 1));
    EXPECT_NEAR(pixel(g, 75, 50)[0], 255, 1) << "Wiederholen";

    // Nur Masken nehmen es an.
    g.submit(DocumentCommand::pasteMask(1, image, 0));
    EXPECT_EQ(layerPixel(g, 1, 25, 50), (std::array<int, 4>{0, 0, 0, 255}));
}

TEST(GpuLayers, ClippingBeschneidetAufDieEbeneDarunter) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    brush(g, kBlack, 40.0f);
    g.stroke(80, 100, 140, 100);  // Basis: kurzes Stück
    LayerStack s = stackOf({raster(1), raster(2)}, 2);
    s.layers[1].clipping = true;
    g.submit(DocumentCommand::sync(s));
    brush(g, kRed);
    g.stroke(20, 100, 400, 100);
    EXPECT_NEAR(pixel(g, 100, 100)[0], 230, 2) << "über der Basis";
    EXPECT_EQ(pixel(g, 300, 100), (std::array<int, 4>{255, 255, 255, 255})) << "außerhalb beschnitten";
    EXPECT_EQ(layerPixel(g, 2, 300, 100)[3], 255) << "die Pixel bleiben in der Ebene";

    s.layers[1].clipping = false;
    g.submit(DocumentCommand::sync(s));
    EXPECT_NEAR(pixel(g, 300, 100)[0], 230, 2);

    // Ausgeblendete Basis verbirgt auch die beschnittene Ebene.
    s.layers[1].clipping = true;
    s.layers[0].visible = false;
    g.submit(DocumentCommand::sync(s));
    EXPECT_EQ(pixel(g, 100, 100), (std::array<int, 4>{255, 255, 255, 255}));
}

TEST(GpuLayers, AlphaSperreFaerbtNurVorhandenePixel) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    brush(g, kBlack);
    g.stroke(40, 100, 200, 100);
    LayerStack s = LayerStack::initial();
    s.layers[0].alphaLock = true;
    g.submit(DocumentCommand::sync(s));
    brush(g, kRed);
    g.stroke(100, 40, 100, 160);
    EXPECT_EQ(layerPixel(g, 1, 100, 60)[3], 0) << "keine neue Deckung";
    const auto hit = layerPixel(g, 1, 100, 100);
    EXPECT_EQ(hit[3], 255);
    EXPECT_NEAR(hit[0], 230, 2) << "vorhandene Pixel werden rot";

    // Radieren bleibt wirkungslos.
    const std::vector<uint8_t> before = g.tile(0);
    BrushParams eraser;
    eraser.tool = atelier::BrushTool::Erase;
    eraser.maxDiameter = 40.0f;
    g.renderer.setBrush(eraser);
    g.stroke(40, 100, 200, 100);
    EXPECT_EQ(g.tile(0), before);

    // Ebene füllen mit Alpha-Sperre: Farbe überall, wo schon Deckung ist.
    g.submit(DocumentCommand::fillLayer(1, kBlue, 0));
    EXPECT_NEAR(layerPixel(g, 1, 60, 100)[2], 230, 2);
    EXPECT_EQ(layerPixel(g, 1, 60, 300)[3], 0);
}

TEST(GpuLayers, GruppeDurchreichenOderIsoliert) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    brush(g, kRed, 40.0f);
    g.stroke(40, 100, 300, 100);  // Ebene 1 unten
    LayerStack s = stackOf({raster(1), raster(3, 2), group(2, true)}, 3);
    s.layers[1].blendMode = BlendMode::Multiply;
    g.submit(DocumentCommand::sync(s));
    brush(g, kBlue, 40.0f);
    g.stroke(100, 100, 400, 100);
    EXPECT_EQ(g.renderer.unitCount(), 2u);
    EXPECT_EQ(g.renderer.activeUnit(), 1u);
    // Durchreichen: Multiplizieren wirkt auf die rote Ebene außerhalb der Gruppe.
    auto p = pixel(g, 200, 100);
    EXPECT_NEAR(p[2], 23, 3);
    // Isoliert: in der Gruppe liegt nichts darunter, Multiplizieren auf transparent bleibt blau.
    s.layers[2].passThrough = false;
    g.submit(DocumentCommand::sync(s));
    p = pixel(g, 200, 100);
    EXPECT_NEAR(p[2], 230, 3);
    // Ausgeblendete Gruppe: nur noch rot.
    s.layers[2].visible = false;
    g.submit(DocumentCommand::sync(s));
    EXPECT_NEAR(pixel(g, 200, 100)[0], 230, 2);
    // Auf eine Gruppe oder in eine ausgeblendete Gruppe wird nicht gemalt.
    const size_t strokes = g.strokes.size();
    g.stroke(100, 300, 400, 300);
    EXPECT_EQ(g.strokes.size(), strokes);
}

TEST(GpuLayers, ZusammenfuehrenErgibtDasAngezeigteBild) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    brush(g, kRed, 40.0f);
    g.stroke(40, 100, 300, 100);
    LayerStack s = stackOf({raster(1), raster(3, 2), mask(4, 3), raster(5, 2), group(2, true)}, 3);
    s.layers[1].blendMode = BlendMode::Multiply;
    s.layers[3].clipping = true;
    g.submit(DocumentCommand::sync(s));
    brush(g, kBlue, 40.0f);
    g.stroke(100, 100, 400, 100);
    s.activeId = 4;
    g.submit(DocumentCommand::sync(s));
    brush(g, kBlack, 30.0f);
    g.stroke(250, 40, 250, 160);  // Maske verbirgt bei x = 250
    s.activeId = 5;
    g.submit(DocumentCommand::sync(s));
    brush(g, {0.1f, 0.8f, 0.1f, 1.0f}, 20.0f);
    g.stroke(20, 100, 480, 100);  // auf Ebene 3 beschnitten
    const std::vector<uint8_t> shown = g.renderer.readCanvas(*g.device);

    // Alles nach Ebene 1 zusammenführen; danach ist sie die einzige Ebene.
    g.submit(DocumentCommand::merge({1, 2}, 1, Renderer::kFirstDocumentRecord + 3));
    g.submit(DocumentCommand::sync(stackOf({raster(1)}, 1)));
    const std::vector<uint8_t> merged = g.renderer.readCanvas(*g.device);
    ASSERT_EQ(merged.size(), shown.size());
    int worst = 0;
    for (size_t i = 0; i < merged.size(); ++i) worst = std::max(worst, std::abs(merged[i] - shown[i]));
    EXPECT_LE(worst, 1) << "Merge pixelgleich zur vorherigen Anzeige (Spec 04 §8)";
}

TEST(GpuLayers, GruppeGlaettenBehaeltIhreFuellmethode) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    LayerStack s = stackOf({raster(1), raster(3, 2), group(2, false)}, 3);
    s.layers[2].opacity = 0.5f;
    g.submit(DocumentCommand::sync(s));
    brush(g, kBlue, 40.0f);
    g.stroke(100, 100, 400, 100);
    const auto before = pixel(g, 200, 100);
    // Glätten: Kinder in die Gruppe, sie wird zur Rasterebene mit ihrer Deckkraft.
    g.submit(DocumentCommand::merge({3}, 2, 0));
    LayerStack flat = stackOf({raster(1), raster(2)}, 2);
    flat.layers[1].opacity = 0.5f;
    g.submit(DocumentCommand::sync(flat));
    const auto after = pixel(g, 200, 100);
    for (int c = 0; c < 4; ++c) EXPECT_NEAR(after[c], before[c], 1);
}

TEST(GpuLayers, ColorDropFuelltNachDerReferenzEbene) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    brush(g, kBlack, 12.0f);
    g.stroke(300, -20, 300, 540);  // Wand auf Ebene 1
    LayerStack s = stackOf({raster(1), raster(2)}, 2);
    s.layers[0].reference = true;
    g.submit(DocumentCommand::sync(s));
    g.submit(DocumentCommand::fillPreview(2, g.sx(100), g.sy(100), kRed, 0.1f));
    g.submit(DocumentCommand::fillCommit(0));
    EXPECT_EQ(layerPixel(g, 2, 100, 100)[3], 255);
    EXPECT_EQ(layerPixel(g, 2, 400, 100)[3], 0) << "die Linie der Referenz begrenzt";
    EXPECT_EQ(layerPixel(g, 1, 100, 100)[3], 0) << "die Referenz bleibt unberührt";
}

TEST(GpuLayers, ColorDropGrenzeIstWaehlbar) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    brush(g, kBlack, 12.0f);
    g.stroke(200, -20, 200, 540);  // Wand auf Ebene 1
    LayerStack s = stackOf({raster(1), raster(2), raster(3)}, 2);
    g.submit(DocumentCommand::sync(s));
    brush(g, kBlack, 12.0f);
    g.stroke(400, -20, 400, 540);  // Wand auf Ebene 2, der aktiven
    const auto filledAt = [&](atelier::FillBoundary boundary) {
        g.submit(DocumentCommand::fillPreview(3, g.sx(300), g.sy(100), kRed, 0.1f, false, {boundary, 0, false}));
        std::array<bool, 3> out{};
        for (int i = 0; i < 3; ++i) out[static_cast<size_t>(i)] = layerPixel(g, 3, 100 + i * 200, 300)[3] == 255;
        g.submit(DocumentCommand::fillCancel());
        return out;
    };
    using Filled = std::array<bool, 3>;
    EXPECT_EQ(filledAt(atelier::FillBoundary::Layer), (Filled{true, true, true})) << "Ebene 3 ist leer";
    EXPECT_EQ(filledAt(atelier::FillBoundary::Reference), (Filled{true, true, true})) << "ohne Referenz die Ebene selbst";
    EXPECT_EQ(filledAt(atelier::FillBoundary::Visible), (Filled{false, true, false})) << "beide Linien begrenzen";
    s.layers[0].reference = true;
    g.submit(DocumentCommand::sync(s));
    EXPECT_EQ(filledAt(atelier::FillBoundary::Reference), (Filled{false, true, true}));
    EXPECT_EQ(filledAt(atelier::FillBoundary::Layer), (Filled{true, true, true})) << "die Referenz zählt nicht";
    s.layers[0].visible = false;
    g.submit(DocumentCommand::sync(s));
    EXPECT_EQ(filledAt(atelier::FillBoundary::Visible), (Filled{true, true, false})) << "Ausgeblendetes begrenzt nicht";
}

TEST(GpuLayers, UmkehrenUndFuellen) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    brush(g, kRed);
    g.stroke(40, 100, 200, 100);
    g.submit(DocumentCommand::invert(1, Renderer::kFirstDocumentRecord + 5));
    const auto inv = layerPixel(g, 1, 100, 100);
    EXPECT_NEAR(inv[0], 25, 2);
    EXPECT_NEAR(inv[1], 229, 2);
    EXPECT_EQ(inv[3], 255);
    EXPECT_EQ(layerPixel(g, 1, 100, 300)[3], 0) << "Transparenz bleibt transparent";
    g.submit(DocumentCommand::swap(Renderer::kFirstDocumentRecord + 5));
    EXPECT_NEAR(layerPixel(g, 1, 100, 100)[0], 230, 2);

    g.submit(DocumentCommand::fillLayer(1, kBlue, Renderer::kFirstDocumentRecord + 6));
    EXPECT_NEAR(layerPixel(g, 1, 400, 400)[2], 230, 2);
    EXPECT_EQ(layerPixel(g, 1, 400, 400)[3], 255);
    g.submit(DocumentCommand::swap(Renderer::kFirstDocumentRecord + 6));
    EXPECT_EQ(layerPixel(g, 1, 400, 400)[3], 0) << "Rückgängig gibt die Tiles wieder frei";
}

TEST(GpuLayers, SoloUndPrivateEbenenJeNachAnsicht) {
    using View = Renderer::CanvasView;
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    brush(g, kRed, 40.0f);
    g.stroke(40, 100, 300, 100);  // Ebene 1
    LayerStack s = stackOf({raster(1), raster(2)}, 2);
    g.submit(DocumentCommand::sync(s));
    brush(g, kBlue, 40.0f);
    g.stroke(200, 100, 480, 100);  // Ebene 2 überdeckt rechts
    const auto at = [&](View view, int x, int y) {
        const std::vector<uint8_t> c = g.renderer.readCanvas(*g.device, view);
        const size_t i = (static_cast<size_t>(y) * 512 + static_cast<size_t>(x)) * 4;
        return std::array<int, 4>{c[i], c[i + 1], c[i + 2], c[i + 3]};
    };
    // Solo auf Ebene 2: angezeigt fehlt Ebene 1, der Export sieht sie.
    s.layers[0].soloHidden = true;
    g.submit(DocumentCommand::sync(s));
    EXPECT_GT(pixel(g, 100, 100)[0], 240) << "Ebene 1 ausgeblendet: weißer Hintergrund";
    EXPECT_GT(pixel(g, 100, 100)[2], 240);
    EXPECT_NEAR(at(View::Document, 100, 100)[0], 230, 2);
    EXPECT_NEAR(at(View::Document, 100, 100)[2], 25, 3);
    // Danach ist die Anzeige wieder die mit Solo.
    EXPECT_GT(pixel(g, 100, 100)[2], 240);
    // Private Ebene 2: in der Vorschau fehlt sie, im Export und in der Anzeige nicht.
    s.layers[0].soloHidden = false;
    s.layers[1].privateLayer = true;
    g.submit(DocumentCommand::sync(s));
    EXPECT_NEAR(pixel(g, 400, 100)[2], 230, 3);
    EXPECT_NEAR(at(View::Document, 400, 100)[2], 230, 3);
    EXPECT_GT(at(View::Preview, 400, 100)[0], 240) << "private Ebene fehlt im Vorschaubild";
    EXPECT_NEAR(at(View::Preview, 250, 100)[0], 230, 2) << "darunter erscheint Ebene 1";
    int w = 0;
    int h = 0;
    const std::vector<uint8_t> thumb = g.renderer.readThumbnail(*g.device, 64, w, h, View::Preview);
    const size_t i = (static_cast<size_t>(100 * 64 / 512) * static_cast<size_t>(w) + static_cast<size_t>(400 * 64 / 512)) * 4;
    EXPECT_GT(thumb[i], 240);
    EXPECT_NEAR(pixel(g, 400, 100)[2], 230, 3) << "Anzeige unverändert";
}

TEST(GpuLayers, ZwiebelhautNurInDerAnzeigeEingefaerbtUndAbgeschwaecht) {
    using View = Renderer::CanvasView;
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    brush(g, kRed, 40.0f);
    g.stroke(40, 100, 300, 100);  // Frame 1
    LayerStack s = stackOf({raster(1), raster(2)}, 2);
    g.submit(DocumentCommand::sync(s));
    brush(g, kBlue, 40.0f);
    g.stroke(40, 300, 300, 300);  // Frame 2, aktiv
    // Frame 1 ist im Dokument ausgeblendet und wird nur als grüne Zwiebelhaut zu 50 % gezeigt.
    s.layers[0].visible = false;
    s.layers[0].viewShown = true;
    s.layers[0].viewOpacity = 0.5f;
    s.layers[0].tinted = true;
    s.layers[0].tint = {0.0f, 1.0f, 0.0f};
    g.submit(DocumentCommand::sync(s));
    auto p = pixel(g, 150, 100);
    EXPECT_NEAR(p[0], 128, 3) << "halb Grün über Weiß";
    EXPECT_NEAR(p[1], 255, 2);
    EXPECT_NEAR(p[2], 128, 3);
    // Export und Vorschaubild sehen die Zwiebelhaut nicht, Frame 2 aber voll.
    const auto at = [&](View view, int x, int y) {
        const std::vector<uint8_t> c = g.renderer.readCanvas(*g.device, view);
        const size_t i = (static_cast<size_t>(y) * 512 + static_cast<size_t>(x)) * 4;
        return std::array<int, 4>{c[i], c[i + 1], c[i + 2], c[i + 3]};
    };
    EXPECT_GT(at(View::Document, 150, 100)[1], 240);
    EXPECT_GT(at(View::Document, 150, 100)[0], 240) << "Weiß statt Zwiebelhaut";
    EXPECT_GT(at(View::Preview, 150, 100)[0], 240);
    EXPECT_NEAR(at(View::Document, 150, 300)[2], 230, 3);
    // Danach wieder die Anzeige mit Zwiebelhaut.
    EXPECT_NEAR(pixel(g, 150, 100)[0], 128, 3);
    // Primärframe mischen: nur in der Anzeige halb, der Export voll.
    s.layers[1].viewOpacity = 0.5f;
    g.submit(DocumentCommand::sync(s));
    EXPECT_NEAR(pixel(g, 150, 300)[0], 140, 4) << "halb Blau über Weiß";
    EXPECT_NEAR(at(View::Document, 150, 300)[0], 25, 3);
    // Eine eingefärbte Gruppe färbt ihren ganzen Inhalt.
    LayerStack grouped = stackOf({raster(1, 3), group(3, true), raster(2)}, 2);
    grouped.layers[1].visible = false;
    grouped.layers[0].visible = false;
    grouped.layers[0].viewShown = true;
    grouped.layers[1].viewShown = true;
    grouped.layers[1].tinted = true;
    grouped.layers[1].tint = {1.0f, 0.0f, 1.0f};
    g.submit(DocumentCommand::sync(grouped));
    p = pixel(g, 150, 100);
    EXPECT_NEAR(p[0], 255, 2);
    EXPECT_LT(p[1], 3);
    EXPECT_NEAR(p[2], 255, 2);
}
