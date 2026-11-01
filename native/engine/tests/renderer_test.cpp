#include <gtest/gtest.h>

#include <algorithm>
#include <string>
#include <vector>

#include "atelier/renderer.h"
#include "fake_device.h"

using atelier::InputPhase;
using atelier::InputSample;
using atelier::Renderer;
using atelier::SurfaceSize;
using atelier::ToolType;
using atelier::rhi::Rect;
using atelier::testing::CallLog;
using atelier::testing::FakeDevice;

namespace {

// Texturindizes in der Erzeugungsreihenfolge von Renderer::init.
constexpr int kPaper = 0;
constexpr int kLayer = 1;
constexpr int kStroke = 2;
const std::string kLayerTarget = std::to_string(kLayer);
const std::string kStrokeTarget = std::to_string(kStroke);

constexpr SurfaceSize kSurface{1000, 600};

InputSample sample(InputPhase phase, float x, float y, float pressure = 1.0f, int pointer = 0,
                   ToolType tool = ToolType::Stylus) {
    InputSample s;
    s.phase = phase;
    s.x = x;
    s.y = y;
    s.pressure = pressure;
    s.pointerId = pointer;
    s.tool = tool;
    return s;
}

/// Renderer mit initialisiertem Attrappen-Gerät.
struct Fixture {
    CallLog log;
    FakeDevice device{&log};
    Renderer renderer;

    Fixture() { renderer.init(device); }
    ~Fixture() { renderer.release(nullptr); }

    void input(std::initializer_list<InputSample> samples) {
        std::vector<InputSample> v(samples);
        renderer.applyInput(v.data(), v.size(), kSurface);
    }
    size_t layerQuads() const {
        return static_cast<size_t>(std::count(device.quadTargets.begin(), device.quadTargets.end(), kLayerTarget));
    }
};

}  // namespace

TEST(Renderer, InitLegtPapierEbeneUndStrichPufferAn) {
    Fixture f;
    ASSERT_EQ(f.device.textureDescs.size(), 3u);
    EXPECT_EQ(f.device.textureDescs[kPaper].width, 1);
    for (int i : {kLayer, kStroke}) {
        EXPECT_EQ(f.device.textureDescs[i].width, atelier::kDefaultCanvasSize.width);
        EXPECT_EQ(f.device.textureDescs[i].height, atelier::kDefaultCanvasSize.height);
        EXPECT_TRUE(f.device.textureDescs[i].renderTarget);
    }
    EXPECT_EQ(f.log.count("createTexture(empty)"), 2u);  // Ebene und Strich-Puffer: kein Upload von Nullen
}

TEST(Renderer, ErsterFrameLeertDieNeueEbeneAufDerGpu) {
    Fixture f;
    f.renderer.renderFrame(f.device, kSurface);
    f.renderer.renderFrame(f.device, kSurface);
    const auto entries = f.log.entries();
    EXPECT_EQ(std::count(entries.begin(), entries.end(), "target:" + kLayerTarget), 1);  // nur einmal
    const auto target = std::find(entries.begin(), entries.end(), "target:" + kLayerTarget);
    ASSERT_NE(target, entries.end());
    EXPECT_EQ(*(target + 1), "clear");
    EXPECT_EQ(f.device.lastClear, atelier::kWorkspaceColor);
}

TEST(Renderer, NieGeleerteEbeneWirdNichtGesichert) {
    CallLog log;
    Renderer renderer;
    FakeDevice device(&log);
    renderer.init(device);
    renderer.release(&device);  // vor dem ersten Frame: Ebene enthält undefinierten Speicher
    EXPECT_EQ(log.count("read"), 0u);
    renderer.init(device);
    EXPECT_EQ(log.count("createTexture(empty)"), 4u);  // wieder leer angelegt
    renderer.release(nullptr);
}

TEST(Renderer, LeinwandWirdEingepasstUndZentriert) {
    const auto layout = Renderer::fitCanvas(atelier::kDefaultCanvasSize, {1000, 600});
    const float side = 600.0f - 2 * Renderer::kCanvasMargin;
    EXPECT_FLOAT_EQ(layout.scale, side / atelier::kDefaultCanvasSize.width);
    EXPECT_EQ(layout.screenRect, (Rect{(1000.0f - side) / 2, Renderer::kCanvasMargin, side, side}));

    const auto p = layout.toCanvas(layout.screenRect.x + side / 2, layout.screenRect.y, 0.4f);
    EXPECT_FLOAT_EQ(p.x, atelier::kDefaultCanvasSize.width / 2.0f);
    EXPECT_FLOAT_EQ(p.y, 0.0f);
    EXPECT_FLOAT_EQ(p.pressure, 0.4f);
}

TEST(Renderer, FrameOhneEingabeZeigtPapierUndEbene) {
    Fixture f;
    f.renderer.renderFrame(f.device, kSurface);
    EXPECT_EQ(f.device.lastClear, atelier::kWorkspaceColor);
    EXPECT_EQ(f.device.quadSources, (std::vector<int>{kPaper, kLayer}));
    EXPECT_EQ(f.device.quads[0], Renderer::fitCanvas(atelier::kDefaultCanvasSize, kSurface).screenRect);
    EXPECT_EQ(f.log.entries().back(), "end");
    EXPECT_TRUE(f.device.drawnDabs.empty());
}

TEST(Renderer, StrichLandetImPufferUndBeimAbsetzenInDerEbene) {
    Fixture f;
    const auto layout = Renderer::fitCanvas(atelier::kDefaultCanvasSize, kSurface);
    const float x0 = layout.screenRect.x + 10;
    const float y0 = layout.screenRect.y + 10;
    f.input({sample(InputPhase::Down, x0, y0), sample(InputPhase::Move, x0 + 50, y0)});
    EXPECT_GT(f.renderer.pendingDabCount(), 1u);

    f.renderer.renderFrame(f.device, kSurface);
    EXPECT_EQ(f.renderer.pendingDabCount(), 0u);
    ASSERT_FALSE(f.device.drawnDabs.empty());
    EXPECT_TRUE(std::all_of(f.device.dabTargets.begin(), f.device.dabTargets.end(),
                            [](const std::string& t) { return t == kStrokeTarget; }));
    // Erster Dab in Leinwandkoordinaten am Startpunkt.
    const auto start = layout.toCanvas(x0, y0, 1.0f);
    EXPECT_NEAR(f.device.drawnDabs[0].x, start.x, 1e-3f);
    EXPECT_NEAR(f.device.drawnDabs[0].y, start.y, 1e-3f);
    // Laufender Strich wird über der Ebene angezeigt, aber noch nicht übernommen.
    EXPECT_EQ(f.device.quadSources, (std::vector<int>{kPaper, kLayer, kStroke}));
    EXPECT_EQ(f.layerQuads(), 0u);

    f.input({sample(InputPhase::Up, x0 + 60, y0)});
    f.renderer.renderFrame(f.device, kSurface);
    ASSERT_EQ(f.layerQuads(), 1u);  // Commit: Strich-Puffer in die Ebene
    const auto it = std::find(f.device.quadTargets.begin(), f.device.quadTargets.end(), kLayerTarget);
    EXPECT_EQ(f.device.quadSources[static_cast<size_t>(it - f.device.quadTargets.begin())], kStroke);
    // Danach nur noch Papier und Ebene auf dem Bildschirm.
    EXPECT_EQ(std::vector<int>(f.device.quadSources.end() - 2, f.device.quadSources.end()),
              (std::vector<int>{kPaper, kLayer}));
    EXPECT_FALSE(f.renderer.strokeActive());
}

TEST(Renderer, StrichBeginntMitGeleertemPuffer) {
    Fixture f;
    f.input({sample(InputPhase::Down, 100, 100)});
    f.renderer.renderFrame(f.device, kSurface);
    const auto entries = f.log.entries();
    const auto target = std::find(entries.begin(), entries.end(), "target:" + kStrokeTarget);
    ASSERT_NE(target, entries.end());
    EXPECT_EQ(*(target + 1), "clear");
}

TEST(Renderer, CancelVerwirftDenStrichOhneSpur) {
    Fixture f;
    f.input({sample(InputPhase::Down, 100, 100), sample(InputPhase::Move, 200, 100),
             sample(InputPhase::Cancel, 200, 100)});
    f.renderer.renderFrame(f.device, kSurface);
    EXPECT_EQ(f.layerQuads(), 0u);
    EXPECT_EQ(f.device.quadSources, (std::vector<int>{kPaper, kLayer}));  // kein Strich-Puffer sichtbar
    EXPECT_FALSE(f.renderer.strokeActive());
}

TEST(Renderer, ZweiStricheInEinemFrameWerdenNacheinanderUebernommen) {
    Fixture f;
    f.renderer.renderFrame(f.device, kSurface);  // erster Frame leert die Ebene; hier nur die Striche prüfen
    f.log.clear();
    f.input({sample(InputPhase::Down, 100, 100), sample(InputPhase::Up, 150, 100),
             sample(InputPhase::Down, 100, 200), sample(InputPhase::Up, 150, 200)});
    f.renderer.renderFrame(f.device, kSurface);
    EXPECT_EQ(f.layerQuads(), 2u);

    // Reihenfolge: Puffer leeren, Dabs, übernehmen – zweimal.
    std::vector<std::string> gpu;
    for (const auto& e : f.log.entries()) {
        if (e == "clear" || e == "dabs" || e == "quad" || e.rfind("target:", 0) == 0) gpu.push_back(e);
    }
    const std::vector<std::string> stroke{"target:" + kStrokeTarget, "clear", "target:" + kStrokeTarget, "dabs",
                                          "target:" + kLayerTarget, "quad"};
    ASSERT_GE(gpu.size(), 2 * stroke.size());
    EXPECT_EQ(std::vector<std::string>(gpu.begin(), gpu.begin() + 6), stroke);
    EXPECT_EQ(std::vector<std::string>(gpu.begin() + 6, gpu.begin() + 12), stroke);
}

TEST(Renderer, WeitererZeigerUndRadiererMalenNicht) {
    Fixture f;
    f.input({sample(InputPhase::Down, 100, 100, 1.0f, /* pointer = */ 0),
             sample(InputPhase::Down, 300, 300, 1.0f, /* pointer = */ 1),
             sample(InputPhase::Move, 400, 300, 1.0f, /* pointer = */ 1),
             sample(InputPhase::Up, 400, 300, 1.0f, /* pointer = */ 1)});
    EXPECT_EQ(f.renderer.pendingDabCount(), 1u);  // nur der Startdab von Zeiger 0
    EXPECT_TRUE(f.renderer.strokeActive());
    f.input({sample(InputPhase::Up, 100, 100)});
    EXPECT_FALSE(f.renderer.strokeActive());

    Fixture eraser;
    eraser.input({sample(InputPhase::Down, 100, 100, 1.0f, 0, ToolType::Eraser)});
    EXPECT_EQ(eraser.renderer.pendingDabCount(), 0u);
    EXPECT_FALSE(eraser.renderer.strokeActive());
}

TEST(Renderer, DruckBestimmtDabGroesse) {
    Fixture f;
    f.input({sample(InputPhase::Down, 100, 100, 0.0f)});
    f.input({sample(InputPhase::Up, 100, 100, 0.0f), sample(InputPhase::Down, 200, 100, 1.0f)});
    f.renderer.renderFrame(f.device, kSurface);
    ASSERT_EQ(f.device.drawnDabs.size(), 2u);
    const atelier::StrokeBuilder reference(f.renderer.brush());
    EXPECT_FLOAT_EQ(f.device.drawnDabs[0].radius, reference.diameterFor(0.0f) / 2);
    EXPECT_FLOAT_EQ(f.device.drawnDabs[1].radius, reference.diameterFor(1.0f) / 2);
}

TEST(Renderer, DruckNullBeimAbhebenVerjuengtDasStrichendeNicht) {
    Fixture f;
    f.input({sample(InputPhase::Down, 100, 100, 0.8f), sample(InputPhase::Move, 150, 100, 0.8f),
             sample(InputPhase::Up, 200, 100, /* pressure = */ 0.0f)});
    f.renderer.renderFrame(f.device, kSurface);
    const atelier::StrokeBuilder reference(f.renderer.brush());
    ASSERT_FALSE(f.device.drawnDabs.empty());
    EXPECT_FLOAT_EQ(f.device.drawnDabs.back().radius, reference.diameterFor(0.8f) / 2);
}

TEST(Renderer, UebersprungenerFrameBehaeltAusstehendeDabs) {
    CallLog log;
    FakeDevice failing(&log, /* beginSucceeds = */ false);
    Renderer renderer;
    renderer.init(failing);
    const InputSample down = sample(InputPhase::Down, 100, 100);
    renderer.applyInput(&down, 1, kSurface);

    EXPECT_TRUE(renderer.renderFrame(failing, kSurface).isEmpty());
    EXPECT_EQ(renderer.pendingDabCount(), 1u);
    EXPECT_TRUE(failing.drawnDabs.empty());
    renderer.release(nullptr);
}

TEST(Renderer, HoverZeigtPinselcursorAufDemBildschirm) {
    Fixture f;
    f.input({sample(InputPhase::Hover, 321, 123, 0.0f)});
    f.renderer.renderFrame(f.device, kSurface);
    ASSERT_EQ(f.device.drawnDabs.size(), 1u);
    EXPECT_EQ(f.device.dabTargets[0], "surface");
    EXPECT_FLOAT_EQ(f.device.drawnDabs[0].x, 321);
    const float scale = Renderer::fitCanvas(atelier::kDefaultCanvasSize, kSurface).scale;
    EXPECT_FLOAT_EQ(f.device.drawnDabs[0].radius, f.renderer.brush().maxDiameter / 2 * scale);

    f.input({sample(InputPhase::HoverExit, 321, 123, 0.0f)});
    f.renderer.renderFrame(f.device, kSurface);
    EXPECT_EQ(f.device.drawnDabs.size(), 1u);
}

TEST(Renderer, EbeneUeberstehtGeraetewechsel) {
    CallLog log;
    Renderer renderer;
    {
        FakeDevice first(&log);
        first.readValue = 0x42;
        renderer.init(first);
        renderer.renderFrame(first, kSurface);  // leert die Ebene
        renderer.release(&first);               // liest sie zurück
        EXPECT_EQ(log.count("read"), 1u);
    }
    FakeDevice second(&log);
    renderer.init(second);
    EXPECT_EQ(second.firstBytes[kLayer], 0x42u);  // gesicherter Inhalt wieder hochgeladen
    renderer.release(nullptr);
}

TEST(Renderer, GeraetewechselVerwirftLaufendenStrich) {
    Fixture f;
    f.input({sample(InputPhase::Down, 100, 100)});
    f.renderer.release(&f.device);
    EXPECT_FALSE(f.renderer.strokeActive());
    EXPECT_EQ(f.renderer.pendingDabCount(), 0u);
    f.renderer.init(f.device);
    f.input({sample(InputPhase::Move, 200, 100)});  // gehört zu keinem Strich mehr
    EXPECT_EQ(f.renderer.pendingDabCount(), 0u);
}

TEST(Renderer, LeereGroesseStartetKeinenFrame) {
    Fixture f;
    EXPECT_TRUE(f.renderer.renderFrame(f.device, {0, 100}).isEmpty());
    EXPECT_EQ(f.log.count("begin"), 0u);
}

TEST(Renderer, LayoutFolgtDemTatsaechlichenPuffer) {
    Fixture f;
    f.device.staleFrames = 1;
    f.device.staleSize = {1000, 600};  // Puffer noch im Querformat, gemeldet ist Hochformat
    EXPECT_EQ(f.renderer.renderFrame(f.device, {600, 1000}), (SurfaceSize{1000, 600}));
    EXPECT_EQ(f.device.quads.back(), Renderer::fitCanvas(atelier::kDefaultCanvasSize, {1000, 600}).screenRect);
    EXPECT_EQ(f.renderer.renderFrame(f.device, {600, 1000}), (SurfaceSize{600, 1000}));
    EXPECT_EQ(f.device.quads.back(), Renderer::fitCanvas(atelier::kDefaultCanvasSize, {600, 1000}).screenRect);
}
