#include <gtest/gtest.h>

#include <array>
#include <cmath>
#include <set>
#include <string>

#include "atelier/blend.h"

using atelier::BlendMode;
using atelier::blendColors;
using atelier::composite;
using atelier::Rgba;

namespace {

float channel(BlendMode mode, float cb, float cs) { return blendColors(mode, {cb, cb, cb}, {cs, cs, cs})[0]; }

float lum(const std::array<float, 3>& c) { return 0.3f * c[0] + 0.59f * c[1] + 0.11f * c[2]; }
float sat(const std::array<float, 3>& c) {
    return std::max({c[0], c[1], c[2]}) - std::min({c[0], c[1], c[2]});
}

struct Expected {
    BlendMode mode;
    float darkOverLight;  ///< Hintergrund 0,25, Quelle 0,75
    float lightOverDark;  ///< Hintergrund 0,75, Quelle 0,25
};

// Von Hand nach den Formeln in Spec 04 §5 (W3C Compositing Level 1 bzw. Adobe) gerechnet.
const Expected kSeparable[] = {
    {BlendMode::Normal, 0.75f, 0.25f},
    {BlendMode::Multiply, 0.1875f, 0.1875f},
    {BlendMode::Darken, 0.25f, 0.25f},
    {BlendMode::Shade, 0.25f, 0.25f},
    {BlendMode::ColorBurn, 0.0f, 0.0f},
    {BlendMode::LinearBurn, 0.0f, 0.0f},
    {BlendMode::Lighten, 0.75f, 0.75f},
    {BlendMode::Screen, 0.8125f, 0.8125f},
    {BlendMode::ColorDodge, 1.0f, 1.0f},
    {BlendMode::LinearDodge, 1.0f, 1.0f},
    {BlendMode::Overlay, 0.375f, 0.625f},
    {BlendMode::SoftLight, 0.375f, 0.65625f},
    {BlendMode::HardLight, 0.625f, 0.375f},
    {BlendMode::VividLight, 0.5f, 0.5f},
    {BlendMode::LinearLight, 0.75f, 0.25f},
    {BlendMode::PinLight, 0.5f, 0.5f},
    {BlendMode::HardMix, 1.0f, 1.0f},
    {BlendMode::Difference, 0.5f, 0.5f},
    {BlendMode::Exclusion, 0.625f, 0.625f},
    {BlendMode::Subtract, 0.0f, 0.5f},
    {BlendMode::Divide, 1.0f / 3.0f, 1.0f},
};

}  // namespace

TEST(Blend, SeparierbareModiStimmenMitHandgerechnetenWertenUeberein) {
    for (const auto& e : kSeparable) {
        EXPECT_NEAR(channel(e.mode, 0.25f, 0.75f), e.darkOverLight, 1e-5f) << atelier::blendModeId(e.mode);
        EXPECT_NEAR(channel(e.mode, 0.75f, 0.25f), e.lightOverDark, 1e-5f) << atelier::blendModeId(e.mode);
    }
}

TEST(Blend, GrenzfaelleDerDivisionsmodi) {
    EXPECT_FLOAT_EQ(channel(BlendMode::ColorBurn, 1.0f, 0.0f), 1.0f);  // weißer Hintergrund bleibt weiß
    EXPECT_FLOAT_EQ(channel(BlendMode::ColorBurn, 0.5f, 0.0f), 0.0f);
    EXPECT_FLOAT_EQ(channel(BlendMode::ColorDodge, 0.0f, 1.0f), 0.0f);  // schwarzer Hintergrund bleibt schwarz
    EXPECT_FLOAT_EQ(channel(BlendMode::ColorDodge, 0.5f, 1.0f), 1.0f);
    EXPECT_FLOAT_EQ(channel(BlendMode::Divide, 0.0f, 0.0f), 0.0f);
    EXPECT_FLOAT_EQ(channel(BlendMode::Divide, 0.5f, 0.0f), 1.0f);
    EXPECT_FLOAT_EQ(channel(BlendMode::HardMix, 0.5f, 0.49f), 0.0f);
    EXPECT_FLOAT_EQ(channel(BlendMode::SoftLight, 0.64f, 1.0f), 0.8f);  // sqrt-Zweig
}

TEST(Blend, DunklereUndHellereFarbeWaehlenGanzeFarben) {
    const std::array<float, 3> red{1.0f, 0.0f, 0.0f};    // Luminanz 0,30
    const std::array<float, 3> green{0.0f, 1.0f, 0.0f};  // Luminanz 0,59
    EXPECT_EQ(blendColors(BlendMode::DarkerColor, green, red), red);
    EXPECT_EQ(blendColors(BlendMode::LighterColor, green, red), green);
}

TEST(Blend, FarbmodiUebernehmenDieRichtigenEigenschaften) {
    const std::array<float, 3> colors[] = {
        {0.9f, 0.2f, 0.1f}, {0.1f, 0.6f, 0.3f}, {0.2f, 0.3f, 0.8f}, {0.5f, 0.5f, 0.5f}, {0.95f, 0.9f, 0.1f}};
    for (const auto& cb : colors) {
        for (const auto& cs : colors) {
            const auto color = blendColors(BlendMode::Color, cb, cs);
            const auto luminosity = blendColors(BlendMode::Luminosity, cb, cs);
            const auto hue = blendColors(BlendMode::Hue, cb, cs);
            const auto saturation = blendColors(BlendMode::Saturation, cb, cs);
            EXPECT_NEAR(lum(color), lum(cb), 1e-4f);       // Helligkeit vom Hintergrund
            EXPECT_NEAR(lum(luminosity), lum(cs), 1e-4f);  // Helligkeit von der Quelle
            EXPECT_NEAR(lum(hue), lum(cb), 1e-4f);
            EXPECT_NEAR(lum(saturation), lum(cb), 1e-4f);
            for (const auto* c : {&color, &luminosity, &hue, &saturation}) {
                for (float v : *c) {
                    EXPECT_GE(v, -1e-5f);
                    EXPECT_LE(v, 1.0f + 1e-5f);
                }
            }
        }
    }
    // Sättigung vom Hintergrund, solange kein Kanal abgeschnitten werden muss.
    const std::array<float, 3> muted{0.5f, 0.45f, 0.4f};
    const std::array<float, 3> vivid{0.2f, 0.7f, 0.3f};
    EXPECT_NEAR(sat(blendColors(BlendMode::Hue, muted, vivid)), sat(muted), 1e-4f);
    EXPECT_NEAR(sat(blendColors(BlendMode::Saturation, muted, vivid)), sat(vivid), 1e-4f);
}

TEST(Blend, NormalMitTransparenzIstUeber) {
    const Rgba src{0.25f, 0.0f, 0.0f, 0.5f};  // halbtransparentes Rot, premultiplied
    const Rgba dst{0.0f, 0.0f, 1.0f, 1.0f};
    const Rgba out = composite(BlendMode::Normal, src, dst);
    EXPECT_FLOAT_EQ(out.r, 0.25f);
    EXPECT_FLOAT_EQ(out.b, 0.5f);
    EXPECT_FLOAT_EQ(out.a, 1.0f);
}

TEST(Blend, TransparenterHintergrundUebernimmtDieQuelleUnveraendert) {
    const Rgba src{0.2f, 0.3f, 0.1f, 0.6f};
    for (int m = 0; m < atelier::kBlendModeCount; ++m) {
        const auto mode = static_cast<BlendMode>(m);
        const Rgba out = composite(mode, src, Rgba{});
        EXPECT_FLOAT_EQ(out.r, src.r) << atelier::blendModeId(mode);
        EXPECT_FLOAT_EQ(out.a, src.a) << atelier::blendModeId(mode);
        const Rgba kept = composite(mode, Rgba{}, src);  // transparente Quelle ändert nichts
        EXPECT_FLOAT_EQ(kept.g, src.g) << atelier::blendModeId(mode);
        EXPECT_FLOAT_EQ(kept.a, src.a) << atelier::blendModeId(mode);
    }
}

TEST(Blend, KeinNaNBeiGrauenFarbenAufTransparentemHintergrund) {
    // Fast graue Quelle: setLum erzeugt winzig negative Kanäle mit l ≈ n (vorher 0/0).
    const Rgba gray{0.0235f, 0.0235f, 0.0235f, 0.392f};
    for (int m = 0; m < atelier::kBlendModeCount; ++m) {
        const auto mode = static_cast<BlendMode>(m);
        const Rgba out = composite(mode, gray, Rgba{});
        EXPECT_FALSE(std::isnan(out.r)) << atelier::blendModeId(mode);
        EXPECT_FLOAT_EQ(out.r, gray.r) << atelier::blendModeId(mode);
        for (float v : blendColors(mode, {0.0f, 0.0f, 0.0f}, {0.06f, 0.06f, 0.06f})) {
            EXPECT_FALSE(std::isnan(v)) << atelier::blendModeId(mode);
        }
    }
}

TEST(Blend, DeckkraftSchwaechtDieQuelleAb) {
    const Rgba black{0.0f, 0.0f, 0.0f, 1.0f};
    const Rgba white{1.0f, 1.0f, 1.0f, 1.0f};
    EXPECT_FLOAT_EQ(composite(BlendMode::Multiply, black, white, 0.25f).r, 0.75f);
    EXPECT_FLOAT_EQ(composite(BlendMode::Normal, black, white, 0.0f).r, 1.0f);
    EXPECT_FLOAT_EQ(composite(BlendMode::Normal, black, white, 3.0f).r, 0.0f);  // begrenzt auf 1
}

TEST(Blend, AchtBitVarianteRundetWieEineTextur) {
    const auto out = atelier::composite8(BlendMode::Multiply, {128, 128, 128, 255}, {255, 64, 0, 255});
    EXPECT_EQ(out[0], 128);
    EXPECT_EQ(out[1], 32);  // 0,502 · 0,251 · 255 = 32,1
    EXPECT_EQ(out[2], 0);
    EXPECT_EQ(out[3], 255);
}

TEST(Blend, AlleSiebenundzwanzigModiHabenEindeutigeKennungen) {
    std::set<std::string> ids;
    for (int m = 0; m < atelier::kBlendModeCount; ++m) {
        ids.insert(atelier::blendModeId(static_cast<BlendMode>(m)));
    }
    EXPECT_EQ(ids.size(), 27u);
    EXPECT_EQ(ids.count("unknown"), 0u);
    EXPECT_STREQ(atelier::blendModeId(static_cast<BlendMode>(27)), "unknown");
}
