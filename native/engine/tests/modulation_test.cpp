// Modulationssystem (Spec 03 §3.0): Kurven, Faktoren und ihre Wirkung pro Dab.

#include <gtest/gtest.h>

#include <cmath>
#include <vector>

#include "atelier/brush.h"
#include "atelier/modulation.h"
#include "atelier/recording.h"
#include "atelier/stroke_filter.h"

using atelier::BrushParams;
using atelier::Curve;
using atelier::Modulation;
using atelier::PenDynamics;
using atelier::PenInput;
using atelier::StrokeBuilder;
using atelier::StrokePoint;
using atelier::rhi::DabInstance;

namespace {

constexpr float kHalfPi = 1.5707963f;

Curve curve(std::vector<float> xy) { return Curve::of(xy.data(), static_cast<int32_t>(xy.size() / 2)); }

/// Gerader Strich mit festen Stift-Werten; liefert alle Dabs.
std::vector<DabInstance> line(const BrushParams& brush, float pressure, float tilt, float roll = 0.0f) {
    StrokeBuilder builder(brush);
    std::vector<DabInstance> dabs;
    StrokePoint p{0.0f, 0.0f, pressure, 0.0f, tilt, roll};
    builder.begin(p, dabs, 7);
    p.x = 200.0f;
    builder.moveTo(p, dabs);
    builder.finish(dabs);
    return dabs;
}

}  // namespace

TEST(Curve, OhnePunkteDiagonaleSonstStueckweiseLinear) {
    const Curve diagonal;
    EXPECT_FLOAT_EQ(diagonal(0.3f), 0.3f);
    EXPECT_FLOAT_EQ(diagonal(-1.0f), 0.0f);
    const Curve c = curve({0, 0, 0.5f, 0.8f, 1, 1});
    EXPECT_EQ(c.count, 3);
    EXPECT_FLOAT_EQ(c(0.25f), 0.4f);
    EXPECT_FLOAT_EQ(c(0.75f), 0.9f);
    EXPECT_FLOAT_EQ(c(2.0f), 1.0f);
    // Fallende Kurve: mehr Druck = weniger Wirkung.
    EXPECT_FLOAT_EQ(curve({0, 1, 1, 0})(0.25f), 0.75f);
}

TEST(Curve, UngueltigeEingabenErgebenDieDiagonale) {
    EXPECT_EQ(curve({0, 0}).count, 0) << "ein Punkt";
    EXPECT_EQ(curve({0, 0, 0.6f, 1, 0.5f, 1}).count, 0) << "x nicht aufsteigend";
    EXPECT_EQ(curve({0, 0, 0.1f, 0.1f, 0.2f, 0.2f, 0.3f, 0.3f, 0.4f, 0.4f, 0.5f, 0.5f, 1, 1}).count, 0) << "zu viele";
    EXPECT_EQ(curve({0, 0, 1, NAN}).count, 0);
    const Curve clamped = curve({-1, 2, 1, 1});
    EXPECT_FLOAT_EQ(clamped.xy[0], 0.0f);
    EXPECT_FLOAT_EQ(clamped.xy[1], 1.0f);
}

TEST(Modulation, DruckNeigungUndDrehung) {
    const Modulation neutral;
    EXPECT_FALSE(neutral.active());
    EXPECT_FLOAT_EQ(neutral.factor({0.0f, kHalfPi, 3.0f}), 1.0f);

    Modulation pressure;
    pressure.pressure = 0.85f;
    EXPECT_NEAR(pressure.factor({0.0f}), 0.15f, 1e-6f);
    EXPECT_NEAR(pressure.factor({0.5f}), 0.575f, 1e-6f);
    EXPECT_FLOAT_EQ(pressure.factor({1.0f}), 1.0f);

    Modulation tilt;
    tilt.tilt = 1.0f;
    tilt.tiltAngle = 0.5f;
    EXPECT_FLOAT_EQ(tilt.factor({1.0f, 0.4f}), 1.0f) << "unter der Schwelle keine Wirkung";
    EXPECT_NEAR(tilt.factor({1.0f, kHalfPi}), 0.0f, 1e-5f);
    tilt.tilt = -1.0f;
    EXPECT_NEAR(tilt.factor({1.0f, kHalfPi}), 2.0f, 1e-5f) << "negativ verstärkt bis zum Doppelten";

    Modulation roll;
    roll.roll = 1.0f;
    EXPECT_FLOAT_EQ(roll.factor({1.0f, 0.0f, 0.0f}), 1.0f);
    EXPECT_NEAR(roll.factor({1.0f, 0.0f, 3.14159265f}), 0.0f, 1e-6f);
}

TEST(PenDynamics, StandardEntsprichtDerBisherigenGroessenspanne) {
    const PenDynamics dynamics;
    EXPECT_FLOAT_EQ(dynamics.size.pressure, 0.85f);
    for (int32_t i = 1; i < PenDynamics::kCount; ++i) EXPECT_FALSE(dynamics.at(i).active()) << PenDynamics::name(i);
    BrushParams brush;
    brush.setMinDiameterRatio(0.4f);
    StrokeBuilder builder(brush);
    EXPECT_NEAR(builder.diameterFor(0.0f), brush.maxDiameter * 0.4f, 1e-4f);
    EXPECT_NEAR(builder.diameterFor(0.5f), brush.maxDiameter * 0.7f, 1e-4f);
}

TEST(StrokeBuilderDynamics, NeigungMachtBreiterUndHeller) {
    BrushParams brush;
    brush.setMinDiameterRatio(1.0f);
    brush.spacing = 0.25f;
    brush.dynamics.size.tilt = -1.0f;
    brush.dynamics.size.tiltAngle = 0.0f;
    brush.dynamics.flow.tilt = 0.5f;
    brush.dynamics.flow.tiltAngle = 0.0f;
    const auto upright = line(brush, 1.0f, 0.0f);
    const auto tilted = line(brush, 1.0f, kHalfPi);
    ASSERT_FALSE(upright.empty());
    EXPECT_FLOAT_EQ(upright.front().radius, brush.maxDiameter * 0.5f);
    EXPECT_NEAR(tilted.front().radius, brush.maxDiameter, 1e-4f);
    EXPECT_NEAR(tilted.front().opacity, 0.5f, 1e-5f);
    EXPECT_LT(tilted.size(), upright.size()) << "Abstand richtet sich nach der größeren Spitze";
}

TEST(StrokeBuilderDynamics, DruckkurveSteuertDenFluss) {
    BrushParams brush;
    brush.flow = 0.8f;
    brush.dynamics.flow.pressure = 1.0f;
    brush.dynamics.flow.pressureCurve = curve({0, 0, 0.5f, 0.25f, 1, 1});
    EXPECT_NEAR(line(brush, 0.5f, 0.0f).front().opacity, 0.2f, 1e-5f);
    EXPECT_NEAR(line(brush, 1.0f, 0.0f).front().opacity, 0.8f, 1e-5f);
}

TEST(StrokeBuilderDynamics, RundheitKoernungUndStreuungFolgenDemDruck) {
    BrushParams brush;
    brush.roundness = 1.0f;
    brush.grain = 3;
    brush.grainDepth = 1.0f;
    brush.dynamics.roundness.pressure = 0.5f;
    brush.dynamics.grainDepth.pressure = 1.0f;
    const DabInstance light = line(brush, 0.0f, 0.0f).front();
    const DabInstance firm = line(brush, 1.0f, 0.0f).front();
    EXPECT_NEAR(light.scaleY, 0.5f, 1e-5f);
    EXPECT_FLOAT_EQ(firm.scaleY, 1.0f);
    EXPECT_NEAR(light.depth, 0.0f, 1e-5f);
    EXPECT_FLOAT_EQ(firm.depth, 1.0f);

    // Streuung nur bei Druck: leichte Striche bleiben ungedreht.
    BrushParams scatter;
    scatter.scatter = 1.0f;
    scatter.dynamics.scatter.pressure = 1.0f;
    for (const DabInstance& dab : line(scatter, 0.0f, 0.0f)) EXPECT_FLOAT_EQ(dab.angle, 0.0f);
    bool turned = false;
    for (const DabInstance& dab : line(scatter, 1.0f, 0.0f)) turned = turned || dab.angle != 0.0f;
    EXPECT_TRUE(turned);
}

TEST(StrokeBuilderDynamics, StiftwerteWerdenZwischenPunktenInterpoliert) {
    const StrokePoint a{0, 0, 0.2f, 3.0f, 0.0f, 3.0f};
    const StrokePoint b{10, 0, 0.6f, -3.0f, 1.0f, -3.0f};
    const StrokePoint m = atelier::interpolate(a, b, 0.5f);
    EXPECT_FLOAT_EQ(m.x, 5.0f);
    EXPECT_FLOAT_EQ(m.pressure, 0.4f);
    EXPECT_FLOAT_EQ(m.tilt, 0.5f);
    EXPECT_GT(std::fabs(m.azimuth), 3.0f) << "über den kürzeren Winkel (durch ±π)";
    EXPECT_GT(std::fabs(m.roll), 3.0f);
}

TEST(StrokeFilterDynamics, NeigungUeberlebtGlaettungUndKurve) {
    atelier::StrokeFilter filter;
    atelier::SmoothingParams params;
    params.streamLine = 0.5f;
    filter.setParams(params);
    std::vector<StrokePoint> out;
    filter.begin({0, 0, 1, 0, 1.0f, 0}, 0, out);
    for (int i = 1; i <= 20; ++i) {
        filter.add({static_cast<float>(i * 5), 0, 1, 0, 1.0f, 0}, i * 8'000'000, out);
    }
    filter.finish({100, 0, 1, 0, 1.0f, 0}, out);
    ASSERT_GT(out.size(), 10u);
    for (const StrokePoint& p : out) EXPECT_NEAR(p.tilt, 1.0f, 1e-5f);
}

TEST(RecordingDynamics, KopplungenUndDrehungGehenDurchDieDatei) {
    BrushParams brush;
    brush.dynamics.flow.pressure = 0.7f;
    brush.dynamics.flow.pressureCurve = curve({0, 0, 0.3f, 0.6f, 1, 1});
    brush.dynamics.size.tilt = -0.5f;
    brush.dynamics.scatter.roll = 0.25f;
    const atelier::Json json = atelier::brushToJson(brush);
    EXPECT_TRUE(json["dynamics"].has("flow"));
    EXPECT_FALSE(json["dynamics"].has("roundness")) << "Standard wird weggelassen";
    const BrushParams back = atelier::brushFromJson(json);
    EXPECT_EQ(back.dynamics, brush.dynamics);
    EXPECT_FALSE(atelier::brushToJson(BrushParams{}).has("dynamics"));
}

TEST(RecordingDynamics, AlteAufzeichnungenMitMinDiameterRatio) {
    atelier::Json json;
    ASSERT_TRUE(atelier::Json::parse(R"({"maxDiameter": 30, "minDiameterRatio": 1})", json));
    const BrushParams brush = atelier::brushFromJson(json);
    EXPECT_FLOAT_EQ(brush.dynamics.size.pressure, 0.0f);
    EXPECT_FLOAT_EQ(StrokeBuilder(brush).diameterFor(0.0f), 30.0f);
}

TEST(RecordingDynamics, DrehungUmDieStiftachseNurWennGemeldet) {
    atelier::Recording recording;
    atelier::RecordedEvent e;
    e.kind = atelier::RecordedEvent::Kind::Samples;
    e.surface = {100, 100};
    atelier::InputSample plain;
    plain.phase = atelier::InputPhase::Down;
    atelier::InputSample rolled = plain;
    rolled.phase = atelier::InputPhase::Up;
    rolled.barrelRoll = 0.75f;
    e.samples = {plain, rolled};
    recording.events.push_back(e);
    const atelier::Json json = recording.toJson();
    const std::string text = json.dump();
    atelier::Recording back;
    ASSERT_TRUE(atelier::Recording::fromJson(json, back));
    ASSERT_EQ(back.events.size(), 1u);
    EXPECT_FLOAT_EQ(back.events[0].samples[0].barrelRoll, 0.0f);
    EXPECT_FLOAT_EQ(back.events[0].samples[1].barrelRoll, 0.75f);
}
