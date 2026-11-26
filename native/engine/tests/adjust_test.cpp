// Anpassungen (Spec 07): Farb- und Filterfunktionen auf der CPU mit festen Parametern.

#include <gtest/gtest.h>

#include <cmath>
#include <vector>

#include "atelier/adjust.h"

using atelier::AdjustKind;
using atelier::AdjustParams;

namespace {

constexpr int kW = 64;
constexpr int kH = 64;
const atelier::rhi::Rect kAll{0, 0, kW, kH};

/// Deckendes Bild in einer Farbe (0…255), optional nur ein Quadrat (16..48), sonst transparent.
std::vector<uint8_t> image(int r, int g, int b, bool square = false) {
    std::vector<uint8_t> out(kW * kH * 4, 0);
    for (int y = 0; y < kH; ++y) {
        for (int x = 0; x < kW; ++x) {
            if (square && (x < 16 || x >= 48 || y < 16 || y >= 48)) continue;
            uint8_t* p = out.data() + (y * kW + x) * 4;
            p[0] = static_cast<uint8_t>(r);
            p[1] = static_cast<uint8_t>(g);
            p[2] = static_cast<uint8_t>(b);
            p[3] = 255;
        }
    }
    return out;
}

std::vector<uint8_t> run(const std::vector<uint8_t>& src, AdjustParams p) {
    std::vector<uint8_t> dst = src;
    atelier::applyAdjustment(src, dst, kW, kH, kAll, p);
    return dst;
}

const uint8_t* at(const std::vector<uint8_t>& img, int x, int y) { return img.data() + (y * kW + x) * 4; }

}  // namespace

TEST(Adjust, FarbtonDrehtUndSaettigungEntfaerbt) {
    AdjustParams p;
    p.kind = AdjustKind::HueSaturationBrightness;
    p.v[0] = 120;  // Rot → Grün
    auto out = run(image(255, 0, 0), p);
    EXPECT_NEAR(at(out, 5, 5)[1], 255, 1);
    EXPECT_NEAR(at(out, 5, 5)[0], 0, 1);
    p.v[0] = 0;
    p.v[1] = -1;  // ganz entsättigt
    out = run(image(200, 100, 50), p);
    EXPECT_EQ(at(out, 5, 5)[0], at(out, 5, 5)[1]);
    EXPECT_EQ(at(out, 5, 5)[1], at(out, 5, 5)[2]);
    p.v[1] = 0;
    p.v[2] = -1;  // Helligkeit ganz herunter
    out = run(image(200, 100, 50), p);
    EXPECT_EQ(at(out, 5, 5)[0], 0);
    EXPECT_EQ(at(out, 5, 5)[3], 255) << "Alpha bleibt";
}

TEST(Adjust, FarbbalanceVerschiebtMitten) {
    AdjustParams p;
    p.kind = AdjustKind::ColorBalance;
    p.v[3] = 1;  // Mitten Richtung Rot
    const auto out = run(image(128, 128, 128), p);
    EXPECT_GT(at(out, 5, 5)[0], 160);
    EXPECT_LT(at(out, 5, 5)[1], 128);
}

TEST(Adjust, KurvenUndVerlaufsumsetzung) {
    AdjustParams curves;
    curves.kind = AdjustKind::Curves;
    curves.lut.resize(4 * 256);
    for (int i = 0; i < 256; ++i) {
        curves.lut[i] = 1.0f - static_cast<float>(i) / 255.0f;  // Gesamt: umkehren
        for (int k = 1; k < 4; ++k) curves.lut[k * 256 + i] = static_cast<float>(i) / 255.0f;
    }
    auto out = run(image(255, 0, 0), curves);
    EXPECT_EQ(at(out, 5, 5)[0], 0);
    EXPECT_EQ(at(out, 5, 5)[1], 255);

    AdjustParams map;
    map.kind = AdjustKind::GradientMap;
    map.v[0] = 1;
    map.lut.resize(256 * 3);
    for (int i = 0; i < 256; ++i) {  // Schwarz → Blau, Weiß → Gelb
        const float t = static_cast<float>(i) / 255.0f;
        map.lut[i * 3] = t;
        map.lut[i * 3 + 1] = t;
        map.lut[i * 3 + 2] = 1 - t;
    }
    out = run(image(0, 0, 0), map);
    EXPECT_EQ(at(out, 5, 5)[2], 255);
    EXPECT_EQ(at(out, 5, 5)[0], 0);
}

TEST(Adjust, GaussVerteiltFarbeInsLeereUndErhaeltDieMenge) {
    AdjustParams p;
    p.kind = AdjustKind::GaussianBlur;
    p.v[0] = 6;
    const auto src = image(255, 255, 255, true);
    const auto out = run(src, p);
    EXPECT_GT(at(out, 14, 32)[3], 0) << "Farbe außerhalb des Quadrats";
    EXPECT_LT(at(out, 16, 32)[3], 255) << "Kante weich";
    EXPECT_EQ(at(out, 32, 32)[3], 255) << "Mitte unverändert";
    long before = 0, after = 0;
    for (size_t i = 3; i < src.size(); i += 4) {
        before += src[i];
        after += out[i];
    }
    EXPECT_NEAR(static_cast<double>(after), static_cast<double>(before), before * 0.02);
    EXPECT_GT(atelier::adjustReach(p), 6.0f);
}

TEST(Adjust, BewegungsunschaerfeNurInRichtung) {
    AdjustParams p;
    p.kind = AdjustKind::MotionBlur;
    p.v[0] = 20;
    p.v[1] = 0;  // waagerecht
    const auto out = run(image(255, 255, 255, true), p);
    EXPECT_GT(at(out, 12, 32)[3], 0) << "waagerecht verschmiert";
    EXPECT_EQ(at(out, 32, 12)[3], 0) << "senkrecht nicht";
}

TEST(Adjust, SchaerfenHebtKantenUndRauschenBleibtReproduzierbar) {
    AdjustParams sharpen;
    sharpen.kind = AdjustKind::Sharpen;
    sharpen.v[0] = 1;
    auto src = image(100, 100, 100);
    for (int y = 0; y < kH; ++y) {
        for (int x = 32; x < kW; ++x) {
            uint8_t* p = src.data() + (y * kW + x) * 4;
            p[0] = p[1] = p[2] = 200;
        }
    }
    auto out = run(src, sharpen);
    EXPECT_LT(at(out, 31, 10)[0], 100) << "dunkle Seite dunkler";
    EXPECT_GT(at(out, 32, 10)[0], 200) << "helle Seite heller";

    AdjustParams noise;
    noise.kind = AdjustKind::Noise;
    noise.v[0] = 1;
    noise.v[1] = 8;
    noise.v[2] = 3;
    noise.v[6] = 42;
    const auto a = run(image(128, 128, 128), noise);
    const auto b = run(image(128, 128, 128), noise);
    EXPECT_EQ(a, b) << "gleicher Seed, gleiches Ergebnis";
    int distinct = 0;
    for (int x = 1; x < kW; ++x) distinct += at(a, x, 10)[0] != at(a, x - 1, 10)[0] ? 1 : 0;
    EXPECT_GT(distinct, 10) << "es entsteht ein Muster";
    EXPECT_EQ(run(image(0, 0, 0, true), noise)[3], 0) << "Transparenz bleibt";
}

// --- M2-FX-02 ---

TEST(Adjust, PerspektivischeUnschaerfeLaesstDenPunktScharf) {
    auto src = image(255, 0, 0, true);
    AdjustParams p;
    p.kind = AdjustKind::PerspectiveBlur;
    p.v[0] = 1.0f;
    p.v[1] = 16.5f;  // Punkt auf der linken Kante des Quadrats
    p.v[2] = 32.0f;
    auto out = run(src, p);
    EXPECT_EQ(at(out, 16, 32)[3], 255) << "am Punkt scharf";
    EXPECT_GT(at(out, 55, 32)[3], 0) << "weit weg nach außen verwischt";
    EXPECT_LT(at(out, 55, 32)[3], 255);
    p.v[3] = 1;  // richtungsabhängig nach rechts
    p.v[4] = 0;
    out = run(src, p);
    EXPECT_GT(at(out, 50, 32)[3], 0) << "Spur nach rechts";
    EXPECT_EQ(at(out, 13, 32)[3], 0) << "nicht nach links";
    EXPECT_TRUE(atelier::adjustCoversCanvas(p));
}

TEST(Adjust, BloomLaesstHellesUeberstrahlenUndDunklesNicht) {
    AdjustParams p;
    p.kind = AdjustKind::Bloom;
    p.v[0] = 0.5f;
    p.v[1] = 4.0f;
    p.v[2] = 0.0f;
    p.v[3] = 1.0f;
    auto out = run(image(255, 255, 255, true), p);
    EXPECT_GT(at(out, 13, 32)[3], 0) << "Glanz außerhalb";
    out = run(image(40, 40, 40, true), p);
    EXPECT_EQ(at(out, 13, 32)[3], 0) << "dunkel unter dem Übergang";
    EXPECT_EQ(at(out, 32, 32)[0], 40);
}

TEST(Adjust, GlitchDivergierenTrenntRotUndBlau) {
    AdjustParams p;
    p.kind = AdjustKind::Glitch;
    p.v[0] = 3;
    p.v[1] = 1.0f;
    p.v[2] = 8;
    p.v[3] = 1;
    auto out = run(image(255, 255, 255, true), p);
    // Rechts vom Quadrat bleibt nur Rot, links nur Blau.
    EXPECT_GT(at(out, 49, 32)[0], 0);
    EXPECT_EQ(at(out, 49, 32)[2], 0);
    EXPECT_GT(at(out, 14, 32)[2], 0);
    EXPECT_EQ(at(out, 14, 32)[0], 0);
    p.v[0] = 0;
    EXPECT_EQ(run(image(255, 255, 255, true), p), run(image(255, 255, 255, true), p)) << "gleicher Seed, gleiches Bild";
}

TEST(Adjust, HalbtonMachtPunkteNachDunkelheit) {
    AdjustParams p;
    p.kind = AdjustKind::Halftone;
    p.v[0] = 1;  // Zeitung
    p.v[1] = 8;
    auto dark = run(image(30, 30, 30), p);
    auto light = run(image(220, 220, 220), p);
    int darkCover = 0, lightCover = 0;
    for (int i = 0; i < kW * kH; ++i) {
        darkCover += dark[static_cast<size_t>(i) * 4 + 3] > 128;
        lightCover += light[static_cast<size_t>(i) * 4 + 3] > 128;
        ASSERT_EQ(dark[static_cast<size_t>(i) * 4], 0) << "schwarze Punkte";
    }
    EXPECT_GT(darkCover, lightCover * 2);
    EXPECT_GT(lightCover, 0);
    p.v[0] = 2;  // Bildschirmdruck auf Rot: Magenta und Gelb, kein Cyan
    auto print = run(image(255, 0, 0), p);
    EXPECT_EQ(at(print, 20, 20)[0], 255) << "Rot bleibt ohne Cyan";
}

TEST(Adjust, ChromatischeAberrationVerschiebtRotUndBlauGegenlaeufig) {
    AdjustParams p;
    p.kind = AdjustKind::ChromaticAberration;
    p.v[0] = 1;  // Verschieben
    p.v[1] = 3;
    p.v[5] = 0;
    p.v[6] = 0;  // nach rechts
    auto out = run(image(255, 255, 255, true), p);
    EXPECT_GT(at(out, 49, 32)[0], 0) << "Rot nach rechts";
    EXPECT_EQ(at(out, 49, 32)[2], 0);
    EXPECT_GT(at(out, 14, 32)[2], 0) << "Blau nach links";
    p.v[0] = 0;  // perspektivisch: Mitte unverändert
    p.v[2] = 32;
    p.v[3] = 32;
    out = run(image(255, 255, 255, true), p);
    EXPECT_EQ(at(out, 32, 32)[0], 255);
}

TEST(Adjust, KlonenVersetztDasOriginal) {
    auto src = image(255, 0, 0, true);
    AdjustParams p;
    p.kind = AdjustKind::Clone;
    p.v[0] = 20;
    p.v[1] = 0;
    auto out = run(src, p);
    EXPECT_EQ(at(out, 0, 32)[3], 255) << "zeigt die Quelle 20 px rechts";
    EXPECT_EQ(at(out, 30, 32)[3], 0);
}
