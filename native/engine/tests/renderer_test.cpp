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
using atelier::TileAtlas;
using atelier::ToolType;
using atelier::rhi::Rect;
using atelier::testing::CallLog;
using atelier::testing::FakeDevice;

namespace {

// Texturindizes in der Erzeugungsreihenfolge von Renderer::init; Atlasseiten folgen bei Bedarf.
constexpr int kPaper = 0;
constexpr int kStroke = 1;
constexpr int kChecker = 2;
constexpr size_t kInitTextures = 3;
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

    /// Bildschirmposition eines Leinwandpunkts.
    float sx(float canvasX) const { return renderer.layoutFor(kSurface).screenRect.x + canvasX * scale(); }
    float sy(float canvasY) const { return renderer.layoutFor(kSurface).screenRect.y + canvasY * scale(); }
    float scale() const { return renderer.layoutFor(kSurface).scale; }

    /// Strich in Leinwandkoordinaten, abgesetzt und gezeichnet.
    void stroke(float x0, float y0, float x1, float y1) {
        input({sample(InputPhase::Down, sx(x0), sy(y0)), sample(InputPhase::Move, sx(x1), sy(y1)),
               sample(InputPhase::Up, sx(x1), sy(y1))});
        renderer.renderFrame(device, kSurface);
    }

    /// Übernahmen: Rechtecke aus dem Strich-Puffer in eine Atlasseite.
    size_t commitQuads() const {
        size_t n = 0;
        for (size_t i = 0; i < device.quadSources.size(); ++i) {
            if (device.quadSources[i] == kStroke && device.quadTargets[i] != "surface") ++n;
        }
        return n;
    }

    /// Quelltexturen der Rechtecke im zuletzt gezeichneten Frame auf dem Bildschirm.
    std::vector<int> lastScreenSources() const {
        std::vector<int> sources;
        size_t quad = 0;
        for (const auto& e : log.entries()) {
            if (e == "begin") sources.clear();  // neuer Frame
            if (e != "quad") continue;
            if (device.quadTargets[quad] == "surface") sources.push_back(device.quadSources[quad]);
            ++quad;
        }
        return sources;
    }
};

}  // namespace

TEST(Renderer, InitLegtPapierUndStrichPufferAnAberKeineTiles) {
    Fixture f;
    ASSERT_EQ(f.device.textureDescs.size(), kInitTextures);
    EXPECT_EQ(f.device.textureDescs[kPaper].width, 1);
    EXPECT_TRUE(f.device.textureDescs[kChecker].repeat);
    EXPECT_EQ(f.device.textureDescs[kStroke].width, atelier::kDefaultCanvasSize.width);
    EXPECT_TRUE(f.device.textureDescs[kStroke].renderTarget);
    EXPECT_EQ(f.renderer.layerCount(), 1u);
    EXPECT_EQ(f.renderer.layer(0).allocatedCount(), 0u);  // leere Ebene kostet keinen GPU-Speicher
    EXPECT_EQ(f.renderer.layerPageCount(), 0);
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

TEST(Renderer, FrameOhneInhaltZeigtNurPapier) {
    Fixture f;
    f.renderer.renderFrame(f.device, kSurface);
    EXPECT_EQ(f.device.lastClear, atelier::kWorkspaceColor);
    EXPECT_EQ(f.lastScreenSources(), (std::vector<int>{kPaper}));
    EXPECT_EQ(f.device.quads[0], f.renderer.layoutFor(kSurface).screenRect);
    EXPECT_EQ(f.log.entries().back(), "end");
}

TEST(Renderer, StrichLandetImPufferUndBeimAbsetzenInSeinemTile) {
    Fixture f;
    f.input({sample(InputPhase::Down, f.sx(100), f.sy(100)), sample(InputPhase::Move, f.sx(150), f.sy(100))});
    EXPECT_GT(f.renderer.pendingDabCount(), 1u);

    f.renderer.renderFrame(f.device, kSurface);
    EXPECT_EQ(f.renderer.pendingDabCount(), 0u);
    ASSERT_FALSE(f.device.drawnDabs.empty());
    EXPECT_TRUE(std::all_of(f.device.dabTargets.begin(), f.device.dabTargets.end(),
                            [](const std::string& t) { return t == kStrokeTarget; }));
    EXPECT_NEAR(f.device.drawnDabs[0].x, 100.0f, 1e-2f);  // Leinwandkoordinaten
    EXPECT_NEAR(f.device.drawnDabs[0].y, 100.0f, 1e-2f);
    // Laufender Strich wird angezeigt, aber noch keinem Tile zugeordnet.
    EXPECT_EQ(f.lastScreenSources(), (std::vector<int>{kPaper, kStroke}));
    EXPECT_EQ(f.renderer.layer(0).allocatedCount(), 0u);

    f.input({sample(InputPhase::Up, f.sx(150), f.sy(100))});
    f.renderer.renderFrame(f.device, kSurface);
    EXPECT_EQ(f.renderer.layer(0).allocatedTiles(), (std::vector<size_t>{0}));
    ASSERT_EQ(f.commitQuads(), 1u);
    // Übernahme: Tile-Ausschnitt des Strich-Puffers in den Atlasplatz.
    size_t index = 0;
    while (f.device.quadSources[index] != kStroke || f.device.quadTargets[index] == "surface") ++index;
    EXPECT_EQ(f.device.quadSourceRects[index], f.renderer.grid().tileRect(0));
    EXPECT_EQ(f.device.quads[index], TileAtlas::slotRect(f.renderer.layer(0).slot(0)));
    // Danach Papier und das eine Tile, kein Strich-Puffer mehr.
    const auto screen = f.lastScreenSources();
    ASSERT_EQ(screen.size(), 2u);
    EXPECT_NE(screen[1], kStroke);
    EXPECT_FALSE(f.renderer.strokeActive());
}

TEST(Renderer, StrichUeberTilegrenzeBeschreibtNurBeruehrteTiles) {
    Fixture f;
    f.stroke(200, 100, 300, 100);  // überquert die Grenze bei x = 256
    EXPECT_EQ(f.renderer.layer(0).allocatedTiles(), (std::vector<size_t>{0, 1}));
    EXPECT_EQ(f.commitQuads(), 2u);
    EXPECT_EQ(f.renderer.layerPageCount(), 1);
}

TEST(Renderer, TilesAufDemBildschirmSchliessenLueckenlosAneinander) {
    Fixture f;
    f.stroke(200, 100, 300, 100);
    std::vector<Rect> tiles;
    for (size_t i = 0; i < f.device.quads.size(); ++i) {
        if (f.device.quadTargets[i] == "surface" && f.device.quadSources[i] != kPaper &&
            f.device.quadSources[i] != kStroke) {
            tiles.push_back(f.device.quads[i]);
        }
    }
    ASSERT_GE(tiles.size(), 2u);
    const Rect left = tiles[tiles.size() - 2];
    const Rect right = tiles[tiles.size() - 1];
    EXPECT_EQ(left.x + left.width, right.x);  // exakt dieselbe Kante
    EXPECT_FLOAT_EQ(left.width, 256.0f * f.scale());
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
    f.input({sample(InputPhase::Down, f.sx(100), f.sy(100)), sample(InputPhase::Move, f.sx(400), f.sy(100)),
             sample(InputPhase::Cancel, f.sx(400), f.sy(100))});
    f.renderer.renderFrame(f.device, kSurface);
    EXPECT_EQ(f.commitQuads(), 0u);
    EXPECT_EQ(f.renderer.layer(0).allocatedCount(), 0u);
    EXPECT_EQ(f.lastScreenSources(), (std::vector<int>{kPaper}));  // kein Strich-Puffer sichtbar
    EXPECT_FALSE(f.renderer.strokeActive());
}

TEST(Renderer, ZweiStricheInEinemFrameWerdenNacheinanderUebernommen) {
    Fixture f;
    f.input({sample(InputPhase::Down, f.sx(100), f.sy(100)), sample(InputPhase::Up, f.sx(150), f.sy(100)),
             sample(InputPhase::Down, f.sx(100), f.sy(200)), sample(InputPhase::Up, f.sx(150), f.sy(200))});
    f.renderer.renderFrame(f.device, kSurface);
    EXPECT_EQ(f.commitQuads(), 2u);

    // Reihenfolge: Dabs des ersten Strichs, seine Übernahme, dann der zweite.
    std::string order;
    size_t quad = 0;
    for (const auto& e : f.log.entries()) {
        if (e == "dabs") order += 'D';
        if (e == "quad") {
            if (f.device.quadSources[quad] == kStroke && f.device.quadTargets[quad] != "surface") order += 'C';
            ++quad;
        }
    }
    EXPECT_EQ(order, "DCDC");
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
    EXPECT_FLOAT_EQ(f.device.drawnDabs[0].radius, f.renderer.brush().maxDiameter / 2 * f.scale());

    f.input({sample(InputPhase::HoverExit, 321, 123, 0.0f)});
    f.renderer.renderFrame(f.device, kSurface);
    EXPECT_EQ(f.device.drawnDabs.size(), 1u);
}

TEST(Renderer, TilesUeberstehenGeraetewechsel) {
    CallLog log;
    Renderer renderer;
    {
        FakeDevice first(&log);
        first.readValue = 0x42;
        renderer.init(first);
        const auto layout = renderer.layoutFor(kSurface);
        const InputSample samples[] = {
            sample(InputPhase::Down, layout.screenRect.x + 50, layout.screenRect.y + 50),
            sample(InputPhase::Up, layout.screenRect.x + 60, layout.screenRect.y + 50)};
        renderer.applyInput(samples, 2, kSurface);
        renderer.renderFrame(first, kSurface);
        ASSERT_EQ(renderer.layerPageCount(), 1);
        renderer.release(&first);  // liest die Atlasseite zurück
        EXPECT_EQ(log.count("read"), 1u);
    }
    FakeDevice second(&log);
    renderer.init(second);
    ASSERT_EQ(second.textureDescs.size(), kInitTextures + 1);  // dazu die wiederhergestellte Seite
    EXPECT_EQ(second.firstBytes[kInitTextures], 0x42u);
    EXPECT_EQ(renderer.layer(0).allocatedCount(), 1u);  // die Zuordnung bleibt erhalten
    renderer.renderFrame(second, kSurface);
    EXPECT_EQ(second.quadSources.back(), static_cast<int>(kInitTextures));  // das Tile wird wieder angezeigt
    renderer.release(nullptr);
}

TEST(Renderer, OhneSicherungWerdenSeitenGeleertStattMuellZuZeigen) {
    Fixture f;
    f.stroke(100, 100, 150, 100);
    f.renderer.release(nullptr);  // kein Gerät: nichts zurückgelesen
    f.log.clear();
    f.renderer.init(f.device);
    f.renderer.renderFrame(f.device, kSurface);
    const auto entries = f.log.entries();
    const std::string page = "target:" + std::to_string(f.device.textureDescs.size() - 1);
    const auto target = std::find(entries.begin(), entries.end(), page);
    ASSERT_NE(target, entries.end());
    EXPECT_EQ(*(target + 1), "clear");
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
    EXPECT_EQ(f.device.quads.back(), f.renderer.layoutFor({1000, 600}).screenRect);
    EXPECT_EQ(f.renderer.renderFrame(f.device, {600, 1000}), (SurfaceSize{600, 1000}));
    EXPECT_EQ(f.device.quads.back(), f.renderer.layoutFor({600, 1000}).screenRect);
}

// --- Ebenen und Komposit-Caches -------------------------------------------------

namespace {

using atelier::LayerDesc;
using atelier::LayerStack;

/// Stapel mit den angegebenen Ids (unten nach oben), alle sichtbar und deckend.
LayerStack stackOf(std::vector<int64_t> ids, int64_t active) {
    LayerStack stack;
    for (int64_t id : ids) stack.layers.push_back({id, true, 1.0f});
    stack.activeId = active;
    return stack;
}

}  // namespace

TEST(RendererLayers, StartetMitEinerEbeneAufWeissemPapier) {
    Fixture f;
    EXPECT_EQ(f.renderer.layerCount(), 1u);
    EXPECT_EQ(f.renderer.activeLayerId(), LayerStack::initial().activeId);
    EXPECT_TRUE(f.renderer.backgroundVisible());
}

TEST(RendererLayers, AbgleichErkenntEbenenAnIhrerId) {
    Fixture f;
    f.stroke(100, 100, 150, 100);  // Ebene 1 bekommt ein Tile
    f.renderer.syncLayers(stackOf({1, 2}, 2));
    EXPECT_EQ(f.renderer.layerCount(), 2u);
    EXPECT_EQ(f.renderer.activeLayerId(), 2);
    EXPECT_EQ(f.renderer.layer(0).id, 1);
    EXPECT_EQ(f.renderer.layer(0).allocatedCount(), 1u);  // Inhalt bleibt bei seiner Id
    EXPECT_EQ(f.renderer.layer(1).allocatedCount(), 0u);

    f.renderer.syncLayers(stackOf({2, 1}, 1));  // umsortiert
    EXPECT_EQ(f.renderer.layer(1).id, 1);
    EXPECT_EQ(f.renderer.layer(1).allocatedCount(), 1u);
    EXPECT_EQ(f.renderer.activeLayer(), 1u);
}

TEST(RendererLayers, EntfernteEbeneGibtIhreTilesFrei) {
    Fixture f;
    f.stroke(100, 100, 600, 100);  // drei Tiles auf Ebene 1
    f.renderer.syncLayers(stackOf({1, 2}, 2));
    f.renderer.syncLayers(stackOf({2}, 2));
    EXPECT_EQ(f.renderer.layerCount(), 1u);
    // Die frei gewordenen Plätze werden wiederverwendet: neue Striche brauchen keine neue Seite.
    f.stroke(100, 100, 600, 100);
    EXPECT_EQ(f.renderer.layerPageCount(), 1);
    EXPECT_EQ(f.renderer.layer(0).allocatedCount(), 3u);
}

TEST(RendererLayers, UnbekannteAktiveIdFaelltAufDieOberste) {
    Fixture f;
    f.renderer.syncLayers(stackOf({1, 2, 3}, 99));
    EXPECT_EQ(f.renderer.activeLayerId(), 3);
}

TEST(RendererLayers, LeererStapelWirdIgnoriert) {
    Fixture f;
    f.renderer.syncLayers(LayerStack{});
    EXPECT_EQ(f.renderer.layerCount(), 1u);
}

TEST(RendererLayers, UntererCacheFasstEbenenUnterDerAktivenZusammen) {
    Fixture f;
    f.stroke(100, 100, 150, 100);  // Ebene 1, Tile 0
    f.renderer.syncLayers(stackOf({1, 2}, 2));
    f.renderer.renderFrame(f.device, kSurface);
    EXPECT_EQ(f.renderer.belowCache().allocatedTiles(), (std::vector<size_t>{0}));
    EXPECT_EQ(f.renderer.aboveCache().allocatedCount(), 0u);
    EXPECT_EQ(f.renderer.cacheTilesRebuilt(), 1u);
}

TEST(RendererLayers, MalenAufDerAktivenEbeneBautKeinenCacheNeu) {
    Fixture f;
    f.stroke(100, 100, 150, 100);
    f.renderer.syncLayers(stackOf({1, 2}, 2));
    f.renderer.renderFrame(f.device, kSurface);
    const size_t rebuilt = f.renderer.cacheTilesRebuilt();

    f.stroke(100, 300, 600, 300);
    f.stroke(700, 700, 900, 900);
    EXPECT_EQ(f.renderer.cacheTilesRebuilt(), rebuilt);
    EXPECT_GT(f.renderer.layer(1).allocatedCount(), 0u);
    EXPECT_EQ(f.renderer.layer(0).allocatedCount(), 1u);
}

TEST(RendererLayers, WechselDerAktivenEbeneVerschiebtInhalteZwischenDenCaches) {
    Fixture f;
    f.stroke(100, 100, 150, 100);  // Ebene 1: Tile 0
    f.renderer.syncLayers(stackOf({1, 2}, 2));
    f.stroke(600, 100, 650, 100);  // Ebene 2: Tile 2
    f.renderer.syncLayers(stackOf({1, 2}, 1));
    f.renderer.renderFrame(f.device, kSurface);
    EXPECT_EQ(f.renderer.belowCache().allocatedCount(), 0u);
    EXPECT_EQ(f.renderer.aboveCache().allocatedTiles(), (std::vector<size_t>{2}));
}

TEST(RendererLayers, EigenschaftsaenderungBautNurDieTilesDieserEbeneNeu) {
    Fixture f;
    f.stroke(100, 100, 150, 100);  // Ebene 1: Tile 0
    f.renderer.syncLayers(stackOf({1, 2}, 2));
    f.stroke(600, 100, 650, 100);  // Ebene 2: Tile 2
    f.renderer.syncLayers(stackOf({1, 2, 3}, 3));
    f.renderer.renderFrame(f.device, kSurface);
    EXPECT_EQ(f.renderer.belowCache().allocatedTiles(), (std::vector<size_t>{0, 2}));
    const size_t rebuilt = f.renderer.cacheTilesRebuilt();

    LayerStack hidden = stackOf({1, 2, 3}, 3);
    hidden.layers[0].visible = false;
    f.renderer.syncLayers(hidden);
    f.renderer.renderFrame(f.device, kSurface);
    EXPECT_EQ(f.renderer.cacheTilesRebuilt(), rebuilt + 1);  // nur Tile 0
    EXPECT_EQ(f.renderer.belowCache().allocatedTiles(), (std::vector<size_t>{2}));

    LayerStack faded = stackOf({1, 2, 3}, 3);
    faded.layers[1].opacity = 0.5f;
    f.renderer.syncLayers(faded);  // Ebene 1 wieder sichtbar, Ebene 2 halb deckend
    f.renderer.renderFrame(f.device, kSurface);
    EXPECT_EQ(f.renderer.cacheTilesRebuilt(), rebuilt + 3);  // Tile 0 und Tile 2
    EXPECT_EQ(f.renderer.belowCache().allocatedTiles(), (std::vector<size_t>{0, 2}));
}

TEST(RendererLayers, DeckkraftWirktImCacheUndAufDerAktivenEbene) {
    Fixture f;
    f.stroke(100, 100, 150, 100);
    LayerStack stack = stackOf({1, 2}, 2);
    stack.layers[0].opacity = 0.25f;
    stack.layers[1].opacity = 0.5f;
    f.renderer.syncLayers(stack);
    f.stroke(600, 100, 650, 100);  // aktive Ebene 2
    f.renderer.renderFrame(f.device, kSurface);

    // Beim Aufbau des unteren Caches: Ebene 1 mit 25 %.
    bool cacheDrawn = false;
    for (size_t i = 0; i < f.device.quadOpacities.size(); ++i) {
        if (f.device.quadTargets[i] != "surface" && f.device.quadSources[i] != kStroke) {
            EXPECT_FLOAT_EQ(f.device.quadOpacities[i], 0.25f);
            cacheDrawn = true;
        }
    }
    EXPECT_TRUE(cacheDrawn);
    // Auf dem Bildschirm: Cache mit 100 % (enthält die Deckkraft schon), aktive Ebene mit 50 %.
    const size_t n = f.device.quadOpacities.size();
    EXPECT_FLOAT_EQ(f.device.quadOpacities[n - 1], 0.5f);  // Tile der aktiven Ebene
    EXPECT_FLOAT_EQ(f.device.quadOpacities[n - 2], 1.0f);  // Cache-Tile
}

TEST(RendererLayers, UnsichtbareOderTransparenteEbenenFehlenImCache) {
    Fixture f;
    f.stroke(100, 100, 150, 100);
    LayerStack stack = stackOf({1, 2}, 2);
    stack.layers[0].opacity = 0.0f;
    f.renderer.syncLayers(stack);
    f.renderer.renderFrame(f.device, kSurface);
    EXPECT_EQ(f.renderer.belowCache().allocatedCount(), 0u);
}

TEST(RendererLayers, AusgeblendeteAktiveEbeneWirdWederGezeigtNochBemalt) {
    Fixture f;
    f.stroke(100, 100, 150, 100);
    LayerStack stack = stackOf({1}, 1);
    stack.layers[0].visible = false;
    f.renderer.syncLayers(stack);
    f.renderer.renderFrame(f.device, kSurface);
    EXPECT_EQ(f.lastScreenSources(), (std::vector<int>{kPaper}));
    f.input({sample(InputPhase::Down, f.sx(500), f.sy(500))});
    EXPECT_FALSE(f.renderer.strokeActive());
}

TEST(RendererLayers, EbenenwechselVerwirftDenLaufendenStrich) {
    Fixture f;
    f.input({sample(InputPhase::Down, f.sx(100), f.sy(100)), sample(InputPhase::Move, f.sx(200), f.sy(100))});
    f.renderer.syncLayers(stackOf({1, 2}, 2));
    EXPECT_FALSE(f.renderer.strokeActive());
    f.input({sample(InputPhase::Up, f.sx(200), f.sy(100))});
    f.renderer.renderFrame(f.device, kSurface);
    EXPECT_EQ(f.commitQuads(), 0u);  // nichts wurde übernommen, auf keiner Ebene
}

TEST(RendererLayers, HintergrundfarbeUndTransparenz) {
    Fixture f;
    f.renderer.renderFrame(f.device, kSurface);
    EXPECT_EQ(f.device.firstBytes[kPaper], 0xFFu);  // weiß

    LayerStack colored = stackOf({1}, 1);
    colored.background = {0.0f, 0.5f, 1.0f, 1.0f};
    f.renderer.syncLayers(colored);
    f.renderer.renderFrame(f.device, kSurface);
    const size_t paper = f.device.textureDescs.size() - 1;  // neu angelegte Papier-Textur
    EXPECT_EQ(f.device.firstBytes[paper], 0x00u);  // Rot-Kanal
    EXPECT_EQ(f.lastScreenSources().front(), static_cast<int>(paper));

    LayerStack transparent = colored;
    transparent.backgroundVisible = false;
    f.renderer.syncLayers(transparent);
    f.renderer.renderFrame(f.device, kSurface);
    // Schachbrett statt Papier: wiederholte Textur über die ganze Leinwand.
    size_t checker = 0;
    for (size_t i = 0; i < f.device.textureDescs.size(); ++i) {
        if (f.device.textureDescs[i].repeat) checker = i;
    }
    ASSERT_NE(checker, 0u);
    EXPECT_EQ(f.device.quadSources.back(), static_cast<int>(checker));
    EXPECT_GT(f.device.quadSourceRects.back().width, 2.0f);  // größer als die 2×2-Textur: wiederholt
}

TEST(RendererLayers, KeinRechteckLiestAusDerTexturInDieEsZeichnet) {
    Fixture f;
    f.stroke(100, 100, 400, 100);
    f.renderer.syncLayers(stackOf({1, 2}, 2));
    f.stroke(100, 120, 400, 120);
    f.renderer.syncLayers(stackOf({1, 2, 3}, 3));
    f.stroke(100, 140, 400, 140);
    f.renderer.syncLayers(stackOf({1, 2, 3}, 2));  // Caches oben und unten
    f.renderer.renderFrame(f.device, kSurface);
    ASSERT_GT(f.renderer.cacheTilesRebuilt(), 0u);
    for (size_t i = 0; i < f.device.quadSources.size(); ++i) {
        EXPECT_NE(std::to_string(f.device.quadSources[i]), f.device.quadTargets[i]) << "Rechteck " << i;
    }
}

// --- Vorhersage ---------------------------------------------------------------

namespace {

InputSample predicted(float x, float y, int pointer = 0) {
    InputSample s = sample(InputPhase::Move, x, y, 1.0f, pointer);
    s.flags = atelier::InputFlags::Predicted;
    return s;
}

}  // namespace

TEST(RendererPrediction, VorhersageWirdNurAngezeigtNichtGemalt) {
    Fixture f;
    f.input({sample(InputPhase::Down, 100, 100), predicted(200, 100)});
    EXPECT_EQ(f.renderer.pendingDabCount(), 1u);  // nur der echte Startdab
    ASSERT_FALSE(f.renderer.predictionDabs().empty());

    f.renderer.renderFrame(f.device, kSurface);
    const auto inStroke = std::count(f.device.dabTargets.begin(), f.device.dabTargets.end(), kStrokeTarget);
    const auto onScreen = std::count(f.device.dabTargets.begin(), f.device.dabTargets.end(), std::string("surface"));
    EXPECT_EQ(inStroke, 1);
    EXPECT_EQ(static_cast<size_t>(onScreen), f.renderer.predictionDabs().size());
}

TEST(RendererPrediction, NaechstesEchtesSampleErsetztDieVorhersage) {
    Fixture f;
    f.input({sample(InputPhase::Down, 100, 100), predicted(300, 100)});
    EXPECT_FALSE(f.renderer.predictionDabs().empty());
    f.input({sample(InputPhase::Move, 110, 100)});
    EXPECT_TRUE(f.renderer.predictionDabs().empty());
    f.input({predicted(120, 100), sample(InputPhase::Up, 120, 100)});
    EXPECT_TRUE(f.renderer.predictionDabs().empty());
}

TEST(RendererPrediction, VorhersageVeraendertDenEchtenStrichNicht) {
    auto realDabs = [](bool withPrediction) {
        Fixture f;
        f.input({sample(InputPhase::Down, 100, 100)});
        if (withPrediction) f.input({predicted(400, 250)});
        f.input({sample(InputPhase::Move, 180, 120), sample(InputPhase::Up, 260, 140)});
        f.renderer.renderFrame(f.device, kSurface);
        std::vector<atelier::rhi::DabInstance> dabs;
        for (size_t i = 0; i < f.device.drawnDabs.size(); ++i) {
            if (f.device.dabTargets[i] == kStrokeTarget) dabs.push_back(f.device.drawnDabs[i]);
        }
        return dabs;
    };
    EXPECT_EQ(realDabs(true), realDabs(false));
}

TEST(RendererPrediction, VorhersageSetztDenDabAbstandFort) {
    // Vorhersage-Dabs sind genau die Dabs, die ein echtes Sample an derselben Stelle ergäbe.
    Fixture real;
    real.input({sample(InputPhase::Down, 100, 100), sample(InputPhase::Move, 150, 100)});
    const size_t before = real.renderer.pendingDabCount();
    real.input({sample(InputPhase::Move, 200, 100)});
    const size_t added = real.renderer.pendingDabCount() - before;

    Fixture g;
    g.input({sample(InputPhase::Down, 100, 100), sample(InputPhase::Move, 150, 100), predicted(200, 100)});
    EXPECT_EQ(g.renderer.predictionDabs().size(), added);
}

TEST(RendererPrediction, VorhersageFremderZeigerOderOhneStrichWirdIgnoriert) {
    Fixture f;
    f.input({predicted(200, 100)});  // kein Strich aktiv
    EXPECT_TRUE(f.renderer.predictionDabs().empty());
    f.input({sample(InputPhase::Down, 100, 100, 1.0f, 0), predicted(200, 100, /* pointer = */ 5)});
    EXPECT_TRUE(f.renderer.predictionDabs().empty());
}

// --- Front-Buffer: bereichsweises Neuzeichnen ---------------------------------

namespace {

bool contains(const Rect& outer, const Rect& inner) {
    return inner.x >= outer.x && inner.y >= outer.y && inner.x + inner.width <= outer.x + outer.width &&
           inner.y + inner.height <= outer.y + outer.height;
}

}  // namespace

TEST(RendererFrontBuffer, OhneErhaltenenInhaltWirdImmerAllesGezeichnet) {
    Fixture f;  // preserveContents = false: Doppelpufferung
    f.renderer.renderFrame(f.device, kSurface);
    f.input({sample(InputPhase::Down, 300, 300)});
    f.renderer.renderFrame(f.device, kSurface);
    EXPECT_TRUE(f.device.scissors.empty());
    EXPECT_EQ(f.renderer.lastDirty(), (Rect{0, 0, 1000, 600}));
}

TEST(RendererFrontBuffer, NeueDabsZeichnenNurIhrenBereich) {
    Fixture f;
    f.device.preserveContents = true;
    f.renderer.renderFrame(f.device, kSurface);  // erster Frame: vollständig
    EXPECT_TRUE(f.device.scissors.empty());

    f.input({sample(InputPhase::Down, 300, 300), sample(InputPhase::Move, 340, 300)});
    f.renderer.renderFrame(f.device, kSurface);
    ASSERT_EQ(f.device.scissors.size(), 1u);
    const Rect dirty = f.device.scissors[0];
    EXPECT_LT(dirty.width * dirty.height, 1000.0f * 600.0f / 20);  // kleiner Ausschnitt
    // Der Bereich umfasst Start- und Endpunkt samt Pinselradius auf dem Bildschirm.
    const float r = f.renderer.brush().maxDiameter / 2 * f.renderer.layoutFor(kSurface).scale;
    EXPECT_TRUE(contains(dirty, {300 - r, 300 - r, 40 + 2 * r, 2 * r}));
    EXPECT_EQ(f.log.entries().back(), "end");
}

TEST(RendererFrontBuffer, OhneAenderungWirdNichtsGezeichnet) {
    Fixture f;
    f.device.preserveContents = true;
    f.renderer.renderFrame(f.device, kSurface);
    const size_t quads = f.device.quads.size();
    f.renderer.renderFrame(f.device, kSurface);
    EXPECT_EQ(f.device.quads.size(), quads);
    EXPECT_TRUE(f.renderer.lastDirty().isEmpty());
}

TEST(RendererFrontBuffer, AlteVorhersageWirdWiederUebermalt) {
    Fixture f;
    f.device.preserveContents = true;
    f.renderer.renderFrame(f.device, kSurface);
    f.input({sample(InputPhase::Down, 300, 300), predicted(500, 300)});
    f.renderer.renderFrame(f.device, kSurface);

    f.input({sample(InputPhase::Move, 310, 300)});  // Vorhersage verfällt
    f.renderer.renderFrame(f.device, kSurface);
    // Der Bereich muss die alte Vorhersage bis etwa x = 500 abdecken, obwohl der Strich nur bis 310 reicht.
    const Rect dirty = f.device.scissors.back();
    EXPECT_GE(dirty.x + dirty.width, 500.0f);
}

TEST(RendererFrontBuffer, VerworfenerStrichWirdKomplettNeuGezeichnet) {
    Fixture f;
    f.device.preserveContents = true;
    f.renderer.renderFrame(f.device, kSurface);
    f.input({sample(InputPhase::Down, 200, 200), sample(InputPhase::Move, 600, 200)});
    f.renderer.renderFrame(f.device, kSurface);
    f.input({sample(InputPhase::Move, 610, 200)});
    f.renderer.renderFrame(f.device, kSurface);
    EXPECT_LT(f.device.scissors.back().width, 100.0f);  // nur das neue Stück

    f.input({sample(InputPhase::Cancel, 610, 200)});
    f.renderer.renderFrame(f.device, kSurface);
    EXPECT_GE(f.device.scissors.back().width, 400.0f);  // der ganze Strich verschwindet
}

TEST(RendererFrontBuffer, GroessenaenderungUndGeraetewechselZeichnenAlles) {
    Fixture f;
    f.device.preserveContents = true;
    f.renderer.renderFrame(f.device, kSurface);
    f.renderer.renderFrame(f.device, {900, 600});
    EXPECT_TRUE(f.device.scissors.empty());
    EXPECT_EQ(f.renderer.lastDirty(), (Rect{0, 0, 900, 600}));

    f.renderer.release(&f.device);
    f.renderer.init(f.device);
    f.renderer.renderFrame(f.device, {900, 600});
    EXPECT_TRUE(f.device.scissors.empty());
}

TEST(RendererFrontBuffer, ErsterFrameMitErhaltenemInhaltZeichnetAlles) {
    Fixture f;
    f.renderer.renderFrame(f.device, kSurface);  // noch doppelt gepuffert
    f.device.preserveContents = true;             // Front-Buffer wird erst jetzt aktiv
    f.input({sample(InputPhase::Down, 300, 300)});
    f.renderer.renderFrame(f.device, kSurface);
    EXPECT_TRUE(f.device.scissors.empty());
    f.input({sample(InputPhase::Move, 320, 300)});
    f.renderer.renderFrame(f.device, kSurface);
    EXPECT_EQ(f.device.scissors.size(), 1u);
}

TEST(RendererFrontBuffer, HoverCursorHinterlaesstKeineSpur) {
    Fixture f;
    f.device.preserveContents = true;
    f.renderer.renderFrame(f.device, kSurface);
    f.input({sample(InputPhase::Hover, 100, 100, 0.0f)});
    f.renderer.renderFrame(f.device, kSurface);
    f.input({sample(InputPhase::Hover, 400, 100, 0.0f)});
    f.renderer.renderFrame(f.device, kSurface);
    const Rect dirty = f.device.scissors.back();
    EXPECT_LE(dirty.x, 100.0f);  // alte Position wird übermalt
    EXPECT_GE(dirty.x + dirty.width, 400.0f);
}
