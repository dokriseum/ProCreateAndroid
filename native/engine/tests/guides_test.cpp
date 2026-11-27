// Zeichenhilfen (Spec 08 §1): Symmetrie-Kopien und Assistiertes Zeichnen.

#include <gtest/gtest.h>

#include <cmath>

#include "atelier/guides.h"

using atelier::GuideParams;
using atelier::GuideType;
using atelier::StrokeAssist;
using atelier::SymmetryMode;

namespace {
constexpr float kPi = 3.14159265358979f;

atelier::rhi::DabInstance dab(float x, float y, float angle = 0.0f) {
    atelier::rhi::DabInstance d;
    d.x = x;
    d.y = y;
    d.angle = angle;
    return d;
}
}  // namespace

TEST(Guides, SymmetrieErgibtDieRichtigeAnzahlKopien) {
    GuideParams p;
    p.type = GuideType::Symmetry;
    p.symmetry = SymmetryMode::Vertical;
    EXPECT_EQ(atelier::symmetryCopies(p).size(), 1u);
    p.symmetry = SymmetryMode::Quadrant;
    EXPECT_EQ(atelier::symmetryCopies(p).size(), 3u);
    p.symmetry = SymmetryMode::Radial;
    EXPECT_EQ(atelier::symmetryCopies(p).size(), 7u);
    p.rotational = true;
    EXPECT_EQ(atelier::symmetryCopies(p).size(), 7u);
}

TEST(Guides, VertikalSpiegeltAnDerSenkrechtenDurchDenUrsprung) {
    GuideParams p;
    p.type = GuideType::Symmetry;
    const auto copies = atelier::symmetryCopies(p);
    const auto m = atelier::mirrorDab(dab(130, 40, 0.3f), copies[0], 100, 50);
    EXPECT_NEAR(m.x, 70.0f, 1e-3f);
    EXPECT_NEAR(m.y, 40.0f, 1e-3f);
    EXPECT_NEAR(m.scaleY, -1.0f, 1e-6f) << "Form gespiegelt";
    EXPECT_NEAR(std::remainder(m.angle - (kPi - 0.3f), 2 * kPi), 0.0f, 1e-4f);

    p.rotational = true;  // drehen statt spiegeln: 180° um den Ursprung
    const auto r = atelier::mirrorDab(dab(130, 40), atelier::symmetryCopies(p)[0], 100, 50);
    EXPECT_NEAR(r.x, 70.0f, 1e-3f);
    EXPECT_NEAR(r.y, 60.0f, 1e-3f);
    EXPECT_NEAR(r.scaleY, 1.0f, 1e-6f);
}

TEST(Guides, RadialVerteiltAufAchtSegmente) {
    GuideParams p;
    p.type = GuideType::Symmetry;
    p.symmetry = SymmetryMode::Radial;
    p.rotational = true;
    int onAxis = 0;
    for (const auto& c : atelier::symmetryCopies(p)) {
        const auto m = atelier::mirrorDab(dab(10, 0), c, 0, 0);
        EXPECT_NEAR(std::hypot(m.x, m.y), 10.0f, 1e-3f);
        if (std::abs(m.y) < 1e-3f || std::abs(m.x) < 1e-3f) ++onAxis;
    }
    EXPECT_EQ(onAxis, 3) << "90°, 180°, 270°";
}

TEST(Guides, RasterRastetWaagerechtOderSenkrechtEin) {
    GuideParams p;
    p.type = GuideType::Grid;
    p.assist = true;
    StrokeAssist a;
    a.begin(p, 100, 100, 10);
    float x = 104, y = 101;
    EXPECT_FALSE(a.apply(x, y)) << "unter 10 px noch offen";
    x = 120;
    y = 104;
    ASSERT_TRUE(a.apply(x, y));
    EXPECT_NEAR(y, 100.0f, 1e-4f);
    EXPECT_NEAR(x, 120.0f, 1e-4f);
    x = 300;
    y = 160;  // Abweichung später bleibt ohne Wirkung
    a.apply(x, y);
    EXPECT_NEAR(y, 100.0f, 1e-4f);

    a.begin(p, 100, 100, 10);
    x = 103;
    y = 130;
    a.apply(x, y);
    EXPECT_NEAR(x, 100.0f, 1e-4f) << "senkrecht";
}

TEST(Guides, IsometrischHatDreiRichtungen) {
    GuideParams p;
    p.type = GuideType::Isometric;
    p.assist = true;
    const auto dirs = atelier::assistDirections(p, 0, 0);
    ASSERT_EQ(dirs.size(), 3u);
    StrokeAssist a;
    a.begin(p, 0, 0, 10);
    float x = 20, y = 13;  // nahe 30°
    a.apply(x, y);
    EXPECT_NEAR(std::atan2(y, x), kPi / 6, 1e-4f);
}

TEST(Guides, PerspektiveFuehrtZumFluchtpunkt) {
    GuideParams p;
    p.type = GuideType::Perspective;
    p.assist = true;
    p.vanishing = {{500, 100}};
    StrokeAssist a;
    a.begin(p, 100, 300, 10);
    float x = 120, y = 288;  // grob Richtung Fluchtpunkt
    a.apply(x, y);
    // Der Punkt liegt auf der Geraden zum Fluchtpunkt.
    const float cross = (x - 100) * (100 - 300) - (y - 300) * (500 - 100);
    EXPECT_NEAR(cross, 0.0f, 1e-2f);
    // Ein-Punkt-Perspektive bietet auch Waagerechte und Senkrechte.
    EXPECT_EQ(atelier::assistDirections(p, 100, 300).size(), 3u);
    p.vanishing = {{0, 0}, {1000, 0}, {500, 2000}};
    EXPECT_EQ(atelier::assistDirections(p, 100, 300).size(), 3u) << "drei Punkte, keine eigene Senkrechte";
}

TEST(Guides, OhneBewegungLandetDerPunktAmAnfang) {
    GuideParams p;
    p.type = GuideType::Grid;
    p.assist = true;
    StrokeAssist a;
    a.begin(p, 50, 50, 10);
    float x = 50, y = 50;
    EXPECT_TRUE(a.apply(x, y, true));
    EXPECT_EQ(x, 50.0f);
    p.assist = false;
    EXPECT_FALSE(p.projects());
}
