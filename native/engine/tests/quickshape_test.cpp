// QuickShape (Spec 08 §2): Erkennung, perfekte Formen, Griffe und Pfad.

#include <gtest/gtest.h>

#include <cmath>
#include <cstdint>
#include <cstdio>
#include <map>
#include <vector>

#include "atelier/quickshape.h"

using atelier::QuickShape;
using atelier::ShapePoint;
using atelier::ShapeType;

namespace {

constexpr float kPi = 3.14159265358979f;

/// Eigener Zufall, damit der Testkorpus auf jeder Plattform gleich ist.
struct Rng {
    uint64_t state;
    explicit Rng(uint64_t seed) : state(seed * 2862933555777941757ull + 3037000493ull) {}
    float next() {
        state = state * 6364136223846793005ull + 1442695040888963407ull;
        return static_cast<float>((state >> 40) & 0xFFFFFF) / static_cast<float>(0x1000000);
    }
    float range(float lo, float hi) { return lo + (hi - lo) * next(); }
};

float distance(ShapePoint a, ShapePoint b) { return std::hypot(a.x - b.x, a.y - b.y); }

/// Tastet einen Linienzug im Abstand step ab.
std::vector<ShapePoint> densify(const std::vector<ShapePoint>& corners, float step) {
    std::vector<ShapePoint> out{corners.front()};
    for (size_t i = 1; i < corners.size(); ++i) {
        const ShapePoint a = corners[i - 1], b = corners[i];
        const int n = std::max(1, static_cast<int>(distance(a, b) / step));
        for (int k = 1; k <= n; ++k) {
            const float t = static_cast<float>(k) / static_cast<float>(n);
            out.push_back({a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t});
        }
    }
    return out;
}

/// Handgezeichnet wirken lassen: langsames Schwanken quer zum Pfad (amplitude relativ zu size) und Zittern.
std::vector<ShapePoint> wobble(const std::vector<ShapePoint>& pts, float size, Rng& rng, float amplitude = 0.012f) {
    const float f1 = rng.range(1.0f, 3.0f), f2 = rng.range(4.0f, 7.0f);
    const float p1 = rng.range(0.0f, 6.28f), p2 = rng.range(0.0f, 6.28f);
    std::vector<ShapePoint> out;
    for (size_t i = 0; i < pts.size(); ++i) {
        const ShapePoint prev = pts[i == 0 ? 0 : i - 1];
        const ShapePoint next = pts[i + 1 < pts.size() ? i + 1 : i];
        float nx = -(next.y - prev.y), ny = next.x - prev.x;
        const float l = std::hypot(nx, ny);
        if (l > 0.0f) {
            nx /= l;
            ny /= l;
        }
        const float s = static_cast<float>(i) / static_cast<float>(pts.size());
        const float off = size * amplitude * (std::sin(2 * kPi * f1 * s + p1) + 0.5f * std::sin(2 * kPi * f2 * s + p2));
        out.push_back({pts[i].x + nx * off + rng.range(-0.4f, 0.4f), pts[i].y + ny * off + rng.range(-0.4f, 0.4f)});
    }
    return out;
}

std::vector<ShapePoint> ellipsePoints(ShapePoint c, float a, float b, float rotation, float start, float sweep, float step) {
    std::vector<ShapePoint> out;
    const float perimeter = kPi * (a + b) * std::abs(sweep) / (2 * kPi);
    const int n = std::max(16, static_cast<int>(perimeter / step));
    for (int i = 0; i <= n; ++i) {
        const float t = start + sweep * static_cast<float>(i) / static_cast<float>(n);
        const float x = a * std::cos(t), y = b * std::sin(t);
        out.push_back({c.x + x * std::cos(rotation) - y * std::sin(rotation), c.y + x * std::sin(rotation) + y * std::cos(rotation)});
    }
    return out;
}

/// Polygon geschlossen zeichnen: mit Lücke (closure < 0) oder Überschuss (closure > 0) relativ zum Umfang.
std::vector<ShapePoint> closedPolygon(std::vector<ShapePoint> corners, float closure, float step) {
    std::vector<ShapePoint> ring = corners;
    ring.push_back(corners.front());
    std::vector<ShapePoint> pts = densify(ring, step);
    const size_t extra = static_cast<size_t>(std::abs(closure) * static_cast<float>(pts.size()));
    if (closure < 0.0f) {
        pts.resize(pts.size() - extra);
    } else {
        for (size_t i = 1; i <= extra && i < pts.size(); ++i) pts.push_back(pts[i]);
    }
    return pts;
}

ShapePoint rotated(ShapePoint p, ShapePoint c, float angle) {
    const float x = p.x - c.x, y = p.y - c.y;
    return {c.x + x * std::cos(angle) - y * std::sin(angle), c.y + x * std::sin(angle) + y * std::cos(angle)};
}

/// Eine zufällige, handgezeichnet wirkende Form des Typs.
std::vector<ShapePoint> sample(ShapeType type, Rng& rng) {
    const float size = rng.range(80.0f, 500.0f);
    const ShapePoint c{rng.range(400.0f, 1600.0f), rng.range(400.0f, 1600.0f)};
    const float rot = rng.range(0.0f, 2 * kPi);
    const float step = 3.0f;
    const float closure = rng.range(-0.04f, 0.06f);
    std::vector<ShapePoint> pts;
    switch (type) {
        case ShapeType::Line:
            pts = densify({rotated({c.x - size / 2, c.y}, c, rot), rotated({c.x + size / 2, c.y}, c, rot)}, step);
            break;
        case ShapeType::Arc: {
            const float sweep = rng.range(70.0f, 260.0f) * kPi / 180.0f * (rng.next() < 0.5f ? -1.0f : 1.0f);
            pts = ellipsePoints(c, size / 2, size / 2, 0.0f, rot, sweep, step);
            break;
        }
        case ShapeType::Polyline: {
            // Zickzack aus drei Strecken mit deutlichen Ecken.
            const float a1 = rng.range(70.0f, 120.0f) * kPi / 180.0f;
            std::vector<ShapePoint> corners{{c.x - size / 2, c.y}, {c.x, c.y}};
            corners.push_back({c.x + std::cos(a1) * size / 2, c.y + std::sin(a1) * size / 2});
            corners.push_back({corners[2].x + size / 2, corners[2].y});
            for (auto& p : corners) p = rotated(p, c, rot);
            pts = densify(corners, step);
            break;
        }
        case ShapeType::Ellipse: {
            const float a = size / 2, b = a * rng.range(0.35f, 1.0f);
            pts = ellipsePoints(c, a, b, rot, rng.range(0.0f, 2 * kPi), (2 * kPi) * (1.0f + closure), step);
            break;
        }
        case ShapeType::Triangle: {
            std::vector<ShapePoint> corners;
            float angle = rng.range(0.0f, 2 * kPi);
            for (int k = 0; k < 3; ++k) {
                const float r = size / 2 * rng.range(0.8f, 1.0f);
                corners.push_back({c.x + r * std::cos(angle), c.y + r * std::sin(angle)});
                angle += rng.range(100.0f, 140.0f) * kPi / 180.0f;
            }
            pts = closedPolygon(corners, closure, step);
            break;
        }
        case ShapeType::Quad: {
            const float w = size / 2, h = w * rng.range(0.5f, 1.0f);
            std::vector<ShapePoint> corners{{c.x - w, c.y - h}, {c.x + w, c.y - h}, {c.x + w, c.y + h}, {c.x - w, c.y + h}};
            for (auto& p : corners) p = rotated(p, c, rot);
            pts = closedPolygon(corners, closure, step);
            break;
        }
        default:
            break;
    }
    return wobble(pts, size, rng);
}

const char* name(ShapeType type) {
    switch (type) {
        case ShapeType::Line: return "Linie";
        case ShapeType::Arc: return "Bogen";
        case ShapeType::Polyline: return "Linienzug";
        case ShapeType::Ellipse: return "Ellipse";
        case ShapeType::Circle: return "Kreis";
        case ShapeType::Triangle: return "Dreieck";
        case ShapeType::Quad: return "Viereck";
        default: return "keine";
    }
}

}  // namespace

TEST(QuickShape, TestkorpusWirdZuMindestens95ProzentErkannt) {
    // Spec 08 §10: Erkennungsrate ≥ 95 %. 204 synthetisch verwackelte Formen, 34 je Typ.
    const ShapeType types[] = {ShapeType::Line, ShapeType::Arc, ShapeType::Polyline,
                               ShapeType::Ellipse, ShapeType::Triangle, ShapeType::Quad};
    Rng rng(42);
    int correct = 0, total = 0;
    std::map<std::pair<int, int>, int> confusion;
    for (int i = 0; i < 34; ++i) {
        for (ShapeType type : types) {
            const QuickShape shape = atelier::recognizeShape(sample(type, rng));
            ++total;
            if (shape.type == type) ++correct;
            ++confusion[{static_cast<int>(type), static_cast<int>(shape.type)}];
        }
    }
    for (const auto& [key, count] : confusion) {
        if (key.first != key.second) {
            std::printf("  %s erkannt als %s: %d\n", name(static_cast<ShapeType>(key.first)),
                        name(static_cast<ShapeType>(key.second)), count);
        }
    }
    EXPECT_GE(correct * 100, total * 95) << correct << " von " << total;
}

TEST(QuickShape, ZuKurzUndKritzelnErgebenKeineForm) {
    EXPECT_FALSE(atelier::recognizeShape({{0, 0}, {3, 1}, {6, 0}}));
    // Kritzelei: Zickzack mit vielen Ecken.
    std::vector<ShapePoint> corners;
    for (int i = 0; i < 20; ++i) corners.push_back({static_cast<float>(i * 15), (i % 2) * 60.0f + (i % 3) * 25.0f});
    EXPECT_FALSE(atelier::recognizeShape(densify(corners, 3.0f)));
}

TEST(QuickShape, LinieUndBogenBehaltenIhreEndpunkte) {
    Rng rng(7);
    std::vector<ShapePoint> line = wobble(densify({{100, 100}, {400, 220}}, 3.0f), 300.0f, rng);
    const QuickShape l = atelier::recognizeShape(line);
    ASSERT_EQ(l.type, ShapeType::Line);
    EXPECT_NEAR(l.points[0].x, line.front().x, 0.01f);
    EXPECT_NEAR(l.points[1].y, line.back().y, 0.01f);

    const QuickShape arc = atelier::recognizeShape(ellipsePoints({300, 300}, 150, 150, 0, 0, kPi, 3.0f));
    ASSERT_EQ(arc.type, ShapeType::Arc);
    // Der mittlere Punkt liegt auf dem Halbkreis unten (y wächst nach unten), der Pfad läuft hindurch.
    EXPECT_NEAR(distance(arc.points[1], {300, 300}), 150.0f, 1.0f);
    const auto path = atelier::shapePath(arc, 2.0f);
    EXPECT_NEAR(path.front().x, 450.0f, 0.5f);
    EXPECT_NEAR(path.back().x, 150.0f, 0.5f);
    EXPECT_NEAR(path[path.size() / 2].y, 450.0f, 1.0f);
}

TEST(QuickShape, EllipseStartetAmStrichanfangUndLaeuftInZeichenrichtung) {
    // Gegen den Uhrzeigersinn auf dem Bildschirm (y nach unten): Winkel abnehmend.
    const auto pts = ellipsePoints({500, 500}, 200, 100, 0.3f, 1.0f, -2 * kPi, 3.0f);
    const QuickShape e = atelier::recognizeShape(pts);
    ASSERT_EQ(e.type, ShapeType::Ellipse);
    const auto path = atelier::shapePath(e, 2.0f);
    EXPECT_LT(distance(path.front(), pts.front()), 3.0f);
    EXPECT_LT(distance(path.back(), path.front()), 0.5f) << "geschlossen";
    // Der zweite Pfadpunkt liegt in der Richtung des zweiten Strichpunkts.
    const float dx = path[3].x - path[0].x, dy = path[3].y - path[0].y;
    const float sx = pts[3].x - pts[0].x, sy = pts[3].y - pts[0].y;
    EXPECT_GT(dx * sx + dy * sy, 0.0f);
}

TEST(QuickShape, PerfekteFormen) {
    QuickShape line{ShapeType::Line, {{0, 0}, {100, 12}}};
    const QuickShape snapped = atelier::perfectShape(line);
    EXPECT_NEAR(snapped.points[1].y, 0.0f, 1e-3f);
    EXPECT_NEAR(snapped.points[1].x, std::hypot(100.0f, 12.0f), 1e-3f);

    QuickShape ellipse{ShapeType::Ellipse, {{50, 50}, {150, 50}, {50, 110}}};
    const QuickShape circle = atelier::perfectShape(ellipse);
    EXPECT_EQ(circle.type, ShapeType::Circle);
    EXPECT_NEAR(distance(circle.points[1], circle.points[0]), 80.0f, 1e-3f);
    EXPECT_NEAR(distance(circle.points[2], circle.points[0]), 80.0f, 1e-3f);

    QuickShape tri{ShapeType::Triangle, {{0, 0}, {100, 10}, {40, 90}}};
    const QuickShape eq = atelier::perfectShape(tri);
    const float a = distance(eq.points[0], eq.points[1]);
    EXPECT_NEAR(distance(eq.points[1], eq.points[2]), a, 1e-2f);
    EXPECT_NEAR(distance(eq.points[2], eq.points[0]), a, 1e-2f);

    QuickShape quad{ShapeType::Quad, {{0, 0}, {120, 5}, {118, 70}, {-3, 66}}};
    const QuickShape sq = atelier::perfectShape(quad);
    const float s = distance(sq.points[0], sq.points[1]);
    for (int i = 1; i < 4; ++i) EXPECT_NEAR(distance(sq.points[i], sq.points[(i + 1) % 4]), s, 1e-2f);
    EXPECT_NEAR(distance(sq.points[0], sq.points[2]), s * std::sqrt(2.0f), 1e-2f);
}

TEST(QuickShape, GriffeVerschiebenUndTransformieren) {
    QuickShape ellipse{ShapeType::Ellipse, {{0, 0}, {100, 0}, {0, 50}}};
    auto handles = atelier::shapeHandles(ellipse);
    ASSERT_EQ(handles.size(), 4u);
    EXPECT_NEAR(handles[2].x, -100.0f, 1e-3f);
    // Gegenüberliegendes Achsenende ziehen: Achse wird spiegelbildlich länger und dreht mit, die andere bleibt.
    QuickShape moved = atelier::moveShapeHandle(ellipse, 2, {0, -150});
    handles = atelier::shapeHandles(moved);
    EXPECT_NEAR(handles[0].y, 150.0f, 1e-3f);
    EXPECT_NEAR(distance(handles[1], {0, 0}), 50.0f, 1e-3f);

    QuickShape circle{ShapeType::Circle, {{0, 0}, {40, 0}, {0, 40}}};
    handles = atelier::shapeHandles(atelier::moveShapeHandle(circle, 1, {0, 70}));
    for (const auto& h : handles) EXPECT_NEAR(distance(h, {0, 0}), 70.0f, 1e-3f);

    QuickShape line{ShapeType::Line, {{10, 10}, {110, 10}}};
    // Ziehen nach dem Einrasten: um den Anfang drehen und skalieren, das Ende folgt dem Finger.
    const QuickShape t = atelier::transformShape(line, atelier::shapeAnchor(line), 2.0f, kPi / 2);
    EXPECT_NEAR(t.points[1].x, 10.0f, 1e-3f);
    EXPECT_NEAR(t.points[1].y, 210.0f, 1e-3f);
    EXPECT_NEAR(atelier::shapeAnchor(QuickShape{ShapeType::Quad, {{0, 0}, {10, 0}, {10, 10}, {0, 10}}}).x, 5.0f, 1e-3f);
}

TEST(QuickShape, PfadIstDichtUndTrifftDieEcken) {
    QuickShape quad{ShapeType::Quad, {{0, 0}, {100, 0}, {100, 50}, {0, 50}}};
    const auto path = atelier::shapePath(quad, 4.0f);
    EXPECT_NEAR(path.back().x, 0.0f, 1e-3f);
    EXPECT_NEAR(path.back().y, 0.0f, 1e-3f);
    bool corner = false;
    for (size_t i = 1; i < path.size(); ++i) {
        EXPECT_LE(distance(path[i - 1], path[i]), 4.0f + 1e-3f);
        if (distance(path[i], {100, 50}) < 1e-3f) corner = true;
    }
    EXPECT_TRUE(corner);
}
