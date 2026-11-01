// Golden-Test der Füllmethoden (Spec 04 §8): GPU-Shader gegen CPU-Referenz, ± 1/255 je Kanal.
// Läuft nur auf Gerät oder Emulator mit echtem GLES-Kontext (tools/run-native-tests-on-device.sh).

#include <gtest/gtest.h>

#include <array>
#include <cmath>
#include <cstdint>
#include <cstdlib>
#include <vector>

#include "atelier/blend.h"
#include "render/gles/gles_device.h"

using atelier::BlendMode;
using Pixel = std::array<uint8_t, 4>;

namespace {

constexpr std::array<std::array<uint8_t, 3>, 12> kColors{{
    {0, 0, 0}, {255, 255, 255}, {255, 0, 0}, {0, 255, 0}, {0, 0, 255}, {128, 128, 128},
    {200, 100, 50}, {50, 180, 220}, {240, 240, 30}, {90, 30, 140}, {15, 15, 15}, {230, 200, 190},
}};
constexpr std::array<uint8_t, 5> kAlphas{255, 200, 128, 60, 0};
constexpr int kVariants = static_cast<int>(kColors.size() * kAlphas.size());  // 60

/// Farbe i als premultiplied RGBA8, wie sie in einer Ebenen-Textur stünde.
Pixel variant(int i) {
    const auto& c = kColors[static_cast<size_t>(i) % kColors.size()];
    const uint8_t a = kAlphas[static_cast<size_t>(i) / kColors.size()];
    const auto pre = [a](uint8_t v) { return static_cast<uint8_t>(std::lround(v * a / 255.0)); };
    return {pre(c[0]), pre(c[1]), pre(c[2]), a};
}

atelier::Rgba toFloat(const Pixel& p, float scale = 1.0f) {
    return {std::min(p[3] / 255.0f, p[0] / 255.0f * scale), std::min(p[3] / 255.0f, p[1] / 255.0f * scale),
            std::min(p[3] / 255.0f, p[2] / 255.0f * scale), p[3] / 255.0f};
}

Pixel toByte(const atelier::Rgba& c) {
    const auto b = [](float v) { return static_cast<uint8_t>(std::lround(std::clamp(v, 0.0f, 1.0f) * 255.0f)); };
    return {b(c.r), b(c.g), b(c.b), b(c.a)};
}

/// CPU-Referenz inkl. optionalem Overlay (normal über die Quelle, vor der Deckkraft) wie im Shader.
Pixel reference(BlendMode mode, const Pixel& src, const Pixel& dst, const Pixel* overlay, float opacity,
                float srcScale = 1.0f, float dstScale = 1.0f) {
    atelier::Rgba s = toFloat(src, srcScale);
    if (overlay != nullptr) s = atelier::composite(BlendMode::Normal, toFloat(*overlay), s);
    return toByte(atelier::composite(mode, s, toFloat(dst, dstScale), opacity));
}

int maxDiff(const Pixel& a, const Pixel& b) {
    int d = 0;
    for (int i = 0; i < 4; ++i) d = std::max(d, std::abs(int(a[i]) - int(b[i])));
    return d;
}

/// Schlecht konditioniert: schon winzige Eingangsänderungen kippen das CPU-Ergebnis (z. B. Harte Mischung genau
/// an Cb + Cs = 1). Dort sind beide Rundungen richtig; solche Pixel werden nicht verglichen.
bool illConditioned(BlendMode mode, const Pixel& src, const Pixel& dst, const Pixel* overlay, float opacity) {
    const Pixel nominal = reference(mode, src, dst, overlay, opacity);
    for (float ds : {0.999f, 1.001f}) {
        for (float db : {0.999f, 1.001f}) {
            if (maxDiff(reference(mode, src, dst, overlay, opacity, ds, db), nominal) > 1) return true;
        }
    }
    return false;
}

struct GpuFixture {
    std::unique_ptr<atelier::gles::GlesDevice> device = atelier::gles::GlesDevice::createOffscreen();
    std::unique_ptr<atelier::rhi::Texture> source;
    std::unique_ptr<atelier::rhi::Texture> backdrop;
    std::unique_ptr<atelier::rhi::Texture> overlay;
    std::unique_ptr<atelier::rhi::Texture> target;

    GpuFixture() {
        if (!device) return;
        std::vector<uint8_t> src(kVariants * kVariants * 4);
        std::vector<uint8_t> dst(src.size());
        std::vector<uint8_t> over(src.size());
        for (int y = 0; y < kVariants; ++y) {
            for (int x = 0; x < kVariants; ++x) {
                const size_t i = (static_cast<size_t>(y) * kVariants + static_cast<size_t>(x)) * 4;
                const Pixel s = variant(x);
                const Pixel d = variant(y);
                const Pixel o = variant((x * 7 + y * 3) % kVariants);
                std::copy(s.begin(), s.end(), src.begin() + static_cast<std::ptrdiff_t>(i));
                std::copy(d.begin(), d.end(), dst.begin() + static_cast<std::ptrdiff_t>(i));
                std::copy(o.begin(), o.end(), over.begin() + static_cast<std::ptrdiff_t>(i));
            }
        }
        const atelier::rhi::TextureDesc desc{kVariants, kVariants, atelier::rhi::TextureFormat::RGBA8,
                                             atelier::rhi::TextureFilter::Nearest, /* renderTarget = */ true};
        source = device->createTexture(desc, src.data());
        backdrop = device->createTexture(desc, dst.data());
        overlay = device->createTexture(desc, over.data());
        target = device->createTexture(desc, nullptr);
    }

    std::vector<uint8_t> render(BlendMode mode, float opacity, bool withOverlay) {
        const atelier::rhi::Rect all{0, 0, static_cast<float>(kVariants), static_cast<float>(kVariants)};
        device->setRenderTarget(target.get());
        device->drawComposite(all, {source.get(), all}, {backdrop.get(), all},
                              withOverlay ? atelier::rhi::CompositeInput{overlay.get(), all} : atelier::rhi::CompositeInput{},
                              mode, opacity);
        std::vector<uint8_t> out(kVariants * kVariants * 4);
        EXPECT_TRUE(device->readTexture(*target, out.data()));
        return out;
    }

    /// Anzahl abweichender Pixel (> 1/255); zählt übersprungene, schlecht konditionierte Pixel mit.
    int compare(BlendMode mode, float opacity, bool withOverlay, int& skipped) {
        const auto gpu = render(mode, opacity, withOverlay);
        int mismatches = 0;
        for (int y = 0; y < kVariants; ++y) {
            for (int x = 0; x < kVariants; ++x) {
                const Pixel s = variant(x);
                const Pixel d = variant(y);
                const Pixel o = variant((x * 7 + y * 3) % kVariants);
                const Pixel* ov = withOverlay ? &o : nullptr;
                if (illConditioned(mode, s, d, ov, opacity)) {
                    ++skipped;
                    continue;
                }
                const size_t i = (static_cast<size_t>(y) * kVariants + static_cast<size_t>(x)) * 4;
                const Pixel g{gpu[i], gpu[i + 1], gpu[i + 2], gpu[i + 3]};
                const Pixel expected = reference(mode, s, d, ov, opacity);
                if (maxDiff(g, expected) > 1) {
                    if (mismatches < 3) {
                        ADD_FAILURE() << atelier::blendModeId(mode) << " Deckkraft " << opacity << " src(" << int(s[0])
                                      << "," << int(s[1]) << "," << int(s[2]) << "," << int(s[3]) << ") dst(" << int(d[0])
                                      << "," << int(d[1]) << "," << int(d[2]) << "," << int(d[3]) << "): GPU ("
                                      << int(g[0]) << "," << int(g[1]) << "," << int(g[2]) << "," << int(g[3])
                                      << ") CPU (" << int(expected[0]) << "," << int(expected[1]) << ","
                                      << int(expected[2]) << "," << int(expected[3]) << ")";
                    }
                    ++mismatches;
                }
            }
        }
        return mismatches;
    }
};

}  // namespace

TEST(GpuBlend, AlleFuellmethodenStimmenMitDerCpuReferenzUeberein) {
    GpuFixture f;
    ASSERT_TRUE(f.device) << "Kein GLES-Kontext verfügbar";
    int skipped = 0;
    int compared = 0;
    for (int m = 0; m < atelier::kBlendModeCount; ++m) {
        const auto mode = static_cast<BlendMode>(m);
        for (float opacity : {1.0f, 0.6f}) {
            EXPECT_EQ(f.compare(mode, opacity, false, skipped), 0) << atelier::blendModeId(mode) << " " << opacity;
            compared += kVariants * kVariants;
        }
    }
    // Schlecht konditionierte Pixel müssen die Ausnahme bleiben, sonst prüft der Test nichts mehr.
    EXPECT_LT(skipped, compared / 50) << skipped << " von " << compared << " Pixeln übersprungen";
    std::printf("[ INFO     ] %d von %d Pixeln verglichen, %d schlecht konditioniert übersprungen\n",
                compared - skipped, compared, skipped);
}

TEST(GpuBlend, OverlayWirdVorDerFuellmethodeNormalUeberDieQuelleGelegt) {
    GpuFixture f;
    ASSERT_TRUE(f.device);
    int skipped = 0;
    for (BlendMode mode : {BlendMode::Normal, BlendMode::Multiply, BlendMode::Screen, BlendMode::Color}) {
        EXPECT_EQ(f.compare(mode, 0.5f, true, skipped), 0) << atelier::blendModeId(mode);
    }
}
