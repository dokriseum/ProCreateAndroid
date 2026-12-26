// Lasso-Füllung (Spec 13 §3.1): Fläche eines umfahrenen Wegs auf der CPU.

#include <gtest/gtest.h>

#include <algorithm>
#include <cmath>
#include <random>
#include <vector>

#include "atelier/lasso_fill.h"

using atelier::GuideParams;
using atelier::GuideType;
using atelier::LassoFill;
using atelier::ShapePoint;
using atelier::SurfaceSize;
using atelier::SymmetryMode;

namespace {

constexpr SurfaceSize kCanvas{300, 200};

std::vector<uint8_t> image(const LassoFill& fill, SurfaceSize size = kCanvas) {
    std::vector<uint8_t> out;
    fill.coverage(0, 0, size.width, size.height, out);
    return out;
}

/// Kreis in steps Schritten, turns Umläufe.
std::vector<ShapePoint> circle(float cx, float cy, float r, int steps, int turns = 1, float direction = 1.0f) {
    std::vector<ShapePoint> out;
    for (int i = 0; i <= steps * turns; ++i) {
        const float a = direction * 6.2831853f * static_cast<float>(i) / static_cast<float>(steps);
        out.push_back({cx + r * std::cos(a), cy + r * std::sin(a)});
    }
    return out;
}

/// Umlaufzahl des geschlossenen Wegs an einem Punkt, unabhängig von der Umsetzung gerechnet.
int winding(const std::vector<ShapePoint>& path, double x, double y) {
    int count = 0;
    for (size_t i = 0; i < path.size(); ++i) {
        const ShapePoint& a = path[i];
        const ShapePoint& b = path[(i + 1) % path.size()];
        if ((a.y <= y) == (b.y <= y)) continue;
        const double cross = a.x + (y - a.y) / (static_cast<double>(b.y) - a.y) * (static_cast<double>(b.x) - a.x);
        if (cross < x) count += b.y > a.y ? 1 : -1;
    }
    return count;
}

/// Abstand eines Punkts zur nächsten Kante des geschlossenen Wegs.
double edgeDistance(const std::vector<ShapePoint>& path, double x, double y) {
    double nearest = 1e9;
    for (size_t i = 0; i < path.size(); ++i) {
        const ShapePoint& a = path[i];
        const ShapePoint& b = path[(i + 1) % path.size()];
        const double dx = b.x - a.x, dy = b.y - a.y;
        const double length = dx * dx + dy * dy;
        const double t = length > 0.0 ? std::clamp(((x - a.x) * dx + (y - a.y) * dy) / length, 0.0, 1.0) : 0.0;
        nearest = std::min(nearest, std::hypot(x - a.x - t * dx, y - a.y - t * dy));
    }
    return nearest;
}

}  // namespace

TEST(LassoFill, QuadratIstDeckendUndAnDenKantenAnteilig) {
    LassoFill fill;
    fill.begin(kCanvas);
    fill.add(std::vector<ShapePoint>{{10.5f, 20.0f}, {100.0f, 20.0f}, {100.0f, 80.25f}, {10.5f, 80.25f}});
    EXPECT_EQ(fill.coverage(50, 50), 255);
    EXPECT_EQ(fill.coverage(99, 20), 255);
    EXPECT_EQ(fill.coverage(100, 50), 0);
    EXPECT_EQ(fill.coverage(50, 19), 0);
    EXPECT_NEAR(fill.coverage(10, 50), 128, 1) << "halbes Pixel";
    EXPECT_NEAR(fill.coverage(50, 80), 64, 1) << "Viertelpixel";
    EXPECT_EQ(fill.coverage(50, 81), 0);
    EXPECT_EQ(fill.coverage(-1, 50), 0);
    EXPECT_TRUE(fill.touches({0, 0, 64, 64}));
    EXPECT_FALSE(fill.touches({128, 0, 64, 64}));
}

TEST(LassoFill, PunktUndGeradeErgebenNichts) {
    LassoFill fill;
    fill.begin(kCanvas);
    fill.add({50.0f, 50.0f});
    fill.add({50.0f, 50.0f});
    fill.add({120.0f, 50.0f});
    fill.add({NAN, 80.0f});
    EXPECT_TRUE(fill.takeDirty().empty());
    EXPECT_FALSE(fill.touches({0, 0, 300, 200}));
    fill.add({120.0f, 90.0f});
    EXPECT_FALSE(fill.takeDirty().empty());
    EXPECT_TRUE(fill.takeDirty().empty());
}

TEST(LassoFill, AchtFuelltBeideHaelften) {
    LassoFill fill;
    fill.begin(kCanvas);
    // Schleifen mit gegenläufigem Umlauf, Kreuzung bei (100, 100).
    fill.add(std::vector<ShapePoint>{{40, 60}, {160, 140}, {160, 60}, {40, 140}});
    EXPECT_EQ(fill.coverage(50, 100), 255);
    EXPECT_EQ(fill.coverage(150, 100), 255);
    EXPECT_EQ(fill.coverage(100, 70), 0);
    EXPECT_EQ(fill.coverage(100, 130), 0);
}

TEST(LassoFill, MehrfachesUmfahrenAendertNichts) {
    LassoFill once, often;
    once.begin(kCanvas);
    often.begin(kCanvas);
    once.add(circle(150, 100, 70, 90));
    often.add(circle(150, 100, 70, 90, 12));
    EXPECT_EQ(once.coverage(150, 100), 255);
    EXPECT_EQ(often.coverage(150, 100), 255);
    EXPECT_EQ(often.coverage(150, 175), 0) << "außen bleibt leer";
}

TEST(LassoFill, StimmtMitDerUmlaufregelUeberein) {
    // Zufällige, sich oft kreuzende Wege, auch über den Rand hinaus.
    std::mt19937 random(7);
    std::uniform_real_distribution<float> px(-60.0f, 360.0f), py(-60.0f, 260.0f);
    for (int round = 0; round < 40; ++round) {
        std::vector<ShapePoint> path;
        for (int i = 0; i < 14; ++i) path.push_back({px(random), py(random)});
        LassoFill fill;
        fill.begin(kCanvas);
        fill.add(path);
        int inside = 0, outside = 0;
        for (int y = 0; y < kCanvas.height; y += 3) {
            for (int x = 0; x < kCanvas.width; x += 3) {
                // Nur Pixel vergleichen, durch die keine Kante läuft (halbe Diagonale plus Rundung).
                if (edgeDistance(path, x + 0.5, y + 0.5) < 0.75) continue;
                const int w = winding(path, x + 0.5, y + 0.5);
                ASSERT_EQ(fill.coverage(x, y), w != 0 ? 255 : 0) << "Weg " << round << " bei " << x << ", " << y;
                (w != 0 ? inside : outside) += 1;
            }
        }
        EXPECT_GT(inside, 100);
        EXPECT_GT(outside, 100);
    }
}

TEST(LassoFill, SchrittweiseWieInEinemZug) {
    const std::vector<ShapePoint> path = circle(140.3f, 95.7f, 80.0f, 200, 2);
    LassoFill whole, steps;
    whole.begin(kCanvas);
    steps.begin(kCanvas);
    whole.add(path);
    std::vector<uint8_t> shown(static_cast<size_t>(kCanvas.width) * kCanvas.height, 0);
    for (const ShapePoint& p : path) {
        steps.add(p);
        // Nur die gemeldeten Bereiche übernehmen, wie es der Renderer tut.
        for (const atelier::rhi::Rect& r : steps.takeDirty()) {
            std::vector<uint8_t> part;
            steps.coverage(static_cast<int>(r.x), static_cast<int>(r.y), static_cast<int>(r.width), static_cast<int>(r.height), part);
            for (int y = 0; y < static_cast<int>(r.height); ++y) {
                for (int x = 0; x < static_cast<int>(r.width); ++x) {
                    shown[static_cast<size_t>((static_cast<int>(r.y) + y) * kCanvas.width + static_cast<int>(r.x) + x)] =
                        part[static_cast<size_t>(y * static_cast<int>(r.width) + x)];
                }
            }
        }
    }
    EXPECT_EQ(image(steps), image(whole));
    EXPECT_EQ(shown, image(whole));
}

TEST(LassoFill, AufwandFolgtDemZuwachs) {
    constexpr SurfaceSize big{4096, 4096};
    LassoFill fill;
    fill.begin(big);
    const std::vector<ShapePoint> path = circle(2048, 2048, 1900, 2000);
    uint64_t most = 0, before = 0;
    for (const ShapePoint& p : path) {
        fill.add(p);
        most = std::max(most, fill.touchedPixels() - before);
        before = fill.touchedPixels();
    }
    // Die ganze Fläche hat gut elf Millionen Pixel; ein Schritt fasst höchstens einen schmalen Streifen an.
    EXPECT_EQ(fill.coverage(2048, 2048), 255);
    EXPECT_LT(most, 40000u);
    EXPECT_LT(fill.touchedPixels(), 40000000u);
}

TEST(LassoFill, GespiegelteKopienHebenSichNichtAuf) {
    GuideParams guide;
    guide.type = GuideType::Symmetry;
    guide.assist = true;
    guide.symmetry = SymmetryMode::Vertical;
    guide.originX = 150.0f;
    guide.originY = 100.0f;
    LassoFill fill;
    fill.begin(kCanvas, atelier::symmetryCopies(guide), guide.originX, guide.originY);
    fill.add(circle(120, 100, 50, 90));  // reicht über die Achse: Bild und Spiegelbild überlappen sich
    EXPECT_EQ(fill.coverage(80, 100), 255);
    EXPECT_EQ(fill.coverage(219, 100), 255);
    EXPECT_EQ(fill.coverage(150, 100), 255) << "Überlappung";
    EXPECT_EQ(fill.coverage(60, 100), 0);
    EXPECT_EQ(fill.coverage(239, 100), 0);
}

TEST(LassoFill, NeuerBeginnIstLeer) {
    LassoFill fill;
    fill.begin(kCanvas);
    fill.add(circle(100, 100, 40, 40));
    fill.begin(kCanvas);
    EXPECT_FALSE(fill.touches({0, 0, 300, 200}));
    EXPECT_TRUE(fill.takeDirty().empty());
    fill.end();
    EXPECT_EQ(fill.coverage(100, 100), 0);
    fill.add({10.0f, 10.0f});  // ohne begin wirkungslos
}
