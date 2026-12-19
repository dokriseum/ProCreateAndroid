#include <gtest/gtest.h>

#include <algorithm>
#include <cmath>
#include <vector>

#include "atelier/stroke_filter.h"

using atelier::SmoothingParams;
using atelier::StrokeFilter;
using atelier::StrokePoint;

namespace {

constexpr int64_t kStep = 4'000'000;  // 4 ms zwischen Samples (250 Hz)

/// Führt die Punkte mit festem Zeitabstand durch den Filter und beendet am letzten (finish = false: ohne das
/// Aufholen zum Endpunkt).
std::vector<StrokePoint> run(StrokeFilter& filter, const std::vector<StrokePoint>& points, bool finish = true) {
    std::vector<StrokePoint> out;
    filter.begin(points.front(), 0, out);
    for (size_t i = 1; i < points.size(); ++i) filter.add(points[i], static_cast<int64_t>(i) * kStep, out);
    if (finish) filter.finish(points.back(), out);
    return out;
}

std::vector<StrokePoint> line(float x0, float x1, float step, float y = 0.0f) {
    std::vector<StrokePoint> points;
    for (float x = x0; x <= x1 + 1e-3f; x += step) points.push_back({x, y, 1.0f});
    return points;
}

}  // namespace

TEST(StrokeFilter, OhneGlaettungBleibtEineGeradeGeradeUndEndetAmEndpunkt) {
    StrokeFilter filter;
    const std::vector<StrokePoint> out = run(filter, line(0, 100, 10));
    ASSERT_GE(out.size(), 50u);  // in 2-px-Stücken
    for (const StrokePoint& p : out) EXPECT_NEAR(p.y, 0.0f, 1e-4f);
    for (size_t i = 1; i < out.size(); ++i) EXPECT_GT(out[i].x, out[i - 1].x);
    EXPECT_FLOAT_EQ(out.back().x, 100.0f);
}

TEST(StrokeFilter, KurveLaeuftDurchDieStuetzpunkte) {
    StrokeFilter filter;
    const std::vector<StrokePoint> controls = {{0, 0}, {40, 0}, {40, 40}, {0, 40}, {0, 80}};
    const std::vector<StrokePoint> out = run(filter, controls);
    for (const StrokePoint& c : controls) {
        const bool hit = std::any_of(out.begin(), out.end(), [&](const StrokePoint& p) {
            return std::hypot(p.x - c.x, p.y - c.y) < 1e-3f;
        });
        EXPECT_TRUE(hit) << c.x << "," << c.y;
    }
    // Zwischen den Stützpunkten gebogen statt gerade: die Ecke bei (40, 0) wird überschwungen.
    const float maxX = std::max_element(out.begin(), out.end(), [](auto& a, auto& b) { return a.x < b.x; })->x;
    EXPECT_GT(maxX, 40.5f);
    for (const StrokePoint& p : out) {
        EXPECT_FALSE(std::isnan(p.x));
        EXPECT_LT(maxX, 50.0f) << "zentripetal: kein weites Ausschwingen";
    }
}

TEST(StrokeFilter, LetztesKurvenstueckWartetAufDenNaechstenPunkt) {
    StrokeFilter filter;
    std::vector<StrokePoint> out;
    filter.begin({0, 0}, 0, out);
    ASSERT_EQ(out.size(), 1u);
    out.clear();
    filter.add({10, 0}, kStep, out);
    EXPECT_TRUE(out.empty());
    std::vector<StrokePoint> tail;
    filter.previewTail(tail);
    ASSERT_EQ(tail.size(), 1u);
    EXPECT_FLOAT_EQ(tail[0].x, 10.0f);
    filter.add({20, 0}, 2 * kStep, out);
    ASSERT_FALSE(out.empty());
    EXPECT_FLOAT_EQ(out.back().x, 10.0f);
}

TEST(StrokeFilter, StreamLineHaengtNachUndHoltAmEndeAuf) {
    SmoothingParams params;
    params.streamLine = 1.0f;
    StrokeFilter filter(params);
    std::vector<StrokePoint> out;
    filter.begin({0, 0}, 0, out);
    // Der Stift springt auf x = 100 und bleibt dort.
    for (int i = 1; i <= 10; ++i) filter.add({100, 0}, i * kStep, out);
    std::vector<StrokePoint> tail;
    filter.previewTail(tail);
    ASSERT_FALSE(tail.empty());
    EXPECT_LT(tail.back().x, 50.0f) << "40 ms bei 120 ms Zeitkonstante: noch weit zurück";
    EXPECT_GT(tail.back().x, 10.0f);
    filter.finish({100, 0}, out);
    EXPECT_FLOAT_EQ(out.back().x, 100.0f);
}

TEST(StrokeFilter, DruckStreamLineGlaettetNurDenDruck) {
    SmoothingParams params;
    params.streamLinePressure = 1.0f;
    StrokeFilter filter(params);
    std::vector<StrokePoint> out;
    filter.begin({0, 0, 0.2f}, 0, out);
    for (int i = 1; i <= 5; ++i) filter.add({static_cast<float>(i) * 10.0f, 0, 1.0f}, i * kStep, out);
    ASSERT_GE(out.size(), 2u);
    EXPECT_LT(out.back().pressure, 0.6f);
    EXPECT_GT(out.back().pressure, 0.2f);
    EXPECT_NEAR(out.back().x, 40.0f, 1e-3f) << "Lage unverändert, nur ein Stück Verzögerung der Kurve";
}

TEST(StrokeFilter, StabilisierungUndBewegungsfilterDaempfenZittern) {
    // Zickzack ±5 px quer zur Bewegung.
    std::vector<StrokePoint> zigzag;
    for (int i = 0; i <= 60; ++i) zigzag.push_back({static_cast<float>(i) * 3.0f, (i % 2 == 0 ? 5.0f : -5.0f), 1.0f});
    const auto amplitude = [&](SmoothingParams params) {
        StrokeFilter filter(params);
        const std::vector<StrokePoint> out = run(filter, zigzag, /* finish = */ false);
        float maxY = 0.0f;
        for (size_t i = out.size() / 4; i < out.size(); ++i) maxY = std::max(maxY, std::abs(out[i].y));
        return maxY;
    };
    const float raw = amplitude({});
    SmoothingParams stabilized;
    stabilized.stabilization = 1.0f;
    SmoothingParams filtered;
    filtered.motionFilter = 1.0f;
    SmoothingParams expressive;
    expressive.motionFilter = 0.5f;
    expressive.motionExpression = 1.0f;
    SmoothingParams halfFiltered;
    halfFiltered.motionFilter = 0.5f;
    EXPECT_GE(raw, 4.9f);
    EXPECT_LT(amplitude(stabilized), 1.0f);
    EXPECT_LT(amplitude(filtered), 2.0f);
    EXPECT_GT(amplitude(expressive), amplitude(halfFiltered)) << "Ausdruck bringt Bewegung zurück";
}

TEST(StrokeFilter, WinzigeBewegungenWerdenZusammengefasst) {
    StrokeFilter filter;
    std::vector<StrokePoint> points;
    for (int i = 0; i <= 50; ++i) points.push_back({static_cast<float>(i) * 0.1f, 0, 1.0f});
    const std::vector<StrokePoint> out = run(filter, points);
    for (const StrokePoint& p : out) EXPECT_FALSE(std::isnan(p.x));
    EXPECT_FLOAT_EQ(out.back().x, 5.0f);
}

TEST(StrokeFilter, GeschwindigkeitSteigtMitDemTempoUndFaelltImStillstand) {
    StrokeFilter filter;
    std::vector<StrokePoint> out;
    filter.begin({0, 0, 1.0f}, 0, out);
    EXPECT_EQ(out.front().speed, 0.0f);
    // 10 px alle 4 ms = 2500 px/s = schnell.
    float x = 0.0f;
    for (int i = 1; i <= 60; ++i) {
        x += 10.0f;
        out.clear();
        filter.add({x, 0, 1.0f}, i * kStep, out);
    }
    ASSERT_FALSE(out.empty());
    EXPECT_GT(out.back().speed, 0.9f);
    for (int i = 61; i <= 200; ++i) {
        out.clear();
        filter.add({x, 0.0f, 1.0f}, i * kStep, out);
    }
    std::vector<StrokePoint> tail;
    filter.finish({x + 1.0f, 0, 1.0f}, tail);
    ASSERT_FALSE(tail.empty());
    EXPECT_LT(tail.back().speed, 0.05f) << "nach dem Stillstand langsam";
}

TEST(StrokeFilter, GeschwindigkeitsdistanzLegtFestWasAlsSchnellGilt) {
    // 5 px alle 4 ms = 1250 px/s: beim Standard (2500) halb schnell, bei 1250 voll.
    auto speedAt = [](float fast) {
        StrokeFilter filter;
        filter.setFastSpeed(fast);
        std::vector<StrokePoint> out;
        filter.begin({0, 0, 1.0f}, 0, out);
        float x = 0.0f;
        for (int i = 1; i <= 80; ++i) {
            x += 5.0f;
            out.clear();
            filter.add({x, 0, 1.0f}, i * kStep, out);
        }
        return out.empty() ? -1.0f : out.back().speed;
    };
    EXPECT_NEAR(speedAt(StrokeFilter::kFastSpeedPx), 0.5f, 0.05f);
    EXPECT_GT(speedAt(1250.0f), 0.95f);
    EXPECT_NEAR(speedAt(5000.0f), 0.25f, 0.05f);
    StrokeFilter filter;
    filter.setFastSpeed(0.0f);
    EXPECT_EQ(filter.fastSpeed(), StrokeFilter::kFastSpeedPx) << "ungültige Werte fallen auf den Standard zurück";
}
