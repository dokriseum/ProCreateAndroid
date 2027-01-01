#include <gtest/gtest.h>

#include <algorithm>
#include <string>
#include <vector>

#include "atelier/renderer.h"
#include "fake_device.h"

using atelier::BrushParams;
using atelier::BlendMode;
using atelier::InputPhase;
using atelier::InputSample;
using atelier::LayerDesc;
using atelier::LayerStack;
using atelier::Renderer;
using atelier::SurfaceSize;
using atelier::TileAtlas;
using atelier::ToolType;
using atelier::rhi::Rect;
using atelier::testing::CallLog;
using atelier::testing::FakeDevice;

namespace {

// Texturindizes in der Erzeugungsreihenfolge von Renderer::init; Atlasseiten folgen bei Bedarf.
constexpr int kStroke = 0;
constexpr int kChecker = 1;
constexpr int kScratchA = 2;
constexpr int kScratchB = 3;
constexpr int kMaskScratch = 4;  // Maske mit laufendem Strich
constexpr int kClipScratch = 5;  // Deckung der Clipping-Basis
constexpr int kThumbnail = 6;
constexpr size_t kInitTextures = 7;
const std::string kStrokeTarget = std::to_string(kStroke);

constexpr SurfaceSize kSurface{1000, 600};
constexpr size_t kTiles = 64;  // 2048² in 256²-Tiles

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

/// Stapel mit den angegebenen Ids (unten nach oben), sichtbar, deckend, „Normal".
LayerStack stackOf(std::vector<int64_t> ids, int64_t active, bool background = true) {
    LayerStack stack;
    for (int64_t id : ids) stack.layers.push_back({id, true, 1.0f, BlendMode::Normal});
    stack.activeId = active;
    stack.backgroundVisible = background;
    return stack;
}

bool isScratch(int texture) { return texture == kScratchA || texture == kScratchB; }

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

    float scale() const { return renderer.layoutFor(kSurface).scale; }
    float sx(float canvasX) const { return renderer.layoutFor(kSurface).screenRect.x + canvasX * scale(); }
    float sy(float canvasY) const { return renderer.layoutFor(kSurface).screenRect.y + canvasY * scale(); }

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

    /// Quelltexturen der Rechtecke auf dem Bildschirm im zuletzt gezeichneten Frame.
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

    /// Bildschirmrechtecke des zuletzt gezeichneten Frames.
    std::vector<Rect> lastScreenQuads() const {
        std::vector<Rect> quads;
        size_t quad = 0;
        for (const auto& e : log.entries()) {
            if (e == "begin") quads.clear();
            if (e != "quad") continue;
            if (device.quadTargets[quad] == "surface") quads.push_back(device.quads[quad]);
            ++quad;
        }
        return quads;
    }

    /// Zusammensetzungen in ein Scratch-Ziel (nicht die Kopien in den Cache) seit Index from.
    std::vector<FakeDevice::Composite> scratchComposites(size_t from = 0) const {
        std::vector<FakeDevice::Composite> result;
        for (size_t i = from; i < device.composites.size(); ++i) {
            const auto& c = device.composites[i];
            if (c.target == std::to_string(kScratchA) || c.target == std::to_string(kScratchB)) result.push_back(c);
        }
        return result;
    }
};

Rect bounds(const std::vector<Rect>& rects) {
    Rect r;
    for (const auto& q : rects) r = atelier::rhi::unite(r, q);
    return r;
}

}  // namespace

TEST(Renderer, InitLegtStrichPufferSchachbrettUndZwischenzieleAnAberKeineTiles) {
    Fixture f;
    ASSERT_EQ(f.device.textureDescs.size(), kInitTextures);
    EXPECT_EQ(f.device.textureDescs[kStroke].width, atelier::kDefaultCanvasSize.width);
    EXPECT_TRUE(f.device.textureDescs[kStroke].renderTarget);
    EXPECT_TRUE(f.device.textureDescs[kChecker].repeat);
    EXPECT_EQ(f.device.textureDescs[kScratchA].width, atelier::TileGrid::kTileSize);
    EXPECT_TRUE(f.device.textureDescs[kScratchB].renderTarget);
    EXPECT_EQ(f.device.textureDescs[kThumbnail].width, Renderer::kThumbnailSize);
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

TEST(Renderer, LeereLeinwandZeigtDenHintergrundInAllenTiles) {
    Fixture f;
    f.renderer.renderFrame(f.device, kSurface);
    EXPECT_EQ(f.device.lastClear, atelier::kWorkspaceColor);
    EXPECT_EQ(f.renderer.belowCache().allocatedCount(), kTiles);  // Hintergrundfarbe in jedem Tile
    EXPECT_EQ(f.renderer.finalCache().allocatedCount(), kTiles);
    const auto quads = f.lastScreenQuads();
    EXPECT_EQ(quads.size(), kTiles);
    EXPECT_EQ(bounds(quads), f.renderer.layoutFor(kSurface).screenRect);  // lückenlos die ganze Leinwand
    EXPECT_EQ(f.log.entries().back(), "end");
}

TEST(Renderer, StrichWirdLiveZusammengesetztUndBeimAbsetzenInSeinTileUebernommen) {
    Fixture f;
    f.renderer.renderFrame(f.device, kSurface);
    f.input({sample(InputPhase::Down, f.sx(100), f.sy(100)), sample(InputPhase::Move, f.sx(150), f.sy(100))});
    const size_t before = f.device.composites.size();
    f.renderer.renderFrame(f.device, kSurface);

    ASSERT_FALSE(f.device.drawnDabs.empty());
    // Echte Dabs landen im Strich-Puffer; das noch offene Kurvenstück zeigt die Vorschau auf dem Bildschirm.
    EXPECT_TRUE(std::all_of(f.device.dabTargets.begin(), f.device.dabTargets.end(),
                            [](const std::string& t) { return t == kStrokeTarget || t == "surface"; }));
    EXPECT_EQ(f.device.dabTargets[0], kStrokeTarget);
    EXPECT_NEAR(f.device.drawnDabs[0].x, 100.0f, 1e-2f);  // Leinwandkoordinaten
    // Live: genau Tile 0 wird mit dem Strich-Puffer als Overlay neu zusammengesetzt.
    const auto live = f.scratchComposites(before);
    ASSERT_EQ(live.size(), 1u);
    EXPECT_EQ(live[0].overlay, kStroke);
    EXPECT_EQ(live[0].destination, (Rect{0, 0, 256, 256}));
    EXPECT_EQ(f.renderer.layer(0).allocatedCount(), 0u);  // noch nicht übernommen

    f.input({sample(InputPhase::Up, f.sx(150), f.sy(100))});
    const size_t beforeUp = f.device.composites.size();
    f.renderer.renderFrame(f.device, kSurface);
    EXPECT_EQ(f.renderer.layer(0).allocatedTiles(), (std::vector<size_t>{0}));
    ASSERT_EQ(f.commitQuads(), 1u);
    size_t index = 0;
    while (f.device.quadSources[index] != kStroke || f.device.quadTargets[index] == "surface") ++index;
    EXPECT_EQ(f.device.quadSourceRects[index], f.renderer.grid().tileRect(0));
    EXPECT_EQ(f.device.quads[index], TileAtlas::slotRect(f.renderer.layer(0).slot(0)));
    // Danach Tile 0 aus der Ebene, ohne Strich-Puffer.
    const auto after = f.scratchComposites(beforeUp);
    ASSERT_EQ(after.size(), 1u);
    EXPECT_EQ(after[0].overlay, -1);
    EXPECT_NE(after[0].source, -1);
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
    f.renderer.renderFrame(f.device, kSurface);
    const auto quads = f.lastScreenQuads();
    ASSERT_GE(quads.size(), 2u);
    EXPECT_EQ(quads[0].x + quads[0].width, quads[1].x);  // Tile 0 und 1: exakt dieselbe Kante
    EXPECT_FLOAT_EQ(quads[0].width, 256.0f * f.scale());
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
    f.renderer.renderFrame(f.device, kSurface);
    f.input({sample(InputPhase::Down, f.sx(100), f.sy(100)), sample(InputPhase::Move, f.sx(150), f.sy(100))});
    f.renderer.renderFrame(f.device, kSurface);
    f.input({sample(InputPhase::Cancel, f.sx(150), f.sy(100))});
    const size_t before = f.device.composites.size();
    f.renderer.renderFrame(f.device, kSurface);
    EXPECT_EQ(f.commitQuads(), 0u);
    EXPECT_EQ(f.renderer.layer(0).allocatedCount(), 0u);
    const auto recomposed = f.scratchComposites(before);  // Tile 0 wieder ohne Strich
    ASSERT_EQ(recomposed.size(), 1u);
    EXPECT_EQ(recomposed[0].overlay, -1);
    EXPECT_FALSE(f.renderer.strokeActive());
}

TEST(Renderer, ZweiStricheInEinemFrameWerdenNacheinanderUebernommen) {
    Fixture f;
    f.renderer.renderFrame(f.device, kSurface);
    f.log.clear();
    const size_t quadsBefore = f.device.quadSources.size();
    f.input({sample(InputPhase::Down, f.sx(100), f.sy(100)), sample(InputPhase::Up, f.sx(150), f.sy(100)),
             sample(InputPhase::Down, f.sx(100), f.sy(200)), sample(InputPhase::Up, f.sx(150), f.sy(200))});
    f.renderer.renderFrame(f.device, kSurface);
    EXPECT_EQ(f.commitQuads(), 2u);

    std::string order;
    size_t quad = quadsBefore;
    for (const auto& e : f.log.entries()) {
        if (e == "dabs") order += 'D';
        if (e == "quad") {
            if (f.device.quadSources[quad] == kStroke && f.device.quadTargets[quad] != "surface") order += 'C';
            ++quad;
        }
    }
    EXPECT_EQ(order, "DCDC");
}

TEST(Renderer, WeitererZeigerMaltNichtMit) {
    Fixture f;
    f.input({sample(InputPhase::Down, 100, 100, 1.0f, /* pointer = */ 0),
             sample(InputPhase::Down, 300, 300, 1.0f, /* pointer = */ 1),
             sample(InputPhase::Move, 400, 300, 1.0f, /* pointer = */ 1),
             sample(InputPhase::Up, 400, 300, 1.0f, /* pointer = */ 1)});
    EXPECT_EQ(f.renderer.pendingDabCount(), 1u);  // nur der Startdab von Zeiger 0
    EXPECT_TRUE(f.renderer.strokeActive());
    f.input({sample(InputPhase::Up, 100, 100)});
    EXPECT_FALSE(f.renderer.strokeActive());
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
        renderer.release(&first);  // liest die Ebenen-Atlasseite zurück, nicht die Caches
        EXPECT_EQ(log.count("read"), 1u);
    }
    FakeDevice second(&log);
    renderer.init(second);
    EXPECT_EQ(second.textureDescs.size(), kInitTextures) << "Ebenen kommen erst bei Bedarf auf die GPU";
    EXPECT_EQ(renderer.layer(0).allocatedCount(), 1u);  // die Zuordnung bleibt erhalten
    renderer.renderFrame(second, kSurface);
    ASSERT_EQ(second.regionWrites.size(), 1u);
    EXPECT_EQ(second.regionWrites[0].firstByte, 0x42u);
    // Das fertige Bild wird aus der wiederhergestellten Seite neu zusammengesetzt.
    const int page = second.regionWrites[0].texture;
    EXPECT_TRUE(std::any_of(second.composites.begin(), second.composites.end(),
                            [page](const auto& c) { return c.source == page; }));
    EXPECT_FALSE(renderer.contentLost());
    renderer.release(nullptr);
}

TEST(Renderer, VerlorenerInhaltWirdNieGespeichert) {
    Fixture f;
    f.stroke(100, 100, 150, 100);
    ASSERT_EQ(f.renderer.unsavedTileCount(), 1u);
    f.device.readSucceeds = false;
    bool ok = true;
    EXPECT_TRUE(f.renderer.exportTiles(&f.device, {}, &ok).empty());
    EXPECT_FALSE(ok);
    EXPECT_EQ(f.renderer.unsavedTileCount(), 1u) << "bleibt vorgemerkt";
    f.renderer.release(&f.device);  // Zurücklesen scheitert
    EXPECT_TRUE(f.renderer.contentLost());
    f.device.readSucceeds = true;
    f.renderer.init(f.device);
    f.renderer.renderFrame(f.device, kSurface);
    // Ein leeres Tile hieße „Datei entfernen“: dann wäre auch der gespeicherte Stand weg.
    EXPECT_TRUE(f.renderer.exportTiles(&f.device, {1}, &ok).empty());
    EXPECT_FALSE(ok);
}

TEST(RendererMemory, UeberDemBudgetWirdAusgelagertNurNichtDieAktiveEbene) {
    Fixture f;
    f.stroke(100, 100, 600, 100);  // Ebene 1: drei Tiles
    f.renderer.syncLayers(stackOf({1, 2}, 2));
    f.stroke(100, 100, 600, 100);  // Ebene 2 (aktiv): drei Tiles
    ASSERT_EQ(f.renderer.residentTiles(), 6u);
    f.renderer.setMemoryBudget(256 * 256 * 4 * 2, 0, "");
    f.renderer.trimMemory(&f.device, Renderer::Pressure::Critical);
    EXPECT_GE(f.renderer.residentTiles(), 3u);
    for (size_t tile : f.renderer.layer(1).allocatedTiles()) EXPECT_TRUE(f.renderer.layer(1).resident(tile));
    EXPECT_EQ(f.renderer.layer(0).allocatedCount(), 3u) << "ausgelagert ist nicht leer";
}

TEST(RendererMemory, KeinPlatzFuerEineSeiteMeldetSichStattInsLeereZuZeichnen) {
    Fixture f;
    f.device.pagesLeft = 0;
    EXPECT_THROW(f.stroke(100, 100, 150, 100), atelier::GpuFailure);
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
    EXPECT_EQ(bounds(f.lastScreenQuads()), f.renderer.layoutFor({1000, 600}).screenRect);
    EXPECT_EQ(f.renderer.renderFrame(f.device, {600, 1000}), (SurfaceSize{600, 1000}));
    EXPECT_EQ(bounds(f.lastScreenQuads()), f.renderer.layoutFor({600, 1000}).screenRect);
}

// --- Ebenen, Füllmethoden und Caches -------------------------------------------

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

TEST(RendererLayers, UntererCacheEnthaeltHintergrundUndEbenenUnterDerAktiven) {
    Fixture f;
    f.renderer.syncLayers(stackOf({1}, 1, /* background = */ false));
    f.stroke(100, 100, 150, 100);  // Ebene 1, Tile 0
    f.renderer.syncLayers(stackOf({1, 2}, 2, false));
    f.renderer.renderFrame(f.device, kSurface);
    EXPECT_EQ(f.renderer.belowCache().allocatedTiles(), (std::vector<size_t>{0}));  // ohne Hintergrund dünn besetzt
    EXPECT_EQ(f.renderer.aboveCache().allocatedCount(), 0u);

    f.renderer.syncLayers(stackOf({1, 2}, 2, true));  // Hintergrund sichtbar: in jedem Tile
    f.renderer.renderFrame(f.device, kSurface);
    EXPECT_EQ(f.renderer.belowCache().allocatedCount(), kTiles);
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
}

TEST(RendererLayers, WechselDerAktivenEbeneVerschiebtInhalteZwischenDenCaches) {
    Fixture f;
    f.renderer.syncLayers(stackOf({1}, 1, false));
    f.stroke(100, 100, 150, 100);  // Ebene 1: Tile 0
    f.renderer.syncLayers(stackOf({1, 2}, 2, false));
    f.stroke(600, 100, 650, 100);  // Ebene 2: Tile 2
    f.renderer.syncLayers(stackOf({1, 2}, 1, false));
    f.renderer.renderFrame(f.device, kSurface);
    EXPECT_EQ(f.renderer.belowCache().allocatedCount(), 0u);
    EXPECT_EQ(f.renderer.aboveCache().allocatedTiles(), (std::vector<size_t>{2}));
    EXPECT_EQ(f.renderer.finalCache().allocatedTiles(), (std::vector<size_t>{0, 2}));
}

TEST(RendererLayers, EigenschaftsaenderungBautNurDieTilesDieserEbeneNeu) {
    Fixture f;
    f.renderer.syncLayers(stackOf({1}, 1, false));
    f.stroke(100, 100, 150, 100);  // Ebene 1: Tile 0
    f.renderer.syncLayers(stackOf({1, 2}, 2, false));
    f.stroke(600, 100, 650, 100);  // Ebene 2: Tile 2
    f.renderer.syncLayers(stackOf({1, 2, 3}, 3, false));
    f.renderer.renderFrame(f.device, kSurface);
    EXPECT_EQ(f.renderer.belowCache().allocatedTiles(), (std::vector<size_t>{0, 2}));
    const size_t rebuilt = f.renderer.cacheTilesRebuilt();

    LayerStack hidden = stackOf({1, 2, 3}, 3, false);
    hidden.layers[0].visible = false;
    f.renderer.syncLayers(hidden);
    f.renderer.renderFrame(f.device, kSurface);
    EXPECT_EQ(f.renderer.cacheTilesRebuilt(), rebuilt + 1);  // nur Tile 0
    EXPECT_EQ(f.renderer.belowCache().allocatedTiles(), (std::vector<size_t>{2}));

    LayerStack multiplied = stackOf({1, 2, 3}, 3, false);
    multiplied.layers[1].blendMode = BlendMode::Multiply;  // Ebene 1 wieder sichtbar, Ebene 2 multipliziert
    f.renderer.syncLayers(multiplied);
    f.renderer.renderFrame(f.device, kSurface);
    EXPECT_EQ(f.renderer.cacheTilesRebuilt(), rebuilt + 3);  // Tile 0 und Tile 2
}

TEST(RendererLayers, FuellmethodeUndDeckkraftGehenAnDieZusammensetzung) {
    Fixture f;
    f.stroke(100, 100, 150, 100);
    LayerStack stack = stackOf({1, 2}, 2);
    stack.layers[0].blendMode = BlendMode::Screen;
    stack.layers[0].opacity = 0.25f;
    stack.layers[1].blendMode = BlendMode::Multiply;
    stack.layers[1].opacity = 0.5f;
    f.renderer.syncLayers(stack);
    const size_t before = f.device.composites.size();
    f.stroke(100, 100, 150, 100);  // aktive Ebene 2, gleiches Tile

    bool sawBelow = false;
    bool sawActive = false;
    for (const auto& c : f.scratchComposites(before)) {
        if (c.mode == BlendMode::Screen) {  // Ebene 1 im Cache unten auf den Hintergrund
            EXPECT_FLOAT_EQ(c.opacity, 0.25f);
            EXPECT_TRUE(isScratch(c.backdrop));
            sawBelow = true;
        }
        if (c.mode == BlendMode::Multiply) {  // aktive Ebene auf den Cache unten
            EXPECT_FLOAT_EQ(c.opacity, 0.5f);
            sawActive = true;
        }
    }
    EXPECT_TRUE(sawBelow);
    EXPECT_TRUE(sawActive);
}

TEST(RendererLayers, StrichWirdVorDerDeckkraftMitDerEbeneVereint) {
    Fixture f;
    LayerStack stack = stackOf({1}, 1);
    stack.layers[0].opacity = 0.4f;
    f.renderer.syncLayers(stack);
    f.renderer.renderFrame(f.device, kSurface);
    f.input({sample(InputPhase::Down, f.sx(100), f.sy(100)), sample(InputPhase::Move, f.sx(150), f.sy(100))});
    const size_t before = f.device.composites.size();
    f.renderer.renderFrame(f.device, kSurface);
    const auto live = f.scratchComposites(before);
    ASSERT_EQ(live.size(), 1u);
    // Ein Aufruf: Strich als Overlay über die Ebene, dann gemeinsam mit 40 % – nicht getrennt abgeschwächt.
    EXPECT_EQ(live[0].overlay, kStroke);
    EXPECT_FLOAT_EQ(live[0].opacity, 0.4f);
}

TEST(RendererLayers, ObereEbenenMitFuellmethodeWerdenEinzelnUeberDasBildGelegt) {
    Fixture f;
    f.renderer.syncLayers(stackOf({1, 2, 3}, 1, false));
    f.stroke(100, 100, 150, 100);  // Ebene 1 aktiv: Tile 0
    LayerStack top = stackOf({1, 2, 3}, 3, false);
    f.renderer.syncLayers(top);
    f.stroke(100, 100, 150, 100);  // Ebene 3: Tile 0
    LayerStack overlay = stackOf({1, 2, 3}, 1, false);
    overlay.layers[2].blendMode = BlendMode::Overlay;
    f.renderer.syncLayers(overlay);
    const size_t before = f.device.composites.size();
    f.renderer.renderFrame(f.device, kSurface);
    EXPECT_EQ(f.renderer.aboveCache().allocatedCount(), 0u);  // nicht zusammenfassbar
    const auto composites = f.scratchComposites(before);
    const bool overlayApplied = std::any_of(composites.begin(), composites.end(), [](const auto& c) {
        return c.mode == BlendMode::Overlay && isScratch(c.backdrop);
    });
    EXPECT_TRUE(overlayApplied);  // direkt auf das Bild aus Hintergrund und aktiver Ebene

    f.renderer.syncLayers(stackOf({1, 2, 3}, 1, false));  // wieder alles „Normal": Cache oben nutzbar
    f.renderer.renderFrame(f.device, kSurface);
    EXPECT_EQ(f.renderer.aboveCache().allocatedTiles(), (std::vector<size_t>{0}));
}

TEST(RendererLayers, UnsichtbareOderTransparenteEbenenFehlenImCache) {
    Fixture f;
    f.renderer.syncLayers(stackOf({1}, 1, false));
    f.stroke(100, 100, 150, 100);
    LayerStack stack = stackOf({1, 2}, 2, false);
    stack.layers[0].opacity = 0.0f;
    f.renderer.syncLayers(stack);
    f.renderer.renderFrame(f.device, kSurface);
    EXPECT_EQ(f.renderer.belowCache().allocatedCount(), 0u);
    EXPECT_EQ(f.renderer.finalCache().allocatedCount(), 0u);
}

TEST(RendererLayers, AusgeblendeteAktiveEbeneWirdWederGezeigtNochBemalt) {
    Fixture f;
    f.renderer.syncLayers(stackOf({1}, 1, false));
    f.stroke(100, 100, 150, 100);
    LayerStack stack = stackOf({1}, 1, false);
    stack.layers[0].visible = false;
    f.renderer.syncLayers(stack);
    f.renderer.renderFrame(f.device, kSurface);
    EXPECT_EQ(f.lastScreenSources(), (std::vector<int>{kChecker}));  // nur das Schachbrett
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

TEST(RendererLayers, HintergrundfarbeIstAusgangspunktJedesTiles) {
    Fixture f;
    LayerStack colored = stackOf({1}, 1);
    colored.background = {0.0f, 0.5f, 1.0f, 0.5f};
    f.renderer.syncLayers(colored);
    f.log.clear();
    f.renderer.renderFrame(f.device, kSurface);
    // Jedes Tile unten beginnt mit der (premultiplied) Hintergrundfarbe im Zwischenziel.
    const auto entries = f.log.entries();
    size_t clears = 0;
    for (size_t i = 0; i + 1 < entries.size(); ++i) {
        if (entries[i] == "target:" + std::to_string(kScratchA) && entries[i + 1] == "clear") ++clears;
    }
    EXPECT_GE(clears, kTiles);
    EXPECT_EQ(f.device.lastClear, atelier::kWorkspaceColor);  // zuletzt der Bildschirm
    EXPECT_EQ(f.renderer.belowCache().allocatedCount(), kTiles);

    LayerStack transparent = colored;
    transparent.backgroundVisible = false;
    f.renderer.syncLayers(transparent);
    f.renderer.renderFrame(f.device, kSurface);
    EXPECT_EQ(f.renderer.belowCache().allocatedCount(), 0u);
    EXPECT_EQ(f.lastScreenSources(), (std::vector<int>{kChecker}));
    EXPECT_GT(f.device.quadSourceRects.back().width, 2.0f);  // größer als die 2×2-Textur: wiederholt
}

TEST(RendererLayers, KeinAufrufLiestAusDerTexturInDieErSchreibt) {
    Fixture f;
    f.stroke(100, 100, 400, 100);
    f.renderer.syncLayers(stackOf({1, 2}, 2));
    f.stroke(100, 120, 400, 120);
    LayerStack three = stackOf({1, 2, 3}, 3);
    f.renderer.syncLayers(three);
    f.stroke(100, 140, 400, 140);
    three.activeId = 2;
    three.layers[2].blendMode = BlendMode::Difference;
    f.renderer.syncLayers(three);
    f.input({sample(InputPhase::Down, f.sx(100), f.sy(160)), sample(InputPhase::Move, f.sx(400), f.sy(160))});
    f.renderer.renderFrame(f.device, kSurface);
    ASSERT_GT(f.device.composites.size(), 0u);
    for (size_t i = 0; i < f.device.quadSources.size(); ++i) {
        EXPECT_NE(std::to_string(f.device.quadSources[i]), f.device.quadTargets[i]) << "Rechteck " << i;
    }
    for (const auto& c : f.device.composites) {
        for (int input : {c.source, c.backdrop, c.overlay}) {
            EXPECT_NE(std::to_string(input), c.target);
        }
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
    // Übrig bleibt nur das offene Kurvenstück bis zum echten Sample, nicht die Vorhersage bis 300.
    const float realEnd = f.renderer.layoutFor(kSurface).toCanvas(110, 100, 1.0f).x;
    for (const auto& dab : f.renderer.predictionDabs()) EXPECT_LE(dab.x, realEnd + 1e-2f);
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
    // Die Anzeige (offenes Kurvenstück + Vorhersage) zeigt genau die Dabs, die ein dort endender echter Strich
    // nach seinem Startdab bekäme.
    Fixture real;
    real.input({sample(InputPhase::Down, 100, 100), sample(InputPhase::Move, 150, 100), sample(InputPhase::Up, 200, 100)});
    const size_t added = real.renderer.pendingDabCount() - 1;

    Fixture g;
    g.input({sample(InputPhase::Down, 100, 100), sample(InputPhase::Move, 150, 100), predicted(200, 100)});
    EXPECT_NEAR(static_cast<double>(g.renderer.predictionDabs().size()), static_cast<double>(added), 1.0);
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
    f.input({sample(InputPhase::Down, 200, 200), sample(InputPhase::Move, 600, 200),
             sample(InputPhase::Move, 610, 200)});
    f.renderer.renderFrame(f.device, kSurface);
    f.input({sample(InputPhase::Move, 620, 200)});
    f.renderer.renderFrame(f.device, kSurface);
    EXPECT_LT(f.device.scissors.back().width, 100.0f);  // nur das neue Stück

    f.input({sample(InputPhase::Cancel, 620, 200)});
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

// --- Dokument-Befehle: Duplizieren, Zusammenführen, Leeren, Sperren -------------

namespace {

using atelier::DocumentCommand;

/// Fixture mit Vorschaubild-Empfänger.
struct CommandFixture : Fixture {
    std::vector<int64_t> thumbnails;
    CommandFixture() {
        renderer.setThumbnailSink([this](int64_t id, const uint8_t*, int32_t w, int32_t h) {
            EXPECT_EQ(w, Renderer::kThumbnailSize);  // quadratische Leinwand füllt den Rahmen
            EXPECT_EQ(h, Renderer::kThumbnailSize);
            thumbnails.push_back(id);
        });
    }
    void submit(DocumentCommand c) { renderer.submit(std::move(c), &device); }
};

}  // namespace

TEST(RendererCommands, DuplizierenKopiertAlleTilesUeberEinZwischenziel) {
    CommandFixture f;
    f.stroke(100, 100, 600, 100);  // Ebene 1: drei Tiles
    f.submit(DocumentCommand::sync(stackOf({1, 2}, 2)));
    f.submit(DocumentCommand::copy(1, 2));
    EXPECT_EQ(f.renderer.layer(1).allocatedTiles(), f.renderer.layer(0).allocatedTiles());
    // Jede Kopie geht über ein Zwischenziel: Quelle und Ziel liegen evtl. auf derselben Atlasseite.
    for (const auto& c : f.device.composites) {
        EXPECT_NE(std::to_string(c.source), c.target);
    }
}

TEST(RendererCommands, ZusammenfuehrenBacktEbenenInsZielUndEntferntDieOberen) {
    CommandFixture f;
    f.stroke(100, 100, 150, 100);  // Ebene 1: Tile 0
    LayerStack two = stackOf({1, 2}, 2);
    f.submit(DocumentCommand::sync(two));
    f.stroke(600, 100, 650, 100);  // Ebene 2: Tile 2
    two.layers[1].blendMode = BlendMode::Multiply;
    two.layers[1].opacity = 0.5f;
    f.submit(DocumentCommand::sync(two));
    const size_t before = f.device.composites.size();

    f.submit(DocumentCommand::merge({1, 2}, 1));
    f.submit(DocumentCommand::sync(stackOf({1}, 1)));  // Ebene 2 verschwindet danach
    EXPECT_EQ(f.renderer.layerCount(), 1u);
    EXPECT_EQ(f.renderer.layer(0).allocatedTiles(), (std::vector<size_t>{0, 2}));
    // Ebene 2 wurde mit ihrer Füllmethode und Deckkraft eingebacken.
    const auto composites = f.scratchComposites(before);
    const bool baked = std::any_of(composites.begin(), composites.end(), [](const auto& c) {
        return c.mode == BlendMode::Multiply && c.opacity == 0.5f;
    });
    EXPECT_TRUE(baked);
}

TEST(RendererCommands, LeerenGibtAlleTilesFrei) {
    CommandFixture f;
    f.stroke(100, 100, 600, 100);
    f.submit(DocumentCommand::clear(1));
    EXPECT_EQ(f.renderer.layer(0).allocatedCount(), 0u);
    f.renderer.renderFrame(f.device, kSurface);
    EXPECT_EQ(f.renderer.layerPageCount(), 1);  // Plätze frei, Seite bleibt für neue Striche
}

TEST(RendererCommands, OhneGeraetWartenPixelbefehleUndAllesDanach) {
    Renderer renderer;  // nie initialisiert: keine GPU
    renderer.submit(DocumentCommand::sync(stackOf({1, 2}, 2)), nullptr);
    EXPECT_EQ(renderer.layerCount(), 2u);  // ohne GPU-Bedarf sofort
    renderer.submit(DocumentCommand::copy(1, 2), nullptr);
    renderer.submit(DocumentCommand::sync(stackOf({1, 2, 3}, 3)), nullptr);
    EXPECT_EQ(renderer.pendingCommandCount(), 2u);
    EXPECT_EQ(renderer.layerCount(), 2u);  // der Abgleich wartet hinter der Kopie

    CallLog log;
    FakeDevice device(&log);
    renderer.init(device);
    renderer.renderFrame(device, kSurface);
    EXPECT_EQ(renderer.pendingCommandCount(), 0u);
    EXPECT_EQ(renderer.layerCount(), 3u);
    renderer.release(nullptr);
}

TEST(RendererCommands, GesperrteEbeneNimmtKeineStricheAn) {
    Fixture f;
    LayerStack locked = stackOf({1}, 1);
    locked.layers[0].locked = true;
    f.renderer.syncLayers(locked);
    f.input({sample(InputPhase::Down, f.sx(100), f.sy(100))});
    EXPECT_FALSE(f.renderer.strokeActive());
    f.renderer.syncLayers(stackOf({1}, 1));
    f.input({sample(InputPhase::Down, f.sx(100), f.sy(100))});
    EXPECT_TRUE(f.renderer.strokeActive());
}

TEST(RendererCommands, VorschaubilderNachAenderungenAberNichtJedenFrame) {
    CommandFixture f;
    f.renderer.renderFrame(f.device, kSurface);
    EXPECT_EQ(f.thumbnails, (std::vector<int64_t>{1}));  // Startbild der leeren Ebene
    f.renderer.renderFrame(f.device, kSurface);
    EXPECT_EQ(f.thumbnails.size(), 1u);  // ohne Änderung kein neues

    f.input({sample(InputPhase::Down, f.sx(100), f.sy(100)), sample(InputPhase::Move, f.sx(150), f.sy(100))});
    f.renderer.renderFrame(f.device, kSurface);
    EXPECT_EQ(f.thumbnails.size(), 1u);  // während des Strichs nicht
    f.input({sample(InputPhase::Up, f.sx(150), f.sy(100))});
    f.renderer.renderFrame(f.device, kSurface);
    EXPECT_EQ(f.thumbnails, (std::vector<int64_t>{1, 1}));  // nach dem Absetzen

    f.submit(DocumentCommand::sync(stackOf({1, 2, 3, 4}, 4)));
    f.renderer.renderFrame(f.device, kSurface);
    EXPECT_EQ(f.thumbnails.size(), 2u + Renderer::kThumbnailsPerFrame);  // höchstens zwei pro Frame
    EXPECT_TRUE(f.renderer.thumbnailsPending());  // der Kern zeichnet dann weiter, bis alle fertig sind
    f.renderer.renderFrame(f.device, kSurface);
    EXPECT_EQ(f.thumbnails.size(), 5u);
    EXPECT_FALSE(f.renderer.thumbnailsPending());
}

TEST(RendererCommands, ZusammenfuehrenVerliertAuchAusgeblendeteInhalteNicht) {
    CommandFixture f;
    f.stroke(100, 100, 150, 100);  // Ebene 1: Tile 0
    LayerStack two = stackOf({1, 2}, 2);
    f.submit(DocumentCommand::sync(two));
    f.stroke(600, 100, 650, 100);  // Ebene 2: Tile 2
    two.layers[0].visible = false;
    f.submit(DocumentCommand::sync(two));
    const size_t before = f.device.composites.size();
    f.submit(DocumentCommand::merge({1, 2}, 1));
    f.submit(DocumentCommand::sync(stackOf({1}, 1)));
    EXPECT_EQ(f.renderer.layer(0).allocatedTiles(), (std::vector<size_t>{0, 2}));
    // Tile 0 stammt allein aus der ausgeblendeten Ebene 1 und wurde trotzdem zusammengesetzt.
    const auto composites = f.scratchComposites(before);
    const bool hiddenComposed = std::any_of(composites.begin(), composites.end(), [](const auto& c) {
        return c.destination == Rect{0, 0, 256, 256} && c.source >= 0;
    });
    EXPECT_TRUE(hiddenComposed);
}

// --- Rückgängig/Wiederholen -----------------------------------------------------

namespace {

/// Fixture, die übernommene Striche mitschreibt.
struct UndoFixture : Fixture {
    std::vector<std::pair<uint64_t, int64_t>> strokes;
    UndoFixture() {
        renderer.setStrokeSink([this](uint64_t record, int64_t layer) { strokes.emplace_back(record, layer); });
    }
    void submit(DocumentCommand c) { renderer.submit(std::move(c), &device); }
};

}  // namespace

TEST(RendererUndo, JederUebernommeneStrichMeldetEinenPixelEintrag) {
    UndoFixture f;
    f.stroke(100, 100, 150, 100);
    f.stroke(600, 100, 650, 100);
    ASSERT_EQ(f.strokes.size(), 2u);
    EXPECT_EQ(f.strokes[0], (std::pair<uint64_t, int64_t>{1, 1}));
    EXPECT_EQ(f.strokes[1].first, 2u);
    EXPECT_EQ(f.renderer.historyRecords(), 2u);

    // Verworfene Striche erzeugen nichts.
    f.input({sample(InputPhase::Down, f.sx(100), f.sy(300)), sample(InputPhase::Cancel, f.sx(100), f.sy(300))});
    f.renderer.renderFrame(f.device, kSurface);
    EXPECT_EQ(f.strokes.size(), 2u);
}

TEST(RendererUndo, TauschenNimmtDenStrichZurueckUndWiederholtIhn) {
    UndoFixture f;
    f.stroke(100, 100, 150, 100);  // neues Tile 0: vorher leer
    ASSERT_EQ(f.renderer.layer(0).allocatedTiles(), (std::vector<size_t>{0}));

    f.device.readValue = 0x42;  // Inhalt des Tiles nach dem Strich (wird beim Rückgängig gesichert)
    f.submit(DocumentCommand::swap(f.strokes[0].first));  // Rückgängig
    EXPECT_EQ(f.renderer.layer(0).allocatedCount(), 0u);  // Tile wieder leer, Platz frei
    EXPECT_EQ(f.renderer.spillSnapshots(f.device, SIZE_MAX), 0u);  // gesicherte GPU-Kopie in den Arbeitsspeicher

    f.submit(DocumentCommand::swap(f.strokes[0].first));  // Wiederholen
    EXPECT_EQ(f.renderer.layer(0).allocatedTiles(), (std::vector<size_t>{0}));
    ASSERT_FALSE(f.device.regionWrites.empty());
    EXPECT_EQ(f.device.regionWrites.back().region, (Rect{0, 0, 256, 256}));  // Inhalt hochgeladen
    EXPECT_EQ(f.device.regionWrites.back().firstByte, 0x42);  // genau der beim Rückgängig gesicherte
}

TEST(RendererUndo, StrichAufVorhandenemTileSichertDessenInhalt) {
    UndoFixture f;
    f.stroke(100, 100, 150, 100);
    f.device.readValue = 0x11;  // so sah das Tile vor dem zweiten Strich aus
    f.stroke(120, 120, 160, 120);
    f.renderer.spillSnapshots(f.device, SIZE_MAX);  // liest die GPU-Kopie von vor dem Strich zurück
    f.device.readValue = 0x22;  // und so danach
    f.submit(DocumentCommand::swap(f.strokes[1].first));
    ASSERT_FALSE(f.device.regionWrites.empty());
    EXPECT_EQ(f.device.regionWrites.back().firstByte, 0x11);
    EXPECT_EQ(f.renderer.layer(0).allocatedCount(), 1u);
}

TEST(RendererUndo, SicherungBleibtBisZumZuruecklesenAufDerGpu) {
    UndoFixture f;
    f.stroke(100, 100, 150, 100);
    EXPECT_FALSE(f.renderer.hasGpuSnapshots());  // Tile war leer: nichts zu kopieren
    f.stroke(120, 120, 160, 120);                 // vorhandenes Tile: GPU-Kopie statt Zurücklesen
    EXPECT_TRUE(f.renderer.hasGpuSnapshots());
    EXPECT_TRUE(f.device.regionWrites.empty());
    const size_t onGpu = f.renderer.historyBytes();

    // Rückgängig aus der GPU-Kopie: per Zeichenaufruf in die Ebene, ohne Hochladen.
    const size_t composites = f.device.composites.size();
    f.submit(DocumentCommand::swap(f.strokes[1].first));
    EXPECT_GT(f.device.composites.size(), composites);
    EXPECT_TRUE(f.device.regionWrites.empty());

    // Zurücklesen leert die GPU-Stufe; komprimiert ist der Eintrag kleiner.
    EXPECT_EQ(f.renderer.spillSnapshots(f.device, 0), 1u);  // nichts getan, noch eine Kopie übrig
    EXPECT_EQ(f.renderer.spillSnapshots(f.device, SIZE_MAX), 0u);
    EXPECT_FALSE(f.renderer.hasGpuSnapshots());
    EXPECT_LT(f.renderer.historyBytes(), onGpu);

    // Wiederholen jetzt aus dem Arbeitsspeicher.
    f.submit(DocumentCommand::swap(f.strokes[1].first));
    EXPECT_FALSE(f.device.regionWrites.empty());
}

TEST(RendererUndo, EntfernteEbenenBehaltenIhrePixelBisZurFreigabe) {
    UndoFixture f;
    f.stroke(100, 100, 600, 100);  // Ebene 1: drei Tiles
    f.submit(DocumentCommand::sync(stackOf({1, 2}, 2)));
    f.submit(DocumentCommand::sync(stackOf({2}, 2)));  // Ebene 1 gelöscht
    EXPECT_EQ(f.renderer.removedLayerCount(), 1u);

    f.submit(DocumentCommand::sync(stackOf({1, 2}, 2)));  // Rückgängig: wiederbelebt
    EXPECT_EQ(f.renderer.removedLayerCount(), 0u);
    EXPECT_EQ(f.renderer.layer(0).allocatedCount(), 3u);

    f.submit(DocumentCommand::sync(stackOf({2}, 2)));
    f.submit(DocumentCommand::retain({2}, {}));  // Historie erreicht Ebene 1 nicht mehr
    EXPECT_EQ(f.renderer.removedLayerCount(), 0u);
    f.stroke(100, 100, 600, 100);  // die freien Plätze werden wiederverwendet
    EXPECT_EQ(f.renderer.layerPageCount(), 1);
}

TEST(RendererUndo, LeerenUndZusammenfuehrenSichernUnterIhrerNummer) {
    UndoFixture f;
    f.stroke(100, 100, 600, 100);
    const uint64_t clearRecord = Renderer::kFirstDocumentRecord;
    f.submit(DocumentCommand::clear(1, clearRecord));
    EXPECT_EQ(f.renderer.layer(0).allocatedCount(), 0u);
    f.submit(DocumentCommand::swap(clearRecord));  // Rückgängig
    EXPECT_EQ(f.renderer.layer(0).allocatedCount(), 3u);

    f.submit(DocumentCommand::sync(stackOf({1, 2}, 2)));
    f.stroke(100, 300, 150, 300);  // Ebene 2: Tile 8
    const uint64_t mergeRecord = clearRecord + 1;
    f.submit(DocumentCommand::merge({1, 2}, 1, mergeRecord));
    f.submit(DocumentCommand::sync(stackOf({1}, 1)));
    EXPECT_EQ(f.renderer.layer(0).allocatedCount(), 4u);

    // Rückgängig: Stapel mit Ebene 2 (wiederbelebt), dann Ziel tauschen.
    f.submit(DocumentCommand::sync(stackOf({1, 2}, 2)));
    f.submit(DocumentCommand::swap(mergeRecord));
    EXPECT_EQ(f.renderer.layer(0).allocatedCount(), 3u);  // Tile 8 war vorher leer
    EXPECT_EQ(f.renderer.layer(1).allocatedCount(), 1u);
}

TEST(RendererUndo, FreigabeVerwirftNichtMehrErreichbareEintraege) {
    UndoFixture f;
    f.stroke(100, 100, 150, 100);
    f.stroke(600, 100, 650, 100);
    const size_t bytes = f.renderer.historyBytes();
    EXPECT_GT(bytes, 0u);
    f.submit(DocumentCommand::retain({1}, {f.strokes[1].first}));
    EXPECT_EQ(f.renderer.historyRecords(), 1u);
    EXPECT_LT(f.renderer.historyBytes(), bytes);
    f.submit(DocumentCommand::swap(f.strokes[0].first));  // verworfen: wirkungslos
    EXPECT_EQ(f.renderer.layer(0).allocatedCount(), 2u);
}

TEST(RendererUndo, TauschenOhneGeraetWartetBisZumFrame) {
    Renderer renderer;
    renderer.submit(DocumentCommand::swap(5), nullptr);
    EXPECT_EQ(renderer.pendingCommandCount(), 1u);
}

// --- Pinsel aus der Seitenleiste ------------------------------------------------

TEST(RendererBrush, StrichDeckkraftGiltFuerAnzeigeUndUebernahme) {
    Fixture f;
    BrushParams brush;
    brush.opacity = 0.4f;
    f.renderer.setBrush(brush);
    f.input({sample(InputPhase::Down, f.sx(100), f.sy(100)), sample(InputPhase::Move, f.sx(150), f.sy(100))});
    f.renderer.renderFrame(f.device, kSurface);
    // Während des Strichs liegt der Strich-Puffer mit seiner Deckkraft über der Ebene.
    const auto withStroke = std::find_if(f.device.composites.begin(), f.device.composites.end(),
                                         [](const auto& c) { return c.overlay == kStroke; });
    ASSERT_NE(withStroke, f.device.composites.end());
    EXPECT_FLOAT_EQ(withStroke->overlayOpacity, 0.4f);

    f.input({sample(InputPhase::Up, f.sx(150), f.sy(100))});
    f.renderer.renderFrame(f.device, kSurface);
    ASSERT_EQ(f.commitQuads(), 1u);
    for (size_t i = 0; i < f.device.quadSources.size(); ++i) {
        if (f.device.quadSources[i] == kStroke && f.device.quadTargets[i] != "surface") {
            EXPECT_FLOAT_EQ(f.device.quadOpacities[i], 0.4f);  // einmal mit Deckkraft, Dabs überdecken sich nicht
        }
    }
}

TEST(RendererBrush, PinselwechselWirktErstAbDemNaechstenStrich) {
    Fixture f;
    BrushParams small;
    small.maxDiameter = 10.0f;
    f.renderer.setBrush(small);
    f.input({sample(InputPhase::Down, f.sx(100), f.sy(100))});
    BrushParams big = small;
    big.maxDiameter = 80.0f;
    big.opacity = 0.5f;
    f.renderer.setBrush(big);  // mitten im Strich
    f.input({sample(InputPhase::Move, f.sx(200), f.sy(100)), sample(InputPhase::Up, f.sx(200), f.sy(100))});
    f.renderer.renderFrame(f.device, kSurface);
    ASSERT_FALSE(f.device.drawnDabs.empty());
    for (const auto& dab : f.device.drawnDabs) EXPECT_LE(dab.radius, 5.0f + 1e-3f);
    for (size_t i = 0; i < f.device.quadSources.size(); ++i) {
        if (f.device.quadSources[i] == kStroke && f.device.quadTargets[i] != "surface") {
            EXPECT_FLOAT_EQ(f.device.quadOpacities[i], 1.0f);  // Deckkraft des alten Pinsels
        }
    }

    f.device.drawnDabs.clear();
    f.stroke(100, 300, 200, 300);
    ASSERT_FALSE(f.device.drawnDabs.empty());
    EXPECT_GT(f.device.drawnDabs.front().radius, 30.0f);
    EXPECT_FLOAT_EQ(f.renderer.brush().maxDiameter, 80.0f);
}

// --- Ansicht aus Gesten (Spec 02 §2) --------------------------------------------

namespace {
constexpr float kPi = 3.14159265f;
}  // namespace

TEST(RendererView, GedrehteAnsichtBildetEingabeUndLeinwandAb) {
    Fixture f;
    // 90° im Uhrzeigersinn, Zoom 0,5: Leinwandpunkt (x, y) liegt bei (500 - 0,5·y, 100 + 0,5·x).
    const atelier::ViewTransform view{0.5f, kPi / 2, 500.0f, 100.0f};
    f.renderer.setView(&view);
    const auto layout = f.renderer.layoutFor(kSurface);
    const auto p = layout.toCanvas(500.0f - 0.5f * 300.0f, 100.0f + 0.5f * 200.0f, 1.0f);
    EXPECT_NEAR(p.x, 200.0f, 1e-3f);
    EXPECT_NEAR(p.y, 300.0f, 1e-3f);
    EXPECT_NEAR(layout.screenX(200.0f, 300.0f), 350.0f, 1e-3f);
    EXPECT_NEAR(layout.screenY(200.0f, 300.0f), 200.0f, 1e-3f);

    // Strich auf dem Bildschirm waagrecht → auf der Leinwand senkrecht.
    f.input({sample(InputPhase::Down, 400.0f, 300.0f), sample(InputPhase::Move, 400.0f, 340.0f),
             sample(InputPhase::Up, 400.0f, 340.0f)});
    f.renderer.renderFrame(f.device, kSurface);
    ASSERT_FALSE(f.device.drawnDabs.empty());
    const auto& first = f.device.drawnDabs.front();
    const auto& last = f.device.drawnDabs.back();
    EXPECT_NEAR(first.y, last.y, 1e-3f);           // gleiche Zeile der Leinwand
    EXPECT_NEAR(first.x - last.x, -80.0f, 1.0f);  // 40 px Bildschirm = 80 px Leinwand nach rechts
}

TEST(RendererView, LeinwandWirdMitDerAnsichtGezeichnetUndEinpassenStelltZurueck) {
    Fixture f;
    f.renderer.renderFrame(f.device, kSurface);
    const Rect fitted = bounds(f.lastScreenQuads());
    EXPECT_EQ(fitted, f.renderer.layoutFor(kSurface).screenRect);

    const atelier::ViewTransform view{f.scale() * 2, 0.0f, -100.0f, -50.0f};
    f.renderer.setView(&view);
    f.renderer.renderFrame(f.device, kSurface);
    const Rect zoomed = bounds(f.lastScreenQuads());
    EXPECT_FLOAT_EQ(zoomed.x, -100.0f);
    EXPECT_FLOAT_EQ(zoomed.width, fitted.width * 2);

    f.renderer.setView(nullptr);
    f.renderer.renderFrame(f.device, kSurface);
    EXPECT_EQ(bounds(f.lastScreenQuads()), fitted);
}

TEST(RendererView, GespiegelteAnsichtBildetHinUndZurueckAb) {
    const float kAngle = 0.4f;
    const atelier::CanvasLayout plain = Renderer::layoutOf({1000, 1000}, {2.0f, kAngle, 300.0f, 80.0f});
    // Am Bildschirm um x = 500 gespiegelt: Drehung andersherum, Ursprung gespiegelt (wie CanvasViewport.flipped).
    const atelier::CanvasLayout mirrored = Renderer::layoutOf({1000, 1000}, {2.0f, -kAngle, 700.0f, 80.0f, true});
    for (const auto& [x, y] : std::vector<std::pair<float, float>>{{0, 0}, {120, 40}, {900, 700}}) {
        const float sx = mirrored.screenX(x, y);
        const float sy = mirrored.screenY(x, y);
        EXPECT_NEAR(sx, 1000.0f - plain.screenX(x, y), 1e-2f);
        EXPECT_NEAR(sy, plain.screenY(x, y), 1e-2f);
        const auto back = mirrored.toCanvas(sx, sy, 1.0f);
        EXPECT_NEAR(back.x, x, 1e-2f);
        EXPECT_NEAR(back.y, y, 1e-2f);
        EXPECT_NEAR(mirrored.inverse().mapX(sx, sy), x, 1e-2f);
        EXPECT_NEAR(mirrored.inverse().mapY(sx, sy), y, 1e-2f);
    }
}

TEST(RendererView, GespiegeltLiegtDieVorhersageWieDerStrich) {
    Fixture f;
    const atelier::ViewTransform view{2.0f, 0.25f, 700.0f, 50.0f, true};
    f.renderer.setView(&view);
    BrushParams brush;
    brush.rotation = 1.0f;
    brush.roundness = 0.5f;
    f.renderer.setBrush(brush);
    InputSample predicted = sample(InputPhase::Move, 400.0f, 320.0f);
    predicted.flags = atelier::InputFlags::Predicted;
    f.input({sample(InputPhase::Down, 300.0f, 300.0f), sample(InputPhase::Move, 350.0f, 300.0f), predicted});
    ASSERT_FALSE(f.renderer.predictionDabs().empty());
    const atelier::rhi::DabInstance canvas = f.renderer.predictionDabs().back();
    f.device.drawnDabs.clear();
    f.renderer.renderFrame(f.device, kSurface);
    const atelier::rhi::DabInstance screen = f.device.drawnDabs.back();
    const auto layout = f.renderer.layoutFor(kSurface);
    // Jeder Punkt der Form muss dort liegen, wo ihn die gespiegelte Leinwand zeigen wird.
    const auto at = [](const atelier::rhi::DabInstance& d, float u, float v) {
        const float x = u * d.scaleX * d.radius;
        const float y = v * d.scaleY * d.radius;
        return std::pair{d.x + std::cos(d.angle) * x - std::sin(d.angle) * y, d.y + std::sin(d.angle) * x + std::cos(d.angle) * y};
    };
    for (const auto& [u, v] : std::vector<std::pair<float, float>>{{1, 0}, {0, 1}, {0.5f, -0.7f}}) {
        const auto [cx, cy] = at(canvas, u, v);
        const auto [sx, sy] = at(screen, u, v);
        EXPECT_NEAR(sx, layout.screenX(cx, cy), 1e-2f);
        EXPECT_NEAR(sy, layout.screenY(cx, cy), 1e-2f);
    }
}

TEST(RendererView, StarkerZoomGeglaettetAlsEinBild) {
    Fixture f;
    f.renderer.setViewAids({0.0f, true});
    const atelier::ViewTransform close{5.0f, 0.0f, -1200.0f, -1200.0f};  // mitten auf einer Tile-Ecke
    f.renderer.setView(&close);
    f.renderer.renderFrame(f.device, kSurface);
    // Ein einziges geglättetes Rechteck statt vieler Tiles: keine Kante an den Tile-Grenzen.
    ASSERT_EQ(f.lastScreenQuads().size(), 1u);
    EXPECT_FALSE(f.device.quadNearest.back());
    const Rect shown = f.lastScreenQuads().front();
    EXPECT_LE(shown.x, 0.0f);
    EXPECT_LE(shown.y, 0.0f);
    EXPECT_GE(shown.x + shown.width, static_cast<float>(kSurface.width));
    EXPECT_GE(shown.y + shown.height, static_cast<float>(kSurface.height));
    f.renderer.setViewAids({});
    f.renderer.renderFrame(f.device, kSurface);
    EXPECT_GT(f.lastScreenQuads().size(), 1u);
    EXPECT_TRUE(f.device.quadNearest.back());
}

TEST(RendererView, UeberVierhundertProzentOhneGlaettung) {
    Fixture f;
    const atelier::ViewTransform close{5.0f, 0.0f, 0.0f, 0.0f};
    f.renderer.setView(&close);
    f.renderer.renderFrame(f.device, kSurface);
    ASSERT_FALSE(f.device.quadNearest.empty());
    EXPECT_TRUE(f.device.quadNearest.back());
    const atelier::ViewTransform normal{3.0f, 0.0f, 0.0f, 0.0f};
    f.renderer.setView(&normal);
    f.renderer.renderFrame(f.device, kSurface);
    EXPECT_FALSE(f.device.quadNearest.back());
}

TEST(RendererView, GedrehtesRechteckHatEinAchsenparallelesUmfeld) {
    const atelier::CanvasLayout layout = Renderer::layoutOf({1000, 1000}, {1.0f, kPi / 4, 500.0f, 0.0f});
    const Rect box = layout.transform().mapBounds({0.0f, 0.0f, 100.0f, 100.0f});
    EXPECT_NEAR(box.width, 141.42f, 0.01f);  // Diagonale des 100er-Quadrats
    EXPECT_NEAR(box.x, 500.0f - 70.71f, 0.01f);
    EXPECT_NEAR(layout.screenRect.width, 1414.2f, 0.1f);  // ganze Leinwand
}

// --- Form und Körnung (Spec 03 §3.4–3.5) ----------------------------------------

namespace {

/// Indizes der hochgeladenen Pinselbilder (die einzigen Texturen mit Verkleinerungsstufen).
std::vector<int> brushTextures(const FakeDevice& device) {
    std::vector<int> found;
    for (size_t i = 0; i < device.textureDescs.size(); ++i) {
        if (device.textureDescs[i].mipmaps) found.push_back(static_cast<int>(i));
    }
    return found;
}

atelier::BrushImage grayImage(int32_t width, int32_t height, uint8_t value) {
    return {width, height, std::vector<uint8_t>(static_cast<size_t>(width) * static_cast<size_t>(height), value)};
}

}  // namespace

TEST(RendererBrushStyle, BilderKommenErstMitDemStrichAufDieGpuUndBleibenGespeichert) {
    Fixture f;
    f.renderer.defineBrushImage(3, grayImage(8, 4, 200));
    f.renderer.defineBrushImage(5, grayImage(16, 16, 90));
    f.renderer.defineBrushImage(0, grayImage(1, 1, 1));  // Id 0 ist „keins"
    EXPECT_EQ(f.renderer.brushImageCount(), 2u);
    BrushParams brush;
    brush.shape = 3;
    brush.grain = 5;
    brush.grainScale = 2.0f;
    f.renderer.setBrush(brush);
    EXPECT_TRUE(brushTextures(f.device).empty()) << "noch kein Strich, noch kein Hochladen";
    f.stroke(100, 100, 200, 100);

    const std::vector<int> uploaded = brushTextures(f.device);
    ASSERT_EQ(uploaded.size(), 2u);
    const auto& shape = f.device.textureDescs[static_cast<size_t>(uploaded[0])];
    const auto& grain = f.device.textureDescs[static_cast<size_t>(uploaded[1])];
    EXPECT_EQ(shape.width, 8);
    EXPECT_FALSE(shape.repeat);
    EXPECT_EQ(f.device.firstBytes[static_cast<size_t>(uploaded[0])], 200);
    EXPECT_EQ(grain.width, 16);
    EXPECT_TRUE(grain.repeat) << "Körnung kachelt";
    ASSERT_FALSE(f.device.dabStyles.empty());
    const auto& call = f.device.dabStyles.back();
    EXPECT_EQ(call.shape, uploaded[0]);
    EXPECT_EQ(call.grain, uploaded[1]);
    EXPECT_FLOAT_EQ(call.grainScale, 2.0f);
    EXPECT_EQ(call.target, kStrokeTarget);

    // Ein zweiter Strich nutzt die vorhandenen Texturen.
    f.stroke(100, 300, 200, 300);
    EXPECT_EQ(brushTextures(f.device).size(), 2u);

    // Gerätewechsel: die Bilder überstehen ihn auf der CPU und werden neu hochgeladen.
    f.renderer.release(&f.device);
    f.renderer.init(f.device);
    EXPECT_EQ(brushTextures(f.device).size(), 2u);
    f.stroke(100, 500, 200, 500);
    EXPECT_EQ(brushTextures(f.device).size(), 4u);
}

TEST(RendererBrushStyle, UnbekannteOderEntfernteBilderMalenRund) {
    Fixture f;
    BrushParams brush;
    brush.shape = 9;
    brush.grain = 9;
    f.renderer.setBrush(brush);
    f.stroke(100, 100, 200, 100);
    ASSERT_FALSE(f.device.dabStyles.empty());
    EXPECT_EQ(f.device.dabStyles.back().shape, -1);
    EXPECT_EQ(f.device.dabStyles.back().grain, -1);

    f.renderer.defineBrushImage(9, grayImage(4, 4, 255));
    f.renderer.defineBrushImage(9, {});  // ungültig = entfernen
    EXPECT_EQ(f.renderer.brushImageCount(), 0u);
    f.stroke(100, 300, 200, 300);
    EXPECT_EQ(f.device.dabStyles.back().shape, -1);
}

TEST(RendererBrushStyle, JederStrichBekommtEinenEigenenSeed) {
    Fixture f;
    BrushParams brush;
    brush.scatter = 1.0f;
    f.renderer.setBrush(brush);
    f.stroke(100, 100, 300, 100);
    const uint64_t first = f.renderer.lastStrokeSeed();
    const std::vector<atelier::rhi::DabInstance> a = f.device.drawnDabs;
    f.device.drawnDabs.clear();
    f.stroke(100, 100, 300, 100);
    EXPECT_NE(f.renderer.lastStrokeSeed(), first);
    ASSERT_EQ(a.size(), f.device.drawnDabs.size());
    EXPECT_NE(a.front().angle, f.device.drawnDabs.front().angle);

    // Ein neuer Renderer beginnt dieselbe Folge: Wiederholung ist reproduzierbar.
    Fixture g;
    g.renderer.setBrush(brush);
    g.stroke(100, 100, 300, 100);
    EXPECT_EQ(g.renderer.lastStrokeSeed(), first);
    EXPECT_EQ(g.device.drawnDabs, a);
}

TEST(RendererBrushStyle, GedrehteFormVergroessertDenGeaendertenBereich) {
    Fixture f;
    f.renderer.defineBrushImage(1, grayImage(4, 4, 255));
    BrushParams brush;
    brush.maxDiameter = 100.0f;
    brush.shape = 1;
    f.renderer.setBrush(brush);
    // Ein Tipp: genau ein Dab mit Radius 50 bei (440, 440). Rund reicht er bis 492 und bleibt in einem Tile; das
    // gedrehte Quadrat reicht bis 440 + 50·√2 > 512 und berührt 2×2 Tiles.
    const auto tap = [&f] {
        f.input({sample(InputPhase::Down, f.sx(440), f.sy(440)), sample(InputPhase::Up, f.sx(440), f.sy(440))});
        f.renderer.renderFrame(f.device, kSurface);
    };
    tap();
    EXPECT_EQ(f.commitQuads(), 4u);
    brush.shape = 0;
    f.renderer.setBrush(brush);
    tap();
    EXPECT_EQ(f.commitQuads(), 5u);
}

TEST(RendererBrushStyle, AzimutBeziehtSichAufDieGedrehteLeinwand) {
    Fixture f;
    const atelier::ViewTransform view{1.0f, 0.5f, 400.0f, 0.0f};
    f.renderer.setView(&view);
    BrushParams brush;
    brush.shapeInput = atelier::ShapeInput::Azimuth;
    brush.rotation = 1.0f;
    f.renderer.setBrush(brush);
    InputSample down = sample(InputPhase::Down, 500.0f, 300.0f);
    down.orientation = 0.8f;
    f.input({down});
    f.renderer.renderFrame(f.device, kSurface);
    ASSERT_FALSE(f.device.drawnDabs.empty());
    EXPECT_NEAR(f.device.drawnDabs.front().angle, 0.3f, 1e-5f);
}

TEST(RendererBrushStyle, VorhersageFolgtDerAnsichtUndLaesstDieKoernungAufDerLeinwand) {
    Fixture f;
    f.renderer.defineBrushImage(2, grayImage(8, 8, 128));
    const atelier::ViewTransform view{2.0f, 0.25f, 100.0f, 50.0f};
    f.renderer.setView(&view);
    BrushParams brush;
    brush.grain = 2;
    brush.rotation = 1.0f;
    f.renderer.setBrush(brush);
    InputSample predicted = sample(InputPhase::Move, 400.0f, 300.0f);
    predicted.flags = atelier::InputFlags::Predicted;
    f.input({sample(InputPhase::Down, 300.0f, 300.0f), sample(InputPhase::Move, 350.0f, 300.0f), predicted});
    ASSERT_FALSE(f.renderer.predictionDabs().empty());
    const atelier::rhi::DabInstance canvasDab = f.renderer.predictionDabs().back();
    f.device.drawnDabs.clear();
    f.device.dabStyles.clear();
    f.renderer.renderFrame(f.device, kSurface);

    // Auf dem Bildschirm: Lage, Größe und Drehung der Ansicht; Körnungskoordinate unverändert.
    const auto& screen = f.device.drawnDabs.back();
    const auto layout = f.renderer.layoutFor(kSurface);
    EXPECT_NEAR(screen.x, layout.screenX(canvasDab.x, canvasDab.y), 1e-3f);
    EXPECT_NEAR(screen.radius, canvasDab.radius * 2.0f, 1e-4f);
    EXPECT_NEAR(screen.angle, canvasDab.angle + 0.25f, 1e-5f);
    EXPECT_FLOAT_EQ(screen.grainX, canvasDab.grainX);
    ASSERT_EQ(f.device.dabStyles.back().target, "surface");
    const atelier::rhi::Transform2D toCanvas = f.device.dabStyles.back().toCanvas;
    EXPECT_NEAR(toCanvas.mapX(screen.x, screen.y), canvasDab.x, 1e-2f);
    EXPECT_NEAR(toCanvas.mapY(screen.x, screen.y), canvasDab.y, 1e-2f);
}

// --- Rendering-Modi (Spec 03 §4) -------------------------------------------------

TEST(RendererRenderMode, StrichPufferIstGleitkomma) {
    Fixture f;
    EXPECT_EQ(f.device.textureDescs[kStroke].format, atelier::rhi::TextureFormat::RGBA16F);
}

TEST(RendererRenderMode, LasurenWaehlenIhreAkkumulation) {
    using atelier::RenderMode;
    using atelier::rhi::DabAccumulate;
    Fixture f;
    BrushParams brush;
    brush.color = {0.8f, 0.4f, 0.2f, 1.0f};
    const auto styleFor = [&](RenderMode mode) {
        brush.renderMode = mode;
        f.renderer.setBrush(brush);
        f.stroke(100, 100, 200, 100);
        return f.device.dabStyles.back();
    };
    EXPECT_EQ(styleFor(RenderMode::LightGlaze).accumulate, DabAccumulate::Max);
    const auto uniform = styleFor(RenderMode::UniformGlaze);
    EXPECT_EQ(uniform.accumulate, DabAccumulate::Over);
    EXPECT_FALSE(uniform.harden);
    EXPECT_EQ(styleFor(RenderMode::IntenseGlaze).accumulate, DabAccumulate::Add);
    const auto heavy = styleFor(RenderMode::HeavyGlaze);
    EXPECT_EQ(heavy.accumulate, DabAccumulate::Add);
    EXPECT_TRUE(heavy.harden);
    // Gesättigter: Rot steigt, Blau sinkt, die Helligkeit bleibt.
    EXPECT_GT(heavy.color.r, 0.8f);
    EXPECT_LT(heavy.color.b, 0.2f);
    for (const auto& call : f.device.dabStyles) EXPECT_EQ(call.target, kStrokeTarget);
}

TEST(RendererRenderMode, MischungMaltDirektAufDieEbeneMitStrichDeckkraftProDab) {
    Fixture f;
    BrushParams brush;
    brush.renderMode = atelier::RenderMode::IntenseBlending;
    brush.flow = 0.8f;
    brush.opacity = 0.5f;
    f.renderer.setBrush(brush);
    std::vector<uint64_t> records;
    f.renderer.setStrokeSink([&](uint64_t record, int64_t) { records.push_back(record); });
    f.input({sample(InputPhase::Down, f.sx(100), f.sy(100)), sample(InputPhase::Move, f.sx(150), f.sy(100))});
    f.renderer.renderFrame(f.device, kSurface);

    ASSERT_FALSE(f.device.dabStyles.empty());
    EXPECT_TRUE(f.device.dabStyles.back().harden);
    for (size_t i = 0; i < f.device.drawnDabs.size(); ++i) {
        EXPECT_NE(f.device.dabTargets[i], kStrokeTarget) << "kein Strich-Puffer";
        EXPECT_FLOAT_EQ(f.device.drawnDabs[i].opacity, 0.4f);
    }
    EXPECT_TRUE(f.renderer.layer(f.renderer.activeLayer()).has(0)) << "Tile schon während des Strichs belegt";
    for (const auto& c : f.device.composites) EXPECT_NE(c.overlay, kStroke);
    EXPECT_TRUE(records.empty());

    f.input({sample(InputPhase::Up, f.sx(150), f.sy(100))});
    f.renderer.renderFrame(f.device, kSurface);
    EXPECT_EQ(records.size(), 1u) << "ein Rückgängig-Schritt pro Strich";
    EXPECT_EQ(f.commitQuads(), 0u) << "nichts mehr zu übernehmen";
    EXPECT_EQ(f.renderer.historyRecords(), 1u);
}

TEST(RendererRenderMode, VerworfeneMischungStelltDieEbeneWiederHer) {
    Fixture f;
    BrushParams brush;
    brush.renderMode = atelier::RenderMode::UniformBlending;
    f.renderer.setBrush(brush);
    f.input({sample(InputPhase::Down, f.sx(100), f.sy(100)), sample(InputPhase::Move, f.sx(400), f.sy(100))});
    f.renderer.renderFrame(f.device, kSurface);
    EXPECT_TRUE(f.renderer.layer(f.renderer.activeLayer()).has(0));
    f.input({sample(InputPhase::Cancel, f.sx(400), f.sy(100))});
    f.renderer.renderFrame(f.device, kSurface);
    EXPECT_FALSE(f.renderer.layer(f.renderer.activeLayer()).has(0)) << "vorher leer, danach wieder leer";
    EXPECT_FALSE(f.renderer.layer(f.renderer.activeLayer()).has(1));
    EXPECT_EQ(f.renderer.historyRecords(), 0u);
    EXPECT_FALSE(f.renderer.hasGpuSnapshots());
}

TEST(RendererRenderMode, GeraetewechselMittenInDerMischungUebernimmtSie) {
    Fixture f;
    BrushParams brush;
    brush.renderMode = atelier::RenderMode::UniformBlending;
    f.renderer.setBrush(brush);
    f.input({sample(InputPhase::Down, f.sx(100), f.sy(100)), sample(InputPhase::Move, f.sx(200), f.sy(100))});
    f.renderer.renderFrame(f.device, kSurface);
    f.renderer.release(&f.device);
    EXPECT_EQ(f.renderer.historyRecords(), 1u);
    EXPECT_FALSE(f.renderer.hasGpuSnapshots());
    f.renderer.init(f.device);
}

// --- Stabilisierung und Verjüngung (Spec 03 §3.2–3.3) ------------------------------

TEST(RendererTaper, EndeErscheintAlsVorschauUndKommtBeimAbsetzenVerjuengt) {
    Fixture f;
    BrushParams brush;
    brush.maxDiameter = 20.0f;
    brush.pressureTaper.end = 0.5f;  // 80 px
    brush.touchTaper.start = 0.5f;
    f.renderer.setBrush(brush);
    f.input({sample(InputPhase::Down, f.sx(100), f.sy(100)), sample(InputPhase::Move, f.sx(200), f.sy(100)),
             sample(InputPhase::Move, f.sx(400), f.sy(100))});
    // Zurückgehalten wird das Stück ab 400 − 80 px (auf dem noch offenen Kurvenstück bis 400 gemessen: bis 200).
    EXPECT_FALSE(f.renderer.predictionDabs().empty());
    EXPECT_NEAR(f.renderer.predictionDabs().back().x, 400.0f, 2.0f);
    const size_t pending = f.renderer.pendingDabCount();

    f.input({sample(InputPhase::Up, f.sx(400), f.sy(100))});
    EXPECT_TRUE(f.renderer.predictionDabs().empty());
    EXPECT_GT(f.renderer.pendingDabCount(), pending);
    f.renderer.renderFrame(f.device, kSurface);
    ASSERT_FALSE(f.device.drawnDabs.empty());
    EXPECT_LT(f.device.drawnDabs.back().radius, 1.0f) << "verjüngtes Ende";
    EXPECT_NEAR(f.device.drawnDabs.back().x, 400.0f, 0.5f);

    // Finger nutzen die Berührungs-Verjüngung: hier am Anfang.
    f.device.drawnDabs.clear();
    f.input({sample(InputPhase::Down, f.sx(100), f.sy(300), 1.0f, 1, ToolType::Finger),
             sample(InputPhase::Move, f.sx(300), f.sy(300), 1.0f, 1, ToolType::Finger),
             sample(InputPhase::Up, f.sx(300), f.sy(300), 1.0f, 1, ToolType::Finger)});
    f.renderer.renderFrame(f.device, kSurface);
    ASSERT_FALSE(f.device.drawnDabs.empty());
    EXPECT_LT(f.device.drawnDabs.front().radius, 1.0f);
    EXPECT_NEAR(f.device.drawnDabs.back().radius, 10.0f, 1e-3f);
}

TEST(RendererTaper, StreamLineGlaettetDenPfadDesStrichs) {
    // Zickzack-Eingabe: mit StreamLine bleiben die Dabs nahe der Mittellinie.
    const auto maxDeviation = [](float streamLine) {
        Fixture f;
        BrushParams brush;
        brush.smoothing.streamLine = streamLine;
        f.renderer.setBrush(brush);
        std::vector<InputSample> samples{sample(InputPhase::Down, f.sx(100), f.sy(300))};
        for (int i = 1; i <= 60; ++i) {
            InputSample s = sample(InputPhase::Move, f.sx(100.0f + 6.0f * static_cast<float>(i)),
                                   f.sy(i % 2 == 0 ? 300.0f : 330.0f));
            s.timestampNanos = static_cast<int64_t>(i) * 4'000'000;
            samples.push_back(s);
        }
        f.renderer.applyInput(samples.data(), samples.size(), kSurface);
        f.renderer.renderFrame(f.device, kSurface);
        float deviation = 0.0f;
        for (size_t i = 0; i < f.device.drawnDabs.size(); ++i) {
            if (f.device.dabTargets[i] != kStrokeTarget || f.device.drawnDabs[i].x < 200.0f) continue;
            deviation = std::max(deviation, std::abs(f.device.drawnDabs[i].y - 315.0f));
        }
        return deviation;
    };
    EXPECT_GT(maxDeviation(0.0f), 14.0f);
    EXPECT_LT(maxDeviation(1.0f), 5.0f);
}

// --- Radieren und Wischen (Spec 03 §5–6) ----------------------------------------------

namespace {

/// Belegt Tile 0 der aktiven Ebene mit einem gemalten Strich.
void paintTile0(Fixture& f) {
    f.renderer.setBrush(BrushParams{});
    f.stroke(60, 60, 120, 60);
}

}  // namespace

TEST(RendererErase, LasurSammeltImPufferUndRadiertBeimAbsetzen) {
    Fixture f;
    paintTile0(f);
    BrushParams brush;
    brush.tool = atelier::BrushTool::Erase;
    brush.color = {0.2f, 0.4f, 0.6f, 0.3f};
    brush.opacity = 0.7f;
    f.renderer.setBrush(brush);
    std::vector<uint64_t> records;
    f.renderer.setStrokeSink([&](uint64_t record, int64_t) { records.push_back(record); });
    const size_t composites = f.device.composites.size();
    const size_t quads = f.commitQuads();
    f.input({sample(InputPhase::Down, f.sx(80), f.sy(60)), sample(InputPhase::Move, f.sx(400), f.sy(60))});
    f.renderer.renderFrame(f.device, kSurface);

    const auto& style = f.device.dabStyles.back();
    EXPECT_EQ(style.target, kStrokeTarget);
    EXPECT_EQ(style.accumulate, atelier::rhi::DabAccumulate::Over);
    EXPECT_EQ(style.color, (atelier::rhi::Color{1.0f, 1.0f, 1.0f, 1.0f})) << "Farbe zählt beim Radieren nicht";
    bool live = false;
    for (size_t i = composites; i < f.device.composites.size(); ++i) {
        const auto& c = f.device.composites[i];
        if (c.overlay == kStroke) {
            live = true;
            EXPECT_TRUE(c.overlayErase);
            EXPECT_FLOAT_EQ(c.overlayOpacity, 0.7f);
        }
    }
    EXPECT_TRUE(live) << "das Bild zeigt das Radieren schon während des Strichs";
    EXPECT_TRUE(f.renderer.predictionDabs().empty());

    f.input({sample(InputPhase::Up, f.sx(400), f.sy(60))});
    f.renderer.renderFrame(f.device, kSurface);
    EXPECT_EQ(f.commitQuads(), quads) << "kein Übertragen „über“ die Ebene";
    EXPECT_EQ(records.size(), 1u);
    EXPECT_FALSE(f.renderer.layer(f.renderer.activeLayer()).has(1)) << "leeres Tile wird nicht angelegt";
}

TEST(RendererErase, LeereEbeneErgibtKeinenSchritt) {
    Fixture f;
    BrushParams brush;
    brush.tool = atelier::BrushTool::Erase;
    f.renderer.setBrush(brush);
    std::vector<uint64_t> records;
    f.renderer.setStrokeSink([&](uint64_t record, int64_t) { records.push_back(record); });
    f.stroke(60, 60, 400, 400);
    EXPECT_TRUE(records.empty());
    for (size_t t = 0; t < f.renderer.grid().tileCount(); ++t) EXPECT_FALSE(f.renderer.layer(0).has(t));
}

TEST(RendererErase, MischungRadiertDirektNurInBelegtenTiles) {
    Fixture f;
    paintTile0(f);
    BrushParams brush;
    brush.tool = atelier::BrushTool::Erase;
    brush.renderMode = atelier::RenderMode::IntenseBlending;
    brush.opacity = 0.5f;
    f.renderer.setBrush(brush);
    const size_t first = f.device.dabStyles.size();
    f.stroke(80, 60, 400, 60);
    ASSERT_GT(f.device.dabStyles.size(), first);
    for (size_t i = first; i < f.device.dabStyles.size(); ++i) {
        EXPECT_EQ(f.device.dabStyles[i].accumulate, atelier::rhi::DabAccumulate::Erase);
        EXPECT_NE(f.device.dabStyles[i].target, kStrokeTarget);
        EXPECT_TRUE(f.device.dabStyles[i].harden);
    }
    EXPECT_FALSE(f.renderer.layer(0).has(1)) << "rechts lag nichts";
    EXPECT_EQ(f.renderer.historyRecords(), 2u);
}

TEST(RendererErase, StiftRueckseiteRadiertOhnePinselwechsel) {
    Fixture f;
    paintTile0(f);
    f.input({sample(InputPhase::Down, f.sx(80), f.sy(60), 1.0f, 0, ToolType::Eraser),
             sample(InputPhase::Move, f.sx(120), f.sy(60), 1.0f, 0, ToolType::Eraser)});
    EXPECT_TRUE(f.renderer.strokeActive());
    f.renderer.renderFrame(f.device, kSurface);
    bool erasing = false;
    for (const auto& c : f.device.composites) erasing = erasing || (c.overlay == kStroke && c.overlayErase);
    EXPECT_TRUE(erasing);
    EXPECT_EQ(f.renderer.brush().tool, atelier::BrushTool::Paint) << "der gesetzte Pinsel bleibt ein Malpinsel";
    f.input({sample(InputPhase::Up, f.sx(120), f.sy(60), 1.0f, 0, ToolType::Eraser)});
    f.renderer.renderFrame(f.device, kSurface);
    EXPECT_EQ(f.renderer.historyRecords(), 2u);
}

TEST(RendererSmudge, JederDabNimmtDieUmgebungDesVorigenMit) {
    Fixture f;
    paintTile0(f);
    BrushParams brush;
    brush.tool = atelier::BrushTool::Smudge;
    brush.maxDiameter = 20.0f;
    brush.setMinDiameterRatio(1.0f);
    brush.spacing = 0.5f;  // 10 px Abstand
    brush.opacity = 0.6f;
    brush.renderMode = atelier::RenderMode::LightGlaze;  // Wischen malt trotzdem direkt
    f.renderer.setBrush(brush);
    EXPECT_EQ(f.renderer.smudgeTextureSize(), 0);
    const size_t first = f.device.dabStyles.size();
    const size_t firstDab = f.device.drawnDabs.size();
    f.stroke(100, 60, 140, 60);
    EXPECT_EQ(f.renderer.smudgeTextureSize(), 256);
    ASSERT_GT(f.device.dabStyles.size(), first);
    size_t calls = 0;
    for (size_t i = first; i < f.device.dabStyles.size(); ++i) {
        const auto& call = f.device.dabStyles[i];
        EXPECT_EQ(call.accumulate, atelier::rhi::DabAccumulate::Smudge);
        EXPECT_EQ(call.count, 1u) << "überlappende Wisch-Dabs einzeln";
        EXPECT_NE(call.target, kStrokeTarget);
        EXPECT_GE(call.smudge, 0);
        ++calls;
    }
    // Der erste Dab nimmt nur auf; jeder weitere wird gezeichnet, mit Wischstärke × Fluss × Druck.
    EXPECT_EQ(f.device.drawnDabs.size() - firstDab, calls);
    EXPECT_GE(calls, 3u);
    for (size_t i = firstDab; i < f.device.drawnDabs.size(); ++i) {
        EXPECT_FLOAT_EQ(f.device.drawnDabs[i].opacity, 0.6f);
    }
    // Verschiebung 10 px nach rechts: Zielpixel x liest die Quelle bei x − 10 (Atlas- in Wisch-Koordinaten).
    const auto& last = f.device.dabStyles.back();
    const auto& dab = f.device.drawnDabs.back();
    const float sourceX = last.toSmudge.mapX(dab.x, dab.y);
    // Der vorige Dab liegt in der Wisch-Textur um Radius plus Rand vom Ursprung entfernt.
    EXPECT_GT(sourceX, 10.0f);
    EXPECT_LT(sourceX, 20.0f);
    EXPECT_EQ(f.renderer.historyRecords(), 2u);
    EXPECT_TRUE(f.renderer.predictionDabs().empty());
}

TEST(RendererSmudge, VerworfenesWischenStelltWiederHer) {
    Fixture f;
    BrushParams brush;
    brush.tool = atelier::BrushTool::Smudge;
    f.renderer.setBrush(brush);
    // Die Kurve hängt ein Sample nach: erst das zweite Move bringt Dabs hinter den ersten.
    f.input({sample(InputPhase::Down, f.sx(100), f.sy(100)), sample(InputPhase::Move, f.sx(250), f.sy(100)),
             sample(InputPhase::Move, f.sx(400), f.sy(100))});
    f.renderer.renderFrame(f.device, kSurface);
    EXPECT_TRUE(f.renderer.layer(0).has(0));
    f.input({sample(InputPhase::Cancel, f.sx(400), f.sy(100))});
    f.renderer.renderFrame(f.device, kSurface);
    EXPECT_FALSE(f.renderer.layer(0).has(0));
    EXPECT_FALSE(f.renderer.layer(0).has(1));
    EXPECT_EQ(f.renderer.historyRecords(), 0u);
}

TEST(RendererSmudge, WischTexturGehtMitDemGeraet) {
    Fixture f;
    BrushParams brush;
    brush.tool = atelier::BrushTool::Smudge;
    f.renderer.setBrush(brush);
    f.stroke(100, 100, 200, 100);
    EXPECT_GT(f.renderer.smudgeTextureSize(), 0);
    f.renderer.release(&f.device);
    EXPECT_EQ(f.renderer.smudgeTextureSize(), 0);
    f.renderer.init(f.device);
}

// --- Modulationssystem (Spec 03 §3.0) --------------------------------------------------

TEST(RendererDynamics, NeigungAusDerEingabeErreichtDieDabs) {
    Fixture f;
    BrushParams brush;
    brush.maxDiameter = 20.0f;
    brush.setMinDiameterRatio(1.0f);
    brush.dynamics.size.tilt = -1.0f;
    brush.dynamics.size.tiltAngle = 0.0f;
    f.renderer.setBrush(brush);
    auto tilted = [](InputSample s, float tilt) {
        s.tilt = tilt;
        return s;
    };
    f.input({tilted(sample(InputPhase::Down, f.sx(100), f.sy(100)), 1.5707963f),
             tilted(sample(InputPhase::Up, f.sx(100), f.sy(100)), 1.5707963f)});
    f.renderer.renderFrame(f.device, kSurface);
    ASSERT_FALSE(f.device.drawnDabs.empty());
    EXPECT_NEAR(f.device.drawnDabs.back().radius, 20.0f, 1e-3f) << "flach gehalten: doppelter Durchmesser";
}

TEST(Renderer, GruppenUndClippingBildenEinheitenFuerDieCaches) {
    Fixture f;
    // 1 | Gruppe 2 (3, 4) | 5 mit beschnittener 6 | 7
    LayerStack stack = stackOf({1, 3, 4, 2, 5, 6, 7}, 4);
    stack.layers[3].kind = atelier::LayerKind::Group;
    stack.layers[1].parent = 2;
    stack.layers[2].parent = 2;
    stack.layers[5].clipping = true;
    f.renderer.syncLayers(stack);
    EXPECT_EQ(f.renderer.unitCount(), 4u);
    EXPECT_EQ(f.renderer.activeUnit(), 1u) << "aktive Ebene in der Gruppe: die Gruppe ist die Einheit";
    stack.activeId = 6;
    f.renderer.syncLayers(stack);
    EXPECT_EQ(f.renderer.activeUnit(), 2u) << "beschnittene Ebene gehört zur Einheit ihrer Basis";
    // Ganz unten in der Gruppe ist Clipping inaktiv: eigene Einheit innerhalb der Gruppe, oben bleibt es bei vier.
    stack.layers[1].clipping = true;
    f.renderer.syncLayers(stack);
    EXPECT_EQ(f.renderer.unitCount(), 4u);
}

TEST(Renderer, MaskeUndClippingNutzenEigeneZwischenziele) {
    Fixture f;
    EXPECT_EQ(f.device.textureDescs[kMaskScratch].width, atelier::TileGrid::kTileSize);
    EXPECT_TRUE(f.device.textureDescs[kClipScratch].renderTarget);
    f.stroke(100, 100, 150, 100);  // Ebene 1
    LayerStack stack = stackOf({1, 2, 3}, 3);
    stack.layers[1].kind = atelier::LayerKind::Mask;
    stack.layers[1].parent = 1;
    stack.layers[2].clipping = true;
    f.renderer.syncLayers(stack);
    f.stroke(100, 100, 150, 100);  // Ebene 3, auf 1 beschnitten
    stack.activeId = 2;
    f.renderer.syncLayers(stack);
    // Live auf der Maske: Maske und Strich landen erst im Masken-Zwischenziel, die Basis-Deckung im Clipping-Ziel.
    f.input({sample(InputPhase::Down, f.sx(100), f.sy(100)), sample(InputPhase::Move, f.sx(150), f.sy(100))});
    const size_t before = f.device.composites.size();
    f.renderer.renderFrame(f.device, kSurface);
    bool maskLive = false, clipped = false, masked = false;
    for (size_t i = before; i < f.device.composites.size(); ++i) {
        const auto& c = f.device.composites[i];
        maskLive = maskLive || (c.target == std::to_string(kMaskScratch) && c.overlay == kStroke);
        clipped = clipped || c.clip == kClipScratch;
        masked = masked || c.mask == kMaskScratch;
    }
    EXPECT_TRUE(maskLive);
    EXPECT_TRUE(masked);
    EXPECT_TRUE(clipped);
}

TEST(Renderer, FarbeDerArbeitsflaecheGiltAbDemNaechstenFrame) {
    Fixture f;
    f.renderer.renderFrame(f.device, kSurface);
    const atelier::rhi::Color light{0.8f, 0.8f, 0.8f, 1.0f};
    f.renderer.setWorkspaceColor(light);
    f.renderer.renderFrame(f.device, kSurface);
    EXPECT_EQ(f.device.lastClear, light);
}

TEST(Renderer, AuswahlmaskenSichtbarkeitSkaliertDieStreifen) {
    const float full = atelier::selectionShade(0, 0, 0, 1.0f);
    EXPECT_GT(full, 0.0f);
    EXPECT_FLOAT_EQ(atelier::selectionShade(0, 0, 0, 0.5f), full * 0.5f);
    EXPECT_FLOAT_EQ(atelier::selectionShade(0, 0, 0, 0.0f), 0.0f);
    EXPECT_FLOAT_EQ(atelier::selectionShade(0, 0, 255, 1.0f), 0.0f);  // Ausgewähltes bleibt frei
    EXPECT_FLOAT_EQ(atelier::selectionShade(0, 0, 0, 3.0f), full);    // begrenzt

    Renderer renderer(SurfaceSize{64, 64});
    EXPECT_FLOAT_EQ(renderer.selectionVisibility(), 1.0f);
    renderer.setSelectionVisibility(0.25f);
    EXPECT_FLOAT_EQ(renderer.selectionVisibility(), 0.25f);
    renderer.setSelectionVisibility(-1.0f);
    EXPECT_FLOAT_EQ(renderer.selectionVisibility(), 0.0f);
}
