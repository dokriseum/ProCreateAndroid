#include <gtest/gtest.h>

#include <memory>
#include <string>
#include <vector>

#include "atelier/engine.h"
#include "atelier/json.h"
#include "atelier/recording.h"
#include "fake_device.h"

using atelier::BrushParams;
using atelier::InputPhase;
using atelier::InputSample;
using atelier::Json;
using atelier::RecordedEvent;
using atelier::Recording;
using atelier::Renderer;
using atelier::SurfaceSize;
using atelier::testing::CallLog;
using atelier::testing::FakeDevice;

namespace {

constexpr SurfaceSize kSurface{1000, 600};

InputSample sample(InputPhase phase, float x, float y, int64_t t) {
    InputSample s;
    s.timestampNanos = t;
    s.phase = phase;
    s.x = x;
    s.y = y;
    s.pressure = 0.7f;
    s.tool = atelier::ToolType::Stylus;
    return s;
}

std::vector<InputSample> zigzag(int64_t start) {
    std::vector<InputSample> v{sample(InputPhase::Down, 300, 300, start)};
    for (int i = 1; i < 40; ++i) {
        v.push_back(sample(InputPhase::Move, 300.0f + 8.0f * static_cast<float>(i), i % 2 ? 320.0f : 300.0f,
                           start + i * 4'000'000));
    }
    v.push_back(sample(InputPhase::Up, 620, 310, start + 40 * 4'000'000));
    return v;
}

/// Eine Aufzeichnung mit allen Ereignisarten.
Recording richRecording() {
    Recording r;
    r.canvas = {512, 384};
    r.tolerance = 3;
    r.description = "Zickzack \"mit\" Körnung";
    RecordedEvent image;
    image.kind = RecordedEvent::Kind::Image;
    image.imageId = 4;
    image.image = {3, 2, {0, 1, 2, 250, 254, 255}};
    r.events.push_back(image);
    RecordedEvent view;
    view.kind = RecordedEvent::Kind::View;
    view.view = atelier::ViewTransform{1.5f, 0.3f, -12.25f, 40.0f, true};
    r.events.push_back(view);
    RecordedEvent brush;
    brush.kind = RecordedEvent::Kind::Brush;
    brush.brush.maxDiameter = 33.0f;
    brush.brush.grain = 4;
    brush.brush.renderMode = atelier::RenderMode::HeavyGlaze;
    brush.brush.pressureTaper.end = 0.4f;
    brush.brush.smoothing.streamLine = 0.6f;
    brush.brush.flipY = true;
    brush.brush.color = {0.1f, 0.2f, 0.3f, 1.0f};
    r.events.push_back(brush);
    RecordedEvent samples;
    samples.kind = RecordedEvent::Kind::Samples;
    samples.surface = kSurface;
    samples.samples = zigzag(1'234'567'890'123'456);
    r.events.push_back(samples);
    RecordedEvent fit;
    fit.kind = RecordedEvent::Kind::View;
    r.events.push_back(fit);
    RecordedEvent guide;
    guide.kind = RecordedEvent::Kind::Guide;
    guide.guide.type = atelier::GuideType::Symmetry;
    guide.guide.assist = true;
    guide.guide.originX = 256.5f;
    guide.guide.originY = 190.0f;
    guide.guide.rotation = 0.25f;
    guide.guide.vanishing = {{1.0f, 2.0f}, {3.0f, 4.0f}};
    guide.guide.symmetry = atelier::SymmetryMode::Radial;
    guide.guide.rotational = true;
    guide.guide.sectors = 5;
    r.events.push_back(guide);
    return r;
}

}  // namespace

TEST(Json, LesenUndSchreibenGehenHinUndZurueck) {
    Json json;
    std::string error;
    ASSERT_TRUE(Json::parse(R"({"a": [1, 2.5, -3e2, true, false, null], "b": {"c": "x\"y\\z\nä"}, "d": []})",
                            json, &error))
        << error;
    EXPECT_EQ(json["a"].array().size(), 6u);
    EXPECT_DOUBLE_EQ(json["a"].array()[2].number(), -300.0);
    EXPECT_TRUE(json["a"].array()[3].boolean());
    EXPECT_TRUE(json["a"].array()[5].isNull());
    EXPECT_EQ(json["b"]["c"].string(), "x\"y\\z\n\xC3\xA4");
    EXPECT_TRUE(json["fehlt"].isNull());
    EXPECT_DOUBLE_EQ(json.get("fehlt", 7.0), 7.0);

    Json again;
    ASSERT_TRUE(Json::parse(json.dump(), again, &error)) << error;
    EXPECT_EQ(again.dump(), json.dump());
}

TEST(Json, ZahlenBleibenExakt) {
    const int64_t nanos = 1'234'567'890'123'456;
    const float f = 0.1f;
    Json json(Json::Array{nanos, f, 3.0f});
    Json back;
    ASSERT_TRUE(Json::parse(json.dump(), back));
    EXPECT_EQ(static_cast<int64_t>(back.array()[0].number()), nanos);
    EXPECT_EQ(static_cast<float>(back.array()[1].number()), f);
    EXPECT_NE(json.dump().find("3"), std::string::npos);
}

TEST(Json, FehlerWerdenErkannt) {
    Json json;
    std::string error;
    for (const char* bad : {"", "{", "[1,]", "{\"a\" 1}", "tru", "\"offen", "[1] 2", "{1: 2}"}) {
        EXPECT_FALSE(Json::parse(bad, json, &error)) << bad;
        EXPECT_FALSE(error.empty());
    }
    EXPECT_FALSE(Json::parse(std::string(200, '['), json, &error)) << "zu tief";
}

TEST(Base64, HinUndZurueckFuerAlleRestlaengen) {
    for (size_t n = 0; n < 8; ++n) {
        std::vector<uint8_t> data;
        for (size_t i = 0; i < n; ++i) data.push_back(static_cast<uint8_t>(i * 77 + 3));
        std::vector<uint8_t> back;
        ASSERT_TRUE(atelier::base64Decode(atelier::base64Encode(data), back));
        EXPECT_EQ(back, data) << n;
    }
    EXPECT_EQ(atelier::base64Encode({'M', 'a', 'n'}), "TWFu");
    std::vector<uint8_t> out;
    EXPECT_FALSE(atelier::base64Decode("TW#u", out));
}

TEST(Recording, PinselGehtVerlustfreiHinUndZurueck) {
    BrushParams b;
    b.maxDiameter = 17.5f;
    b.spacing = 0.33f;
    b.renderMode = atelier::RenderMode::IntenseBlending;
    b.shapeInput = atelier::ShapeInput::Azimuth;
    b.grainMode = atelier::GrainMode::Moving;
    b.count = 7;
    b.randomized = true;
    b.invertShape = true;
    b.touchTaper.tip = 0.25f;
    b.smoothing.motionExpression = 0.8f;
    b.grainOffsetJitter = 0.125f;
    b.colorDynamics.stamp.hue = 0.25f;
    b.colorDynamics.roll.secondary = 0.5f;
    b.secondaryColor = {0.25f, 0.5f, 0.75f, 1.0f};
    b.speed.spacing = -0.5f;
    b.wetMix.pull = 0.375f;
    b.wetMix.attack = 0.5f;
    b.dynamics.opacity.pressure = 0.75f;
    b.lasso = atelier::LassoMode::Outline;
    b.paper = false;
    const Json json = atelier::brushToJson(b);
    const BrushParams back = atelier::brushFromJson(json);
    EXPECT_EQ(back.colorDynamics, b.colorDynamics);
    EXPECT_EQ(back.lasso, b.lasso);
    EXPECT_EQ(back.paper, b.paper);
    EXPECT_EQ(back.secondaryColor, b.secondaryColor);
    EXPECT_EQ(back.speed, b.speed);
    EXPECT_EQ(back.wetMix, b.wetMix);
    EXPECT_EQ(back.dynamics, b.dynamics);

    BrushParams dual = b;
    auto part = std::make_shared<BrushParams>();
    part->spacing = 0.75f;
    part->scatter = 0.5f;
    dual.secondary = part;
    dual.combineMode = atelier::BlendMode::Multiply;
    const BrushParams dualBack = atelier::brushFromJson(atelier::brushToJson(dual));
    ASSERT_TRUE(dualBack.secondary);
    EXPECT_EQ(dualBack.secondary->spacing, 0.75f);
    EXPECT_EQ(dualBack.secondary->scatter, 0.5f);
    EXPECT_EQ(dualBack.combineMode, atelier::BlendMode::Multiply);
    EXPECT_EQ(atelier::brushToJson(dualBack).dump(), atelier::brushToJson(dual).dump());
    EXPECT_EQ(atelier::brushToJson(atelier::brushFromJson(json)).dump(), json.dump());
    // Fehlende Felder behalten die Standardwerte.
    const BrushParams defaults = atelier::brushFromJson(Json(Json::Object{}));
    EXPECT_EQ(atelier::brushToJson(defaults).dump(), atelier::brushToJson(BrushParams{}).dump());
}

TEST(Recording, AufzeichnungGehtVerlustfreiHinUndZurueck) {
    const Recording r = richRecording();
    const std::string text = r.toJson().dump();
    Json json;
    ASSERT_TRUE(Json::parse(text, json));
    Recording back;
    std::string error;
    ASSERT_TRUE(Recording::fromJson(json, back, &error)) << error;
    EXPECT_EQ(back.toJson().dump(), text);
    EXPECT_EQ(back.canvas, (SurfaceSize{512, 384}));
    EXPECT_EQ(back.tolerance, 3);
    ASSERT_EQ(back.events.size(), 6u);
    EXPECT_EQ(back.events[5].guide.symmetry, atelier::SymmetryMode::Radial);
    EXPECT_EQ(back.events[5].guide.sectors, 5);
    EXPECT_EQ(back.events[5].guide.vanishing.size(), 2u);
    EXPECT_EQ(back.events[0].image.gray, (std::vector<uint8_t>{0, 1, 2, 250, 254, 255}));
    EXPECT_FLOAT_EQ(back.events[1].view->originX, -12.25f);
    EXPECT_FALSE(back.events[4].view.has_value());
    EXPECT_EQ(back.events[3].samples.size(), 41u);
    EXPECT_EQ(back.events[3].samples.back().phase, InputPhase::Up);
}

TEST(Recording, FremdeOderNeuereFormateWerdenAbgelehnt) {
    Recording out;
    std::string error;
    EXPECT_FALSE(Recording::fromJson(Json(Json::Object{{"format", "anderes"}}), out, &error));
    Json newer = richRecording().toJson();
    newer.object()["version"] = Json(Recording::kVersion + 1);
    EXPECT_FALSE(Recording::fromJson(newer, out, &error));
    EXPECT_NE(error.find("Version"), std::string::npos);
    // Unbekannte Ereignisse späterer Versionen werden übersprungen.
    Json extra = richRecording().toJson();
    extra.object()["events"].array().push_back(Json(Json::Object{{"type", "zukunft"}}));
    ASSERT_TRUE(Recording::fromJson(extra, out, &error)) << error;
    EXPECT_EQ(out.events.size(), 6u);
}

TEST(Recording, WiedergabeMaltWieDieDirekteEingabe) {
    CallLog logA, logB;
    FakeDevice a(&logA), b(&logB);
    BrushParams brush;
    brush.scatter = 1.0f;
    brush.smoothing.streamLine = 0.5f;
    const std::vector<InputSample> input = zigzag(0);

    Renderer direct;
    direct.init(a);
    direct.setBrush(brush);
    direct.applyInput(input.data(), input.size(), kSurface);
    direct.renderFrame(a, kSurface);

    Recording r;
    RecordedEvent setBrush;
    setBrush.kind = RecordedEvent::Kind::Brush;
    setBrush.brush = brush;
    RecordedEvent samples;
    samples.kind = RecordedEvent::Kind::Samples;
    samples.surface = kSurface;
    samples.samples = input;
    r.events = {setBrush, samples};
    Json json;
    ASSERT_TRUE(Json::parse(r.toJson().dump(), json));
    Recording parsed;
    ASSERT_TRUE(Recording::fromJson(json, parsed));
    Renderer replayed;
    replayed.init(b);
    atelier::replay(parsed, replayed, b);

    ASSERT_FALSE(a.drawnDabs.empty());
    EXPECT_EQ(a.drawnDabs, b.drawnDabs);
    direct.release(nullptr);
    replayed.release(nullptr);
}

TEST(Recording, EngineZeichnetDieZeichenhilfeAuf) {
    CallLog log;
    atelier::Engine engine([&log](atelier::RenderSurface&) { return std::make_unique<FakeDevice>(&log); },
                           SurfaceSize{256, 256});
    engine.startRecording();
    atelier::GuideParams guide;
    guide.type = atelier::GuideType::Symmetry;
    guide.assist = true;
    guide.symmetry = atelier::SymmetryMode::Radial;
    guide.sectors = 12;
    engine.setGuide(guide);
    const std::vector<InputSample> input = zigzag(5);
    ASSERT_EQ(engine.pushInput(input.data(), input.size()), input.size());
    Json json;
    ASSERT_TRUE(Json::parse(engine.stopRecording(), json));
    Recording r;
    ASSERT_TRUE(Recording::fromJson(json, r));
    const RecordedEvent* last = nullptr;
    for (const RecordedEvent& e : r.events) {
        if (e.kind == RecordedEvent::Kind::Samples) break;
        if (e.kind == RecordedEvent::Kind::Guide) last = &e;
    }
    ASSERT_NE(last, nullptr) << "vor der ersten Eingabe";
    EXPECT_EQ(last->guide.sectors, 12);
    EXPECT_TRUE(last->guide.assist);
}

TEST(Recording, EngineZeichnetPinselBilderAnsichtUndEingabeAuf) {
    CallLog log;
    atelier::Engine engine([&log](atelier::RenderSurface&) { return std::make_unique<FakeDevice>(&log); },
                           SurfaceSize{256, 256});
    EXPECT_EQ(engine.stopRecording(), "") << "ohne Aufzeichnung";

    BrushParams before;
    before.maxDiameter = 11.0f;
    engine.setBrush(before);
    engine.defineBrushImage(2, {2, 2, {1, 2, 3, 4}});
    engine.startRecording();
    BrushParams during;
    during.maxDiameter = 22.0f;
    engine.setBrush(during);
    const atelier::ViewTransform view{2.0f, 0.0f, 10.0f, 20.0f};
    engine.setView(&view);
    const std::vector<InputSample> input = zigzag(5);
    ASSERT_EQ(engine.pushInput(input.data(), input.size()), input.size());
    const std::string text = engine.stopRecording();

    Json json;
    std::string error;
    ASSERT_TRUE(Json::parse(text, json, &error)) << error;
    Recording r;
    ASSERT_TRUE(Recording::fromJson(json, r, &error)) << error;
    EXPECT_EQ(r.canvas, (SurfaceSize{256, 256}));
    // Startzustand vorne: das Bild, die Ansicht, dann der Pinsel. Was nach dem Start kam, folgt als Ereignis oder ist
    // – wenn es vor dem Start angewendet wurde – schon Teil des Startzustands. Maßgeblich ist der Stand vor der
    // ersten Eingabe.
    ASSERT_GE(r.events.size(), 4u);
    EXPECT_EQ(r.events[0].kind, RecordedEvent::Kind::Image);
    EXPECT_EQ(r.events[0].imageId, 2);
    EXPECT_EQ(r.events[0].image.gray, (std::vector<uint8_t>{1, 2, 3, 4}));
    EXPECT_EQ(r.events[1].kind, RecordedEvent::Kind::View);
    EXPECT_EQ(r.events[2].kind, RecordedEvent::Kind::Brush);
    const RecordedEvent* lastBrush = nullptr;
    const RecordedEvent* lastView = nullptr;
    for (const RecordedEvent& e : r.events) {
        if (e.kind == RecordedEvent::Kind::Samples) break;
        if (e.kind == RecordedEvent::Kind::Brush) lastBrush = &e;
        if (e.kind == RecordedEvent::Kind::View) lastView = &e;
    }
    ASSERT_NE(lastBrush, nullptr);
    EXPECT_FLOAT_EQ(lastBrush->brush.maxDiameter, 22.0f);
    ASSERT_TRUE(lastView->view.has_value());
    EXPECT_FLOAT_EQ(lastView->view->scale, 2.0f);
    size_t samples = 0;
    for (const RecordedEvent& e : r.events) {
        if (e.kind == RecordedEvent::Kind::Samples) samples += e.samples.size();
    }
    EXPECT_EQ(samples, input.size());

    // Nach dem Ende wird nichts mehr aufgezeichnet.
    engine.pushInput(input.data(), input.size());
    EXPECT_EQ(engine.stopRecording(), "");
}
