// 3D-Malen (Spec 08 §8): Strahltest über den Hüllkörper-Baum und Kamera der 3D-Ansicht.

#include "atelier/model3d.h"

#include <gtest/gtest.h>

#include <cmath>
#include <random>

using atelier::Camera3D;
using atelier::Model3D;
using atelier::Scene3D;
using atelier::Vec3;
using atelier::rhi::MeshVertex;

namespace {

/// Ebene z = 0 aus n × n Quadraten über [-1, 1]², UV (0, 0) oben links; optional zwei Teile (linke, rechte Hälfte).
Model3D grid(int n, bool twoParts = false) {
    std::vector<MeshVertex> v;
    std::vector<uint32_t> left, right;
    for (int y = 0; y <= n; ++y) {
        for (int x = 0; x <= n; ++x) {
            const float u = static_cast<float>(x) / n;
            const float t = static_cast<float>(y) / n;
            v.push_back({u * 2 - 1, 1 - t * 2, 0, 0, 0, 1, u, t});
        }
    }
    for (int y = 0; y < n; ++y) {
        for (int x = 0; x < n; ++x) {
            const uint32_t a = static_cast<uint32_t>(y * (n + 1) + x);
            const uint32_t b = a + 1, c = a + static_cast<uint32_t>(n + 1), d = c + 1;
            auto& out = (twoParts && x >= n / 2) ? right : left;
            out.insert(out.end(), {a, c, b, b, c, d});
        }
    }
    std::vector<uint32_t> indices = left;
    indices.insert(indices.end(), right.begin(), right.end());
    std::vector<Model3D::Part> parts;
    if (twoParts) {
        parts.push_back({0, static_cast<uint32_t>(left.size())});
        parts.push_back({static_cast<uint32_t>(left.size()), static_cast<uint32_t>(right.size())});
    }
    Model3D m;
    EXPECT_TRUE(m.assign(std::move(v), std::move(indices), std::move(parts)));
    return m;
}

}  // namespace

TEST(Model3D, LehntUngueltigeDatenAb) {
    Model3D m;
    EXPECT_FALSE(m.assign({}, {0, 1, 2}, {}));
    EXPECT_FALSE(m.assign({{}, {}, {}}, {0, 1, 3}, {}));
    EXPECT_FALSE(m.assign({{}, {}, {}}, {0, 1}, {}));
    EXPECT_FALSE(m.assign({{}, {}, {}}, {0, 1, 2}, {{0, 6}}));
    EXPECT_TRUE(m.assign({{}, {1, 0, 0}, {0, 1, 0}}, {0, 1, 2}, {}));
    EXPECT_EQ(m.parts().size(), 1u) << "ohne Teile ein Teil für alles";
}

TEST(Model3D, StrahlTrifftUvDerEbene) {
    const Model3D m = grid(8);
    const auto hit = m.raycast({0.5f, -0.5f, 3.0f}, {0, 0, -1});
    ASSERT_TRUE(hit);
    EXPECT_NEAR(hit->t, 3.0f, 1e-4f);
    EXPECT_NEAR(hit->u, 0.75f, 1e-4f);
    EXPECT_NEAR(hit->v, 0.75f, 1e-4f);
    EXPECT_FALSE(m.raycast({1.5f, 0.0f, 3.0f}, {0, 0, -1})) << "neben der Ebene";
    EXPECT_FALSE(m.raycast({0.0f, 0.0f, 3.0f}, {0, 0, 1})) << "Ebene hinter dem Ursprung";
}

TEST(Model3D, BaumFindetDasselbeWieAlleDreiecke) {
    const Model3D m = grid(40);
    std::mt19937 rng(7);
    std::uniform_real_distribution<float> d(-1.2f, 1.2f);
    int hits = 0;
    for (int i = 0; i < 300; ++i) {
        const Vec3 origin{d(rng), d(rng), 2.0f};
        const Vec3 dir = Vec3{d(rng) * 0.3f, d(rng) * 0.3f, -1.0f}.normalized();
        const auto hit = m.raycast(origin, dir);
        // Erwartung analytisch: Schnitt mit z = 0 innerhalb [-1, 1]².
        const float t = -origin.z / dir.z;
        const Vec3 p = origin + dir * t;
        const bool inside = std::fabs(p.x) <= 1.0f && std::fabs(p.y) <= 1.0f;
        if (std::fabs(std::fabs(p.x) - 1.0f) < 1e-3f || std::fabs(std::fabs(p.y) - 1.0f) < 1e-3f) continue;
        ASSERT_EQ(hit.has_value(), inside) << i;
        if (!hit) continue;
        ++hits;
        EXPECT_NEAR(hit->u, (p.x + 1) / 2, 1e-3f);
        EXPECT_NEAR(hit->v, (1 - p.y) / 2, 1e-3f);
    }
    EXPECT_GT(hits, 100);
}

TEST(Model3D, NurGewaehlterTeilZaehlt) {
    const Model3D m = grid(4, true);
    ASSERT_EQ(m.parts().size(), 2u);
    const auto left = m.raycast({-0.5f, 0, 1}, {0, 0, -1});
    ASSERT_TRUE(left);
    EXPECT_EQ(left->part, 0);
    EXPECT_TRUE(m.raycast({0.5f, 0, 1}, {0, 0, -1}, 1));
    EXPECT_FALSE(m.raycast({-0.5f, 0, 1}, {0, 0, -1}, 1)) << "linker Teil ist nicht gewählt";
}

TEST(Model3D, KameraBlicktAufDieModellmitte) {
    const Model3D m = grid(2);
    Scene3D scene;
    scene.yaw = 0.0f;
    scene.pitch = 0.0f;
    const Camera3D cam = Camera3D::of(scene, m, 800, 600);
    EXPECT_NEAR(cam.eye.x, 0.0f, 1e-4f);
    EXPECT_GT(cam.eye.z, 1.0f);
    const auto hit = m.raycast(cam.eye, cam.rayThrough(400, 300, 800, 600));
    ASSERT_TRUE(hit);
    EXPECT_NEAR(hit->u, 0.5f, 1e-3f);
    EXPECT_NEAR(hit->v, 0.5f, 1e-3f);
    // Oben im Bild = oben auf dem Modell (kleines v), rechts = großes u.
    const auto upper = m.raycast(cam.eye, cam.rayThrough(400, 200, 800, 600));
    const auto right = m.raycast(cam.eye, cam.rayThrough(500, 300, 800, 600));
    ASSERT_TRUE(upper);
    ASSERT_TRUE(right);
    EXPECT_LT(upper->v, 0.5f);
    EXPECT_GT(right->u, 0.5f);
    // Projektion und Strahl passen zusammen: die Mitte der Ebene landet in der Bildmitte.
    const auto& vp = cam.viewProjection;
    const float w = vp[15];
    EXPECT_NEAR(vp[12] / w, 0.0f, 1e-4f);
    EXPECT_NEAR(vp[13] / w, 0.0f, 1e-4f);
    // Zoom 2 halbiert den Abstand.
    scene.zoom = 2.0f;
    EXPECT_NEAR(Camera3D::of(scene, m, 800, 600).eye.z, cam.eye.z / 2, 1e-3f);
}
