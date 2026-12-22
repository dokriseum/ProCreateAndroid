// 3D-Malen (Spec 08 §8) mit echtem Gerät: Netz mit Textur und Licht zeichnen, Tiefe, Malen über den Strahltest.

#include <gtest/gtest.h>

#include <memory>
#include <vector>

#include "gpu_fixture.h"

using atelier::BrushParams;
using atelier::InputPhase;
using atelier::InputSample;
using atelier::Model3D;
using atelier::Scene3D;
using atelier::testing::alphaAt;
using atelier::testing::gpuSample;
using atelier::testing::GpuRenderer;
using atelier::testing::kGpuSurface;
using atelier::rhi::MeshVertex;

namespace {

/// Quadrat in der Ebene z über [-s, s]², UV-Ausschnitt (u0, v0)–(u1, v1), oben links = (u0, v0).
void quad(std::vector<MeshVertex>& v, std::vector<uint32_t>& i, float s, float z, float u0, float v0, float u1,
          float v1) {
    const auto base = static_cast<uint32_t>(v.size());
    v.push_back({-s, s, z, 0, 0, 1, u0, v0});
    v.push_back({s, s, z, 0, 0, 1, u1, v0});
    v.push_back({-s, -s, z, 0, 0, 1, u0, v1});
    v.push_back({s, -s, z, 0, 0, 1, u1, v1});
    i.insert(i.end(), {base, base + 2, base + 1, base + 1, base + 2, base + 3});
}

/// Frontales Licht ohne Umgebung: Farbe ≈ Textur.
Scene3D frontal() {
    Scene3D scene;
    scene.active = true;
    scene.yaw = 0.0f;
    scene.pitch = 0.0f;
    scene.lightCount = 1;
    scene.lights[0].azimuth = 0.0f;
    scene.lights[0].elevation = 0.0f;
    scene.lights[0].intensity = 1.0f;
    for (float* c : {scene.sky, scene.horizon, scene.ground}) c[0] = c[1] = c[2] = 0.0f;
    return scene;
}

std::shared_ptr<Model3D> model(std::vector<MeshVertex> v, std::vector<uint32_t> i) {
    auto m = std::make_shared<Model3D>();
    const auto count = static_cast<uint32_t>(i.size());
    EXPECT_TRUE(m->assign(std::move(v), std::move(i), {{0, count, 0.0f, 1.0f}}));
    return m;
}

BrushParams red(float diameter) {
    BrushParams brush;
    brush.maxDiameter = diameter;
    brush.setMinDiameterRatio(1.0f);
    brush.spacing = 0.05f;
    brush.hardness = 1.0f;
    brush.color = {1.0f, 0.0f, 0.0f, 1.0f};
    return brush;
}

struct Pixel {
    int r, g, b, a;
};

Pixel at(const std::vector<uint8_t>& rgba, int width, int x, int y) {
    const uint8_t* p = rgba.data() + (static_cast<size_t>(y) * static_cast<size_t>(width) + static_cast<size_t>(x)) * 4;
    return {p[0], p[1], p[2], p[3]};
}

}  // namespace

TEST(GpuMesh, ZeigtDieTexturRichtigHerumBeleuchtet) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    g.renderer.setBrush(red(80.0f));
    g.stroke(0, 100, 511, 100);  // rotes Band im oberen Fünftel der Leinwand
    std::vector<MeshVertex> v;
    std::vector<uint32_t> i;
    quad(v, i, 1.0f, 0.0f, 0, 0, 1, 1);
    g.renderer.setModel(model(v, i));
    const Scene3D scene = frontal();
    g.renderer.setScene(scene);
    const auto image = g.renderer.readView3D(*g.device, scene, 200, 200);
    ASSERT_EQ(image.size(), 200u * 200u * 4u);
    // Quadrat füllt bei Zoom 1 etwa 64 % der Ansicht; v = 0,2 liegt oben bei y ≈ 62.
    const Pixel top = at(image, 200, 100, 62);
    EXPECT_GT(top.r, 200);
    EXPECT_LT(top.g, 60) << "oben im Bild = oben auf der Leinwand";
    const Pixel below = at(image, 200, 100, 140);
    EXPECT_GT(below.g, 200) << "weißer Hintergrund der Leinwand, frontal beleuchtet";
    const Pixel corner = at(image, 200, 2, 2);
    EXPECT_LT(corner.r, 60) << "dunkler Hintergrund neben dem Modell";
    EXPECT_EQ(corner.a, 255);
    EXPECT_GE(g.renderer.meshDrawCount(), 1u);
}

TEST(GpuMesh, LichtVonHintenLaesstDieFlaecheDunkel) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    std::vector<MeshVertex> v;
    std::vector<uint32_t> i;
    quad(v, i, 1.0f, 0.0f, 0, 0, 1, 1);
    g.renderer.setModel(model(v, i));
    Scene3D scene = frontal();
    scene.lights[0].azimuth = 3.14159f;  // Licht hinter der Fläche (Rückseite ist abgewandt)
    const auto dark = g.renderer.readView3D(*g.device, scene, 100, 100);
    ASSERT_FALSE(dark.empty());
    EXPECT_LT(at(dark, 100, 50, 50).g, 40);
    scene.lights[0].azimuth = 0.0f;
    scene.exposure = 0.5f;
    const auto half = g.renderer.readView3D(*g.device, scene, 100, 100);
    EXPECT_NEAR(at(half, 100, 50, 50).g, 128, 25) << "Belichtung 50 %";
}

TEST(GpuMesh, TiefeVerdecktDasHintere) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    g.renderer.setBrush(red(120.0f));
    g.stroke(0, 60, 511, 60);  // oberes Band rot, Rest weiß
    std::vector<MeshVertex> v;
    std::vector<uint32_t> i;
    quad(v, i, 0.4f, 0.5f, 0.0f, 0.1f, 1.0f, 0.15f);  // vorne: rotes Band
    quad(v, i, 1.0f, -0.5f, 0.0f, 0.6f, 1.0f, 0.9f);  // hinten, später gezeichnet: weiß
    g.renderer.setModel(model(v, i));
    const auto image = g.renderer.readView3D(*g.device, frontal(), 200, 200);
    ASSERT_FALSE(image.empty());
    const Pixel center = at(image, 200, 100, 100);
    EXPECT_GT(center.r, 200);
    EXPECT_LT(center.g, 60) << "das vordere Quadrat verdeckt das hintere";
}

TEST(GpuMesh, StiftMaltUeberDenStrahltestAufDieTextur) {
    GpuRenderer g;
    ASSERT_TRUE(g.device);
    g.renderer.setBrush(red(8.0f));
    std::vector<MeshVertex> v;
    std::vector<uint32_t> i;
    quad(v, i, 1.0f, 0.0f, 0, 0, 1, 1);
    g.renderer.setModel(model(v, i));
    g.renderer.setScene(frontal());
    // Bildmitte trifft UV (0,5, 0,5) = Leinwandpixel (256, 256): Tile 3 beginnt dort.
    const float cx = kGpuSurface.width / 2.0f;
    const float cy = kGpuSurface.height / 2.0f;
    const InputSample samples[] = {gpuSample(InputPhase::Down, cx, cy), gpuSample(InputPhase::Move, cx + 20, cy),
                                   gpuSample(InputPhase::Up, cx + 20, cy)};
    g.renderer.applyInput(samples, 3, kGpuSurface);
    g.renderer.renderFrame(*g.device, kGpuSurface);
    ASSERT_EQ(g.strokes.size(), 1u);
    EXPECT_EQ(alphaAt(g.tile(3), 4, 0), 255);
    EXPECT_EQ(alphaAt(g.tile(0), 10, 10), 0);
    // Daneben: kein Strich.
    const InputSample miss[] = {gpuSample(InputPhase::Down, 3, 3), gpuSample(InputPhase::Move, 10, 3),
                                gpuSample(InputPhase::Up, 10, 3)};
    g.renderer.applyInput(miss, 3, kGpuSurface);
    g.renderer.renderFrame(*g.device, kGpuSurface);
    EXPECT_EQ(g.strokes.size(), 1u);
    // Vom Modell herunter beendet den Strich, zurück beginnt ein neuer.
    const InputSample off[] = {gpuSample(InputPhase::Down, cx, cy + 40), gpuSample(InputPhase::Move, 3, cy + 40),
                               gpuSample(InputPhase::Move, cx, cy + 60), gpuSample(InputPhase::Up, cx, cy + 60)};
    g.renderer.applyInput(off, 4, kGpuSurface);
    g.renderer.renderFrame(*g.device, kGpuSurface);
    EXPECT_EQ(g.strokes.size(), 3u);
}
