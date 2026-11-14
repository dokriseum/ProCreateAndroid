#include <gtest/gtest.h>

#include <algorithm>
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
    brush.setMinDiameterRatio(0.1f);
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

// --- Form, Körnung und Jitter (M1-BR-02) ----------------------------------------

namespace {

constexpr float kPi = 3.14159265358979f;

std::vector<DabInstance> drawLine(const BrushParams& brush, uint64_t seed, StrokePoint from = {0, 0, 1.0f},
                                  StrokePoint to = {100, 0, 1.0f}) {
    StrokeBuilder stroke(brush);
    std::vector<DabInstance> dabs;
    stroke.begin(from, dabs, seed);
    stroke.moveTo(to, dabs);
    return dabs;
}

BrushParams jitteryBrush() {
    BrushParams brush = testBrush();
    brush.spacingJitter = 0.5f;
    brush.jitterLateral = 0.3f;
    brush.jitterLinear = 0.2f;
    brush.scatter = 1.0f;
    brush.count = 3;
    brush.countJitter = 1.0f;
    brush.randomized = true;
    brush.grain = 1;
    brush.grainDepthJitter = 0.5f;
    brush.grainOffsetJitter = 1.0f;
    return brush;
}

}  // namespace

TEST(StrokeRandom, GleicherSeedGleicheFolgeImHalboffenenIntervall) {
    atelier::StrokeRandom a(42);
    atelier::StrokeRandom b(42);
    atelier::StrokeRandom c(43);
    bool differs = false;
    for (int i = 0; i < 1000; ++i) {
        const float x = a.next();
        EXPECT_EQ(x, b.next());
        EXPECT_GE(x, 0.0f);
        EXPECT_LT(x, 1.0f);
        differs |= x != c.next();
    }
    EXPECT_TRUE(differs);
}

TEST(StrokeBuilder, GleicherSeedErgibtDieselbenDabs) {
    const BrushParams brush = jitteryBrush();
    EXPECT_EQ(drawLine(brush, 7), drawLine(brush, 7));
    EXPECT_NE(drawLine(brush, 7), drawLine(brush, 8));
}

TEST(StrokeBuilder, ZerlegungAendertAuchDieZufallsanteileNicht) {
    const BrushParams brush = jitteryBrush();
    const std::vector<DabInstance> whole = drawLine(brush, 3, {0, 0, 1.0f}, {90, 0, 1.0f});
    StrokeBuilder stroke(brush);
    std::vector<DabInstance> split;
    stroke.begin({0, 0, 1.0f}, split, 3);
    for (int x = 7; x < 90; x += 7) stroke.moveTo({static_cast<float>(x), 0, 1.0f}, split);
    stroke.moveTo({90, 0, 1.0f}, split);
    ASSERT_EQ(whole.size(), split.size());
    for (size_t i = 0; i < whole.size(); ++i) {
        EXPECT_NEAR(whole[i].x, split[i].x, 0.01f) << "Dab " << i;
        EXPECT_NEAR(whole[i].y, split[i].y, 0.01f) << "Dab " << i;
        EXPECT_NEAR(whole[i].angle, split[i].angle, 1e-4f) << "Dab " << i;
    }
}

TEST(StrokeBuilder, DrehungFolgtDemStrichFestOderGegenlaeufig) {
    BrushParams brush = testBrush();
    const StrokePoint down{0, 100, 1.0f};
    for (const float rotation : {1.0f, 0.0f, -1.0f, 0.5f}) {
        brush.rotation = rotation;
        const std::vector<DabInstance> dabs = drawLine(brush, 1, {0, 0, 1.0f}, down);
        ASSERT_GT(dabs.size(), 2u);
        EXPECT_FLOAT_EQ(dabs[0].angle, 0.0f) << "vor der ersten Bewegung ist keine Richtung bekannt";
        EXPECT_NEAR(dabs.back().angle, rotation * kPi / 2, 1e-5f) << rotation;
    }
}

TEST(StrokeBuilder, AzimutStattStrichrichtung) {
    BrushParams brush = testBrush();
    brush.shapeInput = atelier::ShapeInput::Azimuth;
    brush.rotation = 1.0f;
    const std::vector<DabInstance> dabs = drawLine(brush, 1, {0, 0, 1.0f, 0.2f}, {100, 0, 1.0f, 0.6f});
    EXPECT_NEAR(dabs.front().angle, 0.2f, 1e-5f);
    EXPECT_NEAR(dabs[25].angle, 0.4f, 1e-4f);  // Mitte: Azimut interpoliert
    // Über ±π hinweg auf dem kürzeren Weg: in der Mitte zeigt der Stift genau nach unten (π).
    const std::vector<DabInstance> wrap = drawLine(brush, 1, {0, 0, 1.0f, 3.0f}, {100, 0, 1.0f, -3.0f});
    EXPECT_NEAR(std::cos(wrap[25].angle), -1.0f, 1e-3f);
}

TEST(StrokeBuilder, StreuungBleibtImEingestelltenBereich) {
    BrushParams brush = testBrush();
    brush.scatter = 0.25f;  // ±45°
    float minAngle = 10, maxAngle = -10;
    for (const DabInstance& dab : drawLine(brush, 5)) {
        minAngle = std::min(minAngle, dab.angle);
        maxAngle = std::max(maxAngle, dab.angle);
    }
    EXPECT_GE(minAngle, -kPi / 4);
    EXPECT_LE(maxAngle, kPi / 4);
    EXPECT_GT(maxAngle - minAngle, kPi / 4) << "51 Dabs sollten den Bereich weit ausschöpfen";
}

TEST(StrokeBuilder, AnzahlUndAnzahlJitter) {
    BrushParams brush = testBrush();
    brush.count = 4;
    EXPECT_EQ(drawLine(brush, 1).size(), 51u * 4u);
    brush.countJitter = 1.0f;
    const size_t jittered = drawLine(brush, 1).size();
    EXPECT_GE(jittered, 51u);
    EXPECT_LT(jittered, 51u * 4u);
    brush.count = 99;  // begrenzt auf 16
    brush.countJitter = 0.0f;
    EXPECT_EQ(drawLine(brush, 1).size(), 51u * 16u);
}

TEST(StrokeBuilder, JitterQuerUndEntlangDesPfads) {
    BrushParams brush = testBrush();
    brush.jitterLateral = 0.5f;  // ± 10 px quer
    float maxY = 0;
    const std::vector<DabInstance> lateral = drawLine(brush, 9);
    for (size_t i = 0; i < lateral.size(); ++i) {
        EXPECT_NEAR(lateral[i].x, 2.0f * static_cast<float>(i), 1e-3f) << "entlang unverändert";
        maxY = std::max(maxY, std::abs(lateral[i].y));
    }
    EXPECT_LE(maxY, 10.0f);
    EXPECT_GT(maxY, 5.0f);

    brush.jitterLateral = 0.0f;
    brush.jitterLinear = 0.25f;  // ± 5 px entlang
    float maxDx = 0;
    const std::vector<DabInstance> linear = drawLine(brush, 9);
    for (size_t i = 0; i < linear.size(); ++i) {
        EXPECT_FLOAT_EQ(linear[i].y, 0.0f);
        maxDx = std::max(maxDx, std::abs(linear[i].x - 2.0f * static_cast<float>(i)));
    }
    EXPECT_LE(maxDx, 5.0f);
    EXPECT_GT(maxDx, 2.5f);
}

TEST(StrokeBuilder, AbstandJitterVariiertDenAbstand) {
    BrushParams brush = testBrush();
    brush.spacingJitter = 0.5f;  // 1 bis 3 px statt 2 px
    const std::vector<DabInstance> dabs = drawLine(brush, 11);
    float minStep = 100, maxStep = 0;
    for (size_t i = 1; i < dabs.size(); ++i) {
        const float step = dabs[i].x - dabs[i - 1].x;
        minStep = std::min(minStep, step);
        maxStep = std::max(maxStep, step);
    }
    EXPECT_GE(minStep, 1.0f - 1e-3f);
    EXPECT_LE(maxStep, 3.0f + 1e-3f);
    EXPECT_GT(maxStep - minStep, 1.0f);
}

TEST(StrokeBuilder, SpiegelnUndRundheit) {
    BrushParams brush = testBrush();
    brush.flipX = true;
    brush.flipY = true;
    brush.roundness = 0.5f;
    const DabInstance dab = drawLine(brush, 1).front();
    EXPECT_FLOAT_EQ(dab.scaleX, -1.0f);
    EXPECT_FLOAT_EQ(dab.scaleY, -0.5f);
    brush.flipX = brush.flipY = false;
    brush.roundness = 0.0f;
    EXPECT_FLOAT_EQ(drawLine(brush, 1).front().scaleY, BrushParams::kMinRoundness);
}

TEST(StrokeBuilder, ZufaelligeStartdrehungGiltFuerDenGanzenStrich) {
    BrushParams brush = testBrush();
    brush.randomized = true;
    const std::vector<DabInstance> a = drawLine(brush, 1);
    const std::vector<DabInstance> b = drawLine(brush, 2);
    EXPECT_FLOAT_EQ(a.front().angle, a.back().angle);  // rotation = 0: nur die Startdrehung
    EXPECT_NE(a.front().angle, b.front().angle);
}

TEST(StrokeBuilder, TexturierteKoernungLiegtFestAufDerLeinwand) {
    BrushParams brush = testBrush();
    brush.grain = 1;
    brush.grainMode = atelier::GrainMode::Textured;
    brush.jitterLateral = 0.5f;
    for (const DabInstance& dab : drawLine(brush, 4)) {
        EXPECT_FLOAT_EQ(dab.grainX, dab.x);
        EXPECT_FLOAT_EQ(dab.grainY, dab.y);
        EXPECT_FLOAT_EQ(dab.grainAngle, 0.0f);
        EXPECT_FLOAT_EQ(dab.depth, 1.0f);
    }
    // Versatz-Jitter verschiebt die Körnung für den ganzen Strich gleich.
    brush.grainOffsetJitter = 1.0f;
    const std::vector<DabInstance> shifted = drawLine(brush, 4);
    const float dx = shifted.front().grainX - shifted.front().x;
    EXPECT_GT(std::abs(dx), 0.0f);
    EXPECT_LE(std::abs(dx), StrokeBuilder::kGrainOffsetRange);
    EXPECT_NEAR(shifted.back().grainX - shifted.back().x, dx, 1e-2f);
}

TEST(StrokeBuilder, BewegendeKoernungWandertMitDemDab) {
    BrushParams brush = testBrush();
    brush.grain = 1;
    brush.grainMode = atelier::GrainMode::Moving;
    brush.grainMovement = 1.0f;
    brush.grainRotation = 1.0f;
    const std::vector<DabInstance> dabs = drawLine(brush, 4, {0, 0, 1.0f}, {0, 100, 1.0f});
    for (const DabInstance& dab : dabs) {
        EXPECT_FLOAT_EQ(dab.grainX, 0.0f);  // gleicher Ausschnitt für jeden Dab
        EXPECT_FLOAT_EQ(dab.grainY, 0.0f);
    }
    EXPECT_NEAR(dabs.back().grainAngle, kPi / 2, 1e-5f);
    brush.grainMovement = 0.25f;
    const DabInstance last = drawLine(brush, 4, {0, 0, 1.0f}, {0, 100, 1.0f}).back();
    EXPECT_NEAR(last.grainY, 0.75f * last.y, 1e-3f);
}

TEST(StrokeBuilder, KoernungsTiefeMitJitterUndMinimum) {
    BrushParams brush = testBrush();
    brush.grain = 1;
    brush.grainDepth = 0.8f;
    brush.grainDepthJitter = 1.0f;
    brush.grainDepthMin = 0.3f;
    float minDepth = 1, maxDepth = 0;
    for (const DabInstance& dab : drawLine(brush, 6)) {
        minDepth = std::min(minDepth, dab.depth);
        maxDepth = std::max(maxDepth, dab.depth);
    }
    EXPECT_GE(minDepth, 0.3f);
    EXPECT_LE(maxDepth, 0.8f);
    EXPECT_FLOAT_EQ(minDepth, 0.3f) << "bei vollem Jitter greift das Minimum";
}

// --- Verjüngung (M1-BR-04) ----------------------------------------------------------

namespace {

/// testBrush mit Verjüngung; Länge 0,5 = 4 Durchmesser = 80 px.
BrushParams taperBrush(float start, float end) {
    BrushParams brush = testBrush();
    brush.pressureTaper.start = start;
    brush.pressureTaper.end = end;
    return brush;
}

}  // namespace

TEST(StrokeBuilderFallOff, BlendetDenStrichUeberDieLaengeAus) {
    BrushParams brush = testBrush();
    brush.flow = 1.0f;
    brush.fallOff = 1.0f;  // kürzester Abfall: nach einem Durchmesser (20 px) ausgeblendet
    StrokeBuilder stroke(brush);
    std::vector<DabInstance> dabs;
    stroke.begin({0, 0, 1.0f}, dabs);
    stroke.moveTo({100, 0, 1.0f}, dabs);
    stroke.finish(dabs);
    ASSERT_GT(dabs.size(), 10u);
    for (size_t i = 1; i < dabs.size(); ++i) EXPECT_LE(dabs[i].opacity, dabs[i - 1].opacity + 1e-5f);
    for (const DabInstance& d : dabs) {
        EXPECT_NEAR(d.opacity, std::max(0.0f, 1.0f - d.x / 20.0f), 1e-3f) << "bei x = " << d.x;
    }

    brush.fallOff = 0.5f;  // länger: 1 + 32 Durchmesser
    StrokeBuilder longer(brush);
    std::vector<DabInstance> more;
    longer.begin({0, 0, 1.0f}, more);
    longer.moveTo({100, 0, 1.0f}, more);
    EXPECT_NEAR(more.back().opacity, 1.0f - more.back().x / (20.0f * 33.0f), 1e-3f);
}

TEST(StrokeBuilderTaper, AnfangWaechstVonDerSpitzeZurVollenGroesse) {
    StrokeBuilder stroke(taperBrush(0.5f, 0.0f));
    std::vector<DabInstance> dabs;
    stroke.begin({0, 0, 1.0f}, dabs);
    EXPECT_TRUE(dabs.empty()) << "der erste Dab wartet auf die erste Bewegung";
    stroke.moveTo({200, 0, 1.0f}, dabs);
    ASSERT_GT(dabs.size(), 10u);
    EXPECT_LT(dabs.front().radius, 0.5f);
    for (size_t i = 1; i < dabs.size(); ++i) EXPECT_GE(dabs[i].radius, dabs[i - 1].radius - 1e-4f);
    EXPECT_FLOAT_EQ(dabs.back().radius, 10.0f);
    // Dünne Dabs liegen dichter: am Anfang mehr Dabs auf den ersten 20 px als ohne Verjüngung (10).
    const auto early = std::count_if(dabs.begin(), dabs.end(), [](const DabInstance& d) { return d.x < 20.0f; });
    EXPECT_GT(early, 15);
}

TEST(StrokeBuilderTaper, EndeWirdZurueckgehaltenUndBeimAbsetzenVerjuengt) {
    StrokeBuilder stroke(taperBrush(0.0f, 0.5f));
    std::vector<DabInstance> dabs;
    stroke.begin({0, 0, 1.0f}, dabs);
    stroke.moveTo({200, 0, 1.0f}, dabs);
    ASSERT_FALSE(dabs.empty());
    EXPECT_LE(dabs.back().x, 120.0f + 1e-3f) << "die letzten 80 px warten auf das Strichende";
    for (const DabInstance& d : dabs) EXPECT_FLOAT_EQ(d.radius, 10.0f);
    const size_t before = dabs.size();
    stroke.finish(dabs);
    ASSERT_GT(dabs.size(), before);
    EXPECT_FALSE(stroke.active());
    EXPECT_NEAR(dabs.back().x, 200.0f, 0.3f);
    EXPECT_LT(dabs.back().radius, 0.5f);
    for (size_t i = before + 1; i < dabs.size(); ++i) EXPECT_LE(dabs[i].radius, dabs[i - 1].radius + 1e-4f);
}

TEST(StrokeBuilderTaper, VorschauZeigtDasZurueckgehalteneEndeUnverjuengt) {
    StrokeBuilder stroke(taperBrush(0.0f, 0.5f));
    std::vector<DabInstance> dabs;
    stroke.begin({0, 0, 1.0f}, dabs);
    stroke.moveTo({200, 0, 1.0f}, dabs);
    StrokeBuilder copy = stroke;
    std::vector<DabInstance> preview;
    copy.flushPreview(preview);
    ASSERT_FALSE(preview.empty());
    EXPECT_NEAR(preview.back().x, 200.0f, 2.0f);
    for (const DabInstance& d : preview) EXPECT_FLOAT_EQ(d.radius, 10.0f);
    // Das Original hält den Rest weiter zurück.
    std::vector<DabInstance> more;
    stroke.moveTo({200, 0, 1.0f}, more);
    EXPECT_TRUE(more.empty());
}

TEST(StrokeBuilderTaper, TippOhneBewegungErgibtEinenVollenPunkt) {
    StrokeBuilder stroke(taperBrush(0.5f, 0.5f));
    std::vector<DabInstance> dabs;
    stroke.begin({5, 7, 1.0f}, dabs);
    stroke.finish(dabs);
    ASSERT_EQ(dabs.size(), 1u);
    EXPECT_FLOAT_EQ(dabs[0].radius, 10.0f);
}

TEST(StrokeBuilderTaper, KurzerStrichVerjuengtUeberDieGanzeLaenge) {
    StrokeBuilder stroke(taperBrush(0.0f, 0.5f));
    std::vector<DabInstance> dabs;
    stroke.begin({0, 0, 1.0f}, dabs);
    stroke.moveTo({20, 0, 1.0f}, dabs);
    EXPECT_TRUE(dabs.empty()) << "kürzer als die End-Verjüngung";
    stroke.finish(dabs);
    ASSERT_GT(dabs.size(), 2u);
    EXPECT_FLOAT_EQ(dabs.front().radius, 10.0f);
    EXPECT_LT(dabs.back().radius, 0.5f);
}

TEST(StrokeBuilderTaper, SpitzeDeckkraftUndFingerVerjuengung) {
    BrushParams brush = testBrush();
    brush.touchTaper.start = 0.5f;
    brush.touchTaper.tip = 0.5f;     // Spitze halb so dick
    brush.touchTaper.opacity = 1.0f;  // Spitze durchsichtig
    StrokeBuilder stroke(brush);
    std::vector<DabInstance> pen;
    stroke.begin({0, 0, 1.0f}, pen, 0, /* touch = */ false);
    stroke.moveTo({100, 0, 1.0f}, pen);
    EXPECT_FLOAT_EQ(pen.front().radius, 10.0f) << "Stift: keine Verjüngung eingestellt";

    std::vector<DabInstance> finger;
    stroke.begin({0, 0, 1.0f}, finger, 0, /* touch = */ true);
    stroke.moveTo({100, 0, 1.0f}, finger);
    EXPECT_NEAR(finger.front().radius, 5.0f, 0.1f);
    EXPECT_LT(finger.front().opacity, 0.05f);
    EXPECT_FLOAT_EQ(finger.back().opacity, 0.8f);
}

TEST(StrokeBuilderTaper, ZerlegungAendertDieVerjuengungNicht) {
    const BrushParams brush = taperBrush(0.3f, 0.4f);
    const auto draw = [&](float step) {
        StrokeBuilder stroke(brush);
        std::vector<DabInstance> dabs;
        stroke.begin({0, 0, 1.0f}, dabs);
        for (float x = step; x < 300.0f; x += step) stroke.moveTo({x, 0, 1.0f}, dabs);
        stroke.moveTo({300, 0, 1.0f}, dabs);
        stroke.finish(dabs);
        return dabs;
    };
    const std::vector<DabInstance> coarse = draw(300.0f);
    const std::vector<DabInstance> fine = draw(7.0f);
    ASSERT_EQ(coarse.size(), fine.size());
    for (size_t i = 0; i < coarse.size(); ++i) {
        EXPECT_NEAR(coarse[i].x, fine[i].x, 0.01f) << i;
        EXPECT_NEAR(coarse[i].radius, fine[i].radius, 0.01f) << i;
    }
}

TEST(StrokeBuilderTool, WischenSkaliertDieDeckungMitDemDruck) {
    BrushParams brush;
    brush.flow = 0.8f;
    brush.setMinDiameterRatio(1.0f);
    brush.tool = atelier::BrushTool::Smudge;
    StrokeBuilder builder(brush);
    std::vector<atelier::rhi::DabInstance> dabs;
    builder.begin({0.0f, 0.0f, 0.5f}, dabs);
    ASSERT_EQ(dabs.size(), 1u);
    EXPECT_FLOAT_EQ(dabs[0].opacity, 0.4f);

    brush.tool = atelier::BrushTool::Erase;  // Radieren und Malen: Druck wirkt nur auf die Größe
    StrokeBuilder eraser(brush);
    dabs.clear();
    eraser.begin({0.0f, 0.0f, 0.5f}, dabs);
    EXPECT_FLOAT_EQ(dabs[0].opacity, 0.8f);
}

// --- Farbdynamik, Dynamik und Nassmischung (Spec 03 §3.7–3.10, M2-BR-08) ---

namespace {

std::vector<DabInstance> straight(const BrushParams& brush, float pressure = 1.0f, float speed = 0.0f, uint64_t seed = 7) {
    StrokeBuilder stroke(brush);
    std::vector<DabInstance> dabs;
    StrokePoint a{0, 0, pressure};
    a.speed = speed;
    StrokePoint b{200, 0, pressure};
    b.speed = speed;
    stroke.begin(a, dabs, seed);
    stroke.moveTo(b, dabs);
    stroke.finish(dabs);
    return dabs;
}

}  // namespace

TEST(StrokeBuilderColor, OhneFarbdynamikTragenDabsKeineEigeneFarbe) {
    for (const DabInstance& d : straight(testBrush())) EXPECT_EQ(d.tinted, 0.0f);
}

TEST(StrokeBuilderColor, StempelJitterVariiertDenFarbtonReproduzierbar) {
    BrushParams brush = testBrush();
    brush.color = {0.9f, 0.1f, 0.1f, 1.0f};
    brush.colorDynamics.stamp.hue = 1.0f;
    const auto dabs = straight(brush);
    ASSERT_GT(dabs.size(), 10u);
    float minG = 1.0f, maxG = 0.0f;
    for (const DabInstance& d : dabs) {
        EXPECT_EQ(d.tinted, 1.0f);
        minG = std::min(minG, d.g);
        maxG = std::max(maxG, d.g);
    }
    EXPECT_GT(maxG - minG, 0.3f) << "Farbtöne streuen";
    EXPECT_EQ(straight(brush), dabs) << "gleicher Seed, gleiche Farben";
}

TEST(StrokeBuilderColor, DruckNimmtSaettigungUndSekundaerfarbeMischtSichEin) {
    BrushParams brush = testBrush();
    brush.color = {1.0f, 0.0f, 0.0f, 1.0f};
    brush.colorDynamics.pressure.saturation = 1.0f;
    for (const DabInstance& d : straight(brush, 1.0f)) EXPECT_NEAR(d.g, 0.0f, 1e-5f) << "voller Druck: volle Sättigung";
    for (const DabInstance& d : straight(brush, 0.0f)) {
        EXPECT_NEAR(d.r, d.g, 1e-5f) << "ohne Druck: grau";
        EXPECT_NEAR(d.r, 1.0f, 1e-5f);
    }
    BrushParams second = testBrush();
    second.color = {1.0f, 0.0f, 0.0f, 1.0f};
    second.secondaryColor = {0.0f, 0.0f, 1.0f, 1.0f};
    second.colorDynamics.stamp.secondary = 1.0f;
    for (const DabInstance& d : straight(second)) {
        EXPECT_NEAR(d.b, 1.0f, 1e-5f);
        EXPECT_NEAR(d.r, 0.0f, 1e-5f);
    }
}

TEST(StrokeBuilderDynamics, GeschwindigkeitUndJitterVeraendernGroesseUndDeckkraft) {
    BrushParams brush = testBrush();
    brush.flow = 1.0f;
    brush.speed.size = 0.5f;
    brush.speed.opacity = -1.0f;  // langsam durchsichtig
    const auto fast = straight(brush, 1.0f, 1.0f);
    const auto slow = straight(brush, 1.0f, 0.0f);
    EXPECT_NEAR(fast[3].radius, 5.0f, 1e-4f) << "schnell halb so groß";
    EXPECT_NEAR(slow[3].radius, 10.0f, 1e-4f);
    EXPECT_NEAR(fast[3].opacity, 1.0f, 1e-4f);
    EXPECT_NEAR(slow[3].opacity, 0.0f, 1e-4f);

    BrushParams spaced = testBrush();
    spaced.speed.spacing = 1.0f;
    EXPECT_LT(straight(spaced, 1.0f, 1.0f).size() * 3, straight(spaced, 1.0f, 0.0f).size()) << "schnell: weiter Abstand";

    BrushParams jitter = testBrush();
    jitter.speed.jitterSize = 0.5f;
    float smallest = 10.0f;
    for (const DabInstance& d : straight(jitter)) {
        EXPECT_LE(d.radius, 10.0f + 1e-4f);
        EXPECT_GE(d.radius, 5.0f - 1e-4f);
        smallest = std::min(smallest, d.radius);
    }
    EXPECT_LT(smallest, 7.0f);
}

TEST(StrokeBuilderDynamics, DeckkraftFolgtDemDruck) {
    BrushParams brush = testBrush();
    brush.flow = 1.0f;
    brush.dynamics.opacity.pressure = 1.0f;  // Diagonale: Deckkraft = Druck
    for (const DabInstance& d : straight(brush, 0.25f)) EXPECT_NEAR(d.opacity, 0.25f, 1e-4f);
}

TEST(StrokeBuilderWetMix, VerduennungAngriffUndZug) {
    BrushParams brush = testBrush();
    brush.flow = 1.0f;
    brush.wetMix.dilution = 1.0f;
    brush.wetMix.attack = 0.5f;
    for (const DabInstance& d : straight(brush)) {
        EXPECT_NEAR(d.opacity, 0.05f, 1e-4f) << "90 % Wasser, halber Angriff";
        EXPECT_EQ(d.mix, 1.0f) << "ohne Zug kein Mitnehmen";
    }
    EXPECT_FALSE(brush.wetPaint());

    brush.wetMix.pull = 0.4f;
    EXPECT_TRUE(brush.wetPaint());
    for (const DabInstance& d : straight(brush)) {
        EXPECT_NEAR(d.mix, 0.4f, 1e-5f);
        EXPECT_EQ(d.mixAlpha, 0.0f) << "mit Farbe volle Deckung";
    }

    brush.wetMix.charge = 0.0001f;  // geht nach gut zwei Durchmessern aus
    const auto running = straight(brush);
    EXPECT_NEAR(running.front().mix, 0.4f, 1e-3f);
    EXPECT_NEAR(running.back().mix, 1.0f, 1e-5f) << "ohne Farbe nur noch Mitnehmen";
    EXPECT_NEAR(running.back().mixAlpha, 1.0f, 1e-5f);
    for (size_t i = 1; i < running.size(); ++i) EXPECT_GE(running[i].mix, running[i - 1].mix - 1e-6f);
}

TEST(StrokeBuilderWetMix, UnschaerfeNurBeimMitnehmen) {
    BrushParams brush = testBrush();
    brush.wetMix.blur = 1.0f;
    brush.tool = atelier::BrushTool::Smudge;
    for (const DabInstance& d : straight(brush)) EXPECT_NEAR(d.blur, d.radius * 0.5f, 1e-4f);
    brush.tool = atelier::BrushTool::Paint;
    EXPECT_TRUE(brush.wetPaint()) << "Unschärfe nimmt Farbe mit";
    brush.wetMix.blur = 0.0f;
    for (const DabInstance& d : straight(brush)) EXPECT_EQ(d.blur, 0.0f);
}

TEST(BrushGroups, PackenUndEntpackenSindUmkehrbar) {
    atelier::ColorDynamics c;
    c.stamp.hue = 0.1f;
    c.stroke.darkness = 0.2f;
    c.pressure.secondary = 0.3f;
    c.tilt.hue = -0.4f;
    c.roll.brightness = 0.5f;
    float v[atelier::kColorDynamicsFloats];
    atelier::pack(c, v);
    EXPECT_EQ(v[0], 0.1f);
    EXPECT_EQ(v[8], 0.2f);
    EXPECT_EQ(v[13], 0.3f);
    EXPECT_EQ(v[14], -0.4f);
    EXPECT_EQ(v[20], 0.5f);
    atelier::ColorDynamics back;
    atelier::unpack(v, back);
    EXPECT_EQ(back, c);
    atelier::WetMix w;
    w.wetnessJitter = 0.7f;
    float wv[atelier::kWetMixFloats];
    atelier::pack(w, wv);
    EXPECT_EQ(wv[2], 1.0f) << "Angriff steht an dritter Stelle, Standard 1";
    EXPECT_EQ(wv[7], 0.7f);
}
