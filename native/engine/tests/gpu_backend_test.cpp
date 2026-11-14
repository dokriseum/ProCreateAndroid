// Parität der Backends (M1-RD-02): dieselben RHI-Aufrufe auf GLES und Vulkan, Ergebnisse pixelweise verglichen.
// Deckt alle Zeichenbefehle ab – Rechteck mit Ansicht und Schere, Dabs in allen Mischarten mit Form, Körnung und
// Wischen, Komposit mit Füllmethoden, Gleitkomma-Puffer. Die übrigen GPU-Tests laufen zusätzlich je Backend.

#include <gtest/gtest.h>

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstdlib>
#include <functional>
#include <memory>
#include <string>
#include <vector>

#include "atelier/rhi/rhi.h"
#include "render/device_factory.h"

namespace {

using namespace atelier;

constexpr int kSize = 96;

struct Devices {
    std::unique_ptr<rhi::Device> gles = render::createOffscreenDevice(rhi::Backend::Gles);
    std::unique_ptr<rhi::Device> vulkan = render::createOffscreenDevice(rhi::Backend::Vulkan);
};

std::vector<uint8_t> gradient(int width, int height, bool opaque) {
    std::vector<uint8_t> pixels(static_cast<size_t>(width) * static_cast<size_t>(height) * 4);
    for (int y = 0; y < height; ++y) {
        for (int x = 0; x < width; ++x) {
            const size_t i = (static_cast<size_t>(y) * static_cast<size_t>(width) + static_cast<size_t>(x)) * 4;
            const int a = opaque ? 255 : 64 + (x * 191) / std::max(1, width - 1);
            pixels[i + 0] = static_cast<uint8_t>(((x * 255) / std::max(1, width - 1)) * a / 255);
            pixels[i + 1] = static_cast<uint8_t>(((y * 255) / std::max(1, height - 1)) * a / 255);
            pixels[i + 2] = static_cast<uint8_t>((((x ^ y) & 15) * 17) * a / 255);
            pixels[i + 3] = static_cast<uint8_t>(a);
        }
    }
    return pixels;
}

/// Graustufenbild als RGBA (Rotkanal zählt): Ring bzw. Rauschen für Form und Körnung.
std::vector<uint8_t> grayImage(int size, bool noise) {
    std::vector<uint8_t> pixels(static_cast<size_t>(size) * static_cast<size_t>(size) * 4);
    uint32_t seed = 12345;
    for (int y = 0; y < size; ++y) {
        for (int x = 0; x < size; ++x) {
            uint8_t v;
            if (noise) {
                seed = seed * 1664525u + 1013904223u;
                v = static_cast<uint8_t>(seed >> 24);
            } else {
                const float dx = (static_cast<float>(x) + 0.5f) / static_cast<float>(size) - 0.5f;
                const float dy = (static_cast<float>(y) + 0.5f) / static_cast<float>(size) - 0.5f;
                const float r = std::sqrt(dx * dx + dy * dy);
                v = r < 0.45f && r > 0.25f ? 255 : (r < 0.1f ? 160 : 0);
            }
            const size_t i = (static_cast<size_t>(y) * static_cast<size_t>(size) + static_cast<size_t>(x)) * 4;
            pixels[i] = pixels[i + 1] = pixels[i + 2] = v;
            pixels[i + 3] = 255;
        }
    }
    return pixels;
}

using Scene = std::function<bool(rhi::Device&, rhi::Texture& target)>;

/// Zeichnet die Szene in ein frisches RGBA8-Ziel und liest es zurück; leer bei Fehler.
std::vector<uint8_t> render(rhi::Device& device, const Scene& scene) {
    auto target = device.createTexture({kSize, kSize, rhi::TextureFormat::RGBA8, rhi::TextureFilter::Linear, true},
                                       nullptr);
    if (!target) return {};
    device.beginFrame({kSize, kSize});
    device.setRenderTarget(target.get());
    device.clear({0.0f, 0.0f, 0.0f, 0.0f});
    if (!scene(device, *target)) return {};
    device.setRenderTarget(nullptr);
    device.endFrame();
    std::vector<uint8_t> out(static_cast<size_t>(kSize) * kSize * 4);
    if (!device.readTexture(*target, out.data())) return {};
    return out;
}

/// Vergleicht beide Backends; meldet die größte Abweichung und wie viele Kanäle über der Toleranz liegen.
void expectParity(const char* name, const Scene& scene, int tolerance) {
    Devices d;
    if (!d.gles || !d.vulkan) GTEST_SKIP() << "GLES oder Vulkan auf diesem Gerät nicht verfügbar";
    const std::vector<uint8_t> a = render(*d.gles, scene);
    const std::vector<uint8_t> b = render(*d.vulkan, scene);
    ASSERT_EQ(a.size(), static_cast<size_t>(kSize) * kSize * 4) << name << ": GLES";
    ASSERT_EQ(b.size(), a.size()) << name << ": Vulkan";
    int worst = 0;
    size_t over = 0;
    size_t worstIndex = 0;
    bool ink = false;
    for (size_t i = 0; i < a.size(); ++i) {
        const int diff = std::abs(static_cast<int>(a[i]) - static_cast<int>(b[i]));
        if (diff > worst) {
            worst = diff;
            worstIndex = i;
        }
        if (diff > tolerance) ++over;
        if (i % 4 == 3 && a[i] != 0) ink = true;
    }
    EXPECT_TRUE(ink) << name << ": Szene zeichnet nichts";
    const size_t pixel = worstIndex / 4;
    EXPECT_EQ(over, 0u) << name << ": größte Abweichung " << worst << "/255 bei (" << pixel % kSize << ", "
                        << pixel / kSize << ") Kanal " << worstIndex % 4 << ", GLES " << int(a[worstIndex])
                        << " / Vulkan " << int(b[worstIndex]);
}

rhi::DabInstance dab(float x, float y, float radius, float opacity) {
    rhi::DabInstance d;
    d.x = x;
    d.y = y;
    d.radius = radius;
    d.opacity = opacity;
    return d;
}

}  // namespace

TEST(GpuBackend, RechteckMitAnsichtSchereUndDeckkraft) {
    expectParity(
        "Rechteck",
        [](rhi::Device& device, rhi::Texture&) {
            const auto pixels = gradient(32, 32, false);
            auto linear = device.createTexture({32, 32, rhi::TextureFormat::RGBA8, rhi::TextureFilter::Linear},
                                               pixels.data());
            const uint8_t checker[16] = {255, 255, 255, 255, 40, 40, 40, 255, 40, 40, 40, 255, 255, 255, 255, 255};
            auto repeat = device.createTexture(
                {2, 2, rhi::TextureFormat::RGBA8, rhi::TextureFilter::Nearest, false, /* repeat = */ true}, checker);
            if (!linear || !repeat) return false;
            device.drawTexturedQuad(*repeat, {0, 0, 96, 24}, {0, 0, 12, 3});  // Schachbrett über den Rand hinaus
            device.drawTexturedQuad(*linear, {4, 28, 40, 40}, {8, 8, 16, 16}, 0.7f);  // Ausschnitt, vergrößert
            const float c = std::cos(0.4f);
            const float s = std::sin(0.4f);
            const rhi::Transform2D view{c * 0.8f, s * 0.8f, -s * 0.8f, c * 0.8f, 60.0f, 30.0f};
            device.setQuadTransform(&view, false);
            device.drawTexturedQuad(*linear, {0, 0, 32, 32});
            device.setQuadTransform(&view, true);  // pixelig bei starkem Zoom
            device.drawTexturedQuad(*linear, {0, 34, 32, 32}, {0, 0, 32, 32}, 0.5f);
            device.setQuadTransform(nullptr, false);
            const rhi::Rect scissor{50.5f, 70.2f, 30.0f, 20.0f};
            device.setScissor(&scissor);
            device.clear({0.2f, 0.0f, 0.4f, 0.6f});
            device.drawTexturedQuad(*linear, {40, 60, 56, 36});
            device.setScissor(nullptr);
            return true;
        },
        2);
}

TEST(GpuBackend, RundeDabsInAllenMischarten) {
    expectParity(
        "Dabs",
        [](rhi::Device& device, rhi::Texture& target) {
            const auto background = gradient(kSize, kSize, true);
            device.writeRegion(target, {0, 0, kSize, kSize}, background.data());
            const rhi::DabInstance row[] = {dab(12, 12, 9, 1.0f), dab(22, 14, 6.5f, 0.6f), dab(34, 12, 3.2f, 0.9f),
                                            dab(44, 13, 0.7f, 1.0f)};
            rhi::DabStyle style;
            style.color = {0.9f, 0.2f, 0.1f, 0.8f};
            style.hardness = 0.3f;
            for (int mode = 0; mode < 4; ++mode) {
                style.accumulate = static_cast<rhi::DabAccumulate>(mode);
                rhi::DabInstance moved[4];
                for (int i = 0; i < 4; ++i) {
                    moved[i] = row[i];
                    moved[i].y += 22.0f * static_cast<float>(mode);
                }
                device.drawDabs(moved, 4, style);
                style.harden = !style.harden;
            }
            // Gedreht und gestreckt.
            rhi::DabInstance stretched = dab(75, 50, 14, 0.8f);
            stretched.angle = 0.7f;
            stretched.scaleX = 1.0f;
            stretched.scaleY = 0.35f;
            rhi::DabStyle plain;
            plain.color = {0.1f, 0.3f, 1.0f, 1.0f};
            plain.hardness = 0.9f;
            device.drawDabs(&stretched, 1, plain);
            return true;
        },
        2);
}

TEST(GpuBackend, FormKoernungUndMipmaps) {
    expectParity(
        "Form und Körnung",
        [](rhi::Device& device, rhi::Texture&) {
            const auto ring = grayImage(64, false);
            const auto noise = grayImage(32, true);
            auto shape = device.createTexture(
                {64, 64, rhi::TextureFormat::RGBA8, rhi::TextureFilter::Linear, false, false, /* mipmaps = */ true},
                ring.data());
            auto grain = device.createTexture({32, 32, rhi::TextureFormat::RGBA8, rhi::TextureFilter::Linear, false,
                                               /* repeat = */ true},
                                              noise.data());
            if (!shape || !grain) return false;
            rhi::DabStyle style;
            style.color = {0.2f, 0.7f, 0.3f, 1.0f};
            style.shape = shape.get();
            style.grain = grain.get();
            style.grainScale = 1.5f;
            const float c = std::cos(0.3f);
            const float s = std::sin(0.3f);
            style.toCanvas = {c, s, -s, c, 0.0f, 0.0f};
            rhi::DabInstance big = dab(30, 30, 26, 1.0f);
            big.depth = 0.8f;
            big.grainX = 30.0f;
            big.grainY = 30.0f;
            big.angle = 0.25f;
            device.drawDabs(&big, 1, style);
            style.invertShape = true;
            rhi::DabInstance moving = dab(72, 26, 18, 0.9f);
            moving.depth = 0.5f;
            moving.grainX = 5.0f;
            moving.grainY = 9.0f;
            moving.grainAngle = 1.1f;
            moving.scaleX = -1.0f;  // gespiegelt
            device.drawDabs(&moving, 1, style);
            // Kleine Dabs lesen die Verkleinerungsstufen.
            style.invertShape = false;
            style.grain = nullptr;
            const rhi::DabInstance small[] = {dab(20, 80, 6, 1.0f), dab(40, 80, 3, 1.0f), dab(60, 80, 1.5f, 1.0f)};
            device.drawDabs(small, 3, style);
            return true;
        },
        // Verkleinerungsstufen filtert jede GPU etwas anders (glGenerateMipmap gegenüber vkCmdBlitImage).
        6);
}

TEST(GpuBackend, RadierenUndWischen) {
    expectParity(
        "Radieren und Wischen",
        [](rhi::Device& device, rhi::Texture& target) {
            const auto background = gradient(kSize, kSize, false);
            device.writeRegion(target, {0, 0, kSize, kSize}, background.data());
            rhi::DabStyle erase;
            erase.accumulate = rhi::DabAccumulate::Erase;
            erase.hardness = 0.5f;
            const rhi::DabInstance holes[] = {dab(20, 20, 12, 1.0f), dab(45, 20, 8, 0.5f)};
            device.drawDabs(holes, 2, erase);

            const auto stripes = gradient(24, 24, true);
            auto smudge = device.createTexture({24, 24, rhi::TextureFormat::RGBA8, rhi::TextureFilter::Linear},
                                               stripes.data());
            if (!smudge) return false;
            rhi::DabStyle wipe;
            wipe.accumulate = rhi::DabAccumulate::Smudge;
            wipe.hardness = 0.2f;
            wipe.smudge = smudge.get();
            wipe.toSmudge = {1.0f, 0.0f, 0.0f, 1.0f, -48.0f, -48.0f};
            const rhi::DabInstance wipes[] = {dab(60, 60, 12, 0.8f)};
            device.drawDabs(wipes, 1, wipe);
            wipe.toSmudge = {0.5f, 0.0f, 0.0f, 0.5f, -10.0f, -30.0f};
            const rhi::DabInstance more[] = {dab(25, 70, 10, 0.6f)};
            device.drawDabs(more, 1, wipe);
            return true;
        },
        2);
}

TEST(GpuBackend, KompositMitFuellmethodenUndOverlay) {
    expectParity(
        "Komposit",
        [](rhi::Device& device, rhi::Texture&) {
            const auto src = gradient(32, 32, false);
            const auto dst = gradient(32, 32, true);
            std::vector<uint8_t> over = grayImage(32, true);
            for (size_t i = 0; i < over.size(); i += 4) over[i + 3] = over[i];  // Deckung = Wert, premultiplied
            const rhi::TextureDesc desc{32, 32, rhi::TextureFormat::RGBA8, rhi::TextureFilter::Nearest};
            auto source = device.createTexture(desc, src.data());
            auto backdrop = device.createTexture(desc, dst.data());
            auto overlay = device.createTexture(desc, over.data());
            if (!source || !backdrop || !overlay) return false;
            const BlendMode modes[] = {BlendMode::Normal, BlendMode::Multiply, BlendMode::ColorBurn, BlendMode::Screen,
                                       BlendMode::SoftLight, BlendMode::Difference, BlendMode::Hue, BlendMode::Luminosity,
                                       BlendMode::Divide};
            int i = 0;
            for (BlendMode mode : modes) {
                const float x = static_cast<float>((i % 3) * 32);
                const float y = static_cast<float>((i / 3) * 32);
                const rhi::Rect rect{0, 0, 32, 32};
                rhi::CompositeInput o{i % 2 == 0 ? overlay.get() : nullptr, rect, 0.7f, i % 4 == 2};
                device.drawComposite({x, y, 32, 32}, {source.get(), rect}, {backdrop.get(), rect}, o, mode,
                                     0.4f + 0.07f * static_cast<float>(i));
                ++i;
            }
            return true;
        },
        2);
}

TEST(GpuBackend, GleitkommaPufferAddiertUeberEins) {
    expectParity(
        "Gleitkomma",
        [](rhi::Device& device, rhi::Texture& target) {
            auto buffer = device.createTexture(
                {kSize, kSize, rhi::TextureFormat::RGBA16F, rhi::TextureFilter::Linear, true}, nullptr);
            if (!buffer) buffer = device.createTexture({kSize, kSize, rhi::TextureFormat::RGBA8,
                                                        rhi::TextureFilter::Linear, true}, nullptr);
            if (!buffer) return false;
            device.setRenderTarget(buffer.get());
            device.clear({0, 0, 0, 0});
            rhi::DabStyle add;
            add.accumulate = rhi::DabAccumulate::Add;
            add.color = {1.0f, 0.5f, 0.0f, 0.3f};
            add.hardness = 0.0f;
            std::vector<rhi::DabInstance> dabs;
            for (int i = 0; i < 40; ++i) dabs.push_back(dab(20.0f + static_cast<float>(i) * 1.4f, 48, 16, 0.25f));
            device.drawDabs(dabs.data(), dabs.size(), add);
            device.setRenderTarget(&target);
            device.drawTexturedQuad(*buffer, {0, 0, kSize, kSize});  // Alpha über 1 wird heruntergeteilt
            return true;
        },
        2);
}

TEST(GpuBackend, GleicheFehlerfaelle) {
    Devices d;
    if (!d.gles || !d.vulkan) GTEST_SKIP() << "GLES oder Vulkan auf diesem Gerät nicht verfügbar";
    for (rhi::Device* device : {d.gles.get(), d.vulkan.get()}) {
        SCOPED_TRACE(rhi::backendName(device->backend()));
        const uint8_t pixel[8] = {};
        EXPECT_EQ(device->createTexture({1, 1, rhi::TextureFormat::RGBA16F}, pixel), nullptr)
            << "Gleitkomma nur ohne Startinhalt";
        auto plain = device->createTexture({4, 4, rhi::TextureFormat::RGBA8}, nullptr);
        ASSERT_TRUE(plain);
        uint8_t out[64];
        EXPECT_FALSE(device->readTexture(*plain, out)) << "nur Zeichenziele lassen sich lesen";
        EXPECT_EQ(device->frameContentsPreserved(), false);
        EXPECT_EQ(device->beginFrame({300, 200}), (SurfaceSize{1, 1})) << "ohne Fenster eine 1×1-Oberfläche";
        device->endFrame();
        EXPECT_EQ(device->lastFrameId(), 0u);
    }
    EXPECT_EQ(d.gles->backend(), rhi::Backend::Gles);
    EXPECT_EQ(d.vulkan->backend(), rhi::Backend::Vulkan);
}

TEST(GpuBackend, ZurueckgeschriebeneBereicheBleibenGleich) {
    Devices d;
    if (!d.gles || !d.vulkan) GTEST_SKIP() << "GLES oder Vulkan auf diesem Gerät nicht verfügbar";
    const auto pixels = gradient(40, 24, false);
    for (rhi::Device* device : {d.gles.get(), d.vulkan.get()}) {
        SCOPED_TRACE(rhi::backendName(device->backend()));
        auto texture =
            device->createTexture({64, 64, rhi::TextureFormat::RGBA8, rhi::TextureFilter::Nearest, true}, nullptr);
        ASSERT_TRUE(texture);
        device->writeRegion(*texture, {10, 20, 40, 24}, pixels.data());
        std::vector<uint8_t> back(pixels.size());
        ASSERT_TRUE(device->readRegion(*texture, {10, 20, 40, 24}, back.data()));
        EXPECT_EQ(back, pixels);
    }
}

TEST(GpuBackend, NassmischungEigeneFarbeUndAbstufung) {
    expectParity(
        "Nassmischung",
        [](rhi::Device& device, rhi::Texture& target) {
            const auto background = gradient(kSize, kSize, false);
            device.writeRegion(target, {0, 0, kSize, kSize}, background.data());
            const auto noise = grayImage(32, true);
            auto grain = device.createTexture({32, 32, rhi::TextureFormat::RGBA8, rhi::TextureFilter::Linear, false,
                                               /* repeat = */ true},
                                              noise.data());
            const auto stripes = gradient(24, 24, true);
            auto smudge = device.createTexture({24, 24, rhi::TextureFormat::RGBA8, rhi::TextureFilter::Linear},
                                               stripes.data());
            if (!grain || !smudge) return false;
            // Eigene Farben pro Dab und Abstufung auf der Körnung.
            rhi::DabStyle tinted;
            tinted.color = {0.2f, 0.2f, 0.2f, 1.0f};
            tinted.grain = grain.get();
            tinted.grade = 0.7f;
            rhi::DabInstance a = dab(20, 20, 14, 1.0f);
            a.depth = 1.0f;
            a.tinted = 1.0f;
            a.r = 0.9f;
            a.g = 0.6f;
            a.b = 0.1f;
            rhi::DabInstance b = dab(45, 20, 10, 0.8f);  // ohne eigene Farbe: Pinselfarbe
            const rhi::DabInstance pair[] = {a, b};
            device.drawDabs(pair, 2, tinted);
            // Nassmischung: Dab-Farbe halb mit weichgezeichneter Quelle gemischt.
            rhi::DabStyle wet;
            wet.accumulate = rhi::DabAccumulate::Smudge;
            wet.color = {0.1f, 0.3f, 0.9f, 1.0f};
            wet.hardness = 0.4f;
            wet.smudge = smudge.get();
            wet.toSmudge = {1.0f, 0.0f, 0.0f, 1.0f, -48.0f, -48.0f};
            rhi::DabInstance w = dab(60, 60, 12, 0.9f);
            w.mix = 0.5f;
            w.blur = 3.0f;
            device.drawDabs(&w, 1, wet);
            return true;
        },
        2);
}
