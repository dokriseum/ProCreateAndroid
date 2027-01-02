// Anpassungen (Spec 07): Farb- und Filterfunktionen auf der CPU mit festen Parametern.

#include <gtest/gtest.h>

#include <algorithm>
#include <cmath>
#include <cstdlib>
#include <vector>

#include "atelier/adjust.h"
#include "atelier/half.h"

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

// --- M4-FX-01 ---

namespace {

/// Ganzes Bild in einer Farbe durch die Anpassung, Ergebnis eines Pixels.
std::vector<int> color(const AdjustParams& p, int r, int g, int b) {
    const auto out = run(image(r, g, b), p);
    const uint8_t* c = at(out, 20, 20);
    return {c[0], c[1], c[2], c[3]};
}

}  // namespace

TEST(Adjust, TontrennungLaesstNurDieStufenUebrig) {
    AdjustParams p;
    p.kind = AdjustKind::Posterize;
    p.v[0] = 3;  // 0, 127,5 und 255
    EXPECT_EQ(color(p, 10, 128, 250), (std::vector<int>{0, 128, 255, 255}));
    p.v[0] = 2;
    EXPECT_EQ(color(p, 120, 135, 0), (std::vector<int>{0, 255, 0, 255}));
    p.v[0] = 0;
    EXPECT_EQ(color(p, 120, 135, 7), (std::vector<int>{120, 135, 7, 255})) << "ohne Stufen unverändert";
}

TEST(Adjust, SchwarzWeissMischtDieFarbenNachGewicht) {
    AdjustParams p;
    p.kind = AdjustKind::BlackWhite;
    p.v[0] = 1;
    const float luminance[6] = {0.30f, 0.89f, 0.59f, 0.70f, 0.11f, 0.41f};
    std::copy_n(luminance, 6, p.v + 1);
    for (const auto& c : std::vector<std::vector<int>>{{200, 100, 50}, {50, 100, 200}, {10, 220, 90}, {90, 10, 220}, {7, 7, 7}, {255, 255, 0}}) {
        const auto out = color(p, c[0], c[1], c[2]);
        const double expected = 0.3 * c[0] + 0.59 * c[1] + 0.11 * c[2];
        EXPECT_NEAR(out[0], expected, 1.0) << "Standardgewichte sind die Luminanz";
        EXPECT_EQ(out[0], out[1]);
        EXPECT_EQ(out[1], out[2]);
    }
    p.v[1] = 1;  // Rot hell, Blau dunkel
    p.v[5] = 0;
    EXPECT_EQ(color(p, 255, 0, 0)[0], 255);
    EXPECT_EQ(color(p, 0, 0, 255)[0], 0);
    EXPECT_EQ(color(p, 128, 128, 128)[0], 128) << "Grau bleibt";
    p.v[2] = 0;  // Gelb dunkel
    EXPECT_EQ(color(p, 255, 255, 0)[0], 0);
    p.v[0] = 0;
    EXPECT_EQ(color(p, 200, 100, 50), (std::vector<int>{200, 100, 50, 255}));
}

TEST(Adjust, FarbtemperaturWaermtUndBehaeltDieHelligkeit) {
    AdjustParams p;
    p.kind = AdjustKind::Temperature;
    p.v[0] = 0.5f;
    auto c = color(p, 120, 120, 120);
    EXPECT_GT(c[0], 125);
    EXPECT_LT(c[2], 115);
    EXPECT_NEAR(0.3 * c[0] + 0.59 * c[1] + 0.11 * c[2], 120, 1.0);
    p.v[0] = -0.5f;
    c = color(p, 120, 120, 120);
    EXPECT_LT(c[0], 115);
    EXPECT_GT(c[2], 125);
    p.v[0] = 0;
    p.v[1] = 1;  // magenta
    c = color(p, 120, 120, 120);
    EXPECT_LT(c[1], c[0]);
    EXPECT_EQ(c[0], c[2]);
    p.v[1] = 0;
    EXPECT_EQ(color(p, 200, 100, 50), (std::vector<int>{200, 100, 50, 255}));
}

TEST(Adjust, DynamikHebtBlasseFarbenStaerkerAlsSatte) {
    AdjustParams p;
    p.kind = AdjustKind::Vibrance;
    p.v[0] = 1;
    const auto pale = color(p, 110, 120, 150);
    EXPECT_GT(pale[2] - pale[0], 60) << "Abstand vorher 40";
    EXPECT_EQ(color(p, 0, 0, 255), (std::vector<int>{0, 0, 255, 255})) << "voll gesättigt bleibt";
    EXPECT_EQ(color(p, 90, 90, 90), (std::vector<int>{90, 90, 90, 255})) << "Grau bleibt";
    const auto skin = color(p, 150, 124, 110), sky = color(p, 110, 136, 150);
    EXPECT_LT(skin[0] - skin[2], sky[2] - sky[0]) << "Hautton geschont";
    p.v[0] = 0;
    p.v[1] = -1;
    const auto gray = color(p, 200, 100, 50);
    EXPECT_EQ(gray[0], gray[1]);
    EXPECT_EQ(gray[1], gray[2]);
}

TEST(Adjust, KonturLiegtAussenMittigOderInnen) {
    const auto src = image(255, 0, 0, true);  // Quadrat 16…47
    AdjustParams p;
    p.kind = AdjustKind::Outline;
    p.v[0] = 4;
    p.v[3] = 1;  // blau
    auto out = run(src, p);
    const auto is = [&](int x, int y, int r, int b, int a) {
        const uint8_t* c = at(out, x, y);
        EXPECT_EQ(c[0], r) << x << ", " << y;
        EXPECT_EQ(c[2], b) << x << ", " << y;
        EXPECT_EQ(c[3], a) << x << ", " << y;
    };
    is(12, 32, 0, 255, 255);  // genau vier Pixel breit, scharf
    is(11, 32, 0, 0, 0);
    is(51, 32, 0, 255, 255);
    is(52, 32, 0, 0, 0);
    is(16, 32, 255, 0, 255);
    EXPECT_LT(at(out, 12, 12)[3], 32) << "Ecken rund";
    EXPECT_EQ(at(out, 14, 14)[3], 255);
    EXPECT_FLOAT_EQ(atelier::adjustReach(p), 6.0f);

    p.v[4] = 1;  // mittig
    out = run(src, p);
    is(14, 32, 0, 255, 255);
    is(13, 32, 0, 0, 0);
    is(17, 32, 0, 255, 255);
    is(18, 32, 255, 0, 255);

    p.v[4] = 2;  // innen
    out = run(src, p);
    is(15, 32, 0, 0, 0);
    is(16, 32, 0, 255, 255);
    is(19, 32, 0, 255, 255);
    is(20, 32, 255, 0, 255);

    p.v[0] = 0;
    EXPECT_EQ(run(src, p), src);
}

TEST(Adjust, KonturScheintNichtDurchBlassenInhaltUndRaenderSindKeineKante) {
    auto src = image(0, 0, 0);
    for (int i = 0; i < kW * kH; ++i) {
        const int x = i % kW;
        uint8_t* c = src.data() + i * 4;
        c[0] = c[3] = x < 32 ? 128 : 0;  // linke Hälfte halb deckendes Rot bis an den Leinwandrand
    }
    AdjustParams p;
    p.kind = AdjustKind::Outline;
    p.v[0] = 3;
    p.v[2] = 1;  // grün
    auto out = run(src, p);
    EXPECT_EQ(at(out, 10, 32)[1], 0) << "innen keine Kontur";
    EXPECT_EQ(at(out, 10, 32)[3], 128);
    EXPECT_EQ(at(out, 33, 32)[1], 255);
    p.v[4] = 2;
    out = run(src, p);
    EXPECT_EQ(at(out, 0, 32)[1], 0) << "am Leinwandrand keine Kontur";
    EXPECT_EQ(at(out, 31, 32)[1], 128) << "Farbe mit der Deckung des Inhalts";
    EXPECT_EQ(at(out, 31, 32)[3], 128);
}

TEST(Adjust, KonturGleichGrossEgalWelcherAusschnitt) {
    const auto src = image(255, 0, 0, true);
    AdjustParams p;
    p.kind = AdjustKind::Outline;
    p.v[0] = 6;
    p.v[4] = 1;
    const auto whole = run(src, p);
    auto part = src;
    atelier::applyAdjustment(src, part, kW, kH, {5, 9, 20, 30}, p);
    for (int y = 9; y < 39; ++y) {
        for (int x = 5; x < 25; ++x) {
            for (int c = 0; c < 4; ++c) ASSERT_EQ(at(part, x, y)[c], at(whole, x, y)[c]) << x << ", " << y;
        }
    }
}

TEST(Adjust, LinienFreistellenMachtPapierDurchsichtig) {
    AdjustParams p;
    p.kind = AdjustKind::LineArt;
    p.v[0] = 0.3f;  // Papier ab 76 % Helligkeit
    p.v[1] = 0.5f;
    EXPECT_EQ(color(p, 240, 235, 220)[3], 0) << "Papier";
    EXPECT_EQ(color(p, 20, 20, 20), (std::vector<int>{20, 20, 20, 255})) << "Linie behält ihre Farbe";
    const auto half = color(p, 140, 140, 140);
    EXPECT_GT(half[3], 60);
    EXPECT_LT(half[3], 200);
    EXPECT_LT(half[0], half[3] / 2) << "ohne hellen Saum";
    const auto blue = color(p, 20, 40, 160);
    EXPECT_EQ(blue[3], 255);
    EXPECT_EQ(blue[2], 160);
    p.v[2] = 1;  // einfarbig rot
    p.v[3] = 1;
    EXPECT_EQ(color(p, 20, 20, 20), (std::vector<int>{255, 0, 0, 255}));
}

TEST(Adjust, VerpixelnMitteltJedeZelle) {
    const auto src = image(200, 100, 0, true);  // Kante bei 16 und 48
    AdjustParams p;
    p.kind = AdjustKind::Pixelate;
    p.v[0] = 10;
    const auto out = run(src, p);
    EXPECT_EQ(at(out, 25, 25)[0], 200);
    // Zelle 10…19 × 20…29: vier von zehn Spalten im Quadrat.
    EXPECT_EQ(at(out, 10, 20)[3], 102);
    EXPECT_EQ(at(out, 19, 29)[3], 102);
    EXPECT_EQ(at(out, 9, 25)[3], 0);
    auto part = src;  // ein Ausschnitt mitten in der Zelle mittelt trotzdem die ganze
    atelier::applyAdjustment(src, part, kW, kH, {12, 22, 3, 3}, p);
    EXPECT_EQ(at(part, 13, 23)[3], 102);
    EXPECT_EQ(at(part, 11, 23)[3], 0);
    p.v[0] = 1;
    EXPECT_EQ(run(src, p), src);
}

TEST(Adjust, SechzehnBitRechnenWieAchtBitAberFeiner) {
    // Alle Anpassungen ohne eigenes Verhalten im Renderer: gleiches Ergebnis bis auf die Rundung.
    auto src = image(0, 0, 0);
    for (int i = 0; i < kW * kH; ++i) {
        const int x = i % kW, y = i / kW;
        uint8_t* c = src.data() + i * 4;
        c[3] = static_cast<uint8_t>(x < 8 ? 0 : x < 20 ? 128 : 255);
        c[0] = static_cast<uint8_t>(c[3] * x / kW);
        c[1] = static_cast<uint8_t>(c[3] * y / kH);
        c[2] = static_cast<uint8_t>(c[3] * (kW - x) / kW);
    }
    std::vector<uint16_t> deep(src.size());
    atelier::unormToHalf(src.data(), deep.data(), src.size());
    const auto check = [&](AdjustKind kind, std::vector<float> values, std::vector<float> lut = {}) {
        AdjustParams p;
        p.kind = kind;
        std::copy(values.begin(), values.end(), p.v);
        p.lut = std::move(lut);
        const auto flat = run(src, p);
        auto fine = deep;
        atelier::applyAdjustment(deep, fine, kW, kH, kAll, p);
        int largest = 0;
        for (size_t i = 0; i < flat.size(); ++i) largest = std::max(largest, std::abs(flat[i] - atelier::halfToUnorm(fine[i])));
        EXPECT_LE(largest, 1) << "Anpassung " << static_cast<int>(kind);
    };
    check(AdjustKind::HueSaturationBrightness, {40, 0.3f, 0.1f});
    check(AdjustKind::ColorBalance, {0.2f, 0, 0, 0, 0.3f, 0, 0, 0, 0.4f});
    std::vector<float> curves(4 * 256), map(256 * 3);
    for (int i = 0; i < 256; ++i) {
        for (int k = 0; k < 4; ++k) curves[k * 256 + i] = std::pow(static_cast<float>(i) / 255.0f, 0.8f);
        for (int k = 0; k < 3; ++k) map[i * 3 + k] = static_cast<float>(i) / 255.0f;
    }
    check(AdjustKind::Curves, {}, curves);
    check(AdjustKind::GradientMap, {0.7f}, map);
    check(AdjustKind::GaussianBlur, {5});
    check(AdjustKind::MotionBlur, {12, 0.5f});
    check(AdjustKind::Sharpen, {0.5f});
    check(AdjustKind::Noise, {0.5f, 8, 3, 0.5f, 0, 1, 3});
    check(AdjustKind::PerspectiveBlur, {1, 32, 32});
    check(AdjustKind::Bloom, {0.3f, 4, 0.2f, 0.8f});
    check(AdjustKind::Glitch, {2, 0.5f, 6, 1, 3});
    check(AdjustKind::ChromaticAberration, {1, 3, 32, 32, 0, 0, 0.4f});
    check(AdjustKind::Clone, {3.5f, -2});
    check(AdjustKind::BlackWhite, {1, 0.4f, 0.6f, 0.4f, 0.6f, 0.2f, 0.8f});
    check(AdjustKind::Temperature, {0.6f, -0.3f});
    check(AdjustKind::Vibrance, {0.8f, -0.2f});
    check(AdjustKind::Outline, {4, 0.9f, 0.4f, 0.1f, 1});
    check(AdjustKind::LineArt, {0.3f, 0.3f});
    check(AdjustKind::Pixelate, {7});

    // Zwischenwerte gehen nicht verloren: ein Verlauf innerhalb einer 8-Bit-Stufe bleibt ein Verlauf.
    std::vector<uint16_t> ramp(deep.size());
    for (size_t i = 0; i < ramp.size(); ++i) ramp[i] = atelier::floatToHalf(i % 4 == 3 ? 1.0f : 0.5f + static_cast<float>(i / 4 % kW) / 20000.0f);
    AdjustParams warm;
    warm.kind = AdjustKind::Temperature;
    warm.v[0] = 0.2f;
    auto out = ramp;
    atelier::applyAdjustment(ramp, out, kW, kH, kAll, warm);
    EXPECT_GT(atelier::halfToFloat(out[63 * 4]), atelier::halfToFloat(out[0]));
}
