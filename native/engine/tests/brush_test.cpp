#include <gtest/gtest.h>

#include <cmath>
#include <random>
#include <vector>

#include "atelier/brush.h"

using atelier::BrushParams;
using atelier::StrokeBuilder;
using atelier::StrokePoint;
using atelier::rhi::DabInstance;

namespace {

/// Pinsel mit runden Zahlen: Durchmesser 20 bei vollem Druck, Abstand 2 px.
BrushParams testBrush() {
    BrushParams brush;
    brush.maxDiameter = 20.0f;
    brush.minDiameterRatio = 0.1f;
    brush.spacing = 0.1f;
    brush.flow = 0.8f;
    return brush;
}

}  // namespace

TEST(StrokeBuilder, BeginSetztEinenDabAufDenStartpunkt) {
    StrokeBuilder stroke(testBrush());
    std::vector<DabInstance> dabs;
    stroke.begin({5, 7, 1.0f}, dabs);
    ASSERT_EQ(dabs.size(), 1u);
    EXPECT_EQ(dabs[0], (DabInstance{5, 7, 10.0f, 0.8f}));
    EXPECT_TRUE(stroke.active());
}

TEST(StrokeBuilder, GeradeLinieMitGleichmaessigemAbstand) {
    StrokeBuilder stroke(testBrush());
    std::vector<DabInstance> dabs;
    stroke.begin({0, 0, 1.0f}, dabs);
    stroke.moveTo({100, 0, 1.0f}, dabs);

    ASSERT_EQ(dabs.size(), 51u);  // Start + alle 2 px
    for (size_t i = 0; i < dabs.size(); ++i) {
        EXPECT_NEAR(dabs[i].x, 2.0f * static_cast<float>(i), 1e-3f);
        EXPECT_FLOAT_EQ(dabs[i].y, 0.0f);
    }
}

TEST(StrokeBuilder, AbstandLaeuftUeberSegmentgrenzenWeiter) {
    StrokeBuilder stroke(testBrush());
    std::vector<DabInstance> dabs;
    stroke.begin({0, 0, 1.0f}, dabs);
    stroke.moveTo({3, 0, 1.0f}, dabs);  // Dab bei 2, Rest 1 px
    stroke.moveTo({6, 0, 1.0f}, dabs);  // Dabs bei 4 und 6
    ASSERT_EQ(dabs.size(), 4u);
    EXPECT_NEAR(dabs[1].x, 2.0f, 1e-4f);
    EXPECT_NEAR(dabs[2].x, 4.0f, 1e-4f);
    EXPECT_NEAR(dabs[3].x, 6.0f, 1e-4f);
}

TEST(StrokeBuilder, ZerlegungDerEingabeAendertDieDabsNicht) {
    // Eine Kurve aus 400 Punkten einmal am Stück, einmal in zufällig zerstückelten Events.
    std::vector<StrokePoint> path;
    for (int i = 0; i <= 400; ++i) {
        const float t = static_cast<float>(i) / 400.0f;
        path.push_back({300.0f * t, 80.0f * std::sin(t * 6.0f), 0.3f + 0.7f * t});
    }
    std::vector<StrokePoint> fine;  // jeder Abschnitt zusätzlich unterteilt
    std::mt19937 rng(42);
    std::uniform_int_distribution<int> parts(1, 5);
    fine.push_back(path[0]);
    for (size_t i = 1; i < path.size(); ++i) {
        const int n = parts(rng);
        for (int k = 1; k <= n; ++k) {
            const float t = static_cast<float>(k) / static_cast<float>(n);
            fine.push_back({path[i - 1].x + (path[i].x - path[i - 1].x) * t,
                            path[i - 1].y + (path[i].y - path[i - 1].y) * t,
                            path[i - 1].pressure + (path[i].pressure - path[i - 1].pressure) * t});
        }
    }

    auto run = [](const std::vector<StrokePoint>& points) {
        StrokeBuilder stroke(testBrush());
        std::vector<DabInstance> dabs;
        stroke.begin(points[0], dabs);
        for (size_t i = 1; i < points.size(); ++i) stroke.moveTo(points[i], dabs);
        return dabs;
    };
    const auto coarse = run(path);
    const auto split = run(fine);

    ASSERT_EQ(coarse.size(), split.size());
    for (size_t i = 0; i < coarse.size(); ++i) {
        EXPECT_NEAR(coarse[i].x, split[i].x, 0.01f) << "Dab " << i;
        EXPECT_NEAR(coarse[i].y, split[i].y, 0.01f) << "Dab " << i;
        EXPECT_NEAR(coarse[i].radius, split[i].radius, 0.01f) << "Dab " << i;
    }
}

TEST(StrokeBuilder, DruckSteuertGroesseUndAbstand) {
    StrokeBuilder stroke(testBrush());
    EXPECT_FLOAT_EQ(stroke.diameterFor(1.0f), 20.0f);
    EXPECT_FLOAT_EQ(stroke.diameterFor(0.0f), 2.0f);
    EXPECT_FLOAT_EQ(stroke.diameterFor(0.5f), 11.0f);
    EXPECT_FLOAT_EQ(stroke.diameterFor(-3.0f), 2.0f);  // begrenzt
    EXPECT_FLOAT_EQ(stroke.diameterFor(4.0f), 20.0f);
    EXPECT_FLOAT_EQ(stroke.spacingFor(1.0f), 2.0f);
    EXPECT_FLOAT_EQ(stroke.spacingFor(0.0f), StrokeBuilder::kMinSpacingPx);  // 0,2 px liegt unter der Untergrenze
}

TEST(StrokeBuilder, DruckWirdEntlangDesSegmentsInterpoliert) {
    StrokeBuilder stroke(testBrush());
    std::vector<DabInstance> dabs;
    stroke.begin({0, 0, 0.0f}, dabs);
    stroke.moveTo({100, 0, 1.0f}, dabs);
    ASSERT_GT(dabs.size(), 3u);
    for (size_t i = 1; i < dabs.size(); ++i) {
        EXPECT_GE(dabs[i].radius, dabs[i - 1].radius);  // wächst mit dem Druck
        const float expected = stroke.diameterFor(dabs[i].x / 100.0f) * 0.5f;
        EXPECT_NEAR(dabs[i].radius, expected, 1e-3f);
    }
}

TEST(StrokeBuilder, StillstandErzeugtKeineDabs) {
    StrokeBuilder stroke(testBrush());
    std::vector<DabInstance> dabs;
    stroke.begin({10, 10, 0.5f}, dabs);
    stroke.moveTo({10, 10, 0.9f}, dabs);
    EXPECT_EQ(dabs.size(), 1u);
    stroke.moveTo({12, 10, 0.9f}, dabs);  // der Druck des Stillstands gilt weiter
    EXPECT_NEAR(dabs.back().radius, stroke.diameterFor(0.9f) * 0.5f, 1e-4f);
}

TEST(StrokeBuilder, OhneBeginPassiertNichts) {
    StrokeBuilder stroke(testBrush());
    std::vector<DabInstance> dabs;
    stroke.moveTo({50, 50, 1.0f}, dabs);
    EXPECT_TRUE(dabs.empty());
    stroke.begin({0, 0, 1.0f}, dabs);
    stroke.end();
    stroke.moveTo({50, 0, 1.0f}, dabs);
    EXPECT_EQ(dabs.size(), 1u);
    EXPECT_FALSE(stroke.active());
}

TEST(StrokeBuilder, WinzigerPinselBleibtBeimMindestabstand) {
    BrushParams brush = testBrush();
    brush.maxDiameter = 0.5f;
    StrokeBuilder stroke(brush);
    std::vector<DabInstance> dabs;
    stroke.begin({0, 0, 1.0f}, dabs);
    stroke.moveTo({10, 0, 1.0f}, dabs);
    EXPECT_EQ(dabs.size(), 41u);  // 10 px / 0,25 px + Start
}
