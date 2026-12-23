#include <gtest/gtest.h>

#include <chrono>
#include <functional>
#include <memory>
#include <string>
#include <atomic>
#include <thread>
#include <vector>

#include "atelier/engine.h"
#include "fake_device.h"

namespace {

using atelier::testing::CallLog;
using atelier::testing::FakeDevice;

/// Wartet höchstens zwei Sekunden darauf, dass die Bedingung wahr wird.
bool waitUntil(const std::function<bool()>& condition) {
    const auto deadline = std::chrono::steady_clock::now() + std::chrono::seconds(2);
    while (std::chrono::steady_clock::now() < deadline) {
        if (condition()) return true;
        std::this_thread::sleep_for(std::chrono::milliseconds(1));
    }
    return condition();
}

class LoggingSurface : public atelier::RenderSurface {
public:
    explicit LoggingSurface(CallLog* log) : log_(log) {}
    ~LoggingSurface() override { log_->add("surface-released"); }
    int32_t width() const override { return 640; }
    int32_t height() const override { return 480; }

private:
    CallLog* log_;
};

/// Kleine Leinwand: die Engine-Tests erzeugen Hunderte Geräte, 2048² wäre unnötig teuer.
constexpr atelier::SurfaceSize kTestCanvas{64, 64};

/// Prüft, dass bei jeder Freigabe einer Oberfläche alle zuvor erzeugten Geräte bereits zerstört waren.
::testing::AssertionResult keinGeraetUeberlebtSeineOberflaeche(const std::vector<std::string>& entries) {
    int live = 0;
    for (size_t i = 0; i < entries.size(); ++i) {
        if (entries[i] == "device-created") ++live;
        if (entries[i] == "device-destroyed") --live;
        if (entries[i] == "surface-released" && live != 0) {
            return ::testing::AssertionFailure() << live << " Gerät(e) lebten noch bei Eintrag " << i;
        }
    }
    return ::testing::AssertionSuccess();
}

/// Engine mit Render-Thread und Attrappen-Gerät; merkt sich das zuletzt erzeugte Gerät.
struct RenderingEngine {
    CallLog log;
    std::thread::id deviceThread;
    atelier::Engine engine{[this](atelier::RenderSurface&) {
        auto device = std::make_unique<FakeDevice>(&log);
        deviceThread = device->creatorThread;
        return device;
    }, kTestCanvas};
};

class FakeSurface : public atelier::RenderSurface {
public:
    FakeSurface(int32_t w, int32_t h, bool* released) : w_(w), h_(h), released_(released) {}
    ~FakeSurface() override {
        if (released_ != nullptr) *released_ = true;
    }
    int32_t width() const override { return w_; }
    int32_t height() const override { return h_; }

private:
    int32_t w_;
    int32_t h_;
    bool* released_;
};

}  // namespace

using atelier::Engine;
using atelier::EngineState;
using atelier::SurfaceSize;

TEST(Engine, StartetOhneOberflaeche) {
    Engine engine;
    EXPECT_EQ(engine.state(), EngineState::Idle);
    EXPECT_EQ(engine.surfaceSize(), (SurfaceSize{0, 0}));
    EXPECT_EQ(engine.surfaceGeneration(), 0u);
}

TEST(Engine, AnbindenUebernimmtGroesse) {
    Engine engine;
    engine.attachSurface(std::make_unique<FakeSurface>(1920, 1200, nullptr));
    EXPECT_EQ(engine.state(), EngineState::Ready);
    EXPECT_EQ(engine.surfaceSize(), (SurfaceSize{1920, 1200}));
    EXPECT_EQ(engine.surfaceGeneration(), 1u);
}

TEST(Engine, LoesenGibtOberflaecheFrei) {
    bool released = false;
    Engine engine;
    engine.attachSurface(std::make_unique<FakeSurface>(100, 100, &released));
    engine.detachSurface();
    EXPECT_TRUE(released);
    EXPECT_EQ(engine.state(), EngineState::Idle);
    EXPECT_EQ(engine.surfaceSize(), (SurfaceSize{0, 0}));
}

TEST(Engine, ErneutesAnbindenErsetztAlteOberflaeche) {
    bool firstReleased = false;
    Engine engine;
    engine.attachSurface(std::make_unique<FakeSurface>(100, 100, &firstReleased));
    engine.attachSurface(std::make_unique<FakeSurface>(200, 300, nullptr));
    EXPECT_TRUE(firstReleased);
    EXPECT_EQ(engine.surfaceSize(), (SurfaceSize{200, 300}));
    EXPECT_EQ(engine.surfaceGeneration(), 2u);
}

TEST(Engine, ResizeNurMitOberflaecheUndGueltigerGroesse) {
    Engine engine;
    EXPECT_FALSE(engine.resize(800, 600));

    engine.attachSurface(std::make_unique<FakeSurface>(100, 100, nullptr));
    EXPECT_TRUE(engine.resize(800, 600));
    EXPECT_EQ(engine.surfaceSize(), (SurfaceSize{800, 600}));

    EXPECT_FALSE(engine.resize(0, 600));
    EXPECT_FALSE(engine.resize(800, -1));
    EXPECT_EQ(engine.surfaceSize(), (SurfaceSize{800, 600}));
}

TEST(Engine, DestruktorGibtOberflaecheFrei) {
    bool released = false;
    {
        Engine engine;
        engine.attachSurface(std::make_unique<FakeSurface>(10, 10, &released));
    }
    EXPECT_TRUE(released);
}

TEST(Engine, LoesenOhneOberflaecheIstWirkungslos) {
    Engine engine;
    engine.detachSurface();
    EXPECT_EQ(engine.state(), EngineState::Idle);
}

// --- Render-Thread ---------------------------------------------------------

TEST(EngineRendering, AnbindenErzeugtGeraetAufRenderThreadUndZeichnet) {
    RenderingEngine r;
    r.engine.attachSurface(std::make_unique<LoggingSurface>(&r.log));
    ASSERT_TRUE(waitUntil([&] { return r.engine.framesRendered() >= 1; }));
    EXPECT_EQ(r.log.count("device-created"), 1u);
    EXPECT_NE(r.deviceThread, std::this_thread::get_id());
    EXPECT_GE(r.log.count("end"), 1u);
}

TEST(EngineRendering, LoesenZerstoertGeraetVorDerOberflaeche) {
    RenderingEngine r;
    r.engine.attachSurface(std::make_unique<LoggingSurface>(&r.log));
    ASSERT_TRUE(waitUntil([&] { return r.engine.framesRendered() >= 1; }));

    r.engine.detachSurface();  // blockiert bis zur Gerätefreigabe

    EXPECT_EQ(r.log.count("surface-released"), 1u);
    EXPECT_EQ(r.log.count("device-created"), 1u);
    EXPECT_TRUE(keinGeraetUeberlebtSeineOberflaeche(r.log.entries()));
    EXPECT_EQ(r.engine.state(), atelier::EngineState::Idle);
}

TEST(EngineRendering, ResizeUndRequestRenderLoesenFramesAus) {
    RenderingEngine r;
    r.engine.attachSurface(std::make_unique<LoggingSurface>(&r.log));
    ASSERT_TRUE(waitUntil([&] { return r.engine.framesRendered() >= 1; }));

    const auto before = r.engine.framesRendered();
    EXPECT_TRUE(r.engine.resize(800, 600));
    ASSERT_TRUE(waitUntil([&] { return r.engine.framesRendered() > before; }));

    const auto afterResize = r.engine.framesRendered();
    r.engine.requestRender();
    ASSERT_TRUE(waitUntil([&] { return r.engine.framesRendered() > afterResize; }));
}

TEST(EngineRendering, NeueOberflaecheErzeugtNeuesGeraet) {
    RenderingEngine r;
    r.engine.attachSurface(std::make_unique<LoggingSurface>(&r.log));
    ASSERT_TRUE(waitUntil([&] { return r.engine.framesRendered() >= 1; }));
    r.engine.attachSurface(std::make_unique<LoggingSurface>(&r.log));
    ASSERT_TRUE(waitUntil([&] { return r.log.count("device-created") >= 2; }));
    EXPECT_EQ(r.log.count("device-created"), 2u);  // kein Gerät für die abgelöste Oberfläche
    EXPECT_EQ(r.log.count("device-destroyed"), 1u);
    EXPECT_EQ(r.log.count("surface-released"), 1u);
    EXPECT_TRUE(keinGeraetUeberlebtSeineOberflaeche(r.log.entries()));
}

TEST(EngineRendering, SchnelleOberflaechenwechselLassenKeinGeraetUeberleben) {
    RenderingEngine r;
    for (int i = 0; i < 200; ++i) {
        r.engine.attachSurface(std::make_unique<LoggingSurface>(&r.log));
        if (i % 3 == 0) r.engine.requestRender();
        if (i % 2 == 0) r.engine.detachSurface();
    }
    r.engine.detachSurface();
    EXPECT_EQ(r.log.count("surface-released"), 200u);
    EXPECT_EQ(r.log.count("device-created"), r.log.count("device-destroyed"));
    EXPECT_TRUE(keinGeraetUeberlebtSeineOberflaeche(r.log.entries()));
}

TEST(EngineRendering, PinselNachSofortGeloesterOberflaecheErzeugtKeinGeraetOhneOberflaeche) {
    // Leinwand schließt gleich nach dem Öffnen: die Oberfläche ist weg, bevor der Render-Thread ein Gerät zu ihr
    // erzeugt hat. Ein Pinselwechsel danach weckt die Schleife ohne Oberfläche; sie darf kein Gerät erzeugen.
    CallLog log;
    atelier::Engine engine([&log](atelier::RenderSurface& surface) {
        if (surface.width() <= 0) return std::unique_ptr<atelier::rhi::Device>();  // greift auf die Oberfläche zu
        return std::unique_ptr<atelier::rhi::Device>(std::make_unique<FakeDevice>(&log));
    }, kTestCanvas);
    for (int i = 0; i < 100; ++i) {
        engine.attachSurface(std::make_unique<LoggingSurface>(&log));
        engine.detachSurface();
        engine.setBrush(atelier::BrushParams{});
        (void)engine.exportTiles({}, 0, 200);  // wartet, bis die Schleife den Pinsel übernommen hat
    }
    EXPECT_EQ(log.count("surface-released"), 100u);
    EXPECT_EQ(log.count("device-created"), log.count("device-destroyed"));
    EXPECT_TRUE(keinGeraetUeberlebtSeineOberflaeche(log.entries()));
}

/// Engine, deren Geräte einen hinterherhinkenden Puffer simulieren.
struct StaleBufferEngine {
    explicit StaleBufferEngine(int staleFrames)
        : engine([this, staleFrames](atelier::RenderSurface&) {
              auto device = std::make_unique<FakeDevice>(&log);
              device->staleFrames = staleFrames;
              device->staleSize = {480, 640};  // LoggingSurface meldet 640 × 480
              return device;
          }, kTestCanvas) {}
    CallLog log;
    atelier::Engine engine;
};

TEST(EngineRendering, VeralteterPufferWirdSofortNachgezeichnet) {
    StaleBufferEngine r(/* staleFrames = */ 1);
    r.engine.attachSurface(std::make_unique<LoggingSurface>(&r.log));
    // Ohne weitere Anforderung: Frame 1 im alten Puffer, Frame 2 in der gemeldeten Größe.
    ASSERT_TRUE(waitUntil([&] { return r.engine.framesRendered() >= 2; }));
    std::this_thread::sleep_for(std::chrono::milliseconds(20));
    EXPECT_EQ(r.engine.framesRendered(), 2u);
}

TEST(EngineRendering, NachzeichnenIstBegrenzt) {
    StaleBufferEngine r(/* staleFrames = */ 1000);
    r.engine.attachSurface(std::make_unique<LoggingSurface>(&r.log));
    const auto expected = 1u + static_cast<uint64_t>(atelier::Engine::kMaxMismatchedFrames);
    ASSERT_TRUE(waitUntil([&] { return r.engine.framesRendered() >= expected; }));
    std::this_thread::sleep_for(std::chrono::milliseconds(20));
    EXPECT_EQ(r.engine.framesRendered(), expected);
}

TEST(EngineRendering, OhneOberflaecheWirdNichtGezeichnet) {
    RenderingEngine r;
    r.engine.requestRender();
    std::this_thread::sleep_for(std::chrono::milliseconds(20));
    EXPECT_EQ(r.engine.framesRendered(), 0u);
    EXPECT_EQ(r.log.count("device-created"), 0u);
}

TEST(EngineRendering, FehlgeschlageneGeraeteerzeugungZeichnetNicht) {
    CallLog log;
    atelier::Engine engine([](atelier::RenderSurface&) { return std::unique_ptr<atelier::rhi::Device>(); }, kTestCanvas);
    engine.attachSurface(std::make_unique<LoggingSurface>(&log));
    std::this_thread::sleep_for(std::chrono::milliseconds(20));
    EXPECT_EQ(engine.framesRendered(), 0u);
    engine.detachSurface();
    EXPECT_EQ(log.count("surface-released"), 1u);
}

TEST(EngineRendering, DestruktorGibtGeraetVorOberflaecheFrei) {
    CallLog log;
    {
        atelier::Engine engine([&log](atelier::RenderSurface&) { return std::make_unique<FakeDevice>(&log); }, kTestCanvas);
        engine.attachSurface(std::make_unique<LoggingSurface>(&log));
        ASSERT_TRUE(waitUntil([&] { return engine.framesRendered() >= 1; }));
    }
    EXPECT_EQ(log.count("surface-released"), 1u);
    EXPECT_TRUE(keinGeraetUeberlebtSeineOberflaeche(log.entries()));
}

// --- Eingabe ---------------------------------------------------------------

namespace {

std::vector<atelier::InputSample> moves(size_t count) {
    std::vector<atelier::InputSample> samples(count);
    for (size_t i = 0; i < count; ++i) {
        samples[i].phase = atelier::InputPhase::Move;
        samples[i].x = static_cast<float>(i);
        samples[i].timestampNanos = static_cast<int64_t>(i);
    }
    return samples;
}

}  // namespace

TEST(EngineInput, RenderThreadHoltSamplesAbUndZeichnet) {
    RenderingEngine r;
    r.engine.attachSurface(std::make_unique<LoggingSurface>(&r.log));
    ASSERT_TRUE(waitUntil([&] { return r.engine.framesRendered() >= 1; }));
    const auto before = r.engine.framesRendered();

    const auto samples = moves(100);
    EXPECT_EQ(r.engine.pushInput(samples.data(), samples.size()), 100u);

    ASSERT_TRUE(waitUntil([&] { return r.engine.inputStats().received == 100; }));
    ASSERT_TRUE(waitUntil([&] { return r.engine.framesRendered() > before; }));
    EXPECT_EQ(r.engine.inputStats().dropped, 0u);
}

TEST(EngineInput, OhneOberflaecheWirdEingabeTrotzdemAbgeholt) {
    RenderingEngine r;
    const auto samples = moves(10);
    r.engine.pushInput(samples.data(), samples.size());
    ASSERT_TRUE(waitUntil([&] { return r.engine.inputStats().received == 10; }));
    EXPECT_EQ(r.engine.framesRendered(), 0u);
    EXPECT_EQ(r.log.count("device-created"), 0u);
}

TEST(EngineInput, VolleWarteschlangeZaehltVerworfeneSamples) {
    atelier::Engine engine;  // ohne Render-Thread: niemand leert die Warteschlange
    const auto samples = moves(atelier::Engine::kInputCapacity + 5);
    EXPECT_EQ(engine.pushInput(samples.data(), samples.size()), atelier::Engine::kInputCapacity);
    EXPECT_EQ(engine.pushInput(samples.data(), 3), 0u);
    EXPECT_EQ(engine.inputStats().dropped, 8u);
    EXPECT_EQ(engine.inputStats().received, 0u);
}

TEST(EngineInput, DauerfeuerWaehrendOberflaechenwechselnVerliertNichts) {
    RenderingEngine r;
    const auto samples = moves(16);
    uint64_t pushed = 0;
    for (int i = 0; i < 300; ++i) {
        if (i % 50 == 0) r.engine.attachSurface(std::make_unique<LoggingSurface>(&r.log));
        if (i % 75 == 0) r.engine.detachSurface();
        pushed += r.engine.pushInput(samples.data(), samples.size());
    }
    ASSERT_TRUE(waitUntil([&] { return r.engine.inputStats().received == pushed; }));
    EXPECT_EQ(pushed + r.engine.inputStats().dropped, 300u * 16u);
    r.engine.detachSurface();
    EXPECT_TRUE(keinGeraetUeberlebtSeineOberflaeche(r.log.entries()));
}

// --- Ebenen ---------------------------------------------------------------------

TEST(EngineLayers, StapelWirdAufDemRenderThreadAngewendet) {
    RenderingEngine r;
    atelier::LayerStack stack;
    stack.layers = {{1, true, 1.0f}, {2, true, 0.5f}, {3, false, 1.0f}};
    stack.activeId = 2;
    r.engine.setLayers(stack);
    ASSERT_TRUE(waitUntil([&] { return r.engine.appliedLayerCount() == 3; }));
}

TEST(EngineLayers, NurDerJuengsteStapelZaehlt) {
    RenderingEngine r;
    for (int n = 1; n <= 20; ++n) {
        atelier::LayerStack stack;
        for (int i = 1; i <= n; ++i) stack.layers.push_back({i, true, 1.0f});
        stack.activeId = n;
        r.engine.setLayers(stack);
    }
    ASSERT_TRUE(waitUntil([&] { return r.engine.appliedLayerCount() == 20; }));
}

// --- Pipette (Spec 05 §2) ---------------------------------------------------------------

TEST(EngineColorSample, AnfrageWirdNachDemFrameBeantwortet) {
    RenderingEngine r;
    r.engine.attachSurface(std::make_unique<LoggingSurface>(&r.log));
    ASSERT_TRUE(waitUntil([&] { return r.engine.framesRendered() >= 1; }));
    atelier::Engine::ColorSample sample;
    EXPECT_FALSE(r.engine.takeColorSample(sample)) << "ohne Anfrage kein Ergebnis";

    // Mitte der Oberfläche liegt auf der eingepassten Leinwand; die Attrappe liest überall 0x7F.
    const uint64_t first = r.engine.requestColorSample(320.0f, 240.0f, false, 3);
    ASSERT_TRUE(waitUntil([&] { return r.engine.takeColorSample(sample); }));
    EXPECT_EQ(sample.serial, first);
    EXPECT_TRUE(sample.inside);
    EXPECT_NEAR(sample.color.a, 127.0f / 255.0f, 1e-3f);
    EXPECT_NEAR(sample.color.r, 1.0f, 1e-3f) << "nicht premultiplied";
    EXPECT_FALSE(r.engine.takeColorSample(sample)) << "nur einmal abholbar";

    const uint64_t outside = r.engine.requestColorSample(1.0f, 1.0f, true, 1);
    ASSERT_TRUE(waitUntil([&] { return r.engine.takeColorSample(sample); }));
    EXPECT_EQ(sample.serial, outside);
    EXPECT_FALSE(sample.inside);
}

// --- Speichern (Spec 09 §1) ---------------------------------------------------------------

TEST(EngineSave, ExportWartetAufDenRenderThread) {
    RenderingEngine r;
    r.engine.attachSurface(std::make_unique<LoggingSurface>(&r.log));
    ASSERT_TRUE(waitUntil([&] { return r.engine.framesRendered() >= 1; }));
    const auto empty = r.engine.exportTiles({});
    ASSERT_TRUE(empty.has_value());
    EXPECT_TRUE(empty->tiles.empty()) << "nichts gemalt";
    EXPECT_TRUE(empty->thumbnail.empty()) << "keins verlangt";
    const auto withThumb = r.engine.exportTiles({}, 32);
    ASSERT_TRUE(withThumb.has_value());
    EXPECT_EQ(withThumb->thumbnailWidth, 32);
    EXPECT_EQ(withThumb->thumbnailHeight, 32);
    EXPECT_EQ(withThumb->thumbnail.size(), 32u * 32u * 4u);
    atelier::Engine host;  // ohne Render-Thread
    EXPECT_FALSE(host.exportTiles({}).has_value());
}

TEST(EngineSave, BildLesenLaesstDenSpeicherstandUnberuehrt) {
    RenderingEngine r;
    r.engine.attachSurface(std::make_unique<LoggingSurface>(&r.log));
    ASSERT_TRUE(waitUntil([&] { return r.engine.framesRendered() >= 1; }));
    const auto image = r.engine.readImage();
    ASSERT_TRUE(image.has_value());
    ASSERT_GT(image->width, 0);
    ASSERT_GT(image->height, 0);
    EXPECT_EQ(image->rgba.size(), static_cast<size_t>(image->width) * static_cast<size_t>(image->height) * 4u);

    // Ein eingefügtes Bild mit einem Pixel oben links belegt genau Tile 0 – auch nach dem Lesen noch ungespeichert.
    std::vector<uint8_t> pixels(image->rgba.size(), 0);
    pixels[(10u * static_cast<size_t>(image->width) + 10u) * 4u + 3u] = 255;
    r.engine.submit(atelier::DocumentCommand::placeImage(1, std::move(pixels)));
    ASSERT_TRUE(r.engine.readImage().has_value());
    const auto saved = r.engine.exportTiles({});
    ASSERT_TRUE(saved.has_value());
    ASSERT_EQ(saved->tiles.size(), 1u);
    EXPECT_EQ(saved->tiles[0].layer, 1);
    EXPECT_EQ(saved->tiles[0].tile, 0);
    atelier::Engine host;
    EXPECT_FALSE(host.readImage().has_value());
}

TEST(EngineDevice, StrichVorDemNeuenGeraetGehtNichtVerloren) {
    // Oberflächenwechsel: das alte Gerät ist freigegeben, das neue entsteht langsam (z. B. Vulkan-Swapchain), die
    // Eingabe wird vorher abgeholt. Der Strich darf beim Anlegen des neuen Geräts nicht verworfen werden.
    CallLog log;
    std::atomic<int> created{0};
    std::atomic<bool> allowDevice{true};
    atelier::Engine engine([&](atelier::RenderSurface&) -> std::unique_ptr<atelier::rhi::Device> {
        while (!allowDevice.load()) std::this_thread::sleep_for(std::chrono::milliseconds(1));
        ++created;
        return std::make_unique<FakeDevice>(&log);
    });
    engine.attachSurface(std::make_unique<FakeSurface>(640, 480, nullptr));
    ASSERT_TRUE(waitUntil([&] { return engine.framesRendered() >= 1; }));
    allowDevice = false;
    engine.attachSurface(std::make_unique<FakeSurface>(640, 480, nullptr));
    atelier::InputSample samples[3];
    const float xs[] = {100.0f, 200.0f, 200.0f};
    const atelier::InputPhase phases[] = {atelier::InputPhase::Down, atelier::InputPhase::Move, atelier::InputPhase::Up};
    for (int k = 0; k < 3; ++k) {
        samples[k].timestampNanos = 1000000 * (k + 1);
        samples[k].x = xs[k];
        samples[k].y = 150.0f;
        samples[k].pressure = 1.0f;
        samples[k].tool = atelier::ToolType::Stylus;
        samples[k].phase = phases[k];
    }
    engine.pushInput(samples, 3);
    std::this_thread::sleep_for(std::chrono::milliseconds(50));
    allowDevice = true;
    const auto exported = engine.exportTiles({}, 0, 5000);
    ASSERT_TRUE(exported.has_value());
    EXPECT_EQ(created.load(), 2);
    EXPECT_FALSE(exported->tiles.empty()) << "der Strich ist gezeichnet und exportiert";
}

TEST(EngineSave, EbeneLesenLiefertLeinwandgroesseUndSetztDenWunschZurueck) {
    RenderingEngine r;
    r.engine.attachSurface(std::make_unique<LoggingSurface>(&r.log));
    ASSERT_TRUE(waitUntil([&] { return r.engine.framesRendered() >= 1; }));
    const auto layer = r.engine.readLayer(1);
    ASSERT_TRUE(layer.has_value());
    EXPECT_EQ(layer->rgba.size(), static_cast<size_t>(layer->width) * static_cast<size_t>(layer->height) * 4u);
    EXPECT_GT(layer->width, 0);
    const auto missing = r.engine.readLayer(99);
    ASSERT_TRUE(missing.has_value());
    EXPECT_TRUE(missing->rgba.empty()) << "unbekannte Ebene";
    EXPECT_FALSE(r.engine.readLayer(0).has_value());
    const auto image = r.engine.readImage();
    ASSERT_TRUE(image.has_value());
    EXPECT_FALSE(image->rgba.empty()) << "danach wieder das ganze Bild";
    atelier::Engine host;
    EXPECT_FALSE(host.readLayer(1).has_value());
}

// --- Ausfall der GPU (Spec 13 §1.1) ---------------------------------------------------

namespace {

/// Engine, deren Geräte auf Knopfdruck ausfallen; ein neues Gerät ist wieder in Ordnung.
struct LosingEngine {
    CallLog log;
    std::atomic<bool> lost{false};
    std::atomic<int> devices{0};
    atelier::Engine engine{[this](atelier::RenderSurface&) {
        lost = false;
        ++devices;
        auto device = std::make_unique<FakeDevice>(&log);
        device->lostFlag = &lost;
        return device;
    }, kTestCanvas};

    void stroke() {
        atelier::InputSample down;
        down.phase = atelier::InputPhase::Down;
        down.x = 320;
        down.y = 240;
        down.pressure = 1.0f;
        down.tool = atelier::ToolType::Stylus;
        atelier::InputSample up = down;
        up.phase = atelier::InputPhase::Up;
        const atelier::InputSample samples[] = {down, up};
        engine.pushInput(samples, 2);
    }
    /// Meldet sich der Ausfall beim nächsten Frame?
    void lose() {
        lost = true;
        engine.requestRender();
    }
};

}  // namespace

TEST(EngineLoss, AusfallBeendetDieSitzungUndSpeichertNichts) {
    LosingEngine e;
    e.engine.attachSurface(std::make_unique<LoggingSurface>(&e.log));
    e.stroke();
    ASSERT_TRUE(waitUntil([&] { return !e.engine.takeStrokeEvents(1).empty(); }));
    e.lose();
    ASSERT_TRUE(waitUntil([&] { return e.engine.sessionLoss() == atelier::Engine::SessionLoss::GpuLost; }));
    EXPECT_FALSE(e.engine.exportTiles({1}, 64, 2000).has_value());
    // Auch eine neue Oberfläche bringt kein leeres Bild, das gespeichert werden könnte.
    e.engine.attachSurface(std::make_unique<LoggingSurface>(&e.log));
    EXPECT_FALSE(e.engine.exportTiles({1}, 0, 2000).has_value());
    EXPECT_EQ(e.devices.load(), 1);
    EXPECT_EQ(e.log.count("device-destroyed"), 1u);
}

TEST(EngineLoss, AusfallImHintergrundWirdBeimFreigebenErkannt) {
    LosingEngine e;
    e.engine.attachSurface(std::make_unique<LoggingSurface>(&e.log));
    e.stroke();
    ASSERT_TRUE(waitUntil([&] { return !e.engine.takeStrokeEvents(1).empty(); }));
    e.lost = true;  // kein Frame dazwischen
    e.engine.detachSurface();
    EXPECT_EQ(e.engine.sessionLoss(), atelier::Engine::SessionLoss::GpuLost);
    EXPECT_FALSE(e.engine.exportTiles({1}, 0, 2000).has_value());
}

TEST(EngineLoss, OhneVerlustGehtEsMitNeuemGeraetWeiter) {
    LosingEngine e;
    e.engine.attachSurface(std::make_unique<LoggingSurface>(&e.log));
    e.stroke();
    ASSERT_TRUE(waitUntil([&] { return !e.engine.takeStrokeEvents(1).empty(); }));
    // Einmal im Hintergrund: danach liegt die Ebene in der Ablage.
    e.engine.detachSurface();
    const uint64_t frames = e.engine.framesRendered();  // vor dem Anhängen: der erste Frame kann sofort fertig sein
    e.engine.attachSurface(std::make_unique<LoggingSurface>(&e.log));
    ASSERT_TRUE(waitUntil([&] { return e.engine.framesRendered() > frames; }));
    e.lose();
    ASSERT_TRUE(waitUntil([&] { return e.devices.load() == 3; }));
    EXPECT_EQ(e.engine.sessionLoss(), atelier::Engine::SessionLoss::None);
    const auto saved = e.engine.exportTiles({1}, 0, 2000);
    ASSERT_TRUE(saved.has_value());
    ASSERT_EQ(saved->tiles.size(), 1u);
    EXPECT_FALSE(saved->tiles[0].data.empty());
    // Fällt das Gerät immer wieder aus, ist nach drei Versuchen Schluss.
    for (int i = 0; i < 3; ++i) {
        const int before = e.devices.load();
        e.lose();
        ASSERT_TRUE(waitUntil([&] {
            return e.devices.load() > before || e.engine.sessionLoss() != atelier::Engine::SessionLoss::None;
        }));
    }
    EXPECT_EQ(e.engine.sessionLoss(), atelier::Engine::SessionLoss::GpuLost);
}

TEST(EngineLoss, OhneGpuSpeicherEndetDieSitzung) {
    CallLog log;
    atelier::Engine engine{[&](atelier::RenderSurface&) {
        auto device = std::make_unique<FakeDevice>(&log);
        device->pagesLeft = 0;
        return device;
    }, kTestCanvas};
    engine.attachSurface(std::make_unique<LoggingSurface>(&log));
    ASSERT_TRUE(waitUntil([&] { return engine.sessionLoss() == atelier::Engine::SessionLoss::OutOfMemory; }));
    EXPECT_FALSE(engine.exportTiles({1}, 0, 2000).has_value());
}

// --- Flüssiges Malen auf schwacher Hardware (Spec 13 §1.3) ---

namespace {

using atelier::InputPhase;
using atelier::InputSample;

/// Takt von Hand.
class ManualVsync : public atelier::VsyncSource {
public:
    explicit ManualVsync(Tick tick) : tick_(std::move(tick)) {}
    void request() override { requested.store(true); }
    void fire(int64_t interval = 16'666'667) {
        if (requested.exchange(false)) tick_(interval);
    }
    std::atomic<bool> requested{false};

private:
    Tick tick_;
};

/// Engine mit Attrappe, deren GPU-Zeit und Rückstand sich steuern lassen.
struct PacedEngine {
    CallLog log;
    std::atomic<int64_t> gpuNanos{1'000'000};
    std::atomic<int> inFlight{0};
    atelier::Engine engine{[this](atelier::RenderSurface&) {
        auto device = std::make_unique<FakeDevice>(&log);
        device->frameNanos = &gpuNanos;
        device->inFlight = &inFlight;
        return device;
    }, atelier::SurfaceSize{512, 512}};
    ManualVsync* vsync = nullptr;

    void withVsync() {
        engine.setVsync([this](atelier::VsyncSource::Tick tick) {
            auto source = std::make_unique<ManualVsync>(std::move(tick));
            vsync = source.get();
            return source;
        });
    }
    void start() {
        engine.attachSurface(std::make_unique<LoggingSurface>(&log));
        ASSERT_TRUE(waitUntil([&] { return engine.framesRendered() > 0; }));
        ASSERT_TRUE(settled());
    }
    /// Kein neues Bild mehr seit 20 ms (Vorschaubilder der Ebenen sind nachgeholt).
    bool settled() {
        return waitUntil([&] {
            if (vsync != nullptr) vsync->fire();
            const uint64_t before = engine.framesRendered();
            std::this_thread::sleep_for(std::chrono::milliseconds(20));
            return engine.framesRendered() == before;
        });
    }
    void stroke(float y, int points = 40) {
        std::vector<InputSample> samples;
        for (int i = 0; i <= points; ++i) {
            InputSample s{};
            s.phase = i == 0 ? InputPhase::Down : i == points ? InputPhase::Up : InputPhase::Move;
            s.x = 120.0f + 400.0f * static_cast<float>(i) / static_cast<float>(points);
            s.y = y;
            s.pressure = 1.0f;
            s.timestampNanos = 1'000'000 * (i + 1);
            samples.push_back(s);
        }
        ASSERT_EQ(engine.pushInput(samples.data(), samples.size()), samples.size());
    }
    void bigBrush() {
        atelier::BrushParams b;
        b.maxDiameter = 300.0f;
        b.spacing = 0.02f;
        engine.setBrush(b);
    }
};

}  // namespace

TEST(EnginePacing, LangsameGpuVerteiltDenStrichAufMehrereBilder) {
    PacedEngine p;
    p.gpuNanos = 400'000'000;
    p.start();
    p.bigBrush();
    p.stroke(200);
    ASSERT_TRUE(waitUntil([&] { return !p.engine.takeStrokeEvents().empty(); }));
    ASSERT_TRUE(p.settled());
    const uint64_t before = p.engine.framesRendered();
    p.engine.takeStrokeStats();
    p.stroke(300);
    p.stroke(400);  // der nächste Strich wartet nicht auf das Ende des vorigen
    size_t events = 0;
    ASSERT_TRUE(waitUntil([&] { return (events += p.engine.takeStrokeEvents().size()) == 2; }));
    EXPECT_GT(p.engine.framesRendered() - before, 10u);
    ASSERT_TRUE(waitUntil([&] { return !p.engine.takeStrokeStats().pending; }));
    EXPECT_EQ(p.engine.inputStats().dropped, 0u);
}

TEST(EnginePacing, FertigzeichnenLiefertJedenAbgesetztenStrich) {
    PacedEngine p;
    p.gpuNanos = 400'000'000;
    p.start();
    EXPECT_TRUE(p.engine.finishStrokes());  // nichts offen
    p.bigBrush();
    for (int round = 0; round < 5; ++round) {
        p.stroke(200);
        p.stroke(300);
        EXPECT_TRUE(p.engine.finishStrokes());
        EXPECT_EQ(p.engine.takeStrokeEvents().size(), 2u) << round;
    }
    Engine idle;
    EXPECT_TRUE(idle.finishStrokes());
}

TEST(EnginePacing, HoechstensEinBildJeTakt) {
    PacedEngine p;
    p.withVsync();
    p.start();
    p.vsync->fire();
    const uint64_t before = p.engine.framesRendered();
    p.engine.requestRender();
    ASSERT_TRUE(waitUntil([&] { return p.engine.framesRendered() == before + 1; }));  // nach einer Pause sofort
    ASSERT_TRUE(waitUntil([&] { return p.vsync->requested.load(); }));
    p.engine.requestRender();
    std::this_thread::sleep_for(std::chrono::milliseconds(30));
    EXPECT_EQ(p.engine.framesRendered(), before + 1);
    p.vsync->fire();
    EXPECT_TRUE(waitUntil([&] { return p.engine.framesRendered() == before + 2; }));
}

TEST(EnginePacing, OhneTaktGehtEsNachKurzerZeitWeiter) {
    // Bildschirm aus: es kommt kein Tick mehr. Das Bild darf trotzdem nicht für immer ausbleiben.
    PacedEngine p;
    p.withVsync();
    p.start();
    p.vsync->fire();
    const uint64_t before = p.engine.framesRendered();
    for (int i = 0; i < 3; ++i) {
        p.engine.requestRender();
        std::this_thread::sleep_for(std::chrono::milliseconds(5));
    }
    EXPECT_TRUE(waitUntil([&] { return p.engine.framesRendered() >= before + 2; }));
}

TEST(EnginePacing, KeinBildSolangeDieGpuZurueckhaengt) {
    PacedEngine p;
    p.withVsync();
    p.start();
    p.vsync->fire();
    const uint64_t before = p.engine.framesRendered();
    p.inFlight = 2;
    p.engine.requestRender();
    for (int i = 0; i < 5; ++i) {
        std::this_thread::sleep_for(std::chrono::milliseconds(5));
        p.vsync->fire();
    }
    EXPECT_EQ(p.engine.framesRendered(), before);
    p.inFlight = 1;
    EXPECT_TRUE(waitUntil([&] {
        p.vsync->fire();
        return p.engine.framesRendered() > before;
    }));
}

TEST(EnginePacing, GebremsteVorschauVerliertKeineEingabe) {
    PacedEngine p;
    p.start();
    p.engine.setPreviewRate(20);
    const uint64_t before = p.engine.framesRendered();
    const uint64_t received = p.engine.inputStats().received;
    const auto begin = std::chrono::steady_clock::now();
    InputSample s{};
    s.pressure = 1.0f;
    s.y = 200.0f;
    for (int i = 0; i < 100; ++i) {
        s.phase = i == 0 ? InputPhase::Down : i == 99 ? InputPhase::Up : InputPhase::Move;
        s.x = 120.0f + 4.0f * static_cast<float>(i);
        s.timestampNanos = 1'000'000 * (i + 1);
        ASSERT_EQ(p.engine.pushInput(&s, 1), 1u);
        std::this_thread::sleep_for(std::chrono::milliseconds(2));
    }
    // Die Punkte sind sofort verarbeitet, nicht erst mit dem nächsten Bild.
    EXPECT_TRUE(waitUntil([&] { return p.engine.inputStats().received == received + 100; }));
    ASSERT_TRUE(waitUntil([&] { return !p.engine.takeStrokeEvents().empty(); }));
    const double seconds = std::chrono::duration<double>(std::chrono::steady_clock::now() - begin).count();
    EXPECT_LE(static_cast<double>(p.engine.framesRendered() - before), seconds * 21.0 + 2.0);
    p.engine.setPreviewRate(0);
    EXPECT_TRUE(p.settled());
}
