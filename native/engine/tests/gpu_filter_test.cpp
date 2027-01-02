// Filterebenen (Spec 13 §5.2): das Bild muss der fest angewendeten Anpassung entsprechen (±1/255).

#include <gtest/gtest.h>

#include <algorithm>
#include <array>
#include <chrono>
#include <cmath>
#include <cstdlib>
#include <utility>
#include <vector>

#include "gpu_fixture.h"

using atelier::AdjustKind;
using atelier::AdjustParams;
using atelier::BlendMode;
using atelier::BrushParams;
using atelier::DocumentCommand;
using atelier::InputPhase;
using atelier::LayerDesc;
using atelier::LayerKind;
using atelier::LayerStack;
using atelier::Renderer;
using atelier::testing::gpuSample;
using atelier::testing::GpuRenderer;
using atelier::testing::kGpuSurface;

namespace {

using Pixels = std::vector<uint8_t>;
constexpr size_t kSide = 512;
constexpr uint64_t kRecord = Renderer::kFirstDocumentRecord + 1;

AdjustParams params(AdjustKind kind, std::vector<float> values, std::vector<float> lut = {}) {
    AdjustParams p;
    p.kind = kind;
    std::copy(values.begin(), values.end(), p.v);
    p.lut = std::move(lut);
    return p;
}

/// Je Art kräftige, unsymmetrische Werte.
std::vector<AdjustParams> allFilters() {
    std::vector<float> curves(4 * 256), gradient(3 * 256);
    for (size_t i = 0; i < 256; ++i) {
        const float x = static_cast<float>(i) / 255.0f;
        curves[i] = x * x * (3.0f - 2.0f * x);
        curves[256 + i] = std::sqrt(x);
        curves[512 + i] = x;
        curves[768 + i] = 1.0f - x;
        gradient[i * 3] = x;
        gradient[i * 3 + 1] = 0.2f + 0.5f * x;
        gradient[i * 3 + 2] = 1.0f - x;
    }
    return {params(AdjustKind::HueSaturationBrightness, {70, 0.4f, -0.2f}),
            params(AdjustKind::HueSaturationBrightness, {-150, -0.6f, 0.3f}),
            params(AdjustKind::ColorBalance, {0.6f, -0.3f, 0.2f, -0.5f, 0.7f, 0.1f, 0.3f, 0.2f, -0.8f}),
            params(AdjustKind::Curves, {}, curves), params(AdjustKind::GradientMap, {0.7f}, gradient)};
}

/// Farbverlauf über die ganze Leinwand; die Deckung nimmt nach unten ab (premultiplied).
Pixels picture() {
    Pixels out(kSide * kSide * 4);
    for (size_t y = 0; y < kSide; ++y) {
        for (size_t x = 0; x < kSide; ++x) {
            const float a = y < 300 ? 1.0f : 1.0f - static_cast<float>(y - 300) / 212.0f;
            const float c[3] = {static_cast<float>(x) / 511.0f, static_cast<float>(y % 128) / 127.0f,
                                static_cast<float>((x * 7 + y * 3) % 256) / 255.0f};
            const size_t i = (y * kSide + x) * 4;
            const float alpha = std::round(a * 255.0f);
            for (size_t k = 0; k < 3; ++k) out[i + k] = static_cast<uint8_t>(std::round(c[k] * alpha));
            out[i + 3] = static_cast<uint8_t>(alpha);
        }
    }
    return out;
}

Pixels solid(int r, int g, int b, int a) {
    Pixels out(kSide * kSide * 4);
    for (size_t i = 0; i < out.size(); i += 4) {
        out[i] = static_cast<uint8_t>(r);
        out[i + 1] = static_cast<uint8_t>(g);
        out[i + 2] = static_cast<uint8_t>(b);
        out[i + 3] = static_cast<uint8_t>(a);
    }
    return out;
}

LayerDesc raster(int64_t id, int64_t parent = 0) {
    LayerDesc d;
    d.id = id;
    d.parent = parent;
    return d;
}

LayerDesc filter(int64_t id, const AdjustParams& p, int64_t parent = 0) {
    LayerDesc d = raster(id, parent);
    d.kind = LayerKind::Filter;
    d.filter = std::make_shared<const AdjustParams>(p);
    return d;
}

LayerDesc other(int64_t id, LayerKind kind, int64_t parent = 0) {
    LayerDesc d = raster(id, parent);
    d.kind = kind;
    d.passThrough = kind == LayerKind::Group;
    return d;
}

LayerStack stackOf(std::vector<LayerDesc> layers, int64_t active = 1, bool background = false) {
    LayerStack s = LayerStack::initial();
    s.layers = std::move(layers);
    s.activeId = active;
    s.backgroundVisible = background;
    return s;
}

void show(GpuRenderer& g, LayerStack stack) { g.submit(DocumentCommand::sync(std::move(stack))); }

/// Ebene 1 fest anpassen.
void apply(GpuRenderer& g, const AdjustParams& p) {
    DocumentCommand begin = DocumentCommand::adjustCommand(DocumentCommand::Type::AdjustBegin);
    begin.target = 1;
    g.submit(begin);
    DocumentCommand set = DocumentCommand::adjustCommand(DocumentCommand::Type::AdjustSet);
    set.adjust = std::make_shared<const AdjustParams>(p);
    g.submit(set);
    DocumentCommand commit = DocumentCommand::adjustCommand(DocumentCommand::Type::AdjustCommit);
    commit.record = kRecord;
    g.submit(commit);
}

int largestDifference(const Pixels& a, const Pixels& b) {
    if (a.size() != b.size() || a.empty()) return 999;
    int most = 0;
    for (size_t i = 0; i < a.size(); ++i) most = std::max(most, std::abs(static_cast<int>(a[i]) - static_cast<int>(b[i])));
    return most;
}

std::array<int, 4> at(const Pixels& p, size_t x, size_t y) {
    const size_t i = (y * kSide + x) * 4;
    return {p[i], p[i + 1], p[i + 2], p[i + 3]};
}

Pixels canvas(GpuRenderer& g) { return g.renderer.readCanvas(*g.device); }

void brush(GpuRenderer& g, atelier::rhi::Color color, float diameter) {
    BrushParams b;
    b.maxDiameter = diameter;
    b.setMinDiameterRatio(1.0f);
    b.hardness = 1.0f;
    b.color = color;
    g.renderer.setBrush(b);
}

}  // namespace

TEST(GpuFilter, BildGleichDerFestAngewendetenAnpassung) {
    for (const bool deep : {false, true}) {
        for (const AdjustParams& p : allFilters()) {
            SCOPED_TRACE(testing::Message() << "Filter " << static_cast<int>(p.kind) << (deep ? ", 16 Bit" : ", 8 Bit"));
            GpuRenderer g(deep);
            ASSERT_TRUE(g.device);
            if (deep && !g.renderer.deepColor()) GTEST_SKIP() << "Gerät ohne Halbfloat-Zeichenziele";
            g.submit(DocumentCommand::placeImage(1, picture()));
            show(g, stackOf({raster(1)}));
            const Pixels before = canvas(g);
            show(g, stackOf({raster(1), filter(2, p)}));
            const Pixels filtered = canvas(g);
            show(g, stackOf({raster(1)}));
            EXPECT_EQ(canvas(g), before) << "ohne Filterebene wie vorher";
            apply(g, p);
            EXPECT_LE(largestDifference(filtered, canvas(g)), 1);
            EXPECT_GT(largestDifference(filtered, before), 30) << "wirkt überhaupt";
        }
    }
}

TEST(GpuFilter, AndereWerteSichtbarkeitUndUnbekannterFilter) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    g.submit(DocumentCommand::placeImage(1, picture()));
    show(g, stackOf({raster(1)}));
    const Pixels before = canvas(g);
    const auto filters = allFilters();
    show(g, stackOf({raster(1), filter(2, filters[0])}));
    const Pixels first = canvas(g);
    show(g, stackOf({raster(1), filter(2, filters[1])}));
    EXPECT_GT(largestDifference(canvas(g), first), 30) << "neue Werte zeichnen neu";
    LayerDesc hidden = filter(2, filters[0]);
    hidden.visible = false;
    show(g, stackOf({raster(1), hidden}));
    EXPECT_EQ(canvas(g), before);
    LayerDesc unknown = filter(2, filters[0]);
    unknown.filter = nullptr;
    show(g, stackOf({raster(1), unknown}));
    EXPECT_EQ(canvas(g), before) << "unbekannt: ohne Wirkung";
    show(g, stackOf({raster(1), filter(2, params(AdjustKind::GaussianBlur, {20}))}));
    EXPECT_EQ(canvas(g), before) << "keine Farbanpassung: ohne Wirkung";
    show(g, stackOf({raster(1), filter(2, filters[0])}));
    EXPECT_EQ(canvas(g), first);
}

TEST(GpuFilter, DeckkraftFuellmethodeUndMaske) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    const AdjustParams invert = [] {
        std::vector<float> lut(4 * 256);
        for (size_t i = 0; i < lut.size(); ++i) {
            const float x = static_cast<float>(i % 256) / 255.0f;
            lut[i] = i < 256 ? 1.0f - x : x;
        }
        return params(AdjustKind::Curves, {}, lut);
    }();
    g.submit(DocumentCommand::placeImage(1, solid(200, 100, 50, 255)));
    LayerDesc half = filter(2, invert);
    half.opacity = 0.5f;
    show(g, stackOf({raster(1), half}));
    auto p = at(canvas(g), 50, 50);
    EXPECT_NEAR(p[0], 128, 1);  // (200 + 55) / 2
    EXPECT_NEAR(p[1], 128, 1);  // (100 + 155) / 2
    LayerDesc multiply = filter(2, invert);
    multiply.blendMode = BlendMode::Multiply;
    show(g, stackOf({raster(1), multiply}));
    p = at(canvas(g), 50, 50);
    EXPECT_NEAR(p[0], 200 * 55 / 255, 1);
    EXPECT_NEAR(p[2], 50 * 205 / 255, 1);
    // Maske: links schwarz (verborgen), auch während der Strich darauf noch läuft.
    show(g, stackOf({raster(1), filter(2, invert), other(3, LayerKind::Mask, 2)}, 3));
    EXPECT_NEAR(at(canvas(g), 100, 100)[0], 55, 1);
    brush(g, {0, 0, 0, 1}, 60.0f);
    const atelier::InputSample start[] = {gpuSample(InputPhase::Down, g.sx(60), g.sy(100)),
                                          gpuSample(InputPhase::Move, g.sx(140), g.sy(100))};
    g.renderer.applyInput(start, 2, kGpuSurface);
    g.renderer.renderFrame(*g.device, kGpuSurface);
    const atelier::InputSample end[] = {gpuSample(InputPhase::Up, g.sx(140), g.sy(100))};
    g.renderer.applyInput(end, 1, kGpuSurface);
    g.renderer.renderFrame(*g.device, kGpuSurface);
    EXPECT_NEAR(at(canvas(g), 100, 100)[0], 200, 1) << "verborgen: das Bild darunter";
    EXPECT_NEAR(at(canvas(g), 100, 300)[0], 55, 1);
}

TEST(GpuFilter, InEinerGruppeNurAufDerenInhalt) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    const AdjustParams dark = params(AdjustKind::HueSaturationBrightness, {0, 0, -1});
    show(g, stackOf({raster(1), raster(2, 4), filter(3, dark, 4), other(4, LayerKind::Group)}, 1));
    g.submit(DocumentCommand::placeImage(1, solid(200, 100, 50, 255)));
    Pixels inner = solid(0, 200, 0, 255);
    std::fill(inner.begin() + static_cast<std::ptrdiff_t>(inner.size() / 2), inner.end(), uint8_t{0});  // untere Hälfte leer
    g.submit(DocumentCommand::placeImage(2, inner));
    const Pixels image = canvas(g);
    EXPECT_EQ(at(image, 50, 50), (std::array<int, 4>{0, 0, 0, 255})) << "Inhalt der Gruppe schwarz";
    EXPECT_EQ(at(image, 50, 400), (std::array<int, 4>{200, 100, 50, 255})) << "darunter unberührt, trotz Durchreichen";
}

TEST(GpuFilter, AlsClippingEbeneNurAufDieBasis) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    const AdjustParams p = allFilters()[0];
    LayerDesc clip = filter(3, p);
    clip.clipping = true;
    LayerDesc base = raster(2);
    base.opacity = 0.6f;
    base.blendMode = BlendMode::Multiply;
    show(g, stackOf({raster(1), base, clip}));
    g.submit(DocumentCommand::placeImage(1, solid(200, 220, 240, 255)));
    Pixels inner = solid(90, 30, 60, 128);
    std::fill(inner.begin() + static_cast<std::ptrdiff_t>(inner.size() / 2), inner.end(), uint8_t{0});
    g.submit(DocumentCommand::placeImage(2, inner));
    const Pixels clipped = canvas(g);
    EXPECT_EQ(at(clipped, 50, 400), (std::array<int, 4>{200, 220, 240, 255})) << "nur die Basis";
    const Pixels exported = g.renderer.readFiltered(*g.device, 2);
    // Zum Vergleich: dieselben Pixel fest angepasst.
    g.submit(DocumentCommand::placeImage(1, inner));
    apply(g, p);
    const Pixels fixed = g.renderer.readLayer(*g.device, 1);
    EXPECT_LE(largestDifference(exported, fixed), 1) << "Ausgabe für Formate ohne Filterebenen";
    g.submit(DocumentCommand::placeImage(1, solid(200, 220, 240, 255)));
    g.submit(DocumentCommand::placeImage(2, fixed));
    show(g, stackOf({raster(1), base}));
    EXPECT_LE(largestDifference(clipped, canvas(g)), 1);
}

TEST(GpuFilter, MalenDarunterZeigtDasselbeWieNachher) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    const AdjustParams p = allFilters()[0];
    show(g, stackOf({raster(1), filter(2, p), raster(3)}, 1, true));
    brush(g, {0.8f, 0.3f, 0.1f, 1}, 40.0f);
    const atelier::InputSample start[] = {gpuSample(InputPhase::Down, g.sx(60), g.sy(100)),
                                          gpuSample(InputPhase::Move, g.sx(160), g.sy(100)),
                                          gpuSample(InputPhase::Move, g.sx(260), g.sy(100)),
                                          gpuSample(InputPhase::Move, g.sx(360), g.sy(100)),
                                          gpuSample(InputPhase::Move, g.sx(440), g.sy(100))};
    g.renderer.applyInput(start, 5, kGpuSurface);
    g.renderer.renderFrame(*g.device, kGpuSurface);
    const Pixels live = canvas(g);
    const atelier::InputSample end[] = {gpuSample(InputPhase::Up, g.sx(440), g.sy(100))};
    g.renderer.applyInput(end, 1, kGpuSurface);
    g.renderer.renderFrame(*g.device, kGpuSurface);
    const Pixels done = canvas(g);
    EXPECT_NEAR(at(done, 200, 400)[0], 204, 1) << "leere Fläche: der weiße Hintergrund, um 20 % dunkler";
    EXPECT_LT(at(done, 200, 100)[0], 150) << "gefilterte Strichfarbe";
    EXPECT_LE(std::abs(at(live, 200, 100)[0] - at(done, 200, 100)[0]), 1);
    // Die Ebene selbst behält die gemalte Farbe.
    EXPECT_NEAR(at(g.renderer.readLayer(*g.device, 1), 200, 100)[0], 204, 1);
    EXPECT_GT(std::abs(at(done, 200, 100)[0] - 204), 20);
}

TEST(GpuFilter, ZusammenfuehrenBacktEinUndAusgeblendeteWirkenNicht) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    const AdjustParams p = allFilters()[3];
    g.submit(DocumentCommand::placeImage(1, picture()));
    show(g, stackOf({raster(1)}));
    const Pixels before = canvas(g);
    show(g, stackOf({raster(1), filter(2, p)}));
    const Pixels shown = canvas(g);
    g.submit(DocumentCommand::merge({1, 2}, 1, kRecord));
    show(g, stackOf({raster(1)}));
    EXPECT_LE(largestDifference(canvas(g), shown), 1);
    g.submit(DocumentCommand::swap(kRecord));
    EXPECT_EQ(canvas(g), before);
    LayerDesc hidden = filter(2, p);
    hidden.visible = false;
    show(g, stackOf({raster(1), hidden}));
    g.submit(DocumentCommand::merge({1, 2}, 1, kRecord + 1));
    show(g, stackOf({raster(1)}));
    EXPECT_EQ(canvas(g), before);
}

TEST(GpuFilter, RasterisierenLegtDasSichtbareErgebnisAb) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    LayerDesc f = filter(2, allFilters()[2]);
    f.opacity = 0.7f;
    g.submit(DocumentCommand::placeImage(1, picture()));
    show(g, stackOf({raster(1), f}, 1, true));
    const Pixels shown = canvas(g);
    EXPECT_EQ(g.renderer.readFiltered(*g.device, 2), shown);
    g.submit(DocumentCommand::rasterizeFilter(2, kRecord));
    show(g, stackOf({raster(1), raster(2)}, 2, true));
    EXPECT_EQ(canvas(g), shown);
    EXPECT_EQ(g.renderer.readLayer(*g.device, 2), shown);
    // Rückgängig: wieder Filterebene, ohne Pixel.
    show(g, stackOf({raster(1), f}, 1, true));
    g.submit(DocumentCommand::swap(kRecord));
    EXPECT_EQ(canvas(g), shown);
    EXPECT_FALSE(atelier::testing::anyInk(g.renderer.readLayer(*g.device, 2)));
}

TEST(GpuFilter, NachGeraeteverlustWiederDa) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    g.submit(DocumentCommand::placeImage(1, picture()));
    show(g, stackOf({raster(1), filter(2, allFilters()[4])}));
    const Pixels before = canvas(g);
    g.renderer.release(g.device.get());
    g.renderer.init(*g.device);
    EXPECT_EQ(canvas(g), before);
}

// Latenzbudget (Spec 10 §2): ein Filter über der bemalten Ebene darf nur die berührten Tiles neu rechnen lassen.
TEST(GpuFilter, MalenDarunterRechnetNurDieBeruehrtenTiles) {
    const auto measure = [](bool filtered, size_t& tiles) {
        GpuRenderer g;
        if (!g.device) return 0.0;
        g.submit(DocumentCommand::placeImage(1, picture()));
        std::vector<LayerDesc> layers = {raster(1)};
        if (filtered) layers.push_back(filter(2, allFilters()[0]));
        show(g, stackOf(layers, 1, true));
        canvas(g);
        brush(g, {0.8f, 0.3f, 0.1f, 1}, 20.0f);
        const size_t before = g.renderer.finalTilesComposed();
        const auto started = std::chrono::steady_clock::now();
        constexpr int kFrames = 60;
        for (int i = 0; i <= kFrames; ++i) {
            const auto phase = i == 0 ? InputPhase::Down : i == kFrames ? InputPhase::Up : InputPhase::Move;
            const atelier::InputSample s[] = {gpuSample(phase, g.sx(20.0f + 2.0f * static_cast<float>(i)), g.sy(100))};
            g.renderer.applyInput(s, 1, kGpuSurface);
            g.renderer.renderFrame(*g.device, kGpuSurface);
        }
        canvas(g);  // wartet auf die GPU
        const std::chrono::duration<double, std::milli> spent = std::chrono::steady_clock::now() - started;
        tiles = g.renderer.finalTilesComposed() - before;
        return spent.count() / kFrames;
    };
    size_t plainTiles = 0, filteredTiles = 0;
    const double plain = measure(false, plainTiles);
    const double filtered = measure(true, filteredTiles);
    GTEST_LOG_(INFO) << "je Frame ohne Filter " << plain << " ms, mit Filter " << filtered << " ms";
    EXPECT_GT(plainTiles, 0u);
    EXPECT_EQ(filteredTiles, plainTiles);
}
